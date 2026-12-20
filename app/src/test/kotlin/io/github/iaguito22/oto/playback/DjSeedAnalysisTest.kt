package io.github.iaguito22.oto.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ronda app 1 (16/12): TAKEDOWN → If The Sun Burns Out Tonight (140 frente a 100 BPM, 2/5) salió a ciegas porque la
 * semilla no tenía análisis cuando el DJ eligió la siguiente. Ahora se analiza antes su principio.
 */
class DjSeedAnalysisTest {
    private val mib = 1L shl 20

    @Test fun theSeedHeadIsReadyWithOneMibOrTheWholeSong() {
        assertFalse(androidDjSeedHeadReady(prefixBytes = 300_000, totalBytes = 4 * mib, downloaded = false, needBytes = mib))
        assertTrue(androidDjSeedHeadReady(prefixBytes = mib, totalBytes = 4 * mib, downloaded = false, needBytes = mib))
        // Más corta que lo pedido: basta con tenerla entera.
        assertTrue(androidDjSeedHeadReady(prefixBytes = 700_000, totalBytes = 700_000, downloaded = false, needBytes = mib))
        // Sin tamaño conocido, solo vale lo pedido.
        assertFalse(androidDjSeedHeadReady(prefixBytes = 700_000, totalBytes = -1, downloaded = false, needBytes = mib))
        assertTrue(androidDjSeedHeadReady(prefixBytes = 0, totalBytes = -1, downloaded = true, needBytes = mib))
    }
}
