package io.github.iaguito22.oto.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsQuery
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.importer.Matcher
import io.github.iaguito22.oto.playback.NowPlaying
import io.github.iaguito22.oto.ui.menu.SongFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import timber.log.Timber
import io.github.iaguito22.oto.Shelved
import io.github.iaguito22.oto.shelfOf

private fun Heard.searchText() = "$title $artist"

/**
 * Las canciones de una lista que contienen todo lo escrito, en el título o el artista. Cada una conserva su puesto en
 * la lista entera: al pulsarla, suena desde ahí.
 */
internal fun findInList(songs: List<Heard>, query: String): List<IndexedValue<Heard>> {
    val filter = SongFilter(query)
    val all = songs.withIndex().toList()
    return if (filter.blank) all else all.filter { filter.matches(it.value.searchText()) }
}

/**
 * Índice de una lista ya normalizada para buscar en cada tecla sin volver a pasar cada canción por [Matcher.norm].
 * Se crea una vez por lista (p. ej. con `remember(shown)`); la normalización es perezosa para no pagar nada mientras
 * la lupa esté cerrada o vacía.
 */
internal class PreparedListSearch(songs: List<Heard>, private val normalize: (String) -> String = Matcher::norm) {
    private val entries: List<IndexedValue<Heard>> = songs.withIndex().toList()
    private val norm: Array<String> by lazy(LazyThreadSafetyMode.NONE) {
        Array(entries.size) { i -> normalize(entries[i].value.searchText()) }
    }

    fun find(query: String): List<IndexedValue<Heard>> {
        val filter = SongFilter(query)
        if (filter.blank) return entries
        if (filter.literal) return entries.filter { filter.matches(it.value.searchText()) }
        val indexed = norm
        return entries.filterIndexed { i, _ -> filter.matchesNorm(indexed[i]) }
    }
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
        if (!active || id == null) return@LaunchedEffect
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
        if (active && id != null) store.updates.collect { changed ->
            if (changed == id) runCatching { store.get(LyricsQuery(id, now.title, now.artist, now.album, now.durationMs)).lyrics }
                .onFailure { if (it is CancellationException) throw it }.getOrNull()?.let { state = RemoteLyrics(it, false) }
        }
    }
    return state
}

private const val NO_DURATION_MS = 2_500L
