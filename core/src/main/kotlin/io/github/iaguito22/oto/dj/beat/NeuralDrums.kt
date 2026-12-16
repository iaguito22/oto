package io.github.iaguito22.oto.dj.beat

/** Golpes de batería en cada pulso de la rejilla de la IA. [hit]: golpe (bombo, o bombo y caja) en el pulso. */
class BeatDrums(val hit: BooleanArray)

/**
 * «Golpe en cada pulso» sin separar la batería: subidas bruscas (flujo) del mismo log-mel que usa el modelo en graves
 * (30–150 Hz, bombo), cuerpo (150–500 Hz) y caja/palmada (1–6 kHz), en cada pulso (±40 ms). Cada grupo se mide frente
 * a su propio nivel típico en la canción y la caja pesa la mitad: sumados sin más, mandaban los medios (muchas más
 * bandas) y cualquier ataque de voz, guitarra o sinte contaba como golpe. Un compás lo tiene si hay golpe en todos sus
 * pulsos menos uno.
 *
 * Afinado con Iago (11/12): sus zonas de 7 canciones (851 compases) y sus votos de la ronda 6, donde dijo «no» a 29 de
 * los 34 tramos que el detector anterior marcaba de más. Frente a sus zonas: 82 % de compases iguales, 42 que faltan y
 * 112 de más (antes 80 %, 5 y 165). Mismas cuentas que `scratchpad/lab-ritmo/golpe_barrido2.py`.
 */
internal object NeuralDrums {
    private const val WINDOW = 2
    private const val HIT = 0.8
    /** Peso de graves, cuerpo y caja. */
    private val WEIGHTS = doubleArrayOf(1.0, 1.0, 0.5)
    private const val REF_PERCENTILE = 0.90
    /** Nivel típico mínimo por banda del grupo, para que un grupo casi mudo no convierta el ruido en golpes. */
    private const val MIN_REF_PER_BAND = 0.5
    private const val FRAME_MS = 1000.0 / BeatLogMel.FPS
    private const val BLOCK = 1500

    fun analyze(spec: BeatLogMel, beatsMs: List<Long>): BeatDrums {
        val n = spec.frameCount
        val bands = BeatLogMel.N_MELS
        val group = IntArray(bands) { j ->
            val hz = spec.bandPeakHz[j]
            when {
                hz >= 30.0 && hz < 150.0 -> 0
                hz >= 150.0 && hz < 500.0 -> 1
                hz >= 1000.0 && hz < 6000.0 -> 2
                else -> -1
            }
        }
        val flux = Array(3) { FloatArray(n) }
        val blockFrames = BeatLogMel.BLOCK_FRAMES
        var prevBlock: FloatArray? = null
        var prevOffset = 0
        var f = 0
        var blockIdx = 0
        while (f < n) {
            val block = spec.blockAt(blockIdx)
            val count = minOf(blockFrames, n - f)
            for (i in 0 until count) {
                val o = i * bands
                val pb = prevBlock
                if (pb != null) {
                    var f0 = 0f
                    var f1 = 0f
                    var f2 = 0f
                    for (j in 0 until bands) {
                        val g = group[j]
                        if (g < 0) continue
                        val d = block[o + j] - pb[prevOffset + j]
                        if (d > 0f) {
                            when (g) {
                                0 -> f0 += d
                                1 -> f1 += d
                                else -> f2 += d
                            }
                        }
                    }
                    flux[0][f] = f0
                    flux[1][f] = f1
                    flux[2][f] = f2
                }
                prevBlock = block
                prevOffset = o
                f++
            }
            blockIdx++
        }
        val bandsIn = IntArray(3)
        for (g in group) if (g >= 0) bandsIn[g]++
        val m = beatsMs.size
        val strength = DoubleArray(m)
        if (n > 0) {
            for (g in 0 until 3) {
                val on = DoubleArray(m) { k ->
                    val c = Math.rint(beatsMs[k] / FRAME_MS).toInt().coerceIn(0, n - 1)
                    var mx = Float.NEGATIVE_INFINITY
                    for (q in maxOf(0, c - WINDOW)..minOf(n - 1, c + WINDOW)) if (flux[g][q] > mx) mx = flux[g][q]
                    mx.toDouble()
                }
                val ref = maxOf(percentile(on, REF_PERCENTILE), MIN_REF_PER_BAND * bandsIn[g])
                if (ref <= 0.0) continue
                for (k in 0 until m) strength[k] += WEIGHTS[g] * on[k] / ref
            }
        }
        return BeatDrums(BooleanArray(m) { strength[it] >= HIT })
    }

    /** Para cada compás `[inicio, fin)` (ms): golpe en todos sus pulsos menos uno. */
    fun bars(beatsMs: List<Long>, drums: BeatDrums, bars: List<Pair<Long, Long>>): BooleanArray {
        val golpe = BooleanArray(bars.size)
        var bi = 0
        for ((i, bar) in bars.withIndex()) {
            val (a, b) = bar
            while (bi < beatsMs.size && beatsMs[bi] < a - 1) bi++
            var j = bi
            var count = 0
            var hits = 0
            while (j < beatsMs.size && beatsMs[j] < b - 1) {
                count++
                if (drums.hit[j]) hits++
                j++
            }
            golpe[i] = count >= 2 && hits >= count - 1
        }
        return golpe
    }

    /** Percentil con interpolación lineal (como `numpy.percentile`). */
    private fun percentile(v: DoubleArray, q: Double): Double {
        if (v.isEmpty()) return 0.0
        val s = v.sortedArray()
        val pos = q * (s.size - 1)
        val lo = pos.toInt()
        val hi = minOf(lo + 1, s.size - 1)
        return s[lo] + (pos - lo) * (s[hi] - s[lo])
    }
}
