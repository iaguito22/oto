package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.dj.stems.StemSeparator
import io.github.iaguito22.oto.dj.stems.StemTiming
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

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
            DjDsp.kickPhaseShiftMs(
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

    private fun renderOutroTail(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        originA: Long,
        sliceB: FloatArray,
        originB: Long,
        gainA: Float,
        gainB: Float,
        sr: Int,
        notes: MutableList<String>? = null,
    ): Pair<FloatArray, Long> {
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
                val enter = smoothStep((sinceFirstSample.toFloat() / edge).coerceIn(0f, 1f))
                mixed[(incomingOffset + i) * 2 + channel] += dryB[i * 2 + channel] * gainB * enter
            }
        }
        return mixed to (spec.entryInMs + bMs + ((earlierFit + skipB) * 1000.0 / sr).roundToLong())
    }

    /** 1. `lyric_loop`: repetición rítmica 1.0x fiel al pulso (sin chipmunk) + filtro progresivo + cola ping-pong sobre B. */
    private fun renderLyricLoop(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        originA: Long,
        sliceB: FloatArray,
        originB: Long,
        gainA: Float,
        gainB: Float,
        sr: Int,
    ): Pair<FloatArray, Long> {
        val lp = spec.lyricLoop ?: return renderFilterEcho(spec, sliceA, originA, sliceB, originB, gainA, gainB, sr)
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
            val block = DjDsp.sliceStereo(sliceA, srcStart, nominal)
            scaleStereoInPlace(block, gainA)
            if (idx > 0) {
                val cfPre = min(crossFrames, min(srcStart, cursor))
                if (cfPre > 16) {
                    val preLead = DjDsp.sliceStereo(sliceA, srcStart - cfPre, cfPre)
                    scaleStereoInPlace(preLead, gainA)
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
            cursor += nominal
        }

        // Filtro progresivo 12 dB/oct (HPF 115->460 Hz y LPF suave 13.8k->8.4k Hz) con precalentamiento previo al loop.
        val warmFrames = min((0.18 * sr).roundToInt(), unitStart)
        val warmBuf = FloatArray((warmFrames + loopFrames) * 2)
        if (warmFrames > 0) {
            val preA = DjDsp.sliceStereo(sliceA, unitStart - warmFrames, warmFrames)
            scaleStereoInPlace(preA, gainA)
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
        val hpWarm = DjDsp.svfSweepStereo(warmBuf, sr, hpfHz, highpass = true, resonance = 0.78f, steep24Db = false)
        val lpWarm = DjDsp.svfSweepStereo(hpWarm, sr, lpfHz, highpass = false, resonance = 0.72f, steep24Db = false)
        val loopFiltered = DjDsp.sliceStereo(lpWarm, warmFrames, loopFrames)

        // Entrada de B con la frase compartida sincronizada a tempo (`tempoMatchRatio`) y relevo suave al tramo seco final.
        val ratio = beatMatchRatio(spec)
        val inStartFrame = (((lp.inEntryMs - originB) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
        val phraseLeadFrames = max(((lp.inPhraseEndMs - lp.inEntryMs) / 1000.0 * sr).roundToInt(), (1.1 * sr).roundToInt())
        // Tras la frase compartida B ya suena sola: vuelve a 1× en beats (ver `DjTempoMatch.returnGlideMs`).
        val tailLeadFrames = max(
            (1.6 * sr).roundToInt(),
            ((DjTempoMatch.returnGlideSourceMs(spec.bpmA, ratio) / 1000.0) * sr).roundToInt(),
        )
        val rawNeededB = phraseLeadFrames + tailLeadFrames
        val rawB = DjDsp.sliceStereo(sliceB, inStartFrame, rawNeededB)
        scaleStereoInPlace(rawB, gainB)
        val stretchedB = if (DjTempoMatch.isStretched(ratio)) {
            val speedB = FloatArray(rawB.size / 2) { i ->
                if (i < phraseLeadFrames) {
                    ratio.toFloat()
                } else {
                    val u = ((i - phraseLeadFrames).toFloat() / max(1, tailLeadFrames - 1)).coerceIn(0f, 1f)
                    (ratio + (1.0 - ratio) * smoothStep(u)).toFloat()
                }
            }
            DjDsp.timeStretchStereo(rawB, sr, speedB)
        } else {
            rawB
        }
        val bFrames = stretchedB.size / 2

        val seamOverlap = minOf((0.012 * sr).roundToInt(), loopFrames / 10, bFrames / 10).coerceAtLeast(32)
        val bStartInOut = loopFrames - seamOverlap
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
                else -> 0.34f * (1f - smoothStep(((i - loopFrames).toFloat() / tailDecayFrames).coerceIn(0f, 1f)))
            }
        }
        val echoDelay = (beatMs * 0.5).coerceIn(180.0, 480.0)
        val echo = DjDsp.pingPongDelayStereo(paddedLoop, sr, echoDelay, echoFb, sendEcho, echoWet)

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
                else -> 0.14f * (1f - smoothStep(((i - loopFrames).toFloat() / revDecayFrames).coerceIn(0f, 1f)))
            }
        }
        val rev = DjDsp.stereoReverb(paddedLoop, sr, sendRev, wetRev, roomSize = 0.42f)

        val out = FloatArray(total * 2)
        for (i in 0 until loopFrames) {
            val tailFade = if (i >= bStartInOut) {
                val u = (i - bStartInOut).toFloat() / seamOverlap
                cos(u * PI * 0.5).toFloat()
            } else 1f
            out[i * 2] = loopFiltered[i * 2] * tailFade
            out[i * 2 + 1] = loopFiltered[i * 2 + 1] * tailFade
        }
        for (i in 0 until total) {
            out[i * 2] += echo[i * 2] + rev[i * 2]
            out[i * 2 + 1] += echo[i * 2 + 1] + rev[i * 2 + 1]
        }
        for (i in 0 until bFrames) {
            val gIn = if (i < seamOverlap) sin((i.toFloat() / seamOverlap) * PI * 0.5).toFloat() else 1f
            val dst = bStartInOut + i
            if (dst < total) {
                out[dst * 2] += stretchedB[i * 2] * gIn
                out[dst * 2 + 1] += stretchedB[i * 2 + 1] * gIn
            }
        }
        val handoffBMs = if (DjTempoMatch.isStretched(ratio)) {
            blendContinuityHandoffB(
                out = out,
                total = total,
                bFrames = bFrames,
                sliceB = sliceB,
                approxEndFrameB = inStartFrame + rawB.size / 2,
                originB = originB,
                gainB = gainB,
                minHandoffMs = lp.inEntryMs,
                sr = sr,
            )
        } else {
            val bConsumedMs = ((bFrames * 1000.0) / sr).roundToLong()
            lp.inEntryMs + bConsumedMs
        }
        return out to handoffBMs
    }

    /** 2. `beat_mix`: A intacta a 1.0x + B a tempo constante durante el cruce + swap constante de graves al beat 8 + planeo solo de B. */
    private fun renderBeatMatch(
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
            DjDsp.vocalCarveStereo(midARaw, sr, depth)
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
            DjDsp.timeStretchStereo(rawB, sr, speedB)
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
            DjDsp.vocalCarveStereo(midBRaw, sr, depth)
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
        val glued = DjDsp.glueCompressStereo(mixOverlay, sr, thresholdDb = -2.5, ratio = 1.6, inPlace = true)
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
        val glued = DjDsp.glueCompressStereo(overlay, sr, thresholdDb = -2.5, ratio = 1.6, inPlace = true)
        System.arraycopy(glued, 0, out, 0, glued.size)
        smoothSpliceSeam(out, overlayFrames, sr)
        val handoffMs = blendContinuityHandoffB(out, total, bFrames, sliceB, entryBFrame + rawBFrames, originB, gainB, spec.entryInMs, sr)
        return out to handoffMs
    }

    /** Alinea el tramo final de B estirado con [sliceB] seco mediante correlación y aplica un micro-crossfade de 12 ms. */
    private fun blendContinuityHandoffB(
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

    private fun renderEnergyDropCut(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        originA: Long,
        sliceB: FloatArray,
        originB: Long,
        gainA: Float,
        gainB: Float,
        sr: Int,
    ): Pair<FloatArray, Long> {
        val pickupFrames = ((spec.pickupMs.coerceAtLeast(250L) / 1000.0) * sr).roundToInt()
        val silenceFrames = ((spec.silenceMs.coerceIn(160L, 3_200L) / 1000.0) * sr).roundToInt()
        val dropLeadFrames = (0.75 * sr).roundToInt()
        val beatMs = if (spec.bpmA > 20.0) 60_000.0 / spec.bpmA else 500.0
        fun ms(v: Double) = ((v / 1000.0) * sr).roundToInt()

        val cutFrame = pickupFrames
        val dropFrame = pickupFrames + silenceFrames
        val totalFrames = dropFrame + dropLeadFrames

        val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
        val rawA = DjDsp.sliceStereo(sliceA, startAFrame, pickupFrames)
        scaleStereoInPlace(rawA, gainA)

        val out = FloatArray(totalFrames * 2)
        // A baja en su último pulso (cos² de ~0,75 pulsos, nunca menos de 300 ms): no es un cuchillo ni se apaga en 200 ms.
        // Si su última palabra acaba tarde, el plan la acorta (`exitFadeMs`) para no bajar encima de ella.
        val exitFade = min(pickupFrames, ms(exitFadeMs(spec).toDouble())).coerceAtLeast(64)
        for (i in 0 until pickupFrames) {
            val env = if (i >= pickupFrames - exitFade) {
                val u = smoothStep((i - (pickupFrames - exitFade)).toFloat() / exitFade)
                cos(u * PI * 0.5).toFloat()
            } else 1f
            out[i * 2] = rawA[i * 2] * env
            out[i * 2 + 1] = rawA[i * 2 + 1] * env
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
        val echoWet = DjDsp.pingPongDelayStereo(fxIn, sr, echoDelayMs, fbEnv, sendEnv, wetOne)
        val revWet = DjDsp.stereoReverb(fxIn, sr, sendEnv, wetOne, roomSize = spec.reverbRoom.coerceIn(0.40f, 0.56f))

        val entryBFrame = (((spec.entryInMs - originB) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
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
                cos(smoothStep(u) * PI * 0.5).toFloat()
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

        val rawB = DjDsp.sliceStereo(sliceB, entryBFrame, dropLeadFrames)
        scaleStereoInPlace(rawB, gainB)

        if (hasContinuousRiser) {
            val seamFrames = min(dropLeadFrames / 4, ms(18.0)).coerceAtLeast(32)
            val warmRiser = min(ms(80.0), entryBFrame - riserFrames)
            val totalRiserBuf = warmRiser + riserFrames + seamFrames
            val rawRiserFull = DjDsp.sliceStereo(sliceB, entryBFrame - riserFrames - warmRiser, totalRiserBuf)
            scaleStereoInPlace(rawRiserFull, gainB)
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
            val sweptRiser = DjDsp.svfSweepStereo(rawRiserFull, sr, riseHz, highpass = false, resonance = 0.72f, steep24Db = false)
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
            val sweptHead = DjDsp.svfSweepStereo(headB, sr, lpfHz, highpass = false, resonance = 0.72f, steep24Db = false)
            for (i in 0 until rawB.size / 2) {
                val rawMix = if (i < atk) smoothStep(((i.toFloat() / atk) - 0.55f) / 0.45f) else 1f
                val bL = if (i < atk) sweptHead[i * 2] * (1f - rawMix) + rawB[i * 2] * rawMix else rawB[i * 2]
                val bR = if (i < atk) sweptHead[i * 2 + 1] * (1f - rawMix) + rawB[i * 2 + 1] * rawMix else rawB[i * 2 + 1]
                val up = smoothStep((i.toFloat() / max(1, swellFrames)).coerceIn(0f, 1f))
                val attack = if (i < attackIn) sin(smoothStep(i.toFloat() / attackIn) * PI * 0.5).toFloat() else 1f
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
    private fun renderFilterEcho(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        originA: Long,
        sliceB: FloatArray,
        originB: Long,
        gainA: Float,
        gainB: Float,
        sr: Int,
    ): Pair<FloatArray, Long> {
        val durFrames = (((spec.transitionDurationMs / 1000.0) * sr).roundToInt()).coerceIn(sr * 2, sr * 12)
        val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt()
        val warmFrames = min((0.35 * sr).roundToInt(), max(0, startAFrame))
        val rawAWithWarm = DjDsp.sliceStereo(sliceA, startAFrame - warmFrames, warmFrames + durFrames)
        scaleStereoInPlace(rawAWithWarm, gainA)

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
        val filteredFull = DjDsp.svfSweepStereo(rawAWithWarm, sr, hpfHz, highpass = true, resonance = 0.76f, steep24Db = false)
        val filteredA = DjDsp.sliceStereo(filteredFull, warmFrames, durFrames)

        val tempoMatched = echoBeatAligned(spec)

        val bStartIdx = filterEchoBStartFrames(spec, durFrames, tempoMatched, sr)
        val tailOutFrames = (1.8 * sr).roundToInt()
        val targetOutBFrames = (durFrames - bStartIdx) + tailOutFrames
        // Con B estirada: tempo constante mientras suena A (si no, se desfasan) y vuelta a 1× ya sola.
        val glideOutFrames = ((DjTempoMatch.renderedGlideMs(spec.bpmA, spec.tempoMatchRatio) / 1000.0) * sr).roundToInt()
        val shiftBMs = if (tempoMatched) spec.kickShiftMs.coerceIn(-420.0, 800.0) else 0.0
        val entryBFrame = (((spec.entryInMs + shiftBMs - originB).coerceAtLeast(0.0) / 1000.0) * sr).roundToInt()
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
            val sliceRawB = DjDsp.sliceStereo(sliceB, entryBFrame, overlapRawB + glideRawB + dryTailRawB)
            scaleStereoInPlace(sliceRawB, gainB)
            val nRawB = sliceRawB.size / 2
            val speedB = FloatArray(nRawB) { i ->
                when {
                    i < overlapRawB -> ratio.toFloat()
                    i < overlapRawB + glideRawB -> {
                        val u = smoothStep(((i - overlapRawB).toFloat() / max(1, glideRawB - 1)).coerceIn(0f, 1f))
                        (ratio + (1.0 - ratio) * u).toFloat()
                    }
                    else -> 1.0f
                }
            }
            rawB = DjDsp.timeStretchStereo(sliceRawB, sr, speedB)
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
            val lpfFiltered = DjDsp.svfSweepStereo(rawB, sr, lpfHz, highpass = false, resonance = 0.72f, steep24Db = false)
            val seam = min(bFrames - openFrames, (0.025 * sr).roundToInt())
            System.arraycopy(lpfFiltered, 0, bSwept, 0, openFrames * 2)
            for (k in 0 until seam) {
                val u = smoothStep(k.toFloat() / max(1, seam))
                val idx = openFrames + k
                bSwept[idx * 2] = lpfFiltered[idx * 2] * (1f - u) + rawB[idx * 2] * u
                bSwept[idx * 2 + 1] = lpfFiltered[idx * 2 + 1] * (1f - u) + rawB[idx * 2 + 1] * u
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
                    smoothStep(((p - 0.16f) / 0.56f).coerceIn(0f, 1f)) * (1f - 0.35f * smoothStep(((p - 0.78f) / 0.22f).coerceIn(0f, 1f)))
                } else {
                    smoothStep(((p - 0.18f) / 0.26f).coerceIn(0f, 1f)) * (1f - 0.35f * smoothStep(((p - 0.54f) / 0.24f).coerceIn(0f, 1f)))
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
                    smoothStep(((p - 0.16f) / 0.28f).coerceIn(0f, 1f)) * wetPeak
                } else {
                    val tFrac = ((i - durFrames).toFloat() / tailSpan).coerceIn(0f, 1f)
                    (1f - smoothStep(tFrac)) * wetPeak
                }
            }
            DjDsp.pingPongDelayStereo(filteredPadded, sr, spec.echoDelayMs, fbEnvFull, sendEnvFull, wetEnvFull)
        } else null

        val reverbWetFull = FloatArray(total) { i ->
            if (i < durFrames) {
                val p = i.toFloat() / max(1, durFrames - 1)
                smoothStep(((p - 0.18f) / 0.32f).coerceIn(0f, 1f)) * 0.15f
            } else {
                val tFrac = ((i - durFrames).toFloat() / tailSpan).coerceIn(0f, 1f)
                (1f - smoothStep(tFrac)) * 0.15f
            }
        }
        val reverb = DjDsp.stereoReverb(filteredPadded, sr, sendEnvFull, reverbWetFull, roomSize = spec.reverbRoom.coerceIn(0.32f, 0.48f))

        val out = FloatArray(total * 2)
        for (i in 0 until total) {
            if (i < durFrames) {
                val p = i.toFloat() / max(1, durFrames - 1)
                val dryA = if (tempoMatched) {
                    cos(smoothStep(p) * PI * 0.5).toFloat()
                } else {
                    1f - smoothStep(((p - 0.14f) / 0.44f).coerceIn(0f, 1f))
                }
                out[i * 2] += filteredA[i * 2] * dryA
                out[i * 2 + 1] += filteredA[i * 2 + 1] * dryA
            }
            if (echo != null && i * 2 + 1 < echo.size) {
                out[i * 2] += echo[i * 2]
                out[i * 2 + 1] += echo[i * 2 + 1]
            }
            if (i * 2 + 1 < reverb.size) {
                out[i * 2] += reverb[i * 2]
                out[i * 2 + 1] += reverb[i * 2 + 1]
            }
        }
        for (i in 0 until bFrames) {
            val gB = if (tempoMatched) {
                if (bStartIdx + i < durFrames) {
                    val p = (bStartIdx + i).toFloat() / max(1, durFrames - 1)
                    sin(smoothStep(((p - 0.06f) / 0.84f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
                } else 1f
            } else {
                val fadeLen = min(bFrames, ((durFrames - bStartIdx) * 0.72f).roundToInt()).coerceAtLeast(sr / 3)
                if (i < fadeLen) sin(smoothStep(i.toFloat() / fadeLen) * PI * 0.5).toFloat() else 1f
            }
            val dst = bStartIdx + i
            out[dst * 2] += bSwept[i * 2] * gB
            out[dst * 2 + 1] += bSwept[i * 2 + 1] * gB
        }
        val handoffMs = if (useRatio && bStartIdx + bFrames >= total && bFrames > sr / 2) {
            blendContinuityHandoffB(
                out = out,
                total = total,
                bFrames = bFrames,
                sliceB = sliceB,
                approxEndFrameB = approxEndFrameB,
                originB = originB,
                gainB = gainB,
                minHandoffMs = (spec.entryInMs + shiftBMs).roundToLong().coerceAtLeast(originB),
                sr = sr,
            )
        } else {
            originB + (((entryBFrame + bFrames) * 1000.0) / sr).roundToLong()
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
    private fun renderSmartFade(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        originA: Long,
        sliceB: FloatArray,
        originB: Long,
        gainA: Float,
        gainB: Float,
        sr: Int,
        tempoLocked: Boolean = false,
    ): Pair<FloatArray, Long> {
        if (tempoLocked) return renderLockedSmartFade(spec, sliceA, originA, sliceB, originB, gainA, gainB, sr)
        val durFrames = (((spec.transitionDurationMs / 1000.0) * sr).roundToInt()).coerceIn(sr * 2, sr * 12)
        val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
        val entryBFrame = (((spec.entryInMs - originB) / 1000.0) * sr).roundToInt().coerceAtLeast(0)

        val (lowA, midA, highA) = threeBandWithWarmupStereo(
            slice = sliceA,
            startFrame = startAFrame,
            lengthFrames = durFrames,
            sr = sr,
            lowHz = 150.0,
            highHz = 2_400.0,
            scale = gainA,
        )
        val (lowB, midB, highB) = threeBandWithWarmupStereo(
            slice = sliceB,
            startFrame = entryBFrame,
            lengthFrames = durFrames,
            sr = sr,
            lowHz = 150.0,
            highHz = 2_400.0,
            scale = gainB,
        )
        val farTempo = spec.bpmA > 20.0 && spec.bpmB > 20.0 && DjHarmonic.bpmRelation(spec.bpmA, spec.bpmB).relDiffPct > 8.5
        // Relevo en el cierre de la frase: A sigue entera (con su batería y sus graves) mientras acaba la frase y solo baja en
        // el tramo final; B, que entra por su intro sin voz, sube a lo largo de todo el cruce. Con el fundido de siempre A
        // perdía los graves a mitad y la intro tenue de B no los suplía (~5 s de bajón en bloodline → Without Me).
        val handoff = spec.phraseHandoff

        val out = FloatArray(durFrames * 2)
        for (i in 0 until durFrames) {
            val s = smoothStep(i.toFloat() / max(1, durFrames - 1))
            val u = i.toFloat() / max(1, durFrames - 1)
            val outG = if (handoff) 1f - smoothStep(((u - HANDOFF_A_HOLD) / (1f - HANDOFF_A_HOLD)).coerceIn(0f, 1f)) else cos(s * PI * 0.5).toFloat()
            val inG = sin(s * PI * 0.5).toFloat()
            val outLowMult = if (handoff) {
                1f
            } else if (farTempo) {
                1f - smoothStep((s / 0.48f).coerceIn(0f, 1f))
            } else {
                1f - smoothStep(((s - 0.08f) / 0.50f).coerceIn(0f, 1f))
            }
            val inLowMult = if (farTempo) {
                smoothStep(((s - 0.44f) / 0.48f).coerceIn(0f, 1f))
            } else {
                0.15f + 0.85f * smoothStep(((s - 0.35f) / 0.55f).coerceIn(0f, 1f))
            }

            out[i * 2] = (lowA[i * 2] * outLowMult + midA[i * 2] + highA[i * 2]) * outG +
                (lowB[i * 2] * inLowMult + midB[i * 2] + highB[i * 2]) * inG
            out[i * 2 + 1] = (lowA[i * 2 + 1] * outLowMult + midA[i * 2 + 1] + highA[i * 2 + 1]) * outG +
                (lowB[i * 2 + 1] * inLowMult + midB[i * 2 + 1] + highB[i * 2 + 1]) * inG
        }
        val bConsumedMs = ((durFrames * 1000.0) / sr).roundToLong()
        return out to (spec.entryInMs + bConsumedMs)
    }

    /** Fundido suave con B en fase (y a tempo de A si hace falta) y vuelta a 1× de B ya sola. */
    private fun renderLockedSmartFade(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        originA: Long,
        sliceB: FloatArray,
        originB: Long,
        gainA: Float,
        gainB: Float,
        sr: Int,
    ): Pair<FloatArray, Long> {
        val durFrames = (((spec.transitionDurationMs / 1000.0) * sr).roundToInt()).coerceIn(sr * 2, sr * 12)
        val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
        val ratio = beatMatchRatio(spec)
        val stretched = DjTempoMatch.isStretched(ratio)
        val shiftBMs = spec.kickShiftMs.coerceIn(-420.0, 800.0)
        val entryBFrame = (((spec.entryInMs + shiftBMs - originB).coerceAtLeast(0.0) / 1000.0) * sr).roundToInt()

        val (lowA, midA, highA) = threeBandWithWarmupStereo(
            slice = sliceA,
            startFrame = startAFrame,
            lengthFrames = durFrames,
            sr = sr,
            lowHz = 150.0,
            highHz = 2_400.0,
            scale = gainA,
        )
        val lowB: FloatArray
        val midB: FloatArray
        val highB: FloatArray
        val bFrames: Int
        var approxEndB = entryBFrame + durFrames
        if (stretched) {
            // Mismo reparto que el cuadre de beats: tempo constante mientras suena A, vuelta en beats ya sola, cola seca.
            val overlapRawB = (durFrames * ratio).roundToInt().coerceAtLeast(sr)
            val glideOutFrames = ((DjTempoMatch.renderedGlideMs(spec.bpmA, ratio) / 1000.0) * sr).roundToInt()
            val glideRawB = (glideOutFrames * (ratio + 1.0) * 0.5).roundToInt().coerceAtLeast(sr / 2)
            val dryTailRawB = (0.20 * sr).roundToInt()
            val rawB = DjDsp.sliceStereo(sliceB, entryBFrame, overlapRawB + glideRawB + dryTailRawB)
            scaleStereoInPlace(rawB, gainB)
            val rawBFrames = rawB.size / 2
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
            val stretchedB = DjDsp.timeStretchStereo(rawB, sr, speedB)
            bFrames = stretchedB.size / 2
            approxEndB = entryBFrame + rawBFrames
            val bands = threeBandOfStretchedB(sliceB, entryBFrame, rawBFrames, stretchedB, gainB, sr, 150.0, 2_400.0)
            lowB = bands.first
            midB = bands.second
            highB = bands.third
        } else {
            val bands = threeBandWithWarmupStereo(sliceB, entryBFrame, durFrames, sr, 150.0, 2_400.0, gainB)
            lowB = bands.first
            midB = bands.second
            highB = bands.third
            bFrames = durFrames
        }

        val total = max(durFrames, bFrames)
        val out = FloatArray(total * 2)
        for (i in 0 until total) {
            if (i < durFrames) {
                // Curvas del fundido con tempo cercano (las dos en fase: los graves pueden solaparse sin golpe doble).
                val s = smoothStep(i.toFloat() / max(1, durFrames - 1))
                val outG = cos(s * PI * 0.5).toFloat()
                val inG = sin(s * PI * 0.5).toFloat()
                val outLowMult = 1f - smoothStep(((s - 0.08f) / 0.50f).coerceIn(0f, 1f))
                val inLowMult = 0.15f + 0.85f * smoothStep(((s - 0.35f) / 0.55f).coerceIn(0f, 1f))
                var l = (lowA[i * 2] * outLowMult + midA[i * 2] + highA[i * 2]) * outG
                var r = (lowA[i * 2 + 1] * outLowMult + midA[i * 2 + 1] + highA[i * 2 + 1]) * outG
                if (i < bFrames) {
                    l += (lowB[i * 2] * inLowMult + midB[i * 2] + highB[i * 2]) * inG
                    r += (lowB[i * 2 + 1] * inLowMult + midB[i * 2 + 1] + highB[i * 2 + 1]) * inG
                }
                out[i * 2] = l
                out[i * 2 + 1] = r
            } else if (i < bFrames) {
                out[i * 2] = lowB[i * 2] + midB[i * 2] + highB[i * 2]
                out[i * 2 + 1] = lowB[i * 2 + 1] + midB[i * 2 + 1] + highB[i * 2 + 1]
            }
        }
        val handoffMs = if (stretched) {
            blendContinuityHandoffB(
                out = out,
                total = total,
                bFrames = bFrames,
                sliceB = sliceB,
                approxEndFrameB = approxEndB,
                originB = originB,
                gainB = gainB,
                minHandoffMs = (spec.entryInMs + shiftBMs).roundToLong().coerceAtLeast(originB),
                sr = sr,
            )
        } else {
            originB + (((entryBFrame + durFrames) * 1000.0) / sr).roundToLong()
        }
        return out to handoffMs
    }

    /** Las tres bandas de B ya estirada, con medio segundo de B seca a cada lado para precalentar el FIR. */
    private fun threeBandOfStretchedB(
        sliceB: FloatArray,
        entryBFrame: Int,
        rawBFrames: Int,
        stretchedB: FloatArray,
        gainB: Float,
        sr: Int,
        lowHz: Double,
        highHz: Double,
    ): Triple<FloatArray, FloatArray, FloatArray> {
        val bFrames = stretchedB.size / 2
        val prePadB = min((0.50 * sr).roundToInt(), entryBFrame)
        val approxEndB = entryBFrame + rawBFrames
        val postPadB = min((0.50 * sr).roundToInt(), (sliceB.size / 2 - approxEndB).coerceAtLeast(0))
        val warmB = FloatArray((prePadB + bFrames + postPadB) * 2)
        if (prePadB > 0) {
            val preB = DjDsp.sliceStereo(sliceB, entryBFrame - prePadB, prePadB)
            scaleStereoInPlace(preB, gainB)
            System.arraycopy(preB, 0, warmB, 0, prePadB * 2)
        }
        System.arraycopy(stretchedB, 0, warmB, prePadB * 2, bFrames * 2)
        if (postPadB > 0) {
            val postB = DjDsp.sliceStereo(sliceB, approxEndB, postPadB)
            scaleStereoInPlace(postB, gainB)
            System.arraycopy(postB, 0, warmB, (prePadB + bFrames) * 2, postPadB * 2)
        }
        val bandsBFull = DjDsp.linearPhaseThreeBandStereo(warmB, sr, lowHz = lowHz, highHz = highHz)
        return Triple(
            DjDsp.sliceStereo(bandsBFull.low, prePadB, bFrames),
            DjDsp.sliceStereo(bandsBFull.mid, prePadB, bFrames),
            DjDsp.sliceStereo(bandsBFull.high, prePadB, bFrames),
        )
    }

    private fun threeBandOfOutA(
        sliceA: FloatArray,
        startAFrame: Int,
        rawAFrames: Int,
        ratioA: Double,
        gainA: Float,
        sr: Int,
        lowHz: Double,
        highHz: Double,
    ): Triple<FloatArray, FloatArray, FloatArray> {
        if (!DjTempoMatch.isStretched(ratioA)) {
            return threeBandWithWarmupStereo(sliceA, startAFrame, rawAFrames, sr, lowHz, highHz, gainA)
        }
        val rawA = DjDsp.sliceStereo(sliceA, startAFrame, rawAFrames)
        scaleStereoInPlace(rawA, gainA)
        val nRawA = rawA.size / 2
        // Rampa inicial suave de 1.0× hacia ratioA para empalmar sin escalón desde el preRoll seco.
        val speedA = outRampCurve(nRawA, ratioA, outRampFrames(nRawA, OUT_RAMP_SEC, sr))
        val stretchedA = DjDsp.timeStretchStereo(rawA, sr, speedA)
        val aFrames = stretchedA.size / 2
        val prePad = min((0.50 * sr).roundToInt(), startAFrame.coerceAtLeast(0))
        val approxEndA = startAFrame + nRawA
        val postPad = min((0.50 * sr).roundToInt(), (sliceA.size / 2 - approxEndA).coerceAtLeast(0))
        val warmA = FloatArray((prePad + aFrames + postPad) * 2)
        if (prePad > 0) {
            val preA = DjDsp.sliceStereo(sliceA, startAFrame - prePad, prePad)
            scaleStereoInPlace(preA, gainA)
            System.arraycopy(preA, 0, warmA, 0, prePad * 2)
        }
        System.arraycopy(stretchedA, 0, warmA, prePad * 2, aFrames * 2)
        if (postPad > 0) {
            val postA = DjDsp.sliceStereo(sliceA, approxEndA, postPad)
            scaleStereoInPlace(postA, gainA)
            System.arraycopy(postA, 0, warmA, (prePad + aFrames) * 2, postPad * 2)
        }
        val bands = DjDsp.linearPhaseThreeBandStereo(warmA, sr, lowHz = lowHz, highHz = highHz)
        return Triple(
            DjDsp.sliceStereo(bands.low, prePad, aFrames),
            DjDsp.sliceStereo(bands.mid, prePad, aFrames),
            DjDsp.sliceStereo(bands.high, prePad, aFrames),
        )
    }

    private fun prepareStretchedB(
        sliceB: FloatArray,
        entryBFrame: Int,
        overlapOutFrames: Int,
        ratioB: Double,
        targetBpm: Double,
        gainB: Float,
        sr: Int,
    ): Pair<FloatArray, Int> {
        val overlapRawB = (overlapOutFrames * ratioB).roundToInt().coerceAtLeast(sr / 2)
        val glideOutFrames = ((DjTempoMatch.renderedGlideMs(targetBpm, ratioB) / 1000.0) * sr).roundToInt()
        val glideRawB = (glideOutFrames * (ratioB + 1.0) * 0.5).roundToInt().coerceAtLeast(sr / 2)
        val dryTailRawB = (0.20 * sr).roundToInt()
        val rawB = DjDsp.sliceStereo(sliceB, entryBFrame, overlapRawB + glideRawB + dryTailRawB)
        scaleStereoInPlace(rawB, gainB)
        val rawBFrames = rawB.size / 2
        if (!DjTempoMatch.isStretched(ratioB)) return rawB to rawBFrames
        val speedB = FloatArray(rawBFrames) { i ->
            when {
                i < overlapRawB -> ratioB.toFloat()
                i < overlapRawB + glideRawB -> {
                    val u = smoothStep(((i - overlapRawB).toFloat() / max(1, glideRawB - 1)).coerceIn(0f, 1f))
                    (ratioB + (1.0 - ratioB) * u).toFloat()
                }
                else -> 1.0f
            }
        }
        return DjDsp.timeStretchStereo(rawB, sr, speedB) to rawBFrames
    }

    /** `OutroLoopMix`: repite 1 compás limpio de A (o bucle vocal IA re-cuadrado al pulso de B) mientras entra B. */
    private fun renderOutroLoopMix(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        originA: Long,
        sliceB: FloatArray,
        originB: Long,
        gainA: Float,
        gainB: Float,
        sr: Int,
        stemsA: SeparatedStems? = null,
    ): Pair<FloatArray, Long> {
        if (spec.stemRole == StemTransitionRole.VocalLoopAOverB) {
            return renderVocalLoopOverB(spec, sliceA, originA, sliceB, originB, gainA, gainB, sr, stemsA)
        }
        val durFrames = (((spec.transitionDurationMs / 1000.0) * sr).roundToInt()).coerceIn(sr * 2, sr * 20)
        val ratioA = outgoingRatio(spec)
        val ratioB = beatMatchRatio(spec)
        val targetBpm = if (spec.bpmA > 20.0) spec.bpmA * ratioA else spec.bpmA
        val cellStartMs = spec.loopCellStartMs.takeIf { it >= 0L } ?: spec.cueOutStartMs
        val cellDurMs = spec.loopCellMs.takeIf { it > 300L } ?: (spec.cueOutEndMs - spec.cueOutStartMs).coerceAtLeast(1_400L)
        val cellStartFrame = (((cellStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
        val cellRawFrames = ((cellDurMs / 1000.0) * sr).roundToInt().coerceIn(sr / 2, sr * 5)
        val rawCell = DjDsp.sliceStereo(sliceA, cellStartFrame, cellRawFrames)
        scaleStereoInPlace(rawCell, gainA)
        val stretchedCell = if (DjTempoMatch.isStretched(ratioA)) {
            DjDsp.timeStretchStereo(rawCell, sr, FloatArray(rawCell.size / 2) { ratioA.toFloat() })
        } else rawCell
        val cellFrames = (stretchedCell.size / 2).coerceAtLeast(64)
        val xfadeFrames = min(cellFrames / 6, (0.036 * sr).roundToInt().coerceAtLeast(16))
        val loopedA = FloatArray(durFrames * 2)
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

        val shiftBMs = spec.kickShiftMs.coerceIn(-420.0, 800.0)
        val entryBFrame = (((spec.entryInMs + shiftBMs - originB).coerceAtLeast(0.0) / 1000.0) * sr).roundToInt()
        val (stretchedB, rawBFrames) = prepareStretchedB(sliceB, entryBFrame, durFrames, ratioB, targetBpm, gainB, sr)
        val bFrames = stretchedB.size / 2
        val (lowB, midB, highB) = threeBandOfStretchedB(sliceB, entryBFrame, rawBFrames, stretchedB, gainB, sr, 160.0, 2_500.0)

        val total = max(durFrames, bFrames)
        val out = FloatArray(total * 2)
        val swapAt = spec.bassSwapFrac.coerceIn(0.12f, 0.70f)
        for (i in 0 until total) {
            if (i < durFrames) {
                val p = i.toFloat() / max(1, durFrames - 1)
                val thetaBass = smoothStep(((p - (swapAt - 0.04f)) / 0.08f).coerceIn(0f, 1f)) * (PI.toFloat() * 0.5f)
                val outG = cos(smoothStep(((p - 0.18f) / 0.80f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
                val inLowG = sin(thetaBass)
                val inMidG = sin(smoothStep(((p - 0.05f) / 0.55f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
                val inHighG = sin(smoothStep((p / 0.42f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
                var l = bandsA.low[i * 2] * cos(thetaBass) + (bandsA.mid[i * 2] + bandsA.high[i * 2]) * outG
                var r = bandsA.low[i * 2 + 1] * cos(thetaBass) + (bandsA.mid[i * 2 + 1] + bandsA.high[i * 2 + 1]) * outG
                if (i < bFrames) {
                    l += lowB[i * 2] * inLowG + midB[i * 2] * inMidG + highB[i * 2] * inHighG
                    r += lowB[i * 2 + 1] * inLowG + midB[i * 2 + 1] * inMidG + highB[i * 2 + 1] * inHighG
                }
                out[i * 2] = l
                out[i * 2 + 1] = r
            } else if (i < bFrames) {
                out[i * 2] = lowB[i * 2] + midB[i * 2] + highB[i * 2]
                out[i * 2 + 1] = lowB[i * 2 + 1] + midB[i * 2 + 1] + highB[i * 2 + 1]
            }
        }
        val handoffMsExact = blendContinuityHandoffB(out, total, bFrames, sliceB, entryBFrame + rawBFrames, originB, gainB, spec.entryInMs, sr)
        return out to handoffMsExact
    }

    /**
     * `VocalLoopAOverB`: bucle vocal/gancho IA de A re-disparado exactamente al compás de B (para que no se descuadre
     * con saltos de tempo grandes) mientras B abre con barrido LPF `900 → 16500 Hz` hasta tomar el mando limpio.
     */
    private fun renderVocalLoopOverB(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        originA: Long,
        sliceB: FloatArray,
        originB: Long,
        gainA: Float,
        gainB: Float,
        sr: Int,
        stemsA: SeparatedStems?,
    ): Pair<FloatArray, Long> {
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
            DjDsp.svfSweepStereo(s, sr, FloatArray(s.size / 2) { 280f }, highpass = true, resonance = 0.72f, steep24Db = false)
        }
        scaleStereoInPlace(rawCell, gainA)
        // Salida suave (~700 ms) del instrumental de A al arrancar el bucle para evitar corte seco desde el preRoll completo.
        val instTailFrames = min(durFrames / 3, (0.70 * sr).roundToInt()).coerceAtLeast(64)
        val instTailA = if (instSrcA != null) {
            DjDsp.sliceStereo(instSrcA, cellStartFrame, instTailFrames).also { scaleStereoInPlace(it, gainA) }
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
            DjDsp.timeStretchStereo(rawCell, sr, FloatArray(rawLen) { stretchRatio.toFloat() })
        } else {
            rawCell
        }
        val playLen = min(cellOnGrid.size / 2, periodFrames).coerceAtLeast(64)
        val edgeFade = min(playLen / 8, (0.032 * sr).roundToInt()).coerceAtLeast(16)
        val loopedVoc = FloatArray(durFrames * 2)
        for (i in 0 until durFrames) {
            val pos = i % periodFrames
            if (pos < playLen) {
                var env = 1f
                if (pos < edgeFade) env *= smoothStep(pos.toFloat() / edgeFade)
                if (pos >= playLen - edgeFade) env *= cos(smoothStep((pos - (playLen - edgeFade)).toFloat() / edgeFade) * PI * 0.5).toFloat()
                loopedVoc[i * 2] = cellOnGrid[pos * 2] * env
                loopedVoc[i * 2 + 1] = cellOnGrid[pos * 2 + 1] * env
            }
        }
        val echoDelayMs = (beatBMs * 0.5).coerceIn(200.0, 520.0)
        val sendEnv = FloatArray(durFrames) { i ->
            val p = i.toFloat() / max(1, durFrames - 1)
            if (p < 0.72f) 0.35f + 0.35f * p else (1f - smoothStep(((p - 0.72f) / 0.14f).coerceIn(0f, 1f))) * 0.60f
        }
        val vocEcho = DjDsp.pingPongDelayStereo(loopedVoc, sr, echoDelayMs, FloatArray(durFrames) { 0.44f }, sendEnv, FloatArray(durFrames) { 0.42f })
        val vocRev = DjDsp.stereoReverb(loopedVoc, sr, sendEnv, FloatArray(durFrames) { 0.18f }, roomSize = 0.54f, damping = 0.45f)

        val entryBFrame = (((spec.entryInMs - originB).coerceAtLeast(0L) / 1000.0) * sr).roundToInt()
        val rawB = DjDsp.sliceStereo(sliceB, entryBFrame, durFrames)
        scaleStereoInPlace(rawB, gainB)
        val openFrames = (durFrames * 0.70f).roundToInt().coerceAtLeast(64)
        val lpfHz = FloatArray(durFrames) { i ->
            if (i < openFrames) {
                val u = i.toFloat() / max(1, openFrames - 1)
                (900f * (16_500f / 900f).pow(u)).coerceIn(850f, 16_500f)
            } else 16_500f
        }
        val bSwept = DjDsp.svfSweepStereo(rawB, sr, lpfHz, highpass = false, resonance = 0.76f, steep24Db = false)
        val out = FloatArray(durFrames * 2)
        val bFadeIn = (durFrames * 0.25f).roundToInt().coerceAtLeast(64)
        for (i in 0 until durFrames) {
            val p = i.toFloat() / max(1, durFrames - 1)
            val aDryG = cos(smoothStep(((p - 0.48f) / 0.34f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
            val aFxG = 1f - smoothStep(((p - 0.78f) / 0.22f).coerceIn(0f, 1f))
            val bInG = if (i < bFadeIn) sin(smoothStep(i.toFloat() / bFadeIn) * PI * 0.5).toFloat() else 1f
            val rawMix = if (i >= openFrames) 1f else smoothStep(((i - openFrames * 0.80f) / max(1f, openFrames * 0.20f)).coerceIn(0f, 1f))
            val bL = bSwept[i * 2] * (1f - rawMix) + rawB[i * 2] * rawMix
            val bR = bSwept[i * 2 + 1] * (1f - rawMix) + rawB[i * 2 + 1] * rawMix
            var aInstL = 0f
            var aInstR = 0f
            if (i < instTailA.size / 2) {
                val tailG = cos(smoothStep(i.toFloat() / max(1, instTailFrames)) * PI * 0.5).toFloat()
                aInstL = instTailA[i * 2] * tailG
                aInstR = instTailA[i * 2 + 1] * tailG
            }
            out[i * 2] = aInstL + loopedVoc[i * 2] * aDryG + (vocEcho[i * 2] + vocRev[i * 2]) * aFxG + bL * bInG
            out[i * 2 + 1] = aInstR + loopedVoc[i * 2 + 1] * aDryG + (vocEcho[i * 2 + 1] + vocRev[i * 2 + 1]) * aFxG + bR * bInG
        }
        val handoffMs = originB + (((entryBFrame + durFrames) * 1000.0) / sr).roundToLong()
        return out to handoffMs
    }

    /** `DropSwap`: subida HPF + tensión en A y cambio limpio en el downbeat exacto del drop de B a tempo. */
    private fun renderDropSwap(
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
            DjDsp.timeStretchStereo(rawPickup, sr, FloatArray(rawPickup.size / 2) { ratioA.toFloat() })
        } else rawPickup
        val pickupFrames = (pickupStretched.size / 2).coerceAtLeast(64)
        val hpfHz = FloatArray(pickupFrames) { i ->
            val p = i.toFloat() / max(1, pickupFrames - 1)
            (38f * (880f / 38f).pow(p * p * p)).coerceIn(35f, 920f)
        }
        val sweptA = DjDsp.svfSweepStereo(pickupStretched, sr, hpfHz, highpass = true, resonance = 0.72f, steep24Db = false)
        val tailDecayFrames = (0.45 * sr).roundToInt()
        val paddedA = FloatArray((pickupFrames + tailDecayFrames) * 2)
        System.arraycopy(sweptA, 0, paddedA, 0, pickupFrames * 2)
        val verbTotal = pickupFrames + tailDecayFrames
        val verbA = DjDsp.stereoReverb(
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
     * `VocalCarryover`: trucos creativos con stems IA:
     * - `CarryVocalsAOverB`: Acapella A + Beat B con bass swap de 3 bandas, hueco vocal en medios y echo throw al cierre.
     * - `EntryVocalsBOverA`: Acapella B entrando sobre el groove de A y bass swap limpio al beat de B.
     * - `VocalEchoThrowA`: corta el instrumental de A al golpe y lanza solo la última frase vocal en eco ping-pong + reverb sobre B.
     */
    private fun renderVocalCarryover(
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
            aVocAir = DjDsp.stereoReverb(aVocSung, sr, sendAir, wetAir, roomSize = 0.48f, damping = 0.48f)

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
            val delayWet = DjDsp.pingPongDelayStereo(aVocSung, sr, echoDelayMs, throwFb, throwSend, throwWetEnv)
            val revThrow = DjDsp.stereoReverb(aVocSung, sr, throwSend, FloatArray(aFrames) { i -> throwWetEnv[i] * 0.55f }, roomSize = 0.62f, damping = 0.42f)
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
        val glued = DjDsp.glueCompressStereo(overlay, sr, thresholdDb = -1.8, ratio = 1.4, edgeFadeMs = 350.0, inPlace = true)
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
        val instSwept = DjDsp.svfSweepStereo(rawInst, sr, hpfHz, highpass = true, resonance = 0.72f, steep24Db = false)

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
        val echoRaw = DjDsp.pingPongDelayStereo(vocPad, sr, delayMs, fbEnv, sendEnv, wetEnv)
        val revRaw = DjDsp.stereoReverb(vocPad, sr, sendEnv, FloatArray(total) { i -> wetEnv[i] * 0.62f }, roomSize = 0.64f, damping = 0.38f)
        // Limpiar subgraves del eco para que jamás ensucie el bombo/bajo de B.
        val fxSum = FloatArray(total * 2) { idx -> echoRaw[idx] + revRaw[idx] }
        val fxClean = DjDsp.svfSweepStereo(fxSum, sr, FloatArray(total) { 240f }, highpass = true, resonance = 0.707f, steep24Db = false)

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
    private fun renderClubMashup(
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
            aVocAir = DjDsp.stereoReverb(aVocSung, sr, FloatArray(aFrames) { 0.42f }, FloatArray(aFrames) { 0.14f }, roomSize = 0.46f, damping = 0.48f)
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
            val delayWet = DjDsp.pingPongDelayStereo(aVocSung, sr, echoDelayMs, FloatArray(aFrames) { 0.46f }, throwSend, throwWetEnv)
            val revThrow = DjDsp.stereoReverb(aVocSung, sr, throwSend, FloatArray(aFrames) { i -> throwWetEnv[i] * 0.50f }, roomSize = 0.60f, damping = 0.44f)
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
                bVocAir = DjDsp.stereoReverb(bVocSlice, sr, sendB, wetB, roomSize = 0.45f, damping = 0.46f)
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
        val glued = DjDsp.glueCompressStereo(overlay, sr, thresholdDb = -1.8, ratio = 1.4, edgeFadeMs = 350.0, inPlace = true)
        System.arraycopy(glued, 0, out, 0, glued.size)
        smoothSpliceSeam(out, overlayFrames, sr)
        // Con el bucle, B va por detrás de su reloj (quizá a media vuelta): el tramo seco sigue desde donde de verdad lo deja.
        val realEndB = loopPlan?.loop?.realFrame(entryBFrame + rawBFrames) ?: (entryBFrame + rawBFrames)
        val handoffMs = blendContinuityHandoffB(out, total, bFrames, sliceB, realEndB, originB, gainB, spec.entryInMs, sr)
        return out to handoffMs
    }

    /** `WashOutFade`: disuelve A en eco + reverb atmosférica (o silencio breve de incertidumbre si `silenceMs >= 250`) mientras B entra suavemente. */
    private fun renderWashOutFade(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        originA: Long,
        sliceB: FloatArray,
        originB: Long,
        gainA: Float,
        gainB: Float,
        sr: Int,
    ): Pair<FloatArray, Long> {
        if (spec.silenceMs >= 250L) {
            val aFadeFrames = ((spec.pickupMs.coerceIn(700L, 2_600L) / 1000.0) * sr).roundToInt()
            val silFrames = ((spec.silenceMs.coerceIn(250L, 1_200L) / 1000.0) * sr).roundToInt()
            val bFadeFrames = (((spec.transitionDurationMs - spec.pickupMs - spec.silenceMs).coerceIn(1_200L, 4_500L) / 1000.0) * sr).roundToInt()
            val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
            val rawA = DjDsp.sliceStereo(sliceA, startAFrame, aFadeFrames)
            scaleStereoInPlace(rawA, gainA)
            val tailDecay = min(silFrames / 2, (0.30 * sr).roundToInt()).coerceAtLeast(32)
            val padA = FloatArray((aFadeFrames + tailDecay) * 2)
            System.arraycopy(rawA, 0, padA, 0, rawA.size)
            val sendA = FloatArray(aFadeFrames + tailDecay) { i ->
                if (i < aFadeFrames) smoothStep(i.toFloat() / max(1, aFadeFrames)) * 0.45f else 0f
            }
            val revA = DjDsp.stereoReverb(padA, sr, sendA, FloatArray(aFadeFrames + tailDecay) { 0.28f }, roomSize = 0.56f, damping = 0.50f)

            val entryBFrame = (((spec.entryInMs - originB) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
            val rawB = DjDsp.sliceStereo(sliceB, entryBFrame, bFadeFrames)
            scaleStereoInPlace(rawB, gainB)
            val openFrames = (bFadeFrames * 0.65f).roundToInt().coerceAtLeast(64)
            val lpfHz = FloatArray(bFadeFrames) { i ->
                if (i < openFrames) {
                    val u = i.toFloat() / max(1, openFrames - 1)
                    (900f * (16_500f / 900f).pow(u)).coerceIn(850f, 16_500f)
                } else 16_500f
            }
            val bSwept = DjDsp.svfSweepStereo(rawB, sr, lpfHz, highpass = false, resonance = 0.72f, steep24Db = false)
            val bOffset = aFadeFrames + silFrames
            val total = bOffset + bFadeFrames
            val out = FloatArray(total * 2)
            for (i in 0 until (aFadeFrames + tailDecay)) {
                val dryG = if (i < aFadeFrames) cos(smoothStep(i.toFloat() / max(1, aFadeFrames - 1)) * PI * 0.5).toFloat() else 0f
                val revG = if (i < aFadeFrames) 1f else 1f - smoothStep((i - aFadeFrames).toFloat() / max(1, tailDecay))
                val dryL = if (i < aFadeFrames) rawA[i * 2] * dryG else 0f
                val dryR = if (i < aFadeFrames) rawA[i * 2 + 1] * dryG else 0f
                out[i * 2] = dryL + revA[i * 2] * revG
                out[i * 2 + 1] = dryR + revA[i * 2 + 1] * revG
            }
            val atkB = min(bFadeFrames / 4, (0.045 * sr).roundToInt()).coerceAtLeast(16)
            for (bi in 0 until bFadeFrames) {
                val inG = if (bi < atkB) sin(smoothStep(bi.toFloat() / atkB) * PI * 0.5).toFloat() else 1f
                val rawMix = if (bi >= openFrames) 1f else smoothStep(((bi - openFrames * 0.78f) / max(1f, openFrames * 0.22f)).coerceIn(0f, 1f))
                val bL = bSwept[bi * 2] * (1f - rawMix) + rawB[bi * 2] * rawMix
                val bR = bSwept[bi * 2 + 1] * (1f - rawMix) + rawB[bi * 2 + 1] * rawMix
                out[(bOffset + bi) * 2] = bL * inG
                out[(bOffset + bi) * 2 + 1] = bR * inG
            }
            val handoffMs = originB + (((entryBFrame + bFadeFrames) * 1000.0) / sr).roundToLong()
            return out to handoffMs
        }
        val durFrames = (((spec.transitionDurationMs / 1000.0) * sr).roundToInt()).coerceIn(sr * 2, sr * 12)
        val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
        val endAFrame = (((spec.cueOutEndMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(startAFrame)
        val drySpanA = (endAFrame - startAFrame).coerceAtLeast(0)
        val phraseThrow = drySpanA < (0.8 * sr).roundToInt()
        val dryInputA: FloatArray
        val washA: FloatArray
        if (phraseThrow) {
            // Eco desde la última frase de A + cola seca suave de 320 ms para no cortar de golpe al entrar en «Mezclando».
            val throwBack = min(startAFrame, (1.1 * sr).roundToInt())
            val throwSlice = DjDsp.sliceStereo(sliceA, startAFrame - throwBack, max(1, throwBack))
            scaleStereoInPlace(throwSlice, gainA)
            val tailAll = DjDsp.echoTailStereo(throwSlice, sr, spec.echoDelayMs.coerceIn(220.0, 750.0), durFrames, feedback = 0.56f, wetStart = 0.35f, wetEnd = 0.85f)
            val echoOnly = DjDsp.sliceStereo(tailAll, throwSlice.size / 2, durFrames)
            val dryFadeFrames = min(durFrames / 3, (0.32 * sr).roundToInt()).coerceAtLeast(64)
            val dryTail = DjDsp.sliceStereo(sliceA, startAFrame, dryFadeFrames).also { scaleStereoInPlace(it, gainA) }
            for (i in 0 until min(dryFadeFrames, echoOnly.size / 2)) {
                val gDry = cos(smoothStep(i.toFloat() / max(1, dryFadeFrames - 1)) * PI * 0.5).toFloat()
                echoOnly[i * 2] += dryTail[i * 2] * gDry
                echoOnly[i * 2 + 1] += dryTail[i * 2 + 1] * gDry
            }
            washA = echoOnly
        } else {
            val dryLen = min(durFrames, max((1.0 * sr).roundToInt(), (durFrames * 0.65f).roundToInt()))
            dryInputA = DjDsp.sliceStereo(sliceA, startAFrame, dryLen)
            scaleStereoInPlace(dryInputA, gainA)
            washA = DjDsp.echoTailStereo(dryInputA, sr, spec.echoDelayMs.coerceIn(220.0, 750.0), durFrames - dryLen, feedback = 0.52f, wetStart = 0.24f, wetEnd = 0.82f)
        }
        val aFrames = min(durFrames, washA.size / 2)
        val bDelayFrames = if (phraseThrow) (0.22 * sr).roundToInt() else (aFrames * 0.28f).roundToInt()
        val bFadeFrames = (durFrames - bDelayFrames).coerceAtLeast(sr)
        val entryBFrame = (((spec.entryInMs - originB) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
        val rawB = DjDsp.sliceStereo(sliceB, entryBFrame, bFadeFrames)
        scaleStereoInPlace(rawB, gainB)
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
        val bSwept = DjDsp.svfSweepStereo(rawB, sr, lpfHz, highpass = false, resonance = 0.72f, steep24Db = false)
        val total = max(aFrames, bDelayFrames + bFadeFrames)
        val out = FloatArray(total * 2)
        val bFadeInFrames = if (phraseThrow) min(bFadeFrames, (0.28 * sr).roundToInt()) else (bFadeFrames * 0.78f).roundToInt()
        for (i in 0 until total) {
            var l = 0f
            var r = 0f
            if (i < aFrames) {
                val p = i.toFloat() / max(1, aFrames - 1)
                val outG = cos(smoothStep(((p - 0.10f) / 0.90f).coerceIn(0f, 1f)) * PI * 0.5).toFloat()
                l += washA[i * 2] * outG
                r += washA[i * 2 + 1] * outG
            }
            val bi = i - bDelayFrames
            if (bi in 0 until (bSwept.size / 2)) {
                val u = smoothStep((bi.toFloat() / max(1, bFadeInFrames)).coerceIn(0f, 1f))
                val inG = sin(u * PI * 0.5).toFloat()
                val rawMix = if (bi > lpfOpenFrames) 1f else smoothStep(((bi - lpfOpenFrames * 0.75f) / max(1f, lpfOpenFrames * 0.25f)).coerceIn(0f, 1f))
                val bL = bSwept[bi * 2] * (1f - rawMix) + rawB[bi * 2] * rawMix
                val bR = bSwept[bi * 2 + 1] * (1f - rawMix) + rawB[bi * 2 + 1] * rawMix
                l += bL * inG
                r += bR * inG
            }
            out[i * 2] = l
            out[i * 2 + 1] = r
        }
        val handoffMs = originB + (((entryBFrame + bFadeFrames) * 1000.0) / sr).roundToLong()
        return out to handoffMs
    }

    /** `BrakeCut`: frenazo de vinilo real al cerrar frase de A + micro-pausa + entrada limpia de B. */
    private fun renderBrakeCut(
        spec: DjBridgeSpec,
        sliceA: FloatArray,
        originA: Long,
        sliceB: FloatArray,
        originB: Long,
        gainA: Float,
        gainB: Float,
        sr: Int,
    ): Pair<FloatArray, Long> {
        val brakeMs = spec.brakeDurationMs.takeIf { it > 0L } ?: spec.pickupMs.coerceIn(280L, 750L)
        val brakeFrames = ((brakeMs / 1000.0) * sr).roundToInt().coerceIn((0.25 * sr).roundToInt(), (0.85 * sr).roundToInt())
        val startAFrame = (((spec.cueOutStartMs - originA) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
        val rawA = DjDsp.sliceStereo(sliceA, startAFrame, brakeFrames + (0.05 * sr).roundToInt())
        scaleStereoInPlace(rawA, gainA)
        val brakedA = DjDsp.vinylBrakeStereo(rawA, sr, brakeFrames)
        val silenceFrames = ((spec.silenceMs.coerceIn(20L, 120L) / 1000.0) * sr).roundToInt()
        val tailBFrames = (0.35 * sr).roundToInt()
        val entryBFrame = (((spec.entryInMs - originB) / 1000.0) * sr).roundToInt().coerceAtLeast(0)
        val rawB = DjDsp.sliceStereo(sliceB, entryBFrame, tailBFrames)
        scaleStereoInPlace(rawB, gainB)
        val total = brakeFrames + silenceFrames + tailBFrames
        val out = FloatArray(total * 2)
        System.arraycopy(brakedA, 0, out, 0, min(brakedA.size, brakeFrames * 2))
        val fadeInB = min(tailBFrames, (0.012 * sr).roundToInt().coerceAtLeast(8))
        val bOffset = brakeFrames + silenceFrames
        for (i in 0 until min(tailBFrames, rawB.size / 2)) {
            val g = if (i < fadeInB) smoothStep(i.toFloat() / fadeInB) else 1f
            out[(bOffset + i) * 2] = rawB[i * 2] * g
            out[(bOffset + i) * 2 + 1] = rawB[i * 2 + 1] * g
        }
        val handoffMs = originB + (((entryBFrame + tailBFrames) * 1000.0) / sr).roundToLong()
        return out to handoffMs
    }

    /**
     * Entrada de la instrumental de B por capas (Iago, 11/12: «que la instrumental de B entre instrumento a instrumento,
     * el beat primero, en vez de fundido todo junto»; ganó 5 de 5 en la escucha a ciegas de la noche). Los graves de B
     * (bombo y bajo) entran en el cambio de graves, cuando se van los de A; sus golpes de medios y agudos,
     * [DRUMS_AFTER_BASS_BARS] compás después; el resto (acordes, melodía), [MUSIC_AFTER_BASS_BARS] compases después del
     * cambio. A suelta sus graves y sus golpes en el cambio de graves (queda un compás sin golpes agudos de ninguna; así
     * se oyó y ganó) y su música cuando entra la de B. Cada capa sube en el pulso de antes y está entera en la parte
     * fuerte. Desde el 12/12 A se va más despacio (Iago: «la instrumental de A se va muy bruscamente», «el beat de A corta
     * muy brusco»): sus golpes de arriba siguen el compás del cambio, hasta que están los de B, y su música se funde con la
     * de B durante [A_MUSIC_FADE_BARS] compases; sus graves siguen cambiando en un pulso. En el prototipo los golpes de B entraban un compás antes que sus graves: sus platos (+20–30 dB por encima
     * de 6 kHz, medido en In the End) sonaban sobre un tramo de A con casi solo graves («cuando debería sonar solo el
     * bajo suena también frecuencias muy agudas»). Las voces van aparte (`vocalHandoff`).
     */
    /**
     * Si B trae su propia subida al cambio de instrumental ([endFrame]; sus agudos crecen [RISER_OWN_DB] o más en el compás
     * de antes), lo deja en la nota: ahí A suelta su instrumental de golpe (ver [layersWithDrop]). Iago, 12/12 (escucha
     * 8782, su único 5: La Favorita → Feel This Moment en Club): «hay un sweep al cambio de instrumental, creo que viene de
     * B, y queda muy bien… podríamos hacerlo artificialmente para otras canciones». Era de B. Un barrido artificial cuando
     * B no lo trae se probó a ciegas (escucha 8785, 12/12) y nunca ganó a la misma mezcla sin él (sin barrido 2, con
     * barrido 0, igual 2): se quitó.
     */
    private fun noteOwnRise(frames: Int, endFrame: Int, beat: Int, ownRiseDb: Double, notes: MutableList<String>?) {
        if (endFrame - 4 * beat < 0 || endFrame >= frames) return
        if (ownRiseDb >= RISER_OWN_DB) {
            notes?.add("B entra con su propia subida (+${"%.0f".format(ownRiseDb)} dB): A suelta su instrumental de golpe")
        }
    }

    /**
     * Las capas, sabiendo si B entra con su propia subida al cambio de instrumental: entonces el cambio es un drop y A
     * suelta su instrumental de golpe, como antes del 12/12 (así sonó La Favorita → Feel This Moment en Club, el único 5
     * de la escucha 8782, y Iago no quiere que cambie). [highB]: los agudos de B (o su instrumental) en el tiempo del
     * cruce; [changeOf]: dónde cambia la instrumental con esas capas. Devuelve las capas y la subida medida (dB).
     */
    private fun layersWithDrop(sr: Int, beatMs: Double, swapFrame: Int, frames: Int, highB: FloatArray, changeOf: (Layers) -> Int): Pair<Layers, Double> {
        val plain = Layers(sr, beatMs, swapFrame, frames)
        val change = changeOf(plain)
        val rise = hfRiseDb(highB, change - 4 * plain.beat, change)
        return (if (rise >= RISER_OWN_DB) Layers(sr, beatMs, swapFrame, frames, dropB = true) else plain) to rise
    }

    /** Cuánto (dB) crecen los agudos de [stereo] en `[from, to)`: el último cuarto frente a la primera mitad. */
    private fun hfRiseDb(stereo: FloatArray, from: Int, to: Int): Double {
        val frames = stereo.size / 2
        if (from < 1 || to > frames || to - from < 8) return 0.0
        fun power(a: Int, b: Int): Double {
            var s = 0.0
            for (f in a until b) {
                val l = stereo[f * 2] - stereo[(f - 1) * 2]
                val r = stereo[f * 2 + 1] - stereo[(f - 1) * 2 + 1]
                s += (l * l + r * r).toDouble()
            }
            return s / max(1, b - a)
        }
        val len = to - from
        return 10.0 * log10((power(to - len / 4, to) + 1e-12) / (power(from, from + len / 2) + 1e-12))
    }

    /** [slam]: todo lo de B entra a la vez en el cambio de graves ([DjBridgeSpec.dropCut]) y A se va de golpe con él. */
    internal class Layers(sr: Int, beatMs: Double, swapFrame: Int, private val frames: Int, dropB: Boolean = false, slam: Boolean = false) {
        val dropB = dropB || slam
        val beat = (beatMs / 1000.0 * sr).roundToInt().coerceAtLeast(1)
        private val bar = beat * 4
        val bass = ((swapFrame.toDouble() / bar).roundToInt() * bar)
            .coerceIn(min(bar, frames / 2), max(min(bar, frames / 2), frames - 2 * bar))
        val drumsIn = (bass + (if (slam) 0 else DRUMS_AFTER_BASS_BARS * bar)).coerceIn(beat, max(beat, frames - beat))
        val musicIn = (bass + (if (slam) 0 else MUSIC_AFTER_BASS_BARS * bar)).coerceAtMost(max(bass, frames - beat))
        /** Hasta dónde dura la música de A si se va cuando entra la de B ([aMusic] con `at` = [musicIn]). */
        private val aMusicGone = min(musicIn + A_MUSIC_FADE_BARS * bar, frames)
        /** El tramo en el que golpes y resto llevan ganancias distintas (en A o en B): solo ahí hay que separarlos. */
        val splitFrom = (min(bass, drumsIn) - beat).coerceAtLeast(0)
        val splitTo = (if (dropB) max(musicIn, max(bass, drumsIn)) else max(aMusicGone, max(musicIn, max(bass, drumsIn)))) + 1
        fun up(i: Int, at: Int): Float {
            if (i <= at - beat) return 0f
            if (i >= at) return 1f
            return sin(smoothStep((i - (at - beat)).toFloat() / beat) * PI.toFloat() * 0.5f)
        }
        fun down(i: Int, at: Int): Float {
            if (i <= at - beat) return 1f
            if (i >= at) return 0f
            return cos(smoothStep((i - (at - beat)).toFloat() / beat) * PI.toFloat() * 0.5f)
        }
        /**
         * Los golpes de arriba de A: siguen durante el compás del cambio de graves y se van cuando están los de B. Si B
         * entra con su propia subida ([dropB]), se van de golpe con los graves, como antes del 12/12.
         */
        fun aDrums(i: Int) = if (dropB) down(i, bass) else fadeOut(i, bass - beat, drumsIn)
        /** La música de A: empieza a irse cuando sube lo de B que la sustituye ([at]) y se funde con ello en compases. */
        fun aMusic(i: Int, at: Int) = if (dropB) down(i, at) else fadeOut(i, at - beat, min(at + A_MUSIC_FADE_BARS * bar, frames))
        /** Dónde se acaba de ir la música de A con [aMusic] (`at` igual). */
        fun aMusicGoneAt(at: Int) = if (dropB) at else min(at + A_MUSIC_FADE_BARS * bar, frames)
        private fun fadeOut(i: Int, from: Int, to: Int): Float {
            if (i <= from) return 1f
            if (i >= to) return 0f
            return cos(smoothStep((i - from).toFloat() / max(1, to - from)) * PI.toFloat() * 0.5f)
        }
    }

    /** Los golpes de medios + agudos en un tramo; fuera, 0 (ahí golpes y resto llevan la misma ganancia). */
    private class UpperDrums(private val fromSample: Int, private val drums: FloatArray) {
        fun at(sample: Int): Float {
            val k = sample - fromSample
            return if (k >= 0 && k < drums.size) drums[k] else 0f
        }
    }

    /**
     * Graves de la voz (escucha 56, 15/12). El separador deja en la voz un resto del bajo por debajo de ~74 Hz: en las ocho
     * voces de R55, unos −35 dB de la voz y en contrafase con el bajo de su instrumental (correlación −0,65 a −0,94). Si la
     * voz y su bajo llevan ganancias distintas (la voz de A sobre los graves de B), ese resto suena solo: un bajo fantasma.
     *
     * Pasa a [bass] lo que [voice] tiene por debajo de [VOICE_SUB_HZ] (filtro de fase cero, así `voice + bass` no cambia),
     * solo en los bloques de [VOICE_SUB_BLOCK_SEC] en los que ese subgrave sigue al bajo (|correlación| ≥
     * [VOICE_SUB_MIN_CORR]) y se oiría: lo que cambia al moverlo (el subgrave por `|voiceGain − bassGain|`) llega a
     * [VOICE_SUB_MASKED_DB] del subgrave que suena con él (el de [bass] por `bassGain` más el de [other] por `otherGain`) y a
     * [VOICE_SUB_FLOOR]. Entre bloques, con un fundido. Un grave propio de la voz no sigue al bajo y se queda; un resto tapado
     * por los graves que suenan, también. Sin ningún bloque así no toca nada (mismo PCM). Devuelve la parte movida (0..1).
     * Sin ganancias, la voz se oye sola (sin bajo): cuenta cualquier resto que siga al bajo.
     */
    internal fun returnVoiceSubBass(
        voice: FloatArray,
        bass: FloatArray,
        sr: Int,
        voiceGain: (Int) -> Float = { 1f },
        bassGain: (Int) -> Float = { 0f },
        other: FloatArray? = null,
        otherGain: (Int) -> Float = { 0f },
    ): Double {
        val frames = min(voice.size, bass.size) / 2
        val block = (VOICE_SUB_BLOCK_SEC * sr).roundToInt().coerceAtLeast(64)
        val blocks = frames / block
        if (blocks < 2) return 0.0
        fun mid(x: FloatArray) = FloatArray(frames) { if (it * 2 + 1 < x.size) 0.5f * (x[it * 2] + x[it * 2 + 1]) else 0f }
        val lowV = mid(voice).also { zeroPhaseSubBass(it, sr) }
        val lowB = mid(bass).also { zeroPhaseSubBass(it, sr) }
        val lowO = other?.let { mid(it).also { o -> zeroPhaseSubBass(o, sr) } }
        val masked = 10.0.pow(VOICE_SUB_MASKED_DB / 10.0)
        val follows = BooleanArray(blocks) { k ->
            val from = k * block
            val to = if (k == blocks - 1) frames else from + block
            var vv = 0.0
            var bb = 0.0
            var vb = 0.0
            var heard = 0.0
            var bed = 0.0
            for (f in from until to) {
                val v = lowV[f].toDouble()
                val b = lowB[f].toDouble()
                vv += v * v; bb += b * b; vb += v * b
                val g = bassGain(f)
                val change = v * (voiceGain(f) - g)
                val playing = b * g + (lowO?.get(f) ?: 0f) * otherGain(f)
                heard += change * change; bed += playing * playing
            }
            val n = (to - from).toDouble()
            bb > 0.0 && abs(vb) / sqrt(vv * bb) >= VOICE_SUB_MIN_CORR &&
                heard / n >= VOICE_SUB_FLOOR * VOICE_SUB_FLOOR && heard >= masked * bed
        }
        val moved = follows.count { it }
        if (moved == 0) return 0.0
        // Cuánto se mueve en cada trama: 1 o 0 en el centro de cada bloque y un fundido de un bloque entre centros.
        fun share(f: Int): Float {
            val x = (f - block / 2).toFloat() / block
            if (x <= 0f) return if (follows[0]) 1f else 0f
            val k = x.toInt()
            if (k >= blocks - 1) return if (follows[blocks - 1]) 1f else 0f
            val a = if (follows[k]) 1f else 0f
            val b = if (follows[k + 1]) 1f else 0f
            return if (a == b) a else a + (b - a) * smoothStep(x - k)
        }
        val low = lowV
        for (ch in 0..1) {
            for (f in 0 until frames) low[f] = voice[f * 2 + ch]
            zeroPhaseSubBass(low, sr)
            for (f in 0 until frames) {
                val d = low[f] * share(f)
                voice[f * 2 + ch] -= d
                bass[f * 2 + ch] += d
            }
        }
        return moved.toDouble() / blocks
    }

    /** Paso bajo Butterworth de orden 4 en [VOICE_SUB_HZ], hacia delante y hacia atrás (fase cero), en el sitio. */
    private fun zeroPhaseSubBass(x: FloatArray, sr: Int) {
        for (reverse in listOf(false, true)) {
            val f1 = DjDsp.Biquad.lowpass(VOICE_SUB_HZ, sr, 0.5411961)
            val f2 = DjDsp.Biquad.lowpass(VOICE_SUB_HZ, sr, 1.306563)
            for (n in x.indices) {
                val i = if (reverse) x.size - 1 - n else n
                x[i] = f2.processSample(f1.processSample(x[i].toDouble())).toFloat()
            }
        }
    }

    /**
     * Los golpes de medios + agudos de [bands] ([DjDsp.percussiveStereo]) en `[from, to)` (frames), con contexto a cada
     * lado para el espectrograma. Antes se separaba el cruce entero: en un mashup de 28 s, ~120 MB por canción y el banco
     * de escucha se quedó sin memoria (11/12). El tramo de capas son ~2 compases.
     */
    private fun upperDrums(bands: DjDsp.ThreeBandStereo, sr: Int, from: Int, to: Int): UpperDrums {
        val frames = bands.mid.size / 2
        val lo = (from - SPLIT_CONTEXT_FRAMES).coerceIn(0, frames)
        val hi = (to + SPLIT_CONTEXT_FRAMES).coerceIn(lo, frames)
        val a = from.coerceIn(lo, hi) - lo
        val b = to.coerceIn(lo, hi) - lo
        if (b <= a) return UpperDrums(0, FloatArray(0))
        val upper = FloatArray((hi - lo) * 2) { bands.mid[lo * 2 + it] + bands.high[lo * 2 + it] }
        val drums = DjDsp.percussiveStereo(upper, sr)
        return UpperDrums((lo + a) * 2, drums.copyOfRange(a * 2, b * 2))
    }

    private data class StretchedStemsB(
        val mix: FloatArray,
        val vocals: FloatArray,
        val instrumental: FloatArray,
        val rawFrames: Int,
    )

    /** Estira los stems de A a la vez. [wsola]: con el método antiguo ([DjDsp.wsolaStemsStereo]). */
    private fun stretchOutStemsSegment(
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
        if (!wsola) return DjDsp.timeStretchTwoStemsStereo(rawVoc, rawInst, sr, curve)
        val rawMix = DjDsp.sliceStereo(sliceA, startFrame, rawFrames)
        scaleStereoInPlace(rawMix, gainA)
        val (_, voc, inst) = DjDsp.wsolaStemsStereo(rawMix, rawVoc, rawInst, sr, curve)
        return voc to inst
    }

    /** Estira B y sus stems a la vez para garantizar `bVoc + bInst == bFull` sin cortes al relevar. [wsola]: como en A. */
    private fun prepareStretchedStemsB(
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
            if (wsola) DjDsp.wsolaStemsStereo(rawMix, rawVoc, rawInst, sr, speedB)
            else DjDsp.timeStretchStemsStereo(rawMix, rawVoc, rawInst, sr, speedB)
        return StretchedStemsB(sMix, sVoc, sInst, rawFrames)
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
    private class IntroLoopPlan(val loop: IntroLoop, val cutFrame: Int, val drumsBack: Int, val extraBMs: Long)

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
    private fun introLoopPlan(
        spec: DjBridgeSpec,
        aVoc: FloatArray,
        aFrames: Int,
        stB: SeparatedStems,
        entryBFrame: Int,
        originB: Long,
        ratioA: Double,
        ratioB: Double,
        shiftBMs: Double,
        beatMs: Double,
        gapMs: Double,
        sr: Int,
        notes: MutableList<String>? = null,
    ): IntroLoopPlan? {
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
    private fun openLoopFilter(inst: FloatArray, from: Int, to: Int, beat: Int, sr: Int) {
        val until = min(to, inst.size / 2)
        if (until <= from) return
        val hz = FloatArray(until) { i ->
            val u = ((i - from).toFloat() / (until - from)).coerceIn(0f, 1f)
            (LOOP_FILTER_FROM_HZ * (LOOP_FILTER_TO_HZ / LOOP_FILTER_FROM_HZ).pow(u.toDouble())).toFloat()
        }
        val wet = DjDsp.svfSweepStereo(inst.copyOf(until * 2), sr, hz, highpass = false, resonance = 0.8f, steep24Db = false)
        for (i in 0 until until) {
            val u = ((until - i).toFloat() / beat).coerceIn(0f, 1f)
            for (ch in 0..1) inst[i * 2 + ch] = wet[i * 2 + ch] * u + inst[i * 2 + ch] * (1f - u)
        }
    }

    /**
     * La voz de A movida [DjBridgeSpec.voiceShiftA] semitonos desde el hueco más callado (100 ms) a ±2 s del cambio de base:
     * antes suena con la base de A, en su tono; después, con la de B. El instrumental no se toca.
     */
    internal fun withShiftedVoice(stems: SeparatedStems, spec: DjBridgeSpec, originA: Long): SeparatedStems {
        val sr = stems.sampleRate
        val voice = stems.vocals
        val hop = sr / 100
        val blocks = voice.size / 2 / hop
        if (spec.voiceShiftA == 0 || blocks < 40) return stems
        fun block(ms: Double) = ((ms - originA) / 10.0).roundToInt()
        val swap = block(spec.cueOutStartMs + spec.transitionDurationMs * spec.outgoingTempoRatio * spec.bassSwapFrac)
        val env = DoubleArray(blocks) { k ->
            var e = 0.0
            for (i in k * hop until (k + 1) * hop) { val m = 0.5 * (voice[i * 2] + voice[i * 2 + 1]); e += m * m }
            sqrt(e / hop)
        }
        val lo = max(block(spec.cueOutStartMs.toDouble()), swap - 200).coerceIn(0, blocks - 12)
        val hi = (swap + 200).coerceIn(lo, blocks - 12)
        val gap = (lo..hi).minByOrNull { k -> (k until k + 10).sumOf { env[it] } + 1e-4 * abs(k - swap) } ?: return stems
        val at = (gap + 5) * hop
        // Con margen a los lados: el estirado necesita contexto. Solo se calcula lo que se oye.
        val from = max(0, at - sr / 2)
        val shifted = DjDsp.pitchShiftStereo(voice.copyOfRange(from * 2, voice.size), sr, spec.voiceShiftA)
        val fade = sr / 20
        val out = voice.copyOf()
        for (i in at until voice.size / 2) {
            val u = smoothStep(((i - at).toFloat() / fade).coerceIn(0f, 1f))
            for (ch in 0..1) out[i * 2 + ch] = voice[i * 2 + ch] * (1f - u) + shifted[(i - from) * 2 + ch] * u
        }
        return SeparatedStems(out, stems.instrumental, sr)
    }

    /**
     * Bucle con vueltas: B sin voz hasta [LOOP_PICKUP_SEC] antes de su verso ([verseFrame], en tramas del tramo), donde
     * vuelve con un fundido de 20 ms. Los tres tramos a la vez (`voz + resto == B`). La intro puede traer coros o restos
     * de voz de la separación que no deben repetirse (How Long, 12/12: la mitad de la voz del verso); mientras A canta, la
     * de B ya está cerrada por el relevo, pero el final del tramo de B sigue en el bucle si el cruce acaba antes.
     */
    private fun muteVoiceBeforeVerse(mix: FloatArray, voc: FloatArray, inst: FloatArray, verseFrame: Int, sr: Int) {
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
    private fun sliceLooped(src: FloatArray, startFrame: Int, lengthFrames: Int, loop: IntroLoop, sr: Int): FloatArray {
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
    private fun reverseAPocket(p: Float): Float = 1f - 0.24f * smoothStep((p / 0.10f).coerceIn(0f, 1f))

    /**
     * Pulso continuo ([DjBridgeSpec.pulseLoopFromMs]) en tramas: la costura ([seamFrame]) y la celda ([cellStartFrame],
     * [cellFrames]) en el tramo de A; en el cruce, hasta dónde suena el bucle ([untilFrame], cuando llega el pulso de B) y
     * cuánto tarda en irse ([fadeFrames], un compás). [rawFrames]: lo que hay que leer de A desde el arranque del cruce.
     */
    private class PulseLoop(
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
    private fun pulseLoopOf(
        spec: DjBridgeSpec,
        originA: Long,
        originB: Long,
        startAFrame: Int,
        rawAFrames: Int,
        entryBFrame: Int,
        ratioA: Double,
        ratioB: Double,
        targetBpm: Double,
        sliceAFrames: Int,
        sliceBFrames: Int,
        sr: Int,
        notes: MutableList<String>?,
    ): PulseLoop? {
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
        if (cellFrames <= 0 || cellStart - seamXf < 0 || cellStart + cellFrames > min(seam, sliceAFrames)) return none("la celda no está en A antes de la costura")
        if (seam <= startAFrame || seam > startAFrame + rawAFrames) return none("la costura cae fuera del cruce")
        val until = ((((spec.pulseLoopUntilBMs - originB) / 1000.0) * sr - entryBFrame) / ratioB).roundToInt()
        val seamOut = (seam - startAFrame) / ratioA
        if (until - seamOut < cellFrames / ratioA * 0.9) return none("el pulso de B llega antes de una vuelta")
        val glideRawB = DjTempoMatch.renderedGlideMs(targetBpm, ratioB) / 1000.0 * sr * (ratioB + 1.0) * 0.5
        if (entryBFrame + until * ratioB + glideRawB + 0.2 * sr > sliceBFrames) return none("B no está decodificado hasta su pulso")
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
    private fun stretchOutStemsLooped(
        stemsA: SeparatedStems,
        startFrame: Int,
        rawFrames: Int,
        ratioA: Double,
        gainA: Float,
        sr: Int,
        loop: PulseLoop,
    ): Triple<FloatArray, FloatArray, FloatArray> {
        val n = loop.rawFrames
        val inst = sliceTailLooped(stemsA.instrumental, startFrame, n, loop, sr)
        val voc = DjDsp.sliceStereo(stemsA.vocals, startFrame, rawFrames).copyOf(n * 2)
        scaleStereoInPlace(voc, gainA)
        scaleStereoInPlace(inst, gainA)
        if (!DjTempoMatch.isStretched(ratioA)) return Triple(voc.copyOf(rawFrames * 2), inst.copyOf(rawFrames * 2), inst)
        val curve = outRampCurve(n, ratioA, outRampFrames(rawFrames, OUT_RAMP_STEMS_SEC, sr))
        // Las tramas del cruce, como las cuenta el estirado sin bucle (la suma de 1/velocidad de su tramo).
        var est = 0.0
        for (i in 0 until rawFrames) est += 1.0 / curve[i].coerceIn(0.55f, 1.85f)
        val crossFrames = est.roundToInt()
        val (sVoc, sInst) = DjDsp.timeStretchTwoStemsStereo(voc, inst, sr, curve)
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

    /**
     * Los golpes de [stereo] (todas las bandas, [DjDsp.percussiveStereo]) en `[from, to)` frames, por trozos de 3 s con
     * contexto a cada lado: la memoria no crece con el tramo (unos 4 MB por segundo separado de una vez).
     */
    private fun percussiveRange(stereo: FloatArray, sr: Int, from: Int, to: Int): UpperDrums {
        val frames = stereo.size / 2
        val a = from.coerceIn(0, frames)
        val b = to.coerceIn(a, frames)
        val drums = FloatArray((b - a) * 2)
        val chunk = 3 * sr
        val ctx = 2 * SPLIT_CONTEXT_FRAMES
        var s = a
        while (s < b) {
            val e = min(b, s + chunk)
            val lo = (s - ctx).coerceAtLeast(0)
            val hi = (e + ctx).coerceAtMost(frames)
            val part = DjDsp.percussiveStereo(DjDsp.sliceStereo(stereo, lo, hi - lo), sr)
            System.arraycopy(part, (s - lo) * 2, drums, (s - a) * 2, (e - s) * 2)
            s = e
        }
        return UpperDrums(a * 2, drums)
    }

    /** Ganancias del relevo de voces: `a` (1 → 0) para la voz de A y `b` (0 → 1) para la de B; nunca las dos > 0. */
    internal class VocalHandoff(val a: FloatArray, val b: FloatArray, val cutFrame: Int, val bStartFrame: Int, val echoEndFrame: Int)

    /** Para el log del render: dónde se va la voz de A (fundido) y dónde se abre la de B, en segundos del cruce. */
    private fun handoffNote(h: VocalHandoff, sr: Int): String {
        val from = h.a.indexOfFirst { it < 0.999f }.takeIf { it >= 0 } ?: h.a.size
        val to = h.a.indexOfFirst { it <= 0f }.takeIf { it >= 0 } ?: h.a.size
        return "voz de A: fundido %.2f–%.2f s, B abre en %.2f s".format(from / sr.toDouble(), to / sr.toDouble(), h.bStartFrame / sr.toDouble())
    }

    /**
     * Versos de la letra dentro del cruce, en tramas del cruce: [aLines] y [bLines] (de inicio a fin cantado) y
     * [bVerseStarts] (versos de B que abren estrofa o sección). Son pistas: la letra puede venir de otra versión del audio
     * y desfasada, así que la envolvente de cada voz sigue mandando.
     */
    internal class VocalCues(val aLines: List<IntRange>, val bLines: List<IntRange>, val bVerseStarts: IntArray)

    /**
     * Los versos de la letra del [spec] en tramas del cruce: A suena desde `cueOutStartMs` a [ratioA] (aprox.: la rampa
     * del principio se la come el cuadre con la voz de [vocalHandoff]) y B desde `entryInMs + shiftBMs` a [ratioB].
     */
    private fun vocalCuesOf(
        spec: DjBridgeSpec,
        frames: Int,
        sr: Int,
        ratioA: Double,
        ratioB: Double,
        shiftBMs: Double,
        loopExtraBMs: Long = 0L,
    ): VocalCues? {
        if (spec.vocalLinesAMs.isEmpty() && spec.vocalLinesBMs.isEmpty()) return null
        fun frameOf(ms: Double) = (ms / 1000.0 * sr).roundToInt()
        fun aFrame(ms: Long) = frameOf((ms - spec.cueOutStartMs) / ratioA)
        // Con el bucle de la intro, lo que B canta desde su verso llega [loopExtraBMs] más tarde.
        fun bFrame(ms: Long) =
            frameOf((ms + (if (loopExtraBMs > 0L && ms >= spec.introLoopAtBMs) loopExtraBMs else 0L) - spec.entryInMs - shiftBMs) / ratioB)
        fun inside(r: IntRange) = r.last >= 0 && r.first < frames
        return VocalCues(
            aLines = spec.vocalLinesAMs.map { aFrame(it.first)..aFrame(it.last) }.filter(::inside),
            bLines = spec.vocalLinesBMs.map { bFrame(it.first)..bFrame(it.last) }.filter(::inside),
            bVerseStarts = spec.verseStartsBMs.map(::bFrame).filter { it in 0 until frames }.toIntArray(),
        )
    }

    /**
     * Relevo de voces sin solape para los cuadres con stems. Iago, 11/12: «¿por qué no haces fade out de la letra de A?»,
     * «se os pasa un poco de voz justo antes de que entre la voz de B», «muy brusco cómo entra la voz de B»; y tras oír
     * esta versión: «que la letra de B entre al principio de un verso», «el calling a bad romance se corta, hay sitio»,
     * «la voz de B puede entrar antes, no hay letra de A antes pegada».
     * - A acaba su frase entera y se funde un pulso después (0,3–0,7 s): el corte va cerca de [nominalP], entre
     *   [earliestP] y [latestP] del cruce, donde su voz calla y sin partir un verso de la letra ([cues]). Antes de
     *   [earliestP] solo si A ya no canta; después de [latestP] (hasta un 25 % más) si es lo que cuesta acabar el verso.
     *   Partir un verso cuesta más que cortar antes, al acabar el anterior (Iago, 12/12: «corta la letra», en What I've
     *   Done → OVER MY HEAD y Payphone → How Long el último verso de A pasaba del final del cruce). Si otro verso de A
     *   empieza enseguida, su fundido acaba antes (como poco 60 ms) para que no se cuele. [cutCost] añade lo que cueste
     *   cada corte para quien llama (el bucle de la intro de B: lo que esperan los golpes de B).
     * - B no se abre hasta pulso y cuarto después del corte (o [gapMs], si es más); el eco de A se apaga un pulso antes.
     * - B se abre en 40 ms justo antes de empezar un verso (mejor si abre estrofa) o donde calla, nunca a mitad de verso.
     *   Espera como mucho 2 compases; si canta seguido y no hay dónde, entra con un fundido de 2 pulsos.
     */
    internal fun vocalHandoff(
        aVoc: FloatArray,
        bVoc: FloatArray,
        frames: Int,
        sr: Int,
        beatMs: Double,
        earliestP: Float,
        nominalP: Float,
        latestP: Float,
        gapMs: Double = 60.0,
        cues: VocalCues? = null,
        cutCost: ((Int) -> Double)? = null,
        bNotBefore: Int = 0,
    ): VocalHandoff {
        val n = frames.coerceAtLeast(1)
        val beat = (beatMs / 1000.0 * sr).coerceAtLeast(1.0)
        val fadeOut = (beatMs.coerceIn(300.0, 700.0) / 1000.0 * sr).roundToInt().coerceAtLeast(1)
        val minGap = (max(gapMs, beatMs * 1.25) / 1000.0 * sr).roundToInt()
        val riseFast = (0.040 * sr).roundToInt().coerceAtLeast(1)
        val riseSlow = (beat * 2.0).roundToInt().coerceAtLeast(riseFast)
        val maxWait = (beat * 8.0).roundToInt()
        // Envolventes en bloques de 20 ms (canal medio), con sumas acumuladas para medias rápidas.
        val block = voiceBlock(sr)
        val blocks = (n + block - 1) / block
        fun prefix(values: DoubleArray): DoubleArray {
            val p = DoubleArray(values.size + 1)
            for (k in values.indices) p[k + 1] = p[k] + values[k]
            return p
        }
        val envA = voiceEnvelope(aVoc, n, sr)
        val envB = voiceEnvelope(bVoc, n, sr)
        val peakA = (envA.maxOrNull() ?: 0.0) + 1e-9
        val peakB = (envB.maxOrNull() ?: 0.0) + 1e-9
        val sumA = prefix(DoubleArray(blocks) { envA[it] / peakA })
        val sumB = prefix(DoubleArray(blocks) { envB[it] / peakB })
        /** Media (0–1) entre dos tramas de unas sumas acumuladas por bloque. */
        fun mean(sum: DoubleArray, fromFrame: Int, toFrame: Int): Double {
            val b0 = (fromFrame / block).coerceIn(0, blocks - 1)
            val b1 = (toFrame / block).coerceIn(b0 + 1, blocks)
            return (sum[b1] - sum[b0]) / (b1 - b0)
        }
        // La letra puede venir de otra versión del audio o ir desfasada: se cuadra con la voz separada (hasta ±1,5 s) y,
        // si no se le parece, no se usa. Si la voz no calla nunca, no hay con qué contrastarla y se usa tal cual.
        // A: la letra tal cual vale si su voz suena más dentro de los versos que fuera. Sus coros y la reverb de los stems no
        // dejan que se parezca más (12/12: correlación 0,11–0,19 en Payphone y What I've Done, con la letra bien), y sin
        // ella el corte caía en el primer hueco entre dos palabras.
        val shiftA = lyricShiftFrames(cues?.aLines.orEmpty(), envA, peakA, block, sr)
            ?: 0.takeIf { lyricFitAtZero(cues?.aLines.orEmpty(), envA, peakA, block) >= A_LINES_MIN_FIT }
        val shiftB = lyricShiftFrames(cues?.bLines.orEmpty(), envB, peakB, block, sr)
        fun List<IntRange>.moved(by: Int?) = if (by == null) emptyList() else map { (it.first + by)..(it.last + by) }
        // Pistas de la letra por bloque: A canta un verso, B está a mitad de verso, B empieza verso (1) o estrofa (2).
        val aLines = cues?.aLines.orEmpty().moved(shiftA)
        val bLines = cues?.bLines.orEmpty().moved(shiftB)
        val ms150 = (0.150 * sr).roundToInt()
        val ms80 = (0.080 * sr).roundToInt()
        val ms60 = (0.060 * sr).roundToInt()
        val ms20 = (0.020 * sr).roundToInt()
        val ms100 = (0.100 * sr).roundToInt()
        val lead = (0.250 * sr).roundToInt()
        val aLineCover = prefix(DoubleArray(blocks) { b -> if (aLines.any { b * block in it }) 1.0 else 0.0 })
        val aInsideLine = BooleanArray(blocks) { b -> val f = b * block; aLines.any { f > it.first + ms150 && f < it.last + ms60 } }
        // Letra que no se puede contrastar con la voz (no calla entre versos: legato, reverb): pesa menos, pero pesa. Ronda
        // 51, «corta la letra»: I Run → Solitude cortaba a los 11,62 s dentro de 11,52–12,36 y The Things I Do For Love →
        // Gabriela a los 22,24 dentro de 20,90–23,85.
        val rawALines = if (shiftA == null) cues?.aLines.orEmpty() else emptyList()
        val aInsideRawLine = BooleanArray(blocks) { b -> val f = b * block; rawALines.any { f > it.first + ms150 && f < it.last - ms150 } }
        // Cortar justo después de que A empiece un verso deja colarse su principio: cuanto más tarde, peor.
        val aLeak = DoubleArray(blocks) { b ->
            val f = b * block
            aLines.firstOrNull { f > it.first && f <= it.first + ms150 }?.let { 0.5 * (f - it.first) / ms150 } ?: 0.0
        }
        val bInsideLine = BooleanArray(blocks) { b -> val f = b * block; bLines.any { f > it.first + ms80 && f < it.last } }
        val verseStarts = if (shiftB == null) emptySet() else cues?.bVerseStarts?.map { it + shiftB }?.toSet().orEmpty()
        val bOpensLine = IntArray(blocks) { b ->
            val f = b * block
            val line = bLines.firstOrNull { it.first in f..(f + lead) }
            when {
                line == null -> 0
                verseStarts.any { abs(it - line.first) <= ms150 } -> 2
                else -> 1
            }
        }
        val quietSpan = (beat * 0.75).roundToInt()
        val breath = (0.100 * sr).roundToInt()
        val lastStart = (n - riseFast - 1).coerceAtLeast(0)
        val hiCap = (lastStart - minGap).coerceAtLeast(0)
        // B espera a [bNotBefore] (sin pasar de donde aún cabe su fundido lento); abrirse antes cuesta [B_EARLY_COST] por
        // pulso. Con un tope fijo, si A dejaba de cantar mucho antes, quedaba un hueco sin voz o B entraba a mitad de verso
        // (Me Gusta → Vaina Loca, ronda 19: «hueco», «faltan las letras por encima de las instrumentales», 4 s sin voz).
        val bFloor = bNotBefore.coerceAtMost(min(lastStart, n - riseSlow - 1)).coerceAtLeast(0)
        val first = 0
        val lo = (earliestP * (n - 1)).roundToInt().coerceIn(first, max(first, hiCap))
        val hi = (latestP * (n - 1)).roundToInt().coerceIn(lo, max(lo, hiCap))
        val hiExt = ((latestP + 0.25f).coerceAtMost(0.95f) * (n - 1)).roundToInt().coerceIn(hi, max(hi, hiCap))
        val nominal = (nominalP * (n - 1)).roundToInt().coerceIn(lo, hi)
        val span = max(1, hi - lo).toDouble()
        var cut = nominal
        var start = (nominal + minGap).coerceAtMost(lastStart)
        var slow = false
        var best = Double.POSITIVE_INFINITY
        var c = first
        while (c <= hiExt) {
            val cb = (c / block).coerceIn(0, blocks - 1)
            // A tiene que callar justo después del corte y no partir un verso de su letra.
            var costC = mean(sumA, c, c + quietSpan) + (if (aInsideLine[cb]) A_SPLIT_LINE_COST else 0.0) + aLeak[cb] +
                (if (aInsideRawLine[cb]) A_SPLIT_RAW_LINE_COST else 0.0) +
                0.35 * abs(c.coerceIn(lo, hi) - nominal) / span + 4.0 * max(0, c - hi) / n + (cutCost?.invoke(c) ?: 0.0)
            // Antes de la ventana solo si A ya no canta hasta ella (lo que se pierde de su voz cuesta, y más cuanto más:
            // si no, cortar al principio del cruce costaba lo mismo que un verso antes). Con el peso de 2 en vez de 4, lo que
            // esperan los golpes del bucle llevaba el corte de What I've Done a 1,4 s, antes de su primer verso.
            if (c < lo) {
                val sings = if (aLines.isNotEmpty()) {
                    (aLineCover[(lo / block).coerceIn(0, blocks)] - aLineCover[cb]) / max(1, (lo - c) / block)
                } else mean(sumA, c, lo)
                val lost = max(sings, mean(sumA, c, lo))
                costC += 0.05 + 1.5 * lost + 4.0 * lost * (lo - c) / n
            }
            if (costC - 0.5 < best) {
                var s = c + minGap
                // Como mucho 2 compases esperando a un verso de B (desde [bNotBefore], si es más tarde); si no llega, entra
                // con un fundido (Ditto → ETA, 11/12: en un mashup con su voz, B se quedaba 10 s muda esperando).
                val sMax = min(lastStart, max(s, bFloor) + maxWait)
                while (s <= sMax) {
                    val sb = (s / block).coerceIn(0, blocks - 1)
                    val opens = bOpensLine[sb]
                    // B no debe estar cantando justo antes de abrirse; si la letra dice que ahí empieza verso, basta con
                    // la respiración de antes (100 ms).
                    val singing = mean(sumB, s - (if (opens > 0) breath else quietSpan), s + block)
                    // Justo antes de un verso suyo no hace falta el fundido lento: sube antes y llega entera al verso.
                    val isSlow = singing >= 0.12 && opens == 0
                    if (!isSlow || s + riseSlow <= n) {
                        val waitBeats = (s - c - minGap) / beat
                        val cost = costC + singing + (if (isSlow) 0.5 else 0.0) + (if (bInsideLine[sb]) 1.0 else 0.0) -
                            (when (opens) { 2 -> 0.5; 1 -> 0.2; else -> 0.0 }) +
                            0.02 * min(waitBeats, 4.0) + 0.06 * max(0.0, waitBeats - 4.0) + B_EARLY_COST * max(0, bFloor - s) / beat
                        if (cost < best) {
                            best = cost
                            cut = c
                            start = s
                            slow = isSlow
                        }
                    }
                    s += block
                }
            }
            c += block
        }
        // Si el margen habitual (1,25 pulsos) parte un verso, buscar una respiración real más
        // corta entre las dos frases. Cambiar solo las voces, sin mover el intercambio de bases.
        val interrupted = aLines.firstOrNull {
            it.last > cut + ms60 && (cut in it || (it.first > cut && it.last <= start &&
                mean(sumB, cut, it.last) < 0.10))
        }
        var closeRelay = false
        if (interrupted != null && interrupted.last <= min(lastStart, (n * 0.95).toInt()) &&
            interrupted.last - cut <= 6 * beat && mean(sumA, interrupted.last, interrupted.last + ms100) < 0.10
        ) {
            val end = interrupted.last
            val onset = bLines.asSequence().map { it.first }.filter {
                it in (end + ms150)..min(lastStart, end + minGap) && it >= bFloor &&
                    mean(sumB, it - ms100, it) < 0.10 && mean(sumB, it, it + ms100) > 0.12
            }.minOrNull()
            if (onset != null && mean(sumA, end, onset) < 0.10) {
                closeRelay = true
                cut = end
                start = onset
                slow = false
            }
        }
        // Fundido de A. Escucha 8785 (12/12): «A sale muy brusca la letra», «salida de la letra de A muy brusca», «corta la
        // letra»; en esos renders el verso siguiente de A empezaba 10–80 ms después del corte (o 50 ms antes) y A se iba en
        // 60–80 ms, a veces con el arranque de ese verso. Ahora el fundido acaba 20 ms antes de su verso siguiente y dura
        // [A_MIN_FADE_BEATS] pulsos (≥ 250 ms; uno entero si hay sitio): si no cabe tras el corte, empieza antes. Solo si su
        // voz calla antes del verso siguiente (respira: 40 ms por debajo de [A_TAIL_LEVEL] de su máximo) empieza 100 ms
        // antes de ese silencio, y la palabra se oye entera; la letra sola no basta (sus versos se tocan o se solapan, y
        // esperar a su final dejaba otra vez 60 ms en NEVER GOING BACK → Toxic). Si A ya no suena ahí (a menos de
        // [A_QUIET_AT_CUT] de su máximo), el de siempre: no hay nada que suavizar (así La Favorita → Feel This Moment, el 5
        // de Iago, sigue igual).
        val nextA = aLines.filter { it.first + ms150 > cut }.minByOrNull { it.first }
        val minFadeA = min(fadeOut, max((0.25 * sr).roundToInt(), (beat * A_MIN_FADE_BEATS).roundToInt()))
        val aQuiet = mean(sumA, (cut - minFadeA).coerceAtLeast(0), min(n, cut + minFadeA)) < A_QUIET_AT_CUT
        // Sin letra de A que valga, la palabra que empieza tras el primer hueco (40 ms por debajo de [A_TAIL_LEVEL]) hace
        // de verso siguiente. 512 → Una Nota (ronda 50, «corta una palabra», «voz de A brusca»): A canta seguido, con
        // huecos de 80–200 ms entre palabras, y su fundido de un pulso cruzaba dos palabras.
        val nextWordA = if (aLines.isNotEmpty() || aQuiet) null else {
            val cb = (cut / block).coerceIn(0, blocks - 1)
            val lastB = min(blocks - 1, (cut + fadeOut) / block)
            fun low(b: Int) = envA[b] / peakA < A_TAIL_LEVEL
            (cb + 2..lastB).firstOrNull { b -> !low(b) && low(b - 1) && low(b - 2) }?.let { it * block }
        }
        var fadeEnd: Int
        var fadeStart: Int
        if (closeRelay) {
            fadeStart = cut
            fadeEnd = min(cut + ms100, start - riseFast)
        } else if (aQuiet) {
            fadeStart = cut
            fadeEnd = cut + (nextA?.let { (it.first - cut).coerceIn(ms60, fadeOut) } ?: fadeOut)
        } else {
            fadeEnd = min(cut + fadeOut, (nextA?.first ?: nextWordA)?.let { it - ms20 } ?: Int.MAX_VALUE).coerceAtLeast(1)
            val sungUntil = ((fadeEnd - 1) / block downTo ((fadeEnd - minFadeA) / block).coerceAtLeast(0))
                .firstOrNull { it < blocks && envA[it] / peakA >= A_TAIL_LEVEL }?.let { (it + 1) * block }
            val breathAt = sungUntil?.takeIf { it <= fadeEnd - 2 * ms20 }
            fadeStart = min(cut, max(fadeEnd - minFadeA, breathAt?.let { it - ms100 } ?: 0)).coerceAtLeast(0)
            if (fadeEnd - fadeStart < ms60) fadeEnd = fadeStart + ms60
        }
        // Dos frases cercanas: si el fundido pisa la última sílaba y los stems confirman
        // una pausa, bajar sólo en esa pausa, antes de la siguiente línea y de la voz de B.
        if (!closeRelay && !aQuiet && nextA != null) {
            val end = aLines.lastOrNull { cut in it && it.last < nextA.first }?.last
            val limit = minOf(nextA.first - ms20, start - riseFast, n)
            if (end != null && end > fadeStart && end - cut <= ms150 * 2 && limit - end >= ms60 &&
                mean(sumA, end - ms100, end) > 0.15 && mean(sumA, end, limit) < 0.08
            ) {
                fadeStart = end
                fadeEnd = min(end + fadeOut, limit)
            }
        }
        // A veces la letra no se puede alinear (versos seguidos, sin pausas), pero el primer
        // valle cae a mitad de palabra. Solo prolongamos A si el fin de su verso coincide con
        // una caída local sostenida. No desplazamos B ni dejamos entrar otro verso de A.
        if (shiftA == null && !aQuiet && cut > 0 && aVoc.isNotEmpty() && bVoc.isNotEmpty()) {
            val marks = cues?.aLines.orEmpty()
            val line = marks.firstOrNull { cut in it && it.last in (fadeEnd + ms80)..(start - ms150) }
            if (line != null && line.last - cut <= 4 * beat && mean(sumA, fadeEnd, line.last) > 0.12) {
                val boundary = (line.last - ms100..line.last + ms100 step block).minBy {
                    mean(sumA, it - ms20, it + ms20) + 0.04 * abs(it - line.last) / max(1, ms100)
                }
                val before = mean(sumA, boundary - 2 * ms150, boundary - ms60)
                val next = marks.filter { it.first > line.first }.minOfOrNull { it.first } ?: n
                val end = minOf(start - ms60, boundary + ms60, next)
                if (end > fadeEnd + ms60 && mean(sumA, boundary - ms20, boundary + ms20) < before * 0.98 &&
                    mean(sumA, boundary + ms20, boundary + ms100) < before
                ) {
                    fadeEnd = end
                    fadeStart = max(cut, end - minFadeA)
                    cut = fadeStart
                }
            }
        }
        val a = FloatArray(n) { i ->
            when {
                i < fadeStart -> 1f
                i >= fadeEnd -> 0f
                else -> cos(smoothStep((i - fadeStart).toFloat() / (fadeEnd - fadeStart)) * PI.toFloat() * 0.5f)
            }
        }
        // Si la voz separada de B ya suena antes de abrirse (coros, restos; Goosebumps → Hate You, 8785: «la de B entra muy
        // brusca»), sube en un pulso en vez de en 40 ms. Nunca desde antes de lo último que B canta de verdad (su frase
        // anterior: a [B_SUNG_LEVEL] de su máximo), de la mitad del hueco tras el corte de A ni de que A acabe de irse.
        val beatFrames = beat.roundToInt()
        val startBlock = (start / block).coerceIn(0, blocks - 1)
        // Con la cola de esa palabra (lo que sigue por encima de [A_TAIL_LEVEL]): subir encima dejaba oír su final a medias
        // (Everybody Dies → Cold, ronda 49: «corta una palabra»).
        val lastSungB = ((startBlock - 1) downTo ((start - beatFrames) / block).coerceAtLeast(0))
            .firstOrNull { envB[it] / peakB >= B_SUNG_LEVEL }
            ?.let { sung -> ((sung + 1) until startBlock).firstOrNull { envB[it] / peakB < A_TAIL_LEVEL } ?: startBlock }
            ?.let { it * block } ?: 0
        val softFrom = maxOf(start - beatFrames, cut + minGap / 2, fadeEnd, lastSungB)
        val soft = !slow && start - softFrom > riseFast && mean(sumB, softFrom, start) >= B_SOFT_RISE_FROM
        val rise = when {
            slow -> min(riseSlow, max(1, n - start))
            soft -> start - softFrom
            else -> riseFast
        }
        val bOpen = if (slow) start else (start - rise).coerceAtLeast(min(start - 1, max(cut + 1, fadeEnd)))
        val bFull = if (slow) start + rise else start
        val echoEnd = (bOpen - beat.roundToInt())
            .coerceIn(cut + (beat * 0.25).roundToInt(), cut + (beat * 2.0).roundToInt()).coerceAtMost(bOpen)
        val b = FloatArray(n) { i ->
            when {
                i < bOpen -> 0f
                i >= bFull -> 1f
                else -> sin(smoothStep((i - bOpen).toFloat() / max(1, bFull - bOpen)) * PI.toFloat() * 0.5f)
            }
        }
        return VocalHandoff(a, b, cut, bOpen, echoEnd)
    }

    private fun voiceBlock(sr: Int) = (0.020 * sr).roundToInt().coerceAtLeast(1)

    /** Envolvente (RMS del canal medio) de una voz estéreo en bloques de 20 ms, en las [n] primeras tramas. */
    internal fun voiceEnvelope(voc: FloatArray, n: Int, sr: Int): DoubleArray {
        val block = voiceBlock(sr)
        return DoubleArray((n + block - 1) / block) { b ->
            var e = 0.0
            var c = 0
            var f = b * block
            val end = min(n, f + block)
            while (f < end) {
                val i2 = f * 2
                if (i2 + 1 < voc.size) {
                    val m = 0.5 * (voc[i2] + voc[i2 + 1])
                    e += m * m
                }
                c++
                f++
            }
            if (c > 0) sqrt(e / c) else 0.0
        }
    }

    /**
     * Cuánto mover la letra ([lines], en tramas) para que encaje con la voz separada ([env], bloques de [block] tramas):
     * la correlación entre «dentro de un verso» y la envolvente, probando hasta ±1,5 s. `0` si la voz es casi plana (no se
     * puede contrastar) o si moverla apenas mejora; `null` si la letra no se parece a la voz (correlación < 0,3). Con menos
     * de 3 versos, o si el mejor encaje cae en el borde de la búsqueda, no se mueve.
     */
    internal fun lyricShiftFrames(lines: List<IntRange>, env: DoubleArray, peak: Double, block: Int, sr: Int): Int? {
        if (lines.isEmpty()) return null
        val blocks = env.size
        if (blocks < 4) return 0
        val e = DoubleArray(blocks) { env[it] / peak }
        val meanE = e.average()
        val varE = e.sumOf { (it - meanE) * (it - meanE) } / blocks
        if (sqrt(varE) < 0.08) return 0
        val maxLag = (1.5 * sr / block).roundToInt()
        // Verso o no en cada bloque, con margen a los dos lados para poder desplazarlo.
        val inLine = BooleanArray(blocks + 2 * maxLag)
        for (r in lines) {
            val b0 = (Math.floorDiv(r.first, block) + maxLag).coerceAtLeast(0)
            val b1 = (Math.floorDiv(r.last, block) + maxLag).coerceAtMost(inLine.size - 1)
            for (k in b0..b1) inLine[k] = true
        }
        fun correlation(lag: Int): Double {
            // Letra movida `lag` bloques: el bloque b de la voz mira el bloque b - lag de la letra.
            var count = 0
            var sumE = 0.0
            for (b in 0 until blocks) {
                if (inLine[b - lag + maxLag]) {
                    count++
                    sumE += e[b]
                }
            }
            if (count == 0 || count == blocks) return 0.0
            val q = count.toDouble() / blocks
            val cov = sumE / blocks - q * meanE
            return cov / sqrt(q * (1 - q) * varE)
        }
        val atZero = correlation(0)
        // Con menos de 3 versos, cualquier desplazamiento «encaja» (medido el 11/12: 1,5 s con dos versos en 6 s): o la
        // letra cuadra tal cual o no se usa.
        if (lines.size < 3) return if (atZero >= 0.3) 0 else null
        var bestLag = 0
        var best = atZero
        for (lag in -maxLag..maxLag) {
            val r = correlation(lag)
            if (r > best) {
                best = r
                bestLag = lag
            }
        }
        // En el borde de la búsqueda no hay un pico de verdad: va más desfasada de lo que se puede cuadrar.
        if (abs(bestLag) == maxLag) return if (atZero >= 0.3) 0 else null
        return when {
            best < 0.3 -> null
            best - atZero < 0.05 -> 0
            else -> bestLag * block
        }
    }

    /**
     * Cuánto se parece la letra tal cual ([lines], en tramas) a la voz separada ([env], bloques de [block] tramas): la
     * correlación entre «dentro de un verso» y la envolvente (−1…1; 0 si no se puede medir). Con la letra de A bien,
     * medido el 12/12: 0,11–0,47; desplazada 2–5 s o de otra canción, por debajo de 0,05 en 2 de cada 3.
     */
    internal fun lyricFitAtZero(lines: List<IntRange>, env: DoubleArray, peak: Double, block: Int): Double {
        val blocks = env.size
        if (lines.isEmpty() || blocks < 4) return 0.0
        val e = DoubleArray(blocks) { env[it] / peak }
        val meanE = e.average()
        val varE = e.sumOf { (it - meanE) * (it - meanE) } / blocks
        if (varE <= 1e-12) return 0.0
        var count = 0
        var sumE = 0.0
        for (b in 0 until blocks) {
            val f = b * block
            if (lines.any { f in it }) {
                count++
                sumE += e[b]
            }
        }
        if (count == 0 || count == blocks) return 0.0
        val q = count.toDouble() / blocks
        return (sumE / blocks - q * meanE) / sqrt(q * (1 - q) * varE)
    }

    /**
     * La voz separada de A con la ganancia del relevo ([gain], por trama): lo que de verdad canta en la mezcla. Con ella se
     * alimentan su eco y su reverb; antes, con la voz entera, repetían tras el corte el verso que A ya no canta (medido en
     * un mashup sintético: a −16 dB de lo cantado).
     */
    private fun sungVoice(voc: FloatArray, gain: FloatArray): FloatArray =
        FloatArray(voc.size) { idx -> voc[idx] * (gain.getOrNull(idx / 2) ?: 0f) }

    /** Puerta para el eco/reverb de la voz de A: entera hasta el corte y apagada del todo un pulso antes de que entre B. */
    private fun echoGate(h: VocalHandoff, frames: Int): FloatArray {
        val span = max(1, h.echoEndFrame - h.cutFrame)
        return FloatArray(frames) { i ->
            when {
                i < h.cutFrame -> 1f
                i >= h.echoEndFrame -> 0f
                else -> cos(smoothStep((i - h.cutFrame).toFloat() / span) * PI.toFloat() * 0.5f)
            }
        }
    }

    private fun alignStemsToSampleRate(stems: SeparatedStems, targetSr: Int): SeparatedStems {
        if (stems.sampleRate == targetSr || stems.sampleRate <= 0) return stems
        return SeparatedStems(
            vocals = DjDsp.resampleStereo(stems.vocals, stems.sampleRate, targetSr),
            instrumental = DjDsp.resampleStereo(stems.instrumental, stems.sampleRate, targetSr),
            sampleRate = targetSr,
        )
    }

    /**
     * Recorte de voz sin stems (pico en 1,45 kHz del canal central, `DjDsp.vocalCarveStereo`, máximo 7,5 dB): ni graves
     * ni laterales, así que la base conserva pegada y anchura. 11/12: el cuadre de beats pasa de 3,8 a 6 dB en A y B
     * entra con 4,5 dB menos de centro hasta que A se va; los estilos que esperaban stems y no los tienen (mashup y voz
     * encima) usan el máximo, 7,5 dB (antes 6 y 6,8). Sin oír.
     */
    private const val BEAT_MATCH_CARVE_A_DB = 6.0f
    private const val BEAT_MATCH_CARVE_B_DB = 4.5f
    private const val STEMLESS_CARVE_A_DB = 7.5f

    /** Rampa con la que A pasa de 1× a su ratio al empezar la mezcla a tempo (sin stems / con stems). */
    private const val OUT_RAMP_SEC = 0.50
    /**
     * Capas ([Layers]): compases tras el cambio de graves en los que entran los golpes de B y su resto. Graves, golpes un
     * compás después y el resto otro más: ganó 3 de 5 a ciegas (12/12) a los golpes con los graves y a los golpes antes.
     */
    private const val DRUMS_AFTER_BASS_BARS = 1
    private const val MUSIC_AFTER_BASS_BARS = 2

    /** Relevo suave ([DjBridgeSpec.softRelay]): nivel de la música de A tras el cambio y de lo que B asoma antes. */
    private const val SOFT_TAIL_LEVEL = 0.6f

    /** Compases en los que la música de A se funde con la de B (antes, un pulso: «se va muy bruscamente», 12/12). */
    private const val A_MUSIC_FADE_BARS = 2

    /**
     * Club largo: tramo mínimo de A sola antes del cambio de graves para que B entre antes por arriba, y el nivel al que
     * llegan sus agudos y medios antes de entrar enteros (−3 dB).
     */
    private const val CLUB_LONG_LEAD_SEC = 12.0
    private const val CLUB_LEAD_LEVEL = 0.70f


    /** Mashup con la voz de A: hasta dónde puede ir el cambio de graves cuando A trae un drop dentro (antes, 0,42). */
    private const val LATE_SWAP_MAX_FRAC = 0.78f

    /** Si los agudos de B ya crecen esto en el compás de antes del cambio, B trae su barrido ([noteOwnRise]). */
    private const val RISER_OWN_DB = 8.0
    /** Contexto a cada lado del tramo que se separa en golpes y resto (≥ la ventana del espectrograma). */
    private const val SPLIT_CONTEXT_FRAMES = 4_096
    /** Bucle de la intro de B: fundido en cada vuelta de la celda y subida de sus golpes justo antes del «1». */
    /** Corte en drop: cola de la última palabra de A que entra en el eco ([DjBridgeSpec.lastWordAMs]). */
    private const val WORD_ECHO_RING_MS = 120.0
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
    private const val LOOP_DROP_RAMP_SEC = 0.012
    /** Bucle de la intro de B: sin sus golpes mientras A canta (a ciegas el 12/12: sin golpes 5, con golpes 1, igual 1). */
    private const val INTRO_LOOP_DRUMS_OUT = true

    /** Bucle de la intro de B: coste de que sus golpes esperen un compás entero tras el corte de A (intro sola). */
    private const val LOOP_WAIT_COST = 1.0

    /** «Enlace al final»: el silencio más largo que se deja entre lo último que suena de A y lo primero de B. */
    private const val OUTRO_MAX_GAP_MS = 250L

    /** «Enlace al final»: A o B «no suenan» en bloques de 20 ms que quedan estos dB por debajo de su propia música. */
    private const val OUTRO_QUIET_BELOW_MUSIC_DB = 24.0

    /** «Enlace al final»: la música de cada canción se mide en estos ms (los de A antes del enlace y los primeros de B). */
    private const val OUTRO_REFERENCE_MS = 3_000L

    /** «Enlace al final»: por debajo de esto (−60 dBFS) nada suena, aunque la canción entera sea muy baja. */
    private const val OUTRO_AUDIBLE_FLOOR_POWER = 1e-6

    /** Relevo de voces: lo que dura como poco el fundido de A, en pulsos (antes podía quedarse en 60 ms). */
    private const val A_MIN_FADE_BEATS = 0.6

    /** Relevo de voces: por debajo de esta parte de su máximo alrededor del corte, A ya no canta (fundido de siempre). */
    private const val A_QUIET_AT_CUT = 0.05

    /** Por debajo de esto (de su máximo en el cruce) la voz de A ya no canta: respira o se apaga su reverb. */
    private const val A_TAIL_LEVEL = 0.15

    /**
     * Relevo de voces: si la voz separada de B ya suena a esta parte de su máximo en el pulso de antes de abrirse, sube
     * en un pulso en vez de en 40 ms.
     */
    private const val B_SOFT_RISE_FROM = 0.08

    /** Relevo de voces: a partir de esta parte de su máximo, la voz separada de B está cantando (no son restos). */
    private const val B_SUNG_LEVEL = 0.35

    /** Relevo de voces: lo que cuesta, por pulso, que la voz de B se abra antes de `bNotBefore` (con la música de A). */
    private const val B_EARLY_COST = 0.3

    /** Coste de partir un verso de A en el relevo de voces: más que perder lo que queda de su voz en el cruce. */
    private const val A_SPLIT_LINE_COST = 4.0

    /** Lo mismo con una letra que no se ha podido contrastar con la voz de A: puede ir desfasada, así que pesa menos. */
    private const val A_SPLIT_RAW_LINE_COST = 1.0

    /** Parecido mínimo ([lyricFitAtZero]) para usar la letra de A tal cual cuando no se puede cuadrar mejor. */
    private const val A_LINES_MIN_FIT = 0.05
    private const val OUT_RAMP_STEMS_SEC = 0.30

    /** Frames de la rampa de A para un tramo de [rawFrames]: [rampSec] o un cuarto del tramo si es más corto. */
    private fun outRampFrames(rawFrames: Int, rampSec: Double, sr: Int): Int =
        min(rawFrames / 4, (rampSec * sr).roundToInt()).coerceAtLeast(1)

    /**
     * Velocidad de A por frame: de 1× a [ratioA] en [rampFrames] y luego fija. La usan el estirado de A y la corrección
     * de fase, que tiene que saber dónde cae cada golpe de A con la rampa incluida.
     */
    private fun outRampCurve(frames: Int, ratioA: Double, rampFrames: Int): FloatArray = FloatArray(frames) { i ->
        if (i < rampFrames) {
            val u = smoothStep(i.toFloat() / rampFrames)
            (1.0 + (ratioA - 1.0) * u).toFloat()
        } else ratioA.toFloat()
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

    private fun lockFitsInSlice(spec: DjBridgeSpec, sliceBFrames: Int, originB: Long, sr: Int): Boolean {
        val targetBpm = if (spec.bpmA > 20.0) spec.bpmA * outgoingRatio(spec) else spec.bpmA
        val needMs = DjTempoMatch.lockedCrossSourceMs(spec.transitionDurationMs, targetBpm, beatMatchRatio(spec)) + 500L
        val sliceEndMs = originB + ((sliceBFrames * 1000.0) / sr).roundToLong()
        return spec.entryInMs + needMs <= sliceEndMs
    }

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

    private fun outgoingRatio(spec: DjBridgeSpec): Double =
        if (spec.bpmA > 20.0 && DjTempoMatch.isStretched(spec.outgoingTempoRatio)) {
            clampFor(spec, spec.outgoingTempoRatio)
        } else 1.0

    /** El mashup del Club estira más con tempos lejanos ([DjTempoMatch.planClubMashTempo]); el resto, hasta el 8 %. */
    private fun clampFor(spec: DjBridgeSpec, ratio: Double): Double =
        if (spec.style == DjBridgeStyle.ClubMashup) DjTempoMatch.clampClubMashRatio(ratio) else DjTempoMatch.clampRatio(ratio)

    private fun filterEchoRatio(spec: DjBridgeSpec): Double =
        if (echoBeatAligned(spec) && DjTempoMatch.isStretched(spec.tempoMatchRatio)) DjTempoMatch.clampRatio(spec.tempoMatchRatio) else 1.0

    private fun threeBandWithWarmupStereo(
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

    private fun smoothSpliceSeam(stereo: FloatArray, frameBoundary: Int, sr: Int) {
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

    private fun scaleStereoInPlace(buf: FloatArray, scale: Float) {
        if (abs(scale - 1f) < 1e-4f) return
        for (i in buf.indices) buf[i] *= scale
    }

    /** En `filter_echo` a tempo, B entra desde el tiempo 0 alineada en fase; con BPM lejanos espera al 48% para que A vacíe graves. */
    private fun filterEchoBStartFrames(spec: DjBridgeSpec, durFrames: Int, tempoMatched: Boolean, sr: Int): Int {
        if (!tempoMatched) return (durFrames * 0.48f).roundToInt()
        return 0
    }

    /**
     * `FilterEcho` con B a tempo y en fase: lo dice el plan (`beatAligned`). Solo en specs hechos a mano sin ese dato se
     * deduce de los BPM como antes.
     */
    private fun echoBeatAligned(spec: DjBridgeSpec): Boolean = spec.beatAligned
        ?: ((spec.bpmA > 20.0 && spec.bpmB > 20.0 && DjHarmonic.bpmRelation(spec.bpmA, spec.bpmB).relDiffPct <= 9.5) ||
            DjTempoMatch.isStretched(spec.tempoMatchRatio))

    /** Velocidad a la que B va al tempo de A (`bpmA / bpmB efectivo`); 1 si falta alguno de los dos tempos. */
    private fun beatMatchRatio(spec: DjBridgeSpec): Double =
        if (spec.bpmA > 20.0 && spec.bpmB > 20.0) clampFor(spec, spec.tempoMatchRatio) else 1.0

    /** Relevo en el cierre de la frase: parte del cruce en la que A sigue entera antes de bajar. */
    private const val HANDOFF_A_HOLD = 0.40f

    /** Corte del subgrave que [returnVoiceSubBass] devuelve de la voz al bajo (el del prototipo de la escucha 56). */
    private const val VOICE_SUB_HZ = 74.0

    /** Bloque (s) en el que se mide si el subgrave de la voz sigue al bajo: unas 18 vueltas a 74 Hz. */
    private const val VOICE_SUB_BLOCK_SEC = 0.25

    /** |Correlación| mínima entre el subgrave de la voz y el del bajo para tratarlo como bajo (R55: 0,65–0,94 en toda la voz). */
    private const val VOICE_SUB_MIN_CORR = 0.5

    /** Nivel eficaz mínimo de lo que cambia en un bloque (−80 dBFS): por debajo no se oye y se deja. */
    private const val VOICE_SUB_FLOOR = 1e-4

    /**
     * Lo que cambia al mover el subgrave, frente a los graves que suenan con él, a partir de lo que se oiría (dB): el índice
     * de enmascaramiento de un tono en la banda crítica más baja (~−15 dB, modelo psicoacústico 1 de MPEG) con 9 dB de
     * margen. Fijado antes de medir La Favorita.
     */
    private const val VOICE_SUB_MASKED_DB = -24.0

    private fun smoothStep(x: Float): Float {
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        return (0.5f * (1f - cos(x * PI).toFloat()))
    }
}
