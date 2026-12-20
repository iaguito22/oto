package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.StemTiming

/**
 * Plazo de los stems contra el plan de verdad (16/12, ronda app 1). `StemTiming.canPlanStems` decide si el plan puede contar
 * con stems mirando lo que queda de A hasta su final, pero la mezcla puede empezar mucho antes. En «good guy» → FUNERAL el
 * plan con stems pedía 121 s de separación con 112 s hasta su pre-roll: el móvil ni lo intentó y el mashup sonó sin stems,
 * con las dos voces encima («voces que chocan», 2). Si los stems de un plan que los necesita ([DjBridgeSpec.useStems]) no
 * caben antes de su pre-roll, se vuelve a planear sin ellos y el planificador elige algo que funcione así. Los estilos que
 * solo los aprovechan si llegan (el cuadre de beats) no cambian.
 *
 * Desde el mismo día es el único criterio: el peor caso de `canPlanStems` ya no se usa en la app. La estimación descuenta
 * lo que ya está en la caché en disco (los stems adelantados de la mezcla siguiente), así que una canción que entra tarde
 * conserva su plan con stems si ya están separados.
 */
object StemDeadline {
    inline fun plan(
        stemsOk: Boolean,
        /** Ya se separan o ya están separados para esta pareja: el plan se mantiene (como `hasStemWork`). */
        stemWorkInProgress: Boolean,
        positionMs: Long,
        msPerChunk: Long?,
        fallbackMsPerChunk: Long,
        /** Lo que cuesta decodificar, renderizar y armar el puente (8 s en Android, 5 s en el PC). */
        reserveMs: Long,
        estimateMs: (DjBridgeSpec, Long) -> Long = { spec, perChunk -> DjBridgeRenderer.estimateTransitionStemsMs(spec, perChunk) },
        plan: (stems: Boolean) -> DjTransitionPlan,
    ): DjTransitionPlan {
        val withStems = plan(stemsOk)
        if (!stemsOk || stemWorkInProgress) return withStems
        val spec = withStems.bridgeSpec ?: return withStems
        if (!spec.useStems) return withStems
        val needed = estimateMs(spec, msPerChunk ?: fallbackMsPerChunk)
        if (needed <= StemTiming.budgetMs(spec.preRollStartMs - positionMs, reserveMs)) return withStems
        return plan(false)
    }
}
