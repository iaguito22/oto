package io.github.iaguito22.oto

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.Writer
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.IsoFields
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Lo que no se puede volver a descargar: tus listas, tus Me gusta y los artistas que sigues. Sin cuenta, sesión ni nada que identifique. */
data class LibraryCopy(
    val at: Long,
    val lists: List<LocalPlaylist>,
    val liked: List<Heard>,
    val folders: Set<String> = emptySet(),
    val pinned: Set<String> = emptySet(),
    val flipped: Set<String> = emptySet(),
    val history: List<Heard> = emptyList(),
    val followed: List<FollowedArtist> = emptyList(),
) {
    val isEmpty get() = lists.isEmpty() && liked.isEmpty() && followed.isEmpty()
    val songs get() = lists.sumOf { it.songs.size }

    fun encode(): String = writeChecked(this, LibraryWriter::copy, { LibraryReader.copy(it.reader()) }, LibraryCopy::encodeUsual)

    internal fun encodeUsual(): String = JSONObject()
        .put("oto", KIND).put("v", 1).put("at", at)
        .put("lists", LibraryJson.lists(lists)).put("liked", LibraryJson.songs(liked)).put("history", LibraryJson.songs(history))
        .put("folders", JSONArray(folders.sorted())).put("pinned", JSONArray(pinned.sorted())).put("flipped", JSONArray(flipped.sorted()))
        .put("followed", FollowedJson.write(followed))
        .toString()

    companion object {
        internal const val KIND = "biblioteca"

        /** Null si el texto no es una copia de Oto o le falta algo: una copia a medias no se da por buena. */
        fun decode(text: String): LibraryCopy? = LibraryReader.copy(text.reader()) ?: decodeTolerant(text)

        internal fun decodeTolerant(text: String): LibraryCopy? = runCatching {
            val o = JSONObject(text)
            require(o.optString("oto") == KIND)
            val lists = LibraryJson.readListsTolerant(o.getJSONArray("lists").toString())
            val liked = LibraryJson.readSongsTolerant(o.getJSONArray("liked").toString())
            // Las copias de antes de poder seguir artistas no lo traen.
            val followed = FollowedJson.read(o.opt("followed")?.toString())
            require(!lists.damaged && !liked.damaged && !followed.damaged)
            fun set(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapTo(LinkedHashSet()) { a.getString(it) } }.orEmpty()
            LibraryCopy(o.getLong("at"), lists.value, liked.value, set("folders"), set("pinned"), set("flipped"),
                LibraryJson.readSongsTolerant(o.optJSONArray("history")?.toString()).value, followed.value)
        }.getOrNull()
    }
}

/** Lo que volvería (o ha vuelto) al recuperar una copia. Con esto se puede deshacer. */
data class LibraryRestore(val lists: List<LocalPlaylist>, val songs: Map<String, List<Heard>>, val likes: List<Heard>,
    val followed: List<FollowedArtist> = emptyList()) {
    val songCount get() = songs.values.sumOf { it.size }
    val isEmpty get() = lists.isEmpty() && songs.isEmpty() && likes.isEmpty() && followed.isEmpty()

    /** «2 listas, 14 canciones y 3 Me gusta». */
    fun describe(): String {
        fun n(count: Int, one: String, many: String) = if (count == 0) null else "$count ${if (count == 1) one else many}"
        val parts = listOfNotNull(n(lists.size, "lista", "listas"), n(songCount, "canción de otras listas", "canciones de otras listas"), n(likes.size, "Me gusta", "Me gusta"),
            n(followed.size, "artista que seguías", "artistas que seguías"))
        return if (parts.size < 2) parts.joinToString() else parts.dropLast(1).joinToString(", ") + " y " + parts.last()
    }
}

/**
 * El JSON de las canciones y las listas, el mismo en los ajustes y en las copias. Lo que escribe Oto lo lee [LibraryReader];
 * lo demás, los «Tolerant»: con org.json y rescatando lo que se pueda.
 */
internal object LibraryJson {
    /** [damaged]: había algo que no se pudo leer; [value] es lo que sí. */
    data class Read<T>(val value: T, val damaged: Boolean, val unreadable: Boolean = false)

    fun songs(list: List<Heard>) = JSONArray().apply {
        list.forEach { put(JSONObject().put("id", it.id).put("t", it.title).put("a", it.artist).put("i", it.artwork).put("ai", it.artistId)) }
    }

    fun lists(list: List<LocalPlaylist>) = JSONArray().apply {
        list.forEach { put(JSONObject().put("id", it.id).put("n", it.name).put("s", songs(it.songs)).put("f", it.from).put("d", it.folder)) }
    }

    fun writeSongs(list: List<Heard>): String = writeChecked(list, LibraryWriter::songs, LibraryReader::songs) { songs(it).toString() }

    fun writeLists(list: List<LocalPlaylist>): String = writeChecked(list, LibraryWriter::lists, LibraryReader::lists) { lists(it).toString() }

    fun writeChanges(changes: Map<String, LikeChange>): String = writeChecked(changes, LibraryWriter::changes, LibraryReader::changes) {
        JSONObject().apply {
            it.forEach { (id, change) -> put(id, JSONObject().put("t", change.time).put("d", change.token).put("on", change.on)) }
        }.toString()
    }

    fun readSongs(raw: String?): Read<List<Heard>> =
        raw?.let(LibraryReader::songs)?.let { Read(it, damaged = false) } ?: readSongsTolerant(raw)

    fun readLists(raw: String?): Read<List<LocalPlaylist>> =
        raw?.let(LibraryReader::lists)?.let { Read(it, damaged = false) } ?: readListsTolerant(raw)

    fun readSongsTolerant(raw: String?): Read<List<Heard>> {
        if (raw == null) return Read(emptyList(), false)
        val a = runCatching { JSONArray(raw) }.getOrNull() ?: return Read(emptyList(), damaged = true, unreadable = true)
        return readSongs(a)
    }

    private fun readSongs(a: JSONArray): Read<List<Heard>> {
        val out = ArrayList<Heard>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val id = o.optString("id").ifEmpty { null } ?: continue
            out += Heard(id, o.optString("t"), o.optString("a"), o.optString("i").ifEmpty { null }, o.optString("ai").ifEmpty { null })
        }
        return Read(out, damaged = out.size != a.length())
    }

    fun readListsTolerant(raw: String?): Read<List<LocalPlaylist>> {
        if (raw == null) return Read(emptyList(), false)
        val a = runCatching { JSONArray(raw) }.getOrNull() ?: return Read(emptyList(), damaged = true, unreadable = true)
        var damaged = false
        val out = ArrayList<LocalPlaylist>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i)
            val id = o?.optString("id")?.ifEmpty { null }
            if (id == null) { damaged = true; continue }
            val songs = o.optJSONArray("s")?.let(::readSongs) ?: Read(emptyList(), damaged = o.has("s"))
            damaged = damaged || songs.damaged
            out += LocalPlaylist(id, o.optString("n"), songs.value, o.optString("f").ifEmpty { null }, o.optString("d").ifEmpty { null })
        }
        return Read(out, damaged)
    }
}

/**
 * Copias de la biblioteca en este dispositivo: una al día, guardando las 7 últimas y una por semana de las 4 anteriores.
 * También guarda aparte lo que no se pudo leer, para que ningún cambio lo sobrescriba sin dejar rastro.
 */
class LibraryVault(val dir: File, private val today: () -> LocalDate = LocalDate::now) {
    /** Una copia guardada. Lo que contiene va en el nombre, para enseñarlo sin abrir megas de JSON. */
    data class Entry(val file: File, val date: LocalDate, val lists: Int, val songs: Int, val liked: Int, val before: Boolean)

    private val noticeMutable = MutableStateFlow<String?>(null)
    /** Algo no se pudo leer y se ha tenido que recuperar: para contarlo en Ajustes. */
    val notice = noticeMutable.asStateFlow()

    fun entries(): List<Entry> = dir.listFiles().orEmpty().mapNotNull(::parse)
        .sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.file.name })

    private fun parse(f: File): Entry? {
        val m = NAME.matchEntire(f.name) ?: return null
        val (date, before, l, s, k) = m.destructured
        return runCatching { Entry(f, LocalDate.parse(date), l.toInt(), s.toInt(), k.toInt(), before.isNotEmpty()) }.getOrNull()
    }

    fun read(file: File): LibraryCopy? = readStreaming(file) ?: readTolerant(file)

    /** Sin tener a la vez en memoria el archivo, su texto y su árbol. Null si algo no es como lo escribe Oto. */
    private fun readStreaming(file: File): LibraryCopy? = runCatching {
        file.inputStream().buffered(1 shl 16).use { input ->
            input.mark(2)
            val zipped = input.read() == 0x1f && input.read() == 0x8b
            input.reset()
            // Con este decodificador, un byte que no es UTF-8 es un error, no un «?» que pase por bueno.
            LibraryReader.copy(InputStreamReader(if (zipped) GZIPInputStream(input, 1 shl 16) else input, Charsets.UTF_8.newDecoder()))
        }
    }.getOrNull()

    private fun readTolerant(file: File): LibraryCopy? = runCatching {
        val bytes = file.readBytes()
        // Lo exportado va sin comprimir; lo automático, comprimido.
        val text = if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) GZIPInputStream(bytes.inputStream()).use { it.readBytes() } else bytes
        LibraryCopy.decode(text.toString(Charsets.UTF_8))
    }.getOrNull()

    /** La última copia que se puede leer. */
    fun newest(): LibraryCopy? = entries().asSequence().mapNotNull { read(it.file) }.firstOrNull()

    val hasToday get() = entries().any { !it.before && it.date == today() }

    /** La copia de hoy. Una biblioteca vacía no se guarda: haría sitio a costa de una copia buena. */
    @Synchronized fun save(copy: LibraryCopy, before: Boolean = false): File? {
        if (copy.isEmpty) return null
        val date = today()
        dir.mkdirs()
        val tag = if (before) "-antes-${copy.at}" else ""
        val out = File(dir, "oto-$date$tag.l${copy.lists.size}.c${copy.songs}.m${copy.liked.size}.json.gz")
        writeAtomically(out) { f ->
            fun write(text: (Writer) -> Unit) = OutputStreamWriter(GZIPOutputStream(f.outputStream().buffered()), Charsets.UTF_8).use(text)
            // Como [writeChecked], pero releyendo el archivo: la copia de antes no se sustituye por una que no se lea.
            val good = try { write { LibraryWriter.copy(copy, it) }; readStreaming(f) == copy } catch (_: RuntimeException) { false }
            if (!good) write { it.write(copy.encodeUsual()) }
        }
        val all = entries()
        if (!before) all.filter { !it.before && it.date == date && it.file != out }.forEach { it.file.delete() }
        val keep = keepDates(all.filter { !it.before }.map { it.date })
        all.filter { !it.before && it.date !in keep }.forEach { it.file.delete() }
        all.filter { it.before }.sortedByDescending { it.file.name }.drop(BEFORE).forEach { it.file.delete() }
        return out
    }

    /** Lo que no se pudo leer, tal cual estaba. Una vez por contenido. */
    fun setAside(what: String, raw: ByteArray) {
        val hash = raw.contentHashCode().toUInt().toString(16)
        val out = File(dir, "ilegible-$what-$hash")
        noticeMutable.value = "Una parte de tu biblioteca no se podía leer. Se ha conservado el resto y el original está guardado aparte. Si te falta algo, recupera una copia."
        if (out.exists()) return
        Timber.w("biblioteca ilegible (%s, %d bytes): se guarda aparte", what, raw.size)
        runCatching { dir.mkdirs(); writeAtomically(out) { it.writeBytes(raw) } }.onFailure { Timber.w(it, "no se pudo guardar aparte") }
        dir.listFiles().orEmpty().filter { it.name.startsWith("ilegible-") }.sortedByDescending { it.lastModified() }.drop(ASIDE).forEach { it.delete() }
    }

    /** Una copia cada día que Oto esté abierto. No vuelve. */
    suspend fun keepDaily(prefs: Prefs, firstWaitMs: Long = 30_000) {
        delay(firstWaitMs)
        while (true) {
            runCatching { if (!hasToday) save(prefs.libraryCopy()) }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                Timber.w(it, "copia de la biblioteca")
            }
            delay(3_600_000)
        }
    }

    companion object {
        private const val BEFORE = 3
        private const val ASIDE = 6
        private val NAME = Regex("""oto-(\d{4}-\d\d-\d\d)(-antes-\d+)?\.l(\d+)\.c(\d+)\.m(\d+)\.json\.gz""")

        /** La de esta instalación. */
        val default by lazy { LibraryVault(File(OtoDirs.filesDir, "copias")) }

        /** Las 7 fechas últimas y, de lo anterior, la más nueva de cada una de las 4 semanas siguientes. */
        internal fun keepDates(dates: Collection<LocalDate>): Set<LocalDate> {
            val sorted = dates.distinct().sortedDescending()
            val weekly = sorted.drop(7).groupBy { it.get(IsoFields.WEEK_BASED_YEAR) to it.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }
                .values.map { it.first() }.take(4)
            return (sorted.take(7) + weekly).toSet()
        }

        fun fileName(at: Long): String = "oto-biblioteca-${java.time.Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()}.json"
    }
}

/** Escribe en un temporal y lo pone en su sitio de una vez: un corte a medias deja el anterior intacto. */
fun writeAtomically(file: File, write: (File) -> Unit) {
    file.parentFile?.mkdirs()
    val tmp = File(file.path + ".tmp")
    try {
        write(tmp)
        replaceFile(tmp, file)
    } finally { tmp.delete() }
}

/**
 * Pone [from] en el sitio de [to] de una vez. En Windows, el antivirus o el indexador tienen el archivo abierto un
 * instante y no deja sustituirlo: se reintenta unos 0,6 s antes de darlo por imposible.
 */
internal fun replaceFile(from: File, to: File) {
    var wait = 10L
    while (true) {
        try {
            try { Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE, REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(from.toPath(), to.toPath(), REPLACE_EXISTING) }
            return
        } catch (e: FileSystemException) {
            if (wait > 320 || !from.exists()) throw e
        }
        Thread.sleep(wait)
        wait *= 2
    }
}
