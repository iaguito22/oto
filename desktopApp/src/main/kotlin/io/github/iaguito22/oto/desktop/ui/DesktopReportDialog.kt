package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.desktop.ErrorLog
import io.github.iaguito22.oto.desktop.desktopVersion
import io.github.iaguito22.oto.report.BugReport
import io.github.iaguito22.oto.report.GitHubReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.io.RandomAccessFile
import java.net.URI

internal class ReportAccount(val login: String, val token: String)

/** La cuenta de GitHub de los reportes: dura hasta cerrar Oto y nunca se escribe en el perfil. */
internal object ReportSession {
    var account by mutableStateOf<ReportAccount?>(null)
}

@Composable
internal fun DesktopReportDialog(onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val github = remember { GitHubReporter() }
    val about = remember { listOf("Oto $desktopVersion", System.getProperty("os.name"), System.getProperty("os.arch")) }
    // Cerrar el diálogo no desconecta (#10): se vuelve a entrar solo tras cerrar Oto, o con «Usar otra cuenta».
    val account = ReportSession.account
    var code by remember { mutableStateOf<GitHubReporter.DeviceCode?>(null) }
    var connecting by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf<GitHubReporter.Created?>(null) }
    var description by remember { mutableStateOf("") }
    var includeLogs by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val body = remember(description, about, includeLogs, logs) {
        BugReport.body(description, about, logs.takeIf { includeLogs })
    }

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
        if (connecting) return
        connecting = true
        error = null
        scope.launch {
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
                connecting = false
            }
        }
    }

    LaunchedEffect(includeLogs) {
        if (!includeLogs || logs != null) return@LaunchedEffect
        logs = withContext(Dispatchers.IO) { desktopReportLogs() }
    }

    fun send() {
        val current = ReportSession.account ?: return
        if (sending || description.isBlank() || (includeLogs && logs == null)) return
        sending = true
        error = null
        val title = BugReport.title(description)
        scope.launch {
            try {
                sent = withContext(Dispatchers.IO) { github.createIssue(current.token, title, body) }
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
    AlertDialog(
        onDismissRequest = { if (!sending) onClose() },
        title = { Text("Reportar un error") },
        text = {
            Column(
                Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    issue != null -> Text("Reporte #${issue.number} publicado en GitHub.")
                    device != null -> {
                        Text("Introduce este código en GitHub y autoriza a Oto.")
                        SelectionContainer { Text(device.userCode, style = MaterialTheme.typography.headlineSmall) }
                        TextButton(onClick = { openBrowser("https://github.com/login/device") }) { Text("Abrir GitHub") }
                    }
                    account == null -> Text("El reporte será público en GitHub y se publicará con tu cuenta.")
                    else -> {
                        Text("El reporte será público y se publicará como @${account.login}.")
                        TextButton(enabled = !sending, onClick = { ReportSession.account = null }) { Text("Usar otra cuenta") }
                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it.take(10_000) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !sending,
                            label = { Text("¿Qué ha pasado?") },
                            minLines = 3,
                            maxLines = 6,
                        )
                        TextButton(enabled = !sending, onClick = { includeLogs = !includeLogs }) {
                            Text(if (includeLogs) "Quitar los registros" else "Incluir registros y revisar")
                        }
                        if (includeLogs && logs == null) Text("Leyendo registros…")
                        if (includeLogs && logs != null) {
                            Text("Vista previa del reporte público")
                            SelectionContainer { Text(body, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = {
            TextButton(enabled = !sending, onClick = onClose) { Text(if (issue == null) "Cancelar" else "Cerrar") }
        },
        confirmButton = {
            when {
                issue != null -> TextButton(onClick = { openBrowser(issue.url) }) { Text("Ver en GitHub") }
                account == null -> TextButton(enabled = !connecting, onClick = ::connect) {
                    Text(if (connecting) "Conectando…" else "Conectar con GitHub")
                }
                else -> TextButton(
                    enabled = !sending && description.isNotBlank() && (!includeLogs || logs != null),
                    onClick = ::send,
                ) { Text(if (sending) "Enviando…" else "Publicar reporte") }
            }
        },
    )
}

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
    val combined = files.mapNotNull { file ->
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
    val home = System.getProperty("user.home").orEmpty()
    return if (home.isBlank()) combined else combined
        .replace(home, "[carpeta personal]", ignoreCase = true)
        .replace(home.replace('\\', '/'), "[carpeta personal]", ignoreCase = true)
}
