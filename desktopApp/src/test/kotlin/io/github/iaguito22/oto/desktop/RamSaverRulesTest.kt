package io.github.iaguito22.oto.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RamSaverRulesTest {
    @Test fun hiddenTrimNeedsSaverAndHiddenWindows() {
        assertTrue(RamSaverRules.trimWhileHidden(ramSaver = true, windowsHidden = true, extrasOnScreen = false))
        assertFalse(RamSaverRules.trimWhileHidden(ramSaver = false, windowsHidden = true, extrasOnScreen = false))
        assertFalse(RamSaverRules.trimWhileHidden(ramSaver = true, windowsHidden = false, extrasOnScreen = false))
    }

    @Test fun liveWallpaperOrWidgetsKeepTheHiddenTrimOff() {
        // Con el fondo vivo, la hora o los controles en pantalla, Oto sigue pintando aunque sus ventanas estén ocultas.
        assertFalse(RamSaverRules.trimWhileHidden(ramSaver = true, windowsHidden = true, extrasOnScreen = true))
    }

    @Test fun noQueueScoutingWithTheSaver() {
        assertFalse(RamSaverRules.scoutQueue(ramSaver = true))
        assertTrue(RamSaverRules.scoutQueue(ramSaver = false))
    }

    @Test fun extrasAndTheDedicatedGpuArePausedOnlyWithTheSaver() {
        assertTrue(RamSaverRules.extrasPaused(ramSaver = true))
        assertFalse(RamSaverRules.extrasPaused(ramSaver = false))
        assertFalse(RamSaverRules.useDedicatedGpu(dedicated = true, ramSaver = true, singleWindow = true))
        assertTrue(RamSaverRules.useDedicatedGpu(dedicated = true, ramSaver = false, singleWindow = true))
        assertFalse(RamSaverRules.useDedicatedGpu(dedicated = false, ramSaver = false, singleWindow = true))
        // Varias ventanas (transparentes): con la integrada se paran; se respeta el ajuste.
        assertTrue(RamSaverRules.useDedicatedGpu(dedicated = true, ramSaver = true, singleWindow = false))
    }

    @Test fun visibleTrimWaitsForMemoryToGrowAndForAGap() {
        fun trim(mb: Long, since: Long) = RamSaverRules.trimVisible(mb, since, focused = false, inputIdleMs = 0)
        assertFalse(trim(RamSaverRules.VISIBLE_LIMIT_MB, 600_000))
        assertFalse(trim(300, 29_000))
        assertTrue(trim(300, 30_000))
    }

    @Test fun visibleTrimDoesNotInterruptWhoeverIsUsingOto() {
        // Manejando Oto: espera a una pausa, pero no más de un minuto.
        assertFalse(RamSaverRules.trimVisible(300, 30_000, focused = true, inputIdleMs = 500))
        assertTrue(RamSaverRules.trimVisible(300, 30_000, focused = true, inputIdleMs = 3_000))
        assertTrue(RamSaverRules.trimVisible(300, 60_000, focused = true, inputIdleMs = 500))
        // Escribiendo en otro programa, no hay a quién molestar en Oto.
        assertTrue(RamSaverRules.trimVisible(300, 30_000, focused = false, inputIdleMs = 500))
    }
}
