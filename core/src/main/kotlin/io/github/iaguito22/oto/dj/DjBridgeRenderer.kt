package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.dj.stems.StemSeparator
import io.github.iaguito22.oto.dj.stems.StemTiming
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Puente de audio ya renderizado en PCM estéreo a 48 kHz listo para reproducción directa o guardado como WAV.
 *
 * Estructura exacta en el eje temporal del puente:
 * - `[0 .. preRollMs)`: tramo 100% seco de la canción A (`scale = gainA`) para relevo sin chasquido desde ExoPlayer.
 * - `[preRollMs .. dryBStartOffsetMs)`: transición DSP sample-accurate entre A y B.
 * - `[dryBStartOffsetMs .. totalMs)`: tramo 100% seco de la canción B (`tempo = 1.0x`, `scale = gainB`) correspondiente
 *   exactamente a `[handoffBTrackMs .. spec.dryBResumeMs]` dentro de la canción B.
 */
data class RenderedDjBridge(
    val stereoPcm: FloatArray,
    val sampleRate: Int,
    val totalFrames: Int,
    val preRollFrames: Int,
    val dryBStartOffsetFrames: Int,
    /** Instante dentro de la canción B (ms) en el que empieza el tramo seco final del puente. */
    val handoffBTrackMs: Long,
    /** Instante dentro de la canción B (ms) donde acaba el archivo de puente (`handoffBTrackMs + postRollMs`). */
    val endBTrackMs: Long,
    val spec: DjBridgeSpec,
    /** Lo que decidió el render por su cuenta (p. ej. el bucle de la intro de B), para `oto.mix` y el banco de escucha. */
    val note: String = "",
) {
    val totalMs: Long get() = (totalFrames * 1000.0 / sampleRate).roundToLong()
    val preRollMs: Long get() = (preRollFrames * 1000.0 / sampleRate).roundToLong()
    val dryBStartOffsetMs: Long get() = (dryBStartOffsetFrames * 1000.0 / sampleRate).roundToLong()

    /** Instante del puente (ms) en el que el oído ya cambia de canción: ahí debe cambiar también lo que se ve. */
    val audibleSwitchMs: Long get() = audibleSwitchMs(spec, preRollMs, dryBStartOffsetMs)

    companion object {
        /**
         * Dónde pasa a mandar B dentro del puente: en el corte del drop justo al entrar su tiempo 1 (tras la recogida y
         * el silencio); en el resto, a mitad de la transición (las dos se oyen igual).
         */
        fun audibleSwitchMs(spec: DjBridgeSpec, preRollMs: Long, dryBStartOffsetMs: Long): Long {
            val transitionMs = (dryBStartOffsetMs - preRollMs).coerceAtLeast(0L)
            val inside = when (spec.style) {
                DjBridgeStyle.EnergyDropCut -> spec.pickupMs.coerceAtLeast(250L) + spec.silenceMs.coerceIn(160L, 3_200L)
                DjBridgeStyle.BrakeCut -> (spec.brakeDurationMs.takeIf { it > 0L } ?: spec.pickupMs).coerceAtLeast(200L) + spec.silenceMs
                DjBridgeStyle.DropSwap -> spec.pickupMs.coerceAtLeast(400L).coerceAtMost(transitionMs)
                DjBridgeStyle.OutroTail -> spec.outroIncomingOffsetMs ?: (spec.cueOutEndMs - spec.cueOutStartMs)
                DjBridgeStyle.VocalCarryover ->
                    if (spec.stemRole == StemTransitionRole.VocalEchoThrowA) {
                        (spec.cueOutEndMs - spec.cueOutStartMs).coerceIn(0L, transitionMs)
                    } else if (spec.transitionDurationMs > 0L) min(transitionMs, spec.transitionDurationMs) / 2 else transitionMs / 2
                DjBridgeStyle.BeatMatchLongMix, DjBridgeStyle.FilterEcho,
                DjBridgeStyle.OutroLoopMix,
                DjBridgeStyle.ClubMashup, DjBridgeStyle.WashOutFade ->
                    if (spec.transitionDurationMs > 0L) min(transitionMs, spec.transitionDurationMs) / 2 else transitionMs / 2
                DjBridgeStyle.SmartFade ->
                    if (spec.transitionDurationMs > 0L && spec.beatAligned == true &&
                        (DjTempoMatch.isStretched(spec.tempoMatchRatio) || DjTempoMatch.isStretched(spec.outgoingTempoRatio))
                    ) {
                        min(transitionMs, spec.transitionDurationMs) / 2
                    } else transitionMs / 2
                DjBridgeStyle.LyricLoopCut -> transitionMs / 2
            }
            return preRollMs + inside.coerceIn(0L, transitionMs)
        }
    }

    /** Escribe el puente como PCM16 WAV estándar (cabecera de 44 bytes) para lectura instantánea por ExoPlayer. */
    fun writeWavPcm16(targetFile: File) {
        targetFile.parentFile?.mkdirs()
        val dataBytes = totalFrames * 4 // 2 canales * 2 bytes
        val totalSize = 36 + dataBytes
        BufferedOutputStream(FileOutputStream(targetFile), 65_536).use { out ->
            fun writeAscii(s: String) { for (ch in s) out.write(ch.code) }
            fun writeIntLE(v: Int) {
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
                out.write((v ushr 16) and 0xFF)
                out.write((v ushr 24) and 0xFF)
            }
            fun writeShortLE(v: Int) {
                out.write(v and 0xFF)
                out.write((v ushr 8) and 0xFF)
            }
            writeAscii("RIFF")
            writeIntLE(totalSize)
            writeAscii("WAVEfmt ")
            writeIntLE(16)
            writeShortLE(1) // PCM
            writeShortLE(2) // estéreo
            writeIntLE(sampleRate)
            writeIntLE(sampleRate * 4)
            writeShortLE(4)
            writeShortLE(16)
            writeAscii("data")
            writeIntLE(dataBytes)

            val chunk = ByteArray(16_384)
            val dither = TpdfDither()
            var bi = 0
            for (i in 0 until totalFrames * 2) {
                val sample = dither.quantize16(stereoPcm[i])
                chunk[bi++] = (sample and 0xFF).toByte()
                chunk[bi++] = ((sample ushr 8) and 0xFF).toByte()
                if (bi == chunk.size) {
                    out.write(chunk, 0, bi)
                    bi = 0
                }
            }
            if (bi > 0) out.write(chunk, 0, bi)
        }
    }
}

/**
 * Renderizador estéreo sample-accurate de las transiciones DJ a partir de los tramos decodificados de A y B.
 */
object DjBridgeRenderer {
    fun renderSliceBridge(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        sliceAOriginMs: Long,
        sliceB: FloatArray,
        sliceBOriginMs: Long,
        gainA: Float = 1.0f,
        gainB: Float = 1.0f,
        sampleRate: Int = DjDsp.DJ_SAMPLE_RATE,
        stemsA: SeparatedStems? = null,
        stemsB: SeparatedStems? = null,
    ): RenderedDjBridge {
        fun msToFrameA(ms: Long): Int = (((ms - sliceAOriginMs).coerceAtLeast(0L) / 1000.0) * sampleRate).roundToInt()
        fun msToFrameB(ms: Long): Int = (((ms - sliceBOriginMs).coerceAtLeast(0L) / 1000.0) * sampleRate).roundToInt()

        val filterEchoBeatAligned = spec.style == DjBridgeStyle.FilterEcho && echoBeatAligned(spec)
        val smartFadeLock = spec.style == DjBridgeStyle.SmartFade && smartFadeTempoLocked(spec) &&
            lockFitsInSlice(spec, sliceB.size / 2, sliceBOriginMs, sampleRate)
        val dualBeatStyle = spec.style == DjBridgeStyle.BeatMatchLongMix ||
            (spec.style == DjBridgeStyle.OutroLoopMix && spec.beatAligned != false && spec.stemRole != StemTransitionRole.VocalLoopAOverB) ||
            (spec.style == DjBridgeStyle.DropSwap && spec.beatAligned != false) ||
            (spec.style == DjBridgeStyle.VocalCarryover && spec.stemRole != StemTransitionRole.VocalEchoThrowA && spec.beatAligned != false) ||
            spec.style == DjBridgeStyle.ClubMashup
        val refinedShiftMs = if (dualBeatStyle || filterEchoBeatAligned || smartFadeLock) {
            val monoA = DjDsp.stereoToMono(sliceA)
            val monoB = DjDsp.stereoToMono(sliceB)
            val outRatio = outgoingRatio(spec)
            val ratio = (beatMatchRatio(spec) / outRatio).coerceIn(0.75, 1.35)
            val beatMs = if (spec.bpmA > 20.0) 60_000.0 / (spec.bpmA * outRatio) else 500.0
            val durFrames = (((spec.transitionDurationMs / 1000.0) * sampleRate).roundToInt()).coerceIn(sampleRate * 2, sampleRate * 12)
            val outOffsetFrames = when {
                filterEchoBeatAligned -> filterEchoBStartFrames(spec, durFrames, tempoMatched = true, sr = sampleRate)
                spec.style == DjBridgeStyle.DropSwap -> (((spec.pickupMs.coerceAtLeast(400L) * outRatio) / 1000.0) * sampleRate).roundToInt()
                else -> 0
            }
            val halfBeatInMs = (beatMs * 0.52 * beatMatchRatio(spec)).coerceIn(80.0, 410.0)
            val availBeforeBMs = (spec.entryInMs - sliceBOriginMs).coerceAtLeast(0L).toDouble()
            val minShiftMs = max(-min(halfBeatInMs, availBeforeBMs), spec.kickShiftRangeMs?.first?.toDouble() ?: -420.0)
            val naturalMaxShiftMs = if (availBeforeBMs >= halfBeatInMs * 0.7) {
                halfBeatInMs
            } else {
                (beatMs * 0.96 * beatMatchRatio(spec)).coerceIn(halfBeatInMs, 800.0)
            }
            val maxShiftMs = min(naturalMaxShiftMs, spec.kickShiftRangeMs?.last?.toDouble() ?: 800.0)
            // A arranca con rampa de 1× a su ratio en estos estilos: la fase se mide con la misma curva que el render.
            val outRampSec = when {
                !DjTempoMatch.isStretched(outRatio) || outOffsetFrames != 0 -> 0.0
                spec.style == DjBridgeStyle.BeatMatchLongMix -> OUT_RAMP_SEC
                spec.style == DjBridgeStyle.ClubMashup || spec.style == DjBridgeStyle.VocalCarryover ->
                    if (stemsA != null && stemsB != null) OUT_RAMP_STEMS_SEC else OUT_RAMP_SEC
                else -> 0.0
            }
            val outSpeed = if (outRampSec > 0.0) {
                val rawAFrames = (((spec.cueOutEndMs - spec.cueOutStartMs) / 1000.0) * sampleRate).roundToInt().coerceAtLeast(sampleRate * 2)
                val ramp = outRampFrames(rawAFrames, outRampSec, sampleRate)
                outRampCurve(ramp + 1, outRatio, ramp)
            } else null
            DjAlign.kickPhaseShiftMs(
                monoOut = monoA,
                monoIn = monoB,
                sampleRate = sampleRate,
                outStartFrame = msToFrameA(spec.cueOutStartMs) + outOffsetFrames,
                inStartFrame = msToFrameB(spec.entryInMs),
                ratio = ratio,
                maxShiftMs = maxShiftMs,
                minShiftMs = minShiftMs,
                outSpeed = outSpeed,
            ).first
        } else 0.0
        val effectiveSpec = spec.copy(kickShiftMs = refinedShiftMs)
        val notes = ArrayList<String>()

        val preRollFrames = ((spec.preRollMs / 1000.0) * sampleRate).roundToInt().coerceAtLeast(0)
        val preRoll = DjDsp.sliceStereo(sliceA, msToFrameA(spec.preRollStartMs), preRollFrames)
        scaleStereoInPlace(preRoll, gainA)

        val mixInGain = (gainA * spec.incomingGainMatch).coerceIn(gainB * 0.65f, gainB * 1.45f)
            .coerceAtMost(max(gainB, 1f))

        val transitionStereo: FloatArray
        val handoffBMs: Long
        when (spec.style) {
            DjBridgeStyle.LyricLoopCut -> {
                val res = renderLyricLoop(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate)
                transitionStereo = res.first
                handoffBMs = res.second
            }
            DjBridgeStyle.BeatMatchLongMix -> {
                val res = renderBeatMatch(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate, stemsA = stemsA, stemsB = stemsB, notes = notes)
                transitionStereo = res.first
                handoffBMs = res.second
            }
            DjBridgeStyle.OutroLoopMix -> {
                val res = renderOutroLoopMix(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate, stemsA)
                transitionStereo = res.first
                handoffBMs = res.second
            }
            DjBridgeStyle.DropSwap -> {
                val res = renderDropSwap(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate)
                transitionStereo = res.first
                handoffBMs = res.second
            }
            DjBridgeStyle.VocalCarryover -> {
                val res = renderVocalCarryover(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate, stemsA?.let { withShiftedVoice(it, effectiveSpec, sliceAOriginMs) }, stemsB, notes)
                transitionStereo = res.first
                handoffBMs = res.second
            }
            DjBridgeStyle.ClubMashup -> {
                val res = renderClubMashup(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate, stemsA?.let { withShiftedVoice(it, effectiveSpec, sliceAOriginMs) }, stemsB, notes)
                transitionStereo = res.first
                handoffBMs = res.second
            }
            DjBridgeStyle.WashOutFade -> {
                val res = renderWashOutFade(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate)
                transitionStereo = res.first
                handoffBMs = res.second
            }
            DjBridgeStyle.BrakeCut -> {
                val res = renderBrakeCut(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate)
                transitionStereo = res.first
                handoffBMs = res.second
            }
            DjBridgeStyle.EnergyDropCut -> {
                val res = renderEnergyDropCut(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate)
                transitionStereo = res.first
                handoffBMs = res.second
            }
            DjBridgeStyle.FilterEcho -> {
                val res = renderFilterEcho(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate)
                transitionStereo = res.first
                handoffBMs = res.second
            }
            DjBridgeStyle.SmartFade -> {
                val res = renderSmartFade(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate, smartFadeLock)
                transitionStereo = res.first
                handoffBMs = res.second
            }
            DjBridgeStyle.OutroTail -> {
                val res = renderOutroTail(effectiveSpec, sliceA, sliceAOriginMs, sliceB, sliceBOriginMs, gainA, mixInGain, sampleRate, notes)
                transitionStereo = res.first
                handoffBMs = res.second
            }
        }

        // Empalmes con continuidad de fase al entrar y salir de la transición.

        val postFrames = ((spec.postRollMs / 1000.0) * sampleRate).roundToInt().coerceAtLeast(sampleRate / 2)
        val postBStartFrame = (((handoffBMs - sliceBOriginMs) / 1000.0) * sampleRate).roundToInt()
        val availableB = (sliceB.size / 2 - postBStartFrame).coerceAtLeast(0)
        val actualPostFrames = min(postFrames, availableB).coerceAtLeast(1)
        val postRoll = DjDsp.sliceStereo(sliceB, postBStartFrame, actualPostFrames)
        // Rampa suave de volumen en los primeros 600 ms del post-roll desde mixInGain hasta gainB exacto.
        val rampFrames = min(actualPostFrames, (0.60 * sampleRate).roundToInt())
        for (f in 0 until actualPostFrames) {
            val t = if (f < rampFrames) smoothStep(f.toFloat() / rampFrames) else 1f
            val g = mixInGain + (gainB - mixInGain) * t
            postRoll[f * 2] *= g
            postRoll[f * 2 + 1] *= g
        }

        val transFrames = transitionStereo.size / 2
        // Limitar picos in-place sobre la transición (donde se suman A+B) guardando solo los 120 ms de borde (~92 KB)
        // en vez de duplicar todo `transitionStereo` (~23 MB en Club largo).
        val limBlend = min(transFrames / 4, (0.12 * sampleRate).roundToInt())
        val headOrig = if (limBlend > 16) transitionStereo.copyOfRange(0, limBlend * 2) else null
        val tailOrig = if (limBlend > 16) transitionStereo.copyOfRange((transFrames - limBlend) * 2, transFrames * 2) else null
        val limitedTrans = DjDsp.truePeakLimiterStereo(transitionStereo, sampleRate, ceilingDb = -0.8, inPlace = true)
        if (limBlend > 16 && headOrig != null && tailOrig != null) {
            for (f in 0 until limBlend) {
                val u = smoothStep(f.toFloat() / limBlend)
                val invU = 1f - u
                val f2 = f * 2
                limitedTrans[f2] = headOrig[f2] * invU + limitedTrans[f2] * u
                limitedTrans[f2 + 1] = headOrig[f2 + 1] * invU + limitedTrans[f2 + 1] * u
                val e = transFrames - 1 - f
                val e2 = e * 2
                val t2 = (limBlend - 1 - f) * 2
                limitedTrans[e2] = tailOrig[t2] * invU + limitedTrans[e2] * u
                limitedTrans[e2 + 1] = tailOrig[t2 + 1] * invU + limitedTrans[e2 + 1] * u
            }
        }
        val totalFrames = preRollFrames + transFrames + actualPostFrames
        val merged = FloatArray(totalFrames * 2)
        System.arraycopy(preRoll, 0, merged, 0, preRoll.size)
        System.arraycopy(limitedTrans, 0, merged, preRollFrames * 2, limitedTrans.size)
        System.arraycopy(postRoll, 0, merged, (preRollFrames + transFrames) * 2, postRoll.size)

        // Alisado de empalme de 22 ms en preRoll->transición y transición->postRoll para evitar saltos de fase o nivel.
        smoothSpliceSeam(merged, preRollFrames, sampleRate)
        smoothSpliceSeam(merged, preRollFrames + transFrames, sampleRate)
        // Protección suave final solo contra clipping extremo (> 0,975) sin alterar la dinámica de preRoll/postRoll.
        for (i in merged.indices) {
            merged[i] = DjDsp.softClipAbove(merged[i], knee = 0.975f, maxCeiling = 0.995f)
        }
        val postMsExact = (actualPostFrames * 1000.0 / sampleRate).roundToLong()

        // Lo que de verdad lleva el WAV (para `oto.mix` y el cambio audible): velocidad de B y fase aplicadas, no las
        // pedidas. Antes «velocidad B» repetía el ratio del plan aunque el estilo lo ignorase.
        val applied = appliedTempoRatio(spec, smartFadeLock)
        val appliedShift = if (dualBeatStyle || filterEchoBeatAligned || smartFadeLock) {
            refinedShiftMs.coerceIn(-420.0, 800.0)
        } else 0.0
        val reportedSpec = effectiveSpec.copy(
            tempoMatchRatio = applied,
            kickShiftMs = appliedShift,
            beatAligned = if (spec.style == DjBridgeStyle.SmartFade && spec.beatAligned != null) smartFadeLock else effectiveSpec.beatAligned,
        )

        return RenderedDjBridge(
            stereoPcm = merged,
            sampleRate = sampleRate,
            totalFrames = totalFrames,
            preRollFrames = preRollFrames,
            dryBStartOffsetFrames = preRollFrames + transFrames,
            handoffBTrackMs = handoffBMs,
            endBTrackMs = handoffBMs + postMsExact,
            spec = reportedSpec,
            note = notes.joinToString("; "),
        )
    }

    /**
     * Si el puente usa stems: los estilos que el plan marca con [DjBridgeSpec.useStems] y, además, el cuadre de beats
     * (`BeatMatchLongMix`), que con stems relevar las voces sin que canten A y B a la vez (Iago, 11/12: «silenciar
     * voces durante la transición sería bueno para todos los cuadres de beats»). Sin stems, ese cuadre recorta la voz
     * con EQ como siempre.
     */
    fun wantsStems(spec: DjBridgeSpec): Boolean = spec.useStems || spec.style == DjBridgeStyle.BeatMatchLongMix

    /**
     * Ventanas (ms de cada canción) que separa [separateTransitionStems]: A y, si el estilo la usa, B. Solo el tramo que
     * se oye mezclado: A desde que empieza a salir hasta que se va; B desde su entrada (con la corrección de fase
     * posible) hasta el final del cruce. La vuelta de tempo y el tramo seco de B ya no usan stems (B suena entera), así
     * que no se separan (antes: +1,2 s y la vuelta entera, ~1 trozo de 5,9 s más por mezcla). [STEM_WINDOW_MARGIN_MS] a
     * cada lado para que los bordes del STFT no caigan en lo que suena.
     */
    fun transitionStemWindows(spec: DjBridgeSpec): Pair<LongRange, LongRange?> {
        val aStartMs = if (spec.stemRole == StemTransitionRole.VocalLoopAOverB && spec.loopCellStartMs >= 0L) {
            spec.loopCellStartMs
        } else if (spec.style == DjBridgeStyle.ClubMashup && spec.pulseLoopFromMs >= 0L && spec.loopCellStartMs >= 0L) {
            // Pulso continuo: la celda que se repite puede quedar antes del cruce y es instrumental de A.
            min(spec.cueOutStartMs, spec.loopCellStartMs)
        } else {
            spec.cueOutStartMs
        }
        val aEndMs = if (spec.stemRole == StemTransitionRole.VocalLoopAOverB && spec.loopCellMs > 0L) {
            aStartMs + spec.loopCellMs + 400L
        } else {
            max(spec.cueOutEndMs, spec.cueOutStartMs + (spec.transitionDurationMs * outgoingRatio(spec)).roundToLong())
        }
        val windowA = (aStartMs - STEM_WINDOW_MARGIN_MS)..(aEndMs + STEM_WINDOW_MARGIN_MS)
        // El relevo largo de Club (eco de más de [DjBridgePlanner.ECHO_THROW_LONG_PICKUP_MS]) separa también la cola de B:
        // B entra sin su voz mientras suena el eco de A (ronda 48, «voces que chocan»).
        val relayB = spec.stemRole == StemTransitionRole.VocalEchoThrowA &&
            spec.cueOutEndMs - spec.cueOutStartMs > DjBridgePlanner.ECHO_THROW_LONG_PICKUP_MS
        if (relayB) {
            val tailMs = (spec.transitionDurationMs - (spec.cueOutEndMs - spec.cueOutStartMs)).coerceAtLeast(2_000L)
            return windowA to (spec.entryInMs - STEM_WINDOW_MARGIN_MS)..(spec.entryInMs + tailMs + STEM_WINDOW_MARGIN_MS)
        }
        val needsB = spec.stemRole != StemTransitionRole.VocalLoopAOverB &&
            spec.stemRole != StemTransitionRole.VocalEchoThrowA
        if (!needsB) return windowA to null
        // Misma corrección de fase que acepta el render (`refinedShiftMs` acotado a [-420, 800] y al rango del plan).
        val shiftLo = max(-420L, spec.kickShiftRangeMs?.first ?: -420L)
        val shiftHi = min(800L, spec.kickShiftRangeMs?.last ?: 800L).coerceAtLeast(shiftLo)
        val bSpanMs = (spec.transitionDurationMs * beatMatchRatio(spec)).roundToLong()
        val windowB = (spec.entryInMs + shiftLo - STEM_WINDOW_MARGIN_MS)..(spec.entryInMs + shiftHi + bSpanMs + STEM_WINDOW_MARGIN_MS)
        return windowA to windowB
    }

    /** Margen de cada ventana de stems (antes 650 ms; el borde lo cuida ya el relleno reflejado del STFT). */
    private const val STEM_WINDOW_MARGIN_MS = 400L

    /**
     * Separa con IA **solo las ventanas de [transitionStemWindows]** dentro de `sliceA`/`sliceB` y las reubica alineadas
     * en `SeparatedStems` del tamaño de cada slice (fuera de la ventana, `instrumental = slice` y `vocals = 0`).
     * [timeoutMs] es el plazo de **las dos** separaciones juntas (antes cada una tenía el suyo y A+B podían tardar el
     * doble de lo previsto); B no se separa si A no llegó. Resultado en la caché del separador con [cacheKeyBase]: una
     * llamada anterior con las mismas ventanas (separación adelantada) devuelve los stems al momento.
     */
    suspend fun separateTransitionStems(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        sliceAOriginMs: Long,
        sliceB: FloatArray,
        sliceBOriginMs: Long,
        sampleRate: Int,
        separator: StemSeparator,
        cacheKeyBase: String,
        timeoutMs: Long = 10_000L,
        trackIdA: String? = null,
        trackIdB: String? = null,
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): Pair<SeparatedStems?, SeparatedStems?> {
        val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
        val (windowA, windowB) = transitionStemWindows(spec)
        val keyA = if (!trackIdA.isNullOrBlank()) {
            io.github.iaguito22.oto.dj.stems.StemDiskCache.windowKey(trackIdA, windowA.first, windowA.last)
        } else {
            "${cacheKeyBase}_A_${windowA.first}_${windowA.last}"
        }
        val keyB = windowB?.let { w ->
            if (!trackIdB.isNullOrBlank()) {
                io.github.iaguito22.oto.dj.stems.StemDiskCache.windowKey(trackIdB, w.first, w.last)
            } else {
                "${cacheKeyBase}_B_${w.first}_${w.last}"
            }
        }
        val chunksA = StemTiming.chunksFor(windowA.last - windowA.first).coerceAtLeast(1)
        val chunksB = windowB?.let { StemTiming.chunksFor(it.last - it.first).coerceAtLeast(1) } ?: 0
        val totalChunks = (chunksA + chunksB).coerceAtLeast(1)
        onProgress?.invoke(0, totalChunks)

        suspend fun separateWindow(
            slice: FloatArray,
            originMs: Long,
            window: LongRange,
            key: String,
            chunkOffset: Int,
            expectedChunks: Int,
        ): SeparatedStems? {
            val totalFrames = slice.size / 2
            if (totalFrames <= 0) return null
            val fStart = (((window.first - originMs) / 1000.0) * sampleRate).roundToInt().coerceIn(0, totalFrames)
            val fEnd = (((window.last - originMs) / 1000.0) * sampleRate).roundToInt().coerceIn(fStart, totalFrames)
            val winFrames = fEnd - fStart
            if (winFrames < sampleRate / 4) return null
            val leftMs = (deadlineNs - System.nanoTime()) / 1_000_000L
            if (leftMs < 1_000L) return null
            val sub = DjDsp.sliceStereo(slice, fStart, winFrames)
            val sep = runCatching {
                separator.separateWithProgress(
                    stereoPcm = sub,
                    sampleRate = sampleRate,
                    cacheKey = key,
                    timeoutMs = leftMs,
                    onChunkProgress = onProgress?.let { cb ->
                        { done, total ->
                            val scaled = if (total > 0) (done * expectedChunks) / total else done
                            cb((chunkOffset + scaled).coerceIn(0, totalChunks), totalChunks)
                        }
                    },
                )
            }.getOrNull() ?: return null
            val aligned = alignStemsToSampleRate(sep, sampleRate)
            val copyFrames = minOf(winFrames, aligned.vocals.size / 2, aligned.instrumental.size / 2)
            val fullVoc = FloatArray(slice.size)
            val fullInst = slice.copyOf()
            System.arraycopy(aligned.vocals, 0, fullVoc, fStart * 2, copyFrames * 2)
            System.arraycopy(aligned.instrumental, 0, fullInst, fStart * 2, copyFrames * 2)
            return SeparatedStems(vocals = fullVoc, instrumental = fullInst, sampleRate = sampleRate)
        }

        val stemsA = separateWindow(sliceA, sliceAOriginMs, windowA, keyA, chunkOffset = 0, expectedChunks = chunksA)
        currentCoroutineContext().ensureActive()
        val stemsB = if (windowB != null && keyB != null && stemsA != null) {
            separateWindow(sliceB, sliceBOriginMs, windowB, keyB, chunkOffset = chunksA, expectedChunks = chunksB)
        } else null
        currentCoroutineContext().ensureActive()
        return stemsA to stemsB
    }

    /** Claves de caché de las ventanas de stems de [spec] cuando se conocen [trackIdA] y [trackIdB]. */
    fun transitionStemCacheKeys(
        spec: DjBridgeSpec,
        trackIdA: String,
        trackIdB: String,
    ): Pair<String, String?> {
        val (windowA, windowB) = transitionStemWindows(spec)
        val keyA = io.github.iaguito22.oto.dj.stems.StemDiskCache.windowKey(trackIdA, windowA.first, windowA.last)
        val keyB = windowB?.let { io.github.iaguito22.oto.dj.stems.StemDiskCache.windowKey(trackIdB, it.first, it.last) }
        return keyA to keyB
    }

    /** Tiempo estimado de [separateTransitionStems] para [spec] descontando las ventanas ya cacheadas en [separator]. */
    fun estimateTransitionStemsMs(
        spec: DjBridgeSpec,
        msPerChunk: Long,
        separator: StemSeparator? = null,
        trackIdA: String? = null,
        trackIdB: String? = null,
        sampleRate: Int = 48_000,
    ): Long {
        val (a, b) = transitionStemWindows(spec)
        val windows = buildList {
            val cachedA = separator != null && !trackIdA.isNullOrBlank() &&
                separator.hasCached(io.github.iaguito22.oto.dj.stems.StemDiskCache.windowKey(trackIdA, a.first, a.last), sampleRate)
            if (!cachedA) add(a.last - a.first)
            if (b != null) {
                val cachedB = separator != null && !trackIdB.isNullOrBlank() &&
                    separator.hasCached(io.github.iaguito22.oto.dj.stems.StemDiskCache.windowKey(trackIdB, b.first, b.last), sampleRate)
                if (!cachedB) add(b.last - b.first)
            }
        }
        return StemTiming.estimateMs(windows, msPerChunk)
    }

    /**
     * 3. `energy_drop_cut`, versión suave (11/12; Iago: «feo y brusco»). Medido en la escucha: el corte de antes apagaba A en
     * 200 ms, ahogaba su cola a −36 dB y dejaba ~1 s de aire muerto (hasta −90 dB) antes de que B entrase de golpe (+50 dB en
     * 25 ms). Ahora: A baja en su último pulso; su eco y reverb (a tempo, sin ahogarlos) llenan el hueco y se apagan solos;
     * B asoma como un riser de filtro que ya sube durante el hueco y entra en su «1» un poco por debajo para no golpear.
     * Sin sonido a −100 dB y sin escalones de más de ~15 dB. Sin oír.
     */
    /** Cuánto baja A antes del corte con eco: [DjBridgeSpec.exitFadeMs] o, si es 0, [defaultExitFadeMs]. */
    internal fun exitFadeMs(spec: DjBridgeSpec): Long {
        val default = defaultExitFadeMs(spec.bpmA, spec.pickupMs)
        return if (spec.exitFadeMs > 0L) min(spec.exitFadeMs, default) else default
    }

    /** ~0,75 pulsos de A (nunca menos de 300 ms), sin pasar del pulso de arranque (`pickupMs`, mínimo 250 ms). */
    internal fun defaultExitFadeMs(bpmA: Double, pickupMs: Long): Long {
        val beatMs = if (bpmA > 20.0) 60_000.0 / bpmA else 500.0
        return min(pickupMs.coerceAtLeast(250L), max(300L, (beatMs * 0.75).roundToLong()))
    }

    /**
     * Si el fundido suave va a tempo: lo pide el plan (`beatAligned = true`, que solo pone tras comprobar bombo al pulso
     * en las dos y el límite de estiramiento según la voz de B), con los dos tempos, dentro del 8 % y con un ratio
     * coherente con esos tempos (un plan incoherente no se fuerza: sonaría a golpes desfasados). Sin el dato, nunca.
     */
    internal fun smartFadeTempoLocked(spec: DjBridgeSpec): Boolean {
        if (spec.style != DjBridgeStyle.SmartFade || spec.beatAligned != true) return false
        if (spec.bpmA <= 20.0 || spec.bpmB <= 20.0 || spec.transitionDurationMs <= 0L) return false
        if (DjTempoMatch.stretchPct(spec.tempoMatchRatio) > DjTempoMatch.MAX_STRETCH_INSTRUMENTAL_PCT) return false
        val expected = DjHarmonic.bpmRelation(spec.bpmA, spec.bpmB).ratioOutOverIn * outgoingRatio(spec)
        return abs(spec.tempoMatchRatio / expected - 1.0) <= LOCK_RATIO_TOLERANCE
    }

    /** Diferencia máxima entre el ratio del plan y el de sus BPM para fiarse de él (0,6 %: ~36 ms en 6 s a 120 BPM). */
    private const val LOCK_RATIO_TOLERANCE = 0.006

    /** Velocidad de B que el renderizado aplica de verdad en cada estilo (1 si no la estira). */
    internal fun appliedTempoRatio(spec: DjBridgeSpec, smartFadeLock: Boolean): Double {
        val r = when (spec.style) {
            DjBridgeStyle.VocalCarryover -> if (spec.stemRole == StemTransitionRole.VocalEchoThrowA) 1.0 else beatMatchRatio(spec)
            DjBridgeStyle.OutroLoopMix -> if (spec.stemRole == StemTransitionRole.VocalLoopAOverB) 1.0 else beatMatchRatio(spec)
            DjBridgeStyle.BeatMatchLongMix,
            DjBridgeStyle.ClubMashup -> beatMatchRatio(spec)
            DjBridgeStyle.DropSwap -> if (spec.beatAligned != false) beatMatchRatio(spec) else 1.0
            DjBridgeStyle.LyricLoopCut -> if (spec.lyricLoop != null) beatMatchRatio(spec) else filterEchoRatio(spec)
            DjBridgeStyle.FilterEcho -> filterEchoRatio(spec)
            DjBridgeStyle.SmartFade -> if (smartFadeLock) beatMatchRatio(spec) else 1.0
            DjBridgeStyle.EnergyDropCut, DjBridgeStyle.OutroTail,
            DjBridgeStyle.WashOutFade, DjBridgeStyle.BrakeCut -> 1.0
        }
        return if (DjTempoMatch.isStretched(r)) r else 1.0
    }
}
