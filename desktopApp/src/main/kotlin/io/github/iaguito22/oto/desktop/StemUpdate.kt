package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.SmartMixMode
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.desktop.ui.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun StemUpdate(player: DesktopPlayerConnection, prefs: Prefs, existing: Boolean, scope: CoroutineScope, palette: ArtworkPalette) {
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(prefs) { open = prefs.shouldOfferStems(existing) }
    if (!open) return
    fun close() {
        open = false
        scope.launch { prefs.finishStemIntro(null) }
    }
    val accent = palette.primary
    DialogWindow(onCloseRequest = ::close, title = "Oto · Separación vocal", resizable = false,
        undecorated = true, transparent = true,
        state = rememberDialogState(width = 504.dp, height = 520.dp)) {
        LaunchedEffect(window) {
            if (window.isShowing) {
                window.toFront()
                window.requestFocus()
            }
        }
        MaterialTheme(colorScheme = darkColorScheme(primary = accent), typography = OtoTypography) {
            Surface(Modifier.fillMaxSize(), shape = RoundedCornerShape(24.dp),
                color = lerp(palette.deep, accent, 0.12f), contentColor = Color.White,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    WindowDraggableArea(Modifier.fillMaxWidth().height(44.dp)) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("NOVEDAD", style = OtoType.rowSub, color = accent,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                letterSpacing = androidx.compose.ui.unit.TextUnit(1.5f, androidx.compose.ui.unit.TextUnitType.Sp),
                                modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp, top = 6.dp))
                        }
                    }
                    val mixMode by prefs.smartMixMode.collectAsState(initial = SmartMixMode.Always)
                    val ramSaver by prefs.ramSaver.collectAsState(initial = false)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        SmartMixSettings(player, prefs, mixMode, ramSaver, accent)
                        HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = Color.White.copy(alpha = 0.09f))
                        StemSettings(player, mixMode, ramSaver, accent)
                    }
                    Text("Listo", style = OtoType.rowTitle, color = accent,
                        modifier = Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 16.dp)
                            .clip(CircleShape).background(accent.copy(alpha = 0.14f))
                            .clickable { close() }.padding(horizontal = 22.dp, vertical = 10.dp))
                }
            }
        }
    }
}
