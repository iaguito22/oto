package io.github.iaguito22.oto.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.LibraryCopies
import io.github.iaguito22.oto.LibraryVault
import io.github.iaguito22.oto.Prefs
import kotlinx.coroutines.launch
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.io.File

/** Copias de tus listas: guardar una en un archivo o recuperar lo que falte de una anterior. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LibraryCopiesSettings(prefs: Prefs, accent: Color) {
    val vault = prefs.vault ?: return
    val scope = rememberCoroutineScope()
    val copies = remember(prefs) { LibraryCopies(prefs, vault) }
    val state by copies.state.collectAsState()
    val notice by vault.notice.collectAsState()
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(open) { if (open) copies.refresh() }
    SettingFrame(MobileIcons.playlistAdd, accent) {
        Text("Copias de tus listas", style = OtoType.rowTitle)
        FadingText(notice ?: "Oto guarda una copia cada día en este ordenador, con tus listas y tus Me gusta. Guarda otra en un archivo si vas a cambiar de equipo.")
        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CopyPill("Guardar en un archivo", accent, !state.busy) {
                chooseCopyFile(save = true)?.let { f -> scope.launch { copies.export(f::writeText) } }
            }
            CopyPill(if (open) "Ocultar las copias" else "Recuperar…", null, true) { open = !open; copies.dismiss() }
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (state.entries.isEmpty()) Text("Aún no hay copias automáticas: la primera se hace poco después de abrir Oto.", style = OtoType.rowSub, color = Color.White.copy(alpha = .5f))
                state.entries.forEach { e ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = !state.busy) { scope.launch { copies.choose(e) } }.padding(horizontal = 8.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(LibraryCopies.title(e), style = OtoType.rowTitle, modifier = Modifier.weight(1f))
                        Text(LibraryCopies.summary(e.lists, e.songs, e.liked), style = OtoType.rowSub, color = Color.White.copy(alpha = .5f))
                    }
                }
                Box(Modifier.padding(top = 6.dp)) {
                    CopyPill("Elegir un archivo…", null, !state.busy) { chooseCopyFile(save = false)?.let { f -> scope.launch { copies.open(f) } } }
                }
            }
        }
        state.chosen?.let { c ->
            Text("Con ${c.label} recuperas ${c.back.describe()}. No se quita nada de lo que tienes ahora, y los Me gusta que quitaste siguen quitados.",
                style = OtoType.rowSub, color = Color.White.copy(alpha = .78f), modifier = Modifier.padding(top = 10.dp))
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CopyPill("Recuperar", accent, !state.busy) { scope.launch { copies.restore() } }
                CopyPill("Cancelar", null, !state.busy) { copies.dismiss() }
            }
        }
        state.message?.let { m ->
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m, style = OtoType.rowSub, color = Color.White.copy(alpha = .78f), modifier = Modifier.weight(1f, fill = false))
                if (state.undo != null) CopyPill("Deshacer", null, !state.busy) { scope.launch { copies.undo() } }
            }
        }
    }
}

@Composable
internal fun CopyPill(text: String, accent: Color?, enabled: Boolean, onClick: () -> Unit) {
    Text(text, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = Color.White,
        modifier = Modifier.graphicsLayer { alpha = if (enabled) 1f else .4f }.clip(CircleShape)
            .background(accent?.copy(alpha = .22f) ?: Color.White.copy(alpha = .06f))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp))
}

private fun chooseCopyFile(save: Boolean): File? {
    val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow as? Frame
    val dialog = FileDialog(owner, if (save) "Guardar una copia de tus listas" else "Elegir una copia de Oto", if (save) FileDialog.SAVE else FileDialog.LOAD)
    if (save) dialog.file = LibraryVault.fileName(System.currentTimeMillis())
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory, if (save && '.' !in name) "$name.json" else name)
}
