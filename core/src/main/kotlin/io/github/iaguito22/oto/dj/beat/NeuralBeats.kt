package io.github.iaguito22.oto.dj.beat

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Un modelo de pulsos que ocupa memoria nativa hasta cerrarlo. */
interface ClosableBeatModel : BeatActivationModel, AutoCloseable {
    /** Señaliza terminación cooperativa a la inferencia ONNX en curso (p. ej. `RunOptions.setTerminate(true)`). */
    fun cancelActive() {}
}

/**
 * Manejador de cancelación ligado a una única ejecución de [NeuralBeats.track]: al llamarse [cancel] solo
 * interrumpe esa inferencia concreta si sigue activa, sin afectar a análisis posteriores.
 *
 * [cancel], [bind] y [unbind] se sincronizan sobre el propio manejador para que [unbind] espere a cualquier
 * [cancel] en curso antes de liberar `NeuralBeats.lock`, impidiendo que una cancelación tardía afecte al
 * siguiente análisis.
 */
class BeatCancelHandle {
    @Volatile private var cancelled = false
    private var action: (() -> Unit)? = null

    val isCancelled: Boolean get() = cancelled

    fun cancel() {
        synchronized(this) {
            if (cancelled) return
            cancelled = true
            val act = action
            action = null
            if (act != null) runCatching { act() }
        }
    }

    internal fun bind(onCancel: () -> Unit): Boolean {
        synchronized(this) {
            if (cancelled) return false
            action = onCancel
            return true
        }
    }

    internal fun unbind() {
        synchronized(this) {
            action = null
        }
    }
}

/**
 * El modelo de pulsos compartido de la app. Cada plataforma pone [factory] al arrancar (el modelo va empaquetado);
 * sin ella, el análisis sigue con la rejilla de siempre. Se carga al analizar y se cierra a los [idleCloseMs] sin uso:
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

    /** Tiempo sin uso antes de cerrar la sesión nativa ONNX (configurable por plataforma). */
    @Volatile var idleCloseMs: Long = 30_000L
    private var model: ClosableBeatModel? = null
    private var failed = false
    private var closer: ScheduledFuture<*>? = null
    private val scheduler: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "oto-beat-model").apply { isDaemon = true } }
    }

    val available: Boolean get() = factory != null && !failed

    /** El modelo empaquetado (`core/src/main/resources/models`, ~22 MB), o null si no está. */
    fun bundledModel(): ByteArray? =
        NeuralBeats::class.java.getResourceAsStream(MODEL_RESOURCE)?.use { it.readBytes() }

    /**
     * Extrae el modelo empaquetado una sola vez a [cacheDir] para abrir la sesión ONNX directamente desde disco
     * (evita leer 22 MB a un `ByteArray` en heap JVM y duplicarlo en nativo en cada recarga).
     */
    fun bundledModelFile(cacheDir: File): File? = synchronized(extractLock) {
        val dir = File(cacheDir, "models").apply { mkdirs() }
        val target = File(dir, MODEL_CACHE_NAME)
        val url = NeuralBeats::class.java.getResource(MODEL_RESOURCE) ?: return null
        val expectedBytes = runCatching {
            val c = url.openConnection()
            c.contentLengthLong
        }.getOrDefault(-1L)
        if (target.isFile && target.length() > 0L && (expectedBytes <= 0L || target.length() == expectedBytes)) {
            return target
        }
        val tmp = File(dir, "$MODEL_CACHE_NAME.tmp.${System.nanoTime()}")
        val ok = runCatching {
            NeuralBeats::class.java.getResourceAsStream(MODEL_RESOURCE)?.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out, bufferSize = 64 * 1024) }
            } ?: return@runCatching false
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            target.isFile && target.length() > 0L
        }.getOrDefault(false)
        if (!ok) {
            runCatching { tmp.delete() }
            return null
        }
        target
    }

    private val extractLock = Any()
    private const val MODEL_CACHE_NAME = "beat_this_final0_int8.onnx"
    const val MODEL_RESOURCE = "/models/beat_this_final0_int8.onnx"

    /** Descarga de inmediato el modelo nativo si está ocioso (p. ej. al pasar a bandeja o `onTrimMemory`). */
    fun unloadNow() {
        synchronized(lock) {
            closer?.cancel(false)
            closer = null
            runCatching { model?.close() }
            model = null
        }
    }

    /** La rejilla de la IA para un espectro ya cerrado, o null sin modelo, si falla o si se cancela. */
    internal fun track(
        spec: BeatLogMel,
        cancelled: () -> Boolean = { false },
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
        cancelHandle: BeatCancelHandle? = null,
    ): NeuralBeatGrid? {
        if (spec.frameCount < NeuralBeatTracker.CHUNK / 3) return null
        if (cancelled() || cancelHandle?.isCancelled == true) return null
        val make = factory ?: return null
        synchronized(lock) {
            if (failed || cancelled() || cancelHandle?.isCancelled == true) return null
            closer?.cancel(false)
            closer = null
            val m = model ?: runCatching { make() }.onFailure {
                failed = true
                log?.invoke("modelo de pulsos no disponible: ${it.message}")
            }.getOrNull()?.also { model = it } ?: return null
            if (cancelHandle != null && !cancelHandle.bind { m.cancelActive() }) {
                val ttl = idleCloseMs.coerceAtLeast(1_000L)
                closer = scheduler.schedule({ closeIdle() }, ttl, TimeUnit.MILLISECONDS)
                return null
            }
            val t0 = System.nanoTime()
            val isCancelled = { cancelled() || cancelHandle?.isCancelled == true }
            return try {
                NeuralBeatTracker.track(spec, m, isCancelled, onProgress).also {
                    if (!isCancelled()) {
                        log?.invoke(
                            "rejilla IA: ${spec.frameCount / 50} s en ${(System.nanoTime() - t0) / 1_000_000} ms, " +
                                (it?.let { g -> "%.2f BPM, %d pulsos, %d «1», cubre %.2f".format(g.bpm, g.beatsMs.size, g.downbeatsMs.size, g.coverage) } ?: "sin pulso"),
                        )
                    }
                }
            } catch (t: Throwable) {
                if (!isCancelled()) {
                    log?.invoke("rejilla IA falló: ${t.message}")
                }
                null
            } finally {
                cancelHandle?.unbind()
                val ttl = idleCloseMs.coerceAtLeast(1_000L)
                closer = scheduler.schedule({ closeIdle() }, ttl, TimeUnit.MILLISECONDS)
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
