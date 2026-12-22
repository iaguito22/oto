package io.github.iaguito22.oto.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.outlined.PushPin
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
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.zIndex
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.account.*
import io.github.iaguito22.oto.desktop.playback.*
import io.github.iaguito22.oto.desktop.ui.awaitUiTick
import io.github.iaguito22.oto.desktop.ui.*
import io.github.iaguito22.oto.playback.CollectionPlayback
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
import kotlinx.coroutines.flow.StateFlow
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
/** Carátula y franja de controles de ventana en el mini más estrecho. */
private const val SingleMiniMinWidth = 96
private const val SingleMiniWidth = 720
/** Dock (76) + márgenes (6 + 6), escalado. */
private const val SingleMiniHeight = 84
private val DockHeight = 76.dp
// Relleno de desplazamiento, independiente de dónde termine colocado el dock.
private val FloatingScrollEnd = DockHeight + 24.dp
private val RailNarrow = 72.dp
private val Gap = 12.dp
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

private fun Rectangle.fitIn(work: DockRect): Rectangle {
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
private val Border = Color.White.copy(alpha = .085f)
// En el panel, el cristal y la carátula cada curva resta su margen al radio exterior.
private val IslandRadius = 32.dp
private val DockInset = Gap
private val DockRadius = IslandRadius - DockInset
private val MiniRadius = 18.dp
private val ArtInset = 8.dp
private val IslandShape = RoundedCornerShape(IslandRadius)
private val PanelColor = Brush.verticalGradient(listOf(Color(0xC619191B), Color(0xBC101012)))
private val PanelRim = Brush.verticalGradient(listOf(Color.White.copy(.115f), Color.White.copy(.045f), Border))

private fun Modifier.island() = clip(IslandShape).background(PanelColor).border(1.dp, PanelRim, IslandShape)

/** Sube al salir el puntero de la ventana o al perder el foco: los hovers se reinician y no se quedan encendidos. */
internal val LocalHoverEpoch = compositionLocalOf { 0 }
/** Verdadero tras usar el teclado (Tab, flechas, Intro); falso al pulsar con el ratón. El anillo de foco solo se ve con teclado. */
internal val LocalKeyboardNav = compositionLocalOf { false }

private val BackdropVignette = Brush.radialGradient(listOf(Color(0x260E0E0E), Color(0x8C0E0E0E)), radius = 1400f)

/** Compensa el brillo 0,7 horneado en el fondo para el cristal del modo mini (0,7 × 1,48 ≈ 1,04). */
private val MiniBackdropBoostFilter: ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(floatArrayOf(1.48f, 0f, 0f, 0f, 0f, 0f, 1.48f, 0f, 0f, 0f, 0f, 0f, 1.48f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)),
)

private val MiniVeil = Brush.horizontalGradient(0f to Color.Transparent, .3f to Color.Black.copy(.26f), .7f to Color.Black.copy(.26f), 1f to Color.Transparent)
private val MiniFloor = Brush.verticalGradient(.45f to Color.Transparent, 1f to Color.Black.copy(.30f))

/** Biblioteca, contenido, ahora suena y dock en un mismo marco. La letra y las hojas se abren dentro de la ventana. */
@OptIn(ExperimentalComposeUiApi::class)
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
    val recentSongs by prefs.history.collectAsState(initial = emptyList())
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
    var lyricsScale by remember { mutableFloatStateOf(kv.getString("lyrics_scale")?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(.8f, 2f) ?: 1.2f) }
    fun changeLyricsScale(delta: Float) {
        lyricsScale = (lyricsScale + delta).coerceIn(.8f, 2f)
        kv.putString("lyrics_scale", lyricsScale.toString())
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
    var libWidth by remember { mutableStateOf((kv.getString("single_lib_w")?.toFloatOrNull() ?: 300f).coerceIn(240f, 420f).dp) }
    /** Mientras se arrastra un borde, los paneles y el dock siguen al puntero sin resorte. */
    var draggingPanel by remember { mutableStateOf(false) }
    var rightWidth by remember { mutableStateOf((kv.getString("single_right_w")?.toFloatOrNull() ?: 340f).coerceIn(280f, 480f).dp) }
    fun saveLibrary() {
        kv.putString("single_lib", if (libraryWide) "wide" else "narrow")
        kv.putString("single_lib_w", libWidth.value.toString())
    }
    fun saveRight() {
        kv.putString("single_right", rightOpen.toString())
        kv.putString("single_right_w", rightWidth.value.toString())
    }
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
        // Igual que el botón de la vista de lista: con el orden invertido se reproduce la lista invertida.
        val shown = if (list.id in flipped) list.copy(songs = list.songs.reversed()) else list
        player.playLocal(shown, null, (list.id == LIKED_ID) != (list.id in flipped))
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
    fun heard(): Heard? = now.id?.let { Heard(it, now.title, now.artist, now.artwork, now.artists.firstOrNull()?.second) }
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
    fun playPause() { if (mirrored != null) mobile("toggle") else player.toggle() }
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
        val shortcutCapture = rememberDesktopTypingShortcuts(window, DesktopTypingShortcuts(::playPause, ::typeToSearch))
        var nativeFrame by remember(window) { mutableStateOf(false) }
        val caption = remember(window) { SingleCaptionZones() }
        SideEffect {
            caption.suspended = sheetOpen
            // En el mini solo se cambia el ancho (Windows no ofrece los bordes de arriba y abajo).
            caption.fixedHeight = mini
            caption.onMiniDoubleClick = if (mini && !sheetOpen) ::expandMini else null
        }
        LaunchedEffect(shown, revealRequest) {
            if (shown) {
                if (customFrame) {
                    kotlinx.coroutines.withTimeoutOrNull(5000) {
                        while (!nativeFrame) {
                            if (window.isShowing) nativeFrame = enableSingleWindowFrame(window, caption)
                            if (!nativeFrame) delay(50)
                        }
                    }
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
            onDispose { }
        }
        LaunchedEffect(mini, nativeFrame) {
            window.minimumSize = if (mini) Dimension(SingleMiniMinWidth, SingleMiniHeight) else Dimension(SingleMinWidth, SingleMinHeight)
            if (nativeFrame) setSnappable(window, true)
        }
        LaunchedEffect(window, nativeFrame, shown, mini, state.size, state.position, state.placement, window.graphicsConfiguration) {
            if (!nativeFrame || !shown) return@LaunchedEffect
            val rounded = !isZoomed(window) && !isArranged(window) && state.placement == WindowPlacement.Floating
            // Los radios comparten centro con el panel interior cuando hay un margen completo.
            val radius = if (mini) MiniRadius else WindowRadius
            setSingleWindowRounded(window, if (rounded) (radius.value * SingleScale * windowScale(window)).roundToInt() else null)
        }
        fun maximized() = isZoomed(window) || state.placement == WindowPlacement.Maximized
        fun maximize() {
            if (!nativeFrame || !toggleSingleWindowMaximized(window)) {
                state.placement = if (state.placement == WindowPlacement.Maximized) WindowPlacement.Floating else WindowPlacement.Maximized
            }
        }
        val dockAnchor = remember { Point() }
        suspend fun hideMiniLayout() {
            miniFade.animateTo(1f, tween(95, easing = FastOutSlowInEasing))
            // Presenta el velo antes de que DWM cambie la superficie de la ventana.
            withFrameNanos { }
        }
        fun switchMiniLayout(target: Rectangle, restore: Rectangle?) {
            // Redimensionar la superficie de Skia en cada fotograma causa los saltos.
            window.bounds = target
            miniReturn = restore
        }
        suspend fun revealMiniLayout() {
            repeat(2) { withFrameNanos { } }
            miniFade.animateTo(0f, tween(145, easing = FastOutSlowInEasing))
        }
        LaunchedEffect(miniExpandRequest) {
            if (miniExpandRequest == 0 || miniTransition) return@LaunchedEffect
            val previous = miniReturn ?: return@LaunchedEffect
            miniTransition = true
            try {
                hideMiniLayout()
                val location = window.location
                val work = desktopArea(Point(location.x + window.width / 2, location.y + window.height / 2))
                val restored = Rectangle(previous.x + location.x - miniAnchor.x, previous.y + location.y - miniAnchor.y,
                    previous.width, previous.height)
                switchMiniLayout(restored.fitIn(work), restore = null)
                if (miniFromMaximized && !maximized()) {
                    maximize()
                    kotlinx.coroutines.withTimeoutOrNull(1200) { while (!maximized()) delay(25) }
                }
                miniFromMaximized = false
                revealMiniLayout()
            } finally { miniTransition = false }
        }
        // Si Windows coloca el mini (Snap o maximizar), deja de ser mini.
        LaunchedEffect(mini, miniTransition, state.size, state.position, state.placement) {
            if (!mini || miniTransition) return@LaunchedEffect
            delay(150)
            if (miniReturn != null && (maximized() || isArranged(window) || state.placement != WindowPlacement.Floating)) {
                miniReturn = null
                miniFromMaximized = false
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
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        kv.putLong("single_x", pos.x.value.toLong())
                        kv.putLong("single_y", pos.y.value.toLong())
                        kv.putLong("single_w", size.width.value.toLong())
                        kv.putLong("single_h", size.height.value.toLong())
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
                // Maximizada o ajustada: primero vuelve a su tamaño flotante y desde ahí se encoge.
                val wasMaximized = maximized()
                if (wasMaximized) {
                    maximize()
                    kotlinx.coroutines.withTimeoutOrNull(1200) { while (maximized()) delay(30) }
                    delay(60)
                }
                val bounds = window.bounds
                val floating = Rectangle(bounds)
                if (isArranged(window)) floating.setSize(maxOf(bounds.width, 1100), maxOf(bounds.height, 720))
                miniFromMaximized = wasMaximized
                window.minimumSize = Dimension(SingleMiniMinWidth, SingleMiniHeight)
                val width = minOf(SingleMiniWidth, bounds.width)
                val anchorX = dockAnchor.x.takeIf { it in 1..bounds.width } ?: bounds.width / 2
                val anchorY = dockAnchor.y.takeIf { it in 1..bounds.height } ?: bounds.height
                val target = Rectangle(bounds.x + anchorX - width / 2, bounds.y + anchorY - SingleMiniHeight,
                    width, SingleMiniHeight).fitIn(desktopArea(Point(bounds.x + anchorX, bounds.y + anchorY - 1)))
                miniAnchor.setLocation(target.location)
                switchMiniLayout(target, restore = floating)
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
            CompositionLocalProvider(LocalContentColor provides Color(0xFFEDEDED), LocalHoverEpoch provides hoverEpoch, LocalKeyboardNav provides keyboardNav,
                LocalDesktopShortcutCapture provides shortcutCapture, LocalButtonTips provides !mini,
                LocalDensity provides Density(baseDensity.density * SingleScale, baseDensity.fontScale)) {
                Box(Modifier.fillMaxSize().drawWithContent {
                    val fade = miniFade.value
                    if (fade < 1f) drawContent()
                    if (fade > 0f) drawRect(Color(0xFF060607).copy(alpha = fade))
                }.background(Color(0xFF060607))
                    .onPointerEvent(PointerEventType.Press) { keyboardNav = false; if (it.buttons.isBackPressed) goBack() }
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
                        if (drawing) Crossfade(backdrop, animationSpec = tween(560), label = "carátula", modifier = Modifier.graphicsLayer { alpha = backdropOpacity }) { image ->
                            if (image != null) Box(Modifier.fillMaxSize()) {
                                Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                Box(Modifier.matchParentSize().background(BackdropVignette))
                            }
                        }
                    }
                    // El tamaño cambia al maximizar y al restaurar: con él se vuelve a mirar cómo está la ventana.
                    val spacious = remember(window, nativeFrame, shown, mini, state.size, state.placement) { !mini && maximized() }
                    val gap = panelGap((state.size.width.value / SingleScale).dp, spacious)
                    val inset = if (mini) 0.dp else gap
                    BoxWithConstraints(Modifier.fillMaxSize().padding(inset).focusRequester(workspaceFocus).focusGroup()) {
                        val totalWidth = maxWidth
                        // El centro conserva su espacio. La biblioteca cede antes que el panel de reproducción.
                        val sideRoom = totalWidth - gap * 2 - CenterMin
                        val bothFit = sideRoom >= 520.dp
                        val rightShown = rightOpen && sideRoom >= RailNarrow + 280.dp
                        val libShown = libraryWide && sideRoom >= 240.dp + (if (rightShown) 280.dp else RailNarrow)
                        val rightEff = if (rightShown) minOf(rightWidth, sideRoom - (if (libShown) 240.dp else RailNarrow)) else RailNarrow
                        val libEff = if (libShown) minOf(libWidth, sideRoom - rightEff) else RailNarrow
                        // Al cambiar el tamaño de la ventana los paneles siguen al instante; el resorte es para plegar y desplegar.
                        val lastTotal = remember { object { var value = totalWidth } }
                        // Plegar o desplegar arrastrando conserva el resorte; el resto del arrastre sigue al puntero.
                        val lastShown = remember { object { var value = libShown to rightShown } }
                        val foldChanged = lastShown.value != (libShown to rightShown)
                        SideEffect { lastShown.value = libShown to rightShown }
                        val resizing = lastTotal.value != totalWidth
                        SideEffect { lastTotal.value = totalWidth }
                        val panelSpec: androidx.compose.animation.core.AnimationSpec<Dp> = if (resizing || draggingPanel && !foldChanged) androidx.compose.animation.core.snap() else spring(.85f, 420f)
                        // El rebote no debe estrechar las carátulas de la barra plegada.
                        val animatedLib = animateDpAsState(libEff, panelSpec, label = "biblioteca").value.coerceAtLeast(RailNarrow)
                        val animatedRight = animateDpAsState(rightEff, panelSpec, label = "ahoraSuena").value.coerceAtLeast(0.dp)
                        // El dock flota encima: dentro del panel central si cabe entero; si no, a lo ancho de la ventana.
                        // El dock va centrado sobre el panel central con su ancho. Si no cabe entero, ocupa solo
                        // el mínimo que necesita (sin esconder nada) y se sale por los lados lo justo.
                        val centerWidth = totalWidth - animatedLib - animatedRight - gap * 2
                        val regularDockWidth = maxOf(centerWidth - DockInset * 2, DockFitWidth).coerceAtMost(totalWidth)
                        val dockWidth = if (mini) totalWidth else regularDockWidth
                        val centerMiddle = animatedLib + gap + centerWidth / 2
                        val regularDockX = (centerMiddle - regularDockWidth / 2).coerceIn(0.dp, (totalWidth - regularDockWidth).coerceAtLeast(0.dp))
                        val dockX = if (mini) 0.dp else regularDockX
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
                            if (!mini) Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.width(116.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TopButton(Icons.Outlined.Settings, "Ajustes") { goSection(4) }
                                    AccountButton(session != null, session?.name.orEmpty(), session?.photo, accent) { goSection(5) }
                                    DesktopUpdateButton(accent, size = 32.dp)
                                }
                                SingleDragArea(Modifier.weight(1f).fillMaxHeight(), customFrame, nativeFrame, caption, 0, ::maximize)
                                val searchWidth = (totalWidth * .38f).coerceIn(220.dp, 520.dp) + 40.dp
                                Pill(Modifier.width(searchWidth)) {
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
                                                if (it.isFocused && menuState.query.isBlank()) recentsOpen = true
                                            }
                                            .onPreviewKeyEvent { e ->
                                                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                                                    menu.onQuery("")
                                                    recentsOpen = false
                                                    focusManager.clearFocus()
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
                                SingleDragArea(Modifier.weight(1f).fillMaxHeight(), customFrame, nativeFrame, caption, 1, ::maximize)
                                Box(Modifier.width(116.dp).offset(y = (-3).dp), contentAlignment = Alignment.CenterEnd) {
                                    if (customFrame) SingleWindowControls(accent, maximized(), null,
                                        minimize = { state.isMinimized = true }, maximize = ::maximize,
                                        close = { window.dispatchEvent(WindowEvent(window, WindowEvent.WINDOW_CLOSING)) })
                                }
                            }
                            // En el mini la vista central sigue compuesta (altura cero y sin foco): al volver está como se dejó.
                            CompositionLocalProvider(LocalWindowDrawing provides (drawing && !mini)) {
                            Row((if (mini) Modifier.height(0.dp) else Modifier.weight(1f)).fillMaxWidth().clipToBounds()
                                .focusProperties { onEnter = { if (mini) cancelFocusChange() } }.focusGroup()) {
                                SingleLibraryRail(animatedLib, accent, activeSection, activeLocal,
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
                                        if (libraryWide) libWidth = width.coerceIn(240.dp, minOf(420.dp, limit))
                                    }, end = { draggingPanel = false; saveLibrary() })
                                Box(Modifier.weight(1f).fillMaxHeight().island()) {
                                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (lyricsOpen) 0f else 1f }.focusProperties {
                                        onEnter = { if (lyricsOpen) cancelFocusChange() }
                                    }.focusGroup()) {
                                        CompositionLocalProvider(
                                            LocalFloatingDockInset provides FloatingScrollEnd,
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
                                                playerVisible = true, floatingPanel = false, onSource = ::openSource,
                                                remoteLink = devices.link, following = mirrored?.now, showVolume = false, embedded = true,
                                                embeddedGridWidth = totalWidth - libEff - rightEff - gap * 2,
                                                onEmbeddedSearch = ::openSearch,
                                                onEmbeddedLocation = { section, id -> activeSection = section; activeLocal = id },
                                                embeddedBack = backRequest, embeddedRecents = recentsOpen,
                                                onEmbeddedRecentsDismiss = { recentsOpen = false; recentRowsFocused = false },
                                                onEmbeddedRecentsFocus = { recentRowsFocused = it }, onQuit = quit, menus = libraryMenus)
                                        }
                                    }
                                    Reveal(lyricsOpen && drawing, Modifier.fillMaxSize(), enter = fadeIn(tween(260)) + slideInVertically(spring(.8f, 300f)) { it / 8 },
                                        exit = fadeOut(tween(180)) + slideOutVertically(tween(220)) { it / 10 }) {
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
                                                    lyricsStore, prefs, lyricsScale * 1.12f, bottomInset = DockHeight + 24.dp, about = now)
                                            }
                                            val tools by animateFloatAsState(if (sizeHovered) 1f else .35f, tween(160), label = "tamañoLetra")
                                            Row(Modifier.align(Alignment.TopEnd).padding(8.dp).hoverable(sizeHover).graphicsLayer { alpha = tools }) {
                                                TopButton(Icons.Rounded.Remove, "Reducir letra") { changeLyricsScale(-.1f) }
                                                TopButton(Icons.Rounded.Add, "Ampliar letra") { changeLyricsScale(.1f) }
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
                                            rightWidth = width.coerceIn(280.dp, minOf(480.dp, maxOf(280.dp, visible)))
                                        }
                                    }, end = { draggingPanel = false; saveRight() })
                                NowPlayingPanel(Modifier.width(animatedRight).fillMaxHeight(), animatedRight > 180.dp, accent,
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
                                                    RemoteActions(devices.link, queueInitiallyExpanded = true, showTransport = false,
                                                        onError = { message -> uiScope.launch { notices.showSnackbar(message) } })
                                                }
                                            }
                                        }
                                    } else QueuePane(queue, localNow.id, shuffle, loop, palette, { player.setShuffle(!shuffle, null, temporary = true) }, { player.cycleLoop(temporary = true) },
                                        player::move, player::remove, player::clearQueue, player::skipTo,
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
                            Dock(Modifier.align(Alignment.BottomStart).offset(x = dockX, y = -dockLift).width(dockWidth).height(DockHeight).zIndex(5f),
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
                        SnackbarHost(notices, Modifier.align(Alignment.BottomCenter).zIndex(12f).padding(bottom = DockHeight + 28.dp))
                    }
                    if (nativeFrame && !maximized()) {
                        SingleResizeEdges(mini) { edge -> beginSingleWindowResize(window, edge) }
                    }
                }
            }
        }
    }
}

/** Borde entre paneles: se arrastra para cambiar el ancho; por debajo de un mínimo el panel se pliega. */
@Composable
private fun PanelHandle(accent: Color, gap: Dp, label: String, start: () -> Dp, reversed: Boolean = false,
    drag: (Dp) -> Unit, end: () -> Unit) {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val line by animateFloatAsState(if (dragging) 1f else if (hovered) .55f else 0f, tween(140), label = "borde")
    val currentStart by rememberUpdatedState(start)
    val currentDrag by rememberUpdatedState(drag)
    val currentEnd by rememberUpdatedState(end)
    Box(Modifier.width(gap).fillMaxHeight().hoverable(source)
        .semantics { contentDescription = label }
        .pointerHoverIcon(PointerIcon(java.awt.Cursor(java.awt.Cursor.E_RESIZE_CURSOR)))
        .pointerInput(Unit) {
            var width = 0.dp
            detectHorizontalDragGestures(
                onDragStart = { dragging = true; width = currentStart() },
                onDragEnd = { dragging = false; currentEnd() },
                onDragCancel = { dragging = false; currentEnd() }) { change, dx ->
                change.consume()
                width += (if (reversed) -dx else dx).toDp()
                currentDrag(width)
            }
        }, contentAlignment = Alignment.Center) {
        Box(Modifier.width(2.dp).fillMaxHeight(.6f).clip(CircleShape).background(accent.copy(alpha = .75f * line)))
    }
}

@Composable
internal fun SingleLibraryRail(width: Dp, accent: Color, activeSection: Int, activeLocal: String?,
    likedList: LocalPlaylist, playlists: List<LocalPlaylist>, folders: Set<String>, recentLists: List<String>, djActive: Boolean,
    onSection: (Int) -> Unit, onList: (String) -> Unit, onPlay: (LocalPlaylist) -> Unit,
    onPlayFolder: (String, List<LocalPlaylist>) -> Unit,
    playback: (String) -> CollectionPlayback, onToggle: () -> Unit,
    pinned: Set<String> = emptySet(), menu: (Shelved) -> List<ContextMenuItem> = { emptyList() }) {
    // Las fijadas, arriba y quietas. Después, las listas abiertas o reproducidas hace poco; el resto, en su orden. Las
    // listas de una carpeta van dentro de ella, y la carpeta ocupa el sitio de la más reciente; las vacías, al final.
    val (top, rest) = remember(playlists, folders, recentLists, pinned) { railOrder(playlists, folders, recentLists, pinned) }
    val labelWidth = 180.dp
    val wide = width > labelWidth
    // Fijar o usar una lista la desliza a su sitio. Al plegar o desplegar no: las filas ya se mueven con el panel.
    var settledWide by remember { mutableStateOf(wide) }
    LaunchedEffect(wide) { delay(700); settledWide = wide }
    val glide: androidx.compose.animation.core.FiniteAnimationSpec<IntOffset>? = if (settledWide == wide) spring(.78f, 380f) else null
    Column(Modifier.width(width).fillMaxHeight().island()) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(start = if (wide) 14.dp else 0.dp, end = if (wide) 12.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (wide) Arrangement.spacedBy(2.dp) else Arrangement.Center) {
            if (wide) {
                val titleSource = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
                val titleHover by titleSource.collectIsHoveredAsState()
                Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .pointerHoverIcon(PointerIcon.Hand).clickable(titleSource, null, onClickLabel = "Ir a Tu música") { onSection(0) }.subtleHoverScale(titleSource)
                    .padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Tu biblioteca", style = OtoType.rowTitle.copy(fontSize = 16.sp),
                        color = if (titleHover || activeSection == 0 && activeLocal == null) Color.White else Color.White.copy(.82f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TopButton(Icons.Rounded.Download, "Descargas", tint = if (activeSection == 3) accent else null) { onSection(3) }
                TopButton(Icons.Rounded.FirstPage, "Plegar la biblioteca", onClick = onToggle)
            } else TopButton(Icons.Rounded.LastPage, "Desplegar la biblioteca", onClick = onToggle)
        }
        val railPadding = 8.dp + 6.dp * ((width - RailNarrow) / (labelWidth - RailNarrow)).coerceIn(0f, 1f)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = railPadding, end = 8.dp, bottom = 12.dp + FloatingScrollEnd),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item(key = "entrada:tu-musica") {
                // Conserva el primer elemento de la lista y anima su altura al plegar.
                androidx.compose.animation.AnimatedVisibility(
                    visible = !wide,
                    enter = fadeIn(tween(140)) + androidx.compose.animation.expandVertically(spring(.85f, 420f), expandFrom = Alignment.Top),
                    exit = fadeOut(tween(100)) + androidx.compose.animation.shrinkVertically(spring(.85f, 420f), shrinkTowards = Alignment.Top),
                ) {
                    LibraryRow(false, null, MobileIcons.libraryMusic, "Tu música", "", activeSection == 0 && activeLocal == null, accent, null) { onSection(0) }
                }
            }
            item(key = "entrada:dj") {
                LibraryRow(wide, null, Icons.Rounded.GraphicEq, "DJ", if (djActive) "Pinchando" else "Modos y géneros", activeSection == 6, accent, null,
                    dj = true) { onSection(6) }
            }
            item(key = "entrada:me-gusta") {
                val likedPlayback = playback(LIKED_ID)
                SongContextMenu({ menu(Shelved(null, listOf(likedList), special = LIKED_ID)) }, color = ::listMenuColor) { LibraryRow(wide, null, Icons.Rounded.Favorite, "Me gusta", "Lista · ${songCount(likedList.songs.size)}", activeLocal == LIKED_ID, accent,
                    if (likedList.songs.isNotEmpty() || likedPlayback != CollectionPlayback.Start) ({ onPlay(likedList) }) else null,
                    mosaic = likedList, playback = likedPlayback) { onList(LIKED_ID) } }
            }
            val shelf: @Composable androidx.compose.foundation.lazy.LazyItemScope.(Shelved, Boolean) -> Unit = { entry, fixed ->
                SongContextMenu({ menu(entry) }, Modifier.animateItem(placementSpec = glide), color = ::listMenuColor) {
                val folder = entry.folder
                if (folder != null) {
                    val id = FOLDER_PREFIX + folder
                    val folderPlayback = playback(id)
                    LibraryRow(wide, null, MobileIcons.folder, folder, folderCount(entry.lists.size), activeLocal == id, accent,
                        if (entry.lists.any { it.songs.isNotEmpty() } || folderPlayback != CollectionPlayback.Start) ({ onPlayFolder(folder, entry.lists) }) else null,
                        folderLists = entry.lists, playback = folderPlayback, pinned = fixed) { onList(id) }
                } else {
                    val l = entry.lists.first()
                    val listPlayback = playback(l.id)
                    LibraryRow(wide, null, MobileIcons.libraryMusic, l.name, "Lista · ${songCount(l.songs.size)}", activeLocal == l.id, accent,
                        if (l.songs.isNotEmpty() || listPlayback != CollectionPlayback.Start) ({ onPlay(l) }) else null,
                        mosaic = l.takeIf { it.songs.isNotEmpty() }, playback = listPlayback, pinned = fixed) { onList(l.id) }
                }
                }
            }
            items(top, key = { it.key }) { shelf(it, true) }
            if (top.isNotEmpty() && rest.isNotEmpty()) item(key = "entrada:fin-de-fijadas") {
                Box(Modifier.animateItem(placementSpec = glide).fillMaxWidth().padding(horizontal = if (wide) 8.dp else 14.dp, vertical = 5.dp)
                    .height(1.dp).background(Color.White.copy(.08f)))
            }
            items(rest, key = { it.key }) { shelf(it, false) }
        }
    }
}

@Composable
internal fun NowPlayingPanel(modifier: Modifier, wide: Boolean, accent: Color, now: io.github.iaguito22.oto.playback.NowPlaying,
    context: String?, pulsing: Boolean, coverBeat: Boolean, beat: () -> Float,
    quality: String?, mixState: MixPrepUiState, remoteWhere: String?,
    onSource: (() -> Unit)?, onTrack: () -> Unit, onArtist: (String, String?) -> Unit,
    onToggle: () -> Unit, saved: Boolean, onSave: () -> Unit, djQueue: Boolean, coverMenu: () -> List<ContextMenuItem> = { emptyList() },
    queue: @Composable (LazyListState, @Composable () -> Unit) -> Unit) {
    BoxWithConstraints(modifier.island()) {
        if (!wide) {
            // Mismo eje que la cabecera de «Tu biblioteca» (centro a 32 dp del borde).
            Box(Modifier.fillMaxWidth().padding(top = 14.dp), contentAlignment = Alignment.TopCenter) {
                TopButton(Icons.Rounded.FirstPage, "Desplegar Ahora suena", onClick = onToggle)
            }
            return@BoxWithConstraints
        }
        val listState = rememberLazyListState()
        val scope = rememberCoroutineScope()
        val scrolled by remember { derivedStateOf { listState.canScrollBackward } }
        val coverSize = minOf(maxWidth - 36.dp, (maxHeight - 188.dp).coerceAtLeast(92.dp)).coerceAtLeast(0.dp)
        val showDetails = maxHeight >= 333.dp
        queue(listState) {
            val pulse = rememberCoverPulse(pulsing, coverBeat, beat)
            Column(Modifier.fillMaxWidth()) {
                // 8 + 48/2 = 32 dp: queda a la altura de «Tu biblioteca» y de la página central.
                Row(Modifier.fillMaxWidth().padding(top = 8.dp).height(48.dp).padding(start = 12.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // En espejo con «Tu biblioteca»: mismo botón, en el borde que da al centro.
                    TopButton(Icons.Rounded.LastPage, "Plegar Ahora suena", onClick = onToggle)
                    val from = context?.takeIf { it.isNotBlank() && now.id != null }
                    Column(Modifier.weight(1f)) {
                        if (from != null) Text("Sonando desde", style = OtoType.rowSub.copy(fontSize = 11.5.sp, lineHeight = 14.sp), color = Color.White.copy(.6f), maxLines = 1)
                        Text(from ?: "Ahora suena", style = OtoType.rowTitle.copy(fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.trackLink(onSource.takeIf { from != null }, "Abrir de dónde suena"))
                    }
                }
                if (now.id != null) {
                    SongContextMenu(coverMenu, Modifier.fillMaxWidth()) { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(coverSize).graphicsLayer {
                            val scale = 1f + .012f * pulse.value
                            scaleX = scale; scaleY = scale
                        }.clip(RoundedCornerShape(19.dp)).background(Color.White.copy(.05f)).border(1.dp, PanelRim, RoundedCornerShape(19.dp)).trackLink(onTrack)) {
                            LibraryArt(now.artwork, Modifier.fillMaxSize(), rounded = false)
                        }
                    } }
                    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(now.title, style = OtoType.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TrackArtists(now, Color.White.copy(.7f), onArtist)
                        }
                        Box {
                            var options by remember { mutableStateOf<List<ContextMenuItem>?>(null) }
                            PanelIconButton(Icons.Rounded.MoreHoriz, "Opciones de la canción") { options = coverMenu().takeIf { it.isNotEmpty() } }
                            val shown = options
                            if (shown != null) LibraryDropdownMenu(true, { options = null }, modifier = Modifier.width(236.dp)) {
                                shown.forEach { item ->
                                    DropdownMenuItem(text = { Text(item.label, style = OtoType.rowSub, color = songMenuColor(item.label)) },
                                        onClick = { options = null; item.onClick() })
                                }
                            }
                        }
                        PanelIconButton(if (saved) Icons.Rounded.Check else Icons.Rounded.Add,
                            if (saved) "Guardada · cambiar dónde (Ctrl+B)" else "Guardar (Ctrl+B)", fill = accent.takeIf { saved }, onClick = onSave)
                    }
                    // Solo informa, así que va sin fondo: dónde suena, la mezcla en curso y la calidad del audio.
                    val showQuality = showDetails && quality != null
                    if (remoteWhere != null || mixState is MixPrepUiState.Mixing || showQuality) Row(Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (remoteWhere != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.Devices, null, Modifier.size(14.dp), tint = accent)
                            Text(remoteWhere, style = OtoType.rowSub.copy(fontSize = 12.sp), color = accent, maxLines = 1)
                        }
                        if (mixState is MixPrepUiState.Mixing) MixPrepPanelStatus(mixState, accent)
                        if (showQuality) Text(quality.orEmpty(), style = OtoType.rowSub.copy(fontSize = 12.sp), color = Color.White.copy(.55f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // En una lista, lo que se prepara va en la tarjeta de la siguiente. El DJ lo enseña aquí.
                    if (djQueue && mixState is MixPrepUiState.Preparing) {
                        MixPrepPanelStatus(mixState, accent, Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp))
                    }
                    Spacer(Modifier.height(14.dp))
                }
            }
        }
        Reveal(scrolled, Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = FloatingScrollEnd + 8.dp),
            enter = fadeIn(tween(160)) + slideInVertically(spring(.8f, 420f)) { it / 2 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(180)) { it / 2 }) {
            Box(Modifier.clip(CircleShape).background(Color(0xF2262629)).border(1.dp, Border, CircleShape)) {
                TopButton(Icons.Rounded.ArrowUpward, "Volver arriba") {
                    scope.launch { listState.animateScrollToItem(0) }
                }
            }
        }
    }
}

@Composable
private fun SaveButton(saved: Boolean, accent: Color, onClick: () -> Unit) =
    DockButton(if (saved) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline,
        if (saved) "Guardada · cambiar dónde (Ctrl+B)" else "Guardar (Ctrl+B)", if (saved) accent else Color.White.copy(.7f), onClick = onClick)

@Composable
private fun Pill(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.height(44.dp).clip(CircleShape).background(Color.Black.copy(.35f)).border(1.dp, Color.White.copy(.05f), CircleShape).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
private fun TopButton(icon: ImageVector, label: String, enabled: Boolean = true, tint: Color? = null, onClick: () -> Unit) =
    DockButton(icon, label, tint ?: Color.White.copy(if (enabled) .78f else .32f), enabled = enabled, onClick = onClick)

@Composable
private fun LibraryRow(wide: Boolean, artwork: String?, fallback: ImageVector, title: String, subtitle: String, active: Boolean, accent: Color,
    onPlay: (() -> Unit)?, dj: Boolean = false, mosaic: LocalPlaylist? = null, folderLists: List<LocalPlaylist>? = null,
    playback: CollectionPlayback = CollectionPlayback.Start, pinned: Boolean = false, onClick: () -> Unit) {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val keyboard = LocalKeyboardNav.current
    val bg by animateColorAsState(if (active) accent.copy(if (hovered) .19f else .135f) else if (focused && keyboard) accent.copy(.105f) else if (hovered) Color.White.copy(.055f) else Color.Transparent, tween(150))
    val label = Modifier.semantics {
        if (!wide) contentDescription = title
        if (onPlay != null) customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction(playback.label(title)) { onPlay(); true })
    }.then(if (onPlay == null) Modifier else Modifier.onPreviewKeyEvent { e ->
        // Con la fila enfocada, P o Mayús+Intro reproduce la lista.
        if (e.type == KeyEventType.KeyDown && (e.key == Key.P || e.key == Key.Enter && e.isShiftPressed)) { onPlay(); true } else false
    })
    Row(Modifier.fillMaxWidth().then(label).clip(RoundedCornerShape(14.dp)).background(bg).hoverable(source)
        .pointerHoverIcon(PointerIcon.Hand).clickable(source, null, onClick = onClick).subtleHoverScale(source, 1.012f)
        .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(.07f)), contentAlignment = Alignment.Center) {
            if (dj) DjCover(accent, Modifier.fillMaxSize())
            else if (folderLists != null) FolderArt(folderLists, Modifier.fillMaxSize())
            else if (mosaic != null) PlaylistMosaic(mosaic, accent, Modifier.fillMaxSize(), radius = 0.dp)
            else if (artwork != null) LibraryArt(artwork, Modifier.fillMaxSize(), rounded = false)
            else Icon(fallback, null, Modifier.size(22.dp), tint = if (active) accent else Color.White.copy(.7f))
            val controlsVisible = hovered || focused && keyboard || playback == CollectionPlayback.Pause
            val play by animateFloatAsState(if (controlsVisible && onPlay != null) 1f else 0f, tween(140), label = "reproducirLista")
            if (onPlay != null && play > 0f) Box(Modifier.matchParentSize().graphicsLayer { alpha = play }.background(Color.Black.copy(.45f))
                .focusProperties { canFocus = false }
                .pointerHoverIcon(PointerIcon.Hand).clickable(null, null, enabled = controlsVisible, onClickLabel = playback.label(title), role = androidx.compose.ui.semantics.Role.Button, onClick = onPlay),
                contentAlignment = Alignment.Center) {
                CollectionPlayIcon(playback == CollectionPlayback.Pause, 28.dp, hovered = hovered || focused && keyboard)
            }
            if (!wide) ButtonTip(title, hovered, beside = true)
        }
        if (wide) Column(Modifier.weight(1f)) {
            Text(title, style = OtoType.rowTitle, color = if (active) accent else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, style = OtoType.rowSub, color = Color.White.copy(.55f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (wide && pinned) Icon(Icons.Rounded.PushPin, "Fijada arriba", Modifier.padding(end = 6.dp).size(13.dp).graphicsLayer { rotationZ = 35f }, tint = Color.White.copy(.38f))
    }
}

/** Radio exterior de la ventana grande: comparte centro con los paneles interiores. */
private val WindowRadius = IslandRadius + Gap
/** Grosor del agarre en la curva. Menor que [Gap]: no llega a los paneles, así que no les quita clics. */
private val CornerBand = 9.dp

/**
 * Agarre de una esquina: solo la franja que sigue la curva. La esquina está recortada a [WindowRadius], así que un
 * cuadrado pequeño en el vértice queda entero fuera de la ventana. El recorte también limita dónde responde al ratón.
 */
private fun cornerShape(right: Boolean, bottom: Boolean, band: Dp) = GenericShape { size, _ ->
    val r = size.width
    val inner = r - band.value * size.width / WindowRadius.value
    val cx = if (right) 0f else r
    val cy = if (bottom) 0f else r
    fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
    // El cuadrado menos el cuarto de círculo interior. El arco va de una arista a la otra pasando por la curva.
    val start = when { !right && !bottom -> 180f; right && !bottom -> 270f; right -> 0f; else -> 90f }
    addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
    moveTo(cx, cy)
    arcTo(androidx.compose.ui.geometry.Rect(cx - inner, cy - inner, cx + inner, cy + inner), start, 90f, forceMoveTo = false)
    close()
}

/** Borde exterior de respaldo cuando Compose recibe la pulsación antes que el marco nativo. */
@Composable
internal fun BoxScope.SingleResizeEdges(mini: Boolean, onResize: (Int) -> Unit) {
    val edge = 5.dp
    val corner = if (mini) 0.dp else WindowRadius
    ResizeGrip(Modifier.align(Alignment.CenterStart).padding(vertical = corner).fillMaxHeight().width(edge),
        1, java.awt.Cursor.W_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.CenterEnd).padding(vertical = corner).fillMaxHeight().width(edge),
        2, java.awt.Cursor.E_RESIZE_CURSOR, onResize)
    if (mini) return
    ResizeGrip(Modifier.align(Alignment.TopCenter).padding(horizontal = corner).fillMaxWidth().height(edge),
        3, java.awt.Cursor.N_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.BottomCenter).padding(horizontal = corner).fillMaxWidth().height(edge),
        6, java.awt.Cursor.S_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.TopStart).size(corner).clip(TopStartGrip), 4, java.awt.Cursor.NW_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.TopEnd).size(corner).clip(TopEndGrip), 5, java.awt.Cursor.NE_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.BottomStart).size(corner).clip(BottomStartGrip), 7, java.awt.Cursor.SW_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.BottomEnd).size(corner).clip(BottomEndGrip), 8, java.awt.Cursor.SE_RESIZE_CURSOR, onResize)
}

private val TopStartGrip = cornerShape(right = false, bottom = false, CornerBand)
private val TopEndGrip = cornerShape(right = true, bottom = false, CornerBand)
private val BottomStartGrip = cornerShape(right = false, bottom = true, CornerBand)
private val BottomEndGrip = cornerShape(right = true, bottom = true, CornerBand)

@Composable
private fun ResizeGrip(modifier: Modifier, edge: Int, cursor: Int, onResize: (Int) -> Unit) {
    val resize by rememberUpdatedState(onResize)
    Box(modifier.zIndex(10f)
        .pointerHoverIcon(PointerIcon(java.awt.Cursor.getPredefinedCursor(cursor)))
        .pointerInput(edge) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                resize(edge)
            }
        })
}

internal fun Modifier.subtleHoverScale(source: MutableInteractionSource, amount: Float = 1.035f): Modifier = composed {
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .98f else if (hovered) amount else 1f, tween(130), label = "hoverScale")
    graphicsLayer { scaleX = scale; scaleY = scale }
}

internal fun Modifier.trackLink(action: (() -> Unit)?, label: String? = null): Modifier =
    if (action == null) this else composed {
        val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
        pointerHoverIcon(PointerIcon.Hand)
            .clickable(source, null, onClickLabel = label, onClick = action)
            .subtleHoverScale(source)
    }

internal enum class MiniCoverAction { Toggle, Previous, Next, None }

internal fun miniCoverAction(displacement: Offset, moved: Boolean, threshold: Float): MiniCoverAction {
    if (!moved) return MiniCoverAction.Toggle
    if (kotlin.math.abs(displacement.x) < threshold || kotlin.math.abs(displacement.x) <= kotlin.math.abs(displacement.y)) {
        return MiniCoverAction.None
    }
    return if (displacement.x > 0f) MiniCoverAction.Previous else MiniCoverAction.Next
}

@Composable
private fun MiniArtwork(url: String?, size: Dp, onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit) {
    val toggle by rememberUpdatedState(onToggle)
    val previous by rememberUpdatedState(onPrev)
    val next by rememberUpdatedState(onNext)
    val interaction = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    val settling = remember { Animatable(0f) }
    var settleJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    val hovered by interaction.collectIsHoveredAsState()
    val keyPressed by interaction.collectIsPressedAsState()
    var pointerPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        when {
            dragging -> .97f
            pointerPressed || keyPressed -> .91f
            hovered -> 1.035f
            else -> 1f
        }, spring(.8f, 550f), label = "miniArtworkScale",
    )
    fun settle() {
        settleJob?.cancel()
        settleJob = scope.launch {
            settling.snapTo(offsetX)
            dragging = false
            settling.animateTo(0f, spring(.72f, 480f))
        }
    }
    Box(Modifier.size(size).pointerHoverIcon(PointerIcon.Hand).clip(RoundedCornerShape(MiniRadius - (DockHeight - size) / 2)).background(Color.White.copy(.07f))
        .pointerInput(Unit) {
            // Una sola secuencia decide entre clic y gesto. El clic accesible y de teclado sigue en clickable.
            awaitEachGesture {
                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                down.consume()
                settleJob?.cancel()
                val startOffset = if (dragging) offsetX else settling.value
                offsetX = startOffset
                dragging = false
                pointerPressed = true
                val tapSlop = viewConfiguration.touchSlop.coerceAtMost(7.dp.toPx())
                val limit = this.size.width * .58f
                var moved = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                        val displacement = change.position - down.position
                        moved = moved || displacement.getDistance() > tapSlop
                        change.consume()
                        if (!change.pressed) {
                            when (miniCoverAction(displacement, moved, maxOf(16.dp.toPx(), this.size.width * .25f))) {
                                MiniCoverAction.Toggle -> toggle()
                                MiniCoverAction.Previous -> previous()
                                MiniCoverAction.Next -> next()
                                MiniCoverAction.None -> Unit
                            }
                            break
                        }
                        if (moved) {
                            pointerPressed = false
                            dragging = kotlin.math.abs(displacement.x) > kotlin.math.abs(displacement.y)
                            offsetX = if (dragging) (startOffset + displacement.x * .9f).coerceIn(-limit, limit) else 0f
                        }
                    }
                } finally {
                    pointerPressed = false
                    if (moved || startOffset != 0f) settle()
                }
            }
        }.clickable(interaction, null, onClickLabel = "Reproducir o pausar", role = androidx.compose.ui.semantics.Role.Button, onClick = onToggle)
        .semantics {
            customActions = listOf(
                androidx.compose.ui.semantics.CustomAccessibilityAction("Anterior") { previous(); true },
                androidx.compose.ui.semantics.CustomAccessibilityAction("Siguiente") { next(); true },
            )
        }, contentAlignment = Alignment.Center) {
        Crossfade(url, animationSpec = tween(150), label = "miniArtwork",
            modifier = Modifier.fillMaxSize().graphicsLayer {
                translationX = if (dragging) offsetX else settling.value
                rotationZ = translationX / this.size.width.coerceAtLeast(1f) * 13f
                scaleX = scale
                scaleY = scale
            }) { artwork ->
            LibraryArt(artwork, Modifier.fillMaxSize(), rounded = false)
        }
    }
}

/** Botón sin fondo, como los de Spotify: se ilumina al pasar el puntero. */
@Composable
private fun DockButton(icon: ImageVector, label: String, tint: Color, size: Dp = 36.dp, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (pressed) .9f else if (hovered) 1.06f else 1f, spring(.55f, 700f))
    val keyboard = LocalKeyboardNav.current
    val ink by animateColorAsState(if ((hovered || focused && keyboard) && enabled && tint.alpha < 1f) tint.copy(alpha = 1f) else tint, tween(120))
    val wash by animateFloatAsState(if (enabled && (hovered || focused && keyboard)) .095f else 0f, tween(145), label = "dockHover")
    Box(Modifier.size(size).clip(CircleShape).background(ink.copy(alpha = wash))
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
        .clickable(source, null, enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = ink, modifier = Modifier.size(size * .56f).graphicsLayer { scaleX = scale; scaleY = scale })
        ButtonTip(label, hovered, pressed)
    }
}

/** Botón de modo (aleatorio, repetir, letra): encendido lleva el acento y un punto debajo. */
@Composable
private fun ToggleDockButton(icon: ImageVector, label: String, on: Boolean, accent: Color, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.BottomCenter) {
        DockButton(icon, label, if (on) accent else Color.White.copy(.68f), onClick = onClick)
        val dot by animateFloatAsState(if (on) 1f else 0f, tween(160), label = "punto")
        Box(Modifier.padding(bottom = 1.dp).size(4.dp).graphicsLayer { alpha = dot; scaleX = dot; scaleY = dot }.clip(CircleShape).background(accent))
    }
}

/**
 * Dock flotante de cristal: muestrea lo que tiene detrás (desenfocado) y deja los controles centrados en él.
 * Con la ventana normal no se esconde nada; en el mini se van quitando cosas según el ancho.
 */
private val DockBackdropColorFilter: ColorFilter = run {
    val saturation = ColorMatrix().apply { setToSaturation(1.9f) }
    val light = ColorMatrix(floatArrayOf(1.04f, 0f, 0f, 0f, 0f, 0f, 1.04f, 0f, 0f, 0f, 0f, 0f, 1.04f, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
    saturation.timesAssign(light)
    ColorFilter.colorMatrix(saturation)
}

@Composable
internal fun Dock(modifier: Modifier, mini: Boolean, customFrame: Boolean, dockBlurLayer: GraphicsLayer, backdropImage: ImageBitmap?, backdropOpacity: Float,
    now: io.github.iaguito22.oto.playback.NowPlaying, position: StateFlow<Long>, drawing: Boolean,
    accent: Color, saved: Boolean, shuffle: Boolean, loopMode: LoopMode, lyricsOpen: Boolean,
    nextMix: DesktopPlayerConnection.NextMix?,
    onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit, onSwipePrev: () -> Unit, onSeek: (Long) -> Unit,
    onShuffle: () -> Unit, onLoop: () -> Unit, onLyrics: () -> Unit, onSave: () -> Unit,
    volume: Float, onVolume: (Float) -> Unit, onMute: () -> Unit, onMini: () -> Unit,
    onMinimize: () -> Unit, onClose: () -> Unit, onDragWindow: () -> Unit,
    onCover: (() -> Unit)?, onArtist: (String, String?) -> Unit,
    pinned: Boolean, onPin: () -> Unit, coverMenu: () -> List<ContextMenuItem> = { emptyList() },
    showRemaining: Boolean = false, onRemaining: () -> Unit = {}) {
    val dim = Color.White.copy(.68f)
    val shape = RoundedCornerShape(if (mini) MiniRadius else DockRadius)
    val glass = androidx.compose.ui.graphics.lerp(Color(0xFF1A1A1A), accent, .42f)
    val rim = androidx.compose.ui.graphics.lerp(Color.White, accent, .48f)
    val hover = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val currentDrag by rememberUpdatedState(onDragWindow)
    val currentMini by rememberUpdatedState(onMini)
    var dockFocused by remember { mutableStateOf(false) }
    // Fijado encima se nota sin pasar el ratón: el borde de arriba toma el color de la carátula (abajo está la barra de tiempo).
    val pinGlow by animateFloatAsState(if (mini && pinned) 1f else 0f, tween(260), label = "miniFijado")
    BoxWithConstraints(modifier
        .hoverable(hover).onFocusChanged { dockFocused = it.hasFocus }
        .shadow(if (mini) 0.dp else 18.dp, shape, clip = false, ambientColor = Color.Black.copy(.4f), spotColor = Color.Black.copy(.4f)).clip(shape)
        .border(1.dp, Brush.linearGradient(listOf(rim.copy(.28f), rim.copy(.075f), rim.copy(.17f))), shape)
        .then(if (mini) Modifier.border(1.5.dp, Brush.verticalGradient(0f to accent.copy(alpha = .95f * pinGlow), .8f to accent.copy(alpha = 0f)), shape) else Modifier)) {
        // Cristal: reutiliza la franja 0,25× ya desenfocada (0 FBOs extra al avanzar el progreso).
        Canvas(Modifier.fillMaxSize()) {
            if (mini) {
                drawRect(Color(0xFF060607))
                if (backdropImage != null && drawing) {
                    // El color queda en los extremos; bajo los botones, un velo para que se lean con cualquier carátula.
                    val scaleCrop = maxOf(size.width / backdropImage.width, size.height / backdropImage.height)
                    val drawW = (backdropImage.width * scaleCrop).roundToInt().coerceAtLeast(1)
                    val drawH = (backdropImage.height * scaleCrop).roundToInt().coerceAtLeast(1)
                    val ox = ((size.width - drawW) * 0.5f).roundToInt()
                    val oy = ((size.height - drawH) * 0.5f).roundToInt()
                    drawImage(
                        backdropImage,
                        dstOffset = androidx.compose.ui.unit.IntOffset(ox, oy),
                        dstSize = androidx.compose.ui.unit.IntSize(drawW, drawH),
                        alpha = backdropOpacity,
                        colorFilter = MiniBackdropBoostFilter,
                    )
                    drawRect(MiniVeil)
                    drawRect(MiniFloor)
                }
            } else {
                scale(4f, 4f, Offset.Zero) { drawLayer(dockBlurLayer) }
            }
        }
        Box(Modifier.matchParentSize().background(Color(0x79111113))
            .background(Brush.linearGradient(0f to glass.copy(.28f), .4f to glass.copy(.08f), 1f to glass.copy(.20f))))
        Box(Modifier.matchParentSize().drawWithCache {
            // Brillo interior del acento y filos: luz arriba (30 %) y rebote abajo (9 %).
            val glow = 17.dp.toPx()
            val topB = Brush.verticalGradient(listOf(accent.copy(.125f), Color.Transparent), endY = glow)
            val botB = Brush.verticalGradient(listOf(Color.Transparent, accent.copy(.12f)), startY = size.height - glow)
            val leftB = Brush.horizontalGradient(listOf(accent.copy(.12f), Color.Transparent), endX = glow)
            val rightB = Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(.12f)), startX = size.width - glow)
            val topLine = rim.copy(.30f)
            val botLine = rim.copy(.055f)
            val oneDp = 1.dp.toPx()
            onDrawBehind {
                drawRect(topB)
                drawRect(botB)
                drawRect(leftB)
                drawRect(rightB)
                drawRect(topLine, size = androidx.compose.ui.geometry.Size(size.width, oneDp))
                drawRect(botLine, topLeft = Offset(0f, size.height - oneDp), size = androidx.compose.ui.geometry.Size(size.width, oneDp))
            }
        })
        // Solo el cristal libre arrastra la ventana. La carátula y los controles conservan sus gestos.
        if (mini) Box(Modifier.matchParentSize()
            .pointerInput(Unit) { detectDragGestures(onDragStart = { currentDrag() }) { change, _ -> change.consume() } }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { currentMini() }) })
        val w = maxWidth - 16.dp - if (mini) 24.dp else 0.dp
        // El centro solo pide lo que ocupan sus botones: el resto es para el título y, al otro lado, el volumen.
        val side = (if (mini) maxOf(w * .3f, 76.dp).coerceAtMost((w - 150.dp) / 2) else dockSide(w)).coerceAtLeast(0.dp)
        val center = w - side * 2
        val showVolumeSlider = !mini || w >= 600.dp
        val showModes = !mini || center >= 228.dp
        val showLyrics = !mini || w >= 430.dp
        val showTimes = !mini || w >= 420.dp
        val showText = !mini || side >= 170.dp
        val loopIcon = if (loopMode == LoopMode.One) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat
        val width = maxWidth
        if (mini) {
            val coverOnly = width < 148.dp
            val transport = width >= 286.dp
            val fit = miniVolumeFit(width, DesktopPreferences.showVolumePercentage)
            val showMiniModes = width >= MiniModesWidth
            val showMiniText = width >= 396.dp
            val playCenter = maxOf(width / 2, 96.dp).coerceAtMost((width - 52.dp).coerceAtLeast(0.dp))
            val groupWidth = if (showMiniModes) 218.dp else if (transport) 138.dp else 50.dp
            Row(Modifier.align(Alignment.TopStart).padding(start = if (coverOnly) (DockHeight - 50.dp) / 2 else ArtInset, top = ArtInset).height(DockHeight - ArtInset * 2)
                .width((playCenter - groupWidth / 2 - 15.dp).coerceAtLeast(60.dp)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                // En el mini el menú sale en ventana propia: la del mini es demasiado baja para un desplegable.
                SongContextMenu(coverMenu, floating = true) { MiniArtwork(now.artwork, if (coverOnly) 50.dp else 60.dp, onToggle, onSwipePrev, onNext) }
                if (showMiniText) Column(Modifier.weight(1f)) {
                    // Si no cabe, al pasar el ratón el título se desliza entero.
                    Text(now.title.ifBlank { "Oto" }, if (hovered) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 500) else Modifier,
                        style = OtoType.rowTitle, maxLines = 1, softWrap = false, overflow = if (hovered) TextOverflow.Clip else TextOverflow.Ellipsis)
                    val miniMix = remember(nextMix) { MixPrepStateMachine.resolve(nextMix, mixing = false) }
                    when {
                        now.buffering -> Text("Preparando…", style = OtoType.rowSub, color = dim)
                        miniMix is MixPrepUiState.Preparing -> CompositionLocalProvider(LocalWindowDrawing provides drawing) {
                            // Las frases largas no caben: aquí, lo justo para no cortarse.
                            val room = playCenter - groupWidth / 2 - 92.dp
                            MixPrepCompactStrip(miniMix, accent, compact = true, bar = false,
                                shortPhrase = if (room >= 112.dp) "Preparando" else if (room >= 84.dp) "Mezcla" else "")
                        }
                        else -> TrackArtists(now, dim, onArtist)
                    }
                }
            }
            if (!coverOnly) Row(Modifier.align(Alignment.TopStart).offset(x = playCenter - groupWidth / 2, y = 8.dp)
                .width(groupWidth).height(60.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
                if (showMiniModes) ToggleDockButton(Icons.Rounded.Shuffle, "Aleatorio", shuffle, accent, onShuffle)
                if (transport) DockButton(Icons.Rounded.SkipPrevious, "Anterior", Color.White.copy(.9f), size = 40.dp, onClick = onPrev)
                DockPlay(now.playing, accent, onToggle)
                if (transport) DockButton(Icons.Rounded.SkipNext, "Siguiente", Color.White.copy(.9f), size = 40.dp, onClick = onNext)
                if (showMiniModes) ToggleDockButton(loopIcon, "Repetir", loopMode != LoopMode.Off, accent, onLoop)
            }
            if (transport) Row(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = miniStrip(width)).height(60.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val preview = remember { mutableStateOf<Float?>(null) }
                val shownVolume = preview.value ?: volume
                if (now.id != null && fit.save) SaveButton(saved, accent, onSave)
                Row(Modifier.volumeWheel(volume, onVolume), verticalAlignment = Alignment.CenterVertically) {
                DockButton(DockIcons.volume(shownVolume),
                    if (volume <= 0f) "Activar sonido" else "Silenciar", dim, onClick = onMute)
                if (fit.slider > 0.dp) {
                    DockSlider(shownVolume, Modifier.width(fit.slider), "Volumen", preview, accent = accent, live = true, onCommit = onVolume)
                    if (fit.percent) VolumePercentage(shownVolume, Modifier.padding(start = 4.dp).width(40.dp))
                }
                }
            }
        } else Row(Modifier.fillMaxWidth().padding(start = ArtInset, end = ArtInset, top = ArtInset).height(DockHeight - ArtInset * 2), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.width(side), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SongContextMenu(coverMenu) {
                    Box(Modifier.size(minOf(DockHeight - ArtInset * 2, side)).clip(RoundedCornerShape(DockRadius - ArtInset)).background(Color.White.copy(.07f)).trackLink(onCover, "Abrir origen de la reproducción")) {
                        LibraryArt(now.artwork, Modifier.fillMaxSize(), rounded = false)
                    }
                }
                if (showText) Column(Modifier.weight(1f, fill = false)) {
                    Text(now.title.ifBlank { "Oto" }, style = OtoType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (now.buffering) Text("Preparando…", style = OtoType.rowSub, color = dim)
                    else TrackArtists(now, dim, onArtist)
                }
                if (now.id != null && showText) SaveButton(saved, accent, onSave)
            }
            Row(Modifier.width(center), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                if (showModes) ToggleDockButton(Icons.Rounded.Shuffle, "Aleatorio", shuffle, accent, onShuffle)
                DockButton(Icons.Rounded.SkipPrevious, "Anterior (Ctrl+←)", Color.White.copy(.9f), size = 44.dp, onClick = onPrev)
                DockPlay(now.playing, accent, onToggle)
                DockButton(Icons.Rounded.SkipNext, "Siguiente (Ctrl+→)", Color.White.copy(.9f), size = 44.dp, onClick = onNext)
                if (showModes) ToggleDockButton(loopIcon, "Repetir", loopMode != LoopMode.Off, accent, onLoop)
            }
            Row(Modifier.width(side), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End)) {
                if (showLyrics) ToggleDockButton(if (lyricsOpen) MobileIcons.lyrics else DockIcons.lyrics, "Letra (Ctrl+L)", lyricsOpen, accent, onLyrics)
                val volumePreview = remember { mutableStateOf<Float?>(null) }
                val shownVolume = volumePreview.value ?: volume
                Row(Modifier.weight(1f, fill = false).volumeWheel(volume, onVolume), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                DockButton(DockIcons.volume(shownVolume),
                    if (volume <= 0f) "Activar sonido" else "Silenciar", dim, onClick = onMute)
                if (showVolumeSlider) {
                    DockSlider(shownVolume, Modifier.widthIn(min = 56.dp, max = 96.dp).weight(1f, fill = false), "Volumen", volumePreview, accent = accent, live = true, onCommit = onVolume)
                    // El número cede antes que la barra.
                    if (side >= 228.dp) VolumePercentage(shownVolume, Modifier.width(40.dp))
                }
                }
                if (!mini) DockButton(Icons.Rounded.PictureInPictureAlt, "Mini reproductor (Ctrl+Mayús+M)", dim, onClick = onMini)
            }
        }
        // La barra de tiempo va por el borde de abajo del dock, con los tiempos encima de sus extremos.
        if (!mini || w >= 220.dp) DockProgress(now.id, now.durationMs, position, drawing, nextMix, accent, hovered, showTimes,
            Modifier.align(Alignment.BottomCenter).padding(end = if (mini && !showTimes) 24.dp else 0.dp), onSeek, bubble = !mini, showRemaining, onRemaining)
        // En el mini, los botones de la ventana viven en una franja propia del borde derecho: nunca tapan los controles.
        if (mini) {
            val extras by animateFloatAsState(if (hovered || dockFocused) 1f else 0f, tween(160), label = "extrasMini")
            if (width >= MiniGridWidth) {
                // Con sitio, dos por dos y a la vista pero apagados; la chincheta puesta no se apaga.
                Box(Modifier.align(Alignment.CenterEnd).padding(end = 58.dp).width(1.dp).height(38.dp).background(Color.White.copy(.10f)))
                Column(Modifier.align(Alignment.CenterEnd).padding(end = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    DesktopUpdateButton(accent, 20.dp)
                    val quiet = Modifier.graphicsLayer { alpha = .42f + .58f * extras }
                    if (customFrame) Row(quiet) {
                        WindowGlyph(Icons.Rounded.Remove, "Minimizar", true, accent, onMinimize, MiniGlyph)
                        WindowGlyph(Icons.Rounded.Close, "Cerrar", true, Color(0xFFFF737B), onClose, MiniGlyph)
                    }
                    Row {
                        MiniPin(pinned, accent, onPin, MiniGlyph, if (pinned) Modifier else quiet)
                        Box(quiet) { WindowGlyph(Icons.Rounded.OpenInFull, "Abrir Oto", true, accent, currentMini, MiniGlyph) }
                    }
                }
            } else {
                val glyphSize = if (LocalDesktopUpdate.current?.release != null && customFrame) 14.dp else 18.dp
                Column(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).fillMaxHeight().width(24.dp).padding(top = 1.dp, bottom = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    DesktopUpdateButton(accent, 18.dp)
                    Column(Modifier.weight(1f).graphicsLayer { alpha = extras; translationX = (1f - extras) * 6f },
                        verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                        if (extras > 0f) {
                            WindowGlyph(Icons.Rounded.OpenInFull, "Abrir Oto", true, accent, currentMini, glyphSize)
                            MiniPin(pinned, accent, onPin, glyphSize)
                            if (customFrame) {
                                WindowGlyph(Icons.Rounded.Remove, "Minimizar", true, accent, onMinimize, glyphSize)
                                WindowGlyph(Icons.Rounded.Close, "Cerrar", true, Color(0xFFFF737B), onClose, glyphSize)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** La chincheta del mini: hueca e inclinada cuando está suelta; al fijar se rellena y se clava recta con rebote. */
@Composable
private fun MiniPin(pinned: Boolean, accent: Color, onPin: () -> Unit, size: Dp, modifier: Modifier = Modifier) {
    val tilt = animateFloatAsState(if (pinned) 0f else 40f, spring(.42f, 420f), label = "chincheta")
    Box(modifier.graphicsLayer { rotationZ = tilt.value }) {
        WindowGlyph(if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin, if (pinned) "Dejar de fijar encima" else "Fijar encima de todo",
            true, accent, onPin, size, tint = if (pinned) accent else null)
    }
}

/** Reproducir / pausa: solo el icono, grande y blanco; al pasar el puntero se enciende un resplandor del acento detrás. */
@Composable
private fun DockPlay(playing: Boolean, accent: Color, onClick: () -> Unit) {
    val interaction = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val keyboard = LocalKeyboardNav.current
    val scale by animateFloatAsState(if (pressed) .88f else if (hovered) 1.1f else 1f, spring(.5f, 650f), label = "dockPlay")
    val glowState = animateFloatAsState(if (hovered || focused && keyboard) 1f else 0f, tween(180), label = "brilloPlay")
    Box(Modifier.size(50.dp)
        .drawWithCache {
            val brush = Brush.radialGradient(listOf(accent.copy(alpha = .45f), Color.Transparent), radius = size.minDimension * .62f)
            onDrawBehind {
                val g = glowState.value
                if (g > 0.001f) drawCircle(brush, radius = size.minDimension * .62f, alpha = g)
            }
        }
        .pointerHoverIcon(PointerIcon.Hand)
        .clickable(interaction, null, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        androidx.compose.animation.AnimatedContent(playing, transitionSpec = {
            (fadeIn(tween(140)) + androidx.compose.animation.scaleIn(tween(160), .6f)) togetherWith (fadeOut(tween(100)) + androidx.compose.animation.scaleOut(tween(120), .6f))
        }, label = "iconoPlay") { isPlaying ->
            Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                if (isPlaying) "Pausar" else "Reproducir", tint = Color.White,
                modifier = Modifier.size(39.dp).graphicsLayer { scaleX = scale; scaleY = scale })
        }
        ButtonTip(if (playing) "Pausar (Espacio)" else "Reproducir (Espacio)", hovered, pressed)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DockProgress(trackId: String?, duration: Long, clock: StateFlow<Long>, drawing: Boolean,
    mix: DesktopPlayerConnection.NextMix?, accent: Color, hovered: Boolean, showTimes: Boolean, modifier: Modifier, onSeek: (Long) -> Unit,
    bubble: Boolean, showRemaining: Boolean, onRemaining: () -> Unit) {
    if (trackId == null) return
    val previewState = remember(trackId, duration) { mutableStateOf<Float?>(null) }
    var focused by remember { mutableStateOf(false) }
    val preview = previewState.value
    val interactive = hovered || focused || preview != null
    val position by produceState(clock.value, clock, drawing, interactive, duration) {
        value = clock.value
        if (!drawing) return@produceState
        var lastSec = value / 1000L
        var lastStep = if (duration > 0L) (value * 400L / duration) else -1L
        clock.collect { pos ->
            if (interactive) {
                value = pos
                lastSec = pos / 1000L
                lastStep = if (duration > 0L) (pos * 400L / duration) else -1L
            } else {
                val sec = pos / 1000L
                val step = if (duration > 0L) (pos * 400L / duration) else -1L
                if (sec != lastSec || step != lastStep) {
                    lastSec = sec
                    lastStep = step
                    // En el tic común: avanza en el mismo dibujo que el latido y las barras, no en uno propio.
                    awaitUiTick()
                    value = clock.value
                }
            }
        }
    }
    val fraction = preview ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val seconds = if (preview == null) position / 1000 else (fraction * duration).toLong() / 1000
    val mark = remember(mix, duration) {
        val start = mix?.startMs
        if (duration <= 0 || start == null || !mix.ready) null
        else MixMark(start.toFloat() / duration, (mix.switchMs ?: start).toFloat() / duration, mix.ready)
    }
    val raised by animateFloatAsState(if (hovered || focused || preview != null) 1f else 0f, tween(150), label = "barraTiempo")
    Row(modifier.fillMaxWidth().height(19.dp).padding(horizontal = if (showTimes) 79.dp else 14.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showTimes) Box(Modifier.width(38.dp).align(Alignment.CenterVertically), contentAlignment = Alignment.CenterStart) { DockTime(seconds) }
        if (duration > 0) key(trackId, duration) {
            var pointed by remember(LocalHoverEpoch.current) { mutableStateOf<Float?>(null) }
            // El ratón se escucha donde está la barra en reposo: al levantarse no lo pierde por abajo.
            Box(Modifier.weight(1f)
                .onPointerEvent(PointerEventType.Enter) { pointed = pointedFraction(it.changes.first().position.x, size.width) }
                .onPointerEvent(PointerEventType.Move) { pointed = pointedFraction(it.changes.first().position.x, size.width) }
                .onPointerEvent(PointerEventType.Exit) { pointed = null }
                .offset(y = (-3).dp * raised)) {
                DockSlider(fraction, Modifier.onFocusChanged { focused = it.hasFocus },
                    "Posición", previewState, mark, accent = accent, edge = true,
                    onCommit = { onSeek((it * duration).toLong()) })
                val at = preview ?: pointed
                if (bubble && at != null) TimeBubble(at, (at * duration).toLong() / 1000)
            }
        } else Spacer(Modifier.weight(1f))
        if (showTimes && duration > 0) {
            val endSource = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
            val endHover by endSource.collectIsHoveredAsState()
            val endPressed by endSource.collectIsPressedAsState()
            Box(Modifier.width(38.dp).align(Alignment.CenterVertically).pointerHoverIcon(PointerIcon.Hand)
                .clickable(endSource, null, onClickLabel = if (showRemaining) "Ver cuánto dura" else "Ver cuánto falta", onClick = onRemaining),
                contentAlignment = Alignment.CenterEnd) {
                DockTime(if (showRemaining) duration / 1000 - seconds else duration / 1000, sign = if (showRemaining) "−" else "", bright = endHover)
                ButtonTip(if (showRemaining) "Lo que falta" else "Lo que dura", endHover, endPressed)
            }
        }
    }
}

/** Con [live] (el volumen) se aplica mientras se arrastra, de 1 % en 1 %; sin él (el minuto), al soltar. */
@Composable
private fun DockSlider(value: Float, modifier: Modifier, label: String, preview: MutableState<Float?>,
    mix: MixMark? = null, accent: Color = Color.White, edge: Boolean = false, live: Boolean = false, onCommit: (Float) -> Unit) {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val applied = remember { object { var value = -1f } }
    FineSlider(value, {
        preview.value = it
        if (live && kotlin.math.abs(it - applied.value) >= .01f) { applied.value = it; onCommit(it) }
    }, modifier.onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown || event.isCtrlPressed) return@onKeyEvent false
        val next = when (event.key) {
            Key.DirectionLeft, Key.DirectionDown -> value - .03f
            Key.DirectionRight, Key.DirectionUp -> value + .03f
            Key.MoveHome -> 0f
            Key.MoveEnd -> 1f
            else -> return@onKeyEvent false
        }
        onCommit(next.coerceIn(0f, 1f))
        true
    }.focusable(interactionSource = source), label = label, expanded = focused,
        onFinish = { preview.value?.let(onCommit); preview.value = null; applied.value = -1f }, mix = mix, activeColor = accent, bottomAligned = edge)
}

@Composable
private fun DockTime(seconds: Long, sign: String = "", bright: Boolean = false) {
    // «−12:34» no cabe en su hueco: sobresale hacia la barra en vez de cortarse.
    Text(remember(seconds, sign) { sign + dockClock(seconds) }, Modifier.wrapContentWidth(Alignment.End, unbounded = true),
        style = OtoType.rowSub.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"), color = Color.White.copy(if (bright) 1f else .75f), maxLines = 1, softWrap = false)
}

internal fun dockClock(seconds: Long): String = seconds.coerceAtLeast(0).let { "%d:%02d".format(it / 60, it % 60) }

/** Ancho de cada lado del dock: el centro se queda con sus botones (210 dp y un respiro) y centrado. */
internal fun dockSide(room: Dp): Dp = maxOf((room - 226.dp) / 2, 196.dp).coerceAtMost((room - 210.dp) / 2)

private val MiniModesWidth = 510.dp
/** Desde aquí los botones de ventana del mini van en cuadrícula, más grandes. */
private val MiniGridWidth = 560.dp
private val MiniGlyph = 24.dp

/** Ancho de la franja de los botones de ventana. */
internal fun miniStrip(width: Dp): Dp = if (width >= MiniGridWidth) 60.dp else 32.dp

internal data class MiniVolumeFit(val slider: Dp, val save: Boolean, val percent: Boolean)

/** Al encoger el mini, el volumen es lo último que se va: antes caen el porcentaje, guardar y los modos; el altavoz queda siempre (rueda). */
internal fun miniVolumeFit(width: Dp, wantsPercent: Boolean): MiniVolumeFit {
    // Lo que queda entre los botones del centro y la franja de la ventana, con 10 dp de aire.
    val room = width / 2 - (if (width >= MiniModesWidth) 109.dp else 69.dp) - miniStrip(width) - 10.dp
    val save = width >= 624.dp
    val percent = wantsPercent && width >= 712.dp
    val slider = room - 36.dp - (if (save) 36.dp else 0.dp) - (if (percent) 44.dp else 0.dp)
    return MiniVolumeFit(if (slider < 60.dp) 0.dp else slider.coerceAtMost(120.dp), save, percent)
}

private fun pointedFraction(x: Float, width: Int): Float? = if (width <= 0) null else (x / width).coerceIn(0f, 1f)

/** El minuto que señala el ratón en la barra de tiempo, justo encima. */
@Composable
private fun TimeBubble(fraction: Float, seconds: Long) {
    val density = LocalDensity.current
    val gap = with(density) { 3.dp.roundToPx() }
    val margin = with(density) { 8.dp.roundToPx() }
    val place = remember(fraction, gap, margin) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val x = anchorBounds.left + (anchorBounds.width * fraction).roundToInt()
                return tipPosition(IntRect(x, anchorBounds.top, x, anchorBounds.bottom), windowSize, popupContentSize, gap, margin)
            }
        }
    }
    Popup(place) {
        Text(dockClock(seconds), Modifier.tipSurface().padding(horizontal = 7.dp, vertical = 3.dp),
            style = OtoType.rowSub.copy(fontSize = 11.5.sp, lineHeight = 14.sp, fontFeatureSettings = "tnum"), color = Color.White.copy(.94f), maxLines = 1, softWrap = false)
    }
}

/** La rueda sobre el altavoz o la barra cambia el volumen, un 4 % por muesca, como en la bandeja. */
@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.volumeWheel(volume: Float, onVolume: (Float) -> Unit): Modifier = composed {
    val current by rememberUpdatedState(volume)
    val change by rememberUpdatedState(onVolume)
    // La rueda suave reparte cada muesca en pasos más rápidos que el estado: se suman sobre lo último pedido.
    val last = remember { object { var value = 0f; var at = 0L } }
    onPointerEvent(PointerEventType.Scroll) { event ->
        val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
        if (delta == 0f) return@onPointerEvent
        val now = System.nanoTime()
        last.value = ((if (now - last.at < 200_000_000L) last.value else current) - delta * .04f).coerceIn(0f, 1f)
        last.at = now
        change(last.value)
        event.changes.forEach { it.consume() }
    }
}

/** Tu cuenta en la cabecera: la foto en un círculo o, sin ella (o mientras llega), la inicial sobre el color de acento. */
@Composable
internal fun AccountButton(signedIn: Boolean, name: String, photo: String?, accent: Color, onClick: () -> Unit) {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val lit = hovered || focused && LocalKeyboardNav.current
    val scale by animateFloatAsState(if (pressed) .92f else if (lit) 1.07f else 1f, spring(.55f, 700f), label = "cuenta")
    val ring by animateFloatAsState(if (lit) .7f else .16f, tween(145), label = "cuentaBorde")
    Box(Modifier.size(36.dp).clip(CircleShape).pointerHoverIcon(PointerIcon.Hand)
        .clickable(source, null, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Cuenta", onClick = onClick),
        contentAlignment = Alignment.Center) {
        if (!signedIn) Icon(Icons.Rounded.PersonOutline, "Cuenta", Modifier.size(20.dp).graphicsLayer { scaleX = scale; scaleY = scale }, tint = Color.White.copy(if (lit) 1f else .8f))
        else Box(Modifier.size(28.dp).graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape).background(accent).semantics { contentDescription = "Cuenta" },
            contentAlignment = Alignment.Center) {
            Text((name.firstOrNull { it.isLetterOrDigit() } ?: 'O').uppercase(), style = OtoType.rowTitle.copy(fontSize = 13.5.sp), color = Color(0xFF101010))
            val pixels = with(LocalDensity.current) { 28.dp.roundToPx() }
            val face by produceState(ArtworkLoader.cached(photo, pixels), photo, pixels) { value = ArtworkLoader.load(photo, pixels).first }
            Crossfade(face, animationSpec = tween(220), label = "fotoCuenta") { image ->
                if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Box(Modifier.matchParentSize().border(1.dp, Color.White.copy(ring), CircleShape))
        }
        ButtonTip("Cuenta", hovered, pressed)
    }
}

@Composable
private fun FrameWindowScope.SingleDragArea(modifier: Modifier, custom: Boolean, native: Boolean,
    caption: SingleCaptionZones, index: Int, maximize: () -> Unit) {
    if (!custom) {
        Spacer(modifier)
        return
    }
    val currentMaximize by rememberUpdatedState(maximize)
    val taps = Modifier.pointerInput(Unit) { detectTapGestures(onDoubleTap = { currentMaximize() }) }
    if (native) {
        val frame = window
        DisposableEffect(caption, index) { onDispose { caption.set(index, null) } }
        Spacer(modifier.onGloballyPositioned {
            val r = it.boundsInWindow()
            caption.set(index, DockRect(r.left.roundToInt(), r.top.roundToInt(), r.width.roundToInt(), r.height.roundToInt()))
        }.then(taps).pointerInput(frame) {
            detectDragGestures(onDragStart = { beginSystemMove(frame) }) { change, _ -> change.consume() }
        })
    } else WindowDraggableArea(modifier.then(taps)) { }
}

/** Minimizar, maximizar y cerrar: tenues y sin fondo; se encienden con el puntero cerca. */
@Composable
private fun SingleWindowControls(accent: Color, maximized: Boolean, extra: (@Composable () -> Unit)?, minimize: () -> Unit, maximize: () -> Unit, close: () -> Unit) {
    val interaction = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(Modifier.hoverable(interaction), verticalAlignment = Alignment.CenterVertically) {
        extra?.invoke()
        WindowGlyph(Icons.Rounded.Remove, "Minimizar", hovered, accent, minimize)
        WindowGlyph(if (maximized) Icons.Rounded.FilterNone else Icons.Rounded.CropSquare,
            if (maximized) "Restaurar" else "Maximizar", hovered, accent, maximize)
        WindowGlyph(Icons.Rounded.Close, "Cerrar", hovered, Color(0xFFFF737B), close)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun WindowGlyph(icon: ImageVector, label: String, revealed: Boolean, glow: Color, onClick: () -> Unit, size: Dp = 30.dp, tint: Color? = null) {
    val interaction = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val keyboard = LocalKeyboardNav.current
    val active = hovered || focused && keyboard
    val ink by animateColorAsState(
        if (active) tint ?: glow else tint ?: Color.White.copy(if (revealed) .95f else .76f), tween(130),
    )
    Box(Modifier.size(size).pointerHoverIcon(PointerIcon.Hand)
        .clickable(interaction, null, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(size * .56f).subtleHoverScale(interaction, 1.08f), tint = ink)
        ButtonTip(label, hovered)
    }
}

@Composable
private fun BoxScope.SingleScrim(label: String, dismiss: () -> Unit) {
    Box(Modifier.matchParentSize().zIndex(10f).background(Color.Black.copy(.52f))
        .focusProperties { canFocus = false }
        .clickable(remember(LocalHoverEpoch.current) { MutableInteractionSource() }, null, onClickLabel = label, onClick = dismiss))
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun BoxScope.SingleSheet(title: String, dismiss: () -> Unit, fitContent: Boolean = false, body: @Composable () -> Unit) {
    SingleScrim("Cerrar " + title, dismiss)
    val focus = remember { FocusRequester() }
    Surface(Modifier.align(Alignment.Center).zIndex(11f).widthIn(max = 450.dp).fillMaxWidth(.92f).fillMaxHeight(.88f)
        .then(if (fitContent) Modifier.wrapContentHeight() else Modifier)
        .focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
        .pointerInput(Unit) { detectTapGestures { } },
        shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, Border)) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp, top = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = OtoType.rowTitle, modifier = Modifier.weight(1f))
                IconButton(onClick = dismiss, modifier = Modifier.focusRequester(focus)) { Icon(Icons.Rounded.Close, "Cerrar " + title) }
            }
            Box(Modifier.weight(1f, fill = !fitContent)) { body() }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/** AnimatedVisibility sin receptores implícitos (dentro de Row/Box la llamada es ambigua). */
@Composable
private fun Reveal(visible: Boolean, modifier: Modifier = Modifier, enter: androidx.compose.animation.EnterTransition = fadeIn(), exit: androidx.compose.animation.ExitTransition = fadeOut(), content: @Composable () -> Unit) {
    androidx.compose.animation.AnimatedVisibility(visible, modifier, enter, exit) { content() }
}
