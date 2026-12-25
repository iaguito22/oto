package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SmartTest {
    private val now = 1_800_000_000_000L
    private fun song(a: String, i: Int) = Heard("$a$i", "Canción $i de $a", a, null)

    private fun sampleLiked(n: Int): List<Heard> =
        List(n) { i -> Heard("id$i", "Canción $i", "Artista ${i % 40}", null) }

    @Test
    fun mezclasEnBucleYOlvidadas() {
        // Dos escenas: A, B y C comparten listas; X e Y, otras.
        val lists = listOf(
            LocalPlaylist("1", "Uno", (1..8).flatMap { listOf(song("A", it), song("B", it), song("C", it)) }),
            LocalPlaylist("2", "Dos", (1..8).flatMap { listOf(song("A", it + 10), song("B", it + 10)) }),
            LocalPlaylist("3", "Tres", (1..10).flatMap { listOf(song("X", it), song("Y", it)) }),
        )
        // A1 la que más; otras cuatro, dos veces cada una (con menos de cinco no hay lista).
        val plays = (0 until 6).map { d -> Play("A1", "Canción 1 de A", "A", null, now - d * DAY, 200_000, 200_000) } +
            (2..5).flatMap { i -> List(2) { d -> Play("B$i", "Canción $i de B", "B", null, now - d * DAY, 200_000, 200_000) } } +
            listOf(Play("X1", "Canción 1 de X", "X", null, now - 60 * DAY, 200_000, 200_000))
        val out = Smart.lists(lists, emptyList(), emptyList(), plays, now)
        val names = out.map { it.name }
        println(names)
        assertTrue("En bucle" in names)
        assertEquals("A1", out.first { it.name == "En bucle" }.songs.first().id)
        val mixes = out.filter { it.id.startsWith(Smart.PREFIX + "mix") }
        assertEquals(2, mixes.size)
        // Una mezcla no cruza de escena.
        mixes.forEach { m -> assertTrue(m.songs.map { it.artist }.toSet().let { it.all { a -> a in "ABC" } || it.all { a -> a in "XY" } }) }
        // Lo que sonó hoy no está entre lo olvidado; lo de hace dos meses, puede.
        assertTrue(out.first { it.name == "Hace tiempo que no" }.songs.none { it.id == "A1" })
    }

    @Test
    fun comparadorConAzarEnLineasRompeTimSortPeroSmartNoFallaEn100Dias() {
        val normalLiked = sampleLiked(300)
        // Comprueba que evaluar rnd.nextDouble() en cada comparación realmente rompe el contrato de TimSort.
        var timSortCrashes = 0
        for (dayOff in 0 until 100) {
            val rnd = Random(now / DAY + dayOff)
            val err = runCatching {
                normalLiked.sortedByDescending { rnd.nextDouble() * 1.5 }
            }.exceptionOrNull()
            if (err is IllegalArgumentException) timSortCrashes++
        }
        assertTrue("Se esperaban fallos de TimSort al llamar a rnd.nextDouble() en el comparador", timSortCrashes > 0)

        // Con el arreglo, «Hace tiempo que no» nunca falla en 100 días con lista normal (300) y grande (1500).
        val normalLists = listOf(LocalPlaylist("p1", "Lista", normalLiked.take(50)))
        val recentIds = (0 until 15).mapTo(HashSet()) { "id$it" }
        for (dayOff in 0 until 100) {
            val dayNow = now + dayOff * DAY
            val recentPlays = List(15) { i ->
                Play("id$i", "Canción $i", "Artista ${i % 40}", null, dayNow - 2 * DAY, 200_000, 200_000)
            }
            val out = Smart.lists(normalLists, normalLiked, emptyList(), recentPlays, dayNow)
            val forgotten = out.firstOrNull { it.id == Smart.PREFIX + "forgotten" }
            assertTrue("Falta «Hace tiempo que no» el día $dayOff", forgotten != null)
            val songs = forgotten!!.songs
            assertTrue(songs.size in 10..50)
            assertEquals("Duplicados el día $dayOff", songs.size, songs.distinctBy { it.toTrack().key }.size)
            assertTrue("Incluye canción reciente el día $dayOff", songs.none { it.id in recentIds })
        }

        val largeLiked = sampleLiked(1500)
        for (dayOff in 0 until 100) {
            val dayNow = now + dayOff * DAY
            val out = Smart.lists(emptyList(), largeLiked, emptyList(), emptyList(), dayNow)
            val forgotten = out.firstOrNull { it.id == Smart.PREFIX + "forgotten" }
            assertTrue("Falta «Hace tiempo que no» (grande) el día $dayOff", forgotten != null)
            val songs = forgotten!!.songs
            assertEquals(50, songs.size)
            assertEquals(50, songs.distinctBy { it.toTrack().key }.size)
        }
    }

    @Test
    fun haceTiempoQueNoEsDeterministaMismoDiaYOmitidaSiHayMenosDeDiez() {
        val liked = sampleLiked(120)
        val duplicates = liked.take(20).map { it.copy(id = "dup_${it.id}") }
        val dayStart = (now / DAY) * DAY
        val first = Smart.lists(emptyList(), liked + duplicates, emptyList(), emptyList(), dayStart)
            .first { it.id == Smart.PREFIX + "forgotten" }.songs
        val second = Smart.lists(emptyList(), liked + duplicates, emptyList(), emptyList(), dayStart + 60_000L)
            .first { it.id == Smart.PREFIX + "forgotten" }.songs
        assertEquals(first.map { it.id }, second.map { it.id })
        assertEquals(first.size, first.distinctBy { it.toTrack().key }.size)

        // Con menos de 10 canciones elegibles no se muestra la lista.
        val tooFew = Smart.lists(emptyList(), sampleLiked(9), emptyList(), emptyList(), now)
        assertTrue(tooFew.none { it.id == Smart.PREFIX + "forgotten" })
    }
}
