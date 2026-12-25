package io.github.iaguito22.oto.importer

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.pages.PlaylistPage
import io.github.iaguito22.oto.eventually
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class ImporterSpeedTest {
    private fun song(id: String, title: String = "Canción $id", artist: String = "Artista") = Heard(id, title, artist, null)

    private fun testPrefs(scope: CoroutineScope, onListsRead: () -> Unit = {}): Prefs {
        val dir = Files.createTempDirectory("oto-import-speed").toFile()
        val lists = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "lists.preferences_pb") })
        return Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "main.preferences_pb") }),
            object : DataStore<Preferences> by lists {
                override val data = lists.data.onStart { onListsRead() }
            },
        )
    }

    @Test fun youtubeStartsDownloadingWithoutReadingLocalLists() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val reads = AtomicInteger()
            val prefs = testPrefs(scope) { reads.incrementAndGet() }
            // Excluir la suscripción que Prefs abre al inicializar playlists.
            withTimeout(10000) { prefs.playlists.first() }
            reads.set(0)
            val beforeFetch = AtomicInteger(-1)
            val importer = Importer(prefs, scope, fetchYouTube = { _, _ ->
                beforeFetch.set(reads.get())
                Result.success(YouTubeImport.Fetched(listOf(song("a"))))
            })
            importer.start(listOf(SourceList("youtube:PL1", "Rock", emptyList(), pendingYouTubeId = "PL1")))
            withTimeout(10000) { importer.state.first { it is ImportState.Done } }
            assertEquals(0, beforeFetch.get())
            assertEquals("Rock", prefs.storedPlaylists().single().name)
            assertTrue(reads.get() > 0)
        } finally {
            scope.cancel()
        }
    }

    @Test fun failedDownloadIsNotReportedAsSuccess() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val importer = Importer(testPrefs(scope), scope, fetchYouTube = { _, _ ->
                Result.failure(java.io.IOException("sin red"))
            })
            importer.start(listOf(SourceList("youtube:PL1", "Rock", emptyList(), pendingYouTubeId = "PL1")))
            val done = withTimeout(10000) { importer.state.first { it is ImportState.Done } as ImportState.Done }
            assertEquals(0, done.lists)
            assertEquals(listOf("Rock"), done.failed.map { it.name })
            val prefs = testPrefs(scope)
            val retry = Importer(prefs, scope, fetchYouTube = { _, _ ->
                Result.success(YouTubeImport.Fetched(listOf(song("a"))))
            })
            retry.start(done.retryLists(), merge = true)
            val result = withTimeout(10000) { retry.state.first { it is ImportState.Done } as ImportState.Done }
            assertTrue(result.failed.isEmpty())
            assertEquals("Rock", prefs.storedPlaylists().single().name)
        } finally {
            scope.cancel()
        }
    }

    @Test fun mergeKeepsLocalEditsAndAddsOnlyNewSongs() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefs = testPrefs(scope)
        try {
            prefs.importPlaylist("youtube:PL1", "Local", listOf(song("b"), song("a")), 0, "Casa")
            val importer = Importer(prefs, scope, fetchYouTube = { _, _ ->
                Result.success(YouTubeImport.Fetched(listOf(song("a"), song("c"))))
            })
            importer.start(listOf(SourceList("youtube:PL1", "Origen", emptyList(), pendingYouTubeId = "PL1")), merge = true)
            withTimeout(10000) { importer.state.first { it is ImportState.Done } }
            val saved = prefs.storedPlaylists().single()
            assertEquals("Local", saved.name)
            assertEquals("Casa", saved.folder)
            assertEquals(listOf("b", "a", "c"), saved.songs.map { it.id })
        } finally {
            scope.cancel()
        }
    }

    @Test fun stoppingCountsOnlyPersistedLists() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefs = testPrefs(scope)
        try {
            val importer = Importer(prefs, scope, fetchYouTube = { l, page ->
                page(2)
                if (l.name == "Lenta") kotlinx.coroutines.awaitCancellation()
                Result.success(YouTubeImport.Fetched(listOf(song("a"), song("b"))))
            })
            importer.start(listOf("Lista", "Lenta").map { SourceList("youtube:$it", it, emptyList(), pendingYouTubeId = it) })
            withTimeout(10000) { importer.state.first { it is ImportState.Running && it.savedLists == 1 && it.done == 4 } }
            importer.stop()
            val done = withTimeout(10000) { importer.state.first { it is ImportState.Done } as ImportState.Done }
            val stored = prefs.storedPlaylists()
            assertTrue(done.stopped)
            assertEquals(stored.size, done.lists)
            assertEquals(stored.sumOf { it.songs.size }, done.songs)
        } finally {
            scope.cancel()
        }
    }

    @Test fun parseSongCountHandlesLocalesAndNoise() {
        assertEquals(245, YouTubeImport.parseSongCount("245 canciones"))
        assertEquals(1234, YouTubeImport.parseSongCount("1.234 canciones"))
        assertEquals(1234, YouTubeImport.parseSongCount("1,234 songs"))
        assertEquals(500, YouTubeImport.parseSongCount("500+"))
        assertNull(YouTubeImport.parseSongCount("0 canciones"))
        assertNull(YouTubeImport.parseSongCount(""))
        assertNull(YouTubeImport.parseSongCount(null))
    }

    @Test fun knownCloudIdsExtractsSavedYouTubeIds() {
        val json = """{"lists":{"l1":{"yt":"VLPL111","n":"A","ids":[]},"l2":{"yt":"PL222","n":"B","ids":[]}}}"""
        assertEquals(setOf("PL111", "PL222"), YouTubeImport.knownCloudIds(json))
        assertTrue(YouTubeImport.knownCloudIds(null).isEmpty())
        assertTrue(YouTubeImport.knownCloudIds("no json").isEmpty())
    }

    @Test fun firstContinuationIgnoresRelatedShelfOnShortPlaylists() {
        val item = PlaylistItem("PL1", "Corta", null, null, "", null, null, null)
        val dummySong = SongItem(id = "v1", title = "S1", artists = emptyList(), album = null, duration = null, thumbnail = "", explicit = false)
        val shortPage = PlaylistPage(item, listOf(dummySong), songsContinuation = null, continuation = "RELATED_SHELF")
        assertNull(YouTubeImport.firstContinuation(shortPage))

        val explicitPage = PlaylistPage(item, listOf(dummySong), songsContinuation = "NEXT_SONGS", continuation = "RELATED_SHELF")
        assertEquals("NEXT_SONGS", YouTubeImport.firstContinuation(explicitPage))

        val longPage = PlaylistPage(item, List(100) { dummySong.copy(id = "v$it") }, songsContinuation = null, continuation = "NEXT_PAGE")
        assertEquals("NEXT_PAGE", YouTubeImport.firstContinuation(longPage))
    }

    @Test fun spotifyImporterUsesLocalLibraryAndSingleFlightDedup() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefs = testPrefs(scope)
        try {
            // Ya está en los Me gusta de Oto: no debe buscarse en red.
            val localHit = song("yt-local", "Get Lucky", "Daft Punk")
            // Abrir el flujo compartido antes de escribir: si se abre a mitad, se queda con el valor viejo (ver eventually).
            withTimeout(10_000) { prefs.liked.first() }
            prefs.addLikedAll(listOf(localHit))
            prefs.liked.eventually("no se guardó el Me gusta") { it.isNotEmpty() }

            val searches = AtomicInteger(0)
            val importer = Importer(
                prefs = prefs,
                scope = scope,
                searchTrack = { t ->
                    searches.incrementAndGet()
                    delay(40)
                    Result.success(song("yt-${t.title}", t.title, t.artists.firstOrNull().orEmpty()))
                },
            )

            val cached = SourceTrack("Get Lucky", listOf("Daft Punk"), 248_000)
            val shared = SourceTrack("Instant Crush", listOf("Daft Punk"), 337_000)
            val l1 = SourceList("sp:1", "Lista 1", listOf(cached, shared, shared))
            val l2 = SourceList("sp:2", "Lista 2", listOf(shared, cached))

            importer.start(listOf(l1, l2))
            val done = withTimeout(10_000) { importer.state.first { it is ImportState.Done } as ImportState.Done }

            // «Get Lucky» vino de la biblioteca local (0 búsquedas); «Instant Crush» repetida 3 veces = 1 sola búsqueda.
            assertEquals(1, searches.get())
            assertEquals(ImportSource.Spotify, done.source)
            assertTrue(done.missing.isEmpty())
            val saved = prefs.storedPlaylists()
            assertEquals(2, saved.size)
            assertEquals(listOf("yt-local", "yt-Instant Crush"), saved[0].songs.map { it.id })
            assertEquals(listOf("yt-Instant Crush", "yt-local"), saved[1].songs.map { it.id })
        } finally {
            scope.cancel()
        }
    }

    @Test fun youtubeLazyImportFetchesInParallelAndSkipsOtoBackups() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefs = testPrefs(scope)
        try {
            val active = AtomicInteger(0)
            val maxActive = AtomicInteger(0)
            val importer = Importer(
                prefs = prefs,
                scope = scope,
                fetchYouTube = { l, onPage ->
                    val cur = active.incrementAndGet()
                    maxActive.accumulateAndGet(cur, ::maxOf)
                    delay(80)
                    active.decrementAndGet()
                    when (l.pendingYouTubeId) {
                        "OTO_COPY" -> Result.success(YouTubeImport.Fetched(emptyList(), fromOto = true))
                        else -> {
                            val list = listOf(song("s-${l.pendingYouTubeId}-1"), song("s-${l.pendingYouTubeId}-2"))
                            onPage(list.size)
                            Result.success(YouTubeImport.Fetched(list))
                        }
                    }
                },
            )

            val lists = listOf(
                SourceList(YouTubeImport.listId("LM"), "Música que te gusta", emptyList(), liked = true, trackCount = 2, pendingYouTubeId = "LM"),
                SourceList(YouTubeImport.listId("PL1"), "Lista 1", emptyList(), trackCount = 2, pendingYouTubeId = "PL1"),
                SourceList(YouTubeImport.listId("PL2"), "Lista 2", emptyList(), trackCount = 2, pendingYouTubeId = "PL2"),
                SourceList(YouTubeImport.listId("OTO_COPY"), "Copia de Oto", emptyList(), trackCount = 2, pendingYouTubeId = "OTO_COPY"),
            )

            importer.start(lists)
            val done = withTimeout(10_000) { importer.state.first { it is ImportState.Done } as ImportState.Done }

            assertEquals(ImportSource.YouTube, done.source)
            assertTrue("Debe descargar listas en paralelo (máx concurrente=${maxActive.get()})", maxActive.get() >= 2)
            assertEquals(3, done.lists) // LM + PL1 + PL2 (OTO_COPY omitida)
            assertEquals(6, done.songs)
            assertEquals(setOf("s-LM-1", "s-LM-2"), prefs.libraryCopy().liked.map { it.id }.toSet())
            assertEquals(setOf("youtube:PL1", "youtube:PL2"), prefs.storedPlaylists().mapNotNull { it.from }.toSet())
        } finally {
            scope.cancel()
        }
    }
}
