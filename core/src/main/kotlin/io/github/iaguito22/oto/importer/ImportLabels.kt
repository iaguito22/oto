package io.github.iaguito22.oto.importer

import io.github.iaguito22.oto.grouped
import io.github.iaguito22.oto.songCount
import kotlin.math.roundToInt

/* Lo que se cuenta de una importación, igual en el PC y en el móvil. */

fun listCount(n: Int): String = if (n == 1) "1 lista" else "${grouped(n)} listas"

private fun manySongs(n: Int): String = if (n == 1) songCount(n) else "${grouped(n)} canciones"

/** «1 lista y 1 canción guardadas en Tus listas (en 3 s).» */
fun importedSummary(done: ImportState.Done): String =
    "${listCount(done.lists)} y ${manySongs(done.songs)} guardadas en Tus listas${done.elapsedLabel?.let { " ($it)" }.orEmpty()}."

fun missingSummary(n: Int): String =
    if (n == 1) " 1 canción no se encontró en YouTube Music." else " ${manySongs(n)} no se encontraron en YouTube Music."

/** Cuánto de la barra va lleno: por canciones o, si aún no se sabe cuántas son, por listas. */
val ImportState.Running.fraction: Float get() = when {
    total > 0 -> (done.toFloat() / total).coerceIn(0f, 1f)
    lists > 0 -> ((index + 1).toFloat() / lists).coerceIn(0f, 1f)
    else -> 0f
}

/** null: aún no se sabe cuántas canciones son. */
val ImportState.Running.percent: Int? get() = if (total > 0) (done * 100f / total).roundToInt() else null

val ImportState.Running.songsLabel: String get() =
    if (total > 0) "${grouped(done)} de ${grouped(total)} canciones" else "${grouped(done)} canciones leídas"

/** Lo que falta, al ritmo que lleva. */
fun ImportState.Running.etaLabel(now: Long = System.currentTimeMillis()): String? {
    if (startedAtMs <= 0L || done < 4 || total <= done) return null
    val elapsedMs = now - startedAtMs
    if (elapsedMs < 600L) return null
    val rate = done.toDouble() / (elapsedMs / 1000.0)
    if (rate <= 0.1) return null
    val rem = ((total - done) / rate).roundToInt()
    return when {
        rem <= 3 -> "casi listo"
        rem < 60 -> "~$rem s"
        else -> "~${(rem + 30) / 60} min"
    }
}

val ImportState.Done.elapsedLabel: String? get() = when {
    elapsedMs <= 0L -> null
    elapsedMs < 1000L -> "al momento"
    elapsedMs < 60_000L -> "en ${(elapsedMs / 1000L).coerceAtLeast(1)} s"
    else -> "en ${elapsedMs / 60_000L} min ${(elapsedMs % 60_000L) / 1000L} s"
}

/** Con 16 búsquedas en paralelo sobre HTTP/2 más caché local. */
fun searchTime(songs: Int): String {
    val secs = (songs / SONGS_PER_SECOND).roundToInt()
    return when {
        secs <= 15 -> "unos segundos"
        secs < 60 -> "menos de un minuto"
        else -> "unos ${(secs + 30) / 60} min"
    }
}

private const val SONGS_PER_SECOND = 24.0

/** El nombre y lo que dice debajo cada lista al elegir cuáles traer. */
val SourceList.shownName: String get() = if (liked) "Canciones que te gustan" else name

fun SourceList.detail(imported: Boolean): String {
    val known = trackCount
    return listOfNotNull(
        when {
            pendingYouTubeId != null && known != null -> "~${songCount(known)}"
            pendingYouTubeId != null -> "En YouTube Music"
            else -> songCount(tracks.size)
        },
        "a Me gusta".takeIf { liked },
        "la sigues".takeIf { !own && !liked },
        "ya importada".takeIf { imported },
        "solo las 100 primeras".takeIf { partial },
    ).joinToString(" · ")
}
