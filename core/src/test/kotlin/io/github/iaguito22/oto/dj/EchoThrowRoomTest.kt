package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DJ normal, rondas 34–38: las salidas con eco de la voz de A (`VocalEchoThrowA`) en las que B cantaba durante la cola
 * del eco sacaron 2, 3 y 2 (el eco pisaba la frase de B y se oía como un corte de las dos voces). Con la cola libre de
 * voz de B hubo 3 y 4. El eco solo vale si B deja hueco: se mide por palabras, no por líneas, porque una línea larga puede tener
 * segundos de instrumental antes de su primera palabra. Solo en el DJ normal: en Club un eco así sacó un 4 (ronda 24).
 */
class EchoThrowRoomTest {
    private fun line(start: Long, lineEnd: Long, vararg words: Pair<Long, Long>): Line =
        Line(start, lineEnd, words.mapIndexed { i, (s, e) -> Word(s, e, "w$i", true) })

    private fun lyrics(vararg lines: Line) = Lyrics.Synced(lines.toList(), "test")

    /** Palabras seguidas de [dur] ms cada [step] ms desde [from] hasta [to]. */
    private fun sung(from: Long, to: Long, dur: Long = 260L, step: Long = 300L): Array<Pair<Long, Long>> =
        (from until to step step).map { it to it + dur }.toTypedArray()

    @Test
    fun bStartsItsPhraseRightAfterTheEntrySoTheEchoHasNoRoom() {
        // B entra 47 ms antes de que empiece su frase y canta toda la cola.
        val b = lyrics(line(14_000L, 17_200L, *sung(14_000L, 17_200L)), line(17_969L, 20_700L, *sung(17_969L, 20_700L)))
        assertFalse(DjBridgePlanner.echoThrowHasRoomInB(DjMode.Normal, b, entryMs = 17_922L, tailMs = 3_500L))
    }

    @Test
    fun bIsMidPhraseAtTheEntrySoTheEchoHasNoRoom() {
        val b = lyrics(line(3_290L, 6_600L, *sung(3_290L, 6_600L)))
        assertFalse(DjBridgePlanner.echoThrowHasRoomInB(DjMode.Normal, b, entryMs = 4_171L, tailMs = 2_200L))
    }

    @Test
    fun aLongLineWhoseFirstWordComesLaterLeavesRoom() {
        // La línea «dura» de 2,9 s a 20 s, pero su primera palabra llega 5,9 s después de entrar B.
        val b = lyrics(line(2_940L, 20_000L, *sung(17_010L, 20_000L)))
        assertEquals(1.0, DjLyricMatcher.vocalOccupancyRatio(b, 11_067L, 14_227L)!!, 1e-9)
        assertEquals(0.0, DjLyricMatcher.sungWordOccupancy(b, 11_067L, 14_227L)!!, 1e-9)
        assertTrue(DjBridgePlanner.echoThrowHasRoomInB(DjMode.Normal, b, entryMs = 11_067L, tailMs = 3_160L))
    }

    @Test
    fun aShortPickupWordDoesNotBlockTheEcho() {
        val b = lyrics(line(5_000L, 9_000L, 6_480L to 6_900L, 8_000L to 8_600L))
        assertTrue(DjBridgePlanner.echoThrowHasRoomInB(DjMode.Normal, b, entryMs = 4_850L, tailMs = 2_200L))
    }

    @Test
    fun withoutLyricsTheEchoKeepsItsCurrentChance() {
        assertNull(DjLyricMatcher.sungWordOccupancy(null, 0L, 2_000L))
        assertTrue(DjBridgePlanner.echoThrowHasRoomInB(DjMode.Normal, null, entryMs = 32_194L, tailMs = 2_200L))
    }

    @Test
    fun overlappingWordsAndBackingVocalsAreNotCountedTwice() {
        val b = Lyrics.Synced(
            listOf(Line(0L, 2_000L, listOf(Word(0L, 1_000L, "a", true)), bg = listOf(Word(500L, 1_000L, "b", true)))),
            "test",
        )
        assertEquals(0.5, DjLyricMatcher.sungWordOccupancy(b, 0L, 2_000L)!!, 1e-9)
    }

    /**
     * Ronda 45 (14/12): los tres ecos cortos de Club (3,8–6,4 s) sacaron 2, 2 y 3: «se hace corta», «A se va de golpe»,
     * «entrada brusca de B», «no se juega con stems, es solo un fundido». Son la salida Club más frecuente del selector
     * real (83 de 312). En Club, A suelta su base en dos compases y B se abre en otros dos; el DJ normal no cambia.
     */
    @Test
    fun clubThrowsTheEchoOverTwoBarsEachSide() {
        assertEquals(2_000L to 2_200L, DjBridgePlanner.echoThrowSpan(DjMode.Normal, beatA = 500.0, beatB = 500.0))
        assertEquals(4_000L to 4_000L, DjBridgePlanner.echoThrowSpan(DjMode.Club, beatA = 500.0, beatB = 500.0))
        // Tempos lentos: dos compases, con un techo para no alargar de más (ni pedir stems de más).
        assertEquals(6_400L to 6_400L, DjBridgePlanner.echoThrowSpan(DjMode.Club, beatA = 900.0, beatB = 900.0))
        // 146 BPM: dos compases, 3,3 s. Por encima de 150 BPM el compás se cuenta a medio tempo (260 BPM = 130 BPM).
        assertEquals(3_288L to 3_288L, DjBridgePlanner.echoThrowSpan(DjMode.Club, beatA = 60_000.0 / 146, beatB = 60_000.0 / 146))
        assertEquals(DjBridgePlanner.echoThrowSpan(DjMode.Club, 60_000.0 / 130, 0.0).first,
            DjBridgePlanner.echoThrowSpan(DjMode.Club, 60_000.0 / 260, 0.0).first)
        // El renderer reconoce el eco largo por su duración: el más corto de Club pasa del más largo del DJ normal.
        assertTrue(DjBridgePlanner.echoThrowSpan(DjMode.Normal, 2_000.0, 2_000.0).first < DjBridgePlanner.ECHO_THROW_LONG_PICKUP_MS)
        assertTrue(DjBridgePlanner.echoThrowSpan(DjMode.Club, 60_000.0 / 200, 0.0).first > DjBridgePlanner.ECHO_THROW_LONG_PICKUP_MS)
    }

    /**
     * Ronda 48 (14/12): el relevo por capas de Club también necesita hueco en B. Con B cantando nada más entrar (a los
     * 0,7 s, en una cola de dos compases) sacó 3 y 3,5, «voces que chocan»; con B callada toda la cola (canta a los 5,8 s
     * de entrar, cola de 5,2 s) sacó 4,5.
     */
    @Test
    fun clubRelayPrefersAnEntryWhereBIsQuiet() {
        // No se descarta (la alternativa son cortes y fundidos, que pierden), pero cuesta más cuanto más canta B en la cola.
        val singsAtOnce = lyrics(line(690L, 5_460L, *sung(690L, 5_460L)), line(5_460L, 9_960L, *sung(5_460L, 9_960L)))
        assertTrue(DjBridgePlanner.echoThrowHasRoomInB(DjMode.Club, singsAtOnce, entryMs = 0L, tailMs = 5_400L))
        assertTrue(DjBridgePlanner.relaySungTail(singsAtOnce, entryMs = 0L, tailMs = 5_400L) > 0.6)
        val singsAfterTheTail = lyrics(line(11_340L, 13_800L, *sung(11_340L, 13_800L)))
        assertEquals(0.0, DjBridgePlanner.relaySungTail(singsAfterTheTail, entryMs = 5_577L, tailMs = 5_217L), 1e-9)
        assertEquals(0.0, DjBridgePlanner.relaySungTail(null, entryMs = 0L, tailMs = 5_400L), 1e-9)
    }

    /** El relevo largo de Club separa también la cola de B, para que B entre sin su voz mientras suena el eco de A. */
    @Test
    fun clubRelaySeparatesTheTailOfB() {
        fun spec(pickupMs: Long) = DjBridgeSpec(
            style = DjBridgeStyle.VocalCarryover, preRollStartMs = 96_200L, cueOutStartMs = 100_000L, cueOutEndMs = 100_000L + pickupMs,
            entryInMs = 20_000L, dryBResumeMs = 24_000L, transitionDurationMs = pickupMs + 4_000L, stemRole = StemTransitionRole.VocalEchoThrowA,
        )
        val (_, longB) = DjBridgeRenderer.transitionStemWindows(spec(4_000L))
        assertTrue(longB != null && longB.first <= 20_000L && longB.last >= 24_000L)
        // El eco corto del DJ normal no la necesita.
        assertNull(DjBridgeRenderer.transitionStemWindows(spec(2_000L)).second)
    }
}
