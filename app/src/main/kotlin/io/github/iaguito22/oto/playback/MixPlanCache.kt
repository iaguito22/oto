package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.dj.DjTransitionPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async

/** Solo Main toca las entradas. El cálculo recibe una instantánea y se comparte incluso en curso. */
internal class MixPlanCache<K>(private val scope: CoroutineScope) {
    private val entries = ArrayDeque<Pair<K, Deferred<DjTransitionPlan>>>(4)

    fun request(key: K, calculate: () -> DjTransitionPlan): Deferred<DjTransitionPlan> =
        requestPrepared(key) { calculate }

    fun requestPrepared(key: K, prepare: () -> () -> DjTransitionPlan): Deferred<DjTransitionPlan> {
        entries.firstOrNull { it.first == key && !it.second.isCancelled }?.let { return it.second }
        val calculate = prepare()
        val result = scope.async(Dispatchers.Default) { calculate() }
        entries.addFirst(key to result)
        if (entries.size > 4) entries.removeLast()
        return result
    }
}

/** El tick no suspende: una petición pendiente se vuelve a consultar con la pareja actual. */
internal suspend fun Deferred<DjTransitionPlan>.planIfReady(poll: Boolean): DjTransitionPlan? =
    if (poll && !isCompleted) null else await()
