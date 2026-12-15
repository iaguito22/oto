package io.github.iaguito22.oto.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

class OtoTrayTest {
    @Test fun `el menu modular conserva su altura de siempre`() {
        assertEquals(329, trayMenuHeight(hasCard = false, windowEntries = true, desktopEntries = false))
        assertEquals(385, trayMenuHeight(hasCard = true, windowEntries = true, desktopEntries = false))
    }

    @Test fun `en Windows suma las tres filas del escritorio (fondo vivo, hora y controles)`() {
        assertEquals(329 + 3 * 35, trayMenuHeight(hasCard = false, windowEntries = true, desktopEntries = true))
        assertEquals(385 + 3 * 35, trayMenuHeight(hasCard = true, windowEntries = true, desktopEntries = true))
    }

    @Test fun `en Una ventana desaparecen las cuatro entradas de ventanas`() {
        assertEquals(329 - 4 * 35, trayMenuHeight(hasCard = false, windowEntries = false, desktopEntries = false))
        assertEquals(385 - 4 * 35 + 3 * 35, trayMenuHeight(hasCard = true, windowEntries = false, desktopEntries = true))
    }
}
