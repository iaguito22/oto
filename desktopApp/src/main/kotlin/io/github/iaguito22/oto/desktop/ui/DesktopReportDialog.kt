package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.desktop.ErrorLog
import io.github.iaguito22.oto.desktop.desktopVersion
import io.github.iaguito22.oto.report.BugReport
import io.github.iaguito22.oto.report.GitHubReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.io.RandomAccessFile
import java.net.URI

internal class ReportAccount(val login: String, val token: String)

/** La cuenta de GitHub y el reporte a medias: duran hasta cerrar Oto y nunca se escriben en el perfil. */
internal object ReportSession {
    var account by mutableStateOf<ReportAccount?>(null)
    /** Sigue aquí si se cierra el diálogo, caduca la sesión o falla el envío. Solo se cambia por uno vacío al publicarse. */
    var form by mutableStateOf(ReportForm())
}

/** El reporte mientras se escribe. [draft], ya limpio, es lo que se enseña y lo que se publica: nunca se monta otro aparte. */
internal class ReportForm(
    private val about: List<String> = listOf("Oto $desktopVersion", System.getProperty("os.name"), System.getProperty("os.arch")),
    private val home: String = System.getProperty("user.home").orEmpty(),
    private val user: String = System.getProperty("user.name").orEmpty(),
) {
    var text by mutableStateOf("")
    var withLogs by mutableStateOf(true)
    /** Null: aún sin leer. */
    var logs by mutableStateOf<String?>(null)

    val draft by derivedStateOf {
        BugReport.draft(hidePersonal(text, home, user), about, logs.takeIf { withLogs }?.let { hidePersonal(it, home, user) })
    }
    val ready get() = text.isNotBlank() && (!withLogs || logs != null)

    fun publish(createIssue: (title: String, body: String) -> GitHubReporter.Created) = draft.let { createIssue(it.title, it.body) }
}

/** La carpeta personal y, en rutas de otros discos, las carpetas que se llaman como el usuario. Los enlaces no se tocan. */
internal fun hidePersonal(text: String, home: String, user: String): String {
    var out = text
    if (home.isNotBlank()) for (path in setOf(home, home.replace('\\', '/'), home.replace("\\", "\\\\")))
        out = out.replace(path, "[carpeta personal]", ignoreCase = true)
    if (user.length < 2) return out
    return Regex("""(?i)https?://\S+|(?<=[\\/])${Regex.escape(user)}(?=[\\/\s"'<>:;,.)]|$)""")
        .replace(out) { if ("://" in it.value) it.value else "[usuario]" }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopReportDialog(
    accent: Color = MaterialTheme.colorScheme.primary,
    createIssue: (token: String, title: String, body: String) -> GitHubReporter.Created = GitHubReporter()::createIssue,
    readLogs: () -> String = ::desktopReportLogs,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val github = remember { GitHubReporter() }
    val form = ReportSession.form
    // Cerrar el diálogo no desconecta (#10): se vuelve a entrar solo tras cerrar Oto, o con «Usar otra cuenta».
    val account = ReportSession.account
    var code by remember { mutableStateOf<GitHubReporter.DeviceCode?>(null) }
    var connection by remember { mutableStateOf<Job?>(null) }
    var sending by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf<GitHubReporter.Created?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun openBrowser(url: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { Desktop.getDesktop().browse(URI(url)) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "No se pudo abrir el navegador. Abre $url manualmente."
            }
        }
    }

    fun connect() {
        if (connection != null) return
        error = null
        connection = scope.launch {
            try {
                val next = withContext(Dispatchers.IO) { github.deviceCode() }
                code = next
                openBrowser("https://github.com/login/device")
                ReportSession.account = awaitReportAccount(github, next)
                error = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubReporter.GitHubException) {
                error = e.message
            } catch (_: Exception) {
                error = "No se pudo conectar con GitHub. Inténtalo otra vez."
            } finally {
                code = null
                connection = null
            }
        }
    }

    LaunchedEffect(form, form.withLogs, account != null) {
        if (account == null || !form.withLogs || form.logs != null) return@LaunchedEffect
        form.logs = withContext(Dispatchers.IO) { readLogs() }
    }
    // El borrador se queda, pero sus registros se vuelven a leer al abrir otra vez: interesa lo último.
    DisposableEffect(form) { onDispose { form.logs = null } }

    fun send() {
        val current = ReportSession.account ?: return
        if (sending || !form.ready) return
        sending = true
        error = null
        scope.launch {
            try {
                sent = withContext(Dispatchers.IO) { form.publish { title, body -> createIssue(current.token, title, body) } }
                ReportSession.form = ReportForm()
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubReporter.GitHubException) {
                if (e.unauthorized) ReportSession.account = null
                error = e.message
            } catch (_: Exception) {
                error = "No se pudo confirmar el envío. Revisa GitHub antes de reintentar."
            } finally {
                sending = false
            }
        }
    }

    val device = code
    val issue = sent
    LibraryDialog(
        "Reportar un error", { if (!sending) onClose() }, { DialogIcon(Icons.Rounded.BugReport, accent) },
        subtitle = {
            DialogSubtitle(when {
                issue != null -> "Gracias. Ya está publicado."
                account != null -> "Será público en GitHub, como @${account.login}"
                else -> "Será público: cualquiera podrá leerlo en GitHub, con tu usuario"
            })
        },
        width = 480.dp, spacing = 16.dp,
    ) {
        when {
            issue != null -> Text("Reporte #${issue.number} publicado en GitHub.", style = OtoType.body)
            device != null -> {
                Text("Escribe este código en GitHub y autoriza a Oto. Después podrás escribir el reporte.", style = OtoType.body, color = Color.White.copy(alpha = .75f))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SelectionContainer { Text(device.userCode, style = OtoType.title) }
                    TextButton(onClick = { openBrowser("https://github.com/login/device") }) { Text("Abrir GitHub", color = accent) }
                }
            }
            // Primero la cuenta y después escribir: así nada de lo escrito depende de que la conexión salga bien.
            account == null -> Text(
                if (form.text.isBlank()) "Cuenta qué ha fallado y se publicará en GitHub, donde se arreglan los fallos de Oto. Conecta tu cuenta para empezar; antes de enviarlo verás todo lo que se publica."
                else "Lo que habías escrito sigue aquí. Conecta tu cuenta para continuar.",
                style = OtoType.body, color = Color.White.copy(alpha = .75f))
            else -> ReportEditor(form, accent, !sending, Modifier.weight(1f, fill = false))
        }
        error?.let { Text(it, style = OtoType.rowSub, color = MaterialTheme.colorScheme.error) }
        // Si no caben en una fila (diálogo estrecho), «Usar otra cuenta» se queda encima.
        FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically) {
            if (issue == null && account != null) TextButton(enabled = !sending, onClick = { ReportSession.account = null }) {
                Text("Usar otra cuenta", color = Color.White.copy(alpha = .65f))
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                when {
                    issue != null -> TextButton(onClick = onClose) { Text("Cerrar", color = Color.White.copy(alpha = .65f)) }
                    // Mientras se conecta, cancelar vuelve al principio sin cerrar.
                    connection != null -> DialogCancel { connection?.cancel() }
                    // Con cuenta es «Cerrar»: lo escrito no se descarta.
                    account != null -> TextButton(enabled = !sending, onClick = onClose) { Text("Cerrar", color = Color.White.copy(alpha = .65f)) }
                    else -> DialogCancel(onClose)
                }
                Spacer(Modifier.width(8.dp))
                when {
                    issue != null -> DialogAction("Ver en GitHub", true, accent) { openBrowser(issue.url) }
                    account == null -> DialogAction(if (connection != null) "Conectando…" else "Conectar GitHub", connection == null, accent, ::connect)
                    else -> DialogAction(if (sending) "Enviando…" else "Enviar", form.ready && !sending, accent, ::send)
                }
            }
        }
    }
}

/** Qué ha pasado, si van los registros y, debajo, el reporte tal como quedará en GitHub. */
@Composable
private fun ReportEditor(form: ReportForm, accent: Color, enabled: Boolean, modifier: Modifier) {
    val field = RoundedCornerShape(14.dp)
    val draft = form.draft
    val lines = remember(draft.body) { draft.body.trimEnd().lines() }
    LazyColumn(modifier.fillMaxWidth()) {
        item(key = "texto") {
            BasicTextField(
                form.text, { form.text = it.take(10_000) },
                Modifier.fillMaxWidth().heightIn(min = 92.dp).clip(field).background(Color.White.copy(alpha = .055f))
                    .border(1.dp, Color.White.copy(alpha = .08f), field).padding(horizontal = 15.dp, vertical = 14.dp),
                enabled = enabled, maxLines = 6, textStyle = OtoType.body.copy(color = Color.White), cursorBrush = SolidColor(accent),
                decorationBox = { inner ->
                    Box {
                        if (form.text.isEmpty()) Text("¿Qué ha pasado? Cuenta qué hacías y qué esperabas.", style = OtoType.body, color = Color.White.copy(alpha = .3f))
                        inner()
                    }
                },
            )
        }
        item(key = "registros") {
            Box(Modifier.padding(vertical = 8.dp)) {
                SettingsToggle(MobileIcons.queueMusic, "Añadir los registros",
                    "Ayudan a encontrar el fallo. Llevan las canciones que has escuchado con su fecha y hora, tus gustos para el DJ y nombres de archivos tuyos.",
                    form.withLogs, accent) { if (enabled) form.withLogs = !form.withLogs }
            }
        }
        item(key = "titulo") {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp, 16.dp)).background(PreviewFill).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Esto es todo lo que se publicará", style = OtoType.rowSub, color = accent)
                if (form.text.isBlank()) Text("Escribe qué ha pasado para ver el reporte completo.", style = OtoType.rowSub, color = Color.White.copy(alpha = .5f))
                else Text(draft.title, style = OtoType.rowTitle)
                if (form.withLogs && form.logs == null) Text("Leyendo los registros…", style = OtoType.rowSub, color = Color.White.copy(alpha = .5f))
                if (form.withLogs && form.logs?.isBlank() == true) Text("No hay registros guardados.", style = OtoType.rowSub, color = Color.White.copy(alpha = .5f))
            }
        }
        items(lines) { line ->
            // Las marcas de GitHub (desplegable y bloque de código) se ven más apagadas que el contenido.
            val markup = line.startsWith("<") || line.startsWith("```") || line == "---"
            Text(line, Modifier.fillMaxWidth().background(PreviewFill).padding(horizontal = 16.dp), fontSize = 12.sp, lineHeight = 17.sp,
                color = Color.White.copy(alpha = if (markup) .35f else .75f))
        }
        item(key = "fin") { Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(0.dp, 0.dp, 16.dp, 16.dp)).background(PreviewFill).padding(top = 14.dp)) }
    }
}

private val PreviewFill = Color.Black.copy(alpha = .22f)

private suspend fun awaitReportAccount(github: GitHubReporter, code: GitHubReporter.DeviceCode): ReportAccount {
    val start = System.nanoTime()
    val expiresAfter = code.expiresInS * 1_000_000_000L
    var interval = code.intervalS.coerceAtLeast(1)
    while (true) {
        delay(interval * 1000L)
        if (System.nanoTime() - start >= expiresAfter) {
            throw GitHubReporter.GitHubException("El código ha caducado. Pide otro.")
        }
        when (val result = withContext(Dispatchers.IO) { github.poll(code) }) {
            GitHubReporter.Poll.Pending -> Unit
            is GitHubReporter.Poll.SlowDown -> interval = maxOf(interval, result.intervalS)
            is GitHubReporter.Poll.Failed -> throw GitHubReporter.GitHubException(result.message)
            is GitHubReporter.Poll.Done -> {
                val login = withContext(Dispatchers.IO) { github.login(result.token) }
                return ReportAccount(login, result.token)
            }
        }
    }
}

private fun desktopReportLogs(): String {
    val files = listOf(ErrorLog.file, File(OtoDirs.filesDir, "mix.log"))
    return files.mapNotNull { file ->
        val tail = runCatching {
            RandomAccessFile(file, "r").use { input ->
                val length = input.length()
                val start = (length - 12_000).coerceAtLeast(0)
                input.seek(start)
                val buffer = ByteArray((length - start).toInt())
                input.readFully(buffer)
                val text = buffer.decodeToString()
                if (start == 0L) text else text.substringAfter('\n', "")
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
        tail?.let { "--- ${file.name} ---\n$it" }
    }.joinToString("\n\n")
}
