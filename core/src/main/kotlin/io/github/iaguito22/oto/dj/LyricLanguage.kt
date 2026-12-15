package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.lyrics.Lyrics
import java.text.Normalizer

/**
 * Idioma de la letra (código ISO 639-1) sin red: el que trae la fuente o, si no, por palabras muy frecuentes y por
 * escritura (hangul, kana). Null si no hay letra o no está claro. Lo usa el DJ para seguir el mood: dentro del mismo
 * género, Melendi → una canción en inglés de League of Legends chocó (ronda 54, «Pop» y «Pop»).
 */
object LyricLanguage {
    private val stop = mapOf(
        "es" to setOf("que", "el", "la", "los", "las", "y", "en", "de", "mi", "tu", "te", "me", "yo", "no", "es", "un", "una", "por", "con", "para", "pero", "como", "si", "se", "lo", "le", "mas", "esta", "todo", "quiero", "cuando", "eres", "soy", "estoy", "nada", "porque", "vida"),
        "en" to setOf("the", "you", "i", "and", "to", "me", "my", "it", "a", "of", "in", "on", "is", "that", "your", "we", "be", "all", "but", "so", "for", "this", "what", "just", "can", "love", "know", "when", "with", "im", "dont", "like", "got"),
        "pt" to setOf("que", "eu", "voce", "nao", "de", "o", "a", "e", "meu", "minha", "um", "uma", "com", "pra", "para", "mais", "ta", "sem", "tudo", "quando", "ele", "ela", "isso", "agora"),
        "fr" to setOf("je", "tu", "le", "la", "les", "et", "de", "un", "une", "pas", "que", "qui", "est", "moi", "toi", "mon", "ma", "dans", "pour", "avec", "sur", "mais", "suis", "nous", "vous"),
        "it" to setOf("che", "il", "la", "e", "di", "un", "una", "non", "mi", "ti", "io", "tu", "per", "con", "sono", "ma", "come", "piu", "tutto", "amore", "questa", "della", "nel"),
        "de" to setOf("ich", "du", "und", "die", "der", "das", "nicht", "ist", "ein", "eine", "mit", "mich", "dich", "wir", "auf", "zu", "es", "sie", "so", "was", "wie", "auch", "nur", "mein"),
    )
    private const val MIN_HITS = 12
    private const val MARGIN = 1.4

    fun of(lyrics: Lyrics?): String? {
        val texts = when (lyrics) {
            is Lyrics.Synced -> {
                lyrics.language?.trim()?.lowercase()?.take(2)?.takeIf { it.length == 2 }?.let { return it }
                lyrics.lines.map { it.text }
            }
            is Lyrics.Plain -> lyrics.lines
            else -> return null
        }
        val text = texts.joinToString(" ")
        var hangul = 0
        var kana = 0
        var letters = 0
        for (c in text) {
            when {
                c in '가'..'힣' || c in 'ᄀ'..'ᇿ' -> hangul++
                c in '぀'..'ヿ' -> kana++
            }
            if (c.isLetter()) letters++
        }
        if (letters == 0) return null
        if (hangul >= 0.25 * letters) return "ko"
        if (kana >= 0.25 * letters) return "ja"
        val words = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").replace("'", "").replace("’", "")
            .split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        // Aciertos por palabra de cada lista, normalizados por su tamaño; gana con margen claro sobre el segundo.
        val raw = stop.mapValues { (_, set) -> words.count { it in set } }
        val norm = raw.mapValues { (k, n) -> n.toDouble() / stop.getValue(k).size }
        val best = norm.maxByOrNull { it.value } ?: return null
        if (raw.getValue(best.key) < MIN_HITS) return null
        val second = norm.filterKeys { it != best.key }.values.maxOrNull() ?: 0.0
        return best.key.takeIf { best.value >= MARGIN * second }
    }
}
