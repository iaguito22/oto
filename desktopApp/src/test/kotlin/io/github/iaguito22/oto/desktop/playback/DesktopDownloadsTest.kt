package io.github.iaguito22.oto.desktop.playback

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList

class DesktopDownloadsTest {
    /** Los lectores que abren [Prefs] y las descargas arrancan antes de escribir: uno que empieza a mitad de una escritura no se entera de ella (pendientes.md). */
    private suspend fun settle(prefs: Prefs) = withTimeout(10_000) {
        prefs.downloadSongs.first(); prefs.liked.first(); prefs.playlists.first(); prefs.downloadLists.first()
    }

    @Test fun removingActiveDownloadCancelsWorkBeforeDeletingWindowsFiles(): Unit = runBlocking {
        val root = Files.createTempDirectory("oto-download-cancel").toFile()
        OtoDirs.init(root, File(root, "cache"))
        val errors = CopyOnWriteArrayList<Throwable>()
        // Dispatchers.Default a propósito: Prefs calcula `liked` y `playlists` en su propio ámbito de Default y la
        // sincronización espera a que emitan, así que un dispatcher propio no aísla la prueba (con Default saturado
        // fallaba igual, con `entradas={}`, que es lo que se vio en la CI de Linux el 28/11).
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> errors += error })
        val prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "prefs.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "lists.preferences_pb") }),
        )
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val part = File(root, "downloads/test.part")
        val downloads = DesktopDownloads(prefs, scope) { _, _ ->
            part.writeText("parcial")
            started.complete(Unit)
            try { awaitCancellation() } finally { cancelled.complete(Unit) }
        }
        try {
            downloads.start()
            settle(prefs)
            val song = Heard("test", "Prueba", "Codex", null)
            prefs.setDownloadSong(song, true)
            // Márgenes amplios: en la CI o con otra compilación a la vez, 5 s no llegaban (no es una prueba de velocidad).
            val begun = withTimeoutOrNull(30_000) { started.await() }
            if (begun == null) fail("la descarga no empezó; entradas=${downloads.entries.value}; errores=${errors.joinToString { it.stackTraceToString() }}; ${diagnose(prefs)}")
            prefs.setDownloadSong(song, false)
            assertNotNull("no se canceló la descarga en curso", withTimeoutOrNull(30_000) { cancelled.await() })
            assertNotNull("la entrada siguió en la lista: ${downloads.entries.value}", withTimeoutOrNull(30_000) { downloads.entries.first { "test" !in it } })
            assertFalse("el .part sigue en disco tras quitar la descarga", part.exists())
            assertNull("sigue contando como descargada", downloads.localFile("test"))
            assertTrue("errores en las corrutinas: $errors", errors.isEmpty())
        } finally {
            downloads.stop()
            scope.coroutineContext[Job]!!.cancelAndJoin()
            root.deleteRecursively()
        }
    }

    @Test fun persistsLoudnessDbInDownloadsIndexAcrossRestart(): Unit = runBlocking {
        val root = Files.createTempDirectory("oto-download-loudness").toFile()
        OtoDirs.init(root, File(root, "cache"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "prefs.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "lists.preferences_pb") }),
        )
        val dlDir = File(root, "downloads").apply { mkdirs() }
        File(dlDir, "song1.webm").writeBytes(ByteArray(128))
        val downloads1 = DesktopDownloads(prefs, scope) { id, _ ->
            Result.success(
                io.github.iaguito22.oto.playback.InnerTubeXPlayer.Stream(
                    url = "https://example.invalid/$id",
                    headers = emptyMap(),
                    client = "TEST",
                    expiresInSeconds = 3600,
                    requireBoundedRange = false,
                    rangeChunkSizeBytes = 0L,
                    useRangeChunks = false,
                    loudnessDb = -6.5,
                    contentLength = 128L,
                    quality = io.github.iaguito22.oto.playback.Quality("opus", 128_000, 48_000),
                    itag = 251,
                    tracking = null,
                ),
            )
        }
        try {
            downloads1.start()
            settle(prefs)
            val song = Heard("song1", "Tema", "Artista", null)
            prefs.setDownloadSong(song, true)
            withTimeout(15_000) {
                downloads1.entries.first { it["song1"]?.state == DesktopDownloads.State.Done }
            }
            assertEquals(-6.5, downloads1.loudness("song1")!!, 1e-6)
            // «Hecha» se anuncia antes de guardar el índice, que es lo que lee la siguiente.
            withTimeout(15_000) { while (runCatching { org.json.JSONArray(File(dlDir, "index.json").readText()).length() }.getOrNull() != 1) kotlinx.coroutines.delay(10) }
        } finally {
            downloads1.stop()
        }

        val downloads2 = DesktopDownloads(prefs, scope)
        try {
            downloads2.start()
            withTimeout(15_000) {
                downloads2.entries.first { it["song1"]?.state == DesktopDownloads.State.Done }
            }
            assertEquals(-6.5, downloads2.loudness("song1")!!, 1e-6)
        } finally {
            downloads2.stop()
            scope.coroutineContext[Job]!!.cancelAndJoin()
            root.deleteRecursively()
        }
    }

    private class Rig(val root: File) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        init { OtoDirs.init(root, File(root, "cache")) }
        val prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "prefs.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "lists.preferences_pb") }),
        )
        suspend fun close(d: DesktopDownloads) { d.stop(); scope.coroutineContext[Job]!!.cancelAndJoin(); root.deleteRecursively() }
    }
    private fun stream(id: String) = io.github.iaguito22.oto.playback.InnerTubeXPlayer.Stream(
        url = "https://example.invalid/$id", headers = emptyMap(), client = "TEST", expiresInSeconds = 3600, requireBoundedRange = false,
        rangeChunkSizeBytes = 0L, useRangeChunks = false, loudnessDb = null, contentLength = 128L,
        quality = io.github.iaguito22.oto.playback.Quality("opus", 128_000, 48_000), itag = 251, tracking = null,
    )

    /** Antes el motivo solo salía tras seis intentos (unos 15 s en «0 %»), y en inglés. */
    @Test fun offlineIsExplainedFromTheFirstAttemptWhileItKeepsTrying(): Unit = runBlocking {
        val rig = Rig(Files.createTempDirectory("oto-download-offline").toFile())
        var online = false
        val downloads = DesktopDownloads(rig.prefs, rig.scope) { id, _ ->
            if (online) Result.success(stream(id)) else Result.failure(java.net.ConnectException("Failed to connect to /127.0.0.1:9"))
        }
        try {
            File(rig.root, "downloads").mkdirs()
            downloads.start()
            settle(rig.prefs)
            rig.prefs.setDownloadSong(Heard("song1", "Tema", "Artista", null), true)
            val stuck = withTimeout(8_000) { downloads.entries.first { it["song1"]?.error != null } }.getValue("song1")
            assertEquals(LoadProblem.Offline, stuck.error)
            assertEquals("sigue probando", DesktopDownloads.State.Downloading, stuck.state)
            online = true
            File(rig.root, "downloads/song1.webm").writeBytes(ByteArray(128))
            downloads.retry("song1")
            val done = withTimeout(30_000) { downloads.entries.first { it["song1"]?.state == DesktopDownloads.State.Done } }.getValue("song1")
            assertNull(done.error)
        } finally { rig.close(downloads) }
    }

    /** Visto en la app sin red: la librería no contestaba ni con un error y la fila seguía en «0 %» sin explicarse. */
    @Test fun aSilentYouTubeIsExplainedAndThenCut(): Unit = runBlocking {
        val rig = Rig(Files.createTempDirectory("oto-download-silent").toFile())
        val downloads = DesktopDownloads(rig.prefs, rig.scope, silentMs = 100) { _, _ -> kotlinx.coroutines.awaitCancellation() }
        try {
            downloads.start()
            settle(rig.prefs)
            rig.prefs.setDownloadSong(Heard("song1", "Tema", "Artista", null), true)
            val first = withTimeout(8_000) { downloads.entries.first { it["song1"]?.error != null } }.getValue("song1")
            assertEquals("YouTube no contesta", first.error?.title)
            withTimeout(8_000) { downloads.entries.first { it["song1"]?.error == LoadProblem.Offline } }
        } finally { rig.close(downloads) }
    }

    /** Las descargas de antes no tienen carátula en disco: la consiguen al arrancar, y se va con la descarga. */
    @Test fun existingDownloadsGetTheirCoverAndLoseItWithTheSong(): Unit = runBlocking {
        val rig = Rig(Files.createTempDirectory("oto-download-cover").toFile())
        val url = "https://lh3.googleusercontent.com/abc=w544-h544-l90-rj"
        val dir = File(rig.root, "downloads").apply { mkdirs() }
        File(dir, "song1.webm").writeBytes(ByteArray(128))
        File(dir, "index.json").writeText("""[{"id":"song1","title":"Tema","artist":"Artista","artwork":"$url","file":"song1.webm"}]""")
        val song = Heard("song1", "Tema", "Artista", url)
        rig.prefs.setDownloadSong(song, true)
        val downloads = DesktopDownloads(rig.prefs, rig.scope, fetchCover = { SavedArtworkTest.png(64, 64) }) { _, _ -> Result.failure(java.io.IOException()) }
        suspend fun until(what: String, ok: () -> Boolean) = withTimeoutOrNull(30_000) { while (!ok()) delay(20) } ?: fail(what)
        try {
            downloads.start()
            until("no se guardó la carátula") { downloads.covers.file(url) != null }
            rig.prefs.setDownloadSong(song, false)
            until("la carátula sigue en disco") { File(dir, "art").list().orEmpty().isEmpty() }
        } finally { rig.close(downloads) }
    }

    /** Si vuelve a fallar el arranque: qué quedó en Prefs y si los hilos compartidos de corrutinas respondían. */
    private suspend fun diagnose(prefs: Prefs): String {
        suspend fun probe(block: suspend () -> Unit): String {
            val t0 = System.nanoTime()
            val ok = withTimeoutOrNull(1_000) { block() } != null
            return if (ok) "${(System.nanoTime() - t0) / 1_000_000} ms" else "SIN RESPUESTA en 1 s"
        }
        // Primero los hilos: las sondas de abajo tardan y lo que bloqueaba puede soltarse mientras.
        val busy = Thread.getAllStackTraces()
            .filter { (t, _) -> t.name.startsWith("DefaultDispatcher") || t.name.contains("DefaultExecutor") }
            .filter { (t, st) -> t.state == Thread.State.RUNNABLE || st.none { it.methodName.startsWith("park") } }
            .entries.joinToString("\n") { (t, st) -> "${t.name} ${t.state}\n  " + st.take(12).joinToString("\n  ") }
        val songs = withTimeoutOrNull(1_000) { prefs.downloadSongs.first().map { it.id } }
        val lists = withTimeoutOrNull(1_000) { prefs.playlists.first().size }
        val liked = withTimeoutOrNull(1_000) { prefs.liked.first().size }
        val default = probe { withContext(Dispatchers.Default) { } }
        val delayed = probe { withContext(Dispatchers.Default) { delay(10) } }
        return "prefs: canciones=$songs listas=$lists megusta=$liked; Default=$default; Default+delay=$delayed; hilos ocupados:\n$busy"
    }
}
