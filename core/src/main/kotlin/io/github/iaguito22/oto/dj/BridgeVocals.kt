package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

// Mezclas con la voz separada: la voz de A sobre B, la voz de A con eco y el mashup del Club.

/**
 * `VocalCarryover`: trucos creativos con stems IA:
 * - `CarryVocalsAOverB`: Acapella A + Beat B con bass swap de 3 bandas, hueco vocal en medios y echo throw al cierre.
 * - `EntryVocalsBOverA`: Acapella B entrando sobre el groove de A y bass swap limpio al beat de B.
 * - `VocalEchoThrowA`: corta el instrumental de A al golpe y lanza solo la última frase vocal en eco ping-pong + reverb sobre B.
 */
internal fun renderVocalCarryover(
    spec: DjBridgeSpec,
    sliceA: FloatArray,
    originA: Long,
    sliceB: FloatArray,
    originB: Long,
    gainA: Float,
    gainB: Float,
    sr: Int,
    stemsA: SeparatedStems?,
    stemsB: SeparatedStems?,
    notes: MutableList<String>?,
): Pair<FloatArray, Long> {
    if (stemsA == null || stemsB == null) {
        return renderBeatMatch(spec, sliceA, originA, sliceB, originB, gainA, gainB, sr, vocalCarveDepthDb = STEMLESS_CARVE_A_DB)
    }
    val stA = alignStemsToSampleRate(stemsA, sr)
    val stB = alignStemsToSampleRate(stemsB, sr)

    if (spec.stemRole == StemTransitionRole.VocalEchoThrowA) {
        return renderStemVocalEchoThrow(spec, sliceA, originA, sliceB, originB, gainA, gainB, sr, stA, stB)
    }

    val ratioA = outgoingRatio(spec)
    val ratioB = beatMatchRatio(spec)
    val targetBpm = if (spec.bpmA > 20.0) spec.bpmA * ratioA else spec.bpmA
    val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
    val rawAFrames = (((spec.cueOutEndMs - spec.cueOutStartMs) / 1000.0) * sr).roundToInt().coerceAtLeast(sr * 2)

    val (aVocDry, aInst) = stretchOutStemsSegment(sliceA, stA, startAFrame, rawAFrames, ratioA, gainA, sr)
    val aFrames = min(aInst.size, aVocDry.size) / 2
    val bandsA = DjDsp.linearPhaseThreeBandStereo(aInst, sr, lowHz = 160.0, highHz = 2_600.0)

    val shiftBMs = spec.kickShiftMs.coerceIn(-420.0, 800.0)
    val entryBFrame = (((spec.entryInMs + shiftBMs - originB).coerceAtLeast(0.0) / 1000.0) * sr).roundToInt()
    val (bFull, bVoc, bInst, rawBFrames) = prepareStretchedStemsB(sliceB, stB, entryBFrame, aFrames, ratioB, targetBpm, gainB, sr)
    val bFrames = minOf(bFull.size, bInst.size, bVoc.size) / 2
    val bandsB = DjDsp.linearPhaseThreeBandStereo(bInst, sr, lowHz = 160.0, highHz = 2_600.0)

    val total = max(aFrames, bFrames)
    val overlayFrames = min(aFrames, total)
    val overlay = FloatArray(overlayFrames * 2)
    val out = FloatArray(total * 2)
    val carryA = spec.stemRole != StemTransitionRole.EntryVocalsBOverA

    // Aire sutil + eco ping-pong sincronizado al tempo en la última frase vocal de A.
    val beatMs = if (targetBpm > 20.0) 60_000.0 / targetBpm else 500.0
    // Una sola voz a la vez (A hasta un final de frase, luego B), como en el mashup.
    val cues = vocalCuesOf(spec, overlayFrames, sr, ratioA, ratioB, shiftBMs)
    val vocalSwap = if (carryA) {
        vocalHandoff(aVocDry, bVoc, overlayFrames, sr, beatMs, earliestP = 0.60f, nominalP = 0.80f, latestP = 0.88f,
            gapMs = (beatMs * 0.75).coerceIn(60.0, 450.0), cues = cues)
    } else {
        vocalHandoff(aVocDry, bVoc, overlayFrames, sr, beatMs, earliestP = 0.05f, nominalP = 0.20f, latestP = 0.34f, cues = cues)
    }
    notes?.add(handoffNote(vocalSwap, sr))
    val echoGateA = echoGate(vocalSwap, overlayFrames)
    val echoDelayMs = (beatMs * 0.5).coerceIn(220.0, 480.0)
    val aVocAir: FloatArray
    val aVocThrow: FloatArray
    if (carryA) {
        val sendAir = FloatArray(aFrames) { 0.45f }
        val wetAir = FloatArray(aFrames) { 0.16f }
        // La reverb y el eco de A solo con lo que A canta en la mezcla ([sungVoice]); suenan hasta que se apaga su eco.
        val aVocSung = sungVoice(aVocDry, vocalSwap.a)
        aVocAir = DjEffects.stereoReverb(aVocSung, sr, sendAir, wetAir, roomSize = 0.48f, damping = 0.48f)

        val throwSend = FloatArray(aFrames) { i ->
            val p = i.toFloat() / max(1, aFrames - 1)
            when {
                p < 0.54f -> 0f
                p < 0.62f -> smoothStep((p - 0.54f) / 0.08f) * 0.85f
                p < 0.80f -> 0.85f
                p < 0.86f -> (1f - smoothStep((p - 0.80f) / 0.06f)) * 0.85f
                else -> 0f
            }
        }
        val throwFb = FloatArray(aFrames) { 0.48f }
        val throwWetEnv = FloatArray(aFrames) { i ->
            val p = i.toFloat() / max(1, aFrames - 1)
            val fadeOut = if (p > 0.84f) cos(smoothStep(((p - 0.84f) / 0.16f).coerceIn(0f, 1f)) * PI * 0.5).toFloat() else 1f
            0.56f * fadeOut
        }
        val delayWet = DjEffects.pingPongDelayStereo(aVocSung, sr, echoDelayMs, throwFb, throwSend, throwWetEnv)
        val revThrow = DjEffects.stereoReverb(aVocSung, sr, throwSend, FloatArray(aFrames) { i -> throwWetEnv[i] * 0.55f }, roomSize = 0.62f, damping = 0.42f)
        aVocThrow = FloatArray(aFrames * 2) { idx -> delayWet[idx] + revThrow[idx] }
    } else {
        aVocAir = FloatArray(0)
        aVocThrow = FloatArray(0)
    }

    for (i in 0 until total) {
        if (i < aFrames) {
            val p = i.toFloat() / max(1, aFrames - 1)
            var l: Float
            var r: Float
            if (carryA) {
                // Blend progresivo real de ambos beats (3 bandas con bass swap limpio) + voz IA de A sin chocar con B.
                val swapAt = spec.bassSwapFrac.coerceIn(0.18f, 0.45f)
                val bassTheta = smoothStep(((p - (swapAt - 0.06f)) / 0.12f).coerceIn(0f, 1f)) * (PI.toFloat() * 0.5f)
                val aLowG = cos(bassTheta)
                val aMidG = cos(smoothStep(((p - 0.16f) / 0.68f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
                val aHighG = cos(smoothStep(((p - 0.22f) / 0.72f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()

                val bLowG = sin(bassTheta)
                val bHiG = sin(smoothStep((p / 0.42f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
                val pocketDepth = 0.22f * (1f - smoothStep(((p - 0.72f) / 0.22f).coerceIn(0f, 1f)))
                val bMidG = sin(smoothStep(((p - 0.06f) / 0.58f).coerceIn(0f, 1f)) * PI * 0.5).toFloat() * (1f - pocketDepth)
                // Las voces solo siguen el relevo: A se funde al final de su frase y B entra al empezar una suya.
                val bVocG = vocalSwap.b[i]
                val aVocOn = vocalSwap.a[i]
                val echoOn = echoGateA[i]

                val i2 = i * 2
                l = bandsA.low[i2] * aLowG + bandsA.mid[i2] * aMidG + bandsA.high[i2] * aHighG +
                    aVocDry[i2] * aVocOn + (aVocAir[i2] + aVocThrow[i2]) * echoOn
                r = bandsA.low[i2 + 1] * aLowG + bandsA.mid[i2 + 1] * aMidG + bandsA.high[i2 + 1] * aHighG +
                    aVocDry[i2 + 1] * aVocOn + (aVocAir[i2 + 1] + aVocThrow[i2 + 1]) * echoOn
                if (i < bFrames) {
                    l += bandsB.low[i2] * bLowG + bandsB.mid[i2] * bMidG + bandsB.high[i2] * bHiG + bVoc[i2] * bVocG
                    r += bandsB.low[i2 + 1] * bLowG + bandsB.mid[i2 + 1] * bMidG + bandsB.high[i2 + 1] * bHiG + bVoc[i2 + 1] * bVocG
                }
            } else {
                // Blend progresivo real de los dos beats desde el inicio mientras la IA silencia voz A y abre voz B limpia.
                val swapAt = spec.bassSwapFrac.coerceIn(0.18f, 0.42f)
                val bassTheta = smoothStep(((p - (swapAt - 0.06f)) / 0.12f).coerceIn(0f, 1f)) * (PI.toFloat() * 0.5f)
                val aLowG = cos(bassTheta)
                val aPocket = 1f - 0.22f * smoothStep(((p - 0.25f) / 0.20f).coerceIn(0f, 1f))
                val aMidG = cos(smoothStep(((p - 0.18f) / 0.68f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
                val aHighG = cos(smoothStep(((p - 0.26f) / 0.70f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
                val aVocG = vocalSwap.a[i]

                val bLowG = sin(bassTheta)
                val bHiG = sin(smoothStep((p / 0.42f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
                val bMidG = sin(smoothStep(((p - 0.06f) / 0.58f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
                val bVocG = vocalSwap.b[i]

                val i2 = i * 2
                l = bandsA.low[i2] * aLowG + bandsA.mid[i2] * aPocket * aMidG + bandsA.high[i2] * aHighG + aVocDry[i2] * aVocG
                r = bandsA.low[i2 + 1] * aLowG + bandsA.mid[i2 + 1] * aPocket * aMidG + bandsA.high[i2 + 1] * aHighG + aVocDry[i2 + 1] * aVocG
                if (i < bFrames) {
                    l += bandsB.low[i2] * bLowG + bandsB.mid[i2] * bMidG + bandsB.high[i2] * bHiG + bVoc[i2] * bVocG
                    r += bandsB.low[i2 + 1] * bLowG + bandsB.mid[i2 + 1] * bMidG + bandsB.high[i2 + 1] * bHiG + bVoc[i2 + 1] * bVocG
                }
            }
            overlay[i * 2] = l
            overlay[i * 2 + 1] = r
        } else if (i < bFrames) {
            out[i * 2] = bFull[i * 2]
            out[i * 2 + 1] = bFull[i * 2 + 1]
        }
    }
    val glued = DjEffects.glueCompressStereo(overlay, sr, thresholdDb = -1.8, ratio = 1.4, edgeFadeMs = 350.0, inPlace = true)
    System.arraycopy(glued, 0, out, 0, glued.size)
    smoothSpliceSeam(out, overlayFrames, sr)
    val handoffMs = blendContinuityHandoffB(out, total, bFrames, sliceB, entryBFrame + rawBFrames, originB, gainB, spec.entryInMs, sr)
    return out to handoffMs
}

/** Capas del relevo de Club: graves (< 160 Hz), golpes de medios y agudos, y el resto. Suman la señal. */
private class RelayLayers(val low: FloatArray, val drums: FloatArray, val music: FloatArray)

private fun relayLayers(stereo: FloatArray, sr: Int): RelayLayers {
    val bands = DjDsp.linearPhaseThreeBandStereo(stereo, sr, lowHz = 160.0, highHz = 2_600.0)
    val upper = FloatArray(stereo.size) { bands.mid[it] + bands.high[it] }
    val drums = DjDsp.percussiveStereo(upper, sr)
    return RelayLayers(bands.low, drums, FloatArray(stereo.size) { upper[it] - drums[it] })
}

/** 1 antes de [from], 0 después de [to] y una bajada de igual potencia entre medias ([u] de 0 a 1). */
private fun relayFade(u: Float, from: Float, to: Float): Float = when {
    u <= from -> 1f
    u >= to -> 0f
    else -> cos(smoothStep((u - from) / (to - from)) * PI.toFloat() * 0.5f)
}

/**
 * `VocalEchoThrowA`: deja terminar íntegra la frase vocal de A, limpia el instrumental de A al golpe con un breve
 * HPF/salida y lanza SOLO la voz aislada de A en eco ping-pong + reverb atmosférica flotando sobre la entrada limpia de B.
 * Funciona incluso con saltos grandes de BPM (sin estirar ni desfasar beats).
 */
private fun renderStemVocalEchoThrow(
    spec: DjBridgeSpec,
    sliceA: FloatArray,
    originA: Long,
    sliceB: FloatArray,
    originB: Long,
    gainA: Float,
    gainB: Float,
    sr: Int,
    stA: SeparatedStems,
    stB: SeparatedStems? = null,
): Pair<FloatArray, Long> {
    val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
    // Relevo por capas de Club ([DjBridgePlanner.echoThrowSpan]), para tempos que no cuadran: A suelta su batería, luego
    // sus graves y luego su música hasta quedarse en su voz con eco; B entra por capas (graves, golpes y el resto), como
    // la entrada por capas que ganó a ciegas. Los dos ritmos no suenan a la vez. El eco corto del DJ normal no cambia.
    val longThrow = spec.cueOutEndMs - spec.cueOutStartMs > DjBridgePlanner.ECHO_THROW_LONG_PICKUP_MS
    val maxSec = if (longThrow) 6.6 else 4.2
    val pickupFrames = (((spec.cueOutEndMs - spec.cueOutStartMs) / 1000.0) * sr).roundToInt()
        .coerceIn((0.9 * sr).roundToInt(), (maxSec * sr).roundToInt())
    val beatMsA = if (spec.bpmA > 20.0) 60_000.0 / spec.bpmA else 500.0
    val beatMsB = if (spec.bpmB > 20.0) 60_000.0 / spec.bpmB else beatMsA
    val tailFrames = (((spec.transitionDurationMs - (spec.cueOutEndMs - spec.cueOutStartMs))
        .coerceIn(2_000L, (maxSec * 1000).toLong()) / 1000.0) * sr).roundToInt()
    val total = pickupFrames + tailFrames

    val rawInst = DjDsp.sliceStereo(stA.instrumental, startAFrame, pickupFrames)
    val rawVoc = DjDsp.sliceStereo(stA.vocals, startAFrame, pickupFrames)
    scaleStereoInPlace(rawInst, gainA)
    scaleStereoInPlace(rawVoc, gainA)

    // HPF sutil en el último compás del instrumental de A para despegar el bajo antes de cederle el paso a B.
    val liftLen = min(pickupFrames, ((beatMsA * 1.5).coerceIn(450.0, 950.0) / 1000.0 * sr).roundToInt())
    val liftStart = pickupFrames - liftLen
    val hpfHz = FloatArray(pickupFrames) { i ->
        if (i < liftStart) 32f
        else {
            val u = (i - liftStart).toFloat() / max(1, liftLen - 1)
            (32f * (680f / 32f).pow(u * u)).coerceIn(32f, 700f)
        }
    }
    val instSwept = DjEffects.svfSweepStereo(rawInst, sr, hpfHz, highpass = true, resonance = 0.72f, steep24Db = false)

    // Alimentar la voz aislada de A (paddeada con ceros durante tailFrames) al eco ping-pong + reverb.
    val vocPad = FloatArray(total * 2)
    System.arraycopy(rawVoc, 0, vocPad, 0, rawVoc.size)
    val seedLen = min(pickupFrames, ((beatMsA * 2.2).coerceIn(750.0, 1_800.0) / 1000.0 * sr).roundToInt())
    val seedStart = pickupFrames - seedLen
    val sendEnv = FloatArray(total) { i ->
        when {
            i < seedStart -> 0f
            i < seedStart + (0.04 * sr).roundToInt() -> smoothStep((i - seedStart).toFloat() / max(1, (0.04 * sr).roundToInt()))
            i < pickupFrames -> 1f
            else -> 0f
        }
    }
    val delayMs = (if (spec.echoDelayMs in 220.0..650.0) spec.echoDelayMs else beatMsB * 0.5).coerceIn(240.0, 560.0)
    val fbEnv = FloatArray(total) { 0.52f }
    val wetEnv = FloatArray(total) { i ->
        when {
            i < pickupFrames -> 0.14f
            else -> {
                val u = (i - pickupFrames).toFloat() / max(1, tailFrames - 1)
                0.78f * cos(smoothStep(((u - 0.18f) / 0.82f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
            }
        }
    }
    val echoRaw = DjEffects.pingPongDelayStereo(vocPad, sr, delayMs, fbEnv, sendEnv, wetEnv)
    val revRaw = DjEffects.stereoReverb(vocPad, sr, sendEnv, FloatArray(total) { i -> wetEnv[i] * 0.62f }, roomSize = 0.64f, damping = 0.38f)
    // Limpiar subgraves del eco para que jamás ensucie el bombo/bajo de B.
    val fxSum = FloatArray(total * 2) { idx -> echoRaw[idx] + revRaw[idx] }
    val fxClean = DjEffects.svfSweepStereo(fxSum, sr, FloatArray(total) { 240f }, highpass = true, resonance = 0.707f, steep24Db = false)

    val entryBFrame = (((spec.entryInMs - originB).coerceAtLeast(0L) / 1000.0) * sr).roundToInt()
    val seamFrames = (0.022 * sr).roundToInt()
    val bStartInOut = (pickupFrames - seamFrames / 2).coerceAtLeast(0)
    val bLen = (total - bStartInOut).coerceAtLeast(1)
    val rawB = DjDsp.sliceStereo(sliceB, entryBFrame, bLen)
    scaleStereoInPlace(rawB, gainB)
    // Relevo por capas: graves, golpes (medios y agudos que golpean, [DjDsp.percussiveStereo]) y música de A y de B.
    val layersA = if (longThrow) relayLayers(rawInst, sr) else null
    // Con la cola de B separada, sus capas salen de su instrumental y su voz espera a que se apague el eco de A
    // (ronda 48: B cantando nada más entrar sacó 3 y 3,5, «voces que chocan»).
    val tailLenB = min(bLen, tailFrames + seamFrames)
    val splitB = stB?.takeIf { longThrow }
    val instB = splitB?.let { DjDsp.sliceStereo(it.instrumental, entryBFrame, tailLenB).also { s -> scaleStereoInPlace(s, gainB) } }
    val vocB = splitB?.let { DjDsp.sliceStereo(it.vocals, entryBFrame, tailLenB).also { s -> scaleStereoInPlace(s, gainB) } }
    val layersB = if (longThrow) relayLayers(instB ?: rawB.copyOf(tailLenB * 2), sr) else null
    val nB = layersB?.let { it.low.size / 2 } ?: 0

    val instFade = min(pickupFrames / 3, (0.22 * sr).roundToInt()).coerceAtLeast(32)
    // Ronda 49: «voz de A brusca» en el relevo largo; su voz se va en un pulso (el eco sigue), no en 45 ms.
    val vocExitFade = if (layersA != null) min(pickupFrames / 4, (beatMsA / 1000.0 * sr).roundToInt()).coerceAtLeast(32)
    else min(pickupFrames / 6, (0.045 * sr).roundToInt()).coerceAtLeast(32)
    // Con la cola de B separada, su voz vuelve justo antes del primer verso que empiece en el último 40 % de la cola
    // (Iago, 11/12: «que la letra de B entre al principio de un verso»; ronda 49: «voz de B brusca»); si no hay, sube
    // en el último 18 %, cuando el eco de A ya casi se ha apagado.
    val vocBOpen: Float? = if (vocB != null && nB > 0) {
        val lineAt = spec.vocalLinesBMs.map { it.first }
            .map { ((it - spec.entryInMs) / 1000.0 * sr).toFloat() / max(1, nB - seamFrames) }
            .firstOrNull { it in 0.60f..1.0f }
        lineAt?.let { (it - (0.15 * sr).toFloat() / max(1, nB - seamFrames)).coerceAtLeast(0.55f) }
    } else null
    val out = FloatArray(total * 2)
    for (i in 0 until total) {
        var l = fxClean[i * 2]
        var r = fxClean[i * 2 + 1]
        if (i < pickupFrames && layersA != null) {
            // A se queda en su voz: la batería se va en la primera mitad, los graves hacia los tres cuartos y la música al final.
            val u = i.toFloat() / pickupFrames
            val drumsG = relayFade(u, 0.20f, 0.50f)
            val lowG = relayFade(u, 0.40f, 0.75f)
            val musicG = relayFade(u, 0.60f, 1.00f)
            val vocG = if (i >= pickupFrames - vocExitFade) {
                cos(smoothStep((i - (pickupFrames - vocExitFade)).toFloat() / vocExitFade) * PI * 0.5).toFloat()
            } else 1f
            for (ch in 0..1) {
                val k = i * 2 + ch
                val v = layersA.low[k] * lowG + layersA.drums[k] * drumsG + layersA.music[k] * musicG + rawVoc[k] * vocG
                if (ch == 0) l += v else r += v
            }
        } else if (i < pickupFrames) {
            val instG = if (i >= pickupFrames - instFade) {
                cos(smoothStep((i - (pickupFrames - instFade)).toFloat() / instFade) * PI * 0.5).toFloat()
            } else 1f
            val vocG = if (i >= pickupFrames - vocExitFade) {
                cos(smoothStep((i - (pickupFrames - vocExitFade)).toFloat() / vocExitFade) * PI * 0.5).toFloat()
            } else 1f
            l += instSwept[i * 2] * instG + rawVoc[i * 2] * vocG
            r += instSwept[i * 2 + 1] * instG + rawVoc[i * 2 + 1] * vocG
        }
        val bi = i - bStartInOut
        if (bi in 0 until bLen) {
            val inG = if (bi < seamFrames) sin(smoothStep(bi.toFloat() / seamFrames) * PI * 0.5).toFloat() else 1f
            if (layersB != null && bi < nB) {
                // B por capas en su tramo: graves al entrar, golpes a mitad y el resto en el último cuarto.
                val u = bi.toFloat() / max(1, nB - seamFrames)
                val lowG = 1f - relayFade(u, 0f, 0.06f)
                val drumsG = 1f - relayFade(u, 0.45f, 0.55f)
                // Ronda 49: «hueco» a mitad de cola (A ya sin música, B solo con graves y golpes): con la voz de B fuera,
                // su música entra antes, entre el 30 y el 60 %.
                val musicG = if (vocB != null) 1f - relayFade(u, 0.30f, 0.60f) else 1f - relayFade(u, 0.72f, 1.00f)
                val vocG = vocBOpen?.let { o -> 1f - relayFade(u, o, o + (0.04 * sr).toFloat() / max(1, nB - seamFrames)) }
                    ?: (1f - relayFade(u, 0.82f, 1.00f))
                for (ch in 0..1) {
                    val k = bi * 2 + ch
                    val v = (layersB.low[k] * lowG + layersB.drums[k] * drumsG + layersB.music[k] * musicG +
                        (vocB?.get(k) ?: 0f) * vocG) * inG
                    if (ch == 0) l += v else r += v
                }
            } else {
                l += rawB[bi * 2] * inG
                r += rawB[bi * 2 + 1] * inG
            }
        }
        out[i * 2] = l
        out[i * 2 + 1] = r
    }
    val handoffMs = originB + (((entryBFrame + bLen) * 1000.0) / sr).roundToLong()
    return out to handoffMs
}

/** `ClubMashup`: mashup largo de estudio con voz aislada sobre el beat/bajo limpio de la otra, bass swap y echo throw. */
internal fun renderClubMashup(
    spec: DjBridgeSpec,
    sliceA: FloatArray,
    originA: Long,
    sliceB: FloatArray,
    originB: Long,
    gainA: Float,
    gainB: Float,
    sr: Int,
    stemsA: SeparatedStems?,
    stemsB: SeparatedStems?,
    notes: MutableList<String>? = null,
): Pair<FloatArray, Long> {
    val ratioA = outgoingRatio(spec)
    val ratioB = beatMatchRatio(spec)
    val targetBpm = if (spec.bpmA > 20.0) spec.bpmA * ratioA else spec.bpmA
    val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
    val rawAFrames = (((spec.cueOutEndMs - spec.cueOutStartMs) / 1000.0) * sr).roundToInt().coerceAtLeast(sr * 2)
    if (stemsA == null || stemsB == null) {
        return renderBeatMatch(spec, sliceA, originA, sliceB, originB, gainA, gainB, sr, vocalCarveDepthDb = STEMLESS_CARVE_A_DB)
    }
    val stA = alignStemsToSampleRate(stemsA, sr)
    val stB = alignStemsToSampleRate(stemsB, sr)
    val shiftBMs = spec.kickShiftMs.coerceIn(-420.0, 800.0)
    val entryBFrame = (((spec.entryInMs + shiftBMs - originB).coerceAtLeast(0.0) / 1000.0) * sr).roundToInt()
    val vocalsAOnB = spec.stemRole != StemTransitionRole.MashupVocalsBOnA
    // Pulso continuo ([DjBridgeSpec.pulseLoopFromMs]): el instrumental de A sigue en bucle hasta el pulso de B. [aInstLong]
    // es ese instrumental hasta entonces; [aInst] y [aVocDry], el cruce de siempre (mismas tramas que sin bucle).
    val pulse = pulseLoopOf(spec, originA, originB, startAFrame, rawAFrames, entryBFrame, ratioA, ratioB, targetBpm,
        sliceA.size / 2, sliceB.size / 2, sr, notes)
    val (aVocDry, aInst, aInstLong) = if (pulse == null) {
        val (voc, inst) = stretchOutStemsSegment(sliceA, stA, startAFrame, rawAFrames, ratioA, gainA, sr, wsola = !vocalsAOnB)
        Triple(voc, inst, inst)
    } else {
        stretchOutStemsLooped(stA, startAFrame, rawAFrames, ratioA, gainA, sr, pulse)
    }
    val aFrames = min(aInst.size, aVocDry.size) / 2
    val bandsA = DjDsp.linearPhaseThreeBandStereo(aInstLong, sr, lowHz = 160.0, highHz = 2_600.0)

    val beatMs = if (targetBpm > 20.0) 60_000.0 / targetBpm else 500.0
    val handoffGapMs = (beatMs * 0.75).coerceIn(60.0, 450.0)
    // Bucle de la intro de B ([introLoopPlan]): las vueltas se deciden antes de preparar B, con el corte de A.
    val loopPlan = if (vocalsAOnB) {
        introLoopPlan(spec, aVocDry, aFrames, stB, entryBFrame, originB, ratioA, ratioB, shiftBMs, beatMs, handoffGapMs, sr, notes)
    } else null
    // Con el pulso continuo, B sigue al tempo del cruce hasta su pulso y vuelve a 1× después (la vuelta de siempre).
    val (bFull, bVoc, bInst, rawBFrames) =
        prepareStretchedStemsB(sliceB, stB, entryBFrame, max(aFrames, pulse?.untilFrame ?: 0), ratioB, targetBpm, gainB, sr, loopPlan?.loop, wsola = !vocalsAOnB)
    val bFrames = minOf(bFull.size, bInst.size, bVoc.size) / 2
    // Con el bucle, el resto y los golpes de B van por separado (abajo) y sus bandas no hacen falta.
    val bandsB = if (loopPlan == null) {
        DjDsp.linearPhaseThreeBandStereo(bInst, sr, lowHz = 160.0, highHz = 2_600.0)
    } else DjDsp.ThreeBandStereo(FloatArray(0), FloatArray(0), FloatArray(0))

    val total = max(aFrames, bFrames)
    val overlayFrames = min(aFrames, total)
    val overlay = FloatArray(overlayFrames * 2)
    val out = FloatArray(total * 2)

    val echoDelayMs = (beatMs * 0.5).coerceIn(220.0, 480.0)
    val barFrames = ((beatMs * 4.0 / 1000.0) * sr).coerceAtLeast(1.0)
    val barsInOverlay = (aFrames / barFrames).roundToInt().coerceAtLeast(2)
    val swapBar = when {
        barsInOverlay >= 6 -> 4
        barsInOverlay >= 4 -> 2
        else -> (barsInOverlay / 2).coerceAtLeast(1)
    }
    val reverseSwapAt = ((swapBar * barFrames) / max(1, aFrames - 1)).toFloat().coerceIn(0.42f, 0.72f)
    // Por capas ([Layers]): el beat de B entra entero con el cambio de graves y el resto un compás después.
    // Con el bucle, la música de A se va cuando entra la intro de B, un compás después de sus golpes; y bandsB no
    // existe: la subida propia de B se busca en su instrumental entera. Con un drop de A dentro, el planificador
    // retrasa el cambio de graves ([DjBridgePlanner.aDropSwapFrac]) hasta [LATE_SWAP_MAX_FRAC].
    val dropCut = spec.dropCut && vocalsAOnB
    val (mashLayers, ownRise) = if (dropCut) {
        Layers(sr, beatMs, (spec.bassSwapFrac * (aFrames - 1)).roundToInt(), min(aFrames, bFrames), slam = true) to 0.0
    } else layersWithDrop(
        sr, beatMs,
        ((if (vocalsAOnB) spec.bassSwapFrac.coerceIn(0.20f, LATE_SWAP_MAX_FRAC) else reverseSwapAt) * (aFrames - 1)).roundToInt(),
        min(aFrames, bFrames),
        if (loopPlan == null) bandsB.high else bInst,
    ) { if (loopPlan != null) it.drumsIn else it.musicIn }
    val aMusicOut = if (loopPlan != null) mashLayers.drumsIn else mashLayers.musicIn
    // La intro repetida de B entra apagada y se abre hasta que vuelven sus golpes (Iago, 22/12, Phoenix → good guy).
    if (loopPlan != null && loopPlan.loop.repeats > 0) openLoopFilter(bInst, mashLayers.drumsIn - mashLayers.beat, loopPlan.drumsBack, mashLayers.beat, sr)
    // Una sola voz a la vez: A canta hasta un final de frase y B no entra hasta después (con el eco de A ya apagado).
    val cues = vocalCuesOf(spec, overlayFrames, sr, ratioA, ratioB, shiftBMs, loopPlan?.extraBMs ?: 0L)
    val vocalSwap = if (vocalsAOnB) {
        // Con el bucle, A corta donde se decidió al plantearlo: los golpes de B vuelven en el «1» de después.
        val at = loopPlan?.let { it.cutFrame.toFloat() / max(1, overlayFrames - 1) }
        // La voz de B no entra sobre la música de A (Iago, 12/12, Faint → Beggin' con el cambio tarde: «la voz de B
        // no debería entrar hasta acabar el verso de guitarra»), salvo que esperar deje un hueco largo sin voz o la
        // lleve a mitad de verso ([vocalHandoff]). Con el bucle manda su propio plan.
        val bNotBefore = if (loopPlan == null) mashLayers.aMusicGoneAt(aMusicOut) else 0
        // Con el drop de A entero, su voz acaba justo antes del cambio; con el relevo suave, en un final de frase temprano.
        val (earliest, nominal, latest) = when {
            at != null -> Triple(at, at, at)
            dropCut -> (mashLayers.bass.toFloat() / max(1, overlayFrames - 1)).let { Triple(it - 0.06f, it - 0.025f, it - 0.01f) }
            spec.softRelay -> Triple(DjBridgePlanner.SOFT_A_EARLIEST.toFloat(), 0.58f, DjBridgePlanner.SOFT_A_LATEST.toFloat())
            else -> Triple(0.66f, 0.82f, 0.90f)
        }
        vocalHandoff(aVocDry, bVoc, overlayFrames, sr, beatMs, earliestP = earliest, nominalP = nominal,
            latestP = latest, gapMs = handoffGapMs, cues = cues, bNotBefore = bNotBefore)
    } else {
        vocalHandoff(aVocDry, bVoc, overlayFrames, sr, beatMs, earliestP = 0.0f, nominalP = 0.03f, latestP = 0.14f, cues = cues)
    }
    notes?.add((if (vocalsAOnB) "voz A sobre B · " else "voz B sobre A · ") + handoffNote(vocalSwap, sr))
    // Con el relevo ya decidido sobre las voces tal cual, el subgrave que cada voz arrastra de su bajo vuelve a ese bajo
    // ([returnVoiceSubBass]): así se va con él en el cambio de graves. Antes de la reverb y el eco de A.
    // Las ganancias de abajo (sin el hueco del resto de B, que no toca los graves): las voces del relevo, los graves de A
    // (o su base con el pulso continuo) y los de B (con el bucle, todo su resto entra con sus golpes).
    val gainVocA = { i: Int -> if (i < overlayFrames) vocalSwap.a[i] else 0f }
    val gainVocB = { i: Int -> if (i < overlayFrames) vocalSwap.b[i] else 1f }
    val gainLowA = { i: Int -> if (i < overlayFrames) pulse?.gain(i) ?: mashLayers.down(i, mashLayers.bass) else 0f }
    val gainLowB = { i: Int ->
        if (i >= overlayFrames) 1f else mashLayers.up(i, if (loopPlan == null) mashLayers.bass else mashLayers.drumsIn)
    }
    val lowB = if (loopPlan == null) bandsB.low else bInst
    val subA = returnVoiceSubBass(aVocDry, bandsA.low, sr, gainVocA, gainLowA, lowB, gainLowB)
    val subB = returnVoiceSubBass(bVoc, lowB, sr, gainVocB, gainLowB, bandsA.low, gainLowA)
    if (subA > 0.0 || subB > 0.0) {
        notes?.add("graves de la voz al bajo: A ${(subA * 100).roundToInt()} %, B ${(subB * 100).roundToInt()} %")
    }
    val echoGateA = echoGate(vocalSwap, overlayFrames)
    val oneBeatFrac = ((beatMs / 1000.0 * sr) / max(1, aFrames - 1)).toFloat().coerceIn(0.025f, 0.14f)
    val aVocAir: FloatArray
    val aVocThrow: FloatArray
    val bVocAir: FloatArray
    if (vocalsAOnB) {
        // La reverb y el eco de A solo con lo que A canta en la mezcla ([sungVoice]); suenan hasta que se apaga su eco.
        val aVocSung = sungVoice(aVocDry, vocalSwap.a)
        aVocAir = DjEffects.stereoReverb(aVocSung, sr, FloatArray(aFrames) { 0.42f }, FloatArray(aFrames) { 0.14f }, roomSize = 0.46f, damping = 0.48f)
        bVocAir = FloatArray(0)
        val throwSend = FloatArray(aFrames) { i ->
            val p = i.toFloat() / max(1, aFrames - 1)
            when {
                p < 0.64f -> 0f
                p < 0.70f -> smoothStep((p - 0.64f) / 0.06f) * 0.88f
                p < 0.84f -> 0.88f
                p < 0.89f -> (1f - smoothStep((p - 0.84f) / 0.05f)) * 0.88f
                else -> 0f
            }
        }
        val throwWetEnv = FloatArray(aFrames) { i ->
            val p = i.toFloat() / max(1, aFrames - 1)
            val fadeOut = if (p > 0.86f) cos(smoothStep(((p - 0.86f) / 0.14f).coerceIn(0f, 1f)) * PI * 0.5).toFloat() else 1f
            0.52f * fadeOut
        }
        val delayWet = DjEffects.pingPongDelayStereo(aVocSung, sr, echoDelayMs, FloatArray(aFrames) { 0.46f }, throwSend, throwWetEnv)
        val revThrow = DjEffects.stereoReverb(aVocSung, sr, throwSend, FloatArray(aFrames) { i -> throwWetEnv[i] * 0.50f }, roomSize = 0.60f, damping = 0.44f)
        aVocThrow = FloatArray(aFrames * 2) { idx -> delayWet[idx] + revThrow[idx] }
    } else {
        aVocAir = FloatArray(0)
        aVocThrow = FloatArray(0)
        // Aire sutil en la voz invitada de B mientras flota sobre el groove de A; se seca al caer su propio beat.
        val bAirLen = min(aFrames, bFrames)
        if (bAirLen > 64) {
            val bVocSlice = DjDsp.sliceStereo(bVoc, 0, bAirLen)
            val sendB = FloatArray(bAirLen) { i ->
                val p = i.toFloat() / max(1, aFrames - 1)
                if (p < reverseSwapAt) 0.40f else 0.40f * (1f - smoothStep(((p - reverseSwapAt) / oneBeatFrac).coerceIn(0f, 1f)))
            }
            val wetB = FloatArray(bAirLen) { i ->
                val p = i.toFloat() / max(1, aFrames - 1)
                if (p < reverseSwapAt) 0.13f else 0.13f * (1f - smoothStep(((p - reverseSwapAt) / oneBeatFrac).coerceIn(0f, 1f)))
            }
            bVocAir = DjEffects.stereoReverb(bVocSlice, sr, sendB, wetB, roomSize = 0.45f, damping = 0.46f)
        } else {
            bVocAir = FloatArray(0)
        }
    }

    // Relevo suave: la música de A baja a [SOFT_TAIL_LEVEL] con el cambio y se apaga del todo cuando B va a cantar.
    val soft = spec.softRelay && vocalsAOnB && loopPlan == null && pulse == null
    val softBar = mashLayers.beat * 4
    val softEnd = if (!soft) 0 else {
        val bSings = vocalSwap.b.indexOfFirst { it > 0.02f }.let { if (it < 0) overlayFrames else it }
        max(mashLayers.aMusicGoneAt(aMusicOut), bSings).coerceAtMost(overlayFrames)
    }
    if (soft) notes?.add("relevo suave: la música de A sigue al ${(SOFT_TAIL_LEVEL * 100).roundToInt()} % hasta ${"%.1f".format(softEnd / sr.toDouble())} s")
    fun softMusicA(i: Int): Float {
        val down = smoothStep(((i - (aMusicOut - mashLayers.beat)).toFloat() / (softBar + mashLayers.beat)).coerceIn(0f, 1f))
        val off = smoothStep(((i - (softEnd - 2 * softBar)).toFloat() / (2 * softBar)).coerceIn(0f, 1f))
        return (1f - (1f - SOFT_TAIL_LEVEL) * down) * (1f - off)
    }
    /** Relevo suave: B asoma desde el principio (sin graves ni voz) hasta que entra su música. */
    fun softIntroB(i: Int): Float = if (soft) SOFT_TAIL_LEVEL * smoothStep((i.toFloat() / max(1, mashLayers.musicIn)).coerceIn(0f, 1f)) else 0f
    val drumsA = upperDrums(bandsA, sr, mashLayers.splitFrom, if (soft) overlayFrames else mashLayers.splitTo)
    val drumsB = if (loopPlan == null) upperDrums(bandsB, sr, mashLayers.splitFrom, mashLayers.splitTo) else UpperDrums(0, FloatArray(0))
    // Bucle: los golpes de B (todas las bandas) desde que entra su resto hasta el «1» en el que vuelven.
    val loopDrumsB = if (loopPlan != null && INTRO_LOOP_DRUMS_OUT) {
        percussiveRange(bInst, sr, mashLayers.drumsIn - mashLayers.beat, loopPlan.drumsBack)
    } else null
    val dropRamp = (LOOP_DROP_RAMP_SEC * sr).roundToInt().coerceAtLeast(1)
    // Club largo (Iago, 12/12: «transiciones aún más largas, de más de 1 min»): con [CLUB_LONG_LEAD_SEC] o más de A
    // sola antes del cambio de graves, B entra antes por arriba, sin graves ni voz (los stems): sus agudos suben en la
    // primera mitad de ese tramo y sus medios desde el primer cuarto hasta el final, hasta [CLUB_LEAD_LEVEL]. Luego,
    // las capas de siempre (sus graves en el cambio y el resto entero en su compás). Con el cambio tarde por un drop de
    // A, nada de B por encima de ese drop.
    val leadEnd = mashLayers.bass - mashLayers.beat
    val longLead = loopPlan == null && spec.bassSwapFrac <= 0.42f && leadEnd >= (CLUB_LONG_LEAD_SEC * sr).roundToInt()
    if (longLead) notes?.add("B entra por arriba ${"%.0f".format(leadEnd / sr.toDouble())} s antes del cambio de graves")
    fun leadGain(i: Int, from: Float, to: Float): Float {
        if (!longLead || i >= mashLayers.musicIn) return 0f
        val s = sin(smoothStep(((i.toFloat() / leadEnd - from) / (to - from)).coerceIn(0f, 1f)) * PI.toFloat() * 0.5f)
        return CLUB_LEAD_LEVEL * s * s
    }
    for (i in 0 until total) {
        if (i < aFrames) {
            val p = i.toFloat() / max(1, aFrames - 1)
            val i2 = i * 2
            var l: Float
            var r: Float
            // Pulso continuo: la base de A (todo su instrumental) no se cambia por la de B; se va con el pulso de B.
            val bedG = pulse?.gain(i)
            val aBeatG = bedG ?: mashLayers.down(i, mashLayers.bass)
            val aDrumsG = bedG ?: mashLayers.aDrums(i)
            val aMusicG = bedG ?: if (soft) softMusicA(i) else mashLayers.aMusic(i, aMusicOut)
            val bLowG = mashLayers.up(i, mashLayers.bass)
            val softB = softIntroB(i)
            val bDrumsG = max(softB, mashLayers.up(i, mashLayers.drumsIn))
            val bMusicG = max(softB, mashLayers.up(i, mashLayers.musicIn))
            val dAL = drumsA.at(i2)
            val dAR = drumsA.at(i2 + 1)
            if (vocalsAOnB) {
                // Mashup por capas + voz IA de A sin chocar con B. El resto de B deja un hueco a la voz de A mientras canta.
                val pocket = 1f - 0.22f * (1f - smoothStep(((p - 0.74f) / 0.20f).coerceIn(0f, 1f)))
                // Las voces solo siguen el relevo: A se funde al final de su frase y B entra al empezar una suya.
                val bVocG = vocalSwap.b[i]
                val aVocOn = vocalSwap.a[i]
                val echoOn = echoGateA[i]

                l = bandsA.low[i2] * aBeatG + dAL * aDrumsG + (bandsA.mid[i2] + bandsA.high[i2] - dAL) * aMusicG +
                    aVocDry[i2] * aVocOn + (aVocAir[i2] + aVocThrow[i2]) * echoOn
                r = bandsA.low[i2 + 1] * aBeatG + dAR * aDrumsG + (bandsA.mid[i2 + 1] + bandsA.high[i2 + 1] - dAR) * aMusicG +
                    aVocDry[i2 + 1] * aVocOn + (aVocAir[i2 + 1] + aVocThrow[i2 + 1]) * echoOn
                if (i < bFrames && loopPlan != null) {
                    // Bucle: la intro de B sin golpes bajo la voz de A y sus golpes, de golpe, en el «1» de después de
                    // la última palabra de A (`resto·hG + golpes·pG` = `B·hG + golpes·(pG − hG)`).
                    val hG = mashLayers.up(i, mashLayers.drumsIn)
                    val pG = smoothStep(((i - (loopPlan.drumsBack - dropRamp)).toFloat() / dropRamp).coerceIn(0f, 1f))
                    val dL = loopDrumsB?.at(i2) ?: 0f
                    val dR = loopDrumsB?.at(i2 + 1) ?: 0f
                    l += (bInst[i2] * hG + dL * (pG - hG)) * pocket + bVoc[i2] * bVocG
                    r += (bInst[i2 + 1] * hG + dR * (pG - hG)) * pocket + bVoc[i2 + 1] * bVocG
                } else if (i < bFrames && longLead) {
                    // Antes del tramo separado (golpes = 0) medios y agudos llevan cada uno su ganancia; dentro, ya
                    // son la misma ([leadGain] llega a su nivel en `leadEnd`, donde empieza ese tramo).
                    val gMid = max(bMusicG, leadGain(i, 0.25f, 1f))
                    val gHigh = max(bMusicG, leadGain(i, 0f, 0.5f))
                    val gDrums = max(bDrumsG, max(gMid, gHigh))
                    val dBL = drumsB.at(i2)
                    val dBR = drumsB.at(i2 + 1)
                    l += bandsB.low[i2] * bLowG + dBL * gDrums + (bandsB.mid[i2] * gMid + bandsB.high[i2] * gHigh - dBL * gMid) * pocket + bVoc[i2] * bVocG
                    r += bandsB.low[i2 + 1] * bLowG + dBR * gDrums + (bandsB.mid[i2 + 1] * gMid + bandsB.high[i2 + 1] * gHigh - dBR * gMid) * pocket + bVoc[i2 + 1] * bVocG
                } else if (i < bFrames) {
                    val dBL = drumsB.at(i2)
                    val dBR = drumsB.at(i2 + 1)
                    l += bandsB.low[i2] * bLowG + dBL * bDrumsG + (bandsB.mid[i2] + bandsB.high[i2] - dBL) * bMusicG * pocket + bVoc[i2] * bVocG
                    r += bandsB.low[i2 + 1] * bLowG + dBR * bDrumsG + (bandsB.mid[i2 + 1] + bandsB.high[i2 + 1] - dBR) * bMusicG * pocket + bVoc[i2 + 1] * bVocG
                }
            } else {
                // Mashup inverso por capas alrededor de `reverseSwapAt`, con la voz de A fuera en seguida (0..3,5 %) para
                // que no choque con la de B, que flota sobre el groove de A.
                val aVocG = vocalSwap.a[i]
                val aPocket = reverseAPocket(p)
                val bVocG = vocalSwap.b[i]

                l = bandsA.low[i2] * aBeatG + dAL * aDrumsG + (bandsA.mid[i2] + bandsA.high[i2] - dAL) * aPocket * aMusicG + aVocDry[i2] * aVocG
                r = bandsA.low[i2 + 1] * aBeatG + dAR * aDrumsG + (bandsA.mid[i2 + 1] + bandsA.high[i2 + 1] - dAR) * aPocket * aMusicG + aVocDry[i2 + 1] * aVocG
                if (i < bFrames) {
                    val bAirL = if (i2 < bVocAir.size) bVocAir[i2] else 0f
                    val bAirR = if (i2 + 1 < bVocAir.size) bVocAir[i2 + 1] else 0f
                    val dBL = drumsB.at(i2)
                    val dBR = drumsB.at(i2 + 1)
                    if (longLead) {
                        val gMid = max(bMusicG, leadGain(i, 0.25f, 1f))
                        val gHigh = max(bMusicG, leadGain(i, 0f, 0.5f))
                        val gDrums = max(bDrumsG, max(gMid, gHigh))
                        l += bandsB.low[i2] * bLowG + dBL * gDrums + bandsB.mid[i2] * gMid + bandsB.high[i2] * gHigh - dBL * gMid + (bVoc[i2] + bAirL) * bVocG
                        r += bandsB.low[i2 + 1] * bLowG + dBR * gDrums + bandsB.mid[i2 + 1] * gMid + bandsB.high[i2 + 1] * gHigh - dBR * gMid + (bVoc[i2 + 1] + bAirR) * bVocG
                    } else {
                        l += bandsB.low[i2] * bLowG + dBL * bDrumsG + (bandsB.mid[i2] + bandsB.high[i2] - dBL) * bMusicG + (bVoc[i2] + bAirL) * bVocG
                        r += bandsB.low[i2 + 1] * bLowG + dBR * bDrumsG + (bandsB.mid[i2 + 1] + bandsB.high[i2 + 1] - dBR) * bMusicG + (bVoc[i2 + 1] + bAirR) * bVocG
                    }
                }
            }
            overlay[i * 2] = l
            overlay[i * 2 + 1] = r
        } else if (i < bFrames) {
            out[i * 2] = bFull[i * 2]
            out[i * 2 + 1] = bFull[i * 2 + 1]
            if (pulse != null && i < pulse.untilFrame && i * 2 + 1 < bandsA.low.size) {
                // Pulso continuo tras el cruce: el bucle de A bajo B, con el mismo hueco para la voz de B que en el cruce.
                val g = pulse.gain(i)
                val music = if (vocalsAOnB) 1f else reverseAPocket(1f)
                val i2 = i * 2
                out[i2] += (bandsA.low[i2] + (bandsA.mid[i2] + bandsA.high[i2]) * music) * g
                out[i2 + 1] += (bandsA.low[i2 + 1] + (bandsA.mid[i2 + 1] + bandsA.high[i2 + 1]) * music) * g
            }
        }
    }
    if (pulse == null) noteOwnRise(overlayFrames, aMusicOut, mashLayers.beat, ownRise, notes)
    val glued = DjEffects.glueCompressStereo(overlay, sr, thresholdDb = -1.8, ratio = 1.4, edgeFadeMs = 350.0, inPlace = true)
    System.arraycopy(glued, 0, out, 0, glued.size)
    smoothSpliceSeam(out, overlayFrames, sr)
    // Con el bucle, B va por detrás de su reloj (quizá a media vuelta): el tramo seco sigue desde donde de verdad lo deja.
    val realEndB = loopPlan?.loop?.realFrame(entryBFrame + rawBFrames) ?: (entryBFrame + rawBFrames)
    val handoffMs = blendContinuityHandoffB(out, total, bFrames, sliceB, realEndB, originB, gainB, spec.entryInMs, sr)
    return out to handoffMs
}

private const val STEMLESS_CARVE_A_DB = 7.5f

/** Relevo suave ([DjBridgeSpec.softRelay]): nivel de la música de A tras el cambio y de lo que B asoma antes. */
private const val SOFT_TAIL_LEVEL = 0.6f

/**
 * Club largo: tramo mínimo de A sola antes del cambio de graves para que B entre antes por arriba, y el nivel al que
 * llegan sus agudos y medios antes de entrar enteros (−3 dB).
 */
private const val CLUB_LONG_LEAD_SEC = 12.0

private const val CLUB_LEAD_LEVEL = 0.70f

/** Mashup con la voz de A: hasta dónde puede ir el cambio de graves cuando A trae un drop dentro (antes, 0,42). */
private const val LATE_SWAP_MAX_FRAC = 0.78f

private const val LOOP_DROP_RAMP_SEC = 0.012

/** Bucle de la intro de B: sin sus golpes mientras A canta (a ciegas el 12/12: sin golpes 5, con golpes 1, igual 1). */
private const val INTRO_LOOP_DRUMS_OUT = true
