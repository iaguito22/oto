package io.github.iaguito22.oto.dj.stems

import kotlinx.coroutines.flow.StateFlow

/** Stems estéreo separados a [sampleRate] Hz: voz aislada + base instrumental. */
data class SeparatedStems(
    val vocals: FloatArray,
    val instrumental: FloatArray,
    val sampleRate: Int,
) {
    val frames: Int get() = minOf(vocals.size, instrumental.size) / 2
}

/** Estado del modelo local ONNX de separación vocal. */
sealed interface StemModelState {
    data object NotInstalled : StemModelState
    data class Downloading(val progress: Float) : StemModelState
    data class Ready(val sizeBytes: Long) : StemModelState
    data class Error(val message: String) : StemModelState
}

/** Ejecutor abstracto del grafo ONNX para desacoplar `:core` de `onnxruntime` nativo. */
interface OnnxTensorRunner {
    val inputShape: LongArray
    fun run(inputNchw: FloatArray, shape: LongArray): FloatArray
    /**
     * Variante sin asignación de salida: escribe el tensor resultante en [outputNchw] (cuando tiene el tamaño exacto)
     * y opcionalmente solicita encoger la arena nativa al terminar ([shrinkArena]).
     */
    fun runInto(
        inputNchw: FloatArray,
        shape: LongArray,
        outputNchw: FloatArray,
        shrinkArena: Boolean = false,
    ): FloatArray = run(inputNchw, shape)
    /** Señaliza terminación cooperativa a una inferencia ONNX en curso (p. ej. `RunOptions.setTerminate(true)`). */
    fun cancelActive() {}
    fun close()
}

/** Separador de voz e instrumental para ventanas concretas de transición. */
interface StemSeparator {
    val isAvailable: Boolean
    val modelState: StateFlow<StemModelState>

    /** Reparto del tiempo de la última separación (modelo, STFT, iSTFT, resto), o `null` si no se mide. */
    val lastTimingBreakdown: String? get() = null

    suspend fun separate(
        stereoPcm: FloatArray,
        sampleRate: Int,
        cacheKey: String? = null,
        timeoutMs: Long = 12_000L,
    ): SeparatedStems?

    /**
     * Igual que [separate], notificando el avance por trozos ONNX (`done` de `total`) para la UI de preparación.
     * Implementación por defecto compatible con separadores que aún no emiten progreso granular.
     */
    suspend fun separateWithProgress(
        stereoPcm: FloatArray,
        sampleRate: Int,
        cacheKey: String? = null,
        timeoutMs: Long = 12_000L,
        onChunkProgress: ((done: Int, total: Int) -> Unit)? = null,
    ): SeparatedStems? = separate(stereoPcm, sampleRate, cacheKey, timeoutMs)

    /**
     * Milisegundos medidos por trozo de inferencia (media móvil de las últimas separaciones), o `null` si aún no ha
     * separado nada en este proceso. Sirve para decidir si los stems llegan a tiempo ([StemTiming]).
     */
    val msPerChunk: Long? get() = null

    /** Indica si una clave ya está en caché (memoria o disco) para evitar penalizar plazos cuando cuesta ~0 ms. */
    fun hasCached(cacheKey: String, sampleRate: Int): Boolean = false

    /**
     * Abre la sesión nativa en segundo plano antes del primer puente (si no hay una separación en curso)
     * para evitar el arranque en frío cuando llegue el momento de separar.
     */
    suspend fun warmUp() {}

    /** Libera la sesión nativa y la caché sin inutilizar el separador para descargas posteriores en la misma sesión. */
    fun unload() {}

    fun close()
}

/** Un separador que elige cómo se ejecuta el modelo y deja todo lo demás en [delegate]. */
abstract class DelegatedStemSeparator : StemSeparator {
    protected abstract val delegate: StemSeparator

    override val isAvailable: Boolean get() = delegate.isAvailable
    override val modelState: StateFlow<StemModelState> get() = delegate.modelState
    override val msPerChunk: Long? get() = delegate.msPerChunk
    override val lastTimingBreakdown: String? get() = delegate.lastTimingBreakdown
    override fun hasCached(cacheKey: String, sampleRate: Int): Boolean = delegate.hasCached(cacheKey, sampleRate)

    override suspend fun separate(stereoPcm: FloatArray, sampleRate: Int, cacheKey: String?, timeoutMs: Long): SeparatedStems? =
        delegate.separate(stereoPcm, sampleRate, cacheKey, timeoutMs)

    override suspend fun separateWithProgress(
        stereoPcm: FloatArray, sampleRate: Int, cacheKey: String?, timeoutMs: Long, onChunkProgress: ((done: Int, total: Int) -> Unit)?,
    ): SeparatedStems? = delegate.separateWithProgress(stereoPcm, sampleRate, cacheKey, timeoutMs, onChunkProgress)

    override suspend fun warmUp() = delegate.warmUp()
    override fun unload() = delegate.unload()
    override fun close() = delegate.close()
}
