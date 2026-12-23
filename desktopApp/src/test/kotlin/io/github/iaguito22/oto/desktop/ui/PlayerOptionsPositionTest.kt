package io.github.iaguito22.oto.desktop.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.awt.Point
import java.awt.Rectangle

class PlayerOptionsPositionTest {
    @Test fun opensAbovePlayerAndStaysInsideScreen() {
        val screen=Rectangle(0,0,1536,816)
        assertEquals(Point(1145,112),optionsPosition(Rectangle(1100,500,360,120),screen))
        assertEquals(Point(25,168),optionsPosition(Rectangle(-20,40,360,120),screen))
        assertEquals(Point(1266,372),optionsPosition(Rectangle(1450,760,360,120),screen))
    }

    /** El vertical es más alto que ancho: el menú va a su lado, no encima de él. */
    @Test fun opensBesideTheVerticalPlayer() {
        val screen=Rectangle(0,0,1536,816)
        assertEquals(Point(604,100),optionsPosition(Rectangle(500,100,96,600),screen,height=430))
        assertEquals(Point(1162,100),optionsPosition(Rectangle(1440,100,96,600),screen,height=430))
        assertEquals(Point(604,386),optionsPosition(Rectangle(500,700,96,240),screen,height=430))
        // Y en una pantalla a la izquierda de la principal.
        val left=Rectangle(-1536,0,1536,816)
        assertEquals(Point(-1432,20),optionsPosition(Rectangle(-1536,20,96,600),left,height=430))
    }
}
