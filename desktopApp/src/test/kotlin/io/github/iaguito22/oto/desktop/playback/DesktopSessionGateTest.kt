package io.github.iaguito22.oto.desktop.playback

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class DesktopSessionGateTest {
    @Test fun closeWaitsForActiveRunAndRejectsLateRuns() {
        val gate = DesktopSessionGate()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closing = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val run = thread { gate.run { entered.countDown(); release.await(3, TimeUnit.SECONDS) } }
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        val close = thread { closing.countDown(); gate.close { closed.countDown() } }
        try {
            assertTrue(closing.await(2, TimeUnit.SECONDS))
            assertFalse(closed.await(100, TimeUnit.MILLISECONDS))
        } finally {
            release.countDown()
            run.join(3000)
            close.join(3000)
        }
        assertEquals(0L, closed.count)
        gate.close { fail("Cierre duplicado") }
        assertThrows(IllegalStateException::class.java) { gate.run { fail("Sesión cerrada") } }
    }
}
