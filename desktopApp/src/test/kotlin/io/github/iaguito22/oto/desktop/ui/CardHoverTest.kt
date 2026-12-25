package io.github.iaguito22.oto.desktop.ui

import io.github.iaguito22.oto.desktop.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Tarjetas de «Tu música» con el ratón encima, dibujadas fuera de pantalla. Deja capturas en build/hover-ui. */
class CardHoverTest {
    private val out = File("build/hover-ui").apply { mkdirs() }
    private var clock = 0L
    private fun ImageComposeScene.pass(ms: Long): Image {
        var left = ms; var last = render(clock)
        while (left > 0) { clock += 16_000_000L; last = render(clock); left -= 16 }
        return last
    }
    private fun Image.save(name: String) = capture(File(out, "$name.png"))
    private fun Image.luma(x: Int, y: Int): Int { val c = Bitmap.makeFromImage(this).getColor(x, y); return ((c shr 16 and 255) + (c shr 8 and 255) + (c and 255)) / 3 }

    /** El interior de una portada translúcida no cambia al pasar el ratón; la sombra solo se ve por fuera. */
    @Test fun laSombraNoSeVeATravesDeLasPortadasSinImagen() {
        val s = ImageComposeScene(760, 270, Density(1f)) {
            MaterialTheme(darkColorScheme(), typography = OtoTypography) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Row(Modifier.fillMaxSize().background(Color(0xFF2A2630)).padding(20.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        val a = Color(0xFFA996DC)
                        PlaylistCard("DJ", "Modos y géneros", null, Modifier.width(165.dp), special = "dj", accent = a) {}
                        PlaylistCard("Me gusta", "0 canciones", null, Modifier.width(165.dp), accent = a, playlist = LocalPlaylist(LIKED_ID, "Me gusta", emptyList())) {}
                        PlaylistCard("Carpeta", "0 listas", null, Modifier.width(165.dp), special = "folder", accent = a) {}
                        PlaylistCard("Vacía", "0 canciones", null, Modifier.width(165.dp), accent = a, playlist = LocalPlaylist("x", "Vacía", emptyList())) {}
                    }
                }
            }
        }
        try {
            val rest = s.pass(900); rest.save("reposo")
            for ((i, name) in listOf("dj", "me-gusta", "carpeta", "vacia").withIndex()) {
                val left = 20 + 185 * i
                s.sendPointerEvent(PointerEventType.Move, Offset(left + 80f, 100f))
                // El aviso del ratón llega por otro hilo: con la máquina cargada puede tardar más que los 900 ms dibujados.
                var on = s.pass(900); var tries = 0
                while (on.luma(left + 80, 184) >= rest.luma(5, 184) - 2 && tries++ < 20) { Thread.sleep(50); on = s.pass(900) }
                on.save("hover-$name")
                // Esquinas y bordes de la portada, fuera del dibujo del centro.
                for ((x, y) in listOf(12 to 30, 28 to 30, 137 to 30, 153 to 30, 12 to 165, 153 to 165)) {
                    val was = rest.luma(left + x, y); val now = on.luma(left + x, y)
                    assertTrue("$name en $x,$y: $was → $now", abs(was - now) <= 1)
                }
                assertTrue("$name sin sombra por fuera", on.luma(left + 80, 184) < rest.luma(5, 184) - 2)
            }
        } finally { s.close() }
    }
}
