package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

/**
 * Hasta dónde se desplaza una lista para enseñar lo enfocado, dejando libres [top] y [bottom] (px): lo que tapan el
 * reproductor o una barra fija. Las listas pequeñas (diálogos, menús) no llegan debajo de ellos y van como siempre.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class InsetScroll(private val base: BringIntoViewSpec, private val top: Float, private val bottom: Float, private val active: () -> Boolean) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        if (!active() || containerSize < 3 * (top + bottom)) return base.calculateScrollDistance(offset, size, containerSize)
        return base.calculateScrollDistance(offset - top, size, containerSize - top - bottom)
    }
}

/** Con el teclado, la fila enfocada queda por encima del reproductor de «Una ventana». Con el ratón no se mueve nada. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberInsetScroll(base: BringIntoViewSpec, top: Dp, bottom: Dp, active: () -> Boolean): BringIntoViewSpec {
    val density = LocalDensity.current
    return remember(base, density, top, bottom) { with(density) { InsetScroll(base, top.toPx(), bottom.toPx(), active) } }
}
