package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Regresión y equivalencia numérica para [DjAlign.kickPhaseShiftMs] y [DjAlign.kickPhaseShiftMsStereo]:
 * verifica que el filtrado en flujo hacia `prefixSq` reutilizado, la lectura estéreo directa de la ventana
 * y la correlación de Pearson en una pasada producen resultados idénticos en casos nominales y bordes.
 */
class DjAlignOptimizationTest {
    private val sr = DjDsp.DJ_SAMPLE_RATE

    private fun stereoKicks(durationSec: Double, bpm: Double, firstMs: Double = 0.0, panDelta: Float = 0.1f): FloatArray {
        val frames = (durationSec * sr).toInt()
        val out = FloatArray(frames * 2)
        val period = 60.0 / bpm
        var beat = firstMs / 1000.0
        while (beat < durationSec) {
            val start = (beat * sr).toInt()
            val len = (0.09 * sr).toInt()
            for (i in 0 until len) {
                val f = start + i
                if (f >= frames) break
                val t = i.toDouble() / sr
                val v = (sin(2.0 * PI * 60.0 * t) * (1.0 - t / 0.09) * 0.6 +
                    sin(2.0 * PI * 1_500.0 * t) * exp(-t / 0.015) * 0.4).toFloat()
                out[f * 2] += v * (1f + panDelta)
                out[f * 2 + 1] += v * (1f - panDelta)
            }
            beat += period
        }
        return out
    }

    @Test
    fun stereoWindowOverloadMatchesFullMonoConversionBitForBit() {
        val stereoA = stereoKicks(18.0, 120.0, firstMs = 20.0, panDelta = 0.15f)
        val stereoB = stereoKicks(18.0, 124.0, firstMs = 157.0, panDelta = -0.12f)
        val monoA = DjDsp.stereoToMono(stereoA)
        val monoB = DjDsp.stereoToMono(stereoB)

        val monoRes = DjAlign.kickPhaseShiftMs(
            monoOut = monoA,
            monoIn = monoB,
            sampleRate = sr,
            outStartFrame = sr * 5,
            inStartFrame = sr * 4,
            ratio = 120.0 / 124.0,
            maxShiftMs = 260.0,
            minShiftMs = -180.0,
        )
        val stereoRes = DjAlign.kickPhaseShiftMsStereo(
            stereoOut = stereoA,
            stereoIn = stereoB,
            sampleRate = sr,
            outStartFrame = sr * 5,
            inStartFrame = sr * 4,
            ratio = 120.0 / 124.0,
            maxShiftMs = 260.0,
            minShiftMs = -180.0,
        )
        assertEquals(monoRes.first, stereoRes.first, 1e-12)
        assertEquals(monoRes.second, stereoRes.second, 1e-12)
        assertTrue("correlación esperada alta: ${stereoRes.second}", stereoRes.second > 0.5)
    }

    @Test
    fun stereoAndMonoMatchWithOutSpeedRampAndAsymmetricWindow() {
        val stereoA = stereoKicks(14.0, 118.0, firstMs = 0.0)
        val stereoB = stereoKicks(14.0, 125.0, firstMs = 95.0)
        val rampFrames = sr * 4
        val outSpeed = FloatArray(rampFrames) { i -> 1.0f + 0.03f * (i.toFloat() / rampFrames) }

        val monoRes = DjAlign.kickPhaseShiftMs(
            monoOut = DjDsp.stereoToMono(stereoA),
            monoIn = DjDsp.stereoToMono(stereoB),
            sampleRate = sr,
            outStartFrame = sr * 3,
            inStartFrame = sr * 2,
            ratio = 118.0 / 125.0,
            maxShiftMs = 300.0,
            minShiftMs = -200.0,
            outSpeed = outSpeed,
        )
        val stereoRes = DjAlign.kickPhaseShiftMsStereo(
            stereoOut = stereoA,
            stereoIn = stereoB,
            sampleRate = sr,
            outStartFrame = sr * 3,
            inStartFrame = sr * 2,
            ratio = 118.0 / 125.0,
            maxShiftMs = 300.0,
            minShiftMs = -200.0,
            outSpeed = outSpeed,
        )
        assertEquals(monoRes.first, stereoRes.first, 1e-12)
        assertEquals(monoRes.second, stereoRes.second, 1e-12)
    }

    @Test
    fun handlesSilenceAndShortBuffersGracefully() {
        val silence = FloatArray(sr * 10 * 2)
        val (shiftSilent, corrSilent) = DjAlign.kickPhaseShiftMsStereo(
            stereoOut = silence,
            stereoIn = silence,
            sampleRate = sr,
            outStartFrame = sr * 2,
            inStartFrame = sr * 2,
            ratio = 1.0,
            maxShiftMs = 200.0,
        )
        assertEquals(0.0, shiftSilent, 1e-9)
        assertEquals(0.0, corrSilent, 1e-9)

        val tooShort = FloatArray((sr / 2) * 2)
        val (shiftShort, corrShort) = DjAlign.kickPhaseShiftMsStereo(
            stereoOut = tooShort,
            stereoIn = tooShort,
            sampleRate = sr,
            outStartFrame = 0,
            inStartFrame = 0,
            ratio = 1.0,
            maxShiftMs = 100.0,
        )
        assertEquals(0.0, shiftShort, 1e-9)
        assertEquals(0.0, corrShort, 1e-9)
    }
}
