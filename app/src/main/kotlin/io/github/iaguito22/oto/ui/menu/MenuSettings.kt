package io.github.iaguito22.oto.ui.menu

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.iaguito22.oto.BuildConfig
import io.github.iaguito22.oto.CROSSFADE_CHOICES
import io.github.iaguito22.oto.DropStyle
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.SmartMixMode
import io.github.iaguito22.oto.StemMixMode
import io.github.iaguito22.oto.QualityMode
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.Storage
import io.github.iaguito22.oto.dj.stems.StemModelManager
import io.github.iaguito22.oto.dj.stems.StemModelState
import io.github.iaguito22.oto.importer.ImportSource
import io.github.iaguito22.oto.playback.PlayerConnection
import io.github.iaguito22.oto.playback.SleepTimer
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Aleatorio y bucle por defecto para las listas nuevas (las ya usadas recuerdan cómo las dejaste). */
@Composable
private fun PlaybackSettings(prefs: Prefs) {
    val scope = rememberCoroutineScope()
    val shuffle by prefs.shuffle.collectAsStateWithLifecycle(initialValue = null)
    val loop by prefs.loop.collectAsStateWithLifecycle(initialValue = null)
    val s = shuffle ?: return
    ToggleRow(R.drawable.ic_shuffle, "Aleatorio", "Las listas nuevas empiezan mezcladas. Cada una recuerda cómo la dejaste.", s) {
        scope.launch { prefs.setShuffle(!s) }
    }
    val l = loop ?: return
    SettingsDivider()
    ToggleRow(
        R.drawable.ic_repeat, "Repetir la lista",
        if (l) "Al acabar una lista nueva, vuelve a empezar." else "Al acabar una lista nueva, siguen canciones parecidas.",
        l,
    ) { scope.launch { prefs.setLoop(!l) } }
}

private val SLEEP_MINUTES = listOf(15, 30, 60)

/** El temporizador para dormir (ver [SleepTimer]). Con el ordenador sonando, se le para a él; ahí, solo por minutos. */
@Composable
private fun SleepRow(app: OtoApp) {
    val timer = app.sleepTimer
    val mode by timer.mode.collectAsStateWithLifecycle()
    val remote by app.devices.following.collectAsStateWithLifecycle()
    val m = mode
    val left by produceState(0, m) {
        if (m is SleepTimer.Mode.Minutes) while (true) {
            value = SleepTimer.minutesLeft(m.endsAt, android.os.SystemClock.elapsedRealtime())
            delay(1_000)
        }
    }
    val options = listOf("No", "15 min", "30 min", "1 h") + if (remote == null || m == SleepTimer.Mode.EndOfSong) listOf("Canción") else emptyList()
    ChoiceRow(
        R.drawable.ic_bedtime, "Temporizador para dormir",
        when (m) {
            null -> "La música se para sola, bajando el volumen poco a poco."
            is SleepTimer.Mode.Minutes -> if (left <= 1) "Se para en menos de un minuto." else "Se para en $left min."
            SleepTimer.Mode.EndOfSong -> "Se para al acabar la canción que suena."
        },
        options,
        when (m) { null -> 0; is SleepTimer.Mode.Minutes -> SLEEP_MINUTES.indexOf(m.minutes) + 1; SleepTimer.Mode.EndOfSong -> 4 },
        58.dp,
    ) { i ->
        when (i) {
            0 -> timer.cancel()
            4 -> timer.endOfSong()
            else -> timer.minutes(SLEEP_MINUTES[i - 1])
        }
    }
}

/** Cómo se ve la pantalla de lo que suena: la gota, el tiempo y la letra. */
@Composable
private fun ScreenSettings(prefs: Prefs) {
    val scope = rememberCoroutineScope()
    val style by prefs.dropStyle.collectAsStateWithLifecycle(initialValue = null)
    val remaining by prefs.showRemaining.collectAsStateWithLifecycle(initialValue = null)
    val romanize by prefs.romanize.collectAsStateWithLifecycle(initialValue = null)
    val beat by prefs.coverBeat.collectAsStateWithLifecycle(initialValue = null)
    val s = style ?: return
    ChoiceRow(
        R.drawable.ic_ring, "Gota",
        when (s) {
            DropStyle.Ring -> "Un aro fino del color de la canción. Lo más limpio."
            DropStyle.Liquid -> "La gota líquida, que se estira al llevarla y late con la música."
            DropStyle.Buttons -> "Botones de siempre en vez de gestos: anterior, pausa, siguiente, Menú, Letra y Cola."
        },
        listOf("Aro", "Líquida", "Botones"), DropStyle.entries.indexOf(s), 80.dp,
    ) { scope.launch { prefs.setDropStyle(DropStyle.entries[it]) } }
    val b = beat ?: return
    SettingsDivider()
    ToggleRow(R.drawable.ic_graphic_eq, "Carátula al ritmo", "La carátula late un poco con los graves de lo que suena.", b) {
        scope.launch { prefs.setCoverBeat(!b) }
    }
    val r = remaining ?: return
    SettingsDivider()
    ToggleRow(R.drawable.ic_timer, "Tiempo que falta", if (r) "A la derecha de la barra, lo que falta (-1:23)." else "A la derecha de la barra, lo que dura (3:45).", r) {
        scope.launch { prefs.setShowRemaining(!r) }
    }
    val rom = romanize ?: return
    SettingsDivider()
    ToggleRow(R.drawable.ic_translate, "Romanización", "La letra en japonés, coreano o chino lleva debajo cómo se lee. También manteniendo la letra.", rom) {
        scope.launch { prefs.setRomanize(!rom) }
    }
}

/** Un ajuste de sí o no: toda la fila se toca. */
@Composable
internal fun ToggleRow(icon: Int, title: String, body: String, on: Boolean, onToggle: () -> Unit) {
    val c = Oto.colors
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .toggleable(value = on, role = Role.Switch) {
                haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                onToggle()
            }
            .padding(horizontal = Space.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIcon(icon)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = OtoType.rowTitle, color = c.text)
            AnimatedContent(body, transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) }, label = "toggleBody") {
                Text(it, style = OtoType.rowSub, color = c.textMuted)
            }
        }
        Spacer(Modifier.width(10.dp))
        SettingsSwitch(on)
    }
}

/** Un ajuste con varias opciones: debajo de la explicación, un selector cuyo indicador se desliza a lo elegido. */
@Composable
private fun ChoiceRow(icon: Int, title: String, body: String, options: List<String>, selected: Int, width: Dp, onSelect: (Int) -> Unit) {
    val c = Oto.colors
    val haptics = LocalHapticFeedback.current
    val at by animateFloatAsState(selected.toFloat(), spring(dampingRatio = 0.8f, stiffness = 500f), label = "choice")
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(icon)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = OtoType.rowTitle, color = c.text)
            AnimatedContent(body, transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) }, label = "choiceBody") {
                Text(it, style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = 2.dp, bottom = Space.sm))
            }
            Row(
                Modifier
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(c.field)
                    .drawBehind {
                        val w = size.width / options.size
                        drawRoundRect(c.accent.copy(alpha = 0.22f), Offset(w * at + 3.dp.toPx(), 3.dp.toPx()), Size(w - 6.dp.toPx(), size.height - 6.dp.toPx()), CornerRadius(size.height))
                    },
            ) {
                options.forEachIndexed { i, label ->
                    Box(
                        Modifier
                            .width(width)
                            .height(36.dp)
                            .clip(CircleShape)
                            .clickable(remember { MutableInteractionSource() }, null) {
                                if (i != selected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                onSelect(i)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        val fg by animateColorAsState(if (i == selected) c.text else c.textMuted, tween(Motion.EFFECTS), label = "choiceFg")
                        Text(label, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = fg)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsGroup(label: String, content: @Composable ColumnScope.() -> Unit) {
    val c = Oto.colors
    Text(label, style = OtoType.rowSub.copy(fontWeight = FontWeight.Medium), color = c.textMuted,
        modifier = Modifier.padding(start = Space.md, top = Space.md, bottom = 6.dp))
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.field.copy(alpha = 0.055f))
        .border(1.dp, c.line.copy(alpha = 0.045f), shape), content = content)
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(Modifier.padding(start = 54.dp, end = Space.md), thickness = 0.5.dp, color = Oto.colors.line)
}

@Composable
internal fun SettingsSwitch(on: Boolean) {
    val c = Oto.colors
    val position by animateFloatAsState(if (on) 1f else 0f, Motion.spatialFast(), label = "switch")
    val track by animateColorAsState(if (on) c.accent else c.text.copy(alpha = 0.18f), tween(Motion.EFFECTS), label = "track")
    Box(Modifier.size(38.dp, 23.dp).clip(CircleShape).background(track).drawBehind {
        val r = size.height / 2f
        drawCircle(if (on) c.onAccent else c.text, r - 3.dp.toPx(), Offset(r + (size.width - 2*r) * position, r))
    })
}

@Composable
internal fun Settings(connection: PlayerConnection, onBack: () -> Unit, onTutorial: () -> Unit, onImport: () -> Unit, onImportYouTube: () -> Unit, onAccount: () -> Unit, onReport: () -> Unit) {
    val c = Oto.colors
    Column(Modifier.fillMaxSize().padding(horizontal = Space.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
            Text("Ajustes", style = OtoType.title, color = c.text)
        }
        val app = LocalContext.current.applicationContext as OtoApp
        val state by app.importer.state.collectAsStateWithLifecycle()
        val session by app.account.session.collectAsStateWithLifecycle()
        // LazyColumn: evita componer y medir todos los grupos de ajustes a la vez al abrir o hacer scroll.
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = Space.xs)) {
            item(key = "account") {
                SettingsGroup("Cuenta y conexión") {
                    SettingRow(
                        R.drawable.ic_account_circle,
                        "Cuenta de YouTube Music",
                        session?.let { listOfNotNull(it.name.ifEmpty { null }, it.email).joinToString(" · ").ifEmpty { "Has entrado" } }
                            ?: "Sin cuenta: recomendaciones de visitante",
                        onClick = onAccount,
                    )
                    SettingsDivider()
                    SettingRow(R.drawable.ic_playlist_add, "Importar de Spotify", importSummary(state, ImportSource.Spotify), onClick = onImport)
                    SettingsDivider()
                    SettingRow(R.drawable.ic_playlist_add, "Importar de YouTube Music", importSummary(state, ImportSource.YouTube), onClick = onImportYouTube)
                }
            }
            item(key = "audio") { SettingsGroup("Audio") { AudioSettings(app.prefs) } }
            item(key = "playback") {
                SettingsGroup("Reproducción") {
                    // Siempre a la vista y juntas: sin el modelo, las mejores transiciones no salen.
                    SmartMixRow(app.prefs)
                    StemMixDetails(app)
                    SettingsDivider()
                    CrossfadeRow(app.prefs)
                    SettingsDivider()
                    PlaybackSettings(app.prefs)
                    SettingsDivider()
                    SleepRow(app)
                }
            }
            item(key = "appearance") { SettingsGroup("Apariencia") { ScreenSettings(app.prefs) } }
            item(key = "storage") {
                SettingsGroup("Almacenamiento") {
                    SpaceRow(app)
                    SettingsDivider()
                    LibraryCopiesRow(app)
                }
            }
            item(key = "about") {
                SettingsGroup("Oto") {
                    if (io.github.iaguito22.oto.ui.isla.supportsAndroidUpdates) {
                        val checkUpdates by app.prefs.checkUpdates.collectAsStateWithLifecycle(initialValue = true)
                        val scope = rememberCoroutineScope()
                        ToggleRow(R.drawable.ic_download, "Buscar actualizaciones", "Avisa cuando hay una versión nueva de Oto.", checkUpdates) {
                            scope.launch { app.prefs.setCheckUpdates(!checkUpdates) }
                        }
                    }
                    SettingRow(R.drawable.ic_swipe_up, "Ver los gestos otra vez", "Tutorial de inicio", onClick = onTutorial)
                    SettingsDivider()
                    SettingRow(R.drawable.ic_bug_report, "Reportar un error", "Abre un issue en GitHub con tu cuenta y los registros", onClick = onReport)
                }
            }
            item(key = "footer") {
                // Al final de todo, no fijo debajo de los ajustes.
                Text(
                    "Oto ${BuildConfig.VERSION_NAME} · GPL-3.0\nCon InnerTubeX y partes de Metrolist.\nLetras de lyricsplus, NetEase, LRCLIB y YouTube Music.\ngithub.com/iaguito22/oto",
                    style = OtoType.rowSub, color = c.textFaint, modifier = Modifier.padding(start = Space.md, end = Space.md, top = Space.lg, bottom = Space.lg),
                )
            }
        }
    }
}

/** Como las pestañas del Menú: una píldora con [options] y un indicador que se desliza a la elegida. */
@Composable
private fun SegmentedChoice(
    options: List<String>,
    selected: Int,
    label: String,
    optionWidth: androidx.compose.ui.unit.Dp = 78.dp,
    onSelect: (Int) -> Unit,
) {
    val c = Oto.colors
    val at by animateFloatAsState(selected.toFloat(), spring(dampingRatio = 0.8f, stiffness = 500f), label = label)
    Row(
        Modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(c.field)
            .drawBehind {
                val w = size.width / options.size
                drawRoundRect(c.accent.copy(alpha = 0.22f), Offset(w * at + 3.dp.toPx(), 3.dp.toPx()), Size(w - 6.dp.toPx(), size.height - 6.dp.toPx()), CornerRadius(size.height))
            },
    ) {
        options.forEachIndexed { i, text ->
            Box(
                Modifier
                    .width(optionWidth)
                    .height(36.dp)
                    .clip(CircleShape)
                    .clickable(remember { MutableInteractionSource() }, null) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                val fg by animateColorAsState(if (i == selected) c.text else c.textMuted, tween(Motion.EFFECTS), label = "${label}Fg")
                Text(text, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = fg)
            }
        }
    }
}

/** Calidad del audio (Auto o Máxima), la de Android Auto y ahorro de datos. Lo cambiado vale desde la siguiente canción. */
@Composable
private fun AudioSettings(prefs: Prefs) {
    val c = Oto.colors
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val mode by prefs.quality.collectAsStateWithLifecycle(initialValue = null)
    // Sin valor todavía: Unit. Luego null («Igual») o la elegida para el coche.
    val car by prefs.carQuality.collectAsStateWithLifecycle(initialValue = Unit)
    val saver by prefs.dataSaver.collectAsStateWithLifecycle(initialValue = null)
    val m = mode ?: return
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(R.drawable.ic_high_quality)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Calidad del audio", style = OtoType.rowTitle, color = c.text, modifier = Modifier.weight(1f))
                SegmentedChoice(listOf("Auto", "Máxima"), m.ordinal, "quality") { i ->
                    val q = QualityMode.entries[i]
                    if (q != m) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    scope.launch { prefs.setQuality(q) }
                }
            }
            AnimatedContent(
                targetState = m,
                transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) },
                label = "qualityBody",
            ) { q ->
                Text(
                    if (q == QualityMode.Auto) "Se adapta a tu conexión al iniciar cada tema."
                    else "Máxima calidad, aunque tarde más en empezar.",
                    style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = Space.xs),
                )
            }
        }
    }
    val carValue = car
    if (carValue !is Unit) {
        // Sin elegir (null), el coche usa la del móvil: se enseña esa hasta que se elija otra.
        val carMode = (carValue as QualityMode?) ?: m
        SettingsDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
            SettingIcon(R.drawable.ic_speaker)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Calidad Android Auto", style = OtoType.rowTitle, color = c.text, modifier = Modifier.weight(1f))
                    SegmentedChoice(listOf("Auto", "Máxima"), carMode.ordinal, "carQuality") { i ->
                        val q = QualityMode.entries[i]
                        if (q != carMode) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        scope.launch { prefs.setCarQuality(q) }
                    }
                }
                AnimatedContent(
                    targetState = carMode,
                    transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 40)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) },
                    label = "carQualityBody",
                ) { q ->
                    Text(
                        if (q == QualityMode.Auto) "En el coche se adapta a la cobertura al iniciar cada tema."
                        else "En el coche, máxima calidad aunque tarde más en empezar.",
                        style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = Space.xs),
                    )
                }
            }
        }
    }
    val on = saver ?: return
    SettingsDivider()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .toggleable(value = on, role = Role.Switch) {
                haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                scope.launch { prefs.setDataSaver(!on) }
            }
            .padding(horizontal = Space.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIcon(R.drawable.ic_data_saver_on)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Ahorro de datos", style = OtoType.rowTitle, color = c.text)
            Text("Con datos móviles, limita la precarga y evita descargar la IA y candidatas extra del DJ. Descargas solo por wifi.", style = OtoType.rowSub, color = c.textMuted)
        }
        Spacer(Modifier.width(10.dp))
        SettingsSwitch(on)
    }
}

/** Mezcla inteligente: curvas al ritmo, cruce de graves y transiciones inteligentes entre canciones. */
@Composable
private fun SmartMixRow(prefs: Prefs) {
    val c = Oto.colors
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val mode by prefs.smartMixMode.collectAsStateWithLifecycle(initialValue = SmartMixMode.Always)
    val choices = SmartMixMode.entries
    val at by animateFloatAsState(mode.ordinal.toFloat(), spring(dampingRatio = 0.8f, stiffness = 500f), label = "smartMix")
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(R.drawable.ic_graphic_eq)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Mezcla inteligente", style = OtoType.rowTitle, color = c.text)
            Text("Une las canciones al ritmo, con filtros y cruce de graves. Si no se aplica, se usa el fundido.",
                style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = 2.dp, bottom = Space.sm))
            Row(Modifier.fillMaxWidth().height(36.dp).clip(CircleShape).background(c.field).drawBehind {
                val width = size.width / choices.size
                drawRoundRect(c.accent.copy(alpha = 0.22f), Offset(width * at + 3.dp.toPx(), 3.dp.toPx()), Size(width - 6.dp.toPx(), size.height - 6.dp.toPx()), CornerRadius(size.height))
            }) {
                choices.forEach { choice ->
                    Box(Modifier.weight(1f).height(36.dp).clip(CircleShape).clickable(remember { MutableInteractionSource() }, null) {
                        if (choice != mode) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        scope.launch { prefs.setSmartMixMode(choice) }
                    }, contentAlignment = Alignment.Center) {
                        val fg by animateColorAsState(if (choice == mode) c.text else c.textMuted, tween(Motion.EFFECTS), label = "smartMixFg")
                        Text(choice.label, style = OtoType.rowSub, color = fg, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
internal fun StemUpdate(app: OtoApp) {
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(app) {
        open = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            app.prefs.shouldOfferStems(info.lastUpdateTime > info.firstInstallTime)
        }
    }
    if (!open) return
    fun close() {
        open = false
        app.scope.launch { app.prefs.finishStemIntro(null) }
    }
    val c = Oto.colors
    androidx.compose.ui.window.Dialog(onDismissRequest = ::close,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.padding(14.dp).widthIn(max = 480.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(androidx.compose.ui.graphics.lerp(c.base, c.glass.copy(alpha = 1f), 0.22f))
            .verticalScroll(rememberScrollState()).padding(vertical = Space.md)) {
            Text("NOVEDAD", style = OtoType.rowSub, color = c.accent,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                letterSpacing = androidx.compose.ui.unit.TextUnit(1.5f, androidx.compose.ui.unit.TextUnitType.Sp),
                modifier = Modifier.padding(start = Space.md, top = 4.dp, bottom = 4.dp))
            SmartMixRow(app.prefs)
            Box(Modifier.fillMaxWidth().padding(horizontal = Space.md).height(1.dp).background(c.text.copy(alpha = 0.09f)))
            StemMixDetails(app)
            Text("Listo", style = OtoType.rowTitle, color = c.accent,
                modifier = Modifier.align(Alignment.End).padding(end = Space.md, top = Space.sm)
                    .clip(CircleShape).background(c.accent.copy(alpha = 0.14f))
                    .clickable { close() }.padding(horizontal = 22.dp, vertical = 10.dp))
        }
    }
}

/** Separación vocal local (ONNX MDX-Net): cuándo se usa y descarga bajo demanda del modelo. */
@Composable
private fun StemMixDetails(app: OtoApp) {
    val stemMode by app.player.stemMixMode.collectAsStateWithLifecycle()
    val stemState by app.player.stemModelState.collectAsStateWithLifecycle()
    val c = Oto.colors
    val haptics = LocalHapticFeedback.current
    val smart by app.prefs.smartMixMode.collectAsStateWithLifecycle(initialValue = SmartMixMode.Always)
    val enabled = smart != SmartMixMode.Off
    val choices = StemMixMode.entries
    val at by animateFloatAsState(stemMode.ordinal.toFloat(), spring(dampingRatio = 0.8f, stiffness = 500f), label = "stemMix")
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(R.drawable.ic_graphic_eq)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Separación vocal", style = OtoType.rowTitle, color = c.text)
            Text(
                if (!enabled) "Activa la mezcla inteligente para usar la separación vocal." else when (stemMode) {
                    StemMixMode.Off -> "Desactivada: las mezclas usan solo ecualizador, eco y filtros."
                    StemMixMode.DjOnly -> "Separa la voz de la música para que no se pisen dos cantantes al mezclar. Solo en el DJ."
                    StemMixMode.Always -> if (smart == SmartMixMode.Always && stemState is StemModelState.Ready)
                        "Separa la voz de la música para que no se pisen dos cantantes al mezclar. En aleatorio, acerca un poco las canciones que encajan."
                        else "Separa la voz de la música para que no se pisen dos cantantes al mezclar."
                },
                style = OtoType.rowSub,
                color = c.textMuted,
                modifier = Modifier.padding(top = 2.dp, bottom = Space.sm),
            )
            Row(Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.38f }.fillMaxWidth().height(36.dp).clip(CircleShape).background(c.field).drawBehind {
                val width = size.width / choices.size
                drawRoundRect(c.accent.copy(alpha = 0.22f), Offset(width * at + 3.dp.toPx(), 3.dp.toPx()), Size(width - 6.dp.toPx(), size.height - 6.dp.toPx()), CornerRadius(size.height))
            }) {
                choices.forEach { choice ->
                    Box(Modifier.weight(1f).height(36.dp).clip(CircleShape).clickable(remember { MutableInteractionSource() }, null, enabled = enabled) {
                        if (choice != stemMode) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        app.player.setStemMixMode(choice)
                    }, contentAlignment = Alignment.Center) {
                        val fg by animateColorAsState(if (choice == stemMode) c.text else c.textMuted, tween(Motion.EFFECTS), label = "stemMixFg")
                        Text(choice.label, style = OtoType.rowSub, color = fg, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(Space.sm))
            when (val s = stemState) {
                StemModelState.NotInstalled -> {
                    // Aviso de que falta el modelo: qué se pierde sin él, cuánto ocupa y el botón para bajarlo.
                    val amber = Color(0xFFFFCF7A)
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(amber.copy(alpha = 0.12f)).padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Falta el modelo para las mejores transiciones", style = OtoType.rowTitle, color = c.text)
                            Text(
                                "Sin él, Oto mezcla solo con filtros y ecualizador. Se descarga una vez (unos ${StemModelManager.APPROX_SIZE_MB} MB) y funciona en tu móvil.",
                                style = OtoType.rowSub, color = c.textMuted,
                            )
                        }
                        Row(
                            Modifier.clip(CircleShape).background(c.accent).clickable { app.player.downloadStemModel() }.padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(painterResource(R.drawable.ic_download), null, Modifier.size(16.dp), tint = c.onAccent)
                            Text("Descargar", style = OtoType.rowTitle, color = c.onAccent)
                        }
                    }
                }
                is StemModelState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Descargando modelo… ${(s.progress * 100f).toInt()} %", style = OtoType.rowSub, color = c.text, modifier = Modifier.weight(1f))
                        Text(
                            "Cancelar",
                            style = OtoType.rowSub,
                            color = c.textMuted,
                            modifier = Modifier.clip(CircleShape).background(c.field)
                                .clickable { app.player.cancelStemModelDownload() }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { s.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = c.accent,
                        trackColor = c.field,
                    )
                }
                is StemModelState.Ready -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    val mb = (s.sizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
                    Text("Modelo instalado ($mb MB)", style = OtoType.rowSub, color = c.accent, modifier = Modifier.weight(1f))
                    Text(
                        "Eliminar",
                        style = OtoType.rowSub,
                        color = Color(0xFFFF6B6B),
                        modifier = Modifier.clip(CircleShape).background(c.field)
                            .clickable { app.player.deleteStemModel() }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                is StemModelState.Error -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Text(s.message, style = OtoType.rowSub, color = Color(0xFFFF6B6B), modifier = Modifier.weight(1f))
                    Text(
                        "Reintentar",
                        style = OtoType.rowSub,
                        color = c.accent,
                        modifier = Modifier.clip(CircleShape).background(c.accent.copy(alpha = 0.16f))
                            .clickable { app.player.downloadStemModel() }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/** Cuántos segundos se funden una canción y la siguiente (ver [io.github.iaguito22.oto.playback.Crossfade]). */
@Composable
private fun CrossfadeRow(prefs: Prefs) {
    val c = Oto.colors
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val secs by prefs.crossfade.collectAsStateWithLifecycle(initialValue = null)
    val smart by prefs.smartMix.collectAsStateWithLifecycle(initialValue = true)
    val now = secs ?: return
    val at by animateFloatAsState(CROSSFADE_CHOICES.indexOf(now).coerceAtLeast(0).toFloat(), spring(dampingRatio = 0.8f, stiffness = 500f), label = "crossfade")
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(R.drawable.ic_transition_fade)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Fundido entre canciones", style = OtoType.rowTitle, color = c.text)
            Text(
                when {
                    smart -> if (now == 0) "Sin fundido cuando no hay mezcla inteligente."
                    else "Fundido de $now s cuando no hay mezcla inteligente."
                    now == 0 -> "Cada canción acaba del todo antes de que empiece la siguiente."
                    else -> "Se solapan $now s al acabar el tema, salvo si lo saltas."
                },
                style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = 2.dp, bottom = Space.sm),
            )
            // Como el de la calidad: el indicador se desliza a lo elegido.
            Row(
                Modifier.fillMaxWidth()
                    .height(36.dp)
                    .clip(CircleShape)
                    .background(c.field)
                    .drawBehind {
                        val w = size.width / CROSSFADE_CHOICES.size
                        drawRoundRect(c.accent.copy(alpha = 0.22f), Offset(w * at + 3.dp.toPx(), 3.dp.toPx()), Size(w - 6.dp.toPx(), size.height - 6.dp.toPx()), CornerRadius(size.height))
                    },
            ) {
                CROSSFADE_CHOICES.forEach { n ->
                    Box(
                        Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(CircleShape)
                            .clickable(remember { MutableInteractionSource() }, null) {
                                if (n != now) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                scope.launch { prefs.setCrossfade(n) }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        val fg by animateColorAsState(if (n == now) c.text else c.textMuted, tween(Motion.EFFECTS), label = "crossfadeFg")
                        Text(if (n == 0) "No" else "$n s", style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = fg)
                    }
                }
            }
        }
    }
}

/**
 * Lo que ocupa Oto en el móvil, con una barra hasta su tope (ver [Storage]). Se vacía con su botón y un segundo toque:
 * antes bastaba rozar la fila.
 */
@Composable
private fun SpaceRow(app: OtoApp) {
    val c = Oto.colors
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var used by remember { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(confirm) { if (confirm) { delay(3000); confirm = false } }
    LaunchedEffect(clearing) { if (!clearing) used = withContext(Dispatchers.IO) { Storage.used(app) } }
    val body = when {
        clearing -> "Vaciando…"
        used == null -> "Midiendo…"
        else -> "${bytes(used!!)} de ${bytes(Storage.TOTAL_BYTES)}. Lo descargado no cuenta ni se toca."
    }
    val fill by animateFloatAsState(((used ?: 0L).toFloat() / Storage.TOTAL_BYTES).coerceIn(0f, 1f), tween(Motion.SPATIAL, easing = Motion.Standard), label = "space")
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 10.dp)) {
        SettingIcon(R.drawable.ic_hard_drive)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Espacio en el móvil", style = OtoType.rowTitle, color = c.text, modifier = Modifier.weight(1f))
                val fg by animateColorAsState(if (confirm) DANGER else c.text, tween(Motion.EFFECTS), label = "clearFg")
                Text(
                    if (confirm) "Toca otra vez" else "Vaciar", style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = fg,
                    modifier = Modifier
                        .graphicsLayer { alpha = if (clearing || used == 0L) 0.4f else 1f }
                        .clip(CircleShape)
                        .background(c.field)
                        .clickable(remember { MutableInteractionSource() }, ripple(color = c.text)) {
                            if (clearing || used == 0L) return@clickable
                            if (!confirm) { confirm = true; return@clickable }
                            confirm = false
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            clearing = true
                            scope.launch {
                                withContext(Dispatchers.IO) { Storage.clear(app, app.player.state.value.id) }
                                clearing = false
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            Text(body, style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(top = 2.dp))
            Box(Modifier.padding(top = Space.sm).fillMaxWidth().height(6.dp).clip(CircleShape).background(c.field)) {
                Box(Modifier.fillMaxWidth(fill).fillMaxHeight().clip(CircleShape).background(c.textMuted))
            }
        }
    }
}

/** 231 MB, 1,3 GB. */
internal fun bytes(n: Long): String =
    if (n >= 1L shl 30) "%.1f GB".format(n / (1L shl 30).toDouble()) else "${(n + (1L shl 19)) shr 20} MB"

@Composable
internal fun SettingRow(icon: Int, title: String, body: String, expanded: Boolean = false, onClick: () -> Unit) {
    val c = Oto.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.lg))
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick)
            .padding(horizontal = Space.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingIcon(icon)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = OtoType.rowTitle, color = c.text)
            Text(body, style = OtoType.rowSub, color = c.textMuted)
        }
        val angle by animateFloatAsState(if (expanded) 90f else 0f, Motion.spatialFast(), label = "details")
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(18.dp).graphicsLayer { rotationZ = angle }, tint = c.textMuted)
    }
}

/** El icono de un ajuste: en una pastilla redonda del color de lo que suena. */
@Composable
private fun SettingIcon(icon: Int) {
    val c = Oto.colors
    Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(c.accent.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(19.dp), tint = c.accent)
    }
}
