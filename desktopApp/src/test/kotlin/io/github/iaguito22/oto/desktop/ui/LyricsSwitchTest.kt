package io.github.iaguito22.oto.desktop.ui

import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.Word
import org.junit.Assert.*
import org.junit.Test

class LyricsSwitchTest {
    private fun synced(text: String, source: String = "LRCLIB") =
        Lyrics.Synced(listOf(Line(start = 1_000, end = 3_000, words = listOf(Word(1_000, 3_000, text, space = false)))), source)

    @Test fun staleLyricsOfThePreviousSongAreNotShownUnderTheNewId() {
        val a = synced("de A")
        // El reproductor publica el id de B antes que su letra: durante ese instante sigue la de A.
        assertNull(lyricsForSong("B", a, ownerId = "A", ownerLyrics = a))
    }

    @Test fun newLyricsForTheNewSongAreShown() {
        val a = synced("de A")
        val b = synced("de B")
        assertSame(b, lyricsForSong("B", b, ownerId = "A", ownerLyrics = a))
    }

    @Test fun sameSongKeepsItsLyricsAndARepairReplacesThem() {
        val a = synced("de A")
        val repaired = synced("de A, reparada")
        assertSame(a, lyricsForSong("A", a, ownerId = "A", ownerLyrics = a))
        assertSame(repaired, lyricsForSong("A", repaired, ownerId = "A", ownerLyrics = a))
    }

    @Test fun firstSongAndMissingAreNeverHidden() {
        val a = synced("de A")
        assertSame(a, lyricsForSong("A", a, ownerId = null, ownerLyrics = null))
        // Missing es un objeto único: dos canciones sin letra comparten la misma instancia.
        assertSame(Lyrics.Missing, lyricsForSong("B", Lyrics.Missing, ownerId = "A", ownerLyrics = Lyrics.Missing))
        assertNull(lyricsForSong("B", null, ownerId = "A", ownerLyrics = a))
    }

    @Test fun transitionKeyChangesWithSongOrKindButNotWithARepair() {
        val a = synced("de A")
        val repaired = synced("de A, reparada")
        assertEquals(lyricsViewKey("A", a, loading = false), lyricsViewKey("A", repaired, loading = false))
        assertNotEquals(lyricsViewKey("A", a, loading = false), lyricsViewKey("B", a, loading = false))
        assertNotEquals(lyricsViewKey("A", null, loading = true), lyricsViewKey("A", a, loading = false))
        assertNotEquals(lyricsViewKey("A", Lyrics.Plain(listOf("x"), "LRCLIB"), loading = false), lyricsViewKey("A", a, loading = false))
    }
}
