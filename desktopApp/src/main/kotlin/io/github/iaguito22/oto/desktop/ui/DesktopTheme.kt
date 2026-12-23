package io.github.iaguito22.oto.desktop.ui

import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FilterMipmap
import java.io.File
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import io.github.iaguito22.oto.OtoDirs
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** El acento de reserva mientras no hay una carátula disponible. */
val DefaultAccent = Color(0xFF8FD3DB)

/** El rojo suave del móvil para borrar y para los avisos de error. */
val Danger = Color(0xFFFF8A80)

/** Indica si el panel/ventana actual está realmente visible dibujando (pausa animaciones infinitas cuando está oculto/mini). */
internal val LocalWindowDrawing = compositionLocalOf { true }

/**
 * Tokens de color de Oto Desktop, los mismos roles que `OtoColors` en el móvil: fondo casi negro, blancos con alfa y
 * **un solo acento** que sale de la carátula que suena.
 */
@Immutable
data class DesktopColors(
    val bgSurface: Color = Color(0xFF121212),
    val bgCardHover: Color = Color(0x1AFFFFFF),
    val text: Color = Color.White,
    val textMuted: Color = Color(0x9EFFFFFF),
    val accent: Color = DefaultAccent,
    val onAccent: Color = Color(0xFF101010),
    val field: Color = Color(0x14FFFFFF),
    val border: Color = Color(0x17FFFFFF),
)

val LocalDesktopColors = staticCompositionLocalOf { DesktopColors() }

/**
 * La carátula da un único acento ([primary]); [secondary] y [tertiary] se quedan igual para que ninguna vista
 * reintroduzca un segundo color fijo. [deep] es el fondo neutro, no un color sacado de la portada.
 */
@Immutable
data class ArtworkPalette(
    val primary: Color = DefaultAccent,
    val secondary: Color = DefaultAccent,
    val tertiary: Color = DefaultAccent,
    val deep: Color = Color(0xFF0B0B0B),
)

/**
 * Cargador de carátulas en memoria + extractor de colores dominantes para el fondo degradado vivo
 * y el acento dinámico (sin depender de `androidx.palette` de Android).
 */
object ArtworkLoader {
    // «Tu música» y el panel izquierdo enseñan unas 100 miniaturas a la vez (cada mosaico son cuatro): con 48 se
    // expulsaban unas a otras y cada cambio de vista las volvía a bajar.
    private const val NORMAL_BYTES = 32L shl 20
    private const val NORMAL_ENTRIES = 400
    private const val DISK_BYTES = 64L shl 20
    private val cache = ArtworkCache<Pair<ImageBitmap, ArtworkPalette>>(NORMAL_BYTES, NORMAL_ENTRIES) {
        it.first.width.toLong()*it.first.height*4L
    }
    // Single-flight por clave exacta: las portadas distintas descargan en paralelo sin bloquearse entre sí,
    // y las peticiones simultáneas de la misma URL comparten una sola descarga y decodificación.
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Pair<ImageBitmap?, ArtworkPalette>>>()
    // OkHttp ligero en lugar de java.net.http.HttpClient (elimina SelectorManager + 6 HttpClient-Worker threads + buffers TLS duplicados).
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            // En disco: al volver a abrir Oto o a una vista, las carátulas salen sin esperar a la red.
            .cache(okhttp3.Cache(java.io.File(OtoDirs.cacheDir, "covers"), DISK_BYTES))
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                // La dirección de una carátula cambia con la imagen: vale 30 días aunque el servidor diga un día o nada.
                if (response.isSuccessful) response.newBuilder().removeHeader("Pragma").removeHeader("Expires").removeHeader("Vary").header("Cache-Control", "public, max-age=2592000").build() else response
            }
            .connectionPool(ConnectionPool(4, 30, TimeUnit.SECONDS))
            .build()
    }
    fun setRamSaver(enabled: Boolean) {
        if (enabled) cache.resize(3L shl 20, 32) else cache.resize(NORMAL_BYTES, NORMAL_ENTRIES)
    }

    /** Las de lo descargado están en disco (`SavedArtwork`): se ven sin conexión y no se vuelven a pedir. */
    @Volatile var saved: (String) -> File? = { null }

    /** El archivo de la carátula tal como lo da YouTube; `null` si no existe. Sin red lanza IOException. */
    fun download(url: String, size: Int = 544): ByteArray? = artworkCandidates(url, size).firstNotNullOfOrNull { candidate ->
        val req = Request.Builder().url(candidate).get().build()
        httpClient.newCall(req).execute().use { resp -> if (resp.isSuccessful) resp.body.bytes() else null }
    }

    /** Suelta todas las carátulas guardadas; las vistas abiertas conservan sus propias referencias. */
    fun clear() = cache.clear()

    internal fun cached(url:String?,size:Int):ImageBitmap? {
        if(url.isNullOrBlank())return null
        val target=artworkSize(size)
        return cache.get("$target:${artworkCandidates(url,target).first()}")?.first
    }

    suspend fun load(url: String?, size: Int = 544): Pair<ImageBitmap?, ArtworkPalette> {
        if (url.isNullOrBlank()) return null to ArtworkPalette()
        val targetSize = artworkSize(size)
        val candidates = artworkCandidates(url, targetSize)
        val key = "$targetSize:${candidates.first()}"
        cache.get(key)?.let { return it }
        val own = CompletableDeferred<Pair<ImageBitmap?, ArtworkPalette>>()
        while (true) {
            val existing = inFlight.putIfAbsent(key, own) ?: break
            try {
                return existing.await()
            } catch (e: CancellationException) {
                // Se fue quien la había pedido (un panel que se pliega o cambia de tamaño), no quien espera: se pide otra vez.
                currentCoroutineContext().ensureActive()
                cache.get(key)?.let { return it }
            }
        }
        val result = try {
            cache.get(key) ?: withContext(Dispatchers.IO) {
                try {
                    val bytes = saved(url)?.let { runCatching { it.readBytes() }.getOrNull() }
                        ?: download(url, targetSize) ?: return@withContext null to ArtworkPalette()
                    Image.makeFromEncoded(bytes).use { skiaImg ->
                        val pal = if (targetSize == 544) extractPaletteFromSkia(skiaImg) else ArtworkPalette()
                        val scaled = artworkScaledSize(skiaImg.width, skiaImg.height, targetSize)
                        val bmp = if (scaled != null) {
                            val (dstW, dstH) = scaled
                            org.jetbrains.skia.Surface.makeRasterN32Premul(dstW, dstH).use { surface ->
                                surface.canvas.drawImageRect(
                                    skiaImg,
                                    org.jetbrains.skia.Rect.makeWH(skiaImg.width.toFloat(), skiaImg.height.toFloat()),
                                    org.jetbrains.skia.Rect.makeWH(dstW.toFloat(), dstH.toFloat()),
                                    // La del disco es grande: reducirla mucho sin mipmap la deja dentada.
                                    if (dstW * 2 < skiaImg.width) FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR) else SamplingMode.LINEAR,
                                    null,
                                    true,
                                )
                                surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
                            }
                        } else {
                            skiaImg.toComposeImageBitmap()
                        }
                        (bmp to pal).also { cache.put(key, it) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null to ArtworkPalette()
                }
            }
        } catch (e: CancellationException) {
            inFlight.remove(key, own)
            own.cancel(e)
            throw e
        }
        inFlight.remove(key, own)
        own.complete(result)
        return result
    }

    internal fun extractPalette(bmp: ImageBitmap): ArtworkPalette {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return ArtworkPalette()
        return Image.makeFromBitmap(bmp.asSkiaBitmap()).use { extractPaletteFromSkia(it) }
    }

    private fun extractPaletteFromSkia(skiaImg: Image): ArtworkPalette {
        val sampleDim = 40
        val pixels = IntArray(sampleDim * sampleDim)
        Surface.makeRasterN32Premul(sampleDim, sampleDim).use { surface ->
            val src = SkiaRect.makeWH(skiaImg.width.toFloat(), skiaImg.height.toFloat())
            val dst = SkiaRect.makeWH(sampleDim.toFloat(), sampleDim.toFloat())
            surface.canvas.drawImageRect(skiaImg, src, dst, SamplingMode.LINEAR, null, true)
            surface.makeImageSnapshot().use { small ->
                small.toComposeImageBitmap().readPixels(pixels, 0, 0, sampleDim, sampleDim)
            }
        }

        // 12 cubetas de tono (cada una cubre 30 grados del círculo cromático)
        val numBins = 12
        val binWeight = FloatArray(numBins)
        val binR = LongArray(numBins)
        val binG = LongArray(numBins)
        val binB = LongArray(numBins)
        val binCount = IntArray(numBins)

        var sampleCount = 0
        var chromaticCount = 0
        var i = 0

        while (i < pixels.size) {
            val px = pixels[i++]
            if ((px ushr 24) < 128) continue
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val rf = r / 255f
            val gf = g / 255f
            val bf = b / 255f
            val mx = max(rf, max(gf, bf))
            val mn = min(rf, min(gf, bf))
            val delta = mx - mn
            val lum = (mx + mn) / 2f
            val sat = if (delta < 0.001f) 0f else delta / (1f - abs(2f * lum - 1f))

            sampleCount++

            // Buscamos colores vivos con presencia cromática (descartando blancos quemados o negros puros)
            if (lum in 0.12f..0.88f && sat > 0.18f && delta >= 0.10f) {
                chromaticCount++
                val hue = hueOf(rf, gf, bf, mx, delta)

                val bin = ((hue / 30f).toInt()).coerceIn(0, numBins - 1)
                // Ponderar por saturación y equilibrio de luminosidad
                val weight = sat * (1f - abs(lum - 0.5f) * 0.9f)
                binWeight[bin] += weight
                binR[bin] += r
                binG[bin] += g
                binB[bin] += b
                binCount[bin]++
            }
        }

        if (sampleCount == 0) return ArtworkPalette()

        // Ordenamos las cubetas por peso acumulado
        val sortedBins = (0 until numBins)
            .filter { binCount[it] > 3 }
            .sortedByDescending { binWeight[it] }

        fun binToColor(binIdx: Int, targetLightness: Float, targetSatFloor: Float): Color {
            val count = binCount[binIdx]
            val avgR = (binR[binIdx] / count).toInt()
            val avgG = (binG[binIdx] / count).toInt()
            val avgB = (binB[binIdx] / count).toInt()
            val rf = avgR / 255f
            val gf = avgG / 255f
            val bf = avgB / 255f
            val mx = max(rf, max(gf, bf))
            val mn = min(rf, min(gf, bf))
            val delta = mx - mn
            val hue = hueOf(rf, gf, bf, mx, delta)
            val curLum = (mx + mn) / 2f
            val curSat = if (delta < 0.001f) 0f else delta / (1f - abs(2f * curLum - 1f))
            val finalSat = curSat.coerceIn(targetSatFloor, 0.85f)
            return hslToColor(hue, finalSat, targetLightness)
        }

        // El color debe ocupar una parte visible de la portada. Los detalles de
        // color aislados en una imagen casi monocroma no determinan el acento.
        val primaryBin = sortedBins.firstOrNull()?.takeIf { chromaticCount >= sampleCount * 0.08f }
        // Como en el móvil: el acento tiene que leerse sobre el fondo oscuro, claro y con color si la portada lo tiene.
        val accent = if (primaryBin != null) {
            binToColor(primaryBin, targetLightness = 0.70f, targetSatFloor = 0.38f)
        } else {
            Color.White
        }
        return ArtworkPalette(primary = accent, secondary = accent, tertiary = accent, deep = Color(0xFF0B0B0B))
    }

    private fun hslToColor(h: Float, s: Float, l: Float): Color {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r, g, b) = when ((h / 60f).toInt() % 6) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Color(
            red = (r + m).coerceIn(0f, 1f),
            green = (g + m).coerceIn(0f, 1f),
            blue = (b + m).coerceIn(0f, 1f),
        )
    }
}

/** El tono (0–360) de un color, con su máximo y su diferencia ya calculados. */
private fun hueOf(r: Float, g: Float, b: Float, max: Float, delta: Float): Float = when {
    delta < 0.001f -> 0f
    max == r -> 60f * (((g - b) / delta) % 6f)
    max == g -> 60f * (((b - r) / delta) + 2f)
    else -> 60f * (((r - g) / delta) + 4f)
}.let { if (it < 0f) it + 360f else it }
