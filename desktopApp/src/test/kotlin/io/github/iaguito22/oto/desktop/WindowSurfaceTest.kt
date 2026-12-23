package io.github.iaguito22.oto.desktop

import java.awt.Dimension
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame

class WindowSurfaceTest {
    private val screen = Dimension(1920, 1080)

    @Test fun `encoger no toca la superficie`() {
        val current = Dimension(1262, 720)
        assertSame(current, reservedSurface(current, Dimension(900, 600), screen))
        assertSame(current, reservedSurface(current, Dimension(1262, 720), screen))
    }

    @Test fun `al crecer se reserva la pantalla de una vez`() {
        val first = reservedSurface(Dimension(1262, 720), Dimension(1263, 720), screen)
        assertEquals(screen, first)
        assertSame(first, reservedSurface(first, Dimension(1800, 1000), screen))
    }

    @Test fun `una ventana mayor que la pantalla cabe entera`() {
        assertEquals(Dimension(2100, 1080), reservedSurface(Dimension(1262, 720), Dimension(2100, 900), screen))
    }
}
