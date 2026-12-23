package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.DjBridgeSpec

/** Audio de A que hace falta para encajar el puente: empieza a oírse esto después de su pre-roll o del último salto. */
internal const val BRIDGE_JOIN_MS = 600L

/** Dónde (ms de A) empieza a oírse el puente si hay audio para encajarlo desde [spliceFromMs]. */
internal fun DjBridgeSpec.markMs(spliceFromMs: Long = 0L): Long = maxOf(preRollStartMs, spliceFromMs) + BRIDGE_JOIN_MS

// Tras mover la barra hacen falta [BRIDGE_JOIN_MS] de audio para correlacionar, más margen para el ajuste de fase.
internal fun DjBridgeSpec.canJoinAfterSeek(positionMs: Long): Boolean =
    positionMs <= preRollStartMs || positionMs <= cueOutStartMs - 1_200L

/**
 * Dónde cae de verdad un salto a [positionMs] con la barra. Antes de la marca que se ve ([markMs]), o encima (en la barra es
 * un píxel), la mezcla no se pierde nunca (#10): si ahí ya no hay audio para encajar el puente, se retrocede hasta el
 * último punto que la conserva. Pasada la marca se respeta lo pedido, y cerca del cruce la mezcla se salta.
 */
internal fun DjBridgeSpec.seekKeepingMix(positionMs: Long, markMs: Long): Long =
    if (canJoinAfterSeek(positionMs) || positionMs > markMs + SEEK_MARK_SLACK_MS) positionMs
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
