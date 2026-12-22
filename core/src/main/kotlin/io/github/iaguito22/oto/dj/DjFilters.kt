package io.github.iaguito22.oto.dj

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// Filtros con estado: se crea uno por canal y por tramo.

/** Secciones biquad en forma directa II transpuesta (doble precisión en estado interno). */
class Biquad(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double,
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    fun processSample(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    companion object {
        private val INV_SQRT2 = 1.0 / sqrt(2.0)

        fun lowpass(cutoffHz: Double, sampleRate: Int, q: Double = INV_SQRT2): Biquad {
            val fc = cutoffHz.coerceIn(10.0, sampleRate * 0.45)
            val w0 = 2.0 * PI * fc / sampleRate
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            val b0 = (1.0 - cosW) * 0.5 / a0
            val b1 = (1.0 - cosW) / a0
            return Biquad(b0, b1, b0, (-2.0 * cosW) / a0, (1.0 - alpha) / a0)
        }

        fun highpass(cutoffHz: Double, sampleRate: Int, q: Double = INV_SQRT2): Biquad {
            val fc = cutoffHz.coerceIn(10.0, sampleRate * 0.45)
            val w0 = 2.0 * PI * fc / sampleRate
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            val b0 = (1.0 + cosW) * 0.5 / a0
            val b1 = -(1.0 + cosW) / a0
            return Biquad(b0, b1, b0, (-2.0 * cosW) / a0, (1.0 - alpha) / a0)
        }

        /** Pasa-todo de 2º orden para alinear fase en crossovers Linkwitz-Riley de 3 bandas. */
        fun allpass(cutoffHz: Double, sampleRate: Int, q: Double = INV_SQRT2): Biquad {
            val fc = cutoffHz.coerceIn(10.0, sampleRate * 0.45)
            val w0 = 2.0 * PI * fc / sampleRate
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            val b0 = (1.0 - alpha) / a0
            val b1 = (-2.0 * cosW) / a0
            return Biquad(b0, b1, 1.0, b1, b0)
        }

        /** Filtro peaking/bell para atenuar o realzar una banda concreta sin alterar graves ni agudos. */
        fun peaking(centerHz: Double, sampleRate: Int, gainDb: Double, q: Double = 0.85): Biquad {
            val fc = centerHz.coerceIn(20.0, sampleRate * 0.45)
            val a = Math.pow(10.0, gainDb / 40.0)
            val w0 = 2.0 * PI * fc / sampleRate
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val b0 = 1.0 + alpha * a
            val b1 = -2.0 * cosW
            val b2 = 1.0 - alpha * a
            val a0 = 1.0 + alpha / a
            val a1 = -2.0 * cosW
            val a2 = 1.0 - alpha / a
            return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }
    }
}

/** Ponderación K oficial ITU-R BS.1770-4 parametrizada para cualquier frecuencia de muestreo. */
class KWeightingFilter(sampleRate: Int) {
    private val stage1: Biquad
    private val stage2: Biquad

    init {
        // Etapa 1: estante de agudos (+4 dB sobre ~1.68 kHz).
        val f0 = 1681.974450955533
        val gainDb = 3.999843853973347
        val q1 = 0.7071752369554196
        val k1 = tan(PI * min(f0, sampleRate * 0.45) / sampleRate)
        val vh = 10.0.pow(gainDb / 20.0)
        val vb = vh.pow(0.4996667741545416)
        val a01 = 1.0 + k1 / q1 + k1 * k1
        stage1 = Biquad(
            b0 = (vh + vb * k1 / q1 + k1 * k1) / a01,
            b1 = 2.0 * (k1 * k1 - vh) / a01,
            b2 = (vh - vb * k1 / q1 + k1 * k1) / a01,
            a1 = 2.0 * (k1 * k1 - 1.0) / a01,
            a2 = (1.0 - k1 / q1 + k1 * k1) / a01,
        )

        // Etapa 2: pasa-altos RLB (~38.14 Hz).
        val f2 = 38.13547087602444
        val q2 = 0.5003270373238773
        val k2 = tan(PI * min(f2, sampleRate * 0.45) / sampleRate)
        val a02 = 1.0 + k2 / q2 + k2 * k2
        stage2 = Biquad(
            b0 = 1.0 / a02,
            b1 = -2.0 / a02,
            b2 = 1.0 / a02,
            a1 = 2.0 * (k2 * k2 - 1.0) / a02,
            a2 = (1.0 - k2 / q2 + k2 * k2) / a02,
        )
    }

    fun stepMono(sample: Double): Double =
        stage2.processSample(stage1.processSample(sample))
}
