package io.github.iaguito22.oto.desktop.ui


import io.github.iaguito22.oto.ui.From
import io.github.iaguito22.oto.importer.fraction
import io.github.iaguito22.oto.importer.percent
import io.github.iaguito22.oto.importer.songsLabel
import io.github.iaguito22.oto.importer.etaLabel
import io.github.iaguito22.oto.importer.importedSummary
import io.github.iaguito22.oto.importer.missingSummary
import io.github.iaguito22.oto.importer.shownName
import io.github.iaguito22.oto.importer.detail
import io.github.iaguito22.oto.ui.rememberImportPicker
import io.github.iaguito22.oto.ui.rememberImportEstimate
import io.github.iaguito22.oto.ui.rememberImportRequest
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.importer.ImportSource
import io.github.iaguito22.oto.importer.ImportState
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.ui.ImportPicker
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

@Composable
internal fun ImportPane(
    importer: Importer,
    prefs: Prefs,
    palette: ArtworkPalette,
    onLists: () -> Unit,
    /** De YouTube Music (tu cuenta o un enlace) en vez de Spotify. */
    youtube: Boolean = false,
    picker: ImportPicker = rememberImportPicker(youtube),
    importState: ImportState = importer.state.collectAsState().value,
) {
    val playlists by prefs.playlists.collectAsState(initial = emptyList())
    val importedFromIds = remember(playlists) { playlists.mapNotNull { it.from }.toSet() }

    var linkText by remember { mutableStateOf("") }
    val requestImport = rememberImportRequest(importer, importedFromIds, picker::back)

    val step = when {
        importState is ImportState.Running -> 2
        importState is ImportState.Done -> 3
        picker.loaded != null -> 1
        else -> 0
    }

    Column(Modifier.fillMaxSize()) {
        when (step) {
            0 -> {
                // PASO 0: FUENTE (ENLACE O ARCHIVO)
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFloatingDockInset.current), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (youtube) item {
                        PaneCard(palette.secondary.copy(alpha = 0.2f)) {
                            Text("Tus listas de YouTube Music", style = OtoType.rowTitle, color = Color.White)
                            PaneText("Las tuyas, las que guardaste y «Música que te gusta», que se suma a tus Me gusta. Hace falta haber entrado con tu cuenta.")
                            MenuTabPill(if (picker.reading) "Leyendo tus listas…" else "Ver mis listas", true, palette.secondary) {
                                picker.fromAccount(prefs)
                            }
                            picker.error?.takeIf { it.from == From.Account }?.let { LoadNotice(it.problem, onRetry = picker::retry) }
                        }
                    }

                    item {
                        PaneCard(palette.primary.copy(alpha = 0.2f)) {
                            Text(if (youtube) "Una lista o un álbum por su enlace" else "Una lista o un álbum de Spotify", style = OtoType.rowTitle, color = Color.White)
                            PaneText(
                                if (youtube) "Pega el enlace de YouTube o YouTube Music (Compartir → Copiar enlace). Sin cuenta, solo las públicas y las no listadas. Para una canción suelta, pega su enlace en el buscador."
                                else "Pega su enlace público (Compartir → Copiar enlace). Sin sesión en Spotify, se leen hasta 100 canciones.",
                            )
                            val submitLink = { if (linkText.isNotBlank() && !picker.reading) picker.fromLink(linkText.trim()) }
                            PaneField(linkText, { linkText = it; picker.forgetError() }, if (youtube) "music.youtube.com/playlist?list=…" else "open.spotify.com/playlist/…", palette.primary, onSubmit = submitLink) {
                                MenuTabPill(if (picker.reading) "Leyendo…" else "Cargar enlace", true, palette.primary, submitLink)
                            }
                            picker.error?.takeIf { it.from == From.Link }?.let { LoadNotice(it.problem, onRetry = picker::retry) }
                        }
                    }

                    if (!youtube) item {
                        PaneCard(palette.secondary.copy(alpha = 0.2f)) {
                            Text("Todas tus listas (archivo oto-spotify.json)", style = OtoType.rowTitle, color = Color.White)
                            PaneText(
                                "1. En el navegador o en Spotify con la extensión «Exportar a Oto», descarga tu archivo oto-spotify.json.\n" +
                                "2. Selecciónalo aquí para importar todas tus listas privadas, públicas y «Canciones que te gustan».",
                            )
                            MenuTabPill("Elegir archivo oto-spotify.json…", true, palette.secondary) {
                                val fd = FileDialog(null as Frame?, "Seleccionar oto-spotify.json", FileDialog.LOAD)
                                fd.isVisible = true
                                val file = fd.file?.let { File(fd.directory, it) }
                                if (file != null && file.exists()) {
                                    picker.fromExport { file.readText() }
                                }
                            }
                            picker.error?.takeIf { it.from == From.File }?.let { LoadNotice(it.problem, onRetry = picker::retry) }
                        }
                    }
                }
            }

            1 -> {
                // PASO 1: ELEGIR QUÉ LISTAS TRAER (PICK)
                val lists = picker.loaded.orEmpty()
                val chosen = picker.chosen
                val estimate = rememberImportEstimate(picker)

                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Elige tus listas · ${lists.size}",
                            style = OtoType.label,
                            color = Color.White.copy(alpha = 0.62f),
                        )
                        MenuTabPill(if (picker.allPicked) "Ninguna" else "Todas", false, palette.primary, onClick = picker::toggleAll)
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(lists, key = { it.id }) { l ->
                            val isChecked = l.id in picker.picked
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RowShape)
                                    .background(if (isChecked) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.03f))
                                    .border(
                                        1.dp,
                                        if (isChecked) palette.primary.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.08f),
                                        RowShape,
                                    )
                                    .clickable { picker.toggle(l.id) }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                CheckMark(isChecked, palette.primary)

                                Column(Modifier.weight(1f)) {
                                    Text(
                                        l.shownName,
                                        style = OtoType.rowTitle,
                                        color = Color.White,
                                    )
                                    Text(l.detail(imported = l.id in importedFromIds), style = OtoType.rowSub, color = Color.White.copy(alpha = 0.62f))
                                }
                            }
                        }
                    }

                    // Barra inferior de confirmación
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp, bottom = LocalFloatingDockInset.current), // En «Una ventana» el dock flota encima.
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            val songs = if (chosen.isEmpty()) "Marca alguna lista" else estimate?.songs ?: "Contando…"
                            Text(songs, style = OtoType.rowTitle, color = Color.White)
                            if (estimate != null) Text(estimate.time, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.62f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MenuTabPill("Atrás", false, palette.secondary, onClick = picker::back)
                            MenuTabPill(
                                if (chosen.isEmpty()) "Marca alguna lista" else "Importar (${chosen.size})",
                                chosen.isNotEmpty(),
                                palette.primary,
                            ) {
                                if (chosen.isNotEmpty()) {
                                    requestImport(chosen)
                                }
                            }
                        }
                    }
                }
            }

            2 -> {
                // PASO 2: PROGRESO EN VIVO (RUNNING)
                val s = importState as? ImportState.Running
                if (s != null) {
                    val progressFrac by animateFloatAsState(
                        targetValue = s.fraction,
                        animationSpec = spring(dampingRatio = 1f, stiffness = 120f),
                        label = "desktopImportProgress",
                    )
                    Column(
                        // Centrado en lo que deja libre el dock; si la ventana es baja, se desplaza.
                        modifier = Modifier.fillMaxSize().padding(bottom = LocalFloatingDockInset.current)
                            .verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            (if (s.source == ImportSource.YouTube) "Leyendo de YouTube Music · " else "") + "Lista ${s.index + 1} de ${s.lists}",
                            style = OtoType.label,
                            color = palette.primary,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            s.list,
                            style = OtoType.title,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(24.dp))

                        // Barra de progreso
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.12f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progressFrac.coerceIn(0f, 1f))
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .background(palette.primary),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(s.songsLabel, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.75f))
                            val eta = s.etaLabel()?.let { if (it.startsWith("~")) "$it restantes" else it }
                            val right = listOfNotNull(s.percent?.let { "$it%" }, eta).joinToString(" · ")
                            Text(right, style = OtoType.rowSub, color = palette.primary)
                        }
                        if (s.missing > 0) {
                            Spacer(Modifier.height(4.dp))
                            Text("${s.missing} sin encontrar en YouTube Music", style = OtoType.rowSub, color = palette.secondary)
                        }
                        if (s.unreachable > 0) {
                            Spacer(Modifier.height(4.dp))
                            Text("${s.unreachable} sin buscar por la conexión", style = OtoType.rowSub, color = palette.secondary)
                        }
                        if (s.savedLists > 0) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "${s.savedLists} ${if (s.savedLists == 1) "lista ya guardada" else "listas ya guardadas"} en Tus listas — puedes empezar a escucharlas",
                                style = OtoType.rowSub,
                                color = palette.primary,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Spacer(Modifier.height(24.dp))
                        Text(
                            "Cada lista se guarda en cuanto acaba. Puedes salir de aquí y seguir oyendo música mientras tanto.",
                            style = OtoType.rowSub,
                            color = Color.White.copy(alpha = 0.62f),
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (s.savedLists > 0) {
                                MenuTabPill("Ver Tus listas", true, palette.primary) { onLists() }
                            }
                            MenuTabPill("Parar importación", false, palette.secondary) {
                                importer.stop()
                            }
                        }
                    }
                }
            }

            3 -> {
                // PASO 3: RESUMEN FINAL (DONE)
                val s = importState as? ImportState.Done
                if (s != null) {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFloatingDockInset.current), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        item {
                            PaneCard(palette.primary.copy(alpha = 0.3f), padding = 20.dp) {
                                Text(
                                    if (s.stopped) "Importación detenida" else if (s.failed.isNotEmpty()) "Importación incompleta" else "Todo listo",
                                    style = OtoType.section,
                                    color = Color.White,
                                )
                                Text(
                                    importedSummary(s) +
                                        if (s.failed.isNotEmpty() || s.stopped) "" else if (s.missing.isEmpty()) " No faltó ninguna canción."
                                        else missingSummary(s.missing.size),
                                    style = OtoType.rowSub,
                                    color = Color.White.copy(alpha = 0.62f),
                                )
                                if (s.failed.isNotEmpty()) {
                                    Text(io.github.iaguito22.oto.importer.importFailure(s), style = OtoType.rowSub, color = Color.White)
                                    MenuTabPill("Reintentar las fallidas", true, palette.primary) { importer.retry() }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    MenuTabPill("Ir a tu música", true, palette.primary) {
                                        importer.dismiss()
                                        onLists()
                                    }
                                    MenuTabPill("Importar más", false, palette.secondary) {
                                        importer.dismiss()
                                    }
                                }
                            }
                        }

                        if (s.missing.isNotEmpty()) {
                            item {
                                Text(
                                    "Sin encontrar · ${s.missing.size}",
                                    style = OtoType.label,
                                    color = Color.White.copy(alpha = 0.62f),
                                )
                            }
                            items(s.missing) { m ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.White.copy(alpha = 0.03f))
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                ) {
                                    Text(m.track.title, style = OtoType.rowTitle, color = Color.White)
                                    Text("${m.track.artists.joinToString()} · ${m.list}", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.62f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
