package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MixPrepProgressTest {
    @Test
    fun globalFractionIsMonotonicAcrossStagesWithAndWithoutStems() {
        val stagesWithStems = listOf(
            MixPrepStage.LoadingNext,
            MixPrepStage.Analyzing,
            MixPrepStage.Planning,
            MixPrepStage.DecodingSlices,
            MixPrepStage.SeparatingStems,
            MixPrepStage.RenderingBridge,
            MixPrepStage.Arming,
        )
        var prev = -1f
        for (stage in stagesWithStems) {
            for (u in listOf(0f, 0.5f, 1f)) {
                val f = MixPrepProgress.globalFraction(stage, u, withStems = true)
                assertTrue("Expected $f in 0..1 for $stage@$u", f in 0f..1f)
                assertTrue("Expected monotonic $f >= $prev for $stage@$u", f >= prev)
                prev = f
            }
        }
        assertTrue("Final fraction should approach 1.0 (was $prev)", prev >= 0.95f)

        var prevNoStems = -1f
        for (stage in stagesWithStems) {
            val f = MixPrepProgress.globalFraction(stage, 0.5f, withStems = false)
            assertTrue("Expected monotonic without stems $f >= $prevNoStems for $stage", f >= prevNoStems)
            prevNoStems = f
        }
    }

    @Test
    fun globalFractionClampsOutOfRangeStageFraction() {
        assertEquals(
            MixPrepProgress.globalFraction(MixPrepStage.SeparatingStems, 0f, true),
            MixPrepProgress.globalFraction(MixPrepStage.SeparatingStems, -0.5f, true),
            1e-6f,
        )
        assertEquals(
            MixPrepProgress.globalFraction(MixPrepStage.SeparatingStems, 1f, true),
            MixPrepProgress.globalFraction(MixPrepStage.SeparatingStems, 2.5f, true),
            1e-6f,
        )
    }
}
