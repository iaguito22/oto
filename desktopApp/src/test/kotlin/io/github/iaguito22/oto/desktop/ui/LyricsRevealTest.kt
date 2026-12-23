package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.LibraryVault
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.desktop.texts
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalComposeUiApi::class)
class LyricsRevealTest {
    private val frame = 1 / 120f

    private fun LyricsReveal.run(target: Float, frames: Int, step: Float = frame) = List(frames) { advance(target, step); progress }

    @Test fun abreConReboteYPronto() {
        val path = LyricsReveal().run(1f, 90)
        assertTrue("llega en ${path.indexOfFirst { it >= 1f }} fotogramas", path.indexOfFirst { it >= 1f } in 5..30)
        assertTrue("rebote ${path.max()}", path.max() in 1.01f..1.08f)
        assertEquals(1f, path.last(), 0f)
    }

    /** Pulsar otra vez a mitad: sigue desde donde está y con su velocidad, sin saltos ni frenazos en seco. */
    @Test fun daLaVueltaSinSaltos() {
        val reveal = LyricsReveal()
        val opening = reveal.run(1f, 10)
        val closing = reveal.run(0f, 90)
        val speed = opening[9] - opening[8]
        val turn = closing[0] - opening[9]
        assertTrue("primer paso tras el clic $turn, antes $speed", turn > 0f && abs(turn - speed) < .05f)
        assertEquals(0f, closing.last(), 0f)
        assertTrue(closing.min() > -.02f)
    }

    /** Un fotograma de 200 ms (componer la letra en un PC cargado) no se come la animación. */
    @Test fun unParonNoLaSalta() {
        val reveal = LyricsReveal()
        reveal.run(1f, 2)
        val before = reveal.progress
        reveal.advance(1f, .2f)
        assertTrue("salta ${reveal.progress - before}", reveal.progress - before < .25f)
    }

    @Test fun conLetraSincronizada() = check("sinc", SYNCED, false)
    @Test fun conLetraSuelta() = check("suelta", Lyrics.Plain(List(12) { i -> "Frase suelta $i" }, "LRCLIB"), false)
    @Test fun sinLetra() = check("nada", Lyrics.Missing, false)
    @Test fun conLaLetraLlegandoAMitad() = check("tarde", null, true)

    /** Abierta queda igual que sin animación (la línea que suena, en su sitio) y cerrada no deja rastro, también tras dar la vuelta. */
    private fun check(name: String, first: Lyrics?, late: Boolean) {
        val dir = createTempDirectory("letra-anim").toFile()
        val job = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prefs = Prefs(PreferenceDataStoreFactory.create(scope = job) { File(dir, "p.preferences_pb") }, vault = LibraryVault(File(dir, "copias")))
        val store = LyricsStore(File(dir, "letras")) { _, _ -> LyricsSource.Fetched(Lyrics.Missing, final = true) }
        val time = TestCoroutineScheduler()
        val reveal = LyricsReveal()
        var lyrics by mutableStateOf(first)
        var sought = 0
        var composed = 0
        var drawn = 0
        var animated by mutableStateOf(true)
        val scene = ImageComposeScene(W, H, Density(1f), coroutineContext = StandardTestDispatcher(time)) {
            MaterialTheme(darkColorScheme()) {
                LaunchedEffect(Unit) { reveal.follow { true } }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    val letra = @androidx.compose.runtime.Composable { MobileLyrics("s1", lyrics, late && lyrics == null, false, { 20 * 4_000L + 1_000 }, { sought++ }, store, prefs) }
                    if (animated) {
                        BehindLyrics(reveal, true, Modifier.fillMaxSize()) {
                            SideEffect { composed++ }
                            Box(Modifier.fillMaxSize().drawBehind { drawn++; drawRect(Color(0xFF204060)) })
                        }
                        LyricsInFront(reveal, Modifier.fillMaxSize()) { letra() }
                    } else letra()
                }
            }
        }
        var now = 0L
        fun step(count: Int, ms: Long = 8): ByteArray {
            var last = ByteArray(0)
            repeat(count) {
                time.advanceTimeBy(ms); time.runCurrent()
                // La letra se abre siguiendo la canción: el botón no puede asomar ni un fotograma.
                if (reveal.moving) assertFalse("$name: asoma «Sincronizar»", "Sincronizar" in scene.texts())
                now += ms * 1_000_000
                val image = scene.render(now)
                last = Bitmap().use { b -> b.allocN32Pixels(W, H); image.readPixels(b); b.readPixels()!! }
            }
            return last
        }
        /** Lo que tarda el resto (enfocar las líneas, los botones) ya quieta la animación: con menos fotogramas. */
        fun settle() = step(60, 33)
        fun click() {
            val line = Offset(90f, H * .3f + 30f)
            scene.sendPointerEvent(PointerEventType.Press, line, button = PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Release, line, button = PointerButton.Primary)
        }
        fun same(what: String, a: ByteArray, b: ByteArray) { val off = a.indices.count { abs((a[it].toInt() and 255) - (b[it].toInt() and 255)) > 40 }; assertTrue("$name, $what: $off", off < 60) }
        try {
            val closed = step(4)
            assertFalse(reveal.mounted)
            val before = composed to drawn
            reveal.open = true
            step(12)
            if (late) lyrics = SYNCED
            step(60)
            assertFalse(reveal.moving)
            val open = settle()
            if (first === SYNCED) { click(); assertEquals("abierta, pulsar una línea salta", 1, sought) }
            reveal.open = false
            step(8)
            click()
            assertEquals("al irse, un clic no salta", if (first === SYNCED) 1 else 0, sought)
            reveal.open = true
            step(70)
            same("vuelve a abrir a mitad", open, settle())
            reveal.open = false
            step(60)
            same("cerrada", closed, step(20))
            assertFalse(reveal.mounted)
            assertTrue("$name: lo de detrás se compuso $before -> $composed y se dibujó $drawn", composed - before.first <= 2 && drawn - before.second <= 20)
            animated = false
            same("igual que sin animar", open, settle())
        } finally { scene.close(); job.cancel(); dir.deleteRecursively() }
    }

    private companion object {
        const val W = 700
        const val H = 560
        val SYNCED = Lyrics.Synced(List(40) { i -> (i * 4_000L).let { Line(it, it + 3_800, listOf(Word(it, it + 1_900, "Frase", space = true), Word(it + 1_900, it + 3_800, "número$i", space = false))) } }, "LRCLIB")
    }
}
