package io.github.iaguito22.oto.account

import com.metrolist.innertube.ReadLimit
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.pages.LibraryContinuationPage
import com.metrolist.innertube.pages.LibraryPage
import io.github.iaguito22.oto.FollowedArtist
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LoadProblem
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.toFollowed
import io.github.iaguito22.oto.toHeard
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/** Cómo va la copia: lo que se enseña en Tu cuenta. */
sealed interface CloudState {
    data object Off : CloudState
    data class Working(val what: String) : CloudState
    data class Done(val lists: Int) : CloudState
    data class Failed(val why: String) : CloudState
}

/**
 * Importación por selección y copia continua solo de las listas autorizadas.
 * Cada copia privada lleva el id de Oto en su descripción para reconocerla al volver a entrar.
 * Desmarcar o borrar una lista local nunca elimina su copia de YouTube Music.
 */
@OptIn(FlowPreview::class)
class Cloud(private val prefs: Prefs, private val account: Account, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow<CloudState>(CloudState.Off)
    val state: StateFlow<CloudState> = _state.asStateFlow()

    /** Una lista ya subida: su id en YouTube, y el nombre, las canciones y la descripción tal y como se subieron. */
    private data class Synced(val yt: String, val name: String, val ids: List<String>, val meta: String?)

    private data class Saved(val manifest: String?, val lists: Map<String, Synced>, val written: String?, val pending: Set<String> = emptySet())

    private val operation = Mutex()
    val selection = prefs.cloudSelection

    /** Solo lee el catálogo; iniciar sesión no modifica ninguna lista. */
    suspend fun available(): List<PlaylistItem> = withContext(Dispatchers.IO) {
        val all = ArrayList<PlaylistItem>()
        library { if(it.title != MANIFEST_TITLE && it.id.removePrefix("VL") != "LM") all += it; false }
        all.distinctBy { it.id.removePrefix("VL") }
    }

    /** Importación explícita y exportación limitada a los destinos elegidos. */
    suspend fun choose(requestedChoice: CloudSelection) = withContext(Dispatchers.IO) {
        val choice=requestedChoice.separated()
        check(account.session.value != null) { "Inicia sesión primero" }
        prefs.setCloudSelection(null)
        operation.withLock {
            try {
                var saved = load()
                val catalog = if(choice.imports.any { it!="LM" && it!=YOUTUBE_ARTISTS_ID } || choice.exports.isNotEmpty()) available() else emptyList()
                check(choice.exports.isEmpty() || catalog.isNotEmpty()) { "No se pudo comprobar el catálogo de YouTube Music. No se crearán listas hasta poder verificarlo." }
                val local = prefs.playlists.first()
                val requested = local.filter { it.id in choice.exports } + if(LIKED_ID in choice.exports) listOf(prefs.likedList.first().copy(name="Me gusta de Oto")) else emptyList()
                // Recuperar los ids de copias anteriores evita duplicarlas tras volver a entrar.
                for(item in catalog.filter { item -> requested.any { it.name == item.title && it.id !in saved.lists } }) {
                    val yt=item.id.removePrefix("VL")
                    val raw=YouTube.browseRaw("VL$yt").getOrThrow()
                    val meta=ListMeta.find(raw) ?: continue
                    if(requested.any { it.id==meta.id }) {
                        val tracks=readList(yt,item.title).songs
                        saved=saved.copy(lists=saved.lists+(meta.id to Synced(yt,item.title,tracks.map{it.id},meta.encode())))
                        save(saved)
                    }
                }
                readAhead(choice.imports.toList(), read={ readImport(it,catalog) }) { read ->
                    importCloudPlaylists(prefs,read.mapNotNull { it.list })
                    read.forEach { r -> r.artists?.let { prefs.addFollowed(it) } }
                    val known=read.mapNotNull { r -> r.synced?.let { r.list!!.id to it } }
                    if(known.isNotEmpty()) { saved=saved.copy(lists=saved.lists+known);save(saved) }
                }
                prefs.setCloudSelection(choice.encode())
                _state.value=if(choice.exports.isEmpty()) CloudState.Done(0) else CloudState.Working("Preparando las listas elegidas")
            } catch(e: Exception) { fail(e);throw e }
        }
    }

    fun start() {
        scope.launch {
            account.session.collectLatest { s ->
                if (s == null) { _state.value = CloudState.Off; return@collectLatest }
                prefs.cloudSelection.collectLatest { raw ->
                    val choice=CloudSelection.decode(raw)
                    if(choice==null) { _state.value=CloudState.Off; return@collectLatest }
                    val changes = combine(prefs.playlists, prefs.liked) { l, likes -> l to likes }.debounce(DEBOUNCE_MS)
                    retrying(changes) { withContext(Dispatchers.IO) { operation.withLock { attempt { sync(choice) } } } }
                }
            }
        }
    }

    /** Al cerrar sesión: lo subido es de esa cuenta, no de la siguiente. */
    suspend fun forget() {
        prefs.setCloudSelection(null)
        prefs.setCloud(null)
        _state.value = CloudState.Off
    }

    /** Si merece la pena volver a intentarlo solo. */
    private suspend fun attempt(sync: suspend () -> Unit): Boolean = try { sync(); false } catch (e: Throwable) { fail(e); e !is NeedsReview }

    private fun fail(e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        Timber.w(e, "copia")
        _state.value = CloudState.Failed(e.message?.takeUnless { LoadProblem.isOffline(e) } ?: LoadProblem.Offline.title)
    }

    private suspend fun sync(choice: CloudSelection) {
        var saved = load()
        // Las listas desmarcadas quedan intactas, tanto aquí como en YouTube Music.
        val lists = prefs.playlists.first().filter { it.id in choice.exports } + if(LIKED_ID in choice.exports) listOf(prefs.likedList.first().copy(name="Me gusta de Oto")) else emptyList()
        var cachedCatalogNames: MutableList<String>? = null
        lists.forEachIndexed { i, l ->
            val ids = l.songs.map { it.id }
            val meta = ListMeta(l.id, l.folder, l.from).encode()
            val s = saved.lists[l.id]
            if (s == null) {
                val existingNames = cachedCatalogNames ?: available().also {
                    check(it.isNotEmpty()) { "No se pudo comprobar el catálogo de YouTube Music. No se crearán listas hasta poder verificarlo." }
                }.mapTo(ArrayList()) { it.title }.also { cachedCatalogNames = it }
                ensureSafePlaylistCreation(l.id, l.name, saved.pending, existingNames)
                _state.value = CloudState.Working("Guardando «${l.name}» (${i + 1} de ${lists.size})")
                saved = saved.copy(pending = saved.pending + l.id)
                save(saved)
                val yt = YouTube.createPlaylist(l.name, ids.take(FIRST)).getOrThrow()
                existingNames.add(l.name)
                saved = saved.copy(lists = saved.lists + (l.id to Synced(yt, l.name, ids.take(FIRST), null)), pending = saved.pending - l.id)
                save(saved)
                YouTube.editPlaylist(yt, description = LIST_NOTE + meta).getOrThrow()
                saved = saved.copy(lists = saved.lists + (l.id to Synced(yt, l.name, ids.take(FIRST), meta)))
                save(saved)
                ids.drop(FIRST).chunked(CHUNK).forEach { chunk ->
                    YouTube.editPlaylist(yt, add = chunk).getOrThrow()
                    saved = saved.copy(lists = saved.lists + (l.id to saved.lists.getValue(l.id).copy(ids = saved.lists.getValue(l.id).ids + chunk)))
                    save(saved)
                }
            } else {
                val had = s.ids.toHashSet()
                val now = ids.toHashSet()
                val add = ids.filter { it !in had }
                val remove = s.ids.filter { it !in now }
                val name = l.name.takeIf { it != s.name }
                val description = (LIST_NOTE + meta).takeIf { meta != s.meta }
                val hasRemovalsOrMetadata = remove.isNotEmpty() || name != null || description != null
                if (add.isEmpty() && !hasRemovalsOrMetadata) return@forEachIndexed
                _state.value = CloudState.Working("Guardando «${l.name}»")
                if (hasRemovalsOrMetadata) {
                    YouTube.editPlaylist(s.yt, remove = remove.take(CHUNK), name = name, description = description).getOrThrow()
                    remove.drop(CHUNK).chunked(CHUNK).forEach { YouTube.editPlaylist(s.yt, remove = it).getOrThrow() }
                }
                add.chunked(CHUNK).forEach { YouTube.editPlaylist(s.yt, add = it).getOrThrow() }
                saved = saved.copy(lists = saved.lists + (l.id to Synced(s.yt, l.name, ids, meta)))
                save(saved)
            }
        }

        // Mantener la copia existente sin borrar ni reescribir su índice global desde una
        // selección parcial. Cada lista exportada conserva sus metadatos recuperables.
        _state.value = CloudState.Done(lists.size)
    }

    /** Algo elegido para importar, ya leído entero y sin guardar. [synced]: si es una copia hecha por Oto. */
    private class Import(val list: LocalPlaylist? = null, val synced: Synced? = null, val artists: List<FollowedArtist>? = null)

    private suspend fun readImport(yt: String, catalog: List<PlaylistItem>): Import {
        if (yt == "LM") {
            // Los Me gusta de YouTube son una lista independiente de los de Oto.
            _state.value = CloudState.Working("Recuperando Me gusta")
            val songs = read("LM")?.songs ?: error("No se pudieron leer los Me gusta de YouTube Music")
            return Import(LocalPlaylist(YOUTUBE_LIKES_LIST_ID, "Me gusta de YouTube Music", songs, "youtube:LM"))
        }
        if (yt == YOUTUBE_ARTISTS_ID) {
            _state.value = CloudState.Working("Trayendo los artistas que sigues")
            return Import(artists = accountArtists())
        }
        val title = catalog.firstOrNull { it.id.removePrefix("VL") == yt }?.title ?: error("Una lista seleccionada ya no está disponible. Actualiza la selección.")
        _state.value = CloudState.Working("Importando «$title»")
        val (songs, meta) = readList(yt, title)
        return Import(
            LocalPlaylist(meta?.id ?: "youtube:$yt", title, songs, meta?.from ?: "youtube:$yt", meta?.folder),
            meta?.let { m -> Synced(yt, title, songs.map { it.id }, m.encode()) },
        )
    }

    private data class ReadList(val songs: List<Heard>, val meta: ListMeta?)

    private suspend fun readList(yt: String, title: String) = read(yt) ?: error("No se pudo leer «$title»")

    /** Todas las canciones de una lista de YouTube, página a página, y lo que Oto apuntó en ella. */
    private suspend fun read(yt: String): ReadList? {
        var meta: ListMeta? = null
        val first = YouTube.playlist(yt) { meta = ListMeta.find(it) }.getOrElse { Timber.w(it, "copia: leer %s", yt); return null }
        if (first.playlist.title.isBlank()) { Timber.w("copia: respuesta incompleta al leer %s", yt); return null }
        val all = first.songs.toMutableList<SongItem>()
        var next = first.songsContinuation ?: first.continuation
        while (next != null) {
            val page = YouTube.playlistContinuation(next).getOrThrow()
            all += page.songs
            next = page.continuation
        }
        return ReadList(all.map { it.toHeard() }.distinctBy { it.id }, meta)
    }

    /** Tus listas de YouTube Music, página a página, hasta que [stop] diga basta. */
    private suspend fun library(stop: (PlaylistItem) -> Boolean) {
        val page = YouTube.library(LIBRARY_PLAYLISTS).getOrThrow()
        var items = page.items
        var next = page.continuation
        while (true) {
            if (items.filterIsInstance<PlaylistItem>().any(stop)) return
            val c = next ?: return
            val more = YouTube.libraryContinuation(c).getOrThrow()
            items = more.items
            next = more.continuation
        }
    }

    // ---- Lo subido, en Prefs ----

    private suspend fun load(): Saved = runCatching {
        val o = JSONObject(prefs.cloud() ?: return Saved(null, emptyMap(), null))
        val l = o.optJSONObject("lists") ?: JSONObject()
        Saved(
            o.optString("manifest").ifEmpty { null },
            l.keys().asSequence().associateWith { k ->
                val e = l.getJSONObject(k)
                val ids = e.getJSONArray("ids")
                Synced(e.getString("yt"), e.optString("n"), (0 until ids.length()).map(ids::getString), e.optString("m").ifEmpty { null })
            },
            o.optString("written").ifEmpty { null },
            o.optJSONArray("pending")?.let { a -> (0 until a.length()).map(a::getString).toSet() }.orEmpty(),
        )
    }.getOrDefault(Saved(null, emptyMap(), null))

    private suspend fun save(s: Saved) {
        val l = JSONObject()
        s.lists.forEach { (k, v) -> l.put(k, JSONObject().put("yt", v.yt).put("n", v.name).put("ids", JSONArray(v.ids)).put("m", v.meta)) }
        prefs.setCloud(JSONObject().put("manifest", s.manifest).put("written", s.written).put("lists", l).put("pending", JSONArray(s.pending.toList())).toString())
    }

    private companion object {
        const val DEBOUNCE_MS = 4_000L
        const val FIRST = 200
        const val CHUNK = 100
        const val LIBRARY_PLAYLISTS = "FEmusic_liked_playlists"
        const val MANIFEST_TITLE = OTO_MANIFEST_TITLE
        const val LIST_NOTE = OTO_LIST_NOTE
    }
}

/**
 * Los artistas que sigue la cuenta, página a página. Si una falla, falla entero: a medias parecería que están todos.
 * Solo lee: Oto nunca se suscribe ni quita suscripciones.
 */
internal suspend fun accountArtists(
    first: suspend () -> Result<LibraryPage> = { YouTube.library(LIBRARY_ARTISTS) },
    next: suspend (String) -> Result<LibraryContinuationPage> = { YouTube.libraryContinuation(it) },
): List<FollowedArtist> {
    val page = first().getOrThrow()
    val items = page.items.toMutableList()
    val seen = HashSet<String>()
    var continuation = page.continuation
    while (continuation != null && seen.add(continuation)) {
        val more = next(continuation).getOrThrow()
        items += more.items
        continuation = more.continuation
    }
    return items.filterIsInstance<ArtistItem>().map { it.toFollowed() }
}

/** Las suscripciones. «FEmusic_library_corpus_track_artists» son otros: los de las canciones guardadas. */
private const val LIBRARY_ARTISTS = "FEmusic_library_corpus_artists"

/** La lista de la cuenta donde Oto guarda cómo tienes tus listas. Importar de YouTube Music la salta. */
internal const val OTO_MANIFEST_TITLE = "Oto · copia de tus listas"

/** Con esto empieza la descripción de cada lista que Oto sube a tu cuenta. Importar de YouTube Music las salta. */
internal const val OTO_LIST_NOTE = "Lista de Oto. "

/** Algo que tiene que mirar quien usa Oto: repetirlo no lo arregla. */
internal class NeedsReview(message: String) : IllegalStateException(message)

internal fun ensureSafePlaylistCreation(id: String, name: String, pending: Set<String>, existingNames: List<String>) {
    if (id in pending) throw NeedsReview("No se sabe si se creó «$name». Revisa YouTube Music antes de volver a exportarla.")
    if (existingNames.any { it.trim().equals(name.trim(), ignoreCase = true) }) {
        throw NeedsReview("Ya existe una lista llamada «$name» en YouTube Music. Revisa la lista antes de exportar para evitar duplicados.")
    }
}

/** Lo que espera la copia tras un fallo: antes se quedaba sin subir hasta el siguiente cambio en tus listas. */
internal val CLOUD_RETRY_MS = longArrayOf(30_000, 120_000, 600_000, 1_800_000)

/**
 * [attempt] con cada cambio, de uno en uno. Si devuelve true (falló y puede ir mejor luego) se repite tras cada espera de
 * [waits] (la última se repite), o antes si llega otro cambio.
 */
internal suspend fun retrying(changes: Flow<*>, waits: LongArray = CLOUD_RETRY_MS, attempt: suspend () -> Boolean): Unit = coroutineScope {
    val wake = Channel<Unit>(Channel.CONFLATED)
    launch { changes.collect { wake.send(Unit) } }
    for (ignored in wake) {
        var failures = 0
        while (attempt()) {
            val wait = waits[failures.coerceAtMost(waits.lastIndex)]
            failures++
            withTimeoutOrNull(wait) { wake.receive() }
        }
    }
}

/** Cuántas listas de la cuenta se leen a la vez. */
internal const val CLOUD_READERS = 4

/** Peticiones a la vez como mucho, contando las que `InnerTube` repite porque tardan o fallan. */
internal const val CLOUD_REQUESTS = 6

/** Lo que se espera tras un fallo antes de seguir de una en una. */
internal const val CLOUD_PAUSE_MS = 2_000L

/**
 * Lee [items] de [CLOUD_READERS] en [CLOUD_READERS] y los guarda en su orden. [write] recibe de golpe todos los que ya se
 * puedan guardar: cada escritura rehace el archivo de listas entero, y de una en una pesaría más que la red.
 * Al primer fallo (YouTube limita, se corta la red) se deja de leer a la vez: tras una pausa se siguen leyendo de uno en
 * uno los que falten. Si ahí falla alguno, los anteriores quedan guardados y sale su error.
 */
internal suspend fun <T, R> readAhead(items: List<T>, read: suspend (T) -> R, write: suspend (List<R>) -> Unit): Unit = coroutineScope {
    val results = items.map { CompletableDeferred<R>() }
    val next = AtomicInteger()
    val ahead = launch(ReadLimit(CLOUD_REQUESTS)) {
        val all = coroutineContext.job
        repeat(minOf(CLOUD_READERS, items.size)) {
            launch {
                while (isActive) {
                    val i = next.getAndIncrement()
                    if (i >= items.size) break
                    runCatching { read(items[i]) }.onSuccess { results[i].complete(it) }.onFailure { all.cancel() }
                }
            }
        }
    }
    var paused = false
    var done = 0
    while (done < items.size) {
        select { results[done].onAwait {}; ahead.onJoin {} }
        if (!results[done].isCompleted) {
            if (!paused) { delay(CLOUD_PAUSE_MS); paused = true }
            results[done].complete(read(items[done]))
        }
        val ready = results.drop(done).takeWhile { it.isCompleted }.map { it.await() }
        write(ready)
        done += ready.size
    }
}

internal suspend fun importCloudPlaylist(prefs: Prefs, list: LocalPlaylist) = importCloudPlaylists(prefs, listOf(list))

/** En una sola escritura. Las que ya están (por id) se quedan como están. */
internal suspend fun importCloudPlaylists(prefs: Prefs, lists: List<LocalPlaylist>) {
    fun ofYouTubeLikes(l: LocalPlaylist) = l.id == YOUTUBE_LIKES_LIST_ID || l.from == "youtube:LM"
    val (likes, rest) = lists.partition { it.id == LIKED_ID && !ofYouTubeLikes(it) }
    if (rest.isNotEmpty()) prefs.restore(
        rest.map { if (ofYouTubeLikes(it)) it.copy(id = YOUTUBE_LIKES_LIST_ID, name = "Me gusta de YouTube Music", from = "youtube:LM") else it },
        rest.filterNot(::ofYouTubeLikes).mapNotNullTo(HashSet()) { it.folder }, emptySet(), emptySet(),
    )
    likes.forEach { prefs.restoreLiked(it.songs) }
}

/** Lo que YouTube no sabe de una lista: su id en Oto, su carpeta y de dónde vino. Va en su descripción. */
internal data class ListMeta(val id: String, val folder: String?, val from: String?) {
    fun encode(): String {
        val json = JSONObject().put("i", id).put("d", folder).put("f", from).toString()
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())
    }

    companion object {
        const val PREFIX = "oto-lista:"
        private val FIND_REGEX = Regex(Regex.escape(PREFIX) + "([A-Za-z0-9_-]+)")

        fun find(raw: String): ListMeta? = FIND_REGEX.find(raw)?.groupValues?.get(1)?.let { b ->
            runCatching {
                val o = JSONObject(Base64.getUrlDecoder().decode(b).toString(Charsets.UTF_8))
                ListMeta(o.getString("i"), o.optString("d").ifEmpty { null }, o.optString("f").ifEmpty { null })
            }.onFailure { Timber.w(it, "copia: lista ilegible") }.getOrNull()
        }
    }
}
