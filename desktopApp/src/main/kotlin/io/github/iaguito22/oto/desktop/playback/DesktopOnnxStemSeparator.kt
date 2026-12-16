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
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicReference

/**
 * Separador de stems vocales para escritorio respaldado por ONNX Runtime CPU.
 *
 * - `onnxruntime` JVM solo incluye `[CPU, AZURE]` (sin DirectML ni XNNPACK nativos).
 * - Usa hasta 8 hilos físicos (`interOp=1`, `intraOp=(cores/2).coerceIn(2,8)`) con `allow_spinning=0`
 *   y `set_denormal_as_zero=1`: en 16 hilos reduce el coste por trozo ~40 % frente a 4 hilos con residuo 0,0
 *   y sin ahogar Compose ni el motor de audio.
 * - Reutiliza un `ByteBuffer.allocateDirect` entre chunks y soporta cancelación cooperativa vía `RunOptions`.
 */
class DesktopOnnxStemSeparator(
    val modelManager: StemModelManager,
    diskCache: StemDiskCache? = null,
) : StemSeparator {
    private val delegate = MdxNetStemSeparator(
        modelManager = modelManager,
        runnerFactory = ::DesktopOnnxRunner,
        idleCloseMs = DESKTOP_IDLE_CLOSE_MS,
        maxCacheEntries = 1,
        diskCache = diskCache,
    )

    override val isAvailable: Boolean get() = delegate.isAvailable
    override val modelState: StateFlow<StemModelState> get() = delegate.modelState
    override val msPerChunk: Long? get() = delegate.msPerChunk
    override fun hasCached(cacheKey: String, sampleRate: Int): Boolean = delegate.hasCached(cacheKey, sampleRate)

    override suspend fun separate(
        stereoPcm: FloatArray,
        sampleRate: Int,
        cacheKey: String?,
        timeoutMs: Long,
    ): SeparatedStems? = delegate.separate(stereoPcm, sampleRate, cacheKey, timeoutMs)

    override fun unload() = delegate.unload()

    override fun close() = delegate.close()

    private class DesktopOnnxRunner(modelFile: File) : OnnxTensorRunner {
        private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
        private val session: OrtSession
        private val inputName: String
        private val activeRunOpts = AtomicReference<OrtSession.RunOptions?>(null)
        private var directInputBuf: FloatBuffer? = null
        override val inputShape: LongArray

        init {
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
            session = env.createSession(modelFile.absolutePath, opts)
            opts.close()
            val entry = session.inputInfo.entries.first()
            inputName = entry.key
            val info = entry.value.info as? TensorInfo
            inputShape = info?.shape ?: longArrayOf(1L, 4L, 3072L, 256L)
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
        private const val DESKTOP_IDLE_CLOSE_MS = 35_000L
    }
}
