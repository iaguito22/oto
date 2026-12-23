package io.github.iaguito22.oto.desktop

import java.awt.Dimension
import java.awt.EventQueue
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.geom.AffineTransform
import javax.swing.JFrame
import javax.swing.JPanel
import androidx.compose.ui.unit.IntSize
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame

class WindowSurfaceTest {
    private val screen = Dimension(1920, 1080)

    @Test fun `encoger no toca la superficie`() {
        val current = Dimension(1262, 720)
        assertSame(current, reservedSurface(current, Dimension(900, 600), screen))
        assertSame(current, reservedSurface(current, Dimension(1262, 720), screen))
    }

    @Test fun `al crecer se reserva la pantalla de una vez`() {
        val first = reservedSurface(Dimension(1262, 720), Dimension(1263, 720), screen)
        assertEquals(screen, first)
        assertSame(first, reservedSurface(first, Dimension(1800, 1000), screen))
    }

    @Test fun `una ventana mayor que la pantalla cabe entera`() {
        assertEquals(Dimension(2100, 1080), reservedSurface(Dimension(1262, 720), Dimension(2100, 900), screen))
    }

    /** Un monitor con la escala que se le diga. */
    private class Screen(var scale: Double, private val real: GraphicsConfiguration) : GraphicsConfiguration() {
        override fun getDevice() = real.device
        override fun getColorModel() = real.colorModel
        override fun getColorModel(transparency: Int) = real.getColorModel(transparency)
        override fun getDefaultTransform() = AffineTransform.getScaleInstance(scale, scale)
        override fun getNormalizingTransform() = AffineTransform()
        override fun getBounds() = Rectangle(0, 0, 1920, 1080)
    }

    private class Frame(val monitor: Screen) : JFrame() {
        override fun getGraphicsConfiguration(): GraphicsConfiguration = monitor
        fun moved(scale: Double) {
            monitor.scale = scale
            firePropertyChange("graphicsConfiguration", null, monitor)
        }
    }

    private fun onMonitor(body: (Frame, WindowSurface, MutableList<Double>) -> Unit) {
        assumeTrue(System.getProperty("os.name").startsWith("Windows") && !GraphicsEnvironment.isHeadless())
        lateinit var frame: Frame
        val told = mutableListOf<Double>()
        lateinit var surface: WindowSurface
        EventQueue.invokeAndWait {
            val monitor = Screen(1.0, GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration)
            frame = Frame(monitor).apply { isUndecorated = true }
            surface = WindowSurface(frame) { told += monitor.scale }.also { it.install() }
            frame.contentPane.add(object : JPanel() { override fun getGraphicsConfiguration(): GraphicsConfiguration = monitor })
            frame.addNotify() // Con ventana de Windows, pero sin enseñarla.
            frame.setSize(720, 460)
            frame.validate()
            told.clear()
        }
        try { body(frame, surface, told) } finally { EventQueue.invokeAndWait { surface.dispose(); frame.dispose() } }
    }

    @Test fun `al pasar a un monitor con otra escala se avisa a Compose`() = onMonitor { frame, _, told ->
        EventQueue.invokeAndWait { frame.moved(1.25) }
        EventQueue.invokeAndWait { }
        assertEquals(listOf(1.25), told)
        EventQueue.invokeAndWait { frame.moved(1.25) }
        EventQueue.invokeAndWait { }
        assertEquals("la misma escala no repinta", listOf(1.25), told)
    }

    @Test fun `el mini se mide con la escala de su monitor aunque cambie a mitad`() = onMonitor { frame, surface, told ->
        EventQueue.invokeAndWait {
            surface.prepare(Dimension(720, 84))
            assertEquals(IntSize(720, 84), surface.content)
            frame.moved(1.25)
        }
        // Antes de que la superficie se ajuste a la ventana (180 ms).
        EventQueue.invokeAndWait { assertEquals(IntSize(900, 105), surface.content) }
        assertEquals(listOf(1.25), told)
    }

    @Test fun `el tamaño nuevo llega con la escala ya cambiada`() = onMonitor { frame, surface, told ->
        EventQueue.invokeAndWait {
            frame.monitor.scale = 1.5 // Windows ya la ha cambiado; el aviso aún no ha llegado.
            surface.prepare(Dimension(720, 84))
            assertEquals(listOf(1.5), told)
            assertEquals(IntSize(1080, 126), surface.content)
        }
    }
}
