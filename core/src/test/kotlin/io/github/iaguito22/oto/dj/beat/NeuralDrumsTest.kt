package io.github.iaguito22.oto.dj.beat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** «Golpe en cada pulso» sobre la rejilla de la IA, con el espectro del modelo. */
class NeuralDrumsTest {
    private val beats = (0 until 64).map { 200L + 500L * it } // 120 BPM, 16 compases de 4

    private fun bars(n: Int = 16) = (0 until n).map { beats[4 * it] to (if (4 * it + 4 < beats.size) beats[4 * it + 4] else beats.last() + 500L) }

    @Test fun `compás con golpe en al menos 3 de sus 4 pulsos`() {
        val hit = BooleanArray(64) { true }
        hit[1] = false // compás 0: falta uno → vale
        hit[4] = false; hit[5] = false // compás 1: faltan dos → no
        for (k in 8 until 16) hit[k] = false // compases 2 y 3: nada
        val golpe = NeuralDrums.bars(beats, BeatDrums(hit), bars())
        assertEquals(listOf(true, false, false, false, true), golpe.toList().take(5))
    }

    @Test fun `un compás suelto sin golpe no se rellena`() {
        // Ronda 6 (11/12): sobraban tramos, no faltaban; el relleno ya no compensa.
        val hit = BooleanArray(64) { true }
        for (k in 20 until 24) hit[k] = false // compás 5
        val golpe = NeuralDrums.bars(beats, BeatDrums(hit), bars())
        assertFalse(golpe[5])
        assertTrue(golpe[4] && golpe[6])
    }

    /** Bombos (55 Hz que caen rápido) en cada pulso durante 16 s y luego 16 s de un bajo sostenido que cambia de nota. */
    private fun spec(): BeatLogMel {
        val rate = BeatLogMel.SAMPLE_RATE
        val spec = BeatLogMel()
        val n = rate * 34
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val v = if (t < 16.2) {
                val ph = ((t - 0.2) % 0.5 + 0.5) % 0.5
                0.7 * exp(-ph * 30.0) * sin(2 * PI * 55.0 * ph) + 0.05 * sin(2 * PI * 440.0 * t)
            } else {
                val note = if (((t / 0.5).toInt()) % 2 == 0) 55.0 else 73.4
                0.4 * sin(2 * PI * note * t) + 0.05 * sin(2 * PI * 440.0 * t)
            }
            spec.push(v.toFloat())
        }
        spec.finish()
        return spec
    }

    @Test fun `del espectro, golpe donde hay bombos y nada en el bajo sostenido`() {
        val beatsMs = (0 until 66).map { 200L + 500L * it }
        val d = NeuralDrums.analyze(spec(), beatsMs)
        val barList = (0 until 16).map { beatsMs[4 * it] to beatsMs[4 * it + 4] }
        val golpe = NeuralDrums.bars(beatsMs, d, barList)
        assertTrue(golpe.toList().take(8).joinToString(), golpe.take(8).all { it })
        assertTrue(golpe.toList().drop(9).joinToString(), golpe.drop(9).none { it })
    }

    /** 16 s de ataques solo en medios-agudos (una guitarra o una voz a 2 kHz en cada pulso) y luego 16 s de bombos. */
    private fun midAttacksThenKicks(): BeatLogMel {
        val rate = BeatLogMel.SAMPLE_RATE
        val spec = BeatLogMel()
        for (i in 0 until rate * 34) {
            val t = i.toDouble() / rate
            val ph = ((t - 0.2) % 0.5 + 0.5) % 0.5
            val v = if (t < 16.2) {
                // Ataque de 20 ms, como una voz o una guitarra; un ataque instantáneo es un clic que suena en todas las bandas.
                0.3 * minOf(1.0, ph / 0.02) * exp(-ph * 12.0) * (sin(2 * PI * 2000.0 * t) + sin(2 * PI * 3100.0 * t))
            } else {
                0.7 * exp(-ph * 30.0) * sin(2 * PI * 55.0 * ph)
            }
            spec.push((v + 0.05 * sin(2 * PI * 440.0 * t)).toFloat())
        }
        spec.finish()
        return spec
    }

    @Test fun `ataques solo en medios-agudos no son golpe`() {
        // Ronda 6 (11/12): Iago dijo «no» a casi todos los tramos que se marcaban por voces, guitarras o sintes en medios.
        val beatsMs = (0 until 66).map { 200L + 500L * it }
        val d = NeuralDrums.analyze(midAttacksThenKicks(), beatsMs)
        val barList = (0 until 16).map { beatsMs[4 * it] to beatsMs[4 * it + 4] }
        val golpe = NeuralDrums.bars(beatsMs, d, barList)
        assertTrue(golpe.toList().take(8).joinToString(), golpe.take(8).none { it })
        assertTrue(golpe.toList().drop(9).joinToString(), golpe.drop(9).all { it })
    }
}
