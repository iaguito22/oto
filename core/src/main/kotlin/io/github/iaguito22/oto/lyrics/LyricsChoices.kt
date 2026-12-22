package io.github.iaguito22.oto.lyrics

import io.github.iaguito22.oto.writeAtomically
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.security.MessageDigest

/**
 * Lo que has decidido a mano sobre la letra de cada canción: el desfase y las fuentes descartadas («Esta letra no es»).
 * Va con los datos y no con la caché, que Android puede vaciar, y pasa al otro dispositivo por el enlace: en cada
 * canción gana lo último que tocaste.
 *
 * [legacy]: el archivo de antes (`desfases.json`, en la caché). Se lee una vez y no se borra.
 */
class LyricsChoices(private val file: File, private val legacy: File? = null) {
    /**
     * [skip]: fuentes descartadas ([LyricsSource.providerOf]). [firstOffset]: el desfase que tenía la letra de antes de
     * descartarla, para devolverlo con ella. [time]: cuándo se decidió.
     */
    data class Choice(val offsetMs: Long = 0, val skip: Set<String> = emptySet(), val firstOffset: Long = 0, val time: Long = 0)

    private val lock = Any()
    private val _all = MutableStateFlow(load())
    val all: StateFlow<Map<String, Choice>> = _all.asStateFlow()

    /** Solo las que tienen desfase. */
    private val _offsets = MutableStateFlow(offsetsOf(_all.value))
    val offsets: StateFlow<Map<String, Long>> = _offsets.asStateFlow()

    @Volatile private var digest: String? = null

    fun of(id: String): Choice = _all.value[id] ?: Choice()

    /** Cambia lo decidido para una canción, con la fecha de ahora (siempre posterior a la que tenía). */
    suspend fun edit(id: String, change: (Choice) -> Choice) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val old = of(id)
            val next = change(old)
            if (next.copy(time = old.time) == old) return@synchronized
            save(_all.value + (id to next.copy(time = maxOf(System.currentTimeMillis(), old.time + 1))))
        }
    }

    /** Lo mismo en los dos dispositivos da el mismo resumen: así el enlace solo pide esto cuando hay algo distinto. */
    fun digest(): String = digest ?: synchronized(lock) {
        val text = _all.value.toSortedMap().entries.joinToString("\n") { (id, c) -> "$id ${c.stamp()}" }
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.also { digest = it }
    }

    fun export(): JSONObject = JSONObject().put("songs", encode(_all.value))

    /** Une lo del otro dispositivo y devuelve las canciones cuyas fuentes descartadas han cambiado. */
    suspend fun merge(remote: JSONObject): Set<String> = withContext(Dispatchers.IO) {
        val theirs = decode(remote.optJSONObject("songs") ?: return@withContext emptySet())
        synchronized(lock) {
            val mine = _all.value
            val newer = theirs.filter { (id, c) ->
                val own = mine[id]
                own == null || c.time > own.time || (c.time == own.time && c.stamp() > own.stamp())
            }
            if (newer.isEmpty()) return@synchronized emptySet()
            save(mine + newer)
            newer.filter { (id, c) -> c.skip != mine[id]?.skip.orEmpty() }.keys.toSet()
        }
    }

    private fun Choice.stamp() = "$time $offsetMs $firstOffset ${skip.sorted().joinToString(",")}"

    private fun save(next: Map<String, Choice>) {
        _all.value = next
        _offsets.value = offsetsOf(next)
        digest = null
        runCatching { writeAtomically(file) { it.writeText(JSONObject().put("songs", encode(next)).toString()) } }
            .onFailure { Timber.w(it, "No se pudo guardar el ajuste de la letra") }
    }

    private fun load(): Map<String, Choice> {
        if (!file.exists()) return legacy?.takeIf { it.exists() }?.let { runCatching { read(it) }.getOrNull() }.orEmpty()
        return runCatching { read(file) }.getOrElse { e ->
            // Ilegible: se aparta para no guardar encima.
            Timber.w(e, "Ajustes de letra ilegibles")
            runCatching { file.renameTo(File(file.path + ".ilegible")) }
            emptyMap()
        }
    }

    /** El formato de ahora o el de antes: `{"id": desfase}`. */
    private fun read(f: File): Map<String, Choice> {
        val o = JSONObject(f.readText())
        o.optJSONObject("songs")?.let { return decode(it) }
        return o.keys().asSequence().associateWith { Choice(offsetMs = o.getLong(it), time = 1) }
    }

    private fun encode(all: Map<String, Choice>) = JSONObject().also { out ->
        all.forEach { (id, c) ->
            out.put(id, JSONObject().put("o", c.offsetMs).put("t", c.time).apply {
                if (c.skip.isNotEmpty()) put("x", JSONArray(c.skip.sorted())).put("p", c.firstOffset)
            })
        }
    }

    private fun decode(o: JSONObject): Map<String, Choice> = o.keys().asSequence().associateWith { id ->
        val c = o.getJSONObject(id)
        val skip = c.optJSONArray("x")
        Choice(
            c.optLong("o").coerceIn(-OFFSET_MAX_MS, OFFSET_MAX_MS),
            if (skip == null) emptySet() else (0 until skip.length()).mapTo(LinkedHashSet()) { skip.getString(it) },
            c.optLong("p"), c.optLong("t"),
        )
    }

    private companion object {
        /** Tope de un desfase que llega de fuera: lo más que se podía ajustar a mano. */
        private const val OFFSET_MAX_MS = 5_000L

        fun offsetsOf(all: Map<String, Choice>) = all.filterValues { it.offsetMs != 0L }.mapValues { it.value.offsetMs }
    }
}
