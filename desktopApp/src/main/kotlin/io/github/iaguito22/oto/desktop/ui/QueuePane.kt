package io.github.iaguito22.oto.desktop.ui

import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjPickInfo
import io.github.iaguito22.oto.playback.DjSlotChange
import io.github.iaguito22.oto.desktop.trackLink
import io.github.iaguito22.oto.playback.QueueEntry
import io.github.iaguito22.oto.desktop.ui.MobileIcons
import io.github.iaguito22.oto.ui.rememberDjSlotChanges

private data class QueueRowItem(val key: String, val entry: io.github.iaguito22.oto.playback.QueueEntry)

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun QueuePane(
    queue: List<QueueEntry>,
    currentMediaId: String?,
    shuffle: Boolean,
    loop: Boolean,
    palette: ArtworkPalette,
    onToggleShuffle: () -> Unit,
    onToggleLoop: () -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onRemove: (index: Int) -> Unit,
    onClearQueue: () -> Unit = {},
    onSkipTo: (Int) -> Unit,
    onClose: (() -> Unit)? = null,
    currentIndex: Int? = null,
    loopMode: io.github.iaguito22.oto.LoopMode = if (loop) io.github.iaguito22.oto.LoopMode.All else io.github.iaguito22.oto.LoopMode.Off,
    wholeTracks: Boolean = false,
    onWholeTracks: ((Boolean) -> Unit)? = null,
    djActive: Boolean = false,
    djMode: DjMode = DjMode.Club,
    djTanda: String? = null,
    djFullOnce: Boolean = false,
    djNextUp: List<DjPickInfo> = emptyList(),
    onPlayDjFullOnce: (() -> Unit)? = null,
    onVetoDjNextUp: ((String) -> Unit)? = null,
    nextMix: io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection.NextMix? = null,
    onToggleAdhd: (() -> Unit)? = null,
    onSelectDjMode: ((DjMode) -> Unit)? = null,
    refined: Boolean = false,
    bottomInset: Dp = 0.dp,
    onSkipDjTanda: (() -> Unit)? = null,
    onArtist: ((String, String?) -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    panelHeader: (@Composable () -> Unit)? = null,
    /** Opciones comunes de una canción para el clic derecho (guardar, descargar, artista, enlace); null: sin menú. */
    songMenu: ((Heard) -> List<androidx.compose.foundation.ContextMenuItem>)? = null,
) {
    val currentSongMenu by rememberUpdatedState(songMenu)
    val nextUpIds = remember(djActive, djNextUp) {
        if (djActive) djNextUp.mapTo(HashSet()) { it.track.id } else emptySet()
    }
    val djSlotIds = remember(djActive, djNextUp) { if (djActive) djNextUp.map { it.track.id } else emptyList() }
    val djSlotChanges = rememberDjSlotChanges(djSlotIds) { currentMediaId }
    val curIdx = currentIndex ?: queue.firstOrNull { it.id == currentMediaId }?.index
    val compactDj = refined && djActive
    val keyedQueue = remember(queue) {
        val occurrences = mutableMapOf<String, Int>()
        queue.map { entry ->
            val occurrence = occurrences.getOrDefault(entry.id, 0)
            occurrences[entry.id] = occurrence + 1
            QueueRowItem("queue:${entry.id}#$occurrence", entry)
        }
    }
    val visibleQueue = remember(keyedQueue, curIdx, currentMediaId, nextUpIds, compactDj) {
        keyedQueue.filter { (_, entry) ->
            val pastOrCurrent = entry.index <= (curIdx ?: -1)
            // En el panel solo queda lo que viene: la actual ya está arriba con su carátula.
            if (pastOrCurrent) !refined else entry.id !in nextUpIds || entry.id == currentMediaId
        }
    }
    val commitMove by rememberUpdatedState(onMove)
    val currentRows by rememberUpdatedState(visibleQueue)
    // Solo se reordena lo que queda por sonar: la actual y las ya sonadas no se mueven.
    val upcomingFrom = (curIdx ?: -1) + 1
    val currentUpcoming by rememberUpdatedState(upcomingFrom)
    val reorderState = rememberReorderableLazyListState(
        listState,
        scrollThresholdPadding = PaddingValues(bottom = bottomInset),
    ) { from, to ->
        val rows = currentRows
        val fromIdx = rows.firstOrNull { it.key == from.key }?.entry?.index ?: return@rememberReorderableLazyListState
        val toIdx = rows.firstOrNull { it.key == to.key }?.entry?.index ?: return@rememberReorderableLazyListState
        if (fromIdx < currentUpcoming || toIdx < currentUpcoming) return@rememberReorderableLazyListState
        commitMove(fromIdx, toIdx)
    }
    // Una ventana: la siguiente va en su tarjeta y el resto, bajo «Después». El DJ ya tiene sus propios puestos.
    val nextCard = refined && panelHeader != null && !djActive
    val laterCount = (visibleQueue.size - 1).coerceAtLeast(0)
    // «Oír esta entera» está en la cola (no en el panel DJ) y a la vista en ambos modos, junto a «DJ rápido».
    val canPlayFull = djActive && djMode == DjMode.Adhd && onPlayDjFullOnce != null
    @Composable fun MixControl() {
        if (!djActive && onWholeTracks != null) {
            if (refined) ChoiceSelector(listOf("Mezclas", "Enteras"), if (wholeTracks) 1 else 0, 66.dp, palette.primary) { choice ->
                if ((choice == 1) != wholeTracks) onWholeTracks(choice == 1)
            } else MenuTabPill(if (wholeTracks) "Temas completos" else "Mezclas", wholeTracks, palette.primary) {
                onWholeTracks(!wholeTracks)
            }
        }
    }
    @Composable fun QueueOptions() {
        if (!refined || queue.size <= 1) return
        var options by remember { mutableStateOf(false) }
        Box(contentAlignment = Alignment.Center) {
            PanelIconButton(MobileIcons.moreHoriz, "Opciones de la cola", 32.dp) { options = true }
            DropdownMenu(options, { options = false }, shape = RoundedCornerShape(16.dp)) {
                DropdownMenuItem(text = { Text("Vaciar cola") },
                    onClick = { options = false; onClearQueue() })
            }
        }
    }
    val header: @Composable () -> Unit = {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row((if (refined) Modifier.fillMaxWidth() else Modifier).widthIn(min = 128.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (refined) 8.dp else 0.dp)) {
                Column(if (refined) Modifier.weight(1f) else Modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = when {
                                djActive -> "Cola del DJ"
                                nextCard && visibleQueue.isNotEmpty() -> "Después"
                                else -> "A continuación"
                            },
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = if (refined) OtoType.rowTitle else OtoType.section,
                            color = Color.White,
                        )
                        if (djActive && !compactDj) {
                            Text(
                                text = "EN VIVO",
                                style = OtoType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.primary,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.primary.copy(alpha = 0.16f))
                                    .border(1.dp, palette.primary.copy(alpha = 0.38f), CircleShape)
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = when {
                            djActive && djNextUp.isNotEmpty() -> {
                                val tandaPart = djMoodPillLabel(djTanda).takeIf { it != "Otro ambiente" }?.let { "$it · " }.orEmpty()
                                "$tandaPart${djNextUp.size} siguientes"
                            }
                            djActive -> {
                                djMoodPillLabel(djTanda).takeIf { it != "Otro ambiente" } ?: "Sesión inteligente"
                            }
                            nextCard && visibleQueue.size == 1 -> "Nada más en la cola"
                            nextCard && visibleQueue.isNotEmpty() -> songCount(laterCount)
                            refined -> songCount(visibleQueue.size)
                            queue.isEmpty() -> "Nada en cola"
                            else -> "${queue.size} canciones en total"
                        },
                        style = OtoType.rowSub.copy(fontSize = if (refined) 11.sp else OtoType.rowSub.fontSize),
                        color = if (djActive) palette.primary.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.62f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (refined) MixControl()
                QueueOptions()
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                if (!refined) MixControl()
                if (djActive && onSkipDjTanda != null) {
                    MenuTabPill("Otro ambiente", false, palette.primary, onClick = onSkipDjTanda)
                }
                if (djActive && (onToggleAdhd != null || onSelectDjMode != null)) {
                    MenuTabPill(
                        label = "DJ rápido",
                        selected = djMode == DjMode.Adhd,
                        accent = palette.primary,
                        onClick = {
                            if (onSelectDjMode != null) {
                                onSelectDjMode(if (djMode == DjMode.Adhd) DjMode.Club else DjMode.Adhd)
                            } else {
                                onToggleAdhd?.invoke()
                            }
                        },
                    )
                }
                if (canPlayFull && onPlayDjFullOnce != null) {
                    MenuTabPill(
                        label = if (djFullOnce) "Esta suena entera" else "Oír esta entera",
                        selected = djFullOnce,
                        accent = palette.primary,
                        onClick = { if (!djFullOnce) onPlayDjFullOnce() },
                    )
                }
                if (queue.size > 1 && !refined) {
                    MenuTabPill(
                        label = "Vaciar",
                        selected = false,
                        accent = Danger,
                        onClick = onClearQueue,
                    )
                }
                if (!refined) SheetCircleIconButton(
                    icon = MobileIcons.shuffle,
                    tooltip = if (shuffle) "Aleatorio activo" else "Activar aleatorio",
                    active = shuffle,
                    accent = palette.primary,
                    onClick = onToggleShuffle,
                )
                if (!refined) SheetCircleIconButton(
                    icon = if (loopMode == io.github.iaguito22.oto.LoopMode.One) MobileIcons.repeatOne else MobileIcons.repeat,
                    tooltip = when (loopMode) {
                        io.github.iaguito22.oto.LoopMode.Off -> "Repetir lista"
                        io.github.iaguito22.oto.LoopMode.All -> "Repitiendo la lista · repetir esta canción"
                        io.github.iaguito22.oto.LoopMode.One -> "Repitiendo esta canción · quitar bucle"
                    },
                    active = loopMode != io.github.iaguito22.oto.LoopMode.Off,
                    accent = palette.primary,
                    onClick = onToggleLoop,
                )
                if (onClose != null) {
                    SheetCircleIconButton(
                        icon = MobileIcons.close,
                        tooltip = "Cerrar (Esc)",
                        active = false,
                        accent = palette.primary,
                        onClick = onClose,
                    )
                }
            }
        }
    }
    // El relleno propio de la fila (8 dp) sale hacia fuera: la portada queda alineada con el título.
    val queueRowPadding = if (panelHeader != null) Modifier.padding(horizontal = 10.dp) else Modifier
    // Todas las filas salen de la misma lista (null: la cabecera «Después»): si la siguiente fuera aparte, al arrastrar
    // una canción hasta ella o desde ella se volvería a crear y el arrastre se cortaría.
    val queueRows: List<QueueRowItem?> = remember(visibleQueue, nextCard) {
        if (nextCard && visibleQueue.isNotEmpty()) listOf(visibleQueue.first(), null) + visibleQueue.drop(1) else visibleQueue
    }
    @Composable fun LazyItemScope.QueueSong(row: QueueRowItem, asNext: Boolean) {
        val entry = row.entry
        val origIdx = entry.index
        val movable = visibleQueue.size >= 2 && origIdx >= upcomingFrom
        ReorderableItem(reorderState, row.key, enabled = movable) { dragging ->
            val isCurrent = if (currentIndex != null) origIdx == currentIndex else entry.id == currentMediaId
            val mix = nextMix?.takeIf { curIdx != null && origIdx == curIdx + 1 && it.nextId == entry.id }
            val song: @Composable () -> Unit = {
                // Clic derecho: lo propio de la cola (saltar, subir, quitar) y lo común de la canción.
                SongContextMenu({
                    val common = currentSongMenu ?: return@SongContextMenu emptyList()
                    queueSongMenu(
                        isCurrent = isCurrent,
                        canPlayNext = origIdx > upcomingFrom,
                        onPlayNow = { onSkipTo(origIdx) },
                        onPlayNext = { onMove(origIdx, upcomingFrom) },
                        onRemove = { onRemove(origIdx) },
                        onVeto = null,
                        common = common(Heard(entry.id, entry.title, entry.artist, entry.artwork, entry.artistId)),
                    )
                }) {
                    QueueRowDesktop(
                        refined = refined,
                        movable = movable,
                        index = origIdx + 1,
                        title = entry.title,
                        subtitle = entry.artist,
                        onArtist = onArtist?.let { open -> { open(entry.artist, entry.artistId) } },
                        artwork = entry.artwork,
                        isCurrent = isCurrent,
                        accent = palette.primary,
                        isDragging = dragging,
                        onClick = { onSkipTo(origIdx) },
                        onRemove = { onRemove(origIdx) },
                    )
                }
            }
            // Se mueve pulsando la fila y arrastrando (ratón o trackpad), sin esperar ni botones.
            val handle = if (movable) Modifier.draggableHandle() else Modifier
            Column((if (asNext) Modifier.padding(horizontal = 14.dp) else queueRowPadding).then(handle)) {
                NextUpCard(palette.primary, active = asNext, expanded = !reorderState.isAnyItemDragging, mix = mix, song = song)
                if (!asNext && mix != null && mix.ready) {
                    MixBadgeDesktop(mix, palette.primary, Modifier.padding(start = 52.dp, top = 2.dp, bottom = 4.dp))
                }
            }
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(if (compactDj) 8.dp else 14.dp)) {
        if (panelHeader == null) header()
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(top = if (refined) 0.dp else 16.dp, bottom = 12.dp + bottomInset),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (panelHeader != null) {
                item(key = "now_playing") { panelHeader() }
                if (!nextCard || visibleQueue.isEmpty()) item(key = "queue_header") {
                    Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, bottom = 8.dp)) { header() }
                }
            }
            val rowPadding = if (panelHeader != null) Modifier.padding(start = 18.dp, end = 14.dp) else Modifier
            if (visibleQueue.isEmpty() && (!djActive || djNextUp.isEmpty())) item(key = "empty_queue") {
                val emptySpace = if (panelHeader == null) Modifier.fillParentMaxHeight() else Modifier.height(180.dp)
                Box(emptySpace.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = MobileIcons.queueMusic,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.30f),
                            modifier = Modifier.size(38.dp),
                        )
                        Text(
                            text = if (refined) "Sin siguientes" else "La cola está vacía",
                            style = OtoType.rowTitle,
                            color = Color.White.copy(alpha = 0.82f),
                        )
                        Text(
                            text = if (refined) "Añade canciones para seguir escuchando." else "Pon algo a sonar y aquí verás lo que viene después.",
                            style = OtoType.rowSub,
                            color = Color.White.copy(alpha = 0.62f),
                        )
                    }
                }
            }
            items(queueRows, key = { it?.key ?: "queue_header" }) { row ->
                if (row == null) Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 4.dp)) { header() }
                else QueueSong(row, asNext = nextCard && row.key == visibleQueue.firstOrNull()?.key)
            }
            if (djActive && djNextUp.isNotEmpty()) {
                if (!compactDj) item(key = "dj_nextup_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth().then(rowPadding).padding(top = 14.dp, bottom = 6.dp, start = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(MobileIcons.graphicEq, null, tint = palette.primary, modifier = Modifier.size(15.dp))
                        Text(
                            text = "SIGUIENTES DEL DJ",
                            style = OtoType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                            color = Color.White.copy(alpha = 0.72f),
                        )
                        Box(
                            Modifier
                                .weight(1f)
                                .height(1.dp)
                                .background(Color.White.copy(alpha = 0.12f)),
                        )
                        djMoodPillLabel(djTanda).takeIf { it != "Otro ambiente" }?.let { tandaLabel ->
                            Text(
                                text = tandaLabel,
                                style = OtoType.label.copy(fontSize = 11.sp),
                                color = palette.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .widthIn(max = 220.dp)
                                    .clip(CircleShape)
                                    .background(palette.primary.copy(alpha = 0.14f))
                                    .border(1.dp, palette.primary.copy(alpha = 0.32f), CircleShape)
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
                djNextUp.forEachIndexed { i, info ->
                    if (i == 1) item(key = "dj_later") { DjLaterCaptionDesktop(rowPadding.animateItem()) }
                    // Clave del puesto (01, 02…), no de la canción: al avanzar o sustituirse, el puesto se queda y su
                    // portada y texto cambian con dirección.
                    item(key = "dj_slot:$i") {
                        val skipIdx = queue.withIndex().firstOrNull { (qIdx, e) ->
                            qIdx > (curIdx ?: -1) && e.id == info.track.id
                        }?.index
                        val mix = nextMix?.takeIf { i == 0 && it.ready && it.nextId == info.track.id }
                        // Clic derecho en un puesto del DJ: reproducirlo ya (si está en cola), cambiarlo por otro y lo común.
                        SongContextMenu({
                            val common = currentSongMenu ?: return@SongContextMenu emptyList()
                            val t = info.track
                            queueSongMenu(
                                isCurrent = t.id == currentMediaId,
                                canPlayNext = false,
                                onPlayNow = skipIdx?.let { { onSkipTo(it) } },
                                onPlayNext = {},
                                onRemove = null,
                                onVeto = onVetoDjNextUp?.takeIf { t.id != currentMediaId }?.let { veto -> { veto(t.id) } },
                                common = common(Heard(t.id, t.title, t.artists.joinToString(", "), t.artwork, t.artistId)),
                            )
                        }, rowPadding.animateItem()) {
                            DjSlotRowDesktop(
                                position = i,
                                info = info,
                                change = djSlotChanges.getOrElse(i) { DjSlotChange.Same },
                                compact = compactDj,
                                accent = palette.primary,
                                onClick = skipIdx?.let { { onSkipTo(it) } },
                                onArtist = onArtist?.let { open -> { open(info.track.artist, info.track.artistId) } },
                                onVeto = onVetoDjNextUp?.let { veto -> { veto(info.track.id) } },
                                badge = mix?.let { { MixBadgeDesktop(it, palette.primary) } },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Cómo entra la siguiente: mientras se prepara muestra estado «pensando» con frase viva, porcentaje y barra
 * suave (coste cero cuando la ventana está oculta o lista); lista, su estilo y «lista».
 */
@Composable
private fun MixBadgeDesktop(
    mix: io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection.NextMix,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    MixPrepQueueBadge(mix = mix, accent = accent, modifier = modifier)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun QueueRowDesktop(
    refined: Boolean = false,
    movable: Boolean = false,
    index: Int,
    title: String,
    subtitle: String,
    artwork: String? = null,
    isCurrent: Boolean,
    accent: Color,
    isDragging: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    onArtist: (() -> Unit)? = null,
) {
    val thumbSize = if (refined) 44.dp else 36.dp
    val thumbPixels = artworkSize(with(LocalDensity.current) { thumbSize.roundToPx() })
    var thumbBmp by remember(artwork, thumbPixels) { mutableStateOf(ArtworkLoader.cached(artwork, thumbPixels)) }
    val interaction = remember { MutableInteractionSource() }
    val isHovered by interaction.collectIsHoveredAsState()
    var focused by remember { mutableStateOf(false) }
    val hoverAmount by animateFloatAsState(if(isHovered || focused)1f else 0f,tween(160),label="queueHover")
    val dragAmount by animateFloatAsState(if(isDragging)1f else 0f,tween(140),label="queueLift")

    LaunchedEffect(artwork, thumbPixels) {
        if (thumbBmp == null && !artwork.isNullOrBlank()) {
            thumbBmp = ArtworkLoader.load(artwork, thumbPixels).first
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val compactRow = maxWidth < 280.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 10f else 0f)
            .graphicsLayer {
                shadowElevation = 12f * dragAmount
                scaleX = 1f + .015f * dragAmount
                scaleY = 1f + .015f * dragAmount
            }
            .clip(RoundedCornerShape(if(refined)16.dp else 12.dp))
            .background(if (isDragging) Color(0xFF29292D) else Color.Transparent)
            .background(
                if (isCurrent) Brush.horizontalGradient(
                    listOf(accent.copy(alpha = if(refined).15f else .32f), accent.copy(alpha = if(refined).05f else .14f)),
                )
                else Brush.horizontalGradient(
                    listOf(Color.White.copy(alpha = (if(refined)0f else .03f) + .07f*hoverAmount), Color.White.copy(alpha = (if(refined)0f else .03f) + .03f*hoverAmount)),
                ),
            )
            .border(
                1.dp,
                if (isCurrent) accent.copy(alpha = if(refined).20f else .50f)
                else Color.White.copy(alpha = .20f*hoverAmount),
                RoundedCornerShape(if(refined)16.dp else 12.dp),
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .onFocusChanged { focused = it.hasFocus }
            .pointerHoverIcon(PointerIcon.Hand).clickable(interaction, null, onClick = onClick)
            .padding(horizontal = if(refined)8.dp else 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!refined && !compactRow && isCurrent) {
            Icon(
                imageVector = MobileIcons.graphicEq,
                contentDescription = "Sonando",
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
        } else if (!refined && !compactRow) {
            Text(
                text = "$index",
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = Color.White.copy(alpha = 0.36f),
                modifier = Modifier.width(22.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(thumbSize)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.07f)),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbBmp != null) {
                Image(
                    bitmap = thumbBmp!!,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = MobileIcons.libraryMusic,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.40f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                color = if (isCurrent) accent else Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    modifier = Modifier.trackLink(onArtist),
                    fontSize = 12.sp,
                    color = Color.White.copy(alpha = 0.62f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // En el panel los controles salen al pasar el ratón o con el foco, y solo entonces ocupan sitio.
        if (!refined || hoverAmount > .01f) Row(
            Modifier.graphicsLayer { alpha = if (refined) hoverAmount * (1f - dragAmount) else 1f },
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            // Toda la fila se arrastra; el asa lo enseña y, si solo se pulsa, no salta a la canción.
            if (refined && movable) Box(
                Modifier.size(28.dp).pointerHoverIcon(PointerIcon(java.awt.Cursor(java.awt.Cursor.MOVE_CURSOR)))
                    .pointerInput(Unit) { detectTapGestures { } },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.DragIndicator, "Arrastra para mover", tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
            }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = if (refined) .10f else 0f))
                    .trackLink(onRemove, "Quitar"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(MobileIcons.close, "Quitar", tint = Color.White.copy(alpha = 0.5f), modifier = Modifier.size(16.dp))
            }
        }
    }
    }
}
