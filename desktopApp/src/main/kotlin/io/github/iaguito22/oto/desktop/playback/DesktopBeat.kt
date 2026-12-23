package io.github.iaguito22.oto.desktop.playback

import java.io.BufferedInputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** El mismo detector de graves que AudioLevels del móvil, colocado en la línea temporal del audio. */
internal object DesktopBeat {
    /**
     * [warmUp]: la media de graves arranca con lo que suena y no desde cero. Desde cero todo parecía un golpe durante los
     * primeros ~2,6 s de cada canción o salto y la carátula se quedaba hinchada (#8). El análisis guardado no lo usa: sus
     * valores no pueden cambiar.
     */
    class Detector(private val warmUp: Boolean, private val emit: (Float) -> Unit) {
        constructor(emit: (Float) -> Unit) : this(false, emit)

        private val alpha = (1 - exp(-2 * PI * 150 / 48000)).toFloat()
        private var lp1 = 0f
        private var lp2 = 0f
        private var sum = 0.0
        private var frames = 0
        private var average = 0f
        private var chunks = 0

        fun sample(value: Float) {
            lp1 += alpha * (value - lp1)
            lp2 += alpha * (lp1 - lp2)
            sum += lp2 * lp2
            if (++frames == 512) {
                val rms = sqrt(sum / 512).toFloat()
                average += (rms - average) * (if (warmUp) max(.006f, 1f / ++chunks) else .006f)
                val ratio = if (average > 1e-4f) rms / average else 0f
                val t = ((ratio - 1.05f) / 1.1f).coerceIn(0f, 1f)
                emit(t * t * (3 - 2 * t))
                sum = 0.0
                frames = 0
            }
        }
    }

    /**
     * Golpes de lo que se escribe en la línea de audio, cada uno con el fotograma en que se oye. La línea lleva hasta
     * ~170 ms por delante de los altavoces: leer el último golpe escrito adelantaba la carátula. Escribe un solo hilo (el
     * del audio) y lee la interfaz.
     */
    class Live {
        private val pulses = FloatArray(SIZE)
        private val ends = LongArray(SIZE)
        @Volatile private var count = 0
        private var frame = 0L
        private var detector = newDetector()

        private fun newDetector() = Detector(warmUp = true) { pulse ->
            val i = count % SIZE
            pulses[i] = pulse
            ends[i] = frame
            count++
        }

        /** Una muestra mono que sonará en el fotograma [at] de la línea. Tras un hueco sin lectores la media empieza de nuevo. */
        fun sample(value: Float, at: Long) {
            if (at < frame || at > frame + GAP_FRAMES) detector = newDetector()
            frame = at + 1
            detector.sample(value)
        }

        /** El golpe más fuerte que se ha oído en los últimos [windowFrames] fotogramas hasta [at]. */
        fun peak(at: Long, windowFrames: Int): Float {
            var peak = 0f
            val last = count
            for (n in maxOf(0, last - SIZE + 1) until last) {
                val i = n % SIZE
                if (ends[i] - CHUNK <= at && ends[i] > at - windowFrames) peak = max(peak, pulses[i])
            }
            return peak
        }

        private companion object {
            const val CHUNK = 512
            const val SIZE = 256 // ~2,7 s: lo que hay por delante (`PcmOutput.LEAD_MS`) y la ventana de lectura
            const val GAP_FRAMES = 4_800L
        }
    }

    /** El golpe más fuerte de los [window] trozos (de 512 muestras a 48 kHz) que acaban en [positionMs]. */
    fun peak(values: FloatArray, positionMs: Long, window: Int): Float {
        val end = (positionMs.coerceAtLeast(0L) * 48000 / 512000).toInt()
        var peak = 0f
        for (i in maxOf(0, end - window + 1)..end) peak = maxOf(peak, values.getOrElse(i) { 0f })
        return peak
    }

    /**
     * Decodifica [file] con FFmpeg a mono 48 kHz s16le en una sola pasada y alimenta tanto al detector de graves
     * como a cualquier consumidor adicional ([onChunk], por ejemplo `AudioAnalyzer.Session`).
     */
    fun analyze(
        file: File,
        cancelled: () -> Boolean,
        /** Desde dónde y cuánto (0: hasta el final). */
        fromMs: Long = 0L,
        lengthMs: Long = 0L,
        onChunk: ((samples: FloatArray, count: Int) -> Unit)? = null,
    ): FloatArray {
        val stream = StreamedAudio.of(file)?.takeIf { !it.complete }
        val reader = stream?.reader()
        return analyzeWithReader(reader, cancelled, onChunk) {
            with(StreamedAudio) {
                ProcessBuilder(buildList {
                    addAll(listOf(DesktopTools.require("ffmpeg"), "-v", "error", "-threads", "1"))
                    if (fromMs > 0L) addAll(listOf("-ss", String.format(java.util.Locale.US, "%.3f", fromMs / 1000.0)))
                    addAll(listOf("-i", reader?.url ?: file.absolutePath))
                    if (lengthMs > 0L) addAll(listOf("-t", String.format(java.util.Locale.US, "%.3f", lengthMs / 1000.0)))
                    addAll(listOf(
                        "-vn",
                        "-ac", "2",
                        "-ar", "48000",
                        "-f", "s16le",
                        "pipe:1",
                    ))
                }).redirectError(ProcessBuilder.Redirect.DISCARD).withoutProxy().start()
            }
        }
    }

    internal fun analyzeWithReader(
        reader: StreamedAudio.Reader?,
        cancelled: () -> Boolean,
        onChunk: ((samples: FloatArray, count: Int) -> Unit)? = null,
        startProcess: () -> Process,
    ): FloatArray {
        var values = FloatArray(4096)
        var valueCount = 0
        val detector = Detector { v ->
            if (valueCount == values.size) values = values.copyOf(values.size * 2)
            values[valueCount++] = v
        }
        var process: Process? = null
        try {
            process = startProcess()
            val raw = ByteArray(8192)
            val floats = FloatArray(4096)
            var carry = 0
            BufferedInputStream(process.inputStream).use { input ->
                while (!cancelled()) {
                    val bytesRead = input.read(raw, carry, raw.size - carry)
                    if (bytesRead <= 0) break
                    val totalBytes = carry + bytesRead
                    val usable = totalBytes - (totalBytes % 4)
                    val frames = usable / 4
                    for (i in 0 until frames) {
                        val b = i * 4
                        val l = ((raw[b + 1].toInt() shl 8) or (raw[b].toInt() and 255)).toShort() / 32768f
                        val r = ((raw[b + 3].toInt() shl 8) or (raw[b + 2].toInt() and 255)).toShort() / 32768f
                        floats[i * 2] = l
                        floats[i * 2 + 1] = r
                        detector.sample(0.5f * (l + r))
                    }
                    carry = totalBytes - usable
                    for (c in 0 until carry) {
                        raw[c] = raw[usable + c]
                    }
                    if (frames > 0) onChunk?.invoke(floats, frames * 2)
                }
            }
        } finally {
            process?.destroyForcibly()
            reader?.close()
        }
        return values.copyOf(valueCount)
    }
}
