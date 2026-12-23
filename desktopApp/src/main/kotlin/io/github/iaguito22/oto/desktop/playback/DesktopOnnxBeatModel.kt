package io.github.iaguito22.oto.desktop.playback

import ai.onnxruntime.OrtSession
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.dj.beat.NeuralBeats
import io.github.iaguito22.oto.dj.beat.ParallelBeatModel
import io.github.iaguito22.oto.dj.ort.BeatModelSource
import io.github.iaguito22.oto.dj.ort.OrtBeatModel

/**
 * El modelo de pulsos en el PC: trozos de 30 s sobre una única sesión compartida ([ParallelBeatModel]), dos a la vez si
 * una mezcla espera el análisis ([urgent]) y uno si es por adelantado. Cada trozo a la vez suma ~320 MB nativos de pico y
 * gasta más CPU en total (21/12, 4 trozos: 4 a la vez +1335 MB, 47 s de CPU, 12,6 s; 2 → +687 MB, 42 s, 15,4 s;
 * 1 → +361 MB, 33 s, 20,8 s). La salida es la misma bit a bit.
 *
 * Cada trozo usa un solo hilo, el que lo llama: con más, ONNX ocupaba casi todos los núcleos y se los quitaba al audio y a
 * la interfaz ([PrepWork]).
 */
internal class DesktopOnnxBeatModel private constructor(session: OrtSession) : OrtBeatModel(session), ParallelBeatModel {
    private val maxWorkers = computeWorkers(Runtime.getRuntime().availableProcessors())
    override val maxConcurrency: Int get() = if (urgent()) maxWorkers else 1

    companion object {
        /** Si algo espera el análisis en marcha (una mezcla, el DJ rápido). Lo pone [DesktopPlayerConnection]. */
        @Volatile var urgent: () -> Boolean = { true }

        internal fun computeWorkers(logicalCores: Int): Int = (logicalCores / 4).coerceIn(1, 2)

        internal const val INTRA_THREADS = 1

        /** Lo deja listo para el análisis (se carga la primera vez que hace falta). */
        fun install(log: (String) -> Unit) {
            NeuralBeats.log = log
            NeuralBeats.idleCloseMs = 12_000L
            NeuralBeats.factory = {
                DesktopOnnxBeatModel(BeatModelSource.bundled(OtoDirs.cacheDir).open(INTRA_THREADS))
            }
        }
    }
}
