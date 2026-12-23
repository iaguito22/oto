package io.github.iaguito22.oto.remote

import io.github.iaguito22.oto.ui.RemoteIcon
import io.github.iaguito22.oto.ui.RemoteDisclosure
import io.github.iaguito22.oto.ui.DeviceIdentity
import io.github.iaguito22.oto.ui.ContinueListening
import io.github.iaguito22.oto.ui.RetryingImage
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.iaguito22.oto.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.ui.theme.OtoTheme
import kotlinx.coroutines.launch

class DevicesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // La notificación también puede abrir Dispositivos sin que el reproductor esté visible.
        setContent { OtoTheme { DevicesSheet { finish() } } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevicesSheet(onDismiss: () -> Unit) {
    val c = Oto.colors
    val scheme = if (c.dark) darkColorScheme() else lightColorScheme()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    MaterialTheme(
        colorScheme = scheme.copy(
            primary = c.accent, onPrimary = c.onAccent, secondary = c.accent,
            surface = c.base, onSurface = c.text, onSurfaceVariant = c.textMuted,
            surfaceVariant = c.field, outline = c.textFaint, surfaceTint = Color.Transparent,
        ),
        typography = Typography(
            bodyLarge = OtoType.body, bodyMedium = OtoType.body, bodySmall = OtoType.rowSub,
            titleLarge = OtoType.title, titleMedium = OtoType.rowTitle, titleSmall = OtoType.rowTitle,
            labelLarge = OtoType.rowTitle, labelMedium = OtoType.rowSub, labelSmall = OtoType.rowSub,
            headlineMedium = OtoType.title,
        ),
    ) {
        ModalBottomSheet(
            onDismissRequest = onDismiss, sheetState = sheet,
            shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
            containerColor = c.base.copy(alpha = .97f), contentColor = c.text,
            dragHandle = { BottomSheetDefaults.DragHandle(color = c.textFaint) },
        ) {
            DevicesContent {
                scope.launch { sheet.hide(); if (!sheet.isVisible) onDismiss() }
            }
        }
    }
}

@Composable
private fun DevicesContent(onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val app = context.applicationContext as OtoApp
    val devices = app.devices
    LaunchedEffect(devices) {
        if (devices.canResume && !devices.enabled) {
            androidx.core.content.ContextCompat.startForegroundService(context, android.content.Intent(context, ConnectionService::class.java))
        }
    }
    val status by devices.link.status.collectAsStateWithLifecycle()
    val syncNotice by devices.syncNotice.collectAsStateWithLifecycle()
    val syncIssue by devices.syncIssue.collectAsStateWithLifecycle()
    val remote by devices.link.remote.collectAsStateWithLifecycle()
    val local by app.player.localState.collectAsStateWithLifecycle()
    val following by devices.following.collectAsStateWithLifecycle()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmAccount by remember { mutableStateOf(false) }
    var accountSent by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var paired by remember { mutableStateOf(devices.canResume) }
    fun action(block:suspend ()->Unit) {
        if(busy) return
        busy=true; error=null; result=null
        // En la app, no en la pantalla: salir de Dispositivos no corta una transferencia a medias.
        app.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            try { block() } catch(e:Exception) { if(e is kotlinx.coroutines.CancellationException) throw e; error=e.message ?: "No se pudo completar la acción" }
            finally { busy=false }
        }
    }
    fun scan() {
        GmsBarcodeScanning.getClient(context).startScan()
            .addOnSuccessListener { scan -> runCatching { devices.pair(scan.rawValue ?: error("Código vacío")); paired=true }.onFailure { error=it.message } }
            .addOnFailureListener { error=it.message }
    }
    val connected = remote!=null
    val linked = connected || paired
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha=.68f)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            RemoteIcon(ImageVector.vectorResource(R.drawable.ic_arrow_back), "Volver", onClick = onClose)
            Text("Dispositivos", style = OtoType.rowTitle)
        }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
            .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Primero el estado del vínculo; debajo, mover la música y gestionar el enlace.
            DeviceIdentity(
                remote?.textOrNull("name") ?: if(linked) "Oto Desktop" else "Vincula un ordenador",
                when { connected -> "Conectado · Red local"; linked -> "Sin conexión"; else -> "Sin vincular" },
                connected,
                ImageVector.vectorResource(R.drawable.ic_link_devices),
                MaterialTheme.typography.titleMedium,
            ) {
                if (!connected) {
                    Text(if (linked) "Abre Oto en el ordenador y usa la misma red. Se reconectará automáticamente."
                        else "Conecta ambos equipos a la misma red. En Oto Desktop, abre Dispositivos para ver el código.",
                        style = OtoType.body, color = faint)
                    if (linked) {
                        var waitedTooLong by remember { mutableStateOf(false) }
                        LaunchedEffect(Unit) { kotlinx.coroutines.delay(FIREWALL_HINT_AFTER_MS); waitedTooLong = true }
                        AnimatedVisibility(waitedTooLong) {
                            Text(firewallHint(devices.pairedPort), style = OtoType.rowSub, color = Oto.colors.textMuted)
                        }
                    }
                    Button(onClick = ::scan, shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Icon(ImageVector.vectorResource(R.drawable.ic_link_qr), null, Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(if (linked) "Volver a escanear el QR" else "Escanear código QR")
                    }
                }
            }
            if (connected) {
                // Un solo paso, según dónde esté la música: aquí se envía; en el ordenador (o siguiéndolo), se trae.
                val other = remote!!
                val otherSong = other.textOrNull("id")?.let { other.text("title") }
                val here = following == null && local.id != null
                ContinueListening(
                    artwork = { RemoteArtwork(if (here) local.artwork else other.textOrNull("artwork"), it) },
                    song = if(here) local.title else otherSong,
                    where = when {
                        here -> if(local.playing) "Sonando en este móvil" else "En pausa en este móvil"
                        otherSong != null -> if(other.optBoolean("playing")) "Sonando en el ordenador" else "En pausa en el ordenador"
                        else -> "Pon algo en cualquiera de los dos"
                    },
                    action = if(here) "Enviar al ordenador" else "Traer a este móvil",
                    arrow = ImageVector.vectorResource(if (here) R.drawable.ic_link_north_east else R.drawable.ic_link_south_west),
                    enabled = !busy && (here || otherSong != null),
                    onClick = { if(here) action { devices.transferThere();result="La música continúa en el ordenador" } else action { devices.transferHere();result="La música continúa aquí" } },
                )
            }
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            result?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary) }
            error?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error) }
            if(linked) {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = .055f)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Cuenta y sincronización",style=MaterialTheme.typography.titleSmall)
                        Text(if(connected) "Tus listas y Me gusta de Oto se sincronizan en la red local. Los Me gusta de YouTube Music van en su propia lista." else "La sincronización se reanudará al conectar.",style=MaterialTheme.typography.bodySmall,color=faint)
                        syncNotice?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurface.copy(alpha=.64f)) }
                        syncIssue?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error) }
                        OutlinedButton(enabled=connected && !busy,onClick={confirmAccount=true},shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth()) { Text("Compartir cuenta") }
                        Text(if(accountSent) "Cuenta enviada al ordenador" else "Inicia sesión en el ordenador con tu cuenta del móvil.",style=MaterialTheme.typography.bodySmall,color=if(accountSent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha=.64f))
                    }
                }
            }
            Surface(shape = RoundedCornerShape(18.dp), color = Oto.colors.field) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                    RemoteDisclosure("Red local", if (status == "Sin conexión") "Detalles" else status, details, ImageVector.vectorResource(R.drawable.ic_link_expand_more)) { details = !details }
                    AnimatedVisibility(details) {
                        Text("La conexión es directa entre los dos equipos, sin pasar por internet.",
                            Modifier.padding(start = 6.dp, end = 6.dp, bottom = 12.dp), style = OtoType.rowSub, color = faint)
                    }
                    if (linked) {
                        HorizontalDivider(color = Oto.colors.line)
                        TextButton(onClick = { confirmDisconnect = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            Text("Desvincular", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
    if(confirmDisconnect) AlertDialog(onDismissRequest={confirmDisconnect=false},shape=RoundedCornerShape(24.dp),title={Text("Desvincular el ordenador")},text={Text("Se cerrará la conexión local. Tu música y tus listas se conservarán.")},confirmButton={TextButton(onClick={confirmDisconnect=false;devices.disconnect();paired=false}){Text("Desvincular",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton(onClick={confirmDisconnect=false}){Text("Cancelar")}})
    if(confirmAccount) AlertDialog(
        onDismissRequest={confirmAccount=false},
        shape=RoundedCornerShape(24.dp),
        title={Text("Compartir cuenta")},
        text={Text("Se enviará tu sesión de YouTube Music al ordenador conectado para que pueda usar tu cuenta. Hazlo solo con un ordenador de confianza.")},
        confirmButton={TextButton(onClick={confirmAccount=false; action { devices.sendAccount(); accountSent=true }}) { Text("Compartir") }},
        dismissButton={TextButton(onClick={confirmAccount=false}) { Text("Cancelar") }},
    )
}

@Composable private fun RemoteArtwork(url: String?, modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.onSurface.copy(alpha=.05f)), contentAlignment=Alignment.Center) {
        Icon(ImageVector.vectorResource(R.drawable.ic_library_music), null, tint=MaterialTheme.colorScheme.onSurface.copy(alpha=.15f))
        RetryingImage(model=url, contentDescription=null, modifier=Modifier.fillMaxSize(), contentScale=androidx.compose.ui.layout.ContentScale.Crop)
    }
}
