package io.github.iaguito22.oto.ui.isla

import io.github.iaguito22.oto.playback.QueueEntry
import org.junit.Assert.*
import org.junit.Test

class QueueOrderTest {
    @Test fun draggingPastAnotherCopyKeepsTheSameRowAtTheTop() {
        val queue = List(120) { i -> QueueEntry(i + 1, "song-${i % 40}", "Tema", "Artista", null) }
        val moving = queue.toMutableList()
        val key = keysOf(queue).last()
        for (i in moving.lastIndex downTo 1) {
            moving.add(i - 1, moving.removeAt(i))
            assertEquals(i - 1, keysOf(moving).indexOf(key))
        }
        assertEquals(queue.last(), moving.first())
    }
}
