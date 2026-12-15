package io.github.iaguito22.oto.dj

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/**
 * El eco del corte en drop repite la última palabra de A. Iago, 12/12 (EoO → NUEVAYoL, Club, nota 1): «tenían que
 * cortar más tarde, dejar sonar el eo y darle eco». El «eo» acababa ~0,5 s antes del corte y el eco se alimentaba del
 * último pulso antes de cortar: repetía el compás vacío de después de la palabra, no la palabra.
 *
 * A: una palabra (440 Hz) que acaba 800 ms antes del corte y debajo un grave (110 Hz) hasta el corte; B, en silencio.
 */
class DropCutWordEchoTest {
    private val sr = 48_000

    private fun trackA(): FloatArray {
        val frames = 30 * sr
        return FloatArray(frames * 2) { idx ->
            val f = idx / 2
            val ms = ORIGIN_A + f * 1000L / sr
            val bass = sin(2.0 * PI * 110.0 * f / sr) * 0.3
            val word = if (ms in (CUT - 4_000L) until WORD_END) sin(2.0 * PI * 440.0 * f / sr) * 0.3 else 0.0
            (bass + word).toFloat()
        }
    }

    private fun level(pcm: FloatArray, from: Int, len: Int, hz: Double): Double {
        val coeff = 2.0 * cos(2.0 * PI * hz / sr)
        var s1 = 0.0
        var s2 = 0.0
        for (k in 0 until len) {
            val f = from + k
            val x = 0.5 * (pcm[f * 2] + pcm[f * 2 + 1])
            val s0 = x + coeff * s1 - s2
            s2 = s1; s1 = s0
        }
        return 10.0 * log10((s1 * s1 + s2 * s2 - coeff * s1 * s2) / len + 1e-12)
    }

    private fun spec(lastWord: Long) = DjBridgeSpec(
        style = DjBridgeStyle.EnergyDropCut,
        preRollStartMs = CUT - PICKUP - 3_000L,
        cueOutStartMs = CUT - PICKUP,
        cueOutEndMs = CUT,
        entryInMs = 20_000L,
        dryBResumeMs = 24_000L,
        preRollMs = 3_000L,
        postRollMs = 2_000L,
        transitionDurationMs = PICKUP + GAP + 750L,
        bpmA = 120.0,
        bpmB = 120.0,
        pickupMs = PICKUP,
        silenceMs = GAP,
        echoDelayMs = 500.0,
        exitFadeMs = 300L,
        lastWordAMs = lastWord,
    )

    @Test
    fun theEchoAfterTheCutRepeatsTheLastWordOfA() {
        val r = DjBridgeRenderer.renderSliceBridge(spec(WORD_END), trackA(), ORIGIN_A, FloatArray(40 * sr * 2), 0L)
        // En el hueco antes de B: lo que suena es el eco (A ya cortó).
        val from = r.preRollFrames + (PICKUP * sr / 1000L).toInt()
        val len = (GAP * sr / 1000L).toInt() / 2
        val word = level(r.stereoPcm, from, len, 440.0)
        val bass = level(r.stereoPcm, from, len, 110.0)
        assertTrue("eco de la palabra ${"%.1f".format(word)} dB, del grave ${"%.1f".format(bass)} dB", word >= bass - 3.0)
    }

    @Test
    fun withoutTheWordTheEchoTakesTheLastBeat() {
        // Sin saber dónde acaba la palabra (sin letra), el eco sigue saliendo del último pulso de A: aquí, el grave.
        val r = DjBridgeRenderer.renderSliceBridge(spec(-1L), trackA(), ORIGIN_A, FloatArray(40 * sr * 2), 0L)
        val from = r.preRollFrames + (PICKUP * sr / 1000L).toInt()
        val len = (GAP * sr / 1000L).toInt() / 2
        val word = level(r.stereoPcm, from, len, 440.0)
        val bass = level(r.stereoPcm, from, len, 110.0)
        assertTrue("eco de la palabra ${"%.1f".format(word)} dB, del grave ${"%.1f".format(bass)} dB", word < bass - 10.0)
    }

    private companion object {
        const val ORIGIN_A = 100_000L
        const val CUT = ORIGIN_A + 12_000L
        const val WORD_END = CUT - 800L
        const val PICKUP = 1_500L
        const val GAP = 1_200L
    }
}
