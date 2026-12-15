package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class CustomMixRendererTest {
    private fun synthSine(sr: Int, sec: Double, freqHz: Double, amp: Float = 0.35f): FloatArray {
        val frames = (sr * sec).toInt()
        val pcm = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * freqHz * i / sr) * amp).toFloat()
            pcm[i * 2] = s
            pcm[i * 2 + 1] = s
        }
        return pcm
    }

    @Test
    fun jsonRoundTripPreservesEveryControlAndNotes() {
        val orig = CustomMixRecipe(
            id = "mix-1",
            name = "Thriller × Let It Happen",
            createdAtMs = 1_700_000_000_000L,
            notes = "Subo agudos de B 1 compás antes y cruzo bajos justo al compás 5",
            tags = listOf("Referencia de stems", "Mezcla top"),
            trackAId = "Z85lxckrtzg",
            trackATitle = "Thriller",
            trackAArtist = "Michael Jackson",
            bpmA = 118.8,
            keyA = "12A",
            lufsA = -17.7,
            durationAMs = 357_800L,
            trackBId = "NMRhx71bGo4",
            trackBTitle = "Let It Happen",
            trackBArtist = "Tame Impala",
            bpmB = 125.0,
            keyB = "12A",
            lufsB = -11.9,
            durationBMs = 467_600L,
            preRollMs = 4_000L,
            cueOutStartMs = 295_230L,
            transitionDurationMs = 16_000L,
            entryInMs = 27_780L,
            postRollMs = 5_000L,
            manualConsole = true,
            engineStyleId = DjBridgeStyle.ClubMashup.id,
            stemRoleName = StemTransitionRole.MashupVocalsBOnA.name,
            tempoMode = CustomTempoMode.Manual,
            manualRatioA = 1.02,
            manualRatioB = 0.97,
            kickShiftMs = -35.0,
            returnGlide = true,
            useStems = true,
            autoLevelLufs = true,
            gainADb = 1.5f,
            gainBDb = -0.5f,
            aVocGain = 0.0f,
            aInstGain = 1.1f,
            bVocGain = 1.15f,
            bInstGain = 1.0f,
            bassSwapCenter = 0.50f,
            bassSwapWidth = 0.12f,
            midBlendStart = 0.25f,
            midBlendEnd = 0.78f,
            highBlendStart = 0.15f,
            highBlendEnd = 0.72f,
            vocalPocketDb = -3.0f,
            filterAMode = CustomFilterMode.HighPassSweep,
            filterAStartHz = 45f,
            filterAEndHz = 1_600f,
            filterBMode = CustomFilterMode.LowPassSweep,
            filterBStartHz = 1_200f,
            filterBEndHz = 16_000f,
            echoSendA = 0.55f,
            echoFeedback = 0.50f,
            echoBeats = 0.5f,
            echoVocalsOnlyA = true,
            reverbA = 0.30f,
            reverbB = 0.18f,
            reverbRoom = 0.58f,
            loopABars = 1,
            brakeAMs = 0L,
            silenceGapMs = 0L,
        )
        val parsed = CustomMixRecipe.fromJson(orig.toJson())
        assertEquals(orig, parsed)
    }

    @Test
    fun manualConsoleRendersCleanAudioWithStemsEqFxAndStretch() {
        val sr = 48_000
        val vocA = synthSine(sr, 12.0, 520.0, 0.20f)
        val instA = synthSine(sr, 12.0, 110.0, 0.25f)
        val sliceA = FloatArray(vocA.size) { vocA[it] + instA[it] }

        val vocB = synthSine(sr, 16.0, 660.0, 0.20f)
        val instB = synthSine(sr, 16.0, 95.0, 0.25f)
        val sliceB = FloatArray(vocB.size) { vocB[it] + instB[it] }

        val recipe = CustomMixRecipe(
            bpmA = 120.0,
            bpmB = 124.0,
            durationAMs = 60_000L,
            durationBMs = 60_000L,
            preRollMs = 2_000L,
            cueOutStartMs = 3_000L,
            transitionDurationMs = 4_000L,
            entryInMs = 1_000L,
            postRollMs = 2_000L,
            manualConsole = true,
            tempoMode = CustomTempoMode.DualAuto,
            useStems = true,
            filterAMode = CustomFilterMode.HighPassSweep,
            filterAStartHz = 45f,
            filterAEndHz = 1_200f,
            echoSendA = 0.45f,
            reverbA = 0.25f,
            reverbB = 0.20f,
        )
        val rendered = CustomMixRenderer.render(
            recipe = recipe,
            sliceA = sliceA,
            originAMs = 0L,
            sliceB = sliceB,
            originBMs = 0L,
            sr = sr,
            stemsA = SeparatedStems(vocA, instA, sr),
            stemsB = SeparatedStems(vocB, instB, sr),
        )
        assertTrue("Duración razonable (${rendered.totalMs})", rendered.totalMs >= 7_000L)
        var peak = 0f
        for (s in rendered.stereoPcm) {
            assertTrue("Sample finito", s.isFinite())
            peak = maxOf(peak, abs(s))
        }
        assertTrue("Audio con señal y sin recorte ($peak)", peak in 0.05f..1.00f)
    }

    @Test
    fun manualConsoleSupportsLoopAndVinylBrake() {
        val sr = 48_000
        val sliceA = synthSine(sr, 12.0, 220.0, 0.30f)
        val sliceB = synthSine(sr, 12.0, 330.0, 0.30f)
        val recipe = CustomMixRecipe(
            bpmA = 120.0,
            bpmB = 120.0,
            preRollMs = 1_000L,
            cueOutStartMs = 2_000L,
            transitionDurationMs = 4_000L,
            entryInMs = 1_000L,
            postRollMs = 1_500L,
            manualConsole = true,
            tempoMode = CustomTempoMode.Original,
            loopABars = 1,
            brakeAMs = 500L,
            silenceGapMs = 120L,
        )
        val rendered = CustomMixRenderer.render(recipe, sliceA, 0L, sliceB, 0L, sr)
        assertTrue(rendered.totalFrames > sr * 5)
        assertTrue(rendered.stereoPcm.all { it.isFinite() && abs(it) <= 1.0f })
    }
}
