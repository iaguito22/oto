package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Corte en drop suave (Iago, 11/12: «feo y brusco»). Medido en los WAV de la escucha a ciegas: el corte de siempre dejaba
 * ~1 s de aire muerto (hasta −90 dB) y B entraba de golpe (+50 dB en 25 ms); el enlace que le gustó y su corte a mano
 * (AL CALLAO' → CONTRABANDO) no bajan de ~−25 dB y B sube sin escalones. Señales sintéticas: miden envolvente, continuidad y
 * dónde cae el «1» de B; no dicen nada de cómo suena con música real (sin oír).
 */
class DropCutSoftTest {
    private val sr = 48_000

    /** Colchón de 220 Hz con bombos a [bpm] desde [firstMs]. */
    private fun track(seconds: Double, bpm: Double, firstMs: Double, pad: Double, kick: Double): FloatArray {
        val frames = (seconds * sr).toInt()
        val out = FloatArray(frames * 2)
        for (f in 0 until frames) {
            // Colchón con varios parciales: el eco del corte filtra por debajo de 300 Hz, como con música de verdad.
            val v = (pad * (sin(2.0 * PI * 220.0 * f / sr) * 0.4 + sin(2.0 * PI * 660.0 * f / sr) * 0.3 + sin(2.0 * PI * 1_760.0 * f / sr) * 0.3)).toFloat()
            out[f * 2] = v; out[f * 2 + 1] = v
        }
        var beat = firstMs / 1000.0
        while (beat < seconds) {
            val start = (beat * sr).toInt()
            for (i in 0 until (0.09 * sr).toInt()) {
                val f = start + i
                if (f >= frames) break
                val t = i.toDouble() / sr
                val v = ((sin(2.0 * PI * 60.0 * t) * (1.0 - t / 0.09) * 0.6 + sin(2.0 * PI * 1_500.0 * t) * exp(-t / 0.015) * 0.4) * kick).toFloat()
                out[f * 2] += v; out[f * 2 + 1] += v
            }
            beat += 60.0 / bpm
        }
        return out
    }

    private val cutMs = 40_000L
    private val entryMs = 20_000L
    private val pickupMs = 500L

    private fun spec(gapMs: Long) = DjBridgeSpec(
        style = DjBridgeStyle.EnergyDropCut, preRollStartMs = cutMs - pickupMs - 6_000L, cueOutStartMs = cutMs - pickupMs,
        cueOutEndMs = cutMs, entryInMs = entryMs, dryBResumeMs = entryMs + 6_000L, preRollMs = 6_000L, postRollMs = 6_000L,
        transitionDurationMs = pickupMs + gapMs + 750L, bpmA = 120.0, bpmB = 126.0, bassSwapFrac = 0.5f, echoDelayMs = 500.0,
        reverbRoom = 0.48f, pickupMs = pickupMs, silenceMs = gapMs, reason = "corte",
    )

    private class Out(val pcm: FloatArray, val preRoll: Int, val pickup: Int, val gap: Int, val total: Int, val transition: Int)

    private fun render(gapMs: Long, entry: Long = entryMs): Out {
        // A y B son pistas enteras con origen 0 ms: A hasta pasado el corte, B con su primer bombo exactamente en la entrada.
        val a = track(45.0, 120.0, 0.0, 0.5, 0.5)
        val b = track(45.0, 126.0, entry.toDouble(), 0.2, 0.9).also { buf ->
            // Antes de la entrada B solo tiene su colchón flojo: un bombo antes de tiempo falsearía la medida del «1».
            val to = (entry / 1000.0 * sr).toInt()
            var beat = entry / 1000.0 - 60.0 / 126.0
            while (beat * sr > 0) {
                val s = (beat * sr).toInt()
                for (i in 0 until (0.09 * sr).toInt()) if (s + i in 0 until to) { buf[(s + i) * 2] = 0f; buf[(s + i) * 2 + 1] = 0f }
                beat -= 60.0 / 126.0
            }
            for (f in 0 until to) {
                val v = (0.2 * (sin(2.0 * PI * 220.0 * f / sr) * 0.4 + sin(2.0 * PI * 660.0 * f / sr) * 0.3 + sin(2.0 * PI * 1_760.0 * f / sr) * 0.3)).toFloat()
                buf[f * 2] = v; buf[f * 2 + 1] = v
            }
        }
        val s = spec(gapMs).copy(entryInMs = entry, dryBResumeMs = entry + 6_000L)
        val r = DjBridgeRenderer.renderSliceBridge(s, a, 0L, b, 0L)
        val pickup = (pickupMs / 1000.0 * sr).toInt()
        val gap = (gapMs / 1000.0 * sr).toInt()
        return Out(r.stereoPcm, r.preRollFrames, pickup, gap, r.totalFrames, (pickupMs + gapMs + 750L).let { (it / 1000.0 * sr).toInt() })
    }

    /** RMS en dB de bloques de [winMs] sobre el mono entre [from, to). */
    private fun envDb(pcm: FloatArray, from: Int, to: Int, winMs: Int = 50): List<Double> {
        val win = sr * winMs / 1000
        return (from until to - win + 1 step win).map { s ->
            var acc = 0.0
            for (f in s until s + win) { val m = 0.5 * (pcm[f * 2] + pcm[f * 2 + 1]); acc += m * m }
            20 * log10(sqrt(acc / win) + 1e-9)
        }
    }

    @Test
    fun noDeadAirBetweenCutAndEntryAndNoJumpsInLevel() {
        for (gap in listOf(1_000L, 1_500L, 1_900L)) {
            val o = render(gap)
            val pre = envDb(o.pcm, o.preRoll - sr, o.preRoll).average()
            val cut = o.preRoll + o.pickup
            val entry = cut + o.gap
            val floor = envDb(o.pcm, cut, entry + sr / 4).min()
            assertTrue("gap $gap: aire muerto, mínimo ${"%.1f".format(floor)} dB frente a A ${"%.1f".format(pre)} dB", floor >= pre - 30.0)
            val env = envDb(o.pcm, o.preRoll, o.preRoll + o.transition + sr / 2)
            val steps = env.zipWithNext { x, y -> abs(y - x) }
            assertTrue("gap $gap: escalón de ${"%.1f".format(steps.max())} dB entre bloques de 50 ms: ${env.joinToString(" ") { "%.0f".format(it) }}", steps.max() <= 20.0)
        }
    }

    @Test
    fun noClicksAtTheSeams() {
        for (gap in listOf(1_000L, 1_900L)) {
            val o = render(gap)
            // Los dos colchones son de 220 Hz: su salto natural entre muestras es < 0,01; los bombos llegan a ~0,05. Un chasquido
            // de empalme pasa de 0,12.
            val from = o.preRoll - 2_000
            val to = o.preRoll + o.transition + 2_000
            var worst = 0f; var at = 0
            for (f in from + 1 until to) {
                val d = max(abs(o.pcm[f * 2] - o.pcm[(f - 1) * 2]), abs(o.pcm[f * 2 + 1] - o.pcm[(f - 1) * 2 + 1]))
                if (d > worst) { worst = d; at = f }
            }
            assertTrue("gap $gap: salto de $worst en la muestra $at (relativa ${at - o.preRoll})", worst < 0.12f)
            val peak = o.pcm.indices.maxOf { abs(o.pcm[it]) }
            assertTrue("pico $peak", peak <= 0.995f)
        }
    }

    @Test
    fun bEntersOnItsFirstBeatAndTheTransitionKeepsItsPlannedLength() {
        for (gap in listOf(1_000L, 1_500L, 1_900L)) {
            val o = render(gap)
            assertTrue("duración total ${o.total}", abs(o.total - (o.preRoll + o.transition + 6 * sr)) <= 1)
            val dropFrame = o.preRoll + o.pickup + o.gap
            // Antes del «1» solo suena el colchón de B (riser) y sus colas: ningún bombo. En el «1», sí.
            var first = -1
            for (f in dropFrame - sr / 10 until dropFrame + sr / 5) {
                if (abs(o.pcm[f * 2]) > 0.15f && f >= dropFrame - 4) { first = f; break }
            }
            assertTrue("gap $gap: el bombo de B no aparece cerca de su «1» ($first frente a $dropFrame)", first != -1 && abs(first - dropFrame) <= sr * 3 / 1000)
        }
    }

    @Test
    fun anEntryAtTheVeryStartOfBStillHasNoDeadAirNorLateOnset() {
        val o = render(600L, entry = 80L)
        val pre = envDb(o.pcm, o.preRoll - sr, o.preRoll).average()
        val cut = o.preRoll + o.pickup
        val entry = cut + o.gap
        val envGap = envDb(o.pcm, cut, entry)
        val floor = envGap.min()
        assertTrue("mínimo ${"%.1f".format(floor)} dB frente a A ${"%.1f".format(pre)} dB: ${envGap.joinToString(" ") { "%.0f".format(it) }}", floor >= pre - 30.0)
        // Sin riser, B entra con ataque corto: el bombo ya suena a los 40 ms de su «1», no a los 200 ms de antes.
        val early = envDb(o.pcm, entry, entry + sr * 40 / 1000, winMs = 10).max()
        val late = envDb(o.pcm, entry + sr / 2, entry + sr / 2 + sr / 10).average()
        assertTrue("el «1» llega muy bajo: $early dB frente a $late dB", early >= late - 12.0)
    }
}
