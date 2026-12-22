package io.github.iaguito22.oto.ui.menu

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.iaguito22.oto.LibraryCopies
import io.github.iaguito22.oto.LibraryVault
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space
import kotlinx.coroutines.launch
import java.io.File

/** Copias de tus listas: guardar una en un archivo o recuperar lo que falte de una anterior. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LibraryCopiesRow(app: OtoApp) {
    val vault = app.prefs.vault ?: return
    val c = Oto.colors
    val scope = rememberCoroutineScope()
    val copies = remember { LibraryCopies(app.prefs, vault) }
    val state by copies.state.collectAsStateWithLifecycle()
    val notice by vault.notice.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(open) { if (open) copies.refresh() }
    // En el ámbito de la app: salir de Ajustes mientras se escribe no deja el archivo a medias.
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) app.scope.launch {
            copies.export { text -> app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) } }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val tmp = File(app.cacheDir, "copia-elegida")
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { app.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } } }
                }
                copies.open(tmp)
            } finally { tmp.delete() }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        SettingRow(R.drawable.ic_library_music, "Copias de tus listas", notice ?: "Una cada día en este móvil, con tus listas y tus Me gusta", expanded = open) { open = !open; copies.dismiss() }
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 54.dp, end = Space.md, bottom = 10.dp)) {
                if (state.entries.isEmpty()) Text("Aún no hay copias automáticas: la primera se hace poco después de abrir Oto.", style = OtoType.rowSub, color = c.textMuted)
                state.entries.forEach { e ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.lg))
                            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), enabled = !state.busy) { scope.launch { copies.choose(e) } }
                            .padding(horizontal = Space.xs, vertical = 7.dp),
                    ) {
                        Text(LibraryCopies.title(e), style = OtoType.rowTitle, color = c.text)
                        Text(LibraryCopies.summary(e.lists, e.songs, e.liked), style = OtoType.rowSub, color = c.textMuted)
                    }
                }
                FlowRow(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Guardar en un archivo", true, !state.busy) { save.launch(LibraryVault.fileName(System.currentTimeMillis())) }
                    // Hay gestores de archivos que no reconocen el JSON por su tipo: se deja elegir cualquiera y se comprueba al leer.
                    Pill("Elegir un archivo", false, !state.busy) { pick.launch(arrayOf("*/*")) }
                }
                state.chosen?.let { chosen ->
                    Text("Con ${chosen.label} recuperas ${chosen.back.describe()}. No se quita nada de lo que tienes ahora, y los Me gusta que quitaste siguen quitados.",
                        style = OtoType.rowSub, color = c.text, modifier = Modifier.padding(top = Space.md))
                    Row(Modifier.padding(top = Space.sm)) {
                        Pill("Recuperar", true, !state.busy) { app.scope.launch { copies.restore() } }
                        Spacer(Modifier.width(8.dp))
                        Pill("Cancelar", false, !state.busy) { copies.dismiss() }
                    }
                }
                state.message?.let { Text(it, style = OtoType.rowSub, color = c.text, modifier = Modifier.padding(top = Space.md)) }
                if (state.undo != null) Row(Modifier.padding(top = Space.sm)) { Pill("Deshacer", false, !state.busy) { app.scope.launch { copies.undo() } } }
            }
        }
    }
}

@Composable
private fun Pill(text: String, main: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = Oto.colors
    Text(text, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = c.text,
        modifier = Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.4f }.clip(CircleShape)
            .background(if (main) c.accent.copy(alpha = 0.22f) else c.field)
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp))
}
