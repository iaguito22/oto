package io.github.iaguito22.oto.desktop.ui

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import io.github.iaguito22.oto.ui.From
import io.github.iaguito22.oto.ui.ImportEstimate
import io.github.iaguito22.oto.ui.ImportPicker
import io.github.iaguito22.oto.ui.rememberImportEstimate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Elegir qué importar, compartido por el PC y el móvil. */
class ImportPickerTest {
    private val export = """{"oto":1,"lists":[
        {"id":"a","name":"Mía","tracks":[{"t":"Uno","a":["X"]},{"t":"Dos","a":["X"]}]},
        {"id":"b","name":"Seguida","own":false,"tracks":[{"t":"Dos","a":["X"]},{"t":"Tres","a":["Y"]}]},
        {"id":"l","name":"Me gusta","liked":true,"tracks":[{"t":"Uno","a":["X"]}]}]}"""

    private fun read(text: String) = runBlocking {
        ImportPicker(youtube = false, scope = CoroutineScope(coroutineContext)).also { it.fromExport { text } }
    }

    @Test fun yoursComeMarkedAndTheOnesYouFollowDoNot() {
        val picker = read(export)
        assertEquals(setOf("a", "l"), picker.picked)
        picker.toggleAll()
        assertEquals(listOf("a", "b", "l"), picker.chosen.map { it.id })
        picker.toggleAll()
        assertEquals(emptySet<String>(), picker.picked)
        picker.toggle("b")
        assertEquals(listOf("b"), picker.chosen.map { it.id })
        picker.back()
        assertNull(picker.loaded)
    }

    @Test fun aWrongFileSaysSoAndLoadsNothing() {
        val picker = read("{}")
        assertEquals(From.File, picker.error?.from)
        assertEquals("Ese archivo no es el que exporta «Exportar a Oto»", picker.error?.problem?.text)
        assertNull(picker.loaded)
        assertEquals(false, picker.reading)
    }

    /** El aviso de un enlace malo sale en la tarjeta del enlace, y desaparece al escribir otro. */
    @Test fun aBadLinkIsExplainedNextToItsField() = runBlocking {
        val picker = ImportPicker(youtube = true, scope = this)
        picker.fromLink("hola")
        while (picker.reading) kotlinx.coroutines.delay(10)
        assertEquals(From.Link, picker.error?.from)
        assertEquals("Eso no es un enlace de una lista de YouTube o YouTube Music", picker.error?.problem?.text)
        assertEquals("pegar lo mismo no lo arregla", false, picker.error?.problem?.retry)
        picker.forgetError()
        assertNull(picker.error)
    }

    @Test fun aSongInSeveralListsCountsOnce() {
        val picker = read(export)
        var estimate: ImportEstimate? = null
        val scene = ImageComposeScene(10, 10, coroutineContext = Dispatchers.Unconfined) { estimate = rememberImportEstimate(picker) }
        fun settle(songs: String) {
            val limit = System.nanoTime() + 5_000_000_000L
            while (estimate?.songs != songs && System.nanoTime() < limit) {
                Snapshot.sendApplyNotifications(); scene.render(System.nanoTime()).close(); Thread.sleep(10)
            }
            assertEquals(ImportEstimate(songs, "unos segundos"), estimate)
        }
        try {
            settle("2 canciones distintas")
            picker.toggle("b")
            settle("3 canciones distintas")
        } finally { scene.close() }
    }
}
