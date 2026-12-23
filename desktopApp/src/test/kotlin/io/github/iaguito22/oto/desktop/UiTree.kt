package io.github.iaguito22.oto.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull

private fun Any.read(field: String): Any? = javaClass.getDeclaredField(field).apply { isAccessible = true }.get(this)

/** Todo lo que dibuja la escena, también en diálogos y menús, leído de la accesibilidad (Compose no lo da fuera de su biblioteca de pruebas). */
@OptIn(ExperimentalComposeUiApi::class)
internal fun ImageComposeScene.nodes(): List<SemanticsNode> {
    val scene = read("scene")!!
    val owners = listOf(scene.read("mainOwner")!!) + (scene.read("layers") as List<*>).map { it!!.read("owner")!! }
    val out = ArrayList<SemanticsNode>()
    fun walk(n: SemanticsNode) { out += n; n.children.forEach(::walk) }
    owners.forEach { o ->
        val semantics = o.javaClass.getMethod("getSemanticsOwner").apply { isAccessible = true }.invoke(o) as SemanticsOwner
        walk(semantics.unmergedRootSemanticsNode)
    }
    return out
}

internal val SemanticsNode.label: String
    get() = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
        ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()

@OptIn(ExperimentalComposeUiApi::class)
internal fun ImageComposeScene.texts(): List<String> = nodes().map { it.label }.filter { it.isNotEmpty() }

/** Lo que se pulsa y lleva [label]: el propio nodo o el que lo contiene. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun ImageComposeScene.button(label: String): SemanticsNode {
    val start = nodes().lastOrNull { it.label == label } ?: error("No se ve «$label» entre ${texts()}")
    return generateSequence(start) { it.parent }.firstOrNull { it.config.contains(SemanticsActions.OnClick) } ?: error("«$label» no se puede pulsar")
}
