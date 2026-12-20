package io.github.iaguito22.oto.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidAudioAnalyzerDecisionTest {
    @Test
    fun retriesWhenNeverSucceededOrWhenWholeTrackBecomesAvailable() {
        // Sin intento exitoso previo (p. ej. un parcial falló antes): debe permitir reintentar.
        assertTrue(AndroidAudioAnalyzer.shouldAnalyzePrefix(needsUpgrade = false, have = 512_000L, total = 3_000_000L, before = null))
        // Ya analizado parcialmente, sigue incompleto: no repite hasta completarse.
        assertFalse(AndroidAudioAnalyzer.shouldAnalyzePrefix(needsUpgrade = false, have = 1_500_000L, total = 3_000_000L, before = 512_000L))
        // Cuando la canción llega entera a caché: debe reanalizar entera.
        assertTrue(AndroidAudioAnalyzer.shouldAnalyzePrefix(needsUpgrade = false, have = 3_000_000L, total = 3_000_000L, before = 512_000L))
        // Si ya se analizó entera y no necesita upgrade: no repite.
        assertFalse(AndroidAudioAnalyzer.shouldAnalyzePrefix(needsUpgrade = false, have = 3_000_000L, total = 3_000_000L, before = 3_000_000L))
        // Si necesita upgrade de versión de análisis: siempre reanaliza.
        assertTrue(AndroidAudioAnalyzer.shouldAnalyzePrefix(needsUpgrade = true, have = 3_000_000L, total = 3_000_000L, before = 3_000_000L))
    }
}
