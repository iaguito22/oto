package io.github.iaguito22.oto.ui.menu

import io.github.iaguito22.oto.folderTakenNotice
import io.github.iaguito22.oto.folderWithName
import io.github.iaguito22.oto.songCount
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.innertube.models.Album
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.playback.SongArtists
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space
import kotlinx.coroutines.delay

/** Qué listas van en [folder]: todas las tuyas con su marca; las de otra carpeta dicen cuál. */
@Composable
internal fun ColumnScope.FillFolder(folder: String, lists: List<LocalPlaylist>, onToggle: (LocalPlaylist, Boolean) -> Unit) {
    val c = Oto.colors
    FloatHeader({ FolderArt(lists.filter { it.folder == folder }, 48.dp) }, folder, "Marca las listas que van dentro")
    if (lists.isEmpty()) Text("Aún no tienes listas.", style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(horizontal = Space.md, vertical = Space.sm))
    LazyColumn(Modifier.heightIn(max = 420.dp)) {
        items(lists, key = { it.id }) { l ->
            val inside = l.folder == folder
            ToggleRow({ Mosaic(l.songs, 40.dp) }, l.name, l.folder?.takeIf { !inside }?.let { "En «$it»" } ?: songCount(l.songs.size), inside) { onToggle(l, !inside) }
        }
    }
}

/** A qué carpeta va una lista: una de las que hay, una nueva o ninguna. */
@Composable
internal fun ColumnScope.MoveTo(list: LocalPlaylist, folders: List<String>, taken: List<String>, onNew: (String) -> Unit, onPick: (String?) -> Unit) {
    val c = Oto.colors
    FloatHeader({ Mosaic(list.songs, 48.dp) }, list.name, if (list.folder == null) "Elige en qué carpeta va" else "Ahora en «${list.folder}»")
    folders.forEach { f ->
        ActionRow(R.drawable.ic_folder, f, trailing = if (f == list.folder) { { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = c.accent) } } else null) {
            onPick(f)
        }
    }
    if (list.folder != null) ActionRow(R.drawable.ic_close, "Sacarla de «${list.folder}»") { onPick(null) }
    Box(Modifier.padding(horizontal = Space.xs)) {
        NewListRow("", label = "Nueva carpeta…", icon = R.drawable.ic_create_new_folder, problem = { name -> folderWithName(name, taken)?.let(::folderTakenNotice) }, onCreate = onNew)
    }
}

@Composable
internal fun ColumnScope.FolderActions(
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
internal fun NewListCard(onClick: () -> Unit) {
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
internal fun ActionRow(icon: Int, text: String, tint: Color = Oto.colors.text, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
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
internal fun ColumnScope.SongActions(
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
internal fun ColumnScope.ListActions(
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
    val sub = songCount(list.songs.size) + when {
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
internal fun ColumnScope.NameField(n: Naming, folders: List<String>, onDone: (String, refused: () -> Unit) -> Unit) {
    val c = Oto.colors
    var name by remember(n) { mutableStateOf(n.folder ?: n.rename?.name.orEmpty()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(n) { delay(120); focus.requestFocus() }
    // Mientras se guarda y se cierra, el nombre recién estrenado ya sale en la lista de carpetas: no es un choque.
    var sent by remember(n) { mutableStateOf(false) }
    val taken = if (!sent && (n.newFolder || n.folder != null)) folderWithName(name, folders, renaming = n.folder) else null
    val ok = name.isNotBlank() && taken == null
    val done = { if (ok && !sent) { sent = true; onDone(name) { sent = false } } }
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
            keyboardActions = KeyboardActions(onDone = { done() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
    if (taken != null) NameProblem(folderTakenNotice(taken), Modifier.padding(horizontal = Space.sm))
    Spacer(Modifier.height(Space.md))
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xs), horizontalArrangement = Arrangement.End) {
        Box(Modifier.graphicsLayer { alpha = if (ok) 1f else 0.4f }) {
            Pill(if (n.rename != null) "Guardar" else "Crear", done, icon = R.drawable.ic_check)
        }
    }
}

/** El rojo suave de lo que pide un segundo toque. */
internal val DANGER = Color(0xFFFF8A80)
