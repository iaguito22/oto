package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.desktop.ui.OtoTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Todo el fondo de encima de los paneles mueve la ventana; los controles de la cabecera y los paneles, no. */
@OptIn(ExperimentalComposeUiApi::class)
class HeaderDragUiTest {
    private var clock = 0L
    private fun ImageComposeScene.pass(ms: Long) { var left = ms; while (left > 0) { clock += 16_000_000L; render(clock); left -= 16 } }

    private class Header(val scale: Float) {
        val caption = SingleCaptionZones()
        var moves = 0; var maximized = 0; var settings = 0; var devices = 0; var closed = 0; var panel = 0
        val width = 1300
        /** De dp a píxeles, con la escala propia de «Una ventana» encima de la de la pantalla. */
        fun px(dp: Float) = dp * 1.1f * scale
        val scene = ImageComposeScene((width * scale).toInt(), (500 * scale).toInt(), Density(1.1f * scale)) {
            MaterialTheme(darkColorScheme(), typography = OtoTypography) {
                Box(Modifier.fillMaxSize()) {
                    CaptionSurface(Modifier.fillMaxWidth().height(headerDragHeight(12.dp, 12.dp)), caption, { moves++ }, { maximized++ })
                    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth().height(HeaderHeight), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.width(116.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.captionHole(caption, CaptionHole.Settings)) { TopButton(Icons.Outlined.Settings, "Ajustes") { settings++ } }
                            }
                            Spacer(Modifier.weight(1f))
                            Pill(Modifier.width(400.dp).captionHole(caption, CaptionHole.Search)) {
                                Spacer(Modifier.weight(1f))
                                TopButton(Icons.Rounded.Devices, "Dispositivos") { devices++ }
                            }
                            Spacer(Modifier.weight(1f))
                            Box(Modifier.width(116.dp), contentAlignment = Alignment.CenterEnd) {
                                Box(Modifier.captionHole(caption, CaptionHole.Window)) { SingleWindowControls(Color.White, false, {}, {}, { closed++ }) }
                            }
                        }
                        Box(Modifier.fillMaxSize().clickable { panel++ })
                    }
                }
            }
        }
        val w = (width * scale).toInt().toFloat()
    }

    private fun ImageComposeScene.press(at: Offset, down: Boolean, right: Boolean = false) = sendPointerEvent(
        if (down) PointerEventType.Press else PointerEventType.Release, at,
        buttons = PointerButtons(isPrimaryPressed = down && !right, isSecondaryPressed = down && right),
        button = if (right) PointerButton.Secondary else PointerButton.Primary)

    private fun Header.drags(at: Offset, right: Boolean = false): Boolean {
        val before = moves
        scene.sendPointerEvent(PointerEventType.Move, at); scene.pass(16)
        scene.press(at, true, right)
        for (i in 1..3) scene.sendPointerEvent(PointerEventType.Move, at + Offset(i * 12f, 0f), buttons = PointerButtons(isPrimaryPressed = !right, isSecondaryPressed = right))
        scene.press(at + Offset(36f, 0f), false, right)
        scene.pass(400)
        return moves > before
    }

    private fun Header.click(at: Offset, right: Boolean = false) { scene.sendPointerEvent(PointerEventType.Move, at); scene.pass(16); scene.press(at, true, right); scene.pass(32); scene.press(at, false, right); scene.pass(48) }

    private fun check(scale: Float) = Header(scale).run {
        scene.pass(200)
        val middle = w / 2
        val background = mapOf(
            "arriba del todo" to Offset(w * .3f, 1f), "encima del buscador" to Offset(middle, px(6f)), "encima de los botones" to Offset(px(24f), px(6f)),
            "margen izquierdo" to Offset(px(4f), px(34f)), "margen derecho" to Offset(w - px(4f), px(34f)),
            "a un lado del buscador" to Offset(w * .22f, px(34f)), "al otro" to Offset(w * .78f, px(34f)),
            "hueco junto a Ajustes" to Offset(px(100f), px(34f)), "hueco junto a los botones de ventana" to Offset(w - px(116f), px(34f)),
            "encima de cerrar" to Offset(w - px(27f), px(14f)), "bajo la cabecera" to Offset(middle, px(62f)),
        )
        for ((name, at) in background) {
            assertTrue("$name (Windows, $scale)", caption.contains(at.x.toInt(), at.y.toInt()))
            assertTrue("$name (arrastre, $scale)", drags(at))
        }
        val busy = mapOf(
            "Ajustes" to Offset(px(30f), px(34f)), "buscador vacío" to Offset(middle - px(60f), px(34f)), "esquina del buscador" to Offset(middle - px(199f), px(13f)),
            "cerrar" to Offset(w - px(27f), px(34f)), "panel" to Offset(middle, px(75f)),
        )
        for ((name, at) in busy) {
            assertEquals("$name (Windows, $scale)", false, caption.contains(at.x.toInt(), at.y.toInt()))
            assertEquals("$name (arrastre, $scale)", false, drags(at))
        }
        settings = 0; closed = 0; panel = 0
        click(busy.getValue("Ajustes")); click(busy.getValue("cerrar")); click(busy.getValue("panel"))
        assertEquals(listOf(1, 1, 1), listOf(settings, closed, panel))
        assertEquals("un clic suelto no maximiza", 0, maximized)
        scene.pass(500)
        val top = background.getValue("encima del buscador")
        // Compose descarta un segundo toque a menos de 40 ms reales.
        click(top); Thread.sleep(60); click(top); scene.pass(400)
        assertEquals("doble clic", 1, maximized)
        click(top, right = true); Thread.sleep(60); click(top, right = true); scene.pass(400)
        assertEquals("el clic derecho no maximiza ni mueve", 1, maximized)
        assertEquals(false, drags(top, right = true))
        caption.suspended = true
        assertEquals("con una hoja abierta", false, caption.contains(top.x.toInt(), top.y.toInt()))
        scene.close()
        caption.suspended = false
        assertEquals("sin cabecera no queda zona", false, caption.contains(top.x.toInt(), top.y.toInt()))
    }

    @Test fun theWholeBackgroundAboveThePanelsDragsAt100() = check(1f)
    @Test fun theWholeBackgroundAboveThePanelsDragsAt125() = check(1.25f)
}
