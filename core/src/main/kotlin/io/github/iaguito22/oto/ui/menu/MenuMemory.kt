package io.github.iaguito22.oto.ui.menu

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.OtoDirs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val RECENTS = stringPreferencesKey("recents")
private val PLAYED = stringPreferencesKey("lists_played")
private val LISTS_SORT = stringPreferencesKey("lists_sort")

/**
 * Lo que recuerda el Menú y nada más necesita: lo buscado hace poco y cuándo sonó por última vez cada lista o carpeta.
 * En su propio DataStore: no se mezcla con Prefs ni con las listas.
 */
class MenuMemory internal constructor(private val menuStore: DataStore<Preferences>) {

    /** Lo último buscado o abierto desde la búsqueda, lo más reciente primero. */
    val recents: Flow<List<Recent>> = menuStore.data.map { it[RECENTS] }.distinctUntilChanged().map(::decodeRecents)

    /** Lo buscado entra arriba; si ya estaba (el mismo texto o lo mismo abierto), sube. */
    suspend fun remember(r: Recent) = rememberAll(listOf(r))

    suspend fun rememberSearch(q: String, item: YTItem?) {
        val query = Recent.query(q).takeIf { it.title.length >= 2 }
        rememberAll(listOfNotNull(query, item?.let(Recent::of)))
    }

    private suspend fun rememberAll(entries: List<Recent>) {
        if (entries.isEmpty()) return
        menuStore.edit { p ->
            var history = decodeRecents(p[RECENTS])
            for (r in entries) {
                // La consulta puede expulsar el resultado que se abre a continuación.
                val key = r.key
                history = (listOf(r) + history.filter { it.key != key }).take(RECENTS_SIZE)
            }
            p[RECENTS] = encodeRecents(history)
        }
    }

    suspend fun forget(r: Recent) {
        menuStore.edit { p -> p[RECENTS] = encodeRecents(decodeRecents(p[RECENTS]).filter { it.key != r.key }) }
    }

    /** Cuándo sonó cada lista ([LocalPlaylist.id]) o carpeta («d:» + nombre, como al fijarla), en ms. */
    val played: Flow<Map<String, Long>> = menuStore.data.map { it[PLAYED] }.distinctUntilChanged().map { s ->
        s?.let { runCatching { JSONObject(it).let { o -> o.keys().asSequence().associateWith { k -> o.getLong(k) } } }.getOrNull() }.orEmpty()
    }

    suspend fun markPlayed(key: String, at: Long) {
        menuStore.edit { p ->
            val o = p[PLAYED]?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
            p[PLAYED] = o.put(key, at).toString()
        }
    }

    /** Cómo se ordena «Todas tus listas». */
    val listsSort: Flow<ListsSort> = menuStore.data.map { it[LISTS_SORT] }.distinctUntilChanged().map { raw ->
        ListsSort.entries.firstOrNull { it.name == raw } ?: ListsSort.Recent
    }

    suspend fun setListsSort(sort: ListsSort) {
        menuStore.edit { it[LISTS_SORT] = sort.name }
    }

    private fun encodeRecents(list: List<Recent>) = JSONArray().apply {
        list.forEach { r -> put(JSONObject().put("k", r.kind.name).put("id", r.id).put("t", r.title).put("s", r.sub).put("i", r.art).put("x", r.extra)) }
    }.toString()

    private fun decodeRecents(s: String?): List<Recent> = runCatching {
        val a = JSONArray(s ?: return emptyList())
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val kind = Recent.Kind.entries.firstOrNull { it.name == o.optString("k") } ?: return@mapNotNull null
            Recent(kind, o.optString("id"), o.optString("t"), o.optString("s").ifEmpty { null }, o.optString("i").ifEmpty { null }, o.optString("x").ifEmpty { null })
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val RECENTS_SIZE = 8

        @Volatile private var instance: MenuMemory? = null

        fun of(@Suppress("UNUSED_PARAMETER") context: Any? = null): MenuMemory = instance ?: synchronized(this) {
            instance ?: MenuMemory(OtoDirs.dataStore("oto_menu")).also { instance = it }
        }
    }
}

enum class ListsSort(val label: String) { Recent("Recientes"), Name("A–Z"), Custom("Tu orden") }

/**
 * Una búsqueda ([Kind.Query], el texto en [title]) o algo abierto desde ella (un artista, un álbum o una lista).
 * [extra]: la playlist de un álbum (para compartirlo al volver a abrirlo).
 */
data class Recent(val kind: Kind, val id: String, val title: String, val sub: String? = null, val art: String? = null, val extra: String? = null) {
    enum class Kind { Query, Artist, Album, Playlist }

    val key get() = if (kind == Kind.Query) "q:" + title.trim().lowercase() else id

    /** Qué es, para la línea de abajo (null: una búsqueda). */
    val label: String? get() = when (kind) {
        Kind.Query -> null
        Kind.Artist -> "Artista"
        Kind.Album -> listOfNotNull("Álbum", sub).joinToString(" · ")
        Kind.Playlist -> listOfNotNull("Lista", sub).joinToString(" · ")
    }

    /** Lo abierto, como YouTube lo dio (con lo justo para volver a abrirlo). */
    fun item(): YTItem? = when (kind) {
        Kind.Query -> null
        Kind.Artist -> ArtistItem(id = id, title = title, thumbnail = art, shuffleEndpoint = null, radioEndpoint = null)
        Kind.Album -> AlbumItem(browseId = id, playlistId = extra.orEmpty(), title = title, artists = sub?.let { listOf(Artist(it, null)) }, thumbnail = art.orEmpty())
        Kind.Playlist -> PlaylistItem(
            id = id, title = title, author = sub?.let { Artist(it, null) }, songCountText = null, thumbnail = art,
            playEndpoint = null, shuffleEndpoint = null, radioEndpoint = null,
        )
    }

    companion object {
        fun query(q: String) = Recent(Kind.Query, "", q.trim())

        fun of(item: YTItem): Recent? = when (item) {
            is ArtistItem -> Recent(Kind.Artist, item.id, item.title, null, item.thumbnail)
            is AlbumItem -> Recent(Kind.Album, item.browseId, item.title, item.artists?.joinToString { it.name }?.ifEmpty { null }, item.thumbnail, item.playlistId)
            is PlaylistItem -> Recent(Kind.Playlist, item.id, item.title, item.author?.name, item.thumbnail)
            else -> null
        }
    }
}
