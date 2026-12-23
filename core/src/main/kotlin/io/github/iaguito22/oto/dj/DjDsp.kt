package io.github.iaguito22.oto.dj

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Generador de dither TPDF (Triangular Probability Density Function) sin asignaciones por muestra
 * para cuantizar PCM Float32 a 16 bits sin sesgo ni distorsión armónica a bajo nivel.
 */
class TpdfDither(seed: Int = 0x12345678) {
    private var state: Int = if (seed != 0) seed else 0x12345678

    fun nextUnit(): Float {
        var x = state
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        state = x
        return (x ushr 8) * INV_2_24
    }

    /** Ruido triangular en (-1, +1) LSB. */
    fun nextLsb(): Float = nextUnit() - nextUnit()

    /** Cuantiza `[-1, 1]` normalizado a `[-32768, 32767]`, conservando el silencio exacto en 0. */
    fun quantize16(sampleNormalized: Float): Int {
        if (!sampleNormalized.isFinite() || abs(sampleNormalized) < 1e-7f) return 0
        return (sampleNormalized.coerceIn(-1f, 1f) * 32_767f + nextLsb()).roundToInt().coerceIn(-32_768, 32_767)
    }

    /** Cuantiza una muestra ya escalada a `[-32768, 32767]`, conservando el silencio exacto en 0. */
    fun quantize16Raw(sampleScaled: Float): Int {
        if (!sampleScaled.isFinite() || abs(sampleScaled) < 1e-3f) return 0
        return (sampleScaled + nextLsb()).roundToInt().coerceIn(-32_768, 32_767)
    }

    private companion object {
        const val INV_2_24 = 1f / 16_777_216f
    }
}

/**
 * Núcleo DSP en Kotlin puro para análisis y mezcla de DJ sin dependencias nativas ni FFmpeg.
 * Trabaja habitualmente sobre PCM estéreo interleaved (`[L0, R0, L1, R1, ...]`) a [DJ_SAMPLE_RATE] (48 kHz)
 * o mono normalizado en `[-1f, 1f]`.
 */
object DjDsp {
    /** Quién reparte el trabajo entre núcleos. El PC pone uno propio y más pequeño, para no quitarle CPU al audio. */
    @Volatile var pool: Lazy<java.util.concurrent.ForkJoinPool> = lazy { java.util.concurrent.ForkJoinPool.commonPool() }

    /** Prioridad de los hilos que analizan y separan voces. En el PC, la normal: ver `PrepWork`. */
    @Volatile var threadPriority = Thread.NORM_PRIORITY - 2

    const val DJ_SAMPLE_RATE = 48_000

    fun dbToLin(db: Double): Double = 10.0.pow(db / 20.0)

    fun dbToLinF(db: Double): Float = 10.0.pow(db / 20.0).toFloat()

    /**
     * Seguro lineal hasta [knee] y curva suave asintótica hasta [maxCeiling]: preserva intacto todo el audio por
     * debajo de [knee] sin recorte duro de pico.
     */
    fun softClipAbove(x: Float, knee: Float, maxCeiling: Float = SOFT_CLIP_MAX): Float {
        if (!x.isFinite()) return 0f
        val safeMax = maxCeiling.coerceAtLeast(knee + 1e-4f)
        val a = abs(x)
        if (a <= knee) return x
        val room = safeMax - knee
        val y = knee + room * tanh(((a - knee) / room).toDouble()).toFloat()
        return if (x < 0f) -y else y
    }

    const val SOFT_CLIP_KNEE = 0.89f
    const val SOFT_CLIP_MAX = 0.995f

    fun hannWindow(n: Int): FloatArray = FloatArray(n) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / max(1, n)))).toFloat()
    }

    /** Filtro pasa-banda Butterworth de 4º orden (cascada de 2 HPF + 2 LPF de 2º orden). */
    fun bandpassOrder4(mono: FloatArray, lowHz: Double, highHz: Double, sampleRate: Int): FloatArray {
        val hp1 = Biquad.highpass(lowHz, sampleRate)
        val hp2 = Biquad.highpass(lowHz, sampleRate)
        val lp1 = Biquad.lowpass(highHz, sampleRate)
        val lp2 = Biquad.lowpass(highHz, sampleRate)
        val out = FloatArray(mono.size)
        for (i in mono.indices) {
            var s = hp1.processSample(mono[i].toDouble())
            s = hp2.processSample(s)
            s = lp1.processSample(s)
            s = lp2.processSample(s)
            out[i] = s.toFloat()
        }
        return out
    }

    data class ThreeBandStereo(
        val low: FloatArray,
        val mid: FloatArray,
        val high: FloatArray,
    )

    private val firFft4096 by lazy { Radix2Fft(4096) }
    private val firSpectrumCache = ConcurrentHashMap<Long, Pair<DoubleArray, DoubleArray>>()

    private fun firLowpassSpectrum4096(sampleRate: Int, cutoffHz: Double): Pair<DoubleArray, DoubleArray> {
        val clampedCutoff = cutoffHz.coerceIn(20.0, sampleRate * 0.45)
        val key = (sampleRate.toLong() shl 32) xor java.lang.Double.doubleToRawLongBits(clampedCutoff).let {
            (it ushr 32) xor (it and 0xFFFFFFFFL)
        }
        firSpectrumCache[key]?.let { return it }
        val taps = 2049
        val half = taps / 2
        val fc = clampedCutoff / sampleRate
        val h = DoubleArray(taps)
        var sumH = 0.0
        for (n in 0 until taps) {
            val k = n - half
            val sinc = if (k == 0) 2.0 * fc else sin(2.0 * PI * fc * k) / (PI * k)
            val w = 0.42 - 0.5 * cos(2.0 * PI * n / (taps - 1)) + 0.08 * cos(4.0 * PI * n / (taps - 1))
            val v = sinc * w
            h[n] = v
            sumH += v
        }
        val invSum = 1.0 / sumH
        val fftSize = 4096
        val hRe = DoubleArray(fftSize)
        val hIm = DoubleArray(fftSize)
        for (n in 0 until taps) hRe[n] = h[n] * invSum
        firFft4096.transform(hRe, hIm, inverse = false)
        val pair = hRe to hIm
        if (firSpectrumCache.size < 32) firSpectrumCache[key] = pair
        return pair
    }

    /** Crossover de 3 bandas complementario y de fase lineal cero-retardo (`low + mid + high == stereo` exacto). */
    fun linearPhaseThreeBandStereo(
        stereo: FloatArray,
        sampleRate: Int,
        lowHz: Double = 175.0,
        highHz: Double = 2_800.0,
    ): ThreeBandStereo {
        val frames = stereo.size / 2
        if (frames <= 0) return ThreeBandStereo(FloatArray(0), FloatArray(0), FloatArray(0))
        val taps = 2049
        val half = taps / 2
        val fftSize = 4096
        val blockLen = fftSize - taps + 1
        val fft = firFft4096
        val (loRe, loIm) = firLowpassSpectrum4096(sampleRate, lowHz)
        val (hiRe, hiIm) = firLowpassSpectrum4096(sampleRate, highHz)

        val low = FloatArray(frames * 2)
        val mid = FloatArray(frames * 2) // acumula lowMid y luego pasa a lowMid - low in-place
        val high = FloatArray(frames * 2)
        val paddedLen = frames + 2 * half
        val xRe = DoubleArray(fftSize)
        val xIm = DoubleArray(fftSize)
        val yRe = DoubleArray(fftSize)
        val yIm = DoubleArray(fftSize)
        var base = 0
        while (base < paddedLen) {
            val take = min(blockLen, paddedLen - base)
            for (i in 0 until take) {
                val idx = mirroredIndex(base + i - half, frames)
                xRe[i] = stereo[idx * 2].toDouble()
                xIm[i] = stereo[idx * 2 + 1].toDouble()
            }
            for (i in take until fftSize) {
                xRe[i] = 0.0
                xIm[i] = 0.0
            }
            // Una sola FFT directa de la entrada para ambas bandas.
            fft.transform(xRe, xIm, inverse = false)
            for (k in 0 until fftSize) {
                val xr = xRe[k]
                val xi = xIm[k]
                val hrL = loRe[k]; val hiL = loIm[k]
                val hrH = hiRe[k]; val hiH = hiIm[k]
                yRe[k] = xr * hrL - xi * hiL
                yIm[k] = xr * hiL + xi * hrL
                xRe[k] = xr * hrH - xi * hiH
                xIm[k] = xr * hiH + xi * hrH
            }
            fft.transform(yRe, yIm, inverse = true)
            fft.transform(xRe, xIm, inverse = true)
            for (t in 0 until fftSize) {
                val dst = base + t - 2 * half
                if (dst in 0 until frames) {
                    val o = dst * 2
                    low[o] += yRe[t].toFloat()
                    low[o + 1] += yIm[t].toFloat()
                    mid[o] += xRe[t].toFloat()
                    mid[o + 1] += xIm[t].toFloat()
                }
            }
            base += blockLen
        }
        for (i in 0 until frames * 2) {
            val lm = mid[i]
            mid[i] = lm - low[i]
            high[i] = stereo[i] - lm
        }
        return ThreeBandStereo(low, mid, high)
    }

    private fun mirroredIndex(idx: Int, frames: Int): Int {
        if (frames <= 1) return 0
        var p = idx
        while (p < 0 || p >= frames) {
            p = if (p < 0) -p else 2 * frames - 2 - p
        }
        return p
    }

    /**
     * Limitador anticipado de pico verdadero (~5 ms de lookahead, techo `-0.8 dBTP`).
     */
    fun truePeakLimiterStereo(
        stereo: FloatArray,
        sampleRate: Int,
        ceilingDb: Double = -0.8,
        inPlace: Boolean = false,
    ): FloatArray {
        val frames = stereo.size / 2
        if (frames == 0) return if (inPlace) stereo else stereo.copyOf()
        val ceiling = dbToLinF(ceilingDb)
        // Norma L1 de Catmull-Rom en {0.25, 0.5, 0.75} es <= 1.25: si el máximo de 4 muestras queda por debajo,
        // el pico verdadero interpolado jamás supera `ceiling`.
        val fastSkipThresh = ceiling * 0.799f
        val lookahead = max(1, (0.005 * sampleRate).roundToInt())
        val releaseCoeff = exp(-1.0 / (0.080 * sampleRate)).toFloat()
        val attackCoeff = exp(-1.0 / (0.0012 * sampleRate)).toFloat()

        // Ventana deslizante máxima de lookahead O(N) en una sola pasada con cola monótona circular (~2 KB en vez de ~16 MB).
        val cap = lookahead + 2
        val dqIdx = IntArray(cap)
        val dqVal = FloatArray(cap)
        var head = 0
        var tail = 0
        var size = 0

        fun truePeakAtFrame(k: Int): Float {
            val i1 = k * 2
            val i0 = if (k > 0) (k - 1) * 2 else 0
            val i2 = if (k + 1 < frames) (k + 1) * 2 else (frames - 1) * 2
            val i3 = if (k + 2 < frames) (k + 2) * 2 else (frames - 1) * 2
            val y0L = stereo[i0]; val y1L = stereo[i1]; val y2L = stereo[i2]; val y3L = stereo[i3]
            val y0R = stereo[i0 + 1]; val y1R = stereo[i1 + 1]; val y2R = stereo[i2 + 1]; val y3R = stereo[i3 + 1]
            var pk = max(abs(y1L), abs(y1R))
            val maxL = max(max(abs(y0L), abs(y1L)), max(abs(y2L), abs(y3L)))
            if (maxL > fastSkipThresh) {
                val c1 = 0.5f * (y2L - y0L)
                val c2 = y0L - 2.5f * y1L + 2.0f * y2L - 0.5f * y3L
                val c3 = 0.5f * (y3L - y0L) + 1.5f * (y1L - y2L)
                val p1 = abs(((c3 * 0.25f + c2) * 0.25f + c1) * 0.25f + y1L)
                val p2 = abs(((c3 * 0.50f + c2) * 0.50f + c1) * 0.50f + y1L)
                val p3 = abs(((c3 * 0.75f + c2) * 0.75f + c1) * 0.75f + y1L)
                if (p1 > pk) pk = p1
                if (p2 > pk) pk = p2
                if (p3 > pk) pk = p3
            }
            val maxR = max(max(abs(y0R), abs(y1R)), max(abs(y2R), abs(y3R)))
            if (maxR > fastSkipThresh) {
                val c1 = 0.5f * (y2R - y0R)
                val c2 = y0R - 2.5f * y1R + 2.0f * y2R - 0.5f * y3R
                val c3 = 0.5f * (y3R - y0R) + 1.5f * (y1R - y2R)
                val p1 = abs(((c3 * 0.25f + c2) * 0.25f + c1) * 0.25f + y1R)
                val p2 = abs(((c3 * 0.50f + c2) * 0.50f + c1) * 0.50f + y1R)
                val p3 = abs(((c3 * 0.75f + c2) * 0.75f + c1) * 0.75f + y1R)
                if (p1 > pk) pk = p1
                if (p2 > pk) pk = p2
                if (p3 > pk) pk = p3
            }
            return pk
        }

        fun pushFrame(k: Int) {
            val pk = truePeakAtFrame(k)
            while (size > 0) {
                val last = if (tail == 0) cap - 1 else tail - 1
                if (dqVal[last] <= pk) {
                    tail = last
                    size--
                } else break
            }
            dqIdx[tail] = k
            dqVal[tail] = pk
            tail++
            if (tail == cap) tail = 0
            size++
        }

        val initialEnd = min(frames - 1, lookahead)
        for (k in 0..initialEnd) pushFrame(k)

        // Seguro in-place: `pushFrame(i + lookahead)` lee en `i + lookahead - 1 .. i + lookahead + 2` (siempre > i si lookahead >= 2).
        val out = if (inPlace && lookahead >= 2 && stereo.size == frames * 2) stereo else FloatArray(frames * 2)
        val safetyKnee = max(ceiling, 0.94f).coerceAtMost(0.985f)
        var gain = 1.0f
        for (i in 0 until frames) {
            if (i > 0 && i + lookahead < frames) pushFrame(i + lookahead)
            while (size > 0 && dqIdx[head] < i) {
                head++
                if (head == cap) head = 0
                size--
            }
            val pk = dqVal[head]
            val targetGain = if (pk > ceiling) (ceiling / pk) else 1.0f
            gain = if (targetGain < gain) {
                attackCoeff * gain + (1f - attackCoeff) * targetGain
            } else {
                releaseCoeff * gain + (1f - releaseCoeff) * targetGain
            }
            val l = stereo[i * 2] * gain
            val r = stereo[i * 2 + 1] * gain
            out[i * 2] = softClipAbove(l, safetyKnee, SOFT_CLIP_MAX).coerceIn(-SOFT_CLIP_MAX, SOFT_CLIP_MAX)
            out[i * 2 + 1] = softClipAbove(r, safetyKnee, SOFT_CLIP_MAX).coerceIn(-SOFT_CLIP_MAX, SOFT_CLIP_MAX)
        }
        return out
    }

    /**
     * Lo que golpea de [stereo] (batería): filtros de mediana sobre el espectrograma, a lo largo del tiempo y de la
     * frecuencia (HPSS, Fitzgerald 2010), con máscara suave P²/(P²+H²). Streaming exacto en anillo de 17 tramas
     * (~348 KB fijos independientemente de la duración, en vez de ~4 MB/s) y empaquetado estéreo L+R en una sola FFT.
     */
    fun percussiveStereo(stereo: FloatArray, sr: Int): FloatArray {
        val frames = stereo.size / 2
        val n = if (sr > 32_000) 2048 else 1024
        val hop = n / 4
        val bins = n / 2 + 1
        if (frames < n * 2) return FloatArray(stereo.size)
        val pad = n / 2
        val count = (frames + 2 * pad - n) / hop + 1
        val win = DoubleArray(n) { 0.5 - 0.5 * cos(2.0 * PI * it / n) }
        val winSq = FloatArray(n) { (win[it] * win[it]).toFloat() }
        val half = 8
        val ringCap = 2 * half + 1 // 17 tramas

        fun quickSelectMedian(a: FloatArray, len: Int): Float {
            val k = len ushr 1
            var lo = 0
            var hi = len - 1
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                // Mediana de 3 para pivote estable sin degradación en secuencias ordenadas.
                if (a[mid] < a[lo]) { val t = a[lo]; a[lo] = a[mid]; a[mid] = t }
                if (a[hi] < a[lo]) { val t = a[lo]; a[lo] = a[hi]; a[hi] = t }
                if (a[mid] < a[hi]) { val t = a[mid]; a[mid] = a[hi]; a[hi] = t }
                val pivot = a[hi]
                var i = lo
                for (j in lo until hi) {
                    if (a[j] <= pivot) {
                        val t = a[i]; a[i] = a[j]; a[j] = t
                        i++
                    }
                }
                val t = a[i]; a[i] = a[hi]; a[hi] = t
                if (i == k) return a[k]
                if (i < k) lo = i + 1 else hi = i - 1
            }
            return a[k]
        }

        fun runRange(tFrom: Int, tTo: Int, outBuf: FloatArray, normBuf: FloatArray, outFrameOrigin: Int) {
            val fft = Radix2Fft(n)
            val reL = FloatArray(ringCap * bins)
            val imL = FloatArray(ringCap * bins)
            val reR = FloatArray(ringCap * bins)
            val imR = FloatArray(ringCap * bins)
            val mag = FloatArray(ringCap * bins)
            val bufRe = DoubleArray(n)
            val bufIm = DoubleArray(n)
            val tmp = FloatArray(ringCap)
            val halfN = n / 2
            val outFrames = normBuf.size

            fun pushAnalysisFrame(t: Int) {
                val slot = t % ringCap
                val slotBase = slot * bins
                val fStart = t * hop - pad
                if (fStart >= 0 && fStart + n <= frames) {
                    for (i in 0 until n) {
                        val w = win[i]
                        val s = (fStart + i) * 2
                        bufRe[i] = stereo[s] * w
                        bufIm[i] = stereo[s + 1] * w
                    }
                } else {
                    for (i in 0 until n) {
                        val k = fStart + i
                        val w = win[i]
                        if (k in 0 until frames) {
                            val s = k * 2
                            bufRe[i] = stereo[s] * w
                            bufIm[i] = stereo[s + 1] * w
                        } else {
                            bufRe[i] = 0.0
                            bufIm[i] = 0.0
                        }
                    }
                }
                fft.transform(bufRe, bufIm)
                val l0 = bufRe[0].toFloat(); val r0 = bufIm[0].toFloat()
                reL[slotBase] = l0; imL[slotBase] = 0f; reR[slotBase] = r0; imR[slotBase] = 0f
                mag[slotBase] = abs(0.5f * (l0 + r0))
                val lNyq = bufRe[halfN].toFloat(); val rNyq = bufIm[halfN].toFloat()
                reL[slotBase + halfN] = lNyq; imL[slotBase + halfN] = 0f
                reR[slotBase + halfN] = rNyq; imR[slotBase + halfN] = 0f
                mag[slotBase + halfN] = abs(0.5f * (lNyq + rNyq))
                for (b in 1 until halfN) {
                    val m = n - b
                    val ar = bufRe[b]; val ai = bufIm[b]
                    val br = bufRe[m]; val bi = bufIm[m]
                    val lr = (0.5 * (ar + br)).toFloat()
                    val li = (0.5 * (ai - bi)).toFloat()
                    val rr = (0.5 * (ai + bi)).toFloat()
                    val ri = (0.5 * (br - ar)).toFloat()
                    val idx = slotBase + b
                    reL[idx] = lr; imL[idx] = li; reR[idx] = rr; imR[idx] = ri
                    val mr = 0.5f * (lr + rr); val mi = 0.5f * (li + ri)
                    mag[idx] = sqrt(mr * mr + mi * mi)
                }
            }

            fun emitSynthesisFrame(t: Int) {
                val slot = t % ringCap
                val slotBase = slot * bins
                val tLo = max(0, t - half)
                val tHi = min(count - 1, t + half)
                val lenT = tHi - tLo + 1
                // Precalcular offsets de slots en la ventana temporal (evita módulo por bin).
                for (b in 0 until bins) {
                    var k = 0
                    var u = tLo
                    while (u <= tHi) {
                        tmp[k++] = mag[(u % ringCap) * bins + b]
                        u++
                    }
                    val h = quickSelectMedian(tmp, lenT)
                    val bLo = max(0, b - half)
                    val bHi = min(bins - 1, b + half)
                    val lenF = bHi - bLo + 1
                    System.arraycopy(mag, slotBase + bLo, tmp, 0, lenF)
                    val p = quickSelectMedian(tmp, lenF)
                    val p2 = p * p
                    val h2 = h * h
                    val mask = if (p2 + h2 > 1e-20f) p2 / (p2 + h2) else 0f
                    val idx = slotBase + b
                    if (b == 0) {
                        bufRe[0] = (reL[idx] * mask).toDouble()
                        bufIm[0] = (reR[idx] * mask).toDouble()
                    } else if (b == halfN) {
                        bufRe[halfN] = (reL[idx] * mask).toDouble()
                        bufIm[halfN] = (reR[idx] * mask).toDouble()
                    } else {
                        val lr = (reL[idx] * mask).toDouble()
                        val li = (imL[idx] * mask).toDouble()
                        val rr = (reR[idx] * mask).toDouble()
                        val ri = (imR[idx] * mask).toDouble()
                        bufRe[b] = lr - ri
                        bufIm[b] = li + rr
                        val m = n - b
                        bufRe[m] = lr + ri
                        bufIm[m] = rr - li
                    }
                }
                fft.transform(bufRe, bufIm, inverse = true)
                val fStart = t * hop - pad
                for (i in 0 until n) {
                    val k = fStart + i
                    if (k in 0 until frames) {
                        val local = k - outFrameOrigin
                        if (local in 0 until outFrames) {
                            val w = win[i]
                            val dst = local * 2
                            outBuf[dst] += (bufRe[i] * w).toFloat()
                            outBuf[dst + 1] += (bufIm[i] * w).toFloat()
                            normBuf[local] += winSq[i]
                        }
                    }
                }
            }

            val primeStart = max(0, tFrom - half)
            val primeEnd = min(count - 1, tFrom + half)
            for (t in primeStart..primeEnd) pushAnalysisFrame(t)
            for (t in tFrom until tTo) {
                val nextIn = t + half
                if (nextIn in (primeEnd + 1) until count) pushAnalysisFrame(nextIn)
                emitSynthesisFrame(t)
            }
        }

        val out = FloatArray(stereo.size)
        val norm = FloatArray(frames)
        val workers = if (count >= 128) min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)) else 1
        if (workers <= 1) {
            runRange(0, count, out, norm, 0)
        } else {
            class Part(val frameFrom: Int, val partOut: FloatArray, val partNorm: FloatArray)
            val pool = pool.value
            val tasks = ArrayList<java.util.concurrent.ForkJoinTask<Part>>(workers)
            for (w in 0 until workers) {
                val tFrom = (w * count) / workers
                val tTo = ((w + 1) * count) / workers
                val fFrom = max(0, tFrom * hop - pad)
                val fTo = min(frames, (tTo - 1) * hop - pad + n)
                val len = max(0, fTo - fFrom)
                tasks += pool.submit<Part> {
                    val pOut = FloatArray(len * 2)
                    val pNorm = FloatArray(len)
                    if (tFrom < tTo && len > 0) runRange(tFrom, tTo, pOut, pNorm, fFrom)
                    Part(fFrom, pOut, pNorm)
                }
            }
            for (task in tasks) {
                val p = task.join()
                val base = p.frameFrom
                val pOut = p.partOut
                val pNorm = p.partNorm
                for (i in pNorm.indices) {
                    val g = base + i
                    out[g * 2] += pOut[i * 2]
                    out[g * 2 + 1] += pOut[i * 2 + 1]
                    norm[g] += pNorm[i]
                }
            }
        }
        for (i in 0 until frames) {
            val inv = 1f / max(norm[i], 1e-6f)
            out[i * 2] *= inv
            out[i * 2 + 1] *= inv
        }
        return out
    }

    /** Extrae un segmento estéreo desde [stereo] en `[startSample .. startSample + lengthSamples]` con fade corto opcional de borde. */
    fun sliceStereo(stereo: FloatArray, startFrame: Int, lengthFrames: Int): FloatArray {
        val totalFrames = stereo.size / 2
        val safeLen = max(0, lengthFrames)
        val out = FloatArray(safeLen * 2)
        if (safeLen == 0 || totalFrames == 0) return out
        val srcFrom = max(0, startFrame)
        val dstOffset = max(0, -startFrame)
        val copyFrames = min(safeLen - dstOffset, totalFrames - srcFrom)
        if (copyFrames > 0) {
            System.arraycopy(stereo, srcFrom * 2, out, dstOffset * 2, copyFrames * 2)
        }
        return out
    }

    /** Convierte estéreo interleaved a mono promedio. */
    fun stereoToMono(stereo: FloatArray): FloatArray {
        val n = stereo.size / 2
        return FloatArray(n) { i -> 0.5f * (stereo[i * 2] + stereo[i * 2 + 1]) }
    }

    private const val RESAMPLE_HALF_TAPS = 16
    private const val RESAMPLE_TAPS = RESAMPLE_HALF_TAPS * 2
    private const val RESAMPLE_PHASES = 512
    private val resampleKernelCache = ConcurrentHashMap<Long, FloatArray>()

    private fun resampleKernels(fromSr: Int, toSr: Int): FloatArray {
        val key = (fromSr.toLong() shl 32) or (toSr.toLong() and 0xFFFF_FFFFL)
        resampleKernelCache[key]?.let { return it }
        val cutoff = min(1.0, toSr.toDouble() / fromSr.toDouble()) * 0.96
        val table = FloatArray((RESAMPLE_PHASES + 1) * RESAMPLE_TAPS)
        val tmp = DoubleArray(RESAMPLE_TAPS)
        for (p in 0..RESAMPLE_PHASES) {
            val frac = p.toDouble() / RESAMPLE_PHASES
            var sum = 0.0
            for (t in 0 until RESAMPLE_TAPS) {
                val k = t - (RESAMPLE_HALF_TAPS - 1)
                val d = k - frac
                val u = (d + RESAMPLE_HALF_TAPS) / (2.0 * RESAMPLE_HALF_TAPS)
                val w = if (u <= 0.0 || u >= 1.0) 0.0 else {
                    0.42 - 0.5 * cos(2.0 * PI * u) + 0.08 * cos(4.0 * PI * u)
                }
                val arg = cutoff * d
                val sinc = if (abs(arg) < 1e-12) 1.0 else sin(PI * arg) / (PI * arg)
                val v = sinc * w
                tmp[t] = v
                sum += v
            }
            val invSum = if (abs(sum) > 1e-12) 1.0 / sum else 1.0
            val off = p * RESAMPLE_TAPS
            for (t in 0 until RESAMPLE_TAPS) table[off + t] = (tmp[t] * invSum).toFloat()
        }
        if (resampleKernelCache.size < 16) resampleKernelCache[key] = table
        return table
    }

    /** Remuestrea estéreo interleaved con filtro sinc enventanado Blackman polifase de fase cero (32 taps). */
    fun resampleStereo(stereo: FloatArray, fromSr: Int, toSr: Int): FloatArray {
        val inFrames = stereo.size / 2
        if (fromSr <= 0 || toSr <= 0 || fromSr == toSr || inFrames == 0) return stereo
        val outFrames = ((inFrames.toDouble() * toSr) / fromSr).roundToInt().coerceAtLeast(1)
        val out = FloatArray(outFrames * 2)
        if (inFrames == 1) {
            val l = stereo[0]
            val r = stereo[1]
            for (i in 0 until outFrames) {
                out[i * 2] = l
                out[i * 2 + 1] = r
            }
            return out
        }
        val kernels = resampleKernels(fromSr, toSr)
        val ratio = fromSr.toDouble() / toSr.toDouble()
        fun runResampleRange(from: Int, to: Int) {
            for (i in from until to) {
                val pos = i * ratio
                val idx = pos.toInt().coerceIn(0, inFrames - 1)
                val frac = (pos - idx).coerceIn(0.0, 1.0)
                val phase = (frac * RESAMPLE_PHASES + 0.5).toInt().coerceIn(0, RESAMPLE_PHASES)
                val kOff = phase * RESAMPLE_TAPS
                val base = idx - (RESAMPLE_HALF_TAPS - 1)
                var accL = 0f
                var accR = 0f
                if (base >= 0 && base + RESAMPLE_TAPS <= inFrames) {
                    var s = base * 2
                    for (t in 0 until RESAMPLE_TAPS) {
                        val c = kernels[kOff + t]
                        accL += stereo[s] * c
                        accR += stereo[s + 1] * c
                        s += 2
                    }
                } else {
                    for (t in 0 until RESAMPLE_TAPS) {
                        val j = (base + t).coerceIn(0, inFrames - 1) * 2
                        val c = kernels[kOff + t]
                        accL += stereo[j] * c
                        accR += stereo[j + 1] * c
                    }
                }
                out[i * 2] = accL
                out[i * 2 + 1] = accR
            }
        }
        val workers = if (outFrames >= 65_536) min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(1)) else 1
        if (workers <= 1) {
            runResampleRange(0, outFrames)
        } else {
            val pool = pool.value
            val tasks = ArrayList<java.util.concurrent.ForkJoinTask<*>>(workers)
            for (w in 0 until workers) {
                val from = (w * outFrames) / workers
                val to = ((w + 1) * outFrames) / workers
                tasks += pool.submit { runResampleRange(from, to) }
            }
            for (t in tasks) t.join()
        }
        return out
    }
}
