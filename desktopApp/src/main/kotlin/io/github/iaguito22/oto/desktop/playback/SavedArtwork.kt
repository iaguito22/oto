package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.desktop.ui.artworkKey
import io.github.iaguito22.oto.desktop.ui.artworkScaledSize
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Las carátulas de lo descargado, en disco, para verlas sin conexión. El nombre del archivo sale de la dirección de la
 * carátula, así que no hace falta índice y las canciones de un mismo disco comparten la suya.
 */
class SavedArtwork(private val dir: File, private val fetch: suspend (String) -> ByteArray?) {
    /** Las que YouTube no tiene: no se vuelven a pedir hasta el próximo arranque. */
    private val missing = ConcurrentHashMap.newKeySet<String>()
    private val keepMutex = Mutex()
    /** Nombres de la última pasada: con miles de descargas, [keep] no vuelve a calcularlos por cada canción que acaba. */
    private var names = emptyMap<String, String>()

    fun file(url: String): File? = File(dir, name(url)).takeIf { it.isFile }

    /** Deja en disco justo las de [urls]: borra las que sobran y pide las que faltan. `false` si se quedó a medias por falta de red. */
    suspend fun keep(urls: Collection<String>): Boolean = keepMutex.withLock {
        val known = names
        names = urls.associateWith { known[it] ?: name(it) }
        val wanted = urls.associateBy(names::getValue)
        val have = dir.list().orEmpty().toSet()
        (have - wanted.keys).forEach { File(dir, it).delete() }
        for ((name, url) in wanted) {
            if (name in have || name in missing) continue
            val bytes = try { fetch(url) } catch (_: IOException) { return@withLock false }
            try {
                save(name, shrink(bytes ?: throw IllegalStateException("no existe")))
            } catch (e: Exception) {
                Timber.w(e, "No se pudo guardar una carátula: %s", e.message ?: e.javaClass.simpleName)
                missing += name
            }
        }
        true
    }

    fun clear() {
        dir.deleteRecursively()
        missing.clear()
    }

    /** Entera o nada: un corte a medias no puede dejar una imagen rota. */
    private fun save(name: String, bytes: ByteArray) {
        dir.mkdirs()
        val part = File(dir, "$name.part")
        val target = File(dir, name)
        try {
            part.writeBytes(bytes)
            try {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            part.delete()
        }
    }

    private fun shrink(bytes: ByteArray): ByteArray = Image.makeFromEncoded(bytes).use { image ->
        val (w, h) = artworkScaledSize(image.width, image.height, SIDE) ?: return bytes
        Surface.makeRasterN32Premul(w, h).use { surface ->
            surface.canvas.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()),
                FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true)
            surface.makeImageSnapshot().use { small -> small.encodeToData(EncodedImageFormat.JPEG, QUALITY)?.use { it.bytes } } ?: bytes
        }
    }

    private fun name(url: String): String =
        MessageDigest.getInstance("SHA-1").digest(artworkKey(url).toByteArray()).joinToString("") { "%02x".format(it) } + ".jpg"

    companion object {
        /** Lado corto: el tamaño más grande que pide el reproductor. */
        const val SIDE = 544
        private const val QUALITY = 85
    }
}
