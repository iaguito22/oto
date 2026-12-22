package io.github.iaguito22.oto.ui.menu

/** Menos letras que estas ya no dicen de qué canción o lista se habla. */
private const val MIN_NAME = 8
private val NAME = Regex("«([^»]*)»")

/**
 * [text] con los nombres entre «» recortados lo justo para que quepa ([fits]): el final de la frase es lo que dice qué ha
 * pasado y se tiene que leer («Can You Feel M…» ya no está descargada). Se recortan primero los más largos. Si ni así cabe,
 * devuelve la versión más corta.
 */
internal fun fitNames(text: String, fits: (String) -> Boolean): String {
    if (fits(text)) return text
    val longest = NAME.findAll(text).maxOfOrNull { it.groupValues[1].length } ?: return text
    fun cut(max: Int) = NAME.replace(text) { m ->
        val name = m.groupValues[1]
        if (name.length <= max) return@replace m.value
        // Un emoji son dos piezas: no se parte por la mitad.
        val end = if (name[max - 1].isHighSurrogate()) max - 1 else max
        "«${name.take(end).trimEnd()}…»"
    }
    var low = MIN_NAME
    var high = longest - 1
    while (low < high) {
        val mid = (low + high + 1) / 2
        if (fits(cut(mid))) low = mid else high = mid - 1
    }
    return cut(low)
}
