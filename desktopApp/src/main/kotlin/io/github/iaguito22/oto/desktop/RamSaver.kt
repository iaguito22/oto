package io.github.iaguito22.oto.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import io.github.iaguito22.oto.desktop.ui.ArtworkLoader
import io.github.iaguito22.oto.dj.beat.NeuralBeats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.skia.Graphics
import timber.log.Timber
import java.lang.management.ManagementFactory

/**
 * Ahorro de RAM agresivo. Con él activo:
 * - la JVM devuelve al sistema la memoria que no usa (márgenes de montón bajos y GC periódico);
 * - Skia guarda muy poca caché de dibujo y de letras;
 * - también con Oto a la vista, Windows saca de la memoria residente lo que no se toca ([whileVisible]);
 * - con todas las ventanas ocultas se sueltan además las carátulas, las sesiones ONNX y las cachés de dibujo;
 * - Extras (fondo vivo, hora y controles) queda en pausa: cada ventana suya gasta casi como Oto entero;
 * - «Una ventana» no usa la «Gráfica dedicada» (al volver a abrir Oto): su controlador ocupa bastante más ([DesktopGraphics]).
 * Al desactivarlo se vuelven a poner los valores normales.
 */
internal object RamSaver {
    private val isWindows = System.getProperty("os.name").startsWith("Windows")
    private val isLinux = System.getProperty("os.name").startsWith("Linux")
    private val isG1Gc = ManagementFactory.getGarbageCollectorMXBeans().any { it.name.contains("G1", ignoreCase = true) }
    private val normalFontCache = runCatching { Graphics.fontCacheLimit.coerceAtMost(1 shl 20) }.getOrDefault(1 shl 20)
    private val normalResourceCache = runCatching { Graphics.resourceCacheTotalLimit.coerceAtMost(8 shl 20) }.getOrDefault(8 shl 20)

    /** Verdadero mientras todas las ventanas visibles están ocultas en bandeja (permite aflojar timers/bloques PCM). */
    @Volatile var isHidden: Boolean = false
        private set

    /** Callback opcional para descargar recursos nativos adicionales (p. ej. separador de stems ONNX). */
    @Volatile var onTrimNative: (() -> Unit)? = null

    /**
     * Si Oto entero se puede parar un momento sin que se note en la música. Una recolección completa y vaciar la memoria
     * residente (la recolección siguiente tiene que traerla de vuelta) paran Oto 100–300 ms o más: en la 2.4.1 cortaban la
     * canción con Oto en la bandeja (medido el 22/12).
     */
    @Volatile var canPause: () -> Boolean = { true }

    /** Espera a que se pueda parar; `false` si en un rato no se ha podido (en un fundido, o en Linux mientras suena). */
    private suspend fun awaitPause(): Boolean =
        withTimeoutOrNull(RamSaverRules.PAUSE_WAIT_MS) { while (!canPause()) delay(500); true } == true

    fun apply(enabled: Boolean) {
        RamSaverState.set(enabled)
        ArtworkLoader.setRamSaver(enabled)
        runCatching {
            if (enabled) {
                Graphics.fontCacheLimit = 512 shl 10
                Graphics.resourceCacheTotalLimit = 4 shl 20
            } else {
                Graphics.fontCacheLimit = normalFontCache
                Graphics.resourceCacheTotalLimit = normalResourceCache
            }
        }.onFailure { Timber.w(it, "No se pudo ajustar la caché de Skia") }
        // El orden importa: MinHeapFreeRatio nunca puede superar a MaxHeapFreeRatio.
        if (enabled) {
            vmOption("MinHeapFreeRatio", "5"); vmOption("MaxHeapFreeRatio", "15")
            if (isG1Gc) vmOption("G1PeriodicGCInterval", "20000")
        } else {
            vmOption("MaxHeapFreeRatio", "25"); vmOption("MinHeapFreeRatio", "10")
            if (isG1Gc) vmOption("G1PeriodicGCInterval", "15000")
        }
    }

    /**
     * Con todo oculto: suelta carátulas, modelos ONNX ociosos y cachés de dibujo y, si la música lo aguanta ([canPause]),
     * compacta el montón y deja que Windows saque de la memoria residente lo que no se toca.
     */
    suspend fun trimHidden(clearArtwork: Boolean = true) = withContext(Dispatchers.Default) {
        if (clearArtwork) ArtworkLoader.clear()
        runCatching { NeuralBeats.unloadNow() }
        runCatching { onTrimNative?.invoke() }
        runCatching { Graphics.purgeAllCaches() }
        if (!awaitPause()) return@withContext
        System.gc()
        // Otra vez: la recolección ha gastado parte de lo que había por delante.
        if (awaitPause()) releaseToSystem()
    }

    /** Devuelve al sistema lo libre de la memoria nativa y, en Windows, saca de la residente todo lo que no se toca. */
    private fun releaseToSystem() {
        runCatching {
            if (isWindows) {
                val heap = Kernel32Heap.INSTANCE.GetProcessHeap()
                if (heap != null) Kernel32Heap.INSTANCE.HeapCompact(heap, 0)
                emptyWorkingSet()
            } else if (isLinux) Glibc.INSTANCE.malloc_trim(0)
        }.onFailure { Timber.w(it, "No se pudo recortar la memoria residente") }
    }

    internal fun emptyWorkingSet() {
        Psapi.INSTANCE.EmptyWorkingSet(com.sun.jna.platform.win32.Kernel32.INSTANCE.GetCurrentProcess().pointer)
    }

    /** Memoria residente de Oto en MB, o null si no se puede leer. */
    internal fun residentMb(): Long? = runCatching {
        val counters = MemoryCounters()
        val process = com.sun.jna.platform.win32.Kernel32.INSTANCE.GetCurrentProcess()
        if (Psapi.INSTANCE.GetProcessMemoryInfo(process.pointer, counters, counters.size())) Pointer.nativeValue(counters.WorkingSetSize) shr 20 else null
    }.getOrNull()

    /** Milisegundos desde la última tecla o movimiento del ratón. */
    internal fun inputIdleMs(): Long = runCatching {
        val info = com.sun.jna.platform.win32.WinUser.LASTINPUTINFO()
        com.sun.jna.platform.win32.User32.INSTANCE.GetLastInputInfo(info)
        // Contador de 32 bits sin signo: la resta con vuelta sigue siendo correcta.
        (com.sun.jna.platform.win32.Kernel32.INSTANCE.GetTickCount() - info.dwTime).toLong() and 0xFFFFFFFFL
    }.getOrDefault(Long.MAX_VALUE)

    /**
     * Con Oto a la vista: una limpieza completa al empezar y, después, un recorte cada vez que la memoria residente pasa
     * del umbral. Casi todo lo que Oto tiene cargado (arranque de la gráfica, clases, Ajustes…) no se vuelve a tocar; lo
     * que sí, regresa solo al usarse. Se espera a que no estés usando Oto ([RamSaverRules.trimVisible]).
     */
    suspend fun whileVisible() {
        delay(RamSaverRules.VISIBLE_SETTLE_MS)
        trimHidden(clearArtwork = false)
        if (!isWindows) return
        var last = System.nanoTime()
        while (kotlin.coroutines.coroutineContext.isActive) {
            delay(RamSaverRules.VISIBLE_CHECK_MS)
            val sinceLast = (System.nanoTime() - last) / 1_000_000
            val focused = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow != null
            if (RamSaverRules.trimVisible(residentMb() ?: continue, sinceLast, focused, inputIdleMs()) && canPause()) {
                withContext(Dispatchers.IO) { runCatching { emptyWorkingSet() } }
                last = System.nanoTime()
            }
        }
    }

    /** Mientras todo siga oculto, repite el recorte de vez en cuando: el audio vuelve a tocar memoria. */
    suspend fun whileHidden() {
        isHidden = true
        try {
            delay(1500)
            while (kotlin.coroutines.coroutineContext.isActive) {
                trimHidden(clearArtwork = true)
                delay(120_000)
            }
        } finally {
            isHidden = false
        }
    }

    /** En modo normal con la app en bandeja: libera cachés de Skia y memoria residente sin vaciar carátulas. */
    suspend fun whileHiddenGentle() {
        isHidden = true
        try {
            delay(8_000)
            trimHidden(clearArtwork = false)
            // Segundo recorte tras estabilizarse el desmontaje de la ventana D3D/Skia.
            delay(20_000)
            while (kotlin.coroutines.coroutineContext.isActive) {
                trimHidden(clearArtwork = false)
                delay(180_000)
            }
        } finally {
            isHidden = false
        }
    }

    private fun vmOption(name: String, value: String) {
        runCatching {
            ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean::class.java).setVMOption(name, value)
        }.onFailure { Timber.d("Opción JVM $name no disponible: ${it.message}") }
    }

    private interface Psapi : Library {
        fun EmptyWorkingSet(process: Pointer?): Boolean
        fun GetProcessMemoryInfo(process: Pointer?, counters: MemoryCounters, size: Int): Boolean
        companion object { val INSTANCE: Psapi by lazy { Native.load("psapi", Psapi::class.java) } }
    }

    /** PROCESS_MEMORY_COUNTERS: los tamaños son SIZE_T (como un puntero). */
    @Suppress("PropertyName")
    @Structure.FieldOrder("cb", "PageFaultCount", "PeakWorkingSetSize", "WorkingSetSize", "QuotaPeakPagedPoolUsage", "QuotaPagedPoolUsage",
        "QuotaPeakNonPagedPoolUsage", "QuotaNonPagedPoolUsage", "PagefileUsage", "PeakPagefileUsage")
    internal class MemoryCounters : Structure() {
        @JvmField var cb = 0
        @JvmField var PageFaultCount = 0
        @JvmField var PeakWorkingSetSize: Pointer? = null
        @JvmField var WorkingSetSize: Pointer? = null
        @JvmField var QuotaPeakPagedPoolUsage: Pointer? = null
        @JvmField var QuotaPagedPoolUsage: Pointer? = null
        @JvmField var QuotaPeakNonPagedPoolUsage: Pointer? = null
        @JvmField var QuotaNonPagedPoolUsage: Pointer? = null
        @JvmField var PagefileUsage: Pointer? = null
        @JvmField var PeakPagefileUsage: Pointer? = null
    }

    private interface Glibc : Library {
        fun malloc_trim(pad: Long): Int
        companion object { val INSTANCE: Glibc by lazy { Native.load("c", Glibc::class.java) } }
    }

    private interface Kernel32Heap : Library {
        fun GetProcessHeap(): Pointer?
        fun HeapCompact(hHeap: Pointer?, dwFlags: Int): Long
        companion object { val INSTANCE: Kernel32Heap by lazy { Native.load("kernel32", Kernel32Heap::class.java) } }
    }
}
