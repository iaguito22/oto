package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.LibraryVault
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsSource
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.lyrics.Word
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.jetbrains.skia.Bitmap
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * Al abrir la letra a mitad de canción, la frase que suena sale la primera y las demás detrás. Con el reloj empezando en
 * cero, todas eran «las últimas» de la cascada y el panel se quedaba vacío medio segundo.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LyricsOpenUiTest {
    @Test fun enPausa() = cascade(playing = false, firstAt = 0, position = 20 * 4_000L + 1_000)
    @Test fun sonando() = cascade(playing = true, firstAt = 0, position = 20 * 4_000L + 1_000)
    @Test fun antesDeLaPrimeraFrase() = cascade(playing = true, firstAt = 30_000, position = 1_000)
    /** La canción que entra en una mezcla: su letra se abre con el reloj ya avanzado, a mitad de una frase. */
    @Test fun cancionQueEntraAMitad() = cascade(playing = true, firstAt = 8_000, position = 8_000 + 7 * 4_000L + 3_000)

    /** La frase que suena (o la primera, si aún no ha empezado) sale enseguida, y la quinta después: la cascada sigue ahí. */
    private fun cascade(playing: Boolean, firstAt: Long, position: Long) {
        val dir = createTempDirectory("letra-abrir").toFile()
        val job = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefs = Prefs(PreferenceDataStoreFactory.create(scope = job) { File(dir, "p.preferences_pb") }, vault = LibraryVault(File(dir, "copias")))
        val lines = List(40) { i -> (firstAt + i * 4_000L).let { Line(it, it + 3_800, listOf(Word(it, it + 3_800, "Frase", space = false))) } }
        val store = LyricsStore(File(dir, "letras")) { _, _ -> LyricsSource.Fetched(Lyrics.Missing, final = true) }
        // Tiempo simulado: las esperas de la cascada y los fotogramas avanzan juntos, vaya como vaya el PC. La primera de todas
        // solo calienta, porque en frío componer la letra tarda más que el rato en que las líneas entran en cascada.
        fun play(): List<Pair<Long, IntArray>> {
            val time = TestCoroutineScheduler()
            val scene = ImageComposeScene(WIDTH, HEIGHT, Density(1f), coroutineContext = StandardTestDispatcher(time)) {
                MaterialTheme(darkColorScheme()) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        MobileLyrics("s1", Lyrics.Synced(lines, "LRCLIB"), false, playing, { position }, {}, store, prefs)
                    }
                }
            }
            try {
                return List(112) { i ->
                    if (i > 0) time.advanceTimeBy(16)
                    time.runCurrent()
                    i * 16L to rows(scene.render(i * 16_000_000L))
                }
            } finally { scene.close() }
        }
        try {
            if (!warm) { play(); warm = true }
            val frames = play()
            // Las frases, por las franjas con texto del último fotograma.
            val last = frames.last().second; val bands = ArrayList<IntRange>(); var from = -1
            for (y in 0..HEIGHT) { val on = y < HEIGHT && last[y] > 12; if (on && from < 0) from = y; if (!on && from >= 0) { bands += from until y; from = -1 } }
            // La que suena se coloca al 30 % del alto; las de encima ya se han cantado y entran con ella.
            val sung = bands.indexOfFirst { it.first >= HEIGHT * 3 / 10 }
            assertTrue("frases a la vista: $bands", sung >= 0 && bands.size > sung + 4)
            fun shownAt(band: IntRange): Long { val full = band.maxOf { last[it] }; return frames.first { (_, r) -> band.maxOf { r[it] } * 2 >= full }.first }
            val first = shownAt(bands[sung]); val fifth = shownAt(bands[sung + 4])
            assertTrue("la que suena sale a los $first ms y la quinta a los $fifth", first < 250 && first + 120 < fifth)
        } finally { job.cancel(); dir.deleteRecursively() }
    }

    /** Lo más claro de cada fila de píxeles. */
    private fun rows(image: org.jetbrains.skia.Image): IntArray = Bitmap().use { b ->
        b.allocN32Pixels(WIDTH, HEIGHT); image.readPixels(b)
        val px = b.readPixels()!!
        IntArray(HEIGHT) { y -> var m = 0; for (x in 0 until WIDTH) m = maxOf(m, px[(y * WIDTH + x) * 4 + 1].toInt() and 255); m }
    }

    private companion object { const val WIDTH = 420; const val HEIGHT = 640; var warm = false }
}
