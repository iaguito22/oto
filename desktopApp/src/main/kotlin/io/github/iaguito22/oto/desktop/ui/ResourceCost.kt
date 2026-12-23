package io.github.iaguito22.oto.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.desktop.LocalWindowTooltipEpoch

/** Lo que puede gastar un ajuste, en el orden en que se enseña. */
internal enum class Resource(val label: String) { Cpu("CPU"), Gpu("GPU"), Ram("RAM"), Network("Internet") }

/**
 * Qué cambia en el consumo con un ajuste encendido: [more] gasta más («+»), [less] gasta menos («−»). [why] sale al pasar
 * el ratón. Solo lo que se nota: un ajuste sin símbolos casi no cambia nada.
 */
internal data class ResourceCost(val more: List<Resource> = emptyList(), val less: List<Resource> = emptyList(), val why: String) {
    /** «Más CPU y GPU · menos RAM». */
    val summary: String get() = listOfNotNull(
        more.takeIf { it.isNotEmpty() }?.let { "más ${names(it)}" },
        less.takeIf { it.isNotEmpty() }?.let { "menos ${names(it)}" },
    ).joinToString(" · ").replaceFirstChar { it.uppercase() }

    private fun names(list: List<Resource>) = list.map { it.label }.let { n ->
        if (n.size < 2) n.joinToString() else n.dropLast(1).joinToString(", ") + " y " + n.last()
    }
}

/**
 * El consumo de cada ajuste del PC. Las cifras son mediciones de `docs/agents/rendimiento.md`; lo que no lleva cifra sale
 * de lo que hace el código y no está medido por separado. Al cambiar lo que hace un ajuste, revisar su línea.
 */
internal object SettingCosts {
    private val cpu = Resource.Cpu
    private val gpu = Resource.Gpu
    private val ram = Resource.Ram
    private val net = Resource.Network

    val severalWindows = ResourceCost(listOf(ram), why = "Con «Varias ventanas»: unos 100 MB más con tres abiertas. Con «Una ventana», nada.")
    val dataSaver = ResourceCost(less = listOf(net, cpu), why = "Baja menos datos, y el DJ y la radio analizan menos canciones por adelantado.")
    val smartMix = ResourceCost(listOf(cpu, ram), why = "A ratos, mientras prepara cada mezcla.")
    val stems = ResourceCost(listOf(gpu, ram), why = "A ratos, mientras separa la voz para una mezcla. Sin una gráfica compatible usa la CPU.")
    val coverBeat = ResourceCost(listOf(cpu, gpu), why = "Solo mientras suena y la carátula está a la vista.")
    val artworkBackground = ResourceCost(listOf(gpu), why = "Al dibujar el fondo. Al cambiar de canción usa también un poco de CPU y RAM.")
    val ramSaver = ResourceCost(less = listOf(ram, cpu, gpu), why = "Suelta lo que no se usa, también con Oto a la vista, pausa Extras y no prepara mezclas.")
    val dedicatedGpu = ResourceCost(listOf(gpu, ram), why = "Usa la gráfica potente: unos 100 MB más, más batería y más calor.")
    val liveWallpaper = ResourceCost(listOf(cpu, gpu, ram), why = "Unos 200 MB, también con el escritorio tapado. La CPU y la GPU, mientras se ve.")
    val desktopWidget = ResourceCost(listOf(ram), why = "Añade una ventana pequeña al escritorio. Con el fondo vivo puesto va dentro de él y casi no suma.")
    val lights = ResourceCost(listOf(cpu), why = "Pasa el audio al laboratorio mientras suena. El navegador gasta aparte.")

    val all = listOf(severalWindows, dataSaver, smartMix, stems, coverBeat, artworkBackground, ramSaver, dedicatedGpu, liveWallpaper, desktopWidget, lights)
}

private val MoreColor = Color(0xFFFFCF7A)
private val LessColor = Color(0xFF8FE3A5)

/** Los símbolos de consumo de un ajuste, junto a su título. Con el ajuste apagado ([active] falso) se ven atenuados. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CostBadges(cost: ResourceCost, active: Boolean) {
    key(LocalWindowTooltipEpoch.current) {
        TooltipArea(tooltip = {
            Surface(color = Color(0xFF30362F), contentColor = Color.White, shape = RoundedCornerShape(8.dp)) {
                Column(Modifier.widthIn(max = 280.dp).padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(cost.summary, style = OtoType.rowSub, color = Color.White)
                    Text(cost.why, style = OtoType.rowSub, color = Color.White.copy(alpha = .7f))
                }
            }
        }) {
            Row(Modifier.clearAndSetSemantics { contentDescription = "Consumo: ${cost.summary}" },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (cost.more.isNotEmpty()) CostGroup("+", cost.more, MoreColor, active)
                if (cost.less.isNotEmpty()) CostGroup("−", cost.less, LessColor, active)
            }
        }
    }
}

@Composable
private fun CostGroup(sign: String, resources: List<Resource>, color: Color, active: Boolean) {
    val tint by animateColorAsState(if (active) color else Color.White.copy(alpha = .34f), tween(160), label = "consumo")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(sign, style = OtoType.rowSub.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold), color = tint)
        resources.forEach { Icon(it.icon, null, Modifier.size(15.dp), tint = tint) }
    }
}

/** Título de un ajuste con sus símbolos de consumo al lado. */
@Composable
internal fun SettingTitle(title: String, cost: ResourceCost?, active: Boolean, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = OtoType.rowTitle, modifier = Modifier.weight(1f, fill = false))
        if (cost != null) CostBadges(cost, active)
    }
}

/** Qué significa cada símbolo, abajo del todo en Ajustes y alineado con los créditos. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun CostLegend() {
    val muted = Color.White.copy(alpha = .5f)
    androidx.compose.foundation.layout.FlowRow(Modifier.padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("+ gasta más", style = OtoType.rowSub, color = MoreColor.copy(alpha = .85f))
        Text("− gasta menos", style = OtoType.rowSub, color = LessColor.copy(alpha = .85f))
        Resource.entries.forEach {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(it.icon, null, Modifier.size(15.dp), tint = muted)
                Text(it.label, style = OtoType.rowSub, color = muted)
            }
        }
    }
}

private val Resource.icon: ImageVector get() = when (this) {
    Resource.Cpu -> CpuIcon
    Resource.Gpu -> GpuIcon
    Resource.Ram -> RamIcon
    Resource.Network -> NetworkIcon
}

/** Chip con patillas por los cuatro lados. */
private val CpuIcon by lazy {
    lineIcon("cpu", "M6.5 6.5h11v11h-11z M10.5 10.5h3v3h-3z M9.5 2.5v4 M14.5 2.5v4 M9.5 17.5v4 M14.5 17.5v4 M2.5 9.5h4 M2.5 14.5h4 M17.5 9.5h4 M17.5 14.5h4")
}
/** Tarjeta gráfica: la chapa a la izquierda y un ventilador. */
private val GpuIcon by lazy {
    lineIcon("gpu", "M2.5 4v16.5 M2.5 6.5h19v10.5h-19 M8.7 11.75a3.3 3.3 0 1 0 6.6 0a3.3 3.3 0 1 0 -6.6 0 M7 17v3h6v-3")
}
/** Módulo de memoria: alargado, con chips y contactos abajo. */
private val RamIcon by lazy {
    lineIcon("ram", "M2 6.5h20v9.5h-20z M7 9.8v3 M12 9.8v3 M17 9.8v3 M5 16v3.5 M9.7 16v3.5 M14.3 16v3.5 M19 16v3.5")
}
private val NetworkIcon by lazy {
    lineIcon("internet", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0 M3 12h18 M12 3c4 4.5 4 13.5 0 18 M12 3c-4 4.5 -4 13.5 0 18")
}

private fun lineIcon(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()
