package io.github.iaguito22.oto.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadStatesTest {
    @Test
    fun equivalenciaExactaConActualizacionesIndividualesYBorrado() {
        val pending = ArrayDeque<() -> Unit>()
        val states = DownloadStates { pending.addLast(it) }
        val expected = LinkedHashMap<String, Int>()

        // Estado inicial vacío.
        assertEquals(expected, states.value)

        // Cambio suelto se publica al instante sin esperar al flush.
        states.put("a", 0)
        expected["a"] = 0
        assertEquals(expected, states.value)

        // Cambios en ráfaga se acumulan y al hacer flush coinciden exactamente.
        for (i in 0 until 200) {
            val id = "id$i"
            states.put(id, i % 4)
            expected[id] = i % 4
        }
        // Sobreescritura y borrado dentro del mismo lote.
        states.put("id5", 3)
        expected["id5"] = 3
        states.remove("id10")
        expected.remove("id10")
        states.remove("inexistente")

        while (pending.isNotEmpty()) pending.removeFirst().invoke()
        assertEquals(expected, states.value)

        // Borrado masivo deja el mapa vacío.
        for (key in expected.keys.toList()) {
            states.remove(key)
        }
        states.flush()
        assertTrue(states.value.isEmpty())
    }

    @Test
    fun encolarEnLoteNoCopiaElMapaEnCadaElemento() {
        val pending = ArrayDeque<() -> Unit>()
        val states = DownloadStates { pending.addLast(it) }

        val n = 1_000
        val beforeBatch = states.value
        states.batch {
            repeat(n) { i ->
                states.put("vid%06d".format(i), 0)
                // Ningún cambio intermedio reemplaza la instantánea publicada.
                assertSame(beforeBatch, states.value)
            }
        }
        assertEquals(n, states.value.size)
        assertEquals(0, pending.size)

        // Sin batch explícito, una ráfaga de 1.000 publica el primer cambio al instante
        // y acumula el resto en una única instantánea al hacer flush.
        val pendingBurst = ArrayDeque<() -> Unit>()
        val burst = DownloadStates { pendingBurst.addLast(it) }

        burst.put("vid000000", 1)
        val afterFirst = burst.value
        assertEquals(1, afterFirst.size)
        for (i in 1 until n) {
            burst.put("vid%06d".format(i), 1)
            assertSame(afterFirst, burst.value)
        }
        assertEquals(1, pendingBurst.size)
        pendingBurst.removeFirst().invoke()
        assertEquals(n, burst.value.size)
        assertEquals(0, pendingBurst.size)
    }

    @Test
    fun cambiosRedundantesNoEmitenNiProgramanFlush() {
        var scheduled = 0
        val states = DownloadStates { scheduled++ }

        states.put("a", 2)
        assertEquals(1, scheduled)
        val snapshot = states.value
        states.flush()

        states.put("a", 2)
        states.remove("no-existe")
        assertEquals(1, scheduled)
        assertSame(snapshot, states.value)
        assertEquals(mapOf("a" to 2), states.value)
    }

    @Test
    fun mergeInitialPreservaEstadosVivosPrevios() {
        val pending = ArrayDeque<() -> Unit>()
        val states = DownloadStates { pending.addLast(it) }

        // Llega un evento vivo antes de terminar la lectura inicial de disco.
        states.put("a", 3)
        states.put("b", 1)

        states.mergeInitial(mapOf("a" to 0, "c" to 3, "d" to 2))

        // Igual que `all + it`: el estado vivo ("a" = 3, "b" = 1) gana al de disco ("a" = 0).
        assertEquals(mapOf("a" to 3, "b" to 1, "c" to 3, "d" to 2), states.value)
    }

    @Test
    fun mergeInitialNoResucitaEliminadosDuranteLaLectura() {
        val pending = ArrayDeque<() -> Unit>()
        val states = DownloadStates { pending.addLast(it) }

        // Se borra "x" antes de que termine la lectura de disco, sin haber estado aún en current.
        states.remove("x")
        // Se añade y luego se borra "y" durante la lectura.
        states.put("y", 1)
        states.remove("y")
        // Se borra "z" y luego vuelve a añadirse antes de mergeInitial.
        states.remove("z")
        states.put("z", 2)

        states.mergeInitial(mapOf("x" to 3, "y" to 3, "z" to 0, "w" to 3))

        assertEquals(mapOf("z" to 2, "w" to 3), states.value)
    }
}
