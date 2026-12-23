package io.github.iaguito22.oto.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

/** Rubik variable, la misma del móvil y del shell de Caelestia. */
private fun rubik(weight: FontWeight) = Font(
    resource = "fonts/rubik.ttf",
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val Rubik = FontFamily(
    rubik(FontWeight.Normal), rubik(FontWeight.Medium), rubik(FontWeight.SemiBold),
    rubik(FontWeight.Bold), rubik(FontWeight.ExtraBold),
)
