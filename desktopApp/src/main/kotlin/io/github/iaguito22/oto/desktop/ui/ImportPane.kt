package io.github.iaguito22.oto.desktop.ui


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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import kotlin.math.roundToInt
import io.github.iaguito22.oto.importer.SourceList
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.Prefs
import androidx.compose.runtime.produceState
import io.github.iaguito22.oto.importer.ImportSource
import io.github.iaguito22.oto.importer.ImportState
import io.github.iaguito22.oto.importer.Matcher
import io.github.iaguito22.oto.importer.Spotify
import io.github.iaguito22.oto.importer.YouTubeImport
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.desktop.ui.MobileIcons
import kotlinx.coroutines.launch
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

internal fun importSummary(s: ImportState): String = when (s) {
    ImportState.Idle -> "Trae tus listas públicas, privadas y «Canciones que te gustan» desde Spotify."
    is ImportState.Running -> "Importando: ${if (s.total > 0) (s.done * 100 / s.total) else 0}% · lista ${s.index + 1} de ${s.lists} (${s.list})"
    is ImportState.Done -> if (s.stopped) "Parado a medias: ${s.songs} canciones guardadas" else if (s.unreachable > 0) "A medias: faltan ${s.unreachable} canciones por la conexión" else if (s.failed.isNotEmpty()) "Sin importar: ${s.failed.size} listas" else "Hecho: ${s.lists} listas y ${s.songs} canciones importadas"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ImportPane(
    importer: Importer,
    prefs: Prefs,
    palette: ArtworkPalette,
    onBack: () -> Unit,
    onLists: () -> Unit,
    /** De YouTube Music (tu cuenta o un enlace) en vez de Spotify. */
    youtube: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val importState by importer.state.collectAsState()
    val playlists by prefs.playlists.collectAsState(initial = emptyList())
    val importedFromIds = remember(playlists) { playlists.mapNotNull { it.from }.toSet() }

    var loaded by remember { mutableStateOf<List<SourceList>?>(null) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var error by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    var linkText by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<List<SourceList>?>(null) }
    fun begin(selection: List<SourceList>, merge: Boolean) {
        pending = null
        importer.start(selection, merge = merge)
        loaded = null
    }
    fun requestImport(selection: List<SourceList>) {
        if (selection.any { !it.liked && it.id in importedFromIds }) pending = selection
        else begin(selection, merge = true)
    }
    pending?.let { selection ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("¿Cómo quieres actualizar tus listas?") },
            text = {
                Text("Combinar conserva tus cambios y añade las canciones nuevas sin repetirlas. " +
                    "Reemplazar sustituye el nombre y las canciones de las listas que ya tenías. Se perderán tus cambios locales.")
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { begin(selection, merge = true) }) { Text("Combinar") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { pending = null }) { Text("Cancelar") }
                androidx.compose.material3.TextButton(onClick = { begin(selection, merge = false) }) { Text("Reemplazar") }
            },
        )
    }

    val readLink: suspend (String) -> Result<SourceList> =
        if (youtube) { link -> YouTubeImport.fromLink(link) } else { link -> Spotify.fromLink(link) }

    val step = when {
        importState is ImportState.Running -> 2
        importState is ImportState.Done -> 3
        loaded != null -> 1
        else -> 0
    }

    Column(Modifier.fillMaxSize()) {
        when (step) {
            0 -> {
                // PASO 0: FUENTE (ENLACE O ARCHIVO)
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFloatingDockInset.current), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (youtube) item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(24.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .border(1.dp, palette.secondary.copy(alpha = 0.2f), RoundedCornerShape(24.dp))
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("Tus listas de YouTube Music", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text(
                                "Las tuyas, las que guardaste y «Música que te gusta», que se suma a tus Me gusta. Hace falta haber entrado con tu cuenta.",
                                style = OtoType.rowSub,
                                color = Color.White.copy(alpha = 0.62f),
                            )
                            MenuTabPill(if (reading) "Leyendo tus listas…" else "Ver mis listas", true, palette.secondary) {
                                if (!reading) {
                                    reading = true
                                    error = null
                                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                        val ownCloud = YouTubeImport.knownCloudIds(prefs.cloud())
                                        YouTubeImport.account(excludeIds = ownCloud)
                                            .onSuccess { lists ->
                                                if (lists.isEmpty()) error = "No hay listas en tu cuenta de YouTube Music"
                                                else {
                                                    loaded = lists
                                                    picked = lists.filter { it.own || it.liked }.mapTo(HashSet()) { it.id }
                                                }
                                            }
                                            .onFailure { error = it.message ?: "No se pudieron leer tus listas de YouTube Music" }
                                        reading = false
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(24.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .border(1.dp, palette.primary.copy(alpha = 0.2f), RoundedCornerShape(24.dp))
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(if (youtube) "Una lista o un álbum por su enlace" else "Una lista o un álbum de Spotify", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text(
                                if (youtube) "Pega el enlace de YouTube o YouTube Music (Compartir → Copiar enlace). Sin cuenta, solo las públicas y las no listadas. Para una canción suelta, pega su enlace en el buscador."
                                else "Pega su enlace público (Compartir → Copiar enlace). Sin sesión en Spotify, se leen hasta 100 canciones.",
                                style = OtoType.rowSub,
                                color = Color.White.copy(alpha = 0.62f),
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                BasicTextField(
                                    value = linkText,
                                    onValueChange = { linkText = it; error = null },
                                    singleLine = true,
                                    textStyle = TextStyle(fontFamily = OtoFontFamily, color = Color.White, fontSize = 13.sp),
                                    cursorBrush = SolidColor(palette.primary),
                                    decorationBox = { inner ->
                                        if (linkText.isBlank()) {
                                            Text(if (youtube) "music.youtube.com/playlist?list=…" else "open.spotify.com/playlist/…", color = Color.White.copy(alpha = 0.36f), fontSize = 13.sp)
                                        }
                                        inner()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                MenuTabPill(if (reading) "Leyendo…" else "Cargar enlace", true, palette.primary) {
                                    if (linkText.isNotBlank() && !reading) {
                                        reading = true
                                        error = null
                                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                            readLink(linkText.trim())
                                                .onSuccess {
                                                    loaded = listOf(it)
                                                    picked = setOf(it.id)
                                                    reading = false
                                                }
                                                .onFailure {
                                                    error = it.message ?: "No se pudo leer ese enlace"
                                                    reading = false
                                                }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (!youtube) item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(24.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .border(1.dp, palette.secondary.copy(alpha = 0.2f), RoundedCornerShape(24.dp))
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("Todas tus listas (archivo oto-spotify.json)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text(
                                "1. En el navegador o en Spotify con la extensión «Exportar a Oto», descarga tu archivo oto-spotify.json.\n" +
                                "2. Selecciónalo aquí para importar todas tus listas privadas, públicas y «Canciones que te gustan».",
                                style = OtoType.rowSub,
                                color = Color.White.copy(alpha = 0.62f),
                            )
                            MenuTabPill("Elegir archivo oto-spotify.json…", true, palette.secondary) {
                                val fd = FileDialog(null as Frame?, "Seleccionar oto-spotify.json", FileDialog.LOAD)
                                fd.isVisible = true
                                val file = fd.file?.let { File(fd.directory, it) }
                                if (file != null && file.exists()) {
                                    reading = true
                                    error = null
                                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                        runCatching { Spotify.parseExport(file.readText()) }
                                            .onSuccess { lists ->
                                                loaded = lists
                                                picked = lists.filter { it.own || it.liked }.mapTo(HashSet()) { it.id }
                                                reading = false
                                            }
                                            .onFailure {
                                                error = "El archivo no es un oto-spotify.json válido (${it.message})"
                                                reading = false
                                            }
                                    }
                                }
                            }
                        }
                    }

                    if (error != null) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(palette.secondary.copy(alpha = 0.15f))
                                    .border(1.dp, palette.secondary.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                                    .padding(14.dp),
                            ) {
                                Text(error!!, color = Color.White, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            1 -> {
                // PASO 1: ELEGIR QUÉ LISTAS TRAER (PICK)
                val lists = loaded.orEmpty()
                val chosen = remember(lists, picked) { lists.filter { it.id in picked } }
                val allYouTube = remember(chosen) { chosen.isNotEmpty() && chosen.all { it.isYouTube } }
                val keysByList by produceState<Map<String, Set<String>>?>(null, lists) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        lists.associate { l ->
                            l.id to l.tracks.mapTo(HashSet()) { Matcher.norm(it.title) + "|" + Matcher.norm(it.artists.firstOrNull().orEmpty()) }
                        }
                    }
                }
                val uniqueCount by produceState<Int?>(null, keysByList, picked, allYouTube) {
                    if (allYouTube) {
                        value = chosen.sumOf { it.displayCount }
                        return@produceState
                    }
                    val k = keysByList ?: return@produceState
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        picked.flatMapTo(HashSet()) { k[it].orEmpty() }.size
                    }
                }
                val estMinutes = remember(uniqueCount, chosen, allYouTube) {
                    if (allYouTube) {
                        return@remember if (chosen.any { it.pendingYouTubeId != null }) "en segundos" else "al momento"
                    }
                    val n = uniqueCount ?: return@remember ""
                    val secs = (n / 24.0).roundToInt()
                    when {
                        secs <= 15 -> "unos segundos"
                        secs < 60 -> "menos de 1 min"
                        else -> "unos ${(secs + 30) / 60} min"
                    }
                }

                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Elige tus listas · ${lists.size}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White.copy(alpha = 0.62f),
                        )
                        val allPicked = picked.size == lists.size
                        MenuTabPill(if (allPicked) "Ninguna" else "Todas", false, palette.primary) {
                            picked = if (allPicked) emptySet() else lists.mapTo(HashSet()) { it.id }
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(lists, key = { it.id }) { l ->
                            val isChecked = l.id in picked
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isChecked) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.03f))
                                    .border(
                                        1.dp,
                                        if (isChecked) palette.primary.copy(alpha = 0.4f) else Color.White.copy(alpha = 0.08f),
                                        RoundedCornerShape(14.dp),
                                    )
                                    .clickable {
                                        picked = if (isChecked) picked - l.id else picked + l.id
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(if (isChecked) palette.primary else Color.White.copy(alpha = 0.15f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isChecked) {
                                        Icon(MobileIcons.check, null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                    }
                                }

                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (l.liked) "Canciones que te gustan" else l.name,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                    )
                                    val countLabel = when {
                                        l.pendingYouTubeId != null && l.trackCount != null -> "~${l.trackCount} canciones"
                                        l.pendingYouTubeId != null -> "En YouTube Music"
                                        else -> "${l.tracks.size} canciones"
                                    }
                                    val subParts = listOfNotNull(
                                        countLabel,
                                        "a Me gusta".takeIf { l.liked },
                                        "la sigues".takeIf { !l.own && !l.liked },
                                        "ya importada".takeIf { l.id in importedFromIds },
                                        "solo las primeras 100".takeIf { l.partial },
                                    ).joinToString(" · ")
                                    Text(subParts, fontSize = 12.sp, color = Color.White.copy(alpha = 0.62f))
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
                            val pendingYt = allYouTube && chosen.any { it.pendingYouTubeId != null }
                            val countText = when {
                                chosen.isEmpty() -> "Marca alguna lista"
                                allYouTube && (uniqueCount ?: 0) == 0 -> "${chosen.size} listas de YouTube Music"
                                allYouTube -> "${if (pendingYt) "~" else ""}${uniqueCount ?: 0} canciones"
                                uniqueCount != null -> "$uniqueCount canciones distintas"
                                else -> "Contando…"
                            }
                            Text(countText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                            if (estMinutes.isNotEmpty() && chosen.isNotEmpty()) {
                                Text(estMinutes, fontSize = 12.sp, color = Color.White.copy(alpha = 0.62f))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MenuTabPill("Atrás", false, palette.secondary) {
                                loaded = null
                            }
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
                    val targetFrac = when {
                        s.total > 0 -> (s.done.toFloat() / s.total.toFloat()).coerceIn(0f, 1f)
                        s.lists > 0 -> ((s.index + 1).toFloat() / s.lists.toFloat()).coerceIn(0f, 1f)
                        else -> 0f
                    }
                    val progressFrac by animateFloatAsState(
                        targetValue = targetFrac,
                        animationSpec = spring(dampingRatio = 1f, stiffness = 120f),
                        label = "desktopImportProgress",
                    )
                    val eta = run {
                        if (s.startedAtMs <= 0L || s.done < 4 || s.total <= s.done) null
                        else {
                            val elapsedMs = System.currentTimeMillis() - s.startedAtMs
                            if (elapsedMs < 600L) null
                            else {
                                val rate = s.done.toDouble() / (elapsedMs / 1000.0)
                                if (rate <= 0.1) null
                                else {
                                    val rem = ((s.total - s.done) / rate).roundToInt()
                                    when {
                                        rem <= 3 -> "casi listo"
                                        rem < 60 -> "~$rem s restantes"
                                        else -> "~${(rem + 30) / 60} min restantes"
                                    }
                                }
                            }
                        }
                    }
                    Column(
                        // Centrado en lo que deja libre el dock; si la ventana es baja, se desplaza.
                        modifier = Modifier.fillMaxSize().padding(bottom = LocalFloatingDockInset.current)
                            .verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            (if (s.source == ImportSource.YouTube) "Leyendo de YouTube Music · " else "") + "Lista ${s.index + 1} de ${s.lists}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.primary,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            s.list,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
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
                            val left = if (s.total > 0) "${s.done} de ${s.total} canciones" else "${s.done} canciones leídas"
                            Text(left, fontSize = 13.sp, color = Color.White.copy(alpha = 0.75f))
                            val right = listOfNotNull(
                                if (s.total > 0) "${(targetFrac * 100).roundToInt()}%" else null,
                                eta,
                            ).joinToString(" · ")
                            Text(right, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.primary)
                        }
                        if (s.missing > 0) {
                            Spacer(Modifier.height(4.dp))
                            Text("${s.missing} sin encontrar en YouTube Music", fontSize = 12.sp, color = palette.secondary)
                        }
                        if (s.unreachable > 0) {
                            Spacer(Modifier.height(4.dp))
                            Text("${s.unreachable} sin buscar por la conexión", fontSize = 12.sp, color = palette.secondary)
                        }
                        if (s.savedLists > 0) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "${s.savedLists} ${if (s.savedLists == 1) "lista ya guardada" else "listas ya guardadas"} en Tus listas — puedes empezar a escucharlas",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.primary,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Spacer(Modifier.height(24.dp))
                        Text(
                            "Cada lista se guarda en cuanto acaba. Puedes cerrar el Menú y seguir oyendo música mientras tanto.",
                            fontSize = 12.5.sp,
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
                    val elapsed = when {
                        s.elapsedMs <= 0L -> null
                        s.elapsedMs < 1000L -> "al momento"
                        s.elapsedMs < 60_000L -> "en ${(s.elapsedMs / 1000L).coerceAtLeast(1)} s"
                        else -> "en ${s.elapsedMs / 60_000L} min ${(s.elapsedMs % 60_000L) / 1000L} s"
                    }
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFloatingDockInset.current), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        item {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(Color.White.copy(alpha = 0.05f))
                                    .border(1.dp, palette.primary.copy(alpha = 0.3f), RoundedCornerShape(24.dp))
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    if (s.stopped) "Importación detenida" else if (s.failed.isNotEmpty()) "Importación incompleta" else "Todo listo",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                )
                                Text(
                                    "${s.lists} listas y ${s.songs} canciones guardadas en Tus listas${elapsed?.let { " ($it)" }.orEmpty()}." +
                                        if (s.failed.isNotEmpty() || s.stopped) "" else if (s.missing.isEmpty()) " No faltó ninguna canción."
                                        else " ${s.missing.size} canciones no se encontraron en YouTube Music.",
                                    fontSize = 13.sp,
                                    color = Color.White.copy(alpha = 0.62f),
                                )
                                if (s.failed.isNotEmpty()) {
                                    Text(io.github.iaguito22.oto.importer.importFailure(s), fontSize = 13.sp, color = Color.White)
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
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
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
                                    Text(m.track.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                    Text("${m.track.artists.joinToString()} · ${m.list}", fontSize = 11.5.sp, color = Color.White.copy(alpha = 0.62f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
