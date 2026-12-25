package io.github.iaguito22.oto.importer

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.Prefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.util.concurrent.atomic.AtomicInteger

/** Cada escritura rehace la biblioteca entera: las listas que acaban durante una van juntas en la siguiente. */
class ImporterSavingTest {
    private val crash = CompletableDeferred<Throwable>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> crash.complete(e) })
    private val dir = Files.createTempDirectory("oto-import-guardar").toFile()
    private val writes = AtomicInteger()
    private var beforeWrite: suspend (Int) -> Unit = {}

    private fun file(name: String) = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") })
    private val listStore = file("lists").let { real ->
        object : DataStore<Preferences> by real {
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                beforeWrite(writes.incrementAndGet())
                return real.updateData(transform)
            }
        }
    }
    private val prefs = Prefs(file("main"), listStore)
    private val slow = CompletableDeferred<Unit>()
    private val importer = Importer(prefs, scope, searchTrack = { t ->
        if (t.title.startsWith("Lenta")) slow.await()
        if (t.title == "Rota") { slow.await(); error("rota") }
        if (t.title == "SinRed") Result.failure(IOException("sin red")) else Result.success(song(t.title))
    })

    private fun song(title: String) = Heard("yt-$title", title, "X", null)
    private fun list(n: Int, vararg titles: String = arrayOf("a$n", "b$n"), liked: Boolean = false) =
        SourceList("sp:$n", "Lista $n", titles.map { SourceTrack(it, listOf("X"), 1000) }, liked = liked)
    private suspend fun running(ok: (ImportState.Running) -> Boolean) =
        withTimeout(20_000) { importer.state.first { it is ImportState.Running && ok(it) } }
    private suspend fun done() = withTimeout(20_000) { importer.state.first { it is ImportState.Done } as ImportState.Done }
    private suspend fun stored() = prefs.storedPlaylists().map { it.name to it.songs.map { s -> s.title } }

    @After fun close() { scope.cancel(); dir.deleteRecursively() }

    @Test fun listsFinishedDuringASaveShareTheNextOne() = runBlocking {
        prefs.importPlaylist("sp:3", "Vieja", listOf(song("z")), 0)
        writes.set(0)
        val open = CompletableDeferred<Unit>()
        beforeWrite = { if (it == 1) open.await() }
        val lists = (0 until 30).map { list(it, liked = it == 7) }
        importer.start(lists)
        running { it.index == 29 }
        open.complete(Unit)
        val d = done()
        assertEquals(30, d.lists)
        assertEquals(60, d.songs)
        // La primera, y las de antes y después de los Me gusta; una más si la última llegó tarde.
        assertTrue("escrituras: ${writes.get()}", writes.get() <= 4)
        // Lo mismo que guardándolas de una en una.
        val other = Prefs(file("main2"), file("lists2"))
        other.importPlaylist("sp:3", "Vieja", listOf(song("z")), 0)
        lists.filter { !it.liked }.forEachIndexed { at, l -> other.importPlaylist(l.id, l.name, l.tracks.map { song(it.title) }, at) }
        assertEquals(other.storedPlaylists().map { it.name to it.songs.map { s -> s.title } }, stored())
        assertEquals(listOf("a7", "b7"), prefs.liked.first { it.isNotEmpty() }.map { it.title })
    }

    @Test fun aFinishedListIsSavedWhileTheNextOneIsStillSearching() = runBlocking {
        importer.start(listOf(list(0), list(1), list(2, "Lenta")))
        running { it.savedLists == 2 }
        assertEquals(listOf("Lista 0", "Lista 1"), stored().map { it.first })
        slow.complete(Unit)
        assertEquals(3, done().lists)
    }

    @Test fun stoppingSavesWhatWasReady() = runBlocking {
        val open = CompletableDeferred<Unit>()
        beforeWrite = { if (it == 1) open.await() }
        importer.start((0 until 10).map { list(it) } + list(10, "Lenta"))
        running { it.index == 10 }
        importer.stop()
        open.complete(Unit)
        val d = done()
        assertTrue(d.stopped)
        assertEquals(10, d.lists)
        assertEquals(20, d.songs)
        assertEquals((0 until 10).map { "Lista $it" }, stored().map { it.first })
    }

    @Test fun replacingAndCompletingKeepTheirOwnRules() = runBlocking {
        for (n in 0..2) prefs.importPlaylist("sp:$n", "Vieja $n", listOf(song("z$n")), n)
        importer.start(listOf(list(0), list(1, "a1", "SinRed"), list(2)))
        val d = done()
        assertEquals(listOf("Lista 1"), d.failed.map { it.name })
        assertEquals(listOf("Lista 1"), d.kept)
        assertEquals(listOf("Lista 0" to listOf("a0", "b0"), "Vieja 1" to listOf("z1", "a1"), "Lista 2" to listOf("a2", "b2")), stored())
    }

    @Test fun oneFailedWriteDoesNotLoseTheOtherLists() = failedWrite(IOException("disco"))

    @Test fun anyOtherErrorSavingDoesNotHangTheImport() = failedWrite(IllegalStateException("otro"))

    @Test fun runningOutOfMemorySavingTogetherFallsBackToOneByOne() = failedWrite(OutOfMemoryError("prueba"))

    @Test fun anErrorOutsideSavingKeepsWhatWasReady() = runBlocking {
        val writing = CompletableDeferred<Unit>()
        val open = CompletableDeferred<Unit>()
        beforeWrite = { if (it == 1) { writing.complete(Unit); open.await() } }
        importer.start((0 until 5).map { list(it) } + list(5, "Rota"))
        withTimeout(20_000) { writing.await() }
        running { it.index == 5 }
        slow.complete(Unit)
        open.complete(Unit)
        val d = done()
        assertTrue(d.stopped)
        assertEquals(5, d.lists)
        assertEquals((0 until 5).map { "Lista $it" }, stored().map { it.first })
        assertEquals("rota", withTimeout(20_000) { crash.await() }.message)
    }

    private fun failedWrite(error: Throwable) = runBlocking {
        val writing = CompletableDeferred<Unit>()
        val open = CompletableDeferred<Unit>()
        // Falla la escritura conjunta y, al ir de una en una, la primera.
        beforeWrite = {
            if (it == 1) { writing.complete(Unit); open.await() } else if (it <= 3) throw error
        }
        importer.start(listOf(list(0)) + (1..9).map { list(it, "Lenta$it") })
        withTimeout(20_000) { writing.await() }
        slow.complete(Unit)
        running { it.index == 9 }
        open.complete(Unit)
        val d = done()
        assertEquals(listOf("Lista 1"), d.failed.map { it.name })
        assertEquals(9, d.lists)
        assertEquals((0..9).filter { it != 1 }.map { "Lista $it" }.toSet(), stored().map { it.first }.toSet())
    }
}
