package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.desktop.ui.PlayerForm
import org.junit.Assert.*
import org.junit.Test

class PlayerWindowSizingTest {
    @Test fun compactFormsIgnoreThePreviouslyExpandedShortAxis() {
        assertEquals(720 to 108, PlayerForm.Horizontal.openingSize(720, 900))
        assertEquals(96 to 900, PlayerForm.Vertical.openingSize(720, 900))
        assertEquals(280 to 108, PlayerForm.Horizontal.openingSize(1, 1))
        assertEquals(96 to 240, PlayerForm.Vertical.openingSize(1, 1))
    }

    @Test fun coverOpensAtPhoneAspectInsteadOfRestoringAnUnrelatedHeight() {
        assertEquals(360 to 640, PlayerForm.Full.openingSize())
        assertEquals(450 to 800, PlayerForm.Full.openingSize(450, 1200))
        assertEquals(900 to 1600, PlayerForm.Full.openingSize(2400, 100))
    }

    private fun savedGroup(): DockLayout = DockLayout().apply {
        create(DockId.Library, DockRect(20, 20, 800, 640))
        create(DockId.Player, DockRect(820, 20, 450, 640))
        dock(DockId.Player, DockId.Library, false)
    }.let { checkNotNull(decodeDockLayout(it.encode())) }

    @Test fun restoredHorizontalDetachesWithoutShrinkingTheLibrary() {
        val layout = savedGroup()
        layout.preparePlayerOpening(PlayerForm.Horizontal)
        assertEquals(108, layout.bounds.getValue(DockId.Player).height)
        assertEquals(640, layout.bounds.getValue(DockId.Library).height)
        assertEquals(listOf(DockId.Player), layout.group(DockId.Player).members)
    }

    @Test fun restoredVerticalAndCoverCanKeepTheSharedHeight() {
        val vertical = savedGroup()
        vertical.preparePlayerOpening(PlayerForm.Vertical)
        assertEquals(96, vertical.bounds.getValue(DockId.Player).width)
        assertEquals(640, vertical.bounds.getValue(DockId.Player).height)
        assertEquals(2, vertical.group(DockId.Player).members.size)
        val cover = savedGroup()
        cover.preparePlayerOpening(PlayerForm.Full)
        assertEquals(360, cover.bounds.getValue(DockId.Player).width)
        assertEquals(640, cover.bounds.getValue(DockId.Player).height)
    }

    @Test fun reopeningANormalizedLayoutIsStableAndManualResizeStillWorks() {
        val layout = savedGroup()
        layout.preparePlayerOpening(PlayerForm.Horizontal)
        val size = layout.bounds.getValue(DockId.Player)
        layout.preparePlayerOpening(PlayerForm.Horizontal)
        assertEquals(size, layout.bounds.getValue(DockId.Player))
        layout.resize(DockId.Player, 700, 300)
        assertEquals(300, layout.bounds.getValue(DockId.Player).height)
        layout.preparePlayerOpening(PlayerForm.Horizontal)
        assertEquals(700, layout.bounds.getValue(DockId.Player).width)
        assertEquals(108, layout.bounds.getValue(DockId.Player).height)
    }

    @Test fun maximizedPlayerUsesItsNormalSizeWhenOpeningAgain() {
        val layout = DockLayout()
        layout.create(DockId.Player, DockRect(20, 20, 450, 800))
        layout.maximize(DockId.Player, DockRect(0, 0, 1920, 1080))
        layout.preparePlayerOpening(PlayerForm.Full)
        assertEquals(DockRect(20, 20, 450, 800), layout.bounds.getValue(DockId.Player))
        assertFalse(layout.group(DockId.Player).maximized)
    }

    private val screen = DockRect(0, 0, 1920, 1040)
    private fun DockLayout.switch(from: PlayerForm, to: PlayerForm) = switchPlayerForm(from, to, to.openingSize()) { screen }
    private fun DockLayout.assertPlayerCoversNothing() {
        val p = bounds.getValue(DockId.Player)
        assertTrue("fuera de la pantalla: $p", p.x >= 0 && p.y >= 0 && p.x + p.width <= screen.width && p.y + p.height <= screen.height)
        bounds.filterKeys { it != DockId.Player }.forEach { (id, r) ->
            assertFalse("tapa $id: $p con $r", p.x < r.x + r.width && r.x < p.x + p.width && p.y < r.y + r.height && r.y < p.y + p.height)
        }
    }
    /** Las ventanas en este orden, unidas, con el reproductor a 400 de ancho. */
    private fun joined(vararg ids: DockId, x: Int = 100): DockLayout = DockLayout().apply {
        ids.forEachIndexed { i, id ->
            create(id, DockRect(x, 60, when (id) { DockId.Library -> 700; DockId.Player -> 400; else -> 300 }, 720))
            if (i > 0) dock(id, ids[i - 1], false)
        }
    }

    @Test fun backToTheCoverReturnsToItsPlaceInEveryOrder() {
        for (order in listOf(listOf(DockId.Lyrics, DockId.Library, DockId.Player), listOf(DockId.Player, DockId.Library), listOf(DockId.Lyrics, DockId.Player, DockId.Library),
            listOf(DockId.Library, DockId.Player, DockId.Queue), listOf(DockId.Queue, DockId.Player), listOf(DockId.Player, DockId.Lyrics)))
            for (path in listOf(listOf(PlayerForm.Horizontal), listOf(PlayerForm.Vertical), listOf(PlayerForm.Horizontal, PlayerForm.Vertical))) {
                val layout = joined(*order.toTypedArray())
                val before = layout.bounds.toMap()
                var now = PlayerForm.Full
                for (next in path + PlayerForm.Full) {
                    val back = layout.switch(now, next)
                    assertEquals("$order $path", next == PlayerForm.Full, back)
                    now = next
                }
                assertEquals("$order $path", before, layout.bounds.toMap())
                assertEquals(order, layout.group(DockId.Player).members)
            }
    }

    @Test fun thePlaceSurvivesClosingOto() {
        val layout = joined(DockId.Library, DockId.Player)
        val before = layout.bounds.toMap()
        layout.switch(PlayerForm.Full, PlayerForm.Vertical)
        val reopened = checkNotNull(decodeDockLayout(layout.encode()))
        reopened.preparePlayerOpening(PlayerForm.Vertical)
        assertTrue(reopened.switch(PlayerForm.Vertical, PlayerForm.Full))
        assertEquals(before, reopened.bounds.toMap())
    }

    @Test fun ifTheOthersMovedItReturnsBesideThem() {
        val layout = joined(DockId.Library, DockId.Player)
        layout.switch(PlayerForm.Full, PlayerForm.Vertical)
        layout.move(DockId.Library, 300, 40)
        assertTrue(layout.switch(PlayerForm.Vertical, PlayerForm.Full))
        assertEquals(DockRect(400, 100, 700, 720), layout.bounds.getValue(DockId.Library))
        assertEquals(DockRect(1100, 100, 400, 720), layout.bounds.getValue(DockId.Player))
    }

    @Test fun ifItsNeighboursAreClosedItGoesToAFreeSpot() {
        val layout = joined(DockId.Library, DockId.Player)
        layout.switch(PlayerForm.Full, PlayerForm.Horizontal)
        layout.close(DockId.Library)
        layout.create(DockId.Queue, DockRect(780, 100, 420, 580))
        assertFalse(layout.switch(PlayerForm.Horizontal, PlayerForm.Full))
        assertEquals(listOf(DockId.Player), layout.group(DockId.Player).members)
        layout.assertPlayerCoversNothing()
    }

    @Test fun ifAnotherWindowTookThePlaceItIsNotCovered() {
        val layout = joined(DockId.Library, DockId.Player)
        layout.switch(PlayerForm.Full, PlayerForm.Vertical)
        layout.create(DockId.Queue, DockRect(820, 60, 420, 720))
        val others = layout.bounds.filterKeys { it != DockId.Player }.toMap()
        assertFalse(layout.switch(PlayerForm.Vertical, PlayerForm.Full))
        assertEquals("las demás no se mueven", others, layout.bounds.filterKeys { it != DockId.Player })
        assertEquals(3, layout.groups.size)
        layout.assertPlayerCoversNothing()
    }

    @Test fun aLooseCoverStaysWhereItWas() {
        val layout = DockLayout().apply { create(DockId.Player, DockRect(500, 200, 360, 640)); create(DockId.Library, DockRect(0, 0, 640, 480)) }
        layout.switch(PlayerForm.Full, PlayerForm.Vertical)
        assertNull(layout.playerHome)
        assertFalse(layout.switch(PlayerForm.Vertical, PlayerForm.Full))
        assertEquals(DockRect(500, 200, 360, 640), layout.bounds.getValue(DockId.Player))
    }

    @Test fun aMaximizedGroupTakesItBackInsideTheScreen() {
        val layout = joined(DockId.Lyrics, DockId.Library, DockId.Player)
        assertTrue(layout.maximize(DockId.Library, screen))
        layout.switch(PlayerForm.Full, PlayerForm.Vertical)
        assertTrue(layout.switch(PlayerForm.Vertical, PlayerForm.Full))
        val group = layout.group(DockId.Player)
        assertTrue(group.maximized)
        assertEquals(listOf(DockId.Lyrics, DockId.Library, DockId.Player), group.members)
        assertEquals(1920, group.members.sumOf { layout.bounds.getValue(it).width })
        assertEquals(400, layout.bounds.getValue(DockId.Player).width)
    }
}
