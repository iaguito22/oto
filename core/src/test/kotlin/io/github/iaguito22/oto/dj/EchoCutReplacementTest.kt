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
 * Menos cortes con eco (escucha a ciegas del 11/12: los cortes con eco sacaron ~1,9 de media, «Enlace al final» ~2,4 y el
 * frenazo de vinilo un 4, «mejor pero no abusar de ello»). Sin mezcla, el corte con eco pasa a vinilo en el mismo sitio si
 * cabe sin voz y no hubo vinilo en las 4 transiciones anteriores; si no, el corte al acabar la frase cede ante «Enlace al
 * final». El corte en un drop de verdad se queda.
 */
class EchoCutReplacementTest {
    private val calm = listOf(DjBridgeStyle.SmartFade, DjBridgeStyle.FilterEcho, DjBridgeStyle.SmartFade, DjBridgeStyle.FilterEcho)

    // ── Corte en drop (como `DropCutPlacementTest`: subida de 4 compases y drop a 160 s) ──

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

    private fun line(vararg words: Triple<Long, Long, String>) =
        Line(words.first().first, words.last().second, words.map { (s, e, t) -> Word(s, e, t, true) }, real = true)

    private val dropA = audio("a", 66.0) { t ->
        when (t) {
            in 152_000L..158_000L -> -11.5 to 0.50
            in 160_000L..170_000L -> -8.0 to 0.80
            else -> -10.0 to 0.65
        }
    }

    /** La última palabra antes del drop acaba a 159,55 s. */
    private val dropLines = listOf(
        line(Triple(150_000L, 151_000L, "uno"), Triple(151_000L, 152_400L, "dos")),
        line(Triple(153_000L, 154_200L, "tres"), Triple(154_200L, 155_400L, "cuatro")),
        line(Triple(157_800L, 158_700L, "ya"), Triple(158_700L, 159_550L, "subida")),
    )

    /** Lista con Mezcla Inteligente (B no empieza por su principio): la que hace puentes, y por tanto vinilo. */
    private fun playlist(lines: List<Line>, recent: List<DjBridgeStyle>) = DjBridgePlanner.plan(
        outgoingDurationMs = 180_000L, incomingDurationMs = 180_000L, configuredFadeMs = 8_000L,
        outgoingAudio = dropA, incomingAudio = audio("b", 98.0), outgoingLyrics = Lyrics.Synced(lines, "t"),
        isDjSession = false, incomingFromStart = false, recentStyles = recent,
    )

    private fun wordsUnder(lines: List<Line>, from: Long, to: Long) =
        lines.flatMap { it.words }.filter { it.start < to && it.end > from }.map { it.text }

    @Test
    fun aDropCutBecomesAVinylBrakeAfterTheLastWord() {
        val spec = playlist(dropLines, calm)
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.BrakeCut, spec.style)
        assertFalse(spec.phraseEndCut)
        assertTrue("frena a ${spec.cueOutStartMs}, antes de acabar la palabra (159550)", spec.cueOutStartMs >= 159_550L + 60L)
        assertTrue("frena hasta ${spec.cueOutEndMs}, dentro del drop (160000)", spec.cueOutEndMs <= 160_250L)
        assertEquals(spec.cueOutEndMs - spec.cueOutStartMs, spec.brakeDurationMs)
        assertTrue("frenazo de ${spec.brakeDurationMs} ms", spec.brakeDurationMs in 340L..680L)
        assertEquals(emptyList<String>(), wordsUnder(dropLines, spec.cueOutStartMs, spec.cueOutEndMs))
        // B entra por donde entraba el corte.
        val echo = playlist(dropLines, listOf(DjBridgeStyle.BrakeCut) + calm.drop(1))
        assertEquals(echo.reason, DjBridgeStyle.EnergyDropCut, echo.style)
        assertEquals(echo.entryInMs, spec.entryInMs)
    }

    @Test
    fun noVinylIfThereWasOneInTheLastFourTransitions() {
        // Cuatro transiciones atrás: el drop se queda en corte en drop (no pasa a «Enlace al final»).
        val older = playlist(dropLines, listOf(DjBridgeStyle.BrakeCut) + calm.drop(1))
        assertEquals("${older.reason} · ${older.tempoNote}", DjBridgeStyle.EnergyDropCut, older.style)
        // La anterior: nunca dos seguidos.
        val last = playlist(dropLines, calm.drop(1) + DjBridgeStyle.BrakeCut)
        assertNotEquals("${last.reason} · ${last.tempoNote}", DjBridgeStyle.BrakeCut, last.style)
    }

    @Test
    fun theVinylNeverBrakesAWord() {
        // Una palabra cae justo en el drop: el frenazo (≥ 340 ms) la arrastraría.
        val lines = dropLines + line(Triple(160_100L, 160_800L, "fuego"), Triple(160_800L, 161_400L, "ya"))
        val spec = playlist(lines, calm)
        assertNotEquals("${spec.reason} · ${spec.cueOutStartMs}–${spec.cueOutEndMs}", DjBridgeStyle.BrakeCut, spec.style)
    }

    @Test
    fun aHeldWordRightBeforeTheDropKeepsTheEchoCutOnIt() {
        // EoO → NUEVAYoL (12/12): «tenían que cortar más tarde, dejar sonar el eo y darle eco». El «eo» se sostiene 1,9 s
        // y acaba medio segundo antes del drop: el vinilo frenaba justo al acabar; el corte con eco lo deja sonar hasta el
        // corte y su eco lo repite ([DjBridgeSpec.lastWordAMs]).
        val lines = dropLines.dropLast(1) + line(Triple(157_000L, 157_650L, "perreo"), Triple(157_650L, 159_550L, "eo"))
        val spec = playlist(lines, calm)
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.EnergyDropCut, spec.style)
        assertFalse(spec.phraseEndCut)
        assertEquals("el eco sale de la palabra", 159_550L, spec.lastWordAMs)
        assertTrue(
            "la palabra acaba en el arranque del corte (${spec.cueOutStartMs}–${spec.cueOutEndMs})",
            spec.lastWordAMs > spec.cueOutStartMs && spec.lastWordAMs < spec.cueOutEndMs,
        )
    }

    // ── Corte al acabar la frase (A canta sin huecos para un fundido; como `DropCutPlacementTest`) ──

    private fun sungLine(start: Long, end: Long, text: String, lineEnd: Long = end): Line {
        val words = text.split(' ')
        val step = (end - start) / words.size
        return Line(start, lineEnd, words.mapIndexed { i, w -> Word(start + i * step, start + (i + 1) * step, w, true) }, real = false)
    }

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

    /** Versos de 60 a 150 s y un estribillo que se repite hasta el final: no hay hueco para un fundido. */
    private val phraseLines = (60_000L until 150_000L step 3_000L).mapIndexed { i, s ->
        sungLine(s, s + 2_600L, "v verso número $i distinto", lineEnd = s + 3_000L)
    } + (0 until 6).flatMap { round ->
        val s = 150_000L + round * 8_000L
        listOf(
            sungLine(s, s + 3_600L, "oh oh esto es el estribillo", lineEnd = s + 4_000L),
            sungLine(s + 4_000L, s + 7_600L, "y aquí se repite otra vez", lineEnd = s + 8_000L),
        )
    }

    private fun phrasePlan(recent: List<DjBridgeStyle>) = DjBridgePlanner.plan(
        outgoingDurationMs = 200_000L, incomingDurationMs = 200_000L, configuredFadeMs = 10_000L,
        outgoingAudio = metrics("a", 200_000L), incomingAudio = metrics("b", 200_000L, bpm = 140.0),
        outgoingLyrics = Lyrics.Synced(phraseLines, "t"), djMode = DjMode.Normal, recentStyles = recent,
    )

    @Test
    fun thePhraseCutBecomesAVinylBrakeWhenItsGapFitsOne() {
        val spec = phrasePlan(emptyList())
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.BrakeCut, spec.style)
        assertFalse(spec.phraseEndCut)
        val lastWord = phraseLines.flatMap { it.words }.filter { it.start < spec.cueOutStartMs }.maxOf { it.end }
        assertTrue("frena a ${spec.cueOutStartMs} y la palabra acaba a $lastWord", spec.cueOutStartMs >= lastWord + 60L)
        assertEquals(emptyList<String>(), wordsUnder(phraseLines, spec.cueOutStartMs, spec.cueOutEndMs))
    }

    @Test
    fun withARecentVinylThePhraseCutGivesWayToTheEndLink() {
        val spec = phrasePlan(listOf(DjBridgeStyle.SmartFade, DjBridgeStyle.BrakeCut, DjBridgeStyle.SmartFade))
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.OutroTail, spec.style)
        assertFalse(spec.phraseEndCut)
    }

    @Test
    fun theEndLinkStartsBFromItsBeginning() {
        // Escucha a ciegas del 12/12 («Enlace al final»): con A ya acabada, B entrando a mitad de canción «corta letra»
        // (WACHA a 0:17, en su primer verso) o entra «muy brusca» (FIRESTARTER a 0:44). Ganó B desde su principio.
        val spec = phrasePlan(listOf(DjBridgeStyle.SmartFade, DjBridgeStyle.BrakeCut, DjBridgeStyle.SmartFade))
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.OutroTail, spec.style)
        assertTrue("B entra a ${spec.entryInMs} ms y no desde su principio (suena desde 200 ms)", spec.entryInMs <= 200L)
    }

    @Test
    fun theEndLinkThatReplacesTheCutLetsBInWhereTheCutDid() {
        // Sonda del 11/12: con la entrada del respaldo, B entraba a mitad de letra en ~1 de cada 5 enlaces que sustituyen
        // al corte. B canta casi seguido (frases de 2,9 s cada 3 s): el corte la elegía al empezar una frase.
        val b = Lyrics.Synced((300L until 120_000L step 3_000L).mapIndexed { i, s -> sungLine(s, s + 2_900L, "b frase $i sin parar") }, "t")
        val spec = DjBridgePlanner.plan(
            outgoingDurationMs = 200_000L, incomingDurationMs = 200_000L, configuredFadeMs = 10_000L,
            outgoingAudio = metrics("a", 200_000L), incomingAudio = metrics("b", 200_000L, bpm = 140.0),
            outgoingLyrics = Lyrics.Synced(phraseLines, "t"), incomingLyrics = b, djMode = DjMode.Normal,
            recentStyles = listOf(DjBridgeStyle.SmartFade, DjBridgeStyle.BrakeCut, DjBridgeStyle.SmartFade),
        )
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.OutroTail, spec.style)
        val startsPhrase = b.lines.any { l -> l.words.first().start in (spec.entryInMs - 60L)..(spec.entryInMs + 250L) }
        assertTrue("B entra a mitad de frase en ${spec.entryInMs}", startsPhrase || wordsUnder(b.lines, spec.entryInMs, spec.entryInMs + 1L).isEmpty())
    }

    @Test
    fun inTheQuickDjAfterARecentVinylItStillCutsWithEcho() {
        // El trozo del DJ rápido acaba antes del final de A (no cabe «Enlace al final») y hubo un vinilo hace tres
        // transiciones: queda el corte con eco al acabar un bloque.
        val lines = phraseLines
        val a = Lyrics.Synced(lines, "t")
        val spec = DjBridgePlanner.plan(
            outgoingDurationMs = 200_000L, incomingDurationMs = 200_000L, configuredFadeMs = 10_000L,
            outgoingAudio = metrics("a", 200_000L), incomingAudio = metrics("b", 200_000L, bpm = 140.0),
            outgoingLyrics = a, djMode = DjMode.Adhd,
            outgoingAdhd = AdhdSegment(60_000L, 186_000L, 126_000L, 182_000L, 4_000L, 200_000L, fromLyrics = true),
            recentStyles = listOf(DjBridgeStyle.BrakeCut, DjBridgeStyle.SmartFade, DjBridgeStyle.FilterEcho),
        )
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.EnergyDropCut, spec.style)
        // Suena como el corte (eco y reverb), pero no hay drop: ni la cola ni `oto.mix` lo llaman «Corte en drop» (issue #5).
        assertTrue(spec.phraseEndCut)
        assertEquals("Corte al acabar la frase", spec.label)
        assertEquals("Corte al acabar la frase", DjTransitionPlanner.fromBridgeSpec(spec, null, null).label)
        assertFalse("corta una palabra en ${spec.cueOutEndMs}", DjLyricMatcher.cutsWordOrPhrase(a, spec.cueOutEndMs))
        // A baja después de su última palabra (Bad Romance → Skrillex, 11/12: «cortan el romance»).
        val fade = DjBridgeRenderer.exitFadeMs(spec)
        val lastWord = lines.flatMap { it.words }.filter { it.start < spec.cueOutEndMs }.maxOf { it.end }
        assertTrue("A baja a ${spec.cueOutEndMs - fade} ms y su última palabra acaba a $lastWord", spec.cueOutEndMs - fade >= lastWord + 60L)
        assertTrue("bajada de $fade ms", fade >= 150L)
        assertEquals(emptyList<String>(), wordsUnder(lines, spec.cueOutEndMs - fade, spec.cueOutEndMs + 120L))
        // Las guardas del PC y del móvil lo dejan empezar: el corte no interrumpe ningún estribillo.
        val sections = SongSections.of(lines)
        assertTrue(ChorusSafety.allows(spec, sections, emptyList()))
        assertTrue(ChorusSafety.allowsLive(DjTransitionPlanner.fromBridgeSpec(spec, null, null), spec.cueOutStartMs, 1.0, sections))
    }
}
