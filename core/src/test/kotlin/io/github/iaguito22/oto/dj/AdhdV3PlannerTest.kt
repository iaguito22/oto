package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdhdV3PlannerTest {
    @Test
    fun adhdClipsStayBetween40And68SecondsOnNormalLengthTracks() {
        val bars = (0 until 105).map { i ->
            val t = i * 2_000L
            val chorus = t in 62_000L..108_000L || t in 136_000L..180_000L
            BarFeature(
                startMs = t,
                endMs = t + 2_000L,
                localBpm = 126.0,
                lufs = if (chorus) -8.5 else -13.5,
                lowRms = if (chorus) 0.55 else 0.30,
                midRms = 0.32,
                highRms = 0.18,
                kickSteady = 0.85,
                drumEnergy = if (chorus) 0.78 else 0.42,
                harshness = 0.14,
                vocalRatio = if (chorus) 0.55 else 0.25,
                kickOnBeat = 0.85,
                vocalPresence = if (chorus) 0.55 else 0.20,
            )
        }
        val audio = AudioMetrics(
            trackId = "adhd-long",
            bpm = 126.0,
            bpmConfidence = 0.92,
            rmsDb = -10.5,
            integratedLufs = -10.5,
            beatStrength = 0.75,
            durationMs = 210_000L,
            analyzedMs = 210_000L,
            bars = bars,
        )
        val seg = Track("adhd-long", "Energetic", listOf("Art"), seconds = 210)
            .adhdSegment(210_000L, AdhdPlanner.DEFAULT_MIX_MS, DjMood.Energia, emptyList(), audio)!!
        assertTrue("Duración del trozo ADHD (${seg.clipDurationMs}) debe estar en 28–68 s", seg.clipDurationMs in AdhdPlanner.MIN_CLIP_MS..AdhdPlanner.MAX_CLIP_MS)
        assertTrue("Debe entrar cerca del bloque energético (start=${seg.startMs})", seg.startMs >= 40_000L)
    }

    @Test
    fun adhdPrefersExplosiveIconicChorusOverSlowIntroVerse() {
        val dur = 210_000L
        val bar = 2_000L
        val sections = listOf(
            // Estrofa 1 lenta y poco conocida (12–40 s)
            SongSection(12_000L, 40_000L, 0.0, listOf(12_000L, 18_000L, 24_000L, 30_000L, 36_000L)),
            // Estribillo 1 suave (48–72 s)
            SongSection(48_000L, 72_000L, 0.8, listOf(48_000L, 54_000L, 60_000L, 66_000L)),
            // Pre-estribillo corto que empuja al clímax (96–104 s)
            SongSection(96_000L, 104_000L, 0.0, listOf(96_000L, 100_000L)),
            // Estribillo icónico explosivo (106–134 s)
            SongSection(106_000L, 134_000L, 1.0, listOf(106_000L, 112_000L, 118_000L, 124_000L, 130_000L)),
            // Outro tranquilo (150–186 s)
            SongSection(150_000L, 186_000L, 0.0, listOf(150_000L, 162_000L, 174_000L)),
        )
        val bars = (0 until (dur / bar).toInt()).map { i ->
            val t = i * bar
            val inMainChorus = t in 106_000L..134_000L
            val inPreChorus = t in 96_000L..106_000L
            val inChorus1 = t in 48_000L..72_000L
            val inVerse1 = t in 12_000L..40_000L
            BarFeature(
                startMs = t,
                endMs = t + bar,
                localBpm = 120.0,
                lufs = when {
                    inMainChorus -> -7.5
                    inPreChorus -> -9.5
                    inChorus1 -> -12.5
                    inVerse1 -> -16.5
                    else -> -17.5
                },
                drumEnergy = when {
                    inMainChorus -> 0.88
                    inPreChorus -> 0.65
                    inChorus1 -> 0.45
                    inVerse1 -> 0.20
                    else -> 0.15
                },
                kickSteady = 0.85,
                vocalRatio = if (sections.any { t >= it.startMs && t + bar <= it.endMs }) 0.68 else 0.08,
                vocalPresence = if (inMainChorus || inPreChorus) 0.72 else if (inChorus1) 0.50 else 0.15,
                kickOnBeat = 0.85,
            )
        }
        val audio = AudioMetrics(
            trackId = "iconic-hook",
            bpm = 120.0,
            bpmConfidence = 0.92,
            rmsDb = -13.0,
            integratedLufs = -13.0,
            beatStrength = 0.80,
            durationMs = dur,
            analyzedMs = dur,
            bars = bars,
        )
        val seg = AdhdPlanner.segment(dur, "iconic-hook", crossfadeMs = 4_000L, sections = sections, audio = audio)!!
        assertTrue("Debe saltar la estrofa 1 lenta e ir al estribillo explosivo (start=${seg.startMs})", seg.startMs >= 84_000L)
        assertTrue("Debe cubrir íntegro el estribillo icónico sin cortarlo (fade=${seg.fadeOutStartMs})", seg.fadeOutStartMs >= 134_000L)
        assertTrue("Clip dinámico en rango ADHD (${seg.clipDurationMs})", seg.clipDurationMs in AdhdPlanner.MIN_CLIP_MS..AdhdPlanner.MAX_CLIP_MS)
    }

    @Test
    fun adhdWithoutLyricsHuntsHighestEnergyVocalHook() {
        val dur = 210_000L
        val bar = 2_000L
        val bars = (0 until (dur / bar).toInt()).map { i ->
            val t = i * bar
            val inHook = t in 82_000L..118_000L
            BarFeature(
                startMs = t,
                endMs = t + bar,
                localBpm = 120.0,
                lufs = if (inHook) -8.0 else -15.5,
                drumEnergy = if (inHook) 0.86 else 0.25,
                kickSteady = 0.82,
                vocalRatio = if (inHook) 0.65 else 0.10,
                vocalPresence = if (inHook) 0.70 else 0.10,
                kickOnBeat = 0.80,
            )
        }
        val audio = AudioMetrics(
            trackId = "no-lyrics-hook",
            bpm = 120.0,
            bpmConfidence = 0.90,
            rmsDb = -13.5,
            integratedLufs = -13.5,
            beatStrength = 0.75,
            durationMs = dur,
            analyzedMs = dur,
            bars = bars,
        )
        val seg = AdhdPlanner.segment(dur, "no-lyrics-hook", crossfadeMs = 4_000L, sections = emptyList(), audio = audio)!!
        val overlap = (minOf(seg.fadeOutStartMs, 118_000L) - maxOf(seg.startMs, 82_000L)).coerceAtLeast(0L)
        assertTrue("Sin letra debe capturar al menos 24 s del gancho energético/vocal (overlap=$overlap, seg=${seg.startMs}..${seg.fadeOutStartMs})", overlap >= 24_000L)
        assertTrue("Duración en rango (${seg.clipDurationMs})", seg.clipDurationMs in AdhdPlanner.MIN_CLIP_MS..AdhdPlanner.MAX_CLIP_MS)
    }

    @Test
    fun shortSongsUpTo68SecondsPlayWholeWithoutCrop() {
        val track = Track("short-62", "Interlude", listOf("Art"), seconds = 62)
        val seg = track.adhdSegment(62_000L, AdhdPlanner.DEFAULT_MIX_MS, DjMood.Auto, emptyList(), null)
        assertNotNull("Canciones <= 68 s mantienen segmento completo para la mezcla de salida", seg)
        assertEquals(0L, seg!!.startMs)
        assertEquals(62_000L, seg.endMs)
        assertEquals(62_000L, seg.clipDurationMs)
        assertEquals("DJ rápido", DjMode.Adhd.label)
    }

    @Test
    fun liveExitExtensionRespectsMinimumFadeStart() {
        val audio = AudioMetrics(trackId = "adhd-live", bpm = 124.0, bpmConfidence = 0.85, durationMs = 220_000L, analyzedMs = 220_000L)
        val track = Track("adhd-live", "Track", listOf("Art"), seconds = 220)
        val initial = track.adhdSegment(220_000L, 6_000L, DjMood.Auto, emptyList(), audio)!!
        val minFade = AdhdPlanner.liveMinFadeStartMs(initial, initial.startMs + 28_000L)
        val refreshed = track.adhdSegment(
            220_000L, 6_000L, DjMood.Auto, emptyList(), audio,
            fixedStartMs = initial.startMs, minFadeStartMs = minFade,
        )!!
        assertEquals(initial.startMs, refreshed.startMs)
        assertTrue("Salida viva debe respetar minFadeStartMs", refreshed.fadeOutStartMs >= minFade - 1_500L)
    }
}
