package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.desktop.playback.CustomMixController
import io.github.iaguito22.oto.desktop.playback.CustomMixUiState
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.desktop.playback.SavedCustomMix
import io.github.iaguito22.oto.desktop.playback.StudioLoadedTrack
import io.github.iaguito22.oto.desktop.playback.StudioMonitorMode
import io.github.iaguito22.oto.desktop.playback.StudioSongOption
import io.github.iaguito22.oto.dj.CustomFilterMode
import io.github.iaguito22.oto.dj.CustomMixRecipe
import io.github.iaguito22.oto.dj.CustomTempoMode
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.StemTransitionRole
import io.github.iaguito22.oto.dj.stems.StemModelState
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private enum class StudioTab(val label: String) {
    Timeline("Modo y tiempo"),
    Tempo("Tempo y fase"),
    Stems("Stems IA y niveles"),
    Eq("EQ 3 bandas"),
    Fx("Filtros, eco y FX"),
    Save("Justificar y guardar"),
}

private val STUDIO_TAGS = listOf(
    "Mezcla top",
    "Para DJ ADHD",
    "Para DJ Club",
    "Referencia de blend",
    "Referencia de stems",
    "Transición creativa",
)

private val ENGINE_STYLES = listOf(
    DjBridgeStyle.BeatMatchLongMix,
    DjBridgeStyle.ClubMashup,
    DjBridgeStyle.VocalCarryover,
    DjBridgeStyle.DropSwap,
    DjBridgeStyle.FilterEcho,
    DjBridgeStyle.SmartFade,
    DjBridgeStyle.OutroLoopMix,
    DjBridgeStyle.EnergyDropCut,
    DjBridgeStyle.BrakeCut,
    DjBridgeStyle.WashOutFade,
    DjBridgeStyle.OutroTail,
)

/**
 * Estudio de mezclas custom para PC: permite crear, preescuchar, justificar y exportar mezclas
 * con todas las herramientas del motor DJ (timelines, compases, letras, tempo dual/manual, stems IA,
 * mezclador 4 canales, EQ 3 bandas progresivo, filtros SVF, eco ping-pong, reverb, bucle y freno de vinilo).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CustomMixStudio(
    player: DesktopPlayerConnection,
    palette: ArtworkPalette,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val controller = remember(player) { CustomMixController(player, scope) }
    DisposableEffect(controller) { onDispose { controller.dispose() } }

    val ui by controller.ui.collectAsState()
    val stemState by player.stemModelState.collectAsState()
    val accent = palette.primary
    val onAccent = if (accent.luminance() > 0.55f) Color(0xFF101010) else Color.White

    var activeTab by remember { mutableStateOf(StudioTab.Timeline) }
    var pickingSlot by remember { mutableStateOf<Boolean?>(null) } // true = A, false = B
    var pickerQuery by remember { mutableStateOf("") }
    var showSaved by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Cabecera + Barra de escucha EN VIVO SIEMPRE FIJA ARRIBA (nunca se pierde al hacer scroll)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.05f)).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StudioIconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Volver al DJ", Color.White.copy(alpha = 0.08f), Color.White) {
                controller.stopPreview()
                onBack()
            }
            Column(Modifier.weight(1f)) {
                Text("Estudio de mezclas custom", style = OtoType.section, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    ui.errorMessage ?: ui.statusMessage,
                    style = OtoType.rowSub,
                    color = if (ui.errorMessage != null) Danger else Color.White.copy(alpha = 0.65f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StudioSmallPill(
                label = "Guardadas (${ui.savedMixes.size})",
                selected = showSaved,
                accent = accent,
            ) { showSaved = !showSaved }
            StudioIconBtn(Icons.Rounded.FolderOpen, "Abrir carpeta custom-mixes", Color.White.copy(alpha = 0.08f), Color.White) {
                controller.openMixesFolder()
            }
        }

        PreviewTransportBar(
            ui = ui,
            accent = accent,
            onAccent = onAccent,
            onPlayPause = { controller.playOrRender() },
            onForceRender = { controller.renderAndPlay(autoPlay = true, preservePlayhead = false) },
            onToggleLoop = { controller.setLoopEnabled(!ui.loopEnabled) },
            onToggleLive = { controller.setLiveAutoUpdate(!ui.liveAutoUpdate) },
            onMonitorMode = { controller.setMonitorMode(it) },
            onVolume = { controller.setPreviewVolume(it) },
            onLoadAutoNormal = { controller.applyOtoAutoPlan(DjMode.Club) },
            onLoadAutoAdhd = { controller.applyOtoAutoPlan(DjMode.Adhd) },
            onSeek = { ms -> controller.seekPreview(ms) },
        )

        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 36.dp + LocalFloatingDockInset.current),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Lista plegable de mezclas guardadas
            if (showSaved) {
                item {
                    SavedMixesPanel(
                        mixes = ui.savedMixes,
                        accent = accent,
                        onLoad = {
                            controller.loadSavedMix(it)
                            showSaved = false
                            onToast("Cargada «${it.recipe.name}»")
                        },
                        onDelete = { controller.deleteSavedMix(it) },
                    )
                }
            }

            // Selector rápido de canción para Pista A o B (si está abierto)
            pickingSlot?.let { isA ->
                item {
                    SongPickerCard(
                        slotLabel = if (isA) "Elegir Pista A (saliente)" else "Elegir Pista B (entrante)",
                        query = pickerQuery,
                        searching = ui.searching,
                        quickOptions = ui.quickOptions,
                        searchResults = ui.searchResults,
                        accent = accent,
                        onQueryChange = {
                            pickerQuery = it
                            controller.searchSongs(it)
                        },
                        onSelect = { opt ->
                            controller.loadTrack(isA, opt.id, opt.title, opt.artist, opt.durationSec)
                            pickingSlot = null
                            pickerQuery = ""
                        },
                        onClose = {
                            pickingSlot = null
                            pickerQuery = ""
                        },
                    )
                }
            }

            // Decks A y B (en paralelo si cabe, apilados si ventana estrecha)
            item {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val wide = maxWidth >= 780.dp
                    if (wide) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            DeckCard(
                                label = "Pista A (saliente)",
                                track = ui.trackA,
                                loading = ui.loadingA,
                                cueMs = ui.recipe.cueOutStartMs,
                                spanMs = ui.recipe.transitionDurationMs,
                                isTrackA = true,
                                accent = accent,
                                modifier = Modifier.weight(1f),
                                onPick = {
                                    controller.refreshQuickOptions()
                                    pickingSlot = true
                                },
                                onCueChange = { ms -> controller.updateRecipe { it.copy(cueOutStartMs = ms) } },
                                onAudition = { controller.auditionTrackAt(true, ui.recipe.cueOutStartMs) },
                            )
                            DeckCard(
                                label = "Pista B (entrante)",
                                track = ui.trackB,
                                loading = ui.loadingB,
                                cueMs = ui.recipe.entryInMs,
                                spanMs = ui.recipe.transitionDurationMs,
                                isTrackA = false,
                                accent = accent,
                                modifier = Modifier.weight(1f),
                                onPick = {
                                    controller.refreshQuickOptions()
                                    pickingSlot = false
                                },
                                onCueChange = { ms -> controller.updateRecipe { it.copy(entryInMs = ms) } },
                                onAudition = { controller.auditionTrackAt(false, ui.recipe.entryInMs) },
                            )
                        }
                    } else {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            DeckCard(
                                label = "Pista A (saliente)",
                                track = ui.trackA,
                                loading = ui.loadingA,
                                cueMs = ui.recipe.cueOutStartMs,
                                spanMs = ui.recipe.transitionDurationMs,
                                isTrackA = true,
                                accent = accent,
                                modifier = Modifier.fillMaxWidth(),
                                onPick = {
                                    controller.refreshQuickOptions()
                                    pickingSlot = true
                                },
                                onCueChange = { ms -> controller.updateRecipe { it.copy(cueOutStartMs = ms) } },
                                onAudition = { controller.auditionTrackAt(true, ui.recipe.cueOutStartMs) },
                            )
                            DeckCard(
                                label = "Pista B (entrante)",
                                track = ui.trackB,
                                loading = ui.loadingB,
                                cueMs = ui.recipe.entryInMs,
                                spanMs = ui.recipe.transitionDurationMs,
                                isTrackA = false,
                                accent = accent,
                                modifier = Modifier.fillMaxWidth(),
                                onPick = {
                                    controller.refreshQuickOptions()
                                    pickingSlot = false
                                },
                                onCueChange = { ms -> controller.updateRecipe { it.copy(entryInMs = ms) } },
                                onAudition = { controller.auditionTrackAt(false, ui.recipe.entryInMs) },
                            )
                        }
                    }
                }
            }

            // Pestañas de herramientas
            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StudioTab.entries.forEach { tab ->
                        StudioSmallPill(tab.label, activeTab == tab, accent) { activeTab = tab }
                    }
                }
            }

            // Panel activo de herramientas
            item {
                val r = ui.recipe
                val upd: ((CustomMixRecipe) -> CustomMixRecipe) -> Unit = { controller.updateRecipe(affectsAudio = true, transform = it) }
                val updMeta: ((CustomMixRecipe) -> CustomMixRecipe) -> Unit = { controller.updateRecipe(affectsAudio = false, transform = it) }
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.045f))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (activeTab) {
                        StudioTab.Timeline -> TimelineAndModeSection(r, accent, upd)
                        StudioTab.Tempo -> TempoAndPhaseSection(r, accent, upd)
                        StudioTab.Stems -> StemsAndLevelsSection(r, stemState, accent, upd, onDownloadModel = { player.downloadStemModel() })
                        StudioTab.Eq -> EqSection(r, accent, upd)
                        StudioTab.Fx -> FxSection(r, accent, upd)
                        StudioTab.Save -> SaveAndJustifySection(
                            recipe = r,
                            hasRendered = ui.rendered != null,
                            accent = accent,
                            onAccent = onAccent,
                            onUpdate = updMeta,
                            onSave = {
                                controller.saveCurrentMix { path ->
                                    onToast("Mezcla guardada en $path")
                                }
                            },
                            onCopyJson = {
                                if (controller.copyRecipeJsonToClipboard()) onToast("Receta JSON copiada")
                            },
                            onOpenFolder = { controller.openMixesFolder() },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeckCard(
    label: String,
    track: StudioLoadedTrack?,
    loading: Boolean,
    cueMs: Long,
    spanMs: Long,
    isTrackA: Boolean,
    accent: Color,
    modifier: Modifier,
    onPick: () -> Unit,
    onCueChange: (Long) -> Unit,
    onAudition: () -> Unit,
) {
    val durMs = (track?.metrics?.durationMs ?: 180_000L).coerceAtLeast(1_000L)
    val bpm = track?.metrics?.bpm?.takeIf { it > 20.0 } ?: 120.0
    val beatMs = (60_000.0 / bpm).roundToLong().coerceIn(250L, 1_200L)
    val barMs = beatMs * 4L

    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(label, style = OtoType.rowSub.copy(fontWeight = FontWeight.SemiBold), color = accent)
                Text(
                    track?.let { "${it.title} — ${it.artist}" } ?: "Sin canción cargada",
                    style = OtoType.rowTitle,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (loading) {
                CircularProgressIndicator(Modifier.size(18.dp), color = accent, strokeWidth = 2.dp)
            }
            StudioSmallPill("Elegir", false, accent, onPick)
        }

        if (track != null) {
            val info = buildString {
                append("${"%.1f".format(track.metrics.bpm ?: 0.0)} BPM")
                if (track.metrics.camelot.isNotBlank()) append(" · ${track.metrics.camelot}")
                append(" · ${"%.1f".format(track.metrics.integratedLufs)} LUFS")
                append(" · ${formatStudioTimeMs(durMs)}")
            }
            Text(info, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.62f))

            // Mapa de energía interactivo + estribillos marcados + cursor del cue
            EnergyTimelineBar(
                track = track,
                cueMs = cueMs,
                spanMs = spanMs,
                accent = accent,
                onSeek = { ms -> onCueChange(ms.coerceIn(0L, max(0L, durMs - 1_000L))) },
            )

            // Controles finos de tiempo (compás, beat, 50 ms) y botón de escucha puntual
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${if (isTrackA) "Cue salida" else "Entrada"}: ${formatStudioTimeMs(cueMs)}",
                    style = OtoType.rowTitle.copy(fontSize = 13.sp),
                    color = Color.White,
                )
                StudioSmallPill("Oír 4 s aquí", false, accent, onAudition)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                fun nudge(delta: Long) = onCueChange((cueMs + delta).coerceIn(0L, max(0L, durMs - 1_000L)))
                StudioNudgeChip("-4c") { nudge(-barMs * 4L) }
                StudioNudgeChip("-1c") { nudge(-barMs) }
                StudioNudgeChip("-1b") { nudge(-beatMs) }
                StudioNudgeChip("-50ms") { nudge(-50L) }
                StudioNudgeChip("+50ms") { nudge(50L) }
                StudioNudgeChip("+1b") { nudge(beatMs) }
                StudioNudgeChip("+1c") { nudge(barMs) }
                StudioNudgeChip("+4c") { nudge(barMs * 4L) }
            }

            // Atajos de secciones / estribillos / líneas de letra cercanas al cursor
            if (track.sections.isNotEmpty()) {
                Text("Secciones detectadas (pulsa para saltar):", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.52f))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    track.sections.take(8).forEachIndexed { idx, s ->
                        val tag = if (s.isChorus) "Estrib. ${formatStudioTimeMs(s.startMs)}" else "Parte ${idx + 1} ${formatStudioTimeMs(s.startMs)}"
                        val target = if (isTrackA) (s.endMs + 400L).coerceAtMost(durMs - 1_000L) else (s.startMs - 180L).coerceAtLeast(0L)
                        StudioSmallPill(
                            label = if (isTrackA && s.isChorus) "Fin estrib. ${formatStudioTimeMs(s.endMs)}" else tag,
                            selected = s.isChorus,
                            accent = accent,
                        ) { onCueChange(target) }
                    }
                }
            }
            val nearbyLines = remember(track.lyrics, cueMs) {
                track.lyrics?.lines?.filter { it.start in (cueMs - 8_000L)..(cueMs + 14_000L) }?.take(4).orEmpty()
            }
            if (nearbyLines.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Letra cerca del punto (pulsa para clavar):", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.50f))
                    nearbyLines.forEach { line ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.04f))
                                .clickable { onCueChange((line.start - 180L).coerceAtLeast(0L)) }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(formatStudioTimeMs(line.start), style = OtoType.rowSub, color = accent)
                            Text(line.text.trim(), style = OtoType.rowSub, color = Color.White.copy(alpha = 0.82f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EnergyTimelineBar(
    track: StudioLoadedTrack,
    cueMs: Long,
    spanMs: Long,
    accent: Color,
    onSeek: (Long) -> Unit,
) {
    val durMs = track.metrics.durationMs.coerceAtLeast(1_000L)
    val bars = track.metrics.bars
    val sections = track.sections
    Canvas(
        Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(10.dp))
            .background(Color(0x33000000))
            .pointerInput(durMs) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeek((frac * durMs).roundToLong())
                }
            },
    ) {
        val w = size.width
        val h = size.height
        // Resaltar estribillos detectados en el fondo
        for (s in sections) {
            if (!s.isChorus) continue
            val x0 = (s.startMs.toFloat() / durMs) * w
            val x1 = (s.endMs.toFloat() / durMs) * w
            drawRect(accent.copy(alpha = 0.16f), topLeft = Offset(x0, 0f), size = Size(max(2f, x1 - x0), h))
        }
        // Dibujar barras de energía
        if (bars.isNotEmpty()) {
            val step = max(1, bars.size / 96)
            val count = (bars.size + step - 1) / step
            val barW = max(1.5f, w / count.coerceAtLeast(1) - 1f)
            var idx = 0
            var bi = 0
            while (bi < bars.size) {
                val b = bars[bi]
                val norm = ((b.lufs + 26.0) / 20.0).coerceIn(0.08, 1.0).toFloat()
                val bh = norm * (h * 0.78f)
                val x = (idx.toFloat() / count.coerceAtLeast(1)) * w
                val col = if (b.vocalRatio > 0.35 || b.vocalPresence > 0.35) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.25f)
                drawRoundRect(col, topLeft = Offset(x, h - bh), size = Size(barW, bh), cornerRadius = CornerRadius(2f, 2f))
                bi += step
                idx++
            }
        }
        // Ventana de transición seleccionada
        val cx = (cueMs.toFloat() / durMs) * w
        val cw = ((spanMs.toFloat() / durMs) * w).coerceAtLeast(4f)
        drawRect(accent.copy(alpha = 0.30f), topLeft = Offset(cx, 0f), size = Size(min(cw, w - cx), h))
        drawLine(accent, Offset(cx, 0f), Offset(cx, h), strokeWidth = 3f)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreviewTransportBar(
    ui: CustomMixUiState,
    accent: Color,
    onAccent: Color,
    onPlayPause: () -> Unit,
    onForceRender: () -> Unit,
    onToggleLoop: () -> Unit,
    onToggleLive: () -> Unit,
    onMonitorMode: (StudioMonitorMode) -> Unit,
    onVolume: (Float) -> Unit,
    onLoadAutoNormal: () -> Unit,
    onLoadAutoAdhd: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    val canPlay = ui.trackA != null && ui.trackB != null
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xE6141414))
            .border(1.dp, accent.copy(alpha = if (ui.previewPlaying) 0.55f else 0.28f), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Botón principal: Escuchar mezcla / Pausar
            Row(
                Modifier.clip(CircleShape).background(if (!canPlay) accent.copy(alpha = 0.30f) else accent)
                    .clickable(enabled = canPlay, onClick = onPlayPause)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (ui.rendering && !ui.previewPlaying) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = onAccent, strokeWidth = 2.dp)
                } else {
                    Icon(
                        if (ui.previewPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        null,
                        Modifier.size(18.dp),
                        tint = onAccent,
                    )
                }
                Text(
                    when {
                        ui.previewPlaying -> "Pausar mezcla"
                        ui.rendering -> "Preparando…"
                        else -> "Escuchar mezcla"
                    },
                    style = OtoType.rowTitle,
                    color = onAccent,
                )
            }
            StudioSmallPill(if (ui.loopEnabled) "Bucle ON" else "Bucle OFF", ui.loopEnabled, accent, onToggleLoop)
            StudioSmallPill(if (ui.liveAutoUpdate) "En vivo ON" else "En vivo OFF", ui.liveAutoUpdate, accent, onToggleLive)
            StudioMonitorMode.entries.forEach { m ->
                StudioSmallPill(m.label, ui.monitorMode == m, accent) { onMonitorMode(m) }
            }
            if (!ui.liveAutoUpdate) {
                StudioSmallPill("Re-renderizar", false, accent, onForceRender)
            }
            StudioSmallPill("Plan Oto", false, accent, onLoadAutoNormal)
            StudioSmallPill("Plan rápido", false, accent, onLoadAutoAdhd)
        }

        val bridge = ui.rendered
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (bridge != null) {
                val total = bridge.totalMs.coerceAtLeast(1L)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Canvas(
                        Modifier.fillMaxWidth().height(24.dp).clip(RoundedCornerShape(8.dp))
                            .background(Color(0x44000000))
                            .pointerInput(total) {
                                detectTapGestures { off ->
                                    val frac = (off.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    onSeek((frac * total).roundToLong())
                                }
                            },
                    ) {
                        val preX = (bridge.preRollMs.toFloat() / total) * size.width
                        val dryBX = (bridge.dryBStartOffsetMs.toFloat() / total) * size.width
                        drawRect(Color.White.copy(alpha = 0.08f), Offset(0f, 0f), Size(preX, size.height))
                        drawRect(accent.copy(alpha = 0.30f), Offset(preX, 0f), Size(max(2f, dryBX - preX), size.height))
                        drawRect(Color.White.copy(alpha = 0.14f), Offset(dryBX, 0f), Size(max(0f, size.width - dryBX), size.height))
                        val playX = (ui.previewPositionMs.toFloat() / total) * size.width
                        drawLine(Color.White, Offset(playX, 0f), Offset(playX, size.height), strokeWidth = 3f)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            "${formatStudioTimeMs(ui.previewPositionMs)} / ${formatStudioTimeMs(total)} · ${if (ui.rendering) "actualizando en vivo…" else "pulsa la barra para saltar"}",
                            style = OtoType.rowSub,
                            color = Color.White.copy(alpha = 0.65f),
                        )
                    }
                }
                StudioSmallPill("Ir al cruce", false, accent) { onSeek((bridge.preRollMs - 800L).coerceAtLeast(0L)) }
            } else {
                Text(
                    if (canPlay) "Pulsa «Escuchar mezcla» para oírla en bucle mientras ajustas los controles." else "Carga Pista A y Pista B para escuchar la mezcla.",
                    style = OtoType.rowSub,
                    color = Color.White.copy(alpha = 0.6f),
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.width(120.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Vol", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.6f))
                Slider(
                    value = ui.previewVolume,
                    onValueChange = onVolume,
                    valueRange = 0f..1.2f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = Color.White.copy(alpha = 0.18f)),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimelineAndModeSection(r: CustomMixRecipe, accent: Color, upd: ((CustomMixRecipe) -> CustomMixRecipe) -> Unit) {
    Text("Modo de mezcla", style = OtoType.rowTitle, color = Color.White)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StudioSmallPill("Consola libre (control total)", r.manualConsole, accent) { upd { it.copy(manualConsole = true) } }
        StudioSmallPill("Motor de estilo de Oto", !r.manualConsole, accent) { upd { it.copy(manualConsole = false) } }
    }
    if (!r.manualConsole) {
        Text("Estilo del motor", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.65f))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ENGINE_STYLES.forEach { st ->
                StudioSmallPill(st.label, r.engineStyleId == st.id, accent) {
                    upd { it.copy(engineStyleId = st.id) }
                }
            }
        }
        Text("Rol de Stems IA (para ClubMashup / VocalCarryover)", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.65f))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            StemTransitionRole.entries.forEach { role ->
                val label = when (role) {
                    StemTransitionRole.None -> "Automático / Sin rol"
                    StemTransitionRole.CarryVocalsAOverB -> "Acapella A + Beat B"
                    StemTransitionRole.EntryVocalsBOverA -> "Voz B entrando sobre Beat A"
                    StemTransitionRole.MashupVocalsAOnB -> "Mashup Voz A sobre Base B"
                    StemTransitionRole.MashupVocalsBOnA -> "Mashup inverso Voz B sobre Base A"
                    StemTransitionRole.VocalEchoThrowA -> "Vocal Echo Throw A"
                    StemTransitionRole.VocalLoopAOverB -> "Bucle vocal A al pulso de B"
                }
                StudioSmallPill(label, r.stemRoleName == role.name, accent) {
                    upd { it.copy(stemRoleName = role.name, useStems = role != StemTransitionRole.None || it.useStems) }
                }
            }
        }
    }

    val beatMs = 60_000.0 / (r.bpmA.takeIf { it > 20.0 } ?: 120.0)
    Text("Duración del cruce (o atajos en compases)", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.65f))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(2, 4, 6, 8, 12).forEach { bars ->
            val ms = (bars * 4.0 * beatMs).roundToLong().coerceIn(1_500L, 24_000L)
            StudioSmallPill("$bars comp. (${"%.1f".format(ms / 1000.0)} s)", kotlin.math.abs(r.transitionDurationMs - ms) < 300L, accent) {
                upd { it.copy(transitionDurationMs = ms) }
            }
        }
    }
    StudioSlider("Duración del cruce", r.transitionDurationMs / 1000f, 1.5f..24f, accent, { "${"%.1f".format(it)} s" }) { v ->
        upd { it.copy(transitionDurationMs = (v * 1000f).roundToLong()) }
    }
    StudioSlider("Pre-roll A (antes del cruce)", r.preRollMs / 1000f, 1.5f..10f, accent, { "${"%.1f".format(it)} s" }) { v ->
        upd { it.copy(preRollMs = (v * 1000f).roundToLong()) }
    }
    StudioSlider("Post-roll B (después del cruce)", r.postRollMs / 1000f, 1.5f..10f, accent, { "${"%.1f".format(it)} s" }) { v ->
        upd { it.copy(postRollMs = (v * 1000f).roundToLong()) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TempoAndPhaseSection(r: CustomMixRecipe, accent: Color, upd: ((CustomMixRecipe) -> CustomMixRecipe) -> Unit) {
    val (rA, rB) = r.effectiveRatios()
    Text(
        "Sincronía de tempo · Efectivo: A ${"%.3f".format(rA)}× (${"%.1f".format(r.bpmA * rA)} BPM) · B ${"%.3f".format(rB)}× (${"%.1f".format(r.bpmB * rB)} BPM)",
        style = OtoType.rowSub,
        color = Color.White.copy(alpha = 0.72f),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CustomTempoMode.entries.forEach { m ->
            StudioSmallPill(m.label, r.tempoMode == m, accent) { upd { it.copy(tempoMode = m) } }
        }
    }
    if (r.tempoMode == CustomTempoMode.Manual) {
        StudioSlider("Velocidad Pista A", r.manualRatioA.toFloat(), 0.85f..1.15f, accent, { "${"%.3f".format(it)}×" }) { v ->
            upd { it.copy(manualRatioA = v.toDouble()) }
        }
        StudioSlider("Velocidad Pista B", r.manualRatioB.toFloat(), 0.85f..1.15f, accent, { "${"%.3f".format(it)}×" }) { v ->
            upd { it.copy(manualRatioB = v.toDouble()) }
        }
    }
    StudioSlider("Ajuste fino de fase / bombo B (kickShift)", r.kickShiftMs.toFloat(), -500f..500f, accent, { "${it.roundToInt()} ms" }) { v ->
        upd { it.copy(kickShiftMs = v.toDouble()) }
    }
    StudioToggleRow("Planeo suave de vuelta a 1× tras el cruce", r.returnGlide, accent) {
        upd { it.copy(returnGlide = !it.returnGlide) }
    }
}

@Composable
private fun StemsAndLevelsSection(
    r: CustomMixRecipe,
    stemState: StemModelState,
    accent: Color,
    upd: ((CustomMixRecipe) -> CustomMixRecipe) -> Unit,
    onDownloadModel: () -> Unit,
) {
    val modelReady = stemState is StemModelState.Ready
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Separación de Stems IA (ONNX MDX-Net)", style = OtoType.rowTitle, color = Color.White)
            val sub = when (stemState) {
                is StemModelState.Ready -> "Modelo listo en local (Voz + Instrumental independientes)"
                is StemModelState.Downloading -> "Descargando modelo (${(stemState.progress * 100).roundToInt()} %)…"
                is StemModelState.Error -> "Error: ${stemState.message}"
                StemModelState.NotInstalled -> "Modelo no descargado (~64 MB)"
            }
            Text(sub, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.6f))
        }
        if (!modelReady && stemState !is StemModelState.Downloading) {
            StudioSmallPill("Descargar modelo", true, accent, onDownloadModel)
        }
        Switch(
            checked = r.useStems,
            onCheckedChange = { on -> upd { it.copy(useStems = on) } },
            colors = SwitchDefaults.colors(checkedThumbColor = accent, checkedTrackColor = accent.copy(alpha = 0.35f)),
        )
    }

    StudioToggleRow("Auto-nivelar volumen (LUFS a -14,5 dB)", r.autoLevelLufs, accent) {
        upd { it.copy(autoLevelLufs = !it.autoLevelLufs) }
    }
    StudioSlider("Ganancia Pista A", r.gainADb, -9f..6f, accent, { "${"%+.1f".format(it)} dB" }) { v -> upd { it.copy(gainADb = v) } }
    StudioSlider("Ganancia Pista B", r.gainBDb, -9f..6f, accent, { "${"%+.1f".format(it)} dB" }) { v -> upd { it.copy(gainBDb = v) } }

    if (r.manualConsole) {
        Text("Mezclador independiente de 4 canales (Consola libre)", style = OtoType.rowTitle, color = accent)
        if (r.useStems) {
            StudioSlider("Voz A · Nivel", r.aVocGain, 0f..1.5f, accent, { "${(it * 100).roundToInt()} %" }) { v -> upd { it.copy(aVocGain = v) } }
            StudioSlider("Voz A · Empieza a bajar", r.aVocFadeStart, 0f..0.95f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
                upd { it.copy(aVocFadeStart = v, aVocFadeEnd = max(it.aVocFadeEnd, v + 0.03f).coerceAtMost(1f)) }
            }
            StudioSlider("Voz A · Termina de bajar", r.aVocFadeEnd, 0.05f..1f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
                upd { it.copy(aVocFadeEnd = v, aVocFadeStart = min(it.aVocFadeStart, v - 0.03f).coerceAtLeast(0f)) }
            }
        }
        StudioSlider("Instrumental A · Nivel", r.aInstGain, 0f..1.5f, accent, { "${(it * 100).roundToInt()} %" }) { v -> upd { it.copy(aInstGain = v) } }
        StudioSlider("Instrumental A · Baja desde", r.aInstFadeStart, 0f..0.95f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
            upd { it.copy(aInstFadeStart = v, aInstFadeEnd = max(it.aInstFadeEnd, v + 0.03f).coerceAtMost(1f)) }
        }
        StudioSlider("Instrumental A · Baja hasta", r.aInstFadeEnd, 0.05f..1f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
            upd { it.copy(aInstFadeEnd = v, aInstFadeStart = min(it.aInstFadeStart, v - 0.03f).coerceAtLeast(0f)) }
        }
        if (r.useStems) {
            StudioSlider("Voz B · Nivel", r.bVocGain, 0f..1.5f, accent, { "${(it * 100).roundToInt()} %" }) { v -> upd { it.copy(bVocGain = v) } }
            StudioSlider("Voz B · Entra desde", r.bVocFadeStart, 0f..0.95f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
                upd { it.copy(bVocFadeStart = v, bVocFadeEnd = max(it.bVocFadeEnd, v + 0.03f).coerceAtMost(1f)) }
            }
            StudioSlider("Voz B · Al 100 % en", r.bVocFadeEnd, 0.05f..1f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
                upd { it.copy(bVocFadeEnd = v, bVocFadeStart = min(it.bVocFadeStart, v - 0.03f).coerceAtLeast(0f)) }
            }
        }
        StudioSlider("Instrumental B · Nivel", r.bInstGain, 0f..1.5f, accent, { "${(it * 100).roundToInt()} %" }) { v -> upd { it.copy(bInstGain = v) } }
        StudioSlider("Instrumental B · Entra desde", r.bInstFadeStart, 0f..0.95f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
            upd { it.copy(bInstFadeStart = v, bInstFadeEnd = max(it.bInstFadeEnd, v + 0.03f).coerceAtMost(1f)) }
        }
        StudioSlider("Instrumental B · Al 100 % en", r.bInstFadeEnd, 0.05f..1f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
            upd { it.copy(bInstFadeEnd = v, bInstFadeStart = min(it.bInstFadeStart, v - 0.03f).coerceAtLeast(0f)) }
        }
    }
}

@Composable
private fun EqSection(r: CustomMixRecipe, accent: Color, upd: ((CustomMixRecipe) -> CustomMixRecipe) -> Unit) {
    Text("EQ 3 bandas progresivo (Graves 160 Hz · Medios · Agudos 2,6 kHz)", style = OtoType.rowTitle, color = Color.White)
    StudioSlider("Punto central de Bass Swap (Graves)", r.bassSwapCenter, 0.10f..0.90f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
        upd { it.copy(bassSwapCenter = v) }
    }
    StudioSlider("Ancho del Bass Swap (seco ↔ blend)", r.bassSwapWidth, 0.02f..0.45f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
        upd { it.copy(bassSwapWidth = v) }
    }
    StudioSlider("Blend Medios · Inicio", r.midBlendStart, 0f..0.90f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
        upd { it.copy(midBlendStart = v, midBlendEnd = max(it.midBlendEnd, v + 0.05f).coerceAtMost(1f)) }
    }
    StudioSlider("Blend Medios · Fin", r.midBlendEnd, 0.08f..1f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
        upd { it.copy(midBlendEnd = v, midBlendStart = min(it.midBlendStart, v - 0.05f).coerceAtLeast(0f)) }
    }
    StudioSlider("Blend Agudos · Inicio", r.highBlendStart, 0f..0.90f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
        upd { it.copy(highBlendStart = v, highBlendEnd = max(it.highBlendEnd, v + 0.05f).coerceAtMost(1f)) }
    }
    StudioSlider("Blend Agudos · Fin", r.highBlendEnd, 0.08f..1f, accent, { "${(it * 100).roundToInt()} %" }) { v ->
        upd { it.copy(highBlendEnd = v, highBlendStart = min(it.highBlendStart, v - 0.05f).coerceAtLeast(0f)) }
    }
    StudioSlider("Hueco vocal en medios de la base (Vocal Pocket)", r.vocalPocketDb, -6f..0f, accent, { "${"%.1f".format(it)} dB" }) { v ->
        upd { it.copy(vocalPocketDb = v) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FxSection(r: CustomMixRecipe, accent: Color, upd: ((CustomMixRecipe) -> CustomMixRecipe) -> Unit) {
    Text("Filtro de barrido Pista A", style = OtoType.rowTitle, color = Color.White)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CustomFilterMode.entries.forEach { m ->
            StudioSmallPill(m.label, r.filterAMode == m, accent) { upd { it.copy(filterAMode = m) } }
        }
    }
    if (r.filterAMode != CustomFilterMode.Off) {
        StudioSlider("Filtro A · Inicio Hz", r.filterAStartHz, 35f..14_000f, accent, { "${it.roundToInt()} Hz" }) { v -> upd { it.copy(filterAStartHz = v) } }
        StudioSlider("Filtro A · Fin Hz", r.filterAEndHz, 35f..14_000f, accent, { "${it.roundToInt()} Hz" }) { v -> upd { it.copy(filterAEndHz = v) } }
        StudioSlider("Filtro A · Resonancia", r.filterAResonance, 0.6f..2.6f, accent, { "${"%.2f".format(it)}" }) { v -> upd { it.copy(filterAResonance = v) } }
    }

    Text("Filtro de entrada Pista B", style = OtoType.rowTitle, color = Color.White)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CustomFilterMode.entries.forEach { m ->
            StudioSmallPill(m.label, r.filterBMode == m, accent) { upd { it.copy(filterBMode = m) } }
        }
    }
    if (r.filterBMode != CustomFilterMode.Off) {
        StudioSlider("Filtro B · Inicio Hz", r.filterBStartHz, 35f..16_000f, accent, { "${it.roundToInt()} Hz" }) { v -> upd { it.copy(filterBStartHz = v) } }
        StudioSlider("Filtro B · Fin Hz", r.filterBEndHz, 35f..16_000f, accent, { "${it.roundToInt()} Hz" }) { v -> upd { it.copy(filterBEndHz = v) } }
    }

    Text("Eco Ping-Pong y Reverb", style = OtoType.rowTitle, color = Color.White)
    StudioSlider("Envío Eco A", r.echoSendA, 0f..1f, accent, { "${(it * 100).roundToInt()} %" }) { v -> upd { it.copy(echoSendA = v) } }
    if (r.echoSendA > 0.02f) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0.25f to "1/4 beat", 0.5f to "1/2 beat", 0.75f to "3/4 beat", 1.0f to "1 beat").forEach { (b, lbl) ->
                StudioSmallPill(lbl, kotlin.math.abs(r.echoBeats - b) < 0.05f, accent) { upd { it.copy(echoBeats = b) } }
            }
        }
        StudioSlider("Feedback Eco", r.echoFeedback, 0.1f..0.80f, accent, { "${(it * 100).roundToInt()} %" }) { v -> upd { it.copy(echoFeedback = v) } }
        if (r.useStems) {
            StudioToggleRow("Aplicar eco solo a la voz de A (stems)", r.echoVocalsOnlyA, accent) {
                upd { it.copy(echoVocalsOnlyA = !it.echoVocalsOnlyA) }
            }
        }
    }
    StudioSlider("Reverb / Aire A", r.reverbA, 0f..1f, accent, { "${(it * 100).roundToInt()} %" }) { v -> upd { it.copy(reverbA = v) } }
    StudioSlider("Reverb / Aire B", r.reverbB, 0f..1f, accent, { "${(it * 100).roundToInt()} %" }) { v -> upd { it.copy(reverbB = v) } }
    StudioSlider("Tamaño de sala (Reverb)", r.reverbRoom, 0.2f..0.9f, accent, { "${(it * 100).roundToInt()} %" }) { v -> upd { it.copy(reverbRoom = v) } }

    Text("Bucle y Freno de vinilo", style = OtoType.rowTitle, color = Color.White)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0 to "Sin bucle", 1 to "Bucle 1 compás A", 2 to "Bucle 2 compases A").forEach { (bars, lbl) ->
            StudioSmallPill(lbl, r.loopABars == bars, accent) { upd { it.copy(loopABars = bars) } }
        }
    }
    StudioSlider("Freno de vinilo al final de A", r.brakeAMs.toFloat(), 0f..1_200f, accent, { if (it < 120f) "Apagado" else "${it.roundToInt()} ms" }) { v ->
        upd { it.copy(brakeAMs = if (v < 120f) 0L else v.roundToLong()) }
    }
    if (r.brakeAMs >= 120L) {
        StudioSlider("Respiro / silencio antes de B", r.silenceGapMs.toFloat(), 0f..700f, accent, { "${it.roundToInt()} ms" }) { v ->
            upd { it.copy(silenceGapMs = v.roundToLong()) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SaveAndJustifySection(
    recipe: CustomMixRecipe,
    hasRendered: Boolean,
    accent: Color,
    onAccent: Color,
    onUpdate: ((CustomMixRecipe) -> CustomMixRecipe) -> Unit,
    onSave: () -> Unit,
    onCopyJson: () -> Unit,
    onOpenFolder: () -> Unit,
) {
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        focusedBorderColor = accent,
        unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
        focusedLabelColor = accent,
        unfocusedLabelColor = Color.White.copy(alpha = 0.55f),
        cursorColor = accent,
    )
    OutlinedTextField(
        value = recipe.name,
        onValueChange = { v -> onUpdate { it.copy(name = v) } },
        label = { Text("Nombre de la mezcla") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        colors = fieldColors,
    )
    OutlinedTextField(
        value = recipe.notes,
        onValueChange = { v -> onUpdate { it.copy(notes = v) } },
        label = { Text("Tu justificación (por qué elegiste estos puntos, blend, stems o efectos)") },
        minLines = 3,
        maxLines = 6,
        modifier = Modifier.fillMaxWidth(),
        colors = fieldColors,
    )
    Text("Etiquetas", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.65f))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        STUDIO_TAGS.forEach { tag ->
            val on = tag in recipe.tags
            // Los identificadores también se guardan en recetas antiguas.
            val label = when (tag) {
                "Para DJ ADHD" -> "Para DJ rápido"
                "Para DJ Club" -> "Para DJ"
                else -> tag
            }
            StudioSmallPill(label, on, accent) {
                onUpdate { cur ->
                    val next = if (on) cur.tags - tag else cur.tags + tag
                    cur.copy(tags = next)
                }
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.clip(CircleShape).background(accent).clickable(onClick = onSave).padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.Save, null, Modifier.size(18.dp), tint = onAccent)
            Text(if (hasRendered) "Guardar receta (JSON + WAV)" else "Guardar receta (JSON)", style = OtoType.rowTitle, color = onAccent)
        }
        StudioSmallPill("Copiar receta JSON", false, accent, onCopyJson)
        StudioSmallPill("Abrir carpeta custom-mixes", false, accent, onOpenFolder)
    }
    Text(
        "Se guarda en tu carpeta de datos de Oto (custom-mixes/): archivo .json con cada parámetro y tu justificación, más el .wav renderizado.",
        style = OtoType.rowSub,
        color = Color.White.copy(alpha = 0.52f),
    )
}

@Composable
private fun SongPickerCard(
    slotLabel: String,
    query: String,
    searching: Boolean,
    quickOptions: List<StudioSongOption>,
    searchResults: List<StudioSongOption>,
    accent: Color,
    onQueryChange: (String) -> Unit,
    onSelect: (StudioSongOption) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF171717))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(slotLabel, style = OtoType.rowTitle, color = Color.White, modifier = Modifier.weight(1f))
            StudioIconBtn(Icons.Rounded.Close, "Cerrar selector", Color.White.copy(alpha = 0.08f), Color.White, onClose)
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("Buscar canción en YouTube Music…", color = Color.White.copy(alpha = 0.45f)) },
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = Color.White.copy(alpha = 0.6f)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = accent,
                unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                cursorColor = accent,
            ),
        )
        val shown = if (query.trim().length >= 2) searchResults else quickOptions
        if (searching) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), color = accent, strokeWidth = 2.dp)
                Text("Buscando…", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.6f))
            }
        }
        Column(Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            shown.take(10).forEach { opt ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.04f))
                        .clickable { onSelect(opt) }.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(opt.title, style = OtoType.rowTitle, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(opt.artist, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.58f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(opt.sourceLabel, style = OtoType.rowSub, color = accent)
                }
            }
        }
    }
}

@Composable
private fun SavedMixesPanel(
    mixes: List<SavedCustomMix>,
    accent: Color,
    onLoad: (SavedCustomMix) -> Unit,
    onDelete: (SavedCustomMix) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Mezclas custom guardadas", style = OtoType.rowTitle, color = Color.White)
        if (mixes.isEmpty()) {
            Text("Todavía no has guardado ninguna mezcla custom.", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.55f))
        } else {
            mixes.forEach { m ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.045f))
                        .clickable { onLoad(m) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(m.recipe.name.ifBlank { m.id }, style = OtoType.rowTitle, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${m.recipe.trackATitle} → ${m.recipe.trackBTitle}${if (m.recipe.notes.isNotBlank()) " · ${m.recipe.notes}" else ""}",
                            style = OtoType.rowSub,
                            color = Color.White.copy(alpha = 0.6f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (m.wavFile != null) Text("WAV", style = OtoType.rowSub, color = accent)
                    StudioIconBtn(Icons.Rounded.Delete, "Borrar", Color.Transparent, Danger) { onDelete(m) }
                }
            }
        }
    }
}

@Composable
private fun StudioSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    accent: Color,
    fmt: (Float) -> String,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.78f))
            Text(fmt(value), style = OtoType.rowSub.copy(fontWeight = FontWeight.SemiBold), color = accent)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = Color.White.copy(alpha = 0.16f)),
        )
    }
}

@Composable
private fun StudioToggleRow(label: String, checked: Boolean, accent: Color, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            colors = SwitchDefaults.colors(checkedThumbColor = accent, checkedTrackColor = accent.copy(alpha = 0.35f)),
        )
    }
}

@Composable
private fun StudioSmallPill(label: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape)
            .background(if (selected) accent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.07f))
            .border(1.dp, if (selected) accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.10f), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label, style = OtoType.rowSub, color = if (selected) accent else Color.White.copy(alpha = 0.82f), maxLines = 1)
    }
}

@Composable
private fun StudioNudgeChip(label: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(label, style = OtoType.rowSub.copy(fontSize = 11.sp), color = Color.White.copy(alpha = 0.85f))
    }
}

@Composable
private fun StudioIconBtn(icon: ImageVector, desc: String, bg: Color, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp).clip(CircleShape).background(bg).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, Modifier.size(18.dp), tint = tint)
    }
}

private fun formatStudioTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    val tenths = ((ms % 1000L) / 100L).coerceAtLeast(0L)
    return "%d:%02d.%d".format(min, sec, tenths)
}
