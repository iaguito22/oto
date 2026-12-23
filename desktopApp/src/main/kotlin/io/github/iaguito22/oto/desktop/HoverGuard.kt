package io.github.iaguito22.oto.desktop

import org.jetbrains.skiko.SkiaLayer
import java.awt.AWTEvent
import java.awt.Component
import java.awt.Container
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.ComponentEvent
import java.awt.event.MouseEvent
import java.awt.event.WindowEvent
import java.util.WeakHashMap
import javax.swing.SwingUtilities
import javax.swing.Timer

/**
 * El hover sigue al ratón de verdad en todas las ventanas de Oto.
 *
 * Al minimizar, ajustar, cambiar de ventana o tapar Oto, Windows no siempre avisa de que el ratón ha salido, y lo que
 * estaba encendido se quedaba así. Tras cada cambio de una ventana se mira dónde está el ratón y, si ya no está encima,
 * Compose recibe la salida que faltaba: la misma para botones, filas y etiquetas. Sin cambios de ventana no hace nada.
 */
internal object HoverGuard {
    /** Se mira al momento, para que no se vea, y otra vez cuando la animación de Windows ya ha acabado. */
    private const val SOON_MS = 60
    private const val SETTLED_MS = 350
    private val soon = Timer(SOON_MS) { check() }.apply { isRepeats = false }
    private val settled = Timer(SETTLED_MS) { check() }.apply { isRepeats = false }
    /** Ventanas a las que se les dio la salida: si el ratón vuelve sin moverse, AWT no avisa. */
    private val left: MutableSet<Window> = java.util.Collections.newSetFromMap(WeakHashMap())

    fun install() {
        Toolkit.getDefaultToolkit().addAWTEventListener({ if (changesWindow(it)) { soon.restart(); settled.restart() } },
            AWTEvent.WINDOW_EVENT_MASK or AWTEvent.WINDOW_STATE_EVENT_MASK or AWTEvent.WINDOW_FOCUS_EVENT_MASK or AWTEvent.COMPONENT_EVENT_MASK)
    }

    private fun changesWindow(event: AWTEvent) = event is WindowEvent || event is ComponentEvent && event.source is Window

    private fun check() {
        // Con el botón pulsado manda el gesto (arrastrar un control fuera de la ventana): se mira al soltar.
        if (primaryButtonDown()) { settled.restart(); return }
        for (window in Window.getWindows()) if (window.isDisplayable) sync(window, pointerOver(window))
    }

    /** [over]: si el ratón está sobre [window]; null, no se sabe y no se toca. */
    internal fun sync(window: Window, over: Boolean?) {
        val canvas = canvasOf(window) ?: return
        when (over) {
            false -> { left += window; canvas.send(MouseEvent.MOUSE_EXITED, Point(-1, -1)) }
            true -> if (left.remove(window)) {
                val at = MouseInfo.getPointerInfo()?.location ?: return
                SwingUtilities.convertPointFromScreen(at, canvas)
                canvas.send(MouseEvent.MOUSE_ENTERED, at)
            }
            null -> Unit
        }
    }

    private fun canvasOf(root: Container): Component? {
        for (child in root.components) {
            if (child is SkiaLayer) return child.canvas
            if (child is Container) canvasOf(child)?.let { return it }
        }
        return null
    }

    private fun Component.send(id: Int, at: Point) = dispatchEvent(MouseEvent(this, id, System.currentTimeMillis(), 0, at.x, at.y, 0, false))
}
