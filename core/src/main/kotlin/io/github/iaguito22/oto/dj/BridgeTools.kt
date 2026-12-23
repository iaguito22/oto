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

/**
 * Lo que recibe cada tipo de mezcla: el plan, los tramos decodificados de A y B (con el ms de cada canción en el que
 * empiezan), sus ganancias y sus stems; y los tiempos que todas calculan igual, en tramas de esos tramos.
 */
internal class BridgeCross(
    val spec: DjBridgeSpec,
    val sliceA: FloatArray,
    val originA: Long,
    val sliceB: FloatArray,
    val originB: Long,
    val gainA: Float,
    val gainB: Float,
    val sr: Int,
    val stemsA: SeparatedStems? = null,
    val stemsB: SeparatedStems? = null,
    /** Lo que decide el render por su cuenta (`RenderedDjBridge.note`). */
    val notes: MutableList<String>? = null,
) {
    val ratioA: Double = outgoingRatio(spec)
    val ratioB: Double = beatMatchRatio(spec)
    val targetBpm: Double = if (spec.bpmA > 20.0) spec.bpmA * ratioA else spec.bpmA
    val beatMs: Double = if (targetBpm > 20.0) 60_000.0 / targetBpm else 500.0
    val startAFrame: Int = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
    val rawAFrames: Int = (((spec.cueOutEndMs - spec.cueOutStartMs) / 1000.0) * sr).roundToInt().coerceAtLeast(sr * 2)

    /** Corrección de fase aceptada (0 en los estilos que no la miden). */
    val shiftBMs: Double = spec.kickShiftMs.coerceIn(-420.0, 800.0)
    val entryBFrame: Int = (((spec.entryInMs + shiftBMs - originB).coerceAtLeast(0.0) / 1000.0) * sr).roundToInt()

    /** Por dónde va cada canción en el cruce si no va siempre a 1× ([RenderedDjBridge.clockA] y [RenderedDjBridge.clockB]). */
    val traceA = BridgeTrace()
    val traceB = BridgeTrace()

    /** Ms de la canción B en la trama [frame] de su tramo. */
    fun msInB(frame: Int): Long = originB + ((frame * 1000.0) / sr).roundToLong()
}

/** [DjDsp.sliceStereo] con su ganancia. */
internal fun scaledSlice(src: FloatArray, startFrame: Int, frames: Int, gain: Float): FloatArray =
    DjDsp.sliceStereo(src, startFrame, frames).also { scaleStereoInPlace(it, gain) }

/** Salida de un cruce de [aFrames] con B ya sola ([b], muestra a muestra) desde ahí hasta [bFrames]; el cruce, a cero. */
internal inline fun withTailB(aFrames: Int, bFrames: Int, b: (Int) -> Float): FloatArray {
    val out = FloatArray(max(aFrames, bFrames) * 2)
    for (k in aFrames * 2 until bFrames * 2) out[k] = b(k)
    return out
}

/** Pega el cruce ya sumado ([overlay]) al principio de [out], con compresión de pegamento y la unión alisada. */
internal fun BridgeCross.joinOverlay(
    overlay: FloatArray,
    out: FloatArray,
    thresholdDb: Double = -2.5,
    ratio: Double = 1.6,
    edgeFadeMs: Double = 320.0,
) {
    val glued = DjEffects.glueCompressStereo(overlay, sr, thresholdDb = thresholdDb, ratio = ratio, edgeFadeMs = edgeFadeMs, inPlace = true)
    System.arraycopy(glued, 0, out, 0, glued.size)
    smoothSpliceSeam(out, overlay.size / 2, sr)
}

/** Velocidad de B por trama: fija a [ratio] durante [overlap], vuelta suave a 1× en [glide] y 1× después. */
internal fun glideSpeed(frames: Int, overlap: Int, glide: Int, ratio: Double): FloatArray = FloatArray(frames) { i ->
    when {
        i < overlap -> ratio.toFloat()
        i < overlap + glide -> (ratio + (1.0 - ratio) * smoothStep((i - overlap).toFloat() / max(1, glide - 1))).toFloat()
        else -> 1.0f
    }
}

/** Tramas de B que hay que leer: las del cruce, las de la vuelta a 1× y una cola seca. */
private class SpanB(val overlap: Int, val glide: Int, val total: Int)

private fun BridgeCross.spanB(overlapOutFrames: Int, bpm: Double): SpanB {
    val overlap = (overlapOutFrames * ratioB).roundToInt().coerceAtLeast(sr / 2)
    val glideOut = ((DjTempoMatch.renderedGlideMs(bpm, ratioB) / 1000.0) * sr).roundToInt()
    val glide = (glideOut * (ratioB + 1.0) * 0.5).roundToInt().coerceAtLeast(sr / 2)
    return SpanB(overlap, glide, overlap + glide + (0.20 * sr).roundToInt())
}

/** B a tempo durante [overlapOutFrames] del cruce y de vuelta a 1×, y cuántas tramas suyas gasta. */
internal fun BridgeCross.prepareStretchedB(overlapOutFrames: Int, bpm: Double = targetBpm): Pair<FloatArray, Int> {
    val span = spanB(overlapOutFrames, bpm)
    val rawB = scaledSlice(sliceB, entryBFrame, span.total, gainB)
    val rawBFrames = rawB.size / 2
    if (!DjTempoMatch.isStretched(ratioB)) return rawB to rawBFrames
    val speed = glideSpeed(rawBFrames, span.overlap, span.glide, ratioB)
    traceB.play(0, entryBFrame, rawBFrames, speed)
    return DjTimeStretch.timeStretchStereo(rawB, sr, speed) to rawBFrames
}

/** Las tres bandas de B ya estirada. */
internal fun BridgeCross.threeBandOfStretchedB(rawBFrames: Int, stretchedB: FloatArray, lowHz: Double, highHz: Double): DjDsp.ThreeBandStereo =
    threeBandOfStretched(sliceB, entryBFrame, rawBFrames, stretchedB, gainB, sr, lowHz, highHz)

/** Las tres bandas de lo que sale de A, con la rampa suave de 1× a su ratio para empalmar sin escalón desde el tramo seco. */
internal fun BridgeCross.threeBandOfOutA(lowHz: Double, highHz: Double): DjDsp.ThreeBandStereo {
    if (!DjTempoMatch.isStretched(ratioA)) return threeBandWithWarmupStereo(sliceA, startAFrame, rawAFrames, sr, lowHz, highHz, gainA)
    val rawA = scaledSlice(sliceA, startAFrame, rawAFrames, gainA)
    val nRawA = rawA.size / 2
    val curve = outRampCurve(nRawA, ratioA, outRampFrames(nRawA, OUT_RAMP_SEC, sr))
    traceA.play(0, startAFrame, nRawA, curve)
    val stretchedA = DjTimeStretch.timeStretchStereo(rawA, sr, curve)
    return threeBandOfStretched(sliceA, startAFrame, nRawA, stretchedA, gainA, sr, lowHz, highHz)
}

/** Las tres bandas de un tramo ya estirado, con medio segundo de la canción seca a cada lado para precalentar el FIR. */
private fun threeBandOfStretched(
    slice: FloatArray,
    startFrame: Int,
    rawFrames: Int,
    stretched: FloatArray,
    gain: Float,
    sr: Int,
    lowHz: Double,
    highHz: Double,
): DjDsp.ThreeBandStereo {
    val frames = stretched.size / 2
    val prePad = min((0.50 * sr).roundToInt(), startFrame)
    val endFrame = startFrame + rawFrames
    val postPad = min((0.50 * sr).roundToInt(), (slice.size / 2 - endFrame).coerceAtLeast(0))
    val warm = FloatArray((prePad + frames + postPad) * 2)
    if (prePad > 0) System.arraycopy(scaledSlice(slice, startFrame - prePad, prePad, gain), 0, warm, 0, prePad * 2)
    System.arraycopy(stretched, 0, warm, prePad * 2, frames * 2)
    if (postPad > 0) System.arraycopy(scaledSlice(slice, endFrame, postPad, gain), 0, warm, (prePad + frames) * 2, postPad * 2)
    return DjDsp.linearPhaseThreeBandStereo(warm, sr, lowHz = lowHz, highHz = highHz).slice(prePad, frames)
}

private fun DjDsp.ThreeBandStereo.slice(startFrame: Int, frames: Int) = DjDsp.ThreeBandStereo(
    DjDsp.sliceStereo(low, startFrame, frames),
    DjDsp.sliceStereo(mid, startFrame, frames),
    DjDsp.sliceStereo(high, startFrame, frames),
)

internal data class StretchedStemsB(
    val mix: FloatArray,
    val vocals: FloatArray,
    val instrumental: FloatArray,
    val rawFrames: Int,
)

/** Estira los stems de A a la vez. [wsola]: con el método antiguo ([DjTimeStretch.wsolaStemsStereo]). */
internal fun BridgeCross.stretchOutStemsSegment(
    stA: SeparatedStems,
    rampSec: Double = OUT_RAMP_STEMS_SEC,
    wsola: Boolean = false,
): Pair<FloatArray, FloatArray> {
    val rawVoc = scaledSlice(stA.vocals, startAFrame, rawAFrames, gainA)
    val rawInst = scaledSlice(stA.instrumental, startAFrame, rawAFrames, gainA)
    if (!DjTempoMatch.isStretched(ratioA)) return rawVoc to rawInst
    val n = rawVoc.size / 2
    val curve = outRampCurve(n, ratioA, outRampFrames(n, rampSec, sr))
    traceA.clear()
    traceA.play(0, startAFrame, n, curve)
    if (!wsola) return DjTimeStretch.timeStretchTwoStemsStereo(rawVoc, rawInst, sr, curve)
    val rawMix = scaledSlice(sliceA, startAFrame, rawAFrames, gainA)
    val (_, voc, inst) = DjTimeStretch.wsolaStemsStereo(rawMix, rawVoc, rawInst, sr, curve)
    return voc to inst
}

/** Estira B y sus stems a la vez para garantizar `bVoc + bInst == bFull` sin cortes al relevar. [wsola]: como en A. */
internal fun BridgeCross.prepareStretchedStemsB(
    stB: SeparatedStems,
    overlapOutFrames: Int,
    loop: IntroLoop? = null,
    wsola: Boolean = false,
): StretchedStemsB {
    val span = spanB(overlapOutFrames, targetBpm)
    // Con el bucle de la intro, los tres con la misma línea alargada (así sigue `voz + resto == B`).
    fun cut(src: FloatArray) =
        if (loop == null) DjDsp.sliceStereo(src, entryBFrame, span.total) else sliceLooped(src, entryBFrame, span.total, loop, sr)
    val rawMix = cut(sliceB)
    val rawVoc = cut(stB.vocals)
    val rawInst = cut(stB.instrumental)
    if (loop != null && loop.repeats > 0) muteVoiceBeforeVerse(rawMix, rawVoc, rawInst, loop.atFrame + loop.extraFrames - entryBFrame, sr)
    scaleStereoInPlace(rawMix, gainB)
    scaleStereoInPlace(rawVoc, gainB)
    scaleStereoInPlace(rawInst, gainB)
    val rawFrames = rawMix.size / 2
    val stretchedB = DjTempoMatch.isStretched(ratioB)
    val speedB = if (stretchedB) glideSpeed(rawFrames, span.overlap, span.glide, ratioB) else null
    if (stretchedB || loop != null) traceB.play(0, entryBFrame, rawFrames, speedB, loop?.let { it::realFrame })
    if (speedB == null) return StretchedStemsB(rawMix, rawVoc, rawInst, rawFrames)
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
): DjDsp.ThreeBandStereo {
    val totalInSlice = slice.size / 2
    val safeStart = startFrame.coerceAtLeast(0)
    val prePad = min(warmupFrames, safeStart)
    val availAfter = (totalInSlice - (safeStart + lengthFrames)).coerceAtLeast(0)
    val postPad = min(warmupFrames, availAfter)
    val padded = scaledSlice(slice, safeStart - prePad, prePad + lengthFrames + postPad, scale)
    return DjDsp.linearPhaseThreeBandStereo(padded, sr, lowHz = lowHz, highHz = highHz).slice(prePad, lengthFrames)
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

/** Bajada de igual potencia: 1 en 0 (o antes) y 0 en 1 (o después). */
internal fun fadeOut(u: Float): Float = cos(smoothStep(u) * PI * 0.5).toFloat()

/** Subida de igual potencia: 0 en 0 (o antes) y 1 en 1 (o después). */
internal fun fadeIn(u: Float): Float = sin(smoothStep(u) * PI * 0.5).toFloat()
