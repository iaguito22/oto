package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.dj.DjMode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lo último que sonaba, para retomarlo cuando lo pide el coche (o los controles del sistema) con la app cerrada.
 * [djMode]: sonaba el DJ; al retomar se vuelve a empezar en ese modo y género. [radioSeed]: sonaba la radio de esa canción.
 */
internal data class ResumeState(
    val songs: List<Heard>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean = false,
    val repeatMode: Int = 0,
    val radioSeed: String? = null,
    val djMode: DjMode? = null,
    val djGenre: String? = null,
) {
    val current: Heard? get() = songs.getOrNull(index)
}

internal object PlaybackResume {
    fun window(songs: List<Heard>, index: Int): Pair<List<Heard>, Int> =
        songs to index.coerceIn(0, songs.lastIndex.coerceAtLeast(0))

    fun encode(state: ResumeState): String = JSONObject().apply {
        put("v", 1)
        put("index", state.index)
        put("position", state.positionMs)
        put("shuffle", state.shuffle)
        put("repeat", state.repeatMode)
        state.radioSeed?.let { put("radio", it) }
        state.djMode?.let { put("djMode", it.name) }
        state.djGenre?.let { put("djGenre", it) }
        put("songs", JSONArray().apply {
            state.songs.forEach { h ->
                put(JSONObject().apply {
                    put("id", h.id)
                    put("title", h.title)
                    put("artist", h.artist)
                    h.artwork?.let { put("artwork", it) }
                    h.artistId?.let { put("artistId", it) }
                })
            }
        })
    }.toString()

    fun decode(text: String): ResumeState? = runCatching {
        val o = JSONObject(text)
        val arr = o.getJSONArray("songs")
        val songs = (0 until arr.length()).map { i ->
            val s = arr.getJSONObject(i)
            Heard(
                s.getString("id"), s.optString("title"), s.optString("artist"),
                s.optString("artwork").ifEmpty { null }, s.optString("artistId").ifEmpty { null },
            )
        }.filter { it.id.isNotBlank() }
        val djMode = o.optString("djMode").ifEmpty { null }?.let { name -> DjMode.entries.firstOrNull { it.name == name } }
        if (songs.isEmpty() && djMode == null) return null
        ResumeState(
            songs = songs,
            index = o.optInt("index").coerceIn(0, (songs.size - 1).coerceAtLeast(0)),
            positionMs = o.optLong("position").coerceAtLeast(0L),
            shuffle = o.optBoolean("shuffle"),
            repeatMode = o.optInt("repeat"),
            radioSeed = o.optString("radio").ifEmpty { null },
            djMode = djMode,
            djGenre = o.optString("djGenre").ifEmpty { null },
        )
    }.getOrNull()

    fun read(file: File): ResumeState? = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull()?.let(::decode)

    /** Se escribe aparte y luego se renombra: un cierre a medias no deja el archivo roto. */
    fun write(file: File, state: ResumeState) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(encode(state))
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }
}
