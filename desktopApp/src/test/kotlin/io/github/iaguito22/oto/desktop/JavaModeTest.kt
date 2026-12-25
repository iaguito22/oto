package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.KeyValueFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class JavaModeTest {
    private val java = File(System.getProperty("java.home"), if (isWindowsDesktop) "bin/java.exe" else "bin/java").path

    @Test fun elAhorroPoneSusOpcionesYAlQuitarloSeVan() {
        val on = JavaMode.wanted(null, saver = true)
        assertEquals(JavaMode.SAVER, on)
        assertEquals("ya las tiene: no hay que relanzar otra vez", on, JavaMode.wanted(on, saver = true))
        assertEquals("", JavaMode.wanted(on, saver = false))
        assertEquals("", JavaMode.wanted(null, saver = false))
    }

    @Test fun respetaLasOpcionesDelUsuarioYCambiaLasDeOtraVersion() {
        assertEquals("-Dsuya=1 " + JavaMode.SAVER, JavaMode.wanted("-Dsuya=1", saver = true))
        assertEquals("-Dsuya=1", JavaMode.wanted("-Dsuya=1 " + JavaMode.SAVER, saver = false))
        assertEquals("-Dsuya=1 " + JavaMode.SAVER, JavaMode.wanted("-Dsuya=1 -Doto.java=ahorro -XX:+Vieja", saver = true))
    }

    @Test fun losOtrosProcesosDeOtoNoLasHeredan() {
        val env = mutableMapOf(JavaMode.ENV to JavaMode.SAVER, "PATH" to "x")
        JavaMode.clean(env)
        assertEquals(mapOf("PATH" to "x"), env.toMap())
    }

    @Test fun elClubLargoSeQuedaConLasSuyasYLasDelUsuario() {
        val env = mutableMapOf(JavaMode.ENV to "-Dsuya=1 " + JavaMode.SAVER, JavaMode.RELAUNCHED to "1")
        JavaMode.clean(env, own = "-Xmx1536m")
        assertEquals(mapOf(JavaMode.ENV to "-Dsuya=1 -Xmx1536m"), env.toMap())
    }

    @Test fun relanzaUnaSolaVezPorArranque() {
        assertTrue(JavaMode.needed(saver = true, current = null, relaunched = null, launcher = java))
        assertTrue("quitar el ahorro también", JavaMode.needed(saver = false, current = JavaMode.SAVER, relaunched = null, launcher = java))
        assertFalse("ya las tiene", JavaMode.needed(saver = true, current = JavaMode.SAVER, relaunched = null, launcher = java))
        assertFalse("ya se relanzó, aunque no casen", JavaMode.needed(saver = true, current = "-Dotra=1", relaunched = "1", launcher = java))
        assertFalse("sin lanzador", JavaMode.needed(saver = true, current = null, relaunched = null, launcher = null))
        assertFalse(JavaMode.needed(saver = false, current = "-Dsuya=1", relaunched = null, launcher = java))
    }

    @Test fun siElOtroJavaMuereOFaltaSigueEste() {
        // Sin clase que ejecutar, `java` acaba al momento con error.
        assertFalse(JavaMode.relaunched(saver = true, launcher = java, current = null, failsWithinMs = 30_000))
        assertFalse(JavaMode.relaunched(saver = true, launcher = "no/existe", current = null))
    }

    @Test fun elRelanzadoRecibeLosArgumentos() {
        assertTrue(JavaMode.relaunched(saver = true, launcher = java, args = arrayOf("-version"), current = null))
    }

    @Test fun siYaHayUnOtoAbiertoNoRelanzaNiSigue() {
        assertNull(JavaMode.start(saver = true, args = emptyArray()) { null })
    }

    /** Relanza soltando antes el turno, y si el otro no arranca lo vuelve a pedir: nunca dos a la vez ni ninguno. */
    @Test fun sueltaElTurnoParaElRelanzadoYLoRecuperaSiFalla() {
        val before = System.setProperty("oto.launcher", java)
        try {
            var held = 0; var asked = 0; var most = 0
            fun acquire(): AutoCloseable { asked++; held++; most = maxOf(most, held); return AutoCloseable { held-- } }
            val kept = JavaMode.start(saver = true, args = arrayOf("ClaseQueNoExiste"), failsWithinMs = 30_000, acquire = ::acquire)
            assertNotNull(kept); assertEquals(2, asked); assertEquals(1, held); assertEquals(1, most)
            kept!!.close()
            assertNull(JavaMode.start(saver = true, args = arrayOf("-version"), acquire = ::acquire))
            assertEquals("el turno queda libre para el relanzado", 0, held)
        } finally { if (before == null) System.clearProperty("oto.launcher") else System.setProperty("oto.launcher", before) }
    }

    @Test fun ajustesSoloAvisaConUnCambioPendiente() {
        assertFalse(JavaMode.pending(true, started = true, launcher = java))
        assertTrue(JavaMode.pending(false, started = true, launcher = java))
        assertTrue(JavaMode.pending(true, started = false, launcher = java))
        assertFalse("sin lanzador no va a cambiar nada", JavaMode.pending(true, started = false, launcher = null))
        assertFalse(JavaMode.pending(true, started = null, launcher = java))
    }

    @Test fun elAjusteRotoOPerdidoNoImpideAbrir() {
        val file = File.createTempFile("ram_saver", ".json")
        try {
            for (text in listOf("", "{", "[]", "null", "{\"on\":", "\u0000\u0000", "{\"on\":{}}")) {
                file.writeText(text)
                assertFalse(text, RamSaverState.read(KeyValueFile(file))); assertEquals("no se escribe", text, file.readText())
            }
            file.writeText("{\"on\":\"true\"}"); assertTrue(RamSaverState.read(KeyValueFile(file)))
            file.delete(); assertFalse(RamSaverState.read(KeyValueFile(file))); assertFalse(file.exists())
        } finally { file.delete() }
    }

    /** El MSI, el DEB y Arch salen del mismo archivo: Java tiene que aceptarlo entero, solo y con las del ahorro detrás. */
    @Test fun javaAceptaLasOpcionesDelPaquete() {
        val file = listOf("packaging/java-options.txt", "desktopApp/packaging/java-options.txt").map(::File).first { it.isFile }
        val options = file.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        for (saver in listOf(false, true)) {
            val p = ProcessBuilder(listOf(java) + options + "-version").redirectErrorStream(true)
                .apply { JavaMode.clean(environment(), own = if (saver) JavaMode.SAVER else "") }.start()
            val text = p.inputStream.bufferedReader().readText()
            assertTrue(p.waitFor(20, TimeUnit.SECONDS)); assertEquals(text, 0, p.exitValue())
            assertFalse(text, text.contains("warning", ignoreCase = true))
        }
    }

    /** Las opciones entran detrás de las del lanzador normal (con G1) y Java las acepta juntas. */
    @Test fun javaArrancaConSerialAunqueElLanzadorPidaG1() {
        val p = ProcessBuilder(java, "-XX:+UseG1GC", "-XX:+ExplicitGCInvokesConcurrent", "-XX:G1PeriodicGCInterval=15000", "-Xmx512m",
            "-XX:+PrintFlagsFinal", "-version").redirectErrorStream(true).apply { environment()[JavaMode.ENV] = JavaMode.SAVER }.start()
        val text = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(20, TimeUnit.SECONDS)); assertEquals(text.take(400), 0, p.exitValue())
        fun flag(name: String) = Regex("""\s$name\s+=\s+(\S+)""").find(text)?.groupValues?.get(1)
        assertEquals("true", flag("UseSerialGC")); assertEquals("false", flag("UseG1GC")); assertEquals("15", flag("MaxHeapFreeRatio"))
    }
}
