package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Dónde corta el corte en drop (votos de Iago del 11/12, media ~1,7/5: «el problema es cuando hace el corte»).
 * Medido en sus 10 casos (`scratchpad/lab-ritmo/escucha/noche-11-12/corte/medir_cortes.py`): A bajaba encima de su
 * última palabra («cortan el romance»), un compás flojo suelto o el compás de después del drop contaban como drop, y el
 * corte al acabar la frase caía justo antes del estribillo («corta en medio de la subida»).
 */
class DropCutPlacementTest {
    /** Compases de 2 s; [level] da (lufs, energía de batería) de cada compás por su inicio. */
    private fun audio(id: String, bpm: Double, level: (Long) -> Pair<Double, Double> = { -10.0 to 0.65 }): AudioMetrics {
        val bars = (0L until 180_000L step 2_000L).map { t ->
            val (lufs, drums) = level(t)
            BarFeature(
                startMs = t, endMs = t + 2_000L, localBpm = bpm, lufs = lufs,
                lowRms = 0.4, midRms = 0.3, highRms = 0.2, kickSteady = 0.85, drumEnergy = drums,
                harshness = 0.15, vocalRatio = 0.05, kickOnBeat = 0.85,
            )
        }
        return AudioMetrics(
            trackId = id, bpm = bpm, bpmConfidence = 0.9, beatPhaseMs = 0L, downbeatPhaseMs = 0L,
            rmsDb = -10.0, integratedLufs = -10.0, camelot = "8A", keyConfidence = 0.9,
            beatStrength = 0.8, firstSoundMs = 0L, lastSoundMs = 180_000L, durationMs = 180_000L,
            analyzedMs = 180_000L, beatGrid = (0L until 180_000L step (60_000.0 / bpm).toLong()).toList(), bars = bars,
        )
    }

    /** Lista (sin sesión DJ), como `PlaylistTransitionVarietyTest`: ahí el corte en drop gana a los fundidos. */
    private fun playlist(a: AudioMetrics, lyricsA: Lyrics.Synced? = null, b: AudioMetrics = audio("b", 98.0)) = DjBridgePlanner.plan(
        outgoingDurationMs = 180_000L, incomingDurationMs = 180_000L, configuredFadeMs = 8_000L,
        outgoingAudio = a, incomingAudio = b, outgoingLyrics = lyricsA, isDjSession = false,
        recentStyles = listOf(DjBridgeStyle.SmartFade, DjBridgeStyle.FilterEcho, DjBridgeStyle.SmartFade, DjBridgeStyle.FilterEcho),
    )

    private fun line(vararg words: Triple<Long, Long, String>) =
        Line(words.first().first, words.last().second, words.map { (s, e, t) -> Word(s, e, t, true) }, real = true)

    @Test
    fun aSingleWeakBarInsideTheGrooveIsNotADrop() {
        // Where Have You Been → DJ Got Us Fallin' In Love (nota 1): un compás flojo en mitad del drop de A (un redoble) y
        // el siguiente igual que los de antes. Ni es un drop ni es un descanso: no se corta ahí.
        val a = audio("a", 66.0) { t -> if (t == 158_000L) -14.0 to 0.30 else if (t == 160_000L) -10.0 to 0.80 else -10.0 to 0.65 }
        val spec = playlist(a)
        assertNotEquals("${spec.reason} · ${spec.cueOutEndMs}", DjBridgeStyle.EnergyDropCut, spec.style)
    }

    @Test
    fun theBarAfterTheDropIsNotADrop() {
        // VOLVER → AL CALLAO' (nota 1): el drop de A (160 s) no se puede cortar porque A canta encima, y el corte se iba
        // al compás siguiente, un poco más alto: A ya llevaba un compás de drop cuando se callaba.
        val a = audio("a", 66.0) { t ->
            when (t) {
                154_000L, 156_000L, 158_000L -> -11.5 to 0.50
                160_000L -> -8.0 to 0.80
                in 162_000L..170_000L -> -7.0 to 0.70
                else -> -10.0 to 0.65
            }
        }
        val sung = Lyrics.Synced(listOf(line(Triple(158_000L, 159_300L, "yo"), Triple(159_300L, 160_700L, "piensas"))), "t")
        val spec = playlist(a, sung)
        val cutsAfterTheDrop = spec.style == DjBridgeStyle.EnergyDropCut && spec.cueOutEndMs in 160_500L..163_000L
        assertFalse("corta dentro del drop de A: ${spec.reason} · ${spec.cueOutEndMs}", cutsAfterTheDrop)
    }

    @Test
    fun aDropCutLetsTheLastWordEndBeforeAFades() {
        // EoO → NUEVAYoL: el «eo» acababa 200 ms antes del corte y A bajaba encima. Subida de 4 compases (sin descanso) y
        // drop a 160 s; la última palabra acaba a 159,55 s. A puede cortar al golpe del drop, pero baja después de ella.
        val a = audio("a", 66.0) { t ->
            when (t) {
                in 152_000L..158_000L -> -11.5 to 0.50
                in 160_000L..170_000L -> -8.0 to 0.80
                else -> -10.0 to 0.65
            }
        }
        val sung = Lyrics.Synced(
            listOf(
                line(Triple(150_000L, 151_000L, "uno"), Triple(151_000L, 152_400L, "dos")),
                line(Triple(153_000L, 154_200L, "tres"), Triple(154_200L, 155_400L, "cuatro")),
                line(Triple(157_800L, 158_700L, "ya"), Triple(158_700L, 159_550L, "subida")),
            ),
            "t",
        )
        val spec = playlist(a, sung)
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.EnergyDropCut, spec.style)
        val fade = DjBridgeRenderer.exitFadeMs(spec)
        assertTrue("A baja a ${spec.cueOutEndMs - fade} ms, antes de acabar la palabra (159550)", spec.cueOutEndMs - fade >= 159_550L)
        assertTrue("bajada de $fade ms", fade >= 150L)
        assertTrue("corta después del golpe del drop: ${spec.cueOutEndMs}", spec.cueOutEndMs <= 160_000L)
    }

    @Test
    fun aDropCutDoesNotLeaveWhenAGoesOnSingingRightAfter() {
        // EoO → NUEVAYoL (12/12 por la tarde, «corta la letra», de EoO): el «eo» acaba a 150,0 s, el drop a 150,6 y
        // «Tú y yo 'tamo envuelto' en el bellaqueo» empieza a 151,0, la otra mitad de la frase. A no parte ninguna palabra,
        // pero se va 0,4 s antes de seguir cantando (1 s de pausa, menos de lo que pide una salida: 1,2 s).
        val a = audio("a", 66.0) { t ->
            when (t) {
                in 152_000L..158_000L -> -11.5 to 0.50
                in 160_000L..170_000L -> -8.0 to 0.80
                else -> -10.0 to 0.65
            }
        }
        val lines = listOf(
            line(Triple(150_000L, 151_000L, "uno"), Triple(151_000L, 152_400L, "dos")),
            line(Triple(153_000L, 154_200L, "tres"), Triple(154_200L, 155_400L, "cuatro")),
            line(Triple(157_800L, 158_700L, "ya"), Triple(158_700L, 159_550L, "subida")),
        )
        // Sin nada después, el corte en drop vale (`aDropCutLetsTheLastWordEndBeforeAFades`).
        assertEquals(DjBridgeStyle.EnergyDropCut, playlist(a, Lyrics.Synced(lines, "t")).style)
        val goesOn = Lyrics.Synced(lines + line(Triple(160_500L, 161_200L, "sigue"), Triple(161_200L, 162_400L, "cantando")), "t")
        val spec = playlist(a, goesOn)
        val leavesAtTheDrop = spec.style in setOf(DjBridgeStyle.EnergyDropCut, DjBridgeStyle.BrakeCut) && spec.cueOutEndMs in 159_000L..160_500L
        assertFalse("${spec.style} en ${spec.cueOutEndMs} ms, con A cantando otra vez a los 160 500: ${spec.reason}", leavesAtTheDrop)
    }

    @Test
    fun inAPlaylistTheCutNeedsBToKeepPlayingAfterItsFirstHit() {
        // Billie Jean → Beat It (12/12, «no me parece buen momento de entrada de B»): en una lista B entra desde su
        // principio, y el de Beat It es un golpe (el gong) y luego casi nada hasta los 10 s. El corte caía en el gong.
        val a = audio("a", 66.0) { t ->
            when (t) {
                in 152_000L..158_000L -> -11.5 to 0.50
                in 160_000L..170_000L -> -8.0 to 0.80
                else -> -10.0 to 0.65
            }
        }
        val sung = Lyrics.Synced(
            listOf(
                line(Triple(150_000L, 151_000L, "uno"), Triple(151_000L, 152_400L, "dos")),
                line(Triple(157_800L, 158_700L, "ya"), Triple(158_700L, 159_550L, "subida")),
            ),
            "t",
        )
        // Con una B que sigue sonando, el corte en drop gana (como en `aDropCutLetsTheLastWordEndBeforeAFades`).
        assertEquals(DjBridgeStyle.EnergyDropCut, playlist(a, sung).style)
        val gong = audio("b", 98.0) { t -> if (t in 2_000L..18_000L) -24.0 to 0.05 else -10.0 to 0.65 }
        val spec = playlist(a, sung, gong)
        val cuts = spec.style in setOf(DjBridgeStyle.EnergyDropCut, DjBridgeStyle.BrakeCut, DjBridgeStyle.DropSwap)
        assertFalse("${spec.style} con B entrando en ${spec.entryInMs} ms: ${spec.reason}", cuts)
    }

    // ── Corte al acabar la frase (respaldo cuando A canta sin huecos) ──

    /** Una línea cantada de [start] a [end] con sus palabras repartidas; como en LRCLIB «dura» hasta [lineEnd]. */
    private fun sungLine(start: Long, end: Long, text: String, lineEnd: Long = end): Line {
        val words = text.split(' ')
        val step = (end - start) / words.size
        return Line(start, lineEnd, words.mapIndexed { i, w -> Word(start + i * step, start + (i + 1) * step, w, true) }, real = false)
    }

    private fun verses(from: Long, to: Long, tag: String): List<Line> =
        (from until to step 3_000L).mapIndexed { i, s -> sungLine(s, s + 2_600L, "$tag verso número $i distinto", lineEnd = s + 3_000L) }

    private fun metrics(id: String, durMs: Long, bpm: Double = 100.0): AudioMetrics {
        val bars = (0L until durMs step 2_400L).map { t ->
            BarFeature(
                startMs = t, endMs = (t + 2_400L).coerceAtMost(durMs), localBpm = bpm, lufs = -11.0,
                lowRms = 0.42, midRms = 0.30, highRms = 0.18, kickSteady = 0.85, drumEnergy = 0.55,
                harshness = 0.12, vocalRatio = 0.15, kickOnBeat = 0.85,
            )
        }
        val beat = (60_000.0 / bpm).toLong()
        return AudioMetrics(
            trackId = id, bpm = bpm, bpmConfidence = 0.90, beatPhaseMs = 0L, downbeatPhaseMs = 0L,
            rmsDb = -11.0, integratedLufs = -11.0, keyName = "A min", camelot = "8A", keyConfidence = 0.8,
            beatStrength = 0.70, firstSoundMs = 200L, lastSoundMs = durMs - 400L, outroStartMs = durMs - 400L,
            durationMs = durMs, beatGrid = (0L until durMs step beat).toList(), analyzedMs = durMs, bars = bars,
        )
    }

    // «El corte al acabar la frase deja sonar la última palabra» (Bad Romance → Skrillex, 11/12) vive ahora en
    // `EchoCutReplacementTest.inTheQuickDjAfterARecentVinylItStillCutsWithEcho`: en DJ normal, ese corte pasa a
    // vinilo o a «Enlace al final».

    @Test
    fun thePhraseCutNeverStopsTheBuildIntoTheChorus() {
        // Bad Romance (Skrillex) → Duro (nota 1: «bad romance está entrando en el preestribillo y corta en medio de la
        // subida»): A acaba un bloque y el estribillo llega 4 s después. Cortar ahí deja la subida a medias.
        val pre = verses(100_000L, 178_000L, "p")
        val chorus = (0 until 5).flatMap { round ->
            val s = 178_600L + round * 4_000L
            listOf(sungLine(s, s + 2_000L, "oh oh estribillo"), sungLine(s + 2_000L, s + 4_000L, "y se repite"))
        }
        val a = Lyrics.Synced(pre + chorus, "t")
        val spec = DjBridgePlanner.plan(
            outgoingDurationMs = 200_000L, incomingDurationMs = 200_000L, configuredFadeMs = 10_000L,
            outgoingAudio = metrics("a", 200_000L), incomingAudio = metrics("b", 200_000L, bpm = 140.0),
            outgoingLyrics = a, djMode = DjMode.Normal,
        )
        val chorusStart = SongSections.of(a.lines).filter { it.isChorus }.minOf { it.startMs }
        // Ni con eco ni con el vinilo que lo sustituye.
        val cuts = spec.phraseEndCut || spec.style == DjBridgeStyle.BrakeCut
        val cutsBeforeChorus = cuts && spec.cueOutEndMs in (chorusStart - 9_600L)..chorusStart
        assertFalse("corta antes del estribillo (${chorusStart}): ${spec.style} ${spec.cueOutEndMs} · ${spec.reason}", cutsBeforeChorus)
    }
}
