package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.SmartMixMode
import io.github.iaguito22.oto.StemMixMode

/**
 * Aleatorio de las listas a favor de las mezclas (Iago, 21/12): con la mezcla inteligente y la separación vocal en
 * «Siempre», las próximas se ordenan un poco por tempo y tono, como la radio ([RadioTempoOrder]). Son las mismas
 * canciones: no se quita ni se repite ninguna. Lo comparten el PC y el móvil.
 */
object ListMixOrder {
    /** Cuántas se ordenan, siempre detrás de la siguiente (su mezcla ya se prepara). */
    const val WINDOW = RadioTempoOrder.LOOKAHEAD + 2

    /** Una canción de la cola. [fixed]: la pusiste tú o la añadió la reproducción automática; ahí acaba la ventana. */
    data class Entry(val id: String, val artist: String, val fixed: Boolean = false)

    /** Solo con todo activado. [touched]: moviste canciones de la cola a mano, y ese orden manda. */
    fun applies(
        shuffled: Boolean,
        smart: SmartMixMode,
        stems: StemMixMode,
        modelReady: Boolean,
        wholeTracks: Boolean,
        touched: Boolean,
    ): Boolean = shuffled && !wholeTracks && !touched && modelReady &&
        smart == SmartMixMode.Always && stems == StemMixMode.Always

    /**
     * El orden nuevo (ids) de las que van detrás de la primera de [upcoming] (la siguiente), o null si no hay nada que
     * cambiar. Solo toca las [WINDOW] primeras y se para en la primera [Entry.fixed].
     */
    fun order(cache: AudioAnalysisCache, upcoming: List<Entry>): List<String>? {
        val next = upcoming.firstOrNull()?.takeIf { !it.fixed } ?: return null
        val slice = upcoming.drop(1).take(WINDOW).takeWhile { !it.fixed }
        val ids = slice.map { it.id }
        if (ids.size < 2 || (ids + next.id).toSet().size != ids.size + 1) return null
        val artists = (slice + next).associate { it.id to artistKey(it.artist) }
        return RadioTempoOrder.reorder(cache, next.id, ids, artists).takeIf { it != ids }
    }
}
