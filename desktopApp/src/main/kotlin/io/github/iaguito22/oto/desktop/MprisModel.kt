package io.github.iaguito22.oto.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import io.github.iaguito22.oto.LoopMode
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.desktop.ui.artworkUrl
import io.github.iaguito22.oto.playback.NowPlaying
import kotlinx.coroutines.flow.StateFlow
import timber.log.Timber
import java.awt.EventQueue
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.abs

internal val isLinuxDesktop get() = System.getProperty("os.name").startsWith("Linux", true)

/** Lo que Linux enseña por MPRIS (widgets de la barra, playerctl, teclas multimedia). Con el espejo, lo del móvil. */
internal data class MprisMedia(
    val id: String?,
    val title: String,
    val artists: List<String>,
    val album: String?,
    val artwork: String?,
    val durationMs: Long,
    val playing: Boolean,
    val shuffle: Boolean,
    val loop: LoopMode,
    val volume: Float,
) {
    val hasSong get() = id != null

    companion object {
        fun of(now: NowPlaying, shuffle: Boolean, loop: LoopMode, volume: Float) = MprisMedia(
            id = now.id, title = now.title,
            artists = now.artists.map { it.first }.filter(String::isNotBlank).ifEmpty { listOf(now.artist).filter(String::isNotBlank) },
            album = now.album?.takeIf(String::isNotBlank), artwork = now.artwork?.takeIf(String::isNotBlank),
            durationMs = now.durationMs.coerceAtLeast(0), playing = now.playing,
            shuffle = shuffle, loop = loop, volume = volume.coerceIn(0f, 1f),
        )
    }
}

/** Las mismas funciones que usan los botones del reproductor: con el espejo, van al móvil. */
internal class MprisActions(
    val toggle: () -> Unit,
    val next: () -> Unit,
    val previous: () -> Unit,
    val seek: (Long) -> Unit,
    val setShuffle: (Boolean) -> Unit,
    val setLoop: (LoopMode) -> Unit,
    val setVolume: (Float) -> Unit,
    val raise: () -> Unit,
    val quit: () -> Unit,
)

/** Valores con su tipo D-Bus, sin depender de dbus-java (así se prueban en cualquier sistema). */
internal sealed interface MprisValue {
    data class Text(val value: String) : MprisValue           // s
    data class Texts(val value: List<String>) : MprisValue    // as
    data class Path(val value: String) : MprisValue           // o
    data class Int64(val value: Long) : MprisValue            // x
    data class Real(val value: Double) : MprisValue           // d
    data class Flag(val value: Boolean) : MprisValue          // b
    data class Dict(val value: Map<String, MprisValue>) : MprisValue // a{sv}
}

/** Reglas de la especificación MPRIS 2.2 aplicadas al estado de Oto. Todo en microsegundos hacia fuera. */
internal object Mpris {
    const val BUS_NAME = "org.mpris.MediaPlayer2.oto"
    const val OBJECT_PATH = "/org/mpris/MediaPlayer2"
    const val ROOT = "org.mpris.MediaPlayer2"
    const val PLAYER = "org.mpris.MediaPlayer2.Player"
    const val NO_TRACK = "/org/mpris/MediaPlayer2/TrackList/NoTrack"
    private const val TRACK_PREFIX = "/io/github/iaguito22/oto/track/"
    // Un salto mayor que esto respecto a lo esperado es un Seeked (la posición llega cada ~100-500 ms).
    const val JUMP_MS = 1_500L

    fun micros(ms: Long) = ms * 1_000
    fun millis(us: Long) = us / 1_000

    /** Ruta D-Bus válida para la canción: solo [A-Za-z0-9_] por elemento; el resto se escapa como _xx. */
    fun trackId(id: String?): String {
        if (id.isNullOrEmpty()) return NO_TRACK
        val escaped = buildString {
            for (byte in id.toByteArray(Charsets.UTF_8)) {
                val c = byte.toInt() and 0xff
                val plain = c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code
                if (plain) append(c.toChar()) else append('_').append("%02x".format(c))
            }
        }
        return TRACK_PREFIX + escaped
    }

    fun playbackStatus(media: MprisMedia?) = when {
        media == null || !media.hasSong -> "Stopped"
        media.playing -> "Playing"
        else -> "Paused"
    }

    fun loopStatus(mode: LoopMode) = when (mode) {
        LoopMode.Off -> "None"
        LoopMode.One -> "Track"
        LoopMode.All -> "Playlist"
    }

    fun loopMode(status: String): LoopMode? = when (status) {
        "None" -> LoopMode.Off
        "Track" -> LoopMode.One
        "Playlist" -> LoopMode.All
        else -> null
    }

    fun metadata(media: MprisMedia?, artUrl: String?): Map<String, MprisValue> {
        if (media == null || !media.hasSong) return mapOf("mpris:trackid" to MprisValue.Path(NO_TRACK))
        return buildMap {
            put("mpris:trackid", MprisValue.Path(trackId(media.id)))
            if (media.durationMs > 0) put("mpris:length", MprisValue.Int64(micros(media.durationMs)))
            put("xesam:title", MprisValue.Text(media.title))
            put("xesam:artist", MprisValue.Texts(media.artists))
            media.album?.let { put("xesam:album", MprisValue.Text(it)) }
            artUrl?.let { put("mpris:artUrl", MprisValue.Text(it)) }
            put("xesam:url", MprisValue.Text("https://music.youtube.com/watch?v=${media.id}"))
        }
    }

    fun rootProperties(): Map<String, MprisValue> = mapOf(
        "CanQuit" to MprisValue.Flag(true),
        "CanRaise" to MprisValue.Flag(true),
        "HasTrackList" to MprisValue.Flag(false),
        "Identity" to MprisValue.Text("Oto"),
        // Así se llama el .desktop de los paquetes DEB y Arch.
        "DesktopEntry" to MprisValue.Text("oto"),
        "SupportedUriSchemes" to MprisValue.Texts(emptyList()),
        "SupportedMimeTypes" to MprisValue.Texts(emptyList()),
    )

    /** Las del reproductor. [Position] solo se lee; nunca se notifica con PropertiesChanged. */
    fun playerProperties(media: MprisMedia?, artUrl: String?, positionMs: Long): Map<String, MprisValue> {
        val song = media?.hasSong == true
        return mapOf(
            "PlaybackStatus" to MprisValue.Text(playbackStatus(media)),
            "LoopStatus" to MprisValue.Text(loopStatus(media?.loop ?: LoopMode.Off)),
            "Rate" to MprisValue.Real(1.0),
            "Shuffle" to MprisValue.Flag(media?.shuffle ?: false),
            "Metadata" to MprisValue.Dict(metadata(media, artUrl)),
            "Volume" to MprisValue.Real((media?.volume ?: 1f).toDouble()),
            "Position" to MprisValue.Int64(if (song) micros(positionMs.coerceAtLeast(0)) else 0),
            "MinimumRate" to MprisValue.Real(1.0),
            "MaximumRate" to MprisValue.Real(1.0),
            "CanGoNext" to MprisValue.Flag(song),
            "CanGoPrevious" to MprisValue.Flag(song),
            "CanPlay" to MprisValue.Flag(song),
            "CanPause" to MprisValue.Flag(song),
            "CanSeek" to MprisValue.Flag(media != null && song && media.durationMs > 0),
            "CanControl" to MprisValue.Flag(true),
        )
    }

    /** Lo que ha cambiado entre dos estados, para PropertiesChanged (sin Position). */
    fun changed(before: Map<String, MprisValue>?, after: Map<String, MprisValue>): Map<String, MprisValue> =
        after.filter { (name, value) -> name != "Position" && before?.get(name) != value }

    /** Seek relativo: null significa «pasar a la siguiente» (la especificación lo pide si se sale del final). */
    fun seekTarget(positionMs: Long, offsetUs: Long, durationMs: Long): Long? {
        val target = positionMs + millis(offsetUs)
        if (durationMs > 0 && target > durationMs) return null
        return target.coerceAtLeast(0)
    }

    /** SetPosition: se ignora si no es la canción actual o la posición no cabe en ella. */
    fun setPositionTarget(media: MprisMedia?, trackId: String, positionUs: Long): Long? {
        if (media == null || !media.hasSong || trackId != trackId(media.id)) return null
        if (positionUs < 0 || (media.durationMs > 0 && positionUs > micros(media.durationMs))) return null
        return millis(positionUs)
    }

    data class Sample(val id: String?, val positionMs: Long, val atMs: Long, val playing: Boolean)

    /** ¿La posición ha saltado (Seeked)? Un cambio de canción no cuenta: ya lo anuncia Metadata. */
    fun jumped(before: Sample?, now: Sample): Boolean {
        if (before == null || before.id == null || before.id != now.id) return false
        val expected = before.positionMs + if (before.playing) (now.atMs - before.atMs).coerceAtLeast(0) else 0
        return abs(now.positionMs - expected) > JUMP_MS
    }
}

/**
 * Lo que piden los clientes MPRIS, traducido a las funciones del reproductor. Sin canción no hace nada;
 * [dispatch] lleva la orden al hilo de la interfaz (las llamadas D-Bus llegan por otros hilos).
 */
internal class MprisController(
    private val media: () -> MprisMedia?,
    private val positionMs: () -> Long,
    private val actions: () -> MprisActions?,
    private val dispatch: (() -> Unit) -> Unit = { EventQueue.invokeLater(it) },
) {
    private fun withSong(block: (MprisMedia, MprisActions) -> Unit) = dispatch {
        val current = media()
        val target = actions()
        if (current != null && current.hasSong && target != null) block(current, target)
    }
    private fun always(block: (MprisActions) -> Unit) = dispatch { actions()?.let(block) }

    fun playPause() = withSong { _, a -> a.toggle() }
    fun play() = withSong { m, a -> if (!m.playing) a.toggle() }
    fun pause() = withSong { m, a -> if (m.playing) a.toggle() }
    // Oto no tiene «parar»: se queda en pausa, como en los controles de Windows.
    fun stop() = pause()
    fun next() = withSong { _, a -> a.next() }
    fun previous() = withSong { _, a -> a.previous() }
    fun seek(offsetUs: Long) = withSong { m, a ->
        when (val target = Mpris.seekTarget(positionMs(), offsetUs, m.durationMs)) {
            null -> a.next()
            else -> a.seek(target)
        }
    }
    fun setPosition(trackId: String, positionUs: Long) = withSong { m, a -> Mpris.setPositionTarget(m, trackId, positionUs)?.let(a.seek) }
    fun setShuffle(on: Boolean) = withSong { m, a -> if (m.shuffle != on) a.setShuffle(on) }
    fun setLoopStatus(status: String) = withSong { m, a -> Mpris.loopMode(status)?.takeIf { it != m.loop }?.let(a.setLoop) }
    fun setVolume(value: Double) = always { a -> if (value.isFinite()) a.setVolume(value.coerceIn(0.0, 1.0).toFloat()) }
    fun raise() = always { it.raise() }
    fun quit() = always { it.quit() }
}

/**
 * Copia local de la carátula para `mpris:artUrl`: muchos widgets de Linux no cargan https (o no siguen
 * redirecciones). Se guardan las últimas [keep] en la caché de Oto; mientras se descarga se ofrece la https.
 */
internal class MprisArtwork(private val dir: File, private val keep: Int = 6, private val fetch: (String) -> ByteArray) {
    private fun file(url: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.jpg")
    }

    /** `file://` si ya está en disco; si no, la URL tal cual (o nada si no es http). */
    fun url(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val local = file(url)
        if (local.isFile) return local.toPath().toUri().toString()
        return url.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }

    /** Descarga si hace falta. true si ahora hay copia local. No lanza excepciones. */
    fun download(url: String?): Boolean {
        if (url.isNullOrBlank() || !(url.startsWith("https://") || url.startsWith("http://"))) return false
        val target = file(url)
        if (target.isFile) { target.setLastModified(System.currentTimeMillis()); return true }
        return runCatching {
            dir.mkdirs()
            val bytes = fetch(url)
            require(bytes.isNotEmpty()) { "carátula vacía" }
            val temporary = File(dir, target.name + ".part")
            temporary.writeBytes(bytes)
            if (!temporary.renameTo(target)) { temporary.delete(); error("no se pudo guardar la carátula") }
            trim()
            true
        }.onFailure { Timber.w(it, "MPRIS: no se pudo guardar la carátula") }.getOrDefault(false)
    }

    private fun trim() {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") }?.sortedByDescending { it.lastModified() } ?: return
        files.drop(keep).forEach { it.delete() }
    }

    companion object {
        fun forOto() = MprisArtwork(File(OtoDirs.cacheDir, "mpris")) { url ->
            URI.create(artworkUrl(url, 544)).toURL().openConnection().apply { connectTimeout = 8000; readTimeout = 10000 }
                .getInputStream().use { it.readBytes() }
        }
    }
}

/** De dónde lee el bus el estado y a quién pasa las órdenes ([MprisHub] en la app; uno falso en los tests). */
internal interface MprisSource {
    val media: MprisMedia?
    val artUrl: String?
    val controller: MprisController
    fun positionMs(): Long
}

/** Lo que publica el bus. Solo lo implementa LinuxMpris (dbus-java); aquí no se carga nada de D-Bus. */
internal interface MprisPublisher : AutoCloseable {
    /** Vuelve a leer el estado y emite PropertiesChanged si algo cambió. */
    fun refresh()
    /** Comprueba si la posición saltó y emite Seeked. */
    fun tick()
}

/**
 * Estado compartido por las dos formas del escritorio y el hilo del bus. Arranca D-Bus la primera vez que hay
 * algo que enseñar, en su propio hilo; si falla (sin bus de sesión, por ejemplo), queda registrado y Oto sigue igual.
 */
internal object MprisHub : MprisSource {
    @Volatile override var media: MprisMedia? = null
        private set
    @Volatile var actions: MprisActions? = null
    @Volatile var position: StateFlow<Long>? = null
    @Volatile override var artUrl: String? = null
        private set

    private var publisher: MprisPublisher? = null
    private var failed = false
    private var lastArtwork: String? = null
    private val artwork by lazy { MprisArtwork.forOto() }
    private val worker: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { Thread(it, "oto-mpris").apply { isDaemon = true } }.also { pool ->
            pool.scheduleWithFixedDelay({
                if (media?.playing == true) runCatching { publisher?.tick() }
            }, 500, 250, TimeUnit.MILLISECONDS)
        }
    }

    override val controller = MprisController({ media }, { positionMs() }, { actions })

    override fun positionMs(): Long = position?.value ?: 0L

    fun show(next: MprisMedia) {
        media = next
        worker.execute {
            val url = next.artwork
            artUrl = artwork.url(url)
            val publisher = start() ?: return@execute
            runCatching { publisher.refresh() }.onFailure { Timber.w(it, "MPRIS: no se pudo publicar el estado") }
            if (url != lastArtwork) {
                lastArtwork = url
                // En otro hilo: una descarga lenta no debe retrasar el cambio de canción ni el play/pausa.
                if (url != null && !artUrl.orEmpty().startsWith("file:")) downloads.execute {
                    if (artwork.download(url)) worker.execute {
                        if (media?.artwork == url) {
                            artUrl = artwork.url(url)
                            runCatching { this.publisher?.refresh() }
                        }
                    }
                }
            }
        }
    }
    private val downloads by lazy { Executors.newSingleThreadExecutor { Thread(it, "oto-mpris-caratula").apply { isDaemon = true } } }

    private fun start(): MprisPublisher? {
        publisher?.let { return it }
        if (failed || !isLinuxDesktop) return null
        return runCatching { startLinuxMpris(this) }
            .onSuccess { Timber.i("MPRIS: publicado %s", Mpris.BUS_NAME) }
            .onFailure {
                failed = true
                Timber.w(it, "MPRIS: sin bus de sesión o D-Bus no disponible; Oto sigue sin controles del sistema")
                ErrorLog.write("MPRIS (controles multimedia de Linux)", it)
            }
            .getOrNull()?.also { publisher = it }
    }

    /** Al salir de Oto: suelta el nombre del bus y cierra la conexión (espera como mucho un segundo). */
    fun close() {
        media = null
        actions = null
        val done = runCatching {
            worker.submit {
                runCatching { publisher?.close() }.onFailure { Timber.w(it, "MPRIS: error al cerrar") }
                publisher = null
                failed = false
                lastArtwork = null
            }
        }.getOrNull() ?: return
        runCatching { done.get(1, TimeUnit.SECONDS) }
    }
}

/** Publica en MPRIS (solo Linux) lo que enseña el reproductor, al lado de los controles de Windows. */
@Composable
internal fun LinuxMediaTransport(media: MprisMedia, position: StateFlow<Long>, actions: MprisActions) {
    if (!isLinuxDesktop) return
    SideEffect {
        MprisHub.actions = actions
        MprisHub.position = position
    }
    LaunchedEffect(media) { MprisHub.show(media) }
    DisposableEffect(Unit) { onDispose { MprisHub.close() } }
}
