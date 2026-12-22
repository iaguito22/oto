package io.github.iaguito22.oto.desktop.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Iconos del dock que el juego de Material no trae con el mismo dibujo en todos sus estados. */
internal object DockIcons {
    private val ink = SolidColor(Color.White)

    private fun icon(name: String, viewport: Float, build: ImageVector.Builder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, viewport, viewport).apply(build).build()

    private fun ImageVector.Builder.fill(data: String) = addPath(PathParser().parsePathString(data).toNodes(), fill = ink)

    /** La letra cerrada: la misma silueta que `ic_lyrics` (relleno, letra abierta), pero en línea. */
    val lyrics: ImageVector by lazy {
        icon("letra", 960f) {
            addPath(PathParser().parsePathString("M600 120H160Q120 120 120 160V783L223 680H600").toNodes(),
                stroke = ink, strokeLineWidth = 76f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
            listOf(280f to 520f, 400f to 520f, 520f to 400f).forEach { (y, end) ->
                addPath(PathParser().parsePathString("M280 ${y}H${end - 40}").toNodes(), stroke = ink, strokeLineWidth = 76f, strokeLineCap = StrokeCap.Round)
            }
            fill("M760 640q-50 0-85-35t-35-85q0-50 35-85t85-35q11 0 21 2t19 5V80q0-17 11.500-28.500T840 40h80q17 0 28.500 11.500T960 80q0 17-11.500 28.500T920 120h-40v400q0 50-35 85t-85 35Z")
        }
    }

    // El altavoz de `VolumeUp`, partido en piezas: Material dibuja `VolumeDown` 2 px más a la derecha y saltaba al cruzarlo.
    private const val SPEAKER = "M3 10v4c0 .55.45 1 1 1h3l3.290 3.290c.63.63 1.710.18 1.710-.71V6.410c0-.89-1.080-1.340-1.710-.71L7 9H4c-.55 0-1 .45-1 1z"
    private const val NEAR = "M16.500 12c0-1.770-1.020-3.290-2.500-4.030v8.050c1.480-.73 2.500-2.250 2.500-4.020z"
    private const val FAR = "M14 4.450v.2c0 .38.25.71.6.85C17.180 6.530 19 9.060 19 12s-1.820 5.470-4.400 6.500c-.36.14-.6.47-.6.85v.2c0 .63.63 1.070 1.210.85C18.600 19.110 21 15.840 21 12s-2.400-7.110-5.790-8.400c-.58-.23-1.210.22-1.210.85z"

    val volumeLow: ImageVector by lazy { icon("volumen bajo", 24f) { fill(SPEAKER); fill(NEAR) } }
    val volumeHigh: ImageVector by lazy { icon("volumen alto", 24f) { fill(SPEAKER); fill(NEAR); fill(FAR) } }

    /** Tachado sin sonido, una onda hasta un tercio y dos de ahí en adelante; el altavoz no se mueve. */
    fun volume(level: Float): ImageVector = when {
        level <= 0f -> Icons.Rounded.VolumeOff
        level < 1f / 3 -> volumeLow
        else -> volumeHigh
    }
}
