package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.writeAtomically
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lo último que sonaba, para retomarlo: en el móvil, cuando lo pide el coche (o los controles del sistema) con la app
 * cerrada; en el PC, al volver a abrir Oto (en pausa).
 * [djMode]: sonaba el DJ; al retomar se vuelve a empezar en ese modo y género. [radioSeed]: sonaba la radio de esa canción.
 * Lo de después solo lo usa el PC: la lista de la que sale ([listId], [source]), su orden sin aleatorio ([original]), lo
 * que se puso a mano ([manual], posiciones en [songs]) y lo que añadió la reproducción automática ([auto], ids).
 */
data class ResumeState(
    val songs: List<Heard>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean = false,
    val repeatMode: Int = 0,
    val radioSeed: String? = null,
    val djMode: DjMode? = null,
    val djGenre: String? = null,
    val durationMs: Long = 0,
    val listId: String? = null,
    val source: Source? = null,
    val original: List<String> = emptyList(),
    val manual: Set<Int> = emptySet(),
    val auto: Set<String> = emptySet(),
) {
    val current: Heard? get() = songs.getOrNull(index)

    /** Posición ligera para [PlaybackResume.positionFile] (sin reescribir toda la cola). */
    fun position(): ResumePosition? = current?.id?.takeIf { it.isNotBlank() }?.let {
        ResumePosition(id = it, index = index, positionMs = positionMs.coerceAtLeast(0L), durationMs = durationMs.coerceAtLeast(0L))
    }

    /** True si solo cambian canción actual, minuto o duración (lo que va en `playback-position.json`). */
    fun sameStructureAs(other: ResumeState): Boolean =
        shuffle == other.shuffle &&
            repeatMode == other.repeatMode &&
            radioSeed == other.radioSeed &&
            djMode == other.djMode &&
            djGenre == other.djGenre &&
            listId == other.listId &&
            source == other.source &&
            original == other.original &&
            manual == other.manual &&
            auto == other.auto &&
            songs == other.songs
}

/** Parte ligera de [ResumeState] (~64 B): evita reescribir toda la cola en cada cambio de canción o pausa. */
data class ResumePosition(
    val id: String,
    val index: Int,
    val positionMs: Long,
    val durationMs: Long = 0L,
)

object PlaybackResume {
    fun file(dir: File) = File(dir, "playback-resume.json")
    fun positionFile(dir: File) = File(dir, "playback-position.json")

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
        if (state.durationMs > 0) put("duration", state.durationMs)
        state.listId?.let { put("list", it) }
        state.source?.let { put("source", JSONObject().put("kind", it.kind).put("title", it.title).put("local", it.local)) }
        if (state.original.isNotEmpty()) put("original", JSONArray(state.original))
        if (state.manual.isNotEmpty()) put("manual", JSONArray(state.manual.sorted()))
        if (state.auto.isNotEmpty()) put("auto", JSONArray(state.auto.toList()))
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
            durationMs = o.optLong("duration").coerceAtLeast(0L),
            listId = o.optString("list").ifEmpty { null },
            source = o.optJSONObject("source")?.let { Source(it.optString("kind"), it.optString("title"), local = it.optString("local").ifEmpty { null }) },
            original = o.optJSONArray("original")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty(),
            manual = o.optJSONArray("manual")?.let { a -> (0 until a.length()).mapTo(LinkedHashSet()) { a.getInt(it) } }.orEmpty(),
            auto = o.optJSONArray("auto")?.let { a -> (0 until a.length()).mapTo(LinkedHashSet()) { a.getString(it) } }.orEmpty(),
        )
    }.getOrNull()

    fun read(file: File): ResumeState? = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull()?.let(::decode)

    /** Se escribe aparte y luego se pone en su sitio de una vez: un cierre a medias no deja el archivo roto. */
    fun write(file: File, state: ResumeState) {
        writeChecked(file, state)
    }

    private fun writeChecked(file: File, state: ResumeState): Boolean =
        runCatching { writeAtomically(file) { it.writeText(encode(state)) } }.isSuccess

    fun encodePosition(position: ResumePosition): String = JSONObject().apply {
        put("id", position.id)
        put("index", position.index)
        put("position", position.positionMs.coerceAtLeast(0L))
        if (position.durationMs > 0L) put("duration", position.durationMs)
    }.toString()

    fun decodePosition(text: String): ResumePosition? = runCatching {
        val o = JSONObject(text)
        val id = o.optString("id")
        if (id.isEmpty() || !o.has("index") || !o.has("position")) return@runCatching null
        val index = o.optInt("index", -1)
        if (index < 0) return@runCatching null
        ResumePosition(
            id = id,
            index = index,
            positionMs = o.optLong("position", 0L).coerceAtLeast(0L),
            durationMs = o.optLong("duration", 0L).coerceAtLeast(0L),
        )
    }.getOrNull()

    fun readPosition(file: File): ResumePosition? =
        runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull()?.let(::decodePosition)

    fun writePosition(file: File, position: ResumePosition) {
        writePositionChecked(file, position)
    }

    private fun writePositionChecked(file: File, position: ResumePosition): Boolean =
        runCatching { writeAtomically(file) { it.writeText(encodePosition(position)) } }.isSuccess

    /**
     * Aplica [position] sobre [state] solo si `index` e `id` coinciden con la cola guardada; si no, o si falta/está
     * corrupta, devuelve [state] tal cual (fallback seguro y compatible con `playback-position.json` de la 2.5.0).
     */
    fun applyPosition(state: ResumeState, position: ResumePosition?): ResumeState {
        if (position == null) return state
        val idx = position.index
        if (idx !in state.songs.indices || state.songs[idx].id != position.id) return state
        val duration = if (position.durationMs > 0L) position.durationMs
        else if (idx == state.index) state.durationMs
        else 0L
        return state.copy(index = idx, positionMs = position.positionMs.coerceAtLeast(0L), durationMs = duration)
    }

    fun readWithPosition(dir: File): ResumeState? =
        readWithPosition(file(dir), positionFile(dir))

    fun readWithPosition(resumeFile: File, positionFile: File): ResumeState? {
        val saved = read(resumeFile) ?: return null
        return applyPosition(saved, readPosition(positionFile))
    }

    /**
     * Guarda la cola completa en [resumeFile] solo cuando cambia su estructura (canciones, orden, aleatorio, repetición,
     * origen, radio o DJ). En cambios de canción, duración o minuto solo actualiza [positionFile] (~64 B).
     * Si cambia la cola y la nueva posición no queda escrita (cola vacía o fallo de E/S), borra [positionFile] para
     * no reaplicar una posición antigua sobre la nueva cola.
     * Devuelve el último estado cuya cola quedó escrita en [resumeFile].
     */
    fun saveSplit(
        resumeFile: File,
        positionFile: File,
        state: ResumeState,
        previous: ResumeState?,
    ): ResumeState? {
        val needsFull = previous?.sameStructureAs(state) != true || !resumeFile.isFile
        val fullWrote = if (needsFull) {
            if (!writeChecked(resumeFile, state)) return previous
            true
        } else false
        val saved = if (fullWrote) state else previous
        val pos = state.position()
        val posWrote = pos != null && writePositionChecked(positionFile, pos)
        if (fullWrote && !posWrote) runCatching { positionFile.delete() }
        return saved
    }
}
