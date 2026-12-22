package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.playback.InnerTubeXPlayer
import io.github.iaguito22.oto.playback.Tier
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Cuánto se espera de verdad en el PC antes de oír una canción nueva: resolverla, el primer tramo y el archivo entero.
 * Usa la red; solo con OTO_START_PROBE=1 (ids separados por comas en OTO_START_IDS).
 */
class StartupWaitProbeTest {
    @Test fun measure() = runBlocking {
        assumeTrue(System.getenv("OTO_START_PROBE") == "1")
        val ids = System.getenv("OTO_START_IDS").orEmpty().ifEmpty { "fJ9rUzIMcZQ,dQw4w9WgXcQ,kJQP7kiw5Fk,9bZkp7q19f0,JGwWNGJdvx8" }.split(',')
        for (id in ids) {
            val t0 = System.nanoTime()
            fun ms() = (System.nanoTime() - t0) / 1_000_000
            val s = InnerTubeXPlayer.resolve(id, Tier.High).getOrElse { println("ESPERA $id sin stream: ${it.message}"); continue }
            val resolved = ms()
            val f = File.createTempFile("espera", ".part")
            var early = -1L
            try {
                val size = downloadChunked(s.url, s.headers, s.contentLength, f) { got, _ -> if (early < 0 && got >= 256 * 1024) early = ms() }
                println("ESPERA $id resolver=$resolved ms, primer tramo=${early - resolved} ms, entera=${ms() - resolved} ms, ${size / 1024} KB, ${s.quality.codec}")
            } catch (e: Exception) { println("ESPERA $id falla: $e") } finally { f.delete() }
        }
    }
}
