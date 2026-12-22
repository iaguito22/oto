package io.github.iaguito22.oto.playback

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerTest {
    private class Bed(val scope: TestScope) {
        var skipped = 0L
        var expired = 0
        val timer = SleepTimer(scope.backgroundScope) { scope.testScheduler.currentTime + skipped }
        init {
            scope.backgroundScope.launch { timer.expired.collect { expired++ } }
            scope.runCurrent()
        }
        fun go(ms: Long) { scope.advanceTimeBy(ms); scope.runCurrent() }
    }

    @Test fun fadesOnlyAtTheEndThenPausesAndGivesTheVolumeBack() = runTest {
        val b = Bed(this)
        b.timer.minutes(15)
        b.go(15 * 60_000L - SleepTimer.FADE_MS - 1L)
        assertEquals(1f, b.timer.gain.value, 0f)
        b.go(SleepTimer.FADE_MS / 2)
        assertEquals(0.25f, b.timer.gain.value, 0.02f)
        assertEquals(0, b.expired)
        b.go(SleepTimer.FADE_MS / 2 + 200L)
        assertEquals(1, b.expired)
        assertEquals(0f, b.timer.gain.value, 0f)
        assertNull(b.timer.mode.value)
        b.go(1_000L)
        assertEquals(1f, b.timer.gain.value, 0f)
        assertEquals(1, b.expired)
    }

    @Test fun cancellingDuringTheFadeRaisesTheVolumeWithoutAJump() = runTest {
        val b = Bed(this)
        b.timer.minutes(15)
        b.go(15 * 60_000L - 3_000L)
        val low = b.timer.gain.value
        assertTrue(low < 0.05f)
        b.timer.cancel()
        runCurrent()
        assertTrue("sin salto: ${b.timer.gain.value}", b.timer.gain.value <= low + 0.11f)
        b.go(400L)
        assertEquals(1f, b.timer.gain.value, 0f)
        b.go(60_000L)
        assertEquals(0, b.expired)
    }

    @Test fun choosingAnotherTimeReplacesTheFirst() = runTest {
        val b = Bed(this)
        b.timer.minutes(15)
        b.go(10 * 60_000L)
        b.timer.minutes(30)
        b.go(10 * 60_000L)
        assertEquals(0, b.expired)
        b.go(20 * 60_000L + 200L)
        assertEquals(1, b.expired)
    }

    @Test fun aClockThatRanWhileThePhoneSleptIsNoticedSoon() = runTest {
        val b = Bed(this)
        b.timer.minutes(60)
        b.go(60_000L)
        b.skipped = 2 * 60 * 60_000L
        b.go(15_100L)
        assertEquals(1, b.expired)
    }

    @Test fun endOfSongWaitsForThePlayer() = runTest {
        val b = Bed(this)
        b.timer.endOfSong()
        b.go(60 * 60_000L)
        assertEquals(SleepTimer.Mode.EndOfSong, b.timer.mode.value)
        assertEquals(0, b.expired)
        b.timer.finish()
        assertNull(b.timer.mode.value)
        // La canción que acaba no toca un temporizador por minutos.
        b.timer.minutes(15)
        b.timer.finish()
        assertNotNull(b.timer.mode.value)
        b.timer.cancel()
    }

    @Test fun minutesLeftRoundsUp() {
        assertEquals(15, SleepTimer.minutesLeft(15 * 60_000L, 0L))
        assertEquals(15, SleepTimer.minutesLeft(15 * 60_000L, 59_000L))
        assertEquals(14, SleepTimer.minutesLeft(15 * 60_000L, 60_000L))
        assertEquals(1, SleepTimer.minutesLeft(1_000L, 0L))
        assertEquals(0, SleepTimer.minutesLeft(0L, 5_000L))
    }
}
