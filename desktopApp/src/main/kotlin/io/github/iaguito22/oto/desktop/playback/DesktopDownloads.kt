package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.ExplainedException
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LoadProblem
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.playback.InnerTubeXPlayer
import io.github.iaguito22.oto.playback.Quality
import io.github.iaguito22.oto.playback.Tier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitOption
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

/** El id con el que suena «todo lo descargado» (y se vuelve a abrir desde lo que suena). */
const val DOWNLOADS_ID = "downloads"

/**
 * Descargas reales de escritorio: lo mismo que `Downloads.kt` en el móvil, pero con archivos propios.
 *
 * - Carpeta aparte: `OtoDirs.filesDir/downloads` (nunca la caché de reproducción, que se recorta sola).
 * - Se mantiene igual a lo pedido en `Prefs`: listas enteras (también «Me gusta», con lo que añadas después) y
 *   canciones sueltas. Lo que quites de Prefs se borra del disco.
 * - Descarga en alta, por trozos de 1 MB, con reanudación (`.part`) y hasta [RETRIES] intentos por canción.
 * - Sus carátulas van en `downloads/art` ([SavedArtwork]): se piden al acabar cada canción, y las que falten, cuando haya red.
 * - Si algo falla, el motivo queda en [Entry.error] desde el primer intento aunque se siga probando.
 * - Índice `index.json` para saber qué hay y con qué calidad sin volver a preguntar a YouTube. Reescribirlo entero por
 *   canción sale caro con miles: cada una acabada se apunta al final de `index.nuevas` y pasa al índice cada [indexEveryMs].
 */
class DesktopDownloads(
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    fetchCover: suspend (String) -> ByteArray? = { null },
    /** Cada cuánto se mira si YouTube sigue sin contestar: a la primera se dice, y a la [SILENT_ROUNDS] se corta. */
    private val silentMs: Long = 8_000L,
    private val indexEveryMs: Long = 30_000L,
    private val resolve: suspend (String, Tier) -> Result<InnerTubeXPlayer.Stream> = InnerTubeXPlayer::resolve,
) {
    enum class State { Queued, Downloading, Done, Failed }

    data class Entry(
        val id: String,
        val title: String,
        val artist: String,
        val artwork: String?,
        val file: String,
        val quality: String? = null,
        val itag: Int = 0,
        val bytes: Long = 0L,
        val loudnessDb: Double? = null,
        val state: State = State.Queued,
        val progress: Float = 0f,
        /** Por qué no baja. Sigue puesto mientras se reintenta solo, hasta que entra algún dato. */
        val error: LoadProblem? = null,
    )

    private val dir = File(OtoDirs.filesDir, "downloads")
    private val indexFile = File(dir, "index.json")
    /** Una canción acabada por línea, todavía sin pasar a [indexFile]: si el proceso muere, no se pierde ninguna. */
    private val freshFile = File(dir, "index.nuevas")
    private val indexLock = Mutex()
    /** El índice está, pero no se dejó leer (otro programa lo tenía abierto): hasta conseguirlo no se escribe encima. */
    @Volatile private var indexUnread = false
    val covers = SavedArtwork(File(dir, "art"), fetchCover)

    private val _entries = MutableStateFlow<Map<String, Entry>>(emptyMap())
    /** Lo descargado y lo que se está bajando, por id de canción. */
    val entries: StateFlow<Map<String, Entry>> = _entries.asStateFlow()

    internal val mp3Export = Mp3ExportTask(scope) { entry, directory ->
        val source = localFile(entry.id) ?: error("Descarga no disponible")
        Mp3Export.export(source, directory, entry.artist, entry.title)
    }

    private val _wanted = MutableStateFlow<Map<String, Heard>>(emptyMap())
    private val queue = Channel<String>(Channel.UNLIMITED)
    private var started = false
    private var syncJob: Job? = null
    private var retryJob: Job? = null
    private var coverJob: Job? = null
    private var indexJob: Job? = null
    /** Hay algo que pasar al índice. */
    private val indexDirty = Channel<Unit>(Channel.CONFLATED)
    /** Cambió lo descargado: repasar sus carátulas. */
    private val coverCheck = Channel<Unit>(Channel.CONFLATED)
    /** «Reintentar» en una canción que está esperando para el siguiente intento. */
    private val hurry = MutableSharedFlow<String>(extraBufferCapacity = 16)
    private val workers = mutableListOf<Job>()
    private val active = ConcurrentHashMap<String, Job>()

    fun start() {
        if (started) return
        started = true
        val indexLoaded = CompletableDeferred<Unit>()
        scope.launch(Dispatchers.IO) {
            try {
                dir.mkdirs()
                loadIndex()
            } finally {
                indexLoaded.complete(Unit)
            }
        }

        repeat(PARALLEL) {
            workers += scope.launch(Dispatchers.IO) {
                indexLoaded.await()
                for (id in queue) {
                    val heard = _wanted.value[id] ?: continue
                    if (_entries.value[id]?.state == State.Done && localFile(id) != null) continue
                    coroutineScope {
                        val task = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                            if (id in _wanted.value) download(id, heard)
                        }
                        active[id] = task
                        try { task.start(); task.join() } finally { active.remove(id, task) }
                    }
                }
            }
        }

        syncJob = scope.launch {
            indexLoaded.await()
            var swept = false
            combine(
                prefs.downloadLists,
                prefs.downloadSongs,
                prefs.playlists,
                prefs.liked,
            ) { lists, songs, all, liked ->
                val wanted = LinkedHashMap<String, Heard>()
                songs.forEach { wanted[it.id] = it }
                lists.forEach { listId ->
                    val items = if (listId == LIKED_ID) liked else all.firstOrNull { it.id == listId }?.songs.orEmpty()
                    items.forEach { wanted.putIfAbsent(it.id, it) }
                }
                wanted
            }
                .debounce(SYNC_DEBOUNCE_MS)
                .collect { wanted ->
                    _wanted.value = wanted
                    sync(wanted)
                    if (!swept) { swept = true; sweep(wanted.keys) }
                }
        }

        // Lo que falló (sin red un rato, por ejemplo) se reintenta solo.
        retryJob = scope.launch {
            while (isActive) {
                delay(RETRY_EVERY_MS)
                val wanted = _wanted.value
                enqueue(_entries.value.values.filter { it.state == State.Failed }.mapNotNull { wanted[it.id] })
            }
        }

        indexJob = scope.launch(Dispatchers.IO) {
            indexLoaded.await()
            for (change in indexDirty) {
                delay(indexEveryMs)
                if (!saveIndex()) indexDirty.trySend(Unit) // Ocupado o sin sitio: se insiste; mientras, manda `index.nuevas`.
            }
        }

        coverJob = scope.launch(Dispatchers.IO) {
            coverCheck.receive() // La primera, cuando ya se sabe lo que hay y lo que se quiere.
            while (isActive) {
                val urls = _entries.value.values.filter { it.state == State.Done }.mapNotNull { _wanted.value[it.id]?.artwork ?: it.artwork }
                val complete = runCatching { covers.keep(urls) }.getOrElse { if (it is CancellationException) throw it; true }
                if (complete) coverCheck.receive() else withTimeoutOrNull(RETRY_EVERY_MS) { coverCheck.receive() }
            }
        }
    }

    fun stop() {
        mp3Export.cancel()
        syncJob?.cancel()
        syncJob = null
        retryJob?.cancel()
        retryJob = null
        coverJob?.cancel()
        coverJob = null
        indexJob?.cancel()
        indexJob = null
        workers.forEach { it.cancel() }
        workers.clear()
        active.values.forEach { it.cancel() }
        active.clear()
        while (queue.tryReceive().isSuccess) { /* No conservar trabajos de la ejecución anterior. */ }
        _entries.update { it.filterValues { entry -> entry.state == State.Done } }
        started = false
    }

    private suspend fun sync(wanted: Map<String, Heard>) {
        val drop = _entries.value.keys - wanted.keys
        if (drop.isNotEmpty()) remove(drop)
        val now = _entries.value
        val sizes = if (now.isEmpty()) emptyMap() else fileSizes()
        enqueue(wanted.values.filter { heard ->
            val entry = now[heard.id]
            when (entry?.state) {
                null, State.Failed -> true
                // Solo se pregunta por el archivo suelto si el listado no lo trae.
                State.Done -> (sizes[entry.file] ?: 0L) <= 0L && localFile(heard.id) == null
                else -> false
            }
        })
        coverCheck.trySend(Unit)
    }

    /** A la cola, en este orden. El mapa se copia una vez por tanda, no por canción. */
    private fun enqueue(songs: List<Heard>) {
        if (songs.isEmpty()) return
        val added = ArrayList<String>(songs.size)
        _entries.update { map ->
            added.clear()
            val next = LinkedHashMap(map)
            for (heard in songs) {
                val current = next[heard.id]
                if (current != null && (current.state == State.Queued || current.state == State.Downloading)) continue
                next[heard.id] = Entry(
                    id = heard.id,
                    title = heard.title,
                    artist = heard.artist,
                    artwork = heard.artwork,
                    file = current?.file.orEmpty(),
                    state = State.Queued,
                    error = current?.error,
                )
                added += heard.id
            }
            next
        }
        added.forEach { queue.trySend(it) }
    }

    fun retry(id: String) {
        update(id) { it.copy(error = null) }
        if (_entries.value[id]?.state == State.Failed) _wanted.value[id]?.let { enqueue(listOf(it)) }
        else hurry.tryEmit(id)
    }

    private suspend fun download(id: String, heard: Heard) {
        val before = _entries.value[id]
        update(id) {
            it.copy(
                title = heard.title,
                artist = heard.artist,
                artwork = heard.artwork,
                state = State.Downloading,
                progress = 0f,
            )
        }

        var attempt = 0
        while (currentCoroutineContext().isActive) {
            attempt++
            try {
                val stream = askStream(id)
                val ext = if (
                    stream.quality.codec.contains("opus", ignoreCase = true) ||
                    stream.quality.codec.contains("webm", ignoreCase = true)
                ) "webm" else "m4a"
                val finalFile = File(dir, "$id.$ext")
                val part = File(dir, "$id.part")

                // Si el formato cambió desde la última vez, lo a medias ya no sirve.
                if (before != null && before.itag != 0 && before.itag != stream.itag) {
                    part.delete()
                    finalFile.delete()
                }
                if (finalFile.exists() && finalFile.length() > 0L) {
                    markDone(id, finalFile, stream.quality, stream.itag, stream.loudnessDb)
                    return
                }

                var lastPct = -1
                var lastEmitNs = 0L
                val bytes = downloadChunked(stream.url, stream.headers, stream.contentLength, part) { done, total ->
                    val pct = if (total > 0L) ((done * 100L) / total).toInt() else 0
                    val nowNs = System.nanoTime()
                    if (pct != lastPct && (pct >= 100 || pct == 0 || nowNs - lastEmitNs >= 250_000_000L)) {
                        lastPct = pct
                        lastEmitNs = nowNs
                        update(id) { it.copy(progress = (pct / 100f).coerceIn(0f, 1f), bytes = done, error = null) }
                    }
                }
                if (bytes <= 0L) throw IllegalStateException("La descarga quedó vacía")

                finalFile.delete()
                if (!part.renameTo(finalFile)) {
                    part.copyTo(finalFile, overwrite = true)
                    part.delete()
                }
                markDone(id, finalFile, stream.quality, stream.itag, stream.loudnessDb)
                return
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                val full = dir.usableSpace < MIN_FREE_BYTES
                val problem = LoadProblem.of(if (full) ExplainedException("No queda espacio en el disco", retry = true, cause = t) else t)
                // Al registro solo cuando cambia: sin red se vuelve a probar cada minuto.
                if (_entries.value[id]?.error != problem) LoadProblem.noted("Descarga", t)
                update(id) { it.copy(error = problem) }
                if (attempt >= RETRIES) {
                    update(id) { it.copy(state = State.Failed) }
                    indexDirty.trySend(Unit)
                    return
                }
                withTimeoutOrNull(1_000L * attempt) { hurry.first { it == id } }
            }
        }
    }

    /** Sin red, `resolve` tarda unos 30 s en rendirse: se avisa antes, para que la descarga no se quede muda en «0 %». */
    private suspend fun askStream(id: String): InnerTubeXPlayer.Stream = coroutineScope {
        val ask = async { resolve(id, Tier.High) }
        repeat(SILENT_ROUNDS) {
            withTimeoutOrNull(silentMs) { ask.await() }?.let { return@coroutineScope it.getOrThrow() }
            update(id) { if (it.error == null) it.copy(error = SILENT) else it }
        }
        ask.cancel()
        throw IOException("YouTube no contesta")
    }

    private suspend fun markDone(id: String, file: File, quality: Quality, itag: Int, loudnessDb: Double?) {
        // Con el candado del índice: lo que sale como descargado ya está apuntado en disco, y nadie borra el apunte antes de tiempo.
        // Sin cancelación a medias: el archivo ya está entero en la carpeta y quien la quite tiene que saberlo.
        withContext(NonCancellable) { indexLock.withLock {
            val entry = _entries.value[id] ?: return@withLock
            val done = entry.copy(
                file = file.name,
                quality = quality.encode(),
                itag = itag,
                bytes = file.length(),
                loudnessDb = loudnessDb?.takeIf { it.isFinite() } ?: entry.loudnessDb,
                state = State.Done,
                progress = 1f,
                error = null,
            )
            // El salto de línea va delante: si un corte dejó la última a medias, no estropea la siguiente.
            runCatching { freshFile.appendText("\n" + toJson(done)) }.onFailure { Timber.w(it, "No se pudo apuntar una descarga") }
            update(id) { done }
        } }
        indexDirty.trySend(Unit)
        coverCheck.trySend(Unit)
    }

    private fun update(id: String, block: (Entry) -> Entry) {
        _entries.update { map -> map[id]?.let { map + (id to block(it)) } ?: map }
    }

    fun localFile(id: String): File? {
        val entry = _entries.value[id] ?: return null
        if (entry.state != State.Done || entry.file.isEmpty()) return null
        val file = File(dir, entry.file)
        return file.takeIf { it.exists() && it.length() > 0L }
    }

    fun quality(id: String): Quality? = _entries.value[id]?.quality?.let(Quality::decode)

    fun loudness(id: String): Double? = _entries.value[id]?.loudnessDb?.takeIf { it.isFinite() }

    private suspend fun remove(ids: Set<String>) = withContext(Dispatchers.IO) {
        ids.forEach { active.remove(it)?.cancelAndJoin() }
        // Por tandas: en una lista enorme se ve cómo se van, sin copiar el mapa por cada canción.
        ids.chunked(REMOVE_BATCH).forEach { batch ->
            batch.forEach { id ->
                val entry = _entries.value[id] ?: return@forEach
                runCatching { if (entry.file.isNotEmpty()) File(dir, entry.file).delete() }
                runCatching { File(dir, "$id.part").delete() }
                if (entry.file.isEmpty()) AUDIO.forEach { ext -> runCatching { File(dir, "$id.$ext").delete() } }
            }
            _entries.update { it - batch.toSet() }
        }
        // Si se corta antes, al abrir se saltan las que ya no tienen archivo.
        if (!saveIndex()) indexDirty.trySend(Unit)
    }

    /**
     * Al arrancar, lo que dejó a medias un cierre: trozos y audios de canciones que ya no se quieren y que el índice no conoce.
     * Sin nada pedido solo se tiran los trozos: ante la duda, un audio entero se queda.
     */
    private suspend fun sweep(wanted: Set<String>) = withContext(Dispatchers.IO) {
        if (indexUnread) return@withContext
        val known = _entries.value.values.mapTo(HashSet()) { it.file }
        fileSizes().keys.forEach { name ->
            val ext = name.substringAfterLast('.', "")
            val leftover = ext == "part" || (ext in AUDIO && wanted.isNotEmpty())
            if (leftover && name !in known && name.substringBeforeLast('.') !in _wanted.value) runCatching { File(dir, name).delete() }
        }
    }

    /** Todo fuera: lo pedido en Prefs y lo bajado. */
    suspend fun clear() {
        prefs.clearDownloads()
        _wanted.value = emptyMap()
        active.values.toList().forEach { it.cancelAndJoin() }
        _entries.value = emptyMap()
        covers.clear()
        dir.listFiles()?.forEach { it.delete() }
        indexUnread = false
        coverCheck.trySend(Unit)
        saveIndex()
    }

    /** Tamaño de cada archivo de la carpeta. En Windows viene con el listado: miles de canciones, una sola pregunta al disco. */
    private fun fileSizes(): Map<String, Long> {
        val sizes = HashMap<String, Long>()
        runCatching {
            Files.walkFileTree(dir.toPath(), setOf(FileVisitOption.FOLLOW_LINKS), 1, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isRegularFile) sizes[file.fileName.toString()] = attrs.size().takeIf { it > 0L } ?: file.toFile().length()
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
            })
        }
        return sizes
    }

    private fun loadIndex() {
        val sizes = fileSizes()
        val map = LinkedHashMap<String, Entry>()
        fun add(o: JSONObject) {
            val entry = fromJson(o, sizes) ?: return
            map[entry.id] = entry
        }
        // Un antivirus lo suelta enseguida; si no, se vuelve a probar al guardar.
        val index = generateSequence { readIndex() ?: run { Thread.sleep(150); null } }.firstOrNull() ?: readIndex()
        indexUnread = index == null
        if (index == null) indexDirty.trySend(Unit)
        index?.forEach(::add)
        if (freshFile.exists()) {
            runCatching {
                freshFile.forEachLine { line -> if (line.isNotBlank()) runCatching { add(JSONObject(line)) } }
            }.onFailure { Timber.w(it, "No se pudieron leer las últimas descargas") }
            indexDirty.trySend(Unit)
        }
        if (map.isNotEmpty()) _entries.value = map
    }

    /** Lo que dice el índice, o null si está pero no se deja leer. */
    private fun readIndex(): List<JSONObject>? {
        if (!indexFile.exists()) return emptyList()
        val text = try { indexFile.readText() } catch (e: IOException) {
            Timber.w(e, "No se pudo leer el índice de descargas")
            return null
        }
        fun parse(json: String) = JSONArray(json).let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }
        return try { parse(text) } catch (e: JSONException) {
            // Hasta la 2.5.0 se escribía en el sitio y un corte lo dejaba a medias: se guarda aparte y vale hasta la última entera.
            Timber.w(e, "El índice de descargas está cortado")
            runCatching { indexFile.copyTo(File(dir, "index.roto.json"), overwrite = true) }
            generateSequence(text.lastIndexOf("},")) { text.lastIndexOf("},", it - 1) }.takeWhile { it > 0 }.take(20)
                .firstNotNullOfOrNull { cut -> runCatching { parse(text.substring(0, cut + 1) + "]") }.getOrNull() }.orEmpty()
        }
    }

    /** Segundo intento con un índice que no se dejó leer: lo que se siga queriendo vuelve a estar descargado, sin pedirlo otra vez. */
    private fun recoverIndex(): Boolean {
        val index = readIndex() ?: return false
        val sizes = fileSizes()
        val old = index.mapNotNull { fromJson(it, sizes) }.filter { it.id in _wanted.value }
        val back = old.filter { _entries.value[it.id]?.state != State.Done }.associateBy { it.id }
        back.keys.forEach { active[it]?.cancel() } // Sin esperar: puede estar esperando este mismo candado.
        _entries.update { it + back }
        indexUnread = false
        return true
    }

    private fun fromJson(o: JSONObject, sizes: Map<String, Long>): Entry? {
        val id = o.optString("id").ifEmpty { return null }
        val fileName = o.optString("file")
        val len = sizes[fileName]?.takeIf { it > 0L } ?: return null
        return Entry(
            id = id,
            title = o.optString("title"),
            artist = o.optString("artist"),
            artwork = o.optString("artwork").takeIf { it.isNotEmpty() },
            file = fileName,
            quality = o.optString("quality").takeIf { it.isNotEmpty() },
            itag = o.optInt("itag", 0),
            bytes = len,
            loudnessDb = if (o.has("loudnessDb") && !o.isNull("loudnessDb")) {
                o.optDouble("loudnessDb").takeIf { it.isFinite() }
            } else null,
            state = State.Done,
            progress = 1f,
        )
    }

    private fun toJson(entry: Entry) = JSONObject().apply {
        put("id", entry.id)
        put("title", entry.title)
        put("artist", entry.artist)
        put("artwork", entry.artwork.orEmpty())
        put("file", entry.file)
        put("quality", entry.quality.orEmpty())
        put("itag", entry.itag)
        entry.loudnessDb?.takeIf { it.isFinite() }?.let { put("loudnessDb", it) }
    }

    /** `false` si no se pudo: el índice de antes y `index.nuevas` siguen como estaban. */
    private suspend fun saveIndex(): Boolean = indexLock.withLock {
        if (indexUnread && !recoverIndex()) return@withLock false
        runCatching {
            val array = JSONArray()
            _entries.value.values
                .filter { it.state == State.Done && it.file.isNotEmpty() }
                .forEach { array.put(toJson(it)) }
            dir.mkdirs()
            // Entero o nada: un corte a mitad no puede dejar el índice roto.
            val temp = File(dir, "index.json.tmp")
            temp.outputStream().use { it.write(array.toString().toByteArray()); it.fd.sync() }
            Files.move(temp.toPath(), indexFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            freshFile.delete()
        }.onFailure { Timber.w(it, "No se pudo guardar el índice de descargas") }.isSuccess
    }

    private companion object {
        const val PARALLEL = 2
        const val REMOVE_BATCH = 250
        val AUDIO = listOf("webm", "m4a")
        const val RETRIES = 6
        const val SYNC_DEBOUNCE_MS = 400L
        const val RETRY_EVERY_MS = 60_000L
        const val SILENT_ROUNDS = 5
        val SILENT = LoadProblem("YouTube no contesta", "Comprueba tu internet.")
        const val MIN_FREE_BYTES = 8L shl 20
    }
}
