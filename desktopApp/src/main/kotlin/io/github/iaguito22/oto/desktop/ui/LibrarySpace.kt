package io.github.iaguito22.oto.desktop.ui

import io.github.iaguito22.oto.topShelf
import io.github.iaguito22.oto.djCardSubtitle
import io.github.iaguito22.oto.songCount
import io.github.iaguito22.oto.reorderedIds
import io.github.iaguito22.oto.spotsOf
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.spring
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import kotlin.math.roundToInt
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjReaction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.metrolist.innertube.models.*
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.account.*
import io.github.iaguito22.oto.desktop.BrowserLogin
import io.github.iaguito22.oto.desktop.DesktopSearchField
import io.github.iaguito22.oto.desktop.LocalWindowTooltipEpoch
import io.github.iaguito22.oto.desktop.WindowWorkTrace
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.desktop.playback.*
import io.github.iaguito22.oto.playback.CollectionPlayback
import io.github.iaguito22.oto.playback.collectionPlayback
import io.github.iaguito22.oto.playback.toggleCollection
import io.github.iaguito22.oto.importer.ImportState
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.ui.menu.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

internal data class LibraryJump(val version:Int=0,val item:YTItem?=null,val local:String?=null,val artistId:String?=null,val artistName:String="")

/** Las opciones de una lista o carpeta, para abrirlas también desde el panel izquierdo. Las pone [LibrarySpace], que tiene sus diálogos. */
internal class LibraryMenus {
    @Volatile var items: (Shelved) -> List<ContextMenuItem> = { emptyList() }
    val open: (Shelved) -> List<ContextMenuItem> = { items(it) }
}

internal val LocalFloatingDockInset = staticCompositionLocalOf { 0.dp }

private data class LibraryEdit(val kind:String,val id:String="",val value:String="")

private data class LibraryDestination(
    val key: String,
    val depth: Int,
    val section: String,
    val preferences: String?,
    val menu: MenuState,
    val recents: Boolean,
    val dj: Boolean,
    val recap: Boolean,
    val smart: LocalPlaylist?,
    val list: LocalPlaylist?,
    val folder: String?,
)

internal val EmbeddedLibrarySidePadding = 28.dp
// En «Una ventana», la primera fila de cada panel queda centrada a 32 dp del borde, como «Tu biblioteca» y la cola.
internal val EmbeddedLibraryTopPadding = 14.dp
// El botón de volver, de 34 dp, también queda centrado a 32 dp del borde izquierdo: 15 dp de aire arriba y al lado.
internal val EmbeddedBackOutset = EmbeddedLibrarySidePadding - 15.dp
// Hueco sobre la cuadrícula de «Tu música» para que la tarjeta que se eleva al pasar el ratón no se recorte.
private val LibraryGridLift = 8.dp
private const val SMART_HISTORY_COOLDOWN_MS = 5 * 60_000L

/** Biblioteca de escritorio: navegación lateral y un lienzo que cambia entre colección, búsqueda y escucha. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun LibrarySpace(player:DesktopPlayerConnection,prefs:Prefs,menu:MenuController,importer:Importer,
    account:Account,cloud:Cloud,login:BrowserLogin,downloads:DesktopDownloads,palette:ArtworkPalette,onSave:(Heard)->Unit,onDevices:()->Unit,navigation:Pair<Int,Int> = 0 to 0,jump:LibraryJump=LibraryJump(),artworkBackground:Boolean=false,onArtworkBackground:(Boolean)->Unit={},onAccountFromMobile:()->Unit={},floatingPanel:Boolean=false,backdropOpacity:Float=1f,onBackdropOpacity:(Float)->Unit={},onSource:()->Unit={},shortcut:String="CTRL + ALT + O",shortcutIssue:String?=null,onShortcut:(String)->Unit={},playerVisible:Boolean=false,remoteLink:io.github.iaguito22.oto.remote.LocalLink?=null,following:io.github.iaguito22.oto.playback.NowPlaying?=null,showVolume:Boolean=true,embedded:Boolean=false,onEmbeddedSearch:()->Unit={},onEmbeddedLocation:(Int,String?)->Unit={ _,_ -> },
    embeddedBack:Int=0,embeddedRecents:Boolean=false,onEmbeddedRecentsDismiss:()->Unit={},onEmbeddedRecentsFocus:(Boolean)->Unit={},onQuit:(()->Unit)?=null,
    searchRequested: Boolean = false, onSearchRequested: () -> Unit = {},
    embeddedGridWidth:(()->Dp)?=null, menus:LibraryMenus?=null, notices:SnackbarHostState?=null) {
    val lists by prefs.playlists.collectAsState(initial=emptyList())
    val liked by prefs.likedList.collectAsState(initial=LocalPlaylist(LIKED_ID,"Me gusta",emptyList()))
    val history by prefs.history.collectAsState(initial=emptyList())
    val followed by prefs.followed.collectAsState(initial=emptyList())
    val folders by prefs.folders.collectAsState(initial=emptySet())
    val pinned by prefs.pinned.collectAsState(initial=emptySet())
    val wanted by prefs.downloadLists.collectAsState(initial=emptySet())
    val state by menu.state.collectAsState()
    val np by player.state.collectAsState()
    val source by player.source.collectAsState()
    val flipped by prefs.sortFlipped.collectAsState(initial=emptySet())
    val coverBeat by prefs.coverBeat.collectAsState(initial=true)
    val pulse=if(embedded || playerVisible) remember { mutableFloatStateOf(0f) } else rememberCoverPulse(np.playing,coverBeat,player::beat)
    val qualityPlaying by player.currentQuality.collectAsState()
    val session by account.session.collectAsState()
    val cloudState by cloud.state.collectAsState()
    val importState by importer.state.collectAsState()
    // Los demás flujos empiezan vacíos: solo este sabe si ya se ha leído el perfil. Hasta entonces, null.
    val untouched by remember(prefs) { nothingSaved(prefs) }.collectAsState(initial=null)
    val volume by player.volume.collectAsState()
    var volumeMenu by remember { mutableStateOf(false) }
    val djActive by player.djActive.collectAsState()
    val djMode by player.djMode.collectAsState()
    val scope=rememberCoroutineScope()
    // En «Una ventana» los avisos salen en el de la ventana: también se ven con la letra delante.
    val snackbar=notices ?: remember {SnackbarHostState()}
    val searchFocus=remember {FocusRequester()}
    val windowFocused = searchRequested && androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    var requestedInitialFocus by remember { mutableStateOf(false) }
    LaunchedEffect(searchRequested, windowFocused) {
        if (embedded) return@LaunchedEffect
        if (searchRequested && windowFocused) {
            withFrameNanos { }
            WindowWorkTrace.measure("biblioteca/foco") { searchFocus.requestFocus() }
            requestedInitialFocus = true
            onSearchRequested()
        } else if (!searchRequested && !requestedInitialFocus) {
            kotlinx.coroutines.delay(120)
            WindowWorkTrace.measure("biblioteca/foco") { searchFocus.requestFocus() }
            requestedInitialFocus = true
        }
    }
    var section by remember {mutableStateOf("Tu música")}
    var preferencesPages by remember { mutableStateOf<List<String>>(emptyList()) }
    val preferencesPage = preferencesPages.lastOrNull()
    // «Extras», dentro de Ajustes. En «Una ventana» trae su propia cabecera y la de Ajustes se quita: un solo botón de volver.
    var extras by remember { mutableStateOf(false) }
    val libraryScrollState = rememberSaveableStateHolder()
    var recentRowsHaveFocus by remember { mutableStateOf(false) }
    var local by remember {mutableStateOf<String?>(null)}
    var folder by remember {mutableStateOf<String?>(null)}
    var editor by remember {mutableStateOf<LibraryEdit?>(null)}
    var moveList by remember {mutableStateOf<LocalPlaylist?>(null)}
    var deleting by remember {mutableStateOf<LocalPlaylist?>(null)}
    var newMenu by remember {mutableStateOf(false)}
    val libraryKv=remember { OtoDirs.keyValue("desktop_library") }
    var cardSize by remember { mutableStateOf(libraryKv.getString("card_size")?.toIntOrNull()?.coerceIn(0,2) ?: 1) }
    var sizeMenu by remember { mutableStateOf(false) }
    val spots by prefs.spots.collectAsState(initial=mapOf("dj" to 0,LIKED_ID to 1))
    var filling by remember {mutableStateOf<String?>(null)}
    // Lo buscado hace poco (compartido con la lógica del móvil): sale al pulsar el buscador vacío.
    val memory=remember { MenuMemory.of() }
    val recents by memory.recents.collectAsState(initial=null)
    var recentsOpen by remember {mutableStateOf(false)}
    // Pulsar una fila del historial quita el foco al buscador: no cerrar la lista hasta soltar, o el clic se pierde.
    var pressingRecents by remember {mutableStateOf(false)}
    var searchHasFocus by remember {mutableStateOf(false)}
    val focusManager=androidx.compose.ui.platform.LocalFocusManager.current
    fun rememberSearch(item: YTItem?) {
        val q = menu.state.value.query
        scope.launch { memory.rememberSearch(q, item) }
    }
    // «Hecho con lo tuyo»: se rehacen con tus listas, Me gusta y lo oído, sin esperar a YouTube.
    var smart by remember {mutableStateOf<List<LocalPlaylist>>(emptyList())}
    var smartOpen by remember {mutableStateOf<LocalPlaylist?>(null)}
    // «Tu resumen»: lo escuchado en este ordenador (ver Recap).
    var recap by remember {mutableStateOf<io.github.iaguito22.oto.dj.Recap?>(null)}
    var recapOpen by remember {mutableStateOf(false)}
    var djOpen by remember {mutableStateOf(false)}
    // «Hecho con lo tuyo»: se rehacen con tus listas, Me gusta y el día; no se recalculan en cada canción de history
    // fuera de Explorar (y dentro, con enfriamiento de 5 min si solo cambia el historial).
    val currentDay = System.currentTimeMillis() / io.github.iaguito22.oto.dj.DAY
    val onExplore = section == "Explorar" && preferencesPage == null
    val historyPresent = history.isNotEmpty()
    val latestHistory by rememberUpdatedState(history)
    var smartHistoryDirty by remember { mutableStateOf(false) }
    var smartLastDataKey by remember { mutableStateOf<Triple<List<LocalPlaylist>, LocalPlaylist, Long>?>(null) }
    var smartLastAtMs by remember { mutableLongStateOf(0L) }
    var smartHistoryTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(history) {
        if (smartLastDataKey == null) return@LaunchedEffect
        smartHistoryDirty = true
        val now = System.currentTimeMillis()
        val dayChanged = smartLastDataKey!!.third != now / io.github.iaguito22.oto.dj.DAY
        if (onExplore && (dayChanged || now - smartLastAtMs >= SMART_HISTORY_COOLDOWN_MS)) {
            smartHistoryTick++
        }
    }
    LaunchedEffect(lists, liked, currentDay, historyPresent, onExplore, smartHistoryTick) {
        val dataKey = Triple(lists, liked, currentDay)
        val dataChanged = smartLastDataKey != dataKey
        if (!onExplore) {
            if (smartLastDataKey != null && dataChanged) smartHistoryDirty = true
            return@LaunchedEffect
        }
        if (!dataChanged && !smartHistoryDirty && smart.isNotEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        val now = System.currentTimeMillis()
        val plays = player.allPlays()
        val currentHistory = latestHistory
        smart = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { io.github.iaguito22.oto.dj.Smart.lists(lists, liked.songs, currentHistory, plays, now) }
                .getOrDefault(emptyList())
        }
        recap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { io.github.iaguito22.oto.dj.Recap.of(plays) }.getOrNull()
        }
        smartLastDataKey = Triple(lists, liked, now / io.github.iaguito22.oto.dj.DAY)
        smartHistoryDirty = false
        smartLastAtMs = now
    }
    fun home(name:String) {
        if (name == "Ajustes") extras = false
        preferencesPages = emptyList()
        section=name;local=null;folder=null;smartOpen=null;recapOpen=false;djOpen=false;recentsOpen=false;menu.onQuery("")
        while(menu.state.value.pages.isNotEmpty())menu.closeDetail()
    }
    fun openPreferences(name: String) {
        if (!embedded) { home(name); return }
        if (name == "Ajustes") extras = false
        val existing = preferencesPages.indexOf(name)
        preferencesPages = if (existing >= 0) preferencesPages.take(existing + 1) else preferencesPages + name
    }
    fun openFolder(name: String) { home("Tu música"); folder = name }
    LaunchedEffect(navigation.first) {
        if (navigation.first > 0) when(navigation.second) {
            1 -> home("Explorar")
            2 -> home("Recientes")
            3 -> home("Descargas")
            4 -> openPreferences("Ajustes")
            5 -> openPreferences("Cuenta")
            6 -> { home("Tu música"); djOpen = true }
            else -> home("Tu música")
        }
    }
    // En una ventana la búsqueda externa y los recientes sustituyen la vista que estaba delante.
    LaunchedEffect(state.query, embeddedRecents) {
        if (embedded && (state.query.isNotBlank() || embeddedRecents)) {
            preferencesPages = emptyList()
            if (state.query.isNotBlank()) { local=null; smartOpen=null; djOpen=false; recapOpen=false }
        }
    }
    LaunchedEffect(jump.version) { if(jump.version>0) { home("Tu música"); when { jump.item!=null -> menu.open(jump.item); jump.local==DOWNLOADS_ID -> home("Descargas"); jump.local?.startsWith(FOLDER_PREFIX)==true -> folder=jump.local.removePrefix(FOLDER_PREFIX); jump.local!=null -> local=jump.local; jump.artistId!=null -> menu.openArtist(jump.artistId,jump.artistName) } } }
    LaunchedEffect(embeddedBack) {
        if (embeddedBack > 0) when {
            preferencesPage == "Ajustes" && extras -> extras = false
            preferencesPages.isNotEmpty() -> preferencesPages = preferencesPages.dropLast(1)
            state.query.isNotBlank() -> menu.onQuery("")
            state.pages.isNotEmpty() -> menu.closeDetail()
            djOpen -> djOpen = false
            recapOpen -> recapOpen = false
            smartOpen != null -> smartOpen = null
            local != null -> local = null
            folder != null -> folder = null
            else -> home("Tu música")
        }
    }
    LaunchedEffect(embedded, section, preferencesPage, local, state.query, state.pages, folder, smartOpen, recapOpen, djOpen) {
        if (embedded) {
            val index = when {
                preferencesPage == "Ajustes" -> 4
                preferencesPage == "Cuenta" -> 5
                preferencesPage != null -> -1
                state.query.isNotBlank() || state.pages.isNotEmpty() || folder != null -> -1
                djOpen -> 6
                section == "Explorar" -> 1
                section == "Recientes" -> 2
                section == "Descargas" -> 3
                section == "Ajustes" -> 4
                section == "Cuenta" -> 5
                section == "Tu música" -> 0
                else -> -1
            }
            // Una carpeta abierta también cuenta, para marcarla en el panel izquierdo.
            onEmbeddedLocation(index, (local ?: folder?.let { FOLDER_PREFIX + it }).takeIf { preferencesPage == null })
        }
    }
    @Composable fun PreferencesContent(page: String) {
        when (page) {
            "Ajustes" -> SettingsSpace(prefs, player, palette, session, importState, artworkBackground, onArtworkBackground,
                backdropOpacity, onBackdropOpacity, shortcut, shortcutIssue, onShortcut,
                onAccount = { openPreferences("Cuenta") }, onImport = { openPreferences("Importar") }, onQuit = onQuit,
                onImportYouTube = { openPreferences(IMPORT_YOUTUBE) }, sessionLocked = account.locked.collectAsState().value,
                extras = extras, onExtras = { extras = it })
            "Cuenta" -> AccountPane(prefs, account, cloud, login, session, cloudState, palette, onAccountFromMobile)
            "Importar" -> ImportPane(importer, prefs, palette, { home("Tu música") })
            IMPORT_YOUTUBE -> ImportPane(importer, prefs, palette, { home("Tu música") }, youtube = true)
        }
    }
    fun findMusic() { if(embedded)onEmbeddedSearch() else searchFocus.requestFocus() }
    // El DJ, el resumen y «Hecho con lo tuyo» van por delante de las páginas: al abrir algo se cierran.
    fun openItem(item:YTItem) {if(item is SongItem)player.play(item) else {local=null;djOpen=false;recapOpen=false;smartOpen=null;menu.onQuery("");menu.open(item)}}
    var collectionLoad by remember { mutableStateOf<Job?>(null) }
    fun playRemoteCollection(item: YTItem) {
        collectionLoad?.cancel()
        if (player.toggleCollection(item = item)) return
        val previous = player.source.value
        val trackId = player.state.value.id
        collectionLoad = scope.launch {
            val songs = menu.songsOf(item)
            if (player.source.value != previous || player.state.value.id != trackId) return@launch
            if (songs == null) snackbar.showSnackbar("No se pudieron cargar las canciones de ${item.title}")
            else player.playAll(songs, null, item)
        }
    }
    @Composable fun RemoteCard(item: YTItem, width: Dp) {
        val subtitle = if (item is SongItem) item.artists.joinToString { it.name } else ""
        val onPlay = if (item is AlbumItem || item is PlaylistItem) ({ playRemoteCollection(item) }) else null
        LibraryCard(item.title, subtitle, item.thumbnail, Modifier.width(width),
            playback = collectionPlayback(source, np.id, np.playing, item = item), onPlay = onPlay, sizeHint = width) { openItem(item) }
    }
    fun localPlayback(id: String) = collectionPlayback(source, np.id, np.playing, localId = id)
    fun playLocalCollection(list: LocalPlaylist) {
        collectionLoad?.cancel()
        if (player.toggleCollection(localId = list.id)) return
        player.playShown(list, flipped)
    }
    fun openArtist(id:String,name:String) {home("Tu música");menu.openArtist(id,name)}
    val songActions=rememberSongActions(player,prefs,onSave,::openArtist)
    /** Toda la carpeta seguida, como una lista (igual que el móvil). */
    fun playFolder(name:String,inside:List<LocalPlaylist>) = player.playLocal(LocalPlaylist(FOLDER_PREFIX+name,name,inside.flatMap{it.songs}.distinctBy{it.id}),null,false)
    fun folderMenu(name:String)=listOf(
        ContextMenuItem(if("d:$name" in pinned)"Quitar de arriba" else "Fijar arriba") {scope.launch {prefs.togglePin("d:$name")}},
        ContextMenuItem("Añadir o quitar listas") {filling=name},
        ContextMenuItem("Cambiar el nombre") {editor=LibraryEdit("renameFolder",name,name)},
        ContextMenuItem("Deshacer la carpeta") {scope.launch { val gone=prefs.ungroup(name);if(folder==name)folder=null;if(snackbar.offerUndo("Carpeta deshecha"))prefs.regroup(gone) }},
    )
    fun listMenu(list:LocalPlaylist)=listOf(
        ContextMenuItem("Reproducir") {player.playShown(list,flipped)},
        ContextMenuItem(if(list.id in pinned)"Quitar de arriba" else "Fijar arriba") {scope.launch {prefs.togglePin(list.id)}},
        ContextMenuItem("Cambiar el nombre") {editor=LibraryEdit("rename",list.id,list.name)},
        ContextMenuItem("Mover a carpeta…") {moveList=list},
        ContextMenuItem(if(list.id in wanted)"Quitar la descarga" else "Descargar") {scope.launch {prefs.setDownloadList(list.id,list.id !in wanted)}},
        ContextMenuItem("Eliminar lista…") {deleting=list}
    )
    fun likedMenu()=listOf(ContextMenuItem(if(LIKED_ID in wanted) "Quitar la descarga" else "Descargar") {scope.launch { prefs.setDownloadList(LIKED_ID,LIKED_ID !in wanted) }})
    if(menus!=null) SideEffect { menus.items={ e -> when { e.special==LIKED_ID->likedMenu();e.folder!=null->folderMenu(e.folder);e.special==null->e.lists.firstOrNull()?.let(::listMenu).orEmpty();else->emptyList() } } }
    LibraryFrame(embedded) { wide->
        Row(Modifier.fillMaxSize()) {
            if(!embedded) Column(Modifier.width(if(wide)176.dp else 62.dp).fillMaxHeight().padding(horizontal=12.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(wide) Spacer(Modifier.height(58.dp))
                listOf("Tu música" to MobileIcons.libraryMusic,"Explorar" to Icons.Rounded.Explore,"Recientes" to MobileIcons.history,"Descargas" to MobileIcons.download).forEach { (name,icon) ->
                    LibraryNavigation(name,icon,wide,section==name) { home(name) }
                }
                Spacer(Modifier.weight(1f))
                // Dirección del último salto: anterior desliza hacia la derecha, siguiente hacia la izquierda.
                var miniDirection by remember { mutableIntStateOf(1) }
                var miniStamp by remember { mutableIntStateOf(0) }
                LaunchedEffect(miniStamp) { kotlinx.coroutines.delay(1500); miniDirection=1 }
                // Lo que suena en el móvil conectado: solo cambia con la canción o la pausa, no con cada posición.
                // Se decide en RemoteMirror, igual que para la ventana del reproductor y la bandeja.
                val rn=following
                fun remoteAction(action:String) { val link=remoteLink ?: return; scope.launch {
                    runCatching { link.command(org.json.JSONObject().put("action",action)) }.onFailure { snackbar.showSnackbar("No se pudo controlar el móvil") }
                } }
                val miniSong=if(rn!=null) MiniSong(rn.id,rn.artwork,rn.title,rn.artist) else MiniSong(np.id,np.artwork,np.title,np.artist)
                val miniPlaying=rn?.playing ?: np.playing
                val miniToggle={ if(rn!=null) remoteAction("toggle") else player.toggle() }
                val miniOpen={ if(rn!=null) onDevices() else onSource() }
                fun skipMini(d:Int) { miniDirection=d; miniStamp++; if(rn!=null) remoteAction(if(d<0) "previous" else "next") else if(d<0) player.previous() else player.next() }
                // Con la ventana del reproductor abierta, el mini reproductor sobraría (también muestra lo del móvil).
                androidx.compose.animation.AnimatedVisibility((rn!=null || np.id!=null) && !playerVisible,
                    enter=fadeIn(tween(220))+androidx.compose.animation.expandVertically(spring(dampingRatio=.8f,stiffness=380f),expandFrom=Alignment.Bottom),
                    exit=fadeOut(tween(160))+androidx.compose.animation.shrinkVertically(tween(220),shrinkTowards=Alignment.Bottom)) {
                    if(wide) {
                        Column(Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                            MiniSongSwap(miniSong,miniDirection) { song ->
                                Row(Modifier.fillMaxWidth().clip(RowShape).clickable(onClick=miniOpen),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)) {
                                    LibraryArt(song.artwork,Modifier.size(40.dp).graphicsLayer { val s=1f+.022f*pulse.value;scaleX=s;scaleY=s })
                                    Column(Modifier.weight(1f)) {
                                        Text(song.title,Modifier.steadyLine(OtoType.rowTitle),style=OtoType.rowTitle,maxLines=1,overflow=TextOverflow.Ellipsis)
                                        // El artista llega un instante después que el título.
                                        Text(song.artist,style=OtoType.rowSub,color=Color.White.copy(alpha=.45f),maxLines=1,overflow=TextOverflow.Ellipsis,
                                            modifier=Modifier.animateEnterExit(enter=fadeIn(tween(260,delayMillis=70))+androidx.compose.animation.slideInHorizontally(Motion.slide()){ miniDirection*it/6 },exit=fadeOut(tween(120))).steadyLine(OtoType.rowSub))
                                    }
                                }
                            }
                            val qualityText=if(rn!=null) (if(rn.buffering) "En el móvil · preparando…" else "Sonando en el móvil") else qualityPlaying?.let { q -> listOfNotNull(q.codec.uppercase(),q.bitrate?.let { "${(it+500)/1000} kbps" },q.sampleRate?.let { if(it%1000==0) "${it/1000} kHz" else "${it/1000f} kHz" }).joinToString(" · ") } ?: if(np.buffering) "Preparando audio…" else "Calidad no disponible"
                            // Siempre en una línea: si no cabe, la letra se reduce un poco hasta caber.
                            AnimatedContent(qualityText,transitionSpec={ fadeIn(tween(260,delayMillis=60)) togetherWith fadeOut(tween(140)) },label="calidad") { text ->
                                var qualitySize by remember(text) { mutableStateOf(11.5f) }
                                Text(text,style=OtoType.rowSub.copy(fontSize=androidx.compose.ui.unit.TextUnit(qualitySize,androidx.compose.ui.unit.TextUnitType.Sp),lineHeight=androidx.compose.ui.unit.TextUnit(qualitySize+4f,androidx.compose.ui.unit.TextUnitType.Sp)),
                                    color=Color.White.copy(alpha=.38f),maxLines=1,softWrap=false,
                                    onTextLayout={ if(it.hasVisualOverflow && qualitySize>8.5f) qualitySize-=.5f })
                            }
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
                                KickAction(MobileIcons.skipPrevious,"Anterior",-1) { skipMini(-1) }
                                MinimalPlayback(miniPlaying,miniToggle,controlSize=36.dp,enabled=miniSong.id!=null)
                                KickAction(MobileIcons.skipNext,"Siguiente",1) { skipMini(1) }
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally) {
                            MiniSongSwap(miniSong,miniDirection) { song ->
                                LibraryArt(song.artwork,Modifier.size(36.dp).graphicsLayer { val s=1f+.022f*pulse.value;scaleX=s;scaleY=s }.clickable(onClick=miniOpen))
                            }
                            MinimalPlayback(miniPlaying,miniToggle,controlSize=36.dp,enabled=miniSong.id!=null)
                        }
                    }
                }
                if(!showVolume) Unit
                else if(wide) {
                    Column(verticalArrangement=Arrangement.spacedBy((-7).dp)) {
                    FineSlider(volume,player::setVolume,Modifier.padding(horizontal=8.dp),label="Volumen")
                    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp,"Volumen",Modifier.size(18.dp),tint=Color.White.copy(alpha=.55f))
                        Spacer(Modifier.weight(1f))
                        VolumePercentage(volume, always = true)
                    }
                    }
                } else Box {
                    HoverAction(Icons.AutoMirrored.Rounded.VolumeUp,"Volumen",onClick={volumeMenu=true})
                    LibraryDropdownMenu(volumeMenu,{volumeMenu=false},shape=RoundedCornerShape(18.dp),modifier=Modifier.width(190.dp)) {
                        Column(Modifier.padding(horizontal=16.dp,vertical=8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Volumen", style = OtoType.rowSub)
                                VolumePercentage(volume, always = true)
                            }
                            FineSlider(volume, player::setVolume, label = "Volumen")
                        }
                    }
                }
                LibraryNavigation("Ajustes",MobileIcons.settings,wide,section=="Ajustes") { home("Ajustes") }
            }
            val libraryPadding = if (embedded) Modifier else Modifier.padding(start=16.dp,end=28.dp,top=18.dp,bottom=12.dp)
            Column(Modifier.weight(1f).fillMaxHeight().then(libraryPadding),verticalArrangement=Arrangement.spacedBy(20.dp)) {
                // Dispositivos junto al buscador, pero fuera de él.
                if(!embedded) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Row(Modifier.weight(1f).height(48.dp).clip(CircleShape).background(Color.White.copy(alpha=.045f)).padding(start=16.dp,end=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Icon(MobileIcons.search,null,Modifier.size(18.dp),tint=Color.White.copy(alpha=.35f))
                    DesktopSearchField(state.query, { menu.onQuery(it); local = null; smartOpen = null },
                        Modifier.weight(1f).onFocusChanged {
                            searchHasFocus = it.isFocused
                            if (it.isFocused) menu.warmUpSearch()
                            if (!it.isFocused && !pressingRecents) recentsOpen = false
                        }.focusRequester(searchFocus).onPointerEvent(PointerEventType.Press) { recentsOpen = true }
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                                    recentsOpen = false
                                    menu.onQuery("")
                                    focusManager.clearFocus()
                                    true
                                } else if (event.type == KeyEventType.KeyDown && (event.key == Key.Enter || event.key == Key.NumPadEnter)) {
                                    menu.searchNow()
                                    true
                                } else false
                            },
                        textStyle = OtoType.body.copy(color = Color.White), cursorBrush = SolidColor(Color.White),
                        decorationBox = { field ->
                            if (state.query.isBlank()) Text("Buscar canciones, artistas o listas", style = OtoType.body, color = Color.White.copy(alpha = .36f))
                            field()
                        })
                    if(state.query.isNotBlank())IconButton(onClick={menu.onQuery("")}){Icon(MobileIcons.close,"Limpiar búsqueda",Modifier.size(17.dp))}
                }
                Box(Modifier.size(48.dp),contentAlignment=Alignment.Center) {
                    HoverAction(Icons.Rounded.Devices,"Dispositivos",onClick=onDevices,tint=Color.White.copy(alpha=.55f))
                }
                }
                val panelModifier = if(floatingPanel) Modifier.clip(RoundedCornerShape(20.dp)).background(Color(0xFF171A18).copy(alpha=.35f)).padding(16.dp) else Modifier
                Column(Modifier.weight(1f).fillMaxWidth().then(panelModifier),verticalArrangement=Arrangement.spacedBy(20.dp)) {
                val selected=(if(local==LIKED_ID)liked else lists.firstOrNull{it.id==local})
                val showRecents=preferencesPage==null && (recentsOpen || embedded && embeddedRecents) && state.query.isBlank()
                val (routeKey, depth) = when {
                    !embedded -> section to 0
                    preferencesPage != null -> "preferences:$preferencesPage" to (4 + preferencesPages.size)
                    showRecents -> "recentSearches" to 1
                    state.query.isNotBlank() -> "search" to 1
                    djOpen -> "dj" to 1
                    recapOpen -> "recap" to 1
                    smartOpen != null -> "smart:${smartOpen?.id}" to 2
                    selected != null -> "list:${selected.id}" to 2
                    state.pages.isNotEmpty() -> {
                        val item = (state.pages.lastOrNull() as? Page.Remote)?.item
                        "remote:${item?.javaClass?.simpleName}:${item?.id}" to (1 + state.pages.size)
                    }
                    folder != null -> "folder:$folder" to 1
                    else -> "section:$section" to 0
                }
                val destination = LibraryDestination(routeKey, depth, section, preferencesPage, state, showRecents,
                    djOpen, recapOpen, smartOpen, selected, folder)
                val travel = with(LocalDensity.current) { 14.dp.roundToPx() }
                AnimatedContent(destination, Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                    contentKey = { it.key }, transitionSpec = {
                        if (embedded) {
                            val direction = if (targetState.depth < initialState.depth) -1 else 1
                            (fadeIn(tween(110)) + slideInVertically(spring(.72f, 900f)) { direction * travel })
                                .togetherWith(fadeOut(tween(60)) + slideOutVertically(tween(80)) { -direction * travel / 2 })
                        } else {
                            (fadeIn(tween(130)) + slideInVertically(spring(dampingRatio=.78f,stiffness=650f)) { it / 8 }) togetherWith
                                (fadeOut(tween(80)) + slideOutVertically(tween(110)) { -it / 12 })
                        }
                    }, label = "libraryDestination") { screen ->
                val state = screen.menu
                val page = state.pages.lastOrNull() as? Page.Remote
                val remoteSongs = page?.songs
                val selected = screen.list
                val preferencesPage = screen.preferences
                val animatedSection = preferencesPage ?: screen.section
                val showRecents = screen.recents
                val immersiveArtist = embedded && screen.key.startsWith("remote:") && page?.item is ArtistItem
                val pagePadding = if (embedded) Modifier.padding(start=if(immersiveArtist)0.dp else EmbeddedLibrarySidePadding,
                    end=if(immersiveArtist)0.dp else EmbeddedLibrarySidePadding, top=if(immersiveArtist)0.dp else EmbeddedLibraryTopPadding,bottom=12.dp) else Modifier
                // Portada de «Tu música»: la cuadrícula ya deja LibraryGridLift arriba. En «Una ventana» el título va más pegado;
                // en el modo modular el hueco total sigue siendo de 20 dp.
                val libraryHome = preferencesPage==null && screen.section=="Tu música" && selected==null && page==null && state.query.isBlank() &&
                    screen.folder==null && screen.smart==null && !screen.recap && !screen.dj && !showRecents
                Column(Modifier.fillMaxSize().then(pagePadding).focusProperties {
                    onEnter = { if (screen.key != destination.key) cancelFocusChange() }
                }.focusGroup(), verticalArrangement = Arrangement.spacedBy(if (embedded && (preferencesPage != null || screen.section == "Descargas" || screen.folder != null)) 10.dp else if (!libraryHome) 20.dp else if (embedded) 4.dp else 12.dp)) {
                val title=preferencesPage ?: when {
                    state.query.isNotBlank()->"Resultados";page!=null->page.item.title;selected!=null->selected.name
                    else->screen.folder ?: screen.section
                }
                val backAction: (() -> Unit)? = when {
                    embedded && preferencesPage != null -> ({ preferencesPages = preferencesPages.dropLast(1) })
                    preferencesPage != null || selected != null || screen.smart != null || screen.recap || screen.dj || showRecents -> null
                    screen.folder != null && page == null && state.query.isBlank() -> ({ folder = null })
                    page != null && page.item !is ArtistItem && page.item !is AlbumItem && page.item !is PlaylistItem && state.query.isBlank() -> ({ menu.closeDetail() })
                    embedded && screen.section == "Descargas" && state.query.isBlank() && page == null -> ({ home("Tu música") })
                    else -> null
                }
                // Ajustes, Cuenta, Importar, Descargas y carpetas: volver y título en una sola línea, para que lo útil empiece arriba.
                val compactTitle = embedded && (preferencesPage != null || backAction != null)
                if (backAction != null && !compactTitle) BackButton(onClick = backAction)
                if(!(embedded && preferencesPage=="Ajustes" && extras) && !(embedded && preferencesPage==null && (state.query.isNotBlank() || screen.section=="Explorar" && page==null)) && (preferencesPage!=null || selected==null && screen.smart==null && !screen.recap && !screen.dj && !showRecents && page?.item !is ArtistItem && page?.item !is AlbumItem && page?.item !is PlaylistItem)) Row(Modifier.fillMaxWidth().then(if(compactTitle) Modifier.height(BackRowHeight) else Modifier),verticalAlignment=Alignment.CenterVertically) {
                    if (compactTitle && backAction != null) {
                        BackButton(onClick = backAction)
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(title,style=if(compactTitle) OtoType.title else OtoType.display,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f).steadyLine(if(compactTitle) OtoType.title else OtoType.display))
                    if(preferencesPage==null && screen.section=="Tu música"&&selected==null&&page==null&&state.query.isBlank()){
                        Box {
                            HoverAction(Icons.Rounded.GridView,"Tamaño de las listas",onClick={sizeMenu=true})
                            LibraryDropdownMenu(expanded=sizeMenu,onDismissRequest={sizeMenu=false},shape=RoundedCornerShape(18.dp)) {
                                listOf("Pequeñas","Medianas","Grandes").forEachIndexed { i,label -> DropdownMenuItem(text={Text(if(cardSize==i) "$label  ✓" else label)},onClick={cardSize=i;libraryKv.putString("card_size",i.toString());sizeMenu=false}) }
                            }
                        }
                        Box(if(embedded) Modifier.offset(x=12.dp) else Modifier.padding(end=16.dp)) {
                            TextButton(onClick={newMenu=true}){Icon(MobileIcons.add,null,Modifier.size(17.dp));Spacer(Modifier.width(6.dp));Text("Nueva")}
                            LibraryDropdownMenu(expanded=newMenu,onDismissRequest={newMenu=false},shape=RoundedCornerShape(18.dp),offset=DpOffset((-12).dp,0.dp)) {
                                DropdownMenuItem(text={Text("Lista")},leadingIcon={Icon(MobileIcons.libraryMusic,null)},onClick={newMenu=false;editor=LibraryEdit("list")})
                                DropdownMenuItem(text={Text("Carpeta")},leadingIcon={Icon(MobileIcons.createNewFolder,null)},onClick={newMenu=false;editor=LibraryEdit("folder")})
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f)) {
                    val sectionBody: @Composable () -> Unit = {
                    when {
                        embedded && animatedSection in setOf("Ajustes", "Cuenta", "Importar", IMPORT_YOUTUBE) -> PreferencesContent(animatedSection)
                        showRecents -> Box(Modifier.fillMaxSize().onFocusChanged {
                            recentRowsHaveFocus = it.hasFocus
                            if (embedded) onEmbeddedRecentsFocus(it.hasFocus || pressingRecents)
                        }.focusGroup().onPointerEvent(PointerEventType.Press,pass=androidx.compose.ui.input.pointer.PointerEventPass.Initial) {
                            pressingRecents=true
                            if (embedded) onEmbeddedRecentsFocus(true)
                        }.onPointerEvent(PointerEventType.Release,pass=androidx.compose.ui.input.pointer.PointerEventPass.Final) {
                            scope.launch {
                                kotlinx.coroutines.delay(80)
                                pressingRecents=false
                                if (embedded) onEmbeddedRecentsFocus(recentRowsHaveFocus)
                                else if(!searchHasFocus)recentsOpen=false
                            }
                        }) { RecentSearches(recents,onPick={ r ->
                            scope.launch { memory.remember(r) }
                            val item=r.item()
                            recentsOpen=false
                            if(embedded)onEmbeddedRecentsDismiss()
                            if(item==null) menu.onQuery(r.title) else { focusManager.clearFocus();openItem(item) }
                        },onForget={ r -> scope.launch { memory.forget(r) } }) }
                        state.query.isNotBlank() -> SearchSpace(state,lists,np.id,player,menu,prefs,palette,onSave,onOpen=::openItem,onLocal={local=it;menu.onQuery("")},onArtist=::openArtist,onRemember=::rememberSearch,liked=liked,recents=recents,onRecent={ r -> scope.launch { memory.remember(r) };val item=r.item();if(item==null)menu.onQuery(r.title) else openItem(item) })
                        screen.dj -> DjSpace(player,palette,onBack={djOpen=false},onFail={ m -> scope.launch{snackbar.showSnackbar(m)} },onImport={openPreferences("Importar")},embedded=embedded)
                        screen.recap && recap!=null -> {
                            val art=remember(lists,liked,history) { (history+liked.songs+lists.flatMap{it.songs}).filter{it.artwork!=null}.associate{it.id to it.artwork} }
                            RecapSpace(recap!!,palette,{ art[it] },onPlay={ s -> player.play(Heard(s.id,s.title,s.artist,art[s.id],s.artistId).toSong()) },onArtist={id,name->recapOpen=false;openArtist(id,name)},onBack={recapOpen=false})
                        }
                        screen.smart!=null -> SmartSpace(screen.smart,np.id,player,prefs,palette,onSave,::openArtist,onBack={smartOpen=null})
                        selected!=null -> LocalPlaylistView(selected,np.id,player,prefs,downloads,palette,onSave,
                            onBack={local=null},onFind={home("Tu música");findMusic()},
                            onArtist={id,name->home("Tu música");menu.openArtist(id,name)},
                            actions=if(selected.id==LIKED_ID) likedMenu() else listMenu(selected),
                            coverGlow=embedded)
                        page!=null && page.item is ArtistItem -> ArtistSpace(page,np.id,player,prefs,palette,onSave,onBack={menu.closeDetail()},onRetry=menu::retryPage,onOpen=::openItem,onArtist={id,name->menu.openArtist(id,name)})
                        page!=null && (page.item is AlbumItem || page.item is PlaylistItem) -> AlbumSpace(page,np.id,player,prefs,palette,onSave,onBack={menu.closeDetail()},onRetry=menu::retryPage,onArtist={id,name->menu.openArtist(id,name)})
                        page!=null -> {
                            when {page.error!=null->LoadNotice(page.error!!,onRetry=menu::retryPage);remoteSongs==null->LinearProgressIndicator(Modifier.fillMaxWidth());else->Column(verticalArrangement=Arrangement.spacedBy(16.dp)) {
                                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                                    LibraryArt(page.item.thumbnail,Modifier.size(80.dp))
                                    Button(enabled=remoteSongs.isNotEmpty(),onClick={player.playAll(remoteSongs,0,page.item)}){Text("Reproducir")}
                                }
                                if(remoteSongs.isNotEmpty())SongList(remoteSongs.map{it.toHeard()},np.id,{i->player.playAll(remoteSongs,i,page.item)},onSave,player,prefs,onArtist=::openArtist)
                                else LazyColumn(contentPadding=PaddingValues(bottom=LocalFloatingDockInset.current)) {page.shelves.forEach{shelf->item{Text(shelf.title,style=OtoType.section)};items(shelf.items){item->LibraryLine(item.title,"",item.thumbnail,{openItem(item)},Modifier.bleed())}}}
                            }}
                        }
                        animatedSection in setOf("Ajustes", "Cuenta", "Importar", IMPORT_YOUTUBE) -> PreferencesContent(animatedSection)
                        animatedSection=="Descargas" -> DownloadsSpace(player,prefs,downloads,palette,np.id,onOpen={local=it},onSave=onSave,workScope=scope,onArtist=::openArtist)
                        animatedSection=="Recientes" -> SongList(history,np.id,{i->player.play(history[i].toSong())},onSave,player,prefs,onArtist=::openArtist)
                        animatedSection=="Explorar" && embedded -> CaelestiaHome(state.shelves, lists, liked, history,
                            state.chips.map { it.title }, state.chip, menu::onChip, state.homeError, menu::loadHome,
                            onLocal = { local = it }, onOpen = ::openItem, remoteCard = { item, width -> RemoteCard(item, width) },
                            hasPersonal = recap?.empty == false || smart.isNotEmpty(), personal = {
                                recap?.takeIf { !it.empty }?.let { r -> RecapCard(r,palette) { recapOpen=true } }
                                if(smart.isNotEmpty()) SmartRow(smart,palette) { smartOpen=it }
                            })
                        animatedSection=="Explorar" -> LazyColumn(contentPadding=PaddingValues(bottom=LocalFloatingDockInset.current),verticalArrangement=Arrangement.spacedBy(24.dp)) {
                            item {Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){state.chips.forEach{chip->FilterChip(selected=state.chip==chip.title,onClick={menu.onChip(chip.title)},label={Text(chip.title)},shape=CircleShape,border=if(embedded)null else FilterChipDefaults.filterChipBorder(enabled=true,selected=state.chip==chip.title),colors=FilterChipDefaults.filterChipColors(containerColor=if(embedded)Color.White.copy(.08f) else Color.Transparent))}}}
                            recap?.takeIf { !it.empty && state.chip==null }?.let { r -> item(key="recap") { RecapCard(r,palette) { recapOpen=true } } }
                            if(smart.isNotEmpty() && state.chip==null) item(key="smart") { SmartRow(smart,palette) { smartOpen=it } }
                            state.homeError?.let{e->item{LoadNotice(e,onRetry=menu::loadHome)}}
                            if(state.shelves==null && state.homeError==null)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
                            state.shelves.orEmpty().forEach { shelf -> item {
                                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Text(shelf.title, style = OtoType.section)
                                    AdaptiveCovers(150.dp, 18.dp) { widths ->
                                        Row(Modifier.bleed().horizontalScroll(rememberScrollState()).padding(horizontal = Bleed), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                                            shelf.items.forEachIndexed { i, item -> RemoteCard(item, widths[i % widths.size]) }
                                        }
                                    }
                                }
                            } }
                        }
                        else -> {
                            // Mismo orden que el móvil: el de tus listas (compartido) y los sitios del DJ y Me gusta.
                            val shelf=remember(lists,folders){shelfOf(lists,folders)}
                            val inFolder=screen.folder
                            val folderLists=if(inFolder!=null) lists.filter{it.folder==inFolder} else emptyList()
                            val (pinnedShelf,rest)=shelf.partition{it.key in pinned}
                            val top=topShelf(pinnedShelf,liked,spots)
                            val gridEntries=if(inFolder!=null) folderLists.map{Shelved(null,listOf(it))} else rest
                            var topOrder by remember{mutableStateOf(top)}
                            LaunchedEffect(top){topOrder=top}
                            var gridOrder by remember{mutableStateOf(gridEntries)}
                            LaunchedEffect(gridEntries){gridOrder=gridEntries}
                            // Todas las tarjetas con el ancho de «Tus listas», arriba y en la cuadrícula.
                            val minCoverWidth=when(cardSize){0->112.dp;2->184.dp;else->144.dp}
                            val grid=rememberLazyGridState()
                            val moveIn:(List<Shelved>,Any,Any)->List<Shelved>? = { order,from,to ->
                                val a=order.indexOfFirst{it.key==from};val b=order.indexOfFirst{it.key==to}
                                if(a<0||b<0||a==b||!order[b].movable||!order[a].movable) null else order.toMutableList().apply{add(b,removeAt(a))}
                            }
                            val reorder=rememberReorderableLazyGridState(grid) { from,to -> moveIn(gridOrder,from.key,to.key)?.let{gridOrder=it} }
                            val pinnedRow=rememberLazyListState()
                            val pinnedReorder=rememberReorderableLazyListState(pinnedRow) { from,to -> moveIn(topOrder,from.key,to.key)?.let{topOrder=it} }
                            val saveTop by rememberUpdatedState({ if(topOrder.map{it.key}!=top.map{it.key}){val row=topOrder;scope.launch{prefs.orderLists(reorderedIds(shelf,row));prefs.setSpots(spotsOf(row))}} })
                            val saveGrid by rememberUpdatedState({
                                if(gridOrder.map{it.key}!=gridEntries.map{it.key}) {
                                    val base=if(inFolder!=null) lists.map{Shelved(null,listOf(it))} else shelf
                                    val row=gridOrder
                                    scope.launch{prefs.orderLists(reorderedIds(base,row))}
                                }
                            })
                            @Composable fun ShelvedCard(e:Shelved,modifier:Modifier,dragging:Boolean,sizeHint:Dp=minCoverWidth) {
                                when {
                                    e.special=="dj" -> PlaylistCard(
                                        "DJ",
                                        djCardSubtitle(djMode.takeIf { djActive }, idle = "Modos y géneros"),
                                        null,
                                        modifier,
                                        special="dj",
                                        accent=palette.primary,
                                        lifted=dragging,
                                        sizeHint=sizeHint,
                                        onPlay={player.playDj(DjMode.Club) {scope.launch{snackbar.showSnackbar(djStartFailed(player.hasOwnMusic.first()))}}}
                                    ) {djOpen=true}
                                    e.special!=null -> PlaylistContextMenu({ likedMenu() }) {
                                        val playback = localPlayback(LIKED_ID)
                                        PlaylistCard("Me gusta",songCount(liked.songs.size),null,modifier,playlist=liked,accent=palette.primary,lifted=dragging,
                                            playback=playback,sizeHint=sizeHint,onPlay=if(liked.songs.isNotEmpty() || playback!=CollectionPlayback.Start){{playLocalCollection(liked)}}else null) {local=LIKED_ID}
                                    }
                                    e.folder!=null -> PlaylistContextMenu({ folderMenu(e.folder) }) {
                                        val id = FOLDER_PREFIX + e.folder
                                        val playback = localPlayback(id)
                                        PlaylistCard(e.folder,folderCount(e.lists.size),null,modifier,special="folder",accent=palette.primary,lifted=dragging,folderLists=e.lists,
                                            playback=playback,sizeHint=sizeHint,onPlay=if(e.lists.any{it.songs.isNotEmpty()} || playback!=CollectionPlayback.Start){{if(!player.toggleCollection(localId=id))playFolder(e.folder,e.lists)}}else null){folder=e.folder}
                                    }
                                    else -> { val list=e.lists.first(); PlaylistContextMenu({ listMenu(list) }) {
                                        val playback = localPlayback(list.id)
                                        PlaylistCard(list.name,songCount(list.songs.size),list.songs.firstOrNull()?.artwork,modifier,
                                            onPlay=if(list.songs.isNotEmpty() || playback!=CollectionPlayback.Start){{playLocalCollection(list)}}else null,
                                            lifted=dragging,playlist=list,playback=playback,sizeHint=sizeHint){local=list.id}
                                    } }
                                }
                            }
                            val gridModifier = if (embeddedGridWidth == null) Modifier else Modifier.drawWithContent {
                                val room=Bleed.toPx()
                                clipRect(left = -room, right = size.width + room) { this@drawWithContent.drawContent() }
                            }.layout { measurable, constraints ->
                                // La ventana recorta la cuadrícula mientras cambia de ancho. Las columnas se calculan una vez para el destino.
                                val width = (embeddedGridWidth() - EmbeddedLibrarySidePadding * 2).roundToPx().coerceAtLeast(1)
                                val grid = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                                layout(constraints.constrainWidth(width), grid.height) { grid.placeRelative(0, 0) }
                            }
                            LazyVerticalGrid(columns=GridCells.Adaptive(minCoverWidth),modifier=gridModifier,state=grid,verticalArrangement=Arrangement.spacedBy(18.dp),horizontalArrangement=Arrangement.spacedBy(16.dp),contentPadding=PaddingValues(top=if(inFolder==null) LibraryGridLift else 0.dp,bottom=28.dp+LocalFloatingDockInset.current)) {
                                if(inFolder==null) item(key="featured",span={GridItemSpan(maxLineSpan)}) {
                                    AdaptiveCovers(minCoverWidth, 16.dp) { widths ->
                                        LazyRow(Modifier.bleed(),state=pinnedRow,contentPadding=PaddingValues(horizontal=Bleed),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                                            itemsIndexed(topOrder,key={_,e -> e.key}) { index,e ->
                                                val width = widths[index % widths.size]
                                                ReorderableItem(pinnedReorder,e.key) { dragging ->
                                                    ShelvedCard(e,Modifier.width(width).longPressDraggableHandle(enabled=e.movable,onDragStopped={saveTop()}),dragging,sizeHint=width)
                                                }
                                            }
                                        }
                                    }
                                } else item(key="folder-actions",span={GridItemSpan(maxLineSpan)}) {
                                    val folderId=FOLDER_PREFIX+inFolder
                                    val folderPlayback=localPlayback(folderId)
                                    // Como la cabecera de una lista: reproducir y aleatorio a la izquierda, lo demás a la derecha.
                                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                                        val roomy=maxWidth>=420.dp
                                        Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                            if(folderLists.any{it.songs.isNotEmpty()} || folderPlayback!=CollectionPlayback.Start) {
                                                FilledIconButton(onClick={if(!player.toggleCollection(localId=folderId))playFolder(inFolder,folderLists)},
                                                    modifier=Modifier.size(48.dp).semantics { contentDescription=folderPlayback.label(inFolder) },
                                                    colors=IconButtonDefaults.filledIconButtonColors(containerColor=palette.primary,contentColor=Color(0xFF101010))) {
                                                    CollectionPlayIcon(folderPlayback==CollectionPlayback.Pause,28.dp,LocalContentColor.current)
                                                }
                                                ShuffleAction(player,folderId,palette.primary)
                                            }
                                            Text(folderCount(folderLists.size).removePrefix("Carpeta · "),style=OtoType.rowSub,color=Color.White.copy(alpha=.5f),maxLines=1)
                                            Spacer(Modifier.weight(1f))
                                            if(roomy) TextButton(onClick={filling=inFolder},contentPadding=PaddingValues(horizontal=10.dp)) {
                                                Icon(MobileIcons.add,null,Modifier.size(17.dp));Spacer(Modifier.width(6.dp))
                                                Text("Añadir o quitar listas",style=OtoType.rowSub,maxLines=1,softWrap=false)
                                            } else HoverAction(MobileIcons.add,"Añadir o quitar listas",onClick={filling=inFolder})
                                            Box { var open by remember{mutableStateOf(false)}
                                                HoverAction(MobileIcons.moreHoriz,"Opciones de la carpeta",onClick={open=true})
                                                LibraryDropdownMenu(open,{open=false},shape=RoundedCornerShape(18.dp),modifier=Modifier.width(230.dp)) {
                                                    folderMenu(inFolder).forEach { item -> DropdownMenuItem(text={Text(item.label,style=OtoType.rowSub)},onClick={open=false;item.onClick()}) }
                                                }
                                            }
                                        }
                                    }
                                }
                                if(inFolder==null && untouched==true && cloudState !is CloudState.Working && importState !is ImportState.Running)
                                    item(key="welcome",span={GridItemSpan(maxLineSpan)}) {
                                        LibraryWelcome(palette.primary,::findMusic,{openPreferences("Importar")},if(session==null) ({openPreferences("Cuenta")}) else null)
                                    }
                                if(gridOrder.isNotEmpty())item(key="lists-title",span={GridItemSpan(maxLineSpan)}) {Text(if(inFolder==null) "Tus listas" else "Listas de la carpeta",style=OtoType.section)}
                                items(gridOrder,key={it.key},contentType={"card"}) { e ->
                                    ReorderableItem(reorder,e.key) { dragging ->
                                        Box(Modifier.fillMaxWidth()) {
                                            ShelvedCard(e,Modifier.fillMaxWidth().longPressDraggableHandle(enabled=e.movable,onDragStopped={saveGrid()}),dragging)
                                        }
                                    }
                                }
                                if(inFolder!=null && folderLists.isEmpty())item(span={GridItemSpan(maxLineSpan)}){EmptyLibrary("Esta carpeta está vacía. Añade listas con «Añadir o quitar listas».")}
                                if(inFolder==null && followed.isNotEmpty()) {
                                    item(key="artists-title",span={GridItemSpan(maxLineSpan)}) {Text("Artistas",style=OtoType.section)}
                                    item(key="artists",span={GridItemSpan(maxLineSpan)}) {
                                        AdaptiveCovers(minCoverWidth, 16.dp) { widths ->
                                            LazyRow(Modifier.bleed(),contentPadding=PaddingValues(horizontal=Bleed),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                                                itemsIndexed(followed,key={_,a -> a.id}) { index,a ->
                                                    val width = widths[index % widths.size]
                                                    ArtistCard(a,Modifier.width(width),sizeHint=width) {openItem(a.toItem())}
                                                }
                                            }
                                        }
                                    }
                                }
                                if(inFolder==null && history.isNotEmpty()) {
                                    item(key="recent-title",span={GridItemSpan(maxLineSpan)}) {Text("Oído hace poco",style=OtoType.section)}
                                    items(history.distinctBy{it.id},key={"recent:${it.id}"},span={GridItemSpan(maxLineSpan)},contentType={"recent"}) {h->PlaylistContextMenu({ songActions(h,null) }){LibraryLine(h.title,h.artist,h.artwork,{player.play(h.toSong())},Modifier.bleed()){if(h.id==np.id)Icon(MobileIcons.graphicEq,"Sonando",Modifier.size(17.dp),tint=Color.White.copy(alpha=.7f));SongMenuButton(h.title){ songActions(h,null) }}}}
                                }
                            }
                        }
                    }
                    }
                    if (embedded) {
                        libraryScrollState.SaveableStateProvider(screen.key, sectionBody)
                    } else CascadeScope(listOf(animatedSection,showRecents,state.query.isNotBlank(),screen.smart,screen.recap,screen.dj,selected?.id,page?.item,screen.folder), sectionBody)
                    }
                }
                }
                }
            }
        }
        if(notices==null) OtoSnackbarHost(snackbar,Modifier.align(Alignment.BottomCenter).padding(start=24.dp,end=24.dp,bottom=24.dp+LocalFloatingDockInset.current))
    }
    editor?.let {edit ->
        var text by remember(edit){mutableStateOf(edit.value)}
        val isFolder = edit.kind == "folder" || edit.kind == "renameFolder" || edit.kind == "folderFor"
        val creating = edit.kind == "list" || edit.kind == "folder" || edit.kind == "folderFor"
        val title = when(edit.kind){"folder","folderFor"->"Nueva carpeta";"list"->"Nueva lista";"renameFolder"->"Cambiar el nombre de la carpeta";else->"Cambiar el nombre de la lista"}
        val action = when(edit.kind){"folder","folderFor"->"Crear carpeta";"list"->"Crear lista";else->"Guardar cambios"}
        val focus = remember(edit) { FocusRequester() }
        // Mientras se guarda, el nombre recién estrenado ya sale en la lista de carpetas: no es un choque.
        var saving by remember(edit) { mutableStateOf(false) }
        val taken = if(isFolder && !saving) folderWithName(text,folders+lists.mapNotNull{it.folder},renaming=edit.id.takeIf{edit.kind=="renameFolder"}) else null
        val canSave = text.isNotBlank() && taken==null
        fun save() {
            if(!canSave || saving) return
            saving = true
            val name = text.trim()
            scope.launch {
                // Una carpeta puede no guardarse: si su nombre se ocupa justo ahora (el móvil), el diálogo sigue y lo dice.
                // Lo recién creado se abre: una lista, sin salir de la carpeta en la que se estaba (al volver, sigue ahí).
                val saved = when(edit.kind){"list"->{val id=prefs.createPlaylist(name);djOpen=false;recapOpen=false;smartOpen=null;local=id;true};"folder"->prefs.createFolder(name).also{if(it)openFolder(name)};"folderFor"->prefs.createFolder(name).also{if(it){prefs.moveToFolder(edit.id,name);openFolder(name)}};"renameFolder"->prefs.renameFolder(edit.id,name).also{if(it&&folder==edit.id)folder=name};else->{prefs.renamePlaylist(edit.id,name);true}}
                if(!saved) saving=false else if(editor==edit) editor=null
            }
        }
        LibraryDialog(title,{editor=null},{DialogIcon(if(isFolder) MobileIcons.createNewFolder else MobileIcons.libraryMusic,palette.primary)},
            subtitle={DialogSubtitle(if(creating) "Ponle un nombre para encontrarla fácilmente" else "Elige cómo quieres llamarla",.5f)}) {
            Column(verticalArrangement=Arrangement.spacedBy(7.dp)) {
                Text("Nombre",style=OtoType.rowSub,color=Color.White.copy(alpha=.55f),modifier=Modifier.padding(start=2.dp))
                BasicTextField(text,{text=it},Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha=.055f)).border(1.dp,Color.White.copy(alpha=.08f),RoundedCornerShape(14.dp)).padding(horizontal=15.dp,vertical=14.dp).focusRequester(focus).onPreviewKeyEvent { event -> if(event.type==KeyEventType.KeyDown && (event.key==Key.Enter || event.key==Key.NumPadEnter)){save();true}else false },singleLine=true,textStyle=OtoType.body.copy(color=Color.White),cursorBrush=SolidColor(palette.primary),decorationBox={field -> Box { if(text.isEmpty()) Text(if(isFolder) "Nombre de la carpeta" else "Nombre de la lista",style=OtoType.body,color=Color.White.copy(alpha=.3f)); field() }})
                if(taken!=null) Text(folderTakenNotice(taken),style=OtoType.rowSub,color=Danger,maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(start=2.dp).semantics{liveRegion=androidx.compose.ui.semantics.LiveRegionMode.Polite})
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.End) {
                DialogCancel {editor=null}
                Spacer(Modifier.width(8.dp))
                DialogAction(action, canSave, palette.primary, ::save)
            }
            LaunchedEffect(edit) { focus.requestFocus() }
        }
    }
    moveList?.let {list ->
        val destinations=listOf<String?>(null)+(folders+lists.mapNotNull{it.folder}).sorted()
        LibraryDialog("Mover lista",{moveList=null},{DialogIcon(MobileIcons.folder,palette.primary)},{DialogSubtitle(list.name)},spacing=16.dp) {
            Text("Elige una ubicación",style=OtoType.rowSub,color=Color.White.copy(alpha=.5f))
            LazyColumn(Modifier.heightIn(max=300.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                items(destinations.size) { index ->
                    val name=destinations[index]
                    val selected=name==list.folder
                    Row(Modifier.fillMaxWidth().clip(RowShape).background(if(selected)palette.primary.copy(alpha=.10f) else Color.Transparent).clickable { if(!selected)scope.launch{prefs.moveToFolder(list.id,name)};moveList=null }.padding(horizontal=12.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Icon(if(name==null)MobileIcons.libraryMusic else MobileIcons.folder,null,Modifier.size(20.dp),tint=if(selected)palette.primary else Color.White.copy(alpha=.55f))
                        Text(name?:"Fuera de carpetas",Modifier.weight(1f),style=OtoType.body,color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis)
                        if(selected) Icon(MobileIcons.check,"Ubicación actual",Modifier.size(18.dp),tint=palette.primary)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick={moveList=null;editor=LibraryEdit("folderFor",list.id)}) { Icon(MobileIcons.createNewFolder,null,Modifier.size(17.dp),tint=palette.primary);Spacer(Modifier.width(6.dp));Text("Nueva carpeta…",color=palette.primary) }
                Spacer(Modifier.weight(1f))
                DialogCancel {moveList=null}
            }
        }
    }
    filling?.let { name ->
        // Qué listas van en la carpeta: todas las tuyas con su marca; las de otra carpeta dicen cuál (como el móvil).
        LibraryDialog(name,{filling=null},{FolderArt(lists.filter{it.folder==name},Modifier.size(62.dp))},{DialogSubtitle("Marca las listas que van dentro")},width=420.dp,spacing=16.dp) {
            if(lists.isEmpty()) Text("Aún no tienes listas.",style=OtoType.rowSub,color=Color.White.copy(alpha=.5f))
            LazyColumn(Modifier.heightIn(max=380.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                items(lists,key={it.id}) { l ->
                    val inside=l.folder==name
                    Row(Modifier.fillMaxWidth().clip(RowShape).clickable { scope.launch { prefs.moveToFolder(l.id,if(inside) null else name) } }.padding(horizontal=10.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        PlaylistMosaic(l,palette.primary,Modifier.size(40.dp),radius=RowRadius-8.dp)
                        Column(Modifier.weight(1f)) {
                            Text(l.name,Modifier.steadyLine(OtoType.body),style=OtoType.body,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(l.folder?.takeIf{!inside}?.let{"En «$it»"} ?: songCount(l.songs.size),style=OtoType.rowSub,color=Color.White.copy(alpha=.45f),maxLines=1)
                        }
                        CheckMark(inside,palette.primary)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) { TextButton(onClick={filling=null}) { Text("Listo",color=palette.primary) } }
        }
    }
    deleting?.let { list ->
        LibraryDialog("Eliminar lista",{deleting=null},{LibraryArt(list.songs.firstOrNull()?.artwork,Modifier.size(62.dp))},{DialogSubtitle(list.name)}) {
            Text("Se quitará de tu biblioteca. Podrás deshacerlo desde el aviso que aparecerá después.",style=OtoType.body,color=Color.White.copy(alpha=.65f))
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically) {
                DialogCancel {deleting=null}
                Spacer(Modifier.width(8.dp))
                Button(onClick={
                    val wasPinned=list.id in pinned
                    val wasDownloaded=list.id in wanted
                    deleting=null
                    scope.launch {
                        prefs.deletePlaylist(list.id)
                        if(snackbar.offerUndo("Lista eliminada")) {
                            prefs.restore(listOf(list),emptySet(),if(wasPinned)setOf(list.id)else emptySet(),emptySet())
                            if(wasDownloaded)prefs.setDownloadList(list.id,true)
                        }
                    }
                },colors=ButtonDefaults.buttonColors(containerColor=Danger.copy(alpha=.16f),contentColor=Danger)) { Text("Eliminar lista",style=OtoType.rowTitle) }
            }
        }
    }
}

private data class MiniSong(val id:String?,val artwork:String?,val title:String,val artist:String)

/** Cambio de canción del mini reproductor: entra desde el lado del salto con un pequeño rebote. */
@Composable
private fun MiniSongSwap(song:MiniSong,direction:Int,content:@Composable androidx.compose.animation.AnimatedVisibilityScope.(MiniSong)->Unit) {
    AnimatedContent(song,contentKey={it.id},transitionSpec={
        val d=direction
        (androidx.compose.animation.slideInHorizontally(Motion.slide()){ d*it/4 }+fadeIn(tween(220))+androidx.compose.animation.scaleIn(Motion.slide(),initialScale=.92f)) togetherWith
            (androidx.compose.animation.slideOutHorizontally(tween(180)){ -d*it/4 }+fadeOut(tween(140))+androidx.compose.animation.scaleOut(tween(180),targetScale=.94f)) using
            androidx.compose.animation.SizeTransform(clip=false)
    },label="miniCancion") { s -> content(s) }
}

/** Anterior/siguiente: el icono da un empujón hacia su lado y vuelve con rebote. */
@Composable
private fun KickAction(icon:androidx.compose.ui.graphics.vector.ImageVector,label:String,direction:Int,onClick:()->Unit) {
    val kick=remember { Animatable(0f) }
    val scope=rememberCoroutineScope()
    val px=with(androidx.compose.ui.platform.LocalDensity.current) { 5.dp.toPx() }
    HoverAction(icon,label,onClick={ onClick(); scope.launch { kick.animateTo(direction*px,tween(70)); kick.animateTo(0f,Motion.pop()) } },
        size=32.dp,modifier=Modifier.graphicsLayer { translationX=kick.value })
}

internal val CoverRadius = 13.dp
private val ArtShape = RoundedCornerShape(CoverRadius)
private val CardShape = RoundedCornerShape(15.dp)

/** Dentro de «Una ventana» no hay barra lateral y su ancho no decide nada: medirlo aquí rehacía la biblioteca entera en cada paso al arrastrar un borde. */
@Composable
private fun LibraryFrame(embedded:Boolean,content:@Composable BoxScope.(wide:Boolean)->Unit) {
    if(embedded) Box(Modifier.fillMaxSize()) {content(false)}
    else BoxWithConstraints(Modifier.fillMaxSize()) {content(maxWidth>800.dp)}
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryNavigation(name:String,icon:androidx.compose.ui.graphics.vector.ImageVector,wide:Boolean,selected:Boolean,onClick:()->Unit) {
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val highlight = animateFloatAsState(if(selected).135f else if(hovered).06f else 0f,tween(90),label="navHighlight")
    val iconScale = animateFloatAsState(if(selected)1.08f else if(hovered)1.04f else 1f,tween(90),label="navIcon")
    val tintColor = if(selected) MaterialTheme.colorScheme.primary else Color.White
    val content: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().height(44.dp).clip(RowShape)
            .drawBehind { val a = highlight.value; if (a > 0.001f) drawRect(tintColor.copy(alpha = a)) }.hoverable(interaction)
            .clickable(interactionSource=interaction,indication=null,onClick=onClick).padding(horizontal=if(wide)12.dp else 8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=if(wide)Arrangement.spacedBy(12.dp)else Arrangement.Center) {
            Icon(icon,name,Modifier.size(18.dp).graphicsLayer { val s = iconScale.value; scaleX=s; scaleY=s },tint=if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(.6f))
            if(wide)Text(name,style=OtoType.rowSub,color=Color.White.copy(alpha=if(selected).98f else .68f))
        }
    }
    if(wide) content() else key(LocalWindowTooltipEpoch.current) { TooltipArea(tooltip={
        Surface(color=Color(0xFF30362F),shape=RoundedCornerShape(8.dp)) {
            Text(name,Modifier.padding(8.dp),style=OtoType.rowSub)
        }
    }) { content() } }
}

@Composable internal fun LibraryArt(url:String?,modifier:Modifier=Modifier,rounded:Boolean=true,alignment:Alignment=Alignment.Center,sizeHint:Dp?=null) {
    val initialPixels = if (sizeHint != null) artworkSize(with(LocalDensity.current) { sizeHint.roundToPx() }) else 0
    var pixels by remember(initialPixels) { mutableIntStateOf(initialPixels) }
    val previous=remember(url) { object { var value:ImageBitmap?=null } }
    Box(modifier.onSizeChanged { if(it.width>0 && it.height>0) { val actual = artworkSize(maxOf(it.width,it.height)); if (actual != pixels) pixels = actual } }.then(if(rounded) Modifier.clip(ArtShape) else Modifier).background(Color.White.copy(alpha=.045f)),contentAlignment=Alignment.Center) {
        if(pixels==0) LibraryArtPlaceholder()
        else key(url,pixels) {
            // La primera composición de una imagen en caché ya contiene la imagen:
            // reabrir no crea decenas de transiciones desde un marcador vacío.
            val cached = remember(url, pixels) { ArtworkLoader.cached(url, pixels) }
            var bitmap by remember { mutableStateOf(cached ?: previous.value) }
            val opacity=remember { Animatable(if(bitmap!=null) 1f else 0f) }
            if (cached == null && !url.isNullOrBlank()) {
                LaunchedEffect(url,pixels) { ArtworkLoader.load(url,pixels).first?.let { bitmap=it;previous.value=it } }
            }
            LaunchedEffect(bitmap) { if(bitmap!=null && opacity.value<1f)opacity.animateTo(1f,tween(130)) }
            val fading by remember { derivedStateOf { opacity.value < 0.999f } }
            if (fading) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - opacity.value }, contentAlignment = Alignment.Center) { LibraryArtPlaceholder() }
            }
            // El nodo ya ocupa su sitio aunque la imagen aún esté llegando. Cambiar
            // sus píxeles solo invalida el dibujo, sin volver a medir toda la cuadrícula.
            val canvasMod = if (fading) Modifier.fillMaxSize().graphicsLayer { alpha = opacity.value } else Modifier.fillMaxSize()
            Canvas(canvasMod) {
                val image=bitmap ?: return@Canvas
                if(size.minDimension<=0f)return@Canvas
                val scale=maxOf(size.width/image.width,size.height/image.height)
                val width=(size.width/scale).roundToInt().coerceIn(1,image.width)
                val height=(size.height/scale).roundToInt().coerceIn(1,image.height)
                val sourceOffset=alignment.align(IntSize(width,height),IntSize(image.width,image.height),androidx.compose.ui.unit.LayoutDirection.Ltr)
                drawImage(image,srcOffset=sourceOffset,srcSize=IntSize(width,height),
                    dstSize=IntSize(size.width.roundToInt(),size.height.roundToInt()),filterQuality=FilterQuality.Low)
            }
        }
    }
}

@Composable internal fun LibraryArtPlaceholder(size:Dp=24.dp) {
    Icon(MobileIcons.libraryMusic,null,Modifier.size(size),tint=Color.White.copy(alpha=.15f))
}
/**
 * Portada que se levanta con [grow] (0..1). La sombra se pinta solo por fuera: las portadas sin imagen (DJ, carpetas,
 * listas vacías) son translúcidas y se veía a través de ellas como un recuadro oscuro.
 */
@Composable private fun RaisedCover(grow:()->Float,rest:Float,modifier:Modifier=Modifier,content:@Composable BoxScope.()->Unit) {
    val raised by remember(grow) { derivedStateOf { grow() > 0.001f } }
    Box(Modifier.fillMaxSize().graphicsLayer {
        val g=grow()
        val s=rest+(1f-rest)*g
        scaleX=s;scaleY=s
        translationY=-4.dp.toPx()*g
    }) {
        if(raised) Box(Modifier.matchParentSize().drawWithCache {
            val cover=Path().apply { addOutline(CardShape.createOutline(size,layoutDirection,this@drawWithCache)) }
            onDrawWithContent { clipPath(cover,ClipOp.Difference) { this@onDrawWithContent.drawContent() } }
        }.graphicsLayer {
            shadowElevation=14.dp.toPx()*grow().coerceIn(0f,1f)
            shape=CardShape
        })
        Box(Modifier.fillMaxSize().clip(CardShape).then(modifier),contentAlignment=Alignment.Center,content=content)
    }
}
/**
 * La carátula de una tarjeta reposa encogida ([RaisedCover], [rest]) para crecer al pasar el ratón. La caja se mide lo
 * bastante grande, y centrada, para que en reposo la carátula ocupe justo la columna: sus bordes caen con los títulos.
 */
private fun Modifier.restingCover(rest:Float)=layout { measurable,constraints ->
    val width=constraints.maxWidth
    // El mismo número entero de píxeles a cada lado: con un sobrante impar la carátula quedaría medio píxel corrida.
    val room=((width/rest-width)/2).roundToInt()
    val cover=measurable.measure(Constraints.fixed(width+room*2,width+room*2))
    layout(width,width) { cover.place(-room,-room) }
}
/**
 * Lo que se sale de la columna de la página, igual por los dos lados: el relleno de una fila de canción (su carátula y su
 * texto caen con los títulos y solo el resaltado sobresale) y el sitio para que la tarjeta del borde crezca sin recortarse.
 */
internal val Bleed=8.dp
internal fun Modifier.bleed()=layout { measurable,constraints ->
    val room=Bleed.roundToPx()
    val row=measurable.measure(constraints.copy(minWidth=constraints.minWidth+room*2,
        maxWidth=if(constraints.hasBoundedWidth) constraints.maxWidth+room*2 else Constraints.Infinity))
    layout(row.width-room*2,row.height) { row.place(-room,0) }
}
@Composable private fun LibraryCard(title:String,sub:String,url:String?,modifier:Modifier=Modifier,
    playback:CollectionPlayback=CollectionPlayback.Start,onPlay:(()->Unit)?=null,sizeHint:Dp?=null,click:()->Unit) {
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val grow = animateFloatAsState(if(hovered)1f else 0f,Motion.hover(),label="cardHover")
    Column(modifier.cascadeIn().hoverable(interaction).pointerHoverIcon(PointerIcon.Hand).clickable(interactionSource=interaction,indication=null,onClick=click),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Box(Modifier.restingCover(.97f)) {
            RaisedCover({ grow.value },.97f) { LibraryArt(url,Modifier.fillMaxSize(),sizeHint=sizeHint) }
            if (onPlay != null) CollectionCardPlay(title, playback, hovered, onPlay)
        }
        Text(title,Modifier.fillMaxWidth().steadyLine(OtoType.rowTitle),style=OtoType.rowTitle,maxLines=1,overflow=TextOverflow.Ellipsis)
        Text(sub,Modifier.fillMaxWidth().steadyLine(OtoType.rowSub),style=OtoType.rowSub,color=Color.White.copy(alpha=.61f),maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
/** Un artista que sigues: foto redonda y nombre. */
@Composable private fun ArtistCard(artist:FollowedArtist,modifier:Modifier,sizeHint:Dp?=null,click:()->Unit) {
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val grow=animateFloatAsState(if(hovered)1f else 0f,Motion.hover(),label="artistHover")
    Column(modifier.cascadeIn().hoverable(interaction).pointerHoverIcon(PointerIcon.Hand).clickable(interactionSource=interaction,indication=null,onClick=click),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).graphicsLayer { val s=.97f+.03f*grow.value;scaleX=s;scaleY=s }.clip(CircleShape)) {
            LibraryArt(artist.photo,Modifier.fillMaxSize(),rounded=false,sizeHint=sizeHint)
        }
        Text(artist.name,Modifier.steadyLine(OtoType.rowTitle),style=OtoType.rowTitle,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
internal fun folderCount(n:Int)=if(n==1) "Carpeta · 1 lista" else "Carpeta · $n listas"

@Composable internal fun PlaylistCard(title:String,sub:String,url:String?,modifier:Modifier=Modifier,special:String?=null,accent:Color=Color.White,onPlay:(()->Unit)?=null,lifted:Boolean=false,playlist:LocalPlaylist?=null,folderLists:List<LocalPlaylist> = emptyList(),playback:CollectionPlayback=CollectionPlayback.Start,sizeHint:Dp?=null,click:()->Unit) {
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val grow = animateFloatAsState(if(hovered)1f else 0f,Motion.hover(),label="playlistHover")
    val elevation = animateFloatAsState(if(lifted)1f else 0f,tween(140),label="dragLift")
    Column(modifier.cascadeIn().graphicsLayer { alpha=1f-.08f*elevation.value }.hoverable(interaction).pointerHoverIcon(PointerIcon.Hand).clickable(interactionSource=interaction,indication=null,enabled=!lifted,onClick=click),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Box(Modifier.restingCover(.98f),contentAlignment=Alignment.Center) {
            // Se eleva con sombra y un pequeño rebote; solo capa gráfica, sin volver a medir la cuadrícula.
            RaisedCover({ grow.value },.98f,if(lifted) Modifier.border(2.dp,accent.copy(alpha=.65f),ArtShape) else Modifier) {
                when(special) {
                    "folder" -> FolderArt(folderLists,Modifier.fillMaxSize())
                    "dj" -> DjCover(accent,Modifier.fillMaxSize())
                    "dj_adhd" -> Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(lerp(accent,Color(0xFF121212),.18f),lerp(accent,Color(0xFF121212),.78f)))),contentAlignment=Alignment.Center) {
                        Box(Modifier.fillMaxSize(.74f).border(2.dp,Color(0xFF121212),CircleShape),contentAlignment=Alignment.Center) {
                            Box(Modifier.fillMaxSize(.58f).background(Color(0xFF121212),CircleShape),contentAlignment=Alignment.Center) {
                                Box(Modifier.fillMaxSize(.42f).background(accent,CircleShape))
                            }
                        }
                    }
                    else -> if(playlist != null) PlaylistMosaic(playlist,accent,Modifier.fillMaxSize(),sizeHint=sizeHint) else LibraryArt(url,Modifier.fillMaxSize(),sizeHint=sizeHint)
                }
            }
            if(onPlay!=null && !lifted) CollectionCardPlay(title, playback, hovered, onPlay)
        }
        Text(title,Modifier.steadyLine(OtoType.rowTitle),style=OtoType.rowTitle,maxLines=1,overflow=TextOverflow.Ellipsis)
        Text(sub,Modifier.steadyLine(OtoType.rowSub),style=OtoType.rowSub,color=Color.White.copy(alpha=.42f),maxLines=1,softWrap=false,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
private fun BoxScope.CollectionCardPlay(title: String, playback: CollectionPlayback, hovered: Boolean, onPlay: () -> Unit) {
    val playing = playback == CollectionPlayback.Pause
    val visible = hovered || playing
    val visibility = animateFloatAsState(if (visible) 1f else 0f, Motion.hover(), label = "botónColección")
    val shown by remember(visible) { derivedStateOf { visible || visibility.value > 0.001f } }
    if (shown) Box(
        Modifier.align(Alignment.BottomEnd).padding(10.dp).size(38.dp).graphicsLayer {
            val v = visibility.value
            alpha = v
            scaleX = .8f + .2f * v
            scaleY = scaleX
        }.clip(CircleShape).background(Color.White.copy(alpha = .94f)).pointerHoverIcon(PointerIcon.Hand)
            .clickable(remember { MutableInteractionSource() }, null, enabled = visible, onClickLabel = playback.label(title),
                role = androidx.compose.ui.semantics.Role.Button, onClick = onPlay),
        contentAlignment = Alignment.Center,
    ) { CollectionPlayIcon(playing, 23.dp, Color(0xFF171A18), hovered = hovered) }
}
@Composable internal fun PlaylistContextMenu(items:List<ContextMenuItem>,content:@Composable ()->Unit) =
    PlaylistContextMenu({ items }, content)

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable internal fun PlaylistContextMenu(items:()->List<ContextMenuItem>,content:@Composable ()->Unit) {
    var open by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Box(Modifier.onPointerEvent(PointerEventType.Press) { if(it.buttons.isSecondaryPressed) { at = it.changes.first().position; open=true;it.changes.forEach { change->change.consume() } } }) {
        content()
        // Solo componer el menú desplegable cuando se abre: evita cientos de slot tables de Popup en listas largas.
        if (open) PointerMenu(items(),at,::listMenuColor,220.dp) { open=false }
    }
}
@Composable private fun LibraryLine(title:String,sub:String,url:String?,click:()->Unit,modifier:Modifier=Modifier,trailing:@Composable ()->Unit={}) {
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val glow = animateFloatAsState(if(hovered).055f else 0f,tween(80),label="songHover")
    Row(modifier.fillMaxWidth().cascadeIn().clip(RowShape).drawBehind { val a = glow.value; if (a > 0.001f) drawRect(Color.White.copy(alpha = a)) }.hoverable(interaction).pointerHoverIcon(PointerIcon.Hand).clickable(interactionSource=interaction,indication=null,onClick=click).padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        LibraryArt(url,Modifier.size(44.dp).clip(rowArtShape(8.dp)),rounded=false,sizeHint=44.dp);Column(Modifier.weight(1f)){Text(title,Modifier.steadyLine(OtoType.rowTitle),style=OtoType.rowTitle,maxLines=1,overflow=TextOverflow.Ellipsis);Text(sub,Modifier.steadyLine(OtoType.rowSub),style=OtoType.rowSub,maxLines=1,color=Color.White.copy(alpha=.4f))};trailing()
    }
}
/** Si no hay nada en la biblioteca: ni listas, ni carpetas, ni Me gusta, ni artistas, ni nada escuchado. No da valor hasta haber leído todo. */
internal fun nothingSaved(prefs:Prefs):Flow<Boolean> = combine(prefs.playlists,prefs.likedList,prefs.history,prefs.folders,prefs.followed) { lists,liked,history,folders,followed ->
    followed.isEmpty() && lists.isEmpty() && liked.songs.isEmpty() && history.isEmpty() && folders.isEmpty()
}

/** La biblioteca sin estrenar: por dónde empezar. [onAccount] es null si ya se ha entrado. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryWelcome(accent:Color,onSearch:()->Unit,onImport:()->Unit,onAccount:(()->Unit)?) {
    val shape=RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().padding(top=6.dp).clip(shape).background(Color.White.copy(alpha=.045f)).border(1.dp,Color.White.copy(alpha=.08f),shape).padding(20.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("Aún no tienes música guardada",style=OtoType.section)
        Text(if(onAccount!=null) "Busca una canción para empezar, trae tus listas de Spotify o entra con tu cuenta de YouTube Music."
            else "Busca una canción para empezar o trae tus listas de Spotify.",style=OtoType.rowSub,color=Color.White.copy(alpha=.6f))
        FlowRow(Modifier.padding(top=10.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            WelcomeAction("Buscar música",MobileIcons.search,accent,true,onSearch)
            WelcomeAction("Importar listas",MobileIcons.playlistAdd,accent,false,onImport)
            if(onAccount!=null) WelcomeAction("Entrar con tu cuenta",MobileIcons.accountCircle,accent,false,onAccount)
        }
    }
}

@Composable
private fun WelcomeAction(label:String,icon:androidx.compose.ui.graphics.vector.ImageVector,accent:Color,main:Boolean,onClick:()->Unit) {
    val ink=if(main) Color(0xFF101410) else Color.White.copy(alpha=.9f)
    Row(Modifier.clip(CircleShape).background(if(main) accent else Color.White.copy(alpha=.08f)).pointerHoverIcon(PointerIcon.Hand)
        .clickable(role=androidx.compose.ui.semantics.Role.Button,onClick=onClick).padding(start=14.dp,end=18.dp,top=10.dp,bottom=10.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Icon(icon,null,Modifier.size(18.dp),tint=ink)
        Text(label,style=OtoType.rowTitle,color=ink,maxLines=1)
    }
}

@Composable private fun EmptyLibrary(text:String){Text(text,Modifier.padding(vertical=24.dp),style=OtoType.body,color=Color.White.copy(alpha=.4f))}
@Composable private fun SongList(songs:List<Heard>,current:String?,play:(Int)->Unit,save:(Heard)->Unit,player:DesktopPlayerConnection,prefs:Prefs,onArtist:((String,String)->Unit)?=null) {
    val songActions=rememberSongActions(player,prefs,save,onArtist)
    LazyColumn(contentPadding=PaddingValues(bottom=LocalFloatingDockInset.current),verticalArrangement=Arrangement.spacedBy(2.dp)) {
        itemsIndexed(songs,key={i,h->"${h.id}:$i"}){i,h ->
            PlaylistContextMenu({ songActions(h,null) }) { LibraryLine(h.title,h.artist,h.artwork,{play(i)},Modifier.bleed()) {if(h.id==current)Icon(MobileIcons.graphicEq,"Sonando",Modifier.size(17.dp),tint=Color.White.copy(alpha=.7f));SongMenuButton(h.title){ songActions(h,null) }} }
        }
        if(songs.isEmpty())item{EmptyLibrary("Todavía no hay canciones aquí.")}
    }
}

/** Las listas que ya tienen esta canción. */
internal fun listsWith(lists:List<LocalPlaylist>,songId:String):Set<String> = lists.filter { l -> l.songs.any { it.id==songId } }.mapTo(HashSet()) { it.id }

@Composable internal fun SaveSpace(track:Heard,prefs:Prefs,palette:ArtworkPalette,onReact:(DjReaction)->Unit={}) {
    val lists by prefs.playlists.collectAsState(initial=emptyList())
    val liked by prefs.likedIds.collectAsState(initial=emptySet())
    val scope=rememberCoroutineScope()
    var query by remember{mutableStateOf("")}
    val search = query.trim()
    val savedIn = remember(lists,track.id) { listsWith(lists,track.id) }
    // El orden se fija al abrir: marcar o desmarcar una lista no la mueve de sitio bajo el ratón.
    val first = remember(lists.isEmpty(),track.id) { savedIn }
    val shown = remember(lists,first,search) { lists.sortedBy { it.id !in first }.filter { it.name.contains(search,true) } }
    Column(Modifier.fillMaxSize().padding(horizontal=20.dp, vertical=14.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        LibraryLine(track.title,track.artist,track.artwork,{},Modifier.bleed())
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha=.045f)).padding(horizontal=12.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Icon(MobileIcons.search,null,Modifier.size(17.dp),tint=Color.White.copy(alpha=.45f))
            BasicTextField(query,{query=it},Modifier.weight(1f),textStyle=OtoType.body.copy(color=Color.White),cursorBrush=SolidColor(palette.primary),singleLine=true,decorationBox={field -> Box { if(query.isBlank()) Text("Buscar o crear una lista",style=OtoType.body,color=Color.White.copy(alpha=.38f)); field() }})
        }
        Text("Guardar en",style=OtoType.rowSub,color=Color.White.copy(alpha=.5f),modifier=Modifier.padding(top=4.dp))
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            if("Me gusta".contains(search,true)) item(key="liked") {
                val isLiked = track.id in liked
                SaveDestination("Me gusta",null,isLiked,palette,true) {
                    scope.launch { prefs.toggleLike(track) }
                    if(!isLiked) onReact(DjReaction.Like)
                }
            }
            items(shown,key={it.id}){list ->
                val saved=list.id in savedIn
                SaveDestination(list.name,list.songs.firstOrNull()?.artwork,saved,palette,false) {
                    scope.launch { if(saved)prefs.removeFromPlaylist(list.id,track.id)else prefs.addToPlaylist(list.id,track) }
                    if(!saved) onReact(DjReaction.Save)
                }
            }
            if(search.isNotEmpty() && lists.none{it.name.equals(search,true)}) item(key="create") {
                TextButton(onClick={scope.launch{prefs.createPlaylist(search,track)};onReact(DjReaction.Save);query=""}){Text("Crear «$search»",color=palette.primary,maxLines=1,overflow=TextOverflow.Ellipsis)}
            }
        }
    }
}

@Composable internal fun SaveDestination(name:String,artwork:String?,saved:Boolean,palette:ArtworkPalette,liked:Boolean,onClick:()->Unit) {
    Row(Modifier.fillMaxWidth().bleed().clip(RowShape).clickable(onClick=onClick).padding(horizontal=8.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        if(liked) Box(Modifier.size(40.dp).clip(rowArtShape(8.dp)).background(palette.primary.copy(alpha=.18f)),contentAlignment=Alignment.Center) { Icon(MobileIcons.favorite,null,Modifier.size(19.dp),tint=palette.primary) }
        else LibraryArt(artwork,Modifier.size(40.dp).clip(rowArtShape(8.dp)),rounded=false,sizeHint=40.dp)
        Text(name,Modifier.weight(1f).steadyLine(OtoType.body),style=OtoType.body,maxLines=1,overflow=TextOverflow.Ellipsis)
        CheckMark(saved,palette.primary,Modifier.semantics { contentDescription=if(saved) "Guardado" else "No guardado" })
    }
}


private data class HomeShortcut(val key: String, val title: String, val artwork: String?, val action: () -> Unit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaelestiaHome(shelves: List<Shelf>?, lists: List<LocalPlaylist>, liked: LocalPlaylist, history: List<Heard>,
    moods: List<String>, mood: String?, onMood: (String) -> Unit, error: LoadProblem?, onRetry: () -> Unit,
    onLocal: (String) -> Unit, onOpen: (YTItem) -> Unit, remoteCard: @Composable (YTItem, Dp) -> Unit,
    hasPersonal: Boolean, personal: @Composable () -> Unit) {
    var filter by remember { mutableIntStateOf(0) }
    var moodMenu by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }
    val visibleShelves = remember(shelves, filter) {
        shelves.orEmpty().mapNotNull { shelf ->
            val items = shelf.items.filter { when(filter) { 1 -> it is SongItem || it is AlbumItem; 2 -> it is PlaylistItem; else -> true } }
            if(items.isEmpty()) null else shelf.copy(items = items)
        }
    }
    val currentOnLocal by rememberUpdatedState(onLocal)
    val currentOnOpen by rememberUpdatedState(onOpen)
    val shortcuts = remember(filter, liked, lists, history, visibleShelves) {
        buildList {
            if(filter != 1) {
                add(HomeShortcut("local:${liked.id}", liked.name, liked.songs.firstOrNull()?.artwork) { currentOnLocal(liked.id) })
                lists.take(8).forEach { list -> add(HomeShortcut("local:${list.id}", list.name, list.songs.firstOrNull()?.artwork) { currentOnLocal(list.id) }) }
            }
            if(filter != 2) history.take(8).forEach { song -> add(HomeShortcut("remote:${song.id}", song.title, song.artwork) { currentOnOpen(song.toSong()) }) }
            visibleShelves.flatMap { it.items }.take(12).forEach { item -> add(HomeShortcut("remote:${item.id}", item.title, item.thumbnail) { currentOnOpen(item) }) }
        }.distinctBy { it.key }.take(8)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFloatingDockInset.current), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "filters", contentType = "filters") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Todo", "Música", "Listas").forEachIndexed { index, label ->
                    FilterChip(selected = filter == index, onClick = { filter = index }, label = { Text(label) }, shape = CircleShape, border = null,
                        colors = FilterChipDefaults.filterChipColors(containerColor = Color.White.copy(.08f), selectedContainerColor = Color.White, selectedLabelColor = Color(0xFF121212)))
                }
                Spacer(Modifier.weight(1f))
                if(moods.isNotEmpty()) Box {
                    FilterChip(selected = mood != null, onClick = { moodMenu = true }, label = { Text(mood ?: "Ánimo", style = OtoType.rowSub, maxLines = 1) }, trailingIcon = { Icon(androidx.compose.material.icons.Icons.Rounded.ArrowDropDown, null, Modifier.size(18.dp)) }, shape = CircleShape, border = null, colors = FilterChipDefaults.filterChipColors(containerColor = Color.White.copy(.08f)))
                    LibraryDropdownMenu(moodMenu, { moodMenu = false }) {
                        moods.forEach { label -> DropdownMenuItem(text = { Text(label) }, onClick = { moodMenu = false; onMood(label) }) }
                    }
                }
            }
        }
        if(shortcuts.isNotEmpty()) item(key = "shortcuts") {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if(maxWidth >= 560.dp) 4 else 2
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shortcuts.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { item ->
                                Row(Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(.08f)).clickable(onClick = item.action), verticalAlignment = Alignment.CenterVertically) {
                                    LibraryArt(item.artwork, Modifier.size(48.dp), rounded = false, sizeHint = 48.dp)
                                    Text(item.title, Modifier.weight(1f).padding(horizontal = 8.dp), style = OtoType.rowTitle.copy(fontSize = 12.sp, lineHeight = 16.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        if(filter == 0 && mood == null && hasPersonal) item(key = "personal") { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { personal() } }
        if(error != null) item { LoadNotice(error, onRetry = onRetry) }
        if(shelves == null && error == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        visibleShelves.forEachIndexed { index, shelf -> item(key = "shelf:$index:${shelf.title}", contentType = "shelf") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val key = "$index:${shelf.title}"
                val all = key in expanded
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(shelf.title, Modifier.weight(1f), style = OtoType.section, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { expanded = if(all) expanded - key else expanded + key }, Modifier.offset(x = 12.dp)) { Text(if(all) "Mostrar menos" else "Mostrar todos", style = OtoType.rowSub, color = Color.White.copy(.65f)) }
                }
                AdaptiveCovers(144.dp, 16.dp) { widths ->
                    if(all) FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        shelf.items.forEachIndexed { i, item -> remoteCard(item, widths[i % widths.size]) }
                    } else Row(Modifier.bleed().horizontalScroll(rememberScrollState()).padding(horizontal = Bleed), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        shelf.items.take(8).forEachIndexed { i, item -> remoteCard(item, widths[i % widths.size]) }
                    }
                }
            }
        } }
        if(shelves != null && visibleShelves.isEmpty()) item { Text("No hay recomendaciones de este tipo por ahora", style = OtoType.rowSub, color = Color.White.copy(.5f)) }
    }
}

/** El mismo reparto de píxeles que la cuadrícula, también para filas desplazables. */
@Composable
internal fun AdaptiveCovers(minWidth: Dp, spacing: Dp, content: @Composable (List<Dp>) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val widths = remember(constraints.maxWidth, minWidth, spacing, density) {
            with(GridCells.Adaptive(minWidth)) {
                with(density) {
                    calculateCrossAxisCellSizes(constraints.maxWidth, spacing.roundToPx()).map { it.toDp() }
                }
            }
        }
        content(widths)
    }
}

/** La página de Ajustes para traer listas de YouTube Music (la de Spotify es «Importar»). */
private const val IMPORT_YOUTUBE = "Importar de YouTube Music"
