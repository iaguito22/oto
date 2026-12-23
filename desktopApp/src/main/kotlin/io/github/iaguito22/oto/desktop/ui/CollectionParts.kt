package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.desktop.LocalHoverEpoch
import io.github.iaguito22.oto.desktop.LocalKeyboardNav
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection

// Piezas que comparten las pantallas de listas, álbumes y artistas, los diálogos de la biblioteca y los paneles de cuenta e importar.

/**
 * Pulsar una carátula con su título debajo, en una fila que se desplaza. Con el ratón encima (o el foco del teclado) sale
 * un fondo redondeado que sobresale [Bleed] por cada lado, con las esquinas paralelas a las de la carátula; no ocupa sitio.
 * La `LazyRow` lleva `bleed()` y ese mismo relleno a los lados, para no cortarlo en la primera.
 */
internal fun Modifier.coverClick(onClick: () -> Unit): Modifier = composed {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val lit = animateFloatAsState(if (hovered || focused && LocalKeyboardNav.current) 1f else 0f, tween(100), label = "coverHover")
    drawBehind {
        val a = lit.value
        if (a > .001f) {
            val out = Bleed.toPx()
            drawRoundRect(Color.White.copy(alpha = .07f * a), Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out), CornerRadius(CoverRadius.toPx() + out))
        }
    }.pointerHoverIcon(PointerIcon.Hand).clickable(source, null, role = Role.Button, onClick = onClick)
}

/** Una lista, un álbum o un artista: volver (y [top] a la derecha) se queda arriba y [content] se desplaza debajo. */
@Composable
internal fun CollectionPage(onBack: () -> Unit, top: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BackButton(onClick = onBack)
            Spacer(Modifier.weight(1f))
            // En espejo con Volver: a la misma distancia de su borde.
            Box(Modifier.offset(x = LocalBackOutset.current)) { top() }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

/** Cabecera de una lista, un álbum o un artista: la portada al lado del título y lo de debajo. Va dentro de [CollectionPage]. */
@Composable
internal fun CollectionHeader(
    title: String,
    cover: @Composable () -> Unit,
    maxLines: Int = 3,
    bottom: Dp = 24.dp,
    body: @Composable ColumnScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = bottom), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        cover()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = OtoType.display, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
            body()
        }
    }
}

/** Reproducir y aleatorio (el que recuerda [id]) de una cabecera, y lo que añada cada una. */
@Composable
internal fun CollectionActions(
    player: DesktopPlayerConnection,
    id: String,
    accent: Color,
    onPlay: () -> Unit,
    offAlpha: Float = .6f,
    label: @Composable RowScope.() -> Unit = { Text("Reproducir", fontWeight = FontWeight.SemiBold) },
    more: @Composable RowScope.() -> Unit = {},
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onPlay, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF101010)), content = label)
        ShuffleAction(player, id, accent, offAlpha)
        more()
    }
}

@Composable
internal fun ShuffleAction(player: DesktopPlayerConnection, id: String, accent: Color, offAlpha: Float = .6f) {
    val shuffle = rememberListShuffle(player, id)
    HoverAction(MobileIcons.shuffle, if (shuffle) "Desactivar aleatorio" else "Activar aleatorio", onClick = { player.setShuffle(!shuffle, id) },
        tint = if (shuffle) accent else Color.White.copy(alpha = offAlpha))
}

/** Fila de canción: carátula, título y artista, si suena, y lo del final ([trailing]). [modifier] lleva la forma y el clic. */
@Composable
internal fun SongRow(
    h: Heard,
    playing: Boolean,
    accent: Color,
    modifier: Modifier,
    art: @Composable () -> Unit = { LibraryArt(h.artwork, Modifier.size(48.dp).clip(rowArtShape(8.dp)), rounded = false) },
    titleColor: Color = Color.Unspecified,
    subAlpha: Float = .45f,
    trailing: @Composable () -> Unit,
) {
    Row(modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        art()
        Column(Modifier.weight(1f)) {
            Text(h.title, Modifier.steadyLine(OtoType.rowTitle), style = OtoType.rowTitle, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(h.artist, Modifier.steadyLine(OtoType.rowSub), style = OtoType.rowSub, color = Color.White.copy(alpha = subAlpha), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (playing) Icon(MobileIcons.graphicEq, "Sonando", Modifier.size(17.dp), tint = accent)
        trailing()
    }
}

/** Diálogo de la biblioteca: a la izquierda su dibujo, el título con lo de debajo, y el contenido. */
@Composable
internal fun LibraryDialog(
    title: String,
    onDismiss: () -> Unit,
    art: @Composable () -> Unit,
    subtitle: @Composable ColumnScope.() -> Unit,
    width: Dp = 390.dp,
    spacing: Dp = 20.dp,
    headGap: Dp = 15.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.width(width).clip(shape).background(Color(0xFF242826)).border(1.dp, Color.White.copy(alpha = .08f), shape).padding(24.dp), verticalArrangement = Arrangement.spacedBy(spacing)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(headGap)) {
                art()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, Modifier.steadyLine(OtoType.section), style = OtoType.section, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    subtitle()
                }
            }
            content()
        }
    }
}

@Composable
internal fun DialogIcon(icon: ImageVector, accent: Color) {
    Box(Modifier.size(62.dp).clip(RoundedCornerShape(16.dp)).background(accent.copy(alpha = .14f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(27.dp), tint = accent)
    }
}

@Composable
internal fun DialogSubtitle(text: String, alpha: Float = .55f) =
    Text(text, style = OtoType.rowSub, color = Color.White.copy(alpha = alpha), maxLines = 2, overflow = TextOverflow.Ellipsis)

@Composable
internal fun DialogCancel(onClick: () -> Unit) = TextButton(onClick = onClick) { Text("Cancelar", color = Color.White.copy(alpha = .65f)) }

/** El botón principal de un diálogo. */
@Composable
internal fun DialogAction(label: String, enabled: Boolean, accent: Color, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(if (enabled) accent else Color.White.copy(alpha = .08f))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Text(label, style = OtoType.rowTitle, color = if (enabled) Color(0xFF101410) else Color.White.copy(alpha = .3f), maxLines = 1)
    }
}

/** Redondel de «está dentro» o «guardado», con su marca. */
@Composable
internal fun CheckMark(checked: Boolean, accent: Color, modifier: Modifier = Modifier) {
    Box(Modifier.size(22.dp).clip(CircleShape).background(if (checked) accent else Color.Transparent)
        .border(1.5.dp, if (checked) accent else Color.White.copy(alpha = .38f), CircleShape).then(modifier), contentAlignment = Alignment.Center) {
        if (checked) Icon(MobileIcons.check, null, Modifier.size(15.dp), tint = Color(0xFF101010))
    }
}

/** Tarjeta de los paneles de cuenta e importar, con el borde del color [tint]. */
@Composable
internal fun PaneCard(tint: Color, radius: Dp = 24.dp, padding: Dp = 18.dp, spacing: Dp = 10.dp, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(radius)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Color.White.copy(alpha = 0.05f)).border(1.dp, tint, shape).padding(padding),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

@Composable
internal fun PaneText(text: String) = Text(text, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.62f))

/** Campo de una línea de esos paneles, con su botón dentro. */
@Composable
internal fun PaneField(
    value: String,
    onValue: (String) -> Unit,
    hint: String,
    accent: Color,
    border: Color = Color.White.copy(alpha = 0.12f),
    onSubmit: (() -> Unit)? = null,
    button: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Color.White.copy(alpha = 0.06f)).border(1.dp, border, shape).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValue,
            singleLine = true,
            textStyle = TextStyle(fontFamily = OtoType.body.fontFamily, color = Color.White, fontSize = 13.sp),
            cursorBrush = SolidColor(accent),
            decorationBox = { inner ->
                if (value.isBlank()) Text(hint, color = Color.White.copy(alpha = 0.36f), fontSize = 13.sp)
                inner()
            },
            modifier = Modifier.weight(1f).onPreviewKeyEvent { event ->
                if (onSubmit != null && event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)) {
                    onSubmit()
                    true
                } else false
            },
        )
        button()
    }
}
