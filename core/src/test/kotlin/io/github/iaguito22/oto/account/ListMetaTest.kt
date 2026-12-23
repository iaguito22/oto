package io.github.iaguito22.oto.account

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class ListMetaTest {
    @Test
    fun descripcionDeCadaLista() {
        val m = ListMeta(UUID.randomUUID().toString(), "Carpeta ✨", "spotify:playlist:6yKP4u8NPZ38vLNQ3snOIa")
        val raw = """{"description":"Lista de Oto. ${m.encode()}","x":1}"""
        assertEquals(m, ListMeta.find(raw))
        assertEquals(null, ListMeta.find("""{"description":"oto1:abc"}"""))
    }
}
