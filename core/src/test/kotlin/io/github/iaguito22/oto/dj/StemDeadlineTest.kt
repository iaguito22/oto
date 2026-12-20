package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.StemTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ronda app 1 (16/12): «good guy» → FUNERAL. El plan contaba con stems porque quedaba A de sobra hasta su final
 * (`StemTiming.canPlanStems`), pero la mezcla empezaba mucho antes: 121 s de stems con 112 s de plazo hasta su pre-roll.
 * El mashup sonó sin stems, con las dos voces encima (2, «voces que chocan»). Un plan con stems que no llegan a su propio
 * pre-roll se rehace sin ellos.
 */
class StemDeadlineTest {
    private fun plan(stems: Boolean, preRollStartMs: Long) = DjTransitionPlan(
        style = DjTransitionStyle.SmoothEqualPower,
        fadeDurationMs = 20_000L,
        outgoingFadeStartMs = preRollStartMs + 8_000L,
        incomingStartMs = 10_000L,
        bridgeSpec = DjBridgeSpec(
            style = if (stems) DjBridgeStyle.ClubMashup else DjBridgeStyle.BeatMatchLongMix,
            cueOutStartMs = preRollStartMs + 8_000L, cueOutEndMs = preRollStartMs + 36_000L,
            entryInMs = 10_000L, dryBResumeMs = 40_000L, transitionDurationMs = 28_000L, preRollMs = 8_000L,
            preRollStartMs = preRollStartMs, useStems = stems,
        ),
    )

    @Test
    fun aStemPlanWhoseStemsCannotArriveBeforeItsPreRollIsMadeAgainWithoutThem() {
        val asked = ArrayList<Boolean>()
        val p = StemDeadline.plan(
            stemsOk = true, stemWorkInProgress = false, positionMs = 50_000L, msPerChunk = 10_117L,
            fallbackMsPerChunk = StemTiming.ANDROID_FALLBACK_MS_PER_CHUNK, reserveMs = 8_000L,
            estimateMs = { _, perChunk -> 12 * perChunk },
        ) { stems -> asked += stems; plan(stems, preRollStartMs = 170_000L) }
        assertEquals(listOf(true, false), asked)
        assertFalse(p.bridgeSpec!!.useStems)
    }

    @Test
    fun stemsThatArriveInTimeKeepThePlan() {
        val asked = ArrayList<Boolean>()
        val p = StemDeadline.plan(
            stemsOk = true, stemWorkInProgress = false, positionMs = 50_000L, msPerChunk = 10_117L,
            fallbackMsPerChunk = StemTiming.ANDROID_FALLBACK_MS_PER_CHUNK, reserveMs = 8_000L,
            estimateMs = { _, perChunk -> 6 * perChunk },
        ) { stems -> asked += stems; plan(stems, preRollStartMs = 170_000L) }
        assertEquals(listOf(true), asked)
        assertTrue(p.bridgeSpec!!.useStems)
    }

    /** Sweet Dreams → Firework: entra a 40 s y sale a 94; con sus stems ya adelantados (en la caché) no hay nada que esperar. */
    @Test
    fun stemsAlreadyInTheCacheKeepThePlanEvenWithLittleTime() {
        val asked = ArrayList<Boolean>()
        val p = StemDeadline.plan(
            stemsOk = true, stemWorkInProgress = false, positionMs = 40_000L, msPerChunk = 10_117L,
            fallbackMsPerChunk = StemTiming.ANDROID_FALLBACK_MS_PER_CHUNK, reserveMs = 8_000L,
            estimateMs = { _, _ -> 0L },
        ) { stems -> asked += stems; plan(stems, preRollStartMs = 52_000L) }
        assertEquals(listOf(true), asked)
        assertTrue(p.bridgeSpec!!.useStems)
    }

    @Test
    fun stemsAlreadyBeingSeparatedKeepThePlan() {
        val asked = ArrayList<Boolean>()
        StemDeadline.plan(
            stemsOk = true, stemWorkInProgress = true, positionMs = 150_000L, msPerChunk = 10_117L,
            fallbackMsPerChunk = StemTiming.ANDROID_FALLBACK_MS_PER_CHUNK, reserveMs = 8_000L,
            estimateMs = { _, perChunk -> 12 * perChunk },
        ) { stems -> asked += stems; plan(stems, preRollStartMs = 170_000L) }
        assertEquals(listOf(true), asked)
    }

    @Test
    fun withoutAMeasureTheFallbackCostPerChunkDecides() {
        val asked = ArrayList<Boolean>()
        StemDeadline.plan(
            stemsOk = true, stemWorkInProgress = false, positionMs = 80_000L, msPerChunk = null,
            fallbackMsPerChunk = 9_000L, reserveMs = 8_000L,
            estimateMs = { _, perChunk -> 10 * perChunk },
        ) { stems -> asked += stems; plan(stems, preRollStartMs = 160_000L) }
        assertEquals(listOf(true, false), asked)
    }
}
