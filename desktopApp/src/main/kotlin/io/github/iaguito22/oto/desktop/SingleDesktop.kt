package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.toHeard
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.zIndex
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.account.*
import io.github.iaguito22.oto.desktop.playback.*
import io.github.iaguito22.oto.desktop.ui.*
import io.github.iaguito22.oto.playback.collectionPlayback
import io.github.iaguito22.oto.playback.toggleCollection
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsQuery
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.ui.menu.MenuController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.WindowEvent
import kotlin.math.roundToInt

/** Interfaz elegida en Ajustes. Se lee al arrancar: el cambio se aplica al reiniciar Oto. */
internal object ShellMode {
    private val kv get() = OtoDirs.keyValue("modular_windows")
    val startedSingle: Boolean by lazy { single }
    var single: Boolean
        get() = kv.getString("shell_mode", "single") == "single"
        set(value) { kv.putString("shell_mode", if(value) "single" else "docking") }
}

/** Todo lo de dentro de la ventana se dibuja algo más grande, a la escala de Spotify. */
private const val SingleScale = 1.1f

/** Si hace falta, los laterales se pliegan para dejar sitio al dock y el panel central. */
private const val SingleMinWidth = 720

private const val SingleMinHeight = 460

private const val SingleMiniWidth = 720

/** Alto del mini: el dock (76) escalado. También es su ancho mínimo: encogido del todo es un cuadrado con la carátula. */
internal const val SingleMiniHeight = 84

internal val DockHeight = 76.dp

internal val HeaderHeight = 44.dp

// Relleno de desplazamiento, independiente de dónde termine colocado el dock.
internal val FloatingScrollEnd = DockHeight + 24.dp

/** Lo que se dice al pulsar reproducir sin nada cargado. */
internal const val NothingLoaded = "No hay nada puesto: elige una canción o una lista"

internal val RailNarrow = 72.dp
internal val Gap = 12.dp
private val CenterMin = 440.dp

/**
 * Aire entre los paneles y alrededor de ellos (#13). En una ventana suelta, el justo; maximizada crece con el ancho útil
 * ([width], ya sin la escala): a pantalla completa los paneles se veían enormes y pegados.
 */
internal fun panelGap(width: Dp, maximized: Boolean): Dp = when {
    !maximized -> Gap
    width < 1400.dp -> androidx.compose.ui.unit.lerp(14.dp, 24.dp, ((width - 900.dp) / 500.dp).coerceIn(0f, 1f))
    else -> androidx.compose.ui.unit.lerp(24.dp, 36.dp, ((width - 1400.dp) / 800.dp).coerceIn(0f, 1f))
}

/** Ancho con el que el dock entra entero (todo visible) dentro del panel central. */
/** 8 + 196 + 230 + 196 + 8: lo que pide el propio dock para que todo quepa con el título legible. */
private val DockFitWidth = 640.dp

/** Dónde empieza el dock y cuánto ocupa: centrado sobre el panel central o, si ahí no cabe entero, saliéndose lo justo. */
internal fun singleDockSpan(total: Dp, lib: Dp, right: Dp, gap: Dp): Pair<Dp, Dp> {
    val center = total - lib - right - gap * 2
    val width = maxOf(center - DockInset * 2, DockFitWidth).coerceAtMost(total)
    return (lib + gap + center / 2 - width / 2).coerceIn(0.dp, (total - width).coerceAtLeast(0.dp)) to width
}

/**
 * Mide el contenido siempre con [width], el ancho al que va el panel, y ocupa el que le den en cada momento: al plegar o
 * desplegar, el borde lo descubre sin volver a medir textos ni listas en cada fotograma. Quien lo use recorta.
 */
internal fun Modifier.settledWidth(width: Dp): Modifier = layout { measurable, constraints ->
    val content = measurable.measure(constraints.copy(minWidth = width.roundToPx().coerceAtLeast(0), maxWidth = width.roundToPx().coerceAtLeast(0)))
    layout(if (constraints.hasBoundedWidth) constraints.maxWidth else content.width, content.height) { content.place(0, 0) }
}

/** Con [parked] no ocupa alto y su contenido conserva las medidas que tenía: se guarda y se recupera sin volver a medirlo. */
@Composable
internal fun Modifier.parkedWhile(parked: Boolean): Modifier {
    val last = remember { arrayOfNulls<androidx.compose.ui.unit.Constraints>(1) }
    return layout { measurable, constraints ->
        if (!parked) last[0] = constraints
        val content = measurable.measure(if (!parked) constraints else last[0] ?: constraints.copy(minHeight = 0, maxHeight = 0))
        layout(if (parked) constraints.maxWidth else content.width, if (parked) 0 else content.height) { content.place(0, 0) }
    }
}

/** Un panel que ocupa el ancho animado de [width], leído al colocar para no recomponer. */
internal fun Modifier.animatedWidth(width: () -> Dp): Modifier = layout { measurable, constraints ->
    val w = width().roundToPx().coerceIn(0, constraints.maxWidth)
    val content = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
    layout(content.width, content.height) { content.place(0, 0) }
}

internal fun Rectangle.fitIn(work: DockRect): Rectangle {
    val w = minOf(width, work.width)
    val h = minOf(height, work.height)
    return Rectangle(x.coerceIn(work.x, work.x + work.width - w),
        y.coerceIn(work.y, work.y + work.height - h), w, h)
}

private fun restoredSingleBounds(kv: KeyValueFile): Pair<WindowPosition, DpSize> {
    val x = kv.getLong("single_x", Long.MIN_VALUE)
    val y = kv.getLong("single_y", Long.MIN_VALUE)
    val area = desktopAreas().firstOrNull { x >= it.x && x < it.x + it.width && y >= it.y && y < it.y + it.height }
    val work = area ?: desktopArea(java.awt.Point())
    val w = kv.getLong("single_w", 1360L).coerceIn(SingleMinWidth.toLong(), work.width.coerceAtLeast(SingleMinWidth).toLong()).toInt()
    val h = kv.getLong("single_h", 860L).coerceIn(SingleMinHeight.toLong(), work.height.coerceAtLeast(SingleMinHeight).toLong()).toInt()
    val position = if (area == null) WindowPosition.Aligned(Alignment.Center) else
        WindowPosition(minOf(x.toInt(), work.x + (work.width - w).coerceAtLeast(0)).dp,
            minOf(y.toInt(), work.y + (work.height - h).coerceAtLeast(0)).dp)
    return position to DpSize(w.dp, h.dp)
}

/** Tinte y borde de las islas sobre el fondo de carátula. */
internal val Border = Color.White.copy(alpha = .085f)

// En el panel, el cristal y la carátula cada curva resta su margen al radio exterior.
internal val IslandRadius = 32.dp

private val DockInset = Gap
internal val DockRadius = IslandRadius - DockInset
internal val MiniRadius = 18.dp
internal val ArtInset = 8.dp
private val IslandShape = RoundedCornerShape(IslandRadius)
private val PanelColor = Brush.verticalGradient(listOf(Color(0xC619191B), Color(0xBC101012)))
internal val PanelRim = Brush.verticalGradient(listOf(Color.White.copy(.115f), Color.White.copy(.045f), Border))

internal fun Modifier.island() = clip(IslandShape).background(PanelColor).border(1.dp, PanelRim, IslandShape)

/** Sube al salir el puntero de la ventana o al perder el foco: los hovers se reinician y no se quedan encendidos. */
internal val LocalHoverEpoch = compositionLocalOf { 0 }

/** Verdadero tras usar el teclado (Tab, flechas, Intro); falso al pulsar con el ratón. El anillo de foco solo se ve con teclado. */
internal val LocalKeyboardNav = compositionLocalOf { false }

internal val BackdropVignette = Brush.radialGradient(listOf(Color(0x260E0E0E), Color(0x8C0E0E0E)), radius = 1400f)

/** Compensa el brillo 0,7 horneado en el fondo para el cristal del modo mini (0,7 × 1,48 ≈ 1,04). */
internal val MiniBackdropBoostFilter: ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(floatArrayOf(1.48f, 0f, 0f, 0f, 0f, 0f, 1.48f, 0f, 0f, 0f, 0f, 0f, 1.48f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)),
)

internal val MiniVeil = Brush.horizontalGradient(0f to Color.Transparent, .3f to Color.Black.copy(.26f), .7f to Color.Black.copy(.26f), 1f to Color.Transparent)
internal val MiniFloor = Brush.verticalGradient(.45f to Color.Transparent, 1f to Color.Black.copy(.30f))

/** Biblioteca, contenido, ahora suena y dock en un mismo marco. La letra y las hojas se abren dentro de la ventana. */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun ApplicationScope.SingleDesktop(player: DesktopPlayerConnection, prefs: Prefs, menu: MenuController,
    importer: Importer, account: Account, cloud: Cloud, login: BrowserLogin, downloads: DesktopDownloads,
    lyricsStore: LyricsStore, quit: () -> Unit, existingProfile: Boolean) {
    Window(onCloseRequest = quit, visible = false, title = "Oto · Sesión",
        state = rememberWindowState(width = 1.dp, height = 1.dp), undecorated = true) { }
    DisposableEffect(login) { onDispose { login.cancel() } }
    val kv = remember { OtoDirs.keyValue("modular_windows") }
    val uiScope = rememberCoroutineScope()
    var deviceRevision by remember { mutableIntStateOf(0) }
    val devices = remember(deviceRevision) { DeviceConnection(player, prefs, account, uiScope, lyricsStore) }
    DisposableEffect(devices) { onDispose { devices.close() } }
    val initial = remember { restoredSingleBounds(kv) }
    val state = rememberWindowState(position = initial.first, size = initial.second)
    var miniShortcut by remember { mutableIntStateOf(0) }
    var miniReturn by remember { mutableStateOf<Rectangle?>(null) }
    val miniAnchor = remember { Point() }
    var miniFromMaximized by remember { mutableStateOf(false) }
    /** Venía ajustada por Windows y no se le pudo quitar: ver [leavesMini]. */
    var miniHeldSnap by remember { mutableStateOf(false) }
    var miniFromSnap by remember { mutableStateOf(false) }
    /** Dónde la dejó la vuelta del mini con el tamaño del ajuste, que no es su tamaño normal: ver [normalSave]. */
    var snapBounds by remember { mutableStateOf<Rectangle?>(null) }
    var miniExpandRequest by remember { mutableIntStateOf(0) }
    var miniTransition by remember { mutableStateOf(false) }
    val miniFade = remember { Animatable(0f) }
    val mini = miniReturn != null
    fun expandMini() {
        if (miniReturn != null && !miniTransition) miniExpandRequest++
    }
    val customFrame = remember { System.getProperty("os.name").startsWith("Windows") }
    val localNow by player.state.collectAsState()
    val mirrored by devices.mirror.state.collectAsState()
    val remote by devices.link.remote.collectAsState()
    val now = mirrored?.now ?: localNow
    val queue by player.queue.collectAsState()
    val source by player.source.collectAsState()
    val wholeTracks by player.wholeTracks.collectAsState()
    val listMixAvailable by player.listMixAvailable.collectAsState()
    val shuffle by player.shuffle.collectAsState()
    val loop by player.loop.collectAsState()
    val loopMode by player.loopMode.collectAsState()
    val djActive by player.djActive.collectAsState()
    val djMode by player.djMode.collectAsState()
    val djTanda by player.djTanda.collectAsState()
    val djFullOnce by player.djFullOnce.collectAsState()
    val djNextUp by player.djNextUp.collectAsState()
    val nextMix by player.nextMix.collectAsState()
    val volume by player.volume.collectAsState()
    val currentQuality by player.currentQuality.collectAsState()
    val mixingNow by player.mixing.collectAsState()
    val qualityLabel = currentQuality?.let { q -> listOfNotNull(q.codec.uppercase(), q.bitrate?.let { "${(it + 500) / 1000} kbps" },
        q.sampleRate?.let { if (it % 1000 == 0) "${it / 1000} kHz" else "${it / 1000f} kHz" }).joinToString(" · ") }
    val notices = remember { SnackbarHostState() }
    val likedIds by prefs.likedIds.collectAsState(initial = emptySet())
    val listedIds by prefs.listedIds.collectAsState(initial = emptySet())
    val likedList by prefs.likedList.collectAsState(initial = LocalPlaylist(LIKED_ID, "Me gusta", emptyList()))
    val playlists by prefs.playlists.collectAsState(initial = emptyList())
    val folders by prefs.folders.collectAsState(initial = emptySet())
    val flipped by prefs.sortFlipped.collectAsState(initial = emptySet())
    val pinnedLists by prefs.pinned.collectAsState(initial = emptySet())
    val showRemaining by prefs.showRemaining.collectAsState(initial = false)
    val libraryMenus = remember { LibraryMenus() }
    val session by account.session.collectAsState()
    val menuState by menu.state.collectAsState()
    val isLiked = now.id != null && now.id in likedIds
    val saved = isLiked || (now.id != null && now.id in listedIds)
    var shown by remember { mutableStateOf(true) }
    val drawing = shown && !state.isMinimized
    val ramSaver = rememberRamSaver(prefs, windowsHidden = !drawing)
    var artworkBackground by remember { mutableStateOf(kv.getString("artwork_background") != "false") }
    var backdropOpacity by remember { mutableFloatStateOf(kv.getString("artwork_opacity")?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f) }
    // La letra y los anchos de los paneles se recuerdan por separado en ventana y maximizada.
    val lyricsScale = remember { SingleSize(kv, "lyrics_scale", 1.2f, .8f..2f) }
    fun changeLyricsScale(maximized: Boolean, delta: Float) {
        lyricsScale[maximized] += delta
        lyricsScale.save(maximized)
    }
    var backdrop by remember { mutableStateOf<ImageBitmap?>(null) }
    var palette by remember { mutableStateOf(ArtworkPalette()) }
    LaunchedEffect(now.artwork, drawing, artworkBackground, ramSaver) {
        if (drawing) {
            val (image, colors) = ArtworkLoader.load(now.artwork)
            palette = colors
            backdrop = if (artworkBackground) image?.let { blurredBackdrop(it, saturation = 2f, brightness = 0.7f) } else null
        } else if (ramSaver) backdrop = null
    }
    val accent = palette.primary
    val coverBeat by prefs.coverBeat.collectAsState(initial = true)
    var lyricsOpen by remember { mutableStateOf(false) }
    var devicesOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf<Heard?>(null) }
    val sheetOpen = devicesOpen || saving != null
    val searchFocus = remember { FocusRequester() }
    var searchRequest by remember { mutableStateOf(false) }
    val workspaceFocus = remember { FocusRequester() }
    var restoreWorkspaceFocus by remember { mutableStateOf(false) }
    LaunchedEffect(sheetOpen, lyricsOpen) {
        if (!sheetOpen && !lyricsOpen && restoreWorkspaceFocus) {
            workspaceFocus.restoreFocusedChild()
            restoreWorkspaceFocus = false
        }
    }
    fun keepWorkspaceFocus() {
        if (!sheetOpen && !lyricsOpen) restoreWorkspaceFocus = workspaceFocus.saveFocusedChild()
    }
    var recentsOpen by remember { mutableStateOf(false) }
    var searchFocused by remember { mutableStateOf(false) }
    var recentRowsFocused by remember { mutableStateOf(false) }
    LaunchedEffect(recentsOpen, searchFocused, recentRowsFocused) {
        if (recentsOpen && !searchFocused && !recentRowsFocused) {
            delay(150)
            recentsOpen = false
        }
    }
    var backRequest by remember { mutableIntStateOf(0) }
    var jump by remember { mutableStateOf(LibraryJump()) }
    var navRequest by remember { mutableStateOf(0 to 0) }
    var activeLocal by remember { mutableStateOf<String?>(null) }
    var activeSection by remember { mutableStateOf(0) }
    // Paneles laterales: abiertos o plegados, con su ancho elegido arrastrando el borde.
    var rightOpen by remember { mutableStateOf(kv.getString("single_right") != "false") }
    var libraryWide by remember { mutableStateOf(kv.getString("single_lib") != "narrow") }
    val libWidth = remember { SingleSize(kv, "single_lib_w", 300f, 240f..420f) }
    /** Mientras se arrastra un borde, los paneles y el dock siguen al puntero sin resorte. */
    var draggingPanel by remember { mutableStateOf(false) }
    val rightWidth = remember { SingleSize(kv, "single_right_w", 340f, 280f..480f) }
    fun saveLibrary() = kv.putString("single_lib", if (libraryWide) "wide" else "narrow")
    fun saveRight() = kv.putString("single_right", rightOpen.toString())
    fun goSection(i: Int) {
        expandMini()
        lyricsOpen = false
        devicesOpen = false
        saving = null
        recentsOpen = false
        navRequest = (navRequest.first + 1) to i
    }
    var recentLists by remember { mutableStateOf(kv.getString("single_played_lists")?.split('\n')?.filter { it.isNotBlank() }.orEmpty()) }
    fun touchList(id: String?) {
        if (id == null || id == LIKED_ID || recentLists.firstOrNull() == id) return
        recentLists = (listOf(id) + recentLists.filter { it != id }).take(60)
        kv.putString("single_played_lists", recentLists.joinToString("\n"))
    }
    LaunchedEffect(source?.local, localNow.id, localNow.playing, localNow.buffering, playlists) {
        if (!localNow.playing || localNow.buffering) return@LaunchedEffect
        val list = playlists.firstOrNull { it.id == source?.local } ?: return@LaunchedEffect
        if (list.songs.any { it.id == localNow.id }) touchList(list.id)
    }
    fun openList(id: String) {
        expandMini()
        lyricsOpen = false
        recentsOpen = false
        jump = LibraryJump(jump.version + 1, local = id)
    }
    fun playList(list: LocalPlaylist) {
        if (player.toggleCollection(localId = list.id)) return
        if (list.songs.isEmpty()) return
        player.playShown(list, flipped)
    }
    fun playFolder(name: String, inside: List<LocalPlaylist>) {
        val id = FOLDER_PREFIX + name
        if (player.toggleCollection(localId = id)) return
        // Igual que la tarjeta de la carpeta en «Tu música».
        player.playLocal(LocalPlaylist(id, name, inside.flatMap { it.songs }.distinctBy { it.id }), null, false)
    }
    val playingSource = if (mirrored != null) mirrored?.source else source
    val sourceLabel = playingSource?.let { if (it.kind == "Radio") "Radio de ${it.title}" else it.title }
    // Lo que suena en el móvil se dice siempre, aparte del origen.
    val phoneLabel = mirrored?.let { if (it.now.playing) "Sonando en el móvil" else "En pausa en el móvil" }
    val canOpenSource = playingSource?.let { it.local != null || it.item != null || it.kind in listOf("DJ", "Radio") } == true
    fun showLibrary() {
        expandMini()
        lyricsOpen = false
        recentsOpen = false
    }
    fun openArtist(name: String, id: String?) {
        showLibrary()
        if (name.isNotBlank()) jump = LibraryJump(jump.version + 1, artistId = id.orEmpty(), artistName = name)
    }
    fun openSource() {
        val src = playingSource ?: return
        val localId = src.local
        when {
            src.kind == "DJ" -> goSection(6)
            localId != null -> openList(localId)
            src.item != null -> {
                showLibrary()
                jump = LibraryJump(jump.version + 1, item = src.item)
            }
            src.kind == "Radio" -> { showLibrary(); menu.onQuery(src.title) }
        }
    }
    fun openTrack() {
        if (now.id == null) return
        showLibrary()
        menu.onQuery(listOf(now.title, now.artist).filter(String::isNotBlank).joinToString(" "))
    }
    fun heard(): Heard? = now.toHeard()
    fun mobile(action: String, value: Any? = null, key: String = "value", onSent: () -> Unit = {}) {
        val link = devices.link
        uiScope.launch {
            try {
                link.command(org.json.JSONObject().put("action", action).apply { if (value != null) put(key, value) })
                onSent()
            } catch (_: TimeoutCancellationException) {
                notices.showSnackbar("El móvil no ha respondido")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                timber.log.Timber.w(error, "No se pudo enviar %s al móvil", action)
                notices.showSnackbar("No se pudo controlar el móvil")
            }
        }
    }
    fun playPause() {
        if (mirrored != null) mobile("toggle")
        else if (now.id == null) uiScope.launch { notices.currentSnackbarData?.dismiss(); notices.showSnackbar(NothingLoaded) }
        else player.toggle()
    }
    fun previous() { if (mirrored != null) mobile("previous") else player.previous() }
    fun swipePrevious() {
        val remote = mirrored
        if (remote == null) player.previousTrack()
        else if (remote.now.index > 0) mobile("skip", remote.now.index - 1, key = "index")
    }
    fun next() { if (mirrored != null) mobile("next") else player.next() }
    fun seek(ms: Long) {
        if (mirrored != null) {
            val mirror = devices.mirror
            mobile("seek", ms, "position") { if (mirror.state.value?.now?.id == now.id) mirror.jump(ms) }
        } else player.seekTo(ms)
    }
    var mobileVolume by remember(devices, mirrored != null) { mutableStateOf<Float?>(null) }
    val remoteLevel = remote?.optDouble("volume", .5)?.toFloat()?.coerceIn(0f, 1f) ?: .5f
    val level = if (mirrored == null) volume else mobileVolume ?: remoteLevel
    val currentMirror = mirrored
    LaunchedEffect(mobileVolume, devices) {
        val target = mobileVolume ?: return@LaunchedEffect
        delay(110)
        mobile("volume", target)
        delay(1000)
        mobileVolume = null
    }
    fun setVolume(value: Float) {
        if (mirrored != null) mobileVolume = value.coerceIn(0f, 1f) else player.setVolume(value)
    }
    fun adjustVolume(delta: Float) {
        if (mirrored != null) setVolume((mobileVolume ?: remoteLevel) + delta) else player.adjustVolume(delta)
    }
    // Pulsar el altavoz silencia; volver a pulsarlo recupera el volumen de antes, también si se bajó a cero con la barra o la rueda.
    // Cada salida (este PC o el móvil seguido) recuerda su propio volumen.
    val unmuteKey = if (mirrored == null) "single_unmute" else "single_unmute_mobile"
    LaunchedEffect(unmuteKey, level) {
        if (level <= 0f) return@LaunchedEffect
        delay(500) // solo cuenta donde se queda, no lo que cruza al bajar
        kv.putString(unmuteKey, level.toString())
    }
    fun toggleMute() {
        if (level > 0f) {
            kv.putString(unmuteKey, level.toString())
            setVolume(0f)
        } else setVolume(kv.getString(unmuteKey)?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(1f) ?: .5f)
    }
    fun openDevices() {
        keepWorkspaceFocus()
        expandMini()
        saving = null
        lyricsOpen = false
        devicesOpen = true
    }
    fun openSave(track: Heard) {
        keepWorkspaceFocus()
        expandMini()
        devicesOpen = false
        lyricsOpen = false
        saving = track
    }
    // Clic derecho en las carátulas de lo que suena (panel, dock y mini) y en las filas de la cola.
    val coverMenu = rememberNowPlayingMenu(now, player, prefs, isLiked, mirrored = mirrored != null, djActive = djActive && mirrored == null,
        onSave = { openSave(it) }, onArtist = { name, id -> openArtist(name, id) }, onSource = (::openSource).takeIf { canOpenSource })
    val queueSongMenu = rememberSongMenuBasics(prefs, { openSave(it) }, { name, id -> openArtist(name, id) })
    fun closePanel(): Boolean = when {
        devicesOpen -> { devicesOpen = false; true }
        saving != null -> { saving = null; true }
        lyricsOpen -> { lyricsOpen = false; true }
        recentsOpen -> { recentsOpen = false; true }
        else -> false
    }
    fun goBack() { if (!closePanel()) backRequest++ }
    fun toggleLyrics() {
        keepWorkspaceFocus()
        expandMini()
        recentsOpen = false
        lyricsOpen = !lyricsOpen
    }
    fun openSearch() {
        restoreWorkspaceFocus = false
        lyricsOpen = false
        searchRequest = true
    }
    fun typeToSearch(character: Char) {
        val prefix = if (searchRequest) menu.state.value.query else ""
        devicesOpen = false
        saving = null
        recentsOpen = false
        menu.onQuery(prefix + character)
        openSearch()
    }
    fun shortcuts(e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        if (devicesOpen || saving != null) return e.key == Key.Escape && closePanel()
        return when {
            e.key == Key.Escape -> closePanel() || if (menu.state.value.query.isNotBlank()) {
                menu.onQuery("")
                true
            } else false
            e.isAltPressed && e.key == Key.DirectionLeft -> { goBack(); true }
            e.isCtrlPressed && e.key == Key.L -> { toggleLyrics(); true }
            e.isCtrlPressed && (e.key == Key.K || e.key == Key.F) -> { openSearch(); true }
            e.isCtrlPressed && e.key == Key.B -> { heard()?.let(::openSave); true }
            e.isCtrlPressed && e.isShiftPressed && e.key == Key.M -> { miniShortcut++; true }
            e.key == Key.MediaPlayPause -> { playPause(); true }
            e.isCtrlPressed && e.key == Key.DirectionRight -> { next(); true }
            e.isCtrlPressed && e.key == Key.DirectionLeft -> { previous(); true }
            e.isCtrlPressed && e.key == Key.DirectionUp -> { adjustVolume(.04f); true }
            e.isCtrlPressed && e.key == Key.DirectionDown -> { adjustVolume(-.04f); true }
            else -> false
        }
    }
    // Cerrar la ventana la lleva a la bandeja; Salir (bandeja) cierra Oto. Sin bandeja ni atajo, cerrar sale.
    var shortcutIssue by remember { mutableStateOf<String?>(null) }
    var shortcut by remember { mutableStateOf(kv.getString("shortcut") ?: "CTRL + ALT + O") }
    var revealRequest by remember { mutableIntStateOf(0) }
    fun show() { shown = true; state.isMinimized = false; revealRequest++ }
    fun toggleShown(force: Boolean = false) { if (force || !shown || state.isMinimized) show() else shown = false }
    DisposableEffect(shortcut) {
        val access = DesktopAccess(shortcut) { force -> java.awt.EventQueue.invokeLater { toggleShown(force) } }
        shortcutIssue = access.issue
        onDispose { access.close() }
    }
    io.github.iaguito22.oto.desktop.wallpaper.LiveWallpaperWindows(player, isLiked) { on ->   // fondo de escritorio vivo (Ajustes → Extras)
        now.id?.let { id -> uiScope.launch { prefs.setLiked(Heard(id, now.title, now.artist, now.artwork, now.artists.firstOrNull()?.second), on) }; if (on) player.reportDjReaction(id, io.github.iaguito22.oto.dj.DjReaction.Like) }
    }
    DisposableEffect(player) {
        RamSaver.onTrimNative = { player.unloadStems() }
        onDispose { RamSaver.onTrimNative = null }
    }
    // «Una ventana»: el menú no lleva las entradas de ventanas (Tu música, Letra, Cola); la tarjeta y el clic en el icono abren Oto.
    OtoTray(toggle = { toggleShown() }, player = { show() }, library = null, lyrics = null, queue = null, quit = quit,
        playing = now.playing, hasSong = now.id != null, previous = ::previous, playPause = ::playPause, next = ::next,
        volume = level, setVolume = ::setVolume, title = now.title, artist = now.artist, artwork = now.artwork)
    // Desmonta la ventana principal tras permanecer en bandeja para liberar el contexto D3D12/Skia (~170-235 MB privados).
    var windowMounted by remember { mutableStateOf(true) }
    LaunchedEffect(shown, ramSaver) {
        if (shown) {
            windowMounted = true
        } else {
            delay(if (ramSaver) 2_500L else 10_000L)
            windowMounted = false
            delay(400L)
            RamSaver.trimHidden(clearArtwork = ramSaver)
        }
    }
    if (windowMounted) Window(onCloseRequest = { if (shouldQuitWhenNoTray(java.awt.SystemTray.isSupported(), supportsDesktopShortcut, shortcutIssue)) quit() else shown = false },
        state = state, visible = shown, title = "Oto", icon = painterResource("oto-icon.png"),
        undecorated = customFrame, onKeyEvent = ::shortcuts) {
        if (shown) StemUpdate(player, prefs, existingProfile, uiScope, palette)
        val shortcutCapture = rememberDesktopTypingShortcuts(window, DesktopTypingShortcuts(::playPause, ::typeToSearch,
            searchPending = { searchRequest }, spacePressesFocused = true))
        var nativeFrame by remember(window) { mutableStateOf(false) }
        val surface = remember(window) { WindowSurface(window).also { it.install() } }
        val caption = remember(window) { SingleCaptionZones().also { it.onSizing = surface::onSizing } }
        SideEffect {
            caption.suspended = sheetOpen
            // En el mini solo se cambia el ancho (Windows no ofrece los bordes de arriba y abajo).
            caption.fixedHeight = mini
            caption.onMiniDoubleClick = if (mini && !sheetOpen) ::expandMini else null
        }
        LaunchedEffect(shown, revealRequest) {
            if (shown) {
                if (customFrame) {
                    if (!nativeFrame) nativeFrame = awaitNativeFrame({ window.isShowing }) { enableSingleWindowFrame(window, caption) }
                    if (nativeFrame) window.undecoratedResizerThickness = 0.dp
                }
                window.toFront()
                window.requestFocus()
            }
        }
        DisposableEffect(window) {
            if (AppIcon.windowImages.isNotEmpty()) window.iconImages = AppIcon.windowImages
            // Fondo oscuro en AWT: ningún hueco del área cliente se ve blanco mientras Compose pinta.
            window.background = java.awt.Color(6, 6, 7)
            onDispose { surface.dispose() }
        }
        LaunchedEffect(mini, nativeFrame) {
            window.minimumSize = if (mini) Dimension(SingleMiniHeight, SingleMiniHeight) else Dimension(SingleMinWidth, SingleMinHeight)
            if (nativeFrame) setSnappable(window, true)
        }
        // Tamaño y posición se siguen fuera de la composición: leerlos aquí rehacía la ventana entera en cada paso del arrastre.
        LaunchedEffect(window, nativeFrame, shown, mini) {
            if (!nativeFrame || !shown) return@LaunchedEffect
            snapshotFlow { Triple(state.size, state.position, state.placement) }.collect {
                val rounded = !isZoomed(window) && !isArranged(window) && state.placement == WindowPlacement.Floating
                // Los radios comparten centro con el panel interior cuando hay un margen completo.
                val radius = if (mini) MiniRadius else WindowRadius
                setSingleWindowRounded(window, if (rounded) (radius.value * SingleScale * windowScale(window)).roundToInt() else null)
            }
        }
        fun maximized() = isZoomed(window) || state.placement == WindowPlacement.Maximized
        // El tamaño cambia al maximizar y al restaurar: con él se vuelve a mirar cómo está la ventana.
        val zoomed by remember(window, nativeFrame, shown) { derivedStateOf { state.size; state.placement; maximized() } }
        fun toggleMaximized() {
            if (!nativeFrame || !toggleSingleWindowMaximized(window)) {
                state.placement = if (state.placement == WindowPlacement.Maximized) WindowPlacement.Floating else WindowPlacement.Maximized
            }
        }
        fun maximize() {
            if (maximized()) { toggleMaximized(); return }
            uiScope.launch {
                val work = desktopArea(Point(window.x + window.width / 2, window.y + window.height / 2))
                surface.grow(Dimension(work.width, work.height))
                toggleMaximized()
            }
        }
        val dockAnchor = remember { Point() }
        suspend fun hideMiniLayout() {
            miniFade.animateTo(1f, tween(60, easing = FastOutSlowInEasing))
            // Presenta el velo antes de que DWM cambie la superficie de la ventana.
            withFrameNanos { }
        }
        suspend fun switchMiniLayout(target: Rectangle, restore: Rectangle?) {
            if (restore == null) surface.grow(target.size)
            // El modo y el tamaño nuevos, antes que la ventana: ningún fotograma mide la vista grande con el ancho del mini.
            miniReturn = restore
            surface.prepare(target.size)
            window.bounds = target
        }
        suspend fun revealMiniLayout() {
            repeat(2) { withFrameNanos { } }
            miniFade.animateTo(0f, tween(100, easing = FastOutSlowInEasing))
        }
        LaunchedEffect(miniExpandRequest) {
            if (miniExpandRequest == 0 || miniTransition) return@LaunchedEffect
            val previous = miniReturn ?: return@LaunchedEffect
            miniTransition = true
            try {
                hideMiniLayout()
                val location = window.location
                val work = desktopArea(Point(location.x + window.width / 2, location.y + window.height / 2))
                val restored = miniExpandBounds(previous, miniAnchor, location, work)
                if (miniFromSnap) snapBounds = restored
                switchMiniLayout(restored, restore = null)
                if (miniFromMaximized && !maximized()) {
                    maximize()
                    kotlinx.coroutines.withTimeoutOrNull(1200) { while (!maximized()) delay(25) }
                }
                miniFromMaximized = false
                revealMiniLayout()
            } finally { miniTransition = false }
        }
        // Si Windows coloca el mini (Snap o maximizar), deja de ser mini.
        LaunchedEffect(mini, miniTransition) {
            if (!mini || miniTransition) return@LaunchedEffect
            snapshotFlow { Triple(state.size, state.position, state.placement) }.collectLatest {
                delay(150)
                val arranged = isArranged(window)
                if (!arranged) miniHeldSnap = false
                if (miniReturn != null && leavesMini(maximized(), arranged, state.placement == WindowPlacement.Floating, miniHeldSnap)) {
                    miniReturn = null
                    miniFromMaximized = false
                }
            }
        }
        LaunchedEffect(mini, miniTransition, searchRequest) {
            if (!searchRequest || miniTransition) return@LaunchedEffect
            if (mini) {
                expandMini()
                return@LaunchedEffect
            }
            withFrameNanos { }
            searchFocus.requestFocus()
            recentsOpen = menu.state.value.query.isBlank()
            searchRequest = false
        }
        LaunchedEffect(window) {
            snapshotFlow { Triple(state.position, state.size, state.placement to (state.isMinimized || miniReturn != null || miniTransition)) }
                .collectLatest { (pos, size, mode) ->
                    if (pos !is WindowPosition.Absolute || mode.first != WindowPlacement.Floating || mode.second) return@collectLatest
                    delay(400)
                    if (isArranged(window) || isZoomed(window)) return@collectLatest
                    val save = normalSave(Rectangle(pos.x.value.toInt(), pos.y.value.toInt(), size.width.value.toInt(), size.height.value.toInt()), snapBounds)
                    if (save.size) snapBounds = null
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        if (save.position) {
                            kv.putLong("single_x", pos.x.value.toLong())
                            kv.putLong("single_y", pos.y.value.toLong())
                        }
                        if (save.size) {
                            kv.putLong("single_w", size.width.value.toLong())
                            kv.putLong("single_h", size.height.value.toLong())
                        }
                    }
                }
        }
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        var hoverEpoch by remember { mutableIntStateOf(0) }
        var keyboardNav by remember { mutableStateOf(false) }
        fun toggleMini() {
            if (miniTransition) return
            if (miniReturn != null) { expandMini(); return }
            miniTransition = true
            closePanel()
            // La vista central queda oculta: que el foco no se quede en una fila invisible.
            focusManager.clearFocus()
            uiScope.launch {
                hideMiniLayout()
                // Maximizada: primero vuelve a su tamaño flotante y desde ahí se encoge.
                val wasMaximized = maximized()
                if (wasMaximized) {
                    maximize()
                    kotlinx.coroutines.withTimeoutOrNull(1200) { while (maximized()) delay(30) }
                    delay(60)
                }
                // Ajustada (Snap): deja de estarlo sin moverse. Encogerla no se lo quita, y el mini ajustado deja de ser mini.
                val bounds = window.bounds
                val anchor = Point(dockAnchor)
                miniFromSnap = isArranged(window)
                if (miniFromSnap) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { releaseSnap(window) }
                miniHeldSnap = isArranged(window)
                miniFromMaximized = wasMaximized
                window.minimumSize = Dimension(SingleMiniHeight, SingleMiniHeight)
                val width = minOf(SingleMiniWidth, bounds.width)
                val anchorX = anchor.x.takeIf { it in 1..bounds.width } ?: bounds.width / 2
                val anchorY = anchor.y.takeIf { it in 1..bounds.height } ?: bounds.height
                val target = Rectangle(bounds.x + anchorX - width / 2, bounds.y + anchorY - SingleMiniHeight,
                    width, SingleMiniHeight).fitIn(desktopArea(Point(bounds.x + anchorX, bounds.y + anchorY - 1)))
                miniAnchor.setLocation(target.location)
                switchMiniLayout(target, restore = bounds)
                revealMiniLayout()
            }.invokeOnCompletion { miniTransition = false }
        }
        LaunchedEffect(miniShortcut) { if (miniShortcut > 0) toggleMini() }
        // Fijar: el mini se queda encima de las demás ventanas; la ventana grande nunca.
        var miniPinned by remember { mutableStateOf(kv.getString("mini_pin") == "true") }
        LaunchedEffect(mini, miniPinned) { window.isAlwaysOnTop = mini && miniPinned }
        val systemPlayback = TaskbarPlayback(now.id != null, now.playing, ::previous, ::playPause, ::next)
        TaskbarTransport(window, shown && nativeFrame, systemPlayback)
        WindowsMediaTransport(SystemMedia(now.id != null, now.playing, now.title, now.artist, now.artwork), systemPlayback)
        LinuxMediaTransport(
            MprisMedia.of(now, mirrored?.shuffle ?: shuffle, mirrored?.let { if (it.loop) LoopMode.All else LoopMode.Off } ?: loopMode, level),
            if (mirrored == null) player.positionMs else devices.mirror.position,
            MprisActions(::playPause, ::next, ::previous, ::seek,
                setShuffle = { on -> if (mirrored == null) player.setShuffle(on) else mobile("shuffle", on) },
                setLoop = { mode -> if (mirrored == null) player.setLoop(mode) else mobile("loop", mode != LoopMode.Off) },
                setVolume = ::setVolume, raise = ::show, quit = quit),
        )
        SmoothWheel.Driver(window)
        MaterialTheme(colorScheme = darkColorScheme(primary = accent, onPrimary = Color(0xFF101010), primaryContainer = Color(0xFF303630), secondary = accent, secondaryContainer = Color(0xFF303630), tertiary = accent, background = Color(0xFF0B0B0B), surface = Color(0xFF121212), surfaceVariant = Color(0xFF2A2A2A), surfaceTint = Color.Transparent, surfaceContainerLowest = Color(0xFF0E0E0E), surfaceContainerLow = Color(0xFF151515), surfaceContainer = Color(0xFF1A1A1A), surfaceContainerHigh = Color(0xFF202020), surfaceContainerHighest = Color(0xFF282828)), typography = OtoTypography) {
            val baseDensity = LocalDensity.current
            val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(windowFocused) { if (!windowFocused) hoverEpoch++ }
            val aboveDock = rememberInsetScroll(LocalBringIntoViewSpec.current, 0.dp, FloatingScrollEnd * SingleScale) { keyboardNav }
            CompositionLocalProvider(LocalContentColor provides Color(0xFFEDEDED), LocalHoverEpoch provides hoverEpoch, LocalKeyboardNav provides keyboardNav,
                LocalDesktopShortcutCapture provides shortcutCapture, LocalButtonTips provides !mini,
                LocalRetryPlayback provides { if (mirrored != null) mobile("toggle") else player.retryCurrent() },
                LocalBringIntoViewSpec provides aboveDock,
                LocalDensity provides Density(baseDensity.density * SingleScale, baseDensity.fontScale)) {
                Box(Modifier.fillMaxSize().windowContent(surface) { backdrop.takeIf { drawing && miniFade.value == 0f } to backdropOpacity }.drawWithContent {
                    val fade = miniFade.value
                    if (fade < 1f) drawContent()
                    if (fade > 0f) drawRect(Color(0xFF060607).copy(alpha = fade))
                }.background(Color(0xFF060607))
                    // Antes que nadie: al pulsar con el ratón, la lista no se recoloca como al bajar con el teclado.
                    .onPointerEvent(PointerEventType.Press, androidx.compose.ui.input.pointer.PointerEventPass.Initial) { keyboardNav = false }
                    .onPointerEvent(PointerEventType.Press) { if (it.buttons.isBackPressed) goBack() }
                    .onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && e.key in listOf(Key.Tab, Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.Enter, Key.Spacebar)) keyboardNav = true
                        false
                    }
                    .onPointerEvent(PointerEventType.Exit) { hoverEpoch++ }) {
                    Box(Modifier.matchParentSize().drawWithCache {
                        val g1 = Brush.radialGradient(listOf(accent.copy(alpha = .16f), Color.Transparent), center = Offset(size.width * .14f, size.height * .18f), radius = size.maxDimension * .55f)
                        val g2 = Brush.radialGradient(listOf(accent.copy(alpha = .10f), Color.Transparent), center = Offset(size.width * .86f, size.height * .82f), radius = size.maxDimension * .6f)
                        onDrawWithContent {
                            drawRect(Color(0xFF060607))
                            drawContent()
                            if (backdrop == null) {
                                // Resplandor de reserva sin carátula (como .Root__top-container::before del tema).
                                drawRect(g1)
                                drawRect(g2)
                            }
                        }
                    }) {
                        if (drawing) Crossfade(backdrop, animationSpec = tween(360), label = "carátula", modifier = Modifier.graphicsLayer { alpha = backdropOpacity }) { image ->
                            if (image != null) Box(Modifier.fillMaxSize()) {
                                Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                Box(Modifier.matchParentSize().background(BackdropVignette))
                            }
                        }
                    }
                    val spacious = !mini && zoomed
                    val gap by remember(spacious) { derivedStateOf { panelGap((state.size.width.value / SingleScale).dp, spacious) } }
                    val inset = if (mini) 0.dp else gap
                    // Con una hoja abierta la ventana no se mueve desde aquí, igual que [SingleCaptionZones.suspended].
                    if (!mini && !sheetOpen) SingleDragArea(Modifier.fillMaxWidth().height(headerDragHeight(inset, gap)), customFrame, nativeFrame, caption, ::maximize)
                    BoxWithConstraints(Modifier.fillMaxSize().padding(inset).focusRequester(workspaceFocus).focusGroup()) {
                        val totalWidth = maxWidth
                        // En el mini los paneles siguen medidos con el ancho de la ventana grande: volver no los rehace.
                        val lastWide = remember { object { var value = 0.dp } }
                        SideEffect { if (!mini) lastWide.value = maxWidth }
                        val panelsWidth = if (mini && lastWide.value > 0.dp) lastWide.value else maxWidth
                        // El centro conserva su espacio. La biblioteca cede antes que el panel de reproducción.
                        val sideRoom = panelsWidth - gap * 2 - CenterMin
                        val bothFit = sideRoom >= 520.dp
                        val rightShown = rightOpen && sideRoom >= RailNarrow + 280.dp
                        val libShown = libraryWide && sideRoom >= 240.dp + (if (rightShown) 280.dp else RailNarrow)
                        val rightEff = if (rightShown) minOf(rightWidth[spacious].dp, sideRoom - (if (libShown) 240.dp else RailNarrow)) else RailNarrow
                        val libEff = if (libShown) minOf(libWidth[spacious].dp, sideRoom - rightEff) else RailNarrow
                        // Al cambiar el tamaño de la ventana los paneles siguen al instante; el resorte es para plegar y desplegar.
                        // Maximizar y restaurar también, aunque el ancho de cada modo llegue un fotograma antes o después.
                        val lastTotal = remember { object { var value = panelsWidth to spacious } }
                        // Plegar o desplegar arrastrando conserva el resorte; el resto del arrastre sigue al puntero.
                        val lastShown = remember { object { var value = libShown to rightShown } }
                        val foldChanged = lastShown.value != (libShown to rightShown)
                        SideEffect { lastShown.value = libShown to rightShown }
                        val resizing = lastTotal.value != (panelsWidth to spacious)
                        SideEffect { lastTotal.value = panelsWidth to spacious }
                        val panelSpec: androidx.compose.animation.core.AnimationSpec<Dp> = if (resizing || draggingPanel && !foldChanged) androidx.compose.animation.core.snap() else spring(.82f, 900f)
                        // El rebote no debe estrechar las carátulas de la barra plegada.
                        // Los anchos animados se leen al colocar y al dibujar, nunca aquí: leerlos al componer rehacía la ventana
                        // entera en cada fotograma del plegado (30–50 ms cada uno). Dentro de cada panel, el contenido se mide una vez con
                        // su ancho final y el borde lo descubre ([settledWidth]).
                        val libState = animateDpAsState(libEff, panelSpec, label = "biblioteca")
                        val rightState = animateDpAsState(rightEff, panelSpec, label = "ahoraSuena")
                        val animatedLib = remember(libState) { { libState.value.coerceAtLeast(RailNarrow) } }
                        val animatedRight = remember(rightState) { { rightState.value.coerceAtLeast(0.dp) } }
                        val centerTarget = panelsWidth - libEff - rightEff - gap * 2
                        // Se lee al medir: como valor, la biblioteca se recomponía con cada ancho.
                        val currentCenter by rememberUpdatedState(centerTarget)
                        val gridWidth = remember { { currentCenter } }
                        // El dock flota encima: dentro del panel central si cabe entero; si no, a lo ancho de la ventana.
                        // El dock va centrado sobre el panel central con su ancho. Si no cabe entero, ocupa solo
                        // el mínimo que necesita (sin esconder nada) y se sale por los lados lo justo.
                        fun dockSpan(lib: Dp, right: Dp): Pair<Dp, Dp> = if (mini) 0.dp to totalWidth else singleDockSpan(totalWidth, lib, right, gap)
                        val (dockX, dockWidth) = dockSpan(libEff, rightEff)
                        val dockLift = if (mini) 0.dp else DockInset
                        SideEffect {
                            if (!mini) dockAnchor.setLocation(
                                ((dockX + dockWidth / 2 + inset).value * SingleScale).roundToInt(),
                                ((maxHeight - dockLift + inset).value * SingleScale).roundToInt())
                        }
                        val dockDensity = LocalDensity.current
                        val dockBackdrop = with(dockDensity) { Offset(dockX.toPx(), (maxHeight - DockHeight - dockLift).toPx()) }
                        val dockSizePx = with(dockDensity) { androidx.compose.ui.geometry.Size(dockWidth.toPx(), DockHeight.toPx()) }
                        val dockBlurEffect = remember(dockDensity) {
                            val r = with(dockDensity) { (45.dp / 4f).toPx() }
                            BlurEffect(r, r, TileMode.Clamp)
                        }
                        // Solo se graba la franja detrás del dock a 0,25× (~16 KB) y con cadencia acotada (~4 Hz máx. o al cambiar
                        // fondo/layout): evita re-dibujar los 3 paneles enteros y aplicar BlurEffect D3D en cada frame de coverBeat/barras/letra.
                        val dockBlurLayer = rememberGraphicsLayer()
                        val dockBlurCache = remember {
                            object {
                                var lastRecordNs = 0L
                                var lastBackdrop: ImageBitmap? = null
                                var lastOpacity = -1f
                                var lastSw = -1
                                var lastSh = -1
                                var lastX = Float.NaN
                                var lastY = Float.NaN
                                var lastDrawing = false
                                var lastLyrics = false
                            }
                        }
                        Column(Modifier.fillMaxSize().drawWithContent {
                            this@drawWithContent.drawContent()
                            if (!mini) {
                                val sw = (dockSizePx.width * 0.25f).roundToInt().coerceAtLeast(1)
                                val sh = (dockSizePx.height * 0.25f).roundToInt().coerceAtLeast(1)
                                val curBackdrop = backdrop
                                val nowNs = System.nanoTime()
                                val keyChanged = dockBlurCache.lastBackdrop !== curBackdrop ||
                                    dockBlurCache.lastOpacity != backdropOpacity ||
                                    dockBlurCache.lastSw != sw ||
                                    dockBlurCache.lastSh != sh ||
                                    dockBlurCache.lastX != dockBackdrop.x ||
                                    dockBlurCache.lastY != dockBackdrop.y ||
                                    dockBlurCache.lastDrawing != drawing ||
                                    dockBlurCache.lastLyrics != lyricsOpen
                                val minIntervalNs = if (lyricsOpen) 500_000_000L else 10_000_000_000L
                                if (keyChanged || (nowNs - dockBlurCache.lastRecordNs) >= minIntervalNs) {
                                    dockBlurCache.lastRecordNs = nowNs
                                    dockBlurCache.lastBackdrop = curBackdrop
                                    dockBlurCache.lastOpacity = backdropOpacity
                                    dockBlurCache.lastSw = sw
                                    dockBlurCache.lastSh = sh
                                    dockBlurCache.lastX = dockBackdrop.x
                                    dockBlurCache.lastY = dockBackdrop.y
                                    dockBlurCache.lastDrawing = drawing
                                    dockBlurCache.lastLyrics = lyricsOpen
                                    val bgInset = inset.toPx()
                                    val fullW = size.width + bgInset * 2f
                                    val fullH = size.height + bgInset * 2f
                                    dockBlurLayer.colorFilter = DockBackdropColorFilter
                                    dockBlurLayer.renderEffect = dockBlurEffect
                                    dockBlurLayer.record(size = androidx.compose.ui.unit.IntSize(sw, sh)) {
                                        scale(0.25f, 0.25f, Offset.Zero) {
                                            translate(-dockBackdrop.x, -dockBackdrop.y) {
                                                drawRect(Color(0xFF060607), topLeft = Offset(-bgInset, -bgInset), size = androidx.compose.ui.geometry.Size(fullW, fullH))
                                                if (curBackdrop != null && drawing) {
                                                    val scaleCrop = maxOf(fullW / curBackdrop.width, fullH / curBackdrop.height)
                                                    val drawW = (curBackdrop.width * scaleCrop).roundToInt().coerceAtLeast(1)
                                                    val drawH = (curBackdrop.height * scaleCrop).roundToInt().coerceAtLeast(1)
                                                    val ox = (-bgInset + (fullW - drawW) * 0.5f).roundToInt()
                                                    val oy = (-bgInset + (fullH - drawH) * 0.5f).roundToInt()
                                                    drawImage(
                                                        curBackdrop,
                                                        dstOffset = androidx.compose.ui.unit.IntOffset(ox, oy),
                                                        dstSize = androidx.compose.ui.unit.IntSize(drawW, drawH),
                                                        alpha = backdropOpacity,
                                                    )
                                                    drawRect(Color(0x5A0E0E0E), topLeft = Offset(-bgInset, -bgInset), size = androidx.compose.ui.geometry.Size(fullW, fullH))
                                                }
                                                this@drawWithContent.drawContent()
                                            }
                                        }
                                    }
                                }
                            }
                        }, verticalArrangement = Arrangement.spacedBy(gap)) {
                            // Ambos extremos reservan el mismo ancho para mantener centrado el buscador.
                            if (!mini) Row(Modifier.fillMaxWidth().height(HeaderHeight), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.width(116.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.captionHole(caption, CaptionHole.Settings)) { TopButton(Icons.Outlined.Settings, "Ajustes") { goSection(4) } }
                                    Box(Modifier.captionHole(caption, CaptionHole.Account)) { AccountButton(session != null, session?.name.orEmpty(), session?.photo, accent) { goSection(5) } }
                                    DesktopUpdateButton(accent, size = 32.dp, modifier = Modifier.captionHole(caption, CaptionHole.Update))
                                }
                                Spacer(Modifier.weight(1f))
                                val searchWidth = (totalWidth * .38f).coerceIn(220.dp, 520.dp) + 40.dp
                                Pill(Modifier.width(searchWidth).captionHole(caption, CaptionHole.Search)) {
                                    TopButton(MobileIcons.search, "Buscar o ver recientes (Ctrl+K)", onClick = ::openSearch)
                                    DesktopSearchField(menuState.query, {
                                        lyricsOpen = false
                                        recentsOpen = false
                                        menu.onQuery(it)
                                    },
                                        Modifier.weight(1f).focusRequester(searchFocus)
                                            .semantics { contentDescription = "Buscar música" }
                                            .onFocusChanged {
                                                searchFocused = it.isFocused
                                                if (it.isFocused) menu.warmUpSearch()
                                                if (it.isFocused && menuState.query.isBlank()) recentsOpen = true
                                            }
                                            .onPreviewKeyEvent { e ->
                                                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                                                    menu.onQuery("")
                                                    recentsOpen = false
                                                    focusManager.clearFocus()
                                                    true
                                                } else if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) {
                                                    menu.searchNow()
                                                    true
                                                } else false
                                            },
                                        textStyle = OtoType.body.copy(color = Color.White), cursorBrush = SolidColor(Color.White),
                                        decorationBox = { field ->
                                            Box {
                                                if (menuState.query.isBlank()) Text("¿Qué quieres escuchar?", style = OtoType.body, color = Color.White.copy(.55f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                field()
                                            }
                                        })
                                    if (menuState.query.isNotBlank()) TopButton(Icons.Rounded.Close, "Limpiar búsqueda") { menu.onQuery("") }
                                    TopButton(Icons.Outlined.Explore, "Explorar", tint = if (activeSection == 1 && activeLocal == null) accent else null) { goSection(1) }
                                    Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(20.dp).background(Color.White.copy(.16f)))
                                    TopButton(Icons.Rounded.Devices, "Dispositivos", tint = if (mirrored != null || remote != null) accent else null, onClick = ::openDevices)
                                }
                                Spacer(Modifier.weight(1f))
                                Box(Modifier.width(116.dp), contentAlignment = Alignment.CenterEnd) {
                                    if (customFrame) Box(Modifier.captionHole(caption, CaptionHole.Window)) {
                                        SingleWindowControls(accent, zoomed,
                                            minimize = { state.isMinimized = true }, maximize = ::maximize,
                                            close = { window.dispatchEvent(WindowEvent(window, WindowEvent.WINDOW_CLOSING)) })
                                    }
                                }
                            }
                            // En el mini la vista central sigue compuesta y medida (altura cero y sin foco): al volver está como se dejó.
                            CompositionLocalProvider(LocalWindowDrawing provides (drawing && !mini)) {
                            Row((if (mini) Modifier else Modifier.weight(1f)).clipToBounds().parkedWhile(mini).fillMaxWidth()
                                .focusProperties { onEnter = { if (mini) cancelFocusChange() } }.focusGroup()) {
                                SingleLibraryRail(animatedLib, libEff, accent, activeSection, activeLocal,
                                    likedList, playlists, folders, recentLists, djActive, ::goSection, ::openList, ::playList, ::playFolder,
                                    playback = { collectionPlayback(source, localNow.id, localNow.playing, localId = it) },
                                    onToggle = {
                                        libraryWide = !libShown
                                        if (libraryWide && rightShown && !bothFit && sideRoom >= 240.dp + RailNarrow) {
                                            rightOpen = false
                                            saveRight()
                                        }
                                        saveLibrary()
                                    }, pinned = pinnedLists, menu = libraryMenus.open)
                                PanelHandle(accent, gap, "Cambiar el ancho de la biblioteca",
                                    start = { libEff },
                                    drag = { width ->
                                        libraryWide = width >= 190.dp
                                        // Con la cola abierta, la biblioteca crece hasta dejarla en su mínimo, y no más allá de lo que se ve.
                                        draggingPanel = true
                                        val limit = if (rightShown) maxOf(240.dp, sideRoom - 280.dp) else 420.dp
                                        if (libraryWide) libWidth[spacious] = width.coerceIn(240.dp, minOf(420.dp, limit)).value
                                    }, end = { draggingPanel = false; saveLibrary(); libWidth.save(spacious) })
                                Box(Modifier.weight(1f).fillMaxHeight().island().settledWidth(centerTarget)) {
                                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (lyricsOpen) 0f else 1f }.focusProperties {
                                        onEnter = { if (lyricsOpen) cancelFocusChange() }
                                    }.focusGroup()) {
                                        CompositionLocalProvider(
                                            LocalFloatingDockInset provides FloatingScrollEnd,
                                            LocalBackOutset provides EmbeddedBackOutset,
                                            LocalWindowDrawing provides (drawing && !mini && !lyricsOpen),
                                        ) {
                                            LibrarySpace(player, prefs, menu, importer, account, cloud, login, downloads, palette, ::openSave, ::openDevices,
                                                navigation = navRequest, jump = jump, onAccountFromMobile = { devices.requestAccount(); openDevices() },
                                                artworkBackground = artworkBackground, onArtworkBackground = {
                                                    artworkBackground = it
                                                    kv.putString("artwork_background", it.toString())
                                                }, backdropOpacity = backdropOpacity, onBackdropOpacity = {
                                                    backdropOpacity = it
                                                    kv.putString("artwork_opacity", it.toString())
                                                }, shortcut = shortcut, shortcutIssue = shortcutIssue, onShortcut = {
                                                    shortcut = it
                                                    kv.putString("shortcut", it)
                                                },
                                                playerVisible = true, floatingPanel = false, notices = notices, onSource = ::openSource,
                                                remoteLink = devices.link, following = mirrored?.now, showVolume = false, embedded = true,
                                                embeddedGridWidth = gridWidth,
                                                onEmbeddedSearch = ::openSearch,
                                                onEmbeddedLocation = { section, id -> activeSection = section; activeLocal = id },
                                                embeddedBack = backRequest, embeddedRecents = recentsOpen,
                                                onEmbeddedRecentsDismiss = { recentsOpen = false; recentRowsFocused = false },
                                                onEmbeddedRecentsFocus = { recentRowsFocused = it }, onQuit = quit, menus = libraryMenus)
                                        }
                                    }
                                    Reveal(lyricsOpen && drawing, Modifier.fillMaxSize(), enter = fadeIn(tween(130)) + slideInVertically(spring(.78f, 700f)) { it / 10 },
                                        exit = fadeOut(tween(100)) + slideOutVertically(tween(130)) { it / 14 }) {
                                        val lyrics by player.lyrics.collectAsState()
                                        val lyricsLoading by player.lyricsLoading.collectAsState()
                                        // La reparación (espacios de NetEase) solo vale para la letra de la que salió: al cambiar de
                                        // canción se enseña la nueva en el mismo fotograma, sin pasar un instante por la anterior.
                                        var repair by remember { mutableStateOf<Pair<Lyrics?, Lyrics>?>(null) }
                                        LaunchedEffect(localNow.id, lyrics) {
                                            val id = localNow.id ?: return@LaunchedEffect
                                            val query = LyricsQuery(id, localNow.title, localNow.artist, localNow.album, localNow.durationMs)
                                            lyricsStore.repairNetEaseSpacing(query, lyrics)?.let { repair = lyrics to it }
                                        }
                                        val repairedLyrics = repair?.takeIf { it.first === lyrics }?.second ?: lyrics
                                        val phoneLyrics = rememberRemoteLyrics(lyricsStore, mirrored?.now, lyricsOpen && drawing)
                                        // Se consulta en cada fotograma: al pasar la música del móvil al PC la letra sigue con el reloj bueno.
                                        val lyricMirror by rememberUpdatedState(devices.mirror)
                                        val lyricFocus = remember { FocusRequester() }
                                        LaunchedEffect(Unit) { if (lyricsOpen) lyricFocus.requestFocus() }
                                        // Se cierra con el botón del dock, Ctrl+L o Esc. Solo quedan − / + discretos arriba.
                                        val sizeHover = remember(hoverEpoch) { MutableInteractionSource() }
                                        val sizeHovered by sizeHover.collectIsHoveredAsState()
                                        BoxWithConstraints(Modifier.fillMaxSize()
                                            .focusRequester(lyricFocus).focusable()
                                            .pointerInput(Unit) { detectTapGestures { } }) {
                                            val side = (maxWidth * .1f).coerceIn(24.dp, 120.dp)
                                            Column(Modifier.fillMaxSize().padding(start = side, end = side, top = 34.dp, bottom = 10.dp)) {
                                                MobileLyrics(now.id, if (mirrored == null) repairedLyrics else phoneLyrics.lyrics,
                                                    if (mirrored == null) lyricsLoading else phoneLyrics.loading, drawing && now.playing && !now.buffering,
                                                    { lyricMirror.let { if (it.state.value != null) it.position.value else player.position() } }, ::seek,
                                                    lyricsStore, prefs, lyricsScale[spacious] * 1.12f, bottomInset = DockHeight + 24.dp, about = now)
                                            }
                                            val tools by animateFloatAsState(if (sizeHovered) 1f else .35f, tween(100), label = "tamañoLetra")
                                            Row(Modifier.align(Alignment.TopEnd).padding(8.dp).hoverable(sizeHover).graphicsLayer { alpha = tools }) {
                                                TopButton(Icons.Rounded.Remove, "Reducir letra") { changeLyricsScale(spacious, -.1f) }
                                                TopButton(Icons.Rounded.Add, "Ampliar letra") { changeLyricsScale(spacious, .1f) }
                                            }
                                        }
                                    }
                                }
                                PanelHandle(accent, gap, "Cambiar el ancho de Ahora suena",
                                    start = { rightEff },
                                    reversed = true,
                                    drag = { width ->
                                        // Un arrastre corto desde el panel plegado por falta de sitio no olvida que estaba abierto.
                                        draggingPanel = true
                                        if (rightShown || width >= 230.dp) rightOpen = width >= 230.dp
                                        if (width >= 230.dp) {
                                            // Si no cabe junto a la biblioteca abierta, se pliega la biblioteca (como al pulsar «<<»).
                                            // Solo se guarda lo que el gesto llega a mostrar (la biblioteca abierta cede hasta 240).
                                            val visible = sideRoom - (if (libraryWide) 240.dp else RailNarrow)
                                            rightWidth[spacious] = width.coerceIn(280.dp, minOf(480.dp, maxOf(280.dp, visible))).value
                                        }
                                    }, end = { draggingPanel = false; saveRight(); rightWidth.save(spacious) })
                                NowPlayingPanel(animatedRight, rightEff, accent,
                                    now, sourceLabel, drawing && windowFocused && !mini && localNow.playing && mirrored == null, coverBeat, player::beat,
                                    qualityLabel.takeIf { mirrored == null },
                                    MixPrepStateMachine.resolve(nextMix, mixing = mixingNow, mirrored = mirrored != null),
                                    phoneLabel,
                                    onSource = if (canOpenSource) ::openSource else null,
                                    onTrack = ::openTrack, onArtist = ::openArtist,
                                    onToggle = {
                                        rightOpen = !rightShown
                                        saveRight()
                                    }, saved = saved, onSave = { heard()?.let(::openSave) }, djQueue = djActive,
                                    coverMenu = coverMenu) { listState, nowPlayingHeader ->
                                    if (mirrored != null) {
                                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(bottom = 16.dp + FloatingScrollEnd)) {
                                            item { nowPlayingHeader() }
                                            item {
                                                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
                                                    RemoteActions(devices.link,
                                                        onError = { message -> uiScope.launch { notices.showSnackbar(message) } })
                                                }
                                            }
                                        }
                                    } else QueuePane(queue, localNow.id, shuffle, loop, palette, { player.setShuffle(!shuffle, null, temporary = true) }, { player.cycleLoop(temporary = true) },
                                        player::move, player::remove, { uiScope.launch { notices.clearQueueWithUndo(player) } }, player::skipTo,
                                        wholeTracks = wholeTracks,
                                        onWholeTracks = if (listMixAvailable && localNow.id != null && source?.kind != "DJ") player::setWholeTracks else null,
                                        currentIndex = localNow.index, loopMode = loopMode, djActive = djActive, djMode = djMode, djTanda = djTanda,
                                        djFullOnce = djFullOnce, djNextUp = djNextUp, onPlayDjFullOnce = player::playDjFullOnce,
                                        onVetoDjNextUp = player::vetoDjNextUp, nextMix = nextMix,
                                        onSelectDjMode = { player.setDjMode(it, temporary = true) },
                                        refined = true, bottomInset = 16.dp + FloatingScrollEnd, onSkipDjTanda = player::skipDjTanda, onArtist = ::openArtist,
                                        listState = listState, panelHeader = nowPlayingHeader, songMenu = queueSongMenu)
                                }
                            }
                            }
                        }
                            Dock(Modifier.align(Alignment.BottomStart).offset(y = -dockLift).layout { measurable, constraints ->
                                val (x, width) = dockSpan(animatedLib(), animatedRight())
                                val dock = measurable.measure(constraints.copy(minWidth = width.roundToPx(), maxWidth = width.roundToPx()))
                                layout(dock.width, dock.height) { dock.place(x.roundToPx(), 0) }
                            }.height(DockHeight).zIndex(5f),
                                mini, customFrame, dockBlurLayer, backdrop, backdropOpacity,
                                now, if (mirrored == null) player.positionMs else devices.mirror.position, drawing, accent, saved,
                                mirrored?.shuffle ?: shuffle, mirrored?.let { if (it.loop) LoopMode.All else LoopMode.Off } ?: loopMode,
                                lyricsOpen, nextMix.takeIf { mirrored == null },
                                onToggle = ::playPause, onPrev = ::previous, onNext = ::next, onSwipePrev = ::swipePrevious, onSeek = ::seek,
                                onShuffle = {
                                    if (currentMirror == null) player.setShuffle(!shuffle) else mobile("shuffle", !currentMirror.shuffle)
                                }, onLoop = {
                                    if (currentMirror == null) player.cycleLoop() else mobile("loop", !currentMirror.loop)
                                },
                                onLyrics = ::toggleLyrics, onSave = { heard()?.let(::openSave) },
                                volume = level, onVolume = ::setVolume, onMute = ::toggleMute, onMini = ::toggleMini,
                                onMinimize = { state.isMinimized = true },
                                onClose = { window.dispatchEvent(WindowEvent(window, WindowEvent.WINDOW_CLOSING)) },
                                onDragWindow = { if (nativeFrame) beginSystemMove(window) },
                                onCover = (::openSource).takeIf { canOpenSource }, onArtist = ::openArtist,
                                pinned = miniPinned, onPin = { miniPinned = !miniPinned; kv.putString("mini_pin", miniPinned.toString()) },
                                coverMenu = coverMenu, showRemaining = showRemaining,
                                onRemaining = { uiScope.launch { prefs.setShowRemaining(!showRemaining) } })

                        if (devicesOpen) SingleSheet("Dispositivos", { devicesOpen = false }, fitContent = true) {
                            DevicesPane(devices) {
                                devices.close()
                                OtoDirs.keyValue("local_link").putString("secret", null)
                                deviceRevision++
                            }
                        } else saving?.let { track ->
                            SingleSheet("Guardar", { saving = null }) {
                                SaveSpace(track, prefs, palette) { player.reportDjReaction(track.id, it) }
                            }
                        }
                        // Centrado con el reproductor, que va con el panel del medio y no con la ventana.
                        OtoSnackbarHost(notices, Modifier.align(Alignment.BottomCenter).offset(x = dockX + dockWidth / 2 - maxWidth / 2).zIndex(12f).padding(bottom = DockHeight + 28.dp))
                    }
                    if (nativeFrame && !zoomed) {
                        SingleResizeEdges(mini) { edge -> beginSingleWindowResize(window, edge) }
                    }
                }
            }
        }
    }
}

internal fun Modifier.subtleHoverScale(source: MutableInteractionSource, amount: Float = 1.035f): Modifier = composed {
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .98f else if (hovered) amount else 1f, tween(80), label = "hoverScale")
    graphicsLayer { scaleX = scale; scaleY = scale }
}

internal fun Modifier.trackLink(action: (() -> Unit)?, label: String? = null): Modifier =
    if (action == null) this else composed {
        val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
        pointerHoverIcon(PointerIcon.Hand)
            .clickable(source, null, onClickLabel = label, onClick = action)
            .subtleHoverScale(source)
    }
