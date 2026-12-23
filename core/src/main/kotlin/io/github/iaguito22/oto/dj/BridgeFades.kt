package io.github.iaguito22.oto.dj

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

// Mezclas en las que A se va sola o se funde: enlace al final, corte de energía, filtro con eco, fundidos y freno.

internal fun BridgeCross.renderOutroTail(): Pair<FloatArray, Long> {
    fun frames(ms: Long) = (ms * sr / 1_000.0).roundToInt()
    val aStart = frames(spec.cueOutStartMs - originA)
    val aFrames = frames(spec.cueOutEndMs - spec.cueOutStartMs)
    val plannedOffsetMs = spec.outroIncomingOffsetMs ?: (spec.cueOutEndMs - spec.cueOutStartMs)
    val plannedOffset = frames(plannedOffsetMs)
    val bMs = spec.transitionDurationMs - plannedOffsetMs
    val plannedBFrames = frames(bMs)
    val plannedBStart = frames(spec.entryInMs - originB)
    // Codecs may end slightly before the declared duration or timestamp the first packet a few ms after zero.
    // Keep that short padding in the bridge clock, and reject windows with missing music.
    val codecPadding = frames(45)
    require(aStart >= 0 && aFrames > 0 && aStart + aFrames <= sliceA.size / 2 + codecPadding)
    require(plannedOffset in 1..aFrames && plannedBStart >= -codecPadding && plannedBFrames > 0 && plannedBStart + plannedBFrames <= sliceB.size / 2)
    val dryA = DjDsp.sliceStereo(sliceA, aStart, aFrames)
    // Sin aire muerto (12/12, QUE PRETENDES → WACHA: A acababa apagándose y B entraba en el silencio de antes de su
    // golpe, ~1 s casi mudo; Iago ya llamó «feo y brusco» al corte con ~1 s de aire muerto). Si entre lo último que
    // suena de A y lo primero de B hay más de [OUTRO_MAX_GAP_MS], B entra antes, sobre la cola callada de A, y si
    // eso no basta se salta su propio silencio del principio. A suena entera igual; B acaba más adelante.
    // «Suena» se mide frente a la música de cada canción, no en absoluto: en WACHA la cola de A y lo de antes del
    // golpe de B quedaban a −38 dBFS, por encima de un umbral fijo de −40, y B solo entraba 160 ms antes.
    val block = frames(20).coerceAtLeast(1)
    fun power(x: FloatArray, from: Int, count: Int, gain: Float): Double {
        var sum = 0.0
        for (k in from until from + count) {
            val l = x[k * 2] * gain
            val r = x[k * 2 + 1] * gain
            sum += (l * l + r * r) / 2.0
        }
        return if (count > 0) sum / count else 0.0
    }
    val belowMusic = 10.0.pow(-OUTRO_QUIET_BELOW_MUSIC_DB / 10.0)
    val refAFrom = max(0, aStart - frames(OUTRO_REFERENCE_MS))
    val audibleA = max(
        OUTRO_AUDIBLE_FLOOR_POWER,
        belowMusic * if (aStart - refAFrom >= block) power(sliceA, refAFrom, aStart - refAFrom, gainA) else power(dryA, 0, aFrames, gainA),
    )
    val bFrom = max(0, plannedBStart)
    val audibleB = max(
        OUTRO_AUDIBLE_FLOOR_POWER,
        belowMusic * power(sliceB, bFrom, min(frames(OUTRO_REFERENCE_MS), sliceB.size / 2 - bFrom), gainB),
    )
    val aLast = generateSequence(aFrames - block) { it - block }.takeWhile { it >= 0 }
        .firstOrNull { power(dryA, it, block, gainA) > audibleA }?.let { it + block } ?: 0
    val searchB = min(frames(2_000), sliceB.size / 2 - bFrom - block)
    val bOn = generateSequence(0) { it + block }.takeWhile { it <= searchB }
        .firstOrNull { power(sliceB, bFrom + it, block, gainB) > audibleB }
    val excess = bOn?.let { plannedOffset + it - aLast - frames(OUTRO_MAX_GAP_MS) } ?: 0
    val earlier = excess.coerceIn(0, plannedOffset - 1)
    val roomB = sliceB.size / 2 - (plannedBStart + plannedBFrames)
    val skipB = (excess - earlier).coerceIn(0, max(0, (bOn ?: 0) - frames(30)))
        .coerceAtMost(max(0, roomB - earlier))
    val earlierFit = earlier.coerceAtMost(max(0, roomB - skipB))
    val incomingOffset = plannedOffset - earlierFit
    val bStart = plannedBStart + skipB
    val bFrames = plannedBFrames + earlierFit
    if (earlierFit + skipB > 0) {
        notes?.add(
            "enlace sin aire muerto: B entra ${(earlierFit * 1000L / sr)} ms antes" +
                (if (skipB > 0) " y se salta ${(skipB * 1000L / sr)} ms de silencio" else ""),
        )
    }
    val dryB = DjDsp.sliceStereo(sliceB, bStart, bFrames)
    val mixed = FloatArray(max(aFrames, incomingOffset + bFrames) * 2)

    // A stays at its playback gain up to its natural end. A quiet filtered tap gives it a tail over the intact B.
    val edge = frames(12).coerceAtLeast(1)
    val delay = min(frames(290), incomingOffset).coerceAtLeast(1)
    val echoFrames = min(bFrames, frames(1_250L))
    for (channel in 0..1) {
        var low = 0f
        for (i in 0 until aFrames) {
            val exit = ((aFrames - i - 1).toFloat() / edge).coerceAtMost(1f)
            mixed[i * 2 + channel] = dryA[i * 2 + channel] * gainA * smoothStep(exit)
        }
        for (i in 0 until echoFrames) {
            val tapFrame = i % delay
            low += (dryA[(incomingOffset - delay + tapFrame) * 2 + channel] - low) * 0.06f
            val tapFalloff = 0.20f / (1 shl (i / delay).coerceAtMost(8))
            val tapEdge = min(tapFrame, delay - 1 - tapFrame)
            val echo = low * gainA * tapFalloff * smoothStep((tapEdge.toFloat() / edge).coerceAtMost(1f)) *
                (1f - smoothStep(i.toFloat() / echoFrames))
            mixed[(incomingOffset + i) * 2 + channel] += echo
        }
        for (i in 0 until bFrames) {
            val sinceFirstSample = i + min(bStart, 0)
            val enter = smoothStep(sinceFirstSample.toFloat() / edge)
            mixed[(incomingOffset + i) * 2 + channel] += dryB[i * 2 + channel] * gainB * enter
        }
    }
    return mixed to (spec.entryInMs + bMs + ((earlierFit + skipB) * 1000.0 / sr).roundToLong())
}

internal fun BridgeCross.renderEnergyDropCut(): Pair<FloatArray, Long> {
    val pickupFrames = ((spec.pickupMs.coerceAtLeast(250L) / 1000.0) * sr).roundToInt()
    val silenceFrames = ((spec.silenceMs.coerceIn(160L, 3_200L) / 1000.0) * sr).roundToInt()
    val dropLeadFrames = (0.75 * sr).roundToInt()
    val beatMs = if (spec.bpmA > 20.0) 60_000.0 / spec.bpmA else 500.0
    fun ms(v: Double) = ((v / 1000.0) * sr).roundToInt()

    val cutFrame = pickupFrames
    val dropFrame = pickupFrames + silenceFrames
    val totalFrames = dropFrame + dropLeadFrames

    val rawA = scaledSlice(sliceA, startAFrame, pickupFrames, gainA)

    val out = FloatArray(totalFrames * 2)
    // A baja en su último pulso (cos² de ~0,75 pulsos, nunca menos de 300 ms): no es un cuchillo ni se apaga en 200 ms.
    // Si su última palabra acaba tarde, el plan la acorta (`exitFadeMs`) para no bajar encima de ella.
    val exitFade = min(pickupFrames, ms(DjBridgeRenderer.exitFadeMs(spec).toDouble())).coerceAtLeast(64)
    for (i in 0 until pickupFrames) {
        val env = if (i >= pickupFrames - exitFade) {
            val u = smoothStep((i - (pickupFrames - exitFade)).toFloat() / exitFade)
            cos(u * PI * 0.5).toFloat()
        } else 1f
        for (k in i * 2..i * 2 + 1) out[k] = rawA[k] * env
    }

    // Cola de A: el último pulso (sin apagar) entra a un eco ping-pong a tempo y a la reverb, y sigue sonando cuando A ya
    // no está. Solo se le quita el filo del final (60 ms) para que el eco no repita un corte.
    val seedFrames = min(pickupFrames, ms(beatMs.coerceIn(300.0, 950.0)))
    // Con la última palabra de A dentro del arranque, el eco se alimenta de ella (hasta su cola, [WORD_ECHO_RING_MS])
    // y no del último pulso, que puede ser el compás vacío de después (EoO → NUEVAYoL, 12/12: «dejar sonar el eo y
    // darle eco»). A sigue sonando en seco hasta el corte, como siempre.
    val wordEnd = if (spec.lastWordAMs > spec.cueOutStartMs && spec.lastWordAMs < spec.cueOutEndMs) {
        ms((spec.lastWordAMs - spec.cueOutStartMs).toDouble() + WORD_ECHO_RING_MS).coerceAtMost(cutFrame)
    } else cutFrame
    val seedEnd = max(seedFrames, wordEnd)
    val seedStart = seedEnd - seedFrames
    val tailOverlap = min(ms(220.0), dropLeadFrames)
    val fxLen = min(totalFrames, dropFrame + tailOverlap)
    val fxIn = FloatArray(fxLen * 2)
    val seedAttack = min(seedFrames / 3, ms(12.0)).coerceAtLeast(1)
    val seedRelease = min(seedFrames / 2, ms(60.0)).coerceAtLeast(1)
    for (i in seedStart until seedEnd) {
        val k = i - seedStart
        val w = if (k < seedAttack) smoothStep(k.toFloat() / seedAttack) else 1f
        val tail = if (i >= seedEnd - seedRelease) cos((i - (seedEnd - seedRelease)).toFloat() / seedRelease * PI * 0.5).toFloat() else 1f
        fxIn[i * 2] = rawA[i * 2] * w * tail
        fxIn[i * 2 + 1] = rawA[i * 2 + 1] * w * tail
    }
    // El primer eco tiene que llegar mientras A aún baja (no justo al cortar): si el retardo es mayor que medio pulso de
    // cola, se parte por la mitad (el corte de Iago al AL CALLAO' usa eco de medio pulso).
    val seedMs = seedFrames * 1000.0 / sr
    var echoDelayMs = spec.echoDelayMs.coerceIn(220.0, 960.0)
    while (echoDelayMs > seedMs * 0.55 && echoDelayMs / 2.0 >= 180.0) echoDelayMs /= 2.0
    val sendEnv = FloatArray(fxLen) { i ->
        when {
            i < seedStart -> 0f
            i < seedStart + seedAttack -> smoothStep((i - seedStart).toFloat() / seedAttack)
            i < seedEnd -> 1f
            else -> 0f
        }
    }
    val fbEnv = FloatArray(fxLen) { 0.56f }
    val wetOne = FloatArray(fxLen) { 1.0f }
    val echoWet = DjEffects.pingPongDelayStereo(fxIn, sr, echoDelayMs, fbEnv, sendEnv, wetOne)
    val revWet = DjEffects.stereoReverb(fxIn, sr, sendEnv, wetOne, roomSize = spec.reverbRoom.coerceIn(0.40f, 0.56f))

    val riserWanted = min(max(ms(beatMs * 1.5), (silenceFrames * 0.6).roundToInt()).coerceIn(ms(450.0), ms(1_800.0)), (silenceFrames * 0.9).roundToInt())
    val riserFrames = min(riserWanted, entryBFrame)
    val hasContinuousRiser = riserFrames >= ms(80.0)

    // La cola solo se apaga sola (−8 dB a lo largo del hueco) y cede su sitio al riser de B en el último tramo: nada de
    // «respiro» a −36 dB. Sigue ~220 ms por debajo del «1» de B (bajando) para que no entre en seco sobre el vacío.
    val tailFadeLead = if (hasContinuousRiser) min((silenceFrames * 0.45).roundToInt(), ms(beatMs * 0.8)) else 0
    val tailFadeStart = silenceFrames - tailFadeLead
    val tailFadeEnd = silenceFrames + tailOverlap
    // (Desde el principio del cruce: el eco y la reverb ya acompañan a A mientras baja, sin hueco justo al cortar.)
    for (idx in 0 until fxLen) {
        val k = max(0, idx - cutFrame)
        val decay = 10.0.pow(-8.0 * (k.toDouble() / max(1, silenceFrames)).coerceAtMost(1.2) / 20.0).toFloat()
        val gate = if (k < tailFadeStart) 1f else {
            val u = ((k - tailFadeStart).toFloat() / max(1, tailFadeEnd - tailFadeStart)).coerceIn(0f, 1f)
            fadeOut(u)
        }
        val g = decay * gate
        val fxL = (0.50f * echoWet[idx * 2] + 0.20f * revWet[idx * 2]) * g
        val fxR = (0.50f * echoWet[idx * 2 + 1] + 0.20f * revWet[idx * 2 + 1]) * g
        val mid = 0.5f * (fxL + fxR)
        val side = 0.5f * (fxL - fxR)
        out[idx * 2] += mid + 0.78f * side
        out[idx * 2 + 1] += mid - 0.78f * side
    }

    // B: riser de filtro (500 -> 16500 Hz) con el material justo anterior a su «1» que sube durante el hueco, y su «1» en
    // dropFrame a ~−2 dB que acaba de subir en 350 ms (el «fundido» de las mezclas de Iago: que B no entre fuerte).
    val swellFrames = min(ms(350.0), dropLeadFrames / 2)

    val rawB = scaledSlice(sliceB, entryBFrame, dropLeadFrames, gainB)

    if (hasContinuousRiser) {
        val seamFrames = min(dropLeadFrames / 4, ms(18.0)).coerceAtLeast(32)
        val warmRiser = min(ms(80.0), entryBFrame - riserFrames)
        val totalRiserBuf = warmRiser + riserFrames + seamFrames
        val rawRiserFull = scaledSlice(sliceB, entryBFrame - riserFrames - warmRiser, totalRiserBuf, gainB)
        val riseHz = FloatArray(totalRiserBuf) { i ->
            when {
                i < warmRiser -> 500f
                i < warmRiser + riserFrames -> {
                    val p = (i - warmRiser).toFloat() / max(1, riserFrames - 1)
                    (500.0 * (16_500.0 / 500.0).pow(p.toDouble())).toFloat()
                }
                else -> 16_500f
            }
        }
        val sweptRiser = DjEffects.svfSweepStereo(rawRiserFull, sr, riseHz, highpass = false, resonance = 0.72f)
        val streamFrames = riserFrames + rawB.size / 2
        val stream = FloatArray(streamFrames * 2)
        for (i in 0 until riserFrames) {
            stream[i * 2] = sweptRiser[(warmRiser + i) * 2]
            stream[i * 2 + 1] = sweptRiser[(warmRiser + i) * 2 + 1]
        }
        for (k in 0 until rawB.size / 2) {
            val dst = riserFrames + k
            if (k < seamFrames) {
                val u = k.toFloat() / max(1, seamFrames)
                val gSwept = cos(u * PI * 0.5).toFloat()
                val gDry = sin(u * PI * 0.5).toFloat()
                val sIdx = warmRiser + riserFrames + k
                stream[dst * 2] = sweptRiser[sIdx * 2] * gSwept + rawB[k * 2] * gDry
                stream[dst * 2 + 1] = sweptRiser[sIdx * 2 + 1] * gSwept + rawB[k * 2 + 1] * gDry
            } else {
                stream[dst * 2] = rawB[k * 2]
                stream[dst * 2 + 1] = rawB[k * 2 + 1]
            }
        }
        // Una sola curva de ganancia continua de principio a fin: −16 dB al asomar y 1 a los 350 ms del «1».
        val rampFrames = riserFrames + swellFrames
        val attackUp = min(riserFrames / 5, ms(35.0)).coerceAtLeast(1)
        val dstStart = dropFrame - riserFrames
        for (i in 0 until streamFrames) {
            val p = (i.toFloat() / max(1, rampFrames)).coerceIn(0f, 1f)
            val startEnv = if (i < attackUp) smoothStep(i.toFloat() / attackUp) else 1f
            val g = startEnv * (0.16f + 0.84f * smoothStep(p).toDouble().pow(0.85).toFloat())
            val dst = dstStart + i
            if (dst >= totalFrames) break
            out[dst * 2] += stream[i * 2] * g
            out[dst * 2 + 1] += stream[i * 2 + 1] * g
        }
    } else {
        // B entra desde su principio (sin material previo para el riser): ataque corto (~30 ms, el «1» se oye en su sitio)
        // a ~−5 dB que sube en 350 ms, con la cola de A cediéndole el sitio, y filtro que se abre en un pulso (1,4 -> 16,5 kHz) en vez de un fundido de 200 ms.
        val atk = min(ms(beatMs.coerceIn(350.0, 600.0)), dropLeadFrames).coerceAtLeast(64)
        val attackIn = min(ms(30.0), atk).coerceAtLeast(8)
        val lpfHz = FloatArray(atk) { i ->
            val u = i.toFloat() / max(1, atk - 1)
            (1_400f * (16_500f / 1_400f).pow(u)).coerceIn(1_000f, 16_500f)
        }
        val headB = DjDsp.sliceStereo(rawB, 0, atk)
        val sweptHead = DjEffects.svfSweepStereo(headB, sr, lpfHz, highpass = false, resonance = 0.72f)
        for (i in 0 until rawB.size / 2) {
            val rawMix = if (i < atk) smoothStep(((i.toFloat() / atk) - 0.55f) / 0.45f) else 1f
            val bL = if (i < atk) sweptHead[i * 2] * (1f - rawMix) + rawB[i * 2] * rawMix else rawB[i * 2]
            val bR = if (i < atk) sweptHead[i * 2 + 1] * (1f - rawMix) + rawB[i * 2 + 1] * rawMix else rawB[i * 2 + 1]
            val up = smoothStep(i.toFloat() / max(1, swellFrames))
            val attack = if (i < attackIn) fadeIn(i.toFloat() / attackIn) else 1f
            val g = attack * (0.55f + 0.45f * up)
            val dst = dropFrame + i
            if (dst >= totalFrames) break
            out[dst * 2] += bL * g
            out[dst * 2 + 1] += bR * g
        }
    }

    val bMs = ((dropLeadFrames * 1000.0) / sr).roundToLong()
    return out to (spec.entryInMs + bMs)
}

/** 4. `filter_echo`: barrido SVF HPF 12 dB/oct en A + apertura LPF en B + estela de eco cayendo sobre B (estilo oto-dj-lab). */
internal fun BridgeCross.renderFilterEcho(): Pair<FloatArray, Long> {
    val durFrames = (((spec.transitionDurationMs / 1000.0) * sr).roundToInt()).coerceIn(sr * 2, sr * 12)
    val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt()
    val warmFrames = min((0.35 * sr).roundToInt(), max(0, startAFrame))
    val rawAWithWarm = scaledSlice(sliceA, startAFrame - warmFrames, warmFrames + durFrames, gainA)

    // Barrido HPF suave de 12 dB/oct (`52 -> 1750 Hz`) sin resonancia nasal tras calentar el filtro SVF.
    val hpfEnd = spec.cutoffEndHz.coerceIn(900f, 1_750f)
    val totalSweepFrames = warmFrames + durFrames
    val hpfHz = FloatArray(totalSweepFrames) { i ->
        if (i < warmFrames) {
            val w = i.toFloat() / max(1, warmFrames)
            (25f * (52f / 25f).pow(w)).coerceIn(25f, 60f)
        } else {
            val p = (i - warmFrames).toFloat() / max(1, durFrames - 1)
            (52f * (hpfEnd / 52f).pow(p)).coerceIn(45f, 1_800f)
        }
    }
    val filteredFull = DjEffects.svfSweepStereo(rawAWithWarm, sr, hpfHz, highpass = true, resonance = 0.76f)
    val filteredA = DjDsp.sliceStereo(filteredFull, warmFrames, durFrames)

    val tempoMatched = echoBeatAligned(spec)

    val bStartIdx = filterEchoBStartFrames(spec, durFrames, tempoMatched, sr)
    val tailOutFrames = (1.8 * sr).roundToInt()
    val targetOutBFrames = (durFrames - bStartIdx) + tailOutFrames
    // Con B estirada: tempo constante mientras suena A (si no, se desfasan) y vuelta a 1× ya sola.
    val glideOutFrames = ((DjTempoMatch.renderedGlideMs(spec.bpmA, spec.tempoMatchRatio) / 1000.0) * sr).roundToInt()
    val useRatio = tempoMatched && DjTempoMatch.isStretched(spec.tempoMatchRatio)
    val rawB: FloatArray
    val bFrames: Int
    val approxEndFrameB: Int
    if (useRatio) {
        val ratio = DjTempoMatch.clampRatio(spec.tempoMatchRatio)
        val overlapOutFrames = (durFrames - bStartIdx).coerceAtLeast(1)
        val overlapRawB = (overlapOutFrames * ratio).roundToInt().coerceAtLeast(sr / 2)
        val glideRawB = (glideOutFrames * (ratio + 1.0) * 0.5).roundToInt()
        val dryTailRawB = (0.20 * sr).roundToInt()
        val sliceRawB = scaledSlice(sliceB, entryBFrame, overlapRawB + glideRawB + dryTailRawB, gainB)
        val nRawB = sliceRawB.size / 2
        val speed = glideSpeed(nRawB, overlapRawB, glideRawB, ratio)
        traceB.play(bStartIdx, entryBFrame, nRawB, speed)
        rawB = DjTimeStretch.timeStretchStereo(sliceRawB, sr, speed)
        bFrames = rawB.size / 2
        approxEndFrameB = entryBFrame + nRawB
    } else {
        rawB = DjDsp.sliceStereo(sliceB, entryBFrame, targetOutBFrames)
        scaleStereoInPlace(rawB, gainB)
        bFrames = rawB.size / 2
        approxEndFrameB = entryBFrame + bFrames
    }

    // Apertura suave LPF sobre B (`360 -> 19500 Hz`) y empate limpio al B seco antes del post-roll.
    val bSwept = rawB.copyOf()
    if (bFrames >= 64) {
        val openFrames = min(
            bFrames,
            if (tempoMatched) (durFrames * 0.72f).roundToInt() else ((durFrames - bStartIdx) * 0.42f).roundToInt(),
        ).coerceAtLeast(64)
        val lpfStart = if (tempoMatched) 360f else 520f
        val lpfHz = FloatArray(bFrames) { i ->
            if (i < openFrames) {
                val u = i.toFloat() / max(1, openFrames - 1)
                (lpfStart * (19_500f / lpfStart).pow(u)).coerceIn(300f, 19_500f)
            } else 19_500f
        }
        val lpfFiltered = DjEffects.svfSweepStereo(rawB, sr, lpfHz, highpass = false, resonance = 0.72f)
        val seam = min(bFrames - openFrames, (0.025 * sr).roundToInt())
        System.arraycopy(lpfFiltered, 0, bSwept, 0, openFrames * 2)
        for (k in 0 until seam) {
            val u = smoothStep(k.toFloat() / max(1, seam))
            val idx = openFrames + k
            for (ch in idx * 2..idx * 2 + 1) bSwept[ch] = lpfFiltered[ch] * (1f - u) + rawB[ch] * u
        }
    }

    // Eco y reverb alimentados solo al final agudo de A y extendidos libremente sobre el tramo de B.
    val total = max(durFrames, bStartIdx + bFrames)
    // La cola del eco se apaga en ~1,8 s aunque B siga más (vuelta a 1×): si no, el eco se alargaría con ella.
    val tailSpan = max(1, min(total - durFrames, (1.8 * sr).roundToInt()))
    val filteredPadded = FloatArray(total * 2)
    System.arraycopy(filteredA, 0, filteredPadded, 0, durFrames * 2)

    val sendEnvFull = FloatArray(total) { i ->
        if (i >= durFrames) 0f else {
            val p = i.toFloat() / max(1, durFrames - 1)
            if (tempoMatched) {
                smoothStep((p - 0.16f) / 0.56f) * (1f - 0.35f * smoothStep((p - 0.78f) / 0.22f))
            } else {
                smoothStep((p - 0.18f) / 0.26f) * (1f - 0.35f * smoothStep((p - 0.54f) / 0.24f))
            }
        }
    }

    val useEcho = spec.echoDelayMs > 1.0
    val echo = if (useEcho) {
        val fbLevel = if (tempoMatched) 0.45f else 0.34f
        val wetPeak = if (tempoMatched) 0.38f else 0.32f
        val fbEnvFull = FloatArray(total) { i ->
            if (i < durFrames) fbLevel else {
                val tFrac = (i - durFrames).toFloat() / tailSpan
                (fbLevel * (1f - 0.65f * tFrac)).coerceAtLeast(0.08f)
            }
        }
        val wetEnvFull = FloatArray(total) { i ->
            if (i < durFrames) {
                val p = i.toFloat() / max(1, durFrames - 1)
                smoothStep((p - 0.16f) / 0.28f) * wetPeak
            } else {
                val tFrac = ((i - durFrames).toFloat() / tailSpan).coerceIn(0f, 1f)
                (1f - smoothStep(tFrac)) * wetPeak
            }
        }
        DjEffects.pingPongDelayStereo(filteredPadded, sr, spec.echoDelayMs, fbEnvFull, sendEnvFull, wetEnvFull)
    } else null

    val reverbWetFull = FloatArray(total) { i ->
        if (i < durFrames) {
            val p = i.toFloat() / max(1, durFrames - 1)
            smoothStep((p - 0.18f) / 0.32f) * 0.15f
        } else {
            val tFrac = ((i - durFrames).toFloat() / tailSpan).coerceIn(0f, 1f)
            (1f - smoothStep(tFrac)) * 0.15f
        }
    }
    val reverb = DjEffects.stereoReverb(filteredPadded, sr, sendEnvFull, reverbWetFull, roomSize = spec.reverbRoom.coerceIn(0.32f, 0.48f))

    val out = FloatArray(total * 2)
    for (i in 0 until total) {
        if (i < durFrames) {
            val p = i.toFloat() / max(1, durFrames - 1)
            val dryA = if (tempoMatched) {
                fadeOut(p)
            } else {
                1f - smoothStep((p - 0.14f) / 0.44f)
            }
            for (k in i * 2..i * 2 + 1) out[k] += filteredA[k] * dryA
        }
    }
    if (echo != null) for (k in 0 until min(out.size, echo.size)) out[k] += echo[k]
    for (k in 0 until min(out.size, reverb.size)) out[k] += reverb[k]
    for (i in 0 until bFrames) {
        val gB = if (tempoMatched) {
            if (bStartIdx + i < durFrames) {
                val p = (bStartIdx + i).toFloat() / max(1, durFrames - 1)
                fadeIn((p - 0.06f) / 0.84f)
            } else 1f
        } else {
            val fadeLen = min(bFrames, ((durFrames - bStartIdx) * 0.72f).roundToInt()).coerceAtLeast(sr / 3)
            if (i < fadeLen) fadeIn(i.toFloat() / fadeLen) else 1f
        }
        val dst = bStartIdx + i
        for (ch in 0..1) out[dst * 2 + ch] += bSwept[i * 2 + ch] * gB
    }
    val handoffMs = if (useRatio && bStartIdx + bFrames >= total && bFrames > sr / 2) {
        handoffToDryB(out, bFrames, approxEndFrameB, (spec.entryInMs + shiftBMs).roundToLong().coerceAtLeast(originB))
    } else {
        msInB(entryBFrame + bFrames)
    }
    return out to handoffMs
}

/**
 * 5. `smart_fade`: curva S equal-power + FIR precalentado + cruce limpio de graves a 150 Hz.
 *
 * Con [tempoLocked] (el plan lo marca con `beatAligned = true` tras comprobar bombo en las dos y el límite de
 * estiramiento) B entra en la fase de A medida sobre el PCM y, si hace falta, a tempo de A durante el fundido;
 * después vuelve a 1× ya sola (mismas reglas que el cuadre de beats). Sin eso, el fundido de siempre a 1×.
 */
internal fun BridgeCross.renderSmartFade(tempoLocked: Boolean): Pair<FloatArray, Long> {
    val durFrames = (((spec.transitionDurationMs / 1000.0) * sr).roundToInt()).coerceIn(sr * 2, sr * 12)
    val (lowA, midA, highA) = threeBandWithWarmupStereo(sliceA, startAFrame, durFrames, sr, 150.0, 2_400.0, gainA)
    val stretched = tempoLocked && DjTempoMatch.isStretched(ratioB)
    // Mismo reparto que el cuadre de beats: tempo constante mientras suena A, vuelta en beats ya sola, cola seca.
    val (stretchedB, rawBFrames) = if (stretched) prepareStretchedB(durFrames, spec.bpmA) else FloatArray(0) to durFrames
    val (lowB, midB, highB) = if (stretched) {
        threeBandOfStretchedB(rawBFrames, stretchedB, 150.0, 2_400.0)
    } else {
        threeBandWithWarmupStereo(sliceB, entryBFrame, durFrames, sr, 150.0, 2_400.0, gainB)
    }
    val bFrames = lowB.size / 2
    val farTempo = !tempoLocked && spec.bpmA > 20.0 && spec.bpmB > 20.0 && DjHarmonic.bpmRelation(spec.bpmA, spec.bpmB).relDiffPct > 8.5
    // Relevo en el cierre de la frase: A sigue entera (con su batería y sus graves) mientras acaba la frase y solo baja en
    // el tramo final; B, que entra por su intro sin voz, sube a lo largo de todo el cruce. Con el fundido de siempre A
    // perdía los graves a mitad y la intro tenue de B no los suplía (~5 s de bajón en bloodline → Without Me).
    val handoff = !tempoLocked && spec.phraseHandoff

    val out = withTailB(durFrames, bFrames) { lowB[it] + midB[it] + highB[it] }
    for (i in 0 until durFrames) {
        val u = i.toFloat() / max(1, durFrames - 1)
        val s = smoothStep(u)
        val outG = if (handoff) 1f - smoothStep((u - HANDOFF_A_HOLD) / (1f - HANDOFF_A_HOLD)) else cos(s * PI * 0.5).toFloat()
        val inG = sin(s * PI * 0.5).toFloat()
        // Con las dos en fase los graves pueden solaparse sin golpe doble; con tempos lejanos, no.
        val outLowMult = when {
            handoff -> 1f
            farTempo -> 1f - smoothStep(s / 0.48f)
            else -> 1f - smoothStep((s - 0.08f) / 0.50f)
        }
        val inLowMult = if (farTempo) smoothStep((s - 0.44f) / 0.48f) else 0.15f + 0.85f * smoothStep((s - 0.35f) / 0.55f)
        for (k in i * 2..i * 2 + 1) {
            var v = (lowA[k] * outLowMult + midA[k] + highA[k]) * outG
            if (i < bFrames) v += (lowB[k] * inLowMult + midB[k] + highB[k]) * inG
            out[k] = v
        }
    }
    val handoffMs = when {
        stretched -> handoffToDryB(out, bFrames, entryBFrame + rawBFrames, (spec.entryInMs + shiftBMs).roundToLong().coerceAtLeast(originB))
        tempoLocked -> msInB(entryBFrame + durFrames)
        else -> spec.entryInMs + ((durFrames * 1000.0) / sr).roundToLong()
    }
    return out to handoffMs
}

/** `WashOutFade`: disuelve A en eco + reverb atmosférica (o silencio breve de incertidumbre si `silenceMs >= 250`) mientras B entra suavemente. */
internal fun BridgeCross.renderWashOutFade(): Pair<FloatArray, Long> {
    if (spec.silenceMs >= 250L) {
        val aFadeFrames = ((spec.pickupMs.coerceIn(700L, 2_600L) / 1000.0) * sr).roundToInt()
        val silFrames = ((spec.silenceMs.coerceIn(250L, 1_200L) / 1000.0) * sr).roundToInt()
        val bFadeFrames = (((spec.transitionDurationMs - spec.pickupMs - spec.silenceMs).coerceIn(1_200L, 4_500L) / 1000.0) * sr).roundToInt()
        val rawA = scaledSlice(sliceA, startAFrame, aFadeFrames, gainA)
        val tailDecay = min(silFrames / 2, (0.30 * sr).roundToInt()).coerceAtLeast(32)
        val padA = FloatArray((aFadeFrames + tailDecay) * 2)
        System.arraycopy(rawA, 0, padA, 0, rawA.size)
        val sendA = FloatArray(aFadeFrames + tailDecay) { i ->
            if (i < aFadeFrames) smoothStep(i.toFloat() / max(1, aFadeFrames)) * 0.45f else 0f
        }
        val revA = DjEffects.stereoReverb(padA, sr, sendA, FloatArray(aFadeFrames + tailDecay) { 0.28f }, roomSize = 0.56f, damping = 0.50f)

        val rawB = scaledSlice(sliceB, entryBFrame, bFadeFrames, gainB)
        val openFrames = (bFadeFrames * 0.65f).roundToInt().coerceAtLeast(64)
        val lpfHz = FloatArray(bFadeFrames) { i ->
            if (i < openFrames) {
                val u = i.toFloat() / max(1, openFrames - 1)
                (900f * (16_500f / 900f).pow(u)).coerceIn(850f, 16_500f)
            } else 16_500f
        }
        val bSwept = DjEffects.svfSweepStereo(rawB, sr, lpfHz, highpass = false, resonance = 0.72f)
        val bOffset = aFadeFrames + silFrames
        val total = bOffset + bFadeFrames
        val out = FloatArray(total * 2)
        for (i in 0 until (aFadeFrames + tailDecay)) {
            val dryG = if (i < aFadeFrames) fadeOut(i.toFloat() / max(1, aFadeFrames - 1)) else 0f
            val revG = if (i < aFadeFrames) 1f else 1f - smoothStep((i - aFadeFrames).toFloat() / max(1, tailDecay))
            for (k in i * 2..i * 2 + 1) out[k] = (if (i < aFadeFrames) rawA[k] * dryG else 0f) + revA[k] * revG
        }
        val atkB = min(bFadeFrames / 4, (0.045 * sr).roundToInt()).coerceAtLeast(16)
        for (bi in 0 until bFadeFrames) {
            val inG = if (bi < atkB) fadeIn(bi.toFloat() / atkB) else 1f
            val rawMix = if (bi >= openFrames) 1f else smoothStep((bi - openFrames * 0.78f) / max(1f, openFrames * 0.22f))
            for (ch in 0..1) {
                val k = bi * 2 + ch
                out[bOffset * 2 + k] = (bSwept[k] * (1f - rawMix) + rawB[k] * rawMix) * inG
            }
        }
        return out to msInB(entryBFrame + bFadeFrames)
    }
    val durFrames = (((spec.transitionDurationMs / 1000.0) * sr).roundToInt()).coerceIn(sr * 2, sr * 12)
    val endAFrame = (((spec.cueOutEndMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(startAFrame)
    val drySpanA = (endAFrame - startAFrame).coerceAtLeast(0)
    val phraseThrow = drySpanA < (0.8 * sr).roundToInt()
    val dryInputA: FloatArray
    val washA: FloatArray
    if (phraseThrow) {
        // Eco desde la última frase de A + cola seca suave de 320 ms para no cortar de golpe al entrar en «Mezclando».
        val throwBack = min(startAFrame, (1.1 * sr).roundToInt())
        val throwSlice = scaledSlice(sliceA, startAFrame - throwBack, max(1, throwBack), gainA)
        val tailAll = DjEffects.echoTailStereo(throwSlice, sr, spec.echoDelayMs.coerceIn(220.0, 750.0), durFrames, feedback = 0.56f, wetStart = 0.35f, wetEnd = 0.85f)
        val echoOnly = DjDsp.sliceStereo(tailAll, throwSlice.size / 2, durFrames)
        val dryFadeFrames = min(durFrames / 3, (0.32 * sr).roundToInt()).coerceAtLeast(64)
        val dryTail = scaledSlice(sliceA, startAFrame, dryFadeFrames, gainA)
        for (i in 0 until min(dryFadeFrames, echoOnly.size / 2)) {
            val gDry = fadeOut(i.toFloat() / max(1, dryFadeFrames - 1))
            for (k in i * 2..i * 2 + 1) echoOnly[k] += dryTail[k] * gDry
        }
        washA = echoOnly
    } else {
        val dryLen = min(durFrames, max((1.0 * sr).roundToInt(), (durFrames * 0.65f).roundToInt()))
        dryInputA = DjDsp.sliceStereo(sliceA, startAFrame, dryLen)
        scaleStereoInPlace(dryInputA, gainA)
        washA = DjEffects.echoTailStereo(dryInputA, sr, spec.echoDelayMs.coerceIn(220.0, 750.0), durFrames - dryLen, feedback = 0.52f, wetStart = 0.24f, wetEnd = 0.82f)
    }
    val aFrames = min(durFrames, washA.size / 2)
    val bDelayFrames = if (phraseThrow) (0.22 * sr).roundToInt() else (aFrames * 0.28f).roundToInt()
    val bFadeFrames = (durFrames - bDelayFrames).coerceAtLeast(sr)
    val rawB = scaledSlice(sliceB, entryBFrame, bFadeFrames, gainB)
    val lpfOpenFrames = if (phraseThrow) {
        min(bFadeFrames, (0.35 * sr).roundToInt()).coerceAtLeast(64)
    } else {
        min(bFadeFrames, (bFadeFrames * 0.62f).roundToInt()).coerceAtLeast(64)
    }
    val lpfStartHz = if (phraseThrow) 2_400f else 720f
    val lpfHz = FloatArray(bFadeFrames) { i ->
        val u = (i.toFloat() / max(1, lpfOpenFrames - 1)).coerceIn(0f, 1f)
        (lpfStartHz * (19_500f / lpfStartHz).pow(u)).coerceIn(600f, 19_500f)
    }
    val bSwept = DjEffects.svfSweepStereo(rawB, sr, lpfHz, highpass = false, resonance = 0.72f)
    val total = max(aFrames, bDelayFrames + bFadeFrames)
    val out = FloatArray(total * 2)
    val bFadeInFrames = if (phraseThrow) min(bFadeFrames, (0.28 * sr).roundToInt()) else (bFadeFrames * 0.78f).roundToInt()
    for (i in 0 until total) {
        var l = 0f
        var r = 0f
        if (i < aFrames) {
            val p = i.toFloat() / max(1, aFrames - 1)
            val outG = fadeOut((p - 0.10f) / 0.90f)
            l += washA[i * 2] * outG
            r += washA[i * 2 + 1] * outG
        }
        val bi = i - bDelayFrames
        if (bi in 0 until (bSwept.size / 2)) {
            val u = smoothStep(bi.toFloat() / max(1, bFadeInFrames))
            val inG = sin(u * PI * 0.5).toFloat()
            val rawMix = if (bi > lpfOpenFrames) 1f else smoothStep((bi - lpfOpenFrames * 0.75f) / max(1f, lpfOpenFrames * 0.25f))
            val bL = bSwept[bi * 2] * (1f - rawMix) + rawB[bi * 2] * rawMix
            val bR = bSwept[bi * 2 + 1] * (1f - rawMix) + rawB[bi * 2 + 1] * rawMix
            l += bL * inG
            r += bR * inG
        }
        out[i * 2] = l
        out[i * 2 + 1] = r
    }
    return out to msInB(entryBFrame + bFadeFrames)
}

/** `BrakeCut`: frenazo de vinilo real al cerrar frase de A + micro-pausa + entrada limpia de B. */
internal fun BridgeCross.renderBrakeCut(): Pair<FloatArray, Long> {
    val brakeMs = spec.brakeDurationMs.takeIf { it > 0L } ?: spec.pickupMs.coerceIn(280L, 750L)
    val brakeFrames = ((brakeMs / 1000.0) * sr).roundToInt().coerceIn((0.25 * sr).roundToInt(), (0.85 * sr).roundToInt())
    val rawA = scaledSlice(sliceA, startAFrame, brakeFrames + (0.05 * sr).roundToInt(), gainA)
    val brakedA = DjEffects.vinylBrakeStereo(rawA, sr, brakeFrames)
    val silenceFrames = ((spec.silenceMs.coerceIn(20L, 120L) / 1000.0) * sr).roundToInt()
    val tailBFrames = (0.35 * sr).roundToInt()
    val rawB = scaledSlice(sliceB, entryBFrame, tailBFrames, gainB)
    val total = brakeFrames + silenceFrames + tailBFrames
    val out = FloatArray(total * 2)
    System.arraycopy(brakedA, 0, out, 0, min(brakedA.size, brakeFrames * 2))
    val fadeInB = min(tailBFrames, (0.012 * sr).roundToInt().coerceAtLeast(8))
    val bOffset = brakeFrames + silenceFrames
    for (i in 0 until min(tailBFrames, rawB.size / 2)) {
        val g = if (i < fadeInB) smoothStep(i.toFloat() / fadeInB) else 1f
        for (ch in 0..1) out[(bOffset + i) * 2 + ch] = rawB[i * 2 + ch] * g
    }
    return out to msInB(entryBFrame + tailBFrames)
}

/** Corte en drop: cola de la última palabra de A que entra en el eco ([DjBridgeSpec.lastWordAMs]). */
private const val WORD_ECHO_RING_MS = 120.0

/** «Enlace al final»: el silencio más largo que se deja entre lo último que suena de A y lo primero de B. */
private const val OUTRO_MAX_GAP_MS = 250L

/** «Enlace al final»: A o B «no suenan» en bloques de 20 ms que quedan estos dB por debajo de su propia música. */
private const val OUTRO_QUIET_BELOW_MUSIC_DB = 24.0

/** «Enlace al final»: la música de cada canción se mide en estos ms (los de A antes del enlace y los primeros de B). */
private const val OUTRO_REFERENCE_MS = 3_000L

/** «Enlace al final»: por debajo de esto (−60 dBFS) nada suena, aunque la canción entera sea muy baja. */
private const val OUTRO_AUDIBLE_FLOOR_POWER = 1e-6

internal fun filterEchoRatio(spec: DjBridgeSpec): Double =
    if (echoBeatAligned(spec) && DjTempoMatch.isStretched(spec.tempoMatchRatio)) DjTempoMatch.clampRatio(spec.tempoMatchRatio) else 1.0

/** En `filter_echo` a tempo, B entra desde el tiempo 0 alineada en fase; con BPM lejanos espera al 48% para que A vacíe graves. */
internal fun filterEchoBStartFrames(spec: DjBridgeSpec, durFrames: Int, tempoMatched: Boolean, sr: Int): Int {
    if (!tempoMatched) return (durFrames * 0.48f).roundToInt()
    return 0
}

/** Relevo en el cierre de la frase: parte del cruce en la que A sigue entera antes de bajar. */
private const val HANDOFF_A_HOLD = 0.40f
