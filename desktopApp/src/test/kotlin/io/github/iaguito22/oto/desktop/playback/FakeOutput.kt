package io.github.iaguito22.oto.desktop.playback

/** Salida sin dispositivo: suena a su ritmo ([speed] veces más deprisa), con la reserva de la de verdad, y dice qué se oye. */
internal class FakeOutput(private val speed: Double = 1.0, private val leadMs: Int = PcmOutput.LEAD_MS, record: Boolean = false) : PcmOutput {
    /** Lo escrito, PCM16 estéreo, si se pidió: [heardFrames] dice qué trama se oye. */
    val recorded: java.io.ByteArrayOutputStream? = if (record) java.io.ByteArrayOutputStream() else null
    @Volatile private var written = 0L
    @Volatile private var startedNs = 0L
    @Volatile private var closed = false
    private var baseFrames = 0L
    private var baseNs = 0L

    override val heardFrames: Long @Synchronized get() {
        if (startedNs == 0L) return 0L
        val now = System.nanoTime()
        // Si se vacía, el reloj se para con ella: lo escrito después suena detrás, no a la vez.
        val played = baseFrames + ((now - baseNs) / 1e9 * 48_000 * speed).toLong()
        if (played >= written) { baseFrames = written; baseNs = now; return written }
        return played
    }
    override val pendingMs: Long get() = (written - heardFrames) / 48
    override val isRunning: Boolean get() = startedNs != 0L && !closed
    override val instantVolume: Boolean get() = true
    @Volatile override var shortLead: Boolean = false
    override fun setVolume(linear: Float) = Unit
    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        while (!closed && isRunning && pendingMs > (if (shortLead) PcmOutput.SHORT_LEAD_MS else leadMs)) Thread.sleep(1)
        if (closed) return
        synchronized(this) { heardFrames; written += length / 4; recorded?.write(bytes, offset, length) }
    }
    override fun start() = synchronized(this) { baseNs = System.nanoTime(); startedNs = baseNs }
    override fun drain() { while (!closed && isRunning && pendingMs > 0) Thread.sleep(1) }
    override fun close() { closed = true }
}
