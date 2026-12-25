package io.github.iaguito22.oto.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Mapa de estados de [Downloads] agrupado en lote.
 *
 * `MutableStateFlow.update { it + (id to state) }` copia el mapa entero en cada callback de
 * `DownloadManager`, lo que convierte encolar o borrar N descargas en O(N²). Aquí los cambios
 * rápidos se acumulan en un `HashMap` y se publica una sola instantánea por lote (O(N));
 * si no hay ningún lote abierto, el primer cambio se publica al instante.
 */
internal class DownloadStates(
    private val scheduleFlush: (flush: () -> Unit) -> Unit,
) {
    private val lock = Any()
    private val current = HashMap<String, Int>()
    private val _flow = MutableStateFlow<Map<String, Int>>(emptyMap())
    private var initialMerged = false
    private val removedBeforeInitial = HashSet<String>()
    private var dirty = false
    private var scheduled = false
    private var batchDepth = 0

    val flow: StateFlow<Map<String, Int>> = _flow.asStateFlow()

    val value: Map<String, Int>
        get() = _flow.value

    /** Mezcla el índice inicial manteniendo cualquier estado vivo o borrado recibido antes. */
    fun mergeInitial(initial: Map<String, Int>) {
        synchronized(lock) {
            // Igual que `all + it`: lo que ya llegó por listener manda sobre la lectura de disco,
            // y lo eliminado durante la lectura no resucita.
            val merged = HashMap<String, Int>(initial.size + current.size)
            for ((id, state) in initial) {
                if (id !in removedBeforeInitial) merged[id] = state
            }
            if (current.isNotEmpty()) merged.putAll(current)
            current.clear()
            current.putAll(merged)
            removedBeforeInitial.clear()
            initialMerged = true
            dirty = false
            _flow.value = snapshotLocked()
        }
    }

    fun put(id: String, state: Int) {
        synchronized(lock) {
            if (!initialMerged) removedBeforeInitial.remove(id)
            if (current[id] == state) return
            current[id] = state
            onChangeLocked()
        }
    }

    fun remove(id: String) {
        synchronized(lock) {
            if (!initialMerged) removedBeforeInitial.add(id)
            if (current.remove(id) == null) return
            onChangeLocked()
        }
    }

    /** Publica inmediatamente si hay cambios acumulados. */
    fun flush() {
        synchronized(lock) {
            scheduled = false
            if (!dirty) return
            dirty = false
            _flow.value = snapshotLocked()
        }
    }

    /** Agrupa múltiples cambios síncronos en una única publicación final. */
    inline fun batch(block: () -> Unit) {
        beginBatch()
        try {
            block()
        } finally {
            endBatch()
        }
    }

    @PublishedApi
    internal fun beginBatch() {
        synchronized(lock) { batchDepth++ }
    }

    @PublishedApi
    internal fun endBatch() {
        synchronized(lock) {
            batchDepth--
            if (batchDepth == 0 && dirty && !scheduled) {
                dirty = false
                _flow.value = snapshotLocked()
            }
        }
    }

    private fun onChangeLocked() {
        if (batchDepth > 0 || scheduled) {
            dirty = true
            return
        }
        // Primer cambio fuera de un lote: publica al instante y abre un lote
        // para agrupar cualquier ráfaga que llegue detrás.
        dirty = false
        scheduled = true
        _flow.value = snapshotLocked()
        scheduleFlush(::flush)
    }

    private fun snapshotLocked(): Map<String, Int> =
        if (current.isEmpty()) emptyMap() else HashMap(current)
}
