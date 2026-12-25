package io.github.iaguito22.oto.dj

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/**
 * Cambio de tempo sin cambio de tono (22/12): vocoder de fase de 43 ms que gira juntos cada pico y sus lados (identidad
 * de fase, Laroche y Dolson 1999) y los dos canales. Sustituye a WSOLA (trozos de 46 ms de la canción entera, movidos
 * hasta ±9,5 ms), que repetía o partía golpes y hacía temblar los acordes: medido en cuatro canciones a 0,94×, 1,03× y
 * 1,08×, el espectro se aparta de la fuente la mitad en las notas y un 20–30 % menos en los golpes. Separar antes golpes
 * y notas se probó y salió peor (las dos partes ya no casan al sumarlas).
 *
 * Muy cerca de 1× ([NEAR_ONE]) se lee la canción tal cual y los giros se deshacen: al llegar a 1× la salida **es** la
 * canción, muestra a muestra, y el paso al tramo seco no se nota.
 */
internal object DjStretch {
    /** Por debajo de esta diferencia con 1× no se conserva el tono (0,45 % = 7,8 cents). */
    private const val NEAR_ONE = 0.0045
    /** Cuadros de un cuarto de ventana (~11 ms) en los que los giros vuelven a cero cerca de 1×. */
    private const val UNWIND_FRAMES = 20
    private const val STEP = 64
    /** Subida mínima (suma por bandas de `ln`) para tratar un ataque como golpe, y la del grave para que lleve bombo. */
    private const val HIT_FLUX = 1.2
    private const val KICK_FLUX = 0.3
    /** Hasta aquí es el cuerpo del bombo (va entero o no va) y desde [AIR_HZ], los platos (van siempre). */
    private const val KICK_HZ = 200.0
    private const val AIR_HZ = 2_000.0

    /** Un ataque de la fuente: su trama, su fuerza y si lleva bombo. */
    private data class Onset(val src: Int, val strength: Double, val kick: Boolean)

    /** Un golpe que va tal cual: paso del mapa y trama de la salida donde cae, trama de la fuente y si lleva bombo. */
    private data class Hit(val step: Int, val out: Int, val src: Int, val kick: Boolean)

    /** Qué trama de la fuente suena en cada trama de la salida (exacta cada [STEP]). */
    private class TimeMap(speed: FloatArray, outFrames: Int) {
        private val pos = DoubleArray(outFrames / STEP + 3)
        init {
            fun rate(at: Double) = speed[at.toInt().coerceIn(0, speed.lastIndex)].toDouble().coerceIn(0.55, 1.85)
            var p = 0.0
            for (k in pos.indices) {
                pos[k] = p
                val r0 = rate(p)
                val r = rate(p + STEP * r0 * 0.5)
                p += STEP * r
                // Ya a 1×: cae en una muestra entera (media muestra en ~70 ms) y desde ahí es una copia exacta.
                if (r0 == 1.0 && r == 1.0) p -= (p - round(p)).coerceIn(-0.01, 0.01)
            }
        }
        fun at(out: Int): Double {
            if (out < 0) return pos[0] + out
            val k = min(out / STEP, pos.size - 2)
            return pos[k] + (pos[k + 1] - pos[k]) * (out - k * STEP) / STEP
        }

        /** Golpes que van tal cual, por orden. */
        var hits = emptyList<Hit>()
            private set
        private var near: BooleanArray? = null

        /**
         * Cada golpe de [onsets] suena en su sitio exacto y a 1× desde [half] antes hasta [half]
         * después; lo que falta o sobra se reparte entre golpe y golpe. Donde ya va casi a 1× no hace falta.
         */
        fun hold(onsets: List<Onset>, half: Int) {
            near = BooleanArray(pos.size - 1) { abs((pos[it + 1] - pos[it]) / STEP - 1.0) <= NEAR_ONE }
            val h = half / STEP
            val base = pos.copyOf()
            val taken = ArrayList<Hit>()
            for ((src, _, kick) in onsets.sortedByDescending { it.strength }) {
                var k = base.binarySearch(src.toDouble())
                if (k < 0) k = -k - 2
                if (k < h || k + h + 1 >= base.size) continue
                if (near!![k - h] || near!![k] || near!![k + h]) continue
                // Entre dos golpes queda sitio para el ajuste (un tercio por lo menos).
                if (taken.any { abs(it.step - k) < 3 * h }) continue
                val out = k * STEP + ((src - base[k]) / (base[k + 1] - base[k]) * STEP).roundToInt()
                taken += Hit(k, out, src, kick)
            }
            taken.sortBy { it.step }
            hits = taken
            // Corrección sobre el mapa de base: la del golpe dentro de su sitio, y en línea recta de uno a otro.
            val fix = DoubleArray(pos.size)
            var lastK = 0; var lastFix = 0.0
            fun line(from: Int, a: Double, to: Int, b: Double) { for (j in from + 1 until to) fix[j] = a + (b - a) * (j - from) / (to - from) }
            for ((k, out, src) in taken) {
                for (j in k - h..k + h) fix[j] = src + (j * STEP - out) - base[j]
                line(lastK, lastFix, k - h, fix[k - h])
                lastK = k + h; lastFix = fix[lastK]
            }
            line(lastK, lastFix, min(pos.size, lastK + 4 * h), 0.0)
            for (j in pos.indices) pos[j] = base[j] + fix[j]
        }

        private fun nearOneAt(out: Int): Boolean {
            val k = (max(0, out) / STEP).coerceAtMost(pos.size - 2)
            near?.let { return it[k] }
            return abs((pos[k + 1] - pos[k]) / STEP - 1.0) <= NEAR_ONE
        }
        fun nearOne(center: Int, half: Int) = nearOneAt(center - half) && nearOneAt(center) && nearOneAt(center + half)
    }

    /** Lo que dura [srcFrames] con [speed] (velocidad por trama de la fuente), al menos [minimum]. */
    fun outFrames(srcFrames: Int, speed: FloatArray, minimum: Int): Int {
        var est = 0.0
        for (i in 0 until srcFrames) est += 1.0 / speed[min(i, speed.lastIndex)].coerceIn(0.55f, 1.85f)
        return max(minimum, est.roundToInt())
    }

    /** Lectura entre muestras (Hermite de 4 puntos); justo en una muestra devuelve esa muestra. */
    fun read(x: FloatArray, at: Double, ch: Int): Float {
        val i = floor(at).toInt()
        val u = (at - i).toFloat()
        val n = x.size / 2
        fun s(k: Int) = if (k in 0 until n) x[k * 2 + ch] else 0f
        if (u < 1e-4f) return s(i)
        if (u > 0.9999f) return s(i + 1)
        val a = s(i - 1); val b = s(i); val c = s(i + 1); val d = s(i + 2)
        return b + 0.5f * u * (c - a + u * (2f * a - 5f * b + 4f * c - d + u * (3f * (b - c) + d - a)))
    }

    /** Espectros de izquierda y derecha de un cuadro. */
    private class Spec(bins: Int) {
        val lr = DoubleArray(bins); val li = DoubleArray(bins); val rr = DoubleArray(bins); val ri = DoubleArray(bins)
        fun power(b: Int) = lr[b] * lr[b] + li[b] * li[b] + rr[b] * rr[b] + ri[b] * ri[b]
        fun add(o: Spec) { for (b in lr.indices) { lr[b] += o.lr[b]; li[b] += o.li[b]; rr[b] += o.rr[b]; ri[b] += o.ri[b] } }
        fun clear() { lr.fill(0.0); li.fill(0.0); rr.fill(0.0); ri.fill(0.0) }
    }

    /**
     * Estira a la vez [sources] (estéreo, misma longitud) con [speed]; todas con los mismos giros, los de su suma, así que
     * la suma de las salidas es la suma estirada. Devuelve [outFrames] tramas de cada una.
     */
    fun stretch(sources: List<FloatArray>, sr: Int, speed: FloatArray, outFrames: Int): List<FloatArray> {
        val size = if (sr > 32_000) 2048 else 1024
        val hop = size / 4
        val half = size / 2
        val bins = half + 1
        val n = sources.minOf { it.size } / 2
        val map = TimeMap(speed, outFrames)
        val outs = sources.map { FloatArray(outFrames * 2) }
        val fft = Radix2Fft(size)
        val w = DoubleArray(size) { 0.5 - 0.5 * cos(2.0 * PI * it / size) }
        // Ventana al analizar y al sumar, con 75 % de solape: sus cuadrados suman 1,5.
        val norm = 1.0 / 1.5
        val re = DoubleArray(size); val im = DoubleArray(size)

        fun split(into: Spec) {
            fft.transform(re, im)
            for (b in 0 until bins) {
                val m = (size - b) % size
                into.lr[b] = 0.5 * (re[b] + re[m]); into.li[b] = 0.5 * (im[b] - im[m])
                into.rr[b] = 0.5 * (im[b] + im[m]); into.ri[b] = 0.5 * (re[m] - re[b])
            }
        }
        /** El cuadro de [xs] (sumadas) que empieza en la trama [from] de la fuente. */
        fun analyse(xs: List<FloatArray>, from: Int, into: Spec) {
            val count = xs.size
            for (k in 0 until size) {
                val s = from + k
                var l = 0f; var r = 0f
                if (s in 0 until n) {
                    val idx = s * 2
                    for (j in 0 until count) {
                        val x = xs[j]
                        l += x[idx]; r += x[idx + 1]
                    }
                }
                val wk = w[k]
                re[k] = l * wk; im[k] = r * wk
            }
            split(into)
        }
        /** El cuadro de una sola fuente [x] que empieza en la trama [from]. */
        fun analyseOne(x: FloatArray, from: Int, into: Spec) {
            for (k in 0 until size) {
                val s = from + k
                if (s in 0 until n) {
                    val idx = s * 2
                    val wk = w[k]
                    re[k] = x[idx] * wk; im[k] = x[idx + 1] * wk
                } else {
                    re[k] = 0.0; im[k] = 0.0
                }
            }
            split(into)
        }

        val parts = sources.map { Spec(bins) }
        var cur = Spec(bins); var prev = Spec(bins); val back = Spec(bins)
        var theta = DoubleArray(bins); var next = DoubleArray(bins)
        val mag = DoubleArray(bins)
        val peakOf = IntArray(bins)
        var turned = false
        var first = true
        map.hold(onsets(sources, n, sr), half)
        var hit = 0
        val before = Spec(bins); val after = Spec(bins)
        val airBin = (AIR_HZ * size / sr).toInt()
        val kickBins = (KICK_HZ * size / sr).toInt()
        /** Las zonas que trae el golpe de la trama [src] de la fuente dejan de estar giradas: suenan como en la canción. */
        fun land(src: Int, kick: Boolean) {
            analyse(sources, src - size, before)
            analyse(sources, src - size / 16, after)
            for (b in 0 until bins) mag[b] = after.power(b)
            regions(mag, peakOf)
            var from = 0
            while (from < bins) {
                var to = from + 1
                while (to < bins && (to <= kickBins || peakOf[to] == peakOf[from])) to++
                var was = 0.0; var now = 0.0
                for (b in from until to) { was += before.power(b); now += mag[b] }
                if (from >= airBin || now > was || from == 0 && kick) for (b in from until to) theta[b] = 0.0
                from = to
            }
        }
        // Desde un salto antes: la primera trama también suma sus ventanas enteras.
        var center = -hop
        var before1 = 0
        while (center < outFrames + half) {
            val follow = map.nearOne(center, half)
            val c = map.at(center).roundToInt()
            val o0 = center - half
            val steady = !first && c - before1 == hop
            before1 = c
            if (follow && !turned) {
                // Sin giros que deshacer: la canción tal cual, sin pasar por el espectro.
                for (i in sources.indices) {
                    val x = sources[i]
                    val out = outs[i]
                    for (k in 0 until size) {
                        val o = o0 + k
                        if (o !in 0 until outFrames) continue
                        val at = map.at(o)
                        val g = (w[k] * w[k] * norm).toFloat()
                        out[o * 2] += read(x, at, 0) * g
                        out[o * 2 + 1] += read(x, at, 1) * g
                    }
                }
            } else {
                if (follow) {
                    var any = false
                    for (b in 0 until bins) {
                        val t = theta[b] - 2 * PI * round(theta[b] / (2 * PI))
                        theta[b] = if (abs(t) <= PI / UNWIND_FRAMES) 0.0 else t - PI / UNWIND_FRAMES * sign(t)
                        if (theta[b] != 0.0) any = true
                    }
                    turned = any
                    for (i in sources.indices) {
                        val x = sources[i]
                        for (k in 0 until size) { val at = map.at(o0 + k); re[k] = read(x, at, 0) * w[k]; im[k] = read(x, at, 1) * w[k] }
                        split(parts[i])
                    }
                } else {
                    for (i in sources.indices) analyseOne(sources[i], c - half, parts[i])
                    if (steady) {
                        // Dentro de un golpe: a 1×, los giros se quedan como están.
                        cur.clear()
                        for (i in parts.indices) cur.add(parts[i])
                    } else if (!first) {
                        cur.clear()
                        for (i in parts.indices) cur.add(parts[i])
                        analyse(sources, c - hop - half, back)
                        for (b in 0 until bins) mag[b] = cur.power(b)
                        regions(mag, peakOf)
                        var last = -1
                        var t = 0.0
                        for (b in 0 until bins) {
                            val p = peakOf[b]
                            if (p != last) {
                                last = p
                                // Lo que avanza la fase en un salto de la salida, medido en la fuente, menos lo que avanzó al leerla.
                                val cr = prev.lr[p] * back.lr[p] + prev.li[p] * back.li[p] + prev.rr[p] * back.rr[p] + prev.ri[p] * back.ri[p]
                                val ci = prev.li[p] * back.lr[p] - prev.lr[p] * back.li[p] + prev.ri[p] * back.rr[p] - prev.rr[p] * back.ri[p]
                                t = theta[p] + if (cr == 0.0 && ci == 0.0) 0.0 else atan2(ci, cr)
                            }
                            next[b] = t
                        }
                        val swap = theta; theta = next; next = swap
                        turned = true
                    }
                }
                while (hit < map.hits.size && center + half > map.hits[hit].out) {
                    if (turned) map.hits[hit].let { land(it.src, it.kick) }
                    hit++
                }
                for (i in parts.indices) {
                    val p = parts[i]
                    val out = outs[i]
                    var angle = 0.0; var cs = 1.0; var sn = 0.0
                    for (b in 0 until bins) {
                        // Toda la zona de un pico gira lo mismo.
                        if (turned && theta[b] != angle) { angle = theta[b]; cs = cos(angle); sn = sin(angle) }
                        // Los extremos (continua y Nyquist) son reales.
                        val edge = b == 0 || b == half
                        val lr = p.lr[b] * cs - p.li[b] * sn
                        val li = if (edge) 0.0 else p.lr[b] * sn + p.li[b] * cs
                        val rr = p.rr[b] * cs - p.ri[b] * sn
                        val ri = if (edge) 0.0 else p.rr[b] * sn + p.ri[b] * cs
                        re[b] = lr - ri; im[b] = li + rr
                        if (!edge) { re[size - b] = lr + ri; im[size - b] = rr - li }
                    }
                    fft.transform(re, im, inverse = true)
                    for (k in 0 until size) {
                        val o = o0 + k
                        if (o !in 0 until outFrames) continue
                        val g = w[k] * norm
                        out[o * 2] += (re[k] * g).toFloat()
                        out[o * 2 + 1] += (im[k] * g).toFloat()
                    }
                }
            }
            // La fase siguiente se mide desde el cuadro de la fuente que de verdad sonó en este.
            // Por linealidad de la FFT, la suma de parts ya coincide con el espectro de la suma de sources.
            if (follow) {
                analyse(sources, c - half, prev)
            } else if (first) {
                prev.clear()
                for (i in parts.indices) prev.add(parts[i])
            } else {
                val s = prev; prev = cur; cur = s
            }
            first = false
            center += hop
        }
        return outs
    }

    /** Ataques de la suma de [xs]: subidas de energía en cuatro bandas, cada 5 ms. */
    private fun onsets(xs: List<FloatArray>, frames: Int, sr: Int): List<Onset> {
        val hop = sr / 200
        val n = frames / hop
        if (n < 10) return emptyList()
        val flux = DoubleArray(n)
        val low = DoubleArray(n)
        // Cuatro bandas contiguas (30–140, 140–1200, 1200–5000, 5000–14000 Hz) con 5 paso-bajo en una sola pasada.
        val lp0 = Biquad.lowpass(30.0, sr)
        val lp1 = Biquad.lowpass(140.0, sr)
        val lp2 = Biquad.lowpass(1_200.0, sr)
        val lp3 = Biquad.lowpass(5_000.0, sr)
        val lp4 = Biquad.lowpass(14_000.0, sr)
        val e0 = DoubleArray(n)
        val e1 = DoubleArray(n)
        val e2 = DoubleArray(n)
        val e3 = DoubleArray(n)
        val invHop = 1.0 / hop
        val count = xs.size
        var tot0 = 0.0; var tot1 = 0.0; var tot2 = 0.0; var tot3 = 0.0
        for (k in 0 until n) {
            var s0 = 0.0; var s1 = 0.0; var s2 = 0.0; var s3 = 0.0
            val start = k * hop
            val end = start + hop
            for (i in start until end) {
                var m = 0f
                val idx = i * 2
                for (j in 0 until count) {
                    val x = xs[j]
                    m += x[idx] + x[idx + 1]
                }
                val sample = m * 0.5
                val y0 = lp0.processSample(sample)
                val y1 = lp1.processSample(sample)
                val y2 = lp2.processSample(sample)
                val y3 = lp3.processSample(sample)
                val y4 = lp4.processSample(sample)
                val v0 = y1 - y0; s0 += v0 * v0
                val v1 = y2 - y1; s1 += v1 * v1
                val v2 = y3 - y2; s2 += v2 * v2
                val v3 = y4 - y3; s3 += v3 * v3
            }
            val a0 = s0 * invHop; e0[k] = a0; tot0 += a0
            val a1 = s1 * invHop; e1[k] = a1; tot1 += a1
            val a2 = s2 * invHop; e2[k] = a2; tot2 += a2
            val a3 = s3 * invHop; e3[k] = a3; tot3 += a3
        }
        val bands = arrayOf(e0, e1, e2, e3)
        val means = doubleArrayOf(tot0 / n + 1e-12, tot1 / n + 1e-12, tot2 / n + 1e-12, tot3 / n + 1e-12)
        for (band in 0 until 4) {
            val e = bands[band]
            val mean = means[band]
            val floor = 0.02 * mean
            for (k in 3 until n) {
                val was = (e[k - 1] + e[k - 2] + e[k - 3]) / 3
                val up = max(0.0, ln((e[k] + floor) / (was + floor))) * min(1.0, e[k] / mean)
                flux[k] += up
                if (band == 0) low[k] = up
            }
        }
        return (3 until n - 3).filter { k -> flux[k] > HIT_FLUX && (k - 3..k + 3).all { flux[it] <= flux[k] } }
            .map { k -> Onset(k * hop, flux[k], (k - 1..k + 2).maxOf { low[it] } > KICK_FLUX) }
    }

    /** Para cada bin, el pico (máximo entre sus dos vecinos por lado) de su zona; las zonas se parten en el valle. */
    private fun regions(mag: DoubleArray, peakOf: IntArray) {
        val n = mag.size
        var lastPeak = -1
        for (b in 0 until n) {
            val m = mag[b]
            val isPeak = (b < 1 || m > mag[b - 1]) && (b < 2 || m > mag[b - 2]) &&
                (b + 1 >= n || m >= mag[b + 1]) && (b + 2 >= n || m >= mag[b + 2])
            if (!isPeak) continue
            if (lastPeak < 0) {
                for (k in 0..b) peakOf[k] = b
            } else {
                var valley = lastPeak + 1
                for (k in lastPeak + 1 until b) if (mag[k] < mag[valley]) valley = k
                for (k in lastPeak until valley) peakOf[k] = lastPeak
                for (k in valley..b) peakOf[k] = b
            }
            lastPeak = b
        }
        if (lastPeak < 0) for (k in 0 until n) peakOf[k] = k else for (k in lastPeak until n) peakOf[k] = lastPeak
    }
}
