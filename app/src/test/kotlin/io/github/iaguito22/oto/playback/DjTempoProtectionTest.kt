package io.github.iaguito22.oto.playback

import org.junit.Assert.*
import org.junit.Test

class DjTempoProtectionTest {
    @Test fun aManualSongDoesNotExposeTheDjPrefix() {
        val protected = androidDjTempoProtected(listOf("A", "manual", "B", "C", "D"), 0, listOf("B", "C", "D"))
        assertTrue(protected.containsAll(listOf("A", "manual", "B", "C")))
        assertFalse("D" in protected)
    }

    @Test fun protectionFollowsThePreparedCount() {
        assertEquals(setOf("A", "B"), androidDjTempoProtected(listOf("A", "B"), 0, listOf("B")))
        val upcoming = listOf("B", "C", "D", "E", "F", "G")
        val protected = androidDjTempoProtected(listOf("A", "manual") + upcoming, 0, upcoming)
        assertTrue(protected.containsAll(upcoming.dropLast(1)))
        assertFalse("G" in protected)
    }

    /** DJ Club: la que suena y la siguiente (su puente); la de después es un hueco del selector. */
    @Test fun theClubSelectorOnlyProtectsWhatPlaysAndTheNext() {
        assertEquals(setOf("A", "B"), androidDjClubProtected(listOf("A", "B", "C", "D"), 0))
        assertEquals(setOf("A", "manual"), androidDjClubProtected(listOf("A", "manual", "B", "C"), 0))
        assertEquals(setOf("C"), androidDjClubProtected(listOf("A", "B", "C"), 2))
    }

    /**
     * Con los stems de la mezcla siguiente separados por adelantado (A' → B'), B' tampoco se cambia: si el selector la
     * sustituyera, esos stems no valdrían. Solo si sigue justo detrás de la siguiente.
     */
    @Test fun theLookaheadStemsPinTheOneAfterTheNext() {
        assertEquals(setOf("A", "B", "C"), androidDjClubProtected(listOf("A", "B", "C", "D"), 0, lookahead = "C"))
        assertEquals(setOf("A", "B"), androidDjClubProtected(listOf("A", "B", "X", "C"), 0, lookahead = "C"))
        assertTrue("C" in androidDjTempoProtected(listOf("A", "B", "C", "D"), 0, listOf("B", "C", "D"), lookahead = "C"))
    }

    /** Ahorro de datos con datos móviles: nada de red para candidatas que quizá no suenen; con datos móviles, menos. */
    @Test fun theShortlistBudgetFollowsTheDataSaver() {
        assertEquals(0, androidDjShortlistBudget(saver = true, metered = true))
        assertTrue(androidDjShortlistBudget(saver = false, metered = true) in 1 until androidDjShortlistBudget(saver = false, metered = false))
        assertEquals(androidDjShortlistBudget(saver = false, metered = false), androidDjShortlistBudget(saver = true, metered = false))
    }

    /** El aleatorio de las listas mide menos canciones que el DJ, y ninguna con ahorro de datos y datos móviles. */
    @Test fun theListBudgetIsSmallerThanTheDjOne() {
        assertEquals(0, androidListScoutBudget(saver = true, metered = true))
        for (metered in listOf(true, false)) {
            assertTrue(androidListScoutBudget(saver = false, metered = metered) in 1 until androidDjShortlistBudget(saver = false, metered = metered))
        }
    }

    @Test fun theShortlistTargetSkipsTheQueueWhatIsKnownAndWhatFailed() {
        val shortlist = listOf("C", "x", "y", "z")
        val target = { tried: Set<String>, budget: Int, local: (String) -> Boolean ->
            androidDjShortlistTarget(shortlist, queued = setOf("A", "B", "C"), tried = tried, known = { it == "x" }, local = local, budgetLeft = budget)
        }
        assertEquals("y", target(emptySet(), 3) { false })
        assertEquals("z", target(setOf("y"), 3) { false })
        // Sin presupuesto, solo lo descargado (no gasta red).
        assertNull(target(emptySet(), 0) { false })
        assertEquals("z", target(emptySet(), 0) { it == "z" })
    }
}
