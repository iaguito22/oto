package io.github.iaguito22.oto.dj

import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Tramos de A y de B (ms) que lee este puente. Son los mismos al adelantar la separación de voces, al renderizar en Oto y
 * en un proceso aparte: decodificar lo mismo da las mismas muestras y las mismas ventanas, así que esas voces valen tal
 * cual. Con una duración desconocida (null o 0), sin recortar al final.
 */
fun DjBridgeSpec.sliceRanges(outgoingDurMs: Long?, inDurMs: Long?): Pair<LongRange, LongRange> {
    fun Long.within(durMs: Long?) = if (durMs != null && durMs > 0L) coerceAtMost(durMs) else this
    val aCrossSpan = max(transitionDurationMs, (transitionDurationMs * outgoingTempoRatio).roundToLong())
    val aFrom = minOf(preRollStartMs - 600L, if (loopCellStartMs >= 0L) loopCellStartMs - 600L else preRollStartMs).coerceAtLeast(0L)
    val aEnd = maxOf(
        cueOutEndMs,
        cueOutStartMs + aCrossSpan,
        if (loopCellStartMs >= 0L) loopCellStartMs + loopCellMs else 0L,
    ) + brakeDurationMs + 1_600L
    val bFrom = (minOf(entryInMs, lyricLoop?.inPhraseStartMs ?: entryInMs) - 3_200L).coerceAtLeast(0L)
    val bCrossSpan = (transitionDurationMs * tempoMatchRatio).roundToLong()
    val bGlideSpan = DjTempoMatch.returnGlideSourceMs(bpmA * outgoingTempoRatio, tempoMatchRatio)
    val bEnd = max(dryBResumeMs + 3_500L, entryInMs + bCrossSpan + bGlideSpan + postRollMs + 4_500L)
    return (aFrom..aEnd.within(outgoingDurMs)) to (bFrom..bEnd.within(inDurMs))
}
