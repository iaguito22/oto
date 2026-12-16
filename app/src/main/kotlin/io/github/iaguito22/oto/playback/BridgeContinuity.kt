package io.github.iaguito22.oto.playback

/** El coste de empezar de cero no invalida el trabajo de esta misma pareja. */
internal fun keepStemPlan(
    pair: Triple<String, Int, String>,
    workingPair: Triple<String, Int, String>?,
    positionMs: Long,
    cueMs: Long,
): Boolean = pair == workingPair && positionMs < cueMs

/** Una sola vuelta atrás. La propiedad del WAV pasa al llamante al recuperarlo. */
internal class BridgeReturnSlot<T : Any>(private val dispose: (T) -> Unit) {
    private var saved: Pair<Triple<String, Int, String>, T>? = null

    fun store(key: Triple<String, Int, String>, value: T) {
        clear()
        saved = key to value
    }

    fun has(key: Triple<String, Int, String>): Boolean = saved?.first == key

    fun take(key: Triple<String, Int, String>): T? {
        val previous = saved ?: return null
        if (previous.first != key) return null
        saved = null
        return previous.second
    }

    fun clear() {
        saved?.let { dispose(it.second) }
        saved = null
    }
}
