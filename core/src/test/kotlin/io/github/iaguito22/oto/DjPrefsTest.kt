package io.github.iaguito22.oto

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjMood
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DjPrefsTest {
    @Test fun cleanInstallSkipsTheUpdatePromptPermanently() = runBlocking {
        val dir = Files.createTempDirectory("oto-stems-fresh").toFile()
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") })
            val prefs = Prefs(store("main"), store("lists"))
            assertFalse(prefs.shouldOfferStems(updating = false))
            assertFalse(prefs.shouldOfferStems(updating = true))
            // De fábrica, también en listas y radio (22/12).
            assertEquals(StemMixMode.Always, prefs.stemMixMode.first())
        } finally {
            job.cancelAndJoin()
            dir.deleteRecursively()
        }
    }

    @Test fun updatePromptStartsWithSmartMixOffUnlessChosenBefore() = runBlocking {
        val dir = Files.createTempDirectory("oto-stems-update").toFile()
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        try {
            fun prefs(name: String) = Prefs(
                PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") }),
                PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name-lists.preferences_pb") }),
            )
            // Sin elección guardada: la novedad parte de «No».
            val untouched = prefs("sin-eleccion")
            assertTrue(untouched.shouldOfferStems(updating = true))
            assertEquals(SmartMixMode.Off, untouched.smartMixMode.first())
            untouched.finishStemIntro(StemMixMode.Always)
            assertFalse(untouched.shouldOfferStems(updating = true))
            assertEquals(StemMixMode.Always, untouched.stemMixMode.first())
            // Quien ya la había elegido la conserva.
            val chosen = prefs("elegida")
            chosen.setSmartMixMode(SmartMixMode.FastDj)
            assertTrue(chosen.shouldOfferStems(updating = true))
            assertEquals(SmartMixMode.FastDj, chosen.smartMixMode.first())
        } finally {
            job.cancelAndJoin()
            dir.deleteRecursively()
        }
    }

    @Test
    fun smartMixMoodAndModePersistWithSensibleDefaults() = runBlocking {
        val dir = Files.createTempDirectory("oto-dj-prefs").toFile()
        var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        fun createPrefs() = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "main.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "lists.preferences_pb") }),
        )
        try {
            var prefs = createPrefs()
            // Defaults sensatos y compatibilidad con crossfade existente.
            assertEquals(DEFAULT_CROSSFADE, prefs.crossfade.first())
            assertTrue(prefs.smartMix.first())
            assertEquals(DjMood.Auto, prefs.djMood.first())
            assertEquals(DjMode.Club, prefs.djMode.first())
            prefs.setDjMode(DjMode.Normal)
            assertEquals(DjMode.Club, prefs.djMode.first())
            prefs.setDjMode(DjMode.Club)
            assertEquals(DjMode.Club, prefs.djMode.first())

            prefs.setCrossfade(6)

            // Apagar mezcla inteligente funciona de verdad y pasa a usar el fundido clásico configurado.
            prefs.setSmartMixMode(SmartMixMode.Off)
            assertFalse(prefs.smartMix.first())
            assertEquals(6, prefs.crossfade.first())

            prefs.setDjMood(DjMood.Chill)
            prefs.setDjMode(DjMode.Adhd)

            scope.coroutineContext[Job]?.cancelAndJoin()
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            prefs = createPrefs()

            assertEquals(6, prefs.crossfade.first())
            assertFalse(prefs.smartMix.first())
            assertEquals(DjMood.Chill, prefs.djMood.first())
            assertEquals(DjMode.Adhd, prefs.djMode.first())
            assertEquals(SmartMixMode.Off, prefs.smartMixMode.first())
            prefs.setSmartMixMode(SmartMixMode.FastDj)
            assertEquals(SmartMixMode.FastDj, prefs.smartMixMode.first())
            assertFalse(SmartMixMode.FastDj.enabled(false))
            assertTrue(SmartMixMode.FastDj.enabled(true))
            assertFalse(SmartMixMode.Off.enabled(true))
            assertTrue(SmartMixMode.Always.enabled(false))
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
