package io.github.iaguito22.oto.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TestHooksTest {
    private val env = mapOf("OTO_PRUEBA_AHORRO" to "1", "OTO_PRUEBA_SONAR" to "abc123")

    private fun profile(marked: Boolean): File = Files.createTempDirectory("oto-ganchos").toFile().apply {
        deleteOnExit()
        if (marked) File(this, TestHooks.MARKER).apply { writeText(""); deleteOnExit() }
    }

    @Test fun withoutTheMarkerTheEnvironmentIsIgnored() {
        // Una variable heredada no puede cambiar el ahorro de RAM ni poner música en el perfil de Iago.
        val real = profile(marked = false)
        assertNull(TestHooks.ramSaver(env::get, real))
        assertNull(TestHooks.songToPlay(env::get, real))
    }

    @Test fun anIsolatedProfileWithTheMarkerUsesThem() {
        val isolated = profile(marked = true)
        assertEquals(true, TestHooks.ramSaver(env::get, isolated))
        assertEquals(false, TestHooks.ramSaver(mapOf("OTO_PRUEBA_AHORRO" to "0")::get, isolated))
        assertEquals("abc123", TestHooks.songToPlay(env::get, isolated))
        assertNull(TestHooks.songToPlay(mapOf("OTO_PRUEBA_SONAR" to " ")::get, isolated))
        assertNull(TestHooks.ramSaver(emptyMap<String, String>()::get, isolated))
    }
}
