package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.dj.DjMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryActionsTest {
    @Test fun androidAutoAdmiteAccesosGuardadosYConservaElGenero() {
        assertEquals(DjMode.Club to null, Library.djRequest("dj"))
        assertEquals(DjMode.Club to null, Library.djRequest("dj|club"))
        assertEquals(DjMode.Adhd to null, Library.djRequest("dj|adhd"))
        assertEquals(DjMode.Club to "Pop", Library.djRequest("dj|g|Pop"))
        assertNull(Library.djRequest("dj|g|"))
    }

    @Test fun identificaLasAccionesSinConfundirlasConCanciones() {
        assertEquals("lista|con separador" to false, Library.listAction("play|lista|con separador"))
        assertEquals("lista|con separador" to true, Library.listAction("shuffle|lista|con separador"))
        assertNull(Library.listAction("shuffle|"))
        assertNull(Library.listAction("in|lista|cancion"))
        assertNull(Library.listAction("dj"))
    }
}
