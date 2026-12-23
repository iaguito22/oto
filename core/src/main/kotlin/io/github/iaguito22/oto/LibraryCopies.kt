package io.github.iaguito22.oto

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** «Copias de tus listas» en Ajustes: lo mismo en el móvil y en el PC, cada uno con su aspecto. */
class LibraryCopies(private val prefs: Prefs, private val vault: LibraryVault) {
    /** Una copia elegida y lo que volvería con ella. Se enseña antes de tocar nada. */
    data class Chosen(val label: String, val copy: LibraryCopy, val back: LibraryRestore)
    data class State(
        val entries: List<LibraryVault.Entry> = emptyList(),
        val chosen: Chosen? = null,
        val message: String? = null,
        val undo: LibraryRestore? = null,
        val busy: Boolean = false,
    )

    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private val lock = Mutex()

    private suspend fun work(f: suspend () -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            mutable.update { it.copy(busy = true) }
            try { f() } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { mutable.update { it.copy(message = "No se pudo: ${e.message ?: "error al leer o escribir"}") } }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }

    suspend fun refresh() = work { mutable.update { it.copy(entries = vault.entries()) } }

    suspend fun choose(entry: LibraryVault.Entry) = work { preview("la copia ${label(entry.date)}", vault.read(entry.file)) }

    /** Un archivo elegido a mano: el de «Guardar en un archivo» o una copia automática. */
    suspend fun open(file: java.io.File) = work { preview("ese archivo", vault.read(file)) }

    private suspend fun preview(label: String, copy: LibraryCopy?) {
        if (copy == null) { mutable.update { it.copy(chosen = null, message = "Eso no es una copia de Oto o está incompleta.") }; return }
        val back = prefs.missingFrom(copy)
        mutable.update {
            if (back.isEmpty) it.copy(chosen = null, message = "No falta nada: tienes todo lo que hay en $label.")
            else it.copy(chosen = Chosen(label, copy, back), message = null)
        }
    }

    fun dismiss() = mutable.update { it.copy(chosen = null, message = null) }

    suspend fun restore() = work {
        val chosen = mutable.value.chosen ?: return@work
        val back = prefs.restoreCopy(chosen.copy)
        mutable.update { it.copy(chosen = null, message = "Recuperado: ${back.describe()}.", undo = back, entries = vault.entries()) }
    }

    suspend fun undo() = work {
        val back = mutable.value.undo ?: return@work
        prefs.undoRestore(back)
        mutable.update { it.copy(undo = null, message = "Deshecho: tus listas están como antes.") }
    }

    /** [write] recibe el texto de la copia. */
    suspend fun export(write: (String) -> Unit) = work {
        val copy = prefs.libraryCopy()
        if (copy.isEmpty) { mutable.update { it.copy(message = "Aún no hay nada que guardar.") }; return@work }
        write(copy.encode())
        mutable.update { it.copy(message = "Guardado: ${summary(copy.lists.size, copy.songs, copy.liked.size)}${followed(copy.followed.size)}.") }
    }

    companion object {
        private val DAY = DateTimeFormatter.ofPattern("d 'de' MMMM", Locale.forLanguageTag("es"))

        fun label(date: LocalDate, today: LocalDate = LocalDate.now()): String = when (date) {
            today -> "de hoy"
            today.minusDays(1) -> "de ayer"
            else -> "del ${DAY.format(date)}"
        }

        fun title(e: LibraryVault.Entry, today: LocalDate = LocalDate.now()): String =
            (if (e.before) "Antes de recuperar, " else "") + label(e.date, today).let { if (e.before) it.removePrefix("de ").removePrefix("del ") else it.removePrefix("de ").removePrefix("del ").replaceFirstChar(Char::uppercase) }

        private fun followed(n: Int) = when (n) { 0 -> ""; 1 -> ", y 1 artista que sigues"; else -> ", y $n artistas que sigues" }

        fun summary(lists: Int, songs: Int, liked: Int) =
            "$lists ${if (lists == 1) "lista" else "listas"}, $songs ${if (songs == 1) "canción" else "canciones"} y $liked Me gusta"
    }
}
