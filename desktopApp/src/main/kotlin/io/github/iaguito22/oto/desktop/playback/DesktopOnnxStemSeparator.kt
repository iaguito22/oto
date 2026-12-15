package io.github.iaguito22.oto.desktop.playback

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import io.github.iaguito22.oto.dj.stems.MdxNetStemSeparator
import io.github.iaguito22.oto.dj.stems.OnnxTensorRunner
import io.github.iaguito22.oto.dj.stems.SeparatedStems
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
 * - Acota hilos (`interOp=1`, `intraOp=(cores/2).coerceIn(2,4)`) para no ahogar Compose ni el motor de audio.
 * - Reutiliza un `ByteBuffer.allocateDirect` entre chunks y soporta cancelación cooperativa vía `RunOptions`.
 */
class DesktopOnnxStemSeparator(
    val modelManager: StemModelManager,
) : StemSeparator {
    private val delegate = MdxNetStemSeparator(
        modelManager = modelManager,
        runnerFactory = ::DesktopOnnxRunner,
        idleCloseMs = DESKTOP_IDLE_CLOSE_MS,
    )

    override val isAvailable: Boolean get() = delegate.isAvailable
    override val modelState: StateFlow<StemModelState> get() = delegate.modelState
    override val msPerChunk: Long? get() = delegate.msPerChunk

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
            val intra = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
            val opts = OrtSession.SessionOptions().apply {
                setInterOpNumThreads(1)
                setIntraOpNumThreads(intra)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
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

        override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray {
            val bufIn = reusableDirectBuffer(inputNchw.size)
            bufIn.put(inputNchw)
            bufIn.flip()
            val runOpts = OrtSession.RunOptions()
            activeRunOpts.set(runOpts)
            try {
                OnnxTensor.createTensor(env, bufIn, shape).use { tensor ->
                    session.run(mapOf(inputName to tensor), runOpts).use { results ->
                        val outTensor = results[0] as OnnxTensor
                        val buf = outTensor.floatBuffer
                        val out = FloatArray(buf.remaining())
                        buf.get(out)
                        return out
                    }
                }
            } finally {
                activeRunOpts.compareAndSet(runOpts, null)
                runCatching { runOpts.close() }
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
        private const val DESKTOP_IDLE_CLOSE_MS = 2 * 60_000L
    }
}
