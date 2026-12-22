package io.github.iaguito22.oto.desktop.ui

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiTickTest {
    @Test fun `quien despierta a horas distintas acaba en el mismo tic`() {
        val wakes = listOf(6_001L, 6_013L, 6_030L, 6_049L).map { it + untilNextUiTick(it, UI_TICK_MS) }
        assertEquals(setOf(6_060L), wakes.toSet())
    }

    @Test fun `las esperas largas caen en la misma rejilla`() {
        for (now in 0L..500L) assertEquals(0L, (now + untilNextUiTick(now, 2 * UI_TICK_MS)) % UI_TICK_MS)
    }

    @Test fun `un despertar adelantado no da dos tics seguidos`() {
        assertEquals(61L, untilNextUiTick(59L, UI_TICK_MS))
        for (now in 0L..500L) assertTrue(untilNextUiTick(now, UI_TICK_MS) >= UI_TICK_MS / 6)
    }

    @Test fun `quien espera a la vez despierta junto y cancelar uno no para a los demas`() = runBlocking {
        val woke = java.util.concurrent.ConcurrentLinkedQueue<Long>()
        withTimeout(5_000) {
            repeat(3) {
                val cancelled = launch { awaitUiTick(); error("no debería despertar") }
                val waiting = List(3) { launch { awaitUiTick(); woke += System.nanoTime() / 1_000_000L } }
                kotlinx.coroutines.yield()
                cancelled.cancel()
                waiting.forEach { it.join() }
                // El reloj se para sin nadie y vuelve a arrancar.
                delay(3 * UI_TICK_MS)
            }
        }
        assertEquals(9, woke.size)
        woke.chunked(3).forEach { assertTrue("despertaron separados: $it", it.max() - it.min() < UI_TICK_MS / 2) }
    }
}
