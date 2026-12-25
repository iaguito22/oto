package io.github.iaguito22.oto.lyrics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Los servidores de lyricsplus. Manda lo que diga el primero; si tarda, se pregunta también al siguiente, que solo se le
 * adelanta con una letra palabra a palabra. Un 404 suyo no cuenta mientras tanto: puede estar roto (el 25/12 el segundo
 * contestaba 404 a todo).
 */
internal class LyricsPlusServers(
    private val hosts: List<String>,
    private val now: () -> Long = System::currentTimeMillis,
    /** El cuerpo, o null si es un 404. */
    private val get: suspend (url: String) -> String?,
) {
    // Hasta cuándo se salta cada uno: con 429 aun después de esperar, medio minuto; con otro error, uno.
    // Antes era para toda la sesión, y un solo fallo dejaba el resto del día sin letra palabra a palabra.
    private val down = ConcurrentHashMap<String, Long>()
    // Hasta cuándo va el último: tardó y el otro se le adelantó. No está caído, así que no se salta.
    private val slow = ConcurrentHashMap<String, Long>()

    /** [json] null: no la tiene. [error]: no contestó. */
    private class Answer(val json: JSONObject?, val error: Exception? = null)

    /** null si no la tiene. [onQuota]: ha dicho que se ha agotado el cupo y se va a esperar. [byWord]: la respuesta vale sin esperar al primero. */
    suspend fun ask(path: String, onQuota: () -> Unit, byWord: (JSONObject) -> Boolean): JSONObject? = coroutineScope {
        val up = hosts.filter { (down[it] ?: 0L) <= now() }.sortedBy { (slow[it] ?: 0L) > now() }
        val quota = AtomicBoolean(false)
        val first = async { one(up.firstOrNull() ?: throw IOException("lyricsplus no contesta"), path) { quota.set(true); onQuota() } }
        val next = up.getOrNull(1)
        var answer = if (next == null) first.await() else withTimeoutOrNull(BACKUP_MS) { first.await() }
        // Esperando por el cupo no se gasta también el del otro.
        if (answer == null && quota.get()) answer = first.await()
        if (answer == null) {
            val second = async { one(next!!, path, onQuota) }
            val ahead = select { first.onAwait { null }; second.onAwait { it } }?.json
            if (ahead != null && byWord(ahead)) {
                slow[up[0]] = now() + ERROR_MS
                first.cancel()
                return@coroutineScope ahead
            }
            answer = first.await()
            if (answer.error != null) answer = second.await() else second.cancel()
        } else if (answer.error != null && next != null) answer = one(next, path, onQuota)
        // Ninguno contestó: no es que no la tenga.
        answer.error?.let { throw IOException("lyricsplus no contesta", it) }
        answer.json
    }

    private suspend fun one(host: String, path: String, onQuota: () -> Unit): Answer = try {
        val url = "https://$host$path"
        // Deja 2 peticiones cada 10 s: si se pasa (cambiar de canción deprisa), se espera lo que pide y otra vez.
        val body = try {
            get(url)
        } catch (e: IOException) {
            if (e.message != "HTTP 429") throw e
            onQuota()
            delay(QUOTA_WAIT_MS)
            get(url)
        }
        Answer(body?.let(::JSONObject)) // 404: el espejo tampoco la tiene
    } catch (e: CancellationException) {
        throw e // Cancelado no es caído.
    } catch (e: Exception) {
        Timber.w(e, "Letra: lyricsplus %s", host)
        down[host] = now() + if (e.message == "HTTP 429") QUOTA_MS else ERROR_MS
        Answer(null, e)
    }

    internal companion object {
        /** Las canciones que tiene que buscar le cuestan 1-2 s: antes de eso no se pregunta al otro. */
        const val BACKUP_MS = 2_500L
        private const val QUOTA_WAIT_MS = 5_000L
        private const val QUOTA_MS = 30_000L
        private const val ERROR_MS = 60_000L
    }
}
