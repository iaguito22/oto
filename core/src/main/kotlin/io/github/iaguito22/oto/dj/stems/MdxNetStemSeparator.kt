package io.github.iaguito22.oto.dj.stems

import io.github.iaguito22.oto.dj.DjDsp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Separador local de voz e instrumental sobre `UVR-MDX-NET-Inst_HQ_3.onnx`.
 *
 * Opera en `:core` sin depender directamente de ONNX Runtime: recibe una fábrica [runnerFactory]
 * provista por `:desktopApp` o `:app`, ejecuta la inferencia en un hilo dedicado de baja prioridad
 * (sin bloquear `Dispatchers.Default`), conserva `vocals + instrumental == mix` por sustracción
 * exacta en PCM y cancela cooperativamente ante *timeout* o salto de pista.
 */
class MdxNetStemSeparator(
    private val modelManager: StemModelManager,
    private val runnerFactory: (File) -> OnnxTensorRunner,
    private val idleCloseMs: Long = DEFAULT_IDLE_CLOSE_MS,
) : StemSeparator {
    private val mutex = Mutex()
    private val cache = object : LinkedHashMap<String, SeparatedStems>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SeparatedStems>?): Boolean = size > MAX_CACHE_ENTRIES
    }
    private val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inferenceExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "oto-onnx-stems").apply {
            isDaemon = true
            priority = (Thread.NORM_PRIORITY - 2).coerceAtLeast(Thread.MIN_PRIORITY)
        }
    }
    private val inferenceDispatcher = inferenceExecutor.asCoroutineDispatcher()

    @Volatile private var runner: OnnxTensorRunner? = null
    @Volatile private var runnerModelPath: String? = null
    @Volatile private var closed = false
    private var reusableScratch: ChunkScratch? = null
    private var idleJob: Job? = null

    init {
        modelManager.setOnDeleteListener { unload() }
    }

    override val isAvailable: Boolean get() = !closed && modelManager.isInstalled

    @Volatile private var measuredMsPerChunk: Long? = null
    override val msPerChunk: Long? get() = measuredMsPerChunk
    override val modelState: StateFlow<StemModelState> get() = modelManager.state

    override suspend fun separate(
        stereoPcm: FloatArray,
        sampleRate: Int,
        cacheKey: String?,
        timeoutMs: Long,
    ): SeparatedStems? {
        if (closed || stereoPcm.size < 4 || sampleRate <= 0) return null
        val modelFile = modelManager.modelPathIfReady() ?: return null
        if (!cacheKey.isNullOrBlank()) {
            synchronized(cache) { cache[cacheKey] }?.let { cached ->
                if (cached.sampleRate == sampleRate && cached.vocals.size == stereoPcm.size) return cached
            }
        }
        val cancelled = AtomicBoolean(false)
        return try {
            withTimeoutOrNull(timeoutMs.coerceAtLeast(1_000L)) {
                withContext(inferenceDispatcher) {
                    val activeJob = coroutineContext[Job]
                    val cancelHook = activeJob?.invokeOnCompletion { cause ->
                        if (cause != null) {
                            cancelled.set(true)
                            runCatching { runner?.cancelActive() }
                        }
                    }
                    try {
                        mutex.withLock {
                            coroutineContext.ensureActive()
                            if (closed || cancelled.get()) return@withLock null
                            if (!cacheKey.isNullOrBlank()) {
                                synchronized(cache) { cache[cacheKey] }?.let { cached ->
                                    if (cached.sampleRate == sampleRate && cached.vocals.size == stereoPcm.size) return@withLock cached
                                }
                            }
                            val activeRunner = ensureRunner(modelFile)
                            touchIdleClose()
                            val shape = activeRunner.inputShape
                            val dimF = shape.getOrNull(2)?.toInt()?.takeIf { it > 0 } ?: DEFAULT_DIM_F
                            val dimT = shape.getOrNull(3)?.toInt()?.takeIf { it > 0 } ?: DEFAULT_DIM_T
                            val nFft = dimF * 2
                            val scratch = reusableScratch?.takeIf {
                                it.nFft == nFft && it.hop == DEFAULT_HOP && it.dimF == dimF && it.dimT == dimT
                            } ?: ChunkScratch(nFft, DEFAULT_HOP, dimF, dimT, cachedFftAndWindow(nFft).second).also {
                                reusableScratch = it
                            }
                            val startedNs = System.nanoTime()
                            val result = separateWithRunner(
                                stereoPcm = stereoPcm,
                                sampleRate = sampleRate,
                                runner = activeRunner,
                                isCancelled = { cancelled.get() || closed || activeJob?.isCancelled == true },
                                scratch = scratch,
                            ) ?: return@withLock null
                            recordTiming(stereoPcm.size / 2, sampleRate, (System.nanoTime() - startedNs) / 1_000_000L)
                            if (!cacheKey.isNullOrBlank()) {
                                synchronized(cache) { cache[cacheKey] = result }
                            }
                            result
                        }
                    } catch (c: CancellationException) {
                        cancelled.set(true)
                        runCatching { runner?.cancelActive() }
                        throw c
                    } catch (_: Throwable) {
                        null
                    } finally {
                        cancelHook?.dispose()
                    }
                }
            }.also { res ->
                if (res == null) {
                    cancelled.set(true)
                    runCatching { runner?.cancelActive() }
                }
            }
        } catch (c: CancellationException) {
            cancelled.set(true)
            runCatching { runner?.cancelActive() }
            throw c
        }
    }

    /**
     * Descarga de RAM la sesión nativa ONNX y la caché de stems respetando [mutex] (sin UAF JNI),
     * manteniendo vivo [idleScope] para futuras descargas del modelo en la misma sesión.
     */
    override fun unload() {
        idleJob?.cancel()
        idleJob = null
        synchronized(cache) { cache.clear() }
        runCatching { runner?.cancelActive() }
        if (closed) return
        idleScope.launch {
            mutex.withLock {
                runCatching { runner?.close() }
                runner = null
                runnerModelPath = null
                reusableScratch = null
                synchronized(cache) { cache.clear() }
            }
        }
    }

    override fun close() {
        closed = true
        modelManager.setOnDeleteListener(null)
        idleJob?.cancel()
        idleJob = null
        idleScope.cancel()
        runCatching { runner?.cancelActive() }
        // Adquiere el mutex antes de destruir la sesión nativa para impedir UAF si había un `session.run()` terminando.
        runCatching {
            runBlocking {
                withTimeoutOrNull(3_000L) {
                    mutex.withLock {
                        runCatching { runner?.close() }
                        runner = null
                        runnerModelPath = null
                        reusableScratch = null
                    }
                } ?: run {
                    runCatching { runner?.close() }
                    runner = null
                    runnerModelPath = null
                    reusableScratch = null
                }
            }
        }
        synchronized(cache) { cache.clear() }
        runCatching { inferenceDispatcher.close() }
        runCatching { inferenceExecutor.shutdownNow() }
    }

    /** Media móvil del coste por trozo; ventanas de menos de un trozo no cuentan (el relleno las encarece). */
    private fun recordTiming(frames: Int, sampleRate: Int, elapsedMs: Long) {
        val windowMs = frames * 1_000L / sampleRate.coerceAtLeast(1)
        if (windowMs < 4_000L) return
        val perChunk = elapsedMs / StemTiming.chunksFor(windowMs).coerceAtLeast(1)
        val prev = measuredMsPerChunk
        measuredMsPerChunk = if (prev == null) perChunk else (prev * 0.6 + perChunk * 0.4).toLong()
    }

    private fun ensureRunner(modelFile: File): OnnxTensorRunner {
        val path = modelFile.absolutePath
        val existing = runner
        if (existing != null && runnerModelPath == path) return existing
        runCatching { existing?.close() }
        val created = runnerFactory(modelFile)
        runner = created
        runnerModelPath = path
        return created
    }

    private fun touchIdleClose() {
        if (idleCloseMs <= 0L || closed) return
        idleJob?.cancel()
        idleJob = idleScope.launch {
            delay(idleCloseMs)
            mutex.withLock {
                runCatching { runner?.close() }
                runner = null
                runnerModelPath = null
                reusableScratch = null
                synchronized(cache) { cache.clear() }
            }
        }
    }

    companion object {
        const val MODEL_SAMPLE_RATE = 44_100
        const val DEFAULT_N_FFT = 6144
        const val DEFAULT_HOP = 1024
        const val DEFAULT_DIM_F = 3072
        const val DEFAULT_DIM_T = 256
        const val COMPENSATE = 1.035f
        private const val CHUNK_OVERLAP_FRAMES = 32 * DEFAULT_HOP
        private const val CHUNK_EDGE_TRIM = 8 * DEFAULT_HOP
        private const val MAX_CACHE_ENTRIES = 3
        private const val DEFAULT_IDLE_CLOSE_MS = 2 * 60_000L

        private val fftPlanCache = ConcurrentHashMap<Int, Pair<DjDsp.MixedRadixFft, DoubleArray>>()

        private fun cachedFftAndWindow(nFft: Int): Pair<DjDsp.MixedRadixFft, DoubleArray> =
            fftPlanCache.computeIfAbsent(nFft) { size ->
                DjDsp.MixedRadixFft(size) to hannWindow(size)
            }

        internal class ChunkScratch(
            val nFft: Int,
            val hop: Int,
            val dimF: Int,
            val dimT: Int,
            window: DoubleArray? = null,
        ) {
            val paddedLen: Int = (dimT - 1) * hop + nFft
            val chunkFrames: Int = (dimT - 1) * hop
            val padL = DoubleArray(paddedLen)
            val padR = DoubleArray(paddedLen)
            val accL = DoubleArray(paddedLen)
            val accR = DoubleArray(paddedLen)
            val winNorm = DoubleArray(paddedLen).also { wn ->
                val w = window ?: hannWindow(nFft)
                for (t in 0 until dimT) {
                    val base = t * hop
                    for (n in 0 until nFft) {
                        val wnVal = w[n]
                        wn[base + n] += wnVal * wnVal
                    }
                }
            }
            val re = DoubleArray(nFft)
            val im = DoubleArray(nFft)
            val spec = FloatArray(4 * dimF * dimT)
            // Bloque transpuesto de 16 tramas para evitar conflictos de caché L1 (paso de 1024 B).
            val tile = FloatArray(4 * TILE_T * dimF)
            val outL = FloatArray(chunkFrames)
            val outR = FloatArray(chunkFrames)
        }

        private const val TILE_T = 16

        internal fun separateWithRunner(
            stereoPcm: FloatArray,
            sampleRate: Int,
            runner: OnnxTensorRunner,
            compensate: Float = COMPENSATE,
        ): SeparatedStems = separateWithRunner(
            stereoPcm = stereoPcm,
            sampleRate = sampleRate,
            runner = runner,
            compensate = compensate,
            isCancelled = { false },
        ) ?: SeparatedStems(
            vocals = FloatArray(stereoPcm.size),
            instrumental = stereoPcm.copyOf(),
            sampleRate = sampleRate,
        )

        internal fun separateWithRunner(
            stereoPcm: FloatArray,
            sampleRate: Int,
            runner: OnnxTensorRunner,
            compensate: Float = COMPENSATE,
            isCancelled: () -> Boolean,
            scratch: ChunkScratch? = null,
        ): SeparatedStems? {
            if (isCancelled()) return null
            val shape = runner.inputShape
            val dimF = shape.getOrNull(2)?.toInt()?.takeIf { it > 0 } ?: DEFAULT_DIM_F
            val dimT = shape.getOrNull(3)?.toInt()?.takeIf { it > 0 } ?: DEFAULT_DIM_T
            val nFft = dimF * 2
            val hop = DEFAULT_HOP

            val mix44k = if (sampleRate == MODEL_SAMPLE_RATE) stereoPcm
            else DjDsp.resampleStereo(stereoPcm, sampleRate, MODEL_SAMPLE_RATE)
            if (isCancelled()) return null

            val frames44k = mix44k.size / 2
            val left44k = FloatArray(frames44k) { i -> mix44k[i * 2] }
            val right44k = FloatArray(frames44k) { i -> mix44k[i * 2 + 1] }

            val chunkFrames = (dimT - 1) * hop
            val (fft, window) = cachedFftAndWindow(nFft)
            val work = scratch ?: ChunkScratch(nFft, hop, dimF, dimT, window)
            val tensorShape = longArrayOf(1L, 4L, dimF.toLong(), dimT.toLong())

            val instL = FloatArray(frames44k)
            val instR = FloatArray(frames44k)

            if (frames44k <= chunkFrames) {
                val paddedL = work.outL
                val paddedR = work.outR
                left44k.copyInto(paddedL, 0, 0, frames44k)
                right44k.copyInto(paddedR, 0, 0, frames44k)
                if (frames44k < chunkFrames) {
                    paddedL.fill(0f, frames44k, chunkFrames)
                    paddedR.fill(0f, frames44k, chunkFrames)
                }
                val spec = stftStereoChunk(paddedL, paddedR, nFft, hop, dimF, dimT, fft, window, work)
                if (isCancelled()) return null
                val outSpec = runner.run(spec, tensorShape)
                if (isCancelled()) return null
                istftStereoChunkInto(outSpec, dimF, dimT, nFft, hop, fft, window, frames44k, work, work.outL, work.outR)
                for (i in 0 until frames44k) {
                    instL[i] = work.outL[i] * compensate
                    instR[i] = work.outR[i] * compensate
                }
            } else {
                val overlap = CHUNK_OVERLAP_FRAMES.coerceAtMost(chunkFrames / 3)
                val trim = CHUNK_EDGE_TRIM.coerceAtMost(overlap / 3)
                val step = (chunkFrames - overlap).coerceAtLeast(hop * 16)
                val accW = FloatArray(frames44k)
                // Reutiliza los dos arrays de entrada entre todos los chunks en lugar de reasignarlos cada iteración.
                val chunkInL = FloatArray(chunkFrames)
                val chunkInR = FloatArray(chunkFrames)

                var start = 0
                var firstChunk = true
                while (start < frames44k) {
                    if (isCancelled()) return null
                    val available = min(chunkFrames, frames44k - start)
                    left44k.copyInto(chunkInL, 0, start, start + available)
                    right44k.copyInto(chunkInR, 0, start, start + available)
                    if (available < chunkFrames) {
                        chunkInL.fill(0f, available, chunkFrames)
                        chunkInR.fill(0f, available, chunkFrames)
                    }

                    val spec = stftStereoChunk(chunkInL, chunkInR, nFft, hop, dimF, dimT, fft, window, work)
                    if (isCancelled()) return null
                    val outSpec = runner.run(spec, tensorShape)
                    if (isCancelled()) return null
                    istftStereoChunkInto(outSpec, dimF, dimT, nFft, hop, fft, window, available, work, work.outL, work.outR)
                    val outL = work.outL
                    val outR = work.outR

                    val lastChunk = start + chunkFrames >= frames44k
                    val blendLen = (overlap - 2 * trim).coerceAtLeast(hop)
                    for (local in 0 until available) {
                        val global = start + local
                        if (!firstChunk && local < trim) continue
                        if (!lastChunk && local >= chunkFrames - trim) continue
                        var w = 1.0f
                        if (!firstChunk && local < trim + blendLen) {
                            val u = (local - trim).toDouble() / blendLen
                            w = (0.5 * (1.0 - cos(PI * u))).toFloat()
                        } else if (!lastChunk && local >= chunkFrames - trim - blendLen) {
                            val u = (chunkFrames - trim - local).toDouble() / blendLen
                            w = (0.5 * (1.0 - cos(PI * u))).toFloat()
                        }
                        instL[global] += outL[local] * compensate * w
                        instR[global] += outR[local] * compensate * w
                        accW[global] += w
                    }
                    if (lastChunk) break
                    firstChunk = false
                    start += step
                }
                for (i in 0 until frames44k) {
                    val w = accW[i]
                    if (w > 1e-6f) {
                        instL[i] /= w
                        instR[i] /= w
                    } else {
                        instL[i] = left44k[i]
                        instR[i] = right44k[i]
                    }
                }
            }

            if (isCancelled()) return null
            val inst44kStereo = FloatArray(frames44k * 2)
            for (i in 0 until frames44k) {
                inst44kStereo[i * 2] = instL[i]
                inst44kStereo[i * 2 + 1] = instR[i]
            }

            val instRaw = if (sampleRate == MODEL_SAMPLE_RATE) inst44kStereo
            else DjDsp.resampleStereo(inst44kStereo, MODEL_SAMPLE_RATE, sampleRate)

            // Asegura coincidencia exacta de tamaño y conservación estricta vocals + instrumental == mix.
            val inst = if (instRaw.size == stereoPcm.size) instRaw else FloatArray(stereoPcm.size).also { dst ->
                instRaw.copyInto(dst, 0, 0, min(instRaw.size, dst.size))
            }
            val vocals = FloatArray(stereoPcm.size) { idx ->
                val v = stereoPcm[idx] - inst[idx]
                if (v.isFinite()) v else 0f
            }
            return SeparatedStems(vocals = vocals, instrumental = inst, sampleRate = sampleRate)
        }

        internal fun hannWindow(size: Int): DoubleArray =
            DoubleArray(size) { n -> 0.5 * (1.0 - cos(2.0 * PI * n / size)) }

        private fun reflectSample(arr: FloatArray, idx: Int): Double {
            val len = arr.size
            if (len <= 0) return 0.0
            if (len == 1) return arr[0].toDouble()
            var p = idx
            var guard = 0
            while ((p < 0 || p >= len) && guard++ < 16) {
                p = if (p < 0) -p else 2 * len - 2 - p
            }
            return arr[p.coerceIn(0, len - 1)].toDouble()
        }

        /**
         * STFT estéreo empaquetando L y R en una sola FFT compleja (`re = L*w, im = R*w`) y desempaquetando
         * por simetría hermítica: exactamente la mitad de FFTs que separar L y R por separado.
         */
        internal fun stftStereoChunk(
            left: FloatArray,
            right: FloatArray,
            nFft: Int,
            hop: Int,
            dimF: Int,
            dimT: Int,
            fft: DjDsp.MixedRadixFft,
            window: DoubleArray,
            scratch: ChunkScratch? = null,
        ): FloatArray {
            val pad = nFft / 2
            val chunkLen = max(left.size, right.size)
            val paddedLen = (dimT - 1) * hop + nFft
            val plane = dimF * dimT
            val out = scratch?.spec ?: FloatArray(4 * plane)
            if (chunkLen <= 0) {
                out.fill(0f)
                return out
            }
            val padL = scratch?.padL ?: DoubleArray(paddedLen)
            val padR = scratch?.padR ?: DoubleArray(paddedLen)
            for (i in 0 until paddedLen) {
                val src = i - pad
                padL[i] = if (src in left.indices) left[src].toDouble() else reflectSample(left, src)
                padR[i] = if (src in right.indices) right[src].toDouble() else reflectSample(right, src)
            }

            val re = scratch?.re ?: DoubleArray(nFft)
            val im = scratch?.im ?: DoubleArray(nFft)
            val tile = scratch?.tile ?: FloatArray(4 * TILE_T * dimF)
            val base2 = 2 * plane
            val base3 = 3 * plane
            val tileStride = TILE_T * dimF
            val tileC1 = tileStride
            val tileC2 = 2 * tileStride
            val tileC3 = 3 * tileStride

            var t0 = 0
            while (t0 < dimT) {
                val tBlock = min(TILE_T, dimT - t0)
                for (dt in 0 until tBlock) {
                    val t = t0 + dt
                    val base = t * hop
                    for (n in 0 until nFft) {
                        val w = window[n]
                        re[n] = padL[base + n] * w
                        im[n] = padR[base + n] * w
                    }
                    fft.transform(re, im, inverse = false)
                    val row = dt * dimF
                    tile[row] = re[0].toFloat()
                    tile[tileC1 + row] = 0f
                    tile[tileC2 + row] = im[0].toFloat()
                    tile[tileC3 + row] = 0f
                    for (f in 1 until dimF) {
                        val m = nFft - f
                        val ar = re[f]; val ai = im[f]
                        val br = re[m]; val bi = im[m]
                        tile[row + f] = (0.5 * (ar + br)).toFloat()
                        tile[tileC1 + row + f] = (0.5 * (ai - bi)).toFloat()
                        tile[tileC2 + row + f] = (0.5 * (ai + bi)).toFloat()
                        tile[tileC3 + row + f] = (0.5 * (br - ar)).toFloat()
                    }
                }
                // Vuelca en líneas de caché contiguas (16 floats = 64 B por plano y frecuencia).
                for (f in 0 until dimF) {
                    val outBase = f * dimT + t0
                    for (dt in 0 until tBlock) {
                        val src = dt * dimF + f
                        out[outBase + dt] = tile[src]
                        out[plane + outBase + dt] = tile[tileC1 + src]
                        out[base2 + outBase + dt] = tile[tileC2 + src]
                        out[base3 + outBase + dt] = tile[tileC3 + src]
                    }
                }
                t0 += tBlock
            }
            return out
        }

        /**
         * ISTFT estéreo en una sola IFFT compleja por trama (`Z[k] = L[k] + i*R[k]`), obteniendo
         * `re[n] = L_rec[n]` e `im[n] = R_rec[n]` a la vez.
         */
        internal fun istftStereoChunk(
            specNchw: FloatArray,
            dimF: Int,
            dimT: Int,
            nFft: Int,
            hop: Int,
            fft: DjDsp.MixedRadixFft,
            window: DoubleArray,
            outFrames: Int,
            scratch: ChunkScratch? = null,
        ): Pair<FloatArray, FloatArray> {
            val pad = nFft / 2
            val paddedLen = (dimT - 1) * hop + nFft
            val frames = outFrames.coerceIn(0, paddedLen - pad)
            val outL = FloatArray(frames)
            val outR = FloatArray(frames)
            istftStereoChunkInto(specNchw, dimF, dimT, nFft, hop, fft, window, frames, scratch, outL, outR)
            return outL to outR
        }

        private fun istftStereoChunkInto(
            specNchw: FloatArray,
            dimF: Int,
            dimT: Int,
            nFft: Int,
            hop: Int,
            fft: DjDsp.MixedRadixFft,
            window: DoubleArray,
            outFrames: Int,
            scratch: ChunkScratch?,
            outL: FloatArray,
            outR: FloatArray,
        ) {
            val pad = nFft / 2
            val plane = dimF * dimT
            val paddedLen = (dimT - 1) * hop + nFft
            val accL = (scratch?.accL ?: DoubleArray(paddedLen)).also { if (scratch != null) it.fill(0.0) }
            val accR = (scratch?.accR ?: DoubleArray(paddedLen)).also { if (scratch != null) it.fill(0.0) }
            val winNorm = scratch?.winNorm ?: DoubleArray(paddedLen).also { wn ->
                for (t in 0 until dimT) {
                    val base = t * hop
                    for (n in 0 until nFft) {
                        val w = window[n]
                        wn[base + n] += w * w
                    }
                }
            }
            val re = scratch?.re ?: DoubleArray(nFft)
            val im = scratch?.im ?: DoubleArray(nFft)
            val tile = scratch?.tile ?: FloatArray(4 * TILE_T * dimF)
            val base2 = 2 * plane
            val base3 = 3 * plane
            val tileStride = TILE_T * dimF
            val tileC1 = tileStride
            val tileC2 = 2 * tileStride
            val tileC3 = 3 * tileStride

            var t0 = 0
            while (t0 < dimT) {
                val tBlock = min(TILE_T, dimT - t0)
                // Lee en bloques contiguos de 16 floats por frecuencia (evita conflictos de caché L1).
                for (f in 0 until dimF) {
                    val inBase = f * dimT + t0
                    for (dt in 0 until tBlock) {
                        val dst = dt * dimF + f
                        tile[dst] = specNchw[inBase + dt]
                        tile[tileC1 + dst] = specNchw[plane + inBase + dt]
                        tile[tileC2 + dst] = specNchw[base2 + inBase + dt]
                        tile[tileC3 + dst] = specNchw[base3 + inBase + dt]
                    }
                }
                for (dt in 0 until tBlock) {
                    val t = t0 + dt
                    val base = t * hop
                    val row = dt * dimF
                    re[0] = tile[row].toDouble()
                    im[0] = tile[tileC2 + row].toDouble()
                    for (f in 1 until dimF) {
                        val idx = row + f
                        val lr = tile[idx].toDouble()
                        val li = tile[tileC1 + idx].toDouble()
                        val rr = tile[tileC2 + idx].toDouble()
                        val ri = tile[tileC3 + idx].toDouble()
                        // Z[k] = L[k] + i*R[k]
                        re[f] = lr - ri
                        im[f] = li + rr
                        // Z[N-k] = conj(L[k]) + i*conj(R[k])
                        val m = nFft - f
                        re[m] = lr + ri
                        im[m] = rr - li
                    }
                    if (dimF < nFft) {
                        re[dimF] = 0.0
                        im[dimF] = 0.0
                    }
                    fft.transform(re, im, inverse = true)
                    for (n in 0 until nFft) {
                        val w = window[n]
                        val dst = base + n
                        accL[dst] += re[n] * w
                        accR[dst] += im[n] * w
                    }
                }
                t0 += tBlock
            }

            val frames = outFrames.coerceIn(0, paddedLen - pad)
            for (i in 0 until frames) {
                val denom = winNorm[pad + i]
                if (denom > 1e-8) {
                    outL[i] = (accL[pad + i] / denom).toFloat()
                    outR[i] = (accR[pad + i] / denom).toFloat()
                } else {
                    outL[i] = 0f
                    outR[i] = 0f
                }
            }
        }
    }
}
