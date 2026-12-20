package io.github.iaguito22.oto.ui.isla

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import io.github.iaguito22.oto.ui.theme.Oto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

enum class SheetKind { Menu, Queue }

/**
 * La hoja que sale de la gota: no aparece encima, es la gota que crece hasta ser hoja (y al cerrarse vuelve a
 * encogerse en ella). [morph] va de 0 (la gota) a 1 (abierta) con muelle, y lo mismo sirve para el gesto atrás
 * predictivo, que la va encogiendo hacia la gota mientras se arrastra.
 */
@Stable
class SheetState(private val scope: CoroutineScope) {
    var kind by mutableStateOf<SheetKind?>(null)
        private set
    val morph = Animatable(0f)
    internal var reordering by mutableStateOf(false)
    internal var drag by mutableFloatStateOf(0f)
    private var settle: Job? = null

    val isOpen get() = kind != null

    /** De dónde sale la hoja si no es de la gota (por ejemplo, del nombre del álbum de arriba). */
    var origin by mutableStateOf<Offset?>(null)
        private set

    /** Abierta desde un botón (ver [DropButtons]) se cierra en él, no en la gota. */
    private var backToOrigin = false

    fun open(k: SheetKind, from: Offset? = null, back: Boolean = false) {
        kind = k
        origin = from
        backToOrigin = back && from != null
        settle?.cancel()
        drag = 0f
        scope.launch { morph.animateTo(1f, OPEN) }
    }

    fun close() {
        if (kind == null) return
        toDrop()
        settle?.cancel()
        val from = drag
        settle = scope.launch { animate(from, 0f, animationSpec = CLOSE) { v, _ -> drag = v } }
        scope.launch {
            morph.animateTo(0f, CLOSE)
            kind = null
        }
    }

    /**
     * Abierta desde arriba (el origen), se cierra igual que todas: encogiéndose en la gota. Se cambia con la hoja
     * aún (casi) abierta del todo, donde las dos formas coinciden, así no salta; cerrada a medio abrir, vuelve por
     * donde vino.
     */
    internal fun toDrop() {
        if (!backToOrigin && morph.value > 0.85f) origin = null
    }

    internal fun dragBy(dy: Float) {
        settle?.cancel()
        drag = (drag + dy).coerceAtLeast(0f)
    }

    /** Al soltar: cierra si se bajó bastante o con fuerza; si no, vuelve a su sitio. */
    internal fun release(velocity: Float, threshold: Float, flingThreshold: Float) {
        if (drag > threshold || (drag > 0f && velocity > flingThreshold)) return close()
        val from = drag
        settle = scope.launch { animate(from, 0f, initialVelocity = velocity, animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f)) { v, _ -> drag = v } }
    }

    internal companion object {
        // El prototipo usa cubic-bezier(.38,1.21,.22,1) en 500 ms: un pelo de rebote al llegar.
        val OPEN = spring<Float>(dampingRatio = 0.78f, stiffness = 230f)
        val CLOSE = spring<Float>(dampingRatio = 0.9f, stiffness = 340f)
    }
}

@Composable
fun rememberSheetState(): SheetState {
    val scope = rememberCoroutineScope()
    return remember { SheetState(scope) }
}

/**
 * [dropCenter] es el centro de la gota en coordenadas de la pantalla y [dropRadius] su radio: de ahí sale la hoja.
 * El contenido se mide ya al tamaño final y se recorta con la forma que crece, así no se rehace en cada fotograma.
 *
 * El de [warm] (el Menú) está siempre montado, también con la hoja cerrada: fuera de la pantalla, sin verse ni
 * tocarse. Montarlo al abrir costaba dos o tres fotogramas (componer, medir y pintar «Tu música» entera), justo
 * cuando la gota empieza a crecer; así, abrir solo es la animación.
 */
@Composable
fun SheetHost(
    state: SheetState,
    dropCenter: () -> Offset,
    dropRadius: Float,
    warm: Set<SheetKind> = emptySet(),
    content: @Composable (SheetKind) -> Unit,
) {
    val kind = state.kind
    if (kind == null && warm.isEmpty()) return
    val c = Oto.colors
    val density = LocalDensity.current

    PredictiveBackHandler(enabled = kind != null) { progress ->
        state.toDrop()
        try {
            progress.collect { e -> state.morph.snapTo(1f - 0.16f * (1f - (1f - e.progress) * (1f - e.progress))) }
            state.close()
        } catch (e: CancellationException) {
            state.morph.animateTo(1f, SheetState.OPEN)
            throw e
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val top = WindowInsets.statusBars.getTop(density)
        val navBottom = WindowInsets.navigationBars.getBottom(density)
        // Solo leer IME cuando está abierto el Menú: evita re-medir hojas con el teclado en SaveTo o en la cola.
        val imeBottom = if (kind == SheetKind.Menu) WindowInsets.ime.getBottom(density) else 0
        val menuBottom = maxOf(navBottom, imeBottom)
        val margin = with(density) { 10.dp.toPx() }
        val menuTarget = Rect(
            left = margin,
            top = top + with(density) { 6.dp.toPx() },
            right = w - margin,
            bottom = h - menuBottom - margin,
        )
        val queueTarget = Rect(
            left = margin,
            top = h * 0.34f,
            right = w - margin,
            bottom = h - navBottom - margin,
        )
        val activeKind = kind ?: warm.first()
        val target = if (activeKind == SheetKind.Queue) queueTarget else menuTarget
        val radius = with(density) { 30.dp.toPx() }
        val closeAt = with(density) { 110.dp.toPx() }
        val flingAt = with(density) { 1200.dp.toPx() }

        // Fuera de la hoja un toque cierra. El oscurecido de lo de detrás lo pinta la pantalla de la isla, dentro de la
        // capa del fondo (ver IslaScreen): así, con la hoja quieta, no es una capa más a pantalla completa.
        if (kind != null) Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { state.close() } },
        )

        val shape = remember(target) { MorphShape(state, target, dropCenter, dropRadius, radius) }
        val nested = remember(state) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (state.drag > 0f && available.y < 0f) {
                        val used = maxOf(available.y, -state.drag)
                        state.dragBy(used)
                        return Offset(0f, used)
                    }
                    return Offset.Zero
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (!state.reordering && available.y > 0f && source == NestedScrollSource.UserInput) {
                        state.dragBy(available.y)
                        return Offset(0f, available.y)
                    }
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (state.drag <= 0f) return Velocity.Zero
                    state.release(available.y, closeAt, flingAt)
                    return available
                }
            }
        }

        Box(
            Modifier
                .layout { measurable, _ ->
                    val p = measurable.measure(Constraints.fixed(target.width.roundToInt(), target.height.roundToInt()))
                    // Cerrada, debajo de la pantalla: ahí no se ve ni recibe toques, pero sigue montada.
                    layout(constraints.maxWidth, constraints.maxHeight) { p.place(target.left.roundToInt(), if (state.kind == null) constraints.maxHeight * 2 else target.top.roundToInt()) }
                }
                .graphicsLayer {
                    translationY = state.drag * state.morph.value.coerceIn(0f, 1f)
                    this.shape = shape.copyForFrame()
                    clip = true
                }
                .drawWithCache {
                    val accent = c.accent
                    val dropBody = lerp(c.base, accent, 0.26f)
                    val bright = lerp(Color.White, accent, 0.82f)
                    val surface = lerp(c.base, c.glass.copy(alpha = 1f), 0.22f).copy(alpha = if (c.dark) 0.84f else 0.8f)
                    val glowH = 90.dp.toPx()
                    val strokeW = Stroke(1.dp.toPx())
                    val settledGlow = Brush.verticalGradient(listOf(Color.Transparent, accent.copy(alpha = 0.1f)), startY = size.height - glowH, endY = size.height)
                    val settledBorder = Brush.verticalGradient(listOf(c.text.copy(alpha = 0.15f), c.line.copy(alpha = 0.04f)))
                    val settledCorner = CornerRadius(radius)
                    val coreR = 30.dp.toPx()
                    onDrawBehind {
                        if (state.kind == null) return@onDrawBehind
                        val m = state.morph.value
                        if (m >= 0.999f && state.drag == 0f) {
                            drawRect(surface)
                            drawRect(settledGlow, Offset(0f, size.height - glowH), Size(size.width, glowH))
                            drawRoundRect(settledBorder, Offset.Zero, size, settledCorner, style = strokeW)
                            return@onDrawBehind
                        }
                        val r = shape.localRect(m)
                        val from = if (state.origin == null) dropBody else surface
                        val glass = lerp(from, surface, (m / 0.4f).coerceIn(0f, 1f))
                        drawRect(glass)
                        // El resplandor del acento abajo, como en el tema de Spotify.
                        drawRect(
                            Brush.verticalGradient(listOf(Color.Transparent, accent.copy(alpha = 0.1f)), startY = r.bottom - glowH, endY = r.bottom),
                            Offset(r.left, r.bottom - glowH), Size(r.width, glowH),
                        )
                        // Mientras aún es gota, el núcleo de luz se apaga en vez de desaparecer de golpe.
                        val core = 1f - (m / 0.3f).coerceIn(0f, 1f)
                        if (core > 0f && state.origin == null) {
                            val o = dropCenter() - Offset(target.left, target.top)
                            drawCircle(
                                Brush.radialGradient(listOf(bright.copy(alpha = core), bright.copy(alpha = 0f)), o, coreR),
                                coreR, o,
                            )
                        }
                        drawRoundRect(
                            Brush.verticalGradient(listOf(c.text.copy(alpha = 0.15f * m.coerceIn(0f, 1f)), c.line.copy(alpha = 0.04f))),
                            r.topLeft, r.size, CornerRadius(shape.cornerFor(m)), style = strokeW,
                        )
                    }
                }
                .nestedScroll(nested)
                .draggable(
                    rememberDraggableState { state.dragBy(it) },
                    Orientation.Vertical,
                    enabled = !state.reordering,
                    onDragStopped = { v -> state.release(v, closeAt, flingAt) },
                ),
        ) {
            // Las de [warm] siempre montadas con su propio tamaño fijo: abrir/cerrar la otra hoja no las re-mide.
            val shown = remember(warm, kind) {
                buildList {
                    addAll(warm)
                    if (kind != null && kind !in warm) add(kind)
                }
            }
            for (k in shown) key(k) {
                val kTarget = if (k == SheetKind.Queue) queueTarget else menuTarget
                Box(
                    Modifier
                        .layout { measurable, _ ->
                            val p = measurable.measure(Constraints.fixed(kTarget.width.roundToInt(), kTarget.height.roundToInt()))
                            layout(p.width, p.height) { p.place(0, if (state.kind == k) 0 else h.roundToInt() * 3) }
                        }
                        .graphicsLayer {
                            alpha = if (state.kind == k) ((state.morph.value - 0.55f) / 0.45f).coerceIn(0f, 1f) else 0f
                            // Al aparecer, la opacidad se aplica a cada cosa que se pinta en vez de pintar la hoja entera
                            // aparte y fundirla: era una pasada más a tamaño de hoja en cada fotograma de la apertura.
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        },
                ) {
                    content(k)
                }
            }
        }
    }
}

/** El contorno de la hoja en cada momento: de círculo (la gota) a rectángulo redondeado (la hoja). */
private class MorphShape(
    private val state: SheetState,
    private val target: Rect,
    private val dropCenter: () -> Offset,
    private val dropRadius: Float,
    private val radius: Float,
) : Shape {
    private var frame = 0

    fun localRect(m: Float): Rect {
        val c = (state.origin ?: dropCenter()) - Offset(target.left, target.top)
        val r = if (state.origin == null) dropRadius else dropRadius * 0.5f
        val drop = Rect(c.x - r, c.y - r, c.x + r, c.y + r)
        // Durante el arrastre la hoja ya está desplazada por translationY: la gota se compensa.
        val shift = state.drag * m.coerceIn(0f, 1f)
        return lerp(drop.translate(0f, -shift), Rect(0f, 0f, target.width, target.height), m)
    }

    fun cornerFor(m: Float) = lerp(if (state.origin == null) dropRadius else dropRadius * 0.5f, radius, m.coerceIn(0f, 1f))

    private val settledShape = androidx.compose.foundation.shape.RoundedCornerShape(radius)

    /** graphicsLayer solo vuelve a pedir el contorno si cambia la forma; asentada abierta, devuelve la forma fija. */
    fun copyForFrame(): Shape {
        val m = state.morph.value
        if (m >= 0.999f && state.drag == 0f) return settledShape
        frame++
        val r = localRect(m)
        val corner = cornerFor(m)
        return object : Shape {
            override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
                Outline.Rounded(RoundRect(r, CornerRadius(corner)))
        }
    }

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(localRect(state.morph.value), CornerRadius(cornerFor(state.morph.value))))
}
