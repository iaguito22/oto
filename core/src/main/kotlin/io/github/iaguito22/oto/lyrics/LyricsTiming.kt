package io.github.iaguito22.oto.lyrics

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * ¿Es esta letra la de tu grabación? Las fuentes palabra a palabra buscan por título y a veces dan la de otra edición:
 * el vídeo (que sigue cantando cuando la tuya ya ha acabado) o un remáster que entra antes. LRCLIB sí dice cuánto dura
 * la grabación de cada letra: con varias que duran lo mismo que la tuya se sabe cuándo se canta cada línea (#16).
 */
internal object LyricsTiming {
    /** Ninguna línea empieza después de que acabe la canción. Sin duración o sin tiempos no se puede saber. */
    fun fits(lyrics: Lyrics, durationMs: Long): Boolean =
        lyrics !is Lyrics.Synced || durationMs <= 0L || lyrics.lines.isEmpty() || lyrics.lines.maxOf { it.start } <= durationMs + END_SLACK_MS

    /**
     * Cuánto hay que mover [lyrics] (positivo: más tarde) para que cuadre con las letras de [sheets] (duración en
     * segundos y líneas) que duran lo mismo que la canción. 0 si ya cuadra, si hay pocas o si no se ponen de acuerdo.
     */
    fun shiftMs(lyrics: Lyrics.Synced, sheets: List<Pair<Double, List<Line>>>, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        val mine = byText(lyrics.lines)
        val shifts = sheets.mapNotNull { (secs, lines) ->
            if (abs(secs - durationMs / 1000.0) > SAME_SONG_S) return@mapNotNull null
            val theirs = byText(lines)
            // Un estribillo repetido solo se empareja si sale las mismas veces en las dos.
            val apart = mine.flatMap { (text, at) ->
                theirs[text]?.takeIf { it.size == at.size }?.zip(at) { b, a -> b - a }.orEmpty()
            }
            if (apart.size < MIN_LINES) return@mapNotNull null
            val m = median(apart)
            // Si la distancia cambia en más de un cuarto de las líneas no es un desplazamiento: es otra interpretación, u otra letra.
            m.takeIf { apart.map { abs(it - m) }.sorted()[(apart.size - 1) * 3 / 4] <= STEADY_MS }
        }
        if (shifts.size < MIN_SHEETS) return 0L
        val shift = median(shifts)
        val agree = shifts.count { abs(it - shift) <= AGREE_MS }
        return if (abs(shift) >= NOTICEABLE_MS && agree >= (shifts.size * AGREE_SHARE).roundToInt()) shift else 0L
    }

    private fun byText(lines: List<Line>): Map<String, List<Long>> = lines
        .map { l -> l.text.lowercase().replace(PARENS, "").filter(Char::isLetterOrDigit) to l.start }
        .filter { it.first.length > 5 }
        .groupBy({ it.first }, { it.second })

    private fun median(values: List<Long>): Long {
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else ((s[s.size / 2 - 1] + s[s.size / 2]) / 2.0).roundToLong()
    }

    private val PARENS = Regex("""\([^)]*\)""")
    private const val END_SLACK_MS = 500L
    private const val SAME_SONG_S = 1.0
    private const val MIN_LINES = 5
    private const val MIN_SHEETS = 3
    private const val STEADY_MS = 250L
    private const val AGREE_MS = 250L
    private const val AGREE_SHARE = 0.6
    private const val NOTICEABLE_MS = 200L
}
