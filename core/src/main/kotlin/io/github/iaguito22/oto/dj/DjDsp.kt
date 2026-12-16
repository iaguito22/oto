package io.github.iaguito22.oto.dj

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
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
    const val DJ_SAMPLE_RATE = 48_000

    fun dbToLin(db: Double): Double = 10.0.pow(db / 20.0)

    fun dbToLinF(db: Double): Float = 10.0.pow(db / 20.0).toFloat()

    fun linToDb(v: Double): Double = 20.0 * log10(max(v, 1e-9))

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

    /**
     * Seguro para los picos que se le escapan al limitador: lineal hasta [SOFT_CLIP_KNEE] y, por encima, curva suave que
     * nunca pasa de [SOFT_CLIP_MAX]. Antes era un `tanh` sobre TODO el audio: saturaba cada muestra del puente (≈2 % de
     * tercer armónico a media escala, ≈6 % cerca del techo) y la entrante sonaba peor hasta el relevo al archivo.
     */
    fun softClip(x: Float): Float = softClipAbove(x, SOFT_CLIP_KNEE, SOFT_CLIP_MAX)

    const val SOFT_CLIP_KNEE = 0.89f
    const val SOFT_CLIP_MAX = 0.995f

    fun hannWindow(n: Int): FloatArray = FloatArray(n) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / max(1, n)))).toFloat()
    }

    fun cosineWindow(n: Int): FloatArray = FloatArray(n) { i ->
        sin(PI * i / max(1, n)).toFloat()
    }

    /** Secciones biquad en forma directa II transpuesta (doble precisión en estado interno). */
    class Biquad(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double,
    ) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun reset() {
            z1 = 0.0
            z2 = 0.0
        }

        fun processSample(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        fun processInPlace(samples: DoubleArray, count: Int = samples.size) {
            for (i in 0 until count) {
                samples[i] = processSample(samples[i])
            }
        }

        companion object {
            private val INV_SQRT2 = 1.0 / sqrt(2.0)

            fun lowpass(cutoffHz: Double, sampleRate: Int, q: Double = INV_SQRT2): Biquad {
                val fc = cutoffHz.coerceIn(10.0, sampleRate * 0.45)
                val w0 = 2.0 * PI * fc / sampleRate
                val cosW = cos(w0)
                val alpha = sin(w0) / (2.0 * q)
                val a0 = 1.0 + alpha
                val b0 = (1.0 - cosW) * 0.5 / a0
                val b1 = (1.0 - cosW) / a0
                return Biquad(b0, b1, b0, (-2.0 * cosW) / a0, (1.0 - alpha) / a0)
            }

            fun highpass(cutoffHz: Double, sampleRate: Int, q: Double = INV_SQRT2): Biquad {
                val fc = cutoffHz.coerceIn(10.0, sampleRate * 0.45)
                val w0 = 2.0 * PI * fc / sampleRate
                val cosW = cos(w0)
                val alpha = sin(w0) / (2.0 * q)
                val a0 = 1.0 + alpha
                val b0 = (1.0 + cosW) * 0.5 / a0
                val b1 = -(1.0 + cosW) / a0
                return Biquad(b0, b1, b0, (-2.0 * cosW) / a0, (1.0 - alpha) / a0)
            }

            /** Pasa-todo de 2º orden para alinear fase en crossovers Linkwitz-Riley de 3 bandas. */
            fun allpass(cutoffHz: Double, sampleRate: Int, q: Double = INV_SQRT2): Biquad {
                val fc = cutoffHz.coerceIn(10.0, sampleRate * 0.45)
                val w0 = 2.0 * PI * fc / sampleRate
                val cosW = cos(w0)
                val alpha = sin(w0) / (2.0 * q)
                val a0 = 1.0 + alpha
                val b0 = (1.0 - alpha) / a0
                val b1 = (-2.0 * cosW) / a0
                return Biquad(b0, b1, 1.0, b1, b0)
            }

            /** Filtro peaking/bell para atenuar o realzar una banda concreta sin alterar graves ni agudos. */
            fun peaking(centerHz: Double, sampleRate: Int, gainDb: Double, q: Double = 0.85): Biquad {
                val fc = centerHz.coerceIn(20.0, sampleRate * 0.45)
                val a = Math.pow(10.0, gainDb / 40.0)
                val w0 = 2.0 * PI * fc / sampleRate
                val cosW = cos(w0)
                val alpha = sin(w0) / (2.0 * q)
                val b0 = 1.0 + alpha * a
                val b1 = -2.0 * cosW
                val b2 = 1.0 - alpha * a
                val a0 = 1.0 + alpha / a
                val a1 = -2.0 * cosW
                val a2 = 1.0 - alpha / a
                return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
            }
        }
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

    /**
     * Crossover Linkwitz-Riley de 4º orden (24 dB/oct) en 3 bandas con reconstrucción de magnitud plana
     * (`low + mid + high` conserva amplitud unitaria gracias al pasa-todo emparejado en la rama aguda).
     */
    fun lr4ThreeBandStereo(
        stereo: FloatArray,
        sampleRate: Int,
        lowHz: Double = 240.0,
        highHz: Double = 2800.0,
    ): ThreeBandStereo {
        val n = stereo.size
        val low = FloatArray(n)
        val mid = FloatArray(n)
        val high = FloatArray(n)
        for (ch in 0..1) {
            val splitLo1 = Biquad.lowpass(lowHz, sampleRate)
            val splitLo2 = Biquad.lowpass(lowHz, sampleRate)
            val splitMidHp1 = Biquad.highpass(lowHz, sampleRate)
            val splitMidHp2 = Biquad.highpass(lowHz, sampleRate)
            val splitBandLp1 = Biquad.lowpass(highHz, sampleRate)
            val splitBandLp2 = Biquad.lowpass(highHz, sampleRate)
            val splitHi1 = Biquad.highpass(highHz, sampleRate)
            val splitHi2 = Biquad.highpass(highHz, sampleRate)
            val apHigh = Biquad.allpass(lowHz, sampleRate)
            var idx = ch
            while (idx < n) {
                val x = stereo[idx].toDouble()
                val lm = splitBandLp2.processSample(splitBandLp1.processSample(x))
                val lo = splitLo2.processSample(splitLo1.processSample(lm))
                val md = splitMidHp2.processSample(splitMidHp1.processSample(lm))
                val hiRaw = splitHi2.processSample(splitHi1.processSample(x))
                val hi = apHigh.processSample(hiRaw)
                low[idx] = lo.toFloat()
                mid[idx] = md.toFloat()
                high[idx] = hi.toFloat()
                idx += 2
            }
        }
        return ThreeBandStereo(low, mid, high)
    }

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

    /**
     * Pasa-bajos FIR simétrico de fase lineal exacta (desfase nulo, ventana Blackman de 2049 taps) mediante convolución
     * overlap-add por FFT estéreo simultánea (re=L, im=R). Mantiene la alineación transitoria exacta del bombo.
     */
    fun linearPhaseLowpassStereo(
        stereo: FloatArray,
        sampleRate: Int,
        cutoffHz: Double,
    ): FloatArray {
        val frames = stereo.size / 2
        if (frames <= 0) return FloatArray(0)
        val taps = 2049
        val half = taps / 2
        val fftSize = 4096
        val blockLen = fftSize - taps + 1
        val fft = firFft4096
        val (hRe, hIm) = firLowpassSpectrum4096(sampleRate, cutoffHz)

        val out = FloatArray(frames * 2)
        val paddedLen = frames + 2 * half
        val xRe = DoubleArray(fftSize)
        val xIm = DoubleArray(fftSize)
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
            fft.transform(xRe, xIm, inverse = false)
            for (k in 0 until fftSize) {
                val xr = xRe[k]
                val xi = xIm[k]
                val hr = hRe[k]
                val hi = hIm[k]
                xRe[k] = xr * hr - xi * hi
                xIm[k] = xr * hi + xi * hr
            }
            fft.transform(xRe, xIm, inverse = true)
            for (t in 0 until fftSize) {
                val dst = base + t - 2 * half
                if (dst in 0 until frames) {
                    out[dst * 2] += xRe[t].toFloat()
                    out[dst * 2 + 1] += xIm[t].toFloat()
                }
            }
            base += blockLen
        }
        return out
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

    /** Descompone en 3 bandas LR4 una señal mono (para análisis espectral por compás). */
    fun lr4ThreeBandMono(
        mono: FloatArray,
        sampleRate: Int,
        lowHz: Double = 250.0,
        highHz: Double = 2500.0,
    ): ThreeBandStereo {
        val n = mono.size
        val low = FloatArray(n)
        val mid = FloatArray(n)
        val high = FloatArray(n)
        val splitLo1 = Biquad.lowpass(lowHz, sampleRate)
        val splitLo2 = Biquad.lowpass(lowHz, sampleRate)
        val splitMidHp1 = Biquad.highpass(lowHz, sampleRate)
        val splitMidHp2 = Biquad.highpass(lowHz, sampleRate)
        val splitBandLp1 = Biquad.lowpass(highHz, sampleRate)
        val splitBandLp2 = Biquad.lowpass(highHz, sampleRate)
        val splitHi1 = Biquad.highpass(highHz, sampleRate)
        val splitHi2 = Biquad.highpass(highHz, sampleRate)
        val apHigh = Biquad.allpass(lowHz, sampleRate)
        for (i in 0 until n) {
            val x = mono[i].toDouble()
            val lm = splitBandLp2.processSample(splitBandLp1.processSample(x))
            low[i] = splitLo2.processSample(splitLo1.processSample(lm)).toFloat()
            mid[i] = splitMidHp2.processSample(splitMidHp1.processSample(lm)).toFloat()
            high[i] = apHigh.processSample(splitHi2.processSample(splitHi1.processSample(x))).toFloat()
        }
        return ThreeBandStereo(low, mid, high)
    }

    /** Ponderación K oficial ITU-R BS.1770-4 parametrizada para cualquier frecuencia de muestreo. */
    class KWeightingFilter(sampleRate: Int) {
        private val stage1: Biquad
        private val stage2: Biquad

        init {
            // Etapa 1: estante de agudos (+4 dB sobre ~1.68 kHz).
            val f0 = 1681.974450955533
            val gainDb = 3.999843853973347
            val q1 = 0.7071752369554196
            val k1 = tan(PI * min(f0, sampleRate * 0.45) / sampleRate)
            val vh = 10.0.pow(gainDb / 20.0)
            val vb = vh.pow(0.4996667741545416)
            val a01 = 1.0 + k1 / q1 + k1 * k1
            stage1 = Biquad(
                b0 = (vh + vb * k1 / q1 + k1 * k1) / a01,
                b1 = 2.0 * (k1 * k1 - vh) / a01,
                b2 = (vh - vb * k1 / q1 + k1 * k1) / a01,
                a1 = 2.0 * (k1 * k1 - 1.0) / a01,
                a2 = (1.0 - k1 / q1 + k1 * k1) / a01,
            )

            // Etapa 2: pasa-altos RLB (~38.14 Hz).
            val f2 = 38.13547087602444
            val q2 = 0.5003270373238773
            val k2 = tan(PI * min(f2, sampleRate * 0.45) / sampleRate)
            val a02 = 1.0 + k2 / q2 + k2 * k2
            stage2 = Biquad(
                b0 = 1.0 / a02,
                b1 = -2.0 / a02,
                b2 = 1.0 / a02,
                a1 = 2.0 * (k2 * k2 - 1.0) / a02,
                a2 = (1.0 - k2 / q2 + k2 * k2) / a02,
            )
        }

        fun stepMono(sample: Double): Double =
            stage2.processSample(stage1.processSample(sample))

        fun processMono(mono: FloatArray): FloatArray {
            val out = FloatArray(mono.size)
            for (i in mono.indices) {
                out[i] = stage2.processSample(stage1.processSample(mono[i].toDouble())).toFloat()
            }
            return out
        }

        fun processStereoToMeanPower(stereo: FloatArray): DoubleArray {
            val frames = stereo.size / 2
            val s1L = KWeightingStagePair(stage1, stage2)
            val s1R = KWeightingStagePair(stage1Copy(), stage2Copy())
            val power = DoubleArray(frames)
            for (f in 0 until frames) {
                val l = s1L.step(stereo[f * 2].toDouble())
                val r = s1R.step(stereo[f * 2 + 1].toDouble())
                power[f] = l * l + r * r
            }
            return power
        }

        private fun stage1Copy(): Biquad = createStage1(1681.974450955533)

        private fun stage2Copy(): Biquad = createStage2()

        private val srRef = sampleRate
        private fun createStage1(f0: Double): Biquad {
            val gainDb = 3.999843853973347
            val q1 = 0.7071752369554196
            val k1 = tan(PI * min(f0, srRef * 0.45) / srRef)
            val vh = 10.0.pow(gainDb / 20.0)
            val vb = vh.pow(0.4996667741545416)
            val a01 = 1.0 + k1 / q1 + k1 * k1
            return Biquad(
                (vh + vb * k1 / q1 + k1 * k1) / a01,
                2.0 * (k1 * k1 - vh) / a01,
                (vh - vb * k1 / q1 + k1 * k1) / a01,
                2.0 * (k1 * k1 - 1.0) / a01,
                (1.0 - k1 / q1 + k1 * k1) / a01,
            )
        }

        private fun createStage2(): Biquad {
            val f2 = 38.13547087602444
            val q2 = 0.5003270373238773
            val k2 = tan(PI * min(f2, srRef * 0.45) / srRef)
            val a02 = 1.0 + k2 / q2 + k2 * k2
            return Biquad(1.0 / a02, -2.0 / a02, 1.0 / a02, 2.0 * (k2 * k2 - 1.0) / a02, (1.0 - k2 / q2 + k2 * k2) / a02)
        }

        private class KWeightingStagePair(private val s1: Biquad, private val s2: Biquad) {
            fun step(x: Double): Double = s2.processSample(s1.processSample(x))
        }
    }

    /** LUFS integrado (ITU-R BS.1770-4 con puerta de -70 LKFS y puerta relativa de -10 LU). */
    fun integratedLufsMono(mono: FloatArray, sampleRate: Int): Double {
        val n = mono.size
        if (n == 0) return -70.0
        val kw = KWeightingFilter(sampleRate)
        val blockSamples = max(1, (0.40 * sampleRate).roundToInt())
        val stepSamples = max(1, (0.10 * sampleRate).roundToInt())
        if (n <= blockSamples) {
            var sumSq = 0.0
            for (i in 0 until n) {
                val v = kw.stepMono(mono[i].toDouble())
                sumSq += v * v
            }
            val meanSq = sumSq / n
            return if (meanSq <= 1e-12) -70.0 else (-0.691 + 10.0 * log10(meanSq)).coerceIn(-70.0, 6.0)
        }
        // Acumula energía en sub-bloques de 100 ms (~14 KB para 3 min en vez de ~103 MB de arrays temporales).
        val numBlocks = (n - blockSamples) / stepSamples + 1
        val blocks = DoubleArray(numBlocks)
        var blockCount = 0
        val gatedAbsThreshold = 10.0.pow((-70.0 + 0.691) / 10.0)
        val invBlock = 1.0 / blockSamples
        if (blockSamples == stepSamples * 4) {
            val subCount = n / stepSamples
            val sub = DoubleArray(subCount)
            var idx = 0
            for (s in 0 until subCount) {
                var acc = 0.0
                val end = idx + stepSamples
                while (idx < end) {
                    val v = kw.stepMono(mono[idx++].toDouble())
                    acc += v * v
                }
                sub[s] = acc
            }
            for (b in 0 until numBlocks) {
                val ms = (sub[b] + sub[b + 1] + sub[b + 2] + sub[b + 3]) * invBlock
                if (ms > gatedAbsThreshold) blocks[blockCount++] = ms
            }
        } else {
            val ring = DoubleArray(blockSamples)
            var ringPos = 0
            var winSum = 0.0
            var nextEnd = blockSamples - 1
            for (i in 0 until n) {
                val v = kw.stepMono(mono[i].toDouble())
                val p = v * v
                if (i >= blockSamples) winSum -= ring[ringPos]
                ring[ringPos] = p
                winSum += p
                ringPos++
                if (ringPos == blockSamples) ringPos = 0
                if (i == nextEnd) {
                    val ms = winSum * invBlock
                    if (ms > gatedAbsThreshold) blocks[blockCount++] = ms
                    nextEnd += stepSamples
                }
            }
        }
        return finishLufsGating(blocks, blockCount)
    }

    /** LUFS integrado sobre PCM estéreo interleaved a [sampleRate]. */
    fun integratedLufsStereo(stereo: FloatArray, sampleRate: Int): Double {
        val frames = stereo.size / 2
        if (frames == 0) return -70.0
        val kwL = KWeightingFilter(sampleRate)
        val kwR = KWeightingFilter(sampleRate)
        val blockFrames = max(1, (0.40 * sampleRate).roundToInt())
        val stepFrames = max(1, (0.10 * sampleRate).roundToInt())
        if (frames <= blockFrames) {
            var sum = 0.0
            for (f in 0 until frames) {
                val l = kwL.stepMono(stereo[f * 2].toDouble())
                val r = kwR.stepMono(stereo[f * 2 + 1].toDouble())
                sum += l * l + r * r
            }
            val ms = sum / frames
            return if (ms <= 1e-12) -70.0 else (-0.691 + 10.0 * log10(ms)).coerceIn(-70.0, 6.0)
        }
        val numBlocks = (frames - blockFrames) / stepFrames + 1
        val blocks = DoubleArray(numBlocks)
        var blockCount = 0
        val absGate = 10.0.pow((-70.0 + 0.691) / 10.0)
        val invBlock = 1.0 / blockFrames
        if (blockFrames == stepFrames * 4) {
            val subCount = frames / stepFrames
            val sub = DoubleArray(subCount)
            var f = 0
            for (s in 0 until subCount) {
                var acc = 0.0
                val end = f + stepFrames
                while (f < end) {
                    val l = kwL.stepMono(stereo[f * 2].toDouble())
                    val r = kwR.stepMono(stereo[f * 2 + 1].toDouble())
                    acc += l * l + r * r
                    f++
                }
                sub[s] = acc
            }
            for (b in 0 until numBlocks) {
                val ms = (sub[b] + sub[b + 1] + sub[b + 2] + sub[b + 3]) * invBlock
                if (ms > absGate) blocks[blockCount++] = ms
            }
        } else {
            val ring = DoubleArray(blockFrames)
            var ringPos = 0
            var winSum = 0.0
            var nextEnd = blockFrames - 1
            for (f in 0 until frames) {
                val l = kwL.stepMono(stereo[f * 2].toDouble())
                val r = kwR.stepMono(stereo[f * 2 + 1].toDouble())
                val p = l * l + r * r
                if (f >= blockFrames) winSum -= ring[ringPos]
                ring[ringPos] = p
                winSum += p
                ringPos++
                if (ringPos == blockFrames) ringPos = 0
                if (f == nextEnd) {
                    val ms = winSum * invBlock
                    if (ms > absGate) blocks[blockCount++] = ms
                    nextEnd += stepFrames
                }
            }
        }
        return finishLufsGating(blocks, blockCount)
    }

    private fun finishLufsGating(blocks: DoubleArray, count: Int): Double {
        if (count == 0) return -70.0
        var sumAbs = 0.0
        for (i in 0 until count) sumAbs += blocks[i]
        val avgAbs = sumAbs / count
        val relGate = avgAbs * 0.1 // -10 LU
        var sumRel = 0.0
        var relCount = 0
        for (i in 0 until count) {
            val v = blocks[i]
            if (v >= relGate) {
                sumRel += v
                relCount++
            }
        }
        val finalMs = (if (relCount > 0) sumRel / relCount else avgAbs).coerceAtLeast(1e-12)
        return (-0.691 + 10.0 * log10(finalMs)).coerceIn(-70.0, 6.0)
    }

    /**
     * FFT radix-2 iterativa de Cooley-Tukey (sin asignaciones dentro de la transformada).
     */
    class Radix2Fft(val size: Int) {
        init {
            require(size > 1 && (size and (size - 1)) == 0) { "FFT size must be power of 2, was $size" }
        }

        private val bitRev = IntArray(size)
        private val cosTable = DoubleArray(size / 2)
        private val sinTable = DoubleArray(size / 2)
        private val halfSize = size / 2
        private val halfBitRev = IntArray(halfSize)
        val re = DoubleArray(size)
        val im = DoubleArray(size)

        init {
            val bits = Integer.numberOfTrailingZeros(size)
            for (i in 0 until size) {
                bitRev[i] = Integer.reverse(i) ushr (32 - bits)
            }
            if (bits > 1) {
                val hBits = bits - 1
                for (i in 0 until halfSize) {
                    halfBitRev[i] = Integer.reverse(i) ushr (32 - hBits)
                }
            }
            for (k in 0 until halfSize) {
                val angle = -2.0 * PI * k / size
                cosTable[k] = cos(angle)
                sinTable[k] = sin(angle)
            }
        }

        /**
         * Calcula el espectro de magnitud en `outMag[0 .. size/2]` mediante Real-FFT de tamaño `size/2`
         * (empaquetado par/impar → exactamente el mismo espectro con la mitad de operaciones FFT).
         */
        fun magnitudeSpectrum(windowedFrame: DoubleArray, outMag: DoubleArray) {
            val m = halfSize
            val bins = min(outMag.size, m + 1)
            if (m < 2) {
                val x0 = if (windowedFrame.isNotEmpty()) windowedFrame[0] else 0.0
                val x1 = if (windowedFrame.size > 1) windowedFrame[1] else 0.0
                if (bins > 0) outMag[0] = abs(x0 + x1)
                if (bins > 1) outMag[1] = abs(x0 - x1)
                return
            }
            val wLen = windowedFrame.size
            for (i in 0 until m) {
                val j = halfBitRev[i] shl 1
                re[i] = if (j < wLen) windowedFrame[j] else 0.0
                im[i] = if (j + 1 < wLen) windowedFrame[j + 1] else 0.0
            }
            // Etapa 1 (step=1, c=1, s=0) sin multiplicaciones trigonométricas.
            var i = 0
            while (i < m) {
                val r0 = re[i]; val i0 = im[i]
                val r1 = re[i + 1]; val i1 = im[i + 1]
                re[i] = r0 + r1; im[i] = i0 + i1
                re[i + 1] = r0 - r1; im[i + 1] = i0 - i1
                i += 2
            }
            var step = 2
            while (step < m) {
                val phaseStep = m / step // twiddles de tamaño m dentro de cosTable/sinTable de tamaño 2m (paso doble)
                i = 0
                while (i < m) {
                    var tabIdx = 0
                    for (j in 0 until step) {
                        val c = cosTable[tabIdx]
                        val s = sinTable[tabIdx]
                        val k = i + j + step
                        val tRe = re[k] * c - im[k] * s
                        val tIm = re[k] * s + im[k] * c
                        re[k] = re[i + j] - tRe
                        im[k] = im[i + j] - tIm
                        re[i + j] += tRe
                        im[i + j] += tIm
                        tabIdx += phaseStep
                    }
                    i += step shl 1
                }
                step = step shl 1
            }
            if (bins > 0) outMag[0] = abs(re[0] + im[0])
            if (bins > m) outMag[m] = abs(re[0] - im[0])
            val maxK = min(bins - 1, m - 1)
            for (k in 1..maxK) {
                val mk = m - k
                val zrK = re[k]; val ziK = im[k]
                val zrM = re[mk]; val ziM = im[mk]
                val er = 0.5 * (zrK + zrM)
                val ei = 0.5 * (ziK - ziM)
                val or = 0.5 * (ziK + ziM)
                val oi = 0.5 * (zrM - zrK)
                val c = cosTable[k]
                val s = sinTable[k]
                val xr = er + (or * c - oi * s)
                val xi = ei + (or * s + oi * c)
                outMag[k] = sqrt(xr * xr + xi * xi)
            }
        }

        /** Transformada discreta compleja in-place (`inverse = true` aplica IFFT normalizada por `1/size`). */
        fun transform(reBuf: DoubleArray, imBuf: DoubleArray, inverse: Boolean = false) {
            for (i in 0 until size) {
                val j = bitRev[i]
                if (i < j) {
                    val tr = reBuf[i]; reBuf[i] = reBuf[j]; reBuf[j] = tr
                    val ti = imBuf[i]; imBuf[i] = imBuf[j]; imBuf[j] = ti
                }
            }
            // Etapa 1 (half=1): c=1, s=0.
            var i = 0
            while (i < size) {
                val r0 = reBuf[i]; val i0 = imBuf[i]
                val r1 = reBuf[i + 1]; val i1 = imBuf[i + 1]
                reBuf[i] = r0 + r1; imBuf[i] = i0 + i1
                reBuf[i + 1] = r0 - r1; imBuf[i + 1] = i0 - i1
                i += 2
            }
            val sign = if (inverse) -1.0 else 1.0
            var curHalf = 2
            while (curHalf < size) {
                val phaseStep = halfSize / curHalf
                i = 0
                while (i < size) {
                    var tabIdx = 0
                    for (j in 0 until curHalf) {
                        val c = cosTable[tabIdx]
                        val s = sinTable[tabIdx] * sign
                        val k = i + j + curHalf
                        val tRe = reBuf[k] * c - imBuf[k] * s
                        val tIm = reBuf[k] * s + imBuf[k] * c
                        reBuf[k] = reBuf[i + j] - tRe
                        imBuf[k] = imBuf[i + j] - tIm
                        reBuf[i + j] += tRe
                        imBuf[i + j] += tIm
                        tabIdx += phaseStep
                    }
                    i += curHalf shl 1
                }
                curHalf = curHalf shl 1
            }
            if (inverse) {
                val invN = 1.0 / size
                for (k in 0 until size) {
                    reBuf[k] *= invN
                    imBuf[k] *= invN
                }
            }
        }
    }

    /**
     * FFT mixta radix-3 + radix-2 (soporta potencias de 2 y tamaños `3 * 2^k` como 6144 para MDX-Net).
     */
    class MixedRadixFft(val size: Int) {
        private val isPow2 = size > 1 && (size and (size - 1)) == 0
        private val m = if (isPow2) 0 else size / 3
        private val pow2Fft = if (isPow2) Radix2Fft(size) else null
        private val subFft = if (!isPow2) {
            require(size > 3 && size % 3 == 0 && (m and (m - 1)) == 0) {
                "MixedRadixFft size must be 2^k or 3 * 2^k, was $size"
            }
            Radix2Fft(m)
        } else null

        private val tw1Cos = DoubleArray(m) { j -> cos(2.0 * PI * j / size) }
        private val tw1Sin = DoubleArray(m) { j -> sin(2.0 * PI * j / size) }
        private val tw2Cos = DoubleArray(m) { j -> cos(4.0 * PI * j / size) }
        private val tw2Sin = DoubleArray(m) { j -> sin(4.0 * PI * j / size) }

        private val re0 = DoubleArray(m)
        private val im0 = DoubleArray(m)
        private val re1 = DoubleArray(m)
        private val im1 = DoubleArray(m)
        private val re2 = DoubleArray(m)
        private val im2 = DoubleArray(m)

        fun transform(reBuf: DoubleArray, imBuf: DoubleArray, inverse: Boolean = false) {
            pow2Fft?.let {
                it.transform(reBuf, imBuf, inverse)
                return
            }
            val sub = subFft!!
            for (p in 0 until m) {
                val idx = p * 3
                re0[p] = reBuf[idx]; im0[p] = imBuf[idx]
                re1[p] = reBuf[idx + 1]; im1[p] = imBuf[idx + 1]
                re2[p] = reBuf[idx + 2]; im2[p] = imBuf[idx + 2]
            }
            sub.transform(re0, im0, inverse)
            sub.transform(re1, im1, inverse)
            sub.transform(re2, im2, inverse)

            val sinSign = if (inverse) 1.0 else -1.0
            val s3 = sinSign * sqrt(3.0) * 0.5
            val scale = if (inverse) 1.0 / 3.0 else 1.0
            val m2 = m * 2
            for (j in 0 until m) {
                val c1 = tw1Cos[j]; val si1 = tw1Sin[j] * sinSign
                val c2 = tw2Cos[j]; val si2 = tw2Sin[j] * sinSign
                val a0Re = re0[j]; val a0Im = im0[j]
                val t1Re = re1[j] * c1 - im1[j] * si1
                val t1Im = re1[j] * si1 + im1[j] * c1
                val t2Re = re2[j] * c2 - im2[j] * si2
                val t2Im = re2[j] * si2 + im2[j] * c2
                val sum12Re = t1Re + t2Re
                val sum12Im = t1Im + t2Im
                val diff12Re = t1Re - t2Re
                val diff12Im = t1Im - t2Im
                reBuf[j] = (a0Re + sum12Re) * scale
                imBuf[j] = (a0Im + sum12Im) * scale
                reBuf[m + j] = (a0Re - 0.5 * sum12Re - s3 * diff12Im) * scale
                imBuf[m + j] = (a0Im - 0.5 * sum12Im + s3 * diff12Re) * scale
                reBuf[m2 + j] = (a0Re - 0.5 * sum12Re + s3 * diff12Im) * scale
                imBuf[m2 + j] = (a0Im - 0.5 * sum12Im - s3 * diff12Re) * scale
            }
        }
    }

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

    /**
     * Estiramiento temporal estéreo sin cambio de tono (WSOLA 50 % COLA exacto con ventana Hann de 46 ms).
     * [speedCurve] define el ritmo instantáneo (>1 acelera la fuente -> salida más corta; <1 ralentiza -> salida más larga).
     */
    fun timeStretchStereo(
        stereo: FloatArray,
        sampleRate: Int,
        speedCurve: FloatArray,
    ): FloatArray {
        val srcFrames = stereo.size / 2
        if (srcFrames == 0 || speedCurve.isEmpty()) return FloatArray(0)

        var maxDev = 0f
        for (r in speedCurve) maxDev = max(maxDev, abs(r - 1f))
        if (maxDev <= DjTempoMatch.STRETCH_EPS.toFloat()) return stereo.copyOf()

        val mono = FloatArray(srcFrames) { f -> 0.5f * (stereo[f * 2] + stereo[f * 2 + 1]) }
        val plan = computeWsolaPlan(mono, sampleRate, speedCurve)
        val win = plan.win
        val hopOut = plan.hopOut
        val outFrames = plan.outFrames
        val window = hannWindow(win)
        val out = FloatArray(outFrames * 2)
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
                out[oIdx] += stereo[sIdx] * w
                out[oIdx + 1] += stereo[sIdx + 1] * w
                norm[outPos + n] += w
            }
        }

        for (i in 0 until outFrames) {
            val d = norm[i]
            if (d > 1e-5f) {
                val inv = 1f / d
                out[i * 2] *= inv
                out[i * 2 + 1] *= inv
            }
        }
        return out
    }

    /**
     * Estira a la vez la mezcla y sus stems (`vocals`, `instrumental`) usando UNA SOLA búsqueda WSOLA sobre `mix`:
     * todos los stems comparten exactamente los mismos saltos de grano, así que `vocals + instrumental == mix` se
     * mantiene en fase muestra a muestra y el relevo final a la pista seca nunca da saltos ni cortes.
     */
    fun timeStretchStemsStereo(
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
        val window = hannWindow(win)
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

    /**
     * Como [timeStretchStemsStereo] pero devuelve solo `(vocals, instrumental)` cuando la mezcla estirada no se usa,
     * evitando asignar y sintetizar `outMix` (−23 MB y −33 % síntesis WSOLA en Club largo).
     */
    fun timeStretchTwoStemsStereo(
        mixForSearch: FloatArray,
        vocals: FloatArray,
        instrumental: FloatArray,
        sampleRate: Int,
        speedCurve: FloatArray,
    ): Pair<FloatArray, FloatArray> {
        val srcFrames = minOf(mixForSearch.size, vocals.size, instrumental.size) / 2
        if (srcFrames == 0 || speedCurve.isEmpty()) return FloatArray(0) to FloatArray(0)
        var maxDev = 0f
        for (r in speedCurve) maxDev = max(maxDev, abs(r - 1f))
        if (maxDev <= DjTempoMatch.STRETCH_EPS.toFloat()) {
            return vocals.copyOf(srcFrames * 2) to instrumental.copyOf(srcFrames * 2)
        }
        val mono = FloatArray(srcFrames) { f -> 0.5f * (mixForSearch[f * 2] + mixForSearch[f * 2 + 1]) }
        val plan = computeWsolaPlan(mono, sampleRate, speedCurve)
        val win = plan.win
        val hopOut = plan.hopOut
        val outFrames = plan.outFrames
        val window = hannWindow(win)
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
                outVoc[i * 2] *= inv; outVoc[i * 2 + 1] *= inv
                outInst[i * 2] *= inv; outInst[i * 2 + 1] *= inv
            }
        }
        return outVoc to outInst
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
     * Alineación fina de fase de bombos entre dos ventanas estéreo centradas en `anchorOut` y `anchorIn`
     * mediante correlación cruzada en banda `[45..160 Hz]`. Devuelve desplazamiento en ms dentro de `±maxShiftMs`.
     */
    fun kickCorrelationShiftMs(
        monoOut: FloatArray,
        monoIn: FloatArray,
        sampleRate: Int,
        anchorOutFrame: Int,
        anchorInFrame: Int,
        windowSec: Double = 2.5,
        maxShiftMs: Double = 90.0,
    ): Double {
        val halfWin = (0.5 * windowSec * sampleRate).roundToInt().coerceIn(sampleRate / 2, sampleRate * 4)
        val outStart = (anchorOutFrame - halfWin).coerceIn(0, max(0, monoOut.size - 1))
        val outEnd = (anchorOutFrame + halfWin).coerceIn(outStart, monoOut.size)
        val inStart = (anchorInFrame - halfWin).coerceIn(0, max(0, monoIn.size - 1))
        val inEnd = (anchorInFrame + halfWin).coerceIn(inStart, monoIn.size)
        if (outEnd - outStart < sampleRate / 2 || inEnd - inStart < sampleRate / 2) return 0.0

        val step = max(1, sampleRate / 500) // ~2 ms de paso de correlación sobre envolvente rectificada
        val filtOut = bandpassOrder4(monoOut.copyOfRange(outStart, outEnd), 45.0, 160.0, sampleRate)
        val filtIn = bandpassOrder4(monoIn.copyOfRange(inStart, inEnd), 45.0, 160.0, sampleRate)

        val envOut = FloatArray(filtOut.size / step) { i ->
            var s = 0f
            val base = i * step
            for (k in 0 until step) s += abs(filtOut[base + k])
            s / step
        }
        val envIn = FloatArray(filtIn.size / step) { i ->
            var s = 0f
            val base = i * step
            for (k in 0 until step) s += abs(filtIn[base + k])
            s / step
        }
        val len = min(envOut.size, envIn.size)
        if (len < 50) return 0.0
        val maxShiftBins = (maxShiftMs / (step * 1000.0 / sampleRate)).roundToInt().coerceIn(1, len / 4)

        var bestLag = 0
        var bestCorr = Double.NEGATIVE_INFINITY
        for (lag in -maxShiftBins..maxShiftBins) {
            var num = 0.0
            var eA = 0.0
            var eB = 0.0
            val lo = max(0, -lag)
            val hi = min(len, len - lag)
            for (i in lo until hi) {
                val a = envOut[i].toDouble()
                val b = envIn[i + lag].toDouble()
                num += a * b
                eA += a * a
                eB += b * b
            }
            val c = num / (sqrt(eA * eB) + 1e-8) - 0.0005 * abs(lag)
            if (c > bestCorr) {
                bestCorr = c
                bestLag = lag
            }
        }
        return bestLag * (step * 1000.0 / sampleRate)
    }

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
     * [outSpeed]: velocidad de A por frame desde [outStartFrame] (la curva que recibe [timeStretchStereo]) cuando A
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
    ): Pair<Double, Double> {
        val step = max(1, sampleRate / 1000) // ~1 ms por paso
        val r = ratio.coerceIn(0.75, 1.35)
        val minShiftBins = ((minShiftMs / 1000.0) * sampleRate / step).roundToInt()
        val maxShiftBins = ((maxShiftMs / 1000.0) * sampleRate / step).roundToInt().coerceAtLeast(minShiftBins)
        val winBins = ((windowSec * sampleRate) / step).roundToInt().coerceAtLeast(50)
        val margin = (0.25 * sampleRate).roundToInt()

        val outFrom = (outStartFrame - margin).coerceAtLeast(0)
        val outTo = min(monoOut.size, outStartFrame + winBins * step + margin)
        val needIn = (winBins * r).roundToInt() + max(0, maxShiftBins) + 2
        val inFrom = (inStartFrame + minShiftBins * step - margin).coerceAtLeast(0)
        val inTo = min(monoIn.size, inStartFrame + needIn * step + margin)
        if (outTo - outFrom < sampleRate || inTo - inFrom < sampleRate) return 0.0 to 0.0

        fun bandOnsetEnvelope(src: FloatArray, from: Int, to: Int, lowHz: Double, highHz: Double, halfWinSec: Double): FloatArray {
            val filt = bandpassOrder4(src.copyOfRange(from, to), lowHz, highHz, sampleRate)
            val bins = filt.size / step
            if (bins <= 1) return FloatArray(bins)
            // RMS deslizante (±halfWinSec): aplana la oscilación de la onda conservando el ataque al milisegundo.
            val prefixSq = DoubleArray(filt.size + 1)
            for (nIdx in filt.indices) {
                val v = filt[nIdx].toDouble()
                prefixSq[nIdx + 1] = prefixSq[nIdx] + v * v
            }
            val halfWin = max(step, ((halfWinSec * sampleRate)).roundToInt())
            val logRms = FloatArray(bins)
            for (i in 0 until bins) {
                val center = i * step + step / 2
                val wFrom = (center - halfWin).coerceAtLeast(0)
                val wTo = (center + halfWin).coerceAtMost(filt.size)
                val meanSq = (prefixSq[wTo] - prefixSq[wFrom]) / max(1, wTo - wFrom)
                logRms[i] = kotlin.math.ln(1e-4 + sqrt(meanSq)).toFloat()
            }
            val rawOnset = FloatArray(bins)
            for (i in 1 until bins) {
                rawOnset[i] = max(0f, logRms[i] - logRms[i - 1])
            }
            // Suavizado ligero (~7 ms simétrico) para absorber micro-variaciones del WSOLA manteniendo el ataque exacto del bombo.
            val smooth = FloatArray(bins)
            val weights = floatArrayOf(1f / 16f, 2f / 16f, 3f / 16f, 4f / 16f, 3f / 16f, 2f / 16f, 1f / 16f)
            for (i in 0 until bins) {
                var acc = 0f
                for (k in -3..3) {
                    acc += rawOnset[(i + k).coerceIn(0, bins - 1)] * weights[k + 3]
                }
                smooth[i] = acc
            }
            return smooth
        }
        // Ataques en cuatro bandas (bombo, cuerpo, chasquido y caja, platos), cada una frente a su percentil 99. En el
        // cuadre los graves de B no suenan hasta el cambio de graves: lo que se oye junto son los ataques, y el cuerpo
        // grave del bombo puede llegar 10–30 ms después de su chasquido (808 de ataque blando).
        fun beatOnsetEnvelope(src: FloatArray, from: Int, to: Int): FloatArray {
            var sum: FloatArray? = null
            for (band in ONSET_BANDS) {
                val e = bandOnsetEnvelope(src, from, to, band[0], band[1], band[2])
                if (e.isEmpty()) return e
                val sorted = e.copyOf().also { it.sort() }
                val scale = 1f / (sorted[((sorted.size - 1) * 0.99).roundToInt()] + 1e-9f)
                val acc = sum ?: FloatArray(e.size).also { sum = it }
                for (i in acc.indices) acc[i] += e[i] * scale
            }
            return sum ?: FloatArray(0)
        }
        val envOut = beatOnsetEnvelope(monoOut, outFrom, outTo)
        val envIn = beatOnsetEnvelope(monoIn, inFrom, inTo)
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
            var outFrames = 0.0
            var f = 0
            for (i in 0 until n) {
                bAt[i] = (outFrames * ratioB / step).roundToInt()
                repeat(step) {
                    outFrames += 1.0 / outSpeed[min(f, outSpeed.lastIndex)].toDouble().coerceIn(0.55, 1.85)
                    f++
                }
            }
        }

        fun evalLag(lag: Int, sampleStep: Int): Double {
            var sumA = 0.0
            var sumB = 0.0
            var cnt = 0
            var i = 0
            while (i < n) {
                val j = inBase + bAt[i] + lag
                if (j in 0 until envIn.size) {
                    sumA += envOut[outBase + i]
                    sumB += envIn[j]
                    cnt++
                }
                i += sampleStep
            }
            if (cnt < max(25, n / (2 * sampleStep))) return Double.NEGATIVE_INFINITY
            val meanA = sumA / cnt
            val meanB = sumB / cnt
            var num = 0.0
            var eA = 0.0
            var eB = 0.0
            i = 0
            while (i < n) {
                val j = inBase + bAt[i] + lag
                if (j in 0 until envIn.size) {
                    val a = envOut[outBase + i] - meanA
                    val b = envIn[j] - meanB
                    num += a * b
                    eA += a * a
                    eB += b * b
                }
                i += sampleStep
            }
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

    /**
     * Separa [stereo] en lo que golpea (batería) y lo que se sostiene (acordes, melodía): `(golpes, resto)` con
     * `golpes + resto == stereo` muestra a muestra. Ver [percussiveStereo].
     */
    fun percussiveSplitStereo(stereo: FloatArray, sr: Int): Pair<FloatArray, FloatArray> {
        val drums = percussiveStereo(stereo, sr)
        return drums to FloatArray(stereo.size) { stereo[it] - drums[it] }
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
            val pool = java.util.concurrent.ForkJoinPool.commonPool()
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

    /** Convierte mono float a estéreo duplicado (útil en tests y fallback). */
    fun monoToStereo(mono: FloatArray): FloatArray {
        val out = FloatArray(mono.size * 2)
        for (i in mono.indices) {
            out[i * 2] = mono[i]
            out[i * 2 + 1] = mono[i]
        }
        return out
    }

    /** Convierte estéreo interleaved a mono promedio. */
    fun stereoToMono(stereo: FloatArray): FloatArray {
        val n = stereo.size / 2
        return FloatArray(n) { i -> 0.5f * (stereo[i * 2] + stereo[i * 2 + 1]) }
    }

    /** Convierte PCM16 interleaved little-endian en ByteArray a float normalizado `[-1, 1]`. */
    fun pcm16BytesToStereoFloat(bytes: ByteArray, byteCount: Int = bytes.size): FloatArray {
        val samples = byteCount / 2
        val out = FloatArray(samples)
        var p = 0
        for (i in 0 until samples) {
            val lo = bytes[p].toInt() and 0xFF
            val hi = bytes[p + 1].toInt()
            val s = (hi shl 8) or lo
            out[i] = (s / 32768f).coerceIn(-1f, 1f)
            p += 2
        }
        return out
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
            val pool = java.util.concurrent.ForkJoinPool.commonPool()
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

    const val SYNC_TAP_SAMPLE_RATE = 12_000

    /**
     * Diezma un bloque estéreo [stereo] (a [sourceSr], por defecto 48 kHz) a mono de 12 kHz mediante promedio anti-alias
     * por cubo para correlación rápida de fase/desfase temporal (`SYNC_TAP_SAMPLE_RATE`).
     */
    fun stereoToMono12k(
        stereo: FloatArray,
        startFrame: Int = 0,
        frameCount: Int = stereo.size / 2 - startFrame,
        sourceSr: Int = DJ_SAMPLE_RATE,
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
        val threshold = dbToLinF(thresholdDb).toDouble()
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
