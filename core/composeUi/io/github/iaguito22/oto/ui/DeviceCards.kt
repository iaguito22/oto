package io.github.iaguito22.oto.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

/*
 * Las tarjetas de «Dispositivos», iguales en el PC (`DevicesPane.kt`) y en el móvil (`DevicesActivity.kt`). Los iconos
 * los pone cada uno.
 */

@Composable
internal fun RemoteIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(if (hovered) 1.14f else 1f, tween(150), label = "remoteIcon")
    Box(Modifier.size(44.dp).hoverable(interaction).clickable(interactionSource = interaction, indication = null, onClick = onClick).semantics { contentDescription = label; role = Role.Button }, contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(21.dp * scale), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = .75f))
    }
}

@Composable
internal fun RemoteDisclosure(title: String, subtitle: String, expanded: Boolean, arrow: ImageVector, onClick: () -> Unit) {
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(180), label = "desplegar")
    val ink = MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ink.copy(alpha = if (hovered) .055f else 0f)).hoverable(interaction).clickable(interactionSource=interaction,indication=null,onClick=onClick).heightIn(min = 48.dp).padding(vertical = 8.dp, horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Text(subtitle, Modifier.weight(1.5f), textAlign = androidx.compose.ui.text.style.TextAlign.End, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .68f))
        Icon(arrow, null,
            Modifier.padding(start = 10.dp).size(18.dp).graphicsLayer { rotationZ = angle }, tint = ink.copy(alpha = .68f))
    }
}

@Composable
internal fun DeviceIdentity(name: String, subtitle: String, connected: Boolean, device: ImageVector, nameStyle: TextStyle, content: @Composable ColumnScope.() -> Unit) {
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
                Icon(device, null, Modifier.size(24.dp), tint = colors.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = nameStyle)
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

/** «Continuar escuchando»: lo que suena ([song]) y el botón para pasarlo de un equipo al otro. */
@Composable
internal fun ContinueListening(song: String?, artwork: @Composable (Modifier) -> Unit, where: String, action: String, arrow: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Continuar escuchando", style = MaterialTheme.typography.titleSmall)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primary.copy(alpha = .08f)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (song != null) artwork(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(song ?: "No suena nada", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(where, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .68f))
                }
            }
            Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Icon(arrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(action)
            }
        }
    }
}
