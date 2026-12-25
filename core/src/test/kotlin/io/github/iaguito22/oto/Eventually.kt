package io.github.iaguito22.oto

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Espera a que lo guardado cumpla [ok], volviendo a leer cada vez. Un `first { … }` sobre un DataStore puede no terminar
 * nunca: si empieza a leer a mitad de una escritura, recibe el valor viejo y no el aviso del nuevo (pendientes.md).
 */
suspend fun <T> Flow<T>.eventually(what: String, ok: (T) -> Boolean): T {
    var last: T? = null
    return withTimeoutOrNull(10_000) {
        var value = first()
        while (!ok(value)) { last = value; delay(5); value = first() }
        value
    } ?: throw AssertionError("$what; lo último leído: $last")
}
