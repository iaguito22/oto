package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.PictureRecorder
import org.jetbrains.skia.Rect
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Abrir y cerrar la letra en «Una ventana»: lo que había se aleja y se apaga mientras la letra sube hacia delante, y al
 * cerrar es el mismo camino al revés. Un solo muelle ([progress]: 0 cerrada, 1 abierta) que todo lo demás lee al
 * dibujar: nada se recompone ni se mide mientras se mueve. Cambiar [open] a mitad da la vuelta desde donde está y con la
 * velocidad que llevara.
 */
@Stable
internal class LyricsReveal {
    /** Lo que quiere la persona; cambia en el mismo clic. */
    var open: Boolean
        get() = wanted
        set(value) { steady = value; wanted = value }
    private var wanted by mutableStateOf(false)

    /** Lo de detrás no va a cambiar durante el movimiento: vale una foto suya ([stillWhile]). Al navegar, no. */
    var steady = true
        private set

    /** Cerrar volviendo a lo mismo que había detrás. */
    fun closeInPlace() { open = false; steady = true }

    var progress by mutableFloatStateOf(0f)
        private set
    private var velocity = 0f
    var moving by mutableStateOf(false)
        private set

    /** La letra existe: desde el fotograma siguiente al clic hasta que termina de irse. Cerrada, no cuesta nada. */
    var mounted by mutableStateOf(false)
        private set

    /** Abierta del todo: lo de detrás deja de animarse. */
    var covering by mutableStateOf(false)
        private set

    /** Cuántas de las líneas siguientes se preparan ya encendidas: se deja para después del movimiento, de una en una. */
    var warm by mutableIntStateOf(0)
        private set

    /** Cambia cuando toca volver a grabar el cristal del dock: a medio camino y al acabar, nunca en cada fotograma. */
    var backdropVersion by mutableIntStateOf(0)
        private set

    /** Sigue a [open] mientras la ventana se dibuje; con ella oculta no hay animación que hacer. */
    suspend fun follow(drawing: () -> Boolean) = snapshotFlow { open to drawing() }.collectLatest { (open, drawing) ->
        if (drawing) moveTo(open) else {
            velocity = 0f
            progress = if (open) 1f else 0f
            mounted = false
            moving = false
            covering = open
        }
    }

    private suspend fun moveTo(open: Boolean) {
        val target = if (open) 1f else 0f
        if (!open) covering = false
        if (progress != target || velocity != 0f) {
            if (!mounted) warm = 0
            moving = true
            var last = 0L
            while (progress != target || velocity != 0f) {
                withFrameNanos { now ->
                    val half = progress >= .5f
                    advance(target, if (last == 0L) FIRST_STEP else (now - last) / 1e9f)
                    last = now
                    if ((progress >= .5f) != half) backdropVersion++
                }
                // El primer fotograma solo mueve lo que ya estaba; componer la letra le toca al segundo.
                if (open) mounted = true
            }
            backdropVersion++
        }
        moving = false
        mounted = open
        if (open) while (warm < WARM_LINES) { withFrameNanos { }; warm++ }
        covering = open
    }

    /** Un paso del muelle. Un fotograma largo cuenta como [MAX_STEP]: la animación se retrasa un poco en vez de saltar. */
    internal fun advance(target: Float, seconds: Float) {
        val stiffness = if (target == 1f) OPEN_STIFFNESS else CLOSE_STIFFNESS
        val friction = 2f * (if (target == 1f) OPEN_DAMPING else CLOSE_DAMPING) * sqrt(stiffness)
        var left = seconds.coerceIn(0f, MAX_STEP)
        while (left > 0f) {
            val h = minOf(left, SUBSTEP)
            velocity += (stiffness * (target - progress) - friction * velocity) * h
            progress += velocity * h
            left -= h
        }
        if (abs(progress - target) < .0015f && abs(velocity) < .04f) { progress = target; velocity = 0f }
    }

    internal companion object {
        const val OPEN_STIFFNESS = 420f
        const val OPEN_DAMPING = .72f
        const val CLOSE_STIFFNESS = 620f
        const val CLOSE_DAMPING = .9f
        const val MAX_STEP = .024f
        private const val FIRST_STEP = 1 / 120f
        private const val SUBSTEP = .002f
        const val WARM_LINES = 2
    }
}

/** Solo en «Una ventana»; sin él (varias ventanas), la letra entra con su cascada de siempre. */
internal val LocalLyricsReveal = staticCompositionLocalOf<LyricsReveal?> { null }

/** Lo que hay detrás: se aparta mientras la letra entra y, con ella abierta, ni se dibuja. */
@Composable
internal fun BehindLyrics(reveal: LyricsReveal, drawing: Boolean, modifier: Modifier, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalWindowDrawing provides (drawing && !reveal.covering)) {
        Box(modifier.graphicsLayer {
            val p = reveal.progress
            transformOrigin = TransformOrigin(.5f, .45f)
            alpha = (1f - p * 1.5f).coerceIn(0f, 1f)
            scaleX = 1f - .14f * p
            scaleY = scaleX
            translationY = -p * 18.dp.toPx()
            // La segunda capa guarda el dibujo: la de fuera se graba de nuevo con cada cambio suyo.
        }.graphicsLayer().stillWhile { reveal.moving && reveal.steady }) { content() }
    }

/**
 * Mientras [still], se mueve una foto del contenido en vez del contenido. Encoger textos y carátulas obliga a la gráfica a
 * rehacer cada letra a cada tamaño (~13 ms por fotograma, medido); una imagen, no. La foto se saca en otro hilo, y hasta que
 * llega se dibuja lo de verdad.
 */
@Composable
private fun Modifier.stillWhile(still: () -> Boolean): Modifier {
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<ImageBitmap?>(null) }
    val shot = remember { arrayOfNulls<Job>(1) }
    return drawWithContent {
        if (!still()) {
            shot[0]?.cancel()
            shot[0] = null
            drawContent()
            if (photo != null) photo = null
            return@drawWithContent
        }
        photo?.let { drawImage(it); return@drawWithContent }
        drawContent()
        if (shot[0] != null || size.width < 1f || size.height < 1f) return@drawWithContent
        val width = size.width.toInt()
        val height = size.height.toInt()
        val recorder = PictureRecorder()
        val screen = drawContext.canvas
        drawContext.canvas = recorder.beginRecording(Rect.makeWH(size.width, size.height)).asComposeCanvas()
        try { drawContent() } finally { drawContext.canvas = screen }
        val picture = recorder.finishRecordingAsPicture()
        shot[0] = scope.launch {
            photo = withContext(Dispatchers.Default) {
                val bitmap = Bitmap().apply { allocN32Pixels(width, height) }
                Canvas(bitmap).use { it.drawPicture(picture) }
                picture.close()
                bitmap.setImmutable()
                bitmap.asComposeImageBitmap()
            }
        }
    }
}

/** La letra, solo mientras hace falta. */
@Composable
internal fun LyricsInFront(reveal: LyricsReveal, modifier: Modifier, content: @Composable () -> Unit) {
    if (reveal.mounted) CompositionLocalProvider(LocalLyricsReveal provides reveal) {
        Box(modifier.ignoringPointer { !reveal.open }.graphicsLayer {
            val p = reveal.progress
            transformOrigin = TransformOrigin(.5f, .4f)
            alpha = ((p - .08f) * 1.9f).coerceIn(0f, 1f)
            scaleX = lerp(.9f, 1f, p)
            scaleY = scaleX
            translationY = (1f - p) * size.height * .24f
        }) { content() }
    }
}

/** Mientras se va, un clic no puede saltar a la línea que pasaba por ahí. */
private fun Modifier.ignoringPointer(ignore: () -> Boolean) = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (ignore()) it.consume() }
    }
}
