package io.github.iaguito22.oto.dj.beat

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Un modelo de pulsos que ocupa memoria nativa hasta cerrarlo. */
interface ClosableBeatModel : BeatActivationModel, AutoCloseable

/**
 * El modelo de pulsos compartido de la app. Cada plataforma pone [factory] al arrancar (el modelo va empaquetado);
 * sin ella, el análisis sigue con la rejilla de siempre. Se carga al analizar y se cierra a los [IDLE_CLOSE_MS] sin uso:
 * no ocupa memoria mientras no se analiza nada. Un análisis a la vez (el modelo ya usa varios hilos).
 */
object NeuralBeats {
    private val lock = Any()
    /** Cambiarla descarta el modelo cargado (y un fallo anterior). */
    @Volatile var factory: (() -> ClosableBeatModel)? = null
        set(value) {
            synchronized(lock) {
                closer?.cancel(false)
                closer = null
                runCatching { model?.close() }
                model = null
                failed = false
                field = value
            }
        }

    /** Para el registro: cuántos ms tardó la última canción y si falló la carga. */
    @Volatile var log: ((String) -> Unit)? = null

    private const val IDLE_CLOSE_MS = 60_000L
    private var model: ClosableBeatModel? = null
    private var failed = false
    private var closer: ScheduledFuture<*>? = null
    private val scheduler: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "oto-beat-model").apply { isDaemon = true } }
    }

    val available: Boolean get() = factory != null && !failed

    /** El modelo empaquetado (`core/src/main/resources/models`, ~10 MB), o null si no está. */
    fun bundledModel(): ByteArray? =
        NeuralBeats::class.java.getResourceAsStream(MODEL_RESOURCE)?.use { it.readBytes() }

    const val MODEL_RESOURCE = "/models/beat_this_final0_int8.onnx"

    /** La rejilla de la IA para un espectro ya cerrado, o null sin modelo, si falla o si se cancela. */
    internal fun track(spec: BeatLogMel, cancelled: () -> Boolean = { false }): NeuralBeatGrid? {
        if (spec.frameCount < NeuralBeatTracker.CHUNK / 3) return null
        val make = factory ?: return null
        synchronized(lock) {
            if (failed) return null
            closer?.cancel(false)
            closer = null
            val m = model ?: runCatching { make() }.onFailure {
                failed = true
                log?.invoke("modelo de pulsos no disponible: ${it.message}")
            }.getOrNull()?.also { model = it } ?: return null
            val t0 = System.nanoTime()
            return try {
                NeuralBeatTracker.track(spec, m, cancelled).also {
                    log?.invoke(
                        "rejilla IA: ${spec.frameCount / 50} s en ${(System.nanoTime() - t0) / 1_000_000} ms, " +
                            (it?.let { g -> "%.2f BPM, %d pulsos, %d «1», cubre %.2f".format(g.bpm, g.beatsMs.size, g.downbeatsMs.size, g.coverage) } ?: "sin pulso"),
                    )
                }
            } catch (t: Throwable) {
                log?.invoke("rejilla IA falló: ${t.message}")
                null
            } finally {
                closer = scheduler.schedule({ closeIdle() }, IDLE_CLOSE_MS, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun closeIdle() {
        synchronized(lock) {
            closer = null
            runCatching { model?.close() }
            model = null
        }
    }
}
