package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.iaguito22.oto.desktop.button
import io.github.iaguito22.oto.desktop.label
import io.github.iaguito22.oto.desktop.nodes
import io.github.iaguito22.oto.desktop.texts
import io.github.iaguito22.oto.report.GitHubReporter
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** El diálogo de reportes dibujado fuera de pantalla. Deja capturas en build/reportes-ui para mirarlas. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopReportSessionTest {
    @After fun forget() { ReportSession.account = null; ReportSession.form = ReportForm() }

    private val connect = "Conectar GitHub"
    private val signed = ReportAccount("pepe", "token")

    /** El diálogo como en la ventana: texto claro y la letra de Oto. Nunca llega a GitHub: [create] hace de él. */
    private fun scene(w: Int, h: Int, density: Float, open: () -> Boolean = { true }, close: () -> Unit = {}, create: (String, String, String) -> GitHubReporter.Created = { _, _, _ -> error("no se debía enviar") }) =
        ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
            Box(Modifier.fillMaxSize().background(Color(0xFF151A18))) {
                MaterialTheme(darkColorScheme(primary = Color(0xFFA996DC)), typography = OtoTypography) {
                    CompositionLocalProvider(LocalContentColor provides Color(0xFFEDEDED)) {
                        if (open()) DesktopReportDialog(Color(0xFFA996DC), create, { logs }, close)
                    }
                }
            }
        }
    private var now = 0L
    private fun ImageComposeScene.settle(): ByteArray {
        repeat(40) { now += 50_000_000L; render(now) }
        return render(now).encodeToData(EncodedImageFormat.PNG)!!.bytes
    }
    private fun ImageComposeScene.press(label: String) { button(label).config[SemanticsActions.OnClick].action!!() }
    /** Lo que hay en el campo de texto; null si no se ve. */
    private fun ImageComposeScene.written() = nodes().firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text }
    /** Lo que pasa por otro hilo (leer registros, enviar) no va con el reloj de la escena. */
    private fun ImageComposeScene.until(what: String, done: () -> Boolean) {
        val limit = System.nanoTime() + 10_000_000_000L
        while (!done()) { assertTrue("no llega: $what. ${texts()}", System.nanoTime() < limit); Thread.sleep(10); settle() }
        settle()
    }

    @Test fun firstConnectAndThenWrite() {
        val out = File("build/reportes-ui").apply { mkdirs() }
        for ((w, density) in listOf(760 to 1f, 760 to 1.25f, 420 to 1f)) {
            ReportSession.account = null
            val scene = scene(w, 640, density)
            try {
                File(out, "sin-conectar-$w-${(density * 100).toInt()}.png").writeBytes(scene.settle())
                val before = scene.texts()
                assertTrue("$before", connect in before && before.any { "público" in it })
                for (later in listOf("Añadir los registros", "Esto es todo lo que se publicará", "Enviar")) assertFalse("$later: $before", later in before)
                assertFalse("no se escribe antes de conectar: $before", before.any { "¿Qué ha pasado?" in it })
                ReportSession.account = signed
                scene.until("los registros") { ReportSession.form.logs != null }
                val after = scene.texts()
                for (now in listOf("Añadir los registros", "Esto es todo lo que se publicará", "Enviar")) assertTrue("$now: $after", now in after)
                assertTrue("$after", after.any { "¿Qué ha pasado?" in it } && connect !in after)
                assertTrue("los registros van de serie: $after", after.any { "canciones que has escuchado" in it } && ReportSession.form.withLogs)
            } finally { scene.close() }
        }
    }

    @Test fun theDraftStaysUntilItIsSent() {
        ReportSession.account = signed
        ReportSession.form = ReportForm(about, "C:\\Users\\pepe", "pepe")
        var open by mutableStateOf(true)
        var answer: () -> GitHubReporter.Created = { throw java.io.IOException("sin red") }
        var tries = 0
        val scene = scene(760, 900, 1f, { open }, { open = false }) { _, _, _ -> tries++; answer() }
        fun send() { val n = tries; scene.press("Enviar"); scene.until("el intento") { tries > n && "Enviando…" !in scene.texts() } }
        try {
            scene.until("los registros") { ReportSession.form.logs != null }
            ReportSession.form.text = told
            ReportSession.form.withLogs = false
            scene.settle()
            scene.press("Cerrar"); scene.settle()
            assertFalse(open)
            open = true; scene.settle()
            assertTrue("al reabrir: ${scene.texts()}", told == scene.written())
            assertFalse("la elección de los registros también", ReportSession.form.withLogs)
            send()
            assertTrue("falla el envío: ${scene.texts()}", told == scene.written())
            answer = { throw GitHubReporter.GitHubException("Vuelve a conectar tu cuenta.", unauthorized = true) }
            send()
            assertTrue("caduca la sesión: ${scene.texts()}", connect in scene.texts() && scene.texts().any { "sigue aquí" in it } && "Vuelve a conectar tu cuenta." in scene.texts())
            assertEquals(told, ReportSession.form.text)
            ReportSession.account = signed; scene.settle()
            assertTrue("al volver a conectar: ${scene.texts()}", told == scene.written())
            answer = { GitHubReporter.Created(7, "") }
            send()
            assertTrue("${scene.texts()}", "Reporte #7 publicado en GitHub." in scene.texts())
            assertEquals("ya enviado, empieza de cero", "", ReportSession.form.text)
            assertTrue(ReportSession.form.withLogs)
            assertEquals(3, tries)
        } finally { scene.close() }
    }

    @Test fun theGitHubAccountSurvivesClosingTheDialog() {
        // Issue #10: cada reporte pedía otra vez el código de GitHub.
        val out = File("build/reportes-ui").apply { mkdirs() }
        var open by mutableStateOf(true)
        val scene = ImageComposeScene(760, 640, Density(1f)) {
            Box(Modifier.fillMaxSize().background(Color(0xFF151A18))) { if (open) DesktopReportDialog(readLogs = { logs }) { open = false } }
        }
        fun shot(name: String): ByteArray {
            if (open && ReportSession.account != null) scene.until("los registros") { ReportSession.form.logs != null }
            repeat(40) { now += 50_000_000L; scene.render(now) }
            return scene.render(now).encodeToData(EncodedImageFormat.PNG)!!.bytes.also { File(out, "$name.png").writeBytes(it) }
        }
        try {
            val disconnected = shot("1-sin-cuenta")
            ReportSession.account = ReportAccount("pepe", "token")
            val connected = shot("2-con-cuenta")
            assertFalse("con cuenta se ve el formulario", disconnected.contentEquals(connected))
            open = false
            shot("3-cerrado")
            open = true
            assertArrayEquals("al volver a abrir sigue la cuenta", connected, shot("4-otra-vez"))
        } finally {
            scene.close()
        }
    }

    private val about = listOf("Oto 2.4.1", "Windows 11", "amd64")
    private val told = "Se corta con Oto 2.4.1 a las 00:50:12 en https://youtu.be/dQw4w9WgXcQ?t=12\nEl archivo es C:\\Users\\pepe\\Music\\a.mp3, mi copia E:\\copias\\pepe\\a.mp3 y mi correo pepe@ejemplo.com"
    private val logs = "--- errores.log ---\n2026-12-20 10:00:01 Abriendo C:\\Users\\pepe\\AppData\\x\nCookie: SAPISID=abc123\n--- mix.log ---\n2026-12-20 10:01:00 Canción de Alguien -> Otra canción"
    private fun form() = ReportForm(about, "C:\\Users\\pepe", "pepe").also { it.text = told }

    @Test fun whatIsShownIsWhatIsSent() {
        val out = File("build/reportes-ui").apply { mkdirs() }
        for (withLogs in listOf(false, true)) for ((w, h, density) in listOf(Triple(760, 900, 1f), Triple(760, 640, 1f), Triple(760, 640, 1.25f), Triple(420, 1100, 1f))) {
            val form = form().also { it.withLogs = withLogs; it.logs = logs }
            ReportSession.account = signed
            ReportSession.form = form
            val scene = scene(w, h, density)
            try {
                val png = scene.settle()
                File(out, "reporte-${if (withLogs) "con" else "sin"}-registros-${w}x$h-${(density * 100).toInt()}.png").writeBytes(png)
                var sent: Pair<String, String>? = null
                form.publish { title, body -> sent = title to body; GitHubReporter.Created(1, "") }
                val (title, body) = sent!!
                val seen = scene.texts()
                assertTrue("el título: $seen", title in seen)
                // En la ventana alta cabe todo el reporte: cada línea que se manda está a la vista, y en el mismo orden.
                if (h == 900 || h == 1100) assertEquals(body.trimEnd().lines().filter { it.isNotEmpty() }, seen.drop(seen.indexOf(title) + 1).filter { it in body.lines() && it.isNotEmpty() })
                assertTrue("se puede enviar o cerrar: $seen", "Enviar" in seen && "Cerrar" in seen)
                assertTrue("«Enviar» se lee entero con $w", scene.nodes().last { it.label == "Enviar" }.boundsInWindow.width >= 40 * density)
                assertTrue("que será público", seen.any { "público" in it })
                assertTrue("lo que llevan los registros", seen.any { "canciones que has escuchado" in it && "archivos" in it })
                for (secret in listOf("pepe", "abc123")) assertFalse("se coló «$secret»: $title $body", secret in title + body)
                assertTrue(body, "Oto 2.4.1 a las 00:50:12 en https://youtu.be/dQw4w9WgXcQ?t=12" in body)
                assertEquals(withLogs, "Canción de Alguien" in body)
            } finally {
                scene.close()
            }
        }
    }

    @Test fun logsAreOnUntilTurnedOffAndNothingGoesOutEmpty() {
        val form = ReportForm(about, "C:\\Users\\pepe", "pepe")
        assertTrue(form.withLogs)
        form.logs = logs
        assertFalse("sin texto", form.ready)
        form.text = "No suena"
        assertTrue(form.ready)
        assertTrue("Registros" in form.draft.body)
        form.logs = null
        assertFalse("aún sin leer", form.ready)
        form.withLogs = false
        assertTrue(form.ready)
        assertFalse("Registros" in form.draft.body)
    }

    @Test fun theUserNameIsHiddenOnlyInPaths() {
        assertEquals("[carpeta personal]\\a, D:\\x\\[usuario]\\b, \\\\nas\\[usuario]", hidePersonal("C:\\Users\\pepe\\a, D:\\x\\Pepe\\b, \\\\nas\\pepe", "C:\\Users\\pepe", "pepe"))
        val plain = "pepe dice que https://ejemplo.com/pepe/x y D:\\pepeluis\\a funcionan"
        assertEquals(plain, hidePersonal(plain, "C:\\Users\\pepe", "pepe"))
    }
}
