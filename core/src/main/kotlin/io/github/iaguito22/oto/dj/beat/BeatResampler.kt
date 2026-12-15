package io.github.iaguito22.oto.dj.beat

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Remuestreo en streaming al ritmo del modelo de pulsos: sinc con ventana Kaiser, polifásico racional, fase lineal y
 * alineado (la salida `m` es el instante `m / outRate` de la entrada). Plano hasta el 91 % del Nyquist de salida y
 * −70 dB desde el 100 %. Es el mismo cálculo que la referencia del laboratorio: con él, la IA da los mismos pulsos que
 * con el remuestreo de ffmpeg (99–100 % a ±20 ms en 11 canciones).
 */
internal class BeatResampler(
    inRate: Int,
    outRate: Int,
    private val sink: Sink,
) {
    /** Recibe cada muestra remuestreada (sin cajas: son ~22 000 por segundo). */
    fun interface Sink {
        fun accept(x: Float)
    }

    private val passthrough = inRate == outRate
    private val up: Long
    private val down: Long
    private val half: Int
    private val taps: Int
    private val phases: Int
    private val table: FloatArray

    // Entrada pendiente: buf[0] es la muestra de índice absoluto bufStart (las negativas son ceros del arranque).
    private var buf = FloatArray(8192)
    private var bufStart = 0L
    private var bufLen = 0
    private var totalIn = 0L
    private var nextOut = 0L
    private var finished = false

    init {
        require(inRate > 0 && outRate > 0)
        val g = gcd(inRate, outRate)
        up = (outRate / g).toLong()
        down = (inRate / g).toLong()
        val nyq = minOf(inRate, outRate) / 2.0
        val fc = 0.955 * nyq / inRate
        val df = 0.09 * nyq / inRate
        val atten = 70.0
        val beta = 0.1102 * (atten - 8.7)
        val n = ceil((atten - 7.95) / (14.36 * df)).toInt()
        val halfLen = n / 2.0
        half = ceil(halfLen).toInt()
        taps = 2 * half
        phases = if (up <= MAX_PHASES) up.toInt() else MAX_PHASES.toInt()
        table = FloatArray(if (passthrough) 0 else phases * taps)
        if (!passthrough) {
            val i0Beta = besselI0(beta)
            for (p in 0 until phases) {
                val frac = p.toDouble() / phases
                for (j in 0 until taps) {
                    val d = frac + (half - 1) - j
                    table[p * taps + j] = if (abs(d) >= halfLen) 0f else {
                        val x = 2.0 * fc * d
                        val s = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)
                        val r = d / halfLen
                        (2.0 * fc * s * besselI0(beta * sqrt(1.0 - r * r)) / i0Beta).toFloat()
                    }
                }
            }
            // Ceros antes del principio: la primera salida usa las entradas -half+1 .. half.
            bufStart = -(half - 1).toLong()
            bufLen = half - 1
        }
    }

    fun push(x: Float) {
        if (passthrough) {
            sink.accept(x)
            return
        }
        append(x)
        totalIn++
        drain(totalIn)
    }

    /** Vacía lo pendiente con ceros detrás (como la referencia) hasta la última salida dentro de la entrada. */
    fun finish() {
        if (passthrough || finished) return
        finished = true
        val limit = (totalIn * up + down - 1) / down
        for (i in 0..half) append(0f)
        drain(Long.MAX_VALUE, limit)
    }

    private fun append(x: Float) {
        if (bufLen == buf.size) {
            // Descarta lo que ya no necesita ninguna salida pendiente.
            val needFrom = (nextOut * down) / up - half + 1
            val drop = (needFrom - bufStart).coerceIn(0L, bufLen.toLong()).toInt()
            if (drop > 0) {
                System.arraycopy(buf, drop, buf, 0, bufLen - drop)
                bufLen -= drop
                bufStart += drop
            }
            if (bufLen == buf.size) buf = buf.copyOf(buf.size * 2)
        }
        buf[bufLen++] = x
    }

    /** Emite las salidas cuyas entradas ya están (índice máximo < [available]) y, al cerrar, hasta [limit]. */
    private fun drain(available: Long, limit: Long = Long.MAX_VALUE) {
        while (nextOut < limit) {
            val num = nextOut * down
            val base = num / up
            if (!finished && base + half >= available) return
            val phase = if (phases.toLong() == up) (num % up).toInt() else ((num % up) * phases / up).toInt()
            val first = (base - half + 1 - bufStart).toInt()
            if (first < 0 || first + taps > bufLen) return
            var acc = 0.0
            val t0 = phase * taps
            for (j in 0 until taps) acc += buf[first + j] * table[t0 + j]
            sink.accept(acc.toFloat())
            nextOut++
        }
    }

    companion object {
        private const val MAX_PHASES = 4096L

        private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

        /** Función de Bessel modificada de primera especie, orden 0 (serie). */
        internal fun besselI0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            val q = x * x / 4.0
            var k = 1
            while (k < 200) {
                term *= q / (k.toDouble() * k)
                sum += term
                if (term < sum * 1e-17) break
                k++
            }
            return sum
        }
    }
}
