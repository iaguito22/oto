package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** El QR de «Dispositivos» se lee a cualquier escala, también cuando la ventana es tan baja que se encoge. */
@OptIn(ExperimentalComposeUiApi::class)
class PairingQrUiTest {
    /** Un enlace inventado, con la forma y el largo de uno de verdad. */
    private val fake = """{"oto":1,"identity":"00000000-0000-0000-0000-000000000000","host":"192.168.100.200","port":65000,""" +
        """"secret":"PRUEBA-PRUEBA-PRUEBA-PRUEBA-PRUEBA-PRUEBA-1"}"""

    @Test fun `se descodifica a 100 y 125 por ciento y con poco sitio`() {
        // 1,1 y 1,375 son «Una ventana» al 100 % y al 125 %; 1 y 1,25, el modo de varias ventanas.
        for (density in listOf(1f, 1.1f, 1.25f, 1.375f)) for (side in listOf(232.dp, 180.dp, 40.dp)) {
            val scene = ImageComposeScene(600, 600, Density(density)) {
                Box(Modifier.fillMaxSize().background(Color(0xFF121212)), contentAlignment = Alignment.Center) { PairingQr(fake, side) }
            }
            val map = scene.render(0).toComposeImageBitmap().toPixelMap()
            scene.close()
            val pixels = IntArray(map.width * map.height) { map[it % map.width, it / map.width].toArgb() }
            val read = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(map.width, map.height, pixels))))
            assertEquals("a $density con $side", fake, read.text)
            // Módulos enteros: solo blanco, negro y fondo en la fila del medio (nada de bordes a medio tono).
            val middle = (0 until map.width).map { map[it, map.height / 2] }
            assertTrue("a $density con $side hay grises", middle.count { it.red in .2f.. .8f } == 0)
        }
    }
}
