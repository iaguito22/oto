package io.github.iaguito22.oto.lyrics

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** Letras de otra edición de la canción (#16): se descartan si no caben y se mueven si las de tu grabación lo dicen. */
class LyricsTimingTest {
    private val dir = kotlin.io.path.createTempDirectory("letras").toFile()

    @After fun clean() { dir.deleteRecursively() }

    private fun words(shift: Long = 0L, last: Long = 100_000L) = Lyrics.Synced(
        (listOf(10_000L, 20_000L, 30_000L, 40_000L, 50_000L, 60_000L, last)).mapIndexed { i, at ->
            Line(at + shift, at + shift + 2_000, listOf(Word(at + shift, at + shift + 900, "frase", true), Word(at + shift + 900, at + shift + 2_000, "numero$i", false)), real = true)
        }, "Apple Music")

    private fun sheet(secs: Double, shift: Long = 0L, jitter: Long = 0L) = secs to words(shift).lines.mapIndexed { i, l ->
        val d = if (i % 2 == 0) jitter else -jitter
        l.copy(start = l.start + d, end = l.end + d)
    }

    private val song = LyricsQuery("a", "Canción", "Artista", null, 120_000L)

    @Test fun lyricsThatKeepSingingAfterTheSongEndsAreFromAnotherVersion() {
        assertTrue(LyricsTiming.fits(words(), 120_000L))
        assertFalse(LyricsTiming.fits(words(last = 165_000L), 120_000L))
        assertTrue("sin duración no se puede saber", LyricsTiming.fits(words(last = 165_000L), 0L))
    }

    @Test fun lyricsFromAnotherEditionMoveToWhereYourRecordingSingsThem() {
        val sheets = listOf(sheet(120.0, -450), sheet(120.4, -430, 40), sheet(119.5, -480))
        assertEquals(-450L, LyricsTiming.shiftMs(words(), sheets, 120_000L))
    }

    @Test fun smallDifferencesBetweenSourcesAreLeftAlone() {
        assertEquals(0L, LyricsTiming.shiftMs(words(), List(4) { sheet(120.0, 150) }, 120_000L))
    }

    @Test fun withoutAgreementOrEnoughEvidenceNothingMoves() {
        assertEquals("solo dos", 0L, LyricsTiming.shiftMs(words(), List(2) { sheet(120.0, -450) }, 120_000L))
        assertEquals("duran otra cosa", 0L, LyricsTiming.shiftMs(words(), List(4) { sheet(126.0, -450) }, 120_000L))
        assertEquals("cada una dice una cosa", 0L, LyricsTiming.shiftMs(words(), listOf(sheet(120.0, -1_500), sheet(120.0, -450), sheet(120.0, 900), sheet(120.0, 2_000)), 120_000L))
        assertEquals("la distancia cambia de línea a línea", 0L, LyricsTiming.shiftMs(words(), List(4) { sheet(120.0, 900, 500) }, 120_000L))
    }

    @Test fun closingCreditsAreNotSung() {
        val credits = LyricsSource.parseYrc("[130000,900](130000,900,0)母带工程师 : Alguien")
        val sung = words().lines
        assertEquals(sung, LyricsSource.dropClosingCredits(sung + credits))
        val colon = LyricsSource.parseYrc("[130000,900](130000,400,0)She (130400,100,0)said: (130500,400,0)go")
        assertEquals("una frase con dos puntos se canta", sung + colon, LyricsSource.dropClosingCredits(sung + colon))
    }

    // ---- lo ya guardado ----

    /** Guarda [l] como la dejaba la 2.4.0: sin cotejar. */
    private fun savedByOldVersion(l: Lyrics) = runBlocking {
        LyricsStore(dir).put("a", l)
        val f = File(dir, "a.json")
        f.writeText(JSONObject(f.readText()).put("matchVersion", 3).toString())
    }

    private var asked = 0
    private fun store(answer: () -> LyricsSource.Fetched) = LyricsStore(dir, fetch = { _, _ -> asked++; answer() })

    @Test fun savedWordByWordLyricsAreCheckedOnce() = runBlocking {
        savedByOldVersion(words())
        val better = words(shift = -450)
        assertEquals(better, store { LyricsSource.Fetched(better, true) }.get(song).lyrics)
        assertEquals(better, store { error("ya estaba cotejada") }.get(song).lyrics)
        assertEquals(1, asked)
    }

    @Test fun withoutNetworkTheSavedOneStillShows() = runBlocking {
        savedByOldVersion(words())
        assertEquals(words(), store { throw IOException("sin red") }.get(song).lyrics)
        assertEquals("y se vuelve a cotejar otro día", words(-450), store { LyricsSource.Fetched(words(-450), true) }.get(song).lyrics)
    }

    @Test fun lyricsAdjustedByHandAreNotTouched() = runBlocking {
        savedByOldVersion(words())
        LyricsStore(dir).setOffset("a", 900L)
        assertEquals(words(), store { error("no se pide") }.get(song).lyrics)
        assertEquals(0, asked)
    }

    @Test fun aSavedLyricFromAnotherVersionIsReplaced() = runBlocking {
        savedByOldVersion(words(last = 165_000L))
        val right = Lyrics.Synced(words().lines.map { it.copy(real = false) }, "LRCLIB")
        assertEquals(right.lines.map { it.start }, (store { LyricsSource.Fetched(right, true) }.get(song).lyrics as Lyrics.Synced).lines.map { it.start })
    }

    @Test fun withoutTheDurationTheAnswerIsShownButNotSaved() = runBlocking {
        val s = store { LyricsSource.Fetched(words(), false) }
        assertEquals(words(), s.get(song.copy(durationMs = 0L)).lyrics)
        assertNull(LyricsStore(dir).cached("a"))
    }
}
