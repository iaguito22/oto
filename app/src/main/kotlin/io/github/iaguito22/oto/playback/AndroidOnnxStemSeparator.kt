package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.dj.ort.OrtTensorRunner
import io.github.iaguito22.oto.dj.ort.openSession
import io.github.iaguito22.oto.dj.ort.ortOptions
import io.github.iaguito22.oto.dj.stems.DelegatedStemSeparator
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.os.Build
import android.os.Process
import android.system.Os
import io.github.iaguito22.oto.dj.stems.MdxNetStemSeparator
import io.github.iaguito22.oto.dj.stems.StemDiskCache
import io.github.iaguito22.oto.dj.stems.StemModelManager
import java.io.File
import java.util.EnumSet

/**
 * Separador de stems vocales para Android con ONNX Runtime.
 *
 * Orden de proveedores de ejecución (de mayor a menor velocidad real en ARM64):
 * 1. **QNN HTP FP16** (Hexagon NPU en Snapdragon con `libQnnHtp.so` público, p. ej. Nothing Phone 2),
 *    con caché de contexto compilado en disco (`ep.context_enable`) y validación de salida en el primer trozo.
 * 2. **QNN GPU FP16** (`libQnnGpu.so`, respaldo GPU si HTP falla o no está soportado).
 * 3. **XNNPACK multi-hilo** (kernels NEON/FP16 en los núcleos grandes, sin copias NNAPI↔CPU).
 * 4. **NNAPI FP16** (`NNAPIFlags.USE_FP16`, solo si XNNPACK no está disponible).
 * 5. **CPU multi-hilo** (`ALL_OPT`).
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
) : DelegatedStemSeparator() {
    @Volatile private var activeBackendName: String? = null

    private fun expectedBackendName(): String {
        val modelFile = modelManager.modelPathIfReady() ?: return "UNKNOWN"
        return when {
            !qnnFailed && !isEpMarkedUnsupported(modelFile, "qnn_htp") -> Backend.QNN_HTP.name
            !qnnGpuFailed && !isEpMarkedUnsupported(modelFile, "qnn_gpu") -> Backend.QNN_GPU.name
            !xnnpackFailed -> Backend.XNNPACK.name
            !nnapiFailed -> Backend.NNAPI_FP16.name
            else -> Backend.CPU.name
        }
    }

    override lateinit var delegate: MdxNetStemSeparator
        private set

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
    ) : OrtTensorRunner() {
        // Máximo 3 hilos: aprovecha los núcleos grandes en ARM big.LITTLE sin disparar el núcleo Prime de alto consumo.
        private val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 3)
        private var backend: Backend
        private var qnnVerified = false

        init {
            val (created, chosen) = createBestSession(allowQnn = !qnnFailed)
            use(created)
            backend = chosen
            onBackendChanged(chosen)
        }

        private fun qnnContextFile(): File =
            File(modelFile.parentFile, "${modelFile.nameWithoutExtension}.qnn_htp_ctx.onnx")

        private fun openSession(
            file: File = modelFile,
            intraThreads: Int = threads,
            provider: OrtSession.SessionOptions.() -> Unit,
        ): OrtSession = ortOptions(intraThreads).openSession(provider) { createSession(file.absolutePath, it) }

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
            fun ready(what: String) = MixLog.i("stems: sesión $what en ${(System.nanoTime() - t0) / 1_000_000L} ms")

            // 1. QNN HTP FP16 (Hexagon NPU, p. ej. Snapdragon 8+ Gen 1)
            if (allowQnn && !isEpMarkedUnsupported(modelFile, "qnn_htp")) {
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
                        openSession(ctxFile) { addQnn(qnnMap) }
                    }.onFailure {
                        MixLog.i("stems: QNN HTP caché falló (${it.message?.take(120)})")
                    }.getOrNull()
                    if (cached != null) {
                        ready("${Backend.QNN_HTP.label} (caché) lista")
                        return cached to Backend.QNN_HTP
                    }
                    runCatching { ctxFile.delete() }
                }
                val compiled = runCatching {
                    openSession {
                        addConfigEntry("ep.context_enable", "1")
                        addConfigEntry("ep.context_file_path", ctxFile.absolutePath)
                        addQnn(qnnMap)
                    }
                }.onFailure {
                    MixLog.i("stems: QNN HTP (con caché) falló (${it.message?.take(120)})")
                }.getOrNull()
                if (compiled != null) {
                    // Si `ep.context_enable` no escribió el contexto, QNN SetupBackend falló silenciosamente y cayó a CPU.
                    if (ctxFile.isFile && ctxFile.length() > 1024L) {
                        ready("${Backend.QNN_HTP.label} (ctx=${ctxFile.length() / 1024} KB) lista")
                        return compiled to Backend.QNN_HTP
                    }
                    MixLog.i("stems: QNN HTP no generó contexto (cayó a CPU), pruebo QNN GPU")
                    runCatching { compiled.close() }
                    runCatching { ctxFile.delete() }
                } else {
                    runCatching { ctxFile.delete() }
                }
                qnnFailed = true
                markEpUnsupported(modelFile, "qnn_htp")
            }

            // 2. QNN GPU FP16 (Adreno GPU en Snapdragon)
            if (!qnnGpuFailed && !isEpMarkedUnsupported(modelFile, "qnn_gpu")) {
                configureQnnEnv()
                val gpu = runCatching {
                    openSession { addQnn(mapOf("backend_path" to qnnBackendPath("libQnnGpu.so"))) }
                }.onFailure {
                    MixLog.i("stems: QNN GPU falló (${it.message?.take(120)})")
                }.getOrNull()
                if (gpu != null) {
                    ready("${Backend.QNN_GPU.label} lista")
                    return gpu to Backend.QNN_GPU
                }
                qnnGpuFailed = true
                markEpUnsupported(modelFile, "qnn_gpu")
            }

            // 3. XNNPACK multi-hilo (NEON/FP16 en cores grandes ARM64; intra_op=1 en ORT para evitar contienda de hilos)
            if (!xnnpackFailed) {
                val xnn = runCatching {
                    openSession(intraThreads = 1) { addXnnpack(mapOf("intra_op_num_threads" to threads.toString())) }
                }.getOrNull()
                if (xnn != null) {
                    ready("${Backend.XNNPACK.label} (${threads}h) lista")
                    return xnn to Backend.XNNPACK
                }
                xnnpackFailed = true
            }

            // 4. NNAPI FP16 (respaldo si XNNPACK no existe)
            if (!nnapiFailed) {
                val nnapi = runCatching {
                    openSession { addNnapi(EnumSet.of(NNAPIFlags.USE_FP16)) }
                }.getOrNull()
                if (nnapi != null) {
                    ready("${Backend.NNAPI_FP16.label} (${threads}h) lista")
                    return nnapi to Backend.NNAPI_FP16
                }
                nnapiFailed = true
            }

            // 5. CPU multi-hilo
            val cpu = openSession {}
            ready("${Backend.CPU.label} (${threads}h) lista")
            return cpu to Backend.CPU
        }

        override fun infer(
            inputNchw: FloatArray,
            shape: LongArray,
            outputNchw: FloatArray?,
            shrinkArena: Boolean,
        ): FloatArray {
            val result = try {
                execute(inputNchw, shape, outputNchw, shrinkArena)
            } catch (t: Throwable) {
                if (backend == Backend.QNN_HTP || backend == Backend.QNN_GPU) {
                    fallbackFromQnn("error en inferencia (${t.message?.take(80)})")
                    return execute(inputNchw, shape, outputNchw, shrinkArena)
                }
                throw t
            }
            if ((backend == Backend.QNN_HTP || backend == Backend.QNN_GPU) && !qnnVerified) {
                if (!outputLooksValid(inputNchw, result)) {
                    fallbackFromQnn("salida no válida o vacía")
                    return execute(inputNchw, shape, outputNchw, shrinkArena)
                }
                qnnVerified = true
            }
            return result
        }

        private fun fallbackFromQnn(reason: String) {
            MixLog.i("stems: ${backend.label} descartado ($reason), cambio a respaldo")
            if (backend == Backend.QNN_HTP) {
                qnnFailed = true
                markEpUnsupported(modelFile, "qnn_htp")
                runCatching { qnnContextFile().delete() }
            } else if (backend == Backend.QNN_GPU) {
                qnnGpuFailed = true
                markEpUnsupported(modelFile, "qnn_gpu")
            }
            release()
            val (nextSession, nextBackend) = createBestSession(allowQnn = false)
            use(nextSession)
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

        override fun close() {
            cancelActive()
            release()
        }
    }

    private companion object {
        private const val ANDROID_IDLE_CLOSE_MS = 60_000L
        @Volatile private var qnnFailed = false
        @Volatile private var qnnGpuFailed = false
        @Volatile private var xnnpackFailed = false
        @Volatile private var nnapiFailed = false

        // Un proveedor que falló se recuerda en disco mientras no cambien ni el sistema ni el modelo.
        private fun epFailMarker(model: File, tag: String) = File(model.parentFile, "${model.nameWithoutExtension}.$tag.unsupported")

        private fun epStamp(model: File) = "${Build.FINGERPRINT.orEmpty()}|${model.length()}|${model.lastModified()}"

        private fun isEpMarkedUnsupported(model: File, tag: String): Boolean = runCatching {
            val f = epFailMarker(model, tag)
            f.isFile && f.readText().trim() == epStamp(model)
        }.getOrDefault(false)

        private fun markEpUnsupported(model: File, tag: String) {
            runCatching { epFailMarker(model, tag).writeText(epStamp(model)) }
        }
    }
}
