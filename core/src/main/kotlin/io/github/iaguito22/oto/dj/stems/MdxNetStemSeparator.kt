package io.github.iaguito22.oto.dj.stems

import io.github.iaguito22.oto.dj.MixedRadixFft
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
import java.util.concurrent.ExecutorService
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
    private val maxCacheEntries: Int = DEFAULT_MAX_CACHE_ENTRIES,
    private val threadSetup: (() -> Unit)? = null,
    private val diskCache: StemDiskCache? = null,
    private val usePipelinedStft: () -> Boolean = { false },
    private val timingFile: File? = null,
    private val timingTag: () -> String = { "default" },
) : StemSeparator {
    private val mutex = Mutex()
    private val cache = object : LinkedHashMap<String, SeparatedStems>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SeparatedStems>?): Boolean = size > maxCacheEntries
    }
    private val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inferenceExecutorLazy = lazy {
        Executors.newSingleThreadExecutor { r ->
            val setup = threadSetup
            val wrapped = if (setup != null) Runnable {
                runCatching { setup() }
                r.run()
            } else r
            Thread(wrapped, "oto-onnx-stems").apply {
                isDaemon = true
                if (setup == null) {
                    priority = DjDsp.threadPriority
                }
            }
        }
    }
    private val inferenceDispatcherLazy = lazy { inferenceExecutorLazy.value.asCoroutineDispatcher() }
    private val inferenceDispatcher get() = inferenceDispatcherLazy.value
    private val stftExecutorLazy = lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "oto-stems-stft").apply {
                isDaemon = true
                priority = DjDsp.threadPriority
            }
        }
    }

    @Volatile private var runner: OnnxTensorRunner? = null
    @Volatile private var runnerModelPath: String? = null
    @Volatile private var closed = false
    private var reusableScratch: ChunkScratch? = null
    private var idleJob: Job? = null

    init {
        if (timingFile != null) {
            idleScope.launch { loadPersistedTiming() }
        }
        modelManager.setOnDeleteListener {
            unload(deletingModel = true)
            diskCache?.clear()
            runCatching { timingFile?.delete() }
            measuredMsPerChunk = null
        }
    }

    /** Descarta la velocidad medida en memoria (p. ej. si el motor real cayó de GPU/QNN a CPU). */
    fun resetMeasuredTiming() {
        measuredMsPerChunk = null
    }

    override val isAvailable: Boolean get() = !closed && modelManager.isInstalled

    @Volatile private var measuredMsPerChunk: Long? = null
    override val msPerChunk: Long? get() = measuredMsPerChunk
    override val modelState: StateFlow<StemModelState> get() = modelManager.state

    private fun modelVersion(modelFile: File): String = "${modelFile.name}:${modelFile.length()}"

    private fun loadPersistedTiming() {
        if (measuredMsPerChunk != null) return
        val file = timingFile ?: return
        val modelFile = modelManager.modelPathIfReady() ?: return
        val expectedPrefix = "${modelVersion(modelFile)}|${timingTag()}|"
        val loaded = runCatching {
            if (!file.isFile) return@runCatching null
            val line = file.readText().trim()
            if (!line.startsWith(expectedPrefix)) return@runCatching null
            line.removePrefix(expectedPrefix).toLongOrNull()?.takeIf { it in MIN_PERSISTED_MS_PER_CHUNK..MAX_PERSISTED_MS_PER_CHUNK }
        }.getOrNull()
        if (loaded != null && measuredMsPerChunk == null) measuredMsPerChunk = loaded
    }

    private fun persistTiming(modelFile: File, ms: Long) {
        val file = timingFile ?: return
        val content = "${modelVersion(modelFile)}|${timingTag()}|$ms"
        idleScope.launch {
            runCatching {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(content)
                if (!tmp.renameTo(file)) {
                    file.writeText(content)
                    tmp.delete()
                }
            }
        }
    }

    override suspend fun warmUp() {
        if (closed || runner != null || mutex.isLocked) return
        val modelFile = modelManager.modelPathIfReady() ?: return
        runCatching {
            withContext(inferenceDispatcher) {
                if (!mutex.tryLock()) return@withContext
                try {
                    if (closed || runner != null) return@withContext
                    ensureRunner(modelFile)
                    touchIdleClose()
                } finally {
                    mutex.unlock()
                }
            }
        }
    }

    override fun hasCached(cacheKey: String, sampleRate: Int): Boolean {
        if (closed || cacheKey.isBlank() || sampleRate <= 0) return false
        synchronized(cache) {
            if (cache[cacheKey]?.sampleRate == sampleRate) return true
        }
        val modelFile = modelManager.modelPathIfReady() ?: return false
        return diskCache?.contains(cacheKey, modelVersion(modelFile), sampleRate) == true
    }

    override suspend fun separate(
        stereoPcm: FloatArray,
        sampleRate: Int,
        cacheKey: String?,
        timeoutMs: Long,
    ): SeparatedStems? = separateWithProgress(stereoPcm, sampleRate, cacheKey, timeoutMs, onChunkProgress = null)

    override suspend fun separateWithProgress(
        stereoPcm: FloatArray,
        sampleRate: Int,
        cacheKey: String?,
        timeoutMs: Long,
        onChunkProgress: ((done: Int, total: Int) -> Unit)?,
    ): SeparatedStems? {
        if (closed || stereoPcm.size < 4 || sampleRate <= 0) return null
        val modelFile = modelManager.modelPathIfReady() ?: return null
        val modelVer = modelVersion(modelFile)
        val estTotalChunks = StemTiming.chunksFor(stereoPcm.size / 2L * 1_000L / sampleRate.coerceAtLeast(1)).coerceAtLeast(1)
        if (!cacheKey.isNullOrBlank()) {
            synchronized(cache) { cache[cacheKey] }?.let { cached ->
                if (cached.sampleRate == sampleRate && cached.vocals.size == stereoPcm.size) {
                    onChunkProgress?.invoke(estTotalChunks, estTotalChunks)
                    return cached
                }
            }
            if (diskCache != null) {
                val fromDisk = withContext(Dispatchers.IO) {
                    diskCache.get(cacheKey, modelVer, stereoPcm, sampleRate)
                }
                if (fromDisk != null) {
                    synchronized(cache) { cache[cacheKey] = fromDisk }
                    onChunkProgress?.invoke(estTotalChunks, estTotalChunks)
                    return fromDisk
                }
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
                                    if (cached.sampleRate == sampleRate && cached.vocals.size == stereoPcm.size) {
                                        onChunkProgress?.invoke(estTotalChunks, estTotalChunks)
                                        return@withLock cached
                                    }
                                }
                            }
                            val activeRunner = ensureRunner(modelFile)
                            idleJob?.cancel()
                            val shape = activeRunner.inputShape
                            val dimF = shape.getOrNull(2)?.toInt()?.takeIf { it > 0 } ?: DEFAULT_DIM_F
                            val dimT = shape.getOrNull(3)?.toInt()?.takeIf { it > 0 } ?: DEFAULT_DIM_T
                            val nFft = dimF * 2
                            val scratch = reusableScratch?.takeIf {
                                it.nFft == nFft && it.hop == DEFAULT_HOP && it.dimF == dimF && it.dimT == dimT
                            } ?: ChunkScratch(nFft, DEFAULT_HOP, dimF, dimT, cachedWindow(nFft))
                            val startedNs = System.nanoTime()
                            val pipeline = usePipelinedStft()
                            val result = try {
                                separateWithRunner(
                                    stereoPcm = stereoPcm,
                                    sampleRate = sampleRate,
                                    runner = activeRunner,
                                    isCancelled = { cancelled.get() || closed || activeJob?.isCancelled == true },
                                    scratch = scratch,
                                    onChunkProgress = onChunkProgress,
                                    pipelineStft = pipeline,
                                    pipelineExecutor = if (pipeline) stftExecutorLazy.value else null,
                                )
                            } finally {
                                // Soltar ~22 MB de scratch inmediatamente tras separar (recrearlo cuesta <1 ms).
                                reusableScratch = null
                                touchIdleClose()
                            } ?: return@withLock null
                            recordTiming(modelFile, stereoPcm.size / 2, sampleRate, (System.nanoTime() - startedNs) / 1_000_000L)
                            if (!cacheKey.isNullOrBlank()) {
                                synchronized(cache) { cache[cacheKey] = result }
                                diskCache?.put(cacheKey, modelVer, result)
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
    override fun unload() = unload(deletingModel = false)

    private fun unload(deletingModel: Boolean) {
        if (closed) return
        // Ocultar Oto también pide liberar memoria. El DJ sigue sonando en segundo plano.
        if (deletingModel) {
            runCatching { runner?.cancelActive() }
        } else if (mutex.isLocked) return
        idleScope.launch {
            if (deletingModel) mutex.lock() else if (!mutex.tryLock()) return@launch
            try {
                idleJob?.cancel()
                idleJob = null
                releaseRunner()
            } finally {
                mutex.unlock()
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
        if (inferenceDispatcherLazy.isInitialized()) runCatching { inferenceDispatcherLazy.value.close() }
        if (inferenceExecutorLazy.isInitialized()) runCatching { inferenceExecutorLazy.value.shutdownNow() }
        if (stftExecutorLazy.isInitialized()) runCatching { stftExecutorLazy.value.shutdownNow() }
    }

    /** Media móvil del coste por trozo; ventanas de menos de un trozo no cuentan (el relleno las encarece). */
    private fun recordTiming(modelFile: File, frames: Int, sampleRate: Int, elapsedMs: Long) {
        val windowMs = frames * 1_000L / sampleRate.coerceAtLeast(1)
        if (windowMs < 4_000L) return
        val perChunk = elapsedMs / StemTiming.chunksFor(windowMs).coerceAtLeast(1)
        val prev = measuredMsPerChunk
        val updated = if (prev == null) perChunk else (prev * 0.6 + perChunk * 0.4).toLong()
        measuredMsPerChunk = updated
        if (updated in MIN_PERSISTED_MS_PER_CHUNK..MAX_PERSISTED_MS_PER_CHUNK) {
            persistTiming(modelFile, updated)
        }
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
            mutex.withLock { releaseRunner() }
        }
    }

    /** Solo bajo mutex. */
    private fun releaseRunner() {
        runCatching { runner?.close() }
        runner = null
        runnerModelPath = null
        reusableScratch = null
        synchronized(cache) { cache.clear() }
    }

    companion object {
        const val MODEL_SAMPLE_RATE = 44_100
        const val DEFAULT_HOP = 1024
        const val DEFAULT_DIM_F = 3072
        const val DEFAULT_DIM_T = 256
        const val COMPENSATE = 1.035f
        private const val CHUNK_OVERLAP_FRAMES = 32 * DEFAULT_HOP
        private const val CHUNK_EDGE_TRIM = 8 * DEFAULT_HOP
        private const val DEFAULT_MAX_CACHE_ENTRIES = 1
        private const val DEFAULT_IDLE_CLOSE_MS = 35_000L
        private const val MIN_PERSISTED_MS_PER_CHUNK = 100L
        private const val MAX_PERSISTED_MS_PER_CHUNK = 60_000L

        private val windowCache = ConcurrentHashMap<Int, DoubleArray>()

        private fun cachedWindow(nFft: Int): DoubleArray =
            windowCache.computeIfAbsent(nFft) { size -> hannWindow(size) }

        internal class ChunkScratch(
            val nFft: Int,
            val hop: Int,
            val dimF: Int,
            val dimT: Int,
            window: DoubleArray? = null,
        ) {
            val paddedLen: Int = (dimT - 1) * hop + nFft
            val chunkFrames: Int = (dimT - 1) * hop
            // `padL/padR` (STFT) y `accL/accR` (ISTFT) no solapan en vida: comparten los mismos 2 arrays (−4,3 MB).
            val bufL = DoubleArray(paddedLen)
            val bufR = DoubleArray(paddedLen)
            val fft = MixedRadixFft(nFft)
            val winNorm = DoubleArray(paddedLen).also { wn ->
                val w = window ?: cachedWindow(nFft)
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
            onChunkProgress: ((done: Int, total: Int) -> Unit)? = null,
            pipelineStft: Boolean = false,
            pipelineExecutor: ExecutorService? = null,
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
            val chunkFrames = (dimT - 1) * hop
            val window = cachedWindow(nFft)
            val work = scratch ?: ChunkScratch(nFft, hop, dimF, dimT, window)
            val fft = work.fft
            val tensorShape = longArrayOf(1L, 4L, dimF.toLong(), dimT.toLong())

            // Acumula directamente en estéreo intercalado (elimina left44k, right44k, instL, instR, accW y chunkInL/R).
            val inst44kStereo = FloatArray(frames44k * 2)

            if (frames44k <= chunkFrames) {
                onChunkProgress?.invoke(0, 1)
                val paddedL = work.outL
                val paddedR = work.outR
                for (i in 0 until frames44k) {
                    paddedL[i] = mix44k[i * 2]
                    paddedR[i] = mix44k[i * 2 + 1]
                }
                if (frames44k < chunkFrames) {
                    paddedL.fill(0f, frames44k, chunkFrames)
                    paddedR.fill(0f, frames44k, chunkFrames)
                }
                val spec = stftStereoChunk(paddedL, paddedR, nFft, hop, dimF, dimT, fft, window, work)
                if (isCancelled()) return null
                val outSpec = runner.runInto(spec, tensorShape, work.spec, shrinkArena = true)
                if (isCancelled()) return null
                istftStereoChunkInto(outSpec, dimF, dimT, nFft, hop, fft, window, frames44k, work, work.outL, work.outR)
                for (i in 0 until frames44k) {
                    inst44kStereo[i * 2] = work.outL[i] * compensate
                    inst44kStereo[i * 2 + 1] = work.outR[i] * compensate
                }
                onChunkProgress?.invoke(1, 1)
            } else {
                val overlap = CHUNK_OVERLAP_FRAMES.coerceAtMost(chunkFrames / 3)
                val trim = CHUNK_EDGE_TRIM.coerceAtMost(overlap / 3)
                val step = (chunkFrames - overlap).coerceAtLeast(hop * 16)
                val blendLen = (overlap - 2 * trim).coerceAtLeast(hop)
                val blendTable = FloatArray(blendLen) { k ->
                    (0.5 * (1.0 - cos(PI * k.toDouble() / blendLen))).toFloat()
                }
                val starts = ArrayList<Int>()
                val availables = ArrayList<Int>()
                run {
                    var s = 0
                    while (s < frames44k) {
                        starts += s
                        availables += min(chunkFrames, frames44k - s)
                        if (s + chunkFrames >= frames44k) break
                        s += step
                    }
                }
                val totalChunks = starts.size
                onChunkProgress?.invoke(0, totalChunks)

                fun fillChunkPcm(chunkIdx: Int, dstL: FloatArray, dstR: FloatArray) {
                    val base2 = starts[chunkIdx] * 2
                    val avail = availables[chunkIdx]
                    for (i in 0 until avail) {
                        dstL[i] = mix44k[base2 + i * 2]
                        dstR[i] = mix44k[base2 + i * 2 + 1]
                    }
                    if (avail < chunkFrames) {
                        dstL.fill(0f, avail, chunkFrames)
                        dstR.fill(0f, avail, chunkFrames)
                    }
                }

                fun accumulateChunk(chunkIdx: Int, outL: FloatArray, outR: FloatArray) {
                    val start = starts[chunkIdx]
                    val available = availables[chunkIdx]
                    val firstChunk = chunkIdx == 0
                    val lastChunk = chunkIdx == totalChunks - 1
                    val localStart = if (firstChunk) 0 else trim
                    val localEnd = if (lastChunk) available else min(available, chunkFrames - trim)
                    val fadeInEnd = trim + blendLen
                    val fadeOutStart = chunkFrames - trim - blendLen
                    for (local in localStart until localEnd) {
                        val w = if (!firstChunk && local < fadeInEnd) {
                            blendTable[local - trim]
                        } else if (!lastChunk && local >= fadeOutStart) {
                            val rem = chunkFrames - trim - local
                            if (rem in 0 until blendLen) blendTable[rem] else 1f
                        } else {
                            1f
                        }
                        val gain = compensate * w
                        val gIdx = (start + local) * 2
                        inst44kStereo[gIdx] += outL[local] * gain
                        inst44kStereo[gIdx + 1] += outR[local] * gain
                    }
                }

                if (!pipelineStft || totalChunks < 2) {
                    // Camino compacto (Android y CPU puro): 1 solo buffer `work.spec` (0 MB y 0 hilos extra).
                    for (c in 0 until totalChunks) {
                        if (isCancelled()) return null
                        val lastChunk = c == totalChunks - 1
                        fillChunkPcm(c, work.outL, work.outR)
                        stftStereoChunkInto(work.outL, work.outR, nFft, hop, dimF, dimT, fft, window, work, work.spec)
                        if (isCancelled()) return null
                        val outSpec = runner.runInto(work.spec, tensorShape, work.spec, shrinkArena = lastChunk)
                        if (isCancelled()) return null
                        istftStereoChunkInto(
                            outSpec, dimF, dimT, nFft, hop, fft, window,
                            availables[c], work, work.outL, work.outR,
                        )
                        accumulateChunk(c, work.outL, work.outR)
                        onChunkProgress?.invoke(c + 1, totalChunks)
                    }
                } else {
                    // Camino solapado (opt-in para GPU rápida en escritorio): solapa STFT(c+1)+ISTFT(c-1) mientras
                    // corre ONNX en el trozo c; orden estricto de mezcla y salida bit a bit idéntica.
                    val specLen = 4 * dimF * dimT
                    var onnxInBuf = work.spec
                    var onnxOutBuf = FloatArray(specLen)
                    var stagedInBuf = FloatArray(specLen)
                    var stagedOutBuf = FloatArray(specLen)
                    val ownsExec = pipelineExecutor == null
                    val helperExec = pipelineExecutor ?: Executors.newSingleThreadExecutor { r ->
                        Thread(r, "oto-stems-stft").apply {
                            isDaemon = true
                            priority = DjDsp.threadPriority
                        }
                    }
                    var activeFuture: java.util.concurrent.Future<*>? = null
                    try {
                        fillChunkPcm(0, work.outL, work.outR)
                        stftStereoChunkInto(work.outL, work.outR, nFft, hop, dimF, dimT, fft, window, work, onnxInBuf)
                        for (c in 0 until totalChunks) {
                            if (isCancelled()) return null
                            val lastChunk = c == totalChunks - 1
                            val prevIdx = c - 1
                            val nextIdx = c + 1
                            val prevSpecRef = stagedOutBuf
                            val nextSpecRef = stagedInBuf
                            activeFuture = if (prevIdx >= 0 || nextIdx < totalChunks) {
                                helperExec.submit {
                                    if (prevIdx >= 0 && !isCancelled()) {
                                        istftStereoChunkInto(
                                            prevSpecRef, dimF, dimT, nFft, hop, fft, window,
                                            availables[prevIdx], work, work.outL, work.outR,
                                        )
                                        accumulateChunk(prevIdx, work.outL, work.outR)
                                    }
                                    if (nextIdx < totalChunks && !isCancelled()) {
                                        fillChunkPcm(nextIdx, work.outL, work.outR)
                                        stftStereoChunkInto(
                                            work.outL, work.outR, nFft, hop, dimF, dimT, fft, window, work, nextSpecRef,
                                        )
                                    }
                                }
                            } else null

                            val outSpec = runner.runInto(onnxInBuf, tensorShape, onnxOutBuf, shrinkArena = lastChunk)
                            activeFuture?.get()
                            activeFuture = null
                            if (isCancelled()) return null

                            if (outSpec === onnxOutBuf) {
                                val tmpOut = stagedOutBuf
                                stagedOutBuf = onnxOutBuf
                                onnxOutBuf = tmpOut
                            } else {
                                outSpec.copyInto(stagedOutBuf, 0, 0, min(outSpec.size, stagedOutBuf.size))
                            }
                            if (nextIdx < totalChunks) {
                                val tmpIn = onnxInBuf
                                onnxInBuf = stagedInBuf
                                stagedInBuf = tmpIn
                            }
                            onChunkProgress?.invoke(c + 1, totalChunks)
                        }
                        if (isCancelled()) return null
                        val lastIdx = totalChunks - 1
                        istftStereoChunkInto(
                            stagedOutBuf, dimF, dimT, nFft, hop, fft, window,
                            availables[lastIdx], work, work.outL, work.outR,
                        )
                        accumulateChunk(lastIdx, work.outL, work.outR)
                    } finally {
                        activeFuture?.cancel(true)
                        if (ownsExec) helperExec.shutdownNow()
                    }
                }
            }

            if (isCancelled()) return null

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
            fft: MixedRadixFft,
            window: DoubleArray,
            scratch: ChunkScratch? = null,
        ): FloatArray {
            val out = scratch?.spec ?: FloatArray(4 * dimF * dimT)
            stftStereoChunkInto(left, right, nFft, hop, dimF, dimT, fft, window, scratch, out)
            return out
        }

        private fun stftStereoChunkInto(
            left: FloatArray,
            right: FloatArray,
            nFft: Int,
            hop: Int,
            dimF: Int,
            dimT: Int,
            fft: MixedRadixFft,
            window: DoubleArray,
            scratch: ChunkScratch?,
            out: FloatArray,
        ) {
            val pad = nFft / 2
            val chunkLen = max(left.size, right.size)
            val paddedLen = (dimT - 1) * hop + nFft
            val plane = dimF * dimT
            if (chunkLen <= 0) {
                out.fill(0f)
                return
            }
            val padL = scratch?.bufL ?: DoubleArray(paddedLen)
            val padR = scratch?.bufR ?: DoubleArray(paddedLen)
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
            fft: MixedRadixFft,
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
            fft: MixedRadixFft,
            window: DoubleArray,
            outFrames: Int,
            scratch: ChunkScratch?,
            outL: FloatArray,
            outR: FloatArray,
        ) {
            val pad = nFft / 2
            val plane = dimF * dimT
            val paddedLen = (dimT - 1) * hop + nFft
            val accL = (scratch?.bufL ?: DoubleArray(paddedLen)).also { if (scratch != null) it.fill(0.0) }
            val accR = (scratch?.bufR ?: DoubleArray(paddedLen)).also { if (scratch != null) it.fill(0.0) }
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
