package io.github.iaguito22.oto

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.iaguito22.oto.remote.LibraryReplica
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Un dato ilegible o una biblioteca vacía de golpe no pueden llevarse las listas por delante. */
class LibrarySafetyTest {
    private val dir = Files.createTempDirectory("oto-seguro").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") })
    private fun song(id: String) = Heard(id, "Canción $id", "Artista", null)
    private val playlistsKey = stringPreferencesKey("playlists")
    private val likedKey = stringPreferencesKey("liked")

    @After fun close() = runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin(); dir.deleteRecursively(); Unit }

    private class CountedStore(private val source: DataStore<Preferences>) : DataStore<Preferences> by source {
        var reads = 0
        var afterRead: (suspend () -> Unit)? = null
        // Contar las consultas directas, sin sumar emisiones de los flujos compartidos de Prefs.
        override val data: Flow<Preferences> get() {
            reads++
            val action = afterRead ?: return source.data
            afterRead = null
            return source.data.onEach { action() }
        }
    }

    @Test fun lecturasPorCapturaYTrasRecuperar() = runBlocking {
        val main = CountedStore(store("main"))
        val lists = CountedStore(store("lists"))
        val prefs = Prefs(main, lists)
        val replica = LibraryReplica(prefs, File(dir, "replica.json"))
        suspend fun capture(): Pair<Int, Int> {
            main.reads = 0
            lists.reads = 0
            replica.export()
            return main.reads to lists.reads
        }
        val id = prefs.createPlaylist("Una")
        prefs.setLiked(song("7"), true)
        val initial = capture()
        val unchanged = capture()
        prefs.renamePlaylist(id, "Otra")
        val changed = capture()
        lists.edit { it.remove(playlistsKey) }
        main.edit { it.remove(likedKey) }
        val recovered = capture()
        val stable = capture()
        val state = prefs.linkedLibrarySnapshot()
        assertEquals("Otra", state.lists.single().name)
        assertEquals("7", state.likes.single().id)
        assertEquals(listOf(1 to 1, 1 to 1, 1 to 1, 2 to 2, 1 to 1),
            listOf(initial, unchanged, changed, recovered, stable))
    }

    @Test fun unaEdicionDuranteLaLecturaSeExportaConSuVersion() = runBlocking {
        val lists = CountedStore(store("lists"))
        val prefs = Prefs(store("main"), lists)
        val replica = LibraryReplica(prefs, File(dir, "replica.json"))
        val id = prefs.createPlaylist("Antes")
        val key = """["name","$id"]"""
        lists.afterRead = { prefs.renamePlaylist(id, "Después") }
        assertEquals("Antes", replica.export().getJSONObject(key).getString("v"))
        assertEquals("Después", replica.export().getJSONObject(key).getString("v"))
    }

    @Test fun unaListaIlegibleNoBorraLasDemas(): Unit = runBlocking {
        val lists = store("lists")
        val prefs = Prefs(store("main"), lists)
        lists.edit { it[playlistsKey] = """[{"id":"a","n":"Buena","s":[{"id":"1","t":"T","a":"A"}]},{"n":"sin id"},{"id":"c","n":"Otra","s":[{"t":"sin id"},{"id":"2","t":"T","a":"A"}]}]""" }
        prefs.createPlaylist("Nueva")
        val now = prefs.linkedLibrarySnapshot().lists
        assertEquals(listOf("Nueva", "Buena", "Otra"), now.map { it.name })
        assertEquals(listOf("2"), now.last().songs.map { it.id })
    }

    @Test fun unMeGustaIlegibleNoBorraLosDemas(): Unit = runBlocking {
        val main = store("main")
        val prefs = Prefs(main, store("lists"))
        main.edit { it[likedKey] = """[{"id":"1","t":"T","a":"A"},{"t":"sin id"},{"id":"3","t":"T","a":"A"}]""" }
        prefs.setLiked(song("9"), true)
        assertEquals(listOf("9", "1", "3"), prefs.linkedLibrarySnapshot().likes.map { it.id })
    }

    @Test fun vaciarseDeGolpeNoSePropagaAlOtroDispositivo(): Unit = runBlocking {
        val listsA = store("a-lists")
        val mainA = store("a")
        val a = Prefs(mainA, listsA)
        val b = Prefs(store("b"), store("b-lists"))
        val ra = LibraryReplica(a, File(dir, "a.json"))
        val rb = LibraryReplica(b, File(dir, "b.json"))
        a.createPlaylist("Una", listOf(song("1"), song("2")))
        val borrada = a.createPlaylist("Dos", listOf(song("3")))
        a.restoreLiked(listOf(song("7")))
        rb.merge(ra.export()); ra.merge(rb.export())
        assertEquals(2, b.linkedLibrarySnapshot().lists.size)
        // Las listas desaparecen sin que nadie las borre.
        listsA.edit { it.remove(playlistsKey) }
        rb.merge(ra.export())
        assertEquals(setOf("Una", "Dos"), b.linkedLibrarySnapshot().lists.map { it.name }.toSet())
        assertEquals(listOf("7"), b.linkedLibrarySnapshot().likes.map { it.id })
        ra.merge(rb.export())
        assertEquals("se recuperan aquí", setOf("Una", "Dos"), a.linkedLibrarySnapshot().lists.map { it.name }.toSet())
        assertEquals(listOf("1", "2"), a.linkedLibrarySnapshot().lists.single { it.name == "Una" }.songs.map { it.id })
        // Un borrado a propósito sí llega.
        a.deletePlaylist(borrada)
        rb.merge(ra.export()); ra.merge(rb.export())
        assertEquals(listOf("Una"), b.linkedLibrarySnapshot().lists.map { it.name })
        assertEquals(listOf("Una"), a.linkedLibrarySnapshot().lists.map { it.name })
    }

    @Test fun deshacerUnBorradoVuelveAProtegerLaLista(): Unit = runBlocking {
        val lists = store("lists")
        val a = Prefs(store("main"), lists)
        val ra = LibraryReplica(a, File(dir, "a.json"))
        // Abrir el flujo compartido antes de escribir: si se abre a mitad, se queda con el valor viejo (ver eventually).
        withTimeout(10_000) { a.playlists.first() }
        val id = a.createPlaylist("Una", listOf(song("1")))
        ra.export()
        val copy = a.playlists.eventually("la lista no se guardó") { it.isNotEmpty() }.single()
        a.deletePlaylist(id)
        a.restore(listOf(copy), emptySet(), emptySet(), emptySet())
        ra.export()
        lists.edit { it.remove(playlistsKey) }
        ra.export()
        assertTrue(a.linkedLibrarySnapshot().lists.any { it.id == id })
    }

    /** «Deshacer» tras deshacer una carpeta: todo como estaba, y también en el otro dispositivo. */
    @Test fun unaCarpetaDeshechaVuelveIgual(): Unit = runBlocking {
        val a = Prefs(store("a"), store("a-lists"))
        val b = Prefs(store("b"), store("b-lists"))
        val ra = LibraryReplica(a, File(dir, "a.json"))
        val rb = LibraryReplica(b, File(dir, "b.json"))
        suspend fun sync() { rb.merge(ra.export()); ra.merge(rb.export()); rb.merge(ra.export()) }
        val tres = a.createPlaylist("Tres", listOf(song("3")))
        val dos = a.createPlaylist("Dos", listOf(song("2")))
        a.createPlaylist("Suelta", listOf(song("9")))
        val uno = a.createPlaylist("Uno", listOf(song("1")))
        a.createFolder("Viajes")
        for (id in listOf(tres, dos, uno)) a.moveToFolder(id, "Viajes")
        a.togglePin("d:Viajes")
        val mode = PlaylistMode(shuffle = false, loop = LoopMode.All)
        a.setPlaylistMode("folder:Viajes", mode)
        sync()
        val before = a.linkedLibrarySnapshot().lists
        val folderB = b.linkedLibrarySnapshot().lists.associate { it.id to it.folder }
        assertEquals("Viajes", folderB[uno])

        val gone = a.ungroup("Viajes")
        sync()
        assertTrue(a.linkedLibrarySnapshot().lists.all { it.folder == null })
        assertTrue(b.linkedLibrarySnapshot().lists.all { it.folder == null })
        assertTrue("Viajes" !in a.folders.first())
        assertTrue(a.pinned.first().isEmpty())

        a.regroup(gone)
        sync()
        assertEquals(before, a.linkedLibrarySnapshot().lists)
        assertTrue("Viajes" in a.folders.first())
        assertEquals(setOf("d:Viajes"), a.pinned.first())
        a.playlistModes.eventually("el modo no se guardó") { it["folder:Viajes"] == mode }
        assertEquals(folderB, b.linkedLibrarySnapshot().lists.associate { it.id to it.folder })
    }

    /** Lo que se haya hecho con las listas mientras tanto manda: ni resucita una borrada ni saca una de otra carpeta. */
    @Test fun deshacerNoPisaLoHechoDespues(): Unit = runBlocking {
        val a = Prefs(store("main"), store("lists"))
        val una = a.createPlaylist("Una"); val dos = a.createPlaylist("Dos"); val tres = a.createPlaylist("Tres")
        for (id in listOf(una, dos, tres)) a.moveToFolder(id, "Viajes")
        val gone = a.ungroup("Viajes")
        a.moveToFolder(una, "Casa")
        a.deletePlaylist(dos)
        a.regroup(gone)
        assertEquals(mapOf(una to "Casa", tres to "Viajes"), a.linkedLibrarySnapshot().lists.associate { it.id to it.folder })
        assertTrue("no estaba fijada", a.pinned.first().isEmpty())
    }

    @Test fun unaCarpetaVaciaTambienVuelve(): Unit = runBlocking {
        val a = Prefs(store("main"), store("lists"))
        a.createFolder("Vacía")
        val gone = a.ungroup("Vacía")
        assertTrue(a.folders.first().isEmpty())
        a.regroup(gone)
        assertEquals(setOf("Vacía"), a.folders.first())
    }

    @Test fun deshacerUnificaConCarpetaDeOtraMayuscula(): Unit = runBlocking {
        val a = Prefs(store("main"), store("lists"))
        val una = a.createPlaylist("Una")
        a.createFolder("Viajes")
        a.moveToFolder(una, "Viajes")
        val oldMode = PlaylistMode(shuffle = true, loop = LoopMode.One)
        val newMode = PlaylistMode(shuffle = false, loop = LoopMode.All)
        a.setPlaylistMode("folder:Viajes", oldMode)
        val gone = a.ungroup("Viajes")
        a.createFolder("viajes")
        a.setPlaylistMode("folder:viajes", newMode)
        a.regroup(gone)
        assertEquals(setOf("viajes"), a.folders.first())
        assertEquals("viajes", a.linkedLibrarySnapshot().lists.single { it.id == una }.folder)
        a.playlistModes.eventually("el modo no se guardó") { it["folder:viajes"] == newMode }
        a.playlistModes.eventually("el modo no se guardó") { it["folder:Viajes"] == null }
    }
}

class LibraryVaultTest {
    private val dir = Files.createTempDirectory("oto-copias").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var day = java.time.LocalDate.of(2026, 12, 21)
    private val vault = LibraryVault(File(dir, "copias")) { day }
    private fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") })
    private fun song(id: String) = Heard(id, "Canción «$id»", "Artista", "https://x/$id", "UC$id")

    @After fun close() = runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin(); dir.deleteRecursively(); Unit }

    @Test fun laCopiaVuelveIgual() {
        val copy = LibraryCopy(5, listOf(LocalPlaylist("a", "Una", listOf(song("1")), "spotify:1", "Casa"), LocalPlaylist("b", "Vacía", emptyList())),
            listOf(song("2")), setOf("Casa"), setOf("a"), setOf("b"), listOf(song("3")))
        assertEquals(copy, LibraryCopy.decode(copy.encode()))
        assertEquals(copy, vault.read(vault.save(copy)!!))
        val e = vault.entries().single()
        assertEquals(listOf(2, 1, 1), listOf(e.lists, e.songs, e.liked))
    }

    @Test fun unArchivoCortadoOAjenoNoEsUnaCopia() {
        val text = LibraryCopy(5, listOf(LocalPlaylist("a", "Una", listOf(song("1")))), emptyList()).encode()
        assertEquals(null, LibraryCopy.decode(text.dropLast(20)))
        assertEquals(null, LibraryCopy.decode("{}"))
        assertEquals(null, LibraryCopy.decode("""{"oto":"biblioteca","at":1,"liked":[]}"""))
    }

    @Test fun unaAlDiaSieteDiasYCuatroSemanas() {
        repeat(60) { i ->
            day = java.time.LocalDate.of(2026, 10, 1).plusDays(i.toLong())
            vault.save(LibraryCopy(i.toLong(), listOf(LocalPlaylist("a", "Una", listOf(song("$i")))), emptyList()))
            vault.save(LibraryCopy(i.toLong(), listOf(LocalPlaylist("a", "Una", listOf(song("$i"), song("x")))), emptyList()))
        }
        val dates = vault.entries().map { it.date }
        assertEquals(11, dates.size)
        assertEquals((0L..6L).map { day.minusDays(it) }, dates.take(7))
        assertEquals("la más nueva de cada semana", 4, dates.drop(7).map { it.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR) }.toSet().size)
        assertTrue(vault.hasToday)
        assertEquals("la última del día sustituye", 2, vault.entries().first().songs)
        assertEquals("vacía no se guarda", null, vault.save(LibraryCopy(1, emptyList(), emptyList())))
    }

    @Test fun recuperarSoloAnadeYSePuedeDeshacer(): Unit = runBlocking {
        val prefs = Prefs(store("main"), store("lists"), vault)
        val una = prefs.createPlaylist("Una", listOf(song("1"), song("2")))
        val dos = prefs.createPlaylist("Dos", listOf(song("3")))
        prefs.setLiked(song("7"), true); prefs.setLiked(song("8"), true)
        val copy = prefs.libraryCopy()
        prefs.deletePlaylist(dos)
        prefs.removeFromPlaylist(una, "1"); prefs.addToPlaylist(una, song("4"))
        prefs.setLiked(song("8"), false)
        val before = prefs.linkedLibrarySnapshot()

        val back = prefs.restoreCopy(copy)
        assertEquals("1 lista y 1 canción de otras listas", back.describe())
        val now = prefs.linkedLibrarySnapshot()
        assertEquals(listOf("2", "4", "1"), now.lists.single { it.id == una }.songs.map { it.id })
        assertEquals(listOf("3"), now.lists.single { it.id == dos }.songs.map { it.id })
        assertEquals("lo que quitaste sigue quitado", listOf("7"), now.likes.map { it.id })
        assertTrue("copia de antes de recuperar", vault.entries().single().before)

        prefs.undoRestore(back)
        assertEquals(before.lists, prefs.linkedLibrarySnapshot().lists)
        assertEquals(before.likes, prefs.linkedLibrarySnapshot().likes)
    }

    @Test fun siNoSeLeeNadaValeLaUltimaCopiaYElOriginalQuedaAparte(): Unit = runBlocking {
        val lists = store("lists")
        val prefs = Prefs(store("main"), lists, vault)
        prefs.createPlaylist("Una", listOf(song("1")))
        vault.save(prefs.libraryCopy())
        lists.edit { it[stringPreferencesKey("playlists")] = """[{"id":"a","n":"Cort""" }
        prefs.createPlaylist("Nueva")
        assertEquals(listOf("Nueva", "Una"), prefs.linkedLibrarySnapshot().lists.map { it.name })
        assertEquals("""[{"id":"a","n":"Cort""", vault.dir.listFiles()!!.single { it.name.startsWith("ilegible-listas") }.readText())
        assertTrue(vault.notice.value != null)
    }

    @Test fun unAlmacenRotoNoImpideAbrirYRecuperaLaBiblioteca(): Unit = runBlocking {
        vault.save(LibraryCopy(5, listOf(LocalPlaylist("a", "Una", listOf(song("1")))), listOf(song("2")), folders = setOf("Casa")))
        val main = File(dir, "oto.preferences_pb").apply { writeBytes(ByteArray(64) { 0x7f }) }
        val lists = File(dir, "oto_lists.preferences_pb").apply { writeBytes(ByteArray(64) { 0x7f }) }
        val prefs = Prefs(OtoDirs.safeStore("oto", main, vault, scope = scope), OtoDirs.safeStore("oto_lists", lists, vault, scope = scope), vault)
        val now = prefs.linkedLibrarySnapshot()
        assertEquals(listOf("Una"), now.lists.map { it.name })
        assertEquals(listOf("2"), now.likes.map { it.id })
        assertEquals(setOf("Casa"), now.folders)
        assertTrue(prefs.tutorialDone.first())
        prefs.createPlaylist("Sigue")
        assertEquals(2, prefs.linkedLibrarySnapshot().lists.size)
    }

    @Test fun ajustesEnsenaAntesDeRecuperarYPermiteDeshacer(): Unit = runBlocking {
        val prefs = Prefs(store("main"), store("lists"), vault)
        val una = prefs.createPlaylist("Una", listOf(song("1"), song("2")))
        val out = File(dir, "fuera.json")
        val copies = LibraryCopies(prefs, vault)
        copies.export(out::writeText)
        copies.open(out)
        assertEquals("No falta nada: tienes todo lo que hay en ese archivo.", copies.state.value.message)
        prefs.deletePlaylist(una)
        copies.open(out)
        assertEquals("1 lista", copies.state.value.chosen!!.back.describe())
        assertEquals("solo se enseña", 0, prefs.linkedLibrarySnapshot().lists.size)
        copies.restore()
        assertEquals(1, prefs.linkedLibrarySnapshot().lists.size)
        copies.undo()
        assertEquals(0, prefs.linkedLibrarySnapshot().lists.size)
        copies.open(File(dir, "main.preferences_pb"))
        assertTrue(copies.state.value.message!!.startsWith("Eso no es una copia"))
        assertEquals("Hoy", LibraryCopies.title(LibraryVault.Entry(out, day, 1, 1, 1, false), day))
        assertEquals("Antes de recuperar, ayer", LibraryCopies.title(LibraryVault.Entry(out, day.minusDays(1), 1, 1, 1, true), day))
        assertEquals("5 de diciembre", LibraryCopies.title(LibraryVault.Entry(out, java.time.LocalDate.of(2026, 12, 5), 1, 1, 1, false), day))
    }
}
