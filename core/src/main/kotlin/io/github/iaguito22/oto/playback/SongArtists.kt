package io.github.iaguito22.oto.playback

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.Album
import com.metrolist.innertube.models.SongItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Los artistas de una canción, uno a uno. Las listas guardadas y el espejo del otro dispositivo solo traen los nombres
 * juntos («A, B») y el id del primero: se separan al momento y se piden a YouTube los de verdad (hay nombres con coma,
 * como «Tyler, The Creator»), para que cada artista abra su página. Con ellos viene el álbum, que esas listas tampoco
 * guardan: con una sola petición se saben las dos cosas.
 */
object SongArtists {
    /** Un solo artista con nombres juntos o sin id: falta saber quién es quién. */
    fun needsLookup(artists: List<Pair<String, String?>>): Boolean =
        artists.size == 1 && (artists[0].second == null || ", " in artists[0].first)

    /** «A, B» → A (con el id que hubiera, que es el del primero) y B. */
    fun split(artists: List<Pair<String, String?>>): List<Pair<String, String?>> {
        val one = artists.singleOrNull() ?: return artists
        val names = one.first.split(", ").map(String::trim).filter { it.isNotEmpty() }
        if (names.size < 2) return artists
        return names.mapIndexed { i, n -> n to one.second.takeIf { i == 0 } }
    }

    /** Adónde se puede ir desde el menú de una canción: todos sus artistas, salvo aquel en cuya página ya estás ([here]). */
    fun links(own: List<Pair<String, String?>>, looked: List<Pair<String, String?>>?, here: String?): List<Pair<String, String?>> =
        (looked?.takeIf { needsLookup(own) } ?: split(own))
            .filter { (name, id) -> name.isNotBlank() && (id == null || id != here) }
            .distinctBy { it.second ?: it.first }

    /** Lo que YouTube dice de una canción: sus artistas y su álbum. */
    data class Details(val artists: List<Pair<String, String?>>, val album: Album?) {
        /** Los artistas, si al menos uno tiene página. */
        val linked get() = artists.takeIf { l -> l.any { it.second != null } }
    }

    internal fun detailsOf(song: SongItem) = Details(
        song.artists.filter { it.name.isNotBlank() }.map { it.name to it.id },
        // En los vídeos ese hueco lo ocupa otra cosa: solo vale lo que es un álbum.
        song.album?.takeIf { it.id.startsWith("MPRE") },
    )

    /** Las ya pedidas a YouTube: volver a una no repite la petición. */
    private val found = object : LinkedHashMap<String, Details>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Details>?) = size > 64
    }

    fun knownDetails(songId: String?): Details? = songId?.let { synchronized(found) { found[it] } }

    /** null: sin red, o YouTube no la conoce. */
    suspend fun details(songId: String): Details? = knownDetails(songId)
        ?: withContext(Dispatchers.IO) { YouTube.queue(listOf(songId)).getOrNull()?.firstOrNull() }
            ?.let(::detailsOf)?.also { synchronized(found) { found[songId] = it } }

    fun known(songId: String?): List<Pair<String, String?>>? = knownDetails(songId)?.linked

    /** Los artistas de [songId] según YouTube, o null si no los da (sin red, canción retirada). */
    suspend fun lookup(songId: String): List<Pair<String, String?>>? = details(songId)?.linked
}
