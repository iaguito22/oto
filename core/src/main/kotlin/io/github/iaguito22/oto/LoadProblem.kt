package io.github.iaguito22.oto

import com.metrolist.innertubex.extraction.StreamResolveException
import timber.log.Timber
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.channels.UnresolvedAddressException
import java.nio.file.FileSystemException

/**
 * Un fallo cuyo mensaje ya está escrito para quien usa Oto: un enlace malo, una lista privada, falta la cuenta…
 * [retry]: volver a intentarlo tal cual puede arreglarlo.
 */
class ExplainedException(message: String, val retry: Boolean = false, cause: Throwable? = null) : Exception(message, cause)

/** Por qué no se pudo traer algo de internet, igual en todas las pantallas. El detalle técnico va al registro ([noted]). */
data class LoadProblem(val title: String, val hint: String = "", val retry: Boolean = true) {
    /** En una sola frase, donde no caben título y explicación. */
    val text: String get() = if (hint.isEmpty()) title else "$title. $hint"

    companion object {
        val Offline = LoadProblem("Sin conexión", "Comprueba tu internet y vuelve a intentarlo.")
        val Rejected = LoadProblem("YouTube no ha respondido bien", "Prueba otra vez en unos minutos.")
        val Unavailable = LoadProblem("Esta canción no está disponible en YouTube", retry = false)

        fun of(error: Throwable): LoadProblem {
            chain(error).firstNotNullOfOrNull { it as? ExplainedException }?.let { return LoadProblem(it.message.orEmpty(), retry = it.retry) }
            if (isOffline(error)) return Offline
            return if (chain(error).any { (it as? StreamResolveException)?.reason in UNAVAILABLE }) Unavailable else Rejected
        }

        /** Como [of], y deja la causa en el registro. [what]: qué se estaba cargando, sin nombres ni búsquedas. */
        fun noted(what: String, error: Throwable): LoadProblem {
            Timber.tag(TAG).w("%s: %s", what, cause(error))
            return of(error)
        }

        /** No se llegó al servidor o se cortó a medias. Los fallos del disco también son IOException, y no lo son. */
        fun isOffline(error: Throwable): Boolean {
            val all = chain(error)
            if (all.any { it is FileSystemException || it is FileNotFoundException }) return false
            return all.any { it is IOException || it is UnresolvedAddressException }
        }

        /** La causa en una línea. De las direcciones queda solo el servidor: el resto lleva claves y lo que se buscaba. */
        fun cause(error: Throwable): String = chain(error).joinToString(" ← ") { e ->
            val message = e.message.orEmpty().lineSequence().firstOrNull().orEmpty().replace(URL, "$1").take(MAX_CAUSE)
            if (message.isEmpty()) e.javaClass.simpleName else "${e.javaClass.simpleName}: $message"
        }

        private fun chain(error: Throwable) = generateSequence(error) { it.cause }.take(6).toList()

        private val UNAVAILABLE = setOf(StreamResolveException.Reason.UNAVAILABLE, StreamResolveException.Reason.AGE_RESTRICTED,
            StreamResolveException.Reason.EXPLICIT_UNSUPPORTED, StreamResolveException.Reason.NO_MUSIC_VIDEO)

        const val TAG = "oto.red"
        private const val MAX_CAUSE = 200
        private val URL = Regex("""(https?://[^\s/?#\],]+)[^\s\],]*""")
    }
}
