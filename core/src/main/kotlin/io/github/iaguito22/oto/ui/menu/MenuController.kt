package io.github.iaguito22.oto.ui.menu

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import com.metrolist.innertube.pages.ArtistPage
import com.metrolist.innertube.pages.HomePage
import io.github.iaguito22.oto.LoadProblem
import io.github.iaguito22.oto.LocalPlaylist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Una fila de Explorar: un carrusel de la portada de YouTube Music. */
data class Shelf(val title: String, val items: List<YTItem>)

/** Lo que se abre dentro del Menú, apilado: atrás vuelve al anterior (un álbum abierto desde un artista, por ejemplo). */
sealed interface Page {
    /** Un álbum, una playlist o un artista de YouTube Music. [shelves]: los carruseles del artista (álbumes, sencillos…). */
    data class Remote(
        val item: YTItem,
        val songs: List<SongItem>? = null,
        val shelves: List<Shelf> = emptyList(),
        val sub: String? = null,
        val error: LoadProblem? = null,
        val allArtistSongs: PlaylistItem? = null,
        // Para ampliar la cola sin sustituir el título vacío por el del resultado.
        val rawArtist: ArtistItem? = null,
    ) : Page

    /** Una lista tuya, por su id: el contenido se lee de Prefs, que es quien la cambia. */
    data class Local(val id: String) : Page

    /** Una carpeta de listas tuyas, por su nombre. */
    data class Folder(val name: String) : Page

    /** Lo descargado. */
    data object Downloads : Page

    /** Todas tus listas y carpetas. [arranging]: entra ya recolocándolas («Mover» en una que no está arriba). */
    data class Lists(val arranging: Boolean = false) : Page

    /** Una lista hecha con lo tuyo ([io.github.iaguito22.oto.dj.Smart]), tal y como estaba al abrirla. */
    data class Smart(val list: LocalPlaylist) : Page

    /** «Tu resumen»: lo escuchado en este aparato, tal y como estaba al abrirlo. */
    data class Recap(val recap: io.github.iaguito22.oto.dj.Recap) : Page

    /** El DJ como una lista: sus modos (normal y rápido), tus géneros y lo que pincha ahora. */
    data object Dj : Page
}

data class MenuState(
    val query: String = "",
    val searching: Boolean = false,
    val results: List<YTItem> = emptyList(),
    /** De qué búsqueda son [results]: mientras llegan los nuevos se ven los de antes. */
    val resultsFor: String = "",
    val filter: Filter = Filter.All,
    val searchError: LoadProblem? = null,
    val shelves: List<Shelf>? = null,
    val homeError: LoadProblem? = null,
    /** Los ánimos de la portada de YouTube Music (Relax, Entrenar…) y el elegido, por su título. */
    val chips: List<HomePage.Chip> = emptyList(),
    val chip: String? = null,
    val pages: List<Page> = emptyList(),
)

/**
 * Estado y acciones del Menú compartidos entre Android (`MenuViewModel`) y Desktop (`AccountPane`, `SettingsSpace`).
 */
open class MenuController(
    protected val scope: CoroutineScope,
    private val fetchArtist: suspend (String) -> Result<ArtistPage> = { YouTube.artist(it) },
) {
    private val _state = MutableStateFlow(MenuState())
    val state: StateFlow<MenuState> = _state.asStateFlow()

    /** Lo tuyo, para ordenar lo que sale al buscar. Lo pone el Menú desde Prefs. */
    @Volatile var taste = Taste()

    private val search = SearchSession(scope, _state, taste = { taste })

    init {
        loadHome()
    }

    fun onQuery(q: String) = search.onQuery(q)
    fun onFilter(f: Filter) = search.onFilter(f)

    /** Intro en el buscador: sin esperar a que se deje de escribir. */
    fun searchNow() = search.searchNow()
    fun retrySearch() = search.retry()

    /** El buscador tiene el foco: la conexión con YouTube, abierta antes de la primera letra. */
    fun warmUpSearch() = search.warmUp()

    private var home: Job? = null

    /** La portada; con un ánimo elegido, la de ese ánimo (sus chips no cambian: siguen siendo los de la portada). */
    fun loadHome() {
        val chip = _state.value.chips.firstOrNull { it.title == _state.value.chip }
        _state.update { it.copy(homeError = null, shelves = null) }
        home?.cancel()
        home = scope.launch {
            // La portada, la de todos (éxitos, tendencias, lo nuevo): lo tuyo ya está en «Hecho con lo tuyo». Los ánimos, con tu cuenta.
            withContext(Dispatchers.IO) { YouTube.home(params = chip?.endpoint?.params, guest = chip == null) }
                .onSuccess { page ->
                    // Lo que ya salió en una estantería no se repite en la siguiente.
                    val seen = HashSet<String>()
                    val shelves = page.sections.mapNotNull { s ->
                        val items = s.items.filter { (it is SongItem || it is AlbumItem || it is PlaylistItem || it is ArtistItem) && seen.add(it.id) }
                        if (items.isEmpty()) null else Shelf(s.title, items)
                    }
                    // Los pódcast, no: Oto no los pone.
                    val chips = page.chips.orEmpty().filter { !it.title.equals("Podcasts", ignoreCase = true) && !it.title.equals("Pódcasts", ignoreCase = true) }
                    _state.update { s -> s.copy(shelves = shelves, chips = if (chip == null) chips else s.chips) }
                }
                .onFailure { e -> _state.update { it.copy(homeError = LoadProblem.noted("Explorar", e)) } }
        }
    }

    /** Tocar un ánimo lo elige; tocar el elegido vuelve a la portada de siempre. */
    fun onChip(title: String) {
        _state.update { it.copy(chip = if (it.chip == title) null else title) }
        loadHome()
    }

    /** Las canciones de un álbum, una lista o (las más oídas de) un artista, para ponerlas sin abrirlo. */
    suspend fun songsOf(item: YTItem): List<SongItem>? = loadForPlayback(item).songs?.takeIf { it.isNotEmpty() }

    suspend fun loadForPlayback(item: YTItem): Page.Remote = withContext(Dispatchers.IO) { load(item) }

    fun open(item: YTItem) {
        _state.update { it.copy(pages = it.pages + Page.Remote(item)) }
        fill(item)
    }

    /** «Reintentar» en una página que no cargó. */
    fun retryPage() {
        val failed = _state.value.pages.lastOrNull() as? Page.Remote ?: return
        if (failed.error == null) return
        _state.update { s -> s.copy(pages = s.pages.map { if (it === failed) Page.Remote(failed.item) else it }) }
        fill(failed.item)
    }

    private fun fill(item: YTItem) {
        val job = scope.launch {
            val loaded = withContext(Dispatchers.IO) { load(item) }
            _state.update { s ->
                s.copy(pages = s.pages.map { p -> if (p is Page.Remote && p.item == item && p.songs == null && p.error == null) loaded else p })
            }
        }
        openJobs[item] = job
        job.invokeOnCompletion { openJobs.remove(item, job) }
    }

    private val openJobs = java.util.concurrent.ConcurrentHashMap<YTItem, Job>()

    /**
     * Sin [id] (canciones guardadas sin él, p. ej. algunos Me gusta de Ariana Grande), se busca el
     * artista por su nombre: antes el nombre no se podía clicar.
     */
    fun openArtist(id: String, name: String) {
        if (id.isNotBlank()) { open(ArtistItem(id = id, title = name, thumbnail = null, shuffleEndpoint = null, radioEndpoint = null)); return }
        if (name.isBlank()) return
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                val items = YouTube.search(name, YouTube.SearchFilter.FILTER_ARTIST).getOrNull()?.items
                    ?.filterIsInstance<ArtistItem>()?.filter { !it.isProfile }.orEmpty()
                val want = io.github.iaguito22.oto.importer.Matcher.norm(name)
                items.firstOrNull { io.github.iaguito22.oto.importer.Matcher.norm(it.title) == want } ?: items.firstOrNull()
            }
            if (found != null) open(found)
        }
    }

    fun openLocal(id: String) = _state.update { it.copy(pages = it.pages + Page.Local(id)) }

    /** Las descargas, encima de lo que haya (o, si ya están arriba, nada). */
    fun openDownloads() = _state.update { if (it.pages.lastOrNull() == Page.Downloads) it else it.copy(pages = it.pages + Page.Downloads) }

    fun openLists(arranging: Boolean = false) = _state.update { s ->
        val top = s.pages.lastOrNull()
        if (top is Page.Lists) s.copy(pages = s.pages.dropLast(1) + Page.Lists(arranging)) else s.copy(pages = s.pages + Page.Lists(arranging))
    }

    fun openSmart(list: LocalPlaylist) = _state.update { it.copy(pages = it.pages + Page.Smart(list)) }
    fun openRecap(recap: io.github.iaguito22.oto.dj.Recap) = _state.update { it.copy(pages = it.pages + Page.Recap(recap)) }
    fun openDj() = _state.update { it.copy(pages = it.pages + Page.Dj) }

    fun openFolder(name: String) = _state.update { it.copy(pages = it.pages + Page.Folder(name)) }

    /** La carpeta abierta cambió de nombre: la página la sigue. */
    fun renameFolder(old: String, name: String) = _state.update { s ->
        s.copy(pages = s.pages.map { if (it is Page.Folder && it.name == old) Page.Folder(name) else it })
    }

    /** Atrás: la página anterior. */
    fun closeDetail() {
        var popped: Page? = null
        _state.update {
            popped = it.pages.lastOrNull()
            it.copy(pages = it.pages.dropLast(1))
        }
        (popped as? Page.Remote)?.let { openJobs.remove(it.item)?.cancel() }
    }

    fun closeAll() {
        openJobs.values.forEach { it.cancel() }
        openJobs.clear()
        _state.update { it.copy(pages = emptyList()) }
    }

    private suspend fun load(item: YTItem): Page.Remote {
        val r: Result<Page.Remote> = when (item) {
            is AlbumItem -> {
                val direct = if (item.playlistId.isNotBlank() && !item.browseId.contains("FEmusic_library_privately_owned_release_detail")) {
                    YouTube.albumSongs(item.playlistId, item).mapCatching { songs ->
                        check(songs.isNotEmpty())
                        Page.Remote(item, songs)
                    }
                } else null
                if (direct != null && direct.isSuccess) direct
                else YouTube.album(item.browseId).map { Page.Remote(item, it.songs) }
            }
            is PlaylistItem -> if (item.artistSongsEndpoint == null) {
                YouTube.playlist(item.id).map { Page.Remote(item, it.songs) }
            } else {
                loadArtistSongs(item)
            }
            is ArtistItem -> fetchArtist(item.id).map { page ->
                // Las canciones más oídas son la lista que se reproduce; el resto, carruseles como en Explorar.
                val top = page.sections.firstOrNull { s -> s.items.isNotEmpty() && s.items.all { it is SongItem } }
                val shelves = page.sections.filter { it !== top }.mapNotNull { s ->
                    val items = s.items.filter { it is SongItem || it is AlbumItem || it is PlaylistItem || it is ArtistItem }
                    if (items.isEmpty()) null else Shelf(s.title, items)
                }
                Page.Remote(
                    page.artist.copy(title = page.artist.title.ifEmpty { item.title }),
                    top?.items?.filterIsInstance<SongItem>().orEmpty(),
                    shelves,
                    rawArtist = page.artist,
                    sub = page.monthlyListenerCount ?: page.subscriberCountText,
                    allArtistSongs = top?.moreEndpoint?.let { endpoint ->
                        val name = page.artist.title.ifEmpty { item.title }
                        PlaylistItem(
                            id = endpoint.browseId.removePrefix("VL"),
                            title = "Canciones de $name",
                            author = Artist(name, page.artist.id),
                            songCountText = null,
                            thumbnail = page.artist.thumbnail ?: item.thumbnail,
                            playEndpoint = null,
                            shuffleEndpoint = null,
                            radioEndpoint = null,
                            artistSongsEndpoint = endpoint,
                        )
                    },
                )
            }
            else -> Result.success(Page.Remote(item, emptyList()))
        }
        return r.getOrElse { e -> Page.Remote(item, error = LoadProblem.noted(
            when (item) { is ArtistItem -> "Artista"; is AlbumItem -> "Álbum"; else -> "Lista" }, e,
        )) }
    }

    private suspend fun loadArtistSongs(item: PlaylistItem): Result<Page.Remote> = runCatching {
        val endpoint = requireNotNull(item.artistSongsEndpoint)
        val first = YouTube.artistItems(endpoint).getOrThrow()
        val songs = first.items.filterIsInstance<SongItem>().toMutableList()
        val seen = HashSet<String>()
        var continuation = first.continuation
        while (continuation != null && seen.add(continuation)) {
            val next = YouTube.artistItemsContinuation(continuation).getOrThrow()
            songs += next.items.filterIsInstance<SongItem>()
            continuation = next.continuation
        }
        Page.Remote(item, songs.distinctBy { it.id })
    }
}
