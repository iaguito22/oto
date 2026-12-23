package io.github.iaguito22.oto.ui

import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import io.github.iaguito22.oto.ui.theme.OtoType
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.iaguito22.oto.dj.DjPickInfo
import io.github.iaguito22.oto.playback.DjQueueSlots
import io.github.iaguito22.oto.playback.DjSlotChange
import io.github.iaguito22.oto.ui.theme.Motion

/**
 * Qué le pasó a cada puesto de la cola del DJ desde la última vez que se pintó. [playing] se lee solo cuando cambia la
 * cola, para saber si fue un avance ordinario (la 01 pasó a sonar).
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

/** Cómo entra y sale la canción de un puesto de la cola del DJ, según lo que le pasó. */
internal fun AnimatedContentTransitionScope<DjPickInfo>.slotTransform(change: DjSlotChange, position: Int, delay: Int): ContentTransform {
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

/** El número del puesto: crece un momento ([flash]) al cambiar la canción. */
@Composable
internal fun SlotNumber(position: Int, provisional: Boolean, color: Color, width: Dp, flash: () -> Float) {
    Text(
        DjQueueSlots.label(position),
        style = SlotNumberStyle,
        color = color,
        modifier = Modifier
            .width(width)
            .graphicsLayer {
                val f = flash()
                scaleX = 1f + 0.22f * f
                scaleY = 1f + 0.22f * f
            }
            .clearAndSetSemantics { contentDescription = "Puesto ${position + 1}" + if (provisional) ", provisional" else "" },
    )
}

private val SlotNumberStyle = OtoType.label.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, letterSpacing = 0.sp)
internal val SlotSwapStyle = OtoType.label.copy(fontSize = 11.sp)
internal val SlotCaptionStyle = OtoType.label.copy(fontSize = 10.5.sp, letterSpacing = 0.4.sp)
