package io.github.iaguito22.oto.playback

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.iaguito22.oto.dj.beat.BeatLogits
import io.github.iaguito22.oto.dj.beat.ClosableBeatModel
import io.github.iaguito22.oto.dj.beat.NeuralBeatTracker
import io.github.iaguito22.oto.dj.beat.NeuralBeats
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * El modelo de pulsos (Beat This! final0 en int8, empaquetado en `:core`) con ONNX Runtime en CPU, 2 hilos.
 *
 * - Abre el modelo desde disco ([NeuralBeats.bundledModelFile]) evitando leer 22 MB a heap ART en cada recarga.
 * - Desactiva arena BFC y mem-pattern (evita retener cientos de MB nativos del Transformer) y el spin-wait de hilos
 *   (`allow_spinning=0`) que quema batería en ARM big.LITTLE.
 */
internal class AndroidOnnxBeatModel private constructor(
    modelFile: File?,
    modelBytes: ByteArray?,
) : ClosableBeatModel {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val runOptsLock = Any()
    private var activeRunOpts: OrtSession.RunOptions? = null
    private val input = ByteBuffer.allocateDirect(NeuralBeatTracker.CHUNK * NeuralBeatTracker.BANDS * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val shape = longArrayOf(1L, NeuralBeatTracker.CHUNK.toLong(), NeuralBeatTracker.BANDS.toLong())

    init {
        val t0 = System.nanoTime()
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 3)
        fun buildOpts(useXnnpack: Boolean) = OrtSession.SessionOptions().apply {
            setInterOpNumThreads(1)
            // Con XNNPACK, intra_op=1 en ORT evita dos pools compitiendo y despertar el núcleo Prime.
            setIntraOpNumThreads(if (useXnnpack) 1 else threads)
            setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setCPUArenaAllocator(false)
            setMemoryPatternOptimization(false)
            runCatching {
                addConfigEntry("session.intra_op.allow_spinning", "0")
                addConfigEntry("session.inter_op.allow_spinning", "0")
                addConfigEntry("session.set_denormal_as_zero", "1")
            }
            if (useXnnpack) addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
        }
        fun open(opts: OrtSession.SessionOptions): OrtSession = try {
            if (modelFile != null) env.createSession(modelFile.absolutePath, opts)
            else env.createSession(requireNotNull(modelBytes), opts)
        } finally {
            runCatching { opts.close() }
        }
        var ep = "CPU"
        var created: OrtSession? = null
        if (!xnnpackFailed) {
            created = runCatching { open(buildOpts(useXnnpack = true)) }.getOrNull()
            if (created != null) {
                ep = "XNNPACK"
            } else {
                xnnpackFailed = true
            }
        }
        session = created ?: open(buildOpts(useXnnpack = false))
        MixLog.i("rejilla IA: sesión $ep (${threads}h) lista en ${(System.nanoTime() - t0) / 1_000_000L} ms")
    }

    override fun run(spect: FloatArray): BeatLogits {
        input.clear()
        input.put(spect)
        input.flip()
        val runOpts = OrtSession.RunOptions()
        synchronized(runOptsLock) { activeRunOpts = runOpts }
        try {
            OnnxTensor.createTensor(env, input, shape).use { tensor ->
                session.run(mapOf("spect" to tensor), runOpts).use { result ->
                    return BeatLogits(read(result, "beat"), read(result, "downbeat"))
                }
            }
        } finally {
            synchronized(runOptsLock) {
                if (activeRunOpts === runOpts) activeRunOpts = null
                runCatching { runOpts.close() }
            }
        }
    }

    override fun cancelActive() {
        synchronized(runOptsLock) {
            runCatching { activeRunOpts?.setTerminate(true) }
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
        @Volatile private var xnnpackFailed = false

        fun install(cacheDir: File? = null) {
            NeuralBeats.log = { MixLog.i(it) }
            NeuralBeats.idleCloseMs = 20_000L
            NeuralBeats.factory = {
                val file = cacheDir?.let { runCatching { NeuralBeats.bundledModelFile(it) }.getOrNull() }
                if (file != null) {
                    AndroidOnnxBeatModel(modelFile = file, modelBytes = null)
                } else {
                    AndroidOnnxBeatModel(
                        modelFile = null,
                        modelBytes = requireNotNull(NeuralBeats.bundledModel()) { "falta ${NeuralBeats.MODEL_RESOURCE}" },
                    )
                }
            }
        }
    }
}
