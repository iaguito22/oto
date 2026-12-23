package io.github.iaguito22.oto.ui.menu

import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnMatchesTest {
    private fun h(id: String, title: String, artist: String) = Heard(id, title, artist, null)
    private fun yt(id: String, title: String, artist: String) = SongItem(id = id, title = title, artists = listOf(Artist(artist, null)), thumbnail = "")
    private fun ytArtist(id: String, name: String) = ArtistItem(id = id, title = name, thumbnail = null, shuffleEndpoint = null, radioEndpoint = null)
    private val songs = listOf(h("a", "Corazón partío", "Alejandro Sanz"), h("b", "SUPERESTRELLA", "Aitana"), h("c", "Las Babys", "Aitana"), h("d", "+", "Ed"))
    private val liked = LocalPlaylist(LIKED_ID, "Me gusta", listOf(songs[1]))
    private val none = LocalPlaylist(LIKED_ID, "Me gusta", emptyList())

    @Test fun lasCancionesTuyasSalenPocasSinRepetirYDicenDondeEstan() {
        val lists = listOf(LocalPlaylist("1", "Todo", songs), LocalPlaylist("2", "Coche", listOf(h("b2", "SUPERESTRELLA (Official Video)", "Aitana"), h("e", "La estrella", "Otra"))))
        assertEquals(listOf("b" to "Me gusta y 2 más"), ownSongs("superestrella", liked, lists).map { it.song.id to it.where })
        assertEquals("primero la que empieza por lo escrito", listOf("e", "b"), ownSongs("la est", liked, lists).map { it.song.id })
        assertEquals("solo signos", listOf("d"), ownSongs("+", liked, lists).map { it.song.id })
        val many = LocalPlaylist("m", "Muchas", List(20) { h("m$it", "Tema $it", "Grupo") })
        assertEquals(OWN_SONGS, ownSongs("grupo", liked, listOf(many)).size)
    }

    @Test fun conUnaLetraSoloLoQueEmpiezaPorElla() {
        val lists = listOf(LocalPlaylist("1", "Coche", songs), LocalPlaylist("2", "Verano", emptyList()))
        val index = OwnIndex(liked, lists)
        assertEquals("«Corazón», y no todo lo que lleva una c", listOf("a"), index.songs("c").map { it.song.id })
        val c = index.find("c", Filter.All, listOf(Recent.query("c tangana"), Recent.query("rosalía")))
        assertEquals(listOf("Coche"), c.lists.map { it.name })
        assertEquals(listOf("c tangana"), c.recents.map { it.title })
        assertEquals("Aitana" to 2, index.find("a", Filter.All).artist?.let { it.name to it.songs })
        assertTrue(index.find(" ", Filter.All).isEmpty)
    }

    @Test fun loTuyoNoEntierraElPrimerResultado() {
        val lists = List(9) { LocalPlaylist("l$it", "Rock $it", List(5) { s -> h("$it-$s", "Rock $it $s", "Rockeros") }) }
        val recents = List(5) { Recent.query("rock viejo $it") }
        val m = OwnIndex(none, lists).find("rock", Filter.All, recents)
        assertEquals(6, m.recents.size + m.lists.size + m.songs.size + (if (m.artist != null) 1 else 0))
        assertEquals("con el filtro, todas", 9, OwnIndex(none, lists).find("rock", Filter.Lists).lists.size)
        assertTrue("lo mismo que ya está escrito no se ofrece", OwnIndex(none, emptyList()).find("rock", Filter.All, listOf(Recent.query("Rock"))).recents.isEmpty())
    }

    @Test fun unaCancionTuyaNoSaleDosVeces() {
        val own = OwnMatches(songs = listOf(OwnSong(songs[1], "Todo"), OwnSong(songs[2], "Todo")))
        val results = listOf(yt("b", "SUPERESTRELLA", "Aitana"), yt("x", "Las Babys (Official Video)", "Aitana"), yt("y", "Otra", "Aitana"))
        val all = mergeOwn(own, results, topCard = true)
        assertEquals("la mejor va en la tarjeta grande", listOf("c"), all.own.songs.map { it.song.id })
        assertEquals("Todo", all.topWhere)
        assertEquals(listOf("b", "y"), all.results.map { it.id })
        val songsOnly = mergeOwn(own, results, topCard = false)
        assertEquals(listOf("b", "c"), songsOnly.own.songs.map { it.song.id }); assertNull(songsOnly.topWhere)
        assertEquals(listOf("y"), songsOnly.results.map { it.id })
    }

    @Test fun conElRatonEncimaNoSeQuitaNingunaFila() {
        val own = OwnMatches(artist = OwnArtist("Aitana", "UC1", null, 2), songs = listOf(OwnSong(songs[1], "Todo")))
        val byArtist = listOf(ytArtist("UC1", "Aitana"), yt("y", "Otra", "Aitana"))
        assertNull("el artista principal ya es la tarjeta", mergeOwn(own, byArtist, topCard = true).own.artist)
        val held = mergeOwn(own, byArtist, topCard = true, hold = true)
        assertEquals(own, held.own); assertEquals(listOf("UC1", "y"), held.results.map { it.id })
    }
}
