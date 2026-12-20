package io.github.iaguito22.oto.dj.stems

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Verifica que la separación multi-trozo con pipeline solapado STFT/ISTFT:
 * - conserva estrictamente `vocals + instrumental == mix`,
 * - produce el mismo resultado que un ejecutor secuencial determinista,
 * - emite progreso monotónico `0..total` por cada trozo ONNX.
 */
class MdxNetStemPipelineTest {

    private fun syntheticStereo(seconds: Double, sr: Int): FloatArray {
        val frames = (seconds * sr).toInt()
        return FloatArray(frames * 2) { i ->
            val t = (i / 2).toDouble() / sr
            val l = 0.25 * sin(2.0 * PI * 220.0 * t) + 0.15 * sin(2.0 * PI * 440.0 * t)
            val r = 0.22 * sin(2.0 * PI * 330.0 * t) + 0.12 * sin(2.0 * PI * 550.0 * t)
            (if (i % 2 == 0) l else r).toFloat()
        }
    }

    @Test
    fun multiChunkPipelinedSeparationConservesMixAndReportsProgress() {
        // Modelo compacto (dimF=64, dimT=32 -> chunkFrames = 31*1024 = 31744 -> 0,72 s a 44.1 kHz)
        // para ejercitar 4 trozos reales en pocos milisegundos.
        val dimF = 64
        val dimT = 32
        val scaleRunner = object : OnnxTensorRunner {
            override val inputShape = longArrayOf(1L, 4L, dimF.toLong(), dimT.toLong())
            override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray =
                FloatArray(inputNchw.size) { inputNchw[it] * 0.65f }
            override fun runInto(
                inputNchw: FloatArray,
                shape: LongArray,
                outputNchw: FloatArray,
                shrinkArena: Boolean,
            ): FloatArray {
                for (i in inputNchw.indices) outputNchw[i] = inputNchw[i] * 0.65f
                return outputNchw
            }
            override fun close() {}
        }

        val sr = 44_100
        val pcm = syntheticStereo(2.6, sr) // > 3 trozos en el modelo compacto
        val reported = ArrayList<Pair<Int, Int>>()

        val res = MdxNetStemSeparator.separateWithRunner(
            stereoPcm = pcm,
            sampleRate = sr,
            runner = scaleRunner,
            compensate = 1.0f,
            isCancelled = { false },
            onChunkProgress = { done, total -> reported += done to total },
            pipelineStft = true,
        )

        assertNotNull("Debe devolver stems separados", res)
        res!!
        assertEquals(pcm.size, res.instrumental.size)
        assertEquals(pcm.size, res.vocals.size)

        // Conservación exacta vocals + instrumental == mix en cada muestra.
        var maxConservationErr = 0f
        for (i in pcm.indices) {
            val err = abs((res.vocals[i] + res.instrumental[i]) - pcm[i])
            if (err > maxConservationErr) maxConservationErr = err
        }
        assertTrue("vocals + instrumental debe conservar mix (err=$maxConservationErr)", maxConservationErr < 1e-5f)

        // Progreso monotónico 0..total con al menos 3 trozos.
        assertTrue("Debe haber varios trozos para ejercitar el pipeline (reported=$reported)", reported.size >= 4)
        val total = reported.first().second
        assertTrue("total debe ser >= 3 (fue $total)", total >= 3)
        assertEquals(0 to total, reported.first())
        assertEquals(total to total, reported.last())
        for (i in 1 until reported.size) {
            assertTrue("Progreso debe ser monotónico: ${reported[i - 1]} -> ${reported[i]}", reported[i].first >= reported[i - 1].first)
            assertEquals(total, reported[i].second)
        }
    }

    @Test
    fun pipelinedSeparationMatchesCompactSequentialBitForBit() {
        val dimF = 64
        val dimT = 32
        val runner = object : OnnxTensorRunner {
            override val inputShape = longArrayOf(1L, 4L, dimF.toLong(), dimT.toLong())
            override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray =
                FloatArray(inputNchw.size) { inputNchw[it] * 0.5f }
            override fun close() {}
        }
        val pcm = syntheticStereo(2.5, 48_000)
        val compact = MdxNetStemSeparator.separateWithRunner(
            pcm, 48_000, runner, compensate = 1.0f, isCancelled = { false }, pipelineStft = false,
        )!!
        val pipelined = MdxNetStemSeparator.separateWithRunner(
            pcm, 48_000, runner, compensate = 1.0f, isCancelled = { false }, pipelineStft = true,
        )!!
        for (i in compact.instrumental.indices) {
            assertEquals("Diferencia en muestra $i", compact.instrumental[i], pipelined.instrumental[i], 0f)
            assertEquals("Diferencia vocal en muestra $i", compact.vocals[i], pipelined.vocals[i], 0f)
        }
    }
}
