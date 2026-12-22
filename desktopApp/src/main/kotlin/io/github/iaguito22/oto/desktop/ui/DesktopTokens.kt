package io.github.iaguito22.oto.desktop.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Rubik variable, la misma del móvil y del shell de Caelestia. */
private fun rubik(weight: FontWeight) = Font(
    resource = "fonts/rubik.ttf",
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val OtoFontFamily = FontFamily(
    rubik(FontWeight.Normal), rubik(FontWeight.Medium), rubik(FontWeight.SemiBold),
    rubik(FontWeight.Bold), rubik(FontWeight.ExtraBold),
)

/** La escala exacta de `OtoType` del móvil (v1.2.2). */
object OtoType {
    val body = TextStyle(fontFamily = OtoFontFamily, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 20.sp)
    val label = TextStyle(fontFamily = OtoFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.07.em)
    val rowTitle = TextStyle(fontFamily = OtoFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 19.sp)
    val rowSub = TextStyle(fontFamily = OtoFontFamily, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 17.sp)
    val section = TextStyle(fontFamily = OtoFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 23.sp, letterSpacing = (-0.3).sp)
    val title = TextStyle(fontFamily = OtoFontFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 27.sp, letterSpacing = (-0.4).sp)
    val display = TextStyle(fontFamily = OtoFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 34.sp, lineHeight = 38.sp, letterSpacing = (-1).sp)
    val lyric = TextStyle(fontFamily = OtoFontFamily, fontWeight = FontWeight.Bold, fontSize = 27.sp, lineHeight = 33.sp, letterSpacing = (-0.4).sp)
}

val OtoTypography = Typography().let { base ->
    Typography(
        displayLarge = base.displayLarge.copy(fontFamily = OtoFontFamily),
        displayMedium = base.displayMedium.copy(fontFamily = OtoFontFamily),
        displaySmall = base.displaySmall.copy(fontFamily = OtoFontFamily),
        headlineLarge = base.headlineLarge.copy(fontFamily = OtoFontFamily),
        headlineMedium = base.headlineMedium.copy(fontFamily = OtoFontFamily),
        headlineSmall = base.headlineSmall.copy(fontFamily = OtoFontFamily),
        titleLarge = base.titleLarge.copy(fontFamily = OtoFontFamily),
        titleMedium = base.titleMedium.copy(fontFamily = OtoFontFamily),
        titleSmall = base.titleSmall.copy(fontFamily = OtoFontFamily),
        bodyLarge = base.bodyLarge.copy(fontFamily = OtoFontFamily),
        bodyMedium = base.bodyMedium.copy(fontFamily = OtoFontFamily),
        bodySmall = base.bodySmall.copy(fontFamily = OtoFontFamily),
        labelLarge = base.labelLarge.copy(fontFamily = OtoFontFamily),
        labelMedium = base.labelMedium.copy(fontFamily = OtoFontFamily),
        labelSmall = base.labelSmall.copy(fontFamily = OtoFontFamily),
    )
}

// Radios, espacios y animaciones: los mismos que en el móvil (`core/composeUi`).
typealias Radius = io.github.iaguito22.oto.ui.theme.Radius
typealias Space = io.github.iaguito22.oto.ui.theme.Space
typealias Motion = io.github.iaguito22.oto.ui.theme.Motion
