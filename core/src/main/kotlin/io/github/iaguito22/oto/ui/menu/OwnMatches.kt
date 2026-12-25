package io.github.iaguito22.oto.ui.menu

import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.importer.Matcher
import io.github.iaguito22.oto.importer.songKey

/** Lo escrito, palabra a palabra: sin tildes, mayúsculas ni signos. */
class SongFilter(query: String) {
    private val raw = query.trim()
    private val words = Matcher.norm(raw).split(' ').filter { it.isNotEmpty() }
    val blank get() = raw.isEmpty()
    val literal get() = !blank && words.isEmpty()
    fun matches(text: String): Boolean = if (words.isEmpty()) text.contains(raw, ignoreCase = true) else matchesNorm(Matcher.norm(text))

    /** [norm]: ya pasado por [Matcher.norm]. */
    fun matchesNorm(norm: String): Boolean = words.isNotEmpty() && words.all { it in norm }
}

/** Una canción tuya encontrada al buscar y dónde la tienes. */
data class OwnSong(val song: Heard, val where: String)

/** Un artista del que tienes [songs] canciones guardadas. */
data class OwnArtist(val name: String, val id: String, val artwork: String?, val songs: Int)

/** Lo que sale al momento al buscar, sin pasar por YouTube. */
data class OwnMatches(
    val recents: List<Recent> = emptyList(),
    val artist: OwnArtist? = null,
    val lists: List<LocalPlaylist> = emptyList(),
    val songs: List<OwnSong> = emptyList(),
) {
    val isEmpty: Boolean get() = recents.isEmpty() && artist == null && lists.isEmpty() && songs.isEmpty()
}

const val OWN_SONGS = 3
private const val OWN_LISTS = 3
private const val OWN_RECENTS = 2
/** Entre todo, como mucho: el primer resultado de YouTube tiene que seguir a la vista. En el móvil, con el teclado, caben menos. */
const val OWN_ROWS = 6
const val OWN_ROWS_PHONE = 3

/**
 * Tus canciones y artistas, ya normalizados, para buscar en ellos en cada letra. Se hace una vez al empezar a buscar y
 * se suelta al salir del buscador.
 */
class OwnIndex(liked: LocalPlaylist?, private val lists: List<LocalPlaylist>) {
    private class Entry(val song: Heard, val title: String, val all: String, val places: MutableList<String>)
    private class Band(val name: String, val norm: String, var id: String, var artwork: String?, var songs: Int)

    private val songs: List<Entry>
    private val artists: List<Band>

    init {
        val found = LinkedHashMap<String, Entry>()
        val bands = LinkedHashMap<String, Band>()
        for (list in listOfNotNull(liked) + lists) for (song in list.songs) {
            val entry = found.getOrPut(songKey(song.title, song.artist)) {
                val name = song.artist.substringBefore(", ").substringBefore(" & ").trim()
                val norm = Matcher.norm(name)
                if (norm.isNotEmpty()) bands.getOrPut(norm) { Band(name, norm, "", null, 0) }.let {
                    it.songs++
                    if (it.id.isEmpty()) it.id = song.artistId.orEmpty()
                    if (it.artwork == null) it.artwork = song.artwork
                }
                Entry(song, Matcher.norm(song.title), Matcher.norm("${song.title} ${song.artist}"), ArrayList(1))
            }
            if (list.name !in entry.places) entry.places += list.name
        }
        songs = found.values.toList()
        artists = bands.values.sortedByDescending { it.songs }
    }

    /**
     * Pocas y sin repetir: primero las que empiezan por lo escrito, luego las que lo llevan en el título y al final las
     * del artista. Con una sola letra, solo las que empiezan por ella: con las demás casi todo coincide.
     */
    fun songs(query: String, limit: Int = OWN_SONGS): List<OwnSong> {
        val filter = SongFilter(query)
        if (filter.blank) return emptyList()
        val wanted = Matcher.norm(query)
        // Solo signos («+»): se compara tal cual.
        if (wanted.isEmpty()) return songs.asSequence().filter { filter.matches(it.song.title) }.take(limit).map(::own).toList()
        val best = List(3) { ArrayList<Entry>(limit) }
        for (e in songs) {
            val rank = when {
                e.title.startsWith(wanted) -> 0
                wanted.length < 2 -> continue
                !filter.matchesNorm(e.all) -> continue
                filter.matchesNorm(e.title) -> 1
                else -> 2
            }
            if (best[rank].size < limit) best[rank] += e
            if (best[0].size == limit) break
        }
        return best.flatten().take(limit).map(::own)
    }

    private fun own(e: Entry) = OwnSong(e.song, e.places.first() + when (val more = e.places.size - 1) { 0 -> ""; else -> " y $more más" })

    /** Todo lo tuyo que responde a [query] con el filtro [f]; en «Todo», [rows] filas como mucho. */
    fun find(query: String, f: Filter, recents: List<Recent> = emptyList(), rows: Int = OWN_ROWS): OwnMatches {
        val q = query.trim()
        val wanted = Matcher.norm(q)
        if (q.isEmpty()) return OwnMatches()
        fun starts(text: String) = wanted.isNotEmpty() && Matcher.norm(text).let { it.startsWith(wanted) || " $wanted" in it }
        val all = f == Filter.All
        val artist = if (all || f == Filter.Artists) artists.firstOrNull { it.norm.startsWith(wanted) && wanted.isNotEmpty() }?.let { OwnArtist(it.name, it.id, it.artwork, it.songs) } else null
        val mine = when {
            f == Filter.Lists -> lists.filter { it.name.contains(q, true) }
            // Con una letra casi todas la llevan: las que empiezan por ella.
            all -> lists.filter { if (q.length < 2) starts(it.name) else it.name.contains(q, true) }.sortedByDescending { it.name.startsWith(q, true) }.take(OWN_LISTS)
            else -> emptyList()
        }
        val before = if (all) recents.filter { r ->
            starts(r.title) && Matcher.norm(r.title) != wanted && (artist == null || r.kind != Recent.Kind.Artist || Matcher.norm(r.title) != Matcher.norm(artist.name))
        }.take(OWN_RECENTS) else emptyList()
        val songs = if (all) songs(q, minOf(OWN_SONGS, (rows + 1) / 2)) else if (f == Filter.Songs) songs(q) else emptyList()
        if (!all) return OwnMatches(before, artist, mine, songs)
        var room = rows - (if (artist != null) 1 else 0) - songs.size
        val someLists = mine.take(room).also { room -= it.size }
        return OwnMatches(before.take(room), artist, someLists, songs)
    }
}

fun ownSongs(query: String, liked: LocalPlaylist, lists: List<LocalPlaylist>, limit: Int = OWN_SONGS): List<OwnSong> = OwnIndex(liked, lists).songs(query, limit)

fun SongItem.sameSong(h: Heard) = id == h.id || songKey(title, artists.joinToString { it.name }) == songKey(h.title, h.artist)

/**
 * Lo tuyo y lo de YouTube sin repetir: si el mejor resultado ya es tuyo, sale una vez, en su tarjeta grande y con su
 * lista ([Merged.topWhere]); lo demás repetido se quita de los resultados.
 */
data class Merged(val own: OwnMatches, val results: List<YTItem>, val topWhere: String?)

/** [hold]: hay alguien señalando lo tuyo, así que no se quita ninguna fila aunque la tarjeta grande la repita. */
fun mergeOwn(own: OwnMatches, results: List<YTItem>, topCard: Boolean, hold: Boolean = false): Merged {
    val top = results.firstOrNull()?.takeIf { topCard }
    fun same(item: YTItem, a: OwnArtist) = item is ArtistItem && (item.id == a.id || Matcher.norm(item.title) == Matcher.norm(a.name))
    val topOwn = (top as? SongItem)?.let { t -> own.songs.firstOrNull { t.sameSong(it.song) } }
    val left = if (hold) own else own.copy(
        songs = own.songs.filter { it !== topOwn },
        artist = own.artist?.takeUnless { top != null && same(top, it) },
        recents = own.recents.filter { r -> top == null || r.kind == Recent.Kind.Query || r.id != top.id },
    )
    val shown = results.filterIndexed { i, item ->
        i == 0 && topCard || left.songs.none { item is SongItem && item.sameSong(it.song) } && left.artist?.let { same(item, it) } != true
    }
    return Merged(left, shown, topOwn?.where)
}
