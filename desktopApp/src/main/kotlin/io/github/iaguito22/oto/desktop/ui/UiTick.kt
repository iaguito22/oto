package io.github.iaguito22.oto.desktop.ui

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.swing.SwingUtilities
import kotlin.coroutines.resume

/** Rejilla común de las animaciones de reposo (~17 por segundo). */
internal const val UI_TICK_MS = 60L

/**
 * Espera al siguiente tic común de las animaciones de reposo: barras de «sonando», latido de la carátula,
 * preparación de la mezcla y barra de tiempo. Cada una dormía por su cuenta (50, 60, 65 u 80 ms) y, como cada cambio
 * repinta la ventana entera, juntas pedían 30–37 dibujos por segundo. Con el mismo tic comparten dibujo. En Android hace
 * lo mismo `withSlowFrameNanos`.
 *
 * [periodMs] debe ser múltiplo de [UI_TICK_MS].
 */
internal suspend fun awaitUiTick(periodMs: Long = UI_TICK_MS) = UiTicker.await(periodMs)

/** Lo que falta para el siguiente tic. Si está encima (el temporizador se adelantó), se salta al otro: no hay tics dobles. */
internal fun untilNextUiTick(nowMs: Long, periodMs: Long): Long {
    val left = periodMs - Math.floorMod(nowMs, periodMs)
    return if (left < UI_TICK_MS / 6) left + periodMs else left
}

/**
 * Un solo reloj para todos. Duerme fuera del hilo de la interfaz (sin temporizadores de Swing) y despierta a todos los
 * que tocan en el mismo evento: si llegaran en eventos sueltos, el primero ya habría pedido el dibujo sin los demás.
 * Sin nadie esperando, se para.
 */
private object UiTicker {
    private class Waiter(val dueMs: Long, val continuation: CancellableContinuation<Unit>)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val waiters = ArrayList<Waiter>()
    private var running = false

    private fun nowMs() = System.nanoTime() / 1_000_000L

    suspend fun await(periodMs: Long): Unit = suspendCancellableCoroutine { continuation ->
        val now = nowMs()
        val waiter = Waiter(now + untilNextUiTick(now, periodMs), continuation)
        synchronized(waiters) {
            waiters += waiter
            if (!running) {
                running = true
                scope.launch { run() }
            }
        }
        continuation.invokeOnCancellation { synchronized(waiters) { waiters -= waiter } }
    }

    private suspend fun run() {
        while (true) {
            delay(untilNextUiTick(nowMs(), UI_TICK_MS))
            val limit = nowMs() + UI_TICK_MS / 6
            val ready = synchronized(waiters) {
                if (waiters.isEmpty()) {
                    running = false
                    return
                }
                waiters.filter { it.dueMs <= limit }.also { waiters -= it.toSet() }
            }
            if (ready.isNotEmpty()) SwingUtilities.invokeLater { ready.forEach { it.continuation.resume(Unit) } }
        }
    }
}
