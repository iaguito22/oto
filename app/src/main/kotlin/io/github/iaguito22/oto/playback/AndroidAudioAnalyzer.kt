package io.github.iaguito22.oto.playback

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.ContentMetadata
import io.github.iaguito22.oto.dj.AudioAnalysisCache
import io.github.iaguito22.oto.dj.AudioAnalyzer
import io.github.iaguito22.oto.dj.AudioMetrics
import io.github.iaguito22.oto.dj.LongAudio
import io.github.iaguito22.oto.dj.beat.BeatCancelHandle
import android.os.Process
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Analiza localmente audio ya cacheado o descargado usando `MediaExtractor` + `MediaCodec` (sin red) para obtener
 * BPM, fase de beat/downbeat, loudness RMS, rango dinámico, intro y drop antes incluso de que llegue la transición.
 */
@OptIn(UnstableApi::class)
class AndroidAudioAnalyzer(
    private val audioCache: Cache,
    private val downloads: Downloads,
    private val analysisCache: AudioAnalysisCache,
) {
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<AudioMetrics?>>()
    // Cuántos bytes había la última vez que se analizó cada una: solo se repite si ahora hay bastante más.
    private val triedBytes = ConcurrentHashMap<String, Long>()
    /**
     * Pool de 2 hilos con prioridad ligeramente inferior a la normal (nice +4): cede ante UI/RenderThread/audio
     * (nice < 0), pero permanece en el cpuset foreground para aprovechar los núcleos grandes en ARM big.LITTLE.
     * Dos hilos permiten solapar la decodificación `MediaCodec` + espectrograma de B mientras A corre `Beat This!`
     * (la inferencia ONNX sigue serializada en `NeuralBeats.lock`, sin subir RAM nativa ni contienda XNNPACK).
     */
    private val workerSeq = AtomicInteger(1)
    private val analyzeDispatcher = Executors.newFixedThreadPool(2) { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 4)
            r.run()
        }, "oto-analyze-${workerSeq.getAndIncrement()}").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    /**
     * Devuelve métricas cacheadas o analiza la pista desde caché/descargas locales. Si lo guardado salió solo del
     * principio (lo que había al precargar) o de la curva en vivo, se vuelve a analizar cuando hay más audio.
     */
    suspend fun analyzeIfCached(trackId: String, cacheKey: String): AudioMetrics? {
        repeat(2) {
            val existing = analysisCache.get(trackId)
            val needsUpgrade = existing != null && existing.analysisVersion < AudioMetrics.VERSION
            if (existing?.coversWholeSong == true && !needsUpgrade) return existing
            val own = CompletableDeferred<AudioMetrics?>()
            val running = inFlight.putIfAbsent(trackId, own)
            if (running != null) {
                // Esperar al análisis en curso (p. ej. parcial o cancelado) y re-comprobar si ahora hace falta el entero.
                running.await()
                return@repeat
            }
            var completed: AudioMetrics? = existing
            return try {
                withContext(analyzeDispatcher) {
                    val (sourceCache, key) = selectLocalSource(trackId, cacheKey) ?: return@withContext existing
                    val have = contiguousCachedPrefix(sourceCache, key)
                    val before = triedBytes[trackId]
                    val total = ContentMetadata.getContentLength(sourceCache.getContentMetadata(key))
                    // Máximo 1 análisis parcial al principio y el definitivo al completarse (evita 6–10 decodificaciones completas por tema).
                    // De una de horas basta el principio: no llega a estar entera.
                    val longHead = existing?.let { LongAudio.headBytes(total, it.durationMs) }
                    if (!shouldAnalyzePrefix(needsUpgrade, have, total, before, longHead)) return@withContext existing
                    val metrics = decodeAndAnalyze(trackId, sourceCache, key) ?: return@withContext existing
                    currentCoroutineContext().ensureActive()
                    triedBytes[trackId] = have
                    if (existing != null && existing.analyzedMs > metrics.analyzedMs && metrics.analysisVersion <= existing.analysisVersion) return@withContext existing
                    analysisCache.put(metrics)
                    analysisCache.save()
                    MixLog.i(
                        "análisis: $trackId ${metrics.analyzedMs / 1000}/${metrics.durationMs / 1000} s, " +
                            "BPM ${metrics.bpm?.let { "%.2f".format(it) } ?: "?"} (fiab. ${"%.2f".format(metrics.bpmConfidence)}), " +
                            "rejilla ${metrics.beatGrid.size}",
                    )
                    completed = metrics
                    metrics
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                Timber.d(t, "análisis local omitido para %s", trackId)
                null
            } finally {
                inFlight.remove(trackId, own)
                own.complete(completed)
            }
        }
        return analysisCache.get(trackId)
    }

    /**
     * Lo que hay seguido desde el principio de [trackId] en la caché de audio (con su clave o con el id) y su tamaño
     * total (-1 si aún no se sabe): para esperar a su principio antes de analizarlo.
     */
    fun cachedHead(trackId: String, cacheKey: String): Pair<Long, Long> {
        val key = if (cacheKey != trackId && contiguousCachedPrefix(audioCache, trackId) > contiguousCachedPrefix(audioCache, cacheKey)) trackId else cacheKey
        return contiguousCachedPrefix(audioCache, key) to ContentMetadata.getContentLength(audioCache.getContentMetadata(key))
    }

    private fun selectLocalSource(trackId: String, cacheKey: String): Pair<Cache, String>? {
        if (downloads.has(trackId)) return downloads.cache to trackId
        val prefix = contiguousCachedPrefix(audioCache, cacheKey)
        if (prefix >= MIN_ANALYZE_BYTES) return audioCache to cacheKey
        if (cacheKey != trackId) {
            val fallbackPrefix = contiguousCachedPrefix(audioCache, trackId)
            if (fallbackPrefix >= MIN_ANALYZE_BYTES) return audioCache to trackId
        }
        return null
    }

    @kotlin.OptIn(InternalCoroutinesApi::class)
    private suspend fun decodeAndAnalyze(trackId: String, cache: Cache, key: String): AudioMetrics? {
        val totalLen = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        val prefixLen = contiguousCachedPrefix(cache, key)
        if (prefixLen < MIN_ANALYZE_BYTES) return null
        val readableLimit = if (totalLen > 0) minOf(totalLen, prefixLen) else prefixLen

        val dataSource = PrefixMediaDataSource(cache, key, readableLimit, sizeOrUnknown = if (totalLen > 0) totalLen else -1L)
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(dataSource)
            val audioTrackIndex = extractor.audioTrack() ?: return null

            extractor.selectTrack(audioTrackIndex)
            val format = extractor.getTrackFormat(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var sampleRate = format.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 48_000)
            var channels = format.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }

            var session = AudioAnalyzer.Session(trackId, sampleRate, channels)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var pcmBytes = ByteArray(0)
            var floatScratch = FloatArray(0)
            var decodedFrames = 0L
            var maxFrames = sampleRate.toLong() * MAX_ANALYZE_SECONDS
            var eosIdleTries = 0

            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                var progressed = false
                while (!inputDone) {
                    val fed = codec.feedFrom(extractor) { pts -> pts >= MAX_ANALYZE_SECONDS * 1_000_000L } ?: break
                    progressed = true
                    inputDone = !fed
                }

                var outTimeout = if (progressed) 0L else TIMEOUT_US
                while (!outputDone) {
                    val outIdx = codec.dequeueOutputBuffer(info, outTimeout)
                    outTimeout = 0L
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = codec.outputFormat
                            val newRate = outFmt.getIntegerOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                            val newCh = outFmt.getIntegerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channels)
                            pcmEncoding = outFmt.getIntegerOrDefault(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                            if ((newRate != sampleRate || newCh != channels) && decodedFrames == 0L) {
                                sampleRate = newRate
                                channels = newCh
                                maxFrames = sampleRate.toLong() * MAX_ANALYZE_SECONDS
                                session = AudioAnalyzer.Session(trackId, sampleRate, channels)
                            } else {
                                sampleRate = newRate
                                channels = newCh
                                maxFrames = sampleRate.toLong() * MAX_ANALYZE_SECONDS
                            }
                        }
                        outIdx >= 0 -> {
                            eosIdleTries = 0
                            if (info.size > 0) {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null) {
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                        val fb = outBuf.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                                        val count = fb.remaining()
                                        if (floatScratch.size < count) floatScratch = FloatArray(count)
                                        fb.get(floatScratch, 0, count)
                                        session.feedSamples(floatScratch, count)
                                        decodedFrames += count / channels.coerceAtLeast(1)
                                    } else {
                                        if (pcmBytes.size < info.size) pcmBytes = ByteArray(info.size)
                                        outBuf.get(pcmBytes, 0, info.size)
                                        session.feedPcm16(pcmBytes, info.size)
                                        decodedFrames += info.size / (2 * channels.coerceAtLeast(1))
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || decodedFrames >= maxFrames) {
                                outputDone = true
                            }
                        }
                        else -> {
                            if (inputDone && outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                                if (++eosIdleTries >= MAX_EOS_IDLE_TRIES) outputDone = true
                            }
                            break
                        }
                    }
                }
            }

            if (decodedFrames < sampleRate * MIN_ANALYZE_SECONDS) return null
            val job = currentCoroutineContext()[Job]
            val cancelHandle = BeatCancelHandle()
            val cancelHook = job?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
                if (cause != null) cancelHandle.cancel()
            }
            val metrics = try {
                session.finish(
                    cancelled = { cancelHandle.isCancelled || job?.isCancelled == true },
                    cancelHandle = cancelHandle,
                )
            } finally {
                cancelHook?.dispose()
            }
            currentCoroutineContext().ensureActive()
            val expectedDurMs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                (format.getLong(MediaFormat.KEY_DURATION) / 1000L).coerceAtLeast(metrics.durationMs)
            } else {
                metrics.durationMs
            }
            return metrics.asPartOf(expectedDurMs)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { dataSource.close() }
        }
    }

    companion object {
        private const val MIN_ANALYZE_BYTES = 384L * 1024L
        private const val MIN_ANALYZE_SECONDS = 10L
        private const val MAX_ANALYZE_SECONDS = 720L
        private const val TIMEOUT_US = 5_000L
        private const val MAX_EOS_IDLE_TRIES = 400

        internal fun shouldAnalyzePrefix(needsUpgrade: Boolean, have: Long, total: Long, before: Long?, longHead: Long? = null): Boolean {
            if (needsUpgrade || before == null) return true
            if (longHead != null) return have >= longHead && before < longHead
            val whole = total > 0 && have >= total
            return whole && have > before
        }

        fun contiguousCachedPrefix(cache: Cache, key: String): Long {
            var pos = 0L
            for (span in cache.getCachedSpans(key)) {
                if (!span.isCached) continue
                if (span.position > pos) break
                val end = span.position + span.length
                if (end > pos) pos = end
            }
            return pos
        }
    }
}

private const val LONG_HEAD_VBR_MARGIN_MS = 30_000L

/** Bytes del principio de un audio largo con margen de cabecera/VBR (como el + 30_000L del PC). */
internal fun longAudioHeadLength(total: Long?, knownDurationMs: Long): Long? {
    val head = LongAudio.headBytes(total, knownDurationMs) ?: return null
    val known = total?.takeIf { it > 0L } ?: return head
    val ms = LongAudio.estimateMs(knownDurationMs, known, null)
    return maxOf(head, LongAudio.bytesFor(LongAudio.EDGE_MS + LONG_HEAD_VBR_MARGIN_MS, known, ms))
}
