package io.github.iaguito22.oto.desktop.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import kotlin.math.ceil
import kotlin.math.abs

private const val BACKDROP_DIM = 120
// Misma suavidad visual que 3 pasadas de box blur (r=9,9,10) sobre 240x240 (sigma ~9.8px -> 4.9px en 120x120),
// ejecutado en Skia C++ SIMD sin copias AWT BufferedImage.
private const val BACKDROP_SIGMA = 5.0f
private val BACKDROP_VEIL = Brush.verticalGradient(0f to Color(0x8C080808), .55f to Color(0x6B080808), 1f to Color(0xCC080808))

/**
 * Mismo desenfoque y ajuste de color que el fondo del móvil, horneados una sola vez en Skia nativo (120×120)
 * para evitar aplicar un shader `ColorMatrix` a pantalla completa en cada fotograma.
 */
internal suspend fun blurredBackdrop(
    image: ImageBitmap,
    saturation: Float = 1.4f,
    brightness: Float = 1f,
): ImageBitmap = withContext(Dispatchers.Default) {
    val srcSkia = SkiaImage.makeFromBitmap(image.asSkiaBitmap())
    try {
        Surface.makeRasterN32Premul(BACKDROP_DIM, BACKDROP_DIM).use { surface ->
            val dst = SkiaRect.makeWH(BACKDROP_DIM.toFloat(), BACKDROP_DIM.toFloat())
            val src = SkiaRect.makeWH(srcSkia.width.toFloat(), srcSkia.height.toFloat())
            SkiaPaint().use { paint ->
                ImageFilter.makeBlur(BACKDROP_SIGMA, BACKDROP_SIGMA, FilterTileMode.CLAMP).use { blur ->
                    paint.imageFilter = blur
                    val cf = if (saturation != 1f || brightness != 1f) {
                        val cm = ColorMatrix().apply {
                            setToSaturation(saturation)
                            if (brightness != 1f) {
                                timesAssign(ColorMatrix(floatArrayOf(
                                    brightness, 0f, 0f, 0f, 0f,
                                    0f, brightness, 0f, 0f, 0f,
                                    0f, 0f, brightness, 0f, 0f,
                                    0f, 0f, 0f, 1f, 0f,
                                )))
                            }
                        }
                        org.jetbrains.skia.ColorFilter.makeMatrix(org.jetbrains.skia.ColorMatrix(*cm.values))
                    } else null
                    try {
                        if (cf != null) paint.colorFilter = cf
                        surface.canvas.drawImageRect(srcSkia, src, dst, SamplingMode.LINEAR, paint, true)
                    } finally {
                        cf?.close()
                    }
                }
            }
            surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
        }
    } finally {
        srcSkia.close()
    }
}

@Composable
internal fun PlayerBackdrop(image: ImageBitmap, opacity: Float = 1f, extended: Boolean = false) {
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = opacity.coerceIn(0f, 1f) }) {
        Crossfade(image, animationSpec = tween(800), label = "backdrop") { bmp ->
            if (extended) BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val copies = ceil((maxWidth / maxHeight) / 2f).toInt()
                for (index in -copies..copies) {
                    Image(
                        bmp, null,
                        Modifier.offset(x = maxHeight * index).size(maxHeight)
                            .graphicsLayer { scaleX = if (abs(index) % 2 == 1) -1f else 1f },
                        contentScale = ContentScale.FillBounds,
                    )
                }
            } else Image(
                bmp, null,
                Modifier.fillMaxSize().graphicsLayer { scaleX = 1.35f; scaleY = 1.35f },
                contentScale = ContentScale.Crop,
            )
        }
        Box(Modifier.fillMaxSize().background(BACKDROP_VEIL))
    }
}
