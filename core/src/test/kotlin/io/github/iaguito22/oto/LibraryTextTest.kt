package io.github.iaguito22.oto

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.random.Random

/** Cómo escribía la 2.5.0, con org.json: lo que hay guardado en los aparatos. */
private object Before {
    fun songs(list: List<Heard>) = JSONArray().apply {
        list.forEach { put(JSONObject().put("id", it.id).put("t", it.title).put("a", it.artist).put("i", it.artwork).put("ai", it.artistId)) }
    }
    fun lists(list: List<LocalPlaylist>) = JSONArray().apply {
        list.forEach { put(JSONObject().put("id", it.id).put("n", it.name).put("s", songs(it.songs)).put("f", it.from).put("d", it.folder)) }
    }
    fun changes(changes: Map<String, LikeChange>) = JSONObject().apply {
        changes.forEach { (id, c) -> put(id, JSONObject().put("t", c.time).put("d", c.token).put("on", c.on)) }
    }
    fun readChanges(raw: String): Map<String, LikeChange> = JSONObject(raw).let { json ->
        json.keys().asSequence().associateWith { id -> json.getJSONObject(id).let { LikeChange(it.getLong("t"), it.getString("d"), it.getBoolean("on")) } }
    }
    fun copy(c: LibraryCopy) = JSONObject()
        .put("oto", "biblioteca").put("v", 1).put("at", c.at)
        .put("lists", lists(c.lists)).put("liked", songs(c.liked)).put("history", songs(c.history))
        .put("folders", JSONArray(c.folders.sorted())).put("pinned", JSONArray(c.pinned.sorted())).put("flipped", JSONArray(c.flipped.sorted()))
        .put("followed", FollowedJson.write(c.followed))
}

class LibraryTextTest {
    private val dir = Files.createTempDirectory("oto-texto").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") })
    private fun song(id: String) = Heard(id, "Canción $id", "Artista", "https://x/$id", "UC$id")

    @After fun close() = runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin(); dir.deleteRecursively(); Unit }

    private val odd = listOf("", "a", "\"", "\\", "/", "</script>", "<<//", "ñ á", "\u0085", "\u2013 “x”", "€", "日本語", "😀🎵", "\n\t\r\b\u000c\u0001",
        "\u0000", "null", "true", "12", "-0", " ", ", ", ": {c}[d]", "\u2028", "\u00a0", "\ufeff", "\u007f", "\ud83d", "'", "#", "//", "/*", "\\u0041", "x".repeat(9000))

    private fun Random.text() = (0..nextInt(4)).joinToString("") { odd[nextInt(if (nextInt(40) == 0) odd.size else odd.size - 1)] }
    private fun Random.maybe() = text().ifEmpty { null }
    private fun Random.song() = Heard("id${nextInt(1000)}" + text(), text(), text(), maybe(), maybe())
    private fun Random.songs() = List(nextInt(6)) { song() }
    private fun Random.lists() = List(nextInt(4)) { LocalPlaylist("l$it" + text(), text(), songs(), maybe(), maybe()) }
    private fun Random.changes() = (0 until nextInt(5)).associate { "id$it" + text() to LikeChange(nextLong(0, 2_000_000_000_000), text(), nextBoolean()) }
    private fun Random.texts() = List(nextInt(4)) { text() }.toSet()
    private fun Random.copy() = LibraryCopy(nextLong(0, 2_000_000_000_000), lists(), songs(), texts(), texts(), texts(), songs(),
        List(nextInt(3)) { FollowedArtist("UC$it" + text(), text(), maybe(), maybe()) })

    @Test fun loNuevoLoLeeLaVersionAnteriorYAlReves() = repeat(2_000) { seed ->
        val r = Random(seed)
        val songs = r.songs(); val lists = r.lists(); val changes = r.changes(); val copy = r.copy()
        assertEquals(LibraryJson.Read(songs, false), LibraryJson.readSongsTolerant(LibraryWriter.songs(songs)))
        assertEquals(LibraryJson.Read(lists, false), LibraryJson.readListsTolerant(LibraryWriter.lists(lists)))
        assertEquals(changes, Before.readChanges(LibraryWriter.changes(changes)))
        assertEquals(copy, LibraryCopy.decodeTolerant(LibraryWriter.copy(copy)))
        // Y sin caer en el lector de siempre.
        assertEquals(songs, LibraryReader.songs(Before.songs(songs).toString()))
        assertEquals(lists, LibraryReader.lists(Before.lists(lists).toString()))
        assertEquals(changes, LibraryReader.changes(Before.changes(changes).toString()))
        assertEquals(copy, LibraryReader.copy(Before.copy(copy).toString().reader()))
        assertEquals(songs, LibraryReader.songs(LibraryWriter.songs(songs)))
        assertEquals(lists, LibraryReader.lists(LibraryWriter.lists(lists)))
        assertEquals(changes, LibraryReader.changes(LibraryWriter.changes(changes)))
    }

    /** El rápido puede no saber; lo que no puede es leer algo distinto de lo que leía org.json, ni dar por sano lo dañado. */
    private fun check(raw: String) {
        LibraryReader.songs(raw)?.let { assertEquals(raw, LibraryJson.Read(it, false), LibraryJson.readSongsTolerant(raw)) }
        LibraryReader.lists(raw)?.let { assertEquals(raw, LibraryJson.Read(it, false), LibraryJson.readListsTolerant(raw)) }
        LibraryReader.changes(raw)?.let { assertEquals(raw, it, Before.readChanges(raw)) }
        LibraryReader.copy(raw.reader())?.let { assertEquals(raw, it, LibraryCopy.decodeTolerant(raw)) }
    }

    @Test fun anteLoRaroCedeAlDeSiempre() {
        val ok = """{"id":"1","t":"T","a":"A"}"""
        listOf(
            "", " ", "null", "[", "]", "{", "[,]", "[$ok", "[$ok,]", "[$ok,,$ok]", "[$ok;$ok]", "[$ok]x", "[$ok]]", "\ufeff[$ok]", "[null]", "[1]", "[\"a\"]", "[[]]", "[{}]",
            "[{'id':'1'}]", "[{id:\"1\"}]", "[{\"id\":1}]", "[{\"id\":\"\"}]", "[{\"id\":null}]", "[{\"id\":\"1\",}]", "[{\"id\"=\"1\"}]", "[{\"id\"=>\"1\"}]", "[{\"id\" \"1\"}]",
            "[{\"id\":\"1\",\"id\":\"2\"}]", "[{\"id\":\"1\",\"i\":null}]", "[{\"id\":\"1\",\"i\":null,\"t\":5}]", "[{\"id\":\"1\",\"x\":\"2\"}]", "[{\"id\":\"1\",\"t\":true}]",
            "[{\"id\":\"1\n2\"}]", "[{\"id\":\"\\x\"}]", "[{\"id\":\"\\u12\"}]", "[{\"id\":\"\\u+123\"}]", "[{\"id\":\"\\'\"}]", "[{\"id\":\"1\"}]//fin", "/**/[$ok]", "#a\n[$ok]", "($ok)",
            "[{\"id\":\"1\",\"s\":null}]", "[{\"id\":\"1\",\"s\":{}}]", "[{\"id\":\"1\",\"s\":\"[]\"}]", "[{\"id\":\"1\",\"s\":[{}]}]", "[{\"id\":\"1\",\"s\":[],\"s\":[]}]",
            """{"a":{"t":"5","d":"x","on":"true"}}""", """{"a":{"t":5.5,"d":"x","on":true}}""", """{"a":{"t":-5,"d":"x","on":true}}""", """{"a":{"t":05,"d":"x","on":true}}""",
            """{"a":{"t":5,"d":"x"}}""", """{"a":{"t":5,"d":"x","on":TRUE}}""", """{"a":{"t":5,"d":"x","on":truex}}""", """{"a":{"t":1e3,"d":"x","on":true}}""",
            """{"a":{"t":99999999999999999999,"d":"x","on":true}}""", """{"a":{"t":1,"d":"x","on":true},"a":{"t":2,"d":"x","on":true}}""",
            """{"oto":"otra","at":1,"lists":[],"liked":[]}""", """{"oto":"biblioteca","at":"1","lists":[],"liked":[]}""", """{"oto":"biblioteca","at":1,"lists":[],"liked":[],"nuevo":1}""",
        ).forEach { raw ->
            assertNull(raw, LibraryReader.songs(raw)); assertNull(raw, LibraryReader.lists(raw))
            assertNull(raw, LibraryReader.changes(raw)); assertNull(raw, LibraryReader.copy(raw.reader()))
        }
        // Raro pero sin discusión: se lee, e igual.
        listOf("[]", " [ ] ", "{}", "[ $ok ,\n\t$ok ]\r\n", "[{\"id\":\"\\u00e1\\/\"}]", "[{\"id\":\"1\"}]", """{"oto":"biblioteca","at":1,"lists":[],"liked":[]}""").forEach { raw ->
            assertTrue(raw, listOf(LibraryReader.songs(raw), LibraryReader.lists(raw), LibraryReader.changes(raw), LibraryReader.copy(raw.reader())).any { it != null })
            check(raw)
        }
    }

    @Test fun unTextoEstropeadoAlAzarNuncaSeLeeDistinto() {
        val bits = listOf("\"", "'", ",", ":", "{", "}", "[", "]", "\\", "\\u", "null", "1", "0", "-", "true", " ", "\n", "#", "//", "=", ";", "\"id\"", "\u0000", "")
        repeat(4_000) { seed ->
            val r = Random(seed)
            val raw = when (seed % 4) { 0 -> Before.songs(r.songs()); 1 -> Before.lists(r.lists()); 2 -> Before.changes(r.changes()); else -> Before.copy(r.copy()) }.toString()
            repeat(4) {
                val at = r.nextInt(raw.length + 1)
                val to = minOf(raw.length, at + r.nextInt(3))
                check(raw.substring(0, at) + bits[r.nextInt(bits.size)] + raw.substring(to))
            }
            check(raw.substring(0, r.nextInt(raw.length)))
        }
    }

    @Test fun laCopiaEnArchivoEsLaMismaYUnaRotaNoSeDaPorBuena() {
        val vault = LibraryVault(File(dir, "copias"))
        repeat(150) { seed ->
            // Un carácter partido no existe en UTF-8: siempre se ha guardado como «?».
            val copy = LibraryCopy.decode(Random(seed).copy().encode().toByteArray().toString(Charsets.UTF_8))!!
            val file = vault.save(copy) ?: return@repeat
            assertEquals(copy, vault.read(file))
            assertEquals(copy, LibraryCopy.decodeTolerant(GZIPInputStream(file.inputStream()).use { it.readBytes() }.toString(Charsets.UTF_8)))
        }
        val copy = LibraryCopy(5, listOf(LocalPlaylist("a", "Una", List(500) { song("$it") })), listOf(song("ñ")))
        val old = File(dir, "vieja.json.gz").apply { GZIPOutputStream(outputStream()).use { it.write(Before.copy(copy).toString().toByteArray()) } }
        assertEquals(copy, vault.read(old))
        val bytes = old.readBytes()
        val bad = File(dir, "rota")
        for (cut in listOf(0, 1, 2, 9, bytes.size / 2, bytes.size - 8, bytes.size - 1)) assertNull("cortada en $cut", vault.read(bad.apply { writeBytes(bytes.copyOf(cut)) }))
        assertNull("suma que no cuadra", vault.read(bad.apply { writeBytes(bytes.copyOf().also { it[bytes.size - 6] = (it[bytes.size - 6] + 1).toByte() }) }))
        assertEquals("exportada, sin comprimir", copy, vault.read(bad.apply { writeText(copy.encode()) }))
        val latin = copy.encode().toByteArray(Charsets.ISO_8859_1)
        assertEquals("un byte que no es UTF-8, como siempre", LibraryCopy.decodeTolerant(latin.toString(Charsets.UTF_8)), vault.read(bad.apply { writeBytes(latin) }))
    }

    private class MemoryStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val gate = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = gate.withLock { transform(state.value).also { state.value = it } }
    }

    /** Son los mismos objetos que se guardaron: nadie los ha vuelto a leer del texto. */
    @Test fun unCambioNoVuelveALeerLoQueYaEstaEnMemoria() = runBlocking {
        val prefs = Prefs(MemoryStore(), MemoryStore())
        val one = song("1"); val two = song("2"); val three = song("3")
        val id = prefs.createPlaylist("Una", listOf(one))
        prefs.toggleLike(one)
        prefs.setLiked(two, true)
        prefs.addToPlaylist(id, three)
        val now = prefs.linkedLibrarySnapshot()
        assertSame(two, now.likes[0]); assertSame(one, now.likes[1])
        assertSame(one, now.lists.single().songs[0]); assertSame(three, now.lists.single().songs[1])
        assertSame(now.likes, prefs.liked.first { it.size == 2 })
        assertSame(now.lists, prefs.playlists.first { it.single().songs.size == 2 })
        assertSame(now.lists, prefs.storedPlaylists())
        assertSame(now.likeChanges, prefs.linkedLibrarySnapshot().likeChanges)
    }

    @Test fun loRecordadoAguantaCopiasDelTextoYLecturasAtrasadas() {
        val texts = List(4) { "texto $it" }
        val last = LastRead<String>()
        last.written(texts[0], "0"); last.written(texts[1], "1")
        val same = String(texts[1].toCharArray())
        assertEquals("DataStore puede releer el archivo: otro objeto, el mismo texto", "1", last.find(same))
        assertEquals("mientras se escribe se lee el anterior", "0", last.find(texts[0]))
        last.written(texts[2], "2")
        last.read(texts[3], "viejo", sound = true); last.read(texts[0], "más viejo", sound = false)
        assertEquals("2", last.find(texts[2]))
        assertNull("lo dañado se vuelve a leer", last.find(texts[0]))
        assertEquals("más viejo", last.find(texts[0], damagedToo = true))
    }

    /** Lo recordado tras escribir tiene que ser lo que saldría al volver a leerlo en el siguiente arranque. */
    @Test fun loRecordadoEsLoGuardado() = runBlocking {
        val main = store("main"); val lists = store("lists")
        val prefs = Prefs(main, lists)
        val bare = Heard("1", "", "", "", "")
        val id = prefs.createPlaylist("Una", listOf(bare, Heard("", "sin id", "A", null)))
        prefs.moveToFolder(id, " ")
        prefs.addLikedAll(listOf(bare, Heard("", "sin id", "A", null)))
        repeat(60) { seed ->
            val r = Random(seed)
            when (seed % 6) {
                0 -> prefs.toggleLike(r.song()); 1 -> prefs.setLikedAll(r.songs(), r.nextBoolean()); 2 -> prefs.addAllToPlaylist(id, r.songs())
                3 -> prefs.createPlaylist(r.text(), r.songs()); 4 -> prefs.toggleLike(prefs.linkedLibrarySnapshot().likes.random(r)); else -> prefs.importPlaylist("src$seed", r.text(), r.songs(), 0, r.text())
            }
            // Otro Prefs sobre los mismos almacenes no recuerda nada.
            assertEquals(Prefs(main, lists).linkedLibrarySnapshot(), prefs.linkedLibrarySnapshot())
        }
    }

    /** Leerla una vez no la da por sana: si no se pudo apartar entonces, se aparta antes de escribir encima. */
    @Test fun loDanadoSeApartaTambienAlEscribirEncima() = runBlocking {
        val vault = LibraryVault(File(dir, "copias"))
        val main = store("main")
        val raw = """[{"id":"1","t":"T","a":"A"},{"t":"sin id"}]"""
        main.edit { it[stringPreferencesKey("liked")] = raw }
        val prefs = Prefs(main, store("lists"), vault)
        assertEquals(listOf("1"), prefs.linkedLibrarySnapshot().likes.map { it.id })
        assertNotNull(vault.notice.value)
        prefs.liked.first()
        vault.dir.deleteRecursively()
        prefs.setLiked(song("9"), true)
        assertEquals(raw, vault.dir.listFiles()!!.single { it.name.startsWith("ilegible-me-gusta") }.readText())
        assertEquals(listOf("9", "1"), prefs.linkedLibrarySnapshot().likes.map { it.id })
    }

    /** Si el escritor rápido falla o lo releído no coincide, cae a org.json y lo guardado sigue leyéndolo la 2.5.0. */
    @Test fun alGuardarSiElEscritorFallaOReleeDistintoUsaOrgJson() {
        var usualCalls = 0
        assertEquals("hola", writeChecked("hola", { it }, { it }) { usualCalls++; "usual:$it" })
        assertEquals(0, usualCalls)
        assertEquals("usual:hola", writeChecked("hola", { error("boom") }, { it }) { usualCalls++; "usual:$it" })
        assertEquals("usual:hola", writeChecked("hola", { "roto" }, { null }) { usualCalls++; "usual:$it" })
        assertEquals("usual:hola", writeChecked("hola", { "otro" }, { it }) { usualCalls++; "usual:$it" })
        assertEquals(3, usualCalls)

        val songs = listOf(song("1"))
        val lists = listOf(LocalPlaylist("a", "Una", songs, "sp:1", "Casa"))
        val changes = mapOf("1" to LikeChange(5, "tok", true))
        val copy = LibraryCopy(7, lists, listOf(song("2")), setOf("Casa"), setOf("a"), setOf("b"), listOf(song("3")),
            listOf(FollowedArtist("UC1", "Artista", "https://i/1", "ch1")))
        assertEquals(LibraryJson.Read(songs, false), LibraryJson.readSongsTolerant(LibraryJson.writeSongs(songs)))
        assertEquals(LibraryJson.Read(lists, false), LibraryJson.readListsTolerant(LibraryJson.writeLists(lists)))
        assertEquals(changes, Before.readChanges(LibraryJson.writeChanges(changes)))
        assertEquals(copy, LibraryCopy.decodeTolerant(copy.encode()))
        assertEquals(copy, LibraryCopy.decode(copy.encodeUsual()))

        // Un carácter partido no vuelve igual tras UTF-8: la copia en archivo usa encodeUsual y sigue siendo legible.
        val vault = LibraryVault(File(dir, "copia-fallback"))
        val surrogate = LibraryCopy(9, listOf(LocalPlaylist("a", "Una \ud83d", listOf(song("1")))), emptyList())
        val saved = vault.save(surrogate)!!
        val expected = LibraryCopy.decodeTolerant(surrogate.encodeUsual().toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8))
        assertEquals(expected, vault.read(saved))
    }
}
