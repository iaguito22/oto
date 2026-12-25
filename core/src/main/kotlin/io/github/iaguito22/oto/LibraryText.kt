package io.github.iaguito22.oto

import timber.log.Timber
import java.io.Reader
import java.io.StringReader
import java.io.Writer
import java.lang.ref.WeakReference

private val SONG = arrayOf("id", "t", "a", "i", "ai")
private val LIST = arrayOf("id", "n", "s", "f", "d")
private val CHANGE = arrayOf("t", "d", "on")
private val ARTIST = arrayOf("id", "n", "p", "c")
private val COPY = arrayOf("oto", "v", "at", "lists", "liked", "history", "folders", "pinned", "flipped", "followed")

/**
 * Lee de corrido, sin árbol intermedio, el JSON que escribe Oto. Solo acepta lo que org.json lee sin discusión: ante
 * cualquier otra cosa (roto, repetido, un número donde va un texto, un campo desconocido) da null y decide [LibraryJson],
 * que es quien sabe rescatar lo dañado.
 */
internal class LibraryReader private constructor(private val source: Reader) {
    private class Odd : RuntimeException(null, null, false, false)

    private val buf = CharArray(8192)
    private var pos = 0
    private var limit = 0

    private fun odd(): Nothing = throw Odd()

    /** Trae más texto sin perder lo que queda por leer. false: no hay más. */
    private fun fill(): Boolean {
        buf.copyInto(buf, 0, pos, limit)
        limit -= pos
        pos = 0
        val n = source.read(buf, limit, buf.size - limit)
        if (n > 0) limit += n
        return n > 0
    }

    private fun ensure(n: Int) { while (limit - pos < n && fill()) Unit }

    /** El siguiente carácter que no es un espacio, sin pasarlo; null al final. */
    private fun peekOrEnd(): Char? {
        while (true) {
            while (pos < limit) {
                val c = buf[pos]
                if (c != ' ' && c != '\n' && c != '\r' && c != '\t') return c
                pos++
            }
            if (!fill()) return null
        }
    }

    private fun peek(): Char = peekOrEnd() ?: odd()

    private fun eat(c: Char) { if (peek() != c) odd(); pos++ }

    /** Tras un elemento: true si viene otro, false si se cierra con [close]. */
    private fun more(close: Char): Boolean {
        val c = peek()
        pos++
        return if (c == ',') true else if (c == close) false else odd()
    }

    private fun text(): String {
        eat('"')
        var parts: StringBuilder? = null
        while (true) {
            var i = pos
            while (i < limit) { val c = buf[i]; if (c == '"' || c == '\\' || c < ' ') break; i++ }
            if (parts == null && i < limit && buf[i] == '"') return String(buf, pos, i - pos).also { pos = i + 1 }
            val out = parts ?: StringBuilder().also { parts = it }
            out.append(buf, pos, i - pos)
            pos = i
            if (i == limit) { if (!fill()) odd(); continue }
            when (buf[pos++]) {
                '"' -> return out.toString()
                '\\' -> out.append(escaped())
                else -> odd()
            }
        }
    }

    private fun escaped(): Char {
        ensure(5)
        if (pos == limit) odd()
        return when (val c = buf[pos++]) {
            '"', '\\', '/' -> c
            'n' -> '\n'
            't' -> '\t'
            'r' -> '\r'
            'b' -> '\b'
            'f' -> '\u000c'
            'u' -> {
                if (limit - pos < 4) odd()
                var v = 0
                repeat(4) {
                    val d = buf[pos++]
                    v = v * 16 + when (d) { in '0'..'9' -> d - '0'; in 'a'..'f' -> d - 'a' + 10; in 'A'..'F' -> d - 'A' + 10; else -> odd() }
                }
                v.toChar()
            }
            else -> odd()
        }
    }

    private fun number(): Long {
        peek()
        ensure(20)
        val from = pos
        var v = 0L
        while (pos < limit && buf[pos] in '0'..'9') { v = v * 10 + (buf[pos] - '0'); pos++ }
        val n = pos - from
        if (n == 0 || n > 18 || (n > 1 && buf[from] == '0')) odd()
        return v
    }

    private fun word(w: String): Boolean {
        ensure(w.length)
        if (limit - pos < w.length || w.indices.any { buf[pos + it] != w[it] }) return false
        pos += w.length
        return true
    }

    private fun bool(): Boolean { peek(); return if (word("true")) true else if (word("false")) false else odd() }

    /** Qué clave de [names] viene, sin crear su texto. */
    private fun key(names: Array<String>): Int {
        eat('"')
        ensure(10)
        for (k in names.indices) {
            val name = names[k]
            val end = pos + name.length
            if (end >= limit || buf[end] != '"') continue
            var i = 0
            while (i < name.length && buf[pos + i] == name[i]) i++
            if (i == name.length) { pos = end + 1; eat(':'); return k }
        }
        odd()
    }

    /** [field] lee el valor de cada clave. Una repetida no vale: org.json falla en el PC y en Android gana la última. */
    private inline fun obj(names: Array<String>, field: (Int) -> Unit) {
        eat('{')
        if (peek() == '}') { pos++; return }
        var seen = 0
        do {
            val k = key(names)
            if (seen and (1 shl k) != 0) odd()
            seen = seen or (1 shl k)
            field(k)
        } while (more('}'))
    }

    private inline fun <T> list(item: () -> T): List<T> {
        eat('[')
        if (peek() == ']') { pos++; return emptyList() }
        val out = ArrayList<T>()
        do out += item() while (more(']'))
        out.trimToSize()
        return out
    }

    private fun songs(): List<Heard> = list {
        var id = ""; var title = ""; var artist = ""; var artwork = ""; var artistId = ""
        obj(SONG) { k ->
            val v = text()
            when (k) { 0 -> id = v; 1 -> title = v; 2 -> artist = v; 3 -> artwork = v; else -> artistId = v }
        }
        if (id.isEmpty()) odd()
        Heard(id, title, artist, artwork.ifEmpty { null }, artistId.ifEmpty { null })
    }

    private fun lists(): List<LocalPlaylist> = list {
        var id = ""; var name = ""; var from = ""; var folder = ""
        var songs = emptyList<Heard>()
        obj(LIST) { k -> when (k) { 0 -> id = text(); 1 -> name = text(); 2 -> songs = songs(); 3 -> from = text(); else -> folder = text() } }
        if (id.isEmpty()) odd()
        LocalPlaylist(id, name, songs, from.ifEmpty { null }, folder.ifEmpty { null })
    }

    private fun changes(): Map<String, LikeChange> {
        val out = HashMap<String, LikeChange>()
        eat('{')
        if (peek() == '}') { pos++; return out }
        do {
            val id = text()
            eat(':')
            var time = -1L; var token: String? = null; var on: Boolean? = null
            obj(CHANGE) { k -> when (k) { 0 -> time = number(); 1 -> token = text(); else -> on = bool() } }
            if (time < 0 || out.put(id, LikeChange(time, token ?: odd(), on ?: odd())) != null) odd()
        } while (more('}'))
        return out
    }

    private fun followed(): List<FollowedArtist> = list {
        var id = ""; var name = ""; var photo = ""; var channel = ""
        obj(ARTIST) { k -> val v = text(); when (k) { 0 -> id = v; 1 -> name = v; 2 -> photo = v; else -> channel = v } }
        if (id.isEmpty()) odd()
        FollowedArtist(id, name, photo.ifEmpty { null }, channel.ifEmpty { null })
    }

    private fun texts(): Set<String> = list { text() }.toCollection(LinkedHashSet())

    private fun copy(): LibraryCopy {
        var kind = ""; var at = -1L
        var lists: List<LocalPlaylist>? = null; var liked: List<Heard>? = null
        var history = emptyList<Heard>(); var followed = emptyList<FollowedArtist>()
        var folders = emptySet<String>(); var pinned = emptySet<String>(); var flipped = emptySet<String>()
        obj(COPY) { k ->
            when (k) {
                0 -> kind = text()
                1 -> number()
                2 -> at = number()
                3 -> lists = lists()
                4 -> liked = songs()
                5 -> history = songs()
                6 -> folders = texts()
                7 -> pinned = texts()
                8 -> flipped = texts()
                else -> followed = followed()
            }
        }
        if (kind != LibraryCopy.KIND || at < 0) odd()
        return LibraryCopy(at, lists ?: odd(), liked ?: odd(), folders, pinned, flipped, history, followed)
    }

    companion object {
        /** Hasta el final: así también se comprueba la suma de un archivo comprimido. Cualquier tropiezo, y decide el de siempre. */
        private inline fun <T> read(source: Reader, what: LibraryReader.() -> T): T? = try {
            val reader = LibraryReader(source)
            reader.what().takeIf { reader.peekOrEnd() == null }
        } catch (_: Exception) { null }

        fun songs(raw: String): List<Heard>? = read(StringReader(raw)) { songs() }
        fun lists(raw: String): List<LocalPlaylist>? = read(StringReader(raw)) { lists() }
        fun changes(raw: String): Map<String, LikeChange>? = read(StringReader(raw)) { changes() }
        fun copy(source: Reader): LibraryCopy? = read(source) { copy() }
    }
}

/** Escribe ese mismo JSON sin árbol. Con [target], lo va soltando ahí en vez de juntarlo entero en memoria. */
internal class LibraryWriter private constructor(private val target: Writer?, capacity: Int) {
    private val out = StringBuilder(capacity)

    private fun text(s: String) {
        out.append('"')
        var from = 0
        for (i in s.indices) {
            val c = s[i]
            if (c >= ' ' && c != '"' && c != '\\') continue
            out.append(s, from, i)
            from = i + 1
            if (c >= ' ') out.append('\\').append(c)
            else out.append("\\u00").append(HEX[c.code shr 4]).append(HEX[c.code and 15])
        }
        out.append(s, from, s.length).append('"')
    }

    /** Lo que es null no se escribe, como hace org.json. */
    private fun field(key: String, value: String?) {
        if (value == null) return
        if (out.last() != '{') out.append(',')
        name(key)
        text(value)
    }

    private fun name(key: String) { out.append('"').append(key).append("\":") }

    private inline fun <T> list(items: Collection<T>, item: (T) -> Unit) {
        out.append('[')
        var first = true
        for (it in items) {
            if (first) first = false else out.append(',')
            item(it)
            if (target != null && out.length > FLUSH) flush()
        }
        out.append(']')
    }

    private fun flush() { target!!.append(out); out.setLength(0) }

    private fun songs(songs: List<Heard>) = list(songs) {
        out.append('{')
        field("id", it.id); field("t", it.title); field("a", it.artist); field("i", it.artwork); field("ai", it.artistId)
        out.append('}')
    }

    private fun lists(lists: List<LocalPlaylist>) = list(lists) {
        out.append('{')
        field("id", it.id); field("n", it.name); field("f", it.from); field("d", it.folder)
        out.append(',')
        name("s"); songs(it.songs)
        out.append('}')
    }

    private fun changes(changes: Map<String, LikeChange>) {
        out.append('{')
        for ((id, change) in changes) {
            if (out.length > 1) out.append(',')
            text(id)
            out.append(":{\"t\":").append(change.time).append(",\"d\":")
            text(change.token)
            out.append(",\"on\":").append(change.on).append('}')
        }
        out.append('}')
    }

    private fun copy(c: LibraryCopy) {
        out.append("{\"oto\":\"").append(LibraryCopy.KIND).append("\",\"v\":1,\"at\":").append(c.at)
        fun part(key: String, write: () -> Unit) { out.append(','); name(key); write() }
        part("lists") { lists(c.lists) }
        part("liked") { songs(c.liked) }
        part("history") { songs(c.history) }
        part("folders") { list(c.folders.sorted(), ::text) }
        part("pinned") { list(c.pinned.sorted(), ::text) }
        part("flipped") { list(c.flipped.sorted(), ::text) }
        part("followed") { out.append(FollowedJson.write(c.followed).toString()) }
        out.append('}')
    }

    companion object {
        private const val HEX = "0123456789abcdef"
        private const val FLUSH = 32_000
        /** Lo que suele ocupar una canción: para no ir agrandando el texto a base de copias. */
        private const val PER_SONG = 240

        private inline fun build(capacity: Int, what: LibraryWriter.() -> Unit) = LibraryWriter(null, capacity).apply(what).out.toString()

        fun songs(songs: List<Heard>): String = build(songs.size * PER_SONG + 16) { songs(songs) }
        fun lists(lists: List<LocalPlaylist>): String = build(lists.sumOf { it.songs.size + 1 } * PER_SONG + 16) { lists(lists) }
        fun changes(changes: Map<String, LikeChange>): String = build(changes.size * 100 + 16) { changes(changes) }
        fun copy(copy: LibraryCopy): String = build((copy.songs + copy.liked.size) * PER_SONG + 256) { copy(copy) }
        fun copy(copy: LibraryCopy, target: Writer) = LibraryWriter(target, FLUSH + 4096).run { copy(copy); flush() }
    }
}

/**
 * Escribe con [fast] y, antes de darlo por bueno, lo relee: si no dice exactamente [value], o algo falla, escribe [usual], el
 * de org.json. Como [read] solo acepta lo que org.json lee igual, lo guardado lo entiende también un Oto anterior.
 */
internal fun <T : Any> writeChecked(value: T, fast: (T) -> String, read: (String) -> T?, usual: (T) -> String): String {
    val raw = try { fast(value).takeIf { read(it) == value } } catch (_: Exception) { null }
    if (raw == null) Timber.w("biblioteca: se escribe con org.json")
    return raw ?: usual(value)
}

/**
 * Lo que dicen los últimos textos leídos o escritos, para no volver a leer megas que ya están en memoria. Casi siempre es el
 * mismo objeto; si alguien lee mientras se escribe, DataStore puede repartir otro igual, y compararlos cuesta mucho menos que
 * decodificarlo. Guarda dos porque entonces aún se lee el anterior; no retiene el texto cuando DataStore lo suelta.
 */
internal class LastRead<T : Any> {
    /** [sound]: se leyó entero. Lo dañado se vuelve a leer antes de escribir encima, para que quede apartado. */
    private class Known<T>(raw: String, val value: T, val sound: Boolean) {
        private var text = WeakReference(raw)

        fun says(raw: String): Boolean {
            val mine = text.get()
            if (mine === raw) return true
            if (mine != raw) return false
            text = WeakReference(raw)
            return true
        }
    }

    private var last: Known<T>? = null
    private var previous: Known<T>? = null

    @Synchronized fun find(raw: String, damagedToo: Boolean = false): T? {
        if (last?.says(raw) != true) {
            if (previous?.says(raw) != true) return null
            last = previous.also { previous = last }
        }
        return last?.takeIf { it.sound || damagedToo }?.value
    }

    @Synchronized fun written(raw: String, value: T) { previous = last; last = Known(raw, value, true) }

    /** Quien va con retraso puede estar leyendo uno viejo: no echa a lo último escrito. */
    @Synchronized fun read(raw: String, value: T, sound: Boolean) {
        val known = Known(raw, value, sound)
        if (last?.says(raw) != false) last = known else previous = known
    }
}

/** La lista tal como se leería después de guardarla (lo vacío es null), o null si hay algo que no se podría leer. */
internal fun List<Heard>.asStored(): List<Heard>? = when {
    any { it.id.isEmpty() } -> null
    none { it.artwork?.isEmpty() == true || it.artistId?.isEmpty() == true } -> this
    else -> map { it.copy(artwork = it.artwork?.ifEmpty { null }, artistId = it.artistId?.ifEmpty { null }) }
}

@JvmName("listsAsStored")
internal fun List<LocalPlaylist>.asStored(): List<LocalPlaylist>? = map { p ->
    val songs = p.songs.asStored()
    if (p.id.isEmpty() || songs == null) return null
    if (songs === p.songs && p.from != "" && p.folder != "") p
    else p.copy(songs = songs, from = p.from?.ifEmpty { null }, folder = p.folder?.ifEmpty { null })
}
