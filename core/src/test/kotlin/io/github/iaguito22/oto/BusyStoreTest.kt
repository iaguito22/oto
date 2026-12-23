package io.github.iaguito22.oto

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

class BusyStoreTest {
    /** Otro programa con el archivo abierto: en Windows no deja sustituirlo; en Linux sí, y la prueba pasa sin más. */
    @Test fun unAjusteSeGuardaAunqueOtroProgramaTengaElArchivoAbiertoUnMomento() = runBlocking {
        val dir = Files.createTempDirectory("oto-ocupado").toFile()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val file = File(dir, "oto.preferences_pb")
            val store = OtoDirs.safeStore("prueba", file, LibraryVault(File(dir, "copias")), scope = scope)
            val key = booleanPreferencesKey("ajuste")
            store.edit { it[key] = false }
            val busy = RandomAccessFile(file, "r")
            launch(Dispatchers.IO) { delay(250); busy.close() }
            store.edit { it[key] = true }
            assertEquals(true, store.data.first()[key])
        } finally { scope.cancel(); dir.deleteRecursively() }
    }

    /** Copias de la biblioteca, cola y letras elegidas. */
    @Test fun unArchivoSeSustituyeAunqueOtroProgramaLoTengaAbiertoUnMomento() = runBlocking {
        val dir = Files.createTempDirectory("oto-ocupado").toFile()
        try {
            val file = File(dir, "cola.json").apply { writeText("antes") }
            val busy = RandomAccessFile(file, "r")
            launch(Dispatchers.IO) { delay(250); busy.close() }
            writeAtomically(file) { it.writeText("después") }
            assertEquals("después", file.readText())
            assertEquals(listOf("cola.json"), dir.list()?.toList())
        } finally { dir.deleteRecursively() }
    }
}
