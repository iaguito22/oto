package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.dj.DjMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceLabelTest {
    @Test fun elDjNoSeDiceDosVeces() {
        assertNull(Source("DJ", DjMode.Club.sessionName).shownKind)
        assertNull(Source("DJ", DjMode.Adhd.sessionName).shownKind)
    }

    @Test fun elTipoSigueSaliendoCuandoInforma() {
        assertEquals("DJ", Source("DJ", DjMode.Normal.sessionName).shownKind)
        assertEquals("Radio", Source("Radio", "Radio Ga Ga").shownKind)
        assertEquals("Lista", Source("Lista", "DJ", local = "lista").shownKind)
    }
}
