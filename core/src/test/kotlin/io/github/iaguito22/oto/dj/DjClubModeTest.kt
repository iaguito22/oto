package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DjClubModeTest {
    private fun clubTrackAudio(id: String, bpm: Double, camelot: String, durMs: Long = 220_000L): AudioMetrics {
        val bars = (0 until (durMs / 2_000L).toInt()).map { i ->
            val t = i * 2_000L
            BarFeature(
                startMs = t,
                endMs = t + 2_000L,
                localBpm = bpm,
                lufs = -10.5,
                lowRms = 0.48,
                midRms = 0.30,
                highRms = 0.18,
                kickSteady = 0.88,
                drumEnergy = 0.76,
                harshness = 0.14,
                vocalRatio = 0.08,
                kickOnBeat = 0.90,
                vocalPresence = 0.08,
            )
        }
        return AudioMetrics(
            trackId = id,
            bpm = bpm,
            bpmConfidence = 0.94,
            beatPhaseMs = 0L,
            downbeatPhaseMs = 0L,
            rmsDb = -10.5,
            integratedLufs = -10.5,
            keyName = "A min",
            camelot = camelot,
            keyConfidence = 0.86,
            beatStrength = 0.78,
            firstSoundMs = 200L,
            lastSoundMs = durMs - 400L,
            outroStartMs = durMs - 10_000L,
            durationMs = durMs,
            beatGrid = (0L until durMs step 480L).toList(),
            analyzedMs = durMs,
            bars = bars,
        )
    }

    @Test
    fun clubModeUsesClubLabelAndPlaysFullTracksWithoutAdhdCrop() = runBlocking {
        assertEquals("DJ Club", DjMode.Club.label)
        val dir = File("build/tmp/dj_club_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            val t1 = Track("c1", "Groove 1", listOf("Artist A"), seconds = 220)
            val t2 = Track("c2", "Groove 2", listOf("Artist B"), seconds = 220)
            val mem = Memory(File(dir, "mem.json"))
            val cache = AudioAnalysisCache(File(dir, "cache.json")).apply {
                put(clubTrackAudio("c1", 124.0, "8A"), persist = false)
                put(clubTrackAudio("c2", 126.0, "9A"), persist = false)
            }
            val catalog = object : Catalog {
                override suspend fun artist(id: String) = null
                override suspend fun songs(info: ArtistInfo) = emptyList<Track>()
                override suspend fun radio(id: String) = listOf(t1, t2)
                override suspend fun find(name: String) = null
            }
            val h1 = Heard(t1.id, t1.title, t1.artist, null)
            val h2 = Heard(t2.id, t2.title, t2.artist, null)
            val profile = Profile(listOf(LocalPlaylist("p1", "House", listOf(h1, h2))), emptyList(), emptyList(), emptyList(), System.currentTimeMillis())
            val dj = Dj(profile, catalog, mem, this, mood = DjMood.Auto, mode = DjMode.Club, analysisCache = cache)
            val first = dj.start()
            assertTrue(first != null)
            val seg = dj.adhdSegment(t1, 220_000L, 12_000L, emptyList(), cache.get("c1"))
            assertNull("En DJ Club nunca recorta segmentos ADHD", seg)

            val plan = DjBridgePlanner.plan(
                outgoingDurationMs = 220_000L,
                incomingDurationMs = 220_000L,
                configuredFadeMs = 14_000L,
                outgoingAudio = cache.get("c1"),
                incomingAudio = cache.get("c2"),
                djMode = DjMode.Club,
                isDjSession = true,
                autoLength = true,
                stemsAvailable = false,
            )
            assertTrue(
                "En DJ Club debe elegir mezcla larga al pulso (fue ${plan.style}, dur ${plan.transitionDurationMs} ms)",
                plan.style == DjBridgeStyle.BeatMatchLongMix || plan.style == DjBridgeStyle.OutroLoopMix || plan.style == DjBridgeStyle.ClubMashup,
            )
            assertTrue("Las mezclas de DJ Club deben durar >= 9 s", plan.transitionDurationMs >= 9_000L)
        } finally {
            dir.deleteRecursively()
        }
    }
}
