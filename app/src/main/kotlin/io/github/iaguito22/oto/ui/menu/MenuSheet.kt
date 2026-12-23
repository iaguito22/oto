package io.github.iaguito22.oto.ui.menu

import io.github.iaguito22.oto.ui.rememberFollow
import io.github.iaguito22.oto.djStartFailed
import io.github.iaguito22.oto.djCardSubtitle
import io.github.iaguito22.oto.folderTakenNotice
import io.github.iaguito22.oto.songCount
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.ui.text.rememberTextMeasurer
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.exoplayer.offline.Download
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.Smart
import io.github.iaguito22.oto.playback.PlayerConnection
import io.github.iaguito22.oto.playback.collectionPlayback
import io.github.iaguito22.oto.playback.toggleCollection
import io.github.iaguito22.oto.toHeard
import io.github.iaguito22.oto.toSong
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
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
import io.github.iaguito22.oto.FOLDER_PREFIX
import io.github.iaguito22.oto.shelfOf

private enum class View { Tabs, Recent, Search, Page, Settings, Import, Account, Report }

/** Qué se ve: la vista y, en las páginas, cuántas hay apiladas (cada una entra como un paso más hondo). */
private data class Nav(val view: View, val depth: Int)

/** Una canción mantenida pulsada. [list]: la lista tuya en la que está, si es una. */
internal data class Held(val song: SongItem, val list: String? = null)

/** Pedir un nombre: para una lista nueva, para renombrar [rename] o para renombrar la carpeta [folder]. */
internal data class Naming(val rename: LocalPlaylist? = null, val folder: String? = null, val newFolder: Boolean = false)

/**
 * Un aviso de abajo. Con [undo] dura más y lleva «Deshacer»; [commit] hace de verdad lo avisado cuando el aviso se va
 * sin deshacerlo (o lo tapa otro, o se cierra el Menú).
 */
internal class Notice(val text: String, val undo: (() -> Unit)? = null, val commit: (() -> Unit)? = null)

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
    val followed by prefs.followed.collectAsStateWithLifecycle(initialValue = emptyList())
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
    val djHasMusic = playlists == null || playlists.any { it.songs.isNotEmpty() } || !liked?.songs.isNullOrEmpty()
    val launchDj: (DjMode) -> Unit = { mode ->
        if (!djHasMusic) say(djStartFailed(hasMusic = false))
        else { connection.playDj(mode, onFail = { say(djStartFailed(hasMusic = true)) }); onClose() }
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
    // Con lo que se está borrando y aún se puede deshacer: ese nombre sigue ocupado.
    val folderNames = (savedLists.orEmpty().mapNotNull { it.folder } + folders).distinct()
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
                            if (page == 0) YourMusic(history, liked, playlists, followed, onArtist = { vm.open(it.toItem()) }, pinned, folders, played, currentId, play, onHold = { hold(it, null) }, onOpen = vm::openLocal, onFolder = vm::openFolder, onNew = { creating = true },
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
                            onRetry = vm::retrySearch,
                            liked = liked, lists = playlists.orEmpty(), recents = recents,
                            play = { rememberSearch(null); play(it) },
                            onHold = { hold(it, null) },
                            onOpen = { focus.clearFocus(); rememberSearch(it); vm.open(it) },
                            onList = { focus.clearFocus(); rememberSearch(null); vm.openLocal(it) },
                            onArtist = { focus.clearFocus(); rememberSearch(null); vm.openArtist(it.id, it.name) },
                            onRecent = { r ->
                                scope.launch { memory.remember(r) }
                                val item = r.item()
                                if (item == null) { search(r.title); vm.searchNow() } else vm.open(item)
                                focus.clearFocus()
                            },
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
                            p, currentId, rememberFollow(prefs, p), onBack = vm::closeDetail, onRetry = vm::retryPage,
                            onPlay = { songs, i -> connection.playArtist(songs, i, p.item as ArtistItem, p.shelves.flatMap { it.items }.filterIsInstance<AlbumItem>()); onClose() },
                            play = play, onOpen = vm::open, onHold = { hold(it, null) },
                        ) else DetailView(
                            p, currentId, onBack = vm::closeDetail, onRetry = vm::retryPage,
                            playback = collectionPlayback(source, np.id, np.playing, item = p.item),
                            onPlay = { songs, i ->
                                if (i != null || !connection.toggleCollection(item = p.item)) {
                                    connection.playAll(songs, i, p.item)
                                    onClose()
                                }
                            }, onHold = { hold(it, null) },
                            onSave = { songs -> saving = Saving(songs.map { it.toHeard() }, p.item.title, songCount(songs.size), p.item.thumbnail) },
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
                            onSave = { saving = Saving(p.list.songs, p.list.name, songCount(p.list.songs.size), p.list.songs.firstOrNull()?.artwork) },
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
                            hasMusic = djHasMusic,
                            onBack = vm::closeDetail,
                            onStart = launchDj,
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
                NoticeHost(notice) { n -> notice = null; n.undo?.invoke() }
            }
            // Entrando con Google, el teclado es para la contraseña: el buscador sobra.
            if (view != View.Account && view != View.Report) SearchField(
                s.query, s.searching, onQuery = search,
                onSearch = { vm.searchNow(); rememberSearch(null); focus.clearFocus() },
                focus = searchFocus,
                onFocus = { searchFocused = it; if (it) vm.warmUpSearch() },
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
                    connection.playDjFrom(h.song, onFail = { say(djStartFailed(hasMusic = true)) })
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
            // Los mismos textos que la tarjeta que se mantiene pulsada.
            val djOn = source?.kind == "DJ" && np.playing
            FloatHeader({ DjArt(48.dp, djOn) }, "DJ", djCardSubtitle(djMode.takeIf { djOn }, idle = "Mezcla para ti"))
            ActionRow(R.drawable.ic_play_arrow, "Iniciar DJ") { djMenu = false; launchDj(DjMode.Club) }
            ActionRow(R.drawable.ic_timer, "Iniciar DJ rápido", trailing = { Text("~42 s", style = OtoType.rowSub, color = Oto.colors.textMuted) }) { djMenu = false; launchDj(DjMode.Adhd) }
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
            MoveTo(list, (playlists.orEmpty().mapNotNull { it.folder } + folders).distinct(), folderNames, onNew = { name ->
                scope.launch {
                    if (!prefs.createFolder(name)) {
                        say(folderTakenNotice(name.trim()))
                        return@launch
                    }
                    moving = null
                    prefs.moveToFolder(list.id, name)
                    say("«${list.name}» en «${name.trim()}»")
                }
            }, onPick = { folder ->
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
            NameField(n, folderNames, onDone = { name, refused ->
                // Una carpeta puede no guardarse (el PC acaba de ocupar ese nombre): la tarjeta sigue abierta y lo dice.
                if (!n.newFolder && n.folder == null) naming = null
                scope.launch {
                    if (n.newFolder) { if (prefs.createFolder(name)) { naming = null; vm.openFolder(name.trim()) } else refused() }
                    else if (n.folder != null) { if (prefs.renameFolder(n.folder, name)) { naming = null; vm.renameFolder(n.folder, name.trim()) } else refused() }
                    else if (n.rename != null) prefs.renamePlaylist(n.rename.id, name)
                    // Una lista vacía se abre: así se ve qué hacer para llenarla.
                    else vm.openLocal(prefs.createPlaylist(name))
                }
            })
        }
        Floating(saving, onDismiss = { saving = null }) { song -> SaveTo(song, onDone = { saving = null }) }
    }
}

/** Donde sale el aviso [notice], con su entrada y su salida. */
@Composable
internal fun NoticeHost(notice: Notice?, background: Color = Oto.colors.field, onUndo: (Notice) -> Unit) {
    AnimatedVisibility(
        notice != null,
        enter = fadeIn(tween(Motion.EFFECTS)) + scaleIn(spring(dampingRatio = 0.7f, stiffness = 600f), initialScale = 0.9f),
        exit = fadeOut(tween(Motion.EFFECTS_FAST)) + scaleOut(tween(Motion.EFFECTS_FAST), targetScale = 0.95f),
    ) {
        var last by remember { mutableStateOf<Notice?>(null) }
        notice?.let { last = it }
        last?.let { n -> NoticePill(n, background) { onUndo(n) } }
    }
}

/** El aviso: una frase y, si se puede, «Deshacer». Si no cabe, se acortan los nombres y no el final ([fitNames]). */
@Composable
private fun NoticePill(n: Notice, background: Color, onUndo: () -> Unit) {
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
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = OtoType.section, color = Oto.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(start = Space.lg, end = Space.lg, top = Space.lg, bottom = Space.sm),
    )
}

private const val RECOMPUTE_MS = 1_500L
private const val NOTICE_MS = 1_800L
internal const val UNDO_MS = 4_000L
