package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Billie Jean → Beat It (12/12, «no me parece buen momento de entrada de B»): Beat It abre con un golpe (el gong) y casi
 * nada hasta los 10,6 s (−25,8 dB, su media es −18,2). Cuando A se va en pocos segundos (corte al acabar la frase o su
 * vinilo), B no puede entrar en el gong: tiene que seguir sonando después.
 *
 * A (100 BPM) canta sin huecos hasta el final, como en `EchoCutReplacementTest`; B (140 BPM, lejos para cuadrar) empieza
 * con un compás fuerte y 4 flojos.
 */
class EntryKeepsPlayingTest {
    private fun sungLine(start: Long, end: Long, text: String, lineEnd: Long = end): Line {
        val words = text.split(' ')
        val step = (end - start) / words.size
        return Line(start, lineEnd, words.mapIndexed { i, w -> Word(start + i * step, start + (i + 1) * step, w, true) }, real = false)
    }

    private fun metrics(id: String, durMs: Long, bpm: Double, level: (Long) -> Pair<Double, Double>): AudioMetrics {
        val bars = (0L until durMs step 2_400L).map { t ->
            val (lufs, drums) = level(t)
            BarFeature(
                startMs = t, endMs = (t + 2_400L).coerceAtMost(durMs), localBpm = bpm, lufs = lufs,
                lowRms = 0.42, midRms = 0.30, highRms = 0.18, kickSteady = 0.85, drumEnergy = drums,
                harshness = 0.12, vocalRatio = 0.15, kickOnBeat = 0.85,
            )
        }
        val beat = (60_000.0 / bpm).toLong()
        return AudioMetrics(
            trackId = id, bpm = bpm, bpmConfidence = 0.90, beatPhaseMs = 0L, downbeatPhaseMs = 0L,
            rmsDb = -11.0, integratedLufs = -11.0, keyName = "A min", camelot = "8A", keyConfidence = 0.8,
            beatStrength = 0.70, firstSoundMs = 200L, lastSoundMs = durMs - 400L, outroStartMs = durMs - 400L,
            durationMs = durMs, beatGrid = (0L until durMs step beat).toList(), analyzedMs = durMs, bars = bars,
        )
    }

    private val a = metrics("a", 200_000L, 100.0) { -11.0 to 0.55 }

    /** El gong: un compás fuerte y luego flojo hasta los 12 s. */
    private val gong = metrics("b", 200_000L, 140.0) { t -> if (t in 2_400L until 12_000L) -25.0 to 0.30 else -11.0 to 0.55 }

    /** Versos de 60 a 150 s y un estribillo que se repite hasta el final: no hay hueco para un fundido. */
    private val linesA = (60_000L until 150_000L step 3_000L).mapIndexed { i, s ->
        sungLine(s, s + 2_600L, "v verso número $i distinto", lineEnd = s + 3_000L)
    } + (0 until 6).flatMap { round ->
        val s = 150_000L + round * 8_000L
        listOf(
            sungLine(s, s + 3_600L, "oh oh esto es el estribillo", lineEnd = s + 4_000L),
            sungLine(s + 4_000L, s + 7_600L, "y aquí se repite otra vez", lineEnd = s + 8_000L),
        )
    }

    /**
     * Como Beat It: el gong es la única entrada «con pegada» (batería ≥ 0,45) de su ventana; el resto suena, pero con
     * menos batería.
     */
    private val gongAlone = metrics("b", 200_000L, 140.0) { t ->
        when (t) {
            in 0L until 2_400L -> -11.0 to 0.55
            in 2_400L until 12_000L -> -25.0 to 0.30
            else -> -12.0 to 0.40
        }
    }

    private fun plan(b: AudioMetrics, stems: Boolean) = DjBridgePlanner.plan(
        outgoingDurationMs = 200_000L, incomingDurationMs = 200_000L, configuredFadeMs = 10_000L,
        outgoingAudio = a, incomingAudio = b, outgoingLyrics = Lyrics.Synced(linesA, "t"), djMode = DjMode.Normal,
        stemsAvailable = stems,
    )

    private fun assertBKeepsPlaying(spec: DjBridgeSpec, b: AudioMetrics) {
        // El compás de B en el que entra y los dos siguientes (como `keepsPlaying`). El de la entrada puede ser flojo si el
        // siguiente ya es B a su volumen: entrar un compás antes del ritmo.
        val bars = b.bars.filter { it.endMs > spec.entryInMs + 200L }.take(3)
        val pickup = bars.size > 1 && bars[0].startMs <= spec.entryInMs + 200L && bars[1].lufs >= -12.0
        val quiet = (if (pickup) bars.drop(1) else bars).filter { it.lufs < -20.0 }
        assertTrue(
            "${spec.style} (${spec.reason}): B entra en ${spec.entryInMs} ms y luego cae (compases flojos en ${quiet.map { it.startMs }})",
            quiet.isEmpty(),
        )
    }

    @Test
    fun theCutAtTheEndOfAPhraseDoesNotEnterBOnItsGong() {
        val spec = plan(gong, stems = false)
        // Sin mezcla posible, el corte al acabar la frase pasa a vinilo; B entra por donde entraba el corte.
        assertEquals("${spec.reason} · ${spec.tempoNote}", DjBridgeStyle.BrakeCut, spec.style)
        assertBKeepsPlaying(spec, gong)
    }

    /**
     * Beat It en una lista (render del 12/12): el vinilo ya no entraba en el gong, sino a 2,03 s, justo al empezar su
     * compás más flojo (−25,8 dB, 7,6 por debajo de su media). Se miraban los dos compases de después, que pasaban por
     * poco. El compás en el que entra B también cuenta si está casi callado (flojo y sin su batería), salvo que sea el
     * de justo antes de que B llegue a su volumen.
     */
    @Test
    fun theBarWhereBEntersCountsToo() {
        // Compases como los del principio de Beat It: gong, el más flojo, cuatro de intro sin apenas batería y el ritmo.
        val levels = listOf(
            -17.9 to 0.56, -25.8 to 0.27, -20.8 to 0.40, -22.6 to 0.34, -23.3 to 0.35, -24.5 to 0.33,
        ) + List(20) { -16.5 to 0.75 }
        val keeps = keepsPlayingOn(levels, 1_730L)
        assertFalse("en el gong", keeps(0L))
        assertFalse("al empezar el compás más flojo", keeps(1_730L))
        assertFalse("en la intro, que se va apagando", keeps(2 * 1_730L))
        assertTrue("un compás antes del ritmo", keeps(5 * 1_730L))
        assertTrue("cuando entra el ritmo", keeps(6 * 1_730L))
    }

    /** Ditto → ETA en una lista: ETA abre 5,5 dB por debajo de su media, pero con toda su batería. Ahí B sí puede entrar. */
    @Test
    fun aSoftStartWithItsBeatIsStillAnEntry() {
        val levels = listOf(-18.5 to 0.53, -16.7 to 0.52, -17.8 to 0.51, -16.7 to 0.55) + List(30) { -12.5 to 0.55 }
        assertTrue(keepsPlayingOn(levels, 1_778L)(0L))
    }

    /** `keepsPlaying` sobre compases de [barMs] con (volumen, batería) [levels], con sus medias. */
    private fun keepsPlayingOn(levels: List<Pair<Double, Double>>, barMs: Long): (Long) -> Boolean {
        val bars = levels.mapIndexed { i, (lufs, drums) ->
            BarFeature(
                startMs = i * barMs, endMs = (i + 1) * barMs, localBpm = 135.0, lufs = lufs,
                lowRms = 0.42, midRms = 0.30, highRms = 0.18, kickSteady = 0.85, drumEnergy = drums,
                harshness = 0.12, vocalRatio = 0.15, kickOnBeat = 0.85,
            )
        }
        val avgLufs = bars.map { it.lufs }.average()
        val avgDrum = bars.map { it.drumEnergy }.average()
        return { entryMs -> DjBridgePlanner.keepsPlaying(bars, entryMs, avgLufs, avgDrum) }
    }

    @Test
    fun withStemsBDoesNotEnterOnItsGongEither() {
        // Con stems hay más caminos: la voz de A sobre la entrada de B pedía una entrada «con pegada» y el gong lo era (en
        // Beat It, DJ normal y Club). Aquí gana el vinilo; ese camino se comprueba con Beat It en la escucha.
        val spec = plan(gongAlone, stems = true)
        assertBKeepsPlaying(spec, gongAlone)
    }
}
