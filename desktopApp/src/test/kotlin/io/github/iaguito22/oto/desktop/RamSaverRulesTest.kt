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
}
