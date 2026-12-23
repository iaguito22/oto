package io.github.iaguito22.oto.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImportLabelsTest {
    private fun running(done: Int, total: Int) =
        ImportState.Running(list = "L", index = 0, lists = 4, done = done, total = total, missing = 0, startedAtMs = 1_000L)

    @Test fun progressCountsSongsAndOtherwiseLists() {
        assertEquals(.5f, running(50, 100).fraction)
        assertEquals(50, running(50, 100).percent)
        assertEquals("1.500 de 3.000 canciones", running(1500, 3000).songsLabel)
        assertEquals(.25f, running(7, 0).fraction)
        assertNull(running(7, 0).percent)
        assertEquals("7 canciones leídas", running(7, 0).songsLabel)
    }

    @Test fun etaNeedsAFewSongsAndFollowsTheRate() {
        assertNull(running(3, 100).etaLabel(now = 11_000L))
        assertNull(running(10, 100).etaLabel(now = 1_500L))
        assertEquals("~45 s", running(20, 110).etaLabel(now = 11_000L))
        assertEquals("~3 min", running(20, 380).etaLabel(now = 11_000L))
        assertEquals("casi listo", running(98, 100).etaLabel(now = 11_000L))
    }

    @Test fun searchTimeIsRounded() {
        assertEquals("unos segundos", searchTime(100))
        assertEquals("menos de un minuto", searchTime(1_000))
        assertEquals("unos 5 min", searchTime(7_200))
    }

    @Test fun eachListSaysWhatItBrings() {
        val list = SourceList("id", "Mía", tracks = emptyList())
        assertEquals("0 canciones", list.detail(imported = false))
        assertEquals("0 canciones · la sigues · ya importada", list.copy(own = false).detail(imported = true))
        assertEquals("Canciones que te gustan", list.copy(liked = true).shownName)
    }

    @Test fun theSummaryAgreesInNumber() {
        val one = ImportState.Done(lists = 1, songs = 1, missing = emptyList())
        assertEquals("1 lista y 1 canción guardadas en Tus listas.", importedSummary(one))
        assertEquals("2 listas y 1.500 canciones guardadas en Tus listas (en 3 s).", importedSummary(one.copy(lists = 2, songs = 1500, elapsedMs = 3_000L)))
        assertEquals(" 1 canción no se encontró en YouTube Music.", missingSummary(1))
        assertEquals(" 4 canciones no se encontraron en YouTube Music.", missingSummary(4))
    }
}
