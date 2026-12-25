package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.key.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import io.github.iaguito22.oto.desktop.isWindowsDesktop
import io.github.iaguito22.oto.desktop.playback.*
import java.io.File
import kotlinx.coroutines.*

@Composable
internal fun Mp3ExportControls(downloads: DesktopDownloads, playback: (@Composable () -> Unit)? = null) {
    val entries by downloads.entries.collectAsState()
    val ready = remember(entries) { entries.values.filter { it.state == DesktopDownloads.State.Done }.sortedBy { it.title } }
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }

    val progress by downloads.mp3Export.progress.collectAsState()
    var choosing by remember { mutableStateOf(false) }
    var selectionError by remember { mutableStateOf("") }
    val busy = choosing || progress.running
    fun export(selection: List<DesktopDownloads.Entry>) {
        expanded = false
        choosing = true
        selectionError = ""
        scope.launch {
            try {
                val directory = chooseExportFolder() ?: return@launch
                downloads.mp3Export.start(selection, directory)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { selectionError = e.message ?: "No se pudo abrir la carpeta" }
            finally { choosing = false }
        }
    }
    val colors = LocalDesktopColors.current
    val enabled = ready.isNotEmpty() && !busy
    val status = selectionError.ifEmpty { progress.message }
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    Column(Modifier.fillMaxWidth().onPreviewKeyEvent {
        if (expanded && it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
            expanded = false
            true
        } else false
    }) {
        if (playback != null && !busy) {
            // El texto del botón acaba (o empieza) en el borde de la página; su resaltado sobresale.
            val exportButton: @Composable (Modifier) -> Unit = { place ->
                TextButton(enabled = enabled, onClick = { expanded = !expanded }, modifier = place) {
                    Icon(MobileIcons.download, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (expanded) "Cerrar selección" else "Exportar como MP3", style = OtoType.rowTitle)
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 450.dp) Row(verticalAlignment = Alignment.CenterVertically) {
                    playback()
                    Spacer(Modifier.weight(1f))
                    exportButton(Modifier.offset(x = 12.dp))
                } else Column { playback(); exportButton(Modifier.offset(x = (-12).dp)) }
            }
        } else {
            playback?.invoke()
            Row(Modifier.bleed().fillMaxWidth().clip(RowShape)
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .clickable(enabled = enabled, onClickLabel = if (expanded) "Cerrar selección" else "Elegir canciones") { expanded = !expanded }
                // Como una fila de descarga: el icono cae en la columna y solo el resaltado sobresale.
                .padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(40.dp).background(colors.field, rowArtShape(8.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.AudioFile, null, Modifier.size(21.dp), tint = if (enabled || busy) colors.accent else colors.textMuted)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(when {
                        choosing -> "Elige la carpeta de destino"
                        progress.running -> "Exportación MP3"
                        else -> "Exportar como MP3"
                    }, style = OtoType.rowTitle, color = if (enabled || busy) colors.text else colors.textMuted)
                    Text(when {
                        choosing -> "Guarda una copia de tu música"
                        progress.running -> status.ifEmpty { "Preparando la exportación…" }
                        ready.isEmpty() -> "Descarga una canción para exportarla"
                        ready.size == 1 -> "1 canción disponible"
                        expanded -> "Elige qué canciones guardar"
                        else -> "Todas las canciones o una concreta"
                    }, style = OtoType.rowSub, color = colors.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (progress.running) TextButton(onClick = { downloads.mp3Export.cancel() }) {
                    Text("Cancelar", style = OtoType.rowSub)
                }
                else if (enabled) {
                    val angle by androidx.compose.animation.core.animateFloatAsState(if (expanded) 90f else 0f, Motion.spatialFast(), label = "mp3")
                    Icon(MobileIcons.chevronRight, null, Modifier.size(20.dp).rotate(angle), tint = colors.textMuted)
                }
            }
        }
        if (progress.running) Box(Modifier.padding(bottom = 14.dp)) {
            DownloadProgress(progress.completed.toFloat() / progress.total.coerceAtLeast(1))
        }
        AnimatedVisibility(expanded && enabled) { Mp3Selection(ready, ::export) }
        if (!busy && !expanded && status.isNotEmpty()) {
            HorizontalDivider(color = colors.border)
            Text(status, Modifier.padding(vertical = 10.dp),
                color = if (selectionError.isNotEmpty()) MaterialTheme.colorScheme.error else colors.textMuted, style = OtoType.rowSub)
        }
        if (!expanded && progress.failures.isNotEmpty()) {
            var showFailures by remember { mutableStateOf(false) }
            TextButton(onClick = { showFailures = !showFailures }, modifier = Modifier.offset(x = (-12).dp)) {
                Text(if (showFailures) "Ocultar errores" else "Ver errores (${progress.failures.size})", color = MaterialTheme.colorScheme.error, style = OtoType.rowSub)
            }
            if (showFailures) Text(progress.failures.joinToString("\n"), Modifier.padding(vertical = 16.dp), style = OtoType.rowSub)
        }
    }
}

@Composable
private fun Mp3Selection(ready: List<DesktopDownloads.Entry>, export: (List<DesktopDownloads.Entry>) -> Unit) {
    var query by remember { mutableStateOf("") }
    val colors = LocalDesktopColors.current
    val results = remember(ready, query) {
        val term = query.trim()
        if (ready.size <= 1 || term.isEmpty()) ready else ready.filter { it.title.contains(term, true) || it.artist.contains(term, true) }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (ready.size > 1) {
            @Composable fun ExportAll() {
                TextButton(onClick = { export(ready) }, shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.textButtonColors(containerColor = colors.accent.copy(alpha = .10f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
                    Icon(MobileIcons.folder, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("Exportar todas (${ready.size})", style = OtoType.rowSub)
                }
            }
            @Composable fun Search(fieldModifier: Modifier) {
                BasicTextField(query, { query = it }, singleLine = true,
                    modifier = fieldModifier.background(colors.field, RoundedCornerShape(14.dp)),
                    textStyle = OtoType.body.copy(color = colors.text), cursorBrush = SolidColor(colors.accent),
                    decorationBox = { input ->
                        Row(Modifier.padding(horizontal = 12.dp).heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(MobileIcons.search, null, Modifier.size(18.dp), tint = colors.textMuted)
                            Box(Modifier.weight(1f)) {
                                if (query.isEmpty()) Text("Buscar canción o artista", style = OtoType.body, color = colors.textMuted, maxLines = 1)
                                input()
                            }
                            if (query.isNotEmpty()) HoverAction(MobileIcons.close, "Limpiar búsqueda", onClick = { query = "" }, size = 28.dp)
                        }
                    })
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 402.dp) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Search(Modifier.weight(1f))
                    ExportAll()
                } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Search(Modifier.fillMaxWidth())
                    ExportAll()
                }
            }
        }
        if (results.isEmpty()) Text("No hay coincidencias", Modifier.padding(12.dp), style = OtoType.rowSub, color = colors.textMuted)
        val listState = rememberLazyListState()
        LaunchedEffect(query) { listState.scrollToItem(0) }
        Box(Modifier.fillMaxWidth().heightIn(max = 216.dp)) {
            LazyColumn(Modifier.fillMaxWidth().padding(end = 8.dp), state = listState) {
                items(results, key = { it.id }) { song ->
                    val interaction = remember { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    Row(Modifier.bleed().fillMaxWidth().clip(RowShape).pointerHoverIcon(PointerIcon.Hand)
                        .background(if (hovered) colors.bgCardHover else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable(interaction, null, onClickLabel = "Exportar ${song.title}") { export(listOf(song)) }.padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        LibraryArt(song.artwork, Modifier.size(38.dp).clip(rowArtShape(8.dp)), rounded = false)
                        Column(Modifier.weight(1f)) {
                            Text(song.title, Modifier.steadyLine(OtoType.rowTitle), style = OtoType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.artist, Modifier.steadyLine(OtoType.rowSub), style = OtoType.rowSub, color = colors.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(MobileIcons.chevronRight, null, Modifier.size(17.dp), tint = colors.textMuted)
                    }
                }
            }
            if (listState.canScrollForward || listState.canScrollBackward) {
                VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    style = LocalScrollbarStyle.current.copy(thickness = 5.dp, unhoverColor = colors.text.copy(alpha = .18f),
                        hoverColor = colors.accent.copy(alpha = .7f)))
            }
        }
    }
}

private suspend fun chooseExportFolder(): File? = suspendCancellableCoroutine { continuation ->
    java.awt.EventQueue.invokeLater {
        if (continuation.isActive) {
            try {
                val owner = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
                val result = if (isWindowsDesktop) {
                    io.github.iaguito22.oto.desktop.windowsExportFolder(owner)
                } else {
                    val chooser = javax.swing.JFileChooser().apply {
                        dialogTitle = "Carpeta para los archivos MP3"
                        fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
                    }
                    if (chooser.showSaveDialog(owner) == javax.swing.JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
                }
                if (continuation.isActive) continuation.resumeWith(Result.success(result))
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(e))
            }
        }
    }
}
