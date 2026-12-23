package io.github.iaguito22.oto.playback

import com.metrolist.innertube.InnerTube
import com.metrolist.innertube.YouTube
import io.github.iaguito22.oto.OtoDirs
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import timber.log.Timber
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

/** El reproductor de verdad (InnerTubeX incluido) contra un YouTube simulado: nada sale a la red. */
class VisitorIdentityTest {
    // Distinta en cada prueba: el registro solo apunta una vez el rechazo de cada identidad.
    private val bad = "identidad-mala-${System.nanoTime()}"
    private val asked = AtomicInteger()
    private var saved: String? = bad
    private var signedIn = false
    private var offline = false
    private var unavailable = false
    private val slowAsked = CompletableDeferred<Unit>()
    private var badRequest = "failedPrecondition"
    private var fresh: () -> Result<String> = { Result.success("buena-${asked.get()}") }

    private val client: HttpClient = HttpClient(
        MockEngine { request ->
            if (offline) throw IOException("sin red")
            if (!request.url.encodedPath.endsWith("/player")) return@MockEngine respondError(HttpStatusCode.NotFound)
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            // La lenta no contesta hasta que ha cambiado la identidad.
            if (SLOW in (request.body as TextContent).text && tube.visitorData == bad) { slowAsked.complete(Unit); awaitCancellation() }
            val vision = request.headers["X-YouTube-Client-Name"] == "101"
            when {
                vision && request.headers["X-Goog-Visitor-Id"].orEmpty().startsWith("identidad-mala") ->
                    respond("""{"error":{"code":400,"message":"$bad","errors":[{"reason":"$badRequest"}]}}""", HttpStatusCode.BadRequest, json)
                !vision || unavailable -> respond("""{"playabilityStatus":{"status":"ERROR","reason":"No disponible"}}""", headers = json)
                else -> respond(PLAYABLE.replace("cancion0001", VIDEO.find((request.body as TextContent).text)!!.groupValues[1]), headers = json)
            }
        },
    ) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }) } }
    private val tube: InnerTube = InnerTube(client).apply { visitorData = bad }

    private val lines = mutableListOf<String>()
    private val before = Timber.delegate
    private val tree: Timber.Tree = object : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) { synchronized(lines) { lines += "$tag $message ${t?.message}" } }
    }

    init {
        Timber.plant(tree)
        InnerTubeXPlayer.transport = tube::extractionTransport
        InnerTubeXPlayer.visitor = identity()
    }

    private fun identity() = VisitorIdentity(
        load = { saved }, save = { saved = it }, signedIn = { signedIn },
        current = { tube.visitorData }, use = { tube.visitorData = it },
        // Como InnerTubeX: la nueva queda ya puesta, salvo que haya llegado una sesión.
        fetch = { asked.incrementAndGet(); fresh().onSuccess { if (!signedIn) tube.visitorData = it } },
    )

    /** Lo que hace la aplicación al abrirse. */
    private fun restart() = runBlocking {
        InnerTubeXPlayer.visitor = identity().also { it.start(this) }
    }

    @After fun restore() {
        Timber.delegate = before
        InnerTubeXPlayer.transport = YouTube::extractionTransport
        InnerTubeXPlayer.visitor = null
        client.close()
    }

    private fun play(id: String = "cancion0001") = runBlocking { InnerTubeXPlayer.resolve(id, Tier.High) }

    @Test fun rejectedIdentityIsReplacedAndTheSongPlays() {
        assertEquals("VISIONOS", play().getOrThrow().client)
        assertEquals(1, asked.get())
        assertEquals("buena-1", saved)
        assertEquals("buena-1", tube.visitorData)
        play("cancion0002").getOrThrow()
        assertEquals("la buena se queda", 1, asked.get())
    }

    @Test fun unavailableVideoKeepsTheIdentity() {
        tube.visitorData = "buena"; saved = "buena"; unavailable = true
        assertTrue(play().isFailure)
        assertEquals(0, asked.get())
        assertEquals("buena", saved)
    }

    @Test fun beingOfflineKeepsTheIdentity() {
        offline = true
        assertTrue(play().isFailure)
        assertEquals(0, asked.get())
        assertEquals(bad, saved)
    }

    @Test fun goingOfflineAfterARejectionKeepsTheIdentity() {
        signedIn = true
        play()
        signedIn = false; offline = true
        assertTrue(play().isFailure)
        assertEquals(0, asked.get())
    }

    @Test fun signedInSessionIsNeverTouched() {
        signedIn = true
        assertTrue(play().isFailure)
        assertEquals(0, asked.get())
        assertEquals(bad, tube.visitorData)
        assertEquals(bad, saved)
    }

    @Test fun sessionArrivingWhileAskingIsNotOverwritten() {
        fresh = { signedIn = true; tube.visitorData = "$bad-cuenta"; Result.success("buena-1") }
        assertTrue(play().isFailure)
        assertEquals("$bad-cuenta", tube.visitorData)
    }

    @Test fun anotherAnswerWithoutIdentityStopsAtTheLimit() {
        fresh = { Result.failure(IllegalStateException("sin identidad")) }
        repeat(4) { assertTrue(play().isFailure) }
        assertEquals(VisitorIdentity.MAX_REPLACEMENTS, asked.get())
    }

    @Test fun askingCancelledBySigningInIsAFailureNotAStop() {
        fresh = { signedIn = true; Result.failure(CancellationException("InnerTube session changed")) }
        assertTrue(play().isFailure)
        assertEquals(bad, saved)
    }

    @Test fun neverAsksForMoreThanTheLimit() {
        fresh = { Result.success("$bad-${asked.get()}") }
        repeat(4) { assertTrue(play("cancion000$it").isFailure) }
        assertEquals(VisitorIdentity.MAX_REPLACEMENTS, asked.get())
    }

    @Test fun nextStartTriesAgainWhenTheNewOnesWereBadToo() {
        fresh = { Result.success("$bad-${asked.get()}") }
        assertTrue(play().isFailure)
        assertEquals(2, asked.get())
        fresh = { Result.success("buena-${asked.get()}") }
        restart()
        play().getOrThrow()
        assertEquals("buena-3", saved)
    }

    @Test fun restartKeepsTheGoodOne() {
        play().getOrThrow()
        tube.visitorData = null
        restart()
        play("cancion0002").getOrThrow()
        assertEquals("buena-1", tube.visitorData)
        assertEquals(1, asked.get())
    }

    @Test fun songInFlightDuringTheChangeStillPlays() = runBlocking {
        val slow = async(Dispatchers.IO) { InnerTubeXPlayer.resolve(SLOW, Tier.High) }
        withTimeout(5_000) { slowAsked.await() }
        InnerTubeXPlayer.resolve("cancion0001", Tier.High).getOrThrow()
        assertTrue(withTimeout(10_000) { slow.await() }.isSuccess)
        assertEquals(1, asked.get())
    }

    @Test fun failingToGetAnotherKeepsTheOldOne() {
        fresh = { Result.failure(IOException("sin red")) }
        repeat(3) { assertTrue(play().isFailure) }
        assertEquals(bad, saved)
        assertEquals(bad, tube.visitorData)
        fresh = { Result.success("buena") }
        play().getOrThrow() // ha vuelto la red: quedaban intentos
        assertEquals("buena", saved)
    }

    @Test fun anotherKindOf400KeepsTheIdentity() {
        badRequest = "invalidArgument"
        assertTrue(play().isFailure)
        assertEquals(0, asked.get())
    }

    @Test fun songsFailingTogetherShareTheNewIdentity() = runBlocking {
        val all = (1..4).map { n -> async(Dispatchers.IO) { InnerTubeXPlayer.resolve("cancion000$n", Tier.High) } }.awaitAll()
        assertTrue(all.all { it.isSuccess })
        assertEquals(1, asked.get())
    }

    @Test fun reasonIsLoggedWithoutTheIdentity() {
        play().getOrThrow()
        assertEquals(1, lines.count { "400: failedPrecondition" in it })
        assertFalse(lines.any { bad in it || "buena" in it })
        assertEquals("sin motivo", PlayerRejections.reason("""{"error":{"errors":[{"reason":"$bad"}]}}"""))
        assertEquals("sin motivo", PlayerRejections.reason("<html>"))
    }

    private companion object {
        val VIDEO = Regex("\"videoId\":\"([^\"]+)\"")
        const val SLOW = "cancionlent"
        const val PLAYABLE = """{"playabilityStatus":{"status":"OK"},"streamingData":{"expiresInSeconds":"21540","adaptiveFormats":[
            {"itag":251,"url":"https://prueba.googlevideo.com/videoplayback?itag=251&clen=1000","mimeType":"audio/webm; codecs=\"opus\"","bitrate":140000,"averageBitrate":130000,"contentLength":"1000","quality":"tiny","audioQuality":"AUDIO_QUALITY_MEDIUM","approxDurationMs":"200000","audioSampleRate":"48000","audioChannels":2}]},
            "videoDetails":{"videoId":"cancion0001","title":"Prueba","author":"Nadie","channelId":"c","lengthSeconds":"200","viewCount":"1"}}"""

        init {
            // Un perfil de usar y tirar, nunca el de quien pasa las pruebas; con la página del reproductor ya guardada.
            val dir = Files.createTempDirectory("oto-visitante").toFile().apply { deleteOnExit() }
            OtoDirs.init(dir, dir)
            OtoDirs.keyValue("oto_player_config").putString(
                "visitor",
                JSONObject().put("playerUrl", "https://www.youtube.com/s/player/x/base.js").put("sts", 20000).put("at", System.currentTimeMillis()).toString(),
            )
        }
    }
}
