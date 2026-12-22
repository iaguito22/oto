package io.github.iaguito22.oto.desktop.ui


import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import io.github.iaguito22.oto.OtoDirs
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.SmartMixMode
import io.github.iaguito22.oto.QualityMode
import io.github.iaguito22.oto.account.Account
import io.github.iaguito22.oto.desktop.BrowserLogin
import io.github.iaguito22.oto.desktop.LoginState
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.account.CloudState
import io.github.iaguito22.oto.account.Session
import io.github.iaguito22.oto.importer.ImportState
import io.github.iaguito22.oto.importer.Spotify
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.desktop.ui.MobileIcons
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsAndAccountPane(
    prefs: Prefs,
    importer: Importer,
    account: Account,
    cloud: Cloud,
    login: BrowserLogin,
    session: Session?,
    cloudState: CloudState,
    importState: ImportState,
    qualityMode: QualityMode,
    dataSaver: Boolean,
    shuffle: Boolean,
    loop: Boolean,
    onSetShuffle: (Boolean) -> Unit,
    onSetLoop: (Boolean) -> Unit,
    palette: ArtworkPalette,
    onOpenImport: () -> Unit,
    accountOnly: Boolean = false,
    onAccountFromMobile: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val crossfade by prefs.crossfade.collectAsState(initial = 3)
    val smartMixMode by prefs.smartMixMode.collectAsState(initial = SmartMixMode.Always)
    val showRemaining by prefs.showRemaining.collectAsState(initial = false)
    val romanize by prefs.romanize.collectAsState(initial = true)
    val coverBeat by prefs.coverBeat.collectAsState(initial = true)

    var loginMode by remember { mutableIntStateOf(0) } // 0 = Navegador / Consola, 1 = Pegar cookie / cURL
    var cookieInput by remember { mutableStateOf("") }
    var cookieFeedback by remember { mutableStateOf<String?>(null) }
    var connectingCookie by remember { mutableStateOf(false) }
    var snippetCopied by remember { mutableStateOf(false) }

    var cacheSizeBytes by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val f = OtoDirs.cacheDir
            cacheSizeBytes = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
    }
    val cacheFormatted = remember(cacheSizeBytes) {
        val mb = cacheSizeBytes / (1024L * 1024L)
        if (mb >= 1024L) "%.1f GB".format(mb / 1024f) else "$mb MB"
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFloatingDockInset.current), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        // 1. CUENTA DE YOUTUBE MUSIC
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .border(1.dp, palette.primary.copy(alpha = 0.2f), RoundedCornerShape(18.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(MobileIcons.accountCircle, null, tint = palette.primary)
                    Text("Cuenta de YouTube Music", style = OtoType.rowTitle, color = Color.White)
                }

                if (session != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.04f))
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(palette.primary.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(MobileIcons.person, null, tint = palette.primary, modifier = Modifier.size(24.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(session.name.ifBlank { "Conectado" }, style = OtoType.rowTitle, color = Color.White)
                            session.email?.let {
                                Text(it, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.62f))
                            }
                            Text(
                                when (cloudState) {
                                    CloudState.Off -> "Elige qué listas importar y exportar"
                                    is CloudState.Working -> "Sincronizando: ${cloudState.what}…"
                                    is CloudState.Done -> "Guardadas en tu cuenta (${if (cloudState.lists == 1) "1 lista" else "${cloudState.lists} listas"} privadas)"
                                    is CloudState.Failed -> "No se pudo sincronizar: ${cloudState.why}"
                                },
                                fontSize = 11.sp,
                                color = palette.primary.copy(alpha = 0.85f),
                            )
                        }
                        MenuTabPill("Cerrar sesión", false, palette.secondary) {
                            scope.launch { account.signOut(); cloud.forget() }
                        }
                    }
                } else {
                    Text(
                        "Explorar y la radio salen de tus gustos, lo que oigas cuenta en tu historial de YouTube y lo que te guste en Oto también le gustará a YouTube Music.",
                        style = OtoType.rowSub,
                        color = Color.White.copy(alpha = 0.62f),
                    )

                    onAccountFromMobile?.let { connect ->
                        MenuTabPill("Conectar con Oto móvil", true, palette.primary, connect)
                        Text("Vincula el móvil por QR y confirma el envío de la sesión desde allí.", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.62f))
                    }

                    // Preferir el navegador habitual: Google puede rechazar el perfil temporal con CDP.
                    if (loginMode == 0) {
                        val loginState by login.state.collectAsState()
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MenuTabPill("Entrar con tu navegador", true, palette.primary) {
                                snippetCopied = false
                                login.start(defaultBrowser = true)
                            }
                            MenuTabPill("Pegar cookie", false, palette.primary) { loginMode = 1 }
                        }
                        MenuTabPill("Usar navegador temporal", false, palette.primary) {
                            snippetCopied = false
                            login.start()
                        }

                        when (val ls = loginState) {
                            is LoginState.Waiting -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(palette.primary.copy(alpha = 0.08f))
                                        .border(1.dp, palette.primary.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        if (ls.automated) {
                                            "Se ha abierto un navegador temporal. Entra en YouTube Music; Oto leerá la sesión y cerrará esa ventana. Si Google lo rechaza como no seguro, usa «Entrar con tu navegador»."
                                        } else {
                                            "Se ha abierto YouTube Music en tu navegador habitual. Inicia sesión allí si hace falta. Para conectar esa sesión con Oto, usa la extensión o copia el comando de abajo y ejecútalo en la consola (F12) de esa pestaña. En Firefox o Zen, la primera vez hay que escribir «allow pasting» y pulsar Intro antes de pegar."
                                        },
                                        style = OtoType.rowSub,
                                        color = Color.White,
                                    )
                                    if (!ls.automated) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            MenuTabPill(
                                                if (snippetCopied) "✓ Comando copiado" else "Copiar comando (F12)",
                                                snippetCopied,
                                                palette.primary,
                                            ) {
                                                val snippet = login.getConsoleSnippet()
                                                if (snippet != null) {
                                                    val sel = StringSelection(snippet)
                                                    Toolkit.getDefaultToolkit().systemClipboard.setContents(sel, sel)
                                                    snippetCopied = true
                                                }
                                            }
                                            MenuTabPill("Instalar extensión", false, palette.secondary) { login.extractExtension() }
                                        }
                                    }
                                    MenuTabPill("Cancelar", false, palette.secondary) {
                                        login.cancel()
                                    }
                                }
                            }
                            is LoginState.Failed -> {
                                Text(ls.why, style = OtoType.rowSub, color = palette.secondary)
                            }
                            LoginState.Done, LoginState.Idle -> Unit
                        }
                    } else {
                        // Método 1: Pegar cookie o cURL
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            MenuTabPill("Volver al navegador", false, palette.primary) { loginMode = 0 }
                            Text(
                                "En music.youtube.com con tu sesión: F12 → Red (Network) → clic en cualquier petición → Copiar como cURL (o copiar valor de Cookie) y pégalo abajo:",
                                style = OtoType.rowSub,
                                color = Color.White.copy(alpha = 0.62f),
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .border(1.dp, if (cookieFeedback != null) palette.secondary.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                BasicTextField(
                                    value = cookieInput,
                                    onValueChange = { cookieInput = it; cookieFeedback = null },
                                    singleLine = true,
                                    textStyle = TextStyle(fontFamily = OtoFontFamily, color = Color.White, fontSize = 13.sp),
                                    cursorBrush = SolidColor(palette.primary),
                                    decorationBox = { inner ->
                                        if (cookieInput.isBlank()) {
                                            Text("Pega aquí las cookies (con SAPISID) o el comando cURL…", color = Color.White.copy(alpha = 0.36f), fontSize = 13.sp)
                                        }
                                        inner()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                MenuTabPill(if (connectingCookie) "Conectando…" else "Conectar", true, palette.primary) {
                                    if (cookieInput.isNotBlank() && !connectingCookie) {
                                        connectingCookie = true
                                        cookieFeedback = null
                                        scope.launch {
                                            login.signInWithCookie(cookieInput)
                                                .onSuccess {
                                                    cookieInput = ""
                                                    connectingCookie = false
                                                }
                                                .onFailure {
                                                    cookieFeedback = it.message ?: "No se pudo conectar"
                                                    connectingCookie = false
                                                }
                                        }
                                    }
                                }
                            }
                            cookieFeedback?.let {
                                Text(it, style = OtoType.rowSub, color = palette.secondary)
                            }
                        }
                    }
                }
            }
        }

        if(session!=null) item {
            val localLists by prefs.playlists.collectAsState(initial=emptyList())
            CloudChoices(cloud,localLists)
        }
        if (accountOnly) return@LazyColumn

        // 2. IMPORTAR DE SPOTIFY
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .border(1.dp, palette.secondary.copy(alpha = 0.2f), RoundedCornerShape(18.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(MobileIcons.libraryMusic, null, tint = palette.secondary)
                    Text("Importar de Spotify", style = OtoType.rowTitle, color = Color.White)
                }
                Text(
                    importSummary(importState),
                    style = OtoType.rowSub,
                    color = Color.White.copy(alpha = 0.62f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    MenuTabPill("Abrir importador completo…", true, palette.secondary) {
                        onOpenImport()
                    }
                }
            }
        }

        // 3. AUDIO Y CALIDAD
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Audio y calidad", style = OtoType.rowTitle, color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MenuTabPill("Auto", qualityMode == QualityMode.Auto, palette.primary) {
                        scope.launch { prefs.setQuality(QualityMode.Auto) }
                    }
                    MenuTabPill("Máxima", qualityMode == QualityMode.Max, palette.primary) {
                        scope.launch { prefs.setQuality(QualityMode.Max) }
                    }
                    MenuTabPill(if (dataSaver) "Ahorro de datos: sí" else "Ahorro de datos: no", dataSaver, palette.tertiary) {
                        scope.launch { prefs.setDataSaver(!dataSaver) }
                    }
                }
                Text(
                    if (qualityMode == QualityMode.Auto) "La mejor calidad que aguante tu conexión. Se elige al empezar cada canción."
                    else "Siempre la mejor calidad disponible (Opus 256/160k).",
                    style = OtoType.rowSub,
                    color = Color.White.copy(alpha = 0.62f),
                )
                Spacer(Modifier.height(4.dp))
                Text("Mezcla inteligente", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.62f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmartMixMode.entries.forEach { mode ->
                        MenuTabPill(mode.label, smartMixMode == mode, palette.secondary) {
                            scope.launch { prefs.setSmartMixMode(mode) }
                        }
                    }
                }
                Text("Fundido entre canciones (crossfade)", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.62f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Sin fundido", 3 to "3s", 6 to "6s", 10 to "10s").forEach { (secs, label) ->
                        MenuTabPill(label, crossfade == secs, palette.secondary) {
                            scope.launch { prefs.setCrossfade(secs) }
                        }
                    }
                }
            }
        }

        // 4. REPRODUCCIÓN (SHUFFLE Y LOOP)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Reproducción", style = OtoType.rowTitle, color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MenuTabPill(if (shuffle) "Aleatorio: activo" else "Aleatorio: apagado", shuffle, palette.primary) {
                        onSetShuffle(!shuffle)
                    }
                    MenuTabPill(if (loop) "Repetir: activo" else "Repetir: apagado", loop, palette.primary) {
                        onSetLoop(!loop)
                    }
                }
                Text(
                    if (loop) "Al acabar la lista o cola de reproducción, vuelve a empezar desde la primera."
                    else "Al acabar la lista, continúan recomendaciones automáticas parecidas.",
                    style = OtoType.rowSub,
                    color = Color.White.copy(alpha = 0.62f),
                )
            }
        }

        // 5. PANTALLA Y VISUALIZACIÓN
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Pantalla y visualización", style = OtoType.rowTitle, color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MenuTabPill(
                        if (showRemaining) "Tiempo: restante (-1:23)" else "Tiempo: total (3:45)",
                        showRemaining,
                        palette.primary,
                    ) {
                        scope.launch { prefs.setShowRemaining(!showRemaining) }
                    }
                    MenuTabPill(
                        if (romanize) "Romanización de letras: sí" else "Romanización: no",
                        romanize,
                        palette.secondary,
                    ) {
                        scope.launch { prefs.setRomanize(!romanize) }
                    }
                    MenuTabPill(
                        if (coverBeat) "Carátula al ritmo: sí" else "Carátula al ritmo: no",
                        coverBeat,
                        palette.tertiary,
                    ) {
                        scope.launch { prefs.setCoverBeat(!coverBeat) }
                    }
                }
                Text(
                    "Personaliza cómo se muestran los tiempos en la barra de progreso y la pronunciación en canciones en japonés, coreano o chino.",
                    style = OtoType.rowSub,
                    color = Color.White.copy(alpha = 0.62f),
                )
            }
        }

        // 6. ALMACENAMIENTO Y CACHÉ
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(MobileIcons.downloadOffline, null, tint = palette.primary)
                    Text("Almacenamiento y caché", style = OtoType.rowTitle, color = Color.White)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text("Caché de canciones y carátulas:", style = OtoType.rowSub, color = Color.White.copy(alpha = 0.8f))
                        Text(cacheFormatted, style = OtoType.rowTitle, color = palette.primary)
                    }
                    MenuTabPill("Limpiar caché", false, palette.secondary) {
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                io.github.iaguito22.oto.desktop.DesktopCache.clearUserCache()
                                cacheSizeBytes = io.github.iaguito22.oto.desktop.DesktopCache.clearableBytes()
                            }
                        }
                    }
                }
                // «Espacio en el móvil» del móvil, pero con el disco del ordenador: lo descargado no se toca.
                SpaceRowDesktop(palette = palette)
            }
        }

        // 7. ATAJOS DE TECLADO
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.Tune, null, tint = palette.primary)
                    Text("Atajos de teclado en el escritorio", style = OtoType.rowTitle, color = Color.White)
                }
                val shortcuts = listOf(
                    "Espacio" to "Reproducir / Pausar",
                    "N  /  Ctrl+→" to "Canción siguiente",
                    "P  /  Ctrl+←" to "Canción anterior",
                    "←  /  →" to "Retroceder / Avanzar ±5s",
                    "↑  /  ↓  /  Rueda" to "Volumen ±4% (en carátula)",
                    "M" to "Silenciar / Restaurar",
                    "L" to "Guardar en Me gusta",
                    "B" to "Guardar canción en lista",
                    "Ctrl+K  /  Ctrl+F" to "Abrir / Cerrar menú",
                    "F11" to "Pantalla completa",
                    "Tab" to "Alternar Tu música / Explorar",
                    "Escape" to "Cerrar modal o cajón",
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    shortcuts.forEach { (key, desc) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = key,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = palette.primary,
                            )
                            Text(
                                text = desc,
                                fontSize = 12.sp,
                                color = Color.White.copy(alpha = 0.62f),
                            )
                        }
                    }
                }
            }
        }

        // 8. ACERCA DE OTO
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "Oto${System.getProperty("jpackage.app-version")?.let { " $it" }.orEmpty()} · GPL-3.0",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White.copy(alpha = 0.62f),
                )
                Text(
                    "Con InnerTubeX y partes de Metrolist. Letras de lyricsplus, NetEase, LRCLIB y YouTube Music.\ngithub.com/iaguito22/oto",
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.36f),
                )
            }
        }
    }
}

/** Lo que ocupa el disco del ordenador, con una barra hasta su total. */
@Composable
private fun SpaceRowDesktop(palette: ArtworkPalette) {
    var used by remember { mutableStateOf<Long?>(null) }
    var total by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val root = java.io.File(System.getProperty("user.home") ?: "/")
            total = root.totalSpace
            used = (root.totalSpace - root.usableSpace).coerceAtLeast(0L)
        }
    }
    val fill by animateFloatAsState(
        targetValue = if (total > 0L) ((used ?: 0L).toFloat() / total).coerceIn(0f, 1f) else 0f,
        animationSpec = tween(Motion.SPATIAL, easing = Motion.Standard),
        label = "diskSpace",
    )
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(MobileIcons.folder, null, tint = palette.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Espacio en el disco", style = OtoType.rowTitle, color = Color.White)
        }
        Text(
            text = when (val u = used) {
                null -> "Midiendo…"
                else -> "${humanBytes(u)} usados de ${humanBytes(total)}. Lo descargado no se toca."
            },
            style = OtoType.rowSub,
            color = Color.White.copy(alpha = 0.62f),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f)),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fill)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.62f)),
            )
        }
    }
}

private fun humanBytes(n: Long): String =
    if (n >= 1L shl 30) "%.1f GB".format(n / (1L shl 30).toDouble())
    else "${(n + (1L shl 19)) shr 20} MB"
