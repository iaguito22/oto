package io.github.iaguito22.oto.ui.isla

import io.github.iaguito22.oto.playback.QueueEntry

/** La copia local conserva los índices de Media3 durante TODO el gesto, incluso al cruzar otro duplicado. */
internal fun keysOf(list: List<QueueEntry>): List<String> {
    val seen = HashSet<String>()
    val duplicates = HashSet<String>()
    for (entry in list) if (!seen.add(entry.id)) duplicates.add(entry.id)
    return list.map { if (it.id in duplicates) "${it.id}#${it.index}" else it.id }
}
