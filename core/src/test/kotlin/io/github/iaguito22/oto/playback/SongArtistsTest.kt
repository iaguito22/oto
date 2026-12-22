package io.github.iaguito22.oto.playback

import com.metrolist.innertube.models.Album
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.SongItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongArtistsTest {
    @Test
    fun aSavedSongGivesEachArtistItsOwnLink() {
        // Issue #9: las listas guardan «A, B» y el id del primero; el panel derecho ponía un solo enlace.
        val saved = listOf("Bad Bunny, Jhayco" to "UC1")
        assertTrue(SongArtists.needsLookup(saved))
        assertEquals(listOf("Bad Bunny" to "UC1", "Jhayco" to null), SongArtists.split(saved))
    }

    @Test
    fun whatYouTubeAlreadySeparatesIsLeftAlone() {
        val real = listOf("Tyler, The Creator" to "UC1", "Frank Ocean" to "UC2")
        assertFalse(SongArtists.needsLookup(real))
        assertEquals(real, SongArtists.split(real))
        assertFalse(SongArtists.needsLookup(listOf("Rosalía" to "UC3")))
        assertEquals(listOf("Rosalía" to null), SongArtists.split(listOf("Rosalía" to null)))
        assertEquals(emptyList<Pair<String, String?>>(), SongArtists.split(emptyList()))
    }

    @Test
    fun `el menu lleva a todos los artistas menos al de la pagina en la que estas`() {
        val own = listOf("Duki" to "UC1", "Bizarrap" to "UC2", "Sin página" to null)
        assertEquals(own, SongArtists.links(own, null, null))
        assertEquals(own.drop(1), SongArtists.links(own, null, "UC1"))
        // De una lista guardada: separados al momento, y los de verdad en cuanto llegan.
        val saved = listOf("Tyler, The Creator" to "UC1")
        assertEquals(listOf("Tyler" to "UC1", "The Creator" to null), SongArtists.links(saved, null, null))
        assertEquals(saved, SongArtists.links(saved, saved, null))
    }

    @Test
    fun `solo vale como album lo que es un album`() {
        fun song(album: Album) = SongItem("id", "t", listOf(Artist("A", "UC1")), album, thumbnail = "")
        assertEquals("MPREb_x", SongArtists.detailsOf(song(Album("Disco", "MPREb_x"))).album?.id)
        assertEquals(null, SongArtists.detailsOf(song(Album("Canal", "UC9"))).album)
    }
}
