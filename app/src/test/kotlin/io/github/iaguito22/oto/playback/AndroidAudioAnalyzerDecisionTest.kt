package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.dj.LongAudio
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    /** Una de horas se analiza otra vez al tener sus primeros minutos, y ya: ni sigue bajando ni se repite. */
    @Test
    fun aLongOneNeedsOnlyItsBeginning() {
        val head = LongAudio.headBytes(170_000_000L, 3 * 3_600_000L)!!
        assertTrue(head < 6_000_000L)
        assertFalse(AndroidAudioAnalyzer.shouldAnalyzePrefix(false, have = head - 1, total = 170_000_000L, before = 1_000_000L, longHead = head))
        assertTrue(AndroidAudioAnalyzer.shouldAnalyzePrefix(false, have = head, total = 170_000_000L, before = 1_000_000L, longHead = head))
        assertFalse(AndroidAudioAnalyzer.shouldAnalyzePrefix(false, have = 90_000_000L, total = 170_000_000L, before = head, longHead = head))
        assertNull(LongAudio.headBytes(4_000_000L, 240_000L))
    }

    @Test
    fun longAudioHeadLengthAddsHeaderAndVbrMargin() {
        val total = 170_000_000L
        val durationMs = 3 * 3_600_000L
        val base = LongAudio.headBytes(total, durationMs)!!
        val withMargin = longAudioHeadLength(total, durationMs)!!
        assertTrue(withMargin > base)
        assertTrue(withMargin == LongAudio.bytesFor(LongAudio.EDGE_MS + 30_000L, total, durationMs))
        assertNull(longAudioHeadLength(4_000_000L, 240_000L))
        assertTrue(longAudioHeadLength(null, durationMs) == LongAudio.headBytes(null, durationMs))
    }
}
