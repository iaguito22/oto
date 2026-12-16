package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.StemMixMode
import io.github.iaguito22.oto.dj.stems.MdxNetStemSeparator
import io.github.iaguito22.oto.dj.stems.OnnxTensorRunner
import io.github.iaguito22.oto.dj.stems.StemModelManager
import io.github.iaguito22.oto.dj.stems.StemModelState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class MdxNetMathTest {
    @Test
    fun mixedRadixFft6144RoundtripsExactSignal() {
        val n = 6144
        val fft = DjDsp.MixedRadixFft(n)
        val re = DoubleArray(n) { i -> 0.6 * sin(2.0 * PI * 17.0 * i / n) + 0.3 * kotlin.math.cos(2.0 * PI * 91.0 * i / n) }
        val im = DoubleArray(n) { i -> 0.2 * sin(2.0 * PI * 5.0 * i / n) }
        val origRe = re.copyOf()
        val origIm = im.copyOf()
        fft.transform(re, im, inverse = false)
        fft.transform(re, im, inverse = true)
        var maxErr = 0.0
        for (i in 0 until n) {
            maxErr = maxOf(maxErr, abs(re[i] - origRe[i]), abs(im[i] - origIm[i]))
        }
        assertTrue("MixedRadixFft(6144) error too high: $maxErr", maxErr < 1e-4)
    }

    @Test
    fun stftIstftRoundtripAndSumConservationHold() {
        val sr = 44_100
        val frames = 24_000
        val mix = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / sr
            mix[i * 2] = (0.45 * sin(2.0 * PI * 440.0 * t) + 0.25 * sin(2.0 * PI * 1100.0 * t)).toFloat()
            mix[i * 2 + 1] = (0.45 * sin(2.0 * PI * 554.37 * t) + 0.25 * sin(2.0 * PI * 880.0 * t)).toFloat()
        }
        val nFft = 6144
        val hop = 1024
        val dimF = 3072
        val dimT = 256
        val fft = DjDsp.MixedRadixFft(nFft)
        val window = MdxNetStemSeparator.hannWindow(nFft)
        val l = FloatArray(frames) { mix[it * 2] }
        val r = FloatArray(frames) { mix[it * 2 + 1] }
        val spec = MdxNetStemSeparator.stftStereoChunk(l, r, nFft, hop, dimF, dimT, fft, window)
        val (outL, outR) = MdxNetStemSeparator.istftStereoChunk(spec, dimF, dimT, nFft, hop, fft, window, frames)
        var maxErr = 0.0
        for (i in 2048 until frames - 2048) {
            maxErr = maxOf(maxErr, abs(outL[i] - l[i]).toDouble(), abs(outR[i] - r[i]).toDouble())
        }
        assertTrue("STFT/ISTFT reconstruction error $maxErr exceeds 1e-3", maxErr < 1e-3)

        val mockRunner = object : OnnxTensorRunner {
            override val inputShape: LongArray = longArrayOf(1L, 4L, 3072L, 256L)
            override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray {
                val s = 0.5f / MdxNetStemSeparator.COMPENSATE
                return FloatArray(inputNchw.size) { inputNchw[it] * s }
            }
            override fun close() = Unit
        }
        val separated = MdxNetStemSeparator.separateWithRunner(mix, sr, mockRunner)
        assertEquals(mix.size, separated.vocals.size)
        assertEquals(mix.size, separated.instrumental.size)
        for (i in 4096 until (frames - 2048) * 2) {
            val sumDiff = abs((separated.vocals[i] + separated.instrumental[i]) - mix[i])
            assertTrue("Exact sum invariant broken at $i: $sumDiff", sumDiff < 1e-5f)
            val instDiff = abs(separated.instrumental[i] - mix[i] * 0.5f)
            assertTrue("Identity scaled mock inst mismatch at $i: $instDiff", instDiff < 1e-3f)
        }
    }

    @Test
    fun stemManagerAndModesBehaveSafelyWithoutModel() {
        val dir = File("build/tmp/stem_mgr_${System.nanoTime()}")
        try {
            val mgr = StemModelManager(dir)
            assertFalse(mgr.isInstalled)
            assertTrue(mgr.state.value is StemModelState.NotInstalled)
            assertFalse(StemMixMode.Off.allows(isDj = true))
            assertTrue(StemMixMode.DjOnly.allows(isDj = true))
            assertFalse(StemMixMode.DjOnly.allows(isDj = false))
            assertTrue(StemMixMode.Always.allows(isDj = false))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun coarseToFineCorrelateShiftMsFindsExactSubMsShift() {
        val sr = DjDsp.SYNC_TAP_SAMPLE_RATE
        val len = sr * 2 // 2 s
        // Señal rica (impulsos + tonos inarmónicos) para tener pico único de autocorrelación.
        val ref = FloatArray(len) { i ->
            val t = i.toDouble() / sr
            val env = 0.5 + 0.5 * sin(2.0 * PI * 3.7 * t)
            (env * (0.4 * sin(2.0 * PI * 193.0 * t) + 0.35 * sin(2.0 * PI * 521.0 * t) + 0.25 * sin(2.0 * PI * 1117.0 * t))).toFloat()
        }
        val trueShiftSamples = 187 // ~15.583 ms
        val trueShiftMs = trueShiftSamples * 1000.0 / sr
        val live = FloatArray(len - trueShiftSamples) { i -> ref[i + trueShiftSamples] }
        val res = DjDsp.correlateShiftMs(
            liveMono12k = live,
            liveOriginMs = 0L,
            refMono12k = ref,
            refOriginMs = 0L,
            anchorMs = 500L,
            windowMs = 360L,
            maxShiftMs = 350,
        )
        assertTrue("correlateShiftMs debe devolver pico", res != null)
        assertTrue("correlación esperada > 0.98, fue ${res!!.second}", res.second > 0.98)
        assertTrue("error > 0.2 ms: esperado=$trueShiftMs, obtenido=${res.first}", abs(res.first - trueShiftMs) < 0.2)
    }

    @Test
    fun memoryTrimDuringStemSeparationDoesNotCancelTheMix() {
        val dir = File("build/tmp/stem_trim_${System.nanoTime()}").apply { mkdirs() }
        try {
            java.io.RandomAccessFile(File(dir, StemModelManager.MODEL_FILE_NAME), "rw").use {
                it.setLength(StemModelManager.MIN_VALID_BYTES)
            }
            lateinit var sep: MdxNetStemSeparator
            var cancelled = false
            var trimmed = false
            sep = MdxNetStemSeparator(StemModelManager(dir), runnerFactory = {
                object : OnnxTensorRunner {
                    override val inputShape = longArrayOf(1, 4, 64, 8)
                    override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray {
                        if (!trimmed) {
                            trimmed = true
                            sep.unload()
                        }
                        check(!cancelled)
                        return inputNchw.copyOf()
                    }
                    override fun cancelActive() { cancelled = true }
                    override fun close() = Unit
                }
            })
            try {
                val stems = kotlinx.coroutines.runBlocking {
                    sep.separate(FloatArray(4096) { 0.1f }, 44_100, timeoutMs = 5_000)
                }
                assertTrue(trimmed)
                assertTrue("La limpieza de memoria interrumpió la separación en curso", !cancelled && stems != null)
            } finally {
                sep.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun stemSeparatorUnloadKeepsSeparatorReusableAndCancelsOnTimeout() {
        val dir = File("build/tmp/stem_sep_lifecycle_${System.nanoTime()}").apply { mkdirs() }
        val fakeModel = File(dir, StemModelManager.MODEL_FILE_NAME)
        try {
            // Archivo mínimo con longitud válida para simular modelo instalado.
            java.io.RandomAccessFile(fakeModel, "rw").use { it.setLength(StemModelManager.MIN_VALID_BYTES) }
            val mgr = StemModelManager(dir)
            assertTrue(mgr.isInstalled)
            var createdCount = 0
            var closedCount = 0
            var cancelSignalled = false
            val sep = MdxNetStemSeparator(
                modelManager = mgr,
                runnerFactory = {
                    createdCount++
                    object : OnnxTensorRunner {
                        override val inputShape: LongArray = longArrayOf(1L, 4L, 64L, 8L)
                        override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray {
                            Thread.sleep(50)
                            return FloatArray(inputNchw.size) { inputNchw[it] * 0.5f }
                        }
                        override fun cancelActive() { cancelSignalled = true }
                        override fun close() { closedCount++ }
                    }
                },
                idleCloseMs = 60_000L,
            )
            try {
                val pcm = FloatArray(2048 * 2) { 0.1f }
                val r1 = kotlinx.coroutines.runBlocking { sep.separate(pcm, 44_100, cacheKey = "k1", timeoutMs = 5_000L) }
                assertTrue(r1 != null)
                assertEquals(1, createdCount)
                // unload() cierra el runner pero mantiene el separador reutilizable.
                sep.unload()
                Thread.sleep(150)
                assertTrue("unload debe cerrar el runner activo", closedCount >= 1)
                val r2 = kotlinx.coroutines.runBlocking { sep.separate(pcm, 44_100, cacheKey = "k1", timeoutMs = 5_000L) }
                assertTrue("tras unload debe poder volver a crear runner", r2 != null)
                assertEquals(2, createdCount)
            } finally {
                sep.close()
            }
            assertTrue("close debe cerrar el segundo runner", closedCount >= 2)
            assertTrue("close debe señalizar cancelActive antes de cerrar", cancelSignalled)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun stemSeparationAt48kHzDoesNotLeakHighFrequenciesDueToResamplerPhaseShift() {
        val sr = 48_000
        val frames = 24_000
        val mix = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / sr
            val l = (0.25 * sin(2.0 * PI * 440.0 * t) +
                0.25 * sin(2.0 * PI * 8_000.0 * t) +
                0.25 * sin(2.0 * PI * 12_000.0 * t)).toFloat()
            val r = (0.25 * sin(2.0 * PI * 554.0 * t) +
                0.25 * sin(2.0 * PI * 8_000.0 * t + 0.3) +
                0.25 * sin(2.0 * PI * 12_000.0 * t + 0.7)).toFloat()
            mix[i * 2] = l
            mix[i * 2 + 1] = r
        }
        val mockRunner = object : OnnxTensorRunner {
            override val inputShape: LongArray = longArrayOf(1L, 4L, 3072L, 256L)
            override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray =
                FloatArray(inputNchw.size) { inputNchw[it] / MdxNetStemSeparator.COMPENSATE }
            override fun close() = Unit
        }
        val sep = MdxNetStemSeparator.separateWithRunner(mix, sr, mockRunner)
        var mixSq = 0.0
        var vocSq = 0.0
        val from = 4096
        val to = frames - 4096
        for (i in from until to) {
            val ml = mix[i * 2].toDouble()
            val mr = mix[i * 2 + 1].toDouble()
            val vl = sep.vocals[i * 2].toDouble()
            val vr = sep.vocals[i * 2 + 1].toDouble()
            mixSq += ml * ml + mr * mr
            vocSq += vl * vl + vr * vr
        }
        val residualDb = 10.0 * log10((vocSq / mixSq).coerceAtLeast(1e-15))
        assertTrue("Vocal leakage in identity stems should be < -40 dB (was $residualDb dB)", residualDb < -40.0)
    }
}
