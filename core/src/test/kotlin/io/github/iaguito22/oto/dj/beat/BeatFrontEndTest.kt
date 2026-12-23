package io.github.iaguito22.oto.dj.beat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * La entrada del modelo de pulsos tiene que ser la misma que la del original: comparada con números sacados en Python
 * (`scratchpad/lab-ritmo/referencia_kotlin.py`: torchaudio para el espectro, la referencia numpy para el remuestreo)
 * sobre una señal sintética, sin audio con derechos.
 */
class BeatFrontEndTest {
    /** La misma señal que `senal_sintetica` de la referencia: dos tonos, un barrido y golpes graves cada 0,25 s. */
    private fun synthetic(sr: Int, n: Int): FloatArray = FloatArray(n) { i ->
        val t = i.toDouble() / sr
        var x = 0.25 * sin(2 * PI * 220.0 * t) + 0.12 * sin(2 * PI * 3150.5 * t)
        x += 0.1 * sin(2 * PI * (100.0 * t + 2000.0 * t * t))
        val fase = t % 0.25
        x += 0.5 * exp(-fase * 30.0) * sin(2 * PI * 60.0 * fase)
        x.toFloat()
    }

    private fun resource(name: String): List<String> =
        requireNotNull(javaClass.getResourceAsStream("/beat/$name")) { "falta $name" }.bufferedReader().readLines()

    private fun resample(x: FloatArray, inRate: Int, outRate: Int): FloatArray {
        val out = ArrayList<Float>()
        val r = BeatResampler(inRate, outRate) { out.add(it) }
        r.pushBlock(x, x.size)
        r.finish()
        return out.toFloatArray()
    }

    private fun assertResample(fixture: String, inRate: Int, n: Int) {
        val lines = resource(fixture)
        val expected = lines[1].trim().split(' ').map { it.toFloat() }
        val got = resample(synthetic(inRate, n), inRate, 22_050)
        assertEquals(lines[0].trim().toInt(), got.size)
        var maxErr = 0.0
        for (i in got.indices) maxErr = maxOf(maxErr, abs(got[i] - expected[i]).toDouble())
        assertTrue("diferencia máx. $maxErr", maxErr < 2e-5)
    }

    @Test fun `remuestreo de 48 kHz igual que la referencia`() = assertResample("remuestreo_48k.txt", 48_000, 4_800)

    @Test fun `remuestreo de 44,1 kHz igual que la referencia`() = assertResample("remuestreo_44k.txt", 44_100, 4_410)

    @Test fun `a 22050 Hz no se toca`() {
        val x = synthetic(22_050, 1_000)
        val got = resample(x, 22_050, 22_050)
        assertEquals(x.toList(), got.toList())
    }

    @Test fun `espectro log-mel igual que el de torchaudio`() {
        val lines = resource("logmel_sintetica.txt")
        val (frames, bins) = lines[0].trim().split(' ').map { it.toInt() }
        val spec = BeatLogMel()
        for (v in synthetic(22_050, 17_640)) spec.push(v)
        spec.finish()
        assertEquals(frames, spec.frameCount)
        val got = FloatArray(frames * bins)
        spec.copyFrames(0, frames, got)
        var maxErr = 0.0
        var worst = -1
        for (f in 0 until frames) {
            val row = lines[1 + f].trim().split(' ')
            for (b in 0 until bins) {
                val err = abs(got[f * bins + b] - row[b].toFloat()).toDouble()
                if (err > maxErr) { maxErr = err; worst = f * bins + b }
            }
        }
        assertTrue("diferencia máx. $maxErr en trama ${worst / bins}, banda ${worst % bins}", maxErr < 1e-3)
    }

    @Test fun `las tramas fuera del espectro salen a cero`() {
        val spec = BeatLogMel()
        for (v in synthetic(22_050, 5_000)) spec.push(v)
        spec.finish()
        val dest = FloatArray(4 * BeatLogMel.N_MELS) { 9f }
        spec.copyFrames(-2, 4, dest)
        assertTrue(dest.copyOfRange(0, 2 * BeatLogMel.N_MELS).all { it == 0f })
        assertTrue(dest.copyOfRange(2 * BeatLogMel.N_MELS, 4 * BeatLogMel.N_MELS).any { it != 0f })
    }
}
