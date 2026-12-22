package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** El diálogo de reportes dibujado fuera de pantalla. Deja capturas en build/reportes-ui para mirarlas. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopReportSessionTest {
    @After fun forget() { ReportSession.account = null }

    @Test fun theGitHubAccountSurvivesClosingTheDialog() {
        // Issue #10: cada reporte pedía otra vez el código de GitHub.
        val out = File("build/reportes-ui").apply { mkdirs() }
        var open by mutableStateOf(true)
        val scene = ImageComposeScene(760, 640, Density(1f)) {
            Box(Modifier.fillMaxSize().background(Color(0xFF151A18))) { if (open) DesktopReportDialog { open = false } }
        }
        var now = 0L
        fun shot(name: String): ByteArray {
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
}
