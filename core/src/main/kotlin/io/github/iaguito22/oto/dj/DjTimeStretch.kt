package io.github.iaguito22.oto.dj

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Cambiar el tempo sin cambiar el tono (y al revés). El estirado en sí está en [DjStretch]. */
object DjTimeStretch {
    /** Tramas mínimas que devuelve un estirado (46 ms). */
    private fun stretchMinFrames(sampleRate: Int) = ((0.046 * sampleRate).roundToInt() and 0x7FFFFFFE).coerceIn(512, 3072)

    private fun isStretching(speedCurve: FloatArray) = speedCurve.any { abs(it - 1f) > DjTempoMatch.STRETCH_EPS.toFloat() }

    /**
     * Estiramiento temporal estéreo sin cambio de tono ([DjStretch]).
     * [speedCurve] define el ritmo instantáneo (>1 acelera la fuente -> salida más corta; <1 ralentiza -> salida más larga).
     */
    fun timeStretchStereo(
        stereo: FloatArray,
        sampleRate: Int,
        speedCurve: FloatArray,
    ): FloatArray {
        val srcFrames = stereo.size / 2
        if (srcFrames == 0 || speedCurve.isEmpty()) return FloatArray(0)
        if (!isStretching(speedCurve)) return stereo.copyOf()
        val outFrames = DjStretch.outFrames(srcFrames, speedCurve, stretchMinFrames(sampleRate))
        return DjStretch.stretch(listOf(stereo), sampleRate, speedCurve, outFrames)[0]
    }

    /**
     * Estira a la vez la mezcla y sus stems (`vocals`, `instrumental`, con `vocals + instrumental == mix`): los dos con los
     * mismos giros de fase, así que su suma sigue siendo la mezcla estirada muestra a muestra y el relevo final a la pista
     * seca nunca da saltos ni cortes.
     */
    fun timeStretchStemsStereo(
        mix: FloatArray,
        vocals: FloatArray,
        instrumental: FloatArray,
        sampleRate: Int,
        speedCurve: FloatArray,
    ): Triple<FloatArray, FloatArray, FloatArray> {
        val srcFrames = minOf(mix.size, vocals.size, instrumental.size) / 2
        if (srcFrames > 0 && speedCurve.isNotEmpty() && !isStretching(speedCurve)) {
            return Triple(mix.copyOf(srcFrames * 2), vocals.copyOf(srcFrames * 2), instrumental.copyOf(srcFrames * 2))
        }
        val (voc, inst) = timeStretchTwoStemsStereo(vocals, instrumental, sampleRate, speedCurve, srcFrames)
        return Triple(FloatArray(voc.size) { voc[it] + inst[it] }, voc, inst)
    }

    /** Como [timeStretchStemsStereo] pero devuelve solo `(vocals, instrumental)` cuando la mezcla estirada no se usa. */
    fun timeStretchTwoStemsStereo(
        vocals: FloatArray,
        instrumental: FloatArray,
        sampleRate: Int,
        speedCurve: FloatArray,
        frames: Int = min(vocals.size, instrumental.size) / 2,
    ): Pair<FloatArray, FloatArray> {
        if (frames == 0 || speedCurve.isEmpty()) return FloatArray(0) to FloatArray(0)
        if (!isStretching(speedCurve)) return vocals.copyOf(frames * 2) to instrumental.copyOf(frames * 2)
        fun cut(x: FloatArray) = if (x.size == frames * 2) x else x.copyOf(frames * 2)
        val outFrames = DjStretch.outFrames(frames, speedCurve, stretchMinFrames(sampleRate))
        val (voc, inst) = DjStretch.stretch(listOf(cut(vocals), cut(instrumental)), sampleRate, speedCurve, outFrames)
        return voc to inst
    }

    /**
     * Calcula los índices de inicio de grano WSOLA (ventana Hann de 46 ms, solapamiento 50 % COLA exacto) anclados
     * estrictamente a `srcPos` para que el tempo y la duración sean exactos y jamás haya huecos de silencio en la cola
     * ni retrocesos/tartamudeos.
     */
    private fun computeWsolaPlan(
        mono: FloatArray,
        sampleRate: Int,
        speedCurve: FloatArray,
    ): WsolaPlan {
        val srcFrames = mono.size
        val win = ((0.046 * sampleRate).roundToInt() and 0x7FFFFFFE).coerceIn(512, 3072)
        val hopOut = win / 2 // 50 % COLA exacto (~23 ms a 48 kHz)
        // tol <= 42 % de hopOut: para cualquier ratio DJ (>= 0.85), 2*tol < hopOut*ratio -> cero retrocesos sin mover el centro.
        val tol = (0.0095 * sampleRate).roundToInt().coerceIn(96, (hopOut * 42) / 100)
        val overlap = win - hopOut
        val maxValidStart = max(0, srcFrames - win)

        var outEst = 0.0
        for (i in 0 until srcFrames) {
            val r = speedCurve[min(i, speedCurve.lastIndex)].coerceIn(0.55f, 1.85f)
            outEst += 1.0 / r
        }
        val outFrames = max(win, outEst.roundToInt())
        val numHops = ((outFrames + hopOut - 1) / hopOut).coerceAtLeast(1)
        val grainStarts = IntArray(numHops)

        var srcPos = 0.0
        var prevBestStart = -hopOut
        var prevSrcEnd = 0
        var outPos = 0
        var hopIdx = 0

        // Prefix sums por fase mod 4 de mono[i]^2: eB en el barrido grueso pasa de O(overlap/4) a O(1).
        val sqPref = DoubleArray(srcFrames + 4)
        for (i in 0 until srcFrames) {
            val v = mono[i].toDouble()
            sqPref[i + 4] = sqPref[i] + v * v
        }

        while (outPos < outFrames && hopIdx < numHops) {
            val expected = srcPos.roundToInt().coerceIn(0, maxValidStart)
            var lo = (expected - tol).coerceAtLeast(0)
            val hi = (expected + tol).coerceAtMost(maxValidStart)
            if (outPos > 0) {
                lo = min(hi, max(lo, prevBestStart + 1))
            }
            var bestStart = expected.coerceIn(lo, hi)
            if (outPos > 0 && prevSrcEnd in 0 until srcFrames && lo < hi) {
                var bestScore = Double.NEGATIVE_INFINITY
                var bestRawCorr = -1.0
                var coarseBest = bestStart
                val availA = min(overlap, srcFrames - prevSrcEnd)
                val fullSteps = ((availA + 3) ushr 2)
                val fullSpan = fullSteps shl 2
                val eACoarseFull = sqPref[prevSrcEnd + fullSpan] - sqPref[prevSrcEnd]
                val sqrtEACoarseFull = sqrt(eACoarseFull)
                var cand = lo
                while (cand <= hi) {
                    var num = 0.0
                    var n = 0
                    val limit = min(availA, srcFrames - cand)
                    val eA: Double
                    val sqrtEA: Double
                    val eB: Double
                    if (limit == availA) {
                        val end16 = limit - 12
                        while (n < end16) {
                            num += mono[prevSrcEnd + n].toDouble() * mono[cand + n].toDouble() +
                                mono[prevSrcEnd + n + 4].toDouble() * mono[cand + n + 4].toDouble() +
                                mono[prevSrcEnd + n + 8].toDouble() * mono[cand + n + 8].toDouble() +
                                mono[prevSrcEnd + n + 12].toDouble() * mono[cand + n + 12].toDouble()
                            n += 16
                        }
                        while (n < limit) {
                            num += mono[prevSrcEnd + n].toDouble() * mono[cand + n].toDouble()
                            n += 4
                        }
                        eA = eACoarseFull
                        sqrtEA = sqrtEACoarseFull
                        eB = sqPref[cand + fullSpan] - sqPref[cand]
                    } else {
                        val steps = (limit + 3) ushr 2
                        val span = steps shl 2
                        while (n < limit) {
                            num += mono[prevSrcEnd + n].toDouble() * mono[cand + n].toDouble()
                            n += 4
                        }
                        eA = sqPref[prevSrcEnd + span] - sqPref[prevSrcEnd]
                        sqrtEA = sqrt(eA)
                        eB = sqPref[cand + span] - sqPref[cand]
                    }
                    val corr = num / (sqrt(eA * eB) + 1e-8)
                    val energyMatch = abs(sqrtEA - sqrt(eB)) / (sqrt(eA + eB) + 1e-6)
                    val dist = abs(cand - expected).toDouble() / tol
                    val score = corr - 0.04 * dist - 0.12 * energyMatch
                    if (score > bestScore) {
                        bestScore = score
                        bestRawCorr = corr
                        coarseBest = cand
                    }
                    cand += 4
                }
                var candBest = coarseBest
                val fineLo = max(lo, coarseBest - 3)
                val fineHi = min(hi, coarseBest + 3)
                var eAFineFull = 0.0
                for (n in 0 until availA step 2) {
                    val a = mono[prevSrcEnd + n].toDouble()
                    eAFineFull += a * a
                }
                val sqrtEAFineFull = sqrt(eAFineFull)
                for (c in fineLo..fineHi) {
                    var num = 0.0
                    var eB = 0.0
                    val limit = min(availA, srcFrames - c)
                    val eA: Double
                    val sqrtEA: Double
                    if (limit == availA) {
                        for (n in 0 until limit step 2) {
                            val a = mono[prevSrcEnd + n].toDouble()
                            val b = mono[c + n].toDouble()
                            num += a * b
                            eB += b * b
                        }
                        eA = eAFineFull
                        sqrtEA = sqrtEAFineFull
                    } else {
                        var eATmp = 0.0
                        for (n in 0 until limit step 2) {
                            val a = mono[prevSrcEnd + n].toDouble()
                            val b = mono[c + n].toDouble()
                            num += a * b
                            eATmp += a * a
                            eB += b * b
                        }
                        eA = eATmp
                        sqrtEA = sqrt(eA)
                    }
                    val corr = num / (sqrt(eA * eB) + 1e-8)
                    val energyMatch = abs(sqrtEA - sqrt(eB)) / (sqrt(eA + eB) + 1e-6)
                    val dist = abs(c - expected).toDouble() / tol
                    val score = corr - 0.04 * dist - 0.12 * energyMatch
                    if (score > bestScore) {
                        bestScore = score
                        bestRawCorr = corr
                        candBest = c
                    }
                }
                bestStart = if (bestRawCorr >= 0.15) candBest else expected.coerceIn(lo, hi)
            }

            grainStarts[hopIdx] = bestStart
            prevBestStart = bestStart
            prevSrcEnd = (bestStart + hopOut).coerceIn(0, max(0, srcFrames - 1))
            val curSrcIdx = srcPos.roundToInt().coerceIn(0, speedCurve.lastIndex)
            val rate = speedCurve[curSrcIdx].coerceIn(0.55f, 1.85f)
            srcPos += hopOut * rate
            outPos += hopOut
            hopIdx++
        }
        return WsolaPlan(win, hopOut, outFrames, grainStarts, hopIdx)
    }

    private class WsolaPlan(
        val win: Int,
        val hopOut: Int,
        val outFrames: Int,
        val grainStarts: IntArray,
        val hopCount: Int,
    )

    /** [stereo] movido [semitones] semitonos con la misma duración: estirado sin cambio de tono y leído a otra velocidad. */
    fun pitchShiftStereo(stereo: FloatArray, sampleRate: Int, semitones: Int): FloatArray {
        val frames = stereo.size / 2
        if (semitones == 0 || frames == 0) return stereo.copyOf()
        val step = 2.0.pow(semitones / 12.0)
        val longer = (frames * step).roundToInt() + 4
        val x = DjStretch.stretch(listOf(stereo), sampleRate, FloatArray(frames) { (1.0 / step).toFloat() }, longer)[0]
        return FloatArray(frames * 2) { DjStretch.read(x, (it / 2) * step, it % 2) }
    }

    /**
     * El estirado de antes del 22/12 (WSOLA) de la mezcla y sus stems, con una sola búsqueda sobre [mix]. Solo lo usa el
     * mashup con la voz de B sobre A, por La Favorita → Feel This Moment (Club), que Iago no quiere que cambie: si algún
     * día le da igual o prefiere cómo suena con [DjStretch], se puede quitar.
     */
    fun wsolaStemsStereo(
        mix: FloatArray,
        vocals: FloatArray,
        instrumental: FloatArray,
        sampleRate: Int,
        speedCurve: FloatArray,
    ): Triple<FloatArray, FloatArray, FloatArray> {
        val srcFrames = minOf(mix.size, vocals.size, instrumental.size) / 2
        if (srcFrames == 0 || speedCurve.isEmpty()) {
            return Triple(FloatArray(0), FloatArray(0), FloatArray(0))
        }
        var maxDev = 0f
        for (r in speedCurve) maxDev = max(maxDev, abs(r - 1f))
        if (maxDev <= DjTempoMatch.STRETCH_EPS.toFloat()) {
            return Triple(
                mix.copyOf(srcFrames * 2),
                vocals.copyOf(srcFrames * 2),
                instrumental.copyOf(srcFrames * 2),
            )
        }
        val mono = FloatArray(srcFrames) { f -> 0.5f * (mix[f * 2] + mix[f * 2 + 1]) }
        val plan = computeWsolaPlan(mono, sampleRate, speedCurve)
        val win = plan.win
        val hopOut = plan.hopOut
        val outFrames = plan.outFrames
        val window = DjDsp.hannWindow(win)
        val outMix = FloatArray(outFrames * 2)
        val outVoc = FloatArray(outFrames * 2)
        val outInst = FloatArray(outFrames * 2)
        val norm = FloatArray(outFrames)

        for (h in 0 until plan.hopCount) {
            val outPos = h * hopOut
            val bestStart = plan.grainStarts[h]
            val availOut = outFrames - outPos
            val availIn = srcFrames - bestStart
            val block = minOf(win, availOut, availIn)
            val isFirst = h == 0
            val isLast = h == plan.hopCount - 1 || outPos + hopOut >= outFrames
            for (n in 0 until block) {
                val w = when {
                    isFirst && n < hopOut -> 1f
                    isLast && n >= hopOut -> 1f
                    else -> window[n]
                }
                val sIdx = (bestStart + n) * 2
                val oIdx = (outPos + n) * 2
                outMix[oIdx] += mix[sIdx] * w
                outMix[oIdx + 1] += mix[sIdx + 1] * w
                outVoc[oIdx] += vocals[sIdx] * w
                outVoc[oIdx + 1] += vocals[sIdx + 1] * w
                outInst[oIdx] += instrumental[sIdx] * w
                outInst[oIdx + 1] += instrumental[sIdx + 1] * w
                norm[outPos + n] += w
            }
        }

        for (i in 0 until outFrames) {
            val d = norm[i]
            if (d > 1e-5f) {
                val inv = 1f / d
                outMix[i * 2] *= inv; outMix[i * 2 + 1] *= inv
                outVoc[i * 2] *= inv; outVoc[i * 2 + 1] *= inv
                outInst[i * 2] *= inv; outInst[i * 2 + 1] *= inv
            }
        }
        return Triple(outMix, outVoc, outInst)
    }
}
