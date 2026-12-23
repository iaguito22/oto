package io.github.iaguito22.oto.desktop

import org.junit.Assert.*
import org.junit.Test

class InitialDesktopLayoutTest {
    private val area = DockRect(0, 0, 1920, 1080)

    @Test fun firstLaunchOnlyShowsTheCenteredPhoneShapedPlayer() {
        val layout = initialDockLayout(area)
        assertEquals(setOf(DockId.Player), layout.bounds.keys)
        assertEquals(DockRect(780,220,360,640), layout.bounds.getValue(DockId.Player))
        assertEquals(layout.encode(), checkNotNull(decodeDockLayout(layout.encode())).encode())
    }

    @Test fun openingLibraryAndLyricsInEitherOrderUsesTheSameArrangement() {
        for (order in listOf(listOf(DockId.Library,DockId.Lyrics),listOf(DockId.Lyrics,DockId.Library))) {
            val layout = initialDockLayout(area)
            order.forEach { assertTrue(layout.open(it,DockId.Player,area)) }
            assertEquals(listOf(DockId.Lyrics,DockId.Library,DockId.Player),layout.group(DockId.Player).members)
            assertTrue(layout.open(DockId.Queue,DockId.Library,area))
            assertEquals(listOf(DockId.Queue),layout.group(DockId.Queue).members)
            layout.close(DockId.Queue)
            layout.open(DockId.Queue,DockId.Player,area)
            assertEquals(listOf(DockId.Queue),layout.group(DockId.Queue).members)
        }
    }

    private fun overlap(a: DockRect, b: DockRect) =
        maxOf(0, minOf(a.x + a.width, b.x + b.width) - maxOf(a.x, b.x)) * maxOf(0, minOf(a.y + a.height, b.y + b.height) - maxOf(a.y, b.y))
    private fun DockLayout.covered(other: DockId) = overlap(bounds.getValue(DockId.Queue), bounds.getValue(other))

    /** En un perfil nuevo la Cola se abría encima de la Letra. */
    @Test fun theFirstQueueOpensInAFreeSpot() {
        for (screen in listOf(DockRect(0,0,2560,1400), DockRect(-1920,40,2560,1400), DockRect(0,0,3840,2080))) {
            for (order in listOf(
                listOf(DockId.Library,DockId.Lyrics,DockId.Queue), listOf(DockId.Queue,DockId.Lyrics,DockId.Library),
                listOf(DockId.Lyrics,DockId.Queue,DockId.Library), listOf(DockId.Queue,DockId.Library,DockId.Lyrics),
            )) {
                val layout = initialDockLayout(screen)
                order.forEach { layout.open(it,DockId.Player,screen) }
                for (other in listOf(DockId.Player,DockId.Library,DockId.Lyrics)) assertEquals("$screen $order $other", 0, layout.covered(other))
                val queue = layout.bounds.getValue(DockId.Queue)
                assertEquals(queue.width * queue.height, overlap(queue, screen))
                assertEquals(listOf(DockId.Queue), layout.group(DockId.Queue).members)
            }
        }
    }

    /** Sin sitio para las cuatro, tapa la Biblioteca y deja libres la Letra y el Reproductor. */
    @Test fun onASmallScreenTheQueueLeavesLyricsAndPlayerFree() {
        val layout = initialDockLayout(area)
        for (id in listOf(DockId.Library,DockId.Lyrics,DockId.Queue)) layout.open(id,DockId.Player,area)
        assertEquals(0, layout.covered(DockId.Lyrics)); assertEquals(0, layout.covered(DockId.Player))
    }

    @Test fun theQueueReturnsToWhereItWasLeft() {
        val screen = DockRect(0,0,2560,1400)
        val layout = checkNotNull(decodeDockLayout(initialDockLayout(screen).encode()))
        assertTrue(layout.homes.getValue(DockId.Queue).free)
        layout.open(DockId.Queue,DockId.Player,screen)
        layout.move(DockId.Queue,-300,60)
        val left = layout.bounds.getValue(DockId.Queue)
        layout.close(DockId.Queue)
        layout.open(DockId.Queue,DockId.Player,screen)
        assertEquals(left, layout.bounds.getValue(DockId.Queue))
    }
}
