package io.github.iaguito22.oto.playback

/** El coste de empezar de cero no invalida el trabajo de esta misma pareja. */
internal fun keepStemPlan(
    pair: Triple<String, Int, String>,
    workingPair: Triple<String, Int, String>?,
    positionMs: Long,
    cueMs: Long,
): Boolean = pair == workingPair && positionMs < cueMs

/**
 * Un puente con stems a medias cuyo plan ya no es el de ahora (llegó el análisis entero de la que suena, la letra…) se
 * para y se rehace con el nuevo si queda [minLeftMs] hasta su pre-roll, como mucho [maxRestarts] veces por pareja (un
 * plan que va y viene no lo para sin fin). Sin stems el render dura segundos: se deja acabar y luego se rehace como
 * siempre. Antes seguía hasta el final separando tramos que ya no servían (banco del 16/12: 111 s, la mezcla sin stems).
 */
internal fun restartStaleStemRender(
    renderingStems: Boolean,
    differs: Boolean,
    leftToPreRollMs: Long,
    restarts: Int,
    minLeftMs: Long = 6_000L,
    maxRestarts: Int = 2,
): Boolean = renderingStems && differs && leftToPreRollMs >= minLeftMs && restarts < maxRestarts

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
