package io.github.iaguito22.oto.importer

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Lo que llega de YouTube Music ya trae su canción: se guarda tal cual, sin buscar nada (estas pruebas no tienen red). */
class YouTubeImportTest {
    private fun song(id: String) = Heard(id, "Canción $id", "Artista", null)
    private fun track(h: Heard) = SourceTrack(h.title, listOf(h.artist), null, song = h)

    @Test fun likesJoinOtoLikesAndListsAreRedoneInPlace() = runBlocking {
        val dir = Files.createTempDirectory("oto-yt-import").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val imports = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "main.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "lists.preferences_pb") }),
        )
        try {
            // Un Me gusta que ya venía de Spotify: los de YouTube se suman, no lo sustituyen.
            prefs.addLikedAll(listOf(song("spotify")))
            val importer = Importer(prefs, imports)
            suspend fun run(vararg lists: SourceList): ImportState.Done {
                importer.start(lists.toList())
                return withTimeout(10_000) {
                    val done = importer.state.first { it is ImportState.Done } as ImportState.Done
                    // Done se publica antes de que el trabajo termine y permita dismiss y start.
                    imports.coroutineContext.job.children.forEach { it.join() }
                    done
                }
            }

            val liked = SourceList(YouTubeImport.listId("LM"), "Música que te gusta", listOf(track(song("a")), track(song("b"))), liked = true)
            val list = SourceList(YouTubeImport.listId("PL1"), "Para correr", listOf(track(song("c")), track(song("d"))))
            val done = run(liked, list)
            assertTrue(done.missing.isEmpty())
            assertEquals(4, done.songs)
            val library = prefs.linkedLibrarySnapshot()
            assertEquals(setOf("spotify", "a", "b"), library.likes.map { it.id }.toSet())
            val saved = library.lists.single()
            assertEquals("youtube:PL1", saved.from)
            assertEquals(listOf("c", "d"), saved.songs.map { it.id })

            // Volver a importarla la rehace en su sitio en vez de duplicarla.
            importer.dismiss()
            assertEquals(ImportState.Idle, importer.state.value)
            val second = run(list.copy(tracks = listOf(track(song("e")))))
            assertEquals(1, second.songs)
            assertTrue(second.failed.isEmpty())
            val again = prefs.storedPlaylists().single()
            assertEquals(saved.id, again.id)
            assertEquals(listOf("e"), again.songs.map { it.id })
        } finally {
            imports.cancel()
            scope.cancel()
        }
    }
}
