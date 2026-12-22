package io.github.iaguito22.oto.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * El temporizador para dormir. Vive solo en memoria: cerrar la app del todo lo quita.
 *
 * Por minutos, baja [gain] poco a poco los últimos [FADE_MS] y entonces avisa por [expired]: quien suena se pausa. Al
 * acabar la canción no hay nada que contar aquí: el reproductor se para solo al final y llama a [finish].
 *
 * [now]: un reloj que siga contando con el móvil dormido (el de `delay` no lo hace), por eso se vuelve a mirar cada poco.
 */
class SleepTimer(private val scope: CoroutineScope, private val now: () -> Long) {
    sealed interface Mode {
        data class Minutes(val minutes: Int, val endsAt: Long) : Mode
        data object EndOfSong : Mode
    }

    private val _mode = MutableStateFlow<Mode?>(null)
    val mode: StateFlow<Mode?> = _mode.asStateFlow()

    private val _gain = MutableStateFlow(1f)
    /** Lo que hay que multiplicar al volumen: 1 casi siempre, y hasta 0 al ir acabando. */
    val gain: StateFlow<Float> = _gain.asStateFlow()

    private val _expired = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Se acabó el tiempo: hay que pausar. */
    val expired: SharedFlow<Unit> = _expired.asSharedFlow()

    private var job: Job? = null

    @Synchronized
    fun minutes(minutes: Int) {
        val mode = Mode.Minutes(minutes, now() + minutes * 60_000L)
        _mode.value = mode
        run {
            restore()
            while (true) {
                val left = mode.endsAt - now()
                if (left <= 0L) break
                _gain.value = fadeGain(left)
                delay(if (left > FADE_MS) (left - FADE_MS).coerceAtMost(RECHECK_MS) else FADE_STEP_MS)
            }
            _gain.value = 0f
            _mode.value = null
            _expired.tryEmit(Unit)
            // Ya en pausa, el volumen vuelve a su sitio para cuando se le dé a play.
            delay(RELEASE_MS)
            _gain.value = 1f
        }
    }

    @Synchronized
    fun endOfSong() {
        _mode.value = Mode.EndOfSong
        run { restore() }
    }

    @Synchronized
    fun cancel() {
        _mode.value = null
        run { restore() }
    }

    /** La canción acabó y el reproductor se paró solo. */
    @Synchronized
    fun finish() {
        if (_mode.value == Mode.EndOfSong) _mode.value = null
    }

    private fun run(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    /** Quitado a mitad de la bajada: vuelve a subir en un momento, sin salto. */
    private suspend fun restore() {
        while (_gain.value < 1f) {
            _gain.value = (_gain.value + 0.1f).coerceAtMost(1f)
            if (_gain.value < 1f) delay(30L)
        }
    }

    companion object {
        const val FADE_MS = 30_000L
        private const val FADE_STEP_MS = 100L
        private const val RECHECK_MS = 15_000L
        private const val RELEASE_MS = 1_000L

        /** Volumen con [leftMs] por delante. Al cuadrado: el oído lo nota como una bajada pareja y no como un corte al final. */
        internal fun fadeGain(leftMs: Long): Float {
            val x = (leftMs.toFloat() / FADE_MS).coerceIn(0f, 1f)
            return x * x
        }

        /** Los minutos que quedan, hacia arriba: con 14:01 por delante aún son «15 min». */
        fun minutesLeft(endsAt: Long, now: Long): Int = ((endsAt - now).coerceAtLeast(0L) + 59_999L).div(60_000L).toInt()
    }
}
