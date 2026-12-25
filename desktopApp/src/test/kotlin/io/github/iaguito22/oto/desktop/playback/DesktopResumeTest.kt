package io.github.iaguito22.oto.desktop.playback

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.YouTubeCatalog
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.playback.PlaybackResume
import io.github.iaguito22.oto.playback.ResumeState
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Cerrar Oto en el PC perdía la cola, la canción y el minuto. */
class DesktopResumeTest {
    private fun withDir(test: suspend CoroutineScope.(open: () -> DesktopPlayerConnection, dir: File, scope: CoroutineScope) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("oto-retoma").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        OtoDirs.init(root, File(root, "cache"))
        val prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "prefs.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "lists.preferences_pb") }),
        )
        val open = {
            DesktopPlayerConnection(prefs, Plays(File(root, "plays")), YouTubeCatalog(File(root, "dj")),
                LyricsStore(File(root, "lyrics")), DesktopDownloads(prefs, scope), scope)
                .apply { resolveStream = { _, _ -> Result.failure(IOException("sin red")) }; recoveryWaitMs = { _, _ -> 60_000L } }
        }
        try { withTimeout(30_000) { test(open, root, scope) } } finally { scope.cancel(); delay(200); root.deleteRecursively() }
    }

    private val list = LocalPlaylist("lista", "Rock", (0 until 12).map { Heard("s$it", "S$it", "Artista $it", null) })

    @Test fun vuelveLaColaEnPausaYSinPedirNada() = withDir { open, dir, scope ->
        val before = open()
        before.resolveStream = { _, _ -> awaitCancellation() }
        before.playLocal(list, 3, false)
        before.setShuffle(true); before.setLoop(LoopMode.All)
        before.skipTo(2)
        before.playNext(Heard("mia", "Mía", "Yo", null).toSong())
        val queue = before.queue.value
        DesktopResume(before, dir, scope).let { it.open(); it.save() }
        assertEquals(queue.map { it.id }, PlaybackResume.read(File(dir, "playback-resume.json"))?.songs?.map { it.id })
        // Lo último sabido del minuto va aparte.
        val id = before.state.value.id ?: queue[2].id
        File(dir, "playback-position.json").writeText("""{"id":"${queue[2].id}","index":2,"position":61000}""")

        val after = open()
        var asked = 0
        after.resolveStream = { _, _ -> asked++; Result.failure(IOException("sin red")) }
        DesktopResume(after, dir, scope).open()
        assertEquals(queue, after.queue.value)
        assertEquals(queue[2].id, after.state.value.id)
        assertEquals(id, after.state.value.id)
        assertFalse(after.state.value.playing || after.state.value.buffering)
        assertEquals(61_000L, after.position())
        assertEquals("Rock", after.source.value?.title)
        delay(300)
        assertTrue("los ajustes de listas nuevas no lo cambian", after.shuffle.value)
        assertEquals(LoopMode.All, after.loopMode.value)
        assertEquals("abrir no descarga", 0, asked)

        after.seekTo(90_000)
        assertEquals(90_000L, after.position())
        after.setPlaying(true)
        while (asked == 0) delay(5)
        delay(100)
        assertEquals(1, asked)
        assertEquals("si falla, no pierde el minuto", 90_000L, after.position())
        after.setPlaying(false)
        assertEquals("ni al pausar", 90_000L, after.position())

        after.setShuffle(false)
        val rest = after.queue.value.drop(4).map { it.id }
        assertEquals("sin aleatorio vuelve el orden de la lista", list.songs.map { it.id }.filter { it in rest }, rest)
    }

    @Test fun conElDjGuardaLaCancionYElModo() = withDir { open, dir, scope ->
        PlaybackResume.write(File(dir, "playback-resume.json"), ResumeState(listOf(Heard("a", "A", "x", null)), 0, 50_000, djMode = DjMode.Club))
        val player = open()
        val resume = DesktopResume(player, dir, scope)
        resume.open()
        assertEquals("a", player.state.value.id)
        assertEquals("el DJ empieza la canción de nuevo", 0L, player.position())
        resume.save()
        assertEquals("sin tocar nada, sigue siendo del DJ", DjMode.Club, PlaybackResume.read(File(dir, "playback-resume.json"))!!.djMode)
    }

    @Test fun noPisaLoQueYaSuenaNiGuardaAntesDeLeer() = withDir { open, dir, scope ->
        val file = File(dir, "playback-resume.json")
        PlaybackResume.write(file, ResumeState(list.songs, 5, 1_000))
        val player = open()
        val resume = DesktopResume(player, dir, scope)
        player.playLocal(LocalPlaylist("otra", "Otra", listOf(Heard("z", "Z", "x", null))), 0, false)
        resume.save()
        assertEquals("s5", PlaybackResume.read(file)!!.current?.id)
        resume.open()
        assertEquals(listOf("z"), player.queue.value.map { it.id })
        resume.save()
        assertEquals("z", PlaybackResume.read(file)!!.current?.id)
    }

    @Test fun cambiarDeCancionNoReescribeLaColaEntera() = withDir { open, dir, scope ->
        val resumeFile = File(dir, "playback-resume.json")
        val posFile = File(dir, "playback-position.json")
        val before = open()
        before.resolveStream = { _, _ -> awaitCancellation() }
        before.playLocal(list, 2, false)
        val writer = DesktopResume(before, dir, scope)
        writer.open()
        writer.save()
        val initialBytes = resumeFile.readText()
        val oldMtime = 1_600_000_000_000L
        assertTrue(resumeFile.setLastModified(oldMtime))

        before.skipTo(7)
        before.seekTo(45_000L)
        writer.save()

        val expectedQueue = before.queue.value
        val expectedId = expectedQueue[7].id
        assertEquals("no debe reescribir playback-resume.json", oldMtime, resumeFile.lastModified())
        assertEquals(initialBytes, resumeFile.readText())
        assertTrue("playback-position.json debe ser ligero", posFile.length() in 1..200)
        assertEquals(expectedId, PlaybackResume.readPosition(posFile)?.id)
        assertEquals(7, PlaybackResume.readPosition(posFile)?.index)
        assertEquals(45_000L, PlaybackResume.readPosition(posFile)?.positionMs)

        val after = open()
        DesktopResume(after, dir, scope).open()
        assertEquals(expectedQueue, after.queue.value)
        assertEquals(expectedId, after.state.value.id)
        assertEquals(7, after.state.value.index)
        assertEquals(45_000L, after.position())
    }

    @Test fun cambiosDeColaOShuffleReescribenLaColaEntera() = withDir { open, dir, scope ->
        val resumeFile = File(dir, "playback-resume.json")
        val player = open()
        player.resolveStream = { _, _ -> awaitCancellation() }
        player.playLocal(list, 1, false)
        player.setShuffle(false)
        val writer = DesktopResume(player, dir, scope)
        writer.open()
        writer.save()
        val oldMtime = 1_600_000_000_000L
        assertTrue(resumeFile.setLastModified(oldMtime))

        player.setShuffle(true)
        writer.save()
        assertNotEquals("shuffle sí reescribe playback-resume.json", oldMtime, resumeFile.lastModified())
        assertTrue(PlaybackResume.read(resumeFile)!!.shuffle)
    }

    @Test fun posicionCorruptaODesajustadaVuelveAlArchivoCompleto() = withDir { open, dir, scope ->
        val resumeFile = File(dir, "playback-resume.json")
        val posFile = File(dir, "playback-position.json")
        val base = ResumeState(list.songs, index = 4, positionMs = 12_000L, durationMs = 180_000L)
        PlaybackResume.write(resumeFile, base)

        posFile.writeText("{truncado")
        val afterCorrupt = open()
        DesktopResume(afterCorrupt, dir, scope).open()
        assertEquals("s4", afterCorrupt.state.value.id)
        assertEquals(12_000L, afterCorrupt.position())

        posFile.writeText("""{"id":"otra","index":7,"position":99000,"duration":200000}""")
        val afterMismatch = open()
        DesktopResume(afterMismatch, dir, scope).open()
        assertEquals("s4", afterMismatch.state.value.id)
        assertEquals(12_000L, afterMismatch.position())
    }
}
