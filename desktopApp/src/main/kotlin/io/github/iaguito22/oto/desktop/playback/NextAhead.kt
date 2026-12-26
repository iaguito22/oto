package io.github.iaguito22.oto.desktop.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Baja la siguiente cuando no hay mezcla que la prepare (ahorro de RAM, sin mezclas ni fundido, «Enteras»). Antes se pedía
 * al acabar la anterior, y el silencio entre las dos duraba lo que tardase la red. Solo la deja en la caché de audio: ni
 * decodifica ni analiza. Se usa desde un solo hilo a la vez.
 */
internal class NextAhead(private val scope: CoroutineScope, private val fetch: suspend (id: String) -> Unit) {
    private var id: String? = null
    private var job: Job? = null

    /**
     * [current] es la que toca ahora y [loaded] si ya está entera; [next], la que viene, o null si no hay o la prepara la
     * mezcla. No compite con la que suena: hasta que está entera solo sigue bajando si es ella misma (se saltó a medias).
     */
    fun update(current: String?, loaded: Boolean, next: String?) {
        val want = when {
            next == null -> null
            loaded -> next
            id == current -> id
            else -> null
        }
        if (want == id) return
        job?.cancel()
        id = want
        job = want?.let { scope.launch(Dispatchers.IO) { fetch(it) } }
    }
}
