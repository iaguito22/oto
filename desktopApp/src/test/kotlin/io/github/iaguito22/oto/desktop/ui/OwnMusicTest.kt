package io.github.iaguito22.oto.desktop.ui

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnMusicTest {
    private fun h(id: String, title: String, artist: String) = Heard(id, title, artist, null)
    private val songs = listOf(h("a", "Corazón partío", "Alejandro Sanz"), h("b", "SUPERESTRELLA", "Aitana"), h("c", "Las Babys", "Aitana"), h("d", "+", "Ed"))

    @Test fun buscarEnLaListaIgnoraTildesYConservaElPuesto() {
        assertEquals(listOf(0), findInList(songs, "corazon").map { it.index })
        assertEquals("por artista", listOf(1, 2), findInList(songs, "AITANA").map { it.index })
        assertEquals("título y artista a la vez", listOf(2), findInList(songs, "aitana baby").map { it.index })
        assertEquals("sin escribir nada, entera", 4, findInList(songs, "  ").size)
        assertEquals("solo signos", listOf(3), findInList(songs, "+").map { it.index })
        assertTrue(findInList(songs, "zzz").isEmpty())
    }

    @Test fun laBusquedaPreparadaCoincideConFindInListYNormalizaUnaSolaVez() {
        var normCalls = 0
        val prepared = PreparedListSearch(songs) { text ->
            normCalls++
            io.github.iaguito22.oto.importer.Matcher.norm(text)
        }
        val queries = listOf(
            "", "   ", "corazon", "Corazón", "CORAZÓN", "aitana", "AITANA",
            "aitana baby", "las babys", "sanz", "alejandro corazon", "super",
            "+", "ed", "partio", "zzz", "aitana zzz", "  corazon  partio  ",
            "+++", "a"
        )
        assertEquals(20, queries.size)
        // Sin buscar nada todavía (o con consultas vacías o solo signos) no normaliza ninguna canción.
        assertEquals(findInList(songs, ""), prepared.find(""))
        assertEquals(findInList(songs, "   "), prepared.find("   "))
        assertEquals(findInList(songs, "+"), prepared.find("+"))
        assertEquals(0, normCalls)

        for (q in queries) {
            assertEquals("consulta «$q»", findInList(songs, q), prepared.find(q))
        }
        assertEquals("20 consultas seguidas solo normalizan cada canción una vez", songs.size, normCalls)
    }

    @Test fun lasFijadasVanArribaEnSuOrdenYElRestoPorUso() {
        fun list(id: String, folder: String? = null) = LocalPlaylist(id, id, emptyList(), folder = folder)
        val lists = listOf(list("a"), list("b"), list("c", "F"), list("d"))
        val (top, rest) = railOrder(lists, setOf("F", "Vacía"), recent = listOf("d", "c", "b"), pinned = setOf("d:F", "a", "borrada"))
        assertEquals(listOf("a", "d:F"), top.map { it.key })
        assertEquals(listOf("d", "b", "d:Vacía"), rest.map { it.key })
        val (none, all) = railOrder(lists, emptySet(), emptyList(), emptySet())
        assertTrue(none.isEmpty()); assertEquals(listOf("a", "b", "d:F", "d"), all.map { it.key })
    }

    @Test fun laEtiquetaSeparaElAtajoYNoSeSaleDeLaVentana() {
        assertEquals("Letra" to "Ctrl+L", splitTip("Letra (Ctrl+L)"))
        assertEquals("Repetir" to null, splitTip("Repetir"))
        val window = IntSize(1000, 700); val tip = IntSize(120, 30)
        assertEquals("encima y centrada", IntOffset(440, 563), tipPosition(IntRect(480, 600, 520, 640), window, tip, 7, 8))
        assertEquals("sin sitio arriba, debajo", IntOffset(440, 57), tipPosition(IntRect(480, 10, 520, 50), window, tip, 7, 8))
        assertEquals("en el borde", IntOffset(872, 563), tipPosition(IntRect(960, 600, 1000, 640), window, tip, 7, 8))
        assertEquals("a la derecha", IntOffset(67, 105), tipPosition(IntRect(10, 100, 60, 140), window, tip, 7, 8, beside = true))
    }
}
