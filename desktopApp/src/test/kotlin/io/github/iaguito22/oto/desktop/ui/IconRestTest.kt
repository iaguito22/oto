package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.*
import io.github.iaguito22.oto.desktop.*
import io.github.iaguito22.oto.dj.*
import io.github.iaguito22.oto.playback.DjSlotChange
import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalComposeUiApi::class)
class IconRestTest {
    @Test fun sinDiscoHastaPasarElRaton() {
        val scene = ImageComposeScene(420, 260, Density(1f)) {
            Column(Modifier.fillMaxSize().background(Color(0xff19191c))) {
                Row(Modifier.height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackButton {}
                    PanelIconButton(Icons.Rounded.Add, "Guardar") {}
                    PanelIconButton(MobileIcons.moreHoriz, "Opciones", 32.dp) {}
                    SheetCircleIconButton(MobileIcons.shuffle, "Aleatorio", false, Color.Cyan) {}
                    SheetCircleIconButton(MobileIcons.repeat, "Repetir", true, Color.Cyan) {}
                    HoverAction(MobileIcons.search, "Buscar", onClick = {})
                    for (color in listOf(Color.Transparent, Color.White, Color(0xffbf4080))) {
                        val cover = Brush.linearGradient(listOf(color, Color(0xfff9c970), Color(0xff662177)))
                        Box(if (color == Color(0xffbf4080)) Modifier.background(cover) else Modifier.background(color),
                            contentAlignment = Alignment.Center) {
                            Text("Letra", color = Color.White, modifier = Modifier.width(36.dp), maxLines = 1)
                            ScrollTopButton {}
                        }
                    }
                }
                repeat(2) { i ->
                    val pick = DjPickInfo(Track("id$i", "Tema ${i+1}", listOf("Artista")), Kind.FAMILIAR, null, "")
                    DjSlotRowDesktop(i, pick, DjSlotChange.Same, Color.Cyan, {}, {}, compact = i == 1)
                }
            }
        }
        try {
            var time = 0L
            /** [ready]: con la máquina cargada, el aviso del ratón puede llegar después de los cuadros dibujados. */
            fun shot(name: String, ready: (BufferedImage) -> Boolean = { true }): BufferedImage {
                var tries = 0
                while (true) {
                    repeat(24) { scene.render(time).close(); time += 16_000_000L }
                    val bytes = scene.render(time).use { it.encodeToData()!!.bytes }
                    val image = ImageIO.read(bytes.inputStream())
                    if (!ready(image) && tries++ < 20) { Thread.sleep(50); continue }
                    System.getenv("OTO_ICON_SHOTS")?.let { File(it, "$name.png").writeBytes(bytes) }
                    return image
                }
            }
            val rest = shot("reposo")
            scene.sendPointerEvent(PointerEventType.Move, Offset(53f, 26f))
            val hover = shot("hover") { it.getRGB(39, 26) != rest.getRGB(0, 0) }
            scene.sendPointerEvent(PointerEventType.Move, Offset(118f, 26f))
            val sheet = shot("aleatorio") { it.getRGB(109, 26) != rest.getRGB(0, 0) }
            scene.sendPointerEvent(PointerEventType.Move, Offset(385f, 86f))
            val another = shot("otra") { it.getRGB(337, 96) != it.getRGB(353, 96) }
            scene.sendPointerEvent(PointerEventType.Move, Offset(390f, 170f))
            val compact = shot("compacto") { it.getRGB(368, 179) != it.getRGB(384, 179) }
            val bg = rest.getRGB(0, 0)
            for ((x, width) in listOf(0 to 34, 34 to 38, 72 to 32, 104 to 42, 188 to 36)) {
                for (dx in 0..5) assertEquals("x=${x+dx}", bg, rest.getRGB(x + dx, 26))
                assertTrue((x until x + width).any { dx -> (20..32).any { y -> rest.getRGB(dx, y) != bg } })
            }
            // La flecha no oscurece los extremos del fondo blanco. Repetir sigue encendido.
            assertEquals(0xffffffff.toInt(), rest.getRGB(261, 26))
            assertNotEquals(bg, rest.getRGB(150, 26))
            // El hover de la fila también cambia su color. Comparamos el margen del botón
            // con la propia fila en el mismo fotograma, fuera del dibujo y del texto.
            assertEquals(rest.getRGB(337, 96), rest.getRGB(353, 96))
            assertEquals(rest.getRGB(368, 179), rest.getRGB(384, 179))
            assertNotEquals(another.getRGB(337, 96), another.getRGB(353, 96))
            assertNotEquals(compact.getRGB(368, 179), compact.getRGB(384, 179))
            assertNotEquals(bg, hover.getRGB(39, 26))
            assertNotEquals(bg, sheet.getRGB(109, 26))
        } finally { scene.close() }
    }
}
