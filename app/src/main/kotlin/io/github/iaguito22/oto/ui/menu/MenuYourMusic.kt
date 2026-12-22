package io.github.iaguito22.oto.ui.menu

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.sp
import sh.calvin.reorderable.rememberReorderableLazyGridState
import java.text.Collator
import java.util.Locale
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.foundation.border
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.innertube.models.Album
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjMood
import io.github.iaguito22.oto.toSong
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import io.github.iaguito22.oto.FOLDER_PREFIX
import io.github.iaguito22.oto.Shelved
import io.github.iaguito22.oto.shelfOf

/** Tus listas arriba (con crear una nueva a mano) y lo último que ha sonado debajo. */
@Composable
internal fun YourMusic(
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
internal fun PlaylistCard(p: LocalPlaylist, onClick: () -> Unit, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null) {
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
internal fun AllListsView(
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
internal fun Recents(list: List<Recent>?, onPick: (Recent) -> Unit, onForget: (Recent) -> Unit) {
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
internal fun FolderArt(lists: List<LocalPlaylist>, size: Dp, corner: Dp = if (size < 64.dp) Radius.sm else Radius.md) {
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

internal fun folderCount(n: Int) = if (n == 1) "Carpeta · 1 lista" else "Carpeta · $n listas"

/** Dentro de una carpeta: sus listas, para abrirlas, y sonar todas seguidas. */
@Composable
internal fun FolderView(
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

private const val TILES = 6
private val TILE = 56.dp
