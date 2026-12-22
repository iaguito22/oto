package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.AudioMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Noche del 23/11: el DJ del PC solo conocía el tempo de lo ya sonado (378 de ~1.700 canciones), así que elegía la
 * siguiente sin mirar tempo ni tono (salto mediano 19 %, como barajar) y la revisión por tempo de la cola no cambió
 * nada en toda la noche. Ahora la cola se analiza por adelantado, como hace el móvil al precargarla.
 */
class DjScoutTest {
    @Test fun djRequiresAudioEvenWhenTempoRemainsIndexed() {
        assertTrue(DjScout.known(null, true))
        assertFalse(DjScout.known(null, true, needsAudio = true))
        assertTrue(DjScout.known(AudioMetrics.VERSION, false, needsAudio = true))
    }
    private val none: (String) -> Boolean = { false }

    @Test
    fun picksTheNearestUnknownOfTheQueue() {
        val known = setOf("b")
        assertEquals(
            "c",
            DjScout.pick(upcoming = listOf("a", "b", "c", "d"), skip = setOf("a"), known = { it in known }, local = none, networkBudgetLeft = 2),
        )
    }

    @Test
    fun nothingToDoWhenEverythingIsKnownOrSkipped() {
        assertNull(DjScout.pick(listOf("a", "b"), skip = setOf("a"), known = { it == "b" }, local = none, networkBudgetLeft = 3))
    }

    /**
     * 13/12: la caché del PC de Iago tenía 683 análisis v5 y ninguno v8 (la rejilla de la IA). Con un análisis viejo el
     * DJ mezclaba con su tempo: Animals a 126 BPM en vez de 95, I Don't Care a 136 en vez de 102 («mala sincronización»,
     * «beat desfasado»). Lo viejo se vuelve a analizar por adelantado, como lo que no se conoce.
     */
    @Test
    fun outdatedAnalysesAreAnalyzedAgain() {
        assertFalse("análisis v5", DjScout.known(analysisVersion = 5, hasTempoProfile = true))
        assertFalse("análisis v7", DjScout.known(analysisVersion = AudioMetrics.VERSION - 1, hasTempoProfile = true))
        assertTrue("análisis de ahora", DjScout.known(analysisVersion = AudioMetrics.VERSION, hasTempoProfile = true))
        assertTrue("solo el tempo del índice", DjScout.known(analysisVersion = null, hasTempoProfile = true))
        assertFalse("nada", DjScout.known(analysisVersion = null, hasTempoProfile = false))
    }

    /** DJ Club: después de la cola, las candidatas del selector, sin repetir; con Ahorro de datos, solo las descargadas. */
    @Test
    fun theClubSelectorCandidatesGoAfterTheQueue() {
        val queue = listOf("b", "c", "d")
        val shortlist = listOf("c", "x", "y", "d", "z")
        assertEquals(listOf("b", "c", "d", "x", "y", "z"), DjScout.withShortlist(queue, shortlist, dataSaver = false, local = none))
        assertEquals(listOf("b", "c", "d", "y"), DjScout.withShortlist(queue, shortlist, dataSaver = true, local = { it == "y" }))
        // Más descargas por canción en el Club (cuatro candidatas por hueco), salvo con Ahorro de datos.
        assertEquals(DjScout.CLUB_SCOUTS_PER_TRACK, DjScout.budget(club = true, dataSaver = false))
        assertEquals(0, DjScout.budget(club = true, dataSaver = true))
        assertEquals(0, DjScout.budget(club = false, dataSaver = true))
        assertEquals(DjScout.SCOUTS_PER_TRACK, DjScout.budget(club = false, dataSaver = false))
        assertTrue(DjScout.CLUB_SCOUTS_PER_TRACK > DjScout.SCOUTS_PER_TRACK)
    }

    @Test
    fun withoutBudgetOnlyDownloadedSongsAreAnalyzed() {
        assertNull(DjScout.pick(listOf("a", "b"), skip = emptySet(), known = none, local = none, networkBudgetLeft = 0))
        assertEquals("b", DjScout.pick(listOf("a", "b"), skip = emptySet(), known = none, local = { it == "b" }, networkBudgetLeft = 0))
    }

    /**
     * 20/12, DJ rápido: tras analizar una, la ronda sigue con la siguiente de la cola sin esperar otro aviso, y al acabar
     * la cola no repite ninguna aunque su análisis haya fallado (no hay bucle sobre un archivo que no se puede leer).
     */
    @Test
    fun aRoundWalksTheWholeQueueOnceAndStops() {
        val round = DjScout.Round()
        round.forTrack("now")
        val analyzed = HashSet<String>()
        val local: (String) -> Boolean = { it == "c" }
        val queue = listOf("next", "b", "c", "d")
        val seen = ArrayList<String>()
        while (true) {
            val t = round.next(queue, skip = setOf("now", "next"), known = { it in analyzed }, local = local, budget = 3) ?: break
            seen += t
            if (!local(t)) round.downloaded()
            // «c» está descargada pero su análisis falla: no se vuelve a intentar.
            if (t != "c") analyzed += t
        }
        assertEquals(listOf("b", "c", "d"), seen)
        assertEquals("solo las bajadas gastan", 2, round.networkUsed)
    }

    /** Las bajadas tienen tope por canción que suena; lo cortado por una mezcla se reintenta; otra canción, ronda nueva. */
    @Test
    fun theNetworkBudgetIsPerPlayingSong() {
        val round = DjScout.Round()
        round.forTrack("x")
        val queue = listOf("a", "b", "c")
        fun next() = round.next(queue, emptySet(), none, none, budget = 2)?.also { round.downloaded() }
        assertEquals("a", next())
        assertEquals("b", next())
        assertNull("sin presupuesto", next())
        round.forTrack("x")
        assertNull("misma canción: misma ronda", next())
        round.forTrack("y")
        assertEquals("canción nueva: lo fallido se puede reintentar", "a", next())
        // Cortada al empezar a prepararse una mezcla: vuelve a salir (sin bajada nueva, ya está contada).
        round.interrupted("a")
        assertEquals("a", round.next(queue, emptySet(), none, none, budget = 2))
        assertEquals(1, round.networkUsed)
    }
}
