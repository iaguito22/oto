package io.github.iaguito22.oto.desktop.playback

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import io.github.iaguito22.oto.desktop.isWindowsDesktop
import timber.log.Timber
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.log10
import kotlin.math.roundToInt

/** Bytes por milisegundo de [PCM_FORMAT] (48 kHz, estéreo, 16 bits). */
internal const val PCM_BYTES_PER_MS = 192

/**
 * Adónde manda el motor el PCM. Lo que ya está aquí suena aunque Java se pare entera (una limpieza de memoria, el PC
 * ocupado por otros programas): cuanto más haya por delante, más aguanta la música.
 */
internal interface PcmOutput {
    /** Fotogramas que ya han sonado. */
    val heardFrames: Long
    /** Lo escrito que aún no ha sonado (ms). */
    val pendingMs: Long
    val isRunning: Boolean
    /** El volumen se aplica al sonar ([setVolume]) y no al escribir: puede haber mucho por delante sin retrasarlo. */
    val instantVolume: Boolean
    /** Poco por delante: durante un fundido entre dos canciones, cuyos filtros se aplican al escribir. */
    var shortLead: Boolean
    fun setVolume(linear: Float)
    /** Espera a que quepa. Vuelve sin escribir si se cierra entre medias. */
    fun write(bytes: ByteArray, offset: Int, length: Int)
    fun start()
    fun drain()
    /** Para en seco y suelta el dispositivo; se puede llamar desde otro hilo. */
    fun close()

    companion object {
        /** Con volumen inmediato. Muy por encima de la peor pausa medida (22/12: 241 ms de limpieza, 0,8 s con el PC lleno). */
        const val LEAD_MS = 1_500
        /** Lo de siempre: lo que tardan en oírse los cambios que se aplican al escribir. */
        const val SHORT_LEAD_MS = 170

        fun open(): PcmOutput {
            if (isWindowsDesktop) {
                runCatching { return DirectSoundOutput.open() }
                    .onFailure { Timber.w(it, "Sin salida DirectSound propia; se usa la de Java") }
            }
            return JavaSoundOutput(AudioSystem.getSourceDataLine(PCM_FORMAT).also { it.open(PCM_FORMAT, 32_768) })
        }
    }
}

/** La línea de Java Sound: el volumen va en las muestras, así que por delante solo puede ir lo justo. */
internal class JavaSoundOutput(private val line: SourceDataLine) : PcmOutput {
    override val heardFrames: Long get() = line.longFramePosition
    override val pendingMs: Long get() = runCatching { (line.bufferSize - line.available()).coerceAtLeast(0).toLong() / PCM_BYTES_PER_MS }.getOrDefault(0L)
    override val isRunning: Boolean get() = line.isRunning
    override val instantVolume: Boolean get() = false
    override var shortLead: Boolean = true
    override fun setVolume(linear: Float) = Unit
    override fun write(bytes: ByteArray, offset: Int, length: Int) { line.write(bytes, offset, length) }
    override fun start() = line.start()
    override fun drain() = line.drain()
    override fun close() { runCatching { line.stop(); line.close() } }
}

/**
 * Cuentas de un búfer circular que suena solo: cuánto queda por oír, dónde escribir y qué trozo ya oído hay que callar
 * para que, si nadie escribe a tiempo, se oiga silencio y no lo de hace un rato. Sin DirectSound, para poder probarlas.
 */
internal class RingClock(val size: Int, private val guardBytes: Int, private val bytesPerMs: Int = PCM_BYTES_PER_MS) {
    var writeAt = 0
        private set
    /** Bytes entre lo que suena y [writeAt]; incluye el silencio de guarda tras un vacío. */
    var pending = 0
        private set
    /** Veces que se quedó sin nada que sonar. */
    var underruns = 0
        private set
    private var playAt = 0
    private var lastNanos = 0L
    private var written = 0L
    private var heard = 0L
    private var dry = false
    /** Lo último que ha sonado y sigue sin callar, justo detrás de [playAt]. */
    private var stale = 0

    val heardBytes: Long get() = heard

    fun started(nowNanos: Long) { lastNanos = nowNanos }

    /** El dispositivo va por [play]. Si Java estuvo parada más de una vuelta, el reloj dice cuántas. */
    fun advance(play: Int, nowNanos: Long) {
        var moved = Math.floorMod(play - playAt, size).toLong()
        val elapsed = (nowNanos - lastNanos) / 1_000_000L * bytesPerMs
        val half = (size / 2).toLong()
        if (moved + half < elapsed) {
            moved += ((elapsed - moved - half - 1L) / size + 1L) * size
        }
        lastNanos = nowNanos
        playAt = play
        stale = minOf(size.toLong(), stale + moved).toInt()
        if (moved > pending) {
            if (!dry && written > 0L) underruns++
            dry = true
            pending = 0
        } else pending -= moved.toInt()
        heard = maxOf(heard, written - pending)
    }

    /** Lo que ha sonado desde la última vez, como (inicio, bytes). */
    fun takeStale(): Pair<Int, Int> {
        val n = stale
        stale = 0
        return Math.floorMod(playAt - n, size) to n
    }

    /** Tras un vacío se escribe un poco por delante de [writeCursor], la zona que el dispositivo ya ha cogido. */
    fun recover(writeCursor: Int) {
        if (!dry) return
        dry = false
        writeAt = Math.floorMod(writeCursor + guardBytes, size)
        pending = Math.floorMod(writeAt - playAt, size)
    }

    fun wrote(bytes: Int) {
        writeAt = (writeAt + bytes) % size
        pending += bytes
        written += bytes
    }
}

/**
 * DirectSound sin pasar por Java Sound (que ya lo usa por debajo, así que el dispositivo y sus cambios van igual). Java
 * Sound aplica el volumen al escribir; aquí lo aplica Windows al sonar, y por eso puede haber [PcmOutput.LEAD_MS] por
 * delante sin que el volumen ni la pausa lleguen tarde.
 */
internal class DirectSoundOutput private constructor(private val device: Com, private val buffer: Com) : PcmOutput {
    private val lock = Any()
    private val clock = RingClock(BUFFER_BYTES, GUARD_BYTES)
    private val play = IntByReference()
    private val cursor = IntByReference()
    private val p1 = PointerByReference()
    private val n1 = IntByReference()
    private val p2 = PointerByReference()
    private val n2 = IntByReference()
    @Volatile private var running = false
    @Volatile private var closed = false
    @Volatile override var shortLead: Boolean = false

    override val instantVolume: Boolean get() = true
    override val isRunning: Boolean get() = running
    override val heardFrames: Long get() = synchronized(lock) { advance(); clock.heardBytes / FRAME_BYTES }
    override val pendingMs: Long get() = synchronized(lock) { advance(); clock.pending.toLong() / PCM_BYTES_PER_MS }
    internal val underruns: Int get() = synchronized(lock) { advance(); clock.underruns }

    override fun setVolume(linear: Float) = synchronized(lock) {
        if (!closed) buffer.call(SET_VOLUME, hundredthsOfDb(linear))
        Unit
    }

    private fun advance() {
        if (!running || closed) return
        if (buffer.call(GET_POSITION, play, cursor) >= 0) clock.advance(play.value, System.nanoTime())
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        var at = offset
        val end = offset + length
        while (at < end && !closed) {
            val n = minOf(end - at, MAX_WRITE_BYTES)
            val wait = synchronized(lock) {
                if (closed) return
                advance()
                val lead = (if (shortLead) PcmOutput.SHORT_LEAD_MS else PcmOutput.LEAD_MS) * PCM_BYTES_PER_MS
                val over = clock.pending + n - lead
                if (!running) {
                    // Sin arrancar nadie lo vacía: ni esperar para siempre ni dar la vuelta pisando el principio.
                    val fit = preStartWriteBytes(clock.pending, n)
                    if (fit <= 0) return
                    fill(clock.writeAt, fit, bytes, at)
                    clock.wrote(fit)
                    at += fit
                    if (fit < n) return
                    0L
                } else if (over <= 0) {
                    clock.recover(cursor.value)
                    val (from, stale) = clock.takeStale()
                    if (stale > 0) fill(from, stale, null, 0)
                    fill(clock.writeAt, n, bytes, at)
                    clock.wrote(n)
                    at += n
                    0L
                } else (over / PCM_BYTES_PER_MS).toLong().coerceIn(2L, MAX_SLEEP_MS)
            }
            if (wait > 0L) Thread.sleep(wait)
        }
    }

    /** Copia [bytes] en el búfer circular, o silencio si es null. */
    private fun fill(ringAt: Int, length: Int, bytes: ByteArray?, from: Int) {
        var hr = buffer.call(LOCK, ringAt, length, p1, n1, p2, n2, 0)
        if (hr == DSERR_BUFFERLOST) {
            buffer.call(RESTORE)
            if (running) buffer.call(PLAY, 0, 0, DSBPLAY_LOOPING)
            hr = buffer.call(LOCK, ringAt, length, p1, n1, p2, n2, 0)
        }
        check(hr >= 0) { "DirectSound no deja escribir (0x${Integer.toHexString(hr)})" }
        val a = n1.value
        val b = p2.value?.let { n2.value } ?: 0
        if (bytes != null) {
            p1.value.write(0, bytes, from, a)
            if (b > 0) p2.value.write(0, bytes, from + a, b)
        } else {
            p1.value.clear(a.toLong())
            if (b > 0) p2.value.clear(b.toLong())
        }
        buffer.call(UNLOCK, p1.value, a, p2.value, b)
    }

    override fun start() = synchronized(lock) {
        if (closed || running) return
        val hr = buffer.call(PLAY, 0, 0, DSBPLAY_LOOPING)
        check(hr >= 0) { "DirectSound no arranca (0x${Integer.toHexString(hr)})" }
        clock.started(System.nanoTime())
        running = true
    }

    override fun drain() {
        while (!closed && isRunning && pendingMs > 0L) Thread.sleep(minOf(pendingMs + 1L, MAX_SLEEP_MS))
    }

    override fun close() = synchronized(lock) {
        if (closed) return
        closed = true
        running = false
        buffer.call(STOP)
        buffer.call(RELEASE)
        device.call(RELEASE)
        Unit
    }

    /** Un objeto COM: sus funciones, por orden en la tabla. */
    private class Com(private val self: Pointer) {
        private val table = self.getPointer(0)
        private val functions = HashMap<Int, Function>()
        fun call(index: Int, vararg args: Any?): Int =
            functions.getOrPut(index) { Function.getFunction(table.getPointer(index.toLong() * Native.POINTER_SIZE), Function.ALT_CONVENTION) }
                .invokeInt(arrayOf(self, *args))
    }

    private interface DSound : StdCallLibrary {
        fun DirectSoundCreate8(device: Pointer?, out: PointerByReference, outer: Pointer?): Int
    }

    companion object {
        /** Más que lo que se llena: si Java se para más que [PcmOutput.LEAD_MS], lo que sigue es silencio y no lo ya oído. */
        private const val BUFFER_BYTES = 4_000 * PCM_BYTES_PER_MS
        private const val GUARD_BYTES = 20 * PCM_BYTES_PER_MS
        private const val MAX_WRITE_BYTES = 50 * PCM_BYTES_PER_MS
        private const val MAX_SLEEP_MS = 20L
        private const val FRAME_BYTES = 4L

        // IUnknown, IDirectSound8 e IDirectSoundBuffer (dsound.h).
        private const val RELEASE = 2
        private const val CREATE_BUFFER = 3
        private const val SET_COOPERATIVE_LEVEL = 6
        private const val GET_POSITION = 4
        private const val LOCK = 11
        private const val PLAY = 12
        private const val SET_VOLUME = 15
        private const val STOP = 18
        private const val UNLOCK = 19
        private const val RESTORE = 20
        private const val DSSCL_PRIORITY = 2
        private const val DSBPLAY_LOOPING = 1
        private const val DSBCAPS_CTRLVOLUME = 0x80
        private const val DSBCAPS_GLOBALFOCUS = 0x8000
        private const val DSBCAPS_GETCURRENTPOSITION2 = 0x10000
        private const val DSERR_BUFFERLOST = 0x88780096.toInt()

        internal fun preStartWriteBytes(pending: Int, requested: Int, size: Int = BUFFER_BYTES): Int =
            minOf(requested, (size - pending).coerceAtLeast(0))

        internal fun hundredthsOfDb(linear: Float): Int =
            if (!(linear > 0.00001f)) -10_000 else (2_000f * log10(linear)).roundToInt().coerceIn(-10_000, 0)

        private val library by lazy { Native.load("dsound", DSound::class.java) }

        fun open(): DirectSoundOutput {
            val out = PointerByReference()
            fun ok(hr: Int, what: String) = check(hr >= 0) { "$what: 0x${Integer.toHexString(hr)}" }
            ok(library.DirectSoundCreate8(null, out, null), "DirectSoundCreate8")
            val device = Com(out.value)
            try {
                ok(device.call(SET_COOPERATIVE_LEVEL, User32.INSTANCE.GetDesktopWindow().pointer, DSSCL_PRIORITY), "SetCooperativeLevel")
                val f: AudioFormat = PCM_FORMAT
                // WAVEFORMATEX
                val wave = Memory(18).apply {
                    clear()
                    setShort(0, 1); setShort(2, f.channels.toShort()); setInt(4, f.sampleRate.toInt())
                    setInt(8, f.sampleRate.toInt() * f.frameSize); setShort(12, f.frameSize.toShort()); setShort(14, f.sampleSizeInBits.toShort())
                }
                // DSBUFFERDESC (64 bits: el puntero va alineado a 8, y detrás un GUID de 16 bytes)
                val desc = Memory(40).apply {
                    clear()
                    setInt(0, 40); setInt(4, DSBCAPS_CTRLVOLUME or DSBCAPS_GLOBALFOCUS or DSBCAPS_GETCURRENTPOSITION2)
                    setInt(8, BUFFER_BYTES); setPointer(16, wave)
                }
                ok(device.call(CREATE_BUFFER, desc, out, null), "CreateSoundBuffer")
                val buffer = Com(out.value)
                return try {
                    DirectSoundOutput(device, buffer).apply {
                        fill(0, BUFFER_BYTES, null, 0)
                    }
                } catch (t: Throwable) {
                    buffer.call(RELEASE)
                    throw t
                }
            } catch (t: Throwable) {
                device.call(RELEASE)
                throw t
            }
        }
    }
}
