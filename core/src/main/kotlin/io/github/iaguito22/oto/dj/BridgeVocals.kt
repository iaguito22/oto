package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// Mezclas con la voz separada: la voz de A sobre B, la voz de A con eco y el mashup del Club.

/**
 * `VocalCarryover`: trucos creativos con stems IA:
 * - `CarryVocalsAOverB`: Acapella A + Beat B con bass swap de 3 bandas, hueco vocal en medios y echo throw al cierre.
 * - `EntryVocalsBOverA`: Acapella B entrando sobre el groove de A y bass swap limpio al beat de B.
 * - `VocalEchoThrowA`: corta el instrumental de A al golpe y lanza solo la última frase vocal en eco ping-pong + reverb sobre B.
 */
internal fun BridgeCross.renderVocalCarryover(): Pair<FloatArray, Long> {
    if (stemsA == null || stemsB == null) {
        return renderBeatMatch(STEMLESS_CARVE_A_DB)
    }
    val stA = alignStemsToSampleRate(stemsA, sr)
    val stB = alignStemsToSampleRate(stemsB, sr)

    if (spec.stemRole == StemTransitionRole.VocalEchoThrowA) {
        return renderStemVocalEchoThrow(stA, stB)
    }


    val (aVocDry, aInst) = stretchOutStemsSegment(stA)
    val aFrames = min(aInst.size, aVocDry.size) / 2
    val bandsA = DjDsp.linearPhaseThreeBandStereo(aInst, sr, lowHz = 160.0, highHz = 2_600.0)

    val (bFull, bVoc, bInst, rawBFrames) = prepareStretchedStemsB(stB, aFrames)
    val bFrames = minOf(bFull.size, bInst.size, bVoc.size) / 2
    val bandsB = DjDsp.linearPhaseThreeBandStereo(bInst, sr, lowHz = 160.0, highHz = 2_600.0)

    val overlay = FloatArray(aFrames * 2)
    val carryA = spec.stemRole != StemTransitionRole.EntryVocalsBOverA

    // Aire sutil + eco ping-pong sincronizado al tempo en la última frase vocal de A.
    // Una sola voz a la vez (A hasta un final de frase, luego B), como en el mashup.
    val cues = vocalCuesOf(spec, aFrames, sr, ratioA, ratioB, shiftBMs)
    val vocalSwap = if (carryA) {
        vocalHandoff(aVocDry, bVoc, aFrames, sr, beatMs, earliestP = 0.60f, nominalP = 0.80f, latestP = 0.88f,
            gapMs = (beatMs * 0.75).coerceIn(60.0, 450.0), cues = cues)
    } else {
        vocalHandoff(aVocDry, bVoc, aFrames, sr, beatMs, earliestP = 0.05f, nominalP = 0.20f, latestP = 0.34f, cues = cues)
    }
    notes?.add(handoffNote(vocalSwap, sr))
    val echoGateA = echoGate(vocalSwap, aFrames)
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
            val tail = if (p > 0.84f) fadeOut((p - 0.84f) / 0.16f) else 1f
            0.56f * tail
        }
        val delayWet = DjEffects.pingPongDelayStereo(aVocSung, sr, echoDelayMs, throwFb, throwSend, throwWetEnv)
        val revThrow = DjEffects.stereoReverb(aVocSung, sr, throwSend, FloatArray(aFrames) { i -> throwWetEnv[i] * 0.55f }, roomSize = 0.62f, damping = 0.42f)
        aVocThrow = FloatArray(aFrames * 2) { idx -> delayWet[idx] + revThrow[idx] }
    } else {
        aVocAir = FloatArray(0)
        aVocThrow = FloatArray(0)
    }

    // Blend progresivo real de los dos beats (3 bandas con bass swap limpio): con la voz de A encima, B le deja un hueco en
    // sus medios; con la de B, se lo deja A.
    val swapAt = spec.bassSwapFrac.coerceIn(0.18f, if (carryA) 0.45f else 0.42f)
    for (i in 0 until aFrames) {
        val p = i.toFloat() / max(1, aFrames - 1)
        val bassTheta = smoothStep((p - (swapAt - 0.06f)) / 0.12f) * (PI.toFloat() * 0.5f)
        val aLowG = cos(bassTheta)
        val aMidG = fadeOut((p - (if (carryA) 0.16f else 0.18f)) / 0.68f)
        val aHighG = if (carryA) fadeOut((p - 0.22f) / 0.72f) else fadeOut((p - 0.26f) / 0.70f)
        val aPocket = if (carryA) 1f else 1f - 0.22f * smoothStep((p - 0.25f) / 0.20f)
        val bPocket = if (carryA) 1f - 0.22f * (1f - smoothStep((p - 0.72f) / 0.22f)) else 1f
        val bLowG = sin(bassTheta)
        val bHiG = fadeIn(p / 0.42f)
        val bMidG = fadeIn((p - 0.06f) / 0.58f) * bPocket
        for (k in i * 2..i * 2 + 1) {
            // Las voces solo siguen el relevo: A se funde al final de su frase y B entra al empezar una suya.
            var v = bandsA.low[k] * aLowG + bandsA.mid[k] * aPocket * aMidG + bandsA.high[k] * aHighG + aVocDry[k] * vocalSwap.a[i]
            if (carryA) v += (aVocAir[k] + aVocThrow[k]) * echoGateA[i]
            if (i < bFrames) v += bandsB.low[k] * bLowG + bandsB.mid[k] * bMidG + bandsB.high[k] * bHiG + bVoc[k] * vocalSwap.b[i]
            overlay[k] = v
        }
    }
    val out = withTailB(aFrames, bFrames) { bFull[it] }
    joinOverlay(overlay, out, thresholdDb = -1.8, ratio = 1.4, edgeFadeMs = 350.0)
    return out to handoffToDryB(out, bFrames, entryBFrame + rawBFrames)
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
private fun BridgeCross.renderStemVocalEchoThrow(stA: SeparatedStems, stB: SeparatedStems): Pair<FloatArray, Long> {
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
    val instSwept = DjEffects.svfSweepStereo(rawInst, sr, hpfHz, highpass = true, resonance = 0.72f)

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
                0.78f * fadeOut((u - 0.18f) / 0.82f)
            }
        }
    }
    val echoRaw = DjEffects.pingPongDelayStereo(vocPad, sr, delayMs, fbEnv, sendEnv, wetEnv)
    val revRaw = DjEffects.stereoReverb(vocPad, sr, sendEnv, FloatArray(total) { i -> wetEnv[i] * 0.62f }, roomSize = 0.64f, damping = 0.38f)
    // Limpiar subgraves del eco para que jamás ensucie el bombo/bajo de B.
    val fxSum = FloatArray(total * 2) { idx -> echoRaw[idx] + revRaw[idx] }
    val fxClean = DjEffects.svfSweepStereo(fxSum, sr, FloatArray(total) { 240f }, highpass = true, resonance = 0.707f)

    val seamFrames = (0.022 * sr).roundToInt()
    val bStartInOut = (pickupFrames - seamFrames / 2).coerceAtLeast(0)
    val bLen = (total - bStartInOut).coerceAtLeast(1)
    val rawB = scaledSlice(sliceB, entryBFrame, bLen, gainB)
    // Relevo por capas: graves, golpes (medios y agudos que golpean, [DjDsp.percussiveStereo]) y música de A y de B.
    val layersA = if (longThrow) relayLayers(rawInst, sr) else null
    // Con la cola de B separada, sus capas salen de su instrumental y su voz espera a que se apague el eco de A
    // (ronda 48: B cantando nada más entrar sacó 3 y 3,5, «voces que chocan»).
    val tailLenB = min(bLen, tailFrames + seamFrames)
    val splitB = stB.takeIf { longThrow }
    val instB = splitB?.let { scaledSlice(it.instrumental, entryBFrame, tailLenB, gainB) }
    val vocB = splitB?.let { scaledSlice(it.vocals, entryBFrame, tailLenB, gainB) }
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
        val vocG = if (i >= pickupFrames - vocExitFade) fadeOut((i - (pickupFrames - vocExitFade)).toFloat() / vocExitFade) else 1f
        val instG = if (i >= pickupFrames - instFade) fadeOut((i - (pickupFrames - instFade)).toFloat() / instFade) else 1f
        // A se queda en su voz: la batería se va en la primera mitad, los graves hacia los tres cuartos y la música al final.
        val uA = i.toFloat() / pickupFrames
        val aDrumsG = relayFade(uA, 0.20f, 0.50f)
        val aLowG = relayFade(uA, 0.40f, 0.75f)
        val aMusicG = relayFade(uA, 0.60f, 1.00f)
        val bi = i - bStartInOut
        val inG = if (bi < seamFrames) fadeIn(bi.toFloat() / seamFrames) else 1f
        // B por capas en su tramo: graves al entrar, golpes a mitad y el resto en el último cuarto.
        val uB = bi.toFloat() / max(1, nB - seamFrames)
        val bLowG = 1f - relayFade(uB, 0f, 0.06f)
        val bDrumsG = 1f - relayFade(uB, 0.45f, 0.55f)
        // Ronda 49: «hueco» a mitad de cola (A ya sin música, B solo con graves y golpes): con la voz de B fuera,
        // su música entra antes, entre el 30 y el 60 %.
        val bMusicG = if (vocB != null) 1f - relayFade(uB, 0.30f, 0.60f) else 1f - relayFade(uB, 0.72f, 1.00f)
        val bVocG = vocBOpen?.let { o -> 1f - relayFade(uB, o, o + (0.04 * sr).toFloat() / max(1, nB - seamFrames)) }
            ?: (1f - relayFade(uB, 0.82f, 1.00f))
        for (ch in 0..1) {
            val k = i * 2 + ch
            var v = fxClean[k]
            if (i < pickupFrames) {
                v += if (layersA != null) layersA.low[k] * aLowG + layersA.drums[k] * aDrumsG + layersA.music[k] * aMusicG + rawVoc[k] * vocG
                else instSwept[k] * instG + rawVoc[k] * vocG
            }
            if (bi in 0 until bLen) {
                val b = bi * 2 + ch
                v += if (layersB != null && bi < nB) {
                    (layersB.low[b] * bLowG + layersB.drums[b] * bDrumsG + layersB.music[b] * bMusicG + (vocB?.get(b) ?: 0f) * bVocG) * inG
                } else rawB[b] * inG
            }
            out[k] = v
        }
    }
    return out to msInB(entryBFrame + bLen)
}

/** `ClubMashup`: mashup largo de estudio con voz aislada sobre el beat/bajo limpio de la otra, bass swap y echo throw. */
internal fun BridgeCross.renderClubMashup(): Pair<FloatArray, Long> {
    if (stemsA == null || stemsB == null) {
        return renderBeatMatch(STEMLESS_CARVE_A_DB)
    }
    val stA = alignStemsToSampleRate(stemsA, sr)
    val stB = alignStemsToSampleRate(stemsB, sr)
    val vocalsAOnB = spec.stemRole != StemTransitionRole.MashupVocalsBOnA
    // Pulso continuo ([DjBridgeSpec.pulseLoopFromMs]): el instrumental de A sigue en bucle hasta el pulso de B. [aInstLong]
    // es ese instrumental hasta entonces; [aInst] y [aVocDry], el cruce de siempre (mismas tramas que sin bucle).
    val pulse = pulseLoop()
    val (aVocDry, aInst, aInstLong) = if (pulse == null) {
        val (voc, inst) = stretchOutStemsSegment(stA, wsola = !vocalsAOnB)
        Triple(voc, inst, inst)
    } else {
        stretchOutStemsLooped(stA, pulse)
    }
    val aFrames = min(aInst.size, aVocDry.size) / 2
    val bandsA = DjDsp.linearPhaseThreeBandStereo(aInstLong, sr, lowHz = 160.0, highHz = 2_600.0)

    val handoffGapMs = (beatMs * 0.75).coerceIn(60.0, 450.0)
    // Bucle de la intro de B ([introLoopPlan]): las vueltas se deciden antes de preparar B, con el corte de A.
    val loopPlan = if (vocalsAOnB) {
        introLoopPlan(aVocDry, aFrames, stB, handoffGapMs)
    } else null
    // Con el pulso continuo, B sigue al tempo del cruce hasta su pulso y vuelve a 1× después (la vuelta de siempre).
    val (bFull, bVoc, bInst, rawBFrames) =
        prepareStretchedStemsB(stB, max(aFrames, pulse?.untilFrame ?: 0), loopPlan?.loop, wsola = !vocalsAOnB)
    val bFrames = minOf(bFull.size, bInst.size, bVoc.size) / 2
    // Con el bucle, el resto y los golpes de B van por separado (abajo) y sus bandas no hacen falta.
    val bandsB = if (loopPlan == null) {
        DjDsp.linearPhaseThreeBandStereo(bInst, sr, lowHz = 160.0, highHz = 2_600.0)
    } else DjDsp.ThreeBandStereo(FloatArray(0), FloatArray(0), FloatArray(0))

    val overlay = FloatArray(aFrames * 2)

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
    val cues = vocalCuesOf(spec, aFrames, sr, ratioA, ratioB, shiftBMs, loopPlan?.extraBMs ?: 0L)
    val vocalSwap = if (vocalsAOnB) {
        // Con el bucle, A corta donde se decidió al plantearlo: los golpes de B vuelven en el «1» de después.
        val at = loopPlan?.let { it.cutFrame.toFloat() / max(1, aFrames - 1) }
        // La voz de B no entra sobre la música de A (Iago, 12/12, Faint → Beggin' con el cambio tarde: «la voz de B
        // no debería entrar hasta acabar el verso de guitarra»), salvo que esperar deje un hueco largo sin voz o la
        // lleve a mitad de verso ([vocalHandoff]). Con el bucle manda su propio plan.
        val bNotBefore = if (loopPlan == null) mashLayers.aMusicGoneAt(aMusicOut) else 0
        // Con el drop de A entero, su voz acaba justo antes del cambio; con el relevo suave, en un final de frase temprano.
        val (earliest, nominal, latest) = when {
            at != null -> Triple(at, at, at)
            dropCut -> (mashLayers.bass.toFloat() / max(1, aFrames - 1)).let { Triple(it - 0.06f, it - 0.025f, it - 0.01f) }
            spec.softRelay -> Triple(DjBridgePlanner.SOFT_A_EARLIEST.toFloat(), 0.58f, DjBridgePlanner.SOFT_A_LATEST.toFloat())
            else -> Triple(0.66f, 0.82f, 0.90f)
        }
        vocalHandoff(aVocDry, bVoc, aFrames, sr, beatMs, earliestP = earliest, nominalP = nominal,
            latestP = latest, gapMs = handoffGapMs, cues = cues, bNotBefore = bNotBefore)
    } else {
        vocalHandoff(aVocDry, bVoc, aFrames, sr, beatMs, earliestP = 0.0f, nominalP = 0.03f, latestP = 0.14f, cues = cues)
    }
    notes?.add((if (vocalsAOnB) "voz A sobre B · " else "voz B sobre A · ") + handoffNote(vocalSwap, sr))
    // Con el relevo ya decidido sobre las voces tal cual, el subgrave que cada voz arrastra de su bajo vuelve a ese bajo
    // ([returnVoiceSubBass]): así se va con él en el cambio de graves. Antes de la reverb y el eco de A.
    // Las ganancias de abajo (sin el hueco del resto de B, que no toca los graves): las voces del relevo, los graves de A
    // (o su base con el pulso continuo) y los de B (con el bucle, todo su resto entra con sus golpes).
    val gainVocA = { i: Int -> if (i < aFrames) vocalSwap.a[i] else 0f }
    val gainVocB = { i: Int -> if (i < aFrames) vocalSwap.b[i] else 1f }
    val gainLowA = { i: Int -> if (i < aFrames) pulse?.gain(i) ?: mashLayers.down(i, mashLayers.bass) else 0f }
    val gainLowB = { i: Int ->
        if (i >= aFrames) 1f else mashLayers.up(i, if (loopPlan == null) mashLayers.bass else mashLayers.drumsIn)
    }
    val lowB = if (loopPlan == null) bandsB.low else bInst
    val subA = returnVoiceSubBass(aVocDry, bandsA.low, sr, gainVocA, gainLowA, lowB, gainLowB)
    val subB = returnVoiceSubBass(bVoc, lowB, sr, gainVocB, gainLowB, bandsA.low, gainLowA)
    if (subA > 0.0 || subB > 0.0) {
        notes?.add("graves de la voz al bajo: A ${(subA * 100).roundToInt()} %, B ${(subB * 100).roundToInt()} %")
    }
    val echoGateA = echoGate(vocalSwap, aFrames)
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
            val tail = if (p > 0.86f) fadeOut((p - 0.86f) / 0.14f) else 1f
            0.52f * tail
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
                if (p < reverseSwapAt) 0.40f else 0.40f * (1f - smoothStep((p - reverseSwapAt) / oneBeatFrac))
            }
            val wetB = FloatArray(bAirLen) { i ->
                val p = i.toFloat() / max(1, aFrames - 1)
                if (p < reverseSwapAt) 0.13f else 0.13f * (1f - smoothStep((p - reverseSwapAt) / oneBeatFrac))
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
        val bSings = vocalSwap.b.indexOfFirst { it > 0.02f }.let { if (it < 0) aFrames else it }
        max(mashLayers.aMusicGoneAt(aMusicOut), bSings).coerceAtMost(aFrames)
    }
    if (soft) notes?.add("relevo suave: la música de A sigue al ${(SOFT_TAIL_LEVEL * 100).roundToInt()} % hasta ${"%.1f".format(softEnd / sr.toDouble())} s")
    fun softMusicA(i: Int): Float {
        val down = smoothStep((i - (aMusicOut - mashLayers.beat)).toFloat() / (softBar + mashLayers.beat))
        val off = smoothStep((i - (softEnd - 2 * softBar)).toFloat() / (2 * softBar))
        return (1f - (1f - SOFT_TAIL_LEVEL) * down) * (1f - off)
    }
    /** Relevo suave: B asoma desde el principio (sin graves ni voz) hasta que entra su música. */
    fun softIntroB(i: Int): Float = if (soft) SOFT_TAIL_LEVEL * smoothStep(i.toFloat() / max(1, mashLayers.musicIn)) else 0f
    val drumsA = upperDrums(bandsA, sr, mashLayers.splitFrom, if (soft) aFrames else mashLayers.splitTo)
    val drumsB = if (loopPlan == null) upperDrums(bandsB, sr, mashLayers.splitFrom, mashLayers.splitTo) else UpperDrums(0, FloatArray(0))
    // Bucle: los golpes de B (todas las bandas) desde que entra su resto hasta el «1» en el que vuelven.
    val loopDrumsB = if (loopPlan != null) {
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
        val s = sin(smoothStep((i.toFloat() / leadEnd - from) / (to - from)) * PI.toFloat() * 0.5f)
        return CLUB_LEAD_LEVEL * s * s
    }
    for (i in 0 until aFrames) {
        val p = i.toFloat() / max(1, aFrames - 1)
        // Pulso continuo: la base de A (todo su instrumental) no se cambia por la de B; se va con el pulso de B.
        val bedG = pulse?.gain(i)
        val aBeatG = bedG ?: mashLayers.down(i, mashLayers.bass)
        val aDrumsG = bedG ?: mashLayers.aDrums(i)
        val aMusicG = bedG ?: if (soft) softMusicA(i) else mashLayers.aMusic(i, aMusicOut)
        val bLowG = mashLayers.up(i, mashLayers.bass)
        val softB = softIntroB(i)
        val bDrumsG = max(softB, mashLayers.up(i, mashLayers.drumsIn))
        val bMusicG = max(softB, mashLayers.up(i, mashLayers.musicIn))
        // Las voces solo siguen el relevo: A se funde al final de su frase y B entra al empezar una suya. La base de la
        // otra le deja un hueco a la que canta.
        val aVocG = vocalSwap.a[i]
        val bVocG = vocalSwap.b[i]
        val aPocket = if (vocalsAOnB) 1f else reverseAPocket(p)
        val bPocket = if (vocalsAOnB) 1f - 0.22f * (1f - smoothStep((p - 0.74f) / 0.20f)) else 1f
        // Bucle: la intro de B sin golpes bajo la voz de A y sus golpes, de golpe, en el «1» de después de la última
        // palabra de A (`resto·hG + golpes·pG` = `B·hG + golpes·(pG − hG)`).
        val hG = mashLayers.up(i, mashLayers.drumsIn)
        val pG = if (loopPlan != null) smoothStep((i - (loopPlan.drumsBack - dropRamp)).toFloat() / dropRamp) else 0f
        // Entrada larga: antes del tramo separado (golpes = 0) medios y agudos llevan cada uno su ganancia; dentro, ya
        // son la misma ([leadGain] llega a su nivel en `leadEnd`, donde empieza ese tramo).
        val gMid = max(bMusicG, leadGain(i, 0.25f, 1f))
        val gHigh = max(bMusicG, leadGain(i, 0f, 0.5f))
        val gDrums = max(bDrumsG, max(gMid, gHigh))
        for (k in i * 2..i * 2 + 1) {
            val dA = drumsA.at(k)
            var v = bandsA.low[k] * aBeatG + dA * aDrumsG + (bandsA.mid[k] + bandsA.high[k] - dA) * aPocket * aMusicG + aVocDry[k] * aVocG
            if (vocalsAOnB) v += (aVocAir[k] + aVocThrow[k]) * echoGateA[i]
            if (i < bFrames) {
                val bVoice = (if (k < bVocAir.size) bVoc[k] + bVocAir[k] else bVoc[k]) * bVocG
                val dB = drumsB.at(k)
                v += when {
                    loopPlan != null -> (bInst[k] * hG + (loopDrumsB?.at(k) ?: 0f) * (pG - hG)) * bPocket + bVoice
                    longLead && vocalsAOnB ->
                        bandsB.low[k] * bLowG + dB * gDrums + (bandsB.mid[k] * gMid + bandsB.high[k] * gHigh - dB * gMid) * bPocket + bVoice
                    longLead -> bandsB.low[k] * bLowG + dB * gDrums + bandsB.mid[k] * gMid + bandsB.high[k] * gHigh - dB * gMid + bVoice
                    else -> bandsB.low[k] * bLowG + dB * bDrumsG + (bandsB.mid[k] + bandsB.high[k] - dB) * bMusicG * bPocket + bVoice
                }
            }
            overlay[k] = v
        }
    }
    val out = withTailB(aFrames, bFrames) { bFull[it] }
    if (pulse != null) {
        // Pulso continuo tras el cruce: el bucle de A bajo B, con el mismo hueco para la voz de B que en el cruce.
        val music = if (vocalsAOnB) 1f else reverseAPocket(1f)
        for (i in aFrames until minOf(bFrames, pulse.untilFrame, bandsA.low.size / 2)) {
            val g = pulse.gain(i)
            for (k in i * 2..i * 2 + 1) out[k] += (bandsA.low[k] + (bandsA.mid[k] + bandsA.high[k]) * music) * g
        }
    }
    if (pulse == null) noteOwnRise(aFrames, aMusicOut, mashLayers.beat, ownRise, notes)
    joinOverlay(overlay, out, thresholdDb = -1.8, ratio = 1.4, edgeFadeMs = 350.0)
    // Con el bucle, B va por detrás de su reloj (quizá a media vuelta): el tramo seco sigue desde donde de verdad lo deja.
    val realEndB = loopPlan?.loop?.realFrame(entryBFrame + rawBFrames) ?: (entryBFrame + rawBFrames)
    return out to handoffToDryB(out, bFrames, realEndB)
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
