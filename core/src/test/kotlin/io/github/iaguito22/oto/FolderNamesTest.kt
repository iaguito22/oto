package io.github.iaguito22.oto

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.remote.LibraryReplica
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Una carpeta es su nombre: si dos acaban con el mismo, se juntan sin remedio. */
class FolderNamesTest {
    private val dir = createTempDirectory("oto-carpetas").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun clean() { scope.cancel(); dir.deleteRecursively() }

    private fun prefs(name: String) = Prefs(
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name-main.preferences_pb") }),
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name-lists.preferences_pb") }),
    )

    private suspend fun Prefs.inside(folder: String) = storedPlaylists().filter { it.folder == folder }.map { it.name }.toSet()

    /** ARTISTAS con dos listas (sin haberla creado a mano) y Prueba con una. */
    private suspend fun Prefs.seed() {
        moveToFolder(createPlaylist("Uno"), "ARTISTAS")
        moveToFolder(createPlaylist("Dos"), "ARTISTAS")
        createFolder("Prueba")
        moveToFolder(createPlaylist("Tres"), "Prueba")
    }

    @Test fun renamingToAnotherFoldersNameChangesNothing() = runBlocking {
        val p = prefs("a"); p.seed()
        p.togglePin("d:Prueba")
        val before = p.linkedLibrarySnapshot()
        for (name in listOf("ARTISTAS", "artistas", "  Artistas ", "", "   ")) assertEquals(name, false, p.renameFolder("Prueba", name))
        assertEquals(before, p.linkedLibrarySnapshot())
        assertEquals(setOf("Uno", "Dos"), p.inside("ARTISTAS"))
    }

    @Test fun renamingToItsOwnNameOrOnlyTheCaseWorks() = runBlocking {
        val p = prefs("a"); p.seed()
        assertTrue(p.renameFolder("Prueba", " Prueba "))
        assertEquals(setOf("Tres"), p.inside("Prueba"))
        assertTrue(p.renameFolder("Prueba", "PRUEBA"))
        assertEquals(setOf("Tres"), p.inside("PRUEBA"))
        assertEquals(setOf("PRUEBA"), p.folders.first())
        assertTrue(p.renameFolder("PRUEBA", "  Otra  "))
        assertEquals(setOf("Tres"), p.inside("Otra"))
    }

    @Test fun creatingARepeatedFolderSaysNo() = runBlocking {
        val p = prefs("a"); p.seed()
        assertFalse(p.createFolder("artistas "))
        assertFalse(p.createFolder("PRUEBA"))
        assertFalse(p.createFolder(" "))
        assertEquals(setOf("Prueba"), p.folders.first())
        assertTrue(p.createFolder(" Nueva "))
        assertEquals(setOf("Prueba", "Nueva"), p.folders.first())
        // Dos a la vez: solo una se queda el nombre.
        assertEquals(1, listOf("Gym", "gym", "GYM").map { async(Dispatchers.IO) { p.createFolder(it) } }.awaitAll().count { it })
    }

    /** Las que ya existían con nombres que se leen igual siguen siendo dos, y se puede arreglar cambiando una. */
    @Test fun oldLookalikesStayApart() = runBlocking {
        val p = prefs("a")
        p.moveToFolder(p.createPlaylist("Uno"), "Rock")
        p.moveToFolder(p.createPlaylist("Dos"), "rock")
        assertFalse(p.renameFolder("Rock", "ROCK"))
        assertTrue(p.renameFolder("rock", "Rock suave"))
        assertEquals(setOf("Uno"), p.inside("Rock"))
        assertEquals(setOf("Dos"), p.inside("Rock suave"))
    }

    @Test fun renamesAndRefusalsReachTheOtherDevice() = runBlocking {
        val pc = prefs("pc"); val phone = prefs("phone"); pc.seed()
        val a = LibraryReplica(pc, File(dir, "pc.json")); val b = LibraryReplica(phone, File(dir, "phone.json"))
        suspend fun sync() { b.merge(a.export()); a.merge(b.export()) }
        sync()
        assertFalse(phone.renameFolder("Prueba", "artistas"))
        sync()
        assertEquals(setOf("Uno", "Dos"), pc.inside("ARTISTAS"))
        assertTrue(phone.renameFolder("Prueba", "Viajes"))
        sync()
        assertEquals(setOf("Tres"), pc.inside("Viajes"))
        assertEquals(setOf("Viajes"), pc.folders.first())
        assertEquals(setOf("Uno", "Dos"), pc.inside("ARTISTAS"))
    }

    @Test fun whichNamesCountAsTheSame() {
        val have = listOf("ARTISTAS", "Para  el coche", "Café")
        assertEquals("ARTISTAS", folderWithName(" artistas", have))
        assertEquals("Para  el coche", folderWithName("para el coche", have))
        assertEquals("Café", folderWithName("Cafe\u0301", have))
        assertNull(folderWithName("Cafe", have))
        assertNull(folderWithName("  ", have))
        assertNull(folderWithName("artistas", have, renaming = "ARTISTAS"))
    }
}
