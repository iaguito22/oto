package io.github.iaguito22.oto.desktop

import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.zIndex
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.account.*
import io.github.iaguito22.oto.desktop.playback.*
import io.github.iaguito22.oto.desktop.ui.*
import kotlin.math.roundToInt

/** Radio exterior de la ventana grande: comparte centro con los paneles interiores. */
internal val WindowRadius = IslandRadius + Gap

/** Grosor del agarre en la curva. Menor que [Gap]: no llega a los paneles, así que no les quita clics. */
private val CornerBand = 9.dp

/**
 * Agarre de una esquina: solo la franja que sigue la curva. La esquina está recortada a [WindowRadius], así que un
 * cuadrado pequeño en el vértice queda entero fuera de la ventana. El recorte también limita dónde responde al ratón.
 */
private fun cornerShape(right: Boolean, bottom: Boolean, band: Dp) = GenericShape { size, _ ->
    val r = size.width
    val inner = r - band.value * size.width / WindowRadius.value
    val cx = if (right) 0f else r
    val cy = if (bottom) 0f else r
    fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
    // El cuadrado menos el cuarto de círculo interior. El arco va de una arista a la otra pasando por la curva.
    val start = when { !right && !bottom -> 180f; right && !bottom -> 270f; right -> 0f; else -> 90f }
    addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
    moveTo(cx, cy)
    arcTo(androidx.compose.ui.geometry.Rect(cx - inner, cy - inner, cx + inner, cy + inner), start, 90f, forceMoveTo = false)
    close()
}

/** Borde exterior de respaldo cuando Compose recibe la pulsación antes que el marco nativo. */
@Composable
internal fun BoxScope.SingleResizeEdges(mini: Boolean, onResize: (Int) -> Unit) {
    val edge = 5.dp
    val corner = if (mini) 0.dp else WindowRadius
    ResizeGrip(Modifier.align(Alignment.CenterStart).padding(vertical = corner).fillMaxHeight().width(edge),
        1, java.awt.Cursor.W_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.CenterEnd).padding(vertical = corner).fillMaxHeight().width(edge),
        2, java.awt.Cursor.E_RESIZE_CURSOR, onResize)
    if (mini) return
    ResizeGrip(Modifier.align(Alignment.TopCenter).padding(horizontal = corner).fillMaxWidth().height(edge),
        3, java.awt.Cursor.N_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.BottomCenter).padding(horizontal = corner).fillMaxWidth().height(edge),
        6, java.awt.Cursor.S_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.TopStart).size(corner).clip(TopStartGrip), 4, java.awt.Cursor.NW_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.TopEnd).size(corner).clip(TopEndGrip), 5, java.awt.Cursor.NE_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.BottomStart).size(corner).clip(BottomStartGrip), 7, java.awt.Cursor.SW_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.BottomEnd).size(corner).clip(BottomEndGrip), 8, java.awt.Cursor.SE_RESIZE_CURSOR, onResize)
}

private val TopStartGrip = cornerShape(right = false, bottom = false, CornerBand)
private val TopEndGrip = cornerShape(right = true, bottom = false, CornerBand)
private val BottomStartGrip = cornerShape(right = false, bottom = true, CornerBand)
private val BottomEndGrip = cornerShape(right = true, bottom = true, CornerBand)

@Composable
private fun ResizeGrip(modifier: Modifier, edge: Int, cursor: Int, onResize: (Int) -> Unit) {
    val resize by rememberUpdatedState(onResize)
    Box(modifier.zIndex(10f)
        .pointerHoverIcon(PointerIcon(java.awt.Cursor.getPredefinedCursor(cursor)))
        .pointerInput(edge) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                resize(edge)
            }
        })
}

/** Tu cuenta en la cabecera: la foto en un círculo o, sin ella (o mientras llega), la inicial sobre el color de acento. */
@Composable
internal fun AccountButton(signedIn: Boolean, name: String, photo: String?, accent: Color, onClick: () -> Unit) {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val lit = hovered || focused && LocalKeyboardNav.current
    val scale by animateFloatAsState(if (pressed) .92f else if (lit) 1.07f else 1f, spring(.55f, 1100f), label = "cuenta")
    val ring by animateFloatAsState(if (lit) .7f else .16f, tween(90), label = "cuentaBorde")
    Box(Modifier.size(36.dp).clip(CircleShape).pointerHoverIcon(PointerIcon.Hand)
        .clickable(source, null, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Cuenta", onClick = onClick),
        contentAlignment = Alignment.Center) {
        if (!signedIn) Icon(Icons.Rounded.PersonOutline, "Cuenta", Modifier.size(20.dp).graphicsLayer { scaleX = scale; scaleY = scale }, tint = Color.White.copy(if (lit) 1f else .8f))
        else Box(Modifier.size(28.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape).background(accent).semantics { contentDescription = "Cuenta" },
            contentAlignment = Alignment.Center) {
            Text((name.firstOrNull { it.isLetterOrDigit() } ?: 'O').uppercase(), style = OtoType.rowTitle.copy(fontSize = 13.5.sp), color = Color(0xFF101010))
            val pixels = with(LocalDensity.current) { 28.dp.roundToPx() }
            val face by produceState(ArtworkLoader.cached(photo, pixels), photo, pixels) { value = ArtworkLoader.load(photo, pixels).first }
            Crossfade(face, animationSpec = tween(220), label = "fotoCuenta") { image ->
                if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Box(Modifier.matchParentSize().border(1.dp, Color.White.copy(ring), CircleShape))
        }
        ButtonTip("Cuenta", hovered, pressed)
    }
}

/**
 * Fondo de encima de los paneles: arrastrarlo mueve la ventana y el doble clic la maximiza o restaura. Va *debajo* del
 * contenido, así que solo recibe lo que no coge nadie; los controles llevan [captionHole].
 */
@Composable
internal fun FrameWindowScope.SingleDragArea(modifier: Modifier, custom: Boolean, native: Boolean,
    caption: SingleCaptionZones, maximize: () -> Unit) {
    if (!custom) return
    if (native) CaptionSurface(modifier, caption, { beginSystemMove(window) }, maximize)
    else {
        val currentMaximize by rememberUpdatedState(maximize)
        WindowDraggableArea(modifier.pointerInput(Unit) { detectTapGestures(onDoubleTap = { currentMaximize() }) }) { }
    }
}

@Composable
internal fun CaptionSurface(modifier: Modifier, caption: SingleCaptionZones, move: () -> Unit, maximize: () -> Unit) {
    val currentMove by rememberUpdatedState(move)
    val currentMaximize by rememberUpdatedState(maximize)
    DisposableEffect(caption) { onDispose { caption.set(0, null) } }
    Spacer(modifier.onGloballyPositioned { caption.set(0, it.dockBounds()) }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { currentMaximize() }) }
        .pointerInput(Unit) { detectDragGestures(onDragStart = { currentMove() }) { change, _ -> change.consume() } })
}

private fun androidx.compose.ui.layout.LayoutCoordinates.dockBounds(): DockRect = boundsInWindow().let {
    DockRect(it.left.roundToInt(), it.top.roundToInt(), it.width.roundToInt(), it.height.roundToInt())
}

/** Control de la cabecera: ningún punto de su rectángulo mueve la ventana, tampoco entre sus botones. */
internal fun Modifier.captionHole(caption: SingleCaptionZones, control: CaptionHole): Modifier = composed {
    DisposableEffect(caption, control) { onDispose { caption.hole(control, null) } }
    onGloballyPositioned { caption.hole(control, it.dockBounds()) }.pointerInput(Unit) { }
}

/** Minimizar, maximizar y cerrar: tenues y sin fondo; se encienden con el puntero cerca. */
@Composable
internal fun SingleWindowControls(accent: Color, maximized: Boolean, minimize: () -> Unit, maximize: () -> Unit, close: () -> Unit) {
    val interaction = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(Modifier.hoverable(interaction), verticalAlignment = Alignment.CenterVertically) {
        WindowGlyph(Icons.Rounded.Remove, "Minimizar", hovered, accent, minimize)
        WindowGlyph(if (maximized) Icons.Rounded.FilterNone else Icons.Rounded.CropSquare,
            if (maximized) "Restaurar" else "Maximizar", hovered, accent, maximize)
        WindowGlyph(Icons.Rounded.Close, "Cerrar", hovered, Color(0xFFFF737B), close)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun WindowGlyph(icon: ImageVector, label: String, revealed: Boolean, glow: Color, onClick: () -> Unit, size: Dp = 30.dp, tint: Color? = null) {
    val interaction = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val keyboard = LocalKeyboardNav.current
    val active = hovered || focused && keyboard
    val ink by animateColorAsState(
        if (active) tint ?: glow else tint ?: Color.White.copy(if (revealed) .95f else .76f), tween(130),
    )
    Box(Modifier.size(size).pointerHoverIcon(PointerIcon.Hand)
        .clickable(interaction, null, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(size * .56f).subtleHoverScale(interaction, 1.08f), tint = ink)
        ButtonTip(label, hovered)
    }
}

@Composable
private fun BoxScope.SingleScrim(label: String, dismiss: () -> Unit) {
    // La hoja vive dentro del margen de la ventana ([Gap]): el velo se pinta hasta el borde o queda un marco sin cubrir.
    Box(Modifier.matchParentSize().zIndex(10f).drawBehind {
            val out = Gap.toPx()
            drawRect(Color.Black.copy(.52f), Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out))
        }
        .focusProperties { canFocus = false }
        .clickable(remember(LocalHoverEpoch.current) { MutableInteractionSource() }, null, onClickLabel = label, onClick = dismiss))
}

/** El margen de una hoja: su título y lo que lleve dentro empiezan aquí. */
internal val SheetColumn = 20.dp

/** El 88 % del alto; en una ventana muy baja, casi todo: si no, el QR de «Dispositivos» sale cortado. */
private fun Modifier.sheetHeight() = layout { measurable, constraints ->
    val fraction = if (constraints.maxHeight < 480.dp.roundToPx()) .96f else .88f
    val height = (constraints.maxHeight * fraction).roundToInt()
    val sheet = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(sheet.width, sheet.height) { sheet.place(0, 0) }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun BoxScope.SingleSheet(title: String, dismiss: () -> Unit, fitContent: Boolean = false, body: @Composable () -> Unit) {
    SingleScrim("Cerrar " + title, dismiss)
    val focus = remember { FocusRequester() }
    Surface(Modifier.align(Alignment.Center).zIndex(11f).widthIn(max = 450.dp).fillMaxWidth(.92f).sheetHeight()
        .then(if (fitContent) Modifier.wrapContentHeight() else Modifier)
        .focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
        .pointerInput(Unit) { detectTapGestures { } },
        shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, Border)) {
        Column {
            // El título en la columna de lo de debajo (20 dp), y la equis a la misma distancia del borde derecho y de arriba.
            Row(Modifier.fillMaxWidth().padding(start = SheetColumn, end = SheetColumn - 12.dp, top = SheetColumn - 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = OtoType.rowTitle, modifier = Modifier.weight(1f))
                IconButton(onClick = dismiss, modifier = Modifier.focusRequester(focus)) { Icon(Icons.Rounded.Close, "Cerrar " + title) }
            }
            Box(Modifier.weight(1f, fill = !fitContent)) { body() }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** AnimatedVisibility sin receptores implícitos (dentro de Row/Box la llamada es ambigua). */
@Composable
internal fun Reveal(visible: Boolean, modifier: Modifier = Modifier, enter: androidx.compose.animation.EnterTransition = fadeIn(), exit: androidx.compose.animation.ExitTransition = fadeOut(), content: @Composable () -> Unit) {
    androidx.compose.animation.AnimatedVisibility(visible, modifier, enter, exit) { content() }
}
