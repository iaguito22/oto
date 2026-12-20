package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DjArtistSpacingTest {
    private fun queue(artists: List<String>, perArtist: Int) = runBlocking {
        val all = artists.flatMapIndexed { i, name ->
            (1..perArtist).map { Track("s$i-$it", "Song $i-$it", listOf(name), seconds = 200) }
        }
        val catalog = object : Catalog {
            override suspend fun artist(id: String) = null
            override suspend fun songs(info: ArtistInfo) = emptyList<Track>()
            override suspend fun radio(id: String) = all
            override suspend fun find(name: String) = null
        }
        val heard = all.map { Heard(it.id, it.title, it.artist, null) }
        val profile = Profile(listOf(LocalPlaylist("p", "Lista", heard)), emptyList(), emptyList(), emptyList(), System.currentTimeMillis())
        val dj = Dj(profile, catalog, Memory(null), this, kotlin.random.Random(1003),
            mode = DjMode.Club, genreOf = { "Pop" })
        dj.startFrom(all.first())
        listOf(all.first()) + dj.prepareNextUp(6).map { it.track }
    }

    @Test fun spreadArtistsAcrossPlayedAndQueuedTracks() {
        val artists = queue((1..8).map { "Artist $it" }, 5).map { it.who }
        assertTrue(artists.toString(), artists.size >= 5)
        assertTrue(artists.toString(), artists.windowed(4).all { it.distinct().size == 4 })
    }

    @Test fun smallCatalogStillPlays() {
        assertTrue(queue(listOf("Alpha", "Beta"), 5).size >= 4)
    }

    @Test fun guitarChannelWithPlainTitlesIsNotSelected() {
        val songs = queue(listOf("Alpha", "Kenneth Acoustic", "Acoustic Alchemy"), 2)
        assertTrue(songs.any { it.artist == "Acoustic Alchemy" })
        assertFalse(songs.any { it.artist == "Kenneth Acoustic" })
    }
}
