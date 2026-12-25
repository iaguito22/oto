package io.github.iaguito22.oto.importer

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

/** Un corte de red a mitad de una importación no es «esa canción no existe». */
class ImporterNetworkTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir = Files.createTempDirectory("oto-import-red").toFile()
    private val prefs = Prefs(
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "main.preferences_pb") }),
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "lists.preferences_pb") }),
    )
    private val unreachable: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val searched: MutableList<String> = java.util.Collections.synchronizedList(ArrayList())
    private val imports = CoroutineScope(SupervisorJob(scope.coroutineContext.job) + Dispatchers.IO)
    private val importer = Importer(prefs, imports, searchTrack = { t ->
        searched += t.title
        when {
            t.title in unreachable -> Result.failure(IOException("sin red"))
            t.title == "NoExiste" -> Result.success(null)
            else -> Result.success(Heard("yt-${t.title}", t.title, "X", null))
        }
    })

    private fun list(vararg titles: String) = SourceList("sp:1", "Lista", titles.map { SourceTrack(it, listOf("X"), 1000) })
    private suspend fun done() = withTimeout(20_000) { importer.state.first { it is ImportState.Done } as ImportState.Done }
    /** «Hecho» se publica un instante antes de que acabe la tarea, y hasta entonces reintentar no hace nada. */
    private suspend fun retried(): ImportState.Done = withTimeout(20_000) {
        imports.coroutineContext.job.children.forEach { it.join() }
        importer.retry()
        importer.state.first { it is ImportState.Done && it.failed.isEmpty() } as ImportState.Done
    }
    private suspend fun saved() = prefs.storedPlaylists().single().songs.map { it.id.removePrefix("yt-") }

    @After fun close() { scope.cancel(); dir.deleteRecursively() }

    @Test fun aNetworkFailureIsNotReportedAsMissing() = runBlocking {
        unreachable += "B"
        importer.start(listOf(list("A", "B", "NoExiste")))
        val d = done()
        assertEquals(listOf("NoExiste"), d.missing.map { it.track.title })
        assertEquals("la lista queda pendiente", listOf("Lista"), d.failed.map { it.name })
    }

    @Test fun replacingWithABadConnectionDoesNotRemoveSongs() = runBlocking {
        prefs.importPlaylist("sp:1", "Lista", listOf("A", "B", "C").map { Heard("yt-$it", it, "Y", null) }, 0)
        unreachable += "B"
        importer.start(listOf(list("A", "B", "D")), merge = false)
        done()
        assertTrue("B sigue: ${saved()}", "B" in saved())
        assertTrue("lo encontrado se añade: ${saved()}", "D" in saved())
    }

    @Test fun retryingOnlySearchesWhatFailedAndKeepsTheOrder() = runBlocking {
        unreachable += "B"
        importer.start(listOf(list("A", "B", "C")))
        val first = done()
        assertEquals(1, first.unreachable)
        assertTrue("era nueva: no hay nada que conservar", first.kept.isEmpty())
        assertEquals(listOf("A", "C"), saved())

        // Entre medias le añades una a mano.
        val id = prefs.storedPlaylists().single().id
        prefs.addToPlaylist(id, Heard("yt-Mia", "Mia", "Y", null))
        unreachable.clear(); searched.clear()
        val second = retried()
        assertEquals(listOf("B"), searched.toList())
        assertEquals(0, second.unreachable)
        assertEquals("en el orden de Spotify y sin quitar la tuya", listOf("A", "B", "C", "Mia"), saved())
    }

    @Test fun replacingHappensOnceEverythingIsFound() = runBlocking {
        prefs.importPlaylist("sp:1", "Vieja", listOf("A", "Z").map { Heard("yt-$it", it, "Y", null) }, 0)
        unreachable += "B"
        importer.start(listOf(list("B", "A")), merge = false)
        assertEquals(listOf("Lista"), done().kept)
        assertTrue("Z" in saved())
        unreachable.clear()
        retried()
        assertEquals("ahora sí se reemplaza, como se pidió", listOf("B", "A"), saved())
        assertEquals("Lista", prefs.storedPlaylists().single().name)
    }
}
