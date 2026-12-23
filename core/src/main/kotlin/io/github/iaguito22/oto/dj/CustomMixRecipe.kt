package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/** Modo de filtro seleccionable en el estudio de mezclas custom. */
enum class CustomFilterMode(val id: String, val label: String) {
    Off("off", "Apagado"),
    HighPassSweep("hpf", "Ir quitando graves"),
    LowPassSweep("lpf", "Ir quitando agudos"),
    ;

    companion object {
        fun byId(id: String): CustomFilterMode = entries.firstOrNull { it.id == id } ?: Off
    }
}

/** Modo de sincronía de tempo en el estudio de mezclas custom. */
enum class CustomTempoMode(val id: String, val label: String) {
    DualAuto("dual", "Automático (cambian las dos)"),
    MatchToA("match_a", "Al tempo de A"),
    MatchToB("match_b", "Al tempo de B"),
    Original("none", "Sin cambiar"),
    Manual("manual", "Manual"),
    ;

    companion object {
        fun byId(id: String): CustomTempoMode = entries.firstOrNull { it.id == id } ?: DualAuto
    }
}

/**
 * Receta completa y serializable de una mezcla custom hecha a mano.
 * Guarda pistas, tiempos exactos, estilo/modo libre, tempo, stems IA, EQ 3 bandas, filtros, eco, reverb,
 * bucle, freno de vinilo y la justificación del usuario para poder escucharla, reabrirla y aprender de ella.
 */
data class CustomMixRecipe(
    val id: String = "",
    val name: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val notes: String = "",
    val tags: List<String> = emptyList(),
    // Pista A
    val trackAId: String = "",
    val trackATitle: String = "",
    val trackAArtist: String = "",
    val bpmA: Double = 0.0,
    val keyA: String = "",
    val lufsA: Double = -14.0,
    val durationAMs: Long = 0L,
    // Pista B
    val trackBId: String = "",
    val trackBTitle: String = "",
    val trackBArtist: String = "",
    val bpmB: Double = 0.0,
    val keyB: String = "",
    val lufsB: Double = -14.0,
    val durationBMs: Long = 0L,
    // Línea de tiempo
    val preRollMs: Long = 4_500L,
    val cueOutStartMs: Long = 60_000L,
    val transitionDurationMs: Long = 8_000L,
    val entryInMs: Long = 20_000L,
    val postRollMs: Long = 5_000L,
    // Modo: consola libre o motor de estilo de Oto
    val manualConsole: Boolean = true,
    val engineStyleId: String = DjBridgeStyle.BeatMatchLongMix.id,
    val stemRoleName: String = StemTransitionRole.None.name,
    // Tempo y fase
    val tempoMode: CustomTempoMode = CustomTempoMode.DualAuto,
    val manualRatioA: Double = 1.0,
    val manualRatioB: Double = 1.0,
    val kickShiftMs: Double = 0.0,
    val returnGlide: Boolean = true,
    // Stems IA y niveles (0..1.5)
    val useStems: Boolean = false,
    val autoLevelLufs: Boolean = true,
    val gainADb: Float = 0f,
    val gainBDb: Float = 0f,
    // Control independiente de los 4 stems en consola libre
    val aVocGain: Float = 1f,
    val aVocFadeStart: Float = 0.0f,
    val aVocFadeEnd: Float = 0.45f,
    val aInstGain: Float = 1f,
    val aInstFadeStart: Float = 0.15f,
    val aInstFadeEnd: Float = 0.85f,
    val bVocGain: Float = 1f,
    val bVocFadeStart: Float = 0.55f,
    val bVocFadeEnd: Float = 0.90f,
    val bInstGain: Float = 1f,
    val bInstFadeStart: Float = 0.10f,
    val bInstFadeEnd: Float = 0.75f,
    // EQ 3 bandas progresivo (Graves / Medios / Agudos)
    val bassSwapCenter: Float = 0.50f,
    val bassSwapWidth: Float = 0.14f,
    val midBlendStart: Float = 0.18f,
    val midBlendEnd: Float = 0.82f,
    val highBlendStart: Float = 0.10f,
    val highBlendEnd: Float = 0.78f,
    val vocalPocketDb: Float = -2.4f,
    // Filtros A y B
    val filterAMode: CustomFilterMode = CustomFilterMode.Off,
    val filterAStartHz: Float = 45f,
    val filterAEndHz: Float = 2_400f,
    val filterAResonance: Float = 0.78f,
    val filterBMode: CustomFilterMode = CustomFilterMode.Off,
    val filterBStartHz: Float = 900f,
    val filterBEndHz: Float = 16_000f,
    val filterBResonance: Float = 0.75f,
    // Eco Ping-Pong y Reverb
    val echoSendA: Float = 0f,
    val echoFeedback: Float = 0.46f,
    val echoBeats: Float = 0.5f,
    val echoVocalsOnlyA: Boolean = true,
    val reverbA: Float = 0f,
    val reverbB: Float = 0f,
    val reverbRoom: Float = 0.52f,
    // Bucle y Freno de vinilo
    val loopABars: Int = 0, // 0 = apagado, 1 o 2 compases
    val brakeAMs: Long = 0L, // 0 = apagado, 250..1200 ms
    val silenceGapMs: Long = 0L, // 0..800 ms antes de B tras el freno
) {
    fun effectiveRatios(): Pair<Double, Double> {
        val a = bpmA.takeIf { it > 20.0 } ?: 0.0
        val b = bpmB.takeIf { it > 20.0 } ?: 0.0
        return when (tempoMode) {
            CustomTempoMode.Original -> 1.0 to 1.0
            CustomTempoMode.Manual -> manualRatioA.coerceIn(0.82, 1.22) to manualRatioB.coerceIn(0.82, 1.22)
            CustomTempoMode.MatchToA -> {
                if (a <= 0.0 || b <= 0.0) 1.0 to 1.0
                else 1.0 to DjHarmonic.bpmRelation(a, b).ratioOutOverIn.coerceIn(0.85, 1.18)
            }
            CustomTempoMode.MatchToB -> {
                if (a <= 0.0 || b <= 0.0) 1.0 to 1.0
                else DjHarmonic.bpmRelation(b, a).ratioOutOverIn.coerceIn(0.85, 1.18) to 1.0
            }
            CustomTempoMode.DualAuto -> {
                if (a <= 0.0 || b <= 0.0) 1.0 to 1.0
                else {
                    val dual = DjTempoMatch.planDualTempo(a, b, 0.35, 0.35)
                    if (dual != null) dual.ratioA to dual.ratioB
                    else 1.0 to DjHarmonic.bpmRelation(a, b).ratioOutOverIn.coerceIn(0.88, 1.14)
                }
            }
        }
    }

    fun toDjBridgeSpec(): DjBridgeSpec {
        val (rA, rB) = effectiveRatios()
        val style = DjBridgeStyle.entries.firstOrNull { it.id == engineStyleId } ?: DjBridgeStyle.BeatMatchLongMix
        val role = StemTransitionRole.entries.firstOrNull { it.name == stemRoleName } ?: StemTransitionRole.None
        val targetBpm = if (bpmA > 20.0) bpmA * rA else if (bpmB > 20.0) bpmB else 120.0
        val beatMs = 60_000.0 / targetBpm.coerceAtLeast(40.0)
        val aConsumed = (transitionDurationMs * rA).roundToLong().coerceAtLeast(800L)
        val bConsumed = (transitionDurationMs * rB).roundToLong().coerceAtLeast(800L)
        val cueEnd = (cueOutStartMs + aConsumed).coerceAtMost(max(cueOutStartMs + 500L, durationAMs.takeIf { it > 0L } ?: (cueOutStartMs + aConsumed)))
        val loopCellMs = if (loopABars > 0) (loopABars * 4.0 * beatMs).roundToLong().coerceIn(1_200L, 6_000L) else 0L
        return DjBridgeSpec(
            style = style,
            preRollStartMs = (cueOutStartMs - preRollMs).coerceAtLeast(0L),
            cueOutStartMs = cueOutStartMs,
            cueOutEndMs = cueEnd,
            entryInMs = entryInMs,
            transitionDurationMs = transitionDurationMs,
            dryBResumeMs = entryInMs + bConsumed + postRollMs,
            preRollMs = preRollMs,
            postRollMs = postRollMs,
            tempoMatchRatio = rB,
            outgoingTempoRatio = rA,
            pickupMs = if (style == DjBridgeStyle.DropSwap || style == DjBridgeStyle.EnergyDropCut || style == DjBridgeStyle.BrakeCut) {
                min(transitionDurationMs / 2L, 2_800L).coerceAtLeast(800L)
            } else if (role == StemTransitionRole.VocalEchoThrowA) {
                min(transitionDurationMs / 2L, 3_200L).coerceAtLeast(1_200L)
            } else 0L,
            silenceMs = silenceGapMs,
            bpmA = bpmA,
            bpmB = bpmB,
            bassSwapFrac = bassSwapCenter.coerceIn(0.10f, 0.90f),
            cutoffStartHz = filterAStartHz,
            cutoffEndHz = filterAEndHz,
            echoDelayMs = (beatMs * echoBeats.toDouble()).coerceIn(140.0, 900.0),
            reverbRoom = reverbRoom.coerceIn(0.2f, 0.9f),
            incomingGainMatch = 1f,
            kickShiftMs = kickShiftMs.coerceIn(-500.0, 500.0),
            beatAligned = tempoMode != CustomTempoMode.Original,
            loopCellStartMs = if (loopABars > 0) cueOutStartMs else -1L,
            loopCellMs = loopCellMs,
            brakeDurationMs = brakeAMs,
            useStems = useStems,
            stemRole = role,
            reason = if (notes.isNotBlank()) "Custom: ${notes.take(80)}" else "Mezcla custom (${style.label})",
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("id", id)
        put("name", name)
        put("createdAtMs", createdAtMs)
        put("notes", notes)
        put("tags", JSONArray(tags))
        put("trackA", JSONObject().apply {
            put("id", trackAId); put("title", trackATitle); put("artist", trackAArtist)
            put("bpm", bpmA); put("key", keyA); put("lufs", lufsA); put("durationMs", durationAMs)
        })
        put("trackB", JSONObject().apply {
            put("id", trackBId); put("title", trackBTitle); put("artist", trackBArtist)
            put("bpm", bpmB); put("key", keyB); put("lufs", lufsB); put("durationMs", durationBMs)
        })
        put("timeline", JSONObject().apply {
            put("preRollMs", preRollMs); put("cueOutStartMs", cueOutStartMs)
            put("transitionDurationMs", transitionDurationMs); put("entryInMs", entryInMs)
            put("postRollMs", postRollMs)
        })
        put("mode", JSONObject().apply {
            put("manualConsole", manualConsole)
            put("engineStyleId", engineStyleId)
            put("stemRoleName", stemRoleName)
        })
        put("tempo", JSONObject().apply {
            put("mode", tempoMode.id)
            put("manualRatioA", manualRatioA); put("manualRatioB", manualRatioB)
            put("kickShiftMs", kickShiftMs); put("returnGlide", returnGlide)
        })
        put("stemsAndLevels", JSONObject().apply {
            put("useStems", useStems); put("autoLevelLufs", autoLevelLufs)
            put("gainADb", gainADb.toDouble()); put("gainBDb", gainBDb.toDouble())
            put("aVocGain", aVocGain.toDouble()); put("aVocFadeStart", aVocFadeStart.toDouble()); put("aVocFadeEnd", aVocFadeEnd.toDouble())
            put("aInstGain", aInstGain.toDouble()); put("aInstFadeStart", aInstFadeStart.toDouble()); put("aInstFadeEnd", aInstFadeEnd.toDouble())
            put("bVocGain", bVocGain.toDouble()); put("bVocFadeStart", bVocFadeStart.toDouble()); put("bVocFadeEnd", bVocFadeEnd.toDouble())
            put("bInstGain", bInstGain.toDouble()); put("bInstFadeStart", bInstFadeStart.toDouble()); put("bInstFadeEnd", bInstFadeEnd.toDouble())
        })
        put("eq", JSONObject().apply {
            put("bassSwapCenter", bassSwapCenter.toDouble()); put("bassSwapWidth", bassSwapWidth.toDouble())
            put("midBlendStart", midBlendStart.toDouble()); put("midBlendEnd", midBlendEnd.toDouble())
            put("highBlendStart", highBlendStart.toDouble()); put("highBlendEnd", highBlendEnd.toDouble())
            put("vocalPocketDb", vocalPocketDb.toDouble())
        })
        put("fx", JSONObject().apply {
            put("filterAMode", filterAMode.id); put("filterAStartHz", filterAStartHz.toDouble())
            put("filterAEndHz", filterAEndHz.toDouble()); put("filterAResonance", filterAResonance.toDouble())
            put("filterBMode", filterBMode.id); put("filterBStartHz", filterBStartHz.toDouble())
            put("filterBEndHz", filterBEndHz.toDouble()); put("filterBResonance", filterBResonance.toDouble())
            put("echoSendA", echoSendA.toDouble()); put("echoFeedback", echoFeedback.toDouble())
            put("echoBeats", echoBeats.toDouble()); put("echoVocalsOnlyA", echoVocalsOnlyA)
            put("reverbA", reverbA.toDouble()); put("reverbB", reverbB.toDouble()); put("reverbRoom", reverbRoom.toDouble())
            put("loopABars", loopABars); put("brakeAMs", brakeAMs); put("silenceGapMs", silenceGapMs)
        })
    }

    companion object {
        fun fromJson(o: JSONObject): CustomMixRecipe {
            val a = o.optJSONObject("trackA") ?: JSONObject()
            val b = o.optJSONObject("trackB") ?: JSONObject()
            val tl = o.optJSONObject("timeline") ?: JSONObject()
            val md = o.optJSONObject("mode") ?: JSONObject()
            val tp = o.optJSONObject("tempo") ?: JSONObject()
            val sl = o.optJSONObject("stemsAndLevels") ?: JSONObject()
            val eq = o.optJSONObject("eq") ?: JSONObject()
            val fx = o.optJSONObject("fx") ?: JSONObject()
            val tagsArr = o.optJSONArray("tags")
            val tags = buildList {
                if (tagsArr != null) for (i in 0 until tagsArr.length()) add(tagsArr.optString(i))
            }.filter { it.isNotBlank() }
            return CustomMixRecipe(
                id = o.optString("id"),
                name = o.optString("name"),
                createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis()),
                notes = o.optString("notes"),
                tags = tags,
                trackAId = a.optString("id"),
                trackATitle = a.optString("title"),
                trackAArtist = a.optString("artist"),
                bpmA = a.optDouble("bpm", 0.0),
                keyA = a.optString("key"),
                lufsA = a.optDouble("lufs", -14.0),
                durationAMs = a.optLong("durationMs", 0L),
                trackBId = b.optString("id"),
                trackBTitle = b.optString("title"),
                trackBArtist = b.optString("artist"),
                bpmB = b.optDouble("bpm", 0.0),
                keyB = b.optString("key"),
                lufsB = b.optDouble("lufs", -14.0),
                durationBMs = b.optLong("durationMs", 0L),
                preRollMs = tl.optLong("preRollMs", 4_500L),
                cueOutStartMs = tl.optLong("cueOutStartMs", 60_000L),
                transitionDurationMs = tl.optLong("transitionDurationMs", 8_000L),
                entryInMs = tl.optLong("entryInMs", 20_000L),
                postRollMs = tl.optLong("postRollMs", 5_000L),
                manualConsole = md.optBoolean("manualConsole", true),
                engineStyleId = md.optString("engineStyleId", DjBridgeStyle.BeatMatchLongMix.id),
                stemRoleName = md.optString("stemRoleName", StemTransitionRole.None.name),
                tempoMode = CustomTempoMode.byId(tp.optString("mode", "dual")),
                manualRatioA = tp.optDouble("manualRatioA", 1.0),
                manualRatioB = tp.optDouble("manualRatioB", 1.0),
                kickShiftMs = tp.optDouble("kickShiftMs", 0.0),
                returnGlide = tp.optBoolean("returnGlide", true),
                useStems = sl.optBoolean("useStems", false),
                autoLevelLufs = sl.optBoolean("autoLevelLufs", true),
                gainADb = sl.optDouble("gainADb", 0.0).toFloat(),
                gainBDb = sl.optDouble("gainBDb", 0.0).toFloat(),
                aVocGain = sl.optDouble("aVocGain", 1.0).toFloat(),
                aVocFadeStart = sl.optDouble("aVocFadeStart", 0.0).toFloat(),
                aVocFadeEnd = sl.optDouble("aVocFadeEnd", 0.45).toFloat(),
                aInstGain = sl.optDouble("aInstGain", 1.0).toFloat(),
                aInstFadeStart = sl.optDouble("aInstFadeStart", 0.15).toFloat(),
                aInstFadeEnd = sl.optDouble("aInstFadeEnd", 0.85).toFloat(),
                bVocGain = sl.optDouble("bVocGain", 1.0).toFloat(),
                bVocFadeStart = sl.optDouble("bVocFadeStart", 0.55).toFloat(),
                bVocFadeEnd = sl.optDouble("bVocFadeEnd", 0.90).toFloat(),
                bInstGain = sl.optDouble("bInstGain", 1.0).toFloat(),
                bInstFadeStart = sl.optDouble("bInstFadeStart", 0.10).toFloat(),
                bInstFadeEnd = sl.optDouble("bInstFadeEnd", 0.75).toFloat(),
                bassSwapCenter = eq.optDouble("bassSwapCenter", 0.50).toFloat(),
                bassSwapWidth = eq.optDouble("bassSwapWidth", 0.14).toFloat(),
                midBlendStart = eq.optDouble("midBlendStart", 0.18).toFloat(),
                midBlendEnd = eq.optDouble("midBlendEnd", 0.82).toFloat(),
                highBlendStart = eq.optDouble("highBlendStart", 0.10).toFloat(),
                highBlendEnd = eq.optDouble("highBlendEnd", 0.78).toFloat(),
                vocalPocketDb = eq.optDouble("vocalPocketDb", -2.4).toFloat(),
                filterAMode = CustomFilterMode.byId(fx.optString("filterAMode", "off")),
                filterAStartHz = fx.optDouble("filterAStartHz", 45.0).toFloat(),
                filterAEndHz = fx.optDouble("filterAEndHz", 2_400.0).toFloat(),
                filterAResonance = fx.optDouble("filterAResonance", 0.78).toFloat(),
                filterBMode = CustomFilterMode.byId(fx.optString("filterBMode", "off")),
                filterBStartHz = fx.optDouble("filterBStartHz", 900.0).toFloat(),
                filterBEndHz = fx.optDouble("filterBEndHz", 16_000.0).toFloat(),
                filterBResonance = fx.optDouble("filterBResonance", 0.75).toFloat(),
                echoSendA = fx.optDouble("echoSendA", 0.0).toFloat(),
                echoFeedback = fx.optDouble("echoFeedback", 0.46).toFloat(),
                echoBeats = fx.optDouble("echoBeats", 0.5).toFloat(),
                echoVocalsOnlyA = fx.optBoolean("echoVocalsOnlyA", true),
                reverbA = fx.optDouble("reverbA", 0.0).toFloat(),
                reverbB = fx.optDouble("reverbB", 0.0).toFloat(),
                reverbRoom = fx.optDouble("reverbRoom", 0.52).toFloat(),
                loopABars = fx.optInt("loopABars", 0),
                brakeAMs = fx.optLong("brakeAMs", 0L),
                silenceGapMs = fx.optLong("silenceGapMs", 0L),
            )
        }

        fun fromDjBridgeSpec(
            spec: DjBridgeSpec,
            trackAId: String,
            trackATitle: String,
            trackAArtist: String,
            audioA: AudioMetrics?,
            trackBId: String,
            trackBTitle: String,
            trackBArtist: String,
            audioB: AudioMetrics?,
        ): CustomMixRecipe {
            val role = spec.stemRole
            return CustomMixRecipe(
                name = "$trackATitle → $trackBTitle",
                trackAId = trackAId,
                trackATitle = trackATitle,
                trackAArtist = trackAArtist,
                bpmA = audioA?.bpm ?: spec.bpmA,
                keyA = audioA?.camelot.orEmpty(),
                lufsA = audioA?.integratedLufs ?: -14.0,
                durationAMs = audioA?.durationMs ?: (spec.cueOutEndMs + 10_000L),
                trackBId = trackBId,
                trackBTitle = trackBTitle,
                trackBArtist = trackBArtist,
                bpmB = audioB?.bpm ?: spec.bpmB,
                keyB = audioB?.camelot.orEmpty(),
                lufsB = audioB?.integratedLufs ?: -14.0,
                durationBMs = audioB?.durationMs ?: (spec.dryBResumeMs + 10_000L),
                preRollMs = spec.preRollMs.coerceIn(2_000L, 8_000L),
                cueOutStartMs = spec.cueOutStartMs,
                transitionDurationMs = spec.transitionDurationMs.coerceIn(1_500L, 20_000L),
                entryInMs = spec.entryInMs,
                postRollMs = spec.postRollMs.coerceIn(2_000L, 8_000L),
                manualConsole = false,
                engineStyleId = spec.style.id,
                stemRoleName = role.name,
                tempoMode = if (spec.beatAligned != true) CustomTempoMode.Original else CustomTempoMode.DualAuto,
                manualRatioA = spec.outgoingTempoRatio,
                manualRatioB = spec.tempoMatchRatio,
                kickShiftMs = spec.kickShiftMs,
                useStems = spec.useStems,
                bassSwapCenter = spec.bassSwapFrac,
                filterAMode = if (spec.style == DjBridgeStyle.FilterEcho || spec.style == DjBridgeStyle.DropSwap) CustomFilterMode.HighPassSweep else CustomFilterMode.Off,
                filterAStartHz = spec.cutoffStartHz,
                filterAEndHz = spec.cutoffEndHz,
                echoSendA = if (spec.style == DjBridgeStyle.FilterEcho || spec.style == DjBridgeStyle.WashOutFade || role == StemTransitionRole.VocalEchoThrowA) 0.70f else 0f,
                reverbA = if (spec.style == DjBridgeStyle.WashOutFade || spec.style == DjBridgeStyle.FilterEcho) 0.40f else 0f,
                reverbRoom = spec.reverbRoom,
                loopABars = if (spec.style == DjBridgeStyle.OutroLoopMix) 1 else 0,
                brakeAMs = spec.brakeDurationMs,
                silenceGapMs = spec.silenceMs,
                notes = spec.reason,
            )
        }
    }
}

/**
 * Renderizador DSP de mezclas custom:
 * - Si `manualConsole == false`, delega al motor exacto [DjBridgeRenderer.renderSliceBridge] con el estilo de Oto elegido.
 * - Si `manualConsole == true`, ejecuta la consola completa: tempo dual/manual WSOLA, bucle de A, freno de vinilo,
 *   4 stems independientes (`aVoc`, `aInst`, `bVoc`, `bInst`), EQ 3 bandas progresivo con vocal pocket,
 *   filtros SVF en A y B, eco ping-pong sincronizado al tempo y reverb estéreo.
 */
object CustomMixRenderer {
    fun render(
        recipe: CustomMixRecipe,
        sliceA: FloatArray,
        originAMs: Long,
        sliceB: FloatArray,
        originBMs: Long,
        sr: Int = 48_000,
        stemsA: SeparatedStems? = null,
        stemsB: SeparatedStems? = null,
    ): RenderedDjBridge {
        val baseGainA = if (recipe.autoLevelLufs) lufsNormGain(recipe.lufsA) else 1f
        val baseGainB = if (recipe.autoLevelLufs) lufsNormGain(recipe.lufsB) else 1f
        val gainA = (baseGainA * DjDsp.dbToLin(recipe.gainADb.toDouble()).toFloat()).coerceIn(0.15f, 1.9f)
        val gainB = (baseGainB * DjDsp.dbToLin(recipe.gainBDb.toDouble()).toFloat()).coerceIn(0.15f, 1.9f)
        val spec = recipe.toDjBridgeSpec()

        if (!recipe.manualConsole) {
            return DjBridgeRenderer.renderSliceBridge(
                spec = spec,
                sliceA = sliceA,
                sliceAOriginMs = originAMs,
                sliceB = sliceB,
                sliceBOriginMs = originBMs,
                gainA = gainA,
                gainB = gainB,
                sampleRate = sr,
                stemsA = if (recipe.useStems) stemsA else null,
                stemsB = if (recipe.useStems) stemsB else null,
            )
        }

        val (ratioA, ratioB) = recipe.effectiveRatios()
        val targetBpm = when {
            recipe.bpmA > 20.0 -> recipe.bpmA * ratioA
            recipe.bpmB > 20.0 -> recipe.bpmB * ratioB
            else -> 120.0
        }
        val beatMs = 60_000.0 / targetBpm.coerceAtLeast(40.0)

        val preRollFrames = ((recipe.preRollMs.coerceIn(500L, 12_000L) / 1000.0) * sr).roundToInt()
        val cueStartFrameA = (((recipe.cueOutStartMs - originAMs) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
        val preStartFrameA = (cueStartFrameA - preRollFrames).coerceAtLeast(0)
        val actualPreFrames = (cueStartFrameA - preStartFrameA).coerceAtLeast(0)
        val preRollPcm = DjDsp.sliceStereo(sliceA, preStartFrameA, actualPreFrames)
        scaleInPlace(preRollPcm, gainA)

        val durFrames = ((recipe.transitionDurationMs.coerceIn(1_000L, 24_000L) / 1000.0) * sr).roundToInt()
        val alignedStemsA = if (recipe.useStems && stemsA != null) alignStems(stemsA, sr, sliceA.size / 2) else null
        val alignedStemsB = if (recipe.useStems && stemsB != null) alignStems(stemsB, sr, sliceB.size / 2) else null
        val hasStemsA = alignedStemsA != null
        val hasStemsB = alignedStemsB != null

        // 1. Preparar A (normal, estirada o en bucle de 1-2 compases)
        val rawAFrames = (durFrames * ratioA).roundToInt().coerceAtLeast(sr / 2)
        val aVocRaw: FloatArray
        val aInstRaw: FloatArray
        val traceA = BridgeTrace()
        val traceB = BridgeTrace()
        if (recipe.loopABars > 0) {
            val cellRawFrames = ((recipe.loopABars * 4.0 * (60_000.0 / (recipe.bpmA.takeIf { it > 20.0 } ?: 120.0)) / 1000.0) * sr)
                .roundToInt().coerceIn(sr / 2, sr * 8)
            val cellInst = DjDsp.sliceStereo(if (hasStemsA) alignedStemsA.instrumental else sliceA, cueStartFrameA, cellRawFrames)
            val cellVoc = if (hasStemsA) DjDsp.sliceStereo(alignedStemsA.vocals, cueStartFrameA, cellRawFrames) else FloatArray(cellInst.size)
            scaleInPlace(cellInst, gainA)
            scaleInPlace(cellVoc, gainA)
            val (stInst, stVoc) = stretchPair(cellInst, cellVoc, ratioA, sr)
            val cellSpeed = if (DjTempoMatch.isStretched(ratioA)) FloatArray(1) { ratioA.toFloat() } else null
            for (from in 0 until durFrames step (stInst.size / 2).coerceAtLeast(1)) {
                traceA.play(from, cueStartFrameA, cellInst.size / 2, cellSpeed)
            }
            aInstRaw = loopStereo(stInst, durFrames, sr)
            aVocRaw = loopStereo(stVoc, durFrames, sr)
        } else if (hasStemsA) {
            val slInst = DjDsp.sliceStereo(alignedStemsA.instrumental, cueStartFrameA, rawAFrames)
            val slVoc = DjDsp.sliceStereo(alignedStemsA.vocals, cueStartFrameA, rawAFrames)
            scaleInPlace(slInst, gainA)
            scaleInPlace(slVoc, gainA)
            val (stInst, stVoc) = stretchPair(slInst, slVoc, ratioA, sr, rampIn = true)
            if (DjTempoMatch.isStretched(ratioA)) {
                val n = min(slInst.size, slVoc.size) / 2
                traceA.play(0, cueStartFrameA, n, rampSpeedA(n, ratioA, sr))
            }
            aInstRaw = fitLength(stInst, durFrames)
            aVocRaw = fitLength(stVoc, durFrames)
        } else {
            val slMix = DjDsp.sliceStereo(sliceA, cueStartFrameA, rawAFrames)
            scaleInPlace(slMix, gainA)
            val stretched = if (DjTempoMatch.isStretched(ratioA)) {
                val spd = rampSpeedA(slMix.size / 2, ratioA, sr)
                traceA.play(0, cueStartFrameA, spd.size, spd)
                DjTimeStretch.timeStretchStereo(slMix, sr, spd)
            } else slMix
            aInstRaw = fitLength(stretched, durFrames)
            aVocRaw = FloatArray(durFrames * 2)
        }

        // Aplicar freno de vinilo opcional al final de A
        val brakeFrames = if (recipe.brakeAMs >= 120L) ((recipe.brakeAMs.coerceIn(120L, 1_500L) / 1000.0) * sr).roundToInt().coerceAtMost(durFrames / 2) else 0
        val silenceFrames = if (brakeFrames > 0) ((recipe.silenceGapMs.coerceIn(0L, 900L) / 1000.0) * sr).roundToInt() else 0
        val aInstWork = if (brakeFrames > 0) applyTailBrake(aInstRaw, durFrames - brakeFrames, brakeFrames) else aInstRaw
        val aVocWork = if (brakeFrames > 0) applyTailBrake(aVocRaw, durFrames - brakeFrames, brakeFrames) else aVocRaw

        // Filtro opcional en instrumental de A
        val aInstFiltered = applySweepFilter(aInstWork, sr, recipe.filterAMode, recipe.filterAStartHz, recipe.filterAEndHz, recipe.filterAResonance)
        val bandsA = DjDsp.linearPhaseThreeBandStereo(aInstFiltered, sr, lowHz = 160.0, highHz = 2_600.0)

        // 2. Preparar B (estirada durante el cruce + planeo opcional de vuelta a 1×)
        val entryBFrame = (((recipe.entryInMs + recipe.kickShiftMs - originBMs).coerceAtLeast(0.0) / 1000.0) * sr).roundToInt()
        val overlapRawB = (durFrames * ratioB).roundToInt().coerceAtLeast(sr / 2)
        val glideOutFrames = if (recipe.returnGlide && DjTempoMatch.isStretched(ratioB)) {
            ((DjTempoMatch.renderedGlideMs(targetBpm, ratioB) / 1000.0) * sr).roundToInt()
        } else 0
        val glideRawB = if (glideOutFrames > 0) (glideOutFrames * (ratioB + 1.0) * 0.5).roundToInt().coerceAtLeast(sr / 4) else 0
        val rawBTotalFrames = overlapRawB + glideRawB
        val bFull: FloatArray
        val bVocStretched: FloatArray
        val bInstStretched: FloatArray
        if (hasStemsB) {
            val slInstB = DjDsp.sliceStereo(alignedStemsB.instrumental, entryBFrame, rawBTotalFrames)
            val slVocB = DjDsp.sliceStereo(alignedStemsB.vocals, entryBFrame, rawBTotalFrames)
            scaleInPlace(slInstB, gainB)
            scaleInPlace(slVocB, gainB)
            val speedB = buildSpeedB(slInstB.size / 2, overlapRawB, glideRawB, ratioB)
            if (speedB != null) {
                val slMixB = DjDsp.sliceStereo(sliceB, entryBFrame, rawBTotalFrames)
                scaleInPlace(slMixB, gainB)
                val (mOut, vOut, iOut) = DjTimeStretch.timeStretchStemsStereo(slMixB, slVocB, slInstB, sr, speedB)
                bFull = mOut
                bVocStretched = vOut
                bInstStretched = iOut
            } else {
                bVocStretched = slVocB
                bInstStretched = slInstB
                bFull = FloatArray(min(bVocStretched.size, bInstStretched.size)) { k -> bVocStretched[k] + bInstStretched[k] }
            }
        } else {
            val slMixB = DjDsp.sliceStereo(sliceB, entryBFrame, rawBTotalFrames)
            scaleInPlace(slMixB, gainB)
            val speedB = buildSpeedB(slMixB.size / 2, overlapRawB, glideRawB, ratioB)
            bInstStretched = if (speedB != null) DjTimeStretch.timeStretchStereo(slMixB, sr, speedB) else slMixB
            bVocStretched = FloatArray(bInstStretched.size)
            bFull = bInstStretched
        }
        val bTotalFrames = bFull.size / 2
        val bOverlayLen = min(durFrames, bTotalFrames)
        val bInstOverlay = applySweepFilter(
            DjDsp.sliceStereo(bInstStretched, 0, bOverlayLen),
            sr, recipe.filterBMode, recipe.filterBStartHz, recipe.filterBEndHz, recipe.filterBResonance,
        )
        val bandsB = DjDsp.linearPhaseThreeBandStereo(bInstOverlay, sr, lowHz = 160.0, highHz = 2_600.0)

        // 3. Eco ping-pong + Reverb en A y B
        val transitionTotalFrames = max(durFrames + silenceFrames, bTotalFrames + silenceFrames)
        val echoDelayMs = (beatMs * recipe.echoBeats.toDouble()).coerceIn(140.0, 900.0)
        val echoA = if (recipe.echoSendA > 0.02f) {
            val srcEcho = FloatArray(transitionTotalFrames * 2)
            val baseSrc = if (hasStemsA && recipe.echoVocalsOnlyA) aVocWork else FloatArray(durFrames * 2) { k -> aInstFiltered[k] + aVocWork[k] }
            System.arraycopy(baseSrc, 0, srcEcho, 0, min(baseSrc.size, srcEcho.size))
            val send = FloatArray(transitionTotalFrames) { i ->
                if (i >= durFrames) 0f
                else {
                    val p = i.toFloat() / max(1, durFrames - 1)
                    recipe.echoSendA * smoothStep(((p - 0.45f) / 0.25f).coerceIn(0f, 1f))
                }
            }
            val fb = FloatArray(transitionTotalFrames) { recipe.echoFeedback.coerceIn(0f, 0.82f) }
            val wet = FloatArray(transitionTotalFrames) { i ->
                val p = i.toFloat() / max(1, transitionTotalFrames - 1)
                0.72f * (1f - smoothStep(((p - 0.85f) / 0.15f).coerceIn(0f, 1f)))
            }
            val rawEcho = DjEffects.pingPongDelayStereo(srcEcho, sr, echoDelayMs, fb, send, wet)
            DjEffects.svfSweepStereo(rawEcho, sr, FloatArray(transitionTotalFrames) { 210f }, highpass = true, resonance = 0.707f)
        } else FloatArray(transitionTotalFrames * 2)

        val revA = if (recipe.reverbA > 0.02f) {
            val srcRev = FloatArray(transitionTotalFrames * 2)
            val baseSrc = if (hasStemsA && recipe.echoVocalsOnlyA) aVocWork else FloatArray(durFrames * 2) { k -> aInstFiltered[k] + aVocWork[k] }
            System.arraycopy(baseSrc, 0, srcRev, 0, min(baseSrc.size, srcRev.size))
            val send = FloatArray(transitionTotalFrames) { i -> if (i < durFrames) recipe.reverbA else 0f }
            val wet = FloatArray(transitionTotalFrames) { i ->
                val p = i.toFloat() / max(1, transitionTotalFrames - 1)
                0.50f * recipe.reverbA * (1f - smoothStep(((p - 0.85f) / 0.15f).coerceIn(0f, 1f)))
            }
            DjEffects.stereoReverb(srcRev, sr, send, wet, roomSize = recipe.reverbRoom.coerceIn(0.2f, 0.9f), damping = 0.44f)
        } else FloatArray(transitionTotalFrames * 2)

        val revB = if (recipe.reverbB > 0.02f && bOverlayLen > 64) {
            val srcB = if (hasStemsB) DjDsp.sliceStereo(bVocStretched, 0, bOverlayLen) else bInstOverlay
            DjEffects.stereoReverb(
                srcB, sr,
                FloatArray(bOverlayLen) { recipe.reverbB },
                FloatArray(bOverlayLen) { i ->
                    val p = i.toFloat() / max(1, bOverlayLen - 1)
                    0.35f * recipe.reverbB * (1f - smoothStep(((p - 0.75f) / 0.25f).coerceIn(0f, 1f)))
                },
                roomSize = recipe.reverbRoom.coerceIn(0.2f, 0.9f),
                damping = 0.45f,
            )
        } else FloatArray(0)

        // 4. Mezcla muestra a muestra con EQ 3 bandas + 4 stems + vocal pocket
        val pocketLin = (1.0 - DjDsp.dbToLin(recipe.vocalPocketDb.coerceIn(-8f, 0f).toDouble())).toFloat().coerceIn(0f, 0.65f)
        val bStartOffset = if (brakeFrames > 0) (durFrames + silenceFrames - (0.015 * sr).roundToInt()).coerceAtLeast(0) else 0
        val mixTotal = max(transitionTotalFrames, bStartOffset + bTotalFrames)
        traceB.play(bStartOffset, entryBFrame, rawBTotalFrames, buildSpeedB(rawBTotalFrames, overlapRawB, glideRawB, ratioB))
        val mixBuf = FloatArray(mixTotal * 2)

        val bassHalf = (recipe.bassSwapWidth.coerceIn(0.01f, 0.50f) * 0.5f)
        val midStart = recipe.midBlendStart.coerceIn(0f, 0.95f)
        val midSpan = max(0.02f, recipe.midBlendEnd.coerceIn(midStart + 0.02f, 1f) - midStart)
        val hiStart = recipe.highBlendStart.coerceIn(0f, 0.95f)
        val hiSpan = max(0.02f, recipe.highBlendEnd.coerceIn(hiStart + 0.02f, 1f) - hiStart)

        for (i in 0 until mixTotal) {
            var l = 0f
            var r = 0f
            if (i < transitionTotalFrames) {
                l += echoA[i * 2] + revA[i * 2]
                r += echoA[i * 2 + 1] + revA[i * 2 + 1]
            }
            if (i < durFrames) {
                val p = i.toFloat() / max(1, durFrames - 1)
                val i2 = i * 2
                if (brakeFrames > 0) {
                    // Con freno de vinilo: A suena entera hasta el freno y luego entra B tras la pausa.
                    l += bandsA.low[i2] + bandsA.mid[i2] + bandsA.high[i2] + aVocWork[i2] * recipe.aVocGain
                    r += bandsA.low[i2 + 1] + bandsA.mid[i2 + 1] + bandsA.high[i2 + 1] + aVocWork[i2 + 1] * recipe.aVocGain
                } else {
                    val bassU = smoothStep(((p - (recipe.bassSwapCenter - bassHalf)) / (bassHalf * 2f)).coerceIn(0f, 1f))
                    val bassTheta = bassU * (PI.toFloat() * 0.5f)
                    val midTheta = smoothStep(((p - midStart) / midSpan).coerceIn(0f, 1f)) * (PI.toFloat() * 0.5f)
                    val hiTheta = smoothStep(((p - hiStart) / hiSpan).coerceIn(0f, 1f)) * (PI.toFloat() * 0.5f)

                    val aInstEnv = fadeOutEnv(p, recipe.aInstFadeStart, recipe.aInstFadeEnd) * recipe.aInstGain
                    val aVocEnv = if (hasStemsA) fadeOutEnv(p, recipe.aVocFadeStart, recipe.aVocFadeEnd) * recipe.aVocGain else 0f
                    val bVocEnv = if (hasStemsB) fadeInEnv(p, recipe.bVocFadeStart, recipe.bVocFadeEnd) * recipe.bVocGain else 0f
                    val bInstEnv = fadeInEnv(p, recipe.bInstFadeStart, recipe.bInstFadeEnd) * recipe.bInstGain

                    val aPocket = if (hasStemsB && bVocEnv > 0.1f) 1f - pocketLin * min(1f, bVocEnv) else 1f
                    val bPocket = if (hasStemsA && aVocEnv > 0.1f) 1f - pocketLin * min(1f, aVocEnv) else 1f

                    val aLowG = cos(bassTheta) * aInstEnv
                    val aMidG = cos(midTheta) * aInstEnv * aPocket
                    val aHiG = cos(hiTheta) * aInstEnv

                    l += bandsA.low[i2] * aLowG + bandsA.mid[i2] * aMidG + bandsA.high[i2] * aHiG + aVocWork[i2] * aVocEnv
                    r += bandsA.low[i2 + 1] * aLowG + bandsA.mid[i2 + 1] * aMidG + bandsA.high[i2 + 1] * aHiG + aVocWork[i2 + 1] * aVocEnv

                    if (i < bOverlayLen) {
                        val bLowG = sin(bassTheta) * bInstEnv
                        val bMidG = sin(midTheta) * bInstEnv * bPocket
                        val bHiG = sin(hiTheta) * bInstEnv
                        val rbl = if (i2 < revB.size) revB[i2] else 0f
                        val rbr = if (i2 + 1 < revB.size) revB[i2 + 1] else 0f
                        l += bandsB.low[i2] * bLowG + bandsB.mid[i2] * bMidG + bandsB.high[i2] * bHiG + bVocStretched[i2] * bVocEnv + rbl
                        r += bandsB.low[i2 + 1] * bLowG + bandsB.mid[i2 + 1] * bMidG + bandsB.high[i2 + 1] * bHiG + bVocStretched[i2 + 1] * bVocEnv + rbr
                    }
                }
            }
            val bi = i - bStartOffset
            if (brakeFrames > 0 && bi in 0 until bTotalFrames) {
                val seam = min(bTotalFrames / 4, (0.015 * sr).roundToInt()).coerceAtLeast(16)
                val gIn = if (bi < seam) sin(smoothStep(bi.toFloat() / seam) * PI * 0.5).toFloat() else 1f
                l += bFull[bi * 2] * gIn
                r += bFull[bi * 2 + 1] * gIn
            } else if (brakeFrames == 0 && i >= durFrames && i < bTotalFrames) {
                l += bFull[i * 2]
                r += bFull[i * 2 + 1]
            }
            mixBuf[i * 2] = l
            mixBuf[i * 2 + 1] = r
        }

        // 5. Post-roll seco de B
        val postRollFrames = ((recipe.postRollMs.coerceIn(500L, 12_000L) / 1000.0) * sr).roundToInt()
        val handoffFrameB = entryBFrame + rawBTotalFrames
        val postRollPcm = DjDsp.sliceStereo(sliceB, handoffFrameB, postRollFrames)
        scaleInPlace(postRollPcm, gainB)
        val actualPostFrames = postRollPcm.size / 2

        val limitedMix = DjDsp.truePeakLimiterStereo(mixBuf, sr, ceilingDb = -0.8)
        val limBlend = min(mixTotal / 4, (0.12 * sr).roundToInt())
        if (limBlend > 16) {
            for (f in 0 until limBlend) {
                val u = smoothStep(f.toFloat() / limBlend)
                val f2 = f * 2
                limitedMix[f2] = mixBuf[f2] * (1f - u) + limitedMix[f2] * u
                limitedMix[f2 + 1] = mixBuf[f2 + 1] * (1f - u) + limitedMix[f2 + 1] * u
                val e = mixTotal - 1 - f
                val e2 = e * 2
                limitedMix[e2] = mixBuf[e2] * (1f - u) + limitedMix[e2] * u
                limitedMix[e2 + 1] = mixBuf[e2 + 1] * (1f - u) + limitedMix[e2 + 1] * u
            }
        }

        val totalFrames = actualPreFrames + mixTotal + actualPostFrames
        val full = FloatArray(totalFrames * 2)
        System.arraycopy(preRollPcm, 0, full, 0, actualPreFrames * 2)
        System.arraycopy(limitedMix, 0, full, actualPreFrames * 2, mixTotal * 2)
        System.arraycopy(postRollPcm, 0, full, (actualPreFrames + mixTotal) * 2, actualPostFrames * 2)

        // Micro-suavizado en las costuras preRoll→mix y mix→postRoll
        crossfadeSeam(full, actualPreFrames, (0.012 * sr).roundToInt())
        crossfadeSeam(full, actualPreFrames + mixTotal, (0.012 * sr).roundToInt())
        for (i in full.indices) {
            full[i] = DjDsp.softClipAbove(full[i], knee = 0.975f, maxCeiling = 0.995f)
        }

        val handoffBMs = originBMs + ((handoffFrameB * 1000.0) / sr).roundToLong()
        val endBMs = handoffBMs + ((actualPostFrames * 1000.0) / sr).roundToLong()
        return RenderedDjBridge(
            stereoPcm = full,
            sampleRate = sr,
            totalFrames = totalFrames,
            preRollFrames = actualPreFrames,
            dryBStartOffsetFrames = actualPreFrames + mixTotal,
            handoffBTrackMs = handoffBMs,
            endBTrackMs = endBMs,
            spec = spec,
            clockA = BridgeClock.of(
                sr, listOf(0 to spec.preRollStartMs.toDouble()) + (actualPreFrames to spec.cueOutStartMs.toDouble()) +
                    traceA.points(actualPreFrames, originAMs, sr)),
            clockB = BridgeClock.of(
                sr, traceB.points(actualPreFrames, originBMs, sr).filter { it.first < actualPreFrames + mixTotal } +
                    listOf(actualPreFrames + mixTotal to handoffBMs.toDouble(), totalFrames to endBMs.toDouble())),
        )
    }

    private fun alignStems(stems: SeparatedStems, targetSr: Int, targetFrames: Int): SeparatedStems {
        val vocResampled = if (stems.sampleRate > 0 && stems.sampleRate != targetSr) {
            DjDsp.resampleStereo(stems.vocals, stems.sampleRate, targetSr)
        } else stems.vocals
        val instResampled = if (stems.sampleRate > 0 && stems.sampleRate != targetSr) {
            DjDsp.resampleStereo(stems.instrumental, stems.sampleRate, targetSr)
        } else stems.instrumental
        return SeparatedStems(
            vocals = fitLength(vocResampled, targetFrames),
            instrumental = fitLength(instResampled, targetFrames),
            sampleRate = targetSr,
        )
    }

    private fun lufsNormGain(lufs: Double): Float =
        10.0.pow((-14.5 - lufs.coerceIn(-28.0, -4.0)) / 20.0).toFloat().coerceIn(0.45f, 1.45f)

    private fun scaleInPlace(pcm: FloatArray, g: Float) {
        if (abs(g - 1f) < 1e-4f) return
        for (i in pcm.indices) pcm[i] *= g
    }

    private fun smoothStep(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun fadeOutEnv(p: Float, start: Float, end: Float): Float {
        val s = start.coerceIn(0f, 0.98f)
        val e = end.coerceIn(s + 0.02f, 1f)
        val u = smoothStep(((p - s) / (e - s)).coerceIn(0f, 1f))
        return cos(u * PI * 0.5).toFloat()
    }

    private fun fadeInEnv(p: Float, start: Float, end: Float): Float {
        val s = start.coerceIn(0f, 0.98f)
        val e = end.coerceIn(s + 0.02f, 1f)
        val u = smoothStep(((p - s) / (e - s)).coerceIn(0f, 1f))
        return sin(u * PI * 0.5).toFloat()
    }

    /** A pasa de 1× a [ratio] en 0,4 s. */
    private fun rampSpeedA(n: Int, ratio: Double, sr: Int): FloatArray {
        val ramp = min(n / 4, (0.40 * sr).roundToInt()).coerceAtLeast(1)
        return FloatArray(n) { i ->
            if (i < ramp) (1.0 + (ratio - 1.0) * smoothStep(i.toFloat() / ramp)).toFloat() else ratio.toFloat()
        }
    }

    private fun stretchPair(inst: FloatArray, voc: FloatArray, ratio: Double, sr: Int, rampIn: Boolean = false): Pair<FloatArray, FloatArray> {
        if (!DjTempoMatch.isStretched(ratio)) return inst to voc
        val n = min(inst.size, voc.size) / 2
        val speed = if (rampIn) rampSpeedA(n, ratio, sr) else FloatArray(n) { ratio.toFloat() }
        val mix = FloatArray(n * 2) { k -> inst[k] + voc[k] }
        val (_, vOut, iOut) = DjTimeStretch.timeStretchStemsStereo(mix, voc, inst, sr, speed)
        return iOut to vOut
    }

    private fun buildSpeedB(totalRawFrames: Int, overlapRawB: Int, glideRawB: Int, ratioB: Double): FloatArray? {
        if (!DjTempoMatch.isStretched(ratioB) || totalRawFrames <= 0) return null
        return FloatArray(totalRawFrames) { i ->
            when {
                i < overlapRawB -> ratioB.toFloat()
                glideRawB > 0 && i < overlapRawB + glideRawB -> {
                    val u = smoothStep(((i - overlapRawB).toFloat() / max(1, glideRawB - 1)).coerceIn(0f, 1f))
                    (ratioB + (1.0 - ratioB) * u).toFloat()
                }
                else -> 1.0f
            }
        }
    }

    private fun loopStereo(cell: FloatArray, targetFrames: Int, sr: Int): FloatArray {
        val cellFrames = (cell.size / 2).coerceAtLeast(64)
        val xf = min(cellFrames / 6, (0.032 * sr).roundToInt().coerceAtLeast(16))
        val out = FloatArray(targetFrames * 2)
        for (i in 0 until targetFrames) {
            val pos = i % cellFrames
            var l = cell[pos * 2]
            var r = cell[pos * 2 + 1]
            if (i >= cellFrames && pos < xf) {
                val tailIdx = (cellFrames - xf + pos).coerceIn(0, cellFrames - 1)
                val u = smoothStep(pos.toFloat() / max(1, xf))
                val gt = cos(u * PI * 0.5).toFloat()
                val gh = sin(u * PI * 0.5).toFloat()
                l = cell[tailIdx * 2] * gt + l * gh
                r = cell[tailIdx * 2 + 1] * gt + r * gh
            }
            out[i * 2] = l
            out[i * 2 + 1] = r
        }
        return out
    }

    private fun fitLength(pcm: FloatArray, frames: Int): FloatArray {
        val out = FloatArray(frames * 2)
        val copy = min(pcm.size, out.size)
        System.arraycopy(pcm, 0, out, 0, copy)
        return out
    }

    private fun applyTailBrake(pcm: FloatArray, startFrame: Int, brakeFrames: Int): FloatArray {
        val total = pcm.size / 2
        if (brakeFrames <= 32 || startFrame >= total) return pcm
        val out = pcm.copyOf()
        var pos = startFrame.toDouble()
        val last = total - 1
        for (k in 0 until brakeFrames) {
            val dst = startFrame + k
            if (dst >= total) break
            val u = k.toDouble() / max(1, brakeFrames - 1)
            val speed = (1.0 - u).pow(1.65)
            val env = if (u > 0.82) cos(((u - 0.82) / 0.18) * PI * 0.5).toFloat() else 1f
            val i1 = pos.toInt().coerceIn(0, last)
            val i0 = max(0, i1 - 1)
            val i2 = min(last, i1 + 1)
            val i3 = min(last, i1 + 2)
            val frac = (pos - i1).coerceIn(0.0, 1.0).toFloat()
            out[dst * 2] = hermite(pcm[i0 * 2], pcm[i1 * 2], pcm[i2 * 2], pcm[i3 * 2], frac) * env
            out[dst * 2 + 1] = hermite(pcm[i0 * 2 + 1], pcm[i1 * 2 + 1], pcm[i2 * 2 + 1], pcm[i3 * 2 + 1], frac) * env
            pos += speed
        }
        return out
    }

    private fun applySweepFilter(
        pcm: FloatArray,
        sr: Int,
        mode: CustomFilterMode,
        startHz: Float,
        endHz: Float,
        resonance: Float,
    ): FloatArray {
        if (mode == CustomFilterMode.Off) return pcm
        val n = pcm.size / 2
        if (n < 32) return pcm
        val sHz = startHz.coerceIn(30f, 18_000f)
        val eHz = endHz.coerceIn(30f, 18_000f)
        val ratio = (eHz / sHz).coerceIn(0.01f, 500f)
        val freqs = FloatArray(n) { i ->
            val p = smoothStep(i.toFloat() / max(1, n - 1))
            (sHz * ratio.pow(p)).coerceIn(30f, 18_500f)
        }
        return DjEffects.svfSweepStereo(
            stereo = pcm,
            sampleRate = sr,
            cutoffHz = freqs,
            highpass = mode == CustomFilterMode.HighPassSweep,
            resonance = resonance.coerceIn(0.55f, 3.2f),
        )
    }

    private fun crossfadeSeam(pcm: FloatArray, seamFrame: Int, halfWin: Int) {
        val total = pcm.size / 2
        if (seamFrame <= 8 || seamFrame >= total - 8) return
        val w = minOf(halfWin, seamFrame - 1, total - seamFrame - 1).coerceAtLeast(1)
        val l0 = pcm[(seamFrame - 1) * 2]
        val r0 = pcm[(seamFrame - 1) * 2 + 1]
        val l1 = pcm[seamFrame * 2]
        val r1 = pcm[seamFrame * 2 + 1]
        val dl = (l1 - l0) * 0.5f
        val dr = (r1 - r0) * 0.5f
        if (abs(dl) < 0.03f && abs(dr) < 0.03f) return
        for (k in 0 until w) {
            val fade = 1f - smoothStep(k.toFloat() / w)
            val pre = seamFrame - 1 - k
            val post = seamFrame + k
            pcm[pre * 2] += dl * fade
            pcm[pre * 2 + 1] += dr * fade
            pcm[post * 2] -= dl * fade
            pcm[post * 2 + 1] -= dr * fade
        }
    }
}
