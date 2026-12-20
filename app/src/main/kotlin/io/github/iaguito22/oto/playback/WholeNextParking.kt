package io.github.iaguito22.oto.playback

import java.util.concurrent.atomic.AtomicLong

/**
 * La siguiente (B) cuya descarga entera se paró porque el puente lee su tramo (ver `Crossfade.onIncomingSliceNeeded`).
 * Mientras siga aparcada no se vuelve a bajar entera; si el puente la suelta (cancelado, fallido, tirado) o B deja de
 * ser la siguiente, se olvida y la descarga entera vuelve.
 */
internal class WholeNextParking {
    var parkedId: String? = null
        private set

    fun park(id: String) {
        parkedId = id
    }

    /** El puente ya no lee [id]. `true` si estaba aparcada: hay que retomar su descarga entera. */
    fun release(id: String): Boolean {
        if (parkedId != id) return false
        parkedId = null
        return true
    }

    /** ¿Bajar entera [nextId]? Una aparcada que ya no es la siguiente se olvida. */
    fun shouldFetchWhole(nextId: String): Boolean {
        if (parkedId != null && parkedId != nextId) parkedId = null
        return nextId != parkedId
    }
}

/** En [Crossfade]: la B cuyo tramo lee el puente, para avisar una vez cuando deja de leerlo. */
internal class IncomingSliceHold {
    private var held: String? = null

    /** El puente lee [id]. Devuelve la que tenía antes si era otra (queda suelta). */
    fun hold(id: String): String? {
        val previous = held?.takeIf { it != id }
        held = id
        return previous
    }

    /** Devuelve la que tenía si [stillHolding] dice que el puente ya no la lee (una sola vez). */
    fun check(stillHolding: (String) -> Boolean): String? {
        val id = held ?: return null
        if (stillHolding(id)) return null
        held = null
        return id
    }
}

/**
 * Puerta sin hueco entre el aviso de datos nuevos (`notifyTrackDataReady`) y el paso de [Crossfade] que decide si
 * arranca un puente: evita que el pre-análisis de candidatas o de la 3.ª canción entre en CPU a la vez que QNN GPU.
 */
internal class BridgePreparationGate {
    private val readySeq = AtomicLong(0L)
    private val checkedSeq = AtomicLong(0L)

    fun onDataReady() {
        readySeq.incrementAndGet()
    }

    fun beginStep(): Long = readySeq.get()

    fun endStep(seen: Long) {
        checkedSeq.accumulateAndGet(seen, ::maxOf)
    }

    fun reset() {
        checkedSeq.set(readySeq.get())
    }

    fun isBusy(renderActive: Boolean): Boolean = renderActive || checkedSeq.get() < readySeq.get()
}
