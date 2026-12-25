package io.github.iaguito22.oto

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class IdleWorkTest {
    /** Se espera a que duerma en vez de dormir justo un poco más: con la máquina cargada, ese poco no basta. */
    private suspend fun IdleWork.sleeps() = withTimeout(10_000) { allowed.first { !it } }

    @Test fun headsetPlayWakesRetriesEvenBeforeAudioStarts(): Unit = runBlocking {
        val gate = IdleWork(this, graceMs = 300)
        gate.interactive(false)
        gate.sleeps()
        gate.resumeRequested()
        assertTrue(gate.allowed.value)
        gate.sleeps()
    }

    @Test fun sleepsOnlyAfterGraceAndWakesForPlaybackOrScreen(): Unit = runBlocking {
        val gate = IdleWork(this, graceMs = 30)
        gate.interactive(true)
        gate.interactive(false)
        assertTrue(gate.allowed.value)
        gate.playing(true)
        delay(60)
        assertTrue(gate.allowed.value)
        gate.playing(false)
        gate.sleeps()
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { gate.awaitAllowed() }
        assertFalse(waiting.isCompleted)
        gate.interactive(true)
        withTimeout(1000) { waiting.join() }
        gate.interactive(false)
        gate.sleeps()
        gate.playing(true)
        assertTrue(gate.allowed.value)
    }
}
