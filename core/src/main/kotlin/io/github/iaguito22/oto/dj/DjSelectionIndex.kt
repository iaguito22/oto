package io.github.iaguito22.oto.dj

import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Resumen ligero (~160 bytes) de [AudioMetrics] con exactamente los campos que usa [Dj] para seleccionar canciones
 * (vibe, afinidad acústica, tonalidad Camelot, estabilidad de entrada en Club, caída de batería y contraste
 * cola/entrada), sin cargar ni parsear rejillas de pulsos, compases ni envolventes completas desde disco.
 */
data class DjSelectionSummary(
    val trackId: String,
    val bpm: Double?,
    val bpmConfidence: Double,
    val rmsDb: Double,
    val integratedLufs: Double,
    val dynamicRangeDb: Double,
    val beatStrength: Double,
    val camelot: String,
    val keyConfidence: Double,
    val avgDrum: Double,
    val kickShare: Double,
    val harshness: Double,
    val brightness: Double,
    val vocalDensity: Double,
    val bassRatio: Double,
    val highRatio: Double,
    val steadyClubEntry: Boolean,
    val hasBars: Boolean,
    val tail8Harsh: Double,
    val tail8Bright: Double,
    val head8Harsh: Double,
    val head8Bright: Double,
    val tailDrumAvg: Double,
    val hasTailDrum: Boolean,
    val entryDrumAvg0: Double,
    val hasEntryDrum0: Boolean,
    val analyzedAt: Long,
    val analyzedMs: Long,
) {
    val fingerprint: VibeCompatibility.Fingerprint
        get() = VibeCompatibility.Fingerprint(
            avgDrum = avgDrum,
            kickShare = kickShare,
            lufs = integratedLufs,
            harshness = harshness,
            brightness = brightness,
            vocalDensity = vocalDensity,
        )

    fun toVibeScore(baseTags: Set<String> = emptySet()): VibeScore =
        vibeScoreOf(rmsDb, bpm, beatStrength, dynamicRangeDb, baseTags)

    fun toJson(): JSONObject = JSONObject().apply {
        if (bpm != null) put("b", r2(bpm))
        put("bc", r3(bpmConfidence))
        put("r", r2(rmsDb))
        put("l", r2(integratedLufs))
        put("dr", r2(dynamicRangeDb))
        put("bs", r3(beatStrength))
        if (camelot.isNotEmpty()) put("c", camelot)
        put("kc", r3(keyConfidence))
        put("ad", r3(avgDrum))
        put("ks", r3(kickShare))
        put("ha", r3(harshness))
        put("br", r3(brightness))
        put("vd", r3(vocalDensity))
        put("ba", r3(bassRatio))
        put("hi", r3(highRatio))
        if (!steadyClubEntry) put("sc", false)
        if (hasBars) {
            put("hb", true)
            put("th", r3(tail8Harsh))
            put("tb", r3(tail8Bright))
            put("hh", r3(head8Harsh))
            put("hb8", r3(head8Bright))
        }
        if (hasTailDrum) put("td", r3(tailDrumAvg))
        if (hasEntryDrum0) put("ed", r3(entryDrumAvg0))
        put("at", analyzedAt)
        put("am", analyzedMs)
    }

    companion object {
        private const val ENTRY_DROP_A_TAIL_MS = 75_000L
        private const val ENTRY_DROP_B_WINDOW_MS = 60_000L

        private fun r2(v: Double) = (v * 100.0).roundToInt() / 100.0
        private fun r3(v: Double) = (v * 1000.0).roundToInt() / 1000.0

        fun fromMetrics(m: AudioMetrics): DjSelectionSummary {
            val fp = VibeCompatibility.fingerprintOf(m)!!
            val bars = m.bars
            var bassRatio = 0.35
            var highRatio = 0.25
            var steadyClub = true
            var tail8Harsh = 0.0
            var tail8Bright = 0.0
            var head8Harsh = 0.0
            var head8Bright = 0.0
            var tailDrumAvg = 0.0
            var hasTailDrum = false
            var entryDrumAvg0 = 0.0
            var hasEntryDrum0 = false

            if (bars.isNotEmpty()) {
                val lufsFloor = m.integratedLufs - 10.0
                var bodyCount = 0
                var bassSum = 0.0
                var highSum = 0.0
                for (b in bars) {
                    if (b.lufs >= lufsFloor) {
                        val sum = (b.lowRms + b.midRms + b.highRms).coerceAtLeast(1e-6)
                        bassSum += b.lowRms / sum
                        highSum += b.highRms / sum
                        bodyCount++
                    }
                }
                if (bodyCount == 0) {
                    for (b in bars) {
                        val sum = (b.lowRms + b.midRms + b.highRms).coerceAtLeast(1e-6)
                        bassSum += b.lowRms / sum
                        highSum += b.highRms / sum
                    }
                    bodyCount = bars.size
                }
                bassRatio = bassSum / bodyCount
                highRatio = highSum / bodyCount

                if (bars.size >= 4) {
                    val durs = LongArray(bars.size) { bars[it].durationMs }
                    durs.sort()
                    val typical = durs[durs.size / 2].toDouble()
                    if (typical > 0.0) {
                        val entryMs = m.firstSoundMs.coerceAtLeast(0L)
                        var first = 0
                        for (i in bars.indices) {
                            if (bars[i].endMs > entryMs) {
                                first = i
                                break
                            }
                        }
                        val end = minOf(bars.size, first + 3)
                        for (i in first until end) {
                            if (abs(bars[i].durationMs - typical) > 0.12 * typical) {
                                steadyClub = false
                                break
                            }
                        }
                    }
                }

                val n8 = minOf(8, bars.size)
                var tH = 0.0; var tB = 0.0; var hH = 0.0; var hB = 0.0
                val tailStart = bars.size - n8
                for (i in 0 until n8) {
                    val hb = bars[i]
                    hH += hb.harshness
                    hB += hb.tonalBrightness
                    val tb = bars[tailStart + i]
                    tH += tb.harshness
                    tB += tb.tonalBrightness
                }
                head8Harsh = hH / n8
                head8Bright = hB / n8
                tail8Harsh = tH / n8
                tail8Bright = tB / n8

                val tailMin = m.durationMs - ENTRY_DROP_A_TAIL_MS
                var tdSum = 0.0; var tdCnt = 0
                val from0 = m.firstSoundMs.coerceAtLeast(0L)
                val to0 = from0 + ENTRY_DROP_B_WINDOW_MS
                var edSum = 0.0; var edCnt = 0
                for (b in bars) {
                    if (b.startMs >= tailMin && b.lufs >= lufsFloor) {
                        tdSum += b.drumEnergy
                        tdCnt++
                    }
                    if (b.startMs >= from0 && b.startMs < to0) {
                        edSum += b.drumEnergy
                        edCnt++
                    }
                }
                if (tdCnt >= 4) {
                    tailDrumAvg = tdSum / tdCnt
                    hasTailDrum = true
                }
                if (edCnt >= 4) {
                    entryDrumAvg0 = edSum / edCnt
                    hasEntryDrum0 = true
                }
            }

            return DjSelectionSummary(
                trackId = m.trackId,
                bpm = m.bpm,
                bpmConfidence = m.bpmConfidence,
                rmsDb = m.rmsDb,
                integratedLufs = m.integratedLufs,
                dynamicRangeDb = m.dynamicRangeDb,
                beatStrength = m.beatStrength,
                camelot = m.camelot,
                keyConfidence = m.keyConfidence,
                avgDrum = fp.avgDrum,
                kickShare = fp.kickShare,
                harshness = fp.harshness,
                brightness = fp.brightness,
                vocalDensity = fp.vocalDensity,
                bassRatio = bassRatio,
                highRatio = highRatio,
                steadyClubEntry = steadyClub,
                hasBars = bars.isNotEmpty(),
                tail8Harsh = tail8Harsh,
                tail8Bright = tail8Bright,
                head8Harsh = head8Harsh,
                head8Bright = head8Bright,
                tailDrumAvg = tailDrumAvg,
                hasTailDrum = hasTailDrum,
                entryDrumAvg0 = entryDrumAvg0,
                hasEntryDrum0 = hasEntryDrum0,
                analyzedAt = m.analyzedAt,
                analyzedMs = m.analyzedMs,
            )
        }

        fun fromJson(id: String, o: JSONObject): DjSelectionSummary {
            val hasBars = o.optBoolean("hb", false)
            val hasTd = o.has("td")
            val hasEd = o.has("ed")
            return DjSelectionSummary(
                trackId = id,
                bpm = if (o.has("b")) o.optDouble("b") else null,
                bpmConfidence = o.optDouble("bc", 0.0),
                rmsDb = o.optDouble("r", -14.0),
                integratedLufs = o.optDouble("l", -14.0),
                dynamicRangeDb = o.optDouble("dr", 8.0),
                beatStrength = o.optDouble("bs", 0.5),
                camelot = o.optString("c", ""),
                keyConfidence = o.optDouble("kc", 0.0),
                avgDrum = o.optDouble("ad", 0.35),
                kickShare = o.optDouble("ks", 0.0),
                harshness = o.optDouble("ha", 0.35),
                brightness = o.optDouble("br", 1.0),
                vocalDensity = o.optDouble("vd", 0.4),
                bassRatio = o.optDouble("ba", 0.35),
                highRatio = o.optDouble("hi", 0.25),
                steadyClubEntry = o.optBoolean("sc", true),
                hasBars = hasBars,
                tail8Harsh = if (hasBars) o.optDouble("th", 0.0) else 0.0,
                tail8Bright = if (hasBars) o.optDouble("tb", 0.0) else 0.0,
                head8Harsh = if (hasBars) o.optDouble("hh", 0.0) else 0.0,
                head8Bright = if (hasBars) o.optDouble("hb8", 0.0) else 0.0,
                tailDrumAvg = if (hasTd) o.optDouble("td", 0.0) else 0.0,
                hasTailDrum = hasTd,
                entryDrumAvg0 = if (hasEd) o.optDouble("ed", 0.0) else 0.0,
                hasEntryDrum0 = hasEd,
                analyzedAt = o.optLong("at", 0L),
                analyzedMs = o.optLong("am", 0L),
            )
        }
    }
}

/**
 * Índice persistente en memoria de [DjSelectionSummary] (`selection-index.json`), paralelo a [DjTempoIndex].
 * Permite al DJ evaluar cientos/miles de temas en < 5 ms sin leer JSONs completos ni provocar thrashing del LRU.
 */
class DjSelectionIndex(file: File?) : DjProfileIndex<DjSelectionSummary>(
    file, format = 1, id = { it.trackId }, at = { it.analyzedAt }, write = { it.toJson() }, read = DjSelectionSummary::fromJson,
) {
    fun offer(summary: DjSelectionSummary?): Boolean =
        summary != null && update(summary.trackId) { summary }
}
