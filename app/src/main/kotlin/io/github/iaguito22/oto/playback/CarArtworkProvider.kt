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
import android.graphics.Shader
import android.net.Uri
import android.os.ParcelFileDescriptor
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import io.github.iaguito22.oto.R
import kotlinx.coroutines.runBlocking

/** Android Auto necesita una URI local que pueda abrir desde su propio proceso. */
class CarArtworkProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/png"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Solo lectura")
        val ctx = context ?: throw FileNotFoundException("Sin contexto")
        val tile = CarTile.entries.firstOrNull { it.key == uri.lastPathSegment }
        val image = if (tile != null) {
            tile.render(ctx)
        } else {
            val url = images[uri.lastPathSegment] ?: throw FileNotFoundException("Carátula desconocida")
            runBlocking {
                val request = ImageRequest.Builder(ctx).data(url.resize(320)).size(320).allowHardware(false).build()
                ctx.imageLoader.execute(request).image?.toBitmap()
            } ?: CarTile.Track.render(ctx)
        }
        // Un archivo temporal independiente evita que dos peticiones simultáneas se sobrescriban.
        val file = File.createTempFile("oto-car-art-", ".png", ctx.cacheDir)
        try {
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally {
            file.delete()
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private val images = ConcurrentHashMap<String, String>()

        internal fun tileUri(context: Context, tile: CarTile): Uri = Uri.Builder()
            .scheme("content").authority("${context.packageName}.car-artwork").appendPath(tile.key).build()

        fun uri(context: Context, url: String): Uri {
            val id = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).toHexString()
            images[id] = url
            return Uri.Builder().scheme("content").authority("${context.packageName}.car-artwork").appendPath(id).build()
        }
    }
}

/** Carátulas locales con contraste propio, independientes del tema diurno o nocturno del coche. */
internal enum class CarTile(val key: String, val icon: Int, val hue: Float? = null) {
    Library("library", R.drawable.ic_library_music),
    Recent("recent", R.drawable.ic_history),
    Dj("dj", R.drawable.ic_graphic_eq, 186f),
    Mix("mix", R.drawable.ic_headphones, 186f),
    ShortMix("short", R.drawable.ic_timer, 32f),
    Club("club", R.drawable.ic_speaker, 267f),
    Genre("genre", R.drawable.ic_graphic_eq, 216f),
    Likes("likes", R.drawable.ic_favorite, 346f),
    Folder("folder", R.drawable.ic_folder, 202f),
    Track("track", R.drawable.ic_library_music, 186f),
    Playlist("list", R.drawable.ic_queue_music, 186f),
    Play("play", R.drawable.ic_play_arrow, 186f),
    Shuffle("shuffle", R.drawable.ic_shuffle, 232f);

    fun render(context: Context): Bitmap {
        val bitmap = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        // Las dos pestañas usan un icono transparente para que el anfitrión pueda teñirlo.
        if (hue != null) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, 250f, 320f,
                Color.HSVToColor(floatArrayOf(hue, .62f, .52f)),
                Color.HSVToColor(floatArrayOf(hue + 14f, .48f, .16f)), Shader.TileMode.CLAMP)
            canvas.drawPaint(paint)
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f
            paint.color = Color.argb(26, 255, 255, 255)
            for (radius in 110..170 step 20) canvas.drawCircle(160f, 160f, radius.toFloat(), paint)
        }
        val inset = if (hue == null) 0 else 76
        val drawable = context.getDrawable(icon)?.mutate() ?: throw FileNotFoundException("Icono no disponible")
        drawable.setTint(Color.WHITE)
        drawable.setBounds(inset, inset, 320 - inset, 320 - inset)
        drawable.draw(canvas)
        return bitmap
    }
}
