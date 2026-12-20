package io.github.iaguito22.oto

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Solo reintentos y vigilancia periódica. Nunca bloquea la preparación de una mezcla. */
internal class IdleWork(private val scope: CoroutineScope, private val graceMs: Long = 120_000L) {
    private val ready = MutableStateFlow(true)
    val allowed = ready.asStateFlow()
    private var screenOn = true
    private var active = false
    private var pending: Job? = null

    // Los cambios de pantalla, el reproductor y el temporizador se procesan en el hilo principal.
    fun interactive(value: Boolean) {
        screenOn = value
        update()
    }

    fun playing(value: Boolean) {
        active = value
        update()
    }

    // Play desde los cascos puede necesitar red antes de que Media3 anuncie isPlaying.
    fun resumeRequested() {
        pending?.cancel()
        pending = null
        ready.value = true
        update()
    }

    private fun update() {
        if (screenOn || active) {
            pending?.cancel()
            pending = null
            ready.value = true
        } else if (pending == null) {
            pending = scope.launch {
                delay(graceMs)
                ready.value = false
            }
        }
    }

    suspend fun awaitAllowed() {
        allowed.first { it }
    }
}
