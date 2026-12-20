package io.github.iaguito22.oto.playback

import kotlin.math.roundToLong

/**
 * Lo que tarda B en sonar tras saltar a ella con el puente sonando (se suma al salto) y tras recolocarla. Se aprende en
 * cada puente y se guarda entre procesos: antes volvía a 150/200 ms en cada arranque y en el Nothing (B tarda ~450–680 ms)
 * la primera mezcla de cada sesión entraba ~420 ms tarde; los pulsos (como mucho ~100 ms cada uno) no lo cerraban y la
 * salida de «Mezclando» acababa en una recuperación con salto (logcat del 15-16/12: 4 de 4 procesos).
 */
internal class BridgeSeekLead(
    private val load: (String) -> Long?,
    private val save: (String, Long) -> Unit,
) {
    var jumpMs: Long = load(KEY_JUMP)?.coerceIn(0L, MAX_MS) ?: DEFAULT_JUMP_MS
        private set
    var reseekMs: Long = load(KEY_RESEEK)?.coerceIn(0L, MAX_MS) ?: DEFAULT_RESEEK_MS
        private set

    data class InitialSeek(val targetMs: Long, val clamped: Boolean)

    /** Posición inicial de B al saltar durante el puente; `clamped` indica que aún era pronto y se recortó a 0. */
    fun planInitialSeek(handoffBTrackMs: Long, remainingBeforeDryB: Long, priorShiftB: Long): InitialSeek {
        val raw = handoffBTrackMs - remainingBeforeDryB - priorShiftB + jumpMs
        return if (raw < 0L) InitialSeek(0L, clamped = true) else InitialSeek(raw, clamped = false)
    }

    /** B iba [errMs] por detrás de donde debía tras saltar: corrige el adelanto. Devuelve el de antes. */
    fun learnJump(errMs: Long, clamped: Boolean = false): Long {
        val old = jumpMs
        if (clamped) return old
        jumpMs = (jumpMs + (errMs * 0.6).roundToLong()).coerceIn(0L, MAX_MS)
        if (jumpMs != old) save(KEY_JUMP, jumpMs)
        return old
    }

    /** Igual tras recolocar B. */
    fun learnReseek(errMs: Long) {
        val old = reseekMs
        reseekMs = (reseekMs + (errMs * 0.65).roundToLong()).coerceIn(0L, MAX_MS)
        if (reseekMs != old) save(KEY_RESEEK, reseekMs)
    }

    companion object {
        /** De partida, cerca de lo medido en el Nothing (lo aprendido manda después). */
        const val DEFAULT_JUMP_MS = 520L
        const val DEFAULT_RESEEK_MS = 450L
        const val MAX_MS = 900L
        const val KEY_JUMP = "bridge_jump_lead_ms"
        const val KEY_RESEEK = "bridge_reseek_lead_ms"
    }
}
