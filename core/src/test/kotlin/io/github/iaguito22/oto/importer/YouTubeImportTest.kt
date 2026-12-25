package io.github.iaguito22.oto.importer

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
        val prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "main.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "lists.preferences_pb") }),
        )
        try {
            // Un Me gusta que ya venía de Spotify: los de YouTube se suman, no lo sustituyen.
            prefs.addLikedAll(listOf(song("spotify")))
            val importer = Importer(prefs, scope)
            suspend fun run(vararg lists: SourceList): ImportState.Done {
                // «Terminado» sale un instante antes de que acabe la tarea, y mientras tanto no se puede empezar otra.
                withTimeout(10_000) { while (importer.state.value != ImportState.Idle) { importer.dismiss(); delay(1) } }
                importer.start(lists.toList())
                return withTimeout(10_000) { importer.state.first { it is ImportState.Done } as ImportState.Done }
            }

            val liked = SourceList(YouTubeImport.listId("LM"), "Música que te gusta", listOf(track(song("a")), track(song("b"))), liked = true)
            val list = SourceList(YouTubeImport.listId("PL1"), "Para correr", listOf(track(song("c")), track(song("d"))))
            val done = run(liked, list)
            assertTrue(done.missing.isEmpty())
            assertEquals(4, done.songs)
            assertEquals(setOf("spotify", "a", "b"), withTimeout(10_000) { prefs.liked.first { it.size == 3 } }.map { it.id }.toSet())
            val saved = prefs.storedPlaylists().single()
            assertEquals("youtube:PL1", saved.from)
            assertEquals(listOf("c", "d"), saved.songs.map { it.id })

            // Volver a importarla la rehace en su sitio en vez de duplicarla.
            run(list.copy(tracks = listOf(track(song("e")))))
            val again = prefs.storedPlaylists().single()
            assertEquals(saved.id, again.id)
            assertEquals(listOf("e"), again.songs.map { it.id })
        } finally {
            scope.cancel()
        }
    }
}
