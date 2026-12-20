package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Ronda app 2 (16/12): el DJ puso «Lily - Alan Walker | Fingerstyle Guitar Cover | TAB Tutorial» y sus dos mezclas
 * quedaron sin nota («es un video tutorial de youtube»). Lo que no es una canción para pinchar no lo elige el DJ.
 */
class DjNonSongTest {
    @Test fun recognisesTutorialsLessonsAndLongMixes() {
        val non = listOf(
            "Lily - Alan Walker | Fingerstyle Guitar Cover | TAB Tutorial",
            "Haikyuu!!: To the Top OP - Phoenix Guitar Tutorial",
            "Dire Straits - Sultans of Swing - Guitar Tab | Lesson | Cover | Tutorial",
            "Alan Walker - The Spectre ( Fingerstyle Guitar Tab ) | made EASY",
            "Måneskin - Zitti E Buoni - Guitar Cover (4K) (Eurovision 2021 Winner) + TABS!",
            "Warriors | League of Legends Season 2020 ft. Imagine Dragons, 2WEI and Edda Hayes | piano cover",
            "Egzod & Maestro Chives - Royalty (ft. Neoni) - Cover by Dark Metal Violin",
            "ARCANE: Enemy - Epic Orchestral Version | 1 HOUR MIX (Imagine Dragons Cover)",
            "How to play Believer on piano",
            "[TAB] Crow - JinsanKim",
        )
        for (t in non) assertTrue(t, DjNonSong.matches(t, 200))
        val songs = listOf(
            "Driver License - Olivia Rodrigo | Shania Yan Cover",
            "Tabú",
            "Lily",
            "Piano Man",
            "Guitar String / Wedding Ring",
            "Sultans Of Swing - Dire Straits - ACOUSTIC COVER",
            "Hour of Need",
            "Awaken (Re-Jinxed) (con spill tab)",
        )
        for (t in songs) assertFalse(t, DjNonSong.matches(t, 200))
        // Un vídeo de una hora no se pincha aunque el título no lo diga.
        assertTrue(DjNonSong.matches("Lofi beats", 3_600))
    }

    @Test fun theDjNeverPicksATutorial() = runBlocking {
        val dir = File("build/tmp/dj_nonsong_${System.nanoTime()}").apply { mkdirs() }
        try {
            val artists = listOf("Artist A", "Artist B", "Artist C", "Artist D", "Artist E")
            val songs = artists.flatMapIndexed { i, a -> (1..2).map { Track("s$i$it", "Song $i$it", listOf(a), seconds = 200) } }
            val tutorials = artists.mapIndexed { i, a -> Track("tut$i", "Song $i - Fingerstyle Guitar Cover | TAB Tutorial", listOf(a), seconds = 161) }
            val all = songs + tutorials
            val catalog = object : Catalog {
                override suspend fun artist(id: String) = null
                override suspend fun songs(info: ArtistInfo) = emptyList<Track>()
                override suspend fun radio(id: String) = all
                override suspend fun find(name: String) = null
            }
            val heard = all.map { Heard(it.id, it.title, it.artist, null) }
            val profile = Profile(listOf(LocalPlaylist("p1", "Lista", heard)), emptyList(), emptyList(), emptyList(), System.currentTimeMillis())
            val dj = Dj(profile, catalog, Memory(File(dir, "mem.json")), this, mood = DjMood.Auto, mode = DjMode.Club)
            val picked = ArrayList<String>()
            var t = dj.start()
            while (t != null && picked.size < 14) {
                picked += t.id
                t = dj.next()
            }
            assertTrue("eligió algo: $picked", picked.isNotEmpty())
            assertFalse("eligió un tutorial: $picked", picked.any { it.startsWith("tut") })
        } finally {
            dir.deleteRecursively()
        }
    }
}
