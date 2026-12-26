package io.github.iaguito22.oto.desktop.playback

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.sun.net.httpserver.HttpServer
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.YouTubeCatalog
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.playback.InnerTubeXPlayer
import io.github.iaguito22.oto.playback.Quality
import io.github.iaguito22.oto.playback.Tier
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.*

/** Un corte de red dejaba el PC parado hasta que pulsabas; y lo que ya estaba guardado no sonaba sin conexión. */
class PlaybackRecoveryTest {
    @Test fun distingueLaRedDeLaCancion() {
        fun f(e: Throwable) = PlaybackRecovery.classify(e)
        assertEquals(PlaybackRecovery.Failure.Network, f(java.net.UnknownHostException("music.youtube.com")))
        assertEquals(PlaybackRecovery.Failure.Network, f(RuntimeException(java.net.SocketTimeoutException())))
        assertEquals(PlaybackRecovery.Failure.Network, f(java.io.EOFException("a medias")))
        assertEquals(PlaybackRecovery.Failure.Network, f(StreamRejected(503, "")))
        assertEquals(PlaybackRecovery.Failure.Rejected, f(StreamRejected(403, "")))
        assertEquals(PlaybackRecovery.Failure.Song, f(IllegalStateException("This track is unavailable")))
        assertEquals(PlaybackRecovery.Failure.Other, f(java.nio.file.FileSystemException("x", null, "no queda espacio")))
        assertEquals(PlaybackRecovery.Failure.Other, f(IllegalStateException("ffplay: 1")))
    }

    @Test fun sinRedNoSeRindeYConLoDemasSi() {
        val net = (1..7).map { PlaybackRecovery.waitMs(PlaybackRecovery.Failure.Network, it) }
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L, 30_000L), net)
        assertEquals(listOf(500L, 500L, 500L, null), (1..4).map { PlaybackRecovery.waitMs(PlaybackRecovery.Failure.Rejected, it) })
        assertNull(PlaybackRecovery.waitMs(PlaybackRecovery.Failure.Song, 1))
    }

    @Test fun siVuelveLaRedNoEsperaElResto() = runBlocking {
        var checks = 0
        val t = System.nanoTime()
        PlaybackRecovery.await(60_000, stepMs = 5) { ++checks > 4 }
        assertTrue((System.nanoTime() - t) / 1_000_000 < 5_000)
    }

    @Test fun laCacheSabeSuVolumenYNoDaTrozos() {
        val dir = Files.createTempDirectory("oto-indice").toFile()
        val audio = File(dir, "audio").apply { mkdirs() }
        fun file(name: String, bytes: Int = 70_000) = File(audio, name).writeBytes(ByteArray(bytes))
        val index = AudioCacheIndex(audio)
        file("a.webm"); file("b~l.m4a"); file("oto-audio-1.part"); file("corta.m4a", 10)
        assertNull("sin volumen conocido no vale con conexión", index.ready("a", Tier.High))
        assertNotNull(index.any("a"))
        index.put("a", Quality("opus", 160_000, null), -3.5)
        index.put("b~l", Quality("mp4a", null, 44_100), null)
        val again = AudioCacheIndex(audio)
        assertEquals(-3.5, again.ready("a", Tier.High)!!.loudnessDb!!, 0.0)
        assertEquals(Quality("opus", 160_000, null), again.ready("a", Tier.Low)!!.quality)
        assertNull("con calidad alta no se conforma con la baja", again.ready("b", Tier.High))
        assertNotNull(again.ready("b", Tier.Low))
        assertNotNull(again.any("b"))
        assertNull(again.any("corta"))
        dir.deleteRecursively()
    }

    private fun wav(seconds: Int): ByteArray {
        val format = AudioFormat(48000f, 16, 1, true, false)
        return ByteArrayOutputStream().also { out ->
            AudioInputStream(ByteArrayInputStream(ByteArray(96_000 * seconds)), format, 48000L * seconds).use { AudioSystem.write(it, AudioFileFormat.Type.WAVE, out) }
        }.toByteArray()
    }

    private fun stream(url: String, bytes: Int) = InnerTubeXPlayer.Stream(url, emptyMap(), "PRUEBA", 3600, false, 0, false, -2.0, bytes.toLong(), Quality("mp4a", 128_000, 48_000), 140, null)

    private fun withPlayer(test: suspend CoroutineScope.(DesktopPlayerConnection, String, ByteArray, AtomicInteger) -> Unit) = runBlocking {
        val root = Files.createTempDirectory("oto-recupera").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        OtoDirs.init(root, File(root, "cache"))
        val body = wav(3)
        val rejections = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/audio") { ex ->
            if (rejections.getAndDecrement() > 0) { ex.sendResponseHeaders(403, -1); ex.close() }
            else { ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) } }
        }
        server.start()
        val prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "prefs.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "lists.preferences_pb") }),
        )
        val player = DesktopPlayerConnection(prefs, Plays(File(root, "plays")), YouTubeCatalog(File(root, "dj")),
            LyricsStore(File(root, "lyrics")), DesktopDownloads(prefs, scope), scope)
        player.recoveryWaitMs = { f, n -> PlaybackRecovery.waitMs(f, n)?.let { 20L } }
        try { withTimeout(40_000) { test(player, "http://127.0.0.1:${server.address.port}/audio", body, rejections) } }
        finally { server.stop(0); scope.cancel(); delay(200); root.deleteRecursively() }
    }

    private val songs = listOf(Heard("a", "Una", "x", null).toSong(), Heard("b", "Dos", "x", null).toSong())
    private suspend fun DesktopPlayerConnection.loaded() = state.first { !it.buffering && it.durationMs > 0 && it.error == null }

    @Test fun trasUnCorteSigueSolaPorDondeIba() = withPlayer { player, url, body, _ ->
        val calls = AtomicInteger()
        player.resolveStream = { _, _ -> if (calls.incrementAndGet() < 4) Result.failure(IOException("sin red")) else Result.success(stream(url, body.size)) }
        player.prepareTransfer(songs, 0, 1_500, false)
        assertEquals("a", player.loaded().id)
        assertEquals(4, calls.get())
        assertEquals(1_500L, player.positionMs.first { it > 0 })
        assertFalse("en pausa, como estaba", player.state.value.playing)
    }

    @Test fun siNadieContestaSeAvisaALaPrimeraYSigueSola() = withPlayer { player, url, body, _ ->
        val calls = AtomicInteger()
        val back = CompletableDeferred<Unit>()
        player.resolveStream = { _, _ ->
            if (calls.incrementAndGet() == 1) Result.failure(java.net.SocketTimeoutException("YouTube no contesta"))
            else { back.await(); Result.success(stream(url, body.size)) }
        }
        player.recoveryWaitMs = { _, _ -> 1_000L }
        player.prepareTransfer(songs, 0, 0, false)
        player.state.first { it.error == PlaybackNotice.Offline }
        assertEquals(1, calls.get())
        back.complete(Unit)
        assertEquals("a", player.loaded().id)
    }

    @Test fun unaDireccionRechazadaSePideOtraVez() = withPlayer { player, url, body, rejections ->
        rejections.set(2)
        val calls = AtomicInteger()
        player.resolveStream = { _, _ -> calls.incrementAndGet(); Result.success(stream(url, body.size)) }
        player.prepareTransfer(songs, 0, 0, false)
        assertEquals("a", player.loaded().id)
        assertEquals(3, calls.get())
    }

    @Test fun loGuardadoSuenaSinPreguntarALaRed() = withPlayer { player, url, body, _ ->
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        player.resolveStream = { id, _ -> asked += id; Result.success(stream(url, body.size)) }
        player.prepareTransfer(songs, 0, 0, false)
        player.loaded()
        player.resolveStream = { id, _ -> asked += id; Result.failure(IOException("sin red")) }
        player.prepareTransfer(songs, 1, 0, false)
        player.state.first { it.id == "b" }
        player.prepareTransfer(songs, 0, 700, false)
        player.state.first { it.id == "a" && !it.buffering && it.durationMs > 0 }
        assertEquals("la segunda vez no se pide", 1, asked.count { it == "a" })
    }

    @Test fun pausarMientrasReintentaLoParaYAlDarleSigue() = withPlayer { player, _, _, _ ->
        val calls = AtomicInteger()
        player.resolveStream = { _, _ -> calls.incrementAndGet(); Result.failure(IOException("sin red")) }
        player.playLocal(LocalPlaylist("l", "Lista", songs.map { it.toHeard() }), 0, false)
        val waiting = player.state.first { it.error != null }
        assertTrue(waiting.buffering && waiting.playing)
        player.setPlaying(false)
        delay(100)
        val n = calls.get()
        delay(200)
        assertEquals(n, calls.get())
        assertFalse(player.state.value.buffering)
        player.setPlaying(true)
        while (calls.get() < n + 2) delay(5)
        player.setPlaying(false)
    }

    @Test fun errorDeResolucionNuncaEsNuloNiTecnicoEnIngles() {
        assertEquals(LoadProblem.Rejected.text, playbackResolveError(RuntimeException(), songUnplayable = true, failures = 1))
        val unavailable = playbackResolveError(IllegalStateException("Video unavailable"), songUnplayable = true, failures = 1)
        assertEquals(LoadProblem.Rejected.text, unavailable)
        assertFalse(unavailable.contains("Video unavailable"))
        assertEquals(PlaybackNotice.Failed, playbackResolveError(ExplainedException(""), songUnplayable = true, failures = 1))
        val many = UnplayableTracks.MAX_SKIPS_IN_A_ROW + 1
        assertEquals(PlaybackNotice.noAudio(many), playbackResolveError(RuntimeException("boom"), songUnplayable = true, failures = many))
    }

    /** Sin mezclas nadie preparaba la siguiente: se pedía al acabar la anterior, con su silencio. */
    @Test fun sinMezclasLaSiguienteYaEstaBajada() = withPlayer { player, url, body, _ ->
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val prefs = player.javaClass.getDeclaredField("prefs").apply { isAccessible = true }.get(player) as Prefs
        prefs.setRamSaver(true)
        // El primer intento de la siguiente coge un corte: se repite solo mientras está puesta la primera.
        player.resolveStream = { id, _ -> asked += id; if (id == "b" && asked.count { it == "b" } == 1) Result.failure(IOException("corte")) else Result.success(stream(url, body.size)) }
        player.prepareTransfer(songs, 0, 0, false)
        assertEquals("a", player.loaded().id)
        val saved = File(OtoDirs.cacheDir, "audio/b.m4a")
        while (saved.length() != body.size.toLong()) delay(20)
        assertEquals("sigue la primera", "a", player.state.value.id)
        assertEquals(listOf("a", "b", "b"), asked)
        player.resolveStream = { id, _ -> asked += id; Result.failure(IOException("sin red")) }
        player.next()
        player.state.first { it.id == "b" && !it.buffering && it.durationMs > 0 && it.error == null }
        assertEquals("no se vuelve a pedir", 1, asked.count { it == "a" })
        assertEquals("no se vuelve a pedir", 2, asked.count { it == "b" })
    }

    @Test fun saltarALaSiguienteAMedioBajarNoLaPideOtraVez() = withPlayer { player, url, body, _ ->
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val prefs = player.javaClass.getDeclaredField("prefs").apply { isAccessible = true }.get(player) as Prefs
        prefs.setRamSaver(true)
        val file = File(OtoDirs.filesDir, "b.wav").apply { writeBytes(body) }
        AudioServer(file, 60_000).use { slow ->
            player.resolveStream = { id, _ -> asked += id; Result.success(stream(if (id == "b") slow.url() else url, body.size)) }
            player.prepareTransfer(songs, 0, 0, false)
            assertEquals("a", player.loaded().id)
            while (slow.sent.get() < 60_000) delay(10)
            player.next()
            player.state.first { it.id == "b" && !it.buffering && it.durationMs > 0 && it.error == null }
            assertEquals("una sola petición", 1, asked.count { it == "b" })
            assertEquals("y sigue por donde iba", listOf(0L), slow.froms.toList())
        }
    }

    @Test fun laSiguienteNoCompiteConLaQueSuena() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val running = java.util.concurrent.CopyOnWriteArraySet<String>()
        val ahead = NextAhead(scope) { id -> running += id; try { awaitCancellation() } finally { running -= id } }
        suspend fun settles(vararg ids: String) = withTimeout(5_000) { while (running != ids.toSet()) delay(5) }
        ahead.update("a", loaded = false, next = "b"); delay(50); settles()
        ahead.update("a", loaded = true, next = "b"); settles("b")
        // Se saltó a ella a medio bajar: sigue, y la de detrás espera.
        ahead.update("b", loaded = false, next = "c"); delay(50); settles("b")
        ahead.update("b", loaded = true, next = "c"); settles("c")
        // Otra canción sin cargar, o una mezcla que ya la prepara: se deja.
        ahead.update("x", loaded = false, next = "y"); settles()
        ahead.update("x", loaded = true, next = "y"); settles("y")
        ahead.update("x", loaded = true, next = null); settles()
        scope.cancel()
    }
}
