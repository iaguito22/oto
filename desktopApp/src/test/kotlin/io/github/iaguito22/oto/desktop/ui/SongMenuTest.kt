package io.github.iaguito22.oto.desktop.ui

import io.github.iaguito22.oto.Heard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Point
import java.awt.Rectangle

class SongMenuTest {
    private val song = Heard("abc", "Canción", "Artista", null, "UC1")
    private fun common(downloaded: Boolean = false, artist: Boolean = true) =
        commonSongItems(song, downloaded, onSave = {}, onDownload = {}, onArtist = if (artist) ({}) else null, onCopy = {})

    @Test fun commonItemsFollowDownloadAndArtist() {
        assertEquals(listOf("Guardar en…", "Descargar", "Ir a Artista", "Copiar enlace"), common().map { it.label })
        assertEquals(listOf("Guardar en…", "Quitar la descarga", "Copiar enlace"), common(downloaded = true, artist = false).map { it.label })
    }

    @Test fun nowPlayingLocalOffersDjAndSource() {
        val labels = nowPlayingSongMenu(liked = false, mirrored = false, djActive = false, onLike = {}, onStartDj = {}, onSource = {}, common = common()).map { it.label }
        assertEquals(listOf("Me gusta", "Arrancar DJ desde aquí", "Ir al origen", "Guardar en…", "Descargar", "Ir a Artista", "Copiar enlace"), labels)
    }

    @Test fun mirroredOrDjNeverStartsLocalPlayback() {
        val mirrored = nowPlayingSongMenu(liked = true, mirrored = true, djActive = false, onLike = {}, onStartDj = {}, onSource = null, common = common()).map { it.label }
        assertFalse("Arrancar DJ desde aquí" in mirrored)
        assertEquals("Quitar de Me gusta", mirrored.first())
        val dj = nowPlayingSongMenu(liked = false, mirrored = false, djActive = true, onLike = {}, onStartDj = {}, onSource = null, common = common()).map { it.label }
        assertFalse("Arrancar DJ desde aquí" in dj)
    }

    @Test fun likeTogglesToOpposite() {
        var liked: Boolean? = null
        nowPlayingSongMenu(liked = true, mirrored = false, djActive = false, onLike = { liked = it }, onStartDj = {}, onSource = null, common = emptyList())
            .first().onClick()
        assertEquals(false, liked)
    }

    @Test fun queueRowUpcomingCanPlayMoveAndRemove() {
        val labels = queueSongMenu(isCurrent = false, canPlayNext = true, onPlayNow = {}, onPlayNext = {}, onRemove = {}, onVeto = null, common = common()).map { it.label }
        assertEquals(listOf("Reproducir ahora", "Poner a continuación", "Quitar de la cola", "Guardar en…", "Descargar", "Ir a Artista", "Copiar enlace"), labels)
    }

    @Test fun currentRowIsNotSkippedMovedOrRemoved() {
        val labels = queueSongMenu(isCurrent = true, canPlayNext = true, onPlayNow = {}, onPlayNext = {}, onRemove = {}, onVeto = null, common = common()).map { it.label }
        assertEquals(listOf("Guardar en…", "Descargar", "Ir a Artista", "Copiar enlace"), labels)
    }

    @Test fun djSlotOffersVetoAndPlayOnlyWhenQueued() {
        val queued = queueSongMenu(isCurrent = false, canPlayNext = false, onPlayNow = {}, onPlayNext = {}, onRemove = null, onVeto = {}, common = emptyList()).map { it.label }
        assertEquals(listOf("Reproducir ahora", "Cambiar por otra"), queued)
        val notQueued = queueSongMenu(isCurrent = false, canPlayNext = false, onPlayNow = null, onPlayNext = {}, onRemove = null, onVeto = {}, common = emptyList()).map { it.label }
        assertEquals(listOf("Cambiar por otra"), notQueued)
    }

    @Test fun queueActionsCallTheRightCallbacks() {
        val calls = mutableListOf<String>()
        val items = queueSongMenu(isCurrent = false, canPlayNext = true, onPlayNow = { calls += "now" }, onPlayNext = { calls += "next" },
            onRemove = { calls += "remove" }, onVeto = null, common = emptyList())
        items.forEach { it.onClick() }
        assertEquals(listOf("now", "next", "remove"), calls)
    }

    @Test fun floatingMenuStaysOnScreen() {
        val area = Rectangle(0, 0, 1536, 816)
        assertEquals(Point(100, 200), floatingMenuPosition(Point(100, 200), area, 236, 300))
        // Sin sitio debajo (mini abajo del todo): se abre encima del ratón.
        assertEquals(Point(100, 470), floatingMenuPosition(Point(100, 770), area, 236, 300))
        // Pegado al borde derecho: no se sale.
        assertEquals(Point(1300, 200), floatingMenuPosition(Point(1500, 200), area, 236, 300))
        val p = floatingMenuPosition(Point(-50, 100), Rectangle(-1920, 0, 1920, 1040), 236, 300)
        assertTrue(p.x <= -236 && p.x >= -1920)
    }
}
