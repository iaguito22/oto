package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

class DjBridgeV3StylesTest {
    private fun synthTrackSlice(
        seconds: Double,
        bpm: Double,
        rootHz: Double,
        voiceHz: Double,
        sr: Int = 48_000,
    ): FloatArray {
        val frames = (seconds * sr).toInt()
        val pcm = FloatArray(frames * 2)
        val beatSamples = (60.0 / bpm * sr).toInt().coerceAtLeast(1)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val inBeat = f % beatSamples
            val kick = exp(-inBeat.toDouble() / (0.045 * sr)) * sin(2.0 * PI * 54.0 * inBeat / sr) * 0.45
            val padL = sin(2.0 * PI * rootHz * t) * 0.18 + sin(2.0 * PI * voiceHz * t) * 0.14
            val padR = sin(2.0 * PI * rootHz * 1.002 * t) * 0.18 + sin(2.0 * PI * voiceHz * t) * 0.14
            pcm[f * 2] = (kick + padL).toFloat()
            pcm[f * 2 + 1] = (kick + padR).toFloat()
        }
        return pcm
    }

    private fun synthStems(mix: FloatArray, voiceHz: Double, sr: Int = 48_000): SeparatedStems {
        val frames = mix.size / 2
        val vocals = FloatArray(mix.size)
        val inst = FloatArray(mix.size)
        for (f in 0 until frames) {
            val v = (sin(2.0 * PI * voiceHz * (f.toDouble() / sr)) * 0.14).toFloat()
            vocals[f * 2] = v; vocals[f * 2 + 1] = v
            inst[f * 2] = mix[f * 2] - v
            inst[f * 2 + 1] = mix[f * 2 + 1] - v
        }
        return SeparatedStems(vocals, inst, sr)
    }

    private fun checkRendered(name: String, rendered: RenderedDjBridge) {
        assertTrue("$name totalFrames > 0", rendered.totalFrames > 0)
        assertTrue("$name totalFrames matches array", rendered.stereoPcm.size >= rendered.totalFrames * 2)
        var maxAbs = 0f
        var energy = 0.0
        for (i in 0 until rendered.totalFrames * 2) {
            val v = rendered.stereoPcm[i]
            assertTrue("$name contiene muestra no finita en $i", v.isFinite())
            val a = abs(v)
            if (a > maxAbs) maxAbs = a
            energy += v * v
        }
        val rms = kotlin.math.sqrt(energy / (rendered.totalFrames * 2))
        assertTrue("$name sin silencio inesperado (rms=$rms)", rms > 0.01)
        assertTrue("$name sin recorte extremo (maxAbs=$maxAbs)", maxAbs <= 1.01f)
        assertTrue(
            "$name audibleSwitchMs (${rendered.audibleSwitchMs}) en rango [0..${rendered.totalMs}]",
            rendered.audibleSwitchMs in 0L..rendered.totalMs,
        )
    }

    @Test
    fun rendersAllSixV3TransitionStylesCleanlyWithAndWithoutStems() {
        val sliceA = synthTrackSlice(22.0, 124.0, 110.0, 440.0)
        val sliceB = synthTrackSlice(22.0, 128.0, 130.8, 523.25)
        val origins = 140_000L to 10_000L
        val stemsA = synthStems(sliceA, 440.0)
        val stemsB = synthStems(sliceB, 523.25)

        val loopSpec = DjBridgeSpec(
            style = DjBridgeStyle.OutroLoopMix,
            preRollStartMs = 141_000L,
            cueOutStartMs = 148_000L,
            cueOutEndMs = 155_740L,
            entryInMs = 12_000L,
            transitionDurationMs = 7_740L,
            dryBResumeMs = 26_000L,
            preRollMs = 7_000L,
            postRollMs = 7_000L,
            tempoMatchRatio = 1.016,
            outgoingTempoRatio = 0.985,
            loopCellStartMs = 146_065L,
            loopCellMs = 1_935L,
            bpmA = 124.0,
            bpmB = 128.0,
            bassSwapFrac = 0.52f,
            cutoffStartHz = 42f,
            cutoffEndHz = 280f,
            echoDelayMs = 483.8,
            reverbRoom = 0.2f,
            incomingGainMatch = 1f,
        )
        checkRendered("OutroLoopMix", DjBridgeRenderer.renderSliceBridge(loopSpec, sliceA, origins.first, sliceB, origins.second))

        val swapSpec = loopSpec.copy(
            style = DjBridgeStyle.DropSwap,
            cueOutEndMs = 154_500L,
            transitionDurationMs = 6_500L,
            pickupMs = 1_935L,
            silenceMs = 0L,
            loopCellStartMs = -1L,
            loopCellMs = 0L,
        )
        checkRendered("DropSwap", DjBridgeRenderer.renderSliceBridge(swapSpec, sliceA, origins.first, sliceB, origins.second))

        val carrySpec = loopSpec.copy(
            style = DjBridgeStyle.VocalCarryover,
            cueOutEndMs = 156_000L,
            transitionDurationMs = 8_000L,
            loopCellStartMs = -1L,
            loopCellMs = 0L,
            useStems = true,
            stemRole = StemTransitionRole.CarryVocalsAOverB,
        )
        checkRendered("VocalCarryover+Stems", DjBridgeRenderer.renderSliceBridge(carrySpec, sliceA, origins.first, sliceB, origins.second, stemsA = stemsA, stemsB = stemsB))
        checkRendered("VocalCarryover+Capa1", DjBridgeRenderer.renderSliceBridge(carrySpec, sliceA, origins.first, sliceB, origins.second, stemsA = null, stemsB = null))

        val mashupSpec = carrySpec.copy(
            style = DjBridgeStyle.ClubMashup,
            cueOutEndMs = 158_000L,
            transitionDurationMs = 10_000L,
            stemRole = StemTransitionRole.MashupVocalsAOnB,
        )
        checkRendered("ClubMashup+Stems", DjBridgeRenderer.renderSliceBridge(mashupSpec, sliceA, origins.first, sliceB, origins.second, stemsA = stemsA, stemsB = stemsB))
        checkRendered("ClubMashup+Capa1", DjBridgeRenderer.renderSliceBridge(mashupSpec, sliceA, origins.first, sliceB, origins.second, stemsA = null, stemsB = null))

        val washSpec = loopSpec.copy(
            style = DjBridgeStyle.WashOutFade,
            tempoMatchRatio = 1.0,
            outgoingTempoRatio = 1.0,
            loopCellStartMs = -1L,
            loopCellMs = 0L,
            transitionDurationMs = 6_500L,
            cueOutEndMs = 154_500L,
            reverbRoom = 0.64f,
        )
        checkRendered("WashOutFade", DjBridgeRenderer.renderSliceBridge(washSpec, sliceA, origins.first, sliceB, origins.second))

        val brakeSpec = washSpec.copy(
            style = DjBridgeStyle.BrakeCut,
            cueOutEndMs = 149_100L,
            transitionDurationMs = 1_100L,
            brakeDurationMs = 680L,
            silenceMs = 120L,
            pickupMs = 680L,
        )
        checkRendered("BrakeCut", DjBridgeRenderer.renderSliceBridge(brakeSpec, sliceA, origins.first, sliceB, origins.second))
    }
}
