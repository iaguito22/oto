package io.github.iaguito22.oto.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkHintsTest {
    @Test fun puertoDelQr() {
        assertEquals(48733, portFromPair("""{"oto":1,"host":"192.168.1.20","port":48733,"secret":"x"}"""))
        assertNull(portFromPair(null))
        assertNull(portFromPair("no es json"))
        assertNull(portFromPair("""{"port":0}"""))
    }

    @Test fun laPistaNombraElCortafuegosYLosPuertos() {
        val hint = firewallHint(48733)
        assertTrue(hint, "cortafuegos del ordenador" in hint)
        assertTrue(hint, "TCP 48733" in hint)
        assertTrue(hint, "UDP 48732" in hint)
        assertTrue("sin QR legible, el puerto por defecto", "TCP 48731" in firewallHint(null))
    }
}
