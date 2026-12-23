package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.desktop.playback.PlaybackNotice
import io.github.iaguito22.oto.desktop.ui.collectionSubtitle
import io.github.iaguito22.oto.desktop.ui.listsWith
import io.github.iaguito22.oto.ui.menu.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lo que dicen y hacen piezas sueltas de la interfaz, sin dibujarlas. */
class InterfaceTextTest {
    @Test fun saveKnowsWhichListsHaveTheSong() {
        val song = Heard("a", "A", "X", null); val other = Heard("b", "B", "X", null)
        val lists = listOf(LocalPlaylist("1", "Uno", listOf(other)), LocalPlaylist("2", "Dos", listOf(other, song)), LocalPlaylist("3", "Tres", emptyList()))
        assertEquals(setOf("2"), listsWith(lists, "a"))
        assertEquals(emptySet<String>(), listsWith(lists, "z"))
    }

    @Test fun playbackErrorsAreShortAndKeepTheWholeText() {
        val long = "Unable to resolve host music.youtube.com: No address associated with hostname"
        for (error in listOf(long, PlaybackNotice.Failed, PlaybackNotice.Offline, PlaybackNotice.noAudio(3))) {
            val notice = PlaybackNotice.of(error)
            assertEquals(error, notice.full)
            assertTrue(notice.short, notice.short.length <= 34)
            assertTrue(notice.tiny, notice.tiny.length <= 14)
        }
        assertEquals("Sin red", PlaybackNotice.of(PlaybackNotice.Offline).tiny)
    }

    private fun song(id: String, artist: String) = SongItem(id = id, title = id, artists = listOf(Artist(artist, null)), thumbnail = "")
    private fun album(artist: String?) =
        AlbumItem(browseId = "MPRE1", playlistId = "OL1", title = "Disco", artists = artist?.let { listOf(Artist(it, null)) }, year = 2024, thumbnail = "")

    @Test fun anAlbumSaysWhoseItIsAndHowLong() {
        assertEquals("Dybbukk · 2024 · 2 canciones", collectionSubtitle(Page.Remote(album("Dybbukk"), listOf(song("a", "Dybbukk"), song("b", "Otra")))))
        assertEquals("Dybbukk · 2024 · 1 canción", collectionSubtitle(Page.Remote(album(null), listOf(song("a", "Dybbukk")))))
        assertEquals("2024 · 2 canciones", collectionSubtitle(Page.Remote(album(null), listOf(song("a", "Uno"), song("b", "Dos")))))
        assertEquals("Dybbukk · 2024 · 3 canciones", collectionSubtitle(Page.Remote(album(null), listOf(song("a", "Dybbukk"), song("b", "Otra"), song("c", "Dybbukk")))))
        assertEquals("Dybbukk · 2024", collectionSubtitle(Page.Remote(album("Dybbukk"))))
    }

    /** Con Tab, la fila enfocada quedaba debajo del reproductor de abajo. */
    @OptIn(ExperimentalFoundationApi::class)
    @Test fun focusedRowsStopAboveTheDock() {
        var keyboard = true
        val plain = object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
                if (offset < 0) offset else if (offset + size > containerSize) offset + size - containerSize else 0f
        }
        val spec = InsetScroll(plain, top = 0f, bottom = 100f) { keyboard }
        assertEquals(60f, spec.calculateScrollDistance(600f, 60f, 700f))
        assertEquals(0f, spec.calculateScrollDistance(500f, 60f, 700f))
        assertEquals(-20f, spec.calculateScrollDistance(-20f, 60f, 700f))
        assertEquals("un diálogo pequeño va como siempre", 0f, spec.calculateScrollDistance(200f, 60f, 290f))
        assertEquals("bajo una barra fija de arriba", -30f, InsetScroll(plain, 60f, 0f) { true }.calculateScrollDistance(30f, 60f, 700f))
        keyboard = false
        assertEquals("con el ratón no se mueve", 0f, spec.calculateScrollDistance(600f, 60f, 700f))
    }
}
