package io.github.iaguito22.oto.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.desktop.trackLink
import io.github.iaguito22.oto.dj.DjPickInfo
import io.github.iaguito22.oto.dj.Kind
import io.github.iaguito22.oto.playback.DjQueueSlots
import io.github.iaguito22.oto.playback.DjSlotChange
import io.github.iaguito22.oto.ui.slotTransform

/**
 * Un puesto de la cola del DJ. El número (01, 02…) es del puesto y se queda quieto; la portada y el texto cambian con
 * dirección: al avanzar la cola suben desde abajo con un pequeño rebote; al sustituirse entran de lado, con más rebote
 * y un destello. [badge] es el estado real de la próxima mezcla y solo lo lleva la 01.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DjSlotRowDesktop(
    position: Int,
    info: DjPickInfo,
    change: DjSlotChange,
    accent: Color,
    onClick: (() -> Unit)?,
    onVeto: (() -> Unit)?,
    onArtist: (() -> Unit)? = null,
    compact: Boolean = false,
    badge: (@Composable () -> Unit)? = null,
) {
    val highlight = isHighlight(info)
    val provisional = position > 0
    val currentChange by rememberUpdatedState(change)
    val flash = remember { Animatable(0f) }
    LaunchedEffect(info.track.id) {
        if (currentChange == DjSlotChange.Replaced) {
            flash.snapTo(1f)
            flash.animateTo(0f, tween(900, easing = Motion.Standard))
        }
    }
    var hovered by remember { mutableStateOf(false) }
    val hover by animateFloatAsState(if (hovered) 1f else 0f, tween(160), label = "djSlotHover")
    val tint = if (highlight) accent else Color.White
    val artSize = if (compact) 58.dp else 64.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SlotShape)
            .drawBehind {
                val a = (if (highlight) 0.07f else 0.012f) + 0.035f * hover
                drawRect(tint.copy(alpha = a))
                val f = flash.value
                if (f > 0.001f) drawRect(accent.copy(alpha = 0.18f * f))
            }
            .border(1.dp, tint.copy(alpha = (if (highlight) 0.095f else 0.025f) + 0.06f * hover), SlotShape)
            .trackLink(onClick)
            .onPointerEvent(PointerEventType.Enter) { hovered = true }
            .onPointerEvent(PointerEventType.Exit) { hovered = false }
            .padding(if (compact) 10.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = DjQueueSlots.label(position),
                style = SlotNumberStyle,
                color = if (!provisional || highlight) accent else Color.White.copy(alpha = 0.42f),
                modifier = Modifier
                    .width(22.dp)
                    .graphicsLayer {
                        val f = flash.value
                        scaleX = 1f + 0.22f * f
                        scaleY = 1f + 0.22f * f
                    }
                    .clearAndSetSemantics { contentDescription = "Puesto ${position + 1}" + if (provisional) ", provisional" else "" },
            )
            AnimatedContent(
                targetState = info,
                contentKey = { it.track.id },
                transitionSpec = { slotTransform(currentChange, position, delay = 0) },
                modifier = Modifier.clipToBounds(),
                label = "djSlotArt",
            ) { shown ->
                LibraryArt(shown.track.artwork, Modifier.size(artSize))
            }
            AnimatedContent(
                targetState = info,
                contentKey = { it.track.id },
                transitionSpec = { slotTransform(currentChange, position, delay = 45) },
                modifier = Modifier.weight(1f).clipToBounds(),
                label = "djSlotText",
            ) { shown ->
                SlotText(shown, accent, onArtist.takeIf { shown.track.id == info.track.id }, announce = position == 0)
            }
            if (badge == null && onVeto != null) {
                SwapPick(info, onVeto, iconOnly = compact)
            }
        }
        if (badge != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { badge() }
                if (onVeto != null) SwapPick(info, onVeto)
            }
        }
    }
}

@Composable
private fun SwapPick(info: DjPickInfo, onVeto: () -> Unit, iconOnly: Boolean = false) {
    val label = "Cambiar ${info.track.title} por otra"
    Row(
        Modifier.clip(CircleShape)
            .background(Color.White.copy(alpha = 0.07f))
            .trackLink(onVeto, label)
            .padding(horizontal = 10.dp, vertical = if (iconOnly) 10.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(MobileIcons.refresh, if (iconOnly) label else null, tint = Color.White.copy(alpha = 0.76f),
            modifier = Modifier.size(if (iconOnly) 16.dp else 13.dp))
        if (!iconOnly) Text("Otra", style = SlotSwapStyle, color = Color.White.copy(alpha = 0.82f))
    }
}

@Composable
private fun SlotText(info: DjPickInfo, accent: Color, onArtist: (() -> Unit)?, announce: Boolean) {
    val track = info.track
    val highlight = isHighlight(info)
    val bridge = info.isBridge || info.kind == Kind.BRIDGE
    val kindLabel = when {
        bridge -> "Puente"
        info.kind == Kind.NEW -> "Descubrimiento"
        info.kind == Kind.DEEP -> "De tus artistas"
        else -> "Clásico tuyo"
    }
    val reason = info.reason.trim()
    val label = when {
        bridge && reason.startsWith("Puente ", ignoreCase = true) -> reason
        bridge && info.bridgeFrom != null && info.bridgeTo != null -> "Puente · ${info.bridgeFrom} → ${info.bridgeTo}"
        else -> kindLabel
    }
    val detail = reason.takeUnless { it.isBlank() || it.equals(label, ignoreCase = true) }
    val tint = if (highlight) accent else Color.White
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            track.title, style = OtoType.rowTitle, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
        )
        if (track.artist.isNotBlank()) {
            Text(track.artist, modifier = Modifier.trackLink(onArtist), style = OtoType.rowSub, color = Color.White.copy(alpha = 0.65f))
        }
        Text(label, style = SlotKindStyle, color = tint.copy(alpha = if (highlight) 1f else 0.72f))
        if (detail != null) Text(detail, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.56f))
    }
}

/** Entre la 01 y las demás: lo que viene después de la siguiente aún puede cambiar. */
@Composable
internal fun DjLaterCaptionDesktop(modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Después · pueden cambiar", style = SlotCaptionStyle, color = Color.White.copy(alpha = 0.46f), maxLines = 1)
        Box(Modifier.weight(1f).height(1.dp).background(Color.White.copy(alpha = 0.08f)))
    }
}

private fun isHighlight(info: DjPickInfo) = info.isBridge || info.kind == Kind.BRIDGE || info.kind == Kind.NEW

private val SlotShape = RoundedCornerShape(14.dp)
private val SlotNumberStyle = OtoType.label.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, letterSpacing = 0.sp)
private val SlotKindStyle = OtoType.label.copy(fontSize = 10.sp)
private val SlotSwapStyle = OtoType.label.copy(fontSize = 11.sp)
private val SlotCaptionStyle = OtoType.label.copy(fontSize = 10.5.sp, letterSpacing = 0.4.sp)
