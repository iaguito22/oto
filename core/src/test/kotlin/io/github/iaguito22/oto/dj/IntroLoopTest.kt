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
 * Bucle de la intro de B en el mashup con la voz de A. Iago, 12/12 (Payphone → How Long): «me fliparía loop de la
 * instrumental de B del principio, y que el beat no entrara mientras suena la otra letra de A». La voz de A sigue sola
 * sobre la intro de B sin golpes, que se repite si A no ha acabado; los golpes de B vuelven en el primer «1» después de
 * su última palabra y su verso no empieza antes.
 *
 * A canta (330 Hz) hasta 12 s dentro del cruce de 16 s; su instrumental es un grave de 110 Hz con bombo. B (120 BPM, compases de
 * 2 s) tiene bombo, platos (9 kHz, a contratiempo), bajo (82 Hz) y un acorde (261,6 Hz) desde el principio; entra en su
 * segundo 4 y su verso empieza en el 8 (dos compases de intro), con una voz que sube 30 Hz en cada compás para saber en
 * qué compás real de B está cada trozo.
 */
class IntroLoopTest {
    private val sr = 48_000
    private val bpm = 120.0
    private val beat = (60.0 / bpm * sr).toInt()
    private val bar = beat * 4

    private fun tone(hz: Double, f: Int) = sin(2.0 * PI * hz * f / sr)

    /**
     * A: voz en versos de 3,8 s (con 200 ms de respiro) hasta 12 s después de [CUE_A]; instrumental, un grave y un bombo
     * en la misma rejilla que B (sin él, el ajuste de fase de los bombos movería B al azar).
     */
    private fun trackA(lines: List<LongRange> = linesA): Pair<FloatArray, SeparatedStems> {
        val frames = 60 * sr
        val inst = FloatArray(frames * 2)
        val voc = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val ms = ORIGIN_A + f * 1000L / sr
            val inBeat = f % beat
            val kick = exp(-inBeat.toDouble() / (0.045 * sr)) * sin(2.0 * PI * 54.0 * inBeat / sr) * 0.35
            val i = (tone(110.0, f) * 0.3 + kick).toFloat()
            val v = if (lines.any { ms in it }) (tone(330.0, f) * 0.25).toFloat() else 0f
            inst[f * 2] = i; inst[f * 2 + 1] = i
            voc[f * 2] = v; voc[f * 2 + 1] = v
        }
        return FloatArray(frames * 2) { inst[it] + voc[it] } to SeparatedStems(voc, inst, sr)
    }

    /**
     * B: intro con golpes desde el principio; voz desde [VERSE_B], que sube 30 Hz por compás. Con [backing], un coro de
     * [BACKING_HZ] a media voz en [BACKING_MS], dentro de la celda.
     */
    private fun trackB(backing: Boolean = false, sweep: Boolean = false): Pair<FloatArray, SeparatedStems> {
        val frames = 60 * sr
        val inst = FloatArray(frames * 2)
        val voc = FloatArray(frames * 2)
        val verse = (VERSE_B * sr / 1000L).toInt()
        for (f in 0 until frames) {
            val inBeat = f % beat
            val kick = exp(-inBeat.toDouble() / (0.045 * sr)) * sin(2.0 * PI * 54.0 * inBeat / sr) * 0.35
            val off = (f + beat / 2) % beat
            val hat = if (off < sr / 40) exp(-off.toDouble() / (0.004 * sr)) * tone(9_000.0, f) * 0.3 else 0.0
            val i = (kick + hat + tone(82.0, f) * 0.2 + tone(PAD_HZ, f) * 0.12).toFloat()
            val v = when {
                f >= verse -> (tone(voiceHz((f - verse) / bar), f) * 0.25).toFloat()
                backing && f * 1000L / sr in BACKING_MS -> (tone(BACKING_HZ, f) * 0.125).toFloat()
                else -> 0f
            }
            inst[f * 2] = i; inst[f * 2 + 1] = i
            voc[f * 2] = v; voc[f * 2 + 1] = v
        }
        if (sweep) SweepProbe.track(SweepProbe.B_HZ, ORIGIN_B, 60, amp = 0.2).let { s -> for (k in s.indices) inst[k] += s[k] }
        return FloatArray(frames * 2) { inst[it] + voc[it] } to SeparatedStems(voc, inst, sr)
    }

    private fun voiceHz(barOfVerse: Int) = 400.0 + 30.0 * barOfVerse

    /** Nivel (dB) del tono [hz] en `[from, from + len)` (Goertzel sobre el canal medio). */
    private fun level(pcm: FloatArray, from: Int, len: Int, hz: Double): Double {
        val coeff = 2.0 * cos(2.0 * PI * hz / sr)
        var s1 = 0.0
        var s2 = 0.0
        for (k in 0 until len) {
            val f = from + k
            val x = 0.5 * (pcm[f * 2] + pcm[f * 2 + 1])
            val s0 = x + coeff * s1 - s2
            s2 = s1; s1 = s0
        }
        return 10.0 * log10((s1 * s1 + s2 * s2 - coeff * s1 * s2) / len + 1e-12)
    }

    private fun perBeat(pcm: FloatArray, from: Int, beats: Int, hz: Double) = DoubleArray(beats) { level(pcm, from + it * beat, beat, hz) }

    /** El compás del verso de B que suena en `[from, from + len)`: el de la voz más fuerte. */
    private fun verseBarAt(pcm: FloatArray, from: Int, len: Int): Int = (0..12).maxBy { level(pcm, from, len, voiceHz(it)) }

    private fun spec(
        loop: Boolean,
        entry: Long = ENTRY_B,
        lines: List<LongRange> = linesA,
        dur: Long = DUR,
        cell: Long = 4_000L,
        bpmA: Double = bpm,
    ) = DjBridgeSpec(
        style = DjBridgeStyle.ClubMashup,
        preRollStartMs = CUE_A - 4_000L,
        cueOutStartMs = CUE_A,
        cueOutEndMs = CUE_A + dur,
        entryInMs = entry,
        transitionDurationMs = dur,
        dryBResumeMs = entry + dur + 6_000L,
        preRollMs = 4_000L,
        postRollMs = 4_000L,
        tempoMatchRatio = 1.0,
        outgoingTempoRatio = 1.0,
        bpmA = bpmA,
        bpmB = bpm,
        bassSwapFrac = 0.24f,
        echoDelayMs = 250.0,
        incomingGainMatch = 1f,
        beatAligned = true,
        useStems = true,
        stemRole = StemTransitionRole.MashupVocalsAOnB,
        vocalLinesAMs = lines,
        vocalLinesBMs = (0 until 6).map { (VERSE_B + it * 2_000L)..(VERSE_B + it * 2_000L + 1_800L) },
        verseStartsBMs = listOf(VERSE_B),
        // Las dos rejillas ya cuadran: con los platos a contratiempo, la fase de los bombos podría elegir medio pulso.
        kickShiftRangeMs = -10L..10L,
        introLoopAtBMs = if (loop) VERSE_B else -1L,
        introLoopCellMs = if (loop) cell else 0L,
    )

    private fun render(
        loop: Boolean,
        entry: Long = ENTRY_B,
        lines: List<LongRange> = linesA,
        dur: Long = DUR,
        backing: Boolean = false,
        cell: Long = 4_000L,
        bpmA: Double = bpm,
        sweep: Boolean = false,
    ): RenderedDjBridge {
        val (mixA, stA) = trackA(lines)
        val (mixB, stB) = trackB(backing, sweep)
        return DjBridgeRenderer.renderSliceBridge(
            spec(loop, entry, lines, dur, cell, bpmA), mixA, ORIGIN_A, mixB, ORIGIN_B, stemsA = stA, stemsB = stB,
        )
    }

    @Test
    fun withoutTheLoopTheBeatOfBPlaysUnderTheVoiceOfA() {
        // Lo de antes (para que la prueba de abajo signifique algo): los platos de B ya suenan mientras A canta.
        val r = render(loop = false)
        val hats = perBeat(r.stereoPcm, r.preRollFrames, 32, 9_000.0)
        val top = hats.max()
        assertTrue("sin bucle, platos de B a ${"%.1f".format(top - hats[16])} dB en el pulso 16", hats[16] >= top - 6.0)
    }

    @Test
    fun theVoiceOfASingsOverTheIntroOfBWithoutItsBeat() {
        val r = render(loop = true)
        val from = r.preRollFrames
        val hats = perBeat(r.stereoPcm, from, 36, 9_000.0)
        val pad = perBeat(r.stereoPcm, from, 36, PAD_HZ)
        val voiceA = perBeat(r.stereoPcm, from, 36, 330.0)
        val topHats = hats.max()
        val topPad = pad.max()
        // A canta hasta el pulso 24 (12 s); el resto de B ya está dentro desde el compás de después del cambio de graves.
        val lastA = voiceA.indexOfLast { it >= voiceA.max() - 6.0 }
        assertTrue("A deja de cantar en el pulso $lastA", lastA in 22..24)
        for (b in 12 until lastA) {
            assertTrue("acorde de B a ${"%.1f".format(topPad - pad[b])} dB en el pulso $b", pad[b] >= topPad - 6.0)
            assertTrue("platos de B a ${"%.1f".format(topHats - hats[b])} dB en el pulso $b, A aún canta", hats[b] <= topHats - 12.0)
        }
        // Los golpes vuelven en el primer «1» de B después de la última palabra de A (su rejilla: un «1» cada 4 pulsos).
        val back = (lastA + 1 until 36).first { hats[it] >= topHats - 6.0 }
        assertEquals("los golpes de B vuelven en un «1»", 0, back % 4)
        assertTrue("los golpes de B vuelven en el pulso $back, A acaba en el $lastA", back <= lastA + 6)
    }

    @Test
    fun theVerseOfBWaitsForTheBeatAndStartsFromItsFirstBar() {
        val r = render(loop = true)
        val from = r.preRollFrames
        val hats = perBeat(r.stereoPcm, from, 40, 9_000.0)
        val back = (25 until 40).first { hats[it] >= hats.max() - 6.0 }
        // La voz de B empieza con su primer compás (400 Hz) y no antes de que vuelvan los golpes.
        val voiceB = perBeat(r.stereoPcm, from, 40, voiceHz(0))
        val start = voiceB.indexOfFirst { it >= voiceB.max() - 6.0 }
        assertTrue("el verso de B empieza en el pulso $start, los golpes vuelven en el $back", start >= back)
        assertTrue("el verso de B empieza en el pulso $start, los golpes vuelven en el $back", start <= back + 4)
    }

    @Test
    fun theDryPartOfBContinuesWhereTheLoopedBridgeLeavesIt() {
        // Tras el bucle, B va unos compases por detrás de su reloj: el reproductor debe seguir B desde donde lo deja el
        // puente (`handoffBTrackMs`), no desde donde estaría sin bucle.
        val r = render(loop = true)
        val join = r.dryBStartOffsetFrames
        val before = verseBarAt(r.stereoPcm, join - sr / 8, sr / 8)
        val after = verseBarAt(r.stereoPcm, join, sr / 8)
        assertEquals(
            "compás del verso de B antes y después del empalme (B sigue desde ${r.handoffBTrackMs} ms, empalme en ${join * 1000L / sr} ms, cruce desde ${r.preRollFrames * 1000L / sr} ms)",
            before, after,
        )
        val barOfHandoff = ((r.handoffBTrackMs - VERSE_B) / 2_000L).toInt()
        assertEquals("compás del verso de B en el empalme", barOfHandoff, after)
        assertTrue("B sigue desde ${r.handoffBTrackMs} ms, antes de donde estaría sin bucle", r.handoffBTrackMs < ENTRY_B + DUR - 2_000L)
    }

    @Test
    fun whenASingsAlmostToTheEndBResumesInsideItsLoopAndItsVerseFollows() {
        // Loba → Training Season y What I've Done → OVER MY HEAD (12/12): A canta casi hasta el final y, con las vueltas
        // que hacen falta, el verso de B caería después del cruce; en Payphone → How Long (Club), el «1» de los golpes de
        // B caía unos ms después del final. El bucle sigue: los golpes vuelven con el tramo seco, que sigue B dentro de la
        // celda, y su verso llega en el «1» que toque.
        val lines = linesA + listOf((CUE_A + 12_000L)..(CUE_A + 13_600L))
        // B entra en su segundo 2 (tres compases antes del verso) y el cruce acaba 10 ms antes de un «1» de B.
        val r = render(loop = true, entry = 2_000L, lines = lines, dur = DUR - 10L)
        assertTrue("el bucle se aplica: ${r.note}", r.note.startsWith("bucle de la intro de B"))
        val from = r.preRollFrames
        val hats = perBeat(r.stereoPcm, from, 40, 9_000.0)
        val topHats = hats.max()
        val voiceA = perBeat(r.stereoPcm, from, 40, 330.0)
        val lastA = voiceA.indexOfLast { it >= voiceA.max() - 6.0 }
        assertTrue("A deja de cantar en el pulso $lastA", lastA in 26..28)
        for (b in 12..lastA) {
            assertTrue("platos de B a ${"%.1f".format(topHats - hats[b])} dB en el pulso $b, A aún canta", hats[b] <= topHats - 12.0)
        }
        // El tramo seco empieza a media vuelta 3 de la celda [4 s, 8 s) y sigue B desde ahí: en el empalme, B (que entró en
        // su segundo 2) lleva `2 s + empalme` de su línea alargada, la celda acaba en el 8 y se repite 3 veces.
        val join = r.dryBStartOffsetFrames
        val line = 2_000.0 + (join - from) * 1000.0 / sr
        assertTrue("el empalme cae en la línea de B a $line ms, dentro del bucle", line in 8_000.0..20_000.0)
        assertEquals("B sigue desde ${r.handoffBTrackMs} ms", 4_000.0 + (line - 8_000.0).mod(4_000.0), r.handoffBTrackMs.toDouble(), 40.0)
        val back = (lastA + 1 until 40).first { hats[it] >= topHats - 6.0 }
        assertEquals("los golpes de B vuelven en el pulso $back, el tramo seco empieza en ${(join - from).toDouble() / beat}", 32, back)
        // El verso de B, un compás después (el resto de la intro) y desde su primer compás.
        val voiceB = perBeat(r.stereoPcm, from, 40, voiceHz(0))
        val start = voiceB.indexOfFirst { it >= voiceB.max() - 6.0 }
        assertEquals("el verso de B empieza en el pulso $start", 36, start)
    }

    @Test
    fun theLoopRepeatsTheIntroOfBWithoutItsBackingVoice() {
        // Payphone → How Long (12/12): la voz separada de la intro de B era la mitad de la de su verso (coros o restos) y
        // el bucle se descartaba justo donde Iago lo pidió. Se repite la instrumental de B: su voz vuelve con el verso.
        val lines = linesA + listOf((CUE_A + 12_000L)..(CUE_A + 13_600L))
        val r = render(loop = true, entry = 2_000L, lines = lines, dur = DUR - 10L, backing = true)
        assertTrue("el bucle se aplica: ${r.note}", r.note.startsWith("bucle de la intro de B"))
        // El cruce acaba en la vuelta 3: el final del tramo de B (hasta el empalme) sigue en el bucle, con el coro dentro.
        val from = r.preRollFrames
        val backingVoice = perBeat(r.stereoPcm, from, 40, BACKING_HZ)
        val verse = perBeat(r.stereoPcm, from, 40, voiceHz(0))
        val worst = backingVoice.indices.maxBy { backingVoice[it] }
        assertTrue(
            "coro de B a ${"%.1f".format(verse.max() - backingVoice[worst])} dB del verso en el pulso $worst",
            backingVoice[worst] <= verse.max() - 20.0,
        )
        // Su verso sigue llegando entero, en su «1».
        assertEquals("el verso de B empieza en el pulso", 36, verse.indexOfFirst { it >= verse.max() - 6.0 })
    }

    @Test
    fun aCellAHairShorterThanTwoBarsDoesNotAddALoop() {
        // La celda sale de los «1» de la IA, en ms enteros: 1 ms de menos no puede contar como otra vuelta (el verso de B
        // llegaría 4 s tarde, con la intro sola). Aquí B entra en su segundo 2: su verso (8 s) queda a 6 s y los golpes
        // vuelven a los 14 s, 2 vueltas después.
        val r = render(loop = true, entry = 2_000L, cell = 3_999L)
        assertTrue("el bucle se aplica: ${r.note}", r.note.startsWith("bucle de la intro de B: 2 vueltas"))
        val verse = perBeat(r.stereoPcm, r.preRollFrames, 40, voiceHz(0))
        assertEquals("el verso de B empieza en el pulso", 28, verse.indexOfFirst { it >= verse.max() - 6.0 })
    }

    @Test
    fun theBeatOfBComesBackOnTheBarsOfB() {
        // What I've Done → OVER MY HEAD (12/12): A a 120 BPM y B a 121 sin estirar (están cerca). El «1» de los golpes se
        // contaba con los compases de A (2 000 ms) y no con los de B (1 983,5): en 4 compases, 66 ms de más, una vuelta de
        // más y 4 s de intro sola antes del verso de B. Aquí, A a 119 BPM y B a 120: los golpes y el verso, en el segundo
        // 14 de la línea de B (2 vueltas), no en el 14,07 (3 vueltas).
        val r = render(loop = true, entry = 2_000L, bpmA = 119.0)
        assertTrue("el bucle se aplica: ${r.note}", r.note.startsWith("bucle de la intro de B: 2 vueltas"))
        val verse = perBeat(r.stereoPcm, r.preRollFrames, 40, voiceHz(0))
        assertEquals("el verso de B empieza en el pulso", 28, verse.indexOfFirst { it >= verse.max() - 6.0 })
    }

    @Test
    fun aCutThatJustMissesABarOfBDoesNotLeaveABarOfSilence() {
        // Payphone → How Long (DJ normal, 12/12 por la tarde): A acaba «I'll be sick» y su último verso («Now I'm at a
        // payphone») no cabe en el cruce. El corte iba al final del hueco entre los dos, 0,1 s tarde para el «1» de B: los
        // golpes esperaban un compás entero y quedaban 2 s de intro sola, sin A («mucho silencio»). Aquí A acaba a los
        // 11,05 s y su siguiente verso empieza a los 11,8 s y pasa del final: los golpes, en el «1» de los 12 s.
        val lines = linesA.dropLast(1) + listOf((CUE_A + 8_000L)..(CUE_A + 11_050L), (CUE_A + 11_800L)..(CUE_A + 17_000L))
        val r = render(loop = true, lines = lines)
        assertTrue("el bucle se aplica: ${r.note}", r.note.startsWith("bucle de la intro de B"))
        val hats = perBeat(r.stereoPcm, r.preRollFrames, 36, 9_000.0)
        val back = (20 until 36).first { hats[it] >= hats.max() - 6.0 }
        assertEquals("los golpes de B vuelven en el pulso $back (${r.note})", 24, back)
    }

    @Test
    fun theClockOfBFollowsTheLoop() {
        // La letra de B vuelve atrás con la intro repetida y sigue donde se oye (issue de la letra desfasada en la mezcla).
        val r = render(loop = true, sweep = true)
        assertTrue("el bucle se aplica: ${r.note}", r.note.startsWith("bucle de la intro de B"))
        var worst = 0.0
        var before = 0.0
        var measured = 0
        for (f in (r.audibleSwitchMs * 48).toInt() until r.totalFrames - 4_096 step 2_400) {
            val straight = r.songMsAt(f + 3_100, true) - r.songMsAt(f - 3_100, true)
            if (kotlin.math.abs(straight - 6_200 / 48.0) > 30.0) continue
            val real = SweepProbe.songMsAt(r.stereoPcm, f, SweepProbe.B_HZ, 40_000.0) ?: continue
            measured++
            worst = maxOf(worst, kotlin.math.abs(r.songMsAt(f, true) - real))
            before = maxOf(before, kotlin.math.abs(r.endBTrackMs - (r.totalFrames - f) / 48.0 - real))
        }
        println("LETRA\tbucle de la intro de B\tantes=${before.toInt()} ms\tahora=${worst.toInt()} ms\t($measured medidas)")
        assertTrue("solo $measured medidas", measured > 60)
        assertTrue("$worst ms de error", worst < 50.0)
    }

    private fun planned(
        entry: Long = ENTRY_B,
        firstLine: Long = VERSE_B + 100L,
        style: DjBridgeStyle = DjBridgeStyle.ClubMashup,
        role: StemTransitionRole = StemTransitionRole.MashupVocalsAOnB,
        downbeats: List<Long> = (0 until 30).map { it * 2_000L },
    ): DjBridgeSpec {
        val audio = AudioMetrics(trackId = "b", bpm = bpm, bpmConfidence = 0.9, beatGrid = (0 until 120).map { it * 500L }, downbeats = downbeats)
        val base = spec(loop = false).copy(
            style = style,
            stemRole = role,
            useStems = role != StemTransitionRole.None,
            entryInMs = entry,
            vocalLinesBMs = (0 until 6).map { (firstLine + it * 2_000L)..(firstLine + it * 2_000L + 1_700L) },
        )
        return DjBridgePlanner.withIntroLoop(base, audio)
    }

    @Test
    fun shortLoopCanStartBeforeTheLastSungLineWithoutMovingTheExit() {
        val short = planned().copy(
            cueOutStartMs = 48_000L, cueOutEndMs = 55_500L, transitionDurationMs = 7_500L,
            bpmA = 175.0, outgoingTempoRatio = 1.0, introLoopCellMs = 5_648L,
            vocalLinesAMs = listOf(43_600L..51_250L),
        )
        val lead = DjBridgePlanner.introLeadMs(short, 30_000L)
        assertEquals(10_971L, lead)
        assertEquals(0L, DjBridgePlanner.introLeadMs(short, 40_000L))
        assertEquals(0L, DjBridgePlanner.introLeadMs(short.copy(introLoopAtBMs = -1L), 0L))
        assertEquals(0L, DjBridgePlanner.introLeadMs(short.copy(transitionDurationMs = 16_000L), 0L))
        assertEquals(0L, DjBridgePlanner.introLeadMs(short.copy(vocalLinesAMs = listOf(49_000L..52_000L)), 0L))
    }

    @Test
    fun withoutLyricsOnlyExtendAcrossMeasuredSungBars() {
        val short = planned().copy(
            cueOutStartMs = 148_294L, cueOutEndMs = 155_794L, transitionDurationMs = 7_500L,
            bpmA = 174.927, outgoingTempoRatio = 1.0, tempoMatchRatio = 1.029,
            introLoopCellMs = 5_648L, vocalLinesAMs = emptyList(),
        )
        val bars = listOf(137322L, 138693L, 140065L, 141436L, 142808L, 144179L, 145551L, 146922L, 148294L, 149665L)
            .zipWithNext { a, b -> BarFeature(a, b, drumEnergy = 0.55, vocalPresence = 0.30) }
        assertEquals(10_972L, DjBridgePlanner.introLeadMs(short, 100_000L, bars))
        assertEquals(0L, DjBridgePlanner.introLeadMs(short, 100_000L, bars.drop(1)))
        assertEquals(0L, DjBridgePlanner.introLeadMs(short, 100_000L, bars.map { it.copy(vocalPresence = 0.05) }))
        assertEquals(0L, DjBridgePlanner.introLeadMs(short, 100_000L, bars.map { it.copy(drumEnergy = 0.1) }))
    }

    @Test
    fun thePlanLoopsTheBarsBeforeTheFirstVerseOfB() {
        val two = planned()
        assertEquals("el «1» del verso de B", VERSE_B, two.introLoopAtBMs)
        assertEquals("dos compases de intro antes del verso", 4_000L, two.introLoopCellMs)
        // Si la palabra cae un poco antes del «1» (la letra va con ~0,1 s de margen), el «1» sigue siendo ese.
        assertEquals(VERSE_B, planned(firstLine = VERSE_B - 100L).introLoopAtBMs)
        // Con un solo compás de intro tras la entrada, la celda es ese compás.
        val one = planned(entry = 6_000L)
        assertEquals(VERSE_B, one.introLoopAtBMs)
        assertEquals(2_000L, one.introLoopCellMs)
    }

    @Test
    fun noLoopWhenBEntersSingingOrItIsNotAMashupWithTheVoiceOfA() {
        assertEquals("B entra cantando", -1L, planned(firstLine = ENTRY_B + 200L).introLoopAtBMs)
        assertEquals("sin compás entero de intro", -1L, planned(entry = 7_000L).introLoopAtBMs)
        assertEquals("mashup con la voz de B", -1L, planned(role = StemTransitionRole.MashupVocalsBOnA).introLoopAtBMs)
        assertEquals("cuadre de beats", -1L, planned(style = DjBridgeStyle.BeatMatchLongMix, role = StemTransitionRole.None).introLoopAtBMs)
        assertEquals("sin los «1» de la IA", -1L, planned(downbeats = emptyList()).introLoopAtBMs)
    }

    private companion object {
        const val ORIGIN_A = 100_000L
        const val ORIGIN_B = 0L
        const val CUE_A = ORIGIN_A + 8_000L
        const val DUR = 16_000L
        const val ENTRY_B = 4_000L
        const val VERSE_B = 8_000L
        const val PAD_HZ = 261.6
        const val BACKING_HZ = 620.0
        val BACKING_MS = 5_000L until 7_000L
        val linesA = listOf(
            (CUE_A - 4_000L)..(CUE_A - 200L),
            CUE_A..(CUE_A + 3_800L),
            (CUE_A + 4_000L)..(CUE_A + 7_800L),
            (CUE_A + 8_000L)..(CUE_A + 11_800L),
        )
    }
}
