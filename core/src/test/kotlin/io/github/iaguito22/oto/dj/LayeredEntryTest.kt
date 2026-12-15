package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin

/**
 * Entrada de B por capas (escucha a ciegas del 11/12: ganó 5 de 5). Iago, en In the End (Club): «cuando debería sonar
 * solo el bajo suena también frecuencias muy agudas». Medido: los platos de B (+20–30 dB por encima de 6 kHz) entraban un
 * compás antes que sus graves, sobre un tramo de A con casi solo graves. En la escucha del 12/12 (tres órdenes a ciegas)
 * ganó 3 de 5 el de los graves primero, los golpes un compás después y el resto otro compás más tarde.
 * Aquí A es solo un grave (110 Hz) y B lleva bombo y bajo (82 Hz), platos (9 kHz, a contratiempo) y un acorde (523 Hz);
 * sin voces.
 */
class LayeredEntryTest {
    private val sr = 48_000
    private val bpm = 124.0
    private val beat = (60.0 / bpm * sr).toInt()

    private fun trackA(seconds: Double): Pair<FloatArray, SeparatedStems> {
        val frames = (seconds * sr).toInt()
        val inst = FloatArray(frames * 2) { (sin(2.0 * PI * 110.0 * (it / 2) / sr) * 0.3).toFloat() }
        return inst.copyOf() to SeparatedStems(FloatArray(frames * 2), inst, sr)
    }

    private fun trackB(seconds: Double): Pair<FloatArray, SeparatedStems> {
        val frames = (seconds * sr).toInt()
        val inst = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val t = f.toDouble() / sr
            val inBeat = f % beat
            val kick = exp(-inBeat.toDouble() / (0.045 * sr)) * sin(2.0 * PI * 54.0 * inBeat / sr) * 0.35
            val bass = sin(2.0 * PI * 82.0 * t) * 0.2
            val off = (f + beat / 2) % beat
            val hat = if (off < sr / 40) exp(-off.toDouble() / (0.004 * sr)) * sin(2.0 * PI * 9_000.0 * t) * 0.3 else 0.0
            val pad = sin(2.0 * PI * 523.0 * t) * 0.12
            val v = (kick + bass + hat + pad).toFloat()
            inst[f * 2] = v; inst[f * 2 + 1] = v
        }
        return inst.copyOf() to SeparatedStems(FloatArray(frames * 2), inst, sr)
    }

    /** Nivel (dB) del tono [hz] por pulso (Goertzel sobre el canal medio). */
    private fun perBeat(pcm: FloatArray, from: Int, to: Int, hz: Double): DoubleArray {
        val n = (to - from) / beat
        val coeff = 2.0 * cos(2.0 * PI * hz / sr)
        return DoubleArray(n) { b ->
            var s1 = 0.0
            var s2 = 0.0
            for (k in 0 until beat) {
                val f = from + b * beat + k
                val x = 0.5 * (pcm[f * 2] + pcm[f * 2 + 1])
                val s0 = x + coeff * s1 - s2
                s2 = s1; s1 = s0
            }
            10.0 * log10((s1 * s1 + s2 * s2 - coeff * s1 * s2) / beat + 1e-12)
        }
    }

    /** Primer pulso en el que [levels] llega a 6 dB de su máximo (media amplitud). */
    private fun onset(levels: DoubleArray): Int = levels.max().let { top -> levels.indexOfFirst { it >= top - 6.0 } }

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

    private fun check(name: String, spec: DjBridgeSpec) {
        val (mixA, stA) = trackA(45.0)
        val (mixB, stB) = trackB(45.0)
        val r = DjBridgeRenderer.renderSliceBridge(spec, mixA, ORIGIN_A, mixB, ORIGIN_B, stemsA = stA, stemsB = stB)
        val from = r.preRollFrames
        val to = r.preRollFrames + (spec.transitionDurationMs * sr / 1000L).toInt()
        val bassB = onset(perBeat(r.stereoPcm, from, to, 82.0))
        val hats = onset(perBeat(r.stereoPcm, from, to, 9_000.0))
        val pad = onset(perBeat(r.stereoPcm, from, to, 523.0))
        // Primero los graves de B; sus golpes, un compás después (un pulso de margen: cada capa sube en el pulso de antes).
        assertTrue("$name: platos de B en el pulso $hats, graves en el $bassB", hats >= bassB + 3)
        // Su acorde, otro compás después: por capas, no todo junto.
        assertTrue("$name: acorde de B en el pulso $pad, platos en el $hats", pad >= hats + 3)
    }

    @Test
    fun clubMashupBringsBassThenDrumsThenMusicOfB() {
        check("ClubMashup voz A", spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsAOnB, 16_000L))
        check("ClubMashup voz B", spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsBOnA, 16_000L))
    }

    @Test
    fun beatMatchWithStemsBringsBassThenDrumsThenMusicOfB() =
        check("Cuadre de beats", spec(DjBridgeStyle.BeatMatchLongMix, StemTransitionRole.None, 16_000L))

    @Test
    fun onlyTheLayeredStretchIsSplit() {
        // Separar golpes y resto cuesta ~4 MB por segundo: solo el tramo en el que llevan ganancias distintas (un mashup de
        // 28 s entero dejó sin memoria al banco de escucha, 11/12). Desde el 12/12 el tramo llega hasta que la música de A
        // acaba de irse (dos compases tras entrar la de B): unos 17 pulsos.
        val beatFrames = (60.0 / bpm * sr).toInt()
        val l = DjBridgeRenderer.Layers(sr, 60_000.0 / bpm, 12 * beatFrames, 28 * sr)
        assertEquals("los golpes de B, un compás después de sus graves", l.bass + 4 * l.beat, l.drumsIn)
        assertEquals("su resto, otro compás después", l.bass + 8 * l.beat, l.musicIn)
        assertTrue("tramo separado de ${(l.splitTo - l.splitFrom) / beatFrames} pulsos", l.splitTo - l.splitFrom <= 18 * beatFrames)
        assertTrue(l.splitFrom <= l.bass - l.beat && l.splitTo >= l.musicIn)
    }

    /**
     * Iago, 12/12 (escucha 8782): «la instrumental de A se va muy bruscamente», «el beat de A corta muy brusco, se podía
     * mantener con la letra de B mientras entra», «se corta muy brusco el cambio de instrumentales». A soltaba sus golpes con
     * los graves y su música en un solo pulso. Ahora sus golpes de arriba siguen hasta que entran los de B y su música se
     * funde con la de B durante dos compases. Los graves siguen cambiando en un pulso: dos bajos a la vez emborronan.
     */
    @Test
    fun aLetsGoOfItsInstrumentalSlowly() {
        val l = DjBridgeRenderer.Layers(sr, 60_000.0 / bpm, 12 * beat, 28 * sr)
        val bar = 4 * l.beat
        assertEquals("graves de A fuera en el cambio", 0f, l.down(l.bass, l.bass), 1e-4f)
        assertTrue("golpes de A a mitad del compás del cambio: ${l.aDrums(l.bass + bar / 2)}", l.aDrums(l.bass + bar / 2) > 0.4f)
        assertEquals("golpes de A fuera cuando ya están los de B", 0f, l.aDrums(l.drumsIn), 1e-4f)
        assertTrue("música de A un compás después de entrar la de B: ${l.aMusic(l.musicIn + bar, l.musicIn)}", l.aMusic(l.musicIn + bar, l.musicIn) > 0.3f)
        assertEquals("música de A fuera dos compases después", 0f, l.aMusic(l.musicIn + 2 * bar, l.musicIn), 1e-4f)
        assertTrue("los golpes se separan mientras dura la música de A", l.splitTo >= l.musicIn + 2 * bar)
    }

    /**
     * Iago, 12/12: «el DJ Club me lo imagino con transiciones aún más largas, de más de 1 min». En un cruce largo, antes
     * del cambio de graves A no suena sola: B entra por arriba (sin graves ni voz), primero sus agudos y luego sus medios,
     * subiendo poco a poco. Sus graves siguen esperando al cambio.
     */
    @Test
    fun aLongClubMashupBringsBInFromAboveBeforeTheSwap() {
        val durMs = 48_000L
        val s = spec(DjBridgeStyle.ClubMashup, StemTransitionRole.MashupVocalsAOnB, durMs).copy(bassSwapFrac = 0.40f)
        val (mixA, stA) = trackA(70.0)
        val (mixB, stB) = trackB(70.0)
        val r = DjBridgeRenderer.renderSliceBridge(s, mixA, ORIGIN_A, mixB, ORIGIN_B, stemsA = stA, stemsB = stB)
        val from = r.preRollFrames
        val frames = (durMs * sr / 1000L).toInt()
        val swap = DjBridgeRenderer.Layers(sr, 60_000.0 / bpm, (0.40f * (frames - 1)).toInt(), frames).bass
        val to = from + swap - beat
        val bass = perBeat(r.stereoPcm, from, to, 82.0)
        val hats = perBeat(r.stereoPcm, from, to, 9_000.0)
        val pad = perBeat(r.stereoPcm, from, to, 523.0)
        val n = hats.size
        val full = perBeat(r.stereoPcm, from + swap + 12 * beat, from + swap + 16 * beat, 9_000.0).average()
        // Los agudos de B suben desde el principio: a la mitad del tramo ya están cerca de su nivel de después.
        assertTrue("platos de B al empezar ${hats[1]} dB, a la mitad ${hats[n / 2]} dB", hats[n / 2] >= hats[1] + 12.0)
        assertTrue("platos de B a la mitad ${hats[n / 2]} dB frente a ${full} dB con todo", hats[n / 2] >= full - 6.0)
        // Sus medios, después: en el primer cuarto casi nada; al final del tramo, ya suenan.
        assertTrue("acorde de B en el primer cuarto ${pad[n / 8]} dB, al final ${pad[n - 2]} dB", pad[n - 2] >= pad[n / 8] + 12.0)
        // Y sus graves, nada hasta el cambio.
        val bassAfter = perBeat(r.stereoPcm, from + swap + 4 * beat, from + swap + 8 * beat, 82.0).average()
        assertTrue("graves de B antes del cambio ${bass.max()} dB frente a ${bassAfter} dB después", bass.max() <= bassAfter - 20.0)
        assertTrue("nota «${r.note}»", r.note.contains("B entra por arriba"))
    }

    /**
     * Iago, 12/12: La Favorita → Feel This Moment en Club (su único 5, «era perfecta») no debe cambiar. Ahí B entraba con
     * su propia subida y su drop, y A soltaba su instrumental de golpe. Con B en un drop, A lo sigue haciendo así.
     */
    @Test
    fun aLetsGoAtOnceWhenBDropsIn() {
        val l = DjBridgeRenderer.Layers(sr, 60_000.0 / bpm, 12 * beat, 28 * sr, dropB = true)
        val bar = 4 * l.beat
        assertEquals(0f, l.aDrums(l.bass), 1e-4f)
        assertEquals(0f, l.aDrums(l.bass + bar / 2), 1e-4f)
        assertEquals(0f, l.aMusic(l.musicIn, l.musicIn), 1e-4f)
        assertEquals(l.down(l.musicIn - l.beat / 2, l.musicIn), l.aMusic(l.musicIn - l.beat / 2, l.musicIn), 1e-6f)
        assertTrue("sin el fundido, el tramo separado acaba en la música de B", l.splitTo <= l.musicIn + 1)
    }

    private companion object {
        const val ORIGIN_A = 100_000L
        const val ORIGIN_B = 0L
    }
}
