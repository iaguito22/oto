package io.github.iaguito22.oto.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.delay

/** Solo «Una ventana» las enseña: en el mini y en las ventanas pequeñas taparían los propios botones. */
internal val LocalButtonTips = staticCompositionLocalOf { false }

/** «Letra (Ctrl+L)» → «Letra» y «Ctrl+L». Sin atajo, el segundo es null. */
internal fun splitTip(label: String): Pair<String, String?> {
    val open = label.lastIndexOf(" (")
    return if (open > 0 && label.endsWith(")")) label.substring(0, open) to label.substring(open + 2, label.length - 1) else label to null
}

/** Dónde va una etiqueta: encima del botón y centrada; debajo si arriba no cabe. [beside]: a su derecha. Nunca se sale. */
internal fun tipPosition(anchor: IntRect, window: IntSize, tip: IntSize, gap: Int, margin: Int, beside: Boolean = false): IntOffset {
    fun fit(value: Int, size: Int, room: Int) = value.coerceAtMost(room - size - margin).coerceAtLeast(margin)
    if (beside) return IntOffset(fit(anchor.right + gap, tip.width, window.width), fit(anchor.center.y - tip.height / 2, tip.height, window.height))
    val above = anchor.top - gap - tip.height
    return IntOffset(fit(anchor.center.x - tip.width / 2, tip.width, window.width), if (above >= margin) above else anchor.bottom + gap)
}

/** Hasta cuándo la siguiente etiqueta sale al momento: al ir de un botón al de al lado no se vuelve a esperar. */
private object TipWarmth { var until = 0L }

/** El botón que enseña su etiqueta: solo hay un ratón, así que nunca hay dos a la vez. */
private var tipOwner by mutableStateOf<Any?>(null)

/**
 * El nombre de un botón de solo icono, y su atajo, al dejar el ratón encima. Va dentro del botón: se coloca respecto a
 * él. Pulsar la quita hasta que el ratón salga y vuelva.
 */
@Composable
internal fun ButtonTip(label: String, hovered: Boolean, pressed: Boolean = false, beside: Boolean = false) {
    if (!LocalButtonTips.current) return
    val me = remember { Any() }
    var dismissed by remember { mutableStateOf(false) }
    DisposableEffect(me) { onDispose { if (tipOwner === me) tipOwner = null } }
    LaunchedEffect(hovered, pressed) {
        if (pressed) dismissed = true
        if (!hovered) dismissed = false
        if (hovered && !dismissed) {
            delay(if (System.nanoTime() < TipWarmth.until) 70 else 480)
            tipOwner = me
        } else if (tipOwner === me) {
            TipWarmth.until = System.nanoTime() + 350_000_000L
            tipOwner = null
        }
    }
    val shown by remember { derivedStateOf { tipOwner === me } }
    if (shown) TipPopup(label, beside)
}

@Composable
private fun TipPopup(label: String, beside: Boolean) {
    val density = LocalDensity.current
    val place = remember(density, beside) {
        with(density) {
            val gap = 7.dp.roundToPx(); val margin = 8.dp.roundToPx()
            object : PopupPositionProvider {
                override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
                    tipPosition(anchorBounds, windowSize, popupContentSize, gap, margin, beside)
            }
        }
    }
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, spring(.72f, 700f)) }
    Popup(place) {
        val (name, keys) = remember(label) { splitTip(label) }
        Row(
            Modifier.graphicsLayer {
                val p = enter.value
                alpha = p.coerceIn(0f, 1f); scaleX = .92f + .08f * p; scaleY = scaleX
            }.tipSurface().widthIn(max = 280.dp).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(name, Modifier.weight(1f, fill = false), style = OtoType.rowSub.copy(fontSize = 12.5.sp), color = Color.White.copy(.94f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (keys != null) Text(keys, style = OtoType.rowSub.copy(fontSize = 11.5.sp), color = Color.White.copy(.55f), maxLines = 1, softWrap = false)
        }
    }
}

private val TipShape = RoundedCornerShape(9.dp)

internal fun Modifier.tipSurface() = clip(TipShape).background(Color(0xF7232326)).border(1.dp, Color.White.copy(.10f), TipShape)
