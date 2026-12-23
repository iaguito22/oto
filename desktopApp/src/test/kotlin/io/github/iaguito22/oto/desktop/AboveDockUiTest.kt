package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bajar con Tab por una lista de «Una ventana»: la fila enfocada nunca queda bajo el dock, que tapa los últimos 100 dp. */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class, InternalComposeUiApi::class)
class AboveDockUiTest {
    private var clock = 0L
    private var keyboard = true
    private var focused = -1
    private val pressed = ArrayList<Int>()
    private val bottoms = HashMap<Int, Float>()
    private val tops = HashMap<Int, Float>()

    private fun ImageComposeScene.pass(ms: Long) { var left = ms; while (left > 0) { clock += 16_000_000L; render(clock); left -= 16 } }
    private fun ImageComposeScene.press(key: Key) {
        for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) { sendKeyEvent(KeyEvent(key, type)); pass(16) }
        pass(700)
    }

    private fun list(body: ImageComposeScene.() -> Unit) {
        val scene = ImageComposeScene(400, 600) {
            val spec = rememberInsetScroll(LocalBringIntoViewSpec.current, 0.dp, FloatingScrollEnd) { keyboard }
            CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = FloatingScrollEnd)) {
                    items(30) { n ->
                        Box(Modifier.fillMaxWidth().height(70.dp).onFocusChanged { if (it.isFocused) focused = n }
                            .onGloballyPositioned { val b = it.boundsInRoot(); tops[n] = b.top; bottoms[n] = b.top + it.size.height }
                            .clickable { pressed += n })
                    }
                }
            }
        }
        try { scene.pass(64); scene.body() } finally { scene.close() }
    }

    @Test fun tabbingKeepsTheFocusedRowAboveTheDock() = list {
        repeat(30) {
            press(Key.Tab)
            assertEquals(it, focused)
            assertTrue("fila $it acaba en ${bottoms[it]}", bottoms.getValue(it) <= 600 - FloatingScrollEnd.value + 1)
            assertTrue("fila $it empieza en ${tops[it]}", tops.getValue(it) >= -1)
        }
    }

    @Test fun clickingAHalfCoveredRowDoesNotMoveTheList() {
        keyboard = false
        list {
            val at = Offset(50f, 520f) // la fila 7, de 490 a 560: el dock empieza en 500
            for (t in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) { sendPointerEvent(t, at); pass(32) }
            pass(700)
            assertEquals(listOf(7), pressed)
            assertEquals(490f, tops.getValue(7), 1f)
        }
    }

    /** Espacio pulsa lo enfocado si se le deja llegar: es lo que hace `DesktopTypingAction.PressFocused`. */
    @Test fun spacePressesTheFocusedRow() = list {
        press(Key.Tab); press(Key.Tab); press(Key.Spacebar)
        assertEquals(listOf(1), pressed)
    }
}
