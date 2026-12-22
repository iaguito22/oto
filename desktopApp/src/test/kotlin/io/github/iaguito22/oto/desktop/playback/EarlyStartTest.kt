package io.github.iaguito22.oto.desktop.playback

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.Executors

/** Con mala red, la canción empieza con lo que ha llegado; con buena, nada cambia. */
class EarlyStartTest {
    private val root = Files.createTempDirectory("oto-antes").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ended = CompletableDeferred<Unit>()
    private val error = CompletableDeferred<Throwable>()
    private val engine = DesktopAudioEngine(File(root, "cache"), scope, { ended.complete(Unit) }, { error.complete(it) }).apply { setGain(0f) }
    private var server: HttpServer? = null

    @After fun close() { engine.stop(); server?.stop(0); scope.cancel(); Thread.sleep(150); root.deleteRecursively() }

    // ---- La regla

    @Test fun onlyStartsEarlyWhenItIsWorthIt() {
        val total = 4_000_000L; val dur = 200_000L
        assertFalse("buena conexión: 0,3 s la entera", canStartEarly(400_000, total, 30, dur))
        assertTrue("1 MB/s: faltan 3,6 s y hay 20 s", canStartEarly(400_000, total, 400, dur))
        assertFalse("aún hay poco", canStartEarly(100_000, total, 100, dur))
        assertFalse("más lenta que la canción: se cortaría", canStartEarly(400_000, total, 25_000, dur))
        assertTrue("con más bajado ya llega", canStartEarly(1_600_000, total, 100_000, dur))
        assertFalse("sin duración no se sabe", canStartEarly(400_000, total, 400, 0))
        assertFalse("ya está entera", canStartEarly(total, total, 4_000, dur))
    }

    @Test fun readingFollowsTheDownloadEvenThroughTheRename() = runBlocking {
        val bytes = ByteArray(300_000) { (it * 31).toByte() }
        val part = File(root, "x.part"); val target = File(root, "x.webm")
        val growing = GrowingAudio(target, part)
        val writer = Thread {
            java.io.RandomAccessFile(part, "rw").use { raf ->
                for (at in bytes.indices step 30_000) { raf.write(bytes, at, 30_000); growing.available = at + 30_000L; Thread.sleep(15) }
            }
            Files.move(part.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            growing.complete = true
        }
        part.createNewFile(); writer.start()
        val out = ByteArrayOutputStream(); var starved = 0
        assertTrue(growing.feed(out) { starved++ })
        assertArrayEquals(bytes, out.toByteArray())
        assertTrue(starved > 0)
        writer.join()
        growing.failed = true
        assertFalse("una bajada cortada no es un final", growing.feed(ByteArrayOutputStream()) {})
    }

    // ---- Con el motor de verdad, en silencio

    private fun audio(name: String, vararg codec: String): File {
        assumeTrue(DesktopTools.find("ffmpeg") != null)
        val f = File(root, name)
        val p = ProcessBuilder(listOf(DesktopTools.require("ffmpeg"), "-v", "error", "-f", "lavfi", "-i", "anoisesrc=d=60:c=pink:a=0.3", "-ac", "2") + codec + f.absolutePath)
            .redirectErrorStream(true).start()
        val log = p.inputStream.bufferedReader().readText()
        assertEquals(log, 0, p.waitFor())
        return f
    }

    /** Sirve [f] con `Range` a [bytesPerSecond]; se corta en [failAt]. Devuelve la dirección. */
    private fun serve(f: File, bytesPerSecond: Int, failAt: Long = Long.MAX_VALUE): String {
        val data = f.readBytes()
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.executor = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        s.createContext("/") { x ->
            val (from, to) = x.requestHeaders.getFirst("Range").removePrefix("bytes=").split('-').map(String::toLong)
            val end = minOf(to, data.size - 1L)
            x.responseHeaders.add("Content-Range", "bytes $from-$end/${data.size}")
            x.sendResponseHeaders(206, end - from + 1)
            runCatching {
                x.responseBody.use { out ->
                    var at = from
                    while (at <= end) {
                        if (at >= failAt) { x.close(); return@runCatching }
                        val n = minOf(bytesPerSecond / 20L, end - at + 1).toInt()
                        out.write(data, at.toInt(), n); out.flush(); at += n
                        Thread.sleep(50)
                    }
                }
            }
        }
        s.start(); server = s
        return "http://127.0.0.1:${s.address.port}/a"
    }

    private fun play(f: File, url: String, codec: String) =
        engine.loadAndPlay("k", url, emptyMap(), f.length(), 60_000, codec, trackId = "k")

    private suspend fun position(ms: Long) = withTimeout(20_000) { while (engine.currentPositionMs() < ms) { check(!error.isCompleted) { error.getCompleted() }; delay(20) } }

    @Test fun opusStartsBeforeItIsWholeAndKeepsGoingAfterwards() = runBlocking {
        assumeTrue(canUseFfmpegPcm())
        val f = audio("a.webm", "-c:a", "libopus", "-b:a", "128k")
        play(f, serve(f, 250_000), "opus")
        position(400)
        assertTrue("todavía bajando", engine.state.value.bufferedFraction < 1f)
        assertNull("para las mezclas aún no hay archivo", engine.cachedAudioFile())

        // Pausar, seguir y buscar con lo que hay.
        engine.pause()
        val at = engine.state.value.positionMs
        delay(150)
        assertEquals(at, engine.state.value.positionMs)
        engine.resume(); position(at + 200)
        engine.seekTo(8_000); position(8_200)
        assertTrue(engine.currentPositionMs() < 12_000)

        withTimeout(20_000) { engine.state.first { it.bufferedFraction == 1f } }
        val before = engine.currentPositionMs()
        position(before + 500)
        assertTrue("sigue sonando sin volver atrás", engine.state.value.playing)
        assertTrue(engine.cachedAudioFile()!!.isFile)
        engine.seekTo(59_300)
        withTimeout(10_000) { ended.await() }
        assertFalse(error.isCompleted)
    }

    @Test fun theEndOfAPipedSongIsTheEnd() = runBlocking {
        assumeTrue(canUseFfmpegPcm())
        val f = audio("a.webm", "-c:a", "libopus", "-b:a", "128k")
        play(f, serve(f, 300_000), "opus")
        position(200)
        assertTrue(engine.state.value.bufferedFraction < 1f)
        // Sin buscar después de completarse: el mismo FFmpeg llega al final por la tubería.
        engine.seekTo(57_500)
        withTimeout(25_000) { ended.await() }
        assertFalse(error.isCompleted)
    }

    @Test fun mp4WithItsIndexAtTheEndWaitsForTheWholeFile() = runBlocking {
        assumeTrue(canUseFfmpegPcm())
        val f = audio("a.m4a", "-c:a", "aac", "-b:a", "128k")
        play(f, serve(f, 400_000), "mp4a")
        position(400)
        assertEquals(1f, engine.state.value.bufferedFraction)
        assertFalse(error.isCompleted)
    }

    @Test fun aBrokenDownloadStopsWhereItWasAndIsNotTheEnd() = runBlocking {
        assumeTrue(canUseFfmpegPcm())
        val f = audio("a.webm", "-c:a", "libopus", "-b:a", "128k")
        play(f, serve(f, 250_000, failAt = 500_000), "opus")
        withTimeout(20_000) { error.await() }
        assertFalse(ended.isCompleted)
        assertFalse(engine.state.value.playing)
        assertTrue("se sabe por dónde iba: ${engine.state.value.positionMs}", engine.state.value.positionMs in 200..5_000)
    }

    @Test fun aFastConnectionPlaysTheWholeFileAsAlways() = runBlocking {
        assumeTrue(canUseFfmpegPcm())
        val f = audio("a.webm", "-c:a", "libopus", "-b:a", "128k")
        play(f, serve(f, 100_000_000), "opus")
        val first = withTimeout(20_000) { engine.state.first { it.positionMs > 0 } }
        assertEquals(1f, first.bufferedFraction)
        assertTrue(engine.cachedAudioFile()!!.isFile)
    }
}
