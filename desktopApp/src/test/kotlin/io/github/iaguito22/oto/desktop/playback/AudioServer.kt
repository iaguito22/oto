package io.github.iaguito22.oto.desktop.playback

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Un YouTube de mentira: sirve [file] con `Range`, con tope de velocidad entre todas las peticiones y retardo en cada una. */
internal class AudioServer(private val file: File, private val bytesPerSecond: Long, private val latencyMs: Long = 0L) : AutoCloseable {
    val sent = AtomicLong()
    val froms = CopyOnWriteArrayList<Long>()
    /** Respuesta en vez de audio, según el camino pedido (0: normal). */
    @Volatile var reject: (String) -> Int = { 0 }
    /** Corta la conexión a media respuesta. */
    @Volatile var broken = false
    private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
    private var nextNanos = 0L
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = pool
        createContext("/") { x ->
            runCatching {
                val size = file.length()
                val (from, to) = x.requestHeaders.getFirst("Range").removePrefix("bytes=").split('-').map(String::toLong)
                Thread.sleep(latencyMs)
                val code = reject(x.requestURI.path)
                if (code != 0) { x.sendResponseHeaders(code, -1); return@runCatching }
                froms += from
                val end = minOf(to, size - 1)
                x.responseHeaders.add("Content-Range", "bytes $from-$end/$size")
                x.sendResponseHeaders(206, end - from + 1)
                RandomAccessFile(file, "r").use { raf ->
                    raf.seek(from)
                    val buf = ByteArray((bytesPerSecond / 50).coerceIn(1_024, 256 * 1024).toInt())
                    var at = from
                    while (at <= end) {
                        if (broken) return@runCatching
                        val n = raf.read(buf, 0, minOf(buf.size.toLong(), end - at + 1).toInt())
                        turn(n)
                        x.responseBody.write(buf, 0, n)
                        x.responseBody.flush()
                        at += n
                        sent.addAndGet(n.toLong())
                    }
                    x.responseBody.close()
                }
            }
            x.close()
        }
        start()
    }

    private fun turn(bytes: Int) {
        val wait = synchronized(this) {
            val now = System.nanoTime()
            nextNanos = maxOf(nextNanos, now) + bytes * 1_000_000_000L / bytesPerSecond
            nextNanos - now
        }
        if (wait > 2_000_000L) Thread.sleep(wait / 1_000_000L)
    }

    fun url(path: String = "a") = "http://127.0.0.1:${server.address.port}/$path"

    override fun close() { server.stop(0); pool.shutdownNow() }

    companion object {
        /** [minutes] de audio en poco tiempo: dos minutos codificados y repetidos sin recodificar. */
        fun audio(dir: File, name: String, minutes: Int, vararg codec: String, tail: List<String> = emptyList()): File {
            val base = File(dir, "base-$name")
            run(listOf("-f", "lavfi", "-i", "sine=f=220:d=120:r=48000", "-f", "lavfi", "-i", "anoisesrc=d=120:c=pink:a=0.2:r=48000:seed=7", "-filter_complex", "amix=2", "-ac", "2") + codec + base.absolutePath)
            val out = File(dir, name)
            run(listOf("-stream_loop", "${minutes / 2 - 1}", "-i", base.absolutePath, "-c", "copy") + tail + out.absolutePath)
            base.delete()
            return out
        }

        fun opus(dir: File, name: String, minutes: Int) = audio(dir, name, minutes, "-c:a", "libopus", "-b:a", "128k", "-application", "lowdelay", tail = listOf("-cues_to_front", "1"))

        private fun run(args: List<String>) {
            val p = ProcessBuilder(listOf(DesktopTools.require("ffmpeg"), "-nostdin", "-v", "error", "-y") + args).redirectErrorStream(true).start()
            val log = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { log }
        }
    }
}
