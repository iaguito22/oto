package io.github.iaguito22.oto.dj

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Medir cuánto hay que mover un audio para que caiga encima de otro. */
object DjAlign {
    /** Bandas de [kickPhaseShiftMs]: Hz de abajo, Hz de arriba y media ventana del RMS (s). */
    private val ONSET_BANDS = arrayOf(
        doubleArrayOf(35.0, 150.0, 0.008),
        doubleArrayOf(150.0, 600.0, 0.004),
        doubleArrayOf(600.0, 2_500.0, 0.003),
        doubleArrayOf(2_500.0, 8_000.0, 0.002),
    )

    /**
     * Cuánto hay que mover la entrada de B (ms de su propia pista; positivo = más tarde) para que sus golpes caigan
     * encima de los de A al arrancar una mezcla a tempo: ataques en cuatro bandas (bombo, cuerpo, chasquido y caja,
     * platos), no solo el cuerpo grave del bombo. Compara [windowSec] de A desde [outStartFrame] con B leída a
     * [ratio]× desde [inStartFrame] (B ya al tempo de A), así una diferencia de tempo no emborrona la comparación.
     * [outSpeed]: velocidad de A por frame desde [outStartFrame] (la curva que recibe [DjTimeStretch.timeStretchStereo]) cuando A
     * arranca con rampa hacia su ratio; [ratio] es entonces B respecto a la velocidad final de A. Sin ella, A a ritmo fijo.
     * Devuelve el desfase y la correlación (0..1); sin bombos claros, 0 ms.
     */
    fun kickPhaseShiftMs(
        monoOut: FloatArray,
        monoIn: FloatArray,
        sampleRate: Int,
        outStartFrame: Int,
        inStartFrame: Int,
        ratio: Double,
        maxShiftMs: Double,
        windowSec: Double = 6.0,
        minShiftMs: Double = -maxShiftMs,
        outSpeed: FloatArray? = null,
    ): Pair<Double, Double> = kickPhaseShiftCore(
        outFrames = monoOut.size,
        inFrames = monoIn.size,
        outMono = monoOut,
        outStereo = null,
        inMono = monoIn,
        inStereo = null,
        sampleRate = sampleRate,
        outStartFrame = outStartFrame,
        inStartFrame = inStartFrame,
        ratio = ratio,
        maxShiftMs = maxShiftMs,
        windowSec = windowSec,
        minShiftMs = minShiftMs,
        outSpeed = outSpeed,
    )

    /**
     * Variante estéreo de [kickPhaseShiftMs]: lee directamente el tramo necesario `[outFrom..outTo)` y `[inFrom..inTo)`
     * promediando canales al vuelo sin convertir ni copiar los búferes completos a mono.
     */
    fun kickPhaseShiftMsStereo(
        stereoOut: FloatArray,
        stereoIn: FloatArray,
        sampleRate: Int,
        outStartFrame: Int,
        inStartFrame: Int,
        ratio: Double,
        maxShiftMs: Double,
        windowSec: Double = 6.0,
        minShiftMs: Double = -maxShiftMs,
        outSpeed: FloatArray? = null,
    ): Pair<Double, Double> = kickPhaseShiftCore(
        outFrames = stereoOut.size / 2,
        inFrames = stereoIn.size / 2,
        outMono = null,
        outStereo = stereoOut,
        inMono = null,
        inStereo = stereoIn,
        sampleRate = sampleRate,
        outStartFrame = outStartFrame,
        inStartFrame = inStartFrame,
        ratio = ratio,
        maxShiftMs = maxShiftMs,
        windowSec = windowSec,
        minShiftMs = minShiftMs,
        outSpeed = outSpeed,
    )

    private fun kickPhaseShiftCore(
        outFrames: Int,
        inFrames: Int,
        outMono: FloatArray?,
        outStereo: FloatArray?,
        inMono: FloatArray?,
        inStereo: FloatArray?,
        sampleRate: Int,
        outStartFrame: Int,
        inStartFrame: Int,
        ratio: Double,
        maxShiftMs: Double,
        windowSec: Double,
        minShiftMs: Double,
        outSpeed: FloatArray?,
    ): Pair<Double, Double> {
        val step = max(1, sampleRate / 1000) // ~1 ms por paso
        val r = ratio.coerceIn(0.75, 1.35)
        val minShiftBins = ((minShiftMs / 1000.0) * sampleRate / step).roundToInt()
        val maxShiftBins = ((maxShiftMs / 1000.0) * sampleRate / step).roundToInt().coerceAtLeast(minShiftBins)
        val winBins = ((windowSec * sampleRate) / step).roundToInt().coerceAtLeast(50)
        val margin = (0.25 * sampleRate).roundToInt()

        val outFrom = (outStartFrame - margin).coerceAtLeast(0)
        val outTo = min(outFrames, outStartFrame + winBins * step + margin)
        val needIn = (winBins * r).roundToInt() + max(0, maxShiftBins) + 2
        val inFrom = (inStartFrame + minShiftBins * step - margin).coerceAtLeast(0)
        val inTo = min(inFrames, inStartFrame + needIn * step + margin)
        if (outTo - outFrom < sampleRate || inTo - inFrom < sampleRate) return 0.0 to 0.0

        // Un único acumulado de cuadrados reutilizado en las 8 bandas (4 de A + 4 de B), sin copyOfRange ni filt.
        val prefixSq = DoubleArray(max(outTo - outFrom, inTo - inFrom) + 1)
        val smoothWeights = floatArrayOf(1f / 16f, 2f / 16f, 3f / 16f, 4f / 16f, 3f / 16f, 2f / 16f, 1f / 16f)

        fun bandOnsetEnvelope(
            mono: FloatArray?,
            stereo: FloatArray?,
            from: Int,
            to: Int,
            lowHz: Double,
            highHz: Double,
            halfWinSec: Double,
        ): FloatArray {
            val len = to - from
            val bins = len / step
            if (bins <= 1) return FloatArray(bins)
            // Filtro pasa-banda Butterworth de 4º orden en flujo directo hacia prefixSq (equivale a DjDsp.bandpassOrder4).
            val hp1 = Biquad.highpass(lowHz, sampleRate)
            val hp2 = Biquad.highpass(lowHz, sampleRate)
            val lp1 = Biquad.lowpass(highHz, sampleRate)
            val lp2 = Biquad.lowpass(highHz, sampleRate)
            prefixSq[0] = 0.0
            var accSq = 0.0
            if (stereo != null) {
                for (nIdx in 0 until len) {
                    val f = (from + nIdx) * 2
                    var s = hp1.processSample((0.5f * (stereo[f] + stereo[f + 1])).toDouble())
                    s = hp2.processSample(s)
                    s = lp1.processSample(s)
                    s = lp2.processSample(s)
                    val v = s.toFloat().toDouble()
                    accSq += v * v
                    prefixSq[nIdx + 1] = accSq
                }
            } else {
                val src = mono!!
                for (nIdx in 0 until len) {
                    var s = hp1.processSample(src[from + nIdx].toDouble())
                    s = hp2.processSample(s)
                    s = lp1.processSample(s)
                    s = lp2.processSample(s)
                    val v = s.toFloat().toDouble()
                    accSq += v * v
                    prefixSq[nIdx + 1] = accSq
                }
            }
            // RMS deslizante (±halfWinSec): aplana la oscilación de la onda conservando el ataque al milisegundo.
            val halfWin = max(step, ((halfWinSec * sampleRate)).roundToInt())
            val logRms = FloatArray(bins)
            for (i in 0 until bins) {
                val center = i * step + step / 2
                val wFrom = (center - halfWin).coerceAtLeast(0)
                val wTo = (center + halfWin).coerceAtMost(len)
                val meanSq = (prefixSq[wTo] - prefixSq[wFrom]) / max(1, wTo - wFrom)
                logRms[i] = kotlin.math.ln(1e-4 + sqrt(meanSq)).toFloat()
            }
            val rawOnset = FloatArray(bins)
            for (i in 1 until bins) {
                rawOnset[i] = max(0f, logRms[i] - logRms[i - 1])
            }
            // Suavizado ligero (~7 ms simétrico) para absorber micro-variaciones del WSOLA manteniendo el ataque exacto del bombo.
            val smooth = FloatArray(bins)
            for (i in 0 until bins) {
                var acc = 0f
                for (k in -3..3) {
                    acc += rawOnset[(i + k).coerceIn(0, bins - 1)] * smoothWeights[k + 3]
                }
                smooth[i] = acc
            }
            return smooth
        }
        // Ataques en cuatro bandas (bombo, cuerpo, chasquido y caja, platos), cada una frente a su percentil 99. En el
        // cuadre los graves de B no suenan hasta el cambio de graves: lo que se oye junto son los ataques, y el cuerpo
        // grave del bombo puede llegar 10–30 ms después de su chasquido (808 de ataque blando).
        fun beatOnsetEnvelope(mono: FloatArray?, stereo: FloatArray?, from: Int, to: Int): FloatArray {
            var sum: FloatArray? = null
            for (band in ONSET_BANDS) {
                val e = bandOnsetEnvelope(mono, stereo, from, to, band[0], band[1], band[2])
                if (e.isEmpty()) return e
                val sorted = e.copyOf().also { it.sort() }
                val scale = 1f / (sorted[((sorted.size - 1) * 0.99).roundToInt()] + 1e-9f)
                val acc = sum ?: FloatArray(e.size).also { sum = it }
                for (i in acc.indices) acc[i] += e[i] * scale
            }
            return sum ?: FloatArray(0)
        }
        val envOut = beatOnsetEnvelope(outMono, outStereo, outFrom, outTo)
        val envIn = beatOnsetEnvelope(inMono, inStereo, inFrom, inTo)
        val outBase = (outStartFrame - outFrom) / step
        val inBase = (inStartFrame - inFrom) / step
        val n = min(winBins, envOut.size - outBase)
        if (n < 50) return 0.0 to 0.0
        // Bin de B (sin desfase) que suena a la vez que cada bin de A. Con rampa, A tarda más o menos en llegar a su
        // ratio y B (que va a ritmo fijo desde el primer frame) se adelanta o se atrasa respecto a la cuenta lineal.
        val bAt = IntArray(n)
        if (outSpeed == null || outSpeed.isEmpty()) {
            for (i in 0 until n) bAt[i] = (i * r).roundToInt()
        } else {
            val ratioB = r * outSpeed.last().toDouble().coerceIn(0.55, 1.85)
            var outFramesAcc = 0.0
            var f = 0
            for (i in 0 until n) {
                bAt[i] = (outFramesAcc * ratioB / step).roundToInt()
                repeat(step) {
                    outFramesAcc += 1.0 / outSpeed[min(f, outSpeed.lastIndex)].toDouble().coerceIn(0.55, 1.85)
                    f++
                }
            }
        }

        val envInSize = envIn.size
        fun evalLag(lag: Int, sampleStep: Int): Double {
            val baseIn = inBase + lag
            var sumA = 0.0
            var sumB = 0.0
            var sumA2 = 0.0
            var sumB2 = 0.0
            var sumAB = 0.0
            var cnt = 0
            var i = 0
            while (i < n) {
                val j = baseIn + bAt[i]
                if (j in 0 until envInSize) {
                    val a = envOut[outBase + i].toDouble()
                    val b = envIn[j].toDouble()
                    sumA += a
                    sumB += b
                    sumA2 += a * a
                    sumB2 += b * b
                    sumAB += a * b
                    cnt++
                }
                i += sampleStep
            }
            if (cnt < max(25, n / (2 * sampleStep))) return Double.NEGATIVE_INFINITY
            val invCnt = 1.0 / cnt
            val num = sumAB - sumA * sumB * invCnt
            val eA = max(0.0, sumA2 - sumA * sumA * invCnt)
            val eB = max(0.0, sumB2 - sumB * sumB * invCnt)
            return num / (sqrt(eA * eB) + 1e-9)
        }

        val maxAbsSpan = max(1, max(abs(minShiftBins), abs(maxShiftBins)))
        var coarseLag = 0
        var bestCoarseWeighted = Double.NEGATIVE_INFINITY
        var lag = minShiftBins
        while (lag <= maxShiftBins) {
            val rawC = evalLag(lag, sampleStep = 2)
            if (rawC.isFinite()) {
                val prior = if (maxAbsSpan > 45) 1.0 - 0.04 * (abs(lag).toDouble() / maxAbsSpan) else 1.0
                val weighted = rawC * prior
                if (weighted > bestCoarseWeighted) {
                    bestCoarseWeighted = weighted
                    coarseLag = lag
                }
            }
            lag += 2
        }

        var bestLag = coarseLag
        var bestWeighted = Double.NEGATIVE_INFINITY
        var bestRawCorr = 0.0
        for (fineLag in max(minShiftBins, coarseLag - 24)..min(maxShiftBins, coarseLag + 24)) {
            val rawC = evalLag(fineLag, sampleStep = 1)
            if (!rawC.isFinite()) continue
            val prior = if (maxAbsSpan > 45) 1.0 - 0.04 * (abs(fineLag).toDouble() / maxAbsSpan) else 1.0
            val weighted = rawC * prior
            if (weighted > bestWeighted) {
                bestWeighted = weighted
                bestLag = fineLag
                bestRawCorr = rawC
            }
        }
        if (bestRawCorr < 0.06) return 0.0 to bestRawCorr.coerceAtLeast(0.0)
        return bestLag * (step * 1000.0 / sampleRate) to bestRawCorr
    }

    const val SYNC_TAP_SAMPLE_RATE = 12_000

    /**
     * Diezma un bloque estéreo [stereo] (a [sourceSr], por defecto 48 kHz) a mono de 12 kHz mediante promedio anti-alias
     * por cubo para correlación rápida de fase/desfase temporal (`SYNC_TAP_SAMPLE_RATE`).
     */
    fun stereoToMono12k(
        stereo: FloatArray,
        startFrame: Int = 0,
        frameCount: Int = stereo.size / 2 - startFrame,
        sourceSr: Int = DjDsp.DJ_SAMPLE_RATE,
    ): FloatArray {
        val totalFrames = stereo.size / 2
        val safeStart = startFrame.coerceIn(0, totalFrames)
        val avail = min(frameCount.coerceAtLeast(0), totalFrames - safeStart)
        if (avail <= 0 || sourceSr <= 0) return FloatArray(0)
        val outLen = ((avail.toDouble() * SYNC_TAP_SAMPLE_RATE) / sourceSr).toInt().coerceAtLeast(1)
        val ratio = sourceSr.toDouble() / SYNC_TAP_SAMPLE_RATE.toDouble()
        val out = FloatArray(outLen)
        for (i in 0 until outLen) {
            val f0 = safeStart + (i * ratio).toInt().coerceIn(0, avail - 1)
            val f1 = (safeStart + ((i + 1) * ratio).toInt()).coerceIn(f0 + 1, safeStart + avail)
            var sum = 0f
            for (f in f0 until f1) {
                sum += 0.5f * (stereo[f * 2] + stereo[f * 2 + 1])
            }
            out[i] = sum / max(1, f1 - f0)
        }
        return out
    }

    /**
     * Mide el desfase exacto en milisegundos entre audio capturado de [liveMono12k] (anclado en [liveOriginMs])
     * y el audio de referencia [refMono12k] (anclado en [refOriginMs]) usando el tramo `[anchorMs .. anchorMs + windowMs)`.
     *
     * Devuelve `(shiftMs, correlation)` tal que `ref(anchor + shiftMs)` coincide con `live(anchor)`:
     * un valor positivo significa que la referencia va adelantada respecto al directo para el mismo instante nominal.
     */
    fun correlateShiftMs(
        liveMono12k: FloatArray,
        liveOriginMs: Long,
        refMono12k: FloatArray,
        refOriginMs: Long,
        anchorMs: Long,
        windowMs: Long = 380L,
        maxShiftMs: Int = 180,
    ): Pair<Double, Double>? {
        val sr = SYNC_TAP_SAMPLE_RATE
        val winN = ((windowMs * sr) / 1000L).toInt()
        if (winN < sr / 6) return null
        val i0 = (((anchorMs - liveOriginMs) * sr) / 1000.0).roundToInt()
        val j0 = (((anchorMs - refOriginMs) * sr) / 1000.0).roundToInt()
        if (i0 < 0 || i0 + winN > liveMono12k.size) return null

        var liveEnergy = 0.0
        for (k in 0 until winN) {
            val v = liveMono12k[i0 + k].toDouble()
            liveEnergy += v * v
        }
        if (liveEnergy < winN * 1e-6) return null

        val maxS = ((maxShiftMs * sr) / 1000.0).roundToInt()
        val sMin = max(-maxS, -j0)
        val sMax = min(maxS, refMono12k.size - (j0 + winN))
        if (sMax < sMin) return null

        fun evalFull(s: Int): Double {
            var num = 0.0
            var refEnergy = 0.0
            val baseRef = j0 + s
            for (k in 0 until winN) {
                val a = liveMono12k[i0 + k].toDouble()
                val b = refMono12k[baseRef + k].toDouble()
                num += a * b
                refEnergy += b * b
            }
            return if (refEnergy > 1e-9) num / sqrt(liveEnergy * refEnergy) else 0.0
        }

        // Búsqueda coarse-to-fine (~20× menos MACs que fuerza bruta): barrido grueso (paso 6 en desfase y 4 en muestra)
        // conservando los 4 mejores picos separados, y refinamiento exacto muestra a muestra (±10) con parábola final.
        val totalShifts = sMax - sMin + 1
        var bestS = sMin
        var bestCorr = -1.0

        if (totalShifts <= 48) {
            for (s in sMin..sMax) {
                val c = evalFull(s)
                if (c > bestCorr) {
                    bestCorr = c
                    bestS = s
                }
            }
        } else {
            val coarseShiftStep = 6
            val coarseSampleStep = 4
            var liveEnergyCoarse = 0.0
            var k = 0
            while (k < winN) {
                val v = liveMono12k[i0 + k].toDouble()
                liveEnergyCoarse += v * v
                k += coarseSampleStep
            }
            val topS = IntArray(4) { sMin }
            val topC = DoubleArray(4) { -2.0 }
            var s = sMin
            while (s <= sMax) {
                var num = 0.0
                var refEnergy = 0.0
                val baseRef = j0 + s
                var m = 0
                while (m < winN) {
                    val a = liveMono12k[i0 + m].toDouble()
                    val b = refMono12k[baseRef + m].toDouble()
                    num += a * b
                    refEnergy += b * b
                    m += coarseSampleStep
                }
                val c = if (refEnergy > 1e-9 && liveEnergyCoarse > 1e-9) num / sqrt(liveEnergyCoarse * refEnergy) else 0.0
                // Inserta en los 4 mejores picos separados al menos 24 muestras (evita quedar atrapado en un lóbulo).
                var replacedNearby = false
                for (p in topS.indices) {
                    if (topC[p] > -1.5 && abs(topS[p] - s) < 24) {
                        if (c > topC[p]) {
                            topS[p] = s; topC[p] = c
                        }
                        replacedNearby = true
                        break
                    }
                }
                if (!replacedNearby) {
                    var worstIdx = 0
                    for (p in 1 until topC.size) if (topC[p] < topC[worstIdx]) worstIdx = p
                    if (c > topC[worstIdx]) {
                        topS[worstIdx] = s; topC[worstIdx] = c
                    }
                }
                s += coarseShiftStep
            }
            for (p in topS.indices) {
                if (topC[p] <= -1.5) continue
                val lo = max(sMin, topS[p] - 10)
                val hi = min(sMax, topS[p] + 10)
                for (candS in lo..hi) {
                    val c = evalFull(candS)
                    if (c > bestCorr) {
                        bestCorr = c
                        bestS = candS
                    }
                }
            }
        }
        if (bestCorr < -0.999) return null

        // Refinamiento parabólico sub-muestra sobre los 3 puntos alrededor del pico.
        var peakS = bestS.toDouble()
        if (bestS in (sMin + 1) until sMax) {
            val y0 = evalFull(bestS - 1)
            val y1 = bestCorr
            val y2 = evalFull(bestS + 1)
            val denom = 2.0 * (y0 - 2.0 * y1 + y2)
            if (abs(denom) > 1e-12) {
                val delta = ((y0 - y2) / denom).coerceIn(-0.5, 0.5)
                peakS += delta
            }
        }
        return (peakS * 1000.0 / sr) to bestCorr
    }
}
