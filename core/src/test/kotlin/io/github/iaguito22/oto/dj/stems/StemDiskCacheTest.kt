package io.github.iaguito22.oto.dj.stems

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.sin

class StemDiskCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test fun changingToMeteredNetworkStopsTheModelAndRemovesPartialBytes() = runBlocking {
        val dir = tmp.newFolder()
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/model") { exchange ->
            exchange.sendResponseHeaders(200, 4096L)
            exchange.responseBody.use { it.write(ByteArray(4096)) }
        }
        server.start()
        try {
            var checks = 0
            val manager = StemModelManager(dir, "http://127.0.0.1:${server.address.port}/model", allowDownload = { ++checks == 1 })
            assertFalse(manager.downloadBlocking())
            assertEquals(2, checks)
            assertTrue(manager.state.value is StemModelState.Error)
            assertTrue(dir.listFiles().orEmpty().isEmpty())
        } finally {
            server.stop(0)
        }
    }

    private fun synthPcm(frames: Int, freq: Double = 220.0): FloatArray =
        FloatArray(frames * 2) { i ->
            val t = (i / 2).toDouble() / 48_000.0
            (0.4 * sin(2.0 * PI * freq * t)).toFloat()
        }

    @Test
    fun hitMissAndExactConservation() {
        val dir = tmp.newFolder("stems-cache")
        val cache = StemDiskCache(dir, maxBytes = 1024L * 1024L)
        val mix = synthPcm(2_048)
        val inst = FloatArray(mix.size) { i -> mix[i] * 0.65f }
        val voc = FloatArray(mix.size) { i -> mix[i] - inst[i] }
        val key = StemDiskCache.windowKey("track-A", 12_000L, 28_000L)

        assertNull(cache.get(key, "model:1", mix, 48_000))
        assertFalse(cache.contains(key, "model:1", 48_000))

        assertTrue(cache.put(key, "model:1", SeparatedStems(voc, inst, 48_000)))
        assertTrue(cache.contains(key, "model:1", 48_000))

        val hit = cache.get(key, "model:1", mix, 48_000)
        assertNotNull(hit)
        assertEquals(48_000, hit!!.sampleRate)
        assertArrayEquals(inst, hit.instrumental, 0f)
        assertArrayEquals(voc, hit.vocals, 0f)
        // Conservación exacta vocals + instrumental == mix.
        for (i in mix.indices) {
            assertEquals(mix[i], hit.vocals[i] + hit.instrumental[i], 1e-6f)
        }

        // Versión de modelo o sampleRate distintos son miss.
        assertNull(cache.get(key, "model:2", mix, 48_000))
        assertNull(cache.get(key, "model:1", mix, 44_100))
    }

    @Test
    fun lruEvictsLeastRecentlyUsedAndRespectsMaxBytes() {
        val dir = tmp.newFolder("stems-lru")
        val now = AtomicLong(1_000L)
        val mix = synthPcm(1_000) // 2000 floats = 8000 B + 24 B header = 8024 B por entrada
        val entryBytes = 24L + mix.size * 4L
        // Caben exactamente 2 entradas, no 3.
        val cache = StemDiskCache(dir, maxBytes = entryBytes * 2 + 100L, clockMs = { now.addAndGet(1_000L) })

        val k1 = StemDiskCache.windowKey("t1", 0L, 10_000L)
        val k2 = StemDiskCache.windowKey("t2", 0L, 10_000L)
        val k3 = StemDiskCache.windowKey("t3", 0L, 10_000L)
        val stems = SeparatedStems(FloatArray(mix.size), mix.copyOf(), 48_000)

        assertTrue(cache.put(k1, "m1", stems))
        assertTrue(cache.put(k2, "m1", stems))
        assertEquals(2, cache.entryCount())

        // Tocamos k1 para que pase a ser la más reciente; k2 pasa a ser la LRU.
        assertNotNull(cache.get(k1, "m1", mix, 48_000))

        // Al insertar k3, debe expulsarse k2 y mantenerse k1 y k3.
        assertTrue(cache.put(k3, "m1", stems))
        assertEquals(2, cache.entryCount())
        assertTrue(cache.totalSizeBytes() <= cache.maxBytes)
        assertTrue(cache.contains(k1, "m1", 48_000))
        assertFalse(cache.contains(k2, "m1", 48_000))
        assertTrue(cache.contains(k3, "m1", 48_000))
    }

    @Test
    fun corruptedOrTruncatedFilesAreDeletedSafely() {
        val dir = tmp.newFolder("stems-corrupt")
        val cache = StemDiskCache(dir, maxBytes = 1024L * 1024L)
        val mix = synthPcm(512)
        val key = StemDiskCache.windowKey("corrupt-track", 5_000L, 15_000L)
        val stems = SeparatedStems(FloatArray(mix.size), mix.copyOf(), 48_000)

        assertTrue(cache.put(key, "m1", stems))
        val file = cache.entryFile(key, "m1", 48_000)
        assertTrue(file.isFile)

        // 1. Corrupción de 1 bit en el payload (CRC32 falla).
        val bytes = file.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0xFF).toByte()
        file.writeBytes(bytes)
        assertNull(cache.get(key, "m1", mix, 48_000))
        assertFalse("El archivo corrupto debe borrarse", file.exists())

        // 2. Archivo truncado.
        assertTrue(cache.put(key, "m1", stems))
        file.writeBytes(byteArrayOf(1, 2, 3, 4))
        assertNull(cache.get(key, "m1", mix, 48_000))
        assertFalse("El archivo truncado debe borrarse", file.exists())

        // 3. Entrada más grande que maxBytes no se escribe.
        val tinyCache = StemDiskCache(tmp.newFolder("stems-tiny"), maxBytes = 64L)
        assertFalse(tinyCache.put(key, "m1", stems))
        assertEquals(0, tinyCache.entryCount())
    }

    @Test
    fun mdxNetSeparatorHitsDiskCacheAcrossInstancesWithoutRunningOnnx() = runBlocking {
        val modelsDir = tmp.newFolder("models")
        val modelFile = File(modelsDir, StemModelManager.MODEL_FILE_NAME)
        java.io.RandomAccessFile(modelFile, "rw").use { it.setLength(StemModelManager.MIN_VALID_BYTES + 1024L) }

        val manager = StemModelManager(modelsDir)
        assertTrue(manager.isInstalled)
        val diskCache = StemDiskCache(tmp.newFolder("disk-cache"), maxBytes = 64L * 1024L * 1024L)
        val runs = AtomicInteger(0)

        val fakeRunnerFactory: (File) -> OnnxTensorRunner = {
            object : OnnxTensorRunner {
                override val inputShape = longArrayOf(1L, 4L, 64L, 16L)
                override fun run(inputNchw: FloatArray, shape: LongArray): FloatArray {
                    runs.incrementAndGet()
                    return FloatArray(inputNchw.size) { i -> inputNchw[i] * 0.5f }
                }
                override fun close() {}
            }
        }

        val mix = synthPcm(4_096)
        val key = StemDiskCache.windowKey("song-repeat", 10_000L, 10_085L)

        // Primera instancia: separa y guarda en disco.
        val sep1 = MdxNetStemSeparator(manager, fakeRunnerFactory, idleCloseMs = 0L, diskCache = diskCache)
        val first = sep1.separate(mix, 48_000, cacheKey = key, timeoutMs = 15_000L)
        sep1.close()
        assertNotNull(first)
        assertTrue(runs.get() > 0)
        val runsAfterFirst = runs.get()

        // Segunda instancia (sin caché en RAM): debe devolver desde disco con 0 inferencias ONNX.
        val sep2 = MdxNetStemSeparator(manager, fakeRunnerFactory, idleCloseMs = 0L, diskCache = diskCache)
        assertTrue(sep2.hasCached(key, 48_000))
        val t0 = System.nanoTime()
        val second = sep2.separate(mix, 48_000, cacheKey = key, timeoutMs = 15_000L)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        sep2.close()

        assertNotNull(second)
        assertEquals("No debe ejecutar ONNX en un hit de disco", runsAfterFirst, runs.get())
        assertArrayEquals(first!!.instrumental, second!!.instrumental, 0f)
        assertArrayEquals(first.vocals, second.vocals, 0f)
        assertTrue("El hit de disco debe ser casi instantáneo (fue ${elapsedMs} ms)", elapsedMs < 500L)
    }
}
