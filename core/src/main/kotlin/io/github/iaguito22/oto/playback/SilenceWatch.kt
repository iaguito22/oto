package io.github.iaguito22.oto.playback

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.prepareGet
import io.ktor.http.encodedPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Cuánto se espera a YouTube al pedir una canción. [requestMs]: cada petición. A los [probeAfterMs] sin respuesta se
 * mira si hay alguien al otro lado, durante [probeMs]; las dos juntas, casi [requestMs]: a nadie se le corta antes.
 * [totalMs]: red de seguridad para la canción entera.
 */
internal data class NetworkPatience(
    val requestMs: Long = 30_000L,
    val probeAfterMs: Long = 12_000L,
    val probeMs: Long = 17_000L,
    val totalMs: Long = 180_000L,
)

/**
 * InnerTubeX prueba un cliente tras otro, con 30 s cada uno: si la red se traga los paquetes, eran minutos. Cuando una
 * petición tarda se hace otra mínima, y solo si tampoco esa la contesta nadie se deja la canción. Con cualquier
 * respuesta, por lenta que sea, todo sigue como si esto no estuviera. Viaja en el contexto de la corrutina: el resto de
 * peticiones de Oto no cambia.
 */
internal class SilenceWatch(private val patience: NetworkPatience) : AbstractCoroutineContextElement(SilenceWatch) {
    @Volatile var gaveUp = false
        private set

    private suspend fun <T> guard(client: HttpClient, request: HttpRequestBuilder, send: suspend () -> T): T = coroutineScope {
        val asking = coroutineContext.job
        val probe = launch {
            delay(patience.probeAfterMs)
            if (withTimeoutOrNull(patience.probeMs) { someoneAnswers(client, request) } == true) return@launch
            gaveUp = true
            // Una cancelación es lo único que InnerTubeX no convierte en «probar otro cliente».
            asking.cancel(CancellationException("YouTube no contesta"))
        }
        try { send() } finally { probe.cancel() }
    }

    /** Vale cualquier respuesta, también un error. El primer intento es corto: si iba por una conexión muerta, OkHttp la retira. */
    private suspend fun someoneAnswers(client: HttpClient, request: HttpRequestBuilder): Boolean {
        val url = request.url.build()
        var silence = patience.probeMs / 3
        while (true) {
            try {
                return client.prepareGet("${url.protocol.name}://${url.host}$PROBE") {
                    timeout { connectTimeoutMillis = patience.probeMs; socketTimeoutMillis = silence }
                }.execute { true }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                delay(patience.probeMs / 20)
                silence = patience.probeMs
            }
        }
    }

    companion object Key : CoroutineContext.Key<SilenceWatch> {
        private const val PROBE = "/generate_204"

        fun install(client: HttpClient) = client.plugin(HttpSend).intercept { request ->
            val watch = currentCoroutineContext()[SilenceWatch]
            if (watch == null || request.url.encodedPath == PROBE) execute(request) else watch.guard(client, request) { execute(request) }
        }
    }
}
