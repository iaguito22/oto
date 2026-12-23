package io.github.iaguito22.oto.dj

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Por dónde va una canción (ms suyos) en cada trama del puente. Dentro del cruce una canción puede ir estirada o repetir un
 * trozo: contar a 1× desde un extremo descolocaba la letra y la barra. Tramos rectos entre [frames] y [songMs]; fuera de
 * ellos, a 1×. Un salto (un bucle) son dos puntos seguidos.
 */
class BridgeClock(val sampleRate: Int, val frames: IntArray, val songMs: DoubleArray) {
    init { require(frames.isNotEmpty() && frames.size == songMs.size) }

    fun at(frame: Int): Double {
        val msPerFrame = 1000.0 / sampleRate
        if (frame <= frames[0]) return songMs[0] + (frame - frames[0]) * msPerFrame
        val last = frames.lastIndex
        if (frame >= frames[last]) return songMs[last] + (frame - frames[last]) * msPerFrame
        var lo = 0
        var hi = last
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (frames[mid] <= frame) lo = mid else hi = mid
        }
        val span = frames[hi] - frames[lo]
        return if (span <= 0) songMs[hi] else songMs[lo] + (songMs[hi] - songMs[lo]) * (frame - frames[lo]) / span
    }

    /** Lo mismo con la posición en ms dentro del puente (el WAV del móvil). */
    fun atMs(bridgeMs: Long): Long = at((bridgeMs * sampleRate / 1000L).toInt()).roundToLong()

    override fun equals(other: Any?): Boolean = other is BridgeClock && sampleRate == other.sampleRate &&
        frames.contentEquals(other.frames) && songMs.contentEquals(other.songMs)

    override fun hashCode(): Int = 31 * frames.contentHashCode() + songMs.contentHashCode()

    companion object {
        /** A 1× pasando por [songMs] en la trama [frame]. */
        fun steady(sampleRate: Int, frame: Int, songMs: Double) = BridgeClock(sampleRate, intArrayOf(frame), doubleArrayOf(songMs))

        fun of(sampleRate: Int, points: List<Pair<Int, Double>>) =
            BridgeClock(sampleRate, IntArray(points.size) { points[it].first }, DoubleArray(points.size) { points[it].second })
    }
}

/** Apunta el recorrido de una canción mientras se hace el cruce, en tramas del cruce y de su tramo decodificado. */
internal class BridgeTrace {
    private val out = ArrayList<Double>()
    private val src = ArrayList<Double>()
    /** Pendiente con la que empezó el último tramo recto: comparar con ella y no con la cuerda evita comerse una curva. */
    private var slope = Double.NaN

    fun clear() { out.clear(); src.clear(); slope = Double.NaN }

    private fun add(outFrame: Double, srcFrame: Double) {
        // Con velocidad fija basta un punto en cada extremo. Una vuelta de un bucle puede empezar una trama antes por redondeo.
        val n = out.size
        val f = if (n > 0) max(outFrame, out[n - 1]) else outFrame
        val step = if (n > 0) f - out[n - 1] else 0.0
        if (n >= 2 && step > 0.0 && abs(src[n - 2] + slope * (f - out[n - 2]) - srcFrame) < STRAIGHT_FRAMES) {
            out[n - 1] = f
            src[n - 1] = srcFrame
            return
        }
        slope = if (step > 0.0) (srcFrame - src[n - 1]) / step else Double.NaN
        out += f
        src += srcFrame
    }

    /**
     * Suenan [frames] tramas de la canción desde [srcStart] a partir de la trama [outStart] del cruce, a la velocidad
     * [speed] (por trama de la canción; null, a 1×). [real]: la trama de verdad de cada una si se repite un trozo.
     */
    fun play(outStart: Int, srcStart: Int, frames: Int, speed: FloatArray? = null, real: ((Int) -> Int)? = null) {
        if (frames <= 0) return
        var at = outStart.toDouble()
        var i = 0
        var expected = Int.MIN_VALUE
        while (i <= frames) {
            val e = srcStart + i
            val r = real?.invoke(e) ?: e
            if (i == 0 || i == frames || i % STEP == 0 || r != expected) {
                if (i > 0 && r != expected) add(at, expected.toDouble())
                add(at, r.toDouble())
            }
            expected = r + 1
            if (i < frames) at += 1.0 / (speed?.takeIf { it.isNotEmpty() }?.get(minOf(i, speed.lastIndex))?.coerceIn(0.55f, 1.85f) ?: 1f)
            i++
        }
    }

    /** Todo lo apuntado, [frames] tramas del cruce más tarde. */
    fun shift(frames: Int) { for (i in out.indices) out[i] += frames }

    /** En tramas del puente ([preRoll] delante) y ms de la canción ([originMs], donde empieza su tramo decodificado). */
    fun points(preRoll: Int, originMs: Long, sr: Int): List<Pair<Int, Double>> =
        out.indices.map { out[it].roundToInt() + preRoll to originMs + src[it] * 1000.0 / sr }

    private companion object {
        const val STEP = 480
        /** 0,2 ms a 48 kHz. */
        const val STRAIGHT_FRAMES = 10.0
    }
}
