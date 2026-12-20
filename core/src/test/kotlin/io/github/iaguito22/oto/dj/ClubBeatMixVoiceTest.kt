package io.github.iaguito22.oto.dj

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rondas app 1 y 2 (16/12): cuadres de beats de 28 s sin stems y sin saber dónde canta una de las dos (sin letra)
 * sacaron 2, 2 y 3 («voces que chocan»); con stems, 28 s sacaron 4 y 4,5. Sin stems, si el audio dice que canta y no
 * hay letra para encajar la mezcla en sus huecos, el cuadre del DJ no pasa de 16 s.
 */
class ClubBeatMixVoiceTest {
    private fun clubTrackAudio(id: String, bpm: Double, camelot: String, vocal: Double, durMs: Long = 220_000L): AudioMetrics {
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
                vocalRatio = vocal,
                kickOnBeat = 0.90,
                vocalPresence = vocal,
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

    private fun plan(vocal: Double, stems: Boolean) = DjBridgePlanner.plan(
        outgoingDurationMs = 220_000L,
        incomingDurationMs = 220_000L,
        configuredFadeMs = 14_000L,
        outgoingAudio = clubTrackAudio("a", 124.0, "8A", vocal),
        incomingAudio = clubTrackAudio("b", 124.0, "8A", vocal),
        djMode = DjMode.Club,
        isDjSession = true,
        autoLength = true,
        stemsAvailable = stems,
    )

    @Test fun aLongBeatMixWithoutStemsOrLyricsStaysShortWhenTheySing() {
        val sung = plan(vocal = 0.6, stems = false)
        assertTrue("${sung.style} ${sung.transitionDurationMs}", sung.style != DjBridgeStyle.BeatMatchLongMix || sung.transitionDurationMs <= 16_000L)
    }

    @Test fun instrumentalsKeepTheirLongBeatMix() {
        val inst = plan(vocal = 0.05, stems = false)
        assertTrue("${inst.style} ${inst.transitionDurationMs}", inst.style == DjBridgeStyle.BeatMatchLongMix && inst.transitionDurationMs > 16_000L)
    }
}
