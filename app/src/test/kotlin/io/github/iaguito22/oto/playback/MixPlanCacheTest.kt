package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.dj.DjTransitionPlanner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MixPlanCacheTest {
    @Test fun pendingPlanDoesNotSuspendTheTick() = runBlocking {
        val pending = CompletableDeferred<io.github.iaguito22.oto.dj.DjTransitionPlan>()
        assertNull(pending.planIfReady(poll = true))
        pending.cancel()
    }

    @Test fun tickOnlyCollectsTheSamePlanAsTheSynchronousPlanner() = runBlocking {
        val tick = Thread.currentThread()
        val cache = MixPlanCache<String>(this)
        val expected = DjTransitionPlanner.plan(185_000L, 8_000L, autoLength = true)
        val first = cache.request("A-B") {
            assertNotSame(tick, Thread.currentThread())
            DjTransitionPlanner.plan(185_000L, 8_000L, autoLength = true)
        }
        assertSame(first, cache.request("A-B") { error("duplicate") })
        assertEquals(expected, first.await())
        assertEquals(expected, first.planIfReady(poll = true))
        assertSame(first, cache.request("A-B") { error("recalculated") })
        assertNotSame(first, cache.request("B-C") { expected })
    }
}
