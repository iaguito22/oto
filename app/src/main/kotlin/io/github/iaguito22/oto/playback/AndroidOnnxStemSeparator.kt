package io.github.iaguito22.oto.playback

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
 * Separador de stems vocales para Android con ONNX Runtime (NNAPI si es estable, respaldo CPU ligero).
 *
 * - Cierra la sesión nativa tras 50 s de inactividad para evitar expulsiones LMK en segundo plano.
 * - Recuerda si NNAPI falló en el proceso para no compilar el grafo de 64 MB dos veces en cada recarga.
 * - Usa `ByteBuffer.allocateDirect` reutilizado y `RunOptions.setTerminate(true)` para cancelación inmediata.
 */
class AndroidOnnxStemSeparator(
    val modelManager: StemModelManager,
) : StemSeparator {
    private val delegate = MdxNetStemSeparator(
        modelManager = modelManager,
        runnerFactory = ::AndroidOnnxRunner,
        idleCloseMs = ANDROID_IDLE_CLOSE_MS,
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

    private class AndroidOnnxRunner(modelFile: File) : OnnxTensorRunner {
        private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
        private val session: OrtSession
        private val inputName: String
        private val activeRunOpts = AtomicReference<OrtSession.RunOptions?>(null)
        private var directInputBuf: FloatBuffer? = null
        override val inputShape: LongArray

        init {
            val buildOpts = { useNnapi: Boolean ->
                OrtSession.SessionOptions().apply {
                    setInterOpNumThreads(1)
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(
                        if (useNnapi) OrtSession.SessionOptions.OptLevel.ALL_OPT
                        else OrtSession.SessionOptions.OptLevel.BASIC_OPT,
                    )
                    if (useNnapi) addNnapi()
                }
            }
            var created: OrtSession? = null
            var optsUsed: OrtSession.SessionOptions? = null
            if (!nnapiFailed) {
                try {
                    val nnapiOpts = buildOpts(true)
                    optsUsed = nnapiOpts
                    created = env.createSession(modelFile.absolutePath, nnapiOpts)
                } catch (_: Throwable) {
                    nnapiFailed = true
                    runCatching { optsUsed?.close() }
                    optsUsed = null
                }
            }
            if (created == null) {
                val cpuOpts = buildOpts(false)
                optsUsed = cpuOpts
                created = env.createSession(modelFile.absolutePath, cpuOpts)
            }
            session = requireNotNull(created)
            runCatching { optsUsed?.close() }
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
        private const val ANDROID_IDLE_CLOSE_MS = 50_000L
        @Volatile private var nnapiFailed = false
    }
}
