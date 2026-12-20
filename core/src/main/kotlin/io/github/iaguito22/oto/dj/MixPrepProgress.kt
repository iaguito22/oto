package io.github.iaguito22.oto.dj

/**
 * Fase real de preparación de la siguiente mezcla, común a escritorio y Android.
 */
enum class MixPrepStage {
    /** Descarga/carga del tema siguiente (`bufferedFraction`). */
    LoadingNext,
    /** Análisis rítmico y estructura musical (Beat This! / envelopes). */
    Analyzing,
    /** Elección de punto de salida/entrada y estilo de transición. */
    Planning,
    /** Decodificación de los tramos A y B en PCM. */
    DecodingSlices,
    /** Separación vocal/instrumental por IA (MDX-Net o proceso aparte). */
    SeparatingStems,
    /** Render DSP del puente (WSOLA, EQ, capas, relevo vocal, limitador). */
    RenderingBridge,
    /** Cálculo de sincronía y armado en el motor de audio. */
    Arming,
}

/**
 * Estado ligero de progreso real durante la preparación de una mezcla.
 *
 * Cuando la mezcla está lista (`ready == true`), el plan decide no mezclar o se cancela la preparación,
 * no existe progreso activo (`null`), garantizando cero actividad visual en reposo.
 */
data class MixPrepProgress(
    val nextId: String,
    val stage: MixPrepStage,
    /** Progreso global aproximado en `0f..1f`, o `null` si la fase es indeterminada. */
    val fraction: Float? = null,
    /** Contador de sub-paso completado dentro de la fase actual (p. ej. trozo ONNX X). */
    val stepDone: Int? = null,
    /** Total de sub-pasos de la fase actual (p. ej. de Y trozos ONNX). */
    val stepTotal: Int? = null,
    /** Etiqueta legible del estilo elegido si ya se conoce (p. ej. «Mashup», «Cuadre de beats»). */
    val style: String? = null,
) {
    companion object {
        /**
         * Mapea el avance interno de [stage] (`stageFraction` en `0f..1f`) a una fracción global monotónica `0f..1f`.
         * [withStems] reserva más peso visual a [MixPrepStage.SeparatingStems] cuando el puente usa IA de stems.
         */
        fun globalFraction(
            stage: MixPrepStage,
            stageFraction: Float = 0f,
            withStems: Boolean = true,
        ): Float {
            val u = stageFraction.coerceIn(0f, 1f)
            val (lo, hi) = if (withStems) {
                when (stage) {
                    MixPrepStage.LoadingNext -> 0.00f to 0.14f
                    MixPrepStage.Analyzing -> 0.14f to 0.34f
                    MixPrepStage.Planning -> 0.34f to 0.38f
                    MixPrepStage.DecodingSlices -> 0.38f to 0.44f
                    MixPrepStage.SeparatingStems -> 0.44f to 0.90f
                    MixPrepStage.RenderingBridge -> 0.90f to 0.96f
                    MixPrepStage.Arming -> 0.96f to 0.99f
                }
            } else {
                when (stage) {
                    MixPrepStage.LoadingNext -> 0.00f to 0.20f
                    MixPrepStage.Analyzing -> 0.20f to 0.52f
                    MixPrepStage.Planning -> 0.52f to 0.60f
                    MixPrepStage.DecodingSlices -> 0.60f to 0.72f
                    MixPrepStage.SeparatingStems -> 0.72f to 0.72f
                    MixPrepStage.RenderingBridge -> 0.72f to 0.92f
                    MixPrepStage.Arming -> 0.92f to 0.99f
                }
            }
            return (lo + (hi - lo) * u).coerceIn(0f, 0.99f)
        }
    }
}
