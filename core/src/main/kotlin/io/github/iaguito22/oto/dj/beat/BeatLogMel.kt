package io.github.iaguito22.oto.dj.beat

import io.github.iaguito22.oto.dj.DjDsp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * El espectro que espera el modelo de pulsos (Beat This!, `LogMelSpect`), calculado en streaming: 22050 Hz, ventana
 * Hann de 1024, salto 441 (50 tramas por segundo), 128 bandas mel Slaney de 30 a 11000 Hz, magnitud normalizada por
 * `sqrt(1024)` y `ln(1 + 1000·x)`. Centrado con reflexión en los dos extremos, como `torch.stft(center=True)`.
 *
 * Guarda las tramas (no el audio): unos 6 MB por canción de 4 minutos.
 */
internal class BeatLogMel {
    private val fft = DjDsp.Radix2Fft(N_FFT)
    private val windowed = DoubleArray(N_FFT)
    private val mag = DoubleArray(N_FFT / 2 + 1)

    // Las primeras muestras (para reflejar el principio) y una ventana deslizante con lo que piden las tramas pendientes.
    private val head = FloatArray(HEAD)
    private var buf = FloatArray(4 * N_FFT)
    private var bufStart = 0L
    private var bufLen = 0
    private var total = 0L
    private var nextFrame = 0L
    private var finished = false

    private val blocks = ArrayList<FloatArray>()
    var frameCount = 0
        private set

    /** Frecuencia (Hz) del bin con más peso de cada banda (como `argmax` del banco de torchaudio). */
    internal val bandPeakHz: DoubleArray get() = BAND_PEAK_HZ

    /** Acceso de solo lectura al bloque interno de tramas sin copiar 6 MB (usado por [NeuralDrums]). */
    internal fun blockAt(blockIndex: Int): FloatArray = blocks[blockIndex]

    /** Una muestra mono a 22050 Hz. */
    fun push(x: Float) {
        if (total < HEAD) head[total.toInt()] = x
        if (bufLen == buf.size) compact()
        buf[bufLen++] = x
        total++
        // La trama k (centro k·441) necesita hasta la muestra centro+512 para reflejar y no salirse.
        while (nextFrame * HOP + N_FFT / 2 < total) emitFrame()
    }

    /** Cierra el espectro (refleja el final). Sin al menos 513 muestras no hay tramas, como en torch. */
    fun finish() {
        if (finished) return
        finished = true
        if (total <= N_FFT / 2) {
            frameCount = 0
            blocks.clear()
            return
        }
        val frames = 1 + total / HOP
        while (nextFrame < frames) emitFrame()
    }

    /**
     * Copia [count] tramas desde [start] (128 valores cada una) en [dest]; lo que cae fuera del espectro, a cero
     * (el relleno de `split_piece`).
     */
    fun copyFrames(start: Int, count: Int, dest: FloatArray, destOffset: Int = 0) {
        for (i in 0 until count) {
            val f = start + i
            val o = destOffset + i * N_MELS
            if (f < 0 || f >= frameCount) {
                java.util.Arrays.fill(dest, o, o + N_MELS, 0f)
            } else {
                val block = blocks[f / BLOCK_FRAMES]
                System.arraycopy(block, (f % BLOCK_FRAMES) * N_MELS, dest, o, N_MELS)
            }
        }
    }

    private fun compact() {
        val keepFrom = nextFrame * HOP - N_FFT / 2
        val drop = (keepFrom - bufStart).coerceIn(0L, bufLen.toLong()).toInt()
        if (drop > 0) {
            System.arraycopy(buf, drop, buf, 0, bufLen - drop)
            bufLen -= drop
            bufStart += drop
        }
        if (bufLen == buf.size) buf = buf.copyOf(buf.size * 2)
    }

    private fun sample(j: Long): Float {
        var i = if (j < 0) -j else j
        if (i >= total) i = 2 * (total - 1) - i
        return if (i < HEAD && i < bufStart) head[i.toInt()] else buf[(i - bufStart).toInt()]
    }

    private fun emitFrame() {
        val from = nextFrame * HOP - N_FFT / 2
        val win = WINDOW
        if (from >= bufStart && from + N_FFT <= total) {
            val base = (from - bufStart).toInt()
            val b = buf
            for (i in 0 until N_FFT) windowed[i] = win[i] * b[base + i]
        } else {
            for (i in 0 until N_FFT) windowed[i] = win[i] * sample(from + i)
        }
        fft.magnitudeSpectrum(windowed, mag)
        val f = frameCount
        if (f / BLOCK_FRAMES == blocks.size) blocks += FloatArray(BLOCK_FRAMES * N_MELS)
        val block = blocks[f / BLOCK_FRAMES]
        val o = (f % BLOCK_FRAMES) * N_MELS
        val firsts = MEL_FIRST
        val weights = MEL_WEIGHTS
        for (j in 0 until N_MELS) {
            val w = weights[j]
            val k0 = firsts[j]
            var acc = 0.0
            for (k in w.indices) acc += w[k] * mag[k0 + k]
            block[o + j] = ln(1.0 + LOG_MULTIPLIER * acc * FRAME_NORM).toFloat()
        }
        frameCount++
        nextFrame++
    }

    companion object {
        const val SAMPLE_RATE = 22_050
        const val N_FFT = 1024
        const val HOP = 441
        const val N_MELS = 128
        const val FPS = 50.0
        private const val F_MIN = 30.0
        private const val F_MAX = 11_000.0
        private const val LOG_MULTIPLIER = 1000.0
        private const val FRAME_NORM = 1.0 / 32.0 // torch.stft(normalized=True): 1/sqrt(n_fft)
        private const val HEAD = N_FFT / 2 + 1
        internal const val BLOCK_FRAMES = 1500

        // Escala mel de Slaney (la de librosa/torchaudio con mel_scale="slaney").
        private const val F_SP = 200.0 / 3.0
        private const val MIN_LOG_HZ = 1000.0
        private const val MIN_LOG_MEL = MIN_LOG_HZ / F_SP
        private val LOGSTEP = ln(6.4) / 27.0

        private fun hzToMel(f: Double): Double =
            if (f >= MIN_LOG_HZ) MIN_LOG_MEL + ln(f / MIN_LOG_HZ) / LOGSTEP else f / F_SP

        private fun melToHz(m: Double): Double =
            if (m >= MIN_LOG_MEL) MIN_LOG_HZ * exp(LOGSTEP * (m - MIN_LOG_MEL)) else F_SP * m

        private val WINDOW = DoubleArray(N_FFT) { i -> 0.5 - 0.5 * cos(2.0 * PI * i / N_FFT) }
        private val MEL_FIRST = IntArray(N_MELS)
        private val BAND_PEAK_HZ = DoubleArray(N_MELS)
        private val MEL_WEIGHTS: Array<DoubleArray> = run {
            val nFreqs = N_FFT / 2 + 1
            val allFreqs = DoubleArray(nFreqs) { it * (SAMPLE_RATE / 2).toDouble() / (nFreqs - 1) }
            val mMin = hzToMel(F_MIN)
            val mMax = hzToMel(F_MAX)
            val fPts = DoubleArray(N_MELS + 2) { melToHz(mMin + (mMax - mMin) * it / (N_MELS + 1)) }
            Array(N_MELS) { j ->
                val lo = fPts[j]
                val mid = fPts[j + 1]
                val hi = fPts[j + 2]
                var first = -1
                var last = -1
                val w = DoubleArray(nFreqs) { k ->
                    val f = allFreqs[k]
                    val down = (f - lo) / (mid - lo)
                    val up = (hi - f) / (hi - mid)
                    max(0.0, min(down, up))
                }
                var peak = 0
                for (k in 1 until nFreqs) if (w[k] > w[peak]) peak = k
                BAND_PEAK_HZ[j] = allFreqs[peak]
                for (k in 0 until nFreqs) if (w[k] > 0.0) { if (first < 0) first = k; last = k }
                if (first < 0) { first = 0; last = -1 }
                MEL_FIRST[j] = first
                w.copyOfRange(first, last + 1)
            }
        }
    }
}
