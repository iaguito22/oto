package io.github.iaguito22.oto.dj.ort

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import io.github.iaguito22.oto.dj.stems.OnnxTensorRunner
import java.nio.FloatBuffer

/**
 * El modelo que separa voces, con ONNX Runtime. Cada plataforma elige el acelerador y qué hacer si falla ([infer]); aquí
 * va lo común: el búfer de entrada que se reutiliza entre trozos, la inferencia y la cancelación.
 */
abstract class OrtTensorRunner : OnnxTensorRunner {
    protected val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    @Volatile private lateinit var session: OrtSession
    private lateinit var inputName: String
    private val runs = ActiveRuns()
    private var input: FloatBuffer? = null

    final override lateinit var inputShape: LongArray
        private set

    /** Las inferencias que vienen van con [created]. Devuelve la sesión anterior, sin cerrarla. */
    protected fun use(created: OrtSession): OrtSession? {
        val before = if (::session.isInitialized) session else null
        if (before == null) {
            val entry = created.inputInfo.entries.first()
            inputName = entry.key
            inputShape = (entry.value.info as? TensorInfo)?.shape ?: longArrayOf(1L, 4L, 3072L, 256L)
        }
        session = created
        return before
    }

    protected abstract fun infer(inputNchw: FloatArray, shape: LongArray, outputNchw: FloatArray?, shrinkArena: Boolean): FloatArray

    final override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray = infer(inputNchw, shape, outputNchw = null, shrinkArena = false)

    final override fun runInto(inputNchw: FloatArray, shape: LongArray, outputNchw: FloatArray, shrinkArena: Boolean): FloatArray =
        infer(inputNchw, shape, outputNchw, shrinkArena)

    /** Un trozo con la sesión de ahora. [cpuArena]: la sesión usa la arena de la CPU, que [shrinkArena] encoge al acabar. */
    protected fun execute(inputNchw: FloatArray, shape: LongArray, outputNchw: FloatArray?, shrinkArena: Boolean, cpuArena: Boolean = true): FloatArray {
        val buf = input?.takeIf { it.capacity() == inputNchw.size } ?: directFloats(inputNchw.size).also { input = it }
        buf.clear()
        buf.put(inputNchw)
        buf.flip()
        try {
            return runs.run({ if (shrinkArena && cpuArena) addRunConfigEntry("memory.enable_memory_arena_shrinkage", "cpu:0") }) { options ->
                OnnxTensor.createTensor(env, buf, shape).use { tensor ->
                    session.run(mapOf(inputName to tensor), options).use { results ->
                        val out = (results[0] as OnnxTensor).floatBuffer
                        val size = out.remaining()
                        (outputNchw?.takeIf { it.size == size } ?: FloatArray(size)).also { out.get(it) }
                    }
                }
            }
        } finally {
            if (shrinkArena) input = null
        }
    }

    override fun cancelActive() = runs.cancel()

    /** Suelta la sesión y el búfer. */
    protected fun release() {
        input = null
        runCatching { session.close() }
    }
}
