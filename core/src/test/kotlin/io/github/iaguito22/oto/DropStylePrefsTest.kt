package io.github.iaguito22.oto

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DropStylePrefsTest {
    @Test fun buttonsAreOptInAndSurviveARestart() = runBlocking {
        val dir = Files.createTempDirectory("oto-drop-style").toFile()
        var job = SupervisorJob()
        fun createPrefs(): Prefs {
            val scope = CoroutineScope(job + Dispatchers.IO)
            fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") })
            return Prefs(store("main"), store("lists"))
        }
        try {
            var prefs = createPrefs()
            // Por defecto sigue el aro: los botones solo salen si alguien los elige.
            assertEquals(DropStyle.Ring, prefs.dropStyle.first())
            prefs.setDropStyle(DropStyle.Buttons)
            assertEquals(DropStyle.Buttons, prefs.dropStyle.first())

            job.cancelAndJoin()
            job = SupervisorJob()
            prefs = createPrefs()
            assertEquals(DropStyle.Buttons, prefs.dropStyle.first())
        } finally {
            job.cancelAndJoin()
            dir.deleteRecursively()
        }
    }
}
