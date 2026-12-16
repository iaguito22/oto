package io.github.iaguito22.oto.dj

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Un análisis entero de antes de Beat This (v5–v7, rejilla de envolventes) no vale como definitivo: en Android solo se
 * pedía reanalizar lo que no estaba entero, y la caché vieja mandaba en la rejilla de las mezclas para siempre.
 */
class AudioMetricsCurrentTest {
    private fun whole(version: Int) = AudioMetrics(
        trackId = "t",
        durationMs = 200_000L,
        analyzedMs = 200_000L,
        analysisVersion = version,
    )

    @Test fun `un análisis entero viejo hay que repetirlo`() {
        for (v in 5 until AudioMetrics.VERSION) {
            assertTrue(whole(v).coversWholeSong)
            assertFalse("v$v", whole(v).isCurrentWhole)
        }
    }

    @Test fun `uno entero y de ahora vale`() {
        assertTrue(whole(AudioMetrics.VERSION).isCurrentWhole)
        assertFalse(whole(AudioMetrics.VERSION).copy(analyzedMs = 60_000L).isCurrentWhole)
    }
}
