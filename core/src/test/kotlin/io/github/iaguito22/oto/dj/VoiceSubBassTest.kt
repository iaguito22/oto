package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/**
 * Graves de la voz (escucha 56, 15/12). El separador deja en la voz un resto del bajo por debajo de ~74 Hz: en las ocho
 * voces de R55, unos −35 dB de la voz y en contrafase con el bajo de su instrumental (correlación −0,65 a −0,94). Con
 * la voz de A sonando después del cambio de graves, ese resto suena solo, bajo los graves de B: un bajo fantasma de A.
 * Aquí A canta a 300 Hz y su voz lleva −8 % de su bajo (55 Hz, invertido); su instrumental, el resto (la suma es la
 * canción). B tiene el bajo a 110 Hz para que nada suyo caiga en 55 Hz.
 */
class VoiceSubBassTest {
    private val sr = 48_000
    private val bpm = 124.0
    private val beat = (60.0 / bpm * sr).toInt()

    /** A: voz a 300 Hz en frases de dos compases (+ [lowVoiceHz] propio de la voz) y bajo a 55 Hz con [leak] en la voz. */
    private fun trackA(seconds: Double, leak: Double, lowVoiceHz: Double = 0.0): Pair<FloatArray, SeparatedStems> {
        val frames = (seconds * sr).toInt()
        val voc = FloatArray(frames * 2)
        val inst = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val inPhrase = (f % (8 * beat)) < 7 * beat
            val sung = if (inPhrase) sin(2.0 * PI * 300.0 * t) * 0.2 + (if (lowVoiceHz > 0) sin(2.0 * PI * lowVoiceHz * t) * 0.05 else 0.0) else 0.0
            val bass = sin(2.0 * PI * 55.0 * t) * 0.3
            val pad = sin(2.0 * PI * 440.0 * t) * 0.08
            val l = -leak * bass
            val v = (sung + l).toFloat()
            val i = (bass + pad - l).toFloat()
            voc[f * 2] = v; voc[f * 2 + 1] = v
            inst[f * 2] = i; inst[f * 2 + 1] = i
        }
        return FloatArray(frames * 2) { voc[it] + inst[it] } to SeparatedStems(voc, inst, sr)
    }

    /** B: bajo a [bassHz] (por defecto 110 Hz, casi sin subgrave) y un acorde a 659 Hz, sin voz. */
    private fun trackB(seconds: Double, bassHz: Double = 110.0): Pair<FloatArray, SeparatedStems> {
        val frames = (seconds * sr).toInt()
        val inst = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val v = (sin(2.0 * PI * bassHz * t) * 0.25 + sin(2.0 * PI * 659.0 * t) * 0.08).toFloat()
            inst[f * 2] = v; inst[f * 2 + 1] = v
        }
        return inst.copyOf() to SeparatedStems(FloatArray(frames * 2), inst, sr)
    }

    /** Nivel (dB) del tono [hz] en [from, to) (Goertzel con ventana de Hann sobre el canal medio). */
    private fun level(pcm: FloatArray, from: Int, to: Int, hz: Double): Double {
        val n = to - from
        val coeff = 2.0 * cos(2.0 * PI * hz / sr)
        var s1 = 0.0
        var s2 = 0.0
        for (k in 0 until n) {
            val w = 0.5 - 0.5 * cos(2.0 * PI * k / (n - 1))
            val x = 0.5 * (pcm[(from + k) * 2] + pcm[(from + k) * 2 + 1]) * w
            val s0 = x + coeff * s1 - s2
            s2 = s1; s1 = s0
        }
        return 10.0 * log10((s1 * s1 + s2 * s2 - coeff * s1 * s2) / n + 1e-18)
    }

    private fun spec(role: StemTransitionRole) = DjBridgeSpec(
        style = DjBridgeStyle.ClubMashup,
        preRollStartMs = ORIGIN_A + 2_000L,
        cueOutStartMs = ORIGIN_A + 8_000L,
        cueOutEndMs = ORIGIN_A + 24_000L,
        entryInMs = ORIGIN_B + 4_000L,
        transitionDurationMs = 16_000L,
        dryBResumeMs = ORIGIN_B + 26_000L,
        preRollMs = 6_000L,
        postRollMs = 4_000L,
        tempoMatchRatio = 1.0,
        outgoingTempoRatio = 1.0,
        bpmA = bpm,
        bpmB = bpm,
        bassSwapFrac = 0.30f,
        cutoffStartHz = 65f,
        cutoffEndHz = 2_400f,
        echoDelayMs = 241.9,
        reverbRoom = 0.48f,
        incomingGainMatch = 1f,
        beatAligned = true,
        useStems = true,
        stemRole = role,
    )

    private fun render(leak: Double, lowVoiceHz: Double = 0.0, bassBHz: Double = 110.0): RenderedDjBridge {
        val (mixA, stA) = trackA(45.0, leak, lowVoiceHz)
        val (mixB, stB) = trackB(45.0, bassBHz)
        return DjBridgeRenderer.renderSliceBridge(spec(StemTransitionRole.MashupVocalsAOnB), mixA, ORIGIN_A, mixB, ORIGIN_B, stemsA = stA, stemsB = stB)
    }

    /** Antes del cambio de graves (1–4 s del cruce) y después, con A aún cantando (7–10 s). */
    private fun beforeAndAfter(r: RenderedDjBridge, hz: Double): Pair<Double, Double> {
        val from = r.preRollFrames
        return level(r.stereoPcm, from + sr, from + 4 * sr, hz) to level(r.stereoPcm, from + 7 * sr, from + 10 * sr, hz)
    }

    @Test
    fun theBassLeftInTheVoiceOfALeavesWithTheBassOfA() {
        val r = render(leak = 0.08)
        val (before, after) = beforeAndAfter(r, 55.0)
        // Sin limpiar, el resto de la voz deja el bajo de A a −22 dB de su nivel bajo los graves de B. El corte de 74 Hz se
        // lleva el 91 % de 55 Hz: queda a unos −43 dB.
        assertTrue("bajo de A antes del cambio $before dB, después (A cantando) $after dB", after <= before - 40.0)
        // La voz de A sigue entera.
        val (voiceBefore, voiceAfter) = beforeAndAfter(r, 300.0)
        assertTrue("voz de A antes $voiceBefore dB, después $voiceAfter dB", abs(voiceAfter - voiceBefore) <= 1.5)
        assertTrue("nota «${r.note}»", r.note.contains("graves de la voz al bajo"))
    }

    /**
     * Un resto pequeño (−2 %, −34 dB) bajo un bajo de B con subgrave (46 Hz) queda tapado: no se toca (La Favorita, con un
     * resto así en la voz de B sobre el bajo de A, no debe cambiar).
     */
    @Test
    fun aRestMaskedByTheBassThatPlaysIsLeftAlone() {
        val r = render(leak = 0.02, bassBHz = 46.0)
        assertTrue("nota «${r.note}»", !r.note.contains("graves de la voz"))
    }

    /** Un grave propio de la voz (aquí 65 Hz, sin nada que ver con el bajo) no es bajo: se queda en la voz. */
    @Test
    fun aLowVoiceThatDoesNotFollowTheBassStaysInTheVoice() {
        val r = render(leak = 0.0, lowVoiceHz = 65.0)
        val (before, after) = beforeAndAfter(r, 65.0)
        assertTrue("grave de la voz antes $before dB, después $after dB", abs(after - before) <= 1.5)
    }

    @Test
    fun movingTheSubBassKeepsTheSum() {
        val (_, stA) = trackA(12.0, leak = 0.08)
        val voice = stA.vocals.copyOf()
        val bass = stA.instrumental.copyOf()
        val moved = DjBridgeRenderer.returnVoiceSubBass(voice, bass, sr)
        assertTrue("movido $moved", moved > 0.8)
        var worst = 0f
        for (i in voice.indices) worst = maxOf(worst, abs(voice[i] + bass[i] - (stA.vocals[i] + stA.instrumental[i])))
        assertTrue("la suma cambia hasta $worst", worst <= 1e-6f)
        // Lo que queda de 55 Hz en la voz, frente al resto de antes (−8 % de 0,3): el 9 % que deja pasar el corte de 74 Hz.
        val left = level(voice, 2 * sr, 10 * sr, 55.0) - level(stA.vocals, 2 * sr, 10 * sr, 55.0)
        assertTrue("resto de 55 Hz en la voz: $left dB", left <= -18.0)
    }

    /** Sin un grave que siga al bajo, la voz y el bajo quedan tal cual, muestra a muestra. */
    @Test
    fun cleanStemsAreLeftUntouched() {
        val (_, stA) = trackA(12.0, leak = 0.0, lowVoiceHz = 65.0)
        val voice = stA.vocals.copyOf()
        val bass = stA.instrumental.copyOf()
        val moved = DjBridgeRenderer.returnVoiceSubBass(voice, bass, sr)
        assertTrue("movido $moved", moved == 0.0)
        assertTrue(voice.contentEquals(stA.vocals) && bass.contentEquals(stA.instrumental))
    }

    private companion object {
        const val ORIGIN_A = 100_000L
        const val ORIGIN_B = 0L
    }
}
