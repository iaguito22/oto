package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DjRoundThreeTest {
    @Test fun sparseAnchorsMeasureLocalDriftInWholeBeats() {
        val audio = AudioMetrics("intro", bpm = 108.0, beatGrid = listOf(6813, 15060, 22813, 31147, 175043, 182828, 191169, 198935))
        assertEquals(44 * 60000.0 / 24334, DjBridgePlanner.mixZoneBpm(audio, 6000, 34000), 0.01)
        assertEquals(108.0, DjBridgePlanner.mixZoneBpm(audio, 175000, 199000), 0.01)
    }

    @Test fun unstableLocalTempoIsRejectedEvenWhenTheEndsAgree() {
        val audio = AudioMetrics("live", bpm = 120.0, beatGrid = listOf(0, 8150, 15850, 24000))
        assertNull(DjBridgePlanner.sparseTempo(audio, 0, 24000, 120.0))
    }

    @Test fun preparedQueueLearnsTheFirstKnownGenreAfterAnUnknownSeed() = runBlocking {
        val all = (0..15).map { Track("s$it", "Song $it", listOf("Artist $it"), seconds = 200) }
        val catalog = object : Catalog {
            override suspend fun artist(id: String) = null
            override suspend fun songs(info: ArtistInfo) = emptyList<Track>()
            override suspend fun radio(id: String) = all
            override suspend fun find(name: String) = null
        }
        val heard = all.map { Heard(it.id, it.title, it.artist, null) }
        val profile = Profile(listOf(LocalPlaylist("p", "Lista", heard)), emptyList(), emptyList(), emptyList(), System.currentTimeMillis())
        val dir = File("build/tmp/queueMood_${System.nanoTime()}").apply { mkdirs() }
        try {
            val dj = Dj(profile, catalog, Memory(File(dir, "memory.json")), this, mode = DjMode.Club,
                genreOf = { if (it.id == "s0") null else "Rock" })
            dj.startFrom(all.first())
            val queue = dj.prepareNextUp(3)
            assertEquals(3, queue.size)
            assertEquals("Rock", queue[1].tanda)
            assertNull(dj.currentGenre)
            dj.next()
            assertEquals("Rock", dj.currentGenre)
        } finally {
            dir.deleteRecursively()
        }
    }
}
