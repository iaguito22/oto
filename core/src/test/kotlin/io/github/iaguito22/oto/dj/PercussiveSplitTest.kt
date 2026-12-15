package io.github.iaguito22.oto.dj

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Prototipo de la entrada por capas (11/12): separar golpes (batería) de lo sostenido (acordes, bajo). */
class PercussiveSplitTest {
    private val sr = 44_100

    @Test
    fun clicksGoToDrumsAndATonePassesThrough() {
        val n = sr * 4
        val clicks = FloatArray(n * 2)
        val tone = FloatArray(n * 2)
        val beat = (sr * 0.5).toInt()
        for (f in 0 until n) {
            val t = f.toDouble() / sr
            val k = f % beat
            val c = if (k < sr / 50) (exp(-k / (sr * 0.004)) * sin(2 * PI * 3_000.0 * t) * 0.5).toFloat() else 0f
            val s = (sin(2 * PI * 440.0 * t) * 0.3).toFloat()
            clicks[f * 2] = c; clicks[f * 2 + 1] = c
            tone[f * 2] = s; tone[f * 2 + 1] = s
        }
        val mix = FloatArray(n * 2) { clicks[it] + tone[it] }
        val (drums, rest) = DjDsp.percussiveSplitStereo(mix, sr)
        // Exacto: golpes + resto = original.
        for (i in mix.indices) assertTrue(abs(drums[i] + rest[i] - mix[i]) < 1e-4f)
        fun rms(x: FloatArray, from: Int, to: Int) = sqrt((from until to).sumOf { (x[it] * x[it]).toDouble() } / (to - from))
        fun corr(x: FloatArray, y: FloatArray): Double {
            var xy = 0.0; var xx = 0.0; var yy = 0.0
            for (i in sr * 2 until (n - sr / 2) * 2) { xy += x[i] * y[i]; xx += x[i] * x[i]; yy += y[i] * y[i] }
            return xy / sqrt(xx * yy)
        }
        assertTrue("los golpes se parecen a los clics: ${corr(drums, clicks)}", corr(drums, clicks) > 0.8)
        assertTrue("el resto se parece al tono: ${corr(rest, tone)}", corr(rest, tone) > 0.95)
        // Entre clics, casi nada de tono en los golpes.
        val quiet = rms(drums, (sr + beat / 2) * 2, (sr + beat / 2 + sr / 10) * 2)
        assertTrue("tono en los golpes: $quiet", quiet < 0.3 * 0.707 * 0.1)
    }
}
