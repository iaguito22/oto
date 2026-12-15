package io.github.iaguito22.oto.dj

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Tipo de sección estructural detectada en la pista. */
enum class StructuralKind {
    Intro,
    Verse,
    Buildup,
    DropChorus,
    Breakdown,
    Outro,
}

data class StructuralSection(
    val startMs: Long,
    val endMs: Long,
    val kind: StructuralKind,
    val avgEnergy: Double,
    val avgVocal: Double,
    val barRange: IntRange,
)

data class BuildupDrop(
    val buildupStartMs: Long,
    val buildupEndMs: Long,
    val dropStartMs: Long,
    val strength: Double,
    val hasHeavyVocals: Boolean,
)

data class SongStructureMap(
    val sections: List<StructuralSection>,
    val boundariesMs: List<Long>,
    val climaxRanges: List<LongRange>,
    val buildupDrops: List<BuildupDrop>,
    val loopableBars: List<BarFeature>,
) {
    fun sectionAt(ms: Long): StructuralSection? =
        sections.firstOrNull { ms in it.startMs until it.endMs } ?: sections.lastOrNull { it.endMs == ms }

    companion object {
        val EMPTY = SongStructureMap(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    }
}

/**
 * Analizador estructural en Kotlin puro sobre compases ([BarFeature]) y secciones de letra ([SongSection]).
 * Detecta intros, estrofas, subidas (buildups), drops/estribillos, breakdowns, outros y compases aptos para loop,
 * funcionando tanto con métricas v5 cacheadas como con las métricas estéreo v6.
 */
object SongStructure {
    fun analyze(
        audio: AudioMetrics?,
        lyricsSections: List<SongSection> = emptyList(),
    ): SongStructureMap {
        val bars = audio?.bars.orEmpty()
        if (bars.isEmpty()) {
            val climaxes = ArrayList<LongRange>()
            lyricsSections.filter { it.isChorus }.forEach { climaxes += it.startMs..it.endMs }
            val curve = audio?.energyCurve.orEmpty()
            val step = (audio?.energyCurveStepMs ?: 1_000L).coerceAtLeast(250L)
            if (climaxes.isEmpty() && curve.size >= 6) {
                var runStart = -1
                for (i in curve.indices) {
                    if (curve[i] >= 74) {
                        if (runStart < 0) runStart = i
                    } else if (runStart >= 0) {
                        if ((i - runStart) * step >= 6_000L) {
                            climaxes += (runStart * step)..(i * step)
                        }
                        runStart = -1
                    }
                }
                if (runStart >= 0 && (curve.size - runStart) * step >= 6_000L) {
                    climaxes += (runStart * step)..(curve.size * step)
                }
            }
            val mergedClimaxes = mergeRanges(climaxes, 1_500L)
            val fallbackSections = lyricsSections.mapIndexed { idx, s ->
                StructuralSection(
                    startMs = s.startMs,
                    endMs = s.endMs,
                    kind = if (s.isChorus) StructuralKind.DropChorus else StructuralKind.Verse,
                    avgEnergy = if (s.isChorus) 0.78 else 0.50,
                    avgVocal = 0.85,
                    barRange = idx..idx,
                )
            }
            return SongStructureMap(
                sections = fallbackSections,
                boundariesMs = fallbackSections.map { it.startMs },
                climaxRanges = mergedClimaxes,
                buildupDrops = emptyList(),
                loopableBars = emptyList(),
            )
        }

        val n = bars.size
        val lufsValues = bars.map { it.lufs }.sorted()
        val minLufs = lufsValues[(n * 0.03).toInt().coerceIn(0, n - 1)]
        val maxLufs = lufsValues[(n * 0.97).toInt().coerceIn(0, n - 1)]
        val p15Lufs = lufsValues[(n * 0.15).toInt().coerceIn(0, n - 1)]
        val p85Lufs = lufsValues[(n * 0.85).toInt().coerceIn(0, n - 1)]
        val pSpan = p85Lufs - p15Lufs
        val fullSpan = maxLufs - minLufs
        val lufsSpan = if (pSpan >= 2.0) pSpan else fullSpan.coerceAtLeast(3.0)
        val lufsBase = if (pSpan >= 2.0) p15Lufs else minLufs
        val songAvgLufs = bars.map { it.lufs }.average()
        val songAvgDrum = bars.map { it.drumEnergy }.average().coerceAtLeast(0.10)
        val lowRef = bars.map { it.lowRms }.maxOrNull()?.coerceAtLeast(1e-4) ?: 1.0
        val midRef = bars.map { it.midRms }.maxOrNull()?.coerceAtLeast(1e-4) ?: 1.0
        val highRef = bars.map { it.highRms }.maxOrNull()?.coerceAtLeast(1e-4) ?: 1.0

        val feats = Array(n) { i ->
            val b = bars[i]
            val v = DoubleArray(18)
            if (b.chroma.size == 12) {
                for (c in 0 until 12) v[c] = b.chroma[c].toDouble() * 0.48
            }
            v[12] = (b.lowRms / lowRef).coerceIn(0.0, 1.0) * 0.90
            v[13] = (b.midRms / midRef).coerceIn(0.0, 1.0) * 0.85
            v[14] = (b.highRms / highRef).coerceIn(0.0, 1.0) * 0.75
            v[15] = b.drumEnergy.coerceIn(0.0, 1.0) * 1.10
            v[16] = ((b.lufs - lufsBase) / lufsSpan).coerceIn(0.0, 1.0) * 1.15
            v[17] = b.effectiveVocal.coerceIn(0.0, 1.0) * 0.90
            val norm = sqrt(v.sumOf { it * it }).coerceAtLeast(1e-8)
            for (d in v.indices) v[d] /= norm
            v
        }

        // Matriz de autosimilitud y curva de novedad por núcleo tablero de ajedrez.
        val radius = min(4, max(1, n / 6))
        val novelty = DoubleArray(n)
        for (k in 1 until n) {
            var same = 0.0
            var cross = 0.0
            var sameCount = 0
            var crossCount = 0
            val lo = max(0, k - radius)
            val hi = min(n, k + radius)
            for (i in lo until hi) {
                for (j in i until hi) {
                    var dot = 0.0
                    val fi = feats[i]
                    val fj = feats[j]
                    for (d in 0 until 18) dot += fi[d] * fj[d]
                    if ((i < k && j < k) || (i >= k && j >= k)) {
                        same += dot
                        sameCount++
                    } else {
                        cross += dot
                        crossCount++
                    }
                }
            }
            val sameMean = if (sameCount > 0) same / sameCount else 0.0
            val crossMean = if (crossCount > 0) cross / crossCount else 0.0
            novelty[k] = (sameMean - crossMean).coerceAtLeast(0.0)
        }

        val minBarGap = max(2, min(4, n / 5))
        val maxNov = novelty.maxOrNull() ?: 0.0
        val novThreshold = max(0.035, maxNov * 0.28)
        val splitIndices = ArrayList<Int>()
        splitIndices += 0
        for (k in 2 until n - 1) {
            val isPeak = novelty[k] >= novelty[k - 1] && novelty[k] >= novelty[k + 1] && novelty[k] >= novThreshold
            val lyricsBoundary = lyricsSections.any { s ->
                abs(s.startMs - bars[k].startMs) <= bars[k].durationMs * 0.45
            }
            if (isPeak || lyricsBoundary) {
                if (k - splitIndices.last() >= minBarGap) {
                    splitIndices += k
                } else if (isPeak && novelty[k] > novelty[splitIndices.last()] * 1.25 && splitIndices.size > 1) {
                    splitIndices[splitIndices.lastIndex] = k
                }
            }
        }
        splitIndices += n

        val rawSections = ArrayList<StructuralSection>(splitIndices.size - 1)
        for (sIdx in 0 until splitIndices.lastIndex) {
            val b0 = splitIndices[sIdx]
            val b1 = splitIndices[sIdx + 1] - 1
            if (b1 < b0) continue
            val startMs = bars[b0].startMs
            val endMs = bars[b1].endMs
            val slice = bars.subList(b0, b1 + 1)
            val avgLufs = slice.map { it.lufs }.average()
            val avgDrum = slice.map { it.drumEnergy }.average()
            val avgVoc = slice.map { it.effectiveVocal }.average()
            val relEnergy = when {
                pSpan >= 2.0 -> ((avgLufs - p15Lufs) / pSpan).coerceIn(0.0, 1.0)
                fullSpan >= 3.0 -> ((avgLufs - minLufs) / fullSpan).coerceIn(0.0, 1.0)
                else -> (0.55 + (avgLufs - songAvgLufs) / 5.0).coerceIn(0.0, 1.0)
            }
            val chorusOverlap = lyricsSections.any { it.isChorus && startMs < it.endMs && endMs > it.startMs }
            val nextSlice = if (sIdx + 1 < splitIndices.lastIndex) {
                bars.subList(splitIndices[sIdx + 1], splitIndices[sIdx + 2])
            } else null
            val nextLufs = nextSlice?.map { it.lufs }?.average() ?: avgLufs
            val nextDrum = nextSlice?.map { it.drumEnergy }?.average() ?: avgDrum
            val sharpStepUp = nextLufs - avgLufs >= 1.5 || nextDrum - avgDrum >= 0.16

            val isClearBreakdown = (relEnergy <= 0.30 && avgDrum <= songAvgDrum * 0.65) ||
                (avgDrum <= songAvgDrum * 0.55 && avgLufs < songAvgLufs - 1.5)

            val kind = when {
                sIdx == 0 && startMs < 24_000L && endMs - startMs <= 42_000L &&
                    !chorusOverlap && (relEnergy < 0.48 || avgDrum < songAvgDrum * 0.78) -> StructuralKind.Intro
                sIdx == splitIndices.lastIndex - 1 && endMs - startMs <= 48_000L &&
                    !chorusOverlap && (relEnergy < 0.48 || avgDrum < songAvgDrum * 0.78) -> StructuralKind.Outro
                chorusOverlap || (relEnergy >= 0.62 && avgDrum >= songAvgDrum * 0.90) ||
                    (avgLufs >= songAvgLufs + 0.9 && avgDrum >= 0.42) -> StructuralKind.DropChorus
                isClearBreakdown -> StructuralKind.Breakdown
                sharpStepUp && (nextLufs >= songAvgLufs || nextDrum >= songAvgDrum) -> StructuralKind.Buildup
                relEnergy <= 0.34 -> StructuralKind.Breakdown
                else -> StructuralKind.Verse
            }
            rawSections += StructuralSection(
                startMs = startMs,
                endMs = endMs,
                kind = kind,
                avgEnergy = relEnergy,
                avgVocal = avgVoc,
                barRange = b0..b1,
            )
        }

        // Segunda pasada: marcar como Buildup los tramos inmediatamente previos a un DropChorus cuando suben en energía.
        val sections = rawSections.mapIndexed { idx, cur ->
            val next = rawSections.getOrNull(idx + 1)
            if (cur.kind == StructuralKind.Verse && next?.kind == StructuralKind.DropChorus &&
                next.avgEnergy - cur.avgEnergy >= 0.18 && cur.endMs - cur.startMs <= 28_000L
            ) {
                cur.copy(kind = StructuralKind.Buildup)
            } else cur
        }

        val rawClimaxes = ArrayList<LongRange>()
        for (s in sections) {
            if (s.kind == StructuralKind.DropChorus) rawClimaxes += s.startMs..s.endMs
        }
        for (ls in lyricsSections) {
            if (ls.isChorus) rawClimaxes += ls.startMs..ls.endMs
        }
        val climaxRanges = mergeRanges(rawClimaxes, maxGapMs = 1_500L)

        // Detectar pares buildup -> drop desde la curva de compases.
        val buildupDrops = ArrayList<BuildupDrop>()
        for (k in 1 until n) {
            val prevWindow = bars.subList(max(0, k - 2), k)
            val preLufs = prevWindow.map { it.lufs }.average()
            val preDrum = prevWindow.map { it.drumEnergy }.average()
            val cur = bars[k]
            val dl = cur.lufs - preLufs
            val dd = cur.drumEnergy - preDrum
            val lift = 0.55 * ((dl - 0.7) / 3.2).coerceIn(0.0, 1.0) + 0.45 * ((dd - 0.05) / 0.25).coerceIn(0.0, 1.0)
            val entersChorus = lyricsSections.any { it.isChorus && abs(it.startMs - cur.startMs) <= cur.durationMs }
            if ((dl >= 1.1 || (dd >= 0.12 && dl >= 0.3) || entersChorus) && lift >= 0.24) {
                val buildupIdx = max(0, k - 2)
                val heavyVocals = prevWindow.any { it.effectiveVocal >= 0.55 }
                buildupDrops += BuildupDrop(
                    buildupStartMs = bars[buildupIdx].startMs,
                    buildupEndMs = cur.startMs,
                    dropStartMs = cur.startMs,
                    strength = if (entersChorus) max(lift, 0.75) else lift,
                    hasHeavyVocals = heavyVocals,
                )
            }
        }

        val loopableBars = bars.filter { b ->
            val measuredKick = if (b.kickOnBeat >= 0.0) b.kickOnBeat >= 0.30 else (b.drumEnergy >= 0.42 && b.kickSteady >= 0.45)
            measuredKick && b.effectiveVocal < 0.38 && b.soloRisk < 0.55
        }

        return SongStructureMap(
            sections = sections,
            boundariesMs = sections.map { it.startMs },
            climaxRanges = climaxRanges,
            buildupDrops = buildupDrops,
            loopableBars = loopableBars,
        )
    }

    private fun mergeRanges(ranges: List<LongRange>, maxGapMs: Long): List<LongRange> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.sortedBy { it.first }
        val merged = ArrayList<LongRange>(sorted.size)
        for (r in sorted) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + maxGapMs) {
                merged[merged.lastIndex] = last.first..max(last.last, r.last)
            } else {
                merged += r
            }
        }
        return merged
    }
}
