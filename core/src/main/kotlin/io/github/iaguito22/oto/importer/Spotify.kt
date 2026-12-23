package io.github.iaguito22.oto.importer

import io.github.iaguito22.oto.ExplainedException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Una lista por traer (de Spotify o de YouTube Music). [id]: su uri/clave, con la que se reconoce al volver a
 * importarla. [partial]: Spotify solo dejó ver una parte (sin sesión, las 100 primeras).
 * Cuando viene del catálogo de YouTube Music, [pendingYouTubeId] indica que sus canciones aún no se han descargado
 * (se traen solo las listas que elijas, en paralelo, al pulsar Importar); [trackCount] da el número aproximado para
 * mostrarlo al momento en la pantalla de selección.
 */
data class SourceList(
    val id: String,
    val name: String,
    val tracks: List<SourceTrack>,
    val liked: Boolean = false,
    val own: Boolean = true,
    val image: String? = null,
    val partial: Boolean = false,
    /** La carpeta en la que la tenías en Spotify. */
    val folder: String? = null,
    /** Número conocido/aproximado de canciones cuando [tracks] aún está pendiente o incompleto. */
    val trackCount: Int? = null,
    /** Id de la lista en YouTube Music pendiente de leer (total o parcialmente) al importar. */
    val pendingYouTubeId: String? = null,
    /** Si ya se leyó la primera página (p. ej. al abrir un enlace), el token para seguir desde la segunda. */
    val pendingContinuation: String? = null,
) {
    /** Cantidad visible en la selección: si faltan páginas por leer, usa [trackCount] si existe. */
    val displayCount: Int get() = maxOf(tracks.size, trackCount ?: 0)

    /** Verdadero si todas sus canciones son de YouTube Music (ya resueltas o pendientes de descargar de YouTube). */
    val isYouTube: Boolean
        get() = pendingYouTubeId != null || id.startsWith("youtube:") || (tracks.isNotEmpty() && tracks.all { it.song != null })
}

/** De dónde salen las listas: el archivo de la extensión de Spicetify o el enlace de una lista pública. */
object Spotify {
    /** Lo que guarda `tools/spicetify/oto-export.js`. */
    fun parseExport(text: String): List<SourceList> {
        val root = JSONObject(text)
        require(root.optInt("oto") >= 1) { "No es una exportación de Oto" }
        val lists = root.getJSONArray("lists")
        return (0 until lists.length()).map { i ->
            val l = lists.getJSONObject(i)
            val tracks = l.getJSONArray("tracks")
            SourceList(
                id = l.getString("id"),
                name = l.optString("name"),
                liked = l.optBoolean("liked"),
                own = l.optBoolean("own", true),
                image = image(l.optString("image")),
                folder = l.optString("folder").takeIf { it.isNotEmpty() && it != "null" },
                tracks = (0 until tracks.length()).map { j ->
                    val t = tracks.getJSONObject(j)
                    val a = t.optJSONArray("a") ?: JSONArray()
                    SourceTrack(
                        t.optString("t"),
                        (0 until a.length()).map(a::getString),
                        t.optLong("d").takeIf { it > 0 },
                    )
                }.filter { it.title.isNotBlank() },
            )
        }
    }

    /** Las primeras versiones de la extensión guardaban la uri y no la URL: "spotify:image:…" o el mosaico "spotify:mosaic:a:b:c:d". */
    private fun image(u: String): String? = when {
        u.isEmpty() || u == "null" -> null
        u.startsWith("spotify:image:") -> IMAGES + u.removePrefix("spotify:image:")
        u.startsWith("spotify:mosaic:") -> IMAGES + u.removePrefix("spotify:mosaic:").substringBefore(':')
        else -> u
    }

    /** «open.spotify.com/playlist/…?si=…», «/intl-es/album/…» o «spotify:playlist:…». */
    fun parseLink(link: String): Pair<String, String>? {
        val m = Regex("""(playlist|album)[/:]([A-Za-z0-9]{22})""").find(link.trim()) ?: return null
        return m.groupValues[1] to m.groupValues[2]
    }

    /**
     * Una lista o un álbum públicos, sin sesión: la página para incrustar trae el contenido en __NEXT_DATA__.
     * Spotify ahí solo enseña las 100 primeras.
     */
    fun fromLink(link: String): Result<SourceList> = runCatching {
        val (type, id) = parseLink(link) ?: throw ExplainedException("Eso no es un enlace de una lista o un álbum de Spotify")
        val html = get("https://open.spotify.com/embed/$type/$id") ?: throw ExplainedException("Spotify no encuentra esa lista (¿es privada?)")
        val data = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL).find(html)
            ?.groupValues?.get(1) ?: throw ExplainedException(UNREADABLE)
        val e = JSONObject(data).getJSONObject("props").getJSONObject("pageProps").getJSONObject("state").getJSONObject("data").getJSONObject("entity")
        val list = e.getJSONArray("trackList")
        SourceList(
            id = "spotify:$type:$id",
            name = e.optString("name").ifEmpty { e.optString("title") },
            image = e.optJSONObject("coverArt")?.optJSONArray("sources")?.optJSONObject(0)?.optString("url"),
            partial = list.length() >= EMBED_LIMIT,
            tracks = (0 until list.length()).map { i ->
                val t = list.getJSONObject(i)
                SourceTrack(
                    t.optString("title"),
                    t.optString("subtitle").split(',').map { it.replace(' ', ' ').trim() }.filter { it.isNotEmpty() },
                    t.optLong("duration").takeIf { it > 0 },
                )
            }.filter { it.title.isNotBlank() },
        )
    }.recoverCatching { throw if (it is JSONException) ExplainedException(UNREADABLE, cause = it) else it }

    /** El cuerpo, o null si es un 404. */
    private fun get(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        // Como un navegador: es la misma página que ve cualquiera que abra el reproductor incrustado.
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Mobile Safari/537.36")
        try {
            val code = c.responseCode
            if (code == 404) return null
            if (code !in 200..299) throw ExplainedException("Spotify no ha respondido bien. Prueba otra vez en unos minutos.", retry = true, cause = IllegalStateException("HTTP $code"))
            return c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        } catch (e: FileNotFoundException) {
            return null
        } finally {
            c.disconnect()
        }
    }

    private const val UNREADABLE = "Oto no ha podido leer esa lista de Spotify"
    private const val EMBED_LIMIT = 100
    private const val IMAGES = "https://i.scdn.co/image/"
}
