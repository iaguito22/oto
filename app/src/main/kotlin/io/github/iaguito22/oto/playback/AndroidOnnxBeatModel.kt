package io.github.iaguito22.oto.playback

import ai.onnxruntime.OrtSession
import io.github.iaguito22.oto.dj.beat.NeuralBeats
import io.github.iaguito22.oto.dj.ort.BeatModelSource
import io.github.iaguito22.oto.dj.ort.OrtBeatModel
import java.io.File

/** El modelo de pulsos en el móvil: con XNNPACK si se puede; si no, en CPU. */
internal class AndroidOnnxBeatModel private constructor(session: OrtSession) : OrtBeatModel(session) {
    companion object {
        @Volatile private var xnnpackFailed = false

        fun install(cacheDir: File) {
            NeuralBeats.log = { MixLog.i(it) }
            NeuralBeats.idleCloseMs = 20_000L
            NeuralBeats.factory = { AndroidOnnxBeatModel(open(BeatModelSource.bundled(cacheDir))) }
        }

        private fun open(model: BeatModelSource): OrtSession {
            val t0 = System.nanoTime()
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 3)
            var ep = "XNNPACK"
            // Con XNNPACK, intra_op=1 en ORT evita dos pools compitiendo y despertar el núcleo Prime.
            val fast = if (xnnpackFailed) null
            else runCatching { model.open(intraThreads = 1) { addXnnpack(mapOf("intra_op_num_threads" to threads.toString())) } }.getOrNull()
            val session = fast ?: run {
                xnnpackFailed = true
                ep = "CPU"
                model.open(threads)
            }
            MixLog.i("rejilla IA: sesión $ep (${threads}h) lista en ${(System.nanoTime() - t0) / 1_000_000L} ms")
            return session
        }
    }
}
