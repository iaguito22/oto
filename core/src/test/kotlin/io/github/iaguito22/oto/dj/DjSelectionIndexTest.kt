package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

class DjSelectionIndexTest {

    private fun sampleMetrics(id: String, bpm: Double, camelot: String, seed: Int): AudioMetrics {
        val rng = Random(seed)
        val durMs = 200_000L
        val bars = (0 until 80).map { i ->
            BarFeature(
                startMs = i * 2_000L,
                endMs = (i + 1) * 2_000L,
                localBpm = bpm,
                lufs = -10.5 + (rng.nextDouble() - 0.5) * 2.0,
                lowRms = 0.25 + rng.nextDouble() * 0.2,
                midRms = 0.20 + rng.nextDouble() * 0.2,
                highRms = 0.10 + rng.nextDouble() * 0.15,
                drumEnergy = 0.60 + rng.nextDouble() * 0.3,
                harshness = 0.25 + rng.nextDouble() * 0.2,
                vocalPresence = 0.4 + rng.nextDouble() * 0.4,
                kickOnBeat = 1.0,
            )
        }
        return AudioMetrics(
            trackId = id,
            bpm = bpm,
            bpmConfidence = 0.88,
            rmsDb = -10.5,
            integratedLufs = -10.5,
            dynamicRangeDb = 6.2,
            beatStrength = 0.78,
            firstSoundMs = 300L,
            lastSoundMs = durMs - 1_000L,
            durationMs = durMs,
            analyzedMs = durMs,
            camelot = camelot,
            keyConfidence = 0.80,
            bars = bars,
        )
    }

    @Test
    fun summaryMatchesFullMetricsAndPersistsAcrossCacheInstances() {
        val dir = Files.createTempDirectory("oto-sel-idx-test").toFile()
        try {
            val cacheFile = File(dir, "audio-analysis.json")
            val mA = sampleMetrics("trackA", 124.0, "8A", 1)
            val mB = sampleMetrics("trackB", 126.0, "9A", 2)

            val writer = AudioAnalysisCache(cacheFile)
            writer.put(mA, persist = true)
            writer.put(mB, persist = true)

            val reader = AudioAnalysisCache(cacheFile)
            val sA = reader.selectionSummary("trackA")
            val sB = reader.selectionSummary("trackB")
            assertNotNull(sA)
            assertNotNull(sB)
            assertNull(reader.selectionSummary("missing_track"))

            val fullVibe = VibeCompatibility.evaluate(mA, mB, "Pop", "Pop")
            val sumVibe = VibeCompatibility.evaluate(sA, sB, "Pop", "Pop")
            assertEquals(fullVibe.score, sumVibe.score, 0.01)
            assertEquals(fullVibe.isCompatible, sumVibe.isCompatible)

            val fullHarm = DjHarmonic.harmonicCompatibility(mA, mB)
            val sumHarm = DjHarmonic.harmonicCompatibility(sA, sB)
            assertEquals(fullHarm, sumHarm, 0.005)

            val fullScore = mA.toVibeScore()
            val sumScore = sA!!.toVibeScore()
            assertEquals(fullScore.energy, sumScore.energy, 0.01)
            assertEquals(fullScore.chill, sumScore.chill, 0.01)
            assertEquals(fullScore.focus, sumScore.focus, 0.01)
            assertTrue(sA.steadyClubEntry)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cacheBackfillsSummaryWhenSelectionIndexFileIsAbsent() {
        val dir = Files.createTempDirectory("oto-sel-backfill-test").toFile()
        try {
            val cacheFile = File(dir, "audio-analysis.json")
            val mA = sampleMetrics("legacyA", 120.0, "5A", 10)
            val writer = AudioAnalysisCache(cacheFile)
            writer.put(mA, persist = true)

            // Simula una caché existente antes de crear selection-index.json.
            File(dir, "selection-index.json").delete()

            val reader = AudioAnalysisCache(cacheFile)
            val summary = reader.selectionSummary("legacyA")
            assertNotNull(summary)
            assertEquals("5A", summary!!.camelot)
            assertEquals(120.0, summary.bpm!!, 0.05)
            assertNull(reader.selectionSummary("never_analyzed"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
