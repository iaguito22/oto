package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Test

/** La radio reordena lo que viene por tempo (Iago, 24/11: «se podría manipular como en DJ normal»), sin perder su estilo. */
class RadioTempoOrderTest {
    private val bpm = mapOf("prev" to 100.0, "a" to 128.0, "b" to 128.0, "c" to 100.0, "d" to 128.0, "e" to 100.0)

    /** Encaja si el tempo es el mismo; sin medir, se espera; si no, lejos. */
    private fun rank(prev: String, id: String): Int {
        val x = bpm[prev] ?: return RadioTempoOrder.UNKNOWN
        val y = bpm[id] ?: return RadioTempoOrder.UNKNOWN
        return if (x == y) RadioTempoOrder.FITS else RadioTempoOrder.FAR
    }

    @Test fun adelantaLaQueEncajaDeEntreLasProximas() {
        // De las 6 siguientes se adelanta la que encaja; si ninguna encaja, sigue el orden de la radio.
        assertEquals(listOf("c", "e", "a", "b", "d"), RadioTempoOrder.reorder("prev", listOf("a", "b", "c", "d", "e"), ::rank))
    }

    @Test fun sinTemposMedidosNoCambiaNada() {
        val ids = listOf("x", "y", "z", "w")
        assertEquals(ids, RadioTempoOrder.reorder("prev", ids, ::rank))
    }

    @Test fun adelantaLaQueEncajaAunqueVengaLaSexta() {
        // Fase 2: con 4 se perdían mezclas a tempo que venían un poco más atrás (radio simulada: 68 % a tempo con 4, 78 % con 6).
        val far = mapOf("prev" to 100.0, "a" to 128.0, "b" to 128.0, "d" to 128.0, "f" to 128.0, "g" to 128.0, "c" to 100.0)
        val ids = listOf("a", "b", "d", "f", "g", "c")
        assertEquals(listOf("c", "a", "b", "d", "f", "g"), RadioTempoOrder.reorder("prev", ids) { p, id ->
            if (far[p] == far[id]) RadioTempoOrder.FITS else RadioTempoOrder.FAR
        })
    }

    @Test fun noMiraMasAllaDeLasSeisSiguientes() {
        // La que encaja está la séptima: no se adelanta (la radio va ordenada por parecido a la canción de partida).
        val far = mapOf("prev" to 100.0, "a" to 128.0, "b" to 128.0, "d" to 128.0, "f" to 128.0, "g" to 128.0, "h" to 128.0, "c" to 100.0)
        val ids = listOf("a", "b", "d", "f", "g", "h", "c")
        assertEquals(ids, RadioTempoOrder.reorder("prev", ids) { p, id ->
            if (far[p] == far[id]) RadioTempoOrder.FITS else RadioTempoOrder.FAR
        })
    }

    @Test fun elVeredictoDeTempoYTonoDaElRango() {
        val fits = DjTempoMatch.TempoVerdict(DjTempoMatch.TempoFit.Fits)
        assertEquals(RadioTempoOrder.FITS, RadioTempoOrder.rankOf(fits, harmony = 0.8))
        assertEquals(RadioTempoOrder.FITS_KEY_CLASH, RadioTempoOrder.rankOf(fits, harmony = 0.2))
        assertEquals(RadioTempoOrder.UNKNOWN, RadioTempoOrder.rankOf(DjTempoMatch.TempoVerdict(DjTempoMatch.TempoFit.Unknown), harmony = null))
        assertEquals(RadioTempoOrder.UNKNOWN, RadioTempoOrder.rankOf(DjTempoMatch.TempoVerdict(DjTempoMatch.TempoFit.NotApplicable), harmony = null))
        assertEquals(RadioTempoOrder.FAR, RadioTempoOrder.rankOf(DjTempoMatch.TempoVerdict(DjTempoMatch.TempoFit.TempoFar), harmony = 0.9))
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
