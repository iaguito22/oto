package io.github.iaguito22.oto.desktop.playback

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.dj.beat.BeatLogits
import io.github.iaguito22.oto.dj.beat.ClosableBeatModel
import io.github.iaguito22.oto.dj.beat.NeuralBeatTracker
import io.github.iaguito22.oto.dj.beat.NeuralBeats
import io.github.iaguito22.oto.dj.beat.ParallelBeatModel
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * El modelo de pulsos (Beat This! final0 en int8, empaquetado en `:core`) con ONNX Runtime en CPU.
 *
 * - Carga el modelo desde disco ([NeuralBeats.bundledModelFile]) para evitar picos de ~65 MB en heap JVM.
 * - Trozos de 30 s sobre una única sesión compartida ([ParallelBeatModel]): dos a la vez si una mezcla espera el
 *   análisis ([urgent]) y uno si es por adelantado. Cada trozo a la vez suma ~320 MB nativos de pico y gasta más CPU en
 *   total (21/12, 4 trozos: 4 a la vez +1335 MB, 47 s de CPU, 12,6 s; 2 → +687 MB, 42 s, 15,4 s; 1 → +361 MB, 33 s,
 *   20,8 s). La salida es la misma bit a bit.
 * - Mantiene desactivados la arena BFC y el mem-pattern de ORT (evita retener ~600–780 MB nativos de activaciones del
 *   Transformer) y `allow_spinning=0` para no competir con la UI a 120 Hz.
 */
internal class DesktopOnnxBeatModel private constructor(
    modelFile: File?,
    modelBytes: ByteArray?,
) : ClosableBeatModel, ParallelBeatModel {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val runOptsLock = Any()
    private val activeRunOpts = HashSet<OrtSession.RunOptions>()
    private val shape = longArrayOf(1L, NeuralBeatTracker.CHUNK.toLong(), NeuralBeatTracker.BANDS.toLong())

    private val maxWorkers = computeWorkers(Runtime.getRuntime().availableProcessors())
    override val maxConcurrency: Int get() = if (urgent()) maxWorkers else 1

    /** Búfer directo por hilo (768 KB) para ejecutar varios trozos a la vez sobre la misma sesión `OrtSession`. */
    private val threadInput = ThreadLocal.withInitial<FloatBuffer> {
        ByteBuffer.allocateDirect(NeuralBeatTracker.CHUNK * NeuralBeatTracker.BANDS * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
    }

    init {
        val cores = Runtime.getRuntime().availableProcessors()
        val intra = computeIntraThreads(cores)
        val opts = OrtSession.SessionOptions().apply {
            setInterOpNumThreads(1)
            setIntraOpNumThreads(intra)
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
        val input = threadInput.get()
        input.clear()
        input.put(spect)
        input.flip()
        val runOpts = OrtSession.RunOptions()
        synchronized(runOptsLock) { activeRunOpts.add(runOpts) }
        try {
            OnnxTensor.createTensor(env, input, shape).use { tensor ->
                session.run(mapOf("spect" to tensor), runOpts).use { result ->
                    return BeatLogits(read(result, "beat"), read(result, "downbeat"))
                }
            }
        } finally {
            synchronized(runOptsLock) {
                activeRunOpts.remove(runOpts)
                runCatching { runOpts.close() }
            }
        }
    }

    override fun cancelActive() {
        synchronized(runOptsLock) {
            for (opts in activeRunOpts) {
                runCatching { opts.setTerminate(true) }
            }
        }
    }

    private fun read(result: OrtSession.Result, name: String): FloatArray {
        val buf = (result.get(name).get() as OnnxTensor).floatBuffer
        return FloatArray(buf.remaining()).also { buf.get(it) }
    }

    override fun close() {
        cancelActive()
        runCatching { session.close() }
    }

    companion object {
        /** Si algo espera el análisis en marcha (una mezcla, el DJ rápido). Lo pone [DesktopPlayerConnection]. */
        @Volatile var urgent: () -> Boolean = { true }

        internal fun computeWorkers(logicalCores: Int): Int = (logicalCores / 4).coerceIn(1, 2)

        internal fun computeIntraThreads(logicalCores: Int): Int = if (logicalCores >= 4) 2 else 1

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
