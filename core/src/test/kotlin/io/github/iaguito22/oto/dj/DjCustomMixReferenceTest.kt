package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Regresiones derivadas de las 10 mezclas custom de referencia:
 * - División de bloques repetidos largos (>45 s) y etiquetas cortas de outro en `SongSections`.
 * - Detección de bombo 4×4 con sub-grave 808 sostenido y pulso half-time en `AudioAnalyzer`.
 * - Preferencia `match_b` + `bassSwapFrac` temprano en outros 4×4 limpios y beatmatch percusivo half-time.
 * - Renderizado de bucle vocal IA al pulso de B (`VocalLoopAOverB`) y silencio breve de incertidumbre (`WashOutFade`).
 */
class DjCustomMixReferenceTest {
    private val rate = 22_050

    private fun line(startMs: Long, endMs: Long, text: String) =
        Line(startMs, endMs, listOf(Word(startMs, endMs, text, true)), real = true)

    private fun synth(bpm: Double, seconds: Double, voice: (t: Double, posInBeat: Double, beat: Double) -> Double): ShortArray {
        val n = (seconds * rate).roundToInt()
        val beat = 60.0 / bpm
        return ShortArray(n) { i ->
            val t = i.toDouble() / rate
            (voice(t, t % beat, beat) * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private fun hat(pos: Double): Double = (if (((pos * 9973.0).toInt() and 1) == 0) 1.0 else -1.0) * exp(-pos / 0.012)

    private fun makeBars(
        durMs: Long,
        bpm: Double,
        kickOnBeat: Double = 0.85,
        kickSteady: Double = 0.85,
        drumEnergy: Double = 0.78,
        vocalRatio: Double = 0.08,
        lufs: Double = -10.5,
        chroma: List<Float> = List(12) { 1f / 12f },
    ): List<BarFeature> {
        val out = ArrayList<BarFeature>()
        var t = 0L
        while (t < durMs) {
            out += BarFeature(
                startMs = t,
                endMs = (t + 2_000L).coerceAtMost(durMs),
                localBpm = bpm,
                lufs = lufs,
                lowRms = 0.45,
                midRms = 0.28,
                highRms = 0.18,
                kickSteady = kickSteady,
                drumEnergy = drumEnergy,
                harshness = 0.14,
                vocalRatio = vocalRatio,
                vocalPresence = vocalRatio,
                kickOnBeat = kickOnBeat,
                chroma = chroma,
            )
            t += 2_000L
        }
        return out
    }

    private fun makeMetrics(
        id: String,
        bpm: Double,
        camelot: String,
        bars: List<BarFeature>,
        durMs: Long = 180_000L,
        analysisVersion: Int = AudioMetrics.VERSION,
    ) = AudioMetrics(
        trackId = id,
        bpm = bpm,
        bpmConfidence = 0.90,
        beatPhaseMs = 0L,
        downbeatPhaseMs = 0L,
        rmsDb = -10.5,
        integratedLufs = -10.5,
        keyName = camelot,
        camelot = camelot,
        keyConfidence = 0.80,
        beatStrength = 0.78,
        firstSoundMs = 100L,
        lastSoundMs = durMs - 400L,
        outroStartMs = durMs - 24_000L,
        durationMs = durMs,
        beatGrid = listOf(0L, 40_000L, 80_000L, 120_000L, 160_000L),
        analyzedMs = durMs,
        bars = bars,
        analysisVersion = analysisVersion,
    )

    @Test
    fun longOpeningHookIntoChorusIsSplitAndShortOutroTagIsNotProtectedChorus() {
        // Intro hook repetido de 7,6 s + estribillo pegado sin 4,5 s de silencio (> 60 s en total) + etiqueta corta de outro (4,2 s).
        val lines = ArrayList<Line>()
        val openingHook = listOf(
            "ive been everywhere man",
            "looking for someone",
            "someone who can please me",
            "love me all night long",
        )
        var t = 200L
        repeat(2) {
            for (txt in openingHook) {
                lines += line(t, t + 1_750L, txt)
                t += 1_900L
            }
        }
        // Estribillo pegado tras un respiro de 1,8 s, alargando el bloque total a ~66 s.
        t += 1_800L
        repeat(10) { idx ->
            val txt = if (idx % 2 == 0) "where have you been all my life" else "are you hiding from me tonight"
            lines += line(t, t + 3_400L, txt)
            t += 4_400L
        }
        // Pausa instrumental de 15 s y luego un susurro de 2 líneas (4,2 s) al final del outro.
        t += 15_000L
        lines += line(t, t + 1_900L, "where have you been all my life")
        lines += line(t + 2_100L, t + 4_200L, "are you hiding from me tonight")

        val sections = SongSections.of(lines)
        assertTrue(
            "Ningún bloque repetido debe quedar sin partir >45 s: ${sections.map { (it.endMs - it.startMs) / 1000.0 }}",
            sections.all { it.endMs - it.startMs <= 45_000L },
        )
        val outroTag = sections.last()
        assertFalse("Un remate de 2 líneas (<5,5 s) en el outro no debe bloquear como estribillo entero", outroTag.isChorus)
    }

    @Test
    fun audioAnalyzerDetectsSustained808KickAndHalfTimeFourOnFloor() {
        // 150 BPM con sub-grave 808 largo + clic/charles en cada pulso (tipo EDM/dembow).
        val edm808 = synth(150.0, 36.0) { _, pos, _ ->
            val subKick = sin(2.0 * PI * (52.0 + 38.0 * exp(-pos / 0.025)) * pos) * exp(-pos / 0.24)
            0.70 * subKick + 0.18 * hat(pos)
        }
        val m808 = AudioAnalyzer.analyzePcm16("edm808", edm808, rate)
        val kick808 = DjTempoMatch.kickOnBeat(m808.bars, 6_000L, 30_000L)
        assertTrue("808 con batería debe detectar bombo al pulso: $kick808 (BPM=${m808.bpm})", kick808 >= DjTempoMatch.MIN_KICK_ON_BEAT)

        // Half-time 77,5 BPM con golpes 4×4 en pulso y contrapulso (155 BPM efectivos) + batería.
        val halfTime = synth(77.5, 36.0) { _, pos, beat ->
            val subPos = pos % (beat * 0.5)
            val k = sin(2.0 * PI * (56.0 + 44.0 * exp(-subPos / 0.020)) * subPos) * exp(-subPos / 0.09)
            0.68 * k + 0.18 * hat(subPos)
        }
        val mHalf = AudioAnalyzer.analyzePcm16("halftime", halfTime, rate)
        val kickHalf = DjTempoMatch.kickOnBeat(mHalf.bars, 6_000L, 30_000L)
        assertTrue("Half-time 4×4 con batería debe detectar bombo: $kickHalf (BPM=${mHalf.bpm})", kickHalf >= DjTempoMatch.MIN_KICK_ON_BEAT)
    }

    @Test
    fun rhythmicFourOnFloorOutroUsesMatchBAndEarlyBassSwapAndHalfTimePercussiveKey() {
        // 150 BPM (5B) → 77,5 BPM half-time (11A, tonalidad lejana pero outro/intro puramente percusivos 4×4).
        val a = makeMetrics("duro", 150.0, "5B", makeBars(180_000L, 150.0, kickOnBeat = 0.85, drumEnergy = 0.90, vocalRatio = 0.08))
        val b = makeMetrics("volver", 77.5, "11A", makeBars(180_000L, 77.5, kickOnBeat = 0.72, drumEnergy = 0.68, vocalRatio = 0.12))

        val spec = DjBridgePlanner.plan(
            outgoingDurationMs = 180_000L,
            incomingDurationMs = 180_000L,
            configuredFadeMs = 10_000L,
            outgoingAudio = a,
            incomingAudio = b,
            djMode = DjMode.Normal,
            isDjSession = true,
        )
        assertEquals("Debe cuadrar 150↔77,5 half-time percusivo: ${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.BeatMatchLongMix, spec.style)
        assertEquals("B entra intacta a 1,0× (match_b)", 1.0, spec.tempoMatchRatio, 1e-6)
        assertTrue("A se ajusta al BPM efectivo de B (155/150 ≈ 1,033), fue ${spec.outgoingTempoRatio}", abs(spec.outgoingTempoRatio - 155.0 / 150.0) < 0.01)
        assertTrue("Bass swap temprano (≤ 0,25), fue ${spec.bassSwapFrac}", spec.bassSwapFrac <= 0.25f)
    }

    @Test
    fun farTempoSupportsVocalLoopOverBAndSuspenseSilenceRendering() {
        val sr = 48_000
        val sliceA = FloatArray(sr * 16 * 2) { i -> (0.28 * sin(2.0 * PI * 330.0 * (i / 2) / sr)).toFloat() }
        val sliceB = FloatArray(sr * 16 * 2) { i -> (0.28 * sin(2.0 * PI * 220.0 * (i / 2) / sr)).toFloat() }
        val stemsA = SeparatedStems(vocals = sliceA.copyOf(), instrumental = FloatArray(sliceA.size), sampleRate = sr)

        // 1. VocalLoopAOverB: bucle vocal re-cuadrado al pulso de B + apertura LPF.
        val loopSpec = DjBridgeSpec(
            style = DjBridgeStyle.OutroLoopMix,
            preRollStartMs = 2_000L,
            cueOutStartMs = 6_000L,
            cueOutEndMs = 8_000L,
            entryInMs = 4_000L,
            dryBResumeMs = 14_000L,
            preRollMs = 4_000L,
            postRollMs = 2_000L,
            transitionDurationMs = 7_000L,
            bpmA = 77.5,
            bpmB = 105.2,
            tempoMatchRatio = 1.0,
            outgoingTempoRatio = 1.0,
            loopCellStartMs = 6_000L,
            loopCellMs = 1_550L,
            beatAligned = false,
            useStems = true,
            stemRole = StemTransitionRole.VocalLoopAOverB,
        )
        val renderedLoop = DjBridgeRenderer.renderSliceBridge(loopSpec, sliceA, 0L, sliceB, 0L, stemsA = stemsA, sampleRate = sr)
        assertTrue("VocalLoopAOverB debe renderizar audio sin NaN", renderedLoop.stereoPcm.all { it.isFinite() })
        assertTrue(renderedLoop.totalFrames > sr * 8)

        // 2. Silencio breve de incertidumbre (WashOutFade con silenceMs = 650 ms): comprueba un valle silencioso real antes de B.
        val suspenseSpec = DjBridgeSpec(
            style = DjBridgeStyle.WashOutFade,
            preRollStartMs = 2_000L,
            cueOutStartMs = 6_000L,
            cueOutEndMs = 7_500L,
            entryInMs = 4_000L,
            dryBResumeMs = 10_000L,
            preRollMs = 4_000L,
            postRollMs = 2_000L,
            transitionDurationMs = 4_550L,
            pickupMs = 1_500L,
            silenceMs = 650L,
            bpmA = 101.8,
            bpmB = 117.7,
            tempoMatchRatio = 1.0,
            outgoingTempoRatio = 1.0,
        )
        val renderedSuspense = DjBridgeRenderer.renderSliceBridge(suspenseSpec, sliceA, 0L, sliceB, 0L, sampleRate = sr)
        assertTrue(renderedSuspense.stereoPcm.all { it.isFinite() })
        // En el último tercio del respiro de silencio (justo antes de entrar B), la energía debe ser casi nula (< 0,03).
        val checkStart = renderedSuspense.preRollFrames + ((1.50 + 0.45) * sr).roundToInt()
        val checkEnd = renderedSuspense.preRollFrames + ((1.50 + 0.62) * sr).roundToInt()
        var peakSil = 0f
        for (f in checkStart until checkEnd.coerceAtMost(renderedSuspense.totalFrames)) {
            peakSil = maxOf(peakSil, abs(renderedSuspense.stereoPcm[f * 2]), abs(renderedSuspense.stereoPcm[f * 2 + 1]))
        }
        assertTrue("El respiro de incertidumbre debe quedar casi en silencio antes de B (peak=$peakSil)", peakSil < 0.03f)
    }

    @Test
    fun clubModePrefersLongMashupWithRealBeatBlendAndOutroChorusRescueAvoidsOutroTail() {
        val a = makeMetrics("club-a", 124.0, "8A", makeBars(180_000L, 124.0, kickOnBeat = 0.85, drumEnergy = 0.82, vocalRatio = 0.55))
        val b = makeMetrics("club-b", 126.0, "8A", makeBars(180_000L, 126.0, kickOnBeat = 0.85, drumEnergy = 0.82, vocalRatio = 0.45))
        val finalChorusA = listOf(SongSection(120_000L, 178_000L, 1.0))

        // 1. Modo Club con IA: mashup largo (>= 14 s) incluso cuando ambas pistas cantan y A tiene estribillo final.
        val clubSpec = DjBridgePlanner.plan(
            outgoingDurationMs = 180_000L,
            incomingDurationMs = 180_000L,
            configuredFadeMs = 14_000L,
            outgoingAudio = a,
            incomingAudio = b,
            outgoingVocals = finalChorusA,
            djMode = DjMode.Club,
            isDjSession = true,
            stemsAvailable = true,
        )
        assertEquals("Modo Club con IA debe elegir mashup: ${clubSpec.reason}", DjBridgeStyle.ClubMashup, clubSpec.style)
        assertTrue("Transición Club larga (>= 14 s), fue ${clubSpec.transitionDurationMs} ms", clubSpec.transitionDurationMs >= 14_000L)
        assertTrue("ChorusSafety debe aceptar el mashup IA en el outro final", ChorusSafety.allows(clubSpec, finalChorusA, emptyList()))

        // 2. Modo Normal SIN IA con estribillo cubriendo todo el outro: rescata cuadre de beats en vez de «Enlace al final».
        val normalNoAi = DjBridgePlanner.plan(
            outgoingDurationMs = 180_000L,
            incomingDurationMs = 180_000L,
            configuredFadeMs = 10_000L,
            outgoingAudio = a,
            incomingAudio = b,
            outgoingVocals = finalChorusA,
            djMode = DjMode.Normal,
            isDjSession = true,
            stemsAvailable = false,
        )
        assertEquals("No debe caer en Enlace al final cuando hay beats compatibles: ${normalNoAi.reason}", DjBridgeStyle.BeatMatchLongMix, normalNoAi.style)
        assertTrue(ChorusSafety.allows(normalNoAi, finalChorusA, emptyList()))

        // 3. Verificar que `renderClubMashup` mantiene blend real de ambos beats (A instrumental sigue sonando a mitad del cruce).
        val sr = 48_000
        val durFrames = sr * 24
        val sliceA = FloatArray(durFrames * 2) { i -> (0.25 * sin(2.0 * PI * 440.0 * (i / 2) / sr)).toFloat() }
        val sliceB = FloatArray(durFrames * 2) // B silencioso para medir cuánto instrumental de A sigue presente en p=0.45
        val stemsA = SeparatedStems(vocals = FloatArray(durFrames * 2), instrumental = sliceA.copyOf(), sampleRate = sr)
        val stemsB = SeparatedStems(vocals = FloatArray(durFrames * 2), instrumental = FloatArray(durFrames * 2), sampleRate = sr)
        val mashSpec = DjBridgeSpec(
            style = DjBridgeStyle.ClubMashup,
            preRollStartMs = 2_000L,
            cueOutStartMs = 6_000L,
            cueOutEndMs = 16_000L,
            entryInMs = 2_000L,
            dryBResumeMs = 14_000L,
            preRollMs = 4_000L,
            postRollMs = 2_000L,
            transitionDurationMs = 10_000L,
            bpmA = 120.0,
            bpmB = 120.0,
            tempoMatchRatio = 1.0,
            outgoingTempoRatio = 1.0,
            useStems = true,
            stemRole = StemTransitionRole.MashupVocalsAOnB,
        )
        val rendered = DjBridgeRenderer.renderSliceBridge(mashSpec, sliceA, 0L, sliceB, 0L, stemsA = stemsA, stemsB = stemsB, sampleRate = sr)
        val midFrame = rendered.preRollFrames + (4.5 * sr).roundToInt() // p = 0.45
        var peakAInstMid = 0f
        for (f in midFrame until (midFrame + sr / 4).coerceAtMost(rendered.totalFrames)) {
            peakAInstMid = maxOf(peakAInstMid, abs(rendered.stereoPcm[f * 2]))
        }
        assertTrue("El mashup IA debe mantener blend progresivo del instrumental de A a mitad del cruce (peak=$peakAInstMid)", peakAInstMid > 0.08f)
    }
}
