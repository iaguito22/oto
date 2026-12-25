package io.github.iaguito22.oto

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Espera a que lo guardado cumpla [ok], con límite. Si un flujo de DataStore se abre a mitad de una escritura, se queda
 * con el valor viejo (pendientes.md); en los compartidos (`liked`, `playlists`, `playlistModes`) releer no basta: si el
 * código escribe por su cuenta, abrirlos antes con `first()`.
 */
suspend fun <T> Flow<T>.eventually(what: String, ok: (T) -> Boolean): T {
    var last: T? = null
    return withTimeoutOrNull(10_000) {
        var value = first()
        while (!ok(value)) { last = value; delay(5); value = first() }
        value
    } ?: throw AssertionError("$what; lo último leído: $last")
}
