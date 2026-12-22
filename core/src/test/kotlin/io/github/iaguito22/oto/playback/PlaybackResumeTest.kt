package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.dj.DjMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackResumeTest {

    private fun songs(n: Int) = (0 until n).map { Heard("id$it", "Canción $it", "Artista", if (it % 2 == 0) "https://x/$it" else null) }

    @Test
    fun listSurvivesRoundTrip() {
        val state = ResumeState(songs(5), index = 3, positionMs = 61_000L, shuffle = true, repeatMode = 2, radioSeed = "id0")
        assertEquals(state, PlaybackResume.decode(PlaybackResume.encode(state)))
    }

    @Test
    fun djSurvivesRoundTrip() {
        val state = ResumeState(songs(1), index = 0, positionMs = 5_000L, djMode = DjMode.Adhd, djGenre = "Reguetón")
        val back = PlaybackResume.decode(PlaybackResume.encode(state))!!
        assertEquals(DjMode.Adhd, back.djMode)
        assertEquals("Reguetón", back.djGenre)
        assertEquals("id0", back.current?.id)
    }

    @Test
    fun desktopDetailsSurviveRoundTrip() {
        val state = ResumeState(songs(4), index = 1, positionMs = 9_000L, shuffle = true, repeatMode = 2, durationMs = 200_000L,
            listId = "lista", source = Source("DESDE TU LISTA", "Rock", local = "lista"), original = listOf("id3", "id0", "id1", "id2"),
            manual = setOf(2), auto = setOf("id3"))
        assertEquals(state, PlaybackResume.decode(PlaybackResume.encode(state)))
    }

    @Test
    fun rewritingReplacesTheFile() {
        val file = java.io.File.createTempFile("oto-resume", ".json")
        PlaybackResume.write(file, ResumeState(songs(5), 3, 1_000L))
        PlaybackResume.write(file, ResumeState(songs(2), 1, 2_000L))
        assertEquals(ResumeState(songs(2), 1, 2_000L), PlaybackResume.read(file))
        assertEquals(false, java.io.File(file.path + ".tmp").exists())
        file.delete()
    }

    @Test
    fun brokenOrEmptyFileResumesNothing() {
        assertNull(PlaybackResume.decode("{roto"))
        assertNull(PlaybackResume.decode("""{"songs":[]}"""))
    }

    @Test
    fun indexOutOfRangeIsClamped() {
        val back = PlaybackResume.decode(PlaybackResume.encode(ResumeState(songs(3), index = 2, positionMs = 0)).replace("\"index\":2", "\"index\":9"))!!
        assertEquals(2, back.index)
    }

    @Test
    fun longQueueKeepsAllSongs() {
        val all = songs(1_000)
        val (kept, at) = PlaybackResume.window(all, 900)
        assertEquals(all, kept)
        val state = ResumeState(kept, at, 12345L, shuffle = true, repeatMode = 2)
        assertEquals(state, PlaybackResume.decode(PlaybackResume.encode(state)))
        assertEquals("id900", kept[at].id)
        val (start, atStart) = PlaybackResume.window(all, 3)
        assertEquals("id3", start[atStart].id)
        val (end, atEnd) = PlaybackResume.window(all, 999)
        assertEquals("id999", end[atEnd].id)
    }

    @Test
    fun shortQueueIsKeptWhole() {
        val (kept, at) = PlaybackResume.window(songs(10), 4)
        assertEquals(10, kept.size)
        assertEquals(4, at)
    }
}
