package io.github.iaguito22.oto.remote

import io.github.iaguito22.oto.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.UUID

data class LinkedLibraryState(val lists: List<LocalPlaylist>, val likes: List<Heard>, val folders: Set<String>, val pinned: Set<String>, val flipped: Set<String>, val likeChanges: Map<String, LikeChange> = emptyMap(), val deletedLists: Set<String> = emptySet())

/** Registros por campo y por canción: dos adiciones simultáneas no se sobrescriben. */
class LibraryReplica(private val prefs: Prefs, private val file: File) {
    private val lock = Mutex()
    private var loaded = false
    private var records = JSONObject()
    private val noticeMutable = MutableStateFlow<String?>(null)
    val notice = noticeMutable.asStateFlow()
    private var device = ""
    private val entries: JSONObject
        get() = records.optJSONObject("entries") ?: JSONObject().also { records.put("entries", it) }
    private var previous: JSONObject? = null
    private var observedVersion: List<Any?>? = null
    private var cachedDigest: String? = null
    private var needsPersist = false
    private var clock = 0L

    private fun ensureLoaded() {
        if (loaded) return
        val existed = file.exists()
        val parsed = if (existed) runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() } else JSONObject()
        records = parsed
        noticeMutable.value = parsed.optString("notice").takeIf { it.isNotBlank() }
        val existingDevice = parsed.optString("device")
        if (existingDevice.isBlank()) {
            device = UUID.randomUUID().toString()
            parsed.put("device", device)
            needsPersist = true
        } else {
            device = existingDevice
            needsPersist = !existed
        }
        val ent = parsed.optJSONObject("entries")
        var maxT = 0L
        if (ent != null) {
            val it = ent.keys()
            while (it.hasNext()) {
                val t = ent.getJSONObject(it.next()).optLong("t")
                if (t > maxT) maxT = t
            }
        }
        clock = maxT
        loaded = true
    }

    /** Extrae elementos de claves `["a","b"]` o `["a","b","c"]` sin instanciar `JSONTokener` si no hay escapes. */
    private fun keyPart(raw: String, index: Int): String {
        if (raw.indexOf('\\') >= 0) return JSONArray(raw).getString(index)
        var pos = 0
        var cur = 0
        val len = raw.length
        while (pos < len) {
            val q1 = raw.indexOf('"', pos)
            if (q1 < 0) break
            val q2 = raw.indexOf('"', q1 + 1)
            if (q2 < 0) break
            if (cur == index) return raw.substring(q1 + 1, q2)
            cur++
            pos = q2 + 1
        }
        return JSONArray(raw).getString(index)
    }

    private fun key(a: String, b: String): String =
        buildString(a.length + b.length + 8) {
            append('[').append(JSONObject.quote(a)).append(',').append(JSONObject.quote(b)).append(']')
        }

    private fun key(a: String, b: String, c: String): String =
        buildString(a.length + b.length + c.length + 12) {
            append('[').append(JSONObject.quote(a)).append(',').append(JSONObject.quote(b)).append(',').append(JSONObject.quote(c)).append(']')
        }

    private fun song(h: Heard) = JSONObject().put("id", h.id).put("title", h.title).put("artist", h.artist).put("artwork", h.artwork).put("artistId", h.artistId)
    private lateinit var observed: LinkedLibraryState

    private suspend fun read(): JSONObject {
        observed = prefs.linkedLibrarySnapshot()
        val out = JSONObject()
        observed.lists.forEach { l ->
            out.put(key("list", l.id), true)
            out.put(key("name", l.id), l.name)
            l.folder?.let { out.put(key("folder", l.id), it) }
            l.from?.let { out.put(key("from", l.id), it) }
            val ord = JSONArray()
            for (s in l.songs) {
                ord.put(s.id)
                out.put(key("song", l.id, s.id), song(s))
            }
            out.put(key("order", l.id), ord)
        }
        observed.likes.forEach { out.put(key("liked", it.id), song(it)) }
        observed.folders.forEach { out.put(key("folders", it), true) }
        observed.pinned.forEach { out.put(key("pinned", it), true) }
        observed.flipped.forEach { out.put(key("flipped", it), true) }
        return out
    }

    /** Comparación estructural sin serializar a String canónico. */
    private fun same(a: Any?, b: Any?): Boolean {
        val na = a == null || a === JSONObject.NULL
        val nb = b == null || b === JSONObject.NULL
        if (na && nb) return true
        if (na || nb) return false
        if (a === b) return true
        return when {
            a is JSONObject && b is JSONObject -> {
                if (a.length() != b.length()) return false
                val keys = a.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (!b.has(k) || !same(a.get(k), b.get(k))) return false
                }
                true
            }
            a is JSONArray && b is JSONArray -> {
                val n = a.length()
                if (n != b.length()) return false
                for (i in 0 until n) if (!same(a.get(i), b.get(i))) return false
                true
            }
            a is String && b is String -> a == b
            else -> a == b || a.toString() == b.toString()
        }
    }

    /** Alimenta SHA-256 directamente en trozos pequeños con el mismo formato canónico sin crear un String gigante. */
    private fun updateCanonicalDigest(md: MessageDigest, buf: StringBuilder, value: Any?) {
        fun flushIfLarge() {
            if (buf.length >= 8192) {
                md.update(buf.toString().toByteArray(Charsets.UTF_8))
                buf.setLength(0)
            }
        }
        when (value) {
            null, JSONObject.NULL -> buf.append("null")
            is JSONObject -> {
                val keys = ArrayList<String>(value.length())
                val it = value.keys()
                while (it.hasNext()) keys.add(it.next())
                keys.sort()
                buf.append('{')
                for (i in keys.indices) {
                    if (i > 0) buf.append(", ")
                    val k = keys[i]
                    buf.append(JSONObject.quote(k)).append(':')
                    updateCanonicalDigest(md, buf, value.get(k))
                    flushIfLarge()
                }
                buf.append('}')
            }
            is JSONArray -> {
                buf.append('[')
                val n = value.length()
                for (i in 0 until n) {
                    if (i > 0) buf.append(", ")
                    updateCanonicalDigest(md, buf, value.get(i))
                    flushIfLarge()
                }
                buf.append(']')
            }
            is String -> buf.append(JSONObject.quote(value))
            else -> buf.append(value.toString())
        }
    }

    private fun computeDigest(ent: JSONObject): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = StringBuilder(8192)
        updateCanonicalDigest(md, buf, ent)
        if (buf.isNotEmpty()) md.update(buf.toString().toByteArray(Charsets.UTF_8))
        val hash = md.digest()
        val hex = CharArray(hash.size * 2)
        val digits = "0123456789abcdef"
        for (i in hash.indices) {
            val v = hash[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(hex)
    }

    private suspend fun capture() {
        ensureLoaded()
        val version = prefs.linkedLibraryVersion()
        if (version == observedVersion) return
        observedVersion = version
        var now = read()
        val before = previous ?: materialize()
        if (recoverUnexplained(before, now)) {
            observedVersion = prefs.linkedLibraryVersion()
            now = read()
        }
        val ent = entries
        val first = ent.length() == 0
        // Las decisiones se fechan al tocar el corazón, no al reconectar. Incluye
        // desmarcados de canciones ausentes y cambios hechos antes de la primera conexión.
        observed.likeChanges.forEach { (id, change) ->
            val k = key("liked", id)
            val old = ent.optJSONObject(k)
            if (old == null || change.time > old.getLong("t") || (change.time == old.getLong("t") && change.token > old.getString("d"))) {
                ent.put(k, JSONObject().put("t", change.time).put("d", change.token).put("v", now.opt(k) ?: JSONObject.NULL))
                cachedDigest = null; needsPersist = true
            }
            clock = maxOf(clock, change.time)
        }
        fun processKey(k: String) {
            if (k.startsWith("[\"liked\",") && observed.likeChanges.isNotEmpty()) {
                val id = keyPart(k, 1)
                if (id in observed.likeChanges) return
            }
            if (!same(now.opt(k), before.opt(k))) {
                cachedDigest = null; needsPersist = true
                clock = maxOf(clock + 1, System.currentTimeMillis())
                ent.put(k, JSONObject().put("t", if (first) 0 else clock).put("d", device).put("v", now.opt(k) ?: JSONObject.NULL))
            }
        }
        val nowKeys = now.keys()
        while (nowKeys.hasNext()) processKey(nowKeys.next())
        val beforeKeys = before.keys()
        while (beforeKeys.hasNext()) {
            val k = beforeKeys.next()
            if (!now.has(k)) processKey(k)
        }
        previous = now
    }

    /**
     * Lo que falta sin que nadie lo borrara (datos ilegibles, un perfil a medias) no es un borrado: se devuelve aquí en
     * vez de quitárselo también al otro dispositivo. Las listas borradas a propósito están en [LinkedLibraryState.deletedLists]
     * y los Me gusta quitados, en [LinkedLibraryState.likeChanges].
     */
    private suspend fun recoverUnexplained(before: JSONObject, now: JSONObject): Boolean {
        val listIds = ArrayList<String>()
        val likes = ArrayList<Heard>()
        before.keys().forEach { k ->
            if (now.has(k)) return@forEach
            if (k.startsWith("[\"list\",")) keyPart(k, 1).let { if (it !in observed.deletedLists) listIds += it }
            else if (k.startsWith("[\"liked\",") && observed.likeChanges[keyPart(k, 1)]?.on != false) likes += heard(before.getJSONObject(k))
        }
        if (listIds.isEmpty() && likes.isEmpty()) return false
        val songs = HashMap<String, MutableList<Heard>>()
        listIds.forEach { songs[it] = ArrayList() }
        before.keys().forEach { k -> if (k.startsWith("[\"song\",")) songs[keyPart(k, 1)]?.add(heard(before.getJSONObject(k))) }
        val lists = listIds.map { id ->
            val order = before.optJSONArray(key("order", id))
            val at = HashMap<String, Int>()
            if (order != null) for (i in 0 until order.length()) at[order.getString(i)] = i
            LocalPlaylist(id, before.optString(key("name", id)).ifEmpty { "Lista" }, songs.getValue(id).sortedWith(compareBy({ at[it.id] ?: Int.MAX_VALUE }, { it.id })),
                before.optString(key("from", id)).ifEmpty { null }, before.optString(key("folder", id)).ifEmpty { null })
        }
        if (lists.isNotEmpty()) prefs.restore(lists, emptySet(), emptySet(), emptySet())
        if (likes.isNotEmpty()) prefs.restoreLiked(likes)
        val note = "Faltaban listas o Me gusta que nadie había borrado. Se han recuperado y no se han quitado del otro dispositivo."
        noticeMutable.value = note; records.put("notice", note); needsPersist = true
        return true
    }

    private fun heard(o: JSONObject) = Heard(
        o.getString("id"),
        o.getString("title"),
        o.getString("artist"),
        o.optString("artwork").takeUnless { it.isBlank() || it == "null" },
        o.optString("artistId").takeUnless { it.isBlank() || it == "null" },
    )

    private fun materialize(): JSONObject = JSONObject().also { out ->
        val ent = entries
        val songsByList = HashMap<String, MutableList<String>>()
        val listIds = ArrayList<String>()
        val it = ent.keys()
        while (it.hasNext()) {
            val k = it.next()
            val e = ent.getJSONObject(k)
            if (!e.isNull("v")) {
                out.put(k, e.get("v"))
                when {
                    k.startsWith("[\"song\",") -> {
                        songsByList.getOrPut(keyPart(k, 1)) { ArrayList() }.add(keyPart(k, 2))
                    }
                    k.startsWith("[\"list\",") -> listIds.add(keyPart(k, 1))
                }
            }
        }
        for (id in listIds) {
            val members = songsByList[id]?.toHashSet().orEmpty()
            val orderKey = key("order", id)
            val order = out.optJSONArray(orderKey)
            val knownSet = HashSet<String>(members.size)
            val merged = JSONArray()
            if (order != null) {
                for (i in 0 until order.length()) {
                    val sid = order.getString(i)
                    if (sid in members && knownSet.add(sid)) merged.put(sid)
                }
            }
            if (knownSet.size < members.size) {
                val extra = ArrayList<String>(members.size - knownSet.size)
                for (sid in members) if (sid !in knownSet) extra.add(sid)
                extra.sort()
                for (sid in extra) merged.put(sid)
            }
            out.put(orderKey, merged)
        }
    }

    private fun persist() {
        if (!needsPersist) return
        val text = records.toString()
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(text)
        // renameTo no reemplaza un destino existente en Windows. Conservar la copia
        // anterior hasta que la nueva esté escrita y sustituirla en una sola operación.
        try {
            Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), REPLACE_EXISTING)
        }
        needsPersist = false
    }

    suspend fun export(): JSONObject = withContext(Dispatchers.IO) {
        lock.withLock {
            capture(); persist()
            val ent = entries
            val copy = JSONObject()
            val it = ent.keys()
            while (it.hasNext()) {
                val k = it.next()
                copy.put(k, ent.get(k))
            }
            copy
        }
    }

    suspend fun digest(): String = withContext(Dispatchers.IO) {
        lock.withLock {
            capture(); persist()
            cachedDigest ?: computeDigest(entries).also { cachedDigest = it }
        }
    }

    suspend fun merge(remote: JSONObject) = withContext(Dispatchers.IO) {
        lock.withLock {
            repeat(4) {
                capture()
                val expected = observed
                val ent = entries
                val rKeys = remote.keys()
                while (rKeys.hasNext()) {
                    val k = rKeys.next()
                    val incoming = remote.getJSONObject(k)
                    val old = ent.optJSONObject(k)
                    if (old != null && old.optString("d") != incoming.optString("d")) {
                        val field = when {
                            k.startsWith("[\"name\",") -> "name"
                            k.startsWith("[\"folder\",") -> "folder"
                            k.startsWith("[\"from\",") -> "from"
                            k.startsWith("[\"order\",") -> "order"
                            else -> null
                        }
                        if (field != null && !same(old.opt("v"), incoming.opt("v"))) {
                            val label = when (field) {
                                "name" -> "el nombre de una lista"
                                "folder" -> "la carpeta de una lista"
                                "order" -> "el orden de una lista"
                                else -> "una lista"
                            }
                            val note = "Se recibieron cambios distintos en $label. Se han conservado las canciones de ambos dispositivos y una copia de las dos versiones."
                            val conflicts = records.optJSONObject("conflicts") ?: JSONObject().also { records.put("conflicts", it) }
                            conflicts.put(k, JSONObject().put("local", old).put("remote", incoming))
                            noticeMutable.value = note; records.put("notice", note); needsPersist = true
                        }
                    }
                    val incT = incoming.getLong("t")
                    if (old == null || incT > old.getLong("t") || (incT == old.getLong("t") && incoming.getString("d") > old.getString("d"))) {
                        ent.put(k, incoming); cachedDigest = null; needsPersist = true
                    }
                    clock = maxOf(clock, incT)
                }
                val result = materialize()
                fun get(kind: String, id: String) = result.opt(key(kind, id))?.takeUnless { it == JSONObject.NULL }
                // Una sola pasada O(N) sobre result en lugar de O(L * N).
                val listIds = ArrayList<String>()
                val songsByList = HashMap<String, MutableList<Heard>>()
                val folders = HashSet<String>()
                val pinned = HashSet<String>()
                val flipped = HashSet<String>()
                val resKeys = result.keys()
                while (resKeys.hasNext()) {
                    val rawKey = resKeys.next()
                    when (keyPart(rawKey, 0)) {
                        "list" -> listIds.add(keyPart(rawKey, 1))
                        "song" -> songsByList.getOrPut(keyPart(rawKey, 1)) { ArrayList() }.add(heard(result.getJSONObject(rawKey)))
                        "folders" -> folders.add(keyPart(rawKey, 1))
                        "pinned" -> pinned.add(keyPart(rawKey, 1))
                        "flipped" -> flipped.add(keyPart(rawKey, 1))
                    }
                }
                val lists = listIds.map { id ->
                    val songs = songsByList[id].orEmpty()
                    val order = get("order", id) as? JSONArray
                    val positions = HashMap<String, Int>((order?.length() ?: 0) * 2)
                    if (order != null) {
                        for (i in 0 until order.length()) positions[order.getString(i)] = i
                    }
                    val sorted = if (songs.size > 1) songs.sortedWith(compareBy({ positions[it.id] ?: Int.MAX_VALUE }, { it.id })) else songs
                    LocalPlaylist(id, get("name", id)?.toString() ?: "Lista", sorted, get("from", id)?.toString(), get("folder", id)?.toString())
                }
                val likeChanges = HashMap<String, LikeChange>()
                val activeLikes = ArrayList<Pair<String, JSONObject>>()
                val eKeys = ent.keys()
                while (eKeys.hasNext()) {
                    val k = eKeys.next()
                    if (!k.startsWith("[\"liked\",")) continue
                    val e = ent.getJSONObject(k)
                    val songId = keyPart(k, 1)
                    val present = !e.isNull("v")
                    likeChanges[songId] = LikeChange(e.getLong("t"), e.getString("d"), present)
                    if (present) activeLikes.add(k to e)
                }
                activeLikes.sortWith(compareByDescending<Pair<String, JSONObject>> { it.second.getLong("t") }.thenBy { it.first })
                val likes = activeLikes.map { heard(it.second.getJSONObject("v")) }
                if (prefs.applyLinkedLibrary(expected, lists, likes, folders, pinned, flipped, likeChanges)) {
                    previous = read(); persist(); return@withLock
                }
            }
            error("La biblioteca está cambiando; se reintentará la sincronización")
        }
    }
}
