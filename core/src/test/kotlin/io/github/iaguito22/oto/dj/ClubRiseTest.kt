package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Ronda 49 (14/12): en Quizás, Tal Vez → Legends Never Die el mashup se quedó en 7,5 s (3,5, «se hace corta»). Iago: «podría
 * quedar bien si se hace más largo el mashup, por lo menos hasta la subida de intensidad de B, que tiene un pum justo ahí».
 * La subida de B: un compás que suena bastante más fuerte que los dos de antes y con más golpe.
 */
class ClubRiseTest {
    /** Los primeros compases de Legends Never Die (inicio, LUFS, energía de batería), del análisis v8. */
    private val legends = listOf(
        Triple(0L, -22.3, 0.25), Triple(3_781L, -27.2, 0.13), Triple(7_209L, -25.6, 0.15), Triple(10_638L, -22.9, 0.18),
        Triple(14_066L, -19.6, 0.31), Triple(17_495L, -22.1, 0.18), Triple(20_923L, -19.5, 0.20), Triple(24_352L, -21.1, 0.20),
        Triple(27_781L, -18.5, 0.32), Triple(31_209L, -21.2, 0.19), Triple(34_638L, -19.1, 0.22), Triple(38_066L, -17.4, 0.27),
        Triple(41_495L, -13.0, 0.66), Triple(44_923L, -12.3, 0.69),
    ).zipWithNext { (s, l, d), (e, _, _) -> BarFeature(startMs = s, endMs = e, lufs = l, drumEnergy = d) }

    @Test
    fun findsTheNextRiseOfB() {
        assertEquals(14_066L, DjBridgePlanner.bRiseIn(legends, fromMs = 8_000L, toMs = 30_000L))
        // Los altibajos de un compás no son una subida (27,8 s: +1,8 dB); la siguiente, la entrada del ritmo a los 41,5 s.
        assertEquals(41_495L, DjBridgePlanner.bRiseIn(legends, fromMs = 20_000L, toMs = 45_000L))
    }

    @Test
    fun noRiseInsideTheWindow() {
        assertNull(DjBridgePlanner.bRiseIn(legends, fromMs = 8_000L, toMs = 12_000L))
        assertNull(DjBridgePlanner.bRiseIn(emptyList(), fromMs = 0L, toMs = 60_000L))
    }
}
