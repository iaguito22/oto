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
 * DJ normal: el eco de la voz de A ya no sale si B canta durante su cola (`EchoThrowRoomTest`). En bloodline → Without Me
 * eso dejó solo el «Enlace al final»: A acaba entera, su batería se va y B empieza por su intro tranquila, un hueco largo
 * sin ritmo ni voz. El montaje que ganó a la versión del motor (ronda 39, 4 frente a 2) cruzaba ~8 s: la intro instrumental
 * de B bajo la última frase de A, que todavía lleva batería, y la primera palabra de B justo cuando A la cierra.
 *
 * Datos sintéticos con la forma del caso: A a 76 BPM con estribillo sin pausas hasta el final de la voz y coletillas
 * cortas después; B a 68 BPM (tempos lejanos: no hay cuadre) con 14 s de intro sin voz.
 */
class PhraseHandoffTest {
    private fun line(start: Long, end: Long, text: String): Line {
        val words = text.split(' ')
        val step = (end - start) / words.size
        return Line(start, end, words.mapIndexed { i, w -> Word(start + i * step, start + (i + 1) * step - 40L, w, true) })
    }

    private val chorus = listOf("no te quiero en mi sangre", "solo quiero pasarlo bien", "no hace falta pedir perdón", "pero esto lo tienes que soltar")

    /** Versos distintos hasta 160 s, estribillo seguido de 160 a 198,3 s y coletillas («yeah») que se repiten hasta 209,6 s. */
    private val lyricsA = Lyrics.Synced(
        (100_000L until 160_000L step 3_000L).mapIndexed { i, s -> line(s, s + 3_000L, "verso $i que no se repite nunca") } +
            (0 until 12).map { i -> line(160_000L + i * 3_200L, 160_000L + (i + 1) * 3_200L - 60L, chorus[i % 4]) } +
            listOf(line(198_340L, 202_400L, "yeah eh eh yeah")) +
            (0 until 4).map { i -> line(202_530L + i * 1_780L, 202_530L + (i + 1) * 1_780L - 60L, if (i % 2 == 0) "yeah yeah yeah" else "yeah eh eh") }.let { l ->
                // Como en la letra real, la última línea «dura» hasta pasado el audio (216,9 s), aunque sus palabras acaben antes.
                l.dropLast(1) + l.last().copy(end = 216_890L)
            },
        "t",
    )

    /** B: intro sin voz hasta 14,3 s; después versos seguidos. */
    private fun lyricsB(firstWordMs: Long) = Lyrics.Synced(
        (firstWordMs until 90_000L step 3_400L).mapIndexed { i, s -> line(s, s + 3_000L, "b canta la frase $i") },
        "t",
    )

    private fun metrics(id: String, durMs: Long, bpm: Double, bar: (Long) -> BarFeature): AudioMetrics {
        val barMs = (240_000.0 / bpm).toLong()
        val bars = (0L until durMs step barMs).map { t -> bar(t).copy(startMs = t, endMs = (t + barMs).coerceAtMost(durMs), localBpm = bpm) }
        val beat = (60_000.0 / bpm).toLong()
        return AudioMetrics(
            trackId = id, bpm = bpm, bpmConfidence = 0.95, beatPhaseMs = 0L, downbeatPhaseMs = 0L,
            rmsDb = -11.5, integratedLufs = -11.5, keyName = "A min", camelot = "8A", keyConfidence = 0.8,
            beatStrength = 0.70, firstSoundMs = 300L, lastSoundMs = bars.last { it.drumEnergy >= 0.4 }.endMs,
            outroStartMs = durMs - 6_000L, durationMs = durMs, beatGrid = (0L until durMs step beat).toList(), analyzedMs = durMs,
            bars = bars,
        )
    }

    private fun loud(drum: Double = 0.63) = BarFeature(0L, 0L, lufs = -10.8, lowRms = 0.42, midRms = 0.30, highRms = 0.18,
        kickSteady = 0.66, drumEnergy = drum, harshness = 0.12, vocalRatio = 0.25, kickOnBeat = 0.66)

    // A: batería hasta 210 s; después, cola casi muda.
    private val audioA = metrics("a", 216_900L, 76.0) { t -> if (t < 210_000L) loud() else loud(0.25).copy(lufs = -45.0, kickOnBeat = 0.05) }

    // B: intro tranquila (−25 LUFS, poca batería) hasta 14,4 s, después la base entera.
    private val audioB = metrics("b", 201_000L, 68.0) { t -> if (t < 14_000L) loud(0.24).copy(lufs = -25.0, kickOnBeat = 0.15) else loud() }

    private fun plan(mode: DjMode, lyricsB: Lyrics.Synced?) = DjBridgePlanner.plan(
        outgoingDurationMs = 216_900L, incomingDurationMs = 201_000L, configuredFadeMs = if (mode == DjMode.Club) 14_000L else 10_000L,
        outgoingAudio = audioA, incomingAudio = audioB, outgoingLyrics = lyricsA, incomingLyrics = lyricsB,
        djMode = mode, isDjSession = true, incomingFromStart = false,
        // Con un vinilo reciente, el corte al acabar la frase cede al «Enlace al final» (`EchoCutReplacementTest`): el mismo
        // camino que la canción real, donde todas las mezclas pisaban el estribillo de A.
        recentStyles = listOf(DjBridgeStyle.SmartFade, DjBridgeStyle.BrakeCut, DjBridgeStyle.SmartFade),
    )

    private fun sungIn(lyrics: Lyrics.Synced, from: Long, to: Long): Long = lyrics.lines.sumOf { l ->
        l.words.sumOf { w -> (minOf(w.end, to) - maxOf(w.start, from)).coerceAtLeast(0L) }
    }

    @Test
    fun bIntroRunsUnderTheLastPhraseOfAAndItsFirstWordLandsWhenAEndsIt() {
        val b = lyricsB(14_300L)
        val spec = plan(DjMode.Normal, b)
        assertEquals("A ${spec.cueOutStartMs}–${spec.cueOutEndMs} B ${spec.entryInMs} · ${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.SmartFade, spec.style)
        assertTrue(spec.phraseHandoff)
        // A se va al acabar su último bloque largo (198,6 s), no tras las coletillas ni con la batería ya ida.
        val lastChorusWord = lyricsA.lines.flatMap { it.words }.filter { it.end <= 199_000L }.maxOf { it.end }
        assertEquals(lastChorusWord.toDouble(), spec.cueOutEndMs.toDouble(), 700.0)
        // B entra por su intro y su primera palabra llega al cerrar A: ni antes (dos voces) ni mucho después (hueco).
        assertEquals(14_300.0, (spec.entryInMs + spec.transitionDurationMs).toDouble(), 250.0)
        assertEquals(0L, sungIn(b, spec.entryInMs, spec.entryInMs + spec.transitionDurationMs - 250L))
        assertTrue("cruce de ${spec.transitionDurationMs} ms", spec.transitionDurationMs in 4_000L..8_000L)
        // Mientras dura, A conserva su batería.
        assertTrue(audioA.bars.filter { it.endMs > spec.cueOutStartMs && it.startMs < spec.cueOutEndMs }.all { it.drumEnergy >= 0.4 })
        // Y el reproductor lo deja arrancar (en el PC y en Android se vuelve a mirar el estribillo al empezar).
        val sectionsA = SongSections.of(lyricsA.lines)
        assertTrue(ChorusSafety.allows(spec, sectionsA, SongSections.of(b.lines)))
        val plan = DjTransitionPlan(style = DjTransitionStyle.SmoothEqualPower, fadeDurationMs = spec.transitionDurationMs, outgoingFadeStartMs = spec.cueOutStartMs,
            incomingStartMs = spec.entryInMs, bridgeSpec = spec)
        assertTrue(ChorusSafety.allowsLive(plan, spec.cueOutStartMs, 1.0, sectionsA))
    }

    @Test
    fun withoutAnInstrumentalIntroInBThereIsNoHandoff() {
        // B canta desde el segundo 0,7: no hay intro que meter bajo A.
        val spec = plan(DjMode.Normal, lyricsB(700L))
        assertFalse("${spec.style} · ${spec.reason}", spec.phraseHandoff)
    }

    @Test
    fun withoutLyricsOfBItDoesNotGuessWhereItsVoiceStarts() {
        val spec = plan(DjMode.Normal, null)
        assertFalse(spec.phraseHandoff)
    }

    @Test
    fun clubIsUntouched() {
        val spec = plan(DjMode.Club, lyricsB(14_300L))
        assertFalse(spec.phraseHandoff)
        assertNotEquals(DjBridgeStyle.SmartFade, spec.style)
    }

    /**
     * Render: A sigue con su base entera (graves incluidos) mientras acaba la frase y B sube debajo. Con el fundido de
     * siempre, a tempos lejanos A perdía los graves a mitad del cruce y la intro tenue de B no los suplía: en el banco
     * (bloodline → Without Me) quedaban ~5 s con los graves 23–33 dB y el nivel 8–14 dB por debajo; en el montaje ganador
     * la bajada dura ~2 s.
     */
    @Test
    fun aKeepsItsBassWhileItClosesThePhrase() {
        val sr = 48_000
        val originA = 180_000L
        val originB = 0L
        // A: 60 Hz (bombo y bajo) constante. B: intro tenue de 1 kHz (sin graves).
        val a = FloatArray(sr * 24 * 2) { i -> 0.4f * kotlin.math.sin(2.0 * Math.PI * 60.0 * (i / 2) / sr).toFloat() }
        val b = FloatArray(sr * 24 * 2) { i -> 0.08f * kotlin.math.sin(2.0 * Math.PI * 1_000.0 * (i / 2) / sr).toFloat() }
        val spec = DjBridgeSpec(
            style = DjBridgeStyle.SmartFade, preRollStartMs = 184_660L, cueOutStartMs = 190_660L, cueOutEndMs = 198_660L,
            entryInMs = 6_300L, dryBResumeMs = 21_300L, preRollMs = 6_000L, postRollMs = 7_000L, transitionDurationMs = 8_000L,
            bpmA = 76.0, bpmB = 68.0, beatAligned = false, allowOutroChorusOverlap = true,
        )
        assertTrue(spec.phraseHandoff)
        val bridge = DjBridgeRenderer.renderSliceBridge(spec, a, originA, b, originB, sampleRate = sr)
        fun rms(fromMs: Long, toMs: Long): Double {
            val f0 = ((bridge.preRollMs + fromMs) * sr / 1000).toInt()
            val f1 = ((bridge.preRollMs + toMs) * sr / 1000).toInt()
            var sum = 0.0
            for (f in f0 until f1) sum += bridge.stereoPcm[f * 2].toDouble().let { it * it }
            return kotlin.math.sqrt(sum / (f1 - f0))
        }
        val dry = rms(-2_000L, -1_000L)
        // A la mitad del cruce A conserva casi todos sus graves; aún suena en el último cuarto.
        assertTrue("graves de A a mitad del cruce: ${rms(3_600L, 4_400L) / dry}", rms(3_600L, 4_400L) >= 0.7 * dry)
        assertTrue("A en el último cuarto: ${rms(6_000L, 6_600L) / dry}", rms(6_000L, 6_600L) >= 0.15 * dry)
    }

    @Test
    fun adLibsAreNotTheLastPhrase() {
        assertTrue(DjBridgePlanner.isFiller(line(0L, 3_000L, "Yeah - eh - eh , yeah")))
        assertTrue(DjBridgePlanner.isFiller(line(0L, 1_000L, "Woo")))
        assertFalse(DjBridgePlanner.isFiller(line(0L, 3_000L, "But you gon' have to let this go , yeah")))
        assertFalse(DjBridgePlanner.isFiller(line(0L, 3_000L, "'Cause baby , so am I")))
    }

    @Test
    fun theLiveChorusCheckStillHoldsForOtherPlans() {
        val sectionsA = SongSections.of(lyricsA.lines)
        // Un mashup que también puede pisar el estribillo final (rescate del outro) sigue con la comprobación de siempre.
        val spec = DjBridgeSpec(style = DjBridgeStyle.ClubMashup, preRollStartMs = 184_000L, cueOutStartMs = 191_000L, cueOutEndMs = 198_600L,
            entryInMs = 6_300L, dryBResumeMs = 13_900L, transitionDurationMs = 7_600L, allowOutroChorusOverlap = true)
        val plan = DjTransitionPlan(style = DjTransitionStyle.SmoothEqualPower, fadeDurationMs = 7_600L, outgoingFadeStartMs = 191_000L,
            incomingStartMs = 6_300L, bridgeSpec = spec)
        assertFalse(spec.phraseHandoff)
        assertFalse(ChorusSafety.allowsLive(plan, 191_000L, 1.0, sectionsA))
    }

    @Test
    fun finalBackingVocalsCanRingOutOverBWhenTheDrumsStop() {
        val words = line(173_820, 175_480, "this is who I am").copy(end = 184_290)
        val a = metrics("tail", 183_030L, 130.0) { t ->
            if (t < 178_000) loud() else loud(0.18).copy(lufs = if (t < 180_000) -19.0 else -51.0)
        }
        val refrain = words.copy(bg = line(175_480L, 181_600L, "echo echo echo").words)
        val end = DjBridgePlanner.fadingRefrainEnd(a, Lyrics.Synced(listOf(refrain), "test"), 183_030L)
        assertEquals(a.bars.last { it.drumEnergy > 0.4 }.endMs, end)
        assertEquals(null, DjBridgePlanner.fadingRefrainEnd(a, Lyrics.Synced(listOf(refrain.copy(end = 175_480)), "test"), 183_030L))
        assertEquals(null, DjBridgePlanner.fadingRefrainEnd(a.copy(analyzedMs = 120_000L), Lyrics.Synced(listOf(refrain), "test"), 183_030L))
        assertEquals(null, DjBridgePlanner.fadingRefrainEnd(a, Lyrics.Synced(listOf(refrain.copy(words = line(174_000, 182_800, "still singing at the end").words)), "test"), 183_030L))
    }
}
