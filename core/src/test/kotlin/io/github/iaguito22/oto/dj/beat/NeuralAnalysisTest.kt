package io.github.iaguito22.oto.dj.beat

import io.github.iaguito22.oto.dj.AudioAnalyzer
import io.github.iaguito22.oto.dj.analyzePcm16
import io.github.iaguito22.oto.dj.AudioMetrics
import io.github.iaguito22.oto.dj.PhraseMap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * El análisis de Oto con la rejilla de la IA: un modelo falso que da pulsos donde se quiere (a 120 BPM desde los
 * 200 ms, «1» cada 4) sobre un audio con bombos a OTRO sitio. Lo que mande tiene que ser la IA.
 */
class NeuralAnalysisTest {
    private val rate = 44_100
    private val seconds = 60

    @After fun reset() {
        NeuralBeats.factory = null
        AudioAnalyzer.PROBE = null
    }

    /** Bombos a 100 BPM (para que el análisis de envolventes diga otra cosa) y un tono. */
    private fun audio(): ShortArray {
        val n = rate * seconds
        val period = 0.6
        return ShortArray(n * 2) { idx ->
            val t = (idx / 2).toDouble() / rate
            val ph = t % period
            val v = 0.6 * exp(-ph * 25.0) * sin(2 * PI * 55.0 * ph) + 0.1 * sin(2 * PI * 330.0 * t)
            (v * 32767).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private fun fakeModel(frames: Int): ClosableBeatModel {
        val starts = NeuralBeatTracker.chunkStarts(frames).asReversed()
        var call = 0
        return object : ClosableBeatModel {
            override fun run(spect: FloatArray): BeatLogits {
                val start = starts[call++]
                val beat = FloatArray(NeuralBeatTracker.CHUNK) { -5f }
                val down = FloatArray(NeuralBeatTracker.CHUNK) { -5f }
                for (i in 0 until NeuralBeatTracker.CHUNK) {
                    val f = start + i
                    if (f >= 10 && (f - 10) % 25 == 0) {
                        beat[i] = 6f
                        if ((f - 10) % 100 == 0) down[i] = 4f
                    }
                }
                return BeatLogits(beat, down)
            }

            override fun close() {}
        }
    }

    private fun analyze(): AudioMetrics {
        val frames = 1 + (seconds * BeatLogMel.SAMPLE_RATE) / BeatLogMel.HOP
        NeuralBeats.factory = { fakeModel(frames) }
        return AudioAnalyzer.analyzePcm16("ia", audio(), rate, channels = 2)
    }

    @Test fun `tempo, pulsos y unos salen de la IA`() {
        val m = analyze()
        assertEquals(AudioMetrics.VERSION, m.analysisVersion)
        assertEquals(120.0, m.bpm!!, 0.05)
        assertTrue(m.neuralGrid)
        assertTrue(m.beatReliable)
        assertEquals(200L, m.beatGrid.first())
        assertTrue(m.beatGrid.zipWithNext().all { (a, b) -> b - a == 500L })
        assertEquals(200L, m.downbeats.first())
        assertTrue(m.downbeats.zipWithNext().all { (a, b) -> b - a == 2_000L })
        assertEquals(200L, m.beatPhaseMs)
        assertEquals(0, m.downbeatPhase)
    }

    @Test fun `los compases empiezan en los unos de la IA`() {
        val m = analyze()
        val starts = m.bars.map { it.startMs }.filter { it > 0L }
        assertTrue(starts.size >= 25)
        assertEquals(m.downbeats.filter { it >= 500L && it < m.durationMs - 600L }, starts)
        val phrases = PhraseMap.of(m.durationMs, emptyList(), m)
        assertTrue(phrases.beatMs in 499.0..501.0)
    }

    @Test fun `ajustar a pulso y a uno usa la rejilla de verdad`() {
        val m = analyze()
        assertEquals(30_200L, m.snapBeatMs(30_900L, preferDownbeat = true))
        assertEquals(30_700L, m.snapBeatMs(30_900L, preferDownbeat = false))
        // Sin «1» en el rango, el pulso.
        assertEquals(31_200L, m.snapBeatMs(31_100L, minMs = 30_500L, maxMs = 31_500L, preferDownbeat = true))
        assertEquals(30_700.0, m.nearestBeatMs(30_650L)!!, 0.5)
        assertEquals(500.0, m.localPeriodMs(30_000L)!!, 0.5)
    }

    @Test fun `se guarda y se lee igual`() {
        val m = analyze()
        val back = AudioMetrics.fromJson(m.toJson())!!
        assertEquals(m.beatGrid, back.beatGrid)
        assertEquals(m.downbeats, back.downbeats)
        assertTrue(back.neuralGrid)
    }

    @Test fun `sin modelo, el análisis de siempre`() {
        NeuralBeats.factory = null
        val m = AudioAnalyzer.analyzePcm16("sin-ia", audio(), rate, channels = 2)
        assertFalse(m.neuralGrid)
        assertTrue(m.downbeats.isEmpty())
        // Los bombos van a 100 BPM: eso es lo que mide el análisis de envolventes.
        assertTrue("bpm ${m.bpm}", m.bpm != null && abs(m.bpm!! - 100.0) < 1.0)
    }

    @Test fun `si el modelo falla, el análisis de siempre`() {
        NeuralBeats.factory = { error("sin ONNX") }
        val m = AudioAnalyzer.analyzePcm16("roto", audio(), rate, channels = 2)
        assertFalse(m.neuralGrid)
        assertTrue(m.bpm != null)
    }

    /**
     * Rap/reguetón a 120 BPM en la rejilla del modelo falso: 808 largo cada 2 pulsos (casi sin ataque en volumen),
     * caja en 2 y 4 y charles a corcheas. Aquí la curva por bandas tiene el pulso más claro que la lineal.
     */
    private fun rap(): ShortArray {
        val n = rate * seconds
        val beat = 0.5
        return ShortArray(n * 2) { idx ->
            val t = (idx / 2).toDouble() / rate
            val tb = t - 0.2
            var v = 0.0
            if (tb >= 0) {
                val p808 = tb % (2 * beat)
                v += 0.55 * exp(-p808 * 1.2) * sin(2 * PI * 48.0 * p808) * (1 - exp(-p808 * 60.0))
                val beatIdx = (tb / beat).toInt()
                val pb = tb % beat
                if (beatIdx % 2 == 1) v += 0.22 * exp(-pb * 30.0) * sin(2 * PI * 1_900.0 * pb + sin(t * 7_919.0) * 40.0)
                val p8 = tb % (beat / 2)
                v += 0.12 * exp(-p8 * 90.0) * sin(2 * PI * 9_500.0 * p8 + sin(t * 104_729.0) * 60.0)
            }
            v += 0.05 * sin(2 * PI * 330.0 * t)
            (v * 32767).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    @Test fun `con la rejilla de la IA la curva de golpes es la mejor de las dos, como sin atajo`() {
        val frames = 1 + (seconds * BeatLogMel.SAMPLE_RATE) / BeatLogMel.HOP
        val probe = mutableListOf<String>()
        // Con PROBE el análisis corre entero (las dos curvas se comparan) y luego aplica la rejilla de la IA.
        NeuralBeats.factory = { fakeModel(frames) }
        AudioAnalyzer.PROBE = { probe += it }
        val full = AudioAnalyzer.analyzePcm16("rap", rap(), rate, channels = 2)
        AudioAnalyzer.PROBE = null
        NeuralBeats.factory = { fakeModel(frames) }
        val fast = AudioAnalyzer.analyzePcm16("rap", rap(), rate, channels = 2)

        val line = probe.first { it.startsWith("lineal") }
        fun quality(part: String): Double {
            val c = Regex("c=([0-9.,]+)").find(part)!!.groupValues[1].replace(',', '.').toDouble()
            val s = Regex("s=([0-9.,]+)").find(part)!!.groupValues[1].replace(',', '.').toDouble()
            return c * (0.5 + 0.5 * s)
        }
        val (lin, band) = line.split("|").map { quality(it) }
        assertTrue("en este audio gana la curva por bandas: $line", band > lin)
        assertTrue(fast.neuralGrid)
        assertEquals(full.energyCurve, fast.energyCurve)
        assertEquals(full.bars.map { it.drumEnergy }, fast.bars.map { it.drumEnergy })
    }
}
