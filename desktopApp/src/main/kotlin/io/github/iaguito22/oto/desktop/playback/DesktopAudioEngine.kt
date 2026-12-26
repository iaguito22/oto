package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.DjAlign
import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.LongAudio
import io.github.iaguito22.oto.dj.DjDsp
import io.github.iaguito22.oto.dj.RenderedDjBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.FloatControl
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal val PCM_FORMAT = AudioFormat(48000f, 16, 2, true, false)

// Remuestreo polifásico SoX/SWR de alta precisión antes de entregar muestras IEEE Float32 al motor.
internal const val FFMPEG_RESAMPLE_FILTER = "aresample=48000:filter_size=64:phase_shift=12:cutoff=0.97"

/** El nombre de una canción en la caché de audio. */
internal fun audioFileName(cacheKey: String, codec: String): String =
    "$cacheKey." + if (codec.contains("opus", ignoreCase = true) || codec.contains("webm", ignoreCase = true)) "webm" else "m4a"

/**
 * Busca igual que `ffmpegSliceCommand`, con el que se renderizan los puentes: salto grueso antes de `-i` y ajuste
 * exacto decodificando. Con un único `-ss` de entrada, A y B podían llegar al empalme con otro origen de tiempo
 * (retardo del códec) y el ajuste por correlación tenía que adivinarlo.
 */
internal fun ffmpegPcmCommand(executable: String, input: File, offsetMs: Long): List<String> = ffmpegPcmCommand(executable, input.absolutePath, offsetMs)

internal fun ffmpegPcmCommand(executable: String, input: String, offsetMs: Long): List<String> {
    fun fmt(ms: Long): String = String.format(java.util.Locale.US, "%.3f", max(0L, ms) / 1000.0)
    val cmd = ArrayList<String>(20)
    cmd += listOf(executable, "-nostdin", "-v", "error", "-threads", "1")
    if (offsetMs > 2_000L) {
        val coarseMs = (offsetMs - 1_500L).coerceAtLeast(0L)
        cmd += listOf("-ss", fmt(coarseMs), "-i", input, "-ss", fmt(offsetMs - coarseMs))
    } else {
        cmd += listOf("-i", input, "-ss", fmt(offsetMs))
    }
    cmd += listOf("-vn", "-ac", "2", "-af", FFMPEG_RESAMPLE_FILTER, "-f", "f32le", "pipe:1")
    return cmd
}

/**
 * Si compensa empezar a sonar con lo que ya ha llegado: hay un tramo de sobra, lo que falta aún va a tardar en notarse y,
 * al ritmo medido, llega con margen antes de que haga falta. Con buena conexión la canción entera baja en 0,15–0,35 s
 * (medido el 21/12) y nunca se cumple: se reproduce del archivo completo, como siempre.
 */
internal fun canStartEarly(downloaded: Long, total: Long, elapsedMs: Long, durationMs: Long): Boolean {
    if (total <= 0L || durationMs <= 0L || downloaded < EARLY_START_BYTES || downloaded >= total) return false
    val leftMs = (total - downloaded).toDouble() * elapsedMs.coerceAtLeast(1L) / downloaded
    val bufferedMs = downloaded.toDouble() * durationMs / total
    return leftMs > EARLY_START_WORTH_MS && bufferedMs >= EARLY_START_BUFFER_MS && leftMs * 1.3 < durationMs
}

/**
 * Empezar por en medio con el archivo a medias. FFmpeg salta y pide ese tramo ([StreamedAudio]), que se junta antes de
 * sonar; aquí basta con la cabecera y con que, al ritmo medido, lo que queda llegue antes de que haga falta.
 */
internal fun canStartInside(head: Long, total: Long, elapsedMs: Long, durationMs: Long, fromMs: Long): Boolean {
    if (total <= 0L || durationMs <= 0L || head < STREAM_HEAD_BYTES || head >= total) return false
    val msPerByte = elapsedMs.coerceAtLeast(1L).toDouble() / head
    val left = (durationMs - fromMs).coerceAtLeast(0L)
    return (total - head) * msPerByte > EARLY_START_WORTH_MS && total.toDouble() * left / durationMs * msPerByte * 1.3 < left
}

/**
 * Un audio largo no espera nunca a estar entero: suena con unos segundos por delante, más si la conexión va justa. Si se
 * queda sin datos, [StreamedAudio.Reader] junta otro poco antes de seguir.
 */
internal fun canStartLong(head: Long, total: Long, elapsedMs: Long, durationMs: Long, inside: Boolean): Boolean {
    if (total <= 0L || durationMs <= 0L || head < minOf(STREAM_HEAD_BYTES, total)) return false
    if (inside) return true
    val bufferedMs = head.toDouble() * durationMs / total
    return bufferedMs >= if (bufferedMs > elapsedMs * 1.3) LONG_START_BUFFER_MS else LONG_START_SLOW_BUFFER_MS
}

private const val STREAM_HEAD_BYTES = 64 * 1024L
private const val LONG_START_BUFFER_MS = 5_000.0
private const val LONG_START_SLOW_BUFFER_MS = 15_000.0
private const val EARLY_START_BYTES = 192 * 1024L
private const val EARLY_START_BUFFER_MS = 8_000.0
private const val EARLY_START_WORTH_MS = 700.0

/** Fundido lineal de los empalmes con el puente: 24 ms, como `BridgeHandoff.LINEAR_SWAP_MS` en el móvil. */
internal const val BRIDGE_SPLICE_FADE_FRAMES = 24 * 48

/**
 * Desfase que se aplica en un empalme, con los umbrales del móvil (`correlateWaveShiftNow`: r ≥ 0,65).
 * Antes bastaba r ≥ 0,25 en ±350/450 ms: un pico débil, a menudo otro golpe del compás, movía el empalme
 * cientos de ms y se oía un salto o un trozo repetido. Un desfase grande exige correlación casi perfecta.
 */
internal fun acceptedSpliceShiftMs(corr: Pair<Double, Double>?): Double {
    if (corr == null || !corr.first.isFinite()) return 0.0
    val (shift, r) = corr
    return when {
        r >= 0.90 -> shift
        r >= 0.65 && kotlin.math.abs(shift) <= 120.0 -> shift
        else -> 0.0
    }
}

// El puente ya contiene el tramo seco de B. Leer alrededor de su FINAL para que quepan
// la correlación (450 ms antes), el ajuste de fase (±260 ms) y el remanente en vivo.
internal const val BRIDGE_READ_FRAMES = 72_000 // 1,5 s a 48 kHz
internal fun bridgeResumeSeekMs(bridge: RenderedDjBridge): Long =
    (bridge.endBTrackMs - 1_000L).coerceAtLeast(0L)

/**
 * Retiene los últimos [capacity] bytes antes de la línea mientras hay un puente armado. Al empalmar, esos bytes
 * (A aún no sonado) se funden con el mismo instante del puente: antes se fundía una copia de lo ya escrito y
 * se repetían 10 ms de A.
 */
internal class SpliceHoldback(val capacity: Int) {
    private val buf = ByteArray(capacity)
    private val scratch = ByteArray(capacity)
    var fill: Int = 0
        private set

    /** Entrega a [sink] todo salvo los últimos [capacity] bytes de lo retenido más [data]. */
    fun push(data: ByteArray, len: Int, sink: (ByteArray, Int) -> Unit) {
        val total = fill + len
        val keep = min(total, capacity)
        val out = total - keep
        val fromHold = min(fill, out)
        if (fromHold > 0) sink(buf, fromHold)
        val fromData = out - fromHold
        if (fromData > 0) sink(data, fromData)
        val oldRest = fill - fromHold
        System.arraycopy(buf, fromHold, scratch, 0, oldRest)
        System.arraycopy(data, fromData, scratch, oldRest, len - fromData)
        System.arraycopy(scratch, 0, buf, 0, keep)
        fill = keep
    }

    fun flush(sink: (ByteArray, Int) -> Unit) {
        if (fill > 0) sink(buf, fill)
        fill = 0
    }

    fun take(): ByteArray = buf.copyOf(fill).also { fill = 0 }
}

/** Primer frame del puente que se funde con lo retenido de A y cuántos frames dura el fundido de entrada. */
internal data class BridgeEntry(val crossStartFrame: Int, val crossFrames: Int, val resumeFrame: Int)

/**
 * [liveEndSourceMs] es el final de A ya procesado (incluido lo retenido, [heldFrames]). El puente sigue en
 * `liveEnd + shift`; lo retenido equivale a los [heldFrames] anteriores del puente.
 */
internal fun bridgeEntry(
    liveEndSourceMs: Double,
    shiftMs: Double,
    preRollStartMs: Long,
    sampleRate: Int,
    totalFrames: Int,
    heldFrames: Int,
    maxCrossFrames: Int,
): BridgeEntry {
    val last = (totalFrames - maxCrossFrames - 1).coerceAtLeast(0)
    val resume = (((liveEndSourceMs + shiftMs - preRollStartMs) * sampleRate) / 1000.0).roundToInt().coerceIn(0, last)
    val cross = minOf(maxCrossFrames, heldFrames, resume)
    return BridgeEntry(resume - cross, cross, resume)
}

internal fun canUseFfmpegPcm(
    ffmpegAvailable: Boolean = DesktopTools.find("ffmpeg") != null,
    lineSupported: Boolean = runCatching {
        AudioSystem.isLineSupported(DataLine.Info(SourceDataLine::class.java, PCM_FORMAT))
    }.getOrDefault(false),
): Boolean = ffmpegAvailable && lineSupported

/**
 * Motor de audio de escritorio para Linux (PipeWire/PulseAudio/ALSA) y Windows (WASAPI/DirectSound).
 *
 * Descarga y reproducción:
 * 1. Descarga por trozos HTTP de 1 MB (`downloadChunked`), igual que `Chunked.kt` en Android, evitando el
 *    estrangulamiento de ~33 KB/s de YouTube y guardando cada canción en caché de disco (`Tier.key(id)`).
 *    Si la conexión va lenta o el audio es de horas, empieza a sonar con lo que ya ha llegado (`StreamedAudio`).
 * 2. En Windows y Linux (cuando FFmpeg y una línea PCM Java Sound están disponibles), FFmpeg decodifica a PCM
 *    y Java Sound entrega las muestras al dispositivo, permitiendo volumen en vivo, ajuste suave de tempo (WSOLA),
 *    barrido pasa-altos / eco de salida y fundidos con EQ/bass-swap sin cortes ni chasquidos.
 */
class DesktopAudioEngine(
    private val cacheDir: File,
    private val scope: CoroutineScope,
    private val onEnded: () -> Unit,
    private val onError: (Throwable) -> Unit,
) {
    data class EngineState(
        val playing: Boolean = false,
        val buffering: Boolean = false,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val bufferedFraction: Float = 0f,
    )

    internal data class ArmedBridge(
        val outgoingTrackId: String,
        val incomingTrackId: String,
        val nextFile: File,
        val nextDurationMs: Long,
        val bridge: RenderedDjBridge,
        val preRoll12k: FloatArray,
        val syncRefB12k: FloatArray,
        val syncRefBOriginMs: Long,
        /** Volumen y fundido de pausa: solo si la salida no los aplica al sonar. */
        val volumeScale: () -> Float,
        /** Ganancia propia de B, sin el volumen. */
        val nextGain: () -> Float,
        val onAudibleSwitch: () -> Unit,
        val onBridgeComplete: () -> Unit,
        val onBridgeFailed: () -> Unit,
    )

    internal interface PcmAnalysisConsumer {
        fun onSamples(samples: FloatArray, count: Int)
        fun onFinish(bassPulses: FloatArray, durationMs: Long)
        fun onRelease() {}
    }

    internal var createAnalysisConsumer: ((trackId: String, file: File) -> PcmAnalysisConsumer?)? = null

    @Volatile private var armedBridge: ArmedBridge? = null
    internal var onBridgePlaybackChanged: () -> Unit = {}
    @Volatile var isPlayingBridge: Boolean = false
        internal set(value) {
            if (field == value) return
            field = value
            onBridgePlaybackChanged()
        }
    /**
     * El puente se oye: [isPlayingBridge] cambia al escribirlo, hasta [PcmOutput.LEAD_MS] antes. «Mezclando» sigue esto,
     * también al acabar (el final del puente aún suena cuando ya se escribe B).
     */
    @Volatile var isBridgeHeard: Boolean = false
        internal set(value) {
            if (field == value) return
            field = value
            onBridgePlaybackChanged()
        }
    /** Desde dónde (ms de A) hay audio para encajar el puente: el último salto, o el momento de armarlo si fue tarde. */
    @Volatile private var spliceFromMs = 0.0

    private fun leaveBridge() {
        isPlayingBridge = false
        isBridgeHeard = false
    }

    /** Dónde (ms de A) empezará a oírse el puente [spec]: ahí entra «Mezclando» y ahí va la marca de la barra. */
    internal fun bridgeMarkMs(spec: DjBridgeSpec): Long = spec.markMs(spliceFromMs.toLong())

    @Volatile private var lineTrackOriginFrames: Long = 0L
    /** Puente que ya pasó su cambio audible: para la app suena B aunque el archivo activo siga siendo A. */
    @Volatile private var switchedBridge: ArmedBridge? = null

    internal fun armBridge(bridge: ArmedBridge) {
        armedBridge = bridge
    }

    internal fun clearArmedBridge() {
        armedBridge = null
    }

    /** Solo pruebas: deja el motor a mitad de puente, con A aún como archivo activo. */
    internal fun enterBridgeForTest(armed: ArmedBridge, outgoingFile: File, outgoingDurationMs: Long, audibleSwitched: Boolean) {
        activeFile = outgoingFile
        activeTrackId = armed.outgoingTrackId
        activeDurationMs = outgoingDurationMs
        armedBridge = armed
        switchedBridge = armed.takeIf { audibleSwitched }
        isPlayingBridge = true
        isBridgeHeard = true
    }

    internal val currentTrackId: String? get() = activeTrackId
    internal val activeTrackIdForTest: String? get() = activeTrackId

    internal fun hasArmedBridgeFor(outId: String, inId: String): Boolean =
        armedBridge?.let { it.outgoingTrackId == outId && it.incomingTrackId == inId } == true

    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state.asStateFlow()

    @Volatile private var livePositionMs: Long = 0L
    @Volatile private var lastBeatReadNanos: Long = 0L
    /** Golpes de lo que sale por la línea PCM; null sin ella (ffplay o Java Sound), que usan los del fichero. */
    @Volatile private var liveBeat: DesktopBeat.Live? = null

    /** Posición precisa sin emitir StateFlow en cada trozo PCM (94 Hz -> ~5,5 Hz en UI). */
    fun currentPositionMs(): Long {
        val es = _state.value
        if (!es.playing || es.buffering) return es.positionMs
        val pos = livePositionMs
        return if (pos > 0L) pos else es.positionMs
    }

    @Volatile private var beats = FloatArray(0)
    @Volatile private var beatFile: String? = null
    @Volatile private var beatLength = 0L
    private var beatJob: Job? = null

    /**
     * Golpe de graves de lo que se oye ahora mismo, también durante una mezcla (el puente no es ni A ni B). Un bombo dura
     * uno o dos trozos de 10,7 ms y la carátula lee cada 40–60 ms: se da el más fuerte de los últimos ~64 ms para no
     * saltarse ninguno.
     */
    fun beat(positionMs: Long): Float {
        if (!_state.value.playing || _state.value.buffering) return 0f
        lastBeatReadNanos = System.nanoTime()
        val line = currentLine
        val live = liveBeat
        if (line != null && live != null) return live.peak(heardFrame(line), BEAT_WINDOW * 512)
        if (activeFile?.absolutePath != beatFile || beats.isEmpty()) return 0f
        return DesktopBeat.peak(beats, positionMs, BEAT_WINDOW)
    }

    @Volatile private var clockFrames = -1L
    @Volatile private var clockNanos = 0L

    /** La posición de la línea avanza a saltos de 10 ms (medido): entre salto y salto se sigue con el reloj. */
    private fun heardFrame(line: PcmOutput): Long {
        val frames = line.heardFrames
        val now = System.nanoTime()
        if (frames != clockFrames) {
            clockFrames = frames
            clockNanos = now
            return frames
        }
        return frames + ((now - clockNanos) * 48 / 1_000_000).coerceIn(0L, 480L)
    }

    /** De un audio largo, solo el principio ([LongAudio]); el final lo analiza quien prepara la mezcla. */
    private fun analyzeBeat(file: File, trackId: String?) {
        if (beatFile == file.absolutePath && (beatLength == file.length() || StreamedAudio.isPart(file))) return
        beatJob?.cancel()
        beats = FloatArray(0)
        beatFile = file.absolutePath
        beatLength = file.length()
        beatJob = scope.launch(analyzeDispatcher) {
            // Si la pista ya está en AudioAnalysisCache o analizándose en otro hilo (consumer == null), no hace falta otro
            // proceso FFmpeg + ONNX por canción: la carátula late con [liveBeat].
            val consumer = trackId?.let { id -> createAnalysisConsumer?.invoke(id, file) } ?: return@launch
            try {
                val result = beatsOf(file, consumer)
                if (isActive && result != null) {
                    beats = result
                    consumer.onFinish(result, activeDurationMs)
                }
            } finally {
                consumer.onRelease()
            }
        }
    }

    private fun CoroutineScope.beatsOf(file: File, consumer: PcmAnalysisConsumer): FloatArray? = runCatching {
        DesktopBeat.analyze(file = file, cancelled = { !isActive }, lengthMs = LongAudio.EDGE_MS.takeIf { LongAudio.isLong(activeDurationMs) } ?: 0L,
            onChunk = { samples, count -> consumer.onSamples(samples, count) })
    }.getOrNull()

    /** Dónde empieza: lo que diga [resolve] con la duración ya sabida, si no se pidió otro sitio. */
    private fun startPosition(initialMs: Long, resolve: ((durationMs: Long) -> Long)?): Long =
        clampStartPosition(if (initialMs == 0L && resolve != null && activeDurationMs > 0L) resolve(activeDurationMs) else initialMs, activeDurationMs)

    /** Analiza de forma síncrona (para preparar métricas antes del fundido si aún no existen). */
    internal suspend fun analyzeSync(file: File, trackId: String): FloatArray? =
        kotlinx.coroutines.withContext(analyzeDispatcher) {
            val consumer = createAnalysisConsumer?.invoke(trackId, file) ?: return@withContext null
            try {
                val result = beatsOf(file, consumer)
                if (result != null) {
                    if (activeFile?.absolutePath == file.absolutePath) {
                        beats = result
                        beatFile = file.absolutePath
                        beatLength = file.length()
                    }
                    consumer.onFinish(result, activeDurationMs)
                }
                result
            } finally {
                consumer.onRelease()
            }
        }

    /** Lo que suena, en el disco. De un audio largo a medias, su temporal: [DesktopSliceDecoder] pide el tramo que falte. */
    fun cachedAudioFile(): File? = activeFile?.let { file ->
        file.takeIf { it.exists() && it.length() > 0L } ?: StreamedAudio.of(file)?.takeIf { it.complete || it.playable && it.isLong }?.file
    }

    @Volatile private var currentProcess: Process? = null
    @Volatile private var currentLine: PcmOutput? = null
    /** La línea del respaldo sin FFmpeg ([playWithJavaSound]). */
    @Volatile private var fallbackLine: SourceDataLine? = null
    @Volatile private var playJob: Job? = null
    @Volatile private var downloadJob: Job? = null
    @Volatile private var tickerJob: Job? = null
    private var volumeJob: Job? = null

    /** Al cambiar retiene la bajada de la nueva y suelta la de la anterior ([StreamedAudio]). */
    @Volatile private var activeFile: File? = null
        set(value) {
            field = value
            heldStream.getAndSet(value?.let(StreamedAudio::hold))?.release()
        }
    private val heldStream = java.util.concurrent.atomic.AtomicReference<StreamedAudio?>()
    @Volatile private var activeTrackId: String? = null
    @Volatile private var activeDurationMs: Long = 0L
    @Volatile private var startOffsetMs: Long = 0L
    @Volatile private var playStartedWallMs: Long = 0L
    @Volatile private var pausedPositionMs: Long = 0L
    /** Lo que va en las muestras (igualación, filtros de la mezcla) y lo que se aplica al sonar (volumen, pausa, fundido). */
    @Volatile private var mixGain: Float = 1f
    @Volatile private var outGain: Float = 1f
    private val gainLinear: Float get() = (mixGain * outGain).coerceIn(0f, 2f)
    private fun writtenGain(line: PcmOutput): Float = if (line.instantVolume) mixGain else gainLinear
    @Volatile private var targetTempo: Float = 1f
    @Volatile private var mixBands: MixBands = MixBands.NEUTRAL
    private val bandFilter = StereoBandFilter()
    private val timeStretch = WsolaTimeStretch()

    private val hasFfplay: Boolean by lazy {
        runCatching {
            DesktopTools.find("ffplay") != null
        }.getOrDefault(false)
    }
    private val hasFfmpegPcm: Boolean by lazy {
        canUseFfmpegPcm()
    }
    @Volatile private var pcmLineUnavailable = false
    /** Solo pruebas: una salida sin dispositivo, para saber qué se oye en cada momento. */
    internal var outputForTest: (() -> PcmOutput)? = null
    private val useFfmpegPcm: Boolean get() = outputForTest != null || (hasFfmpegPcm && !pcmLineUnavailable)
    val supportsCrossfade: Boolean get() = useFfmpegPcm

    // La línea puede cerrarse a la vez desde el hilo de audio; sin línea no queda nada pendiente.
    internal fun pendingOutputMs(): Long = currentLine?.pendingMs ?: 0L

    /** Lo que tarda en oírse el último [setGain]. */
    internal fun volumeLagMs(): Long = currentLine?.let { if (it.instantVolume) INSTANT_VOLUME_MS else it.pendingMs } ?: 0L

    /** Lo que tardan en oírse los filtros de [setMixBands]: el fundido, que con volumen inmediato no espera, se retrasa eso. */
    internal val fadeLagMs: Long get() = if (currentLine?.instantVolume == true) PcmOutput.SHORT_LEAD_MS.toLong() else 0L

    /** Poco audio por delante, para fundir dos canciones con filtros que se aplican al escribir ([PcmOutput.shortLead]). */
    @Volatile internal var shortLead: Boolean = false
        set(value) {
            field = value
            currentLine?.shortLead = value
        }

    /** Hay audio de sobra para que Java se pare un rato (una limpieza de memoria) sin que se note. */
    internal fun survivesPause(): Boolean = !_state.value.playing || pendingOutputMs() >= SAFE_PAUSE_LEAD_MS

    init {
        cacheDir.mkdirs()
        Runtime.getRuntime().addShutdownHook(Thread { currentProcess?.destroyForcibly(); runCatching { currentLine?.close() }; runCatching { fallbackLine?.close() } })
    }

    internal fun setMixBands(bands: MixBands) {
        mixBands = bands
    }

    internal fun resetMixBands() {
        cues = emptyList()
        mixBands = MixBands.NEUTRAL
    }

    /** Cambios de mezcla en posiciones exactas de la canción (ver [BandsCue]); mandan sobre [setMixBands] desde el primero. */
    @Volatile private var cues: List<BandsCue> = emptyList()

    internal fun scheduleBands(list: List<BandsCue>) {
        cues = list.sortedBy { it.atSourceMs }
    }

    /**
     * Procesa un bloque con los cambios programados: lo parte donde cae cada uno (en ms de la fuente: [startSourceMs] es
     * el primer frame del bloque). Sin cambios programados, como siempre.
     */
    private fun processWithCuesFloat(floats: FloatArray, frames: Int, outPcm16: ByteArray, startSourceMs: Double, gain: Float) {
        val list = cues
        if (list.isEmpty()) {
            bandFilter.processFloatToPcm16(floats, frames, outPcm16, mixBands, gain)
            return
        }
        var done = 0
        while (done < frames) {
            val ms = startSourceMs + done * 1000.0 / 48_000.0
            val hit = BandsCue.at(list, ms.toLong())
            val bands = hit?.first ?: mixBands
            val nextMs = hit?.second ?: list.firstOrNull { it.atSourceMs > ms }?.atSourceMs
            val until = nextMs?.let { ((it - startSourceMs) * 48.0).toInt().coerceIn(done + 1, frames) } ?: frames
            bandFilter.processFloatToPcm16(
                floats, until, outPcm16, bands, gain,
                startFrame = done, outByteOffset = done * 4,
            )
            done = until
        }
    }

    fun setTempo(tempo: Float) {
        // Hasta ±8 % del cuadre (`DjTempoMatch`) más ±4 % de corrección de fase, sin recortar por un lado.
        val safe = if (tempo.isFinite()) tempo.coerceIn(0.85f, 1.15f) else 1f
        targetTempo = safe
        timeStretch.targetTempo = safe
    }

    /** [out] es el volumen, la pausa y el fundido; [mix], lo propio de la canción (igualación de volumen). */
    fun setGain(out: Float, mix: Float = 1f) {
        val previous = gainLinear
        outGain = if (out.isFinite()) out.coerceIn(0f, 1f) else 1f
        mixGain = if (mix.isFinite()) mix.coerceIn(0f, 2f) else 1f
        currentLine?.setVolume(outGain)
        val process = currentProcess
        if (process != null && previous != gainLinear && !useFfmpegPcm) {
            volumeJob?.cancel()
            volumeJob = scope.launch {
                delay(120)
                val file = activeFile
                if (currentProcess === process && _state.value.playing && file != null && file.exists()) {
                    startPlaybackAt(file, _state.value.positionMs)
                }
            }
        }
        fallbackLine?.let { line ->
            runCatching {
                if (line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                    val ctrl = line.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl
                    val db = if (gainLinear <= 0.0001f) ctrl.minimum
                    else (20f * log10(gainLinear)).coerceIn(ctrl.minimum, ctrl.maximum)
                    ctrl.value = db
                }
            }
        }
    }

    internal fun loadAndPlay(
        cacheKey: String,
        streamUrl: String,
        headers: Map<String, String>,
        contentLength: Long?,
        durationMs: Long,
        codec: String,
        playWhenReady: Boolean = true,
        initialPositionMs: Long = 0L,
        trackId: String? = null,
        initialTempo: Float = 1f,
        resolveInitialPositionMs: ((durationMs: Long) -> Long)? = null,
        renew: (suspend () -> AudioAddress?)? = null,
    ) {
        stopInternal()
        activeTrackId = trackId
        activeDurationMs = durationMs.coerceAtLeast(0L)
        pausedPositionMs = initialPositionMs.coerceAtLeast(0L)
        startOffsetMs = initialPositionMs.coerceAtLeast(0L)
        setTempo(initialTempo)
        _state.value = EngineState(
            playing = playWhenReady,
            buffering = true,
            positionMs = startOffsetMs,
            durationMs = activeDurationMs,
            bufferedFraction = 0f,
        )

        val targetFile = File(cacheDir, audioFileName(cacheKey, codec))
        activeFile = targetFile

        downloadJob = scope.launch(Dispatchers.IO) {
            var stream: StreamedAudio? = null
            var early = false
            try {
                if (!targetFile.exists() || targetFile.length() < MIN_PLAYABLE_BYTES || (contentLength != null && contentLength > 0L && targetFile.length() < contentLength)) {
                    val opened = StreamedAudio.open(targetFile, AudioAddress(streamUrl, headers), contentLength, activeDurationMs, renew)
                    stream = opened
                    // Desde aquí lo retiene [activeFile].
                    activeFile = targetFile
                    opened.release()
                    early = whileDownloading(opened, targetFile, initialPositionMs, resolveInitialPositionMs)
                } else {
                    runCatching { targetFile.setLastModified(System.currentTimeMillis()) }
                    _state.update { it.copy(bufferedFraction = 1f) }
                }
                currentCoroutineContext().ensureActive()
                if (activeFile != targetFile) return@launch
                if (!targetFile.exists() || targetFile.length() <= 0L) {
                    _state.update { it.copy(playing = false, buffering = false) }
                    onError(IllegalStateException("Archivo de audio vacío para $cacheKey"))
                    return@launch
                }
                _state.update { it.copy(bufferedFraction = 1f) }
                updateDuration(targetFile)
                if (early) {
                    // Ya suena, o se ha parado o movido entre medias: la posición no se toca. Falta lo que pide el archivo entero.
                    analyzeBeat(targetFile, activeTrackId)
                    if (!_state.value.playing) _state.update { it.copy(buffering = false) }
                    return@launch
                }
                val resolvedStart = startPosition(initialPositionMs, resolveInitialPositionMs)
                pausedPositionMs = resolvedStart
                startOffsetMs = resolvedStart
                if (playJob == null && _state.value.playing) {
                    startPlaybackAt(targetFile, resolvedStart)
                } else {
                    analyzeBeat(targetFile, activeTrackId)
                    _state.update { it.copy(buffering = false, positionMs = resolvedStart) }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                if (activeFile != targetFile) return@launch
                if (stream?.playable == true) {
                    // Sonaba con lo que había: se para donde va, para que al recuperarse siga desde ahí.
                    val at = currentPositionMs()
                    killDecodeProcess()
                    pausedPositionMs = at
                    _state.update { it.copy(positionMs = at) }
                }
                _state.update { it.copy(playing = false, buffering = false) }
                Timber.w(t, "Error descargando stream para $cacheKey")
                onError(t)
            }
        }
    }

    /**
     * Mientras baja: empieza a sonar en cuanto compensa (`canStartEarly`, `canStartLong`), desde donde toque. Vuelve con el
     * archivo entero en su sitio, y dice si ya sonaba o estaba listo. Uno largo no se baja entero: sigue aquí mientras dure.
     */
    private suspend fun whileDownloading(stream: StreamedAudio, target: File, initialMs: Long, resolve: ((Long) -> Long)?): Boolean {
        val started = System.nanoTime()
        var ready = false
        var headDone = false
        while (true) {
            currentCoroutineContext().ensureActive()
            if (activeFile != target) return ready
            // Lo ya bajado se oye entero antes de avisar.
            stream.failure?.let { if (!ready || !_state.value.playing || playJob?.isActive != true) throw it }
            if (stream.complete) return ready
            val total = stream.total
            // Hasta que no está el archivo entero en su sitio no llega a 1: las mezclas se fían de ese 1.
            val frac = if (total > 0L) (stream.received.toFloat() / total).coerceIn(0f, .99f) else if (stream.received > 0L) .5f else 0f
            if (frac - _state.value.bufferedFraction >= .01f || frac > 0f && _state.value.bufferedFraction == 0f) _state.update { it.copy(bufferedFraction = frac) }
            // Un tramo de DJ rápido sin duración se elige con el análisis del archivo entero, salvo en uno largo.
            if (!ready && useFfmpegPcm && total > 0L && activeFile == target && playJob == null && (resolve == null || stream.isLong)) {
                // Puede venir empezada ([NextAhead]): lo que ya había no ha llegado desde [started].
                val elapsed = maxOf((System.nanoTime() - started) / 1_000_000, stream.spentMs)
                val head = stream.available(0L)
                val from = initialMs.coerceAtLeast(pausedPositionMs)
                val playing = _state.value.playing
                val go = when {
                    !playing -> stream.isLong && head >= stream.bytesFor(LongAudio.EDGE_MS)
                    stream.isLong -> canStartLong(head, total, elapsed, stream.durationMs, from > 0L)
                    from > 0L -> canStartInside(head, total, elapsed, stream.durationMs, from)
                    else -> canStartEarly(head, total, elapsed, stream.durationMs)
                }
                if (go) {
                    // La cabecera ya está: la duración exacta, antes de decidir dónde empezar si no se sabía.
                    if (!playing || activeDurationMs <= 0L) updateDuration(target, stream)
                    val at = if (pausedPositionMs != initialMs.coerceAtLeast(0L)) pausedPositionMs else startPosition(initialMs, resolve)
                    currentCoroutineContext().ensureActive()
                    ready = true
                    stream.playable = true
                    pausedPositionMs = at
                    startOffsetMs = at
                    if (_state.value.playing) {
                        Timber.i("Empieza a sonar en %d ms con %d de %d KB (%d ms)", at, stream.received / 1024, total / 1024, elapsed)
                        startPlaybackAt(target, at)
                        if (playing && stream.isLong) updateDuration(target, stream)
                    } else {
                        _state.update { it.copy(buffering = false, positionMs = at) }
                    }
                }
            }
            if (ready && !headDone && stream.isLong && stream.available(0L) >= stream.bytesFor(LongAudio.EDGE_MS)) {
                headDone = true
                analyzeBeat(stream.file, activeTrackId)
            }
            delay(if (ready) 250 else 15)
        }
    }

    /**
     * Reproduce un archivo que ya está en disco (una descarga), sin pedir nada a la red.
     * Devuelve false si el archivo no sirve.
     */
    fun loadLocalFile(
        file: File,
        durationMs: Long,
        playWhenReady: Boolean = true,
        initialPositionMs: Long = 0L,
        trackId: String? = null,
        initialTempo: Float = 1f,
        resolveInitialPositionMs: ((durationMs: Long) -> Long)? = null,
    ): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        stopInternal()
        activeFile = file
        activeTrackId = trackId
        activeDurationMs = durationMs.coerceAtLeast(0L)
        pausedPositionMs = initialPositionMs.coerceAtLeast(0L)
        startOffsetMs = initialPositionMs.coerceAtLeast(0L)
        setTempo(initialTempo)
        _state.value = EngineState(
            playing = playWhenReady,
            buffering = playWhenReady && (hasFfplay || useFfmpegPcm),
            positionMs = pausedPositionMs,
            durationMs = activeDurationMs,
            bufferedFraction = 1f,
        )
        downloadJob = scope.launch(Dispatchers.IO) {
            updateDuration(file)
            if (!isActive || activeFile != file) return@launch
            val resolvedStart = startPosition(initialPositionMs, resolveInitialPositionMs)
            pausedPositionMs = resolvedStart
            startOffsetMs = resolvedStart
            if (_state.value.playing) {
                startPlaybackAt(file, resolvedStart)
            } else {
                analyzeBeat(file, activeTrackId)
                _state.update { it.copy(buffering = false, positionMs = resolvedStart) }
            }
        }
        return true
    }

    private fun clampStartPosition(posMs: Long, durMs: Long): Long {
        val pos = posMs.coerceAtLeast(0L)
        return if (durMs > 1_000L) pos.coerceIn(0L, durMs - 500L) else pos
    }

    private fun updateDuration(file: File, stream: StreamedAudio? = null) {
        val actual = runCatching {
            val reader = stream?.reader()
            try {
                val process = with(StreamedAudio) {
                    ProcessBuilder(
                        DesktopTools.require("ffprobe"),
                        "-v", "error",
                        "-show_entries", "format=duration",
                        "-of", "default=noprint_wrappers=1:nokey=1",
                        reader?.url ?: file.absolutePath,
                    ).redirectErrorStream(true).withoutProxy().start()
                }
                if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    return@runCatching null
                }
                process.inputStream.bufferedReader().use { it.readText().trim().toDoubleOrNull()?.times(1000)?.toLong() }
            } finally {
                reader?.close()
            }
        }.getOrNull()?.takeIf { it > 0 } ?: return
        stream?.durationKnown(actual)
        if (activeFile != file) return
        activeDurationMs = actual
        _state.update { it.copy(durationMs = actual) }
        Timber.d("Duración de audio: %d ms", actual)
    }

    /** El archivo que suena mientras se baja; deja de contar en cuanto está entero en su sitio. */
    private fun growing(file: File): StreamedAudio? = StreamedAudio.of(file)?.takeIf { it.playable && !it.complete }

    private fun isPlayable(file: File): Boolean = file.exists() && file.length() > 0L || StreamedAudio.of(file)?.let { it.playable || it.complete } == true

    /** Si el audio era un `.part` y acaba de bajar entero, devuelve ya el archivo definitivo. */
    private fun currentFile(file: File): File = StreamedAudio.of(file)?.file ?: file

    /** Lo que suena o está preparado es un audio largo que no está entero en el disco. */
    internal val isStreaming: Boolean get() = activeFile?.let(::growing) != null

    private fun startDecoder(file: File, offsetMs: Long): Process {
        val stream = growing(file) ?: return ProcessBuilder(ffmpegPcmCommand(DesktopTools.require("ffmpeg"), (StreamedAudio.of(file)?.file ?: file).absolutePath, offsetMs))
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        var decoder: Process? = null
        val reader = stream.reader(player = true) {
            // Se ha quedado sin datos y ya no queda nada en la línea: que se vea que está cargando.
            if (currentProcess != null && currentProcess === decoder && _state.value.playing && !_state.value.buffering && pendingOutputMs() < 40L) {
                _state.update { it.copy(buffering = true) }
            }
        }
        val process = try {
            with(StreamedAudio) {
                ProcessBuilder(ffmpegPcmCommand(DesktopTools.require("ffmpeg"), reader.url, offsetMs))
                    .redirectError(ProcessBuilder.Redirect.DISCARD).withoutProxy().start()
            }
        } catch (error: Throwable) {
            reader.close()
            throw error
        }
        decoder = process
        process.onExit().thenRun { reader.close() }
        return process
    }

    private fun startPlaybackAt(file: File, offsetMs: Long) {
        if (file.exists()) analyzeBeat(file, activeTrackId)
        killDecodeProcess()
        val retiring = retiringPlayJob
        clockFrames = -1L
        clockNanos = 0L
        // Lo primero se escribe antes de que la carátula pregunte por el latido: que ya lo lleve.
        lastBeatReadNanos = System.nanoTime()
        val safeOffset = clampStartPosition(offsetMs, activeDurationMs)
        startOffsetMs = safeOffset
        playStartedWallMs = System.currentTimeMillis()
        _state.update { it.copy(
            playing = true,
            buffering = hasFfplay || useFfmpegPcm,
            positionMs = startOffsetMs,
        ) }

        if (!hasFfplay && !useFfmpegPcm) startTicker()

        playJob = scope.launch(Dispatchers.IO) {
            try {
                // WSOLA y los filtros no son seguros entre hilos: tras una búsqueda, el trabajo anterior puede seguir
                // dentro de processFloats unos ms. Se espera a que salga (su FFmpeg y su línea ya están cerrados).
                if (retiring != null) withTimeoutOrNull(RETIRE_JOIN_TIMEOUT_MS) { retiring.join() }
                currentCoroutineContext().ensureActive()
                bandFilter.reset()
                timeStretch.reset(targetTempo)
                if (useFfmpegPcm) {
                    playWithFfmpeg(file, safeOffset)
                } else if (hasFfplay) {
                    playWithFfplay(file, safeOffset)
                } else {
                    playWithJavaSound(file, safeOffset)
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                if (isActive) {
                    _state.update { it.copy(playing = false, buffering = false) }
                    Timber.w(t, "Fallo en reproducción de escritorio")
                    onError(t)
                }
            }
        }
    }

    private suspend fun playWithFfplay(file: File, offsetMs: Long) {
        val sec = String.format(java.util.Locale.US, "%.3f", offsetMs / 1000.0)
        val vol = (gainLinear * 100f).toInt().coerceIn(0, 100)
        // `-ss` antes de `-i` ya posiciona en `sec` y reinicia PTS a 0; añadir `atrim=start=$sec` hacía doble salto.
        val pb = ProcessBuilder(
            DesktopTools.require("ffplay"),
            "-nodisp",
            "-autoexit",
            "-loglevel", "quiet",
            "-stats",
            "-ss", sec,
            "-volume", vol.toString(),
            file.absolutePath,
        )
        val proc = pb.start()
        currentProcess = proc
        if (!currentCoroutineContext().isActive) {
            proc.destroyForcibly()
            return
        }
        val status = StringBuilder()
        var decodedAudio = false
        val clockPattern = Regex("^\\s*(-?\\d+(?:\\.\\d+)?)\\s+(?:M-A|:)")
        proc.errorStream.bufferedReader().use { reader ->
            while (currentCoroutineContext().isActive && currentProcess === proc) {
                val ch = reader.read()
                if (ch < 0) break
                if (ch == '\r'.code || ch == '\n'.code) {
                    val seconds = clockPattern.find(status.toString())?.groupValues?.get(1)?.toDoubleOrNull()
                    if (seconds != null && currentProcess === proc && _state.value.playing) {
                        decodedAudio = true
                        val position = (offsetMs + (seconds * 1000).toLong()).coerceAtLeast(offsetMs)
                            .let { if (activeDurationMs > 0) it.coerceAtMost(activeDurationMs) else it }
                        _state.update { it.copy(positionMs = position, buffering = false) }
                    }
                    status.setLength(0)
                } else if (status.length < 1024) {
                    status.append(ch.toChar())
                }
            }
        }
        val code = proc.waitFor()
        if (currentCoroutineContext().isActive && currentProcess === proc && code == 0 && decodedAudio) {
            _state.update { it.copy(playing = false, buffering = false, positionMs = activeDurationMs) }
            onEnded()
        } else if (currentCoroutineContext().isActive && currentProcess === proc) {
            _state.update { it.copy(playing = false, buffering = false) }
            onError(IllegalStateException("No se pudo reproducir el audio (ffplay: $code)"))
        }
    }

    /**
     * FFmpeg decodifica a PCM s16le y Java Sound entrega las muestras al dispositivo.
     * Soporta relevo por puente pre-renderizado exacto (`ArmedBridge`) sobre la misma línea de audio.
     */
    private suspend fun playWithFfmpeg(file: File, offsetMs: Long) {
        val line = try {
            outputForTest?.invoke() ?: PcmOutput.open()
        } catch (err: Exception) {
            if (err is LineUnavailableException || err is IllegalArgumentException) {
                Timber.w(err, "Línea PCM no disponible; usando respaldo de escritorio")
                pcmLineUnavailable = true
                // Los respaldos necesitan el archivo entero.
                while (growing(file) != null) delay(50)
                if (hasFfplay) {
                    playWithFfplay(file, offsetMs)
                } else {
                    startTicker()
                    playWithJavaSound(file, offsetMs)
                }
                return
            }
            throw err
        }
        lineTrackOriginFrames = 0L
        var process: Process? = null
        var curFile = file
        var curOffsetMs = offsetMs
        var lineStarted = false
        var preFloats: FloatArray? = null
        var preFloatFrames = 0
        var preProcess: Process? = null
        var preSpawnOffsetMs = 0L
        val bridgeDither = io.github.iaguito22.oto.dj.TpdfDither()
        var pcmOutScratch = ByteArray(CHUNK_BYTES)
        val prevPriority = Thread.currentThread().priority

        try {
            runCatching { Thread.currentThread().priority = minOf(Thread.MAX_PRIORITY, Thread.NORM_PRIORITY + 2) }
            val beatOut = DesktopBeat.Live()
            liveBeat = beatOut
            line.shortLead = shortLead
            line.setVolume(outGain)
            currentLine = line
            AudioTap.attach(line, volume = { if (line.instantVolume) outGain else 1f }) { line.heardFrames }

            trackLoop@ while (currentCoroutineContext().isActive && currentLine === line) {
                val piped = preProcess == null && growing(curFile) != null
                val proc = preProcess ?: startDecoder(curFile, curOffsetMs)
                preProcess = null
                process = proc
                currentProcess = proc
                currentCoroutineContext().ensureActive()

                val isContinuation = lineStarted && preFloats != null
                var emittedFrames = 0L
                var microFadeRemaining = if (!isContinuation && gainLinear > 0.05f) MICRO_FADE_IN_FRAMES else 0
                var decoded = isContinuation
                var prefillBytes = if (lineStarted) PREFILL_BYTES else 0

                var ring12k: FloatArray? = null
                var ringPos = 0
                var ringFill = 0
                var decSum = 0f
                var decCount = 0
                var holdback: SpliceHoldback? = null
                val toLine: (ByteArray, Int) -> Unit = { bytes, len ->
                    AudioTap.write(line, bytes, len)
                    line.write(bytes, 0, len)
                    emittedFrames += len / 4
                }
                fun flushHoldback() {
                    holdback?.flush(toLine)
                }
                var liveEndSourceMs = curOffsetMs.toDouble()
                spliceFromMs = liveEndSourceMs
                var handedOffToBridge = false
                var lastStateEmitNanos = 0L
                // Tras una mezcla aún suena la cola del puente: la canción va por ahí y no por donde se escribe, 1,5 s después.
                val tailFrames = if (lineStarted) (lineTrackOriginFrames - line.heardFrames).coerceAtLeast(0L) else 0L
                livePositionMs = (curOffsetMs - tailFrames * 1000L / 48_000L).coerceAtLeast(0L)
                /** [floats] (estéreo, desde el fotograma [from]) está a punto de escribirse detrás de lo emitido y lo retenido. */
                fun feedBeat(floats: FloatArray, from: Int, frames: Int) {
                    if (System.nanoTime() - lastBeatReadNanos > 1_000_000_000L) return
                    val at = lineTrackOriginFrames + emittedFrames + (holdback?.fill ?: 0) / 4
                    for (f in 0 until frames) {
                        val fi = (from + f) * 2
                        beatOut.sample((floats[fi] + floats[fi + 1]) * 0.5f, at + f)
                    }
                }

                fun appendSyncRing12k(floats: FloatArray, frames: Int) {
                    val ring = ring12k ?: FloatArray(SYNC_RING_12K_LEN).also { ring12k = it }
                    for (f in 0 until frames) {
                        val fi = f * 2
                        decSum += (floats[fi] + floats[fi + 1]) * 0.5f
                        decCount++
                        if (decCount == 4) {
                            ring[ringPos] = decSum * 0.25f
                            ringPos = (ringPos + 1) % ring.size
                            if (ringFill < ring.size) ringFill++
                            decSum = 0f
                            decCount = 0
                        }
                    }
                }

                fun writeFloats(floats: FloatArray, frames: Int, sourceStartMs: Double) {
                    if (frames <= 0 || currentProcess !== proc || currentLine !== line) return
                    val needSync = armedBridge?.let { sourceStartMs >= it.bridge.spec.preRollStartMs - 3_000L } == true
                    feedBeat(floats, 0, frames)
                    if (needSync) {
                        if (ring12k == null) spliceFromMs = sourceStartMs
                        appendSyncRing12k(floats, frames)
                    }
                    if (microFadeRemaining > 0) {
                        applyMicroFadeInFloats(floats, frames, microFadeRemaining)
                        microFadeRemaining = (microFadeRemaining - frames).coerceAtLeast(0)
                    }
                    val outBytesLen = frames * 4
                    if (pcmOutScratch.size < outBytesLen) pcmOutScratch = ByteArray(outBytesLen)
                    val outPcm = pcmOutScratch
                    processWithCuesFloat(floats, frames, outPcm, sourceStartMs, writtenGain(line))
                    if (needSync) {
                        val hold = holdback ?: SpliceHoldback(SPLICE_FADE_BYTES).also { holdback = it }
                        hold.push(outPcm, outBytesLen, toLine)
                    } else {
                        flushHoldback()
                        toLine(outPcm, outBytesLen)
                    }
                    liveEndSourceMs = sourceStartMs + frames * 1000.0 / 48_000.0
                    decoded = true
                    if (!lineStarted) {
                        prefillBytes += outBytesLen
                        if (prefillBytes >= PREFILL_BYTES) {
                            line.start()
                            lineStarted = true
                            livePositionMs = curOffsetMs
                            lastStateEmitNanos = System.nanoTime()
                            _state.update { it.copy(buffering = false, positionMs = curOffsetMs) }
                        }
                    } else {
                        // Negativo mientras aún suena el final del puente, que ya es esta canción.
                        val hwFrames = line.heardFrames - lineTrackOriginFrames
                        if (hwFrames >= 0L && !isPlayingBridge) isBridgeHeard = false
                        val queuedFrames = (emittedFrames - hwFrames).coerceAtLeast(0L) + (holdback?.fill ?: 0) / 4
                        val playedSourceFrames = timeStretch.sourceFramesConsumed - queuedFrames
                        val position = (curOffsetMs + playedSourceFrames * 1000L / 48_000L).coerceAtLeast(0L)
                        val clamped = if (activeDurationMs > 0L) position.coerceAtMost(activeDurationMs) else position
                        livePositionMs = clamped
                        val nowNs = System.nanoTime()
                        val emitIntervalNs = if (io.github.iaguito22.oto.desktop.RamSaver.isHidden) HIDDEN_STATE_EMIT_INTERVAL_NS else STATE_EMIT_INTERVAL_NS
                        if (_state.value.buffering || nowNs - lastStateEmitNanos >= emitIntervalNs) {
                            lastStateEmitNanos = nowNs
                            _state.update { it.copy(buffering = false, positionMs = clamped) }
                        }
                    }
                }

                fun writeChunkFloats(floats: FloatArray, frames: Int) {
                    if (frames <= 0 || currentProcess !== proc || currentLine !== line) return
                    val startSourceMs = curOffsetMs + (timeStretch.sourceFramesConsumed - frames) * 1000.0 / 48_000.0
                    writeFloats(floats, frames, sourceStartMs = startSourceMs)
                }

                // Reproducir remanente Float32 del pre-buffering si venimos de empalme B <- puente.
                val startRemainder = preFloats
                val startRemFrames = preFloatFrames
                preFloats = null
                preFloatFrames = 0
                if (startRemainder != null && startRemFrames > 0) {
                    // A trozos, como lo que llega de FFmpeg: de una vez (medio segundo) la posición se quedaba parada mientras tanto.
                    for (from in 0 until startRemFrames step CHUNK_BYTES / 4) {
                        val to = minOf(from + CHUNK_BYTES / 4, startRemFrames)
                        timeStretch.processFloats(startRemainder.copyOfRange(from * 2, to * 2), to - from) { outFloats, outFrames ->
                            writeChunkFloats(outFloats, outFrames)
                        }
                    }
                }

                suspend fun runArmedBridge(armed: ArmedBridge): Boolean {
                    val bridge = armed.bridge
                    val preSpec = bridge.spec
                    val live12k = ring12k?.let { orderedRing(it, ringPos, ringFill) } ?: FloatArray(0)
                    val liveLenMs = (live12k.size * 1000L) / DjAlign.SYNC_TAP_SAMPLE_RATE
                    val liveOriginMs = (liveEndSourceMs - liveLenMs).roundToLong()
                    val anchorMs = (liveEndSourceMs.roundToLong() - 420L).coerceAtLeast(liveOriginMs + 40L)
                    val corr = DjAlign.correlateShiftMs(
                        liveMono12k = live12k,
                        liveOriginMs = liveOriginMs,
                        refMono12k = armed.preRoll12k,
                        refOriginMs = preSpec.preRollStartMs,
                        anchorMs = anchorMs,
                        windowMs = 360L,
                        maxShiftMs = 350,
                    )
                    val shiftMs = acceptedSpliceShiftMs(corr)
                    val held = holdback?.take() ?: ByteArray(0)
                    val entry = bridgeEntry(
                        liveEndSourceMs = liveEndSourceMs,
                        shiftMs = shiftMs,
                        preRollStartMs = preSpec.preRollStartMs,
                        sampleRate = bridge.sampleRate,
                        totalFrames = bridge.totalFrames,
                        heldFrames = held.size / 4,
                        maxCrossFrames = SPLICE_FADE_FRAMES,
                    )

                    // Parar decodificación viva de A y pasar a emitir el puente pre-renderizado.
                    isPlayingBridge = true
                    runCatching { proc.destroyForcibly() }
                    currentProcess = null
                    val crossFrames = entry.crossFrames
                    val bridgeStartOut = bridge.stereoPcm
                    // Lo retenido que no entra en el fundido suena tal cual: ni se repite ni se pierde.
                    val plainHeldBytes = held.size - crossFrames * 4
                    if (plainHeldBytes > 0) toLine(held, plainHeldBytes)
                    var bFrame = entry.resumeFrame
                    if (crossFrames > 0) {
                        val scaleNow = if (line.instantVolume) 1f else armed.volumeScale()
                        val splicePcm = ByteArray(crossFrames * 4)
                        for (f in 0 until crossFrames) {
                            val bi = plainHeldBytes + f * 4
                            val tL = ((held[bi + 1].toInt() shl 8) or (held[bi].toInt() and 0xFF)).toShort().toFloat() / 32767f
                            val tR = ((held[bi + 3].toInt() shl 8) or (held[bi + 2].toInt() and 0xFF)).toShort().toFloat() / 32767f
                            val brIdx = (entry.crossStartFrame + f) * 2
                            val bL = bridgeStartOut[brIdx] * scaleNow
                            val bR = bridgeStartOut[brIdx + 1] * scaleNow
                            val q = (f + 1).toFloat() / crossFrames.toFloat()
                            writeSamplePair(splicePcm, f * 4, tL * (1f - q) + bL * q, tR * (1f - q) + bR * q, bridgeDither)
                        }
                        toLine(splicePcm, splicePcm.size)
                    }

                    var switchFired = false
                    val switchFrame = ((bridge.audibleSwitchMs * bridge.sampleRate) / 1000.0).roundToInt()
                    data class PrefetchedHandoff(
                        val proc: Process,
                        val floats: FloatArray,
                        val frames: Int,
                        val bShiftMs: Double,
                        val confidence: Double?,
                    )
                    var prefetchJob: kotlinx.coroutines.Deferred<PrefetchedHandoff?>? = null
                    // El FFmpeg de B vive fuera de este trabajo: si se cancela, nadie lee su tubería y se queda colgado.
                    val prefetchProc = java.util.concurrent.atomic.AtomicReference<Process?>(null)
                    fun abandonPrefetch() {
                        prefetchJob?.cancel()
                        prefetchProc.getAndSet(null)?.let { runCatching { it.destroyForcibly() } }
                    }
                    val handoffCrossFrames = SPLICE_FADE_FRAMES
                    val stopBridgeAt = (bridge.totalFrames - handoffCrossFrames).coerceAtLeast(bFrame)
                    // Lanza el prefetch de B (spawn FFmpeg + 1,5 s PCM + correlación 12 kHz) en paralelo ~1,8 s antes
                    // del relevo para no bloquear jamás el bucle vivo de `SourceDataLine` (128 ms de búfer).
                    val handoffSpawnAtFrame = (stopBridgeAt - (bridge.sampleRate * 1.8).roundToInt()).coerceAtLeast(bFrame)
                    val outChunk = ByteArray(CHUNK_BYTES)

                    try {
                        while (currentCoroutineContext().isActive && currentLine === line && bFrame < stopBridgeAt) {
                            // La app cambia de canción cuando se oye, no cuando se escribe.
                            val heardBFrame = bFrame - line.pendingMs.toInt() * bridge.sampleRate / 1000
                            if (!isBridgeHeard && heardBFrame >= entry.resumeFrame) isBridgeHeard = true
                            if (!switchFired && heardBFrame >= switchFrame) {
                                switchFired = true
                                showIncoming(armed, bridge.songMsAt(heardBFrame, incoming = true).roundToLong())
                            }
                            if (prefetchJob == null && bFrame >= handoffSpawnAtFrame && isPlayable(armed.nextFile)) {
                                val bSeekMs = bridgeResumeSeekMs(bridge)
                                preSpawnOffsetMs = bSeekMs
                                prefetchJob = scope.async(Dispatchers.IO) {
                                    val startedProc = runCatching {
                                        startDecoder(currentFile(armed.nextFile), bSeekMs)
                                    }.getOrNull() ?: return@async null
                                    prefetchProc.set(startedProc)
                                    if (!isActive) {
                                        runCatching { startedProc.destroyForcibly() }
                                        return@async null
                                    }
                                    try {
                                        val bFloats = preReadFloats(startedProc.inputStream, targetFrames = BRIDGE_READ_FRAMES)
                                        val framesRead = bFloats.size / 2
                                        var bShift = 0.0
                                        var confidence: Double? = null
                                        if (framesRead > handoffCrossFrames + 480) {
                                            val mono12 = FloatArray(framesRead / 4)
                                            for (k in mono12.indices) {
                                                var sum = 0f
                                                val baseF = k * 4
                                                for (j in 0 until 4) {
                                                    val fi = (baseF + j) * 2
                                                    sum += (bFloats[fi] + bFloats[fi + 1]) * 0.5f
                                                }
                                                mono12[k] = sum * 0.25f
                                            }
                                            val corrAnchorMs = (bridge.endBTrackMs - 450L)
                                                .coerceAtLeast(max(bSeekMs + 40L, armed.syncRefBOriginMs + 40L))
                                            val bCorr = DjAlign.correlateShiftMs(
                                                liveMono12k = mono12,
                                                liveOriginMs = bSeekMs,
                                                refMono12k = armed.syncRefB12k,
                                                refOriginMs = armed.syncRefBOriginMs,
                                                anchorMs = corrAnchorMs,
                                                windowMs = 340L,
                                                maxShiftMs = 450,
                                            )
                                            confidence = bCorr?.second
                                            bShift = acceptedSpliceShiftMs(bCorr)
                                        }
                                        PrefetchedHandoff(startedProc, bFloats, framesRead, bShift, confidence)
                                    } catch (t: Throwable) {
                                        runCatching { startedProc.destroyForcibly() }
                                        if (t is CancellationException) throw t
                                        null
                                    }
                                }
                            }

                            val chunkFrames = min(CHUNK_BYTES / 4, stopBridgeAt - bFrame)
                            val scaleNow = if (line.instantVolume) 1f else armed.volumeScale()
                            for (f in 0 until chunkFrames) {
                                val brIdx = (bFrame + f) * 2
                                writeSamplePair(
                                    outChunk,
                                    f * 4,
                                    bridgeStartOut[brIdx] * scaleNow,
                                    bridgeStartOut[brIdx + 1] * scaleNow,
                                    bridgeDither,
                                )
                            }
                            val outBytesLen = chunkFrames * 4
                            feedBeat(bridgeStartOut, bFrame, chunkFrames)
                            AudioTap.write(line, outChunk, outBytesLen)
                            line.write(outChunk, 0, outBytesLen)
                            emittedFrames += chunkFrames
                            bFrame += chunkFrames
                            if (!lineStarted) {
                                line.start(); lineStarted = true
                            }
                            // Estirada o en bucle, una canción no va a 1×: la letra y la barra siguen el reloj del puente.
                            val songMs = bridge.songMsAt(heardBFrame, incoming = switchFired).roundToLong().coerceAtLeast(0L)
                            val bridgePosMs = if (switchFired) songMs else songMs.coerceAtMost(activeDurationMs)
                            livePositionMs = bridgePosMs
                            val nowBridgeNs = System.nanoTime()
                            if (_state.value.buffering || nowBridgeNs - lastStateEmitNanos >= STATE_EMIT_INTERVAL_NS) {
                                lastStateEmitNanos = nowBridgeNs
                                _state.update { it.copy(buffering = false, positionMs = bridgePosMs) }
                            }
                        }
                    } catch (t: Throwable) {
                        abandonPrefetch()
                        throw t
                    }

                    // Cancelado (pausa, búsqueda, salto) o línea cerrada: ni avisar a la cola ni dejar FFmpeg vivo.
                    if (!currentCoroutineContext().isActive || currentLine !== line) {
                        abandonPrefetch()
                        currentCoroutineContext().ensureActive()
                        return false
                    }
                    if (!switchFired) {
                        val heardBFrame = bFrame - line.pendingMs.toInt() * bridge.sampleRate / 1000
                        showIncoming(armed, bridge.songMsAt(heardBFrame, incoming = true).roundToLong())
                    }
                    val waitStartNs = System.nanoTime()
                    val prefetched = try {
                        prefetchJob?.await()
                    } catch (c: CancellationException) {
                        abandonPrefetch()
                        currentCoroutineContext().ensureActive()
                        null
                    }
                    val waitMs = (System.nanoTime() - waitStartNs) / 1_000_000L
                    if (!currentCoroutineContext().isActive || currentLine !== line) {
                        abandonPrefetch()
                        currentCoroutineContext().ensureActive()
                        return false
                    }
                    val bFloats = prefetched?.floats
                    val bProc = prefetched?.proc
                    val nextPrefetchFrames = prefetched?.frames ?: 0
                    fun adoptIncoming(resumedAtMs: Long, gain: Float) {
                        lineTrackOriginFrames += emittedFrames
                        clockFrames = -1L
                        clockNanos = 0L
                        adopt(armed, gain)
                        curFile = currentFile(armed.nextFile)
                        curOffsetMs = resumedAtMs
                        startOffsetMs = resumedAtMs
                        bandFilter.reset()
                        timeStretch.reset(targetTempo)
                        armedBridge = null
                        isPlayingBridge = false
                        analyzeBeat(curFile, armed.incomingTrackId)
                        armed.onBridgeComplete()
                    }
                    if (bProc != null && bFloats != null && nextPrefetchFrames > handoffCrossFrames + 480) {
                        prefetchProc.set(null) // Pasa a ser el proceso de B.
                        val bGain = armed.nextGain()
                        val bGainNow = if (line.instantVolume) bGain else (bGain * outGain).coerceIn(0f, 2f)
                        val bShiftMs = prefetched.bShiftMs
                        val targetBFrame = (((bridge.endBTrackMs - handoffCrossFrames * 1000.0 / bridge.sampleRate - bShiftMs - preSpawnOffsetMs) * 48_000.0) / 1000.0)
                            .roundToInt().coerceIn(0, (nextPrefetchFrames - handoffCrossFrames - 1).coerceAtLeast(0))

                        val spliceEnd = ByteArray(handoffCrossFrames * 4)
                        val volScale = if (line.instantVolume) 1f else armed.volumeScale()
                        for (f in 0 until handoffCrossFrames) {
                            val brIdx = min(bridge.totalFrames - 1, bFrame + f) * 2
                            val brL = bridgeStartOut[brIdx] * volScale
                            val brR = bridgeStartOut[brIdx + 1] * volScale
                            val fi = (targetBFrame + f) * 2
                            val rawL = bFloats[fi] * bGainNow
                            val rawR = bFloats[fi + 1] * bGainNow
                            val q = (f + 1).toFloat() / handoffCrossFrames.toFloat()
                            writeSamplePair(spliceEnd, f * 4, brL * (1f - q) + rawL * q, brR * (1f - q) + rawR * q, bridgeDither)
                        }
                        toLine(spliceEnd, spliceEnd.size)

                        // Guarda el remanente Float32 sin cuantizar para continuar el bucle WSOLA/EQ en doble precisión.
                        val remFrameStart = targetBFrame + handoffCrossFrames
                        Timber.tag("oto.mix").i(
                            "Empalme %s → %s: ajuste A=%.2f ms (corr %.3f), B=%.2f ms (corr %.3f), espera=%d ms, PCM=%d",
                            armed.outgoingTrackId, armed.incomingTrackId, shiftMs, corr?.second ?: -1.0,
                            bShiftMs, prefetched.confidence ?: -1.0, waitMs, nextPrefetchFrames,
                        )
                        val remFrames = nextPrefetchFrames - remFrameStart
                        val remFloats = bFloats.copyOfRange(remFrameStart * 2, nextPrefetchFrames * 2)
                        adoptIncoming(preSpawnOffsetMs + (remFrameStart * 1000L / 48_000L), bGain)
                        preProcess = bProc
                        preFloats = remFloats
                        preFloatFrames = remFrames
                        return true
                    } else {
                        // Sin PCM de B a tiempo: acaba el puente y sigue B desde su final con un FFmpeg nuevo en la
                        // misma línea. Antes se avisaba el fin y el motor salía sin onEnded: silencio con «sonando».
                        abandonPrefetch()
                        Timber.tag("oto.mix").i("Empalme sin continuidad %s → %s: espera=%d ms, PCM=%d",
                            armed.outgoingTrackId, armed.incomingTrackId, waitMs, nextPrefetchFrames)
                        val restFrames = (bridge.totalFrames - bFrame).coerceAtLeast(0)
                        if (restFrames > 0) {
                            val restOut = ByteArray(restFrames * 4)
                            val volScale = if (line.instantVolume) 1f else armed.volumeScale()
                            for (f in 0 until restFrames) {
                                val brIdx = (bFrame + f) * 2
                                writeSamplePair(restOut, f * 4, bridgeStartOut[brIdx] * volScale, bridgeStartOut[brIdx + 1] * volScale, bridgeDither)
                            }
                            toLine(restOut, restOut.size)
                        }
                        currentCoroutineContext().ensureActive()
                        if (currentLine !== line) return false
                        if (isPlayable(armed.nextFile)) {
                            adoptIncoming(bridge.endBTrackMs, armed.nextGain())
                            preProcess = null
                            preFloats = null
                            preFloatFrames = 0
                            return true
                        }
                        armedBridge = null
                        switchedBridge = null
                        leaveBridge()
                        armed.onBridgeComplete()
                        return false
                    }
                }

                proc.inputStream.buffered(MAX_CHUNK_F32_BYTES).use { input ->
                    val f32Bytes = ByteArray(MAX_CHUNK_F32_BYTES)
                    val f32Floats = FloatArray(MAX_CHUNK_FRAMES * 2)
                    val onStretched: (FloatArray, Int) -> Unit = { outFloats, outFrames ->
                        writeChunkFloats(outFloats, outFrames)
                    }
                    var carry = 0
                    while (currentCoroutineContext().isActive && currentProcess === proc && currentLine === line) {
                        val armed = armedBridge
                        if (armed != null && armed.outgoingTrackId == activeTrackId &&
                            liveEndSourceMs >= armed.bridge.spec.preRollStartMs + BRIDGE_JOIN_MS &&
                            ringFill >= DjAlign.SYNC_TAP_SAMPLE_RATE * BRIDGE_JOIN_MS / 1000
                        ) {
                            var bridgeFailed = false
                            val ok = runCatching { runArmedBridge(armed) }.getOrElse { err ->
                                currentCoroutineContext().ensureActive()
                                Timber.w(err, "Fallo ejecutando puente pre-renderizado; sigue reproducción normal")
                                leaveBridge()
                                armedBridge = null
                                switchedBridge = null
                                armed.onBridgeFailed()
                                // Si A ya estaba parado no hay nada que seguir: mejor un error visible que silencio «sonando».
                                if (currentProcess !== proc) throw err
                                bridgeFailed = true
                                false
                            }
                            if (ok) {
                                handedOffToBridge = true
                                break
                            }
                            if (!currentCoroutineContext().isActive || currentLine !== line) return
                            if (armedBridge == null && !bridgeFailed) {
                                // Si terminó puente sin stream continuado, salimos limpio.
                                break
                            }
                        }

                        val targetBytes = when {
                            armed != null || isPlayingBridge || targetTempo != 1f || !mixBands.isNeutral || cues.isNotEmpty() -> CHUNK_F32_BYTES
                            io.github.iaguito22.oto.desktop.RamSaver.isHidden -> HIDDEN_CHUNK_F32_BYTES
                            else -> NORMAL_CHUNK_F32_BYTES
                        }
                        var avail = carry
                        while (avail < targetBytes) {
                            val n = input.read(f32Bytes, avail, targetBytes - avail)
                            if (n < 0) break
                            if (n == 0) continue
                            avail += n
                        }
                        if (avail == 0) break
                        currentCoroutineContext().ensureActive()
                        if (currentProcess !== proc || currentLine !== line) return
                        val frames = avail / 8
                        val usedBytes = frames * 8
                        if (frames > 0) {
                            var bi = 0
                            var fi = 0
                            repeat(frames * 2) {
                                val bits = (f32Bytes[bi].toInt() and 0xFF) or
                                    ((f32Bytes[bi + 1].toInt() and 0xFF) shl 8) or
                                    ((f32Bytes[bi + 2].toInt() and 0xFF) shl 16) or
                                    ((f32Bytes[bi + 3].toInt() and 0xFF) shl 24)
                                val sample = Float.fromBits(bits)
                                f32Floats[fi++] = if (sample.isFinite()) sample else 0f
                                bi += 4
                            }
                            timeStretch.processFloats(f32Floats, frames, onStretched)
                        }
                        val rem = avail - usedBytes
                        if (rem > 0) System.arraycopy(f32Bytes, usedBytes, f32Bytes, 0, rem)
                        carry = rem
                    }
                }

                if (handedOffToBridge) continue@trackLoop
                if (isPlayingBridge) break@trackLoop
                currentCoroutineContext().ensureActive()
                if (currentProcess !== proc || currentLine !== line) return
                timeStretch.flushFloats { outFloats, outFrames -> writeChunkFloats(outFloats, outFrames) }
                // Lo retenido para un empalme que no llegó a hacerse también tiene que sonar.
                flushHoldback()
                if (!lineStarted && decoded) {
                    line.start()
                    lineStarted = true
                    _state.update { it.copy(buffering = false) }
                }
                if (lineStarted) {
                    // Lo que queda por delante es parte de la canción: la barra y la letra siguen hasta el final.
                    val endMs = livePositionMs + line.pendingMs
                    while (line.instantVolume && currentCoroutineContext().isActive && currentLine === line) {
                        val left = line.pendingMs
                        if (left <= 0L) break
                        val at = maxOf(livePositionMs, endMs - left)
                        livePositionMs = at
                        if (at - _state.value.positionMs >= STATE_EMIT_INTERVAL_NS / 1_000_000L) _state.update { it.copy(positionMs = at) }
                        delay(20)
                    }
                    line.drain()
                }
                // Se cortó la bajada: que se recupere como un fallo de red, no como un archivo dañado.
                // Avisa quien la baja, si sigue ahí ([whileDownloading]).
                if (piped) StreamedAudio.of(curFile)?.failure?.let { if (downloadJob?.isActive == true) return else throw it }
                check(proc.waitFor() == 0 && decoded) { "No se pudo decodificar el audio con FFmpeg" }
                currentCoroutineContext().ensureActive()
                if (currentProcess !== proc || currentLine !== line) return
                _state.update { it.copy(playing = false, buffering = false, positionMs = activeDurationMs) }
                onEnded()
                break@trackLoop
            }
        } finally {
            runCatching { Thread.currentThread().priority = prevPriority }
            // Una búsqueda reinicia FFmpeg. El proceso saliente no debe borrar el puente de la nueva lectura.
            if (currentCoroutineContext().isActive && currentLine === line) {
                leaveBridge()
                armedBridge = null
                switchedBridge = null
            }
            runCatching { preProcess?.destroyForcibly() }
            if (currentProcess === process) currentProcess = null
            if (currentLine === line) currentLine = null
            AudioTap.detach(line)
            runCatching { process?.destroyForcibly() }
            runCatching { line.close() }
        }
    }

    private fun orderedRing(ring: FloatArray, pos: Int, fill: Int): FloatArray {
        val out = FloatArray(fill)
        if (fill == 0) return out
        val start = if (fill < ring.size) 0 else pos
        for (i in 0 until fill) out[i] = ring[(start + i) % ring.size]
        return out
    }

    private fun preReadFloats(input: java.io.InputStream, targetFrames: Int): FloatArray {
        val alignedTargetBytes = targetFrames.coerceAtLeast(0) * 8
        val outBytes = ByteArray(alignedTargetBytes)
        var read = 0
        while (read < alignedTargetBytes) {
            val n = input.read(outBytes, read, alignedTargetBytes - read)
            if (n <= 0) break
            read += n
        }
        val frames = read / 8
        val floats = FloatArray(frames * 2)
        var bi = 0
        for (i in floats.indices) {
            val bits = (outBytes[bi].toInt() and 0xFF) or
                ((outBytes[bi + 1].toInt() and 0xFF) shl 8) or
                ((outBytes[bi + 2].toInt() and 0xFF) shl 16) or
                ((outBytes[bi + 3].toInt() and 0xFF) shl 24)
            val s = Float.fromBits(bits)
            floats[i] = if (s.isFinite()) s else 0f
            bi += 4
        }
        return floats
    }

    private fun writeSamplePair(buf: ByteArray, bi: Int, left: Float, right: Float, dither: io.github.iaguito22.oto.dj.TpdfDither) {
        val sL = dither.quantize16(io.github.iaguito22.oto.dj.DjDsp.softClipAbove(left, 0.98f, 0.9995f))
        val sR = dither.quantize16(io.github.iaguito22.oto.dj.DjDsp.softClipAbove(right, 0.98f, 0.9995f))
        buf[bi] = sL.toByte()
        buf[bi + 1] = (sL shr 8).toByte()
        buf[bi + 2] = sR.toByte()
        buf[bi + 3] = (sR shr 8).toByte()
    }

    private fun applyMicroFadeInFloats(floats: FloatArray, frameCount: Int, remainingFrames: Int) {
        val total = MICRO_FADE_IN_FRAMES
        val doneStart = total - remainingFrames
        for (f in 0 until frameCount) {
            val step = doneStart + f
            if (step >= total) break
            val scale = step.toFloat() / total.toFloat()
            val fi = f * 2
            floats[fi] *= scale
            floats[fi + 1] *= scale
        }
    }

    private fun playWithJavaSound(file: File, offsetMs: Long) {
        BufferedInputStream(file.inputStream()).use { bis ->
            val rawIn: AudioInputStream = AudioSystem.getAudioInputStream(bis)
            val baseFormat = rawIn.format
            val decodedFormat = AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED,
                baseFormat.sampleRate,
                16,
                baseFormat.channels,
                baseFormat.channels * 2,
                baseFormat.sampleRate,
                false,
            )
            AudioSystem.getAudioInputStream(decodedFormat, rawIn).use { pcmIn ->
                val info = DataLine.Info(SourceDataLine::class.java, decodedFormat)
                val line = AudioSystem.getLine(info) as SourceDataLine
                line.open(decodedFormat)
                fallbackLine = line
                setGain(outGain, mixGain)
                if (offsetMs > 0L) {
                    val bytesToSkip = ((offsetMs / 1000.0) * decodedFormat.frameRate * decodedFormat.frameSize).toLong()
                    pcmIn.skip(bytesToSkip)
                }
                line.start()
                val buf = ByteArray(8192)
                while (fallbackLine === line) {
                    val n = pcmIn.read(buf, 0, buf.size)
                    if (n < 0) break
                    if (n > 0) line.write(buf, 0, n)
                }
                line.drain()
                line.stop()
                line.close()
                if (fallbackLine === line) {
                    fallbackLine = null
                    _state.update { it.copy(playing = false, positionMs = activeDurationMs) }
                    onEnded()
                }
            }
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                if (_state.value.playing && !_state.value.buffering) {
                    val pos = (startOffsetMs + (System.currentTimeMillis() - playStartedWallMs))
                        .let { if (activeDurationMs > 0L) it.coerceAtMost(activeDurationMs) else it }
                    _state.update { it.copy(positionMs = pos) }
                }
                delay(100L)
            }
        }
    }

    fun pause() {
        val switched = switchedBridge?.takeIf { isPlayingBridge }
        clearArmedBridge()
        leaveBridge()
        if (!_state.value.playing) return
        // Tras el cambio audible la posición del puente ya está en B: al reanudar tiene que sonar B, no A.
        pausedPositionMs = currentPositionMs()
        livePositionMs = pausedPositionMs
        _state.update { it.copy(playing = false, positionMs = pausedPositionMs) }
        killDecodeProcess()
        adoptSwitchedBridge(switched)
    }

    fun resume() {
        if (_state.value.playing) return
        val f = activeFile ?: return
        if (isPlayable(f)) {
            startPlaybackAt(f, pausedPositionMs)
        } else if (downloadJob?.isActive == true) {
            _state.update { it.copy(playing = true) }
        }
    }

    // Antes del cambio audible sigue sonando A, incluso si ya se lee la parte seca del puente.
    internal fun canKeepBridgeOnSeek(ms: Long): Boolean =
        switchedBridge == null && armedBridge?.bridge?.spec?.canJoinAfterSeek(ms) == true

    fun seekTo(ms: Long) {
        val switched = switchedBridge?.takeIf { isPlayingBridge }
        if (switched != null || !canKeepBridgeOnSeek(ms)) clearArmedBridge()
        leaveBridge()
        spliceFromMs = ms.toDouble()
        if (switched != null) {
            // La barra ya muestra B: buscar en A a esa posición sonaba la canción anterior.
            killDecodeProcess()
            adoptSwitchedBridge(switched)
        }
        val clamped = if (activeDurationMs > 0L) ms.coerceIn(0L, activeDurationMs) else ms.coerceAtLeast(0L)
        pausedPositionMs = clamped
        livePositionMs = clamped
        _state.update { it.copy(positionMs = clamped) }
        val f = activeFile ?: return
        if (_state.value.playing && isPlayable(f)) {
            startPlaybackAt(f, clamped)
        }
    }

    fun stop() {
        stopInternal()
        outGain = 1f
        mixGain = 1f
        targetTempo = 1f
        activeTrackId = null
        _state.value = EngineState()
    }

    /** Hace de B la pista activa cuando el puente se interrumpe tras su cambio audible. */
    private fun adoptSwitchedBridge(switched: ArmedBridge?) {
        if (switched == null || switchedBridge !== switched) return
        adopt(switched, switched.nextGain())
        switched.onBridgeComplete()
    }

    /** B pasa a ser la pista activa, acabe el puente o se interrumpa: todo lo de A se cambia aquí. */
    private fun adopt(bridge: ArmedBridge, gain: Float) {
        downloadJob?.cancel()
        downloadJob = null
        switchedBridge = null
        activeFile = currentFile(bridge.nextFile)
        activeTrackId = bridge.incomingTrackId
        activeDurationMs = bridge.nextDurationMs
        mixGain = gain
        cues = emptyList()
        mixBands = MixBands.NEUTRAL
        _state.update { it.copy(durationMs = bridge.nextDurationMs) }
    }

    /**
     * B ya se oye más que A, por [atMs]. La posición y la duración van con ella, antes del aviso: con las de A, la barra y
     * la letra saltan, y su mezcla siguiente se planea mal (#18).
     */
    private fun showIncoming(bridge: ArmedBridge, atMs: Long) {
        switchedBridge = bridge
        val at = atMs.coerceAtLeast(0L)
        livePositionMs = at
        _state.update { it.copy(durationMs = bridge.nextDurationMs, positionMs = at) }
        bridge.onAudibleSwitch()
    }

    private fun stopInternal() {
        clearArmedBridge()
        switchedBridge = null
        leaveBridge()
        livePositionMs = 0L
        cues = emptyList()
        mixBands = MixBands.NEUTRAL
        bandFilter.reset()
        timeStretch.reset(1f)
        volumeJob?.cancel()
        volumeJob = null
        tickerJob?.cancel()
        tickerJob = null
        downloadJob?.cancel()
        downloadJob = null
        heldStream.getAndSet(null)?.release()
        killDecodeProcess()
    }

    @Volatile private var retiringPlayJob: Job? = null

    private fun killDecodeProcess() {
        playJob?.let {
            it.cancel()
            retiringPlayJob = it
        }
        playJob = null
        currentProcess?.let {
            currentProcess = null
            runCatching { it.destroyForcibly() }
        }
        currentLine?.let {
            currentLine = null
            runCatching { it.close() }
        }
        fallbackLine?.let {
            fallbackLine = null
            runCatching { it.stop(); it.close() }
        }
    }

    companion object {
        private const val MIN_PLAYABLE_BYTES = 64 * 1024L
        /** Un cambio de volumen al sonar: el búfer de Windows. */
        private const val INSTANT_VOLUME_MS = 40L
        /** Audio por delante con el que Java se puede parar a limpiar la memoria. */
        private const val SAFE_PAUSE_LEAD_MS = 1_000L
        private const val CHUNK_BYTES = 2048 // 10,67 ms (512 frames) por bloque (puentes/EQ/WSOLA)
        private const val CHUNK_FRAMES = CHUNK_BYTES / 4
        private const val CHUNK_F32_BYTES = CHUNK_FRAMES * 8
        private const val NORMAL_CHUNK_FRAMES = 1024 // 21,3 ms en reproducción normal visible (2× menos despertares)
        private const val NORMAL_CHUNK_F32_BYTES = NORMAL_CHUNK_FRAMES * 8
        private const val HIDDEN_CHUNK_FRAMES = 2048 // 42,7 ms en bandeja (4× menos despertares)
        private const val HIDDEN_CHUNK_F32_BYTES = HIDDEN_CHUNK_FRAMES * 8
        private const val MAX_CHUNK_FRAMES = HIDDEN_CHUNK_FRAMES
        private const val MAX_CHUNK_F32_BYTES = HIDDEN_CHUNK_F32_BYTES
        private const val PREFILL_BYTES = 12288 // ~64 ms precargados antes de arrancar la línea (evita underruns al abrir mezcla)
        private const val MICRO_FADE_IN_FRAMES = 192 // 4 ms de entrada suave al arrancar/buscar
        private const val SYNC_RING_12K_LEN = 36_000 // ~3 s a 12 kHz para alinear el empalme de puente
        private const val SPLICE_FADE_FRAMES = BRIDGE_SPLICE_FADE_FRAMES
        private const val SPLICE_FADE_BYTES = SPLICE_FADE_FRAMES * 4
        private const val RETIRE_JOIN_TIMEOUT_MS = 750L
        /** Trozos de 10,7 ms que mira [beat]: ~32 ms, algo más que lo que tarda la carátula entre lecturas. */
        private const val BEAT_WINDOW = 6
        /** Hilo único compartido entre ambos decks: evita dos FFmpeg+ONNX en paralelo. Prioridad normal: ver [PrepWork]. */
        private val analyzeDispatcher = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "oto-desktop-analyze").apply {
                isDaemon = true
                priority = PrepWork.PRIORITY
            }
        }.asCoroutineDispatcher()
        /** Intervalo mínimo entre emisiones de `positionMs` al StateFlow de UI (~2,5 Hz visible / ~0,67 Hz en bandeja). */
        private const val STATE_EMIT_INTERVAL_NS = 400_000_000L
        private const val HIDDEN_STATE_EMIT_INTERVAL_NS = 1_500_000_000L
    }
}
