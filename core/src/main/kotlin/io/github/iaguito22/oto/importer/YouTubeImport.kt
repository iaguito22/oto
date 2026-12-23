package io.github.iaguito22.oto.importer

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import com.metrolist.innertube.pages.PlaylistPage
import io.github.iaguito22.oto.ExplainedException
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LoadProblem
import io.github.iaguito22.oto.account.OTO_LIST_NOTE
import io.github.iaguito22.oto.account.OTO_MANIFEST_TITLE
import io.github.iaguito22.oto.toHeard
import org.json.JSONObject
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
 *
 * [account] solo lee el catálogo (1–2 peticiones, al instante) y deja las canciones pendientes ([SourceList.pendingYouTubeId]):
 * así la pantalla de selección sale al momento y [Importer] descarga en paralelo solo las listas que elijas.
 */
object YouTubeImport {
    /** Lo que se ve en Tus listas de YouTube Music y no es una lista de música: los episodios para más tarde. */
    private val SKIP = setOf("SE")

    /** Resultado de descargar las canciones de una lista de YouTube Music. */
    data class Fetched(val songs: List<Heard>, val fromOto: Boolean = false)

    fun listId(yt: String) = "youtube:$yt"

    /**
     * Ids de YouTube Music de las copias que Oto ya subió a tu cuenta (leídos de `prefs.cloud()` sin tocar la red),
     * para ocultarlos del catálogo al instante sin tener que descargar sus descripciones.
     */
    fun knownCloudIds(cloudJson: String?): Set<String> {
        if (cloudJson.isNullOrBlank()) return emptySet()
        return runCatching {
            val lists = JSONObject(cloudJson).optJSONObject("lists") ?: return emptySet()
            val out = HashSet<String>()
            lists.keys().forEach { k ->
                val yt = lists.optJSONObject(k)?.optString("yt").orEmpty().removePrefix("VL")
                if (yt.isNotEmpty()) out += yt
            }
            out
        }.getOrDefault(emptySet())
    }

    /** Saca el número aproximado de canciones de textos como «245 canciones», «1.234 songs» o «500+». */
    fun parseSongCount(text: String?): Int? {
        if (text.isNullOrBlank()) return null
        val digits = buildString {
            var started = false
            for (ch in text) {
                when {
                    ch.isDigit() -> { append(ch); started = true }
                    started && (ch == '.' || ch == ',' || ch == '\u00A0' || ch == ' ') -> Unit
                    started -> break
                }
            }
        }
        return digits.toIntOrNull()?.takeIf { it > 0 }
    }

    /**
     * Una lista por su enlace. Sirve sin sesión si es pública o no listada.
     * Solo lee la primera página (~100 canciones) para enseñar la selección al instante; si hay más páginas,
     * [Importer] continúa desde [SourceList.pendingContinuation] sin volver a pedir la primera.
     */
    suspend fun fromLink(text: String): Result<SourceList> {
        val link = YouTubeLink.parse(text)
            ?: return Result.failure(ExplainedException("Eso no es un enlace de una lista de YouTube o YouTube Music"))
        val list = link.list
            ?: return Result.failure(ExplainedException("Es el enlace de una canción, no de una lista. Pégalo en el buscador para abrirla."))
        return runCatching {
            val first = YouTube.playlist(list).getOrThrow()
            if (first.playlist.title.isBlank()) throw ExplainedException("YouTube no encuentra esa lista (¿es privada?)")
            val liked = list == LIKED
            val tracks = first.songs.distinctBy { it.id }.map(::toSourceTrack)
            val next = firstContinuation(first)
            SourceList(
                id = listId(list),
                name = first.playlist.title,
                liked = liked,
                own = liked,
                image = first.playlist.thumbnail,
                tracks = tracks,
                trackCount = parseSongCount(first.playlist.songCountText) ?: tracks.size,
                pendingYouTubeId = if (next != null) list else null,
                pendingContinuation = next,
            )
        }
    }

    /**
     * Catálogo de tus listas de YouTube Music (las tuyas, las que guardaste y «Música que te gusta»).
     * No descarga las canciones todavía: solo pide la lista de playlists (al instante) y deja [SourceList.pendingYouTubeId]
     * para que [Importer] baje en paralelo únicamente las que el usuario elija.
     */
    suspend fun account(excludeIds: Set<String> = emptySet()): Result<List<SourceList>> = runCatching {
        if (YouTube.cookie.isNullOrBlank()) throw ExplainedException("Entra con tu cuenta de YouTube Music (Ajustes → Cuenta) para ver tus listas.")
        val items = ArrayList<PlaylistItem>()
        val seenTokens = HashSet<String>()
        val page = YouTube.library(LIBRARY_PLAYLISTS).getOrThrow()
        items += page.items.filterIsInstance<PlaylistItem>()
        var next = page.continuation
        while (next != null && seenTokens.add(next)) {
            val more = YouTube.libraryContinuation(next).getOrThrow()
            val added = more.items.filterIsInstance<PlaylistItem>()
            if (added.isEmpty()) break
            items += added
            next = more.continuation
        }
        items
            .asSequence()
            .filter { !it.isPodcast && it.title != OTO_MANIFEST_TITLE }
            .map { p -> p.id.removePrefix("VL") to p }
            .filter { (yt, _) -> yt.isNotEmpty() && yt !in SKIP && (yt == LIKED || yt !in excludeIds) }
            .distinctBy { (yt, _) -> yt }
            .map { (yt, p) ->
                val liked = yt == LIKED
                SourceList(
                    id = listId(yt),
                    name = p.title.ifBlank { if (liked) "Música que te gusta" else "Lista sin nombre" },
                    tracks = emptyList(),
                    liked = liked,
                    own = p.isEditable || liked,
                    image = p.thumbnail?.ifBlank { null },
                    trackCount = parseSongCount(p.songCountText),
                    pendingYouTubeId = yt,
                )
            }
            .sortedByDescending { it.liked }
            .toList()
    }

    /**
     * Descarga todas las canciones de una lista de YouTube Music, llamando a [onPage] tras cada página con las canciones
     * nuevas encontradas para actualizar el progreso en vivo. Si [list] ya traía la primera página ([SourceList.pendingContinuation]),
     * empieza directamente en la segunda.
     */
    suspend fun fetchSongs(list: SourceList, onPage: (Int) -> Unit = {}): Result<Fetched> = runCatching {
        val yt = list.pendingYouTubeId ?: return@runCatching Fetched(list.tracks.mapNotNull { it.song }.distinctBy { it.id })
        val seenIds = LinkedHashMap<String, Heard>()
        var fromOto = false
        var next: String?
        if (list.tracks.isNotEmpty() && list.pendingContinuation != null) {
            list.tracks.mapNotNull { it.song }.forEach { seenIds.putIfAbsent(it.id, it) }
            if (seenIds.isNotEmpty()) onPage(seenIds.size)
            next = list.pendingContinuation
        } else {
            val first = YouTube.playlist(yt).getOrThrow()
            if (first.playlist.title.isBlank()) throw ExplainedException("YouTube no encuentra esa lista (¿es privada?)")
            fromOto = yt != LIKED && first.playlist.description.orEmpty().startsWith(OTO_LIST_NOTE)
            if (fromOto) return@runCatching Fetched(emptyList(), fromOto = true)
            var added = 0
            for (s in first.songs) {
                if (seenIds.putIfAbsent(s.id, s.toHeard()) == null) added++
            }
            if (added > 0) onPage(added)
            next = firstContinuation(first)
        }
        val seenTokens = HashSet<String>()
        while (next != null && seenTokens.add(next)) {
            val page = YouTube.playlistContinuation(next).getOrThrow()
            if (page.songs.isEmpty()) break
            var added = 0
            for (s in page.songs) {
                if (seenIds.putIfAbsent(s.id, s.toHeard()) == null) added++
            }
            if (added > 0) onPage(added)
            next = page.continuation
        }
        Fetched(seenIds.values.toList(), fromOto = false)
    }

    /** Lo que hay que poner en la búsqueda al pegar un enlace: la canción, la lista o, si trae las dos, las dos. */
    suspend fun open(link: YouTubeLink): Result<List<YTItem>> = runCatching {
        val song = link.video?.let { v -> YouTube.queue(listOf(v)) }
        val list = link.list?.let { l -> YouTube.playlist(l) }
        listOfNotNull<YTItem>(song?.getOrNull()?.firstOrNull(), list?.getOrNull()?.playlist?.takeIf { it.title.isNotBlank() }).ifEmpty {
            // Sin red no se sabe si existe.
            listOfNotNull(song, list).firstNotNullOfOrNull { r -> r.exceptionOrNull()?.takeIf(LoadProblem::isOffline) }?.let { throw it }
            throw ExplainedException(if (link.video != null) "YouTube no encuentra esa canción" else "YouTube no encuentra esa lista (¿es privada?)")
        }
    }

    /**
     * Siguiente página de canciones de [first]. `first.continuation` en playlists cortas (<80 canciones) suele ser la
     * sección de «Listas relacionadas» y no más canciones, así que solo se usa como respaldo en listas largas.
     */
    internal fun firstContinuation(first: PlaylistPage): String? =
        first.songsContinuation ?: first.continuation?.takeIf { first.songs.size >= PAGE_FALLBACK_MIN }

    private fun toSourceTrack(s: SongItem) =
        SourceTrack(s.title, s.artists.map { it.name }, s.duration?.let { it * 1000L }, song = s.toHeard())

    private const val LIBRARY_PLAYLISTS = "FEmusic_liked_playlists"
    private const val LIKED = "LM"
    private const val PAGE_FALLBACK_MIN = 80
}
