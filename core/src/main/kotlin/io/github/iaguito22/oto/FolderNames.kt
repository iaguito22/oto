package io.github.iaguito22.oto

import java.text.Normalizer
import java.util.Locale

private val SPACES = Regex("\\s+")

/** Sin mayúsculas ni espacios de más: «ARTISTAS» y « artistas » se leen igual. Las tildes sí cuentan. */
private fun folderKey(name: String) =
    Normalizer.normalize(name, Normalizer.Form.NFC).trim().replace(SPACES, " ").lowercase(Locale.ROOT)

/**
 * La carpeta de [folders] que ya se llama como [name], o null si está libre. Al cambiar el nombre de [renaming], el suyo
 * no cuenta: puede quedarse igual o cambiar solo las mayúsculas.
 */
fun folderWithName(name: String, folders: Collection<String>, renaming: String? = null): String? {
    val key = folderKey(name)
    return if (key.isEmpty()) null else folders.firstOrNull { it != renaming && folderKey(it) == key }
}

/** Lo que se lee bajo el campo del nombre cuando [folderWithName] encuentra otra. */
fun folderTakenNotice(folder: String): String = "Ya tienes una carpeta «$folder»"
