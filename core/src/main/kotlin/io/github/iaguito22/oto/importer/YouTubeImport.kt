package io.github.iaguito22.oto.importer

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.account.OTO_LIST_NOTE
import io.github.iaguito22.oto.account.OTO_MANIFEST_TITLE
import io.github.iaguito22.oto.toHeard
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.URI
import java.net.URLDecoder

/**
 * Un enlace de YouTube o YouTube Music: una canción ([video]), una lista ([list]) o las dos («watch?v=…&list=…», lo que
 * sale al compartir una canción desde una lista). Las mezclas automáticas («RD…») no cuentan como lista: no son tuyas
 * ni de nadie, cambian cada vez.
 */
data class YouTubeLink(val video: String?, val list: String?) {
    companion object {
        private val VIDEO = Regex("""[A-Za-z0-9_-]{11}""")
        private val LIST = Regex("""[A-Za-z0-9_-]{2,}""")
        private const val OFFICIAL = "RDCLAK5uy_"
        private val HOSTS = setOf("youtube.com", "m.youtube.com", "www.youtube.com", "music.youtube.com", "youtu.be", "www.youtu.be")

        fun parse(text: String): YouTubeLink? {
            val raw = text.trim()
            if (raw.isEmpty() || raw.any { it.isWhitespace() }) return null
            val uri = runCatching { URI(if (raw.contains("://")) raw else "https://$raw") }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (host !in HOSTS) return null
            val path = uri.rawPath.orEmpty().trimEnd('/')
            val query = uri.rawQuery.orEmpty().split('&').mapNotNull { p ->
                val i = p.indexOf('=')
                if (i <= 0) null else p.substring(0, i) to runCatching { URLDecoder.decode(p.substring(i + 1), "UTF-8") }.getOrDefault("")
            }.toMap()
            val segments = path.split('/').filter { it.isNotEmpty() }
            val video = when {
                host.endsWith("youtu.be") -> segments.firstOrNull()
                segments.firstOrNull() == "watch" -> query["v"]
                segments.firstOrNull() in setOf("shorts", "embed", "live", "v") -> segments.getOrNull(1)
                else -> null
            }?.takeIf { VIDEO.matches(it) }
            val list = when {
                segments.firstOrNull() == "browse" -> segments.getOrNull(1)?.takeIf { it.startsWith("VL") }?.removePrefix("VL")
                else -> query["list"]
            }?.takeIf { LIST.matches(it) && (!it.startsWith("RD") || it.startsWith(OFFICIAL)) }
            if (video == null && list == null) return null
            return YouTubeLink(video, list)
        }
    }
}

/**
 * Traer listas de YouTube Music: de tu cuenta o de un enlace. A diferencia de Spotify, las canciones ya son de YouTube:
 * cada [SourceTrack] lleva su canción y el [Importer] no la busca. El id es «youtube:<lista>», el mismo que usa la
 * copia de la cuenta, así que volver a importarla la rehace en su sitio.
 */
object YouTubeImport {
    /** Lo que se ve en Tus listas de YouTube Music y no es una lista de música: los episodios para más tarde. */
    private val SKIP = setOf("SE")

    fun listId(yt: String) = "youtube:$yt"

    /** Una lista por su enlace. Sirve sin sesión si es pública o no listada. */
    suspend fun fromLink(text: String): Result<SourceList> {
        val link = YouTubeLink.parse(text)
            ?: return Result.failure(IllegalArgumentException("Eso no es un enlace de una lista de YouTube o YouTube Music"))
        val list = link.list
            ?: return Result.failure(IllegalArgumentException("Es el enlace de una canción, no de una lista. Pégalo en el buscador para abrirla."))
        return playlist(list, own = false)
    }

    /** Tus listas de YouTube Music (las tuyas y las que guardaste) con sus canciones, más «Me gusta». Necesita sesión. */
    suspend fun account(): Result<List<SourceList>> = runCatching {
        if (YouTube.cookie.isNullOrBlank()) throw IllegalStateException("Entra con tu cuenta de YouTube Music (Ajustes → Cuenta) para ver tus listas.")
        val items = ArrayList<PlaylistItem>()
        var page = YouTube.library(LIBRARY_PLAYLISTS).getOrThrow()
        items += page.items.filterIsInstance<PlaylistItem>()
        var next = page.continuation
        while (next != null) {
            val more = YouTube.libraryContinuation(next).getOrThrow()
            items += more.items.filterIsInstance<PlaylistItem>()
            next = more.continuation
        }
        val wanted = items
            .filter { !it.isPodcast && it.id.removePrefix("VL") !in SKIP && it.title != OTO_MANIFEST_TITLE }
            .distinctBy { it.id.removePrefix("VL") }
        val gate = Semaphore(PARALLEL)
        coroutineScope {
            wanted.map { p ->
                async { gate.withPermit { read(p.id.removePrefix("VL"), own = p.isEditable, image = p.thumbnail).getOrNull() } }
            }.awaitAll()
        }.filterNotNull()
            // Las copias que Oto sube a tu cuenta ya son tus listas de Oto: traerlas las duplicaría.
            .filter { it.liked || !it.fromOto }
            .sortedByDescending { it.liked }
            .map { it.list }
    }

    /** Lo que hay que poner en la búsqueda al pegar un enlace: la canción, la lista o, si trae las dos, las dos. */
    suspend fun open(link: YouTubeLink): Result<List<YTItem>> = runCatching {
        val song = link.video?.let { v -> YouTube.queue(listOf(v)).getOrNull()?.firstOrNull() }
        val list = link.list?.let { l -> YouTube.playlist(l).getOrNull()?.playlist?.takeIf { it.title.isNotBlank() } }
        listOfNotNull<YTItem>(song, list).ifEmpty {
            throw IllegalStateException(if (link.video != null) "YouTube no encuentra esa canción" else "YouTube no encuentra esa lista (¿es privada?)")
        }
    }

    private class Read(val list: SourceList, val liked: Boolean, val fromOto: Boolean)

    private suspend fun playlist(yt: String, own: Boolean, image: String? = null): Result<SourceList> =
        read(yt, own, image).map { it.list }

    private suspend fun read(yt: String, own: Boolean, image: String?): Result<Read> = runCatching {
        val first = YouTube.playlist(yt).getOrThrow()
        if (first.playlist.title.isBlank()) throw IllegalStateException("YouTube no encuentra esa lista (¿es privada?)")
        val songs = first.songs.toMutableList<SongItem>()
        var next = first.songsContinuation ?: first.continuation
        while (next != null) {
            val page = YouTube.playlistContinuation(next).getOrThrow()
            songs += page.songs
            next = page.continuation
        }
        val liked = yt == LIKED
        Read(
            SourceList(
                id = listId(yt),
                name = first.playlist.title,
                liked = liked,
                own = own || liked,
                image = image ?: first.playlist.thumbnail,
                tracks = songs.distinctBy { it.id }.map { s ->
                    SourceTrack(s.title, s.artists.map { it.name }, s.album?.name, s.duration?.let { it * 1000L }, song = s.toHeard())
                },
            ),
            liked,
            fromOto = first.playlist.description.orEmpty().startsWith(OTO_LIST_NOTE),
        )
    }

    private const val LIBRARY_PLAYLISTS = "FEmusic_liked_playlists"
    private const val LIKED = "LM"
    private const val PARALLEL = 4
}
