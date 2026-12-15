package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin

/**
 * (p) Iago, 12/12 (escucha 8782, Faint → Beggin' en DJ Club): «dejar sonar el drop de A y cambiar cuando decaiga». El
 * prototipo (cambio de graves tarde si A trae un drop en la primera mitad del mashup) ganó 2 de 2 a ciegas (8785), con
 * una nota: «la voz de B no debería entrar hasta acabar el verso de guitarra». Así que, además, en el mashup con la voz
 * de A la voz de B no se abre hasta que la música de A se ha ido.
 *
 * Tonos: A = grave de 110 Hz + «guitarra» de 1 kHz (su instrumental) + voz de 700 Hz; B = bombo, bajo de 82 Hz, acorde
 * de 523 Hz y voz de 1 900 Hz.
 */
class LateSwapOnADropTest {
    private val sr = 48_000
    private val bpm = 124.0
    private val beatMs = 60_000.0 / bpm
    private val beat = (beatMs / 1000.0 * sr).toInt()

    private fun drop(dropMs: Long, strength: Double = 0.8) = BuildupDrop(dropMs - 4_000L, dropMs, dropMs, strength, false)

    @Test
    fun aDropInTheFirstHalfOfTheMashupMovesTheBassSwapLate() {
        val start = 120_000L
        val mix = 28_000L
        // Drop a los 8 s del mashup y clímax hasta el final de la canción: el cambio, tan tarde como deje sitio a la
        // entrada por capas y a la voz de B (20 pulsos antes del final: 1 − 9,7 s / 28 s ≈ 0,65).
        val late = DjBridgePlanner.aDropSwapFrac(listOf(drop(start + 8_000L)), listOf((start + 8_000L)..200_000L), start, mix, mix, beatMs, 200_000L)
        assertEquals(1.0 - 20 * beatMs / mix, late!!.toDouble(), 0.01)
        // Si el clímax acaba antes, el cambio va un 20 % antes de que acabe (20 s: 20/28 − 0,2 ≈ 0,51).
        val toEnd = DjBridgePlanner.aDropSwapFrac(listOf(drop(start + 8_000L)), listOf((start + 8_000L)..(start + 20_000L)), start, mix, mix, beatMs, 200_000L)
        assertEquals(20.0 / 28.0 - 0.2, toEnd!!.toDouble(), 0.01)
        // Nada si el drop es flojo, llega pasada la mitad o justo al empezar, si el clímax es corto o si no hay sitio
        // (mashup de DJ normal, 16 s).
        assertNull(DjBridgePlanner.aDropSwapFrac(listOf(drop(start + 8_000L, 0.4)), emptyList(), start, mix, mix, beatMs, 200_000L))
        assertNull(DjBridgePlanner.aDropSwapFrac(listOf(drop(start + 17_000L)), emptyList(), start, mix, mix, beatMs, 200_000L))
        assertNull(DjBridgePlanner.aDropSwapFrac(listOf(drop(start + 1_000L)), emptyList(), start, mix, mix, beatMs, 200_000L))
        assertNull(DjBridgePlanner.aDropSwapFrac(listOf(drop(start + 8_000L)), listOf((start + 8_000L)..(start + 14_000L)), start, mix, mix, beatMs, 200_000L))
        assertNull(DjBridgePlanner.aDropSwapFrac(listOf(drop(start + 4_000L)), emptyList(), start, 16_000L, 16_000L, beatMs, 200_000L))
    }

    private fun trackA(seconds: Double): Pair<FloatArray, SeparatedStems> {
        val frames = (seconds * sr).toInt()
        val mix = FloatArray(frames * 2)
        val voc = FloatArray(frames * 2)
        val inst = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val i = sin(2.0 * PI * 110.0 * t) * 0.25 + sin(2.0 * PI * 1_000.0 * t) * 0.12
            // Canta 3 pulsos de cada 4 (calla al final de cada frase).
            val v = if ((f / beat) % 4 != 3) sin(2.0 * PI * 700.0 * t) * 0.16 else 0.0
            inst[f * 2] = i.toFloat(); inst[f * 2 + 1] = i.toFloat()
            voc[f * 2] = v.toFloat(); voc[f * 2 + 1] = v.toFloat()
            mix[f * 2] = (i + v).toFloat(); mix[f * 2 + 1] = (i + v).toFloat()
        }
        return mix to SeparatedStems(voc, inst, sr)
    }

    private fun trackB(seconds: Double): Pair<FloatArray, SeparatedStems> {
        val frames = (seconds * sr).toInt()
        val mix = FloatArray(frames * 2)
        val voc = FloatArray(frames * 2)
        val inst = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val inBeat = f % beat
            val kick = exp(-inBeat.toDouble() / (0.045 * sr)) * sin(2.0 * PI * 54.0 * inBeat / sr) * 0.35
            val i = kick + sin(2.0 * PI * 82.0 * t) * 0.2 + sin(2.0 * PI * 523.0 * t) * 0.12
            val v = if ((f / beat + 2) % 4 != 3) sin(2.0 * PI * 1_900.0 * t) * 0.16 else 0.0
            inst[f * 2] = i.toFloat(); inst[f * 2 + 1] = i.toFloat()
            voc[f * 2] = v.toFloat(); voc[f * 2 + 1] = v.toFloat()
            mix[f * 2] = (i + v).toFloat(); mix[f * 2 + 1] = (i + v).toFloat()
        }
        return mix to SeparatedStems(voc, inst, sr)
    }

    /** Energía (dB) del tono [hz] en bloques de [blockSec] (Goertzel con Hann sobre el canal medio). */
    private fun toneDb(pcm: FloatArray, from: Int, to: Int, hz: Double, blockSec: Double = 0.040): DoubleArray {
        val block = (blockSec * sr).toInt()
        val n = (to - from) / block
        val coeff = 2.0 * cos(2.0 * PI * hz / sr)
        return DoubleArray(n) { b ->
            var s1 = 0.0
            var s2 = 0.0
            for (k in 0 until block) {
                val f = from + b * block + k
                val w = 0.5 - 0.5 * cos(2.0 * PI * k / block)
                val x = 0.5 * (pcm[f * 2] + pcm[f * 2 + 1]) * w
                val s0 = x + coeff * s1 - s2
                s2 = s1; s1 = s0
            }
            10.0 * log10((s1 * s1 + s2 * s2 - coeff * s1 * s2) / block + 1e-12)
        }
    }

    private fun spec(durMs: Long, swap: Float) = DjBridgeSpec(
        style = DjBridgeStyle.ClubMashup,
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
        bpmA = bpm,
        bpmB = bpm,
        bassSwapFrac = swap,
        cutoffStartHz = 65f,
        cutoffEndHz = 2_400f,
        echoDelayMs = 241.9,
        reverbRoom = 0.48f,
        incomingGainMatch = 1f,
        beatAligned = true,
        useStems = true,
        stemRole = StemTransitionRole.MashupVocalsAOnB,
    )

    /** Bloques de 40 ms, salvo los graves: en 250 ms, para que el grave de A (110 Hz) no se cuele en el bajo de B (82 Hz). */
    private class Levels(val blockSec: Double, val bass: DoubleArray, val pad: DoubleArray, val guitar: DoubleArray, val voiceB: DoubleArray)

    private fun render(durMs: Long, swap: Float): Levels {
        val (mixA, stA) = trackA(50.0)
        val (mixB, stB) = trackB(50.0)
        val r = DjBridgeRenderer.renderSliceBridge(spec(durMs, swap), mixA, ORIGIN_A, mixB, ORIGIN_B, stemsA = stA, stemsB = stB)
        val from = r.preRollFrames
        val to = from + (durMs * sr / 1000L).toInt()
        return Levels(
            0.040,
            toneDb(r.stereoPcm, from, to, 82.0, BASS_BLOCK_SEC),
            toneDb(r.stereoPcm, from, to, 523.0),
            toneDb(r.stereoPcm, from, to, 1_000.0),
            toneDb(r.stereoPcm, from, to, 1_900.0),
        )
    }

    /** Primer instante (s) desde el que [db] ya está a menos de [below] dB de su máximo. */
    private fun firstOn(db: DoubleArray, blockSec: Double, below: Double): Double = db.indexOfFirst { it > db.max() - below } * blockSec

    @Test
    fun aLateSwapIsRenderedLateAndBDoesNotComeInFromAboveOverTheDropOfA() {
        // 28 s, cambio de graves al 62 %: el compás más cercano a 17,4 s (antes se recortaba al 42 %, a los 11,6 s).
        val l = render(28_000L, 0.62f)
        val bassIn = firstOn(l.bass, BASS_BLOCK_SEC, 10.0)
        assertTrue("los graves de B entran a los $bassIn s", bassIn in 16.0..17.6)
        // Ni un compás largo de «B por arriba» (Club largo) encima del drop de A: su acorde no suena antes del cambio.
        val padIn = firstOn(l.pad, l.blockSec, 20.0)
        assertTrue("el acorde de B suena a los $padIn s", padIn >= 16.0)
    }

    @Test
    fun theVoiceOfBWaitsUntilTheMusicOfAHasGone() {
        val l = render(28_000L, 0.62f)
        // La «guitarra» de A se ha ido cuando está 30 dB por debajo de lo que sonaba al empezar.
        val guitarStart = l.guitar.take(25).average()
        val guitarGone = l.guitar.indexOfFirst { it < guitarStart - 30.0 } * l.blockSec
        val voiceBIn = firstOn(l.voiceB, l.blockSec, 26.0)
        assertTrue("la guitarra de A se va a los $guitarGone s", guitarGone > 0.0)
        assertTrue("la voz de B entra a los $voiceBIn s, con la guitarra de A aún sonando (se va a los $guitarGone s)", voiceBIn >= guitarGone - 0.1)
        assertTrue("la voz de B tiene que entrar en el cruce ($voiceBIn s)", voiceBIn < 28.0)
    }

    // Ronda 19 (13/12), Faint → Beggin' en Club: «no arreglaste lo que te dije». Allí el DJ elige el mashup con la voz de
    // B sobre la instrumental de A (B canta desde su entrada; la letra de Faint no está), y el cambio tarde solo se pasó a
    // `main` para el mashup con la voz de A. Con un drop de A dentro, ahora va con la voz de A: A suena con su drop y su voz
    // hasta que decae, y la voz de B espera a que se vaya su música.

    private fun bar(t: Long, lufs: Double, drum: Double, vocal: Double, kick: Double = 0.88) = BarFeature(
        startMs = t, endMs = t + 2_000L, localBpm = bpm, lufs = lufs,
        lowRms = (drum * 0.6).coerceIn(0.05, 0.7), midRms = 0.28, highRms = 0.18, kickSteady = kick, drumEnergy = drum,
        harshness = 0.14, vocalRatio = vocal, vocalPresence = vocal, kickOnBeat = kick, chroma = List(12) { 1f / 12f },
    )

    private fun metrics(id: String, durMs: Long, bars: List<BarFeature>) = AudioMetrics(
        trackId = id, bpm = bpm, bpmConfidence = 0.90, beatPhaseMs = 0L, downbeatPhaseMs = 0L, rmsDb = -10.5,
        integratedLufs = -10.5, keyName = "8A", camelot = "8A", keyConfidence = 0.80, beatStrength = 0.78,
        firstSoundMs = 100L, lastSoundMs = durMs - 400L, outroStartMs = durMs - 8_000L, durationMs = durMs,
        beatGrid = listOf(0L, 40_000L, 80_000L, 120_000L), analyzedMs = durMs, bars = bars, analysisVersion = AudioMetrics.VERSION,
    )

    /** Como Faint: canción entera, puente más tranquilo con subida y un drop hasta casi el final, con poca voz al salir. */
    private fun faintLike(withDrop: Boolean): AudioMetrics {
        val dur = 164_000L
        val bars = (0 until (dur / 2_000L).toInt()).map { i ->
            val t = i * 2_000L
            when {
                t < 112_000L -> bar(t, -9.0, 0.80, 0.45)
                !withDrop -> if (t < dur - 6_000L) bar(t, -9.5, 0.78, 0.12) else bar(t, -18.0, 0.20, 0.04, 0.30)
                t < 120_000L -> bar(t, -17.0, 0.22, 0.10, 0.65)
                t < 126_000L -> bar(t, -13.0, 0.52, 0.10, 0.70)
                t < dur - 6_000L -> bar(t, -8.0, 0.90, 0.12)
                else -> bar(t, -18.0, 0.20, 0.04, 0.30)
            }
        }
        return metrics(if (withDrop) "faint-drop" else "faint-flat", dur, bars)
    }

    private val begginLike = metrics("beggin", 200_000L, (0 until 100).map { i -> bar(i * 2_000L, -9.5, 0.80, 0.60) })

    private fun planWith(a: AudioMetrics) = DjBridgePlanner.plan(
        outgoingDurationMs = a.durationMs, incomingDurationMs = 200_000L, configuredFadeMs = 14_000L,
        outgoingAudio = a, incomingAudio = begginLike, djMode = DjMode.Club, isDjSession = true, stemsAvailable = true,
    )

    @Test
    fun aDropOfAInAMashupWithTheVoiceOfBKeepsAAndChangesLate() {
        // Sin drop, el mismo plan lleva la voz de B sobre la instrumental de A (así sale Faint → Beggin').
        val flat = planWith(faintLike(withDrop = false))
        assertEquals("sin drop: ${flat.reason}", DjBridgeStyle.ClubMashup, flat.style)
        assertEquals("sin drop: ${flat.reason} salida ${flat.cueOutStartMs}–${flat.cueOutEndMs} entra ${flat.entryInMs}", StemTransitionRole.MashupVocalsBOnA, flat.stemRole)
        val a = faintLike(withDrop = true)
        val drops = SongStructure.analyze(a).buildupDrops.filter { it.strength >= 0.5 }
        val p = planWith(a)
        val what = "${p.style} ${p.stemRole} salida ${p.cueOutStartMs}–${p.cueOutEndMs} cambio ${p.bassSwapFrac}; drops ${drops.map { it.dropStartMs }}"
        assertEquals(what, DjBridgeStyle.ClubMashup, p.style)
        val used = p.cueOutEndMs - p.cueOutStartMs
        assertTrue("el drop de A tiene que caer en la primera mitad del mashup: $what",
            drops.any { it.dropStartMs > p.cueOutStartMs + 2_000L && it.dropStartMs < p.cueOutStartMs + used * 0.55 })
        assertEquals("con el drop de A dentro, su voz sigue: $what", StemTransitionRole.MashupVocalsAOnB, p.stemRole)
        assertTrue("el cambio de graves espera a que decaiga el drop: $what", p.bassSwapFrac > 0.42f)
    }

    private companion object {
        const val ORIGIN_A = 100_000L
        const val ORIGIN_B = 0L
        const val BASS_BLOCK_SEC = 0.250
    }
}
