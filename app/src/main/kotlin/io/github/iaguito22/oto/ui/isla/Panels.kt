package io.github.iaguito22.oto.ui.isla

import androidx.compose.animation.AnimatedContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.ripple
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.playback.DjSlotChange
import io.github.iaguito22.oto.playback.NextMix
import io.github.iaguito22.oto.playback.QueueEntry
import io.github.iaguito22.oto.playback.nearest
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Radius
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.playback.PlayerConnection
import io.github.iaguito22.oto.ui.menu.Art
import io.github.iaguito22.oto.ui.menu.Empty
import io.github.iaguito22.oto.ui.menu.Notice
import io.github.iaguito22.oto.ui.menu.NoticePill
import io.github.iaguito22.oto.ui.menu.UNDO_MS
import io.github.iaguito22.oto.ui.menu.djGenreLabel
import io.github.iaguito22.oto.ui.menu.LoopButton
import io.github.iaguito22.oto.ui.menu.ShuffleButton
import io.github.iaguito22.oto.ui.menu.SongRow
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Space
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import kotlin.math.abs

@Composable
private fun Grab() {
    Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(Oto.colors.textFaint))
    }
}

@Composable
private fun Header(title: String, sub: String?) {
    Column(Modifier.padding(start = Space.lg + 4.dp, end = Space.lg, top = Space.md, bottom = Space.sm)) {
        Text(title, style = OtoType.title, color = Oto.colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (sub != null) Text(sub, style = OtoType.rowSub, color = Oto.colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Divider(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), style = OtoType.label, color = Oto.colors.textMuted,
        modifier = modifier.padding(start = Space.md, top = Space.lg, bottom = Space.xs),
    )
}

/** Mantener la gota: lo que viene después. Tocar una salta a ella; mantenerla la mueve y deslizarla la quita. */
@Composable
fun QueueSheet(connection: PlayerConnection, sheet: SheetState, open: Boolean = true, onClose: () -> Unit) {
    val all by connection.queue.collectAsStateWithLifecycle()
    // Con el ordenador al mando, lo quitado se esconde ya y se le manda al irse el aviso: así deshacer no depende de él.
    var hidden by remember { mutableStateOf(emptyList<QueueEntry>()) }
    val queue = remember(all, hidden) { hidden.fold(all) { q, h -> q.nearest(h)?.let { q - it } ?: q } }
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    // Mientras se arrastra, una copia que se reordena al momento; al soltar se manda al reproductor y, cuando este
    // devuelve la cola nueva, se vuelve a la suya.
    var local by remember { mutableStateOf<List<QueueEntry>?>(null) }
    var dragged by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(queue) { if (dragged == null) local = null }
    DisposableEffect(sheet) { onDispose { sheet.reordering = false } }
    val shown = local ?: queue

    var notice by remember { mutableStateOf<Notice?>(null) }
    // Cuántas veces ha vuelto cada una: su fila se hace nueva, porque la de antes se quedó deslizada fuera.
    val revived = remember { mutableStateMapOf<String, Int>() }
    val pending by rememberUpdatedState(notice)
    val remove = { e: QueueEntry ->
        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        notice?.commit?.invoke()
        val back = { revived[e.id] = (revived[e.id] ?: 0) + 1 }
        if (connection.mirrored) {
            hidden = hidden + e
            notice = Notice("Quitada de la cola", undo = { back(); hidden = hidden - e }, commit = { connection.removeRemote(e) })
        } else {
            val removed = connection.removeWithUndo(e.index)
            notice = removed?.let { Notice("Quitada de la cola", undo = { back(); connection.undoRemove(it) }) }
        }
    }
    LaunchedEffect(notice) {
        val n = notice ?: return@LaunchedEffect
        kotlinx.coroutines.delay(UNDO_MS)
        if (notice === n) { notice = null; n.commit?.invoke() }
    }
    DisposableEffect(Unit) { onDispose { pending?.commit?.invoke() } }
    // Mandada al ordenador, sigue escondida hasta que llega su cola sin ella (o no llega: entonces se vuelve a ver).
    LaunchedEffect(hidden, notice) {
        if (hidden.isEmpty() || notice != null) return@LaunchedEffect
        kotlinx.coroutines.delay(3_000)
        hidden = emptyList()
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        Grab()
        val source by connection.source.collectAsStateWithLifecycle()
        val nextUp by connection.djNextUp.collectAsStateWithLifecycle()
        val djTanda by connection.djTanda.collectAsStateWithLifecycle()
        val isDj = source?.kind == "DJ" && !connection.mirrored
        val nextUpById = remember(nextUp) { nextUp.associateBy { it.track.id } }
        // Los puestos del DJ (01, 02…) en el orden en que se ven; lo que cambia entre dos estados se anima por puesto.
        val djSlotIds = remember(isDj, shown, nextUp, nextUpById) {
            when {
                !isDj -> emptyList()
                shown.isEmpty() -> nextUp.map { it.track.id }
                else -> shown.mapNotNull { e -> e.id.takeIf { it in nextUpById } }
            }
        }
        val djSlotChanges = rememberDjSlotChanges(djSlotIds) { connection.state.value.id }
        // La mezcla que se prepara es la de la siguiente: si es del DJ, su estado va en su puesto (01) y no arriba.
        val djSlotCarriesMix = isDj && queue.firstOrNull()?.id?.let { it in nextUpById } == true
        val countLabel = if (queue.isEmpty()) null else if (queue.size == 1) "1 canción" else "${queue.size} canciones"
        val djGenre = djGenreLabel(djTanda)
        val headerSub = if (isDj) listOfNotNull(djGenre, countLabel).joinToString(" · ").ifEmpty { "Sesión inteligente" } else countLabel
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Header(if (isDj) "Cola del DJ" else "A continuación", headerSub)
            }
            // Una lista se puede barajar o volver a su orden, y poner en bucle. La radio va a su aire, pero la canción
            // que suena se puede repetir.
            val radio = source?.kind == "Radio"
            if (isDj) {
                DjSkipMoodPill(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        connection.skipDjTanda()
                    },
                    modifier = Modifier.padding(end = Space.lg, top = Space.sm),
                )
            } else if (source != null) {
                Row(Modifier.padding(end = Space.lg, top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    LoopButton(radio)
                    if (!radio) ShuffleButton()
                }
            }
        }
        Row(Modifier.padding(start = Space.lg, end = Space.lg, bottom = Space.sm).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            OutputChip(Modifier.weight(1f, fill = false), active = open)
            val localWhole by connection.localWholeTracks.collectAsStateWithLifecycle()
            val remoteWhole by connection.remoteWholeTracks.collectAsStateWithLifecycle()
            val whole = if (connection.mirrored) remoteWhole else localWhole
            if ((source != null || queue.isNotEmpty()) && source?.kind != "DJ" && whole != null) {
                // Las dos opciones a la vista: se ve cuál está puesta y qué hace la otra.
                Row(Modifier.clip(CircleShape).background(Oto.colors.field), verticalAlignment = Alignment.CenterVertically) {
                    for ((choice, label) in listOf(false to "Mezclas", true to "Enteras")) {
                        QueueChip(label, whole == choice, {
                            if (whole != choice) {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                connection.setWholeTracks(choice)
                            }
                        }, plain = true)
                    }
                }
            } else if (isDj && !connection.mirrored && !djSlotCarriesMix) {
                MixTransitionBadgeSlot(connection, active = open, modifier = Modifier.widthIn(max = 164.dp))
            }
        }
        if (isDj) DjQueueControls(connection)
        // El indicador pertenece a la transición, nunca a la altura de la primera fila arrastrable.
        if (!isDj && !connection.mirrored) {
            MixTransitionBadgeSlot(connection, active = open, modifier = Modifier.padding(start = Space.lg, bottom = Space.xs))
        }
        if (queue.isEmpty()) {
            if (isDj && nextUp.isNotEmpty()) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item(key = NEXT_UP_DIVIDER) { DjSectionDivider(Modifier.animateItem()) }
                    nextUp.forEachIndexed { idx, pick ->
                        if (idx == 1) item(key = LATER_CAPTION) { DjLaterCaption(Modifier.animateItem()) }
                        // Clave del puesto, no de la canción: al cambiar la canción, el puesto se queda y anima.
                        item(key = djSlotKey(idx)) {
                            val swap = {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                connection.vetoDjNextUp(pick.track.id)
                            }
                            Removable(onRemove = swap, resetKey = pick.track.id) {
                                DjSlotRow(
                                    position = idx,
                                    pick = pick,
                                    title = pick.track.title,
                                    artist = pick.track.artist,
                                    artwork = pick.track.artwork,
                                    change = djSlotChanges.getOrElse(idx) { DjSlotChange.Same },
                                    onClick = {},
                                    onSwap = swap,
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                }
            } else if (isDj) {
                DjQueueEmptyState()
            } else {
                Empty(R.drawable.ic_queue_music, "No hay nada detrás", "Pon una canción y la radio irá llenando esto sola.")
            }
        } else {
            // Dónde empieza lo que no es de la lista: las parecidas del final o, en bucle, la vuelta al principio.
            val firstAuto = shown.indexOfFirst { it.auto }
            val firstNextUp = if (isDj) shown.indexOfFirst { it.id in nextUpById } else -1
            // Dónde empieza, en bucle, la vuelta al principio (de la cola del reproductor: mientras se arrastra, sus
            // índices ya no van en orden). Al arrastrar, el aviso hace de frontera: cruzarlo pasa la canción a la
            // otra vuelta y el aviso se corre un sitio, en vez de que la cruce otra.
            val wrap = (1 until queue.size).firstOrNull { queue[it].index < queue[it - 1].index } ?: -1
            var localWrap by remember { mutableStateOf<Int?>(null) }
            LaunchedEffect(queue) { if (dragged == null) localWrap = null }
            val border = localWrap ?: wrap
            val keys = remember(shown) { keysOf(shown) }
            val reorder = rememberReorderableLazyListState(listState, scrollThreshold = 48.dp) { fromItem, toItem ->
                // El auto-scroll puede entregar un último movimiento después de soltar.
                if (dragged != fromItem.key) return@rememberReorderableLazyListState
                val list = local ?: return@rememberReorderableLazyListState
                // Por la clave y no por el índice del LazyColumn, que cuenta también los avisos.
                val listKeys = if (list === shown) keys else keysOf(list)
                val from = listKeys.indexOf(fromItem.key)
                val to = listKeys.indexOf(toItem.key)
                if (from < 0 || to < 0) return@rememberReorderableLazyListState
                val w = localWrap ?: wrap
                val at = when {
                    w < 1 -> to
                    from < w && to >= w -> { localWrap = w - 1; w - 1 } // baja a la vuelta siguiente
                    from >= w && to < w -> { localWrap = w + 1; w } // sube a esta vuelta
                    else -> to
                }
                if (at != from) {
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    local = list.toMutableList().apply { add(at, removeAt(from)) }
                }
            }
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg)) {
                var slot = 0
                shown.forEachIndexed { i, e ->
                    // Los avisos van en su propia fila, fuera de las canciones: pegados a una, al subir otra a su
                    // sitio el aviso saltaba de una a otra, cambiaban de alto a mitad del arrastre y se intercambiaban
                    // sin parar hasta llegar arriba del todo.
                    if (i == firstNextUp) item(key = NEXT_UP_DIVIDER) { DjSectionDivider(Modifier.animateItem()) }
                    if (i == firstAuto) item(key = AUTO_DIVIDER) { Divider("Al acabar la lista, parecidas", Modifier.animateItem()) }
                    if (i == border) item(key = WRAP_DIVIDER) { Divider("Y vuelve a empezar", Modifier.animateItem()) }
                    val key = keys[i]
                    val pick = if (isDj) nextUpById[e.id] else null
                    val position = if (pick != null) slot++ else -1
                    if (position == 1) item(key = LATER_CAPTION) { DjLaterCaption(Modifier.animateItem()) }
                    // Los puestos del DJ van por su número: al sustituirse o avanzar, la fila se queda y su contenido anima.
                    item(key = if (pick != null) djSlotKey(position) else key) {
                        if (pick != null) {
                            val swap = {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                connection.vetoDjNextUp(e.id)
                            }
                            Removable(onRemove = swap, resetKey = e.id) {
                                DjSlotRow(
                                    position = position,
                                    pick = pick,
                                    title = e.title,
                                    artist = e.artist,
                                    artwork = e.artwork,
                                    change = djSlotChanges.getOrElse(position) { DjSlotChange.Same },
                                    onClick = { connection.skipTo(e.index); onClose() },
                                    onSwap = swap,
                                    modifier = Modifier.animateItem().padding(vertical = 3.dp),
                                    badge = if (i == 0 && djSlotCarriesMix) {
                                        { MixTransitionBadgeSlot(connection, active = open) }
                                    } else null,
                                )
                            }
                        } else {
                            ReorderableItem(reorder, key, animateItemModifier = Modifier.animateItem(placementSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium))) { dragging ->
                                Column(
                                    Modifier.graphicsLayer {
                                        if (dragging) {
                                            scaleX = 1.03f; scaleY = 1.03f
                                            shadowElevation = 12.dp.toPx()
                                            shape = RoundedCornerShape(Radius.lg)
                                            clip = true
                                        }
                                    },
                                ) {
                                    key(revived[e.id] ?: 0) { Removable(onRemove = { remove(e) }) {
                                        SongRow(
                                            e.title, e.artist, e.artwork, current = false, onClick = { connection.skipTo(e.index); onClose() },
                                            modifier = Modifier
                                                .background(if (dragging) Oto.colors.field else Color.Transparent, RoundedCornerShape(Radius.lg))
                                                .longPressDraggableHandle(
                                                    onDragStarted = {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        sheet.reordering = true
                                                        dragged = key
                                                        local = local ?: queue
                                                    },
                                                    onDragStopped = {
                                                        // La canción pasa, en el reproductor, al sitio de la que ocupaba ese hueco al empezar.
                                                        val now = local
                                                        val w = (localWrap ?: wrap).let { if (it < 0) Int.MAX_VALUE else it }
                                                        sheet.reordering = false
                                                        dragged = null
                                                        val from = keysOf(queue).indexOf(key)
                                                        val to = now?.let { keysOf(it).indexOf(key) } ?: -1
                                                        if (now != null && from >= 0 && to >= 0 && (from != to || localWrap != null && localWrap != wrap)) {
                                                            // Se coloca junto a sus vecinas de la misma vuelta: detrás de la de
                                                            // arriba (o de la que suena) en esta; delante de la de abajo en la siguiente.
                                                            // Al llegar al principio, anclar el hueco, no la canción desplazada.
                                                            if (to == 0) listState.requestScrollToItem(0)
                                                            val real = queue[from].index
                                                            when {
                                                                to < w -> connection.place(real, after = now.getOrNull(to - 1)?.index)
                                                                to + 1 < now.size -> connection.place(real, before = now[to + 1].index)
                                                                to > w -> connection.place(real, after = now[to - 1].index)
                                                                else -> connection.place(real, before = 0)
                                                            }
                                                        } else { local = null; localWrap = null }
                                                    },
                                                ),
                                        )
                                    } }
                                }
                            }
                        }
                    }
                }
                if (!isDj || shown.any { it.id !in nextUpById }) {
                    item(key = "hint") {
                        Text(
                            "Mantén para mover · Desliza para quitar",
                            style = OtoType.rowSub, color = Oto.colors.textFaint,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.lg),
                        )
                    }
                }
            }
        }
    }
    // Encima de la lista y opaco: debajo hay letras.
    val solid = Oto.colors.field.compositeOver(Oto.colors.base)
    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = Space.sm)) {
        androidx.compose.animation.AnimatedVisibility(
            notice != null,
            enter = fadeIn(tween(Motion.EFFECTS)) + scaleIn(spring(dampingRatio = 0.7f, stiffness = 600f), initialScale = 0.9f),
            exit = fadeOut(tween(Motion.EFFECTS_FAST)) + scaleOut(tween(Motion.EFFECTS_FAST), targetScale = 0.95f),
        ) {
            var last by remember { mutableStateOf<Notice?>(null) }
            notice?.let { last = it }
            last?.let { n -> NoticePill(n, solid) { if (notice === n) { notice = null; n.undo?.invoke() } } }
        }
    }
    }
}

// Las claves de los avisos de la cola: no son de canciones, así que no se mueven ni se intercambian.
private const val AUTO_DIVIDER = 1
private const val WRAP_DIVIDER = 2
private const val NEXT_UP_DIVIDER = 3
private const val LATER_CAPTION = 4

private fun djSlotKey(position: Int) = "djslot:$position"

@Composable
private fun DjSkipMoodPill(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Oto.colors
    Row(
        modifier
            .clip(CircleShape)
            .background(c.accent.copy(alpha = 0.16f))
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.accent), onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(painterResource(R.drawable.ic_skip_next), contentDescription = "Otro ambiente", modifier = Modifier.size(15.dp), tint = c.accent)
        Text("Otro ambiente", style = OtoType.label.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = c.accent, maxLines = 1)
    }
}

@Composable
private fun DjSectionDivider(modifier: Modifier = Modifier) {
    val c = Oto.colors
    Row(
        modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Icon(painterResource(R.drawable.ic_graphic_eq), contentDescription = null, modifier = Modifier.size(14.dp), tint = c.accent)
        Text(
            "SIGUIENTES DEL DJ",
            style = OtoType.label.copy(fontSize = 10.5.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold),
            color = c.textMuted,
        )
        HorizontalDivider(Modifier.weight(1f), color = c.line)
    }
}

@Composable
private fun DjQueueEmptyState() {
    val c = Oto.colors
    Box(Modifier.fillMaxSize().padding(horizontal = Space.lg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(c.accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_graphic_eq), contentDescription = null, modifier = Modifier.size(26.dp), tint = c.accent)
            }
            Text("El DJ está preparando lo siguiente", style = OtoType.section, color = c.text)
            Text("Enseguida verás aquí los próximos temas.", style = OtoType.rowSub, color = c.textMuted)
        }
    }
}

private val QueueRowShape = RoundedCornerShape(Radius.lg)
private val MixBadgeTextStyle = OtoType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
private val QueueChipTextStyle = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 0.96f)

/** Aísla las lecturas de mezcla para que cambiar el estado del puente no recomponga toda la cola. */
@Composable
private fun MixTransitionBadgeSlot(connection: PlayerConnection, active: Boolean, modifier: Modifier = Modifier) {
    val nextTransitionStyle by connection.djNextTransitionStyle.collectAsStateWithLifecycle()
    val nextMix by connection.djMix.collectAsStateWithLifecycle()
    if (nextTransitionStyle != null || nextMix != null) {
        MixTransitionBadge(nextTransitionStyle, nextMix, active = active, modifier = modifier)
    }
}

private val AndroidMixPrepPhrases = listOf(
    "Preparando la mezcla…",
    "Escuchando el pulso…",
    "Buscando el mejor cruce…",
    "Esculpiendo la transición…",
    "Afinando el empalme…",
)

/**
 * Cómo entra la siguiente: mientras el puente se prepara, frases «pensando» con pulso suave y barrita
 * indeterminada (sin coste cuando está oculto o ya lista); lista, su estilo y «lista»; sin puente (en vivo), solo el estilo.
 */
@Composable
private fun MixTransitionBadge(
    style: DjBridgeStyle?,
    mix: NextMix?,
    active: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val c = Oto.colors
    val preparing = mix?.preparing == true
    val ready = mix?.ready == true
    val styleLabel = mix?.styleLabel ?: style?.label
    if (!preparing && !ready && styleLabel == null) return

    val fg = if (ready) c.accent else c.textMuted
    val bg = if (ready) c.accent.copy(alpha = 0.16f) else c.field
    val shape = RoundedCornerShape(if (preparing) 10.dp else 999.dp)

    Box(
        modifier
            .clip(shape)
            .background(bg)
            .animateContentSize(spring(dampingRatio = 0.8f, stiffness = 500f)),
    ) {
        if (preparing) {
            var step by remember { mutableIntStateOf(0) }
            LaunchedEffect(active) {
                if (!active) return@LaunchedEffect
                while (true) {
                    kotlinx.coroutines.delay(3_600L)
                    step++
                }
            }
            val phase = remember { mutableFloatStateOf(0f) }
            LaunchedEffect(active) {
                if (!active) {
                    phase.floatValue = 0f
                    return@LaunchedEffect
                }
                val t0 = System.nanoTime()
                while (true) {
                    phase.floatValue = ((System.nanoTime() - t0) / 1_000_000_000.0).toFloat()
                    kotlinx.coroutines.delay(50L)
                }
            }
            val phrase = AndroidMixPrepPhrases[step % AndroidMixPrepPhrases.size]
            val shimmerEnd = remember(c.accent) { lerp(c.accent, Color.White, 0.28f) }

            Column(
                modifier = Modifier.widthIn(min = 132.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Canvas(Modifier.size(7.dp)) {
                        val t = if (active) phase.floatValue else 0f
                        val pulse = if (active) (0.45f + 0.55f * (0.5f - 0.5f * kotlin.math.cos(t * 2.8f))) else 0.85f
                        drawCircle(c.accent.copy(alpha = pulse))
                    }
                    AnimatedContent(
                        targetState = phrase,
                        transitionSpec = {
                            (fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) + slideInVertically(tween(Motion.EFFECTS)) { it / 3 }) togetherWith
                                (fadeOut(tween(Motion.EFFECTS_FAST)) + slideOutVertically(tween(Motion.EFFECTS_FAST)) { -it / 3 }) using
                                SizeTransform(clip = false)
                        },
                        label = "mixBadgeText",
                    ) { text ->
                        Text(
                            text,
                            style = MixBadgeTextStyle,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Canvas(Modifier.fillMaxWidth().height(2.dp).clip(CircleShape)) {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@Canvas
                    val radius = CornerRadius(h * 0.5f, h * 0.5f)
                    drawRoundRect(Color.White.copy(alpha = 0.09f), cornerRadius = radius)
                    val bandW = (w * 0.4f).coerceAtLeast(h * 3f)
                    val centerX = if (active) {
                        val u = (phase.floatValue * 0.52f) % 1f
                        val eased = 0.5f - 0.5f * kotlin.math.cos(u * kotlin.math.PI.toFloat())
                        -bandW * 0.35f + eased * (w + bandW * 0.7f)
                    } else w * 0.5f
                    val startX = (centerX - bandW * 0.5f).coerceAtLeast(0f)
                    val endX = (centerX + bandW * 0.5f).coerceAtMost(w)
                    if (endX > startX + 1f) {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                listOf(Color.Transparent, c.accent.copy(alpha = 0.85f), shimmerEnd, Color.Transparent),
                                startX = centerX - bandW * 0.5f,
                                endX = centerX + bandW * 0.5f,
                            ),
                            topLeft = Offset(startX, 0f),
                            size = Size(endX - startX, h),
                            cornerRadius = radius,
                        )
                    }
                }
            }
        } else {
            val label = when {
                ready && styleLabel != null -> "$styleLabel · lista"
                ready -> "Mezcla lista"
                else -> styleLabel!!
            }
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(painterResource(R.drawable.ic_transition_fade), contentDescription = null, modifier = Modifier.size(11.dp), tint = fg)
                Text(
                    label,
                    style = MixBadgeTextStyle,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Deslizar a cualquier lado la quita, con el fondo en rojo suave y una papelera. */
@Composable
private fun Removable(onRemove: () -> Unit, resetKey: Any? = null, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    if (resetKey != null) {
        // Un puesto del DJ no desaparece al vetarlo: vuelve a su sitio con la canción nueva (o, si no llega ninguna,
        // al poco), en vez de quedarse fuera de la pantalla.
        LaunchedEffect(resetKey) { state.reset() }
        LaunchedEffect(state.currentValue) {
            if (state.currentValue != SwipeToDismissBoxValue.Settled) {
                kotlinx.coroutines.delay(1_500)
                state.reset()
            }
        }
    }
    SwipeToDismissBox(
        state,
        backgroundContent = {
            val toEnd = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            // Del desplazamiento y no de state.progress: quieta, progress vale 1 y el rojo se veía en todas las filas.
            // Se lee al dibujar, así deslizar no recompone la fila.
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val off = abs(runCatching { state.requireOffset() }.getOrDefault(0f))
                        alpha = (off / (size.width * 0.3f)).coerceIn(0f, 1f)
                    }
                    .clip(RoundedCornerShape(Radius.lg))
                    .background(Color(0xFFFF8A80).copy(alpha = 0.18f)),
                contentAlignment = if (toEnd) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Icon(painterResource(R.drawable.ic_delete), "Quitar", Modifier.padding(horizontal = Space.lg).size(22.dp), tint = Color(0xFFFF8A80))
            }
        },
        onDismiss = { onRemove() },
    ) { content() }
}

/**
 * Controles en vivo del DJ dentro de la cola: modo rápido, oír entera esta y tus géneros. En varias líneas, todo a la
 * vista: antes era una fila con scroll lateral y los géneros quedaban fuera de la pantalla.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DjQueueControls(connection: PlayerConnection) {
    val haptics = LocalHapticFeedback.current
    val genre by connection.djGenre.collectAsStateWithLifecycle()
    val genres = io.github.iaguito22.oto.ui.menu.rememberDjGenres()
    val mode by connection.djMode.collectAsStateWithLifecycle()
    val fullOnce by connection.djFullOnce.collectAsStateWithLifecycle()
    val adhd = mode == DjMode.Adhd
    var choosing by remember { mutableStateOf(false) }
    FlowRow(
        Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.lg, bottom = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        for ((choice, label) in listOf(DjMode.Club to "DJ", DjMode.Adhd to "DJ rápido")) {
            QueueChip(label, mode == choice, {
                if (mode != choice) {
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    connection.setDjMode(choice, temporary = true)
                }
            })
        }
        Box {
            QueueChip("${genre ?: "Todo"} ▾", genre != null, { choosing = true })
            if (choosing) {
                DropdownMenu(
                    expanded = true,
                    onDismissRequest = { choosing = false },
                    containerColor = Oto.colors.base,
                    shape = QueueRowShape,
                ) {
                    (listOf(null) + genres.map { it.name }).forEach { name ->
                        DropdownMenuItem(text = {
                            Text(name ?: "Todo", color = if (name == genre) Oto.colors.accent else Oto.colors.text)
                        }, onClick = {
                            choosing = false
                            if (name != genre) connection.setDjGenre(name, temporary = true)
                        })
                    }
                }
            }
        }
        if (adhd) QueueChip(if (fullOnce) "Esta suena entera" else "Oír esta entera", fullOnce, {
            if (!fullOnce) connection.playDjFullOnce()
        }, if (fullOnce) R.drawable.ic_check else R.drawable.ic_timer)
    }
}

@Composable
private fun QueueChip(label: String, selected: Boolean, onClick: () -> Unit, icon: Int? = null, plain: Boolean = false) {
    val c = Oto.colors
    val bg = if (selected) c.accent.copy(alpha = 0.20f) else if (plain) Color.Transparent else c.field
    val fg = if (selected) c.accent else c.textMuted
    Row(
        Modifier
            .clip(CircleShape)
            .background(bg)
            .semantics { this.selected = selected }
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick)
            .heightIn(min = 34.dp)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(13.dp), tint = fg)
        }
        Text(
            label,
            style = QueueChipTextStyle,
            color = fg,
            maxLines = 1,
        )
    }
}

