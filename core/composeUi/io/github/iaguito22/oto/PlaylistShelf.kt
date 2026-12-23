package io.github.iaguito22.oto

import io.github.iaguito22.oto.dj.DjMode

/** El id con el que una carpeta suena como una lista (el mismo en el PC y en el móvil). */
internal const val FOLDER_PREFIX = "folder:"

/**
 * Lo que va en Tus listas: una lista suelta, una carpeta ([folder]) con las suyas, o el DJ o
 * Me gusta ([special]). La clave de una carpeta es «d:» + nombre, la misma con la que se fija.
 */
internal data class Shelved(val folder: String?, val lists: List<LocalPlaylist>, val special: String? = null) {
    val key get() = special ?: folder?.let { "d:$it" } ?: lists.first().id

    /** Las carpetas vacías no se mueven: no tienen sitio entre las listas, van delante. */
    val movable get() = special != null || lists.isNotEmpty()

    val name get() = folder ?: lists.firstOrNull()?.name.orEmpty()
}

/**
 * Tus listas en el orden compartido entre el PC y el móvil: las carpetas aún vacías delante y después cada lista suelta, o
 * cada carpeta en el sitio de la primera de sus listas.
 */
internal fun shelfOf(playlists: List<LocalPlaylist>, folders: Set<String>): List<Shelved> {
    val used = playlists.mapNotNullTo(HashSet()) { it.folder }
    return folders.filter { it !in used }.sorted().map { Shelved(it, emptyList()) } +
        playlists.groupBy { it.folder ?: "\u0000" + it.id }.values.map { g -> Shelved(g.first().folder, g) }
}

/**
 * La fila de arriba: lo fijado ([pinned]) con el DJ y Me gusta donde los dejaras ([spots]). Esos dos están siempre, aunque
 * no tengas nada: así se sabe que existen.
 */
internal fun topShelf(pinned: List<Shelved>, liked: LocalPlaylist, spots: Map<String, Int>): List<Shelved> = pinned.toMutableList().apply {
    listOf(Shelved(null, emptyList(), special = "dj"), Shelved(null, listOf(liked), special = LIKED_ID))
        .sortedBy { spots[it.special] ?: 0 }
        .forEach { add((spots[it.special] ?: 0).coerceIn(0, size), it) }
}

/**
 * Tras recolocar [row] (una parte de [shelf], en su nuevo orden), el orden de todas las listas: las movidas vuelven
 * a los mismos huecos entre todas y cada carpeta lleva sus listas consigo.
 */
internal fun reorderedIds(shelf: List<Shelved>, row: List<Shelved>): List<String> {
    val moved = row.filter { it.special == null && it.lists.isNotEmpty() }.iterator()
    val keys = row.mapTo(HashSet()) { it.key }
    return shelf.filter { it.lists.isNotEmpty() }
        .map { if (it.key in keys && moved.hasNext()) moved.next() else it }
        .flatMap { e -> e.lists.map { it.id } }
}

/** Dónde quedan el DJ y Me gusta en la fila de arriba tras recolocarla. */
internal fun spotsOf(row: List<Shelved>): Map<String, Int> =
    row.withIndex().filter { it.value.special != null }.associate { (i, e) -> e.special!! to i }

/** Lo que dice la tarjeta del DJ. [playing]: el modo con el que suena (null: no está puesto). */
internal fun djCardSubtitle(playing: DjMode?, idle: String): String = when (playing) {
    DjMode.Adhd -> "DJ rápido"
    DjMode.Club -> "Temas enteros"
    DjMode.Normal -> "Pinchando"
    null -> idle
}
