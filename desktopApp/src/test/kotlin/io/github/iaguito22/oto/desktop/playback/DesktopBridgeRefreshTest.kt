package io.github.iaguito22.oto.desktop.playback

import org.junit.Assert.*
import org.junit.Test

class DesktopBridgeRefreshTest {
    @Test fun rendersAsSoonAsStemsAreReadyEvenBeforeTheUsualWindow() {
        assertTrue(shouldRenderBridge(172_354, prefetched = true))
        assertFalse(shouldRenderBridge(172_354, prefetched = false))
        assertTrue(shouldRenderBridge(35_000, prefetched = false))
        assertFalse(shouldRenderBridge(1_000, prefetched = true))
    }

    @Test fun analysisWaitIsSharedAndLeavesTimeForPreparation() {
        assertEquals(25_000L, analysisWaitMs(180_000, 0))
        assertEquals(4_000L, analysisWaitMs(120_000, 21_000))
        assertEquals(0L, analysisWaitMs(120_000, 25_100))
        assertEquals(0L, analysisWaitMs(15_000, 0))
        // Control → Howling: la rejilla de B llegó 11 s tarde y aún faltaban 23 s para la mezcla.
        assertTrue(analysisWaitMs(35_000, 0) >= 11_000)
        assertTrue(analysisWaitMs(35_000, 0) <= 15_000)
    }

    @Test fun onlyNewCompleteAnalysisTriggersReplanning() {
        val partial = BridgeAnalysis(false, true)
        assertTrue(BridgeAnalysis(true, true).improves(partial))
        assertTrue(BridgeAnalysis(false, true).improves(BridgeAnalysis(false, false)))
        assertFalse(partial.improves(partial))
        assertFalse(partial.improves(BridgeAnalysis(true, true)))
        assertFalse(BridgeAnalysis(true, false).improves(partial))
    }

    @Test fun lateLyricsAlsoTriggerReplanningLikeOnThePhone() {
        // El móvil replanea cuando cambia la letra (MixKey); el PC solo con análisis nuevo.
        val noLyrics = BridgeAnalysis(true, true)
        assertTrue(BridgeAnalysis(true, true, outgoingLyrics = false, incomingLyrics = true).improves(noLyrics))
        assertTrue(BridgeAnalysis(true, true, outgoingLyrics = true, incomingLyrics = false).improves(noLyrics))
        // Perder la letra (o el análisis) no es mejor.
        assertFalse(noLyrics.improves(BridgeAnalysis(true, true, incomingLyrics = true)))
        assertFalse(BridgeAnalysis(false, true, incomingLyrics = true).improves(BridgeAnalysis(true, true)))
    }

    @Test fun preservesPreparedMixWhenReplacementIsLateOrLosesStems() {
        assertTrue(canRefreshBridge(40_000, 30_000, 20_000, false, 0))
        assertFalse(canRefreshBridge(5_999, 30_000, 0, false, 0))
        assertFalse(canRefreshBridge(40_000, 5_999, 0, false, 0))
        assertFalse(canRefreshBridge(40_000, 24_999, 20_000, false, 0))
        assertFalse(canRefreshBridge(40_000, 30_000, 0, true, 0))
        assertFalse(canRefreshBridge(40_000, 30_000, 0, false, 2))
    }

    @Test fun warmOnlyForUncachedStemsWithTimeToFinishInThisProcess() {
        assertTrue(shouldWarmDesktopStems(5_000, 8_000, false))
        assertFalse(shouldWarmDesktopStems(0, 8_000, false))
        assertFalse(shouldWarmDesktopStems(9_000, 8_000, false))
        assertFalse(shouldWarmDesktopStems(5_000, 8_000, true))
    }

    @Test fun seekingRightBeforeTheMarkKeepsTheMix() {
        // Issue #10: la marca está donde empieza la mezcla y saltar a menos de 1,2 s de ella la cancelaba.
        val spec = io.github.iaguito22.oto.dj.DjBridgeSpec(
            style = io.github.iaguito22.oto.dj.DjBridgeStyle.ClubMashup, preRollStartMs = 93_000, cueOutStartMs = 100_000,
            cueOutEndMs = 114_000, entryInMs = 10_000, dryBResumeMs = 32_000, transitionDurationMs = 14_000,
        )
        // Con el puente armado la marca va donde empieza a oírse; antes de ella (o encima) nada pierde la mezcla ni se mueve.
        val mark = spec.markMs()
        assertEquals(93_600L, mark)
        for (ms in 0L..mark + 800L step 100L) {
            assertEquals(ms, spec.seekKeepingMix(ms, mark))
            assertTrue("se pierde al saltar a $ms", spec.canJoinAfterSeek(ms))
        }
        // Más allá se respeta lo pedido: aún en el pre-roll entra tarde y, junto al cruce, se salta.
        for (ms in listOf(96_000L, 98_800L, 99_500L, 101_000L, 120_000L)) assertEquals(ms, spec.seekKeepingMix(ms, mark))
        assertFalse(spec.canJoinAfterSeek(99_500L))
        // Tras entrar tarde la marca va pegada al cruce, y sin puente está en el cruce: ahí se retrocede lo justo.
        for (late in listOf(spec.markMs(98_800L), 100_000L)) for (ms in 98_801L..late + 800L step 50L) {
            val landed = spec.seekKeepingMix(ms, late)
            assertEquals(98_800L, landed)
            assertTrue(spec.canJoinAfterSeek(landed))
        }
        // Una canción que se va nada más empezar: con el pre-roll casi vacío, antes de la marca tampoco se pierde.
        val short = spec.copy(preRollStartMs = 0, cueOutStartMs = 900, preRollMs = 900)
        for (ms in 0L..short.markMs() step 50L) assertTrue(short.canJoinAfterSeek(short.seekKeepingMix(ms, short.markMs())))
    }
}
