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
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.zIndex
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.account.*
import io.github.iaguito22.oto.desktop.playback.*
import io.github.iaguito22.oto.desktop.ui.*
import io.github.iaguito22.oto.playback.CollectionPlayback
import io.github.iaguito22.oto.playback.collectionPlayback
import io.github.iaguito22.oto.playback.toggleCollection
import io.github.iaguito22.oto.importer.Importer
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
private val LocalKeyboardNav = compositionLocalOf { false }

private val BackdropVignette = Brush.radialGradient(listOf(Color(0x260E0E0E), Color(0x8C0E0E0E)), radius = 1400f)

/** Compensa el brillo 0,7 horneado en el fondo para el cristal del modo mini (0,7 × 1,48 ≈ 1,04). */
private val MiniBackdropBoostFilter: ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(floatArrayOf(1.48f, 0f, 0f, 0f, 0f, 0f, 1.48f, 0f, 0f, 0f, 0f, 0f, 1.48f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)),
)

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
    val devices = remember(deviceRevision) { DeviceConnection(player, prefs, account, uiScope) }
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
    val session by account.session.collectAsState()
    val menuState by menu.state.collectAsState()
    val isLiked = now.id != null && now.id in likedIds
    val saved = isLiked || (now.id != null && now.id in listedIds)
    var shown by remember { mutableStateOf(true) }
    val drawing = shown && !state.isMinimized
    val ramSaver by prefs.ramSaver.collectAsState(initial = false)
    LaunchedEffect(ramSaver) { RamSaver.apply(ramSaver) }
    val extrasOnScreen = rememberExtrasOnScreen()
    LaunchedEffect(ramSaver, drawing, extrasOnScreen) {
        if (RamSaverRules.trimWhileHidden(ramSaver, !drawing, extrasOnScreen)) RamSaver.whileHidden()
        else if (!ramSaver && !drawing && !extrasOnScreen) RamSaver.whileHiddenGentle()
    }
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
    // Pulsar el altavoz silencia; volver a pulsarlo recupera el volumen de antes.
    // Cada salida (este PC o el móvil seguido) recuerda su propio volumen.
    fun toggleMute() {
        val key = if (mirrored == null) "single_unmute" else "single_unmute_mobile"
        if (level > 0f) {
            kv.putString(key, level.toString())
            setVolume(0f)
        } else setVolume(kv.getString(key)?.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(1f) ?: .5f)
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
            val radius = if (mini) MiniRadius else IslandRadius + Gap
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
                LocalDesktopShortcutCapture provides shortcutCapture,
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
                    val inset = if (mini) 0.dp else Gap
                    BoxWithConstraints(Modifier.fillMaxSize().padding(inset).focusRequester(workspaceFocus).focusGroup()) {
                        val totalWidth = maxWidth
                        // El centro conserva su espacio. La biblioteca cede antes que el panel de reproducción.
                        val sideRoom = totalWidth - Gap * 2 - CenterMin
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
                        val centerWidth = totalWidth - animatedLib - animatedRight - Gap * 2
                        val regularDockWidth = maxOf(centerWidth - DockInset * 2, DockFitWidth).coerceAtMost(totalWidth)
                        val dockWidth = if (mini) totalWidth else regularDockWidth
                        val centerMiddle = animatedLib + Gap + centerWidth / 2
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
                        }, verticalArrangement = Arrangement.spacedBy(Gap)) {
                            // Ambos extremos reservan el mismo ancho para mantener centrado el buscador.
                            if (!mini) Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.width(116.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TopButton(Icons.Outlined.Settings, "Ajustes") { goSection(4) }
                                    val letter = (session?.name?.firstOrNull() ?: 'O').uppercaseChar().toString()
                                    val profileSource = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
                                    val profileHover by profileSource.collectIsHoveredAsState()
                                    Box(Modifier.size(32.dp).clip(CircleShape)
                                        .background(if (profileHover) Color.White.copy(.14f) else Color.Transparent)
                                        .pointerHoverIcon(PointerIcon.Hand).clickable(profileSource, null, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Cuenta") { goSection(5) },
                                        contentAlignment = Alignment.Center) {
                                        if (session == null) Icon(Icons.Rounded.PersonOutline, "Cuenta", Modifier.size(18.dp), tint = Color.White.copy(.8f))
                                        else Text(letter, style = OtoType.rowTitle, color = Color.White)
                                    }
                                    DesktopUpdateButton(accent, size = 32.dp)
                                }
                                SingleDragArea(Modifier.weight(1f).fillMaxHeight(), customFrame, nativeFrame, caption, 0, ::maximize)
                                val searchWidth = (totalWidth * .38f).coerceIn(220.dp, 520.dp) + 40.dp
                                Pill(Modifier.width(searchWidth)) {
                                    TopButton(MobileIcons.search, "Buscar o ver recientes", onClick = ::openSearch)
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
                                    })
                                PanelHandle(accent, "Cambiar el ancho de la biblioteca",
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
                                                embeddedGridWidth = totalWidth - libEff - rightEff - Gap * 2,
                                                onEmbeddedSearch = ::openSearch,
                                                onEmbeddedLocation = { section, id -> activeSection = section; activeLocal = id },
                                                embeddedBack = backRequest, embeddedRecents = recentsOpen,
                                                onEmbeddedRecentsDismiss = { recentsOpen = false; recentRowsFocused = false },
                                                onEmbeddedRecentsFocus = { recentRowsFocused = it }, onQuit = quit)
                                        }
                                    }
                                    Reveal(lyricsOpen && drawing, Modifier.fillMaxSize(), enter = fadeIn(tween(260)) + slideInVertically(spring(.8f, 300f)) { it / 8 },
                                        exit = fadeOut(tween(180)) + slideOutVertically(tween(220)) { it / 10 }) {
                                        val lyrics by player.lyrics.collectAsState()
                                        val lyricsLoading by player.lyricsLoading.collectAsState()
                                        val repairedLyrics by produceState(lyrics, localNow.id, lyrics) {
                                            value = lyrics
                                            val id = localNow.id ?: return@produceState
                                            val query = LyricsQuery(id, localNow.title, localNow.artist, localNow.album, localNow.durationMs)
                                            lyricsStore.repairNetEaseSpacing(query, lyrics)?.let { value = it }
                                        }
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
                                                if (mirrored == null) {
                                                    MobileLyrics(localNow.id, repairedLyrics, lyricsLoading, drawing && localNow.playing && !localNow.buffering,
                                                        player::position, player::seekTo, lyricsStore, prefs, lyricsScale * 1.12f, bottomInset = DockHeight + 24.dp)
                                                } else {
                                                    Text("Sonando en el móvil", style = OtoType.body, modifier = Modifier.padding(12.dp))
                                                }
                                            }
                                            val tools by animateFloatAsState(if (sizeHovered) 1f else .35f, tween(160), label = "tamañoLetra")
                                            Row(Modifier.align(Alignment.TopEnd).padding(8.dp).hoverable(sizeHover).graphicsLayer { alpha = tools }) {
                                                TopButton(Icons.Rounded.Remove, "Reducir letra") { changeLyricsScale(-.1f) }
                                                TopButton(Icons.Rounded.Add, "Ampliar letra") { changeLyricsScale(.1f) }
                                            }
                                        }
                                    }
                                }
                                PanelHandle(accent, "Cambiar el ancho de Ahora suena",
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
                                    now, sourceLabel, drawing && windowFocused && !mini && localNow.playing && mirrored == null, coverBeat, player,
                                    qualityLabel.takeIf { mirrored == null },
                                    MixPrepStateMachine.resolve(nextMix, mixing = mixingNow, mirrored = mirrored != null),
                                    phoneLabel,
                                    onSource = if (canOpenSource) ::openSource else null,
                                    onTrack = ::openTrack, onArtist = ::openArtist,
                                    onToggle = {
                                        rightOpen = !rightShown
                                        saveRight()
                                    }) { listState, nowPlayingHeader ->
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
                                        onWholeTracks = if ((listMixAvailable || wholeTracks) && localNow.id != null && source?.kind != "Radio" && source?.kind != "DJ") player::setWholeTracks else null,
                                        currentIndex = localNow.index, loopMode = loopMode, djActive = djActive, djMode = djMode, djTanda = djTanda,
                                        djFullOnce = djFullOnce, djNextUp = djNextUp, onPlayDjFullOnce = player::playDjFullOnce,
                                        onVetoDjNextUp = player::vetoDjNextUp, nextMix = nextMix,
                                        onSelectDjMode = { player.setDjMode(it, temporary = true) },
                                        refined = true, bottomInset = 16.dp + FloatingScrollEnd, onSkipDjTanda = player::skipDjTanda, onArtist = ::openArtist,
                                        listState = listState, panelHeader = nowPlayingHeader)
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
                                pinned = miniPinned, onPin = { miniPinned = !miniPinned; kv.putString("mini_pin", miniPinned.toString()) })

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
private fun PanelHandle(accent: Color, label: String, start: () -> Dp, reversed: Boolean = false,
    drag: (Dp) -> Unit, end: () -> Unit) {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val line by animateFloatAsState(if (dragging) 1f else if (hovered) .55f else 0f, tween(140), label = "borde")
    val currentStart by rememberUpdatedState(start)
    val currentDrag by rememberUpdatedState(drag)
    val currentEnd by rememberUpdatedState(end)
    Box(Modifier.width(Gap).fillMaxHeight().hoverable(source)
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
private fun SingleLibraryRail(width: Dp, accent: Color, activeSection: Int, activeLocal: String?,
    likedList: LocalPlaylist, playlists: List<LocalPlaylist>, folders: Set<String>, recentLists: List<String>, djActive: Boolean,
    onSection: (Int) -> Unit, onList: (String) -> Unit, onPlay: (LocalPlaylist) -> Unit,
    onPlayFolder: (String, List<LocalPlaylist>) -> Unit,
    playback: (String) -> CollectionPlayback, onToggle: () -> Unit) {
    // Primero las listas abiertas o reproducidas hace poco; el resto, en su orden. Las listas de una carpeta van
    // dentro de ella, y la carpeta ocupa el sitio de la más reciente; las carpetas vacías, al final.
    val ordered = remember(playlists, folders, recentLists) {
        val ranks = recentLists.withIndex().associate { it.value to it.index }
        val (empty, filled) = shelfOf(playlists.sortedBy { ranks[it.id] ?: Int.MAX_VALUE }, folders).partition { it.lists.isEmpty() }
        filled + empty
    }
    val labelWidth = 180.dp
    val wide = width > labelWidth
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
                    special = true) { onSection(6) }
            }
            item(key = "entrada:me-gusta") {
                val likedPlayback = playback(LIKED_ID)
                LibraryRow(wide, null, Icons.Rounded.Favorite, "Me gusta", "Lista · ${songCount(likedList.songs.size)}", activeLocal == LIKED_ID, accent,
                    if (likedList.songs.isNotEmpty() || likedPlayback != CollectionPlayback.Start) ({ onPlay(likedList) }) else null,
                    special = true, playback = likedPlayback) { onList(LIKED_ID) }
            }
            items(ordered, key = { it.key }) { entry ->
                val folder = entry.folder
                if (folder != null) {
                    val id = FOLDER_PREFIX + folder
                    val folderPlayback = playback(id)
                    LibraryRow(wide, null, MobileIcons.folder, folder, folderCount(entry.lists.size), activeLocal == id, accent,
                        if (entry.lists.any { it.songs.isNotEmpty() } || folderPlayback != CollectionPlayback.Start) ({ onPlayFolder(folder, entry.lists) }) else null,
                        folderLists = entry.lists, playback = folderPlayback) { onList(id) }
                } else {
                    val l = entry.lists.first()
                    val listPlayback = playback(l.id)
                    LibraryRow(wide, null, MobileIcons.libraryMusic, l.name, "Lista · ${songCount(l.songs.size)}", activeLocal == l.id, accent,
                        if (l.songs.isNotEmpty() || listPlayback != CollectionPlayback.Start) ({ onPlay(l) }) else null,
                        mosaic = l.takeIf { it.songs.isNotEmpty() }, playback = listPlayback) { onList(l.id) }
                }
            }
        }
    }
}

@Composable
private fun NowPlayingPanel(modifier: Modifier, wide: Boolean, accent: Color, now: io.github.iaguito22.oto.playback.NowPlaying,
    context: String?, pulsing: Boolean, coverBeat: Boolean, player: DesktopPlayerConnection,
    quality: String?, mixState: MixPrepUiState, remoteWhere: String?,
    onSource: (() -> Unit)?, onTrack: () -> Unit, onArtist: (String, String?) -> Unit,
    onToggle: () -> Unit, queue: @Composable (LazyListState, @Composable () -> Unit) -> Unit) {
    BoxWithConstraints(modifier.island()) {
        if (!wide) {
            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.TopCenter) {
                TopButton(Icons.Rounded.FirstPage, "Desplegar Ahora suena", onClick = onToggle)
            }
            return@BoxWithConstraints
        }
        val listState = rememberLazyListState()
        val scope = rememberCoroutineScope()
        val scrolled by remember { derivedStateOf { listState.canScrollBackward } }
        val coverSize = minOf(maxWidth - 36.dp, (maxHeight - 180.dp).coerceAtLeast(92.dp)).coerceAtLeast(0.dp)
        val showDetails = maxHeight >= 333.dp
        queue(listState) {
            val pulse = rememberCoverPulse(pulsing, coverBeat, player::beat)
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 10.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    TopButton(Icons.Rounded.LastPage, "Plegar Ahora suena", onClick = onToggle)
                    Text(context?.takeIf { it.isNotBlank() && now.id != null }.orEmpty(), style = OtoType.rowTitle.copy(fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).trackLink(onSource).padding(start = 4.dp))
                }
                if (now.id != null) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(coverSize).graphicsLayer {
                            val scale = 1f + .012f * pulse.value
                            scaleX = scale; scaleY = scale
                        }.clip(RoundedCornerShape(19.dp)).background(Color.White.copy(.05f)).border(1.dp, PanelRim, RoundedCornerShape(19.dp)).trackLink(onTrack)) {
                            LibraryArt(now.artwork, Modifier.fillMaxSize(), rounded = false)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(now.title, style = OtoType.title,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TrackArtists(now, Color.White.copy(.7f), onArtist)
                            // Calidad del audio y, si está mezclando, el estilo de la mezcla.
                            if (remoteWhere != null || mixState is MixPrepUiState.Mixing || (showDetails && quality != null)) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (remoteWhere != null) Row(Modifier.clip(CircleShape).background(accent.copy(.18f)).padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Rounded.Devices, null, Modifier.size(14.dp), tint = accent)
                                    Text(remoteWhere, style = OtoType.rowSub.copy(fontSize = 12.sp), color = accent, maxLines = 1)
                                }
                                if (mixState is MixPrepUiState.Mixing) {
                                    MixPrepPanelStatus(mixState, accent)
                                }
                                if (quality != null) Text(quality, style = OtoType.rowSub.copy(fontSize = 12.sp), color = Color.White.copy(.55f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clip(CircleShape).background(Color.White.copy(.07f)).padding(horizontal = 10.dp, vertical = 4.dp))
                            }
                            if (mixState is MixPrepUiState.Preparing) {
                                MixPrepPanelStatus(mixState, accent, Modifier.padding(top = 8.dp))
                            }
                        }
                    }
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
    onPlay: (() -> Unit)?, special: Boolean = false, mosaic: LocalPlaylist? = null, folderLists: List<LocalPlaylist>? = null,
    playback: CollectionPlayback = CollectionPlayback.Start, onClick: () -> Unit) {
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
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
            .background(if (special) Brush.linearGradient(listOf(accent.copy(.75f), accent.copy(.25f))) else SolidColor(Color.White.copy(.07f))),
            contentAlignment = Alignment.Center) {
            if (folderLists != null) FolderArt(folderLists, Modifier.fillMaxSize())
            else if (mosaic != null) PlaylistMosaic(mosaic, accent, Modifier.fillMaxSize(), radius = 0.dp)
            else if (artwork != null) LibraryArt(artwork, Modifier.fillMaxSize(), rounded = false)
            else Icon(fallback, null, Modifier.size(22.dp), tint = if (special) Color(0xFF111111) else if (active) accent else Color.White.copy(.7f))
            val controlsVisible = hovered || focused && keyboard || playback == CollectionPlayback.Pause
            val play by animateFloatAsState(if (controlsVisible && onPlay != null) 1f else 0f, tween(140), label = "reproducirLista")
            if (onPlay != null && play > 0f) Box(Modifier.matchParentSize().graphicsLayer { alpha = play }.background(Color.Black.copy(.45f))
                .focusProperties { canFocus = false }
                .pointerHoverIcon(PointerIcon.Hand).clickable(null, null, enabled = controlsVisible, onClickLabel = playback.label(title), role = androidx.compose.ui.semantics.Role.Button, onClick = onPlay),
                contentAlignment = Alignment.Center) {
                CollectionPlayIcon(playback == CollectionPlayback.Pause, 28.dp, hovered = hovered || focused && keyboard)
            }
        }
        if (wide) Column(Modifier.weight(1f)) {
            Text(title, style = OtoType.rowTitle, color = if (active) accent else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, style = OtoType.rowSub, color = Color.White.copy(.55f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Borde exterior de respaldo cuando Compose recibe la pulsación antes que el marco nativo. */
@Composable
private fun BoxScope.SingleResizeEdges(mini: Boolean, onResize: (Int) -> Unit) {
    val edge = 5.dp
    val corner = 8.dp
    ResizeGrip(Modifier.align(Alignment.CenterStart).padding(vertical = if (mini) 0.dp else corner).fillMaxHeight().width(edge),
        1, java.awt.Cursor.W_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.CenterEnd).padding(vertical = if (mini) 0.dp else corner).fillMaxHeight().width(edge),
        2, java.awt.Cursor.E_RESIZE_CURSOR, onResize)
    if (mini) return
    ResizeGrip(Modifier.align(Alignment.TopCenter).padding(horizontal = corner).fillMaxWidth().height(edge),
        3, java.awt.Cursor.N_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.BottomCenter).padding(horizontal = corner).fillMaxWidth().height(edge),
        6, java.awt.Cursor.S_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.TopStart).size(corner), 4, java.awt.Cursor.NW_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.TopEnd).size(corner), 5, java.awt.Cursor.NE_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.BottomStart).size(corner), 7, java.awt.Cursor.SW_RESIZE_CURSOR, onResize)
    ResizeGrip(Modifier.align(Alignment.BottomEnd).size(corner), 8, java.awt.Cursor.SE_RESIZE_CURSOR, onResize)
}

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

@Composable
private fun TrackArtists(now: io.github.iaguito22.oto.playback.NowPlaying, color: Color, onArtist: (String, String?) -> Unit) {
    val artists = now.artists.ifEmpty { listOf(now.artist to null) }.filter { it.first.isNotBlank() }
    if (artists.isEmpty()) return
    val currentOpen by rememberUpdatedState(onArtist)
    val links = remember(artists) {
        buildAnnotatedString {
            artists.forEachIndexed { index, (name, id) ->
                if (index > 0) append(", ")
                withLink(LinkAnnotation.Clickable(
                    tag = id ?: "artist:$name",
                    styles = TextLinkStyles(hoveredStyle = SpanStyle(color = Color.White, textDecoration = TextDecoration.Underline)),
                    linkInteractionListener = { currentOpen(name, id) },
                )) { append(name) }
            }
        }
    }
    Text(links, style = OtoType.rowSub, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
private fun Dock(modifier: Modifier, mini: Boolean, customFrame: Boolean, dockBlurLayer: GraphicsLayer, backdropImage: ImageBitmap?, backdropOpacity: Float,
    now: io.github.iaguito22.oto.playback.NowPlaying, position: StateFlow<Long>, drawing: Boolean,
    accent: Color, saved: Boolean, shuffle: Boolean, loopMode: LoopMode, lyricsOpen: Boolean,
    nextMix: DesktopPlayerConnection.NextMix?,
    onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit, onSwipePrev: () -> Unit, onSeek: (Long) -> Unit,
    onShuffle: () -> Unit, onLoop: () -> Unit, onLyrics: () -> Unit, onSave: () -> Unit,
    volume: Float, onVolume: (Float) -> Unit, onMute: () -> Unit, onMini: () -> Unit,
    onMinimize: () -> Unit, onClose: () -> Unit, onDragWindow: () -> Unit,
    onCover: (() -> Unit)?, onArtist: (String, String?) -> Unit,
    pinned: Boolean, onPin: () -> Unit) {
    val dim = Color.White.copy(.68f)
    val shape = RoundedCornerShape(if (mini) MiniRadius else DockRadius)
    val glass = androidx.compose.ui.graphics.lerp(Color(0xFF1A1A1A), accent, .42f)
    val rim = androidx.compose.ui.graphics.lerp(Color.White, accent, .48f)
    val hover = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val currentDrag by rememberUpdatedState(onDragWindow)
    val currentMini by rememberUpdatedState(onMini)
    var dockFocused by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier
        .hoverable(hover).onFocusChanged { dockFocused = it.hasFocus }
        .shadow(if (mini) 0.dp else 18.dp, shape, clip = false, ambientColor = Color.Black.copy(.4f), spotColor = Color.Black.copy(.4f)).clip(shape)
        .border(1.dp, Brush.linearGradient(listOf(rim.copy(.28f), rim.copy(.075f), rim.copy(.17f))), shape)) {
        // Cristal: reutiliza la franja 0,25× ya desenfocada (0 FBOs extra al avanzar el progreso).
        Canvas(Modifier.fillMaxSize()) {
            if (mini) {
                drawRect(Color(0xFF060607))
                if (backdropImage != null && drawing) {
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
        val side = maxOf(w * .3f, if (mini) 76.dp else 196.dp).coerceAtMost((w - if (mini) 150.dp else 230.dp) / 2).coerceAtLeast(0.dp)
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
            val showMiniModes = width >= 510.dp
            val showMiniText = width >= 396.dp
            val playCenter = maxOf(width / 2, 96.dp).coerceAtMost((width - 52.dp).coerceAtLeast(0.dp))
            val groupWidth = if (showMiniModes) 218.dp else if (transport) 138.dp else 50.dp
            Row(Modifier.align(Alignment.TopStart).padding(start = if (coverOnly) (DockHeight - 50.dp) / 2 else ArtInset, top = ArtInset).height(DockHeight - ArtInset * 2)
                .width((playCenter - groupWidth / 2 - 15.dp).coerceAtLeast(60.dp)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                MiniArtwork(now.artwork, if (coverOnly) 50.dp else 60.dp, onToggle, onSwipePrev, onNext)
                if (showMiniText) Column(Modifier.weight(1f)) {
                    Text(now.title.ifBlank { "Oto" }, style = OtoType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val miniMix = remember(nextMix) { MixPrepStateMachine.resolve(nextMix, mixing = false) }
                    when {
                        now.buffering -> Text("Preparando…", style = OtoType.rowSub, color = dim)
                        miniMix is MixPrepUiState.Preparing -> CompositionLocalProvider(LocalWindowDrawing provides drawing) {
                            MixPrepCompactStrip(miniMix, accent, compact = true)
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
            val showMiniVolumeSlider = width >= 680.dp
            if (width >= 560.dp) Row(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 32.dp).height(60.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val preview = remember { mutableStateOf<Float?>(null) }
                val shownVolume = preview.value ?: volume
                if (now.id != null) SaveButton(saved, accent, onSave)
                DockButton(if (shownVolume <= 0f) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                    if (volume <= 0f) "Activar sonido" else "Silenciar", dim, onClick = onMute)
                if (showMiniVolumeSlider) {
                    DockSlider(shownVolume, Modifier.width(64.dp), "Volumen", preview, accent = accent, onCommit = onVolume)
                    VolumePercentage(shownVolume, Modifier.padding(start = 4.dp).width(40.dp))
                }
            }
        } else Row(Modifier.fillMaxWidth().padding(start = ArtInset, end = ArtInset, top = ArtInset).height(DockHeight - ArtInset * 2), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.width(side), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(minOf(DockHeight - ArtInset * 2, side)).clip(RoundedCornerShape(DockRadius - ArtInset)).background(Color.White.copy(.07f)).trackLink(onCover, "Abrir origen de la reproducción")) {
                    LibraryArt(now.artwork, Modifier.fillMaxSize(), rounded = false)
                }
                if (showText) Column(Modifier.weight(1f, fill = false)) {
                    Text(now.title.ifBlank { "Oto" }, style = OtoType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (now.buffering) Text("Preparando…", style = OtoType.rowSub, color = dim)
                    else TrackArtists(now, dim, onArtist)
                }
                if (now.id != null && showText) SaveButton(saved, accent, onSave)
            }
            Row(Modifier.width(center), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                if (showModes) ToggleDockButton(Icons.Rounded.Shuffle, "Aleatorio", shuffle, accent, onShuffle)
                DockButton(Icons.Rounded.SkipPrevious, "Anterior", Color.White.copy(.9f), size = 44.dp, onClick = onPrev)
                DockPlay(now.playing, accent, onToggle)
                DockButton(Icons.Rounded.SkipNext, "Siguiente", Color.White.copy(.9f), size = 44.dp, onClick = onNext)
                if (showModes) ToggleDockButton(loopIcon, "Repetir", loopMode != LoopMode.Off, accent, onLoop)
            }
            Row(Modifier.width(side), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End)) {
                if (showLyrics) ToggleDockButton(MobileIcons.lyrics, "Letra (Ctrl+L)", lyricsOpen, accent, onLyrics)
                val volumePreview = remember { mutableStateOf<Float?>(null) }
                val shownVolume = volumePreview.value ?: volume
                DockButton(when { shownVolume <= 0f -> Icons.Rounded.VolumeOff; shownVolume < .5f -> Icons.Rounded.VolumeDown; else -> Icons.Rounded.VolumeUp },
                    if (volume <= 0f) "Activar sonido" else "Silenciar", dim, onClick = onMute)
                if (showVolumeSlider) {
                    DockSlider(shownVolume, Modifier.widthIn(min = 56.dp, max = 96.dp).weight(1f, fill = false), "Volumen", volumePreview, accent = accent, onCommit = onVolume)
                    VolumePercentage(shownVolume, Modifier.width(40.dp))
                }
                if (!mini) DockButton(Icons.Rounded.PictureInPictureAlt, "Mini reproductor (Ctrl+Mayús+M)", dim, onClick = onMini)
            }
        }
        // La barra de tiempo va por el borde de abajo del dock, con los tiempos encima de sus extremos.
        if (!mini || w >= 220.dp) DockProgress(now.id, now.durationMs, position, drawing, nextMix, accent, hovered, showTimes,
            Modifier.align(Alignment.BottomCenter).padding(end = if (mini) 24.dp else 0.dp), onSeek)
        // En el mini, los botones de la ventana viven en una franja propia del borde derecho
        // y solo aparecen con el puntero (o el foco) dentro del dock: nunca tapan los controles.
        if (mini) {
            val extras by animateFloatAsState(if (hovered || dockFocused) 1f else 0f, tween(160), label = "extrasMini")
            val glyphSize = if (LocalDesktopUpdate.current?.release != null && customFrame) 14.dp else 18.dp
            Column(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).fillMaxHeight().width(24.dp).padding(top = 1.dp, bottom = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                DesktopUpdateButton(accent, 18.dp)
                Column(Modifier.weight(1f).graphicsLayer { alpha = extras; translationX = (1f - extras) * 6f },
                    verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                    if (extras > 0f) {
                        WindowGlyph(Icons.Rounded.OpenInFull, "Abrir Oto", true, accent, currentMini, glyphSize)
                        WindowGlyph(if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin, if (pinned) "Dejar de fijar encima" else "Fijar encima de todo",
                            true, accent, onPin, glyphSize, tint = if (pinned) accent else null)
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
    }
}

@Composable
private fun DockProgress(trackId: String?, duration: Long, clock: StateFlow<Long>, drawing: Boolean,
    mix: DesktopPlayerConnection.NextMix?, accent: Color, hovered: Boolean, showTimes: Boolean, modifier: Modifier, onSeek: (Long) -> Unit) {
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
                    value = pos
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
            DockSlider(fraction, Modifier.weight(1f).offset(y = (-3).dp * raised)
                .onFocusChanged { focused = it.hasFocus },
                "Posición", previewState, mark, accent = accent, edge = true,
                onCommit = { onSeek((it * duration).toLong()) })
        } else Spacer(Modifier.weight(1f))
        if (showTimes && duration > 0) Box(Modifier.width(38.dp).align(Alignment.CenterVertically), contentAlignment = Alignment.CenterEnd) { DockTime(duration / 1000) }
    }
}

@Composable
private fun DockSlider(value: Float, modifier: Modifier, label: String, preview: MutableState<Float?>,
    mix: MixMark? = null, accent: Color = Color.White, edge: Boolean = false, onCommit: (Float) -> Unit) {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    FineSlider(value, { preview.value = it }, modifier.onKeyEvent { event ->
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
        onFinish = { preview.value?.let(onCommit); preview.value = null }, mix = mix, activeColor = accent, bottomAligned = edge)
}

@Composable
private fun DockTime(seconds: Long) {
    Text(remember(seconds) { "%d:%02d".format(seconds / 60, seconds % 60) },
        style = OtoType.rowSub.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"), color = Color.White.copy(.75f), maxLines = 1)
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
