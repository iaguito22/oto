package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.Word
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * DJ Club, mashup con la voz de A: el cruce dura hasta que A acaba su estrofa. Iago, 12/12 (Loba → Training Season):
 * «la voz de Loba sonaba muy bien sobre el beat de Training Season, se podría dejar acabar el verso de Loba». Los tiempos
 * son los del final de Loba (122 BPM): el cruce de 13,1 s empezaba en 171,7 s y su última frase acaba en 183,6 s (91 %).
 */
class ClubVerseTest {
    private val beatMs = 60_000.0 / 122.0
    private val bar = 4.0 * beatMs

    private fun voice(vararg lines: LongRange) = DjBridgePlanner.Voice.of(
        Lyrics.Synced(lines.map { Line(it.first, it.last, listOf(Word(it.first, it.last, "la", space = true))) }, "prueba"),
        emptyList(),
    )

    private val loba = voice(165_360L..170_020L, 177_460L..180_840L, 181_290L..183_595L)

    private fun dur(v: DjBridgePlanner.Voice?, start: Long = 171_683L, d: Long = 13_143L, durA: Long = 188_760L) =
        DjBridgePlanner.clubVerseDur(v, start, d, 1.0, 28_000L, beatMs, durA)

    @Test
    fun theMashupLastsUntilAFinishesItsVerse() {
        val d = dur(loba)
        // Compases enteros y la última palabra de A hacia el 82 % (el relevo de voces corta entre el 66 y el 90 %).
        assertEquals("compases enteros", 0.0, (d / bar) - Math.round(d / bar), 0.01)
        val at = (183_595L - 171_683L).toDouble() / d
        assertEquals("A acaba al ${"%.0f".format(at * 100)} % del cruce de $d ms", 0.80, at, 0.06)
    }

    @Test
    fun itStaysAsItWasWhenAFinishesInTimeOrThereIsNoRoom() {
        assertEquals("A ya acaba al 80 %", 16_000L, dur(voice(170_000L..183_400L), start = 170_000L, d = 16_000L))
        assertEquals("A no canta en la mitad", 13_143L, dur(voice(171_700L..174_000L, 183_000L..184_500L)))
        assertEquals("sin sitio antes del final de A", 13_143L, dur(loba, durA = 186_000L))
        assertEquals("A canta sin respiro más allá de 28 s", 13_143L, dur(voice(171_000L..210_000L)))
        assertEquals("sin letra", 13_143L, dur(null))
    }
}
