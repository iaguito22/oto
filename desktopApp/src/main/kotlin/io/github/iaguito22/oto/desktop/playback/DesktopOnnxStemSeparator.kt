package io.github.iaguito22.oto.desktop.playback

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import io.github.iaguito22.oto.dj.stems.MdxNetStemSeparator
import io.github.iaguito22.oto.dj.stems.OnnxTensorRunner
import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.dj.stems.StemDiskCache
import io.github.iaguito22.oto.dj.stems.StemModelManager
import io.github.iaguito22.oto.dj.stems.StemModelState
import io.github.iaguito22.oto.dj.stems.StemSeparator
import kotlinx.coroutines.flow.StateFlow
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicReference

/**
 * Separador de stems vocales para escritorio respaldado por ONNX Runtime.
 *
 * - Si el plugin oficial `WebGpuExecutionProvider` ([DesktopOnnxGpuProvider]) está instalado y sano, acelera
 *   `UVR-MDX-NET-Inst_HQ_3.onnx` en GPU (~540 ms/trozo frente a ~3 200 ms/trozo en CPU, ~6× más rápido, residuo
 *   −95,1 dB) en cualquier GPU Windows D3D12 / Linux Vulkan / macOS Metal.
 * - Si no está disponible o falla en ejecución, cae de forma automática y transparente a CPU
 *   (`interOp=1`, `intraOp=(cores/2).coerceIn(2,8)`, `allow_spinning=0`, `set_denormal_as_zero=1`) reintentando
 *   el trozo actual sin perder stems.
 * - Reutiliza un `ByteBuffer.allocateDirect` entre trozos y soporta cancelación cooperativa vía `RunOptions`.
 */
class DesktopOnnxStemSeparator(
    val modelManager: StemModelManager,
    diskCache: StemDiskCache? = null,
    timingFile: File? = null,
) : StemSeparator {
    @Volatile private var lastProvider: String =
        // Si un cierre anterior del driver dejó `disabled.flag`, la primera separación irá por CPU.
        if (DesktopOnnxGpuProvider.likelyUsable()) "WebGPU" else "CPU"
    val activeProvider: String get() = lastProvider

    private lateinit var delegate: MdxNetStemSeparator

    init {
        delegate = MdxNetStemSeparator(
            modelManager = modelManager,
            runnerFactory = { file ->
                DesktopOnnxRunner(file) { provider ->
                    val prev = lastProvider
                    lastProvider = provider
                    if (provider != prev) {
                        delegate.resetMeasuredTiming()
                    }
                }
            },
            idleCloseMs = DESKTOP_IDLE_CLOSE_MS,
            maxCacheEntries = 1,
            diskCache = diskCache,
            // Solo solapar STFT/ISTFT en GPU (donde STFT+ISTFT pesa ~23 %); en CPU (<4 %) ahorra ~38 MB de heap.
            usePipelinedStft = { lastProvider == "WebGPU" },
            timingFile = timingFile,
            timingTag = { lastProvider },
        )
    }

    override val isAvailable: Boolean get() = delegate.isAvailable
    override val modelState: StateFlow<StemModelState> get() = delegate.modelState
    override val msPerChunk: Long? get() = delegate.msPerChunk
    override val lastTimingBreakdown: String? get() = delegate.lastTimingBreakdown
    override fun hasCached(cacheKey: String, sampleRate: Int): Boolean = delegate.hasCached(cacheKey, sampleRate)

    override suspend fun separate(
        stereoPcm: FloatArray,
        sampleRate: Int,
        cacheKey: String?,
        timeoutMs: Long,
    ): SeparatedStems? = delegate.separate(stereoPcm, sampleRate, cacheKey, timeoutMs)

    override suspend fun separateWithProgress(
        stereoPcm: FloatArray,
        sampleRate: Int,
        cacheKey: String?,
        timeoutMs: Long,
        onChunkProgress: ((done: Int, total: Int) -> Unit)?,
    ): SeparatedStems? = delegate.separateWithProgress(stereoPcm, sampleRate, cacheKey, timeoutMs, onChunkProgress)

    override suspend fun warmUp() = delegate.warmUp()

    override fun unload() = delegate.unload()

    override fun close() = delegate.close()

    private class DesktopOnnxRunner(
        private val modelFile: File,
        private val onProviderChanged: (String) -> Unit,
    ) : OnnxTensorRunner {
        private val gate = DesktopSessionGate()
        private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
        @Volatile private var session: OrtSession
        @Volatile private var usingGpu: Boolean
        @Volatile private var gpuVerified = false
        private val inputName: String
        private val activeRunOpts = AtomicReference<OrtSession.RunOptions?>(null)
        @Volatile private var cancelledFlag = false
        private var directInputBuf: FloatBuffer? = null
        override val inputShape: LongArray

        init {
            val (created, isGpu) = createBestSession()
            session = created
            usingGpu = isGpu
            onProviderChanged(if (isGpu) "WebGPU" else "CPU")
            val entry = created.inputInfo.entries.first()
            inputName = entry.key
            val info = entry.value.info as? TensorInfo
            inputShape = info?.shape ?: longArrayOf(1L, 4L, 3072L, 256L)
        }

        private fun createBestSession(): Pair<OrtSession, Boolean> {
            val gpuDevice = DesktopOnnxGpuProvider.selectWebGpuDevice(env)
            if (gpuDevice != null) {
                val gpuSession = runCatching {
                    val opts = OrtSession.SessionOptions().apply {
                        setInterOpNumThreads(1)
                        setIntraOpNumThreads(2)
                        setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                        runCatching {
                            addConfigEntry("session.intra_op.allow_spinning", "0")
                            addConfigEntry("session.inter_op.allow_spinning", "0")
                            addConfigEntry("session.set_denormal_as_zero", "1")
                        }
                        addExecutionProvider(listOf(gpuDevice), emptyMap())
                    }
                    try {
                        env.createSession(modelFile.absolutePath, opts)
                    } finally {
                        opts.close()
                    }
                }.onFailure { err ->
                    DesktopOnnxGpuProvider.disableForProcess("createSession GPU: ${err.message}")
                }.getOrNull()
                if (gpuSession != null) return gpuSession to true
            }
            return createCpuSession() to false
        }

        private fun createCpuSession(): OrtSession {
            val intra = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 8)
            val opts = OrtSession.SessionOptions().apply {
                setInterOpNumThreads(1)
                setIntraOpNumThreads(intra)
                setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                runCatching {
                    addConfigEntry("session.intra_op.allow_spinning", "0")
                    addConfigEntry("session.inter_op.allow_spinning", "0")
                    addConfigEntry("session.set_denormal_as_zero", "1")
                }
            }
            return try {
                env.createSession(modelFile.absolutePath, opts)
            } finally {
                opts.close()
            }
        }

        private fun reusableDirectBuffer(size: Int): FloatBuffer {
            val cur = directInputBuf
            if (cur != null && cur.capacity() == size) {
                cur.clear()
                return cur
            }
            val created = ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            directInputBuf = created
            return created
        }

        override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray =
            runInternal(inputNchw, shape, outputNchw = null, shrinkArena = false)

        override fun runInto(
            inputNchw: FloatArray,
            shape: LongArray,
            outputNchw: FloatArray,
            shrinkArena: Boolean,
        ): FloatArray = runInternal(inputNchw, shape, outputNchw, shrinkArena)

        private fun runInternal(
            inputNchw: FloatArray,
            shape: LongArray,
            outputNchw: FloatArray?,
            shrinkArena: Boolean,
        ): FloatArray = gate.run {
            try {
                cancelledFlag = false
                executeRun(inputNchw, shape, outputNchw, shrinkArena).also {
                    if (usingGpu && !gpuVerified) {
                        gpuVerified = true
                        DesktopOnnxGpuProvider.markProbeSucceeded()
                    }
                }
            } catch (t: Throwable) {
                if (usingGpu && !cancelledFlag) {
                    // Fallo real de ejecución GPU (p. ej. dispositivo perdido / OOM): caer a CPU y reintentar el trozo.
                    Timber.tag("oto.mix").w(t, "Fallo ejecutando stems en WebGPU; reintentando en CPU")
                    DesktopOnnxGpuProvider.disableForProcess("run GPU: ${t.message}")
                    val old = session
                    usingGpu = false
                    onProviderChanged("CPU")
                    session = createCpuSession()
                    runCatching { old.close() }
                    executeRun(inputNchw, shape, outputNchw, shrinkArena)
                } else {
                    throw t
                }
            }
        }

        private fun executeRun(
            inputNchw: FloatArray,
            shape: LongArray,
            outputNchw: FloatArray?,
            shrinkArena: Boolean,
        ): FloatArray {
            val bufIn = reusableDirectBuffer(inputNchw.size)
            bufIn.put(inputNchw)
            bufIn.flip()
            val runOpts = OrtSession.RunOptions()
            if (shrinkArena && !usingGpu) {
                runCatching { runOpts.addRunConfigEntry("memory.enable_memory_arena_shrinkage", "cpu:0") }
            }
            activeRunOpts.set(runOpts)
            try {
                OnnxTensor.createTensor(env, bufIn, shape).use { tensor ->
                    session.run(mapOf(inputName to tensor), runOpts).use { results ->
                        val outTensor = results[0] as OnnxTensor
                        val buf = outTensor.floatBuffer
                        val rem = buf.remaining()
                        val out = if (outputNchw != null && outputNchw.size == rem) outputNchw else FloatArray(rem)
                        buf.get(out)
                        return out
                    }
                }
            } finally {
                synchronized(activeRunOpts) {
                    activeRunOpts.compareAndSet(runOpts, null)
                    runCatching { runOpts.close() }
                }
                if (shrinkArena) directInputBuf = null
            }
        }

        override fun cancelActive() {
            cancelledFlag = true
            synchronized(activeRunOpts) { runCatching { activeRunOpts.get()?.setTerminate(true) } }
        }

        override fun close() {
            cancelActive()
            gate.close {
                directInputBuf = null
                runCatching { session.close() }
            }
        }
    }

    private companion object {
        private const val DESKTOP_IDLE_CLOSE_MS = 35_000L
    }
}

// El cierre de ONNX debe esperar incluso si la cancelación tardó más que el plazo del separador compartido.
// cancelActive no usa este monitor para poder interrumpir una inferencia que se está ejecutando.
internal class DesktopSessionGate {
    private var closed = false

    @Synchronized fun <T> run(block: () -> T): T {
        check(!closed) { "La sesión de separación ya se cerró" }
        return block()
    }

    @Synchronized fun close(release: () -> Unit) {
        if (closed) return
        closed = true
        release()
    }
}