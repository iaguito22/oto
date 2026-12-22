package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Mejoras de las transiciones que eligió Iago el 22/12 y el estirado nuevo ([DjStretch]). */
class TransitionUpgradesTest {
    private val sr = 48_000

    private fun tone(hz: Double, seconds: Double, gain: Double = 0.4) =
        FloatArray((seconds * sr).toInt() * 2) { (gain * sin(2 * PI * hz * (it / 2) / sr)).toFloat() }

    /** Frecuencia media por cruces por cero (canal izquierdo) en `[from, to)`. */
    private fun hz(x: FloatArray, from: Int, to: Int): Double {
        val up = (from + 1 until to).filter { x[(it - 1) * 2] < 0f && x[it * 2] >= 0f }
        return (up.size - 1) * sr.toDouble() / (up.last() - up.first())
    }

    private fun rms(x: FloatArray, from: Int, n: Int): Double {
        var e = 0.0
        for (i in from until from + n) e += x[i * 2] * x[i * 2]
        return sqrt(e / n)
    }

    // ── Estirado ────────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun stretchComesBackToTheExactSource() {
        val rnd = Random(3)
        val src = tone(220.0, 6.0).also { for (i in it.indices) it[i] += (rnd.nextFloat() - 0.5f) * 0.2f }
        val frames = src.size / 2
        val speed = FloatArray(frames) { i -> if (i < 2 * sr) 1.06f else if (i < 4 * sr) 1.06f - 0.06f * (i - 2 * sr) / (2f * sr) else 1f }
        val out = DjDsp.timeStretchStereo(src, sr, speed)
        val shift = frames - out.size / 2
        var worst = 0f
        // Desde 0,3 s después de llegar a 1× hasta el final: la canción, muestra a muestra.
        for (i in out.size / 2 - (1.7 * sr).toInt() until out.size / 2) for (ch in 0..1) worst = maxOf(worst, abs(out[i * 2 + ch] - src[(i + shift) * 2 + ch]))
        assertTrue("diferencia $worst", worst < 1e-4f)
    }

    @Test
    fun stretchKeepsPitchLevelAndTheStart() {
        val src = tone(440.0, 4.0)
        for (ratio in listOf(0.94f, 1.05f)) {
            val out = DjDsp.timeStretchStereo(src, sr, FloatArray(src.size / 2) { ratio })
            assertEquals("duración a $ratio", src.size / 2 / ratio, (out.size / 2).toFloat(), 2f)
            assertEquals("tono a $ratio", 440.0, hz(out, sr / 2, 3 * sr), 0.5)
            val levels = (sr / 2 until 3 * sr step sr / 100).map { rms(out, it, sr / 50) }
            assertTrue("temblor a $ratio: ${levels.min()}–${levels.max()}", levels.max() / levels.min() < 1.03)
            assertEquals("arranque entero a $ratio", 0.4 / sqrt(2.0), rms(out, 0, sr / 50), 0.03)
        }
    }

    @Test
    fun stretchDoesNotDoubleTheHits() {
        val rnd = Random(5)
        val src = FloatArray(4 * sr * 2)
        for (hit in 0 until 8) for (k in 0 until sr / 50) {
            val v = ((rnd.nextFloat() - 0.5f) * exp(-k / (0.003 * sr))).toFloat()
            val at = (sr / 4 + hit * sr / 2 + k) * 2
            src[at] = v; src[at + 1] = v
        }
        val out = DjDsp.timeStretchStereo(src, sr, FloatArray(src.size / 2) { 0.94f })
        for (hit in 0 until 8) {
            val at = ((sr / 4 + hit * sr / 2) / 0.94).toInt()
            val near = rms(out, at - sr / 200, sr / 50).let { it * it * (sr / 50) }
            val around = rms(out, maxOf(0, at - sr / 10), sr / 5).let { it * it * (sr / 5) }
            assertTrue("golpe $hit: ${near / around}", near / around > 0.75)
        }
    }

    @Test
    fun stretchKeepsTheShapeAndThePlaceOfEveryKick() {
        // Bombo con chasquido y un acorde debajo. Girar solo las fases dejaba el cuerpo del bombo hasta 8 ms lejos de su
        // chasquido (y lo oye quien mezcla dos bombos a la vez); WSOLA lo movía entero hasta 9,5 ms.
        val src = tone(330.0, 10.0, 0.05)
        val period = 60.0 / 124.0
        val kick = FloatArray((0.09 * sr).toInt()) { i ->
            val t = i.toDouble() / sr
            (sin(2 * PI * 60.0 * t) * (1 - t / 0.09) * 0.6 + sin(2 * PI * 1_500.0 * t) * exp(-t / 0.015) * 0.3).toFloat()
        }
        val hits = generateSequence(0.4) { it + period }.takeWhile { it < 9.5 }.toList()
        for (h in hits) for (i in kick.indices) { val f = (h * sr).toInt() + i; src[f * 2] += kick[i]; src[f * 2 + 1] += kick[i] }
        for (ratio in listOf(0.94, 1.06)) {
            val out = DjDsp.timeStretchStereo(src, sr, FloatArray(src.size / 2) { ratio.toFloat() })
            for (h in hits.drop(1).dropLast(1)) {
                val at = (h * sr / ratio).toInt()
                var best = -1.0; var lag = 0
                for (l in -600..600 step 4) {
                    var xy = 0.0; var xx = 0.0; var yy = 0.0
                    for (i in kick.indices) { val y = out[(at + l + i) * 2]; xy += kick[i] * y; xx += kick[i] * kick[i]; yy += y * y }
                    val c = xy / sqrt(xx * yy)
                    if (c > best) { best = c; lag = l }
                }
                assertTrue("a $ratio, golpe de ${"%.2f".format(h)} s: parecido ${"%.2f".format(best)}, a ${lag / 48.0} ms", best > 0.93 && abs(lag) <= 3 * 48)
            }
        }
    }

    @Test
    fun pitchShiftMovesOneSemitoneAndKeepsTheLength() {
        val src = tone(440.0, 3.0)
        val up = DjDsp.pitchShiftStereo(src, sr, 1)
        assertEquals(src.size, up.size)
        assertEquals(466.16, hz(up, sr / 2, 2 * sr), 0.6)
        assertEquals(415.30, hz(DjDsp.pitchShiftStereo(src, sr, -1), sr / 2, 2 * sr), 0.6)
        assertArrayEquals(src, DjDsp.pitchShiftStereo(src, sr, 0), 0f)
    }

    // ── El «1» del compás ───────────────────────────────────────────────────────────────────────────────────────

    private fun metrics(
        id: String, bpm: Double, downs: List<Long> = emptyList(), camelot: String = "8A", conf: Double = 0.6,
        bars: List<BarFeature> = emptyList(), durMs: Long = 200_000L,
    ) = AudioMetrics(
        trackId = id, bpm = bpm, bpmConfidence = 0.9, beatPhaseMs = 0L, downbeatPhaseMs = 0L, rmsDb = -10.5, integratedLufs = -10.5,
        keyName = camelot, camelot = camelot, keyConfidence = conf, beatStrength = 0.78, firstSoundMs = 100L, lastSoundMs = durMs - 400L,
        outroStartMs = durMs - 24_000L, durationMs = durMs, beatGrid = emptyList(), analyzedMs = durMs, bars = bars,
        analysisVersion = AudioMetrics.VERSION, downbeats = downs,
    )

    @Test
    fun aDownbeatOutOfCountMovesToTheRealOne() {
        // Highway to Hell (116 BPM): la IA pierde pulsos en 7,7–8,6 s y sus «1» de antes quedan dos pulsos fuera.
        val beat = 60_000.0 / 116.0
        val steady = (0 until 12).map { 10_202L + Math.round(it * 4 * beat) }
        val b = metrics("hth", 116.0, listOf(2_913L, 5_067L, 7_200L) + steady)
        val fixed = DjBridgePlanner.countedDownbeat(5_067L, b)
        assertNotNull(fixed)
        assertEquals(6_064.0, fixed!!.toDouble(), 15.0)
        assertNull("ya en su sitio", DjBridgePlanner.countedDownbeat(10_202L, b))
        assertNull("sin sitio en la ventana", DjBridgePlanner.countedDownbeat(5_067L, b, lo = 5_000L, hi = 5_500L))
        assertNull("no es un «1»", DjBridgePlanner.countedDownbeat(5_500L, b))
    }

    @Test
    fun aSteadyOrUnclearCountStays() {
        val beat = 500.0
        val steady = (0 until 20).map { Math.round(it * 4 * beat) }
        assertNull(DjBridgePlanner.countedDownbeat(4_000L, metrics("a", 120.0, steady)))
        // Cada «1» a una distancia distinta: no hay a quién hacer caso.
        val messy = listOf(0L, 2_000L, 4_500L, 6_000L, 8_500L, 10_000L, 12_500L, 14_000L)
        assertNull(DjBridgePlanner.countedDownbeat(0L, metrics("a", 120.0, messy)))
    }

    // ── Drop de A entero ────────────────────────────────────────────────────────────────────────────────────────

    private fun bar(k: Int, lufs: Double = -10.0, low: Double = 0.3, drums: Double = 0.6, chroma: List<Float> = List(12) { 1f / 12f }) = BarFeature(
        startMs = k * 2_000L, endMs = (k + 1) * 2_000L, localBpm = 120.0, lufs = lufs, lowRms = low, midRms = 0.28, highRms = 0.18,
        kickSteady = 0.85, drumEnergy = drums, harshness = 0.14, vocalRatio = 0.3, vocalPresence = 0.3, kickOnBeat = 0.85, chroma = chroma,
    )

    /** A: drop de ocho compases (60–75) y después calma. B: intro floja y parte fuerte desde el compás 14. */
    private val dropA = (0 until 100).map { if (it in 60..67) bar(it) else bar(it, lufs = -18.0, low = 0.05, drums = 0.3) }
    private val strongB = (0 until 100).map { if (it < 14) bar(it, lufs = -16.0, drums = 0.35) else bar(it) }
    private val drops = listOf(BuildupDrop(112_000L, 120_000L, 120_000L, 0.8, false))

    private fun cut(swap: Float, barsB: List<BarFeature> = strongB, entry: Long = 8_000L) = DjBridgePlanner.dropCut(
        drops, dropA, barsB, startOut = 112_000L, len = 28_000L, ratioA = 1.0, ratioB = 1.0, entryIn = entry, swapFrac = swap,
        beatA = 500.0, minStartA = 60_000L, durA = 200_000L,
    )

    @Test
    fun theWholeDropPlaysAndBStartsAtItsStrongPart() {
        // El cambio caía en 126 s, a mitad del drop (120–136 s).
        val c = cut(0.5f)!!
        assertEquals("el cruce es el drop entero y dos compases", 120_000L, c.startOutMs)
        assertEquals(20_000L, c.lenMs)
        val swapA = c.startOutMs + (c.lenMs * c.swapFrac).toLong()
        assertEquals("la base cambia al acabar el drop", 136_000.0, swapA.toDouble(), 5.0)
        assertEquals("y ahí cae la parte fuerte de B", 28_000.0, c.entryInMs + c.lenMs * c.swapFrac.toDouble(), 5.0)
    }

    @Test
    fun withoutACutDropOrAStrongPartNothingChanges() {
        assertNull("el cambio va antes del drop", cut(0.15f))
        assertNull("el cambio va después del drop", cut(0.95f))
        assertNull("B floja hasta muy tarde", cut(0.5f, barsB = (0 until 100).map { if (it < 60) bar(it, lufs = -16.0, drums = 0.35) else bar(it) }))
    }

    @Test
    fun withTheSlamEverythingOfBEntersAtOnce() {
        val l = DjBridgeRenderer.Layers(sr, 500.0, 16 * sr, 20 * sr, slam = true)
        assertEquals(16 * sr, l.bass)
        assertEquals(l.bass, l.drumsIn)
        assertEquals(l.bass, l.musicIn)
        assertEquals("la música de A se va con el cambio", 0f, l.aMusic(l.bass, l.musicIn), 0f)
        assertEquals(1f, l.aMusic(l.bass - l.beat, l.musicIn), 0f)
        val usual = DjBridgeRenderer.Layers(sr, 500.0, 8 * sr, 20 * sr)
        assertTrue("sin él, por capas", usual.bass < usual.drumsIn && usual.drumsIn < usual.musicIn)
    }

    // ── Relevo suave ────────────────────────────────────────────────────────────────────────────────────────────

    private fun mash(linesA: List<LongRange>, linesB: List<LongRange>, swap: Float = 0.24f) = DjBridgeSpec(
        style = DjBridgeStyle.ClubMashup, preRollStartMs = 96_000L, cueOutStartMs = 100_000L, cueOutEndMs = 120_000L, entryInMs = 0L,
        dryBResumeMs = 28_000L, transitionDurationMs = 20_000L, bpmA = 120.0, bpmB = 120.0, bassSwapFrac = swap, useStems = true,
        stemRole = StemTransitionRole.MashupVocalsAOnB, vocalLinesAMs = linesA, vocalLinesBMs = linesB, introLoopAtBMs = 8_000L, introLoopCellMs = 4_000L,
    )

    @Test
    fun softRelayNeedsAPhraseEndCloseKeysAndAQuietB() {
        val a = metrics("a", 120.0, camelot = "8A")
        val b = metrics("b", 120.0, camelot = "8B")
        val phrase = listOf(101_000L..106_000L, 106_200L..111_000L)
        val late = listOf(18_000L..22_000L)
        val soft = DjBridgePlanner.withSoftRelay(mash(phrase, late), a, b)
        assertTrue(soft.softRelay)
        assertEquals("sin bucle de la intro", -1L, soft.introLoopAtBMs)
        assertFalse("B canta pronto", DjBridgePlanner.withSoftRelay(mash(phrase, listOf(9_000L..12_000L)), a, b).softRelay)
        assertFalse("tonos lejos", DjBridgePlanner.withSoftRelay(mash(phrase, late), a, metrics("b", 120.0, camelot = "12A")).softRelay)
        val runOn = listOf(101_000L..106_000L, 106_200L..111_000L, 111_300L..117_000L)
        assertFalse("la estrofa de A sigue", DjBridgePlanner.withSoftRelay(mash(runOn, late), a, b).softRelay)
        assertFalse("con un drop de A", DjBridgePlanner.withSoftRelay(mash(phrase, late, swap = 0.6f), a, b).softRelay)
        assertFalse("sin la letra de B no se sabe", DjBridgePlanner.withSoftRelay(mash(phrase, emptyList()), a, b).softRelay)
    }

    // ── Tonos ───────────────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun theVoiceOfAMovesASemitoneOnlyWhenItSolvesTheClash() {
        fun shift(a: String, b: String, conf: Double = 0.6) =
            DjBridgePlanner.voiceShiftFor(metrics("a", 120.0, camelot = a, conf = conf), metrics("b", 120.0, camelot = b, conf = conf))
        assertEquals("Bad Romance → Mami Chula", 1, shift("12A", "7A"))
        assertEquals(-1, shift("7A", "12A"))
        assertEquals("ya pegan", 0, shift("8A", "9A"))
        assertEquals("tres pasos no chocan", 0, shift("8A", "11A"))
        assertEquals("tono dudoso", 0, shift("12A", "7A", conf = 0.3))
        val spec = mash(emptyList(), emptyList())
        val a = metrics("a", 120.0, camelot = "12A"); val b = metrics("b", 120.0, camelot = "7A")
        assertEquals(1, DjBridgePlanner.withVoiceShift(spec, a, b).voiceShiftA)
        val bOnA = spec.copy(stemRole = StemTransitionRole.MashupVocalsBOnA)
        assertSame("con la voz de B sobre A (La Favorita) no se toca nada", bOnA, DjBridgePlanner.withVoiceShift(bOnA, a, b))
    }

    @Test
    fun onlyTheVoiceIsShiftedAndOnlyAfterTheBaseChanges() {
        val voice = tone(440.0, 12.0)
        // Un hueco en la voz a los 5 s, cerca del cambio de base (4,8 s del cruce, que empieza en 0).
        for (i in 5 * sr until 5 * sr + sr / 5) { voice[i * 2] = 0f; voice[i * 2 + 1] = 0f }
        val inst = tone(110.0, 12.0)
        val spec = mash(emptyList(), emptyList()).copy(cueOutStartMs = 0L, cueOutEndMs = 20_000L, voiceShiftA = 1)
        val stems = SeparatedStems(voice, inst, sr)
        val out = DjBridgeRenderer.withShiftedVoice(stems, spec, 0L)
        assertSame(inst, out.instrumental)
        assertArrayEquals(voice.copyOf(5 * sr * 2), out.vocals.copyOf(5 * sr * 2), 0f)
        assertEquals(466.16, hz(out.vocals, 6 * sr, 10 * sr), 0.6)
        assertSame("sin desplazamiento, los mismos stems", stems, DjBridgeRenderer.withShiftedVoice(stems, spec.copy(voiceShiftA = 0), 0L))
    }

    @Test
    fun siteHarmonyTellsAMatchFromAClash() {
        fun chord(vararg notes: Int) = List(12) { if (it in notes) 1f else 0.6f }
        val a = (0 until 20).map { bar(it, chroma = chord(0, 4, 7)) }
        val b = (0 until 20).map { bar(it, chroma = if (it < 8) chord(1, 6, 10) else chord(0, 4, 7)) }
        val clash = DjBridgePlanner.siteHarmony(a, b, 0L, 12_000L, 0L, 12_000L)!!
        val match = DjBridgePlanner.siteHarmony(a, b, 0L, 12_000L, 16_000L, 12_000L)!!
        assertTrue("choca $clash, pega $match", clash < 0.0 && match > 0.95)
        assertNull(DjBridgePlanner.siteHarmony(a.map { it.copy(chroma = emptyList()) }, b, 0L, 12_000L, 0L, 12_000L))
    }

    // ── Listas y radio ──────────────────────────────────────────────────────────────────────────────────────────

    @Test
    fun theVoiceMixIsCutToWholeBars() {
        assertEquals(6_000L, DjBridgePlanner.withinBars(6_000L, 8_000L, 500.0))
        assertEquals(8_000L, DjBridgePlanner.withinBars(16_000L, 9_500L, 500.0))
        assertEquals("al menos dos compases", 8_000L, DjBridgePlanner.withinBars(16_000L, 5_000L, 1_000.0))
    }

    @Test
    fun inListsTheSeparatedVoiceNeitherLengthensNorSkips() {
        val bars = (0 until 100).map { bar(it, chroma = List(12) { k -> if (k in listOf(0, 4, 7)) 1f else 0.3f }) }
        val downs = bars.map { it.startMs }
        val a = metrics("a", 120.0, downs, bars = bars); val b = metrics("b", 120.0, downs, bars = bars)
        fun plan(stems: Boolean) = DjTransitionPlanner.plan(
            outgoingDurationMs = 200_000L, configuredFadeMs = 10_000L, outgoingAudio = a, incomingAudio = b, autoLength = true,
            incomingDurationMs = 200_000L, isDjSession = false, stemsAvailable = stems,
        ).bridgeSpec!!
        val plain = plan(false)
        val voiced = plan(true)
        val limit = maxOf(plain.transitionDurationMs, DjTransitionPlanner.LIST_VOICE_MIX_MS)
        assertTrue("sin voz ${plain.transitionDurationMs} ms, con ella ${voiced.transitionDurationMs} ms", voiced.transitionDurationMs <= limit)
        // Ni se come el final de A ni el principio de B (con un compás de margen por el ajuste al «1»).
        assertTrue(voiced.cueOutStartMs >= plain.cueOutStartMs - DjTransitionPlanner.LIST_VOICE_SKIP_MS - 2_000L)
        assertTrue(voiced.entryInMs <= plain.entryInMs + DjTransitionPlanner.LIST_VOICE_SKIP_MS + 2_000L)
    }
}
