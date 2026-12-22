package io.github.iaguito22.oto.desktop.wallpaper

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.awt.ComposeWindow
import io.github.iaguito22.oto.desktop.DesktopGraphics
import io.github.iaguito22.oto.desktop.RamSaverRules
import io.github.iaguito22.oto.desktop.RamSaverState
import io.github.iaguito22.oto.desktop.playback.AudioTap
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.desktop.ui.artworkUrl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.skia.Image
import timber.log.Timber
import java.io.File
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** El audio que suena, analizado una vez por cuadro para todas las pantallas. */
internal object WallpaperAudio {
    /** Adelanto de la lectura del audio, en ms (ver [update]). */
    const val LEAD_MS = 30f
    val spectrum = Spectrum()
    private var last = 0L
    var hasAudio = false; private set

    fun update(now: Long, dt: Float, p: WallpaperSettings, playing: Boolean) {
        if (now - last < 4_000_000L) return   // otra pantalla ya lo ha hecho en este cuadro
        last = now
        val d = demo
        // Además se piden [Spectrum.AHEAD] muestras más (64 ms) para centrar la ventana larga de los graves en el mismo
        // instante que la corta (ver Spectrum).
        // Se lee un poco por delante de lo que suena (la línea guarda ~128 ms ya escritos): la ventana de 2048 muestras
        // ve un golpe ~15-25 ms después de que empiece y la pantalla tarda uno o dos cuadros más en enseñarlo.
        hasAudio = if (d != null) readDemo(d, now) else playing && AudioTap.read(spectrum.samples, ((LEAD_MS + p.desfase) * 48).toLong() + Spectrum.AHEAD)
        spectrum.update(hasAudio, dt, p.suavizado)
    }

    /**
     * Solo para pruebas: con `OTO_FONDO_DEMO=<archivo de audio>` el fondo «oye» ese archivo (decodificado con FFmpeg)
     * en bucle, como si sonara en Oto, sin cuenta ni red. No reproduce nada por los altavoces.
     */
    val demo: FloatArray? by lazy {
        System.getenv("OTO_FONDO_DEMO")?.let(::File)?.takeIf { it.isFile }?.let { f ->
            runCatching {
                val proc = ProcessBuilder(io.github.iaguito22.oto.desktop.playback.DesktopTools.require("ffmpeg"), "-v", "error", "-i", f.absolutePath,
                    "-ac", "1", "-ar", "48000", "-f", "f32le", "pipe:1").redirectError(ProcessBuilder.Redirect.DISCARD).start()
                val bytes = proc.inputStream.use { it.readBytes() }
                val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                FloatArray(bb.remaining()).also { bb.get(it) }
            }.onFailure { Timber.w(it, "Fondo vivo: no se pudo leer el audio de prueba") }.getOrNull()
        }
    }
    private val demoStart = System.nanoTime()
    private fun readDemo(d: FloatArray, now: Long): Boolean {
        if (d.isEmpty()) return false
        val end = ((now - demoStart) / 1e9 * 48_000).toLong() + (LEAD_MS * 48).toLong() + Spectrum.AHEAD
        val out = spectrum.samples
        for (k in out.indices) { val i = ((end - out.size + k) % d.size).toInt(); out[k] = if (i < 0) 0f else d[i] }
        return true
    }
    val demoPositionMs get() = ((System.nanoTime() - demoStart) / 1_000_000L) % ((demo?.size ?: 1) / 48L).coerceAtLeast(1L)
}

/** Estado visible en Ajustes: si no se pudo poner detrás de los iconos, por qué. */
internal object WallpaperStatus {
    var issue by mutableStateOf<String?>(null)
}

/**
 * Las ventanas del fondo vivo (una por monitor elegido). Va dentro de `application { }`, en «Una ventana» y en el
 * modo de varias ventanas. Apagado (por defecto) no crea nada ni copia audio.
 */
@Composable
internal fun LiveWallpaperWindows(player: DesktopPlayerConnection, liked: Boolean = false, onLike: ((Boolean) -> Unit)? = null) {
    if (!wallpaperSupported) return
    val chosen by WallpaperStore.enabled.collectAsState()
    val settings by WallpaperStore.settings.collectAsState()
    // En pausa con el ahorro de RAM: como apagado (Windows recupera su fondo), sin tocar lo elegido en Extras.
    val saving by RamSaverState.active.collectAsState()
    val paused = RamSaverRules.extrasPaused(saving)
    val enabled = chosen && !paused
    DisposableEffect(enabled) {
        onDispose {
            // al apagarlo (o salir de Oto), que Windows vuelva a pintar el fondo de siempre
            if (enabled) WallpaperHost.refreshWallpaper()
        }
    }
    // sin el fondo vivo, la hora puede ir sola (es una entrada aparte en Extras)
    val like by rememberUpdatedState(liked); val likeAction by rememberUpdatedState(onLike)
    val actions = remember { WidgetActions(player, { like }, { on -> likeAction?.invoke(on) }) }
    // ¿Otro fondo animado detrás (Wallpaper Engine…)? Se consulta en IO para no bloquear la composición inicial.
    var foreign by remember { mutableStateOf(false) }
    if (paused) return
    if (enabled || settings.reloj || settings.controles) LaunchedEffect(Unit) {
        while (isActive) {
            val now = withContext(Dispatchers.IO) { WallpaperHost.foreignWallpaper() }
            if (now != foreign) { Timber.i("Fondo vivo: ${if (now) "hay" else "ya no hay"} otro fondo animado detrás"); foreign = now }
            delay(3000)
        }
    }
    // sin el fondo vivo, la hora y los controles pueden ir solos (cada uno es una entrada aparte en Extras)
    if (!enabled) {
        if (settings.reloj || settings.controles) {
            val primary = remember { WallpaperHost.monitors().let { all -> all.firstOrNull { it.primary } ?: all.firstOrNull() } }
            primary?.let { m ->
                if (settings.reloj) key(m, "hora", foreign) { WidgetOnlyWindow(m, true, player, actions, foreign) }
                if (settings.controles) key(m, "controles", foreign) { WidgetOnlyWindow(m, false, player, actions, foreign) }
            }
        }
        return
    }
    val monitors = remember(settings.monitor) {
        val all = WallpaperHost.monitors()
        when (settings.monitor) {
            "todos" -> all
            "segundo" -> listOfNotNull(all.firstOrNull { !it.primary } ?: all.firstOrNull())
            else -> listOfNotNull(all.firstOrNull { it.primary } ?: all.firstOrNull())
        }
    }
    // «Tu fondo actual» con otro fondo animado: ventana transparente para que se vea a través
    val transparent = foreign && settings.fondo == "actual"
    // Con todas las ventanas cerradas por estar tapadas tampoco hace falta copiar el audio.
    val asleep = remember { mutableStateMapOf<Monitor, Boolean>() }
    val listening = monitors.any { asleep[it] != true }
    DisposableEffect(listening) {
        AudioTap.active = listening
        onDispose { AudioTap.active = false }
    }
    for (m in monitors) key(m) { WallpaperSlot(m, player, actions, transparent) { asleep[m] = it } }
}

/**
 * Cuándo cerrar la ventana del fondo vivo: cuando el escritorio lleva [afterMs] tapado sin parar. Dejar de pintar no
 * devuelve la memoria (~200 MB, casi toda de la gráfica); cerrarla, sí. La espera evita cerrar y abrir a cada cambio
 * de ventana.
 */
internal class CoveredSleep(private val afterMs: Long = 60_000L) {
    private var since: Long? = null

    /** true: la ventana debe estar cerrada. Se llama en cada consulta, con un reloj que no retroceda. */
    fun update(covered: Boolean, nowMs: Long): Boolean {
        if (!covered) { since = null; return false }
        val start = since ?: nowMs.also { since = it }
        return nowMs - start >= afterMs
    }
}

/** La última carátula cargada: al reabrir la ventana con la misma canción no se vuelve a bajar. */
private class LastCover { var url: String? = null; var image: ImageBitmap? = null; var colors: CoverColors? = null }

/** El fondo vivo de un monitor: mira si está tapado y cierra o reabre su ventana ([CoveredSleep]). */
@Composable
private fun WallpaperSlot(monitor: Monitor, player: DesktopPlayerConnection, actions: WidgetActions, transparent: Boolean, onAsleep: (Boolean) -> Unit) {
    // ¿Tapado (pantalla completa o una ventana maximizada)? Se mira aparte, una vez por segundo: antes el bucle de
    // cuadros esperaba a esa consulta y cada segundo se perdía un cuadro.
    val hidden = remember { AtomicBoolean(false) }
    var asleep by remember { mutableStateOf(false) }
    val cover = remember { LastCover() }
    LaunchedEffect(Unit) {
        val sleep = CoveredSleep()
        while (isActive) {
            val h = WallpaperStore.settings.value.pausaCompleta && withContext(Dispatchers.IO) { WallpaperHost.desktopHidden(monitor) }
            hidden.set(h)
            val close = sleep.update(h, System.nanoTime() / 1_000_000L)
            if (close != asleep) {
                Timber.i(if (close) "Fondo vivo: tapado un rato, se cierra su ventana" else "Fondo vivo: destapado, se vuelve a abrir")
                asleep = close; onAsleep(close)
            }
            // cerrada se mira más a menudo: es lo que tarda en volver
            delay(if (close) 400 else if (h) 700 else 1000)
        }
    }
    if (!asleep) key(transparent) { WallpaperWindow(monitor, player, actions, transparent, hidden, cover) }
}

@Composable
private fun WallpaperWindow(monitor: Monitor, player: DesktopPlayerConnection, actions: WidgetActions, transparent: Boolean, hidden: AtomicBoolean, cover: LastCover) {
    val ready = remember { CompletableDeferred<Unit>() }
    DesktopWindow("Oto · Fondo", dedicated = true, transparent = transparent) {
        LaunchedEffect(window) {
            delay(150)
            // Se prepara fuera de la pantalla, a su tamaño y con tu fondo ya pintado, y luego se cuelga: al colgarla
            // pequeña y estirarla a la vista salía un fogonazo blanco cada vez que se reabría (22/12).
            WallpaperHost.prepare(window, monitor)
            withTimeoutOrNull(3000) { ready.await() }
            withTimeoutOrNull(500) { repeat(4) { withFrameNanos { } } }
            val ok = WallpaperHost.attach(window, monitor)
            WallpaperStatus.issue = if (ok) null else "Windows no dejó poner el fondo detrás de los iconos."
            if (!ok) window.isVisible = false
            if (FrameTrace.enabled) { delay(1000); FrameTrace.note("gráfica: " + skiaLayerOf(window)?.renderInfo?.lineSequence()?.firstOrNull { "Video card" in it }) }
            if (ok && transparent) keepUnlayered(window)
        }
        WallpaperContent(player, monitor, window, actions, transparent, hidden, cover) { ready.complete(Unit) }
    }
}

@Composable
private fun WallpaperContent(player: DesktopPlayerConnection, monitor: Monitor, window: java.awt.Window, actions: WidgetActions, transparent: Boolean,
    hidden: AtomicBoolean, last: LastCover, onReady: () -> Unit) {
    val settings by WallpaperStore.settings.collectAsState()
    val p by rememberUpdatedState(settings)
    val np by player.state.collectAsState()
    val lyrics by player.lyrics.collectAsState()
    // El mismo adelanto que la letra de Oto (MobileLyrics.leadMs): 250 ms palabra a palabra y 100 ms línea a línea.
    // Sin él la letra buena (palabra a palabra) iba ~250 ms tarde respecto a la de la app.
    // Menos el ajuste a mano de la canción (positivo: la letra va más tarde).
    val offsets by player.lyricsOffsets.collectAsState()
    val leadMs by rememberUpdatedState(((lyrics as? Lyrics.Synced)?.let { if (it.wordByWord) 250L else 100L } ?: 250L) - (np.id?.let { offsets[it] } ?: 0L))
    val scene = remember { WallpaperScene().apply { audio = WallpaperAudio.spectrum } }
    val lyr = remember { WallpaperLyrics() }
    LaunchedEffect(lyrics) { lyr.set(demoLyrics ?: lyricLines(lyrics)) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current.density
    val frame = remember { mutableLongStateOf(0L) }
    val slowFrame = remember { mutableLongStateOf(0L) }
    var geo by remember { mutableStateOf<Geometry?>(null) }
    val tm = rememberTextMeasurer(cacheSize = 64)
    val widgets = remember { WidgetState() }

    // carátula de lo que suena
    LaunchedEffect(np.artwork) {
        val demo = System.getenv("OTO_FONDO_DEMO_COVER")
        val url = np.artwork
        if (demo == null && url == null) return@LaunchedEffect scene.setCover(null)
        val key = demo ?: url
        if (last.image != null && last.url == key) { scene.setCover(last.image, last.colors); widgets.cover = last.image; return@LaunchedEffect }
        val (img, cols) = withContext(Dispatchers.IO) {
            val i = if (demo != null) loadFile(File(demo)) else loadImage(runCatching { artworkUrl(url!!, 544) }.getOrDefault(url!!))
            i to i?.let(::coverColors)
        }
        last.url = key; last.image = img; last.colors = cols
        scene.setCover(img, cols); widgets.cover = img
    }
    // tu fondo de pantalla de siempre (se vuelve a mirar cada 30 s por si cambia o es una presentación)
    var wallpaper by remember { mutableStateOf<ImageBitmap?>(null) }
    var fit by remember { mutableStateOf("rellenar") }
    LaunchedEffect(Unit) {
        if (transparent || p.fondo != "actual") onReady()   // no hay imagen que esperar
        if (transparent) return@LaunchedEffect   // se ve el otro fondo animado: no hace falta la imagen
        var key = ""
        while (isActive) {
            withContext(Dispatchers.IO) {
                val f = WallpaperHost.currentWallpaperFile()
                fit = WallpaperHost.wallpaperFit()
                // ya ajustado al tamaño de la pantalla: un fondo 4K se quedaba entero en memoria y se escalaba en cada cuadro
                val kf = wallpaperKey(f, fit)
                if (kf != key) { key = kf; wallpaper = desktopWallpaper(monitor, f, fit) }
            }
            onReady()
            delay(30_000)
        }
    }
    // el reloj: limita los fps, ahorra sin música y se para con algo a pantalla completa
    LaunchedEffect(Unit) {
        var last = System.nanoTime(); var lastPlaying = System.nanoTime()
        var posBase = 0L; var posAt = System.nanoTime(); var lastPos = -1L
        while (isActive) {
            if (hidden.get()) { delay(500); last = System.nanoTime(); FrameTrace.reset(); continue }
            val now0 = System.nanoTime()
            val st = player.state.value
            val playing = (st.playing && !st.buffering) || WallpaperAudio.demo != null
            if (playing) lastPlaying = now0
            val idle = !playing && now0 - lastPlaying > 3_500_000_000L && scene.coverT > 2f
            val interval = if (p.fps > 0 && !idle) 1_000_000_000L / p.fps else 0L
            if (idle) {
                delay(400)
                last = System.nanoTime()
                continue
            }
            // Con límite: Windows despierta los temporizadores cada ~15,6 ms, así que solo se duerme si falta mucho y el
            // resto se espera a la pantalla (un refresco cada vez). Antes, a 120 fps, «esperar 7 ms» eran 15 y salían
            // ~50 cuadros a saltos (medido: p50 16,6 ms, p95 31 ms; ahora 115-120 con p95 ~10 ms).

            else if (interval > 0) { val left = interval - (now0 - last); if (left > 20_000_000L) delay((left - 17_000_000L) / 1_000_000L) }
            var now = withFrameNanos { it }.let { System.nanoTime() }
            while (interval > 0 && now - last < interval - 2_500_000L) now = withFrameNanos { it }.let { System.nanoTime() }
            FrameTrace.frame(now - last, interval)
            val dt = ((now - last) / 1e9f).coerceIn(0f, .1f); last = now
            WallpaperAudio.update(now, dt, p, playing)
            if (p.estilo == "onda") {
                val sp = WallpaperAudio.spectrum.samples
                sp.copyInto(scene.td, 0, Spectrum.SHORT_END - scene.td.size, Spectrum.SHORT_END)
            }
            scene.p = p; scene.playing = playing
            if (size.width > 0) scene.ensureGeometry(size.width.toFloat(), size.height.toFloat(), density)
            if (scene.G !== geo) geo = scene.G
            scene.step(dt)
            // el vinilo: 33 rpm mientras suena (más despacio en los respiros)
            if (playing && p.ctlGiro) widgets.spin = (widgets.spin + dt * 3.49f * (1 - .5f * scene.U.slow)) % 6.2832f
            // posición de la letra: la del reproductor, adelantada con el reloj entre actualizaciones
            val pos = if (WallpaperAudio.demo != null) WallpaperAudio.demoPositionMs else player.positionMs.value
            if (pos != lastPos) { lastPos = pos; posBase = pos; posAt = now }
            lyricTime = (posBase + (if (playing) (now - posAt) / 1_000_000L else 0L) + leadMs + p.desfase.toLong()) / 1000f
            frame.longValue++
            if (frame.longValue % maxOf(1, (p.fps.takeIf { it > 0 } ?: 120) / 15) == 0L) slowFrame.longValue++
            FrameTrace.work(System.nanoTime() - now)
        }
    }
    // ── la hora y los controles ──
    val icons = WidgetIcons(rememberVectorPainter(Icons.Rounded.SkipPrevious), rememberVectorPainter(Icons.Rounded.PlayArrow), rememberVectorPainter(Icons.Rounded.Pause),
        rememberVectorPainter(Icons.Rounded.SkipNext), rememberVectorPainter(Icons.Rounded.FavoriteBorder), rememberVectorPainter(Icons.Rounded.Favorite),
        rememberVectorPainter(Icons.Rounded.Shuffle), rememberVectorPainter(Icons.Rounded.Repeat), rememberVectorPainter(Icons.Rounded.RepeatOne),
        rememberVectorPainter(Icons.AutoMirrored.Rounded.VolumeUp))
    val shuffle by player.shuffle.collectAsState()
    val loopMode by player.loopMode.collectAsState()
    val volume by player.volume.collectAsState()
    LaunchedEffect(np, shuffle, loopMode, volume) {
        val demo = WallpaperAudio.demo
        widgets.title = if (demo != null) "Canción de prueba" else np.title
        widgets.artist = if (demo != null) "Fondo vivo de Oto" else np.artist
        widgets.hasSong = demo != null || np.id != null
        widgets.playing = demo != null || (np.playing && !np.buffering)
        widgets.durMs = if (demo != null) demo.size / 48L else np.durationMs
        widgets.shuffle = shuffle; widgets.loop = loopMode.ordinal; widgets.volume = volume
    }
    LaunchedEffect(Unit) { snapshotFlow { actions.liked() }.collect { widgets.liked = it } }
    // vinilo: las siguientes de la cola y sus miniaturas
    val queue by player.queue.collectAsState()
    LaunchedEffect(queue, np.index, p.controles, p.ctlEstilo) {
        if (!p.controles || p.ctlEstilo != "vinilo") return@LaunchedEffect
        widgets.queue = if (WallpaperAudio.demo != null) List(3) { QItem(it + 1, "Siguiente canción ${it + 1}", "Artista de prueba", null) }
            else queue.filter { it.index > np.index }.take(5).map { QItem(it.index, it.title, it.artist, it.artwork) }
        for (q in widgets.queue) {
            val art = q.art ?: continue
            if (art in widgets.thumbs) continue
            withContext(Dispatchers.IO) { loadImage(runCatching { artworkUrl(art, 120) }.getOrDefault(art)) }?.let { widgets.thumbs[art] = it }
        }
        // que no crezca sin fin: solo las de ahora
        widgets.thumbs.keys.retainAll(widgets.queue.mapNotNull { it.art }.toSet())
    }
    // la hora, al empezar cada segundo
    LaunchedEffect(p.reloj, p.hora24, p.segundos, p.relojIdioma) {
        if (!p.reloj) return@LaunchedEffect
        while (isActive) { widgets.tick(p); delay(1000 - System.currentTimeMillis() % 1000 + 5) }
    }
    // la barra de la canción: 4 veces por segundo mientras suena
    LaunchedEffect(p.controles) {
        if (!p.controles) return@LaunchedEffect
        while (isActive) {
            widgets.posMs = if (WallpaperAudio.demo != null) WallpaperAudio.demoPositionMs else player.positionMs.value
            delay(if (widgets.playing && p.ctlProgreso && !hidden.get()) 250 else 1000)
        }
    }
    // el ratón: la ventana del fondo no recibe clics (están los iconos delante), así que se mira dónde está y si se
    // pulsa. Un botón se activa al soltar encima del mismo botón que se pulsó; la barra de volumen, también al arrastrar.
    LaunchedEffect(p.controles) {
        if (!p.controles || !wallpaperSupported) return@LaunchedEffect
        val input = WidgetInput()
        while (isActive) {
            if (hidden.get()) { widgets.hover = null; widgets.pressed = null; input.step(null, false, emptyList()); delay(300); continue }
            val ptr = withContext(Dispatchers.Default) { WallpaperHost.pointer(window, size.width, size.height) }
            val at = ptr?.let { Offset(it.x, it.y) }
            val hit = at?.let { pt -> widgets.hits.firstOrNull { it.rect.contains(pt) } }
            widgets.hover = hit?.id
            val g = geo
            if (p.ctlAlPasar) {
                val near = at != null && g?.ctl?.inflate(g.H * .06f)?.contains(at) == true
                val target = if (near || input.pressed != null) 1f else 0f
                widgets.reveal = if (kotlin.math.abs(widgets.reveal - target) > .02f) widgets.reveal + (target - widgets.reveal) * .3f else target
            } else widgets.reveal = 1f
            input.step(at, ptr?.down == true, widgets.hits)?.let { (id, frac) -> actions.run(id, frac, widgets.durMs) }
            widgets.pressed = input.pressed
            delay(if (ptr == null) 60 else 16)
        }
    }
    val glow = min(1.2f, p.resplandor * (if (p.estilo == "malla") .7f else if (p.estilo == "onda") 1.3f else if (p.estilo == "eclipse") .8f else 1f))
    Box(Modifier.fillMaxSize().background(if (transparent) Color.Transparent else Color.Black).onSizeChanged { size = it }) {
        // 1 · tu fondo de siempre (o el que elijas); con otro fondo animado detrás, nada: se ve ese
        // no lee el reloj: solo se vuelve a pintar si cambia el fondo de pantalla o el tamaño
        if (p.fondo == "actual" && !transparent) Canvas(Modifier.fillMaxSize()) { wallpaper?.let { drawImage(it, dstSize = IntSize(size.width.toInt(), size.height.toInt())) } }
        if (p.fondo == "caratula") {
            // Pre-difuminado una sola vez en Skia fuera del hilo UI (evita BlurEffect de pantalla completa 15 veces/s).
            var blurredCover by remember { mutableStateOf<ImageBitmap?>(null) }
            LaunchedEffect(scene.cover, p.desenfoque) {
                val src = scene.cover
                blurredCover = if (src == null) null else withContext(Dispatchers.Default) {
                    preBlurCover(src, 2f + p.desenfoque * 20f)
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                slowFrame.longValue
                val img = blurredCover ?: scene.cover ?: return@Canvas
                val t = scene.vtime; val drift = if (p.movimiento) 1f else 0f; val s = 1.12f + .03f * sin(t * .05f) * drift
                val side = max(size.width, size.height) * s
                val ox = sin(t * .031f) * size.width * .025f * drift; val oy = cos(t * .027f) * size.height * .025f * drift
                drawSquare(img, androidx.compose.ui.geometry.Rect(Offset((size.width - side) / 2 + ox, (size.height - side) / 2 + oy), androidx.compose.ui.geometry.Size(side, side)))
            }
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = p.opacidad; compositingStrategy = if (p.opacidad < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto }) {
            // 2 · detrás: sombra, luz del bajo, partículas, láseres, ondas
            Canvas(Modifier.fillMaxSize()) { frame.longValue; drawBack(scene, lyr.box) }
            // 3 · el brillo: visualizador difuminado a 0,25× (16× menos píxeles GPU/VRAM, mismo resplandor suave)
            val g0 = geo
            if (glow > 0f && g0 != null && p.visualizador) {
                val r = (10f + 16f * p.resplandor) * density
                val bloomEffect = remember(r) { BlurEffect(r * 0.25f, r * 0.25f, TileMode.Decal) }
                val bloomLayer = rememberGraphicsLayer()
                val half = g0.R * 2.9f + r * 3
                val box = with(LocalDensity.current) { (half * 2).toDp() }
                val ox = with(LocalDensity.current) { (g0.cx - half).toDp() }; val oy = with(LocalDensity.current) { (g0.cy - half).toDp() }
                Canvas(Modifier.offset(ox, oy).size(box)) {
                    frame.longValue
                    val sw = (size.width * 0.25f).roundToInt().coerceAtLeast(1)
                    val sh = (size.height * 0.25f).roundToInt().coerceAtLeast(1)
                    bloomLayer.renderEffect = bloomEffect
                    bloomLayer.alpha = glow
                    bloomLayer.record(size = androidx.compose.ui.unit.IntSize(sw, sh)) {
                        scale(0.25f, 0.25f, Offset.Zero) {
                            translate(half - g0.cx, half - g0.cy) { drawViz(scene, true) }
                        }
                    }
                    scale(4f, 4f, Offset.Zero) { drawLayer(bloomLayer) }
                }
            }
            // 4 · el visualizador, la carátula y la letra
            Canvas(Modifier.fillMaxSize()) {
                frame.longValue
                val t0 = System.nanoTime()
                drawViz(scene, false)
                drawFront(scene)
                with(lyr) { draw(scene, lyricTime, tm) }
                FrameTrace.draw(System.nanoTime() - t0)
            }
        }
        // 5 · la hora y los controles: solo se repintan cuando cambian (o con el bombo, si la hora late)
        if (p.reloj || p.controles) Canvas(Modifier.fillMaxSize()) {
            // la hora que late y el vinilo que gira necesitan cada cuadro; lo demás, solo cuando cambia
            if (p.relojLatido || (p.controles && p.ctlEstilo == "vinilo" && widgets.playing)) frame.longValue
            val g = geo ?: return@Canvas
            drawClock(scene, g, tm, widgets)
            drawControls(scene, g, tm, widgets, icons)
        }
    }
}

/**
 * Una ventana para colgar detrás de los iconos: nace fuera de la pantalla y pequeña, sin marco ni foco; al colgarla
 * ([WallpaperHost.attach]) se coloca y se estira. Con [dedicated], dibuja con la gráfica dedicada
 * ([DesktopGraphics.onDedicated]): con la integrada AMD, el fondo vivo colgado de Progman se paraba ~250 ms cada
 * 10-16 s, y con él todo Oto (comparten el hilo que entrega los cuadros a la gráfica).
 */
@Composable
private fun DesktopWindow(title: String, dedicated: Boolean, transparent: Boolean = false, content: @Composable FrameWindowScope.() -> Unit) = Window(
    create = {
        (if (dedicated) DesktopGraphics.onDedicated { ComposeWindow() } else ComposeWindow()).apply {
            this.title = title
            isUndecorated = true; isResizable = false; isAlwaysOnTop = false; focusableWindowState = false
            // transparente (alfa por píxel): deja ver otro fondo animado que haya detrás (Wallpaper Engine…)
            if (transparent) isTransparent = true
            else { background = java.awt.Color.BLACK; contentPane.background = java.awt.Color.BLACK }   // lo que se ve antes del primer cuadro (era blanco)
            defaultCloseOperation = javax.swing.WindowConstants.DO_NOTHING_ON_CLOSE
            setBounds(-32000, -32000, 64, 64)
        }
    },
    dispose = ComposeWindow::dispose,
    content = content,
)

/**
 * Una ventana transparente colgada del escritorio solo se ve sin WS_EX_LAYERED, y AWT se lo vuelve a poner poco después
 * de mostrarla (30/11, con Wallpaper Engine). Se mira a menudo al principio y luego cada 2 s, mientras viva la ventana.
 */
private suspend fun keepUnlayered(window: java.awt.Window) {
    var n = 0
    while (currentCoroutineContext().isActive) {
        if (WallpaperHost.dropLayered(window) && n > 20) Timber.i("Fondo vivo: AWT volvió a hacer «layered» la ventana")
        delay(if (n++ < 20) 250 else 2000)
    }
}

/** La capa de Skiko de una ventana (para la traza: qué gráfica usa). */
private fun skiaLayerOf(c: java.awt.Component): org.jetbrains.skiko.SkiaLayer? = when (c) {
    is org.jetbrains.skiko.SkiaLayer -> c
    is java.awt.Container -> c.components.firstNotNullOfOrNull(::skiaLayerOf)
    else -> null
}

/** Lo que hacen los botones de los controles del escritorio. */
internal class WidgetActions(private val player: DesktopPlayerConnection, val liked: () -> Boolean, private val like: (Boolean) -> Unit) {
    fun run(id: String, frac: Float, durMs: Long) {
        when (id) {
            "prev" -> player.previous()
            "play" -> player.toggle()
            "next" -> player.next()
            "like" -> like(!liked())
            "shuffle" -> player.setShuffle(!player.shuffle.value)
            "repeat" -> player.cycleLoop()
            "seek" -> if (durMs > 0) player.seekTo((frac * durMs).toLong())
            "vol" -> player.setVolume(frac)
            else -> if (id.startsWith("q:")) id.removePrefix("q:").toIntOrNull()?.let(player::skipTo)
        }
    }
}

/** Tu fondo de pantalla ya colocado como lo coloca Windows en una imagen del tamaño del monitor. */
/** Tu fondo como lo ve Windows ([WallpaperHost.paintDesktop]); si no se puede, el archivo ajustado a mano. */
private fun desktopWallpaper(monitor: Monitor, f: File?, fit: String, crop: androidx.compose.ui.unit.IntRect? = null): ImageBitmap? {
    val w = crop?.width ?: monitor.w
    val h = crop?.height ?: monitor.h
    val cx = crop?.left ?: 0
    val cy = crop?.top ?: 0
    return WallpaperHost.paintDesktop(monitor, cx, cy, w, h)?.let { px ->
        runCatching {
            org.jetbrains.skia.Bitmap().apply {
                allocPixels(org.jetbrains.skia.ImageInfo(w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE))
                installPixels(px); setImmutable()
            }.asComposeImageBitmap()
        }.onFailure { Timber.w(it, "Fondo vivo: no se pudo usar el fondo pintado por Windows") }.getOrNull()
    } ?: f?.let { loadWallpaper(it, monitor.w, monitor.h, fit) }
}

private fun preBlurCover(image: ImageBitmap, sigma: Float): ImageBitmap? = runCatching {
    val dim = 256
    val srcSkia = Image.makeFromBitmap(image.asSkiaBitmap())
    try {
        org.jetbrains.skia.Surface.makeRasterN32Premul(dim, dim).use { surface ->
            val src = org.jetbrains.skia.Rect.makeWH(srcSkia.width.toFloat(), srcSkia.height.toFloat())
            val dst = org.jetbrains.skia.Rect.makeWH(dim.toFloat(), dim.toFloat())
            org.jetbrains.skia.Paint().use { paint ->
                org.jetbrains.skia.ImageFilter.makeBlur(sigma, sigma, org.jetbrains.skia.FilterTileMode.CLAMP).use { blur ->
                    paint.imageFilter = blur
                    surface.canvas.drawImageRect(srcSkia, src, dst, org.jetbrains.skia.SamplingMode.LINEAR, paint, true)
                }
            }
            surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
        }
    } finally {
        srcSkia.close()
    }
}.getOrNull()

/** Cambia si cambia el fondo (archivo, copia de Windows o forma de colocarlo). */
private fun wallpaperKey(f: File?, fit: String): String {
    val t = System.getenv("APPDATA")?.let { File(it, "Microsoft/Windows/Themes/TranscodedWallpaper") }
    return "${f?.path}|${f?.lastModified()}|${f?.length()}|${t?.lastModified()}|$fit"
}

private fun loadWallpaper(f: File, w: Int, h: Int, fit: String): ImageBitmap? = runCatching {
    val src = Image.makeFromEncoded(f.readBytes()).use { it.toComposeImageBitmap() }
    val out = ImageBitmap(w, h)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr,
        androidx.compose.ui.graphics.Canvas(out), androidx.compose.ui.geometry.Size(w.toFloat(), h.toFloat())) { drawWallpaperImage(src, fit) }
    out
}.onFailure { Timber.w(it, "Fondo vivo: no se pudo leer el fondo de pantalla") }.getOrNull()

/**
 * La hora o los controles solos, sin el fondo vivo (cada uno es una entrada aparte en Extras): una ventanita detrás de
 * los iconos del tamaño del widget, que pinta debajo su trozo de tu fondo de pantalla (así parece que va encima del
 * fondo) y solo se vuelve a pintar cuando cambia algo (el vinilo, mientras gira, ~30 veces por segundo).
 */
@Composable
private fun WidgetOnlyWindow(monitor: Monitor, clock: Boolean, player: DesktopPlayerConnection, actions: WidgetActions, transparent: Boolean = false) {
    val settings by WallpaperStore.settings.collectAsState()
    val p by rememberUpdatedState(settings)
    val d = remember { runCatching { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX.toFloat() }.getOrDefault(1f) }
    val g = remember(settings, monitor) { widgetOnlyGeometry(monitor.w.toFloat(), monitor.h.toFloat(), d, settings) }
    val c = (if (clock) g.clock else g.ctl) ?: return
    // el vinilo asoma por la izquierda de su sitio y las sombras salen un poco: margen
    val pad = g.H * .012f + (if (!clock && settings.ctlEstilo == "vinilo") c.height * .5f else 0f)
    val box = androidx.compose.ui.unit.IntRect(max(0, (c.left - pad).toInt()), max(0, (c.top - pad).toInt()), min(monitor.w, (c.right + pad).toInt() + 1), min(monitor.h, (c.bottom + pad).toInt() + 1))
    DisposableEffect(Unit) { onDispose { WallpaperHost.refreshWallpaper() } }
    key(box) {
        // sin la dedicada: con ella costaban +125 MB las dos, y redibujan poco (sin medir si se paran con la integrada)
        DesktopWindow(if (clock) "Oto · Hora" else "Oto · Controles", dedicated = false, transparent = transparent) {
            LaunchedEffect(window) {
                delay(150)
                val ok = WallpaperHost.attach(window, Monitor(monitor.x + box.left, monitor.y + box.top, box.width, box.height, false))
                if (!ok) window.isVisible = false
                if (ok && transparent) keepUnlayered(window)
            }
            val st = remember { WidgetState() }
            val scene = remember { WallpaperScene().apply { audio = Spectrum() } }
            val tm = rememberTextMeasurer(cacheSize = 32)
            val local = remember(g, box) {
                val r = c.translate(-box.left.toFloat(), -box.top.toFloat())
                if (clock) g.copy(clock = r, ctl = null) else g.copy(ctl = r, clock = null)
            }
            var wallpaper by remember { mutableStateOf<ImageBitmap?>(null) }
            LaunchedEffect(Unit) {
                if (transparent) return@LaunchedEffect   // se ve el otro fondo animado: sin su trozo de imagen fija
                var key = ""
                while (isActive) {
                    withContext(Dispatchers.IO) {
                        val f = WallpaperHost.currentWallpaperFile(); val fit = WallpaperHost.wallpaperFit()
                        val k = wallpaperKey(f, fit)
                        if (k != key) { key = k; wallpaper = desktopWallpaper(monitor, f, fit, crop = box) }
                    }
                    delay(30_000)
                }
            }
            if (clock) {
                LaunchedEffect(settings.hora24, settings.segundos, settings.relojIdioma) { while (isActive) { st.tick(settings); delay(1000 - System.currentTimeMillis() % 1000 + 5) } }
                Canvas(Modifier.fillMaxSize().background(if (transparent) Color.Transparent else Color.Black)) {
                    wallpaper?.let { bmp ->
                        if (bmp.width == box.width && bmp.height == box.height) drawImage(bmp, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                        else drawImage(bmp, srcOffset = androidx.compose.ui.unit.IntOffset(box.left, box.top), srcSize = IntSize(box.width, box.height), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                    }
                    scene.p = settings
                    drawClock(scene, local, tm, st)
                }
            } else WidgetControls(monitor, d, g, local, box, wallpaper, st, scene, tm, player, actions, transparent)
        }
    }
}

/** Los controles de la ventanita: lo mismo que en el fondo vivo (WallpaperContent), sin el visualizador. */
@Composable
private fun androidx.compose.ui.window.FrameWindowScope.WidgetControls(
    monitor: Monitor, d: Float, g: Geometry, local: Geometry, box: androidx.compose.ui.unit.IntRect, wallpaper: ImageBitmap?,
    st: WidgetState, scene: WallpaperScene, tm: androidx.compose.ui.text.TextMeasurer, player: DesktopPlayerConnection, actions: WidgetActions,
    transparent: Boolean,
) {
    val settings by WallpaperStore.settings.collectAsState()
    val p by rememberUpdatedState(settings)
    val frame = remember { mutableLongStateOf(0L) }
    val icons = WidgetIcons(rememberVectorPainter(Icons.Rounded.SkipPrevious), rememberVectorPainter(Icons.Rounded.PlayArrow), rememberVectorPainter(Icons.Rounded.Pause),
        rememberVectorPainter(Icons.Rounded.SkipNext), rememberVectorPainter(Icons.Rounded.FavoriteBorder), rememberVectorPainter(Icons.Rounded.Favorite),
        rememberVectorPainter(Icons.Rounded.Shuffle), rememberVectorPainter(Icons.Rounded.Repeat), rememberVectorPainter(Icons.Rounded.RepeatOne),
        rememberVectorPainter(Icons.AutoMirrored.Rounded.VolumeUp))
    val np by player.state.collectAsState()
    val shuffle by player.shuffle.collectAsState()
    val loopMode by player.loopMode.collectAsState()
    val volume by player.volume.collectAsState()
    val queue by player.queue.collectAsState()
    LaunchedEffect(np, shuffle, loopMode, volume) {
        st.title = np.title; st.artist = np.artist; st.hasSong = np.id != null
        st.playing = np.playing && !np.buffering; st.durMs = np.durationMs
        st.shuffle = shuffle; st.loop = loopMode.ordinal; st.volume = volume
    }
    LaunchedEffect(Unit) { snapshotFlow { actions.liked() }.collect { st.liked = it } }
    LaunchedEffect(np.artwork) {
        val url = np.artwork
        val (img, cols) = if (url == null) null to null else withContext(Dispatchers.IO) {
            val i = loadImage(runCatching { artworkUrl(url, 544) }.getOrDefault(url)); i to i?.let(::coverColors)
        }
        scene.setCover(img, cols); st.cover = img
        // los colores de la carátula (opción «de la carátula») se asientan poco a poco en el fondo vivo: aquí, de golpe
        scene.p = p; scene.ensureGeometry(monitor.w.toFloat(), monitor.h.toFloat(), d); repeat(40) { scene.step(.1f) }
        frame.longValue++
    }
    LaunchedEffect(queue, np.index, settings.ctlEstilo) {
        if (settings.ctlEstilo != "vinilo") return@LaunchedEffect
        st.queue = queue.filter { it.index > np.index }.take(5).map { QItem(it.index, it.title, it.artist, it.artwork) }
        for (q in st.queue) {
            val art = q.art ?: continue
            if (art in st.thumbs) continue
            withContext(Dispatchers.IO) { loadImage(runCatching { artworkUrl(art, 120) }.getOrDefault(art)) }?.let { st.thumbs[art] = it }
        }
        st.thumbs.keys.retainAll(st.queue.mapNotNull { it.art }.toSet())
    }
    // la barra (4 veces por segundo mientras suena) y el vinilo girando (~30 cuadros por segundo)
    LaunchedEffect(Unit) {
        var last = System.nanoTime(); var lastPos = 0L
        while (isActive) {
            val spinning = st.playing && p.ctlEstilo == "vinilo" && p.ctlGiro
            delay(if (spinning) 33 else if (st.playing) 250 else 1000)
            val now = System.nanoTime(); val dt = ((now - last) / 1e9f).coerceIn(0f, .5f); last = now
            if (spinning) { st.spin = (st.spin + dt * 3.49f) % 6.2832f; frame.longValue++ }
            if (now - lastPos > 240_000_000L) { lastPos = now; st.posMs = player.positionMs.value }
        }
    }
    // el ratón, como en el fondo vivo
    var px by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(Unit) {
        val input = WidgetInput()
        while (isActive) {
            val ptr = withContext(Dispatchers.Default) { WallpaperHost.pointer(window, px.width, px.height) }
            val at = ptr?.let { Offset(it.x, it.y) }
            st.hover = at?.let { pt -> st.hits.firstOrNull { it.rect.contains(pt) } }?.id
            if (p.ctlAlPasar) {
                val near = at != null && local.ctl?.inflate(g.H * .06f)?.contains(at) == true
                val target = if (near || input.pressed != null) 1f else 0f
                st.reveal = if (kotlin.math.abs(st.reveal - target) > .02f) st.reveal + (target - st.reveal) * .3f else target
            } else st.reveal = 1f
            input.step(at, ptr?.down == true, st.hits)?.let { (id, frac) -> actions.run(id, frac, st.durMs) }
            st.pressed = input.pressed
            delay(if (ptr == null) 60 else 16)
        }
    }
    Canvas(Modifier.fillMaxSize().background(if (transparent) Color.Transparent else Color.Black).onSizeChanged { px = it }) {
        frame.longValue
        wallpaper?.let { bmp ->
            if (bmp.width == box.width && bmp.height == box.height) drawImage(bmp, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            else drawImage(bmp, srcOffset = androidx.compose.ui.unit.IntOffset(box.left, box.top), srcSize = IntSize(box.width, box.height), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        }
        scene.p = settings; scene.playing = st.playing
        drawControls(scene, local, tm, st, icons)
    }
}

@Volatile private var lyricTime = 0f

private fun loadImage(url: String): ImageBitmap? = runCatching {
    val bytes = if (url.startsWith("http")) URI(url).toURL().openConnection().apply { connectTimeout = 6000; readTimeout = 8000 }.getInputStream().use { it.readBytes() }
        else File(URI(url)).readBytes()
    Image.makeFromEncoded(bytes).use { it.toComposeImageBitmap() }
}.onFailure { Timber.w(it, "Fondo vivo: no se pudo cargar la carátula") }.getOrNull()

private fun loadFile(f: File): ImageBitmap? = runCatching { Image.makeFromEncoded(f.readBytes()).use { it.toComposeImageBitmap() } }
    .onFailure { Timber.w(it, "Fondo vivo: no se pudo leer el fondo de pantalla") }.getOrNull()

/** Solo pruebas: letra LRC (línea a línea; las palabras se reparten por la línea) con `OTO_FONDO_DEMO_LRC`. */
private val demoLyrics: List<LLine>? by lazy {
    val f = System.getenv("OTO_FONDO_DEMO_LRC")?.let(::File)?.takeIf { it.isFile } ?: return@lazy null
    val rx = Regex("""\[(\d+):(\d+(?:\.\d+)?)\](.*)""")
    val raw = f.readLines().mapNotNull { rx.matchEntire(it.trim()) }.map { m -> (m.groupValues[1].toInt() * 60 + m.groupValues[2].toFloat()) to m.groupValues[3].trim() }
        .filter { it.second.isNotBlank() }
    raw.mapIndexed { i, (t, text) ->
        val end = raw.getOrNull(i + 1)?.first ?: (t + 4f)
        val ws = text.split(Regex("""\s+""")); val dur = (end - t).coerceAtMost(5f) * .8f
        LLine(t, end, ws.mapIndexed { k, w -> LWord(w, t + dur * k / ws.size) })
    }
}
