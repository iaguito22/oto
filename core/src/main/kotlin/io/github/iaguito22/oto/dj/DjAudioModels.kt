package io.github.iaguito22.oto.dj

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Métricas espectrales, rítmicas y de intensidad por compás (o ventana de ~2 s sin pulso) extraídas del audio real.
 */
data class BarFeature(
    val startMs: Long,
    val endMs: Long,
    val localBpm: Double = 0.0,
    val lufs: Double = -14.0,
    val lowRms: Double = 0.0,
    val midRms: Double = 0.0,
    val highRms: Double = 0.0,
    val kickSteady: Double = 0.0,
    val drumEnergy: Double = 0.0,
    val harshness: Double = 0.0,
    val vocalRatio: Double = 0.0,
    val chroma: List<Float> = emptyList(),
    /**
     * Bombo en el pulso (0..1): qué parte de los beats del compás traen un golpe de graves claro y cuánto destaca sobre
     * los contratiempos. Con la rejilla de la IA (v8) vale 1 o 0: golpe (bombo, o bombo y caja) en cada pulso o no
     * ([io.github.iaguito22.oto.dj.beat.NeuralDrums]). -1 = sin medir (compases sintéticos o guardados antes de medirlo).
     */
    val kickOnBeat: Double = -1.0,
    /** Presencia vocal estéreo Mid/Side + modulación silábica (0..1); -1 si salió de caché v5 sin medir. */
    val vocalPresence: Double = -1.0,
) {
    val midMs: Long get() = (startMs + endMs) / 2L
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(1L)
    val effectiveVocal: Double get() = if (vocalPresence >= 0.0) vocalPresence else vocalRatio

    /** Inclinación tonal grave-vs-agudo: útil para evitar choques entre piano suave y guitarra distorsionada. */
    val tonalBrightness: Double
        get() = ln((highRms + midRms * 0.45 + 1e-5) / (lowRms + 1e-5))

    /** Índice heurístico de solo instrumental/guitarra aguda sin voz ni base rítmica estable. */
    val soloRisk: Double
        get() {
            val highShare = highRms / (lowRms + midRms + highRms + 1e-5)
            val brightLead = (highShare * 2.1 + harshness * 0.8 - vocalRatio * 0.9 - kickSteady * 0.35).coerceIn(0.0, 1.0)
            return brightLead
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("s", startMs)
        put("e", endMs)
        put("b", (localBpm * 10.0).roundToInt() / 10.0)
        put("l", (lufs * 10.0).roundToInt() / 10.0)
        put("lo", (lowRms * 1000.0).roundToInt() / 1000.0)
        put("mi", (midRms * 1000.0).roundToInt() / 1000.0)
        put("hi", (highRms * 1000.0).roundToInt() / 1000.0)
        put("ks", (kickSteady * 100.0).roundToInt() / 100.0)
        put("de", (drumEnergy * 100.0).roundToInt() / 100.0)
        put("ha", (harshness * 1000.0).roundToInt() / 1000.0)
        put("vr", (vocalRatio * 100.0).roundToInt() / 100.0)
        if (kickOnBeat >= 0.0) put("kb", (kickOnBeat * 100.0).roundToInt() / 100.0)
        if (vocalPresence >= 0.0) put("vp", (vocalPresence * 100.0).roundToInt() / 100.0)
        if (chroma.size == 12) {
            put("ch", chroma.joinToString(",") { "%.2f".format(java.util.Locale.ROOT, it) })
        }
    }

    companion object {
        /**
         * Los 12 valores de un croma guardado. Antes del 11/12 se escribía con la configuración regional, y en un sistema
         * en español salía «0,43,0,38,…»: 24 trozos para 12 valores, cada uno con una sola coma. Se vuelven a juntar.
         */
        internal fun parseChroma(text: String): List<Float> {
            if (text.isEmpty()) return emptyList()
            val parts = text.split(',').map { it.trim() }
            val values = when (parts.size) {
                12 -> parts.map { it.toFloatOrNull() }
                24 -> parts.chunked(2).map { (whole, frac) -> "$whole.$frac".toFloatOrNull() }
                else -> return emptyList()
            }
            return if (values.all { it != null }) values.map { it!! } else emptyList()
        }

        fun fromJson(o: JSONObject): BarFeature? {
            val s = o.optLong("s", -1L)
            val e = o.optLong("e", -1L)
            if (s < 0L || e <= s) return null
            val ch = parseChroma(o.optString("ch", ""))
            return BarFeature(
                startMs = s,
                endMs = e,
                localBpm = o.optDouble("b", 0.0),
                lufs = o.optDouble("l", -14.0),
                lowRms = o.optDouble("lo", 0.0),
                midRms = o.optDouble("mi", 0.0),
                highRms = o.optDouble("hi", 0.0),
                kickSteady = o.optDouble("ks", 0.0),
                drumEnergy = o.optDouble("de", 0.0),
                harshness = o.optDouble("ha", 0.0),
                vocalRatio = o.optDouble("vr", 0.0),
                chroma = ch,
                kickOnBeat = o.optDouble("kb", -1.0),
                vocalPresence = o.optDouble("vp", -1.0),
            )
        }
    }
}

/** Utilidades armónicas (detección de tonalidad Krumhansl-Kessler, rueda Camelot y relaciones de BPM). */
object DjHarmonic {
    private val NOTE_NAMES = arrayOf("C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B")
    private val MAJOR_CAMELOT = arrayOf("8B", "3B", "10B", "5B", "12B", "7B", "2B", "9B", "4B", "11B", "6B", "1B")
    private val MINOR_CAMELOT = arrayOf("5A", "12A", "7A", "2A", "9A", "4A", "11A", "6A", "1A", "8A", "3A", "10A")

    // Perfiles tonales clásicos (Krumhansl-Kessler + Temperley + Shaath) para mayor precisión en pop, urbano y electrónica.
    private val KK_MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val KK_MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
    private val TEMP_MAJOR = doubleArrayOf(5.0, 2.0, 3.5, 2.0, 4.5, 4.0, 2.0, 4.5, 2.0, 3.5, 1.5, 4.0)
    private val TEMP_MINOR = doubleArrayOf(5.0, 2.0, 3.5, 4.5, 2.0, 4.0, 2.0, 4.5, 3.5, 2.0, 1.5, 4.0)
    private val SHAATH_MAJOR = doubleArrayOf(6.6, 2.0, 3.5, 2.3, 4.6, 4.0, 2.5, 5.2, 2.4, 3.7, 2.3, 3.4)
    private val SHAATH_MINOR = doubleArrayOf(6.5, 2.7, 3.5, 5.4, 2.6, 3.5, 2.5, 5.2, 4.0, 2.7, 4.3, 3.2)

    private fun blendProfiles(a: DoubleArray, b: DoubleArray, c: DoubleArray): DoubleArray {
        fun norm(p: DoubleArray): DoubleArray {
            val s = p.sum().coerceAtLeast(1e-9)
            return DoubleArray(12) { p[it] / s }
        }
        val na = norm(a); val nb = norm(b); val nc = norm(c)
        return DoubleArray(12) { 0.45 * na[it] + 0.30 * nb[it] + 0.25 * nc[it] }
    }

    private val BLENDED_MAJOR = blendProfiles(KK_MAJOR, TEMP_MAJOR, SHAATH_MAJOR)
    private val BLENDED_MINOR = blendProfiles(KK_MINOR, TEMP_MINOR, SHAATH_MINOR)

    data class KeyResult(
        val keyName: String,
        val camelot: String,
        val confidence: Double,
    )

    private val BLENDED_MAJOR_CENTERED: DoubleArray = BLENDED_MAJOR.average().let { m -> DoubleArray(12) { BLENDED_MAJOR[it] - m } }
    private val BLENDED_MINOR_CENTERED: DoubleArray = BLENDED_MINOR.average().let { m -> DoubleArray(12) { BLENDED_MINOR[it] - m } }
    private val BLENDED_MAJOR_NORM: Double = sqrt(BLENDED_MAJOR_CENTERED.sumOf { it * it })
    private val BLENDED_MINOR_NORM: Double = sqrt(BLENDED_MINOR_CENTERED.sumOf { it * it })

    fun estimateKey(chroma: DoubleArray): KeyResult {
        if (chroma.size != 12) return KeyResult("", "", 0.0)
        var normSq = 0.0
        for (i in 0 until 12) normSq += chroma[i] * chroma[i]
        val norm = sqrt(normSq)
        if (norm <= 1e-8) return KeyResult("", "", 0.0)
        val invNorm = 1.0 / norm
        var vecMean = 0.0
        for (i in 0 until 12) vecMean += chroma[i] * invNorm
        vecMean /= 12.0
        val centered = DoubleArray(12)
        var dV = 0.0
        for (i in 0 until 12) {
            val v = chroma[i] * invNorm - vecMean
            centered[i] = v
            dV += v * v
        }
        val sqrtDv = sqrt(dV)

        var bestName = ""
        var bestCamelot = ""
        var bestCorr = -1.0
        var secondCorr = -1.0

        fun testTemplates(profCentered: DoubleArray, profNorm: Double, names: Array<String>, suffix: String) {
            val denom = sqrtDv * profNorm + 1e-9
            for (root in 0 until 12) {
                var num = 0.0
                for (i in 0 until 12) {
                    val idx = root + i
                    num += centered[if (idx >= 12) idx - 12 else idx] * profCentered[i]
                }
                val corr = num / denom
                if (corr > bestCorr) {
                    secondCorr = bestCorr
                    bestCorr = corr
                    bestName = NOTE_NAMES[root] + suffix
                    bestCamelot = names[root]
                } else if (corr > secondCorr) {
                    secondCorr = corr
                }
            }
        }

        testTemplates(BLENDED_MAJOR_CENTERED, BLENDED_MAJOR_NORM, MAJOR_CAMELOT, " maj")
        testTemplates(BLENDED_MINOR_CENTERED, BLENDED_MINOR_NORM, MINOR_CAMELOT, " min")
        val margin = (bestCorr - max(0.0, secondCorr)).coerceIn(0.0, 0.5)
        val conf = ((bestCorr * 0.72 + margin * 1.15)).coerceIn(0.0, 1.0)
        return KeyResult(bestName, bestCamelot, conf)
    }

    /** Variante sin asignación de `DoubleArray` cuando el croma viene en `List<Float>`. */
    fun estimateKey(chroma: List<Float>): KeyResult {
        if (chroma.size != 12) return KeyResult("", "", 0.0)
        var normSq = 0.0
        for (i in 0 until 12) {
            val v = chroma[i].toDouble()
            normSq += v * v
        }
        val norm = sqrt(normSq)
        if (norm <= 1e-8) return KeyResult("", "", 0.0)
        val invNorm = 1.0 / norm
        var vecMean = 0.0
        for (i in 0 until 12) vecMean += chroma[i].toDouble() * invNorm
        vecMean /= 12.0
        val centered = DoubleArray(12)
        var dV = 0.0
        for (i in 0 until 12) {
            val v = chroma[i].toDouble() * invNorm - vecMean
            centered[i] = v
            dV += v * v
        }
        val sqrtDv = sqrt(dV)

        var bestName = ""
        var bestCamelot = ""
        var bestCorr = -1.0
        var secondCorr = -1.0

        fun testTemplates(profCentered: DoubleArray, profNorm: Double, names: Array<String>, suffix: String) {
            val denom = sqrtDv * profNorm + 1e-9
            for (root in 0 until 12) {
                var num = 0.0
                for (i in 0 until 12) {
                    val idx = root + i
                    num += centered[if (idx >= 12) idx - 12 else idx] * profCentered[i]
                }
                val corr = num / denom
                if (corr > bestCorr) {
                    secondCorr = bestCorr
                    bestCorr = corr
                    bestName = NOTE_NAMES[root] + suffix
                    bestCamelot = names[root]
                } else if (corr > secondCorr) {
                    secondCorr = corr
                }
            }
        }

        testTemplates(BLENDED_MAJOR_CENTERED, BLENDED_MAJOR_NORM, MAJOR_CAMELOT, " maj")
        testTemplates(BLENDED_MINOR_CENTERED, BLENDED_MINOR_NORM, MINOR_CAMELOT, " min")
        val margin = (bestCorr - max(0.0, secondCorr)).coerceIn(0.0, 0.5)
        val conf = ((bestCorr * 0.72 + margin * 1.15)).coerceIn(0.0, 1.0)
        return KeyResult(bestName, bestCamelot, conf)
    }

    /** Distancia circular en la rueda Camelot (0 = idéntica, 1 = compatible directa, >=4 = choque armónico). */
    fun camelotDistance(c1: String, c2: String): Int {
        if (c1.isBlank() || c2.isBlank()) return 3
        val n1 = c1.dropLast(1).toIntOrNull() ?: return 3
        val l1 = c1.last().uppercaseChar()
        val n2 = c2.dropLast(1).toIntOrNull() ?: return 3
        val l2 = c2.last().uppercaseChar()
        val ring = min(abs(n1 - n2), 12 - abs(n1 - n2))
        return if (l1 == l2) ring else ring + 1
    }

    /** Compatibilidad armónica normalizada (0..1) ponderada por la confianza tonal de ambos temas. */
    fun harmonicCompatibility(a: AudioMetrics?, b: AudioMetrics?): Double {
        if (a == null || b == null) return 0.55
        return harmonicCompatibility(a.camelot, a.keyConfidence, b.camelot, b.keyConfidence)
    }

    fun harmonicCompatibility(a: DjSelectionSummary?, b: DjSelectionSummary?): Double {
        if (a == null || b == null) return 0.55
        return harmonicCompatibility(a.camelot, a.keyConfidence, b.camelot, b.keyConfidence)
    }

    fun harmonicCompatibility(camelotA: String, confA: Double, camelotB: String, confB: Double): Double {
        if (camelotA.isBlank() || camelotB.isBlank()) return 0.55
        val minConf = min(confA, confB)
        if (minConf < 0.22) return 0.55
        val dist = camelotDistance(camelotA, camelotB)
        val raw = when (dist) {
            0 -> 1.0
            1 -> 0.92
            2 -> 0.74
            3 -> 0.45
            else -> 0.16
        }
        return 0.55 + (raw - 0.55) * minConf.coerceIn(0.25, 1.0)
    }

    /**
     * Compatibilidad armónica local por compás: reconoce breaks percusivos (sin tono definido) y compases con croma
     * compatible localmente aunque la tonalidad global de las canciones difiera.
     */
    fun localHarmonicCompatibility(barA: BarFeature, barB: BarFeature, a: AudioMetrics?, b: AudioMetrics?): Double {
        val global = harmonicCompatibility(a, b)
        if (barA.chroma.size != 12 || barB.chroma.size != 12) return global
        fun isPercussiveOrFlat(bar: BarFeature): Boolean {
            if (bar.drumEnergy >= 0.68 && bar.kickSteady >= 0.65 && bar.vocalRatio <= 0.18) return true
            var sum = 0.0
            var peak = 0.0
            for (v in bar.chroma) {
                val dv = v.toDouble().coerceAtLeast(0.0)
                sum += dv
                if (dv > peak) peak = dv
            }
            if (sum <= 1e-8) return false
            val peakRatio = peak / sum
            return peakRatio < 0.11 || (bar.drumEnergy >= 0.55 && peakRatio < 0.22)
        }
        if (isPercussiveOrFlat(barA) || isPercussiveOrFlat(barB)) {
            return max(global, 0.78)
        }
        run {
            var dot = 0.0; var na = 0.0; var nb = 0.0
            for (i in 0 until 12) {
                val va = barA.chroma[i].toDouble()
                val vb = barB.chroma[i].toDouble()
                dot += va * vb
                na += va * va
                nb += vb * vb
            }
            val sim = dot / (sqrt(na * nb) + 1e-9)
            if (sim >= 0.72) return max(global, (0.68 + 0.30 * sim).coerceIn(0.75, 0.98))
            val keyA = estimateKey(barA.chroma)
            val keyB = estimateKey(barB.chroma)
            if (keyA.confidence >= 0.32 && keyB.confidence >= 0.32) {
                val dist = camelotDistance(keyA.camelot, keyB.camelot)
                val localCam = when (dist) {
                    0 -> 0.98
                    1 -> 0.90
                    2 -> 0.72
                    3 -> 0.45
                    else -> 0.18
                }
                return (0.45 * global + 0.55 * localCam).coerceIn(0.15, 1.0)
            }
        }
        return global
    }

    data class BpmRelation(
        val effectiveBpmB: Double,
        val ratioOutOverIn: Double,
        val relDiffPct: Double,
        val octaveMultiplier: Double,
    )

    /** Comprueba compatibilidad entre `bpmA` y `bpmB` incluyendo 0.5x y 2.0x. */
    fun bpmRelation(bpmA: Double, bpmB: Double): BpmRelation {
        if (bpmA <= 0.0 || bpmB <= 0.0) return BpmRelation(bpmB, 1.0, 100.0, 1.0)
        val cands = doubleArrayOf(1.0, 2.0, 0.5)
        var bestMult = 1.0
        var bestEff = bpmB
        var bestDiff = Double.POSITIVE_INFINITY
        for (m in cands) {
            val eff = bpmB * m
            val diff = abs(eff - bpmA) / bpmA * 100.0
            val bias = if (m != 1.0) 1.2 else 0.0
            if (diff + bias < bestDiff) {
                bestDiff = diff + bias
                bestMult = m
                bestEff = eff
            }
        }
        val pureDiff = abs(bestEff - bpmA) / bpmA * 100.0
        val ratio = (bpmA / bestEff).coerceIn(0.75, 1.35)
        return BpmRelation(bestEff, ratio, pureDiff, bestMult)
    }
}

/** Rol de stems separados por IA (o fallback Mid/Side) en un puente. */
enum class StemTransitionRole {
    None,
    CarryVocalsAOverB,
    EntryVocalsBOverA,
    MashupVocalsAOnB,
    MashupVocalsBOnA,
    /** Corta el instrumental de A al golpe y lanza solo la última frase vocal de A en eco ping-pong + reverb sobre B. */
    VocalEchoThrowA,
    /** Bucle vocal/gancho de A sincronizado al pulso de B sobre la intro de B con apertura LPF (tempos lejanos). */
    VocalLoopAOverB,
}

/** Estilos de puente del motor Oto DJ. */
enum class DjBridgeStyle(val id: String, val label: String) {
    LyricLoopCut("lyric_loop", "Bucle vocal"),
    BeatMatchLongMix("beat_mix", "Cuadre de beats"),
    OutroLoopMix("outro_loop", "Bucle de salida"),
    DropSwap("drop_swap", "Cambio en drop"),
    VocalCarryover("vocal_carry", "Voz sobre beat"),
    ClubMashup("club_mashup", "Mashup"),
    WashOutFade("wash_out", "Eco atmosférico"),
    BrakeCut("brake_cut", "Frenazo de vinilo"),
    EnergyDropCut("energy_drop_cut", "Corte en drop"),
    FilterEcho("filter_echo", "Filtro + eco"),
    SmartFade("smart_fade", "Fundido suave"),
    OutroTail("outro_tail", "Enlace al final"),
    ;

    companion object {
        fun fromId(id: String?): DjBridgeStyle? = if (id.isNullOrBlank()) null else entries.firstOrNull { it.id == id }
    }
}

/** Especificación exacta de un bucle vocal con respuesta de frase compartida en la canción entrante. */
data class LyricLoopPlanSpec(
    val phraseText: String,
    val outLoopStartMs: Long,
    val outLoopEndMs: Long,
    val inPhraseStartMs: Long,
    val inPhraseEndMs: Long,
    val inEntryMs: Long,
    val repeats: Int,
    val beatMs: Double,
    val loopDurationMs: Long,
    val doubleSpeedTail: Boolean,
    val confidence: Double,
)

/**
 * Especificación sample-accurate de un puente entre la pista saliente A y la entrante B,
 * renderizable por [DjBridgeRenderer] en un único archivo WAV de puente sin deriva ni cortes.
 */
data class DjBridgeSpec(
    val style: DjBridgeStyle,
    /** Instante en A donde empieza el bloque pre-roll seco (`preRollMs` antes de efectos). */
    val preRollStartMs: Long,
    /** Instante en A donde empiezan los efectos/solapamiento de transición (`cueOutStartMs`). */
    val cueOutStartMs: Long,
    /** Punto final de referencia en A (fin del bucle, corte de drop o fin del solape). */
    val cueOutEndMs: Long,
    /** Punto exacto en B donde empieza a entrar/sonar la canción B. */
    val entryInMs: Long,
    /** Punto en B donde el puente termina de entregar el testigo en seco (`1.0x`) al reproductor principal. */
    val dryBResumeMs: Long,
    /** Duración del tramo seco inicial de A incluido al principio del puente (por defecto 3800 ms). */
    val preRollMs: Long = 3_800L,
    /** Duración del tramo seco final de B incluido al final del puente (por defecto 4000 ms). */
    val postRollMs: Long = 4_000L,
    /** Duración activa de la transición DSP (`cueOutStartMs -> fin de mezcla/cola`). */
    val transitionDurationMs: Long,
    val bpmA: Double = 0.0,
    val bpmB: Double = 0.0,
    /** Relación temporal `bpmA / effBpmB` para igualar el pulso entre A y B en WSOLA. */
    val tempoMatchRatio: Double = 1.0,
    val bassSwapFrac: Float = 0.52f,
    val echoDelayMs: Double = 360.0,
    val reverbRoom: Float = 0.72f,
    val cutoffStartHz: Float = 65f,
    val cutoffEndHz: Float = 2_400f,
    /** Parámetros exclusivos de `EnergyDropCut`: pickup pasa-bajos previo al corte + silencio antes del golpe 1. */
    val pickupMs: Long = 0L,
    val silenceMs: Long = 0L,
    val kickShiftMs: Double = 0.0,
    /**
     * `FilterEcho`: B entra desde el principio del cruce, a tempo y en fase con A (con corrección de fase sobre el PCM).
     * Lo decide el planificador y exige bombo al pulso en las dos aunque no haga falta estirar: sin bombo, la fase no se
     * puede medir de forma fiable y B entra a mitad del cruce sin cuadrar. Null en specs hechos a mano: se deduce de los
     * BPM como antes.
     */
    val beatAligned: Boolean? = null,
    val incomingGainMatch: Float = 1.0f,
    val lyricLoop: LyricLoopPlanSpec? = null,
    val compatibilityScore: Double = 0.5,
    val reason: String = "",
    /** Diagnóstico del cuadre de tempo para `oto.mix`: estiramiento, límite, bombo y por qué no se cuadró. */
    val tempoNote: String = "",
    /** Intervalo que conserva íntegra la entrada vocal cuando se corrige la fase sobre el PCM. */
    val kickShiftRangeMs: LongRange? = null,
    /** Enlace al final: cuándo entra B dentro de la transición si A ya está en silencio. */
    val outroIncomingOffsetMs: Long? = null,
    /**
     * `EnergyDropCut` de respaldo: sin hueco de voz donde mezclar, A se corta al acabar una frase (con su eco y reverb,
     * igual que el corte en drop) pero no hay ningún drop. Suena igual; solo cambia el nombre (issue #5: el 40 % de las
     * mezclas del DJ rápido salían como «Corte en drop» sin serlo).
     */
    val phraseEndCut: Boolean = false,
    /** Estiramiento suave de la pista saliente A (doble deck: reparte la diferencia de BPM entre A y B). */
    val outgoingTempoRatio: Double = 1.0,
    /** Inicio de la celda rítmica de A (ms) para repetir en bucle (`OutroLoopMix` y el pulso continuo de Club). */
    val loopCellStartMs: Long = -1L,
    /** Duración de la celda rítmica en A (ms) para `OutroLoopMix` y el pulso continuo de Club ([pulseLoopFromMs]). */
    val loopCellMs: Long = 0L,
    /** Duración del frenazo de vinilo (ms) para `BrakeCut`. */
    val brakeDurationMs: Long = 0L,
    /**
     * Cuánto baja A antes del corte en `EnergyDropCut` (ms; 0 = ~0,75 pulsos). El plan lo acorta para que A no baje
     * encima de su última palabra (`DjBridgeRenderer.exitFadeMs`).
     */
    val exitFadeMs: Long = 0L,
    /**
     * `EnergyDropCut`: dónde acaba la última palabra de A antes del corte (−1 si no se sabe). El eco del corte se alimenta
     * de ella y no del último pulso, que puede ser el compás vacío de después (EoO → NUEVAYoL, 12/12: «dejar sonar el eo
     * y darle eco»).
     */
    val lastWordAMs: Long = -1L,
    /** Si el puente pide separación vocal/instrumental por IA local (con fallback a Mid/Side). */
    val useStems: Boolean = false,
    /** Cómo se combinan los stems de A y B cuando [useStems] es cierto. */
    val stemRole: StemTransitionRole = StemTransitionRole.None,
    /**
     * Permite mezclar al beat/mashup sobre el estribillo final del outro de A en sesiones DJ Normal/Club
     * (especialmente con stems IA separando voces) en vez de rendirse a «Enlace al final» o corte seco.
     */
    val allowOutroChorusOverlap: Boolean = false,
    /**
     * Versos cantados de A cerca de la salida y de B cerca de la entrada (ms de cada canción, de la primera palabra a la
     * última) y los de B que abren estrofa: con stems, el relevo de voces deja a A acabar su verso y abre B al empezar uno.
     */
    val vocalLinesAMs: List<LongRange> = emptyList(),
    val vocalLinesBMs: List<LongRange> = emptyList(),
    val verseStartsBMs: List<Long> = emptyList(),
    /**
     * Bucle de la intro de B en el mashup con la voz de A (Iago, 12/12: «loop de la instrumental de B del principio, y
     * que el beat no entrara mientras suena la otra letra de A»): el «1» de B donde empieza su verso ([introLoopAtBMs],
     * −1 = sin bucle) y los compases de antes que se repiten ([introLoopCellMs]). El render quita los golpes de B mientras
     * A canta, repite la celda las veces que haga falta para que el verso de B no llegue antes de que A acabe y devuelve
     * los golpes en el primer «1» de B después de su última palabra.
     */
    val introLoopAtBMs: Long = -1L,
    val introLoopCellMs: Long = 0L,
    /**
     * Pulso continuo en DJ Club ([DjBridgePlanner.withPulseLoop]): si B tarda de 2 a 8 compases en traer su ritmo después
     * de que se vaya el de A, el instrumental de A no suelta la base: desde [pulseLoopFromMs] (ms de A, en un «1») repite
     * la celda [loopCellStartMs]/[loopCellMs] (dos compases de A con pulso) al tempo del cruce y baja en el último compás
     * hasta callarse en [pulseLoopUntilBMs] (ms de B): cuando llega el pulso de B, o un compás antes si llega con su drop.
     * −1 = sin pulso continuo.
     */
    val pulseLoopFromMs: Long = -1L,
    val pulseLoopUntilBMs: Long = -1L,
    /**
     * Relevo suave ([DjBridgePlanner.withSoftRelay], elegido por Iago el 22/12): B asoma desde el principio, la voz de A
     * acaba antes, en un final de frase, y la música de A sigue más baja hasta que B canta.
     */
    val softRelay: Boolean = false,
    /**
     * Drop de A entero ([DjBridgePlanner.dropCut], elegido por Iago el 22/12): B entra de golpe, con todo, en
     * [bassSwapFrac], donde acaba el drop de A y empieza la parte fuerte de B.
     */
    val dropCut: Boolean = false,
    /** Semitonos que se mueve la voz de A (no su base) cuando los tonos chocan ([DjBridgePlanner.withVoiceShift]). */
    val voiceShiftA: Int = 0,
) {
    /** Nombre para la cola y `oto.mix`. */
    val label: String get() = if (phraseEndCut) PHRASE_END_CUT_LABEL else style.label

    /**
     * Relevo en el cierre de la frase de A (DJ normal, ver `DjBridgePlanner.phraseHandoff`): un fundido que acaba con la
     * última frase de A, sobre su estribillo final, con la intro sin voz de B debajo. Es el único fundido que puede pisar
     * ese estribillo ([allowOutroChorusOverlap]); al arrancar en vivo solo se mira que A no pase del final planeado
     * ([ChorusSafety.allowsLive]). Sin campo propio: el puente se pasa entre procesos y versiones con la misma forma.
     */
    val phraseHandoff: Boolean get() = style == DjBridgeStyle.SmartFade && allowOutroChorusOverlap

    companion object {
        const val PHRASE_END_CUT_LABEL = "Corte al acabar la frase"
    }
}
