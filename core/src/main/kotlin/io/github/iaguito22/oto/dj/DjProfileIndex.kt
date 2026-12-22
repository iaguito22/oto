package io.github.iaguito22.oto.dj

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/**
 * Lo común de los índices ligeros del DJ ([DjTempoIndex], [DjSelectionIndex]): id → perfil en memoria, cargado la
 * primera vez que se pide y guardado en un JSON. Si pasa de [MAX_ENTRIES], se van los analizados hace más tiempo.
 */
abstract class DjProfileIndex<T : Any>(
    private val file: File?,
    private val format: Int,
    private val id: (T) -> String,
    private val at: (T) -> Long,
    private val write: (T) -> JSONObject,
    private val read: (String, JSONObject) -> T?,
) {
    private val map = ConcurrentHashMap<String, T>()
    private val lock = Any()
    @Volatile private var loaded = false
    @Volatile private var dirty = false

    val size: Int get() {
        loadIfNeeded()
        return map.size
    }

    fun get(trackId: String): T? {
        loadIfNeeded()
        return map[trackId]
    }

    /** Cambia lo guardado de [trackId] por lo que diga [next] a partir de lo que había. Devuelve si cambió algo. */
    protected fun update(trackId: String, next: (T?) -> T): Boolean {
        loadIfNeeded()
        synchronized(lock) {
            val old = map[trackId]
            val new = next(old)
            if (new == old) return false
            map[trackId] = new
            dirty = true
            trim()
            return true
        }
    }

    fun save() {
        val f = file ?: return
        if (!dirty) return
        synchronized(lock) {
            if (!dirty) return
            runCatching {
                f.parentFile?.mkdirs()
                val tmp = File(f.parentFile, f.name + ".tmp")
                // Escritura en streaming: evita construir hasta 6.000 JSONObject + un String de varios MB en heap.
                tmp.bufferedWriter(Charsets.UTF_8).use { w ->
                    w.write("{\"format\":")
                    w.write(format.toString())
                    w.write(",\"items\":{")
                    var first = true
                    for ((id, p) in map) {
                        if (!first) w.append(',')
                        first = false
                        w.write(JSONObject.quote(id))
                        w.append(':')
                        w.write(write(p).toString())
                    }
                    w.write("}}")
                }
                // Reemplazo de una vez (en Windows, borrar y renombrar dejaba un instante sin archivo).
                val ok = runCatching {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                }.recoverCatching {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }.isSuccess
                // Si no se pudo escribir, sigue pendiente: se reintenta en el próximo guardado.
                if (ok) dirty = false
            }
        }
    }

    private fun loadIfNeeded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            runCatching {
                val f = file?.takeIf { it.exists() } ?: return@runCatching
                val root = JSONObject(f.readText())
                if (root.optInt("format", 0) != format) return@runCatching
                val items = root.optJSONObject("items") ?: return@runCatching
                for (k in items.keys()) {
                    items.optJSONObject(k)?.let { read(k, it) }?.let { map[k] = it }
                }
            }
            loaded = true
        }
    }

    private fun trim() {
        if (map.size <= MAX_ENTRIES) return
        map.values.sortedBy(at).take(map.size - MAX_ENTRIES).forEach { map.remove(id(it)) }
    }

    private companion object {
        const val MAX_ENTRIES = 6_000
    }
}
