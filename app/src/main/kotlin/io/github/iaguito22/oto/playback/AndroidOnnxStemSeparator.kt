package io.github.iaguito22.oto.playback

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import ai.onnxruntime.providers.NNAPIFlags
import android.os.Build
import android.os.Process
import android.system.Os
import io.github.iaguito22.oto.dj.stems.MdxNetStemSeparator
import io.github.iaguito22.oto.dj.stems.OnnxTensorRunner
import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.dj.stems.StemDiskCache
import io.github.iaguito22.oto.dj.stems.StemModelManager
import io.github.iaguito22.oto.dj.stems.StemModelState
import io.github.iaguito22.oto.dj.stems.StemSeparator
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumSet
import java.util.concurrent.atomic.AtomicReference

/**
 * Separador de stems vocales para Android con ONNX Runtime.
 *
 * Orden de proveedores de ejecución (de mayor a menor velocidad real en ARM64):
 * 1. **QNN HTP FP16** (Hexagon NPU en Snapdragon con `libQnnHtp.so` público, p. ej. Nothing Phone 2),
 *    con caché de contexto compilado en disco (`ep.context_enable`) y validación de salida en el primer trozo.
 * 2. **XNNPACK multi-hilo** (kernels NEON/FP16 en los núcleos grandes, sin copias NNAPI↔CPU).
 * 3. **NNAPI FP16** (`NNAPIFlags.USE_FP16`, solo si XNNPACK no está disponible).
 * 4. **CPU multi-hilo** (`ALL_OPT`).
 *
 * - Cierra la sesión nativa tras 60 s de inactividad (y en `onTrimMemoryNative`) para evitar expulsiones LMK.
 * - Ejecuta en el cpuset foreground con `THREAD_PRIORITY_DEFAULT + 4` (cores grandes, cediendo a UI y audio).
 * - Recuerda si un EP falló en el proceso para no reintentarlo en cada recarga.
 */
class AndroidOnnxStemSeparator(
    val modelManager: StemModelManager,
    private val nativeLibDir: String? = null,
    diskCache: StemDiskCache? = null,
    timingFile: File? = null,
) : StemSeparator {
    @Volatile private var activeBackendName: String? = null

    private fun expectedBackendName(): String {
        val modelFile = modelManager.modelPathIfReady() ?: return "UNKNOWN"
        fun unsupported(tag: String): Boolean {
            val f = File(modelFile.parentFile, "${modelFile.nameWithoutExtension}.$tag.unsupported")
            val stamp = "${Build.FINGERPRINT.orEmpty()}|${modelFile.length()}|${modelFile.lastModified()}"
            return runCatching { f.isFile && f.readText().trim() == stamp }.getOrDefault(false)
        }
        return when {
            !qnnFailed && !unsupported("qnn_htp") -> Backend.QNN_HTP.name
            !qnnGpuFailed && !unsupported("qnn_gpu") -> Backend.QNN_GPU.name
            !xnnpackFailed -> Backend.XNNPACK.name
            !nnapiFailed -> Backend.NNAPI_FP16.name
            else -> Backend.CPU.name
        }
    }

    private lateinit var delegate: MdxNetStemSeparator

    init {
        delegate = MdxNetStemSeparator(
            modelManager = modelManager,
            runnerFactory = { file ->
                AndroidOnnxRunner(file, nativeLibDir) { chosen ->
                    val prev = activeBackendName ?: expectedBackendName()
                    activeBackendName = chosen.name
                    if (chosen.name != prev) {
                        delegate.resetMeasuredTiming()
                    }
                }
            },
            idleCloseMs = ANDROID_IDLE_CLOSE_MS,
            maxCacheEntries = 1,
            threadSetup = { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 4) },
            diskCache = diskCache,
            timingFile = timingFile,
            timingTag = { "${Build.FINGERPRINT.orEmpty()}|${activeBackendName ?: expectedBackendName()}" },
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

    override suspend fun warmUp() = delegate.warmUp()

    override fun unload() = delegate.unload()

    override fun close() = delegate.close()

    private enum class Backend(val label: String) {
        QNN_HTP("QNN HTP FP16"),
        QNN_GPU("QNN GPU FP16"),
        XNNPACK("XNNPACK"),
        NNAPI_FP16("NNAPI FP16"),
        CPU("CPU"),
    }

    private class AndroidOnnxRunner(
        private val modelFile: File,
        private val nativeLibDir: String?,
        private val onBackendChanged: (Backend) -> Unit,
    ) : OnnxTensorRunner {
        private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
        // Máximo 3 hilos: aprovecha los núcleos grandes en ARM big.LITTLE sin disparar el núcleo Prime de alto consumo.
        private val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 3)
        private var session: OrtSession
        private var backend: Backend
        private var qnnVerified = false
        private val inputName: String
        private val activeRunOpts = AtomicReference<OrtSession.RunOptions?>(null)
        private var directInputBuf: FloatBuffer? = null
        override val inputShape: LongArray

        init {
            val (created, chosen) = createBestSession(allowQnn = !qnnFailed)
            session = created
            backend = chosen
            onBackendChanged(chosen)
            val entry = session.inputInfo.entries.first()
            inputName = entry.key
            val info = entry.value.info as? TensorInfo
            inputShape = info?.shape ?: longArrayOf(1L, 4L, 3072L, 256L)
        }

        private fun qnnContextFile(): File =
            File(modelFile.parentFile, "${modelFile.nameWithoutExtension}.qnn_htp_ctx.onnx")

        private fun epFailMarker(tag: String): File =
            File(modelFile.parentFile, "${modelFile.nameWithoutExtension}.$tag.unsupported")

        private fun epStamp(): String = "${Build.FINGERPRINT.orEmpty()}|${modelFile.length()}|${modelFile.lastModified()}"

        private fun isEpMarkedUnsupported(tag: String): Boolean = runCatching {
            val f = epFailMarker(tag)
            f.isFile && f.readText().trim() == epStamp()
        }.getOrDefault(false)

        private fun markEpUnsupported(tag: String) {
            runCatching { epFailMarker(tag).writeText(epStamp()) }
        }

        private fun baseOptions(intraThreads: Int, optLevel: OrtSession.SessionOptions.OptLevel): OrtSession.SessionOptions =
            OrtSession.SessionOptions().apply {
                setInterOpNumThreads(1)
                setIntraOpNumThreads(intraThreads)
                setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                setOptimizationLevel(optLevel)
                runCatching {
                    addConfigEntry("session.intra_op.allow_spinning", "0")
                    addConfigEntry("session.inter_op.allow_spinning", "0")
                    addConfigEntry("session.set_denormal_as_zero", "1")
                }
            }

        private fun configureQnnEnv() {
            val dir = nativeLibDir?.takeIf { it.isNotBlank() } ?: return
            // ORT 1.29 gestiona ADSP_LIBRARY_PATH por sí mismo desde el directorio de `backend_path` si no está fijado;
            // fijarlo antes provoca aviso y fallo del backend HTP. Solo añadimos `dir` a LD_LIBRARY_PATH si falta.
            runCatching {
                val prev = Os.getenv("LD_LIBRARY_PATH")
                if (prev.isNullOrBlank() || !prev.contains(dir)) {
                    Os.setenv("LD_LIBRARY_PATH", if (prev.isNullOrBlank()) "$dir:/vendor/lib64:/system/lib64" else "$dir:$prev", true)
                }
            }
        }

        private fun qnnBackendPath(libName: String): String {
            val dir = nativeLibDir?.takeIf { it.isNotBlank() }
            if (dir != null) {
                val f = File(dir, libName)
                if (f.isFile) return f.absolutePath
            }
            return libName
        }

        private fun createBestSession(allowQnn: Boolean): Pair<OrtSession, Backend> {
            val t0 = System.nanoTime()

            // 1. QNN HTP FP16 (Hexagon NPU, p. ej. Snapdragon 8+ Gen 1)
            if (allowQnn && !isEpMarkedUnsupported("qnn_htp")) {
                configureQnnEnv()
                val ctxFile = qnnContextFile()
                val hasCachedCtx = ctxFile.isFile && ctxFile.length() > 0L && ctxFile.lastModified() >= modelFile.lastModified()
                val qnnMap = mapOf(
                    "backend_path" to qnnBackendPath("libQnnHtp.so"),
                    "htp_performance_mode" to "sustained_high_performance",
                    "enable_htp_fp16_precision" to "1",
                    "htp_graph_finalization_optimization_mode" to "2",
                )
                if (hasCachedCtx) {
                    val cached = runCatching {
                        val opts = baseOptions(threads, OrtSession.SessionOptions.OptLevel.ALL_OPT)
                        try {
                            opts.addQnn(qnnMap)
                            env.createSession(ctxFile.absolutePath, opts)
                        } finally {
                            runCatching { opts.close() }
                        }
                    }.onFailure {
                        MixLog.i("stems: QNN HTP caché falló (${it.message?.take(120)})")
                    }.getOrNull()
                    if (cached != null) {
                        val ms = (System.nanoTime() - t0) / 1_000_000L
                        MixLog.i("stems: sesión ${Backend.QNN_HTP.label} (caché) lista en $ms ms")
                        return cached to Backend.QNN_HTP
                    }
                    runCatching { ctxFile.delete() }
                }
                val compiled = runCatching {
                    val opts = baseOptions(threads, OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    try {
                        opts.addConfigEntry("ep.context_enable", "1")
                        opts.addConfigEntry("ep.context_file_path", ctxFile.absolutePath)
                        opts.addQnn(qnnMap)
                        env.createSession(modelFile.absolutePath, opts)
                    } finally {
                        runCatching { opts.close() }
                    }
                }.onFailure {
                    MixLog.i("stems: QNN HTP (con caché) falló (${it.message?.take(120)})")
                }.getOrNull()
                if (compiled != null) {
                    // Si `ep.context_enable` no escribió el contexto, QNN SetupBackend falló silenciosamente y cayó a CPU.
                    if (ctxFile.isFile && ctxFile.length() > 1024L) {
                        val ms = (System.nanoTime() - t0) / 1_000_000L
                        MixLog.i("stems: sesión ${Backend.QNN_HTP.label} lista en $ms ms (ctx=${ctxFile.length() / 1024} KB)")
                        return compiled to Backend.QNN_HTP
                    }
                    MixLog.i("stems: QNN HTP no generó contexto (cayó a CPU), pruebo QNN GPU")
                    runCatching { compiled.close() }
                    runCatching { ctxFile.delete() }
                } else {
                    runCatching { ctxFile.delete() }
                }
                qnnFailed = true
                markEpUnsupported("qnn_htp")
            }

            // 2. QNN GPU FP16 (Adreno GPU en Snapdragon)
            if (!qnnGpuFailed && !isEpMarkedUnsupported("qnn_gpu")) {
                configureQnnEnv()
                val gpu = runCatching {
                    val opts = baseOptions(threads, OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    try {
                        opts.addQnn(mapOf("backend_path" to qnnBackendPath("libQnnGpu.so")))
                        env.createSession(modelFile.absolutePath, opts)
                    } finally {
                        runCatching { opts.close() }
                    }
                }.onFailure {
                    MixLog.i("stems: QNN GPU falló (${it.message?.take(120)})")
                }.getOrNull()
                if (gpu != null) {
                    val ms = (System.nanoTime() - t0) / 1_000_000L
                    MixLog.i("stems: sesión ${Backend.QNN_GPU.label} lista en $ms ms")
                    return gpu to Backend.QNN_GPU
                }
                qnnGpuFailed = true
                markEpUnsupported("qnn_gpu")
            }

            // 3. XNNPACK multi-hilo (NEON/FP16 en cores grandes ARM64; intra_op=1 en ORT para evitar contienda de hilos)
            if (!xnnpackFailed) {
                val xnn = runCatching {
                    val opts = baseOptions(1, OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    try {
                        opts.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
                        env.createSession(modelFile.absolutePath, opts)
                    } finally {
                        runCatching { opts.close() }
                    }
                }.getOrNull()
                if (xnn != null) {
                    val ms = (System.nanoTime() - t0) / 1_000_000L
                    MixLog.i("stems: sesión ${Backend.XNNPACK.label} (${threads}h) lista en $ms ms")
                    return xnn to Backend.XNNPACK
                }
                xnnpackFailed = true
            }

            // 3. NNAPI FP16 (respaldo si XNNPACK no existe)
            if (!nnapiFailed) {
                val nnapi = runCatching {
                    val opts = baseOptions(threads, OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    try {
                        opts.addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
                        env.createSession(modelFile.absolutePath, opts)
                    } finally {
                        runCatching { opts.close() }
                    }
                }.getOrNull()
                if (nnapi != null) {
                    val ms = (System.nanoTime() - t0) / 1_000_000L
                    MixLog.i("stems: sesión ${Backend.NNAPI_FP16.label} (${threads}h) lista en $ms ms")
                    return nnapi to Backend.NNAPI_FP16
                }
                nnapiFailed = true
            }

            // 4. CPU multi-hilo
            val cpuOpts = baseOptions(threads, OrtSession.SessionOptions.OptLevel.ALL_OPT)
            val cpu = try {
                env.createSession(modelFile.absolutePath, cpuOpts)
            } finally {
                runCatching { cpuOpts.close() }
            }
            val ms = (System.nanoTime() - t0) / 1_000_000L
            MixLog.i("stems: sesión ${Backend.CPU.label} (${threads}h) lista en $ms ms")
            return cpu to Backend.CPU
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
        ): FloatArray {
            val result = try {
                executeOnce(inputNchw, shape, outputNchw, shrinkArena)
            } catch (t: Throwable) {
                if (backend == Backend.QNN_HTP || backend == Backend.QNN_GPU) {
                    fallbackFromQnn("error en inferencia (${t.message?.take(80)})")
                    return executeOnce(inputNchw, shape, outputNchw, shrinkArena)
                }
                throw t
            }
            if ((backend == Backend.QNN_HTP || backend == Backend.QNN_GPU) && !qnnVerified) {
                if (!outputLooksValid(inputNchw, result)) {
                    fallbackFromQnn("salida no válida o vacía")
                    return executeOnce(inputNchw, shape, outputNchw, shrinkArena)
                }
                qnnVerified = true
            }
            return result
        }

        private fun fallbackFromQnn(reason: String) {
            MixLog.i("stems: ${backend.label} descartado ($reason), cambio a respaldo")
            if (backend == Backend.QNN_HTP) {
                qnnFailed = true
                markEpUnsupported("qnn_htp")
                runCatching { qnnContextFile().delete() }
            } else if (backend == Backend.QNN_GPU) {
                qnnGpuFailed = true
                markEpUnsupported("qnn_gpu")
            }
            runCatching { session.close() }
            val (nextSession, nextBackend) = createBestSession(allowQnn = false)
            session = nextSession
            backend = nextBackend
            onBackendChanged(nextBackend)
        }

        private fun outputLooksValid(input: FloatArray, output: FloatArray): Boolean {
            if (output.size != input.size || output.isEmpty()) return false
            var inEnergy = 0.0
            var outEnergy = 0.0
            val step = (output.size / 2048).coerceAtLeast(1)
            var i = 0
            while (i < output.size) {
                val v = output[i]
                if (!v.isFinite()) return false
                outEnergy += v * v
                inEnergy += input[i] * input[i]
                i += step
            }
            return inEnergy <= 1e-10 || outEnergy > 1e-10
        }

        private fun executeOnce(
            inputNchw: FloatArray,
            shape: LongArray,
            outputNchw: FloatArray?,
            shrinkArena: Boolean,
        ): FloatArray {
            val bufIn = reusableDirectBuffer(inputNchw.size)
            bufIn.put(inputNchw)
            bufIn.flip()
            val runOpts = OrtSession.RunOptions()
            if (shrinkArena) {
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
                activeRunOpts.compareAndSet(runOpts, null)
                runCatching { runOpts.close() }
                if (shrinkArena) directInputBuf = null
            }
        }

        override fun cancelActive() {
            runCatching { activeRunOpts.get()?.setTerminate(true) }
        }

        override fun close() {
            cancelActive()
            directInputBuf = null
            runCatching { session.close() }
        }
    }

    private companion object {
        private const val ANDROID_IDLE_CLOSE_MS = 60_000L
        @Volatile private var qnnFailed = false
        @Volatile private var qnnGpuFailed = false
        @Volatile private var xnnpackFailed = false
        @Volatile private var nnapiFailed = false
    }
}
