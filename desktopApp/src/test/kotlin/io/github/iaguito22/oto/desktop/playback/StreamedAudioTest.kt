package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.LongAudio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import com.sun.net.httpserver.HttpServer

class StreamedAudioTest {
    private val root = Files.createTempDirectory("oto-trozos").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val opened = ArrayList<StreamedAudio>()
    private var server: AudioServer? = null

    @After fun close() { opened.forEach { it.release() }; server?.close(); scope.cancel(); Thread.sleep(50); root.deleteRecursively() }

    private fun bytes(size: Int) = ByteArray(size) { (it * 31 + it / 977).toByte() }
    private fun serve(data: ByteArray, rate: Long) = AudioServer(File(root, "origen").apply { writeBytes(data) }, rate).also { server = it }
    private fun open(size: Int, durationMs: Long, path: String = "a", renew: (suspend () -> AudioAddress?)? = null) =
        StreamedAudio.open(File(root, "k.webm"), AudioAddress(server!!.url(path), emptyMap()), size.toLong(), durationMs, renew).also(opened::add)
    private fun read(url: String, from: Long, count: Int): ByteArray {
        val c = URI.create(url).toURL().openConnection().apply { setRequestProperty("Range", "bytes=$from-"); readTimeout = 10_000 }
        return c.getInputStream().use { it.readNBytes(count) }
    }
    private fun await(what: String, ok: () -> Boolean) = runBlocking { withTimeout(10_000) { while (!ok()) delay(10) } }

    @Test fun aShortSongEndsWholeInItsPlaceEvenAfterAJump() {
        val data = bytes(3_500_000); serve(data, 6_000_000)
        val s = open(data.size, 200_000)
        s.reader(player = true).use { r ->
            assertArrayEquals(data.copyOfRange(3_000_000, 3_100_000), read(r.url, 3_000_000, 100_000))
            assertTrue("lo pedido va antes que lo de delante", server!!.froms.indexOfFirst { it >= 3_000_000 } in 0..2)
        }
        await("entera") { s.complete }
        assertArrayEquals(data, File(root, "k.webm").readBytes())
        assertFalse(s.part.exists())
    }

    @Test fun aLongOneFollowsWhatSoundsAndLeavesTheRest() {
        val data = bytes(12_000_000); serve(data, 100_000_000)
        // 1 h en 12 MB: 10 min son 2 MB.
        val s = open(data.size, 3_600_000)
        await("el principio") { s.available(0) >= s.bytesFor(LongAudio.EDGE_MS) }
        Thread.sleep(300)
        assertTrue("sin sonar, solo el principio: ${s.received}", s.received <= s.bytesFor(LongAudio.EDGE_MS) + DOWNLOAD_CHUNK_BYTES)
        s.reader(player = true).use { r ->
            assertArrayEquals(data.copyOfRange(9_000_000, 9_050_000), read(r.url, 9_000_000, 50_000))
            await("lo de delante") { s.available(9_000_000) >= s.bytesFor(LongAudio.AHEAD_MS) }
        }
        Thread.sleep(300)
        assertTrue("no rellena lo de en medio: ${s.received}", s.received < 6_500_000)
        assertFalse(s.complete)
    }

    @Test fun anExpiredAddressIsRenewedWithoutAnyoneNoticing() {
        val data = bytes(3_000_000); val s0 = serve(data, 50_000_000)
        val asked = AtomicInteger()
        s0.reject = { path -> if (path == "/a" && s0.sent.get() > 1_000_000) 403 else 0 }
        val s = open(data.size, 200_000) { asked.incrementAndGet(); AudioAddress(s0.url("b"), emptyMap()) }
        await("entera") { s.complete || s.failure != null }
        assertNull(s.failure)
        assertEquals(1, asked.get())
        assertArrayEquals(data, File(root, "k.webm").readBytes())
    }

    @Test fun aShortCutIsNotNoticedAndALongOneIsAnError() {
        val data = bytes(4_000_000); val s0 = serve(data, 2_000_000)
        val s = open(data.size, 200_000)
        await("algo") { s.received > 300_000 }
        s0.broken = true; Thread.sleep(600); s0.broken = false
        await("entera") { s.complete || s.failure != null }
        assertNull(s.failure)
        assertArrayEquals(data, File(root, "k.webm").readBytes())
    }

    @Test fun whoeverWaitsForWhatNeverComesIsTold() {
        val data = bytes(4_000_000); val s0 = serve(data, 2_000_000)
        val s = open(data.size, 200_000)
        await("algo") { s.received > 300_000 }
        s.reader(player = true).use { r ->
            s0.broken = true
            runCatching { read(r.url, 3_500_000, 1_000) }
            await("aviso") { r.broken }
            assertNotNull(s.failure)
        }
    }

    @Test fun nobodyUsingItStopsItAndComingBackGoesOn() {
        val data = bytes(6_000_000); val s0 = serve(data, 1_500_000)
        val s = open(data.size, 200_000); opened.clear()
        await("algo") { s.received > 200_000 }
        s.release(); Thread.sleep(200)
        val before = s0.sent.get(); Thread.sleep(500)
        assertTrue(s0.sent.get() - before < 64 * 1024)
        assertSame(s, open(data.size, 200_000))
        await("sigue") { s.received > 2_000_000 }
    }

    /** Lo que suena por la dirección local es, muestra a muestra, lo mismo que del archivo entero. */
    @Test fun ffmpegReadsTheSameAudioThroughTheLocalAddress() {
        assumeTrue(DesktopTools.find("ffmpeg") != null)
        for (file in listOf(AudioServer.opus(root, "a.webm", 4), AudioServer.audio(root, "b.m4a", 4, "-c:a", "aac", "-b:a", "128k"))) for (at in longArrayOf(0, 1_500, 137_250)) {
            AudioServer(file, 1_500_000).use { sv ->
                val s = StreamedAudio.open(File(root, "x-$at-${file.name}"), AudioAddress(sv.url(), emptyMap()), file.length(), 240_000)
                fun pcm(input: String): ByteArray {
                    val p = with(StreamedAudio) { ProcessBuilder(ffmpegPcmCommand(DesktopTools.require("ffmpeg"), input, at)).withoutProxy().redirectError(ProcessBuilder.Redirect.DISCARD).start() }
                    return p.inputStream.use { it.readNBytes(48_000 * 8 * 5) }.also { p.destroyForcibly() }
                }
                assertArrayEquals("${file.name} en $at", pcm(file.absolutePath), s.reader(player = true).use { pcm(it.url) })
                s.release()
            }
        }
    }

    /** El puente y el análisis leen tramos sueltos de un audio largo que no está entero. */
    @Test fun slicesOfAPartialFileAreRead() = runBlocking {
        assumeTrue(DesktopTools.find("ffmpeg") != null)
        val file = AudioServer.opus(root, "c.webm", 40)
        AudioServer(file, 20_000_000).use { sv ->
            val s = StreamedAudio.open(File(root, "y.webm"), AudioAddress(sv.url(), emptyMap()), file.length(), 2_400_000)
            s.playable = true
            val whole = DesktopSliceDecoder.decodeWindow(file, 2_300_000, 2_304_000)!!
            val part = DesktopSliceDecoder.decodeWindow(s.part, 2_300_000, 2_304_000)!!
            assertArrayEquals(whole.stereoPcm, part.stereoPcm, 0f)
            val a = DesktopBeat.analyze(file, { false }, fromMs = 2_340_000)
            val b = DesktopBeat.analyze(s.part, { false }, fromMs = 2_340_000)
            assertArrayEquals(a, b, 0f)
            assertTrue("bajó ${s.received} de ${file.length()}", s.received < file.length() / 2)
            s.release()
        }
    }

    @Test fun theRules() {
        val total = 170_000_000L; val three = 3 * 3_600_000L
        assertTrue("5 s bajados en 0,1 s", canStartLong(90_000, total, 100, three, inside = false))
        assertFalse("aún no hay 5 s", canStartLong(70_000, total, 100, three, inside = false))
        assertFalse("va justa: junta más", canStartLong(90_000, total, 6_000, three, inside = false))
        assertTrue("va justa pero hay 15 s", canStartLong(240_000, total, 15_000, three, inside = false))
        assertTrue("por en medio basta la cabecera", canStartLong(70_000, total, 100, three, inside = true))
        assertFalse("corta y rápida: entera, como siempre", canStartInside(100_000, 4_000_000, 5, 200_000, 60_000))
        assertTrue("corta con conexión normal", canStartInside(100_000, 4_000_000, 100, 200_000, 60_000))
        assertFalse("más lenta que la canción", canStartInside(100_000, 4_000_000, 6_000, 200_000, 60_000))
    }

    @Test fun holdAndOpenNeverReviveAClosedInstanceAndCreateNoDuplicates() {
        val data = bytes(1_000_000); val s0 = serve(data, 50_000_000)
        val target = File(root, "dup.webm")
        val start = CountDownLatch(1)
        val results = java.util.concurrent.CopyOnWriteArrayList<StreamedAudio>()
        val threads = (1..8).map {
            Thread {
                start.await()
                results += StreamedAudio.open(target, AudioAddress(s0.url(), emptyMap()), data.size.toLong(), 200_000)
            }.apply { start() }
        }
        start.countDown()
        threads.forEach { it.join(5_000) }
        assertEquals(8, results.size)
        val first = results.first()
        assertTrue("open() concurrente no debe duplicar la instancia", results.all { it === first })
        first.closeNow()
        assertTrue(first.isClosed)
        assertNull("hold() no debe revivir una instancia cerrada", StreamedAudio.hold(target))
        assertNull("hold() por .part no debe revivir una instancia cerrada", StreamedAudio.hold(first.part))
        val fresh = StreamedAudio.open(target, AudioAddress(s0.url(), emptyMap()), data.size.toLong(), 200_000).also(opened::add)
        assertNotSame(first, fresh)
        assertFalse(fresh.isClosed)
    }

    @Test fun unknownLengthServesChunked200AndStreamsAllBytes() {
        val data = bytes(200_000)
        val releaseRest = CountDownLatch(1)
        val chunked = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/chunked") { ex ->
                ex.sendResponseHeaders(200, 0)
                ex.responseBody.use { out ->
                    out.write(data, 0, 64 * 1024)
                    out.flush()
                    releaseRest.await(5, TimeUnit.SECONDS)
                    out.write(data, 64 * 1024, data.size - 64 * 1024)
                    out.flush()
                }
            }
            start()
        }
        try {
            val url = "http://127.0.0.1:${chunked.address.port}/chunked"
            val s = StreamedAudio.open(File(root, "chunked.webm"), AudioAddress(url, emptyMap()), null, 0L).also(opened::add)
            await("primer trozo") { s.received >= 64 * 1024 }
            assertTrue("sin Content-Length total debe seguir desconocido", s.total <= 0L)
            s.reader(player = true).use { r ->
                val conn = (URI.create(r.url).toURL().openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Range", "bytes=0-")
                    readTimeout = 10_000
                }
                assertEquals(200, conn.responseCode)
                assertNull(conn.getHeaderField("Content-Range"))
                releaseRest.countDown()
                val received = conn.inputStream.use { it.readAllBytes() }
                assertArrayEquals(data, received)
            }
        } finally {
            releaseRest.countDown()
            chunked.stop(0)
        }
    }

    @Test fun partKeyResolvesToTargetAfterCompletion() {
        val data = bytes(500_000); serve(data, 50_000_000)
        val target = File(root, "handoff.webm")
        val s = StreamedAudio.open(target, AudioAddress(server!!.url(), emptyMap()), data.size.toLong(), 200_000).also(opened::add)
        val part = s.part
        assertEquals(part, StreamedAudio.of(part)?.file)
        await("entera") { s.complete }
        assertFalse(part.isFile)
        assertTrue(target.isFile)
        assertEquals(target, StreamedAudio.of(part)?.file)
    }
}
