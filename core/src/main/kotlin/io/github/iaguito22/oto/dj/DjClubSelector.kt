package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.lyrics.Lyrics

/**
 * Lo que el reproductor sabe al comparar transiciones ([Dj.selectionContext]): la mezcla de Ajustes, si llegarían los
 * stems y los últimos estilos (el planificador no repite vinilo ni corte seguidos). Igual que lo que pasa al puente.
 */
data class DjSelectionContext(
    val fadeMs: Long = 8_000L,
    val stems: Boolean = false,
    val recentStyles: List<DjBridgeStyle> = emptyList(),
)

/**
 * Selector del DJ Club (16/12). Para cada hueco libre de la cola, el DJ sortea cuatro candidatas afines (la elegida y
 * tres más del mismo sorteo: misma tanda, mood y género), el reproductor analiza por adelantado las que falten y aquí se
 * compara la transición de verdad: el nivel de mezcla del DJ (tempo, tono, idioma, entrada) y el estilo que sacaría el
 * planificador del puente. Gana el mashup limpio; la de la cola solo se cambia con una mejora clara.
 *
 * Las candidatas salen del sorteo del DJ (la tanda) y, si se agota, de la biblioteca del mismo género y mood; las ya
 * medidas que no mejorarían nada no ocupan hueco. Banco `graves56` (196 temas, 28 sesiones de 8 pasos, 25 % analizado
 * al empezar, análisis instantáneo; `scratchpad/lab-ritmo/escucha/sel56.py`), mezclas que encajan (tempo y armonía
 * ≥ 0,45) de 224 / mismo género / temas distintos / análisis por paso:
 * - revisión por tempo de antes: 165 / 182 / 94 / 1,5;
 * - este selector: 175 / 210 / 100 / 1,9;
 * - 4 temas al azar del género analizados antes de cada paso: 192 / 200 / 113 / 3,2;
 * - todo analizado: 207 / 206 / 110.
 * La primera mezcla de cada sesión no la toca ninguna variante (13 de las que no encajan). Encajar no es sonar bien:
 * sin oír.
 */
object DjClubSelector {
    /** Candidatas por hueco: la elegida y tres más del mismo sorteo. */
    const val SHORTLIST = 4

    /** Si las cuatro están medidas y ninguna llega a plata, se sortean más, de una en una, hasta este tope por hueco. */
    const val SHORTLIST_MAX = 8

    /** Huecos con lista corta a la vez (los primeros libres): lo que se analiza por canción queda acotado. */
    const val SHORTLIST_SLOTS = 2

    /** Mejora mínima de nota para cambiar en vivo la que ya está en la cola. */
    const val CLEAR_GAIN = 0.15

    /** Cambios del selector por hueco: sin vaivenes en la cola que se ve. */
    const val MAX_SWAPS = 2

    /** Sorteos por hueco como mucho (las ya medidas que no mejorarían nada no cuentan como candidatas, pero cuestan). */
    const val MAX_DRAWS = 12

    /** Empate: manda el orden del sorteo (la primera es la que eligió el DJ). */
    private const val TIE = 0.02

    data class Judgement(
        /** 0..1: lo bien que sonaría la transición. */
        val score: Double,
        /** Nivel de mezcla del DJ: oro 4, plata 3, bronce 2, solo tempo 1, sin medir 0, lejos −1. */
        val tier: Int,
        /** Estilo del puente que sacaría el planificador (null: falta el análisis de alguna). */
        val style: DjBridgeStyle?,
        /** Mashup o cuadre de beats con tempo y tono dentro. */
        val clean: Boolean,
        /** Se puede mezclar (al menos tempo, o un estilo rítmico según el planificador). */
        val viable: Boolean,
    ) {
        fun describe(): String = buildString {
            append(style?.label ?: "sin plan")
            append(", ")
            append(
                when (tier) {
                    4 -> "oro"
                    3 -> "plata"
                    2 -> "bronce"
                    1 -> "solo tempo"
                    0 -> "sin medir"
                    else -> "lejos"
                },
            )
            append(", nota %.2f".format(score))
        }
    }

    /** Preferencias de Iago (11–13/12): mashup y cuadre antes que voz encima o bucle; vinilo antes que corte; fundidos al final. */
    fun styleScore(style: DjBridgeStyle): Double = when (style) {
        DjBridgeStyle.ClubMashup -> 1.0
        DjBridgeStyle.BeatMatchLongMix -> 0.95
        DjBridgeStyle.VocalCarryover -> 0.88
        DjBridgeStyle.OutroLoopMix -> 0.82
        DjBridgeStyle.LyricLoopCut -> 0.72
        DjBridgeStyle.DropSwap -> 0.70
        DjBridgeStyle.BrakeCut -> 0.55
        DjBridgeStyle.EnergyDropCut -> 0.42
        DjBridgeStyle.OutroTail -> 0.38
        DjBridgeStyle.FilterEcho -> 0.30
        DjBridgeStyle.WashOutFade -> 0.25
        DjBridgeStyle.SmartFade -> 0.20
    }

    /**
     * Nivel de mezcla. Pasar de bronce (tono que choca, entrada sin batería) a plata ya es mejora clara por sí solo;
     * de plata a oro, no (banco `graves56`: con plata frente a bronce por debajo de [CLEAR_GAIN], 27 de 205 mezclas
     * que cuadraban de tempo se quedaban con el tono chocando).
     */
    fun tierScore(tier: Int): Double = when {
        tier >= 4 -> 1.0
        tier == 3 -> 0.85
        tier == 2 -> 0.50
        tier == 1 -> 0.35
        tier == 0 -> 0.30
        else -> 0.0
    }

    /** null: sin nada medido de la candidata (no se puede juzgar todavía). */
    fun judge(tier: Int, style: DjBridgeStyle?): Judgement? {
        if (tier == 0 && style == null) return null
        val t = tierScore(tier)
        val s = style?.let(::styleScore)
        val clean = tier >= 3 && (style == DjBridgeStyle.ClubMashup || style == DjBridgeStyle.BeatMatchLongMix)
        val viable = tier >= 2 || (s != null && s >= 0.7)
        val base = if (s == null) t else 0.6 * t + 0.4 * s
        return Judgement((base + if (clean) 0.05 else 0.0).coerceIn(0.0, 1.0), tier, style, clean, viable)
    }

    /**
     * El índice de [options] por el que cambiar la de la cola ([current], en [currentIndex]), o null si no hay mejora
     * clara. La mejor por nota; en empate, la primera (el orden del sorteo del DJ conserva su variedad). Sin medir la de
     * la cola, solo un mashup limpio ya medido la cambia.
     */
    fun choose(options: List<Judgement?>, currentIndex: Int): Int? {
        var best = -1
        for (i in options.indices) {
            val j = options[i] ?: continue
            if (best < 0 || j.score > options[best]!!.score + TIE) best = i
        }
        if (best < 0 || best == currentIndex) return null
        val chosen = options[best]!!
        val current = options.getOrNull(currentIndex) ?: return if (chosen.clean) best else null
        if (current.clean && !chosen.clean) return null
        return when {
            chosen.score >= current.score + CLEAR_GAIN -> best
            !current.viable && chosen.viable && chosen.score > current.score + 0.05 -> best
            else -> null
        }
    }

    /**
     * Un mashup limpio en la cola ya no lo mejora nada ([choose] pide otro limpio y [CLEAR_GAIN] más de nota, y un limpio
     * vale al menos 0,94): no hace falta sortear ni analizar alternativas.
     */
    fun settled(current: Judgement?): Boolean = current?.clean == true

    /**
     * Si una candidata sorteada merece un hueco de la lista corta: sin medir, sí (hay que analizarla para saberlo); medida,
     * solo si [choose] la pondría en lugar de la de la cola (o, sin medir la de la cola, si se puede mezclar). Así lo que
     * se analiza por adelantado es lo que puede cambiar algo, no lo que el DJ ya sabe que no encaja.
     */
    fun worthAChoice(current: Judgement?, candidate: Judgement?): Boolean = when {
        candidate == null -> true
        current == null -> candidate.viable
        else -> choose(listOf(current, candidate), 0) != null
    }

    /** El estilo que daría el planificador del puente en DJ Club de [a] a [b]; null sin compases en alguna o si falla. */
    fun plannedStyle(
        a: AudioMetrics,
        b: AudioMetrics,
        aLyrics: Lyrics.Synced?,
        bLyrics: Lyrics.Synced?,
        aDurationMs: Long,
        bDurationMs: Long,
        context: DjSelectionContext,
    ): DjBridgeStyle? {
        if (a.bars.isEmpty() || b.bars.isEmpty()) return null
        return runCatching {
            DjBridgePlanner.plan(
                outgoingDurationMs = aDurationMs.takeIf { it > 0L } ?: a.durationMs,
                incomingDurationMs = bDurationMs.takeIf { it > 0L } ?: b.durationMs,
                configuredFadeMs = context.fadeMs.coerceAtLeast(1_000L),
                outgoingAudio = a,
                incomingAudio = b,
                outgoingLyrics = aLyrics,
                incomingLyrics = bLyrics,
                djMode = DjMode.Club,
                isDjSession = true,
                autoLength = true,
                recentStyles = context.recentStyles,
                stemsAvailable = context.stems,
            ).style
        }.getOrNull()
    }
}
