package io.github.iaguito22.oto.dj.stems

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.CRC32

/**
 * Caché LRU en disco para ventanas de stems separados (`instrumental` Float32), común a Android y PC.
 *
 * - Almacena solo `instrumental` en Float32 IEEE-754 con cabecera y CRC32; al leer reconstruye
 *   `vocals = stereoPcm - instrumental`, garantizando conservación exacta `vocals + instrumental == mix`
 *   y salida bit a bit idéntica a la inferencia original (residuo 0).
 * - Escritura atómica vía archivo temporal + renombrado; cualquier entrada truncada o corrupta se
 *   descarta y elimina sin lanzar errores.
 * - Evicción LRU acotada a [maxBytes] usando la marca de tiempo de último acceso (`lastModified`).
 */
class StemDiskCache(
    val cacheDir: File,
    val maxBytes: Long = DEFAULT_DESKTOP_MAX_BYTES,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val ioLock = Any()

    /**
     * Recupera los stems de la caché para [cacheKey] y [modelVersion] reconstruyendo `vocals` a partir
     * de [stereoPcm]. Devuelve `null` si no existe, no coincide tamaño/sampleRate o está corrupto.
     */
    fun get(
        cacheKey: String,
        modelVersion: String,
        stereoPcm: FloatArray,
        sampleRate: Int,
    ): SeparatedStems? {
        if (maxBytes <= 0L || cacheKey.isBlank() || stereoPcm.isEmpty() || sampleRate <= 0) return null
        val file = entryFile(cacheKey, modelVersion, sampleRate)
        if (!file.isFile) return null
        val inst = synchronized(ioLock) { readAndValidate(file, stereoPcm.size, sampleRate) } ?: return null
        val vocals = FloatArray(stereoPcm.size) { i ->
            val v = stereoPcm[i] - inst[i]
            if (v.isFinite()) v else 0f
        }
        return SeparatedStems(vocals = vocals, instrumental = inst, sampleRate = sampleRate)
    }

    /**
     * Guarda [stems.instrumental] en disco de forma atómica y aplica la evicción LRU si se supera [maxBytes].
     * Devuelve `true` si la entrada quedó almacenada.
     */
    fun put(
        cacheKey: String,
        modelVersion: String,
        stems: SeparatedStems,
    ): Boolean {
        if (maxBytes <= 0L || cacheKey.isBlank() || stems.instrumental.isEmpty() || stems.sampleRate <= 0) return false
        val payloadBytes = stems.instrumental.size.toLong() * 4L
        val totalEntryBytes = HEADER_BYTES + payloadBytes
        if (totalEntryBytes > maxBytes) return false

        return synchronized(ioLock) {
            if (!cacheDir.exists() && !cacheDir.mkdirs()) return@synchronized false
            val target = entryFile(cacheKey, modelVersion, stems.sampleRate)
            val tmp = File(cacheDir, "${target.name}.${Thread.currentThread().id}.${System.nanoTime()}.tmp")
            try {
                writeEntry(tmp, stems.instrumental, stems.sampleRate)
                moveAtomicOrReplace(tmp, target)
                target.setLastModified(clockMs())
                evictIfNeededLocked(keepFileName = target.name)
                true
            } catch (_: Throwable) {
                runCatching { tmp.delete() }
                false
            }
        }
    }

    /** Comprueba si existe una entrada en disco para la clave dada (sin leer su contenido). */
    fun contains(cacheKey: String, modelVersion: String, sampleRate: Int): Boolean {
        if (maxBytes <= 0L || cacheKey.isBlank() || sampleRate <= 0) return false
        return entryFile(cacheKey, modelVersion, sampleRate).isFile
    }

    /** Tamaño total actual en bytes de las entradas `.stem` almacenadas. */
    fun totalSizeBytes(): Long = synchronized(ioLock) {
        listStemFilesLocked().sumOf { it.length() }
    }

    /** Número actual de entradas `.stem` almacenadas. */
    fun entryCount(): Int = synchronized(ioLock) {
        listStemFilesLocked().size
    }

    /** Elimina todas las entradas y temporales de la caché de forma segura. */
    fun clear() {
        synchronized(ioLock) {
            cacheDir.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.endsWith(EXT) || f.name.endsWith(".tmp"))) {
                    runCatching { f.delete() }
                }
            }
        }
    }

    internal fun entryFile(cacheKey: String, modelVersion: String, sampleRate: Int): File {
        val hash = sha256Hex("$modelVersion|$sampleRate|$cacheKey").substring(0, 32)
        return File(cacheDir, "$hash$EXT")
    }

    private fun readAndValidate(file: File, expectedFloats: Int, expectedSampleRate: Int): FloatArray? {
        val expectedBytes = HEADER_BYTES + expectedFloats.toLong() * 4L
        if (!file.isFile || file.length() != expectedBytes) {
            runCatching { file.delete() }
            return null
        }
        val payloadArr = try {
            val headerArr = ByteArray(HEADER_BYTES)
            val data = ByteArray(expectedFloats * 4)
            var valid = false
            FileInputStream(file).use { fis ->
                if (readFully(fis, headerArr)) {
                    val hdr = ByteBuffer.wrap(headerArr).order(ByteOrder.LITTLE_ENDIAN)
                    val magic = hdr.int
                    val version = hdr.int
                    val sr = hdr.int
                    val count = hdr.int
                    val storedCrc = hdr.long
                    if (magic == MAGIC && version == FORMAT_VERSION && sr == expectedSampleRate && count == expectedFloats &&
                        readFully(fis, data)
                    ) {
                        val crc = CRC32().apply { update(data) }.value
                        valid = (crc == storedCrc)
                    }
                }
            }
            if (!valid) {
                runCatching { file.delete() }
                return null
            }
            data
        } catch (_: Throwable) {
            runCatching { file.delete() }
            return null
        }
        val floats = FloatArray(expectedFloats)
        ByteBuffer.wrap(payloadArr).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
        for (v in floats) {
            if (!v.isFinite()) {
                runCatching { file.delete() }
                return null
            }
        }
        file.setLastModified(clockMs())
        return floats
    }

    private fun writeEntry(file: File, instrumental: FloatArray, sampleRate: Int) {
        val payloadArr = ByteArray(instrumental.size * 4)
        ByteBuffer.wrap(payloadArr).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(instrumental)
        val crc = CRC32().apply { update(payloadArr) }.value
        val headerArr = ByteArray(HEADER_BYTES)
        ByteBuffer.wrap(headerArr).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(MAGIC)
            putInt(FORMAT_VERSION)
            putInt(sampleRate)
            putInt(instrumental.size)
            putLong(crc)
        }
        FileOutputStream(file).use { fos ->
            fos.write(headerArr)
            fos.write(payloadArr)
            fos.flush()
        }
    }

    private fun evictIfNeededLocked(keepFileName: String?) {
        val now = clockMs()
        // Limpiar temporales huérfanos de procesos interrumpidos (> 10 min).
        cacheDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".tmp") && now - f.lastModified() > ORPHAN_TMP_AGE_MS) {
                runCatching { f.delete() }
            }
        }
        val files = listStemFilesLocked()
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        val sorted = files.sortedWith(compareBy<File>({ it.lastModified() }, { it.name }))
        for (f in sorted) {
            if (total <= maxBytes) break
            if (keepFileName != null && f.name == keepFileName) continue
            val len = f.length()
            if (runCatching { f.delete() }.getOrDefault(false)) {
                total -= len
            }
        }
    }

    private fun listStemFilesLocked(): List<File> =
        cacheDir.listFiles()?.filter { it.isFile && it.name.endsWith(EXT) }.orEmpty()

    private fun moveAtomicOrReplace(src: File, dst: File) {
        try {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun readFully(fis: FileInputStream, dst: ByteArray): Boolean {
        var offset = 0
        while (offset < dst.size) {
            val n = fis.read(dst, offset, dst.size - offset)
            if (n < 0) return false
            offset += n
        }
        return true
    }

    companion object {
        private const val MAGIC = 0x3153544F // "OTS1"
        private const val FORMAT_VERSION = 1
        private const val HEADER_BYTES = 24
        private const val EXT = ".stem"
        private const val ORPHAN_TMP_AGE_MS = 10 * 60 * 1_000L

        /** Tope LRU por defecto en escritorio (256 MB ≈ ~30 ventanas largas de 20 s a 48 kHz). */
        const val DEFAULT_DESKTOP_MAX_BYTES = 256L * 1024L * 1024L

        /** Tope LRU por defecto en Android (128 MB ≈ ~15 ventanas largas de 20 s a 48 kHz). */
        const val DEFAULT_ANDROID_MAX_BYTES = 128L * 1024L * 1024L

        /** Clave canónica de ventana por canción (reutilizable entre distintas parejas de mezcla). */
        fun windowKey(trackId: String, windowStartMs: Long, windowEndMs: Long): String =
            "v1|track|$trackId|$windowStartMs|$windowEndMs"

        private fun sha256Hex(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                val v = b.toInt() and 0xFF
                sb.append(HEX[v ushr 4])
                sb.append(HEX[v and 0x0F])
            }
            return sb.toString()
        }

        private val HEX = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')
    }
}
