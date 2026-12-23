package io.github.iaguito22.oto.desktop

import timber.log.Timber
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * La consola de siempre y, además, las líneas de las mezclas (`oto.mix`), del DJ (`dj`) y de lo que no cargó (`oto.red`) en `mix.log`, en la carpeta de
 * datos de Oto (junto a `plays.jsonl` y `errores.log`). El instalado no tiene consola: sin esto no había forma de saber
 * qué plan salió en una sesión real (issue #5). Al pasar de [maxBytes] el archivo pasa a `mix.1.log` (y se pierde el
 * anterior): como mucho 2 × [maxBytes] en disco. Se escribe en un hilo aparte para no frenar el audio.
 */
internal class MixLogTree(
    private val file: () -> File,
    private val maxBytes: Long = MAX_BYTES,
    private val now: () -> LocalDateTime = LocalDateTime::now,
    private val writer: Executor = background,
) : Timber.DebugTree() {
    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        super.log(priority, tag, message, t)
        if (tag !in TAGS) return
        val line = STAMP.format(now()) + " [$tag] " + message + (t?.let { " · ${it.javaClass.simpleName}: ${it.message}" } ?: "")
        runCatching { writer.execute { append(line) } }
    }

    @Synchronized
    private fun append(line: String) {
        runCatching {
            val f = file()
            if (f.length() >= maxBytes) {
                val old = rotated(f)
                old.delete()
                f.renameTo(old)
            }
            f.parentFile?.mkdirs()
            f.appendText(line + "\n")
        }
    }

    companion object {
        const val MAX_BYTES = 2_000_000L
        private val TAGS = setOf("oto.mix", "dj", io.github.iaguito22.oto.LoadProblem.TAG)
        private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
        private val background: Executor by lazy {
            Executors.newSingleThreadExecutor { r -> Thread(r, "oto-mix-log").apply { isDaemon = true } }
        }

        fun rotated(f: File): File = File(f.parentFile, f.nameWithoutExtension + ".1." + f.extension)
    }
}
