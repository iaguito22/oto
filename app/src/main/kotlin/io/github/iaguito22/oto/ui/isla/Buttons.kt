package io.github.iaguito22.oto.ui.isla

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Lo grande del medio: la pausa. Las hojas que no salen de un botón vuelven a ella al cerrarse. */
internal val PLAY_SIZE = 78.dp

/** Cuánto pueden subir los botones por encima del sitio de la gota, hacia el hueco que deja la barra de tiempo. */
internal val BUTTONS_REACH = 48.dp

/**
 * El hueco libre (px) entre lo último de arriba (la barra de tiempo) y el sitio de la gota. Lo da la pantalla de
 * arriba al medirse, también en cada fotograma mientras la letra crece y la baja: los botones centran la pausa en
 * él y la acompañan.
 */
@Stable
class StageRoom {
    var below by mutableFloatStateOf(0f)
}

/**
 * Los controles de siempre en vez de la gota (Ajustes → Gota → Botones), para quien no se lleva bien con los
 * gestos: arriba anterior, pausa y siguiente; debajo Menú, Letra y Cola con su nombre. Cada botón pide lo mismo
 * que su gesto. Menú y Cola dicen además desde dónde se tocaron, para que la hoja salga del botón y vuelva a él.
 * [onPlayCenter] da el centro de la pausa en la pantalla. Laten con la música como la gota (ver [DropClock]).
 */
@Composable
fun DropButtons(
    state: DropState,
    playing: Boolean,
    hasSong: Boolean,
    lyrics: Boolean,
    room: StageRoom,
    visible: () -> Float,
    onPress: (Gesture, from: Offset?) -> Unit,
    onPlayCenter: (Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    DropClock(state, playing, visible)
    val haptics = LocalHapticFeedback.current
    // Sin canción, anterior y siguiente no hacen nada: se apagan un poco, y la pausa invita a buscar.
    val transportAlpha by animateFloatAsState(if (hasSong) 1f else 0.45f, tween(Motion.EFFECTS), label = "transport")
    Layout(
        content = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(30.dp)) {
                SkipButton(R.drawable.ic_skip_previous, "Anterior", toRight = false, Modifier.graphicsLayer { alpha = transportAlpha }) { onPress(Gesture.Previous, null) }
                PlayButton(state, playing, Modifier.onGloballyPositioned { onPlayCenter(it.boundsInRoot().center) }) { onPress(Gesture.Toggle, null) }
                SkipButton(R.drawable.ic_skip_next, "Siguiente", toRight = true, Modifier.graphicsLayer { alpha = transportAlpha }) { onPress(Gesture.Next, null) }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Chip(R.drawable.ic_library_music, "Menú") { from ->
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onPress(Gesture.Menu, from)
                }
                // La letra se enciende y se apaga: encendida, el botón lo dice con el color de la canción.
                Chip(R.drawable.ic_lyrics, "Letra", selected = lyrics) { onPress(Gesture.Lyrics, null) }
                Chip(R.drawable.ic_queue_music, "Cola") { from ->
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onPress(Gesture.Queue, from)
                }
            }
        },
        modifier = modifier.graphicsLayer { alpha = visible().coerceIn(0f, 1f) },
    ) { (transportM, chipsM), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val transport = transportM.measure(loose)
        val chips = chipsM.measure(loose)
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        // Abajo, Menú, Letra y Cola en el mismo sitio en todos los móviles.
        val chipsY = h - CHIPS_BOTTOM.roundToPx() - chips.height
        layout(w, h) {
            // La pausa, centrada entre la barra de tiempo y los botones de abajo: mismo hueco arriba que abajo. Lo de
            // arriba empieza donde acaba el sitio de la gota (h - DROP_HOST) más el hueco que deja la carátula, y lo
            // que se ve (la línea de calidad) acaba unos dp antes que la barra. Se lee al colocar: al abrir la letra
            // solo se recoloca, sin volver a medir.
            val freeTop = h - DROP_HOST.roundToPx() - room.below.roundToInt() - TAIL_INSET.roundToPx()
            val centered = (freeTop + chipsY - transport.height) / 2
            val y = centered.coerceIn(0, maxOf(0, chipsY - MIN_GAP.roundToPx() - transport.height))
            transport.place((w - transport.width) / 2, y)
            chips.place((w - chips.width) / 2, chipsY)
        }
    }
}

/**
 * Al pulsar se hunde y al soltar vuelve con rebote. Un toque rápido también se ve: si apenas se hundió, se hunde
 * un poco antes de rebotar.
 */
@Composable
private fun rememberPressScale(source: MutableInteractionSource, pressed: Float = 0.9f): Animatable<Float, *> {
    val scale = remember { Animatable(1f) }
    LaunchedEffect(source) {
        source.interactions.collect { i ->
            launch {
                when (i) {
                    is PressInteraction.Press -> scale.animateTo(pressed, spring(dampingRatio = 1f, stiffness = 1400f))
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        if (scale.value > pressed + 0.03f) scale.animateTo(pressed + 0.02f, tween(70))
                        scale.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 520f))
                    }
                }
            }
        }
    }
    return scale
}

@Composable
private fun PlayButton(state: DropState, playing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Oto.colors
    val source = remember { MutableInteractionSource() }
    val scale = rememberPressScale(source, 0.88f)
    Box(
        modifier
            .size(PLAY_SIZE)
            // El halo no se escala con el latido: es lo que da el color alrededor sin sombras que retesselar.
            .drawBehind {
                val r = size.minDimension * 0.78f
                drawCircle(Brush.radialGradient(listOf(c.accent.copy(alpha = 0.32f), Color.Transparent), center, r), r)
            }
            .graphicsLayer {
                state.pulseFrame
                // El mismo latido que la gota (su cuerpo crece ~4 %), con el hundido del dedo encima.
                val s = scale.value * (1f + 0.04f * state.pulse)
                scaleX = s; scaleY = s
            }
            .clip(CircleShape)
            .drawBehind { drawRect(c.accent) }
            .semantics { contentDescription = if (playing) "Pausa" else "Seguir" }
            .clickable(source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            playing,
            transitionSpec = {
                (fadeIn(tween(Motion.EFFECTS_FAST)) + scaleIn(spring(dampingRatio = 0.55f, stiffness = 500f), 0.6f)) togetherWith
                    (fadeOut(tween(Motion.EFFECTS_FAST)) + scaleOut(tween(Motion.EFFECTS_FAST), 0.6f))
            },
            label = "playPause",
        ) { p ->
            Icon(painterResource(if (p) R.drawable.ic_pause else R.drawable.ic_play_arrow), null, Modifier.size(38.dp), tint = c.onAccent)
        }
    }
}

/** Anterior o siguiente: al tocarlo, el icono da un empujón hacia donde va la música y vuelve con rebote. */
@Composable
private fun SkipButton(icon: Int, label: String, toRight: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Oto.colors
    val scope = rememberCoroutineScope()
    val source = remember { MutableInteractionSource() }
    val scale = rememberPressScale(source)
    val nudge = remember { Animatable(0f) }
    Box(
        modifier
            .size(60.dp)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .clip(CircleShape)
            .semantics { contentDescription = label }
            .clickable(source, indication = null, role = Role.Button) {
                scope.launch {
                    nudge.animateTo(if (toRight) 1f else -1f, tween(90, easing = Motion.Standard))
                    nudge.animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 420f))
                }
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon), null,
            Modifier.size(36.dp).graphicsLayer { translationX = nudge.value * 8.dp.toPx() },
            tint = c.text,
        )
    }
}

/** Menú, Letra o Cola: cristal con su icono y su nombre. [onClick] recibe el centro del botón en la pantalla. */
@Composable
private fun RowScope.Chip(icon: Int, label: String, selected: Boolean = false, onClick: (Offset) -> Unit) {
    val c = Oto.colors
    val source = remember { MutableInteractionSource() }
    val scale = rememberPressScale(source, 0.92f)
    var center by remember { mutableStateOf(Offset.Zero) }
    val fill by animateColorAsState(if (selected) c.accent.copy(alpha = 0.26f) else c.field, tween(Motion.EFFECTS), label = "chipFill")
    val edge by animateColorAsState(if (selected) c.accent.copy(alpha = 0.55f) else c.line, tween(Motion.EFFECTS), label = "chipEdge")
    Row(
        Modifier
            // Con la letra del sistema muy grande encogen (y cortan el nombre) antes que salirse de la pantalla.
            .weight(1f, fill = false)
            .onGloballyPositioned { center = it.boundsInRoot().center }
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .heightIn(min = CHIP_H)
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, edge, CircleShape)
            .semantics { if (selected) this.selected = true }
            .clickable(source, indication = null, role = Role.Button) { onClick(center) }
            .padding(start = 15.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(21.dp), tint = c.text)
        Spacer(Modifier.width(8.dp))
        Text(label, style = OtoType.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val CHIP_H: Dp = 46.dp
private val CHIPS_BOTTOM = 15.dp
private val MIN_GAP = 14.dp
private val TAIL_INSET = 2.dp
