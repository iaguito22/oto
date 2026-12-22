package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.DjBridgeSpec

// Tras mover la barra hacen falta 600 ms de audio para correlacionar, más margen para el ajuste de fase.
internal fun DjBridgeSpec.canJoinAfterSeek(positionMs: Long): Boolean =
    positionMs <= preRollStartMs || positionMs <= cueOutStartMs - 1_200L

/**
 * Dónde cae de verdad un salto a [positionMs] con la barra: justo antes de la marca (o encima, que en la barra es un píxel)
 * ya no hay audio para encajar el puente y la mezcla se perdía (#10). Se retrocede hasta el último punto que la conserva;
 * pasada la marca, se quiere saltar la mezcla y se respeta.
 */
internal fun DjBridgeSpec.seekKeepingMix(positionMs: Long): Long =
    if (canJoinAfterSeek(positionMs) || positionMs > cueOutStartMs + SEEK_MARK_SLACK_MS) positionMs
    else maxOf(preRollStartMs, cueOutStartMs - 1_200L).coerceAtLeast(0L)

/** Un píxel de la barra de «Ahora suena» en una canción de 4 minutos. */
private const val SEEK_MARK_SLACK_MS = 800L

internal const val BRIDGE_ARM_LEAD_MS = 35_000L

internal fun shouldRenderBridge(leadMs: Long, prefetched: Boolean): Boolean =
    leadMs >= 2_200L && (prefetched || leadMs <= BRIDGE_ARM_LEAD_MS)

/** Con qué se planeó una mezcla: análisis enteros y letra sincronizada de cada una (el móvil replanea si cambian). */
internal data class BridgeAnalysis(
    val outgoingComplete: Boolean,
    val incomingComplete: Boolean,
    val outgoingLyrics: Boolean = false,
    val incomingLyrics: Boolean = false,
) {
    fun improves(previous: BridgeAnalysis): Boolean =
        this != previous && (!previous.outgoingComplete || outgoingComplete) &&
            (!previous.incomingComplete || incomingComplete) &&
            (!previous.outgoingLyrics || outgoingLyrics) && (!previous.incomingLyrics || incomingLyrics)
}

internal const val STEM_RENDER_RESERVE_MS = 5_000L

// El umbral para armar (35 s) no es el coste del render. Reservar 22 s deja terminar la rejilla antes de fijar el plan.
internal fun analysisWaitMs(remainingMs: Long, alreadyWaitedMs: Long): Long =
    minOf(25_000L - alreadyWaitedMs, remainingMs - 22_000L).coerceAtLeast(0L)

internal fun canRefreshBridge(
    oldLeadMs: Long,
    newLeadMs: Long,
    separationMs: Long,
    losesStems: Boolean,
    revisions: Int,
): Boolean = !losesStems && revisions < 2 && oldLeadMs >= 6_000L &&
    newLeadMs >= maxOf(6_000L, separationMs + STEM_RENDER_RESERVE_MS)

internal fun shouldWarmDesktopStems(estimateMs: Long, budgetMs: Long, longClub: Boolean): Boolean =
    !longClub && estimateMs in 1L..budgetMs
