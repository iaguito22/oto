package io.github.iaguito22.oto

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistArtTest {
    private fun art(vararg covers: String?) = playlistArt(covers.mapIndexed { i, cover ->
        Heard(i.toString(), "", "", cover)
    })

    @Test fun mosaicUsesFirstFourDistinctCoversInOrder() {
        assertEquals(listOf("b", "a", "c", "d"), art(null, "b", "a", "b", "c", "d", "e"))
    }

    @Test fun incompleteMosaicUsesFirstAvailableCover() {
        assertEquals(listOf("b"), art(null, "b", "a", "c", "b"))
        assertEquals(emptyList<String>(), art(null))
    }
}
