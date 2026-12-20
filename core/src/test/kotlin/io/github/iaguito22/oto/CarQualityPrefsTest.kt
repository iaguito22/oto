package io.github.iaguito22.oto

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CarQualityPrefsTest {
    @Test fun carQualityFollowsPhoneUntilChosenAndSurvivesARestart() = runBlocking {
        val dir = Files.createTempDirectory("oto-car-quality").toFile()
        var job = SupervisorJob()
        fun createPrefs(): Prefs {
            val scope = CoroutineScope(job + Dispatchers.IO)
            fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") })
            return Prefs(store("main"), store("lists"))
        }
        try {
            var prefs = createPrefs()
            // Por defecto, la misma que en el móvil.
            assertNull(prefs.carQuality.first())
            prefs.setQuality(QualityMode.Max)
            prefs.setCarQuality(QualityMode.Auto)
            assertEquals(QualityMode.Auto, prefs.carQuality.first())
            assertEquals(QualityMode.Max, prefs.quality.first())

            job.cancelAndJoin()
            job = SupervisorJob()
            prefs = createPrefs()
            assertEquals(QualityMode.Auto, prefs.carQuality.first())
            prefs.setCarQuality(null)
            assertNull(prefs.carQuality.first())
            assertEquals(QualityMode.Max, prefs.quality.first())
        } finally {
            job.cancelAndJoin()
            dir.deleteRecursively()
        }
    }
}
