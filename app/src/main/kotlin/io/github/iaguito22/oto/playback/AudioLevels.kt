package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.dj.DjAlign
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

internal class SinkTelemetry {
    @Volatile var lastSubmittedPtsUs = Long.MIN_VALUE
    @Volatile var clockUs = Long.MIN_VALUE
    @Volatile var rate = 0
    @Volatile var channels = 0
    @Volatile var encoding = 0

    /** Cuántos ms de PCM ya entregados al AudioTrack siguen en vuelo esperando salir. */
    fun pendingMs(): Long? {
        val pts = lastSubmittedPtsUs
        val clk = clockUs
        if (pts == Long.MIN_VALUE || clk == Long.MIN_VALUE) return null
        return (pts - clk) / 1000L
    }

    fun formatSummary(): String = "${rate}Hz/${channels}ch/enc=$encoding"

    fun configure(format: Format) {
        rate = format.sampleRate
        channels = format.channelCount
        encoding = format.pcmEncoding
    }

    fun flush() {
        lastSubmittedPtsUs = Long.MIN_VALUE
        clockUs = Long.MIN_VALUE
    }
}

/**
 * Cuánto pegan los graves de lo que suena ahora mismo, para que la gota lata con la música.
 *
 * Se mide en el AudioSink porque es el único sitio que sabe a la vez el tiempo de cada trozo de PCM y el
 * tiempo de lo que ya está saliendo por el altavoz: entre una cosa y otra hay medio segundo de búfer, y un
 * latido medio segundo antes del bombo se ve mal. Los dos tiempos van en la misma escala (la del renderer),
 * así que no importa que cambie la canción sin cortes.
 */
@OptIn(UnstableApi::class)
object AudioLevels {
    private const val SIZE = 1024 // potencia de 2; a 512 muestras por trozo son ~11 s a 48 kHz
    private const val CHUNK = 512
    const val CHUNK_FRAMES = CHUNK

    private val times = LongArray(SIZE)
    private val pulses = FloatArray(SIZE)
    @Volatile private var head = 0
    @Volatile private var clockNanos = 0L
    @Volatile private var running = false
    @Volatile private var lastUiReadNanos = 0L
    @Volatile var wantLiveChunks: Boolean = false
    @Volatile var tapEnabled: Boolean = false
        set(value) {
            field = value
            if (!value) synchronized(tapLock) { tapRing = null; tapTotalSamples = 0L; tapAnchorTrackUs = Long.MIN_VALUE }
        }
    @Volatile var onChunk: ((sampleRate: Int, bassRms: Float, fullRms: Float) -> Unit)? = null

    private const val TAP_CAP = 48_000 // 4 s a 12 kHz para medir desfase PCM exacto sin apenas memoria.
    private val tapLock = Any()
    // Asignación perezosa: 0 KB cuando no hay puente armado (antes 192 KB permanentes).
    private var tapRing: FloatArray? = null
    private var tapAnchorTrackUs = Long.MIN_VALUE
    private var tapTotalSamples = 0L
    @Volatile private var tapOffsetUs = 0L
    private val telemetry = SinkTelemetry()

    /** Cuántos ms de PCM ya entregados al AudioTrack del reproductor siguen en vuelo esperando salir. */
    fun pendingMs(): Long? = telemetry.pendingMs()

    fun formatSummary(): String = telemetry.formatSummary()

    /** Instantánea del tap PCM a 12 kHz de lo reproducido por `player`, devolviendo `(pcm12k, originTrackMs)`. */
    fun snapshotTap12k(): Pair<FloatArray, Long>? = synchronized(tapLock) {
        val ring = tapRing ?: return null
        if (tapAnchorTrackUs == Long.MIN_VALUE || tapTotalSamples <= 0L) return null
        val n = minOf(tapTotalSamples, TAP_CAP.toLong()).toInt()
        val dropped = tapTotalSamples - n
        val originMs = (tapAnchorTrackUs + dropped * 1_000_000L / DjAlign.SYNC_TAP_SAMPLE_RATE) / 1000L
        val out = FloatArray(n)
        val startIdx = ((tapTotalSamples - n) % TAP_CAP).toInt()
        val firstPart = minOf(n, TAP_CAP - startIdx)
        System.arraycopy(ring, startIdx, out, 0, firstPart)
        if (firstPart < n) {
            System.arraycopy(ring, 0, out, firstPart, n - firstPart)
        }
        out to originMs
    }

    /** Golpe de graves de lo que se oye en este instante: 0 en reposo, 1 en un bombo. 0 si no suena nada. */
    fun now(): Float {
        val nowNanos = System.nanoTime()
        lastUiReadNanos = nowNanos
        val clk = telemetry.clockUs
        if (!running || clk == Long.MIN_VALUE) return 0f
        val t = clk + (nowNanos - clockNanos) / 1000
        val h = head
        var i = h - 1
        val stop = maxOf(0, h - SIZE)
        while (i >= stop) {
            val k = i and (SIZE - 1)
            if (times[k] <= t) return if (t - times[k] < STALE_US) pulses[k] else 0f
            i--
        }
        return 0f
    }

    class Sink(delegate: AudioSink) : ForwardingAudioSink(delegate) {
        private var encoding = C.ENCODING_INVALID
        private var channels = 0
        private var rate = 0
        private var alpha = 0f
        private var lastPts = Long.MIN_VALUE

        // Dos pasa-bajos en cascada (12 dB/oct a 150 Hz): queda el bombo y el bajo, no la voz.
        private var lp1 = 0f
        private var lp2 = 0f
        private var sum = 0.0
        private var fullSum = 0.0
        private var frames = 0
        private var chunkStartUs = 0L
        private var average = 0f
        private var tapAcc = 0L
        private var tapWriteIdx = 0
        private var tapBucketSum = 0f
        private var tapBucketCount = 0
        private var expectedNextTrackUs = Long.MIN_VALUE

        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            encoding = inputFormat.pcmEncoding
            channels = inputFormat.channelCount
            rate = inputFormat.sampleRate
            telemetry.configure(inputFormat)
            alpha = if (rate > 0) (1 - exp(-2 * PI * CUTOFF_HZ / rate)).toFloat() else 0f
            super.configure(inputFormat, specifiedBufferSize, outputChannels)
        }

        override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
            tapOffsetUs = outputStreamOffsetUs
            super.setOutputStreamOffsetUs(outputStreamOffsetUs)
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            // Si el sink no se lo traga entero, el renderer vuelve a pasar el mismo búfer: se mide una sola vez.
            if (presentationTimeUs != lastPts) {
                lastPts = presentationTimeUs
                telemetry.lastSubmittedPtsUs = presentationTimeUs
                measure(buffer, presentationTimeUs)
            }
            return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }

        override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
            val position = super.getCurrentPositionUs(sourceEnded)
            if (position != AudioSink.CURRENT_POSITION_NOT_SET) {
                telemetry.clockUs = position
                clockNanos = System.nanoTime()
            }
            return position
        }

        override fun play() {
            super.play()
            running = true
        }

        override fun pause() {
            running = false
            super.pause()
        }

        // Tras un salto el sink sigue «en play» (no vuelve a llamar a play()): solo se olvida lo medido.
        override fun flush() {
            telemetry.flush()
            head = 0
            lastPts = Long.MIN_VALUE
            lp1 = 0f; lp2 = 0f; sum = 0.0; fullSum = 0.0; frames = 0
            synchronized(tapLock) {
                expectedNextTrackUs = Long.MIN_VALUE
                tapAnchorTrackUs = Long.MIN_VALUE
                tapTotalSamples = 0L
                tapAcc = 0L
                tapWriteIdx = 0
                tapBucketSum = 0f
                tapBucketCount = 0
            }
            super.flush()
        }

        override fun reset() {
            flush()
            super.reset()
        }

        private var pendingBass = FloatArray(16)
        private var pendingFull = FloatArray(16)
        private var pendingCount = 0

        private fun measure(buffer: ByteBuffer, ptsUs: Long) {
            val bytes = when (encoding) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_FLOAT -> 4
                else -> return
            }
            val ch = channels
            val r = rate
            if (ch <= 0 || r <= 0) return
            val chunkCb = if (wantLiveChunks) onChunk else null
            val needTap = tapEnabled
            val uiActive = chunkCb != null || (System.nanoTime() - lastUiReadNanos) <= 1_000_000_000L
            // Con la pantalla apagada y la canción ya analizada, no hace falta correr filtros ni tap PCM.
            if (!uiActive && !needTap) return
            val frameBytes = bytes * ch
            val count = buffer.remaining() / frameBytes
            if (count <= 0) return
            val b = if (buffer.order() == ByteOrder.nativeOrder()) buffer else buffer.duplicate().order(ByteOrder.nativeOrder())
            var pos = b.position()
            val invCh = 1f / ch
            pendingCount = 0

            // El camino sin tap no toma tapLock ni baja a 12 kHz (95 % de la reproducción).
            if (needTap) {
                val trackPtsUs = (ptsUs - tapOffsetUs).coerceAtLeast(0L)
                val tapStep = DjAlign.SYNC_TAP_SAMPLE_RATE.toLong()
                val rateLong = r.toLong()
                synchronized(tapLock) {
                    val ring = tapRing ?: FloatArray(TAP_CAP).also { tapRing = it }
                    if (expectedNextTrackUs == Long.MIN_VALUE || abs(trackPtsUs - expectedNextTrackUs) > 8_000L) {
                        tapAnchorTrackUs = trackPtsUs
                        tapTotalSamples = 0L
                        tapAcc = 0L
                        tapWriteIdx = 0
                        tapBucketSum = 0f
                        tapBucketCount = 0
                    }
                    for (f in 0 until count) {
                        val mono = monoAt(b, pos, bytes, ch, invCh)
                        pos += frameBytes
                        tapBucketSum += mono
                        tapBucketCount++
                        tapAcc += tapStep
                        if (tapAcc >= rateLong) {
                            tapAcc -= rateLong
                            ring[tapWriteIdx] = tapBucketSum / tapBucketCount
                            if (++tapWriteIdx == TAP_CAP) tapWriteIdx = 0
                            tapTotalSamples++
                            tapBucketSum = 0f
                            tapBucketCount = 0
                        }
                        if (uiActive) level(mono, ptsUs, f, r, chunkCb != null)
                    }
                    expectedNextTrackUs = trackPtsUs + (count * 1_000_000L / r)
                }
            } else {
                for (f in 0 until count) {
                    level(monoAt(b, pos, bytes, ch, invCh), ptsUs, f, r, chunkCb != null)
                    pos += frameBytes
                }
            }
            if (chunkCb != null && pendingCount > 0) {
                for (i in 0 until pendingCount) chunkCb(r, pendingBass[i], pendingFull[i])
            }
        }

        private fun monoAt(b: ByteBuffer, at: Int, bytes: Int, ch: Int, invCh: Float): Float {
            var mono = 0f
            if (bytes == 2) for (c in 0 until ch) mono += b.getShort(at + c * 2) * (1f / 32768f)
            else for (c in 0 until ch) mono += b.getFloat(at + c * 4)
            mono *= invCh
            return if (mono.isFinite()) mono else 0f
        }

        /** Suma una muestra al trozo en curso; al completarlo lo guarda y, si [report], lo deja pendiente de avisar. */
        private fun level(mono: Float, ptsUs: Long, f: Int, r: Int, report: Boolean) {
            if (frames == 0) chunkStartUs = ptsUs + f * 1_000_000L / r
            lp1 += alpha * (mono - lp1)
            lp2 += alpha * (lp1 - lp2)
            sum += lp2 * lp2
            fullSum += mono * mono
            if (++frames < CHUNK) return
            val bassRms = sqrt(sum / CHUNK).toFloat()
            push(bassRms)
            if (report) {
                if (pendingCount == pendingBass.size) {
                    pendingBass = pendingBass.copyOf(pendingCount * 2)
                    pendingFull = pendingFull.copyOf(pendingCount * 2)
                }
                pendingBass[pendingCount] = bassRms
                pendingFull[pendingCount] = sqrt(fullSum / CHUNK).toFloat()
                pendingCount++
            }
            sum = 0.0
            fullSum = 0.0
            frames = 0
        }

        /** Un golpe es un trozo bastante más fuerte que la media de los últimos ~2 s, no un trozo fuerte sin más. */
        private fun push(rms: Float) {
            average += (rms - average) * AVERAGE_RATE
            val ratio = if (average > 1e-4f) rms / average else 0f
            val t = ((ratio - 1.05f) / 1.1f).coerceIn(0f, 1f)
            val h = head
            val k = h and (SIZE - 1)
            times[k] = chunkStartUs
            pulses[k] = t * t * (3 - 2 * t)
            head = h + 1
        }
    }

    private const val CUTOFF_HZ = 150.0
    private const val AVERAGE_RATE = 0.006f // ~2 s con trozos de 10,7 ms
    private const val STALE_US = 60_000L
}
