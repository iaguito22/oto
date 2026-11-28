package io.github.iaguito22.oto.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopGraphicsTest {
    @Test fun desktopWindowsAskForTheDedicatedGpuOnWindows() {
        // el fondo vivo: con la integrada AMD se para ~250 ms cada 10-16 s
        assertEquals("discrete", DesktopGraphics.priorityForDesktopWindow(null, windows = true))
    }

    @Test fun nothingChangesOutsideWindowsOrWhenThePropertyIsAlreadySet() {
        assertNull(DesktopGraphics.priorityForDesktopWindow(null, windows = false))
        // «Gráfica dedicada» encendido (ya es discrete) o un -D puesto a mano para pruebas
        assertNull(DesktopGraphics.priorityForDesktopWindow("discrete", windows = true))
        assertNull(DesktopGraphics.priorityForDesktopWindow("integrated", windows = true))
    }

    @Test fun onDedicatedLeavesThePropertyAsItWas() {
        val before = System.getProperty("skiko.gpu.priority")
        val seen = DesktopGraphics.onDedicated { System.getProperty("skiko.gpu.priority") }
        assertEquals(before, System.getProperty("skiko.gpu.priority"))
        if (before == null && isWindowsDesktop) assertEquals("discrete", seen)
    }
}
