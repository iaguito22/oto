package io.github.iaguito22.oto.desktop.ui

import com.metrolist.innertube.models.*
import com.metrolist.innertube.pages.ArtistPage
import com.metrolist.innertube.pages.ArtistSection
import io.github.iaguito22.oto.ui.menu.MenuController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SearchArtistTest {
    @Test fun unaConsultaParaReproducirYAmpliar() = runBlocking {
        val item = ArtistItem("resultado", "Nombre", null, shuffleEndpoint = null, radioEndpoint = null)
        val raw = item.copy(id = "canal", title = "")
        val song = SongItem("1", "Tema", emptyList(), thumbnail = "")
        val extra = song.copy(id = "2")
        val albums = listOf("a", "b").map { AlbumItem(it, "", title = it, artists = null, thumbnail = "") }
        val page = ArtistPage(raw, listOf(
            ArtistSection("Mezcla", listOf(albums[0], extra), null),
            ArtistSection("Destacadas", listOf(song), null),
            ArtistSection("Discos", listOf(albums[1]), null),
        ), null, null)
        val requests = mutableListOf<String>()
        val events = mutableListOf<String>()
        val fetch: suspend (String) -> Result<ArtistPage> = { requests += it; Result.success(page) }
        // El controlador intenta cargar la portada al crearse.
        val menu = MenuController(CoroutineScope(Job().apply { cancel() }), fetch)
        playSearchResult(item, menu,
            playAll = { songs, start, from ->
                assertEquals(listOf(song), songs)
                assertNull(start)
                assertSame(item, from)
                events += "play"
            },
            append = { id, tracks ->
                assertEquals(item.id, id)
                assertEquals(listOf(extra), tracks)
                events += "append"
            },
            more = { artist, songs, records ->
                assertSame(raw, artist)
                assertEquals(listOf(song), songs)
                assertEquals(albums, records)
                events += "more"
                listOf(extra)
            },
        )
        assertEquals(listOf("play", "more", "append"), events)
        assertEquals(listOf(item.id), requests)
    }
}
