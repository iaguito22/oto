package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.LongAudio
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** «Busqué música para estudiar […] y no sonaba nada hasta 1 min»: una sesión de horas empieza como una canción. */
class LongAudioStartTest {
    private val root = Files.createTempDirectory("oto-largas").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val error = CompletableDeferred<Throwable>()
    private val outputs = java.util.concurrent.CopyOnWriteArrayList<FakeOutput>()
    private val engine = DesktopAudioEngine(File(root, "cache"), scope, {}, { error.complete(it) }).apply {
        outputForTest = { FakeOutput().also(outputs::add) }
    }
    private var server: AudioServer? = null

    @After fun close() { engine.stop(); server?.close(); scope.cancel(); Thread.sleep(100); root.deleteRecursively() }

    private fun serve(file: File, bytesPerSecond: Long) = AudioServer(file, bytesPerSecond, latencyMs = 40).also { server = it }

    private fun play(file: File, from: Long = 0L, durationMs: Long = HOUR, codec: String = "opus", play: Boolean = true) =
        engine.loadAndPlay("k", server!!.url(), emptyMap(), file.length(), durationMs, codec, play, from, "k")

    /** Lo que tarda en sonar pasado [ms], o null si no suena en [limitMs]. */
    private fun soundsAfter(ms: Long, limitMs: Long = 6_000): Long? = runBlocking {
        val t = System.nanoTime()
        withTimeoutOrNull(limitMs) {
            while (!(outputs.lastOrNull()?.isRunning == true && engine.currentPositionMs() > ms)) { check(!error.isCompleted) { error.getCompleted() }; delay(5) }
            (System.nanoTime() - t) / 1_000_000
        }
    }

    private fun assertSounds(why: String, ms: Long, limitMs: Long = 6_000) {
        val took = soundsAfter(ms, limitMs)
        println("LARGA\t$why\t${took ?: "nada en $limitMs"} ms\tbajado ${server!!.sent.get() / 1024} KB")
        assertNotNull("$why: no suena en $limitMs ms", took)
    }

    @Test fun startsAtOnceFromTheBeginning() { serve(hour!!, 1_000_000); play(hour!!); assertSounds("desde el principio", 0) }

    /** Los vídeos no siempre traen la duración en la búsqueda. */
    @Test fun startsAtOnceWithoutDuration() { serve(hour!!, 1_000_000); play(hour!!, durationMs = 0); assertSounds("sin duración", 0)
        runBlocking { withTimeoutOrNull(3_000) { while (engine.state.value.durationMs == 0L) delay(20) } }
        assertEquals(HOUR.toDouble(), engine.state.value.durationMs.toDouble(), 3_000.0)
    }

    @Test fun startsAtOnceInTheMiddle() { serve(hour!!, 1_000_000); play(hour!!, from = 40 * 60_000L); assertSounds("por en medio", 40 * 60_000L)
        assertTrue("suena donde se pidió: ${engine.currentPositionMs()}", engine.currentPositionMs() < 40 * 60_000L + 2_000)
    }

    @Test fun jumpsToAPartThatIsNotThereYet() { serve(hour!!, 1_000_000); play(hour!!); assertSounds("antes de saltar", 0)
        engine.seekTo(50 * 60_000L); assertSounds("tras saltar", 50 * 60_000L)
    }

    /** Apenas más rápida que la canción: antes esperaba a tenerla entera. */
    @Test fun aSlowConnectionDoesNotWaitForTheWholeFile() { serve(hour!!, 60_000); play(hour!!); assertSounds("conexión de 60 KB/s", 0, 9_000) }

    @Test fun anMp4WithItsIndexAtTheEndAlsoStarts() { serve(m4a!!, 1_000_000); play(m4a!!, codec = "mp4a"); assertSounds("m4a con el índice al final", 0) }

    /** Ni se baja entera ni gasta de golpe: lo que se va a oír en un rato. */
    @Test fun downloadsOnlyWhatIsAboutToSound() { serve(hour!!, 200_000_000); play(hour!!); assertSounds("conexión muy rápida", 0)
        Thread.sleep(3_000)
        val size = hour!!.length()
        val ahead = LongAudio.bytesFor(LongAudio.AHEAD_MS, size, HOUR)
        val limit = ahead + DOWNLOAD_CHUNK_BYTES + SOCKET_BYTES
        assertTrue("el límite no distinguiría una descarga entera: $limit de $size", limit < size / 2)
        val sent = server!!.sent.get()
        Thread.sleep(1_000)
        val more = server!!.sent.get() - sent
        println("LARGA\tpor delante\tbajado $sent de $size (${sent * 100 / size} %), límite $limit, en otro segundo $more")
        assertTrue("ha bajado $sent de $size, más de $limit", sent <= limit)
        // A esta velocidad la hora entera baja en 0,2 s: si sigue bajando es que no se ha parado.
        assertTrue("sigue bajando: $more en un segundo", more <= 2 * DOWNLOAD_CHUNK_BYTES)
    }

    /** La siguiente de la cola: lista para mezclar sin bajarla entera. */
    @Test fun theNextOneIsReadyWithoutDownloadingItAll() { serve(hour!!, 20_000_000); play(hour!!, play = false)
        val ready = runBlocking { withTimeoutOrNull(6_000) { while (engine.state.value.buffering) delay(10); true } }
        assertEquals(true, ready)
        Thread.sleep(1_000)
        val part = server!!.sent.get().toDouble() / hour!!.length()
        assertTrue("ha bajado ${(part * 100).toInt()} % para prepararla", part < 0.15)
        assertTrue(engine.cachedAudioFile()!!.isFile)
        engine.resume(); assertSounds("al pasar a ella", 0)
    }

    /** Otra canción mientras carga: la primera deja de bajar. */
    @Test fun anotherSongStopsTheDownload() { val s = serve(hour!!, 1_000_000); play(hour!!); Thread.sleep(600)
        engine.stop(); Thread.sleep(300)
        val before = s.sent.get(); Thread.sleep(700)
        assertTrue("siguió bajando ${(s.sent.get() - before) / 1024} KB", s.sent.get() - before < 64 * 1024)
    }

    companion object {
        private const val HOUR = 3_600_000L
        /**
         * Lo que se baja por delante se cuenta desde lo entregado a FFmpeg, y parte aún espera en los buffers del socket local:
         * en Linux crecen hasta 4 MB al enviar y 6 al recibir (`tcp_wmem`, `tcp_rmem`).
         */
        private const val SOCKET_BYTES = 10L * 1024 * 1024
        private var dir: File? = null
        private var hour: File? = null
        private var m4a: File? = null

        @BeforeClass @JvmStatic fun audio() {
            assumeTrue(DesktopTools.find("ffmpeg") != null)
            dir = Files.createTempDirectory("oto-largas-audio").toFile()
            hour = AudioServer.opus(dir!!, "hora.webm", 60)
            m4a = AudioServer.audio(dir!!, "hora.m4a", 60, "-c:a", "aac", "-b:a", "96k")
        }

        @AfterClass @JvmStatic fun clean() { dir?.deleteRecursively() }
    }
}
