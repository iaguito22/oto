package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.Word

/**
 * Iago (11/12): «voy a preferir hacer mashup/cuadre de beats/voz por encima por encima de cortes o fundidos». En la
 * escucha a ciegas del mismo día, «el corte de drop default es feo y brusco».
 */
class DjMixPreferenceTest {
    /** Compases de 2 s (120 BPM): [kickAt] dice si el compás que empieza en ese ms lleva golpe (rejilla de la IA: 0 o 1). */
    private fun bars(
        durMs: Long,
        kickAt: (Long) -> Boolean,
        lufsAt: (Long) -> Double = { -11.0 },
        drumAt: (Long) -> Double = { if (kickAt(it)) 0.70 else 0.08 },
    ): List<BarFeature> =
        (0L until durMs step 2_000L).map { t ->
            val kick = kickAt(t)
            BarFeature(
                startMs = t, endMs = (t + 2_000L).coerceAtMost(durMs), localBpm = 120.0, lufs = lufsAt(t),
                lowRms = if (kick) 0.42 else 0.12, midRms = 0.30, highRms = 0.18, kickSteady = if (kick) 0.85 else 0.10,
                drumEnergy = drumAt(t), harshness = 0.12, vocalRatio = 0.10, kickOnBeat = if (kick) 1.0 else 0.0,
            )
        }

    private fun line(start: Long, end: Long, text: String): Line {
        val words = text.split(' ')
        val step = (end - start) / words.size
        return Line(start, end, words.mapIndexed { i, w -> Word(start + i * step, start + (i + 1) * step, w, true) }, real = false)
    }

    /** Canción de 180 s a 120 BPM; con [ai], la rejilla de la IA (todos los pulsos y los «1»). */
    private fun metrics(id: String, bars: List<BarFeature>, ai: Boolean = true, durMs: Long = 180_000L) = AudioMetrics(
        trackId = id, bpm = 120.0, bpmConfidence = 0.90, beatPhaseMs = 0L, downbeatPhaseMs = 0L, rmsDb = -11.0,
        integratedLufs = -11.0, keyName = "A min", camelot = "8A", keyConfidence = 0.80, beatStrength = 0.70,
        firstSoundMs = 200L, lastSoundMs = durMs - 400L, outroStartMs = durMs - 400L, durationMs = durMs,
        beatGrid = if (ai) (0L until durMs step 500L).toList() else listOf(0L, 60_000L, 120_000L, 170_000L),
        downbeats = if (ai) (0L until durMs step 2_000L).toList() else emptyList(),
        analyzedMs = durMs, bars = bars,
    )

    private fun plan(a: AudioMetrics, b: AudioMetrics, mode: DjMode = DjMode.Normal) = DjBridgePlanner.plan(
        outgoingDurationMs = 180_000L, incomingDurationMs = 180_000L, configuredFadeMs = 10_000L,
        outgoingAudio = a, incomingAudio = b, djMode = mode, isDjSession = true,
    )

    @Test
    fun aBeatlessIntroOfBIsMixedOverTheBeatOfAWithTheAiGrid() {
        // CONTRABANDO (ronda 6, 11/12): «en la primera no hay golpe a pulso, pero es buena zona para transición porque
        // está solo la letra con un filtro, muy bueno para superponer sobre otra cosa». B no tiene golpe en sus primeros
        // 60 s (toda su ventana de entrada); A lo lleva hasta el final.
        val a = metrics("a", bars(180_000L, { true }))
        val b = metrics("b", bars(180_000L, { it >= 60_000L }, { if (it < 60_000L) -13.0 else -11.0 }))
        val spec = plan(a, b)
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.BeatMatchLongMix, spec.style)
        assertTrue("B entra en ${spec.entryInMs}", spec.entryInMs < 60_000L)
        // Sin la rejilla de la IA, un tramo sin bombo medido no se cuadra (la fase saldría del bombo que no hay).
        val legacy = plan(metrics("a", a.bars, ai = false), metrics("b", b.bars, ai = false))
        assertNotEquals("${legacy.reason} · ${legacy.tempoNote}", DjBridgeStyle.BeatMatchLongMix, legacy.style)
    }

    @Test
    fun aBeatlessOutroOfAIsMixedUnderTheBeatOfB() {
        // Igual del otro lado: la cola de A sin batería (los últimos 60 s) sobre el golpe de B.
        val a = metrics("a", bars(180_000L, { it < 120_000L }, { if (it >= 120_000L) -13.0 else -11.0 }))
        val b = metrics("b", bars(180_000L, { true }))
        val spec = plan(a, b)
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.BeatMatchLongMix, spec.style)
        assertTrue("A sale en ${spec.cueOutStartMs}", spec.cueOutStartMs >= 120_000L)
    }

    /** A con un drop a los 160 s y B con otro a los 20 s (dos compases flojos antes de cada uno), B a [bpmB]. */
    private fun dropPair(bpmB: Double): Pair<AudioMetrics, AudioMetrics> {
        val beforeA: (Long) -> Boolean = { it in 156_000L until 160_000L }
        val beforeB: (Long) -> Boolean = { it in 16_000L until 20_000L }
        val a = metrics("a", bars(180_000L, { true }, { if (beforeA(it)) -15.0 else -9.0 }, { if (beforeA(it)) 0.2 else 0.85 }))
        val b = metrics("b", bars(180_000L, { true }, { if (beforeB(it)) -15.0 else -9.0 }, { if (beforeB(it)) 0.2 else 0.85 })).copy(
            bpm = bpmB,
            beatGrid = (0L until 180_000L step (60_000.0 / bpmB).toLong()).toList(),
            downbeats = (0L until 180_000L step (240_000.0 / bpmB).toLong()).toList(),
        )
        return a to b
    }

    private val threeCuadres = List(3) { DjBridgeStyle.BeatMatchLongMix }

    @Test
    fun aCleanMixGoesAheadOfAStrongerDropCut() {
        // Tras tres cuadres seguidos (castigo por repetir) y con B a 126 BPM, el corte en drop sacaba más puntos (9,8)
        // que el cuadre (8,8) y ganaba. Ahora una mezcla limpia va por delante de cortes y fundidos limpios.
        val (a, b) = dropPair(126.0)
        val spec = DjBridgePlanner.plan(
            outgoingDurationMs = 180_000L, incomingDurationMs = 180_000L, configuredFadeMs = 10_000L,
            outgoingAudio = a, incomingAudio = b, djMode = DjMode.Normal, isDjSession = true, recentStyles = threeCuadres,
        )
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.BeatMatchLongMix, spec.style)
        assertTrue(spec.tempoNote, spec.tempoNote.contains("mezcla antes que EnergyDropCut"))
    }

    @Test
    fun bSingingOverTheBaseGoesAheadOfACutOnlyWithStems() {
        // Lo mismo con letra: B canta casi seguido y en las mezclas limpias canta antes de mandar (sobre la base de A o
        // desde su primera palabra). Sin stems el cuadre solo recorta esa voz unos dB: no se adelanta al corte (Iago,
        // escucha a ciegas del 11/12: «las voces lo fastidian todo»). Con stems, que pueden quitarla, sí.
        val (a, b) = dropPair(126.0)
        val la = Lyrics.Synced((60_000L until 120_000L step 3_000L).mapIndexed { i, s -> line(s, s + 2_600L, "a verso $i distinto") }, "t")
        val lb = Lyrics.Synced((0L until 90_000L step 3_000L).mapIndexed { i, s -> line(s + 300L, s + 2_600L, "b verso $i distinto") }, "t")
        fun plan(stems: Boolean) = DjBridgePlanner.plan(
            outgoingDurationMs = 180_000L, incomingDurationMs = 180_000L, configuredFadeMs = 10_000L,
            outgoingAudio = a, incomingAudio = b, outgoingLyrics = la, incomingLyrics = lb,
            djMode = DjMode.Normal, isDjSession = true, recentStyles = threeCuadres, stemsAvailable = stems,
        )
        val noStems = plan(stems = false)
        // El corte (desde el 11/12, vinilo en su sitio si cabe: `EchoCutReplacementTest`).
        assertTrue("${noStems.reason} · ${noStems.tempoNote}", noStems.style == DjBridgeStyle.EnergyDropCut || noStems.style == DjBridgeStyle.BrakeCut)
        val stems = plan(stems = true)
        assertTrue("${stems.style} · ${stems.tempoNote}", stems.style in DjBridgePlanner.MIX_STYLES)
    }
}
