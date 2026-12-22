package io.github.iaguito22.oto.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QueueSpotTest {
    private fun ids(s: String) = s.map { it.toString() }
    private fun undo(before: String, current: Char, gone: Char, now: String, playing: Char, manual: Int = 0): String? {
        val spot = QueueSpot.of(ids(before), before.indexOf(current), before.indexOf(gone))
        val at = spot.restoredAt(ids(now), now.indexOf(playing), manual) ?: return null
        return StringBuilder(now).insert(at, gone).toString()
    }

    @Test fun goesBackToItsPlace() {
        assertEquals("ABCDE", undo("ABCDE", 'A', 'C', "ABDE", 'A'))
        assertEquals("ABCDE", undo("ABCDE", 'A', 'B', "ACDE", 'A'))
        assertEquals("ABCDE", undo("ABCDE", 'A', 'E', "ABCD", 'A'))
    }

    @Test fun theQueueMovedOnMeanwhile() {
        // Se quitó la siguiente y empezó la de después: sigue por sonar, no detrás de la que suena.
        assertEquals("ACBDE", undo("ABCDE", 'A', 'B', "ACDE", 'C'))
        // La radio recortó lo ya sonado.
        assertEquals("CDEF", undo("ABCDEF", 'C', 'E', "CDF", 'C'))
        // Otra entró a mano entre medias.
        assertEquals("AXBCD", undo("ABCD", 'A', 'C', "AXBD", 'A'))
    }

    @Test fun behindInALoopStaysBehind() {
        assertEquals("ABCD", undo("ABCD", 'C', 'A', "BCD", 'C'))
        assertEquals("ABCD", undo("ABCD", 'C', 'B', "ACD", 'C'))
    }

    @Test fun aListSongDoesNotSplitWhatWasQueuedByHand() {
        // M y N puestas a mano justo después de quitar B, la siguiente de la lista.
        assertEquals("AMNBC", undo("ABC", 'A', 'B', "AMNC", 'A', manual = 2))
    }

    @Test fun anotherQueueIsLeftAlone() {
        assertNull(undo("ABCD", 'A', 'C', "XYZ", 'X'))
    }

    @Test fun repeatedSongsUseTheNearestNeighbour() {
        val spot = QueueSpot.of(ids("ABABC"), 0, 3)
        assertEquals(3, spot.restoredAt(ids("ABAC"), 0))
    }

    @Test fun remoteEntryIsFoundWhereItIsNow() {
        fun e(i: Int, id: String) = QueueEntry(i, id, id, "", null)
        val queue = listOf(e(4, "a"), e(5, "b"), e(9, "a"))
        assertEquals(9, queue.nearest(e(8, "a"))?.index)
        assertEquals(4, queue.nearest(e(5, "a"))?.index)
        assertNull(queue.nearest(e(5, "z")))
    }
}
