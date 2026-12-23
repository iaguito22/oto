package io.github.iaguito22.oto.ui.menu

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.report.BugReport
import io.github.iaguito22.oto.report.GitHubReporter
import io.github.iaguito22.oto.report.GitHubToken
import io.github.iaguito22.oto.report.LogScrub
import io.github.iaguito22.oto.report.ReportLog
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ajustes → Reportar un error: se conecta la cuenta de GitHub una vez (código en github.com/login/device) y cada
 * reporte abre un issue en el repositorio de Oto a nombre de quien lo manda, con los registros ya limpios.
 */
@Composable
fun ReportView(onBack: () -> Unit) {
    val c = Oto.colors
    val context = LocalContext.current
    val token = remember { GitHubToken(context.applicationContext) }
    val github = remember { GitHubReporter() }
    var login by remember { mutableStateOf(token.login?.takeIf { token.get() != null }) }

    // Sheet ya limita el menú al espacio sobre el teclado.
    Column(Modifier.fillMaxSize().padding(horizontal = Space.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
            Text("Reportar un error", style = OtoType.title, color = c.text)
        }
        Spacer(Modifier.height(Space.sm))
        AnimatedContent(
            targetState = when { !BugReport.enabled -> 0; login == null -> 1; else -> 2 },
            transitionSpec = { fadeIn(tween(Motion.EFFECTS)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) },
            label = "report",
        ) { step ->
            when (step) {
                0 -> Block("Aún no está listo", "Falta conectar Oto con su app de GitHub. Vuelve en la próxima versión.") {}
                1 -> Connect(github, onConnected = { t, l -> token.save(t, l); login = l })
                else -> Compose(github, token, login.orEmpty(), onSignOut = { token.clear(); login = null })
            }
        }
    }
}

/** Conectar la cuenta: un código para escribir en GitHub mientras Oto espera la respuesta. */
@Composable
private fun Connect(github: GitHubReporter, onConnected: (token: String, login: String) -> Unit) {
    val c = Oto.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf<GitHubReporter.DeviceCode?>(null) }
    var asking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun openGitHub(d: GitHubReporter.DeviceCode) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Código de GitHub", d.userCode))
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(d.verificationUri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun start() {
        if (asking) return
        asking = true
        error = null
        scope.launch {
            val d = runCatching { withContext(Dispatchers.IO) { github.deviceCode() } }
                .onFailure { error = it.message ?: "No se pudo hablar con GitHub." }
                .getOrNull()
            asking = false
            code = d ?: return@launch
            openGitHub(d)
            // GitHub pide no preguntar más a menudo que cada «interval» segundos.
            var interval = d.intervalS
            val until = System.currentTimeMillis() + d.expiresInS * 1000L
            while (System.currentTimeMillis() < until) {
                delay(interval * 1000L)
                when (val p = runCatching { withContext(Dispatchers.IO) { github.poll(d) } }.getOrElse { GitHubReporter.Poll.Pending }) {
                    GitHubReporter.Poll.Pending -> Unit
                    is GitHubReporter.Poll.SlowDown -> interval = p.intervalS
                    is GitHubReporter.Poll.Failed -> { error = p.message; code = null; return@launch }
                    is GitHubReporter.Poll.Done -> {
                        val name = runCatching { withContext(Dispatchers.IO) { github.login(p.token) } }
                            .getOrElse { error = it.message ?: "No se pudo leer tu cuenta de GitHub."; code = null; return@launch }
                        onConnected(p.token, name)
                        return@launch
                    }
                }
            }
            error = "El código ha caducado. Pide otro."
            code = null
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        val d = code
        if (d == null) {
            Block(
                "Conecta tu cuenta de GitHub",
                "El reporte se publica como un issue en github.com/${BugReport.REPO}, a tu nombre y a la vista de todos. " +
                    "Oto solo podrá crear issues ahí; tu cuenta no se usa para nada más.",
            ) { Pill(if (asking) "Pidiendo código…" else "Conectar con GitHub", ::start, icon = R.drawable.ic_bug_report) }
        } else {
            Block(
                "Escribe este código en GitHub",
                "Se ha copiado. En la página que se ha abierto, pégalo y pulsa «Authorize». Oto se conecta solo al volver.",
            ) {
                Text(
                    d.userCode,
                    style = OtoType.title.copy(fontSize = 30.sp, letterSpacing = 3.sp, fontFamily = FontFamily.Monospace),
                    color = c.text,
                    modifier = Modifier.fillMaxWidth().padding(bottom = Space.md),
                )
                Pill("Abrir GitHub otra vez", { openGitHub(d) }, filled = false)
            }
        }
        error?.let { Text(it, style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(Space.md)) }
    }
}

/** El reporte a medias. Solo en memoria: sigue ahí si se sale de la página, caduca la cuenta o falla el envío. */
internal object ReportDraft {
    var text by mutableStateOf("")
    var withLogs by mutableStateOf(true)

    /** Ya publicado: el siguiente empieza de cero. */
    fun clear() { text = ""; withLogs = true }
}

/** Escribir el reporte y mandarlo. */
@Composable
private fun Compose(github: GitHubReporter, token: GitHubToken, login: String, onSignOut: () -> Unit) {
    val c = Oto.colors
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val text = ReportDraft.text
    val withLogs = ReportDraft.withLogs
    var showLogs by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf<String?>(null) }
    val crash = remember { ReportLog.lastCrash(app) }
    var sending by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf<GitHubReporter.Created?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // Los registros se leen al entrar (lo de justo antes de abrir el reporte) y ya limpios, para enseñarlos tal cual.
    LaunchedEffect(Unit) { logs = withContext(Dispatchers.IO) { LogScrub.clean(ReportLog.collect()) } }

    fun send() {
        if (sending || text.isBlank()) return
        sending = true
        error = null
        scope.launch {
            val t = token.get()
            if (t == null) { onSignOut(); return@launch }
            val body = BugReport.body(text, ReportLog.about(app), logs.takeIf { withLogs }, crash.takeIf { withLogs })
            runCatching { withContext(Dispatchers.IO) { github.createIssue(t, BugReport.title(text), body) } }
                .onSuccess { sent = it; ReportDraft.clear(); if (withLogs) ReportLog.forgetCrash(app) }
                .onFailure { e ->
                    error = e.message ?: "No se pudo enviar."
                    if ((e as? GitHubReporter.GitHubException)?.unauthorized == true) onSignOut()
                }
            sending = false
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        val done = sent
        if (done != null) {
            Block("Enviado", "Es el issue #${done.number}. Si contestan, GitHub te avisará.") {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Pill("Ver en GitHub", { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(done.url))) } })
                    Pill("Otro reporte", { sent = null }, filled = false)
                }
            }
            return@Column
        }
        Box(
            Modifier.fillMaxWidth().heightIn(min = 150.dp).clip(RoundedCornerShape(Radius.lg)).background(c.field).padding(Space.md),
        ) {
            val style = OtoType.body.copy(color = c.text)
            if (text.isEmpty()) Text("¿Qué ha pasado? Qué hacías, qué esperabas y qué ha ocurrido.", style = OtoType.body, color = c.textFaint)
            BasicTextField(
                value = text,
                onValueChange = { ReportDraft.text = it },
                enabled = !sending,
                textStyle = style,
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().heightIn(min = 118.dp),
            )
        }
        Spacer(Modifier.height(Space.sm))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.lg)).clickable(enabled = !sending) { ReportDraft.withLogs = !withLogs }.padding(horizontal = Space.md, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Incluir los registros", style = OtoType.rowTitle, color = c.text)
                Text(
                    if (crash != null) "Lo que Oto anotó hace poco y su último cierre inesperado, sin cookies, cuentas, correos ni IPs."
                    else "Lo que Oto anotó hace poco, sin cookies, cuentas, correos ni IPs.",
                    style = OtoType.rowSub, color = c.textMuted,
                )
            }
            Spacer(Modifier.width(10.dp))
            SettingsSwitch(withLogs)
        }
        AnimatedVisibility(withLogs, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Column {
                Text(
                    if (showLogs) "Ocultar los registros" else "Ver lo que se envía",
                    style = OtoType.rowSub, color = c.accent,
                    modifier = Modifier.clip(RoundedCornerShape(Radius.lg)).clickable { showLogs = !showLogs }.padding(horizontal = Space.md, vertical = 8.dp),
                )
                AnimatedVisibility(showLogs) {
                    Box(
                        Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(Radius.lg)).background(c.field)
                            .verticalScroll(rememberScrollState(Int.MAX_VALUE)).horizontalScroll(rememberScrollState()).padding(Space.sm),
                    ) {
                        Text(
                            logs?.takeLast(20_000) ?: "Leyendo…",
                            style = OtoType.rowSub.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp),
                            color = c.textMuted, softWrap = false,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(Space.md))
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            Text("Como @$login", style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.weight(1f))
            Pill("Desconectar", onSignOut, filled = false)
            Spacer(Modifier.width(Space.sm))
            Box(Modifier.alpha(if (text.isBlank() || sending || (withLogs && logs == null)) 0.45f else 1f)) {
                Pill(if (sending) "Enviando…" else "Enviar", { if (!withLogs || logs != null) send() })
            }
        }
        error?.let { Text(it, style = OtoType.rowSub, color = c.textMuted, modifier = Modifier.padding(Space.md)) }
        Spacer(Modifier.height(Space.lg))
    }
}
