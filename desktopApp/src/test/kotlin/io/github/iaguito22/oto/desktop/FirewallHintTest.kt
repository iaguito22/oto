package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Aviso del cortafuegos en Dispositivos (issue #2). Deja capturas en build/cortafuegos-ui. */
@OptIn(ExperimentalComposeUiApi::class)
class FirewallHintTest {
    @Test fun linuxDaLosPuertosRealesYLosTresCortafuegos() {
        val advice = firewallAdvice(48733, 48732, "Linux")
        assertTrue(advice.title, "cortafuegos" in advice.title)
        assertTrue(advice.body, "TCP 48733" in advice.body && "UDP 48732" in advice.body)
        assertEquals(listOf("nftables", "ufw", "firewalld"), advice.commands.map { it.first.substringBefore(' ') })
        val all = advice.commands.joinToString("\n") { it.second }
        assertTrue(all, "tcp dport 48733 accept" in all && "udp dport 48732 accept" in all)
        assertTrue(all, "sudo ufw allow 48733/tcp" in all && "sudo ufw allow 48732/udp" in all)
        assertTrue(all, "--add-port=48733/tcp --add-port=48732/udp" in all)
        assertFalse("en el rango no avisa de que cambie", "puede cambiar" in advice.body)
    }

    @Test fun windowsSoloElAvisoGenerico() {
        val advice = firewallAdvice(48731, 48732, "Windows 11")
        assertTrue(advice.commands.isEmpty())
        assertTrue(advice.body, "TCP 48731" in advice.body && "UDP 48732" in advice.body)
    }

    @Test fun unPuertoAleatorioAvisaDeQuePuedeCambiar() {
        assertTrue("puede cambiar" in firewallAdvice(53999, 48732, "Linux").body)
    }

    @Test fun capturas() {
        val out = File("build/cortafuegos-ui").apply { mkdirs() }
        for ((name, os) in listOf("linux" to "Linux", "windows" to "Windows 11")) {
            val scene = ImageComposeScene(460, if (os == "Linux") 720 else 260, Density(1f)) {
                MaterialTheme(darkColorScheme(primary = Color(0xFF8FD0C6), surface = Color(0xFF151A18), onSurface = Color(0xFFE6E9E7))) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF151A18)).padding(22.dp)) { FirewallHint(firewallAdvice(48731, 48732, os)) }
                }
            }
            try {
                scene.render(System.nanoTime())
                val png = File(out, "$name.png")
                png.writeBytes(scene.render(System.nanoTime() + 1_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                assertTrue("debe generar captura no vacía: ${png.name}", png.exists() && png.length() > 0L)
            } finally { scene.close() }
        }
    }
}
