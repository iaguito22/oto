package io.github.iaguito22.oto.desktop.playback

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.iaguito22.oto.dj.beat.BeatLogits
import io.github.iaguito22.oto.dj.beat.ClosableBeatModel
import io.github.iaguito22.oto.dj.beat.NeuralBeatTracker
import io.github.iaguito22.oto.dj.beat.NeuralBeats
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * El modelo de pulsos (Beat This! final0 en int8, empaquetado en `:core`) con ONNX Runtime en CPU. Pocos hilos: analiza
 * mientras suena música y no debe quitarle CPU al audio ni a la interfaz. Medido en el PC de Iago con 2 hilos (11/12,
 * Python): 1,9 s por trozo de 30 s.
 */
internal class DesktopOnnxBeatModel(modelBytes: ByteArray) : ClosableBeatModel {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val input = ByteBuffer.allocateDirect(NeuralBeatTracker.CHUNK * NeuralBeatTracker.BANDS * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val shape = longArrayOf(1L, NeuralBeatTracker.CHUNK.toLong(), NeuralBeatTracker.BANDS.toLong())

    init {
        val opts = OrtSession.SessionOptions().apply {
            setInterOpNumThreads(1)
            setIntraOpNumThreads((Runtime.getRuntime().availableProcessors() / 4).coerceIn(1, 2))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        session = try {
            env.createSession(modelBytes, opts)
        } finally {
            opts.close()
        }
    }

    override fun run(spect: FloatArray): BeatLogits {
        input.clear()
        input.put(spect)
        input.flip()
        OnnxTensor.createTensor(env, input, shape).use { tensor ->
            session.run(mapOf("spect" to tensor)).use { result ->
                return BeatLogits(read(result, "beat"), read(result, "downbeat"))
            }
        }
    }

    private fun read(result: OrtSession.Result, name: String): FloatArray {
        val buf = (result.get(name).get() as OnnxTensor).floatBuffer
        return FloatArray(buf.remaining()).also { buf.get(it) }
    }

    override fun close() {
        runCatching { session.close() }
    }

    companion object {
        /** Lo deja listo para el análisis (se carga la primera vez que hace falta). */
        fun install(log: (String) -> Unit) {
            NeuralBeats.log = log
            NeuralBeats.factory = {
                DesktopOnnxBeatModel(requireNotNull(NeuralBeats.bundledModel()) { "falta ${NeuralBeats.MODEL_RESOURCE}" })
            }
        }
    }
}
