package io.github.iaguito22.oto.desktop

import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import java.awt.EventQueue
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test

/** El mini desde una ventana ajustada por Windows (Snap), y lo que se guarda al volver. */
class SingleMiniTest {
    private val work = DockRect(0, 0, 1920, 1040)
    private val bottomHalf = Rectangle(0, 520, 1920, 520)

    @Test
    fun aMiniThatCameFromASnappedWindowStaysMini() {
        assertFalse("ya venía ajustada: no lo ha hecho el usuario con el mini", leavesMini(false, arranged = true, floating = true, arrangedOnEntry = true))
        assertFalse(leavesMini(false, arranged = false, floating = true, arrangedOnEntry = false))
    }

    @Test
    fun aMiniPlacedByWindowsStopsBeingMini() {
        assertTrue("arrastrado a un borde", leavesMini(false, arranged = true, floating = true, arrangedOnEntry = false))
        assertTrue("maximizado", leavesMini(true, arranged = false, floating = true, arrangedOnEntry = false))
        assertTrue("maximizado aunque viniera ajustada", leavesMini(true, arranged = false, floating = true, arrangedOnEntry = true))
        assertTrue("colocado por Compose", leavesMini(false, arranged = false, floating = false, arrangedOnEntry = false))
    }

    @Test
    fun comingBackKeepsTheSnappedPlaceAndSize() {
        val start = Point(600, 956)
        for (snapped in listOf(bottomHalf, Rectangle(0, 0, 1920, 520), Rectangle(960, 0, 960, 1040), Rectangle(0, 520, 960, 520), Rectangle(1280, 0, 640, 1040)))
            assertEquals(snapped, miniExpandBounds(snapped, start, Point(start), work))
        // Movido, vuelve con el mismo tamaño y dentro de la pantalla.
        assertEquals(Rectangle(0, 420, 1920, 520), miniExpandBounds(bottomHalf, start, Point(650, 856), work))
        assertEquals(Rectangle(0, 520, 1920, 520), miniExpandBounds(bottomHalf, start, Point(650, 990), work))
    }

    @Test
    fun theSnappedSizeIsNotSavedAsTheNormalOne() {
        assertEquals(NormalSave(position = true, size = true), normalSave(Rectangle(100, 80, 1360, 860), null))
        assertEquals("sin tocarla tras volver del mini", NormalSave(position = false, size = false), normalSave(Rectangle(bottomHalf), bottomHalf))
        assertEquals("solo movida", NormalSave(position = true, size = false), normalSave(Rectangle(0, 300, 1920, 520), bottomHalf))
        assertEquals("cambiada de tamaño", NormalSave(position = true, size = true), normalSave(Rectangle(0, 520, 1200, 700), bottomHalf))
    }

    /**
     * Ajustar de verdad exige el ratón o el foco, así que aquí se prueba con maximizar, el otro estado que quita SW_RESTORE:
     * la ventana deja de estar colocada por Windows y no se mueve de donde se veía.
     */
    @Test
    fun restoringInPlaceClearsTheStateWithoutMovingTheWindow() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        assumeFalse(GraphicsEnvironment.isHeadless())
        val frame = Frame("Oto restore test")
        try {
            EventQueue.invokeAndWait {
                frame.isUndecorated = true
                frame.setBounds(200, 160, 760, 480)
                frame.setAutoRequestFocus(false)
                frame.isVisible = true
                assertTrue(enableSingleWindowFrame(frame, SingleCaptionZones()))
            }
            val hwnd = WinDef.HWND(Native.getWindowPointer(frame))
            fun rect() = WinDef.RECT().also { assertTrue(User32.INSTANCE.GetWindowRect(hwnd, it)) }.run { listOf(left, top, right, bottom) }
            val floating = rect()
            releaseSnap(frame)
            assertEquals("sin ajustar no hace nada", floating, rect())
            User32.INSTANCE.SendMessage(hwnd, 0x0112, WinDef.WPARAM(0xF030), WinDef.LPARAM(0)) // SC_MAXIMIZE
            assertTrue(isZoomed(frame))
            val full = rect()
            restoreInPlace(hwnd)
            assertFalse(isZoomed(frame))
            assertFalse(isArranged(frame))
            assertEquals(full, rect())
        } finally {
            EventQueue.invokeAndWait { frame.dispose() }
        }
    }
}
