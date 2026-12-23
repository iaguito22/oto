package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.songCount
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.account.*
import io.github.iaguito22.oto.desktop.playback.*
import io.github.iaguito22.oto.desktop.ui.*
import io.github.iaguito22.oto.playback.CollectionPlayback
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Borde entre paneles: se arrastra para cambiar el ancho; por debajo de un mínimo el panel se pliega. */
@Composable
internal fun PanelHandle(accent: Color, gap: Dp, label: String, start: () -> Dp, reversed: Boolean = false,
    drag: (Dp) -> Unit, end: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val line by animateFloatAsState(if (dragging) 1f else if (hovered) .55f else 0f, tween(90), label = "borde")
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
internal fun SingleLibraryRail(width: () -> Dp, target: Dp, accent: Color, activeSection: Int, activeLocal: String?,
    likedList: LocalPlaylist, playlists: List<LocalPlaylist>, folders: Set<String>, recentLists: List<String>, djActive: Boolean,
    onSection: (Int) -> Unit, onList: (String) -> Unit, onPlay: (LocalPlaylist) -> Unit,
    onPlayFolder: (String, List<LocalPlaylist>) -> Unit,
    playback: (String) -> CollectionPlayback, onToggle: () -> Unit,
    pinned: Set<String> = emptySet(), menu: (Shelved) -> List<ContextMenuItem> = { emptyList() }) {
    // Las fijadas, arriba y quietas. Después, las listas abiertas o reproducidas hace poco; el resto, en su orden. Las
    // listas de una carpeta van dentro de ella, y la carpeta ocupa el sitio de la más reciente; las vacías, al final.
    val (top, rest) = remember(playlists, folders, recentLists, pinned) { railOrder(playlists, folders, recentLists, pinned) }
    val labelWidth = 180.dp
    // Solo se recompone al cruzar el umbral, no en cada fotograma del plegado.
    val wide by remember(width) { derivedStateOf { width() > labelWidth } }
    val contentWidth = rememberSettled(wide, target, labelWidth)
    // Fijar o usar una lista la desliza a su sitio. Al plegar o desplegar no: las filas ya se mueven con el panel.
    var settledWide by remember { mutableStateOf(wide) }
    LaunchedEffect(wide) { delay(450); settledWide = wide }
    val glide: androidx.compose.animation.core.FiniteAnimationSpec<IntOffset>? = if (settledWide == wide) spring(.76f, 700f) else null
    Column(Modifier.animatedWidth(width).fillMaxHeight().island().settledWidth(contentWidth)) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = if (wide) 12.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (wide) Arrangement.spacedBy(2.dp) else Arrangement.Center) {
            if (wide) {
                val titleSource = remember { MutableInteractionSource() }
                val titleHover by titleSource.collectIsHoveredAsState()
                Row(Modifier.weight(1f).clip(RowShape)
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
        val railPadding = if (wide) 14.dp else 8.dp
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(start = railPadding, end = railPadding, bottom = 12.dp + FloatingScrollEnd),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item(key = "entrada:tu-musica") {
                // Conserva el primer elemento de la lista y anima su altura al plegar.
                androidx.compose.animation.AnimatedVisibility(
                    visible = !wide,
                    enter = fadeIn(tween(90)) + androidx.compose.animation.expandVertically(spring(.82f, 900f), expandFrom = Alignment.Top),
                    exit = fadeOut(tween(70)) + androidx.compose.animation.shrinkVertically(spring(.82f, 900f), shrinkTowards = Alignment.Top),
                ) {
                    LibraryRow(false, MobileIcons.libraryMusic, "Tu música", "", activeSection == 0 && activeLocal == null, accent, null) { onSection(0) }
                }
            }
            item(key = "entrada:dj") {
                LibraryRow(wide, Icons.Rounded.GraphicEq, "DJ", if (djActive) "Pinchando" else "Modos y géneros", activeSection == 6, accent, null,
                    dj = true) { onSection(6) }
            }
            item(key = "entrada:me-gusta") {
                val likedPlayback = playback(LIKED_ID)
                SongContextMenu({ menu(Shelved(null, listOf(likedList), special = LIKED_ID)) }, color = ::listMenuColor) { LibraryRow(wide, Icons.Rounded.Favorite, "Me gusta", "Lista · ${songCount(likedList.songs.size)}", activeLocal == LIKED_ID, accent,
                    if (likedList.songs.isNotEmpty() || likedPlayback != CollectionPlayback.Start) ({ onPlay(likedList) }) else null,
                    mosaic = likedList, playback = likedPlayback) { onList(LIKED_ID) } }
            }
            val shelf: @Composable androidx.compose.foundation.lazy.LazyItemScope.(Shelved, Boolean) -> Unit = { entry, fixed ->
                SongContextMenu({ menu(entry) }, Modifier.animateItem(placementSpec = glide), color = ::listMenuColor) {
                val folder = entry.folder
                if (folder != null) {
                    val id = FOLDER_PREFIX + folder
                    val folderPlayback = playback(id)
                    LibraryRow(wide, MobileIcons.folder, folder, folderCount(entry.lists.size), activeLocal == id, accent,
                        if (entry.lists.any { it.songs.isNotEmpty() } || folderPlayback != CollectionPlayback.Start) ({ onPlayFolder(folder, entry.lists) }) else null,
                        folderLists = entry.lists, playback = folderPlayback, pinned = fixed) { onList(id) }
                } else {
                    val l = entry.lists.first()
                    val listPlayback = playback(l.id)
                    LibraryRow(wide, MobileIcons.libraryMusic, l.name, "Lista · ${songCount(l.songs.size)}", activeLocal == l.id, accent,
                        if (l.songs.isNotEmpty() || listPlayback != CollectionPlayback.Start) ({ onPlay(l) }) else null,
                        mosaic = l.takeIf { it.songs.isNotEmpty() }, playback = listPlayback, pinned = fixed) { onList(l.id) }
                }
                }
            }
            items(top, key = { it.key }, contentType = { if (it.folder != null) "folder" else "list" }) { shelf(it, true) }
            if (top.isNotEmpty() && rest.isNotEmpty()) item(key = "entrada:fin-de-fijadas", contentType = "divider") {
                Box(Modifier.animateItem(placementSpec = glide).fillMaxWidth().padding(horizontal = if (wide) 6.dp else 14.dp, vertical = 5.dp)
                    .height(1.dp).background(Color.White.copy(.08f)))
            }
            items(rest, key = { it.key }, contentType = { if (it.folder != null) "folder" else "list" }) { shelf(it, false) }
        }
    }
}

/** El ancho con el que se compone un panel que se pliega: el último desplegado mientras [wide], o el de la barra estrecha. */
@Composable
private fun rememberSettled(wide: Boolean, target: Dp, threshold: Dp): Dp {
    val last = remember { object { var value = target } }
    if (target > threshold) last.value = target
    return if (wide) last.value else RailNarrow
}

@Composable
internal fun NowPlayingPanel(width: () -> Dp, target: Dp, accent: Color, now: io.github.iaguito22.oto.playback.NowPlaying,
    context: String?, pulsing: Boolean, coverBeat: Boolean, beat: () -> Float,
    quality: String?, mixState: MixPrepUiState, remoteWhere: String?,
    onSource: (() -> Unit)?, onTrack: () -> Unit, onArtist: (String, String?) -> Unit,
    onToggle: () -> Unit, saved: Boolean, onSave: () -> Unit, djQueue: Boolean, coverMenu: () -> List<ContextMenuItem> = { emptyList() },
    queue: @Composable (LazyListState, @Composable () -> Unit) -> Unit) {
    val wide by remember(width) { derivedStateOf { width() > 180.dp } }
    val contentWidth = rememberSettled(wide, target, 180.dp)
    BoxWithConstraints(Modifier.animatedWidth(width).fillMaxHeight().island().settledWidth(contentWidth)) {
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
                // 14 + 36/2 = 32 dp: queda a la altura de «Tu biblioteca» y de la página central.
                Row(Modifier.fillMaxWidth().padding(top = 14.dp).height(36.dp).padding(start = 12.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // En espejo con «Tu biblioteca»: mismo botón, en el borde que da al centro.
                    TopButton(Icons.Rounded.LastPage, "Plegar Ahora suena", onClick = onToggle)
                    val from = context?.takeIf { it.isNotBlank() && now.id != null }
                    Box(Modifier.weight(1f)) {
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
                    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Las opciones de la canción salen con el clic derecho, aquí y en la carátula.
                        SongContextMenu(coverMenu, Modifier.weight(1f)) { Column(Modifier.fillMaxWidth()) {
                            Text(now.title, style = OtoType.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TrackArtists(now, Color.White.copy(.7f), onArtist)
                        } }
                        PanelIconButton(if (saved) Icons.Rounded.Check else Icons.Rounded.Add,
                            if (saved) "Guardada · cambiar dónde (Ctrl+B)" else "Guardar (Ctrl+B)", fill = accent.takeIf { saved }, onClick = onSave)
                    }
                    // Datos de reproducción: dónde suena, la mezcla en curso y la calidad del audio.
                    val showQuality = showDetails && quality != null
                    if (remoteWhere != null || mixState is MixPrepUiState.Mixing || showQuality) Row(Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (remoteWhere != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.Devices, null, Modifier.size(14.dp), tint = accent)
                            Text(remoteWhere, style = OtoType.rowSub.copy(fontSize = 12.sp), color = accent, maxLines = 1)
                        }
                        if (mixState is MixPrepUiState.Mixing) MixPrepPanelStatus(mixState, accent)
                        if (showQuality) Text(quality, style = OtoType.rowSub.copy(fontSize = 12.sp), color = Color.White.copy(.55f),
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
            enter = fadeIn(tween(100)) + slideInVertically(spring(.76f, 800f)) { it / 2 },
            exit = fadeOut(tween(80)) + slideOutVertically(tween(110)) { it / 2 }) {
            ScrollTopButton { scope.launch { listState.animateScrollToItem(0) } }
        }
    }
}

/** La sombra sigue el trazo para que se distinga también sobre carátulas claras. */
@Composable
internal fun ScrollTopButton(onClick: () -> Unit) {
    Box(contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.ArrowUpward, null, Modifier.size(20.dp).blur(1.4.dp).drawWithContent {
            val spread = 1.dp.toPx()
            translate(left = -spread) { this@drawWithContent.drawContent() }
            translate(left = spread) { this@drawWithContent.drawContent() }
            translate(top = -spread) { this@drawWithContent.drawContent() }
            translate(top = spread) { this@drawWithContent.drawContent() }
        }, tint = Color.Black)
        TopButton(Icons.Rounded.ArrowUpward, "Volver arriba", tint = Color.White, onClick = onClick)
    }
}

@Composable
internal fun SaveButton(saved: Boolean, accent: Color, onClick: () -> Unit) =
    DockButton(if (saved) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline,
        if (saved) "Guardada · cambiar dónde (Ctrl+B)" else "Guardar (Ctrl+B)", if (saved) accent else Color.White.copy(.7f), onClick = onClick)

@Composable
internal fun Pill(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.height(44.dp).clip(CircleShape).background(Color.Black.copy(.35f)).border(1.dp, Color.White.copy(.05f), CircleShape)
        // El mismo margen a los lados que arriba y abajo: el botón de 36 dp queda concéntrico con la pastilla de 44.
        .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

@Composable
internal fun TopButton(icon: ImageVector, label: String, enabled: Boolean = true, tint: Color? = null, onClick: () -> Unit) =
    DockButton(icon, label, tint ?: Color.White.copy(if (enabled) .78f else .32f), enabled = enabled, onClick = onClick)

@Composable
private fun LibraryRow(wide: Boolean, fallback: ImageVector, title: String, subtitle: String, active: Boolean, accent: Color,
    onPlay: (() -> Unit)?, dj: Boolean = false, mosaic: LocalPlaylist? = null, folderLists: List<LocalPlaylist>? = null,
    playback: CollectionPlayback = CollectionPlayback.Start, pinned: Boolean = false, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val keyboard = LocalKeyboardNav.current
    val bg = animateColorAsState(if (active) accent.copy(if (hovered) .19f else .135f) else if (focused && keyboard) accent.copy(.105f) else if (hovered) Color.White.copy(.055f) else Color.Transparent, tween(80))
    val label = Modifier.semantics {
        if (!wide) contentDescription = title
        if (onPlay != null) customActions = listOf(androidx.compose.ui.semantics.CustomAccessibilityAction(playback.label(title)) { onPlay(); true })
    }.then(if (onPlay == null) Modifier else Modifier.onPreviewKeyEvent { e ->
        // Con la fila enfocada, P o Mayús+Intro reproduce la lista.
        if (e.type == KeyEventType.KeyDown && (e.key == Key.P || e.key == Key.Enter && e.isShiftPressed)) { onPlay(); true } else false
    })
    Row(Modifier.fillMaxWidth().then(label).clip(RowShape).drawBehind { val c = bg.value; if (c.alpha > 0.001f) drawRect(c) }.hoverable(source)
        .pointerHoverIcon(PointerIcon.Hand).clickable(source, null, onClick = onClick).subtleHoverScale(source, 1.012f)
        // Plegada quedan 4 dp: con los 8 del riel, la carátula de 48 cabe entera y centrada en los 72.
        .padding(horizontal = if (wide) 6.dp else 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(48.dp).clip(rowArtShape(6.dp)).background(Color.White.copy(.07f)), contentAlignment = Alignment.Center) {
            if (dj) DjCover(accent, Modifier.fillMaxSize())
            else if (folderLists != null) FolderArt(folderLists, Modifier.fillMaxSize())
            else if (mosaic != null) PlaylistMosaic(mosaic, accent, Modifier.fillMaxSize(), radius = 0.dp, sizeHint = 48.dp)
            else Icon(fallback, null, Modifier.size(22.dp), tint = if (active) accent else Color.White.copy(.7f))
            val controlsVisible = hovered || focused && keyboard || playback == CollectionPlayback.Pause
            val play by animateFloatAsState(if (controlsVisible && onPlay != null) 1f else 0f, tween(90), label = "reproducirLista")
            if (onPlay != null && play > 0f) Box(Modifier.matchParentSize().graphicsLayer { alpha = play }.background(Color.Black.copy(.45f))
                .focusProperties { canFocus = false }
                .pointerHoverIcon(PointerIcon.Hand).clickable(null, null, enabled = controlsVisible, onClickLabel = playback.label(title), role = androidx.compose.ui.semantics.Role.Button, onClick = onPlay),
                contentAlignment = Alignment.Center) {
                CollectionPlayIcon(playback == CollectionPlayback.Pause, 28.dp, hovered = hovered || focused && keyboard)
            }
            if (!wide) ButtonTip(title, hovered, beside = true)
        }
        if (wide) Column(Modifier.weight(1f)) {
            Text(title, Modifier.steadyLine(OtoType.rowTitle), style = OtoType.rowTitle, color = if (active) accent else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, Modifier.steadyLine(OtoType.rowSub), style = OtoType.rowSub, color = Color.White.copy(.55f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (wide && pinned) Icon(Icons.Rounded.PushPin, "Fijada arriba", Modifier.size(13.dp).graphicsLayer { rotationZ = 35f }, tint = Color.White.copy(.38f))
    }
}
