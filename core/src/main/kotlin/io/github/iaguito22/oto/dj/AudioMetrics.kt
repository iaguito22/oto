package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.OtoDirs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Métricas reales extraídas del audio de una pista (PCM o curva de bombos/energía) y cacheadas por [trackId].
 * Sirve para cuadrar transiciones al beat/downbeat, igualar loudness, corregir el [VibeScore] y elegir segmentos
 * en DJ rápido sin depender de letras sincronizadas.
 */
data class AudioMetrics(
    val trackId: String,
    /** Tempo estimado en BPM; null si no hay pulso claro (ambiente, intro hablada, silencio…). */
    val bpm: Double? = null,
    /** Fiabilidad del BPM estimado (0.0 a 1.0). */
    val bpmConfidence: Double = 0.0,
    /** Fase del primer pulso/beat detectado (ms). */
    val beatPhaseMs: Long = 0L,
    /** Fase del primer tiempo fuerte de compás 4/4 (ms), para alinear entradas en downbeat. */
    val downbeatPhaseMs: Long = 0L,
    /** Loudness integrado aproximado en dBFS (-60.0 a -0.5). */
    val rmsDb: Double = -14.0,
    /** Rango dinámico en dB (percentil 95 menos percentil 20 en zonas activas). */
    val dynamicRangeDb: Double = 8.0,
    /** Fuerza/densidad percusiva de bombos (0.0 a 1.0). */
    val beatStrength: Double = 0.5,
    /** Fin de la intro suave o silencio inicial (ms). */
    val introEndMs: Long = 0L,
    /** Instante del primer drop o entrada de energía principal (ms). */
    val dropMs: Long = 0L,
    /** Inicio del silencio/outro final (ms) antes del fin de la pista. */
    val outroStartMs: Long = 0L,
    /** Duración analizada (ms). */
    val durationMs: Long = 0L,
    val analyzedAt: Long = System.currentTimeMillis(),
    /** Curva compacta de intensidad combinada (RMS + densidad de bombos, 0..100) en cubos de [energyCurveStepMs]. */
    val energyCurve: List<Int> = emptyList(),
    val energyCurveStepMs: Long = 1_000L,
    /**
     * Rejilla local de beats. Con la IA ([downbeats] no vacía): todos los pulsos de la canción. Sin ella (análisis de
     * antes): un beat real (ms) por cada trozo de ~8 s donde el pulso es claro. Las canciones grabadas no van a tempo
     * fijo y un BPM redondeado se desvía cientos de ms al final; con esto la fase se mide cerca del punto de la mezcla.
     * Vacía si el análisis no viene del audio decodificado (curva en vivo, sin posición exacta).
     */
    val beatGrid: List<Long> = emptyList(),
    /** Cuánto audio se decodificó de verdad (ms). 0 si viene de la curva en vivo. Con solo el principio, se repite. */
    val analyzedMs: Long = 0L,
    /** LUFS integrados reales BS.1770-4 (dBFS ponderado K). */
    val integratedLufs: Double = rmsDb,
    val keyName: String = "",
    val camelot: String = "",
    val keyConfidence: Double = 0.0,
    val globalChroma: List<Float> = emptyList(),
    val firstSoundMs: Long = introEndMs,
    val lastSoundMs: Long = outroStartMs,
    val downbeatPhase: Int = 0,
    val bars: List<BarFeature> = emptyList(),
    /** Versión del analizador que generó estas métricas (v5 compatible con v6 hasta re-análisis oportunista). */
    val analysisVersion: Int = VERSION,
    /**
     * Los «1» (tiempos fuertes, ms) de la rejilla de la IA (Beat This!, ver `dj/beat`), cada uno en un pulso de
     * [beatGrid]. Vacía sin la IA: entonces la rejilla es la escasa de siempre.
     */
    val downbeats: List<Long> = emptyList(),
) {
    /** Si los pulsos y los «1» salen de la IA (todos los pulsos, no anclas cada 8 s). */
    val neuralGrid: Boolean get() = downbeats.isNotEmpty()

    /** Si el análisis salió de la canción entera (y no solo del principio que había en caché al precargar). */
    val coversWholeSong: Boolean get() = analyzedMs > 0L && (durationMs <= 0L || analyzedMs >= durationMs - WHOLE_SLACK_MS)

    /**
     * Entero y del análisis de ahora (rejilla de Beat This). Uno entero de una versión anterior se vuelve a analizar: si
     * no, su rejilla vieja mandaba en las mezclas para siempre (el escritorio ya lo miraba; Android no).
     */
    val isCurrentWhole: Boolean get() = coversWholeSong && analysisVersion >= VERSION

    /**
     * Este análisis (de lo que había bajado) es solo el principio de una canción de [totalMs]. Su «outro» y su «último
     * sonido» eran donde se acababa lo analizado (medido: 56 s de 185): el plan ponía ahí el cambio, a veces antes de
     * donde iba la canción, y el trozo del DJ rápido se cortaba ahí. El final aún no se conoce: el de la canción.
     */
    fun asPartOf(totalMs: Long): AudioMetrics {
        val analyzed = durationMs
        val total = maxOf(totalMs, analyzed)
        if (total <= analyzed + WHOLE_SLACK_MS) return copy(durationMs = total, analyzedMs = analyzed)
        return copy(durationMs = total, analyzedMs = analyzed, outroStartMs = total, lastSoundMs = total)
    }

    /** Periodo de un beat en ms, o null si no hay BPM válido. */
    val beatPeriodMs: Double? get() = bpm?.takeIf { it > 0.0 }?.let { 60_000.0 / it }

    /** Si el pulso es lo bastante claro para cuadrar beats con otra canción. */
    val beatReliable: Boolean get() = bpm != null && bpmConfidence >= BEAT_MATCH_CONFIDENCE && beatGrid.isNotEmpty()

    /** El beat más cercano a [t] según la rejilla local, o null si no hay pulso claro cerca. */
    fun nearestBeatMs(t: Long): Double? {
        val period = beatPeriodMs ?: return null
        if (beatGrid.isEmpty()) return null
        var i = beatGrid.binarySearch(t)
        if (i < 0) i = -i - 1
        val anchor = listOfNotNull(beatGrid.getOrNull(i - 1), beatGrid.getOrNull(i)).minByOrNull { abs(it - t) } ?: return null
        if (abs(anchor - t) > MAX_ANCHOR_DISTANCE_MS) return null
        val k = kotlin.math.round((t - anchor) / period)
        return anchor + k * period
    }

    /**
     * El periodo de beat cerca de [t], medido entre dos anclas de la rejilla (las grabaciones no van a tempo fijo):
     * para que un bucle de cuatro beats dure justo cuatro beats de esa parte de la canción.
     */
    fun localPeriodMs(t: Long): Double? {
        val period = beatPeriodMs ?: return null
        if (beatGrid.size < 2) return period
        var i = beatGrid.binarySearch(t)
        if (i < 0) i = -i - 1
        var ai = (i - 2).coerceAtLeast(0)
        var bi = (i + 1).coerceAtMost(beatGrid.lastIndex)
        // Con la IA hay un ancla por pulso: se abre hasta ~8 s alrededor (la de antes ya abarca más).
        if (neuralGrid) {
            while (beatGrid[bi] - beatGrid[ai] < 8_000L && (ai > 0 || bi < beatGrid.lastIndex)) {
                if (ai > 0 && t - beatGrid[ai] < 4_000L) ai--
                else if (bi < beatGrid.lastIndex) bi++
                else ai--
            }
        }
        val a = beatGrid[ai]
        val b = beatGrid[bi]
        if (b - a < 4_000L || abs(a - t) > 30_000L || abs(b - t) > 30_000L) return period
        val n = kotlin.math.round((b - a) / period)
        if (n < 1.0) return period
        val local = (b - a) / n
        return if (abs(local / period - 1.0) <= 0.02) local else period
    }

    /** Cuánto va [t] por delante del beat más cercano, en fracción de beat (−0,5…0,5). null sin rejilla cerca. */
    fun beatOffset(t: Long): Double? {
        val period = beatPeriodMs ?: return null
        val beat = nearestBeatMs(t) ?: return null
        return ((t - beat) / period).coerceIn(-0.5, 0.5)
    }

    /** Devuelve `(energíaMedia, energíaMáxima)` en escala 0..100 para `[startMs, endMs]`, o null sin curva. */
    fun windowEnergyStats(startMs: Long, endMs: Long): Pair<Double, Int>? {
        if (energyCurve.isEmpty() || energyCurveStepMs <= 0L) return null
        val lo = (startMs.coerceAtLeast(0L) / energyCurveStepMs).toInt().coerceIn(0, energyCurve.lastIndex)
        val hi = (endMs.coerceAtLeast(startMs) / energyCurveStepMs).toInt().coerceIn(lo, energyCurve.lastIndex)
        var sum = 0.0
        var maxV = 0
        var count = 0
        for (i in lo..hi) {
            val v = energyCurve[i]
            sum += v
            if (v > maxV) maxV = v
            count++
        }
        return if (count == 0) null else (sum / count) to maxV
    }

    /**
     * Busca dentro de `[minMs, maxMs]` el inicio de ventana de duración [windowMs] más suave y relajada
     * (baja energía RMS y baja densidad de bombos), evitando caer encima de un estribillo o drop intenso.
     */
    fun findSoftTransitionStartMs(
        minMs: Long,
        maxMs: Long,
        windowMs: Long,
        preferLate: Boolean = false,
        preferDownbeat: Boolean = true,
    ): Long? {
        if (energyCurve.isEmpty() || energyCurveStepMs <= 0L) return null
        val lo = minMs.coerceAtLeast(0L)
        val hi = maxOf(lo, maxMs)
        if (hi <= lo) return snapBeatMs(lo, lo, hi, preferDownbeat)

        val active = energyCurve.filter { it >= 5 }
        if (active.isEmpty()) return null
        val avgTrackEnergy = active.average()
        val chorusThreshold = maxOf(62.0, avgTrackEnergy * 1.12)
        val step = energyCurveStepMs.coerceAtLeast(500L)
        val win = windowMs.coerceAtLeast(step)

        var bestStart = lo
        var bestAvg = Double.MAX_VALUE
        var bestCost = Double.POSITIVE_INFINITY

        fun evalCandidate(t: Long) {
            val stats = windowEnergyStats(t, t + win) ?: return
            val (avgE, maxE) = stats
            val silencePenalty = if (avgE < 4.0 && avgTrackEnergy >= 12.0) 35.0 else 0.0
            val peakPenalty = if (maxE > chorusThreshold) (maxE - chorusThreshold) * 1.4 else 0.0
            val frac = (t - lo).toDouble() / (hi - lo).coerceAtLeast(1L)
            val posPenalty = if (preferLate) (1.0 - frac) * 5.0 else frac * 5.0
            val cost = avgE + 0.55 * maxE + silencePenalty + peakPenalty + posPenalty
            if (cost < bestCost) {
                bestCost = cost
                bestAvg = avgE
                bestStart = t
            }
        }

        var t = lo
        while (t < hi) {
            evalCandidate(t)
            t += step
        }
        evalCandidate(hi)

        val snapWindow = minOf(650L, win / 4L)
        val snapped = snapBeatMs(
            targetMs = bestStart,
            minMs = maxOf(lo, bestStart - snapWindow),
            maxMs = minOf(hi, bestStart + snapWindow),
            preferDownbeat = preferDownbeat,
        )
        val snappedStats = windowEnergyStats(snapped, snapped + win)
        return if (snappedStats != null && snappedStats.first <= bestAvg + 12.0) snapped else bestStart
    }

    /**
     * Busca la respiración previa suave justo antes de un drop/estribillo ([dropMs]) para que la pista entrante
     * empiece relajada y suba de forma natural hacia el pico en vez de entrar encima del golpe.
     */
    fun findPreDropBreathMs(
        minMs: Long,
        maxDropMs: Long,
        leadMinMs: Long = 4_000L,
        leadMaxMs: Long = 10_000L,
        mixWindowMs: Long = 4_000L,
    ): Long? {
        if (energyCurve.isEmpty() || energyCurveStepMs <= 0L) return null
        val loBound = minMs.coerceAtLeast(0L)
        if (dropMs > loBound + leadMinMs && dropMs <= maxDropMs) {
            val winStartMin = maxOf(loBound, dropMs - leadMaxMs)
            val winStartMax = maxOf(winStartMin, dropMs - leadMinMs)
            val dropStats = windowEnergyStats(dropMs, dropMs + 6_000L)
            val soft = findSoftTransitionStartMs(
                minMs = winStartMin,
                maxMs = winStartMax,
                windowMs = minOf(mixWindowMs, maxOf(1_500L, dropMs - winStartMax)),
                preferLate = false,
                preferDownbeat = true,
            )
            if (soft != null) {
                val softStats = windowEnergyStats(soft, soft + mixWindowMs)
                if (dropStats == null || softStats == null || softStats.first <= dropStats.first * 0.92) {
                    return soft
                }
            }
        }
        // Respaldo: buscar en la primera parte una zona suave seguida en 4–12 s por una subida clara.
        val scanHi = maxOf(loBound, maxDropMs)
        if (scanHi <= loBound) return null
        val step = energyCurveStepMs.coerceAtLeast(500L)
        var bestT: Long? = null
        var bestScore = Double.POSITIVE_INFINITY
        var t = loBound
        while (t <= scanHi) {
            val here = windowEnergyStats(t, t + mixWindowMs)
            val ahead = windowEnergyStats(t + mixWindowMs, t + mixWindowMs + 8_000L)
            if (here != null && ahead != null && here.first >= 4.0 && ahead.first - here.first >= 12.0) {
                val score = here.first + 0.5 * here.second - 0.35 * (ahead.first - here.first)
                if (score < bestScore) {
                    bestScore = score
                    bestT = t
                }
            }
            t += step
        }
        return bestT?.let {
            snapBeatMs(it, maxOf(loBound, it - 600L), minOf(scanHi, it + 600L), preferDownbeat = true)
        }
    }

    /**
     * Ajusta [targetMs] al beat (o downbeat si [preferDownbeat]) más cercano dentro de `[minMs, maxMs]`.
     * Si no hay BPM fiable o ningún pulso cabe en el rango, devuelve [targetMs] acotado al rango.
     */
    fun snapBeatMs(
        targetMs: Long,
        minMs: Long = 0L,
        maxMs: Long = Long.MAX_VALUE,
        preferDownbeat: Boolean = true,
    ): Long {
        val lo = minMs.coerceAtLeast(0L)
        val hi = maxOf(lo, maxMs)
        val clamped = targetMs.coerceIn(lo, hi)
        val period = beatPeriodMs ?: return clamped
        if (bpmConfidence < MIN_SNAP_CONFIDENCE) return clamped
        // Con la IA, al «1» o pulso de verdad más cercano dentro del rango (sin suponer tempo fijo).
        if (neuralGrid) {
            nearestIn(if (preferDownbeat) downbeats else beatGrid, clamped, lo, hi)?.let { return it }
            if (preferDownbeat) nearestIn(beatGrid, clamped, lo, hi)?.let { return it }
            return clamped
        }
        val step = if (preferDownbeat) period * 4.0 else period
        val phase = (if (preferDownbeat) downbeatPhaseMs else beatPhaseMs).toDouble()
        val k = kotlin.math.round((clamped - phase) / step)
        var best = (phase + k * step).roundToLong()
        if (best < lo) best = (phase + (k + 1.0) * step).roundToLong()
        if (best > hi) best = (phase + (k - 1.0) * step).roundToLong()
        if (best in lo..hi) return best
        if (preferDownbeat) return snapBeatMs(targetMs, lo, hi, preferDownbeat = false)
        return clamped
    }

    private fun nearestIn(sorted: List<Long>, t: Long, lo: Long, hi: Long): Long? {
        var i = sorted.binarySearch(t)
        if (i >= 0) return sorted[i].takeIf { it in lo..hi }
        i = -i - 1
        var best: Long? = null
        // El más cercano dentro de [lo, hi], mirando hacia los dos lados.
        var k = i - 1
        while (k >= 0 && sorted[k] > hi) k--
        if (k >= 0 && sorted[k] >= lo) best = sorted[k]
        k = i
        while (k < sorted.size && sorted[k] < lo) k++
        if (k < sorted.size && sorted[k] <= hi && (best == null || abs(sorted[k] - t) < abs(best - t))) best = sorted[k]
        return best
    }

    /** Convierte las métricas físicas en un [VibeScore] real para complementar o corregir la heurística de texto. */
    fun toVibeScore(baseTags: Set<String> = emptySet()): VibeScore =
        vibeScoreOf(rmsDb, bpm, beatStrength, dynamicRangeDb, baseTags)

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", trackId)
        if (bpm != null) put("bpm", bpm)
        put("conf", bpmConfidence)
        put("bp", beatPhaseMs)
        put("dbp", downbeatPhaseMs)
        put("rms", rmsDb)
        put("dr", dynamicRangeDb)
        put("bs", beatStrength)
        put("ie", introEndMs)
        put("drop", dropMs)
        put("os", outroStartMs)
        put("dur", durationMs)
        put("at", analyzedAt)
        if (energyCurve.isNotEmpty()) {
            put("ec", energyCurve.joinToString(","))
            put("ecs", energyCurveStepMs)
        }
        if (beatGrid.isNotEmpty()) put("bg", beatGrid.joinToString(","))
        if (downbeats.isNotEmpty()) put("nd", downbeats.joinToString(","))
        put("am", analyzedMs)
        put("lufs", (integratedLufs * 100.0).roundToInt() / 100.0)
        if (keyName.isNotEmpty()) put("key", keyName)
        if (camelot.isNotEmpty()) put("cam", camelot)
        put("kconf", (keyConfidence * 1000.0).roundToInt() / 1000.0)
        if (globalChroma.size == 12) put("gc", globalChroma.joinToString(",") { "%.3f".format(java.util.Locale.ROOT, it) })
        put("fsm", firstSoundMs)
        put("lsm", lastSoundMs)
        put("dbi", downbeatPhase)
        if (bars.isNotEmpty()) {
            val arr = JSONArray()
            for (b in bars) arr.put(b.toJson())
            put("bars", arr)
        }
        put("v", analysisVersion)
    }

    companion object {
        private const val MIN_SNAP_CONFIDENCE = 0.25
        /** Desde cuánta fiabilidad del BPM se cuadran beats entre dos canciones. */
        const val BEAT_MATCH_CONFIDENCE = 0.45
        private const val MAX_ANCHOR_DISTANCE_MS = 12_000L
        private const val WHOLE_SLACK_MS = 8_000L
        /**
         * Sube al cambiar lo que se calcula; v5–v7 siguen siendo válidas en caché mientras se reanaliza en segundo plano.
         * v8: rejilla de la IA (todos los pulsos y los «1»).
         */
        const val VERSION = 8
        const val MIN_COMPAT_VERSION = 5

        fun fromJson(o: JSONObject): AudioMetrics? {
            val id = o.optString("id").ifEmpty { return null }
            val version = o.optInt("v", 1)
            if (version < MIN_COMPAT_VERSION) return null
            val ecRaw = o.optString("ec", "")
            val energyCurve = if (ecRaw.isNotEmpty()) {
                ecRaw.split(',').mapNotNull { it.trim().toIntOrNull()?.coerceIn(0, 100) }
            } else emptyList()
            val energyCurveStepMs = o.optLong("ecs", 1_000L).coerceAtLeast(250L)
            val rms = o.optDouble("rms", -14.0)
            val ie = o.optLong("ie", 0L)
            val os = o.optLong("os", 0L)
            val gc = BarFeature.parseChroma(o.optString("gc", ""))
            val barsArr = o.optJSONArray("bars")
            val barsList = if (barsArr != null) {
                buildList(barsArr.length()) {
                    for (i in 0 until barsArr.length()) {
                        barsArr.optJSONObject(i)?.let { BarFeature.fromJson(it) }?.let(::add)
                    }
                }
            } else emptyList()
            return AudioMetrics(
                trackId = id,
                bpm = if (o.has("bpm") && !o.isNull("bpm")) o.optDouble("bpm").takeIf { it > 0.0 } else null,
                bpmConfidence = o.optDouble("conf", 0.0),
                beatPhaseMs = o.optLong("bp", 0L),
                downbeatPhaseMs = o.optLong("dbp", 0L),
                rmsDb = rms,
                dynamicRangeDb = o.optDouble("dr", 8.0),
                beatStrength = o.optDouble("bs", 0.5),
                introEndMs = ie,
                dropMs = o.optLong("drop", 0L),
                outroStartMs = os,
                durationMs = o.optLong("dur", 0L),
                analyzedAt = o.optLong("at", 0L),
                energyCurve = energyCurve,
                energyCurveStepMs = energyCurveStepMs,
                beatGrid = o.optString("bg", "").split(',').mapNotNull { it.trim().toLongOrNull() },
                analyzedMs = o.optLong("am", 0L),
                integratedLufs = o.optDouble("lufs", rms),
                keyName = o.optString("key", ""),
                camelot = o.optString("cam", ""),
                keyConfidence = o.optDouble("kconf", 0.0),
                globalChroma = gc,
                firstSoundMs = o.optLong("fsm", ie),
                lastSoundMs = o.optLong("lsm", os),
                downbeatPhase = o.optInt("dbi", 0),
                bars = barsList,
                analysisVersion = version,
                downbeats = o.optString("nd", "").split(',').mapNotNull { it.trim().toLongOrNull() },
            )
        }
    }
}

/**
 * Caché persistente por `track.id` de métricas de audio reales ([AudioMetrics]) compartida entre Android y Desktop.
 *
 * Guarda un archivo por pista (`<carpeta>/<id>.json`) y mantiene una caché LRU acotada en memoria (~5 MB en vez de
 * retener 2.000 análisis completos en heap). Si existe el monolito antiguo (`audio-analysis.json`), se migra una sola
 * vez de forma perezosa.
 */
class AudioAnalysisCache(
    private val file: File? = File(OtoDirs.cacheDir, "dj/audio-analysis.json"),
) {
    private val entryDir: File? = file?.let { File(it.parentFile, it.nameWithoutExtension) }
    private val maxMemEntries: Int = if (file != null) MAX_MEM_ENTRIES else MAX_ENTRIES
    private val lock = Any()
    private val cache = object : LinkedHashMap<String, AudioMetrics>(minOf(maxMemEntries, 128), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AudioMetrics>?): Boolean = size > maxMemEntries
    }
    private val dirty = HashMap<String, AudioMetrics>()
    @Volatile private var migrated = false
    @Volatile private var diskIndexLoaded = false
    private val knownDiskFiles = ConcurrentHashMap.newKeySet<String>()

    /** Tempo y bombo de todo lo analizado, aunque suba [AudioMetrics.VERSION] (ver [DjTempoIndex]). */
    val tempoIndex = DjTempoIndex(file?.let { File(it.parentFile, "tempo-index.json") })

    /** Resumen ligero en memoria para selección rápida del DJ sin parsear JSONs completos ni saturar el LRU. */
    val selectionIndex = DjSelectionIndex(file?.let { File(it.parentFile, "selection-index.json") })

    private fun ensureDiskIndex() {
        if (diskIndexLoaded) return
        synchronized(lock) {
            if (diskIndexLoaded) return
            val dir = entryDir
            if (dir != null && dir.isDirectory) {
                dir.list()?.forEach { name ->
                    if (name.endsWith(".json")) knownDiskFiles.add(name)
                }
            }
            diskIndexLoaded = true
        }
    }

    fun get(trackId: String): AudioMetrics? {
        migrateLegacyIfNeeded()
        synchronized(lock) {
            cache[trackId]?.let { return it }
            dirty[trackId]?.let { m ->
                cache[trackId] = m
                return m
            }
        }
        val dir = entryDir ?: return null
        ensureDiskIndex()
        val fileName = "${trackId.replace(SAFE_ID_REGEX, "_")}.json"
        if (fileName !in knownDiskFiles) return null
        val f = File(dir, fileName)
        if (!f.isFile) {
            knownDiskFiles.remove(fileName)
            return null
        }
        val loaded = runCatching { AudioMetrics.fromJson(JSONObject(f.readText())) }.getOrNull() ?: return null
        synchronized(lock) {
            cache[trackId] = loaded
        }
        selectionIndex.offer(DjSelectionSummary.fromMetrics(loaded))
        return loaded
    }

    /**
     * Resumen ligero de selección para [trackId]: O(1) en memoria (sin syscalls ni JSON completos).
     * Si el análisis ya estaba en disco de antes de existir `selection-index.json`, lo extrae una sola vez.
     */
    fun selectionSummary(trackId: String): DjSelectionSummary? {
        migrateLegacyIfNeeded()
        selectionIndex.get(trackId)?.let { return it }
        val inMem = synchronized(lock) { cache[trackId] ?: dirty[trackId] }
        if (inMem != null) {
            return DjSelectionSummary.fromMetrics(inMem).also { selectionIndex.offer(it) }
        }
        if (entryDir == null) return null
        ensureDiskIndex()
        val fileName = "${trackId.replace(SAFE_ID_REGEX, "_")}.json"
        if (fileName !in knownDiskFiles) return null
        val loaded = get(trackId) ?: return null
        return selectionIndex.get(trackId) ?: DjSelectionSummary.fromMetrics(loaded).also { selectionIndex.offer(it) }
    }

    /** Lo que se sabe del tempo de [trackId] para elegir canciones: del índice (que recoge cada análisis). */
    fun tempoProfile(trackId: String): DjTempoMatch.TempoProfile? {
        migrateLegacyIfNeeded()
        return tempoIndex.get(trackId) ?: synchronized(lock) { cache[trackId] ?: dirty[trackId] }?.let(DjTempoMatch::profileOf)
    }

    /** Finales de audios largos ([LongAudio.tail]): solo de la que suena y la anterior, y nunca en disco. */
    private val tails = object : LinkedHashMap<String, AudioMetrics>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AudioMetrics>?): Boolean = size > 2
    }

    fun putTail(metrics: AudioMetrics) { synchronized(lock) { tails[metrics.trackId] = metrics } }

    /** El análisis para salir de [trackId]: si es larga, el de su final. */
    fun outgoing(trackId: String): AudioMetrics? = synchronized(lock) { tails[trackId] } ?: get(trackId)

    fun put(metrics: AudioMetrics, persist: Boolean = false) {
        migrateLegacyIfNeeded()
        synchronized(lock) {
            cache[metrics.trackId] = metrics
            if (file != null && !persist) dirty[metrics.trackId] = metrics
            else if (file != null && persist) dirty.remove(metrics.trackId)
        }
        tempoIndex.offer(DjTempoMatch.profileOf(metrics))
        selectionIndex.offer(DjSelectionSummary.fromMetrics(metrics))
        if (persist) {
            writeTrackFile(metrics)
            tempoIndex.save()
            selectionIndex.save()
        }
    }

    fun analyzeAndPutBassCurve(
        trackId: String,
        bassPulses: FloatArray,
        frameMs: Double,
        rmsEnvelope: FloatArray? = null,
        durationMs: Long = 0L,
        persist: Boolean = false,
    ): AudioMetrics = AudioAnalyzer.analyzeBassCurve(trackId, bassPulses, frameMs, rmsEnvelope, durationMs).also {
        put(it, persist = persist)
    }

    fun save() {
        migrateLegacyIfNeeded()
        tempoIndex.save()
        selectionIndex.save()
        if (file == null) return
        val toWrite = synchronized(lock) {
            if (dirty.isEmpty()) return
            ArrayList(dirty.values).also { dirty.clear() }
        }
        for (m in toWrite) writeTrackFile(m)
        trimDiskIfNeeded()
    }

    private fun trackFile(trackId: String): File? {
        val dir = entryDir ?: return null
        val safe = trackId.replace(SAFE_ID_REGEX, "_")
        return File(dir, "$safe.json")
    }

    private fun writeTrackFile(m: AudioMetrics) {
        val target = trackFile(m.trackId) ?: return
        synchronized(lock) {
            runCatching {
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, target.name + ".tmp")
                tmp.writeText(m.toJson().toString())
                if (!tmp.renameTo(target)) {
                    target.delete()
                    tmp.renameTo(target)
                }
                if (diskIndexLoaded) knownDiskFiles.add(target.name)
            }
        }
    }

    private fun migrateLegacyIfNeeded() {
        if (migrated) return
        synchronized(lock) {
            if (migrated) return
            val legacy = file?.takeIf { it.isFile }
            if (legacy != null) {
                runCatching {
                    val root = JSONObject(legacy.readText())
                    val valid = ArrayList<AudioMetrics>()
                    for (k in root.keys()) {
                        val o = root.optJSONObject(k) ?: continue
                        val m = AudioMetrics.fromJson(o)
                        if (m != null) {
                            valid.add(m)
                            tempoIndex.offer(DjTempoMatch.profileOf(m))
                            selectionIndex.offer(DjSelectionSummary.fromMetrics(m))
                        } else {
                            // De una versión anterior: se reanaliza, pero su tempo sigue sirviendo para elegir.
                            tempoIndex.offer(DjTempoMatch.TempoProfile.fromAnalysisJson(o))
                        }
                    }
                    valid.sortByDescending { it.analyzedAt }
                    val kept = valid.take(MAX_ENTRIES)
                    for (m in kept) writeTrackFile(m)
                    for (m in kept.take(maxMemEntries).asReversed()) cache[m.trackId] = m
                    tempoIndex.save()
                    selectionIndex.save()
                    legacy.delete()
                }
            }
            migrated = true
        }
    }

    private fun trimDiskIfNeeded() {
        val dir = entryDir?.takeIf { it.isDirectory } ?: return
        val files = dir.listFiles() ?: return
        if (files.size <= MAX_ENTRIES) return
        files.map { it to it.lastModified() }
            .sortedBy { it.second }
            .take(files.size - MAX_ENTRIES)
            .forEach { (f, _) ->
                if (f.delete() && diskIndexLoaded) knownDiskFiles.remove(f.name)
            }
    }

    companion object {
        private const val MAX_ENTRIES = 2_000
        private const val MAX_MEM_ENTRIES = 96
        private val SAFE_ID_REGEX = Regex("[^A-Za-z0-9_-]")
    }
}

/** Energía, calma y foco a partir de lo medido en el audio (volumen, tempo, pegada y dinámica). */
internal fun vibeScoreOf(rmsDb: Double, bpm: Double?, beatStrength: Double, dynamicRangeDb: Double, tags: Set<String>): VibeScore {
    val loudnessNorm = ((rmsDb + 26.0) / 20.0).coerceIn(0.0, 1.0)
    val tempoNorm = bpm?.let { ((it - 68.0) / 86.0).coerceIn(0.0, 1.0) } ?: 0.45
    val compressionNorm = (1.0 - (dynamicRangeDb - 4.0) / 16.0).coerceIn(0.0, 1.0)
    val energy = (0.38 * loudnessNorm + 0.28 * beatStrength + 0.22 * tempoNorm + 0.12 * compressionNorm)
        .coerceIn(0.05, 0.98)
    val chill = (0.42 * (1.0 - energy) + 0.30 * (1.0 - beatStrength) + 0.28 * (1.0 - compressionNorm))
        .coerceIn(0.05, 0.98)
    // Foco: dinámica estable, sin cambios bruscos excesivos ni bombos agresivos.
    val steadyDynamics = (1.0 - abs(dynamicRangeDb - 9.0) / 14.0).coerceIn(0.0, 1.0)
    val focus = (0.45 * steadyDynamics + 0.35 * (1.0 - beatStrength * 0.8) + 0.20 * (1.0 - loudnessNorm * 0.5))
        .coerceIn(0.05, 0.98)
    return VibeScore(energy = energy, chill = chill, focus = focus, tags = tags)
}
