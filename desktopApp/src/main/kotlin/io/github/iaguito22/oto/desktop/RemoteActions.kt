package io.github.iaguito22.oto.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.iaguito22.oto.desktop.ui.VolumePercentage
import io.github.iaguito22.oto.remote.LocalLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Controles del equipo remoto; la cola se abre solo cuando hace falta. */
@Composable
internal fun RemoteActions(link: LocalLink, queueInitiallyExpanded: Boolean = false, showTransport: Boolean = true,
    onError: ((String) -> Unit)? = null) {
    val state by link.remote.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf(false) }
    fun showError(message: String) { if (onError != null) onError(message) else error = message }
    fun send(action: String, fill: (JSONObject) -> Unit = {}) {
        if (pending) return
        pending = true
        error = null
        scope.launch {
            try { link.command(JSONObject().put("action", action).also(fill)) }
            catch (_: TimeoutCancellationException) { showError("El dispositivo no ha respondido") }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { showError(e.message ?: "No se pudo completar la acción") }
            finally { pending = false }
        }
    }
    val remote = state ?: return
    val id = remote.optString("id")
    val hasSong = id.isNotBlank() && id != "null"
    val queue = remote.optJSONArray("queue")
    val current = remote.optInt("index", -1)
    val artwork = remote.optString("artwork").takeUnless { it.isBlank() || it == "null" }
        ?: queue?.optJSONObject(current)?.optString("artwork")
    val accent = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showTransport) Surface(shape = RoundedCornerShape(24.dp), color = accent.copy(alpha = .055f)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    RemoteArtwork(artwork, Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(if (remote.optBoolean("buffering")) "Preparando música…" else if (remote.optBoolean("playing")) "Sonando allí" else if (hasSong) "En pausa" else "Listo para escuchar", color = accent, style = MaterialTheme.typography.labelSmall)
                        Text(remote.optString("title").takeIf { hasSong && it.isNotBlank() } ?: "Elige una canción", maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        if (hasSong) Text(remote.optString("artist"), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .5f))
                    }
                }
                if (hasSong) {
                    var seeking by remember(id) { mutableStateOf<Float?>(null) }
                    val duration = remote.optLong("duration").coerceAtLeast(0)
                    val fraction = seeking ?: (remote.optLong("position").toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)
                    if (duration > 0) Column {
                        RemoteSlider(fraction, { seeking = it }, { seeking?.let { value -> send("seek") { it.put("position", (value * duration).toLong()) } }; seeking = null }, "Posición en el dispositivo")
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(remoteTime((fraction * duration).toLong()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .4f))
                            Text(remoteTime(duration), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .4f))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        RemoteIcon(Icons.Rounded.Shuffle, "Aleatorio", !pending, remote.optBoolean("shuffle")) { send("shuffle") { it.put("value", !remote.optBoolean("shuffle")) } }
                        RemoteIcon(Icons.Rounded.SkipPrevious, "Anterior", !pending) { send("previous") }
                        RemotePlay(remote.optBoolean("playing"), !pending) { send("toggle") }
                        RemoteIcon(Icons.Rounded.SkipNext, "Siguiente", !pending) { send("next") }
                        RemoteIcon(Icons.Rounded.Repeat, "Repetir", !pending, remote.optBoolean("loop")) { send("loop") { it.put("value", !remote.optBoolean("loop")) } }
                    }
                }
            }
        }
        if (showTransport) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Volumen del dispositivo", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = .5f))
            var volume by remember { mutableStateOf<Float?>(null) }
            val level = volume ?: remote.optDouble("volume", .5).toFloat().coerceIn(0f, 1f)
            Box(Modifier.weight(1f)) { RemoteSlider(level, { volume = it }, { volume?.let { v -> send("volume") { it.put("value", v) } }; volume = null }, "Volumen del dispositivo") }
            VolumePercentage(level, Modifier.width(42.dp), always = true)
            if (hasSong) RemoteIcon(Icons.Rounded.FavoriteBorder, "Alternar Me gusta", !pending) { send("like") }
        }
        var expanded by remember(queueInitiallyExpanded) { mutableStateOf(queueInitiallyExpanded) }
        var shown by remember(id) { mutableIntStateOf(8) }
        val total = queue?.length() ?: 0
        // Las posiciones son las del otro equipo: «skip», «move» y «remove» las usan tal cual.
        val upcoming = remember(queue, current, remote.optBoolean("loop")) { remoteUpcoming(total, current, remote.optBoolean("loop")) }
        val count = upcoming.size
        RemoteDisclosure("Cola", if(count==1) "1 canción" else "$count canciones", expanded, { expanded = !expanded })
        if (expanded && hasSong && remote.has("wholeTracks") && remote.optString("sourceKind") !in listOf("", "DJ", "Radio")) {
            val whole = remote.optBoolean("wholeTracks")
            TextButton(enabled = !pending, onClick = { send("wholeTracks") { it.put("value", !whole) } }) {
                Text(if (whole) "Temas completos" else "Mezclas", color = accent)
            }
        }
        AnimatedVisibility(expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (count == 0) Text("La próxima canción aparecerá aquí.", style = MaterialTheme.typography.bodySmall)
                for ((row, i) in upcoming.take(shown).withIndex()) {
                    val song = queue!!.getJSONObject(i)
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (i == current) accent.copy(alpha = .09f) else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).clickable(enabled = !pending) { send("skip") { it.put("index", i) } }.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(if (i == current) "•" else "${row + 1}", Modifier.width(20.dp), color = if (i == current) accent else MaterialTheme.colorScheme.onSurface.copy(alpha = .35f), style = MaterialTheme.typography.labelSmall)
                            Column(Modifier.weight(1f)) {
                                Text(song.optString("title"), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(song.optString("artist"), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .4f))
                            }
                        }
                        var menu by remember(song.optString("id"), i) { mutableStateOf(false) }
                        Box {
                            RemoteIcon(Icons.Rounded.MoreHoriz, "Opciones de ${song.optString("title")}") { menu = true }
                            DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(20.dp)) {
                                // Solo dentro de lo que queda por sonar (sin pasar por delante de la que suena).
                                if (row > 0 && i - 1 == upcoming[row - 1]) DropdownMenuItem(text = { Text("Mover antes") }, enabled = !pending, onClick = { menu = false; send("move") { it.put("from", i).put("to", i - 1) } })
                                if (row < count - 1 && i + 1 == upcoming[row + 1]) DropdownMenuItem(text = { Text("Mover después") }, enabled = !pending, onClick = { menu = false; send("move") { it.put("from", i).put("to", i + 1) } })
                                DropdownMenuItem(text = { Text("Quitar de la cola") }, enabled = !pending, onClick = { menu = false; send("remove") { it.put("index", i) } })
                            }
                        }
                    }
                }
                if (shown < count) TextButton(onClick = { shown += 20 }) { Text("Ver más · ${count - shown} restantes") }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun remoteTime(ms: Long): String = "${ms.coerceAtLeast(0) / 60000}:${(ms.coerceAtLeast(0) / 1000 % 60).toString().padStart(2, '0')}"

@Composable
internal fun RemoteIcon(icon: ImageVector, label: String, enabled: Boolean = true, selected: Boolean = false, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(if (hovered && enabled) 1.14f else 1f, tween(150), label = "remoteIcon")
    Box(Modifier.size(44.dp).hoverable(interaction).clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick).semantics { contentDescription = label; role = Role.Button }, contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(21.dp * scale), tint = (if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface).copy(alpha = if (!enabled) .3f else if (selected) 1f else .75f))
    }
}

@Composable
private fun RemotePlay(playing: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(if (hovered) 1.15f else 1f, tween(150), label = "remotePlay")
    val color = MaterialTheme.colorScheme.primary
    Box(Modifier.size(52.dp).hoverable(interaction).clip(RoundedCornerShape(20.dp)).background(color.copy(alpha = .12f)).clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick).semantics { contentDescription = if (playing) "Pausar" else "Reproducir"; role = Role.Button }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(22.dp * scale)) {
            if (playing) for (x in listOf(.34f, .68f)) drawLine(color, Offset(size.width*x, size.height*.18f), Offset(size.width*x, size.height*.82f), 1.8.dp.toPx(), StrokeCap.Round)
            else drawPath(Path().apply { moveTo(size.width*.3f,size.height*.16f); lineTo(size.width*.82f,size.height*.5f); lineTo(size.width*.3f,size.height*.84f); close() }, color, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun RemoteDisclosure(title: String, subtitle: String, expanded: Boolean, onClick: () -> Unit) {
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(180), label = "desplegar")
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ink.copy(alpha = if (hovered) .055f else 0f)).hoverable(interaction).clickable(interactionSource=interaction,indication=null,onClick=onClick).heightIn(min = 48.dp).padding(vertical = 8.dp, horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Text(subtitle, Modifier.weight(1.5f), textAlign = androidx.compose.ui.text.style.TextAlign.End, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .68f))
        Icon(Icons.Rounded.ExpandMore, null,
            Modifier.padding(start = 10.dp).size(18.dp).graphicsLayer { rotationZ = angle }, tint = ink.copy(alpha = .68f))
    }
}

@Composable
internal fun DeviceIdentity(name: String, subtitle: String, connected: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.linearGradient(listOf(colors.primary.copy(alpha = .16f), colors.primary.copy(alpha = .035f))))
            .border(1.dp, colors.primary.copy(alpha = .14f), shape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(46.dp).background(colors.primary.copy(alpha = .14f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PhoneAndroid, null, Modifier.size(24.dp), tint = colors.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = io.github.iaguito22.oto.desktop.ui.OtoType.section)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    val ink = if (connected) colors.primary else colors.onSurface.copy(alpha = .68f)
                    Box(Modifier.size(7.dp).background(ink, androidx.compose.foundation.shape.CircleShape))
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = ink)
                }
            }
        }
        content()
    }
}

@Composable
internal fun ContinueListening(song: String?, artwork: String?, where: String, action: String, sending: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Continuar escuchando", style = MaterialTheme.typography.titleSmall)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = .08f)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (song != null) RemoteArtwork(artwork, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(song ?: "No suena nada", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(where, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .68f))
                }
            }
            Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Icon(if (sending) Icons.Rounded.NorthEast else Icons.Rounded.SouthWest, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(action)
            }
        }
    }
}

@Composable private fun RemoteArtwork(url: String?, modifier: Modifier) = io.github.iaguito22.oto.desktop.ui.LibraryArt(url, modifier)
@Composable private fun RemoteSlider(value: Float, onValueChange: (Float)->Unit, onValueChangeFinished: ()->Unit, label: String) = io.github.iaguito22.oto.desktop.ui.FineSlider(value, onValueChange, label=label, onFinish=onValueChangeFinished)

/** Las posiciones de la cola del otro equipo que se ven aquí, en orden. */
internal fun remoteUpcoming(count: Int, current: Int, loop: Boolean): List<Int> = when {
    // Sin saber cuál suena, se ve entera.
    current !in 0 until count -> (0 until count).toList()
    // Lo que viene detrás de la que suena (como la cola de aquí y la del móvil); en bucle, después vuelve la primera.
    else -> (current + 1 until count).toList() + (if (loop) (0 until current).toList() else emptyList())
}
