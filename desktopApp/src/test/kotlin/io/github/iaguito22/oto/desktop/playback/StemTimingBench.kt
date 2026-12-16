package io.github.iaguito22.oto.desktop.playback

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import io.github.iaguito22.oto.dj.stems.MdxNetStemSeparator
import io.github.iaguito22.oto.dj.stems.OnnxTensorRunner
import io.github.iaguito22.oto.dj.stems.StemModelManager
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Banco de tiempos del separador de stems (opcional: `OTO_STEMS_BENCH=<carpeta del modelo>`). Separa audio sintético
 * (no hace falta audio con derechos: el coste del MDX-Net no depende del contenido) y desglosa el tiempo en ONNX y en
 * STFT/ISTFT con distintos hilos, y A y B en serie frente a en paralelo. Ejecutar solo, sin otros Gradle: mide CPU.
 * Variables: `OTO_STEMS_SECONDS` (largo de la ventana, 20 por defecto), `OTO_STEMS_THREADS` (`2,4,6,8`).
 */
class StemTimingBench {
    private class TimedRunner(modelFile: File, intra: Int) : OnnxTensorRunner {
        private val env = OrtEnvironment.getEnvironment()
        private val session: OrtSession
        private val inputName: String
        override val inputShape: LongArray
        @Volatile var runs = 0
        @Volatile var runNanos = 0L

        init {
            val opts = OrtSession.SessionOptions().apply {
                setInterOpNumThreads(1)
                setIntraOpNumThreads(intra)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            session = env.createSession(modelFile.absolutePath, opts)
            opts.close()
            val entry = session.inputInfo.entries.first()
            inputName = entry.key
            inputShape = (entry.value.info as? TensorInfo)?.shape ?: longArrayOf(1L, 4L, 3072L, 256L)
        }

        override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray {
            val t0 = System.nanoTime()
            OnnxTensor.createTensor(env, FloatBuffer.wrap(inputNchw), shape).use { tensor ->
                session.run(mapOf(inputName to tensor)).use { results ->
                    val buf = (results[0] as OnnxTensor).floatBuffer
                    val out = FloatArray(buf.remaining())
                    buf.get(out)
                    runs++
                    runNanos += System.nanoTime() - t0
                    return out
                }
            }
        }

        override fun close() {
            session.close()
        }
    }

    private fun synthetic(seconds: Double, sr: Int, seed: Int): FloatArray {
        val rnd = Random(seed)
        val frames = (seconds * sr).toInt()
        return FloatArray(frames * 2) { i ->
            val t = (i / 2).toDouble() / sr
            (0.2 * sin(2 * PI * 220.0 * t) + 0.1 * sin(2 * PI * 330.0 * t) + 0.05 * (rnd.nextDouble() - 0.5)).toFloat()
        }
    }

    @Test
    fun timing() = runBlocking {
        val dir = System.getenv("OTO_STEMS_BENCH")?.takeIf { it.isNotBlank() }
        assumeTrue(dir != null)
        val manager = StemModelManager(File(dir!!))
        assumeTrue(manager.isInstalled)
        val seconds = System.getenv("OTO_STEMS_SECONDS")?.toDoubleOrNull() ?: 20.0
        val threads = (System.getenv("OTO_STEMS_THREADS") ?: "2,4,6,8").split(',').map { it.trim().toInt() }
        val sr = 48_000
        val pcmA = synthetic(seconds, sr, 1)
        val pcmB = synthetic(seconds, sr, 2)
        println("cores=${Runtime.getRuntime().availableProcessors()} ventana=${seconds}s")
        for (intra in threads) {
            var runner: TimedRunner? = null
            val loadT0 = System.nanoTime()
            val sep = MdxNetStemSeparator(manager, { f -> TimedRunner(f, intra).also { runner = it } }, idleCloseMs = 0L)
            // Calienta (carga del modelo + primera inferencia).
            sep.separate(FloatArray(44_100 * 2 * 2), 44_100, null, 600_000L)
            val loadMs = (System.nanoTime() - loadT0) / 1_000_000
            repeat(2) { rep ->
                val r = runner!!
                r.runs = 0; r.runNanos = 0L
                val t0 = System.nanoTime()
                val res = sep.separate(pcmA, sr, null, 600_000L)
                val totalMs = (System.nanoTime() - t0) / 1_000_000
                val onnxMs = r.runNanos / 1_000_000
                println(
                    "intra=$intra rep=$rep carga+1ª=${loadMs}ms total=${totalMs}ms trozos=${r.runs} onnx=${onnxMs}ms " +
                        "(${onnxMs / r.runs.coerceAtLeast(1)} ms/trozo) resto=${totalMs - onnxMs}ms ok=${res != null}",
                )
            }
            sep.close()
        }
        // A y B: en serie con un separador o en paralelo con dos sesiones (mitad de hilos cada una).
        for (intra in threads.filter { it >= 4 }) {
            val sepS = MdxNetStemSeparator(manager, { f -> TimedRunner(f, intra) }, idleCloseMs = 0L)
            sepS.separate(FloatArray(44_100 * 2 * 2), 44_100, null, 600_000L)
            val t0 = System.nanoTime()
            sepS.separate(pcmA, sr, null, 600_000L)
            sepS.separate(pcmB, sr, null, 600_000L)
            val serialMs = (System.nanoTime() - t0) / 1_000_000
            sepS.close()
            val half = intra / 2
            val sep1 = MdxNetStemSeparator(manager, { f -> TimedRunner(f, half) }, idleCloseMs = 0L)
            val sep2 = MdxNetStemSeparator(manager, { f -> TimedRunner(f, half) }, idleCloseMs = 0L)
            sep1.separate(FloatArray(44_100 * 2 * 2), 44_100, null, 600_000L)
            sep2.separate(FloatArray(44_100 * 2 * 2), 44_100, null, 600_000L)
            val t1 = System.nanoTime()
            coroutineScope {
                val a = async { sep1.separate(pcmA, sr, null, 600_000L) }
                val b = async { sep2.separate(pcmB, sr, null, 600_000L) }
                a.await(); b.await()
            }
            val parallelMs = (System.nanoTime() - t1) / 1_000_000
            sep1.close(); sep2.close()
            println("A+B hilos=$intra: serie ${serialMs}ms, paralelo 2×$half ${parallelMs}ms")
        }
    }

    @Test
    fun providersAndResidue() = runBlocking {
        val dir = System.getenv("OTO_STEMS_BENCH")?.takeIf { it.isNotBlank() }
        assumeTrue(dir != null)
        val manager = StemModelManager(File(dir!!))
        assumeTrue(manager.isInstalled)
        val modelFile = manager.modelPathIfReady()!!
        val available = OrtEnvironment.getAvailableProviders()
        println("Available ORT providers: $available")
        val sr = 48_000
        val pcm = synthetic(6.0, sr, 7) // 2 trozos exactos a 44.1kHz (o 1 trozo si 5.5s)
        val pcm1Chunk = synthetic(5.0, sr, 9) // 1 trozo

        suspend fun runConfig(label: String, configure: (OrtSession.SessionOptions) -> Unit): Pair<Long, FloatArray>? {
            return try {
                val env = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setInterOpNumThreads(1)
                    setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    configure(this)
                }
                val tLoad = System.nanoTime()
                val session = env.createSession(modelFile.absolutePath, opts)
                opts.close()
                val loadMs = (System.nanoTime() - tLoad) / 1_000_000L
                val entry = session.inputInfo.entries.first()
                val inputName = entry.key
                val shape = (entry.value.info as? TensorInfo)?.shape ?: longArrayOf(1L, 4L, 3072L, 256L)
                var runs = 0
                var runNs = 0L
                val runner = object : OnnxTensorRunner {
                    override val inputShape = shape
                    override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray {
                        val t0 = System.nanoTime()
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(inputNchw), shape).use { tensor ->
                            session.run(mapOf(inputName to tensor)).use { res ->
                                val buf = (res[0] as OnnxTensor).floatBuffer
                                val out = FloatArray(buf.remaining())
                                buf.get(out)
                                runs++
                                runNs += System.nanoTime() - t0
                                return out
                            }
                        }
                    }
                    override fun close() { session.close() }
                }
                val sep = MdxNetStemSeparator(manager, { runner }, idleCloseMs = 0L)
                // Warmup 1 trozo
                sep.separate(pcm1Chunk, sr, null, 600_000L)
                runs = 0; runNs = 0L
                val t0 = System.nanoTime()
                val out = sep.separate(pcm, sr, null, 600_000L)!!
                val totalMs = (System.nanoTime() - t0) / 1_000_000L
                val msPerChunk = (runNs / 1_000_000L) / runs.coerceAtLeast(1)
                sep.close()
                println("CONFIG [$label]: load=${loadMs}ms total=${totalMs}ms chunks=$runs onnx=${msPerChunk} ms/trozo")
                msPerChunk to out.instrumental
            } catch (it: Throwable) {
                println("CONFIG [$label]: FAILED (${it.message?.take(160)})")
                null
            }
        }

        val ref = runConfig("CPU_4h_spin0") { o ->
            o.setIntraOpNumThreads(4)
            o.addConfigEntry("session.intra_op.allow_spinning", "0")
            o.addConfigEntry("session.inter_op.allow_spinning", "0")
            o.addConfigEntry("session.set_denormal_as_zero", "1")
        } ?: return@runBlocking

        val candidates = listOf<Pair<String, (OrtSession.SessionOptions) -> Unit>>(
            "CPU_4h_spin1" to { o ->
                o.setIntraOpNumThreads(4)
                o.addConfigEntry("session.intra_op.allow_spinning", "1")
                o.addConfigEntry("session.set_denormal_as_zero", "1")
            },
            "CPU_6h_spin0" to { o ->
                o.setIntraOpNumThreads(6)
                o.addConfigEntry("session.intra_op.allow_spinning", "0")
                o.addConfigEntry("session.inter_op.allow_spinning", "0")
                o.addConfigEntry("session.set_denormal_as_zero", "1")
            },
            "CPU_6h_spin1" to { o ->
                o.setIntraOpNumThreads(6)
                o.addConfigEntry("session.intra_op.allow_spinning", "1")
                o.addConfigEntry("session.set_denormal_as_zero", "1")
            },
            "CPU_8h_spin0" to { o ->
                o.setIntraOpNumThreads(8)
                o.addConfigEntry("session.intra_op.allow_spinning", "0")
                o.addConfigEntry("session.inter_op.allow_spinning", "0")
                o.addConfigEntry("session.set_denormal_as_zero", "1")
            },
            "CPU_8h_spin1" to { o ->
                o.setIntraOpNumThreads(8)
                o.addConfigEntry("session.intra_op.allow_spinning", "1")
                o.addConfigEntry("session.set_denormal_as_zero", "1")
            },
        )
        for ((name, cfg) in candidates) {
            val res = runConfig(name, cfg) ?: continue
            var maxDiff = 0.0
            var sumSq = 0.0
            for (i in ref.second.indices) {
                val d = kotlin.math.abs(ref.second[i] - res.second[i]).toDouble()
                if (d > maxDiff) maxDiff = d
                sumSq += d * d
            }
            val rms = kotlin.math.sqrt(sumSq / ref.second.size.coerceAtLeast(1))
            println("RESIDUE [$name vs CPU_4h_spin0]: max=%.2e rms=%.2e".format(maxDiff, rms))
        }
    }
}
