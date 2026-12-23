package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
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
import org.jetbrains.skia.Bitmap
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** El menú del clic derecho sale pegado al ratón se abra hacia donde se abra. */
@OptIn(ExperimentalComposeUiApi::class)
class PointerMenuUiTest {
    private val items = (1..6).map { ContextMenuItem("Opción $it") {} }

    /** Clic derecho en ([x], [y]) sobre una fila de 90 dp; devuelve los bordes del menú: izquierda, arriba, derecha, abajo. */
    private fun menuAt(x: Float, y: Float, menu: @androidx.compose.runtime.Composable (@androidx.compose.runtime.Composable () -> Unit) -> Unit): List<Int> {
        var clock = 0L
        val scene = ImageComposeScene(900, 700, Density(1f)) {
            MaterialTheme(darkColorScheme(surfaceContainer = Color.White, surfaceTint = Color.Transparent), typography = OtoTypography) {
                Column(Modifier.fillMaxSize().background(Color.Black)) {
                    Spacer(Modifier.height((y - 20).dp))
                    menu { Box(Modifier.fillMaxWidth().height(90.dp)) }
                }
            }
        }
        try {
            fun pass() = repeat(40) { clock += 16_000_000L; scene.render(clock) }
            pass()
            scene.sendPointerEvent(PointerEventType.Move, Offset(x, y))
            scene.sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary)
            scene.sendPointerEvent(PointerEventType.Release, Offset(x, y), buttons = PointerButtons(), button = PointerButton.Secondary)
            pass()
            val b = Bitmap.makeFromImage(scene.render(clock))
            val lit = (0 until 900).flatMap { px -> (0 until 700).filter { py -> b.getColor(px, py) and 255 > 12 }.map { px to it } }
            assertTrue("no sale el menú", lit.isNotEmpty())
            return listOf(lit.minOf { it.first }, lit.minOf { it.second }, lit.maxOf { it.first } + 1, lit.maxOf { it.second } + 1)
        } finally { scene.close() }
    }

    private fun check(menu: @androidx.compose.runtime.Composable (@androidx.compose.runtime.Composable () -> Unit) -> Unit) {
        val problems = ArrayList<String>()
        for ((x, y) in listOf(200f to 150f, 200f to 560f, 860f to 150f, 860f to 560f)) {
            val (left, top, right, bottom) = menuAt(x, y, menu)
            val dx = minOf(abs(left - x), abs(right - x)); val dy = minOf(abs(top - y), abs(bottom - y))
            if (dx > 3 || dy > 3) problems += "ratón en $x,$y: menú de $left,$top a $right,$bottom"
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun elMenuDeUnaCancionSalePegadoAlRaton() = check { row -> SongContextMenu({ items }) { row() } }

    @Test fun elMenuDeUnaListaSalePegadoAlRaton() = check { row -> PlaylistContextMenu(items) { row() } }
}
