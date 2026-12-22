package io.github.iaguito22.oto.dj

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/** Efectos de las mezclas: barrido de filtro, eco, reverb, freno de vinilo, hueco para la voz y compresor. */
object DjEffects {
    /**
     * Cytomic Zero-Delay-Feedback State Variable Filter por muestra para barridos sin saltos de ganancia ni cremalleras.
     */
    fun svfSweepStereo(
        stereo: FloatArray,
        sampleRate: Int,
        cutoffHz: FloatArray,
        highpass: Boolean,
        resonance: Float = 0.78f,
        steep24Db: Boolean = true,
        inPlace: Boolean = false,
    ): FloatArray {
        val frames = min(stereo.size / 2, cutoffHz.size)
        if (frames <= 0) return if (inPlace) stereo else stereo.copyOf()
        val out = if (inPlace && stereo.size == frames * 2) stereo else FloatArray(frames * 2)
        val k = 1f / resonance.coerceIn(0.45f, 3.5f)
        val invSr = 1.0f / sampleRate

        var s1ic1L = 0f; var s1ic2L = 0f; var s2ic1L = 0f; var s2ic2L = 0f
        var s1ic1R = 0f; var s1ic2R = 0f; var s2ic1R = 0f; var s2ic2R = 0f
        val maxFc = sampleRate * 0.44f
        var prevFc = -1f
        var a1 = 0f; var a2 = 0f; var a3 = 0f

        for (i in 0 until frames) {
            val fc = cutoffHz[i].coerceIn(18f, maxFc)
            if (fc != prevFc) {
                prevFc = fc
                val g = tan(PI * fc * invSr).toFloat()
                a1 = 1f / (1f + g * (g + k))
                a2 = g * a1
                a3 = g * a2
            }

            // Canal L
            val v0L = stereo[i * 2]
            val v3L = v0L - s1ic2L
            val v1L = a1 * s1ic1L + a2 * v3L
            val v2L = s1ic2L + a2 * s1ic1L + a3 * v3L
            s1ic1L = 2f * v1L - s1ic1L
            s1ic2L = 2f * v2L - s1ic2L
            var yL = if (highpass) v0L - k * v1L - v2L else v2L

            // Canal R
            val v0R = stereo[i * 2 + 1]
            val v3R = v0R - s1ic2R
            val v1R = a1 * s1ic1R + a2 * v3R
            val v2R = s1ic2R + a2 * s1ic1R + a3 * v3R
            s1ic1R = 2f * v1R - s1ic1R
            s1ic2R = 2f * v2R - s1ic2R
            var yR = if (highpass) v0R - k * v1R - v2R else v2R

            if (steep24Db) {
                val p3L = yL - s2ic2L
                val p1L = a1 * s2ic1L + a2 * p3L
                val p2L = s2ic2L + a2 * s2ic1L + a3 * p3L
                s2ic1L = 2f * p1L - s2ic1L
                s2ic2L = 2f * p2L - s2ic2L
                yL = if (highpass) yL - k * p1L - p2L else p2L

                val p3R = yR - s2ic2R
                val p1R = a1 * s2ic1R + a2 * p3R
                val p2R = s2ic2R + a2 * s2ic1R + a3 * p3R
                s2ic1R = 2f * p1R - s2ic1R
                s2ic2R = 2f * p2R - s2ic2R
                yR = if (highpass) yR - k * p1R - p2R else p2R
            }
            out[i * 2] = yL
            out[i * 2 + 1] = yR
        }
        return out
    }

    /**
     * Delay ping-pong estéreo sincronizado al tempo de la pista saliente con realimentación amortiguada (LP+HP en el lazo).
     */
    fun pingPongDelayStereo(
        stereo: FloatArray,
        sampleRate: Int,
        delayMs: Double,
        feedbackEnv: FloatArray,
        sendEnv: FloatArray,
        wetEnv: FloatArray,
    ): FloatArray {
        val frames = minOf(stereo.size / 2, feedbackEnv.size, sendEnv.size, wetEnv.size)
        if (frames <= 0) return FloatArray(0)
        val d = (delayMs * sampleRate / 1000.0).roundToInt().coerceIn(240, max(240, min(sampleRate * 2, frames)))
        val bufL = FloatArray(d)
        val bufR = FloatArray(d)
        val out = FloatArray(frames * 2)

        val alphaLp = (1.0 - exp(-2.0 * PI * 3600.0 / sampleRate)).toFloat()
        val alphaHp = (1.0 - exp(-2.0 * PI * 300.0 / sampleRate)).toFloat()
        var lpL = 0f; var lpR = 0f
        var hpL = 0f; var hpR = 0f
        var pos = 0

        for (i in 0 until frames) {
            val tapL = bufL[pos]
            val tapR = bufR[pos]

            lpL += alphaLp * (tapL - lpL)
            lpR += alphaLp * (tapR - lpR)
            hpL += alphaHp * (lpL - hpL)
            hpR += alphaHp * (lpR - hpR)
            val cleanL = lpL - hpL
            val cleanR = lpR - hpR

            val xL = stereo[i * 2]
            val xR = stereo[i * 2 + 1]
            val send = sendEnv[i]
            val fb = feedbackEnv[i].coerceIn(0f, 0.92f)
            val monoIn = 0.5f * (xL + xR) * send

            // Cruce ping-pong L<->R manteniendo anchura en cola de eco.
            bufL[pos] = monoIn * 0.92f + (0.70f * cleanR + 0.30f * cleanL) * fb
            bufR[pos] = monoIn * 0.65f + (0.70f * cleanL + 0.30f * cleanR) * fb

            val wet = wetEnv[i]
            out[i * 2] = cleanL * wet
            out[i * 2 + 1] = cleanR * wet

            pos++
            if (pos == d) pos = 0
        }
        return out
    }

    /**
     * Reverberación estéreo tipo Freeverb/Schroeder (4 peines amortiguados paralelos + 2 pasa-todos por canal).
     * Ideal para crear colas atmosféricas en `filter_echo` y suavizar cortes rápidos.
     */
    fun stereoReverb(
        stereo: FloatArray,
        sampleRate: Int,
        sendEnv: FloatArray,
        wetEnv: FloatArray,
        roomSize: Float = 0.72f,
        damping: Float = 0.35f,
    ): FloatArray {
        val frames = minOf(stereo.size / 2, sendEnv.size, wetEnv.size)
        if (frames <= 0) return FloatArray(0)
        val scale = sampleRate / 44_100.0
        val combBase = intArrayOf(1116, 1188, 1277, 1356)
        val apBase = intArrayOf(556, 441)
        val stereoSpread = 23

        val fb = (0.70f + 0.24f * roomSize.coerceIn(0f, 1f)).coerceAtMost(0.95f)
        val damp1 = damping.coerceIn(0.05f, 0.85f)
        val damp2 = 1f - damp1

        class Comb(len: Int) {
            private val buf = FloatArray(max(64, len))
            private var idx = 0
            private var filterStore = 0f

            fun process(input: Float): Float {
                val y = buf[idx]
                filterStore = y * damp2 + filterStore * damp1
                buf[idx] = input + filterStore * fb
                idx++
                if (idx == buf.size) idx = 0
                return y
            }
        }

        class Allpass(len: Int) {
            private val buf = FloatArray(max(32, len))
            private var idx = 0

            fun process(input: Float): Float {
                val bufOut = buf[idx]
                val y = -input + bufOut
                buf[idx] = input + bufOut * 0.5f
                idx++
                if (idx == buf.size) idx = 0
                return y
            }
        }

        val combsL = combBase.map { Comb((it * scale).roundToInt()) }
        val combsR = combBase.map { Comb(((it + stereoSpread) * scale).roundToInt()) }
        val apsL = apBase.map { Allpass((it * scale).roundToInt()) }
        val apsR = apBase.map { Allpass(((it + stereoSpread) * scale).roundToInt()) }

        val out = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val send = sendEnv[i]
            val wet = wetEnv[i] * 0.055f // ganancia calibrada de suma de 4 peines
            val inMono = 0.5f * (stereo[i * 2] + stereo[i * 2 + 1]) * send

            var sumL = 0f
            var sumR = 0f
            for (c in 0 until combsL.size) {
                sumL += combsL[c].process(inMono)
                sumR += combsR[c].process(inMono)
            }
            var apL = sumL
            var apR = sumR
            for (a in 0 until apsL.size) {
                apL = apsL[a].process(apL)
                apR = apsR[a].process(apR)
            }
            out[i * 2] = apL * wet
            out[i * 2 + 1] = apR * wet
        }
        return out
    }

    /**
     * Abre un hueco limpio en el canal central (Mid, 1450 Hz) según [depthDb] (0..-7.5 dB por frame) para apartar
     * la voz principal de una pista sin tocar su amplitud estéreo (Side) ni apagar sus graves.
     */
    fun vocalCarveStereo(
        stereo: FloatArray,
        sampleRate: Int,
        depthDb: FloatArray,
        inPlace: Boolean = false,
    ): FloatArray {
        val frames = min(stereo.size / 2, depthDb.size)
        if (frames == 0) return if (inPlace) stereo else stereo.copyOf()
        val cutFilter = Biquad.peaking(1_450.0, sampleRate, gainDb = -7.5, q = 0.85)
        val out = if (inPlace) stereo else stereo.copyOf()
        for (f in 0 until frames) {
            val l = stereo[f * 2].toDouble()
            val r = stereo[f * 2 + 1].toDouble()
            val mid = 0.5 * (l + r)
            val side = 0.5 * (l - r)
            val carved = cutFilter.processSample(mid)
            val mix = ((-depthDb[f]).coerceIn(0f, 7.5f) / 7.5f).toDouble()
            val mOut = mid + (carved - mid) * mix
            out[f * 2] = (mOut + side).toFloat()
            out[f * 2 + 1] = (mOut - side).toFloat()
        }
        return out
    }

    /**
     * Frenazo de vinilo: desacelera el bloque de lectura desde 1.0× hasta casi 0 con interpolación cúbica
     * de 4 puntos y fundido limpio en los últimos 35 ms.
     */
    fun vinylBrakeStereo(
        stereo: FloatArray,
        sampleRate: Int,
        brakeFrames: Int,
        curvePower: Double = 2.2,
    ): FloatArray {
        val srcFrames = stereo.size / 2
        val outFrames = brakeFrames.coerceIn(max(1, sampleRate / 10), max(srcFrames, sampleRate / 10))
        if (srcFrames < 4) return FloatArray(outFrames * 2)
        val out = FloatArray(outFrames * 2)
        val fadeTailFrames = min(outFrames / 3, (0.035 * sampleRate).roundToInt().coerceAtLeast(16))
        val last = srcFrames - 1
        fun hermite(y0: Float, y1: Float, y2: Float, y3: Float, t: Float): Float {
            val c0 = y1
            val c1 = 0.5f * (y2 - y0)
            val c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3
            val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2)
            return ((c3 * t + c2) * t + c1) * t + c0
        }
        var readPos = 0.0
        for (f in 0 until outFrames) {
            val p = f.toDouble() / max(1, outFrames - 1)
            val speed = (1.0 - p).let { Math.pow(it.coerceAtLeast(0.0), curvePower) }.coerceAtLeast(0.015)
            val i1 = readPos.toInt().coerceIn(0, last)
            val i0 = max(0, i1 - 1)
            val i2 = min(last, i1 + 1)
            val i3 = min(last, i1 + 2)
            val frac = (readPos - i1).coerceIn(0.0, 1.0).toFloat()
            var l = hermite(stereo[i0 * 2], stereo[i1 * 2], stereo[i2 * 2], stereo[i3 * 2], frac)
            var r = hermite(stereo[i0 * 2 + 1], stereo[i1 * 2 + 1], stereo[i2 * 2 + 1], stereo[i3 * 2 + 1], frac)
            val rem = outFrames - 1 - f
            if (rem < fadeTailFrames) {
                val tailGain = sin((rem.toDouble() / fadeTailFrames) * (PI * 0.5)).toFloat()
                l *= tailGain
                r *= tailGain
            }
            out[f * 2] = l
            out[f * 2 + 1] = r
            readPos += speed
            if (readPos >= srcFrames - 2) readPos = (srcFrames - 2).toDouble()
        }
        return out
    }

    /**
     * Compresor de bus transparente estéreo-linkado para domar picos de suma cuando dos pistas suenan superpuestas.
     * Vuelve suavemente a ganancia unitaria en ambos extremos (`edgeFadeMs`) para no producir nunca un escalón de
     * volumen al terminar el solape ni bombeo audible.
     */
    fun glueCompressStereo(
        stereo: FloatArray,
        sampleRate: Int,
        thresholdDb: Double = -2.5,
        ratio: Double = 1.6,
        attackMs: Double = 15.0,
        releaseMs: Double = 160.0,
        edgeFadeMs: Double = 320.0,
        inPlace: Boolean = false,
    ): FloatArray {
        val frames = stereo.size / 2
        if (frames == 0) return if (inPlace) stereo else stereo.copyOf()
        val threshold = DjDsp.dbToLinF(thresholdDb).toDouble()
        val attCoeff = exp(-1.0 / (attackMs * 0.001 * sampleRate))
        val relCoeff = exp(-1.0 / (releaseMs * 0.001 * sampleRate))
        val edgeFrames = ((edgeFadeMs * 0.001 * sampleRate).roundToInt()).coerceIn(0, frames / 3)
        val out = if (inPlace && stereo.size == frames * 2) stereo else FloatArray(frames * 2)
        var env = 0.0
        for (f in 0 until frames) {
            val l = stereo[f * 2].toDouble()
            val r = stereo[f * 2 + 1].toDouble()
            val peak = max(abs(l), abs(r))
            val coeff = if (peak > env) attCoeff else relCoeff
            env = coeff * env + (1.0 - coeff) * peak
            val rawGain = if (env > threshold && env > 1e-6) {
                val target = threshold + (env - threshold) / ratio
                (target / env).coerceIn(0.55, 1.0)
            } else 1.0
            val edgeMix = if (edgeFrames <= 0) 1.0 else {
                val inMix = if (f < edgeFrames) f.toDouble() / edgeFrames else 1.0
                val rem = frames - 1 - f
                val outMix = if (rem < edgeFrames) rem.toDouble() / edgeFrames else 1.0
                min(inMix, outMix)
            }
            val gain = 1.0 - (1.0 - rawGain) * edgeMix
            out[f * 2] = (l * gain).toFloat()
            out[f * 2 + 1] = (r * gain).toFloat()
        }
        return out
    }

    /**
     * Eco atmosférico con pasa-altos progresivo + retardo ping-pong y cola de reverberación durante [extraFrames]
     * más allá de la señal seca (pensado para `WashOutFade` y colas limpias sin corte abrupto).
     */
    fun echoTailStereo(
        stereo: FloatArray,
        sampleRate: Int,
        delayMs: Double,
        extraFrames: Int,
        feedback: Float = 0.50f,
        wetStart: Float = 0.25f,
        wetEnd: Float = 0.78f,
        hpfEndHz: Float = 2_400f,
    ): FloatArray {
        val dryFrames = stereo.size / 2
        if (dryFrames == 0) return FloatArray(max(0, extraFrames) * 2)
        val totalFrames = dryFrames + max(0, extraFrames)
        val padded = FloatArray(totalFrames * 2)
        System.arraycopy(stereo, 0, padded, 0, stereo.size)
        val cutoffs = FloatArray(totalFrames) { f ->
            val p = (f.toFloat() / max(1, totalFrames - 1)).coerceIn(0f, 1f)
            (55f + (hpfEndHz - 55f) * p * p)
        }
        val filtered = svfSweepStereo(padded, sampleRate, cutoffs, highpass = true, resonance = 0.76f, steep24Db = false)
        val wetCurve = FloatArray(totalFrames) { f ->
            val p = (f.toFloat() / max(1, totalFrames - 1)).coerceIn(0f, 1f)
            wetStart + (wetEnd - wetStart) * p
        }
        val fbEnv = FloatArray(totalFrames) { feedback }
        val sendDelay = FloatArray(totalFrames) { f -> if (f < dryFrames) 1f else 0f }
        val delayed = pingPongDelayStereo(filtered, sampleRate, delayMs.coerceIn(120.0, 900.0), fbEnv, sendDelay, wetCurve)
        val sendVerb = FloatArray(totalFrames) { f -> if (f < dryFrames) 0.75f else 0.35f }
        val wetVerb = FloatArray(totalFrames) { 0.42f }
        val verbInput = FloatArray(totalFrames * 2) { i -> filtered[i] * 0.65f + delayed[i] * 0.65f }
        val reverb = stereoReverb(verbInput, sampleRate, sendVerb, wetVerb, roomSize = 0.62f, damping = 0.42f)
        // Mezcla progresiva hacia cola etérea al final sin pasar nunca de 0 dB.
        val out = FloatArray(totalFrames * 2)
        for (f in 0 until totalFrames) {
            val p = (f.toFloat() / max(1, totalFrames - 1)).coerceIn(0f, 1f)
            val dryFade = if (f < dryFrames) {
                val dp = f.toFloat() / max(1, dryFrames)
                cos(dp * PI * 0.5).toFloat()
            } else 0f
            val wetAmt = 0.45f + 0.55f * p
            val idx = f * 2
            out[idx] = filtered[idx] * dryFade + (delayed[idx] + reverb[idx]) * wetAmt
            out[idx + 1] = filtered[idx + 1] * dryFade + (delayed[idx + 1] + reverb[idx + 1]) * wetAmt
        }
        return out
    }
}
