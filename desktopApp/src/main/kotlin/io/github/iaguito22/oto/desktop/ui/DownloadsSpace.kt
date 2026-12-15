package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.desktop.playback.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun DownloadsSpace(player:DesktopPlayerConnection,prefs:Prefs,downloads:DesktopDownloads,palette:ArtworkPalette,currentId:String?,onOpen:(String)->Unit,onSave:(Heard)->Unit,workScope:CoroutineScope,onArtist:((String,String)->Unit)?=null) {
    val songActions=rememberSongActions(player,prefs,onSave,onArtist)
    val wanted by prefs.downloadLists.collectAsState(initial=emptySet())
    val singles by prefs.downloadSongs.collectAsState(initial=emptyList())
    val playlists by prefs.playlists.collectAsState(initial=emptyList())
    val liked by prefs.likedList.collectAsState(initial=LocalPlaylist(LIKED_ID,"Me gusta",emptyList()))
    val entries by downloads.entries.collectAsState()
    val scope=rememberCoroutineScope()
    val snackbar=remember {SnackbarHostState()}
    val hidden=remember {mutableStateListOf<String>()}
    var confirm by remember {mutableStateOf(false)}
    LaunchedEffect(confirm){if(confirm){delay(3000);confirm=false}}
    val hiddenSnapshot = hidden.toSet()
    val lists = remember(wanted, playlists, liked, hiddenSnapshot) {
        val byId = playlists.associateBy { it.id }
        wanted.filter { "list:$it" !in hiddenSnapshot }.mapNotNull { id -> if (id == LIKED_ID) liked else byId[id] }
    }
    val songs = remember(singles, hiddenSnapshot) { singles.filter { "song:${it.id}" !in hiddenSnapshot } }
    val doneIds = remember(entries) {
        entries.entries.mapNotNullTo(HashSet()) { (id, e) -> if (e.state == DesktopDownloads.State.Done) id else null }
    }
    val all = remember(lists, songs, doneIds) {
        (lists.flatMap { it.songs } + songs).distinctBy { it.id }.filter { it.id in doneIds }
    }
    val totalBytes = remember(entries) { entries.values.sumOf { it.bytes } }
    val pending = remember(entries) { entries.values.count { it.state == DesktopDownloads.State.Queued || it.state == DesktopDownloads.State.Downloading } }
    val shuffle=rememberListShuffle(player,DOWNLOADS_ID)
    fun removeList(list:LocalPlaylist) {val key="list:${list.id}";if(key in hidden)return;hidden.add(key);workScope.launch{val result=withTimeoutOrNull(6000){snackbar.showSnackbar("Descarga de «${list.name}» quitada","Deshacer")};if(result!=SnackbarResult.ActionPerformed)prefs.setDownloadList(list.id,false);hidden.remove(key)}}
    fun removeSong(song:Heard) {val key="song:${song.id}";if(key in hidden)return;hidden.add(key);workScope.launch{val result=withTimeoutOrNull(6000){snackbar.showSnackbar("Descarga de «${song.title}» quitada","Deshacer")};if(result!=SnackbarResult.ActionPerformed)prefs.setDownloadSong(song,false);hidden.remove(key)}}
    val colors = LocalDesktopColors.current
    val accent = palette.primary
    val failed = remember(entries) { entries.values.count { it.state == DesktopDownloads.State.Failed } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp + LocalFloatingDockInset.current),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item(key = "head") {
                val shape = RoundedCornerShape(22.dp)
                Column(Modifier.fillMaxWidth().clip(shape)
                    .background(Brush.linearGradient(listOf(accent.copy(alpha = .115f), colors.bgCard)))
                    .border(1.dp, colors.border, shape)) {
                    if (lists.isNotEmpty() || songs.isNotEmpty()) {
                        BoxWithConstraints(Modifier.fillMaxWidth().padding(16.dp)) {
                            val summary: @Composable () -> Unit = {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("${songCount(all.size)} sin conexión", style = OtoType.section)
                                    val info = buildList {
                                        if (totalBytes > 0) add(formatBytes(totalBytes))
                                        if (pending > 0) add("$pending en curso")
                                        if (failed > 0) add(if (failed == 1) "1 error" else "$failed errores")
                                    }
                                    if (info.isNotEmpty()) Text(info.joinToString("  ·  "), style = OtoType.rowSub, color = colors.textMuted)
                                }
                            }
                            val actions: @Composable () -> Unit = {
                                if (all.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(onClick = { player.playLocal(LocalPlaylist(DOWNLOADS_ID, "Tus descargas", all), null, false) },
                                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = colors.onAccent),
                                        contentPadding = PaddingValues(horizontal = 15.dp, vertical = 9.dp)) {
                                        Icon(MobileIcons.play, null, Modifier.size(19.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Reproducir todo", style = OtoType.rowTitle)
                                    }
                                    HoverAction(MobileIcons.shuffle, if (shuffle) "Desactivar aleatorio" else "Activar aleatorio",
                                        onClick = { player.setShuffle(!shuffle, DOWNLOADS_ID) }, tint = if (shuffle) accent else colors.textMuted)
                                }
                            }
                            if (maxWidth >= 440.dp) Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) { summary() }
                                actions()
                            } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { summary(); actions() }
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.border)
                    }
                    Mp3ExportControls(downloads)
                }
            }
            if (lists.isEmpty() && songs.isEmpty()) item(key = "empty") {
                Column(Modifier.fillMaxWidth().padding(vertical = 42.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(64.dp).background(accent.copy(alpha = .12f), RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) {
                        Icon(MobileIcons.downloadOffline, null, Modifier.size(30.dp), tint = accent)
                    }
                    Text("Música sin conexión", style = OtoType.section)
                    Text("Elige «Descargar» en el menú de una lista o canción para escucharla sin internet.",
                        Modifier.widthIn(max = 340.dp), style = OtoType.body, color = colors.textMuted,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            if (lists.isNotEmpty()) item(key = "listsTitle") { DownloadHeading("Listas", lists.size) }
            items(lists, key = { "l:${it.id}" }) { list ->
                val got = list.songs.count { it.id in doneIds }
                val errors = list.songs.count { entries[it.id]?.state == DesktopDownloads.State.Failed }
                val count = list.songs.size
                DownloadRow({ onOpen(list.id) }) {
                    PlaylistMosaic(list, accent, Modifier.size(50.dp), radius = 10.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(list.name, style = OtoType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(when {
                            count == 0 -> "Lista vacía"
                            got == count -> songCount(got)
                            errors > 0 -> "$got de $count · $errors sin descargar"
                            else -> "Descargando · $got de $count"
                        }, style = OtoType.rowSub, color = if (errors > 0) MaterialTheme.colorScheme.error else colors.textMuted)
                        if (got < count) DownloadProgress(got.toFloat() / count)
                    }
                    if (got == count && count > 0) Icon(MobileIcons.downloadDone, "Descargada", Modifier.size(18.dp), tint = accent)
                    HoverAction(MobileIcons.close, "Quitar descarga de ${list.name}", onClick = { removeList(list) }, tint = colors.textMuted)
                }
            }
            if (songs.isNotEmpty()) item(key = "songsTitle") { DownloadHeading("Canciones", songs.size) }
            items(songs, key = { "s:${it.id}" }) { song ->
                val entry = entries[song.id]
                PlaylistContextMenu(songActions(song, null)) {
                    DownloadRow({ player.play(song.toSong()) }) {
                        LibraryArt(song.artwork, Modifier.size(48.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(song.title, style = OtoType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (song.id == currentId) accent else colors.text)
                            Text(song.artist, style = OtoType.rowSub, color = colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (entry?.state == DesktopDownloads.State.Downloading) DownloadProgress(entry.progress)
                        }
                        if (song.id == currentId) Icon(MobileIcons.graphicEq, "Sonando", Modifier.size(17.dp), tint = accent)
                        when (entry?.state) {
                            DesktopDownloads.State.Done -> Icon(MobileIcons.downloadDone, "Descargada", Modifier.size(18.dp), tint = accent)
                            DesktopDownloads.State.Failed -> TextButton(onClick = { downloads.retry(song.id) }) { Text("Reintentar", style = OtoType.rowSub) }
                            DesktopDownloads.State.Downloading -> Text("${(entry.progress * 100).toInt()} %", style = OtoType.rowSub, color = accent)
                            else -> Text("En cola", style = OtoType.rowSub, color = colors.textMuted)
                        }
                        HoverAction(MobileIcons.close, "Quitar descarga de ${song.title}", onClick = { removeSong(song) }, tint = colors.textMuted)
                    }
                }
                if (entry?.state == DesktopDownloads.State.Failed) Text(entry.error ?: "No se pudo descargar",
                    style = OtoType.rowSub, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 68.dp, end = 8.dp))
            }
            if (lists.isNotEmpty() || songs.isNotEmpty()) item(key = "clear") {
                Box(Modifier.fillMaxWidth().padding(top = 18.dp), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { if (confirm) { confirm = false; scope.launch { downloads.clear() } } else confirm = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = if (confirm) MaterialTheme.colorScheme.error else colors.textMuted)) {
                        Icon(MobileIcons.delete, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (confirm) "Confirmar borrado de todas" else "Borrar todas las descargas", style = OtoType.rowSub)
                    }
                }
            }
        }
        OtoSnackbarHost(snackbar,Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}

@Composable
private fun DownloadHeading(label: String, count: Int) {
    Row(Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = OtoType.section)
        Text(count.toString(), style = OtoType.rowSub, color = LocalDesktopColors.current.textMuted)
    }
}

@Composable
private fun DownloadRow(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val colors = LocalDesktopColors.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(if (hovered) colors.bgCardHover else androidx.compose.ui.graphics.Color.Transparent)
        .pointerHoverIcon(PointerIcon.Hand).clickable(interaction, null, onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
internal fun DownloadProgress(fraction: Float) {
    val colors = LocalDesktopColors.current
    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(colors.field)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(MaterialTheme.colorScheme.primary))
    }
}

private fun formatBytes(bytes:Long):String = when {
    bytes>=1_073_741_824L -> "%.1f GB".format(bytes/1_073_741_824.0)
    bytes>=1_048_576L -> "%.1f MB".format(bytes/1_048_576.0)
    else -> "${(bytes/1024).coerceAtLeast(1)} KB"
}
