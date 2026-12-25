package io.github.iaguito22.oto.desktop.ui

import io.github.iaguito22.oto.desktop.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Los símbolos de consumo de Ajustes. Deja capturas en build/consumo-ui para mirarlas. */
@OptIn(ExperimentalComposeUiApi::class)
class ResourceCostTest {
    private val out = File("build/consumo-ui").apply { mkdirs() }

    @Test fun elResumenDiceQueGastaMasYQueMenos() {
        assertEquals("Más CPU y GPU · menos RAM", ResourceCost(listOf(Resource.Cpu, Resource.Gpu), listOf(Resource.Ram), "").summary)
        assertEquals("Menos RAM, CPU y GPU", SettingCosts.ramSaver.summary)
        assertEquals("Más RAM", SettingCosts.severalWindows.summary)
    }

    @Test fun ningunAjusteSeContradiceNiSaleSinExplicacion() {
        SettingCosts.all.forEach {
            assertTrue("sin símbolos: $it", it.more.isNotEmpty() || it.less.isNotEmpty())
            assertTrue("el mismo recurso sube y baja: $it", it.more.intersect(it.less.toSet()).isEmpty())
            assertTrue("sin explicación: $it", it.why.isNotBlank())
        }
    }

    @Test fun losSimbolosSeVenYPulsarEncimaSigueCambiandoElAjuste() {
        var clicks = 0
        val accent = Color(0xFF8FD0C6)
        for (width in listOf(760, 340)) {
            clicks = 0
            val scene = ImageComposeScene(width, 620, Density(1f)) {
                Column(Modifier.fillMaxSize().background(Color(0xFF151A18)).padding(12.dp)) {
                    SettingsToggle(Icons.Rounded.Tune, "Ahorro de RAM", "Casi sin caché de carátulas.", true, accent, SettingCosts.ramSaver) { clicks++ }
                    SettingsToggle(Icons.Rounded.Tune, "Carátula al ritmo", "La carátula late un poco.", true, accent, SettingCosts.coverBeat) {}
                    SettingsToggle(Icons.Rounded.Tune, "Gráfica dedicada", "Apagada: los símbolos se atenúan.", false, accent, SettingCosts.dedicatedGpu) {}
                    SettingsToggle(Icons.Rounded.Tune, "Ahorro de datos", "Usa unos 48 kbps.", true, accent, SettingCosts.dataSaver) {}
                    SettingsToggle(Icons.Rounded.Tune, "Controles de música en el escritorio", "Título largo.", true, accent, SettingCosts.liveWallpaper) {}
                    SettingsToggle(Icons.Rounded.Tune, "Aleatorio", "Sin símbolos.", true, accent) {}
                    CostLegend()
                }
            }
            try {
                var t = 0L
                repeat(60) { t += 16_000_000L; scene.render(t) }
                scene.render(t).capture(File(out, "ajustes-$width.png"))
                // Encima de los símbolos de la primera fila (a la derecha del título): la ayuda no se queda con el clic.
                val at = Offset(200f, 32f)
                scene.sendPointerEvent(PointerEventType.Move, at)
                scene.sendPointerEvent(PointerEventType.Press, at)
                scene.sendPointerEvent(PointerEventType.Release, at)
                scene.render(t + 16_000_000L)
                assertEquals("clic sobre los símbolos a $width px", 1, clicks)
            } finally { scene.close() }
        }
    }
}
