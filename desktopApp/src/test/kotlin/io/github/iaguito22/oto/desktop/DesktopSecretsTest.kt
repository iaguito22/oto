package io.github.iaguito22.oto.desktop

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class DesktopSecretsTest {
    private val text = "SAPISID=inventada; otra=1".toByteArray()

    @Test fun windowsRoundTrip() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val sealed = WindowsSecrets.seal(text)
        assertFalse("SAPISID" in String(sealed, Charsets.ISO_8859_1))
        assertArrayEquals(text, WindowsSecrets.open(sealed, patient = false))
        sealed[sealed.size / 2] = (sealed[sealed.size / 2] + 1).toByte()
        assertThrows(Exception::class.java) { WindowsSecrets.open(sealed, patient = false) }
    }

    /** Un `secret-tool` de mentira: el de verdad no se ha probado en este equipo. */
    private class Keyring(var available: Boolean = true) {
        var value: String? = null
        var stores = 0
        fun run(args: List<String>, input: String?, waitMs: Long): LinuxSecrets.Result {
            if (!available) return LinuxSecrets.Result(null, "")
            return when (args.first()) {
                "store" -> { stores++; value = input; LinuxSecrets.Result(0, "") }
                "lookup" -> value?.let { LinuxSecrets.Result(0, it) } ?: LinuxSecrets.Result(1, "")
                else -> error(args.toString())
            }
        }
    }

    @Test fun linuxKeepsTheKeyInTheKeyring() {
        val ring = Keyring(); var failed = 0L
        fun box() = LinuxSecrets({ failed }, { failed = it }, { 1_000_000_000_000 }, ring::run)
        val sealed = box().seal(text)!!
        assertFalse("SAPISID" in String(sealed, Charsets.ISO_8859_1))
        assertArrayEquals(text, box().open(sealed, patient = false))
        box().seal(text)
        assertEquals("la clave se crea una vez", 1, ring.stores)
        ring.available = false
        assertNull("bloqueado: no se abre, pero tampoco se rompe", box().open(sealed, patient = false))
    }

    @Test fun linuxWithoutKeyringDoesNotInsist() {
        val ring = Keyring(available = false); var failed = 0L; var asked = 0; var now = 1_000_000_000_000
        fun box() = LinuxSecrets({ failed }, { failed = it }, { now }) { a, i, w -> if (a.first() == "store") asked++; ring.run(a, i, w) }
        repeat(3) { assertNull(box().seal(text)) }
        assertEquals(1, asked)
        now += 31L * 24 * 3600_000
        assertNull(box().seal(text))
        assertEquals("al mes se vuelve a probar", 2, asked)
    }
}
