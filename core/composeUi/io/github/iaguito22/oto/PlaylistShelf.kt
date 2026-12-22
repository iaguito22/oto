package io.github.iaguito22.oto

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
