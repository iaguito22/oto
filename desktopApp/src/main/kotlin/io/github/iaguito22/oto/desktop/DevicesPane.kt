package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.desktop.ui.OtoType
import androidx.compose.foundation.Image
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import kotlinx.coroutines.launch
import java.awt.image.BufferedImage

@Composable
internal fun DevicesPane(devices: DeviceConnection, revoke: () -> Unit) {
    MaterialTheme(typography = MaterialTheme.typography.copy(
        titleMedium = OtoType.rowTitle, titleSmall = OtoType.rowTitle, labelLarge = OtoType.rowTitle,
        bodyMedium = OtoType.body, bodySmall = OtoType.rowSub, labelSmall = OtoType.rowSub,
    )) { DevicesContent(devices, revoke) }
}

@Composable
private fun DevicesContent(devices: DeviceConnection, revoke: () -> Unit) {
    val status by devices.link.status.collectAsState()
    val syncNotice by devices.syncNotice.collectAsState()
    val syncIssue by devices.syncIssue.collectAsState()
    val accountStatus by devices.accountStatus.collectAsState()
    val remote by devices.link.remote.collectAsState()
    val peer by devices.peer.collectAsState()
    val local by devices.player.state.collectAsState()
    val mirrored by devices.mirror.state.collectAsState()
    val scope = rememberCoroutineScope()
    var failure by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var showQr by remember { mutableStateOf(false) }
    var confirmRevoke by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    fun action(message: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true; failure = null; result = null
        scope.launch {
            try { block(); result = message }
            catch (e: Exception) { if(e is kotlinx.coroutines.CancellationException) throw e; failure = e.message ?: "No se pudo completar la acción" }
            finally { busy = false }
        }
    }
    val connected = remote != null
    val linked = connected || peer != null
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha=.68f)
    Column(Modifier.fillMaxWidth().padding(horizontal=18.dp).verticalScroll(rememberScrollState()).padding(top=8.dp,bottom=24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Primero el estado del vínculo; debajo, mover la música y gestionar el enlace.
        DeviceIdentity(
            remote?.optString("name")?.takeIf { it.isNotBlank() && it != "null" } ?: peer ?: "Vincula un móvil",
            when { connected -> "Conectado · Red local"; linked -> "Sin conexión"; else -> "Sin vincular" },
            connected,
        ) {
            if (!connected) {
                Text(if (linked) "Abre Oto en el móvil y usa la misma red. Se reconectará automáticamente."
                    else "Conecta ambos equipos a la misma red. En el móvil, abre Dispositivos y toca «Escanear código QR».",
                    style = OtoType.body, color = faint)
                if (linked) FilledTonalButton(
                    onClick = { showQr = !showQr }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = .12f),
                        contentColor = MaterialTheme.colorScheme.primary),
                ) {
                    Icon(Icons.Rounded.QrCode2, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (showQr) "Ocultar QR" else "Volver a vincular con QR")
                }
            }
        }
        if (connected) {
            // Un solo paso, según dónde esté la música: aquí se envía; en el móvil (o mostrándolo), se trae.
            val other = remote!!
            val otherSong = other.optString("id").takeIf { it.isNotBlank() && it != "null" }?.let { other.optString("title") }
            val here = mirrored == null && local.id != null
            ContinueListening(
                artwork = if (here) local.artwork else other.optString("artwork").takeUnless { it.isBlank() || it == "null" },
                song = if (here) local.title else otherSong,
                where = when {
                    here -> if (local.playing) "Sonando en este ordenador" else "En pausa en este ordenador"
                    otherSong != null -> if (other.optBoolean("playing")) "Sonando en el móvil" else "En pausa en el móvil"
                    else -> "Pon algo en cualquiera de los dos"
                },
                action = if (here) "Enviar al móvil" else "Traer a este ordenador",
                sending = here,
                enabled = !busy && (here || otherSong != null),
                onClick = { if (here) action("La música continúa en el móvil") { devices.transferThere() } else action("La música continúa aquí") { devices.transferHere() } },
            )
        }
        AnimatedVisibility(!connected && (!linked || showQr)) {
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                val qr = remember(devices.pairing) {
                    val bits = MultiFormatWriter().encode(devices.pairing, BarcodeFormat.QR_CODE, 260, 260)
                    BufferedImage(260, 260, BufferedImage.TYPE_INT_RGB).apply { for (y in 0 until 260) for (x in 0 until 260) setRGB(x,y, if(bits[x,y]) 0 else 0xffffff) }.toComposeImageBitmap()
                }
                Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) { Image(qr,"Código QR de vinculación",Modifier.sizeIn(maxWidth=232.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(10.dp)) }
            }
        }
        // Tras ~20 s sin que llegue el móvil, la causa más común en Linux es el cortafuegos del PC (issue #2).
        val waitedTooLong = rememberWaitedTooLong(connected)
        val advice = remember(devices.port) { firewallAdvice(devices.port, devices.discoveryPort) }
        AnimatedVisibility(!connected && waitedTooLong) { FirewallHint(advice) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        result?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary) }
        failure?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error) }
        if (linked) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = .055f)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Icon(Icons.Rounded.Sync, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("Cuenta y sincronización", style = OtoType.rowTitle)
                    }
                    Text(if (connected) "Tus listas y Me gusta de Oto se sincronizan en la red local. Los Me gusta de YouTube Music van en su propia lista." else "La sincronización se reanudará al conectar.", style=MaterialTheme.typography.bodySmall, color=faint)
                    syncNotice?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurface.copy(alpha=.64f)) }
                    syncIssue?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error) }
                    OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick=devices::requestAccount,enabled=connected,shape=RoundedCornerShape(16.dp)) { Text(if(accountStatus?.startsWith("Esperando") == true) "Esperando al móvil…" else "Recibir cuenta del móvil") }
                    if(accountStatus?.startsWith("Esperando") == true) Text("Pulsa Compartir cuenta en el móvil. Disponible durante 2 minutos.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
                    else accountStatus?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary) }
                }
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .045f)).padding(horizontal = 10.dp)) {
            RemoteDisclosure("Red local", if (status == "Sin conexión") "Detalles" else status, details, { details = !details })
            AnimatedVisibility(details) {
                Text("Este PC · ${devices.host}:${devices.port} (TCP)\nDescubrimiento · UDP ${devices.discoveryPort}",
                    Modifier.padding(start = 6.dp, end = 6.dp, bottom = 12.dp), style = OtoType.rowSub, color = faint)
            }
            if (linked) {
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = .08f))
                TextButton(onClick = { confirmRevoke = true }, modifier = Modifier.align(Alignment.CenterHorizontally),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Icon(Icons.Rounded.LinkOff, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Desvincular", style = OtoType.rowSub)
                }
            }
        }
    }
    if(confirmRevoke) AlertDialog(onDismissRequest={confirmRevoke=false},shape=RoundedCornerShape(24.dp),title={Text("Desvincular el móvil")},text={Text("Se cerrará la conexión y se generará un nuevo QR. Tu música y tus listas se conservarán.")},confirmButton={TextButton(onClick={confirmRevoke=false;devices.forgetPeer();revoke()}){Text("Desvincular",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton(onClick={confirmRevoke=false}){Text("Cancelar")}})
}
