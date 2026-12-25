package io.github.iaguito22.oto.playback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun carChildCounts(
    parents: List<String>,
    hasSubscribers: (String) -> Boolean,
    count: suspend (String) -> Int,
): List<Pair<String, Int>> {
    val subscribed = parents.distinct().filter(hasSubscribers)
    if (subscribed.isEmpty()) return emptyList()
    return withContext(Dispatchers.Default) {
        subscribed.map { p -> p to runCatching { count(p) }.getOrDefault(0) }
    }
}
