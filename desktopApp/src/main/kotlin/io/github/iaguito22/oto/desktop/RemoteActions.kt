package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.desktop.ui.RowShape
import io.github.iaguito22.oto.songCount
import io.github.iaguito22.oto.ui.RemoteIcon
import io.github.iaguito22.oto.ui.RemoteDisclosure
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.iaguito22.oto.remote.LocalLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/** La cola del equipo remoto y lo que se puede hacer con ella. */
@Composable
internal fun RemoteActions(link: LocalLink, onError: ((String) -> Unit)? = null) {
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
    val accent = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        var expanded by remember { mutableStateOf(true) }
        var shown by remember(id) { mutableIntStateOf(8) }
        val total = queue?.length() ?: 0
        // Las posiciones son las del otro equipo: «skip», «move» y «remove» las usan tal cual.
        val upcoming = remember(queue, current, remote.optBoolean("loop")) { remoteUpcoming(total, current, remote.optBoolean("loop")) }
        val count = upcoming.size
        RemoteDisclosure("Cola", songCount(count), expanded, Icons.Rounded.ExpandMore) { expanded = !expanded }
        if (expanded && hasSong && remote.has("wholeTracks") && remote.optString("sourceKind") !in listOf("", "DJ")) {
            val whole = remote.optBoolean("wholeTracks")
            TextButton(enabled = !pending, onClick = { send("wholeTracks") { it.put("value", !whole) } }) {
                Text(if (whole) "Canciones enteras" else "Mezclas", color = accent)
            }
        }
        AnimatedVisibility(expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (count == 0) Text("La próxima canción aparecerá aquí.", style = MaterialTheme.typography.bodySmall)
                for ((row, i) in upcoming.take(shown).withIndex()) {
                    val song = queue!!.getJSONObject(i)
                    Row(Modifier.fillMaxWidth().clip(RowShape).background(if (i == current) accent.copy(alpha = .09f) else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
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

/** Las posiciones de la cola del otro equipo que se ven aquí, en orden. */
internal fun remoteUpcoming(count: Int, current: Int, loop: Boolean): List<Int> = when {
    // Sin saber cuál suena, se ve entera.
    current !in 0 until count -> (0 until count).toList()
    // Lo que viene detrás de la que suena (como la cola de aquí y la del móvil); en bucle, después vuelve la primera.
    else -> (current + 1 until count).toList() + (if (loop) (0 until current).toList() else emptyList())
}
