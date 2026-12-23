package io.github.iaguito22.oto.dj

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Canción de prueba que dice por dónde va: un tono que sube [HZ_PER_S] por segundo, y la frecuencia que se oye es el punto
 * de la canción que suena, sin fiarse de ninguna cuenta del puente. Muy cerca de 1× el estirado no conserva el tono
 * (hasta un 0,45 %, `DjStretch`): otro tono fijo ([pilot]) lleva el mismo cambio y lo descuenta.
 */
internal object SweepProbe {
    const val HZ_PER_S = 60.0
    const val A_HZ = 7_000.0
    const val B_HZ = 1_200.0
    /** El tono fijo de cada canción, fuera de lo que recorren los que suben. */
    private fun pilot(baseHz: Double) = if (baseHz == B_HZ) 5_600.0 else 6_400.0
    private const val N = 4096
    private const val SR = 48_000

    /** Tono de una canción que empieza en [baseHz], desde su ms [originMs]. */
    fun track(baseHz: Double, originMs: Long, seconds: Int, amp: Double = 0.25): FloatArray {
        val pcm = FloatArray(seconds * SR * 2)
        for (f in 0 until seconds * SR) {
            val t = originMs / 1000.0 + f.toDouble() / SR
            val v = (amp * (sin(2.0 * PI * (baseHz * t + HZ_PER_S * t * t / 2.0)) + 0.5 * sin(2.0 * PI * pilot(baseHz) * t))).toFloat()
            pcm[f * 2] = v; pcm[f * 2 + 1] = v
        }
        return pcm
    }

    /** Ms de la canción de [baseHz] que suena alrededor de la trama [frame]; null si no se oye con claridad. */
    fun songMsAt(pcm: FloatArray, frame: Int, baseHz: Double, maxSongMs: Double = 90_000.0): Double? {
        val from = frame - N / 2
        if (from < 0 || (from + N) * 2 > pcm.size) return null
        val re = DoubleArray(N) { 0.5 * (pcm[(from + it) * 2] + pcm[(from + it) * 2 + 1]) * (0.5 - 0.5 * cos(2.0 * PI * it / N)) }
        val im = DoubleArray(N)
        fft(re, im)
        fun mag(k: Int) = sqrt(re[k] * re[k] + im[k] * im[k])
        /** Frecuencia del tono más fuerte entre las dos; null por debajo de −38 dB de uno a 0,25. */
        fun peak(fromHz: Double, toHz: Double): Double? {
            val k = ((fromHz * N / SR).toInt()..(toHz * N / SR).toInt().coerceAtMost(N / 2 - 2)).maxBy(::mag)
            if (mag(k) < 0.25 * N / 4 * 0.0126) return null
            val (a, b, c) = Triple(ln(mag(k - 1) + 1e-12), ln(mag(k) + 1e-12), ln(mag(k + 1) + 1e-12))
            return (k + 0.5 * (a - c) / (a - 2 * b + c)) * SR / N
        }
        val fixed = pilot(baseHz)
        val top = baseHz + HZ_PER_S * maxSongMs / 1000.0
        val heard = peak(baseHz, if (baseHz < fixed) minOf(top, fixed - 100.0) else top) ?: return null
        val pitch = (peak(fixed * 0.99, fixed * 1.01) ?: return null) / fixed
        return (heard / pitch - baseHz) / HZ_PER_S * 1000.0
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val r = re[i]; re[i] = re[j]; re[j] = r; val m = im[i]; im[i] = im[j]; im[j] = m }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            for (s in 0 until n step len) for (k in 0 until len / 2) {
                val wr = cos(ang * k); val wi = sin(ang * k)
                val p = s + k; val q = p + len / 2
                val xr = re[q] * wr - im[q] * wi; val xi = re[q] * wi + im[q] * wr
                re[q] = re[p] - xr; im[q] = im[p] - xi
                re[p] += xr; im[p] += xi
            }
            len = len shl 1
        }
    }

    /**
     * [errors] sin los ratos de menos de un cuarto de segundo: al volver a 1× el estirado deshace los giros de fase de cada
     * tono por su lado y la frecuencia engaña ~0,2 s. Un reloj mal llevado dura más; los golpes ([worstClick]) lo confirman.
     */
    fun steady(errors: List<Double>, side: Int = 4): List<Double> = errors.indices.map { i ->
        errors.subList(maxOf(0, i - side), minOf(errors.size, i + side + 1)).sorted().let { it[it.size / 2] }
    }

    private const val CLICK_MS = 500
    private fun clickHz(baseHz: Double) = if (baseHz == B_HZ) 1_500.0 else 3_000.0

    /** Un golpe de 8 ms cada medio segundo de la canción. */
    fun clicks(baseHz: Double, seconds: Int): FloatArray {
        val pcm = FloatArray(seconds * SR * 2)
        val half = SR / 250
        for (c in 1 until seconds * 1000 / CLICK_MS) for (k in -half until half) {
            val f = c * CLICK_MS * (SR / 1000) + k
            val v = (0.4 * (0.5 + 0.5 * cos(PI * k / half)) * cos(2.0 * PI * clickHz(baseHz) * k / SR)).toFloat()
            pcm[f * 2] = v; pcm[f * 2 + 1] = v
        }
        return pcm
    }

    /** Peor distancia en ms entre cada golpe de [clicks] y la trama en que el reloj del puente lo espera, y cuántos se oyen. */
    fun worstClick(r: RenderedDjBridge, outUntilMs: Long = Long.MAX_VALUE): Pair<Double, Int> {
        val switch = (r.audibleSwitchMs * 48).toInt()
        val reach = 9_600
        val win = SR / 125
        var worst = 0.0; var heard = 0
        for (f in reach + win until r.totalFrames - reach - win step 48) {
            val incoming = f >= switch
            if (!incoming && f / 48L > outUntilMs - 250L) continue
            val here = r.songMsAt(f, incoming)
            val step = here - r.songMsAt(f - 48, incoming)
            if (step <= 0.0 || step > 3.0 || (here / CLICK_MS).toInt() == ((here - step) / CLICK_MS).toInt()) continue
            if (abs(r.songMsAt(f + reach, incoming) - r.songMsAt(f - reach, incoming) - reach / 24.0) > 60.0) continue
            val w = 2.0 * PI * clickHz(if (incoming) B_HZ else A_HZ) / SR
            var best = 0.0; var at = 0
            for (d in -reach..reach step 48) {
                var c = 0.0; var s = 0.0
                for (k in -win / 2 until win / 2) {
                    val x = r.stereoPcm[(f + d + k) * 2] * (0.5 + 0.5 * cos(2.0 * PI * k / win))
                    c += x * cos(w * k); s += x * sin(w * k)
                }
                val e = c * c + s * s
                if (e > best) { best = e; at = d }
            }
            // −30 dB del golpe entero.
            if (sqrt(best) < 0.4 * win * 0.19 * 0.0316) continue
            heard++
            worst = maxOf(worst, abs(at / 48.0))
        }
        return worst to heard
    }

    /** Peor error en ms de lo que se enseña y de la cuenta a 1× de antes frente a lo que suena, en todo el puente. */
    class Worst(val now: Double, val before: Double, val atMs: Long, val measured: Int, val total: Int)

    /** [outUntilMs]: hasta qué ms del puente suena A de verdad; después solo queda su eco, que repite lo de antes. */
    fun worst(r: RenderedDjBridge, outUntilMs: Long = Long.MAX_VALUE): Worst {
        val switch = (r.audibleSwitchMs * 48).toInt()
        var before = 0.0; var total = 0
        val errors = ArrayList<Double>(); val times = ArrayList<Long>()
        for (f in N until r.totalFrames - N step 2_400) {
            val incoming = f >= switch
            if (!incoming && f / 48L > outUntilMs - 50L) continue
            // En el salto de un bucle suenan los dos trozos a la vez: no hay un punto que medir.
            val ahead = r.songMsAt(f + N / 2 + 1_000, incoming) - r.songMsAt(f - N / 2 - 1_000, incoming)
            if (abs(ahead - (N + 2_000) / 48.0) > 30.0) continue
            total++
            val real = songMsAt(r.stereoPcm, f, if (incoming) B_HZ else A_HZ) ?: continue
            val old = if (incoming) r.endBTrackMs - (r.totalFrames - f) / 48.0 else r.spec.preRollStartMs + f / 48.0
            before = maxOf(before, abs(old - real))
            errors += r.songMsAt(f, incoming) - real
            times += f / 48L
        }
        val steady = steady(errors).map(::abs)
        val i = steady.indices.maxBy { steady[it] }
        return Worst(steady[i], before, times[i], errors.size, total)
    }
}
