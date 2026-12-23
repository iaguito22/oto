package io.github.iaguito22.oto.dj

/**
 * Sesiones, mezclas y ruido de fondo de horas. Ni se bajan ni se analizan enteras: 10 h son ~600 MB y su análisis pide
 * más memoria de la que tiene Oto. Se baja lo que se va a oír ([AHEAD_MS]) y se analizan los dos sitios donde puede haber
 * mezcla: el principio (cuando entra) y el final (cuando sale, [AudioAnalysisCache.outgoing]).
 */
object LongAudio {
    /** Desde aquí es larga. Por debajo todo sigue igual: entera y analizada entera. */
    const val LONG_MS = 20 * 60_000L

    /** Lo que se analiza del principio y del final: como una canción larga normal, unos 7 MB. */
    const val EDGE_MS = 6 * 60_000L

    /** Lo que se baja por delante de lo que suena (~12 MB). Más que [EDGE_MS]: el final llega a tiempo de analizarlo. */
    const val AHEAD_MS = 10 * 60_000L

    /** Sin duración, por tamaño: a 128 kbps. */
    private const val DEFAULT_BYTES_PER_MS = 16.0

    fun isLong(durationMs: Long): Boolean = durationMs > LONG_MS

    /** Duración aproximada cuando YouTube no la da con la canción (0 si tampoco hay tamaño). */
    fun estimateMs(durationMs: Long, bytes: Long?, bitrate: Int?): Long = when {
        durationMs > 0L -> durationMs
        bytes == null || bytes <= 0L -> 0L
        else -> (bytes / (bitrate?.takeIf { it > 0 }?.let { it / 8_000.0 } ?: DEFAULT_BYTES_PER_MS)).toLong()
    }

    /** Los bytes de los primeros [ms], de un total de [bytes] y [durationMs]. */
    fun bytesFor(ms: Long, bytes: Long, durationMs: Long): Long =
        if (durationMs <= 0L) bytes else (bytes.toDouble() * ms / durationMs).toLong().coerceIn(0L, bytes)

    /** Lo que hay que bajar de una larga para analizar su principio; null si no es larga (entonces, entera). */
    fun headBytes(bytes: Long?, durationMs: Long): Long? {
        val known = bytes?.takeIf { it > 0L }
        val ms = estimateMs(durationMs, known, null)
        if (!isLong(ms)) return null
        // Sin tamaño, con margen: a 160 kbps.
        return if (known != null) bytesFor(EDGE_MS, known, ms) else EDGE_MS * 20L
    }

    /** El análisis que hace falta para que entre bien: entero o, si es larga, el principio. */
    fun analyzedEnough(audio: AudioMetrics?): Boolean = audio != null && audio.analysisVersion >= AudioMetrics.VERSION &&
        (audio.coversWholeSong || isLong(audio.durationMs) && audio.analyzedMs >= EDGE_MS - SLACK_MS)

    /**
     * El análisis de los últimos minutos, contado desde el principio de la canción: [tail] salió de decodificar desde
     * [fromMs]. Vale solo para mezclar su final; lo de antes queda sin compases ni pulsos.
     */
    fun tail(tail: AudioMetrics, fromMs: Long, totalMs: Long): AudioMetrics {
        fun Long.at() = (this + fromMs).coerceAtMost(totalMs)
        val step = tail.energyCurveStepMs.coerceAtLeast(1L)
        val mean = tail.energyCurve.ifEmpty { listOf(0) }.average().toInt()
        return tail.copy(
            durationMs = totalMs,
            analyzedMs = totalMs,
            beatPhaseMs = tail.beatPhaseMs + fromMs,
            downbeatPhaseMs = tail.downbeatPhaseMs + fromMs,
            introEndMs = 0L,
            firstSoundMs = 0L,
            dropMs = if (tail.dropMs > 0L) tail.dropMs.at() else 0L,
            outroStartMs = tail.outroStartMs.at(),
            lastSoundMs = tail.lastSoundMs.at(),
            beatGrid = tail.beatGrid.map { it + fromMs },
            downbeats = tail.downbeats.map { it + fromMs },
            bars = tail.bars.map { it.copy(startMs = it.startMs + fromMs, endMs = it.endMs + fromMs) },
            energyCurve = if (tail.energyCurve.isEmpty()) emptyList() else List((fromMs / step).toInt()) { mean } + tail.energyCurve,
        )
    }

    private const val SLACK_MS = 15_000L
}
