package io.github.iaguito22.oto.desktop.ui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import io.github.iaguito22.oto.ui.theme.Rubik
import kotlin.math.roundToInt

/** El resaltado de cualquier fila (canción, lista, menú). Las tarjetas van a [Radius.lg], 16. */
val RowRadius = 14.dp
val RowShape = RoundedCornerShape(RowRadius)

/** La carátula dentro de una fila, concéntrica con su resaltado: a [margin] del borde, su radio es lo que queda. */
fun rowArtShape(margin: Dp) = RoundedCornerShape(RowRadius - margin)

/**
 * Para textos de **una línea** con nombres que escribe la gente: un emoji (o japonés) trae una fuente de reserva
 * más alta, la línea crece 2 px, la base baja otros 2 y esa tarjeta queda torcida respecto a las de al lado.
 * Con esto el alto y la línea base son los de un texto corriente del mismo estilo (`EmojiLineUiTest`).
 */
@Composable fun Modifier.steadyLine(style: TextStyle): Modifier {
    val measurer = rememberTextMeasurer(0)
    val density = LocalDensity.current
    // Se mide [style] tal cual, como lo usa `Text`: mezclado con el del tema no recorta la línea y sale 1 px más alto.
    // Sin caché común entre ventanas: son dos letras.
    val (height, baseline) = remember(style, density, measurer) {
        measurer.measure("Ag", style, maxLines = 1).let { it.size.height to it.firstBaseline.roundToInt() }
    }
    return layout { measurable, constraints ->
        val text = measurable.measure(constraints)
        val own = text[FirstBaseline]
        layout(text.width, height) { text.place(0, if (own == AlignmentLine.Unspecified) 0 else baseline - own) }
    }
}

val OtoTypography = Typography().let { base ->
    Typography(
        displayLarge = base.displayLarge.copy(fontFamily = Rubik),
        displayMedium = base.displayMedium.copy(fontFamily = Rubik),
        displaySmall = base.displaySmall.copy(fontFamily = Rubik),
        headlineLarge = base.headlineLarge.copy(fontFamily = Rubik),
        headlineMedium = base.headlineMedium.copy(fontFamily = Rubik),
        headlineSmall = base.headlineSmall.copy(fontFamily = Rubik),
        titleLarge = base.titleLarge.copy(fontFamily = Rubik),
        titleMedium = base.titleMedium.copy(fontFamily = Rubik),
        titleSmall = base.titleSmall.copy(fontFamily = Rubik),
        bodyLarge = base.bodyLarge.copy(fontFamily = Rubik),
        bodyMedium = base.bodyMedium.copy(fontFamily = Rubik),
        bodySmall = base.bodySmall.copy(fontFamily = Rubik),
        labelLarge = base.labelLarge.copy(fontFamily = Rubik),
        labelMedium = base.labelMedium.copy(fontFamily = Rubik),
        labelSmall = base.labelSmall.copy(fontFamily = Rubik),
    )
}

// Textos, radios, espacios y animaciones: los mismos que en el móvil (`core/composeUi`).
typealias OtoType = io.github.iaguito22.oto.ui.theme.OtoType
typealias Radius = io.github.iaguito22.oto.ui.theme.Radius
typealias Space = io.github.iaguito22.oto.ui.theme.Space
typealias Motion = io.github.iaguito22.oto.ui.theme.Motion
