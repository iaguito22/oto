package io.github.iaguito22.oto.dj.beat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Troceo, picos y corrección de la rejilla de la IA con logits sintéticos (picos donde se quiera). */
class NeuralBeatTrackerTest {
    /** Logits a −5 salvo un pico (forma de triángulo, 3 tramas) en cada trama de [peaks] con su altura. */
    private fun logits(n: Int, peaks: Map<Int, Float>): FloatArray {
        val l = FloatArray(n) { -5f }
        for ((f, h) in peaks) {
            if (f in 0 until n) l[f] = maxOf(l[f], h)
            if (f - 1 in 0 until n) l[f - 1] = maxOf(l[f - 1], h - 3f)
            if (f + 1 in 0 until n) l[f + 1] = maxOf(l[f + 1], h - 3f)
        }
        return l
    }

    /** 120 BPM (25 tramas), «1» cada 4 pulsos desde la trama 10. */
    private fun regular(n: Int, beatFrames: List<Int> = (10 until n step 25).toList()): Pair<FloatArray, FloatArray> {
        val beat = logits(n, beatFrames.associateWith { 6f })
        val down = logits(n, beatFrames.filterIndexed { i, _ -> i % 4 == 0 }.associateWith { 4f })
        return beat to down
    }

    @Test fun `trozos como split_piece`() {
        assertEquals(listOf(-6, 1482, 2506), NeuralBeatTracker.chunkStarts(4000))
        assertEquals(listOf(-6), NeuralBeatTracker.chunkStarts(1000))
        assertEquals(listOf(-6), NeuralBeatTracker.chunkStarts(1488))
        assertEquals(listOf(-6, -5), NeuralBeatTracker.chunkStarts(1489))
    }

    @Test fun `picos y vecinos juntados como en Beat This`() {
        val l = FloatArray(40) { -1f }
        l[5] = 2f; l[6] = 2f // meseta de dos tramas: un pico en 5,5
        l[20] = 1f; l[22] = 3f // el de 20 no es máximo en ±3
        l[35] = -0.5f // negativo: no cuenta
        val p = NeuralBeatTracker.peaks(l)
        assertEquals(listOf(5, 6, 22), p.toList())
        assertEquals(listOf(5.5, 22.0), NeuralBeatTracker.dedupe(p).toList())
    }

    @Test fun `rejilla regular a 120 BPM`() {
        val (b, d) = regular(3000)
        val g = NeuralBeatTracker.fromLogits(b, d)
        assertNotNull(g)
        g!!
        assertEquals(120.0, g.bpm, 0.01)
        assertEquals(200L, g.beatsMs.first())
        assertTrue(g.beatsMs.zipWithNext().all { (a, c) -> c - a == 500L })
        assertTrue(g.downbeatsMs.zipWithNext().all { (a, c) -> c - a == 2000L })
        assertEquals(200L, g.downbeatsMs.first())
        assertTrue(g.coverage > 0.95)
    }

    @Test fun `quita un pulso de más y rellena los que faltan`() {
        val frames = (10 until 3000 step 25).toMutableList()
        frames += 1022 // a media corchea de 1010: de más (y más débil)
        frames.removeAll(listOf(2010, 2035)) // faltan dos
        val b = logits(3000, frames.associateWith { if (it == 1022) 3f else 6f })
        val d = logits(3000, (10 until 3000 step 100).associateWith { 4f })
        val g = NeuralBeatTracker.fromLogits(b, d)!!
        assertTrue("sigue el de más", g.beatsMs.none { abs(it - 1022 * 20L) < 100 })
        assertTrue(g.beatsMs.any { it == 2010 * 20L })
        assertTrue(g.beatsMs.any { it == 2035 * 20L })
        assertTrue(g.beatsMs.zipWithNext().all { (a, c) -> c - a == 500L })
    }

    @Test fun `un uno suelto fuera de sitio no rompe los compases`() {
        val beatFrames = (10 until 3000 step 25).toList()
        val b = logits(3000, beatFrames.associateWith { 6f })
        val downs = beatFrames.filterIndexed { i, _ -> i % 4 == 0 }.associateWith { 4f }.toMutableMap()
        downs[beatFrames[41]] = 2f // un «1» de más un pulso después del de verdad (el [3][1] de la IA)
        downs[beatFrames[62]] = 3f // y otro en mitad de compás
        val g = NeuralBeatTracker.fromLogits(b, logits(3000, downs))!!
        assertTrue(g.downbeatsMs.zipWithNext().all { (a, c) -> c - a == 2000L })
    }

    @Test fun `una racha de unos cada dos pulsos sigue de cuatro en cuatro`() {
        val beatFrames = (10 until 3000 step 25).toList()
        val b = logits(3000, beatFrames.associateWith { 6f })
        val downs = beatFrames.filterIndexed { i, _ -> i % 4 == 0 || (i in 40..56 && i % 2 == 0) }.associateWith { 3f }
        val g = NeuralBeatTracker.fromLogits(b, logits(3000, downs))!!
        assertTrue(g.downbeatsMs.zipWithNext().all { (a, c) -> c - a == 2000L })
        assertEquals(200L, g.downbeatsMs.first())
    }

    @Test fun `un cambio de verdad de compás se respeta`() {
        // Tras 20 compases, un compás de 2 pulsos (puente) y el «1» se mueve dos pulsos para siempre.
        val beatFrames = (10 until 3000 step 25).toList()
        val b = logits(3000, beatFrames.associateWith { 6f })
        val downIdx = (0 until beatFrames.size).filter { if (it <= 80) it % 4 == 0 else (it - 82) % 4 == 0 }
        val g = NeuralBeatTracker.fromLogits(b, logits(3000, downIdx.associate { beatFrames[it] to 4f }))!!
        val expected = downIdx.map { beatFrames[it] * 20L }
        assertEquals(expected, g.downbeatsMs)
    }

    /** Distancia (ms) de un pulso a la recta de 120 BPM 10 + 25·k tramas. */
    private fun offLine(ms: Long): Double {
        val k = Math.rint((ms / 20.0 - 10.0) / 25.0)
        return abs(ms - (10.0 + 25.0 * k) * 20.0)
    }

    @Test fun `pulsos en zigzag van a la recta de tempo fijo`() {
        // VOLVER y DJ Got Us en la ronda 5: el modelo alterna ±40 ms; a oído manda la rejilla fija.
        val frames = (0 until 119).map { k -> 10 + 25 * k + if (k in 40..60) (if (k % 2 == 0) 2 else -2) else 0 }
        val (b, d) = regular(3000, frames)
        val g = NeuralBeatTracker.fromLogits(b, d)!!
        assertEquals(119, g.beatsMs.size)
        assertTrue(g.beatsMs.joinToString(), g.beatsMs.all { offLine(it) <= 2.0 })
    }

    @Test fun `un tramo a contratiempo vuelve a la rejilla de la canción`() {
        // Intro de EoO con el modelo pequeño: 20 pulsos corridos medio pulso; antes y después, la rejilla buena.
        val frames = (0 until 120).map { k -> 10 + 25 * k + if (k in 80..99) 12 else 0 }
        val (b, d) = regular(3000, frames)
        val g = NeuralBeatTracker.fromLogits(b, d)!!
        assertEquals(120, g.beatsMs.size)
        assertTrue(g.beatsMs.joinToString(), g.beatsMs.all { offLine(it) <= 2.0 })
    }

    @Test fun `un cambio de tempo de verdad parte la rejilla en dos`() {
        // CONTRABANDO: de 108 a 100. Aquí, de 120 a 100 BPM.
        val frames = (0 until 100).map { 10 + 25 * it } + (0 until 100).map { 2510 + 30 * it }
        val (b, d) = regular(6000, frames)
        val g = NeuralBeatTracker.fromLogits(b, d)!!
        assertEquals(frames.map { it * 20L }, g.beatsMs)
    }

    @Test fun `varios pulsos seguidos fuera de la recta se respetan`() {
        // EoO hacia 1:28: los dos modelos se van 60–90 ms del tempo fijo a la vez; ahí la canción se sale de la rejilla.
        val frames = (0 until 119).map { k -> 10 + 25 * k + if (k in 60..62) 3 else 0 }
        val (b, d) = regular(3000, frames)
        val g = NeuralBeatTracker.fromLogits(b, d)!!
        assertEquals(frames.map { it * 20L }, g.beatsMs)
    }

    @Test fun `sin pulsos no hay rejilla`() {
        val flat = FloatArray(3000) { -5f }
        assertEquals(null, NeuralBeatTracker.fromLogits(flat, flat))
    }

    @Test fun `logits de la canción entera con el primero mandando en lo solapado`() {
        val spec = BeatLogMel()
        val rnd = java.util.Random(7)
        repeat(22_050 * 70) { spec.push((rnd.nextFloat() - 0.5f) * 0.4f) }
        spec.finish()
        val n = spec.frameCount
        var call = 0
        val model = BeatActivationModel { input ->
            call++
            BeatLogits(
                beat = FloatArray(NeuralBeatTracker.CHUNK) { input[it * BeatLogMel.N_MELS] },
                downbeat = FloatArray(NeuralBeatTracker.CHUNK) { call.toFloat() },
            )
        }
        val l = NeuralBeatTracker.logits(spec, model)!!
        assertEquals(n, l.beat.size)
        val frame = FloatArray(BeatLogMel.N_MELS)
        for (f in 0 until n) {
            spec.copyFrames(f, 1, frame)
            assertEquals("trama $f", frame[0], l.beat[f], 0f)
        }
        // Trozos en -6, 1482 y n-1494; se llaman del último al primero y en lo solapado manda el primero.
        assertEquals(listOf(-6, 1482, n - 1494), NeuralBeatTracker.chunkStarts(n))
        assertEquals(3f, l.downbeat[0], 0f)
        assertEquals(3f, l.downbeat[1487], 0f) // último que da el primer trozo (sin su borde)
        assertEquals(2f, l.downbeat[1488], 0f)
        assertEquals(2f, l.downbeat[2975], 0f)
        assertEquals(1f, l.downbeat[2976], 0f)
        assertEquals(1f, l.downbeat[n - 1], 0f)
    }

    @Test fun `el modelo paralelo da los mismos logits bit a bit y reporta progreso`() {
        val spec = BeatLogMel()
        val rnd = java.util.Random(19)
        repeat(22_050 * 95) { spec.push((rnd.nextFloat() - 0.5f) * 0.4f) }
        spec.finish()
        fun eval(input: FloatArray): BeatLogits = BeatLogits(
            beat = FloatArray(NeuralBeatTracker.CHUNK) { t -> input[t * BeatLogMel.N_MELS] * 1.25f - 0.1f },
            downbeat = FloatArray(NeuralBeatTracker.CHUNK) { t -> input[t * BeatLogMel.N_MELS + 3] * 0.75f },
        )
        val seq = NeuralBeatTracker.logits(spec, BeatActivationModel(::eval))!!
        val progress = java.util.Collections.synchronizedList(ArrayList<Pair<Int, Int>>())
        val parModel = object : ParallelBeatModel {
            override val maxConcurrency: Int = 4
            override fun run(spect: FloatArray): BeatLogits = eval(spect)
        }
        val par = NeuralBeatTracker.logits(spec, parModel) { d, tot -> progress += d to tot }!!
        assertEquals(seq.beat.size, par.beat.size)
        for (i in seq.beat.indices) {
            assertEquals("beat[$i]", seq.beat[i], par.beat[i], 0f)
            assertEquals("downbeat[$i]", seq.downbeat[i], par.downbeat[i], 0f)
        }
        val total = NeuralBeatTracker.chunkStarts(spec.frameCount).size
        assertTrue("Debe haber varios trozos (fue $total)", total >= 3)
        assertEquals(0 to total, progress.first())
        assertEquals(total to total, progress.last())
        assertEquals(total + 1, progress.size)
    }

    @Test fun `el progreso en paralelo se entrega en orden y sin solaparse`() {
        val spec = BeatLogMel()
        repeat(22_050 * 35) { spec.push(0.1f) }
        spec.finish()
        val workers = CyclicBarrier(2)
        val second = CountDownLatch(1)
        val progress = java.util.Collections.synchronizedList(ArrayList<Pair<Int, Int>>())
        val model = object : ParallelBeatModel {
            override val maxConcurrency = 2
            override fun run(spect: FloatArray): BeatLogits {
                workers.await(5, TimeUnit.SECONDS)
                return BeatLogits(FloatArray(NeuralBeatTracker.CHUNK), FloatArray(NeuralBeatTracker.CHUNK))
            }
        }
        NeuralBeatTracker.logits(spec, model) { done, total ->
            // Si los avisos se solapan, el segundo se registra antes de que termine el primero.
            if (done == 1) second.await(250, TimeUnit.MILLISECONDS)
            progress += done to total
            if (done == 2) second.countDown()
        }
        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), progress)
    }

    @Test fun `un analisis de fondo va de uno en uno y se acelera si pasa a ser urgente`() {
        val spec = BeatLogMel()
        val rnd = java.util.Random(23)
        repeat(22_050 * 200) { spec.push((rnd.nextFloat() - 0.5f) * 0.4f) }
        spec.finish()
        fun eval(input: FloatArray) = BeatLogits(
            beat = FloatArray(NeuralBeatTracker.CHUNK) { t -> input[t * BeatLogMel.N_MELS] },
            downbeat = FloatArray(NeuralBeatTracker.CHUNK) { t -> input[t * BeatLogMel.N_MELS + 3] },
        )
        val limit = java.util.concurrent.atomic.AtomicInteger(1)
        val running = java.util.concurrent.atomic.AtomicInteger(0)
        val runs = java.util.concurrent.atomic.AtomicInteger(0)
        val peakBefore = java.util.concurrent.atomic.AtomicInteger(0)
        val peakAfter = java.util.concurrent.atomic.AtomicInteger(0)
        val model = object : ParallelBeatModel {
            override val maxConcurrency: Int get() = limit.get()
            override fun run(spect: FloatArray): BeatLogits {
                val now = running.incrementAndGet()
                (if (limit.get() == 1) peakBefore else peakAfter).accumulateAndGet(now) { a, b -> maxOf(a, b) }
                Thread.sleep(60)
                if (runs.incrementAndGet() == 3) limit.set(2)
                running.decrementAndGet()
                return eval(spect)
            }
        }
        val seq = NeuralBeatTracker.logits(spec, BeatActivationModel(::eval))!!
        val par = NeuralBeatTracker.logits(spec, model)!!
        assertEquals(1, peakBefore.get())
        assertEquals(2, peakAfter.get())
        assertEquals(NeuralBeatTracker.chunkStarts(spec.frameCount).size, runs.get())
        assertTrue(seq.beat.contentEquals(par.beat) && seq.downbeat.contentEquals(par.downbeat))
    }

    @Test fun `un fallo o una cancelacion en paralelo no dejan el analisis colgado`() {
        val spec = BeatLogMel()
        repeat(22_050 * 95) { spec.push(0.1f) }
        spec.finish()
        val broken = object : ParallelBeatModel {
            override val maxConcurrency = 2
            override fun run(spect: FloatArray): BeatLogits = error("roto")
        }
        assertEquals("roto", runCatching { NeuralBeatTracker.logits(spec, broken) }.exceptionOrNull()?.message)
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val cancelling = object : ParallelBeatModel {
            override val maxConcurrency = 2
            override fun run(spect: FloatArray): BeatLogits {
                stop.set(true)
                return BeatLogits(FloatArray(NeuralBeatTracker.CHUNK), FloatArray(NeuralBeatTracker.CHUNK))
            }
        }
        assertEquals(null, NeuralBeatTracker.logits(spec, cancelling, cancelled = { stop.get() }))
    }
}
