package io.github.iaguito22.oto.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skiko.SkiaLayer
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.LayoutManager
import java.awt.Window
import java.beans.PropertyChangeListener
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.RepaintManager
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.roundToInt

/** Tamaño de la superficie mientras se arrastra: nunca encoge, y si se queda corta crece de una vez hasta la pantalla. */
internal fun reservedSurface(current: Dimension, client: Dimension, screen: Dimension): Dimension =
    if (client.width <= current.width && client.height <= current.height) current
    else Dimension(maxOf(current.width, client.width, screen.width), maxOf(current.height, client.height, screen.height))

/**
 * Superficie de dibujo de «Una ventana» mientras cambia de tamaño.
 *
 * Skiko rehace los búferes de la gráfica y dibuja en el acto, dentro del hilo de la interfaz, con cada tamaño que manda
 * Windows (60–80 ms cada uno): el arrastre iba a tirones y acumulaba más de un segundo de cola. Mientras dura el gesto, la
 * superficie se queda quieta y es mayor o igual que la ventana, que la recorta; Oto se coloca en [content] una vez por
 * fotograma. Al soltar se ajusta una sola vez, así que la memoria de más solo existe durante el arrastre.
 */
internal class WindowSurface(private val window: JFrame, private val rescale: (Container) -> Unit = ::repaintLayer) : LayoutManager {
    /** Área cliente en píxeles mientras la superficie no coincide con ella; null cuando coinciden. */
    var content by mutableStateOf<IntSize?>(null)
        private set
    @Volatile private var sizing = false
    // En Linux los tamaños llegan de otra forma y no está medido: sigue como siempre.
    private val enabled = System.getProperty("os.name").startsWith("Windows")
    private val settle = Timer(SETTLE_MS) { settle() }.apply { isRepeats = false }
    private var cachedBackdrop: Pair<ImageBitmap, ShaderBrush>? = null
    /** La última medida que se pidió, en unidades de AWT: al cambiar de escala, [content] se vuelve a calcular con ella. */
    private var fitted: Dimension? = null
    private var scale = 0.0
    // La ventana avisa antes de que su contenido reciba la pantalla nueva: se mira después.
    private val onScreen = PropertyChangeListener { EventQueue.invokeLater(::syncScale) }

    fun install() {
        if (!enabled) return
        window.contentPane.layout = this
        window.addPropertyChangeListener("graphicsConfiguration", onScreen)
        QuietRepaints.add(window)
    }

    fun dispose() {
        settle.stop()
        window.removePropertyChangeListener("graphicsConfiguration", onScreen)
        cachedBackdrop = null
    }

    /**
     * Compose solo se entera de la escala del monitor cuando Swing repinta su capa, y [QuietRepaints] calla esos repintados:
     * al pasar a un monitor con otra escala, Oto seguía dibujándose con la anterior y el mini no llenaba su ventana.
     */
    private fun syncScale() {
        val panel = window.contentPane.components.firstOrNull() as? Container ?: return
        val now = synchronized(window.treeLock) { panel.graphicsConfiguration }?.defaultTransform?.scaleX ?: return
        if (now == scale || !window.isDisplayable) return
        scale = now
        if (content != null) content = fitted?.let(::px)
        rescale(panel)
    }

    internal fun backdropBrush(image: ImageBitmap): ShaderBrush {
        val current = cachedBackdrop
        if (current != null && current.first === image) return current.second
        return ShaderBrush(ImageShader(image, TileMode.Clamp, TileMode.Clamp)).also { cachedBackdrop = image to it }
    }

    /** Windows empieza o acaba de cambiar el tamaño. Llega desde el hilo de la ventana. */
    fun onSizing(active: Boolean) {
        if (!enabled) return
        sizing = active
        EventQueue.invokeLater {
            if (active) {
                settle.stop()
                window.graphicsConfiguration?.bounds?.size?.let(::reserve)
            } else settle.restart()
        }
    }

    private fun px(size: Dimension): IntSize {
        val scale = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
        return IntSize((size.width * scale).roundToInt(), (size.height * scale).roundToInt())
    }

    override fun layoutContainer(parent: Container) {
        val panel = parent.components.firstOrNull() ?: return
        syncScale()
        val client = parent.size
        if (content == null && client == panel.size) return
        if (panel.width == 0 || panel.height == 0 || !window.isShowing) { panel.setBounds(0, 0, client.width, client.height); return }
        fit(panel, client)
    }

    /** La ventana va a medir [client] (mini, volver de él): Oto se coloca ya, y al llegar el tamaño no queda nada por hacer. */
    fun prepare(client: Dimension) {
        if (enabled) fit(window.contentPane.components.firstOrNull() ?: return, client)
    }

    /**
     * Agranda la superficie, sin mover nada de lo que se ve, y espera a que esté en pantalla. Si la ventana crece antes de
     * que la gráfica presente los búferes nuevos, Windows enseña blanco en el trozo que falta.
     */
    suspend fun grow(client: Dimension) {
        if (!enabled) return
        reserve(client)
        repeat(2) { withFrameNanos { } }
    }

    private fun reserve(client: Dimension) {
        val panel = window.contentPane.components.firstOrNull() ?: return
        if (!window.isShowing || panel.width == 0) return
        syncScale()
        if (content == null) show(window.contentPane.size)
        val reserved = Dimension(maxOf(panel.width, client.width), maxOf(panel.height, client.height))
        if (reserved != panel.size) panel.setBounds(0, 0, reserved.width, reserved.height)
        if (!sizing) settle.restart()
    }

    private fun fit(panel: Component, client: Dimension) {
        // Antes que la superficie: el dibujo que provoca agrandarla ya debe colocar Oto en su tamaño.
        syncScale()
        show(client)
        // Fuera de un arrastre se sabe el tamaño final: no hace falta reservar de más.
        val reserved = reservedSurface(panel.size, client, if (sizing) window.graphicsConfiguration?.bounds?.size ?: client else client)
        if (reserved != panel.size) panel.setBounds(0, 0, reserved.width, reserved.height)
        if (!sizing) settle.restart()
    }

    private fun show(client: Dimension) {
        fitted = Dimension(client)
        content = px(client)
    }

    private fun settle() {
        if (sizing || content == null) return
        val pane = window.contentPane
        // Con Oto aún en [content], que ya es este tamaño: el ajuste no cambia nada de lo que se ve.
        pane.components.firstOrNull()?.setBounds(0, 0, pane.width, pane.height)
        content = null
    }

    override fun addLayoutComponent(name: String?, comp: Component?) = Unit
    override fun removeLayoutComponent(comp: Component?) = Unit
    override fun preferredLayoutSize(parent: Container): Dimension = parent.components.firstOrNull()?.preferredSize ?: Dimension()
    override fun minimumLayoutSize(parent: Container) = Dimension()

    private companion object {
        const val SETTLE_MS = 180
    }
}

/** Repinta la capa de Compose, y nada más de la ventana: es donde vuelve a leer la escala de su monitor. */
private fun repaintLayer(root: Container) {
    for (child in root.components) when (child) {
        is SkiaLayer -> child.graphics?.let { g -> try { child.paint(g) } finally { g.dispose() } }
        is Container -> repaintLayer(child)
    }
}

/**
 * Coloca Oto en el área visible de la ventana aunque la superficie sea mayor. Lo que queda fuera sigue el fondo
 * ([backdrop]: imagen y opacidad), porque la ventana puede crecer un fotograma antes que el contenido.
 */
internal fun Modifier.windowContent(surface: WindowSurface, backdrop: () -> Pair<ImageBitmap?, Float>) = drawBehind {
    drawRect(Color(0xFF060607))
    val content = surface.content ?: return@drawBehind
    val (image, opacity) = backdrop()
    if (image == null || content.width >= size.width && content.height >= size.height) return@drawBehind
    val width = content.width.toFloat()
    val height = content.height.toFloat()
    // Mismo encuadre que la imagen del contenido; más allá de su borde se repite el último color.
    val crop = maxOf(width / image.width, height / image.height)
    clipRect(0f, 0f, width, height, ClipOp.Difference) {
        withTransform({
            translate((width - image.width * crop) / 2, (height - image.height * crop) / 2)
            scale(crop, crop, Offset.Zero)
        }) {
            drawRect(surface.backdropBrush(image), Offset(-image.width.toFloat(), -image.height.toFloat()),
                Size(size.width / crop + image.width * 2, size.height / crop + image.height * 2), alpha = opacity)
        }
        drawRect(BackdropVignette, alpha = opacity)
    }
}.layout { measurable, constraints ->
    val size = surface.content
    val placeable = measurable.measure(if (size == null) constraints
        else Constraints.fixed(size.width.coerceAtMost(constraints.maxWidth), size.height.coerceAtMost(constraints.maxHeight)))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
}

/**
 * Swing repinta la ventana con cada tamaño: borra por programa todo lo que hay debajo del lienzo (hasta 330 ms la primera
 * vez) y le pide a Skiko otro dibujo en el acto. Aquí todo lo pinta la gráfica, así que en estas ventanas no se repinta nada.
 */
private object QuietRepaints : RepaintManager() {
    private val windows: MutableSet<Window> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    fun add(window: Window) {
        synchronized(windows) { windows += window }
        window.ignoreRepaint = true
        if (currentManager(window) !== this) setCurrentManager(this)
    }

    private fun quiet(window: Window?) = window != null && synchronized(windows) { window in windows }

    override fun addDirtyRegion(c: JComponent, x: Int, y: Int, w: Int, h: Int) {
        if (!quiet(SwingUtilities.getWindowAncestor(c))) super.addDirtyRegion(c, x, y, w, h)
    }

    override fun addDirtyRegion(window: Window, x: Int, y: Int, w: Int, h: Int) {
        if (!quiet(window)) super.addDirtyRegion(window, x, y, w, h)
    }
}
