package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pulso continuo en DJ Club (club41/club42, 13/12). Escucha de la ronda 38: 512 → Caramelo (Remix) sacó un 2 («falta
 * juego») con B sola y sin ritmo varios compases después de irse la base de A; el montaje que repetía dos compases de A
 * bajo B hasta que llegaba su ritmo sacó un 5. Con la misma salida y el pulso de B en seguida (512 → Una Nota) fue un 5.
 *
 * A a 120 BPM y B a 124 BPM. A: bombo en cada pulso y un grave de [A_BASS] Hz en toda la canción, con poca voz
 * (compases repetibles). B: una intro sin bombo ni graves (un acorde de [B_PAD] Hz) hasta [B_GROOVE_MS] y luego su bombo y
 * su grave de [B_BASS] Hz. Se mide el audio renderizado antes y después de que llegue el pulso.
 */
class ClubPulseLoopTest {
    private val sr = 48_000
    private val bpm = 120.0
    private val beat = (60.0 / bpm * sr).toInt()

    private fun bars(durMs: Long, bpm: Double, vocal: Double, pulseFromMs: Long): List<BarFeature> {
        val out = ArrayList<BarFeature>()
        val bar = (4 * 60_000.0 / bpm).toLong()
        var t = 0L
        while (t < durMs) {
            val pulse = t >= pulseFromMs
            out += BarFeature(
                startMs = t, endMs = (t + bar).coerceAtMost(durMs), localBpm = bpm, lufs = if (pulse) -10.5 else -13.0,
                lowRms = if (pulse) 0.45 else 0.05, midRms = 0.28, highRms = 0.18, kickSteady = if (pulse) 0.85 else 0.12,
                drumEnergy = if (pulse) 0.82 else 0.30, harshness = 0.14, vocalRatio = vocal, vocalPresence = vocal,
                kickOnBeat = if (pulse) 0.85 else 0.30, chroma = List(12) { 1f / 12f },
            )
            t += bar
        }
        return out
    }

    private fun metrics(id: String, bpm: Double, durMs: Long, vocal: Double, pulseFromMs: Long) = AudioMetrics(
        trackId = id, bpm = bpm, bpmConfidence = 0.90, beatPhaseMs = 0L, downbeatPhaseMs = 0L, rmsDb = -10.5,
        integratedLufs = -10.5, keyName = "8A", camelot = "8A", keyConfidence = 0.80, beatStrength = 0.78,
        firstSoundMs = 100L, lastSoundMs = durMs - 400L, outroStartMs = durMs - 24_000L, durationMs = durMs,
        beatGrid = List((durMs * bpm / 60_000).toInt()) { (it * 60_000 / bpm).toLong() }, analyzedMs = durMs, bars = bars(durMs, bpm, vocal, pulseFromMs),
        analysisVersion = AudioMetrics.VERSION,
    )

    private val a = metrics("pulso-a", bpm, DUR_A, 0.30, 0L)

    private fun plan(b: AudioMetrics): DjBridgeSpec {
        val short = DjBridgeSpec(
            style = DjBridgeStyle.ClubMashup, cueOutStartMs = 180_000L, cueOutEndMs = 194_000L,
            preRollStartMs = 174_000L, preRollMs = 6000L, entryInMs = 0L, transitionDurationMs = 14_000L,
            bpmA = bpm, bpmB = 124.0, tempoMatchRatio = bpm / 124.0, dryBResumeMs = 20_000L,
            useStems = true, stemRole = StemTransitionRole.MashupVocalsBOnA,
        )
        return DjBridgePlanner.withPulseLoop(short, a, b, a.bars)
    }

    private fun tone(hz: Double, f: Int) = sin(2.0 * PI * hz * f / sr)

    private fun kick(f: Int): Double {
        val inBeat = f % beat
        return exp(-inBeat.toDouble() / (0.045 * sr)) * sin(2.0 * PI * 54.0 * inBeat / sr) * 0.35
    }

    /** A desde [ORIGIN_A]: instrumental (bombo + grave) y una voz suave de [A_VOICE] Hz en la primera mitad de cada compás. */
    private fun trackA(): Pair<FloatArray, SeparatedStems> {
        val frames = ((DUR_A - ORIGIN_A) * sr / 1000L).toInt()
        val inst = FloatArray(frames * 2)
        val voc = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val g = f + (ORIGIN_A * sr / 1000L).toInt()
            val i = (kick(g) + tone(A_BASS, g) * 0.3).toFloat()
            val v = if (g % (4 * beat) < 2 * beat) (tone(A_VOICE, g) * 0.08).toFloat() else 0f
            inst[f * 2] = i; inst[f * 2 + 1] = i
            voc[f * 2] = v; voc[f * 2 + 1] = v
        }
        return FloatArray(frames * 2) { inst[it] + voc[it] } to SeparatedStems(voc, inst, sr)
    }

    /** B desde 0: intro con solo un acorde hasta [grooveMs]; después bombo y grave. */
    private fun trackB(grooveMs: Long): Pair<FloatArray, SeparatedStems> {
        val frames = (65_000L * sr / 1000L).toInt()
        val groove = (grooveMs * sr / 1000L).toInt()
        val inst = FloatArray(frames * 2)
        val voc = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val i = (tone(B_PAD, f) * 0.12 + if (f >= groove) kick(f) + tone(B_BASS, f) * 0.3 else 0.0).toFloat()
            inst[f * 2] = i; inst[f * 2 + 1] = i
        }
        return FloatArray(frames * 2) { inst[it] + voc[it] } to SeparatedStems(voc, inst, sr)
    }

    /** Nivel (dB) del tono [hz] en `[from, from + len)` (Goertzel sobre el canal medio). */
    private fun level(pcm: FloatArray, from: Int, len: Int, hz: Double): Double {
        val coeff = 2.0 * cos(2.0 * PI * hz / sr)
        var s1 = 0.0
        var s2 = 0.0
        for (k in 0 until len) {
            val f = from + k
            if (f * 2 + 1 >= pcm.size) break
            val x = 0.5 * (pcm[f * 2] + pcm[f * 2 + 1])
            val s0 = x + coeff * s1 - s2
            s2 = s1; s1 = s0
        }
        return 10.0 * log10((s1 * s1 + s2 * s2 - coeff * s1 * s2) / len + 1e-12)
    }

    private fun render(spec: DjBridgeSpec, grooveMs: Long): RenderedDjBridge {
        val (mixA, stA) = trackA()
        val (mixB, stB) = trackB(grooveMs)
        return DjBridgeRenderer.renderSliceBridge(spec, mixA, ORIGIN_A, mixB, 0L, stemsA = stA, stemsB = stB)
    }

    @Test
    fun theBaseOfAKeepsGoingUntilThePulseOfBArrives() {
        val b = metrics("pulso-b", 124.0, DUR_B, 0.45, B_GROOVE_MS)
        val spec = plan(b)
        assertEquals("estilo: ${spec.reason}", DjBridgeStyle.ClubMashup, spec.style)
        val r = render(spec, B_GROOVE_MS)
        val crossEnd = r.preRollFrames + (spec.transitionDurationMs * sr / 1000L).toInt()
        // El pulso de B en el WAV: B ya va a su velocidad de siempre si hace falta; se mide desde el ms de B.
        val grooveAt = r.preRollFrames + (((B_GROOVE_MS - spec.entryInMs) / spec.tempoMatchRatio) * sr / 1000.0).roundToInt()
        val ref = level(r.stereoPcm, r.preRollFrames - 2 * 4 * beat, 4 * beat, A_BASS)
        // Entre el final del cruce y el último compás antes del pulso de B, el grave de A sigue (a menos de 6 dB del de antes).
        var bar = crossEnd
        var checked = 0
        while (bar + 4 * beat <= grooveAt - 4 * beat) {
            val l = level(r.stereoPcm, bar, 4 * beat, A_BASS)
            assertTrue("grave de A a ${"%.1f".format(ref - l)} dB en ${"%.1f".format(bar.toDouble() / sr)} s (pulso de B en " +
                "${"%.1f".format(grooveAt.toDouble() / sr)} s, cruce hasta ${"%.1f".format(crossEnd.toDouble() / sr)} s)", l >= ref - 6.0)
            bar += 4 * beat
            checked++
        }
        assertTrue("compases sin pulso de B tras el cruce: $checked", checked >= 1)
        // Con el pulso de B, A ya no está.
        val after = level(r.stereoPcm, grooveAt + beat / 4, 4 * beat, A_BASS)
        assertTrue("grave de A a ${"%.1f".format(ref - after)} dB con el pulso de B", after <= ref - 30.0)
    }

    @Test
    fun withThePulseOfBRightAwayTheBridgeDoesNotHoldA() {
        // Control (512 → Una Nota): B trae su pulso desde que entra; la base de A se va dentro del cruce, como siempre.
        val b = metrics("pulso-b0", 124.0, DUR_B, 0.45, 0L)
        val spec = plan(b)
        assertEquals("estilo: ${spec.reason}", DjBridgeStyle.ClubMashup, spec.style)
        val r = render(spec, 0L)
        val crossEnd = r.preRollFrames + (spec.transitionDurationMs * sr / 1000L).toInt()
        val ref = level(r.stereoPcm, r.preRollFrames - 2 * 4 * beat, 4 * beat, A_BASS)
        val after = level(r.stereoPcm, crossEnd + beat / 4, 4 * beat, A_BASS)
        assertTrue("grave de A a ${"%.1f".format(ref - after)} dB tras el cruce", after <= ref - 30.0)
    }

    @Test
    fun silenceDoesNotCountAsPulseWhenTheMedianIsZero() {
        val silent = a.bars.map { it.copy(kickSteady = 0.0, lowRms = 0.0, kickOnBeat = 0.0) }
        assertTrue(DjBridgePlanner.pulseBars(silent).none { it })
    }

    @Test
    fun protectDropIntroAndMissingStems() {
        val b = metrics("pulso-b", 124.0, DUR_B, 0.45, B_GROOVE_MS)
        val spec = plan(b)
        assertEquals(B_GROOVE_MS, spec.pulseLoopUntilBMs)
        assertTrue(DjBridgeRenderer.transitionStemWindows(spec).first.first < spec.loopCellStartMs)
        assertTrue(spec.dryBResumeMs >= B_GROOVE_MS + spec.postRollMs)
        val plain = spec.copy(pulseLoopFromMs = -1L, pulseLoopUntilBMs = -1L, loopCellStartMs = -1L, loopCellMs = 0L)
        fun checkUnchanged(input: DjBridgeSpec, track: AudioMetrics = b) {
            assertEquals(input, DjBridgePlanner.withPulseLoop(input, a, track, a.bars))
        }
        checkUnchanged(plain.copy(cueOutStartMs = 166_000L, transitionDurationMs = 28_000L),
            metrics("pulso-largo", 124.0, DUR_B, 0.45, 38_700L))
        checkUnchanged(plain, b.copy(dropMs = B_GROOVE_MS))
        checkUnchanged(plain.copy(introLoopAtBMs = 0L, introLoopCellMs = 4000L))
        checkUnchanged(plain.copy(useStems = false))
        checkUnchanged(plain, b.copy(bars = emptyList()))
    }

    /**
     * Ronda 44 (14/12): Virtual Diva → El Merengue sacó 3,5 («se hace corta») con B sola y sin golpe ~6 compases tras el
     * cruce: su intro cantada, una subida de 2 compases y el drop. El pulso de B llega con su drop principal y por eso no
     * había bucle. El montaje que dejaba la base de A hasta ese drop ganó con 4,5. Si antes de la subida quedan 2 compases
     * o más de B en calma, A no suelta la base; si la subida de B llena el hueco, el silencio es de B y A se va.
     */
    @Test
    fun aCalmIntroBeforeTheDropOfBKeepsTheBaseOfA() {
        val compasB = (4 * 60_000.0 / 124.0).toLong()
        val dropAt = 12 * compasB
        val b = metrics("pulso-drop", 124.0, DUR_B, 0.45, dropAt).copy(dropMs = dropAt)
        val plain = plan(b).copy(pulseLoopFromMs = -1L, pulseLoopUntilBMs = -1L, loopCellStartMs = -1L, loopCellMs = 0L)
        fun withRise(riseFrom: Long) = DjBridgePlanner.withPulseLoop(plain, a, b, a.bars,
            listOf(BuildupDrop(buildupStartMs = riseFrom, buildupEndMs = dropAt, dropStartMs = dropAt, strength = 0.9, hasHeavyVocals = false)))
        // Intro en calma (3 compases de B tras irse el ritmo de A) y subida de 2 compases: A sigue hasta un compás antes
        // del drop (ronda 45, Iago: «quitar la instrumental de A un compás antes de meter la de B, para que no choquen y
        // haya más incertidumbre»; con el bucle hasta el mismo drop, «el final es brusco»).
        val calm = withRise(dropAt - 2 * compasB)
        assertEquals("bucle hasta un compás antes del drop de B", dropAt - Math.round(240_000.0 / 124.0), calm.pulseLoopUntilBMs)
        assertTrue(calm.loopCellMs > 0L && calm.pulseLoopFromMs > 0L)
        // La subida de B empieza cuando se va el ritmo de A: el hueco es de B y no se rellena.
        assertEquals(plain, withRise(14_000L))
        // Sin subida reconocida, como antes: el drop principal no se rellena.
        assertEquals(plain, DjBridgePlanner.withPulseLoop(plain, a, b, a.bars))
    }

    /**
     * El bucle es el instrumental separado de A: si A canta en todos sus compases (Virtual Diva, ronda 44), la celda sale
     * de compases con pulso aunque no sean repetibles con la mezcla entera. Con compases repetibles, se usan esos primero.
     */
    @Test
    fun aSungOutroStillLoopsItsInstrumental() {
        val b = metrics("pulso-b", 124.0, DUR_B, 0.45, B_GROOVE_MS)
        val sung = metrics("pulso-a-canta", bpm, DUR_A, 0.60, 0L)
        val plain = plan(b).copy(pulseLoopFromMs = -1L, pulseLoopUntilBMs = -1L, loopCellStartMs = -1L, loopCellMs = 0L)
        val looped = DjBridgePlanner.withPulseLoop(plain, sung, b, loopableA = emptyList())
        // Sin drop de B en su llegada: el bucle llega hasta su pulso, como en Dutty Love → Caramelo (ronda 45, un 5).
        assertEquals("bucle hasta el pulso de B", B_GROOVE_MS, looped.pulseLoopUntilBMs)
        assertTrue(looped.loopCellStartMs in 0L until looped.pulseLoopFromMs)
        // Con compases repetibles, la misma celda que antes.
        assertEquals(plan(b), DjBridgePlanner.withPulseLoop(plain, a, b, a.bars))
    }

    companion object {
        const val DUR_A = 200_000L
        const val DUR_B = 200_000L
        const val ORIGIN_A = 145_000L
        const val B_GROOVE_MS = 19_350L
        const val A_BASS = 110.0
        const val A_VOICE = 330.0
        const val B_PAD = 261.6
        const val B_BASS = 73.4
    }
}
