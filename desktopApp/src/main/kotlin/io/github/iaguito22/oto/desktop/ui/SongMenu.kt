package io.github.iaguito22.oto.desktop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.toSong
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import kotlin.math.roundToInt

/**
 * Las opciones de una canción, las mismas en todas partes (como en el móvil): reproducir a continuación, guardar,
 * descargar o quitar la descarga, ir al artista, copiar el enlace y, dentro de una lista tuya, quitarla de ella.
 * [here]: el artista cuya página se ve, para no ofrecer ir a él.
 */
@Composable
internal fun rememberSongActions(
    player: DesktopPlayerConnection,
    prefs: Prefs,
    onSave: (Heard) -> Unit,
    onArtist: ((String, String) -> Unit)? = null,
    here: String? = null,
): (Heard, String?) -> List<ContextMenuItem> {
    val scope = rememberCoroutineScope()
    val requested by prefs.downloadSongs.collectAsState(initial = emptyList())
    val requestedIds = remember(requested) { requested.mapTo(HashSet()) { it.id } }
    val save by rememberUpdatedState(onSave)
    val artist by rememberUpdatedState(onArtist)
    return remember(requestedIds, here) {
        { h: Heard, listId: String? ->
            buildList {
                add(ContextMenuItem("Reproducir a continuación") { player.playNext(h.toSong()) })
                add(ContextMenuItem("Añadir a la cola") { player.enqueue(h.toSong()) })
                add(ContextMenuItem("Arrancar DJ desde aquí") { player.playDjFrom(h.toSong()) })
                add(ContextMenuItem("Guardar en…") { save(h) })
                val downloaded = h.id in requestedIds
                add(ContextMenuItem(if (downloaded) "Quitar la descarga" else "Descargar") { scope.launch { prefs.setDownloadSong(h, !downloaded) } })
                val go = artist
                val id = h.artistId
                if (go != null && id != null && id != here) add(ContextMenuItem("Ir a ${h.artist}") { go(id, h.artist) })
                add(ContextMenuItem("Copiar enlace") { copySongLink(h.id) })
                if (listId != null) add(ContextMenuItem(if (listId == LIKED_ID) "Quitar de Me gusta" else "Quitar de esta lista") {
                    scope.launch { if (listId == LIKED_ID) prefs.setLiked(h, false) else prefs.removeFromPlaylist(listId, h.id) }
                })
            }
        }
    }
}

internal fun songLink(id: String) = "https://music.youtube.com/watch?v=$id"

private fun copySongLink(id: String) = copyText(songLink(id))

internal fun copyText(text: String) {
    runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
}

/** Lo que vale para cualquier canción, suene donde suene: guardar, descargar, ir al artista y copiar el enlace. */
internal fun commonSongItems(
    h: Heard,
    downloaded: Boolean,
    onSave: () -> Unit,
    onDownload: (Boolean) -> Unit,
    onArtist: (() -> Unit)?,
    onCopy: () -> Unit = { copySongLink(h.id) },
): List<ContextMenuItem> = buildList {
    add(ContextMenuItem("Guardar en…", onSave))
    add(ContextMenuItem(if (downloaded) "Quitar la descarga" else "Descargar") { onDownload(!downloaded) })
    if (onArtist != null && h.artist.isNotBlank()) add(ContextMenuItem("Ir a ${h.artist}", onArtist))
    add(ContextMenuItem("Copiar enlace", onCopy))
}

/**
 * Clic derecho en la carátula de lo que suena. En espejo (suena en el móvil) no se ofrece nada que reproduzca en el PC;
 * con el DJ en marcha tampoco arrancarlo otra vez.
 */
internal fun nowPlayingSongMenu(
    liked: Boolean,
    mirrored: Boolean,
    djActive: Boolean,
    onLike: (Boolean) -> Unit,
    onStartDj: () -> Unit,
    onSource: (() -> Unit)?,
    common: List<ContextMenuItem>,
): List<ContextMenuItem> = buildList {
    add(ContextMenuItem(if (liked) "Quitar de Me gusta" else "Me gusta") { onLike(!liked) })
    if (!mirrored && !djActive) add(ContextMenuItem("Arrancar DJ desde aquí", onStartDj))
    if (onSource != null) add(ContextMenuItem("Ir al origen", onSource))
    addAll(common)
}

/**
 * Clic derecho en una fila de la cola o en un puesto del DJ. La que suena no se salta ni se quita;
 * «Poner a continuación» solo si no es ya la siguiente.
 */
internal fun queueSongMenu(
    isCurrent: Boolean,
    canPlayNext: Boolean,
    onPlayNow: (() -> Unit)?,
    onPlayNext: () -> Unit,
    onRemove: (() -> Unit)?,
    onVeto: (() -> Unit)?,
    common: List<ContextMenuItem>,
): List<ContextMenuItem> = buildList {
    if (!isCurrent && onPlayNow != null) add(ContextMenuItem("Reproducir ahora", onPlayNow))
    if (!isCurrent && canPlayNext) add(ContextMenuItem("Poner a continuación", onPlayNext))
    if (onVeto != null) add(ContextMenuItem("Cambiar por otra", onVeto))
    if (!isCurrent && onRemove != null) add(ContextMenuItem("Quitar de la cola", onRemove))
    addAll(common)
}

/** Dónde abrir el menú flotante: junto al ratón y dentro del área de trabajo; si no cabe debajo, encima. */
internal fun floatingMenuPosition(at: java.awt.Point, area: java.awt.Rectangle, width: Int, height: Int): java.awt.Point {
    val x = at.x.coerceAtMost(area.x + area.width - width).coerceAtLeast(area.x)
    val below = at.y + height <= area.y + area.height
    val y = (if (below) at.y else at.y - height).coerceAtMost(area.y + area.height - height).coerceAtLeast(area.y)
    return java.awt.Point(x, y)
}

/** Las opciones comunes de una canción (cola, puestos del DJ, carátula), con el estado de descarga al día. */
@Composable
internal fun rememberSongMenuBasics(
    prefs: Prefs,
    onSave: (Heard) -> Unit,
    onArtist: ((String, String?) -> Unit)?,
): (Heard) -> List<ContextMenuItem> {
    val scope = rememberCoroutineScope()
    val requested by prefs.downloadSongs.collectAsState(initial = emptyList())
    val requestedIds = remember(requested) { requested.mapTo(HashSet()) { it.id } }
    val save by rememberUpdatedState(onSave)
    val artist by rememberUpdatedState(onArtist)
    return remember(requestedIds) {
        { h: Heard ->
            commonSongItems(
                h, h.id in requestedIds,
                onSave = { save(h) },
                onDownload = { on -> scope.launch { prefs.setDownloadSong(h, on) } },
                onArtist = artist?.let { go -> { go(h.artist, h.artistId) } },
            )
        }
    }
}

/** El menú de la carátula de lo que suena; se construye al abrirlo. */
@Composable
internal fun rememberNowPlayingMenu(
    now: io.github.iaguito22.oto.playback.NowPlaying,
    player: DesktopPlayerConnection,
    prefs: Prefs,
    liked: Boolean,
    mirrored: Boolean,
    djActive: Boolean,
    onSave: (Heard) -> Unit,
    onArtist: ((String, String?) -> Unit)?,
    onSource: (() -> Unit)?,
): () -> List<ContextMenuItem> {
    val scope = rememberCoroutineScope()
    val basics = rememberSongMenuBasics(prefs, onSave, onArtist)
    val n by rememberUpdatedState(now)
    val isLiked by rememberUpdatedState(liked)
    val isMirrored by rememberUpdatedState(mirrored)
    val dj by rememberUpdatedState(djActive)
    val source by rememberUpdatedState(onSource)
    return remember(basics) {
        {
            val song = n
            val id = song.id
            if (id == null) emptyList() else {
                val h = Heard(id, song.title, song.artist, song.artwork, song.artists.firstOrNull()?.second)
                val remote = isMirrored
                nowPlayingSongMenu(
                    liked = isLiked, mirrored = remote, djActive = dj,
                    onLike = { on ->
                        scope.launch { prefs.setLiked(h, on) }
                        if (on && !remote) player.reportDjReaction(id, io.github.iaguito22.oto.dj.DjReaction.Like)
                    },
                    onStartDj = { player.playDjFrom(h.toSong()) },
                    onSource = source,
                    common = basics(h),
                )
            }
        }
    }
}

/**
 * Menú contextual de una canción con el botón secundario. Las entradas se piden al abrirlo (en listas largas no se
 * construye nada). [floating]: en ventanas pequeñas (mini, reproductor horizontal o vertical) el menú sale en una
 * ventana propia junto al ratón para no recortarse. El clic, el doble clic y los arrastres siguen con el botón principal.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun SongContextMenu(
    items: () -> List<ContextMenuItem>,
    modifier: Modifier = Modifier,
    floating: Boolean = false,
    color: (String) -> Color = ::songMenuColor,
    content: @Composable () -> Unit,
) {
    var shown by remember { mutableStateOf<List<ContextMenuItem>?>(null) }
    var at by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var screen by remember { mutableStateOf<java.awt.Point?>(null) }
    val current by rememberUpdatedState(items)
    Box(modifier.onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { event ->
        if (event.buttons.isSecondaryPressed) {
            val list = current()
            if (list.isNotEmpty()) {
                at = event.changes.first().position
                screen = runCatching { java.awt.MouseInfo.getPointerInfo()?.location }.getOrNull()
                shown = list
            }
            event.changes.forEach { it.consume() }
        }
    }) {
        content()
        val list = shown
        if (list != null) {
            if (floating) FloatingSongMenu(list, screen) { shown = null }
            else PointerMenu(list, at, color) { shown = null }
        }
    }
}

/**
 * Menú de clic derecho pegado al punto [at] del ratón. Se ancla a una caja sin tamaño puesta ahí: si no cabe debajo o a la
 * derecha, Material lo abre hacia arriba o a la izquierda desde ese mismo punto (con un desplazamiento quedaba lejos).
 */
@Composable
internal fun PointerMenu(items: List<ContextMenuItem>, at: androidx.compose.ui.geometry.Offset, color: (String) -> Color, width: androidx.compose.ui.unit.Dp = 236.dp, onDismiss: () -> Unit) {
    Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(at.x.roundToInt(), at.y.roundToInt()) }.size(0.dp)) {
        LibraryDropdownMenu(true, onDismiss, modifier = Modifier.width(width)) { MenuEntries(items, color, onDismiss) }
    }
}

@Composable
internal fun MenuEntries(items: List<ContextMenuItem>, color: (String) -> Color, onDismiss: () -> Unit) {
    items.forEach { item ->
        DropdownMenuItem(
            text = { Text(item.label, style = OtoType.rowSub, color = color(item.label)) },
            onClick = { onDismiss(); item.onClick() },
        )
    }
}

/** En una lista o carpeta lo delicado es eliminarla; «Quitar de arriba» no lo es. */
internal fun listMenuColor(label: String) = if (label.startsWith("Eliminar")) Danger else Color.White.copy(alpha = .85f)

internal fun songMenuColor(label: String) = if (label.startsWith("Quitar de")) Danger else Color.White.copy(alpha = .85f)

private const val FloatingRow = 38
private const val FloatingWidth = 236

@Composable
private fun FloatingSongMenu(items: List<ContextMenuItem>, at: java.awt.Point?, dismiss: () -> Unit) {
    val close by rememberUpdatedState(dismiss)
    val height = items.size * FloatingRow + 16
    val position = remember(at, height) {
        val point = at ?: java.awt.MouseInfo.getPointerInfo()?.location ?: java.awt.Point(0, 0)
        val env = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
        val config = env.screenDevices.map { it.defaultConfiguration }.firstOrNull { it.bounds.contains(point) }
            ?: env.defaultScreenDevice.defaultConfiguration
        val b = config.bounds
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(config)
        val area = java.awt.Rectangle(b.x + insets.left, b.y + insets.top, b.width - insets.left - insets.right, b.height - insets.top - insets.bottom)
        val placed = floatingMenuPosition(point, area, FloatingWidth, height)
        WindowPosition(placed.x.dp, placed.y.dp)
    }
    DialogWindow(
        onCloseRequest = { close() },
        state = rememberDialogState(position = position, width = FloatingWidth.dp, height = height.dp),
        title = "Oto · Opciones de la canción",
        undecorated = true, transparent = true, resizable = false, alwaysOnTop = true,
        onPreviewKeyEvent = { if (it.key == Key.Escape) { close(); true } else false },
    ) {
        // Se cierra al pulsar fuera, como un menú contextual.
        DisposableEffect(window) {
            val listener = object : java.awt.event.WindowAdapter() {
                override fun windowLostFocus(e: java.awt.event.WindowEvent?) { close() }
            }
            window.addWindowFocusListener(listener)
            window.toFront(); window.requestFocus()
            onDispose { window.removeWindowFocusListener(listener) }
        }
        val shape = RoundedCornerShape(18.dp)
        Column(Modifier.fillMaxSize().clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, LocalDesktopColors.current.border, shape).padding(vertical = 8.dp)) {
            items.forEach { item ->
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val glow by animateFloatAsState(if (hovered) .08f else 0f, tween(140), label = "songMenuHover")
                Box(Modifier.fillMaxWidth().height(FloatingRow.dp).drawBehind { if (glow > 0.001f) drawRect(Color.White.copy(alpha = glow)) }
                    .hoverable(interaction).clickable(interaction, null) { close(); item.onClick() }
                    .padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                    Text(item.label, style = OtoType.rowSub, color = songMenuColor(item.label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** El botón ··· de una canción con sus opciones. */
@Composable
internal fun SongMenuButton(title: String, actions: List<ContextMenuItem>) =
    SongMenuButton(title) { actions }

@Composable
internal fun SongMenuButton(title: String, actions: () -> List<ContextMenuItem>) {
    var open by remember { mutableStateOf(false) }
    var mounted by remember { mutableStateOf(false) }
    var items by remember { mutableStateOf<List<ContextMenuItem>>(emptyList()) }
    Box {
        HoverAction(MobileIcons.moreHoriz, "Opciones de $title", onClick = {
            items = actions()
            mounted = true
            open = true
        }, tip = false)
        if (mounted) LibraryDropdownMenu(open, { open = false }, shape = RoundedCornerShape(18.dp), modifier = Modifier.width(240.dp)) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item.label, style = OtoType.rowSub, color = if (item.label.startsWith("Quitar de")) Danger else Color.White) },
                    onClick = { open = false; item.onClick() },
                )
            }
        }
    }
}
