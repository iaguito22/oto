package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.DjEffects
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/** Ganancias por banda, filtro pasa-altos y eco de salida de una pista durante el fundido. */
internal data class MixBands(
    val overall: Float = 1f,
    val low: Float = 1f,
    val mid: Float = 1f,
    val high: Float = 1f,
    val highPassHz: Float = 0f,
    val echoWet: Float = 0f,
    val echoFeedback: Float = 0.45f,
    val echoDelayMs: Int = 320,
    /** Retorno de la reverb (0: apagada). La reverb se alimenta siempre de lo que suena mientras está encendida. */
    val reverbWet: Float = 0f,
) {
    val isNeutral: Boolean
        get() = low == 1f && mid == 1f && high == 1f && highPassHz <= 0f && echoWet <= 0f && reverbWet <= 0f

    /** De esta a [to] en la proporción [t] (0..1): para las rampas programadas del corte. */
    fun lerp(to: MixBands, t: Float): MixBands {
        val u = t.coerceIn(0f, 1f)
        fun f(a: Float, b: Float) = a + (b - a) * u
        return MixBands(
            overall = f(overall, to.overall), low = f(low, to.low), mid = f(mid, to.mid), high = f(high, to.high),
            highPassHz = f(highPassHz, to.highPassHz), echoWet = f(echoWet, to.echoWet), echoFeedback = f(echoFeedback, to.echoFeedback),
            echoDelayMs = if (u < 1f) echoDelayMs else to.echoDelayMs, reverbWet = f(reverbWet, to.reverbWet),
        )
    }

    companion object {
        val NEUTRAL = MixBands()
    }
}

/**
 * Un cambio de mezcla en una posición exacta de la canción (ms de la fuente), no del reloj: el reproductor lo aplica en
 * el bloque de audio que la contiene (≈ 10 ms), aunque el bucle de la mezcla vaya a saltos de 16 ms y la tarjeta tenga
 * 128 ms en cola. Con [ramp], se llega a [bands] poco a poco desde el anterior.
 */
internal data class BandsCue(val atSourceMs: Long, val bands: MixBands, val ramp: Boolean = false) {
    companion object {
        /** Lo que toca en [ms] y cuándo cambia (null: ya no cambia más). null si aún no ha llegado ninguno. */
        fun at(cues: List<BandsCue>, ms: Long): Pair<MixBands, Long?>? {
            val i = cues.indexOfLast { it.atSourceMs <= ms }
            val next = cues.getOrNull(i + 1)
            if (i < 0) return null
            val cur = cues[i]
            if (next != null && next.ramp && next.atSourceMs > cur.atSourceMs) {
                val t = (ms - cur.atSourceMs).toFloat() / (next.atSourceMs - cur.atSourceMs)
                return cur.bands.lerp(next.bands, t) to minOf(next.atSourceMs, ms + RAMP_STEP_MS)
            }
            return cur.bands to next?.atSourceMs
        }

        private const val RAMP_STEP_MS = 10L
    }
}

/**
 * Curvas de mezcla entre pistas:
 * - Clasica: igual potencia (`cos`/`sin`) sin alteracion espectral.
 * - Inteligente: curva en S suave (`smootherstep` + igual potencia) con relevo progresivo de graves
 *   (bass-swap) para que los bombos y bajos no choquen mientras entran agudos y medios.
 * - Echo-Out + High-Pass Sweep: barrido pasa-altos sobre la saliente mientras se disuelve en cola de eco.
 */
internal object MixCurve {
    fun smootherstep(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * x * (x * (x * 6f - 15f) + 10f)
    }

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t.coerceIn(0f, 1f)

    /** Devuelve `(saliente, entrante)` para un progreso [progress] en `0f..1f`. */
    fun bands(progress: Float, smartMix: Boolean): Pair<MixBands, MixBands> {
        val p = progress.coerceIn(0f, 1f)
        if (!smartMix) {
            val angle = p * (PI.toFloat() / 2f)
            return MixBands(overall = cos(angle)) to MixBands(overall = sin(angle))
        }
        val s = smootherstep(p)
        val angle = s * (PI.toFloat() / 2f)
        val outOverall = cos(angle)
        val inOverall = sin(angle)

        val outLow = 1f - smoothstep(0.15f, 0.58f, p)
        val outMid = lerp(1f, 0.72f, smoothstep(0.35f, 1.0f, p))
        val outHigh = lerp(1f, 0.55f, smoothstep(0.45f, 1.0f, p))

        val inLow = lerp(0.10f, 1.0f, smoothstep(0.35f, 0.68f, p))
        val inMid = lerp(0.75f, 1.0f, smoothstep(0.12f, 0.52f, p))
        val inHigh = lerp(0.85f, 1.0f, smoothstep(0.0f, 0.35f, p))

        return MixBands(outOverall, outLow, outMid, outHigh) to MixBands(inOverall, inLow, inMid, inHigh)
    }

    /**
     * Mezcla de DJ con los beats cuadrados (igual que en el móvil): la entrante sube sin graves hasta ~80 % en el
     * relevo ([swapAt]), la saliente sigue casi entera hasta entonces, y los graves pasan de una a otra en [width]
     * (un beat aprox.). Devuelve `(saliente, entrante)`.
     */
    fun djMatched(progress: Float, swapAt: Float, width: Float): Pair<MixBands, MixBands> {
        val p = progress.coerceIn(0f, 1f)
        val w = width.coerceIn(0.02f, 0.2f)
        val swapped = smoothstep(swapAt - w / 2f, swapAt + w / 2f, p)
        val inOverall = if (p <= swapAt) 0.8f * smoothstep(0f, swapAt, p)
        else 0.8f + 0.2f * smoothstep(swapAt, (swapAt + 0.22f).coerceAtMost(1f), p)
        val outOverall = if (p <= swapAt) 1f - 0.12f * smoothstep(0f, swapAt, p)
        else 0.88f * cos(smoothstep(swapAt, 0.95f, p) * PI.toFloat() / 2f)
        return MixBands(overall = outOverall, low = 1f - 0.97f * swapped) to MixBands(overall = inOverall, low = 0.03f + 0.97f * swapped)
    }

    /** Estado espectral y de envolvente para Echo-Out + barrido pasa-altos. */
    data class EchoOutFrame(
        val outBands: MixBands,
        val outEnvelope: Float,
        val inBands: MixBands,
        val inEnvelope: Float,
    )

    fun echoOut(
        progress: Float,
        highPassStartHz: Float = 80f,
        highPassEndHz: Float = 3_200f,
        echoOutWet: Float = 0.58f,
        echoDelayMs: Int = 320,
        echoFeedback: Float = 0.48f,
    ): EchoOutFrame {
        val p = progress.coerceIn(0f, 1f)
        val dryOut = 1f - smoothstep(0.05f, 0.58f, p)
        val sweepT = smootherstep((p / 0.65f).coerceIn(0f, 1f))
        val hpfHz = highPassStartHz + (highPassEndHz - highPassStartHz) * sweepT
        val wet = echoOutWet.coerceIn(0f, 0.85f) * smoothstep(0.0f, 0.30f, p)
        // La cola de eco sigue sonando tras bajar el seco y se desvanece suavemente antes de cerrar el deck.
        val outEnvelope = 1f - smoothstep(0.76f, 0.96f, p)
        val inEnvelope = sin(smoothstep(0.16f, 0.76f, p) * (PI.toFloat() / 2f))
        val inLow = lerp(0.35f, 1.0f, smoothstep(0.20f, 0.68f, p))
        return EchoOutFrame(
            outBands = MixBands(
                overall = dryOut,
                low = 1f - 0.65f * smoothstep(0.0f, 0.45f, p),
                mid = 1f,
                high = 1f,
                highPassHz = hpfHz,
                echoWet = wet,
                echoFeedback = echoFeedback,
                echoDelayMs = echoDelayMs,
            ),
            outEnvelope = outEnvelope,
            inBands = MixBands(overall = 1f, low = inLow, mid = 1f, high = 1f),
            inEnvelope = inEnvelope,
        )
    }
}

/** Filtro de estado variable (TPT SVF) Linkwitz-Riley de 2º orden (Q=0,5) por canal. */
private class SvfLr2(cutoffHz: Float, private val sampleRate: Float) {
    private var a1 = 0f
    private var a2 = 0f
    private var a3 = 0f
    private val k = 2f

    private var ic1 = 0f
    private var ic2 = 0f

    var low = 0f
        private set
    var high = 0f
        private set

    init {
        setCutoff(cutoffHz)
    }

    fun setCutoff(cutoffHz: Float) {
        val safeHz = cutoffHz.coerceIn(20f, sampleRate * 0.42f)
        val g = tan(PI * safeHz / sampleRate).toFloat()
        a1 = 1f / (1f + g * (g + k))
        a2 = g * a1
        a3 = g * a2
    }

    fun reset() {
        ic1 = 0f
        ic2 = 0f
        low = 0f
        high = 0f
    }

    fun step(input: Float) {
        val v3 = input - ic2
        val v1 = a1 * ic1 + a2 * v3
        val v2 = ic2 + a2 * ic1 + a3 * v3
        ic1 = flush(2f * v1 - ic1)
        ic2 = flush(2f * v2 - ic2)
        if (!ic1.isFinite() || !ic2.isFinite()) {
            reset()
            return
        }
        low = v2
        high = input - k * v1 - v2
    }

    val allpass: Float get() = low - high

    private fun flush(v: Float): Float = if (abs(v) < 1e-9f) 0f else v
}

/**
 * Divisor estereo de 3 bandas Linkwitz-Riley (graves < 200 Hz, medios, agudos > 2.4 kHz) sobre Float32/PCM s16le,
 * con compensación pasatodo en graves para fase alineada, suavizado por muestra, barrido pasa-altos y cola de eco estéreo.
 */
internal class StereoBandFilter(
    private val sampleRate: Float = 48_000f,
    lowCutHz: Float = 200f,
    highCutHz: Float = 2_400f,
) {
    private val lowL = SvfLr2(lowCutHz, sampleRate)
    private val apLowL = SvfLr2(highCutHz, sampleRate)
    private val highL = SvfLr2(highCutHz, sampleRate)
    private val lowR = SvfLr2(lowCutHz, sampleRate)
    private val apLowR = SvfLr2(highCutHz, sampleRate)
    private val highR = SvfLr2(highCutHz, sampleRate)
    private val hpfL = SvfLr2(30f, sampleRate)
    private val hpfR = SvfLr2(30f, sampleRate)
    private val dither = io.github.iaguito22.oto.dj.TpdfDither()

    private var initialized = false
    private var curMaster = 1f
    private var curOverall = 1f
    private var curLow = 1f
    private var curMid = 1f
    private var curHigh = 1f
    private var curEqWet = 0f
    private var curHpfWet = 0f
    private var curHpfHz = 30f
    private var lastCoeffHpfHz = -1f
    private var curEchoWet = 0f

    private var echoL: FloatArray? = null
    private var echoR: FloatArray? = null
    private var echoWrite = 0
    private var echoLpL = 0f
    private var echoLpR = 0f
    private var curReverbWet = 0f
    private var reverb: SmallRoom? = null

    fun reset() {
        curReverbWet = 0f
        reverb?.clear()
        lowL.reset(); apLowL.reset(); highL.reset()
        lowR.reset(); apLowR.reset(); highR.reset()
        hpfL.reset(); hpfR.reset()
        initialized = false
        curMaster = 1f
        curOverall = 1f
        curLow = 1f
        curMid = 1f
        curHigh = 1f
        curEqWet = 0f
        curHpfWet = 0f
        curHpfHz = 30f
        lastCoeffHpfHz = -1f
        curEchoWet = 0f
        echoWrite = 0
        echoLpL = 0f
        echoLpR = 0f
        echoL?.fill(0f)
        echoR?.fill(0f)
    }

    /** Procesa `[startFrame, frameCount)` de [inStereo] (Float32 entrelazado) y escribe PCM s16le en [outPcm16]. */
    fun processFloatToPcm16(
        inStereo: FloatArray,
        frameCount: Int,
        outPcm16: ByteArray,
        bands: MixBands,
        masterGain: Float,
        startFrame: Int = 0,
        outByteOffset: Int = 0,
    ) {
        val state = prepareBlock(bands, masterGain)
        val endFrame = minOf(frameCount, inStereo.size / 2)
        var f = startFrame.coerceAtLeast(0)
        var oi = outByteOffset - (outByteOffset % 4)
        if (state.neutral) {
            if (state.gainStable) {
                val totalGain = curMaster * curOverall
                while (f < endFrame && oi + 3 < outPcm16.size) {
                    val idx = f * 2
                    writePcm16Frame(outPcm16, oi, inStereo[idx] * totalGain, inStereo[idx + 1] * totalGain)
                    f++; oi += 4
                }
                return
            }
            while (f < endFrame && oi + 3 < outPcm16.size) {
                curMaster += SMOOTH_ALPHA * (state.targetMaster - curMaster)
                curOverall += SMOOTH_ALPHA * (state.targetOverall - curOverall)
                val g = curMaster * curOverall
                val idx = f * 2
                writePcm16Frame(outPcm16, oi, inStereo[idx] * g, inStereo[idx + 1] * g)
                f++; oi += 4
            }
            return
        }
        var frame = 0
        while (f < endFrame && oi + 3 < outPcm16.size) {
            val idx = f * 2
            stepActiveFrame(inStereo[idx], inStereo[idx + 1], state, frame, outPcm16, oi)
            f++; oi += 4; frame++
        }
    }

    /** Procesa `[startByte, byteCount)` de [buffer] (por tramos, para aplicar un cambio programado a mitad de bloque). */
    fun processPcm16(buffer: ByteArray, byteCount: Int, bands: MixBands, masterGain: Float, inputScale: Float = 1f, startByte: Int = 0) {
        val state = prepareBlock(bands, masterGain)
        val limit = byteCount - (byteCount % 4)
        var i = startByte - (startByte % 4)
        val normScale = inputScale / 32_767f
        if (state.neutral) {
            if (state.gainStable) {
                val totalGain = curMaster * curOverall * inputScale
                if (abs(totalGain - 1f) <= 0.0005f) return
                val totalNorm = curMaster * curOverall * normScale
                while (i + 3 < limit) {
                    val l = (((buffer[i + 1].toInt() and 255) shl 8) or (buffer[i].toInt() and 255)).toShort() * totalNorm
                    val r = (((buffer[i + 3].toInt() and 255) shl 8) or (buffer[i + 2].toInt() and 255)).toShort() * totalNorm
                    writePcm16Frame(buffer, i, l, r)
                    i += 4
                }
                return
            }
            while (i + 3 < limit) {
                curMaster += SMOOTH_ALPHA * (state.targetMaster - curMaster)
                curOverall += SMOOTH_ALPHA * (state.targetOverall - curOverall)
                val g = curMaster * curOverall * normScale
                val l = (((buffer[i + 1].toInt() and 255) shl 8) or (buffer[i].toInt() and 255)).toShort() * g
                val r = (((buffer[i + 3].toInt() and 255) shl 8) or (buffer[i + 2].toInt() and 255)).toShort() * g
                writePcm16Frame(buffer, i, l, r)
                i += 4
            }
            return
        }
        var frame = 0
        while (i + 3 < limit) {
            val left = (((buffer[i + 1].toInt() and 255) shl 8) or (buffer[i].toInt() and 255)).toShort() * normScale
            val right = (((buffer[i + 3].toInt() and 255) shl 8) or (buffer[i + 2].toInt() and 255)).toShort() * normScale
            stepActiveFrame(left, right, state, frame, buffer, i)
            i += 4
            frame++
        }
    }

    private class BlockState {
        var targetMaster: Float = 1f
        var targetOverall: Float = 1f
        var targetLow: Float = 1f
        var targetMid: Float = 1f
        var targetHigh: Float = 1f
        var targetEqWet: Float = 0f
        var targetHpfWet: Float = 0f
        var targetHpfHz: Float = 30f
        var targetEchoWet: Float = 0f
        var feedback: Float = 0.45f
        var targetReverbWet: Float = 0f
        var maxDelay: Int = 1
        var delaySamples: Int = 1
        var needEcho: Boolean = false
        var eL: FloatArray? = null
        var eR: FloatArray? = null
        var room: SmallRoom? = null
        var neutral: Boolean = true
        var gainStable: Boolean = true
    }

    private val blockState = BlockState()

    private fun prepareBlock(bands: MixBands, masterGain: Float): BlockState {
        val targetMaster = if (masterGain.isFinite()) masterGain.coerceIn(0f, 2f) else 1f
        val targetOverall = if (bands.overall.isFinite()) bands.overall.coerceIn(0f, 1.5f) else 1f
        val targetLow = if (bands.low.isFinite()) bands.low.coerceIn(0f, 2f) else 1f
        val targetMid = if (bands.mid.isFinite()) bands.mid.coerceIn(0f, 2f) else 1f
        val targetHigh = if (bands.high.isFinite()) bands.high.coerceIn(0f, 2f) else 1f
        val eqTargetActive = abs(targetLow - 1f) > 0.0005f ||
            abs(targetMid - 1f) > 0.0005f ||
            abs(targetHigh - 1f) > 0.0005f
        val rawHpfHz = if (bands.highPassHz.isFinite() && bands.highPassHz > 20f) {
            bands.highPassHz.coerceIn(20f, sampleRate * 0.40f)
        } else 0f
        val targetHpfWet = if (rawHpfHz > 20f) 1f else 0f
        val targetHpfHz = if (rawHpfHz > 20f) rawHpfHz else curHpfHz
        val targetEchoWet = if (bands.echoWet.isFinite()) bands.echoWet.coerceIn(0f, 0.9f) else 0f
        val feedback = if (bands.echoFeedback.isFinite()) bands.echoFeedback.coerceIn(0f, 0.85f) else 0.45f
        val targetReverbWet = if (bands.reverbWet.isFinite()) bands.reverbWet.coerceIn(0f, 1f) else 0f

        if (!initialized) {
            curReverbWet = targetReverbWet
            curMaster = targetMaster
            curOverall = targetOverall
            curLow = targetLow
            curMid = targetMid
            curHigh = targetHigh
            curEqWet = if (eqTargetActive) 1f else 0f
            curHpfWet = targetHpfWet
            curHpfHz = if (rawHpfHz > 20f) rawHpfHz else 30f
            curEchoWet = targetEchoWet
            initialized = true
        }

        val targetEqWet = if (
            eqTargetActive ||
            abs(curLow - 1f) > 0.002f ||
            abs(curMid - 1f) > 0.002f ||
            abs(curHigh - 1f) > 0.002f
        ) 1f else 0f

        val maxDelay = sampleRate.toInt().coerceAtLeast(1)
        val delaySamples = ((bands.echoDelayMs.coerceIn(60, 950) * sampleRate) / 1000f)
            .roundToInt().coerceIn(1, maxDelay - 1)
        val needEcho = curEchoWet > 0.0005f || targetEchoWet > 0.0005f
        if (needEcho && echoL == null) {
            echoL = FloatArray(maxDelay)
            echoR = FloatArray(maxDelay)
        }
        val needReverb = curReverbWet > 0.0005f || targetReverbWet > 0.0005f
        val room = if (needReverb) reverb ?: SmallRoom(sampleRate).also { reverb = it } else null

        val neutral = !needEcho && room == null &&
            targetHpfWet <= 0.0005f && curHpfWet <= 0.0005f &&
            !eqTargetActive && curEqWet <= 0.0005f &&
            abs(curLow - 1f) <= 0.0005f &&
            abs(curMid - 1f) <= 0.0005f &&
            abs(curHigh - 1f) <= 0.0005f
        val gainStable = abs(targetMaster - curMaster) <= 0.0005f && abs(targetOverall - curOverall) <= 0.0005f

        return blockState.also {
            it.targetMaster = targetMaster
            it.targetOverall = targetOverall
            it.targetLow = targetLow
            it.targetMid = targetMid
            it.targetHigh = targetHigh
            it.targetEqWet = targetEqWet
            it.targetHpfWet = targetHpfWet
            it.targetHpfHz = targetHpfHz
            it.targetEchoWet = targetEchoWet
            it.feedback = feedback
            it.targetReverbWet = targetReverbWet
            it.maxDelay = maxDelay
            it.delaySamples = delaySamples
            it.needEcho = needEcho
            it.eL = echoL
            it.eR = echoR
            it.room = room
            it.neutral = neutral
            it.gainStable = gainStable
        }
    }

    private fun stepActiveFrame(
        left: Float,
        right: Float,
        state: BlockState,
        frame: Int,
        outPcm16: ByteArray,
        outOffset: Int,
    ) {
        curReverbWet += SMOOTH_ALPHA * (state.targetReverbWet - curReverbWet)
        curMaster += SMOOTH_ALPHA * (state.targetMaster - curMaster)
        curOverall += SMOOTH_ALPHA * (state.targetOverall - curOverall)
        curLow += SMOOTH_ALPHA * (state.targetLow - curLow)
        curMid += SMOOTH_ALPHA * (state.targetMid - curMid)
        curHigh += SMOOTH_ALPHA * (state.targetHigh - curHigh)
        curEqWet += SMOOTH_ALPHA * (state.targetEqWet - curEqWet)
        curHpfWet += SMOOTH_ALPHA * (state.targetHpfWet - curHpfWet)
        curEchoWet += SMOOTH_ALPHA * (state.targetEchoWet - curEchoWet)

        val hpfActive = curHpfWet > 0.0005f || state.targetHpfWet > 0.0005f
        if (hpfActive && (frame and 15) == 0) {
            curHpfHz += 0.02f * (state.targetHpfHz - curHpfHz)
            if (abs(curHpfHz - lastCoeffHpfHz) >= 1f) {
                hpfL.setCutoff(curHpfHz)
                hpfR.setCutoff(curHpfHz)
                lastCoeffHpfHz = curHpfHz
            }
        }

        lowL.step(left)
        apLowL.step(lowL.low)
        val lLow = apLowL.allpass
        highL.step(-lowL.high)
        val lMid = highL.low
        val lHigh = -highL.high

        lowR.step(right)
        apLowR.step(lowR.low)
        val rLow = apLowR.allpass
        highR.step(-lowR.high)
        val rMid = highR.low
        val rHigh = -highR.high

        val eqL = lLow * curLow + lMid * curMid + lHigh * curHigh
        val eqR = rLow * curLow + rMid * curMid + rHigh * curHigh
        var dryL = left * (1f - curEqWet) + eqL * curEqWet
        var dryR = right * (1f - curEqWet) + eqR * curEqWet

        if (hpfActive) {
            hpfL.step(dryL)
            hpfR.step(dryR)
            dryL = dryL * (1f - curHpfWet) + hpfL.high * curHpfWet
            dryR = dryR * (1f - curHpfWet) + hpfR.high * curHpfWet
        }

        val sendL = dryL * curOverall
        val sendR = dryR * curOverall
        var outL = sendL
        var outR = sendR

        val eL = state.eL
        val eR = state.eR
        if (state.needEcho && eL != null && eR != null) {
            var readPos = echoWrite - state.delaySamples
            if (readPos < 0) readPos += state.maxDelay
            val delL = eL[readPos]
            val delR = eR[readPos]
            // Amortiguación cálida de agudos en la realimentación del eco (~4.5 kHz).
            echoLpL += 0.35f * (delL - echoLpL)
            echoLpR += 0.35f * (delR - echoLpR)
            eL[echoWrite] = (sendL + echoLpL * state.feedback).coerceIn(-4f, 4f)
            eR[echoWrite] = (sendR + echoLpR * state.feedback).coerceIn(-4f, 4f)
            echoWrite = if (echoWrite + 1 >= state.maxDelay) 0 else echoWrite + 1
            outL += delL * curEchoWet
            outR += delR * curEchoWet
        }

        // La reverb se alimenta del seco (con su volumen): al cortarlo, queda su cola.
        val room = state.room
        if (room != null) {
            room.step(sendL, sendR)
            outL += room.outL * curReverbWet
            outR += room.outR * curReverbWet
        }

        outL *= curMaster
        outR *= curMaster

        writePcm16Frame(outPcm16, outOffset, outL, outR)
    }

    private fun writePcm16Frame(outPcm16: ByteArray, offset: Int, left: Float, right: Float) {
        val sL = if (left.isFinite()) {
            dither.quantize16(io.github.iaguito22.oto.dj.DjDsp.softClipAbove(left, 0.98f, 0.9995f))
        } else 0
        val sR = if (right.isFinite()) {
            dither.quantize16(io.github.iaguito22.oto.dj.DjDsp.softClipAbove(right, 0.98f, 0.9995f))
        } else 0
        outPcm16[offset] = sL.toByte()
        outPcm16[offset + 1] = (sL shr 8).toByte()
        outPcm16[offset + 2] = sR.toByte()
        outPcm16[offset + 3] = (sR shr 8).toByte()
    }

    private companion object {
        // Suavizado ~5 ms por muestra a 48 kHz: elimina saltos entre trozos sin retardar el fundido.
        const val SMOOTH_ALPHA = 0.004f
    }
}

/**
 * Reverb de sala pequeña (Schroeder/Freeverb: cuatro peines con amortiguación y dos pasatodo por canal) para la cola del
 * corte en drop: lo último de la saliente sigue sonando un momento en el silencio, como en el puente del móvil
 * (`DjEffects.stereoReverb`). Cola de ~1,5 s con [ROOM] 0,82.
 */
internal class SmallRoom(sampleRate: Float = 48_000f) {
    private class Comb(size: Int) {
        private val buf = FloatArray(size)
        private var i = 0
        private var store = 0f
        fun step(x: Float, feedback: Float, damp: Float): Float {
            val y = buf[i]
            store = y * (1f - damp) + store * damp
            buf[i] = x + store * feedback
            i = if (i + 1 >= buf.size) 0 else i + 1
            return y
        }
        fun clear() { buf.fill(0f); store = 0f; i = 0 }
    }

    private class AllPass(size: Int) {
        private val buf = FloatArray(size)
        private var i = 0
        fun step(x: Float): Float {
            val b = buf[i]
            buf[i] = x + b * 0.5f
            i = if (i + 1 >= buf.size) 0 else i + 1
            return b - x
        }
        fun clear() { buf.fill(0f); i = 0 }
    }

    private val scale = sampleRate / 44_100f
    private fun n(samples: Int) = (samples * scale).roundToInt().coerceAtLeast(1)
    private val combsL = arrayOf(Comb(n(1116)), Comb(n(1188)), Comb(n(1277)), Comb(n(1356)))
    private val combsR = arrayOf(Comb(n(1116 + 23)), Comb(n(1188 + 23)), Comb(n(1277 + 23)), Comb(n(1356 + 23)))
    private val apsL = arrayOf(AllPass(n(556)), AllPass(n(441)))
    private val apsR = arrayOf(AllPass(n(556 + 23)), AllPass(n(441 + 23)))

    var outL = 0f
        private set
    var outR = 0f
        private set

    fun step(inL: Float, inR: Float) {
        val x = (inL + inR) * INPUT_GAIN
        var l = 0f
        var r = 0f
        for (idx in combsL.indices) l += combsL[idx].step(x, ROOM, DAMP)
        for (idx in combsR.indices) r += combsR[idx].step(x, ROOM, DAMP)
        for (idx in apsL.indices) l = apsL[idx].step(l)
        for (idx in apsR.indices) r = apsR[idx].step(r)
        outL = if (l.isFinite()) l * OUT_GAIN else 0f
        outR = if (r.isFinite()) r * OUT_GAIN else 0f
    }

    fun clear() {
        combsL.forEach { it.clear() }; combsR.forEach { it.clear() }
        apsL.forEach { it.clear() }; apsR.forEach { it.clear() }
        outL = 0f; outR = 0f
    }

    private companion object {
        const val ROOM = 0.82f
        const val DAMP = 0.3f
        const val INPUT_GAIN = 0.015f
        const val OUT_GAIN = 3f
    }
}

/**
 * Ajuste suave de tempo sin cambiar el tono (WSOLA sobre PCM s16le estéreo a 48 kHz).
 *
 * Permite arrancar la pista entrante emparejada al BPM saliente (±6 %) y devolverla suavemente
 * a 1.0x sin reiniciar FFmpeg ni producir cortes.
 */
internal class WsolaTimeStretch(
    initialTempo: Float = 1f,
) {
    @Volatile
    var targetTempo: Float = initialTempo.coerceIn(MIN_TEMPO, MAX_TEMPO)
        set(value) {
            field = value.coerceIn(MIN_TEMPO, MAX_TEMPO)
        }

    private var currentTempo: Float = targetTempo
    private var engaged: Boolean = abs(currentTempo - 1f) > ENGAGE_EPS

    // Buffer circular lineal de entrada (interleaved L, R) en floats [-32768..32767]
    private var inL = FloatArray(16384)
    private var inR = FloatArray(16384)
    private var inSize = 0

    // Segunda mitad de la ventana previa ya lista para solaparse (Hs muestras)
    private var prevTailL = FloatArray(HOP_S)
    private var prevTailR = FloatArray(HOP_S)
    private var hasPrev = false
    private var refOffset = 0 // inicio natural de la continuación de la ventana previa en inL/inR
    private var nominalOffset = 0f

    /** Muestras de entrada ya consumidas hasta el último bloque emitido (para el reloj de reproducción). */
    var sourceFramesConsumed: Long = 0L
        private set
    private var baseDiscardedFrames: Long = 0L

    private val hannFall = FloatArray(HOP_S) { i ->
        0.5f * (1f + cos(PI.toFloat() * i / HOP_S))
    }
    private val hannRise = FloatArray(HOP_S) { i ->
        0.5f * (1f - cos(PI.toFloat() * i / HOP_S))
    }

    fun reset(tempo: Float = 1f) {
        val clamped = tempo.coerceIn(MIN_TEMPO, MAX_TEMPO)
        targetTempo = clamped
        currentTempo = clamped
        engaged = abs(clamped - 1f) > ENGAGE_EPS
        inSize = 0
        hasPrev = false
        refOffset = 0
        nominalOffset = 0f
        sourceFramesConsumed = 0L
        baseDiscardedFrames = 0L
    }

    /**
     * Procesa [frameCount] frames Float32 entrelazados normalizados y emite Float32 sin cuantización intermedia.
     * Cuando nunca se activó el tempo-nudge, reenvía el array original sin copia ni latencia.
     */
    fun processFloats(input: FloatArray, frameCount: Int, outputSink: (FloatArray, Int) -> Unit) {
        val validFrames = minOf(frameCount, input.size / 2).coerceAtLeast(0)
        if (validFrames <= 0) return
        if (!engaged && abs(targetTempo - 1f) <= ENGAGE_EPS) {
            sourceFramesConsumed += validFrames
            outputSink(input, validFrames)
            return
        }
        if (!engaged) {
            engaged = true
            currentTempo = targetTempo
        }
        ensureCapacity(inSize + validFrames)
        var fi = 0
        for (f in 0 until validFrames) {
            inL[inSize + f] = input[fi]
            inR[inSize + f] = input[fi + 1]
            fi += 2
        }
        inSize += validFrames
        advanceWsola(outputSink)
    }

    /**
     * Procesa [byteCount] bytes s16le estéreo y devuelve los bytes resultantes (siempre múltiplo de 4).
     * Cuando nunca se activó el tempo-nudge, devuelve el mismo rango sin copiar ni añadir latencia.
     */
    fun process(inputBytes: ByteArray, byteCount: Int, outputSink: (ByteArray, Int) -> Unit) {
        val validBytes = byteCount - (byteCount % 4)
        if (validBytes <= 0) return
        if (!engaged && abs(targetTempo - 1f) <= ENGAGE_EPS) {
            sourceFramesConsumed += validBytes / 4
            outputSink(inputBytes, validBytes)
            return
        }
        if (!engaged) {
            engaged = true
            currentTempo = targetTempo
        }
        val newFrames = validBytes / 4
        ensureCapacity(inSize + newFrames)
        var bi = 0
        for (f in 0 until newFrames) {
            inL[inSize + f] = (((inputBytes[bi + 1].toInt() and 255) shl 8) or (inputBytes[bi].toInt() and 255)).toShort() / 32_767f
            inR[inSize + f] = (((inputBytes[bi + 3].toInt() and 255) shl 8) or (inputBytes[bi + 2].toInt() and 255)).toShort() / 32_767f
            bi += 4
        }
        inSize += newFrames
        advanceWsola { floats, outFrames -> emitFloatsAsPcm16(floats, outFrames, outputSink) }
    }

    private fun advanceWsola(outputSink: (FloatArray, Int) -> Unit) {
        if (!hasPrev) {
            if (inSize < WINDOW) return
            // Primer bloque: emitimos los primeros Hs frames tal cual y guardamos los siguientes Hs como cola.
            emitFloatSpan(inL, inR, 0, HOP_S, outputSink)
            for (k in 0 until HOP_S) {
                prevTailL[k] = inL[HOP_S + k]
                prevTailR[k] = inR[HOP_S + k]
            }
            hasPrev = true
            refOffset = HOP_S
            nominalOffset = (HOP_S * currentTempo)
            sourceFramesConsumed = baseDiscardedFrames + HOP_S
        }

        val outBuf = hopOutFloats
        while (true) {
            currentTempo += 0.05f * (targetTempo - currentTempo)
            if (abs(targetTempo - 1f) <= ENGAGE_EPS && abs(currentTempo - 1f) <= ENGAGE_EPS && refOffset + HOP_S <= inSize) {
                // Reenganche sin saltos al stream continuo una vez completado el retorno suave a 1.0x.
                var oi = 0
                for (k in 0 until HOP_S) {
                    val wF = hannFall[k]
                    val wR = hannRise[k]
                    outBuf[oi++] = prevTailL[k] * wF + inL[refOffset + k] * wR
                    outBuf[oi++] = prevTailR[k] * wF + inR[refOffset + k] * wR
                }
                outputSink(outBuf, HOP_S)
                val tailStart = refOffset + HOP_S
                val remFrames = inSize - tailStart
                if (remFrames > 0) {
                    emitFloatSpan(inL, inR, tailStart, remFrames, outputSink)
                }
                baseDiscardedFrames += inSize
                sourceFramesConsumed = baseDiscardedFrames
                inSize = 0
                hasPrev = false
                refOffset = 0
                nominalOffset = 0f
                currentTempo = 1f
                engaged = false
                return
            }
            val nomInt = nominalOffset.roundToInt().coerceAtLeast(0)
            val searchEnd = nomInt + SEARCH
            val minForward = (refOffset - HOP_S / 2).coerceAtLeast(0)
            val searchStart = maxOf(nomInt - SEARCH, minForward).coerceAtMost(searchEnd)
            if (searchEnd + WINDOW > inSize) break

            val best = findBestOffset(refOffset, searchStart, searchEnd)
            var oi = 0
            for (k in 0 until HOP_S) {
                val wF = hannFall[k]
                val wR = hannRise[k]
                outBuf[oi++] = prevTailL[k] * wF + inL[best + k] * wR
                outBuf[oi++] = prevTailR[k] * wF + inR[best + k] * wR
                prevTailL[k] = inL[best + HOP_S + k]
                prevTailR[k] = inR[best + HOP_S + k]
            }
            outputSink(outBuf, HOP_S)

            refOffset = best + HOP_S
            nominalOffset += HOP_S * currentTempo
            sourceFramesConsumed = maxOf(sourceFramesConsumed, baseDiscardedFrames + refOffset)

            val safeDiscard = minOf(refOffset, (nominalOffset.toInt() - SEARCH).coerceAtLeast(0))
            if (safeDiscard >= HOP_S) {
                val rem = inSize - safeDiscard
                if (rem > 0) {
                    System.arraycopy(inL, safeDiscard, inL, 0, rem)
                    System.arraycopy(inR, safeDiscard, inR, 0, rem)
                }
                inSize = rem
                refOffset -= safeDiscard
                nominalOffset -= safeDiscard
                baseDiscardedFrames += safeDiscard
            }
        }
    }

    fun flushFloats(outputSink: (FloatArray, Int) -> Unit) {
        if (!engaged) return
        if (hasPrev) {
            emitFloatSpan(prevTailL, prevTailR, 0, HOP_S, outputSink)
            hasPrev = false
        }
        if (refOffset < inSize) {
            emitFloatSpan(inL, inR, refOffset, inSize - refOffset, outputSink)
        }
        baseDiscardedFrames += inSize
        sourceFramesConsumed = maxOf(sourceFramesConsumed, baseDiscardedFrames)
        inSize = 0
        refOffset = 0
        engaged = false
    }

    fun flush(outputSink: (ByteArray, Int) -> Unit) {
        flushFloats { floats, outFrames -> emitFloatsAsPcm16(floats, outFrames, outputSink) }
    }

    private fun findBestOffset(ref: Int, start: Int, end: Int): Int {
        if (ref + HOP_S > inSize) return ((start + end) / 2).coerceIn(start, end)
        var bestPos = ((start + end) / 2).coerceIn(start, end)
        var bestScore = Double.NEGATIVE_INFINITY
        var pos = start
        while (pos <= end) {
            val score = windowCorrelation(ref, pos, step = 4)
            if (score > bestScore) {
                bestScore = score
                bestPos = pos
            }
            pos += 4
        }
        val fineStart = (bestPos - 3).coerceAtLeast(start)
        val fineEnd = (bestPos + 3).coerceAtMost(end)
        for (p in fineStart..fineEnd) {
            if (p == bestPos) continue
            val score = windowCorrelation(ref, p, step = 2)
            if (score > bestScore) {
                bestScore = score
                bestPos = p
            }
        }
        return bestPos
    }

    private fun windowCorrelation(ref: Int, pos: Int, step: Int): Double {
        var corr = 0.0
        var normA = 0.0
        var normB = 0.0
        var k = 0
        while (k < HOP_S) {
            val a = (inL[ref + k] + inR[ref + k]).toDouble()
            val b = (inL[pos + k] + inR[pos + k]).toDouble()
            corr += a * b
            normA += a * a
            normB += b * b
            k += step
        }
        val denom = kotlin.math.sqrt(normA * normB)
        return if (denom > 1e-12) corr / denom else 0.0
    }

    private val hopOutFloats = FloatArray(HOP_S * 2)
    private var emitFloatScratch = FloatArray(0)
    private var emitPcmScratch = ByteArray(0)

    private fun emitFloatSpan(l: FloatArray, r: FloatArray, offset: Int, frames: Int, outputSink: (FloatArray, Int) -> Unit) {
        if (frames <= 0) return
        val needed = frames * 2
        if (emitFloatScratch.size < needed) emitFloatScratch = FloatArray(needed)
        val out = emitFloatScratch
        var oi = 0
        for (f in 0 until frames) {
            out[oi++] = l[offset + f]
            out[oi++] = r[offset + f]
        }
        outputSink(out, frames)
    }

    private fun emitFloatsAsPcm16(floats: FloatArray, frames: Int, outputSink: (ByteArray, Int) -> Unit) {
        if (frames <= 0) return
        val needed = frames * 4
        if (emitPcmScratch.size < needed) emitPcmScratch = ByteArray(needed)
        val out = emitPcmScratch
        var fi = 0
        var oi = 0
        for (f in 0 until frames) {
            val sL = (floats[fi++].coerceIn(-1f, 1f) * 32_767f).roundToInt()
            val sR = (floats[fi++].coerceIn(-1f, 1f) * 32_767f).roundToInt()
            out[oi] = sL.toByte()
            out[oi + 1] = (sL shr 8).toByte()
            out[oi + 2] = sR.toByte()
            out[oi + 3] = (sR shr 8).toByte()
            oi += 4
        }
        outputSink(out, needed)
    }

    private fun ensureCapacity(needed: Int) {
        if (needed <= inL.size) return
        var nextCap = inL.size
        while (nextCap < needed) nextCap *= 2
        inL = inL.copyOf(nextCap)
        inR = inR.copyOf(nextCap)
    }

    private companion object {
        const val HOP_S = 960 // 20 ms a 48 kHz
        const val WINDOW = HOP_S * 2 // 40 ms
        const val SEARCH = 672 // ±14 ms (cubre al menos un ciclo completo de graves ~70 Hz)
        const val MIN_TEMPO = 0.85f
        const val MAX_TEMPO = 1.15f
        const val ENGAGE_EPS = 0.001f // = DjTempoMatch.STRETCH_EPS
    }
}
