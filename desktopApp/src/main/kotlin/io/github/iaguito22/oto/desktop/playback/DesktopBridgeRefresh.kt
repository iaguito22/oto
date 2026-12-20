package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.DjBridgeSpec

// Tras mover la barra hacen falta 600 ms de audio para correlacionar, más margen para el ajuste de fase.
internal fun DjBridgeSpec.canJoinAfterSeek(positionMs: Long): Boolean =
    positionMs <= preRollStartMs || positionMs <= cueOutStartMs - 1_200L

internal const val BRIDGE_ARM_LEAD_MS = 35_000L

internal fun shouldRenderBridge(leadMs: Long, prefetched: Boolean): Boolean =
    leadMs >= 2_200L && (prefetched || leadMs <= BRIDGE_ARM_LEAD_MS)

internal data class BridgeAnalysis(val outgoingComplete: Boolean, val incomingComplete: Boolean) {
    fun improves(previous: BridgeAnalysis): Boolean =
        this != previous && (!previous.outgoingComplete || outgoingComplete) &&
            (!previous.incomingComplete || incomingComplete)
}

internal const val STEM_RENDER_RESERVE_MS = 5_000L

internal fun analysisWaitMs(remainingMs: Long, alreadyWaitedMs: Long): Long =
    minOf(25_000L - alreadyWaitedMs, remainingMs - BRIDGE_ARM_LEAD_MS).coerceAtLeast(0L)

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
