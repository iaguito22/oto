package io.github.iaguito22.oto.dj

/**
 * Lo que está en la biblioteca pero no es una canción para pinchar: tutoriales y lecciones (con tablatura), versiones
 * instrumentales de guitarra, piano o violín y mezclas de una hora. Ronda app 2 (16/12): el DJ puso «Lily - Alan Walker |
 * Fingerstyle Guitar Cover | TAB Tutorial» y sus dos mezclas quedaron sin nota («es un video tutorial de youtube»). En la
 * biblioteca de Iago hay unos 20 vídeos así. Las versiones cantadas («Shania Yan Cover», «ACOUSTIC COVER») sí valen.
 * Solo lo aparta el DJ: en la biblioteca siguen estando.
 */
object DjNonSong {
    /** Más larga que esto no es una canción (mezclas, directos enteros, vídeos de una hora). */
    const val MAX_SECONDS = 15 * 60

    private val PATTERNS = listOf(
        """tutorial""",
        """lesson""",
        """how to play""",
        """made easy""",
        """fingerstyle""",
        """(guitar|piano|violin|cello|ukulele|bass|drum)\s+(cover|version|tab|tutorial|lesson)""",
        """cover\s+by\s+.*\b(guitar|piano|violin|cello|ukulele)""",
        """\b\d+\s*hours?\b""",
        """\bhour\s+(mix|loop|version)\b""",
    ).map { Regex(it, setOf(RegexOption.IGNORE_CASE)) } +
        // «TAB» en mayúsculas (tablatura); «con spill tab» es una canción.
        Regex("""(?<!\p{L})TABS?(?!\p{L})""")

    fun matches(title: String, seconds: Int?, artist: String = ""): Boolean {
        // El canal de tablaturas publica también vídeos con sólo el título de la canción.
        if (artist.trim().equals("Kenneth Acoustic", ignoreCase = true)) return true
        if (seconds != null && seconds > MAX_SECONDS) return true
        return PATTERNS.any { it.containsMatchIn(title) }
    }
}
