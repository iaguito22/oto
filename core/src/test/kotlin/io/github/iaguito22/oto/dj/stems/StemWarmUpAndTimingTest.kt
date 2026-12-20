package io.github.iaguito22.oto.dj.stems

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class StemWarmUpAndTimingTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun warmUpCreatesRunnerOnceAndPersistsMsPerChunkAcrossInstances() = runBlocking {
        val dir = temp.newFolder("stems-test")
        val modelFile = File(dir, StemModelManager.MODEL_FILE_NAME)
        java.io.RandomAccessFile(modelFile, "rw").use { it.setLength(StemModelManager.MIN_VALID_BYTES) }

        val mgr = StemModelManager(dir)
        assertTrue("El modelo debe reconocerse como instalado", mgr.isInstalled)
        val timingFile = File(dir, "timing.txt")
        val created = AtomicInteger(0)

        fun makeRunner(): OnnxTensorRunner = object : OnnxTensorRunner {
            override val inputShape = longArrayOf(1L, 4L, 64L, 32L)
            override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray {
                Thread.sleep(15)
                return FloatArray(inputNchw.size) { inputNchw[it] * 0.5f }
            }
            override fun close() {}
        }

        val sep1 = MdxNetStemSeparator(
            modelManager = mgr,
            runnerFactory = { created.incrementAndGet(); makeRunner() },
            timingFile = timingFile,
            timingTag = { "fp-v1" },
        )
        try {
            assertNull(sep1.msPerChunk)
            sep1.warmUp()
            sep1.warmUp()
            assertEquals("warmUp repetido no debe recrear el runner", 1, created.get())

            // 5 s de audio estéreo a 44.1 kHz (supera los 4 s mínimos de recordTiming).
            val pcm = FloatArray(44_100 * 5 * 2) { 0.1f }
            val out = sep1.separate(pcm, 44_100, cacheKey = null, timeoutMs = 10_000L)
            assertNotNull(out)
            val measured = sep1.msPerChunk
            assertNotNull("Debe medir msPerChunk", measured)
            // Esperar escritura asíncrona del timingFile.
            var waited = 0
            while (!timingFile.isFile && waited < 100) {
                delay(20)
                waited++
            }
            assertTrue("Debe persistir timingFile", timingFile.isFile)

            val sep2 = MdxNetStemSeparator(
                modelManager = mgr,
                runnerFactory = { makeRunner() },
                timingFile = timingFile,
                timingTag = { "fp-v1" },
            )
            try {
                var loadWait = 0
                while (sep2.msPerChunk == null && loadWait < 100) {
                    delay(10)
                    loadWait++
                }
                assertEquals("Una nueva instancia con el mismo tag debe recuperar msPerChunk", measured, sep2.msPerChunk)
                sep2.resetMeasuredTiming()
                assertNull("resetMeasuredTiming debe descartar la velocidad en memoria", sep2.msPerChunk)
            } finally {
                sep2.close()
            }

            val sepOtherTag = MdxNetStemSeparator(
                modelManager = mgr,
                runnerFactory = { makeRunner() },
                timingFile = timingFile,
                timingTag = { "fp-v2" },
            )
            try {
                delay(50)
                assertNull("Con otro tag/hardware no debe reutilizar el timing guardado", sepOtherTag.msPerChunk)
            } finally {
                sepOtherTag.close()
            }
        } finally {
            sep1.close()
        }
    }
}
