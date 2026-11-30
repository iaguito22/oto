package io.github.iaguito22.oto.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Revisión del 28/11: la descarga entera de B parada por el puente debe volver si el puente se cae. */
class WholeNextParkingTest {
    @Test
    fun theWholeDownloadOfBComesBackWhenTheBridgeIsCancelledAndBIsStillNext() {
        val parking = WholeNextParking()
        assertTrue(parking.shouldFetchWhole("B"))
        parking.park("B")
        assertFalse("mientras el puente lee B no se baja entera", parking.shouldFetchWhole("B"))

        assertTrue("al soltarla hay que retomar", parking.release("B"))
        assertTrue("con B aún siguiente, se vuelve a bajar entera", parking.shouldFetchWhole("B"))
    }

    @Test
    fun aParkedSongThatIsNoLongerNextIsForgotten() {
        val parking = WholeNextParking()
        parking.park("B")
        assertTrue(parking.shouldFetchWhole("C"))
        assertNull(parking.parkedId)
        // Si B vuelve a ser la siguiente (cola reordenada), se baja entera otra vez.
        assertTrue(parking.shouldFetchWhole("B"))
        // Y soltar una que ya no está aparcada no pide retomar nada.
        assertFalse(parking.release("B"))
    }

    @Test
    fun releasingAnotherSongKeepsTheCurrentParking() {
        val parking = WholeNextParking()
        parking.park("B")
        assertFalse(parking.release("X"))
        assertFalse(parking.shouldFetchWhole("B"))
    }

    @Test
    fun theHoldReportsTheSongWhenTheBridgeNoLongerReadsIt() {
        val hold = IncomingSliceHold()
        assertNull(hold.hold("B"))
        assertNull("mientras el puente sigue, nada", hold.check { it == "B" })
        assertEquals("B", hold.check { false })
        assertNull("solo una vez", hold.check { false })
    }

    @Test
    fun holdingAnotherSongReleasesThePreviousOne() {
        val hold = IncomingSliceHold()
        hold.hold("B")
        assertNull("el mismo puente rehecho no suelta", hold.hold("B"))
        assertEquals("B", hold.hold("C"))
        assertEquals("C", hold.check { false })
    }
}
