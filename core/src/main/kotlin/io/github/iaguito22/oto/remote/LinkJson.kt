package io.github.iaguito22.oto.remote

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.playback.NowPlaying
import io.github.iaguito22.oto.playback.QueueEntry
import io.github.iaguito22.oto.playback.Source
import org.json.JSONArray
import org.json.JSONObject

/*
 * Cómo se cuentan el PC y el móvil lo que suena: el mismo código escribe y lee el estado en los dos lados.
 */

/** El texto de [key]; vacío si falta o viene nulo. */
fun JSONObject.text(key: String): String = optString(key).takeUnless { it == "null" }.orEmpty()

/** El texto de [key], o null si falta, viene nulo o está en blanco. */
fun JSONObject.textOrNull(key: String): String? = text(key).ifBlank { null }

fun Heard.toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("artist", artist).put("artwork", artwork).put("artistId", artistId)

fun JSONObject.toHeard() = Heard(getString("id"), getString("title"), text("artist"), textOrNull("artwork"), textOrNull("artistId"))

/** El estado de este equipo ([now], su cola y de dónde viene). Cada uno le añade lo suyo: volumen, aleatorio, bucle… */
fun linkState(name: String, now: NowPlaying, queue: JSONArray, source: Source?): JSONObject = JSONObject()
    .put("name", name).put("id", now.id).put("title", now.title).put("artist", now.artist).put("artwork", now.artwork)
    .put("artistId", now.artists.firstOrNull()?.second).put("playing", now.playing).put("buffering", now.buffering)
    .put("duration", now.durationMs).put("index", now.index).put("queue", queue)
    .put("sourceKind", source?.kind).put("sourceTitle", source?.title).put("sourceLocal", source?.local)

/** Lo que suena en el otro equipo, según su estado. */
fun JSONObject.toNowPlaying(): NowPlaying {
    val artist = text("artist")
    return NowPlaying(
        id = textOrNull("id"), title = text("title"), artist = artist, artists = listOf(artist to textOrNull("artistId")),
        artwork = textOrNull("artwork"), playing = optBoolean("playing"), buffering = optBoolean("buffering"),
        durationMs = optLong("duration").coerceAtLeast(0), index = optInt("index").coerceAtLeast(0),
    )
}

/** La cola en JSON. La misma cola, el mismo JSONArray: el enlace solo la reenvía cuando cambia (ver StateOutbox). */
class QueueJson {
    @Volatile private var cache: Pair<List<QueueEntry>, JSONArray>? = null

    fun of(queue: List<QueueEntry>): JSONArray = cache?.takeIf { it.first === queue }?.second
        ?: JSONArray(queue.map { Heard(it.id, it.title, it.artist, it.artwork, it.artistId).toJson().put("manual", it.manual) }).also { cache = queue to it }
}

fun JSONArray.toQueue(): List<QueueEntry> = List(length()) { i ->
    val e = getJSONObject(i)
    QueueEntry(i, e.text("id"), e.text("title"), e.text("artist"), e.textOrNull("artwork"), artistId = e.textOrNull("artistId"), manual = e.optBoolean("manual"))
}
