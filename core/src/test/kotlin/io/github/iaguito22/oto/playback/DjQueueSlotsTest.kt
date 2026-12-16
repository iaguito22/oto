package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.playback.DjSlotChange.Entered
import io.github.iaguito22.oto.playback.DjSlotChange.Replaced
import io.github.iaguito22.oto.playback.DjSlotChange.Same
import io.github.iaguito22.oto.playback.DjSlotChange.Shifted
import org.junit.Test
import org.junit.Assert.assertEquals

class DjQueueSlotsTest {
    @Test
    fun `numera por puesto con dos cifras`() {
        assertEquals("01", DjQueueSlots.label(0))
        assertEquals("02", DjQueueSlots.label(1))
        assertEquals("10", DjQueueSlots.label(9))
        assertEquals("100", DjQueueSlots.label(99))
    }

    @Test
    fun `sin cambios todo sigue igual`() {
        assertEquals(listOf(Same, Same, Same), DjQueueSlots.changes(listOf("a", "b", "c"), listOf("a", "b", "c")))
    }

    @Test
    fun `la primera vez todo entra`() {
        assertEquals(listOf(Entered, Entered), DjQueueSlots.changes(emptyList(), listOf("a", "b")))
    }

    @Test
    fun `avance ordinario sube cada cancion un puesto y entra una al final`() {
        assertEquals(
            listOf(Shifted(1), Shifted(2), Entered),
            DjQueueSlots.changes(listOf("a", "b", "c"), listOf("b", "c", "d")),
        )
    }

    @Test
    fun `sustitucion en un puesto no mueve los demas`() {
        assertEquals(
            listOf(Same, Replaced, Same),
            DjQueueSlots.changes(listOf("a", "b", "c"), listOf("a", "x", "c")),
        )
        assertEquals(
            listOf(Replaced, Same, Same),
            DjQueueSlots.changes(listOf("a", "b", "c"), listOf("x", "b", "c")),
        )
    }

    @Test
    fun `avance y sustitucion a la vez`() {
        assertEquals(
            listOf(Shifted(1), Replaced, Shifted(3), Entered),
            DjQueueSlots.changes(listOf("a", "b", "c", "d"), listOf("b", "x", "d", "e")),
        )
    }

    @Test
    fun `la que suena decide si fue avance`() {
        // Sin saber qué suena, una sola canción distinta es una sustitución...
        assertEquals(listOf(Replaced), DjQueueSlots.changes(listOf("a"), listOf("b")))
        // ...pero si «a» ya suena, la cola avanzó y «b» es nueva.
        assertEquals(listOf(Entered), DjQueueSlots.changes(listOf("a"), listOf("b"), playing = "a"))
        // Saltar dos de golpe (tocar la tercera) también es avance.
        assertEquals(listOf(Shifted(3)), DjQueueSlots.changes(listOf("a", "b", "c", "d"), listOf("d"), playing = "c"))
    }

    @Test
    fun `reordenar mueve en su direccion`() {
        assertEquals(
            listOf(Same, Shifted(2), Shifted(1)),
            DjQueueSlots.changes(listOf("a", "b", "c"), listOf("a", "c", "b")),
        )
    }

    @Test
    fun `encoger la cola deja los puestos que quedan`() {
        assertEquals(listOf(Same, Same), DjQueueSlots.changes(listOf("a", "b", "c"), listOf("a", "b")))
    }

    @Test
    fun `una que ya sono y vuelve cuenta como nueva`() {
        assertEquals(
            listOf(Shifted(1), Replaced),
            DjQueueSlots.changes(listOf("a", "b", "c"), listOf("b", "a"), playing = "a"),
        )
    }

    @Test
    fun `duplicados se emparejan por puesto`() {
        assertEquals(
            listOf(Same, Same, Replaced),
            DjQueueSlots.changes(listOf("a", "a", "b"), listOf("a", "a", "x")),
        )
    }

    @Test
    fun `cola vacia no tiene puestos`() {
        assertEquals(emptyList<DjSlotChange>(), DjQueueSlots.changes(listOf("a"), emptyList()))
    }
}
