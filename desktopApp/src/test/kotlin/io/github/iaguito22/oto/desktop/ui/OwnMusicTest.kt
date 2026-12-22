package io.github.iaguito22.oto.desktop.ui

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnMusicTest {
    private fun h(id: String, title: String, artist: String) = Heard(id, title, artist, null)
    private fun yt(id: String, title: String, artist: String) = SongItem(id = id, title = title, artists = listOf(Artist(artist, null)), thumbnail = "")
    private val songs = listOf(h("a", "Corazón partío", "Alejandro Sanz"), h("b", "SUPERESTRELLA", "Aitana"), h("c", "Las Babys", "Aitana"), h("d", "+", "Ed"))

    @Test fun buscarEnLaListaIgnoraTildesYConservaElPuesto() {
        assertEquals(listOf(0), findInList(songs, "corazon").map { it.index })
        assertEquals("por artista", listOf(1, 2), findInList(songs, "AITANA").map { it.index })
        assertEquals("título y artista a la vez", listOf(2), findInList(songs, "aitana baby").map { it.index })
        assertEquals("sin escribir nada, entera", 4, findInList(songs, "  ").size)
        assertEquals("solo signos", listOf(3), findInList(songs, "+").map { it.index })
        assertTrue(findInList(songs, "zzz").isEmpty())
    }

    @Test fun lasCancionesTuyasSalenPocasSinRepetirYDicenDondeEstan() {
        val liked = LocalPlaylist(LIKED_ID, "Me gusta", listOf(songs[1]))
        val lists = listOf(LocalPlaylist("1", "Todo", songs), LocalPlaylist("2", "Coche", listOf(h("b2", "SUPERESTRELLA (Official Video)", "Aitana"), h("e", "La estrella", "Otra"))))
        assertEquals(listOf("b" to "Me gusta y 2 más"), ownSongs("superestrella", liked, lists).map { it.song.id to it.where })
        assertEquals("primero la que empieza por lo escrito", listOf("e", "b"), ownSongs("la est", liked, lists).map { it.song.id })
        assertTrue("una letra no basta", ownSongs("a", liked, lists).isEmpty())
        val many = LocalPlaylist("m", "Muchas", List(20) { h("m$it", "Tema $it", "Grupo") })
        assertEquals(OWN_SONGS, ownSongs("grupo", liked, listOf(many)).size)
    }

    @Test fun unaCancionTuyaNoSaleDosVeces() {
        val own = listOf(OwnSong(songs[1], "Todo"), OwnSong(songs[2], "Todo"))
        val results = listOf(yt("b", "SUPERESTRELLA", "Aitana"), yt("x", "Las Babys (Official Video)", "Aitana"), yt("y", "Otra", "Aitana"))
        val all = mergeOwn(own, results, topCard = true)
        assertEquals("la mejor va en la tarjeta grande", listOf("c"), all.own.map { it.song.id })
        assertEquals("Todo", all.topWhere)
        assertEquals(listOf("b", "y"), all.results.map { it.id })
        val songsOnly = mergeOwn(own, results, topCard = false)
        assertEquals(listOf("b", "c"), songsOnly.own.map { it.song.id }); assertEquals(null, songsOnly.topWhere)
        assertEquals(listOf("y"), songsOnly.results.map { it.id })
    }

    @Test fun lasFijadasVanArribaEnSuOrdenYElRestoPorUso() {
        fun list(id: String, folder: String? = null) = LocalPlaylist(id, id, emptyList(), folder = folder)
        val lists = listOf(list("a"), list("b"), list("c", "F"), list("d"))
        val (top, rest) = railOrder(lists, setOf("F", "Vacía"), recent = listOf("d", "c", "b"), pinned = setOf("d:F", "a", "borrada"))
        assertEquals(listOf("a", "d:F"), top.map { it.key })
        assertEquals(listOf("d", "b", "d:Vacía"), rest.map { it.key })
        val (none, all) = railOrder(lists, emptySet(), emptyList(), emptySet())
        assertTrue(none.isEmpty()); assertEquals(listOf("a", "b", "d:F", "d"), all.map { it.key })
    }

    @Test fun laEtiquetaSeparaElAtajoYNoSeSaleDeLaVentana() {
        assertEquals("Letra" to "Ctrl+L", splitTip("Letra (Ctrl+L)"))
        assertEquals("Repetir" to null, splitTip("Repetir"))
        val window = IntSize(1000, 700); val tip = IntSize(120, 30)
        assertEquals("encima y centrada", IntOffset(440, 563), tipPosition(IntRect(480, 600, 520, 640), window, tip, 7, 8))
        assertEquals("sin sitio arriba, debajo", IntOffset(440, 57), tipPosition(IntRect(480, 10, 520, 50), window, tip, 7, 8))
        assertEquals("en el borde", IntOffset(872, 563), tipPosition(IntRect(960, 600, 1000, 640), window, tip, 7, 8))
        assertEquals("a la derecha", IntOffset(67, 105), tipPosition(IntRect(10, 100, 60, 140), window, tip, 7, 8, beside = true))
    }
}
