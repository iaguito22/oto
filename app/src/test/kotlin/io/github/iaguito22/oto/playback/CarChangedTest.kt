package io.github.iaguito22.oto.playback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class CarChangedTest {
    @Test
    fun cuentaSoloPadresConSuscriptoresUnaVezYEnOrden() = runBlocking {
        val parents = listOf("c", "a", "c", "b", "a")
        for (expected in listOf(emptyList(), listOf("a"), listOf("c", "b"))) {
            val queries = mutableListOf<String>()
            val calls = mutableListOf<String>()
            fun count(id: String): Int {
                calls.add(id)
                return id.first().code
            }

            // Antes se consultaban todos los padres distintos.
            parents.distinct().map(::count)
            assertEquals(3, calls.size)
            calls.clear()

            val counts = carChildCounts(parents, { id ->
                queries.add(id)
                id in expected
            }) { count(it) }
            assertEquals(listOf("c", "a", "b"), queries)
            assertEquals(expected, calls)
            assertEquals(expected.map { it to it.first().code }, counts)
        }
    }
}
