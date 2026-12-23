package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.SmartMixMode
import io.github.iaguito22.oto.StemMixMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListMixOrderTest {
    private fun metrics(id: String, bpm: Double): AudioMetrics {
        val beat = 60_000.0 / bpm
        return AudioMetrics(
            trackId = id, bpm = bpm, bpmConfidence = 0.9, camelot = "8A", keyConfidence = 0.85, beatStrength = 0.7,
            durationMs = 200_000L, analyzedMs = 200_000L, beatGrid = (0 until 12).map { it * 8_000L },
            bars = (0 until 16).map { i ->
                val s = (i * 4 * beat).toLong()
                BarFeature(startMs = s, endMs = (s + 4 * beat).toLong(), kickOnBeat = 0.7)
            },
        )
    }

    private fun cache(vararg bpm: Pair<String, Double>) =
        AudioAnalysisCache(file = null).apply { bpm.forEach { (id, v) -> put(metrics(id, v)) } }

    private fun entry(id: String, artist: String = "Artista $id", fixed: Boolean = false) = ListMixOrder.Entry(id, artist, fixed)

    private val measured = cache("b" to 126.0, "c" to 90.0, "d" to 128.0, "f" to 92.0, "g" to 127.0)

    @Test fun juntaLasQueEncajanSinTocarLaSiguienteNiPerderNinguna() {
        val order = ListMixOrder.order(measured, listOf("b", "c", "d", "f", "g").map { entry(it) })!!
        assertEquals(setOf("c", "d", "f", "g"), order.toSet())
        assertEquals(4, order.size)
        assertEquals("primero las de tempo parecido a la siguiente: $order", setOf("d", "g"), order.take(2).toSet())
    }

    @Test fun loPuestoAManoCierraLaVentana() {
        val queue = listOf(entry("b"), entry("c"), entry("d", fixed = true), entry("f"), entry("g"))
        assertNull(ListMixOrder.order(measured, queue))
        assertNull(ListMixOrder.order(measured, listOf(entry("b", fixed = true), entry("c"), entry("d"), entry("g"))))
    }

    @Test fun noMiraMasAllaDeLaVentana() {
        val far = (1..RadioTempoOrder.WINDOW).map { "x$it" }
        val c = cache("b" to 126.0, "z" to 126.0, *far.map { it to 90.0 }.toTypedArray())
        val order = ListMixOrder.order(c, (listOf("b") + far + "z").map { entry(it) })
        assertFalse("la «z» queda fuera", order.orEmpty().contains("z"))
    }

    @Test fun noJuntaAlMismoArtistaPorTempo() {
        // «d» es la que mejor encaja con «b», pero es del mismo artista: entra antes «g».
        val queue = listOf(entry("b", "Uno, Otro"), entry("c"), entry("d", "UNO"), entry("g"), entry("f"))
        val order = ListMixOrder.order(measured, queue)!!
        assertEquals(order.toString(), "g", order.first())
    }

    @Test fun repetirElAjusteAcabaQuieto() {
        val tempos = listOf(90.0, 128.0, 150.0, 92.0, 127.0, 88.0, 104.0, 140.0, 100.0, 126.0)
        repeat(60) { seed ->
            val ids = tempos.indices.map { "s$it" }.shuffled(kotlin.random.Random(seed))
            val c = cache(*tempos.mapIndexed { i, v -> "s$i" to v }.toTypedArray())
            var queue = ids
            var rounds = 0
            while (rounds < 10) {
                val order = ListMixOrder.order(c, queue.map { entry(it) }) ?: break
                queue = queue.take(1) + order + queue.drop(1 + order.size)
                rounds++
            }
            assertTrue("semilla $seed: sigue cambiando tras $rounds vueltas", rounds < 10)
            assertEquals(ids.toSet(), queue.toSet())
        }
    }

    @Test fun sinMedirNadaSeQuedaComoEstaba() {
        assertNull(ListMixOrder.order(AudioAnalysisCache(file = null), listOf("b", "c", "d", "g").map { entry(it) }))
    }

    @Test fun repetidasEnLaColaNoSeTocan() {
        assertNull(ListMixOrder.order(measured, listOf("b", "c", "d", "c", "g").map { entry(it) }))
    }

    @Test fun soloConTodoActivado() {
        fun applies(shuffled: Boolean = true, smart: SmartMixMode = SmartMixMode.Always, stems: StemMixMode = StemMixMode.Always,
            model: Boolean = true, whole: Boolean = false, touched: Boolean = false) =
            ListMixOrder.applies(shuffled, smart, stems, model, whole, touched)
        assertTrue(applies())
        assertFalse(applies(shuffled = false))
        assertFalse(applies(smart = SmartMixMode.FastDj))
        assertFalse(applies(stems = StemMixMode.DjOnly))
        assertFalse(applies(model = false))
        assertFalse(applies(whole = true))
        assertFalse(applies(touched = true))
    }
}
