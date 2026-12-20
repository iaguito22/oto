package io.github.iaguito22.oto.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.desktop.LocalHoverEpoch
import io.github.iaguito22.oto.desktop.subtleHoverScale
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.dj.DjGenre
import io.github.iaguito22.oto.dj.DjMode

/**
 * Cabina del DJ: una portada grande con el vinilo (empieza, pausa o cambia de ambiente desde ahí),
 * con modos y géneros seleccionables en línea.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DjSpace(player: DesktopPlayerConnection, palette: ArtworkPalette, onBack: () -> Unit, onFail: (String) -> Unit, embedded: Boolean = false) {
    val accent = palette.primary
    val active by player.djActive.collectAsState()
    val mode by player.djMode.collectAsState()
    val genre by player.djGenre.collectAsState()
    val tanda by player.djTanda.collectAsState()
    val fullOnce by player.djFullOnce.collectAsState()
    val now by player.state.collectAsState()
    val shownTanda = djMoodPillLabel(tanda).takeIf { it != "Otro ambiente" }
    val genres by produceState(emptyList<DjGenre>()) { player.djGenres { value = it } }
    val start = { m: DjMode ->
        player.playDj(m) {
            onFail(
                when (m) {
                    DjMode.Adhd -> "No se pudo iniciar DJ rápido"
                    DjMode.Club -> "No se pudo iniciar el DJ"
                    DjMode.Normal -> "No se pudo iniciar el DJ"
                },
            )
        }
    }
    val playing = active && now.playing
    var studioOpen by remember { mutableStateOf(false) }
    if (studioOpen) {
        CustomMixStudio(
            player = player,
            palette = palette,
            onBack = { studioOpen = false },
            onToast = onFail,
        )
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 32.dp + LocalFloatingDockInset.current),
        verticalArrangement = Arrangement.spacedBy(if (embedded) 18.dp else 26.dp),
    ) {
        item { HoverAction(MobileIcons.arrowBack, "Volver", onClick = onBack) }
        item {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val disc = (maxWidth * .22f).coerceIn(72.dp, 144.dp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    DjVinylDesktop(disc, accent, playing)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("DJ", style = OtoType.display)
                        Text(when {
                            active -> (if (playing) "En directo" else "En pausa") + (shownTanda?.let { " · $it" } ?: "")
                            genre != null -> "Tu ${genre!!.lowercase()}, mezclado como en una cabina"
                            else -> "Tu música por tandas, con algo nuevo de vez en cuando."
                        }, style = OtoType.body, color = LocalDesktopColors.current.textMuted)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            DjBigButton(
                                label = when { !active -> "Empezar"; playing -> "Pausar"; else -> "Seguir" },
                                icon = if (playing) MobileIcons.pause else MobileIcons.play,
                                accent = accent,
                            ) { if (active) player.toggle() else start(mode) }
                            if (active) {
                                DjButton("Volver a empezar DJ", MobileIcons.play, accent, filled = false, outlined = !embedded) { start(player.savedDjMode) }
                                DjButton("Otro ambiente", MobileIcons.skipNext, accent, filled = false, outlined = !embedded) { player.skipDjTanda() }
                                if (mode == DjMode.Adhd) DjButton(if (fullOnce) "Suena entera" else "Oír esta entera", MobileIcons.timer, accent, filled = fullOnce, outlined = !embedded) {
                                    if (!fullOnce) player.playDjFullOnce()
                                }
                            }
                            DjButton("Mezcla custom", MobileIcons.graphicEq, accent, filled = false, outlined = !embedded) { studioOpen = true }
                        }
                    }
                }
            }
        }

        item {
            Column {
                Text("Cómo mezcla", style = OtoType.section, modifier = Modifier.padding(bottom = 6.dp))
                val selectMode: (DjMode) -> Unit = { chosen ->
                    if (active || embedded) player.setDjMode(chosen) else start(chosen)
                }
                DjChoice("DJ", "Temas enteros", mode == DjMode.Club, accent,
                    description = "Canciones completas con mezclas al ritmo, mashups, bucles y filtros.") { selectMode(DjMode.Club) }
                DjChoice("DJ rápido", "≈ 42 s", mode == DjMode.Adhd, accent,
                    description = "Salta a los estribillos y a las partes más reconocibles.") { selectMode(DjMode.Adhd) }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Géneros", style = OtoType.section)
                if (genres.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val pulseActive = LocalWindowDrawing.current && androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
                        val dotAlpha = remember { androidx.compose.runtime.mutableFloatStateOf(0.65f) }
                        androidx.compose.runtime.LaunchedEffect(pulseActive) {
                            if (!pulseActive) { dotAlpha.floatValue = 0.65f; return@LaunchedEffect }
                            val t0 = System.nanoTime()
                            while (true) {
                                val sec = (System.nanoTime() - t0) / 1_000_000_000.0
                                dotAlpha.floatValue = (0.65 + 0.35 * kotlin.math.sin(sec * kotlin.math.PI / 0.8)).toFloat()
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(80L) }
                            }
                        }
                        Box(Modifier.size(8.dp).graphicsLayer { alpha = dotAlpha.floatValue }.clip(CircleShape).background(accent))
                        Text("Buscando tus géneros entre lo que más escuchas… La primera vez tarda unos minutos.",
                            style = OtoType.rowSub, color = LocalDesktopColors.current.textMuted)
                    }
                } else {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val columns = (maxWidth / 184.dp).toInt().coerceIn(1, 4)
                        Column {
                            (listOf<DjGenre?>(null) + genres).chunked(columns).forEach { group ->
                                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                    group.forEach { g ->
                                        DjChoice(g?.name ?: "Todo", g?.songs?.size?.toString(), genre == g?.name,
                                            accent, Modifier.weight(1f)) { player.setDjGenre(g?.name) }
                                    }
                                    repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DjBigButton(label: String, icon: ImageVector, accent: Color, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val bg by animateColorAsState(if (hovered) lerp(accent, Color.White, .18f) else accent, tween(150), label = "djGrande")
    val fg = djContrastOn(accent)
    Row(
        Modifier.clip(CircleShape).background(bg).hoverable(src).clickable(onClick = onClick)
            .padding(start = 18.dp, end = 24.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = fg)
        Text(label, style = OtoType.rowTitle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = fg, maxLines = 1)
    }
}

@Composable
private fun DjChoice(
    label: String, detail: String?, selected: Boolean, accent: Color, modifier: Modifier = Modifier,
    description: String? = null, onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val colors = LocalDesktopColors.current
    val tint by animateColorAsState(if (selected) accent else if (hovered) lerp(colors.text, accent, .45f) else colors.text,
        tween(150), label = "djChoice")
    Row(modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)
        .selectable(selected, interactionSource = interaction, indication = null, onClick = onClick)
        .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = OtoType.rowTitle, color = tint,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
            if (description != null) Text(description, style = OtoType.rowSub, color = colors.textMuted)
        }
        if (detail != null) Text(detail, style = OtoType.rowSub, color = colors.textMuted)
    }
}

@Composable
private fun DjVinylDesktop(size: Dp, accent: Color, spinning: Boolean, modifier: Modifier = Modifier) {
    val activeSpin = spinning && LocalWindowDrawing.current && androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    val angle = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    androidx.compose.runtime.LaunchedEffect(activeSpin) {
        if (!activeSpin) return@LaunchedEffect
        var last = System.nanoTime()
        while (true) {
            val now = System.nanoTime()
            val dtSec = ((now - last) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.2f)
            last = now
            angle.floatValue = (angle.floatValue + dtSec * 40f) % 360f
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(50L) }
        }
    }

    Box(
        modifier
            .size(size)
            .graphicsLayer { rotationZ = angle.floatValue }
            .clip(CircleShape)
            .border(1.5.dp, Color.White.copy(alpha = 0.18f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f
            drawCircle(Color(0xFF101218), radius = r)
            // Surcos del vinilo.
            for (frac in listOf(0.86f, 0.72f, 0.58f)) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.08f),
                    radius = r * frac,
                    style = Stroke(width = 1.2f),
                )
            }
            // Reflejo diagonal sutil.
            drawLine(
                color = Color.White.copy(alpha = 0.08f),
                start = Offset(r * 0.35f, r * 0.25f),
                end = Offset(r * 1.65f, r * 1.75f),
                strokeWidth = r * 0.18f,
            )
            // Galleta central con el color de acento.
            drawCircle(accent.copy(alpha = 0.9f), radius = r * 0.35f)
            drawCircle(Color(0xFF101218), radius = r * 0.11f)
        }
    }
}

@Composable
private fun DjButton(label: String, icon: ImageVector, accent: Color, filled: Boolean, outlined: Boolean = true, onClick: () -> Unit) {
    val src = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val bg by animateColorAsState(
        when {
            outlined && filled && hovered -> lerp(accent, Color.White, 0.14f)
            filled -> accent
            outlined && hovered -> Color.White.copy(alpha = 0.15f)
            else -> Color.White.copy(alpha = 0.08f)
        },
        tween(150),
        label = "djButtonBg",
    )
    val border = if (filled) accent.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.16f)
    val fg = if (filled) djContrastOn(accent) else LocalDesktopColors.current.text
    Row(
        Modifier
            .subtleHoverScale(src)
            .clip(CircleShape)
            .background(bg)
            .then(if (outlined) Modifier.border(1.dp, border, CircleShape) else Modifier)
            .pointerHoverIcon(PointerIcon.Hand).clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = fg)
        Text(label, style = OtoType.rowTitle.copy(fontSize = 13.5.sp), color = fg, maxLines = 1)
    }
}

private fun djContrastOn(color: Color): Color =
    if (color.luminance() > 0.55f) Color(0xFF101218) else Color.White
