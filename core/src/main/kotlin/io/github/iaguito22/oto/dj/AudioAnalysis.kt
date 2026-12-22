package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.beat.BeatLogMel
import io.github.iaguito22.oto.dj.beat.BeatResampler
import io.github.iaguito22.oto.dj.beat.NeuralBeatGrid
import io.github.iaguito22.oto.dj.beat.NeuralBeats
import io.github.iaguito22.oto.dj.beat.NeuralDrums
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Analizador puro en Kotlin sobre PCM s16le (o curva de bombos/energía) para calcular BPM, fase de beat/downbeat,
 * loudness RMS, rango dinámico, fin de intro, drop e inicio de silencio final sin cargar la pista entera en RAM.
 */
object AudioAnalyzer {
    /** Compases a cada lado de un hueco sin «1» que deciden la duración de los compases de relleno. */
    private const val NEIGHBOUR_BARS = 4

    private const val LOW_CUT_HZ = 150.0
    private const val HIGH_CUT_HZ = 2_000.0
    private const val HAT_CUT_HZ = 3_000.0
    private const val MIN_BPM = 62.0
    private const val MAX_BPM = 186.0
    private const val PREFERRED_CENTER_BPM = 118.0
    private const val GRID_CHUNK_MS = 8_000.0
    private const val GRID_MIN_CONTRAST = 1.6
    private const val CLARITY_FLOOR = 0.05
    private const val CLARITY_SPAN = 0.30

    /** Solo para pruebas: recibe detalles internos del análisis. */
    @Volatile var PROBE: ((String) -> Unit)? = null

    private val FFT_WIN_2048 = DoubleArray(2048) { i -> 0.5 * (1.0 - cos(2.0 * PI * i / 2048)) }
    private val binToChromaCache = java.util.concurrent.ConcurrentHashMap<Long, IntArray>()
    private fun cachedBinToChroma(dsRate: Double): IntArray {
        val key = dsRate.roundToLong()
        return binToChromaCache.computeIfAbsent(key) {
            IntArray(1025) { b ->
                val f = b * dsRate / 2048.0
                if (f in 65.0..2000.0) {
                    val midi = (12.0 * (ln(f / 440.0) / ln(2.0)) + 69.0).roundToInt()
                    ((midi % 12) + 12) % 12
                } else -1
            }
        }
    }

    /** Sesión incremental que procesa bloques de PCM s16le o muestras flotantes en tiempo real / streaming. */
    class Session(
        private val trackId: String,
        private val sampleRate: Int,
        private val channels: Int = 1,
    ) {
        private val ch = channels.coerceAtLeast(1)
        private val rate = sampleRate.coerceAtLeast(8_000)
        private val frameSamples = (rate / 100).coerceAtLeast(64) // ~10 ms por trama
        val frameMs: Double = frameSamples * 1000.0 / rate
        private val alphaLow = (1.0 - exp(-2.0 * PI * LOW_CUT_HZ / rate)).toFloat()
        private val alphaMid = (1.0 - exp(-2.0 * PI * HIGH_CUT_HZ / rate)).toFloat()

        private var lp1 = 0f
        private var lp2 = 0f
        private var hp1 = 0f
        private var hp2 = 0f
        private var fullSum = 0.0
        private var bassSum = 0.0
        private var midSum = 0.0
        private var highSum = 0.0
        // Agudos limpios (paso alto de 4 polos a 3 kHz, 24 dB/oct) solo para probar que hay batería: la banda `high`
        // (señal menos graves) deja pasar residuo de un bajo fuerte.
        private val alphaHat = (1.0 / (1.0 + 2.0 * PI * HAT_CUT_HZ / rate)).toFloat()
        private val hatX = FloatArray(4)
        private val hatY = FloatArray(4)
        private var hatSum = 0.0
        private val hatEnv = FloatArrayBuilder()
        // Banda vocal estéreo Mid/Side (300–3400 Hz) para distinguir voz centrada y modulada de guitarras/sintes.
        private val alphaVocHp = (1.0 / (1.0 + 2.0 * PI * 300.0 / rate)).toFloat()
        private val alphaVocLp = (1.0 - exp(-2.0 * PI * 3400.0 / rate)).toFloat()
        private var mvHpX = 0f; private var mvHpY = 0f; private var mvLp = 0f
        private var svHpX = 0f; private var svHpY = 0f; private var svLp = 0f
        private var midVocSum = 0.0
        private var sideVocSum = 0.0
        private val midVocEnv = FloatArrayBuilder()
        private val sideVocEnv = FloatArrayBuilder()
        private var kwSum = 0.0
        private var countInFrame = 0

        private val kwFilter = KWeightingFilter(rate)
        private val dsDiv = max(1, (rate / 22_050.0).roundToInt())
        private val dsRate = rate.toDouble() / dsDiv
        private var dsPhase = 0
        private val fftSize = 2048
        private val fftHop = 512
        private val fft = Radix2Fft(fftSize)
        private val fftWin = FFT_WIN_2048
        private val fftRing = DoubleArray(fftSize)
        private val fftInput = DoubleArray(fftSize)
        private val fftMag = DoubleArray(fftSize / 2 + 1)
        private val prevMag = DoubleArray(fftSize / 2 + 1)
        private val cBins = DoubleArray(12)
        private var ringIdx = 0
        private var hopAcc = 0
        private var totalDsSamples = 0L
        private val binToChroma = cachedBinToChroma(dsRate)
        private val coreLoBin = ((220.0 * fftSize) / dsRate).roundToInt().coerceIn(1, fftSize / 2)
        private val coreHiBin = ((2600.0 * fftSize) / dsRate).roundToInt().coerceIn(coreLoBin + 1, fftSize / 2)
        private val harshLoBin = ((2600.0 * fftSize) / dsRate).roundToInt().coerceIn(coreLoBin + 1, fftSize / 2)
        private val harshHiBin = ((7200.0 * fftSize) / dsRate).roundToInt().coerceIn(harshLoBin, fftSize / 2)
        private val vocLoBin = ((320.0 * fftSize) / dsRate).roundToInt().coerceIn(1, fftSize / 2)
        private val vocHiBin = ((3000.0 * fftSize) / dsRate).roundToInt().coerceIn(vocLoBin + 1, fftSize / 2)
        private val fluxHiBin = ((8000.0 * fftSize) / dsRate).roundToInt().coerceIn(vocHiBin, fftSize / 2)

        private val fullEnv = FloatArrayBuilder()
        private val bassEnv = FloatArrayBuilder()
        // Medios (voz, caja) y agudos (charles, palmas): sin ellos el pulso de rap/reguetón salía dudoso.
        private val midEnv = FloatArrayBuilder()
        private val highEnv = FloatArrayBuilder()
        private val kwEnv = FloatArrayBuilder()
        private val specTimeMs = FloatArrayBuilder(1024)
        private val specHarsh = FloatArrayBuilder(1024)
        private val specFlux = FloatArrayBuilder(1024)
        private val specVocal = FloatArrayBuilder(1024)
        private val specChroma = FloatArrayBuilder(8192)
        private var totalInputSamples = 0L

        // Rejilla de la IA (Beat This!): el espectro que pide el modelo, en streaming (~6 MB por canción de 4 min). Solo
        // si la app tiene el modelo; los tests y el análisis de antes no lo tocan.
        private var beatSpec: BeatLogMel? = if (NeuralBeats.available) BeatLogMel() else null
        private var beatResampler: BeatResampler? = beatSpec?.let { spec ->
            BeatResampler(rate, BeatLogMel.SAMPLE_RATE) { spec.push(it) }
        }
        private val monoBatch = FloatArray(1024)
        private var monoBatchLen = 0

        private fun flushBeatBatch() {
            val len = monoBatchLen
            if (len > 0) {
                monoBatchLen = 0
                beatResampler?.pushBlock(monoBatch, len)
            }
        }

        fun feedPcm16(bytes: ByteArray, length: Int = bytes.size) {
            if (ch == 2) {
                val limit = length and 3.inv()
                var i = 0
                val inv = 1f / 32768f
                while (i < limit) {
                    val l = (((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort()) * inv
                    val r = (((bytes[i + 3].toInt() shl 8) or (bytes[i + 2].toInt() and 0xFF)).toShort()) * inv
                    pushStereo(0.5f * (l + r), 0.5f * (l - r))
                    i += 4
                }
                flushBeatBatch()
                return
            }
            val frameBytes = ch * 2
            val limit = length - (length % frameBytes)
            var i = 0
            val inv = 1f / 32768f
            while (i < limit) {
                var mono = 0f
                var l = 0f
                var r = 0f
                for (c in 0 until ch) {
                    val lo = bytes[i].toInt() and 0xFF
                    val hi = bytes[i + 1].toInt()
                    val sample = ((hi shl 8) or lo).toShort() * inv
                    if (c == 0) l = sample else if (c == 1) r = sample
                    mono += sample
                    i += 2
                }
                val mid = mono / ch
                val side = if (ch >= 2) 0.5f * (l - r) else 0f
                pushStereo(mid, side)
            }
            flushBeatBatch()
        }

        fun feedSamples(samples: ShortArray, count: Int = samples.size) {
            if (ch == 2) {
                val limit = count and 1.inv()
                var i = 0
                val inv = 1f / 32768f
                while (i < limit) {
                    val l = samples[i] * inv
                    val r = samples[i + 1] * inv
                    pushStereo(0.5f * (l + r), 0.5f * (l - r))
                    i += 2
                }
                flushBeatBatch()
                return
            }
            val limit = count - (count % ch)
            var i = 0
            val inv = 1f / 32768f
            while (i < limit) {
                var mono = 0f
                var l = 0f
                var r = 0f
                for (c in 0 until ch) {
                    val sample = samples[i++] * inv
                    if (c == 0) l = sample else if (c == 1) r = sample
                    mono += sample
                }
                val mid = mono / ch
                val side = if (ch >= 2) 0.5f * (l - r) else 0f
                pushStereo(mid, side)
            }
            flushBeatBatch()
        }

        fun feedSamples(samples: FloatArray, count: Int = samples.size) {
            if (ch == 2) {
                val limit = count and 1.inv()
                var i = 0
                while (i < limit) {
                    val l = samples[i]
                    val r = samples[i + 1]
                    pushStereo(0.5f * (l + r), 0.5f * (l - r))
                    i += 2
                }
                flushBeatBatch()
                return
            }
            val limit = count - (count % ch)
            var i = 0
            while (i < limit) {
                var mono = 0f
                var l = 0f
                var r = 0f
                for (c in 0 until ch) {
                    val sample = samples[i++]
                    if (c == 0) l = sample else if (c == 1) r = sample
                    mono += sample
                }
                val mid = mono / ch
                val side = if (ch >= 2) 0.5f * (l - r) else 0f
                pushStereo(mid, side)
            }
            flushBeatBatch()
        }

        private fun pushStereo(x: Float, side: Float) {
            if (beatResampler != null) {
                monoBatch[monoBatchLen++] = x
                if (monoBatchLen == monoBatch.size) flushBeatBatch()
            }
            lp1 += alphaLow * (x - lp1)
            lp2 += alphaLow * (lp1 - lp2)
            hp1 += alphaMid * (x - hp1)
            hp2 += alphaMid * (hp1 - hp2)
            val mid = hp2 - lp2
            val high = x - hp2
            val ah = alphaHat
            val hx = hatX
            val hy = hatY
            val h0 = ah * (hy[0] + x - hx[0]); hx[0] = x; hy[0] = h0
            val h1 = ah * (hy[1] + h0 - hx[1]); hx[1] = h0; hy[1] = h1
            val h2 = ah * (hy[2] + h1 - hx[2]); hx[2] = h1; hy[2] = h2
            val hat = ah * (hy[3] + h2 - hx[3]); hx[3] = h2; hy[3] = hat
            hatSum += (hat * hat).toDouble()
            // Banda vocal Mid vs Side (300–3400 Hz)
            val mvHp = alphaVocHp * (mvHpY + x - mvHpX)
            mvHpX = x; mvHpY = mvHp
            mvLp += alphaVocLp * (mvHp - mvLp)
            midVocSum += (mvLp * mvLp).toDouble()
            if (ch >= 2) {
                val svHp = alphaVocHp * (svHpY + side - svHpX)
                svHpX = side; svHpY = svHp
                svLp += alphaVocLp * (svHp - svLp)
                sideVocSum += (svLp * svLp).toDouble()
            }
            fullSum += (x * x).toDouble()
            bassSum += (lp2 * lp2).toDouble()
            midSum += (mid * mid).toDouble()
            highSum += (high * high).toDouble()
            val kw = kwFilter.stepMono(x.toDouble())
            kwSum += kw * kw
            totalInputSamples++

            if (dsPhase == 0) {
                fftRing[ringIdx] = x.toDouble()
                ringIdx = (ringIdx + 1) % fftSize
                totalDsSamples++
                hopAcc++
                if (totalDsSamples >= fftSize && hopAcc >= fftHop) {
                    hopAcc = 0
                    extractSpectralFrame()
                }
            }
            dsPhase++
            if (dsPhase >= dsDiv) dsPhase = 0

            countInFrame++
            if (countInFrame == frameSamples) {
                fullEnv.add(sqrt(fullSum / frameSamples).toFloat())
                bassEnv.add(sqrt(bassSum / frameSamples).toFloat())
                midEnv.add(sqrt(midSum / frameSamples).toFloat())
                highEnv.add(sqrt(highSum / frameSamples).toFloat())
                hatEnv.add(sqrt(hatSum / frameSamples).toFloat())
                midVocEnv.add(sqrt(midVocSum / frameSamples).toFloat())
                sideVocEnv.add(sqrt(sideVocSum / frameSamples).toFloat())
                hatSum = 0.0
                midVocSum = 0.0
                sideVocSum = 0.0
                kwEnv.add((kwSum / frameSamples).toFloat())
                fullSum = 0.0
                bassSum = 0.0
                midSum = 0.0
                highSum = 0.0
                kwSum = 0.0
                countInFrame = 0
            }
        }

        private fun extractSpectralFrame() {
            var r = ringIdx
            for (i in 0 until fftSize) {
                fftInput[i] = fftRing[r] * fftWin[i]
                r++
                if (r == fftSize) r = 0
            }
            fft.magnitudeSpectrum(fftInput, fftMag)
            val centerMs = ((totalInputSamples.toDouble() / rate) * 1000.0 - (fftSize * 500.0 / dsRate)).coerceAtLeast(0.0)
            specTimeMs.add(centerMs.toFloat())

            var coreE = 0.0
            var harshE = 0.0
            var vocE = 0.0
            var totalE = 0.0
            var fluxE = 0.0
            cBins.fill(0.0)
            for (b in 1..fftSize / 2) {
                val m = fftMag[b]
                val p = m * m
                totalE += p
                if (b in coreLoBin..coreHiBin) coreE += p
                if (b in harshLoBin..harshHiBin) harshE += p
                if (b in vocLoBin..vocHiBin) vocE += p
                if (b <= fluxHiBin) {
                    val d = m - prevMag[b]
                    if (d > 0.0) fluxE += d
                }
                prevMag[b] = m
                val pc = binToChroma[b]
                if (pc >= 0) cBins[pc] += m
            }
            val harsh = (sqrt(harshE + 1e-12) / (sqrt(coreE + 1e-12) + 1e-6)).coerceIn(0.0, 2.5)
            val voc = if (totalE > 1e-10) (vocE / totalE).coerceIn(0.0, 1.0) else 0.0
            val flux = (fluxE / (sqrt(totalE) * 6.0 + 1e-4)).coerceIn(0.0, 2.0)
            specHarsh.add(harsh.toFloat())
            specVocal.add(voc.toFloat())
            specFlux.add(flux.toFloat())
            for (pc in 0 until 12) specChroma.add(cBins[pc].toFloat())
        }

        fun finish(
            cancelled: () -> Boolean = { false },
            onBeatProgress: ((done: Int, total: Int) -> Unit)? = null,
            cancelHandle: io.github.iaguito22.oto.dj.beat.BeatCancelHandle? = null,
        ): AudioMetrics {
            if (countInFrame > frameSamples / 4) {
                fullEnv.add(sqrt(fullSum / countInFrame).toFloat())
                bassEnv.add(sqrt(bassSum / countInFrame).toFloat())
                midEnv.add(sqrt(midSum / countInFrame).toFloat())
                highEnv.add(sqrt(highSum / countInFrame).toFloat())
                hatEnv.add(sqrt(hatSum / countInFrame).toFloat())
                midVocEnv.add(sqrt(midVocSum / countInFrame).toFloat())
                sideVocEnv.add(sqrt(sideVocSum / countInFrame).toFloat())
                kwEnv.add((kwSum / countInFrame).toFloat())
            }
            flushBeatBatch()
            val neural = beatSpec?.let { spec ->
                beatResampler?.finish()
                spec.finish()
                NeuralBeats.track(spec, cancelled = cancelled, onProgress = onBeatProgress, cancelHandle = cancelHandle)
            }
            beatSpec = null
            beatResampler = null
            return analyzeEnvelopes(
                trackId = trackId,
                fullEnv = fullEnv.toArray(),
                bassEnv = bassEnv.toArray(),
                frameMs = frameMs,
                midEnv = midEnv.toArray(),
                highEnv = highEnv.toArray(),
                hatEnv = hatEnv.toArray(),
                kwEnv = kwEnv.toArray(),
                specTimeMs = specTimeMs.toArray(),
                specHarsh = specHarsh.toArray(),
                specFlux = specFlux.toArray(),
                specVocal = specVocal.toArray(),
                specChroma = specChroma.toArray(),
                midVocEnv = midVocEnv.toArray(),
                sideVocEnv = sideVocEnv.toArray(),
                hasStereo = ch >= 2,
                neural = neural,
            )
        }
    }

    fun analyzePcm16(trackId: String, samples: ShortArray, sampleRate: Int, channels: Int = 1): AudioMetrics {
        val s = Session(trackId, sampleRate, channels)
        s.feedSamples(samples)
        return s.finish()
    }

    fun analyzePcm16Bytes(trackId: String, bytes: ByteArray, sampleRate: Int, channels: Int = 1): AudioMetrics {
        val s = Session(trackId, sampleRate, channels)
        s.feedPcm16(bytes)
        return s.finish()
    }

    /**
     * Límites de compás a partir de los «1» de la IA, empezando en 0. En huecos sin «1» (un puente sin pulso,
     * la intro, un «1» perdido) mete compases iguales de la duración local: la mediana de los compases vecinos,
     * no la del BPM global, que falla en canciones con dos tempos o a doble tempo en una parte. [barLenMs] solo
     * se usa si no hay compases vecinos. El final de la canción lo añade quien llama.
     */
    internal fun downbeatBoundaries(downbeats: List<Long>, durationMs: Long, barLenMs: Double): List<Long> {
        val marks = ArrayList<Long>()
        for (d in downbeats) {
            if (d >= durationMs - 600L) break
            if (d < (marks.lastOrNull() ?: 0L) + 500L) continue
            marks += d
        }
        val gaps = marks.zipWithNext { a, b -> (b - a).toDouble() }

        // Mediana de los compases vecinos al hueco `g` (entre marks[g] y marks[g + 1]), sin contar el propio hueco.
        fun localBar(g: Int): Double {
            val near = ((g - NEIGHBOUR_BARS)..(g + NEIGHBOUR_BARS))
                .filter { it != g && it in gaps.indices }
                .map { gaps[it] }
                .sorted()
            return if (near.isEmpty()) barLenMs else near[near.size / 2]
        }

        val boundaries = ArrayList<Long>()
        boundaries += 0L
        if (marks.isEmpty()) {
            var t = 0L
            while (t + barLenMs.roundToLong() < durationMs - 600L) {
                t += barLenMs.roundToLong()
                boundaries += t
            }
            return boundaries
        }
        fun fill(from: Long, to: Long, bar: Double) {
            val parts = ((to - from) / bar).roundToInt()
            for (k in 1 until parts) boundaries += from + Math.round((to - from) * k.toDouble() / parts)
        }
        val first = marks.first()
        if (first > localBar(-1) * 1.5) fill(0L, first, localBar(-1))
        boundaries += first
        for (g in gaps.indices) {
            val bar = localBar(g)
            if (gaps[g] > bar * 1.5) fill(marks[g], marks[g + 1], bar)
            boundaries += marks[g + 1]
        }
        val endBar = localBar(gaps.size).roundToLong()
        var last = marks.last()
        while (last + endBar < durationMs - 600L) {
            last += endBar
            boundaries += last
        }
        return boundaries
    }

    /** Analiza una curva ya extraída de bombos/pulsos (p. ej. `DesktopBeat` o `AudioLevels`). */
    fun analyzeBassCurve(
        trackId: String,
        bassPulses: FloatArray,
        frameMs: Double,
        rmsEnvelope: FloatArray? = null,
        durationMs: Long = 0L,
    ): AudioMetrics {
        if (bassPulses.isEmpty()) {
            return AudioMetrics(trackId = trackId, durationMs = durationMs)
        }
        val full = rmsEnvelope?.takeIf { it.size == bassPulses.size } ?: bassPulses
        // La curva en vivo no sabe en qué posición exacta de la canción empezó: su rejilla de beats no vale.
        val metrics = analyzeEnvelopes(trackId, full, bassPulses, frameMs.coerceAtLeast(1.0)).copy(beatGrid = emptyList())
        return if (durationMs > 0L) metrics.copy(durationMs = durationMs, outroStartMs = minOf(metrics.outroStartMs, durationMs)) else metrics
    }

    private fun analyzeEnvelopes(
        trackId: String,
        fullEnv: FloatArray,
        bassEnv: FloatArray,
        frameMs: Double,
        midEnv: FloatArray? = null,
        highEnv: FloatArray? = null,
        hatEnv: FloatArray? = null,
        kwEnv: FloatArray? = null,
        specTimeMs: FloatArray? = null,
        specHarsh: FloatArray? = null,
        specFlux: FloatArray? = null,
        specVocal: FloatArray? = null,
        specChroma: FloatArray? = null,
        midVocEnv: FloatArray? = null,
        sideVocEnv: FloatArray? = null,
        hasStereo: Boolean = false,
        neural: NeuralBeatGrid? = null,
    ): AudioMetrics {
        val n = minOf(fullEnv.size, bassEnv.size)
        if (n < 10) {
            return AudioMetrics(trackId = trackId, durationMs = (n * frameMs).roundToLong())
        }
        val durationMs = (n * frameMs).roundToLong()

        // 1. Loudness RMS y rango dinámico en zonas con señal (sin boxing de Float a List<Float>).
        val activeBuf = FloatArray(n)
        var activeRawCount = 0
        for (i in 0 until n) {
            val v = fullEnv[i]
            if (v > 1e-4f) activeBuf[activeRawCount++] = v
        }
        val rmsDb: Double
        val dynamicRangeDb: Double
        if (activeRawCount == 0) {
            rmsDb = -48.0
            dynamicRangeDb = 4.0
        } else {
            java.util.Arrays.sort(activeBuf, 0, activeRawCount)
            val activeFloor = (activeBuf[(activeRawCount * 0.85).toInt().coerceIn(0, activeRawCount - 1)] * 0.1f)
                .coerceAtLeast(1e-4f)
            var firstActive = 0
            while (firstActive < activeRawCount && activeBuf[firstActive] < activeFloor) firstActive++
            val activeCount = activeRawCount - firstActive
            var sumSq = 0.0
            for (i in firstActive until activeRawCount) {
                val v = activeBuf[i].toDouble()
                sumSq += v * v
            }
            val meanSq = sumSq / activeCount.coerceAtLeast(1)
            rmsDb = (10.0 * log10(meanSq.coerceAtLeast(1e-8))).coerceIn(-60.0, -0.5)
            val p20 = activeBuf[firstActive + (activeCount * 0.20).toInt().coerceIn(0, (activeCount - 1).coerceAtLeast(0))]
            val p95 = activeBuf[firstActive + (activeCount * 0.95).toInt().coerceIn(0, (activeCount - 1).coerceAtLeast(0))]
            val p20Db = 20.0 * log10(p20.toDouble().coerceAtLeast(1e-5))
            val p95Db = 20.0 * log10(p95.toDouble().coerceAtLeast(1e-5))
            dynamicRangeDb = (p95Db - p20Db).coerceIn(1.0, 35.0)
        }

        // 2. Envolvente suavizada (~400 ms) para detectar intro muda, outro silencioso, bordes de sonido y drop.
        val smoothHalf = ((200.0 / frameMs).roundToInt()).coerceIn(2, 40)
        val smoothFull = movingAverage(fullEnv, smoothHalf)
        val smoothBass = movingAverage(bassEnv, smoothHalf)
        val refLevel = percentile(smoothFull, 0.85).coerceAtLeast(1e-4f)
        val bassRef = percentile(smoothBass, 0.85).coerceAtLeast(1e-4f)

        val introEndMs = detectIntroEnd(smoothFull, refLevel, frameMs, durationMs)
        val outroStartMs = detectOutroStart(smoothFull, refLevel, frameMs, durationMs, introEndMs)
        val firstSoundMs = detectFirstSoundMs(fullEnv, refLevel, frameMs, introEndMs)
        val lastSoundMs = detectLastSoundMs(fullEnv, refLevel, frameMs, durationMs, introEndMs)

        // 3. Curva de onsets para BPM, fases y fuerza de bombos.
        val startFrame = (introEndMs / frameMs).toInt().coerceIn(0, (n - 1).coerceAtLeast(0))
        val endFrame = (outroStartMs / frameMs).toInt().coerceIn(startFrame + 1, n)
        // La rejilla de la IA manda si la hay (validada de oído; la de envolventes iba desfasada en 8 de 11 canciones):
        // comprobarla ANTES de correr estimateTempo (dos autocorrelaciones de ~15 M ops que luego se descartaban).
        val neuralGrid = neural?.takeIf {
            it.coverage >= MIN_NEURAL_COVERAGE && it.bpm in NEURAL_BPM_RANGE && it.beatsMs.isNotEmpty() &&
                it.beatsMs.first() < durationMs
        }
        val linearRaw = FloatArray(n)
        for (i in 1 until n) {
            val dBass = (bassEnv[i] - bassEnv[i - 1]).coerceAtLeast(0f)
            val dFull = (fullEnv[i] - fullEnv[i - 1]).coerceAtLeast(0f)
            linearRaw[i] = dBass + 0.45f * dFull
        }
        val linearOnset = normalizeOnset(linearRaw, frameMs)
        var onset = linearOnset
        var tempo: TempoResult
        // Dos curvas de golpes: graves + volumen (va bien con bombo a negras) y por bandas en escala logarítmica (un
        // charles o una caja cuentan aunque el 808 suene mucho más: rap, reguetón). Se queda la de pulso más claro y
        // más constante a lo largo de la canción. También con la rejilla de la IA: la curva pesa el 40 % de la energía
        // de batería de cada compás y en la curva de intensidad (dos autocorrelaciones; lo caro es el modelo).
        val linearTempo = estimateTempo(linearOnset, bassEnv, frameMs, startFrame, endFrame)
        tempo = linearTempo
        if (midEnv != null && highEnv != null && midEnv.size >= n && highEnv.size >= n) {
            val bandRaw = FloatArray(n)
            val bands = arrayOf(bassEnv, midEnv, highEnv)
            val weights = floatArrayOf(1.0f, 0.7f, 0.8f)
            for ((b, env) in bands.withIndex()) {
                val ref = percentile(if (env.size == n) env else env.copyOf(n), 0.9).coerceAtLeast(1e-5f)
                val gamma = 100f / ref
                var prev = ln(1f + gamma * env[0])
                for (i in 1 until n) {
                    val cur = ln(1f + gamma * env[i])
                    bandRaw[i] += weights[b] * (cur - prev).coerceAtLeast(0f)
                    prev = cur
                }
            }
            val bandOnset = normalizeOnset(bandRaw, frameMs)
            val bandTempo = estimateTempo(bandOnset, bassEnv, frameMs, startFrame, endFrame)
            PROBE?.invoke("lineal ${linearTempo.describe()} | bandas ${bandTempo.describe()}")
            if (bandTempo.quality > linearTempo.quality) {
                onset = bandOnset
                tempo = bandTempo
            }
        }
        if (neuralGrid != null && PROBE == null) {
            tempo = TempoResult(
                bpm = neuralGrid.bpm,
                confidence = neuralGrid.coverage.coerceIn(0.0, 0.98),
                beatPhaseMs = neuralGrid.beatsMs.first(),
                downbeatPhaseMs = neuralGrid.downbeatsMs.firstOrNull() ?: neuralGrid.beatsMs.first(),
                grid = neuralGrid.beatsMs.filter { it < durationMs },
                clarity = neuralGrid.coverage.coerceIn(0.0, 1.0),
                steadiness = 1.0,
            )
        } else {
            // En temas muy comprimidos o acústicos sin mucho salto de envolvente temporal, el flujo espectral conserva cada transitorio.
            if (tempo.bpm == null && specTimeMs != null && specFlux != null && specTimeMs.isNotEmpty() && specFlux.size == specTimeMs.size) {
                val fluxRaw = FloatArray(n)
                var sp = 0
                for (i in 0 until n) {
                    val tMs = (i * frameMs).toFloat()
                    while (sp + 1 < specTimeMs.size && specTimeMs[sp + 1] < tMs) sp++
                    val v0 = specFlux[sp]
                    val v1 = specFlux.getOrNull(sp + 1) ?: v0
                    val t0 = specTimeMs[sp]
                    val t1 = specTimeMs.getOrNull(sp + 1) ?: t0
                    val frac = if (t1 > t0) ((tMs - t0) / (t1 - t0)).coerceIn(0f, 1f) else 0f
                    val interpFlux = v0 + (v1 - v0) * frac
                    val bassEdge = if (i > 0) (bassEnv[i] - bassEnv[i - 1]).coerceAtLeast(0f) else 0f
                    fluxRaw[i] = interpFlux + 0.55f * (bassEdge / bassRef)
                }
                val fluxOnset = normalizeOnset(fluxRaw, frameMs)
                val fluxTempo = estimateTempo(fluxOnset, bassEnv, frameMs, startFrame, endFrame)
                PROBE?.invoke("flujo ${fluxTempo.describe()}")
                if (fluxTempo.bpm != null && fluxTempo.quality > tempo.quality) {
                    onset = fluxOnset
                    tempo = fluxTempo
                }
            }
            if (neuralGrid != null) {
                PROBE?.invoke("IA %.2f BPM, cubre %.2f (antes %s)".format(neuralGrid.bpm, neuralGrid.coverage, tempo.describe()))
                tempo = TempoResult(
                    bpm = neuralGrid.bpm,
                    confidence = neuralGrid.coverage.coerceIn(0.0, 0.98),
                    beatPhaseMs = neuralGrid.beatsMs.first(),
                    downbeatPhaseMs = neuralGrid.downbeatsMs.firstOrNull() ?: neuralGrid.beatsMs.first(),
                    grid = neuralGrid.beatsMs.filter { it < durationMs },
                    clarity = tempo.clarity,
                    steadiness = 1.0,
                )
            }
        }
        val neuralDownbeats = neuralGrid?.downbeatsMs?.filter { it < durationMs }.orEmpty()

        // 4. Fuerza percusiva y drop (en energía/bombos, sin depender de letra).
        val beatStrength = computeBeatStrength(onset, bassEnv, fullEnv, startFrame, endFrame, tempo)
        val rawDropMs = detectDropMs(smoothFull, smoothBass, refLevel, bassRef, frameMs, durationMs, introEndMs, outroStartMs)
        val dropMs = if (neuralGrid != null) {
            snapToMarks(rawDropMs, neuralDownbeats, tempo.grid, introEndMs, maxOf(introEndMs, outroStartMs - 15_000L))
        } else if (tempo.bpm != null && tempo.confidence >= 0.3) {
            snapStatic(rawDropMs, tempo.bpm, tempo.downbeatPhaseMs, tempo.beatPhaseMs, introEndMs, maxOf(introEndMs, outroStartMs - 15_000L))
        } else {
            rawDropMs
        }

        // 5. Curva compacta de intensidad por segundo (RMS + graves + densidad de bombos) para elegir valles suaves.
        val curveStepMs = 1_000L
        val bucketFrames = ((curveStepMs / frameMs).roundToInt()).coerceAtLeast(1)
        val onsetRef = percentile(onset, 0.85).coerceAtLeast(0.05f)
        val curveList = ArrayList<Int>((n / bucketFrames) + 1)
        var cIdx = 0
        while (cIdx < n) {
            val cEnd = minOf(n, cIdx + bucketFrames)
            var fSum = 0.0
            var bSum = 0.0
            var oSum = 0.0
            val len = (cEnd - cIdx).coerceAtLeast(1)
            for (k in cIdx until cEnd) {
                fSum += smoothFull[k]
                bSum += smoothBass[k]
                oSum += onset[k]
            }
            val fNorm = ((fSum / len) / refLevel).coerceIn(0.0, 1.25) / 1.25
            val bNorm = ((bSum / len) / bassRef).coerceIn(0.0, 1.25) / 1.25
            val oNorm = ((oSum / len) / onsetRef).coerceIn(0.0, 1.35) / 1.35
            val combined = (0.45 * fNorm + 0.35 * bNorm + 0.20 * oNorm).coerceIn(0.0, 1.0)
            curveList += (combined * 100.0).roundToInt().coerceIn(0, 100)
            cIdx = cEnd
        }

        // 6. Métricas v4: LUFS integrado BS.1770-4, tonalidad Camelot y métricas espectrales por compás.
        val integratedLufs = if (kwEnv != null && kwEnv.size >= n) {
            computeGatedLufsFromFrames(kwEnv, frameMs)
        } else {
            rmsDb
        }
        val spectralMeta = buildBarsAndHarmony(
            n = n,
            durationMs = durationMs,
            introEndMs = introEndMs,
            outroStartMs = outroStartMs,
            frameMs = frameMs,
            fullEnv = fullEnv,
            bassEnv = bassEnv,
            midEnv = midEnv,
            highEnv = highEnv,
            hatEnv = hatEnv,
            kwEnv = kwEnv,
            onset = onset,
            bassRef = bassRef,
            onsetRef = onsetRef,
            tempo = tempo,
            specTimeMs = specTimeMs,
            specHarsh = specHarsh,
            specFlux = specFlux,
            specVocal = specVocal,
            specChroma = specChroma,
            midVocEnv = midVocEnv,
            sideVocEnv = sideVocEnv,
            hasStereo = hasStereo,
            downbeats = neuralDownbeats,
        )
        val downbeatPhase = if (tempo.bpm != null && tempo.bpm > 20.0) {
            val period = 60_000.0 / tempo.bpm
            (((tempo.downbeatPhaseMs - tempo.beatPhaseMs) / period).roundToInt().let { ((it % 4) + 4) % 4 })
        } else 0

        return AudioMetrics(
            trackId = trackId,
            bpm = tempo.bpm,
            bpmConfidence = tempo.confidence,
            beatPhaseMs = tempo.beatPhaseMs,
            downbeatPhaseMs = tempo.downbeatPhaseMs,
            rmsDb = rmsDb,
            dynamicRangeDb = dynamicRangeDb,
            beatStrength = beatStrength,
            introEndMs = introEndMs,
            dropMs = dropMs,
            outroStartMs = outroStartMs,
            durationMs = durationMs,
            energyCurve = curveList,
            energyCurveStepMs = curveStepMs,
            beatGrid = tempo.grid,
            analyzedMs = durationMs,
            integratedLufs = integratedLufs,
            keyName = spectralMeta.keyName,
            camelot = spectralMeta.camelot,
            keyConfidence = spectralMeta.keyConfidence,
            globalChroma = spectralMeta.globalChroma,
            firstSoundMs = firstSoundMs,
            lastSoundMs = lastSoundMs,
            downbeatPhase = downbeatPhase,
            bars = neuralDrumBars(spectralMeta.bars, neuralGrid),
            downbeats = neuralDownbeats,
        )
    }

    /** Con la rejilla de la IA, el golpe en cada pulso y el bombo a contratiempo de cada compás salen de [NeuralDrums]. */
    private fun neuralDrumBars(bars: List<BarFeature>, grid: NeuralBeatGrid?): List<BarFeature> {
        val drums = grid?.drums ?: return bars
        if (bars.isEmpty()) return bars
        val golpe = NeuralDrums.bars(grid.beatsMs, drums, bars.map { it.startMs to it.endMs })
        return bars.mapIndexed { i, b -> b.copy(kickOnBeat = if (golpe[i]) 1.0 else 0.0) }
    }

    /** Al «1» de la IA más cercano dentro de `[lo, hi]`; si no hay, al pulso; si tampoco, el instante acotado. */
    private fun snapToMarks(target: Long, downbeats: List<Long>, beats: List<Long>, lo: Long, hi: Long): Long {
        val clamped = target.coerceIn(lo, maxOf(lo, hi))
        for (marks in listOf(downbeats, beats)) {
            val best = marks.filter { it in lo..hi }.minByOrNull { abs(it - clamped) }
            if (best != null && abs(best - clamped) <= 4_000L) return best
        }
        return clamped
    }

    private data class SpectralBarsResult(
        val keyName: String,
        val camelot: String,
        val keyConfidence: Double,
        val globalChroma: List<Float>,
        val bars: List<BarFeature>,
    )

    private fun computeGatedLufsFromFrames(kwEnv: FloatArray, frameMs: Double): Double {
        if (kwEnv.isEmpty()) return -70.0
        val blockFrames = max(1, (400.0 / frameMs).roundToInt())
        val stepFrames = max(1, (100.0 / frameMs).roundToInt())
        if (kwEnv.size <= blockFrames) {
            val ms = kwEnv.average()
            return if (ms <= 1e-12) -70.0 else (-0.691 + 10.0 * log10(ms)).coerceIn(-70.0, 6.0)
        }
        val pref = DoubleArray(kwEnv.size + 1)
        for (i in kwEnv.indices) pref[i + 1] = pref[i] + kwEnv[i].toDouble()
        val absGate = 10.0.pow((-70.0 + 0.691) / 10.0)
        val blocks = ArrayList<Double>((kwEnv.size / stepFrames) + 1)
        var pos = 0
        while (pos + blockFrames <= kwEnv.size) {
            val ms = (pref[pos + blockFrames] - pref[pos]) / blockFrames
            if (ms > absGate) blocks += ms
            pos += stepFrames
        }
        if (blocks.isEmpty()) return -70.0
        val avgAbs = blocks.average()
        val relGate = avgAbs * 0.1
        val finalMs = (blocks.filter { it >= relGate }.takeIf { it.isNotEmpty() }?.average() ?: avgAbs).coerceAtLeast(1e-12)
        return (-0.691 + 10.0 * log10(finalMs)).coerceIn(-70.0, 6.0)
    }

    private fun detectFirstSoundMs(fullEnv: FloatArray, refLevel: Float, frameMs: Double, introEndMs: Long): Long {
        val threshold = maxOf(refLevel * 0.04f, 0.004f)
        val sustain = ((60.0 / frameMs).roundToInt()).coerceIn(2, 12)
        val maxIdx = (fullEnv.size - sustain).coerceAtMost((introEndMs / frameMs).toInt() + sustain)
        for (i in 0..maxIdx) {
            var ok = true
            for (k in 0 until sustain) {
                if (fullEnv[i + k] < threshold) { ok = false; break }
            }
            if (ok) {
                val ms = (i * frameMs).roundToLong()
                return if (ms < 120L) 0L else ms.coerceIn(0L, introEndMs)
            }
        }
        return introEndMs
    }

    private fun detectLastSoundMs(
        fullEnv: FloatArray,
        refLevel: Float,
        frameMs: Double,
        durationMs: Long,
        minSoundMs: Long,
    ): Long {
        val threshold = maxOf(refLevel * 0.03f, 0.003f)
        val sustain = ((60.0 / frameMs).roundToInt()).coerceIn(2, 12)
        for (i in fullEnv.lastIndex downTo sustain) {
            var ok = true
            for (k in 0 until sustain) {
                if (fullEnv[i - k] < threshold) { ok = false; break }
            }
            if (ok) {
                val ms = ((i + 1) * frameMs).roundToLong() + 120L
                return if (ms >= durationMs - 250L) durationMs else ms.coerceIn(minSoundMs, durationMs)
            }
        }
        return durationMs
    }

    private fun buildBarsAndHarmony(
        n: Int,
        durationMs: Long,
        introEndMs: Long,
        outroStartMs: Long,
        frameMs: Double,
        fullEnv: FloatArray,
        bassEnv: FloatArray,
        midEnv: FloatArray?,
        highEnv: FloatArray?,
        hatEnv: FloatArray?,
        kwEnv: FloatArray?,
        onset: FloatArray,
        bassRef: Float,
        onsetRef: Float,
        tempo: TempoResult,
        specTimeMs: FloatArray?,
        specHarsh: FloatArray?,
        specFlux: FloatArray?,
        specVocal: FloatArray?,
        specChroma: FloatArray?,
        midVocEnv: FloatArray? = null,
        sideVocEnv: FloatArray? = null,
        hasStereo: Boolean = false,
        downbeats: List<Long> = emptyList(),
    ): SpectralBarsResult {
        if (specTimeMs == null || specChroma == null || specTimeMs.isEmpty() || specChroma.size < 12) {
            return SpectralBarsResult("", "", 0.0, emptyList(), emptyList())
        }
        val specCount = minOf(
            specTimeMs.size,
            specHarsh?.size ?: Int.MAX_VALUE,
            specFlux?.size ?: Int.MAX_VALUE,
            specVocal?.size ?: Int.MAX_VALUE,
            specChroma.size / 12,
        )
        if (specCount <= 0) return SpectralBarsResult("", "", 0.0, emptyList(), emptyList())

        // Tonalidad global ponderando el cuerpo central de la pista (fuera de intros/outros silenciosos).
        val globalChromaD = DoubleArray(12)
        val bodyLo = maxOf(introEndMs.toDouble(), durationMs * 0.10)
        val bodyHi = minOf(outroStartMs.toDouble(), durationMs * 0.90)
        var chromaWeightSum = 0.0
        for (s in 0 until specCount) {
            val t = specTimeMs[s].toDouble()
            val w = if (t in bodyLo..bodyHi) 1.0 else 0.35
            val base = s * 12
            for (pc in 0 until 12) {
                globalChromaD[pc] += specChroma[base + pc] * w
            }
            chromaWeightSum += w
        }
        val globalNorm = sqrt(globalChromaD.sumOf { it * it })
        val globalChroma = if (globalNorm > 1e-8) {
            globalChromaD.map { (it / globalNorm).toFloat() }
        } else emptyList()
        val keyRes = if (chromaWeightSum > 0.0 && globalNorm > 1e-8) {
            DjHarmonic.estimateKey(globalChromaD)
        } else DjHarmonic.KeyResult("", "", 0.0)

        // Segmentación en compases alineados al downbeat/rejilla local o ventanas de 2 s sin pulso.
        val bars = ArrayList<BarFeature>()
        val hasPulse = tempo.bpm != null && tempo.bpm > 20.0 && tempo.confidence >= 0.25
        val nominalPeriod = if (hasPulse) 60_000.0 / tempo.bpm!! else 500.0
        val barLenMs = if (hasPulse) (nominalPeriod * 4.0).coerceIn(1_200.0, 4_500.0) else 2_000.0

        val boundaries = ArrayList<Long>()
        if (hasPulse && downbeats.isNotEmpty()) {
            boundaries += downbeatBoundaries(downbeats, durationMs, barLenMs)
        } else {
            boundaries += 0L
        }
        var cur = if (downbeats.isNotEmpty() && hasPulse) durationMs else if (hasPulse) {
            val firstAligned = tempo.downbeatPhaseMs.coerceIn(0L, barLenMs.roundToLong())
            if (firstAligned >= 800L) firstAligned else (firstAligned + barLenMs.roundToLong()).coerceAtMost(durationMs)
        } else 2_000L
        while (cur < durationMs - 600L) {
            val snapped = if (hasPulse && tempo.grid.isNotEmpty()) {
                var gIdx = tempo.grid.binarySearch(cur)
                if (gIdx < 0) gIdx = -gIdx - 1
                val anchor = listOfNotNull(tempo.grid.getOrNull(gIdx - 1), tempo.grid.getOrNull(gIdx))
                    .minByOrNull { abs(it - cur) }
                if (anchor != null && abs(anchor - cur) <= nominalPeriod * 0.45) anchor else cur
            } else cur
            val nextB = snapped.coerceIn(boundaries.last() + 500L, durationMs)
            boundaries += nextB
            cur = nextB + barLenMs.roundToLong()
        }
        if (boundaries.last() < durationMs) {
            if (durationMs - boundaries.last() >= 500L || boundaries.size == 1) {
                boundaries += durationMs
            } else {
                boundaries[boundaries.lastIndex] = durationMs
            }
        }

        // Golpes de graves: subida de la envolvente de graves en ~30 ms, medida contra el nivel de graves de la canción
        // (`bassRef`). Un bombo sube casi todo su nivel de golpe; unos hi-hats o un bajo sostenido apenas la mueven.
        val riseFrames = (30.0 / frameMs).roundToInt().coerceAtLeast(1)
        val bassHits = FloatArray(n) { k -> if (k < riseFrames) 0f else (bassEnv[k] - bassEnv[k - riseFrames]).coerceAtLeast(0f) }
        val hitRef = bassRef
        val hitWin = (35.0 / frameMs).roundToInt().coerceAtLeast(1)
        fun hitNear(ms: Double): Float {
            val c = (ms / frameMs).roundToInt()
            var m = 0f
            for (k in (c - hitWin).coerceAtLeast(1)..(c + hitWin).coerceAtMost(n - 1)) if (bassHits[k] > m) m = bassHits[k]
            return m
        }
        // Golpes agudos (subida de la envolvente de agudos): caja, hi-hats, el clic del bombo. Prueban que hay batería;
        // un bajo o un piano solos casi no los dan. Sin envolvente de agudos, la curva de golpes general.
        val highSrc = hatEnv?.takeIf { it.size >= n } ?: highEnv ?: onset
        val highHits = FloatArray(n) { k -> if (k < riseFrames || k >= highSrc.size) 0f else (highSrc[k] - highSrc[k - riseFrames]).coerceAtLeast(0f) }
        val highRef = run {
            val pos = FloatArray(n)
            var cnt = 0
            for (k in 0 until n) {
                val v = highHits[k]
                if (v > 0f) pos[cnt++] = v
            }
            if (cnt == 0) 0f else {
                java.util.Arrays.sort(pos, 0, cnt)
                pos[(cnt * 9) / 10]
            }
        }
        // Sin agudos de verdad (un bajo solo: lo que pasa del filtro de 24 dB/oct es residuo) no hay batería que probar.
        // Los golpes de batería llegan a ~−20 dB de los graves (×0,1); el residuo de un bajo, muy por debajo de ×0,02.
        // Nivel de los picos de agudos (percentil 97: golpes cortos como un clic o un hi-hat seco cuentan aunque el resto
        // del tiempo no haya agudos).
        val highLevel = hatEnv?.takeIf { it.size >= n }?.let { percentile(it, 0.97) }
            ?: highEnv?.let { percentile(it, 0.97) } ?: Float.MAX_VALUE
        val hasHighs = highLevel >= bassRef * 0.02f
        // Rasgo propio del bombo: el grave cae rápido tras el golpe (en ~120 ms baja al menos un 25 % desde su pico; un bajo sostenido cae ~10 %). Un
        // bajo o la mano izquierda de un piano sostienen la nota y no caen así.
        val decayFrames = (120.0 / frameMs).roundToInt().coerceAtLeast(2)
        val peakWin = (60.0 / frameMs).roundToInt().coerceAtLeast(1)
        fun decaysFast(ms: Double): Boolean {
            val c = (ms / frameMs).roundToInt()
            var peakIdx = -1
            var peak = 0f
            for (k in (c - hitWin).coerceAtLeast(0)..(c + peakWin).coerceAtMost(n - 1)) if (bassEnv[k] > peak) { peak = bassEnv[k]; peakIdx = k }
            if (peakIdx < 0 || peak <= 1e-6f) return false
            val after = bassEnv[(peakIdx + decayFrames).coerceAtMost(n - 1)]
            return after <= peak * 0.75f
        }
        fun kickOnBeatWithPeriod(sMs: Long, eMs: Long, anchor: Double, period: Double, allowEqualHalfBeat: Boolean): Double {
            var t = anchor + kotlin.math.ceil((sMs - anchor - period * 0.25) / period) * period
            var beats = 0
            var kicks = 0
            var drums = 0
            var onSum = 0.0
            var offSum = 0.0
            while (t < eMs - period * 0.25) {
                val on = hitNear(t)
                val off = hitNear(t + period * 0.5)
                onSum += on
                offSum += off
                val c = (t / frameMs).roundToInt()
                var hit = 0f
                for (k in (c - hitWin).coerceAtLeast(0)..(c + hitWin).coerceAtMost(n - 1)) if (highHits[k] > hit) hit = highHits[k]
                // Batería en el beat: golpe agudo (caja del 2 y el 4, hi-hat o el clic del bombo). Un bajo o un piano
                // solos no lo dan.
                val hasDrumHit = hasHighs && highRef > 1e-6f && hit >= highRef * 0.35f
                if (hasDrumHit) drums++
                val offOk = allowEqualHalfBeat || on >= off * 0.8f
                // En EDM/reguetón con sub-grave 808 sostenido, el grave tarda >120 ms en caer aunque hay golpe fuerte + batería.
                val strongSubKick = hasDrumHit && on >= hitRef * 0.32f && bassEnv[c.coerceIn(0, n - 1)] >= hitRef * 0.45f
                val kick = on >= hitRef * 0.30f && offOk && (decaysFast(t) || strongSubKick)
                if (kick) kicks++
                beats++
                t += period
            }
            if (beats == 0 || onSum <= 1e-9) return 0.0
            val kickRate = (kicks.toDouble() / beats / 0.5).coerceAtMost(1.0)
            val drumRate = drums.toDouble() / beats
            val offRatio = offSum / onSum
            if (!allowEqualHalfBeat && offRatio >= 0.85 && drums < beats * 0.6) return 0.0
            if (allowEqualHalfBeat && drumRate < 0.45) return 0.0
            val contrast = if (allowEqualHalfBeat) 0.92 else (1.0 - 0.35 * offRatio).coerceIn(0.0, 1.0)
            return (kickRate * (0.4 + 0.6 * drumRate) * contrast).coerceIn(0.0, 1.0)
        }
        fun kickOnBeat(sMs: Long, eMs: Long): Double {
            if (!hasPulse || hitRef <= 1e-6f) return 0.0
            // Beats del compás sobre la rejilla: desde el ancla anterior y con el periodo local entre las dos anclas que
            // rodean el compás (con deriva o anclas escasas, el periodo global se saldría de la ventana de ±35 ms).
            var period = nominalPeriod
            val anchor = if (tempo.grid.isNotEmpty()) {
                var gIdx = tempo.grid.binarySearch(sMs)
                if (gIdx < 0) gIdx = -gIdx - 1
                val prev = tempo.grid.getOrNull(gIdx - 1)
                val next = tempo.grid.getOrNull(gIdx)
                if (prev != null && next != null && next > prev) {
                    val beatsBetween = kotlin.math.round((next - prev) / nominalPeriod)
                    if (beatsBetween >= 1.0) {
                        val local = (next - prev) / beatsBetween
                        if (abs(local / nominalPeriod - 1.0) <= 0.03) period = local
                    }
                }
                (prev ?: next)!!.toDouble()
            } else tempo.beatPhaseMs.toDouble()
            val primary = kickOnBeatWithPeriod(sMs, eMs, anchor, period, allowEqualHalfBeat = false)
            // Half-time (< 92 BPM, p. ej. 77,5 BPM con pulso 4×4 real a 155): el bombo golpea también a mitad de periodo.
            if (period >= 650.0 && hasHighs) {
                val halfTime = kickOnBeatWithPeriod(sMs, eMs, anchor, period * 0.5, allowEqualHalfBeat = false)
                val halfEqual = kickOnBeatWithPeriod(sMs, eMs, anchor, period, allowEqualHalfBeat = true)
                return maxOf(primary, halfTime, halfEqual)
            }
            return primary
        }

        var specPtr = 0
        for (bi in 0 until boundaries.lastIndex) {
            val sMs = boundaries[bi]
            val eMs = boundaries[bi + 1]
            if (eMs <= sMs) continue
            val fLo = (sMs / frameMs).toInt().coerceIn(0, n - 1)
            val fHi = (eMs / frameMs).toInt().coerceIn(fLo + 1, n)
            val fCount = (fHi - fLo).coerceAtLeast(1)

            var lowSq = 0.0
            var midSq = 0.0
            var highSq = 0.0
            var fullSq = 0.0
            var kwSum = 0.0
            var onsetSum = 0.0
            var onsetMax = 0.0
            for (k in fLo until fHi) {
                val fv = fullEnv[k].toDouble()
                val bv = bassEnv[k].toDouble()
                val mv = midEnv?.getOrNull(k)?.toDouble() ?: fv * 0.55
                val hv = highEnv?.getOrNull(k)?.toDouble() ?: fv * 0.35
                fullSq += fv * fv
                lowSq += bv * bv
                midSq += mv * mv
                highSq += hv * hv
                if (kwEnv != null && k < kwEnv.size) kwSum += kwEnv[k]
                val ov = onset[k].toDouble()
                onsetSum += ov
                if (ov > onsetMax) onsetMax = ov
            }
            val barBassRms = sqrt(lowSq / fCount)
            val barMidRms = sqrt(midSq / fCount)
            val barHighRms = sqrt(highSq / fCount)
            val barKwMs = if (kwEnv != null) kwSum / fCount else (fullSq / fCount)
            val barLufs = if (barKwMs <= 1e-12) -60.0 else (-0.691 + 10.0 * log10(barKwMs)).coerceIn(-60.0, 6.0)

            while (specPtr < specCount && specTimeMs[specPtr] < sMs) specPtr++
            var spEnd = specPtr
            var hSum = 0.0
            var fFlux = 0.0
            var vSum = 0.0
            var spN = 0
            val barChromaD = DoubleArray(12)
            while (spEnd < specCount && specTimeMs[spEnd] < eMs) {
                if (specHarsh != null) hSum += specHarsh[spEnd]
                if (specFlux != null) fFlux += specFlux[spEnd]
                if (specVocal != null) vSum += specVocal[spEnd]
                val base = spEnd * 12
                for (pc in 0 until 12) barChromaD[pc] += specChroma[base + pc]
                spN++
                spEnd++
            }
            specPtr = spEnd
            val harshness = if (spN > 0) (hSum / spN).coerceIn(0.0, 2.0) else 0.15
            val fluxMean = if (spN > 0) (fFlux / spN) else 0.0
            val vocalRatio = if (spN > 0) (vSum / spN).coerceIn(0.0, 1.0) else 0.25
            val bcNorm = sqrt(barChromaD.sumOf { it * it })
            val barChroma = if (bcNorm > 1e-8) barChromaD.map { (it / bcNorm).toFloat() } else emptyList()

            val bassRel = (barBassRms / bassRef.toDouble().coerceAtLeast(1e-4)).coerceIn(0.0, 1.25) / 1.25
            val onsetRel = ((onsetSum / fCount) / (onsetRef.toDouble().coerceAtLeast(0.05) * 0.85)).coerceIn(0.0, 1.25) / 1.25
            val fluxRel = (fluxMean / 0.45).coerceIn(0.0, 1.0)
            val tempoW = if (hasPulse) tempo.confidence.coerceIn(0.0, 1.0) else 0.10
            val kickSteady = (0.45 * tempoW * bassRel.coerceAtLeast(0.15) + 0.35 * bassRel + 0.20 * onsetRel).coerceIn(0.0, 1.0)
            val drumEnergy = (0.40 * onsetRel + 0.35 * bassRel + 0.25 * fluxRel).coerceIn(0.0, 1.0)
            val localBpm = if (hasPulse) (240_000.0 / (eMs - sMs)).coerceIn(tempo.bpm!! * 0.85, tempo.bpm * 1.15) else 0.0
            val vocalPresence = if (midVocEnv != null && midVocEnv.size >= fHi) {
                var midSum = 0.0
                var sideSum = 0.0
                val stepSub = max(1, (120.0 / frameMs).roundToInt())
                val subMeans = ArrayList<Double>((fCount / stepSub) + 1)
                var subAcc = 0.0
                var subN = 0
                for (k in fLo until fHi) {
                    val mv = midVocEnv[k].toDouble()
                    val sv = sideVocEnv?.getOrNull(k)?.toDouble() ?: 0.0
                    midSum += mv
                    sideSum += sv
                    subAcc += mv
                    subN++
                    if (subN == stepSub) {
                        subMeans += subAcc / subN
                        subAcc = 0.0
                        subN = 0
                    }
                }
                if (subN > 0) subMeans += subAcc / subN
                val midMean = midSum / fCount
                val sideMean = sideSum / fCount
                val centerClue = if (hasStereo && (midMean + sideMean) > 1e-6 && sideMean > 1e-7) {
                    val centerShare = midMean / (midMean + sideMean)
                    ((centerShare - 0.52) / 0.36).coerceIn(0.0, 1.0)
                } else {
                    vocalRatio
                }
                val modClue = if (subMeans.size >= 3 && midMean > 1e-6) {
                    val avg = subMeans.average()
                    val variance = subMeans.sumOf { (it - avg) * (it - avg) } / subMeans.size
                    val modIdx = sqrt(variance) / (avg + 1e-6)
                    ((modIdx - 0.14) / 0.45).coerceIn(0.0, 1.0)
                } else {
                    0.35
                }
                (0.42 * vocalRatio + 0.33 * centerClue + 0.25 * modClue).coerceIn(0.0, 1.0)
            } else -1.0

            bars += BarFeature(
                startMs = sMs,
                endMs = eMs,
                localBpm = localBpm,
                lufs = barLufs,
                lowRms = barBassRms,
                midRms = barMidRms,
                highRms = barHighRms,
                kickSteady = kickSteady,
                drumEnergy = drumEnergy,
                harshness = harshness,
                vocalRatio = vocalRatio,
                chroma = barChroma,
                kickOnBeat = kickOnBeat(sMs, eMs),
                vocalPresence = vocalPresence,
            )
        }
        return SpectralBarsResult(keyRes.keyName, keyRes.camelot, keyRes.confidence, globalChroma, bars)
    }

    private fun detectIntroEnd(smoothFull: FloatArray, refLevel: Float, frameMs: Double, durationMs: Long): Long {
        val threshold = refLevel * 0.22f
        val sustain = ((450.0 / frameMs).roundToInt()).coerceIn(3, 60)
        val maxSearch = minOf(smoothFull.size - sustain, (smoothFull.size * 0.45).toInt())
        for (i in 0..maxSearch) {
            var ok = true
            for (k in 0 until sustain) {
                if (smoothFull[i + k] < threshold) { ok = false; break }
            }
            if (ok) {
                val ms = (i * frameMs).roundToLong()
                return if (ms < 600L) 0L else ms.coerceAtMost(durationMs)
            }
        }
        return 0L
    }

    private fun detectOutroStart(
        smoothFull: FloatArray,
        refLevel: Float,
        frameMs: Double,
        durationMs: Long,
        introEndMs: Long,
    ): Long {
        val threshold = refLevel * 0.20f
        val sustain = ((350.0 / frameMs).roundToInt()).coerceIn(3, 50)
        for (i in smoothFull.lastIndex downTo sustain) {
            var ok = true
            for (k in 0 until sustain) {
                if (smoothFull[i - k] < threshold) { ok = false; break }
            }
            if (ok) {
                val ms = ((i + 1) * frameMs).roundToLong() + 300L
                return if (ms >= durationMs - 800L) durationMs else ms.coerceIn(introEndMs, durationMs)
            }
        }
        return durationMs
    }

    private fun detectDropMs(
        smoothFull: FloatArray,
        smoothBass: FloatArray,
        refLevel: Float,
        bassRef: Float,
        frameMs: Double,
        durationMs: Long,
        introEndMs: Long,
        outroStartMs: Long,
    ): Long {
        if (durationMs <= 45_000L) return introEndMs
        val winBefore = ((2_500.0 / frameMs).roundToInt()).coerceAtLeast(10)
        val winAfter = ((4_500.0 / frameMs).roundToInt()).coerceAtLeast(20)
        val minFrame = maxOf((introEndMs / frameMs).toInt(), (5_000.0 / frameMs).toInt(), winBefore)
        val maxLimitMs = minOf((durationMs * 0.65).toLong(), outroStartMs - 25_000L)
        val maxFrame = minOf(smoothFull.size - winAfter - 1, (maxLimitMs / frameMs).toInt())
        if (maxFrame <= minFrame) return introEndMs

        val pref = DoubleArray(smoothFull.size + 1)
        val prefBass = DoubleArray(smoothBass.size + 1)
        for (i in smoothFull.indices) {
            pref[i + 1] = pref[i] + smoothFull[i]
            prefBass[i + 1] = prefBass[i] + smoothBass[i]
        }

        val step = (200.0 / frameMs).roundToInt().coerceAtLeast(1)
        var bestFrame = minFrame
        var bestScore = Double.NEGATIVE_INFINITY
        var i = minFrame
        while (i <= maxFrame) {
            val bFull = (pref[i] - pref[i - winBefore]) / winBefore
            val aFull = (pref[i + winAfter] - pref[i]) / winAfter
            val bBass = (prefBass[i] - prefBass[i - winBefore]) / winBefore
            val aBass = (prefBass[i + winAfter] - prefBass[i]) / winAfter

            val contrast = ((aFull - bFull) / refLevel).coerceAtLeast(0.0) +
                1.35 * ((aBass - bBass) / bassRef).coerceAtLeast(0.0)
            val level = 0.65 * (aFull / refLevel) + 0.55 * (aBass / bassRef)
            val posFrac = i.toDouble() / smoothFull.size
            val posBias = 1.0 - 0.55 * abs(posFrac - 0.28)
            val score = (contrast * 1.4 + level) * posBias
            if (score > bestScore) {
                bestScore = score
                bestFrame = i
            }
            i += step
        }
        return (bestFrame * frameMs).roundToLong().coerceIn(introEndMs, durationMs)
    }

    /** Por debajo de esto (parte de la canción con pulso regular), la rejilla de la IA no se usa. */
    private const val MIN_NEURAL_COVERAGE = 0.25
    private val NEURAL_BPM_RANGE = 55.0..215.0

    private class TempoResult(
        val bpm: Double?,
        val confidence: Double,
        val beatPhaseMs: Long,
        val downbeatPhaseMs: Long,
        val grid: List<Long> = emptyList(),
        /** Cuánto se parece la curva de golpes a sí misma un beat después (0..1). */
        val clarity: Double = 0.0,
        /** Qué parte de los saltos entre anclas de la rejilla caen en un número entero de beats (0..1). */
        val steadiness: Double = 0.0,
    ) {
        val quality: Double get() = if (bpm == null) clarity * 0.5 else clarity * (0.5 + 0.5 * steadiness)
        fun describe() = "%s c=%.3f s=%.2f fiab=%.2f".format(bpm?.let { "%.2f".format(it) } ?: "?", clarity, steadiness, confidence)
    }

    private fun normalizeOnset(raw: FloatArray, frameMs: Double): FloatArray {
        val n = raw.size
        val onset = FloatArray(n)
        val localAvg = movingAverage(raw, ((150.0 / frameMs).roundToInt()).coerceIn(3, 30))
        var maxOnset = 1e-6f
        for (i in 1 until n) {
            val v = (raw[i] - localAvg[i] * 0.65f).coerceAtLeast(0f)
            onset[i] = v
            if (v > maxOnset) maxOnset = v
        }
        for (i in 1 until n) onset[i] /= maxOnset
        return onset
    }

    /** Saltos entre anclas consecutivas (≤ 3 trozos) que caen a ±8 % de un número entero de beats. */
    private fun steadiness(grid: List<Long>, periodMs: Double): Double {
        var pairs = 0
        var good = 0
        for (i in 1 until grid.size) {
            val d = (grid[i] - grid[i - 1]).toDouble()
            if (d > GRID_CHUNK_MS * 3.5) continue
            pairs++
            val beats = d / periodMs
            if (abs(beats - kotlin.math.round(beats)) <= 0.08) good++
        }
        return if (pairs == 0) 0.0 else good.toDouble() / pairs
    }

    private data class AutocorrWindowResult(
        val bpm: Double,
        val clarity: Double,
        val clarityConf: Double,
        val peakRatio: Double,
    )

    private fun scoreAutocorrWindow(
        onset: FloatArray,
        frameMs: Double,
        offset: Int,
        winLen: Int,
    ): AutocorrWindowResult? {
        val minLag = ((60_000.0 / (MAX_BPM * 2.0)) / frameMs).toInt().coerceAtLeast(4)
        val maxLag = ((60_000.0 / (MIN_BPM * 0.5)) / frameMs).toInt().coerceAtMost(winLen / 2)
        if (maxLag <= minLag + 4) return null

        var mean = 0.0
        for (k in 0 until winLen) mean += onset[offset + k]
        mean /= winLen
        val centered = DoubleArray(winLen) { onset[offset + it] - mean }
        var ac0 = 0.0
        for (k in 0 until winLen) ac0 += centered[k] * centered[k]
        ac0 /= winLen
        if (ac0 <= 1e-12) return null
        val ac = DoubleArray(maxLag + 1)
        val absAc = ArrayList<Double>(maxLag - minLag + 1)
        for (lag in minLag..maxLag) {
            var sum = 0.0
            val count = winLen - lag
            if (count <= 0) continue
            for (k in 0 until count) {
                sum += centered[k] * centered[k + lag]
            }
            val v = sum / count
            ac[lag] = v
            absAc += abs(v)
        }
        if (absAc.isEmpty()) return null
        absAc.sort()
        val medianAbsAc = absAc[absAc.size / 2].coerceAtLeast(ac0 * 0.008)

        fun interpAc(lag: Double): Double {
            val lo = lag.toInt()
            if (lo < minLag || lo + 1 > maxLag) return 0.0
            val frac = lag - lo
            return ac[lo] * (1.0 - frac) + ac[lo + 1] * frac
        }

        fun combScore(bpm: Double): Double {
            val lag1 = (60_000.0 / bpm) / frameMs
            val lag2 = lag1 * 2.0
            val raw = interpAc(lag1) + 0.45 * interpAc(lag2)
            val octDist = ln(bpm / PREFERRED_CENTER_BPM) / ln(2.0)
            val prior = exp(-0.5 * (octDist / 0.58).pow(2))
            return raw * prior
        }

        var bestBpm = PREFERRED_CENTER_BPM
        var bestScore = -1.0
        var b = MIN_BPM
        while (b <= MAX_BPM) {
            val s = combScore(b)
            if (s > bestScore) {
                bestScore = s
                bestBpm = b
            }
            b += 0.5
        }
        if (bestScore <= 1e-7) return null

        var fineBpm = bestBpm
        var fineScore = bestScore
        var cand = (bestBpm - 1.5).coerceAtLeast(MIN_BPM)
        val fineEnd = (bestBpm + 1.5).coerceAtMost(MAX_BPM)
        while (cand <= fineEnd) {
            val s = combScore(cand)
            if (s > fineScore) {
                fineScore = s
                fineBpm = cand
            }
            cand += 0.1
        }
        var finest = fineBpm
        var finestScore = fineScore
        cand = (fineBpm - 0.1).coerceAtLeast(MIN_BPM)
        while (cand <= (fineBpm + 0.1).coerceAtMost(MAX_BPM)) {
            val s = combScore(cand)
            if (s > finestScore) {
                finestScore = s
                finest = cand
            }
            cand += 0.01
        }
        val roundedBpm = (finest * 100.0).roundToInt() / 100.0
        val lagBest = (60_000.0 / finest) / frameMs
        val rawPeak = (interpAc(lagBest) + interpAc(lagBest * 2.0)) / 2.0
        val clarity = (rawPeak / ac0).coerceIn(-1.0, 1.0)
        val clarityConf = ((clarity - CLARITY_FLOOR) / CLARITY_SPAN).coerceIn(0.0, 1.0)
        val peakRatio = rawPeak / medianAbsAc
        return AutocorrWindowResult(roundedBpm, clarity, clarityConf, peakRatio)
    }

    private fun estimateTempo(
        onset: FloatArray,
        bassEnv: FloatArray,
        frameMs: Double,
        startFrame: Int,
        endFrame: Int,
    ): TempoResult {
        val activeLen = endFrame - startFrame
        if (activeLen < (6_000.0 / frameMs).toInt()) {
            return TempoResult(null, 0.0, 0L, 0L)
        }
        val primaryLen = minOf(activeLen, (90_000.0 / frameMs).toInt())
        val primaryOffset = startFrame + ((activeLen - primaryLen) / 3).coerceAtLeast(0)
        var best = scoreAutocorrWindow(onset, frameMs, primaryOffset, primaryLen)

        // Si la ventana central cae en un puente lento/rubato, probamos ventanas focalizadas de ~45 s (estribillos/drops).
        val subLen = (45_000.0 / frameMs).toInt()
        if ((best == null || best.clarityConf < 0.18) && activeLen > subLen + (10_000.0 / frameMs).toInt()) {
            val maxSubOff = (endFrame - subLen).coerceAtLeast(startFrame)
            for (frac in doubleArrayOf(0.18, 0.48, 0.74)) {
                val off = (startFrame + (activeLen * frac).toInt() - subLen / 2).coerceIn(startFrame, maxSubOff)
                val cand = scoreAutocorrWindow(onset, frameMs, off, subLen) ?: continue
                if (best == null || cand.clarityConf > best.clarityConf ||
                    (cand.clarityConf == best.clarityConf && cand.peakRatio > best.peakRatio)
                ) {
                    best = cand
                }
            }
        }
        if (best == null || best.clarity < 0.025 || (best.clarityConf < 0.12 && best.peakRatio < 2.2)) {
            return TempoResult(null, best?.clarityConf ?: 0.0, 0L, 0L, clarity = best?.clarity ?: 0.0)
        }
        val roundedBpm = best.bpm
        val clarity = best.clarity
        val clarityConf = best.clarityConf

        val periodFrames = (60_000.0 / roundedBpm) / frameMs
        val periodInt = periodFrames.roundToInt().coerceAtLeast(1)
        var bestPhase = 0
        var bestPhaseEnergy = -1.0
        for (phi in 0 until periodInt) {
            var e = 0.0
            var k = 0
            while (true) {
                val idx = startFrame + phi + (k * periodFrames).roundToInt()
                if (idx >= endFrame - 1) break
                val peak = maxOf(onset[idx], 0.65f * onset[(idx - 1).coerceAtLeast(0)], 0.65f * onset[idx + 1])
                e += peak + 0.25f * bassEnv[idx]
                k++
            }
            if (e > bestPhaseEnergy) {
                bestPhaseEnergy = e
                bestPhase = phi
            }
        }

        // Estimación de downbeat (compás 4/4): qué beat de cada 4 concentra más golpe/energía.
        var bestBarOffset = 0
        var bestBarEnergy = -1.0
        for (barBeat in 0..3) {
            var e = 0.0
            var bar = 0
            while (true) {
                val idx = startFrame + bestPhase + ((bar * 4 + barBeat) * periodFrames).roundToInt()
                if (idx >= endFrame - 1) break
                e += bassEnv[idx] + 0.6 * onset[idx]
                bar++
            }
            if (e > bestBarEnergy) {
                bestBarEnergy = e
                bestBarOffset = barBeat
            }
        }

        val beatPhaseMs = ((startFrame + bestPhase) * frameMs).roundToLong() % (60_000.0 / roundedBpm).roundToLong().coerceAtLeast(1L)
        val barPeriodMs = (4.0 * 60_000.0 / roundedBpm).roundToLong().coerceAtLeast(1L)
        val downbeatPhaseMs = ((startFrame + bestPhase + (bestBarOffset * periodFrames).roundToInt()) * frameMs).roundToLong() % barPeriodMs

        // Rejilla: primero libre; luego se ajusta una recta a toda la canción (tempo exacto y la fase del beat que
        // manda) y se vuelve a buscar cada ancla cerca de esa recta, para que ninguna caiga en el contratiempo.
        val periodMs0 = 60_000.0 / roundedBpm
        val free = localGrid(onset, frameMs, startFrame, endFrame, periodFrames)
        val fit = fitBeatLine(free, periodMs0)
        val periodMs = fit?.second ?: periodMs0
        val grid = if (fit != null) {
            localGrid(onset, frameMs, startFrame, endFrame, periodMs / frameMs, line = fit.first to periodMs)
        } else free
        val bpmOut = (60_000.0 / periodMs * 100.0).roundToInt() / 100.0
        val steady = steadiness(grid, periodMs)
        if (clarityConf < 0.12 && (fit == null || steady < 0.52 || grid.size < 8)) {
            return TempoResult(null, clarityConf, 0L, 0L, clarity = clarity, steadiness = steady)
        }
        PROBE?.invoke("bpm %.2f→%.2f fr[".format(roundedBpm, bpmOut) + grid.zipWithNext { x, y -> val bt = (y - x) / periodMs; "%.2f".format(bt - kotlin.math.round(bt)) }.joinToString(" ") + "]")
        val (beatPhaseOut, downbeatOut) = if (fit != null) {
            val a = fit.first
            val beatPhase = ((a % periodMs) + periodMs) % periodMs
            // El tiempo fuerte: de cada cuatro beats de la recta, el que más golpe y graves lleva.
            var bestBar = 0
            var bestE = -1.0
            for (barBeat in 0..3) {
                var e = 0.0
                var k = 0
                while (true) {
                    val idx = ((beatPhase + (k * 4 + barBeat) * periodMs) / frameMs).roundToInt()
                    if (idx >= endFrame - 1) break
                    if (idx >= startFrame) e += bassEnv[idx] + 0.6 * onset[idx]
                    k++
                }
                if (e > bestE) { bestE = e; bestBar = barBeat }
            }
            beatPhase.roundToLong() to (beatPhase + bestBar * periodMs).roundToLong() % (periodMs * 4.0).roundToLong().coerceAtLeast(1L)
        } else beatPhaseMs to downbeatPhaseMs
        // Fiabilidad: pulso claro y, sobre todo, una rejilla que se mantiene toda la canción (con muchas anclas que caen
        // justas, aunque la curva de golpes sea floja por la voz, los beats están ahí).
        val steadyConf = ((steady - 0.5) / 0.45).coerceIn(0.0, 1.0) * (grid.size / 12.0).coerceAtMost(1.0)
        val confidence = (0.55 * clarityConf + 0.65 * steadyConf + 0.1).coerceIn(0.0, 1.0)
        return TempoResult(bpmOut, confidence, beatPhaseOut, downbeatOut, grid, clarity, steady)
    }

    /**
     * Recta de beats `t = a + k·P` que mejor pasa por las anclas: la fase que comparten la mayoría (las de contratiempo
     * fuera) y el periodo exacto por mínimos cuadrados. Null con pocas anclas o si el periodo se aleja más de un 2 %.
     */
    private fun fitBeatLine(grid: List<Long>, periodMs: Double): Pair<Double, Double>? {
        if (grid.size < 4) return null
        var sx = 0.0
        var sy = 0.0
        for (t in grid) {
            val ang = 2.0 * PI * ((t % periodMs) / periodMs)
            sx += kotlin.math.cos(ang)
            sy += kotlin.math.sin(ang)
        }
        val phase = ((kotlin.math.atan2(sy, sx) / (2.0 * PI)) * periodMs).let { if (it < 0) it + periodMs else it }
        fun circDist(t: Long, ph: Double, p: Double): Double {
            val d = ((t - ph) % p + p) % p
            return minOf(d, p - d)
        }
        var inliers = grid.filter { circDist(it, phase, periodMs) <= 0.2 * periodMs }
        if (inliers.size < 3) return null
        var a = phase
        var p = periodMs
        repeat(2) {
            val ks = inliers.map { kotlin.math.round((it - a) / p) }
            val n = ks.size.toDouble()
            val mk = ks.sum() / n
            val mt = inliers.sumOf { it.toDouble() } / n
            var cov = 0.0
            var varK = 0.0
            for (i in ks.indices) {
                cov += (ks[i] - mk) * (inliers[i] - mt)
                varK += (ks[i] - mk) * (ks[i] - mk)
            }
            if (varK <= 0.0) return null
            val newP = cov / varK
            if (abs(newP / periodMs - 1.0) > 0.02) return null
            a = mt - newP * mk
            p = newP
            val keep = grid.filter { t ->
                val k = kotlin.math.round((t - a) / p)
                abs(t - (a + k * p)) <= 0.15 * p
            }
            if (keep.size < 3) return null
            inliers = keep
        }
        return a to p
    }

    /**
     * Un beat por cada trozo de [GRID_CHUNK_MS]: la fase que mejor cae sobre los golpes de ese trozo, con el periodo
     * global. Los trozos sin pulso claro (puentes, parones) se saltan.
     */
    private fun localGrid(
        onset: FloatArray,
        frameMs: Double,
        startFrame: Int,
        endFrame: Int,
        periodFrames: Double,
        /** Recta de beats (fase y periodo en ms): si se da, cada ancla se busca a ±20 % de beat de ella. */
        line: Pair<Double, Double>? = null,
    ): List<Long> {
        val periodInt = periodFrames.roundToInt().coerceAtLeast(2)
        val chunk = (GRID_CHUNK_MS / frameMs).roundToInt().coerceAtLeast(periodInt * 4)
        val grid = ArrayList<Long>()
        var c0 = maxOf(1, startFrame)
        while (c0 + periodInt * 4 < endFrame - 1) {
            val c1 = minOf(endFrame - 1, c0 + chunk)
            var bestPhi = 0
            var best = -1.0
            var total = 0.0
            for (phi in 0 until periodInt) {
                var e = 0.0
                var k = 0
                while (true) {
                    val idx = c0 + phi + (k * periodFrames).roundToInt()
                    if (idx >= c1 - 1) break
                    e += maxOf(onset[idx], 0.7f * onset[idx - 1], 0.7f * onset[idx + 1])
                    k++
                }
                total += e
                if (e > best) {
                    best = e
                    bestPhi = phi
                }
            }
            val mean = total / periodInt
            if (line != null) {
                // Solo cerca de la recta: el beat que manda en la canción, no el contratiempo de este trozo.
                val (a, p) = line
                val c0Ms = c0 * frameMs
                val predMs = a + kotlin.math.ceil((c0Ms - a) / p) * p
                val predPhi = ((predMs - c0Ms) / frameMs)
                best = -1.0
                val reach = 0.2 * periodFrames
                for (phi in 0 until periodInt) {
                    var d = abs(phi - predPhi) % periodFrames
                    d = minOf(d, periodFrames - d)
                    if (d > reach) continue
                    var e = 0.0
                    var k = 0
                    while (true) {
                        val idx = c0 + phi + (k * periodFrames).roundToInt()
                        if (idx >= c1 - 1) break
                        e += maxOf(onset[idx], 0.7f * onset[idx - 1], 0.7f * onset[idx + 1])
                        k++
                    }
                    if (e > best) {
                        best = e
                        bestPhi = phi
                    }
                }
            }
            // Pulso claro: la mejor fase destaca bastante sobre la media de todas.
            if (mean > 1e-6 && best / mean >= (if (line != null) GRID_MIN_CONTRAST * 0.8 else GRID_MIN_CONTRAST)) {
                // Afinar dentro de la trama (10 ms) con el centro de masas de los golpes de ese trozo.
                var w = 0.0
                var m = 0.0
                var k = 0
                while (true) {
                    val idx = c0 + bestPhi + (k * periodFrames).roundToInt()
                    if (idx >= c1 - 1) break
                    val center = idx - (c0 + bestPhi + k * periodFrames)
                    for (d in -1..1) {
                        val v = onset[idx + d].toDouble()
                        w += v
                        m += v * (center + d)
                    }
                    k++
                }
                val shift = if (w > 1e-9) (m / w).coerceIn(-1.0, 1.0) else 0.0
                grid += ((c0 + bestPhi + shift) * frameMs).roundToLong()
            }
            c0 += chunk
        }
        return grid
    }

    private fun computeBeatStrength(
        onset: FloatArray,
        bassEnv: FloatArray,
        fullEnv: FloatArray,
        startFrame: Int,
        endFrame: Int,
        tempo: TempoResult,
    ): Double {
        var bassSum = 0.0
        var fullSum = 0.0
        var transientSum = 0.0
        val count = (endFrame - startFrame).coerceAtLeast(1)
        for (i in startFrame until endFrame) {
            bassSum += bassEnv[i]
            fullSum += fullEnv[i]
            transientSum += onset[i]
        }
        val bassShare = if (fullSum > 1e-6) (bassSum / fullSum).coerceIn(0.0, 1.0) else 0.0
        val pulseActivity = (transientSum / count * 4.5).coerceIn(0.0, 1.0)
        return (0.45 * tempo.confidence + 0.35 * pulseActivity + 0.20 * bassShare).coerceIn(0.0, 1.0)
    }

    private fun snapStatic(
        targetMs: Long,
        bpm: Double,
        downbeatPhaseMs: Long,
        beatPhaseMs: Long,
        minMs: Long,
        maxMs: Long,
    ): Long {
        val period = 60_000.0 / bpm
        val step = period * 4.0
        val k = kotlin.math.round((targetMs - downbeatPhaseMs) / step)
        val cand = (downbeatPhaseMs + k * step).roundToLong()
        if (cand in minMs..maxMs) return cand
        val kb = kotlin.math.round((targetMs - beatPhaseMs) / period)
        val candB = (beatPhaseMs + kb * period).roundToLong()
        return if (candB in minMs..maxMs) candB else targetMs.coerceIn(minMs, maxMs)
    }

    private fun movingAverage(data: FloatArray, halfWin: Int): FloatArray {
        val out = FloatArray(data.size)
        if (data.isEmpty()) return out
        val pref = DoubleArray(data.size + 1)
        for (i in data.indices) pref[i + 1] = pref[i] + data[i]
        for (i in data.indices) {
            val lo = (i - halfWin).coerceAtLeast(0)
            val hi = (i + halfWin).coerceAtMost(data.lastIndex)
            out[i] = ((pref[hi + 1] - pref[lo]) / (hi - lo + 1)).toFloat()
        }
        return out
    }

    private fun percentile(data: FloatArray, q: Double): Float {
        if (data.isEmpty()) return 0f
        val sorted = data.sortedArray()
        val idx = (q * sorted.lastIndex).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    private class FloatArrayBuilder(initialCapacity: Int = 2048) {
        private var buf = FloatArray(initialCapacity)
        var size = 0
            private set

        fun add(v: Float) {
            if (size == buf.size) buf = buf.copyOf(buf.size * 2)
            buf[size++] = v
        }

        fun toArray(): FloatArray = buf.copyOf(size)
    }
}
