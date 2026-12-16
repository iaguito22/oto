package io.github.iaguito22.oto.desktop.playback

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.dj.beat.BeatLogits
import io.github.iaguito22.oto.dj.beat.ClosableBeatModel
import io.github.iaguito22.oto.dj.beat.NeuralBeatTracker
import io.github.iaguito22.oto.dj.beat.NeuralBeats
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * El modelo de pulsos (Beat This! final0 en int8, empaquetado en `:core`) con ONNX Runtime en CPU.
 *
 * - Carga el modelo desde disco ([NeuralBeats.bundledModelFile]) para evitar picos de ~65 MB en heap JVM.
 * - Desactiva la arena BFC y el mem-pattern de ORT (evita retener ~600–780 MB nativos de activaciones del Transformer)
 *   y desactiva el *busy-spinning* de hilos (`allow_spinning=0`) para no quemar CPU entre operadores.
 */
internal class DesktopOnnxBeatModel private constructor(
    modelFile: File?,
    modelBytes: ByteArray?,
) : ClosableBeatModel {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val input = ByteBuffer.allocateDirect(NeuralBeatTracker.CHUNK * NeuralBeatTracker.BANDS * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val shape = longArrayOf(1L, NeuralBeatTracker.CHUNK.toLong(), NeuralBeatTracker.BANDS.toLong())

    init {
        val opts = OrtSession.SessionOptions().apply {
            setInterOpNumThreads(1)
            // 1 hilo intra-op: análisis en segundo plano con ~180 s de margen; evita picos de 300-400 % CPU compitiendo con UI 120 Hz.
            setIntraOpNumThreads(1)
            setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            // Beat This es un Transformer de 1500 frames: el BFC arena y mem-pattern retenían >700 MB nativos en Windows.
            setCPUArenaAllocator(false)
            setMemoryPatternOptimization(false)
            runCatching {
                addConfigEntry("session.intra_op.allow_spinning", "0")
                addConfigEntry("session.inter_op.allow_spinning", "0")
                addConfigEntry("session.set_denormal_as_zero", "1")
            }
        }
        session = try {
            if (modelFile != null) env.createSession(modelFile.absolutePath, opts)
            else env.createSession(requireNotNull(modelBytes), opts)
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
            NeuralBeats.idleCloseMs = 12_000L
            NeuralBeats.factory = {
                val file = runCatching { NeuralBeats.bundledModelFile(OtoDirs.cacheDir) }.getOrNull()
                if (file != null) {
                    DesktopOnnxBeatModel(modelFile = file, modelBytes = null)
                } else {
                    DesktopOnnxBeatModel(
                        modelFile = null,
                        modelBytes = requireNotNull(NeuralBeats.bundledModel()) { "falta ${NeuralBeats.MODEL_RESOURCE}" },
                    )
                }
            }
        }
    }
}
