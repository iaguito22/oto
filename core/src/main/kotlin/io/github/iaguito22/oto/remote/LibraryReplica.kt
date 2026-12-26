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
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.TreeSet
import java.util.UUID

data class LinkedLibraryState(val lists: List<LocalPlaylist>, val likes: List<Heard>, val folders: Set<String>, val pinned: Set<String>, val flipped: Set<String>, val likeChanges: Map<String, LikeChange> = emptyMap(), val deletedLists: Set<String> = emptySet())

/**
 * [s] entre comillas, igual en Android y en el PC: `JSONObject.quote` escapa distinto en cada uno (`\/`, `’`), y con él ni
 * el resumen ni las claves de los mismos datos coincidían nunca. Es, byte a byte, lo que escribe el org.json del PC, para
 * coincidir también con versiones anteriores de Oto Desktop.
 */
internal fun StringBuilder.quoteJson(s: String) {
    append('"')
    var from = 0
    for (i in s.indices) {
        val c = s[i]
        val escaped = when {
            c == '"' -> "\\\""
            c == '\\' -> "\\\\"
            c == '/' -> if (i > 0 && s[i - 1] == '<') "\\/" else continue
            c == '\b' -> "\\b"
            c == '\t' -> "\\t"
            c == '\n' -> "\\n"
            c == '\u000c' -> "\\f"
            c == '\r' -> "\\r"
            c < ' ' || c in '\u0080'..'\u009f' || c in '\u2000'..'\u20ff' -> "\\u" + c.code.toString(16).padStart(4, '0')
            else -> continue
        }
        append(s, from, i).append(escaped); from = i + 1
    }
    append(s, from, s.length).append('"')
}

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
    /** Las claves de [entries] en el orden del resumen: ordenarlas todas en cada cambio cuesta más que calcularlo. */
    private val sortedKeys = TreeSet<String>()
    /** Lo último que se comparó: el siguiente cambio solo mira lo que sea distinto de esto. */
    private var previous: LinkedLibraryState? = null
    /** Decisiones de Me gusta que ya están en [entries] (o que perdieron contra una más nueva). */
    private var seenLikeChanges: Map<String, LikeChange> = emptyMap()
    private var observedVersion: List<Any?>? = null
    private var cachedDigest: String? = null
    private var needsPersist = false
    private var clock = 0L
    private var lastPulled: String? = null
    /** Lo último recibido está en [entries] pero no llegó a los ajustes (no se pudieron guardar): hay que repetir la unión. */
    private var unapplied = false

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
            // Android guardaba algunas claves con otro escape: se pasan a la común, y de dos iguales queda la más nueva.
            for (raw in ent.keys().asSequence().filter { commonKey(it) != it }.toList()) {
                val k = commonKey(raw); val record = ent.getJSONObject(raw); val old = ent.optJSONObject(k)
                ent.remove(raw)
                if (old == null || newer(record, old)) ent.put(k, record)
                needsPersist = true
            }
            val it = ent.keys()
            while (it.hasNext()) {
                val k = it.next()
                sortedKeys.add(k)
                val t = ent.getJSONObject(k).optLong("t")
                if (t > maxT) maxT = t
            }
        }
        clock = maxT
        loaded = true
    }

    private fun newer(a: JSONObject, b: JSONObject): Boolean =
        a.getLong("t") > b.getLong("t") || (a.getLong("t") == b.getLong("t") && a.getString("d") > b.getString("d"))

    private fun setEntry(k: String, record: JSONObject) {
        entries.put(k, record); sortedKeys.add(k)
        cachedDigest = null; needsPersist = true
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
            append('['); quoteJson(a); append(','); quoteJson(b); append(']')
        }

    private fun key(a: String, b: String, c: String): String =
        buildString(a.length + b.length + c.length + 12) {
            append('['); quoteJson(a); append(','); quoteJson(b); append(','); quoteJson(c); append(']')
        }

    /** La clave como la escribe [key]: un Oto anterior de Android manda `Rock\/Pop` y para el PC era otro registro. */
    private fun commonKey(raw: String): String {
        if (raw.none { it == '\\' || it in '\u0080'..'\u009f' || it in '\u2000'..'\u20ff' }) return raw
        val parts = JSONArray(raw)
        return buildString(raw.length) {
            append('[')
            for (i in 0 until parts.length()) { if (i > 0) append(','); quoteJson(parts.getString(i)) }
            append(']')
        }
    }

    private lateinit var observed: LinkedLibraryState

    /** Lee los ajustes si no son los de [previousVersion]. */
    private suspend fun observe(previousVersion: List<Any?>?): Boolean {
        val (version, state) = prefs.linkedLibraryIfChanged(previousVersion) ?: return false
        observedVersion = version
        observed = state
        return true
    }

    private fun fields(state: LinkedLibraryState): JSONObject {
        val out = JSONObject()
        state.lists.forEach { l ->
            out.put(key("list", l.id), true)
            out.put(key("name", l.id), l.name)
            l.folder?.let { out.put(key("folder", l.id), it) }
            l.from?.let { out.put(key("from", l.id), it) }
            val ord = JSONArray()
            for (s in l.songs) {
                ord.put(s.id)
                out.put(key("song", l.id, s.id), s.toJson())
            }
            out.put(key("order", l.id), ord)
        }
        state.likes.forEach { out.put(key("liked", it.id), it.toJson()) }
        state.folders.forEach { out.put(key("folders", it), true) }
        state.pinned.forEach { out.put(key("pinned", it), true) }
        state.flipped.forEach { out.put(key("flipped", it), true) }
        return out
    }

    /**
     * Los campos de antes y de ahora. Tras la primera vez, solo los de las listas y los Me gusta que han cambiado:
     * montar la biblioteca entera por cada corazón cuesta cientos de milisegundos en una cuenta grande.
     */
    private fun fieldsToCompare(decided: Map<String, LikeChange>): Pair<JSONObject, JSONObject> {
        val old = previous ?: return materialize() to fields(observed)
        val now = observed
        val (oldLists, newLists) = differing(old.lists, now.lists) { it.id }
        val (oldLikes, newLikes) = differing(old.likes, now.likes) { it.id }
        // Quitar y volver a poner un corazón deja la misma canción con otra decisión, que se guarda con ella.
        val likes = if (decided.isEmpty()) newLikes else newLikes + now.likes.filter { it.id in decided }
        return fields(old.copy(lists = oldLists, likes = oldLikes)) to fields(now.copy(lists = newLists, likes = likes))
    }

    private fun <T> differing(old: List<T>, now: List<T>, id: (T) -> String): Pair<List<T>, List<T>> {
        if (old === now) return emptyList<T>() to emptyList()
        val a = old.associateBy(id); val b = now.associateBy(id)
        // Con ids repetidos los campos de uno pisan los del otro: se compara todo.
        if (a.size != old.size || b.size != now.size) return old to now
        return old.filter { b[id(it)] != it } to now.filter { a[id(it)] != it }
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

    /**
     * Escribe el JSON canónico (claves ordenadas) en trozos, sin crear un String gigante. El texto entra en el resumen
     * que se compara con el otro dispositivo: no puede cambiar ni un byte respecto a versiones anteriores.
     */
    private class CanonicalWriter(private val out: OutputStream) {
        private val buf = StringBuilder(CHUNK + 1024)

        fun raw(text: String) { buf.append(text) }

        fun flush() {
            out.write(buf.toString().toByteArray(Charsets.UTF_8))
            buf.setLength(0)
        }

        fun entry(first: Boolean, key: String, value: Any?) {
            if (!first) buf.append(", ")
            quote(key); buf.append(':'); value(value)
            if (buf.length >= CHUNK) flush()
        }

        fun value(value: Any?) {
            when (value) {
                null, JSONObject.NULL -> buf.append("null")
                is JSONObject -> {
                    val keys = ArrayList<String>(value.length())
                    val it = value.keys()
                    while (it.hasNext()) keys.add(it.next())
                    keys.sort()
                    buf.append('{')
                    for (i in keys.indices) entry(i == 0, keys[i], value.get(keys[i]))
                    buf.append('}')
                }
                is JSONArray -> {
                    buf.append('[')
                    for (i in 0 until value.length()) {
                        if (i > 0) buf.append(", ")
                        value(value.get(i))
                    }
                    buf.append(']')
                }
                is String -> quote(value)
                else -> buf.append(value.toString())
            }
        }

        private fun quote(s: String) = buf.quoteJson(s)

        private companion object { const val CHUNK = 8192 }
    }

    /** Los registros, y su resumen de paso: es la misma pasada para guardarlos y para compararlos. */
    private fun writeEntries(out: OutputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val writer = CanonicalWriter(DigestOutputStream(out, md))
        val ent = entries
        var first = true
        writer.raw("{")
        for (k in sortedKeys) { writer.entry(first, k, ent.get(k)); first = false }
        writer.raw("}")
        writer.flush()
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

    private object Discard : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }

    private suspend fun capture() {
        ensureLoaded()
        if (!observe(observedVersion)) return
        var decided = observed.likeChanges.filter { (id, change) -> seenLikeChanges[id] != change }
        var (before, now) = fieldsToCompare(decided)
        if (recoverUnexplained(before, now)) {
            check(observe(null))
            decided = observed.likeChanges.filter { (id, change) -> seenLikeChanges[id] != change }
            fieldsToCompare(decided).let { before = it.first; now = it.second }
        }
        val ent = entries
        val first = ent.length() == 0
        // Las decisiones se fechan al tocar el corazón, no al reconectar. Incluye
        // desmarcados de canciones ausentes y cambios hechos antes de la primera conexión.
        decided.forEach { (id, change) ->
            val k = key("liked", id)
            val old = ent.optJSONObject(k)
            if (old == null || change.time > old.getLong("t") || (change.time == old.getLong("t") && change.token > old.getString("d"))) {
                setEntry(k, JSONObject().put("t", change.time).put("d", change.token).put("v", now.opt(k) ?: JSONObject.NULL))
            }
            clock = maxOf(clock, change.time)
        }
        fun processKey(k: String) {
            if (k.startsWith("[\"liked\",") && observed.likeChanges.isNotEmpty()) {
                val id = keyPart(k, 1)
                if (id in observed.likeChanges) return
            }
            // La mitad de una unión que sí llegó a los ajustes no es un cambio de aquí: conserva su fecha y su autor.
            if (unapplied && ent.optJSONObject(k)?.let { same(it.opt("v"), now.opt(k)) } == true) return
            if (!same(now.opt(k), before.opt(k))) {
                clock = maxOf(clock + 1, System.currentTimeMillis())
                setEntry(k, JSONObject().put("t", if (first) 0 else clock).put("d", device).put("v", now.opt(k) ?: JSONObject.NULL))
            }
        }
        val nowKeys = now.keys()
        while (nowKeys.hasNext()) processKey(nowKeys.next())
        val beforeKeys = before.keys()
        while (beforeKeys.hasNext()) {
            val k = beforeKeys.next()
            if (!now.has(k)) processKey(k)
        }
        previous = observed
        seenLikeChanges = observed.likeChanges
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
            else if (k.startsWith("[\"liked\",") && observed.likeChanges[keyPart(k, 1)]?.on != false) likes += before.getJSONObject(k).toHeard()
        }
        if (listIds.isEmpty() && likes.isEmpty()) return false
        val songs = HashMap<String, MutableList<Heard>>()
        listIds.forEach { songs[it] = ArrayList() }
        before.keys().forEach { k -> if (k.startsWith("[\"song\",")) songs[keyPart(k, 1)]?.add(before.getJSONObject(k).toHeard()) }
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
        // Sin aplicar no se guarda: al reiniciar, lo recibido que falta en los ajustes parecería borrado aquí.
        if (!needsPersist || unapplied) return
        var digest = ""
        writeAtomically(file) { tmp ->
            tmp.outputStream().use { out ->
                val head = CanonicalWriter(out)
                head.raw("{")
                for (k in records.keys()) if (k != "entries") { head.entry(true, k, records.get(k)); head.raw(",") }
                head.raw("\"entries\":")
                head.flush()
                digest = writeEntries(out)
                out.write('}'.code)
            }
        }
        cachedDigest = digest; needsPersist = false
    }

    /**
     * Una suma por cubo de los registros de aquí. Entran la clave, la fecha y el autor, que es lo que decide [merge]: un
     * registro que coincide en los tres no cambia nada al recibirlo.
     */
    private fun bucketSums(count: Int): LongArray {
        val sums = LongArray(count)
        val ent = entries
        for (k in sortedKeys) {
            val e = ent.getJSONObject(k)
            val h = hash(k, 0)
            sums[h.toInt() and (count - 1)] += hash(e.optString("d"), h xor e.optLong("t"))
        }
        return sums
    }

    /** Igual en los dos dispositivos: no cambiarlo sin cambiar también el nombre del campo [HAVE]. */
    private fun hash(s: String, seed: Long): Long {
        var h = seed * -0x61c8864680b583ebL + -0x340d631b7bdddcdbL
        for (c in s) h = (h xor c.code.toLong()) * 0x100000001b3L
        h = (h xor (h ushr 33)) * -0xae502812aa7333L
        return h xor (h ushr 33)
    }

    /** La orden para pedir la biblioteca. Un Oto anterior no mira [HAVE] y contesta con todo. */
    suspend fun request(): JSONObject = withContext(Dispatchers.IO) {
        lock.withLock {
            capture()
            // Más cubos alargan la pregunta y menos, la respuesta: con esto, unos pocos KB en total.
            var count = 16
            while (count < 4096 && count * count < sortedKeys.size * 8) count *= 2
            val bytes = ByteBuffer.allocate(count * 8).apply { bucketSums(count).forEach { putLong(it) } }
            JSONObject().put("action", "library").put(HAVE, Base64.getEncoder().encodeToString(bytes.array()))
        }
    }

    /** Lo que se contesta a [request]: solo los cubos distintos, o todo si no dice qué tiene. */
    suspend fun answer(command: JSONObject): JSONObject = export(runCatching {
        val raw = Base64.getDecoder().decode(command.getString(HAVE))
        if (raw.size % 8 != 0) return@runCatching null
        val bytes = ByteBuffer.wrap(raw)
        LongArray(raw.size / 8) { bytes.getLong() }.takeIf { it.size in 1..4096 && it.size.countOneBits() == 1 }
    }.getOrNull())

    /**
     * Trae lo que haya cambiado en el otro si su resumen no es el de aquí ni el último que ya se unió. Sin lo segundo,
     * un cambio propio (que recogerá el otro) haría pedírselo todo con cada estado que manda.
     */
    suspend fun pull(remoteDigest: String, ask: suspend (JSONObject) -> JSONObject) {
        // Los registros ya están aquí y el resumen puede coincidir: se aplican sin volver a pedirlos.
        if (unapplied) merge(JSONObject())
        if (remoteDigest == lastPulled) return
        if (remoteDigest != digest()) {
            merge(ask(request()))
            // Si tras el delta el resumen sigue sin cuadrar (p. ej. colisión de cubos), se pide la
            // biblioteca entera UNA vez; al terminar se guarda lastPulled y no se entra en bucle.
            if (remoteDigest.isNotEmpty() && digest() != remoteDigest) {
                merge(ask(JSONObject().put("action", "library")))
            }
        }
        lastPulled = remoteDigest.ifEmpty { null }
    }

    suspend fun export(have: LongArray? = null): JSONObject = withContext(Dispatchers.IO) {
        lock.withLock {
            capture(); persist()
            val ent = entries
            val own = have?.let { bucketSums(it.size) }
            val copy = JSONObject()
            val it = ent.keys()
            while (it.hasNext()) {
                val k = it.next()
                if (own != null) { val b = hash(k, 0).toInt() and (own.size - 1); if (own[b] == have[b]) continue }
                copy.put(k, ent.get(k))
            }
            copy
        }
    }

    suspend fun digest(): String = withContext(Dispatchers.IO) {
        lock.withLock {
            capture(); persist()
            cachedDigest ?: writeEntries(Discard).also { cachedDigest = it }
        }
    }

    suspend fun merge(remote: JSONObject) = withContext(Dispatchers.IO) {
        lock.withLock {
            repeat(4) {
                capture()
                val expected = observed
                val ent = entries
                unapplied = true
                val rKeys = remote.keys()
                while (rKeys.hasNext()) {
                    val raw = rKeys.next()
                    val k = commonKey(raw)
                    val incoming = remote.getJSONObject(raw)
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
                    if (old == null || newer(incoming, old)) setEntry(k, incoming)
                    clock = maxOf(clock, incoming.getLong("t"))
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
                        "song" -> songsByList.getOrPut(keyPart(rawKey, 1)) { ArrayList() }.add(result.getJSONObject(rawKey).toHeard())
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
                val likes = activeLikes.map { it.second.getJSONObject("v").toHeard() }
                // Nada nuevo para los ajustes: comprobarlo es mucho más barato que volver a guardarlos enteros.
                if (lists == expected.lists && likes == expected.likes && folders == expected.folders && pinned == expected.pinned &&
                    flipped == expected.flipped && likeChanges == expected.likeChanges) { unapplied = false; persist(); return@withLock }
                if (prefs.applyLinkedLibrary(expected, lists, likes, folders, pinned, flipped, likeChanges)) {
                    observed = prefs.linkedLibrarySnapshot(); previous = observed; unapplied = false; persist(); return@withLock
                }
            }
            error("La biblioteca está cambiando; se reintentará la sincronización")
        }
    }

    private companion object { const val HAVE = "have" }
}
