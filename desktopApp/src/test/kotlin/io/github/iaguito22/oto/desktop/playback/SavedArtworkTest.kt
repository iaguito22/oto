package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.desktop.ui.ArtworkLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

class SavedArtworkTest {
    private val dir = File(Files.createTempDirectory("oto-art").toFile(), "art")
    @After fun clean() { ArtworkLoader.saved = { null }; dir.parentFile.deleteRecursively() }

    @Test fun savesOnceForEverySizeAndShrinksTheBigOnes() = runBlocking {
        val asked = mutableListOf<String>()
        val art = SavedArtwork(dir) { asked += it; png(1280, 720) }
        val video = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"
        val cover = "https://lh3.googleusercontent.com/abc=w120-h120-l90-rj"
        assertTrue(art.keep(listOf(video, video, cover, cover.replace("w120-h120", "w544-h544"))))
        assertEquals("una por carátula, no por tamaño", 2, asked.size)
        val file = art.file("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg")!!
        Image.makeFromEncoded(file.readBytes()).use { assertEquals(SavedArtwork.SIDE, it.height) }
        assertTrue(art.keep(listOf(video, cover)))
        assertEquals("ya estaban", 2, asked.size)
        assertTrue(art.keep(listOf(cover)))
        assertNull("se borra con su descarga", art.file(video))
        assertNotNull(art.file(cover))
    }

    @Test fun offlineIsRetriedAndAMissingCoverIsNot() = runBlocking {
        var online = false
        var asked = 0
        val art = SavedArtwork(dir) { asked++; if (!online) throw IOException() else if ("nada" in it) null else png(544, 544) }
        assertFalse("sin red queda pendiente", art.keep(listOf("https://x/nada", "https://x/si")))
        assertEquals("sin red no se insiste con las demás", 1, asked)
        online = true
        assertTrue(art.keep(listOf("https://x/nada", "https://x/si")))
        assertNotNull(art.file("https://x/si"))
        assertTrue(art.keep(listOf("https://x/nada", "https://x/si")))
        assertEquals("la que no existe no se pide otra vez", 3, asked)
    }

    /** Lo que se veía: una canción descargada sonando sin su carátula. */
    @Test fun aSavedCoverIsShownOfflineAtTheSizeAsked() = runBlocking {
        val url = "http://127.0.0.1:1/cover=w544-h544"
        val art = SavedArtwork(dir) { png(544, 544) }
        art.keep(listOf(url))
        assertNull(ArtworkLoader.load(url, 64).first)
        ArtworkLoader.saved = art::file
        val small = ArtworkLoader.load(url.replace("544", "120"), 64).first!!
        assertEquals("en memoria ocupa lo mismo que la de internet", 64, small.width)
        assertEquals(544, ArtworkLoader.load(url).first!!.width)
        ArtworkLoader.clear()
    }

    @Test fun concurrentKeepCallsRemainConsistentAndLeaveNoPartFiles() = runBlocking {
        val counts = ConcurrentHashMap<String, AtomicInteger>()
        val art = SavedArtwork(dir) { url ->
            counts.computeIfAbsent(url) { AtomicInteger() }.incrementAndGet()
            delay(10)
            if ("nada" in url) null else png(544, 544)
        }
        val urls = listOf("https://x/uno", "https://x/dos", "https://x/nada")
        val results = (1..6).map { async(Dispatchers.IO) { art.keep(urls) } }.awaitAll()
        assertTrue(results.all { it })
        assertNotNull(art.file("https://x/uno"))
        assertNotNull(art.file("https://x/dos"))
        assertNull(art.file("https://x/nada"))
        assertEquals(1, counts["https://x/uno"]?.get())
        assertEquals(1, counts["https://x/dos"]?.get())
        assertEquals(1, counts["https://x/nada"]?.get())
        assertTrue(dir.list().orEmpty().none { it.endsWith(".part") })
    }

    companion object {
        fun png(w: Int, h: Int): ByteArray = ByteArrayOutputStream().also { out ->
            ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply { for (x in 0 until w) for (y in 0 until h) setRGB(x, y, (x * 255 / w) shl 16 or (y * 255 / h)) }, "png", out)
        }.toByteArray()
    }
}
