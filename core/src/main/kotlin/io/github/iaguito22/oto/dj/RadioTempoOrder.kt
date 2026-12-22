package io.github.iaguito22.oto.dj

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Orden de lo que viene en la radio para que las mezclas puedan ir a tempo y en clave (Iago, 24/11: en la radio casi
 * todo eran fundidos; «se podría manipular como en DJ normal»). Son las mismas canciones y en un orden afín: la radio
 * llega ordenada por parecido a la canción de partida y se conserva cercanía al orden original siempre que haya
 * continuidad de tempo y clave.
 */
object RadioTempoOrder {
    /**
     * Ventana de búsqueda de [reorder] genérico por rango entero.
     */
    const val LOOKAHEAD = 6

    private const val TIGHT_STRETCH_PCT = 6.5
    private const val KEY_CLASH_STEPS = 4
    private const val KEY_CLASH_MIN_CONF = 0.35
    private const val MAX_POLISH_PASSES = 12
    /** Dos seguidas del mismo artista: peor que un tempo lejano (14), para no deshacer lo que separó el aleatorio. */
    private const val SAME_ARTIST_COST = 16.0

    const val FITS = 0
    const val FITS_KEY_CLASH = 1
    const val UNKNOWN = 2
    const val FAR = 3
    const val OFF_VIBE = 4

    /** Rango de una candidata tras otra: encaja en tempo y tono, solo en tempo, sin saber o lejos. */
    fun rankOf(verdict: DjTempoMatch.TempoVerdict, harmony: Double?): Int = rankOf(verdict, harmony, vibeCompatible = true)

    fun rankOf(verdict: DjTempoMatch.TempoVerdict, harmony: Double?, vibeCompatible: Boolean): Int {
        val base = when {
            verdict.fit == DjTempoMatch.TempoFit.Fits && (harmony ?: 1.0) >= DjTempoMatch.MIN_BEAT_MATCH_HARMONY -> FITS
            verdict.fit == DjTempoMatch.TempoFit.Fits -> FITS_KEY_CLASH
            verdict.fit == DjTempoMatch.TempoFit.Unknown || verdict.fit == DjTempoMatch.TempoFit.NotApplicable -> UNKNOWN
            else -> FAR
        }
        return if (vibeCompatible) base else OFF_VIBE + base
    }

    private fun camelotClash(a: AudioMetrics?, b: AudioMetrics?): Boolean {
        if (a == null || b == null || a.camelot.isBlank() || b.camelot.isBlank()) return false
        if (min(a.keyConfidence, b.keyConfidence) < KEY_CLASH_MIN_CONF) return false
        return DjHarmonic.camelotDistance(a.camelot, b.camelot) >= KEY_CLASH_STEPS
    }

    /**
     * Coste continuo de pasar de [prev] a [id] en la radio:
     *  - Prioridad estricta por nivel: tempo limpio (≤ 6,5 %) + tono sin choque > tempo + tono > solo tempo > sin medir > lejos > vibe incompatible.
     *  - Dentro del mismo nivel, desempata por menor estiramiento, mejor armonía, mayor afinidad acústica y continuidad de volumen.
     */
    internal fun transitionCost(cache: AudioAnalysisCache, prev: String, id: String): Double {
        val a = cache.get(prev)
        val b = cache.get(id)
        val verdict = DjTempoMatch.tempoVerdict(
            cache.tempoProfile(prev),
            cache.tempoProfile(id),
            maxStretchPct = DjTempoMatch.MAX_DUAL_STRETCH_VOCAL_PCT,
            allowDualDeck = true,
        )
        val harmony = if (a != null && b != null) DjHarmonic.harmonicCompatibility(a, b) else 0.70
        val vibe = if (a != null && b != null) VibeCompatibility.evaluate(a, b) else null
        val vibeOk = vibe?.isCompatible ?: true
        val harmOk = harmony >= DjTempoMatch.MIN_BEAT_MATCH_HARMONY && !camelotClash(a, b)

        val tierBase = when {
            verdict.fit == DjTempoMatch.TempoFit.Fits && harmOk && verdict.stretchPct <= TIGHT_STRETCH_PCT -> 0.0
            verdict.fit == DjTempoMatch.TempoFit.Fits && harmOk -> 1.4
            verdict.fit == DjTempoMatch.TempoFit.Fits -> 3.0
            verdict.fit == DjTempoMatch.TempoFit.Unknown || verdict.fit == DjTempoMatch.TempoFit.NotApplicable -> 6.0
            else -> 14.0
        }
        val vibePenalty = if (vibeOk) 0.0 else 22.0
        val stretchCost = (verdict.stretchPct.coerceIn(0.0, 15.0) / 15.0) * 0.45
        val harmCost = (1.0 - harmony.coerceIn(0.0, 1.0)) * 0.35
        val vibeCost = if (vibe != null) (1.0 - vibe.score.coerceIn(0.0, 1.0)) * 0.25 else 0.0
        val lufsDropCost = if (a != null && b != null) {
            (max(0.0, a.integratedLufs - b.integratedLufs - 3.5) / 8.0).coerceAtMost(0.30)
        } else 0.0
        return tierBase + vibePenalty + stretchCost + harmCost + vibeCost + lufsDropCost
    }

    /**
     * Reordena [ids] detrás de [prevId] optimizando la cadena completa de transiciones (tempo, clave, estiramiento y
     * continuidad de energía) mediante construcción con heurística de continuación + pulido local (reubicación y 2-opt),
     * manteniendo una penalización suave por desplazamiento respecto al orden original de la radio.
     * Sin tempos medidos no cambia nada. Con [artists] (clave de artista por id) evita además juntar al mismo artista.
     */
    fun reorder(cache: AudioAnalysisCache, prevId: String, ids: List<String>, artists: Map<String, String> = emptyMap()): List<String> {
        val n = ids.size
        if (n <= 1) return ids
        if (cache.tempoProfile(prevId) == null && ids.none { cache.tempoProfile(it) != null }) return ids

        // Matriz de costes precalculada: índice 0 = prevId, 1..n = ids[0..n-1].
        val nodes = Array(n + 1) { if (it == 0) prevId else ids[it - 1] }
        val cost = Array(n + 1) { DoubleArray(n + 1) }
        for (i in 0..n) {
            for (j in 1..n) {
                if (i == j) continue
                val artist = artists[nodes[i]].orEmpty()
                val repeated = artist.isNotEmpty() && artist == artists[nodes[j]]
                cost[i][j] = transitionCost(cache, nodes[i], nodes[j]) + if (repeated) SAME_ARTIST_COST else 0.0
            }
        }
        fun isFit(i: Int, j: Int): Boolean = cost[i][j] < 5.5

        // 1. Construcción inicial: elige el mejor siguiente combinando coste inmediato, grado de continuación
        //    (evitar callejones sin salida) y cercanía al orden original.
        val used = BooleanArray(n + 1)
        val seq = IntArray(n)
        var prev = 0
        for (slot in 0 until n) {
            var bestNode = -1
            var bestScore = Double.POSITIVE_INFINITY
            for (cand in 1..n) {
                if (used[cand]) continue
                val edge = cost[prev][cand]
                // Mirar si cand tiene al menos una buena continuación entre los restantes.
                var bestNext = Double.POSITIVE_INFINITY
                for (nxt in 1..n) {
                    if (!used[nxt] && nxt != cand) {
                        val c2 = cost[cand][nxt]
                        if (c2 < bestNext) bestNext = c2
                    }
                }
                val futureTerm = if (bestNext < Double.POSITIVE_INFINITY) 0.35 * bestNext else 0.0
                val dispPenalty = abs((cand - 1) - slot) * 0.08
                val sc = edge + futureTerm + dispPenalty
                if (sc < bestScore) {
                    bestScore = sc
                    bestNode = cand
                }
            }
            seq[slot] = bestNode
            used[bestNode] = true
            prev = bestNode
        }

        fun pathCost(arr: IntArray): Double {
            var total = cost[0][arr[0]] + abs((arr[0] - 1) - 0) * 0.08
            for (i in 0 until n - 1) {
                total += cost[arr[i]][arr[i + 1]] + abs((arr[i + 1] - 1) - (i + 1)) * 0.08
            }
            return total
        }

        // 2. Pulido local (reubicación de un tema + inversión 2-opt de tramos) para eliminar rupturas de tempo/clave.
        var curCost = pathCost(seq)
        val trial = IntArray(n)
        var pass = 0
        while (pass < MAX_POLISH_PASSES) {
            pass++
            var improved = false

            // Reubicación (Or-opt de longitud 1).
            for (i in 0 until n) {
                val elem = seq[i]
                var bestJ = -1
                var bestC = curCost - 1e-6
                for (j in 0 until n) {
                    if (i == j) continue
                    // Construir secuencia con elem movido de i a j.
                    var k = 0
                    for (p in 0 until n) {
                        if (p == i) continue
                        if (k == j) trial[k++] = elem
                        trial[k++] = seq[p]
                    }
                    if (k == j) trial[k] = elem
                    val c = pathCost(trial)
                    if (c < bestC) {
                        bestC = c
                        bestJ = j
                    }
                }
                if (bestJ >= 0) {
                    var k = 0
                    for (p in 0 until n) {
                        if (p == i) continue
                        if (k == bestJ) trial[k++] = elem
                        trial[k++] = seq[p]
                    }
                    if (k == bestJ) trial[k] = elem
                    trial.copyInto(seq)
                    curCost = bestC
                    improved = true
                }
            }

            // Inversión 2-opt de segmentos.
            for (i in 0 until n - 1) {
                for (j in i + 1 until n) {
                    seq.copyInto(trial)
                    var l = i
                    var r = j
                    while (l < r) {
                        val tmp = trial[l]
                        trial[l] = trial[r]
                        trial[r] = tmp
                        l++
                        r--
                    }
                    val c = pathCost(trial)
                    if (c < curCost - 1e-6) {
                        trial.copyInto(seq)
                        curCost = c
                        improved = true
                    }
                }
            }

            if (!improved) break
        }

        // Si el orden original no tenía ningún salto mejorable (p. ej. todos Unknown), conservarlo.
        // Tampoco se cambia por uno peor: así repetir el ajuste sobre su propio resultado no lo hace oscilar.
        val orig = IntArray(n) { it + 1 }
        val origCost = pathCost(orig)
        if (origCost < curCost - 1e-6) return ids
        if (origCost <= curCost + 1e-6 && (0 until n).all { i -> isFit(if (i == 0) 0 else orig[i - 1], orig[i]) == isFit(if (i == 0) 0 else seq[i - 1], seq[i]) }) {
            return ids
        }
        return List(n) { ids[seq[it] - 1] }
    }

    fun reorder(prevId: String, ids: List<String>, rank: (prev: String, id: String) -> Int): List<String> {
        val left = ids.toMutableList()
        val out = ArrayList<String>(ids.size)
        var prev = prevId
        while (left.isNotEmpty()) {
            val pick = left.take(LOOKAHEAD).minBy { rank(prev, it) }
            out += pick
            left.remove(pick)
            prev = pick
        }
        return out
    }
}
