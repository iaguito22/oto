package io.github.iaguito22.oto.dj

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ronda 46 (14/12): FIRESTARTER → AmEN! (mashup de Club, 2: «la letra de la intro de B no queda bien con el beat de A
 * porque la intro de B no va a ritmo»). Los primeros compases medidos de AmEN! duraban 1,6 / 3,5 / 4,3 / 2,6 s y luego
 * 3,4 s fijos. Un mashup no entra en B donde su rejilla no es estable.
 */
class ClubSteadyGridTest {
    private fun bars(vararg lengths: Long): List<BarFeature> {
        var t = 0L
        return lengths.map { d -> BarFeature(startMs = t, endMs = t + d).also { t += d } }
    }

    private val amen = bars(1_580, 3_460, 4_269, 2_571, 3_429, 3_429, 3_428, 3_429, 3_429, 3_429, 3_428, 3_429)

    @Test
    fun anIntroWithAnUnsteadyGridIsNoMashupEntry() {
        assertFalse(DjBridgePlanner.steadyGridFrom(amen, entryMs = 0L))
        assertFalse(DjBridgePlanner.steadyGridFrom(amen, entryMs = 5_040L))
    }

    @Test
    fun onceTheGridSettlesBCanEnter() {
        assertTrue(DjBridgePlanner.steadyGridFrom(amen, entryMs = 11_880L))
        assertTrue(DjBridgePlanner.steadyGridFrom(bars(2_000, 2_000, 2_010, 1_990, 2_000), entryMs = 0L))
        // Sin compases medidos no se bloquea nada.
        assertTrue(DjBridgePlanner.steadyGridFrom(emptyList(), entryMs = 0L))
    }
}
