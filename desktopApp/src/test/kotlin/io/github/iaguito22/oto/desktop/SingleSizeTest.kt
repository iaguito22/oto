package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.KeyValueFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Los anchos de los paneles y el tamaño de la letra, por separado en ventana y maximizada. */
class SingleSizeTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "ajustes.json") }
    /** Un almacén nuevo sobre el mismo archivo: lo que ve Oto al volver a abrirse. */
    private fun reopened() = KeyValueFile(file)
    private fun library(kv: KeyValueFile = reopened()) = SingleSize(kv, "single_lib_w", 300f, 240f..420f)
    private fun SingleSize.change(maximized: Boolean, value: Float) { this[maximized] = value; save(maximized) }

    @Test fun cambiarloEnVentanaNoTocaLaMaximizadaNiAlReabrir() {
        reopened().putString("single_lib_w", "310.0")
        val size = library()
        size.change(maximized = false, value = 260f)
        assertEquals(260f, size[false], 0f); assertEquals(310f, size[true], 0f)
        val again = library()
        assertEquals(260f, again[false], 0f); assertEquals(310f, again[true], 0f)
    }

    @Test fun cambiarloMaximizadaNoTocaLaVentanaNiAlReabrir() {
        val size = library()
        size.change(maximized = true, value = 400f)
        assertEquals(300f, size[false], 0f); assertEquals(400f, size[true], 0f)
        val again = library()
        assertEquals(300f, again[false], 0f); assertEquals(400f, again[true], 0f)
    }

    @Test fun losDosValoresSiguenAhiAlReabrir() {
        library().run { change(false, 250f); change(true, 410f); change(false, 270f) }
        val again = library()
        assertEquals(270f, again[false], 0f); assertEquals(410f, again[true], 0f)
    }

    @Test fun quienYaTeniaUnAnchoLoConservaEnLosDosModos() {
        reopened().putString("single_lib_w", "380.0")
        val size = library()
        assertEquals(380f, size[false], 0f); assertEquals(380f, size[true], 0f)
        assertNull("abrir Oto no escribe nada", reopened().getString("single_lib_w_max"))
    }

    /** El modo modular usa la misma clave de letra, con otro mínimo: maximizar «Una ventana» no se la reescribe. */
    @Test fun laLetraMaximizadaNoTocaLaDelModoModular() {
        reopened().putString("lyrics_scale", "0.7")
        SingleSize(reopened(), "lyrics_scale", 1.2f, .8f..2f).change(maximized = true, value = 1.6f)
        assertEquals("0.7", reopened().getString("lyrics_scale"))
    }

    @Test fun losValoresRarosNoSeUsan() {
        reopened().run { putString("single_lib_w", "NaN"); putString("single_lib_w_max", "9000") }
        val size = library()
        assertEquals(300f, size[false], 0f); assertEquals(420f, size[true], 0f)
    }
}
