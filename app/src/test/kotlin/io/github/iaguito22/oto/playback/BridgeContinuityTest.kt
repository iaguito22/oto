package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.dj.stems.StemTiming
import org.junit.Assert.*
import org.junit.Test

class BridgeContinuityTest {
    private val ab = Triple("A", 0, "B")
    private val bc = Triple("B", 1, "C")

    @Test fun seekDoesNotChargeForTheSameStemsTwice() {
        val fresh = StemTiming.canPlanStems(232801L - 149000L, 10117L, 9000L)
        assertFalse(fresh)
        assertTrue(fresh || keepStemPlan(ab, ab, 149000L, 203584L))
        assertFalse(keepStemPlan(ab, bc, 149000L, 203584L))
        assertFalse(keepStemPlan(ab, ab, 221000L, 203584L))
        assertFalse(keepStemPlan(ab, null, 149000L, 203584L))
    }

    @Test fun nextThenPreviousCanReuseOnlyTheExactPairOnce() {
        val released = mutableListOf<String>()
        val slot = BridgeReturnSlot<String> { released.add(it) }
        slot.store(ab, "first")
        assertNull(slot.take(bc))
        assertNull(slot.take(Triple("A", 1, "B")))
        assertNull(slot.take(Triple("A", 0, "C")))
        assertEquals("first", slot.take(ab))
        assertNull(slot.take(ab))
        assertTrue(released.isEmpty())
        slot.store(ab, "second")
        slot.store(bc, "third")
        slot.clear()
        assertEquals(listOf("second", "third"), released)
        assertNull(slot.take(bc))
    }
}
