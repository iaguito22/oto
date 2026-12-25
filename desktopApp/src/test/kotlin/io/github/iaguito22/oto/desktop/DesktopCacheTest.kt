package io.github.iaguito22.oto.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test fun clearKeepsGpuCrashGuard() {
        val root = tmp.newFolder("cache")
        val flag = File(root, "onnx-ep/webgpu-1/win-x64/disabled.flag")
        flag.parentFile.mkdirs()
        flag.writeText("crash")
        DesktopCache.clearUserCache(root)
        assertTrue(flag.exists())
        assertEquals(0L, DesktopCache.clearableBytes(root))
    }

    @Test
    fun trimAudioCacheEvictsOldestFirstAndKeepsProtectedNames() {
        val audio = tmp.newFolder("audio")
        val oldest = File(audio, "old.webm").apply { writeBytes(ByteArray(600)); setLastModified(1_000L) }
        val mid = File(audio, "mid.webm").apply { writeBytes(ByteArray(600)); setLastModified(2_000L) }
        val newest = File(audio, "new.webm").apply { writeBytes(ByteArray(600)); setLastModified(3_000L) }
        val stalePart = File(audio, "stale.part").apply { writeBytes(ByteArray(100)); setLastModified(1_000L) }
        val freshPart = File(audio, "fresh.part").apply { writeBytes(ByteArray(100)); setLastModified(10_000_000L) }

        DesktopCache.trimAudioCache(
            audioDir = audio,
            maxBytes = 1_200L,
            keepFileNames = setOf("old.webm"),
            nowMs = 10_000_500L,
        )

        assertTrue("El archivo en keepFileNames no se borra", oldest.exists())
        assertFalse("El más viejo no protegido se borra", mid.exists())
        assertTrue("El más reciente se conserva", newest.exists())
        assertFalse("Un .part huérfano (>30 min) se limpia", stalePart.exists())
        assertTrue("Un .part activo reciente se conserva", freshPart.exists())
    }

    @Test
    fun cleanStartupCacheRemovesLegacyCrossfadeAndEphemeralDirs() {
        val root = tmp.newFolder("cache")
        val legacyCrossfade = File(root, "audio-crossfade/song.webm").apply { parentFile.mkdirs(); writeBytes(ByteArray(512)) }
        val scout = File(root, "dj-scout/tmp.audio").apply { parentFile.mkdirs(); writeBytes(ByteArray(512)) }
        val club = File(root, "club-largo/bridge.wav").apply { parentFile.mkdirs(); writeBytes(ByteArray(512)) }
        val analysis = File(root, "dj/audio-analysis/abc.json").apply { parentFile.mkdirs(); writeText("{}") }
        val lyrics = File(root, "lyrics/abc.json").apply { parentFile.mkdirs(); writeText("{}") }

        DesktopCache.cleanStartupCache(root)

        assertFalse(legacyCrossfade.exists())
        assertFalse(scout.exists())
        assertFalse(club.exists())
        assertTrue(analysis.exists())
        assertTrue(lyrics.exists())
    }

    @Test
    fun clearUserCacheDeletesAudioAndTempsButPreservesDjAnalysisLyricsAndModels() {
        val root = tmp.newFolder("cache2")
        val playing = File(root, "audio/playing123.webm").apply { parentFile.mkdirs(); writeBytes(ByteArray(400)) }
        val other = File(root, "audio/other456.webm").apply { parentFile.mkdirs(); writeBytes(ByteArray(500)) }
        val stems = File(root, "stems-cache/x.bin").apply { parentFile.mkdirs(); writeBytes(ByteArray(300)) }
        val analysis = File(root, "dj/audio-analysis/a.json").apply { parentFile.mkdirs(); writeText("{\"bpm\":120}") }
        val tempoIdx = File(root, "dj/tempo-index.json").apply { parentFile.mkdirs(); writeText("{}") }
        val lyric = File(root, "lyrics/a.json").apply { parentFile.mkdirs(); writeText("{}") }
        val model = File(root, "models/beat_this_final0_int8.onnx").apply { parentFile.mkdirs(); writeBytes(ByteArray(128)) }

        assertEquals(400L + 500L + 300L, DesktopCache.clearableBytes(root))

        DesktopCache.clearUserCache(root, playingId = "playing123")

        assertTrue("La canción en reproducción se conserva", playing.exists())
        assertFalse("El resto del audio cacheado se borra", other.exists())
        assertFalse("Los temporales de stems se borran", stems.exists())
        assertTrue("El análisis del DJ se conserva", analysis.exists())
        assertTrue("El índice de tempo se conserva", tempoIdx.exists())
        assertTrue("Las letras se conservan", lyric.exists())
        assertTrue("El modelo IA se conserva", model.exists())
        assertEquals(400L, DesktopCache.clearableBytes(root))
    }

    @Test
    fun clearableBytesAndClearUserCacheMatchReferenceWalkAcrossNestedProtectedAndClearablePaths() {
        val root = tmp.newFolder("cache-equiv")
        fun put(rel: String, size: Int): File = File(root, rel).apply {
            parentFile.mkdirs()
            writeBytes(ByteArray(size) { 1 })
        }

        // Protegidos (incluyendo subdirectorios anidados)
        val protectedFiles = listOf(
            put("dj/audio-analysis/a.json", 111),
            put("dj/audio-analysis/nested/b.json", 222),
            put("dj/audio-analysis.json", 33),
            put("dj/tempo-index.json", 44),
            put("lyrics/song1.json", 55),
            put("lyrics/nested/song2.json", 66),
            put("models/beat_this.onnx", 777),
            put("models/v2/extra.onnx", 888),
            put("onnx-ep/webgpu-1/win-x64/disabled.flag", 12),
        )

        // Borrables (incluyendo nombres parecidos fuera de la raíz protegida)
        val deletableFiles = listOf(
            put("audio/other.opus", 400),
            put("covers/cover1.jpg", 300),
            put("loose.tmp", 50),
            put("dj/other.tmp", 75),
            put("sub/dj/audio-analysis/not-protected.json", 90),
            put("sub/lyrics/not-protected.json", 95),
        )
        val playing = put("audio/playing999.opus", 250)
        val activePart = put("audio/downloading.part", 120)

        val expectedBytes = root.walkTopDown()
            .filter { it.isFile && !DesktopCache.isProtected(root, it) }
            .sumOf { it.length() }

        assertEquals(expectedBytes, DesktopCache.clearableBytes(root))
        assertEquals(
            deletableFiles.sumOf { it.length() } + playing.length() + activePart.length(),
            expectedBytes,
        )

        DesktopCache.clearUserCache(root, playingId = "playing999")

        protectedFiles.forEach { assertTrue("Debe conservar protegido: ${it.path}", it.exists()) }
        assertTrue("Debe conservar la canción en reproducción", playing.exists())
        assertTrue("Debe conservar .part en curso", activePart.exists())
        deletableFiles.forEach { assertFalse("Debe borrar: ${it.path}", it.exists()) }
        assertEquals(playing.length() + activePart.length(), DesktopCache.clearableBytes(root))

        assertEquals(0L, DesktopCache.clearableBytes(File(root, "does-not-exist")))
        val singleFile = put("single-cache-file", 19)
        assertEquals(19L, DesktopCache.clearableBytes(singleFile))
    }
}
