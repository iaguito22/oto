package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

// Piezas que comparten varios tipos de mezcla ([DjBridgeRenderer]).

internal data class StretchedStemsB(
    val mix: FloatArray,
    val vocals: FloatArray,
    val instrumental: FloatArray,
    val rawFrames: Int,
)

/** Estira los stems de A a la vez. [wsola]: con el método antiguo ([DjTimeStretch.wsolaStemsStereo]). */
internal fun stretchOutStemsSegment(
    sliceA: FloatArray,
    stemsA: SeparatedStems,
    startFrame: Int,
    rawFrames: Int,
    ratioA: Double,
    gainA: Float,
    sr: Int,
    rampSec: Double = OUT_RAMP_STEMS_SEC,
    wsola: Boolean = false,
): Pair<FloatArray, FloatArray> {
    val rawVoc = DjDsp.sliceStereo(stemsA.vocals, startFrame, rawFrames)
    val rawInst = DjDsp.sliceStereo(stemsA.instrumental, startFrame, rawFrames)
    scaleStereoInPlace(rawVoc, gainA)
    scaleStereoInPlace(rawInst, gainA)
    if (!DjTempoMatch.isStretched(ratioA)) return rawVoc to rawInst
    val n = rawVoc.size / 2
    val curve = outRampCurve(n, ratioA, outRampFrames(n, rampSec, sr))
    if (!wsola) return DjTimeStretch.timeStretchTwoStemsStereo(rawVoc, rawInst, sr, curve)
    val rawMix = DjDsp.sliceStereo(sliceA, startFrame, rawFrames)
    scaleStereoInPlace(rawMix, gainA)
    val (_, voc, inst) = DjTimeStretch.wsolaStemsStereo(rawMix, rawVoc, rawInst, sr, curve)
    return voc to inst
}

/** Estira B y sus stems a la vez para garantizar `bVoc + bInst == bFull` sin cortes al relevar. [wsola]: como en A. */
internal fun prepareStretchedStemsB(
    sliceB: FloatArray,
    stemsB: SeparatedStems,
    entryBFrame: Int,
    overlapOutFrames: Int,
    ratioB: Double,
    targetBpm: Double,
    gainB: Float,
    sr: Int,
    loop: IntroLoop? = null,
    wsola: Boolean = false,
): StretchedStemsB {
    val overlapRawB = (overlapOutFrames * ratioB).roundToInt().coerceAtLeast(sr / 2)
    val glideOutFrames = ((DjTempoMatch.renderedGlideMs(targetBpm, ratioB) / 1000.0) * sr).roundToInt()
    val glideRawB = (glideOutFrames * (ratioB + 1.0) * 0.5).roundToInt().coerceAtLeast(sr / 2)
    val dryTailRawB = (0.20 * sr).roundToInt()
    val totalRaw = overlapRawB + glideRawB + dryTailRawB
    // Con el bucle de la intro, los tres con la misma línea alargada (así sigue `voz + resto == B`).
    fun cut(src: FloatArray) =
        if (loop == null) DjDsp.sliceStereo(src, entryBFrame, totalRaw) else sliceLooped(src, entryBFrame, totalRaw, loop, sr)
    val rawMix = cut(sliceB)
    val rawVoc = cut(stemsB.vocals)
    val rawInst = cut(stemsB.instrumental)
    if (loop != null && loop.repeats > 0) muteVoiceBeforeVerse(rawMix, rawVoc, rawInst, loop.atFrame + loop.extraFrames - entryBFrame, sr)
    scaleStereoInPlace(rawMix, gainB)
    scaleStereoInPlace(rawVoc, gainB)
    scaleStereoInPlace(rawInst, gainB)
    val rawFrames = rawMix.size / 2
    if (!DjTempoMatch.isStretched(ratioB)) return StretchedStemsB(rawMix, rawVoc, rawInst, rawFrames)
    val speedB = FloatArray(rawFrames) { i ->
        when {
            i < overlapRawB -> ratioB.toFloat()
            i < overlapRawB + glideRawB -> {
                val u = smoothStep(((i - overlapRawB).toFloat() / max(1, glideRawB - 1)).coerceIn(0f, 1f))
                (ratioB + (1.0 - ratioB) * u).toFloat()
            }
            else -> 1.0f
        }
    }
    val (sMix, sVoc, sInst) =
        if (wsola) DjTimeStretch.wsolaStemsStereo(rawMix, rawVoc, rawInst, sr, speedB)
        else DjTimeStretch.timeStretchStemsStereo(rawMix, rawVoc, rawInst, sr, speedB)
    return StretchedStemsB(sMix, sVoc, sInst, rawFrames)
}

internal fun alignStemsToSampleRate(stems: SeparatedStems, targetSr: Int): SeparatedStems {
    if (stems.sampleRate == targetSr || stems.sampleRate <= 0) return stems
    return SeparatedStems(
        vocals = DjDsp.resampleStereo(stems.vocals, stems.sampleRate, targetSr),
        instrumental = DjDsp.resampleStereo(stems.instrumental, stems.sampleRate, targetSr),
        sampleRate = targetSr,
    )
}

/** Rampa con la que A pasa de 1× a su ratio al empezar la mezcla a tempo (sin stems / con stems). */
internal const val OUT_RAMP_SEC = 0.50

internal const val OUT_RAMP_STEMS_SEC = 0.30

/** Frames de la rampa de A para un tramo de [rawFrames]: [rampSec] o un cuarto del tramo si es más corto. */
internal fun outRampFrames(rawFrames: Int, rampSec: Double, sr: Int): Int =
    min(rawFrames / 4, (rampSec * sr).roundToInt()).coerceAtLeast(1)

/**
 * Velocidad de A por frame: de 1× a [ratioA] en [rampFrames] y luego fija. La usan el estirado de A y la corrección
 * de fase, que tiene que saber dónde cae cada golpe de A con la rampa incluida.
 */
internal fun outRampCurve(frames: Int, ratioA: Double, rampFrames: Int): FloatArray = FloatArray(frames) { i ->
    if (i < rampFrames) {
        val u = smoothStep(i.toFloat() / rampFrames)
        (1.0 + (ratioA - 1.0) * u).toFloat()
    } else ratioA.toFloat()
}

internal fun lockFitsInSlice(spec: DjBridgeSpec, sliceBFrames: Int, originB: Long, sr: Int): Boolean {
    val targetBpm = if (spec.bpmA > 20.0) spec.bpmA * outgoingRatio(spec) else spec.bpmA
    val needMs = DjTempoMatch.lockedCrossSourceMs(spec.transitionDurationMs, targetBpm, beatMatchRatio(spec)) + 500L
    val sliceEndMs = originB + ((sliceBFrames * 1000.0) / sr).roundToLong()
    return spec.entryInMs + needMs <= sliceEndMs
}

internal fun outgoingRatio(spec: DjBridgeSpec): Double =
    if (spec.bpmA > 20.0 && DjTempoMatch.isStretched(spec.outgoingTempoRatio)) {
        clampFor(spec, spec.outgoingTempoRatio)
    } else 1.0

/** El mashup del Club estira más con tempos lejanos ([DjTempoMatch.planClubMashTempo]); el resto, hasta el 8 %. */
internal fun clampFor(spec: DjBridgeSpec, ratio: Double): Double =
    if (spec.style == DjBridgeStyle.ClubMashup) DjTempoMatch.clampClubMashRatio(ratio) else DjTempoMatch.clampRatio(ratio)

internal fun threeBandWithWarmupStereo(
    slice: FloatArray,
    startFrame: Int,
    lengthFrames: Int,
    sr: Int,
    lowHz: Double,
    highHz: Double,
    scale: Float,
    // El FIR de fase lineal tiene soporte finito de 1024 muestras: 2048 basta de sobra (antes 57.600 = 1,2 s).
    warmupFrames: Int = 2048,
): Triple<FloatArray, FloatArray, FloatArray> {
    val totalInSlice = slice.size / 2
    val safeStart = startFrame.coerceAtLeast(0)
    val prePad = min(warmupFrames, safeStart)
    val availAfter = (totalInSlice - (safeStart + lengthFrames)).coerceAtLeast(0)
    val postPad = min(warmupFrames, availAfter)
    val padded = DjDsp.sliceStereo(slice, safeStart - prePad, prePad + lengthFrames + postPad)
    scaleStereoInPlace(padded, scale)
    val bands = DjDsp.linearPhaseThreeBandStereo(padded, sr, lowHz = lowHz, highHz = highHz)
    return Triple(
        DjDsp.sliceStereo(bands.low, prePad, lengthFrames),
        DjDsp.sliceStereo(bands.mid, prePad, lengthFrames),
        DjDsp.sliceStereo(bands.high, prePad, lengthFrames),
    )
}

internal fun smoothSpliceSeam(stereo: FloatArray, frameBoundary: Int, sr: Int) {
    val half = min((0.022 * sr).roundToInt(), min(frameBoundary, (stereo.size / 2) - frameBoundary))
    if (half <= 2) return
    // Alisado C1 de 22 ms justo en el punto de unión para absorber cualquier salto de fase o nivel entre preRoll/transición/postRoll.
    val jumpL = stereo[frameBoundary * 2] - stereo[(frameBoundary - 1) * 2]
    val jumpR = stereo[frameBoundary * 2 + 1] - stereo[(frameBoundary - 1) * 2 + 1]
    if (abs(jumpL) < 0.005f && abs(jumpR) < 0.005f) return
    for (k in 0 until half) {
        val w = 0.5f * (1f - smoothStep(k.toFloat() / half))
        val aIdx = (frameBoundary - 1 - k) * 2
        val bIdx = (frameBoundary + k) * 2
        stereo[aIdx] += jumpL * w
        stereo[aIdx + 1] += jumpR * w
        stereo[bIdx] -= jumpL * w
        stereo[bIdx + 1] -= jumpR * w
    }
}

internal fun scaleStereoInPlace(buf: FloatArray, scale: Float) {
    if (abs(scale - 1f) < 1e-4f) return
    for (i in buf.indices) buf[i] *= scale
}

internal fun smoothStep(x: Float): Float {
    if (x <= 0f) return 0f
    if (x >= 1f) return 1f
    return (0.5f * (1f - cos(x * PI).toFloat()))
}
