package io.github.iaguito22.oto.ui.isla

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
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
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.dj.DjPickInfo
import io.github.iaguito22.oto.dj.Kind
import io.github.iaguito22.oto.playback.DjQueueSlots
import io.github.iaguito22.oto.playback.DjSlotChange
import io.github.iaguito22.oto.ui.menu.Art
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space

/**
 * Qué le pasó a cada puesto de la cola del DJ desde la última vez que se pintó. [playing] se lee solo cuando cambia la
 * cola (sin suscribirse), para saber si fue un avance ordinario.
 */
@Composable
internal fun rememberDjSlotChanges(ids: List<String>, playing: () -> String?): List<DjSlotChange> {
    val last = remember { arrayOfNulls<List<String>>(1) }
    return remember(ids) {
        val previous = last[0]
        last[0] = ids
        if (previous == null) List(ids.size) { DjSlotChange.Same } else DjQueueSlots.changes(previous, ids, playing())
    }
}

/**
 * Un puesto de la cola del DJ. El número (01, 02…) es del puesto y no se mueve; la portada y el texto cambian con
 * dirección: al avanzar la cola suben desde abajo con un pequeño rebote; al sustituirse entran de lado, con más rebote
 * y un destello, para que se vea que el DJ cambió esa canción y no que la cola corrió.
 */
@Composable
internal fun DjSlotRow(
    position: Int,
    pick: DjPickInfo,
    title: String,
    artist: String,
    artwork: String?,
    change: DjSlotChange,
    onClick: () -> Unit,
    onSwap: () -> Unit,
    modifier: Modifier = Modifier,
    badge: (@Composable () -> Unit)? = null,
) {
    val c = Oto.colors
    val provisional = position > 0
    val highlight = pick.isBridge || pick.kind == Kind.NEW
    val currentChange by rememberUpdatedState(change)
    // Destello al sustituir: el fondo y el número se encienden y se apagan solos.
    val flash = remember { Animatable(0f) }
    LaunchedEffect(pick.track.id) {
        if (currentChange == DjSlotChange.Replaced) {
            flash.snapTo(1f)
            flash.animateTo(0f, tween(900, easing = Motion.Standard))
        }
    }
    val base = if (highlight) 0.065f else 0f
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Space.xs)
            .clip(SlotShape)
            .drawSlotBackground(c.accent, base) { flash.value }
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick)
            .padding(start = Space.sm, end = Space.md, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            DjQueueSlots.label(position),
            style = SlotNumberStyle,
            color = if (!provisional || highlight) c.accent else c.textFaint,
            modifier = Modifier
                .width(28.dp)
                .graphicsLayer {
                    val f = flash.value
                    scaleX = 1f + 0.22f * f
                    scaleY = 1f + 0.22f * f
                }
                .clearAndSetSemantics { contentDescription = "Puesto ${position + 1}" + if (provisional) ", provisional" else "" },
        )
        AnimatedContent(
            targetState = pick,
            contentKey = { it.track.id },
            transitionSpec = { slotTransform(currentChange, position, delay = 0) },
            modifier = Modifier.clipToBounds(),
            label = "djSlotArt",
        ) { shownPick ->
            Art(if (shownPick.track.id == pick.track.id) artwork else shownPick.track.artwork, 46.dp, Radius.sm)
        }
        Spacer(Modifier.width(Space.md))
        Column(Modifier.weight(1f)) {
            AnimatedContent(
                targetState = pick,
                contentKey = { it.track.id },
                transitionSpec = { slotTransform(currentChange, position, delay = 45) },
                modifier = Modifier.clipToBounds(),
                label = "djSlotText",
            ) { shownPick ->
                // Mientras sale la anterior, su texto es el de su propia canción, no el de la nueva.
                val same = shownPick.track.id == pick.track.id
                SlotText(
                    pick = shownPick,
                    title = if (same) title else shownPick.track.title,
                    artist = if (same) artist else shownPick.track.artist,
                    highlight = shownPick.isBridge || shownPick.kind == Kind.NEW,
                    announce = position == 0,
                )
            }
            if (badge != null) Box(Modifier.padding(top = 4.dp)) { badge() }
        }
        Spacer(Modifier.width(Space.sm))
        Row(
            Modifier
                .clip(CircleShape)
                .background(c.field)
                .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onSwap)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(painterResource(R.drawable.ic_refresh), contentDescription = "Cambiar por otra", modifier = Modifier.size(13.dp), tint = c.textMuted)
            Text("Otra", style = SlotSwapStyle, color = c.textMuted)
        }
    }
}

@Composable
private fun SlotText(pick: DjPickInfo, title: String, artist: String, highlight: Boolean, announce: Boolean) {
    val c = Oto.colors
    val category = remember(pick) { djSlotCategory(pick) }
    val reason = remember(pick, category) { djSlotReason(pick, category) }
    Column(Modifier.fillMaxWidth()) {
        Text(
            title, style = OtoType.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
        )
        if (artist.isNotEmpty()) {
            Text(artist, style = OtoType.rowSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (category.isNotEmpty() || reason.isNotEmpty()) {
            var expanded by remember(pick) { mutableStateOf(false) }
            Text(
                if (expanded) listOf(category, reason).filter { it.isNotBlank() }.joinToString(" · ")
                else category.ifBlank { "Por qué suena" } + if (reason.isNotEmpty()) " ›" else "",
                style = SlotReasonStyle,
                color = if (highlight) c.accent else c.textMuted,
                modifier = Modifier.animateContentSize().clickable(enabled = reason.isNotEmpty()) { expanded = !expanded }
                    .padding(vertical = 3.dp),
            )
        }
    }
}

/** Entre la 01 y las demás: lo que viene después de la siguiente aún puede cambiar. */
@Composable
internal fun DjLaterCaption(modifier: Modifier = Modifier) {
    val c = Oto.colors
    Row(
        modifier.fillMaxWidth().padding(start = Space.md, end = Space.md, top = Space.xs, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text("Después · pueden cambiar", style = SlotCaptionStyle, color = c.textFaint, maxLines = 1)
        HorizontalDivider(Modifier.weight(1f), color = c.line)
    }
}

private fun AnimatedContentTransitionScope<DjPickInfo>.slotTransform(change: DjSlotChange, position: Int, delay: Int): ContentTransform {
    // Un poco de escalonado por puesto: al avanzar, la cola se lee de arriba abajo.
    val stagger = position.coerceAtMost(6) * 30 + delay
    val transform = when (change) {
        is DjSlotChange.Shifted -> {
            val up = change.from > position
            (slideInVertically(spring(dampingRatio = 0.66f, stiffness = 320f)) { h -> if (up) h else -h } +
                fadeIn(tween(Motion.EFFECTS, delayMillis = stagger))) togetherWith
                (slideOutVertically(tween(Motion.EFFECTS, easing = Motion.EmphasizedAccelerate)) { h -> if (up) -h else h } +
                    fadeOut(tween(Motion.EFFECTS_FAST)))
        }
        DjSlotChange.Replaced ->
            (slideInHorizontally(spring(dampingRatio = 0.5f, stiffness = 300f)) { w -> w / 3 } +
                scaleIn(spring(dampingRatio = 0.5f, stiffness = 300f), initialScale = 0.88f) +
                fadeIn(tween(Motion.EFFECTS, delayMillis = 60 + delay))) togetherWith
                (slideOutHorizontally(tween(Motion.EFFECTS, easing = Motion.EmphasizedAccelerate)) { w -> -w / 4 } +
                    scaleOut(tween(Motion.EFFECTS), targetScale = 0.94f) + fadeOut(tween(Motion.EFFECTS_FAST)))
        else -> fadeIn(tween(Motion.EFFECTS, delayMillis = delay)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST))
    }
    return transform using SizeTransform(clip = false)
}

private fun djSlotCategory(pick: DjPickInfo): String = when {
    pick.isBridge || pick.kind == Kind.BRIDGE -> "Puente"
    pick.kind == Kind.FAMILIAR -> "Clásico"
    pick.kind == Kind.DEEP -> "De tus artistas"
    pick.kind == Kind.NEW -> "Descubrimiento"
    else -> ""
}

private fun djSlotReason(pick: DjPickInfo, category: String): String {
    val reason = pick.reason.trim()
    if (reason.isEmpty()) return ""
    if (reason.equals(category, ignoreCase = true)) return ""
    return reason
}

/** Fondo del puesto: el tono fijo de los destacados más el destello, leído al dibujar (no recompone). */
private fun Modifier.drawSlotBackground(accent: Color, base: Float, flash: () -> Float): Modifier = drawBehind {
    val a = base + 0.16f * flash()
    if (a > 0.001f) drawRect(accent.copy(alpha = a.coerceAtMost(1f)))
}

private val SlotShape = RoundedCornerShape(Radius.lg)
private val SlotNumberStyle = OtoType.label.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, letterSpacing = 0.sp)
private val SlotReasonStyle = OtoType.rowSub.copy(fontSize = 12.sp)
private val SlotSwapStyle = OtoType.label.copy(fontSize = 11.sp)
private val SlotCaptionStyle = OtoType.label.copy(fontSize = 10.5.sp, letterSpacing = 0.4.sp)
