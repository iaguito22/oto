package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.Word
import io.github.iaguito22.oto.dj.stems.StemTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin

/**
 * Cuadres con stems: mientras suenan las dos bases nunca cantan A y B a la vez (Iago, 11/12: «las voces lo fastidian
 * todo»). Voz de A = tono de 700 Hz, voz de B = tono de 1 900 Hz, bases sin nada en esas frecuencias; se mide cada tono
 * en bloques de 40 ms dentro del cruce.
 */
class VocalHandoffTest {
    private val sr = 48_000
    private val voiceAHz = 700.0
    private val voiceBHz = 1_900.0

    private fun track(
        seconds: Double,
        bpm: Double,
        rootHz: Double,
        voiceHz: Double,
        phraseGapEveryBeats: Int = 0,
        gapPhase: Int = 0,
    ): Pair<FloatArray, SeparatedStems> {
        val frames = (seconds * sr).toInt()
        val mix = FloatArray(frames * 2)
        val voc = FloatArray(frames * 2)
        val inst = FloatArray(frames * 2)
        val beat = (60.0 / bpm * sr).toInt()
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val inBeat = f % beat
            val kick = exp(-inBeat.toDouble() / (0.045 * sr)) * sin(2.0 * PI * 54.0 * inBeat / sr) * 0.4
            val pad = sin(2.0 * PI * rootHz * t) * 0.16
            // Voz continua; con huecos, calla 1 pulso de cada [phraseGapEveryBeats] (final de frase).
            val singing = phraseGapEveryBeats <= 0 || (f / beat + gapPhase) % phraseGapEveryBeats != phraseGapEveryBeats - 1
            val v = if (singing) sin(2.0 * PI * voiceHz * t) * 0.16 else 0.0
            val i = kick + pad
            inst[f * 2] = i.toFloat(); inst[f * 2 + 1] = i.toFloat()
            voc[f * 2] = v.toFloat(); voc[f * 2 + 1] = v.toFloat()
            mix[f * 2] = (i + v).toFloat(); mix[f * 2 + 1] = (i + v).toFloat()
        }
        return mix to SeparatedStems(voc, inst, sr)
    }

    /** Energía (dB) del tono [hz] en bloques de 40 ms de [pcm] (Goertzel sobre el canal medio). */
    private fun toneDb(pcm: FloatArray, from: Int, to: Int, hz: Double): DoubleArray {
        val block = (0.040 * sr).toInt()
        val n = (to - from) / block
        val coeff = 2.0 * cos(2.0 * PI * hz / sr)
        return DoubleArray(n) { b ->
            var s1 = 0.0
            var s2 = 0.0
            for (k in 0 until block) {
                val f = from + b * block + k
                val x = 0.5 * (pcm[f * 2] + pcm[f * 2 + 1])
                val s0 = x + coeff * s1 - s2
                s2 = s1; s1 = s0
            }
            val power = s1 * s1 + s2 * s2 - coeff * s1 * s2
            10.0 * log10(power / block + 1e-12)
        }
    }

    private data class Overlap(val both: Int, val aBlocks: Int, val bBlocks: Int)

    private fun overlap(spec: DjBridgeSpec, gapsA: Int = 0, gapsB: Int = 0): Overlap {
        val (mixA, stA) = track(40.0, spec.bpmA, 110.0, voiceAHz, gapsA)
        val (mixB, stB) = track(40.0, spec.bpmB, 82.0, voiceBHz, gapsB)
        val r = DjBridgeRenderer.renderSliceBridge(
            spec, mixA, ORIGIN_A, mixB, ORIGIN_B, stemsA = stA, stemsB = stB,
        )
        val from = r.preRollFrames
        val to = r.preRollFrames + (spec.transitionDurationMs * sr / 1000L).toInt()
        val a = toneDb(r.stereoPcm, from, to, voiceAHz)
        val b = toneDb(r.stereoPcm, from, to, voiceBHz)
        val aMax = a.max()
        val bMax = b.max()
        // «Canta» si su tono está a menos de 26 dB de su máximo en el cruce (5 % de amplitud).
        var both = 0
        var aOn = 0
        var bOn = 0
        for (i in a.indices) {
            val aSings = a[i] > aMax - 26.0
            val bSings = b[i] > bMax - 26.0
            if (aSings) aOn++
            if (bSings) bOn++
            if (aSings && bSings) both++
        }
        return Overlap(both, aOn, bOn)
    }

    private fun spec(style: DjBridgeStyle, role: StemTransitionRole, durMs: Long = 14_000L) = DjBridgeSpec(
        style = style,
        preRollStartMs = ORIGIN_A + 2_000L,
        cueOutStartMs = ORIGIN_A + 8_000L,
        cueOutEndMs = ORIGIN_A + 8_000L + durMs,
        entryInMs = ORIGIN_B + 4_000L,
        transitionDurationMs = durMs,
        dryBResumeMs = ORIGIN_B + 4_000L + durMs + 6_000L,
        preRollMs = 6_000L,
        postRollMs = 4_000L,
        tempoMatchRatio = 1.0,
        outgoingTempoRatio = 1.0,
        bpmA = 124.0,
        bpmB = 124.0,
        bassSwapFrac = 0.24f,
        cutoffStartHz = 65f,
        cutoffEndHz = 2_400f,
        echoDelayMs = 241.9,
        reverbRoom = 0.48f,
        incomingGainMatch = 1f,
        beatAligned = true,
        useStems = role != StemTransitionRole.None,
        stemRole = role,
    )

    private fun assertNoOverlap(name: String, o: Overlap) {
        assertTrue("$name: la voz de A tiene que sonar en el cruce (${o.aBlocks} bloques)", o.aBlocks >= 3)
        assertTrue("$name: la voz de B tiene que entrar en el cruce (${o.bBlocks} bloques)", o.bBlocks >= 3)
        assertEquals("$name: bloques de 40 ms con A y B cantando a la vez", 0, o.both)
    }

    @Test
    fun clubMashupVoiceAOnBNeverSingsWithB() =
        assertNoOverlap("ClubMashup voz A", overlap(spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsAOnB)))

    @Test
    fun clubMashupVoiceBOnANeverSingsWithA() =
        assertNoOverlap("ClubMashup voz B", overlap(spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsBOnA)))

    @Test
    fun vocalCarryoverNeverSingsBoth() {
        assertNoOverlap("Carryover A", overlap(spec(DjBridgeStyle.VocalCarryover, StemTransitionRole.CarryVocalsAOverB, 10_000L)))
        assertNoOverlap("Carryover B", overlap(spec(DjBridgeStyle.VocalCarryover, StemTransitionRole.EntryVocalsBOverA, 10_000L)))
    }

    @Test
    fun beatMatchWithStemsNeverSingsBoth() =
        assertNoOverlap("Cuadre de beats", overlap(spec(DjBridgeStyle.BeatMatchLongMix, StemTransitionRole.None, 16_000L)))

    @Test
    fun handoffWaitsForTheEndOfAPhraseOfA() {
        // A calla 1 pulso de cada 8: el relevo cae en uno de esos huecos (no corta a A a media palabra).
        val o = overlap(spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsAOnB), gapsA = 8)
        assertNoOverlap("ClubMashup con frases", o)
    }

    @Test
    fun cutFallsInsideASilentBeatOfA() {
        val bpm = 124.0
        val (_, stA) = track(14.0, bpm, 110.0, voiceAHz, phraseGapEveryBeats = 8)
        val (_, stB) = track(14.0, bpm, 82.0, voiceBHz)
        val frames = stA.frames
        val h = vocalHandoff(stA.vocals, stB.vocals, frames, sr, 60_000.0 / bpm, 0.66f, 0.82f, 0.90f)
        val quiet = (60_000.0 / bpm * 0.75 / 1000.0 * sr).toInt()
        // El fundido de A acaba donde A deja de cantar (final de frase): calla justo después del corte.
        var loud = 0
        for (f in h.cutFrame until (h.cutFrame + quiet).coerceAtMost(frames)) if (kotlin.math.abs(stA.vocals[f * 2]) > 1e-4f) loud++
        assertEquals("muestras de voz de A justo después del corte (corte en ${h.cutFrame})", 0, loud)
        for (i in 0 until frames) assertEquals(0f, h.a[i] * h.b[i], 0f)
    }

    // Iago, 11/12 (escucha de stems): «¿por qué no haces fade out de la letra de A?», «se os pasa un poco de voz justo
    // antes de que entre la voz de B», «muy brusco cómo entra la voz de B».

    @Test
    fun voiceOfAFadesOutOverAtLeastABeat() {
        val bpm = 124.0
        val beatFrames = 60.0 / bpm * sr
        val (_, stA) = track(14.0, bpm, 110.0, voiceAHz, phraseGapEveryBeats = 8)
        val (_, stB) = track(14.0, bpm, 82.0, voiceBHz, phraseGapEveryBeats = 8, gapPhase = 4)
        for ((lo, nom, hi) in listOf(Triple(0.30f, 0.50f, 0.72f), Triple(0.66f, 0.82f, 0.90f), Triple(0.0f, 0.03f, 0.14f))) {
            val h = vocalHandoff(stA.vocals, stB.vocals, stA.frames, sr, 60_000.0 / bpm, lo, nom, hi)
            // Tramas en pleno fundido (ni entera ni apagada). Si A ya calla en todo el fundido (corte en su hueco de un
            // pulso), lo que cuenta es que acabe antes de su frase siguiente: alargarlo la dejaba entrar a medias (15/12).
            val fading = h.a.count { it > 0f && it < 1f }
            val fadeStart = h.a.indexOfFirst { it < 0.999f }
            val fadeEnd = h.a.indexOfFirst { it <= 0f }
            val silentFade = (fadeStart until fadeEnd).none { kotlin.math.abs(stA.vocals[it * 2]) > 1e-4f }
            val nextPhrase = (fadeEnd until stA.frames).firstOrNull { kotlin.math.abs(stA.vocals[it * 2]) > 1e-4f }
            assertTrue(
                "ventana $lo..$hi: la voz de A se funde en ${"%.2f".format(fading / beatFrames)} pulsos",
                fading >= 0.9 * beatFrames || (silentFade && nextPhrase != null && h.a[nextPhrase] == 0f),
            )
        }
    }

    @Test
    fun voiceOfBStartsAtTheBeginningOfOneOfItsPhrases() {
        // A calla en los pulsos 7 de cada 8 y B en los 3: no hay un hueco común, así que B no puede entrar justo tras
        // el corte de A sin pillarla a mitad de frase. Tiene que esperar a que B empiece una frase.
        val bpm = 124.0
        val beatFrames = (60.0 / bpm * sr).toInt()
        val (_, stA) = track(14.0, bpm, 110.0, voiceAHz, phraseGapEveryBeats = 8)
        val (_, stB) = track(14.0, bpm, 82.0, voiceBHz, phraseGapEveryBeats = 8, gapPhase = 4)
        for ((lo, nom, hi) in listOf(Triple(0.30f, 0.50f, 0.72f), Triple(0.66f, 0.82f, 0.90f))) {
            val h = vocalHandoff(stA.vocals, stB.vocals, stA.frames, sr, 60_000.0 / bpm, lo, nom, hi, gapMs = 60_000.0 / bpm * 0.75)
            val opens = h.b.indices.first { h.b[it] >= 0.05f }
            val singsInOpening = ((opens - beatFrames / 3).coerceAtLeast(0) until opens).count { kotlin.math.abs(stB.vocals[it * 2]) > 1e-4f }
            assertEquals("ventana $lo..$hi: B ya cantaba cuando se abre su voz (muestra $opens)", 0, singsInOpening)
            val firstSung = (opens until stB.frames).first { kotlin.math.abs(stB.vocals[it * 2]) > 1e-4f }
            assertTrue("ventana $lo..$hi: B empieza su frase con la voz al ${h.b[firstSung]}", h.b[firstSung] >= 0.95f)
        }
    }

    // Segunda escucha (11/12, relevo nuevo): «que la letra de B entre al principio de un verso», «el calling a bad romance
    // se corta, hay sitio», «la voz de B puede entrar antes, no hay letra de A antes pegada».

    /** Voz estéreo de [seconds] s: tono [hz] solo dentro de [lines] (segundos). */
    private fun voice(seconds: Double, hz: Double, lines: List<ClosedFloatingPointRange<Double>>): FloatArray {
        val frames = (seconds * sr).toInt()
        val out = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            if (lines.any { t in it }) {
                val v = (sin(2.0 * PI * hz * t) * 0.16).toFloat()
                out[f * 2] = v; out[f * 2 + 1] = v
            }
        }
        return out
    }

    private fun frames(lines: List<ClosedFloatingPointRange<Double>>) =
        lines.map { (it.start * sr).toInt()..(it.endInclusive * sr).toInt() }

    @Test
    fun finishSustainedSyllableBeforeTheNextLine() {
        val linesA = listOf(0.0..3.0, 3.4..7.3, 7.42..10.0)
        val linesB = listOf(9.0..11.8)
        val h = vocalHandoff(
            voice(12.0, voiceAHz, linesA), voice(12.0, voiceBHz, linesB), 12 * sr, sr,
            670.0, 0.30f, 0.50f, 0.72f,
            cues = VocalCues(frames(linesA), frames(linesB), intArrayOf()),
            cutCost = { if (it == (7.16 * sr).toInt()) 0.0 else 10.0 },
        )
        assertTrue("Conservar la última sílaba", h.a[(7.28 * sr).toInt()] > 0.95f)
        assertEquals(0f, h.a[(7.42 * sr).toInt()], 0.001f)
    }

    @Test
    fun shortRelayLetsACompleteTheLineBeforeBStarts() {
        val linesA = listOf(0.2..2.0, 2.3..5.0)
        val linesB = listOf(5.24..5.49)
        val a = voice(5.5, voiceAHz, linesA)
        val b = voice(5.5, voiceBHz, linesB)
        val cues = VocalCues(frames(linesA), frames(linesB), intArrayOf())
        val h = vocalHandoff(a, b, (5.5 * sr).toInt(), sr, 500.0, 0.30f, 0.50f, 0.72f, cues = cues)
        assertTrue("A termina su frase", h.a[(4.96 * sr).toInt()] > 0.90f)
        assertTrue("B entra entera", h.b[(5.25 * sr).toInt()] > 0.90f)
    }

    @Test
    fun voiceOfBOpensAtAVerseStartWhenTheLyricsSayWhere() {
        // B canta versos de 2,4 s con respiraciones de 0,12 s (la envolvente no distingue estrofas); la letra dice que
        // a los 10 s empieza estrofa. A acaba su último verso a los 7,9 s.
        val linesA = listOf(0.5..4.0, 4.3..7.9)
        val linesB = listOf(0.0..2.38, 2.5..4.88, 5.0..7.38, 7.5..8.63, 8.75..9.88, 10.0..12.38, 12.5..13.9)
        val a = voice(14.0, voiceAHz, linesA)
        val b = voice(14.0, voiceBHz, linesB)
        val cues = VocalCues(frames(linesA), frames(linesB), intArrayOf(0, 10 * sr))
        val h = vocalHandoff(a, b, 14 * sr, sr, 60_000.0 / 124.0, 0.30f, 0.50f, 0.72f, cues = cues)
        val opens = h.b.indices.first { h.b[it] >= 0.05f } / sr.toDouble()
        assertTrue("B se abre a los ${"%.2f".format(opens)} s, no al empezar la estrofa (10 s)", opens in 9.7..10.0)
    }

    @Test
    fun lyricsThatRunLateAreLinedUpWithTheVoice() {
        // Lo mismo, pero la letra va 0,6 s tarde (de otra versión del audio): se cuadra con la voz separada.
        val late = 0.6
        val linesA = listOf(0.5..4.0, 4.3..7.9)
        val linesB = listOf(0.0..2.38, 2.5..4.88, 5.0..7.38, 7.5..8.63, 8.75..9.88, 10.0..12.38, 12.5..13.9)
        val a = voice(14.0, voiceAHz, linesA)
        val b = voice(14.0, voiceBHz, linesB)
        val lateB = linesB.map { (it.start + late)..(it.endInclusive + late) }
        val cues = VocalCues(frames(linesA), frames(lateB), intArrayOf((late * sr).toInt(), ((10 + late) * sr).toInt()))
        val h = vocalHandoff(a, b, 14 * sr, sr, 60_000.0 / 124.0, 0.30f, 0.50f, 0.72f, cues = cues)
        val opens = h.b.indices.first { h.b[it] >= 0.05f } / sr.toDouble()
        assertTrue("B se abre a los ${"%.2f".format(opens)} s, no al empezar la estrofa (10 s)", opens in 9.7..10.0)
    }

    @Test
    fun lyricsThatDoNotMatchTheVoiceAreIgnored() {
        // Letra que no se parece a la voz de B (otra canción): el relevo decide como si no hubiera letra.
        val linesA = listOf(0.5..4.0, 4.3..7.9)
        val linesB = listOf(0.0..2.38, 2.5..4.88, 5.0..7.38, 7.5..8.63, 8.75..9.88, 10.0..12.38, 12.5..13.9)
        val a = voice(14.0, voiceAHz, linesA)
        val b = voice(14.0, voiceBHz, linesB)
        val wrong = listOf(1.0..1.6, 3.1..6.2, 8.0..8.3, 11.0..11.6)
        val cues = VocalCues(frames(linesA), frames(wrong), intArrayOf((3.1 * sr).toInt(), (11.0 * sr).toInt()))
        val beatMs = 60_000.0 / 124.0
        val with = vocalHandoff(a, b, 14 * sr, sr, beatMs, 0.30f, 0.50f, 0.72f, cues = cues)
        val without = vocalHandoff(a, b, 14 * sr, sr, beatMs, 0.30f, 0.50f, 0.72f,
            cues = VocalCues(frames(linesA), emptyList(), IntArray(0)))
        assertEquals("apertura de B", without.bStartFrame, with.bStartFrame)
        assertEquals("corte de A", without.cutFrame, with.cutFrame)
    }

    @Test
    fun voiceOfBDoesNotWaitMoreThanTwoBarsForAVerse() {
        // Mashup con la voz de B encima (Ditto → ETA, 11/12): A calla a los 0,4 s y B canta sin respirar hasta los 9,9 s.
        // Esperar a su siguiente verso la dejaba 10 s muda en un estilo que es su voz: como mucho 2 compases y, si no
        // hay verso, entra con un fundido.
        val bpm = 134.0
        val beatMs = 60_000.0 / bpm
        val a = voice(13.0, voiceAHz, listOf(0.0..0.4))
        val b = voice(13.0, voiceBHz, listOf(0.3..9.9, 10.2..13.0))
        val h = vocalHandoff(a, b, 13 * sr, sr, beatMs, 0.0f, 0.03f, 0.14f)
        val opens = h.b.indices.first { h.b[it] >= 0.05f } / sr.toDouble()
        val latest = h.cutFrame / sr.toDouble() + (1.25 + 8.0) * beatMs / 1000.0 + 0.1
        assertTrue("B se abre a los ${"%.2f".format(opens)} s (corte ${h.cutFrame / sr.toDouble()} s)", opens <= latest)
    }

    @Test
    fun aFewLyricLinesAreNotMovedToFitTheVoice() {
        // Con dos versos en el cruce, cualquier desplazamiento «encaja»: o la letra cuadra tal cual o no se usa.
        val voiceLines = listOf(0.5..2.0, 3.5..5.0)
        val env = voiceEnvelope(voice(6.0, voiceAHz, voiceLines), 6 * sr, sr)
        val late = frames(voiceLines.map { (it.start + 1.0)..(it.endInclusive + 1.0) })
        assertEquals(null, lyricShiftFrames(late, env, env.max(), (0.020 * sr).toInt(), sr))
        assertEquals(0, lyricShiftFrames(frames(voiceLines), env, env.max(), (0.020 * sr).toInt(), sr))
        // Con más versos sí se cuadra.
        val many = listOf(0.3..1.4, 1.7..2.9, 3.2..4.3, 4.6..5.7)
        val envMany = voiceEnvelope(voice(6.0, voiceAHz, many), 6 * sr, sr)
        val shifted = lyricShiftFrames(frames(many.map { (it.start + 0.4)..(it.endInclusive + 0.4) }), envMany, envMany.max(), (0.020 * sr).toInt(), sr)
        assertTrue("desfase $shifted", shifted != null && kotlin.math.abs(shifted + (0.4 * sr).toInt()) <= (0.02 * sr).toInt())
    }

    @Test
    fun voiceOfAFinishesItsLineEvenIfItsVoiceNeverPauses() {
        // La voz de A no calla nunca (eco, coros), pero la letra dice que sus versos acaban a los 5,5 y 9,6 s.
        val linesA = listOf(0.5..5.5, 5.8..9.6, 9.9..13.0)
        val a = voice(14.0, voiceAHz, listOf(0.0..14.0))
        val b = voice(14.0, voiceBHz, emptyList())
        val cues = VocalCues(frames(linesA), emptyList(), IntArray(0))
        val h = vocalHandoff(a, b, 14 * sr, sr, 60_000.0 / 124.0, 0.30f, 0.50f, 0.72f, cues = cues)
        val cut = h.cutFrame / sr.toDouble()
        val inside = linesA.firstOrNull { cut > it.start + 0.15 && cut < it.endInclusive + 0.06 }
        assertTrue("el corte de A (${"%.2f".format(cut)} s) cae dentro del verso $inside", inside == null)
    }

    @Test
    fun voiceOfBComesInEarlierWhenANoLongerSings() {
        // Mashup con la voz de A encima (corte previsto hacia el 82 % del cruce), pero A deja de cantar a los 5 s y B
        // empieza estrofa a los 6,5 s: B no tiene por qué esperar.
        val linesA = listOf(0.5..5.0)
        val linesB = listOf(6.5..8.9, 9.0..11.4, 11.5..13.9)
        val a = voice(14.0, voiceAHz, linesA)
        val b = voice(14.0, voiceBHz, linesB)
        for (cues in listOf(null, VocalCues(frames(linesA), frames(linesB), intArrayOf((6.5 * sr).toInt())))) {
            val h = vocalHandoff(a, b, 14 * sr, sr, 60_000.0 / 124.0, 0.66f, 0.82f, 0.90f, gapMs = 60_000.0 / 124.0 * 0.75, cues = cues)
            val label = if (cues == null) "sin letra" else "con letra"
            val atVerse = (6.5 * sr).toInt()
            assertTrue("$label: B está al ${h.b[atVerse]} cuando empieza su estrofa (6,5 s); A ya no cantaba", h.b[atVerse] >= 0.95f)
            assertTrue("$label: el corte de A (${h.cutFrame / sr.toDouble()} s) antes de que acabe su verso", h.cutFrame >= 5 * sr)
        }
    }

    // Escucha del 12/12: «corta la letra» (What I've Done → OVER MY HEAD en DJ normal, Payphone → How Long en Club). La
    // voz separada de A no calla entre versos (coros, reverb) y la letra se descartaba por no parecerse a ella: el corte
    // caía en el primer hueco corto de la voz, a mitad de verso.

    /**
     * Voz de A con palabras: dentro de [lines], 0,45 s a 0,16 y 0,15 s a 0,05; fuera, coros a [between]; casi nada en
     * [dips] (una respiración).
     */
    private fun wordyVoice(
        seconds: Double,
        lines: List<ClosedFloatingPointRange<Double>>,
        between: Double,
        dips: List<ClosedFloatingPointRange<Double>> = emptyList(),
    ): FloatArray {
        val frames = (seconds * sr).toInt()
        val out = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val line = lines.firstOrNull { t in it }
            val level = when {
                dips.any { t in it } -> 0.005
                line != null -> if ((t - line.start) % 0.6 < 0.45) 0.16 else 0.05
                else -> between
            }
            val v = (sin(2.0 * PI * voiceAHz * t) * level).toFloat()
            out[f * 2] = v; out[f * 2 + 1] = v
        }
        return out
    }

    @Test
    fun voiceOfANeverStopsHalfwayThroughALineThatRunsPastTheMix() {
        // What I've Done → OVER MY HEAD (DJ normal, 16 s a 120 BPM, corte previsto hacia el 82 %): «What I've done» acaba
        // a los 8,34 s y «Forgiving what I've done» va de 8,37 s hasta después del cruce. A respira a los 11,7 s, a mitad
        // de ese verso: ahí cortaba. Mejor acabar con el verso anterior, sin que se cuele el principio del siguiente.
        val linesA = listOf(1.86..8.34, 8.37..16.7)
        val a = wordyVoice(16.0, linesA, between = 0.10, dips = listOf(11.7..11.95))
        val cues = VocalCues(frames(linesA), emptyList(), IntArray(0))
        val h = vocalHandoff(a, FloatArray(0), 16 * sr, sr, 500.0, 0.66f, 0.82f, 0.90f, cues = cues)
        val cut = h.cutFrame / sr.toDouble()
        val inside = linesA.firstOrNull { cut > it.start + 0.15 && cut < it.endInclusive + 0.06 }
        assertTrue("el corte de A (${"%.2f".format(cut)} s) cae dentro del verso $inside", inside == null)
        fun aAt(s: Double) = h.a[(s * sr).toInt()]
        // Entre los dos versos hay 30 ms y coros: su última palabra se funde en 0,6 pulsos (con 110 ms sonaba brusco, 8785).
        assertTrue("A no acaba el primer verso: ${aAt(8.0)} a los 8,0 s (corte ${"%.2f".format(cut)} s)", aAt(8.0) >= 0.99f)
        assertTrue("se cuela el segundo verso de A: ${aAt(8.5)} a los 8,5 s (corte ${"%.2f".format(cut)} s)", aAt(8.5) <= 0.02f)
        // Con un coste propio del bucle que premia cortar al principio (lo que esperan los golpes de B), A sigue acabando el
        // primer verso: perderlo entero cuesta más (render del 12/12: el bucle cortaba a los 1,4 s, antes de su primer verso).
        val looped = vocalHandoff(a, FloatArray(0), 16 * sr, sr, 500.0, 0.66f, 0.82f, 0.90f, cues = cues,
            cutCost = { c -> if (c < 2 * sr) 0.0 else 0.45 })
        assertTrue("con el coste del bucle, A corta a los ${"%.2f".format(looped.cutFrame / sr.toDouble())} s", looped.cutFrame >= 8 * sr)
    }

    // Escucha 8785 (12/12): «A sale muy brusca la letra y la de B entra muy brusca» (Goosebumps → Hate You), «salida de la
    // letra de A muy brusca» (NEVER GOING BACK → Toxic), «corta la letra» (Hot N Cold → Choose Your Fighter). Medido en sus
    // renders: el verso siguiente de A empezaba 10–80 ms después del corte, así que A se iba en 60–80 ms (y, si empezaba
    // antes de que acabase el fundido, se colaba su arranque); y B se abría en 40 ms con su voz separada ya sonando.

    /** Lleva el corte de A a [at] s (lo que decidió el relevo en el render real), para probar qué hace su fundido ahí. */
    // Versos contiguos sin silencios para alinear la letra. A a?n canta tras el primer valle.
    private fun unalignedHandoff(rebound: Boolean = false, floor: Double = 3.8, overlap: Boolean = false): VocalHandoff {
        val n = 6 * sr
        val a = FloatArray(n * 2) { i ->
            val t = (i / 2).toDouble() / sr
            val level = when {
                t < 0.6 -> 0.12
                t < 2.96 -> 0.6
                t < 3.02 -> 0.05
                rebound -> 1.0
                t < 3.16 -> 0.18
                else -> 0.8
            }
            (level * sin(2 * PI * voiceAHz * t)).toFloat()
        }
        val lines = frames(listOf(-2.0..3.0, (if (overlap) 1.6 else 3.0)..8.0))
        return vocalHandoff(a, FloatArray(n * 2), n, sr, 500.0, 0.15f, 0.25f, 0.55f,
            cues = VocalCues(lines, emptyList(), intArrayOf()), cutCost = cutAt(1.5),
            bNotBefore = (floor * sr).toInt())
    }

    @Test
    fun unalignedLineCanFinishWhenTheVoiceConfirmsItsEnd() {
        val h = unalignedHandoff()
        assertTrue("La última palabra de A debe llegar entera", h.a[(2.6 * sr).toInt()] > 0.99f)
        assertEquals(0f, h.a[3 * sr], 0f)
        assertTrue(h.bStartFrame > 3 * sr)
    }

    @Test
    fun unalignedLineNeverOverridesAnAttackAnOverlapOrTheIncomingVoice() {
        for (h in listOf(unalignedHandoff(rebound = true), unalignedHandoff(overlap = true), unalignedHandoff(floor = 2.3))) {
            assertEquals(0f, h.a[(2.2 * sr).toInt()], 0f)
        }
    }

    private fun cutAt(at: Double): (Int) -> Double = { c -> if (kotlin.math.abs(c - at * sr) <= 0.011 * sr) 0.0 else 50.0 }

    @Test
    fun voiceOfAKeepsItsLineWhenTheLyricsCannotBeCheckedAgainstTheVoice() {
        // I Run → Solitude y The Things I Do For Love → Gabriela (ronda 51, «corta la letra»): la voz separada de A no calla
        // entre versos (legato, reverb), así que la letra no se puede contrastar y se descartaba; el corte caía a mitad de
        // verso (11,62 s dentro de 11,52–12,36; 22,24 dentro de 20,90–23,85). Sin contraste, la letra sigue pesando.
        val seconds = 14.0
        val n = (seconds * sr).toInt()
        val a = FloatArray(n * 2) { i ->
            val t = (i / 2).toDouble() / sr
            ((if ((t % 0.38) < 0.30) 0.16 else 0.004) * sin(2 * PI * voiceAHz * t)).toFloat()
        }
        val linesA = listOf(0.0..3.0, 3.4..6.0, 6.4..9.4, 9.8..12.2, 12.5..14.0)
        val h = vocalHandoff(a, FloatArray(0), n, sr, 500.0, 0.66f, 0.82f, 0.90f,
            cues = VocalCues(frames(linesA), emptyList(), IntArray(0)))
        val cut = h.cutFrame / sr.toDouble()
        val inside = linesA.firstOrNull { cut > it.start + 0.15 && cut < it.endInclusive - 0.15 }
        assertTrue("el corte de A (${"%.2f".format(cut)} s) cae dentro del verso $inside", inside == null)
    }

    @Test
    fun voiceOfBNeverOpensOverTheTailOfItsPreviousWord() {
        // Everybody Dies → Cold (ronda 49, «corta una palabra»): la voz de B subía desde lo último que cantaba de verdad
        // (a 0,35 de su máximo), encima de la cola de esa palabra (0,25 de su máximo, 60 ms); se oía su final a medias.
        val seconds = 10.0
        val n = (seconds * sr).toInt()
        fun voice(hz: Double, level: (Double) -> Double) = FloatArray(n * 2) { i ->
            val t = (i / 2).toDouble() / sr
            (level(t) * sin(2 * PI * hz * t)).toFloat()
        }
        val a = voice(voiceAHz) { t -> if (t < 3.0) 0.6 else 0.0 }
        val b = voice(voiceBHz) { t ->
            when {
                t in 3.0..4.3 -> 0.6
                t in 4.3..4.42 -> 0.15
                t >= 4.6 -> 0.6
                else -> 0.0
            }
        }
        val linesB = listOf(3.0..4.3, 4.6..9.0)
        val h = vocalHandoff(a, b, n, sr, 500.0, 0.0f, 0.03f, 0.14f, cutCost = cutAt(3.0),
            cues = VocalCues(emptyList(), frames(linesB), IntArray(0)))
        val tail = (4.3 * sr).toInt() until (4.42 * sr).toInt()
        assertTrue("B abre en ${"%.2f".format(h.bStartFrame / sr.toDouble())} s", h.bStartFrame in (4.0 * sr).toInt()..(4.6 * sr).toInt())
        assertEquals("voz de B en la cola de su palabra anterior", 0f, tail.maxOf { h.b[it] }, 0f)
        assertEquals("voz de B en su verso de los 4,6 s", 1f, h.b[(4.62 * sr).toInt()], 0f)
    }

    @Test
    fun voiceOfAWithoutLyricsStopsInAGapBetweenWordsNotHalfwayThroughOne() {
        // 512 → Una Nota (ronda 50, mashup con la voz de B; «corta una palabra», «voz de A brusca»): sin letra de A que
        // valga, A canta seguido con huecos de 80–200 ms entre palabras y su fundido (0,77–1,38 s) cruzaba dos palabras.
        // Sin letra, el fundido acaba en el primer hueco entre palabras tras el corte: ninguna palabra empieza a medias.
        val beatMs = 600.0
        val seconds = 14.0
        val onsets = generateSequence(0.0) { it + 0.38 }.takeWhile { it < seconds }.toList()
        val a = FloatArray((seconds * sr).toInt() * 2) { i ->
            val t = (i / 2).toDouble() / sr
            val inWord = (t % 0.38) < 0.30
            ((if (inWord) 0.16 else 0.004) * sin(2 * PI * voiceAHz * t)).toFloat()
        }
        for (cutS in listOf(0.70, 1.20, 1.31)) {
            val h = vocalHandoff(a, FloatArray(0), (seconds * sr).toInt(), sr, beatMs, 0.0f, 0.03f, 0.14f,
                cutCost = cutAt(cutS))
            val fadeStart = h.a.indexOfFirst { it < 0.999f } / sr.toDouble()
            for (w in onsets.filter { it > fadeStart }) {
                assertEquals("corte a los $cutS s: palabra de A a los ${"%.2f".format(w)} s", 0f, h.a[(w * sr).toInt() + sr / 100], 0.02f)
            }
            val fading = h.a.count { it > 0f && it < 1f } / sr.toDouble()
            assertTrue("corte a los $cutS s: A se va en ${"%.0f".format(fading * 1000)} ms", fading >= 0.10)
        }
    }

    @Test
    fun voiceOfANeverStopsInAFlashWhenItsNextLineStartsRightAfterTheCut() {
        // NEVER GOING BACK → Toxic: «… my line» acaba a los 22,01 s, el verso siguiente empieza a los 22,39 s y el corte
        // cayó a los 22,38 s: A se iba en 60 ms y se colaba el arranque de ese verso.
        val beatMs = 545.0
        val linesA = listOf(19.19..22.01, 22.39..29.0)
        val a = wordyVoice(28.0, linesA, between = 0.10)
        val cues = VocalCues(frames(linesA), emptyList(), IntArray(0))
        val h = vocalHandoff(a, FloatArray(0), 28 * sr, sr, beatMs, 0.66f, 0.82f, 0.90f, cues = cues, cutCost = cutAt(22.38))
        assertEquals("el corte forzado", 22.38, h.cutFrame / sr.toDouble(), 0.03)
        val fading = h.a.count { it > 0f && it < 1f } / sr.toDouble()
        assertTrue("A se va en ${"%.0f".format(fading * 1000)} ms", fading >= 0.6 * beatMs / 1000.0 - 0.01)
        assertEquals("A al empezar su verso de los 22,39 s", 0f, h.a[(22.39 * sr).toInt()], 0f)
        assertTrue("A acaba su verso de los 22,01 s (${h.a[(21.9 * sr).toInt()]})", h.a[(21.9 * sr).toInt()] >= 0.9f)
    }

    @Test
    fun voiceOfAFadesOutBeforeALineThatStartedJustBeforeTheCut() {
        // Hot N Cold → Choose Your Fighter (mashup con la voz de B, A se va al principio): A empieza verso a los 1,47 s y
        // el corte cayó a los 1,52 s, con el arranque de ese verso dentro («corta la letra»).
        val beatMs = 444.0
        val linesA = listOf(0.0..1.40, 1.47..3.29, 3.5..5.2)
        val a = wordyVoice(14.0, linesA, between = 0.10)
        val h = vocalHandoff(a, FloatArray(0), 14 * sr, sr, beatMs, 0.0f, 0.03f, 0.14f,
            cues = VocalCues(frames(linesA), emptyList(), IntArray(0)), cutCost = cutAt(1.52))
        assertEquals("el corte forzado", 1.52, h.cutFrame / sr.toDouble(), 0.03)
        // Entre sus dos versos solo hay 70 ms y su voz no calla en ellos (coros): A se apaga antes de que empiece el
        // siguiente, en un fundido de verdad aunque roce el final del anterior.
        assertEquals("A al empezar su verso de los 1,47 s", 0f, h.a[(1.47 * sr).toInt()], 0f)
        val fading = h.a.count { it > 0f && it < 1f } / sr.toDouble()
        assertTrue("A se va en ${"%.0f".format(fading * 1000)} ms", fading >= 0.6 * beatMs / 1000.0 - 0.01)
        assertTrue("A no acaba su verso de los 1,40 s (${h.a[(1.25 * sr).toInt()]})", h.a[(1.25 * sr).toInt()] >= 0.9f)
        // Si respira entre los dos versos, el fundido cabe en la respiración y el verso de los 1,40 s se oye entero.
        val breath = wordyVoice(14.0, linesA, between = 0.10, dips = listOf(1.40..1.47))
        val hb = vocalHandoff(breath, FloatArray(0), 14 * sr, sr, beatMs, 0.0f, 0.03f, 0.14f,
            cues = VocalCues(frames(linesA), emptyList(), IntArray(0)), cutCost = cutAt(1.52))
        assertEquals("A al empezar su verso de los 1,47 s, si respira", 0f, hb.a[(1.47 * sr).toInt()], 0f)
        assertTrue("A no acaba su verso si respira (${hb.a[(1.25 * sr).toInt()]})", hb.a[(1.25 * sr).toInt()] >= 0.99f)
    }

    @Test
    fun voiceOfAFadesOutSlowlyWhenItsLyricLinesOverlap() {
        // NEVER GOING BACK → Toxic (DJ normal, render del 12/12 ya con el relevo nuevo): la letra de A acaba un verso a los
        // 13,88 s y empieza el siguiente a los 13,79 s, y el corte cayó 150 ms después. Esperar al final del verso anterior
        // dejaba un fundido de 60 ms (lo de antes, «A sale muy brusca»).
        val beatMs = 545.0
        val linesA = listOf(11.0..13.88, 13.79..15.67)
        val a = wordyVoice(16.0, linesA, between = 0.10)
        val h = vocalHandoff(a, FloatArray(0), 16 * sr, sr, beatMs, 0.66f, 0.82f, 0.90f,
            cues = VocalCues(frames(linesA), emptyList(), IntArray(0)), cutCost = cutAt(13.92))
        assertEquals("el corte forzado", 13.92, h.cutFrame / sr.toDouble(), 0.03)
        val fading = h.a.count { it > 0f && it < 1f } / sr.toDouble()
        assertTrue("A se va en ${"%.0f".format(fading * 1000)} ms", fading >= 0.6 * beatMs / 1000.0 - 0.01)
        assertEquals("A al empezar su verso de los 13,79 s", 0f, h.a[(13.79 * sr).toInt()], 0f)
    }

    @Test
    fun voiceOfBDoesNotWaitLongForTheMusicOfAToGo() {
        // Me Gusta → Vaina Loca (DJ Club, ronda 19: «hueco», «faltan las letras por encima de las instrumentales»): A canta
        // sin parar desde los 12,12 s y se fue antes, a los 12,1 s; B esperaba a que se fuera la música de A (16,1 s) y
        // entraba a mitad de verso con un fundido lento: 4 s sin voz. Mejor al principio de su verso de antes.
        val beatMs = 652.0
        val linesA = listOf(6.98..10.95, 10.87..11.97, 12.12..16.20, 16.17..19.45)
        val linesB = listOf(9.24..11.87, 12.23..14.47, 14.77..17.42)
        val n = (17.68 * sr).toInt()
        val a = wordyVoice(17.68, linesA, between = 0.10)
        val b = voice(17.68, voiceBHz, linesB)
        val cues = VocalCues(frames(linesA), frames(linesB), IntArray(0))
        fun handoff(notBefore: Double) = vocalHandoff(a, b, n, sr, beatMs, 0.66f, 0.82f, 0.90f,
            gapMs = beatMs * 0.75, cues = cues, bNotBefore = (notBefore * sr).toInt())
        val h = handoff(16.11)
        val aGone = h.a.indices.last { h.a[it] > 0f } / sr.toDouble()
        val bOpens = h.b.indices.first { h.b[it] >= 0.05f } / sr.toDouble()
        assertTrue("B entra a los ${"%.2f".format(bOpens)} s (A se fue a los ${"%.2f".format(aGone)} s)", bOpens <= 14.8)
        val mid = linesB.firstOrNull { bOpens > it.start + 0.1 && bOpens < it.endInclusive }
        assertTrue("B entra a mitad de su verso $mid (${"%.2f".format(bOpens)} s)", mid == null)
        // Si la música de A se va enseguida, B sí la espera.
        val soon = handoff(14.3)
        val soonOpens = soon.b.indices.first { soon.b[it] >= 0.05f } / sr.toDouble()
        assertTrue("B entra a los ${"%.2f".format(soonOpens)} s, con la música de A (hasta los 14,3 s)", soonOpens >= 14.3 - 0.05)
    }

    /** Como [toneDb], con ventana de Hann: sin ella un tono de 700 Hz se ve a −28 dB en 900 Hz. */
    private fun toneDbHann(pcm: FloatArray, from: Int, to: Int, hz: Double): DoubleArray {
        val block = (0.040 * sr).toInt()
        val coeff = 2.0 * cos(2.0 * PI * hz / sr)
        return DoubleArray((to - from) / block) { b ->
            var s1 = 0.0
            var s2 = 0.0
            for (k in 0 until block) {
                val f = from + b * block + k
                val x = 0.5 * (pcm[f * 2] + pcm[f * 2 + 1]) * (0.5 - 0.5 * cos(2.0 * PI * k / block))
                val s0 = x + coeff * s1 - s2
                s2 = s1; s1 = s0
            }
            10.0 * log10((s1 * s1 + s2 * s2 - coeff * s1 * s2) / block + 1e-12)
        }
    }

    @Test
    fun theEchoOfAOnlyRepeatsWhatItSangInTheMix() {
        // El eco y la reverb de la voz de A se alimentaban de su voz separada entera, también de lo que A ya no canta en
        // la mezcla: su verso siguiente sonaba repetido tras el corte. A canta un verso a 700 Hz (15–21,5 s del cruce) y
        // el siguiente, que pasa del final y no debe oírse, a 900 Hz (desde 21,9 s).
        for ((name, style, role) in listOf(
            Triple("ClubMashup voz A", DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsAOnB),
            Triple("Carryover A", DjBridgeStyle.VocalCarryover, StemTransitionRole.CarryVocalsAOverB),
        )) {
            val dur = if (style == DjBridgeStyle.ClubMashup) 28_000L else 14_000L
            val k = dur / 28_000.0
            val line1 = (15.0 * k)..(21.5 * k)
            val line2 = (21.9 * k)..60.0
            val s = spec(style, role, dur).copy(
                vocalLinesAMs = listOf(line1, line2).map { (8_000L + ORIGIN_A + (it.start * 1000).toLong())..(8_000L + ORIGIN_A + (it.endInclusive * 1000).toLong()) },
            )
            val (mixA, stA) = track(60.0, s.bpmA, 110.0, voiceAHz)
            val voc = FloatArray(stA.vocals.size)
            for (f in 0 until voc.size / 2) {
                val t = f.toDouble() / sr - 8.0 // segundos desde el principio del cruce
                val line = when { t in line1 -> line1; t in line2 -> line2; else -> null }
                val hz = if (line == line1) voiceAHz else 900.0
                // Rampas de 20 ms en los bordes de cada verso: un tono que empieza de golpe suena en todas las frecuencias.
                val edge = line?.let { minOf(1.0, (t - it.start) / 0.02, (it.endInclusive - t) / 0.02) } ?: 0.0
                val v = (sin(2.0 * PI * hz * f / sr) * 0.16 * edge).toFloat()
                voc[f * 2] = v; voc[f * 2 + 1] = v
                mixA[f * 2] = stA.instrumental[f * 2] + v; mixA[f * 2 + 1] = stA.instrumental[f * 2 + 1] + v
            }
            val (mixB, stB) = track(60.0, s.bpmB, 82.0, voiceBHz, 8, 4)
            val r = DjBridgeRenderer.renderSliceBridge(s, mixA, ORIGIN_A, mixB, ORIGIN_B, stemsA = SeparatedStems(voc, stA.instrumental, sr), stemsB = stB)
            val from = r.preRollFrames
            val to = from + (dur * sr / 1000L).toInt()
            val sung = toneDbHann(r.stereoPcm, from, to, voiceAHz).max()
            val leak = toneDbHann(r.stereoPcm, from, to, 900.0).max()
            assertTrue("$name: el verso que A no canta suena a ${"%.1f".format(leak - sung)} dB de lo que canta", leak < sung - 40.0)
        }
    }

    @Test
    fun voiceOfBFadesInWhenItsSeparatedVoiceIsAlreadySounding() {
        // Goosebumps → Hate You: la voz separada de B ya sonaba (coros, restos) cuando se abría, 0,27 s antes de su verso,
        // y se abría en 40 ms. Si B suena ahí, sube en más tiempo y llega entera al verso.
        val beatMs = 453.0
        val linesA = listOf(1.0..6.01, 6.28..9.0)
        val a = wordyVoice(13.2, linesA, between = 0.0)
        val bLines = listOf(7.38..11.0)
        val bFrames = (13.2 * sr).toInt()
        val b = FloatArray(bFrames * 2)
        for (f in 0 until bFrames) {
            val t = f.toDouble() / sr
            val level = if (bLines.any { t in it }) 0.16 else 0.035
            val v = (sin(2.0 * PI * voiceBHz * t) * level).toFloat()
            b[f * 2] = v; b[f * 2 + 1] = v
        }
        val cues = VocalCues(frames(linesA), frames(bLines), intArrayOf((7.38 * sr).toInt()))
        val h = vocalHandoff(a, b, bFrames, sr, beatMs, 0.30f, 0.50f, 0.72f, cues = cues)
        val opens = h.b.indices.first { h.b[it] > 0f }
        val full = h.b.indices.first { h.b[it] >= 0.999f }
        val riseMs = (full - opens) * 1000.0 / sr
        assertTrue("B sube en ${"%.0f".format(riseMs)} ms con su voz ya sonando", riseMs >= 0.6 * beatMs)
        assertTrue("B llega entera al verso (${h.b[(7.38 * sr).toInt()]})", h.b[(7.38 * sr).toInt()] >= 0.99f)
    }

    @Test
    fun plannerHandsTheVersesNearTheMixToTheHandoff() {
        fun line(from: Long, to: Long) = Line(from, to, listOf(Word(from, to - 200L, "la", true)), real = true)
        val s = spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsAOnB, 10_000L) // A sale a 108 s; B entra a 4 s
        val a = Lyrics.Synced(listOf(line(20_000, 22_000), line(104_000, 106_000), line(110_000, 113_000), line(200_000, 202_000)), "t")
        val b = Lyrics.Synced(
            listOf(line(1_000, 3_000), line(3_200, 5_000), line(8_000, 10_000), line(10_200, 12_000), line(90_000, 92_000)),
            "t",
        )
        val out = DjBridgePlanner.withVocalCues(s, a, b, emptyList())
        // Solo lo que está cerca del cruce, de la primera palabra a la última.
        assertEquals(listOf(104_000L..105_800L, 110_000L..112_800L), out.vocalLinesAMs)
        assertEquals(listOf(1_000L..2_800L, 3_200L..4_800L, 8_000L..9_800L, 10_200L..11_800L), out.vocalLinesBMs)
        // Abren estrofa: el primer verso y el que llega tras 3 s sin cantar.
        assertEquals(listOf(1_000L, 8_000L), out.verseStartsBMs)
        // Sin letra, nada cambia.
        assertEquals(s, DjBridgePlanner.withVocalCues(s, null, null, emptyList()))
    }

    /** dB de las voces de A y de B por bloques de 40 ms en el cruce renderizado. */
    private fun voices(spec: DjBridgeSpec, gapsA: Int, gapsB: Int, phaseB: Int): Pair<DoubleArray, DoubleArray> {
        val (mixA, stA) = track(40.0, spec.bpmA, 110.0, voiceAHz, gapsA)
        val (mixB, stB) = track(40.0, spec.bpmB, 82.0, voiceBHz, gapsB, phaseB)
        val r = DjBridgeRenderer.renderSliceBridge(spec, mixA, ORIGIN_A, mixB, ORIGIN_B, stemsA = stA, stemsB = stB)
        val from = r.preRollFrames
        val to = r.preRollFrames + (spec.transitionDurationMs * sr / 1000L).toInt()
        return toneDb(r.stereoPcm, from, to, voiceAHz) to toneDb(r.stereoPcm, from, to, voiceBHz)
    }

    @Test
    fun aBeatWithoutVoicesBeforeBSingsAndBEntersAtItsLevel() {
        val beatMs = 60_000.0 / 124.0
        val cases = listOf(
            "ClubMashup voz A" to spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsAOnB),
            "Carryover A" to spec(DjBridgeStyle.VocalCarryover, StemTransitionRole.CarryVocalsAOverB, 10_000L),
            "Cuadre de beats" to spec(DjBridgeStyle.BeatMatchLongMix, StemTransitionRole.None, 16_000L),
        )
        for ((name, s) in cases) {
            val (a, b) = voices(s, gapsA = 8, gapsB = 8, phaseB = 4)
            val aMax = a.max()
            val bMax = b.max()
            val firstB = b.indices.first { b[it] > bMax - 26.0 }
            val lastA = a.indices.last { it < firstB && a[it] > aMax - 30.0 }
            val silentMs = (firstB - lastA - 1) * 40.0
            assertTrue("$name: solo ${"%.0f".format(silentMs)} ms sin voces antes de que cante B", silentMs >= 0.9 * beatMs)
            // B empieza su frase a su volumen (no subiendo a mitad de palabra): en 80 ms ya está a 6 dB de su máximo.
            assertTrue(
                "$name: B entra a ${"%.1f".format(b[firstB + 2] - bMax)} dB de su máximo a los 80 ms",
                b[firstB + 2] >= bMax - 6.0,
            )
        }
    }

    @Test
    fun beatMatchUsesStemsWhenAvailable() {
        assertTrue(DjBridgeRenderer.wantsStems(spec(DjBridgeStyle.BeatMatchLongMix, StemTransitionRole.None)))
        assertTrue(!DjBridgeRenderer.wantsStems(spec(DjBridgeStyle.SmartFade, StemTransitionRole.None)))
    }

    @Test
    fun stemWindowsCoverOnlyTheMixedPart() {
        val s = spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsAOnB, 26_000L).copy(tempoMatchRatio = 1.03)
        val (a, b) = DjBridgeRenderer.transitionStemWindows(s)
        assertTrue(a.first <= s.cueOutStartMs && a.last >= s.cueOutEndMs)
        assertTrue(b != null && b.first <= s.entryInMs - 420L && b.last >= s.entryInMs + 800L + (26_000 * 1.03).toLong())
        // Nada de la vuelta de tempo ni del tramo seco de B: como mucho el cruce + fase + márgenes.
        assertTrue("ventana B ${b!!.last - b.first} ms", b.last - b.first <= (26_000 * 1.03).toLong() + 1_220L + 800L)
        // 26 s de cruce: 6 trozos (antes, con la vuelta y +1,2 s, B pedía 7).
        assertTrue(StemTiming.chunksFor(b.last - b.first) <= 6)
    }

    @Test
    fun chunkCountMatchesTheSeparatorLoop() {
        assertEquals(1, StemTiming.chunksFor(5_900L))
        assertEquals(2, StemTiming.chunksFor(6_000L))
        assertEquals(4, StemTiming.chunksFor(20_000L))
        assertEquals(0, StemTiming.chunksFor(0L))
    }

    private companion object {
        const val ORIGIN_A = 100_000L
        const val ORIGIN_B = 0L
    }

    // Issue #18, Iago, 23/12: «la 1 y 2 siguen cortando la letra muy brusco». Las dos, simplificadas, con los tiempos medidos
    // en su voz separada; [level] es la parte de su máximo a la que suena en cada segundo.

    private fun sung(seconds: Double, hz: Double, level: (Double) -> Double) = FloatArray((seconds * sr).toInt() * 2) { i ->
        val t = (i / 2).toDouble() / sr
        (0.6 * level(t) * sin(2 * PI * hz * t)).toFloat()
    }

    @Test
    fun aHeldNoteThatOutlastsItsLyricIsSungUntilBStartsItsLine() {
        // Señorita → Break My Heart: la letra acaba a los 1,58 s, la nota a los 2,3 s y B empieza verso a los 2,4 s.
        // Antes, A se iba en 1,14–1,41 s.
        val a = sung(18.5, voiceAHz) { t ->
            when {
                t < 2.3 -> 0.5
                t < 3.4 -> 0.14
                t in 5.3..9.8 || t in 14.1..18.5 -> 1.0
                else -> 0.02
            }
        }
        val linesB = listOf(2.38..10.47, 10.62..15.02, 15.76..17.13)
        val b = sung(18.5, voiceBHz) { t -> if (linesB.any { t in it }) 0.6 else 0.01 }
        val linesA = listOf(0.0..1.14, 1.43..1.58, 5.29..9.38, 9.45..9.83, 14.12..15.78, 16.18..18.5)
        val h = vocalHandoff(a, b, (18.5 * sr).toInt(), sr, 513.0, 0.0f, 0.03f, 0.14f,
            cues = VocalCues(frames(linesA), frames(linesB), intArrayOf()))
        assertTrue("A sigue en su nota a los 1,9 s: ${h.a[(1.9 * sr).toInt()]}", h.a[(1.9 * sr).toInt()] > 0.95f)
        assertTrue("B canta su verso entero", h.b[(2.42 * sr).toInt()] > 0.95f)
        assertTrue("una sola voz a la vez", h.a.indices.none { h.a[it] > 0f && h.b[it] > 0f })
    }

    @Test
    fun aShortValleyInsideARapIsNotTheEndOfThePhrase() {
        // California Gurls → Sweet but Psycho: A rapea seguido, con un valle de 100 ms a los 18,8 s, y acaba verso a los
        // 20,7 s; B empieza el suyo a los 20,75 s, tras respirar. Antes, A se iba en el valle.
        val a = sung(26.9, voiceAHz) { t -> if (t in 18.76..18.88 || t in 20.62..20.76) 0.08 else 0.6 }
        val b = sung(26.9, voiceBHz) { t -> if (t in 16.7..17.1 || t in 20.5..20.74 || t in 24.3..24.4) 0.03 else 0.6 }
        val linesA = listOf(14.4..15.6, 15.8..17.3, 17.3..18.2, 18.95..20.7, 20.8..22.9, 23.0..26.9)
        val linesB = listOf(13.5..16.7, 17.1..20.5, 20.74..24.3, 24.4..26.9)
        val h = vocalHandoff(a, b, (26.9 * sr).toInt(), sr, 467.0, 0.66f, 0.82f, 0.90f, gapMs = 350.0,
            cues = VocalCues(frames(linesA), frames(linesB), intArrayOf()), cutCost = cutAt(18.8))
        val gone = h.a.indexOfFirst { it <= 0f } / sr.toDouble()
        assertTrue("A se va a los $gone s: a mitad de frase", gone in 20.5..20.9)
        val opens = h.bStartFrame / sr.toDouble()
        assertTrue("B se abre a los $opens s: fuera del principio de su verso", opens in 20.6..20.85)
    }
}
