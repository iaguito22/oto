package io.github.iaguito22.oto.dj

import kotlin.math.roundToLong

object ChorusSafety {
    /**
     * Lo que aún suena de A durante el cruce de [plan]: en un puente, hasta su corte (lo de después, respiro y entrada, ya
     * es B); si no, el cruce entero. Mirar el cruce entero impedía un corte en drop justo antes del estribillo de A
     * (Battlecry → Energy, 24/11: en el PC no empezaba nunca; en el móvil se aplazaba hasta pasado el estribillo).
     */
    fun outgoingSpanMs(plan: DjTransitionPlan): Long =
        plan.bridgeSpec?.let { (it.cueOutEndMs - it.cueOutStartMs).coerceIn(0L, plan.fadeDurationMs) } ?: plan.fadeDurationMs

    fun allowsLive(sourcePositionMs: Long, fadeMs: Long, sourceSpeed: Double, outgoing: List<SongSection>): Boolean =
        !SongSections.overlapsChorus(sourcePositionMs, sourcePositionMs + (fadeMs * sourceSpeed).roundToLong(), outgoing)

    /**
     * Lo mismo para [plan] empezando en [sourcePositionMs]. En un corte ([DjBridgeStyle.EnergyDropCut]) A suena tal cual
     * hasta el corte y nada después: solo importa dónde corta ([cutAllowed]). Mirar todo su arranque impedía el corte con
     * eco al acabar un estribillo (su último beat es estribillo) y la mezcla nunca empezaba.
     */
    private fun isCutStyle(style: DjBridgeStyle?): Boolean =
        style == DjBridgeStyle.EnergyDropCut || style == DjBridgeStyle.DropSwap || style == DjBridgeStyle.BrakeCut

    fun allowsLive(plan: DjTransitionPlan, sourcePositionMs: Long, sourceSpeed: Double, outgoing: List<SongSection>): Boolean {
        val spec = plan.bridgeSpec
        // El relevo en el cierre de la frase acaba con el estribillo final de A a propósito (el plan ya lo comprobó): solo
        // no vale si, al arrancar tarde, A fuera a sonar más allá del final planeado.
        if (spec?.phraseHandoff == true || (spec?.style == DjBridgeStyle.OutroTail && spec.allowOutroChorusOverlap)) {
            return sourcePositionMs + (outgoingSpanMs(plan) * sourceSpeed).roundToLong() <= spec.cueOutEndMs + HANDOFF_LATE_MS
        }
        return if (isCutStyle(spec?.style)) cutAllowed(sourcePositionMs + outgoingSpanMs(plan), outgoing)
        else allowsLive(sourcePositionMs, outgoingSpanMs(plan), sourceSpeed, outgoing)
    }

    /** Retraso al arrancar el relevo en el cierre de la frase que aún vale (el bucle de mezclas mira cada 100 ms). */
    private const val HANDOFF_LATE_MS = 400L

    /**
     * Un corte en [cutMs] no interrumpe ningún estribillo: o antes de que empiece (ni un ms dentro: se oiría su golpe) o
     * en su último segundo, tras su última palabra (con tiempos estimados el bloque acaba hasta 1 s después de ella, ver
     * `SongSections.sungEnd`; que no corte una palabra lo mira quien planifica).
     */
    fun cutAllowed(cutMs: Long, outgoing: List<SongSection>): Boolean =
        outgoing.none { it.isChorus && cutMs > it.startMs && cutMs < it.endMs - CUT_END_SLACK_MS }

    private const val CUT_END_SLACK_MS = 1_000L

    fun allows(spec: DjBridgeSpec, outgoing: List<SongSection>, incoming: List<SongSection>): Boolean {
        if (spec.transitionDurationMs <= 0L) return true
        val entry = spec.entryInMs + spec.kickShiftMs.roundToLong()
        if (isCutStyle(spec.style)) {
            return cutAllowed(spec.cueOutEndMs, outgoing) && incoming.none { it.isChorus && entry > it.startMs && entry < it.endMs }
        }
        val overlapStart = if (spec.style == DjBridgeStyle.OutroTail) {
            spec.outroIncomingOffsetMs?.let { spec.cueOutStartMs + it } ?: spec.cueOutEndMs
        } else spec.cueOutStartMs
        val outgoingOk = spec.allowOutroChorusOverlap ||
            overlapStart == spec.cueOutEndMs ||
            !SongSections.overlapsChorus(overlapStart, spec.cueOutEndMs, outgoing)
        return outgoingOk &&
            incoming.none { it.isChorus && entry > it.startMs && entry < it.endMs }
    }

    fun allows(plan: DjTransitionPlan, outgoing: List<SongSection>, incoming: List<SongSection>): Boolean {
        if (plan.fadeDurationMs <= 0L) return true
        plan.bridgeSpec?.let { return allows(it, outgoing, incoming) }
        return !SongSections.overlapsChorus(plan.outgoingFadeStartMs,
            plan.outgoingFadeStartMs + (plan.fadeDurationMs * plan.outgoingSpeed).roundToLong(), outgoing) &&
            incoming.none { it.isChorus && plan.incomingStartMs > it.startMs && plan.incomingStartMs < it.endMs }
    }
}
