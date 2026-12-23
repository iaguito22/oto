package io.github.iaguito22.oto.ui.menu

import io.github.iaguito22.oto.ui.From
import io.github.iaguito22.oto.ui.Failed
import io.github.iaguito22.oto.importer.fraction
import io.github.iaguito22.oto.importer.percent
import io.github.iaguito22.oto.importer.songsLabel
import io.github.iaguito22.oto.importer.etaLabel
import io.github.iaguito22.oto.importer.elapsedLabel
import io.github.iaguito22.oto.importer.shownName
import io.github.iaguito22.oto.importer.detail
import io.github.iaguito22.oto.importer.listCount
import io.github.iaguito22.oto.grouped
import io.github.iaguito22.oto.ui.rememberImportPicker
import io.github.iaguito22.oto.ui.rememberImportEstimate
import io.github.iaguito22.oto.ui.ImportPicker
import io.github.iaguito22.oto.ui.rememberImportRequest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.importer.ImportSource
import io.github.iaguito22.oto.importer.ImportState
import io.github.iaguito22.oto.importer.Spotify
import io.github.iaguito22.oto.importer.importFailure
import io.github.iaguito22.oto.importer.YouTubeLink
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space
import kotlinx.coroutines.launch

/** Lo que dice la fila de Ajustes según cómo vaya. */
fun importSummary(s: ImportState, source: ImportSource = ImportSource.Spotify): String {
    val idle = if (source == ImportSource.YouTube) "Tus listas, tus Me gusta o una lista por su enlace" else "Tus listas y tus «me gusta»"
    return when (s) {
        ImportState.Idle -> idle
        is ImportState.Running -> if (s.source != source) idle else {
            val pct = s.percent?.let { "$it %" } ?: "${s.index + 1}/${s.lists}"
            "Importando: $pct · lista ${s.index + 1} de ${s.lists}"
        }
        is ImportState.Done -> if (s.source != source) idle else {
            if (s.stopped) "Parado a medias: ${grouped(s.songs)} canciones guardadas"
            else if (s.unreachable > 0) "A medias: faltan ${grouped(s.unreachable)} canciones por la conexión"
            else if (s.failed.isNotEmpty()) "Sin importar: ${s.failed.size} listas"
            else "Hecho: ${listCount(s.lists)} y ${grouped(s.songs)} canciones"
        }
    }
}

private enum class Step { Source, Pick, Running, Done }

/**
 * Traer listas de Spotify: pegar el enlace de una pública o abrir el archivo que exporta la extensión de Spicetify
 * (todas, también las privadas y «Canciones que te gustan»). Luego se eligen cuáles y se buscan en YouTube Music.
 * Con [youtube], de YouTube Music: tus listas (con sesión) o el enlace de una; ya traen sus canciones, no se busca nada.
 */
@Composable
fun Import(onBack: () -> Unit, onLists: () -> Unit, youtube: Boolean = false) {
    val c = Oto.colors
    val app = LocalContext.current.applicationContext as OtoApp
    val importer = app.importer
    val state by importer.state.collectAsStateWithLifecycle()
    val playlists by app.prefs.playlists.collectAsStateWithLifecycle(initialValue = null)
    val picker = rememberImportPicker(youtube)

    val importedFromIds = remember(playlists) { playlists.orEmpty().mapNotNullTo(HashSet()) { it.from } }
    val requestImport = rememberImportRequest(importer, importedFromIds, picker::back)

    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) picker.fromExport {
            app.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
        }
    }

    val step = when {
        state is ImportState.Running -> Step.Running
        picker.loaded != null -> Step.Pick
        state is ImportState.Done -> Step.Done
        else -> Step.Source
    }
    // Desde la selección, atrás vuelve a elegir de dónde. Va después del del Menú: gana él.
    BackHandler(step == Step.Pick, picker::back)

    Column(Modifier.fillMaxSize().padding(horizontal = Space.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(R.drawable.ic_arrow_back, onClick = { if (step == Step.Pick) picker.back() else onBack() })
            Text(if (youtube) "Importar de YouTube Music" else "Importar de Spotify", style = OtoType.title, color = c.text)
        }
        Spacer(Modifier.height(Space.sm))
        AnimatedContent(
            targetState = step,
            transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) },
            modifier = Modifier.weight(1f),
            label = "importStep",
        ) { s ->
            when (s) {
                Step.Source ->
                    if (youtube) YouTubeSources(picker.reading, picker.error, picker::retry, onLink = picker::fromLink, onAccount = { picker.fromAccount(app.prefs) })
                    else Sources(picker.reading, picker.error, picker::retry, onLink = picker::fromLink, onFile = { file.launch(arrayOf("*/*")) })
                Step.Pick -> Pick(picker, imported = importedFromIds, onStart = { requestImport(picker.chosen) })
                Step.Running -> (state as? ImportState.Running)?.let { Progress(it, onStop = importer::stop, onLists = onLists) }
                Step.Done -> (state as? ImportState.Done)?.let {
                    Summary(it, onRetry = importer::retry, onLists = { importer.dismiss(); onLists() }, onMore = importer::dismiss)
                }
            }
        }
    }
}

@Composable
private fun Sources(reading: Boolean, error: Failed?, onRetry: () -> Unit, onLink: (String) -> Unit, onFile: () -> Unit) {
    val c = Oto.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Space.lg)) {
        Block("Una lista o un álbum", "Pega su enlace (Compartir → Copiar enlace). Tiene que ser pública, y sin iniciar sesión Spotify solo enseña las 100 primeras canciones.") {
            LinkField(reading, onLink, "open.spotify.com/playlist/…") { Spotify.parseLink(it) != null }
            ReadError(error, From.Link, onRetry)
        }
        Block(
            "Todas tus listas, desde el PC",
            "1. En el PC, abre github.com/iaguito22/oto/tree/main/tools/spicetify y pega la línea de tu sistema (en Windows, en PowerShell). Lo instala todo solo, también Spicetify si no lo tienes.\n" +
                "2. En Spotify, tu foto de perfil → «Exportar a Oto». Se guarda oto-spotify.json en Descargas.\n" +
                "3. Pásalo al móvil y ábrelo aquí. Trae todo: las privadas, las que sigues y «Canciones que te gustan».",
        ) {
            Pill(if (reading) "Leyendo…" else "Abrir archivo", onFile, icon = R.drawable.ic_library_music)
            ReadError(error, From.File, onRetry)
        }
    }
}

@Composable
private fun YouTubeSources(reading: Boolean, error: Failed?, onRetry: () -> Unit, onLink: (String) -> Unit, onAccount: () -> Unit) {
    val c = Oto.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Space.lg)) {
        Block("Tus listas de YouTube Music", "Las tuyas, las que guardaste y «Música que te gusta», que se suma a tus Me gusta. Hace falta haber entrado con tu cuenta.") {
            Pill(if (reading) "Leyendo…" else "Ver mis listas", { if (!reading) onAccount() }, icon = R.drawable.ic_library_music)
            ReadError(error, From.Account, onRetry)
        }
        Block("Una lista o un álbum por su enlace", "Pega el enlace de YouTube o YouTube Music (Compartir → Copiar enlace). Sin cuenta, solo las públicas y las no listadas. Para una canción suelta, pega su enlace en el buscador.") {
            LinkField(reading, onLink, "music.youtube.com/playlist?list=…") { YouTubeLink.parse(it)?.list != null }
            ReadError(error, From.Link, onRetry)
        }
    }
}

/** Por qué no se pudo leer, justo debajo de lo que se usó. */
@Composable
private fun ReadError(error: Failed?, from: From, onRetry: () -> Unit) {
    val problem = error?.takeIf { it.from == from }?.problem ?: return
    val c = Oto.colors
    Spacer(Modifier.height(Space.sm))
    Text(problem.text, style = OtoType.rowSub, color = c.text)
    if (problem.retry) {
        Spacer(Modifier.height(Space.xs))
        Pill("Reintentar", onRetry, filled = false)
    }
}

@Composable
internal fun Block(title: String, body: String, action: @Composable () -> Unit) {
    val c = Oto.colors
    Column(
        Modifier
            .padding(vertical = Space.xs)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .background(c.field)
            .padding(Space.md),
    ) {
        Text(title, style = OtoType.rowTitle, color = c.text)
        Spacer(Modifier.height(4.dp))
        Text(body, style = OtoType.rowSub, color = c.textMuted)
        Spacer(Modifier.height(Space.md))
        action()
    }
}

@Composable
private fun LinkField(reading: Boolean, onGo: (String) -> Unit, hint: String, valid: (String) -> Boolean) {
    val c = Oto.colors
    val focus = LocalFocusManager.current
    var text by remember { mutableStateOf("") }
    val ok = valid(text)
    val go = { if (ok && !reading) { focus.clearFocus(); onGo(text) } }
    // Mientras se lee el enlace, el botón respira (solo mientras reading == true).
    val breath = remember { Animatable(1f) }
    LaunchedEffect(reading) {
        if (reading) {
            breath.snapTo(0.45f)
            breath.animateTo(1f, infiniteRepeatable(tween(700), RepeatMode.Reverse))
        } else {
            breath.snapTo(1f)
        }
    }
    Row(
        Modifier.fillMaxWidth().height(50.dp).clip(CircleShape).background(c.field).padding(start = 18.dp, end = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            val style = OtoType.body
            if (text.isEmpty()) Text(hint, style = style, color = c.textFaint, maxLines = 1)
            BasicTextField(
                value = text,
                onValueChange = { text = it.trim() },
                singleLine = true,
                textStyle = style.copy(color = c.text),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Box(
            Modifier
                .size(40.dp)
                .graphicsLayer { alpha = if (reading) breath.value else if (ok) 1f else 0.4f }
                .clip(CircleShape)
                .background(c.accent)
                .clickable(remember { MutableInteractionSource() }, ripple(color = c.onAccent)) { go() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_arrow_back), null, Modifier.size(20.dp).graphicsLayer { rotationZ = 180f }, tint = c.onAccent)
        }
    }
}

@Composable
private fun Pick(picker: ImportPicker, imported: Set<String>, onStart: () -> Unit) {
    val c = Oto.colors
    val lists = picker.loaded.orEmpty()
    val chosen = picker.chosen
    val estimate = rememberImportEstimate(picker)
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            // La lista se funde al llegar al botón en vez de cortarse contra él.
            Modifier
                .weight(1f)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val fade = 24.dp.toPx()
                    val brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = size.height - fade, endY = size.height)
                    val topLeft = Offset(0f, size.height - fade)
                    val rectSize = Size(size.width, fade)
                    onDrawWithContent {
                        drawContent()
                        drawRect(brush, topLeft, rectSize, blendMode = BlendMode.DstOut)
                    }
                },
            contentPadding = PaddingValues(bottom = Space.lg),
        ) {
            item(key = "head") {
                Row(Modifier.fillMaxWidth().padding(start = Space.md, end = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    Text("ELIGE QUÉ TRAER", style = OtoType.label, color = c.textMuted, modifier = Modifier.weight(1f))
                    if (lists.size > 1) {
                        Text(
                            if (picker.allPicked) "Ninguna" else "Todas", style = OtoType.rowTitle, color = c.accent,
                            modifier = Modifier.clip(CircleShape).clickable(onClick = picker::toggleAll).padding(horizontal = Space.md, vertical = Space.sm),
                        )
                    }
                }
            }
            items(lists, key = { it.id }) { l ->
                ToggleRow(
                    { if (l.liked) LikedArt(40.dp) else Art(l.image, 40.dp, Radius.sm) },
                    l.shownName, l.detail(imported = l.id in imported), l.id in picker.picked,
                ) { picker.toggle(l.id) }
            }
        }
        // Abajo el Menú funde lo que hay antes del buscador: el botón se queda por encima de ese fundido.
        Row(Modifier.fillMaxWidth().padding(start = Space.md, end = Space.xs, top = Space.sm, bottom = Space.xl), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (chosen.isEmpty()) Text("Marca alguna", style = OtoType.rowSub, color = c.textMuted)
                else estimate?.let {
                    Text(it.songs, style = OtoType.rowSub, color = c.text, maxLines = 1)
                    Text(it.time, style = OtoType.rowSub, color = c.textMuted, maxLines = 1)
                }
            }
            Box(Modifier.graphicsLayer { alpha = if (chosen.isEmpty()) 0.4f else 1f }) {
                Pill(if (chosen.size == 1) "Importar" else "Importar ${chosen.size}", { if (chosen.isNotEmpty()) onStart() }, icon = R.drawable.ic_check)
            }
        }
    }
}

@Composable
private fun Progress(s: ImportState.Running, onStop: () -> Unit, onLists: () -> Unit) {
    val c = Oto.colors
    val f = animateFloatAsState(s.fraction, spring(dampingRatio = 1f, stiffness = 120f), label = "progress")
    Column(Modifier.fillMaxSize().padding(horizontal = Space.md), verticalArrangement = Arrangement.Center) {
        Text(
            (if (s.source == ImportSource.YouTube) "LEYENDO DE YOUTUBE MUSIC · " else "") + "LISTA ${s.index + 1} DE ${s.lists}",
            style = OtoType.label, color = c.textMuted,
        )
        Spacer(Modifier.height(4.dp))
        Text(s.list, style = OtoType.title, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(Space.lg))
        Box(
            Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.field).drawBehind {
                drawRoundRect(c.accent, size = Size(size.width * f.value, size.height), cornerRadius = CornerRadius(size.height))
            },
        )
        Spacer(Modifier.height(Space.sm))
        Row {
            Text(s.songsLabel, style = OtoType.rowSub, color = c.text, modifier = Modifier.weight(1f))
            val right = listOfNotNull(s.percent?.let { "$it %" }, s.etaLabel()).joinToString(" · ")
            if (right.isNotEmpty()) Text(right, style = OtoType.rowSub, color = c.textMuted)
        }
        if (s.missing > 0) Text("${grouped(s.missing)} sin encontrar", style = OtoType.rowSub, color = c.textMuted)
        if (s.unreachable > 0) Text("${grouped(s.unreachable)} sin buscar por la conexión", style = OtoType.rowSub, color = c.textMuted)
        if (s.savedLists > 0) {
            Spacer(Modifier.height(4.dp))
            Text("${listCount(s.savedLists)} ya en Tus listas — puedes empezar a escucharlas", style = OtoType.rowSub, color = c.accent)
        }
        Spacer(Modifier.height(Space.lg))
        Text(
            "Cada lista se guarda en cuanto acaba. Puedes cerrar el Menú y seguir oyendo música mientras tanto, con Oto abierto.",
            style = OtoType.rowSub, color = c.textMuted,
        )
        Spacer(Modifier.height(Space.lg))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            if (s.savedLists > 0) Pill("Ver Tus listas", onLists, icon = R.drawable.ic_queue_music)
            Pill("Parar", onStop, filled = false, icon = R.drawable.ic_close)
        }
    }
}

@Composable
private fun Summary(s: ImportState.Done, onRetry: () -> Unit, onLists: () -> Unit, onMore: () -> Unit) {
    val c = Oto.colors
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.lg)) {
        item(key = "head") {
            Column(Modifier.padding(horizontal = Space.md, vertical = Space.sm)) {
                Text(if (s.stopped) "Parado a medias" else if (s.failed.isNotEmpty()) "Importación incompleta" else "Hecho", style = OtoType.title, color = c.text)
                Spacer(Modifier.height(4.dp))
                Text(
                    "${listCount(s.lists)} y ${grouped(s.songs)} canciones en Tus listas${s.elapsedLabel?.let { " ($it)" }.orEmpty()}." +
                        if (s.failed.isNotEmpty() || s.stopped) "" else if (s.missing.isEmpty()) " No faltó ninguna." else " ${grouped(s.missing.size)} no están en YouTube Music (o no se parecían lo bastante).",
                    style = OtoType.rowSub, color = c.textMuted,
                )
                Spacer(Modifier.height(Space.md))
                if (s.failed.isNotEmpty()) {
                    Text(importFailure(s), style = OtoType.rowSub, color = c.text)
                    Pill("Reintentar las fallidas", onRetry, icon = R.drawable.ic_check)
                    Spacer(Modifier.height(8.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Pill("Ver Tus listas", onLists, icon = R.drawable.ic_queue_music)
                    Pill("Importar más", onMore, filled = false)
                }
            }
        }
        if (s.missing.isNotEmpty()) item(key = "missingTitle") {
            Text("NO ENCONTRADAS", style = OtoType.label, color = c.textMuted, modifier = Modifier.padding(start = Space.md, top = Space.lg, bottom = Space.xs))
        }
        items(s.missing.size) { i ->
            val m = s.missing[i]
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 6.dp)) {
                Text(m.track.title, style = OtoType.rowTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${m.track.artists.joinToString()} · ${m.list}", style = OtoType.rowSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
