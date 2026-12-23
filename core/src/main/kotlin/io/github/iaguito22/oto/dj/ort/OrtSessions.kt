package io.github.iaguito22.oto.dj.ort

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/*
 * Lo que los modelos de IA (voces y pulsos) hacen igual con ONNX Runtime en el PC y en el móvil. `:core` solo compila
 * contra la biblioteca: la nativa la pone cada aplicación, con su versión y sus aceleradores.
 */

/** Opciones comunes: un trozo detrás de otro, optimizado, y sin hilos dando vueltas en vacío mientras esperan. */
fun ortOptions(intraThreads: Int): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
    setInterOpNumThreads(1)
    setIntraOpNumThreads(intraThreads)
    setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    runCatching {
        addConfigEntry("session.intra_op.allow_spinning", "0")
        addConfigEntry("session.inter_op.allow_spinning", "0")
        addConfigEntry("session.set_denormal_as_zero", "1")
    }
}

/** Abre una sesión con estas opciones, a las que [configure] añade el acelerador, y las suelta pase lo que pase. */
fun OrtSession.SessionOptions.openSession(
    configure: OrtSession.SessionOptions.() -> Unit = {},
    create: OrtEnvironment.(OrtSession.SessionOptions) -> OrtSession,
): OrtSession = try {
    configure()
    OrtEnvironment.getEnvironment().create(this)
} finally {
    runCatching { close() }
}

internal fun directFloats(size: Int): FloatBuffer = ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

/** Las inferencias en marcha, para poder cortarlas desde otro hilo sin tocar una que ya se ha soltado. */
internal class ActiveRuns {
    private val active = HashSet<OrtSession.RunOptions>()

    fun <T> run(configure: OrtSession.RunOptions.() -> Unit = {}, block: (OrtSession.RunOptions) -> T): T {
        val options = OrtSession.RunOptions()
        runCatching { options.configure() }
        synchronized(active) { active.add(options) }
        try {
            return block(options)
        } finally {
            synchronized(active) {
                active.remove(options)
                runCatching { options.close() }
            }
        }
    }

    fun cancel() = synchronized(active) { active.forEach { runCatching { it.setTerminate(true) } } }
}
