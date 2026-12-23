package io.github.iaguito22.oto.dj.ort

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.iaguito22.oto.dj.beat.BeatLogits
import io.github.iaguito22.oto.dj.beat.ClosableBeatModel
import io.github.iaguito22.oto.dj.beat.NeuralBeatTracker
import io.github.iaguito22.oto.dj.beat.NeuralBeats
import java.io.File
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * El modelo de pulsos (Beat This! final0 en int8, empaquetado en `:core`) con ONNX Runtime en CPU. Cada plataforma abre
 * la sesión con sus hilos y sus aceleradores ([BeatModelSource.open]).
 */
abstract class OrtBeatModel(private val session: OrtSession) : ClosableBeatModel {
    private val env = OrtEnvironment.getEnvironment()
    private val runs = ActiveRuns()
    private val shape = longArrayOf(1L, NeuralBeatTracker.CHUNK.toLong(), NeuralBeatTracker.BANDS.toLong())

    /** Búferes directos (768 KB) que se reutilizan: tantos como trozos a la vez sobre la misma sesión. */
    private val inputs = ConcurrentLinkedQueue<FloatBuffer>()

    override fun run(spect: FloatArray): BeatLogits {
        val input = inputs.poll() ?: directFloats(NeuralBeatTracker.CHUNK * NeuralBeatTracker.BANDS)
        try {
            input.clear()
            input.put(spect)
            input.flip()
            return runs.run { options ->
                OnnxTensor.createTensor(env, input, shape).use { tensor ->
                    session.run(mapOf("spect" to tensor), options).use { BeatLogits(read(it, "beat"), read(it, "downbeat")) }
                }
            }
        } finally {
            inputs.offer(input)
        }
    }

    private fun read(result: OrtSession.Result, name: String): FloatArray {
        val buf = (result.get(name).get() as OnnxTensor).floatBuffer
        return FloatArray(buf.remaining()).also { buf.get(it) }
    }

    override fun cancelActive() = runs.cancel()

    override fun close() {
        cancelActive()
        inputs.clear()
        runCatching { session.close() }
    }
}

/** De dónde se abre el modelo: del disco (evita ~65 MB de pico en el heap) o, si no se pudo dejar ahí, de memoria. */
class BeatModelSource private constructor(private val file: File?, private val bytes: ByteArray?) {
    /**
     * Sin arena ni mem-pattern: con un Transformer de 1500 fotogramas retenían 600-780 MB nativos.
     */
    fun open(intraThreads: Int, configure: OrtSession.SessionOptions.() -> Unit = {}): OrtSession =
        ortOptions(intraThreads).openSession({
            setCPUArenaAllocator(false)
            setMemoryPatternOptimization(false)
            configure()
        }) { options -> if (file != null) createSession(file.absolutePath, options) else createSession(bytes!!, options) }

    companion object {
        fun bundled(cacheDir: File): BeatModelSource {
            val file = runCatching { NeuralBeats.bundledModelFile(cacheDir) }.getOrNull()
            return BeatModelSource(file, if (file != null) null else requireNotNull(NeuralBeats.bundledModel()) { "falta ${NeuralBeats.MODEL_RESOURCE}" })
        }
    }
}
