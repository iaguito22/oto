package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.DjAlign
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.iaguito22.oto.dj.AudioAnalyzer
import io.github.iaguito22.oto.dj.DjBridgeRenderer
import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.StemTransitionRole
import io.github.iaguito22.oto.dj.beat.BeatLogits
import io.github.iaguito22.oto.dj.beat.NeuralBeatTracker
import io.github.iaguito22.oto.dj.beat.NeuralBeats
import io.github.iaguito22.oto.dj.stems.MdxNetStemSeparator
import io.github.iaguito22.oto.dj.stems.OnnxTensorRunner
import io.github.iaguito22.oto.dj.stems.StemModelManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.random.Random

/**
 * Benchmark repetible Antes vs Después (sin audio con derechos) de la tubería real de preparación de mezclas:
 * - Beat This! (línea base `1w×1t` vs `DesktopOnnxBeatModel` paralelo en producción),
 * - Stems MDX-Net (línea base CPU `1w×8t` secuencial vs `DesktopOnnxStemSeparator` con pipeline STFT/ISTFT + WebGPU EP),
 * - Render DSP (`DjBridgeRenderer.renderSliceBridge` + `stereoToMono12k`).
 *
 * Solo corre cuando `OTO_MIX_BENCH=1` (opcional `OTO_STEMS_BENCH`, `OTO_WEBGPU_EP_DLL`).
 */
class MixPrepSpeedBench {

    private fun syntheticStereo(seconds: Double, sr: Int, seed: Int): FloatArray {
        val rnd = Random(seed)
        val frames = (seconds * sr).toInt()
        return FloatArray(frames * 2) { i ->
            val f = i / 2
            val t = f.toDouble() / sr
            val beatEnv = if ((t * 2.0) % 1.0 < 0.08) 0.45 else 0.08
            val kick = beatEnv * sin(2.0 * PI * 60.0 * t)
            val melody = 0.16 * sin(2.0 * PI * (if (i % 2 == 0) 220.0 else 330.0) * t)
            val vocal = 0.12 * sin(2.0 * PI * 520.0 * t)
            val noise = 0.03 * (rnd.nextDouble() - 0.5)
            (kick + melody + vocal + noise).toFloat().coerceIn(-0.95f, 0.95f)
        }
    }

    private fun analyzeSyntheticSong(trackId: String, seconds: Double, seed: Int): Pair<Long, Int> {
        val sr = 48_000
        val pcm = syntheticStereo(seconds, sr, seed)
        val t0 = System.nanoTime()
        val session = AudioAnalyzer.Session(trackId, sr, 2)
        val chunkSamples = 4096 * 2
        var offset = 0
        while (offset < pcm.size) {
            val n = minOf(chunkSamples, pcm.size - offset)
            val slice = if (offset == 0 && n == pcm.size) pcm else pcm.copyOfRange(offset, offset + n)
            session.feedSamples(slice, n)
            offset += n
        }
        val metrics = session.finish()
        val ms = (System.nanoTime() - t0) / 1_000_000L
        return ms to metrics.beatGrid.size
    }

    @Test
    fun verifyEndToEndBeforeVsAfter() = runBlocking {
        assumeTrue(System.getenv("OTO_MIX_BENCH") == "1")
        val modelDir = System.getenv("OTO_STEMS_BENCH")?.takeIf { it.isNotBlank() }?.let(::File)
            ?: File("scratchpad/lab-ritmo/escucha/modelos").takeIf { it.isDirectory }
            ?: File(System.getenv("APPDATA"), "oto/stems")
        val manager = StemModelManager(modelDir)
        assumeTrue("Falta modelo MDX-Net en ${modelDir.absolutePath}", manager.isInstalled)
        val modelFile = manager.modelPathIfReady()!!

        val tmpDir = File(System.getProperty("java.io.tmpdir"), "oto-mix-bench-e2e").apply { mkdirs() }
        val beatModelFile = requireNotNull(NeuralBeats.bundledModelFile(tmpDir)) { "Falta Beat This!" }

        // --- 1) BEAT THIS! ANTES (1w x 1t noArena) vs DESPUÉS (DesktopOnnxBeatModel paralelo) ---
        val env = OrtEnvironment.getEnvironment()
        val beatShape = longArrayOf(1L, NeuralBeatTracker.CHUNK.toLong(), NeuralBeatTracker.BANDS.toLong())
        val baseBeatFactory = {
            object : io.github.iaguito22.oto.dj.beat.ClosableBeatModel {
                val opts = OrtSession.SessionOptions().apply {
                    setInterOpNumThreads(1)
                    setIntraOpNumThreads(1)
                    setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    setCPUArenaAllocator(false)
                    setMemoryPatternOptimization(false)
                    runCatching {
                        addConfigEntry("session.intra_op.allow_spinning", "0")
                        addConfigEntry("session.inter_op.allow_spinning", "0")
                        addConfigEntry("session.set_denormal_as_zero", "1")
                    }
                }
                val session = env.createSession(beatModelFile.absolutePath, opts).also { opts.close() }
                val input = ByteBuffer.allocateDirect(NeuralBeatTracker.CHUNK * NeuralBeatTracker.BANDS * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer()
                override fun run(spect: FloatArray): BeatLogits {
                    input.clear(); input.put(spect); input.flip()
                    OnnxTensor.createTensor(env, input, beatShape).use { t ->
                        session.run(mapOf("spect" to t)).use { res ->
                            val b = (res.get("beat").get() as OnnxTensor).floatBuffer
                            val d = (res.get("downbeat").get() as OnnxTensor).floatBuffer
                            return BeatLogits(FloatArray(b.remaining()).also { b.get(it) }, FloatArray(d.remaining()).also { d.get(it) })
                        }
                    }
                }
                override fun close() { session.close() }
            }
        }

        NeuralBeats.factory = baseBeatFactory
        val (beatBeforeMs, beatsBefore) = analyzeSyntheticSong("bench-before", 180.0, seed = 1)
        NeuralBeats.unloadNow()

        DesktopOnnxBeatModel.install { }
        val (beatAfterMs, beatsAfter) = analyzeSyntheticSong("bench-after", 180.0, seed = 1)
        NeuralBeats.unloadNow()
        val beatSpeedup = beatBeforeMs.toDouble() / beatAfterMs.coerceAtLeast(1L)
        println(
            "E2E BEAT (180s): ANTES=${beatBeforeMs}ms ($beatsBefore pulsos) -> DESPUÉS=${beatAfterMs}ms ($beatsAfter pulsos) | speedup=%.2fx"
                .format(beatSpeedup),
        )

        // --- 2) STEMS MDX-NET: ANTES (CPU 8t) vs DESPUÉS (DesktopOnnxStemSeparator con pipeline + WebGPU EP) ---
        val sr = 48_000
        val pcmA = syntheticStereo(16.0, sr, seed = 11) // 3 trozos
        val pcmB = syntheticStereo(16.0, sr, seed = 22) // 3 trozos (total 6 trozos = mezcla típica)

        // Línea base CPU pura (8t spin0)
        val cpuBaseSep = MdxNetStemSeparator(
            modelManager = manager,
            runnerFactory = { f ->
                object : OnnxTensorRunner {
                    val opts = OrtSession.SessionOptions().apply {
                        setInterOpNumThreads(1)
                        setIntraOpNumThreads((Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 8))
                        setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                        runCatching {
                            addConfigEntry("session.intra_op.allow_spinning", "0")
                            addConfigEntry("session.inter_op.allow_spinning", "0")
                            addConfigEntry("session.set_denormal_as_zero", "1")
                        }
                    }
                    val sess = env.createSession(f.absolutePath, opts).also { opts.close() }
                    val inName = sess.inputInfo.entries.first().key
                    override val inputShape = longArrayOf(1L, 4L, 3072L, 256L)
                    val buf = ByteBuffer.allocateDirect(4 * 3072 * 256 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                    override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray = runInto(inputNchw, shape, FloatArray(inputNchw.size), false)
                    override fun runInto(inputNchw: FloatArray, shape: LongArray, outputNchw: FloatArray, shrinkArena: Boolean): FloatArray {
                        buf.clear(); buf.put(inputNchw); buf.flip()
                        OnnxTensor.createTensor(env, buf, shape).use { t ->
                            sess.run(mapOf(inName to t)).use { res ->
                                (res[0] as OnnxTensor).floatBuffer.get(outputNchw)
                                return outputNchw
                            }
                        }
                    }
                    override fun close() { sess.close() }
                }
            },
            idleCloseMs = 0L,
        )
        // Warmup 1 trozo corto
        cpuBaseSep.separate(syntheticStereo(2.0, sr, seed = 3), sr, null, 120_000L)
        val tBaseStems = System.nanoTime()
        val baseA = cpuBaseSep.separate(pcmA, sr, null, 120_000L)!!
        val baseB = cpuBaseSep.separate(pcmB, sr, null, 120_000L)!!
        val stemsBeforeMs = (System.nanoTime() - tBaseStems) / 1_000_000L
        cpuBaseSep.close()

        // Producción actual (`DesktopOnnxStemSeparator`, con WebGPU si OTO_WEBGPU_EP_DLL o caché instalada)
        val prodSep = DesktopOnnxStemSeparator(manager, diskCache = null)
        // Warmup 1 trozo corto (compila shaders GPU una vez)
        prodSep.separate(syntheticStereo(2.0, sr, seed = 3), sr, null, 120_000L)
        val tProdStems = System.nanoTime()
        val prodA = prodSep.separate(pcmA, sr, null, 120_000L)
        val prodB = prodSep.separate(pcmB, sr, null, 120_000L)
        val stemsAfterMs = (System.nanoTime() - tProdStems) / 1_000_000L
        val provider = prodSep.activeProvider
        val afterPerChunk = prodSep.msPerChunk
        prodSep.close()

        assertNotNull(prodA)
        assertNotNull(prodB)
        var maxDiff = 0.0
        var sumSq = 0.0
        var refSq = 0.0
        for (i in baseA.instrumental.indices) {
            val d = abs(prodA!!.instrumental[i] - baseA.instrumental[i]).toDouble()
            if (d > maxDiff) maxDiff = d
            sumSq += d * d
            val rv = baseA.instrumental[i].toDouble()
            refSq += rv * rv
        }
        val resDb = 10.0 * log10((sumSq + 1e-24) / (refSq + 1e-24))
        val stemsSpeedup = stemsBeforeMs.toDouble() / stemsAfterMs.coerceAtLeast(1L)
        println(
            "E2E STEMS (A 16s + B 16s = 6 trozos, provider=%s): ANTES=%dms -> DESPUÉS=%dms (%s ms/trozo) | speedup=%.2fx | maxDiff=%.2e res=%.1fdB"
                .format(provider, stemsBeforeMs, stemsAfterMs, afterPerChunk?.toString() ?: "?", stemsSpeedup, maxDiff, resDb),
        )

        // --- 3) RENDER DSP ---
        val spec = DjBridgeSpec(
            style = DjBridgeStyle.ClubMashup,
            preRollStartMs = 1_000L,
            cueOutStartMs = 3_000L,
            cueOutEndMs = 13_000L,
            entryInMs = 2_000L,
            transitionDurationMs = 10_000L,
            dryBResumeMs = 13_000L,
            preRollMs = 2_000L,
            postRollMs = 2_000L,
            tempoMatchRatio = 1.03,
            outgoingTempoRatio = 0.98,
            bpmA = 124.0,
            bpmB = 120.0,
            beatAligned = true,
            bassSwapFrac = 0.25f,
            useStems = true,
            stemRole = StemTransitionRole.MashupVocalsAOnB,
            reason = "bench",
        )
        val tDsp = System.nanoTime()
        val rendered = DjBridgeRenderer.renderSliceBridge(
            spec = spec,
            sliceA = pcmA,
            sliceAOriginMs = 0L,
            sliceB = pcmB,
            sliceBOriginMs = 0L,
            gainA = 0.9f,
            gainB = 0.9f,
            stemsA = prodA,
            stemsB = prodB,
        )
        DjAlign.stereoToMono12k(rendered.stereoPcm, 0, rendered.preRollFrames, rendered.sampleRate)
        val dspMs = (System.nanoTime() - tDsp) / 1_000_000L

        val totalBefore = beatBeforeMs + stemsBeforeMs + dspMs
        val totalAfter = beatAfterMs + stemsAfterMs + dspMs
        val totalSpeedup = totalBefore.toDouble() / totalAfter.coerceAtLeast(1L)
        println(
            "E2E TOTAL (1 BeatThis + 6 trozos Stems + Render DSP ${dspMs}ms): ANTES=${totalBefore}ms -> DESPUÉS=${totalAfter}ms | speedup=%.2fx"
                .format(totalSpeedup),
        )
        assertTrue("Residuo de audio debe permanecer < -85 dB (fue $resDb dB)", resDb < -85.0)
        if (provider != "CPU") {
            assertTrue("La preparación total debe ser >= 2.0x más rápida cuando hay aceleración GPU ($provider, fue %.2fx)".format(totalSpeedup), totalSpeedup >= 2.0)
        }
    }
}
