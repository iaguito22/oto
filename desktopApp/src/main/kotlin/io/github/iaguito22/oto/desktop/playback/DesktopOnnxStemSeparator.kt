package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.ort.OrtTensorRunner
import io.github.iaguito22.oto.dj.ort.openSession
import io.github.iaguito22.oto.dj.ort.ortOptions
import io.github.iaguito22.oto.dj.stems.DelegatedStemSeparator
import ai.onnxruntime.OrtSession
import io.github.iaguito22.oto.dj.stems.MdxNetStemSeparator
import io.github.iaguito22.oto.dj.stems.StemDiskCache
import io.github.iaguito22.oto.dj.stems.StemModelManager
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer

/**
 * Separador de stems vocales para escritorio respaldado por ONNX Runtime.
 *
 * - Si el plugin oficial `WebGpuExecutionProvider` ([DesktopOnnxGpuProvider]) está instalado y sano, acelera
 *   `UVR-MDX-NET-Inst_HQ_3.onnx` en GPU (~540 ms/trozo frente a ~3 200 ms/trozo en CPU, ~6× más rápido, residuo
 *   −95,1 dB) en cualquier GPU Windows D3D12 / Linux Vulkan / macOS Metal.
 * - Si no está disponible o falla en ejecución, cae de forma automática y transparente a CPU
 *   (`interOp=1`, `intraOp=`[cpuThreads], `allow_spinning=0`, `set_denormal_as_zero=1`) reintentando
 *   el trozo actual sin perder stems.
 * - Reutiliza un `ByteBuffer.allocateDirect` entre trozos y soporta cancelación cooperativa vía `RunOptions`.
 */
class DesktopOnnxStemSeparator(
    val modelManager: StemModelManager,
    diskCache: StemDiskCache? = null,
    timingFile: File? = null,
) : DelegatedStemSeparator() {
    @Volatile private var lastProvider: String =
        // Si un cierre anterior del driver dejó `disabled.flag`, la primera separación irá por CPU.
        if (DesktopOnnxGpuProvider.likelyUsable()) "WebGPU" else "CPU"
    val activeProvider: String get() = lastProvider

    override lateinit var delegate: MdxNetStemSeparator
        private set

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

    private class DesktopOnnxRunner(
        private val modelFile: File,
        private val onProviderChanged: (String) -> Unit,
    ) : OrtTensorRunner() {
        private val gate = DesktopSessionGate()
        @Volatile private var usingGpu: Boolean
        @Volatile private var gpuVerified = false
        @Volatile private var cancelled = false

        init {
            val (created, isGpu) = createBestSession()
            use(created)
            usingGpu = isGpu
            onProviderChanged(if (isGpu) "WebGPU" else "CPU")
        }

        private fun createBestSession(): Pair<OrtSession, Boolean> {
            val gpuDevice = DesktopOnnxGpuProvider.selectWebGpuDevice(env)
            if (gpuDevice != null) {
                // Un hilo: el suyo. El segundo lo crea ONNX a prioridad normal y le quita el turno a la música.
                runCatching { createSession(intraThreads = 1) { addExecutionProvider(listOf(gpuDevice), emptyMap()) } }
                    .onSuccess { return it to true }
                    .onFailure { DesktopOnnxGpuProvider.disableForProcess("createSession GPU: ${it.message}") }
            }
            return createCpuSession() to false
        }

        private fun createCpuSession(): OrtSession =
            createSession(cpuThreads(Runtime.getRuntime().availableProcessors()))

        private fun createSession(intraThreads: Int, provider: OrtSession.SessionOptions.() -> Unit = {}): OrtSession =
            ortOptions(intraThreads).openSession(provider) { createSession(modelFile.absolutePath, it) }

        override fun infer(
            inputNchw: FloatArray,
            shape: LongArray,
            outputNchw: FloatArray?,
            shrinkArena: Boolean,
        ): FloatArray = gate.run {
            try {
                cancelled = false
                execute(inputNchw, shape, outputNchw, shrinkArena, cpuArena = !usingGpu).also {
                    if (usingGpu && !gpuVerified) {
                        gpuVerified = true
                        DesktopOnnxGpuProvider.markProbeSucceeded()
                    }
                }
            } catch (t: Throwable) {
                if (usingGpu && !cancelled) {
                    // Fallo real de ejecución GPU (p. ej. dispositivo perdido / OOM): caer a CPU y reintentar el trozo.
                    Timber.tag("oto.mix").w(t, "Fallo ejecutando stems en WebGPU; reintentando en CPU")
                    DesktopOnnxGpuProvider.disableForProcess("run GPU: ${t.message}")
                    usingGpu = false
                    onProviderChanged("CPU")
                    val old = use(createCpuSession())
                    runCatching { old?.close() }
                    execute(inputNchw, shape, outputNchw, shrinkArena, cpuArena = !usingGpu)
                } else {
                    throw t
                }
            }
        }

        override fun cancelActive() {
            cancelled = true
            super.cancelActive()
        }

        override fun close() {
            cancelActive()
            gate.close(::release)
        }
    }

    internal companion object {
        private const val DESKTOP_IDLE_CLOSE_MS = 35_000L

        /** Un cuarto de los hilos, 4 como mucho: los nativos van a prioridad normal y con 8 se atascaba todo el PC. */
        fun cpuThreads(logicalCores: Int): Int = (logicalCores / 4).coerceIn(2, 4)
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