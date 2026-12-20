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

    /**
     * Banco del 16/12: la semilla con solo su principio analizado; a los 17 s llega el entero, el plan cambia y el puente
     * con stems del plan viejo seguía 111 s más. La mezcla salió sin stems. Se para y se rehace si queda tiempo.
     */
    @Test fun aStemRenderWithAnOutdatedPlanRestarts() {
        assertTrue(restartStaleStemRender(renderingStems = true, differs = true, leftToPreRollMs = 125_000L, restarts = 0))
        assertFalse(restartStaleStemRender(renderingStems = true, differs = false, leftToPreRollMs = 125_000L, restarts = 0))
        // Sin stems el render dura segundos: se deja acabar y luego se rehace como siempre.
        assertFalse(restartStaleStemRender(renderingStems = false, differs = true, leftToPreRollMs = 125_000L, restarts = 0))
        assertFalse(restartStaleStemRender(renderingStems = true, differs = true, leftToPreRollMs = 3_000L, restarts = 0))
        // Un plan que va y viene no lo para sin fin.
        assertFalse(restartStaleStemRender(renderingStems = true, differs = true, leftToPreRollMs = 125_000L, restarts = 2))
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
