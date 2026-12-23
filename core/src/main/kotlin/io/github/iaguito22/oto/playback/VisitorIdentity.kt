package io.github.iaguito22.oto.playback

import com.metrolist.innertube.YouTube
import io.ktor.client.HttpClient
import io.ktor.client.call.save
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.github.iaguito22.oto.LoadProblem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import timber.log.Timber

/**
 * Quién es Oto para YouTube sin cuenta. Se guarda y se reutiliza en cada arranque: pedirla cada vez fallaba con poca
 * cobertura, y con una nueva en cada petición las recomendaciones salen peores.
 *
 * YouTube da algunas que luego rechaza siempre en el reproductor (400 `failedPrecondition`): con una de esas no suena
 * nada, tampoco al reiniciar. [replace] pide otra, como mucho [MAX_REPLACEMENTS] veces por arranque; si también salen
 * malas, el siguiente arranque vuelve a probar.
 */
class VisitorIdentity(
    private val load: () -> String?,
    private val save: (String) -> Unit,
    private val signedIn: () -> Boolean = { YouTube.cookie != null },
    private val current: () -> String? = { YouTube.visitorData },
    private val use: (String) -> Unit = { YouTube.visitorData = it },
    /** El mismo cerrojo con el que [io.github.iaguito22.oto.account.Account] pone la sesión: así manda siempre la sesión. */
    private val session: Any = YouTube,
    private val fetch: suspend () -> Result<String> = { YouTube.visitorData() },
) {
    private val mutex = Mutex()
    private var replacements = 0

    /** Al arrancar sin cuenta: la guardada, ya; si no hay, se pide aparte. */
    fun start(scope: CoroutineScope) {
        val saved = load()
        if (saved != null) put(saved, expected = null)
        else scope.launch(Dispatchers.IO) { mutex.withLock { renew(expected = null) } }
    }

    /** YouTube ha rechazado [rejected]. True: ya hay otra puesta y merece la pena repetir la petición. */
    suspend fun replace(rejected: String): Boolean = mutex.withLock {
        if (signedIn()) return false
        // Otra canción que falló a la vez ya la cambió.
        if (current() != rejected) return current() != null
        if (replacements >= MAX_REPLACEMENTS) return false
        renew(expected = rejected)
    }

    private suspend fun renew(expected: String?): Boolean {
        val fresh = fetch().getOrElse {
            // También se cancela sola si la sesión cambia mientras tanto: eso no es que alguien pare la canción.
            currentCoroutineContext().ensureActive()
            // Sin red no gasta intento: la siguiente canción vuelve a probar.
            if (expected != null && !LoadProblem.isOffline(it)) replacements++
            Timber.tag(TAG).w("No se pudo pedir otra identidad de visitante: %s", it.javaClass.simpleName)
            return false
        }
        if (expected != null) replacements++
        save(fresh)
        if (!put(fresh, expected)) return false
        if (expected != null) Timber.tag(TAG).i("Identidad de visitante cambiada (%d de %d)", replacements, MAX_REPLACEMENTS)
        return true
    }

    /** La sesión puede haber llegado entre medias (alguien entra, o el llavero tardó en abrirse): entonces no se toca. */
    private fun put(identity: String, expected: String?): Boolean = synchronized(session) {
        // InnerTubeX ya pone él la que acaba de pedir, si la sesión no ha cambiado.
        if (signedIn() || (expected != null && current() != expected && current() != identity)) return false
        use(identity)
        true
    }

    companion object {
        /** Una de cada nueve salía mala (medido el 22/12): dos seguidas es muy raro, y así nunca hay bucle. */
        const val MAX_REPLACEMENTS = 2
        internal const val TAG = "YouTube"
    }
}

/** Mira por qué dice 400 el reproductor: InnerTubeX tira esa respuesta sin leerla. Nunca apunta la identidad. */
internal class PlayerRejections {
    /** La última identidad rechazada por ella misma, no por el vídeo ni por la petición, y cuántos rechazos van. */
    @Volatile private var last: Pair<Int, String>? = null
    @Volatile private var logged: Pair<String?, String>? = null

    fun watch(client: HttpClient) = client.plugin(HttpSend).intercept { request ->
        val call = execute(request)
        if (call.response.status != HttpStatusCode.BadRequest || !request.url.encodedPath.endsWith("/player")) return@intercept call
        val saved = call.save()
        val reason = reason(runCatching { saved.response.bodyAsText() }.getOrDefault(""))
        val visitor = request.headers["X-Goog-Visitor-Id"]
        if (visitor != null && reason == FAILED_PRECONDITION) synchronized(this) { last = count + 1 to visitor }
        // Cada canción lo repite muchas veces: con una basta.
        if (logged != visitor to reason) {
            logged = visitor to reason
            Timber.tag(VisitorIdentity.TAG).w("El reproductor responde 400: %s", reason)
        }
        saved
    }

    val count: Int get() = last?.first ?: 0

    /**
     * La identidad rechazada después de los primeros [seen] rechazos, o null: un vídeo no disponible responde 200, y sin red no
     * hay respuesta. No vale mirar el error final: si además falla la página del reproductor, InnerTubeX devuelve ese otro.
     */
    fun identitySince(seen: Int): String? = last?.takeIf { it.first > seen }?.second

    companion object {
        const val FAILED_PRECONDITION = "failedPrecondition"

        /** Solo el código del motivo: el texto de YouTube podría repetir algo de la petición. */
        fun reason(body: String): String = runCatching {
            JSONObject(body).getJSONObject("error").getJSONArray("errors").getJSONObject(0).getString("reason")
        }.getOrNull()?.takeIf { r -> r.length in 1..40 && r.all { it in 'a'..'z' || it in 'A'..'Z' || it == '_' } } ?: "sin motivo"
    }
}
