package io.github.iaguito22.oto.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.importer.Matcher
import io.github.iaguito22.oto.importer.songKey
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsQuery
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.playback.NowPlaying
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import timber.log.Timber
import io.github.iaguito22.oto.Shelved
import io.github.iaguito22.oto.shelfOf

/** Lo escrito, palabra a palabra: sin tildes, mayúsculas ni signos. */
private class SongFilter(query: String) {
    private val raw = query.trim()
    private val words = Matcher.norm(raw).split(' ').filter { it.isNotEmpty() }
    val blank get() = raw.isEmpty()
    fun matches(text: String): Boolean =
        if (words.isEmpty()) text.contains(raw, ignoreCase = true) else Matcher.norm(text).let { t -> words.all { it in t } }
}

/**
 * Las canciones de una lista que contienen todo lo escrito, en el título o el artista. Cada una conserva su puesto en
 * la lista entera: al pulsarla, suena desde ahí.
 */
internal fun findInList(songs: List<Heard>, query: String): List<IndexedValue<Heard>> {
    val filter = SongFilter(query)
    val all = songs.withIndex().toList()
    return if (filter.blank) all else all.filter { filter.matches("${it.value.title} ${it.value.artist}") }
}

/** Una canción tuya encontrada al buscar y dónde la tienes. */
internal data class OwnSong(val song: Heard, val where: String)

/** Con menos letras casi todo coincide y solo estorbaría. */
private const val OWN_MIN_QUERY = 2
internal const val OWN_SONGS = 3

/**
 * Tus canciones que coinciden con la búsqueda, sin repetir y pocas: primero las que empiezan por lo escrito, luego las
 * que lo llevan en el título y al final las del artista.
 */
internal fun ownSongs(query: String, liked: LocalPlaylist, lists: List<LocalPlaylist>, limit: Int = OWN_SONGS): List<OwnSong> {
    if (query.trim().length < OWN_MIN_QUERY) return emptyList()
    val filter = SongFilter(query)
    val wanted = Matcher.norm(query)
    val found = LinkedHashMap<String, Pair<Heard, MutableList<String>>>()
    for (list in listOf(liked) + lists) for (song in list.songs) {
        if (!filter.matches("${song.title} ${song.artist}")) continue
        val places = found.getOrPut(songKey(song.title, song.artist)) { song to mutableListOf() }.second
        if (list.name !in places) places += list.name
    }
    fun rank(song: Heard): Int {
        val title = Matcher.norm(song.title)
        return when { title.startsWith(wanted) -> 0; filter.matches(song.title) -> 1; else -> 2 }
    }
    return found.values.sortedBy { rank(it.first) }.take(limit).map { (song, places) ->
        OwnSong(song, places.first() + when (val more = places.size - 1) { 0 -> ""; else -> " y $more más" })
    }
}

internal fun SongItem.sameSong(h: Heard) = id == h.id || songKey(title, artists.joinToString { it.name }) == songKey(h.title, h.artist)

/**
 * Lo tuyo y lo de YouTube sin repetir canciones: si el mejor resultado ya es tuyo, sale una vez, en su tarjeta grande y
 * con su lista ([Merged.topWhere]); las demás repetidas se quitan de los resultados.
 */
internal data class Merged(val own: List<OwnSong>, val results: List<YTItem>, val topWhere: String?)

internal fun mergeOwn(own: List<OwnSong>, results: List<YTItem>, topCard: Boolean): Merged {
    val top = (results.firstOrNull() as? SongItem)?.takeIf { topCard }
    val topOwn = top?.let { t -> own.firstOrNull { t.sameSong(it.song) } }
    val rest = own.filter { it !== topOwn }
    return Merged(rest, results.filterIndexed { i, item -> i == 0 && topCard || item !is SongItem || rest.none { item.sameSong(it.song) } }, topOwn?.where)
}

/** El panel izquierdo: las fijadas, en el orden de «Tu música»; debajo, el resto por uso y al final las carpetas vacías. */
internal fun railOrder(playlists: List<LocalPlaylist>, folders: Set<String>, recent: List<String>, pinned: Set<String>): Pair<List<Shelved>, List<Shelved>> {
    val top = shelfOf(playlists, folders).filter { it.key in pinned }
    val ranks = recent.withIndex().associate { it.value to it.index }
    val (empty, filled) = shelfOf(playlists.sortedBy { ranks[it.id] ?: Int.MAX_VALUE }, folders)
        .filter { it.key !in pinned }.partition { it.lists.isEmpty() }
    return top to filled + empty
}

internal data class RemoteLyrics(val lyrics: Lyrics?, val loading: Boolean)

/**
 * La letra de lo que suena en el móvil, buscada desde el PC: el enlace ya dice qué canción es y por dónde va. Solo se
 * pide con la letra abierta ([active]). Usa la misma caché que las canciones del PC.
 */
@Composable
internal fun rememberRemoteLyrics(store: LyricsStore, now: NowPlaying?, active: Boolean): RemoteLyrics {
    val id = now?.id
    var state by remember(store, id) {
        val ready = id?.let(store::peek)
        mutableStateOf(RemoteLyrics(ready, loading = id != null && ready == null))
    }
    // La duración puede llegar un instante después que la canción, y ayuda a elegir la letra correcta.
    val known = (now?.durationMs ?: 0L) > 0L
    LaunchedEffect(store, id, known, active) {
        if (!active || id == null || now == null) return@LaunchedEffect
        if (!known) delay(NO_DURATION_MS)
        val query = LyricsQuery(id, now.title, now.artist, now.album, now.durationMs)
        try {
            for (wait in listOf(0L, 20_000L, 90_000L)) {
                delay(wait)
                val fetched = store.get(query)
                val better = fetched.lyrics
                if (state.loading || better is Lyrics.Synced || state.lyrics !is Lyrics.Synced && better != null) state = RemoteLyrics(better, false)
                if (fetched.final) break
            }
            store.repairNetEaseSpacing(query, state.lyrics)?.let { state = RemoteLyrics(it, false) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "No se pudo buscar la letra de lo que suena en el móvil")
            state = state.copy(loading = false)
        }
    }
    // «Esta no es la letra», o lo mismo elegido en el móvil: se vuelve a mirar.
    LaunchedEffect(store, id, active) {
        if (active && id != null && now != null) store.updates.collect { changed ->
            if (changed == id) runCatching { store.get(LyricsQuery(id, now.title, now.artist, now.album, now.durationMs)).lyrics }
                .onFailure { if (it is CancellationException) throw it }.getOrNull()?.let { state = RemoteLyrics(it, false) }
        }
    }
    return state
}

private const val NO_DURATION_MS = 2_500L
