package io.github.iaguito22.oto

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class IdleWorkTest {
    @Test fun headsetPlayWakesRetriesEvenBeforeAudioStarts() = runBlocking {
        val gate = IdleWork(this, graceMs = 20)
        gate.interactive(false)
        delay(50)
        assertFalse(gate.allowed.value)
        gate.resumeRequested()
        assertTrue(gate.allowed.value)
        delay(50)
        assertFalse(gate.allowed.value)
    }

    @Test fun sleepsOnlyAfterGraceAndWakesForPlaybackOrScreen() = runBlocking {
        val gate = IdleWork(this, graceMs = 30)
        gate.interactive(true)
        gate.interactive(false)
        assertTrue(gate.allowed.value)
        gate.playing(true)
        delay(60)
        assertTrue(gate.allowed.value)
        gate.playing(false)
        delay(60)
        assertFalse(gate.allowed.value)
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { gate.awaitAllowed() }
        assertFalse(waiting.isCompleted)
        gate.interactive(true)
        withTimeout(1000) { waiting.join() }
        gate.interactive(false)
        delay(60)
        assertFalse(gate.allowed.value)
        gate.playing(true)
        assertTrue(gate.allowed.value)
    }
}
