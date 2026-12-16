package io.github.iaguito22.oto.dj.stems

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Cuánto tarda la separación de stems y si llega a tiempo a la mezcla. Común a PC y Android.
 *
 * El coste del MDX-Net va por trozos fijos de 255 tramas STFT (5,92 s a 44,1 kHz, con 0,74 s de solape): casi todo el
 * tiempo es la inferencia ONNX de cada trozo (medido 11/12: STFT e ISTFT < 4 %), y un trozo a medias cuesta lo mismo
 * que uno entero. Por eso el tiempo se estima en trozos y no en segundos de audio.
 */
object StemTiming {
    private const val HOP = 1_024
    private const val CHUNK_FRAMES = (MdxNetStemSeparator.DEFAULT_DIM_T - 1) * HOP
    private const val OVERLAP_FRAMES = 32 * HOP
    private const val STEP_FRAMES = CHUNK_FRAMES - OVERLAP_FRAMES

    /** Trozos de inferencia que necesita una ventana de [windowMs] (mismo bucle que `MdxNetStemSeparator`). */
    fun chunksFor(windowMs: Long): Int {
        if (windowMs <= 0L) return 0
        val frames = (windowMs * MdxNetStemSeparator.MODEL_SAMPLE_RATE / 1_000.0).roundToLong()
        if (frames <= CHUNK_FRAMES) return 1
        return 1 + ceil((frames - CHUNK_FRAMES).toDouble() / STEP_FRAMES).toInt()
    }

    /** Tiempo estimado para separar ventanas de esas duraciones con [msPerChunk] por trozo. */
    fun estimateMs(windowsMs: List<Long>, msPerChunk: Long): Long = windowsMs.sumOf { chunksFor(it).toLong() } * msPerChunk

    /**
     * Tiempo que se puede dar a la separación cuando faltan [msUntilPreRoll] ms para que empiece a sonar el puente:
     * lo que queda menos [reserveMs] (decodificar, renderizar y armar el puente). Nunca negativo.
     */
    fun budgetMs(msUntilPreRoll: Long, reserveMs: Long): Long = max(0L, msUntilPreRoll - reserveMs)

    /**
     * Si el planificador puede contar con stems: la mezcla con stems más larga del modo ([worstCaseChunks]) tiene que
     * caber en el tiempo que queda hasta la mezcla. Sin medida todavía se usa [fallbackMsPerChunk].
     */
    fun canPlanStems(
        msUntilMix: Long,
        msPerChunk: Long?,
        fallbackMsPerChunk: Long,
        worstCaseChunks: Int = WORST_CASE_CHUNKS,
    ): Boolean {
        val perChunk = msPerChunk ?: fallbackMsPerChunk
        return worstCaseChunks * perChunk + PLAN_RESERVE_MS <= msUntilMix
    }

    /** Trozos de la mezcla con stems más larga del modo Club (ClubMashup de 14 compases, ~28 s: 6 de A + 7 de B). */
    const val WORST_CASE_CHUNKS = 13

    /** Fuera del modo Club: mashup de 8 compases a ~90 BPM (~21 s: 4 de A + 5 de B). */
    const val NORMAL_WORST_CASE_CHUNKS = 9

    /**
     * Trozos del DJ Club largo (mashup de ~1 min, `DjBridgePlanner.clubLongMs`): ~13 de A y ~14 de B (estirado), con
     * margen. En el PC de Iago, 106 s de stems para uno de 58 s (12/12).
     */
    const val LONG_CLUB_CHUNKS = 28

    /** Pre-roll del puente (lo que suena de A antes del cruce), para [longClubFromMs]. */
    private const val LONG_CLUB_PREROLL_MS = 8_000L

    /**
     * Desde qué punto de A puede empezar un DJ Club largo si A va por [positionMs]: sus stems ([LONG_CLUB_CHUNKS] a
     * [msPerChunk], o [fallbackMsPerChunk] sin medida) más [PLAN_RESERVE_MS] y el pre-roll tienen que caber antes.
     */
    fun longClubFromMs(positionMs: Long, msPerChunk: Long?, fallbackMsPerChunk: Long): Long =
        positionMs + LONG_CLUB_CHUNKS * (msPerChunk ?: fallbackMsPerChunk) + PLAN_RESERVE_MS + LONG_CLUB_PREROLL_MS

    /**
     * Cuánto antes del pre-roll se empiezan a separar los stems de un puente que tarda [estimateMs]: 1,5 veces lo
     * estimado más márgenes, hasta [maxLeadMs]; para los largos (DJ Club largo), al menos lo estimado más 30 s.
     */
    fun prefetchLeadMs(estimateMs: Long, armLeadMs: Long, maxLeadMs: Long): Long =
        (armLeadMs + estimateMs * 3 / 2 + 8_000L).coerceIn(armLeadMs + 5_000L, max(maxLeadMs, estimateMs + 30_000L))

    /**
     * Decide si arrancar ya la precarga en segundo plano de stems:
     * - Si el slot `01` ya está bloqueado ([slot01Locked]), arranca en cuanto falta más de [armLeadMs] para el pre-roll
     *   (aprovechando toda la canción A para separar sin apuros).
     * - Si aún no está bloqueado, espera a la ventana [prefetchLeadMs].
     */
    fun shouldStartEarlyPrefetch(
        leftToPreRollMs: Long,
        armLeadMs: Long,
        estimateMs: Long,
        maxLeadMs: Long,
        slot01Locked: Boolean,
    ): Boolean {
        if (leftToPreRollMs <= armLeadMs) return false
        if (slot01Locked) return true
        return leftToPreRollMs <= prefetchLeadMs(estimateMs, armLeadMs, maxLeadMs)
    }

    /** Margen de [canPlanStems]: decodificar, renderizar y que el puente esté armado antes del preRoll. */
    const val PLAN_RESERVE_MS = 20_000L

    /** Suposición de partida antes de la primera medida (PC de Iago con carga: 2,5–4,8 s por trozo con 4 hilos). */
    const val DESKTOP_FALLBACK_MS_PER_CHUNK = 4_000L

    /** Suposición de partida en Android (2 hilos de CPU; sin medir en el Nothing: ~3× el PC). */
    const val ANDROID_FALLBACK_MS_PER_CHUNK = 9_000L
}
