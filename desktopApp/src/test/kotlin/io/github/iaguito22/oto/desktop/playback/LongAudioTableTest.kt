package io.github.iaguito22.oto.desktop.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Cuánto tarda en sonar según lo que dure, con un servidor local que imita la conexión. Tarda un par de minutos y necesita 1 GB
 * de disco: solo con OTO_LARGAS_TABLA=archivo.tsv.
 */
class LongAudioTableTest {
    @Test fun measure() {
        val out = System.getenv("OTO_LARGAS_TABLA").orEmpty()
        assumeTrue(out.isNotEmpty() && DesktopTools.find("ffmpeg") != null)
        val dir = Files.createTempDirectory("oto-largas-tabla").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val rows = File(out).apply { parentFile.mkdirs(); writeText("minutos\tMB\tcaso\tconexion_KBs\tprimer_byte_ms\tprimer_sonido_ms\tbajado_MB\terror\n") }
        try {
            for (minutes in listOf(4, 60, 180, 600)) {
                val file = AudioServer.opus(dir, "$minutes.webm", minutes)
                for (rate in listOf(10_000_000L, 150_000L)) for (case in listOf("inicio", "sin duración", "por en medio")) {
                    AudioServer(file, rate, latencyMs = 60).use { server ->
                        var error: Throwable? = null
                        var fake: FakeOutput? = null
                        val engine = DesktopAudioEngine(File(dir, "c-$minutes-$rate-$case"), scope, {}, { error = it }).apply { outputForTest = { FakeOutput().also { fake = it } } }
                        val from = if (case == "por en medio") minutes * 30_000L else 0L
                        val limit = if (minutes == 4) 40_000 else 5_000
                        val t = System.nanoTime()
                        fun ms() = (System.nanoTime() - t) / 1_000_000
                        engine.loadAndPlay("k", server.url(), emptyMap(), file.length(), if (case == "sin duración") 0L else minutes * 60_000L, "opus", true, from, "k")
                        var first = -1L; var sound = -1L
                        while (ms() < limit && sound < 0 && error == null) {
                            if (first < 0 && server.sent.get() > 0) first = ms()
                            if (fake?.isRunning == true && engine.currentPositionMs() > from) sound = ms()
                            Thread.sleep(2)
                        }
                        rows.appendText("$minutes\t${file.length() / 1_000_000}\t$case\t${rate / 1000}\t$first\t${if (sound >= 0) sound else ">$limit"}\t${server.sent.get() / 100_000 / 10.0}\t${error ?: ""}\n")
                        engine.stop()
                    }
                    Thread.sleep(150)
                }
                dir.listFiles()?.forEach { it.deleteRecursively() }
            }
        } finally { scope.cancel(); dir.deleteRecursively() }
    }
}
