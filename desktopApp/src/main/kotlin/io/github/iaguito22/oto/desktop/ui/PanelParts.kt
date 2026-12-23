package io.github.iaguito22.oto.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.desktop.LocalHoverEpoch
import io.github.iaguito22.oto.desktop.LocalKeyboardNav
import io.github.iaguito22.oto.desktop.subtleHoverScale
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection

/** Las acciones de fila conservan el gesto de los enlaces y muestran también el foco de teclado. */
@Composable
internal fun Modifier.iconAction(onClick: () -> Unit, label: String? = null): Modifier {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val alpha by animateFloatAsState(
        when {
            pressed -> .16f
            focused && LocalKeyboardNav.current -> .14f
            hovered -> .085f
            else -> 0f
        }, tween(90), label = "iconAction",
    )
    return background(Color.White.copy(alpha = alpha))
        .pointerHoverIcon(PointerIcon.Hand)
        .clickable(source, null, onClickLabel = label, onClick = onClick)
        .subtleHoverScale(source)
}

/** Solo [fill] indica un estado activo y conserva su fondo en reposo. */
@Composable
internal fun PanelIconButton(icon: ImageVector, label: String, size: Dp = 38.dp, fill: Color? = null, onClick: () -> Unit) {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val lit = hovered || focused && LocalKeyboardNav.current
    val glow by animateFloatAsState(if (lit) 1f else 0f, tween(90), label = "panelButton")
    val scale by animateFloatAsState(if (pressed) .9f else if (lit) 1.05f else 1f, spring(.55f, 1100f), label = "panelButtonScale")
    val background = fill?.let { lerp(it, Color.White, .14f * glow) } ?: Color.White.copy(alpha = .085f * glow)
    Box(
        Modifier.size(size).graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape).background(background)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(source, null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(size * .52f), tint = if (fill != null) Color(0xFF111111) else Color.White.copy(alpha = .9f))
        ButtonTip(label, hovered, pressed)
    }
}

/** El único botón de volver del escritorio: todas las pantallas usan este, para que no haya dos distintos. */
@Composable
internal fun BackButton(label: String = "Volver", onClick: () -> Unit) {
    val outset = LocalBackOutset.current
    Box(if (outset > 0.dp) Modifier.layout { measurable, constraints ->
        val button = measurable.measure(constraints)
        val height = maxOf(button.height, BackRowHeight.roundToPx())
        layout((button.width - outset.roundToPx()).coerceAtLeast(0), height) { button.place(-outset.roundToPx(), (height - button.height) / 2) }
    } else Modifier) { PanelIconButton(MobileIcons.arrowBack, label, 34.dp, onClick = onClick) }
}

/**
 * Cuánto se sale [BackButton] del margen izquierdo de la página. En «Una ventana», lo justo para quedar a la misma
 * distancia del borde de arriba y del de la izquierda; el contenido conserva su margen. En el modo de varias ventanas, 0.
 */
internal val LocalBackOutset = staticCompositionLocalOf { 0.dp }

/** Alto de la fila de [BackButton] en «Una ventana»: siempre el mismo, para que no suba ni baje según lo que lleve al lado. */
internal val BackRowHeight = 36.dp

/**
 * Tarjeta de la siguiente canción, con la mezcla que toca. Sin [active] es una fila normal, con la misma composición:
 * así un arrastre que cruza la tarjeta no se corta. Con [expanded] a false (mientras se reordena la cola) queda
 * a la altura de una fila normal: con alturas distintas, dos filas se intercambiarían sin parar.
 * Con el ratón encima (o el foco) se aclara la tarjeta entera; la fila de dentro no pinta su propio marco.
 */
@Composable
internal fun NextUpCard(accent: Color, active: Boolean, expanded: Boolean, mix: DesktopPlayerConnection.NextMix?, modifier: Modifier = Modifier,
    song: @Composable () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val enter = fadeIn(tween(100)) + expandVertically(spring(.82f, 800f))
    val exit = fadeOut(tween(70)) + shrinkVertically(tween(90))
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val lit by animateFloatAsState(if (active && (hovered || focused)) 1f else 0f, tween(160), label = "nextUpHover")
    val card = if (active) Modifier.clip(shape).background(accent.copy(alpha = .13f)).background(Color.White.copy(alpha = .05f * lit))
        .border(1.dp, accent.copy(alpha = .26f + .14f * lit), shape) else Modifier
    Column(modifier.fillMaxWidth().hoverable(interaction).onFocusChanged { focused = it.hasFocus }.then(card)) {
        AnimatedVisibility(active && expanded, enter = enter, exit = exit) {
            Text("Siguiente", style = OtoType.label.copy(fontSize = 11.5.sp), color = lerp(accent, Color.White, .35f),
                modifier = Modifier.padding(start = 8.dp, top = 6.dp))
        }
        song()
        AnimatedVisibility(active && expanded && mix != null, enter = enter, exit = exit) {
            if (mix != null) Box(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 6.dp).animateContentSize(spring(.8f, 900f))) {
                if (mix.ready) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    val ink = lerp(accent, Color.White, .35f)
                    Icon(MobileIcons.transitionFade, null, Modifier.size(15.dp), tint = ink)
                    Text(nextMixLabel(mix.style), style = OtoType.rowSub.copy(fontSize = 12.sp), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else MixPrepQueueBadge(mix, accent)
            }
        }
    }
}

internal fun nextMixLabel(style: String?): String =
    style?.trim()?.takeIf { it.isNotEmpty() }?.let { "Mezcla lista · $it" } ?: "Mezcla lista"

/** Portada del DJ: un vinilo pequeño sobre un fondo discreto, como el de las listas sin carátula. */
@Composable
internal fun DjCover(accent: Color, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.background(Color.White.copy(alpha = .07f)), contentAlignment = Alignment.Center) {
        DjVinylDesktop(min(maxWidth, maxHeight) * .84f, accent, spinning = false)
    }
}

/** Portada de Me gusta: el mosaico de lo último que gustó y un corazón pequeño en la esquina. */
@Composable
internal fun LikedCover(list: LocalPlaylist, accent: Color, modifier: Modifier = Modifier) {
    val arts = remember(list.songs) { list.songs.asSequence().mapNotNull { it.artwork }.distinct().take(4).toList() }
    BoxWithConstraints(modifier.background(Color.White.copy(alpha = .07f)), contentAlignment = Alignment.Center) {
        val side = min(maxWidth, maxHeight)
        when {
            arts.isEmpty() -> Icon(MobileIcons.favorite, null, Modifier.size(side * .42f), tint = accent)
            arts.size < 4 -> LibraryArt(arts.first(), Modifier.fillMaxSize(), rounded = false)
            else -> Column(Modifier.fillMaxSize()) {
                for (row in 0..1) Row(Modifier.weight(1f)) {
                    for (col in 0..1) LibraryArt(arts[row * 2 + col], Modifier.weight(1f).fillMaxSize(), rounded = false)
                }
            }
        }
        if (arts.isNotEmpty()) {
            // En pequeño ocupa más, para que el corazón se siga leyendo.
            val badge = if (side < 72.dp) side * .42f else (side * .24f).coerceAtMost(40.dp)
            Box(Modifier.align(Alignment.BottomEnd).padding(side * .06f).size(badge).clip(CircleShape).background(Color(0xE6131215)),
                contentAlignment = Alignment.Center) {
                Icon(MobileIcons.favorite, null, Modifier.fillMaxSize(.62f), tint = accent)
            }
        }
    }
}
