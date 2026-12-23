package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Test

/** La radio reordena lo que viene por tempo (Iago, 24/11: «se podría manipular como en DJ normal»), sin perder su estilo. */
class RadioTempoOrderTest {
    @Test fun sinTemposMedidosNoCambiaNada() {
        val ids = listOf("x", "y", "z", "w")
        assertEquals(ids, RadioTempoOrder.reorder(AudioAnalysisCache(file = null), "prev", ids))
    }

    @Test fun reorderConCacheEncadenaTemposYEvitaChoquesYCallejonesSinSalida() {
        fun m(id: String, bpm: Double, camelot: String): AudioMetrics {
            val beat = 60_000.0 / bpm
            return AudioMetrics(
                trackId = id,
                bpm = bpm,
                bpmConfidence = 0.9,
                camelot = camelot,
                keyConfidence = 0.85,
                beatStrength = 0.7,
                durationMs = 200_000L,
                analyzedMs = 200_000L,
                beatGrid = (0 until 12).map { it * 8_000L },
                bars = (0 until 16).map { i ->
                    val s = (i * 4 * beat).toLong()
                    BarFeature(startMs = s, endMs = (s + 4 * beat).toLong(), kickOnBeat = 0.7)
                },
            )
        }
        val cache = AudioAnalysisCache(file = null).apply {
            put(m("seed", 100.0, "8A"))
            // Cola desordenada que forma una escalera limpia 100 -> 104 -> 108 -> 112 -> 117 -> 122 -> 127 -> 132 -> 137 -> 142
            // con un choque tonal en el primero (104 en 2A vs 104 en 8A).
            put(m("t142", 142.0, "8A"))
            put(m("t137", 137.0, "8A"))
            put(m("t132", 132.0, "8A"))
            put(m("t127", 127.0, "8A"))
            put(m("t122", 122.0, "8A"))
            put(m("t117", 117.0, "8A"))
            put(m("t112", 112.0, "8A"))
            put(m("t108", 108.0, "8A"))
            put(m("t104", 104.0, "8A"))
        }
        val queue = listOf("t142", "t137", "t132", "t127", "t122", "t117", "t112", "t108", "t104")
        val ordered = RadioTempoOrder.reorder(cache, "seed", queue)
        assertEquals(queue.toSet(), ordered.toSet())
        var prev = "seed"
        var fits = 0
        for (id in ordered) {
            val v = DjTempoMatch.tempoVerdict(
                cache.tempoProfile(prev),
                cache.tempoProfile(id),
                maxStretchPct = DjTempoMatch.MAX_DUAL_STRETCH_VOCAL_PCT,
                allowDualDeck = true,
            )
            if (v.fit == DjTempoMatch.TempoFit.Fits) fits++
            prev = id
        }
        assertEquals("La escalera completa debe ir a tempo ($ordered)", queue.size, fits)
    }
}
