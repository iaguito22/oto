package io.github.iaguito22.oto.playback

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheSpan

/* Lo común al decodificar una canción de la caché: el análisis entero (`AndroidAudioAnalyzer`) y una ventana (`AndroidAudioSliceDecoder`). */

internal fun MediaFormat.getIntegerOrDefault(key: String, default: Int): Int =
    if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(default) else default

internal fun MediaExtractor.audioTrack(): Int? =
    (0 until trackCount).firstOrNull { getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }

/**
 * Mete un trozo del extractor en el códec. Null: no tiene hueco ahora. False: era el último, porque se acabó el archivo o
 * porque [isLast] dice que su instante ya basta.
 */
internal inline fun MediaCodec.feedFrom(extractor: MediaExtractor, isLast: (ptsUs: Long) -> Boolean): Boolean? {
    val index = dequeueInputBuffer(0L)
    if (index < 0) return null
    val size = extractor.readSampleData(getInputBuffer(index)!!, 0)
    if (size < 0) {
        queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        return false
    }
    val pts = extractor.sampleTime.coerceAtLeast(0L)
    val last = isLast(pts)
    queueInputBuffer(index, 0, size, pts, if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
    if (!last) extractor.advance()
    return !last
}

/** Lee de la caché, nunca de la red. */
@OptIn(UnstableApi::class)
internal abstract class CachedMediaDataSource(cache: Cache, private val cacheKey: String) : MediaDataSource() {
    private val source = CacheDataSource(cache, null, FileDataSource(), null, CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR, null)
    private var currentPos = -1L

    /** Cuántos de los [size] bytes pedidos en [position] están; 0 o menos, ninguno. */
    protected abstract fun available(position: Long, size: Int): Int

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0) return -1
        val toRead = available(position, size)
        if (toRead <= 0) return -1
        if (currentPos != position) {
            runCatching { source.close() }
            currentPos = -1L
            val spec = DataSpec.Builder().setUri(cacheKey).setKey(cacheKey).setPosition(position).setLength(C.LENGTH_UNSET.toLong()).build()
            if (runCatching { source.open(spec) }.getOrElse { return -1 } == 0L) return -1
            currentPos = position
        }
        val read = runCatching { source.read(buffer, offset, toRead) }.getOrElse { return -1 }
        if (read < 0) return -1
        currentPos += read
        return read
    }

    @Synchronized
    override fun close() {
        currentPos = -1L
        runCatching { source.close() }
    }
}

/** Lo que hay seguido desde el principio, hasta [readableLimit]. */
@OptIn(UnstableApi::class)
internal class PrefixMediaDataSource(
    cache: Cache,
    cacheKey: String,
    private val readableLimit: Long,
    private val sizeOrUnknown: Long,
) : CachedMediaDataSource(cache, cacheKey) {
    override fun getSize(): Long = sizeOrUnknown

    override fun available(position: Long, size: Int): Int = minOf(size.toLong(), readableLimit - position).coerceAtLeast(0L).toInt()
}

/** Trozos sueltos de una canción a medio bajar: solo se lee dentro de los que están. */
@OptIn(UnstableApi::class)
internal class SparseMediaDataSource(
    private val cache: Cache,
    private val cacheKey: String,
    private val totalLength: Long,
) : CachedMediaDataSource(cache, cacheKey) {
    private var lastSpan: CacheSpan? = null

    override fun getSize(): Long = totalLength

    override fun available(position: Long, size: Int): Int {
        if (position >= totalLength) return -1
        fun holds(s: CacheSpan) = s.isCached && position >= s.position && position < s.position + s.length
        val span = lastSpan?.takeIf(::holds)
            ?: cache.getCachedSpans(cacheKey).firstOrNull(::holds)?.also { lastSpan = it }
            ?: return -1
        return minOf(size.toLong(), totalLength - position, span.position + span.length - position).toInt()
    }
}
