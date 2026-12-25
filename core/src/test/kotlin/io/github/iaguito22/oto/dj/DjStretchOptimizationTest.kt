package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Regresión y equivalencia numérica para [DjStretch]:
 * comprueba que reutilizar `cur` como `prev` por linealidad de la FFT en estirados multi-stem
 * y fusionar las 4 bandas de `onsets()` en una pasada conservan la linealidad, la identidad a 1×
 * y la precisión de fase en tramos con golpes, aceleración, desaceleración y cruce por 1×.
 */
class DjStretchOptimizationTest {

    /** Genera dos stems estéreo con bombo percusivo, tono melódico, brillo agudo y suelo de banda ancha realista. */
    private fun synthStems(sr: Int, sec: Double): Pair<FloatArray, FloatArray> {
        val frames = (sr * sec).toInt()
        val inst = FloatArray(frames * 2)
        val vox = FloatArray(frames * 2)
        val beatFrames = (sr * 0.5).toInt()
        val rnd = Random(42)
        for (i in 0 until frames) {
            val t = i.toDouble() / sr
            val beatPos = i % beatFrames
            val kick = if (beatPos < sr / 10) {
                val u = beatPos.toDouble() / sr
                0.55 * exp(-u * 28.0) * sin(2.0 * PI * (55.0 + 95.0 * exp(-u * 40.0)) * u)
            } else 0.0
            val hat = if (beatPos >= beatFrames / 2 && beatPos < beatFrames / 2 + sr / 40) {
                val u = (beatPos - beatFrames / 2).toDouble() / sr
                0.18 * exp(-u * 90.0) * sin(2.0 * PI * 7_500.0 * u)
            } else 0.0
            val bass = 0.22 * sin(2.0 * PI * 110.0 * t)
            val pad = 0.16 * sin(2.0 * PI * 330.0 * t + 0.3)
            val floorL = (rnd.nextDouble() - 0.5) * 0.01
            val floorR = (rnd.nextDouble() - 0.5) * 0.01
            inst[i * 2] = (kick + bass + pad + hat + floorL).toFloat()
            inst[i * 2 + 1] = (kick + bass * 0.95 + pad * 0.85 - hat * 0.8 + floorR).toFloat()

            val vocalL = 0.25 * sin(2.0 * PI * 523.25 * t) + 0.12 * sin(2.0 * PI * 1_567.98 * t)
            val vocalR = 0.22 * sin(2.0 * PI * 523.25 * t + 0.2) + 0.14 * sin(2.0 * PI * 1_567.98 * t + 0.1)
            vox[i * 2] = vocalL.toFloat()
            vox[i * 2 + 1] = vocalR.toFloat()
        }
        return inst to vox
    }

    private fun sumStereo(a: FloatArray, b: FloatArray): FloatArray =
        FloatArray(a.size) { i -> a[i] + b[i] }

    @Test
    fun multiStemStretchMatchesCombinedSingleStretchAcrossRampAndHits() {
        val sr = 48_000
        val (inst, vox) = synthStems(sr, sec = 2.4)
        val combined = sumStereo(inst, vox)
        val frames = inst.size / 2
        // Rampa que cubre !follow (1.08×), paso por 1.0× (follow + unwind + !turned) y vuelta a !follow (0.94×).
        val speed = FloatArray(frames) { i ->
            val u = i.toDouble() / frames
            when {
                u < 0.35 -> 1.08f
                u < 0.50 -> (1.08 - (u - 0.35) / 0.15 * 0.08).toFloat()
                u < 0.70 -> 1.0f
                else -> 0.94f
            }
        }
        val outFrames = DjStretch.outFrames(frames, speed, minimum = 1)
        val multi = DjStretch.stretch(listOf(inst, vox), sr, speed, outFrames)
        val single = DjStretch.stretch(listOf(combined), sr, speed, outFrames)[0]

        assertEquals(2, multi.size)
        assertEquals(outFrames * 2, multi[0].size)
        assertEquals(outFrames * 2, multi[1].size)
        assertEquals(outFrames * 2, single.size)

        var maxDiff = 0.0
        for (i in single.indices) {
            val d = abs((multi[0][i] + multi[1][i]) - single[i]).toDouble()
            if (d > maxDiff) maxDiff = d
        }
        assertTrue(
            "La suma de los 2 stems estirados debe igualar el estirado de la suma (maxDiff=$maxDiff)",
            maxDiff < 1e-5,
        )
    }

    @Test
    fun multiStemStretchLinearityAtLowSampleRate() {
        val sr = 24_000 // Ventana de 1024 muestras
        val (inst, vox) = synthStems(sr, sec = 1.6)
        val combined = sumStereo(inst, vox)
        val frames = inst.size / 2
        val speed = FloatArray(frames) { 1.06f }
        val outFrames = DjStretch.outFrames(frames, speed, minimum = 1)

        val multi = DjStretch.stretch(listOf(inst, vox), sr, speed, outFrames)
        val single = DjStretch.stretch(listOf(combined), sr, speed, outFrames)[0]

        var maxDiff = 0.0
        for (i in single.indices) {
            val d = abs((multi[0][i] + multi[1][i]) - single[i]).toDouble()
            if (d > maxDiff) maxDiff = d
        }
        assertTrue("Linealidad a 24 kHz rota (maxDiff=$maxDiff)", maxDiff < 1e-5)
    }

    @Test
    fun unitySpeedIsExactIdentityForSingleAndMultiStem() {
        val sr = 48_000
        val (inst, vox) = synthStems(sr, sec = 1.0)
        val frames = inst.size / 2
        val speed = FloatArray(frames) { 1.0f }

        val outMulti = DjStretch.stretch(listOf(inst, vox), sr, speed, frames)
        val outSingle = DjStretch.stretch(listOf(inst), sr, speed, frames)[0]

        var maxErrInst = 0.0
        var maxErrVox = 0.0
        var maxErrSingle = 0.0
        for (i in inst.indices) {
            maxErrInst = maxOf(maxErrInst, abs(outMulti[0][i] - inst[i]).toDouble())
            maxErrVox = maxOf(maxErrVox, abs(outMulti[1][i] - vox[i]).toDouble())
            maxErrSingle = maxOf(maxErrSingle, abs(outSingle[i] - inst[i]).toDouble())
        }
        assertTrue("Identidad a 1× para stem 0 (maxErr=$maxErrInst)", maxErrInst < 1e-5)
        assertTrue("Identidad a 1× para stem 1 (maxErr=$maxErrVox)", maxErrVox < 1e-5)
        assertTrue("Identidad a 1× para 1 stem (maxErr=$maxErrSingle)", maxErrSingle < 1e-5)
    }
}
