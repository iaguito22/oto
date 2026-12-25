package io.github.iaguito22.oto.playback

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.client.plugins.timeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Cuánto se espera a YouTube al pedir una canción. [silenceMs] es sin que llegue ni un byte, no lo que tarda la
 * respuesta: una red lenta que sigue trayendo datos no se corta. [totalMs] es solo la red de seguridad.
 */
internal data class NetworkPatience(val connectMs: Long = 10_000L, val silenceMs: Long = 12_000L, val totalMs: Long = 90_000L)

/**
 * Vigila las peticiones de una canción. InnerTubeX prueba un cliente tras otro, con 30 s cada uno: si la red se traga
 * los paquetes, eran minutos. Una petición muda pasa a la siguiente; con [MAX_SILENT] seguidas no hay nadie al otro
 * lado y se deja. Viaja en el contexto de la corrutina: el resto de peticiones de Oto no cambia.
 */
internal class SilenceWatch(private val patience: NetworkPatience) : AbstractCoroutineContextElement(SilenceWatch) {
    private val silent = AtomicInteger()

    @Volatile var gaveUp = false
        private set

    fun answered() = silent.set(0)

    /** Con [MAX_SILENT] seguidas lanza una cancelación: es lo único que InnerTubeX no convierte en «probar otro cliente». */
    fun failed(e: Exception) {
        // El plazo de las páginas es para la página entera: solo cuenta como silencio si antes tampoco contestó nadie.
        val nobody = if (e is HttpRequestTimeoutException) silent.get() > 0 else e is InterruptedIOException || e is ConnectException || e is UnknownHostException
        if (!nobody) { if (e !is IOException) answered(); return }
        if (silent.incrementAndGet() >= MAX_SILENT) {
            gaveUp = true
            throw CancellationException("YouTube no contesta")
        }
    }

    companion object Key : CoroutineContext.Key<SilenceWatch> {
        const val MAX_SILENT = 2

        suspend fun <T> watching(block: suspend () -> T): T {
            val watch = currentCoroutineContext()[SilenceWatch] ?: return block()
            return try {
                block().also { watch.answered() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                watch.failed(e)
                throw e
            }
        }

        fun install(client: HttpClient) = client.plugin(HttpSend).intercept { request ->
            currentCoroutineContext()[SilenceWatch]?.patience?.let {
                request.timeout { connectTimeoutMillis = it.connectMs; socketTimeoutMillis = it.silenceMs }
            }
            watching { execute(request) }
        }
    }
}
