package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Iago, 12/12 (escucha 8782, su único 5: La Favorita → Feel This Moment en Club): «hay un sweep al cambio de instrumental,
 * creo que viene de B, y queda muy bien… podríamos hacerlo artificialmente para otras canciones». Era de B: la subida de
 * ruido de Feel This Moment antes de su base (12,4–14,3 s) cayó, por suerte, en el compás de antes de que entrara su música.
 * Se probó a poner uno artificial si B no lo traía, y en la escucha a ciegas 8785 (12/12) nunca ganó a la misma mezcla sin
 * él (sin barrido 2, con barrido 0, igual 2): ya no se pone. Lo que queda es notar la subida de B, que hace que A suelte su
 * instrumental de golpe como en La Favorita.
 *
 * A es un grave (110 Hz) y B lleva bombo y bajo, platos a 9 kHz y un acorde (523 Hz): entre 3 y 6,5 kHz no suena nada
 * de las canciones, así que lo que se mide ahí es el barrido.
 */
class RiserTest {
    private val sr = 48_000
    private val bpm = 124.0
    private val beat = (60.0 / bpm * sr).toInt()

    private fun trackA(seconds: Double): Pair<FloatArray, SeparatedStems> {
        val frames = (seconds * sr).toInt()
        val inst = FloatArray(frames * 2) { (sin(2.0 * PI * 110.0 * (it / 2) / sr) * 0.3).toFloat() }
        return inst.copyOf() to SeparatedStems(FloatArray(frames * 2), inst, sr)
    }

    /** B con su propia subida de ruido en `[riserFrom, riserTo)` (frames de B), si se pide. */
    private fun trackB(seconds: Double, riserFrom: Int = -1, riserTo: Int = -1): Pair<FloatArray, SeparatedStems> {
        val frames = (seconds * sr).toInt()
        val inst = FloatArray(frames * 2)
        var seed = 0x2545F491
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val inBeat = f % beat
            val kick = exp(-inBeat.toDouble() / (0.045 * sr)) * sin(2.0 * PI * 54.0 * inBeat / sr) * 0.35
            val bass = sin(2.0 * PI * 82.0 * t) * 0.2
            val off = (f + beat / 2) % beat
            val hat = if (off < sr / 40) exp(-off.toDouble() / (0.004 * sr)) * sin(2.0 * PI * 9_000.0 * t) * 0.3 else 0.0
            val pad = sin(2.0 * PI * 523.0 * t) * 0.12
            var v = kick + bass + hat + pad
            if (f in riserFrom until riserTo) {
                seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
                val u = (f - riserFrom).toDouble() / (riserTo - riserFrom)
                v += (seed / Int.MAX_VALUE.toDouble()) * 0.25 * u * u
            }
            inst[f * 2] = v.toFloat(); inst[f * 2 + 1] = v.toFloat()
        }
        return inst.copyOf() to SeparatedStems(FloatArray(frames * 2), inst, sr)
    }

    /** Nivel (dB) entre 3 y 6,5 kHz por medio pulso (Goertzel con ventana en cuatro frecuencias, canal medio). */
    private fun sweepLevel(pcm: FloatArray, from: Int, to: Int, freqs: DoubleArray = doubleArrayOf(3_000.0, 4_000.0, 5_200.0, 6_500.0)): DoubleArray {
        val win = beat / 2
        val n = (to - from) / win
        return DoubleArray(n) { b ->
            var sum = 0.0
            for (hz in freqs) {
                val coeff = 2.0 * cos(2.0 * PI * hz / sr)
                var s1 = 0.0
                var s2 = 0.0
                for (k in 0 until win) {
                    val f = from + b * win + k
                    // Hann: sin ella, los graves (A a 110 Hz, B a 82 Hz) se cuelan en la banda.
                    val w = 0.5 - 0.5 * cos(2.0 * PI * k / win)
                    val x = 0.5 * (pcm[f * 2] + pcm[f * 2 + 1]) * w
                    val s0 = x + coeff * s1 - s2
                    s2 = s1; s1 = s0
                }
                sum += (s1 * s1 + s2 * s2 - coeff * s1 * s2) / win
            }
            10.0 * log10(sum + 1e-12)
        }
    }

    private fun spec(style: DjBridgeStyle, role: StemTransitionRole, durMs: Long) = DjBridgeSpec(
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
        bpmA = bpm,
        bpmB = bpm,
        bassSwapFrac = 0.30f,
        cutoffStartHz = 65f,
        cutoffEndHz = 2_400f,
        echoDelayMs = 241.9,
        reverbRoom = 0.48f,
        incomingGainMatch = 1f,
        beatAligned = true,
        useStems = role != StemTransitionRole.None,
        stemRole = role,
    )

    /** Dónde entra la música de B (frames del cruce) con el cambio de graves en [swapFrac] del cruce. */
    private fun musicIn(swapFrac: Float, durMs: Long): Int {
        val frames = (durMs * sr / 1000L).toInt()
        return DjBridgeRenderer.Layers(sr, 60_000.0 / bpm, (swapFrac * (frames - 1)).roundToInt(), frames).musicIn
    }

    private fun checkNoSweep(name: String, spec: DjBridgeSpec, swapFrac: Float) {
        val (mixA, stA) = trackA(45.0)
        val (mixB, stB) = trackB(45.0)
        val r = DjBridgeRenderer.renderSliceBridge(spec, mixA, ORIGIN_A, mixB, ORIGIN_B, stemsA = stA, stemsB = stB)
        val near = r.preRollFrames + musicIn(swapFrac, spec.transitionDurationMs)
        val from = near - 6 * beat
        val levels = sweepLevel(r.stereoPcm, from, near + 6 * beat)
        // El cambio, donde de verdad entra la música de B: el primer medio pulso con su acorde entero.
        val pad = sweepLevel(r.stereoPcm, from, near + 6 * beat, doubleArrayOf(523.0))
        val change = pad.indices.first { pad[it] >= pad.max() - 1.0 }
        val shown = levels.joinToString(" ") { "%.0f".format(it) } + " / acorde " + pad.joinToString(" ") { "%.0f".format(it) }
        // Antes del cambio no sube nada en esa banda (con el barrido subía más de 20 dB).
        // (los dos primeros medios pulsos son silencio, antes de que empiece el puente).
        val early = (2 until 6).maxOf { levels[it] }
        val late = (change - 4 until change).maxOf { levels[it] }
        assertTrue("$name: hay barrido: $shown", late <= early + 6.0)
        assertFalse("$name: nota «${r.note}»", r.note.contains("barrido"))
    }

    @Test
    fun clubMashupAddsNoSweepIntoBsMusic() {
        checkNoSweep("ClubMashup voz A", spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsAOnB, 16_000L), 0.30f)
        // Mashup inverso: el cambio de graves va al cuarto compás (16 s a 124 BPM: 4 × 1,935 s / 16 s).
        checkNoSweep("ClubMashup voz B", spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsBOnA, 16_000L),
            (4 * 4 * 60.0 / bpm / 16.0).toFloat())
    }

    @Test
    fun beatMatchWithStemsAddsNoSweepIntoBsMusic() =
        checkNoSweep("Cuadre de beats", spec(DjBridgeStyle.BeatMatchLongMix, StemTransitionRole.None, 16_000L), 0.30f)

    @Test
    fun bBringingItsOwnRiseIsStillNoticed() {
        val s = spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsAOnB, 16_000L)
        val change = musicIn(0.30f, s.transitionDurationMs)
        val bEntry = 4 * sr // entryInMs − ORIGIN_B
        val (mixA, stA) = trackA(45.0)
        val (mixB, stB) = trackB(45.0, riserFrom = bEntry + change - 4 * beat, riserTo = bEntry + change)
        val r = DjBridgeRenderer.renderSliceBridge(s, mixA, ORIGIN_A, mixB, ORIGIN_B, stemsA = stA, stemsB = stB)
        assertFalse("nota «${r.note}»", r.note.contains("barrido al cambio de instrumental"))
        assertTrue("nota «${r.note}»", r.note.contains("B entra con su propia subida"))
    }

    private companion object {
        const val ORIGIN_A = 100_000L
        const val ORIGIN_B = 0L
    }
}
