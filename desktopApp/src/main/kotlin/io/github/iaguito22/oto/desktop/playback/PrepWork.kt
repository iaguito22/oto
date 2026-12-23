package io.github.iaguito22.oto.desktop.playback

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.win32.StdCallLibrary
import io.github.iaguito22.oto.desktop.isWindowsDesktop
import io.github.iaguito22.oto.dj.DjDsp
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import timber.log.Timber
import java.util.concurrent.Executors
import java.util.concurrent.ForkJoinPool

/**
 * Los hilos que preparan mezclas y analizan canciones: pocos, y a prioridad normal. **Nunca por debajo**: para limpiar
 * memoria, Java espera a que se paren todos sus hilos, y con el PC ocupado Windows deja sin turno a los de prioridad
 * baja. La música y la ventana se quedaban esperándolos hasta 9,6 s (medido con la 2.4.1). El trabajo cede por ser poco a
 * la vez; bajar la prioridad solo vale para un proceso entero que no suena ([lowerThisProcess]).
 */
internal object PrepWork {
    const val PRIORITY = Thread.NORM_PRIORITY
    internal const val BELOW_NORMAL = 0x4000
    private const val NICE = 10
    private const val PRIO_PROCESS = 0

    /** Render del puente y análisis por adelantado. */
    val dispatcher: ExecutorCoroutineDispatcher by lazy {
        var n = 0
        Executors.newFixedThreadPool(2) { r -> Thread(r, "oto-prep-${n++}").apply { isDaemon = true; priority = PRIORITY } }
            .asCoroutineDispatcher()
    }

    /** Hilos para lo que [DjDsp] reparte: un tercio de los núcleos, para que la mezcla no los ocupe todos de golpe. */
    internal fun dspThreads(cores: Int): Int = (cores / 3).coerceIn(1, 4)

    fun install() {
        DjDsp.threadPriority = PRIORITY
        DjDsp.pool = lazy {
            ForkJoinPool(dspThreads(Runtime.getRuntime().availableProcessors()), { pool ->
                ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(pool).apply { name = "oto-prep-dsp-$poolIndex"; priority = PRIORITY }
            }, null, false)
        }
    }

    /** Todo este proceso por debajo de lo normal: el Club largo ([LongBridgeWorker]), que no toca audio ni interfaz. */
    fun lowerThisProcess() {
        if (!isWindowsDesktop) return nice()
        runCatching {
            Native.load("kernel32", Kernel::class.java).SetPriorityClass(Kernel32.INSTANCE.GetCurrentProcess(), BELOW_NORMAL)
        }.onFailure { Timber.w(it, "No se pudo bajar la prioridad del proceso") }
    }

    internal interface Kernel : StdCallLibrary {
        fun SetPriorityClass(process: WinNT.HANDLE, priority: Int): Boolean
        fun GetPriorityClass(process: WinNT.HANDLE): Int
    }

    private interface LibC : Library {
        fun setpriority(which: Int, who: Int, priority: Int): Int
    }

    private fun nice() {
        runCatching { Native.load("c", LibC::class.java).setpriority(PRIO_PROCESS, 0, NICE) }
            .onFailure { Timber.w(it, "No se pudo bajar la prioridad del proceso con nice") }
    }
}
