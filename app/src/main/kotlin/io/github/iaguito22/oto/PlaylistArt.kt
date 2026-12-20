package io.github.iaguito22.oto

/** Mismo orden y composición en el móvil y en Android Auto. */
internal fun playlistArt(songs: List<Heard>): List<String> {
    val covers = songs.asSequence().mapNotNull { it.artwork }.distinct().take(4).toList()
    return if (covers.size == 4) covers else covers.take(1)
}
