package io.github.iaguito22.oto.playback

import com.metrolist.innertube.InnerTube
import com.metrolist.innertube.YouTube
import io.github.iaguito22.oto.LoadProblem
import io.github.iaguito22.oto.OtoDirs
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** El reproductor de verdad contra un servidor de este PC que acepta la conexión y se calla, o que contesta a gotas. */
class SilentNetworkTest {
    private val requests = AtomicInteger()
    private val sockets = CopyOnWriteArrayList<Socket>()
    private val firstAsked = CompletableDeferred<Unit>()

    /** Si contesta a la prueba de que hay alguien, y cuánto tarda. */
    @Volatile private var probeAfterMs: Long? = null
    @Volatile private var firstByteMs = 0L

    /** Qué hace con la petición número n (desde 1): null, callarse; si no, cuánto espera entre trozo y trozo. */
    @Volatile private var pauseMs: (Int) -> Long? = { null }

    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
        val r = chain.request()
        val here = "http://127.0.0.1:${server.localPort}".toHttpUrl()
        chain.proceed(r.newBuilder().url(r.url.newBuilder().scheme("http").host(here.host).port(here.port).build()).build())
    }.build()
    private val client = HttpClient(OkHttp) {
        engine { preconfigured = http }
        install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }) }
        install(HttpTimeout) { requestTimeoutMillis = 60_000; connectTimeoutMillis = 30_000; socketTimeoutMillis = 60_000 }
    }
    private val tube = InnerTube(client).apply { visitorData = "identidad" }

    init {
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                sockets += socket
                thread(isDaemon = true) { runCatching { serve(socket) } }
            }
        }
        // Sin guardar nada en el disco de otra prueba: la página del reproductor ya está, y la red es la de aquí.
        val dir = Files.createTempDirectory("oto-silencio").toFile().apply { deleteOnExit() }
        OtoDirs.init(dir, dir)
        OtoDirs.keyValue("oto_player_config").putString(
            "visitor",
            JSONObject().put("playerUrl", "https://www.youtube.com/s/player/x/base.js").put("sts", 20000).put("at", System.currentTimeMillis()).toString(),
        )
        InnerTubeXPlayer.transport = tube::extractionTransport
        InnerTubeXPlayer.visitor = null
        InnerTubeXPlayer.patience = SHORT
    }

    private fun serve(socket: Socket) {
        val input = socket.getInputStream()
        while (true) {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) return; head.append(b.toChar()) }
            val length = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
            val asked = input.readNBytes(length).toString(Charsets.UTF_8)
            if ("generate_204" in head) {
                Thread.sleep(probeAfterMs ?: continue)
                socket.getOutputStream().write("HTTP/1.1 204 No Content\r\n\r\n".toByteArray())
                continue
            }
            val n = requests.incrementAndGet()
            firstAsked.complete(Unit)
            val pause = pauseMs(n) ?: continue
            val body = PLAYABLE.replace("VIDEO", Regex("\"videoId\":\"([^\"]+)\"").find(asked)!!.groupValues[1]).toByteArray()
            Thread.sleep(firstByteMs)
            val out = socket.getOutputStream()
            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray())
            for (part in body.toList().chunked(body.size / 8 + 1)) { Thread.sleep(pause); out.write(part.toByteArray()); out.flush() }
        }
    }

    @After fun restore() {
        InnerTubeXPlayer.transport = YouTube::extractionTransport
        InnerTubeXPlayer.patience = NetworkPatience()
        server.close(); sockets.forEach { it.close() }
        client.close(); http.dispatcher.executorService.shutdown()
    }

    private suspend fun nothingLeftOpen() = withTimeout(5_000) { while (http.dispatcher.runningCallsCount() > 0) delay(10) }

    @Test fun whenNobodyAnswersIsAConnectionError() = runBlocking {
        val error = withTimeout(15_000) { InnerTubeXPlayer.resolve("cancion0001", Tier.High) }.exceptionOrNull()!!
        assertEquals(LoadProblem.Offline, LoadProblem.of(error))
        assertEquals("no se prueban más clientes", 1, requests.get())
        nothingLeftOpen()
    }

    /** Quince segundos hasta el primer byte, siempre (aquí, a escala): lento, pero sonaba. */
    @Test fun aNetworkThatAlwaysTakesFifteenSecondsStillPlays() = runBlocking {
        InnerTubeXPlayer.patience = NetworkPatience(requestMs = 3_000, probeAfterMs = 1_200, probeMs = 1_700)
        pauseMs = { 0L }; firstByteMs = 1_500; probeAfterMs = 1_500
        assertTrue(withTimeout(15_000) { InnerTubeXPlayer.resolve("cancion0006", Tier.High) }.isSuccess)
        assertEquals(1, requests.get())
    }

    /** Dos peticiones perdidas, pero hay alguien: se sigue probando, como siempre. */
    @Test fun lostRequestsGoOnWhileSomeoneAnswers() = runBlocking {
        probeAfterMs = 50
        pauseMs = { n -> if (n <= 2) null else 0L }
        assertTrue(withTimeout(15_000) { InnerTubeXPlayer.resolve("cancion0002", Tier.High) }.isSuccess)
        assertEquals(3, requests.get())
    }

    @Test fun aSlowAnswerThatKeepsComingIsNotCut() = runBlocking {
        probeAfterMs = 50
        pauseMs = { 100L } // ocho trozos: bastante más de lo que se tarda en mirar si hay alguien
        assertTrue(withTimeout(15_000) { InnerTubeXPlayer.resolve("cancion0003", Tier.High) }.isSuccess)
        assertEquals(1, requests.get())
    }

    @Test fun theTotalLimitIsAConnectionError() = runBlocking {
        InnerTubeXPlayer.patience = NetworkPatience(totalMs = 300)
        val error = withTimeout(15_000) { InnerTubeXPlayer.resolve("cancion0004", Tier.High) }.exceptionOrNull()!!
        assertEquals(LoadProblem.Offline, LoadProblem.of(error))
        nothingLeftOpen()
    }

    @Test fun stoppingItIsImmediateAndWhoeverElseWantedItStillGetsIt() = runBlocking {
        InnerTubeXPlayer.patience = NetworkPatience()
        pauseMs = { n -> if (n == 1) null else 0L }
        val first = async(Dispatchers.IO) { InnerTubeXPlayer.resolve("cancion0005", Tier.High) }
        withTimeout(5_000) { firstAsked.await() }
        val second = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { InnerTubeXPlayer.resolve("cancion0005", Tier.High) }
        withTimeout(5_000) { first.cancelAndJoin() }
        assertTrue(withTimeout(5_000) { second.await() }.isSuccess)
        nothingLeftOpen()
    }

    private companion object {
        val SHORT = NetworkPatience(requestMs = 1_500, probeAfterMs = 400, probeMs = 1_000, totalMs = 20_000)

        const val PLAYABLE = """{"playabilityStatus":{"status":"OK"},"streamingData":{"expiresInSeconds":"21540","adaptiveFormats":[
            {"itag":251,"url":"https://prueba.googlevideo.com/videoplayback?itag=251&clen=1000","mimeType":"audio/webm; codecs=\"opus\"","bitrate":140000,"averageBitrate":130000,"contentLength":"1000","quality":"tiny","audioQuality":"AUDIO_QUALITY_MEDIUM","approxDurationMs":"200000","audioSampleRate":"48000","audioChannels":2}]},
            "videoDetails":{"videoId":"VIDEO","title":"Prueba","author":"Nadie","channelId":"c","lengthSeconds":"200","viewCount":"1"}}"""
    }
}
