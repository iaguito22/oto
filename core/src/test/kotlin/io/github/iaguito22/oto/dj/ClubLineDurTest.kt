package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClubLineDurTest {
    // Everybody Dies In Their Nightmares → Cold (ronda 51, «corta la letra», «voz de A brusca»): mashup de 10 775 ms con
    // la voz de A desde los 84 695 ms; su verso de 92 060–95 750 ms pasaba del final y A se callaba antes de empezarlo.
    private val lines = listOf(84_760L..87_370L, 87_670L..91_200L, 92_060L..95_750L, 96_100L..99_000L)
    private val beatMs = 500.0

    @Test
    fun aMashupWithTheVoiceOfAGrowsUntilALineThatCrossesItsEndCanFinish() {
        val len = DjBridgePlanner.clubLineDur(lines, 84_695L, 10_775L, 1.0, 28_000L, beatMs, 200_000L)
        val lineEnd = 95_750L - 84_695L
        assertTrue("dura $len ms", len > lineEnd)
        // El verso acaba antes del 88 % (queda sitio para el relevo de voces) y el mashup va a compases enteros.
        assertTrue("el verso acaba al ${100 * lineEnd / len} %", lineEnd <= 0.88 * len)
        assertEquals(0L, len % 2_000L)
    }

    @Test
    fun itStaysTheSameIfALineEndsInTimeIfThereIsNoRoomOrNoLyrics() {
        // Con 8 s, el relevo cae entre dos versos (91 200–92 060 ms).
        assertEquals(8_000L, DjBridgePlanner.clubLineDur(lines, 84_695L, 8_000L, 1.0, 28_000L, beatMs, 200_000L))
        assertEquals(10_775L, DjBridgePlanner.clubLineDur(lines, 84_695L, 10_775L, 1.0, 12_000L, beatMs, 200_000L))
        assertEquals(10_775L, DjBridgePlanner.clubLineDur(lines, 84_695L, 10_775L, 1.0, 28_000L, beatMs, 96_000L))
        assertEquals(10_775L, DjBridgePlanner.clubLineDur(emptyList(), 84_695L, 10_775L, 1.0, 28_000L, beatMs, 200_000L))
        // Un verso que pasa menos de un pulso del 90 % lo resuelve el relevo: 20 000 ms, verso hasta 18 300 (90 % = 18 000).
        assertEquals(20_000L, DjBridgePlanner.clubLineDur(listOf(10_000L..18_300L), 0L, 20_000L, 1.0, 28_000L, beatMs, 200_000L))
    }
}
