package io.github.iaguito22.oto.ui.menu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FitNamesTest {
    private fun fit(text: String, width: Int) = fitNames(text) { it.length <= width }

    @Test fun whatFitsIsNotTouched() {
        val text = "«Can You Feel My Heart (Remix)» va después de esta"
        assertEquals(text, fit(text, text.length))
        assertEquals("El DJ no ha podido empezar", fit("El DJ no ha podido empezar", 10))
    }

    @Test fun theNameGivesWayAndTheEndIsRead() {
        val out = fit("«Can You Feel My Heart (Remix)» ya no está descargada", 40)
        assertEquals("«Can You Feel My…» ya no está descargada", out)
        assertTrue(out.length <= 40)
    }

    @Test fun theLongestNameIsCutFirst() {
        assertEquals("«Aurora» quitada de «Canciones para…»", fit("«Aurora» quitada de «Canciones para conducir de noche»", 37))
        assertEquals("Descargando «Canciones par…» cuando haya wifi", fit("Descargando «Canciones para conducir de noche» cuando haya wifi", 45))
    }

    @Test fun withNoRoomItStaysAtTheMinimum() {
        assertEquals("«Can You…» ya no está descargada", fit("«Can You Feel My Heart» ya no está descargada", 5))
        assertEquals("«Corta» borrada", fit("«Corta» borrada", 5))
    }

    @Test fun anEmojiIsNeverSplit() {
        for (w in 10..40) {
            val out = fit("«aaaaaaa😀😀😀😀😀😀😀😀» borrada", w)
            assertFalse(out, Regex("[\\uD83D](?![\\uDE00])").containsMatchIn(out))
        }
    }
}
