package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #18: mezclas de Club de 8–10 s pegadas al final de A cuando una de 14–28 s del mismo estilo casi empataba en
 * puntos (0–0,3). Iago, 23/12, oídas cuatro parejas: «me gustan las propuestas de mezclas».
 */
class ClubRoomyTest {
    /** Un carácter por frase de 4 compases (voz) o de 8 (batería de A): `1` canta o lleva batería, `0` no. */
    private fun metrics(id: String, bpm: Double, voice: String, drums: String, bassUntilMs: Long = DUR): AudioMetrics {
        val bar = (240_000.0 / bpm).toLong()
        val bars = (0L until DUR step bar).mapIndexed { i, t ->
            val sung = if (voice[i / 4 % voice.length] == '1') 0.6 else 0.05
            val drum = if (drums[i / 8 % drums.length] == '1') 0.82 else 0.40
            BarFeature(
                startMs = t, endMs = minOf(t + bar, DUR), localBpm = bpm, lufs = -10.5 - (0.82 - drum) * 8,
                lowRms = if (t < bassUntilMs) 0.45 else 0.05, midRms = 0.28, highRms = 0.18, kickSteady = 0.85, drumEnergy = drum, harshness = 0.14,
                vocalRatio = sung, vocalPresence = sung, kickOnBeat = 0.85, chroma = List(12) { 1f / 12f },
            )
        }
        return AudioMetrics(
            trackId = id, bpm = bpm, bpmConfidence = 0.90, beatPhaseMs = 0L, downbeatPhaseMs = 0L, rmsDb = -10.5,
            integratedLufs = -10.5, keyName = "8A", camelot = "8A", keyConfidence = 0.80, beatStrength = 0.78,
            firstSoundMs = 100L, lastSoundMs = DUR - 400L, outroStartMs = DUR - 24_000L, durationMs = DUR,
            beatGrid = listOf(0L, 40_000L, 80_000L, 120_000L, 160_000L), analyzedMs = DUR, bars = bars,
            analysisVersion = AudioMetrics.VERSION,
        )
    }

    @Test
    fun aShortMashupAtTheVeryEndGivesWayToALongOneThatAlmostTies() {
        val plan = DjBridgePlanner.plan(
            outgoingDurationMs = DUR, incomingDurationMs = DUR, configuredFadeMs = 14_000L,
            outgoingAudio = metrics("roomy-a", 120.0, "0101111111111011111111110", "1111111111010"),
            incomingAudio = metrics("roomy-b", 124.0, "10110101111011001111111101", "1"),
            djMode = DjMode.Club, isDjSession = true, stemsAvailable = true, longClubFromMs = Long.MAX_VALUE,
        )
        assertEquals(plan.reason, DjBridgeStyle.ClubMashup, plan.style)
        // Antes: 8 s, de 3:10 a 3:18.
        assertTrue("dura ${plan.transitionDurationMs} ms", plan.transitionDurationMs in 14_000L..28_000L)
        assertTrue("A acaba a ${plan.cueOutEndMs}: no pierde canción", plan.cueOutEndMs >= 180_000L)
    }

    /** Bad → New Rules (Iago, 23/12: «me suena peor»): la larga pasaba los graves a una B sin bajo. */
    @Test
    fun aLongOneThatWouldLeaveTheMixWithoutBassDoesNotReplaceTheShortOne() {
        val plan = DjBridgePlanner.plan(
            outgoingDurationMs = DUR, incomingDurationMs = DUR, configuredFadeMs = 14_000L,
            outgoingAudio = metrics("roomy-a", 120.0, "0101111111111011111111110", "1111111111010"),
            incomingAudio = metrics("roomy-b", 124.0, "10110101111011001111111101", "1", bassUntilMs = 12_000L),
            djMode = DjMode.Club, isDjSession = true, stemsAvailable = true, longClubFromMs = Long.MAX_VALUE,
        )
        assertEquals(plan.reason, DjBridgeStyle.ClubMashup, plan.style)
        // Sin mirar el bajo: 28 s, con 11 seguidos sin él.
        assertTrue("dura ${plan.transitionDurationMs} ms", plan.transitionDurationMs < 12_000L)
    }

    private companion object {
        const val DUR = 200_000L
    }
}
