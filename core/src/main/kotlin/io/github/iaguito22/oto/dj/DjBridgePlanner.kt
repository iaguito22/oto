package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Motor planificador de transiciones Oro/Oto DJ v2.
 *
 * Reglas de intervalos:
 * - **DJ Normal (`DjMode.Normal`)**: busca puntos óptimos estrictamente en los **últimos 30 s de la canción A**
 *   y los **primeros 30 s de la canción B**.
 * - **DJ rápido (`DjMode.Adhd`)**: recorta segmentos ~65–110 s alineados a frases/drops/valles evitando cortar voces o solos.
 * - **Listas normales (`isDjSession = false`)**: respeta el principio de B (`incomingFromStart`, saltando solo silencio)
 *   y mezcla dentro de los últimos 30 s de A con estilos seguros (`BeatMatchLongMix`, `FilterEcho`, `SmartFade`).
 */
object DjBridgePlanner {
    // Tramos secos de A antes y de B después: el relevo entre reproductores se cuadra en ellos con pulsos de velocidad.
    // Cada ronda cuesta pulso + búfer + 200 ms: con auriculares BT de ~1 s de búfer, ~1,6 s. Medido el 17/11 en el
    // Nothing: con 5,0/5,2 s solo cabía una ronda y el relevo se hacía con el resto (13–15 ms, golpe doble audible).
    // 2 s más a cada lado dejan sitio a una segunda ronda.
    private val WORD_SPLIT_REGEX = Regex("[^\\p{L}0-9]+")

    private fun extractRemixHookWords(lines: List<io.github.iaguito22.oto.lyrics.Line>): Set<String> {
        val out = HashSet<String>(64)
        for (line in lines) {
            for (tok in line.text.lowercase().split(WORD_SPLIT_REGEX)) {
                if (tok.length >= 4) out.add(tok)
            }
        }
        return out
    }

    const val PRE_ROLL_MS = 7_000L

    /** Solo para las sondas (`MixQualityProbeTest`): por qué salió cada plan. */
    @Volatile internal var trace: ((String) -> Unit)? = null
    const val POST_ROLL_MS = 7_200L
    const val NORMAL_WINDOW_MS = 30_000L

    /** DJ normal: la mezcla puede empezar hasta aquí antes del final de A y B entrar hasta aquí desde su principio. */
    const val NORMAL_OUT_WINDOW_MS = 52_000L
    const val NORMAL_IN_WINDOW_MS = 45_000L

    /** DJ ADHD: margen flexible de entrada en B para cuadrar compás/drop sin volver a intros lentas. */
    const val ADHD_IN_EARLY_MS = 1_500L
    const val ADHD_IN_LATE_MS = 5_500L
    /** DJ ADHD: hasta dónde se busca una entrada sin voz si la ventana normal canta toda. */
    const val ADHD_IN_QUIET_EARLY_MS = 8_000L
    const val ADHD_IN_QUIET_LATE_MS = 10_000L
    /** DJ ADHD: lo que debería quedar de B tras una entrada de respaldo fuera de su ventana. */
    const val ADHD_MIN_B_LEFT_MS = 28_000L
    /** DJ ADHD: cuánto puede pasarse la mezcla del final previsto del trozo (para aterrizar en frase o drop). */
    const val ADHD_OUT_LATE_MS = 8_000L
    private const val ADHD_FALLBACK_OUT_LATE_MS = 28_000L
    /** DJ ADHD: lo que tiene que haber sonado un trozo para poder salir antes de un estribillo que llena su salida. */
    const val ADHD_EARLY_EXIT_MIN_LISTEN_MS = 30_000L
    const val CLUB_OUT_WINDOW_MS = 65_000L
    /** DJ Club largo: hasta dónde antes del final de A puede empezar (el cruce dura ~1 min). */
    const val CLUB_LONG_OUT_WINDOW_MS = 100_000L
    /** DJ Club largo: duración máxima (ver [clubLongMs]). */
    const val CLUB_LONG_MAX_MS = 64_000.0
    /** DJ Club largo: ventaja sobre el mashup corto de la misma salida y entrada (el prototipo que oyó Iago). */
    private const val CLUB_LONG_BONUS = 3.0
    /**
     * Lo que suena de A, como poco, antes de mezclar (menos en el DJ ADHD, que va por trozos). Con la mitad, el Club largo
     * salía de media al 64 % y a veces al 53 %: «todas las transiciones me están saliendo justo a la mitad» (Iago, #8).
     */
    internal const val MIN_OUT_SHARE = 0.60
    internal const val CLUB_LONG_MIN_OUT_SHARE = 0.62
    /**
     * Mashup con un drop de A dentro ([aDropSwapFrac]): pulsos que quedan tras el cambio de graves para la entrada de B por
     * capas (4 compases, hasta que se va la música de A) y uno más para que entre la voz de B.
     */
    private const val LATE_SWAP_ROOM_BEATS = 20.0

    /** Voz media (del audio) por encima de la cual una sin letra «canta» al decidir cuánto dura un cuadre sin stems. */
    private const val BLIND_VOICE_SHARE = 0.25

    /** Lo más largo de «Voz sobre beat» en Club cuando A acaba su frase encima (como el mashup). */
    private const val CLUB_CARRY_MAX_MS = 28_000L

    /** Hasta dónde llega el relevo de voces con la voz de B (`latestP` del render): «Voz sobre beat» y mashup. */
    private const val CARRY_B_LATEST = 0.34
    private const val MASH_B_LATEST = 0.14

    /** Pausa de A en la que cabe pasarle la voz a B. */
    private const val HANDOFF_GAP_MS = 500L

    /** Voz media del audio en los compases de [bars] que caen entre [from] y [to] (0 sin compases). */
    private fun vocalShare(bars: List<BarFeature>, from: Long, to: Long): Double {
        val inWin = bars.filter { it.endMs > from && it.startMs < to }
        return if (inWin.isEmpty()) 0.0 else inWin.sumOf { it.effectiveVocal } / inWin.size
    }

    /** Mashup con tonos que chocan ([keyClashMash]): pasos de la rueda Camelot y confianza mínima de las dos tonalidades. */
    private const val KEY_CLASH_STEPS = 4
    private const val KEY_CLASH_MIN_CONF = 0.35
    /** DJ Club largo: el corto dura como mucho 28 s y el largo ~1 min (al menos 45 s a cualquier tempo). */
    const val CLUB_LONG_MIN_MS = 36_000L
    const val CLUB_IN_WINDOW_MS = 50_000L

    /**
     * Margen antes de un estribillo con el que entra B cuando empieza por él (listas): cubre la corrección de fase del
     * render (±0,4 beat, ver [ChorusSafety.allows]) sin que la entrada acabe dentro.
     */
    const val INCOMING_CHORUS_LEAD_MS = 450L

    /** Respaldo: fundido corto mínimo cuando tras el último estribillo de A no caben los 6 s habituales. */
    const val MIN_FALLBACK_FADE_MS = 3_000L
    private const val OUTRO_TAIL_MS = 1_250L
    private const val OUTRO_DRY_A_MS = 650L

    /**
     * «Enlace al final»: B empieza esto antes del primer sonido que marca el análisis, que llega tarde si B empieza con un
     * fundido (WACHA sube 3 s desde el silencio y su primera palabra está a −36 dB). El puente recorta el silencio que sobre.
     */
    private const val OUTRO_B_LEAD_MS = 1_500L
    private const val MAX_OUTRO_SILENCE_OVERLAP_MS = 3_000L

    private enum class MixPersonality {
        HybridElegant,
        AdhdDynamic,
        ClubSession,
    }

    private data class CandidatePair(
        val style: DjBridgeStyle,
        val cueOutStartMs: Long,
        val cueOutEndMs: Long,
        val entryInMs: Long,
        val transitionDurMs: Long,
        val pickupMs: Long,
        val silenceMs: Long,
        val tempoRatio: Double,
        val echoDelayMs: Double,
        val score: Double,
        val lyricLoop: LyricLoopPlanSpec? = null,
        val reason: String,
        /** `FilterEcho`, `SmartFade`, `DropSwap`, `OutroLoopMix`: B entra a tempo y en fase. */
        val beatAligned: Boolean = false,
        /** Límite de estiramiento (%) que se aplicó a esta pareja (cuadre o eco alineado), para el registro. */
        val stretchLimit: Double? = null,
        /** Instante de A que debe caer en frase (por defecto el arranque de la mezcla; en el corte al drop, el drop). */
        val phraseOutMs: Long? = null,
        /** En el cubo relajado: A canta mientras se va o B entra cantando (ver `fault`). */
        val cutsVoice: Boolean = false,
        /** En el cubo relajado: A canta mientras se va (lo que más se nota). */
        val cutsVoiceA: Boolean = false,
        /** Velocidad aplicada sobre la pista saliente A en tempo dual (1.0 = sin estirar A). */
        val outgoingTempoRatio: Double = 1.0,
        /** Celda de bucle en A (ms del audio original) para [DjBridgeStyle.OutroLoopMix]. */
        val loopCellStartMs: Long = -1L,
        val loopCellMs: Long = 0L,
        /** Duración del frenazo de vinilo para [DjBridgeStyle.BrakeCut]. */
        val brakeDurationMs: Long = 0L,
        /** Bajada de A antes del corte con eco (0 = la de siempre, ~0,75 pulsos): ver [DjBridgeSpec.exitFadeMs]. */
        val exitFadeMs: Long = 0L,
        /** Fin de la última palabra de A antes del corte con eco (−1 si no se sabe): ver [DjBridgeSpec.lastWordAMs]. */
        val lastWordAMs: Long = -1L,
        /** Rol de stems IA en [DjBridgeStyle.VocalCarryover] / [DjBridgeStyle.ClubMashup] / [DjBridgeStyle.OutroLoopMix]. */
        val stemRole: StemTransitionRole = StemTransitionRole.None,
        /** Punto de intercambio de graves (0..1) dentro del cruce. */
        val bassSwapFrac: Float = 0.50f,
        /** Permite solapar el estribillo final del outro de A (p. ej. mashup IA o rescate de beatmatch en DJ Normal/Club). */
        val allowOutroChorusOverlap: Boolean = false,
        /** DJ Club largo (~1 min, ver `longClubFromMs`). */
        val longMash: Boolean = false,
        /** Mashup de Club alargado hasta la subida de B ([bRiseIn]): solo cuenta si gana un mashup corto. */
        val riseMash: Boolean = false,
        /** Drop de A entero y B de golpe ([DjBridgeSpec.dropCut]). */
        val dropCut: Boolean = false,
        /** Cuánto pegan las notas de A y B en este sitio ([siteHarmony]); solo con la voz de A sobre la base de B. */
        val site: Double? = null,
    )

    fun plan(
        outgoingDurationMs: Long,
        incomingDurationMs: Long,
        configuredFadeMs: Long,
        outgoingAudio: AudioMetrics? = null,
        incomingAudio: AudioMetrics? = null,
        outgoingLyrics: Lyrics.Synced? = null,
        incomingLyrics: Lyrics.Synced? = null,
        outgoingVocals: List<SongSection> = emptyList(),
        incomingVocals: List<SongSection> = emptyList(),
        outgoingAdhd: AdhdSegment? = null,
        incomingAdhd: AdhdSegment? = null,
        tandaChanged: Boolean = false,
        djMode: DjMode = DjMode.Normal,
        isDjSession: Boolean = true,
        autoLength: Boolean = true,
        recentStyles: List<DjBridgeStyle> = emptyList(),
        incomingFromStart: Boolean = !isDjSession,
        stemsAvailable: Boolean = false,
        /**
         * DJ Club largo (~1 min; Iago, 12/12: «para DJ Club es lo que busco»): desde qué punto de A puede empezar un
         * mashup así. Lo da el PC según lo que tarden sus stems; `Long.MAX_VALUE` (por defecto, y en Android) lo apaga.
         */
        longClubFromMs: Long = Long.MAX_VALUE,
        /** Listas y radio: sitio que tienen las mezclas con la voz separada (ver `DjTransitionPlanner`). */
        voiceRoom: VoiceRoom = VoiceRoom(),
    ): DjBridgeSpec {
        val durA = max(1_000L, outgoingDurationMs)
        val durB = max(1_000L, incomingDurationMs.takeIf { it > 0L } ?: incomingAudio?.durationMs ?: 180_000L)
        val personality = when (djMode) {
            DjMode.Adhd -> MixPersonality.AdhdDynamic
            DjMode.Club -> MixPersonality.ClubSession
            DjMode.Normal -> MixPersonality.HybridElegant
        }
        // Con el análisis a medias, su «último sonido» es solo donde acaba lo analizado (medido: 56 s de 185): ahí no se
        // acaba la canción. Solo vale si cubre la canción entera (o es anterior a lo analizado: silencio de verdad).
        val outLastSound = outgoingAudio?.lastSoundMs?.takeIf {
            it > 4_000L && it <= durA &&
                (outgoingAudio.coversWholeSong || outgoingAudio.analyzedMs <= 0L || it < outgoingAudio.analyzedMs - 3_000L)
        } ?: durA
        val inFirstSound = incomingAudio?.firstSoundMs?.coerceIn(0L, min(8_000L, durB / 3))
            ?: incomingAudio?.introEndMs?.coerceIn(0L, min(4_500L, durB / 4))
            ?: 0L

        // Use the lyrics even when callers have not cached the derived sections yet.
        val sectionsA = if (outgoingVocals.isNotEmpty()) outgoingVocals else outgoingLyrics?.let { SongSections.of(it.lines) }.orEmpty()
        val sectionsB = if (incomingVocals.isNotEmpty()) incomingVocals else incomingLyrics?.let { SongSections.of(it.lines) }.orEmpty()
        val structureA = SongStructure.analyze(outgoingAudio, sectionsA)
        val structureB = SongStructure.analyze(incomingAudio, sectionsB)
        fun protectsChorus(start: Long, end: Long, entry: Long): Boolean =
            !SongSections.overlapsChorus(start, end, sectionsA) &&
                sectionsB.none { it.isChorus && entry > it.startMs && entry < it.endMs }
        // Dónde canta cada una: también en playlists con Mezcla Inteligente activa (!incomingFromStart).
        val voiceA = if (isDjSession || !incomingFromStart) Voice.of(outgoingLyrics, sectionsA) else null
        val voiceB = if (isDjSession || !incomingFromStart) Voice.of(incomingLyrics, sectionsB) else null

        val barsA = effectiveBars(outgoingAudio, durA)
        val barsB = effectiveBars(incomingAudio, durB)
        val legacyKickA = DjTempoMatch.usesLegacyKickFallback(outgoingAudio)
        val legacyKickB = DjTempoMatch.usesLegacyKickFallback(incomingAudio)
        fun kickAOf(from: Long, to: Long): Double = DjTempoMatch.kickOnBeat(barsA, from, to, legacyKickA)
        fun kickBOf(from: Long, to: Long): Double = DjTempoMatch.kickOnBeat(barsB, from, to, legacyKickB)
        /**
         * Golpe para cuadrar: en los dos lados o, con la rejilla de la IA en las dos (pulsos y «1» sin depender del bombo),
         * en uno solo si el otro es un tramo sin golpe ([BEATLESS_KICK]): la intro cantada y filtrada de CONTRABANDO «es
         * buena zona para transición, está solo la letra con un filtro, muy bueno para superponer sobre otra cosa» (Iago,
         * ronda 6, 11/12); igual una cola de A sin batería sobre el golpe de B. Un tramo con golpe a ratos sigue sin valer.
         */
        val neuralBoth = outgoingAudio?.neuralGrid == true && incomingAudio?.neuralGrid == true
        fun kicksFit(kickA: Double, kickB: Double): Boolean {
            val min = DjTempoMatch.MIN_KICK_ON_BEAT
            return (kickA >= min && kickB >= min) ||
                (neuralBoth && ((kickA >= min && kickB <= BEATLESS_KICK) || (kickB >= min && kickA <= BEATLESS_KICK)))
        }

        val lufsA = outgoingAudio?.integratedLufs ?: outgoingAudio?.rmsDb ?: -14.0
        val lufsB = incomingAudio?.integratedLufs ?: incomingAudio?.rmsDb ?: -14.0
        val gainDiffDb = (lufsA - lufsB).coerceIn(-6.0, 6.0)
        val gainMatch = DjDsp.dbToLin(gainDiffDb * 0.85).toFloat().coerceIn(0.65f, 1.50f)

        val harmonic = DjHarmonic.harmonicCompatibility(outgoingAudio, incomingAudio)

        // Ventanas exactas según modo y libertad de entrada.
        val outMinMs: Long
        val outMaxMs: Long
        val inMinMs: Long
        val inMaxMs: Long

        when {
            incomingFromStart -> {
                // Smart Mix apagado (o llamada explícita desde 0:00): últimos 30s de A y arranque real de B.
                outMinMs = max(0L, outLastSound - NORMAL_WINDOW_MS)
                outMaxMs = max(outMinMs + 2_000L, outLastSound)
                inMinMs = sectionsB.filter { it.isChorus && inFirstSound > it.startMs && inFirstSound < it.endMs }
                    .minOfOrNull { (it.startMs - INCOMING_CHORUS_LEAD_MS).coerceAtLeast(0L) } ?: inFirstSound
                inMaxMs = min(durB - 6_000L, inFirstSound + 4_000L).coerceAtLeast(inMinMs)
            }
            djMode == DjMode.Adhd && outgoingAdhd != null -> {
                val minClipSpan = min(AdhdPlanner.MIN_CLIP_MS - 4_000L, 24_000L)
                val targetOut = outgoingAdhd.fadeOutStartMs.coerceIn(0L, outLastSound)
                outMaxMs = min(outLastSound, outgoingAdhd.endMs + ADHD_OUT_LATE_MS).coerceAtLeast(2_000L)
                outMinMs = min(outgoingAdhd.fadeOutStartMs, max(outgoingAdhd.startMs + minClipSpan, targetOut - 8_000L))
                    .coerceIn(0L, (outMaxMs - 2_000L).coerceAtLeast(0L))
                val targetIn = incomingAdhd?.startMs ?: min(durB / 4, 24_000L)
                val narrowMin = max(inFirstSound, targetIn - ADHD_IN_EARLY_MS).coerceAtMost(durB - 25_000L).coerceAtLeast(inFirstSound)
                val narrowMax = min(durB - 20_000L, targetIn + ADHD_IN_LATE_MS).coerceAtLeast(narrowMin + 2_000L)
                val quietLo = max(inFirstSound, targetIn - ADHD_IN_QUIET_EARLY_MS)
                val quietHi = min(durB - 25_000L, targetIn + ADHD_IN_QUIET_LATE_MS)
                val quiet = voiceB?.takeIf { it.gapStarts(narrowMin, narrowMax, VOICE_GAP_B_MS, VOICE_END_GAP_MS).isEmpty() }?.let { v ->
                    (v.gapStarts(quietLo, quietHi, VOICE_GAP_B_MS, VOICE_END_GAP_MS).ifEmpty { null }
                        ?: v.startsIn(narrowMin, narrowMax).ifEmpty { v.startsIn(quietLo, quietHi) })
                        .minByOrNull { abs(it - targetIn) }
                }
                inMinMs = if (quiet != null) min(narrowMin, quiet) else narrowMin
                inMaxMs = if (quiet != null) max(narrowMax, quiet) else narrowMax
            }
            djMode == DjMode.Club -> {
                outMinMs = max(max(0L, outLastSound - CLUB_OUT_WINDOW_MS), (durA * MIN_OUT_SHARE).toLong())
                outMaxMs = max(outMinMs + 2_000L, outLastSound)
                inMinMs = min(inFirstSound, min(NORMAL_WINDOW_MS, durB / 2))
                inMaxMs = min(min(CLUB_IN_WINDOW_MS, durB / 3), durB - 6_000L).coerceAtLeast(inMinMs + 1_000L)
            }
            else -> {
                // DJ Normal y playlists/radio con Smart Mix activo: libertad para salir en zona musical de A y entrar
                // en frase/intro/buildup de B sin atascarse en intros largas ni en 0:00.
                outMinMs = max(max(0L, outLastSound - NORMAL_OUT_WINDOW_MS), (durA * MIN_OUT_SHARE).toLong())
                outMaxMs = max(outMinMs + 2_000L, outLastSound)
                inMinMs = min(inFirstSound, min(NORMAL_WINDOW_MS, durB / 2))
                inMaxMs = min(min(NORMAL_IN_WINDOW_MS, durB / 3), durB - 6_000L).coerceAtLeast(inMinMs + 1_000L)
            }
        }

        // DJ Club largo: compases de A antes de la ventana de Club, solo para mashups de ~1 min que empiecen donde los
        // stems ya estén (`longClubFromMs`). Sin pedirlo, la ventana es la de siempre.
        val longFromMs = max(longClubFromMs, (durA * CLUB_LONG_MIN_OUT_SHARE).toLong())
        val longOutMinMs = if (djMode == DjMode.Club && stemsAvailable && longFromMs < outMinMs) {
            max(max(0L, outLastSound - CLUB_LONG_OUT_WINDOW_MS), longFromMs)
        } else outMinMs

        // Tempo de la zona donde se mezcla, no el global: CONTRABANDO va a 108 casi entera y a 100 en el final, y con el
        // global las dos acababan a 97,6 y 105,4 BPM (escucha a ciegas del 11/12). Sin rejilla de la IA, comprobar la deriva de las marcas.
        val bpmA = mixZoneBpm(outgoingAudio, outMinMs, outMaxMs)
        val bpmB = mixZoneBpm(incomingAudio, inMinMs, inMaxMs)
        val beatReliable = isBeatMatchReady(outgoingAudio) && isBeatMatchReady(incomingAudio)
        val bpmRel = DjHarmonic.bpmRelation(bpmA, bpmB)
        val globalDualTempo = DjTempoMatch.planDualTempo(bpmA, bpmB, 0.5, 0.5)
        // Lo que habría que estirar en total para cuadrar (1 o 2 decks).
        val stretchPct = DjTempoMatch.stretchPct(bpmRel.ratioOutOverIn)

        // Lo que cuesta mezclar lejos del final de A o entrar tarde en B (por segundo, pasado un margen). En DJ normal
        // prioriza salir en los últimos ~28 s reales de A y preservar las intros icónicas (primeros ~16 s de B),
        // salvo cortes en drop que aterrizan en un drop posterior de B.
        val wideWindows = !incomingFromStart && djMode != DjMode.Adhd
        fun edgeCost(mixEndMs: Long, entryMs: Long, relaxEntryB: Boolean = false): Double {
            if (!wideWindows) return 0.0
            val remA = (outLastSound - mixEndMs).coerceAtLeast(0L) / 1000.0
            val costA = if (djMode == DjMode.Club) {
                0.015 * (remA - 16.0).coerceAtLeast(0.0)
            } else {
                0.018 * (remA - 12.0).coerceAtLeast(0.0) + 0.055 * (remA - 28.0).coerceAtLeast(0.0)
            }
            val lateB = (entryMs - inFirstSound).coerceAtLeast(0L) / 1000.0
            val costB = when {
                relaxEntryB -> 0.012 * (lateB - 14.0).coerceAtLeast(0.0)
                djMode == DjMode.Club -> 0.018 * (lateB - 12.0).coerceAtLeast(0.0)
                else -> 0.025 * (lateB - 10.0).coerceAtLeast(0.0) + 0.048 * (lateB - 16.0).coerceAtLeast(0.0)
            }
            return costA + costB
        }

        // Cruce estirado + vuelta + tramo seco final tienen que caber en B (si no, el puente se rellenaría con ceros y el
        // relevo WAV→B se quedaría sin tramo seco donde cuadrarse).
        fun fitsInB(entryMs: Long, crossMs: Long, ratio: Double, targetBpm: Double = bpmA): Boolean =
            entryMs + (crossMs * ratio).roundToLong() + DjTempoMatch.bridgeTailSourceMs(targetBpm, ratio) + POST_ROLL_MS + 1_500L <= durB

        fun entryInChorusB(ms: Long): Boolean = sectionsB.any { it.isChorus && ms > it.startMs && ms < it.endMs }
        /**
         * La entrada de B llevada a su beat, sin que el ajuste (hasta medio beat) la meta en un estribillo que la entrada
         * sin ajustar respetaba (antes esa pareja se descartaba entera): si pasa, al beat anterior o, si no, sin ajustar.
         */
        fun snapEntry(raw: Long): Long {
            // Primero el «1» de B (antes o después), con las mismas guardas; si ninguno vale, el pulso como siempre.
            val bar = snapToDownbeat(raw, incomingAudio, inMinMs, inMaxMs)
            // Un «1» que no cuadra con los de después ([countedDownbeat]): el pulso que sí lleva la cuenta.
            val counted = incomingAudio?.let { countedDownbeat(bar, it, inMinMs, inMaxMs) } ?: bar
            if (counted != bar && (!entryInChorusB(counted) || entryInChorusB(raw)) &&
                (counted <= raw || voiceB?.clipsVocalAttack(raw, counted) != true)
            ) return counted
            if (bar != raw && incomingAudio?.downbeats?.contains(bar) == true) {
                val barClips = voiceB != null && bar > raw && voiceB.clipsVocalAttack(raw, bar)
                if ((!entryInChorusB(bar) || entryInChorusB(raw)) && !barClips) return bar
                val barBack = snapToDownbeat(raw, incomingAudio, inMinMs, raw)
                if (barBack != raw && incomingAudio.downbeats.contains(barBack) && !entryInChorusB(barBack)) return barBack
            } else if (bar == raw && incomingAudio?.downbeats?.contains(raw) == true) {
                return raw
            }
            val snapped = snapToBeat(raw, incomingAudio, inMinMs, inMaxMs)
            val clipsStart = voiceB != null && snapped > raw && voiceB.clipsVocalAttack(raw, snapped)
            if ((!entryInChorusB(snapped) || entryInChorusB(raw)) && !clipsStart) return snapped
            val back = snapToBeat(raw, incomingAudio, inMinMs, raw)
            return if (!entryInChorusB(back)) back else raw
        }
        val beatMsA = if (bpmA > 20.0) 60_000.0 / bpmA else 500.0
        /**
         * Limitar el ajuste PCM al borde de la voz. Si la rejilla de B ya cae cerca de una posición permitida, una
         * entrada con estribillo desde el primer golpe también puede cuadrar sin saltarse su ataque.
         */
        fun phaseBoundsB(entry: Long): LongRange {
            val choruses = sectionsB.filter { it.isChorus }
            val first = choruses.filter { it.startMs >= entry }.minOfOrNull { it.startMs }
            val previous = choruses.filter { it.endMs <= entry }.maxOfOrNull { it.endMs }
            val minShift = maxOf(-420L, -entry, (previous ?: 0L) - entry)
            val maxShift = minOf(DjTempoMatch.MAX_PHASE_SHIFT_MS, first?.minus(entry) ?: Long.MAX_VALUE)
            return minShift..maxShift
        }
        fun phaseRoomB(entry: Long): Boolean {
            if (entryInChorusB(entry)) return false
            val room = if (bpmB > 20.0) min(DjTempoMatch.MAX_PHASE_SHIFT_MS, (57_600.0 / bpmB).roundToLong()) else DjTempoMatch.MAX_PHASE_SHIFT_MS
            val bounds = phaseBoundsB(entry)
            if (bounds.last >= room) return true
            val beat = incomingAudio?.nearestBeatMs(entry) ?: return false
            val period = incomingAudio.beatPeriodMs ?: return false
            val offset = beat - entry
            return listOf(offset, offset - period, offset + period).any {
                it >= bounds.first - 45.0 && it <= bounds.last + 45.0
            }
        }
        /**
         * Arranque de A que solo pisa la cola vocal ([SongSections.VOCAL_TAIL_MS]) de un estribillo ya acabado (o el final de
         * su última palabra, tras ajustarlo al beat): se retrasa a cuando la cola termina, en el beat siguiente si lo hay.
         * El DJ rápido sale «en el compás tras la última palabra», a 200–250 ms (`AdhdPlanner`), y la guarda pide 600 ms:
         * se descartaba su propia salida y quedaban respaldos o mezclas fuera de frase (29 y 49 de 85 el 18/11).
         * La cola sigue protegida entera; solo se deja de tirar la pareja.
         */
        fun pastChorusTail(start: Long, hi: Long): Long {
            val s = sectionsA.filter {
                it.isChorus && it.seamFreeMs == 0L &&
                    start >= it.endMs - (beatMsA * 0.6).roundToLong() && start < it.endMs + SongSections.VOCAL_TAIL_MS
            }.maxByOrNull { it.endMs } ?: return start
            val clear = s.endMs + SongSections.VOCAL_TAIL_MS
            if (clear > hi) return start
            return snapToDownbeat(clear, outgoingAudio, clear, hi)
        }

        // DJ rápido: los límites de frase de cada trozo (ver [AdhdSegment.phrasePointsMs]) son candidatos siempre (no
        // solo los compases más tranquilos), para que haya mezclas que empiecen y entren en frase.
        val adhd = isDjSession && djMode == DjMode.Adhd
        // La salida y la entrada que eligió el propio trozo también valen (con o sin compases medidos).
        val phraseA = if (adhd && outgoingAdhd != null && outgoingAdhd.phrasePointsMs.isNotEmpty()) {
            (outgoingAdhd.phrasePointsMs + outgoingAdhd.fadeOutStartMs).distinct().sorted()
        } else emptyList()
        val phraseB = if (adhd && incomingAdhd != null && incomingAdhd.phrasePointsMs.isNotEmpty()) {
            (incomingAdhd.phrasePointsMs + incomingAdhd.startMs).distinct().sorted()
        } else emptyList()
        val beatTolA = phraseTolerance(bpmA)
        val beatTolB = phraseTolerance(bpmB)
        // Además de los compases más tranquilos (máx. 10), justo al acabar cada bloque cantado de A, pasada su cola: son las
        // salidas sin voz por definición y la poda por compases podía dejarlas fuera (sobre todo con estribillos largos).
        val sectionExitsA = sectionsA.map { it.endMs + SongSections.VOCAL_TAIL_MS }
            .filter { it in outMinMs..(outMaxMs - 2_000L) }
        val voiceExitsA = voiceA?.gapStarts(outMinMs, outMaxMs - 2_000L, VOICE_GAP_A_MS, VOICE_END_GAP_MS).orEmpty().takeLast(12)
        val structExitsA = structureA.sections
            .filter { it.kind == StructuralKind.Breakdown || it.kind == StructuralKind.Outro }
            .map { it.startMs }
            .filter { it in outMinMs..(outMaxMs - 2_000L) }
        val loopBarsA = structureA.loopableBars.filter { it.startMs in outMinMs..(outMaxMs - 2_000L) }.takeLast(4)
        val candidatesA = (selectOutCandidateBars(barsA, outMinMs, outMaxMs, durA) +
            phraseA.filter { it in outMinMs..(outMaxMs - 2_000L) }.map { barAt(barsA, it) } +
            sectionExitsA.map { barAt(barsA, it) } +
            voiceExitsA.map { barAt(barsA, it) } +
            structExitsA.map { barAt(barsA, it) } +
            loopBarsA).distinctBy { it.startMs }
        // Salidas que solo sirven para el Club largo (las de siempre no cambian): ver `consider`.
        val normalStartsA = candidatesA.mapTo(HashSet()) { it.startMs }
        val longOnlyA = if (longOutMinMs < outMinMs) {
            (selectOutCandidateBars(barsA, longOutMinMs, outMinMs, durA) +
                phraseA.filter { it in longOutMinMs until outMinMs }.map { barAt(barsA, it) })
                .filter { it.startMs in longOutMinMs until outMinMs && it.startMs !in normalStartsA }
                .distinctBy { it.startMs }
        } else emptyList()
        val chorusExitsB = if (incomingFromStart) emptyList() else sectionsB
            .map { it.endMs + SongSections.VOCAL_TAIL_MS }.filter { it in inMinMs..inMaxMs }
        val voiceEntriesB = voiceB?.let { v -> v.gapStarts(inMinMs, inMaxMs, VOICE_GAP_B_MS, VOICE_END_GAP_MS).ifEmpty { v.startsIn(inMinMs, inMaxMs) } }.orEmpty().take(8)
        val structEntriesB = if (incomingFromStart) emptyList() else (
            structureB.buildupDrops.map { it.buildupStartMs } +
                structureB.buildupDrops.map { it.dropStartMs } +
                structureB.sections.filter { it.kind == StructuralKind.Intro || it.kind == StructuralKind.Buildup }.map { it.startMs }
            ).filter { it in inMinMs..inMaxMs }
        val candidatesB = (selectInCandidateBars(barsB, inMinMs, inMaxMs, durB, incomingFromStart) +
            phraseB.filter { it in inMinMs..inMaxMs }.map { barAt(barsB, it) } +
            chorusExitsB.map { barAt(barsB, it) } +
            voiceEntriesB.map { barAt(barsB, it) } +
            structEntriesB.map { barAt(barsB, it) }).distinctBy { it.startMs }
        val zoneTimbreShock = hasTimbreShock(representativeBar(candidatesA), representativeBar(candidatesB))

        // 1. Evaluar `LyricLoopCut` (prioridad alta si ambas letras reales coinciden con intensidades compatibles).
        var lyricCandidate: CandidatePair? = null
        if (recentStyles.lastOrNull() != DjBridgeStyle.LyricLoopCut && outgoingLyrics != null && incomingLyrics != null) {
            val match = DjLyricMatcher.findSharedLoopMatch(
                outLyrics = outgoingLyrics,
                inLyrics = incomingLyrics,
                outMinMs = outMinMs + 1_000L,
                outMaxMs = max(outMinMs + 1_500L, outMaxMs - 1_200L),
                inMinMs = inMinMs,
                // En DJ rápido la ventana de B es estrecha; para una frase compartida se acepta entrar algo más tarde (el
                // trozo de B se recoloca desde donde entra y dura lo mínimo igual).
                inMaxMs = if (incomingFromStart) min(inMaxMs, inMinMs + 1_500L) else
                    max(inMinMs + 1_000L, inMaxMs - 1_500L + (if (djMode == DjMode.Adhd) 18_000L else 6_000L)),
                bpmA = if (bpmA > 20.0) bpmA else 110.0,
                requireOpeningPhrase = incomingFromStart,
            )
            val loopSpec = if (!incomingFromStart) match else match?.copy(inEntryMs = inMinMs)
            if (loopSpec != null && loopSpec.confidence >= 0.35) {
                val barA = nearestBar(barsA, loopSpec.outLoopEndMs)
                val barB = nearestBar(barsB, loopSpec.inEntryMs)
                val bothMeasured = outgoingAudio != null && incomingAudio != null
                val lufsDiffTotal = abs(lufsA - lufsB)
                val lufsDiffLocal = abs(barA.lufs - barB.lufs)
                val drumDiff = abs(barA.drumEnergy - barB.drumEnergy)

                // Guardia de intensidad, tempo y armonía solo cuando existen mediciones reales (sin penalizar si falta B).
                val acousticOk = !bothMeasured ||
                    (lufsDiffTotal <= 5.5 && lufsDiffLocal <= 5.0 && drumDiff <= 0.42 && !hasTimbreShock(barA, barB))
                // Estirar B para cuadrar la frase también es cambiar su velocidad: solo con bombo al pulso en las dos
                // (como pidió Iago) y hasta el límite con voz (6 %); si no, la frase entra a su velocidad.
                val loopKicks = kickAOf(loopSpec.outLoopStartMs, loopSpec.outLoopEndMs) >= DjTempoMatch.MIN_KICK_ON_BEAT &&
                    kickBOf(loopSpec.inEntryMs, max(loopSpec.inPhraseEndMs, loopSpec.inEntryMs + 2_000L)) >=
                    DjTempoMatch.MIN_KICK_ON_BEAT
                // El tope solo importa si se va a estirar: sin bombo la frase entra a 1× y el tempo no la descarta.
                val tempoOk = !beatReliable || !loopKicks || stretchPct <= DjTempoMatch.MAX_STRETCH_PCT
                val harmonyOk = !bothMeasured ||
                    outgoingAudio.camelot.isBlank() ||
                    incomingAudio.camelot.isBlank() ||
                    harmonic >= 0.42
                if (acousticOk && tempoOk && harmonyOk &&
                    protectsChorus(loopSpec.outLoopStartMs, loopSpec.outLoopEndMs, loopSpec.inEntryMs)) {
                    val beatAEst = if (bpmA > 20.0) 60_000.0 / bpmA else 545.0
                    val unitMs = if (loopSpec.doubleSpeedTail) {
                        // 1 compás (4 tiempos) a 1.0x sin chipmunk: 3×cell + 2×half (si cell~1t) o cell + tail + 2×half (si cell~2t).
                        if (loopSpec.loopDurationMs >= (beatAEst * 1.45).roundToLong()) {
                            loopSpec.loopDurationMs * 2L
                        } else {
                            loopSpec.loopDurationMs * 4L
                        }
                    } else {
                        loopSpec.loopDurationMs * loopSpec.repeats.coerceIn(3, 5).toLong()
                    }
                    val loopTransDur = (unitMs + 1_100L).coerceIn(2_400L, 9_500L)
                    // Solo se estira si además cabe en B la vuelta a 1× (si no, la frase entra a su velocidad).
                    val loopStretch = beatReliable && loopKicks && stretchPct <= DjTempoMatch.MAX_STRETCH_PCT &&
                        fitsInB(loopSpec.inEntryMs, loopTransDur, bpmRel.ratioOutOverIn)
                    lyricCandidate = CandidatePair(
                        style = DjBridgeStyle.LyricLoopCut,
                        cueOutStartMs = loopSpec.outLoopStartMs,
                        cueOutEndMs = loopSpec.outLoopEndMs,
                        entryInMs = loopSpec.inEntryMs,
                        transitionDurMs = loopTransDur,
                        pickupMs = 0L,
                        silenceMs = 0L,
                        tempoRatio = if (loopStretch) bpmRel.ratioOutOverIn else 1.0,
                        echoDelayMs = 360.0,
                        score = 12.0 + loopSpec.confidence * 3.0,
                        lyricLoop = loopSpec,
                        reason = "Bucle vocal compartido: «${loopSpec.phraseText}»",
                    )
                }
            }
        }
        lyricCandidate?.let { win ->
            val loop = win.lyricLoop!!
            val kA = kickAOf(loop.outLoopStartMs, loop.outLoopEndMs)
            val kB = kickBOf(loop.inEntryMs, max(loop.inPhraseEndMs, loop.inEntryMs + 2_000L))
            val note = "estira %.1f %%, bombo A %.2f B %.2f, bucle vocal %s".format(
                DjTempoMatch.stretchPct(win.tempoRatio), kA, kB,
                if (DjTempoMatch.isStretched(win.tempoRatio)) "estirado (lím %.0f %%)".format(DjTempoMatch.MAX_STRETCH_PCT) else "a 1×",
            )
            return buildSpec(win, durA, durB, bpmA, bpmB, harmonic, gainMatch, outgoingAudio, incomingAudio).copy(tempoNote = note)
        }

        // 2. Evaluar parejas `(barOut, barIn)` entre los estilos instrumentales/rítmicos.
        val refrainEnd = if (djMode == DjMode.Normal && isDjSession && !adhd && !incomingFromStart)
            fadingRefrainEnd(outgoingAudio, outgoingLyrics, durA) else null
        val avgLufsA = barsA.map { it.lufs }.average().let { if (it.isNaN()) lufsA else it }
        val avgLufsB = barsB.map { it.lufs }.average().let { if (it.isNaN()) lufsB else it }
        val avgDrumA = barsA.map { it.drumEnergy }.average().let { if (it.isNaN()) 0.4 else it }
        val avgDrumB = barsB.map { it.drumEnergy }.average().let { if (it.isNaN()) 0.4 else it }
        fun keepsPlayingB(entryMs: Long): Boolean = keepsPlaying(barsB, entryMs, avgLufsB, avgDrumB)

        var best: CandidatePair? = null
        // Por qué no salió el cuadre de beats (para `oto.mix`): mejor bombo visto y descartes por motivo.
        var bestKickA = 0.0
        var bestKickB = 0.0
        var rejKick = 0
        var rejHarm = 0
        var rejVoice = 0
        var rejFit = 0
        var rejTimbre = 0
        var limitSeen = DjTempoMatch.MAX_STRETCH_INSTRUMENTAL_PCT

        // DJ rápido: las mezclas que no empiezan en frase, cortan un bloque cantado de A o hacen entrar B a mitad de
        // verso solo valen si no hay ninguna otra (cubo «relajado», con castigo); nunca por encima de una limpia.
        var bestRelaxed: CandidatePair? = null
        // Rescate en DJ Normal/Club: si el estribillo final del outro de A tapa toda la ventana, preferimos un cuadre
        // de beats o mashup al final de A antes que rendirnos a «Enlace al final» (`OutroTail`).
        var bestOutroBeatFallback: CandidatePair? = null
        var rejPhrase = 0
        var rejVocal = 0
        // Descartes por estribillo, por lado (para atribuir un «sin mezcla» en `oto.mix`).
        var rejChorusA = 0
        var rejChorusB = 0
        val minVoiceFit = if (adhd) MIN_VOICE_FIT_ADHD_MS else MIN_VOICE_FIT_MS
        /**
         * (A canta mientras aún se oye, B canta antes de mandar) con una mezcla de [dur] que empieza en [start] de A y entra
         * en [entry] de B (a [ratio] de velocidad). Sin letra ni bloques de un lado, ese lado no cuenta.
         */
        /**
         * En un cuadre de beats, la voz de B suena encima de la base de A, a tempo y con armonía comprobada: solo choca si
         * A canta mientras aún se oye. Examen con las mezclas de Iago (11/12): Titanium → Where Have You Been se
         * encogía a 3,8 s porque B volvía a cantar a los 1,7 s; Iago la mezcló en 7,6 s con esa voz dentro. Sin letra
         * de A no se sabe si canta: se mantiene la regla de antes.
         */
        fun bSingsOverBaseOfA(style: DjBridgeStyle): Boolean = style == DjBridgeStyle.BeatMatchLongMix && voiceA != null
        fun voiceClash(start: Long, entry: Long, dur: Long, ratio: Double, style: DjBridgeStyle = DjBridgeStyle.SmartFade, stemRole: StemTransitionRole = StemTransitionRole.None): Pair<Boolean, Boolean> {
            val a = when (style) {
                DjBridgeStyle.OutroLoopMix, DjBridgeStyle.DropSwap, DjBridgeStyle.VocalCarryover, DjBridgeStyle.ClubMashup -> false
                else -> voiceA != null && voiceA.freeFrom(start) + VOICE_SLACK_MS < (dur * audibleShareA(style)).roundToLong()
            }
            val b = when (style) {
                DjBridgeStyle.DropSwap, DjBridgeStyle.BrakeCut -> DjLyricMatcher.isMidVocal(incomingLyrics, entry)
                DjBridgeStyle.VocalCarryover, DjBridgeStyle.ClubMashup -> false
                else -> !(bSingsOverBaseOfA(style) && !a) &&
                    voiceB != null && voiceB.freeFrom(entry) + VOICE_SLACK_MS < (dur * ratio * B_QUIET_SHARE).roundToLong() &&
                    !voiceB.startsAt(entry)
            }
            return a to b
        }
        /**
         * La mezcla de [dur] acortada lo justo para que quepa en los huecos sin voz de las dos (nunca por debajo de
         * [minDur]; si ni así cabe, [dur] y la pareja se va al cubo relajado). Antes cada estilo tenía su duración fija
         * (4,5–8,5 s) y un hueco de 3 s tras un estribillo acababa con la mezcla encima del verso siguiente.
         */
        fun voiceFit(
            start: Long, entry: Long, dur: Long, ratio: Double, minDur: Long = minVoiceFit,
            style: DjBridgeStyle = DjBridgeStyle.SmartFade,
        ): Long {
            val a = voiceA?.freeFrom(start)?.let { ((it + VOICE_SLACK_MS) / audibleShareA(style)).toLong() } ?: Long.MAX_VALUE
            val b = if (bSingsOverBaseOfA(style)) Long.MAX_VALUE
            else voiceB?.freeFrom(entry)?.let { ((it + VOICE_SLACK_MS) / (B_QUIET_SHARE * ratio)).toLong() } ?: Long.MAX_VALUE
            val fit = minOf(dur, a, b)
            return if (fit >= min(minDur, dur)) fit else dur
        }
        /**
         * 0 si la mezcla es limpia; si no, cuánto se castiga en el cubo relajado (que solo gana si no hay ninguna limpia).
         * En todos los modos del DJ (antes solo en el rápido; en el normal la voz solo restaba puntos y ganaban fundidos
         * encima de un verso): que A cante mientras aún se oye es lo que más se nota (escuchas del 24 y 25/11), luego que B
         * entre cantando, y en el DJ rápido, no caer en frase.
         */
        fun fault(cand: CandidatePair): Triple<Double, Boolean, Boolean> {
            if ((!isDjSession && incomingFromStart) || cand.style == DjBridgeStyle.LyricLoopCut) return Triple(0.0, false, false)
            val isCut = cand.style == DjBridgeStyle.EnergyDropCut || cand.style == DjBridgeStyle.DropSwap
            val suspenseWash = cand.style == DjBridgeStyle.WashOutFade && cand.silenceMs >= 250L
            val (singA, singB) = when {
                cand.style == DjBridgeStyle.EnergyDropCut -> false to false
                suspenseWash -> (voiceA != null && voiceA.freeFrom(cand.cueOutStartMs) + VOICE_SLACK_MS < cand.pickupMs) to
                    DjLyricMatcher.isMidVocal(incomingLyrics, cand.entryInMs)
                else -> voiceClash(cand.cueOutStartMs, cand.entryInMs, cand.transitionDurMs, cand.tempoRatio, cand.style, cand.stemRole)
            }
            val brakeVocalsA = cand.style == DjBridgeStyle.BrakeCut && (
                DjLyricMatcher.isMidVocal(outgoingLyrics, cand.cueOutStartMs) ||
                    (voiceA != null && voiceA.freeFrom(cand.cueOutStartMs) + 60L < (cand.cueOutEndMs - cand.cueOutStartMs))
                )
            val cutsA = singA || brakeVocalsA || (!isCut && cand.style != DjBridgeStyle.BrakeCut &&
                cand.style != DjBridgeStyle.OutroLoopMix && cand.style != DjBridgeStyle.VocalCarryover &&
                DjLyricMatcher.isMidVocal(outgoingLyrics, cand.cueOutStartMs)) ||
                (cand.style == DjBridgeStyle.OutroLoopMix && cand.stemRole != StemTransitionRole.VocalLoopAOverB &&
                    DjLyricMatcher.isMidVocal(outgoingLyrics, cand.loopCellStartMs))
            val cutsB = singB || DjLyricMatcher.isMidVocal(incomingLyrics, cand.entryInMs)
            var onPhrase = true
            if (adhd) {
                val refOut = cand.phraseOutMs ?: cand.cueOutStartMs
                onPhrase = (phraseA.isEmpty() || phraseA.any { abs(it - refOut) <= beatTolA }) &&
                    (phraseB.isEmpty() || phraseB.any { abs(it - cand.entryInMs) <= beatTolB })
            }
            if (cutsA || cutsB) rejVocal++ else if (!onPhrase) rejPhrase++
            val penalty = (if (!onPhrase) 2.0 else 0.0) + (if (cutsA) 7.0 else 0.0) + (if (cutsB) 4.0 else 0.0)
            return Triple(penalty, cutsA || cutsB, cutsA)
        }
        /**
         * Si [pastChorusTail] retrasó el arranque solo por la cola vocal, la frase de referencia sigue siendo el compás
         * candidato (el límite de frase está tras la última palabra; la mezcla empieza en cuanto acaba su cola).
         */
        fun tailShiftedPhrase(barMs: Long, gridMs: Long, startMs: Long): Long? =
            barMs.takeIf { startMs != gridMs && abs(gridMs - barMs) <= beatTolA }
        /** DJ rápido: premio si la sección de B llega cuando acaba la mezcla (B ya a su volumen) y no antes. */
        fun adhdLanding(cand: CandidatePair): Double {
            val target = incomingAdhd?.entrySectionMs ?: return 0.0
            if (!adhd || target <= incomingAdhd.startMs || cand.style == DjBridgeStyle.LyricLoopCut) return 0.0
            val inSpan = (cand.transitionDurMs * cand.tempoRatio).roundToLong()
            val arrives = cand.entryInMs + inSpan
            val barMs = if (bpmB > 20.0) 240_000.0 / bpmB else 2_000.0
            val off = (target - arrives) / barMs // >0: la sección llega después de la mezcla
            return when {
                off < -0.5 -> -0.9 // la voz de B llega con A todavía delante
                off <= 2.5 -> 0.8
                else -> 0.8 - 0.15 * (off - 2.5).coerceAtMost(8.0)
            }
        }
        // Las mejores limpias: mezcla, mezcla que va por delante de cortes ([mixFirst]) y corte o fundido.
        var bestMix: CandidatePair? = null
        var bestMixFirst: CandidatePair? = null
        var bestOther: CandidatePair? = null
        /**
         * Mezclas que van por delante de cortes y fundidos. En un cuadre o un bucle a tempo en el que B canta antes de
         * mandar (su voz sobre la base de A, [bSingsOverBaseOfA], o desde su primera palabra), solo si hay stems, que pueden
         * quitar esa voz durante la mezcla; sin stems el cuadre solo la recorta unos dB y sigue compitiendo por puntos: en la
         * escucha a ciegas del 11/12 Iago pidió menos voz en la transición («se podría silenciar la voz», «las voces lo
         * fastidian todo»). También si B entra por un tramo sin golpe con solo su voz (la intro filtrada de CONTRABANDO,
         * «muy bueno para superponer sobre otra cosa»).
         */
        fun mixFirst(c: CandidatePair): Boolean {
            if (!isMixStyle(c)) return false
            if (c.style != DjBridgeStyle.BeatMatchLongMix && c.style != DjBridgeStyle.OutroLoopMix) return true
            if (voiceB == null || stemsAvailable) return true
            val bSpan = (c.transitionDurMs * c.tempoRatio).roundToLong()
            val bQuiet = voiceB.freeFrom(c.entryInMs) + VOICE_SLACK_MS >= (bSpan * B_QUIET_SHARE).roundToLong()
            return bQuiet || (neuralBoth && kickBOf(c.entryInMs, c.entryInMs + bSpan) <= BEATLESS_KICK)
        }
        /**
         * La limpia que gana. Una mezcla limpia (cuadre, mashup IA, voz encima, bucle a tempo) va por delante de cualquier
         * corte o fundido limpio aunque tenga menos puntos: «voy a preferir hacer mashup/cuadre de beats/voz por encima por
         * encima de cortes o fundidos» (Iago, 11/12; en la escucha a ciegas, «el corte de drop default es feo y brusco»).
         * Entre mezclas manda la puntuación: el cuadre largo con la voz de B dentro (Titanium → Where Have You Been) le
         * gana a uno encogido sin voz, y a Iago le gustó más largo.
         */
        // Mashups de Club hasta la subida de B ([bRiseIn]), aparte: solo sustituyen a un mashup corto que haya ganado.
        var bestRise: CandidatePair? = null
        // Mezclas limpias de Club de [CLUB_ROOMY_MS] o más: sustituyen a una corta que haya ganado.
        val roomy = ArrayList<CandidatePair>()
        // Mashups así que empiezan antes de la ventana de Club: solo si dentro no hay ninguna mezcla limpia.
        val roomyEarly = ArrayList<CandidatePair>()
        // Mezclas limpias con la voz de A sobre B, para [betterSite].
        val sites = ArrayList<CandidatePair>()
        /** Lo más que se queda seguido sin bajo el cruce de [c]: suena el de A hasta el relevo de graves y luego el de B. */
        fun bassGapMs(c: CandidatePair): Long {
            fun low(bars: List<BarFeature>, lufs: Double, atMs: Long) =
                (bars.lastOrNull { it.startMs <= atMs }?.lowRms ?: 0.0) * 10.0.pow(-(lufs + 14.0).coerceAtLeast(0.0) / 20.0)
            val before = barsA.filter { it.endMs > c.cueOutStartMs - 8_000L && it.startMs < c.cueOutStartMs }.map { it.lowRms }.sorted()
            if (before.isEmpty() || barsB.isEmpty()) return 0L
            val floor = before[before.size / 2] * 10.0.pow(-(lufsA + 14.0).coerceAtLeast(0.0) / 20.0) * NO_BASS_RATIO
            var gap = 0L
            var longest = 0L
            for (t in 0L until c.transitionDurMs step BASS_STEP_MS) {
                val now = if (t < c.transitionDurMs * c.bassSwapFrac) low(barsA, lufsA, c.cueOutStartMs + (t * c.outgoingTempoRatio).roundToLong())
                else low(barsB, lufsB, c.entryInMs + (t * c.tempoRatio).roundToLong())
                gap = if (now < floor) gap + BASS_STEP_MS else 0L
                longest = max(longest, gap)
            }
            return longest
        }
        fun preferMixes(): CandidatePair? {
            val mix = bestMix
            val other = bestOther
            val otherIsFlatFade = other != null && (other.style == DjBridgeStyle.SmartFade || other.style == DjBridgeStyle.WashOutFade)
            val chosen = when {
                mix != null && (mixFirst(mix) || other == null || otherIsFlatFade || mix.score >= other.score) -> mix
                bestMixFirst != null -> bestMixFirst
                else -> other
            }
            // Ronda 49: los mashups de 7,5–10,8 s, «se hace corta» (tres veces). Uno hasta la subida de B, si no puntúa mucho
            // menos, en vez del corto; los largos (con cincos de las rondas 34 y 38) no se tocan.
            val rise = bestRise
            val picked = if (chosen != null && rise != null && chosen.style == DjBridgeStyle.ClubMashup &&
                chosen.transitionDurMs < CLUB_SHORT_MASH_MS && rise.transitionDurMs >= chosen.transitionDurMs + 2_000L &&
                rise.score >= chosen.score - CLUB_RISE_MARGIN
            ) rise else chosen
            if (djMode != DjMode.Club) return picked
            if (picked == null || !isMixStyle(picked)) return roomyEarly.maxByOrNull { it.score } ?: picked
            // Con casi los mismos puntos, un cruce corto pegado al final de A deja sitio a uno largo del mismo estilo
            // (issue #18). De los que casi empatan, el que más tarde acaba: que A no pierda canción por alargar.
            if (picked.transitionDurMs >= CLUB_SHORT_MASH_MS) return picked
            val pickedGap = bassGapMs(picked)
            return roomy.filter {
                it.style == picked.style && it.score >= picked.score - CLUB_ROOMY_MARGIN &&
                    it.cueOutEndMs >= picked.cueOutEndMs - CLUB_ROOMY_END_MS &&
                    bassGapMs(it) < pickedGap + CLUB_ROOMY_BASS_GAP_MS
            }.maxWithOrNull(compareBy({ it.cueOutEndMs / 4_000L }, { it.score })) ?: picked
        }
        // Para `trace`: la mejor puntuación vista por estilo y desenlace (limpia, voz A, voz B, frase, estribillo).
        val seenStyles = HashMap<String, Double>()
        fun seen(c: CandidatePair, tag: String, score: Double) {
            val k = c.style.name + (if (c.beatAligned && (c.style == DjBridgeStyle.SmartFade || c.style == DjBridgeStyle.FilterEcho)) "·tempo" else "") + "/" + tag
            if (score > (seenStyles[k] ?: Double.NEGATIVE_INFINITY)) seenStyles[k] = score
        }
        // Si el compás de salida que se está probando es de los del Club largo ([longOnlyA]).
        var longOnlyBar = false
        fun consider(candidate: CandidatePair) {
            val raw = if (djMode == DjMode.Club && candidate.transitionDurMs >= 10_000 &&
                (candidate.style == DjBridgeStyle.BeatMatchLongMix || candidate.style == DjBridgeStyle.ClubMashup ||
                    candidate.style == DjBridgeStyle.VocalCarryover) && outgoingAudio != null && incomingAudio != null &&
                (!outgoingAudio.neuralGrid || !incomingAudio.neuralGrid)
            ) {
                // Comprobar el tramo exacto. Si se desvía de forma uniforme, compensarlo con el
                // estiramiento gradual de B. Si oscila, dejar competir los cruces cortos y efectos.
                val a = if (outgoingAudio.neuralGrid) bpmA else sparseTempo(outgoingAudio, candidate.cueOutStartMs,
                    candidate.cueOutEndMs, outgoingAudio.bpm ?: bpmA) ?: return
                val b = if (incomingAudio.neuralGrid) bpmB else sparseTempo(incomingAudio, candidate.entryInMs,
                    candidate.entryInMs + (candidate.transitionDurMs * candidate.tempoRatio).roundToLong(), incomingAudio.bpm ?: bpmB) ?: return
                if (a == bpmA && b == bpmB) candidate else {
                    val ratio = candidate.tempoRatio * (a / bpmA) * (bpmB / b)
                    val limit = candidate.stretchLimit ?: DjTempoMatch.MAX_STRETCH_PCT
                    if (DjTempoMatch.stretchPct(ratio) > limit ||
                        !fitsInB(candidate.entryInMs, candidate.transitionDurMs, ratio, a * candidate.outgoingTempoRatio)) return
                    candidate.copy(tempoRatio = ratio)
                }
            } else candidate
            // Los compases de antes de la ventana de Club solo valen para el Club largo: el resto sale como antes.
            // …salvo un mashup limpio de [CLUB_ROOMY_MS] o más, por si la ventana solo da un corte, un fundido o un eco.
            val early = longOnlyBar && !raw.longMash
            if (early && (raw.style != DjBridgeStyle.ClubMashup || raw.riseMash || raw.transitionDurMs < CLUB_ROOMY_MS)) return
            // En DJ Normal/Club, un mashup IA o un cuadre de beats en el outro final de A puede silenciar/limpiar la voz
            // sin chocar; en DJ ADHD y listas sin mezcla inteligente se protegen todos los estribillos estrictamente.
            val chorusOk = protectsChorus(raw.cueOutStartMs, raw.cueOutEndMs, raw.entryInMs) ||
                (raw.allowOutroChorusOverlap && isDjSession && !adhd && !entryInChorusB(raw.entryInMs))
            if (trace != null && !chorusOk) seen(raw, "estribillo", raw.score)
            if (!chorusOk) {
                if (early) return
                val hitsA = SongSections.overlapsChorus(raw.cueOutStartMs, raw.cueOutEndMs, sectionsA)
                val hitsB = entryInChorusB(raw.entryInMs)
                if (hitsA) rejChorusA++
                if (hitsB) rejChorusB++
                val isRhythmicOutroRescue = isDjSession && !adhd && !hitsB &&
                    raw.cueOutStartMs >= outLastSound - 36_000L &&
                    (raw.style == DjBridgeStyle.BeatMatchLongMix || raw.style == DjBridgeStyle.ClubMashup ||
                        raw.style == DjBridgeStyle.VocalCarryover || raw.style == DjBridgeStyle.OutroLoopMix)
                if (isRhythmicOutroRescue) {
                    val rescued = raw.copy(allowOutroChorusOverlap = true)
                    if (bestOutroBeatFallback == null || rescued.score > bestOutroBeatFallback!!.score) {
                        bestOutroBeatFallback = rescued
                    }
                }
                return
            }
            // DJ Club con tempos lejanos: un fundido cuesta [CLUB_FAR_FADE_COST] frente a un corte o un vinilo (ronda 46:
            // fundidos y lavados, 2–3,5, «sin juego»; Iago, 15/12: «si no, un corte o vinilo bien colocado»).
            val farFade = djMode == DjMode.Club && (globalDualTempo == null || !beatReliable) &&
                (raw.style == DjBridgeStyle.SmartFade || raw.style == DjBridgeStyle.WashOutFade)
            val cand = raw.copy(score = raw.score + adhdLanding(raw) - (if (farFade) CLUB_FAR_FADE_COST else 0.0))
            val (penalty, cutsVoice, cutsVoiceA) = fault(cand)
            if (trace != null) seen(cand, if (penalty == 0.0) "limpia" else if (cutsVoiceA) "voz A" else if (cutsVoice) "voz B" else "frase", cand.score - penalty)
            if (early) {
                if (penalty == 0.0) roomyEarly += cand
                return
            }
            if (penalty == 0.0) {
                // Mezclas y cortes o fundidos por separado: al acabar, [preferMixes] elige.
                if (cand.site != null) sites += cand
                if (cand.riseMash) {
                    if (bestRise.let { it == null || cand.score > it.score }) bestRise = cand
                } else if (isMixStyle(cand)) {
                    if (cand.transitionDurMs >= CLUB_ROOMY_MS) roomy += cand
                    if (bestMix.let { it == null || cand.score > it.score }) bestMix = cand
                    if (mixFirst(cand) && bestMixFirst.let { it == null || cand.score > it.score }) bestMixFirst = cand
                } else if (bestOther.let { it == null || cand.score > it.score }) bestOther = cand
            } else {
                val relaxed = cand.copy(score = cand.score - penalty, cutsVoice = cutsVoice, cutsVoiceA = cutsVoiceA)
                // Entre relajadas: sin cortar la voz > B entra cantando > A canta mientras se va; a igualdad,
                // beatmatch con EQ antes que fundido plano, y luego la puntuación.
                fun rank(c: CandidatePair) = if (!c.cutsVoice) 0 else if (!c.cutsVoiceA) 1 else 2
                fun isFlatFade(c: CandidatePair) = c.style == DjBridgeStyle.SmartFade || c.style == DjBridgeStyle.WashOutFade
                val better = bestRelaxed.let { r ->
                    r == null ||
                        rank(relaxed) < rank(r) ||
                        (rank(relaxed) == rank(r) && relaxed.style == DjBridgeStyle.BeatMatchLongMix && relaxed.beatAligned && isFlatFade(r)) ||
                        (rank(relaxed) == rank(r) && !(r.style == DjBridgeStyle.BeatMatchLongMix && r.beatAligned && isFlatFade(relaxed)) && relaxed.score > r.score)
                }
                if (better) bestRelaxed = relaxed
            }
        }

        val beatA = if (bpmA > 20.0) 60_000.0 / bpmA else 500.0
        val defaultMixDur = when {
            configuredFadeMs > 0L && !autoLength -> configuredFadeMs.coerceIn(4_000L, 18_000L)
            personality == MixPersonality.ClubSession -> 14_000L
            personality == MixPersonality.AdhdDynamic -> (configuredFadeMs.takeIf { it > 0L } ?: 6_500L).coerceIn(4_500L, 9_500L)
            configuredFadeMs > 0L -> configuredFadeMs.coerceIn(5_000L, 14_000L)
            else -> 8_500L
        }
        val fatigueBeat = varietyPenalty(DjBridgeStyle.BeatMatchLongMix, recentStyles, personality)
        val fatigueDrop = varietyPenalty(DjBridgeStyle.EnergyDropCut, recentStyles, personality)
        val fatigueEcho = varietyPenalty(DjBridgeStyle.FilterEcho, recentStyles, personality)
        val fatigueFade = varietyPenalty(DjBridgeStyle.SmartFade, recentStyles, personality)
        val fatigueLoop = varietyPenalty(DjBridgeStyle.OutroLoopMix, recentStyles, personality)
        val fatigueSwap = varietyPenalty(DjBridgeStyle.DropSwap, recentStyles, personality)
        val fatigueCarry = varietyPenalty(DjBridgeStyle.VocalCarryover, recentStyles, personality)
        val fatigueMash = varietyPenalty(DjBridgeStyle.ClubMashup, recentStyles, personality)
        val fatigueWash = varietyPenalty(DjBridgeStyle.WashOutFade, recentStyles, personality)
        val fatigueBrake = varietyPenalty(DjBridgeStyle.BrakeCut, recentStyles, personality)
        // El vinilo, como mucho una vez cada 5 transiciones: «mejor pero no abusar de ello (es un recurso q se puede hacer
        // muy repetitivo si se usa varias veces en una misma escucha)» (Iago, escucha a ciegas del 11/12).
        val vinylRecently = recentStyles.takeLast(4).any { it == DjBridgeStyle.BrakeCut }

        // Puertas globales: con tempo dual el umbral sube hasta ±13 % en instrumental / ±10 % con voz.
        val anyLocalHarmOk = candidatesA.any { bA ->
            candidatesB.any { bB ->
                DjHarmonic.localHarmonicCompatibility(bA, bB, outgoingAudio, incomingAudio) >= DjTempoMatch.MIN_BEAT_MATCH_HARMONY
            }
        }
        val beatGate = when {
            !beatReliable -> "pulso dudoso"
            globalDualTempo == null -> "tempo lejos"
            avgDrumA < 0.14 || avgDrumB < 0.14 -> "poca batería (A %.2f B %.2f)".format(avgDrumA, avgDrumB)
            !anyLocalHarmOk -> "armonía %.2f".format(harmonic)
            else -> null
        }
        val beatGateOpen = beatGate == null

        for (bOut in candidatesA + longOnlyA) {
            longOnlyBar = bOut.startMs !in normalStartsA
            val midVocalOut = DjLyricMatcher.isMidVocal(outgoingLyrics, bOut.endMs) ||
                inSection(outgoingVocals, bOut.endMs)
            val exitVocals = (DjLyricMatcher.vocalOccupancyRatio(outgoingLyrics, bOut.startMs, bOut.endMs)
                ?: vocalOverlapSections(outgoingVocals, bOut.startMs, bOut.endMs)
                ?: bOut.effectiveVocal)
            val windowSoloRisk = barsA
                .filter { it.endMs > bOut.startMs && it.startMs < bOut.startMs + 8_000L }
                .maxOfOrNull { it.soloRisk }
                ?: bOut.soloRisk
            val soloPenalty = 2.3 * max(bOut.soloRisk, windowSoloRisk) + (if (windowSoloRisk >= 0.55) 2.5 else 0.0)
            val exitPenalty = (2.2 * exitVocals) + soloPenalty + (if (midVocalOut) 2.4 else 0.0)
            val outLowIntensity = (
                0.55 * ((avgLufsA - bOut.lufs - 0.8) / 3.5).coerceIn(0.0, 1.0) +
                    0.45 * ((0.38 - bOut.drumEnergy) / 0.22).coerceIn(0.0, 1.0)
                ).coerceIn(0.0, 1.0)
            // Castigo extra si salir aquí parte por la mitad un clímax instrumental/vocal sin haber llegado al final.
            val midClimaxPenalty = if (structureA.climaxRanges.any { r -> bOut.startMs > r.first + 2_500L && bOut.startMs < r.last - 3_500L }) 2.4 else 0.0

            for (bIn in candidatesB) {
                val rawEntry = if (incomingFromStart) inMinMs else bIn.startMs.coerceIn(inMinMs, inMaxMs)
                val midVocalIn = DjLyricMatcher.isMidVocal(incomingLyrics, rawEntry)
                val entryVocals = (DjLyricMatcher.vocalOccupancyRatio(incomingLyrics, rawEntry, rawEntry + 6_000L)
                    ?: vocalOverlapSections(incomingVocals, rawEntry, rawEntry + 6_000L)
                    ?: bIn.effectiveVocal)
                val inCalmZone = if (bIn.lufs < avgLufsB - 7.0 && bIn.drumEnergy < 0.16 && avgLufsB > -24.0) {
                    // Intro ambiental casi muda (p. ej. pasos o atmósfera larga): no premiar entrar en el vacío.
                    0.0
                } else {
                    (
                        0.50 * ((avgLufsB - bIn.lufs - 0.6) / 3.5).coerceIn(0.0, 1.0) +
                            0.50 * ((0.40 - bIn.drumEnergy) / 0.24).coerceIn(0.0, 1.0)
                        ).coerceIn(0.0, 1.0)
                }
                val deadIntroPenalty = if (!incomingFromStart && bIn.lufs < avgLufsB - 7.0 && bIn.drumEnergy < 0.16 && avgLufsB > -24.0) {
                    2.6
                } else 0.0

                val harshDiff = abs(bOut.harshness - bIn.harshness)
                val pairTimbreShock = hasTimbreShock(bOut, bIn)
                val localHarm = DjHarmonic.localHarmonicCompatibility(bOut, bIn, outgoingAudio, incomingAudio)
                val lufsDiffLocal = abs(bOut.lufs - bIn.lufs)
                val bLead = barAt(barsB, rawEntry + (defaultMixDur * 0.8).roundToLong())
                val loudJump = bLead.lufs - bOut.lufs
                val drumJump = bLead.drumEnergy - bOut.drumEnergy
                val intensityPenalty = 0.45 * (loudJump - 2.5).coerceIn(0.0, 6.0) + 0.30 * (-loudJump - 3.0).coerceIn(0.0, 6.0) +
                    1.4 * (drumJump - 0.22).coerceAtLeast(0.0) + 0.9 * (-drumJump - 0.30).coerceAtLeast(0.0)
                val entryPenalty = 1.4 * entryVocals + (if (midVocalIn) 1.8 else 0.0) +
                    deadIntroPenalty +
                    0.20 * (lufsDiffLocal - 3.0).coerceIn(0.0, 6.0) + intensityPenalty
                val pairMayBeatMatch = beatReliable &&
                    globalDualTempo != null &&
                    localHarm >= DjTempoMatch.MIN_BEAT_MATCH_HARMONY &&
                    kickAOf(bOut.startMs, bOut.endMs + 4_000L) >= DjTempoMatch.MIN_KICK_ON_BEAT &&
                    kickBOf(rawEntry, rawEntry + 6_000L) >= DjTempoMatch.MIN_KICK_ON_BEAT

                // A. `BeatMatchLongMix` (prioridad #1 junto con mashup IA: transiciones más largas, `match_b` en 4×4 y bass swap temprano)
                if (beatGateOpen && pairTimbreShock) rejTimbre++
                if (beatReliable && globalDualTempo != null && !pairTimbreShock && avgDrumA >= 0.14 && avgDrumB >= 0.14 &&
                    (djMode != DjMode.Club || steadyGridFrom(incomingAudio?.bars.orEmpty(), snapEntry(rawEntry)))
                ) {
                    val barsCount = when {
                        !autoLength -> 0
                        personality == MixPersonality.ClubSession -> if (localHarm >= 0.65 && bpmRel.relDiffPct <= 6.0) 16 else 12
                        personality == MixPersonality.AdhdDynamic -> if (tandaChanged) 2 else 4
                        tandaChanged -> 4
                        // DJ normal: transiciones largas y cómodas (6 compases si BPM casi igual, 8 si hay ajuste de tempo/estilo).
                        bpmRel.relDiffPct <= 2.5 && harshDiff < 0.22 && lufsDiffLocal < 3.5 -> 6
                        else -> 8
                    }
                    // Sin stems y sin letra de una que canta (según el audio), la mezcla no se puede encajar en sus huecos: el
                    // cuadre largo del Club deja las dos voces 28 s («voces que chocan», 2, 2 y 3 en las rondas app 1 y 2).
                    val blindVoices = !stemsAvailable && (
                        (voiceA == null && vocalShare(barsA, bOut.startMs, bOut.startMs + 28_000L) > BLIND_VOICE_SHARE) ||
                            (voiceB == null && vocalShare(barsB, rawEntry, rawEntry + 28_000L) > BLIND_VOICE_SHARE)
                        )
                    val maxBeatDur = if (personality == MixPersonality.ClubSession && !blindVoices) 28_000L else 16_000L
                    val minBeatDur = if (personality == MixPersonality.AdhdDynamic) 4_200L else 5_500L
                    val fullMixDur = if (barsCount > 0) {
                        (barsCount * 4.0 * beatA).roundToLong().coerceIn(minBeatDur, min(maxBeatDur, max(minBeatDur, durA - bOut.startMs)))
                    } else {
                        defaultMixDur.coerceAtMost(max(4_500L, durA - bOut.startMs))
                    }
                    val startGrid = onGridStart(bOut.startMs, outMinMs, outMaxMs - fullMixDur, barsA, outgoingAudio)
                    val startOut = pastChorusTail(startGrid, outMaxMs - fullMixDur)
                    val beatEntry = snapEntry(rawEntry)
                    val barMsA = 4.0 * beatA
                    val minFitBars = if (personality == MixPersonality.ClubSession) 4 else 2
                    val mixDurEst = voiceFit(startOut, beatEntry, fullMixDur, bpmRel.ratioOutOverIn, max(minVoiceFit, (minFitBars * barMsA).roundToLong()), DjBridgeStyle.BeatMatchLongMix)
                        .let { fit -> if (fit >= fullMixDur) fullMixDur else ((fit / barMsA).toInt().coerceAtLeast(minFitBars) * barMsA).roundToLong() }
                    val outVocWin = DjLyricMatcher.vocalOccupancyRatio(outgoingLyrics, startOut, startOut + mixDurEst)
                        ?: vocalOverlapSections(outgoingVocals, startOut, startOut + mixDurEst)
                        ?: bOut.effectiveVocal
                    val inVocWin = DjLyricMatcher.vocalOccupancyRatio(incomingLyrics, beatEntry, beatEntry + mixDurEst)
                        ?: vocalOverlapSections(incomingVocals, beatEntry, beatEntry + mixDurEst)
                        ?: bIn.effectiveVocal
                    val outKickEst = kickAOf(startOut, startOut + mixDurEst)
                    val preferMatchB = outVocWin <= 0.22 && outKickEst >= 0.45
                    val dual = DjTempoMatch.planDualTempo(bpmA, bpmB, outVocWin, inVocWin, preferMatchB = preferMatchB)
                    val ratioB = dual?.ratioB ?: bpmRel.ratioOutOverIn
                    val targetBpm = dual?.targetBpm ?: bpmA
                    val stretchedSpanMs = (mixDurEst * ratioB).roundToLong() + DjTempoMatch.returnGlideSourceMs(targetBpm, ratioB)
                    val inVocStretched = DjLyricMatcher.vocalOccupancyRatio(incomingLyrics, beatEntry, beatEntry + stretchedSpanMs)
                        ?: vocalOverlapSections(incomingVocals, beatEntry, beatEntry + stretchedSpanMs)
                        ?: bIn.effectiveVocal
                    val dualFinal = DjTempoMatch.planDualTempo(bpmA, bpmB, outVocWin, inVocStretched, preferMatchB = preferMatchB)
                    val finalRatioA = dualFinal?.ratioA ?: 1.0
                    val finalRatioB = dualFinal?.ratioB ?: bpmRel.ratioOutOverIn
                    val finalTargetBpm = dualFinal?.targetBpm ?: bpmA
                    val aConsumedMs = (mixDurEst * finalRatioA).roundToLong()
                    val kickA = kickAOf(startOut, startOut + aConsumedMs)
                    val kickB = kickBOf(beatEntry, beatEntry + (mixDurEst * finalRatioB).roundToLong())
                    val steadyA = djMode != DjMode.Club || steadyGridFrom(
                        outgoingAudio?.bars.orEmpty(), startOut, untilMs = startOut + aConsumedMs,
                    )
                    val steadyB = djMode != DjMode.Club || steadyGridFrom(
                        incomingAudio?.bars.orEmpty(), beatEntry, untilMs = beatEntry + (mixDurEst * finalRatioB).roundToLong(),
                    )
                    val kicksOk = kicksFit(kickA, kickB)
                    val harmOk = localHarm >= DjTempoMatch.MIN_BEAT_MATCH_HARMONY
                    val fourOnFloorBonus = if (kickA >= 0.55 && kickB >= 0.55 && bOut.drumEnergy >= 0.55 && bIn.drumEnergy >= 0.55) {
                        if (personality == MixPersonality.AdhdDynamic) 0.55 else 1.45
                    } else 0.0
                    val bothSingingPenalty = if (outVocWin > 0.25 && inVocWin > 0.25) {
                        2.6 * min(outVocWin, inVocWin) + (if (outVocWin > 0.55 && inVocWin > 0.55) 0.9 else 0.0)
                    } else 0.0
                    val phraseFit = 0.6 * sectionLift(barsB, bIn) + 0.4 * sectionLift(barsA, nearestBar(barsA, startOut + aConsumedMs))
                    val totalStretchPct = dualFinal?.totalStretchPct ?: 99.0
                    val maxDualAllowed = when {
                        dualFinal?.dualUsed == true && DjTempoMatch.isStretched(finalRatioB) ->
                            DjTempoMatch.maxDualStretchPct(outVocWin, inVocStretched)
                        dualFinal?.dualUsed == true ->
                            DjTempoMatch.maxStretchPct(outVocWin)
                        else ->
                            DjTempoMatch.maxStretchPct(inVocStretched)
                    }
                    val tempoCloseness = (1.0 - totalStretchPct / maxDualAllowed).coerceIn(0.0, 1.0)
                    val clubBonus = if (personality == MixPersonality.ClubSession && !stemsAvailable) 1.80 else 0.0
                    val baseBeatScore = if (personality == MixPersonality.AdhdDynamic) 7.15 else 8.40
                    val score = baseBeatScore +
                        clubBonus +
                        fourOnFloorBonus +
                        phraseFit +
                        1.95 * tempoCloseness +
                        1.35 * localHarm +
                        1.15 * min(kickA, kickB) -
                        bothSingingPenalty -
                        midClimaxPenalty -
                        0.85 * exitPenalty -
                        0.40 * harshDiff -
                        (if (tandaChanged) 0.50 else 0.0) -
                        (lufsDiffLocal * 0.20) -
                        entryPenalty -
                        edgeCost(startOut + aConsumedMs, beatEntry) -
                        fatigueBeat
                    val fits = startOut + aConsumedMs <= durA && fitsInB(beatEntry, mixDurEst, finalRatioB, finalTargetBpm)
                    bestKickA = max(bestKickA, kickA)
                    bestKickB = max(bestKickB, kickB)
                    limitSeen = min(limitSeen, maxDualAllowed)
                    when {
                        !kicksOk -> rejKick++
                        !harmOk -> rejHarm++
                        dualFinal == null -> rejVoice++
                        !fits || !phaseRoomB(beatEntry) -> rejFit++
                    }
                    if (dualFinal != null && harmOk && kicksOk && fits && phaseRoomB(beatEntry) && steadyA && steadyB) consider(
                        CandidatePair(
                            style = DjBridgeStyle.BeatMatchLongMix,
                            cueOutStartMs = startOut,
                            cueOutEndMs = startOut + aConsumedMs,
                            entryInMs = beatEntry,
                            transitionDurMs = mixDurEst,
                            pickupMs = 0L,
                            silenceMs = 0L,
                            tempoRatio = finalRatioB,
                            outgoingTempoRatio = finalRatioA,
                            echoDelayMs = 360.0,
                            score = score,
                            beatAligned = true,
                            bassSwapFrac = if (fourOnFloorBonus > 0.0) 0.16f else 0.24f,
                            reason = buildString {
                                append("Cuadre ${"%.1f".format(bpmA)}↔${"%.1f".format(bpmB)} BPM")
                                if (DjTempoMatch.isStretched(finalRatioA) && !DjTempoMatch.isStretched(finalRatioB)) {
                                    append(" (A→B ${"%.1f".format(finalTargetBpm)})")
                                } else if (dualFinal.dualUsed) {
                                    append(" (dual ${"%.1f".format(finalTargetBpm)})")
                                }
                                append(" · ${outgoingAudio?.camelot.orEmpty()}→${incomingAudio?.camelot.orEmpty()}")
                            },
                            stretchLimit = maxDualAllowed,
                            phraseOutMs = tailShiftedPhrase(bOut.startMs, startGrid, startOut),
                        ),
                    )
                }

                // A2. `ClubMashup` (stems IA con BLEND progresivo real de ambos beats + IA silenciando la voz que sobra;
                // en modo Club es el estilo estrella de 12–16 compases; también rescata cruces donde ambas cantan)
                val voiceFits = bOut.startMs >= voiceRoom.fromMs && rawEntry <= voiceRoom.entryToMs
                if (stemsAvailable && voiceFits && beatReliable && !pairTimbreShock &&
                    (localHarm >= 0.48 || (personality == MixPersonality.ClubSession && localHarm >= 0.40)) &&
                    // Solo en Club: en el DJ normal cambiaba un 5 de la ronda 36 (control de `eco43/controles.py`).
                    (djMode != DjMode.Club || steadyGridFrom(incomingAudio?.bars.orEmpty(), snapEntry(rawEntry)))
                ) {
                    val mashBars = if (personality == MixPersonality.ClubSession) 14 else 8
                    val maxMashDur = if (personality == MixPersonality.ClubSession) 28_000L else 16_000L
                    val mashDur = withinBars((mashBars * 4.0 * beatA).roundToLong().coerceIn(7_500L, min(maxMashDur, max(7_500L, durA - bOut.startMs))), voiceRoom.maxMs, beatA)
                    val startOut = pastChorusTail(onGridStart(bOut.startMs, if (longOnlyBar) longOutMinMs else outMinMs, outMaxMs - mashDur, barsA, outgoingAudio), outMaxMs - mashDur)
                    val beatEntry = snapEntry(rawEntry)
                    val outVoc = DjLyricMatcher.vocalOccupancyRatio(outgoingLyrics, startOut, startOut + mashDur)
                        ?: vocalOverlapSections(outgoingVocals, startOut, startOut + mashDur) ?: bOut.effectiveVocal
                    val inVoc = DjLyricMatcher.vocalOccupancyRatio(incomingLyrics, beatEntry, beatEntry + mashDur)
                        ?: vocalOverlapSections(incomingVocals, beatEntry, beatEntry + mashDur) ?: bIn.effectiveVocal
                    // A cantando justo al empezar: darle la voz a B la cortaría a media frase (La Favorita → Feel This
                    // Moment, un 5, empieza con A callada: B toma la voz antes de que A cante y no se corta nada).
                    val aSingsAtStartMash = singsThroughHandoff(voiceA, startOut, (mashDur * MASH_B_LATEST).roundToLong())
                    val role = mashRole(outVoc, inVoc, personality == MixPersonality.ClubSession, aSingsAtStartMash)
                    if (role != StemTransitionRole.None) {
                        val preferMatchB = role == StemTransitionRole.MashupVocalsBOnA && outVoc <= 0.30
                        // DJ Club: con tempos lejanos, más estiramiento en la que suena sin voz ([DjTempoMatch.planClubMashTempo]).
                        val dual = if (personality == MixPersonality.ClubSession) {
                            DjTempoMatch.planClubMashTempo(bpmA, bpmB, outVoc, inVoc, preferMatchB = preferMatchB)
                        } else DjTempoMatch.planDualTempo(bpmA, bpmB, outVoc, inVoc, preferMatchB = preferMatchB)
                        // DJ Club con la voz de A: hasta que A acaba su estrofa ([clubVerseDur]).
                        val mashLen = if (dual != null && personality == MixPersonality.ClubSession && role == StemTransitionRole.MashupVocalsAOnB) {
                            clubLineDur(sungLines(outgoingLyrics), startOut,
                                clubVerseDur(voiceA, startOut, mashDur, dual.ratioA, maxMashDur, beatA, durA),
                                dual.ratioA, maxMashDur, beatA, durA)
                        } else mashDur
                        if (dual != null && fitsInB(beatEntry, mashLen, dual.ratioB, dual.targetBpm) && phaseRoomB(beatEntry)) {
                            val aConsumed = (mashLen * dual.ratioA).roundToLong()
                            val bSpan = (mashLen * dual.ratioB).roundToLong()
                            val kickA = kickAOf(startOut, startOut + aConsumed)
                            val kickB = kickBOf(beatEntry, beatEntry + bSpan)
                            val kickBSecondHalf = kickBOf(beatEntry + bSpan / 2, beatEntry + bSpan + 2_000L)
                            val kicksMashOk = if (role == StemTransitionRole.MashupVocalsBOnA) {
                                kickA >= 0.40 && (kickB >= 0.20 || kickBSecondHalf >= 0.32)
                            } else {
                                kicksFit(kickA, kickB)
                            }
                            // Con los tonos chocando, una voz sobre la instrumental de la otra no pega ([keyClashMash]).
                            val keyClash = keyClashMash(outgoingAudio, incomingAudio, structureB.buildupDrops, beatEntry, bSpan)
                            val steadyA = djMode != DjMode.Club || steadyGridFrom(
                                outgoingAudio?.bars.orEmpty(), startOut, untilMs = startOut + aConsumed,
                            )
                            if (startOut + aConsumed <= durA && kicksMashOk && !keyClash && steadyA) {
                                val modeBoost = if (personality == MixPersonality.ClubSession) 5.0 else 0.75
                                // DJ Club largo (~1 min): misma salida y entrada, si A y B tienen sitio y sus stems llegan
                                // a tiempo (`longClubFromMs`); el corto se propone igual, por si el largo no vale.
                                val longLen = clubLongMs(beatA)
                                val longOk = personality == MixPersonality.ClubSession && startOut >= longFromMs && longLen > mashLen &&
                                    startOut + (longLen * dual.ratioA).roundToLong() <= durA - 1_000L &&
                                    fitsInB(beatEntry, longLen, dual.ratioB, dual.targetBpm) &&
                                    !bDropInLongMash(structureB.buildupDrops, beatEntry, (longLen * dual.ratioB).roundToLong())
                                // Club: el mashup puede alargarse (un compás o más) para acabar justo en la subida de B
                                // ([bRiseIn]), si A tiene con qué llegar, o recortarse un poco (hasta un 20 %) para acabar en ella.
                                // Va aparte ([CandidatePair.riseMash]): solo sustituye a un mashup corto ganador.
                                val barMashMs = 4.0 * beatA
                                val riseLen = if (personality == MixPersonality.ClubSession) {
                                    bRiseIn(barsB, beatEntry + (7_500L * dual.ratioB).roundToLong(), beatEntry + (maxMashDur * dual.ratioB).roundToLong())
                                        ?.let { ((it - beatEntry) / dual.ratioB).roundToLong() }
                                        ?.takeIf {
                                            (it >= mashLen + barMashMs ||
                                                (mashLen < maxMashDur && it in (0.80 * mashLen).roundToLong() until mashLen)) &&
                                                startOut + (it * dual.ratioA).roundToLong() <= outLastSound &&
                                                fitsInB(beatEntry, it, dual.ratioB, dual.targetBpm)
                                        }
                                } else null
                                val lens = listOfNotNull(mashLen, longLen.takeIf { longOk }, riseLen)
                                for (len in lens) {
                                    val long = len == longLen && longOk
                                    val rise = len == riseLen
                                    val aUsed = (len * dual.ratioA).roundToLong()
                                    val allowOutro = isDjSession && !adhd &&
                                        (startOut + aUsed >= outLastSound - 14_000L || startOut >= outLastSound - 40_000L)
                                    // Si A trae un drop dentro, que suene con su voz: el cambio de graves va tarde y el mashup
                                    // es con la voz de A, aunque B cante al entrar (Faint → Beggin', ronda 19: «no arreglaste lo
                                    // que te dije»; con la voz de B, B cantaba encima del drop de A desde el principio).
                                    val lateSwap = aDropSwapFrac(structureA.buildupDrops, structureA.climaxRanges, startOut, aUsed, len, beatA, durA)
                                    val lenRole = if (lateSwap != null) StemTransitionRole.MashupVocalsAOnB else role
                                    consider(
                                        CandidatePair(
                                            style = DjBridgeStyle.ClubMashup,
                                            cueOutStartMs = startOut,
                                            cueOutEndMs = startOut + aUsed,
                                            entryInMs = beatEntry,
                                            transitionDurMs = len,
                                            pickupMs = 0L,
                                            silenceMs = 0L,
                                            tempoRatio = dual.ratioB,
                                            outgoingTempoRatio = dual.ratioA,
                                            echoDelayMs = straightEchoMs(beatA),
                                            score = 8.45 + modeBoost + 1.5 * localHarm - fatigueMash - edgeCost(startOut + aUsed, beatEntry) +
                                                (if (long) CLUB_LONG_BONUS else 0.0),
                                            beatAligned = true,
                                            stemRole = lenRole,
                                            bassSwapFrac = lateSwap ?: 0.24f,
                                            allowOutroChorusOverlap = allowOutro,
                                            stretchLimit = dual.totalStretchPct,
                                            reason = if (lenRole == StemTransitionRole.MashupVocalsAOnB) "Mashup IA: blend de beats + voz A" else "Mashup IA: blend de beats + voz B",
                                            longMash = long,
                                            riseMash = rise,
                                            site = if (lenRole != StemTransitionRole.MashupVocalsAOnB) null else
                                                siteHarmony(barsA, barsB, startOut, aUsed, beatEntry, (len * dual.ratioB).roundToLong()),
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }

                // A3. `VocalCarryover` (stems IA: blend progresivo de beats + IA silenciando la voz que sobra)
                if (stemsAvailable && voiceFits && beatReliable && !pairTimbreShock && localHarm >= 0.48 &&
                    (djMode != DjMode.Club || steadyGridFrom(incomingAudio?.bars.orEmpty(), snapEntry(rawEntry)))
                ) {
                    val carryDur = withinBars((defaultMixDur * 1.05).roundToLong().coerceIn(6_000L, min(14_000L, max(6_000L, durA - bOut.startMs))), voiceRoom.maxMs, beatA)
                    val startOut = onGridStart(bOut.startMs, outMinMs, outMaxMs - carryDur, barsA, outgoingAudio)
                    val beatEntry = snapEntry(rawEntry)
                    val outVoc = DjLyricMatcher.vocalOccupancyRatio(outgoingLyrics, startOut, startOut + carryDur)
                        ?: vocalOverlapSections(outgoingVocals, startOut, startOut + carryDur) ?: bOut.effectiveVocal
                    val inVoc = DjLyricMatcher.vocalOccupancyRatio(incomingLyrics, beatEntry, beatEntry + carryDur)
                        ?: vocalOverlapSections(incomingVocals, beatEntry, beatEntry + carryDur) ?: bIn.effectiveVocal
                    // A cantando al empezar y sin pausa antes del relevo con B: darle la voz a B la cortaría a media frase.
                    val aSingsAtStart = singsThroughHandoff(voiceA, startOut, (carryDur * CARRY_B_LATEST).roundToLong())
                    val role = carryRole(outVoc, inVoc, midVocalOut, midVocalIn, aSingsAtStart)
                    if (role != StemTransitionRole.None) {
                        val preferMatchB = role == StemTransitionRole.EntryVocalsBOverA && outVoc <= 0.28
                        val dual = DjTempoMatch.planDualTempo(bpmA, bpmB, outVoc, inVoc, preferMatchB = preferMatchB)
                        // DJ Club con la voz de A: hasta que A acaba su frase, como el mashup (ronda app 5: cruces de 6 s,
                        // «se hace corta», «falta juego»).
                        val carryLen = if (dual != null && personality == MixPersonality.ClubSession && role == StemTransitionRole.CarryVocalsAOverB) {
                            clubLineDur(sungLines(outgoingLyrics), startOut,
                                clubVerseDur(voiceA, startOut, carryDur, dual.ratioA, CLUB_CARRY_MAX_MS, beatA, durA),
                                dual.ratioA, CLUB_CARRY_MAX_MS, beatA, durA)
                        } else carryDur
                        if (dual != null && dual.totalStretchPct <= 8.5 &&
                            fitsInB(beatEntry, carryLen, dual.ratioB, dual.targetBpm) && phaseRoomB(beatEntry)
                        ) {
                            val aConsumed = (carryLen * dual.ratioA).roundToLong()
                            val bSpan = (carryLen * dual.ratioB).roundToLong()
                            val kickA = kickAOf(startOut, startOut + aConsumed)
                            val kickB = kickBOf(beatEntry, beatEntry + bSpan)
                            val kickBSecondHalf = kickBOf(beatEntry + bSpan / 2, beatEntry + bSpan + 2_000L)
                            val kicksCarryOk = if (role == StemTransitionRole.EntryVocalsBOverA) {
                                kickA >= 0.40 && (kickB >= 0.20 || kickBSecondHalf >= 0.32)
                            } else {
                                kicksFit(kickA, kickB)
                            }
                            val steadyA = djMode != DjMode.Club || steadyGridFrom(
                                outgoingAudio?.bars.orEmpty(), startOut, untilMs = startOut + aConsumed,
                            )
                            val steadyB = djMode != DjMode.Club || steadyGridFrom(
                                incomingAudio?.bars.orEmpty(), beatEntry, untilMs = beatEntry + bSpan,
                            )
                            if (startOut + aConsumed <= durA && kicksCarryOk && steadyA && steadyB) {
                                val allowOutro = isDjSession && !adhd &&
                                    (startOut + aConsumed >= outLastSound - 14_000L || startOut >= outLastSound - 40_000L)
                                consider(
                                    CandidatePair(
                                        style = DjBridgeStyle.VocalCarryover,
                                        cueOutStartMs = startOut,
                                        cueOutEndMs = startOut + aConsumed,
                                        entryInMs = beatEntry,
                                        transitionDurMs = carryLen,
                                        pickupMs = 0L,
                                        silenceMs = 0L,
                                        tempoRatio = dual.ratioB,
                                        outgoingTempoRatio = dual.ratioA,
                                        echoDelayMs = straightEchoMs(beatA),
                                        score = 8.40 + 1.2 * localHarm - fatigueCarry - edgeCost(startOut + aConsumed, beatEntry),
                                        beatAligned = true,
                                        stemRole = role,
                                        bassSwapFrac = 0.22f,
                                        allowOutroChorusOverlap = allowOutro,
                                        stretchLimit = dual.totalStretchPct,
                                        site = if (role != StemTransitionRole.CarryVocalsAOverB) null else
                                            siteHarmony(barsA, barsB, startOut, aConsumed, beatEntry, bSpan),
                                        reason = if (role == StemTransitionRole.CarryVocalsAOverB) "Voz de A flotando sobre blend de beats (IA)" else "Blend de beats + entrada vocal limpia B (IA)",
                                    ),
                                )
                            }
                        }
                    }
                }

                // A4. `VocalEchoThrowA` (stems IA: solo como recurso cuando los tempos están demasiado lejos para cuadrar al beat
                // y A remata un estribillo/clímax entregando a una entrada con pegada en tono compatible; nunca roba a beatmatch/mashup).
                // En Club es el relevo por capas ([echoThrowSpan]): sin ritmos a la vez, así que no pide el estribillo final de A
                // ni una entrada con pegada, solo que A no corte su frase y que B siga sonando (ronda 46: con tempos lejos,
                // vinilos, fundidos y lavados sacaron 2–3,5, «sin juego»; lo que gana es «instrumentos poco a poco»).
                val relay = djMode == DjMode.Club
                if ((!relay || CLUB_RELAY) && stemsAvailable && !incomingFromStart && !pairTimbreShock && localHarm >= (if (relay) 0.45 else 0.60) &&
                    (globalDualTempo == null || !beatReliable) &&
                    recentStyles.lastOrNull() != DjBridgeStyle.VocalCarryover
                ) {
                    val beatB = if (bpmB > 20.0) 60_000.0 / bpmB else beatA
                    val pickupThrow = (beatA * 4.0).roundToLong().coerceIn(1_400L, 2_800L)
                    val (spanPickup, tailThrow) = echoThrowSpan(djMode, beatA, beatB)
                    val startOut = pastChorusTail(
                        onGridStart(bOut.startMs, outMinMs, outMaxMs - pickupThrow, barsA, outgoingAudio),
                        outMaxMs - pickupThrow,
                    )
                    val endOut = startOut + pickupThrow
                    // Club: el mismo final de A, con la entrada alargada hacia atrás (dos compases si caben).
                    val throwPickup = max(pickupThrow, min(spanPickup, endOut - outMinMs))
                    val throwStart = endOut - throwPickup
                    val outVoc = DjLyricMatcher.vocalOccupancyRatio(outgoingLyrics, startOut, endOut)
                        ?: vocalOverlapSections(outgoingVocals, startOut, endOut) ?: bOut.effectiveVocal
                    val cutsEnd = DjLyricMatcher.cutsWordOrPhrase(outgoingLyrics, endOut)
                    val closingHookA = sectionsA.any { it.isChorus && abs(endOut - it.endMs) <= 2_500L } ||
                        bOut.lufs >= avgLufsA - 0.8
                    val punchyEntryB = (bIn.drumEnergy >= 0.45 && bIn.lufs >= avgLufsB - 2.0) && keepsPlayingB(rawEntry) &&
                        !DjLyricMatcher.isMidVocal(incomingLyrics, rawEntry)
                    val relayEntryB = keepsPlayingB(rawEntry) && !DjLyricMatcher.isMidVocal(incomingLyrics, rawEntry)
                    if ((if (relay) relayEntryB else outVoc >= 0.38 && closingHookA && punchyEntryB) && !cutsEnd &&
                        refrainEnd == null &&
                        echoThrowHasRoomInB(djMode, incomingLyrics, rawEntry, tailThrow) &&
                        endOut <= durA && rawEntry + tailThrow + POST_ROLL_MS <= durB
                    ) {
                        val modeBonus = if (personality == MixPersonality.AdhdDynamic) 0.45 else 0.15
                        consider(
                            CandidatePair(
                                style = DjBridgeStyle.VocalCarryover,
                                cueOutStartMs = throwStart,
                                cueOutEndMs = endOut,
                                entryInMs = rawEntry,
                                transitionDurMs = throwPickup + tailThrow,
                                pickupMs = throwPickup,
                                silenceMs = 0L,
                                tempoRatio = 1.0,
                                outgoingTempoRatio = 1.0,
                                echoDelayMs = (beatB * 0.5).coerceIn(240.0, 540.0),
                                score = 6.15 + modeBonus + 0.75 * localHarm - fatigueCarry - edgeCost(endOut, rawEntry) -
                                    (if (relay) RELAY_SUNG_TAIL_COST * relaySungTail(incomingLyrics, rawEntry, tailThrow) else 0.0),
                                beatAligned = false,
                                stemRole = StemTransitionRole.VocalEchoThrowA,
                                phraseOutMs = endOut,
                                reason = if (relay) "Relevo por capas: A se queda en su voz con eco y B entra por capas"
                                else "Echo throw vocal IA de A flotando sobre entrada de B",
                            ),
                        )
                    }
                }

                // B2. `OutroLoopMix` (repite un compás ESTRICTAMENTE instrumental con groove de A en bucle mientras entra B a tempo)
                if (beatReliable && localHarm >= 0.45 && !pairTimbreShock && bOut.drumEnergy >= 0.45) {
                    val isLoopableBar = (bOut in structureA.loopableBars || (bOut.vocalRatio < 0.14 && bOut.vocalPresence < 0.14 && bOut.soloRisk < 0.42)) &&
                        bOut.vocalRatio < 0.16 && bOut.vocalPresence < 0.16 &&
                        !DjLyricMatcher.isMidVocal(outgoingLyrics, bOut.startMs)
                    val loopDual = DjTempoMatch.planDualTempo(bpmA, bpmB, 0.05, entryVocals)
                    if (isLoopableBar && loopDual != null && loopDual.totalStretchPct <= 7.5 &&
                        (bpmRel.octaveMultiplier == 1.0 || loopDual.totalStretchPct <= 5.5)
                    ) {
                        val barMsA = (4.0 * beatA).roundToLong().coerceIn(1_400L, 3_600L)
                        val loopCellStart = onGridStart(bOut.startMs, outMinMs, outMaxMs - barMsA, barsA, outgoingAudio)
                        val cellLyricRatio = DjLyricMatcher.vocalOccupancyRatio(outgoingLyrics, (loopCellStart - 250L).coerceAtLeast(0L), loopCellStart + barMsA + 250L)
                        val cellVocFree = (voiceA == null || voiceA.freeFrom((loopCellStart - 200L).coerceAtLeast(0L)) >= barMsA + 350L) &&
                            (cellLyricRatio == null || cellLyricRatio <= 0.02) &&
                            (vocalOverlapSections(outgoingVocals, loopCellStart, loopCellStart + barMsA)?.let { it < 0.05 } != false) &&
                            !DjLyricMatcher.isMidVocal(outgoingLyrics, loopCellStart) &&
                            !DjLyricMatcher.isMidVocal(outgoingLyrics, loopCellStart + barMsA / 2)
                        if (cellVocFree && loopCellStart + barMsA <= outLastSound && protectsChorus(loopCellStart, loopCellStart + barMsA, rawEntry)) {
                            val loopMixDur = when (personality) {
                                MixPersonality.ClubSession -> (barMsA * 6L).coerceIn(9_000L, 18_000L)
                                MixPersonality.AdhdDynamic -> (barMsA * 2L).coerceIn(4_500L, 7_500L)
                                MixPersonality.HybridElegant -> (barMsA * 3L).coerceIn(5_500L, 10_500L)
                            }
                            val beatEntry = snapEntry(rawEntry)
                            val kickA = kickAOf(loopCellStart, loopCellStart + barMsA)
                            val kickB = kickBOf(beatEntry, beatEntry + (loopMixDur * loopDual.ratioB).roundToLong())
                            if (kickA >= 0.40 && kickB >= DjTempoMatch.MIN_KICK_ON_BEAT &&
                                fitsInB(beatEntry, loopMixDur, loopDual.ratioB, loopDual.targetBpm) && phaseRoomB(beatEntry)
                            ) {
                                // Brilla especialmente cuando el hueco limpio sin voz antes de la siguiente estrofa es corto.
                                val freeA = voiceA?.freeFrom(loopCellStart) ?: 10_000L
                                val rescueBoost = if (freeA in barMsA..6_500L) 1.35 else 0.0
                                val clubLoopBonus = if (personality == MixPersonality.ClubSession) 1.50 else 0.0
                                val loopScore = 6.25 + clubLoopBonus + rescueBoost + 1.15 * localHarm + 0.8 * min(kickA, kickB) -
                                    entryPenalty - midClimaxPenalty - edgeCost(loopCellStart + barMsA, beatEntry) - fatigueLoop
                                consider(
                                    CandidatePair(
                                        style = DjBridgeStyle.OutroLoopMix,
                                        cueOutStartMs = loopCellStart,
                                        cueOutEndMs = loopCellStart + barMsA,
                                        entryInMs = beatEntry,
                                        transitionDurMs = loopMixDur,
                                        pickupMs = 0L,
                                        silenceMs = 0L,
                                        tempoRatio = loopDual.ratioB,
                                        outgoingTempoRatio = loopDual.ratioA,
                                        echoDelayMs = straightEchoMs(beatA),
                                        loopCellStartMs = loopCellStart,
                                        loopCellMs = barMsA,
                                        beatAligned = true,
                                        bassSwapFrac = 0.22f,
                                        stretchLimit = loopDual.totalStretchPct,
                                        score = loopScore,
                                        phraseOutMs = loopCellStart,
                                        reason = "Bucle de 1 compás de A + entrada a tempo (${"%.1f".format(loopDual.targetBpm)} BPM)",
                                    ),
                                )
                            }
                        }
                    }
                }

                // B2b. `OutroLoopMix` con bucle vocal/gancho IA para saltos grandes de tempo (>10 %):
                // repite 1 celda vocal del outro de A re-cuadrada al pulso de B mientras B abre con LPF hasta el drop.
                // Solo sobre entradas rítmicas de B (no sobre intros acústicas/melódicas suaves, que van mejor con respiro).
                if (stemsAvailable && !incomingFromStart && (globalDualTempo == null || stretchPct > 10.0) &&
                    !pairTimbreShock && bpmB > 20.0 && bOut.startMs >= outLastSound - 30_000L &&
                    rawEntry <= inFirstSound + 20_000L &&
                    bIn.drumEnergy >= 0.44 && (bOut.drumEnergy >= 0.40 || bOut.kickSteady >= 0.45)
                ) {
                    val beatB = 60_000.0 / bpmB
                    val cellMsA = (if (beatA >= 650.0) beatA * 2.0 else beatA * 4.0).roundToLong().coerceIn(1_100L, 3_200L)
                    val cellStart = onGridStart(bOut.startMs, outMinMs, outMaxMs - cellMsA, barsA, outgoingAudio)
                    val outVocCell = DjLyricMatcher.vocalOccupancyRatio(outgoingLyrics, cellStart, cellStart + cellMsA)
                        ?: vocalOverlapSections(outgoingVocals, cellStart, cellStart + cellMsA)
                        ?: bOut.effectiveVocal
                    if (outVocCell >= 0.25 && !DjLyricMatcher.isMidVocal(outgoingLyrics, cellStart) &&
                        !DjLyricMatcher.isMidVocal(incomingLyrics, rawEntry) &&
                        cellStart + cellMsA <= outLastSound &&
                        protectsChorus(cellStart, cellStart + cellMsA, rawEntry)
                    ) {
                        val loopMixDur = (4.0 * beatB * 3.0).roundToLong().coerceIn(5_500L, 11_000L)
                        val entryB = snapEntry(rawEntry)
                        if (entryB + loopMixDur + POST_ROLL_MS <= durB) {
                            val vocLoopScore = 5.65 +
                                0.85 * localHarm +
                                0.70 * bIn.drumEnergy -
                                0.45 * entryPenalty -
                                midClimaxPenalty -
                                edgeCost(cellStart + cellMsA, entryB) -
                                fatigueLoop
                            consider(
                                CandidatePair(
                                    style = DjBridgeStyle.OutroLoopMix,
                                    cueOutStartMs = cellStart,
                                    cueOutEndMs = cellStart + cellMsA,
                                    entryInMs = entryB,
                                    transitionDurMs = loopMixDur,
                                    pickupMs = 0L,
                                    silenceMs = 0L,
                                    tempoRatio = 1.0,
                                    outgoingTempoRatio = 1.0,
                                    echoDelayMs = (beatB * 0.5).coerceIn(220.0, 520.0),
                                    loopCellStartMs = cellStart,
                                    loopCellMs = cellMsA,
                                    beatAligned = false,
                                    stemRole = StemTransitionRole.VocalLoopAOverB,
                                    bassSwapFrac = 0.20f,
                                    score = vocLoopScore,
                                    phraseOutMs = cellStart,
                                    reason = "Bucle vocal IA de A al pulso de B + apertura LPF",
                                ),
                            )
                        }
                    }
                }

                // C. `FilterEcho` (pasa-altos suave 12 dB/oct + LPF apertura en B; eco a negra con estela sobre B cuando va a pulso y en armonía)
                val sameTempo = beatReliable && !DjTempoMatch.isStretched(bpmRel.ratioOutOverIn)
                val alignedEchoDur = (defaultMixDur * 0.85).roundToLong()
                    .coerceIn(4_500L, min(8_500L, max(4_500L, durA - bOut.startMs)))
                val alignedEchoStart = pastChorusTail(
                    onGridStart(bOut.startMs, outMinMs, outMaxMs - alignedEchoDur, barsA, outgoingAudio), outMaxMs - alignedEchoDur,
                )
                val alignedEchoEntry = snapEntry(rawEntry)
                var echoLimit = DjTempoMatch.MAX_STRETCH_INSTRUMENTAL_PCT
                val echoCanBeatMatch = beatReliable && phaseRoomB(alignedEchoEntry) && run {
                    val r = bpmRel.ratioOutOverIn
                    val span = (alignedEchoDur * r).roundToLong() + DjTempoMatch.returnGlideSourceMs(bpmA, r)
                    val voc = DjLyricMatcher.vocalOccupancyRatio(incomingLyrics, alignedEchoEntry, alignedEchoEntry + span)
                        ?: vocalOverlapSections(incomingVocals, alignedEchoEntry, alignedEchoEntry + span)
                        ?: bIn.effectiveVocal
                    echoLimit = DjTempoMatch.maxStretchPct(voc)
                    stretchPct <= echoLimit &&
                        fitsInB(alignedEchoEntry, alignedEchoDur, r) &&
                        kickAOf(alignedEchoStart, alignedEchoStart + alignedEchoDur) >= DjTempoMatch.MIN_KICK_ON_BEAT &&
                        kickBOf(alignedEchoEntry, alignedEchoEntry + (alignedEchoDur * r).roundToLong()) >=
                        DjTempoMatch.MIN_KICK_ON_BEAT
                }
                val echoRatioA = 1.0
                val echoRatioB = if (echoCanBeatMatch) bpmRel.ratioOutOverIn else 1.0
                val useBeatEcho = (echoCanBeatMatch || (sameTempo && bIn.drumEnergy < 0.30)) &&
                    !tandaChanged &&
                    localHarm >= 0.45 &&
                    (outgoingAudio?.bpmConfidence ?: 0.0) >= 0.45 &&
                    (outgoingAudio?.beatGrid?.size ?: 0) >= 8 &&
                    avgDrumA < 0.54
                val maxEchoDur = if (echoCanBeatMatch) 8_500L else 6_800L
                val echoDurFull = (defaultMixDur * (if (echoCanBeatMatch) 0.85 else 0.72)).roundToLong()
                    .coerceIn(4_500L, min(maxEchoDur, max(4_500L, durA - bOut.startMs)))
                val echoGrid = onGridStart(bOut.startMs, outMinMs, outMaxMs - echoDurFull, barsA, outgoingAudio)
                val echoStart = pastChorusTail(echoGrid, outMaxMs - echoDurFull)
                val echoEntry = if (echoCanBeatMatch) alignedEchoEntry else rawEntry
                val echoDur = voiceFit(echoStart, echoEntry, echoDurFull, if (echoCanBeatMatch) echoRatioB else 1.0, style = DjBridgeStyle.FilterEcho)
                val echoConsumedA = if (echoCanBeatMatch) (echoDur * echoRatioA).roundToLong() else echoDur
                val beatEcho = if (useBeatEcho) straightEchoMs(beatA) else 0.0
                val trueTimbreReason = zoneTimbreShock && pairTimbreShock
                val calmZoneFilterBoost = 1.30 * outLowIntensity + 0.65 * inCalmZone
                val echoBoost = (if (trueTimbreReason) 2.55 else 0.0) +
                    (if (tandaChanged) 1.25 else 0.0) +
                    (if (localHarm < 0.36) 1.35 else 0.0) +
                    (if (bpmRel.relDiffPct > 14.0 && entryVocals > 0.35) 0.70 else 0.0) +
                    calmZoneFilterBoost -
                    (if (pairTimbreShock && !zoneTimbreShock) 0.75 else 0.0)
                val echoScore = 4.35 +
                    echoBoost -
                    0.55 * exitPenalty -
                    midClimaxPenalty -
                    entryPenalty -
                    edgeCost(echoStart + echoConsumedA, echoEntry) -
                    fatigueEcho
                if (echoStart + echoConsumedA <= durA) consider(
                    CandidatePair(
                        style = DjBridgeStyle.FilterEcho,
                        cueOutStartMs = echoStart,
                        cueOutEndMs = echoStart + echoConsumedA,
                        entryInMs = echoEntry,
                        transitionDurMs = echoDur,
                        pickupMs = 0L,
                        silenceMs = 0L,
                        tempoRatio = if (echoCanBeatMatch) echoRatioB else 1.0,
                        outgoingTempoRatio = if (echoCanBeatMatch) echoRatioA else 1.0,
                        echoDelayMs = beatEcho,
                        score = echoScore,
                        beatAligned = echoCanBeatMatch,
                        stretchLimit = if (echoCanBeatMatch) echoLimit else null,
                        phraseOutMs = tailShiftedPhrase(bOut.startMs, echoGrid, echoStart),
                        reason = when {
                            useBeatEcho && trueTimbreReason -> "Filtro + eco a pulso para cambio de textura"
                            useBeatEcho -> "Filtro pasa-altos + eco a pulso"
                            trueTimbreReason -> "Filtro pasa-altos para cambio limpio de textura"
                            else -> "Filtro pasa-altos"
                        },
                    ),
                )

                // C2. `WashOutFade` (disolución atmosférica con eco + reverb + LPF entrada B: ideal para tempos lejanos o cambio de vibe)
                if (!incomingFromStart) {
                    val washDurFull = (defaultMixDur * 0.80).roundToLong().coerceIn(4_500L, min(8_000L, max(4_500L, durA - bOut.startMs)))
                    val washGrid = onGridStart(bOut.startMs, outMinMs, outMaxMs - washDurFull, barsA, outgoingAudio)
                    val washStart = pastChorusTail(washGrid, outMaxMs - washDurFull)
                    val washEntry = rawEntry
                    val washDur = voiceFit(washStart, washEntry, washDurFull, 1.0, style = DjBridgeStyle.WashOutFade)
                    val washFarTempoBonus = if (globalDualTempo == null || !beatReliable) 0.60 else 0.0
                    val washMoodBonus = 0.55 * outLowIntensity + 0.40 * inCalmZone
                    val washTimbrePenalty = if (zoneTimbreShock && pairTimbreShock) 1.35 else 0.0
                    val washScore = 3.60 +
                        washFarTempoBonus +
                        washMoodBonus +
                        0.45 * (1.0 - harshDiff).coerceIn(0.0, 1.0) -
                        washTimbrePenalty -
                        0.55 * exitPenalty -
                        midClimaxPenalty -
                        entryPenalty -
                        edgeCost(washStart + washDur, washEntry) -
                        fatigueWash
                    if (washStart + washDur <= durA) consider(
                        CandidatePair(
                            style = DjBridgeStyle.WashOutFade,
                            cueOutStartMs = washStart,
                            cueOutEndMs = washStart + washDur,
                            entryInMs = washEntry,
                            transitionDurMs = washDur,
                            pickupMs = 0L,
                            silenceMs = 0L,
                            tempoRatio = 1.0,
                            echoDelayMs = straightEchoMs(beatA),
                            score = washScore,
                            phraseOutMs = tailShiftedPhrase(bOut.startMs, washGrid, washStart),
                            reason = if (washFarTempoBonus > 0.0) "Eco atmosférico para salto de tempo limpio" else "Desvanecido atmosférico con eco y reverb",
                        ),
                    )
                    // C3. Silencio breve de incertidumbre + intro icónica filtrada (saltos de tempo/estilo con cierre tranquilo en A)
                    if ((globalDualTempo == null || stretchPct > 10.0) &&
                        bOut.startMs >= outLastSound - 20_000L &&
                        bOut.drumEnergy < 0.46 &&
                        (outLowIntensity >= 0.35 || bOut.lufs <= avgLufsA - 1.5) &&
                        rawEntry <= inFirstSound + 12_000L &&
                        bIn.lufs >= avgLufsB - 6.0 &&
                        !DjLyricMatcher.isMidVocal(incomingLyrics, rawEntry)
                    ) {
                        val suspenseSil = (beatA * 1.15).roundToLong().coerceIn(500L, 850L)
                        val fadeOutLen = 1_600L.coerceAtMost(max(900L, outLastSound - washStart))
                        val introOpenLen = 2_400L
                        val suspenseDur = fadeOutLen + suspenseSil + introOpenLen
                        val susStart = onGridStart(bOut.startMs, outMinMs, outMaxMs - fadeOutLen, barsA, outgoingAudio)
                        val cleanAEnd = voiceA == null || voiceA.freeFrom(susStart) >= fadeOutLen + 200L
                        if (cleanAEnd && susStart + fadeOutLen <= durA && rawEntry + introOpenLen + POST_ROLL_MS <= durB) {
                            val nearEndBoost = if (susStart >= outLastSound - 12_000L) 1.05 else 0.40
                            val iconicIntroBoost = if (bIn.drumEnergy in 0.16..0.48) 0.75 else 0.20
                            val susScore = 5.75 +
                                nearEndBoost +
                                iconicIntroBoost +
                                0.55 * outLowIntensity -
                                0.45 * exitPenalty -
                                midClimaxPenalty -
                                0.50 * entryPenalty -
                                edgeCost(susStart + fadeOutLen, rawEntry) -
                                fatigueWash
                            consider(
                                CandidatePair(
                                    style = DjBridgeStyle.WashOutFade,
                                    cueOutStartMs = susStart,
                                    cueOutEndMs = susStart + fadeOutLen,
                                    entryInMs = rawEntry,
                                    transitionDurMs = suspenseDur,
                                    pickupMs = fadeOutLen,
                                    silenceMs = suspenseSil,
                                    tempoRatio = 1.0,
                                    echoDelayMs = straightEchoMs(beatA),
                                    score = susScore,
                                    phraseOutMs = susStart,
                                    reason = "Silencio de incertidumbre (${suspenseSil} ms) + intro filtrada",
                                ),
                            )
                        }
                    }
                }

                // D. `SmartFade` (fundido musical cálido con bloqueo de fase dual opcional)
                val fadeDualCand = if (beatReliable) DjTempoMatch.planDualTempo(bpmA, bpmB, exitVocals, entryVocals) else null
                val fadeTempoClose = fadeDualCand != null
                val fadeBothDrums = avgDrumA >= 0.28 && avgDrumB >= 0.28
                val localCalmPair = bOut.drumEnergy < 0.30 || bIn.drumEnergy < 0.30 ||
                    (outLowIntensity >= 0.45 && inCalmZone >= 0.35)
                val maxFadeDur = 7_500L
                val fadeDurFull = (if (fadeTempoClose) (defaultMixDur * 0.80).roundToLong() else (defaultMixDur * 0.72).roundToLong())
                    .coerceIn(4_000L, min(maxFadeDur, max(4_000L, durA - bOut.startMs)))
                val fadeGrid = onGridStart(bOut.startMs, outMinMs, outMaxMs - fadeDurFull, barsA, outgoingAudio)
                val fadeStart = pastChorusTail(fadeGrid, outMaxMs - fadeDurFull)
                val fadeEntry = if (fadeTempoClose) snapEntry(rawEntry) else rawEntry
                val fadeDur = voiceFit(fadeStart, fadeEntry, fadeDurFull, fadeDualCand?.ratioB ?: 1.0)
                val fadeOutVoc = DjLyricMatcher.vocalOccupancyRatio(outgoingLyrics, fadeStart, fadeStart + fadeDur)
                    ?: vocalOverlapSections(outgoingVocals, fadeStart, fadeStart + fadeDur) ?: bOut.effectiveVocal
                var fadeRatioA = 1.0
                var fadeRatioB = 1.0
                var fadeLimit = DjTempoMatch.MAX_STRETCH_INSTRUMENTAL_PCT
                val fadeLock = fadeDualCand != null && localHarm >= 0.36 && phaseRoomB(fadeEntry) && run {
                    val estDual = fadeDualCand
                    val estSpanB = DjTempoMatch.lockedCrossSourceMs(fadeDur, estDual.targetBpm, estDual.ratioB)
                    val voc = DjLyricMatcher.vocalOccupancyRatio(incomingLyrics, fadeEntry, fadeEntry + estSpanB)
                        ?: vocalOverlapSections(incomingVocals, fadeEntry, fadeEntry + estSpanB)
                        ?: bIn.effectiveVocal
                    val dualF = DjTempoMatch.planDualTempo(bpmA, bpmB, fadeOutVoc, voc) ?: return@run false
                    fadeRatioA = dualF.ratioA
                    fadeRatioB = dualF.ratioB
                    fadeLimit = DjTempoMatch.maxDualStretchPct(fadeOutVoc, voc)
                    val spanB = DjTempoMatch.lockedCrossSourceMs(fadeDur, dualF.targetBpm, fadeRatioB)
                    fadeEntry + spanB + POST_ROLL_MS + 1_500L <= durB &&
                        fadeStart + (fadeDur * fadeRatioA).roundToLong() <= durA &&
                        kickAOf(fadeStart, fadeStart + (fadeDur * fadeRatioA).roundToLong()) >= DjTempoMatch.MIN_KICK_ON_BEAT &&
                        kickBOf(fadeEntry, fadeEntry + (fadeDur * fadeRatioB).roundToLong()) >=
                        DjTempoMatch.MIN_KICK_ON_BEAT
                }
                val fadeConsumedA = if (fadeLock) (fadeDur * fadeRatioA).roundToLong() else fadeDur
                val naturalDecayOutro = !incomingFromStart && fadeStart >= outLastSound - 28_000L &&
                    (bOut.drumEnergy < avgDrumA - 0.14 || bOut.lufs < avgLufsA - 2.0)
                val calmBonus = (if (avgDrumA < 0.32 || avgDrumB < 0.32) 1.35 else 0.0) +
                    1.50 * outLowIntensity +
                    0.95 * inCalmZone +
                    (if (naturalDecayOutro) 0.95 else 0.0)
                val closeDrumFadePenalty = if (!fadeLock && pairMayBeatMatch && fadeBothDrums && !localCalmPair) 2.35 else 0.0
                val textureMatch = (1.0 - harshDiff).coerceIn(0.0, 1.0)
                val harmClashFadePenalty = if (localHarm < 0.30 && fadeBothDrums) 0.65 else 0.0
                val dualVocalPenalty = if (exitVocals > 0.30 && entryVocals > 0.30) 2.0 * min(exitVocals, entryVocals) else 0.0
                val fadeScore = 4.65 +
                    calmBonus +
                    0.85 * localHarm +
                    0.65 * textureMatch -
                    closeDrumFadePenalty -
                    harmClashFadePenalty -
                    dualVocalPenalty -
                    midClimaxPenalty -
                    0.65 * exitPenalty -
                    entryPenalty -
                    (if (tandaChanged) 1.6 else 0.0) -
                    (if (pairTimbreShock) 2.2 else 0.0) -
                    (if (zoneTimbreShock) 1.5 else 0.0) -
                    edgeCost(fadeStart + fadeConsumedA, fadeEntry) -
                    fatigueFade
                if (fadeStart + fadeConsumedA <= durA) consider(
                    CandidatePair(
                        style = DjBridgeStyle.SmartFade,
                        cueOutStartMs = fadeStart,
                        cueOutEndMs = fadeStart + fadeConsumedA,
                        entryInMs = fadeEntry,
                        transitionDurMs = fadeDur,
                        pickupMs = 0L,
                        silenceMs = 0L,
                        tempoRatio = if (fadeLock) fadeRatioB else 1.0,
                        outgoingTempoRatio = if (fadeLock) fadeRatioA else 1.0,
                        echoDelayMs = 320.0,
                        score = fadeScore,
                        beatAligned = fadeLock,
                        stretchLimit = if (fadeLock) fadeLimit else null,
                        phraseOutMs = tailShiftedPhrase(bOut.startMs, fadeGrid, fadeStart),
                        reason = if (fadeLock) "Fundido musical suave a tempo" else "Fundido musical suave",
                    ),
                )
            }
        }

        // Tiempos del corte con eco (al drop o al final de una frase): un beat de arranque, 3–4 beats de eco y respiro.
        val bpmEff = when {
            bpmA <= 20.0 -> 120.0
            bpmA < 85.0 -> bpmA * 2.0
            bpmA > 168.0 -> bpmA * 0.5
            else -> bpmA
        }
        val effBeatA = 60_000.0 / bpmEff
        // Hueco del corte: 2 pulsos (antes 3–4 y hasta 2,7 s: 1 s de aire muerto, «feo y brusco» según Iago, 11/12). El eco y el
        // riser de B lo llenan (`renderEnergyDropCut`). Si B entra casi desde su principio no hay riser que lo llene: 1 pulso.
        val gapBeats = 2.0
        val preDropGap = (effBeatA * 0.5).roundToLong().coerceIn(180L, 460L)
        val gapEchoMs = (effBeatA * gapBeats).roundToLong().coerceIn(800L, 1_400L)
        fun gapFor(entryMs: Long) = if (entryMs < 1_000L) (effBeatA * 1.25).roundToLong().coerceIn(550L, 900L) else gapEchoMs
        val pickup = effBeatA.roundToLong().coerceIn(380L, 750L)
        val echoStepMs = (effBeatA * (if (bpmEff > 126.0) 2.0 else 1.0)).coerceIn(380.0, 950.0)
        // Lo que A baja antes del corte (el renderer: ~0,75 pulsos). Votos del 11/12 («cortan el romance»): A bajaba encima
        // de su última palabra. Ahora la bajada empieza [EXIT_RING_MS] después de ella; si no cabe ni [MIN_EXIT_FADE_MS], no
        // se corta ahí.
        val exitFadeDefault = DjBridgeRenderer.defaultExitFadeMs(bpmA, pickup)

        // B. `EnergyDropCut`: A sube hacia un estribillo/drop y, justo cuando iba a caer, se calla (eco amplio a pulso
        // + respiro de tensión) y entra el riser de B hasta el drop de B. Nunca cortar palabras, frases ni en mitad de estribillo.
        run {
            val dropsA = liftBars(barsA, outMinMs + 2_500L, outMaxMs)
            // A clean instrumental break is also a musical place to release A into a strong opening in B.
            val allBarsA = outgoingAudio?.bars.orEmpty()
            val breaksA = if (beatReliable && (!isDjSession || adhd)) allBarsA.indices.drop(1).mapNotNull { i ->
                val before = allBarsA[i - 1]
                val after = allBarsA[i]
                val lufsDrop = before.lufs - after.lufs
                val drumDrop = before.drumEnergy - after.drumEnergy
                // Un compás flojo suelto es un redoble, no un descanso (Where Have You Been → DJ Got Us…, 11/12: nota 1).
                val lasts = allBarsA.getOrNull(i + 1)?.let { next ->
                    before.lufs - next.lufs >= 1.5 && before.drumEnergy - next.drumEnergy >= 0.12
                } ?: true
                (after.startMs to (0.4 + 0.1 * lufsDrop).coerceAtMost(0.95)).takeIf {
                    lasts && after.startMs in (outMinMs + 2_500L)..outMaxMs && before.endMs == after.startMs &&
                        dropsA.none { (lift) -> lift.startMs == after.endMs } &&
                        before.vocalRatio < 0.24 && after.vocalRatio < 0.24 &&
                        before.kickOnBeat >= DjTempoMatch.MIN_KICK_ON_BEAT &&
                        before.drumEnergy >= 0.48 && lufsDrop >= 2.0 && drumDrop >= 0.18
                }
            }.toMap() else emptyMap()
            val dropExits = dropsA + barsA.mapNotNull { bar -> breaksA[bar.startMs]?.let { bar to it } }
            val dropsB = candidatesB.filter { bIn ->
                bIn.drumEnergy >= 0.36 && bIn.lufs >= avgLufsB - 1.5 &&
                    (rise(barsB, bIn).first >= 0.9 || bIn.drumEnergy >= 0.48 || bIn.kickSteady >= 0.55)
            }
            for ((barA, liftA) in dropExits) {
                val atBreak = barA.startMs in breaksA
                val dropAt = snapToBeat(barA.startMs, outgoingAudio, outMinMs + 2_000L, outMaxMs)
                val earliestCut = if (atBreak) dropAt else dropAt - preDropGap
                // A acaba su última palabra antes de bajar: el corte puede retrasarse hasta el golpe del drop (nunca dentro
                // de él ni sobre la palabra siguiente) para que quepa la bajada entera.
                val lastSung = DjLyricMatcher.lastSungEndBefore(outgoingLyrics, earliestCut)
                val latestCut = min(dropAt, (DjLyricMatcher.nextSungStartFrom(outgoingLyrics, earliestCut) ?: Long.MAX_VALUE) - 30L)
                val cutMs = if (lastSung == null || atBreak) earliestCut
                    else (lastSung + EXIT_RING_MS + exitFadeDefault).coerceIn(earliestCut, max(earliestCut, latestCut))
                val exitFade = if (lastSung == null) exitFadeDefault else min(exitFadeDefault, cutMs - lastSung - EXIT_RING_MS)
                if (exitFade < MIN_EXIT_FADE_MS) continue
                val gapMs = if (atBreak) (effBeatA * 2.0).roundToLong().coerceIn(750L, 1_150L) else gapEchoMs
                val prevA = barsA.getOrNull(barsA.indexOf(barA) - 1) ?: barA
                val (dlA, ddA) = rise(barsA, barA)

                // Nunca cortar en mitad de un estribillo ni partiendo palabras o versos sin respiro.
                val secAtCut = outgoingVocals.firstOrNull { cutMs in (it.startMs + 250L)..(it.endMs - 250L) }
                if (secAtCut?.isChorus == true) continue
                val preChorusIntoChorus = outgoingVocals.any { it.isChorus && it.startMs in (cutMs - 120L)..(dropAt + 2_200L) }
                // A no se va si iba a seguir cantando enseguida el mismo verso: la frase sigue y el corte la deja a medias,
                // aunque no parta ninguna palabra (EoO → NUEVAYoL, 12/12 por la tarde: «corta la letra»; el «eo» acaba a
                // 150,0 s, el drop cae a 150,6 y «Tú y yo 'tamo envuelto' en el bellaqueo» empieza a 151,0). Como en las
                // salidas de siempre, hace falta una pausa de [VOICE_GAP_A_MS]; si lo que viene es el estribillo, no: callarse
                // justo antes de caer en él es el corte en drop.
                if (!preChorusIntoChorus && lastSung != null &&
                    (DjLyricMatcher.nextSungStartFrom(outgoingLyrics, cutMs) ?: Long.MAX_VALUE) - lastSung < VOICE_GAP_A_MS
                ) continue
                if (DjLyricMatcher.cutsWordOrPhrase(outgoingLyrics, cutMs, allowChorusSeam = preChorusIntoChorus && !atBreak)) continue
                if (atBreak && (secAtCut != null ||
                        (DjLyricMatcher.vocalOccupancyRatio(outgoingLyrics, cutMs - pickup, cutMs) ?: 0.0) > 0.05)) continue
                if (secAtCut != null) {
                    val nearSecEnd = cutMs >= secAtCut.endMs - 1_400L && (dlA >= 1.5 || ddA >= 0.14)
                    if (outgoingLyrics == null || (!preChorusIntoChorus && !nearSecEnd)) continue
                }

                // Sin letra ni estructura vocal conocida: exigir una subida clara sin voz densa encima.
                val blindNoLyrics = outgoingLyrics == null && outgoingVocals.isEmpty()
                if (blindNoLyrics && !atBreak) {
                    if (dlA < 1.6 && ddA < 0.14) continue
                    if (prevA.vocalRatio >= 0.35 || (prevA.vocalRatio >= 0.30 && barA.vocalRatio >= 0.28)) continue
                }
                val blindVocalRisk = blindNoLyrics && (prevA.vocalRatio >= 0.27 || barA.vocalRatio >= 0.30)
                val blindSoftBumpPenalty = if (blindNoLyrics && liftA < 0.42) 1.4 else 0.0
                val adhdBonus = when {
                    !adhd -> 0.0
                    preChorusIntoChorus -> 0.65
                    !blindNoLyrics -> 0.50
                    liftA >= 0.55 && prevA.vocalRatio < 0.27 && barA.vocalRatio < 0.27 -> 0.55
                    else -> 0.0
                }
                for (bIn in dropsB) {
                    val entryMs = if (isDjSession) snapEntry(bIn.startMs.coerceIn(inMinMs, inMaxMs)) else inMinMs
                    if (DjLyricMatcher.isMidVocal(incomingLyrics, entryMs) || !keepsPlayingB(entryMs)) continue
                    if (atBreak && (bIn.drumEnergy < 0.55 || bIn.kickOnBeat < DjTempoMatch.MIN_KICK_ON_BEAT ||
                            incomingAudio?.nearestBeatMs(entryMs)?.let { abs(it - entryMs) <= 100.0 } != true)) continue
                    val lufsJump = abs((if (atBreak) prevA.lufs else barA.lufs) - bIn.lufs)
                    if (lufsJump > 5.5) continue
                    val gapB = if (atBreak) gapMs else gapFor(entryMs)
                    val liftB = rise(barsB, bIn).first
                    val recentCut = hasRecentCut(recentStyles)
                    val farTempoDropBonus = if (!recentCut && (globalDualTempo == null || stretchPct > 9.0)) 1.15 else 0.0
                    val strongDropB = liftB >= 1.5 || bIn.drumEnergy >= 0.55
                    val score = 6.25 +
                        1.6 * liftA +
                        liftB.coerceIn(0.0, 5.0) * 0.40 +
                        1.1 * bIn.drumEnergy +
                        adhdBonus +
                        farTempoDropBonus +
                        (if (preChorusIntoChorus) 0.40 else 0.0) +
                        (if (tandaChanged) 0.35 else 0.0) +
                        (if (beatReliable) 0.25 else -0.7) -
                        (if (recentCut) 0.90 else 0.0) -
                        (if (blindVocalRisk) 2.4 else 0.0) -
                        blindSoftBumpPenalty -
                        1.2 * prevA.soloRisk -
                        (if (hasTimbreShock(prevA, bIn)) 0.9 else 0.0) -
                        lufsJump * 0.18 -
                        edgeCost(dropAt, entryMs, relaxEntryB = strongDropB) -
                        fatigueDrop
                    consider(
                        CandidatePair(
                            style = DjBridgeStyle.EnergyDropCut,
                            cueOutStartMs = (cutMs - pickup).coerceAtLeast(outMinMs),
                            cueOutEndMs = cutMs,
                            entryInMs = entryMs,
                            transitionDurMs = pickup + gapB + 750L,
                            pickupMs = pickup,
                            silenceMs = gapB,
                            tempoRatio = 1.0,
                            echoDelayMs = echoStepMs,
                            score = score,
                            phraseOutMs = dropAt,
                            exitFadeMs = if (exitFade < exitFadeDefault) exitFade else 0L,
                            lastWordAMs = lastSung ?: -1L,
                            reason = if (atBreak) "Corte en el descanso instrumental + entrada al pulso"
                                else "Corte con ecos a pulso + respiro (${gapB} ms) y riser al drop",
                        ),
                    )
                }
            }
        }

        // E. `DropSwap` (subida/buildup de A cortando en el downbeat hacia un drop/impacto fuerte de B a tempo dual)
        if (beatReliable && globalDualTempo != null) {
            val swapPickup = (4.0 * beatA).roundToLong().coerceIn(1_600L, 3_400L)
            val swapTail = 1_800L
            for ((barA, liftA) in liftBars(barsA, outMinMs + swapPickup, outMaxMs)) {
                val cutMs = snapToBeat(barA.startMs, outgoingAudio, outMinMs + swapPickup, outMaxMs)
                if (outgoingVocals.any { it.isChorus && cutMs in (it.startMs + 250L)..(it.endMs - 250L) }) continue
                val preChorusIntoChorus = outgoingVocals.any { it.isChorus && it.startMs in (cutMs - 120L)..(cutMs + 2_200L) }
                if (preChorusIntoChorus) continue // pre-estribillo hacia estribillo pertenece a `EnergyDropCut`
                if (DjLyricMatcher.cutsWordOrPhrase(outgoingLyrics, cutMs)) continue
                for (bIn in candidatesB.filter { it.drumEnergy >= 0.55 && it.lufs >= avgLufsB - 2.5 && it.lufs >= barA.lufs - 3.5 && it.kickOnBeat >= DjTempoMatch.MIN_KICK_ON_BEAT }) {
                    val rawEntry = if (incomingFromStart) inMinMs else bIn.startMs.coerceIn(inMinMs, inMaxMs)
                    val dropEntry = snapEntry(rawEntry)
                    if (DjLyricMatcher.isMidVocal(incomingLyrics, dropEntry) || !keepsPlayingB(dropEntry)) continue
                    val dropStrength = maxOf(
                        structureB.buildupDrops.filter { abs(it.dropStartMs - dropEntry) <= 2_500L }.maxOfOrNull { it.strength } ?: 0.0,
                        rise(barsB, bIn).first.coerceIn(0.0, 4.0) / 4.0,
                    )
                    if (dropStrength < 0.45 && bIn.drumEnergy < 0.62) continue
                    val dualS = DjTempoMatch.planDualTempo(bpmA, bpmB, barA.effectiveVocal, bIn.effectiveVocal) ?: continue
                    val localHarmS = DjHarmonic.localHarmonicCompatibility(barA, bIn, outgoingAudio, incomingAudio)
                    if (localHarmS < 0.38 || !fitsInB(dropEntry, swapTail, dualS.ratioB, dualS.targetBpm) || !phaseRoomB(dropEntry)) continue
                    val aConsumed = (swapPickup * dualS.ratioA).roundToLong()
                    val cueStart = (cutMs - aConsumed).coerceAtLeast(outMinMs)
                    if (cueStart >= cutMs - 800L) continue
                    val personalityBonus = when (personality) {
                        MixPersonality.AdhdDynamic -> 0.65
                        MixPersonality.ClubSession -> 1.35
                        MixPersonality.HybridElegant -> 0.15
                    }
                    consider(
                        CandidatePair(
                            style = DjBridgeStyle.DropSwap,
                            cueOutStartMs = cueStart,
                            cueOutEndMs = cutMs,
                            entryInMs = dropEntry,
                            transitionDurMs = (cutMs - cueStart) + swapTail,
                            pickupMs = (cutMs - cueStart),
                            silenceMs = 0L,
                            tempoRatio = dualS.ratioB,
                            outgoingTempoRatio = dualS.ratioA,
                            echoDelayMs = echoStepMs,
                            beatAligned = true,
                            stretchLimit = dualS.totalStretchPct,
                            phraseOutMs = cutMs,
                            score = 5.15 + personalityBonus + 1.2 * liftA + 1.1 * dropStrength + 0.7 * localHarmS -
                                edgeCost(cutMs, dropEntry) - fatigueSwap,
                            reason = "Cambio en drop a tempo (${"%.1f".format(dualS.targetBpm)} BPM)",
                        ),
                    )
                }
            }
        }

        // F. `BrakeCut` (frenazo de vinilo corto en hueco sin voz tras fin de frase — en DJ ADHD, Club con golpe fuerte,
        // o en DJ Normal cuando ambas letras comparten gancho/remix hacia una entrada potente)
        val sharedRemixHook = outgoingLyrics != null && incomingLyrics != null && run {
            val outWords = extractRemixHookWords(outgoingLyrics.lines.takeLast(12))
            val inWords = extractRemixHookWords(incomingLyrics.lines.take(12))
            outWords.intersect(inWords).size >= 2
        }
        val brakeAllowedHere = personality == MixPersonality.AdhdDynamic ||
            personality == MixPersonality.ClubSession ||
            sharedRemixHook
        if (!incomingFromStart && brakeAllowedHere && outgoingLyrics != null &&
            !hasRecentCut(recentStyles) && !vinylRecently && voiceA != null
        ) {
            val brakeDur = (effBeatA * 1.25).roundToLong().coerceIn(340L, 680L)
            val silenceAfterBrake = 35L
            val brakeStartPoints = (
                sectionsA.map { it.endMs + SongSections.VOCAL_TAIL_MS } +
                    voiceA.gapStarts(outMinMs, outMaxMs - brakeDur, brakeDur + 120L, VOICE_END_GAP_MS)
                ).distinct()
                .filter { s ->
                    s in outMinMs..(outMaxMs - brakeDur) &&
                        !DjLyricMatcher.isMidVocal(outgoingLyrics, s) &&
                        voiceA.freeFrom(s) >= brakeDur &&
                        protectsChorus(s, s + brakeDur, inMinMs)
                }
            val brakeTargetB = candidatesB.filter { !DjLyricMatcher.isMidVocal(incomingLyrics, it.startMs) && (it.drumEnergy >= 0.42 || voiceB?.startsAt(it.startMs) == true) }
            val topStartA = brakeStartPoints.minByOrNull { abs(it - (if (adhd) outgoingAdhd?.fadeOutStartMs ?: outMaxMs else outLastSound)) }
            val topInB = brakeTargetB.maxByOrNull { it.drumEnergy - it.effectiveVocal * 0.6 }
            if (topStartA != null && topInB != null) {
                val entryMs = snapEntry(topInB.startMs.coerceIn(inMinMs, inMaxMs))
                val entryClean = !DjLyricMatcher.isMidVocal(incomingLyrics, entryMs) && keepsPlayingB(entryMs) &&
                    (voiceB == null || voiceB.freeFrom(entryMs) >= 350L || voiceB.startsAt(entryMs))
                if (entryClean && protectsChorus(topStartA, topStartA + brakeDur, entryMs)) {
                    val personalityBonus = when (personality) {
                        MixPersonality.AdhdDynamic -> 0.85
                        MixPersonality.ClubSession -> 0.30
                        MixPersonality.HybridElegant -> 0.10
                    }
                    val farTempoBonus = if (globalDualTempo == null || !beatReliable) 0.75 else 0.0
                    val punchyB = if (topInB.drumEnergy >= 0.60) 0.55 else 0.0
                    val remixBonus = if (sharedRemixHook) 2.2 else 0.0
                    consider(
                        CandidatePair(
                            style = DjBridgeStyle.BrakeCut,
                            cueOutStartMs = topStartA,
                            cueOutEndMs = topStartA + brakeDur,
                            entryInMs = entryMs,
                            transitionDurMs = brakeDur + silenceAfterBrake + 350L,
                            pickupMs = brakeDur,
                            silenceMs = silenceAfterBrake,
                            brakeDurationMs = brakeDur,
                            tempoRatio = 1.0,
                            echoDelayMs = echoStepMs,
                            phraseOutMs = topStartA,
                            score = 4.35 + personalityBonus + farTempoBonus + punchyB + remixBonus - edgeCost(topStartA + brakeDur, entryMs) - fatigueBrake,
                            reason = if (sharedRemixHook) "Frenazo de vinilo en continuación de frase (${brakeDur} ms)"
                                else "Frenazo de vinilo al cerrar frase (${brakeDur} ms)",
                        ),
                    )
                }
            }
        }

        // If the segment/window contains no clean candidate, wait until a whole chorus has finished.
        // Include section ends explicitly: pruning to ten quiet bars can otherwise discard every safe exit.
        val fallbackDur = 6_000L.coerceAtMost(durA)
        // DJ rápido: antes los límites de frase (B en su entrada prevista, A tras acabar un bloque), y fuera de la
        // ventana también: mejor salir algo tarde que no mezclar y oír la canción entera hasta el final.
        val minFallback = if (adhd) 2_000L else MIN_FALLBACK_FADE_MS
        val liveEntryBarsB = if (incomingFromStart) emptyList() else barsB
            .filter { it.startMs in inMinMs..inMaxMs && (it.lufs >= avgLufsB - 7.0 || it.drumEnergy >= 0.16) }
            .take(4)
            .map { it.startMs }
        val entryOptions = (phraseB.filter { it in inMinMs..inMaxMs }.sortedBy { abs(it - (incomingAdhd?.startMs ?: it)) } +
            liveEntryBarsB +
            listOf(inMinMs) + sectionsB.filter { it.isChorus }.flatMap { listOf(it.startMs, it.endMs + SongSections.VOCAL_TAIL_MS) } +
            listOfNotNull(inMaxMs.takeIf { adhd }))
            .distinct()
            .filter { it in inMinMs..inMaxMs && sectionsB.none { s -> s.isChorus && it > s.startMs && it < s.endMs } }
            .let { opts ->
                if (incomingFromStart || avgLufsB <= -24.0) opts
                else opts.sortedBy { pos ->
                    val b = nearestBar(barsB, pos)
                    if (b.lufs < avgLufsB - 7.0 && b.drumEnergy < 0.16) 1 else 0
                }
            }
        // Mejor una por la que B no entre cantando ni con el respaldo más corto.
        val fallbackEntry = entryOptions.firstOrNull {
            voiceB == null || voiceB.freeFrom(it) + VOICE_SLACK_MS >= (minFallback * B_QUIET_SHARE).roundToLong()
        } ?: entryOptions.firstOrNull()
            // Toda la ventana cae dentro de un estribillo de B (su trozo empieza a mitad de uno): se entra en el borde más
            // cercano (su inicio o su final) aunque quede fuera. Antes no había mezcla y el aviso de la cola desaparecía
            // (medido el 17/11 en DJ rápido, dos veces en 15 min).
            // Solo en DJ rápido (en listas normales B empieza por el principio); antes los bordes que dejan un trozo
            // entero de B (≥ 70 s), y solo si no hay, los que dejan al menos 20 s.
            ?: sectionsB.takeIf { adhd }.orEmpty().filter { it.isChorus }
                .flatMap { listOf(it.startMs, it.endMs + SongSections.VOCAL_TAIL_MS) }
                .filter { it >= inFirstSound && it <= durB - 20_000L && sectionsB.none { s -> s.isChorus && it > s.startMs && it < s.endMs } }
                .sortedWith(compareBy({ it > durB - ADHD_MIN_B_LEFT_MS }, { abs(it - (incomingAdhd?.startMs ?: inMinMs)) }))
                .firstOrNull()
        // Si tras el último bloque protegido de A no caben los 6 s (estribillo hasta pocos segundos del final, medido en
        // listas y en reguetón del DJ normal: «sin mezcla» y cambio seco), un fundido más corto sobre la cola instrumental,
        // de al menos [MIN_FALLBACK_FADE_MS] y sin pisar nada protegido. Solo mientras A sigue sonando.
        // En rápido, un estribillo puede acabar un poco después de la ventana. Darle margen aún permite salir antes
        // del final de la pista, pero una salida alternativa que ya eligió el trozo tiene su propia ventana.
        val fallbackEnd = if (adhd && outgoingAdhd != null && outgoingAdhd.endMs < durA) {
            val limit = if (outgoingAdhd.fallbackExit) outMaxMs else max(outMaxMs, outgoingAdhd.endMs + ADHD_FALLBACK_OUT_LATE_MS)
            min(durA - AdhdPlanner.FALLBACK_END_MARGIN_MS, limit)
        } else durA
        fun fallbackLen(start: Long): Long = min(fallbackDur, fallbackEnd - start)
        // Entradas de B por las que no entra cantando (además de las de antes, los huecos de su voz en la ventana): antes el
        // respaldo entraba siempre por la misma y en ~1/4 de las mezclas B entraba a mitad de una frase.
        val quietEntries = (entryOptions + voiceEntriesB).distinct().filter { e ->
            e in inMinMs..inMaxMs && sectionsB.none { s -> s.isChorus && e > s.startMs && e < s.endMs } &&
                (voiceB == null || voiceB.freeFrom(e) >= QUIET_ENTRY_MS || voiceB.startsAt(e))
        }.sortedBy { voiceB?.startsAt(it) == true && voiceB.freeFrom(it) < QUIET_ENTRY_MS }
        /**
         * El respaldo desde [start]: (duración, entrada de B), acortado para que A no cante mientras aún se oye y, si se
         * puede, por una entrada de B sin voz; null si A canta aunque sea con el mínimo.
         */
        fun cleanFit(start: Long, maxLen: Long = fallbackLen(start)): Pair<Long, Long>? {
            val base = fallbackEntry ?: return null
            var withVoiceB: Pair<Long, Long>? = null
            for (entry in quietEntries + base) {
                val len = voiceFit(start, entry, maxLen, 1.0, minFallback)
                if (len < min(fallbackDur, minFallback)) continue
                val (a, b) = voiceClash(start, entry, len, 1.0)
                if (a) continue
                if (!b) return len to entry
                if (withVoiceB == null) withVoiceB = len to entry
            }
            return withVoiceB
        }
        fun usable(start: Long, len: Long, entry: Long?): Boolean = start >= outMinMs && start <= outLastSound - 1_500L &&
            entry != null && protectsChorus(start, start + len, entry)
        // Además de los límites de frase y los finales de bloque, el final de cada frase cantada de A (por sus palabras):
        // los huecos de voz que no separan bloques también son salidas si cabe el fundido.
        val startOptions = (phraseA.filter { it >= outMinMs && !inSection(sectionsA, it) } +
            listOf(outMinMs, (outMaxMs - fallbackDur).coerceAtLeast(outMinMs)) +
            listOfNotNull(outgoingAdhd?.fadeOutStartMs.takeIf { adhd }) +
            sectionsA.map { it.endMs + SongSections.VOCAL_TAIL_MS } +
            voiceA?.endsIn(outMinMs, fallbackEnd).orEmpty().map { it + VOICE_END_GAP_MS }).distinct()
        // Mejor con los 6 s enteros; entre iguales, DJ rápido el primero (sale de su trozo cuanto antes) y el resto el más
        // cercano al final de A (antes era el primero de la ventana: hasta 75 s antes del final en DJ normal).
        // (inicio, duración, entrada de B)
        val fallbackOrder = compareBy<Triple<Long, Long, Long>>({ it.second < fallbackDur }, { if (adhd) it.first else abs(outLastSound - fallbackDur - it.first) })
        val cleanWindow = startOptions
            .mapNotNull { s -> cleanFit(s)?.let { (len, entry) -> Triple(s, len, entry) } }
            .filter { (s, len, entry) -> usable(s, len, entry) }.minWithOrNull(fallbackOrder)
        // DJ rápido sin salida limpia en su ventana (toda cae en un estribillo de A, o canta sin parar): antes, si el trozo
        // ya ha sonado [ADHD_EARLY_EXIT_MIN_LISTEN_MS], la más tardía SIN VOZ (al acabar un bloque o una frase). Antes
        // también valía «el estribillo menos 6 s», que fundía encima del verso que lleva a él (escucha del 25/11).
        val earlyClean = if (cleanWindow == null && adhd && outgoingAdhd != null && fallbackEntry != null) {
            val earliest = outgoingAdhd.startMs + ADHD_EARLY_EXIT_MIN_LISTEN_MS
            // «El estribillo menos el fundido» vuelve a valer, pero solo si ahí A no canta (lo mira [cleanFit]).
            (phraseA.filter { !inSection(sectionsA, it) } + sectionsA.map { it.endMs + SongSections.VOCAL_TAIL_MS } +
                sectionsA.filter { it.isChorus }.map { it.startMs - fallbackDur } +
                voiceA?.endsIn(earliest, outMinMs).orEmpty().map { it + VOICE_END_GAP_MS })
                .filter { it in earliest until outMinMs }
                .mapNotNull { s ->
                    val (len, entry) = cleanFit(s, fallbackDur) ?: return@mapNotNull null
                    Triple(s, len, entry).takeIf { len >= minFallback && s + len <= outLastSound && protectsChorus(s, s + len, entry) }
                }.maxByOrNull { it.first }
        } else null
        // Sin hueco sin voz donde mezclar (estribillos que se repiten hasta el final, voz sin pausas): corte con eco al acabar
        // un bloque cantado, como pidió Iago para el corte (25/11): deja acabar la frase, corta y deja eco y reverb hasta que
        // entra B. Nunca a mitad de un estribillo: al final de un bloque (o de una vuelta de uno repetido largo). Sonda con
        // sus canciones: sin esto, ~1/3 del DJ normal acababa en «Enlace al final» y ~1/6 del rápido «sin mezcla».
        val phraseCut: CandidatePair? = if (incomingFromStart || fallbackEntry == null || voiceA == null || sectionsA.isEmpty()) null else run {
            val lo = (if (adhd && outgoingAdhd != null) outgoingAdhd.startMs + ADHD_EARLY_EXIT_MIN_LISTEN_MS else outMinMs) + pickup
            val hi = min(if (adhd) fallbackEnd else outMaxMs, outLastSound - gapEchoMs)
            val target = if (adhd) outgoingAdhd?.fadeOutStartMs ?: outMaxMs else outLastSound
            // A punto de entrar en un estribillo o un drop (4 compases): cortar ahí deja la subida a medias (Bad Romance de
            // Skrillex → Duro, 11/12: «corta en medio de la subida, ningún sentido»).
            val buildHorizon = (16.0 * effBeatA).roundToLong()
            fun buildsUp(cut: Long, s: SongSection): Boolean =
                (!s.isChorus && sectionsA.any { it.isChorus && it.startMs in cut..(cut + buildHorizon) }) ||
                    liftBars(barsA, cut, cut + buildHorizon).any { it.second >= 0.4 }
            val cuts = sectionsA.mapNotNull { s ->
                val rawCut = (voiceA.lastEndBefore(s.endMs + 50L) ?: return@mapNotNull null) + PHRASE_CUT_TAIL_MS
                // Si el bloque es un estribillo, nunca cortar antes de que termine su cola real.
                val cut = if (s.isChorus) max(rawCut, s.endMs - 200L) else rawCut
                cut.takeIf {
                    it in lo..hi && voiceA.freeFrom(it) >= PHRASE_CUT_TAIL_MS + 50L &&
                        !DjLyricMatcher.cutsWordOrPhrase(outgoingLyrics, it) && ChorusSafety.cutAllowed(it, sectionsA) &&
                        !buildsUp(it, s)
                }?.let { it to s.isChorus }
            }
            cuts.minWithOrNull(compareBy({ !it.second }, { abs(it.first - target) }))?.first?.let { cut ->
                val levelA = nearestBar(barsA, cut - 600L)
                fun cutEntryOk(e: Long) = voiceB == null || voiceB.freeFrom(e) > 0L || voiceB.startsAt(e)
                fun cutSnap(e: Long) = snapEntry(e).let { s -> if (cutEntryOk(s) || !cutEntryOk(e)) s else e }
                // B tiene que seguir sonando tras entrar ([keepsPlayingB]): el compás de la entrada puede ser un golpe suelto.
                // Si no sigue sonando en ninguna entrada sin voz, también el primer compás desde el que sí (Beat It en una
                // lista: el gong y luego casi nada hasta que entra su ritmo, a 10,6 s).
                val cutEntries = quietEntries.map(::cutSnap).let { es ->
                    if (es.any(::keepsPlayingB)) es else es + listOfNotNull(
                        barsB.asSequence().filter { it.startMs in inMinMs..inMaxMs }.map { cutSnap(it.startMs) }
                            .firstOrNull { keepsPlayingB(it) && cutEntryOk(it) },
                    )
                }
                val cutEntry = cutEntries.minByOrNull { e ->
                    val bar = nearestBar(barsB, e + 1_000L)
                    (if (cutEntryOk(e)) 0.0 else 100.0) + (if (keepsPlayingB(e)) 0.0 else 50.0) +
                        abs(bar.lufs - levelA.lufs) / 3.0 + abs(bar.drumEnergy - levelA.drumEnergy) / 0.25
                } ?: cutSnap(fallbackEntry)
                val barB = nearestBar(barsB, cutEntry)
                val brakeMs = (effBeatA * 1.15).roundToLong().coerceIn(320L, 580L)
                val canBrake = (personality == MixPersonality.AdhdDynamic || personality == MixPersonality.ClubSession) &&
                    !hasRecentCut(recentStyles) && barB.drumEnergy >= 0.42 &&
                    cut + brakeMs <= outLastSound &&
                    voiceA.freeFrom(cut) >= brakeMs + 80L &&
                    protectsChorus(cut, cut + brakeMs, cutEntry) &&
                    sectionsA.none { it.isChorus && cut - 480L < it.endMs && cut > it.startMs && it.endMs - it.startMs > 5_000L }
                when {
                    hasRecentCut(recentStyles) -> {
                        val washMs = if (personality == MixPersonality.AdhdDynamic) 3_400L else 4_400L
                        CandidatePair(
                            style = DjBridgeStyle.WashOutFade,
                            cueOutStartMs = cut,
                            cueOutEndMs = cut,
                            entryInMs = cutEntry,
                            transitionDurMs = washMs,
                            pickupMs = 0L,
                            silenceMs = 0L,
                            tempoRatio = 1.0,
                            echoDelayMs = echoStepMs,
                            score = 1.8,
                            phraseOutMs = cut,
                            reason = "Estela de eco al acabar la frase (${washMs} ms)",
                        )
                    }
                    canBrake && (personality == MixPersonality.AdhdDynamic) && !vinylRecently -> {
                        CandidatePair(
                            style = DjBridgeStyle.BrakeCut,
                            cueOutStartMs = cut,
                            cueOutEndMs = cut + brakeMs,
                            entryInMs = cutEntry,
                            transitionDurMs = brakeMs + 400L,
                            pickupMs = brakeMs,
                            silenceMs = 35L,
                            brakeDurationMs = brakeMs,
                            tempoRatio = 1.0,
                            echoDelayMs = echoStepMs,
                            score = 1.7,
                            phraseOutMs = cut,
                            reason = "Frenazo de vinilo al acabar la frase (${brakeMs} ms)",
                        )
                    }
                    else -> {
                        // A baja después de su última palabra, no en el pulso de antes (Bad Romance → Skrillex, 11/12:
                        // «cortan el romance»): la bajada empieza [EXIT_RING_MS] tras la palabra y acaba antes de la siguiente.
                        val fadeFrom = cut - PHRASE_CUT_TAIL_MS + EXIT_RING_MS
                        val exitFade = min(exitFadeDefault, voiceA.freeFrom(fadeFrom) - PHRASE_CUT_GAP_AFTER_MS)
                            .coerceAtLeast(MIN_EXIT_FADE_MS)
                        val cutEnd = fadeFrom + exitFade
                        CandidatePair(
                            style = DjBridgeStyle.EnergyDropCut,
                            cueOutStartMs = (cutEnd - pickup).coerceAtLeast(0L),
                            cueOutEndMs = cutEnd,
                            entryInMs = cutEntry,
                            transitionDurMs = pickup + gapFor(cutEntry) + 750L,
                            pickupMs = pickup,
                            silenceMs = gapFor(cutEntry),
                            tempoRatio = 1.0,
                            echoDelayMs = echoStepMs,
                            score = 1.5,
                            phraseOutMs = cutEnd,
                            exitFadeMs = if (exitFade < exitFadeDefault) exitFade else 0L,
                            lastWordAMs = cut - PHRASE_CUT_TAIL_MS,
                            reason = "Corte con eco al acabar la frase + respiro (${gapFor(cutEntry)} ms)",
                        )
                    }
                }
            }
        }
        // Sin letra no hay voz que mirar: el respaldo de siempre (fuera de estribillos).
        val legacy = if (fallbackEntry == null) null else startOptions.map { Triple(it, fallbackLen(it), fallbackEntry) }
            .filter { (s, len, entry) -> len >= min(fallbackDur, minFallback) && usable(s, len, entry) }.minWithOrNull(fallbackOrder)
        // Ventanas y descartes: sin esto un «sin mezcla» no se podía repartir entre la salida de A y la entrada de B.
        val noMixWhy = "descartes por estribillo A $rejChorusA, B $rejChorusB; ventana A %.1f–%.1f s, B %.1f–%.1f s".format(
            outMinMs / 1000.0, outMaxMs / 1000.0, inMinMs / 1000.0, inMaxMs / 1000.0,
        ) + (if (fallbackEntry == null) "; B sin entrada fuera de estribillo" else "")
        val outroCanKeepSegment = !adhd || outgoingAdhd == null || outgoingAdhd.endMs >= durA
        val outroPossible = outroCanKeepSegment && fallbackEntry != null && durA >= PRE_ROLL_MS * 2 &&
            durB - fallbackEntry >= POST_ROLL_MS + OUTRO_TAIL_MS
        // Menos cortes con eco (escucha a ciegas del 11/12: los cortes con eco sacaron ~1,9 de media, «Enlace al final»
        // ~2,4 y el frenazo de vinilo un 4, «mejor pero no abusar de ello»). Sin mezcla, el corte con eco pasa a vinilo en
        // el mismo sitio si cabe sin voz y no sonó otro en las 4 transiciones anteriores; si no, el corte al acabar la frase
        // cede ante «Enlace al final». El corte en un drop de verdad se queda.
        /** El vinilo en lugar del corte con eco [c]: empieza tras la última palabra de A y no frena ninguna. */
        fun vinylInsteadOfEcho(c: CandidatePair, untilMs: Long?): CandidatePair? {
            if (c.style != DjBridgeStyle.EnergyDropCut || vinylRecently || voiceA == null || outgoingLyrics == null) return null
            if (barsA.isNotEmpty() && barsB.isNotEmpty() &&
                nearestBar(barsB, c.entryInMs).lufs - nearestBar(barsA, c.cueOutEndMs).lufs >= 7.0
            ) return null
            // En un drop, una nota sostenida que acaba en el arranque del corte se deja sonar y se le da eco, no se frena
            // (EoO → NUEVAYoL, 12/12: «tenían que cortar más tarde, dejar sonar el eo y darle eco»; el «eo» dura 1,9 s).
            if (untilMs != null && c.lastWordAMs > c.cueOutStartMs && c.lastWordAMs < c.cueOutEndMs) {
                val word = DjLyricMatcher.lastSungSpanBefore(outgoingLyrics, c.lastWordAMs + 1L)
                if (word != null && word.last - word.first >= max(HELD_WORD_MS, (effBeatA * 2.0).roundToLong())) return null
            }
            val brakeMs = (effBeatA * 1.25).roundToLong().coerceIn(340L, 680L)
            val lastSung = DjLyricMatcher.lastSungEndBefore(outgoingLyrics, c.cueOutEndMs)
            val start = max(c.cueOutEndMs - brakeMs, (lastSung ?: 0L) + EXIT_RING_MS)
            val end = start + brakeMs
            val clean = (untilMs == null || end <= untilMs) && end <= outLastSound &&
                !DjLyricMatcher.isMidVocal(outgoingLyrics, start) && voiceA.freeFrom(start) >= brakeMs &&
                (DjLyricMatcher.nextSungStartFrom(outgoingLyrics, start) ?: Long.MAX_VALUE) >= end &&
                ChorusSafety.cutAllowed(start, sectionsA) && ChorusSafety.cutAllowed(end, sectionsA) &&
                sectionsA.none { it.isChorus && it.startMs > start && it.startMs < end } &&
                !DjLyricMatcher.isMidVocal(incomingLyrics, c.entryInMs)
            if (!clean) return null
            return CandidatePair(
                style = DjBridgeStyle.BrakeCut,
                cueOutStartMs = start,
                cueOutEndMs = end,
                entryInMs = c.entryInMs,
                transitionDurMs = brakeMs + 35L + 350L,
                pickupMs = brakeMs,
                silenceMs = 35L,
                brakeDurationMs = brakeMs,
                tempoRatio = 1.0,
                echoDelayMs = echoStepMs,
                phraseOutMs = start,
                score = c.score,
                reason = "Frenazo de vinilo en vez de corte con eco (${brakeMs} ms)",
            )
        }
        // Orden: limpia > relajada sin cortar la voz > respaldo limpio sin pisar estribillo >
        // rescate de cuadre/mashup en outro final (DJ Normal/Club cuando el estribillo llega al final) >
        // corte con eco al acabar un bloque > B entra cantando > enlace al final (ultimísima opción).
        best = preferMixes()?.let { if (keysClashAt(outgoingAudio, incomingAudio, SITE_MIN_STEPS) && voiceShiftFor(outgoingAudio, incomingAudio) == 0) betterSite(it, sites) else it }
        val relaxedNoVoice = bestRelaxed?.takeIf { !it.cutsVoice }
        val relaxedBOnly = bestRelaxed?.takeIf { it.cutsVoice && !it.cutsVoiceA }
        val cleanFallback = cleanWindow ?: earlyClean
        val directWinner = best ?: relaxedNoVoice
        val useCleanFallback = directWinner == null && cleanFallback != null
        val mixWinner = directWinner ?: (if (useCleanFallback) null else bestOutroBeatFallback)
        val useFallback = mixWinner == null && (cleanFallback != null ||
            (phraseCut == null && relaxedBOnly == null && !outroPossible && bestRelaxed == null))
        val chosenFallback = if (!useFallback) null else cleanFallback ?: legacy
        val noMixYet = mixWinner == null && chosenFallback == null
        val phraseVinyl = phraseCut?.takeIf { noMixYet }?.let { vinylInsteadOfEcho(it, untilMs = null) }
        // B entra por donde entraba el corte (elegida sin voz y con intensidad parecida a A), no por la del respaldo: con
        // la del respaldo, B entraba a mitad de letra en ~1 de cada 5 enlaces de la sonda.
        val cutEntryForOutro = phraseCut?.entryInMs?.takeIf { durB - it >= POST_ROLL_MS + OUTRO_TAIL_MS }
        val phraseToOutro = noMixYet && phraseVinyl == null && phraseCut?.style == DjBridgeStyle.EnergyDropCut &&
            relaxedBOnly == null && outroPossible && cutEntryForOutro != null
        // «Enlace al final»: A acaba del todo, así que B empieza por su principio, como en una lista sin mezcla (el puente
        // se salta su silencio). Escucha a ciegas del 12/12: B a mitad de canción «corta letra» (WACHA a 0:17, en su primer
        // verso) o entra «muy brusca» (FIRESTARTER a 0:44); ganó B desde 0. En DJ rápido B sigue entrando en su trozo.
        val outroFromStart = (incomingAudio?.firstSoundMs?.coerceIn(0L, min(8_000L, durB / 3)) ?: 0L)
            .minus(OUTRO_B_LEAD_MS).coerceAtLeast(0L).takeIf { !adhd }
        val outroEntry = outroFromStart ?: (if (phraseToOutro) cutEntryForOutro else null) ?: fallbackEntry
        val cutWinner = if (noMixYet && !phraseToOutro) phraseCut else null
        // En un drop, el frenazo acaba como mucho medio frenazo dentro de él.
        val dropVinyl = mixWinner?.let { c ->
            vinylInsteadOfEcho(c, untilMs = max(c.cueOutEndMs, c.phraseOutMs ?: c.cueOutEndMs) + (effBeatA * 0.625).roundToLong())
        }
        val fallbackStart = chosenFallback?.first
        val fallbackLength = chosenFallback?.second ?: 0L
        val earlyFallbackStart = earlyClean?.first?.takeIf { chosenFallback === earlyClean }
        val outro = mixWinner == null && chosenFallback == null && cutWinner == null && relaxedBOnly == null && outroPossible
        val bestRelaxedUsed = if (mixWinner == null && chosenFallback == null && cutWinner == null && !outro) bestRelaxed else null
        // DJ normal: antes que «Enlace al final», el relevo en el cierre de la frase de A si B tiene una intro sin voz.
        val handoff = if (outro && djMode == DjMode.Normal && isDjSession && !adhd && !incomingFromStart) {
            phraseHandoff(barsA, barsB, outgoingLyrics, incomingLyrics, outMinMs, inMinMs, inMaxMs, inFirstSound, avgLufsA, avgLufsB)
        } else null
        trace?.invoke(
            "ventana A $outMinMs–$outMaxMs (último sonido $outLastSound, dur $durA) B $inMinMs–$inMaxMs · cand A ${candidatesA.size} B ${candidatesB.size} · " +
                "limpia ${best != null} relajada ${bestRelaxed?.let { "${it.style}/voz ${it.cutsVoice}/A ${it.cutsVoiceA}" }} · " +
                "estribillo A $rejChorusA B $rejChorusB voz $rejVocal frase $rejPhrase · respaldo limpio $cleanWindow pronto $earlyClean de siempre $legacy · " +
                "entrada respaldo $fallbackEntry · enlace posible $outroPossible · corte con eco ${phraseCut?.cueOutEndMs} · " +
                "vinilo en vez de eco ${(dropVinyl ?: phraseVinyl)?.cueOutStartMs} (reciente $vinylRecently) · frase al enlace $phraseToOutro · vistos " +
                seenStyles.entries.sortedByDescending { it.value }.joinToString(" ") { "${it.key}=%.2f".format(java.util.Locale.ROOT, it.value) },
        )
        // If whole-track analysis found dead air at the end, start B there while keeping every sample of A.
        val refrainStart = refrainEnd?.takeIf {
            outro && handoff == null && it >= outMinMs + OUTRO_DRY_A_MS &&
                durB - (outroEntry ?: inMinMs) >= durA - it + POST_ROLL_MS
        }
        val outroBStart = refrainStart ?: if (outro && outgoingAudio?.coversWholeSong == true) {
            val lastChorusEnd = sectionsA.filter { it.isChorus }.maxOfOrNull { it.endMs + SongSections.VOCAL_TAIL_MS } ?: 0L
            val overlapBudget = min(MAX_OUTRO_SILENCE_OVERLAP_MS, durB - (outroEntry ?: inMinMs) - POST_ROLL_MS)
            maxOf(outLastSound + 300L, lastChorusEnd, durA - overlapBudget).coerceAtMost(durA)
        } else durA
        // Degradación digna sin stems: si el respaldo limpio cae a un fundido plano pero el tempo cuadra,
        // promociona a BeatMatchLongMix (beatmatch + EQ de graves/filtros en compás) en lugar de SmartFade 1.0x.
        val fallbackBeatMatch: CandidatePair? = if (
            !outro && chosenFallback != null && fallbackStart != null && fallbackLength >= 4_000L &&
            beatReliable && globalDualTempo != null &&
            avgDrumA >= 0.14 && avgDrumB >= 0.14
        ) {
            val fbEntry = snapEntry(chosenFallback.third)
            val barMsA = 4.0 * beatA
            val alignedDur = if (barMsA > 0.0 && fallbackLength >= barMsA * 2.0) {
                ((fallbackLength / barMsA).toInt().coerceAtLeast(2) * barMsA).roundToLong()
            } else fallbackLength
            val bOutFb = nearestBar(barsA, fallbackStart)
            val bInFb = nearestBar(barsB, fbEntry)
            val localHarmFb = DjHarmonic.localHarmonicCompatibility(bOutFb, bInFb, outgoingAudio, incomingAudio)
            val dualFb = if (!hasTimbreShock(bOutFb, bInFb) && localHarmFb >= DjTempoMatch.MIN_BEAT_MATCH_HARMONY) {
                DjTempoMatch.planDualTempo(bpmA, bpmB, bOutFb.effectiveVocal, bInFb.effectiveVocal)
            } else null
            val aEndFb = dualFb?.let { fallbackStart + (alignedDur * it.ratioA).roundToLong() }
            if (dualFb != null && aEndFb != null && aEndFb <= durA &&
                fitsInB(fbEntry, alignedDur, dualFb.ratioB, dualFb.targetBpm) &&
                phaseRoomB(fbEntry) && protectsChorus(fallbackStart, aEndFb, fbEntry)
            ) {
                CandidatePair(
                    style = DjBridgeStyle.BeatMatchLongMix,
                    cueOutStartMs = fallbackStart,
                    cueOutEndMs = aEndFb,
                    entryInMs = fbEntry,
                    transitionDurMs = alignedDur,
                    pickupMs = 0L,
                    silenceMs = 0L,
                    tempoRatio = dualFb.ratioB,
                    outgoingTempoRatio = dualFb.ratioA,
                    echoDelayMs = 360.0,
                    score = 1.5,
                    beatAligned = true,
                    bassSwapFrac = 0.24f,
                    reason = "Cuadre de respaldo con EQ en compás (${"%.1f".format(bpmA)}↔${"%.1f".format(bpmB)} BPM)",
                )
            } else null
        } else null
        val chosen = dropVinyl ?: mixWinner ?: phraseVinyl ?: cutWinner ?: bestRelaxedUsed ?: handoff ?: fallbackBeatMatch ?: CandidatePair(
            style = if (outro) DjBridgeStyle.OutroTail else DjBridgeStyle.SmartFade,
            cueOutStartMs = fallbackStart ?: (if (outro) outroBStart - OUTRO_DRY_A_MS else durA),
            cueOutEndMs = fallbackStart?.plus(fallbackLength) ?: durA,
            entryInMs = chosenFallback?.third ?: (if (outro) outroEntry else null) ?: fallbackEntry ?: inMinMs,
            transitionDurMs = if (outro) OUTRO_DRY_A_MS + max(OUTRO_TAIL_MS, durA - outroBStart) else fallbackLength,
            pickupMs = 0L,
            silenceMs = 0L,
            tempoRatio = 1.0,
            echoDelayMs = 340.0,
            score = 1.0,
            allowOutroChorusOverlap = refrainStart != null,
            reason = when {
                outro -> "Enlace al final: se conserva el estribillo completo"
                fallbackStart == null -> "Sin mezcla: proteger el estribillo completo ($noMixWhy)"
                fallbackStart == earlyFallbackStart -> "Fundido al acabar la voz (el trozo sale antes; $noMixWhy)"
                chosenFallback !== cleanFallback -> "Fundido tras el estribillo completo (sin letra que mirar)"
                fallbackLength < fallbackDur -> "Fundido corto al acabar la voz"
                else -> "Fundido tras el estribillo completo"
            },
        )
        // El vinilo en vez del corte en drop cuenta como la pareja a la que sustituye (en frase, sin «sin mezcla»).
        val picked = if (dropVinyl != null && chosen === dropVinyl) mixWinner else chosen
        // DJ Club: si el cambio de base partía un drop de A, el drop entero y B de golpe en su parte fuerte ([dropCut]).
        val winner = if (djMode == DjMode.Club && chosen.style == DjBridgeStyle.ClubMashup && !chosen.longMash &&
            chosen.stemRole == StemTransitionRole.MashupVocalsAOnB
        ) {
            dropCut(
                structureA.buildupDrops, barsA, barsB, chosen.cueOutStartMs, chosen.transitionDurMs, chosen.outgoingTempoRatio,
                chosen.tempoRatio, chosen.entryInMs, chosen.bassSwapFrac, beatMsA, outMinMs, durA,
            )?.takeIf { fitsInB(it.entryInMs, it.lenMs, chosen.tempoRatio, bpmA * chosen.outgoingTempoRatio) }?.let {
                chosen.copy(
                    cueOutStartMs = it.startOutMs, cueOutEndMs = it.startOutMs + (it.lenMs * chosen.outgoingTempoRatio).roundToLong(),
                    transitionDurMs = it.lenMs, entryInMs = it.entryInMs, bassSwapFrac = it.swapFrac, dropCut = true,
                    reason = "Mashup IA: drop de A entero y B de golpe",
                )
            } ?: chosen
        } else chosen
        val voiceNote = if (bestRelaxedUsed != null) ", corta la voz (no había otra)" else ""
        val phraseNote = when {
            !adhd -> voiceNote
            picked === best -> ", en frase"
            picked === relaxedNoVoice -> ", FUERA de frase (descartes: frase $rejPhrase, voz $rejVocal)"
            bestRelaxedUsed != null -> ", FUERA de frase (descartes: frase $rejPhrase, voz $rejVocal)$voiceNote"
            else -> ", respaldo"
        }
        // Bombo de la pareja ELEGIDA, en las mismas ventanas que miró la puerta (la de B en audio de B: cruce × ratio).
        val winKickA = kickAOf(winner.cueOutStartMs, winner.cueOutEndMs)
        val winKickB = kickBOf(
            winner.entryInMs, winner.entryInMs + (max(2_000L, winner.transitionDurMs) * winner.tempoRatio).roundToLong(),
        )
        val aligned = winner.style == DjBridgeStyle.BeatMatchLongMix ||
            winner.style == DjBridgeStyle.OutroLoopMix ||
            winner.style == DjBridgeStyle.DropSwap ||
            winner.style == DjBridgeStyle.VocalCarryover ||
            winner.style == DjBridgeStyle.ClubMashup ||
            ((winner.style == DjBridgeStyle.FilterEcho || winner.style == DjBridgeStyle.SmartFade) && winner.beatAligned)
        val tempoNote = buildString {
            val applied = DjTempoMatch.stretchPct(winner.tempoRatio)
            val appliedOut = DjTempoMatch.stretchPct(winner.outgoingTempoRatio)
            append("estira %.1f %%".format(applied))
            if (DjTempoMatch.isStretched(winner.outgoingTempoRatio)) append(" (A %.1f %%)".format(appliedOut))
            if (abs(applied + appliedOut - stretchPct) >= 0.15) append(" (pareja %.1f %%)".format(stretchPct))
            append(phraseNote)
            bestOther?.takeIf { chosen === best && isMixStyle(winner) && it.score > winner.score }?.let {
                append(", mezcla antes que ${it.style} (%.1f < %.1f)".format(winner.score, it.score))
            }
            if (picked !== best && picked !== relaxedNoVoice && picked !== bestRelaxedUsed) append(" ($noMixWhy)")
            if (aligned) {
                append(" (lím %.0f %%), bombo A %.2f B %.2f".format(winner.stretchLimit ?: limitSeen, winKickA, winKickB))
                append(
                    when (winner.style) {
                        DjBridgeStyle.BeatMatchLongMix -> ", cuadre"
                        DjBridgeStyle.OutroLoopMix -> ", bucle a tempo"
                        DjBridgeStyle.DropSwap -> ", drop swap"
                        DjBridgeStyle.VocalCarryover -> ", vocal carry IA"
                        DjBridgeStyle.ClubMashup -> ", mashup IA"
                        DjBridgeStyle.SmartFade -> ", fundido a tempo"
                        else -> ", eco alineado"
                    },
                )
            } else {
                append(", bombo A %.2f B %.2f, sin alinear".format(winKickA, winKickB))
                if (beatGate != null) {
                    append(" (cuadre cerrado: $beatGate)")
                } else {
                    append(" (mejor visto A %.2f B %.2f, lím mín %.0f %%)".format(bestKickA, bestKickB, limitSeen))
                    append("; descartes de cuadre: bombo $rejKick, armonía $rejHarm, voz $rejVoice, no cabe $rejFit, timbre $rejTimbre")
                }
            }
        }
        fun prepare(pair: CandidatePair): DjBridgeSpec {
            val base = buildSpec(pair, durA, durB, bpmA, bpmB, harmonic, gainMatch, outgoingAudio, incomingAudio)
            val voiced = withVoiceShift(withVocalCues(base, outgoingLyrics, incomingLyrics, sectionsB), outgoingAudio, incomingAudio)
            // Con el drop de A entero, B no suena hasta su parte fuerte: ni bucles ni relevo suave.
            if (voiced.dropCut) return voiced
            val cued = withIntroLoop(voiced, incomingAudio)
            if (djMode != DjMode.Club) return cued
            return withSoftRelay(withPulseLoop(cued, outgoingAudio, incomingAudio, structureA.loopableBars, structureB.buildupDrops), outgoingAudio, incomingAudio)
        }
        val original = prepare(winner)
        val lead = if (isDjSession && djMode == DjMode.Normal && autoLength && !incomingFromStart)
            introLeadMs(original, outMinMs, if (outgoingLyrics == null) barsA else emptyList()) else 0L
        val longer = original.transitionDurationMs + lead
        val earlier = original.cueOutStartMs - lead
        val spec = if (lead > 0L && fitsInB(original.entryInMs, longer, original.tempoMatchRatio) &&
            pastChorusTail(earlier, original.cueOutStartMs) == earlier &&
            !keyClashMash(outgoingAudio, incomingAudio, structureB.buildupDrops, original.entryInMs,
                (longer * original.tempoMatchRatio).roundToLong())
        ) prepare(winner.copy(cueOutStartMs = earlier, transitionDurMs = longer)) else original
        val phaseBounds = if (aligned) {
            val bounds = phaseBoundsB(spec.entryInMs)
            // Con las dos rejillas de la IA y A y B ya en un pulso, el render solo afina (±1/8 de pulso): buscando hasta
            // medio pulso por los graves se enganchaba a contratiempo (escucha a ciegas del 11/12, `gridPhaseWindowMs`).
            gridPhaseWindowMs(spec, outgoingAudio, incomingAudio)?.let { w -> max(bounds.first, w.first)..min(bounds.last, w.last) }
                ?.takeIf { !it.isEmpty() } ?: bounds
        } else null
        return spec.copy(
            tempoNote = tempoNote + (if (spec.introLoopAtBMs >= 0L) ", bucle de la intro de B" else "") +
                (if (spec.softRelay) ", relevo suave" else "") +
                (if (spec.voiceShiftA != 0) ", voz de A %+d semitono".format(spec.voiceShiftA) else "") +
                (pulseLoopNote(spec)?.let { ", $it" } ?: ""),
            kickShiftRangeMs = phaseBounds, phraseEndCut = cutWinner != null && winner === cutWinner,
        )
    }

    /**
     * Si B sigue sonando después de entrar en [entryMs] para un corte: sus dos compases siguientes no se caen (ni 5 dB
     * por debajo de su media, [avgLufs], ni casi sin batería). Billie Jean → Beat It (12/12, «no me parece buen momento
     * de entrada de B»): en una lista B entra desde su principio, y el de Beat It es un golpe (el gong) y luego casi nada
     * hasta los 10 s; el corte en drop se puntuaba con un compás fuerte de su ventana y entraba en el gong. También mira
     * la entrada del corte al acabar la frase (y su vinilo) y la de la voz de A sobre B. La batería se mide contra la de
     * B ([avgDrum]): una B sin apenas batería no queda fuera.
     *
     * El compás en el que entra (si suenan 200 ms o más de él) no puede estar casi callado (5 dB por debajo de la media
     * y con menos del 60 % de su batería media), salvo que sea el de antes de que B llegue a su volumen de siempre (a
     * 1 dB de su media): entrar un compás antes del ritmo vale. Sin esto, el vinilo de Beat It entraba a 2,03 s, justo
     * al empezar su compás más flojo (−25,8 dB, batería 0,27 de 0,70), porque los dos de después pasaban por poco. Un
     * principio flojo pero con su batería (ETA: −18,5 dB de −13,0, batería 0,53 de 0,55) sí vale.
     */
    internal fun keepsPlaying(bars: List<BarFeature>, entryMs: Long, avgLufs: Double, avgDrum: Double): Boolean {
        val next = bars.filter { it.startMs > entryMs + 200L }.take(2)
        if (next.size < 2) return true
        val holds = next.all { it.lufs >= avgLufs - 5.0 } &&
            next.sumOf { it.drumEnergy } / next.size >= min(0.25, 0.6 * avgDrum)
        val entryBar = bars.firstOrNull { it.endMs > entryMs + 200L }
        val nearlySilent = entryBar != null && entryBar !== next.first() &&
            entryBar.lufs < avgLufs - 5.0 && entryBar.drumEnergy < 0.6 * avgDrum
        return holds && (!nearlySilent || next.first().lufs >= avgLufs - 1.0)
    }

    /** Si el puente es un DJ Club largo (~1 min): en el PC se renderiza en un proceso aparte (`LongBridgeWorker`). */
    fun isLongClub(spec: DjBridgeSpec): Boolean =
        spec.style == DjBridgeStyle.ClubMashup && spec.transitionDurationMs >= CLUB_LONG_MIN_MS

    /**
     * DJ Club largo: si B trae su propia subida y su drop en la primera mitad del cruce largo (que empieza en [entryMs]
     * y dura [longSpanBMs] de B), se queda el corto: así su drop llega con el cambio de graves, como en La Favorita →
     * Feel This Moment (el 5 de Iago: «no quiero que se cambie»); en uno de ~1 min quedaría tapado por A. Si B entra ya en
     * su drop (su subida no suena en el cruce), no cuenta.
     */
    /**
     * La primera subida de B que empieza entre [fromMs] y [toMs]: un compás que suena [RISE_DB] dB más que la media de los
     * dos de antes y con más golpe (energía de batería [RISE_DRUMS] por encima del más fuerte de esos dos). Ronda 49: en
     * Quizás, Tal Vez → Legends Never Die el mashup acababa 6 s antes de la de B (3,5, «se hace corta»; Iago: «por lo menos
     * hasta la subida de intensidad de B, que tiene un pum justo ahí»). Null si no hay.
     */
    internal fun bRiseIn(barsB: List<BarFeature>, fromMs: Long, toMs: Long): Long? {
        for (k in 2 until barsB.size) {
            val bar = barsB[k]
            if (bar.startMs <= fromMs) continue
            if (bar.startMs > toMs) return null
            val before = barsB[k - 2] to barsB[k - 1]
            val louder = bar.lufs >= (before.first.lufs + before.second.lufs) / 2.0 + RISE_DB
            val punchier = bar.drumEnergy >= max(before.first.drumEnergy, before.second.drumEnergy) + RISE_DRUMS
            if (louder && punchier) return bar.startMs
        }
        return null
    }

    /** Subida de B ([bRiseIn]): dB por encima de los dos compases de antes y energía de batería de más. */
    private const val RISE_DB = 3.5
    private const val RISE_DRUMS = 0.10

    /** Mashup de Club corto: por debajo, uno hasta la subida de B ([bRiseIn]) puede sustituirlo. */
    private const val CLUB_SHORT_MASH_MS = 12_000L
    /** Lo que puede puntuar de menos el mashup hasta la subida de B frente al corto que sustituye. */
    private const val CLUB_RISE_MARGIN = 1.5

    /** Lo que dura como poco la mezcla de Club que sustituye a una corta, los puntos que puede perder y lo que puede adelantar el final de A. */
    private const val CLUB_ROOMY_MS = 14_000L
    private const val CLUB_ROOMY_MARGIN = 0.5
    private const val CLUB_ROOMY_END_MS = 16_000L
    /**
     * Cuánto más que la corta puede estar seguida sin bajo la larga (Bad → New Rules: 10 s más,
     * «me suena peor»; con 6 s más, Iago las dio por buenas).
     */
    private const val CLUB_ROOMY_BASS_GAP_MS = 8_000L
    private const val BASS_STEP_MS = 250L
    /** Sin bajo: 10 dB por debajo de los graves de A antes de la mezcla. */
    private const val NO_BASS_RATIO = 0.32


    internal fun bDropInLongMash(dropsB: List<BuildupDrop>, entryMs: Long, longSpanBMs: Long): Boolean =
        dropsB.any { it.strength >= 0.5 && it.buildupStartMs >= entryMs && it.dropStartMs < entryMs + longSpanBMs / 2 }

    /**
     * Mashup con tonos que chocan: [KEY_CLASH_STEPS] pasos o más en la rueda Camelot, con las dos tonalidades fiables
     * (confianza ≥ [KEY_CLASH_MIN_CONF]). En las escuchas del 11 al 13/12, los mashups a 4 pasos sacaron 2,5 de media (17
     * votos) frente a 3,9 con el mismo tono, y los demás estilos 3,2 a esa distancia («la letra de A no pega con el beat
     * de B», «la letra de Animals queda mal con la instrumental de Pitbull»). No cuenta si B trae su propia subida y su
     * drop dentro del cruce (que empieza en [entryMs] y dura [spanBMs] de B): A suelta su instrumental de golpe con él,
     * como en La Favorita → Feel This Moment (el 5 de Iago, a 6 pasos).
     */
    internal fun keyClashMash(a: AudioMetrics?, b: AudioMetrics?, dropsB: List<BuildupDrop>, entryMs: Long, spanBMs: Long): Boolean {
        if (a == null || b == null || a.camelot.isBlank() || b.camelot.isBlank()) return false
        if (min(a.keyConfidence, b.keyConfidence) < KEY_CLASH_MIN_CONF) return false
        if (DjHarmonic.camelotDistance(a.camelot, b.camelot) < KEY_CLASH_STEPS) return false
        return dropsB.none { it.strength >= 0.5 && it.buildupStartMs >= entryMs && it.dropStartMs < entryMs + spanBMs }
    }

    /**
     * Cambio de graves tarde si A trae un drop en el mashup. Iago, 12/12 (Faint → Beggin', DJ Club): «dejar sonar el drop
     * de A y cambiar cuando decaiga». Si un drop de A («subida → drop», fuerza ≥ 0,5) empieza entre 2 s después de la
     * salida y el 55 % de lo que suena de A ([aUsedMs], desde [startOutMs]), el cambio va un 20 % del cruce antes de que
     * acabe su clímax (o el cruce), dejando [LATE_SWAP_ROOM_BEATS] pulsos al final. `null` si no hay drop o si así no pasa
     * del 45 % (con un mashup de DJ normal, de 14–16 s, no hay sitio). A ciegas (8785), el prototipo ganó 2 de 2.
     */
    internal fun aDropSwapFrac(
        dropsA: List<BuildupDrop>,
        climaxA: List<LongRange>,
        startOutMs: Long,
        aUsedMs: Long,
        mixLenMs: Long,
        beatMs: Double,
        durA: Long,
    ): Float? {
        if (aUsedMs <= 0L || mixLenMs <= 0L) return null
        val latest = startOutMs + (aUsedMs * 0.55).roundToLong()
        val drop = dropsA.firstOrNull { it.strength >= 0.5 && it.dropStartMs > startOutMs + 2_000L && it.dropStartMs < latest } ?: return null
        val climaxEnd = climaxA.firstOrNull { drop.dropStartMs in it }?.last ?: durA
        val room = (1.0 - LATE_SWAP_ROOM_BEATS * beatMs / mixLenMs).coerceAtMost(0.75)
        val frac = min((min(climaxEnd, startOutMs + aUsedMs) - startOutMs).toDouble() / aUsedMs - 0.20, room)
        return frac.takeIf { it > 0.45 }?.toFloat()
    }

    /**
     * Hasta dónde puede cambiar la mezcla por llevar la voz separada: lo que dura ([maxMs]), desde qué punto de A puede
     * empezar ([fromMs]) y hasta qué punto de B puede entrar ([entryToMs]). Por defecto, sin límites.
     */
    data class VoiceRoom(val maxMs: Long = Long.MAX_VALUE, val fromMs: Long = 0L, val entryToMs: Long = Long.MAX_VALUE)

    /** [dur] si no pasa de [maxMs]; si pasa, los compases enteros que quepan (al menos dos). */
    internal fun withinBars(dur: Long, maxMs: Long, beatMs: Double): Long {
        if (dur <= maxMs) return dur
        val bar = 4.0 * beatMs
        return (floor(maxMs / bar).coerceAtLeast(2.0) * bar).roundToLong()
    }

    /** Lo que decide [dropCut]: el cruce nuevo (de A, de la mezcla y de B) y en qué parte de él cambia la base. */
    internal data class DropCut(val startOutMs: Long, val lenMs: Long, val entryInMs: Long, val swapFrac: Float)

    /**
     * El drop de A entero y B de golpe en su parte fuerte. Iago, 22/12, tras oír Rise Up → Anxiety de las dos maneras; antes
     * el cambio de base caía a un compás de empezar un drop de ocho («A se va de golpe», «corta el drop»).
     *
     * Si el cambio de base del cruce ([swapFrac]) cae dentro de un drop de A ([dropsA], fuerza ≥ 0,5; dura mientras sus
     * compases no bajan 4 dB ni pierden medio bajo, de [DROP_MIN_BARS] a [DROP_MAX_BARS]), el cruce pasa a ser ese drop (o
     * sus últimos compases, si no cabe en [DROP_CUT_MAX_MS]) más dos compases, y B entra donde su parte fuerte ([strongStartsB],
     * a [DROP_STRONG_REACH_BARS] compases o menos de donde cambiaba) caiga justo en el final del drop. Null si no hay
     * drop partido, si B no tiene una parte fuerte cerca o si no cabe.
     */
    internal fun dropCut(
        dropsA: List<BuildupDrop>,
        barsA: List<BarFeature>,
        barsB: List<BarFeature>,
        startOut: Long,
        len: Long,
        ratioA: Double,
        ratioB: Double,
        entryIn: Long,
        swapFrac: Float,
        beatA: Double,
        minStartA: Long,
        durA: Long,
    ): DropCut? {
        val barMs = 4.0 * beatA
        val swapA = startOut + (len * ratioA * swapFrac).roundToLong()
        val swapB = entryIn + (len * ratioB * swapFrac).roundToLong()
        for (drop in dropsA) {
            if (drop.strength < 0.5 || drop.dropStartMs > swapA + barMs / 2) continue
            val first = barsA.indexOfFirst { it.startMs >= drop.dropStartMs - 100L }
            if (first < 0) continue
            val head = barsA.subList(first, min(barsA.size, first + 2))
            val loud = head.sumOf { it.lufs } / head.size
            val low = head.sumOf { it.lowRms } / head.size
            var last = first
            while (last + 1 < barsA.size && barsA[last + 1].let { it.lufs >= loud - 4.0 && it.lowRms >= 0.5 * low }) last++
            val dropBars = last - first + 1
            val dropEnd = barsA[last].endMs
            if (swapA > dropEnd - barMs / 2 || dropBars !in DROP_MIN_BARS..DROP_MAX_BARS) continue
            val end = dropEnd + (2 * barMs).roundToLong()
            if (end > durA - 500L) continue
            val strong = strongStartsB(barsB, swapB)
                .filter { abs(it - swapB) <= DROP_STRONG_REACH_BARS * barMs / ratioA * ratioB }
                .sortedBy { abs(it - swapB) }
            for (bars in dropBars downTo DROP_MIN_BARS) {
                val from = barsA[last - bars + 1].startMs
                if (from < minStartA || abs((dropEnd - from) - bars * barMs) > beatA * 0.5) continue
                val mixLen = ((end - from) / ratioA).roundToLong()
                if (mixLen > DROP_CUT_MAX_MS) continue
                val beforeB = ((dropEnd - from) / ratioA * ratioB).roundToLong()
                val at = strong.firstOrNull { it - beforeB >= 0L && steadyGridFrom(barsB, it - beforeB + 200L, n = 1, untilMs = it) } ?: continue
                return DropCut(from, mixLen, at - beforeB, ((dropEnd - from).toDouble() / (end - from)).toFloat())
            }
        }
        return null
    }

    /**
     * Los compases en los que B arranca fuerte: una subida como la de [bRiseIn], o el compás de [aroundMs] si ya suena fuerte
     * (a 1,5 dB de su media o más y con su batería de siempre).
     */
    internal fun strongStartsB(barsB: List<BarFeature>, aroundMs: Long): List<Long> {
        if (barsB.isEmpty()) return emptyList()
        val lufs = barsB.sumOf { it.lufs } / barsB.size
        val drums = barsB.sumOf { it.drumEnergy } / barsB.size
        val rises = (2 until barsB.size).filter { k ->
            val bar = barsB[k]; val a = barsB[k - 2]; val b = barsB[k - 1]
            bar.lufs >= (a.lufs + b.lufs) / 2.0 + RISE_DB && bar.drumEnergy >= max(a.drumEnergy, b.drumEnergy) + RISE_DRUMS
        }.map { barsB[it].startMs }
        if (rises.isNotEmpty()) return rises
        val here = barsB.minByOrNull { abs(it.startMs - aroundMs) } ?: return emptyList()
        return if (here.lufs >= lufs - 1.5 && here.drumEnergy >= 0.8 * drums) listOf(here.startMs) else emptyList()
    }

    private const val DROP_MIN_BARS = 4
    private const val DROP_MAX_BARS = 16
    private const val DROP_CUT_MAX_MS = 28_500L
    private const val DROP_STRONG_REACH_BARS = 8

    /**
     * Relevo suave ([DjBridgeSpec.softRelay]) en DJ Club (Iago lo eligió el 22/12 en Legends Never Die → Can You Feel My
     * Heart): solo con la voz de A sobre B, tonos a [SOFT_MAX_STEPS] pasos o menos (las dos bases suenan juntas más rato), B
     * sin cantar hasta el [SOFT_B_FROM] del cruce y A sin letra desde el [SOFT_A_EARLIEST] o con un final de verso
     * entre él y el [SOFT_A_LATEST] seguido de un respiro: si no, se le cortaría la estrofa («corta la letra»). Sustituye al bucle de la intro, que ahí no
     * da vueltas.
     */
    internal fun withSoftRelay(spec: DjBridgeSpec, a: AudioMetrics?, b: AudioMetrics?): DjBridgeSpec {
        if (spec.style != DjBridgeStyle.ClubMashup || spec.stemRole != StemTransitionRole.MashupVocalsAOnB || !spec.useStems) return spec
        if (a == null || b == null || a.camelot.isBlank() || b.camelot.isBlank()) return spec
        if (isLongClub(spec) || spec.dropCut || spec.pulseLoopFromMs >= 0L || spec.voiceShiftA != 0 || spec.bassSwapFrac > 0.42f) return spec
        if (DjHarmonic.camelotDistance(a.camelot, b.camelot) > SOFT_MAX_STEPS) return spec
        val dur = spec.transitionDurationMs.toDouble()
        val firstB = spec.vocalLinesBMs.firstOrNull { it.last >= spec.entryInMs } ?: return spec
        if ((firstB.first - spec.entryInMs) / spec.tempoMatchRatio < SOFT_B_FROM * dur) return spec
        fun at(ms: Long) = (ms - spec.cueOutStartMs) / spec.outgoingTempoRatio / dur
        val lines = spec.vocalLinesAMs.sortedBy { it.first }
        val ends = lines.none { at(it.last) > SOFT_A_EARLIEST } || lines.indices.any { k ->
            at(lines[k].last) in SOFT_A_EARLIEST..SOFT_A_LATEST &&
                (k == lines.lastIndex || lines[k + 1].first - lines[k].last >= SOFT_A_REST_MS)
        }
        if (!ends) return spec
        return spec.copy(softRelay = true, introLoopAtBMs = -1L, introLoopCellMs = 0L)
    }

    private const val SOFT_MAX_STEPS = 2
    private const val SOFT_B_FROM = 0.80
    internal const val SOFT_A_EARLIEST = 0.42
    internal const val SOFT_A_LATEST = 0.72
    private const val SOFT_A_REST_MS = 1_200L

    /**
     * Voz de A sobre la base de B con tonos que chocan ([KEY_CLASH_STEPS] pasos o más, los dos fiables): si con un semitono
     * más o menos quedan a un paso o en el mismo, la voz de A (solo ella) se mueve ese semitono. Iago lo aceptó el 22/12 en
     * Bad Romance → Mami Chula (12A sobre 7A).
     */
    internal fun withVoiceShift(spec: DjBridgeSpec, a: AudioMetrics?, b: AudioMetrics?): DjBridgeSpec {
        if (!spec.useStems || (spec.stemRole != StemTransitionRole.MashupVocalsAOnB && spec.stemRole != StemTransitionRole.CarryVocalsAOverB)) return spec
        return spec.copy(voiceShiftA = voiceShiftFor(a, b))
    }

    /** El semitono (+1 o −1) que deja la voz de A en el tono de B o a un paso, si chocan; 0 si no chocan o no basta. */
    internal fun voiceShiftFor(a: AudioMetrics?, b: AudioMetrics?): Int {
        if (a == null || b == null || min(a.keyConfidence, b.keyConfidence) < KEY_CLASH_MIN_CONF || !keysClashAt(a, b, KEY_CLASH_STEPS)) return 0
        val n = a.camelot.dropLast(1).toIntOrNull() ?: return 0
        return listOf(1, -1).map { it to DjHarmonic.camelotDistance("${Math.floorMod(n - 1 + 7 * it, 12) + 1}${a.camelot.last()}", b.camelot) }
            .filter { it.second <= 1 }.minByOrNull { it.second }?.first ?: 0
    }

    /** Si los tonos de A y B se saben y están a [steps] pasos o más en la rueda Camelot. */
    private fun keysClashAt(a: AudioMetrics?, b: AudioMetrics?, steps: Int): Boolean =
        a != null && b != null && a.camelot.isNotBlank() && b.camelot.isNotBlank() &&
            DjHarmonic.camelotDistance(a.camelot, b.camelot) >= steps

    /**
     * Cuánto pegan las notas de los compases que van a sonar juntos (A desde [startA], B desde [entryB]), de −1 a 1: la
     * correlación media de sus cromas. El parecido sin restar la media de [DjHarmonic.localHarmonicCompatibility] da por
     * buenos el 92–95 % de los pares aunque choquen, así que no distinguía sitios de la misma pareja. Null sin cromas.
     */
    internal fun siteHarmony(barsA: List<BarFeature>, barsB: List<BarFeature>, startA: Long, spanA: Long, entryB: Long, spanB: Long): Double? {
        if (spanA <= 0L) return null
        var sum = 0.0
        var count = 0
        for (a in barsA) {
            val mid = (a.startMs + a.endMs) / 2
            if (mid < startA || mid >= startA + spanA || a.chroma.size != 12) continue
            val atB = entryB + ((mid - startA).toDouble() / spanA * spanB).roundToLong()
            val b = barsB.firstOrNull { atB in it.startMs until it.endMs }?.takeIf { it.chroma.size == 12 } ?: continue
            val ma = a.chroma.average()
            val mb = b.chroma.average()
            var ab = 0.0; var aa = 0.0; var bb = 0.0
            for (k in 0 until 12) {
                val x = a.chroma[k] - ma
                val y = b.chroma[k] - mb
                ab += x * y; aa += x * x; bb += y * y
            }
            if (aa < 1e-9 || bb < 1e-9) continue
            sum += ab / sqrt(aa * bb)
            count++
        }
        return if (count == 0) null else sum / count
    }

    /**
     * La misma mezcla ([chosen]: mismo estilo, misma salida de A y misma duración) con B entrando donde sus notas pegan con
     * las de A, si en el sitio elegido no pegan ([siteHarmony] por debajo de [SITE_CLASH]), en el otro pegan bastante más
     * ([SITE_GAIN]) y no puntúa mucho menos ([SITE_MARGIN]). Iago lo eligió el 22/12 en Rise Up → Perfect 10.
     */
    private fun betterSite(chosen: CandidatePair, sites: List<CandidatePair>): CandidatePair {
        val here = chosen.site ?: return chosen
        if (here >= SITE_CLASH) return chosen
        return sites.filter {
            it.style == chosen.style && it.stemRole == chosen.stemRole && it.cueOutStartMs == chosen.cueOutStartMs &&
                it.transitionDurMs == chosen.transitionDurMs && it.site!! >= here + SITE_GAIN && it.score >= chosen.score - SITE_MARGIN
        }.maxByOrNull { it.score + it.site!! } ?: chosen
    }

    /** Con los tonos cerca ya pegan en cualquier sitio; con la voz de A movida ([withVoiceShift]), la medida no vale. */
    private const val SITE_MIN_STEPS = 3
    private const val SITE_CLASH = 0.15
    private const val SITE_GAIN = 0.25
    private const val SITE_MARGIN = 0.6

    /**
     * DJ Club largo: los compases de A (de 4 en 4, al menos 16) que caben en [CLUB_LONG_MAX_MS]; ~1 min a cualquier
     * tempo (124 BPM: 32 compases, 62 s; 100 BPM: 24, 58 s).
     */
    internal fun clubLongMs(beatMs: Double): Long {
        val bar = 4.0 * beatMs
        val bars = (floor(CLUB_LONG_MAX_MS / bar / 4.0) * 4.0).coerceAtLeast(16.0)
        return (bars * bar).roundToLong()
    }

    /**
     * DJ Club, mashup con la voz de A: el cruce dura lo que tarde A en acabar su estrofa (Iago, 12/12, Loba → Training
     * Season: «la voz de Loba sonaba muy bien sobre el beat de Training Season, se podría dejar acabar el verso de Loba»).
     * Si A ([voiceA]) canta en la mitad del cruce de [dur] ms que empieza en [startOut] y su estrofa (lo cantado hasta un
     * respiro de [VOICE_GAP_A_MS]) acaba pasado el 88 % (donde el relevo de voces ya no llega sin partirla), el cruce se
     * alarga en compases enteros para que acabe hacia el 82 %, hasta [maxDur] y sin pasar del final de A ([durA]). Si ni
     * así cabe, se queda como estaba.
     */
    /**
     * DJ Club, mashup con la voz de A: si un verso de su letra ([linesA], ms de A) sigue sonando más de un pulso después del
     * 90 % del cruce, donde acaba la ventana del relevo de voces, el mashup crece a compases enteros hasta que ese verso
     * acabe hacia el 82 % (si cabe en [maxDur] y en A). Everybody Dies In Their Nightmares → Cold (ronda 51, «corta la
     * letra»): A se callaba justo antes de un verso que pasaba 1,2 s del final. Con menos, el relevo ya llega (en una
     * referencia de la ronda 43 el verso pasaba 0,15 s y alargar dejaba 3 s sin voz). [clubVerseDur] mira los huecos de la
     * voz separada, que no ve los versos encadenados.
     */
    internal fun clubLineDur(linesA: List<LongRange>, startOut: Long, dur: Long, ratioA: Double, maxDur: Long, beatMs: Double, durA: Long): Long {
        val late = startOut + (dur * 0.90 * ratioA).roundToLong()
        val line = linesA.firstOrNull { it.first < late && it.last > late + (beatMs * ratioA).roundToLong() } ?: return dur
        val sung = (line.last - startOut) / ratioA
        val barMs = 4.0 * beatMs
        val longer = (ceil(sung / 0.82 / barMs) * barMs).roundToLong()
        if (longer > maxDur || sung > 0.88 * longer || startOut + (longer * ratioA).roundToLong() > durA - 500L) return dur
        return max(dur, longer)
    }

    /**
     * Qué voz lleva `VocalCarryover`. Con A cantando al empezar ([aSingsAtStart]), su frase sigue sobre el beat de B y B canta después
     * (ronda app 5, 17/12: con las dos cantando, A se callaba a los 0,1–0,9 s del cruce: «corta el verso de A»).
     */
    internal fun carryRole(outVoc: Double, inVoc: Double, midVocalOut: Boolean, midVocalIn: Boolean, aSingsAtStart: Boolean): StemTransitionRole =
        when {
            outVoc in 0.20..0.85 && !midVocalOut && inVoc <= 0.20 -> StemTransitionRole.CarryVocalsAOverB
            aSingsAtStart && outVoc >= 0.20 -> StemTransitionRole.CarryVocalsAOverB
            inVoc >= 0.20 && !midVocalIn && outVoc <= 0.25 -> StemTransitionRole.EntryVocalsBOverA
            // Si cantan las dos y A está callada al empezar, la IA retira la voz de A al principio y deja entrar limpia la de B sobre el blend de beats.
            outVoc >= 0.20 && inVoc >= 0.20 && !midVocalIn -> StemTransitionRole.EntryVocalsBOverA
            else -> StemTransitionRole.None
        }

    /**
     * Si A canta en [startOut] y no hace ninguna pausa ([HANDOFF_GAP_MS]) en los [spanMs] siguientes, donde B puede tomar
     * la voz: entonces dársela a B corta a A a media frase. Con una pausa, el relevo puede caer en ella. Los 5/5 de las rondas
     * app 4 y 5 y La Favorita no cambian.
     */
    internal fun singsThroughHandoff(voiceA: Voice?, startOut: Long, spanMs: Long): Boolean =
        voiceA != null && voiceA.freeFrom(startOut) == 0L &&
            voiceA.gapStarts(startOut, startOut + spanMs, HANDOFF_GAP_MS, 0L).isEmpty()

    /** Qué voz lleva el `ClubMashup` ([aSingsAtStart]: A canta justo al empezar). */
    internal fun mashRole(outVoc: Double, inVoc: Double, club: Boolean, aSingsAtStart: Boolean): StemTransitionRole = when {
        outVoc >= 0.25 && inVoc <= 0.25 -> StemTransitionRole.MashupVocalsAOnB
        inVoc >= 0.25 && outVoc <= 0.25 -> StemTransitionRole.MashupVocalsBOnA
        // Ambas cantan: la IA silencia la voz de A (o B) limpiamente mientras mezcla ambos beats.
        // Si A canta al empezar, sigue A hasta acabar su frase (ronda app 5: «corta la letra» de A a los 0,1–2 s).
        outVoc >= 0.25 && inVoc >= 0.25 -> if (inVoc >= outVoc && !aSingsAtStart) StemTransitionRole.MashupVocalsBOnA else StemTransitionRole.MashupVocalsAOnB
        club -> StemTransitionRole.MashupVocalsAOnB
        else -> StemTransitionRole.None
    }

    internal fun clubVerseDur(voiceA: Voice?, startOut: Long, dur: Long, ratioA: Double, maxDur: Long, beatMs: Double, durA: Long): Long {
        val v = voiceA ?: return dur
        val mid = startOut + (dur * ratioA * 0.5).roundToLong()
        if (v.freeFrom(mid) >= VOICE_GAP_A_MS) return dur
        val end = v.gapStarts(mid + 1L, startOut + (maxDur * ratioA).roundToLong(), VOICE_GAP_A_MS, 0L).firstOrNull() ?: return dur
        val sung = (end - startOut) / ratioA
        if (sung <= dur * 0.88) return dur
        val barMs = 4.0 * beatMs
        val longer = min(maxDur, (ceil(sung / 0.82 / barMs) * barMs).roundToLong())
        if (sung > longer * 0.92 || startOut + (longer * ratioA).roundToLong() > durA - 500L) return dur
        return max(dur, longer)
    }

    /**
     * Bucle de la intro de B en el mashup con la voz de A ([DjBridgeSpec.introLoopAtBMs]; Iago, 12/12: «loop de la
     * instrumental de B del principio, y que el beat no entrara mientras suena la otra letra de A»): el «1» de B en el que
     * empieza su primer verso después de la entrada y los compases de antes que se repiten, dos si caben en lo que suena de
     * su intro y si no uno. Hacen falta los «1» de la IA y la letra de B; sin ellos, si B entra cantando o si los compases
     * de la IA no miden unos 4 pulsos, nada. El render decide cuántas vueltas (ninguna si A acaba a tiempo).
     */
    internal fun withIntroLoop(spec: DjBridgeSpec, incomingAudio: AudioMetrics?): DjBridgeSpec {
        if (spec.style != DjBridgeStyle.ClubMashup || spec.stemRole != StemTransitionRole.MashupVocalsAOnB || !spec.useStems) return spec
        val downs = incomingAudio?.downbeats.orEmpty()
        val beat = incomingAudio?.beatPeriodMs ?: return spec
        if (downs.size < 3) return spec
        val firstLine = spec.vocalLinesBMs.firstOrNull { it.last >= spec.entryInMs } ?: return spec
        if (firstLine.first < spec.entryInMs + 2 * beat) return spec
        // La letra va con ~0,1 s de margen: una palabra justo antes del «1» sigue siendo de ese compás.
        val at = downs.indexOfLast { it <= firstLine.first + INTRO_LOOP_WORD_SLACK_MS }
        if (at < 1) return spec
        val slack = 60L
        val cellBars = when {
            at >= 2 && downs[at - 2] >= spec.entryInMs - slack -> 2
            downs[at - 1] >= spec.entryInMs - slack -> 1
            else -> return spec
        }
        val cellMs = downs[at] - downs[at - cellBars]
        if (cellMs.toDouble() / cellBars !in beat * 3.5..beat * 4.5) return spec
        return spec.copy(introLoopAtBMs = downs[at], introLoopCellMs = cellMs)
    }

    /**
     * Pulso continuo en DJ Club ([DjBridgeSpec.pulseLoopFromMs]). Escucha del 13/12: 512 → Caramelo (Remix) sacó un 2 con
     * B sola y sin ritmo 3–4 compases tras irse la base de A («falta juego»); el montaje que repetía dos compases de A bajo
     * B hasta que llegaba su ritmo sacó un 5. Con la misma salida y el pulso de B en seguida, 512 → Una Nota sacó un 5.
     *
     * Si B tarda de [PULSE_LOOP_MIN_BARS] a [PULSE_LOOP_MAX_BARS] compases (de la mezcla; por encima de 150 BPM, a medio
     * tempo) en traer su pulso después de que acabe el de A, A no suelta la base: repite dos compases suyos con pulso
     * ([SongStructureMap.loopableBars]) hasta que llega el de B. Con los compases del análisis ([pulseBars]):
     * - fin del ritmo de A: el del último compás con pulso que suena en el cruce, o el final del cruce;
     * - llegada del pulso de B: los dos primeros compases seguidos con pulso desde que entra, salvo que sea su drop
     *   principal (ese silencio es de la canción: Ignite → On & On, 5);
     * - costura: el último «1» de A hasta el fin de su ritmo que quede a un número par de compases de la llegada de B, para
     *   que el bucle sean vueltas enteras y la última acabe justo con el pulso de B (final de frase de A en el «1» de B);
     * - celda: dos compases de A con pulso, repetibles y a un número par de compases antes de la costura (misma paridad de
     *   frase al repetirlos). Primero los más cercanos.
     * El relevo de voces no cambia. Solo con stems (el bucle es el instrumental de A) y fuera del Club largo y del bucle de
     * la intro de B. Si no se cumple todo, el puente queda igual.
     */
    internal fun withPulseLoop(
        spec: DjBridgeSpec,
        outgoingAudio: AudioMetrics?,
        incomingAudio: AudioMetrics?,
        loopableA: List<BarFeature>,
        dropsB: List<BuildupDrop> = emptyList(),
    ): DjBridgeSpec {
        if (spec.style != DjBridgeStyle.ClubMashup || !spec.useStems || isLongClub(spec) || spec.introLoopAtBMs >= 0L) return spec
        if (spec.bpmA <= 20.0 || spec.bpmB <= 20.0 || outgoingAudio == null || incomingAudio == null) return spec
        val barsA = outgoingAudio.bars
        val barsB = incomingAudio.bars
        val beatA = outgoingAudio.beatPeriodMs ?: return spec
        if (barsA.size < 8 || barsB.size < 4) return spec
        val ratioA = if (DjTempoMatch.isStretched(spec.outgoingTempoRatio)) DjTempoMatch.clampClubMashRatio(spec.outgoingTempoRatio) else 1.0
        val ratioB = DjTempoMatch.clampClubMashRatio(spec.tempoMatchRatio)
        val pulseA = pulseBars(barsA)
        val pulseB = pulseBars(barsB)
        // A con ritmo al salir: dos compases con pulso o más alrededor del arranque del cruce.
        val compasA = 240_000.0 / compasBpm(spec.bpmA)
        val exitBars = barsA.indices.filter { barsA[it].endMs > spec.cueOutStartMs - 2 * compasA && barsA[it].startMs < spec.cueOutStartMs + 500L }
        if (exitBars.count { pulseA[it] } < 2) return spec
        val lastPulse = barsA.indices.lastOrNull { pulseA[it] && barsA[it].startMs < spec.cueOutEndMs } ?: return spec
        val rhythmEndA = min(spec.cueOutEndMs, barsA[lastPulse].endMs)
        val firstB = (0 until barsB.size - 1).firstOrNull { barsB[it].endMs > spec.entryInMs + 200L && pulseB[it] && pulseB[it + 1] }
            ?: return spec
        val arrivalB = max(barsB[firstB].startMs, spec.entryInMs)
        val compasB = 240_000.0 / compasBpm(spec.bpmB)
        // En el tiempo de la mezcla (ms desde que empieza el cruce): A va a ratioA y B a ratioB.
        val endOut = (rhythmEndA - spec.cueOutStartMs) / ratioA
        val arrivalOut = (arrivalB - spec.entryInMs) / ratioB
        val intoDrop = incomingAudio.dropMs > 0L && abs(arrivalB - incomingAudio.dropMs) <= compasB
        if (intoDrop && !calmBeforeDrop(dropsB, arrivalB, spec.entryInMs + (endOut * ratioB).roundToLong(), compasB)) return spec
        // Si B llega con su drop, A se calla un compás antes: el último compás de la subida es de B sola (ronda 45, Iago:
        // «quitar la instrumental de A un compás antes de meter la de B, para que no choquen y haya más incertidumbre»).
        val untilB = if (intoDrop) (arrivalB - compasB).roundToLong() else arrivalB
        val gapBars = (arrivalOut - endOut) / (240_000.0 / compasBpm(spec.bpmA * ratioA))
        // Respetar el límite de memoria del puente corto también al prolongar el instrumental.
        if (arrivalOut > 28_000.0) return spec
        if (gapBars < PULSE_LOOP_MIN_BARS || gapBars > PULSE_LOOP_MAX_BARS) return spec
        val loopable = loopableA.mapTo(HashSet()) { it.startMs }
        fun regular(i: Int) = barsA[i].durationMs.toDouble() in beatA * 3.5..beatA * 4.5
        // El bucle es el instrumental separado de A: si no hay compases repetibles con la mezcla entera (A canta en todos),
        // vale uno con golpe medido y sin solo, cante o no ([instrumentalLoopable]). Primero, los repetibles de siempre.
        fun cellAt(c: Int, strict: Boolean) = c >= 0 && c + 1 < barsA.size &&
            (c..c + 1).all { pulseA[it] && regular(it) && (if (strict) barsA[it].startMs in loopable else instrumentalLoopable(barsA[it])) } &&
            abs(barsA[c].endMs - barsA[c + 1].startMs) <= 5L
        val seamMin = spec.cueOutStartMs + beatA.roundToLong()
        val lastSeam = barsA.indexOfLast { it.startMs <= rhythmEndA }
        // De los dos últimos «1», el que da vueltas enteras (una costura anterior solo quitaría compases reales de A).
        for (strict in listOf(true, false)) for (s in listOf(lastSeam, lastSeam - 1)) {
            if (s < 2) continue
            val seamMs = barsA[s].startMs
            if (seamMs < seamMin) continue
            if (!regular(s - 1)) continue
            val barOut = barsA[s - 1].durationMs / ratioA
            val loopBars = ((arrivalOut - (seamMs - spec.cueOutStartMs) / ratioA) / barOut).roundToInt()
            if (loopBars < 2 || loopBars % 2 != 0) continue
            val cell = (0 until PULSE_LOOP_CELL_STEPS).map { s - 2 - 2 * it }.firstOrNull { cellAt(it, strict) } ?: continue
            val tail = DjTempoMatch.bridgeTailSourceMs(spec.bpmA * ratioA, ratioB)
            val durB = incomingAudio.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
            return spec.copy(
                loopCellStartMs = barsA[cell].startMs,
                loopCellMs = barsA[cell + 1].endMs - barsA[cell].startMs,
                pulseLoopFromMs = seamMs,
                pulseLoopUntilBMs = untilB,
                dryBResumeMs = max(spec.dryBResumeMs, min(durB, arrivalB + tail + spec.postRollMs)),
            )
        }
        return spec
    }

    /**
     * Compás que se puede repetir con el instrumental separado: golpe medido y sin solo agudo, como
     * [SongStructureMap.loopableBars] pero sin mirar la voz (los stems la quitan). Ronda 44: el montaje que repetía el
     * instrumental de Virtual Diva, que canta hasta el final, bajo la intro de El Merengue ganó con 4,5.
     */
    internal fun instrumentalLoopable(b: BarFeature): Boolean {
        val measuredKick = if (b.kickOnBeat >= 0.0) b.kickOnBeat >= 0.30 else (b.drumEnergy >= 0.42 && b.kickSteady >= 0.45)
        return measuredKick && b.soloRisk < 0.55
    }

    /**
     * Pulso continuo cuando el pulso de B llega con su drop principal: el silencio de antes es de B (no se rellena) salvo que
     * B pase [PULSE_LOOP_MIN_BARS] compases o más en calma entre el fin del ritmo de A ([gapStartB], ms de B) y la subida de
     * ese drop ([dropsB], fuerza ≥ 0,5). Sin subida reconocida, tampoco. Ronda 44: Virtual Diva → El Merengue, con 6
     * compases de intro cantada sin golpe y una subida de 2, sacó 3,5 sin la base de A y 4,5 con ella hasta el drop.
     */
    internal fun calmBeforeDrop(dropsB: List<BuildupDrop>, arrivalB: Long, gapStartB: Long, compasB: Double): Boolean {
        val rise = dropsB.firstOrNull { it.strength >= 0.5 && abs(it.dropStartMs - arrivalB) <= compasB } ?: return false
        return rise.buildupStartMs - gapStartB >= PULSE_LOOP_MIN_BARS * compasB
    }

    /**
     * Compases con pulso propio: golpe en cada pulso (`kickOnBeat` ≥ [PULSE_KICK_ON_BEAT]) o bombo estable y graves a menos
     * de 10 dB ([PULSE_LEVEL]) de la mediana de la misma canción. Es el criterio con que se midió el hueco en las escuchas
     * (club41: sin falsos positivos en 70 transiciones Club votadas, La Favorita incluida).
     */
    internal fun pulseBars(bars: List<BarFeature>): BooleanArray {
        if (bars.isEmpty()) return BooleanArray(0)
        fun median(v: List<Double>): Double = v.sorted().let { s -> if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2.0 }
        val ks = median(bars.map { it.kickSteady })
        val lo = median(bars.map { it.lowRms })
        return BooleanArray(bars.size) { i ->
            val b = bars[i]
            b.kickOnBeat >= PULSE_KICK_ON_BEAT || (ks > 0.0 && lo > 0.0 && b.kickSteady >= PULSE_LEVEL * ks && b.lowRms >= PULSE_LEVEL * lo)
        }
    }

    /** BPM del compás: por encima de 150, a medio tempo (así se oye el compás). */
    private fun compasBpm(bpm: Double): Double = if (bpm > 150.0) bpm / 2.0 else bpm

    /** Para `oto.mix`: cuántas vueltas da la celda de A en el pulso continuo ([withPulseLoop]), o null si no hay. */
    internal fun pulseLoopNote(spec: DjBridgeSpec): String? {
        if (spec.pulseLoopFromMs < 0L || spec.pulseLoopUntilBMs < 0L || spec.loopCellMs <= 0L) return null
        val ratioA = if (DjTempoMatch.isStretched(spec.outgoingTempoRatio)) DjTempoMatch.clampClubMashRatio(spec.outgoingTempoRatio) else 1.0
        val ratioB = DjTempoMatch.clampClubMashRatio(spec.tempoMatchRatio)
        val fromOut = (spec.pulseLoopFromMs - spec.cueOutStartMs) / ratioA
        val untilOut = (spec.pulseLoopUntilBMs - spec.entryInMs) / ratioB
        val turns = (untilOut - fromOut) / (spec.loopCellMs / ratioA)
        return "pulso continuo de A: %.1f vueltas de %.1f s hasta el pulso de B (%.1f s del cruce)".format(turns, spec.loopCellMs / ratioA / 1000.0, untilOut / 1000.0)
    }

    // Si la mezcla corta empieza en mitad de la última frase de A, aprovechar la intro
    // repetible de B para presentar esa frase entera. Mantener el final y la fase de A.
    internal fun introLeadMs(spec: DjBridgeSpec, earliestMs: Long, barsWithoutLyrics: List<BarFeature> = emptyList()): Long {
        if (spec.introLoopAtBMs < 0L || spec.introLoopCellMs <= 0L || spec.transitionDurationMs > 8_000L ||
            spec.bpmA !in 60.0..210.0 || spec.outgoingTempoRatio != 1.0) return 0L
        val last = spec.vocalLinesAMs.lastOrNull()
        val beat = 60_000.0 / spec.bpmA
        val start = spec.cueOutStartMs
        if (last != null && (last.first > start - 2 * beat || last.last < start + beat || last.last > spec.cueOutEndMs)) return 0L
        // Dos celdas de la intro, redondeadas a compases de A incluso a doble tempo.
        val bar = 4 * beat
        val bars = (2 * spec.introLoopCellMs / spec.tempoMatchRatio / bar).roundToInt()
        if (bars !in 2..8) return 0L
        val lead = if (last != null) {
            (bars * bar).roundToLong().takeIf { start - it <= last.first } ?: return 0L
        } else {
            // Sin letra fiable, exigir compases completos con voz y ritmo sostenidos.
            // La rejilla medida evita acumular el redondeo del periodo de cada pulso.
            val at = barsWithoutLyrics.indexOfFirst { it.startMs == start }
            if (at < bars) return 0L
            val span = barsWithoutLyrics.subList(at - bars, at + 1)
            if (span.any { abs(it.durationMs - bar) > beat * 0.25 || it.drumEnergy < 0.35 || it.lufs < -24.0 } ||
                span.zipWithNext().any { (a, b) -> a.endMs != b.startMs } ||
                span.map { it.vocalPresence }.average() < 0.25 || span.last().vocalPresence < 0.25) return 0L
            start - span.first().startMs
        }
        if (start - lead < earliestMs || spec.transitionDurationMs + lead > 20_000L) return 0L
        return lead
    }

    /**
     * Pistas de la letra para el relevo de voces con stems ([DjBridgeSpec.vocalLinesAMs] y compañía): los versos de A
     * cerca de la salida, los de B cerca de la entrada y los de B que abren estrofa (el primero de una sección o el que
     * llega tras 1,5 s sin cantar). Iago, 11/12: «que la letra de B entre al principio de un verso».
     */
    /** Versos cantados de una letra sincronizada (de la primera palabra a la última), en orden. */
    private fun sungLines(lyrics: Lyrics.Synced?): List<LongRange> = lyrics?.lines.orEmpty()
        .filter { it.words.isNotEmpty() || it.end > it.start + 300L }
        .map { line ->
            val from = line.words.firstOrNull()?.start ?: line.start
            from..max(from, (line.words + line.bg).maxOfOrNull { it.end } ?: line.end)
        }
        .sortedBy { it.first }

    internal fun withVocalCues(
        spec: DjBridgeSpec,
        outgoing: Lyrics.Synced?,
        incoming: Lyrics.Synced?,
        sectionsB: List<SongSection>,
    ): DjBridgeSpec {
        if (outgoing == null && incoming == null) return spec
        fun sung(lyrics: Lyrics.Synced?): List<LongRange> = sungLines(lyrics)
        val reach = (spec.transitionDurationMs * 1.2).toLong() + 5_000L
        fun LongRange.near(at: Long) = last >= at - 5_000L && first <= at + reach
        val linesA = sung(outgoing).filter { it.near(spec.cueOutStartMs) }
        val allB = sung(incoming)
        val linesB = allB.filter { it.near(spec.entryInMs) }
        val afterPause = allB.filterIndexed { i, line -> i == 0 || line.first - allB[i - 1].last >= 1_500L }.map { it.first }
        val verseStarts = (sectionsB.map { it.startMs } + afterPause)
            .filter { it >= spec.entryInMs - 5_000L && it <= spec.entryInMs + reach }
            .distinct().sorted()
        return spec.copy(vocalLinesAMs = linesA, vocalLinesBMs = linesB, verseStartsBMs = verseStarts)
    }

    /**
     * Las marcas del analizador clásico están separadas por varios pulsos. Contarlos antes de
     * estimar la pendiente. null indica deriva irregular, con pocas marcas se conserva el tempo.
     */
    internal fun sparseTempo(audio: AudioMetrics, from: Long, to: Long, global: Double): Double? {
        val grid = audio.beatGrid
        if (grid.size < 3 || global <= 20) return global
        val period = 60_000.0 / global
        // Una rejilla densa sin marcas de compás ya describe cada pulso. No acumular
        // el redondeo a milisegundos de sus intervalos como si fuera deriva de tempo.
        if (grid.last() - grid.first() < 2 * period * (grid.size - 1)) return global
        val first = grid.binarySearch(from).let { if (it >= 0) it else -it - 1 }
        val last = grid.binarySearch(to).let { if (it >= 0) it else -it - 2 }
        if (last - first < 2 || grid[last] - grid[first] < 8_000) return global
        val span = grid[last] - grid[first]
        val beats = (span / period).roundToInt()
        val drift = span - beats * period
        val fitted = if (abs(drift) < 30) period else span.toDouble() / beats
        if (abs(drift) > min(160.0, period * 0.32)) return null
        for (i in first + 1 until last) {
            val elapsed = grid[i] - grid[first]
            if (abs(elapsed - (elapsed / period).roundToInt() * fitted) > min(70.0, period * 0.16)) return null
        }
        return if (fitted == period) global else 60_000.0 / fitted
    }

    /**
     * Tempo de [audio] entre [fromMs] y [toMs]: con la rejilla de la IA, la mediana de sus pulsos en ese tramo (o el
     * periodo local en medio si hay pocos); sin ella, la pendiente de las marcas o el global. 0 si no se sabe.
     */
    internal fun mixZoneBpm(audio: AudioMetrics?, fromMs: Long, toMs: Long): Double {
        val global = audio?.bpm?.takeIf { it > 20.0 } ?: return 0.0
        if (!audio.neuralGrid) return sparseTempo(audio, fromMs, toMs, global) ?: global
        val beats = audio.beatGrid.filter { it in fromMs..toMs }
        val period = if (beats.size >= 9) {
            beats.zipWithNext { x, y -> (y - x).toDouble() }.sorted().let { it[it.size / 2] }
        } else {
            audio.localPeriodMs((fromMs + toMs) / 2)
        }
        return period?.takeIf { it > 0.0 }?.let { 60_000.0 / it }?.takeIf { it > 20.0 } ?: global
    }

    /**
     * Margen (ms, a cada lado) del ajuste fino de fase del render cuando A y B tienen la rejilla de la IA y la mezcla
     * empieza en un pulso de cada una: ±1/8 de pulso de B (35–70 ms). `null` si falta alguna rejilla o un lado no está
     * en su pulso; entonces el render busca como siempre (hasta medio pulso).
     * Medido el 11/12 (`BlindMixBench` con solo A y solo B): con la rejilla sola, B queda a ±25–30 ms; el ajuste por
     * graves sin límite se iba a −233 ms o a 131–140 ms en dos de seis cuadres.
     */
    /**
     * Desplazamientos de B (ms, como `kickShiftMs`) que el render puede probar cuando las dos rejillas de la IA ya dicen
     * dónde cae el pulso: ±1/8 de pulso alrededor del pulso de B más cercano a su entrada. Ronda 55 (Una Nota → El
     * Efecto): B entraba 30 ms antes de su primer pulso (para no pisar su primera palabra), sin ventana, y el render, buscando
     * por el bombo de una intro casi sin él, la desplazó 416 ms, a contratiempo. Null si A no sale en un pulso o B queda
     * a más de un cuarto de pulso del suyo.
     */
    internal fun gridPhaseWindowMs(spec: DjBridgeSpec, outgoingAudio: AudioMetrics?, incomingAudio: AudioMetrics?): LongRange? {
        if (outgoingAudio?.downbeats.isNullOrEmpty() || incomingAudio?.downbeats.isNullOrEmpty()) return null
        val onBeatA = outgoingAudio.nearestBeatMs(spec.cueOutStartMs)?.let { abs(it - spec.cueOutStartMs) <= GRID_ON_BEAT_MS } == true
        if (!onBeatA) return null
        val beatB = incomingAudio.nearestBeatMs(spec.entryInMs) ?: return null
        val period = incomingAudio.localPeriodMs(spec.entryInMs) ?: incomingAudio.beatPeriodMs ?: return null
        val off = (beatB - spec.entryInMs).roundToLong()
        if (abs(off) > period / 4.0) return null
        val w = (period / 8.0).roundToLong().coerceIn(35L, 70L)
        return (off - w)..(off + w)
    }

    private fun buildSpec(
        win: CandidatePair,
        durA: Long,
        durB: Long,
        bpmA: Double,
        bpmB: Double,
        harmonic: Double,
        gainMatch: Float,
        outAudio: AudioMetrics?,
        inAudio: AudioMetrics?,
    ): DjBridgeSpec {
        val cueOutStart = win.cueOutStartMs.coerceIn(0L, durA)
        val cueOutEnd = win.cueOutEndMs.coerceIn(cueOutStart, durA)
        val preRoll = min(PRE_ROLL_MS, cueOutStart)
        val preRollStart = cueOutStart - preRoll
        val entryIn = win.entryInMs.coerceIn(0L, max(0L, durB - 4_000L))
        val postRoll = min(POST_ROLL_MS, max(800L, durB - entryIn - 1_500L))
        val targetBpm = if (bpmA > 20.0) bpmA * win.outgoingTempoRatio else bpmA

        val dryOffsetInB = when (win.style) {
            DjBridgeStyle.BeatMatchLongMix, DjBridgeStyle.VocalCarryover, DjBridgeStyle.ClubMashup, DjBridgeStyle.OutroLoopMix ->
                (win.transitionDurMs * win.tempoRatio).roundToLong() +
                    DjTempoMatch.bridgeTailSourceMs(targetBpm, win.tempoRatio)
            DjBridgeStyle.DropSwap -> {
                val tailDur = (win.transitionDurMs - win.pickupMs).coerceAtLeast(1_200L)
                (tailDur * win.tempoRatio).roundToLong() + DjTempoMatch.bridgeTailSourceMs(targetBpm, win.tempoRatio)
            }
            DjBridgeStyle.LyricLoopCut -> {
                val tail = max(1_600L, DjTempoMatch.returnGlideSourceMs(targetBpm, win.tempoRatio))
                win.lyricLoop?.let { max(2_200L, max(it.inPhraseEndMs - it.inEntryMs, 1_100L) + tail) } ?: (1_100L + tail)
            }
            DjBridgeStyle.EnergyDropCut -> 750L
            DjBridgeStyle.BrakeCut -> 350L
            DjBridgeStyle.OutroTail -> win.transitionDurMs - OUTRO_DRY_A_MS
            DjBridgeStyle.WashOutFade -> if (win.silenceMs >= 250L) {
                (win.transitionDurMs - win.pickupMs - win.silenceMs).coerceAtLeast(1_200L) + 400L
            } else {
                (win.transitionDurMs * 0.72).roundToLong() + 1_200L
            }
            DjBridgeStyle.FilterEcho -> if (win.beatAligned && DjTempoMatch.isStretched(win.tempoRatio)) {
                (win.transitionDurMs * win.tempoRatio).roundToLong() + DjTempoMatch.bridgeTailSourceMs(targetBpm, win.tempoRatio)
            } else if (win.beatAligned) {
                win.transitionDurMs + 1_800L + 800L
            } else {
                (win.transitionDurMs * 0.52).roundToLong() + 1_800L
            }
            DjBridgeStyle.SmartFade -> if (win.beatAligned) {
                DjTempoMatch.lockedCrossSourceMs(win.transitionDurMs, targetBpm, win.tempoRatio)
            } else win.transitionDurMs
        }
        val dryBResumeMs = (entryIn + dryOffsetInB + postRoll).coerceAtMost(durB)
        val lufsParity = 1.0 - (abs((outAudio?.integratedLufs ?: -14.0) - (inAudio?.integratedLufs ?: -14.0)) / 12.0).coerceIn(0.0, 1.0)
        val bonusStyle = if (win.style == DjBridgeStyle.BeatMatchLongMix || win.style == DjBridgeStyle.LyricLoopCut ||
            win.style == DjBridgeStyle.ClubMashup || win.style == DjBridgeStyle.VocalCarryover) 1.0 else 0.65
        val compat = (0.45 * harmonic + 0.35 * lufsParity + 0.20 * bonusStyle).coerceIn(0.1, 1.0)

        return DjBridgeSpec(
            style = win.style,
            preRollStartMs = preRollStart,
            cueOutStartMs = cueOutStart,
            cueOutEndMs = cueOutEnd,
            entryInMs = entryIn,
            dryBResumeMs = dryBResumeMs,
            preRollMs = preRoll,
            postRollMs = postRoll,
            transitionDurationMs = win.transitionDurMs,
            bpmA = bpmA,
            bpmB = bpmB,
            tempoMatchRatio = win.tempoRatio,
            bassSwapFrac = win.bassSwapFrac,
            dropCut = win.dropCut,
            echoDelayMs = win.echoDelayMs,
            reverbRoom = when (win.style) {
                DjBridgeStyle.FilterEcho -> 0.42f
                DjBridgeStyle.WashOutFade -> 0.64f
                else -> 0.48f
            },
            cutoffStartHz = 65f,
            cutoffEndHz = 2_400f,
            pickupMs = win.pickupMs,
            silenceMs = win.silenceMs,
            kickShiftMs = 0.0,
            beatAligned = when (win.style) {
                DjBridgeStyle.FilterEcho, DjBridgeStyle.SmartFade, DjBridgeStyle.DropSwap, DjBridgeStyle.OutroLoopMix -> win.beatAligned
                else -> null
            },
            incomingGainMatch = gainMatch,
            lyricLoop = win.lyricLoop,
            compatibilityScore = compat,
            reason = win.reason,
            outroIncomingOffsetMs = OUTRO_DRY_A_MS.takeIf { win.style == DjBridgeStyle.OutroTail },
            outgoingTempoRatio = win.outgoingTempoRatio,
            loopCellStartMs = win.loopCellStartMs,
            loopCellMs = win.loopCellMs,
            brakeDurationMs = win.brakeDurationMs,
            exitFadeMs = win.exitFadeMs,
            lastWordAMs = win.lastWordAMs,
            useStems = win.stemRole != StemTransitionRole.None,
            stemRole = win.stemRole,
            allowOutroChorusOverlap = win.allowOutroChorusOverlap,
        )
    }

    private fun effectiveBars(audio: AudioMetrics?, durationMs: Long): List<BarFeature> {
        if (audio != null && audio.bars.isNotEmpty()) {
            val bars = audio.bars
            val lastEnd = bars.last().endMs
            if (lastEnd >= durationMs - 4_000L) return bars
            // Análisis a medias (solo el principio bajado): sin compases para el resto, el cambio caía en lo ya analizado,
            // a veces antes de donde iba la canción (medido: cambio en 54 s sonando en 108 s) y no había mezcla hasta
            // que acababa el análisis. Lo que falta se rellena con compases como los últimos medidos (sin voz supuesta).
            val step = bars.takeLast(8).map { it.durationMs }.sorted().let { it[it.size / 2] }.coerceIn(1_000L, 4_000L)
            val recent = bars.takeLast(8)
            // Sin bombo supuesto (-1): lo no analizado no puede habilitar un cuadre de beats.
            val template = recent.last().copy(
                kickOnBeat = -1.0,
                lufs = recent.map { it.lufs }.average(),
                drumEnergy = recent.map { it.drumEnergy }.average(),
                vocalRatio = recent.map { it.vocalRatio }.average(),
            )
            val out = ArrayList<BarFeature>(bars)
            var t = lastEnd
            while (t < durationMs) {
                val end = min(durationMs, t + step)
                out += template.copy(startMs = t, endMs = end)
                t = end
            }
            return out
        }
        val list = ArrayList<BarFeature>()
        val step = 2_000L
        var t = 0L
        while (t < durationMs) {
            val end = min(durationMs, t + step)
            val eStats = audio?.windowEnergyStats(t, end)
            val lvl = (eStats?.first ?: 50.0) / 100.0
            val lufs = (audio?.integratedLufs ?: audio?.rmsDb ?: -14.0) + (lvl - 0.5) * 8.0
            list += BarFeature(
                startMs = t,
                endMs = end,
                localBpm = audio?.bpm ?: 0.0,
                lufs = lufs,
                lowRms = lvl * 0.45,
                midRms = lvl * 0.35,
                highRms = lvl * 0.25,
                kickSteady = if ((audio?.bpmConfidence ?: 0.0) >= 0.4) 0.65 else 0.2,
                drumEnergy = (audio?.beatStrength ?: 0.4) * (0.6 + 0.5 * lvl),
                harshness = 0.2,
                vocalRatio = 0.25,
            )
            t = end
        }
        return list
    }

    private fun selectOutCandidateBars(bars: List<BarFeature>, minMs: Long, maxMs: Long, dur: Long): List<BarFeature> {
        val inside = bars.filter { it.endMs >= minMs + 2_000L && it.startMs <= maxMs - 500L }
        if (inside.isNotEmpty()) {
            if (inside.size <= 14) return inside
            val clean = inside.sortedBy { it.vocalRatio + it.soloRisk * 0.8 }.take(5)
            val calm = inside.sortedBy { it.drumEnergy + (it.lufs * 0.08) + it.vocalRatio * 1.4 }.take(3)
            // Zonas de bombo 4×4 en cada pulso (outros limpios de club/EDM/reguetón): siempre candidatos.
            val fourOnFloor = inside
                .filter { (it.kickOnBeat >= 0.45 || (it.kickSteady >= 0.55 && it.drumEnergy >= 0.58)) && it.vocalRatio <= 0.42 }
                .sortedByDescending { it.drumEnergy + it.kickSteady - it.vocalRatio }
                .take(4)
            // Últimos ~34 s reales de A siempre representados (evita que canciones con outro uniforme/cantado
            // se queden solo con compases de 60–90 s antes del final y bloqueen mashups largos o cuadres finales).
            val lateWindow = inside.filter { it.startMs >= maxMs - 30_000L }
            val lateOutro = if (lateWindow.size <= 4) lateWindow else listOf(
                lateWindow.first(),
                lateWindow[lateWindow.size / 3],
                lateWindow[(lateWindow.size * 2) / 3],
                lateWindow.last(),
            )
            return (clean + fourOnFloor + lateOutro + calm).distinct().take(16)
        }
        // Ningún compás en la ventana: uno al final de la ventana, no el último que haya (podía quedar muy antes).
        if (maxMs > minMs) return listOf(BarFeature((maxMs - 4_000L).coerceAtLeast(minMs), maxMs))
        return listOf(bars.lastOrNull() ?: BarFeature(max(0L, dur - 6_000L), dur))
    }

    private fun selectInCandidateBars(bars: List<BarFeature>, minMs: Long, maxMs: Long, dur: Long, fromStartOnly: Boolean): List<BarFeature> {
        if (fromStartOnly) {
            val first = bars.firstOrNull { it.endMs > minMs } ?: bars.firstOrNull() ?: BarFeature(minMs, min(dur, minMs + 2_000L))
            return listOf(first)
        }
        val inside = bars.filter { it.startMs in minMs..maxMs }
        if (inside.isNotEmpty()) {
            if (inside.size <= 14) return inside
            // Preservar los primeros compases de intro icónica y los primeros compases con bombo 4×4.
            val opening = inside.take(3)
            val firstFourOnFloor = inside
                .filter { it.kickOnBeat >= 0.45 || (it.kickSteady >= 0.55 && it.drumEnergy >= 0.58) }
                .take(3)
            val punchy = inside.sortedByDescending { it.drumEnergy + (it.lufs * 0.06) - it.vocalRatio }.take(5)
            val calm = inside.sortedBy { it.vocalRatio + it.drumEnergy * 0.65 + (it.lufs * 0.04) }.take(3)
            return (opening + firstFourOnFloor + punchy + calm).distinct().take(14)
        }
        return listOf(bars.firstOrNull { it.endMs > minMs } ?: bars.firstOrNull() ?: BarFeature(0L, min(dur, 2_000L)))
    }

    /**
     * Arranque de una mezcla en A: el compás candidato si deja sitio a la mezcla; si no, el último compás que lo deja
     * (antes se recortaba a un instante cualquiera, fuera de compás). Siempre ajustado al beat real de A.
     */
    internal fun onGridStart(candidateMs: Long, earliestMs: Long, latestMs: Long, bars: List<BarFeature>, audio: AudioMetrics?): Long {
        val lo = max(0L, earliestMs)
        val hi = max(lo, latestMs)
        val base = when {
            candidateMs in lo..hi -> candidateMs
            candidateMs > hi -> bars.lastOrNull { it.startMs in lo..hi }?.startMs ?: hi
            else -> bars.firstOrNull { it.startMs in lo..hi }?.startMs ?: lo
        }
        val bar = snapToDownbeat(base, audio, lo, hi)
        return audio?.let { countedDownbeat(bar, it, lo, hi) } ?: bar
    }

    /**
     * Si [ms] es un «1» de la IA que no lleva la cuenta de los siguientes (de los seis de después, los cuatro últimos están
     * todos a los mismos 1, 2 o 3 pulsos de más), el pulso más cercano que sí la lleva; si no, null. La IA pierde o añade
     * pulsos en intros y puentes (medido el 22/12: 44 de 283 canciones con uno así en sus primeros 40 s) y el cruce iba con
     * los compases cambiados casi entero: Numb → Highway to Hell entraba en 5 067 ms, dos pulsos fuera; Iago eligió 6 060.
     */
    internal fun countedDownbeat(ms: Long, audio: AudioMetrics, lo: Long = 0L, hi: Long = Long.MAX_VALUE): Long? {
        val downs = audio.downbeats
        val at = downs.binarySearch(ms)
        val beat = audio.beatPeriodMs ?: return null
        if (at < 0 || at + COUNT_AHEAD >= downs.size) return null
        val next = downs.subList(at + COUNT_AHEAD - COUNT_AGREE + 1, at + COUNT_AHEAD + 1)
        val off = next.map { d ->
            val beats = (d - ms) / beat
            val whole = beats.roundToInt()
            if (abs(beats - whole) > 0.3) return null
            whole % 4
        }
        if (off[0] == 0 || off.any { it != off[0] }) return null
        val bar = 4.0 * beat
        val k = ((next[0] - ms) / bar)
        return listOf(floor(k), ceil(k)).map { (next[0] - it * bar).roundToLong() }
            .map { t -> audio.nearestBeatMs(t)?.roundToLong()?.takeIf { abs(it - t) <= 0.12 * beat } ?: t }
            .filter { it in lo..hi }
            .minByOrNull { abs(it - ms) }
    }

    /** [countedDownbeat]: cuántos «1» siguientes mira y cuántos de ellos, los últimos, tienen que coincidir. */
    private const val COUNT_AHEAD = 6
    private const val COUNT_AGREE = 4

    /**
     * [ms] llevado al «1» de la IA más cercano dentro de `[lo, hi]` (a menos de medio compás); sin «1» cerca, al beat
     * ([snapToBeat]). Las mezclas empiezan en el «1» de A y meten B en su «1»: el render solo cuadra el pulso (±medio
     * beat), y una entrada en otro pulso dejaba los compases cruzados (examen de las mezclas de Iago, 11/12).
     */
    internal fun snapToDownbeat(ms: Long, audio: AudioMetrics?, lo: Long = 0L, hi: Long = Long.MAX_VALUE): Long {
        val downs = audio?.downbeats.orEmpty()
        if (downs.isEmpty()) return snapToBeat(ms, audio, lo, hi)
        val halfBar = 2.0 * (audio?.localPeriodMs(ms) ?: audio?.beatPeriodMs ?: 500.0)
        var i = downs.binarySearch(ms)
        if (i < 0) i = -i - 1
        return listOfNotNull(downs.getOrNull(i - 1), downs.getOrNull(i))
            .filter { it in lo..hi && abs(it - ms) <= halfBar }
            .minByOrNull { abs(it - ms) }
            ?: snapToBeat(ms, audio, lo, hi)
    }

    /** [ms] llevado al beat más cercano de la rejilla real, si lo hay cerca y queda dentro de `[lo, hi]`. */
    internal fun snapToBeat(ms: Long, audio: AudioMetrics?, lo: Long = 0L, hi: Long = Long.MAX_VALUE): Long {
        if (audio == null) return ms
        val canSnap = audio.bpmConfidence >= 0.3 ||
            (audio.bpmConfidence >= 0.18 && audio.beatGrid.size >= 8 && audio.beatStrength >= 0.25)
        if (!canSnap) return ms
        val period = audio.beatPeriodMs ?: return ms
        val rawBeat = audio.nearestBeatMs(ms)
            ?: audio.beatPhaseMs.takeIf { it >= 0L }?.let { ph -> ph + kotlin.math.round((ms - ph) / period) * period }
            ?: return ms
        if (abs(rawBeat - ms) > period * 0.55) return ms
        val candidates = listOf(rawBeat, rawBeat + period, rawBeat - period).map { it.roundToLong() }
        return candidates.firstOrNull { it in lo..hi } ?: ms
    }

    /** (subida de volumen en dB, subida de batería) de [bar] respecto a los dos compases anteriores. */
    private fun rise(bars: List<BarFeature>, bar: BarFeature): Pair<Double, Double> {
        val i = bars.indexOf(bar)
        if (i <= 0) return 0.0 to 0.0
        val prev = bars.subList(max(0, i - 2), i)
        return (bar.lufs - prev.map { it.lufs }.average()) to (bar.drumEnergy - prev.map { it.drumEnergy }.average())
    }

    /**
     * Compases de A en `[lo, hi]` donde la música sube de golpe (empieza un estribillo o un drop), con cuánto (0..1).
     * El corte va justo antes de ellos.
     */
    private fun liftBars(bars: List<BarFeature>, lo: Long, hi: Long): List<Pair<BarFeature, Double>> =
        bars.indices.filter { bars[it].startMs in lo..hi }.mapNotNull { i ->
            val bar = bars[i]
            val (dl, dd) = dropRise(bars, i)
            val lift = 0.55 * ((dl - 0.8) / 3.0).coerceIn(0.0, 1.0) + 0.45 * ((dd - 0.05) / 0.25).coerceIn(0.0, 1.0)
            // El primer compás de la subida, no el de después (VOLVER → AL CALLAO', 11/12: A cortaba con un compás de su
            // drop ya sonando): también tiene que subir respecto al compás justo anterior.
            val prev = bars.getOrNull(i - 1)
            val stepUp = prev == null || bar.lufs - prev.lufs >= 1.5 || bar.drumEnergy - prev.drumEnergy >= 0.10
            if (stepUp && (dl >= 1.2 || (dd >= 0.12 && dl >= 0.3)) && lift >= 0.25) bar to lift else null
        }.sortedByDescending { it.second }.take(10)

    /**
     * Cuánto sube el compás [i] (lufs, batería) frente a la mediana de los 4 anteriores: un compás flojo suelto (un
     * redoble) no convierte en drop la vuelta al mismo nivel (Where Have You Been → DJ Got Us…, 11/12).
     */
    private fun dropRise(bars: List<BarFeature>, i: Int): Pair<Double, Double> {
        if (i <= 0) return 0.0 to 0.0
        val prev = bars.subList(max(0, i - 4), i)
        fun med(v: List<Double>): Double = v.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2.0 }
        return (bars[i].lufs - med(prev.map { it.lufs })) to (bars[i].drumEnergy - med(prev.map { it.drumEnergy }))
    }

    /** Cuánto cambia la música al empezar [bar] (0..1): un cambio de sección o de frase, donde mezclar suena natural. */
    private fun sectionLift(bars: List<BarFeature>, bar: BarFeature): Double {
        val i = bars.indexOf(bar)
        if (i <= 0) return 0.0
        val prev = bars[i - 1]
        val loud = ((abs(bar.lufs - prev.lufs) - 1.0) / 3.0).coerceIn(0.0, 1.0)
        val drums = ((abs(bar.drumEnergy - prev.drumEnergy) - 0.08) / 0.25).coerceIn(0.0, 1.0)
        return 0.5 * loud + 0.5 * drums
    }

    /** Tolerancia para «cae en un límite de frase»: algo más de medio beat. */
    private fun phraseTolerance(bpm: Double): Long =
        if (bpm > 20.0) (60_000.0 / bpm * 0.6).roundToLong().coerceIn(220L, 450L) else 450L

    /** Un compás que empieza justo en [ms] (las métricas del compás real más cercano). */
    private fun barAt(bars: List<BarFeature>, ms: Long): BarFeature {
        val near = nearestBar(bars, ms)
        return if (near.startMs == ms) near else near.copy(startMs = ms, endMs = ms + near.durationMs)
    }

    private fun nearestBar(bars: List<BarFeature>, ms: Long): BarFeature =
        bars.minByOrNull { abs(it.midMs - ms) } ?: BarFeature(max(0L, ms - 1_000L), ms + 1_000L)

    private fun inSection(sections: List<SongSection>, ms: Long): Boolean =
        sections.any { ms in (it.startMs + 250L)..(it.endMs - 250L) }

    /** La última línea puede incluir coros que duran hasta la reverberación. Si después de la
     * batería solo queda una cola en descenso, dejar sonar toda A y arrancar B al caer el ritmo. */
    internal fun fadingRefrainEnd(audio: AudioMetrics?, lyrics: Lyrics.Synced?, duration: Long): Long? {
        if (audio?.coversWholeSong != true || lyrics == null) return null
        val last = lyrics.lines.maxByOrNull { it.start } ?: return null
        if (last.end < duration - 500L || last.bg.isEmpty() || last.words.isEmpty()) return null
        val wordEnd = lyrics.lines.maxOfOrNull { line ->
            line.words.maxOfOrNull { it.end } ?: line.end
        } ?: return null
        val bars = audio.bars
        val i = bars.indexOfLast { it.drumEnergy >= HANDOFF_MIN_DRUM && it.lufs >= audio.integratedLufs - HANDOFF_QUIET_DB }
        if (i < 1 || i + 2 >= bars.size) return null
        val end = bars[i].endMs
        if (duration - end !in 2_000L..6_000L || end - wordEnd !in 1_000L..6_000L) return null
        if (bars[i - 1].drumEnergy < HANDOFF_MIN_DRUM || bars.last().lufs > -40.0) return null
        if (bars.drop(i + 1).any { it.lufs > bars[i].lufs - 6.0 }) return null
        return end
    }

    /**
     * Relevo en el cierre de la frase de A (DJ normal), en lugar de «Enlace al final» cuando el estribillo de A llega hasta
     * casi el final y no cabe otra mezcla. El enlace dejaba un hueco: A se apagaba entera, su batería se iba y B empezaba por
     * su intro tranquila (bloodline → Without Me, 2 de 5 con el eco y ni se oía la voz de B en el clip sin él). El montaje
     * que ganó (ronda 39, 4 frente a 2) y So Am I → Mood (ronda 37, 4,5) cruzan unos segundos: B entra por su tramo sin voz
     * mientras A acaba su última frase, todavía con batería, y la primera palabra de B llega justo cuando A la cierra.
     *
     * Un fundido de siempre ([DjBridgeStyle.SmartFade], sin cuadre: los tempos están lejos) de [HANDOFF_MIN_MS]–
     * [HANDOFF_MAX_MS] que acaba en el cierre de A: el final de su última línea con letra (no unas coletillas, «yeah, yeah»,
     * ver [isFiller]), o antes si ahí A ya pierde la batería (So Am I: su último «I» sigue sin base). B entra lo que dure el
     * fundido antes de su primera palabra tras una intro o un hueco sin voz de al menos [HANDOFF_MIN_MS]. Hacen falta las dos
     * letras (sin la de B no se sabe dónde canta: no se adivina por el audio), batería en A durante todo el fundido y que la
     * intro de B suene.
     */
    private fun phraseHandoff(
        barsA: List<BarFeature>,
        barsB: List<BarFeature>,
        outgoingLyrics: Lyrics.Synced?,
        incomingLyrics: Lyrics.Synced?,
        outMinMs: Long,
        inMinMs: Long,
        inMaxMs: Long,
        inFirstSoundMs: Long,
        avgLufsA: Double,
        avgLufsB: Double,
    ): CandidatePair? {
        val lyricsA = outgoingLyrics ?: return null
        val lyricsB = incomingLyrics ?: return null
        fun drums(b: BarFeature) = b.drumEnergy >= HANDOFF_MIN_DRUM && b.lufs >= avgLufsA - HANDOFF_QUIET_DB
        val rhythmEnd = barsA.lastOrNull(::drums)?.endMs ?: return null
        val lastLine = lyricsA.lines.filter { it.start <= rhythmEnd - HANDOFF_MIN_MS && !isFiller(it) }.maxByOrNull { it.start }
            ?: return null
        val closeA = (lastLine.words + lastLine.bg).maxOfOrNull { it.end } ?: lastLine.end
        if (closeA > rhythmEnd) return null
        val sung = lyricsB.lines.flatMap { l ->
            (l.words + l.bg).filter { it.end > it.start }.map { it.start..it.end }
                .ifEmpty { if (l.end > l.start + 300L) listOf(l.start..l.end) else emptyList() }
        }.sortedBy { it.first }
        var reach = inFirstSoundMs
        var firstWord = -1L
        for (s in sung) {
            if (s.first > inMaxMs) break
            if (s.first >= inMinMs + HANDOFF_MIN_MS && s.first - reach >= HANDOFF_MIN_MS) {
                firstWord = s.first
                break
            }
            reach = max(reach, s.last)
        }
        if (firstWord < 0L) return null
        val dur = min(HANDOFF_MAX_MS, firstWord - max(reach, inMinMs))
        val start = closeA - dur
        val entry = firstWord - dur
        if (start < outMinMs) return null
        if (!barsA.filter { it.endMs > start && it.startMs < closeA }.all(::drums)) return null
        val intro = barsB.filter { it.endMs > entry && it.startMs < firstWord }
        if (intro.isEmpty() || intro.any { it.lufs < avgLufsB - HANDOFF_SILENT_INTRO_DB }) return null
        return CandidatePair(
            style = DjBridgeStyle.SmartFade,
            cueOutStartMs = start,
            cueOutEndMs = closeA,
            entryInMs = entry,
            transitionDurMs = dur,
            pickupMs = 0L,
            silenceMs = 0L,
            tempoRatio = 1.0,
            echoDelayMs = 320.0,
            score = 1.0,
            phraseOutMs = closeA,
            // Con [DjBridgeStyle.SmartFade], esto es lo que marca el relevo ([DjBridgeSpec.phraseHandoff]).
            allowOutroChorusOverlap = true,
            reason = "Relevo en el cierre de la frase: la intro de B bajo el final de A",
        )
    }

    /** Una línea de coletillas: como mucho dos palabras distintas («yeah, yeah, yeah», «yeah-eh-eh», «oh, oh»). */
    internal fun isFiller(line: Line): Boolean {
        val words = line.words.ifEmpty { line.bg }.map { w -> w.text.lowercase().filter { it.isLetter() } }.filter { it.length >= 2 }
        return words.toSet().size <= 2
    }

    private const val HANDOFF_MIN_MS = 4_000L
    private const val HANDOFF_MAX_MS = 8_000L
    private const val HANDOFF_MIN_DRUM = 0.40
    /** Un compás de A más bajo que esto respecto a su media ya es la cola, no su base. */
    private const val HANDOFF_QUIET_DB = 6.0
    /** La intro de B puede ser tranquila (Without Me, ~12 dB bajo su media), pero no casi muda. */
    private const val HANDOFF_SILENT_INTRO_DB = 18.0

    /** Máximo de la cola del eco de A en el que B puede estar cantando (por palabras). */
    private const val ECHO_TAIL_MAX_SUNG_B = 0.30

    /**
     * La rejilla de B es fiable desde [entryMs]: el compás donde entra y los [n] − 1 siguientes duran lo mismo que su compás
     * típico (mediana, ±12 %). Ronda 46: en FIRESTARTER → AmEN! (mashup, 2, «la intro de B no va a ritmo») los primeros
     * compases de AmEN! duraban 1,6 / 3,5 / 4,3 / 2,6 s frente a 3,4 s, y su voz sonaba sobre el beat de A sin cuadrar.
     * Sin compases medidos, se da por buena.
     */
    internal fun steadyGridFrom(barsB: List<BarFeature>, entryMs: Long, n: Int = 3, untilMs: Long = Long.MIN_VALUE): Boolean {
        if (barsB.size < 4) return true
        val typical = barsB.map { it.durationMs }.sorted()[barsB.size / 2].toDouble()
        val first = barsB.indexOfFirst { it.endMs > entryMs }.takeIf { it >= 0 } ?: return true
        val lastByN = min(barsB.size, first + n)
        val lastBySpan = if (untilMs > entryMs) {
            (barsB.indexOfLast { it.startMs < untilMs } + 1).coerceAtMost(barsB.size)
        } else lastByN
        return (first until max(lastByN, lastBySpan)).all { abs(barsB[it].durationMs - typical) <= 0.12 * typical }
    }

    /**
     * Cuánto dura `VocalEchoThrowA`: la entrada de A antes del eco y la cola del eco sobre B. En el DJ normal, un compás
     * y algo (el eco corto de siempre). En Club, dos compases a cada lado: A suelta su base poco a poco hasta quedarse en
     * su voz y B se abre desde los graves (ronda 45: los ecos cortos de Club sacaron 2, 2 y 3, «se hace corta», «A se va
     * de golpe», «entrada brusca de B», «no se juega con stems»).
     */
    internal fun echoThrowSpan(djMode: DjMode, beatA: Double, beatB: Double): Pair<Long, Long> {
        val beatB0 = if (beatB > 0.0) beatB else beatA
        if (djMode != DjMode.Club) {
            return (beatA * 4.0).roundToLong().coerceIn(1_400L, 2_800L) to (beatB0 * 4.0).roundToLong().coerceIn(2_200L, 3_600L)
        }
        fun twoBars(beat: Double) = (2 * 240_000.0 / compasBpm(60_000.0 / beat)).roundToLong().coerceIn(3_200L, 6_400L)
        return twoBars(beatA) to twoBars(beatB0)
    }

    /**
     * `VocalEchoThrowA` necesita hueco en B: si B canta durante la cola del eco (`[entryMs, entryMs + tailMs]`), el eco
     * de A pisa su frase y se oye como un corte de las dos voces (DJ normal, rondas 34–38: 2, 3 y 2). Solo en el DJ
     * normal: en Club el relevo por capas mete a B sin su voz durante la cola y solo cuesta más ([relaySungTail]), porque
     * descartarlo deja cortes y fundidos (ronda 48: 128 de 540 planes). Sin letra de B no se sabe y se mantiene la opción.
     */
    internal fun echoThrowHasRoomInB(djMode: DjMode, incomingLyrics: Lyrics.Synced?, entryMs: Long, tailMs: Long): Boolean {
        if (djMode != DjMode.Normal) return true
        val sung = DjLyricMatcher.sungWordOccupancy(incomingLyrics, entryMs, entryMs + tailMs) ?: return true
        return sung < ECHO_TAIL_MAX_SUNG_B
    }

    /**
     * Cuánto canta B (por palabras, 0–1) en la cola del relevo de Club. Ronda 48: con B cantando nada más entrar, 3 y 3,5,
     * «voces que chocan»; con B callada toda la cola, 4,5. El relevo prefiere una entrada de B callada ([RELAY_SUNG_TAIL_COST])
     * y, si no la hay, el renderer mete a B sin su voz hasta que se apaga el eco. Sin letra, 0.
     */
    internal fun relaySungTail(incomingLyrics: Lyrics.Synced?, entryMs: Long, tailMs: Long): Double =
        DjLyricMatcher.sungWordOccupancy(incomingLyrics, entryMs, entryMs + tailMs) ?: 0.0

    /** Coste del relevo de Club con B cantando toda su cola (ver [relaySungTail]). */
    private const val RELAY_SUNG_TAIL_COST = 0.6

    /**
     * El relevo por capas del Club (A4). Apagado desde el 15/12: en la ronda 50, con su voz de B separada o sin ella,
     * sacó 2, 2 y 2 («falta juego», «corta la palabra», «hueco», «A se va de golpe»). Con tempos lejanos, el mashup estira
     * más ([DjTempoMatch.planClubMashTempo]) y, si no llega, gana lo de siempre (corte, vinilo…).
     */
    private const val CLUB_RELAY = false

    /**
     * DJ Club con tempos lejanos: lo que pierde un fundido (suave o lavado) frente a un corte o un vinilo. Con 1,5,
     * STAY → Sexy Magic (35 % de tempo) salió fundido (ronda 51: 2, «es solo un fundido») por 0,55 sobre el corte con eco.
     */
    private const val CLUB_FAR_FADE_COST = 3.0

    private fun vocalOverlapSections(sections: List<SongSection>, startMs: Long, endMs: Long): Double? {
        if (sections.isEmpty() || endMs <= startMs) return null
        var covered = 0L
        for (s in sections) {
            val lo = max(startMs, s.startMs)
            val hi = min(endMs, s.endMs)
            if (hi > lo) covered += (hi - lo)
        }
        return (covered.toDouble() / (endMs - startMs)).coerceIn(0.0, 1.0)
    }

    private fun hasTimbreShock(out: BarFeature, inBar: BarFeature): Boolean {
        val harshDiff = abs(out.harshness - inBar.harshness)
        val maxHarsh = max(out.harshness, inBar.harshness)
        val tiltDiff = abs(out.tonalBrightness - inBar.tonalBrightness)
        val activeOut = (out.lowRms + out.midRms + out.highRms) >= 0.08
        val activeIn = (inBar.lowRms + inBar.midRms + inBar.highRms) >= 0.08
        return (harshDiff >= 0.38 && maxHarsh >= 0.44) ||
            (activeOut && activeIn && tiltDiff >= 1.85 && harshDiff >= 0.16)
    }

    private fun representativeBar(bars: List<BarFeature>): BarFeature {
        if (bars.isEmpty()) return BarFeature(0L, 2_000L)
        val active = bars.filter { (it.lowRms + it.midRms + it.highRms) >= 0.08 }.ifEmpty { bars }
        fun median(sel: (BarFeature) -> Double): Double {
            val s = active.map(sel).sorted()
            return s[s.size / 2]
        }
        return active.first().copy(
            lowRms = median { it.lowRms },
            midRms = median { it.midRms },
            highRms = median { it.highRms },
            harshness = median { it.harshness },
        )
    }

    /**
     * Mezcla de verdad: las dos suenan juntas a tempo (cuadre, mashup IA, bucle a tempo de A) o una voz va encima de la
     * otra (`VocalCarryover`, incluido el eco de la voz de A). El resto son cortes o fundidos.
     */
    private fun isMixStyle(c: CandidatePair): Boolean = c.style in MIX_STYLES
    internal val MIX_STYLES = setOf(
        DjBridgeStyle.BeatMatchLongMix, DjBridgeStyle.ClubMashup, DjBridgeStyle.VocalCarryover, DjBridgeStyle.OutroLoopMix,
    )

    private fun hasRecentCut(recentStyles: List<DjBridgeStyle>): Boolean =
        recentStyles.lastOrNull()?.let {
            it == DjBridgeStyle.EnergyDropCut || it == DjBridgeStyle.BrakeCut || it == DjBridgeStyle.DropSwap
        } == true

    private fun varietyPenalty(
        style: DjBridgeStyle,
        recentStyles: List<DjBridgeStyle>,
        personality: MixPersonality = MixPersonality.HybridElegant,
    ): Double {
        if (recentStyles.isEmpty()) return 0.0
        val last = recentStyles.lastOrNull()
        val lastSame = if (last != style) 0.0 else when (style) {
            DjBridgeStyle.EnergyDropCut -> DROP_REPEAT_PENALTY
            DjBridgeStyle.BrakeCut -> 4.2
            DjBridgeStyle.DropSwap -> 2.8
            DjBridgeStyle.OutroLoopMix -> 2.2
            DjBridgeStyle.FilterEcho -> 2.0
            DjBridgeStyle.WashOutFade -> 1.9
            DjBridgeStyle.ClubMashup -> if (personality == MixPersonality.ClubSession) 0.65 else 1.3
            DjBridgeStyle.VocalCarryover -> 1.5
            DjBridgeStyle.BeatMatchLongMix -> when (personality) {
                MixPersonality.ClubSession -> 0.9
                MixPersonality.AdhdDynamic -> 2.55
                MixPersonality.HybridElegant -> 1.95
            }
            else -> 1.85
        }
        val cutCross = if (last != style && hasRecentCut(listOf(style)) && hasRecentCut(listOfNotNull(last))) 0.55 else 0.0
        val recentCount = recentStyles.takeLast(3).count { it == style }
        val freqPenalty = when {
            recentCount >= 2 -> if (style == DjBridgeStyle.BeatMatchLongMix && personality == MixPersonality.ClubSession) 0.85 else 1.65
            recentCount == 1 && last != style -> 0.65
            else -> 0.0
        }
        return lastSame + cutCross + freqPenalty
    }

    /** Mismos umbrales que usa el DJ al elegir canciones cuadrables (viven en [DjTempoMatch]). */
    private fun isBeatMatchReady(m: AudioMetrics?): Boolean = DjTempoMatch.isBeatMatchReady(m)

    internal fun audibleShareA(style: DjBridgeStyle): Double = when (style) {
        DjBridgeStyle.FilterEcho -> 0.52
        DjBridgeStyle.WashOutFade -> 0.62
        DjBridgeStyle.BeatMatchLongMix -> 0.72
        DjBridgeStyle.OutroLoopMix -> 0.0
        DjBridgeStyle.VocalCarryover, DjBridgeStyle.ClubMashup -> 0.15
        DjBridgeStyle.EnergyDropCut, DjBridgeStyle.DropSwap, DjBridgeStyle.BrakeCut -> 0.20
        // Ronda 54 (THE THOUGHT OF ME → Caminando por la vida): al 60 % del fundido de potencia constante A sigue a
        // −4,6 dB y su verso nuevo se oía; al 90 %, a −16 dB.
        DjBridgeStyle.SmartFade -> 0.9
        else -> 0.6
    }
    /** Parte de la mezcla (en audio de B) antes de la cual la entrante no debe cantar: aún no manda. */
    internal const val B_QUIET_SHARE = 0.5
    /** Lo que se tolera de voz en esas partes (una sílaba que se alarga, un error de la letra). */
    private const val VOICE_SLACK_MS = 200L
    /** Bucle de la intro de B: margen de la letra antes del «1» del verso ([withIntroLoop]). */
    private const val INTRO_LOOP_WORD_SLACK_MS = 150L
    /**
     * Pulso continuo ([withPulseLoop]): compases de la mezcla sin pulso tras el de A con los que A repite su base. Menos de
     * una celda no se rellena; más de 8 (una frase) pediría mover la entrada de B, no repetir A (sin hacer).
     */
    internal const val PULSE_LOOP_MIN_BARS = 2.0

    /**
     * `VocalEchoThrowA` con una entrada de A más larga que esto es el eco largo de Club ([echoThrowSpan]): el renderer
     * suelta la base de A en esos compases y abre B con un filtro. El eco corto del DJ normal no pasa de 2,8 s.
     */
    internal const val ECHO_THROW_LONG_PICKUP_MS = 3_000L
    internal const val PULSE_LOOP_MAX_BARS = 8.0
    /** Pulso continuo: celdas que se prueban hacia atrás desde la costura (de dos en dos compases: hasta 8 antes). */
    private const val PULSE_LOOP_CELL_STEPS = 4
    /** Compás con pulso ([pulseBars]): golpe en el pulso de la IA o bombo y graves a menos de 10 dB de su mediana. */
    private const val PULSE_KICK_ON_BEAT = 0.5
    private const val PULSE_LEVEL = 0.316
    /** Lo que puede separarse A de su pulso para fiarse de la rejilla de la IA (`gridPhaseWindowMs`). */
    private const val GRID_ON_BEAT_MS = 25.0
    /** Con la rejilla de la IA, un tramo con golpe en como mucho esta parte de sus compases es «sin golpe» (`kicksFit`). */
    internal const val BEATLESS_KICK = 0.2
    /** Lo más corta que se deja una mezcla para que quepa en un hueco sin voz. */
    private const val MIN_VOICE_FIT_MS = 3_000L
    private const val MIN_VOICE_FIT_ADHD_MS = 2_000L
    /** Tras la última palabra de una frase, antes de empezar a bajar (su cola). */
    private const val VOICE_END_GAP_MS = 250L
    /** Corte con eco al acabar un bloque: tras su última palabra (la cola de la sílaba), y sin la primera del siguiente. */
    private const val PHRASE_CUT_TAIL_MS = 150L
    /** Una palabra al menos así de larga (y 2 pulsos) antes de un drop es una nota sostenida: corte con eco, no vinilo. */
    private const val HELD_WORD_MS = 1_000L
    /** Lo que suena la última palabra de A (su cola) antes de que A empiece a bajar en un corte con eco. */
    private const val EXIT_RING_MS = 80L
    /** Bajada mínima de A antes de un corte con eco: menos suena a cuchillo («feo y brusco», 11/12). */
    private const val MIN_EXIT_FADE_MS = 150L
    /** Tras el corte al acabar la frase, A no vuelve a cantar en este margen (el eco no repite la frase siguiente). */
    private const val PHRASE_CUT_GAP_AFTER_MS = 120L
    /** Una entrada de B «sin voz»: no canta en al menos esto desde ella. */
    private const val QUIET_ENTRY_MS = 1_000L
    /** Castigo al corte en drop si la mezcla anterior ya fue un corte (el resto de estilos repetidos: 1,85). */
    internal const val DROP_REPEAT_PENALTY = 3.9
    /**
     * B que entra justo al empezar una frase (como mucho esto antes de su primera palabra) no entra «a mitad de letra»:
     * en canciones que cantan sin parar es la mejor entrada que hay (sonda del 25/11: el trozo del DJ rápido empezaba
     * a mitad de un verso en ~1/4 de las mezclas).
     */
    private const val PHRASE_START_LEAD_MS = 250L
    /** Hueco sin voz tras una frase para que sea candidata de salida (A) o de entrada (B). */
    private const val VOICE_GAP_A_MS = 1_200L
    private const val VOICE_GAP_B_MS = 1_500L

    /**
     * Dónde canta una canción, por las palabras de su letra sincronizada (no por la línea: en las letras de LRCLIB una
     * línea dura hasta que empieza la siguiente, también sobre los huecos instrumentales); sin letra, por sus bloques.
     */
    internal class Voice private constructor(private val spans: List<LongRange>) {
        /** Cuánto falta desde [ms] hasta que vuelva a cantar (0 si canta en [ms]; muy grande si ya no canta más). */
        fun freeFrom(ms: Long): Long {
            for (s in spans) {
                if (s.last <= ms + 40L) continue
                return if (s.first <= ms - 40L) 0L else (s.first - ms).coerceAtLeast(0L)
            }
            return Long.MAX_VALUE / 4
        }

        /** Si en [ms] empieza una frase (B entra con ella, desde su primera palabra: no a mitad). */
        fun startsAt(ms: Long): Boolean = spans.any { it.first in (ms - 60L)..(ms + PHRASE_START_LEAD_MS) }

        /** Si adelantar una entrada de [fromMs] a [toMs] se comería el ataque de la primera sílaba de una frase. */
        fun clipsVocalAttack(fromMs: Long, toMs: Long): Boolean =
            spans.any { it.first in (fromMs - 40L)..(toMs + 120L) && toMs > it.first - 120L }

        /** Dónde empieza cada frase cantada en `[from, to]` (180 ms antes para respetar el ataque de la primera sílaba). */
        fun startsIn(from: Long, to: Long): List<Long> = spans.map { (it.first - 180L).coerceAtLeast(0L) }.filter { it in from..to }

        /** Dónde acaba la última frase cantada que termina antes de [ms] (null si ninguna). */
        fun lastEndBefore(ms: Long): Long? = spans.lastOrNull { it.last <= ms }?.last

        /** Dónde acaba cada frase cantada en `[from, to]`. */
        fun endsIn(from: Long, to: Long): List<Long> = spans.map { it.last }.filter { it in from..to }

        /** Puntos en `[from, to]` tras los que no se canta en al menos [minGapMs]: [from] mismo y el final de cada frase + [tailMs]. */
        fun gapStarts(from: Long, to: Long, minGapMs: Long, tailMs: Long): List<Long> {
            val out = ArrayList<Long>()
            if (freeFrom(from) >= minGapMs) out += from
            for (i in spans.indices) {
                val at = spans[i].last + tailMs
                if (at < from || at > to) continue
                val next = spans.getOrNull(i + 1)?.first ?: Long.MAX_VALUE / 4
                if (next - at >= minGapMs) out += at
            }
            return out
        }

        companion object {
            fun of(lyrics: Lyrics.Synced?, sections: List<SongSection>): Voice? {
                val raw = lyrics?.lines?.mapNotNull { line ->
                    val words = line.words + line.bg
                    val end = words.maxOfOrNull { it.end } ?: if (line.end > line.start + 300L) line.end else return@mapNotNull null
                    val start = words.minOfOrNull { it.start }?.let { min(it, line.start) } ?: line.start
                    if (end > start) start..end else null
                }?.takeIf { it.isNotEmpty() } ?: sections.map { it.startMs..it.endMs }.takeIf { it.isNotEmpty() } ?: return null
                val merged = ArrayList<LongRange>()
                for (r in raw.sortedBy { it.first }) {
                    val last = merged.lastOrNull()
                    if (last != null && r.first <= last.last + 120L) merged[merged.size - 1] = last.first..max(last.last, r.last) else merged += r
                }
                return Voice(merged)
            }
        }
    }

    /** Eco a pulso de negra (`1.0 * beatMs`, o `0.5 * beatMs` si el tempo detectado es muy lento) para caer siempre sobre el pulso. */
    private fun straightEchoMs(beatMs: Double): Double {
        if (beatMs <= 20.0) return 500.0
        return when {
            beatMs in 380.0..750.0 -> beatMs
            beatMs > 750.0 -> (beatMs * 0.5).coerceIn(380.0, 750.0)
            else -> (beatMs * 2.0).coerceIn(380.0, 750.0)
        }
    }
}
