package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.desktop.ui.OtoTypography
import io.github.iaguito22.oto.desktop.ui.PlayerForm
import io.github.iaguito22.oto.desktop.ui.PlayerSurface
import io.github.iaguito22.oto.dj.MixPrepProgress
import io.github.iaguito22.oto.dj.MixPrepStage
import io.github.iaguito22.oto.playback.NowPlaying
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.ceil

/** El reproductor vertical mientras se prepara la siguiente, y las tres vistas sin canción. Capturas en build/vertical-ui. */
@OptIn(ExperimentalComposeUiApi::class)
class VerticalPlayerUiTest {
    private val out = File("build/vertical-ui").apply { mkdirs() }
    private val song = NowPlaying(id = "a", title = "Una canción", artist = "Alguien", durationMs = 200_000, playing = true)

    private fun player(form: PlayerForm, w: Int, h: Int, density: Float, now: NowPlaying, percent: Float?, mixing: Boolean, pin: Boolean, check: (ImageComposeScene) -> Unit) {
        val next = percent?.let { DesktopPlayerConnection.NextMix(nextId = "b", startMs = null, switchMs = null, style = null, ready = false, progress = MixPrepProgress("b", MixPrepStage.SeparatingStems, fraction = it, stepDone = 0, stepTotal = 8)) }
        val scene = ImageComposeScene(ceil(w * density).toInt(), ceil(h * density).toInt(), Density(density)) {
            MaterialTheme(darkColorScheme(primary = Color(0xFF8FD3DB)), typography = OtoTypography) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF17191A))) {
                        PlayerSurface(now, MutableStateFlow(40_000L), null, form, chrome = true, beat = { 0f }, beatEnabled = false, liked = false, showRemaining = false,
                            onPlay = {}, onPrev = {}, onNext = {}, onSeek = {}, libraryOpen = true, lyricsOpen = false, queueOpen = false, onLibrary = {}, onLyrics = {}, onQueue = {},
                            onLike = {}, onSave = {}, source = null, onSource = {}, onArtist = { _, _ -> },
                            verticalPin = if (pin) ({ Box(Modifier.size(26.dp).background(Color.Gray)) }) else null, mixing = mixing, preparingMix = next != null, nextMix = next)
                    }
                }
            }
        }
        try {
            var clock = 0L
            repeat(60) { clock += 16_000_000L; scene.render(clock) }
            val name = "$form-${w}x$h-${(density * 100).toInt()}-${if (now.id == null) "vacio" else if (mixing) "mezclando" else percent?.let { "preparando" } ?: "normal"}${if (pin) "-chincheta" else ""}"
            File(out, "$name.png").writeBytes(scene.render(clock).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            check(scene)
        } finally { scene.close() }
    }

    @Test fun elTituloSeVeSiempre() {
        for (density in listOf(1f, 1.25f)) for (h in listOf(240, 260, 289, 290, 320, 400, 640)) for (pin in listOf(false, true)) for (state in 0..2) {
            player(PlayerForm.Vertical, 96, h, density, song, if (state == 1) 0f else null, state == 2, pin) { s ->
                val at = "alto $h, chincheta $pin, estado $state"
                val texts = s.texts()
                assertTrue("$at: $texts", "Una canción" in texts)
                val status = s.nodes().filter { it.label == "0 %" || it.label == "Mezclando" }
                assertEquals("$at: $texts", state != 0, status.isNotEmpty())
                assertEquals("$at: el artista solo cede su sitio si no hay más", state == 0 || h >= if (pin) 320 else 290, "Alguien" in texts)
                // Nada del reproductor se sale por abajo.
                val bottom = s.nodes().filter { it.label.isNotEmpty() }.maxOf { it.boundsInWindow.bottom } / density
                assertTrue("$at: llega a $bottom", bottom <= h)
            }
        }
    }

    @Test fun sinCancionNoHayLetrasJaponesas() {
        for ((form, w, h) in listOf(Triple(PlayerForm.Full, 360, 640), Triple(PlayerForm.Horizontal, 351, 108), Triple(PlayerForm.Vertical, 96, 240)))
            player(form, w, h, 1f, NowPlaying(), null, mixing = false, pin = false) { s -> assertFalse("音" in s.texts()) }
    }
}
