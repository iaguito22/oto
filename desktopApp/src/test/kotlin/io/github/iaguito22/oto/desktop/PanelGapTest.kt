package io.github.iaguito22.oto.desktop

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelGapTest {
    @Test
    fun aFloatingWindowKeepsItsGapWhateverItsWidth() {
        for (w in listOf(700, 1236, 2400)) assertEquals(12.dp, panelGap(w.dp, maximized = false))
    }

    @Test
    fun maximizedPanelsBreatheMoreTheWiderTheScreen() {
        // 1366×768 al 100 %, 1920×1080 al 125 % y al 100 %, y 2560×1440 al 100 %, a la escala de «Una ventana».
        val gaps = listOf(1366, 1536, 1920, 2560).map { panelGap((it / 1.1f).dp, maximized = true) }
        assertTrue("$gaps", gaps.zipWithNext().all { (a, b) -> b > a })
        assertTrue("$gaps", gaps.first() >= 20.dp && gaps.last() <= 36.dp)
    }

    @Test
    fun aSmallScreenDoesNotLoseRoomForThePanels() {
        assertEquals(14.dp, panelGap(800.dp, maximized = true))
    }
}
