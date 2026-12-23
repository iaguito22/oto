package io.github.iaguito22.oto

import java.util.Locale

/* Textos cortos que salen igual en el PC y en el móvil. */

fun songCount(n: Int): String = if (n == 1) "1 canción" else "$n canciones"

private val ES = Locale.forLanguageTag("es-ES")

/** 231 MB, 1,3 GB. */
fun sizeLabel(bytes: Long): String =
    if (bytes >= 1L shl 30) "%.1f GB".format(ES, bytes / (1L shl 30).toDouble()) else "${(bytes + (1L shl 19)) shr 20} MB"

/** 1.234 */
fun grouped(n: Int): String = String.format(ES, "%,d", n)

/** El DJ sin nada tuyo que pinchar. */
const val DJ_EMPTY_TITLE = "Aún no hay música"
const val DJ_EMPTY_HINT = "El DJ pincha con tus listas, tus «Me gusta» y lo que escuchas. Importa tus listas o pon alguna canción."

/** Por qué no ha empezado el DJ, y qué hacer. */
fun djStartFailed(hasMusic: Boolean) =
    if (hasMusic) "No se pudo iniciar el DJ. Comprueba tu conexión." else "El DJ necesita música: importa tus listas o pon alguna canción"
