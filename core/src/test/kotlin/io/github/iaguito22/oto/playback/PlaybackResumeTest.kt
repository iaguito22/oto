package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.dj.DjMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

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

    @Test
    fun switchingSongWithinSameQueueOnlyWritesPositionFile() {
        val dir = Files.createTempDirectory("oto-resume-split").toFile()
        try {
            val resumeFile = PlaybackResume.file(dir)
            val posFile = PlaybackResume.positionFile(dir)
            val base = ResumeState(
                songs(20), index = 2, positionMs = 10_000L, shuffle = true, repeatMode = 1,
                durationMs = 200_000L, listId = "pl1", source = Source("LISTA", "Favoritas"),
                original = songs(20).map { it.id }, manual = setOf(4), auto = setOf("id19"),
            )
            var saved = PlaybackResume.saveSplit(resumeFile, posFile, base, previous = null)
            assertEquals(base, saved)
            val oldMtime = 1_600_000_000_000L
            assertTrue(resumeFile.setLastModified(oldMtime))
            val initialResume = resumeFile.readText()

            val next = base.copy(index = 9, positionMs = 42_000L, durationMs = 195_000L)
            saved = PlaybackResume.saveSplit(resumeFile, posFile, next, previous = saved)
            assertEquals(base, saved)
            assertEquals(oldMtime, resumeFile.lastModified())
            assertEquals(initialResume, resumeFile.readText())
            assertTrue(posFile.length() in 1..120)
            assertEquals(next, PlaybackResume.readWithPosition(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fallbackWhenPositionFileIsMissingCorruptOrMismatched() {
        val dir = Files.createTempDirectory("oto-resume-fallback").toFile()
        try {
            val resumeFile = PlaybackResume.file(dir)
            val posFile = PlaybackResume.positionFile(dir)
            val base = ResumeState(songs(5), index = 1, positionMs = 33_000L, durationMs = 180_000L)
            PlaybackResume.write(resumeFile, base)

            // Ausente
            assertEquals(base, PlaybackResume.readWithPosition(dir))
            // Corrupto / truncado
            posFile.writeText("""{"id":"id3","index":3,"pos""")
            assertEquals(base, PlaybackResume.readWithPosition(dir))
            // ID no coincide
            posFile.writeText("""{"id":"otro","index":3,"position":5000,"duration":100000}""")
            assertEquals(base, PlaybackResume.readWithPosition(dir))
            // Índice fuera de rango
            posFile.writeText("""{"id":"id4","index":99,"position":5000,"duration":100000}""")
            assertEquals(base, PlaybackResume.readWithPosition(dir))
            // Falta campo obligatorio
            posFile.writeText("""{"id":"id3","position":5000}""")
            assertEquals(base, PlaybackResume.readWithPosition(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun queueAndModeChangesRewriteFullResumeFile() {
        val dir = Files.createTempDirectory("oto-resume-struct").toFile()
        try {
            val resumeFile = PlaybackResume.file(dir)
            val posFile = PlaybackResume.positionFile(dir)
            val base = ResumeState(songs(5), index = 1, positionMs = 10_000L, shuffle = false, repeatMode = 0)
            val cases = listOf(
                base.copy(songs = songs(6)), // añadir
                base.copy(songs = songs(4)), // quitar
                base.copy(songs = base.songs.reversed()), // reordenar
                base.copy(shuffle = true), // shuffle
                base.copy(repeatMode = 2), // repeat
                base.copy(radioSeed = "id0"), // radio
                base.copy(djMode = DjMode.Club, djGenre = "House"), // DJ
                base.copy(source = Source("LISTA", "Otra")), // origen
                base.copy(manual = setOf(2)), // manual
                base.copy(auto = setOf("id4")), // auto
                base.copy(original = base.songs.map { it.id }.reversed()), // orden original
            )
            for (next in cases) {
                PlaybackResume.write(resumeFile, base)
                val oldMtime = 1_600_000_000_000L
                assertTrue(resumeFile.setLastModified(oldMtime))
                val updated = PlaybackResume.saveSplit(resumeFile, posFile, next, previous = base)
                assertEquals(next, updated)
                assertNotEquals("Debe reescribir playback-resume.json", oldMtime, resumeFile.lastModified())
                assertEquals(next, PlaybackResume.read(resumeFile))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun changingQueueWithoutPositionDeletesStalePositionFile() {
        val dir = Files.createTempDirectory("oto-resume-stale").toFile()
        try {
            val resumeFile = PlaybackResume.file(dir)
            val posFile = PlaybackResume.positionFile(dir)
            val base = ResumeState(songs(5), index = 1, positionMs = 33_000L, durationMs = 180_000L)
            PlaybackResume.saveSplit(resumeFile, posFile, base, previous = null)
            assertTrue(posFile.isFile)

            val djOnly = ResumeState(emptyList(), index = 0, positionMs = 0L, djMode = DjMode.Club, djGenre = "House")
            PlaybackResume.saveSplit(resumeFile, posFile, djOnly, previous = base)
            assertFalse("playback-position.json antiguo debe borrarse", posFile.exists())
            assertEquals(djOnly, PlaybackResume.readWithPosition(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun failedFullQueueWriteKeepsPreviousPositionAndReturnsPrevious() {
        val dir = Files.createTempDirectory("oto-resume-writefail").toFile()
        try {
            val unwritableResume = java.io.File(dir, "resume-dir").apply { mkdirs() }
            val posFile = PlaybackResume.positionFile(dir)
            val previous = ResumeState(songs(5), index = 1, positionMs = 33_000L, durationMs = 180_000L)
            val prevPos = previous.position()!!
            PlaybackResume.writePosition(posFile, prevPos)
            val prevPosText = posFile.readText()

            val next = ResumeState(songs(6), index = 4, positionMs = 99_000L, durationMs = 200_000L)
            val saved = PlaybackResume.saveSplit(unwritableResume, posFile, next, previous = previous)
            assertEquals(previous, saved)
            assertEquals(prevPosText, posFile.readText())
            assertEquals(prevPos, PlaybackResume.readPosition(posFile))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun compatibleWith250Format() {
        val dir = Files.createTempDirectory("oto-resume-250").toFile()
        try {
            val resumeFile = PlaybackResume.file(dir)
            val posFile = PlaybackResume.positionFile(dir)
            // 1. playback-resume.json escrito por 2.5.0 sin playback-position.json
            val legacyJson = """{"v":1,"index":2,"position":15000,"shuffle":true,"repeat":1,"duration":210000,"songs":[{"id":"a","title":"A","artist":"X"},{"id":"b","title":"B","artist":"Y"},{"id":"c","title":"C","artist":"Z"}]}"""
            resumeFile.writeText(legacyJson)
            val restored = PlaybackResume.readWithPosition(dir)!!
            assertEquals("c", restored.current?.id)
            assertEquals(2, restored.index)
            assertEquals(15_000L, restored.positionMs)
            assertEquals(210_000L, restored.durationMs)
            assertTrue(restored.shuffle)
            assertEquals(1, restored.repeatMode)

            // 2. playback-position.json escrito por 2.5.0 (sin campo duration), mismo índice -> conserva durationMs
            posFile.writeText("""{"id":"c","index":2,"position":44000}""")
            val sameIdx = PlaybackResume.readWithPosition(dir)!!
            assertEquals(44_000L, sameIdx.positionMs)
            assertEquals(210_000L, sameIdx.durationMs)

            // 3. playback-position.json sin duration, distinto índice -> no arrastra la duración de la canción anterior
            posFile.writeText("""{"id":"a","index":0,"position":9000}""")
            val diffIdx = PlaybackResume.readWithPosition(dir)!!
            assertEquals(0, diffIdx.index)
            assertEquals("a", diffIdx.current?.id)
            assertEquals(9_000L, diffIdx.positionMs)
            assertEquals(0L, diffIdx.durationMs)

            // 4. Lo que escribe la nueva versión sigue teniendo el esquema v1 intacto
            assertFalse(PlaybackResume.encode(restored).isBlank())
            assertEquals(restored, PlaybackResume.decode(PlaybackResume.encode(restored)))
        } finally {
            dir.deleteRecursively()
        }
    }
}
