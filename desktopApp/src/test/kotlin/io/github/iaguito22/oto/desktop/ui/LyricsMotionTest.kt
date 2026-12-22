package io.github.iaguito22.oto.desktop.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.lyrics.Word
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.jetbrains.skia.Bitmap
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

/**
 * La letra del PC se mueve por fracciones de píxel (#15). Con el texto pegado a píxeles enteros, una subida de 2 px o el
 * final de un desplazamiento se ven a saltos en una pantalla de poca densidad, y no en el móvil.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LyricsMotionTest {
    /** [detail]: contraste entre píxeles vecinos por cantidad de tinta; baja al desenfocar y no depende de la opacidad. */
    private class Shot(val rows: DoubleArray, val detail: Double) {
        /** Centro vertical de lo pintado, en px. */
        val center: Double get() = rows.withIndex().sumOf { it.index * it.value } / rows.sum().coerceAtLeast(1e-6)
    }

    /** Pinta la letra a 120 Hz entre [fromMs] y [toMs] y devuelve la franja [top, bottom) de cada fotograma. */
    private fun film(lines: List<Line>, fromMs: Long, toMs: Long, top: Int, bottom: Int): List<Shot> {
        // En el hilo de la interfaz, como en la app: fuera de él los avisos de Compose llegan un fotograma tarde.
        var shots = emptyList<Shot>()
        javax.swing.SwingUtilities.invokeAndWait { shots = filmHere(lines, fromMs, toMs, top, bottom) }
        return shots
    }

    private fun filmHere(lines: List<Line>, fromMs: Long, toMs: Long, top: Int, bottom: Int): List<Shot> {
        val root = Files.createTempDirectory("oto-letra").toFile()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined + kotlinx.coroutines.SupervisorJob())
        val prefs = Prefs(PreferenceDataStoreFactory.create(scope = scope) { File(root, "p.preferences_pb") })
        val store = LyricsStore(File(root, "lyrics"))
        val lyrics = Lyrics.Synced(lines, "Apple Music")
        var nowMs = fromMs - WARM_MS
        // Tiempo simulado: las esperas de la letra avanzan con los fotogramas, siempre igual y en un solo hilo.
        val time = StandardTestDispatcher()
        val scene = ImageComposeScene(W, H, Density(1.375f), coroutineContext = time) {
            // Sin adelanto en la medida: el reloj de la letra lleva 250 ms de ventaja.
            MobileLyrics("x", lyrics, loading = false, playing = true, position = { nowMs - 250 }, seek = {}, store = store, prefs = prefs)
        }
        val shots = ArrayList<Shot>()
        try {
            var frame = 0L
            while (nowMs < toMs) {
                nowMs = fromMs - WARM_MS + frame * 1000 / 120
                time.scheduler.advanceTimeBy(frame * 1000 / 120 - time.scheduler.currentTime)
                time.scheduler.runCurrent()
                val image = scene.render(frame * 1_000_000_000L / 120)
                if (nowMs >= fromMs) {
                    val bmp = Bitmap().apply { allocPixels(image.imageInfo) }
                    image.readPixels(bmp)
                    val bytes = bmp.readPixels()!!
                    fun ink(x: Int, y: Int) = bytes[(y * W + x) * 4 + 3].toInt() and 0xff
                    val rows = DoubleArray(bottom - top) { y -> (0 until W).sumOf { x -> ink(x, y + top) }.toDouble() }
                    val edges = (top until bottom).sumOf { y -> (1 until W).sumOf { x -> abs(ink(x, y) - ink(x - 1, y)) } }
                    shots += Shot(rows, edges / rows.sum().coerceAtLeast(1.0))
                    System.getenv("OTO_LYRICS_SHOTS")?.let { dir ->
                        if (frame % 12 == 0L) File(dir, "letra-$nowMs.png").writeBytes(image.encodeToData()!!.bytes)
                    }
                    bmp.close()
                }
                image.close()
                frame++
            }
        } finally {
            scene.close()
            root.deleteRecursively()
        }
        return shots
    }

    private fun line(start: Long, end: Long, text: String) = Line(start, end, listOf(Word(start, end, text, false)))

    /** Cuánto se aparta cada fotograma de la recta entre sus vecinos: 0 si va suave, medio píxel o más si va a saltos. */
    private fun jitter(c: List<Double>) = c.windowed(3) { (a, b, d) -> abs(b - (a + d) / 2) }

    private fun report(name: String, c: List<Double>) {
        val j = jitter(c).sorted()
        println("$name: recorrido=%.2f px, temblor p90=%.3f máx=%.3f px\n  ".format(c.max() - c.min(), j[j.size * 9 / 10], j.last()) +
            c.joinToString(" ") { "%.2f".format(java.util.Locale.ROOT, it) })
    }

    @Test
    fun aSungWordRisesSmoothlyInsteadOfInWholePixels() {
        // Una sola palabra: la línea no se desplaza, solo sube y baja la palabra. La fuente de la letra queda fuera.
        val c = film(listOf(line(1_000, 1_900, "mmmm")), 1_100, 2_800, 130, 225).map { it.center }
        report("subida", c)
        assertTrue("tiembla ${jitter(c).max()} px", jitter(c).max() < 0.3)
    }

    @Test
    fun theLineArrivesAtItsPlaceWithoutStepping() {
        // La tercera línea sube a su sitio al empezar; las demás no se ven, así solo se mide esa.
        val lines = (0 until 6).map { line(1_000L + it * 2_000, 2_900L + it * 2_000, if (it == 2) "mmmm" else "\u00a0") }
        val c = film(lines, 5_000, 5_700, 100, 320).map { it.center }
        report("desplazamiento", c)
        val end = c.drop(c.size / 3)
        assertTrue("llega a saltos de ${jitter(end).max()} px", jitter(end).max() < 0.3)
    }

    @Test
    fun farLinesAreBlurredAndComeIntoFocusLittleByLittle() {
        // Solo se ve la quinta línea: a dos de la activa está desenfocada y, al pasar a ser la siguiente, se enfoca.
        // Detrás hay líneas vacías de sobra para que la fuente de la letra no entre en la medida.
        val lines = (0 until 20).map { line(1_000L + it * 2_000, 2_900L + it * 2_000, if (it == 4) "mmmm" else "\u00a0") }
        val shots = film(lines, 6_700, 7_900, 100, 480)
        val d = shots.map { it.detail }
        val steps = d.zipWithNext { a, b -> abs(b - a) }
        println("enfoque: %.3f -> %.3f, mayor salto=%.3f\n  ".format(d.first(), d.last(), steps.max()) + d.joinToString(" ") { "%.3f".format(java.util.Locale.ROOT, it) })
        val c = shots.map { it.center }
        report("línea desenfocada", c)
        assertTrue("no se nota el desenfoque: ${d.first()} -> ${d.last()}", d.first() < d.last() * 0.8)
        assertTrue("el enfoque salta ${steps.max()}", steps.max() < (d.last() - d.first()) * 0.25)
        val end = c.drop(c.size / 2)
        assertTrue("llega a saltos de ${jitter(end).max()} px", jitter(end).max() < 0.3)
    }

    private companion object {
        const val W = 700
        const val H = 500
        const val WARM_MS = 1_500L
    }
}
