package io.github.iaguito22.oto.dj

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Compatibilidad de «vibe» / estilo musical entre dos canciones a partir de su género (si se conoce) y su huella
 * acústica real (`AudioMetrics`: densidad de batería, firmeza del bombo, sonoridad, aspereza y brillo espectral).
 *
 * Evita que el DJ o la ordenación de radio junten géneros o ambientes chocantes (p. ej. salsa con synth-pop o balada
 * acústica con reggaetón) solo porque coincida el BPM.
 */
object VibeCompatibility {
    data class Fingerprint(
        val avgDrum: Double,
        val kickShare: Double,
        val lufs: Double,
        val harshness: Double,
        val brightness: Double,
        val vocalDensity: Double,
    )

    data class Match(
        /** Puntuación global 0..1 (1 = mismo rollo/energía/textura, 0 = mundos opuestos). */
        val score: Double,
        /** true = mismo género conocido, false = géneros distintos conocidos, null = alguno desconocido. */
        val sameGenre: Boolean?,
        /** Diferencia acústica de energía/ritmo (0..1). */
        val rhythmDiff: Double,
        /** Diferencia acústica de textura/timbre (0..1). */
        val timbreDiff: Double,
        /** Puerta práctica para agrupar por vibe en DJ y radio. */
        val isCompatible: Boolean,
    )

    const val MIN_COMPATIBLE_SCORE = 0.56
    const val MIN_COMPATIBLE_KNOWN_GENRE = 0.50

    fun fingerprintOf(metrics: AudioMetrics?): Fingerprint? {
        if (metrics == null) return null
        val bars = metrics.bars
        if (bars.isEmpty()) {
            return Fingerprint(
                avgDrum = 0.35,
                kickShare = 0.0,
                lufs = metrics.integratedLufs,
                harshness = 0.35,
                brightness = 1.0,
                vocalDensity = 0.4,
            )
        }
        // Ignorar intros o finales casi en silencio para que no distorsionen el cuerpo real de la canción.
        val body = bars.filter { it.lufs >= metrics.integratedLufs - 10.0 }.ifEmpty { bars }
        val avgDrum = body.map { it.drumEnergy }.average()
        val measuredKick = body.filter { it.kickOnBeat >= 0.0 }
        val kickShare = if (measuredKick.isNotEmpty()) {
            measuredKick.count { it.kickOnBeat >= DjTempoMatch.MIN_KICK_ON_BEAT }.toDouble() / measuredKick.size
        } else 0.0
        val harsh = body.map { it.harshness }.average()
        val bright = body.map { it.tonalBrightness }.average()
        val vocal = body.map { it.effectiveVocal }.average()
        return Fingerprint(
            avgDrum = avgDrum,
            kickShare = kickShare,
            lufs = metrics.integratedLufs,
            harshness = harsh,
            brightness = bright,
            vocalDensity = vocal,
        )
    }

    fun evaluate(
        a: AudioMetrics?,
        b: AudioMetrics?,
        genreA: String? = null,
        genreB: String? = null,
    ): Match = evaluateFingerprints(fingerprintOf(a), fingerprintOf(b), genreA, genreB)

    fun evaluate(
        a: DjSelectionSummary?,
        b: DjSelectionSummary?,
        genreA: String? = null,
        genreB: String? = null,
    ): Match = evaluateFingerprints(a?.fingerprint, b?.fingerprint, genreA, genreB)

    private fun evaluateFingerprints(
        fpA: Fingerprint?,
        fpB: Fingerprint?,
        genreA: String?,
        genreB: String?,
    ): Match {
        val gA = genreA?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val gB = genreB?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val sameGenre: Boolean? = if (gA != null && gB != null) gA == gB else null

        if (fpA == null || fpB == null) {
            val base = when (sameGenre) {
                true -> 0.85
                false -> 0.30
                null -> 0.65
            }
            return Match(
                score = base,
                sameGenre = sameGenre,
                rhythmDiff = 0.0,
                timbreDiff = 0.0,
                isCompatible = sameGenre != false,
            )
        }

        val drumDiff = (abs(fpA.avgDrum - fpB.avgDrum) / 0.45).coerceIn(0.0, 1.0)
        val kickDiff = (abs(fpA.kickShare - fpB.kickShare) / 0.65).coerceIn(0.0, 1.0)
        val lufsDiff = (abs(fpA.lufs - fpB.lufs) / 9.5).coerceIn(0.0, 1.0)
        val harshDiff = (abs(fpA.harshness - fpB.harshness) / 0.42).coerceIn(0.0, 1.0)
        val brightDiff = (abs(fpA.brightness - fpB.brightness) / 1.9).coerceIn(0.0, 1.0)
        val vocalDiff = (abs(fpA.vocalDensity - fpB.vocalDensity) / 0.65).coerceIn(0.0, 1.0)

        val rhythmDiff = (0.50 * drumDiff + 0.32 * kickDiff + 0.18 * lufsDiff).coerceIn(0.0, 1.0)
        val timbreDiff = (0.48 * harshDiff + 0.38 * brightDiff + 0.14 * vocalDiff).coerceIn(0.0, 1.0)
        val acousticScore = (1.0 - (0.52 * rhythmDiff + 0.48 * timbreDiff)).coerceIn(0.0, 1.0)

        val finalScore = when (sameGenre) {
            true -> max(acousticScore + 0.18, 0.58).coerceAtMost(1.0)
            false -> (acousticScore - 0.36).coerceIn(0.0, 0.44)
            null -> acousticScore
        }
        val compatible = when (sameGenre) {
            true -> finalScore >= MIN_COMPATIBLE_KNOWN_GENRE && timbreDiff <= 0.72
            false -> false
            null -> finalScore >= MIN_COMPATIBLE_SCORE && rhythmDiff <= 0.65 && timbreDiff <= 0.62
        }
        return Match(
            score = finalScore,
            sameGenre = sameGenre,
            rhythmDiff = rhythmDiff,
            timbreDiff = timbreDiff,
            isCompatible = compatible,
        )
    }
}
