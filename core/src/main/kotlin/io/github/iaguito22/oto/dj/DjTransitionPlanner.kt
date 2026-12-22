package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.lyrics.Lyrics
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToLong

/** Tipo de transición recomendado entre la pista saliente y la entrante. */
enum class DjTransitionStyle {
    /**
     * Las dos con pulso claro y a ±6 % de tempo: mezcla larga con los beats cuadrados (la que se va se ajusta al
     * tempo de la que entra y se corrige la fase), las dos sonando a la vez y relevo de graves en un beat.
     */
    BeatMatchLongMix,
    /** Fundido equal-power sin efectos (la mezcla inteligente apagada). */
    SmoothEqualPower,
    /**
     * Sin beats que cuadrar (tempo distinto, pulso dudoso o sin analizar): la que se va pierde los graves y el bombo
     * con un pasa-altos que sube poco a poco, así sus golpes no chocan con los de la que entra; eco a tempo al final si
     * cambia de tanda o el tempo es muy distinto. Igual de larga que las otras.
     */
    EchoOutFilterSweep,
    /**
     * La que se va tiene pulso claro pero no se puede cuadrar con la otra (tempo muy distinto o la otra sin pulso): se
     * repite su último compás en bucle, cada vez más corto («roll»), mientras un pasa-altos le quita el bombo, y la
     * nueva entra encima en la segunda mitad. Sin dos baterías a la vez desfasadas.
     */
    LoopRollOut,
    /** Bucle vocal con respuesta de frase compartida en la canción entrante (motor v2). */
    LyricLoopCut,
    /** Pickup corto + silencio nítido + entrada directa al tiempo 1 de un drop/estribillo (motor v2). */
    EnergyDropCut,
}

/** Nombre corto para la cola (el mismo que los estilos del puente en el móvil). */
val DjTransitionStyle.label: String
    get() = when (this) {
        DjTransitionStyle.BeatMatchLongMix -> "Cuadre de beats"
        DjTransitionStyle.SmoothEqualPower -> "Fundido suave"
        DjTransitionStyle.EchoOutFilterSweep -> "Filtro + eco"
        DjTransitionStyle.LoopRollOut -> "Bucle y roll"
        DjTransitionStyle.LyricLoopCut -> "Bucle vocal"
        DjTransitionStyle.EnergyDropCut -> "Corte en drop"
    }

/**
 * Nombre del plan para la cola y `oto.mix`: el del puente, el mismo que se enseña cuando ya está preparado. [style] junta
 * varios puentes en uno (el vinilo va con los cortes) y el aviso cambiaba de «Corte en drop» a «Frenazo de vinilo» (#11).
 */
val DjTransitionPlan.label: String
    get() = bridgeSpec?.label ?: style.label

/** Nombre de la mezcla en vivo (sin puente): ahí un vinilo suena como un corte, porque el frenazo solo lo hace el puente. */
val DjTransitionPlan.liveLabel: String
    get() = if (bridgeSpec?.phraseEndCut == true) DjBridgeSpec.PHRASE_END_CUT_LABEL else style.label

/** Plan de transición ejecutable por Android (`Crossfade`/`SmartMix`) y Desktop (`DesktopAudioEngine`/`DesktopAudioMix`). */
data class DjTransitionPlan(
    val style: DjTransitionStyle,
    val fadeDurationMs: Long,
    /**
     * Relación de tempo saliente/entrante (con mitades y dobles). La entrante NO se acelera: en Android se ajusta la
     * que se va ([outgoingSpeed]), que ya no vuelve; en el PC la entrante va a este ritmo hasta que la otra se apaga.
     */
    val incomingTempoNudge: Double = 1.0,
    /** Velocidad para la saliente durante la mezcla, para que su tempo sea el de la entrante (1/[incomingTempoNudge]). */
    val outgoingSpeed: Double = 1.0,
    /** En qué punto del fundido (0..1) se cambian los graves de una a otra. */
    val bassSwapAt: Float = 0.5f,
    /** Cuadrar la fase de los beats en vivo (las dos tienen rejilla fiable). */
    val phaseLock: Boolean = false,
    /** Análisis usados (para cuadrar la fase en vivo y para los registros). */
    val outgoingAudio: AudioMetrics? = null,
    val incomingAudio: AudioMetrics? = null,
    /** Instante en la saliente (ms) donde arranca el fundido de salida. */
    val outgoingFadeStartMs: Long,
    /** Punto de entrada recomendado en la entrante (ms), evitando silencio inicial y alineado al downbeat. */
    val incomingStartMs: Long,
    /** Ajuste lineal de volumen para igualar loudness de la entrante con la saliente. */
    val incomingGainMatch: Float = 1f,
    val useBassSwap: Boolean = true,
    val useHighPassSweep: Boolean = false,
    val highPassStartHz: Float = 120f,
    val highPassEndHz: Float = 3_600f,
    val echoOutWet: Float = 0f,
    val echoDelayMs: Long = 320L,
    val echoFeedback: Float = 0.35f,
    val bpmDiffPercent: Double? = null,
    val reason: String = "",
    /**
     * Bucle de la saliente: empieza en [loopStartMs] (un tiempo fuerte; también es donde arranca el fundido), dura
     * [loopBeats] beats de [loopBeatMs]. Sin bucle si [loopBeats] es 0.
     */
    val loopStartMs: Long = -1L,
    val loopBeats: Int = 0,
    val loopBeatMs: Double = 0.0,
    /** Especificación v2 para renderizado anticipado de puente en Android sin deriva entre reproductores. */
    val bridgeSpec: DjBridgeSpec? = null,
)

/**
 * Planificador compartido de transiciones según BPM, salto de género/tanda, análisis real de audio y segmentos ADHD.
 */
object DjTransitionPlanner {
    /**
     * Listas y radio: lo que puede durar una mezcla con la voz separada si la de siempre sería más corta (unos 4 compases, lo
     * mínimo para un relevo de voces). Si la de siempre es más larga, manda ella.
     */
    internal const val LIST_VOICE_MIX_MS = 8_000L

    /** Listas y radio: canción de más (el final de A o el principio de B) que puede saltarse una mezcla con la voz separada. */
    internal const val LIST_VOICE_SKIP_MS = 8_000L

    private const val BEAT_MATCH_MAX_PCT = 6.0
    private const val ECHO_OUT_MIN_PCT = 10.0
    /** Lo que se deja sonar tras el último verso antes de empezar a mezclar (la última sílaba y su cola). */
    private const val VOCAL_TAIL_MS = 600L
    /** Lo mínimo que se acorta un fundido para que no se pisen dos voces. */
    private const val MIN_VOICE_FADE_MS = 5_000L
    /** Con menos mezcla que esto no da para un bucle que se oiga repetir. */
    private const val MIN_LOOP_FADE_MS = 4_000L
    /** Lo que tiene que quedar de canción tras la mezcla con bucle (sigue avanzando por debajo). */
    private const val LOOP_END_MARGIN_MS = 400L
    /** En qué punto del fundido empieza a oírse la nueva en el bucle con roll. */
    const val LOOP_ROLL_IN_AT = 0.3
    /** Lo más corta que deja el DJ una mezcla (salvo que la canción no dé para más). */
    private const val MIN_AUTO_FADE_MS = 4_000L
    /** En una lista normal solo se salta el silencio del principio, nunca una intro de verdad. */
    private const val MAX_SKIPPED_INTRO_MS = 4_000L
    /** Hasta dónde se aleja la salida del final del trozo (DJ rápido) o del final de la canción. */
    private const val ADHD_REACH_MS = 14_000L
    private const val FULL_REACH_MS = 45_000L
    /** Desde cuánto se oye una canción en la mezcla (−9 dB) y hasta qué punto importa que canten las dos. */
    private const val AUDIBLE = 0.35f
    private const val CLASH_UNTIL = 0.85f
    private const val CLASH_STEP = 0.025f
    private const val CLASH_COST = 4.0
    private const val LOOP_VOICE_MS = 300L
    private const val LOOP_VOICE_COST = 3.0
    private const val MID_PHRASE_COST = 1.0

    fun plan(
        outgoingDurationMs: Long,
        configuredFadeMs: Long,
        outgoingAudio: AudioMetrics? = null,
        incomingAudio: AudioMetrics? = null,
        outgoingVibe: VibeScore? = null,
        incomingVibe: VibeScore? = null,
        outgoingGenre: String? = null,
        incomingGenre: String? = null,
        tandaChanged: Boolean = false,
        outgoingAdhd: AdhdSegment? = null,
        incomingAdhd: AdhdSegment? = null,
        /** Cuándo deja de cantar la saliente (fin del último verso de su letra sincronizada), si se sabe. */
        outgoingVocalEndMs: Long? = null,
        /** Cuándo empieza a cantar la entrante, si se sabe. */
        incomingVocalStartMs: Long? = null,
        /** Dónde canta la saliente (bloques de su letra sincronizada); vacío si no se sabe. */
        outgoingVocals: List<SongSection> = emptyList(),
        /** Dónde canta la entrante; vacío si no se sabe. */
        incomingVocals: List<SongSection> = emptyList(),
        /**
         * El DJ decide cuánto dura la mezcla y dónde empieza (en beats y compases de la música, sin pisar dos voces);
         * [configuredFadeMs] solo dice si hay mezcla (> 0). Sin esto, se respeta [configuredFadeMs].
         */
        autoLength: Boolean = false,
        /** La entrante empieza por su principio (sin el silencio inicial), como en una lista normal. */
        incomingFromStart: Boolean = false,
        incomingDurationMs: Long = 0L,
        outgoingLyrics: Lyrics.Synced? = null,
        incomingLyrics: Lyrics.Synced? = null,
        djMode: DjMode = DjMode.Normal,
        isDjSession: Boolean = true,
        recentStyles: List<DjBridgeStyle> = emptyList(),
        stemsAvailable: Boolean = false,
        longClubFromMs: Long = Long.MAX_VALUE,
    ): DjTransitionPlan {
        val safeOutDur = outgoingDurationMs.coerceAtLeast(0L)
        val baseFade = configuredFadeMs.coerceAtLeast(0L)
        val auto = autoLength && baseFade > 0L
        val effectiveDjSession = isDjSession && !incomingFromStart
        val hasV4Bars = outgoingAudio?.bars?.isNotEmpty() == true && incomingAudio?.bars?.isNotEmpty() == true
        val hasSyncedPair = outgoingLyrics != null && incomingLyrics != null
        if (baseFade > 0L && (outgoingVocals.any { it.isChorus } || outgoingLyrics != null || hasV4Bars || hasSyncedPair || (!effectiveDjSession && incomingDurationMs > 0L && (outgoingAudio?.analyzedMs ?: 0L) > 0L))) {
            fun bridge(stems: Boolean, room: DjBridgePlanner.VoiceRoom = DjBridgePlanner.VoiceRoom()) = DjBridgePlanner.plan(
                outgoingDurationMs = safeOutDur,
                incomingDurationMs = incomingDurationMs,
                configuredFadeMs = baseFade,
                outgoingAudio = outgoingAudio,
                incomingAudio = incomingAudio,
                outgoingLyrics = outgoingLyrics,
                incomingLyrics = incomingLyrics,
                outgoingVocals = outgoingVocals,
                incomingVocals = incomingVocals,
                outgoingAdhd = outgoingAdhd,
                incomingAdhd = incomingAdhd,
                tandaChanged = tandaChanged,
                djMode = djMode,
                isDjSession = effectiveDjSession,
                autoLength = auto,
                recentStyles = recentStyles,
                incomingFromStart = incomingFromStart,
                stemsAvailable = stems,
                longClubFromMs = longClubFromMs,
                voiceRoom = room,
            )
            // Listas y radio: la voz separada mejora la mezcla sin alargarla ni comerse canción (Iago, 22/12: lo largo se
            // queda en el DJ). La referencia es la mezcla que saldría sin ella.
            val spec = if (stemsAvailable && !effectiveDjSession) {
                val plain = bridge(false)
                bridge(true, DjBridgePlanner.VoiceRoom(
                    maxMs = maxOf(LIST_VOICE_MIX_MS, plain.transitionDurationMs),
                    fromMs = plain.cueOutStartMs - LIST_VOICE_SKIP_MS,
                    entryToMs = plain.entryInMs + LIST_VOICE_SKIP_MS,
                ))
            } else bridge(stemsAvailable)
            return fromBridgeSpec(spec, outgoingAudio, incomingAudio)
        }

        // Diferencia porcentual de BPM considerando también mitades/dobles musicales si cae cerca.
        val outBpm = outgoingAudio?.takeIf { it.bpm != null && it.bpmConfidence >= 0.25 }?.bpm
        val inBpm = incomingAudio?.takeIf { it.bpm != null && it.bpmConfidence >= 0.25 }?.bpm
        val bpmInfo = if (outBpm != null && inBpm != null && inBpm > 0.0) {
            val directRatio = outBpm / inBpm
            val halfRatio = outBpm / (inBpm * 2.0)
            val doubleRatio = outBpm / (inBpm * 0.5)
            val candidates = listOf(directRatio, halfRatio, doubleRatio)
            val bestRatio = candidates.minBy { abs(it - 1.0) }
            val diffPct = abs(bestRatio - 1.0) * 100.0
            bestRatio to diffPct
        } else null

        val bpmDiffPct = bpmInfo?.second
        val genreJump = !outgoingGenre.isNullOrBlank() && !incomingGenre.isNullOrBlank() &&
            !outgoingGenre.equals(incomingGenre, ignoreCase = true)

        // Solo se cuadran beats si las dos tienen pulso claro y rejilla: con un BPM dudoso, dos baterías a la vez
        // durante 10 s suenan desfasadas. Un cambio de tanda o de género con el mismo tempo también se cuadra.
        // Y bombo al pulso en las dos (final de la saliente y principio de la entrante): sin él no se cuadra. Esta ruta
        // solo se usa si a alguna le faltan compases, así que en la práctica no cuadra nunca (sin prueba de bombo); se
        // deja la comprobación por si llega un análisis con compases solo en una.
        val kicksOk = outgoingAudio != null && incomingAudio != null &&
            DjTempoMatch.kickOnBeat(outgoingAudio.bars, safeOutDur - 40_000L, safeOutDur) >= DjTempoMatch.MIN_KICK_ON_BEAT &&
            DjTempoMatch.kickOnBeat(incomingAudio.bars, 0L, 30_000L) >= DjTempoMatch.MIN_KICK_ON_BEAT
        val bothReliable = outgoingAudio?.beatReliable == true && incomingAudio?.beatReliable == true
        // Sin cuadrar, pero con el pulso de la que se va claro: bucle de su último compás en vez de un fundido a secas.
        var style = when {
            bothReliable && kicksOk && bpmDiffPct != null && bpmDiffPct <= BEAT_MATCH_MAX_PCT -> DjTransitionStyle.BeatMatchLongMix
            outgoingAudio?.beatReliable == true && (auto || baseFade >= MIN_LOOP_FADE_MS) -> DjTransitionStyle.LoopRollOut
            else -> DjTransitionStyle.EchoOutFilterSweep
        }
        val onBeat = style != DjTransitionStyle.EchoOutFilterSweep

        // La duración elegida en Ajustes se respeta en todas (antes los saltos de tanda se quedaban en ~3 s y cortaban
        // el rollo). Solo se limita a un tercio de la canción, o del trozo en DJ rápido.
        var fadeDurationMs = when {
            baseFade <= 0L -> 0L
            outgoingAdhd != null -> minOf(baseFade, outgoingAdhd.clipDurationMs / 3L)
            safeOutDur > 0L -> baseFade.coerceAtMost(safeOutDur / 3L)
            else -> baseFade
        }

        // Punto de salida en saliente: busca valles/zonas relajadas antes del silencio final (evita cruzar sobre estribillo).
        val rawOutEnd = when {
            outgoingAdhd != null -> outgoingAdhd.endMs
            outgoingAudio != null && outgoingAudio.outroStartMs > fadeDurationMs * 2L -> minOf(safeOutDur, outgoingAudio.outroStartMs)
            else -> safeOutDur
        }
        val tailStart = (rawOutEnd - fadeDurationMs).coerceAtLeast(0L)
        val rawFadeStart = when {
            outgoingAudio != null && fadeDurationMs > 0L && outgoingAudio.energyCurve.isNotEmpty() && outgoingAdhd != null -> {
                val minAdhdFade = maxOf(
                    outgoingAdhd.startMs + AdhdPlanner.MIN_CLIP_MS - fadeDurationMs,
                    outgoingAdhd.fadeOutStartMs - 6_000L,
                ).coerceIn(0L, tailStart)
                val softAdhd = outgoingAudio.findSoftTransitionStartMs(
                    minMs = minAdhdFade,
                    maxMs = tailStart,
                    windowMs = fadeDurationMs,
                    preferLate = true,
                    preferDownbeat = onBeat,
                )
                val adhdStats = outgoingAudio.windowEnergyStats(tailStart, rawOutEnd)
                val softStats = softAdhd?.let { outgoingAudio.windowEnergyStats(it, it + fadeDurationMs) }
                if (softAdhd != null && adhdStats != null && softStats != null && softStats.first + 8.0 < adhdStats.first) {
                    softAdhd
                } else {
                    tailStart
                }
            }
            outgoingAudio != null && fadeDurationMs > 0L && outgoingAudio.energyCurve.isNotEmpty() -> {
                val tailStats = outgoingAudio.windowEnergyStats(tailStart, rawOutEnd)
                val searchMin = maxOf(rawOutEnd / 2L, rawOutEnd - maxOf(28_000L, fadeDurationMs * 3L)).coerceAtMost(tailStart)
                val soft = outgoingAudio.findSoftTransitionStartMs(
                    minMs = searchMin,
                    maxMs = tailStart,
                    windowMs = fadeDurationMs,
                    preferLate = true,
                    preferDownbeat = onBeat,
                )
                val softStats = soft?.let { outgoingAudio.windowEnergyStats(it, it + fadeDurationMs) }
                // Si el final natural ya es suave, se conserva; si el final pega estribillo intenso, salimos en el valle previo.
                if (soft != null && tailStats != null && softStats != null && tailStats.first >= 50.0 && softStats.first <= tailStats.first - 14.0) {
                    soft
                } else {
                    tailStart
                }
            }
            else -> tailStart
        }
        val outgoingFadeStartMs = (if (outgoingAudio != null && fadeDurationMs > 0L) {
            val window = minOf(650L, fadeDurationMs / 4L)
            val snapped = outgoingAudio.snapBeatMs(
                targetMs = rawFadeStart,
                minMs = (rawFadeStart - window).coerceAtLeast(0L),
                maxMs = (rawFadeStart + window).coerceAtMost((rawOutEnd - minOf(fadeDurationMs, 1_500L)).coerceAtLeast(0L)),
                preferDownbeat = onBeat,
            )
            val baseStats = outgoingAudio.windowEnergyStats(rawFadeStart, rawFadeStart + fadeDurationMs)
            val snapStats = outgoingAudio.windowEnergyStats(snapped, snapped + fadeDurationMs)
            if (baseStats != null && snapStats != null && snapStats.first > baseStats.first + 12.0) rawFadeStart else snapped
        } else {
            rawFadeStart
        }).let { start ->
            // Con letra: si la voz de la que se va acaba poco antes del fundido, se empieza justo al acabar la voz
            // (el fundido se alarga hasta el doble): la cola instrumental se mezcla con la entrada de la otra.
            val vocalEnd = outgoingVocalEndMs
            if (outgoingAdhd == null && vocalEnd != null && fadeDurationMs > 0L &&
                vocalEnd < start && vocalEnd + VOCAL_TAIL_MS >= rawOutEnd - fadeDurationMs * 2L
            ) {
                val afterVoice = (vocalEnd + VOCAL_TAIL_MS).coerceAtMost(start)
                val snapped = outgoingAudio?.snapBeatMs(afterVoice, afterVoice, (afterVoice + 1_000L).coerceAtMost(start), preferDownbeat = true) ?: afterVoice
                fadeDurationMs = (rawOutEnd - snapped).coerceAtLeast(fadeDurationMs)
                snapped
            } else {
                start
            }
        }

        // Punto de entrada en entrante: en ADHD entra en la respiración suave previa al drop; en normal busca pocket suave tras intro.
        val incomingStartMs = when {
            incomingAdhd != null -> {
                if (incomingAudio != null) {
                    incomingAudio.snapBeatMs(
                        targetMs = incomingAdhd.startMs,
                        minMs = maxOf(0L, incomingAdhd.startMs - 500L),
                        maxMs = minOf(incomingAdhd.endMs - AdhdPlanner.MIN_CLIP_MS / 2L, incomingAdhd.startMs + 500L).coerceAtLeast(incomingAdhd.startMs),
                        preferDownbeat = true,
                    )
                } else {
                    incomingAdhd.startMs
                }
            }
            incomingFromStart -> {
                val silence = incomingAudio?.introEndMs?.takeIf { it <= MAX_SKIPPED_INTRO_MS } ?: 0L
                if (onBeat && incomingAudio != null && silence > 0L) {
                    incomingAudio.snapBeatMs(silence, silence, silence + 1_000L, preferDownbeat = true)
                } else silence
            }
            incomingAudio != null -> {
                val minStart = incomingAudio.introEndMs.coerceAtMost((incomingAudio.durationMs / 4L).coerceAtLeast(0L))
                val maxSoftEntry = minOf(
                    (incomingAudio.durationMs / 3L).coerceAtLeast(minStart),
                    minStart + 6_000L,
                )
                val softEntry = if (incomingAudio.energyCurve.isNotEmpty() && maxSoftEntry > minStart + 1_000L) {
                    incomingAudio.findSoftTransitionStartMs(
                        minMs = minStart,
                        maxMs = maxSoftEntry,
                        windowMs = maxOf(2_000L, fadeDurationMs),
                        preferLate = false,
                        preferDownbeat = onBeat,
                    )
                } else null
                val entryTarget = softEntry ?: minStart
                if (onBeat) {
                    incomingAudio.snapBeatMs(
                        targetMs = entryTarget,
                        minMs = entryTarget,
                        maxMs = entryTarget + 2_500L,
                        preferDownbeat = true,
                    )
                } else {
                    entryTarget
                }
            }
            else -> 0L
        }

        // Igualación suave de volumen por RMS real.
        val incomingGainMatch = if (outgoingAudio != null && incomingAudio != null) {
            val deltaDb = (outgoingAudio.rmsDb - incomingAudio.rmsDb).coerceIn(-4.0, 4.0)
            10.0.pow(deltaDb / 20.0).toFloat().coerceIn(0.65f, 1.45f)
        } else 1f

        val nudge = if (style == DjTransitionStyle.BeatMatchLongMix && bpmInfo != null) {
            bpmInfo.first.coerceIn(0.94, 1.06)
        } else 1.0

        // Si la entrante empieza a cantar mientras la otra aún canta, las dos voces se pisan: se acorta el fundido para
        // que la nueva voz llegue cuando la otra ya está casi apagada (60 % del fundido).
        val inVoice = incomingVocalStartMs?.let { it - incomingStartMs }
        val outSingsAtEnd = outgoingVocalEndMs != null && outgoingVocalEndMs > outgoingFadeStartMs + fadeDurationMs / 3L
        val fadeStartManual = if (inVoice != null && inVoice > 0L && outSingsAtEnd && inVoice < fadeDurationMs * 6L / 10L) {
            val shorter = (inVoice * 10L / 6L).coerceAtLeast(minOf(fadeDurationMs, MIN_VOICE_FADE_MS))
            val delta = fadeDurationMs - shorter
            fadeDurationMs = shorter
            outgoingFadeStartMs + delta
        } else outgoingFadeStartMs

        // Con el DJ decidiendo: se prueban varios puntos de salida (en compases) y duraciones (en beats) y se queda el
        // que mejor suena: sin dos voces a la vez, saliendo cuando acaba una parte y no encima de un estribillo.
        val fadeStartFinal = if (auto && safeOutDur > 0L) {
            val pick = chooseWindow(
                style = style,
                outAudio = outgoingAudio,
                inAudio = incomingAudio,
                outDurMs = safeOutDur,
                outAdhd = outgoingAdhd,
                incomingStartMs = incomingStartMs,
                outVoice = Voice.of(outgoingVocals, untilMs = outgoingVocalEndMs),
                inVoice = Voice.of(incomingVocals, fromMs = incomingVocalStartMs),
                outSpeed = if (nudge != 1.0) (1.0 / nudge).coerceIn(0.94, 1.06) else 1.0,
            )
            fadeDurationMs = pick.second
            pick.first
        } else fadeStartManual

        // Bucle: arranca en el tiempo fuerte más cercano al inicio del fundido (y el fundido con él), dura un compás de
        // ese trozo de la canción (dos si el compás es muy corto) y se repite hasta el final de la mezcla.
        var loopStartMs = -1L
        var loopBeats = 0
        var loopBeatMs = 0.0
        var fadeStartLooped = fadeStartFinal
        if (style != DjTransitionStyle.EchoOutFilterSweep && outgoingAudio != null && fadeDurationMs >= MIN_LOOP_FADE_MS) {
            val period = outgoingAudio.localPeriodMs(fadeStartFinal)
            if (period != null) {
                val reach = (period * 2.0).roundToLong()
                val bar = outgoingAudio.snapBeatMs(
                    targetMs = fadeStartFinal,
                    minMs = (fadeStartFinal - reach).coerceAtLeast(0L),
                    maxMs = fadeStartFinal + reach / 2L,
                    preferDownbeat = true,
                )
                val beat = outgoingAudio.nearestBeatMs(bar)?.roundToLong()
                if (beat != null && beat >= 0L && beat + fadeDurationMs <= safeOutDur - LOOP_END_MARGIN_MS) {
                    loopStartMs = beat
                    loopBeats = if (period * 4.0 < 1_500.0) 8 else 4
                    loopBeatMs = period
                    fadeStartLooped = beat
                }
            }
        }
        if (style == DjTransitionStyle.LoopRollOut && loopBeats == 0) style = DjTransitionStyle.EchoOutFilterSweep
        // En el bucle con roll la nueva entra en la segunda mitad: se adelanta su arranque para que su punto de entrada
        // suene justo cuando se la empieza a oír.
        val incomingStartFinal = if (style == DjTransitionStyle.LoopRollOut && incomingStartMs > 0L) {
            (incomingStartMs - (fadeDurationMs * LOOP_ROLL_IN_AT).toLong()).coerceAtLeast(0L)
        } else incomingStartMs

        // Eco a tempo exacto (un beat, o su doble/mitad para que quepa): con un retardo que no cae en el beat el eco
        // suena a la canción duplicada y desfasada. Sin pulso fiable, sin eco.
        val beatMs = outgoingAudio?.takeIf { it.bpm != null && it.bpmConfidence >= AudioMetrics.BEAT_MATCH_CONFIDENCE }?.beatPeriodMs
        val echoDelayMs = beatMs?.let {
            var d = it
            while (d < 240.0) d *= 2.0
            while (d > 950.0) d /= 2.0
            d.roundToLong()
        }
        val bigJump = tandaChanged || (bpmDiffPct != null && bpmDiffPct > ECHO_OUT_MIN_PCT)
        val echoWet = if (style == DjTransitionStyle.EchoOutFilterSweep && bigJump && echoDelayMs != null) 0.32f else 0f
        val reason = when (style) {
            DjTransitionStyle.BeatMatchLongMix -> "beats cuadrados ±${"%.1f".format(bpmDiffPct ?: 0.0)}% BPM"
            DjTransitionStyle.EchoOutFilterSweep -> buildString {
                append("filtro")
                if (echoWet > 0f) append(" + eco $echoDelayMs ms")
                append(
                    when {
                        tandaChanged -> " (cambio de tanda)"
                        genreJump -> " ($outgoingGenre → $incomingGenre)"
                        bpmDiffPct != null -> " (${"%.0f".format(bpmDiffPct)}% ΔBPM)"
                        outgoingAudio == null || incomingAudio == null -> " (sin analizar)"
                        else -> " (pulso dudoso)"
                    },
                )
            }
            DjTransitionStyle.SmoothEqualPower -> "mezcla suave"
            DjTransitionStyle.LoopRollOut -> buildString {
                append("bucle de $loopBeats beats + roll")
                append(
                    when {
                        bpmDiffPct != null -> " (${"%.0f".format(bpmDiffPct)}% ΔBPM)"
                        incomingAudio == null -> " (la otra sin analizar)"
                        else -> " (la otra sin pulso claro)"
                    },
                )
            }
            DjTransitionStyle.LyricLoopCut -> "bucle vocal"
            DjTransitionStyle.EnergyDropCut -> "corte en drop"
        }.let { if (style == DjTransitionStyle.BeatMatchLongMix && loopBeats > 0) "$it, bucle de $loopBeats beats" else it }

        return DjTransitionPlan(
            style = style,
            fadeDurationMs = fadeDurationMs,
            incomingTempoNudge = nudge,
            outgoingSpeed = if (nudge != 1.0) (1.0 / nudge).coerceIn(0.94, 1.06) else 1.0,
            bassSwapAt = when (style) {
                DjTransitionStyle.BeatMatchLongMix -> 0.5f
                DjTransitionStyle.LoopRollOut -> 0.7f
                else -> 0.55f
            },
            // La fase solo se cuadra a tempo directo (no a mitad/doble, donde un beat de una son dos de la otra).
            phaseLock = style == DjTransitionStyle.BeatMatchLongMix && outBpm != null && inBpm != null &&
                abs(outBpm / inBpm - 1.0) * 100.0 <= BEAT_MATCH_MAX_PCT,
            outgoingAudio = outgoingAudio,
            incomingAudio = incomingAudio,
            outgoingFadeStartMs = fadeStartLooped,
            incomingStartMs = incomingStartFinal,
            incomingGainMatch = incomingGainMatch,
            useBassSwap = true,
            useHighPassSweep = style == DjTransitionStyle.EchoOutFilterSweep || style == DjTransitionStyle.LoopRollOut,
            highPassStartHz = 30f,
            highPassEndHz = 1_800f,
            echoOutWet = echoWet,
            echoDelayMs = echoDelayMs ?: 0L,
            echoFeedback = 0.32f,
            bpmDiffPercent = bpmDiffPct,
            reason = reason,
            loopStartMs = loopStartMs,
            loopBeats = loopBeats,
            loopBeatMs = loopBeatMs,
        )
    }

    internal fun fromBridgeSpec(
        spec: DjBridgeSpec,
        outgoingAudio: AudioMetrics?,
        incomingAudio: AudioMetrics?,
    ): DjTransitionPlan {
        val mappedStyle = when (spec.style) {
            DjBridgeStyle.LyricLoopCut -> DjTransitionStyle.LyricLoopCut
            DjBridgeStyle.BeatMatchLongMix, DjBridgeStyle.VocalCarryover, DjBridgeStyle.ClubMashup -> DjTransitionStyle.BeatMatchLongMix
            DjBridgeStyle.OutroLoopMix -> DjTransitionStyle.LoopRollOut
            DjBridgeStyle.EnergyDropCut, DjBridgeStyle.DropSwap, DjBridgeStyle.BrakeCut -> DjTransitionStyle.EnergyDropCut
            DjBridgeStyle.FilterEcho, DjBridgeStyle.WashOutFade -> DjTransitionStyle.EchoOutFilterSweep
            DjBridgeStyle.SmartFade, DjBridgeStyle.OutroTail -> DjTransitionStyle.SmoothEqualPower
        }
        val bpmRel = if (spec.bpmA > 0.0 && spec.bpmB > 0.0) DjHarmonic.bpmRelation(spec.bpmA, spec.bpmB).relDiffPct else null
        return DjTransitionPlan(
            style = mappedStyle,
            fadeDurationMs = if (spec.transitionDurationMs == 0L) 0L else spec.transitionDurationMs.coerceAtLeast(350L),
            incomingTempoNudge = spec.tempoMatchRatio.coerceIn(0.75, 1.35),
            outgoingSpeed = when {
                DjTempoMatch.isStretched(spec.outgoingTempoRatio) -> spec.outgoingTempoRatio.coerceIn(0.80, 1.25)
                DjTempoMatch.isStretched(spec.tempoMatchRatio) -> (1.0 / spec.tempoMatchRatio).coerceIn(0.80, 1.25)
                else -> 1.0
            },
            bassSwapAt = spec.bassSwapFrac,
            // Cuadre de fase en vivo también en estilos sincronizados cuando beatAligned está activo.
            phaseLock = spec.style == DjBridgeStyle.BeatMatchLongMix ||
                spec.style == DjBridgeStyle.VocalCarryover ||
                spec.style == DjBridgeStyle.ClubMashup ||
                (spec.beatAligned == true && (spec.style == DjBridgeStyle.FilterEcho || spec.style == DjBridgeStyle.SmartFade || spec.style == DjBridgeStyle.OutroLoopMix || spec.style == DjBridgeStyle.DropSwap)),
            outgoingAudio = outgoingAudio,
            incomingAudio = incomingAudio,
            outgoingFadeStartMs = spec.cueOutStartMs,
            incomingStartMs = spec.entryInMs,
            incomingGainMatch = spec.incomingGainMatch,
            useBassSwap = spec.style != DjBridgeStyle.EnergyDropCut && spec.style != DjBridgeStyle.LyricLoopCut && spec.style != DjBridgeStyle.BrakeCut && spec.style != DjBridgeStyle.DropSwap,
            useHighPassSweep = spec.style == DjBridgeStyle.FilterEcho || spec.style == DjBridgeStyle.EnergyDropCut || spec.style == DjBridgeStyle.OutroLoopMix || spec.style == DjBridgeStyle.WashOutFade || spec.style == DjBridgeStyle.DropSwap,
            highPassStartHz = spec.cutoffStartHz,
            highPassEndHz = spec.cutoffEndHz,
            echoOutWet = if ((spec.style == DjBridgeStyle.FilterEcho || spec.style == DjBridgeStyle.WashOutFade) && spec.echoDelayMs > 1.0) 0.28f else 0f,
            echoDelayMs = spec.echoDelayMs.roundToLong(),
            echoFeedback = 0.35f,
            bpmDiffPercent = bpmRel,
            reason = spec.reason,
            loopStartMs = spec.lyricLoop?.outLoopStartMs ?: -1L,
            loopBeats = spec.lyricLoop?.repeats ?: 0,
            loopBeatMs = spec.lyricLoop?.beatMs ?: 0.0,
            bridgeSpec = spec.takeIf { it.transitionDurationMs > 0L },
        )
    }

    /** Dónde canta una canción (ms), sacado de su letra. */
    private class Voice(private val spans: List<LongRange>) {
        fun at(t: Long): Boolean = spans.any { t in it }
        fun overlapMs(from: Long, to: Long): Long = spans.sumOf { r -> (minOf(r.last, to) - maxOf(r.first, from)).coerceAtLeast(0L) }

        companion object {
            /** null si no se sabe nada de la voz. */
            fun of(sections: List<SongSection>, untilMs: Long? = null, fromMs: Long? = null): Voice? = when {
                sections.isNotEmpty() -> Voice(sections.map { it.startMs..it.endMs })
                untilMs != null -> Voice(listOf(0L..untilMs))
                fromMs != null -> Voice(listOf(fromMs..Long.MAX_VALUE / 4))
                else -> null
            }
        }
    }

    /** Lo que se busca que dure cada estilo (ms) cuando decide el DJ. */
    private fun targetMs(style: DjTransitionStyle): Long = when (style) {
        DjTransitionStyle.BeatMatchLongMix -> 12_000L
        else -> 8_000L
    }

    /** Duraciones posibles: en beats de la mezcla (16 o 32 cuadrando; 8 o 16 con bucle y roll) o en segundos sin pulso. */
    private fun durationsMs(style: DjTransitionStyle, mixBeatMs: Double?, cap: Long): List<Long> {
        fun beats(options: List<Int>, lo: Long, hi: Long): List<Long> {
            val b = mixBeatMs ?: return emptyList()
            val all = options.map { (it * b).roundToLong() }
            return all.filter { it in lo..hi }.ifEmpty { listOf(all.first().coerceIn(lo, hi)) }
        }
        val list = when (style) {
            DjTransitionStyle.BeatMatchLongMix -> beats(listOf(16, 32), 7_000L, 24_000L)
            DjTransitionStyle.LoopRollOut -> beats(listOf(8, 16), 4_500L, 13_000L)
            else -> emptyList()
        }.ifEmpty { listOf(6_000L, 8_000L, 10_000L) }
        return list.map { it.coerceAtMost(cap.coerceAtLeast(MIN_AUTO_FADE_MS)) }.distinct()
    }

    /**
     * Elige dónde empieza la mezcla en la saliente y cuánto dura: compases cerca del final (o del final del trozo en DJ
     * rápido) y duraciones en beats. Se puntúa:
     * - dos voces a la vez mientras las dos se oyen (salvo al final, cuando la que se va ya está casi apagada): lo peor;
     * - un bucle que repite un trozo cantado, o cortar a la saliente a mitad de una frase;
     * - salir encima de mucha energía o justo cuando empieza a subir (un estribillo) en vez de cuando acaba una parte;
     * - alejarse del final natural (o del punto que eligió el trozo) y de la duración que pide el estilo.
     */
    private fun chooseWindow(
        style: DjTransitionStyle,
        outAudio: AudioMetrics?,
        inAudio: AudioMetrics?,
        outDurMs: Long,
        outAdhd: AdhdSegment?,
        incomingStartMs: Long,
        outVoice: Voice?,
        inVoice: Voice?,
        outSpeed: Double,
    ): Pair<Long, Long> {
        val reliable = outAudio?.beatReliable == true
        val outBeat = outAudio?.beatPeriodMs?.takeIf { reliable }
        // Un beat de la mezcla en tiempo real: con los beats cuadrados manda el tempo de la entrante.
        val mixBeat = when (style) {
            DjTransitionStyle.BeatMatchLongMix -> inAudio?.beatPeriodMs ?: outBeat
            DjTransitionStyle.LoopRollOut -> outBeat
            else -> null
        }
        val cap = if (outAdhd != null) outAdhd.clipDurationMs / 3L else outDurMs / 3L
        val durations = durationsMs(style, mixBeat, cap)
        val target = targetMs(style)
        val swapAt = when (style) {
            DjTransitionStyle.BeatMatchLongMix -> 0.5f
            DjTransitionStyle.LoopRollOut -> 0.7f
            else -> 0.55f
        }
        // Fin natural: el del trozo (DJ rápido) o antes del silencio final.
        val naturalEnd = when {
            outAdhd != null -> outAdhd.endMs
            outAudio != null && outAudio.outroStartMs > target * 2L -> minOf(outDurMs, outAudio.outroStartMs)
            else -> outDurMs
        }
        val hardEnd = if (outAdhd != null) {
            minOf(outDurMs, outAudio?.outroStartMs?.takeIf { it > outAdhd.endMs } ?: outDurMs)
        } else naturalEnd

        var bestT = (naturalEnd - target).coerceAtLeast(0L)
        var bestD = durations.minBy { abs(it - target) }
        var bestCost = Double.POSITIVE_INFINITY
        for (d in durations) {
            val songSpan = (d * outSpeed).roundToLong()
            val latest = (hardEnd - songSpan - LOOP_END_MARGIN_MS).coerceAtLeast(0L)
            val natural = (naturalEnd - songSpan).coerceIn(0L, latest).let { n ->
                // Con pulso, en el último tiempo fuerte que cabe.
                if (outBeat != null && outAudio != null) {
                    val bar = (outBeat * 4.0).roundToLong()
                    val snapped = outAudio.snapBeatMs(n, (n - bar).coerceAtLeast(0L), n, preferDownbeat = true)
                    (outAudio.nearestBeatMs(snapped)?.roundToLong() ?: snapped).coerceAtMost(n)
                } else n
            }
            val (lo, hi) = if (outAdhd != null) {
                val anchor = (outAdhd.endMs - songSpan).coerceAtLeast(0L)
                maxOf(outAdhd.startMs + AdhdPlanner.MIN_CLIP_MS - d, anchor - ADHD_REACH_MS).coerceAtMost(latest) to
                    minOf(latest, anchor + ADHD_REACH_MS)
            } else {
                maxOf(naturalEnd / 2L, naturalEnd - FULL_REACH_MS).coerceAtMost(latest) to latest
            }
            val candidates = ArrayList<Long>()
            if (outBeat != null && outAudio != null) {
                val bar = outBeat * 4.0
                var t = outAudio.snapBeatMs(lo, lo, (lo + bar).roundToLong(), preferDownbeat = true).toDouble()
                while (t <= hi) {
                    candidates += (outAudio.nearestBeatMs(t.roundToLong()) ?: t).roundToLong()
                    t += bar
                }
            } else {
                var t = lo
                while (t <= hi) {
                    candidates += t
                    t += 500L
                }
            }
            candidates += natural
            val loopLen = outBeat?.let { if (it * 4.0 < 1_500.0) it * 8.0 else it * 4.0 }?.roundToLong()
            val looped = loopLen != null && style != DjTransitionStyle.EchoOutFilterSweep && d >= MIN_LOOP_FADE_MS
            val inStart = if (style == DjTransitionStyle.LoopRollOut) {
                (incomingStartMs - (d * LOOP_ROLL_IN_AT).toLong()).coerceAtLeast(0L)
            } else incomingStartMs
            for (t in candidates.distinct()) {
                if (t < 0L || t + songSpan > outDurMs) continue
                var cost = 0.0
                val loopSings = looped && outVoice != null && outVoice.overlapMs(t, t + loopLen!!) > LOOP_VOICE_MS
                // Voces: lo que se oye de cada una a cada paso de la mezcla.
                if (outVoice != null && inVoice != null) {
                    var clash = 0.0
                    var p = 0f
                    while (p <= CLASH_UNTIL) {
                        val gOut = DjGains.outgoing(style, p, swapAt, echo = false)
                        val gIn = DjGains.incoming(style, p, swapAt)
                        if (gOut >= AUDIBLE && gIn >= AUDIBLE) {
                            val songAt = (p * d * outSpeed).toLong()
                            val outSings = if (looped && songAt >= loopLen!!) loopSings else outVoice.at(t + songAt)
                            if (outSings && inVoice.at(inStart + (p * d).toLong())) clash += CLASH_STEP * d
                        }
                        p += CLASH_STEP
                    }
                    cost += clash / 1000.0 * CLASH_COST
                }
                if (outVoice != null) {
                    if (loopSings) cost += LOOP_VOICE_COST
                    if (outVoice.at(t)) cost += MID_PHRASE_COST
                }
                // Energía: salir de una parte tranquila o justo cuando acaba una fuerte; no cuando empieza a subir.
                if (outAudio != null && outAudio.energyCurve.isNotEmpty()) {
                    outAudio.windowEnergyStats(t, t + songSpan)?.let { (avg, max) ->
                        cost += avg / 20.0
                        if (max >= 80 && avg >= 62.0) cost += 1.5
                    }
                    val before = outAudio.windowEnergyStats((t - 8_000L).coerceAtLeast(0L), t)?.first
                    val after = outAudio.windowEnergyStats(t, t + 6_000L)?.first
                    if (before != null && after != null) cost -= ((before - after) / 12.0).coerceIn(-2.0, 2.0)
                }
                // Cerca del final natural (o de donde acaba el trozo) y de la duración del estilo.
                val anchor = if (outAdhd != null) (outAdhd.endMs - songSpan) else natural
                cost += abs(anchor - t) / 1000.0 * (if (outAdhd != null) 0.12 else 0.08)
                cost += abs(d - target) / 1000.0 * 0.25
                if (cost < bestCost) {
                    bestCost = cost
                    bestT = t
                    bestD = d
                }
            }
        }
        return bestT to bestD
    }
}
