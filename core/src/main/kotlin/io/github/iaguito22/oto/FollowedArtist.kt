package io.github.iaguito22.oto

import com.metrolist.innertube.models.ArtistItem
import org.json.JSONArray
import org.json.JSONObject

/**
 * Un artista que sigues en Oto. [id] es el de su página y [channel], el del canal al que se suscribiría YouTube: a veces no
 * son el mismo, y según por dónde se llegue al artista sale uno u otro.
 */
data class FollowedArtist(val id: String, val name: String, val photo: String? = null, val channel: String? = null) {
    val ids: Set<String> get() = setOfNotNull(id, channel)

    fun isSame(other: FollowedArtist) = other.ids.any { it in ids }

    fun toItem() = ArtistItem(id = id, title = name, thumbnail = photo, channelId = channel, shuffleEndpoint = null, radioEndpoint = null)
}

/** La biblioteca de YouTube antepone «MPLA» al id de algunos artistas. */
fun ArtistItem.toFollowed() = FollowedArtist(id.removePrefix("MPLA"), title, thumbnail, channelId?.takeIf { it.isNotBlank() })

fun followLabel(following: Boolean) = if (following) "Siguiendo" else "Seguir"

internal object FollowedJson {
    fun write(list: List<FollowedArtist>) = JSONArray().apply {
        list.forEach { put(JSONObject().put("id", it.id).put("n", it.name).put("p", it.photo).put("c", it.channel)) }
    }

    fun read(raw: String?): LibraryJson.Read<List<FollowedArtist>> {
        if (raw == null) return LibraryJson.Read(emptyList(), false)
        val a = runCatching { JSONArray(raw) }.getOrNull() ?: return LibraryJson.Read(emptyList(), damaged = true, unreadable = true)
        val out = (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").ifEmpty { return@mapNotNull null }
            FollowedArtist(id, o.optString("n"), o.optString("p").ifEmpty { null }, o.optString("c").ifEmpty { null })
        }
        return LibraryJson.Read(out, damaged = out.size != a.length())
    }
}
