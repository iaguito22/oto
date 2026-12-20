package io.github.iaguito22.oto.playback

import android.os.Bundle
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaConstants
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.playlistArt
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.toSong
import kotlinx.coroutines.flow.first

/**
 * Lo que se ve en Android Auto (y en cualquier otro navegador de medios): Tu música (el DJ, Me gusta, tus carpetas y
 * listas, en el orden de la app) y las canciones recientes. Una canción tocada dentro de una lista lleva la lista en su id
 * ([inList]), para que suene la lista entera desde ella y no solo esa.
 */
class Library(
    private val prefs: Prefs,
    private val context: Context,
    /** Tus géneros para el DJ, de más a menos escuchado (ver [io.github.iaguito22.oto.dj.GenreStore.top]). */
    private val djGenres: suspend () -> List<String> = { emptyList() },
    /** Canciones descargadas disponibles sin conexión. */
    private val downloadedSongs: suspend () -> List<Heard> = { emptyList() },
) {
    fun root(): MediaItem = browsable(ROOT, "Oto")

    suspend fun children(parent: String): List<MediaItem> = when {
        parent == ROOT -> listOf(
            browsable(MUSIC, "Tu música", grid = true),
            browsable(DJ_MENU, "DJ"),
            browsable(DOWNLOADS, "Descargas"),
            browsable(RECENT, "Recientes"),
        )
        parent == MUSIC -> buildList {
            val liked = prefs.liked.first()
            add(browsable(LIST + LIKED_ID, "Me gusta", count(liked.size)))
            val lists = prefs.playlists.first()
            val pinned = prefs.pinned.first()
            // Como en la app: lo fijado delante; una carpeta va donde su primera lista.
            val shelf = lists.groupBy { it.folder ?: "\u0000" + it.id }.values.map { g ->
                val f = g.first().folder
                if (f == null) g.first().id to list(g.first())
                else "d:$f" to browsable(FOLDER + f, f, if (g.size == 1) "1 lista" else "${g.size} listas", grid = true)
            }
            val (top, rest) = shelf.partition { it.first in pinned }
            addAll((top + rest).map { it.second })
        }
        parent == DJ_MENU -> buildList {
            add(djItem(DJ, "DJ", "Temas completos y mezclas largas"))
            add(djItem(DJ_ADHD, "DJ rápido", "Unos 42 s por canción"))
            djGenres().forEach { g -> add(djItem(DJ_GENRE + g, g, "Mezcla por género")) }
        }
        parent == DOWNLOADS -> {
            val songs = downloadedSongs()
            if (songs.isEmpty()) listOf(browsable(DOWNLOADS_EMPTY, "Aún no tienes descargas", "Descarga listas en el móvil para oírlas sin cobertura"))
            else listOf(action(DOWNLOADS_ID, false), action(DOWNLOADS_ID, true)) + songs.map { song(it, DOWNLOADS_ID) }
        }
        parent == RECENT -> prefs.history.first().map { song(it, RECENT_ID) }
        parent.startsWith(FOLDER) -> prefs.playlists.first().filter { it.folder == parent.removePrefix(FOLDER) }.map(::list)
        parent.startsWith(LIST) -> songsOf(parent.removePrefix(LIST))?.let { (id, songs) ->
            if (songs.isEmpty()) emptyList() else listOf(action(id, false), action(id, true)) + songs.map { song(it, id) }
        }.orEmpty()
        else -> emptyList()
    }

    /** Lo que suena al tocar [item]: la lista entera desde ella si viene de una; si no, null (suena sola, con radio). */
    suspend fun expand(item: MediaItem): Pair<List<MediaItem>, Int>? {
        listAction(item.mediaId)?.let { (id, _) ->
            val songs = songsOf(id)?.second.orEmpty()
            if (songs.isEmpty()) return null
            return songs.map { it.toSong().toMediaItem() } to 0
        }
        val (listId, songId) = inList(item.mediaId) ?: return null
        val songs = (if (listId == RECENT_ID) prefs.history.first() else songsOf(listId)?.second) ?: return null
        val at = songs.indexOfFirst { it.id == songId }.coerceAtLeast(0)
        return songs.map { it.toSong().toMediaItem() } to at
    }

    suspend fun search(query: String): List<MediaItem> =
        YouTube.search(query, YouTube.SearchFilter.FILTER_SONG).getOrNull()?.items.orEmpty()
            .filterIsInstance<SongItem>().take(SEARCH_MAX).map { it.toMediaItem().withCarArtwork() }

    /** El coche no carga carátulas de internet: pasan por [CarArtworkProvider]. Al sonar se recupera la original. */
    private fun MediaItem.withCarArtwork(): MediaItem {
        val art = mediaMetadata.artworkUri?.toString()
        val cover = art?.takeIf { it.isNotBlank() }?.let { CarArtworkProvider.uri(context, it) }
            ?: CarArtworkProvider.tileUri(context, CarTile.Track)
        return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setArtworkUri(cover).build()).build()
    }

    private suspend fun songsOf(id: String): Pair<String, List<Heard>>? = when (id) {
        LIKED_ID -> id to prefs.liked.first()
        DOWNLOADS_ID -> id to downloadedSongs()
        else -> prefs.playlists.first().firstOrNull { it.id == id }?.let { it.id to it.songs }
    }

    private fun list(l: LocalPlaylist) = browsable(LIST + l.id, l.name, count(l.songs.size), playlistArt(l.songs))

    private fun song(h: Heard, listId: String): MediaItem {
        val base = h.toSong().toMediaItem()
        // Solo el navegador usa la URI local. Al reproducir, expand() recupera la portada original.
        val cover = h.artwork?.takeIf { it.isNotBlank() }?.let { CarArtworkProvider.uri(context, it) }
            ?: CarArtworkProvider.tileUri(context, CarTile.Track)
        val metadata = base.mediaMetadata.buildUpon()
            .setSubtitle(base.mediaMetadata.artist)
            .setArtworkUri(cover)
            .build()
        return base.buildUpon().setMediaId(IN + listId + SEP + h.id).setMediaMetadata(metadata).build()
    }

    private fun djItem(id: String, title: String, subtitle: String): MediaItem {
        val tile = when (id) {
            DJ -> CarTile.Mix
            DJ_ADHD -> CarTile.ShortMix
            else -> CarTile.Genre
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(title).setSubtitle(subtitle).setIsPlayable(true).setIsBrowsable(false)
            .setArtworkUri(CarArtworkProvider.tileUri(context, tile))
            .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
            .setExtras(Bundle().apply {
                putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, if (tile == CarTile.Genre) "Tus géneros" else "Modos DJ")
            }).build()
        return MediaItem.Builder().setMediaId(id).setMediaMetadata(metadata).build()
    }

    private fun action(id: String, shuffle: Boolean) = MediaItem.Builder()
        .setMediaId((if (shuffle) SHUFFLE else PLAY) + id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(if (shuffle) "Aleatorio" else "Reproducir")
            .setArtworkUri(CarArtworkProvider.tileUri(context, if (shuffle) CarTile.Shuffle else CarTile.Play))
            .setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST).build())
        .build()

    private fun browsable(id: String, title: String, subtitle: String? = null, art: List<String> = emptyList(), grid: Boolean = false) = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setArtworkUri(when {
                    id == ROOT -> null
                    id == MUSIC -> CarArtworkProvider.tileUri(context, CarTile.Library)
                    id == DJ_MENU -> CarArtworkProvider.tileUri(context, CarTile.DjTab)
                    id == DOWNLOADS -> CarArtworkProvider.tileUri(context, CarTile.DownloadsTab)
                    id == DOWNLOADS_EMPTY -> CarArtworkProvider.tileUri(context, CarTile.Downloads)
                    id == RECENT -> CarArtworkProvider.tileUri(context, CarTile.Recent)
                    id == LIST + LIKED_ID -> CarArtworkProvider.tileUri(context, CarTile.Likes)
                    id.startsWith(FOLDER) -> CarArtworkProvider.tileUri(context, CarTile.Folder)
                    art.isNotEmpty() -> CarArtworkProvider.playlistUri(context, art)
                    else -> CarArtworkProvider.tileUri(context, CarTile.Playlist)
                })
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(if (id.startsWith(FOLDER) || id == MUSIC || id == DJ_MENU || id == DOWNLOADS || id == RECENT || id == ROOT) MediaMetadata.MEDIA_TYPE_FOLDER_MIXED else MediaMetadata.MEDIA_TYPE_PLAYLIST)
                .setExtras(Bundle().apply {
                    if (grid) putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
                    putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
                })
                .build(),
        )
        .build()

    private fun count(n: Int) = if (n == 1) "1 canción" else "$n canciones"

    companion object {
        const val ROOT = "root"
        const val MUSIC = "music"
        const val DOWNLOADS = "downloads"
        const val RECENT = "recent"
        const val DJ = "dj"
        const val DJ_MENU = "djmenu"
        private const val DJ_ADHD = "dj|adhd"
        private const val DJ_CLUB = "dj|club"
        private const val DJ_GENRE = "dj|g|"
        private const val LIST = "list:"
        private const val FOLDER = "folder:"
        private const val IN = "in|"
        private const val PLAY = "play|"
        private const val SHUFFLE = "shuffle|"
        private const val SEP = "|"
        private const val RECENT_ID = "recent"
        private const val DOWNLOADS_ID = "downloads"
        private const val DOWNLOADS_EMPTY = "downloads:empty"
        private const val SEARCH_MAX = 30

        /** La carpeta del coche que enseña la lista [id] (también Me gusta). */
        fun listParent(id: String) = LIST + id

        /** La carpeta del coche que enseña la carpeta de listas [name]. */
        fun folderParent(name: String) = FOLDER + name

        /** Lo que pide una entrada del DJ: modo y género (null: todo). null si no es del DJ. */
        fun djRequest(mediaId: String): Pair<io.github.iaguito22.oto.dj.DjMode, String?>? = when {
            mediaId == DJ -> io.github.iaguito22.oto.dj.DjMode.Club to null
            mediaId == DJ_ADHD -> io.github.iaguito22.oto.dj.DjMode.Adhd to null
            mediaId == DJ_CLUB -> io.github.iaguito22.oto.dj.DjMode.Club to null
            mediaId.startsWith(DJ_GENRE) && mediaId.length > DJ_GENRE.length ->
                io.github.iaguito22.oto.dj.DjMode.Club to mediaId.removePrefix(DJ_GENRE)
            else -> null
        }

        fun listAction(mediaId: String): Pair<String, Boolean>? = when {
            mediaId.startsWith(PLAY) && mediaId.length > PLAY.length -> mediaId.removePrefix(PLAY) to false
            mediaId.startsWith(SHUFFLE) && mediaId.length > SHUFFLE.length -> mediaId.removePrefix(SHUFFLE) to true
            else -> null
        }

        /** «in|lista|canción» → (lista, canción). */
        fun inList(mediaId: String): Pair<String, String>? {
            if (!mediaId.startsWith(IN)) return null
            val rest = mediaId.removePrefix(IN)
            val cut = rest.lastIndexOf(SEP).takeIf { it > 0 } ?: return null
            return rest.substring(0, cut) to rest.substring(cut + 1)
        }
    }
}
