package io.github.iaguito22.oto.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Rect
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import android.net.Uri
import android.os.ParcelFileDescriptor
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import io.github.iaguito22.oto.R
import kotlinx.coroutines.runBlocking

/**
 * Android Auto necesita una URI local que pueda abrir desde su propio proceso.
 *
 * La URI lleva dentro la dirección original (`?u=`), así sigue valiendo aunque Android cierre la app y el coche la pida
 * más tarde. Cada carátula se guarda una vez en disco (JPEG pequeño) y los iconos de las pestañas se dibujan una vez.
 */
class CarArtworkProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = if (uri.pathSegments.firstOrNull() == IMG) "image/jpeg" else "image/png"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Solo lectura")
        val ctx = context ?: throw FileNotFoundException("Sin contexto")
        val tile = CarTile.entries.firstOrNull { it.key == uri.lastPathSegment }
        val file = when {
            tile != null -> tileFile(ctx, tile)
            uri.pathSegments.firstOrNull() == IMG -> uri.getQueryParameters(URL_PARAM).let { urls ->
                coverFile(ctx, urls)
                    // Un mosaico al que le faltó alguna carátula: la primera que se pueda, o el icono de lista.
                    ?: if (urls.size == 4) urls.firstNotNullOfOrNull { coverFile(ctx, listOf(it)) } ?: tileFile(ctx, CarTile.Playlist)
                    else null
            } ?: tileFile(ctx, CarTile.Track)
            // URIs de versiones anteriores (sin la dirección dentro): mejor el icono genérico que un hueco.
            else -> tileFile(ctx, CarTile.Track)
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun tileFile(ctx: Context, tile: CarTile): File {
        val file = File(dir(ctx), "tile-${tile.key}-v$TILE_VERSION.png")
        if (!file.isFile) writeAtomically(file) { tile.render(ctx).compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun coverFile(ctx: Context, urls: List<String>): File? {
        if ((urls.size != 1 && urls.size != 4) || !urls.all(::allowed)) return null
        val file = File(dir(ctx), "${coverKey(urls)}.jpg")
        if (file.isFile) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        val bitmap = runCatching {
            runBlocking {
                val side = if (urls.size == 4) SIZE / 2 else SIZE
                val images = urls.map { url ->
                    async {
                        val request = ImageRequest.Builder(ctx).data(url.resize(side)).size(side).allowHardware(false).build()
                        ctx.imageLoader.execute(request).image?.toBitmap()
                    }
                }.awaitAll()
                if (images.size == 1) return@runBlocking images.first()
                // No guardar un mosaico incompleto si ha fallado la red.
                if (images.any { it == null }) return@runBlocking null
                Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888).also { result ->
                    val canvas = Canvas(result)
                    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                    images.forEachIndexed { index, image ->
                        val src = requireNotNull(image)
                        val edge = minOf(src.width, src.height)
                        val x = (src.width - edge) / 2
                        val y = (src.height - edge) / 2
                        val left = index % 2 * side
                        val top = index / 2 * side
                        canvas.drawBitmap(src, Rect(x, y, x + edge, y + edge),
                            Rect(left, top, left + side, top + side), paint)
                    }
                }
            }
        }.getOrNull() ?: return null
        writeAtomically(file) { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        trim(file.parentFile)
        return file
    }

    /** Un archivo temporal y luego renombrado: dos peticiones a la vez no se pisan ni leen uno a medias. */
    private fun writeAtomically(file: File, write: (java.io.OutputStream) -> Unit) {
        val tmp = File.createTempFile("art-", ".tmp", file.parentFile)
        try {
            tmp.outputStream().use(write)
            if (!tmp.renameTo(file) && !file.isFile) throw FileNotFoundException("No se pudo guardar ${file.name}")
        } finally {
            tmp.delete()
        }
    }

    /** Las carátulas menos usadas se borran cuando hay demasiadas (cada una ocupa unos 20 kB). */
    private fun trim(dir: File?) {
        val covers = dir?.listFiles { f -> f.name.endsWith(".jpg") } ?: return
        if (covers.size <= MAX_COVERS) return
        covers.sortedBy { it.lastModified() }.take(covers.size - MAX_COVERS * 3 / 4).forEach { it.delete() }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private const val IMG = "img"
        private const val URL_PARAM = "u"
        private const val SIZE = 320
        private const val JPEG_QUALITY = 88
        private const val MAX_COVERS = 600
        /** Subirlo cuando cambie el dibujo de las pestañas, para no servir las guardadas. */
        private const val TILE_VERSION = 2

        private fun dir(ctx: Context) = File(ctx.cacheDir, "car-art").apply { mkdirs() }

        private fun hash(url: String) = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).toHexString()

        /** Solo carátulas de internet: el proveedor es público y no debe abrir archivos ni otras URIs. */
        private fun allowed(url: String) = url.startsWith("https://") || url.startsWith("http://")

        private fun base(context: Context) = Uri.Builder().scheme("content").authority("${context.packageName}.car-artwork")

        private fun coverKey(urls: List<String>) =
            if (urls.size == 1) hash(urls.first()) else "mosaic-" + hash(urls.joinToString("") { hash(it) })

        internal fun playlistUri(context: Context, urls: List<String>): Uri {
            if (urls.size != 4 || !urls.all(::allowed)) return urls.firstOrNull(::allowed)?.let { uri(context, it) }
                ?: tileUri(context, CarTile.Playlist)
            val builder = base(context).appendPath(IMG).appendPath(coverKey(urls))
            urls.forEach { builder.appendQueryParameter(URL_PARAM, it) }
            return builder.build()
        }

        internal fun tileUri(context: Context, tile: CarTile): Uri = base(context).appendPath(tile.key).build()

        /** La carátula de [url] para el coche; si no es de internet, el icono de canción. */
        fun uri(context: Context, url: String): Uri {
            if (!allowed(url)) return tileUri(context, CarTile.Track)
            return base(context).appendPath(IMG).appendPath(hash(url)).appendQueryParameter(URL_PARAM, url).build()
        }

        /** La dirección original de una carátula del coche, para que lo que suene use la de siempre; null si no es suya. */
        fun originalUrl(context: Context, uri: Uri?): String? {
            if (uri == null || uri.authority != "${context.packageName}.car-artwork") return null
            return uri.getQueryParameter(URL_PARAM)
        }
    }
}

/** Carátulas locales con contraste propio, independientes del tema diurno o nocturno del coche. */
internal enum class CarTile(val key: String, val icon: Int, val hue: Float? = null) {
    Library("library", R.drawable.ic_library_music),
    Recent("recent", R.drawable.ic_history),
    DjTab("dj_tab", R.drawable.ic_graphic_eq),
    DownloadsTab("downloads_tab", R.drawable.ic_download_done),
    Mix("mix", R.drawable.ic_headphones, 192f),
    ShortMix("short", R.drawable.ic_timer, 28f),
    Genre("genre", R.drawable.ic_graphic_eq, 218f),
    Likes("likes", R.drawable.ic_favorite, 344f),
    Downloads("downloads", R.drawable.ic_download_done, 156f),
    Folder("folder", R.drawable.ic_folder, 206f),
    Track("track", R.drawable.ic_library_music, 196f),
    Playlist("list", R.drawable.ic_queue_music, 250f),
    Play("play", R.drawable.ic_play_arrow, 152f),
    Shuffle("shuffle", R.drawable.ic_shuffle, 272f);

    fun render(context: Context): Bitmap {
        val bitmap = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        // Las pestañas principales usan un icono transparente para que Android Auto lo tiña con el tema del coche.
        if (hue != null) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            // Fondo profundo con degradado diagonal elegante y alto contraste día/noche.
            paint.shader = LinearGradient(
                0f, 0f, 320f, 320f,
                intArrayOf(
                    Color.HSVToColor(floatArrayOf(hue, .66f, .44f)),
                    Color.HSVToColor(floatArrayOf((hue + 14f) % 360f, .58f, .24f)),
                    Color.HSVToColor(floatArrayOf((hue + 24f) % 360f, .52f, .13f)),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawPaint(paint)
            // Foco radial suave detrás del icono para dar profundidad visual.
            paint.shader = RadialGradient(
                148f, 136f, 195f,
                intArrayOf(
                    Color.HSVToColor(92, floatArrayOf(hue, .45f, .95f)),
                    Color.HSVToColor(0, floatArrayOf(hue, .45f, .95f)),
                ),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawPaint(paint)
            // Aros concéntricos muy sutiles + viñeta inferior.
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f
            paint.color = Color.argb(22, 255, 255, 255)
            canvas.drawCircle(160f, 160f, 108f, paint)
            canvas.drawCircle(160f, 160f, 146f, paint)
        }
        val inset = if (hue == null) 0 else 86
        if (hue != null) {
            val shadow = context.getDrawable(icon)?.constantState?.newDrawable()?.mutate()
            if (shadow != null) {
                shadow.setTint(Color.argb(80, 0, 0, 0))
                shadow.setBounds(inset, inset + 6, 320 - inset, 320 - inset + 6)
                shadow.draw(canvas)
            }
        }
        val drawable = context.getDrawable(icon)?.mutate() ?: throw FileNotFoundException("Icono no disponible")
        drawable.setTint(Color.WHITE)
        drawable.setBounds(inset, inset, 320 - inset, 320 - inset)
        drawable.draw(canvas)
        return bitmap
    }
}
