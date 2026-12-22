package io.github.iaguito22.oto.playback

import android.os.Bundle
import kotlin.math.abs

/**
 * El sitio de una canción en la cola, en orden de reproducción, para devolverla a él. Entre quitarla y deshacerlo la cola
 * puede avanzar, recortarse o recibir otras: por eso cuenta junto a quién estaba y no solo el número.
 */
internal data class QueueSpot(val at: Int, val after: String?, val before: String?, val ahead: Boolean) {
    /**
     * Dónde meterla en [ids] (la cola de ahora, con [current] sonando), o null si ya no hay ninguna de sus vecinas: es otra
     * cola. Lo que estaba por sonar sigue por sonar, detrás de las [manual] puestas a mano.
     */
    fun restoredAt(ids: List<String>, current: Int, manual: Int = 0): Int? {
        fun find(id: String?, near: Int) = ids.indices.filter { ids[it] == id }.minByOrNull { abs(it - near) }
        val place = find(after, at - 1)?.plus(1) ?: find(before, at) ?: return null
        return if (ahead) maxOf(place, current + 1 + manual) else place
    }

    fun toBundle() = Bundle().apply {
        putInt("at", at)
        putString("after", after)
        putString("before", before)
        putBoolean("ahead", ahead)
    }

    companion object {
        fun of(ids: List<String>, current: Int, at: Int) = QueueSpot(at, ids.getOrNull(at - 1), ids.getOrNull(at + 1), at > current)

        fun from(b: Bundle) = QueueSpot(b.getInt("at"), b.getString("after"), b.getString("before"), b.getBoolean("ahead"))
    }
}

/** La misma entrada en la cola de ahora, aunque se haya corrido de sitio. */
internal fun List<QueueEntry>.nearest(entry: QueueEntry): QueueEntry? =
    filter { it.id == entry.id }.minByOrNull { abs(it.index - entry.index) }
