package io.github.iaguito22.oto.desktop.playback

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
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
        val downloads1 = DesktopDownloads(prefs, scope, indexEveryMs = 50) { id, _ ->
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
    private fun stream(id: String, loudnessDb: Double? = null) = io.github.iaguito22.oto.playback.InnerTubeXPlayer.Stream(
        url = "https://example.invalid/$id", headers = emptyMap(), client = "TEST", expiresInSeconds = 3600, requireBoundedRange = false,
        rangeChunkSizeBytes = 0L, useRangeChunks = false, loudnessDb = loudnessDb, contentLength = 128L,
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

    private fun songs(n: Int) = (0 until n).map { Heard("s%04d".format(it), "Tema $it", "Artista", null) }
    private fun ids(songs: List<Heard>) = songs.map { it.id }.toSet()
    private suspend fun DesktopDownloads.untilDone(ids: Set<String>) =
        withTimeout(60_000) { entries.first { map -> ids.all { map[it]?.state == DesktopDownloads.State.Done } } }

    /** Pedir una lista copiaba el mapa entero por canción: 20.000 eran 17 s. Ahora sale toda de una vez, y en su orden. */
    @Test fun aWholeListIsQueuedAtOnceAndInOrder(): Unit = runBlocking {
        val rig = Rig(Files.createTempDirectory("oto-download-bulk").toFile())
        val songs = songs(2_000)
        val asked = CopyOnWriteArrayList<String>()
        val downloads = DesktopDownloads(rig.prefs, rig.scope, silentMs = 60_000) { id, _ -> asked += id; awaitCancellation() }
        val sizes = CopyOnWriteArrayList<Int>()
        try {
            val seen = rig.scope.launch(Dispatchers.Unconfined) { downloads.entries.takeWhile { sizes += it.size; it.size < songs.size }.collect {} }
            downloads.start()
            rig.prefs.addLikedAll(songs)
            val liked = withTimeout(30_000) { rig.prefs.liked.first { it.size == songs.size } }
            rig.prefs.setDownloadList(LIKED_ID, true)
            withTimeout(30_000) { seen.join() }
            assertEquals("se publica una vez, no una por canción", listOf(0, songs.size), sizes.toList())
            assertEquals(liked.map { it.id }, downloads.entries.value.keys.toList())
            withTimeout(30_000) { while (asked.size < 2) delay(10) }
            assertEquals("empieza por las primeras", liked.take(2).map { it.id }.toSet(), asked.toSet())
            assertEquals(2, downloads.entries.value.values.count { it.state == DesktopDownloads.State.Downloading })
            assertEquals(songs.size - 2, downloads.entries.value.values.count { it.state == DesktopDownloads.State.Queued })
        } finally { rig.close(downloads) }
    }

    /** El proceso muere sin avisar antes de pasar lo nuevo al índice, y encima a mitad de un apunte. */
    @Test fun finishedSongsSurviveAKillBeforeTheIndexIsWritten(): Unit = runBlocking {
        val rig = Rig(Files.createTempDirectory("oto-download-kill").toFile())
        val songs = songs(40)
        val dir = File(rig.root, "downloads").apply { mkdirs() }
        songs.forEach { File(dir, "${it.id}.webm").writeBytes(ByteArray(128)) }
        val downloads = DesktopDownloads(rig.prefs, rig.scope) { id, _ -> Result.success(stream(id, loudnessDb = -6.5)) }
        val killed = Files.createTempDirectory("oto-download-killed").toFile()
        var rig2: Rig? = null
        var again: DesktopDownloads? = null
        try {
            downloads.start()
            songs.forEach { rig.prefs.setDownloadSong(it, true) }
            downloads.untilDone(ids(songs))
            assertFalse("el índice entero no se reescribe con cada canción", File(dir, "index.json").exists())
            dir.copyRecursively(File(killed, "downloads"))
            File(killed, "downloads/index.nuevas").appendText("\n{\"id\":\"s9999\",\"title\":\"a med")

            val asked = CopyOnWriteArrayList<String>()
            val r = Rig(killed).also { rig2 = it }
            val extra = Heard("nueva", "Nueva", "Artista", null)
            File(killed, "downloads/nueva.webm").writeBytes(ByteArray(128))
            (songs + extra).forEach { r.prefs.setDownloadSong(it, true) }
            val d = DesktopDownloads(r.prefs, r.scope, indexEveryMs = 300) { id, _ -> asked += id; Result.success(stream(id)) }.also { again = it }
            d.start()
            d.untilDone(ids(songs) + extra.id)
            assertEquals("las acabadas no se vuelven a pedir a YouTube", listOf(extra.id), asked.toList())
            assertEquals(-6.5, d.loudness("s0000")!!, 1e-6)
            assertEquals("opus", d.quality("s0039")?.codec)

            // Y todo acaba en el índice de siempre, que es lo que lee una versión anterior.
            val fresh = File(killed, "downloads/index.nuevas")
            val index = File(killed, "downloads/index.json")
            fun indexed() = org.json.JSONArray(index.readText()).let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") }.toSet() }
            withTimeout(30_000) { while (!index.exists() || fresh.exists()) delay(20) }
            assertEquals(ids(songs) + extra.id, indexed())
        } finally {
            again?.let { rig2?.close(it) }
            rig.close(downloads)
            killed.deleteRecursively()
        }
    }

    @Test fun aSongFinishedAfterACutLineIsNotLost(): Unit = runBlocking {
        val root = Files.createTempDirectory("oto-download-cut").toFile()
        val dir = File(root, "downloads").apply { mkdirs() }
        listOf("a", "b").forEach { File(dir, "$it.webm").writeBytes(ByteArray(128)) }
        File(dir, "index.json").writeText("""[{"id":"a","title":"Vieja","artist":"X","artwork":"","file":"a.webm","quality":"","itag":251}]""")
        File(dir, "index.nuevas").writeText("\n{\"id\":\"c\",\"ti\n{\"id\":\"b\",\"title\":\"Nueva\",\"artist\":\"X\",\"file\":\"b.webm\"}")
        val rig = Rig(root)
        listOf("a", "b").forEach { rig.prefs.setDownloadSong(Heard(it, it, "X", null), true) }
        val downloads = DesktopDownloads(rig.prefs, rig.scope) { _, _ -> Result.failure(java.io.IOException()) }
        try {
            downloads.start()
            assertEquals(setOf("a", "b"), downloads.untilDone(setOf("a", "b")).keys)
        } finally { rig.close(downloads) }
    }

    @Test fun droppingAListRemovesItsFilesAndKeepsTheRest(): Unit = runBlocking {
        val rig = Rig(Files.createTempDirectory("oto-download-drop").toFile())
        val songs = songs(600)
        val dir = File(rig.root, "downloads").apply { mkdirs() }
        songs.forEach { File(dir, "${it.id}.webm").writeBytes(ByteArray(128)) }
        File(dir, "index.json").writeText(songs.joinToString(",", "[", "]") { """{"id":"${it.id}","title":"${it.title}","artist":"X","file":"${it.id}.webm"}""" })
        val keep = songs.first()
        rig.prefs.setDownloadSong(keep, true)
        rig.prefs.addLikedAll(songs)
        withTimeout(30_000) { rig.prefs.liked.first { it.size == songs.size } }
        rig.prefs.setDownloadList(LIKED_ID, true)
        val downloads = DesktopDownloads(rig.prefs, rig.scope) { _, _ -> Result.failure(java.io.IOException()) }
        try {
            downloads.start()
            downloads.untilDone(ids(songs))
            rig.prefs.setDownloadList(LIKED_ID, false)
            withTimeout(30_000) { downloads.entries.first { it.keys == setOf(keep.id) } }
            assertEquals(listOf("${keep.id}.webm"), dir.list().orEmpty().filter { it.endsWith(".webm") })
            // Sin abrirlo mientras se espera: en Windows, leerlo choca con el cambio de archivo.
            val index = File(dir, "index.json")
            withTimeout(30_000) { while (index.length() > 300) delay(20) }
            assertEquals(keep.id, org.json.JSONArray(index.readText()).let { it.getJSONObject(it.length() - 1).getString("id") })
            assertNotNull(downloads.localFile(keep.id))
        } finally { rig.close(downloads) }
    }

    private fun indexOf(songs: List<Heard>) =
        songs.joinToString(",", "[", "]") { """{"id":"${it.id}","title":"${it.title}","artist":"X","file":"${it.id}.webm","loudnessDb":-6.5}""" }
    private fun indexed(file: File) = org.json.JSONArray(file.readText()).let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") }.toSet() }

    /** Ni se lee ni se puede cambiar (aquí, una carpeta en su sitio): no se pierde nada ni se escribe encima uno más corto. */
    @Test fun anIndexThatCannotBeReadIsNotReplacedByAShorterOne(): Unit = runBlocking {
        val rig = Rig(Files.createTempDirectory("oto-download-locked").toFile())
        val songs = songs(6)
        val dir = File(rig.root, "downloads").apply { mkdirs() }
        songs.forEach { File(dir, "${it.id}.webm").writeBytes(ByteArray(128)) }
        val index = File(dir, "index.json").apply { mkdirs() }
        File(index, "ocupado").writeText("x")
        File(dir, "index.nuevas").writeText("\n" + org.json.JSONArray(indexOf(songs.takeLast(1))).getJSONObject(0))
        songs.forEach { rig.prefs.setDownloadSong(it, true) }
        val downloads = DesktopDownloads(rig.prefs, rig.scope, silentMs = 60_000, indexEveryMs = 50) { _, _ -> awaitCancellation() }
        try {
            downloads.start()
            withTimeout(30_000) { downloads.entries.first { it.size == songs.size } }
            assertEquals("lo apuntado sí se sabe", setOf(songs.last().id), downloads.entries.value.values.filter { it.state == DesktopDownloads.State.Done }.map { it.id }.toSet())
            delay(500)
            assertTrue("el apunte sigue", File(dir, "index.nuevas").length() > 0)
            assertTrue("no se ha tocado", File(index, "ocupado").exists())
            index.deleteRecursively()
            File(dir, "listo").writeText(indexOf(songs.dropLast(1)))
            File(dir, "listo").renameTo(index)
            downloads.untilDone(ids(songs))
            assertEquals(-6.5, downloads.loudness("s0000")!!, 1e-6)
            withTimeout(30_000) { while (File(dir, "index.nuevas").exists()) delay(20) }
            assertEquals(ids(songs), indexed(index))
        } finally { rig.close(downloads) }
    }

    /** En Windows un archivo abierto por otro programa no se deja sustituir: se insiste, y mientras valen los apuntes. */
    @Test fun aBusyIndexIsReplacedWhenItIsReleased(): Unit = runBlocking {
        org.junit.Assume.assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val rig = Rig(Files.createTempDirectory("oto-download-busy").toFile())
        val songs = songs(4)
        val dir = File(rig.root, "downloads").apply { mkdirs() }
        songs.forEach { File(dir, "${it.id}.webm").writeBytes(ByteArray(128)) }
        val index = File(dir, "index.json").apply { writeText(indexOf(songs.take(2))) }
        songs.forEach { rig.prefs.setDownloadSong(it, true) }
        val downloads = DesktopDownloads(rig.prefs, rig.scope, indexEveryMs = 50) { id, _ -> Result.success(stream(id)) }
        try {
            java.io.RandomAccessFile(index, "r").use {
                downloads.start()
                downloads.untilDone(ids(songs))
                delay(500)
                assertEquals(songs.takeLast(2).map { it.id }.toSet(), File(dir, "index.nuevas").readLines().filter { it.isNotBlank() }.map { org.json.JSONObject(it).getString("id") }.toSet())
                assertEquals(ids(songs.take(2)), indexed(index))
            }
            withTimeout(30_000) { while (File(dir, "index.nuevas").exists()) delay(20) }
            assertEquals(ids(songs), indexed(index))
        } finally { rig.close(downloads) }
    }

    /** Lo que dejaba un corte con la 2.5.0, que escribía el índice en el sitio. */
    @Test fun aTruncatedIndexKeepsEverySongBeforeTheCut(): Unit = runBlocking {
        val rig = Rig(Files.createTempDirectory("oto-download-truncated").toFile())
        val songs = songs(5)
        val dir = File(rig.root, "downloads").apply { mkdirs() }
        songs.forEach { File(dir, "${it.id}.webm").writeBytes(ByteArray(128)) }
        val cut = indexOf(songs).let { it.substring(0, it.lastIndexOf("artist")) }
        File(dir, "index.json").writeText(cut)
        songs.forEach { rig.prefs.setDownloadSong(it, true) }
        val asked = CopyOnWriteArrayList<String>()
        val downloads = DesktopDownloads(rig.prefs, rig.scope) { id, _ -> asked += id; Result.success(stream(id)) }
        try {
            downloads.start()
            downloads.untilDone(ids(songs))
            assertEquals(listOf(songs.last().id), asked.toList())
            assertEquals("el original queda aparte", cut, File(dir, "index.roto.json").readText())
        } finally { rig.close(downloads) }
    }

    /** Quitar con el índice guardándose sin parar y cerrar en ese momento: ni reaparecen ni dejan archivos. */
    @Test fun removingWhileTheIndexIsSavedAndClosingLeavesNothingBehind(): Unit = runBlocking {
        val root = Files.createTempDirectory("oto-download-race").toFile()
        val songs = songs(400)
        val keep = songs.filterIndexed { i, _ -> i % 2 == 0 }
        val dir = File(root, "downloads").apply { mkdirs() }
        songs.forEach { File(dir, "${it.id}.webm").writeBytes(ByteArray(128)) }
        val rig = Rig(root)
        rig.prefs.addLikedAll(songs)
        withTimeout(30_000) { rig.prefs.liked.first { it.size == songs.size } }
        rig.prefs.setDownloadList(LIKED_ID, true)
        keep.forEach { rig.prefs.setDownloadSong(it, true) }
        val first = DesktopDownloads(rig.prefs, rig.scope, indexEveryMs = 1) { id, _ -> delay(1); Result.success(stream(id)) }
        first.start()
        withTimeout(30_000) { first.entries.first { map -> map.values.count { it.state == DesktopDownloads.State.Done } >= 100 } }
        rig.prefs.setDownloadList(LIKED_ID, false)
        // En cuanto empiezan a irse, se cierra: el borrado se queda por donde vaya.
        withTimeout(30_000) { first.entries.first { it.size < songs.size } }
        first.stop()
        rig.scope.coroutineContext[Job]!!.cancelAndJoin()
        // Y restos de una bajada cortada que nadie quiere ya.
        File(dir, "vieja.part").writeBytes(ByteArray(10))
        File(dir, "vieja.m4a").writeBytes(ByteArray(10))

        val again = Rig(root)
        val second = DesktopDownloads(again.prefs, again.scope, indexEveryMs = 50) { id, _ -> Result.success(stream(id)) }
        try {
            second.start()
            second.untilDone(ids(keep))
            assertEquals("ninguna quitada reaparece", ids(keep), second.entries.value.keys)
            val files = keep.map { "${it.id}.webm" }.toSet()
            fun left() = dir.list().orEmpty().filter { !it.startsWith("index") && it != "art" }.toSet()
            withTimeoutOrNull(30_000) { while (left() != files) delay(20) }
            assertEquals(files, left())
        } finally { again.close(second) }
    }

    @Test fun aFailedSongGoesBackToTheQueueWithRetry(): Unit = runBlocking {
        val rig = Rig(Files.createTempDirectory("oto-download-failed").toFile())
        var online = false
        val downloads = DesktopDownloads(rig.prefs, rig.scope) { id, _ -> if (online) Result.success(stream(id)) else Result.failure(java.io.IOException("no")) }
        try {
            File(rig.root, "downloads").mkdirs()
            File(rig.root, "downloads/s0000.webm").writeBytes(ByteArray(128))
            downloads.start()
            rig.prefs.setDownloadSong(songs(1).single(), true)
            withTimeout(60_000) { downloads.entries.first { it["s0000"]?.state == DesktopDownloads.State.Failed } }
            online = true
            downloads.retry("s0000")
            downloads.untilDone(setOf("s0000"))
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
