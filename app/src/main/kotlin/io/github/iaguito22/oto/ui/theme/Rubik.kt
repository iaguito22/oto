package io.github.iaguito22.oto.ui.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import io.github.iaguito22.oto.R

// Rubik variable (la fuente del shell de Caelestia). El japonés cae en la Noto CJK del sistema.
private fun rubik(weight: Int) = Font(
    R.font.rubik,
    FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Rubik = FontFamily(rubik(400), rubik(500), rubik(600), rubik(700), rubik(800))
