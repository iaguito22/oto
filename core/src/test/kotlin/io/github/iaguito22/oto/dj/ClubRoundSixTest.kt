package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.Word
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ronda app 6 (17/12):
 * 1) Numb → Highway to Hell (3, «van a pulso pero no a compás»): `VocalCarryover` no comprobaba `steadyGridFrom`
 *    en Club, así que entró antes de un compás roto de 3,0 s (`ClubMashup` sí lo descartaba).
 * 2) Sweet but Psycho → Training Season (3, «falta juego», «entrada brusca de B»): `BeatMatchLongMix` se encogió
 *    a 2 compases (3,6 s) y ganó a `ClubMashup` aun con stems disponibles.
 */
class ClubRoundSixTest {
    private fun bar(s: Long, e: Long, bpm: Double, lufs: Double = -10.5, vocal: Double = 0.0, kick: Double = 0.90) =
        BarFeature(
            startMs = s,
            endMs = e,
            localBpm = bpm,
            lufs = lufs,
            lowRms = 0.48,
            midRms = 0.30,
            highRms = 0.18,
            kickSteady = 0.85,
            drumEnergy = 0.72,
            harshness = 0.14,
            vocalRatio = vocal,
            kickOnBeat = kick,
            vocalPresence = vocal,
        )

    private fun steadyTrack(id: String, bpm: Double, camelot: String, vocal: Double = 0.1, durMs: Long = 200_000L): AudioMetrics {
        val barMs = (240_000.0 / bpm).toLong()
        val beatMs = (60_000.0 / bpm).toLong()
        val bars = ArrayList<BarFeature>()
        var t = 0L
        while (t + barMs <= durMs) {
            bars += bar(t, t + barMs, bpm, vocal = vocal)
            t += barMs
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
            outroStartMs = durMs - 14_000L,
            durationMs = durMs,
            beatGrid = (0L until durMs step beatMs).toList(),
            downbeats = bars.map { it.startMs },
            analyzedMs = durMs,
            bars = bars,
        )
    }

    @Test fun clubVocalCarryAndBeatMixDoNotEnterBeforeUnsteadyBar() {
        val a = steadyTrack("a", 116.0, "8A", vocal = 0.55)
        // B tiene 3 compases normales y un 4.º compás roto de 3000 ms en [6000..9000] (como Highway to Hell en 7200..10202 ms)
        // y compases estables de 2069 ms a partir de 9000 ms.
        val barMs = 2069L
        val barsB = ArrayList<BarFeature>()
        barsB += bar(0L, 2000L, 116.0, vocal = 0.0, kick = 0.5)
        barsB += bar(2000L, 4000L, 116.0, vocal = 0.0, kick = 0.7)
        barsB += bar(4000L, 6000L, 116.0, vocal = 0.0, kick = 0.7)
        barsB += bar(6000L, 9000L, 116.0, vocal = 0.0, kick = 0.8) // 4.º compás roto (+45 %)
        var t = 9000L
        while (t + barMs <= 200_000L) {
            barsB += bar(t, t + barMs, 116.0, vocal = 0.45, kick = 0.9)
            t += barMs
        }
        val b = AudioMetrics(
            trackId = "b",
            bpm = 116.0,
            bpmConfidence = 0.94,
            beatPhaseMs = 0L,
            downbeatPhaseMs = 0L,
            rmsDb = -10.5,
            integratedLufs = -10.5,
            keyName = "A min",
            camelot = "8A",
            keyConfidence = 0.86,
            beatStrength = 0.78,
            firstSoundMs = 200L,
            lastSoundMs = 199_600L,
            outroStartMs = 186_000L,
            durationMs = 200_000L,
            beatGrid = barsB.flatMap { bf ->
                val step = (bf.endMs - bf.startMs) / 4L
                listOf(bf.startMs, bf.startMs + step, bf.startMs + 2 * step, bf.startMs + 3 * step)
            },
            downbeats = barsB.map { it.startMs },
            analyzedMs = 200_000L,
            bars = barsB,
        )
        // Sin stems: solo compite BeatMatchLongMix (no ClubMashup)
        val noStems = DjBridgePlanner.plan(
            outgoingDurationMs = 200_000L,
            incomingDurationMs = 200_000L,
            configuredFadeMs = 14_000L,
            outgoingAudio = a,
            incomingAudio = b,
            djMode = DjMode.Club,
            isDjSession = true,
            autoLength = true,
            stemsAvailable = false,
        )
        assertTrue(
            "BeatMatchLongMix en Club no debe entrar sobre un compás roto: ${noStems.style} entry=${noStems.entryInMs}",
            noStems.style != DjBridgeStyle.BeatMatchLongMix || noStems.entryInMs >= 9_000L,
        )
        // Con stems y tono que choca (bloquea ClubMashup): solo queda VocalCarryover o BeatMatchLongMix
        val clashA = a.copy(camelot = "12A")
        val withStems = DjBridgePlanner.plan(
            outgoingDurationMs = 200_000L,
            incomingDurationMs = 200_000L,
            configuredFadeMs = 14_000L,
            outgoingAudio = clashA,
            incomingAudio = b,
            djMode = DjMode.Club,
            isDjSession = true,
            autoLength = true,
            stemsAvailable = true,
        )
        assertTrue(
            "VocalCarryover/BeatMatchLongMix en Club no deben entrar sobre un compás roto: ${withStems.style} entry=${withStems.entryInMs}",
            (withStems.style != DjBridgeStyle.VocalCarryover && withStems.style != DjBridgeStyle.BeatMatchLongMix) ||
                withStems.entryInMs >= 9_000L,
        )
    }

    @Test fun clubWithStemsPrefersMashupOverTinyBeatMix() {
        val a = steadyTrack("a", 133.0, "3B", vocal = 0.05, durMs = 190_000L)
        val b = steadyTrack("b", 123.0, "4A", vocal = 0.05, durMs = 200_000L)
        // A tiene un hueco de ~3 s en el outro y luego vuelve a cantar (encogía BeatMatchLongMix a 2 compases = 3,6 s)
        val lyricsA = Lyrics.Synced(
            (130_000L..186_000L step 7_000L).map { s ->
                Line(s + 3_200L, s + 6_500L, listOf(Word(s + 3_200L, s + 6_500L, "verso", space = true)))
            },
            "prueba",
        )
        val lyricsB = Lyrics.Synced(
            (6_000L..40_000L step 4_000L).map { s ->
                Line(s, s + 3_200L, listOf(Word(s, s + 3_200L, "verso", space = true)))
            },
            "prueba",
        )
        val plan = DjBridgePlanner.plan(
            outgoingDurationMs = 190_000L,
            incomingDurationMs = 200_000L,
            configuredFadeMs = 14_000L,
            outgoingAudio = a,
            incomingAudio = b,
            outgoingLyrics = lyricsA,
            incomingLyrics = lyricsB,
            djMode = DjMode.Club,
            isDjSession = true,
            autoLength = true,
            stemsAvailable = true,
        )
        assertTrue(
            "En Club con stems no debe salir un beat_mix corto (${plan.style} ${plan.transitionDurationMs} ms)",
            plan.style == DjBridgeStyle.ClubMashup || plan.transitionDurationMs >= 7_000L,
        )
    }

    /** Ronda app 7 (SUPERNOVA → QUE PRETENDES, 2, «no van a tempo»): A tiene dos compases rotos (2650 y 2990 ms frente a 1360 ms). */
    @Test fun clubSkipsUnsteadyOutgoingBar() {
        val barMs = 1360L
        val barsA = ArrayList<BarFeature>()
        var t = 0L
        while (t + barMs <= 160_000L) {
            barsA += bar(t, t + barMs, 176.0, vocal = 0.4, kick = 0.8)
            t += barMs
        }
        // Dos compases rotos al principio de la ventana de salida (como SUPERNOVA en 160720..166360 ms)
        barsA += bar(t, t + 2650L, 176.0, vocal = 0.0, kick = 0.6)
        t += 2650L
        barsA += bar(t, t + 2990L, 176.0, vocal = 0.0, kick = 0.6)
        t += 2990L
        val steadyStart = t
        while (t + barMs <= 190_000L) {
            barsA += bar(t, t + barMs, 176.0, vocal = 0.3, kick = 0.8)
            t += barMs
        }
        val a = AudioMetrics(
            trackId = "a",
            bpm = 176.0,
            bpmConfidence = 0.94,
            beatPhaseMs = 0L,
            downbeatPhaseMs = 0L,
            rmsDb = -10.5,
            integratedLufs = -10.5,
            keyName = "A min",
            camelot = "8A",
            keyConfidence = 0.86,
            beatStrength = 0.78,
            firstSoundMs = 200L,
            lastSoundMs = t - 400L,
            outroStartMs = t - 14_000L,
            durationMs = t,
            beatGrid = barsA.flatMap { bf ->
                val step = (bf.endMs - bf.startMs) / 4L
                listOf(bf.startMs, bf.startMs + step, bf.startMs + 2 * step, bf.startMs + 3 * step)
            },
            downbeats = barsA.map { it.startMs },
            analyzedMs = t,
            bars = barsA,
        )
        val b = steadyTrack("b", 94.0, "8A", vocal = 0.3, durMs = 200_000L)
        val plan = DjBridgePlanner.plan(
            outgoingDurationMs = t,
            incomingDurationMs = 200_000L,
            configuredFadeMs = 14_000L,
            outgoingAudio = a,
            incomingAudio = b,
            djMode = DjMode.Club,
            isDjSession = true,
            autoLength = true,
            stemsAvailable = true,
        )
        val isBeatMix = plan.style == DjBridgeStyle.ClubMashup || plan.style == DjBridgeStyle.VocalCarryover || plan.style == DjBridgeStyle.BeatMatchLongMix
        val overlapsBroken = plan.cueOutStartMs < steadyStart && plan.cueOutEndMs > 160_000L
        assertTrue(
            "En Club no debe empezar/cruzar sobre compases rotos de A: ${plan.style} out=${plan.cueOutStartMs}..${plan.cueOutEndMs} (broken 160000..$steadyStart)",
            !isBeatMix || !overlapsBroken,
        )
    }
}
