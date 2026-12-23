package io.github.iaguito22.oto.report

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Reportar un error: un issue en [REPO] a nombre de quien lo manda, con su cuenta de GitHub.
 *
 * Se entra con el flujo de dispositivo de una GitHub App («Oto reportes»): Oto enseña un código, se escribe en
 * github.com/login/device y GitHub da un token que solo puede crear issues donde está instalada la app. El
 * [GITHUB_CLIENT_ID] es público por diseño (no hay secreto en la APK); por eso los tokens no deben caducar: sin
 * secreto no se pueden renovar (la app se crea con «Expire user authorization tokens» desmarcado).
 */
object BugReport {
    /** Identificador público de la GitHub App. Vacío: reportar está apagado. */
    const val GITHUB_CLIENT_ID = "Iv23liVJYwEcEcLtenZn"
    const val REPO = "iaguito22/oto"

    /** GitHub corta el cuerpo de un issue en 65 536 caracteres: se deja margen para el texto. */
    const val MAX_BODY = 60_000

    val enabled get() = GITHUB_CLIENT_ID.isNotEmpty()

    /** Lo que se publica, ya limpio. La vista previa enseña este mismo objeto: no se rehace al enviar. */
    data class Draft(val title: String, val body: String)

    fun draft(text: String, about: List<String>, logs: String?, crash: String? = null) = Draft(title(text), body(text, about, logs, crash))

    /** El título: la primera línea del texto, corta y limpia. */
    fun title(text: String): String {
        val first = LogScrub.cleanText(text).trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val cut = if (first.length > 72) first.take(71).trimEnd() + "…" else first
        return "Reporte: " + cut.ifEmpty { "sin descripción" }
    }

    /**
     * El cuerpo del issue: lo que cuenta la persona, de dónde viene y los registros, todo limpio. Si no cabe, se quitan
     * líneas del principio de los registros: lo último es lo que importa.
     */
    fun body(text: String, about: List<String>, logs: String?, crash: String? = null): String {
        val head = buildString {
            append(LogScrub.cleanText(text).trim())
            append("\n\n---\n")
            append(about.joinToString(" · "))
            append("\n\n_Enviado desde Oto → Ajustes → Reportar un error._\n")
        }
        val crashPart = crash?.takeIf { it.isNotBlank() }?.let { section("Último cierre inesperado", LogScrub.clean(it).take(12_000)) }.orEmpty()
        val clean = logs?.takeIf { it.isNotBlank() }?.let(LogScrub::clean) ?: return (head + crashPart).take(MAX_BODY)
        val room = MAX_BODY - head.length - crashPart.length - 200
        if (room <= 0) return (head + crashPart).take(MAX_BODY)
        val lines = clean.lines()
        var kept = clean
        if (kept.length > room) {
            var size = 0
            val tail = ArrayList<String>()
            for (line in lines.asReversed()) {
                if (size + line.length + 1 > room) break
                tail += line
                size += line.length + 1
            }
            kept = tail.asReversed().joinToString("\n")
        }
        val n = kept.lines().size
        return head + crashPart + section("Registros (últimas $n líneas)", kept)
    }

    private fun section(summary: String, text: String) =
        "\n<details><summary>$summary</summary>\n\n```text\n${text.replace("```", "ˋˋˋ")}\n```\n</details>\n"
}

/** Quita de un reporte lo que no debe salir del aparato: cookies, tokens, correos, IPs y parámetros de URLs. */
object LogScrub {
    // La carpeta personal lleva el nombre de usuario del PC: también en rutas de programas que Oto no escribe.
    private val homes: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)\b[a-z]:[\\/]+Users[\\/]+(?:[^\\/\r\n"'<>|:;*?]{1,64}(?=[\\/])|[^\\/\s"'<>|:;*?]+)""") to "[carpeta personal]",
        Regex("""(?<![\w.])/(?:home|Users)/[^/\s"'<>:;]+""") to "[carpeta personal]",
    )
    private val tokens: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)\bbearer\s+[\w.~+/=-]+""") to "Bearer [oculto]",
        Regex("""\b(?:gh[opsru]_|github_pat_)[A-Za-z0-9_]{10,}""") to "[token]",
        Regex("""\bAIza[0-9A-Za-z_-]{20,}""") to "[clave]",
    )
    private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""") to "[correo]"
    private val ipv6 = Regex("""(?i)\b(?:[0-9a-f]{1,4}:){4,7}[0-9a-f]{1,4}\b""") to "[ip]"

    private val rules: List<Pair<Regex, String>> = listOf(
        // Cabeceras y campos con secretos: se tapa todo lo que sigue en la línea.
        Regex("""(?i)\b(cookie|set-cookie|authorization|x-goog-[\w-]*auth[\w-]*|sapisid\w*|__secure-[\w-]+|login_info|sid|hsid|ssid|apisid|access_token|refresh_token|device_code|password|passwd|secret|api[_-]?key)\b\s*[:=]\s*[^\n]*""")
            to "$1=[oculto]",
    ) + tokens + listOf(
        // De las URLs solo queda el sitio y la ruta: las de audio llevan IP, firma y caducidad.
        Regex("""(https?://[^\s?#"'<>]+)[?#][^\s"'<>]*""") to "$1?…",
        email,
        Regex("""\b(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)\b""") to "[ip]",
        ipv6,
    ) + homes + listOf(
        // Cadenas largas sin espacios (visitorData, firmas, tokens que no se reconocen por nombre).
        Regex("""[A-Za-z0-9_\-+/%]{48,}={0,2}""") to "[…]",
    )

    /** Para lo que escribe la persona: tapa lo mismo, pero sin llevarse frases, versiones, horas ni enlaces de YouTube. */
    private val textRules: List<Pair<Regex, String>> = listOf(
        // Una cabecera pegada entera: ahí toda la línea es secreta.
        Regex("""(?i)\b(cookie|set-cookie|authorization|x-goog-[\w-]*auth[\w-]*|sapisid\w*|__secure-[\w-]+|login_info|hsid|ssid|apisid)\b\s*[:=]\s*[^\n]*""")
            to "$1=[oculto]",
        // Con nombre y valor solo se tapa el valor: lo de después suele ser parte de la frase.
        Regex("""(?i)\b(sid|access_token|refresh_token|device_code|token|password|passwd|contrase[nñ]a|secret|api[ _-]?key)\b\s*[:=]\s*[^\s,;]+""")
            to "$1=[oculto]",
    ) + tokens + listOf(
        // «si» dice quién compartió el enlace; el resto del enlace de YouTube se queda.
        Regex("""([?&])si=[\w-]+&""") to "$1",
        Regex("""[?&]si=[\w-]+""") to "",
        Regex("""(?i)(https?://(?!(?:[\w-]+\.)*(?:youtube\.com|youtu\.be)/)[^\s?#"'<>]+)[?#][^\s"'<>]*""") to "$1?…",
        email,
        // Cuatro números con puntos también son una versión si lo dice la palabra de antes.
        Regex("""(?i)(?<![\w.])(?<!\b(?:v|versi[oóÓ]n|version|oto|driver|controlador|windows|android)[ :]{1,2})(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)(?![\w]|\.\d)""") to "[ip]",
        ipv6,
    ) + homes + listOf(
        Regex("""(?<![\w/.=+-])(?=[\w+-]*\d)(?=[\w+-]*[A-Za-z])[\w+-]{48,}={0,2}""") to "[…]",
    )

    fun clean(text: String): String = apply(rules, text)

    fun cleanText(text: String): String = apply(textRules, text)

    private fun apply(rules: List<Pair<Regex, String>>, text: String) = rules.fold(text) { acc, (re, to) -> re.replace(acc, to) }
}

/** El flujo de dispositivo de GitHub y la creación del issue, con HttpURLConnection para no depender de nada. */
class GitHubReporter(private val clientId: String = BugReport.GITHUB_CLIENT_ID, private val repo: String = BugReport.REPO) {

    data class DeviceCode(val deviceCode: String, val userCode: String, val verificationUri: String, val expiresInS: Int, val intervalS: Int)

    sealed interface Poll {
        data class Done(val token: String) : Poll
        data object Pending : Poll
        data class SlowDown(val intervalS: Int) : Poll
        data class Failed(val message: String) : Poll
    }

    data class Created(val number: Int, val url: String)

    class GitHubException(message: String, val unauthorized: Boolean = false) : IOException(message)

    fun deviceCode(): DeviceCode {
        val o = form("https://github.com/login/device/code", mapOf("client_id" to clientId))
        o.optString("error").takeIf { it.isNotEmpty() }?.let { throw GitHubException(deviceError(it)) }
        return DeviceCode(
            o.getString("device_code"), o.getString("user_code"),
            o.optString("verification_uri", "https://github.com/login/device"),
            o.optInt("expires_in", 900), o.optInt("interval", 5),
        )
    }

    fun poll(code: DeviceCode): Poll = parsePoll(
        form(
            "https://github.com/login/oauth/access_token",
            mapOf("client_id" to clientId, "device_code" to code.deviceCode, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"),
        ),
        code.intervalS,
    )

    /** El usuario de GitHub del token, para enseñar con qué cuenta se manda. */
    fun login(token: String): String = JSONObject(api("GET", "https://api.github.com/user", token, null)).getString("login")

    fun createIssue(token: String, title: String, body: String): Created {
        val payload = JSONObject().put("title", title).put("body", body).toString()
        val o = JSONObject(api("POST", "https://api.github.com/repos/$repo/issues", token, payload))
        return Created(o.getInt("number"), o.getString("html_url"))
    }

    private fun form(url: String, fields: Map<String, String>): JSONObject {
        val c = open(url, "POST")
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.doOutput = true
        c.outputStream.use { out -> out.write(fields.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }.toByteArray()) }
        val (status, text) = read(c)
        if (status !in 200..299 && !text.trimStart().startsWith("{")) throw GitHubException("GitHub respondió $status")
        return JSONObject(text)
    }

    private fun api(method: String, url: String, token: String, json: String?): String {
        val c = open(url, method)
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        c.setRequestProperty("Authorization", "Bearer $token")
        if (json != null) {
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.doOutput = true
            c.outputStream.use { it.write(json.toByteArray()) }
        }
        val (status, text) = read(c)
        return when (status) {
            in 200..299 -> text
            401 -> throw GitHubException("GitHub ya no acepta esta conexión. Vuelve a conectar tu cuenta.", unauthorized = true)
            403, 404 -> throw GitHubException("GitHub no deja crear el issue ($status). Puede que la app de Oto no esté instalada en $repo.")
            410 -> throw GitHubException("Los issues de $repo están desactivados.")
            422 -> throw GitHubException("GitHub rechazó el reporte (422).")
            else -> throw GitHubException("GitHub respondió $status.")
        }
    }

    private fun open(url: String, method: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "Oto")
    }

    private fun read(c: HttpURLConnection): Pair<Int, String> = try {
        val status = c.responseCode
        val stream = if (status >= 400) c.errorStream else c.inputStream
        status to (stream?.bufferedReader()?.use { it.readText() }.orEmpty())
    } finally {
        c.disconnect()
    }

    companion object {
        internal fun parsePoll(o: JSONObject, interval: Int): Poll {
            o.optString("access_token").takeIf { it.isNotEmpty() }?.let { return Poll.Done(it) }
            return when (val e = o.optString("error")) {
                "authorization_pending" -> Poll.Pending
                "slow_down" -> Poll.SlowDown(o.optInt("interval", interval + 5))
                "expired_token" -> Poll.Failed("El código ha caducado. Pide otro.")
                "access_denied" -> Poll.Failed("Has cancelado la conexión en GitHub.")
                else -> Poll.Failed(deviceError(e))
            }
        }

        internal fun deviceError(e: String) = when (e) {
            "device_flow_disabled" -> "La app de GitHub de Oto no tiene activado «Device Flow»."
            "incorrect_client_credentials" -> "GitHub no reconoce la app de Oto."
            "" -> "GitHub no respondió bien."
            else -> "GitHub dijo: $e"
        }
    }
}
