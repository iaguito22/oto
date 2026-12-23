package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

// Mezclas con bucles: de la letra, del final de A, de la voz de A sobre B y de la intro de B.

/** 1. `lyric_loop`: repetición rítmica 1.0x fiel al pulso (sin chipmunk) + filtro progresivo + cola ping-pong sobre B. */
internal fun BridgeCross.renderLyricLoop(): Pair<FloatArray, Long> {
    val lp = spec.lyricLoop ?: return renderFilterEcho()
    val unitStart = (((lp.outLoopStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
    val beatMs = if (spec.bpmA > 20.0) 60_000.0 / spec.bpmA else 545.0
    val beatFrames = ((beatMs / 1000.0) * sr).roundToInt().coerceIn((0.30 * sr).roundToInt(), sr)
    val unitFrames = (((lp.loopDurationMs / 1000.0) * sr).roundToInt()).coerceIn((0.22 * sr).roundToInt(), sr * 2)

    // Secuencia rítmica exacta a velocidad natural 1.0x (siempre 1 compás 4/4 si hay remate de corcheas).
    val slices = ArrayList<Pair<Int, Int>>()
    val halfFrames: Int
    if (lp.doubleSpeedTail && unitFrames >= (1.45 * beatFrames).roundToInt()) {
        val tailFrames = (unitFrames / 2).coerceAtLeast((0.18 * sr).roundToInt())
        halfFrames = (unitFrames / 4).coerceAtLeast((0.14 * sr).roundToInt())
        slices += unitStart to unitFrames
        slices += (unitStart + unitFrames - tailFrames) to tailFrames
        val halfStart = unitStart + unitFrames - halfFrames
        slices += halfStart to halfFrames
        slices += halfStart to halfFrames
    } else if (lp.doubleSpeedTail) {
        halfFrames = (unitFrames / 2).coerceAtLeast((0.14 * sr).roundToInt())
        val halfStart = unitStart + unitFrames - halfFrames
        repeat(3) { slices += unitStart to unitFrames }
        repeat(2) { slices += halfStart to halfFrames }
    } else {
        halfFrames = (unitFrames / 2).coerceAtLeast((0.14 * sr).roundToInt())
        repeat(lp.repeats.coerceIn(3, 5)) { slices += unitStart to unitFrames }
    }

    val loopFrames = slices.sumOf { it.second }.coerceAtLeast(1)
    val loopBuf = FloatArray(loopFrames * 2)
    val crossFrames = minOf((0.010 * sr).roundToInt(), unitFrames / 6, halfFrames / 5).coerceAtLeast(32)
    var cursor = 0
    slices.forEachIndexed { idx, (srcStart, nominal) ->
        val block = scaledSlice(sliceA, srcStart, nominal, gainA)
        if (idx > 0) {
            val cfPre = min(crossFrames, min(srcStart, cursor))
            if (cfPre > 16) {
                val preLead = scaledSlice(sliceA, srcStart - cfPre, cfPre, gainA)
                for (k in 0 until cfPre) {
                    val u = k.toFloat() / cfPre
                    val gOut = cos(u * PI * 0.5).toFloat()
                    val gIn = sin(u * PI * 0.5).toFloat()
                    val dst = cursor - cfPre + k
                    loopBuf[dst * 2] = loopBuf[dst * 2] * gOut + preLead[k * 2] * gIn
                    loopBuf[dst * 2 + 1] = loopBuf[dst * 2 + 1] * gOut + preLead[k * 2 + 1] * gIn
                }
            } else {
                val edge = min((0.004 * sr).roundToInt(), min(nominal / 4, cursor / 4))
                for (k in 0 until edge) {
                    val u = k.toFloat() / max(1, edge)
                    val gOut = 1f - u
                    loopBuf[(cursor - edge + k) * 2] *= gOut
                    loopBuf[(cursor - edge + k) * 2 + 1] *= gOut
                    block[k * 2] *= u
                    block[k * 2 + 1] *= u
                }
            }
        }
        System.arraycopy(block, 0, loopBuf, cursor * 2, nominal * 2)
        traceA.play(cursor, srcStart, nominal)
        cursor += nominal
    }

    // Filtro progresivo 12 dB/oct (HPF 115->460 Hz y LPF suave 13.8k->8.4k Hz) con precalentamiento previo al loop.
    val warmFrames = min((0.18 * sr).roundToInt(), unitStart)
    val warmBuf = FloatArray((warmFrames + loopFrames) * 2)
    if (warmFrames > 0) {
        val preA = scaledSlice(sliceA, unitStart - warmFrames, warmFrames, gainA)
        System.arraycopy(preA, 0, warmBuf, 0, warmFrames * 2)
    }
    System.arraycopy(loopBuf, 0, warmBuf, warmFrames * 2, loopFrames * 2)
    val totalSweep = warmFrames + loopFrames
    val hpfHz = FloatArray(totalSweep) { i ->
        if (i < warmFrames) 115f else {
            val p = (i - warmFrames).toFloat() / max(1, loopFrames - 1)
            (115.0 * (460.0 / 115.0).pow(p.toDouble().pow(1.2))).toFloat()
        }
    }
    val lpfHz = FloatArray(totalSweep) { i ->
        if (i < warmFrames) 13_800f else {
            val p = (i - warmFrames).toFloat() / max(1, loopFrames - 1)
            (13_800.0 * (8_400.0 / 13_800.0).pow(p.toDouble())).toFloat()
        }
    }
    val hpWarm = DjEffects.svfSweepStereo(warmBuf, sr, hpfHz, highpass = true, resonance = 0.78f)
    val lpWarm = DjEffects.svfSweepStereo(hpWarm, sr, lpfHz, highpass = false, resonance = 0.72f)
    val loopFiltered = DjDsp.sliceStereo(lpWarm, warmFrames, loopFrames)

    // Entrada de B con la frase compartida sincronizada a tempo (`tempoMatchRatio`) y relevo suave al tramo seco final.
    val inStartFrame = (((lp.inEntryMs - originB) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
    val phraseLeadFrames = max(((lp.inPhraseEndMs - lp.inEntryMs) / 1000.0 * sr).roundToInt(), (1.1 * sr).roundToInt())
    // Tras la frase compartida B ya suena sola: vuelve a 1× en beats (ver `DjTempoMatch.returnGlideMs`).
    val tailLeadFrames = max(
        (1.6 * sr).roundToInt(),
        ((DjTempoMatch.returnGlideSourceMs(spec.bpmA, ratioB) / 1000.0) * sr).roundToInt(),
    )
    val rawNeededB = phraseLeadFrames + tailLeadFrames
    val rawB = scaledSlice(sliceB, inStartFrame, rawNeededB, gainB)
    val stretchedB = if (DjTempoMatch.isStretched(ratioB)) {
        val speed = glideSpeed(rawB.size / 2, phraseLeadFrames, tailLeadFrames, ratioB)
        traceB.play(0, inStartFrame, speed.size, speed)
        DjTimeStretch.timeStretchStereo(rawB, sr, speed)
    } else {
        rawB
    }
    val bFrames = stretchedB.size / 2

    val seamOverlap = minOf((0.012 * sr).roundToInt(), loopFrames / 10, bFrames / 10).coerceAtLeast(32)
    val bStartInOut = loopFrames - seamOverlap
    traceB.shift(bStartInOut)
    val total = max(loopFrames, bStartInOut + bFrames)
    val paddedLoop = FloatArray(total * 2)
    System.arraycopy(loopFiltered, 0, paddedLoop, 0, loopFrames * 2)

    // Semilla del último medio beat alimentando ping-pong a corchea (0.5 * beat) + reverb sutil sobre el ataque de B.
    val seedFrames = min(loopFrames, ((beatMs * 0.5).coerceIn(200.0, 500.0) / 1000.0 * sr).roundToInt())
    val seedStart = loopFrames - seedFrames
    val tailDecayFrames = max(1, min(total - loopFrames, (1.15 * sr).roundToInt()))
    val sendEcho = FloatArray(total) { i ->
        when {
            i < seedStart -> 0f
            i < loopFrames -> smoothStep((i - seedStart).toFloat() / max(1, (0.020 * sr).roundToInt()).coerceAtMost(seedFrames))
            else -> 0f
        }
    }
    val echoFb = FloatArray(total) { i ->
        if (i < loopFrames) 0.42f else {
            val u = ((i - loopFrames).toFloat() / tailDecayFrames).coerceIn(0f, 1f)
            0.42f * (1f - 0.72f * u)
        }
    }
    val echoWet = FloatArray(total) { i ->
        when {
            i < seedStart -> 0f
            i < loopFrames -> 0.34f * smoothStep((i - seedStart).toFloat() / max(1, seedFrames))
            else -> 0.34f * (1f - smoothStep((i - loopFrames).toFloat() / tailDecayFrames))
        }
    }
    val echoDelay = (beatMs * 0.5).coerceIn(180.0, 480.0)
    val echo = DjEffects.pingPongDelayStereo(paddedLoop, sr, echoDelay, echoFb, sendEcho, echoWet)

    val revSendStart = (loopFrames - min(loopFrames, beatFrames)).coerceAtLeast(0)
    val revDecayFrames = max(1, min(total - loopFrames, (0.95 * sr).roundToInt()))
    val sendRev = FloatArray(total) { i ->
        if (i in revSendStart until loopFrames) {
            smoothStep((i - revSendStart).toFloat() / max(1, loopFrames - revSendStart)) * 0.36f
        } else 0f
    }
    val wetRev = FloatArray(total) { i ->
        when {
            i < revSendStart -> 0f
            i < loopFrames -> 0.14f * smoothStep((i - revSendStart).toFloat() / max(1, loopFrames - revSendStart))
            else -> 0.14f * (1f - smoothStep((i - loopFrames).toFloat() / revDecayFrames))
        }
    }
    val rev = DjEffects.stereoReverb(paddedLoop, sr, sendRev, wetRev, roomSize = 0.42f)

    val out = FloatArray(total * 2)
    for (i in 0 until loopFrames) {
        val tailFade = if (i >= bStartInOut) {
            val u = (i - bStartInOut).toFloat() / seamOverlap
            cos(u * PI * 0.5).toFloat()
        } else 1f
        for (k in i * 2..i * 2 + 1) out[k] = loopFiltered[k] * tailFade
    }
    for (k in out.indices) out[k] += echo[k] + rev[k]
    for (i in 0 until bFrames) {
        val gIn = if (i < seamOverlap) sin((i.toFloat() / seamOverlap) * PI * 0.5).toFloat() else 1f
        val dst = bStartInOut + i
        if (dst < total) {
            for (ch in 0..1) out[dst * 2 + ch] += stretchedB[i * 2 + ch] * gIn
        }
    }
    val handoffBMs = if (DjTempoMatch.isStretched(ratioB)) {
        handoffToDryB(out, bFrames, inStartFrame + rawB.size / 2, lp.inEntryMs)
    } else {
        val bConsumedMs = ((bFrames * 1000.0) / sr).roundToLong()
        lp.inEntryMs + bConsumedMs
    }
    return out to handoffBMs
}

/** `OutroLoopMix`: repite 1 compás limpio de A (o bucle vocal IA re-cuadrado al pulso de B) mientras entra B. */
internal fun BridgeCross.renderOutroLoopMix(): Pair<FloatArray, Long> {
    if (spec.stemRole == StemTransitionRole.VocalLoopAOverB) {
        return renderVocalLoopOverB()
    }
    val durFrames = (((spec.transitionDurationMs / 1000.0) * sr).roundToInt()).coerceIn(sr * 2, sr * 20)
    val cellStartMs = spec.loopCellStartMs.takeIf { it >= 0L } ?: spec.cueOutStartMs
    val cellDurMs = spec.loopCellMs.takeIf { it > 300L } ?: (spec.cueOutEndMs - spec.cueOutStartMs).coerceAtLeast(1_400L)
    val cellStartFrame = (((cellStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
    val cellRawFrames = ((cellDurMs / 1000.0) * sr).roundToInt().coerceIn(sr / 2, sr * 5)
    val rawCell = scaledSlice(sliceA, cellStartFrame, cellRawFrames, gainA)
    val stretchedCell = if (DjTempoMatch.isStretched(ratioA)) {
        DjTimeStretch.timeStretchStereo(rawCell, sr, FloatArray(rawCell.size / 2) { ratioA.toFloat() })
    } else rawCell
    val cellFrames = (stretchedCell.size / 2).coerceAtLeast(64)
    val xfadeFrames = min(cellFrames / 6, (0.036 * sr).roundToInt().coerceAtLeast(16))
    val loopedA = FloatArray(durFrames * 2)
    for (from in 0 until durFrames step cellFrames) {
        val speed = if (DjTempoMatch.isStretched(ratioA)) FloatArray(1) { ratioA.toFloat() } else null
        traceA.play(from, cellStartFrame, rawCell.size / 2, speed)
    }
    for (i in 0 until durFrames) {
        val pos = i % cellFrames
        var l = stretchedCell[pos * 2]
        var r = stretchedCell[pos * 2 + 1]
        if (i >= cellFrames && pos < xfadeFrames) {
            val tailIdx = (cellFrames - xfadeFrames + pos).coerceIn(0, cellFrames - 1)
            val u = smoothStep(pos.toFloat() / max(1, xfadeFrames))
            val gTail = cos(u * PI * 0.5).toFloat()
            val gHead = sin(u * PI * 0.5).toFloat()
            l = stretchedCell[tailIdx * 2] * gTail + l * gHead
            r = stretchedCell[tailIdx * 2 + 1] * gTail + r * gHead
        }
        loopedA[i * 2] = l
        loopedA[i * 2 + 1] = r
    }
    // Sin doble filtrado HPF agresivo contra el crossover de 3 bandas: solo EQ de 3 bandas limpio con bass swap.
    val bandsA = DjDsp.linearPhaseThreeBandStereo(loopedA, sr, lowHz = 160.0, highHz = 2_500.0)

    val (stretchedB, rawBFrames) = prepareStretchedB(durFrames)
    val bFrames = stretchedB.size / 2
    val (lowB, midB, highB) = threeBandOfStretchedB(rawBFrames, stretchedB, 160.0, 2_500.0)

    val out = withTailB(durFrames, bFrames) { lowB[it] + midB[it] + highB[it] }
    val swapAt = spec.bassSwapFrac.coerceIn(0.12f, 0.70f)
    for (i in 0 until durFrames) {
        val p = i.toFloat() / max(1, durFrames - 1)
        val thetaBass = smoothStep((p - (swapAt - 0.04f)) / 0.08f) * (PI.toFloat() * 0.5f)
        val outG = fadeOut((p - 0.18f) / 0.80f)
        val inLowG = sin(thetaBass)
        val inMidG = fadeIn((p - 0.05f) / 0.55f)
        val inHighG = fadeIn(p / 0.42f)
        for (k in i * 2..i * 2 + 1) {
            var v = bandsA.low[k] * cos(thetaBass) + (bandsA.mid[k] + bandsA.high[k]) * outG
            if (i < bFrames) v += lowB[k] * inLowG + midB[k] * inMidG + highB[k] * inHighG
            out[k] = v
        }
    }
    return out to handoffToDryB(out, bFrames, entryBFrame + rawBFrames)
}

/**
 * `VocalLoopAOverB`: bucle vocal/gancho IA de A re-disparado exactamente al compás de B (para que no se descuadre
 * con saltos de tempo grandes) mientras B abre con barrido LPF `900 → 16500 Hz` hasta tomar el mando limpio.
 */
private fun BridgeCross.renderVocalLoopOverB(): Pair<FloatArray, Long> {
    val durFrames = (((spec.transitionDurationMs / 1000.0) * sr).roundToInt()).coerceIn(sr * 3, sr * 16)
    val cellStartMs = spec.loopCellStartMs.takeIf { it >= 0L } ?: spec.cueOutStartMs
    val cellDurMs = spec.loopCellMs.takeIf { it > 300L } ?: (spec.cueOutEndMs - spec.cueOutStartMs).coerceAtLeast(1_100L)
    val cellStartFrame = (((cellStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
    val cellRawFrames = ((cellDurMs / 1000.0) * sr).roundToInt().coerceIn(sr / 2, sr * 4)

    val vocSrcA = stemsA?.let { alignStemsToSampleRate(it, sr).vocals }
    val instSrcA = stemsA?.let { alignStemsToSampleRate(it, sr).instrumental }
    val rawCell = if (vocSrcA != null) {
        DjDsp.sliceStereo(vocSrcA, cellStartFrame, cellRawFrames)
    } else {
        val s = DjDsp.sliceStereo(sliceA, cellStartFrame, cellRawFrames)
        DjEffects.svfSweepStereo(s, sr, FloatArray(s.size / 2) { 280f }, highpass = true, resonance = 0.72f)
    }
    scaleStereoInPlace(rawCell, gainA)
    // Salida suave (~700 ms) del instrumental de A al arrancar el bucle para evitar corte seco desde el preRoll completo.
    val instTailFrames = min(durFrames / 3, (0.70 * sr).roundToInt()).coerceAtLeast(64)
    val instTailA = if (instSrcA != null) {
        scaledSlice(instSrcA, cellStartFrame, instTailFrames, gainA)
    } else {
        FloatArray(0)
    }

    // Re-cuadrar el periodo de repetición exactamente al pulso de B (2 o 4 beats de B) para que el bucle clave el ritmo.
    val beatBMs = if (spec.bpmB > 20.0) 60_000.0 / spec.bpmB else 500.0
    val targetBeats = if (cellDurMs < beatBMs * 2.8) 2.0 else 4.0
    val periodFrames = ((targetBeats * beatBMs / 1000.0) * sr).roundToInt().coerceIn(sr / 2, sr * 4)
    val rawLen = (rawCell.size / 2).coerceAtLeast(64)
    val stretchRatio = rawLen.toDouble() / periodFrames.toDouble()
    val cellOnGrid: FloatArray = if (stretchRatio in 0.84..1.18 && abs(stretchRatio - 1.0) > 0.015) {
        DjTimeStretch.timeStretchStereo(rawCell, sr, FloatArray(rawLen) { stretchRatio.toFloat() })
    } else {
        rawCell
    }
    val playLen = min(cellOnGrid.size / 2, periodFrames).coerceAtLeast(64)
    val edgeFade = min(playLen / 8, (0.032 * sr).roundToInt()).coerceAtLeast(16)
    for (from in 0 until durFrames step periodFrames) {
        traceA.play(from, cellStartFrame, min(rawLen, (periodFrames * (if (cellOnGrid === rawCell) 1.0 else stretchRatio)).roundToInt()),
            if (cellOnGrid === rawCell) null else FloatArray(1) { stretchRatio.toFloat() })
    }
    val loopedVoc = FloatArray(durFrames * 2)
    for (i in 0 until durFrames) {
        val pos = i % periodFrames
        if (pos < playLen) {
            var env = 1f
            if (pos < edgeFade) env *= smoothStep(pos.toFloat() / edgeFade)
            if (pos >= playLen - edgeFade) env *= fadeOut((pos - (playLen - edgeFade)).toFloat() / edgeFade)
            loopedVoc[i * 2] = cellOnGrid[pos * 2] * env
            loopedVoc[i * 2 + 1] = cellOnGrid[pos * 2 + 1] * env
        }
    }
    val echoDelayMs = (beatBMs * 0.5).coerceIn(200.0, 520.0)
    val sendEnv = FloatArray(durFrames) { i ->
        val p = i.toFloat() / max(1, durFrames - 1)
        if (p < 0.72f) 0.35f + 0.35f * p else (1f - smoothStep((p - 0.72f) / 0.14f)) * 0.60f
    }
    val vocEcho = DjEffects.pingPongDelayStereo(loopedVoc, sr, echoDelayMs, FloatArray(durFrames) { 0.44f }, sendEnv, FloatArray(durFrames) { 0.42f })
    val vocRev = DjEffects.stereoReverb(loopedVoc, sr, sendEnv, FloatArray(durFrames) { 0.18f }, roomSize = 0.54f, damping = 0.45f)

    val rawB = scaledSlice(sliceB, entryBFrame, durFrames, gainB)
    val openFrames = (durFrames * 0.70f).roundToInt().coerceAtLeast(64)
    val lpfHz = FloatArray(durFrames) { i ->
        if (i < openFrames) {
            val u = i.toFloat() / max(1, openFrames - 1)
            (900f * (16_500f / 900f).pow(u)).coerceIn(850f, 16_500f)
        } else 16_500f
    }
    val bSwept = DjEffects.svfSweepStereo(rawB, sr, lpfHz, highpass = false, resonance = 0.76f)
    val out = FloatArray(durFrames * 2)
    val bFadeIn = (durFrames * 0.25f).roundToInt().coerceAtLeast(64)
    for (i in 0 until durFrames) {
        val p = i.toFloat() / max(1, durFrames - 1)
        val aDryG = fadeOut((p - 0.48f) / 0.34f)
        val aFxG = 1f - smoothStep((p - 0.78f) / 0.22f)
        val bInG = if (i < bFadeIn) fadeIn(i.toFloat() / bFadeIn) else 1f
        val rawMix = if (i >= openFrames) 1f else smoothStep((i - openFrames * 0.80f) / max(1f, openFrames * 0.20f))
        val tailG = if (i < instTailA.size / 2) fadeOut(i.toFloat() / max(1, instTailFrames)) else 0f
        for (k in i * 2..i * 2 + 1) {
            val b = bSwept[k] * (1f - rawMix) + rawB[k] * rawMix
            val aInst = if (k < instTailA.size) instTailA[k] * tailG else 0f
            out[k] = aInst + loopedVoc[k] * aDryG + (vocEcho[k] + vocRev[k]) * aFxG + b * bInG
        }
    }
    return out to msInB(entryBFrame + durFrames)
}

/**
 * Bucle de la intro de B ([DjBridgeSpec.introLoopAtBMs]) en tramas de su tramo decodificado: el «1» donde empieza su
 * verso ([atFrame]), la celda que se repite justo antes ([cellFrames]) y cuántas vueltas más ([repeats]). La línea de B
 * se alarga: igual hasta [atFrame], luego la celda [repeats] veces más y el resto, [extraFrames] más tarde.
 */
internal class IntroLoop(val atFrame: Int, val cellFrames: Int, val repeats: Int) {
    val extraFrames: Int get() = cellFrames * repeats

    /** La trama real de B que suena en la trama [e] de la línea alargada. */
    fun realFrame(e: Int): Int = when {
        e < atFrame -> e
        e < atFrame + extraFrames -> atFrame - cellFrames + (e - atFrame) % cellFrames
        else -> e - extraFrames
    }

    /** Tramas que faltan para el próximo salto atrás (al acabar una vuelta de la celda), o −1 si no quedan. */
    fun framesToJump(e: Int): Int {
        val k = if (e < atFrame) 0 else (e - atFrame) / cellFrames + 1
        return if (k >= repeats) -1 else atFrame + k * cellFrames - e
    }
}

/**
 * El bucle de un cruce: [loop], el corte de la voz de A ([cutFrame]) y el «1» de B en el que vuelven sus golpes
 * ([drumsBack]), en tramas del cruce; [extraBMs], cuánto llega más tarde el verso de B.
 */
internal class IntroLoopPlan(val loop: IntroLoop, val cutFrame: Int, val drumsBack: Int, val extraBMs: Long)

/**
 * Iago, 12/12 (Payphone → How Long): «me fliparía loop de la instrumental de B del principio, y que el beat no entrara
 * mientras suena la otra letra de A». Con el corte de A (su voz sola, [vocalHandoff] como en el cruce sin bucle), sus
 * golpes vuelven en el primer «1» de B pulso y cuarto después (el eco de A se apaga y B puede abrir su verso), y la
 * celda se repite hasta que el verso de B llegue ahí o después (si el cruce acaba antes, el tramo seco sigue dentro de
 * la celda). Null (cruce de siempre) si el spec no lo pide, si la celda no cabe en lo que suena de B, si los golpes de
 * B no volverían dentro del cruce (o en su final), si con vueltas la celda tiene casi tanta voz como el verso (letra
 * desfasada; coros o restos de voz más flojos se quitan, [muteVoiceBeforeVerse]) o si A acaba antes de que la intro
 * de B tenga un compás para ella sola. Lo decidido, con el porqué, va a [notes] (`RenderedDjBridge.note`).
 */
internal fun BridgeCross.introLoopPlan(aVoc: FloatArray, aFrames: Int, stB: SeparatedStems, gapMs: Double): IntroLoopPlan? {
    if (spec.introLoopAtBMs < 0L || spec.introLoopCellMs <= 0L || aFrames <= 0) return null
    fun none(why: String): IntroLoopPlan? {
        notes?.add("sin bucle de la intro de B: $why")
        return null
    }
    fun sec(frames: Double) = "%.1f s".format(frames / sr)
    val atFrame = (((spec.introLoopAtBMs - originB) / 1000.0) * sr).roundToInt()
    val cellFrames = ((spec.introLoopCellMs / 1000.0) * sr).roundToInt()
    if (cellFrames <= 0 || atFrame - cellFrames < entryBFrame - (0.060 * sr).roundToInt()) return none("la celda empieza antes de la entrada")
    fun rms(from: Int, len: Int): Double {
        var e = 0.0
        var c = 0
        for (f in max(0, from) until min(stB.vocals.size / 2, from + len)) {
            val m = 0.5 * (stB.vocals[f * 2] + stB.vocals[f * 2 + 1])
            e += m * m
            c++
        }
        return if (c > 0) sqrt(e / c) else 0.0
    }
    val beat = beatMs / 1000.0 * sr
    val bar = beat * 4.0
    // Rejilla de B en el cruce: sin bucle, su verso empezaría en `pOut`. Su compás sale de la celda (compases enteros
    // de B), no del tempo de la mezcla: con tempos cercanos B no se estira y los dos no cuadran (What I've Done → OVER
    // MY HEAD, 12/12: 2 000 frente a 1 983,5 ms; en 4 compases, una vuelta de más y 4 s de intro sola).
    val pOut = (atFrame - entryBFrame) / ratioB
    val cellOut = cellFrames / ratioB
    val barB = cellOut / max(1, (cellOut / bar).roundToInt())
    fun gridBackOf(cut: Int) = pOut + ceil((cut + 1.25 * beat - pOut) / barB) * barB
    // Un corte que pierde por poco un «1» de B deja un compás de intro sola, sin A ni golpes (Payphone → How Long,
    // 12/12 por la tarde: «mucho silencio»): lo que esperan los golpes cuesta, un compás entero como [LOOP_WAIT_COST].
    val onlyA = vocalCuesOf(spec, aFrames, sr, ratioA, ratioB, shiftBMs)?.let { VocalCues(it.aLines, emptyList(), IntArray(0)) }
    val cut = vocalHandoff(aVoc, FloatArray(0), aFrames, sr, beatMs, earliestP = 0.66f, nominalP = 0.82f, latestP = 0.90f,
        gapMs = gapMs, cues = onlyA, cutCost = { c -> LOOP_WAIT_COST * (gridBackOf(c) - (c + 1.25 * beat)) / barB }).cutFrame
    val gridBack = gridBackOf(cut)
    val where = "A corta en ${sec(cut.toDouble())}, golpes de B en ${sec(gridBack)} de ${sec(aFrames.toDouble())}"
    // Un «1» de B que cae medio pulso o menos después del final es el final (Payphone → How Long en Club, 12/12: 10,9 s
    // de 10,9 s): sus golpes vuelven con el tramo seco.
    if (gridBack > aFrames + 0.5 * beat) return none("$where, después del cruce")
    val drumsBack = min(gridBack, aFrames.toDouble())
    // La celda sale de los «1» de la IA (en ms enteros): un pelo de más no es otra vuelta. El verso puede llegar ese pelo
    // antes que los golpes.
    val slack = LOOP_GRID_SLACK_BEATS * beat
    val repeats = if (drumsBack > pOut + slack) ceil((drumsBack - pOut - slack) / cellOut).toInt() else 0
    // Las vueltas que no quepan en el cruce no se oyen: el tramo seco sigue B dentro de la celda ([IntroLoop.realFrame])
    // y su verso llega en el «1» que toque, después de los golpes. Con vueltas, B va sin voz hasta su verso
    // ([muteVoiceBeforeVerse]); una celda con tanta voz como el verso es la letra desfasada: sin bucle.
    var voiceNote = ""
    if (repeats > 0) {
        val inCell = rms(atFrame - cellFrames, cellFrames)
        val inVerse = rms(atFrame, cellFrames)
        val pct = (inCell / (inVerse + 1e-9) * 100).roundToInt()
        if (inCell > LOOP_CELL_VOICE_MAX * inVerse + 1e-4) return none("B canta en la celda ($pct % de su verso)")
        if (inCell > 0.10 * inVerse + 1e-4) voiceNote = "; voz de B en la celda ($pct % de su verso), fuera"
    }
    val layers = Layers(sr, beatMs, (spec.bassSwapFrac.coerceIn(0.20f, 0.42f) * (aFrames - 1)).roundToInt(), aFrames)
    if (drumsBack < layers.drumsIn + bar) return none("$where, sin un compás de intro para A sola (entra en ${sec(layers.drumsIn.toDouble())})")
    notes?.add("bucle de la intro de B: $repeats vueltas de ${sec(cellOut)}, $where$voiceNote")
    return IntroLoopPlan(IntroLoop(atFrame, cellFrames, repeats), cut, drumsBack.roundToInt(), repeats * spec.introLoopCellMs)
}

/**
 * Bucle de la intro de B que evoluciona: un paso bajo que se abre de [LOOP_FILTER_FROM_HZ] a [LOOP_FILTER_TO_HZ] entre
 * [from] y [to] y en el último pulso ([beat]) deja paso al sonido seco. En el sitio; lo de después de [to] no cambia.
 */
internal fun openLoopFilter(inst: FloatArray, from: Int, to: Int, beat: Int, sr: Int) {
    val until = min(to, inst.size / 2)
    if (until <= from) return
    val hz = FloatArray(until) { i ->
        val u = ((i - from).toFloat() / (until - from)).coerceIn(0f, 1f)
        (LOOP_FILTER_FROM_HZ * (LOOP_FILTER_TO_HZ / LOOP_FILTER_FROM_HZ).pow(u.toDouble())).toFloat()
    }
    val wet = DjEffects.svfSweepStereo(inst.copyOf(until * 2), sr, hz, highpass = false, resonance = 0.8f)
    for (i in 0 until until) {
        val u = ((until - i).toFloat() / beat).coerceIn(0f, 1f)
        for (ch in 0..1) inst[i * 2 + ch] = wet[i * 2 + ch] * u + inst[i * 2 + ch] * (1f - u)
    }
}

/**
 * Bucle con vueltas: B sin voz hasta [LOOP_PICKUP_SEC] antes de su verso ([verseFrame], en tramas del tramo), donde
 * vuelve con un fundido de 20 ms. Los tres tramos a la vez (`voz + resto == B`). La intro puede traer coros o restos
 * de voz de la separación que no deben repetirse (How Long, 12/12: la mitad de la voz del verso); mientras A canta, la
 * de B ya está cerrada por el relevo, pero el final del tramo de B sigue en el bucle si el cruce acaba antes.
 */
internal fun muteVoiceBeforeVerse(mix: FloatArray, voc: FloatArray, inst: FloatArray, verseFrame: Int, sr: Int) {
    val end = verseFrame - (LOOP_PICKUP_SEC * sr).roundToInt()
    val fade = (0.020 * sr).roundToInt().coerceAtLeast(1)
    val frames = minOf(mix.size, voc.size, inst.size) / 2
    for (f in 0 until min(frames, end + fade)) {
        val g = if (f < end) 0f else smoothStep((f - end).toFloat() / fade)
        for (ch in 0..1) {
            val i = f * 2 + ch
            voc[i] *= g
            mix[i] = inst[i] + voc[i]
        }
    }
}

/**
 * [DjDsp.sliceStereo] por la línea alargada de [loop]. En cada salto atrás, un fundido de [LOOP_SEAM_SEC] que acaba
 * justo en el salto: el golpe del «1» de la celda queda entero.
 */
internal fun sliceLooped(src: FloatArray, startFrame: Int, lengthFrames: Int, loop: IntroLoop, sr: Int): FloatArray {
    val total = src.size / 2
    val len = max(0, lengthFrames)
    val xf = (LOOP_SEAM_SEC * sr).roundToInt().coerceAtLeast(1)
    val out = FloatArray(len * 2)
    for (f in 0 until len) {
        val e = startFrame + f
        val real = loop.realFrame(e)
        val toJump = loop.framesToJump(e)
        for (ch in 0..1) {
            val here = if (real in 0 until total) src[real * 2 + ch] else 0f
            out[f * 2 + ch] = if (toJump in 1..xf) {
                val u = (1f - toJump.toFloat() / xf) * PI.toFloat() * 0.5f
                val back = real - loop.cellFrames
                val there = if (back in 0 until total) src[back * 2 + ch] else 0f
                here * cos(u) + there * sin(u)
            } else here
        }
    }
    return out
}

/** Mashup con la voz de B: hueco de la música de A (sin graves ni golpes) para esa voz, según la parte [p] del cruce. */
internal fun reverseAPocket(p: Float): Float = 1f - 0.24f * smoothStep(p / 0.10f)

/**
 * Pulso continuo ([DjBridgeSpec.pulseLoopFromMs]) en tramas: la costura ([seamFrame]) y la celda ([cellStartFrame],
 * [cellFrames]) en el tramo de A; en el cruce, hasta dónde suena el bucle ([untilFrame], cuando llega el pulso de B) y
 * cuánto tarda en irse ([fadeFrames], un compás). [rawFrames]: lo que hay que leer de A desde el arranque del cruce.
 */
internal class PulseLoop(
    val seamFrame: Int,
    val cellStartFrame: Int,
    val cellFrames: Int,
    val untilFrame: Int,
    val fadeFrames: Int,
    val rawFrames: Int,
) {
    /** Ganancia de la base de A en la trama [i] del cruce: entera hasta el último compás y 0 al llegar el pulso de B. */
    fun gain(i: Int): Float {
        val from = untilFrame - fadeFrames
        if (i < from) return 1f
        if (i >= untilFrame) return 0f
        return cos(smoothStep((i - from).toFloat() / max(1, fadeFrames)) * PI.toFloat() * 0.5f)
    }
}

/**
 * El pulso continuo del plan en tramas, o null (cruce de siempre, con el porqué en [notes]) si el spec no lo pide o no
 * cabe: la celda tiene que estar en el tramo de A antes de la costura, la costura dentro del cruce y B decodificado
 * hasta su vuelta a 1× después del bucle.
 */
internal fun BridgeCross.pulseLoop(): PulseLoop? {
    if (spec.pulseLoopFromMs < 0L || spec.pulseLoopUntilBMs < 0L || spec.loopCellStartMs < 0L || spec.loopCellMs <= 0L) return null
    fun none(why: String): PulseLoop? {
        notes?.add("sin pulso continuo: $why")
        return null
    }
    if (spec.introLoopAtBMs >= 0L) return none("hay bucle de la intro de B")
    if (targetBpm <= 20.0) return none("sin tempo")
    fun frameA(ms: Long) = (((ms - originA) / 1000.0) * sr).roundToInt()
    val seam = frameA(spec.pulseLoopFromMs)
    val cellStart = frameA(spec.loopCellStartMs)
    val cellFrames = ((spec.loopCellMs / 1000.0) * sr).roundToInt()
    val seamXf = (LOOP_SEAM_SEC * sr).roundToInt().coerceAtLeast(1)
    if (cellFrames <= 0 || cellStart - seamXf < 0 || cellStart + cellFrames > min(seam, sliceA.size / 2)) return none("la celda no está en A antes de la costura")
    if (seam <= startAFrame || seam > startAFrame + rawAFrames) return none("la costura cae fuera del cruce")
    val until = ((((spec.pulseLoopUntilBMs - originB) / 1000.0) * sr - entryBFrame) / ratioB).roundToInt()
    val seamOut = (seam - startAFrame) / ratioA
    if (until - seamOut < cellFrames / ratioA * 0.9) return none("el pulso de B llega antes de una vuelta")
    val glideRawB = DjTempoMatch.renderedGlideMs(targetBpm, ratioB) / 1000.0 * sr * (ratioB + 1.0) * 0.5
    if (entryBFrame + until * ratioB + glideRawB + 0.2 * sr > sliceB.size / 2) return none("B no está decodificado hasta su pulso")
    val compas = ((240.0 / (if (targetBpm > 150.0) targetBpm / 2.0 else targetBpm)) * sr).roundToInt()
    val fade = min(compas, (until - seamOut).toInt())
    val raw = max(rawAFrames, ceil(until * ratioA).toInt() + sr / 4)
    notes?.add("pulso continuo de A: %.1f vueltas de %.1f s desde %.1f s hasta el pulso de B en %.1f s".format(
        (until - seamOut) / (cellFrames / ratioA), cellFrames / ratioA / sr, seamOut / sr, until.toDouble() / sr))
    return PulseLoop(seam, cellStart, cellFrames, until, fade, raw)
}

/**
 * Como [stretchOutStemsSegment], con el instrumental de A en bucle desde la costura de [loop] (la voz de A, la de
 * siempre, hasta el final del cruce). Las costuras se hacen antes de estirar, en tramas exactas de A, y todo se estira
 * con la misma trayectoria que el cruce sin bucle; hasta la costura, A es la misma. Devuelve la voz y el instrumental del
 * cruce (las tramas de siempre) y el instrumental largo, hasta el pulso de B.
 */
internal fun BridgeCross.stretchOutStemsLooped(stA: SeparatedStems, loop: PulseLoop): Triple<FloatArray, FloatArray, FloatArray> {
    val n = loop.rawFrames
    val inst = sliceTailLooped(stA.instrumental, startAFrame, n, loop, sr)
    val voc = scaledSlice(stA.vocals, startAFrame, rawAFrames, gainA).copyOf(n * 2)
    scaleStereoInPlace(inst, gainA)
    if (!DjTempoMatch.isStretched(ratioA)) return Triple(voc.copyOf(rawAFrames * 2), inst.copyOf(rawAFrames * 2), inst)
    val curve = outRampCurve(n, ratioA, outRampFrames(rawAFrames, OUT_RAMP_STEMS_SEC, sr))
    // La letra sigue a la voz, que no se repite.
    traceA.clear()
    traceA.play(0, startAFrame, rawAFrames, curve)
    // Las tramas del cruce, como las cuenta el estirado sin bucle (la suma de 1/velocidad de su tramo).
    var est = 0.0
    for (i in 0 until rawAFrames) est += 1.0 / curve[i].coerceIn(0.55f, 1.85f)
    val crossFrames = est.roundToInt()
    val (sVoc, sInst) = DjTimeStretch.timeStretchTwoStemsStereo(voc, inst, sr, curve)
    return Triple(sVoc.copyOf(crossFrames * 2), sInst.copyOf(crossFrames * 2), sInst)
}

/**
 * [DjDsp.sliceStereo] por la línea de A con el pulso continuo: igual hasta la costura y luego la celda una y otra vez.
 * Como en [sliceLooped], cada salto lleva un fundido de [LOOP_SEAM_SEC] que acaba justo en él: el «1» queda entero.
 */
private fun sliceTailLooped(src: FloatArray, startFrame: Int, lengthFrames: Int, loop: PulseLoop, sr: Int): FloatArray {
    val total = src.size / 2
    val len = max(0, lengthFrames)
    val xf = (LOOP_SEAM_SEC * sr).roundToInt().coerceAtLeast(1)
    fun at(f: Int, ch: Int) = if (f in 0 until total) src[f * 2 + ch] else 0f
    val out = FloatArray(len * 2)
    for (f in 0 until len) {
        val e = startFrame + f
        val real = if (e < loop.seamFrame) e else loop.cellStartFrame + (e - loop.seamFrame) % loop.cellFrames
        val nextJump = if (e < loop.seamFrame) loop.seamFrame else loop.seamFrame + ((e - loop.seamFrame) / loop.cellFrames + 1) * loop.cellFrames
        val toJump = nextJump - e
        for (ch in 0..1) {
            out[f * 2 + ch] = if (toJump in 1..xf) {
                val u = (1f - toJump.toFloat() / xf) * PI.toFloat() * 0.5f
                at(real, ch) * cos(u) + at(loop.cellStartFrame - toJump, ch) * sin(u)
            } else at(real, ch)
        }
    }
    return out
}

private const val LOOP_SEAM_SEC = 0.010

/** Bucle de la intro de B: de dónde a dónde se abre su filtro ([openLoopFilter]). */
private const val LOOP_FILTER_FROM_HZ = 450.0

private const val LOOP_FILTER_TO_HZ = 16_000.0

/** Bucle de la intro de B: la voz de B vuelve este tiempo antes de su verso (la palabra de entrada). */
private const val LOOP_PICKUP_SEC = 0.20

/** Bucle de la intro de B: más voz en la celda que esta parte de la del verso es la letra desfasada (sin bucle). */
private const val LOOP_CELL_VOICE_MAX = 0.75

/** Bucle de la intro de B: margen (en pulsos) entre la rejilla de la celda y la del tempo al contar las vueltas. */
private const val LOOP_GRID_SLACK_BEATS = 0.1

/** Bucle de la intro de B: coste de que sus golpes esperen un compás entero tras el corte de A (intro sola). */
private const val LOOP_WAIT_COST = 1.0
