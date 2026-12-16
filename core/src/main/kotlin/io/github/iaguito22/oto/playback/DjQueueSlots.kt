package io.github.iaguito22.oto.playback

/**
 * Qué le pasó a un puesto de la cola del DJ entre dos estados. Solo sirve para animar: dice *qué* cambió, nunca *por
 * qué* (un veto, un cambio de tempo o de ambiente se ven igual desde aquí).
 */
sealed interface DjSlotChange {
    /** La misma canción en el mismo puesto. */
    data object Same : DjSlotChange

    /** La canción ya estaba en la cola, en el puesto [from]: sube (avance ordinario) o baja (se movió). */
    data class Shifted(val from: Int) : DjSlotChange

    /** En este puesto había otra canción y la nueva no estaba en la cola: la sustituye. */
    data object Replaced : DjSlotChange

    /** Puesto nuevo, sin nada antes en él (al final de la cola, o la primera vez que se ve). */
    data object Entered : DjSlotChange
}

/**
 * Los puestos de la cola del DJ (01, 02, 03…) son fijos: lo que cambia es la canción que ocupa cada uno. Esto compara
 * dos colas (ids en orden) y dice, puesto a puesto, si la canción sube, se sustituye o entra.
 */
object DjQueueSlots {
    fun label(position: Int): String = (position + 1).toString().padStart(2, '0')

    /**
     * @param playing la que suena ahora, si se sabe: si estaba en [previous], todo lo anterior a ella (y ella) ya salió
     *   de la cola y el resto sube; sin ella se deduce el avance por cuántas coinciden.
     */
    fun changes(previous: List<String>, current: List<String>, playing: String? = null): List<DjSlotChange> {
        if (previous.isEmpty()) return List(current.size) { DjSlotChange.Entered }
        val k = advance(previous, current, playing)
        val taken = BooleanArray(previous.size)
        val result = arrayOfNulls<DjSlotChange>(current.size)
        // Primero las que siguen donde tocaba tras avanzar k puestos.
        for (j in current.indices) {
            val old = j + k
            if (old < previous.size && previous[old] == current[j]) {
                taken[old] = true
                result[j] = if (k == 0) DjSlotChange.Same else DjSlotChange.Shifted(old)
            }
        }
        // Luego las demás: si estaban en la cola (y no habían salido ya), se movieron; si no, son nuevas.
        for (j in current.indices) {
            if (result[j] != null) continue
            val from = nearest(previous, current[j], from = k, around = j + k, taken)
            result[j] = when {
                from >= 0 -> { taken[from] = true; DjSlotChange.Shifted(from) }
                j + k < previous.size -> DjSlotChange.Replaced
                else -> DjSlotChange.Entered
            }
        }
        return result.map { it!! }
    }

    /** Cuántos puestos avanzó la cola (los que salieron por arriba). */
    internal fun advance(previous: List<String>, current: List<String>, playing: String?): Int {
        if (current.isEmpty()) return 0
        if (playing != null) {
            val at = previous.indexOf(playing)
            if (at >= 0) return at + 1
        }
        var best = 0
        var bestMatches = matches(previous, current, 0)
        for (k in 1..previous.size) {
            val m = matches(previous, current, k)
            if (m > bestMatches) { best = k; bestMatches = m }
        }
        return best
    }

    private fun matches(previous: List<String>, current: List<String>, k: Int): Int {
        var n = 0
        for (j in current.indices) {
            val old = j + k
            if (old >= previous.size) break
            if (previous[old] == current[j]) n++
        }
        return n
    }

    private fun nearest(previous: List<String>, id: String, from: Int, around: Int, taken: BooleanArray): Int {
        var best = -1
        for (i in from until previous.size) {
            if (taken[i] || previous[i] != id) continue
            if (best < 0 || kotlin.math.abs(i - around) < kotlin.math.abs(best - around)) best = i
        }
        return best
    }
}
