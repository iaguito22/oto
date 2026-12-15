package io.github.iaguito22.oto.dj

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongStructureTest {
    private fun makeBar(
        startMs: Long,
        lufs: Double,
        drum: Double,
        vocal: Double = 0.25,
        kick: Double = 0.70,
        bpm: Double = 124.0,
    ) = BarFeature(
        startMs = startMs,
        endMs = startMs + 2_000L,
        localBpm = bpm,
        lufs = lufs,
        lowRms = (drum * 0.6).coerceIn(0.05, 0.7),
        midRms = 0.28,
        highRms = 0.16,
        kickSteady = kick,
        drumEnergy = drum,
        harshness = 0.14,
        vocalRatio = vocal,
        kickOnBeat = kick,
        vocalPresence = vocal,
    )

    @Test
    fun detectsIntroDropBreakdownOutroAndBuildupDrops() {
        val bars = (0 until 90).map { i ->
            val t = i * 2_000L
            when {
                t < 16_000L -> makeBar(t, lufs = -20.0, drum = 0.20, vocal = 0.05, kick = 0.25)
                t < 24_000L -> makeBar(t, lufs = -16.0, drum = 0.42, vocal = 0.15, kick = 0.50)
                t < 60_000L -> makeBar(t, lufs = -9.0, drum = 0.80, vocal = 0.20, kick = 0.90)
                t < 84_000L -> makeBar(t, lufs = -17.5, drum = 0.18, vocal = 0.06, kick = 0.22)
                t < 100_000L -> makeBar(t, lufs = -13.0, drum = 0.52, vocal = 0.10, kick = 0.65)
                t < 152_000L -> makeBar(t, lufs = -9.0, drum = 0.82, vocal = 0.22, kick = 0.90)
                else -> makeBar(t, lufs = -19.0, drum = 0.22, vocal = 0.04, kick = 0.30)
            }
        }
        val audio = AudioMetrics(
            trackId = "struct-test",
            bpm = 124.0,
            bpmConfidence = 0.9,
            rmsDb = -12.0,
            integratedLufs = -12.0,
            keyName = "A min",
            camelot = "8A",
            keyConfidence = 0.85,
            beatStrength = 0.72,
            durationMs = 180_000L,
            analyzedMs = 180_000L,
            bars = bars,
        )
        val map = SongStructure.analyze(audio)
        assertTrue("Debe detectar secciones", map.sections.size >= 4)
        assertTrue("Debe detectar Intro", map.sections.any { it.kind == StructuralKind.Intro })
        assertTrue("Debe detectar Breakdown", map.sections.any { it.kind == StructuralKind.Breakdown })
        assertTrue("Debe detectar DropChorus", map.sections.any { it.kind == StructuralKind.DropChorus })
        assertTrue("Debe detectar Outro", map.sections.any { it.kind == StructuralKind.Outro })
        assertTrue("Debe detectar subclimax o climaxRanges", map.climaxRanges.isNotEmpty())
        assertTrue("Debe detectar buildups/drops", map.buildupDrops.isNotEmpty())
        assertTrue("Debe haber compases aptos para bucle en instrumental", map.loopableBars.isNotEmpty())
    }

    @Test
    fun flatEnergeticTrackWithSingleValleyDoesNotMisclassifyLoudTailAsBreakdown() {
        val bars = (0 until 90).map { i ->
            val t = i * 2_000L
            if (t in 136_000L..142_000L) {
                makeBar(t, lufs = -16.5, drum = 0.16, vocal = 0.04, kick = 0.25, bpm = 72.0)
            } else {
                makeBar(t, lufs = -9.5, drum = 0.74, vocal = 0.15, kick = 0.85, bpm = 72.0)
            }
        }
        val audio = AudioMetrics(
            trackId = "flat-valley",
            bpm = 72.0,
            bpmConfidence = 0.9,
            rmsDb = -9.5,
            integratedLufs = -9.5,
            beatStrength = 0.74,
            durationMs = 180_000L,
            analyzedMs = 180_000L,
            bars = bars,
        )
        val map = SongStructure.analyze(audio)
        assertTrue("El valle debe aparecer como Breakdown", map.sections.any { it.kind == StructuralKind.Breakdown && it.startMs in 134_000L..138_000L })
        assertFalse(
            "El tramo fuerte de 150 s en adelante no debe clasificarse como Breakdown",
            map.sections.any { it.kind == StructuralKind.Breakdown && it.startMs >= 148_000L },
        )
    }

    @Test
    fun energyCurveFallbackDetectsClimaxWithoutBars() {
        val curve = List(120) { i -> if (i in 45..70) 84 else 42 }
        val audio = AudioMetrics(
            trackId = "curve-only",
            energyCurve = curve,
            energyCurveStepMs = 1_000L,
            durationMs = 120_000L,
            analyzedMs = 120_000L,
        )
        val map = SongStructure.analyze(audio)
        assertTrue("Debe inferir clímax desde energyCurve", map.climaxRanges.any { it.first <= 50_000L && it.last >= 65_000L })
    }
}
