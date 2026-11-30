package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Cuánto esperar sin conexión antes de sugerir el cortafuegos (issue #2). */
internal const val FIREWALL_HINT_AFTER_MS = 20_000L

/** Aviso del cortafuegos con los puertos reales; en Linux, con comandos de ejemplo. */
internal data class FirewallAdvice(val title: String, val body: String, val commands: List<Pair<String, String>>)

internal fun firewallAdvice(tcp: Int, udp: Int, os: String = System.getProperty("os.name").orEmpty()): FirewallAdvice {
    val title = "Si el móvil no conecta, el cortafuegos de este PC puede estar bloqueando Oto"
    val ports = "Oto espera al móvil en el puerto TCP $tcp (enlace) y en el UDP $udp (descubrimiento)." +
        if (tcp in LinkPorts.range) "" else " Los puertos ${LinkPorts.FIRST}–${LinkPorts.LAST} estaban ocupados, así que el $tcp puede cambiar al reiniciar Oto."
    if (!os.startsWith("Linux", ignoreCase = true)) return FirewallAdvice(
        title,
        "$ports Si tienes un cortafuegos o un antivirus con cortafuegos, permite que Oto reciba conexiones en la red privada.",
        emptyList(),
    )
    return FirewallAdvice(
        title,
        "$ports Ábrelos para tu red local con el cortafuegos que uses:",
        listOf(
            "nftables (hasta reiniciar; para que dure, añade las reglas a /etc/nftables.conf antes del «reject»)" to
                "sudo nft insert rule inet filter input tcp dport $tcp accept\nsudo nft insert rule inet filter input udp dport $udp accept",
            "ufw" to "sudo ufw allow $tcp/tcp\nsudo ufw allow $udp/udp",
            "firewalld" to "sudo firewall-cmd --permanent --add-port=$tcp/tcp --add-port=$udp/udp\nsudo firewall-cmd --reload",
        ),
    )
}

/** true tras [afterMs] seguidos sin conexión; vuelve a false al conectar. */
@Composable
internal fun rememberWaitedTooLong(connected: Boolean, afterMs: Long = FIREWALL_HINT_AFTER_MS): Boolean {
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(connected) {
        waited = false
        if (!connected) { delay(afterMs); waited = true }
    }
    return waited
}

@Composable
internal fun FirewallHint(advice: FirewallAdvice, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f)
    var copied by remember { mutableStateOf<String?>(null) }
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .05f)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(advice.title, style = MaterialTheme.typography.titleSmall)
        Text(advice.body, style = MaterialTheme.typography.bodySmall, color = faint)
        advice.commands.forEach { (name, command) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = faint)
                    TextButton(onClick = { clipboard.setText(AnnotatedString(command)); copied = name }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)) {
                        Text(if (copied == name) "Copiado" else "Copiar", style = MaterialTheme.typography.labelSmall)
                    }
                }
                SelectionContainer {
                    Text(
                        command,
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = .06f)).padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            }
        }
    }
}
