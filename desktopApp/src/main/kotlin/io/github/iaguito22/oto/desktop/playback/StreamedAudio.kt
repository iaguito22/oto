package io.github.iaguito22.oto.desktop.playback

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.iaguito22.oto.dj.LongAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.TreeMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** De dónde se baja un audio. Las direcciones de YouTube caducan a las horas. */
internal class AudioAddress(val url: String, val headers: Map<String, String>)

/**
 * Un audio que suena mientras se baja. Los trozos van a su sitio en un archivo disperso ([part]) en el orden en que hacen
 * falta: primero lo que alguien espera (también al saltar), luego lo que viene detrás de lo que suena y, si no es largo
 * ([LongAudio]), el resto. Entero, pasa a ser [target]. FFmpeg lo lee por una dirección local ([Reader.url]) que sirve lo
 * que hay y espera a lo que falta; así puede saltar, que por la entrada estándar no podía.
 *
 * Lo comparten los dos motores (el puente pasa la canción de uno a otro): vive mientras alguien lo retenga ([release]).
 */
internal class StreamedAudio private constructor(
    val target: File,
    @Volatile private var address: AudioAddress,
    knownLength: Long?,
    durationMs: Long,
    private val renew: (suspend () -> AudioAddress?)?,
) {
    val part = File(target.parentFile, "oto-audio-${UUID.randomUUID()}.part")
    private val channel: FileChannel
    private val lock = Object()
    /** Lo bajado: principio → final (exclusivo), sin solapes. */
    private val ranges = TreeMap<Long, Long>()
    private val readers = LinkedHashSet<Reader>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var holders = 0
    private var idle: Job? = null
    private var worker: Job? = null
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var closed = false
    /** Por dónde va lo que suena; -1 si aún no ha sonado. */
    private var playedAt = -1L

    @Volatile var total = knownLength?.takeIf { it > 0L } ?: -1L
        private set
    @Volatile var received = 0L
        private set
    @Volatile private var spentNanos = 0L
    @Volatile private var fetchingSince = 0L
    /** Lo que ha costado bajar lo que hay, sin contar los ratos parada: con esto se sabe a qué ritmo llega. */
    val spentMs: Long get() = (spentNanos + (fetchingSince.takeIf { it != 0L }?.let { System.nanoTime() - it } ?: 0L)) / 1_000_000
    /** Entero y en [target]. */
    @Volatile var complete = false
        private set
    @Volatile var failure: Throwable? = null
        private set
    /** La carga ha dado paso a leerlo a medias; antes, para el motor no hay nada que sonar. */
    @Volatile var playable = false
    @Volatile private var knownDurationMs = durationMs

    val durationMs: Long get() = LongAudio.estimateMs(knownDurationMs, total, null)
    val isLong: Boolean get() = LongAudio.isLong(durationMs)
    val file: File get() = if (complete) target else part

    init {
        target.parentFile?.mkdirs()
        // Disperso: escribir por la mitad no rellena de ceros lo de antes.
        channel = FileChannel.open(part.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.SPARSE, StandardOpenOption.READ, StandardOpenOption.WRITE)
    }

    fun durationKnown(ms: Long) {
        if (ms > 0L) knownDurationMs = ms
        wake.trySend(Unit)
    }

    fun bytesFor(ms: Long): Long = LongAudio.bytesFor(ms, total.coerceAtLeast(0L), durationMs)

    /** Lo que hay seguido desde [pos]. */
    fun available(pos: Long): Long = synchronized(lock) { ahead(pos) }

    private fun ahead(pos: Long): Long = ranges.floorEntry(pos)?.let { (it.value - pos).coerceAtLeast(0L) } ?: 0L

    // ---- Quién lo usa

    private fun retain(newAddress: AudioAddress? = null): Boolean = synchronized(lock) {
        if (closed) return false
        if (newAddress != null) address = newAddress
        holders++
        idle?.cancel()
        idle = null
        if (worker == null && failure == null && !complete) worker = scope.launch { run() }
        wake.trySend(Unit)
        true
    }

    /** Sin nadie que lo use deja de bajar al momento. Los datos aguantan un rato: el puente cambia la canción de motor. */
    fun release() {
        synchronized(lock) {
            if (closed || holders <= 0 || --holders > 0) return
            idle?.cancel()
            idle = scope.launch {
                delay(graceMs)
                while (synchronized(lock) { !closed && holders == 0 && readers.isNotEmpty() }) delay(1_000)
                close(onlyIfUnused = true)
            }
        }
        if (!inUse()) runCatching { connection?.disconnect() }
    }

    private fun inUse() = synchronized(lock) { holders > 0 || readers.isNotEmpty() }

    private fun close(onlyIfUnused: Boolean = false) {
        val workerToCancel: Job?
        synchronized(liveLock) {
            synchronized(lock) {
                if (closed || (onlyIfUnused && holders > 0)) return
                closed = true
                workerToCancel = worker
                worker = null
                readers.toList().forEach { it.close() }
                lock.notifyAll()
            }
            live.remove(part.absolutePath, this)
            live.remove(target.absolutePath, this)
        }
        workerToCancel?.cancel()
        runCatching { connection?.disconnect() }
        runCatching { channel.close() }
        part.delete()
    }

    // ---- La bajada

    private suspend fun run() {
        var fails = 0
        var renewed = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val chunk = synchronized(lock) { nextChunk() }
            if (chunk == null) {
                if (synchronized(lock) { total > 0L && ahead(0L) >= total }) return finish()
                withTimeoutOrNull(500) { wake.receive() }
                continue
            }
            val before = received
            try {
                fetch(chunk.first, chunk.second)
                fails = 0
                renewed = 0
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (!inUse()) continue // Se cortó porque ya nadie la oye.
                val rejected = error is StreamRejected && error.code != 429 && error.code < 500
                if (rejected) {
                    // La dirección caduca a las horas: en una sesión larga (o tras una pausa) se pide otra.
                    val next = if (received > 0L && renew != null && renewed++ < 2) runCatching { renew?.invoke() }.getOrNull() else null
                    if (next == null) return fail(error)
                    address = next
                    continue
                }
                if (error !is IOException && error !is StreamRejected || received == 0L) return fail(error)
                fails = if (received > before) 1 else fails + 1
                // Mientras quede por delante no se nota. Sin nada que sonar, se avisa y se recupera como siempre.
                if (fails > MAX_FAILS && synchronized(lock) { readers.isEmpty() || readers.any { it.waitingAt >= 0L } }) return fail(error)
                withTimeoutOrNull(minOf(5_000L, 250L shl fails.coerceAtMost(5))) { while (true) { delay(100); if (!inUse()) break } }
            }
        }
    }

    /** Qué bajar ahora, o null si no hace falta nada más. */
    private fun nextChunk(): Pair<Long, Long>? {
        if (holders == 0 && readers.isEmpty()) return null
        urgent()?.let { at -> gap(at, Long.MAX_VALUE)?.let { return it } }
        val from = playedAt.coerceAtLeast(0L)
        if (total <= 0L || !isLong) return gap(from, Long.MAX_VALUE) ?: gap(0L, Long.MAX_VALUE)
        // Sin sonar aún (la siguiente de la cola) basta con lo que se analiza y entra en la mezcla.
        return gap(from, from + bytesFor(if (playedAt >= 0L) LongAudio.AHEAD_MS else LongAudio.EDGE_MS))
    }

    /** Lo que espera el último que ha llegado (tras un salto, el anterior ya no cuenta). */
    private fun urgent(): Long? = readers.lastOrNull { it.waitingAt >= 0L }?.waitingAt

    /** El primer hueco desde [from] que empiece antes de [until], de un trozo como mucho. */
    private fun gap(from: Long, until: Long): Pair<Long, Long>? {
        val end = if (total > 0L) total else Long.MAX_VALUE
        val start = from + ahead(from)
        if (start >= minOf(until, end)) return null
        val next = ranges.higherKey(start) ?: Long.MAX_VALUE
        return start to minOf(start + DOWNLOAD_CHUNK_BYTES, next, end)
    }

    private suspend fun fetch(from: Long, to: Long) {
        val source = address
        val conn = (URI.create(source.url).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            source.headers.forEach { (k, v) -> setRequestProperty(k, v) }
            setRequestProperty("Range", "bytes=$from-${to - 1}")
        }
        connection = conn
        val since = System.nanoTime()
        fetchingSince = since
        var reusable = false
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw StreamRejected(code, "HTTP $code en el trozo $from-$to")
            // Sin `Range`: llega entero desde el principio.
            val wholeBody = code == HttpURLConnection.HTTP_OK
            val length = conn.contentLengthLong
            if (total < 0L) {
                val announced = conn.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                if (wholeBody && length > 0L) total = length
                else if (announced != null && announced > 0L) total = announced
            }
            var pos = if (wholeBody) 0L else from
            val end = when {
                wholeBody -> if (total > 0L) total else Long.MAX_VALUE
                total > 0L -> minOf(to, total)
                else -> to
            }
            val buf = ByteArray(32 * 1024)
            conn.inputStream.use { input ->
                while (pos < end) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n <= 0) break
                    val data = ByteBuffer.wrap(buf, 0, minOf(n.toLong(), end - pos).toInt())
                    val size = data.remaining()
                    var at = pos
                    while (data.hasRemaining()) at += channel.write(data, at)
                    synchronized(lock) {
                        add(pos, pos + size)
                        lock.notifyAll()
                    }
                    pos += size
                    if (!wholeBody && pos < end && abandon(pos, end)) return
                }
            }
            if (pos < end) {
                if (total > 0L) throw java.io.EOFException("El audio se interrumpió: $pos de $total bytes")
                total = pos
            }
            reusable = true
        } finally {
            spentNanos += System.nanoTime() - since
            fetchingSince = 0L
            connection = null
            // Leída hasta el final, la conexión sirve para el trozo siguiente: abrir otra cuesta una ida y vuelta o tres.
            if (!reusable) conn.disconnect()
        }
    }

    private fun add(from: Long, to: Long) {
        var start = from
        var end = to
        ranges.floorEntry(from)?.let { if (it.value >= from) { start = it.key; end = maxOf(end, it.value) } }
        while (true) {
            val next = ranges.higherEntry(start)?.takeIf { it.key <= end } ?: break
            end = maxOf(end, next.value)
            ranges.remove(next.key)
        }
        ranges[start] = end
        received = ranges.entries.sumOf { it.value - it.key }
    }

    /** El trozo [pos]..[end] ya no es lo primero: alguien espera en otra parte o ya no lo usa nadie. */
    private fun abandon(pos: Long, end: Long): Boolean = synchronized(lock) {
        if (holders == 0 && readers.isEmpty()) return true
        val at = urgent() ?: return false
        val missing = at + ahead(at)
        (total <= 0L || missing < total) && missing !in pos..minOf(end, pos + NEAR_BYTES)
    }

    private suspend fun finish() {
        // En Windows no se puede mover mientras otro programa (FFmpeg preparando una mezcla) lo tiene abierto.
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                break
            } catch (error: IOException) {
                if (!part.exists()) return fail(error)
                delay(250)
            }
        }
        synchronized(lock) { complete = true; lock.notifyAll() }
        io.github.iaguito22.oto.desktop.DesktopCache.trimAudioCacheThrottled(target.parentFile, target.name)
    }

    private fun fail(error: Throwable) = synchronized(lock) {
        failure = error
        lock.notifyAll()
    }

    // ---- La lectura

    /** Una lectura de FFmpeg. [player]: es la que suena (manda qué se baja) y [onWait] avisa de que le falta audio. */
    inner class Reader internal constructor(private val player: Boolean, private val onWait: () -> Unit) : AutoCloseable {
        private val id = UUID.randomUUID().toString()
        val url: String get() = Relay.url(id)
        /** El byte que espera; -1 si no espera nada. */
        internal var waitingAt = -1L
            private set
        private var turn = 0
        @Volatile private var over = false
        /** Se cortó sin llegar al final: quien lea no debe tomarlo por el final de la canción. */
        @Volatile var broken = false
            private set

        init {
            val active = synchronized(lock) {
                if (closed) {
                    over = true
                    false
                } else {
                    Relay.readers[id] = this
                    readers += this
                    true
                }
            }
            if (active) wake.trySend(Unit)
        }

        /** Bytes que hay en [pos]; espera si no hay. 0: final. -1: ya no hace falta o no van a llegar. */
        private fun await(pos: Long, mine: Int): Long {
            var need = 1L
            while (true) {
                synchronized(lock) {
                    if (over || closed || mine != turn) return -1L
                    if (player) playedAt = pos
                    if (total in 1L..pos) return 0L
                    val have = ahead(pos)
                    if (have >= if (total > 0L) minOf(need, total - pos) else need) {
                        waitingAt = -1L
                        return have
                    }
                    if (failure != null) {
                        if (have > 0L) return have
                        broken = true
                        return -1L
                    }
                    // Se quedó sin nada: se junta algo antes de seguir, para no sonar a trompicones.
                    if (player) need = bytesFor(REFILL_MS).coerceAtLeast(1L)
                    if (waitingAt != pos) { waitingAt = pos; wake.trySend(Unit) }
                    lock.wait(100)
                }
                onWait()
            }
        }

        internal fun serve(x: HttpExchange) {
            val from = (x.requestHeaders.getFirst("Range")?.substringAfter("bytes=")?.substringBefore('-')?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
            // Una petición nueva es un salto: la anterior sobra.
            val mine = synchronized(lock) { waitingAt = -1L; lock.notifyAll(); ++turn }
            if (await(from, mine) < 0L) return
            val size = total
            val pos0: Long
            if (size > 0L) {
                if (from >= size) {
                    x.responseHeaders.add("Content-Range", "bytes */$size")
                    return x.sendResponseHeaders(416, -1)
                }
                x.responseHeaders.add("Accept-Ranges", "bytes")
                x.responseHeaders.add("Content-Range", "bytes $from-${size - 1}/$size")
                x.sendResponseHeaders(206, size - from)
                pos0 = from
            } else {
                x.sendResponseHeaders(200, 0)
                pos0 = 0L
            }
            val buf = ByteBuffer.allocate(64 * 1024)
            var pos = pos0
            val out = x.responseBody
            while (size <= 0L || pos < size) {
                val have = await(pos, mine)
                if (have < 0L) return
                if (have == 0L) break
                buf.clear().limit(minOf(have, buf.capacity().toLong()).toInt())
                val n = channel.read(buf, pos)
                if (n <= 0) return
                out.write(buf.array(), 0, n)
                out.flush()
                pos += n
            }
            out.close()
        }

        override fun close() {
            Relay.readers.remove(id)
            synchronized(lock) {
                over = true
                waitingAt = -1L
                readers -= this
                lock.notifyAll()
            }
        }
    }

    internal val isClosed: Boolean get() = closed
    internal val readerCount: Int get() = synchronized(lock) { readers.size }
    internal fun closeNow() = close()

    fun reader(player: Boolean = false, onWait: () -> Unit = {}): Reader = Reader(player, onWait)

    /** Servidor solo para este PC, con direcciones que no se pueden adivinar. */
    private object Relay {
        val readers = ConcurrentHashMap<String, Reader>()
        private val server: HttpServer by lazy {
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
                // Prioridad normal aunque la primera lectura la pida otro hilo (ver [PrepWork]).
                executor = Executors.newCachedThreadPool { r -> Thread(r, "oto-audio-local").apply { isDaemon = true; priority = Thread.NORM_PRIORITY } }
                createContext("/") { x ->
                    try {
                        val reader = readers[x.requestURI.path.removePrefix("/")]
                        if (reader == null) x.sendResponseHeaders(404, -1) else reader.serve(x)
                    } catch (_: IOException) {
                        // FFmpeg cierra al saltar o al acabar.
                    } finally {
                        x.close()
                    }
                }
                start()
            }
        }

        fun url(id: String) = "http://127.0.0.1:${server.address.port}/$id"
    }

    companion object {
        private const val MAX_FAILS = 3
        /** Lo que falta a esta distancia llega antes siguiendo que pidiéndolo aparte. */
        private const val NEAR_BYTES = 128 * 1024L
        /** Lo que se junta tras quedarse sin audio o saltar a una parte sin bajar. */
        const val REFILL_MS = 4_000L
        internal var graceMs = 60_000L

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val liveLock = Any()
        /** Por su temporal y por su nombre definitivo. */
        private val live = ConcurrentHashMap<String, StreamedAudio>()

        /** El que se está bajando en [file], retenido: hay que soltarlo ([release]). */
        fun hold(file: File): StreamedAudio? = synchronized(liveLock) {
            of(file)?.takeIf { it.retain() }
        }

        fun of(file: File): StreamedAudio? = live[file.absolutePath]?.takeIf { !it.closed }

        fun isPart(file: File): Boolean = live[file.absolutePath] != null

        /** Empieza a bajar [target] (o sigue, si se acaba de dejar). Queda retenido. */
        fun open(target: File, address: AudioAddress, length: Long?, durationMs: Long, renew: (suspend () -> AudioAddress?)? = null): StreamedAudio =
            synchronized(liveLock) {
                of(target)?.let { old ->
                    if (old.failure == null && !old.complete && (length == null || length <= 0L || old.total == length)) {
                        if (old.retain(address)) return@synchronized old
                    }
                }
                val fresh = StreamedAudio(target, address, length, durationMs, renew)
                live[fresh.part.absolutePath] = fresh
                live[target.absolutePath] = fresh
                fresh.retain()
                fresh
            }

        /** Lo que FFmpeg tiene que abrir para leer [file]: él mismo o, si aún se baja, su dirección local. */
        inline fun <T> input(file: File, block: (String) -> T): T {
            val stream = of(file) ?: return block(file.absolutePath)
            if (stream.complete) return block(stream.target.absolutePath)
            return stream.reader().use { block(it.url) }
        }

        /** FFmpeg pasaría la dirección local por el proxy del sistema si lo hay. */
        fun ProcessBuilder.withoutProxy(): ProcessBuilder = apply { environment()["no_proxy"] = "127.0.0.1" }
    }
}
