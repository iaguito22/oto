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
internal fun renderBeatMatch(
    spec: DjBridgeSpec,
    sliceA: FloatArray,
    originA: Long,
    sliceB: FloatArray,
    originB: Long,
    gainA: Float,
    gainB: Float,
    sr: Int,
    vocalCarveDepthDb: Float = BEAT_MATCH_CARVE_A_DB,
    incomingCarveDepthDb: Float = BEAT_MATCH_CARVE_B_DB,
    stemsA: SeparatedStems? = null,
    stemsB: SeparatedStems? = null,
    notes: MutableList<String>? = null,
): Pair<FloatArray, Long> {
    if (stemsA != null && stemsB != null) {
        return renderBeatMatchStems(spec, sliceA, originA, sliceB, originB, gainA, gainB, sr, stemsA, stemsB, notes)
    }
    val ratio = beatMatchRatio(spec)
    val ratioA = outgoingRatio(spec)
    val targetBpm = if (spec.bpmA > 20.0) spec.bpmA * ratioA else spec.bpmA
    val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
    val rawAFrames = (((spec.cueOutEndMs - spec.cueOutStartMs) / 1000.0) * sr).roundToInt().coerceAtLeast(sr * 2)

    val (lowARaw, midARaw, highA) = threeBandOfOutA(
        sliceA = sliceA,
        startAFrame = startAFrame,
        rawAFrames = rawAFrames,
        ratioA = ratioA,
        gainA = gainA,
        sr = sr,
        lowHz = 160.0,
        highHz = 2_600.0,
    )
    val aFrames = highA.size / 2
    val midA = if (vocalCarveDepthDb > 0.2f && aFrames > 64) {
        val depth = FloatArray(aFrames) { i ->
            val p = i.toFloat() / max(1, aFrames - 1)
            val env = smoothStep(((p - 0.18f) / 0.24f).coerceIn(0f, 1f)) * (1f - smoothStep(((p - 0.85f) / 0.15f).coerceIn(0f, 1f)))
            -vocalCarveDepthDb * env
        }
        DjEffects.vocalCarveStereo(midARaw, sr, depth)
    } else midARaw

    val shiftBMs = spec.kickShiftMs.coerceIn(-420.0, 800.0)
    val entryBFrame = (((spec.entryInMs + shiftBMs - originB).coerceAtLeast(0.0) / 1000.0) * sr).roundToInt()
    val overlapRawB = (aFrames * ratio).roundToInt().coerceAtLeast(sr)
    val glideOutFrames = ((DjTempoMatch.renderedGlideMs(targetBpm, ratio) / 1000.0) * sr).roundToInt()
    val glideRawB = (glideOutFrames * (ratio + 1.0) * 0.5).roundToInt().coerceAtLeast(sr / 2)
    val dryTailRawB = (0.20 * sr).roundToInt()
    val rawB = DjDsp.sliceStereo(sliceB, entryBFrame, overlapRawB + glideRawB + dryTailRawB)
    scaleStereoInPlace(rawB, gainB)
    val rawBFrames = rawB.size / 2

    val stretchedB = if (DjTempoMatch.isStretched(ratio)) {
        val speedB = FloatArray(rawBFrames) { i ->
            when {
                i < overlapRawB -> ratio.toFloat()
                i < overlapRawB + glideRawB -> {
                    val u = smoothStep(((i - overlapRawB).toFloat() / max(1, glideRawB - 1)).coerceIn(0f, 1f))
                    (ratio + (1.0 - ratio) * u).toFloat()
                }
                else -> 1.0f
            }
        }
        DjTimeStretch.timeStretchStereo(rawB, sr, speedB)
    } else {
        rawB
    }
    val bFrames = stretchedB.size / 2

    val approxEndB = entryBFrame + rawBFrames
    val (lowB, midBRaw, highB) = threeBandOfStretchedB(
        sliceB = sliceB,
        entryBFrame = entryBFrame,
        rawBFrames = rawBFrames,
        stretchedB = stretchedB,
        gainB = gainB,
        sr = sr,
        lowHz = 160.0,
        highHz = 2_600.0,
    )
    // Sin stems, B también entra con el centro recortado mientras A sigue sonando (su voz «espera» a que A se vaya)
    // y se abre del todo cuando A ya se ha ido (p ≈ 0,70).
    val carveBFrames = min(aFrames, bFrames)
    val midB = if (incomingCarveDepthDb > 0.2f && carveBFrames > 64) {
        val depth = FloatArray(carveBFrames) { i ->
            val p = i.toFloat() / max(1, aFrames - 1)
            -incomingCarveDepthDb * (1f - smoothStep(((p - 0.45f) / 0.25f).coerceIn(0f, 1f)))
        }
        DjEffects.vocalCarveStereo(midBRaw, sr, depth)
    } else midBRaw

    val total = max(aFrames, bFrames)
    val mixOverlay = FloatArray(min(aFrames, total) * 2)
    val out = FloatArray(total * 2)
    val swapAt = spec.bassSwapFrac.coerceIn(0.10f, 0.72f)
    val swapWidth = if (targetBpm > 20.0 && aFrames > 0) {
        ((0.50 * (60.0 / targetBpm) * sr) / aFrames).toFloat().coerceIn(0.024f, 0.090f)
    } else 0.048f

    for (i in 0 until total) {
        if (i < aFrames) {
            val p = i.toFloat() / max(1, aFrames - 1)
            val swapU = ((p - (swapAt - swapWidth * 0.5f)) / swapWidth).coerceIn(0f, 1f)
            val thetaBass = smoothStep(swapU) * (PI.toFloat() * 0.5f)

            val outLowG = cos(thetaBass) * (1f - smoothStep(((p - 0.85f) / 0.10f).coerceIn(0f, 1f)))
            val outMidG = cos(smoothStep(((p - 0.16f) / 0.72f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
            val outHighG = cos(smoothStep(((p - 0.22f) / 0.74f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()

            val inHighG = sin(smoothStep((p / 0.44f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
            val inMidG = sin(smoothStep(((p - 0.06f) / 0.62f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
            val inLowG = sin(thetaBass)

            var l = lowARaw[i * 2] * outLowG + midA[i * 2] * outMidG + highA[i * 2] * outHighG
            var r = lowARaw[i * 2 + 1] * outLowG + midA[i * 2 + 1] * outMidG + highA[i * 2 + 1] * outHighG
            if (i < bFrames) {
                l += lowB[i * 2] * inLowG + midB[i * 2] * inMidG + highB[i * 2] * inHighG
                r += lowB[i * 2 + 1] * inLowG + midB[i * 2 + 1] * inMidG + highB[i * 2 + 1] * inHighG
            }
            mixOverlay[i * 2] = l
            mixOverlay[i * 2 + 1] = r
        } else if (i < bFrames) {
            out[i * 2] = lowB[i * 2] + midB[i * 2] + highB[i * 2]
            out[i * 2 + 1] = lowB[i * 2 + 1] + midB[i * 2 + 1] + highB[i * 2 + 1]
        }
    }
    val glued = DjEffects.glueCompressStereo(mixOverlay, sr, thresholdDb = -2.5, ratio = 1.6, inPlace = true)
    System.arraycopy(glued, 0, out, 0, glued.size)
    smoothSpliceSeam(out, min(aFrames, total), sr)

    // Tiempo real consumido en los samples originales de B, afinado por correlación para empatar al sample con postRoll.
    val handoffMsExact = blendContinuityHandoffB(
        out = out,
        total = total,
        bFrames = bFrames,
        sliceB = sliceB,
        approxEndFrameB = approxEndB,
        originB = originB,
        gainB = gainB,
        minHandoffMs = spec.entryInMs,
        sr = sr,
    )
    return out to handoffMsExact
}

/**
 * Cuadre de beats con stems: las mismas curvas de 3 bandas que [renderBeatMatch] sobre los instrumentales, y las voces
 * aparte con relevo ([vocalHandoff]): A canta hasta un final de frase hacia la mitad del cruce y B no canta hasta
 * después. Misma rampa de A que sin stems ([OUT_RAMP_SEC]), que es la que mide la corrección de fase.
 */
private fun renderBeatMatchStems(
    spec: DjBridgeSpec,
    sliceA: FloatArray,
    originA: Long,
    sliceB: FloatArray,
    originB: Long,
    gainA: Float,
    gainB: Float,
    sr: Int,
    stemsA: SeparatedStems,
    stemsB: SeparatedStems,
    notes: MutableList<String>? = null,
): Pair<FloatArray, Long> {
    val stA = alignStemsToSampleRate(stemsA, sr)
    val stB = alignStemsToSampleRate(stemsB, sr)
    val ratio = beatMatchRatio(spec)
    val ratioA = outgoingRatio(spec)
    val targetBpm = if (spec.bpmA > 20.0) spec.bpmA * ratioA else spec.bpmA
    val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
    val rawAFrames = (((spec.cueOutEndMs - spec.cueOutStartMs) / 1000.0) * sr).roundToInt().coerceAtLeast(sr * 2)
    val (aVoc, aInst) = stretchOutStemsSegment(sliceA, stA, startAFrame, rawAFrames, ratioA, gainA, sr, rampSec = OUT_RAMP_SEC)
    val aFrames = min(aInst.size, aVoc.size) / 2
    val bandsA = DjDsp.linearPhaseThreeBandStereo(aInst, sr, lowHz = 160.0, highHz = 2_600.0)

    val shiftBMs = spec.kickShiftMs.coerceIn(-420.0, 800.0)
    val entryBFrame = (((spec.entryInMs + shiftBMs - originB).coerceAtLeast(0.0) / 1000.0) * sr).roundToInt()
    val (bFull, bVoc, bInst, rawBFrames) = prepareStretchedStemsB(sliceB, stB, entryBFrame, aFrames, ratio, targetBpm, gainB, sr)
    val bFrames = minOf(bFull.size, bInst.size, bVoc.size) / 2
    val bandsB = DjDsp.linearPhaseThreeBandStereo(bInst, sr, lowHz = 160.0, highHz = 2_600.0)

    val total = max(aFrames, bFrames)
    val overlayFrames = min(aFrames, total)
    val overlay = FloatArray(overlayFrames * 2)
    val out = FloatArray(total * 2)
    val beatMs = if (targetBpm > 20.0) 60_000.0 / targetBpm else 500.0
    val handoff = vocalHandoff(aVoc, bVoc, overlayFrames, sr, beatMs, earliestP = 0.30f, nominalP = 0.50f, latestP = 0.72f,
        cues = vocalCuesOf(spec, overlayFrames, sr, ratioA, ratio, shiftBMs))
    notes?.add(handoffNote(handoff, sr))
    val swapAt = spec.bassSwapFrac.coerceIn(0.10f, 0.72f)
    // Por capas ([Layers]): el beat de B entra entero con el cambio de graves y el resto un compás después.
    val (layers, ownRise) = layersWithDrop(sr, beatMs, (swapAt * (aFrames - 1)).roundToInt(), overlayFrames, bandsB.high) { it.musicIn }
    val drumsA = upperDrums(bandsA, sr, layers.splitFrom, layers.splitTo)
    val drumsB = upperDrums(bandsB, sr, layers.splitFrom, layers.splitTo)
    for (i in 0 until total) {
        if (i < overlayFrames) {
            val aBeatG = layers.down(i, layers.bass)
            val aDrumsG = layers.aDrums(i)
            val aMusicG = layers.aMusic(i, layers.musicIn)
            // Las voces solo siguen el relevo (antes también la curva de medios, que con capas ya no existe).
            val aVocG = handoff.a[i]
            val i2 = i * 2
            val dAL = drumsA.at(i2)
            val dAR = drumsA.at(i2 + 1)
            var l = bandsA.low[i2] * aBeatG + dAL * aDrumsG + (bandsA.mid[i2] + bandsA.high[i2] - dAL) * aMusicG + aVoc[i2] * aVocG
            var r = bandsA.low[i2 + 1] * aBeatG + dAR * aDrumsG + (bandsA.mid[i2 + 1] + bandsA.high[i2 + 1] - dAR) * aMusicG + aVoc[i2 + 1] * aVocG
            if (i < bFrames) {
                val bVocG = handoff.b[i]
                val bLowG = layers.up(i, layers.bass)
                val bDrumsG = layers.up(i, layers.drumsIn)
                val bMusicG = layers.up(i, layers.musicIn)
                val dBL = drumsB.at(i2)
                val dBR = drumsB.at(i2 + 1)
                l += bandsB.low[i2] * bLowG + dBL * bDrumsG + (bandsB.mid[i2] + bandsB.high[i2] - dBL) * bMusicG + bVoc[i2] * bVocG
                r += bandsB.low[i2 + 1] * bLowG + dBR * bDrumsG + (bandsB.mid[i2 + 1] + bandsB.high[i2 + 1] - dBR) * bMusicG + bVoc[i2 + 1] * bVocG
            }
            overlay[i2] = l
            overlay[i2 + 1] = r
        } else if (i < bFrames) {
            out[i * 2] = bFull[i * 2]
            out[i * 2 + 1] = bFull[i * 2 + 1]
        }
    }
    noteOwnRise(overlayFrames, layers.musicIn, layers.beat, ownRise, notes)
    val glued = DjEffects.glueCompressStereo(overlay, sr, thresholdDb = -2.5, ratio = 1.6, inPlace = true)
    System.arraycopy(glued, 0, out, 0, glued.size)
    smoothSpliceSeam(out, overlayFrames, sr)
    val handoffMs = blendContinuityHandoffB(out, total, bFrames, sliceB, entryBFrame + rawBFrames, originB, gainB, spec.entryInMs, sr)
    return out to handoffMs
}

/** Alinea el tramo final de B estirado con [sliceB] seco mediante correlación y aplica un micro-crossfade de 12 ms. */
internal fun blendContinuityHandoffB(
    out: FloatArray,
    total: Int,
    bFrames: Int,
    sliceB: FloatArray,
    approxEndFrameB: Int,
    originB: Long,
    gainB: Float,
    minHandoffMs: Long,
    sr: Int,
): Long {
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
                out[dstFrame * 2] = out[dstFrame * 2] * gStretched + sliceB[srcFrame * 2] * gainB * gDry
                out[dstFrame * 2 + 1] = out[dstFrame * 2 + 1] * gStretched + sliceB[srcFrame * 2 + 1] * gainB * gDry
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
internal fun renderDropSwap(
    spec: DjBridgeSpec,
    sliceA: FloatArray,
    originA: Long,
    sliceB: FloatArray,
    originB: Long,
    gainA: Float,
    gainB: Float,
    sr: Int,
): Pair<FloatArray, Long> {
    val ratioA = outgoingRatio(spec)
    val ratioB = beatMatchRatio(spec)
    val targetBpm = if (spec.bpmA > 20.0) spec.bpmA * ratioA else spec.bpmA
    val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
    val rawPickupFrames = (((spec.cueOutEndMs - spec.cueOutStartMs) / 1000.0) * sr).roundToInt().coerceAtLeast((0.6 * sr).roundToInt())
    val rawPickup = DjDsp.sliceStereo(sliceA, startAFrame, rawPickupFrames)
    scaleStereoInPlace(rawPickup, gainA)
    val pickupStretched = if (DjTempoMatch.isStretched(ratioA)) {
        DjTimeStretch.timeStretchStereo(rawPickup, sr, FloatArray(rawPickup.size / 2) { ratioA.toFloat() })
    } else rawPickup
    val pickupFrames = (pickupStretched.size / 2).coerceAtLeast(64)
    val hpfHz = FloatArray(pickupFrames) { i ->
        val p = i.toFloat() / max(1, pickupFrames - 1)
        (38f * (880f / 38f).pow(p * p * p)).coerceIn(35f, 920f)
    }
    val sweptA = DjEffects.svfSweepStereo(pickupStretched, sr, hpfHz, highpass = true, resonance = 0.72f, steep24Db = false)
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
    val shiftBMs = spec.kickShiftMs.coerceIn(-420.0, 800.0)
    val entryBFrame = (((spec.entryInMs + shiftBMs - originB).coerceAtLeast(0.0) / 1000.0) * sr).roundToInt()
    val (stretchedB, rawBFrames) = prepareStretchedB(sliceB, entryBFrame, tailOutFrames, ratioB, targetBpm, gainB, sr)
    val bFrames = stretchedB.size / 2
    val seamFrames = min(pickupFrames / 4, (0.018 * sr).roundToInt())
    val bStartFrameInOut = (pickupFrames - seamFrames / 2).coerceAtLeast(0)
    val total = max(pickupFrames + tailDecayFrames, bStartFrameInOut + bFrames)
    val out = FloatArray(total * 2)
    for (i in 0 until total) {
        var l = 0f
        var r = 0f
        if (i < pickupFrames) {
            val p = (i - (pickupFrames - seamFrames)).toFloat() / max(1, seamFrames)
            val dryG = if (p > 0f) cos(smoothStep(p) * PI * 0.5).toFloat() else 1f
            l += sweptA[i * 2] * dryG + verbA[i * 2] * 0.25f
            r += sweptA[i * 2 + 1] * dryG + verbA[i * 2 + 1] * 0.25f
        } else if (i < pickupFrames + tailDecayFrames) {
            val fadeVerb = 1f - smoothStep((i - pickupFrames).toFloat() / tailDecayFrames)
            l += verbA[i * 2] * 0.35f * fadeVerb
            r += verbA[i * 2 + 1] * 0.35f * fadeVerb
        }
        val bIdx = i - bStartFrameInOut
        if (bIdx in 0 until bFrames) {
            val inG = if (bIdx < seamFrames) sin(smoothStep(bIdx.toFloat() / seamFrames) * PI * 0.5).toFloat() else 1f
            l += stretchedB[bIdx * 2] * inG
            r += stretchedB[bIdx * 2 + 1] * inG
        }
        out[i * 2] = l
        out[i * 2 + 1] = r
    }
    val handoffBMs = blendContinuityHandoffB(out, total, bFrames, sliceB, entryBFrame + rawBFrames, originB, gainB, spec.entryInMs, sr)
    return out to handoffBMs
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
