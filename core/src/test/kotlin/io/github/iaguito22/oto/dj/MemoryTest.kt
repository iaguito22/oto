package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class MemoryTest {
    @Test
    fun loQueSeGuardaEnSegundoPlanoSeVuelveALeer() {
        val dir = File("build/tmp/memory_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            val file = File(dir, "dj.json")
            val now = 1_800_000_000_000L
            val m = Memory(file)
            m.learn(Kind.NEW, 0.8)
            m.anchors["artista"] = now - DAY
            m.ids["nombre"] = "UC123"
            m.save(now)
            // Lo que cambia después de guardar no se cuela en lo ya guardado.
            m.ids["otro"] = "UC456"
            m.flush()

            val back = Memory(file)
            assertEquals(0.8, back.arms.getValue(Kind.NEW)[0], 1e-9)
            assertEquals(1.0, back.arms.getValue(Kind.NEW)[1], 1e-9)
            assertEquals(now - DAY, back.anchors["artista"])
            assertEquals(mapOf("nombre" to "UC123"), back.ids)

            m.save(now)
            m.flush()
            assertEquals("UC456", Memory(file).ids["otro"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun recordarElVibeDaLoMismoQueCalcularlo() {
        val a = VibeAnalyzer.fromText("Lofi Study Beats Chill Artist", 200)
        val b = VibeAnalyzer.fromText("Lofi Study Beats Chill Artist", 200)
        assertEquals(a, b)
        // La duración cuenta: no puede salir lo recordado de otra duración.
        val corta = VibeAnalyzer.fromText("Lofi Study Beats Chill Artist", 120)
        assertEquals(a.energy + 0.05, corta.energy, 1e-9)
    }
}
