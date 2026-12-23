package io.github.iaguito22.oto.ui.menu

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space

/** El DJ en Tu música, junto a Me gusta: un disco que gira mientras pincha. */
@Composable
fun DjCard(
    spinning: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = if (spinning) "Pinchando" else "Mezcla para ti",
    onLongClick: (() -> Unit)? = null,
) {
    ShelfCard("DJ", subtitle, onClick, onLongClick, modifier) { DjArt(140.dp, spinning) }
}

/** Una tarjeta de la fila de arriba: la portada, el nombre y qué es. */
@Composable
internal fun ShelfCard(title: String, sub: String, onClick: () -> Unit, onLongClick: (() -> Unit)?, modifier: Modifier = Modifier, art: @Composable () -> Unit) {
    val c = Oto.colors
    Column(
        modifier
            .width(140.dp + Space.md)
            .clip(RoundedCornerShape(Radius.lg))
            .combinedClickable(remember { MutableInteractionSource() }, ripple(color = c.text), onLongClick = onLongClick, onClick = onClick)
            .padding(Space.xs + 2.dp),
    ) {
        art()
        Spacer(Modifier.height(Space.sm))
        Text(title, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, style = OtoType.rowSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Un vinilo sobre el color de la app. Los surcos y el brillo no se mueven (en un disco de verdad tampoco); lo que
 * delata el giro es la marca de la galleta (capa rotada por GPU sin repintar surcos ni degradados en cada fotograma).
 */
@Composable
fun DjArt(size: Dp, spinning: Boolean) {
    val c = Oto.colors
    val active = spinning && LocalPlaying.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val angle = remember { mutableFloatStateOf(-35f) }
    LaunchedEffect(active, lifecycle) {
        if (!active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var last = withFrameNanos { it }
            while (true) {
                // Giro lento del vinilo: ~30 fps se ve igual de suave y evita pintar a 90-120 Hz en reposo. En los
                // mismos tics que las barras de la que suena, para que no pidan cada uno su fotograma.
                withSlowFrameNanos { now ->
                    angle.floatValue = (angle.floatValue + (now - last) / 1e9f * 360f / SECONDS_PER_TURN) % 360f
                    last = now
                }
            }
        }
    }
    val shape = remember(size) { RoundedCornerShape(if (size < 64.dp) Radius.sm else Radius.md) }
    val accent = c.accent
    // Fondo discreto, como el de una lista sin carátula: el color lo pone solo la galleta.
    val tile = c.field
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .drawWithCache {
                val r = this.size.minDimension * 0.39f
                val center = Offset(this.size.width / 2, this.size.height / 2)
                val sheen = Brush.radialGradient(listOf(Color.White.copy(alpha = 0.10f), Color.Transparent), center, r)
                val grooveStroke = Stroke(width = r * 0.008f)
                val arcTopLeft = center - Offset(r, r)
                val arcSize = Size(r * 2, r * 2)
                val shadowColor = Color.Black.copy(alpha = 0.35f)
                val grooveColor = Color.White.copy(alpha = 0.05f)
                val holeColor = lerp(accent, c.base, 0.8f)
                onDrawBehind {
                    drawRect(tile)
                    drawCircle(shadowColor, r * 1.03f, center + Offset(0f, r * 0.04f))
                    drawCircle(Color(0xFF121212), r, center)
                    var g = 0.45f
                    while (g < 0.97f) {
                        drawCircle(grooveColor, r * g, center, style = grooveStroke)
                        g += 0.045f * (1.2f - g)
                    }
                    drawArc(sheen, -70f, 34f, useCenter = true, topLeft = arcTopLeft, size = arcSize)
                    drawArc(sheen, 110f, 34f, useCenter = true, topLeft = arcTopLeft, size = arcSize)
                    drawCircle(accent, r * 0.36f, center)
                    drawCircle(holeColor, r * 0.035f, center)
                }
            },
    ) {
        // Solo giran las dos marcas de la galleta: transformación GPU sin redibujar el vinilo.
        Box(
            Modifier
                .size(size)
                .graphicsLayer { rotationZ = angle.floatValue }
                .drawBehind {
                    val r = this.size.minDimension * 0.39f
                    val center = Offset(this.size.width / 2, this.size.height / 2)
                    drawCircle(c.onAccent.copy(alpha = 0.85f), r * 0.045f, center + Offset(r * 0.22f, 0f))
                    drawArc(
                        c.onAccent.copy(alpha = 0.35f), -40f, 80f, useCenter = false,
                        topLeft = center - Offset(r * 0.28f, r * 0.28f), size = Size(r * 0.56f, r * 0.56f),
                        style = Stroke(width = r * 0.02f),
                    )
                },
        )
    }
}

// Más despacio que un 33 de verdad: en pequeño, a esa velocidad marea.
private const val SECONDS_PER_TURN = 4f
