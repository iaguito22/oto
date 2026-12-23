package io.github.iaguito22.oto.desktop.ui

import io.github.iaguito22.oto.sizeLabel
import io.github.iaguito22.oto.desktop.ShellMode
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.account.Session
import io.github.iaguito22.oto.dj.stems.StemModelManager
import io.github.iaguito22.oto.dj.stems.StemModelState
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.desktop.supportsDesktopShortcut
import io.github.iaguito22.oto.desktop.isWindowsDesktop
import io.github.iaguito22.oto.desktop.DesktopGraphics
import io.github.iaguito22.oto.desktop.JavaMode
import io.github.iaguito22.oto.desktop.RamSaverState
import io.github.iaguito22.oto.desktop.desktopVersion
import io.github.iaguito22.oto.desktop.DesktopPreferences
import io.github.iaguito22.oto.desktop.LocalDesktopShortcutCapture
import io.github.iaguito22.oto.desktop.playback.VisualsBridge
import io.github.iaguito22.oto.desktop.playback.VisualsOutput
import io.github.iaguito22.oto.importer.ImportSource
import io.github.iaguito22.oto.importer.ImportState
import io.github.iaguito22.oto.report.BugReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ajustes con el aspecto y los textos del móvil; lo exclusivo del ordenador (atajo, fondo, RAM) en su sitio. */
@Composable
internal fun SettingsSpace(prefs:Prefs,player:DesktopPlayerConnection,palette:ArtworkPalette,session:Session?,importState:ImportState,artworkBackground:Boolean,onArtworkBackground:(Boolean)->Unit,backdropOpacity:Float,onBackdropOpacity:(Float)->Unit,shortcut:String,shortcutIssue:String?,onShortcut:(String)->Unit,onAccount:()->Unit,onImport:()->Unit,onQuit:(()->Unit)?=null,onImportYouTube:()->Unit={},sessionLocked:Boolean=false,extras:Boolean=false,onExtras:(Boolean)->Unit={}) {
    val scope=rememberCoroutineScope()
    val accent=palette.primary
    val quality by prefs.quality.collectAsState(initial=QualityMode.Auto)
    val saver by prefs.dataSaver.collectAsState(initial=false)
    val ramSaver by prefs.ramSaver.collectAsState(initial=RamSaverState.active.value)
    val checkUpdates by prefs.checkUpdates.collectAsState(initial=true)
    // Como en el móvil: aleatorio y bucle de Ajustes son los de las listas nuevas; cada lista recuerda los suyos.
    val shuffle by prefs.shuffle.collectAsState(initial=true)
    val loop by prefs.loop.collectAsState(initial=false)
    val beat by prefs.coverBeat.collectAsState(initial=true)
    val remaining by prefs.showRemaining.collectAsState(initial=false)
    val romanize by prefs.romanize.collectAsState(initial=true)
    val crossfade by prefs.crossfade.collectAsState(initial = DEFAULT_CROSSFADE)
    // Fuera de la lista: leído en su sección, valdría «Siempre» un instante cada vez que entra, y la página daría un salto.
    val mixMode by prefs.smartMixMode.collectAsState(initial = SmartMixMode.Always)
    val np by player.state.collectAsState()
    val nowId=np.id
    var reportOpen by remember { mutableStateOf(false) }
    if (reportOpen) DesktopReportDialog(accent) { reportOpen = false }
    // Extras (beta): las luces del laboratorio y el fondo de escritorio vivo
    // Las luces solo salen si este PC tiene el laboratorio, o si ya estaban encendidas (para poder apagarlas).
    val lights = remember { VisualsBridge.labDir() != null || VisualsBridge.enabled }
    if (extras) { ExtrasSpace(accent, onBack = { onExtras(false) }) { if (lights) item { LightsExtrasSettings(accent) } }; return }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=32.dp+LocalFloatingDockInset.current)) {
        item { SettingsHeading("Interfaz") }
        item {
            SettingsGroup {
                InterfaceSetting(accent, onQuit)
                SettingsDivider()
                SettingsToggle(Icons.Rounded.SystemUpdateAlt,"Buscar actualizaciones","Avisa cuando hay una versión nueva de Oto.",checkUpdates,accent){scope.launch{prefs.setCheckUpdates(!checkUpdates)}}
            }
        }
        item { SettingsHeading("Cuenta y conexión") }
        item {
            SettingsGroup {
                SettingsLink(MobileIcons.accountCircle,"Cuenta de YouTube Music",session?.let { listOfNotNull(it.name.ifEmpty { null },it.email?.ifEmpty { null }).joinToString(" · ").ifEmpty { "Has entrado" } } ?: if(sessionLocked) "No se pudo abrir tu sesión guardada: desbloquea el llavero o entra otra vez" else "Sin cuenta: recomendaciones de visitante",accent,onAccount)
                SettingsDivider()
                SettingsLink(MobileIcons.playlistAdd,"Importar de Spotify",when(val st=importState){is ImportState.Running->if(st.source==ImportSource.Spotify) "Importando ${st.done} de ${st.total}" else "Tus listas y tus Me gusta";is ImportState.Done->if(st.source==ImportSource.Spotify) "Importación terminada" else "Tus listas y tus Me gusta";else->"Tus listas y tus Me gusta"},accent,onImport)
                SettingsDivider()
                SettingsLink(MobileIcons.playlistAdd,"Importar de YouTube Music",when(val st=importState){is ImportState.Running->if(st.source==ImportSource.YouTube) { if(st.total>0) "Importando ${st.done} de ${st.total}" else "Leyendo lista ${st.index+1} de ${st.lists}" } else "Tus listas, tus Me gusta o una lista por su enlace";is ImportState.Done->if(st.source==ImportSource.YouTube) "Importación terminada" else "Tus listas, tus Me gusta o una lista por su enlace";else->"Tus listas, tus Me gusta o una lista por su enlace"},accent,onImportYouTube)
            }
        }
        item { SettingsHeading("Tus listas") }
        settingsRow(first = true, last = true) { LibraryCopiesSettings(prefs, accent) }
        item { SettingsHeading("Audio") }
        settingsRow(first = true) {
            SettingFrame(MobileIcons.highQuality,accent) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Calidad del audio",style=OtoType.rowTitle,modifier=Modifier.weight(1f))
                    ChoiceSelector(listOf("Auto","Máxima"),QualityMode.entries.indexOf(quality),78.dp,accent) { scope.launch { prefs.setQuality(QualityMode.entries[it]) } }
                }
                FadingText(if(quality==QualityMode.Auto) "La mejor calidad que aguante tu conexión. Se elige al empezar cada canción y nunca cambia a mitad de la canción."
                    else "Siempre la mejor calidad. Si la conexión va justa, la canción tarda más en empezar, pero la calidad no baja.")
            }
        }
        settingsRow(last = true) {SettingsToggle(MobileIcons.dataSaver,"Ahorro de datos","Usa unos 48 kbps salvo en calidad Máxima. El DJ y la radio solo analizan por adelantado canciones descargadas.",saver,accent,SettingCosts.dataSaver){scope.launch{prefs.setDataSaver(!saver)}}}
        item { SettingsHeading("Reproducción") }
        settingsRow(first = true) {
            // Siempre a la vista y juntas: sin el modelo, las mejores transiciones no salen.
            SmartMixSettings(player, prefs, mixMode, ramSaver, accent)
            StemSettings(player, mixMode, ramSaver, accent)
        }
        settingsRow {
            SettingFrame(MobileIcons.timer, accent) {
                Text("Fundido entre canciones", style = OtoType.rowTitle)
                FadingText("Se usa al final de una canción cuando no se aplica la mezcla inteligente.")
                PausedBySaver(ramSaver && crossfade > 0)
                val durations = remember(crossfade) { (CROSSFADE_CHOICES + crossfade).distinct().sorted() }
                ChoiceSelector(durations.map { if (it == 0) "No" else "$it s" }, durations.indexOf(crossfade), 52.dp, accent) { index ->
                    scope.launch { prefs.setCrossfade(durations[index]) }
                }
            }
        }
        settingsRow {SettingsToggle(MobileIcons.shuffle,"Aleatorio","Las listas nuevas empiezan mezcladas. Cada una recuerda cómo la dejaste.",shuffle,accent){scope.launch{prefs.setShuffle(!shuffle)}}}
        settingsRow(last = true) {SettingsToggle(MobileIcons.repeat,"Repetir la lista",if(loop) "Al acabar una lista nueva, vuelve a empezar." else "Al acabar una lista nueva, siguen canciones parecidas.",loop,accent){scope.launch{prefs.setLoop(!loop)}}}
        item { SettingsHeading("Apariencia") }
        settingsRow(first = true) {SettingsToggle(MobileIcons.graphicEq,"Carátula al ritmo","La carátula late un poco con los graves de lo que suena.",beat,accent,SettingCosts.coverBeat){scope.launch{prefs.setCoverBeat(!beat)}}}
        settingsRow {SettingsToggle(MobileIcons.timer,"Tiempo que falta",if(remaining) "A la derecha de la barra, lo que falta (-1:23)." else "A la derecha de la barra, lo que dura (3:45).",remaining,accent){scope.launch{prefs.setShowRemaining(!remaining)}}}
        settingsRow {
            val show = DesktopPreferences.showVolumePercentage
            SettingsToggle(Icons.AutoMirrored.Rounded.VolumeUp, "Mostrar porcentaje del volumen",
                "Muestra el nivel junto a la barra de volumen.", show, accent) {
                DesktopPreferences.updateVolumePercentage(!show)
            }
        }
        settingsRow {SettingsToggle(MobileIcons.translate,"Romanización","La letra en japonés, coreano o chino lleva debajo cómo se lee. También manteniendo pulsada la letra.",romanize,accent){scope.launch{prefs.setRomanize(!romanize)}}}
        settingsRow(last = !artworkBackground) {SettingsToggle(MobileIcons.libraryMusic,"Fondo con la carátula","La carátula de lo que suena, de fondo.",artworkBackground,accent,SettingCosts.artworkBackground){onArtworkBackground(!artworkBackground)}}
        if(artworkBackground) settingsRow(last = true) {SettingFrame(MobileIcons.libraryMusic,accent) { Text("Intensidad del fondo · ${(backdropOpacity*100).toInt()} %",style=OtoType.rowTitle); Slider(backdropOpacity,onBackdropOpacity,colors=SliderDefaults.colors(thumbColor=accent,activeTrackColor=accent)) }}
        item { SettingsHeading("Rendimiento y almacenamiento") }
        settingsRow(first = true) {SettingsToggle(MobileIcons.hardDrive,"Ahorro de RAM",ramSaverText(ramSaver),ramSaver,accent,SettingCosts.ramSaver){scope.launch{prefs.setRamSaver(!ramSaver)}}}
        if(isWindowsDesktop) settingsRow { DedicatedGpuSetting(accent) }
        settingsRow(last = true) { SpaceRow(nowId,accent) }
        item { SettingsHeading("Oto") }
        settingsRow(first = true) { ExtrasLink(accent) { onExtras(true) } }
        if(supportsDesktopShortcut) settingsRow { ShortcutSetting(shortcut,shortcutIssue,accent,onShortcut) }
        settingsRow(last = !BugReport.enabled && onQuit == null) {SettingFrame(MobileIcons.settings,accent){Text("Atajos de teclado",style=OtoType.rowTitle);Text(if(ShellMode.startedSingle) "Ctrl + K: buscar · Ctrl + L: letra · Ctrl + ← / →: canción anterior o siguiente · Ctrl + ↑ / ↓: volumen · Ctrl + Mayús + M: mini reproductor · Ctrl + B: guardar"
            else "Espacio: reproducir o pausar · Ctrl + ← / →: canción anterior o siguiente · Ctrl + ↑ / ↓: volumen · Ctrl + Mayús + M: cambiar reproductor · Ctrl + B: guardar",style=OtoType.rowSub,color=Color.White.copy(alpha=.5f))}}
        if (BugReport.enabled) settingsRow(last = onQuit == null) {
            SettingsLink(Icons.Rounded.BugReport, "Reportar un error", "Verás todo lo que se envía antes de publicarlo en GitHub", accent) {
                reportOpen = true
            }
        }
        if (onQuit != null) settingsRow(last = true) {
            HoverRow(onQuit) {
                SettingIcon(Icons.Rounded.PowerSettingsNew, accent)
                Column(Modifier.weight(1f)) {
                    Text("Salir de Oto", style = OtoType.rowTitle)
                    Text("Cierra Oto del todo, también en la bandeja. La música se para.", style = OtoType.rowSub, color = Color.White.copy(alpha = .5f))
                }
            }
        }
        item {
            Text("Oto $desktopVersion · GPL-3.0\nCon InnerTubeX y partes de Metrolist.\nLetras de lyricsplus, NetEase, LRCLIB y YouTube Music.\ngithub.com/iaguito22/oto",
                Modifier.padding(12.dp,24.dp),style=OtoType.rowSub,color=Color.White.copy(alpha=.3f))
        }
        item { CostLegend() }
    }
}

/**
 * Lo que ocupa la caché en el ordenador. Se vacía con su botón y una segunda pulsación; lo de la canción que suena se
 * queda (se está leyendo) y las descargas no se tocan. Como en el móvil.
 */
@Composable private fun SpaceRow(playingId:String?,accent:Color) {
    val scope=rememberCoroutineScope()
    var used by remember { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(confirm){if(confirm){delay(3000);confirm=false}}
    LaunchedEffect(clearing){ if(!clearing) used=withContext(Dispatchers.IO){ io.github.iaguito22.oto.desktop.DesktopCache.clearableBytes() } }
    SettingFrame(MobileIcons.hardDrive,accent) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("Espacio en el ordenador",style=OtoType.rowTitle,modifier=Modifier.weight(1f))
            val fg by animateColorAsState(if(confirm) Danger else Color.White,tween(150),label="clearFg")
            val enabled=!clearing && (used ?: 0L)>0L
            Text(if(confirm)"Pulsa otra vez" else "Vaciar",style=OtoType.rowTitle,color=fg,
                modifier=Modifier.graphicsLayer { alpha=if(enabled) 1f else .4f }.clip(CircleShape).background(Color.White.copy(alpha=.06f))
                    .clickable(enabled=enabled) {
                        if(!confirm){confirm=true;return@clickable}
                        confirm=false;clearing=true
                        scope.launch { withContext(Dispatchers.IO){ io.github.iaguito22.oto.desktop.DesktopCache.clearUserCache(playingId = playingId) };clearing=false }
                    }.padding(horizontal=14.dp,vertical=8.dp))
        }
        Text(when { clearing->"Vaciando…"; used==null->"Midiendo…"; else->"${sizeLabel(used!!)} de caché. Descargas, letras y análisis del DJ no se tocan." },style=OtoType.rowSub,color=Color.White.copy(alpha=.5f))
    }
}



/** Una ventana (islas y dock) o varias ventanas acopladas. Se aplica al reiniciar Oto. */
@Composable private fun InterfaceSetting(accent:Color, onQuit:(()->Unit)?) {
    var single by remember { mutableStateOf(ShellMode.single) }
    val startedSingle = ShellMode.startedSingle
    SettingFrame(Icons.Rounded.Devices,accent) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val options = listOf("Varias ventanas", "Una ventana")
            val selected = if (single) 1 else 0
            val choose: (Int) -> Unit = { single = it == 1; ShellMode.single = single }
            if (maxWidth < 490.dp) {
                val optionWidth = maxWidth / 2
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingTitle("Ventanas", SettingCosts.severalWindows, active = !single)
                    ChoiceSelector(options, selected, optionWidth, accent, onSelect = choose)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingTitle("Ventanas", SettingCosts.severalWindows, active = !single, Modifier.weight(1f))
                    ChoiceSelector(options, selected, 200.dp, accent, onSelect = choose)
                }
            }
        }
        FadingText(if(single!=startedSingle) {
            if (onQuit != null) "Sal de Oto y vuelve a abrirlo para aplicar el cambio. La reproducción se detendrá."
            else "Cierra Oto desde la bandeja y vuelve a abrirlo para aplicar el cambio. Lo que suene se parará al reiniciar."
        }
            else if(single) "Abre la letra con Ctrl+L."
            else "Ventanas separadas que se acoplan entre sí (reproductor, biblioteca, letra y cola).")
        // Con un cambio pendiente, salir está aquí mismo; el botón de siempre va al final de Ajustes.
        if (onQuit != null && single != startedSingle) TextButton(onClick = onQuit, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Salir de Oto") }
    }
}

/** Un texto que cambia con un fundido, como las explicaciones del móvil. */
@Composable internal fun FadingText(text:String) {
    AnimatedContent(text,transitionSpec={ fadeIn(tween(150,delayMillis=40)) togetherWith fadeOut(tween(100)) },label="settingBody") {
        Text(it,style=OtoType.rowSub,color=Color.White.copy(alpha=.65f),modifier=Modifier.padding(top=2.dp))
    }
}

/** El selector del móvil: un indicador que se desliza a la opción elegida. */
@Composable internal fun ChoiceSelector(options:List<String>,selected:Int,width:Dp,accent:Color,enabled:Boolean=true,onSelect:(Int)->Unit) {
    val at by animateFloatAsState(selected.toFloat(),Motion.toggle(),label="choice")
    Row(Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.38f }.height(36.dp).clip(CircleShape).background(Color.White.copy(alpha=.06f)).drawBehind {
        val w=size.width/options.size
        drawRoundRect(accent.copy(alpha=.22f),Offset(w*at+3.dp.toPx(),3.dp.toPx()),Size(w-6.dp.toPx(),size.height-6.dp.toPx()),CornerRadius(size.height))
    }) {
        options.forEachIndexed { i,label ->
            val interaction=remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            Box(Modifier.width(width).height(36.dp).clip(CircleShape).hoverable(interaction, enabled).clickable(interactionSource=interaction,indication=null,enabled=enabled){onSelect(i)},contentAlignment=Alignment.Center) {
                val fg by animateColorAsState(if(i==selected) Color.White else Color.White.copy(alpha=if(hovered) .8f else .5f),tween(150),label="choiceFg")
                Text(label,style=OtoType.rowTitle.copy(fontSize=OtoType.rowSub.fontSize*1.05f),color=fg)
            }
        }
    }
}

/** La marca del móvil: un aro vacío que se llena de acento con un pequeño rebote. */
@Composable internal fun Check(on:Boolean,accent:Color) {
    val f by animateFloatAsState(if(on)1f else 0f,Motion.toggle(),label="check")
    Box(Modifier.size(26.dp).graphicsLayer { val s=1f+.12f*(f*(1f-f)*4f);scaleX=s;scaleY=s }.clip(CircleShape)
        .border(1.5.dp,lerp(Color.White.copy(alpha=.36f),accent,f.coerceIn(0f,1f)),CircleShape).background(accent.copy(alpha=f.coerceIn(0f,1f))),contentAlignment=Alignment.Center) {
        Icon(MobileIcons.check,null,Modifier.size(18.dp).graphicsLayer { val s=f.coerceIn(0f,1.2f);scaleX=s;scaleY=s;alpha=f.coerceIn(0f,1f) },tint=Color(0xFF101010))
    }
}

/** El icono de un ajuste: en una pastilla redonda del color de lo que suena. */
@Composable internal fun SettingIcon(icon:ImageVector,accent:Color) {
    Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(accent.copy(alpha=.12f)),contentAlignment=Alignment.Center) {
        Icon(icon,null,Modifier.size(19.dp),tint=accent)
    }
}

@Composable private fun ShortcutSetting(shortcut:String,issue:String?,accent:Color,onShortcut:(String)->Unit) {
    var recording by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    val focus=remember { FocusRequester() }
    val capture = LocalDesktopShortcutCapture.current
    DisposableEffect(recording, focused, capture) {
        capture(recording && focused)
        onDispose { capture(false) }
    }
    LaunchedEffect(recording) { if(recording) focus.requestFocus() }
    SettingFrame(MobileIcons.settings,accent) {
        Text("Atajo global",style=OtoType.rowTitle)
        Text("Muestra u oculta todas las ventanas de Oto.",style=OtoType.rowSub,color=Color.White.copy(alpha=.5f))
        Box(Modifier.padding(top=6.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha=if(recording).12f else .06f))
            .focusRequester(focus).onFocusChanged { focused = it.isFocused }.onPreviewKeyEvent { e ->
                if(!recording) false else {
                    if(e.type==KeyEventType.KeyDown) {
                        if(e.key==Key.Escape) { recording=false;hint=null }
                        else {
                            val code=(e.nativeKeyEvent as? java.awt.event.KeyEvent)?.keyCode ?: e.key.keyCode.toInt()
                            val modifiers=buildList { if(e.isCtrlPressed)add("CTRL");if(e.isAltPressed)add("ALT");if(e.isShiftPressed)add("SHIFT");if(e.isMetaPressed)add("SUPER") }
                            if(modifiers.isNotEmpty() && (code in 65..90 || code in 48..57)) {
                                onShortcut((modifiers+code.toChar().toString()).joinToString(" + "));recording=false;hint=null
                            } else if(code in 65..90 || code in 48..57) hint="Añade Ctrl, Alt, Mayús o la tecla Windows."
                        }
                    }
                    true
                }
            }.focusable().clickable { recording=true;hint=null }.padding(horizontal=18.dp,vertical=10.dp)) {
            Text(if(recording) "Pulsa la combinación… (Esc para cancelar)" else "$shortcut  ·  Cambiar",style=OtoType.rowSub,color=Color.White)
        }
        (hint ?: issue)?.let { Text(it,style=OtoType.rowSub,color=MaterialTheme.colorScheme.error) }
    }
}

@Composable private fun SettingsHeading(title: String) {
    Text(title, style = OtoType.section, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
}

private fun LazyListScope.settingsRow(first: Boolean = false, last: Boolean = false, content: @Composable () -> Unit) {
    item {
        SettingsGroup(first, last) {
            if (!first) SettingsDivider()
            content()
        }
    }
}

@Composable private fun SettingsGroup(
    first: Boolean = true, last: Boolean = true, content: @Composable ColumnScope.() -> Unit,
) {
    val top = if (first) 18.dp else 0.dp
    val bottom = if (last) 18.dp else 0.dp
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom))
        .background(LocalDesktopColors.current.field.copy(alpha = .055f)), content = content)
}

@Composable private fun SettingsDivider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(LocalDesktopColors.current.border))
}

@Composable internal fun SettingFrame(icon:ImageVector,accent:Color,content:@Composable ColumnScope.()->Unit) {
    Row(Modifier.fillMaxWidth().cascadeIn().padding(horizontal=12.dp,vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(16.dp),verticalAlignment=Alignment.Top) {
        SettingIcon(icon,accent);Column(Modifier.weight(1f).padding(top=2.dp),verticalArrangement=Arrangement.spacedBy(4.dp),content=content)
    }
}


@Composable internal fun HoverRow(onClick:()->Unit,content:@Composable RowScope.()->Unit) {
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val highlight = animateFloatAsState(if(hovered).055f else 0f,tween(180),label="settingsHover")
    Row(Modifier.fillMaxWidth().cascadeIn().clip(RowShape).drawBehind { val a = highlight.value; if (a > 0.001f) drawRect(Color.White.copy(alpha = a)) }.hoverable(interaction).clickable(interactionSource=interaction,indication=null,onClick=onClick).padding(horizontal=12.dp,vertical=10.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp),content=content)
}

@Composable internal fun SettingsLink(icon:ImageVector,title:String,subtitle:String,accent:Color,onClick:()->Unit) {
    HoverRow(onClick) {
        SettingIcon(icon,accent);Column(Modifier.weight(1f)){Text(title,style=OtoType.rowTitle);Text(subtitle,style=OtoType.rowSub,color=Color.White.copy(alpha=.5f),maxLines=2,overflow=TextOverflow.Ellipsis)};Icon(MobileIcons.chevronRight,null,Modifier.size(18.dp),tint=Color.White.copy(alpha=.4f))
    }
}

/**
 * Luces (Extras, beta): el laboratorio de luces sigue lo que suena; con «Salida» se elige si las luces se ven en el
 * navegador, van a QLC+ o las dos cosas. Apagado por defecto; se apaga al instante.
 */
@Composable internal fun LightsExtrasSettings(accent:Color) {
    var on by remember { mutableStateOf(VisualsBridge.enabled) }
    var output by remember { mutableStateOf(VisualsBridge.output) }
    val issue = if (on) VisualsBridge.issue else null
    val subtitle = issue ?: if (on) "El laboratorio de luces sigue lo que suena en Oto (127.0.0.1:${VisualsBridge.PORT}). Solo lo ven programas y páginas de este PC."
        else "Deja que el laboratorio de luces siga la canción que suena: le pasa qué suena, por dónde va y su audio. Solo dentro de este PC."
    Column {
        SettingsToggle(MobileIcons.graphicEq,"Luces y visuales externos",subtitle,on,accent,SettingCosts.lights) {
            on = !on
            VisualsBridge.enabled = on
        }
        AnimatedVisibility(on) {
            SettingFrame(Icons.Rounded.Devices,accent) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Salida de las luces",style=OtoType.rowTitle,modifier=Modifier.weight(1f))
                    ChoiceSelector(VisualsOutput.entries.map { it.label },VisualsOutput.entries.indexOf(output),92.dp,accent) {
                        output = VisualsOutput.entries[it]; VisualsBridge.output = output
                    }
                }
                FadingText(when (output) {
                    VisualsOutput.Navegador -> "Las luces se ven en el laboratorio, en el navegador."
                    VisualsOutput.Qlc -> "Las luces van a QLC+ (y de ahí a tus focos). Hace falta tener abierto el puente (martinan_qlc.bat)."
                    VisualsOutput.Ambos -> "Las luces se ven en el navegador y además van a QLC+."
                })
                var labIssue by remember { mutableStateOf<String?>(null) }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp),modifier=Modifier.padding(top=6.dp)) {
                    Box(Modifier.clip(CircleShape).background(accent.copy(alpha=.22f)).clickable { labIssue = VisualsBridge.openLab() }.padding(horizontal=16.dp,vertical=8.dp)) {
                        Text("Abrir el escenario en el navegador",style=OtoType.rowTitle.copy(fontSize=OtoType.rowSub.fontSize*1.05f),color=Color.White)
                    }
                    labIssue?.let { Text(it,style=OtoType.rowSub,color=Color.White.copy(alpha=.6f)) }
                }
            }
        }
    }
}

private fun ramSaverText(on: Boolean) =
    (if (JavaMode.pending(on)) "Se aplica del todo al volver a abrir Oto (Salir de Oto, abajo en Ajustes). " else "") +
        "Casi sin caché. En pausa: mezclas, fundidos, voces separadas, Extras y la gráfica dedicada en «Una ventana». Las portadas pueden tardar más."

/** La gráfica dedicada: se elige al arrancar, así que el cambio vale al volver a abrir Oto. */
@Composable private fun DedicatedGpuSetting(accent:Color) {
    var on by remember { mutableStateOf(runCatching { DesktopGraphics.dedicated }.getOrDefault(false)) }
    val ramSaver by RamSaverState.active.collectAsState()
    val saving = ramSaver && ShellMode.startedSingle
    val subtitle = when {
        on && saving && DesktopGraphics.activeDedicated -> "Oto pasará a la integrada al volver a abrirlo."
        !(on && saving) && on != DesktopGraphics.activeDedicated -> "Se aplica al volver a abrir Oto (Salir de Oto, abajo en Ajustes)."
        on -> "Dibuja con la gráfica dedicada: sin los parones que tienen algunos portátiles con dos gráficas. Gasta más batería y calienta más."
        else -> "Dibuja con la gráfica que elige Windows, normalmente la integrada, que gasta menos. En algunos portátiles con dos gráficas, la letra y las animaciones se paran un instante cada pocos segundos: actívalo si te pasa."
    }
    SettingsToggle(Icons.Rounded.Tune,"Gráfica dedicada",subtitle,on,accent,SettingCosts.dedicatedGpu,paused = on && saving) {
        on = !on
        DesktopGraphics.dedicated = on
    }
}

/** El mismo aviso en todo lo que el ahorro de RAM deja en pausa: se suma a la explicación, que sigue diciendo qué hace. */
@Composable internal fun PausedBySaver(paused:Boolean) {
    if (paused) Text("En pausa por el ahorro de RAM.", style = OtoType.rowSub, color = Color.White.copy(alpha = .8f))
}

@Composable internal fun SettingsToggle(icon:ImageVector,title:String,subtitle:String,on:Boolean,accent:Color,cost:ResourceCost?=null,paused:Boolean=false,onClick:()->Unit) {
    HoverRow(onClick) {
        SettingIcon(icon,accent);Column(Modifier.weight(1f)){SettingTitle(title,cost,active=on && !paused);FadingText(subtitle);PausedBySaver(paused)}
        val position by animateFloatAsState(if (on) 1f else 0f, Motion.toggle(), label = "settingSwitch")
        val track by animateColorAsState(if (on) accent else Color.White.copy(.19f), tween(160), label = "settingTrack")
        Box(Modifier.size(36.dp, 21.dp).clip(CircleShape).background(track).drawBehind {
            val r = size.height / 2f
            drawCircle(if (on) Color.Black.copy(.82f) else Color.White, r - 3.dp.toPx(), Offset(r + position * (size.width - 2*r), r))
        })
    }
}


@Composable
internal fun StemSettings(player: DesktopPlayerConnection, smart: SmartMixMode, ramSaver: Boolean, accent: Color) {
    val enabled = smart != SmartMixMode.Off
    val stemMixMode by player.stemMixMode.collectAsState()
    val stemState by player.stemModelState.collectAsState()
    SettingFrame(MobileIcons.graphicEq, accent) {
        SettingTitle("Separación vocal", SettingCosts.stems,
            active = enabled && !ramSaver && stemMixMode != StemMixMode.Off && stemState is StemModelState.Ready)
        FadingText(if (!enabled) "Activa la mezcla inteligente para usar la separación vocal." else when (stemMixMode) {
            StemMixMode.Off -> "Desactivada: las mezclas usan solo ecualizador, eco y filtros."
            StemMixMode.DjOnly -> "Separa la voz de la música para que no se pisen dos cantantes al mezclar. Solo en el DJ."
            StemMixMode.Always -> if (smart == SmartMixMode.Always && stemState is StemModelState.Ready)
                "Separa la voz de la música para que no se pisen dos cantantes al mezclar. En aleatorio, acerca un poco las canciones que encajan."
                else "Separa la voz de la música para que no se pisen dos cantantes al mezclar."
        })
        PausedBySaver(ramSaver && enabled && stemMixMode != StemMixMode.Off)
        BoxWithConstraints {
            ChoiceSelector(StemMixMode.entries.map { it.label }, stemMixMode.ordinal, minOf(108.dp, maxWidth / StemMixMode.entries.size), accent, enabled) { index ->
                player.setStemMixMode(StemMixMode.entries[index])
            }
        }
        // Sin mezclas o sin separar voces, el modelo no hace falta: no se pide.
        val wanted = enabled && stemMixMode != StemMixMode.Off
        if (wanted || stemState !is StemModelState.NotInstalled) Spacer(Modifier.height(6.dp))
        when (val s = stemState) {
            StemModelState.NotInstalled -> if (wanted) MissingStemModel(accent) { player.downloadStemModel() }
            is StemModelState.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Descargando modelo IA… ${(s.progress * 100f).toInt()} %",
                        style = OtoType.rowSub,
                        color = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "Cancelar",
                        style = OtoType.rowSub,
                        color = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.08f))
                            .clickable { player.cancelStemModelDownload() }
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
                LinearProgressIndicator(
                    progress = { s.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = accent,
                    trackColor = Color.White.copy(alpha = 0.12f),
                )
            }
            is StemModelState.Ready -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(MobileIcons.check, null, Modifier.size(16.dp), tint = accent)
                Text("Modelo instalado (${sizeLabel(s.sizeBytes)})", style = OtoType.rowSub, color = accent, modifier = Modifier.weight(1f))
                Text(
                    "Eliminar",
                    style = OtoType.rowSub,
                    color = Danger,
                    modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.06f))
                        .clickable { player.deleteStemModel() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            is StemModelState.Error -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(s.message, style = OtoType.rowSub, color = Danger, modifier = Modifier.weight(1f))
                Text(
                    "Reintentar",
                    style = OtoType.rowSub,
                    color = accent,
                    modifier = Modifier.clip(CircleShape).background(accent.copy(alpha = 0.16f))
                        .clickable { player.downloadStemModel() }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** Aviso de que falta el modelo: qué se pierde sin él, cuánto ocupa y el botón para bajarlo. */
@Composable
private fun MissingStemModel(accent: Color, onDownload: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val amber = Color(0xFFFFCF7A)
    Column(Modifier.fillMaxWidth().clip(shape).background(amber.copy(alpha = .10f)).border(1.dp, amber.copy(alpha = .28f), shape)
        .padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Falta el modelo para las mejores transiciones", style = OtoType.rowTitle, color = Color.White)
            Text("Sin él, Oto mezcla solo con filtros y ecualizador. Se descarga una vez (unos ${StemModelManager.APPROX_SIZE_MB} MB) y funciona en tu PC.",
                style = OtoType.rowSub, color = amber.copy(alpha = .85f))
        }
        Row(Modifier.clip(CircleShape).background(accent).clickable(onClick = onDownload).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(MobileIcons.download, null, Modifier.size(16.dp), tint = Color(0xFF111111))
            Text("Descargar", style = OtoType.rowTitle, color = Color(0xFF111111))
        }
    }
}

@Composable
internal fun SmartMixSettings(player: DesktopPlayerConnection, prefs: Prefs, mixMode: SmartMixMode, ramSaver: Boolean, accent: Color) {
    val scope = rememberCoroutineScope()
    val crossfadeSupported = remember(player) { player.supportsCrossfade }
    SettingFrame(MobileIcons.graphicEq, accent) {
        SettingTitle("Mezcla inteligente", SettingCosts.smartMix, active = crossfadeSupported && !ramSaver && mixMode != SmartMixMode.Off)
        FadingText(when {
            !crossfadeSupported -> "Disponible cuando FFmpeg y la salida de audio PCM están disponibles."
            else -> "Une las canciones al ritmo, con filtros y cruce de graves."
        })
        PausedBySaver(crossfadeSupported && ramSaver && mixMode != SmartMixMode.Off)
        BoxWithConstraints {
            ChoiceSelector(SmartMixMode.entries.map { it.label }, mixMode.ordinal, minOf(108.dp, maxWidth / SmartMixMode.entries.size), accent) { index ->
                scope.launch { prefs.setSmartMixMode(SmartMixMode.entries[index]) }
            }
        }
    }
}
