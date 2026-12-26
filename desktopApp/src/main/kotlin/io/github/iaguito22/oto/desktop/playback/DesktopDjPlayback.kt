package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.ChorusSafety
import io.github.iaguito22.oto.dj.AdhdPlanner
import io.github.iaguito22.oto.dj.AdhdSegment
import io.github.iaguito22.oto.dj.SongSection
import io.github.iaguito22.oto.dj.SongSections
import io.github.iaguito22.oto.dj.DjTransitionPlan
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.DjCrossfadeFallback

internal sealed interface TransitionAction {
    data object None : TransitionAction
    data class StartCrossfade(val durationMs: Long, val plan: DjTransitionPlan? = null, val fallback: Boolean = false) : TransitionAction
    data object FinishTrackNow : TransitionAction
}

/** Veces que se vuelve a pedir la cola del DJ si sale vacía (perfil vacío o red lenta). */
internal const val DJ_REFILL_RETRIES = 6

/** Espera antes del reintento [attempt] (desde 0) de una cola del DJ vacía: 3, 6, 9… s; null tras [DJ_REFILL_RETRIES]. */
internal fun djRefillRetryMs(attempt: Int): Long? =
    if (attempt in 0 until DJ_REFILL_RETRIES) 3_000L * (attempt + 1) else null

/** Plazo para leer de la caché stems ya separados (es inmediato; el separador corta con menos de 1 s). */
internal const val CACHED_STEMS_MS = 2_000L

/**
 * Plazo de la separación de stems de un puente. Con todas sus ventanas en caché ([estimateMs] 0) basta leerlas, aunque
 * ya no quede plazo: antes se tiraban los stems adelantados al armar tarde (registro del 20/12, 3 de 3).
 */
internal fun stemSeparationBudgetMs(estimateMs: Long?, budgetMs: Long): Long =
    if (estimateMs == 0L) maxOf(budgetMs, CACHED_STEMS_MS) else budgetMs

/**
 * Planifica cuando arrancar la mezcla entre pistas (modo normal y DJ rapido ADHD)
 * y calcula el tiempo real escuchado dentro del segmento activo.
 */
/**
 * El corte en drop en el PC (Iago, 25/11: «debería dejar sonar el runner up del preestribillo, cortar justo en el peak y
 * no dejar sonar el drop/estribillo, y dejar un poco de silencio con eco y reverb hasta que entra la otra canción, en
 * plan dar incertidumbre»). Antes el PC lo hacía como un fundido de 3,5 s y se oía el drop de A mientras bajaba.
 * Todo va en ms de cada canción ([BandsCue]): A se corta en [cutMs] y queda su eco (a pulso) y una reverb que se apagan
 * antes de que entre B; B suena solo desde un respiro con filtro (riser) justo antes de [entryMs] y entra entera en él.
 */
internal data class DropCutScript(
    val cutMs: Long,
    val gapMs: Long,
    val entryMs: Long,
    /** Dónde arranca B (en silencio) para tener su riser. */
    val bStartMs: Long,
    val outgoing: List<BandsCue>,
    val incoming: List<BandsCue>,
) {
    /** Cuándo (posición de A) hay que arrancar B para que llegue a [entryMs] al acabar el silencio, si tarda [lagMs] en sonar. */
    fun resumeBAtMs(lagMs: Long): Long = cutMs + gapMs - (entryMs - bStartMs) - lagMs
}

internal object DesktopTransitionPlanner {
    /**
     * El puente pre-renderizado que se arma para [plan]: null si no lo hay, si pasa del final de A o si pisa un estribillo.
     * También «Enlace al final» (Iago, 12/12: como en el móvil); sin puente, ese plan no mezcla y queda el respaldo.
     */
    fun bridgeSpecFor(
        plan: DjTransitionPlan?,
        durationMs: Long,
        outgoingSections: List<SongSection>,
        incomingSections: List<SongSection>,
    ): io.github.iaguito22.oto.dj.DjBridgeSpec? = plan?.bridgeSpec?.takeIf {
        it.cueOutEndMs <= durationMs && ChorusSafety.allows(it, outgoingSections, incomingSections)
    }

    /** El corte en drop del plan ([DjBridgeStyle.EnergyDropCut]) como cambios de mezcla en cada canción. */
    fun dropCutScript(spec: io.github.iaguito22.oto.dj.DjBridgeSpec): DropCutScript {
        val cut = spec.cueOutEndMs
        val pickup = spec.pickupMs.coerceAtLeast(250L)
        val gap = spec.silenceMs.coerceIn(400L, 3_200L)
        val bpm = when {
            spec.bpmA <= 20.0 -> 120.0
            spec.bpmA < 85.0 -> spec.bpmA * 2.0
            spec.bpmA > 168.0 -> spec.bpmA * 0.5
            else -> spec.bpmA
        }
        val beat = 60_000.0 / bpm
        // El eco repite el último beat antes del corte: cabe en lo que suena desde que empieza la mezcla.
        val echoDelay = minOf(spec.echoDelayMs.toLong(), pickup - 120L).coerceIn(200L, 950L).toInt()
        // Como el puente (`renderEnergyDropCut`, 11/12): A baja en su último pulso, la cola no se ahoga a
        // −36 dB (se apaga sola y cede su sitio al riser de B) y B asoma antes y entra en su «1» un poco por debajo.
        val usualFade = (beat * 0.75).toLong().coerceIn(300L, pickup)
        // Si la última palabra de A acaba tarde, el plan acorta la bajada (`DjBridgeSpec.exitFadeMs`, votos del 11/12:
        // «cortan el romance»): A no baja encima de ella.
        val fade = if (spec.exitFadeMs > 0L) minOf(usualFade, spec.exitFadeMs) else usualFade
        val breath = (beat * 0.8).toLong().coerceIn(200L, gap / 2)
        val riser = maxOf((beat * 1.5).toLong(), gap * 6 / 10).coerceIn(450L, 1_800L).coerceAtMost(gap * 9 / 10)
        val fill = MixBands(echoWet = 0.001f, echoFeedback = 0.5f, echoDelayMs = echoDelay, reverbWet = 0.001f)
        // Como el puente del móvil (`renderEnergyDropCut`: 0,72 eco + 0,22 reverb): la cola, por debajo del seco.
        val tail = MixBands(overall = 0f, echoWet = 0.6f, echoFeedback = 0.5f, echoDelayMs = echoDelay, reverbWet = 0.18f)
        val fading = tail.copy(echoWet = 0.25f, reverbWet = 0.08f)
        val outgoing = listOf(
            BandsCue(cut - pickup - 50L, fill),
            BandsCue(cut - fade, fill),
            BandsCue(cut, tail, ramp = true),
            BandsCue(cut + gap - breath, tail),
            BandsCue(cut + gap, fading, ramp = true),
            BandsCue(cut + gap + 250L, fading.copy(echoWet = 0f, reverbWet = 0f), ramp = true),
        )
        val entry = spec.entryInMs
        val riserFrom = entry - riser
        val bStart = (riserFrom - 250L).coerceAtLeast(0L)
        val incoming = buildList {
            add(BandsCue(0L, MixBands(overall = 0f)))
            if (riserFrom > bStart) {
                add(BandsCue(riserFrom, MixBands(overall = 0.16f, low = 0.15f, mid = 0.35f, high = 0.1f)))
                add(BandsCue(entry - 15L, MixBands(overall = 0.8f, low = 0.5f, mid = 1f, high = 1f), ramp = true))
                add(BandsCue(entry, MixBands(overall = 0.8f)))
            } else {
                add(BandsCue(entry, MixBands(overall = 0.55f)))
            }
            add(BandsCue(entry + 350L, MixBands.NEUTRAL, ramp = true))
        }
        return DropCutScript(cut, gap, entry, bStart, outgoing, incoming)
    }

    /**
     * El fundido que se pide al planificador, como el móvil (`Crossfade`, `baseFade`): en DJ rápido la mezcla del trozo
     * que suena (o 3 s si el trozo no tiene); en el DJ, la de Ajustes o 3 s si es 0. Antes el PC pedía en DJ rápido la de
     * Ajustes (hasta 9,5 s de mezcla por defecto en el planificador, donde el móvil pedía la del trozo) y en el DJ con
     * 0 s en Ajustes no pedía puente.
     */
    fun planFadeMs(configuredFadeSeconds: Int, outgoingAdhd: AdhdSegment?, djSession: Boolean): Long {
        val base = outgoingAdhd?.mixOutDurationMs ?: (configuredFadeSeconds.coerceAtLeast(0) * 1000L)
        return if (djSession && base <= 0L) 3_000L else base
    }

    fun effectiveAdhdCrossfadeMs(configuredFadeSeconds: Int, ramSaver: Boolean): Long {
        if (ramSaver) return 0L
        val configured = configuredFadeSeconds.coerceAtLeast(0) * 1000L
        return if (configured > 0L) configured else AdhdPlanner.DEFAULT_MIX_MS
    }

    fun evaluate(
        positionMs: Long,
        durationMs: Long,
        playing: Boolean,
        buffering: Boolean,
        configuredFadeSeconds: Int,
        ramSaver: Boolean,
        crossfadeSupported: Boolean,
        nextReady: Boolean,
        adhdSegment: AdhdSegment?,
        plan: DjTransitionPlan? = null,
        outgoingSections: List<SongSection> = emptyList(),
    ): TransitionAction {
        if (!playing || buffering) return TransitionAction.None
        // Plan sin mezcla (no cabe sin pisar un estribillo): en DJ rápido el trozo sigue saliendo por su salida corta,
        // que ya respeta estribillos y uniones; sin trozo, hasta el final natural. Antes también el DJ rápido esperaba al
        // final y la canción sonaba entera (medido en el móvil el 17/11; Android ya sale por el trozo).
        // «Enlace al final» con su puente armado lo toca el motor ([bridgeSpecFor]); esto solo decide si no se armó.
        if (plan?.bridgeSpec?.style == DjBridgeStyle.OutroTail) return TransitionAction.None
        if (plan != null && plan.fadeDurationMs <= 0L) {
            return if (adhdSegment != null && phraseSafeExit(adhdSegment, adhdSegment.endMs, outgoingSections, durationMs) < durationMs &&
                forcedExitDue(adhdSegment, positionMs, outgoingSections, durationMs)) TransitionAction.FinishTrackNow
            else TransitionAction.None
        }
        if (plan != null && positionMs < plan.outgoingFadeStartMs) return TransitionAction.None
        if (plan != null && crossfadeSupported && !ramSaver && nextReady && plan.fadeDurationMs > 0L) {
            if (positionMs >= plan.outgoingFadeStartMs && liveSafe(plan, positionMs, outgoingSections)) {
                return TransitionAction.StartCrossfade(plan.fadeDurationMs, plan)
            }
            if (adhdSegment != null && forcedExitDue(adhdSegment, positionMs, outgoingSections, durationMs)) {
                return TransitionAction.FinishTrackNow
            }
            return TransitionAction.None
        }
        if (adhdSegment != null) {
            // Ya pasado el trozo (p. ej. tras esperar al plan sin que llegue): fundido corto, no 10 s a ciegas.
            val mixMs = if (positionMs >= adhdSegment.endMs) minOf(adhdSegment.mixOutDurationMs, ADHD_LATE_FADE_MS)
                else adhdSegment.mixOutDurationMs
            val safeStart = SongSections.safeExitAt(adhdSegment.fadeOutStartMs, outgoingSections, durationMs, mixMs)
            val safeEnd = phraseSafeExit(adhdSegment, adhdSegment.endMs, outgoingSections, durationMs)
            val canMix = crossfadeSupported && !ramSaver && nextReady && mixMs > 0L &&
                safeStart + mixMs <= durationMs
            if (canMix && positionMs >= safeStart && !SongSections.overlapsChorus(positionMs, positionMs + mixMs, outgoingSections)) {
                return TransitionAction.StartCrossfade(mixMs)
            }
            if (safeEnd < durationMs && forcedExitDue(adhdSegment, positionMs, outgoingSections, durationMs)) {
                return TransitionAction.FinishTrackNow
            }
            return TransitionAction.None
        }
        val fadeMs = if (ramSaver) 0L else configuredFadeSeconds.coerceAtLeast(0) * 1000L
        if (fadeMs <= 0L || !crossfadeSupported || !nextReady) return TransitionAction.None
        if (durationMs < fadeMs * 3L) return TransitionAction.None
        // Lo mismo que se comprueba al empezar (`performCrossfade`): pedir aquí un fundido que allí se cancela por pisar el
        // estribillo rehacía la preparación entera (2 FFmpeg y 1 ffprobe) cada ~150 ms hasta acabar la canción.
        if (durationMs - positionMs <= fadeMs && ChorusSafety.allowsLive(positionMs, fadeMs, 1.0, outgoingSections)) {
            return TransitionAction.StartCrossfade(fadeMs)
        }
        return TransitionAction.None
    }

    /** Lo que el plan del DJ rápido puede salir tras el final del trozo (`DjBridgePlanner.ADHD_OUT_LATE_MS`). */
    const val ADHD_PLAN_WAIT_MS = 8_000L

    /** Fundido sin plan una vez pasado el final del trozo del DJ rápido. */
    const val ADHD_LATE_FADE_MS = 3_000L

    /**
     * DJ rápido: la siguiente ya está cargada pero su plan aún se calcula. Antes, al llegar la bajada del trozo, salía
     * un fundido sin plan («Legacy», 10 s a ciegas: registro del 20/12, 23:42:12). Se espera al plan mientras el plan
     * aún podría salir (hasta [ADHD_PLAN_WAIT_MS] tras el final del trozo y sin acercarse al final de la canción); luego,
     * lo de siempre.
     */
    fun waitsForAdhdPlan(positionMs: Long, durationMs: Long, seg: AdhdSegment?): Boolean =
        seg != null && positionMs < minOf(seg.endMs + ADHD_PLAN_WAIT_MS, durationMs - 4_000L)

    /** Lo mínimo que tiene que faltar para la salida nueva para volver a preparar la mezcla con ella. */
    const val ADHD_CHORUS_REPLAN_LEAD_MS = 12_000L

    /** Como `AdhdPlanner.FALLBACK_END_MARGIN_MS` (interno de :core): la salida no se pega al final de la canción. */
    private const val ADHD_END_MARGIN_MS = 2_000L

    /**
     * DJ rápido: el plan no mezcla porque la salida del trozo cae en un estribillo («Sin mezcla: proteger el estribillo
     * completo»). Antes el trozo seguía igualmente hasta el final del estribillo y salía con el fundido de respaldo de
     * 3 s (Legacy; registro del 20/12, 23:40:04: 54 s después del trozo). Ahora la salida del trozo pasa a donde de todos
     * modos se iba a salir (tras el estribillo, [SongSections.safeExitAt]) y la mezcla se vuelve a planear allí.
     * null si no procede: el plan mezcla, no hay estribillo en medio, no da tiempo a prepararla o no cabe antes del final.
     */
    fun adhdExitPastChorus(
        seg: AdhdSegment,
        plan: DjTransitionPlan?,
        sections: List<SongSection>,
        durationMs: Long,
        positionMs: Long,
        mixMs: Long,
    ): AdhdSegment? {
        if (plan == null || plan.fadeDurationMs > 0L || plan.bridgeSpec?.style == DjBridgeStyle.OutroTail) return null
        val mix = seg.mixOutDurationMs.takeIf { it > 0L } ?: mixMs
        if (mix <= 0L || durationMs <= 0L) return null
        val exit = SongSections.safeExitAt(seg.fadeOutStartMs, sections, durationMs, mix)
        val end = exit + mix
        if (exit - seg.fadeOutStartMs < 2_000L || exit - positionMs < ADHD_CHORUS_REPLAN_LEAD_MS ||
            end > durationMs - ADHD_END_MARGIN_MS
        ) return null
        return seg.copy(
            endMs = end,
            clipDurationMs = end - seg.startMs,
            fadeOutStartMs = exit,
            mixOutDurationMs = mix,
            exitOnPhrase = false,
            fallbackExit = false,
            forcedPhraseCutMs = null,
        )
    }

    /** El bucle de mezclas mira cada 100 ms: llegar hasta aquí de tarde no mueve la mezcla (el plan ya se comprobó desde su inicio). */
    const val LATE_OK_MS = 400L

    /** Si la mezcla de [plan] puede empezar en [positionMs] sin que A suene dentro de un estribillo. */
    internal fun liveSafe(plan: DjTransitionPlan, positionMs: Long, outgoingSections: List<SongSection>): Boolean {
        val from = if (positionMs - plan.outgoingFadeStartMs in 0L..LATE_OK_MS) plan.outgoingFadeStartMs else positionMs
        return ChorusSafety.allowsLive(plan, from, 1.0, outgoingSections)
    }

    fun withFallback(
        planned: TransitionAction,
        window: DjCrossfadeFallback.Window?,
        positionMs: Long,
        ready: Boolean,
        plan: DjTransitionPlan?,
    ): TransitionAction {
        if (window == null || !ready) return planned
        // Cualquier mezcla ya planificada (plan del DJ, trozo del DJ rápido o fundido configurado) va primero.
        if (planned is TransitionAction.StartCrossfade) return planned
        if (positionMs < window.startMs) return planned
        // Un plan que mezcla y aún no ha llegado a su momento manda: en DJ rápido puede empezar hasta 6 s después del
        // final del trozo (para caer en frase) y el respaldo, que abre 3 s antes de ese final, se le adelantaba
        // (16 de 48 mezclas la noche del 23/11). Pasado su momento sin poder empezar, el respaldo vuelve a valer.
        if (plan != null && plan.fadeDurationMs > 0L && plan.bridgeSpec?.style != DjBridgeStyle.OutroTail &&
            positionMs < plan.outgoingFadeStartMs
        ) return planned
        val remaining = window.endMs - positionMs
        return if (remaining >= 100L) TransitionAction.StartCrossfade(remaining, fallback = true) else planned
    }

    /**
     * Dónde empezará la mezcla y cuánto durará, con las mismas reglas que [evaluate]: el plan si lo hay, si no el
     * trozo del DJ rápido, si no el fundido al final. null si no habrá mezcla.
     */
    fun mixWindow(
        durationMs: Long,
        configuredFadeSeconds: Int,
        ramSaver: Boolean,
        crossfadeSupported: Boolean,
        adhdSegment: AdhdSegment?,
        plan: DjTransitionPlan?,
        outgoingSections: List<SongSection> = emptyList(),
    ): Pair<Long, Long>? {
        if (!crossfadeSupported || ramSaver) return null
        if (plan != null) return if (plan.fadeDurationMs > 0L &&
            plan.bridgeSpec?.style != DjBridgeStyle.OutroTail
        ) plan.outgoingFadeStartMs to plan.fadeDurationMs else null
        if (adhdSegment != null) {
            val at = SongSections.safeExitAt(adhdSegment.fadeOutStartMs, outgoingSections, durationMs, adhdSegment.mixOutDurationMs)
            return if (at + adhdSegment.mixOutDurationMs <= durationMs) at to adhdSegment.mixOutDurationMs else null
        }
        val fadeMs = configuredFadeSeconds.coerceAtLeast(0) * 1000L
        if (fadeMs <= 0L || durationMs < fadeMs * 3L) return null
        return (durationMs - fadeMs) to fadeMs
    }

    /**
     * Salida forzada (sin mezcla) del trozo: fuera de estribillos y, si hay un límite de frase unos compases después,
     * en él, para que el salto no caiga a mitad de compás.
     */
    internal fun phraseSafeExit(seg: AdhdSegment, fromMs: Long, outgoingSections: List<SongSection>, durationMs: Long): Long =
        seg.forcedExitTargetMs(fromMs, outgoingSections, durationMs, 260L)

    /**
     * El objetivo sale del final PREVISTO (no de la posición: si no, cada lectura pasada de un límite buscaba el
     * siguiente y la salida se iba alejando). Llegado el objetivo, se sale en cuanto no se esté dentro de un estribillo.
     */
    internal fun forcedExitDue(seg: AdhdSegment, positionMs: Long, outgoingSections: List<SongSection>, durationMs: Long): Boolean =
        seg.forcedExitDue(positionMs, seg.endMs, outgoingSections, durationMs, 260L)

    fun listenedDurationMs(
        completed: Boolean,
        positionMs: Long,
        durationMs: Long,
        adhdSegment: AdhdSegment?,
        startOffsetMs: Long,
    ): Long {
        if (completed) {
            return adhdSegment?.clipDurationMs ?: durationMs.coerceAtLeast(positionMs)
        }
        val base = adhdSegment?.startMs ?: startOffsetMs
        return (positionMs - base).coerceAtLeast(0L)
    }

    /** Por qué una mezcla sale como fundido de respaldo (para el registro). */
    fun fallbackReason(plan: DjTransitionPlan?, positionMs: Long): String = when {
        plan == null -> "sin plan (la siguiente aún se preparaba)"
        plan.fadeDurationMs <= 0L || plan.bridgeSpec?.style == DjBridgeStyle.OutroTail -> "el plan no mezcla: ${plan.reason}"
        positionMs >= plan.outgoingFadeStartMs -> "el plan no pudo empezar a ${plan.outgoingFadeStartMs / 1000} s"
        else -> "el plan empezaba a ${plan.outgoingFadeStartMs / 1000} s"
    }

    /**
     * Lo oído de la saliente cuando empieza una mezcla en [mixStartMs] de [mixLengthMs]: hasta la mitad del cruce (ahí
     * ya manda la entrante), desde donde empezó a sonar. Antes se apuntaba la canción (o el trozo) entera aunque la
     * mezcla saliera mucho antes; el móvil ya apuntaba la posición al cambiar.
     */
    fun mixOutListenedMs(
        mixStartMs: Long,
        mixLengthMs: Long,
        durationMs: Long,
        adhdSegment: AdhdSegment?,
        startOffsetMs: Long,
    ): Long {
        val until = (mixStartMs + mixLengthMs.coerceAtLeast(0L) / 2).let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }
        return listenedDurationMs(completed = false, positionMs = until, durationMs = durationMs, adhdSegment = adhdSegment, startOffsetMs = startOffsetMs)
    }
}
