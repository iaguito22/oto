package io.github.iaguito22.oto.desktop.playback

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.QualityMode
import io.github.iaguito22.oto.playback.Tier
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DesktopStreamTierTest {
    @Test
    fun unaSuscripcionPorResolucionConLaMismaCalidad() = runTest(CoroutineName("resolución")) {
        val qualityKey = stringPreferencesKey("audio_quality")
        val saverKey = booleanPreferencesKey("data_saver")
        suspend fun check(saved: Preferences, mode: QualityMode, saving: Boolean, expected: Tier) {
            var subscriptions = 0
            val store = object : DataStore<Preferences> {
                override val data = flow {
                    // Prefs también inicia observadores de biblioteca en su propio ámbito.
                    if (currentCoroutineContext()[CoroutineName]?.name == "resolución") subscriptions++
                    emit(saved)
                }
                override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                    error("Solo lectura")
            }
            val prefs = Prefs(store, store)

            // Resolución y precarga anteriores. Solo la precarga hacía cortocircuito.
            val saver = prefs.dataSaver.first()
            val quality = prefs.quality.first()
            assertEquals(2, subscriptions)
            assertEquals(mode to saving, quality to saver)
            subscriptions = 0
            val low = prefs.dataSaver.first() && prefs.quality.first() != QualityMode.Max
            assertEquals(if (saving) 2 else 1, subscriptions)
            assertEquals(expected, if (low) Tier.Low else Tier.High)

            assertEquals(mode to saving, prefs.qualityAndDataSaver())
            subscriptions = 0
            assertEquals(expected, prefs.desktopStreamTier())
            assertEquals(1, subscriptions)
        }

        check(preferencesOf(), QualityMode.Auto, false, Tier.High)
        check(preferencesOf(qualityKey to "desconocida", saverKey to true), QualityMode.Auto, true, Tier.Low)
        for (mode in QualityMode.entries) {
            check(preferencesOf(qualityKey to mode.name, saverKey to false), mode, false, Tier.High)
            check(preferencesOf(qualityKey to mode.name, saverKey to true), mode, true,
                if (mode == QualityMode.Max) Tier.High else Tier.Low)
        }
    }
}
