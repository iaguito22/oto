package io.github.iaguito22.oto.ui.menu

import io.github.iaguito22.oto.recap.RecapCover
import io.github.iaguito22.oto.recap.RecapStories
import io.github.iaguito22.oto.recap.recapHours
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.sp
import sh.calvin.reorderable.rememberReorderableLazyGridState
import java.text.Collator
import java.util.Locale
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.exoplayer.offline.Download
import com.metrolist.innertube.models.Album
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.BuildConfig
import io.github.iaguito22.oto.CROSSFADE_CHOICES
import io.github.iaguito22.oto.DropStyle
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.LoopMode
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.SmartMixMode
import io.github.iaguito22.oto.StemMixMode
import io.github.iaguito22.oto.QualityMode
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.Storage
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjMood
import io.github.iaguito22.oto.dj.Smart
import io.github.iaguito22.oto.dj.stems.StemModelManager
import io.github.iaguito22.oto.dj.stems.StemModelState
import io.github.iaguito22.oto.importer.ImportSource
import io.github.iaguito22.oto.playback.PlayerConnection
import io.github.iaguito22.oto.playback.CollectionPlayback
import io.github.iaguito22.oto.playback.collectionPlayback
import io.github.iaguito22.oto.playback.toggleCollection
import io.github.iaguito22.oto.toHeard
import io.github.iaguito22.oto.toSong
import io.github.iaguito22.oto.playback.SleepTimer
import io.github.iaguito22.oto.playback.SongArtists
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private enum class View { Tabs, Recent, Search, Page, Settings, Import, Account, Report }

/** Qué se ve: la vista y, en las páginas, cuántas hay apiladas (cada una entra como un paso más hondo). */
private data class Nav(val view: View, val depth: Int)

/** Una canción mantenida pulsada. [list]: la lista tuya en la que está, si es una. */
private data class Held(val song: SongItem, val list: String? = null)

/** Pedir un nombre: para una lista nueva, para renombrar [rename] o para renombrar la carpeta [folder]. */
private data class Naming(val rename: LocalPlaylist? = null, val folder: String? = null, val newFolder: Boolean = false)

/**
 * Un aviso de abajo. Con [undo] dura más y lleva «Deshacer»; [commit] hace de verdad lo avisado cuando el aviso se va
 * sin deshacerlo (o lo tapa otro, o se cierra el Menú).
 */
internal class Notice(val text: String, val undo: (() -> Unit)? = null, val commit: (() -> Unit)? = null)

/** El id con el que una carpeta suena como una lista (y se vuelve a abrir desde lo que suena). */
const val FOLDER_PREFIX = "folder:"

/**
 * Lo que sale al subir la gota: pestañas Tu música | Explorar, el buscador abajo (al alcance del pulgar) y los
 * ajustes en la esquina. Buscar, un álbum, un artista, una lista o los ajustes se abren dentro de la misma hoja
 * y atrás vuelve. Mantener una canción abre lo que se puede hacer con ella.
 */
@OptIn(FlowPreview::class)
@Composable
fun MenuSheet(
    connection: PlayerConnection,
    currentId: String?,
    /** Abierto: cerrado sigue montado (ver [io.github.iaguito22.oto.ui.isla.SheetHost]), pero sin atender a atrás. */
    open: Boolean,
    onClose: () -> Unit,
    onTutorial: () -> Unit,
    onDevices: () -> Unit,
    vm: MenuViewModel = viewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val app = LocalContext.current.applicationContext as OtoApp
    val prefs = app.prefs
    val hasRemoteDevice by remember(app) {
        app.devices.link.remote.map { it != null }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = app.devices.link.remote.value != null)
    val memory = remember { MenuMemory.of() }
    val history by prefs.history.collectAsStateWithLifecycle(initialValue = null)
    val savedLists by prefs.playlists.collectAsStateWithLifecycle(initialValue = null)
    val savedLiked by prefs.likedList.collectAsStateWithLifecycle(initialValue = null)
    val pinned by prefs.pinned.collectAsStateWithLifecycle(initialValue = emptySet())
    val recents by memory.recents.collectAsStateWithLifecycle(initialValue = null)
    val played by memory.played.collectAsStateWithLifecycle(initialValue = emptyMap())
    // Aquí y no en «Todas tus listas»: al abrirla ya se sabe el orden y la cuadrícula se compone antes de la animación,
    // no a mitad (componerla son ~40 ms: un salto en medio del deslizamiento).
    val flipped by prefs.sortFlipped.collectAsStateWithLifecycle(initialValue = emptySet())
    val listsSort by memory.listsSort.collectAsStateWithLifecycle(initialValue = null)
    val source by connection.source.collectAsStateWithLifecycle()
    val np by connection.state.collectAsStateWithLifecycle()
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()

    // ---- Avisos y lo que se puede deshacer ----
    // Quitar algo no lo borra al momento: desaparece de la vista ([gone]) y se borra de verdad cuando el aviso se va
    // sin «Deshacer». Así deshacer lo deja exactamente como estaba (en su sitio, y una descarga sin volver a bajarla).
    var notice by remember { mutableStateOf<Notice?>(null) }
    var gone by remember { mutableStateOf(emptySet<String>()) }
    val settle = { n: Notice? -> n?.commit?.invoke(); Unit }
    val post = { n: Notice -> settle(notice); notice = n }
    val say = { text: String -> post(Notice(text)) }
    val removeLater = { key: String, text: String, act: suspend () -> Unit ->
        gone = gone + key
        post(
            Notice(
                text,
                undo = { gone = gone - key },
                commit = {
                    app.scope.launch {
                        act()
                        // Que llegue antes lo guardado: si no, asoma un instante lo quitado.
                        delay(400)
                        withContext(Dispatchers.Main) { gone = gone - key }
                    }
                },
            ),
        )
    }
    LaunchedEffect(notice) {
        val n = notice ?: return@LaunchedEffect
        delay(if (n.undo != null) UNDO_MS else NOTICE_MS)
        if (notice === n) { notice = null; settle(n) }
    }
    val pending by rememberUpdatedState(notice)
    DisposableEffect(Unit) { onDispose { settle(pending) } }

    // Lo quitado y aún sin borrar ya no se ve en ningún sitio.
    val playlists = remember(savedLists, gone) {
        savedLists?.filter { "l:${it.id}" !in gone }?.map { l -> if (gone.none { it.startsWith("s:${l.id}:") }) l else l.copy(songs = l.songs.filter { "s:${l.id}:${it.id}" !in gone }) }
    }
    val liked = remember(savedLiked, gone) {
        savedLiked?.let { l -> if (gone.none { it.startsWith("s:$LIKED_ID:") }) l else l.copy(songs = l.songs.filter { "s:$LIKED_ID:${it.id}" !in gone }) }
    }

    // El gusto (para la búsqueda) y las listas hechas con lo tuyo (para Explorar) se rehacen al cambiar lo guardado o
    // lo oído, y cada canción que empieza cambia el historial. Con muchas listas rehacerlas cuesta segundos y el
    // cálculo no se corta a medias: pasando canciones rápido se amontonaban hasta dejar el móvil sin memoria. Así se
    // espera a que el historial pare quieto un momento, y collectLatest no empieza uno sin que acabe el anterior.
    // Con la hoja cerrada no se mira nada (oyendo música con la app delante, cada canción lo rehacía para nadie): la
    // primera vez se hace al abrir la app y luego al abrir la hoja, si algo cambió.
    var smart by remember { mutableStateOf(emptyList<LocalPlaylist>()) }
    var recap by remember { mutableStateOf<io.github.iaguito22.oto.dj.Recap?>(null) }
    val shown by rememberUpdatedState(open)
    LaunchedEffect(Unit) {
        var done = false
        snapshotFlow { Triple(history, savedLiked, savedLists).takeIf { shown || !done } }
            .filterNotNull()
            .distinctUntilChanged()
            .debounce(RECOMPUTE_MS)
            .collectLatest { (h, lk, l) ->
                vm.taste = withContext(Dispatchers.Default) {
                    Taste.of(h.orEmpty().asSequence() + lk?.songs.orEmpty() + l.orEmpty().asSequence().flatMap { it.songs })
                }
                if (h == null || l == null) return@collectLatest
                smart = withContext(Dispatchers.Default) {
                    runCatching { Smart.lists(l, lk?.songs.orEmpty(), h, app.plays.all(), System.currentTimeMillis()) }.getOrDefault(emptyList())
                }
                recap = withContext(Dispatchers.Default) { runCatching { io.github.iaguito22.oto.dj.Recap.of(app.plays.all()) }.getOrNull() }
                done = true
            }
    }
    // Cuándo sonó cada lista o carpeta: Tu música enseña primero las que has oído hace menos.
    LaunchedEffect(Unit) {
        connection.source.collect { src ->
            val id = src?.local ?: return@collect
            if (id == DOWNLOADS_ID || id == LIKED_ID) return@collect
            memory.markPlayed(if (id.startsWith(FOLDER_PREFIX)) "d:" + id.removePrefix(FOLDER_PREFIX) else id, System.currentTimeMillis())
        }
    }
    // Recolocando la fila de arriba de Tus listas: cada una se arrastra a su sitio, hasta «Listo».
    var arranging by remember { mutableStateOf(false) }
    var djMenu by remember { mutableStateOf(false) }
    val djMood by connection.djMood.collectAsStateWithLifecycle()
    val djMode by connection.djMode.collectAsStateWithLifecycle()
    val spots by prefs.spots.collectAsStateWithLifecycle(initialValue = null)
    val focus = LocalFocusManager.current
    val haptics = LocalHapticFeedback.current
    val searchFocus = remember { FocusRequester() }
    var searchFocused by remember { mutableStateOf(false) }
    val musicList = rememberLazyListState()
    val exploreList = rememberLazyListState()
    var settings by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf<Held?>(null) }
    var naming by remember { mutableStateOf<Naming?>(null) }
    var listMenu by remember { mutableStateOf<LocalPlaylist?>(null) }
    var moving by remember { mutableStateOf<LocalPlaylist?>(null) }
    var folderMenu by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var filling by remember { mutableStateOf<String?>(null) }
    val folders by prefs.folders.collectAsStateWithLifecycle(initialValue = emptySet())
    var saving by remember { mutableStateOf<Saving?>(null) }
    var importing by remember { mutableStateOf(false) }
    // De dónde se importa: Spotify o YouTube Music. Lo elige la fila de Ajustes.
    var importYouTube by remember { mutableStateOf(false) }
    var accounting by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    val savedDownloadLists by prefs.downloadLists.collectAsStateWithLifecycle(initialValue = null)
    val savedDownloadSongs by prefs.downloadSongs.collectAsStateWithLifecycle(initialValue = emptyList())
    val downloadLists = remember(savedDownloadLists, gone) { savedDownloadLists?.filterTo(HashSet()) { "dl:$it" !in gone } }
    val downloadSongs = remember(savedDownloadSongs, gone) { savedDownloadSongs.filter { "ds:${it.id}" !in gone } }
    val downloadStates by app.downloads.states.collectAsStateWithLifecycle()
    val saver by prefs.dataSaver.collectAsStateWithLifecycle(initialValue = false)
    val context = LocalContext.current
    val waitsForWifi = { saver && context.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered }

    val view = when {
        accounting -> View.Account
        reporting -> View.Report
        // Tocar el buscador vacío enseña lo buscado hace poco, encima de lo que hubiera abierto.
        searchFocused && s.query.isBlank() -> View.Recent
        importing -> View.Import
        settings -> View.Settings
        s.pages.isNotEmpty() -> View.Page
        s.query.isNotBlank() -> View.Search
        else -> View.Tabs
    }
    val top = s.pages.lastOrNull()
    val downloadsOpen = view == View.Page && top == Page.Downloads
    BackHandler(open && view != View.Tabs) {
        when (view) {
            View.Account -> accounting = false
            View.Report -> reporting = false
            View.Recent -> focus.clearFocus()
            View.Import -> importing = false
            View.Settings -> settings = false
            View.Page -> vm.closeDetail()
            View.Search -> { vm.onQuery(""); focus.clearFocus() }
            View.Tabs -> Unit
        }
    }
    // Después del de arriba: con algo flotando, atrás lo cierra primero.
    BackHandler(open && (held != null || naming != null || listMenu != null || saving != null || moving != null || folderMenu != null || creating || filling != null || djMenu)) {
        held = null; naming = null; listMenu = null; saving = null; moving = null; folderMenu = null; creating = false; filling = null; djMenu = false
    }
    BackHandler(open && arranging && view == View.Tabs) { arranging = false }

    // Al cerrarse, vuelve a como se abre siempre: «Tu música» arriba del todo, sin páginas, ajustes ni nada flotando.
    LaunchedEffect(open) {
        if (open) return@LaunchedEffect
        held = null; naming = null; listMenu = null; saving = null; moving = null; folderMenu = null; creating = false; filling = null
        arranging = false; djMenu = false
        settle(notice); notice = null
        settings = false; importing = false; accounting = false; reporting = false
        focus.clearFocus()
        vm.closeAll()
        pager.scrollToPage(0)
        musicList.scrollToItem(0)
        exploreList.scrollToItem(0)
    }

    val play: (SongItem) -> Unit = { focus.clearFocus(); connection.play(it); onClose() }
    val hold: (SongItem, String?) -> Unit = { song, list ->
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        focus.clearFocus()
        held = Held(song, list)
    }
    // Buscar desde cero (escribiendo o desde lo reciente) con algo abierto lleva a los resultados: si no, se buscaba
    // detrás, sin verse.
    val search = { q: String ->
        if (q.isNotBlank() && s.query.isBlank()) { settings = false; importing = false; vm.closeAll() }
        vm.onQuery(q)
    }
    val rememberSearch = { item: YTItem? ->
        val q = s.query
        scope.launch {
            if (q.trim().length >= 2) memory.remember(Recent.query(q))
            item?.let(Recent::of)?.let { memory.remember(it) }
        }
    }
    // «Mover»: lo que está en la fila de arriba se recoloca ahí; lo demás, en «Todas tus listas».
    val arrange = { key: String ->
        if (view == View.Tabs && (key == "dj" || key == LIKED_ID || key in pinned)) arranging = true else vm.openLists(arranging = true)
    }
    val canArrange = view == View.Tabs || top is Page.Lists

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(Oto.colors.textFaint))
            }
            Row(Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.sm, top = Space.md, bottom = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                // Fuera de las pestañas (ajustes, descargas) su indicador se apaga: ahí no estás en ninguna.
                Tabs(pager, dim = downloadsOpen || view == View.Settings || view == View.Import || view == View.Account || view == View.Report, onSelect = { i ->
                    // La pestaña en la que ya estás sube arriba del todo.
                    if (view == View.Tabs && pager.currentPage == i) {
                        scope.launch { (if (i == 0) musicList else exploreList).animateScrollToItem(0) }
                        return@Tabs
                    }
                    settings = false; importing = false; accounting = false; reporting = false; vm.closeAll(); vm.onQuery(""); focus.clearFocus()
                    scope.launch { pager.animateScrollToPage(i, animationSpec = Motion.spatial()) }
                })
                Spacer(Modifier.weight(1f))
                RoundIcon(R.drawable.ic_download_for_offline, selected = downloadsOpen) {
                    settings = false; importing = false; accounting = false; reporting = false; focus.clearFocus()
                    if (downloadsOpen) vm.closeDetail() else vm.openDownloads()
                }
                RoundIcon(R.drawable.ic_link_devices, description = "Dispositivos") {
                    focus.clearFocus()
                    onDevices()
                }
                RoundIcon(R.drawable.ic_settings, selected = settings) { settings = !settings; importing = false; accounting = false; reporting = false; focus.clearFocus() }
            }

            val fadeColor = androidx.compose.ui.graphics.lerp(Oto.colors.base, Oto.colors.glass.copy(alpha = 1f), 0.22f).copy(alpha = 0.92f)
            Box(
                Modifier
                    .weight(1f)
                    .drawWithCache {
                        val fade = 28.dp.toPx()
                        val brush = Brush.verticalGradient(listOf(Color.Transparent, fadeColor), startY = size.height - fade, endY = size.height)
                        val topLeft = Offset(0f, size.height - fade)
                        val rectSize = Size(size.width, fade)
                        onDrawWithContent {
                            drawContent()
                            drawRect(brush, topLeft, rectSize)
                        }
                    },
            ) {
                // Mantiene «Tu música» y «Explorar» montados al abrir DJ, listas o Ajustes: volver no recompone toda la biblioteca.
                val tabsActive = view == View.Tabs
                // Tras asentarse el menú, prepara la otra página una sola vez. No adelantar
                // la petición de red ni componer durante un gesto o la animación de entrada.
                var preloadExplore by remember { mutableStateOf(false) }
                val canPreload = !preloadExplore && open && tabsActive && s.shelves != null &&
                    !pager.isScrollInProgress && !musicList.isScrollInProgress
                LaunchedEffect(canPreload) {
                    if (canPreload && !preloadExplore) {
                        delay(750)
                        preloadExplore = true
                    }
                }
                val tabsAlpha = animateFloatAsState(if (tabsActive) 1f else 0f, tween(if (tabsActive) Motion.EFFECTS else Motion.EFFECTS_FAST), label = "tabsAlpha")
                val tabsShift = animateFloatAsState(if (tabsActive) 0f else -1f, spring(dampingRatio = 0.85f, stiffness = 420f), label = "tabsShift")
                val tabsPlaced by remember { derivedStateOf { tabsActive || tabsAlpha.value > 0.01f } }
                val playingNow = LocalPlaying.current
                CompositionLocalProvider(LocalPlaying provides (playingNow && tabsActive)) {
                    HorizontalPager(
                        pager,
                        Modifier
                            .fillMaxSize()
                            .layout { measurable, constraints ->
                                val p = measurable.measure(constraints)
                                layout(p.width, p.height) {
                                    p.place(0, if (tabsPlaced) 0 else constraints.maxHeight * 3)
                                }
                            }
                            .graphicsLayer {
                                alpha = tabsAlpha.value
                                translationX = tabsShift.value * size.width / 14f
                            },
                        beyondViewportPageCount = if (preloadExplore) 1 else 0,
                        userScrollEnabled = !arranging && tabsActive,
                    ) { page ->
                        KeepPageComposed()
                        // Fuera de la vista sigue montada: sus barras de «sonando» y el disco del DJ, quietos.
                        val onScreen by remember(page) { derivedStateOf { pager.currentPage == page } }
                        CompositionLocalProvider(LocalPlaying provides (LocalPlaying.current && onScreen)) {
                            val launchDj: (DjMode) -> Unit = { mode ->
                                if (playlists.orEmpty().all { it.songs.isEmpty() } && liked?.songs.isNullOrEmpty()) say("El DJ aprende de tus listas: guarda algo primero")
                                else { connection.playDj(mode, onFail = { say("El DJ no ha podido empezar") }); onClose() }
                            }
                            if (page == 0) YourMusic(history, liked, playlists, pinned, folders, played, currentId, play, onHold = { hold(it, null) }, onOpen = vm::openLocal, onFolder = vm::openFolder, onNew = { creating = true },
                                dj = source?.kind == "DJ" && np.playing,
                                djMood = djMood,
                                djMode = djMode,
                                onDj = vm::openDj,
                                onDjAdhd = { launchDj(DjMode.Adhd) },
                                onDjMood = { m -> haptics.performHapticFeedback(HapticFeedbackType.SegmentTick); connection.setDjMood(m) },
                                onListMenu = { listMenu = it },
                                onFolderMenu = { folderMenu = it },
                                arranging = arranging, onDoneArranging = { arranging = false },
                                onReorder = { ids, s -> scope.launch { prefs.orderLists(ids); if (s.isNotEmpty()) prefs.setSpots(s) } },
                                spots = spots, onDjMenu = { djMenu = true }, onAll = { vm.openLists() }, state = musicList)
                            else Explore(
                                s, smart, currentId, play, onHold = { hold(it, null) }, onOpen = vm::open, onSmart = vm::openSmart, onRetry = vm::loadHome,
                                recap = recap, onRecap = vm::openRecap,
                                onChip = vm::onChip, state = exploreList,
                            )
                        }
                    }
                }
                AnimatedContent(
                    targetState = if (view == View.Tabs) null else Nav(view, s.pages.size),
                    transitionSpec = {
                        val t = targetState
                        val i = initialState
                        val deeper = when {
                            t == null -> false
                            i == null -> true
                            else -> t.view.ordinal > i.view.ordinal || (t.view == i.view && t.depth > i.depth)
                        }
                        val d = if (deeper) 1 else -1
                        (fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) + slideInHorizontally(spring(dampingRatio = 0.85f, stiffness = 420f)) { d * it / 10 }) togetherWith
                            (fadeOut(tween(Motion.EFFECTS_FAST)) + slideOutHorizontally(tween(Motion.EFFECTS_FAST)) { -d * it / 14 })
                    },
                    modifier = Modifier.fillMaxSize(),
                    label = "menuView",
                ) { nav ->
                    if (nav != null) when (nav.view) {
                        View.Tabs -> Unit
                    View.Recent -> Recents(
                        recents,
                        onPick = { r ->
                            scope.launch { memory.remember(r) }
                            val item = r.item()
                            if (item == null) search(r.title) else vm.open(item)
                            focus.clearFocus()
                        },
                        onForget = { r -> scope.launch { memory.forget(r) } },
                    )
                    View.Search -> Column {
                        Filters(s.filter, vm::onFilter)
                        Results(
                            s, currentId,
                            play = { rememberSearch(null); play(it) },
                            onHold = { hold(it, null) },
                            onOpen = { focus.clearFocus(); rememberSearch(it); vm.open(it) },
                            // El resultado principal se pone sin abrirlo: lo suyo (un álbum, lo más oído de un artista) entero.
                            onPlayItem = { item, done ->
                                rememberSearch(item)
                                scope.launch {
                                    val songs = vm.songsOf(item)
                                    done()
                                    if (songs == null) say("No se ha podido poner «${item.title}»")
                                    else { focus.clearFocus(); connection.playAll(songs, null, item); onClose() }
                                }
                            },
                        )
                    }
                    View.Page -> when (val p = s.pages.getOrNull(nav.depth - 1)) {
                        is Page.Remote -> if (p.item is ArtistItem) ArtistView(
                            p, currentId, onBack = vm::closeDetail,
                            onPlay = { songs, i -> connection.playArtist(songs, i, p.item as ArtistItem, p.shelves.flatMap { it.items }.filterIsInstance<AlbumItem>()); onClose() },
                            play = play, onOpen = vm::open, onHold = { hold(it, null) },
                        ) else DetailView(
                            p, currentId, onBack = vm::closeDetail,
                            playback = collectionPlayback(source, np.id, np.playing, item = p.item),
                            onPlay = { songs, i ->
                                if (i != null || !connection.toggleCollection(item = p.item)) {
                                    connection.playAll(songs, i, p.item)
                                    onClose()
                                }
                            }, onHold = { hold(it, null) },
                            onSave = { songs -> saving = Saving(songs.map { it.toHeard() }, p.item.title, count(songs.size), p.item.thumbnail) },
                        )
                        is Page.Local -> LocalView(
                            flipped,
                            if (p.id == LIKED_ID) liked else playlists?.firstOrNull { it.id == p.id }, currentId, onBack = vm::closeDetail,
                            playback = collectionPlayback(source, np.id, np.playing, localId = p.id),
                            onPlay = { list, i, newest ->
                                if (i != null || !connection.toggleCollection(localId = list.id)) {
                                    connection.playLocal(list, i, newest)
                                    onClose()
                                }
                            },
                            onHold = { song -> hold(song, p.id) }, onMenu = { listMenu = it },
                            downloaded = p.id in downloadLists.orEmpty(), downloadStates = downloadStates,
                            play = play, onHoldOther = { hold(it, null) },
                            onAdd = { list, h -> scope.launch { if (list.id == LIKED_ID) prefs.setLiked(h, true) else prefs.addToPlaylist(list.id, h) } },
                            onFind = { searchFocus.requestFocus() },
                        )
                        is Page.Recap -> {
                            val known = remember(history, liked, playlists) {
                                (history.orEmpty() + liked?.songs.orEmpty() + playlists.orEmpty().flatMap { it.songs }).filter { it.artwork != null }.associate { it.id to it.artwork }
                            }
                            RecapView(p.recap, currentId, { known[it] }, onBack = vm::closeDetail,
                                onPlay = { song -> play(Heard(song.id, song.title, song.artist, known[song.id], song.artistId).toSong()) },
                                onArtist = vm::openArtist)
                        }
                        is Page.Smart -> SmartView(
                            p.list, currentId, onBack = vm::closeDetail,
                            onPlay = { i -> connection.playLocal(p.list, i, false); onClose() },
                            onHold = { hold(it, null) },
                            onSave = { saving = Saving(p.list.songs, p.list.name, count(p.list.songs.size), p.list.songs.firstOrNull()?.artwork) },
                        )
                        Page.Downloads -> DownloadsView(
                            currentId, gone = gone, onBack = vm::closeDetail, onOpen = vm::openLocal, play = play,
                            onPlayAll = { list -> connection.playLocal(list, null, false); onClose() }, onHold = { hold(it, null) },
                            onRemoveList = { l -> removeLater("dl:${l.id}", "«${l.name}» ya no está descargada") { prefs.setDownloadList(l.id, false) } },
                            onRemoveSong = { h -> removeLater("ds:${h.id}", "«${h.title}» ya no está descargada") { prefs.setDownloadSong(h, false) } },
                        )
                        is Page.Folder -> FolderView(
                            p.name, playlists.orEmpty().filter { it.folder == p.name }, onBack = vm::closeDetail, onOpen = vm::openLocal,
                            onPlay = { lists -> connection.playLocal(LocalPlaylist(FOLDER_PREFIX + p.name, p.name, lists.flatMap { it.songs }.distinctBy { it.id }), null, false); onClose() },
                            onMenu = { folderMenu = p.name },
                            onAdd = { filling = p.name },
                            onListMenu = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); listMenu = it },
                        )
                        is Page.Lists -> AllListsView(
                            shelfOf(playlists.orEmpty(), folders), played, downloadLists.orEmpty(), listsSort, arranging = p.arranging,
                            onBack = vm::closeDetail,
                            onOpen = { e -> if (e.folder != null) vm.openFolder(e.folder) else vm.openLocal(e.lists.first().id) },
                            onMenu = { e -> if (e.folder != null) folderMenu = e.folder else listMenu = e.lists.first() },
                            onNew = { creating = true },
                            onDoneArranging = { vm.openLists(arranging = false) },
                            onMove = { ids -> scope.launch { prefs.orderLists(ids) } },
                        )
                        is Page.Dj -> DjPage(
                            connection,
                            playing = source?.kind == "DJ" && np.playing,
                            onBack = vm::closeDetail,
                            onStart = { mode ->
                                if (playlists.orEmpty().all { it.songs.isEmpty() } && liked?.songs.isNullOrEmpty()) say("El DJ aprende de tus listas: guarda algo primero")
                                else { connection.playDj(mode, onFail = { say("El DJ no ha podido empezar") }); onClose() }
                            },
                        )
                        null -> Unit
                    }
                    View.Settings -> Settings(connection = connection, onBack = { settings = false }, onTutorial = onTutorial, onImport = { importYouTube = false; importing = true }, onImportYouTube = { importYouTube = true; importing = true }, onAccount = { accounting = true }, onReport = { reporting = true })
                    View.Report -> ReportView(onBack = { reporting = false })
                    View.Account -> AccountView(onBack = { accounting = false }, onSignedIn = vm::loadHome)
                    View.Import -> Import(youtube = importYouTube, onBack = { importing = false }, onLists = {
                        importing = false; settings = false
                        scope.launch { pager.animateScrollToPage(0, animationSpec = Motion.spatial()) }
                    })
                }
                }
            }

            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                androidx.compose.animation.AnimatedVisibility(
                    notice != null,
                    enter = fadeIn(tween(Motion.EFFECTS)) + scaleIn(spring(dampingRatio = 0.7f, stiffness = 600f), initialScale = 0.9f),
                    exit = fadeOut(tween(Motion.EFFECTS_FAST)) + scaleOut(tween(Motion.EFFECTS_FAST), targetScale = 0.95f),
                ) {
                    var last by remember { mutableStateOf<Notice?>(null) }
                    notice?.let { last = it }
                    last?.let { n -> NoticePill(n) { notice = null; n.undo?.invoke() } }
                }
            }
            // Entrando con Google, el teclado es para la contraseña: el buscador sobra.
            if (view != View.Account && view != View.Report) SearchField(
                s.query, s.searching, onQuery = search,
                onSearch = { rememberSearch(null); focus.clearFocus() },
                focus = searchFocus,
                onFocus = { searchFocused = it },
            )
        }

        // ---- Lo que flota encima: acciones de una canción, opciones de una lista y pedir un nombre ----

        Floating(held, onDismiss = { held = null }) { h ->
            SongActions(
                h,
                onNext = {
                    connection.playNext(h.song)
                    say("«${h.song.title}» va después de esta")
                    held = null
                },
                onEnqueue = {
                    connection.enqueue(h.song)
                    say("«${h.song.title}» añadida a la cola")
                    held = null
                },
                onStartDj = {
                    held = null
                    connection.playDjFrom(h.song, onFail = { say("El DJ no ha podido empezar") })
                    onClose()
                },
                onSave = { held = null; saving = Saving(h.song.toHeard()) },
                onRemoteQueue = if (hasRemoteDevice) ({
                    held = null
                    scope.launch {
                        try {
                            app.devices.addToRemoteQueue(h.song.toHeard())
                            say("«${h.song.title}» añadida a la cola del ordenador")
                        } catch (e: Exception) {
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            say(e.message ?: "No se pudo añadir al ordenador")
                        }
                    }
                }) else null,
                // Suelta: se puede quitar; dentro de una lista descargada ya está (se quita con la lista).
                download = when {
                    downloadSongs.any { it.id == h.song.id } -> false
                    h.song.id in downloadStates -> null
                    else -> true
                },
                onDownload = {
                    held = null
                    val song = h.song.toHeard()
                    if (downloadSongs.none { it.id == song.id }) {
                        scope.launch { prefs.setDownloadSong(song, true) }
                        say("Descargando «${song.title}»" + (if (waitsForWifi()) " cuando haya wifi" else ""))
                    } else removeLater("ds:${song.id}", "«${song.title}» ya no está descargada") { prefs.setDownloadSong(song, false) }
                },
                onArtist = { id, name -> held = null; vm.openArtist(id, name) },
                onAlbum = { album -> held = null; vm.open(album) },
                onRemove = h.list?.let { list ->
                    {
                        held = null
                        val where = if (list == LIKED_ID) "Me gusta" else savedLists?.firstOrNull { it.id == list }?.name ?: "la lista"
                        removeLater("s:$list:${h.song.id}", "«${h.song.title}» quitada de «$where»") {
                            if (list == LIKED_ID) prefs.setLiked(h.song.toHeard(), false) else prefs.removeFromPlaylist(list, h.song.id)
                        }
                    }
                },
                // En la página de un artista no se ofrece ir a él.
                here = ((top as? Page.Remote)?.item as? ArtistItem)?.id,
                inAlbum = (top as? Page.Remote)?.item is AlbumItem,
            )
        }
        Floating(djMenu.takeIf { it }, onDismiss = { djMenu = false }) {
            val djSub = when (djMode) {
                DjMode.Adhd -> "DJ rápido"
                DjMode.Club -> "DJ"
                DjMode.Normal -> "Mezcla para ti"
            }
            val startFromMenu: (DjMode) -> Unit = { mode ->
                djMenu = false
                if (playlists.orEmpty().all { it.songs.isEmpty() } && liked?.songs.isNullOrEmpty()) say("El DJ aprende de tus listas: guarda algo primero")
                else { connection.playDj(mode, onFail = { say("El DJ no ha podido empezar") }); onClose() }
            }
            FloatHeader({ DjArt(48.dp, source?.kind == "DJ" && np.playing) }, "DJ", djSub)
            ActionRow(R.drawable.ic_play_arrow, "Iniciar DJ") { startFromMenu(DjMode.Club) }
            ActionRow(R.drawable.ic_timer, "Iniciar DJ rápido", trailing = { Text("~42 s", style = OtoType.rowSub, color = Oto.colors.textMuted) }) { startFromMenu(DjMode.Adhd) }
            ActionRow(R.drawable.ic_graphic_eq, "Modos y géneros") { djMenu = false; vm.openDj() }
            ActionRow(R.drawable.ic_swap_horiz, "Mover") { djMenu = false; arranging = true }
        }
        Floating(listMenu, onDismiss = { listMenu = null }) { list ->
            val downloaded = list.id in downloadLists.orEmpty()
            ListActions(
                list,
                pinned = list.id in pinned,
                downloaded = downloaded,
                downloadState = if (downloaded) list.songs.count { downloadStates[it.id] == Download.STATE_COMPLETED } else null,
                onDownload = {
                    listMenu = null
                    if (!downloaded) {
                        scope.launch { prefs.setDownloadList(list.id, true) }
                        say("Descargando «${list.name}»" + (if (waitsForWifi()) " cuando haya wifi" else ""))
                    } else removeLater("dl:${list.id}", "«${list.name}» ya no está descargada") { prefs.setDownloadList(list.id, false) }
                },
                onPin = { listMenu = null; scope.launch { prefs.togglePin(list.id) } },
                onRename = { listMenu = null; naming = Naming(rename = list) },
                onMove = { listMenu = null; moving = list },
                // Suelta: dentro de una carpeta, o abierta, no hay sitio que recolocar.
                onArrange = if (list.folder == null && canArrange) ({ listMenu = null; arrange(list.id) }) else null,
                onDelete = {
                    listMenu = null
                    if ((top as? Page.Local)?.id == list.id) vm.closeDetail()
                    removeLater("l:${list.id}", "«${list.name}» borrada") { prefs.deletePlaylist(list.id) }
                },
            )
        }
        Floating(moving, onDismiss = { moving = null }) { list ->
            MoveTo(list, (playlists.orEmpty().mapNotNull { it.folder } + folders).distinct(), onPick = { folder ->
                moving = null
                scope.launch { prefs.moveToFolder(list.id, folder) }
                say(if (folder == null) "«${list.name}» fuera de la carpeta" else "«${list.name}» en «$folder»")
            })
        }
        Floating(creating.takeIf { it }, onDismiss = { creating = false }) {
            FloatHeader({ IconArt(R.drawable.ic_add, 48.dp) }, "Nueva", "Una lista, o una carpeta para juntar listas")
            ActionRow(R.drawable.ic_queue_music, "Lista") { creating = false; naming = Naming() }
            ActionRow(R.drawable.ic_create_new_folder, "Carpeta") { creating = false; naming = Naming(newFolder = true) }
        }
        Floating(filling, onDismiss = { filling = null }) { folder ->
            FillFolder(folder, playlists.orEmpty()) { list, inside -> scope.launch { prefs.moveToFolder(list.id, if (inside) folder else null) } }
        }
        Floating(folderMenu, onDismiss = { folderMenu = null }) { folder ->
            val inside = playlists.orEmpty().filter { it.folder == folder }
            FolderActions(
                folder,
                inside,
                pinned = "d:$folder" in pinned,
                onPin = { folderMenu = null; scope.launch { prefs.togglePin("d:$folder") } },
                onAdd = { folderMenu = null; filling = folder },
                onRename = { folderMenu = null; naming = Naming(folder = folder) },
                onArrange = if (canArrange && inside.isNotEmpty()) ({ folderMenu = null; arrange("d:$folder") }) else null,
                onUngroup = {
                    folderMenu = null
                    if ((top as? Page.Folder)?.name == folder) vm.closeDetail()
                    scope.launch { prefs.ungroup(folder) }
                    say("Carpeta «$folder» deshecha")
                },
            )
        }
        Floating(naming, onDismiss = { naming = null }) { n ->
            NameField(n, onDone = { name ->
                naming = null
                scope.launch {
                    if (n.newFolder) { prefs.createFolder(name); vm.openFolder(name.trim()) }
                    else if (n.folder != null) { prefs.renameFolder(n.folder, name); vm.renameFolder(n.folder, name.trim()) }
                    else if (n.rename != null) prefs.renamePlaylist(n.rename.id, name)
                    // Una lista vacía se abre: así se ve qué hacer para llenarla.
                    else vm.openLocal(prefs.createPlaylist(name))
                }
            })
        }
        Floating(saving, onDismiss = { saving = null }) { song -> SaveTo(song, onDone = { saving = null }) }
    }
}

/** El aviso: una frase y, si se puede, «Deshacer». Si no cabe, se acortan los nombres y no el final ([fitNames]). */
@Composable
internal fun NoticePill(n: Notice, background: Color = Oto.colors.field, onUndo: () -> Unit) {
    val c = Oto.colors
    Row(
        Modifier
            .padding(bottom = Space.sm)
            .widthIn(max = 360.dp)
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(background)
            .padding(start = 14.dp, end = if (n.undo != null) Space.xs else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val measurer = rememberTextMeasurer()
        BoxWithConstraints(Modifier.weight(1f, fill = false)) {
            val room = constraints.maxWidth
            val text = remember(n, room, measurer) {
                fitNames(n.text) { measurer.measure(it, OtoType.rowSub, softWrap = false, maxLines = 1).size.width <= room }
            }
            // Dos líneas solo para lo que no tiene nombre que acortar, o con la letra del sistema muy grande.
            Text(text, style = OtoType.rowSub, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 4.dp))
        }
        if (n.undo != null) {
            Spacer(Modifier.width(Space.xs))
            Text(
                "Deshacer", style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize), color = c.accent,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onUndo)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

/** Dos pestañas con un indicador que sigue al dedo mientras se desliza entre páginas. [dim]: fuera de ellas, apagado. */
/**
 * Una pestaña, una vez vista, se queda montada aunque salga de la vista. Sin esto, cambiar de «Tu música» a «Explorar»
 * (y volver) componía la página entera otra vez: 35-40 ms, tres o cuatro fotogramas perdidos en cada cambio.
 * La precarga de Explorar espera a que se abra y se asiente el menú.
 */
@Composable
private fun KeepPageComposed() {
    val container = LocalPinnableContainer.current
    DisposableEffect(container) {
        val pin = container?.pin()
        onDispose { pin?.release() }
    }
}

@Composable
private fun Tabs(pager: PagerState, dim: Boolean, onSelect: (Int) -> Unit) {
    val c = Oto.colors
    val labels = listOf("Tu música", "Explorar")
    val lit by animateFloatAsState(if (dim) 0.3f else 1f, tween(Motion.EFFECTS), label = "tabsLit")
    Row(
        Modifier
            .height(40.dp)
            .clip(CircleShape)
            .background(c.field)
            .drawBehind {
                val f = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                val w = size.width / 2
                drawRoundRect(c.accent.copy(alpha = 0.22f * lit), Offset(lerp(0f, w, f) + 3.dp.toPx(), 3.dp.toPx()), Size(w - 6.dp.toPx(), size.height - 6.dp.toPx()), CornerRadius(size.height))
            },
    ) {
        labels.forEachIndexed { i, l ->
            val selected = pager.currentPage == i && !dim
            Box(
                Modifier
                    .width(104.dp)
                    .height(40.dp)
                    .clip(CircleShape)
                    .clickable(remember { MutableInteractionSource() }, null) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                val fg by animateColorAsState(if (selected) c.text else c.textMuted, tween(Motion.EFFECTS), label = "tabFg")
                Text(l, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.08f), color = fg)
            }
        }
    }
}

@Composable
fun RoundIcon(icon: Int, selected: Boolean = false, description: String? = null, onClick: () -> Unit) {
    val c = Oto.colors
    val fill by animateColorAsState(if (selected) c.accent.copy(alpha = 0.18f) else Color.Transparent, tween(Motion.EFFECTS), label = "menuIcon")
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(fill)
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), description, Modifier.size(22.dp), tint = if (selected) c.accent else c.textMuted)
    }
}

@Composable
private fun SearchField(query: String, searching: Boolean, onQuery: (String) -> Unit, onSearch: () -> Unit, focus: FocusRequester, onFocus: (Boolean) -> Unit) {
    val c = Oto.colors
    Row(
        Modifier
            .padding(start = Space.md, end = Space.md, top = Space.sm, bottom = Space.md)
            .fillMaxWidth()
            .height(50.dp)
            .clip(CircleShape)
            .background(c.field)
            .border(1.dp, if (searching) c.accent.copy(.34f) else c.line.copy(alpha = .055f), CircleShape)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(22.dp), tint = if (searching) c.accent else c.textMuted)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            val style = OtoType.body.copy(fontSize = OtoType.body.fontSize * 1.07f)
            if (query.isEmpty()) Text("Canciones, artistas…", style = style, color = c.textFaint)
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = style.copy(color = c.text),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { onFocus(it.isFocused) },
            )
        }
        AnimatedVisibility(query.isNotEmpty(), enter = fadeIn(tween(Motion.EFFECTS)) + scaleIn(initialScale = 0.6f), exit = fadeOut(tween(Motion.EFFECTS_FAST)) + scaleOut(targetScale = 0.6f)) {
            RoundIcon(R.drawable.ic_close) { onQuery("") }
        }
    }
}

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = OtoType.section, color = Oto.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(start = Space.lg, end = Space.lg, top = Space.lg, bottom = Space.sm),
    )
}

/** Un carrusel (de Explorar o de un artista). YouTube repite a veces canciones: las claves llevan la posición. */
private fun LazyListScope.shelves(list: List<Shelf>, currentId: String?, play: (SongItem) -> Unit, onHold: (SongItem) -> Unit, onOpen: (YTItem) -> Unit) {
    itemsIndexed(list, key = { i, it -> "$i:${it.title}" }, contentType = { _, _ -> "shelf" }) { _, shelf ->
        SectionTitle(shelf.title)
        val songs = remember(shelf.items) { shelf.items.filterIsInstance<SongItem>() }
        // Solo canciones: en columnas de cuatro, como «Selecciones rápidas» de YouTube Music. Caben ocho a la vista y no
        // se confunden con los álbumes y las listas, que siguen con su carátula grande.
        if (songs.size == shelf.items.size && songs.size > SONGS_PER_COLUMN) SongColumns(songs, currentId, play, onHold)
        else LazyRow(contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            itemsIndexed(shelf.items, key = { i, it -> "$i:${it.id}" }) { _, item ->
                Card(item, current = item.id == currentId, onClick = { if (item is SongItem) play(item) else onOpen(item) }, onLongClick = (item as? SongItem)?.let { { onHold(it) } })
            }
        }
    }
}

/** Un carrusel de canciones en columnas de [SONGS_PER_COLUMN] filas; se para siempre con una columna al borde. */
@Composable
private fun SongColumns(songs: List<SongItem>, currentId: String?, play: (SongItem) -> Unit, onHold: (SongItem) -> Unit) {
    val state = rememberLazyListState()
    val columns = remember(songs) { songs.chunked(SONGS_PER_COLUMN) }
    LazyRow(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
        contentPadding = PaddingValues(horizontal = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        itemsIndexed(columns, key = { i, _ -> i }) { _, column ->
            // Lo justo para que asome la siguiente columna.
            Column(Modifier.fillParentMaxWidth(0.86f)) {
                column.forEach { song ->
                    val artistLine = remember(song.artists) { song.artists.joinToString { it.name } }
                    SongRow(song.title, artistLine, song.thumbnail, song.id == currentId, onClick = { play(song) }, onLongClick = { onHold(song) })
                }
            }
        }
    }
}

@Composable
private fun Explore(
    s: MenuState,
    smart: List<LocalPlaylist>,
    currentId: String?,
    play: (SongItem) -> Unit,
    onHold: (SongItem) -> Unit,
    onOpen: (YTItem) -> Unit,
    onSmart: (LocalPlaylist) -> Unit,
    onRetry: () -> Unit,
    onChip: (String) -> Unit,
    state: LazyListState,
    recap: io.github.iaguito22.oto.dj.Recap? = null,
    onRecap: (io.github.iaguito22.oto.dj.Recap) -> Unit = {},
) {
    val list = s.shelves
    LaunchedEffect(Unit) { if (s.shelves == null) onRetry() }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = Space.lg)) {
        // Los ánimos de YouTube Music (Relax, Entrenar…): elegir uno rehace lo de debajo con ese ánimo.
        if (s.chips.isNotEmpty()) item(key = "chips") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.xs),
                modifier = Modifier.padding(top = Space.xs),
            ) {
                items(s.chips, key = { it.title }) { chip -> Chip(chip.title, chip.title == s.chip) { onChip(chip.title) } }
            }
        }
        if (recap != null && !recap.empty && s.chip == null) item(key = "recap") { RecapCard(recap) { onRecap(recap) } }
        // Lo hecho con lo tuyo va primero y no espera a YouTube: sale aunque no haya red. Con un ánimo elegido, sobra.
        if (smart.isNotEmpty() && s.chip == null) item(key = "smart") {
            SectionTitle("Hecho con lo tuyo")
            LazyRow(contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                items(smart, key = { it.id }) { l -> PlaylistCard(l, onClick = { onSmart(l) }) }
            }
        }
        val homeErr = s.homeError
        when {
            list == null && homeErr != null -> item(key = "error") {
                Empty(R.drawable.ic_library_music, "No se pudo cargar", homeErr, Modifier.height(320.dp)) { Pill("Reintentar", onRetry, filled = false) }
            }
            list == null -> item(key = "loading") { ShelfSkeleton(3) }
            else -> shelves(list, currentId, play, onHold, onOpen)
        }
    }
}

/** Una lista hecha con lo tuyo: se pone o se guarda como lista tuya, pero no se edita. */
@Composable
private fun SmartView(list: LocalPlaylist, currentId: String?, onBack: () -> Unit, onPlay: (Int?) -> Unit, onHold: (SongItem) -> Unit, onSave: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg)) {
        item(key = "head") {
            PageHeader(onBack, { Mosaic(list.songs, 112.dp) }, list.name, count(list.songs.size) + " · hecha con lo tuyo") {
                Pill("Reproducir", { onPlay(null) }, icon = R.drawable.ic_play_arrow)
                ShuffleButton(list.id)
                RoundAction(R.drawable.ic_add, "Guardar", onClick = onSave)
            }
        }
        itemsIndexed(list.songs, key = { _, it -> it.id }) { i, h ->
            SongRow(h.title, h.artist, h.artwork, h.id == currentId, onClick = { onPlay(i) }, onLongClick = { onHold(h.toSong()) })
        }
    }
}

private val MenuCardShape = RoundedCornerShape(Radius.lg)
private val MenuCardTitleStyle = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Card(item: YTItem, current: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    val c = Oto.colors
    val round = item is ArtistItem
    val size = if (round) 120.dp else 140.dp
    Column(
        Modifier
            .width(size + Space.md)
            .clip(MenuCardShape)
            .combinedClickable(remember { MutableInteractionSource() }, ripple(color = c.text), onLongClick = onLongClick, onClick = onClick)
            .padding(Space.xs + 2.dp),
        horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Art(item.thumbnail, size, if (round) size else Radius.md)
        Spacer(Modifier.height(Space.sm))
        Text(item.title, style = MenuCardTitleStyle, color = if (current) c.accent else c.text, maxLines = if (round) 1 else 2,
            overflow = TextOverflow.Ellipsis, textAlign = if (round) TextAlign.Center else TextAlign.Start)
        val sub = remember(item) {
            when (item) {
                is SongItem -> item.artists.joinToString { it.name }
                is AlbumItem -> listOfNotNull("Álbum", item.year?.toString()).joinToString(" · ")
                is PlaylistItem -> item.author?.name ?: "Lista"
                is ArtistItem -> "Artista"
                else -> ""
            }
        }
        Text(sub, style = OtoType.rowSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Todo · Canciones · Artistas · Álbumes · Listas, en una fila que se desliza. */
@Composable
private fun Filters(selected: Filter, onSelect: (Filter) -> Unit) {
    val c = Oto.colors
    LazyRow(contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.xs), modifier = Modifier.padding(bottom = Space.xs)) {
        items(Filter.entries, key = { it.name }) { f -> Chip(f.label, f == selected) { onSelect(f) } }
    }
}

/** Una píldora que se elige: los filtros de la búsqueda, los ánimos de Explorar, los de Tus listas. */
@Composable
internal fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    val c = Oto.colors
    val bg by animateColorAsState(if (on) c.accent.copy(alpha = 0.22f) else c.field, tween(Motion.EFFECTS), label = "chipBg")
    val fg by animateColorAsState(if (on) c.accent else c.textMuted, tween(Motion.EFFECTS), label = "chipFg")
    Text(
        label, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = fg, maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun Results(
    s: MenuState,
    currentId: String?,
    play: (SongItem) -> Unit,
    onHold: (SongItem) -> Unit,
    onOpen: (YTItem) -> Unit,
    /** Poner lo de un álbum, una lista o un artista sin abrirlo; luego [done]. */
    onPlayItem: (YTItem, done: () -> Unit) -> Unit,
) {
    val searchErr = s.searchError
    when {
        searchErr != null && s.results.isEmpty() -> Empty(R.drawable.ic_search, "La búsqueda falló", searchErr)
        s.results.isEmpty() && s.searching -> Skeleton(modifier = Modifier.padding(Space.md))
        s.results.isEmpty() && s.query.trim().length < 2 -> Empty(R.drawable.ic_search, "Sigue escribiendo", "Con dos letras ya busca.")
        s.results.isEmpty() -> Empty(R.drawable.ic_search, "Sin resultados", "Prueba con otro nombre o con el artista.")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = Space.sm, vertical = Space.xs)) {
            // Canciones, artistas, álbumes y listas mezclados, como en Spotify: lo que no es una canción se abre.
            itemsIndexed(s.results, key = { _, it -> it.id }) { i, item ->
                // Arriba, lo que YouTube Music da por principal (ver Search.rank): en grande y con su botón de poner.
                if (i == 0 && s.filter == Filter.All) TopResult(
                    item, item.id == currentId,
                    onClick = { if (item is SongItem) play(item) else onOpen(item) },
                    onPlay = { done -> if (item is SongItem) { done(); play(item) } else onPlayItem(item, done) },
                    onLongClick = (item as? SongItem)?.let { { onHold(it) } },
                    modifier = Modifier.animateItem(),
                )
                else when (item) {
                    is SongItem -> SongRow(item.title, item.subtitle(), item.thumbnail, item.id == currentId, onClick = { play(item) }, onLongClick = { onHold(item) },
                        modifier = Modifier.animateItem())
                    else -> SongRow(item.title, kind(item), item.thumbnail, false, onClick = { onOpen(item) }, modifier = Modifier.animateItem(), round = item is ArtistItem)
                }
            }
        }
    }
}

/** El resultado principal: carátula grande, nombre, qué es y un botón para ponerlo sin abrirlo. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopResult(item: YTItem, current: Boolean, onClick: () -> Unit, onPlay: (done: () -> Unit) -> Unit, onLongClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = Oto.colors
    val round = item is ArtistItem
    // Un álbum o un artista tarda un momento en llegar: mientras, el botón queda a medias y no se repite.
    var loading by remember(item.id) { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (loading) 0.5f else 1f, tween(Motion.EFFECTS), label = "topPlay")
    Box(
        modifier
            .padding(horizontal = Space.sm, vertical = Space.xs)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.xl))
            .background(c.field)
            .combinedClickable(remember { MutableInteractionSource() }, ripple(color = c.text), onLongClick = onLongClick, onClick = onClick)
            .padding(Space.lg),
    ) {
        Column(Modifier.padding(end = 56.dp)) {
            Art(item.thumbnail, 88.dp, if (round) 88.dp else Radius.md)
            Spacer(Modifier.height(14.dp))
            Text(item.title, style = OtoType.title, color = if (current) c.accent else c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (item is SongItem) "Canción · " + item.artists.joinToString { it.name } else kind(item), style = OtoType.rowSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(48.dp)
                .graphicsLayer { this.alpha = alpha }
                .clip(CircleShape)
                .background(c.accent)
                .clickable(remember { MutableInteractionSource() }, ripple(color = c.onAccent)) {
                    if (!loading) { loading = true; onPlay { loading = false } }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_play_arrow), "Reproducir", Modifier.size(28.dp), tint = c.onAccent)
        }
    }
}

private fun kind(item: YTItem) = when (item) {
    is ArtistItem -> "Artista"
    is AlbumItem -> listOfNotNull("Álbum", item.artists?.joinToString { it.name }?.ifEmpty { null }, item.year?.toString()).joinToString(" · ")
    is PlaylistItem -> listOfNotNull("Lista", item.author?.name).joinToString(" · ")
    else -> ""
}

/** Un botón redondo junto a «Reproducir». [on]: encendido (con el color de acento). */
@Composable
fun RoundAction(icon: Int, description: String, on: Boolean = false, onClick: () -> Unit) {
    val c = Oto.colors
    val bg by animateColorAsState(if (on) c.accent.copy(alpha = 0.22f) else c.field, tween(Motion.EFFECTS), label = "roundBg")
    val tint by animateColorAsState(if (on) c.accent else c.text, tween(Motion.EFFECTS), label = "roundTint")
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), description, Modifier.size(22.dp), tint = tint)
    }
}

/** Aleatorio de [listId] (o de la lista que suena): recuerda el estado por lista y rebaraja si está sonando. */
@Composable
fun ShuffleButton(listId: String? = null) {
    val connection = (LocalContext.current.applicationContext as OtoApp).player
    val current by connection.shuffle.collectAsStateWithLifecycle()
    val modes by connection.modes.collectAsStateWithLifecycle()
    val defaultShuffle by connection.defaultShuffle.collectAsStateWithLifecycle()
    val on = if (listId != null) modes[listId]?.shuffle ?: defaultShuffle else current
    RoundAction(R.drawable.ic_shuffle, "Aleatorio", on) { connection.setShuffle(!on, listId, temporary = listId == null) }
}

/** Bucle apagado, toda la lista o una canción. Tocarlo pasa al siguiente estado. */
@Composable
fun LoopButton(radio: Boolean = false) {
    val connection = (LocalContext.current.applicationContext as OtoApp).player
    val loop by connection.loopMode.collectAsStateWithLifecycle()
    // En la radio solo tiene sentido repetir la que suena: el icono ya lo dice desde apagado.
    val icon = when {
        loop == LoopMode.One || radio -> R.drawable.ic_repeat_one
        else -> R.drawable.ic_repeat
    }
    val desc = when (loop) {
        LoopMode.Off -> if (radio) "Repetir esta canción" else "Repetir lista"
        LoopMode.All -> "Repetir en bucle"
        LoopMode.One -> "Repetir esta canción"
    }
    RoundAction(icon, desc, on = loop != LoopMode.Off) { connection.cycleLoop(temporary = true) }
}

/** La cabecera de una página: atrás, la carátula, el nombre, una línea de datos y los botones. */
@Composable
private fun PageHeader(
    onBack: () -> Unit,
    art: @Composable () -> Unit,
    title: String,
    sub: String?,
    onMenu: (() -> Unit)? = null,
    menuIcon: Int = R.drawable.ic_more_horiz,
    actions: @Composable () -> Unit,
) {
    val c = Oto.colors
    Column(Modifier.fillMaxWidth().padding(bottom = Space.md)) {
        // Las opciones (···) arriba, frente a atrás: junto a los botones no caben.
        Row(Modifier.fillMaxWidth()) {
            RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
            Spacer(Modifier.weight(1f))
            if (onMenu != null) RoundIcon(menuIcon, onClick = onMenu)
        }
        Row(Modifier.padding(horizontal = Space.sm), verticalAlignment = Alignment.CenterVertically) {
            art()
            Spacer(Modifier.width(Space.lg))
            Column(Modifier.weight(1f)) {
                Text(title, style = OtoType.title, color = c.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (!sub.isNullOrEmpty()) Text(sub, style = OtoType.rowSub, color = c.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(Space.md))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) { actions() }
            }
        }
    }
}

@Composable
private fun DetailView(
    d: Page.Remote,
    currentId: String?,
    onBack: () -> Unit,
    playback: CollectionPlayback,
    onPlay: (List<SongItem>, Int?) -> Unit,
    onHold: (SongItem) -> Unit,
    onSave: (List<SongItem>) -> Unit,
) {
    val songs = d.songs
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg)) {
        item(key = "head") {
            val sub = when (val i = d.item) {
                is AlbumItem -> listOfNotNull(i.artists?.joinToString { it.name }, i.year?.toString()).joinToString(" · ")
                is PlaylistItem -> listOfNotNull(i.author?.name, i.songCountText).joinToString(" · ")
                else -> ""
            }
            val context = LocalContext.current
            PageHeader(onBack, { Art(d.item.thumbnail, 112.dp, Radius.md) }, d.item.title, sub, onMenu = { shareItem(context, d.item) }, menuIcon = R.drawable.ic_share) {
                if (!songs.isNullOrEmpty()) {
                    CollectionPill(playback) { onPlay(songs, null) }
                    ShuffleButton(d.item.id)
                    // El álbum entero a Me gusta o a una lista tuya (o a una nueva con su nombre). Redondo: al lado
                    // de «Reproducir» no cabe otra píldora con texto.
                    RoundAction(R.drawable.ic_add, "Guardar") { onSave(songs) }
                }
            }
        }
        val detailErr = d.error
        when {
            detailErr != null -> item(key = "error") { Empty(R.drawable.ic_library_music, "No se pudo abrir", detailErr, Modifier.height(240.dp)) }
            songs == null -> item(key = "loading") { Skeleton(rows = 8) }
            songs.isEmpty() -> item(key = "empty") { Empty(R.drawable.ic_library_music, "No hay canciones disponibles", "", Modifier.height(240.dp)) }
            else -> itemsIndexed(songs, key = { i, it -> "${it.id}-$i" }) { i, song ->
                SongRow(song.title, song.subtitle(), song.thumbnail, song.id == currentId, onClick = { onPlay(songs, i) }, onLongClick = { onHold(song) })
            }
        }
    }
}

/** La página de un artista: su foto, lo más oído y sus carruseles (álbumes, sencillos, parecidos…). */
@Composable
private fun ArtistView(
    d: Page.Remote,
    currentId: String?,
    onBack: () -> Unit,
    onPlay: (List<SongItem>, Int?) -> Unit,
    play: (SongItem) -> Unit,
    onOpen: (YTItem) -> Unit,
    onHold: (SongItem) -> Unit,
) {
    val c = Oto.colors
    val songs = d.songs
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.lg)) {
        item(key = "head") {
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.sm)) {
                val context = LocalContext.current
                Row(Modifier.fillMaxWidth()) {
                    RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
                    Spacer(Modifier.weight(1f))
                    RoundIcon(R.drawable.ic_share) { shareItem(context, d.item) }
                }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Art(d.item.thumbnail, 148.dp, 148.dp)
                    Spacer(Modifier.height(Space.md))
                    Text(d.item.title, style = OtoType.display.copy(fontSize = OtoType.display.fontSize * 0.86f), color = c.text, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = Space.lg))
                    val artistSub = d.sub
                    if (!artistSub.isNullOrEmpty()) Text(artistSub, style = OtoType.rowSub, color = c.textMuted, maxLines = 1)
                    if (!songs.isNullOrEmpty()) {
                        Spacer(Modifier.height(Space.md))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                            Pill("Reproducir", { onPlay(songs, null) }, icon = R.drawable.ic_play_arrow)
                            ShuffleButton(d.item.id)
                        }
                    }
                }
            }
        }
        val artistErr = d.error
        when {
            artistErr != null -> item(key = "error") { Empty(R.drawable.ic_person, "No se pudo abrir", artistErr, Modifier.height(240.dp)) }
            songs == null -> item(key = "loading") {
                Column {
                    Skeleton(rows = TOP_SONGS, modifier = Modifier.padding(top = Space.lg, start = Space.sm, end = Space.sm))
                    ShelfSkeleton(1)
                }
            }
            else -> {
                if (songs.isNotEmpty()) {
                    item(key = "topTitle") { SectionTitle("Destacadas") }
                    itemsIndexed(songs.take(TOP_SONGS), key = { i, it -> "top-${it.id}-$i" }) { i, song ->
                        SongRow(song.title, song.subtitle(), song.thumbnail, song.id == currentId, onClick = { onPlay(songs, i) }, onLongClick = { onHold(song) },
                            modifier = Modifier.padding(horizontal = Space.sm))
                    }
                }
                d.allArtistSongs?.let { collection ->
                    item(key = "allSongs") {
                        Box(Modifier.padding(horizontal = Space.sm, vertical = Space.xs)) {
                            Pill("Ver todas", { onOpen(collection) }, filled = false)
                        }
                    }
                }
                shelves(d.shelves, currentId, play, onHold, onOpen)
            }
        }
    }
}

/** Una lista tuya. */
@Composable
private fun LocalView(
    flipped: Set<String>,
    list: LocalPlaylist?,
    currentId: String?,
    onBack: () -> Unit,
    playback: CollectionPlayback,
    onPlay: (LocalPlaylist, Int?, Boolean) -> Unit,
    onHold: (SongItem) -> Unit,
    onMenu: (LocalPlaylist) -> Unit,
    downloaded: Boolean,
    downloadStates: Map<String, Int>,
    play: (SongItem) -> Unit,
    onHoldOther: (SongItem) -> Unit,
    onAdd: (LocalPlaylist, Heard) -> Unit,
    /** Ir a buscar canciones (abre el buscador). */
    onFind: () -> Unit,
) {
    val prefs = (LocalContext.current.applicationContext as OtoApp).prefs
    val scope = rememberCoroutineScope()
    if (list == null) {
        Column(Modifier.fillMaxSize().padding(horizontal = Space.sm)) {
            RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
            Empty(R.drawable.ic_queue_music, "Esta lista ya no existe", "")
        }
        return
    }
    val likes = list.id == LIKED_ID
    // Me gusta se guarda con lo último arriba y las demás en el orden en que entraron; volteada, al revés.
    val turned = list.id in flipped
    val newest = likes != turned
    val shown = remember(list, turned) { if (turned) list.copy(songs = list.songs.asReversed()) else list }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg)) {
        item(key = "head") {
            val got = if (downloaded) list.songs.count { downloadStates[it.id] == Download.STATE_COMPLETED } else 0
            val sub = count(list.songs.size) + when {
                !downloaded -> ""
                got == list.songs.size -> " · descargada"
                else -> " · descargando ($got de ${list.songs.size})"
            }
            val art = @Composable {
                Box {
                    if (likes) LikedArt(112.dp, songs = list.songs) else Mosaic(list.songs, 112.dp)
                }
            }
            PageHeader(onBack, art, list.name, sub, onMenu = { onMenu(list) }) {
                if (list.songs.isNotEmpty()) {
                    CollectionPill(playback) { onPlay(shown, null, newest) }
                    ShuffleButton(list.id)
                }
            }
        }
        if (list.songs.isEmpty()) item(key = "empty") {
            if (likes) Empty(
                R.drawable.ic_favorite, "Aún no te gusta nada",
                "Toca dos veces la carátula de lo que suena. Mantenla pulsada para guardarla en otra lista.", Modifier.height(260.dp),
            ) else Empty(R.drawable.ic_queue_music, "Aún no tiene canciones", "", Modifier.height(260.dp)) {
                Pill("Buscar canciones", onFind, icon = R.drawable.ic_search)
            }
        }
        if (list.songs.size > 1) item(key = "sort") {
            SortRow(newest) { scope.launch { prefs.flipSort(list.id) } }
        }
        itemsIndexed(shown.songs, key = { _, it -> it.id }, contentType = { _, _ -> "song" }) { i, h ->
            SongRow(h.title, h.artist, h.artwork, h.id == currentId, onClick = { onPlay(shown, i, newest) }, onLongClick = { onHold(h.toSong()) }, modifier = Modifier.animateItem())
        }
        if (list.songs.isNotEmpty()) item(key = "suggest") {
            Suggestions(list, currentId, play, onHoldOther) { onAdd(list, it) }
        }
    }
}

@Composable
private fun CollectionPill(playback: CollectionPlayback, onClick: () -> Unit) {
    val text = when (playback) {
        CollectionPlayback.Start -> "Reproducir"
        CollectionPlayback.Resume -> "Reanudar"
        CollectionPlayback.Pause -> "Pausar"
    }
    Pill(text, onClick, icon = if (playback == CollectionPlayback.Pause) R.drawable.ic_pause else R.drawable.ic_play_arrow)
}

/** «Lo último que añadiste» o «Lo primero que añadiste» arriba; tocar le da la vuelta. */
@Composable
private fun SortRow(newest: Boolean, onFlip: () -> Unit) {
    val c = Oto.colors
    val turn by animateFloatAsState(if (newest) 0f else 180f, spring(dampingRatio = 0.7f, stiffness = 500f), label = "sortTurn")
    Row(
        Modifier
            .padding(start = Space.xs, bottom = Space.xs)
            .clip(CircleShape)
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onFlip)
            .padding(horizontal = Space.sm, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_swap_vert), null, Modifier.size(18.dp).graphicsLayer { rotationX = turn }, tint = c.textMuted)
        Spacer(Modifier.width(6.dp))
        AnimatedContent(newest, transitionSpec = { fadeIn(tween(Motion.EFFECTS)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) }, label = "sortLabel") { n ->
            Text(if (n) "Lo último que añadiste, arriba" else "Lo primero que añadiste, arriba", style = OtoType.rowSub, color = c.textMuted)
        }
    }
}

/** Aleatorio y bucle por defecto para las listas nuevas (las ya usadas recuerdan cómo las dejaste). */
@Composable
private fun PlaybackSettings(prefs: Prefs) {
    val scope = rememberCoroutineScope()
    val shuffle by prefs.shuffle.collectAsStateWithLifecycle(initialValue = null)
    val loop by prefs.loop.collectAsStateWithLifecycle(initialValue = null)
    val s = shuffle ?: return
    ToggleRow(R.drawable.ic_shuffle, "Aleatorio", "Las listas nuevas empiezan mezcladas. Cada una recuerda cómo la dejaste.", s) {
        scope.launch { prefs.setShuffle(!s) }
    }
    val l = loop ?: return
    SettingsDivider()
    ToggleRow(
        R.drawable.ic_repeat, "Repetir la lista",
        if (l) "Al acabar una lista nueva, vuelve a empezar." else "Al acabar una lista nueva, siguen canciones parecidas.",
        l,
    ) { scope.launch { prefs.setLoop(!l) } }
}

private val SLEEP_MINUTES = listOf(15, 30, 60)

/** El temporizador para dormir (ver [SleepTimer]). Con el ordenador sonando, se le para a él; ahí, solo por minutos. */
@Composable
private fun SleepRow(app: OtoApp) {
    val timer = app.sleepTimer
    val mode by timer.mode.collectAsStateWithLifecycle()
    val remote by app.devices.following.collectAsStateWithLifecycle()
    val m = mode
    val left by produceState(0, m) {
        if (m is SleepTimer.Mode.Minutes) while (true) {
            value = SleepTimer.minutesLeft(m.endsAt, android.os.SystemClock.elapsedRealtime())
            delay(1_000)
        }
    }
    val options = listOf("No", "15 min", "30 min", "1 h") + if (remote == null || m == SleepTimer.Mode.EndOfSong) listOf("Canción") else emptyList()
    ChoiceRow(
        R.drawable.ic_bedtime, "Temporizador para dormir",
        when (m) {
            null -> "La música se para sola, bajando el volumen poco a poco."
            is SleepTimer.Mode.Minutes -> if (left <= 1) "Se para en menos de un minuto." else "Se para en $left min."
            SleepTimer.Mode.EndOfSong -> "Se para al acabar la canción que suena."
        },
        options,
        when (m) { null -> 0; is SleepTimer.Mode.Minutes -> SLEEP_MINUTES.indexOf(m.minutes) + 1; SleepTimer.Mode.EndOfSong -> 4 },
        58.dp,
    ) { i ->
        when (i) {
            0 -> timer.cancel()
            4 -> timer.endOfSong()
            else -> timer.minutes(SLEEP_MINUTES[i - 1])
        }
    }
}

/** Cómo se ve la pantalla de lo que suena: la gota, el tiempo y la letra. */
@Composable
private fun ScreenSettings(prefs: Prefs) {
    val scope = rememberCoroutineScope()
    val style by prefs.dropStyle.collectAsStateWithLifecycle(initialValue = null)
    val remaining by prefs.showRemaining.collectAsStateWithLifecycle(initialValue = null)
    val romanize by prefs.romanize.collectAsStateWithLifecycle(initialValue = null)
    val beat by prefs.coverBeat.collectAsStateWithLifecycle(initialValue = null)
    val s = style ?: return
    ChoiceRow(
        R.drawable.ic_ring, "Gota",
        when (s) {
            DropStyle.Ring -> "Un aro fino del color de la canción. Lo más limpio."
            DropStyle.Liquid -> "La gota líquida, que se estira al llevarla y late con la música."
            DropStyle.Buttons -> "Botones de siempre en vez de gestos: anterior, pausa, siguiente, Menú, Letra y Cola."
        },
        listOf("Aro", "Líquida", "Botones"), DropStyle.entries.indexOf(s), 80.dp,
    ) { scope.launch { prefs.setDropStyle(DropStyle.entries[it]) } }
    val b = beat ?: return
    SettingsDivider()
    ToggleRow(R.drawable.ic_graphic_eq, "Carátula al ritmo", "La carátula late un poco con los graves de lo que suena.", b) {
        scope.launch { prefs.setCoverBeat(!b) }
    }
    val r = remaining ?: return
    SettingsDivider()
    ToggleRow(R.drawable.ic_timer, "Tiempo que falta", if (r) "A la derecha de la barra, lo que falta (-1:23)." else "A la derecha de la barra, lo que dura (3:45).", r) {
        scope.launch { prefs.setShowRemaining(!r) }
    }
    val rom = romanize ?: return
    SettingsDivider()
    ToggleRow(R.drawable.ic_translate, "Romanización", "La letra en japonés, coreano o chino lleva debajo cómo se lee. También manteniendo la letra.", rom) {
        scope.launch { prefs.setRomanize(!rom) }
    }
}

/** Un ajuste de sí o no: toda la fila se toca. */
@Composable
private fun ToggleRow(icon: Int, title: String, body: String, on: Boolean, onToggle: () -> Unit) {
    val c = Oto.colors
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .toggleable(value = on, role = Role.Switch) {
                haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                onToggle()
            }
            .padding(horizontal = Space.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIcon(icon)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = OtoType.rowTitle, color = c.text)
            AnimatedContent(body, transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) }, label = "toggleBody") {
                Text(it, style = OtoType.rowSub, color = c.textMuted)
            }
        }
        Spacer(Modifier.width(10.dp))
        SettingsSwitch(on)
    }
}

/** Un ajuste con varias opciones: debajo de la explicación, un selector cuyo indicador se desliza a lo elegido. */
@Composable
private fun ChoiceRow(icon: Int, title: String, body: String, options: List<String>, selected: Int, width: Dp, onSelect: (Int) -> Unit) {
    val c = Oto.colors
    val haptics = LocalHapticFeedback.current
    val at by animateFloatAsState(selected.toFloat(), spring(dampingRatio = 0.8f, stiffness = 500f), label = "choice")
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(icon)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = OtoType.rowTitle, color = c.text)
            AnimatedContent(body, transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) }, label = "choiceBody") {
                Text(it, style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = 2.dp, bottom = Space.sm))
            }
            Row(
                Modifier
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(c.field)
                    .drawBehind {
                        val w = size.width / options.size
                        drawRoundRect(c.accent.copy(alpha = 0.22f), Offset(w * at + 3.dp.toPx(), 3.dp.toPx()), Size(w - 6.dp.toPx(), size.height - 6.dp.toPx()), CornerRadius(size.height))
                    },
            ) {
                options.forEachIndexed { i, label ->
                    Box(
                        Modifier
                            .width(width)
                            .height(36.dp)
                            .clip(CircleShape)
                            .clickable(remember { MutableInteractionSource() }, null) {
                                if (i != selected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                onSelect(i)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        val fg by animateColorAsState(if (i == selected) c.text else c.textMuted, tween(Motion.EFFECTS), label = "choiceFg")
                        Text(label, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = fg)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsGroup(label: String, content: @Composable ColumnScope.() -> Unit) {
    val c = Oto.colors
    Text(label, style = OtoType.rowSub.copy(fontWeight = FontWeight.Medium), color = c.textMuted,
        modifier = Modifier.padding(start = Space.md, top = Space.md, bottom = 6.dp))
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.field.copy(alpha = 0.055f))
        .border(1.dp, c.line.copy(alpha = 0.045f), shape), content = content)
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(Modifier.padding(start = 54.dp, end = Space.md), thickness = 0.5.dp, color = Oto.colors.line)
}

@Composable
internal fun SettingsSwitch(on: Boolean) {
    val c = Oto.colors
    val position by animateFloatAsState(if (on) 1f else 0f, Motion.spatialFast(), label = "switch")
    val track by animateColorAsState(if (on) c.accent else c.text.copy(alpha = 0.18f), tween(Motion.EFFECTS), label = "track")
    Box(Modifier.size(38.dp, 23.dp).clip(CircleShape).background(track).drawBehind {
        val r = size.height / 2f
        drawCircle(if (on) c.onAccent else c.text, r - 3.dp.toPx(), Offset(r + (size.width - 2*r) * position, r))
    })
}

@Composable
private fun Settings(connection: PlayerConnection, onBack: () -> Unit, onTutorial: () -> Unit, onImport: () -> Unit, onImportYouTube: () -> Unit, onAccount: () -> Unit, onReport: () -> Unit) {
    val c = Oto.colors
    Column(Modifier.fillMaxSize().padding(horizontal = Space.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
            Text("Ajustes", style = OtoType.title, color = c.text)
        }
        val app = LocalContext.current.applicationContext as OtoApp
        val state by app.importer.state.collectAsStateWithLifecycle()
        val session by app.account.session.collectAsStateWithLifecycle()
        // LazyColumn: evita componer y medir todos los grupos de ajustes a la vez al abrir o hacer scroll.
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = Space.xs)) {
            item(key = "account") {
                SettingsGroup("Cuenta y conexión") {
                    SettingRow(
                        R.drawable.ic_account_circle,
                        "Cuenta de YouTube Music",
                        session?.let { listOfNotNull(it.name.ifEmpty { null }, it.email).joinToString(" · ").ifEmpty { "Has entrado" } }
                            ?: "Sin cuenta: recomendaciones de visitante",
                        onClick = onAccount,
                    )
                    SettingsDivider()
                    SettingRow(R.drawable.ic_playlist_add, "Importar de Spotify", importSummary(state, ImportSource.Spotify), onClick = onImport)
                    SettingsDivider()
                    SettingRow(R.drawable.ic_playlist_add, "Importar de YouTube Music", importSummary(state, ImportSource.YouTube), onClick = onImportYouTube)
                }
            }
            item(key = "audio") { SettingsGroup("Audio") { AudioSettings(app.prefs) } }
            item(key = "playback") {
                SettingsGroup("Reproducción") {
                    // Siempre a la vista y juntas: sin el modelo, las mejores transiciones no salen.
                    SmartMixRow(app.prefs)
                    StemMixDetails(app)
                    SettingsDivider()
                    CrossfadeRow(app.prefs)
                    SettingsDivider()
                    PlaybackSettings(app.prefs)
                    SettingsDivider()
                    SleepRow(app)
                }
            }
            item(key = "appearance") { SettingsGroup("Apariencia") { ScreenSettings(app.prefs) } }
            item(key = "storage") {
                SettingsGroup("Almacenamiento") {
                    SpaceRow(app)
                    SettingsDivider()
                    LibraryCopiesRow(app)
                }
            }
            item(key = "about") {
                SettingsGroup("Oto") {
                    if (io.github.iaguito22.oto.ui.isla.supportsAndroidUpdates) {
                        val checkUpdates by app.prefs.checkUpdates.collectAsStateWithLifecycle(initialValue = true)
                        val scope = rememberCoroutineScope()
                        ToggleRow(R.drawable.ic_download, "Buscar actualizaciones", "Avisa cuando hay una versión nueva de Oto.", checkUpdates) {
                            scope.launch { app.prefs.setCheckUpdates(!checkUpdates) }
                        }
                    }
                    SettingRow(R.drawable.ic_swipe_up, "Ver los gestos otra vez", "Tutorial de inicio", onClick = onTutorial)
                    SettingsDivider()
                    SettingRow(R.drawable.ic_bug_report, "Reportar un error", "Abre un issue en GitHub con tu cuenta y los registros", onClick = onReport)
                }
            }
            item(key = "footer") {
                // Al final de todo, no fijo debajo de los ajustes.
                Text(
                    "Oto ${BuildConfig.VERSION_NAME} · GPL-3.0\nCon InnerTubeX y partes de Metrolist.\nLetras de lyricsplus, NetEase, LRCLIB y YouTube Music.\ngithub.com/iaguito22/oto",
                    style = OtoType.rowSub, color = c.textFaint, modifier = Modifier.padding(start = Space.md, end = Space.md, top = Space.lg, bottom = Space.lg),
                )
            }
        }
    }
}

/** Como las pestañas del Menú: una píldora con [options] y un indicador que se desliza a la elegida. */
@Composable
private fun SegmentedChoice(
    options: List<String>,
    selected: Int,
    label: String,
    optionWidth: androidx.compose.ui.unit.Dp = 78.dp,
    onSelect: (Int) -> Unit,
) {
    val c = Oto.colors
    val at by animateFloatAsState(selected.toFloat(), spring(dampingRatio = 0.8f, stiffness = 500f), label = label)
    Row(
        Modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(c.field)
            .drawBehind {
                val w = size.width / options.size
                drawRoundRect(c.accent.copy(alpha = 0.22f), Offset(w * at + 3.dp.toPx(), 3.dp.toPx()), Size(w - 6.dp.toPx(), size.height - 6.dp.toPx()), CornerRadius(size.height))
            },
    ) {
        options.forEachIndexed { i, text ->
            Box(
                Modifier
                    .width(optionWidth)
                    .height(36.dp)
                    .clip(CircleShape)
                    .clickable(remember { MutableInteractionSource() }, null) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                val fg by animateColorAsState(if (i == selected) c.text else c.textMuted, tween(Motion.EFFECTS), label = "${label}Fg")
                Text(text, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = fg)
            }
        }
    }
}

/** Calidad del audio (Auto o Máxima), la de Android Auto y ahorro de datos. Lo cambiado vale desde la siguiente canción. */
@Composable
private fun AudioSettings(prefs: Prefs) {
    val c = Oto.colors
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val mode by prefs.quality.collectAsStateWithLifecycle(initialValue = null)
    // Sin valor todavía: Unit. Luego null («Igual») o la elegida para el coche.
    val car by prefs.carQuality.collectAsStateWithLifecycle(initialValue = Unit)
    val saver by prefs.dataSaver.collectAsStateWithLifecycle(initialValue = null)
    val m = mode ?: return
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(R.drawable.ic_high_quality)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Calidad del audio", style = OtoType.rowTitle, color = c.text, modifier = Modifier.weight(1f))
                SegmentedChoice(listOf("Auto", "Máxima"), m.ordinal, "quality") { i ->
                    val q = QualityMode.entries[i]
                    if (q != m) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    scope.launch { prefs.setQuality(q) }
                }
            }
            AnimatedContent(
                targetState = m,
                transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) },
                label = "qualityBody",
            ) { q ->
                Text(
                    if (q == QualityMode.Auto) "Se adapta a tu conexión al iniciar cada tema."
                    else "Máxima calidad, aunque tarde más en empezar.",
                    style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = Space.xs),
                )
            }
        }
    }
    val carValue = car
    if (carValue !is Unit) {
        // Sin elegir (null), el coche usa la del móvil: se enseña esa hasta que se elija otra.
        val carMode = (carValue as QualityMode?) ?: m
        SettingsDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
            SettingIcon(R.drawable.ic_speaker)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Calidad Android Auto", style = OtoType.rowTitle, color = c.text, modifier = Modifier.weight(1f))
                    SegmentedChoice(listOf("Auto", "Máxima"), carMode.ordinal, "carQuality") { i ->
                        val q = QualityMode.entries[i]
                        if (q != carMode) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        scope.launch { prefs.setCarQuality(q) }
                    }
                }
                AnimatedContent(
                    targetState = carMode,
                    transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) },
                    label = "carQualityBody",
                ) { q ->
                    Text(
                        if (q == QualityMode.Auto) "En el coche se adapta a la cobertura al iniciar cada tema."
                        else "En el coche, máxima calidad aunque tarde más en empezar.",
                        style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = Space.xs),
                    )
                }
            }
        }
    }
    val on = saver ?: return
    SettingsDivider()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .toggleable(value = on, role = Role.Switch) {
                haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                scope.launch { prefs.setDataSaver(!on) }
            }
            .padding(horizontal = Space.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIcon(R.drawable.ic_data_saver_on)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Ahorro de datos", style = OtoType.rowTitle, color = c.text)
            Text("Con datos móviles, limita la precarga y evita descargar la IA y candidatas extra del DJ. Descargas solo por wifi.", style = OtoType.rowSub, color = c.textMuted)
        }
        Spacer(Modifier.width(10.dp))
        SettingsSwitch(on)
    }
}

/** Mezcla inteligente: curvas al ritmo, cruce de graves y transiciones inteligentes entre canciones. */
@Composable
private fun SmartMixRow(prefs: Prefs) {
    val c = Oto.colors
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val mode by prefs.smartMixMode.collectAsStateWithLifecycle(initialValue = SmartMixMode.Always)
    val choices = SmartMixMode.entries
    val at by animateFloatAsState(mode.ordinal.toFloat(), spring(dampingRatio = 0.8f, stiffness = 500f), label = "smartMix")
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(R.drawable.ic_graphic_eq)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Mezcla inteligente", style = OtoType.rowTitle, color = c.text)
            Text("Une las canciones al ritmo, con filtros y cruce de graves. Si no se aplica, se usa el fundido.",
                style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = 2.dp, bottom = Space.sm))
            Row(Modifier.fillMaxWidth().height(36.dp).clip(CircleShape).background(c.field).drawBehind {
                val width = size.width / choices.size
                drawRoundRect(c.accent.copy(alpha = 0.22f), Offset(width * at + 3.dp.toPx(), 3.dp.toPx()), Size(width - 6.dp.toPx(), size.height - 6.dp.toPx()), CornerRadius(size.height))
            }) {
                choices.forEach { choice ->
                    Box(Modifier.weight(1f).height(36.dp).clip(CircleShape).clickable(remember { MutableInteractionSource() }, null) {
                        if (choice != mode) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        scope.launch { prefs.setSmartMixMode(choice) }
                    }, contentAlignment = Alignment.Center) {
                        val fg by animateColorAsState(if (choice == mode) c.text else c.textMuted, tween(Motion.EFFECTS), label = "smartMixFg")
                        Text(choice.label, style = OtoType.rowSub, color = fg, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
internal fun StemUpdate(app: OtoApp) {
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(app) {
        open = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            app.prefs.shouldOfferStems(info.lastUpdateTime > info.firstInstallTime)
        }
    }
    if (!open) return
    fun close() {
        open = false
        app.scope.launch { app.prefs.finishStemIntro(null) }
    }
    val c = Oto.colors
    androidx.compose.ui.window.Dialog(onDismissRequest = ::close,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.padding(14.dp).widthIn(max = 480.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(androidx.compose.ui.graphics.lerp(c.base, c.glass.copy(alpha = 1f), 0.22f))
            .verticalScroll(rememberScrollState()).padding(vertical = Space.md)) {
            Text("NOVEDAD", style = OtoType.rowSub, color = c.accent,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                letterSpacing = androidx.compose.ui.unit.TextUnit(1.5f, androidx.compose.ui.unit.TextUnitType.Sp),
                modifier = Modifier.padding(start = Space.md, top = 4.dp, bottom = 4.dp))
            SmartMixRow(app.prefs)
            Box(Modifier.fillMaxWidth().padding(horizontal = Space.md).height(1.dp).background(c.text.copy(alpha = 0.09f)))
            StemMixDetails(app)
            Text("Listo", style = OtoType.rowTitle, color = c.accent,
                modifier = Modifier.align(Alignment.End).padding(end = Space.md, top = Space.sm)
                    .clip(CircleShape).background(c.accent.copy(alpha = 0.14f))
                    .clickable { close() }.padding(horizontal = 22.dp, vertical = 10.dp))
        }
    }
}

/** Separación vocal local (ONNX MDX-Net): cuándo se usa y descarga bajo demanda del modelo. */
@Composable
private fun StemMixDetails(app: OtoApp) {
    val stemMode by app.player.stemMixMode.collectAsStateWithLifecycle()
    val stemState by app.player.stemModelState.collectAsStateWithLifecycle()
    val c = Oto.colors
    val haptics = LocalHapticFeedback.current
    val smart by app.prefs.smartMixMode.collectAsStateWithLifecycle(initialValue = SmartMixMode.Always)
    val enabled = smart != SmartMixMode.Off
    val choices = StemMixMode.entries
    val at by animateFloatAsState(stemMode.ordinal.toFloat(), spring(dampingRatio = 0.8f, stiffness = 500f), label = "stemMix")
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(R.drawable.ic_graphic_eq)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Separación vocal", style = OtoType.rowTitle, color = c.text)
            Text(
                if (!enabled) "Activa la mezcla inteligente para usar la separación vocal." else when (stemMode) {
                    StemMixMode.Off -> "Desactivada: las mezclas usan solo ecualizador, eco y filtros."
                    StemMixMode.DjOnly -> "Separa la voz de la música para que no se pisen dos cantantes al mezclar. Solo en el DJ."
                    StemMixMode.Always -> if (smart == SmartMixMode.Always && stemState is StemModelState.Ready)
                        "Separa la voz de la música para que no se pisen dos cantantes al mezclar. En aleatorio, acerca un poco las canciones que encajan."
                        else "Separa la voz de la música para que no se pisen dos cantantes al mezclar."
                },
                style = OtoType.rowSub,
                color = c.textMuted,
                modifier = Modifier.padding(top = 2.dp, bottom = Space.sm),
            )
            Row(Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.38f }.fillMaxWidth().height(36.dp).clip(CircleShape).background(c.field).drawBehind {
                val width = size.width / choices.size
                drawRoundRect(c.accent.copy(alpha = 0.22f), Offset(width * at + 3.dp.toPx(), 3.dp.toPx()), Size(width - 6.dp.toPx(), size.height - 6.dp.toPx()), CornerRadius(size.height))
            }) {
                choices.forEach { choice ->
                    Box(Modifier.weight(1f).height(36.dp).clip(CircleShape).clickable(remember { MutableInteractionSource() }, null, enabled = enabled) {
                        if (choice != stemMode) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        app.player.setStemMixMode(choice)
                    }, contentAlignment = Alignment.Center) {
                        val fg by animateColorAsState(if (choice == stemMode) c.text else c.textMuted, tween(Motion.EFFECTS), label = "stemMixFg")
                        Text(choice.label, style = OtoType.rowSub, color = fg, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(Space.sm))
            when (val s = stemState) {
                StemModelState.NotInstalled -> {
                    // Aviso de que falta el modelo: qué se pierde sin él, cuánto ocupa y el botón para bajarlo.
                    val amber = Color(0xFFFFCF7A)
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(amber.copy(alpha = 0.12f)).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Falta el modelo para las mejores transiciones", style = OtoType.rowTitle, color = c.text)
                            Text(
                                "Sin él, Oto mezcla solo con filtros y ecualizador. Se descarga una vez (unos ${StemModelManager.APPROX_SIZE_MB} MB) y funciona en tu móvil.",
                                style = OtoType.rowSub, color = c.textMuted,
                            )
                        }
                        Row(
                            Modifier.clip(CircleShape).background(c.accent).clickable { app.player.downloadStemModel() }.padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(painterResource(R.drawable.ic_download), null, Modifier.size(16.dp), tint = c.onAccent)
                            Text("Descargar", style = OtoType.rowTitle, color = c.onAccent)
                        }
                    }
                }
                is StemModelState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Descargando modelo… ${(s.progress * 100f).toInt()} %", style = OtoType.rowSub, color = c.text, modifier = Modifier.weight(1f))
                        Text(
                            "Cancelar",
                            style = OtoType.rowSub,
                            color = c.textMuted,
                            modifier = Modifier.clip(CircleShape).background(c.field)
                                .clickable { app.player.cancelStemModelDownload() }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { s.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = c.accent,
                        trackColor = c.field,
                    )
                }
                is StemModelState.Ready -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    val mb = (s.sizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
                    Text("Modelo instalado ($mb MB)", style = OtoType.rowSub, color = c.accent, modifier = Modifier.weight(1f))
                    Text(
                        "Eliminar",
                        style = OtoType.rowSub,
                        color = Color(0xFFFF6B6B),
                        modifier = Modifier.clip(CircleShape).background(c.field)
                            .clickable { app.player.deleteStemModel() }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                is StemModelState.Error -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Text(s.message, style = OtoType.rowSub, color = Color(0xFFFF6B6B), modifier = Modifier.weight(1f))
                    Text(
                        "Reintentar",
                        style = OtoType.rowSub,
                        color = c.accent,
                        modifier = Modifier.clip(CircleShape).background(c.accent.copy(alpha = 0.16f))
                            .clickable { app.player.downloadStemModel() }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/** Cuántos segundos se funden una canción y la siguiente (ver [io.github.iaguito22.oto.playback.Crossfade]). */
@Composable
private fun CrossfadeRow(prefs: Prefs) {
    val c = Oto.colors
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val secs by prefs.crossfade.collectAsStateWithLifecycle(initialValue = null)
    val smart by prefs.smartMix.collectAsStateWithLifecycle(initialValue = true)
    val now = secs ?: return
    val at by animateFloatAsState(CROSSFADE_CHOICES.indexOf(now).coerceAtLeast(0).toFloat(), spring(dampingRatio = 0.8f, stiffness = 500f), label = "crossfade")
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(R.drawable.ic_transition_fade)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Fundido entre canciones", style = OtoType.rowTitle, color = c.text)
            Text(
                when {
                    smart -> if (now == 0) "Sin fundido cuando no hay mezcla inteligente."
                    else "Fundido de $now s cuando no hay mezcla inteligente."
                    now == 0 -> "Cada canción acaba del todo antes de que empiece la siguiente."
                    else -> "Se solapan $now s al acabar el tema, salvo si lo saltas."
                },
                style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = 2.dp, bottom = Space.sm),
            )
            // Como el de la calidad: el indicador se desliza a lo elegido.
            Row(
                Modifier.fillMaxWidth()
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(c.field)
                    .drawBehind {
                        val w = size.width / CROSSFADE_CHOICES.size
                        drawRoundRect(c.accent.copy(alpha = 0.22f), Offset(w * at + 3.dp.toPx(), 3.dp.toPx()), Size(w - 6.dp.toPx(), size.height - 6.dp.toPx()), CornerRadius(size.height))
                    },
            ) {
                CROSSFADE_CHOICES.forEach { n ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(CircleShape)
                            .clickable(remember { MutableInteractionSource() }, null) {
                                if (n != now) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                scope.launch { prefs.setCrossfade(n) }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        val fg by animateColorAsState(if (n == now) c.text else c.textMuted, tween(Motion.EFFECTS), label = "crossfadeFg")
                        Text(if (n == 0) "No" else "$n s", style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = fg)
                    }
                }
            }
        }
    }
}

/**
 * Lo que ocupa Oto en el móvil, con una barra hasta su tope (ver [Storage]). Se vacía con su botón y un segundo toque:
 * antes bastaba rozar la fila.
 */
@Composable
private fun SpaceRow(app: OtoApp) {
    val c = Oto.colors
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var used by remember { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(confirm) { if (confirm) { delay(3000); confirm = false } }
    LaunchedEffect(clearing) { if (!clearing) used = withContext(Dispatchers.IO) { Storage.used(app) } }
    val body = when {
        clearing -> "Vaciando…"
        used == null -> "Midiendo…"
        else -> "${bytes(used!!)} de ${bytes(Storage.TOTAL_BYTES)}. Lo descargado no cuenta ni se toca."
    }
    val fill by animateFloatAsState(((used ?: 0L).toFloat() / Storage.TOTAL_BYTES).coerceIn(0f, 1f), tween(Motion.SPATIAL, easing = Motion.Standard), label = "space")
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(R.drawable.ic_hard_drive)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Espacio en el móvil", style = OtoType.rowTitle, color = c.text, modifier = Modifier.weight(1f))
                val fg by animateColorAsState(if (confirm) DANGER else c.text, tween(Motion.EFFECTS), label = "clearFg")
                Text(
                    if (confirm) "Toca otra vez" else "Vaciar", style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = fg,
                    modifier = Modifier
                        .graphicsLayer { alpha = if (clearing || used == 0L) 0.4f else 1f }
                        .clip(CircleShape)
                        .background(c.field)
                        .clickable(remember { MutableInteractionSource() }, ripple(color = c.text)) {
                            if (clearing || used == 0L) return@clickable
                            if (!confirm) { confirm = true; return@clickable }
                            confirm = false
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            clearing = true
                            scope.launch {
                                withContext(Dispatchers.IO) { Storage.clear(app, app.player.state.value.id) }
                                clearing = false
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            Text(body, style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = 2.dp))
            Box(Modifier.padding(top = Space.sm).fillMaxWidth().height(6.dp).clip(CircleShape).background(c.field)) {
                Box(Modifier.fillMaxWidth(fill).fillMaxHeight().clip(CircleShape).background(c.textMuted))
            }
        }
    }
}

/** 231 MB, 1,3 GB. */
internal fun bytes(n: Long): String =
    if (n >= 1L shl 30) "%.1f GB".format(n / (1L shl 30).toDouble()) else "${(n + (1L shl 19)) shr 20} MB"

@Composable
internal fun SettingRow(icon: Int, title: String, body: String, expanded: Boolean = false, onClick: () -> Unit) {
    val c = Oto.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick)
            .padding(horizontal = Space.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIcon(icon)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = OtoType.rowTitle, color = c.text)
            Text(body, style = OtoType.rowSub, color = c.textMuted)
        }
        val angle by animateFloatAsState(if (expanded) 90f else 0f, Motion.spatialFast(), label = "details")
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(18.dp).graphicsLayer { rotationZ = angle }, tint = c.textMuted)
    }
}

/** El icono de un ajuste: en una pastilla redonda del color de lo que suena. */
@Composable
private fun SettingIcon(icon: Int) {
    val c = Oto.colors
    Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(c.accent.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(19.dp), tint = c.accent)
    }
}

/** Tus listas arriba (con crear una nueva a mano) y lo último que ha sonado debajo. */
@Composable
private fun YourMusic(
    history: List<Heard>?,
    liked: LocalPlaylist?,
    playlists: List<LocalPlaylist>?,
    pinned: Set<String>,
    folders: Set<String>,
    played: Map<String, Long>,
    currentId: String?,
    play: (SongItem) -> Unit,
    onHold: (SongItem) -> Unit,
    onOpen: (String) -> Unit,
    onFolder: (String) -> Unit,
    onNew: () -> Unit,
    onListMenu: (LocalPlaylist) -> Unit,
    onFolderMenu: (String) -> Unit,
    dj: Boolean,
    djMood: DjMood,
    djMode: DjMode,
    onDj: () -> Unit,
    onDjAdhd: () -> Unit,
    onDjMood: (DjMood) -> Unit,
    arranging: Boolean,
    onDoneArranging: () -> Unit,
    onReorder: (List<String>, Map<String, Int>) -> Unit,
    spots: Map<String, Int>?,
    onDjMenu: () -> Unit,
    onAll: () -> Unit,
    state: LazyListState,
) {
    if (spots == null) return
    if (history == null || playlists == null || liked == null) return
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = Space.lg)) {
        item(key = "listsTitle") {
            Row(Modifier.fillMaxWidth().padding(end = Space.md), verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Tus listas", Modifier.weight(1f))
                // El título lleva más aire arriba que abajo: el botón baja lo mismo para quedar a su altura.
                if (arranging) Box(Modifier.padding(top = Space.sm)) { Pill("Listo", onDoneArranging, icon = R.drawable.ic_check) }
                else if (playlists.isNotEmpty()) Box(Modifier.padding(top = Space.sm)) { Pill("Nueva", onNew, filled = false, icon = R.drawable.ic_add) }
            }
        }
        if (arranging) item(key = "arrangeHint") {
            Text(
                "Arrastra para cambiar el orden de esta fila. Las demás se recolocan en «Todas tus listas».",
                style = OtoType.rowSub, color = Oto.colors.textMuted, modifier = Modifier.padding(start = Space.lg, end = Space.lg, bottom = Space.sm),
            )
        }
        // Arriba, en grande, el DJ, Me gusta y lo fijado; debajo, en baldosas, lo demás que has oído hace menos.
        val shelf = shelfOf(playlists, folders)
        val (pinnedShelf, rest) = shelf.partition { it.key in pinned }
        // El DJ y Me gusta están siempre arriba, aunque no tengas nada (así se sabe que existen), donde los dejaras.
        val top = pinnedShelf.toMutableList().apply {
            listOf(Shelved(null, emptyList(), special = "dj"), Shelved(null, listOf(liked), special = LIKED_ID))
                .sortedBy { spots[it.special] ?: 0 }
                .forEach { add((spots[it.special] ?: 0).coerceIn(0, size), it) }
        }
        // Una fila recolocada vuelve a sus mismos huecos entre todas, y cada carpeta lleva sus listas consigo.
        val reorder = { row: List<Shelved> ->
            val moved = row.filter { it.special == null && it.lists.isNotEmpty() }.iterator()
            val keys = row.mapTo(HashSet()) { it.key }
            val ids = shelf.filter { it.lists.isNotEmpty() }.map { if (it.key in keys) moved.next() else it }.flatMap { e -> e.lists.map { it.id } }
            onReorder(ids, row.withIndex().filter { it.value.special != null }.associate { (i, e) -> e.special!! to i })
        }
        val open = { e: Shelved ->
            when {
                e.special == "dj" -> onDj()
                e.special != null -> onOpen(LIKED_ID)
                e.folder == null -> onOpen(e.lists.first().id)
                else -> onFolder(e.folder)
            }
        }
        val menu = { e: Shelved ->
            when {
                e.special == "dj" -> onDjMenu()
                e.folder == null -> onListMenu(e.lists.first())
                else -> onFolderMenu(e.folder)
            }
        }
        val djSub = when {
            dj && djMode == DjMode.Adhd -> "DJ rápido"
            dj && djMode == DjMode.Club -> "Temas enteros"
            dj -> "Pinchando"
            else -> "Mezcla para ti"
        }
        item(key = "pinned") {
            ShelfRow(top, arranging, onMove = reorder, onOpen = open, onMenu = menu, dj = dj, djSubtitle = djSub) {
                if (playlists.isEmpty()) item(key = "new") { NewListCard(onNew) }
            }
        }
        // Con muchas listas, un segundo carrusel no se acababa nunca. Seis a la vista; todas, con su orden y sus filtros,
        // en su página.
        if (rest.isNotEmpty()) item(key = "rest") {
            Tiles(byPlayed(rest, played).take(TILES), Modifier.padding(top = Space.sm), enabled = !arranging, onOpen = open, onMenu = menu)
        }
        if (rest.size > TILES) item(key = "all") { AllRow(playlists.size, enabled = !arranging, onClick = onAll) }
        item(key = "historyTitle") { SectionTitle("Oído hace poco") }
        if (history.isEmpty()) item(key = "historyEmpty") {
            Text("Lo que vayas oyendo aparecerá aquí.", style = OtoType.rowSub, color = Oto.colors.textMuted, modifier = Modifier.padding(horizontal = Space.lg))
        }
        items(history, key = { it.id }) { h ->
            SongRow(h.title, h.artist, h.artwork, h.id == currentId, onClick = { play(h.toSong()) }, onLongClick = { onHold(h.toSong()) },
                modifier = Modifier.padding(horizontal = Space.sm).animateItem())
        }
    }
}

/**
 * Una fila de Tus listas. Mantener una lista o carpeta abre sus opciones; con [arranging] («Mover» en ellas), cada
 * una se arrastra a su sitio y tocar no abre nada. Las carpetas vacías no se mueven: no tienen sitio entre las
 * listas, van delante.
 */
@Composable
private fun ShelfRow(
    entries: List<Shelved>,
    arranging: Boolean,
    modifier: Modifier = Modifier,
    onMove: (List<Shelved>) -> Unit,
    onOpen: (Shelved) -> Unit,
    onMenu: (Shelved) -> Unit,
    dj: Boolean = false,
    djSubtitle: String = if (dj) "Pinchando" else "Mezcla para ti",
    tail: LazyListScope.() -> Unit = {},
) {
    val haptics = LocalHapticFeedback.current
    val state = rememberLazyListState()
    // Un solo estado para siempre: el gesto de arrastre se queda con lo que veía al empezar, y con
    // remember(entries) el segundo arrastre leía (y guardaba) la fila de antes del primero.
    var order by remember { mutableStateOf(entries) }
    LaunchedEffect(entries) { order = entries }
    val saved by rememberUpdatedState(entries)
    val moved by rememberUpdatedState(onMove)
    val reorder = rememberReorderableLazyListState(state) { from, to ->
        val a = order.indexOfFirst { it.key == from.key }
        val b = order.indexOfFirst { it.key == to.key }
        if (a < 0 || b < 0 || !order[b].movable) return@rememberReorderableLazyListState
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        order = order.toMutableList().apply { add(b, removeAt(a)) }
    }
    LazyRow(modifier, state = state, contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        items(order, key = { it.key }) { e ->
            ReorderableItem(reorder, e.key) { dragging ->
                val movable = arranging && e.movable
                // Recolocando, lo que se puede mover tiembla un poco, como en la pantalla de inicio.
                val wobble = if (movable && !dragging) {
                    val t = rememberInfiniteTransition(label = "wobble")
                    t.animateFloat(-1.2f, 1.2f, infiniteRepeatable(tween(150 + (e.key.hashCode() and 63), easing = LinearEasing), RepeatMode.Reverse), label = "wobble").value
                } else 0f
                val lift = Modifier
                    .graphicsLayer {
                        rotationZ = wobble
                        if (dragging) {
                            scaleX = 1.05f; scaleY = 1.05f
                            shadowElevation = 12.dp.toPx()
                            shape = RoundedCornerShape(Radius.lg)
                            clip = true
                        }
                    }
                    .background(if (dragging) Oto.colors.field else Color.Transparent, RoundedCornerShape(Radius.lg))
                    .draggableHandle(
                        enabled = movable,
                        onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                        onDragStopped = { if (order.map { it.key } != saved.map { it.key }) moved(order) },
                    )
                val click = { if (!arranging) onOpen(e) }
                val hold = { if (!arranging) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onMenu(e) } }
                when {
                    e.special == "dj" -> DjCard(dj, onClick = click, modifier = lift, subtitle = djSubtitle, onLongClick = hold)
                    e.folder == null -> PlaylistCard(e.lists.first(), onClick = click, onLongClick = hold, modifier = lift)
                    else -> FolderCard(e.folder, e.lists, onClick = click, onLongClick = hold, modifier = lift)
                }
            }
        }
        tail()
    }
}

@Composable
private fun PlaylistCard(p: LocalPlaylist, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null) {
    val c = Oto.colors
    Column(
        modifier
            .width(140.dp + Space.md)
            .clip(RoundedCornerShape(Radius.lg))
            .combinedClickable(remember { MutableInteractionSource() }, ripple(color = c.text), onLongClick = onLongClick, onClick = onClick)
            .padding(Space.xs + 2.dp),
    ) {
        if (p.id == LIKED_ID) LikedArt(140.dp, songs = p.songs) else Mosaic(p.songs, 140.dp)
        Spacer(Modifier.height(Space.sm))
        Text(p.name, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(count(p.songs.size), style = OtoType.rowSub, color = c.textMuted, maxLines = 1)
    }
}

/** Lo que va en Tus listas: una lista suelta, una carpeta ([folder]) con las suyas, o el DJ o Me gusta ([special]). */
private data class Shelved(val folder: String?, val lists: List<LocalPlaylist>, val special: String? = null) {
    val key get() = special ?: folder?.let { "d:$it" } ?: lists.first().id

    /** Las carpetas vacías no se mueven: no tienen sitio entre las listas, van delante. */
    val movable get() = special != null || lists.isNotEmpty()

    val name get() = folder ?: lists.firstOrNull()?.name.orEmpty()
}

/**
 * Tus listas como se ven en Tus listas: las carpetas aún vacías delante (como lo recién creado) y después cada lista
 * suelta, o cada carpeta en el sitio de la primera de sus listas.
 */
private fun shelfOf(playlists: List<LocalPlaylist>, folders: Set<String>): List<Shelved> {
    val used = playlists.mapNotNullTo(HashSet()) { it.folder }
    return folders.filter { it !in used }.sorted().map { Shelved(it, emptyList()) } +
        playlists.groupBy { it.folder ?: "\u0000" + it.id }.values.map { g -> Shelved(g.first().folder, g) }
}

/** Lo oído hace menos, primero; lo nunca oído, detrás y en su orden. Una carpeta cuenta cuando suena ella o una suya. */
private fun byPlayed(entries: List<Shelved>, played: Map<String, Long>): List<Shelved> =
    entries.sortedByDescending { e -> maxOf(played[e.key] ?: 0L, e.lists.maxOfOrNull { played[it.id] ?: 0L } ?: 0L) }

/** Listas y carpetas en baldosas de dos en dos. [enabled] = false: recolocando la fila de arriba, se apagan. */
@Composable
private fun Tiles(entries: List<Shelved>, modifier: Modifier = Modifier, enabled: Boolean = true, onOpen: (Shelved) -> Unit, onMenu: (Shelved) -> Unit) {
    val dim by animateFloatAsState(if (enabled) 1f else 0.4f, tween(Motion.EFFECTS), label = "tilesDim")
    Column(modifier.padding(horizontal = Space.lg).graphicsLayer { alpha = dim }, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        entries.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                pair.forEach { e -> Tile(e, Modifier.weight(1f), enabled, onClick = { onOpen(e) }, onLongClick = { onMenu(e) }) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Una lista o carpeta en pequeño: la portada a la izquierda, a sangre, y el nombre con lo que tiene. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(e: Shelved, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit, onLongClick: () -> Unit) {
    val c = Oto.colors
    val haptics = LocalHapticFeedback.current
    Row(
        modifier
            .height(TILE)
            .clip(RoundedCornerShape(14.dp))
            .background(c.field)
            .border(1.dp, c.line.copy(alpha = .055f), RoundedCornerShape(14.dp))
            .combinedClickable(
                remember { MutableInteractionSource() }, ripple(color = c.text), enabled = enabled,
                onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() }, onClick = onClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (e.folder != null) FolderArt(e.lists, TILE, corner = 0.dp) else Mosaic(e.lists.first().songs, TILE, corner = 0.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(end = Space.sm)) {
            Text(e.name, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (e.folder != null) folderCount(e.lists.size) else count(e.lists.first().songs.size),
                style = OtoType.rowSub.copy(fontSize = 12.sp, lineHeight = 16.sp), color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** «Todas tus listas», con cuántas hay. */
@Composable
private fun AllRow(n: Int, enabled: Boolean, onClick: () -> Unit) {
    val c = Oto.colors
    val dim by animateFloatAsState(if (enabled) 1f else 0.4f, tween(Motion.EFFECTS), label = "allDim")
    Row(
        Modifier
            .padding(start = Space.lg, end = Space.lg, top = Space.sm)
            .fillMaxWidth()
            .height(48.dp)
            .graphicsLayer { alpha = dim }
            .clip(CircleShape)
            .background(c.field)
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), enabled = enabled, onClick = onClick)
            .padding(start = Space.lg, end = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Todas tus listas", style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.08f), color = c.text)
        Spacer(Modifier.width(Space.sm))
        Text("$n", style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.weight(1f))
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(22.dp), tint = c.textMuted)
    }
}

private enum class ListsFilter(val label: String) { Lists("Listas"), Folders("Carpetas"), Downloaded("Descargadas") }

/**
 * Todas tus listas y carpetas en baldosas: por cuándo sonaron, por nombre o en tu orden; y solo las listas, las
 * carpetas o lo descargado. Recolocando ([arranging]) cada una se arrastra a su sitio: ese es «Tu orden», el mismo de
 * Tu música.
 */
@Composable
private fun AllListsView(
    entries: List<Shelved>,
    played: Map<String, Long>,
    downloaded: Set<String>,
    savedSort: ListsSort?,
    arranging: Boolean,
    onBack: () -> Unit,
    onOpen: (Shelved) -> Unit,
    onMenu: (Shelved) -> Unit,
    onNew: () -> Unit,
    onDoneArranging: () -> Unit,
    onMove: (List<String>) -> Unit,
) {
    val c = Oto.colors
    val memory = MenuMemory.of()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var filter by rememberSaveable { mutableStateOf<ListsFilter?>(null) }
    // Recolocar es cambiar «Tu orden»: al acabar se sigue viendo así, no vuelve a otro orden.
    LaunchedEffect(arranging) { if (arranging) memory.setListsSort(ListsSort.Custom) }
    val sort = if (arranging) ListsSort.Custom else savedSort ?: return
    val lists = remember(entries) { entries.flatMap { it.lists } }
    val shown = remember(entries, played, downloaded, sort, filter, arranging) {
        val base = when (if (arranging) null else filter) {
            null -> entries
            ListsFilter.Lists -> lists.map { Shelved(null, listOf(it)) }
            ListsFilter.Folders -> entries.filter { it.folder != null }
            ListsFilter.Downloaded -> lists.filter { it.id in downloaded }.map { Shelved(null, listOf(it)) }
        }
        when (sort) {
            ListsSort.Recent -> byPlayed(base, played)
            ListsSort.Name -> Collator.getInstance(Locale.forLanguageTag("es")).let { k -> k.strength = Collator.PRIMARY; base.sortedWith { a, b -> k.compare(a.name, b.name) } }
            ListsSort.Custom -> base
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = Space.sm, end = Space.md), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
            Column(Modifier.weight(1f)) {
                Text("Tus listas", style = OtoType.title, color = c.text)
                val folders = entries.count { it.folder != null }
                Text(
                    listOfNotNull(if (lists.size == 1) "1 lista" else "${lists.size} listas", folders.takeIf { it > 0 }?.let { if (it == 1) "1 carpeta" else "$it carpetas" }).joinToString(" · "),
                    style = OtoType.rowSub, color = c.textMuted,
                )
            }
            AnimatedContent(arranging, transitionSpec = { fadeIn(tween(Motion.EFFECTS)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) }, label = "listsAction") { a ->
                if (a) Pill("Listo", onDoneArranging, icon = R.drawable.ic_check) else Pill("Nueva", onNew, filled = false, icon = R.drawable.ic_add)
            }
        }
        AnimatedContent(arranging, transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) }, label = "listsBar") { a ->
            if (a) Text(
                "Arrastra cada una a su sitio. Este es «Tu orden», el mismo que en Tu música.",
                style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md),
            ) else LazyRow(
                contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.xs),
                modifier = Modifier.padding(vertical = Space.sm),
            ) {
                item(key = "sort") {
                    SortChip(sort) {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        scope.launch { memory.setListsSort(ListsSort.entries[(sort.ordinal + 1) % ListsSort.entries.size]) }
                    }
                }
                items(ListsFilter.entries, key = { it.name }) { f -> Chip(f.label, f == filter) { filter = if (filter == f) null else f } }
            }
        }
        if (shown.isEmpty()) when (filter) {
            ListsFilter.Folders -> Empty(R.drawable.ic_folder, "No tienes carpetas", "Junta varias listas en una con «Nueva» y «Carpeta».")
            ListsFilter.Downloaded -> Empty(R.drawable.ic_download_for_offline, "Nada descargado", "En una lista, toca ··· y elige «Descargar».")
            else -> Empty(R.drawable.ic_queue_music, "Aún no tienes listas", "Crea una con «Nueva», o tráete las tuyas de Spotify desde Ajustes.")
        } else ListsGrid(shown, arranging, onOpen, onMenu, onMove)
    }
}

/** El orden de «Todas tus listas»: tocarla pasa al siguiente. */
@Composable
private fun SortChip(sort: ListsSort, onNext: () -> Unit) {
    val c = Oto.colors
    Row(
        Modifier
            .clip(CircleShape)
            .background(c.field)
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onNext)
            .padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_swap_vert), null, Modifier.size(18.dp), tint = c.text)
        Spacer(Modifier.width(Space.xs))
        AnimatedContent(sort, transitionSpec = { fadeIn(tween(Motion.EFFECTS)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) using SizeTransform(clip = false) }, label = "sortChip") { s ->
            Text(s.label, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = c.text, maxLines = 1)
        }
    }
}

/** Las baldosas de «Todas tus listas»; recolocando, cada una se arrastra (como la fila de arriba de Tu música). */
@Composable
private fun ListsGrid(entries: List<Shelved>, arranging: Boolean, onOpen: (Shelved) -> Unit, onMenu: (Shelved) -> Unit, onMove: (List<String>) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val state = rememberLazyGridState()
    // Un solo estado para siempre, como en ShelfRow: el gesto se queda con lo que veía al empezar.
    var order by remember { mutableStateOf(entries) }
    LaunchedEffect(entries) { order = entries }
    val saved by rememberUpdatedState(entries)
    val moved by rememberUpdatedState(onMove)
    val reorder = rememberReorderableLazyGridState(state) { from, to ->
        val a = order.indexOfFirst { it.key == from.key }
        val b = order.indexOfFirst { it.key == to.key }
        if (a < 0 || b < 0 || !order[b].movable) return@rememberReorderableLazyGridState
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        order = order.toMutableList().apply { add(b, removeAt(a)) }
    }
    LazyVerticalGrid(
        GridCells.Fixed(2), Modifier.fillMaxSize(), state = state,
        contentPadding = PaddingValues(start = Space.lg, end = Space.lg, top = Space.xs, bottom = Space.lg),
        horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        items(order, key = { it.key }) { e ->
            if (!arranging) {
                Tile(e, onClick = { onOpen(e) }, onLongClick = { onMenu(e) })
                return@items
            }
            ReorderableItem(reorder, e.key) { dragging ->
                val movable = e.movable
                val wobble = if (movable && !dragging) {
                    val t = rememberInfiniteTransition(label = "tileWobble")
                    t.animateFloat(-0.8f, 0.8f, infiniteRepeatable(tween(150 + (e.key.hashCode() and 63), easing = LinearEasing), RepeatMode.Reverse), label = "tileWobble").value
                } else 0f
                Tile(
                    e,
                    Modifier
                        .graphicsLayer {
                            rotationZ = wobble
                            if (dragging) {
                                scaleX = 1.05f; scaleY = 1.05f
                                shadowElevation = 12.dp.toPx()
                                shape = RoundedCornerShape(Radius.md)
                                clip = true
                            }
                        }
                        .draggableHandle(
                            enabled = movable,
                            onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                            onDragStopped = { if (order.map { it.key } != saved.map { it.key }) moved(order.flatMap { o -> o.lists.map { it.id } }) },
                        ),
                    enabled = !arranging,
                    onClick = { onOpen(e) },
                    onLongClick = { onMenu(e) },
                )
            }
        }
    }
}

/** Lo buscado hace poco, al tocar el buscador vacío: búsquedas y lo que abriste desde ellas, cada cosa con su ×. */
@Composable
private fun Recents(list: List<Recent>?, onPick: (Recent) -> Unit, onForget: (Recent) -> Unit) {
    val c = Oto.colors
    when {
        list == null -> Unit
        list.isEmpty() -> Empty(R.drawable.ic_search, "Busca lo que quieras", "Canciones, artistas, álbumes o listas. Lo que busques se queda aquí.")
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg)) {
            item(key = "title") {
                Text("RECIENTES", style = OtoType.label, color = c.textMuted, modifier = Modifier.padding(start = Space.sm, top = Space.sm, bottom = Space.xs))
            }
            items(list, key = { it.key }) { r ->
                SongRow(
                    r.title,
                    when (r.kind) {
                        Recent.Kind.Query -> ""
                        Recent.Kind.Artist -> "Artista"
                        Recent.Kind.Album -> listOfNotNull("Álbum", r.sub).joinToString(" · ")
                        Recent.Kind.Playlist -> listOfNotNull("Lista", r.sub).joinToString(" · ")
                    },
                    r.art, false, onClick = { onPick(r) },
                    modifier = Modifier.animateItem(),
                    round = r.kind == Recent.Kind.Artist,
                    lead = if (r.kind != Recent.Kind.Query) null else ({
                        Box(Modifier.size(44.dp).clip(CircleShape).background(c.field), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_history), null, Modifier.size(22.dp), tint = c.textMuted)
                        }
                    }),
                    trailing = {
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).clickable(remember { MutableInteractionSource() }, ripple(color = c.text)) { onForget(r) },
                            contentAlignment = Alignment.Center,
                        ) { Icon(painterResource(R.drawable.ic_close), "Quitar", Modifier.size(20.dp), tint = c.textMuted) }
                    },
                )
            }
        }
    }
}

/** Una carpeta: las portadas de sus primeras listas, con la marca de carpeta. */
@Composable
private fun FolderCard(name: String, lists: List<LocalPlaylist>, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Oto.colors
    Column(
        modifier
            .width(140.dp + Space.md)
            .clip(RoundedCornerShape(Radius.lg))
            .combinedClickable(remember { MutableInteractionSource() }, ripple(color = c.text), onLongClick = onLongClick, onClick = onClick)
            .padding(Space.xs + 2.dp),
    ) {
        FolderArt(lists, 140.dp)
        Spacer(Modifier.height(Space.sm))
        Text(name, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(folderCount(lists.size), style = OtoType.rowSub, color = c.textMuted, maxLines = 1)
    }
}

/** Cuatro listas en cuadrícula (cada una, su primera carátula) y la carpeta en una esquina. */
@Composable
private fun FolderArt(lists: List<LocalPlaylist>, size: Dp, corner: Dp = if (size < 64.dp) Radius.sm else Radius.md) {
    val c = Oto.colors
    // Vacía, solo la carpeta, grande.
    if (lists.none { it.songs.isNotEmpty() }) {
        Box(Modifier.size(size).clip(RoundedCornerShape(corner)).background(c.field), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(size * 0.3f), tint = c.textFaint)
        }
        return
    }
    Box(Modifier.size(size)) {
        Mosaic(lists.mapNotNull { l -> l.songs.firstOrNull { it.artwork != null } }, size, corner)
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .padding(size * 0.06f)
                .size(size * 0.24f)
                .clip(CircleShape)
                .background(c.base.copy(alpha = 0.78f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(size * 0.13f), tint = c.text)
        }
    }
}

private fun folderCount(n: Int) = if (n == 1) "Carpeta · 1 lista" else "Carpeta · $n listas"

/** Dentro de una carpeta: sus listas, para abrirlas, y sonar todas seguidas. */
@Composable
private fun FolderView(
    name: String,
    lists: List<LocalPlaylist>,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onPlay: (List<LocalPlaylist>) -> Unit,
    onMenu: () -> Unit,
    onAdd: () -> Unit,
    onListMenu: (LocalPlaylist) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg)) {
        item(key = "head") {
            PageHeader(onBack, { FolderArt(lists, 112.dp) }, name, folderCount(lists.size), onMenu = onMenu) {
                if (lists.any { it.songs.isNotEmpty() }) {
                    Pill("Reproducir", { onPlay(lists) }, icon = R.drawable.ic_play_arrow)
                    ShuffleButton(FOLDER_PREFIX + name)
                } else Pill("Añadir listas", onAdd, icon = R.drawable.ic_add)
            }
        }
        if (lists.isEmpty()) item(key = "empty") {
            Empty(R.drawable.ic_folder, "Está vacía", "Añade listas con el botón de arriba, o desde el menú (···) de cada lista.", Modifier.height(220.dp))
        }
        items(lists, key = { it.id }) { l ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.lg))
                    .combinedClickable(remember { MutableInteractionSource() }, ripple(color = Oto.colors.text), onLongClick = { onListMenu(l) }) { onOpen(l.id) }
                    .padding(horizontal = Space.sm, vertical = 6.dp)
                    .animateItem(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Mosaic(l.songs, 52.dp)
                Spacer(Modifier.width(Space.md))
                Column(Modifier.weight(1f)) {
                    Text(l.name, style = OtoType.rowTitle, color = Oto.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(count(l.songs.size), style = OtoType.rowSub, color = Oto.colors.textMuted, maxLines = 1)
                }
            }
        }
    }
}

/** Qué listas van en [folder]: todas las tuyas con su marca; las de otra carpeta dicen cuál. */
@Composable
private fun ColumnScope.FillFolder(folder: String, lists: List<LocalPlaylist>, onToggle: (LocalPlaylist, Boolean) -> Unit) {
    val c = Oto.colors
    FloatHeader({ FolderArt(lists.filter { it.folder == folder }, 48.dp) }, folder, "Marca las listas que van dentro")
    if (lists.isEmpty()) Text("Aún no tienes listas.", style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(horizontal = Space.md, vertical = Space.sm))
    LazyColumn(Modifier.heightIn(max = 420.dp)) {
        items(lists, key = { it.id }) { l ->
            val inside = l.folder == folder
            ToggleRow({ Mosaic(l.songs, 40.dp) }, l.name, l.folder?.takeIf { !inside }?.let { "En «$it»" } ?: count(l.songs.size), inside) { onToggle(l, !inside) }
        }
    }
}

/** A qué carpeta va una lista: una de las que hay, una nueva o ninguna. */
@Composable
private fun ColumnScope.MoveTo(list: LocalPlaylist, folders: List<String>, onPick: (String?) -> Unit) {
    val c = Oto.colors
    FloatHeader({ Mosaic(list.songs, 48.dp) }, list.name, if (list.folder == null) "Elige en qué carpeta va" else "Ahora en «${list.folder}»")
    folders.forEach { f ->
        ActionRow(R.drawable.ic_folder, f, trailing = if (f == list.folder) { { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = c.accent) } } else null) {
            onPick(f)
        }
    }
    if (list.folder != null) ActionRow(R.drawable.ic_close, "Sacarla de «${list.folder}»") { onPick(null) }
    Box(Modifier.padding(horizontal = Space.xs)) {
        NewListRow("", label = "Nueva carpeta…", icon = R.drawable.ic_create_new_folder) { onPick(it) }
    }
}

@Composable
private fun ColumnScope.FolderActions(
    folder: String,
    lists: List<LocalPlaylist>,
    pinned: Boolean,
    onPin: () -> Unit,
    onAdd: () -> Unit,
    onRename: () -> Unit,
    onArrange: (() -> Unit)?,
    onUngroup: () -> Unit,
) {
    FloatHeader({ FolderArt(lists, 48.dp) }, folder, folderCount(lists.size))
    ActionRow(R.drawable.ic_keep, if (pinned) "Quitar de arriba" else "Fijar arriba", onClick = onPin)
    onArrange?.let { ActionRow(R.drawable.ic_swap_horiz, "Mover", onClick = it) }
    ActionRow(R.drawable.ic_add, "Añadir o quitar listas", onClick = onAdd)
    ActionRow(R.drawable.ic_edit, "Cambiar el nombre", onClick = onRename)
    // Sus listas se quedan, fuera de ella.
    ActionRow(R.drawable.ic_folder, "Deshacer la carpeta", onClick = onUngroup)
}

/** Aún sin listas: un hueco con el borde suave que invita a crear la primera. */
@Composable
private fun NewListCard(onClick: () -> Unit) {
    val c = Oto.colors
    Column(
        Modifier
            .width(140.dp + Space.md)
            .clip(RoundedCornerShape(Radius.lg))
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick)
            .padding(Space.xs + 2.dp),
    ) {
        Box(
            Modifier.size(140.dp).clip(RoundedCornerShape(Radius.md)).background(c.field),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(c.accent.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_add), null, Modifier.size(28.dp), tint = c.accent)
            }
        }
        Spacer(Modifier.height(Space.sm))
        Text("Nueva lista", style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = c.text, maxLines = 1)
        Text("Crea la primera", style = OtoType.rowSub, color = c.textMuted, maxLines = 1)
    }
}

// ---- Lo que flota ----

@Composable
private fun ActionRow(icon: Int, text: String, tint: Color = Oto.colors.text, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val c = Oto.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick)
            .padding(horizontal = Space.md, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = if (tint == c.text) c.textMuted else tint)
        Spacer(Modifier.width(Space.lg))
        Text(text, style = OtoType.rowTitle, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
private fun ColumnScope.SongActions(
    h: Held,
    onNext: () -> Unit,
    onEnqueue: () -> Unit,
    onStartDj: () -> Unit,
    onSave: () -> Unit,
    onRemoteQueue: (() -> Unit)?,
    download: Boolean?,
    onDownload: () -> Unit,
    onArtist: (String, String) -> Unit,
    onAlbum: (AlbumItem) -> Unit,
    onRemove: (() -> Unit)?,
    here: String?,
    inAlbum: Boolean,
) {
    val c = Oto.colors
    val context = LocalContext.current
    val song = h.song
    FloatHeader({ Art(song.thumbnail, 48.dp, Radius.sm) }, song.title, song.artists.joinToString { it.name })
    Spacer(Modifier.height(Space.xs))
    // Las canciones de tus listas no traen ni el álbum ni los artistas por separado: se piden al abrir el menú.
    val own = song.artists.map { it.name to it.id }
    var details by remember(song.id) { mutableStateOf(SongArtists.knownDetails(song.id)) }
    var asked by remember(song.id) { mutableStateOf(details != null) }
    LaunchedEffect(song.id) {
        if (details == null && (SongArtists.needsLookup(own) || song.album == null && !inAlbum)) details = SongArtists.details(song.id)
        asked = true
    }
    ActionRow(R.drawable.ic_play_next, "Reproducir a continuación", onClick = onNext)
    ActionRow(R.drawable.ic_queue_music, "Añadir a la cola", onClick = onEnqueue)
    ActionRow(R.drawable.ic_graphic_eq, "Arrancar DJ desde aquí", onClick = onStartDj)
    if (onRemoteQueue != null) ActionRow(R.drawable.ic_link_devices, "Añadir a la cola del ordenador", onClick = onRemoteQueue)
    ActionRow(R.drawable.ic_add, "Guardar en…", onClick = onSave)
    if (download != null) ActionRow(if (download) R.drawable.ic_download else R.drawable.ic_close, if (download) "Descargar" else "Quitar la descarga", onClick = onDownload)
    SongArtists.links(own, details?.linked, here).forEach { (name, id) -> ActionRow(R.drawable.ic_person, "Ir a $name") { onArtist(id.orEmpty(), name) } }
    if (!inAlbum) AlbumRow(song, song.album ?: details?.album, asked, onAlbum)
    ActionRow(R.drawable.ic_share, "Compartir") { shareSong(context, song.id, song.title, song.artists.joinToString { it.name }) }
    if (onRemove != null) ActionRow(R.drawable.ic_delete, if (h.list == LIKED_ID) "Quitar de Me gusta" else "Quitar de esta lista", onClick = onRemove)
}

/**
 * «Ir al álbum». Está desde el principio, apagada mientras se pregunta cuál es: si apareciera después, movería lo de
 * debajo justo al ir a tocarlo. Tocada antes de tiempo, se abre en cuanto se sabe.
 */
@Composable
private fun AlbumRow(song: SongItem, album: Album?, asked: Boolean, onAlbum: (AlbumItem) -> Unit) {
    val c = Oto.colors
    var waiting by remember(song.id) { mutableStateOf(false) }
    val go = { a: Album -> onAlbum(AlbumItem(browseId = a.id, playlistId = "", title = a.name, artists = song.artists, thumbnail = song.thumbnail)) }
    LaunchedEffect(album, waiting) { if (waiting && album != null) go(album) }
    val none = album == null && asked
    ActionRow(R.drawable.ic_vinyl, if (none) "No está en ningún álbum" else "Ir al álbum", tint = if (album == null) c.textFaint else c.text) {
        if (album != null) go(album) else if (!asked) waiting = true
    }
}

@Composable
private fun ColumnScope.ListActions(
    list: LocalPlaylist,
    pinned: Boolean,
    downloaded: Boolean,
    /** Cuántas hay ya descargadas, si la lista lo está. */
    downloadState: Int?,
    onDownload: () -> Unit,
    onPin: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onArrange: (() -> Unit)? = null,
) {
    // Borrar y quitar la descarga van al primer toque: el aviso de abajo deja deshacerlo.
    val sub = count(list.songs.size) + when {
        downloadState == null -> ""
        downloadState >= list.songs.size -> " · descargada"
        else -> " · bajando $downloadState de ${list.songs.size}"
    }
    FloatHeader({ if (list.id == LIKED_ID) LikedArt(48.dp, songs = list.songs) else Mosaic(list.songs, 48.dp) }, list.name, sub)
    if (list.songs.isNotEmpty() || downloaded) {
        if (!downloaded) ActionRow(R.drawable.ic_download, "Descargar", onClick = onDownload)
        else ActionRow(R.drawable.ic_download_done, "Quitar la descarga", onClick = onDownload)
    }
    // Me gusta no se fija, ni se renombra, ni se mueve ni se borra.
    if (list.id == LIKED_ID) {
        onArrange?.let { ActionRow(R.drawable.ic_swap_horiz, "Mover", onClick = it) }
        return
    }
    // Dentro de una carpeta, lo que se fija es la carpeta.
    if (list.folder == null) ActionRow(R.drawable.ic_keep, if (pinned) "Quitar de arriba" else "Fijar arriba", onClick = onPin)
    onArrange?.let { ActionRow(R.drawable.ic_swap_horiz, "Mover", onClick = it) }
    ActionRow(R.drawable.ic_edit, "Cambiar el nombre", onClick = onRename)
    ActionRow(R.drawable.ic_folder, if (list.folder == null) "Meter en una carpeta" else "Cambiar de carpeta", onClick = onMove)
    ActionRow(R.drawable.ic_delete, "Borrar la lista", onClick = onDelete)
}

@Composable
private fun ColumnScope.NameField(n: Naming, onDone: (String) -> Unit) {
    val c = Oto.colors
    var name by remember(n) { mutableStateOf(n.folder ?: n.rename?.name.orEmpty()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(n) { delay(120); focus.requestFocus() }
    val ok = name.isNotBlank()
    FloatHeader(
        {
            IconArt(
                when { n.rename != null || n.folder != null -> R.drawable.ic_edit; n.newFolder -> R.drawable.ic_create_new_folder; else -> R.drawable.ic_queue_music },
                48.dp,
            )
        },
        when { n.rename != null || n.folder != null -> "Cambiar el nombre"; n.newFolder -> "Nueva carpeta"; else -> "Nueva lista" },
        n.rename?.name ?: n.folder,
    )
    Spacer(Modifier.height(Space.sm))
    Box(
        Modifier
            .padding(horizontal = Space.sm)
            .fillMaxWidth()
            .height(50.dp)
            .clip(CircleShape)
            .background(c.field)
            .border(1.dp, c.line, CircleShape)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val style = OtoType.body.copy(fontSize = OtoType.body.fontSize * 1.07f)
        if (name.isEmpty()) Text("Ponle un nombre", style = style, color = c.textFaint)
        BasicTextField(
            value = name,
            onValueChange = { name = it.take(60) },
            singleLine = true,
            textStyle = style.copy(color = c.text),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, capitalization = KeyboardCapitalization.Sentences),
            keyboardActions = KeyboardActions(onDone = { if (ok) onDone(name) }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
    Spacer(Modifier.height(Space.md))
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs), horizontalArrangement = Arrangement.End) {
        Box(Modifier.graphicsLayer { alpha = if (ok) 1f else 0.4f }) {
            Pill(if (n.rename != null) "Guardar" else "Crear", { if (ok) onDone(name) }, icon = R.drawable.ic_check)
        }
    }
}

private const val TOP_SONGS = 5
private const val RECOMPUTE_MS = 1_500L
private const val SONGS_PER_COLUMN = 4
private const val TILES = 6
private val TILE = 56.dp
private const val NOTICE_MS = 1_800L
internal const val UNDO_MS = 4_000L

/** El rojo suave de lo que pide un segundo toque. */
private val DANGER = Color(0xFFFF8A80)

/** La tarjeta de Explorar que abre «Tu resumen». */
@Composable
private fun RecapCard(recap: io.github.iaguito22.oto.dj.Recap, onClick: () -> Unit) {
    Box(Modifier.padding(horizontal = Space.md, vertical = Space.sm)) {
        RecapCover(recap, Oto.colors.accent, onClick)
    }
}

/** «Tu resumen»: lo escuchado en este móvil ([io.github.iaguito22.oto.dj.Recap]). [artwork]: la carátula entre lo tuyo. */
@Composable
private fun RecapView(
    recap: io.github.iaguito22.oto.dj.Recap,
    currentId: String?,
    artwork: (String) -> String?,
    onBack: () -> Unit,
    onPlay: (io.github.iaguito22.oto.dj.Recap.Song) -> Unit,
    onArtist: (String, String) -> Unit,
) {
    val c = Oto.colors
    val es = java.util.Locale.forLanguageTag("es")
    val since = remember(recap.since) {
        java.time.Instant.ofEpochMilli(recap.since).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d 'de' MMMM", es))
    }
    // Las barras crecen al entrar, con algo de rebote.
    val grow = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 120f)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg)) {
        item(key = "head") {
            Column(Modifier.padding(bottom = Space.md)) {
                RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
                Column(Modifier.padding(horizontal = Space.sm)) {
                    Text("Tu resumen", style = OtoType.title, color = c.text)
                    Text(if (recap.empty) "Aún no hay escuchas en este móvil" else "Desde el $since · en este móvil", style = OtoType.rowSub, color = c.textMuted)
                }
            }
        }
        if (recap.empty) return@LazyColumn
        item(key = "stories") {
            Box(Modifier.padding(horizontal = Space.sm)) {
                RecapStories(recap, c.accent, onPlay, onArtist) { id, size ->
                    artwork(id)?.let { Art(it, size, size) }
                }
            }
        }
        item(key = "songsTitle") { SectionTitle("Lo más escuchado") }
        itemsIndexed(recap.topSongs, key = { i, s -> "song:$i:${s.id}" }) { i, s ->
            SongRow("${i + 1}. ${s.title}", s.artist, artwork(s.id), s.id == currentId, onClick = { onPlay(s) },
                trailing = { Text(if (s.times == 1) "1 vez" else "${s.times} veces", style = OtoType.rowSub, color = c.textMuted) })
        }
        item(key = "artistsTitle") { SectionTitle("Tus artistas") }
        item(key = "artists") {
            val most = recap.topArtists.maxOfOrNull { it.minutes }?.coerceAtLeast(1) ?: 1
            Column(Modifier.padding(horizontal = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                recap.topArtists.forEachIndexed { i, a ->
                    val open = a.id?.let { id -> Modifier.clickable { onArtist(id, a.name) } } ?: Modifier
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm)).then(open).padding(Space.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}  ${a.name}", style = OtoType.rowTitle, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(recapHours(a.minutes), style = OtoType.rowSub, color = c.textMuted)
                        }
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.field)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth((a.minutes.toFloat() / most * grow.value).coerceIn(0f, 1f))
                                .clip(CircleShape).background(if (i == 0) c.accent else c.textMuted))
                        }
                    }
                }
            }
        }
        if (recap.months.size > 1) {
            item(key = "monthsTitle") { SectionTitle("Mes a mes") }
            item(key = "months") {
                val most = recap.months.maxOf { it.minutes }.coerceAtLeast(1)
                Row(Modifier.fillMaxWidth().height(140.dp).padding(horizontal = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.Bottom) {
                    recap.months.takeLast(6).forEach { m ->
                        Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                            Text(recapHours(m.minutes), style = OtoType.rowSub, color = c.textMuted, maxLines = 1)
                            Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().fillMaxHeight((0.75f * m.minutes / most * grow.value).coerceIn(0.02f, 0.8f))
                                .clip(RoundedCornerShape(Radius.sm)).background(if (m.minutes == most) c.accent else c.field))
                            Text(m.month.month.getDisplayName(java.time.format.TextStyle.SHORT, es), style = OtoType.rowSub, color = c.textMuted)
                        }
                    }
                }
            }
        }
    }
}
