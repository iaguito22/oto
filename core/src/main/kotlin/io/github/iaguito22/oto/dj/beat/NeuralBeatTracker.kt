package io.github.iaguito22.oto.dj.beat

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sign

/** Logits por trama (50 por segundo) de pulso y de «1» (tiempo fuerte) que da el modelo. */
class BeatLogits(val beat: FloatArray, val downbeat: FloatArray)

/**
 * El modelo de pulsos (Beat This! final0 en int8, CPJKU, licencia MIT) para un trozo de [NeuralBeatTracker.CHUNK] tramas
 * del espectro ([NeuralBeatTracker.CHUNK] × 128 valores, trama a trama). Lo pone cada plataforma (ONNX Runtime).
 */
fun interface BeatActivationModel {
    fun run(spect: FloatArray): BeatLogits
}

/** Modelo de pulsos capaz de encoger la arena nativa al acabar el último trozo de una canción. */
interface ShrinkableBeatModel : BeatActivationModel {
    fun run(spect: FloatArray, shrinkArena: Boolean): BeatLogits
    override fun run(spect: FloatArray): BeatLogits = run(spect, shrinkArena = false)
}

/**
 * Modelo de pulsos thread-safe capaz de evaluar varios trozos de 30 s en paralelo sobre la misma sesión ONNX
 * (cero duplicación de pesos y salida bit a bit idéntica al recorrido secuencial).
 */
interface ParallelBeatModel : BeatActivationModel {
    /** Trozos a la vez. Se consulta tras cada trozo: puede cambiar durante una canción. */
    val maxConcurrency: Int
}

/**
 * La rejilla de la IA de una canción: cada pulso (ms) y cuáles son «1». Ya corregida: sin pulsos de más, con los
 * huecos de un número entero de pulsos rellenos y con los «1» puestos de cuatro en cuatro (salvo donde la canción
 * cambia de verdad). Validada de oído por Iago en el laboratorio (10/12): la rejilla de la IA iba «bien» en todas.
 */
class NeuralBeatGrid(
    val beatsMs: List<Long>,
    val downbeatsMs: List<Long>,
    /** Tempo de la mediana de 8 pulsos. */
    val bpm: Double,
    /** Qué parte de lo analizado tiene pulsos regulares (0..1). */
    val coverage: Double,
    /** Golpes de batería en cada pulso ([NeuralDrums]); null si no se midieron. */
    val drums: BeatDrums? = null,
)

/**
 * Del espectro a la rejilla: trocea como `split_piece` (1500 tramas con 6 de borde), junta como
 * `aggregate_prediction(keep_first)`, saca los picos como el posproceso mínimo de Beat This y los corrige
 * (`scratchpad/lab-ritmo/regularizar.py` y `afinar_pulsos.py`, mismas cuentas).
 */
object NeuralBeatTracker {
    /** Tramas por trozo (30 s) y bandas por trama: la entrada del modelo es 1 × [CHUNK] × [BANDS]. */
    const val CHUNK = 1500
    const val BANDS = BeatLogMel.N_MELS
    const val BORDER = 6
    private const val MIN_BEATS = 16
    private const val FRAME_MS = 1000.0 / BeatLogMel.FPS

    internal fun track(
        spec: BeatLogMel,
        model: BeatActivationModel,
        cancelled: () -> Boolean = { false },
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): NeuralBeatGrid? {
        val l = logits(spec, model, cancelled, onProgress) ?: return null
        val g = fromLogits(l.beat, l.downbeat) ?: return null
        return NeuralBeatGrid(g.beatsMs, g.downbeatsMs, g.bpm, g.coverage, NeuralDrums.analyze(spec, g.beatsMs))
    }

    /** Logits de la canción entera. Los trozos se escriben del último al primero: en lo solapado manda el primero. */
    internal fun logits(
        spec: BeatLogMel,
        model: BeatActivationModel,
        cancelled: () -> Boolean = { false },
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): BeatLogits? {
        val n = spec.frameCount
        if (n == 0) return null
        val starts = chunkStarts(n)
        val total = starts.size
        val beat = FloatArray(n) { -1000f }
        val down = FloatArray(n) { -1000f }
        onProgress?.invoke(0, total)

        // Solo el centro de cada trozo: en los bordes le falta contexto.
        fun keep(start: Int, out: BeatLogits) {
            for (i in BORDER until CHUNK - BORDER) {
                val f = start + i
                if (f < 0 || f >= n) continue
                beat[f] = out.beat[i]
                down[f] = out.downbeat[i]
            }
        }

        if (model is ParallelBeatModel && total > 1) {
            val chunkOuts = runChunks(spec, model, starts, cancelled, onProgress) ?: return null
            // Mezcla en el mismo orden exacto (`starts.asReversed()`) para garantizar resultado bit a bit idéntico.
            for (idx in total - 1 downTo 0) {
                val start = starts[idx]
                val out = chunkOuts[idx] ?: return null
                keep(start, out)
            }
            return BeatLogits(beat, down)
        }

        val input = FloatArray(CHUNK * BeatLogMel.N_MELS)
        var done = 0
        for (start in starts.asReversed()) {
            if (cancelled()) return null
            spec.copyFrames(start, CHUNK, input)
            val isLast = done + 1 == total
            val out = if (isLast && model is ShrinkableBeatModel) model.run(input, shrinkArena = true) else model.run(input)
            keep(start, out)
            done++
            onProgress?.invoke(done, total)
        }
        return BeatLogits(beat, down)
    }

    /**
     * Todos los trozos, del último al primero, con [ParallelBeatModel.maxConcurrency] a la vez. El límite se vuelve a
     * mirar tras cada trozo: un análisis de fondo empieza con uno (cada trozo a la vez son ~320 MB nativos) y se acelera
     * si a mitad una mezcla pasa a esperarlo. null si se cancela.
     */
    private fun runChunks(
        spec: BeatLogMel,
        model: ParallelBeatModel,
        starts: List<Int>,
        cancelled: () -> Boolean,
        onProgress: ((done: Int, total: Int) -> Unit)?,
    ): Array<BeatLogits?>? {
        val total = starts.size
        val outs = arrayOfNulls<BeatLogits>(total)
        val progressLock = Any()
        var done = 0
        val lock = Object()
        // Todo lo de abajo, solo con [lock].
        var next = total - 1
        var active = 0
        var spawned = 0
        var failed: Throwable? = null
        var stop = false

        fun limit() = model.maxConcurrency.coerceIn(1, total)

        /** El trozo que toca, o null si este trabajador sobra (el último nunca sobra). */
        fun take(): Int? = synchronized(lock) {
            if (stop || failed != null || next < 0 || active > limit() || cancelled()) {
                active--
                lock.notifyAll()
                null
            } else next--
        }

        fun grow() {
            synchronized(lock) {
                while (!stop && failed == null && active < minOf(limit(), active + next + 1)) {
                    active++
                    Thread({
                        val input = FloatArray(CHUNK * BeatLogMel.N_MELS)
                        while (true) {
                            val idx = take() ?: break
                            try {
                                spec.copyFrames(starts[idx], CHUNK, input)
                                outs[idx] = model.run(input)
                                // Numerar y entregar juntos, sin retener el monitor del planificador.
                                if (onProgress != null) synchronized(progressLock) {
                                    onProgress(++done, total)
                                }
                                grow()
                            } catch (t: Throwable) {
                                synchronized(lock) { if (failed == null) failed = t }
                            }
                        }
                    }, "oto-beat-w${spawned++}").apply {
                        isDaemon = true
                        priority = io.github.iaguito22.oto.dj.DjDsp.threadPriority
                        start()
                    }
                }
            }
        }

        synchronized(lock) {
            grow()
            try {
                while (active > 0) lock.wait()
            } catch (_: InterruptedException) {
                stop = true
                Thread.currentThread().interrupt()
                return null
            }
            if (cancelled()) return null
            failed?.let { throw it }
        }
        return outs
    }

    internal fun chunkStarts(n: Int): List<Int> {
        val step = CHUNK - 2 * BORDER
        val starts = ArrayList<Int>()
        var s = -BORDER
        while (s < n - BORDER) {
            starts += s
            s += step
        }
        if (n > step) starts[starts.lastIndex] = n - (CHUNK - BORDER)
        return starts
    }

    internal fun fromLogits(beat: FloatArray, down: FloatArray): NeuralBeatGrid? {
        val raw = dedupe(peaks(beat))
        if (raw.size < MIN_BEATS) return null
        val corrected = smooth(regularize(raw, beat))
        if (corrected.size < MIN_BEATS) return null
        // La rejilla de tempo fijo trabaja en ms redondeados y vuelve a tramas para el compás (como `rejilla_v9.py`).
        val gridMs = tempoGrid(DoubleArray(corrected.size) { Math.rint(corrected[it] * 1000.0 / BeatLogMel.FPS) })
        if (gridMs.size < MIN_BEATS) return null
        val beats = DoubleArray(gridMs.size) { gridMs[it] * BeatLogMel.FPS / 1000.0 }
        val pos = barPositions(beats, down)
        val beatsMs = gridMs.map { Math.rint(it).toLong() }
        val downsMs = beats.indices.filter { pos[it] == 0 }.map { beatsMs[it] }
        val period = if (beats.size > 8) {
            median(DoubleArray(beats.size - 8) { (beats[it + 8] - beats[it]) / 8.0 })
        } else median(DoubleArray(beats.size - 1) { beats[it + 1] - beats[it] })
        if (period <= 0.0) return null
        var regular = 0.0
        for (i in 0 until beats.size - 1) {
            val ioi = beats[i + 1] - beats[i]
            if (abs(ioi / localPeriod(beats, i) - 1.0) <= 0.10) regular += ioi
        }
        return NeuralBeatGrid(
            beatsMs = beatsMs,
            downbeatsMs = downsMs,
            bpm = 60_000.0 / (period * FRAME_MS),
            coverage = (regular / beat.size).coerceIn(0.0, 1.0),
        )
    }

    // ---------- posproceso mínimo de Beat This ----------

    /** Máximos locales en ±3 tramas (±70 ms) con logit > 0. */
    internal fun peaks(logit: FloatArray): IntArray {
        val out = ArrayList<Int>()
        for (i in logit.indices) {
            val v = logit[i]
            if (v <= 0f) continue
            var isMax = true
            for (k in maxOf(0, i - 3)..minOf(logit.lastIndex, i + 3)) if (logit[k] > v) { isMax = false; break }
            if (isMax) out += i
        }
        return out.toIntArray()
    }

    /** Junta los picos en tramas contiguas en su media (`deduplicate_peaks`, ancho 1). */
    internal fun dedupe(frames: IntArray): DoubleArray {
        if (frames.isEmpty()) return DoubleArray(0)
        val out = ArrayList<Double>()
        var p = frames[0].toDouble()
        var c = 1
        for (j in 1 until frames.size) {
            val p2 = frames[j]
            if (p2 - p <= 1.0) {
                c++
                p += (p2 - p) / c
            } else {
                out += p
                p = p2.toDouble()
                c = 1
            }
        }
        out += p
        return out.toDoubleArray()
    }

    // ---------- corrección ----------

    private fun median(v: DoubleArray): Double {
        if (v.isEmpty()) return 0.0
        val s = v.sortedArray()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else 0.5 * (s[m - 1] + s[m])
    }

    /** Mediana de los intervalos de los ±8 pulsos alrededor de [i] (tramas). */
    internal fun localPeriod(b: DoubleArray, i: Int, width: Int = 8): Double = localPeriod(b.asList(), i, width)

    private fun localPeriod(b: List<Double>, i: Int, width: Int = 8): Double {
        val lo = maxOf(0, i - width)
        val hi = minOf(b.size, i + width + 1)
        if (hi - lo < 2) return 25.0
        return median(DoubleArray(hi - lo - 1) { b[lo + it + 1] - b[lo + it] })
    }

    private fun strength(logit: FloatArray, f: Double): Double {
        val i = Math.rint(f).toInt()
        if (i < 0 || i >= logit.size) return -10.0
        var m = Float.NEGATIVE_INFINITY
        for (k in maxOf(0, i - 1)..minOf(logit.lastIndex, i + 1)) if (logit[k] > m) m = logit[k]
        return m.toDouble()
    }

    /**
     * Quita pulsos de más (intervalo < 0,6 del periodo local: se va el extremo que deja el hueco más cercano a un
     * número entero de pulsos y, a igualdad, el más débil) y rellena huecos de 2 a 32 pulsos con pulsos repartidos.
     */
    internal fun regularize(raw: DoubleArray, beatLogit: FloatArray): DoubleArray {
        val b = raw.toMutableList()
        var changed = true
        while (changed) {
            changed = false
            for (i in 0 until b.size - 1) {
                val p = localPeriod(b, i)
                if (b[i + 1] - b[i] >= SHORT * p) continue
                var best = -1
                var bestCost = Double.POSITIVE_INFINITY
                for (k in intArrayOf(i, i + 1)) {
                    var c = if (k > 0 && k + 1 < b.size) {
                        val r = (b[k + 1] - b[k - 1]) / p
                        val rr = Math.rint(r)
                        if (rr >= 1.0) abs(r - rr) else 1.0
                    } else 0.5
                    c -= 0.02 * strength(beatLogit, b[k])
                    if (best < 0 || c < bestCost) { best = k; bestCost = c }
                }
                b.removeAt(best)
                changed = true
                break
            }
        }
        if (b.isEmpty()) return DoubleArray(0)
        val out = ArrayList<Double>(b.size + 16)
        out += b[0]
        for (i in 1 until b.size) {
            val p = localPeriod(b, i - 1)
            val r = (b[i] - b[i - 1]) / p
            val k = Math.rint(r).toInt()
            if (k in 2..MAX_GAP && abs(r - k) <= GAP_TOLERANCE) {
                val step = (b[i] - b[i - 1]) / k
                for (j in 1 until k) out += b[i - 1] + j * step
            }
            out += b[i]
        }
        return out.toDoubleArray()
    }

    /**
     * Cada pulso, a la recta de sus ±4 vecinos si el tramo es regular (±6 %): quita el escalón de 20 ms de las tramas.
     * Medido contra los golpes de batería: dispersión mediana de 6,3 a 4,6 ms.
     */
    internal fun smooth(b: DoubleArray): DoubleArray {
        val out = b.copyOf()
        for (i in b.indices) {
            val lo = maxOf(0, i - 4)
            val hi = minOf(b.size, i + 5)
            val len = hi - lo
            if (len < 5) continue
            val med = median(DoubleArray(len - 1) { b[lo + it + 1] - b[lo + it] })
            if (med <= 0.0) continue
            var regular = true
            for (k in lo until hi - 1) if (abs((b[k + 1] - b[k]) / med - 1.0) > 0.06) { regular = false; break }
            if (!regular) continue
            var xm = 0.0
            var ym = 0.0
            for (k in lo until hi) { xm += k; ym += b[k] }
            xm /= len
            ym /= len
            var sxy = 0.0
            var sxx = 0.0
            for (k in lo until hi) { sxy += (k - xm) * (b[k] - ym); sxx += (k - xm) * (k - xm) }
            val a = sxy / sxx
            out[i] = a * i + (ym - a * xm)
        }
        return out
    }

    // ---------- rejilla de tempo fijo ----------

    private class Segment(val idx: IntArray, val ks: LongArray, val t0: Double, val p: Double, val ini: Double, val fin: Double)

    /** Recta t = t0 + k·p por mínimos cuadrados sobre los pulsos [idx] con índices [ks]. Devuelve (t0, p). */
    private fun fit(b: DoubleArray, idx: IntArray, ks: LongArray): Pair<Double, Double> {
        val n = idx.size
        var km = 0.0
        var tm = 0.0
        for (q in 0 until n) { km += ks[q]; tm += b[idx[q]] }
        km /= n
        tm /= n
        var sxy = 0.0
        var sxx = 0.0
        for (q in 0 until n) {
            val dk = ks[q] - km
            sxy += dk * (b[idx[q]] - tm)
            sxx += dk * dk
        }
        val p = sxy / sxx
        return (tm - p * km) to p
    }

    /** Tramos donde los pulsos siguen una recta: semilla de 4 regulares (±8 %) y se alarga mientras caen a < [TOL_MS]. */
    private fun segments(b: DoubleArray): List<Segment> {
        val n = b.size
        val segs = ArrayList<Segment>()
        var i = 0
        while (i < n - 3) {
            val ioi = DoubleArray(3) { b[i + it + 1] - b[i + it] }
            val p0 = median(ioi)
            if (ioi.any { abs(it / p0 - 1.0) > 0.08 }) { i++; continue }
            val idx = arrayListOf(i, i + 1, i + 2, i + 3)
            val ks = arrayListOf(0L, 1L, 2L, 3L)
            var (t0, p) = fit(b, idx.toIntArray(), ks.toLongArray())
            var j = i + 4
            var misses = 0
            var last = i + 3
            while (j < n) {
                val kk = Math.rint((b[j] - t0) / p).toLong()
                val r = b[j] - (t0 + kk * p)
                if (abs(r) < TOL_MS && kk > ks.last()) {
                    idx += j
                    ks += kk
                    val f = fit(b, idx.toIntArray(), ks.toLongArray())
                    t0 = f.first
                    p = f.second
                    misses = 0
                    last = j
                } else {
                    misses++
                    if (misses > MAX_MISSES) break
                }
                j++
            }
            segs += Segment(idx.toIntArray(), ks.toLongArray(), t0, p, b[idx.first()], b[idx.last()])
            i = last + 1
        }
        return segs
    }

    /**
     * Une [c] (posterior) en [a] si llevan el mismo tempo y una sola recta vale para los dos. Si están desfasados, el
     * desfase es un error del modelo y manda la recta del tramo con más pulsos.
     */
    private fun join(a: Segment, c: Segment, b: DoubleArray): Segment? {
        if (abs(a.p / c.p - 1.0) > SAME_TEMPO) return null
        val fr = (c.t0 - a.t0) / a.p
        val sh = Math.rint(fr).toLong()
        val idx: IntArray
        val ks: LongArray
        if (abs(fr - sh) < 0.15) {
            idx = a.idx + c.idx
            ks = a.ks + LongArray(c.ks.size) { c.ks[it] + sh }
        } else if (a.idx.size >= c.idx.size) {
            idx = a.idx
            ks = a.ks
        } else {
            val (t0, p) = fit(b, c.idx, c.ks)
            val kIni = Math.rint((a.ini - t0) / p).toLong()
            return Segment(c.idx, c.ks, t0, p, t0 + kIni * p, c.fin)
        }
        val (t0, p) = fit(b, idx, ks)
        val r = DoubleArray(idx.size) { abs(b[idx[it]] - (t0 + ks[it] * p)) }
        if (median(r) > TOL_MS / 2 || r.count { it < TOL_MS } < 0.8 * r.size) return null
        return Segment(idx, ks, t0, p, minOf(a.ini, c.ini), maxOf(a.fin, c.fin))
    }

    /**
     * Rejilla de tempo fijo por tramos, como la del programa con el que se produjo la canción y la de Rekordbox o
     * Serato: rectas t = t0 + k·P sobre los pulsos corregidos (ms). Los tramos con el mismo tempo se unen aunque haya
     * huecos o desfases entre ellos. Un pulso suelto o en zigzag fuera de la recta es ruido y manda la recta; dos o más
     * seguidos hacia el mismo lado son la canción saliéndose de la rejilla y se quedan. Fuera de los tramos largos
     * (≥ [MIN_SEGMENT] pulsos), los pulsos corregidos tal cual. Ronda 5 del laboratorio (11/12): mismas cuentas que
     * `scratchpad/lab-ritmo/daw.py`.
     */
    internal fun tempoGrid(b: DoubleArray): DoubleArray {
        var segs: List<Segment> = segments(b)
        var changed = true
        while (changed) {
            changed = false
            outer@ for (i in 0 until segs.size - 1) {
                for (jump in 1..2) {
                    if (i + jump >= segs.size) continue
                    if (jump == 2 && segs[i + 1].idx.size >= MIN_SEGMENT) continue
                    val u = join(segs[i], segs[i + jump], b) ?: continue
                    segs = segs.subList(0, i) + u + segs.subList(i + jump + 1, segs.size)
                    changed = true
                    break@outer
                }
            }
        }
        val out = ArrayList<Double>(b.size + 64)
        val covered = ArrayList<DoubleArray>()
        for (s in segs) {
            if (s.idx.size < MIN_SEGMENT) continue
            val k0 = Math.rint((s.ini - s.t0) / s.p).toLong()
            val k1 = Math.rint((s.fin - s.t0) / s.p).toLong()
            covered += doubleArrayOf(s.t0 + k0 * s.p - s.p / 2, s.t0 + k1 * s.p + s.p / 2)
            val pos = DoubleArray((k1 - k0 + 1).toInt()) { s.t0 + (k0 + it) * s.p }
            // Distancia al pulso corregido más cercano (NaN si no hay ninguno a menos de 0,35 pulsos).
            val res = DoubleArray(pos.size) { q ->
                val x = pos[q]
                var j = b.binarySearch(x)
                if (j < 0) j = -j - 1 else while (j > 0 && b[j - 1] == x) j--
                var c = Double.NaN
                for (cand in intArrayOf(j - 1, j)) {
                    if (cand !in b.indices) continue
                    if (c.isNaN() || abs(b[cand] - x) < abs(c - x)) c = b[cand]
                }
                if (!c.isNaN() && abs(c - x) < 0.35 * s.p) c - x else Double.NaN
            }
            var q = 0
            while (q < pos.size) {
                val r = res[q]
                if (!r.isNaN() && abs(r) > TOL_MS) {
                    val sg = sign(r)
                    var e = q
                    while (e + 1 < pos.size && !res[e + 1].isNaN() && abs(res[e + 1]) > TOL_MS && sign(res[e + 1]) == sg) e++
                    if (e > q) for (w in q..e) pos[w] += res[w]
                    q = e + 1
                } else q++
            }
            for (x in pos) out += x
        }
        for (x in b) if (covered.none { x >= it[0] && x <= it[1] }) out += x
        out.sort()
        if (out.size < 2) return out.toDoubleArray()
        val minGap = 0.4 * median(DoubleArray(out.size - 1) { out[it + 1] - out[it] })
        val clean = ArrayList<Double>(out.size)
        clean += out[0]
        for (k in 1 until out.size) if (out[k] - clean.last() > minGap) clean += out[k]
        return clean.toDoubleArray()
    }

    /**
     * Posición en el compás (0 = «1») de cada pulso, con un Viterbi de compás de 4: lo normal es avanzar; volver antes
     * al «1» (compás corto) o repetir posición (compás largo) cuesta [RESET]. Las observaciones son la probabilidad de
     * «1» del modelo en cada pulso.
     */
    internal fun barPositions(b: DoubleArray, downLogit: FloatArray): IntArray {
        val n = b.size
        if (n == 0) return IntArray(0)
        val obs = Array(n) { i ->
            val s = strength(downLogit, b[i])
            val p = 1.0 / (1.0 + exp(-s))
            val one = -ln(p + 1e-4)
            val rest = -ln(1.0 - p + 1e-4)
            doubleArrayOf(one, rest, rest, rest)
        }
        var cost = obs[0].copyOf()
        val back = Array(n) { IntArray(4) }
        for (i in 1 until n) {
            val next = DoubleArray(4)
            for (q in 0 until 4) {
                var bestC = cost[(q + 3) % 4]
                var bestP = (q + 3) % 4
                fun consider(c: Double, p: Int) {
                    if (c < bestC || (c == bestC && p < bestP)) { bestC = c; bestP = p }
                }
                consider(cost[q] + RESET, q)
                if (q == 0) for (p in 0..2) consider(cost[p] + RESET, p)
                next[q] = bestC + obs[i][q]
                back[i][q] = bestP
            }
            cost = next
        }
        val pos = IntArray(n)
        var last = 0
        for (q in 1 until 4) if (cost[q] < cost[last]) last = q
        pos[n - 1] = last
        for (i in n - 1 downTo 1) pos[i - 1] = back[i][pos[i]]
        return pos
    }

    private const val SHORT = 0.6
    private const val MAX_GAP = 32
    private const val GAP_TOLERANCE = 0.3
    private const val RESET = 3.0
    private const val TOL_MS = 30.0
    private const val MAX_MISSES = 2
    private const val SAME_TEMPO = 0.015
    private const val MIN_SEGMENT = 16
}
