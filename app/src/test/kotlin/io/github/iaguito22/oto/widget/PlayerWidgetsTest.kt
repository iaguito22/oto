package io.github.iaguito22.oto.widget

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.playback.PlaybackResume
import io.github.iaguito22.oto.playback.ResumePosition
import io.github.iaguito22.oto.playback.ResumeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlayerWidgetsTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun widgetIntentsCreateOpenAndEachActionOnceAcrossAllShapes() {
        var openCalls = 0
        val actionCalls = mutableMapOf<WidgetAction, Int>()
        val intents = WidgetIntents(
            createOpen = {
                openCalls++
                "open"
            },
            createAction = { action ->
                actionCalls[action] = (actionCalls[action] ?: 0) + 1
                action.name
            },
        )

        repeat(20) {
            WidgetShape.entries.forEach { shape ->
                assertEquals("open", intents.open)
                shape.shown.forEach { action ->
                    assertEquals(action.name, intents.action(action))
                }
            }
        }

        assertEquals(1, openCalls)
        assertEquals(WidgetAction.entries.associateWith { 1 }, actionCalls)
    }

    @Test
    fun widgetIntentsStayLazyWhenOnlyOpenIsUsed() {
        var openCalls = 0
        var actionCalls = 0
        val intents = WidgetIntents(
            createOpen = {
                openCalls++
                "open"
            },
            createAction = {
                actionCalls++
                it.name
            },
        )

        repeat(WidgetShape.entries.size) { assertEquals("open", intents.open) }
        assertEquals(1, openCalls)
        assertEquals(0, actionCalls)
    }

    @Test
    fun coverAccentCacheComputesPaletteOncePerCoverAndReusesAcrossUpdates() {
        var computed = 0
        val cache = CoverAccentCache<String> { bitmap ->
            computed++
            bitmap.hashCode()
        }

        val accent = cache.put("https://example.com/a.jpg", "bitmap-a")
        assertEquals(1, computed)
        repeat(20) {
            val hit = cache.get("https://example.com/a.jpg")
            assertNotNull(hit)
            assertEquals("bitmap-a", hit!!.first)
            assertEquals(accent, hit.second)
        }
        assertEquals(1, computed)

        // Misma clave y misma instancia: no recalcula.
        assertEquals(accent, cache.put("https://example.com/a.jpg", "bitmap-a"))
        assertEquals(1, computed)

        // Otra URL: invalida el acierto anterior y recalcula una vez.
        assertNull(cache.get("https://example.com/b.jpg"))
        val accentB = cache.put("https://example.com/b.jpg", "bitmap-b")
        assertEquals(2, computed)
        assertEquals(accentB, cache.get("https://example.com/b.jpg")?.second)

        cache.clear()
        assertNull(cache.get("https://example.com/b.jpg"))
    }

    @Test
    fun resumeSongCacheSkipsRereadingWhenFilesDidNotChange() {
        val dir = temp.newFolder("resume")
        val resumeFile = PlaybackResume.file(dir)
        val positionFile = PlaybackResume.positionFile(dir)
        val song1 = Heard("s1", "Uno", "Artista", "https://example.com/1.jpg")
        val song2 = Heard("s2", "Dos", "Artista", "https://example.com/2.jpg")
        PlaybackResume.write(resumeFile, ResumeState(songs = listOf(song1, song2), index = 0, positionMs = 1_000L))
        PlaybackResume.writePosition(positionFile, ResumePosition(id = "s1", index = 0, positionMs = 5_000L))

        var reads = 0
        val cache = ResumeSongCache(resumeFile, positionFile) { r, p ->
            reads++
            PlaybackResume.readWithPosition(r, p)?.current
        }

        assertEquals(song1, cache.get())
        assertEquals(1, reads)

        // Sin cambios en disco: reutiliza el valor cacheado sin volver a leer JSON.
        repeat(20) {
            assertEquals(song1, cache.get())
        }
        assertEquals(1, reads)

        // Cambia solo playback-position.json (tamaño o marca de tiempo): vuelve a leer.
        PlaybackResume.writePosition(positionFile, ResumePosition(id = "s2", index = 1, positionMs = 12_345L))
        positionFile.setLastModified(positionFile.lastModified() + 2_000L)
        assertEquals(song2, cache.get())
        assertEquals(2, reads)

        // Sin cambios tras la segunda lectura: sigue en 2.
        assertEquals(song2, cache.get())
        assertEquals(2, reads)

        // Borrar el archivo invalida la caché.
        assertEquals(true, resumeFile.delete())
        assertNull(cache.get())
        assertEquals(3, reads)

        cache.clear()
        assertNull(cache.get())
        assertEquals(4, reads)
    }

    @Test
    fun resumeSongCacheHandlesMissingFilesWithoutRepeatedLoads() {
        val dir = temp.newFolder("empty")
        var reads = 0
        val cache = ResumeSongCache(PlaybackResume.file(dir), PlaybackResume.positionFile(dir)) { r, p ->
            reads++
            PlaybackResume.readWithPosition(r, p)?.current
        }

        repeat(5) { assertNull(cache.get()) }
        assertEquals(1, reads)
    }
}
