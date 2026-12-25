package io.github.iaguito22.oto.importer

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.ImportedPlaylist
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.toHeard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/** De dónde viene la importación en curso o terminada. */
enum class ImportSource { Spotify, YouTube }

/** Una que no se encontró, y en qué lista estaba. */
data class Missing(val list: String, val track: SourceTrack)

sealed interface ImportState {
    data object Idle : ImportState

    /**
     * [list]: la que se está procesando ahora, la [index]+1 de [lists]. [done] de [total] canciones.
     * [savedLists]: listas ya guardadas en «Tus listas» (el usuario puede empezar a escucharlas ya).
     * [startedAtMs]: instante de inicio para calcular tiempo restante en vivo.
     */
    data class Running(
        val list: String,
        val index: Int,
        val lists: Int,
        val done: Int,
        val total: Int,
        val missing: Int,
        val savedLists: Int = 0,
        val startedAtMs: Long = 0L,
        val source: ImportSource = ImportSource.Spotify,
        /** Sin buscar por la conexión: no se sabe si existen. */
        val unreachable: Int = 0,
    ) : ImportState

    /** [stopped]: se paró a medias; lo guardado hasta entonces se queda. */
    data class Done(
        val lists: Int,
        val songs: Int,
        val missing: List<Missing>,
        val stopped: Boolean = false,
        val source: ImportSource = ImportSource.Spotify,
        val elapsedMs: Long = 0L,
        val failed: List<SourceList> = emptyList(),
        /** De las listas de [failed], canciones que no se pudieron buscar por la conexión. */
        val unreachable: Int = 0,
        /** De [failed], las que ya tenías y no se han reemplazado por estar a medias. */
        val kept: List<String> = emptyList(),
    ) : ImportState {
        // Una continuación caducada volvería a fallar. Reiniciar solo las listas afectadas.
        fun retryLists() = failed.map { if (it.pendingYouTubeId == null) it else it.copy(tracks = emptyList(), pendingContinuation = null) }
    }
}

/** Qué falta tras una importación incompleta, para el resumen. */
fun importFailure(s: ImportState.Done): String {
    val names = s.failed.joinToString { it.name }
    if (s.unreachable == 0) return "No se pudieron importar: $names"
    val songs = if (s.unreachable == 1) "1 canción no se pudo buscar" else "${s.unreachable} canciones no se pudieron buscar"
    val kept = when (s.kept.size) {
        0 -> ""
        1 -> " «${s.kept.single()}» no se ha reemplazado: solo se le ha añadido lo encontrado."
        else -> " ${s.kept.joinToString { "«$it»" }} no se han reemplazado: solo se les ha añadido lo encontrado."
    }
    return "$songs por la conexión, en: $names.$kept"
}

/**
 * Trae listas de Spotify o de YouTube Music y guarda cada lista en cuanto acaba (si se corta a medias, lo hecho no se
 * pierde y al volver a importar se puede combinar o reemplazar). Vive en la app, no en la pantalla: se puede cerrar el Menú
 * mientras tanto.
 *
 * Optimizaciones clave:
 * - YouTube Music: descarga las listas elegidas en paralelo ([PARALLEL_YT]), actualiza el progreso página a página y
 *   agrupa escrituras rápidas a DataStore para no reserializar el JSON decenas de veces por segundo.
 * - Spotify: consulta primero la biblioteca local de Oto (0 ms, sin red), deduplica canciones repetidas entre listas
 *   con single-flight ([Deferred] compartido) y mantiene [PARALLEL_SEARCH] búsquedas activas sin frenar entre listas.
 *   Las listas que acaban mientras se guarda otra van juntas en la escritura siguiente.
 */
class Importer(
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val searchTrack: suspend (SourceTrack) -> Result<Heard?> = { t -> Matcher.find(t).map { it?.song?.toHeard() } },
    private val fetchYouTube: suspend (SourceList, (Int) -> Unit) -> Result<YouTubeImport.Fetched> = { l, onPage -> YouTubeImport.fetchSongs(l, onPage) },
) {
    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)
    val state: StateFlow<ImportState> = _state.asStateFlow()
    private var job: Job? = null

    // La misma canción suele estar en varias listas: se busca una vez. null = se buscó y no está.
    private val found = ConcurrentHashMap<String, Result<Heard?>>()

    fun start(lists: List<SourceList>, merge: Boolean = false) {
        if (job?.isActive == true || lists.isEmpty()) return
        job = scope.launch(Dispatchers.IO) { run(lists, merge) }
    }

    // Cómo se pidió la última vez y qué listas no existían entonces: al reintentar no hace falta volver a preguntar.
    @Volatile private var lastMerge = false
    @Volatile private var createdHere: Set<String> = emptySet()

    /** Otra vez lo que falló, igual que se pidió. Lo ya encontrado no se vuelve a buscar. */
    fun retry() {
        val done = _state.value as? ImportState.Done ?: return
        val lists = done.retryLists()
        if (job?.isActive == true || lists.isEmpty()) return
        job = scope.launch(Dispatchers.IO) { run(lists, lastMerge, retrying = true) }
    }

    fun stop() {
        job?.cancel()
    }

    /** Olvidar el resumen de la última vez. */
    fun dismiss() {
        if (job?.isActive != true) _state.value = ImportState.Idle
    }

    private suspend fun run(lists: List<SourceList>, merge: Boolean, retrying: Boolean = false) {
        lastMerge = merge
        val isYouTube = lists.all { it.isYouTube }
        // Las que ya tenías. Leerlas rehace la biblioteca entera: una vez, y en YouTube ni eso.
        val had = if (isYouTube) null else runCatching { prefs.storedPlaylists() }.getOrNull()?.mapNotNullTo(HashSet()) { it.from }
        if (!retrying) createdHere = if (had == null) emptySet() else lists.mapNotNullTo(HashSet()) { l -> l.id.takeIf { it !in had } }
        val source = if (isYouTube) ImportSource.YouTube else ImportSource.Spotify
        val startedAt = System.currentTimeMillis()
        if (isYouTube) runYouTube(lists, startedAt, merge)
        else runSpotify(lists, startedAt, source, merge, had.orEmpty())
    }

    /**
     * Camino rápido de YouTube Music: descarga hasta [PARALLEL_YT] listas a la vez, actualizando el contador con cada
     * página y guardando en «Tus listas» de forma incremental (sin saturar DataStore si varias acaban a la vez).
     */
    private suspend fun runYouTube(lists: List<SourceList>, startedAt: Long, merge: Boolean) {
        val totalEstimate = lists.sumOf { it.displayCount }
        val doneSongs = AtomicInteger(0)
        val completedLists = AtomicInteger(0)
        val savedLists = AtomicInteger(0)
        val totalSongs = AtomicInteger(0)
        val failed = ConcurrentHashMap.newKeySet<String>()
        val saveMutex = Mutex()
        val pendingSave = ArrayList<ImportedPlaylist>()
        var lastFlushMs = startedAt
        var nextAt = 0

        _state.value = ImportState.Running(
            list = lists.first().name,
            index = 0,
            lists = lists.size,
            done = 0,
            total = totalEstimate,
            missing = 0,
            savedLists = 0,
            startedAtMs = startedAt,
            source = ImportSource.YouTube,
        )

        suspend fun flushBatch(force: Boolean) {
            val batch = saveMutex.withLock {
                val now = System.currentTimeMillis()
                if (pendingSave.isEmpty() || (!force && now - lastFlushMs < SAVE_BATCH_MS)) return
                lastFlushMs = now
                pendingSave.toList().also { pendingSave.clear() }
            }
            val savedNow = withContext(NonCancellable) {
                try {
                    prefs.importPlaylists(batch, merge)
                } catch (e: java.io.IOException) {
                    failed.addAll(batch.map { it.from })
                    Timber.w(e, "No se pudieron guardar las listas importadas")
                    return@withContext savedLists.get()
                }
                totalSongs.addAndGet(batch.sumOf { it.songs.size })
                savedLists.addAndGet(batch.size)
            }
            _state.update { s -> if (s is ImportState.Running) s.copy(savedLists = maxOf(s.savedLists, savedNow)) else s }
        }

        fun progress(list: String, done: Int) = _state.update { s ->
            if (s is ImportState.Running) s.copy(list = list, done = maxOf(s.done, done), total = maxOf(s.total, done)) else s
        }
        val gate = Semaphore(PARALLEL_YT)
        try {
            coroutineScope {
                lists.mapIndexed { idx, l ->
                    async {
                        val fetched = if (l.pendingYouTubeId == null) {
                            val ready = l.tracks.mapNotNull { it.song }.distinctBy { it.id }
                            if (ready.isNotEmpty()) {
                                val d = doneSongs.addAndGet(ready.size)
                                progress(l.name, d)
                            }
                            YouTubeImport.Fetched(ready)
                        } else {
                            gate.withPermit {
                                _state.update { s -> if (s is ImportState.Running) s.copy(list = l.name) else s }
                                fetchYouTube(l) { added ->
                                    val d = doneSongs.addAndGet(added)
                                    progress(l.name, d)
                                }.getOrElse { err ->
                                    if (err is CancellationException) throw err
                                    failed.add(l.id)
                                    Timber.w(err, "Importar YouTube: falló leer %s", l.name)
                                    YouTubeImport.Fetched(emptyList())
                                }
                            }
                        }

                        val finished = completedLists.incrementAndGet()
                        _state.update { s ->
                            if (s is ImportState.Running) s.copy(index = maxOf(s.index, finished - 1))
                            else s
                        }

                        if (!fetched.fromOto && fetched.songs.isNotEmpty()) {
                            if (l.liked) {
                                val savedNow = withContext(NonCancellable) {
                                    try {
                                        prefs.addLikedAll(fetched.songs)
                                    } catch (e: java.io.IOException) {
                                        failed.add(l.id)
                                        Timber.w(e, "No se pudieron guardar los Me gusta")
                                        return@withContext savedLists.get()
                                    }
                                    totalSongs.addAndGet(fetched.songs.size)
                                    savedLists.incrementAndGet()
                                }
                                _state.update { s -> if (s is ImportState.Running) s.copy(savedLists = maxOf(s.savedLists, savedNow)) else s }
                            } else {
                                val at = saveMutex.withLock {
                                    val pos = nextAt++
                                    pendingSave += ImportedPlaylist(l.id, l.name, fetched.songs, at = pos, folder = l.folder)
                                    pos
                                }
                                // Si es la primera lista o ya tocaba volcar, aparece al momento en Tus listas.
                                flushBatch(force = at == 0)
                            }
                        }
                    }
                }.awaitAll()
            }
            flushBatch(force = true)
            val finalSaved = savedLists.get()
            _state.value = ImportState.Done(
                lists = finalSaved,
                songs = totalSongs.get(),
                missing = emptyList(),
                failed = lists.filter { it.id in failed },
                source = ImportSource.YouTube,
                elapsedMs = System.currentTimeMillis() - startedAt,
            )
        } catch (e: CancellationException) {
            // Lo que ya estaba descargado en el búfer no se pierde aunque se cancele.
            withContext(NonCancellable) {
                flushBatch(force = true)
            }
            _state.value = ImportState.Done(
                lists = savedLists.get(),
                songs = totalSongs.get(),
                missing = emptyList(),
                failed = lists.filter { it.id in failed },
                stopped = true,
                source = ImportSource.YouTube,
                elapsedMs = System.currentTimeMillis() - startedAt,
            )
            throw e
        }
    }

    /**
     * Camino rápido de Spotify:
     * 1. Indexa la biblioteca local de Oto (Me gusta + listas) para resolver en 0 ms todo lo que ya tienes.
     * 2. Deduplica por clave con single-flight ([inflight]) para no buscar dos veces la misma canción aunque esté
     *    repetida en varias listas.
     * 3. Lanza las búsquedas en orden de lista a través de un semáforo común ([PARALLEL_SEARCH]) para que nunca queden
     *    trabajadores ociosos esperando a la última canción lenta de una lista.
     * 4. Guarda aparte, sin esperas: cada escritura rehace la biblioteca entera, así que se lleva todas las listas que
     *    hayan acabado mientras tanto. Sin guardar queda, como mucho, lo que acabe durante una escritura.
     */
    private suspend fun runSpotify(lists: List<SourceList>, startedAt: Long, source: ImportSource, merge: Boolean, had: Set<String>) {
        val total = lists.sumOf { it.tracks.size }
        val missing = mutableListOf<Missing>()
        val failed = ArrayList<SourceList>()
        val kept = ArrayList<String>()
        var unreachable = 0
        var songs = 0
        var saved = 0
        var savedListsCount = 0
        val ready = ConcurrentLinkedQueue<ReadyList>()
        val unsaved = ArrayList<SourceList>()
        val gate = Semaphore(PARALLEL_SEARCH)
        val local = buildLocalIndex()

        _state.value = ImportState.Running(
            list = lists.first().name,
            index = 0,
            lists = lists.size,
            done = 0,
            total = total,
            missing = 0,
            savedLists = 0,
            startedAtMs = startedAt,
            source = source,
        )

        suspend fun save(batch: List<ReadyList>) {
            try {
                if (batch[0].playlist == null) prefs.addLikedAll(batch.flatMap { it.songs })
                else prefs.importPlaylists(batch.mapNotNull { it.playlist }, merge = batch[0].merge)
                savedListsCount += batch.size
                songs += batch.sumOf { it.songs.size }
            } catch (e: Throwable) {
                // Falle lo que falle, de una en una como siempre: un fallo suelto no deja fuera a las demás ni para la importación.
                if (batch.size > 1) return batch.forEach { save(listOf(it)) }
                Timber.w(e, "No se pudo guardar la lista importada")
                unsaved += batch[0].source
            }
        }

        // Aunque se cancele, lo que ya está listo se guarda.
        suspend fun saveReady() = withContext(NonCancellable) {
            while (true) {
                val batch = arrayListOf(ready.poll() ?: break)
                // Solo las seguidas del mismo tipo: así se aplican en el mismo orden que de una en una.
                while (ready.peek()?.sameKind(batch[0]) == true) batch += ready.poll()
                save(batch)
                _state.update { s -> if (s is ImportState.Running) s.copy(savedLists = savedListsCount) else s }
            }
        }

        fun allFailed() = lists.filter { it in failed || it in unsaved }

        try {
            coroutineScope {
                val wake = Channel<Unit>(Channel.CONFLATED)
                launch { for (w in wake) saveReady() }
                val doneCount = AtomicInteger(0)
                val missingCount = AtomicInteger(0)
                val unreachableCount = AtomicInteger(0)
                val keyOccurrences = HashMap<String, Int>()
                var readyImmediate = 0

                // 1. Resuelve al instante lo que ya está en Oto y cuenta apariciones por clave para que la barra avance
                // en vivo con cada búsqueda terminada (sin atascarse si la primera canción de una lista tarda más).
                val classified = lists.map { l ->
                    l.tracks.map { t ->
                        val instant = resolveInstant(t, local)
                        if (instant != null) {
                            readyImmediate++
                            Pair<SourceTrack, Heard?>(t, instant)
                        } else {
                            val key = trackKey(t)
                            keyOccurrences[key] = (keyOccurrences[key] ?: 0) + 1
                            Pair<SourceTrack, Heard?>(t, null)
                        }
                    }
                }
                if (readyImmediate > 0) {
                    val d = doneCount.addAndGet(readyImmediate)
                    _state.update { s -> if (s is ImportState.Running) s.copy(done = d) else s }
                }

                // 2. Single-flight compartido entre todas las listas: una canción única = una sola búsqueda.
                val inflight = ConcurrentHashMap<String, Deferred<Result<Heard?>>>()
                val perList = classified.map { listTracks ->
                    listTracks.map { (t, instant) ->
                        if (instant != null) {
                            TrackSlot.Ready(instant)
                        } else {
                            val key = trackKey(t)
                            val weight = keyOccurrences[key] ?: 1
                            val deferred = inflight.computeIfAbsent(key) {
                                async(start = CoroutineStart.LAZY) {
                                    val r = gate.withPermit { searchAndCache(key, t) }
                                    val d = doneCount.addAndGet(weight)
                                    val m = if (r.isSuccess && r.getOrNull() == null) missingCount.addAndGet(weight) else missingCount.get()
                                    val u = if (r.isFailure) unreachableCount.addAndGet(weight) else unreachableCount.get()
                                    _state.update { s ->
                                        if (s is ImportState.Running) s.copy(done = d, missing = m, unreachable = u) else s
                                    }
                                    r
                                }
                            }
                            TrackSlot.Pending(deferred)
                        }
                    }
                }

                // Arrancamos los Deferred en orden de lista: la lista actual tiene prioridad y los huecos libres se
                // llenan automáticamente con las siguientes sin paradas entre listas.
                for (slots in perList) {
                    for (slot in slots) {
                        if (slot is TrackSlot.Pending) slot.deferred.start()
                    }
                }

                lists.forEachIndexed { i, l ->
                    _state.update { s ->
                        if (s is ImportState.Running) s.copy(list = l.name, index = i) else s
                    }
                    val slots = perList[i]
                    val resolved = ArrayList<Result<Heard?>>(slots.size)
                    for (slot in slots) {
                        resolved += when (slot) {
                            is TrackSlot.Ready -> Result.success(slot.heard)
                            is TrackSlot.Pending -> slot.deferred.await()
                        }
                    }
                    l.tracks.forEachIndexed { j, t -> if (resolved[j].isSuccess && resolved[j].getOrNull() == null) missing += Missing(l.name, t) }
                    // Sin conexión no se sabe si existe: la lista queda para reintentar y, si ya la tenías, no se
                    // reemplaza por una a medias. Solo se le añade lo encontrado.
                    val pending = resolved.count { it.isFailure }
                    if (pending > 0) { failed += l; unreachable += pending }
                    val replace = !merge && pending == 0
                    if (pending > 0 && !merge && !l.liked && l.id in had) kept += l.name
                    val ok = resolved.mapNotNull { it.getOrNull() }.distinctBy { it.id }
                    if (ok.isNotEmpty()) {
                        val playlist = if (l.liked) null else ImportedPlaylist(l.id, l.name, ok, saved++, l.folder, completing = l.id in createdHere && l.id in had)
                        ready += ReadyList(l, ok, playlist, merge = !replace)
                        wake.trySend(Unit)
                    }
                }
                wake.close()
            }
            _state.value = ImportState.Done(
                lists = savedListsCount,
                songs = songs,
                missing = missing,
                failed = allFailed(),
                unreachable = unreachable,
                kept = kept,
                source = source,
                elapsedMs = System.currentTimeMillis() - startedAt,
            )
        } catch (e: Throwable) {
            // Cancelada o rota: se guarda lo que ya estaba listo y se da por parada.
            saveReady()
            _state.value = ImportState.Done(
                lists = savedListsCount,
                songs = songs,
                missing = missing,
                failed = allFailed(),
                unreachable = unreachable,
                kept = kept,
                stopped = true,
                source = source,
                elapsedMs = System.currentTimeMillis() - startedAt,
            )
            throw e
        }
    }

    /** Una lista ya resuelta, a la espera de guardarse. [playlist] null: son Me gusta. */
    private class ReadyList(val source: SourceList, val songs: List<Heard>, val playlist: ImportedPlaylist?, val merge: Boolean) {
        fun sameKind(o: ReadyList) = (playlist == null) == (o.playlist == null) && merge == o.merge
    }

    private sealed interface TrackSlot {
        class Ready(val heard: Heard) : TrackSlot
        class Pending(val deferred: Deferred<Result<Heard?>>) : TrackSlot
    }

    private suspend fun buildLocalIndex(): Map<String, Heard> {
        val out = HashMap<String, Heard>()
        fun add(h: Heard) {
            out.putIfAbsent(strictKey(h.title, h.artist), h)
            out.putIfAbsent(songKey(h.title, h.artist), h)
        }
        runCatching { prefs.liked.first() }.getOrNull()?.forEach(::add)
        runCatching { prefs.playlists.first() }.getOrNull()?.forEach { p -> p.songs.forEach(::add) }
        return out
    }

    /** Resolución inmediata (0 ms, sin red): canción ya incrustada, caché de sesión o biblioteca local de Oto. */
    private fun resolveInstant(t: SourceTrack, local: Map<String, Heard>): Heard? {
        t.song?.let { return it }
        val key = trackKey(t)
        found[key]?.let { if (it.isSuccess) return it.getOrNull() }
        local[key]?.let { return it }
        val fuzzy = songKey(t.title, t.artists.firstOrNull().orEmpty())
        return local[fuzzy]
    }

    /** Con un par de reintentos cortos: InnerTube ya hace hedged retries internamente. */
    private suspend fun searchAndCache(key: String, t: SourceTrack): Result<Heard?> {
        found[key]?.let { if (it.isSuccess) return it }
        var r = searchTrack(t)
        for (wait in RETRY_MS) {
            if (r.isSuccess) break
            delay(wait)
            r = searchTrack(t)
        }
        r.exceptionOrNull()?.let { Timber.w(it, "Importar: falló la búsqueda de %s", t.title) }
        found[key] = r
        return r
    }

    private fun trackKey(t: SourceTrack) = strictKey(t.title, t.artists.firstOrNull().orEmpty())

    private fun strictKey(title: String, artist: String) = Matcher.norm(title) + "|" + Matcher.norm(artist)

    private companion object {
        const val PARALLEL_SEARCH = 16
        const val PARALLEL_YT = 8
        const val SAVE_BATCH_MS = 400L
        val RETRY_MS = listOf(400L, 1200L)
    }
}
