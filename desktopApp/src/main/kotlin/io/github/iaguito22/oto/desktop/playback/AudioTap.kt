package io.github.iaguito22.oto.desktop.playback

/**
 * Copia de lo que Oto manda a la tarjeta de sonido, para el fondo de escritorio vivo. Solo trabaja si [active]
 * (el fondo está encendido): entonces cada trozo PCM estéreo s16le que se escribe en la línea se guarda en mono.
 *
 * [read] devuelve las muestras que están sonando AHORA: las que la línea ya ha reproducido según su posición, no las
 * que se acaban de escribir (que sonarán dentro de lo que tarde el búfer de la línea).
 */
internal object AudioTap {
    @Volatile var active = false
        set(value) {
            field = value
            if (!value) ring = null
        }
    private const val SIZE = 1 shl 17                 // 2,7 s a 48 kHz: más que PcmOutput.LEAD_MS
    private const val MASK = SIZE - 1
    // Asignación perezosa: 0 KB mientras el fondo vivo esté apagado (antes 256 KB permanentes).
    @Volatile private var ring: FloatArray? = null
    @Volatile private var written = 0L                // fotogramas escritos desde que se abrió la línea actual (SPSC sin bloqueo)
    @Volatile private var line: Any? = null
    @Volatile private var played: (() -> Long)? = null
    @Volatile private var volume: () -> Float = { 1f }

    private fun ensureRing(): FloatArray = ring ?: synchronized(this) {
        ring ?: FloatArray(SIZE).also { ring = it }
    }

    /** El motor abre una línea nueva (canción, salto o cambio de dispositivo): se empieza a contar de cero. */
    @Synchronized fun attach(owner: Any, volume: () -> Float = { 1f }, playedFrames: () -> Long) {
        line = null; played = null
        this.volume = volume
        ring?.fill(0f)
        written = 0L
        played = playedFrames
        line = owner
    }

    @Synchronized fun detach(owner: Any) {
        if (line === owner) { line = null; played = null }
    }

    /** Un trozo PCM estéreo s16le (4 bytes por fotograma) tal y como va a la línea. Sin bloqueo con la UI. */
    fun write(owner: Any, pcm: ByteArray, len: Int) {
        if (line !== owner) return
        // Apagado solo se cuenta: al encenderlo a mitad de canción (el fondo vivo se reabre al destaparse), [read] sigue
        // sabiendo qué está sonando. Sin contarlo, el visualizador iba adelantado lo que guarda la línea (~128 ms).
        if (!active) { written += len / 4; return }
        val buf = ensureRing()
        var i = 0
        var w = written
        val lim = len - 3
        while (i < lim) {
            val l = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 255)).toShort()
            val r = ((pcm[i + 3].toInt() shl 8) or (pcm[i + 2].toInt() and 255)).toShort()
            buf[(w.toInt()) and MASK] = (l + r) * (1f / 65536f)
            w++; i += 4
        }
        written = w
    }

    /**
     * Copia en [out] las últimas `out.size` muestras que ya han sonado (desplazadas [shiftFrames], positivo = más
     * adelante). Devuelve false si no hay nada sonando.
     */
    fun read(out: FloatArray, shiftFrames: Long = 0L): Boolean {
        val p = played ?: return false.also { out.fill(0f) }
        val buf = ring ?: return false.also { out.fill(0f) }
        if (line == null) { out.fill(0f); return false }
        val w = written
        val playedPos = try { p() } catch (_: Throwable) { w }
        val end = (playedPos + shiftFrames).coerceIn(0L, w)
        if (end <= 0L) { out.fill(0f); return false }
        val n = out.size
        val start = end - n
        val validMin = maxOf(0L, w - SIZE)
        if (start >= validMin) {
            val startIdx = start.toInt() and MASK
            val first = minOf(n, SIZE - startIdx)
            buf.copyInto(out, 0, startIdx, startIdx + first)
            if (first < n) buf.copyInto(out, first, 0, n - first)
        } else {
            val zeros = (validMin - start).coerceAtMost(n.toLong()).toInt()
            if (zeros > 0) out.fill(0f, 0, zeros)
            val rem = n - zeros
            if (rem > 0) {
                val startIdx = validMin.toInt() and MASK
                val first = minOf(rem, SIZE - startIdx)
                buf.copyInto(out, zeros, startIdx, startIdx + first)
                if (first < rem) buf.copyInto(out, zeros + first, 0, rem - first)
            }
        }
        // El volumen que la salida aplica al sonar no está en las muestras.
        val gain = volume()
        if (gain != 1f) for (i in out.indices) out[i] *= gain
        return true
    }
}
