package io.github.iaguito22.oto.ui.theme

import androidx.compose.ui.graphics.ColorMatrix

/** Cambia la saturación y el brillo de una carátula. */
internal fun dimMatrix(saturation: Float, brightness: Float) = ColorMatrix().apply {
    setToSaturation(saturation)
    timesAssign(ColorMatrix(floatArrayOf(brightness, 0f, 0f, 0f, 0f, 0f, brightness, 0f, 0f, 0f, 0f, 0f, brightness, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
}
