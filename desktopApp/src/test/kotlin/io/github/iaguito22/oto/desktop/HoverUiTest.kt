package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import io.github.iaguito22.oto.desktop.ui.ButtonTip
import io.github.iaguito22.oto.desktop.ui.LocalButtonTips
import org.jetbrains.skia.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Test

/** Como en la app: lo que se lanza espera su turno en vez de correr al momento, que es lo que hace la escena por defecto. */
private class Turns : kotlinx.coroutines.CoroutineDispatcher() {
    private val waiting = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
    override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { waiting += block }
    fun run() { while (true) (waiting.poll() ?: return).run() }
}

/** Las etiquetas siguen al ratón: una como mucho, se van al salir o pulsar y vuelven al entrar. */
@OptIn(ExperimentalComposeUiApi::class)
class HoverUiTest {
    private var clock = 0L
    private val queue = Turns()
    private val one = Offset(75f, 15f)
    private val two = Offset(325f, 15f)

    private fun scene(content: @Composable () -> Unit) = ImageComposeScene(400, 120, Density(1f), coroutineContext = queue) {
        CompositionLocalProvider(LocalButtonTips provides true) {
            Row(Modifier.fillMaxSize().background(Color.Blue).padding(horizontal = 60.dp), Arrangement.SpaceBetween) { content() }
        }
    }

    private fun buttons() = scene {
        WindowGlyph(Icons.Rounded.Remove, "Uno", false, Color.White, {})
        WindowGlyph(Icons.Rounded.Remove, "Dos", false, Color.White, {})
    }

    /** Cuántas etiquetas se ven, tras el tiempo que tardan en salir. */
    private fun ImageComposeScene.tips(): Int {
        repeat(50) { clock += 16_000_000L; queue.run(); render(clock).close(); queue.run(); Thread.sleep(16) }
        clock += 16_000_000L
        val image = Bitmap.makeFromImage(render(clock))
        val marks = (0 until 400).map { image.getColor(it, 50) != 0xFF0000FF.toInt() }
        return marks.indices.count { marks[it] && (it == 0 || !marks[it - 1]) }
    }

    @Test fun `la etiqueta sigue al raton y se va al salir`() = buttons().run {
        sendPointerEvent(PointerEventType.Move, one); assertEquals(1, tips())
        sendPointerEvent(PointerEventType.Move, two); assertEquals(1, tips())
        sendPointerEvent(PointerEventType.Exit, Offset(-1f, -1f)); assertEquals(0, tips())
        sendPointerEvent(PointerEventType.Enter, two); assertEquals("al volver con el ratón encima", 1, tips())
        close()
    }

    @Test fun `pulsar quita la etiqueta hasta volver a entrar`() = buttons().run {
        sendPointerEvent(PointerEventType.Move, one); assertEquals(1, tips())
        sendPointerEvent(PointerEventType.Press, one, buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
        repeat(3) { clock += 16_000_000L; queue.run(); render(clock).close(); queue.run(); Thread.sleep(16) }
        sendPointerEvent(PointerEventType.Release, one, button = PointerButton.Primary)
        assertEquals("tras pulsar", 0, tips())
        sendPointerEvent(PointerEventType.Move, Offset(200f, 100f)); assertEquals(0, tips())
        sendPointerEvent(PointerEventType.Move, one); assertEquals(1, tips())
        close()
    }

    @Test fun `nunca hay dos etiquetas`() = scene {
        Box(Modifier.size(30.dp)) { ButtonTip("Uno", hovered = true) }
        Box(Modifier.size(30.dp)) { ButtonTip("Dos", hovered = true) }
    }.run { assertEquals(1, tips()); close() }
}
