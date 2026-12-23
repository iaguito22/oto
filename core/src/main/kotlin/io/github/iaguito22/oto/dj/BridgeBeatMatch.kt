package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

// Mezclas a tempo: las dos sonando cuadradas y cambio en el drop.

/** 2. `beat_mix`: A intacta a 1.0x + B a tempo constante durante el cruce + swap constante de graves al beat 8 + planeo solo de B. */
internal fun BridgeCross.renderBeatMatch(
    vocalCarveDepthDb: Float = BEAT_MATCH_CARVE_A_DB,
    incomingCarveDepthDb: Float = BEAT_MATCH_CARVE_B_DB,
): Pair<FloatArray, Long> {
    if (stemsA != null && stemsB != null) {
        return renderBeatMatchStems(alignStemsToSampleRate(stemsA, sr), alignStemsToSampleRate(stemsB, sr))
    }

    val (lowARaw, midARaw, highA) = threeBandOfOutA(160.0, 2_600.0)
    val aFrames = highA.size / 2
    val midA = if (vocalCarveDepthDb > 0.2f && aFrames > 64) {
        val depth = FloatArray(aFrames) { i ->
            val p = i.toFloat() / max(1, aFrames - 1)
            val env = smoothStep((p - 0.18f) / 0.24f) * (1f - smoothStep((p - 0.85f) / 0.15f))
            -vocalCarveDepthDb * env
        }
        DjEffects.vocalCarveStereo(midARaw, sr, depth)
    } else midARaw

    val (stretchedB, rawBFrames) = prepareStretchedB(aFrames)
    val bFrames = stretchedB.size / 2
    val (lowB, midBRaw, highB) = threeBandOfStretchedB(rawBFrames, stretchedB, 160.0, 2_600.0)
    // Sin stems, B también entra con el centro recortado mientras A sigue sonando (su voz «espera» a que A se vaya)
    // y se abre del todo cuando A ya se ha ido (p ≈ 0,70).
    val carveBFrames = min(aFrames, bFrames)
    val midB = if (incomingCarveDepthDb > 0.2f && carveBFrames > 64) {
        val depth = FloatArray(carveBFrames) { i ->
            val p = i.toFloat() / max(1, aFrames - 1)
            -incomingCarveDepthDb * (1f - smoothStep((p - 0.45f) / 0.25f))
        }
        DjEffects.vocalCarveStereo(midBRaw, sr, depth)
    } else midBRaw

    val overlay = FloatArray(aFrames * 2)
    val swapAt = spec.bassSwapFrac.coerceIn(0.10f, 0.72f)
    val swapWidth = if (targetBpm > 20.0 && aFrames > 0) {
        ((0.50 * (60.0 / targetBpm) * sr) / aFrames).toFloat().coerceIn(0.024f, 0.090f)
    } else 0.048f

    for (i in 0 until aFrames) {
        val p = i.toFloat() / max(1, aFrames - 1)
        val thetaBass = smoothStep((p - (swapAt - swapWidth * 0.5f)) / swapWidth) * (PI.toFloat() * 0.5f)

        val outLowG = cos(thetaBass) * (1f - smoothStep((p - 0.85f) / 0.10f))
        val outMidG = fadeOut((p - 0.16f) / 0.72f)
        val outHighG = fadeOut((p - 0.22f) / 0.74f)

        val inHighG = fadeIn(p / 0.44f)
        val inMidG = fadeIn((p - 0.06f) / 0.62f)
        val inLowG = sin(thetaBass)

        for (k in i * 2..i * 2 + 1) {
            var v = lowARaw[k] * outLowG + midA[k] * outMidG + highA[k] * outHighG
            if (i < bFrames) v += lowB[k] * inLowG + midB[k] * inMidG + highB[k] * inHighG
            overlay[k] = v
        }
    }
    val out = withTailB(aFrames, bFrames) { lowB[it] + midB[it] + highB[it] }
    joinOverlay(overlay, out)
    return out to handoffToDryB(out, bFrames, entryBFrame + rawBFrames)
}

/**
 * Cuadre de beats con stems: las mismas curvas de 3 bandas que [renderBeatMatch] sobre los instrumentales, y las voces
 * aparte con relevo ([vocalHandoff]): A canta hasta un final de frase hacia la mitad del cruce y B no canta hasta
 * después. Misma rampa de A que sin stems ([OUT_RAMP_SEC]), que es la que mide la corrección de fase.
 */
private fun BridgeCross.renderBeatMatchStems(stA: SeparatedStems, stB: SeparatedStems): Pair<FloatArray, Long> {
    val (aVoc, aInst) = stretchOutStemsSegment(stA, rampSec = OUT_RAMP_SEC)
    val aFrames = min(aInst.size, aVoc.size) / 2
    val bandsA = DjDsp.linearPhaseThreeBandStereo(aInst, sr, lowHz = 160.0, highHz = 2_600.0)

    val (bFull, bVoc, bInst, rawBFrames) = prepareStretchedStemsB(stB, aFrames)
    val bFrames = minOf(bFull.size, bInst.size, bVoc.size) / 2
    val bandsB = DjDsp.linearPhaseThreeBandStereo(bInst, sr, lowHz = 160.0, highHz = 2_600.0)

    val overlay = FloatArray(aFrames * 2)
    val handoff = vocalHandoff(aVoc, bVoc, aFrames, sr, beatMs, earliestP = 0.30f, nominalP = 0.50f, latestP = 0.72f,
        cues = vocalCuesOf(spec, aFrames, sr, ratioA, ratioB, shiftBMs))
    notes?.add(handoffNote(handoff, sr))
    val swapAt = spec.bassSwapFrac.coerceIn(0.10f, 0.72f)
    // Por capas ([Layers]): el beat de B entra entero con el cambio de graves y el resto un compás después.
    val (layers, ownRise) = layersWithDrop(sr, beatMs, (swapAt * (aFrames - 1)).roundToInt(), aFrames, bandsB.high) { it.musicIn }
    val drumsA = upperDrums(bandsA, sr, layers.splitFrom, layers.splitTo)
    val drumsB = upperDrums(bandsB, sr, layers.splitFrom, layers.splitTo)
    for (i in 0 until aFrames) {
        val aBeatG = layers.down(i, layers.bass)
        val aDrumsG = layers.aDrums(i)
        val aMusicG = layers.aMusic(i, layers.musicIn)
        val bLowG = layers.up(i, layers.bass)
        val bDrumsG = layers.up(i, layers.drumsIn)
        val bMusicG = layers.up(i, layers.musicIn)
        for (k in i * 2..i * 2 + 1) {
            // Las voces solo siguen el relevo.
            val dA = drumsA.at(k)
            var v = bandsA.low[k] * aBeatG + dA * aDrumsG + (bandsA.mid[k] + bandsA.high[k] - dA) * aMusicG + aVoc[k] * handoff.a[i]
            if (i < bFrames) {
                val dB = drumsB.at(k)
                v += bandsB.low[k] * bLowG + dB * bDrumsG + (bandsB.mid[k] + bandsB.high[k] - dB) * bMusicG + bVoc[k] * handoff.b[i]
            }
            overlay[k] = v
        }
    }
    noteOwnRise(aFrames, layers.musicIn, layers.beat, ownRise, notes)
    val out = withTailB(aFrames, bFrames) { bFull[it] }
    joinOverlay(overlay, out)
    return out to handoffToDryB(out, bFrames, entryBFrame + rawBFrames)
}

/** Alinea el tramo final de B estirado con [sliceB] seco mediante correlación y aplica un micro-crossfade de 12 ms. */
internal fun BridgeCross.handoffToDryB(out: FloatArray, bFrames: Int, approxEndFrameB: Int, minHandoffMs: Long = spec.entryInMs): Long {
    val total = out.size / 2
    // Ventana de 250 ms (antes 40 ms): en un tramo casi callado entre dos golpes, 40 ms se parecen a cualquier
    // otro silencio y el ancla caía en el borde de la búsqueda (medido: costura a +90 ms, un trozo de B repetido).
    val tailFrames = min((0.250 * sr).roundToInt(), bFrames / 4).coerceAtLeast(128)
    val matchedFrameB = findBestContinuityEndFrame(
        stretched = out,
        stretchedEndFrame = total,
        sliceB = sliceB,
        approxEndFrameB = approxEndFrameB,
        sr = sr,
        winFrames = tailFrames,
    )
    // El relevo público usa milisegundos enteros. Empalmar contra ese mismo sample evita que el redondeo
    // posterior (hasta medio ms) cambie la fase justo al empezar el tramo seco, especialmente en tonos sostenidos.
    val handoffMs = (originB + ((matchedFrameB * 1000.0) / sr).roundToLong()).coerceAtLeast(minHandoffMs)
    val anchorFrameB = (((handoffMs - originB) * sr) / 1000.0).roundToInt()
        .coerceIn(0, sliceB.size / 2)
    val xf = min((0.012 * sr).roundToInt(), min(total / 2, anchorFrameB))
    if (xf > 16) {
        for (k in 0 until xf) {
            val srcFrame = anchorFrameB - xf + k
            if (srcFrame in 0 until (sliceB.size / 2)) {
                val dstFrame = total - xf + k
                val u = k.toFloat() / xf
                val gStretched = cos(u * PI * 0.5).toFloat()
                val gDry = sin(u * PI * 0.5).toFloat()
                for (ch in 0..1) out[dstFrame * 2 + ch] = out[dstFrame * 2 + ch] * gStretched + sliceB[srcFrame * 2 + ch] * gainB * gDry
            }
        }
    }
    return handoffMs
}

private fun findBestContinuityEndFrame(
    stretched: FloatArray,
    stretchedEndFrame: Int,
    sliceB: FloatArray,
    approxEndFrameB: Int,
    sr: Int,
    winFrames: Int,
): Int {
    val totalBFrames = sliceB.size / 2
    if (totalBFrames <= winFrames + 16 || stretchedEndFrame <= winFrames) {
        return approxEndFrameB.coerceIn(0, totalBFrames)
    }
    val searchRadius = (0.090 * sr).roundToInt()
    val sStart = stretchedEndFrame - winFrames
    var bestEnd = approxEndFrameB.coerceIn(winFrames, totalBFrames)
    var bestScore = Double.NEGATIVE_INFINITY
    val loEnd = (approxEndFrameB - searchRadius).coerceIn(winFrames, totalBFrames)
    val hiEnd = (approxEndFrameB + searchRadius).coerceIn(loEnd, totalBFrames)

    fun corrAt(candEnd: Int, step: Int): Double {
        val bStart = candEnd - winFrames
        var num = 0.0
        var e1 = 0.0
        var e2 = 0.0
        var k = 0
        while (k < winFrames) {
            val a = stretched[(sStart + k) * 2].toDouble() + stretched[(sStart + k) * 2 + 1]
            val b = sliceB[(bStart + k) * 2].toDouble() + sliceB[(bStart + k) * 2 + 1]
            num += a * b
            e1 += a * a
            e2 += b * b
            k += step
        }
        return num / (kotlin.math.sqrt(e1 * e2) + 1e-8)
    }

    // La posición calculada (`approxEndFrameB`) ya es buena: alejarse de ella cuesta un poco, y si nada se parece de
    // verdad (correlación < 0,3) se queda ella.
    fun distCost(c: Int): Double = 0.15 * abs(c - approxEndFrameB).toDouble() / searchRadius
    var cand = loEnd
    var coarseEnd = bestEnd
    while (cand <= hiEnd) {
        val sc = corrAt(cand, 4) - distCost(cand)
        if (sc > bestScore) {
            bestScore = sc
            coarseEnd = cand
        }
        cand += 4
    }
    bestScore = Double.NEGATIVE_INFINITY
    var bestCorr = 0.0
    for (fine in (coarseEnd - 6).coerceAtLeast(loEnd)..(coarseEnd + 6).coerceAtMost(hiEnd)) {
        val corr = corrAt(fine, 1)
        val sc = corr - distCost(fine)
        if (sc > bestScore) {
            bestScore = sc
            bestCorr = corr
            bestEnd = fine
        }
    }
    return if (bestCorr >= 0.3) bestEnd else approxEndFrameB.coerceIn(winFrames, totalBFrames)
}

/** `DropSwap`: subida HPF + tensión en A y cambio limpio en el downbeat exacto del drop de B a tempo. */
internal fun BridgeCross.renderDropSwap(): Pair<FloatArray, Long> {
    val rawPickupFrames = (((spec.cueOutEndMs - spec.cueOutStartMs) / 1000.0) * sr).roundToInt().coerceAtLeast((0.6 * sr).roundToInt())
    val rawPickup = scaledSlice(sliceA, startAFrame, rawPickupFrames, gainA)
    val pickupStretched = if (DjTempoMatch.isStretched(ratioA)) {
        val speed = FloatArray(rawPickup.size / 2) { ratioA.toFloat() }
        traceA.play(0, startAFrame, speed.size, speed)
        DjTimeStretch.timeStretchStereo(rawPickup, sr, speed)
    } else rawPickup
    val pickupFrames = (pickupStretched.size / 2).coerceAtLeast(64)
    val hpfHz = FloatArray(pickupFrames) { i ->
        val p = i.toFloat() / max(1, pickupFrames - 1)
        (38f * (880f / 38f).pow(p * p * p)).coerceIn(35f, 920f)
    }
    val sweptA = DjEffects.svfSweepStereo(pickupStretched, sr, hpfHz, highpass = true, resonance = 0.72f)
    val tailDecayFrames = (0.45 * sr).roundToInt()
    val paddedA = FloatArray((pickupFrames + tailDecayFrames) * 2)
    System.arraycopy(sweptA, 0, paddedA, 0, pickupFrames * 2)
    val verbTotal = pickupFrames + tailDecayFrames
    val verbA = DjEffects.stereoReverb(
        paddedA, sr,
        sendEnv = FloatArray(verbTotal) { i -> if (i < pickupFrames) 0.65f else 0f },
        wetEnv = FloatArray(verbTotal) { 0.45f },
        roomSize = 0.54f,
        damping = 0.42f,
    )

    val tailOutFrames = ((spec.transitionDurationMs - spec.pickupMs).coerceAtLeast(1_200L) * sr / 1_000.0).roundToInt()
    val (stretchedB, rawBFrames) = prepareStretchedB(tailOutFrames)
    val bFrames = stretchedB.size / 2
    val seamFrames = min(pickupFrames / 4, (0.018 * sr).roundToInt())
    val bStartFrameInOut = (pickupFrames - seamFrames / 2).coerceAtLeast(0)
    traceB.shift(bStartFrameInOut)
    val total = max(pickupFrames + tailDecayFrames, bStartFrameInOut + bFrames)
    val out = FloatArray(total * 2)
    for (i in 0 until total) {
        val dryG = if (i > pickupFrames - seamFrames) fadeOut((i - (pickupFrames - seamFrames)).toFloat() / max(1, seamFrames)) else 1f
        val fadeVerb = 1f - smoothStep((i - pickupFrames).toFloat() / tailDecayFrames)
        val bIdx = i - bStartFrameInOut
        val inG = if (bIdx < seamFrames) fadeIn(bIdx.toFloat() / seamFrames) else 1f
        for (ch in 0..1) {
            val k = i * 2 + ch
            var v = 0f
            if (i < pickupFrames) v += sweptA[k] * dryG + verbA[k] * 0.25f
            else if (i < pickupFrames + tailDecayFrames) v += verbA[k] * 0.35f * fadeVerb
            if (bIdx in 0 until bFrames) v += stretchedB[bIdx * 2 + ch] * inG
            out[k] = v
        }
    }
    return out to handoffToDryB(out, bFrames, entryBFrame + rawBFrames)
}

/**
 * Recorte de voz sin stems (pico en 1,45 kHz del canal central, `DjEffects.vocalCarveStereo`, máximo 7,5 dB): ni graves
 * ni laterales, así que la base conserva pegada y anchura. 11/12: el cuadre de beats pasa de 3,8 a 6 dB en A y B
 * entra con 4,5 dB menos de centro hasta que A se va; los estilos que esperaban stems y no los tienen (mashup y voz
 * encima) usan el máximo, 7,5 dB (antes 6 y 6,8). Sin oír.
 */
private const val BEAT_MATCH_CARVE_A_DB = 6.0f

private const val BEAT_MATCH_CARVE_B_DB = 4.5f

/**
 * `FilterEcho` con B a tempo y en fase: lo dice el plan (`beatAligned`). Solo en specs hechos a mano sin ese dato se
 * deduce de los BPM como antes.
 */
internal fun echoBeatAligned(spec: DjBridgeSpec): Boolean = spec.beatAligned
    ?: ((spec.bpmA > 20.0 && spec.bpmB > 20.0 && DjHarmonic.bpmRelation(spec.bpmA, spec.bpmB).relDiffPct <= 9.5) ||
        DjTempoMatch.isStretched(spec.tempoMatchRatio))

/** Velocidad a la que B va al tempo de A (`bpmA / bpmB efectivo`); 1 si falta alguno de los dos tempos. */
internal fun beatMatchRatio(spec: DjBridgeSpec): Double =
    if (spec.bpmA > 20.0 && spec.bpmB > 20.0) clampFor(spec, spec.tempoMatchRatio) else 1.0
