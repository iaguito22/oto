package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.OtoDirs

/**
 * Qué gráfica dibuja las ventanas. En portátiles con dos (p. ej. AMD integrada + NVIDIA), la integrada se para
 * ~250 ms cada 10–20 s con ventanas transparentes (las del modo de varias ventanas; ver docs/agents/rendimiento.md).
 * La dedicada no, pero gasta más batería: por eso es opcional y viene apagada.
 *
 * Skiko elige la gráfica una sola vez, al crear la primera ventana: se guarda en un archivo que se lee a mano al
 * arrancar (no en DataStore, que es asíncrono) y el cambio se aplica al volver a abrir Oto.
 *
 * Con el ahorro de RAM, «Una ventana» dibuja con la integrada aunque esto esté encendido: el controlador de la dedicada
 * ocupa más ([RamSaverRules.useDedicatedGpu]).
 *
 * Aparte, la ventana del fondo vivo va SIEMPRE con la dedicada ([onDedicated]): con la integrada AMD, una ventana de
 * Skiko hija de Progman se para 245–290 ms cada 10–16 s, y como todas las ventanas comparten el hilo que entrega los
 * cuadros a la gráfica, se paraba todo Oto, también la letra. El resto de ventanas sigue con la de siempre.
 */
internal object DesktopGraphics {
    private const val KEY = "gpu"
    private const val PROPERTY = "skiko.gpu.priority"
    private val store get() = OtoDirs.keyValue("desktop_graphics")
    private val lock = Any()

    /** Lo que se usa en esta sesión (fijado en [apply]). */
    var activeDedicated = false
        private set

    var dedicated: Boolean
        get() = store.getString(KEY) == "discrete"
        set(value) = store.putString(KEY, if (value) "discrete" else null)

    /** Antes de crear ninguna ventana. Un `-Dskiko.gpu.priority` puesto a mano (pruebas) manda sobre el ajuste. */
    fun apply() {
        val explicit = System.getProperty(PROPERTY)
        if (explicit == null && isWindowsDesktop && RamSaverRules.useDedicatedGpu(runCatching { dedicated }.getOrDefault(false), RamSaverState.active.value, ShellMode.startedSingle)) {
            System.setProperty(PROPERTY, "discrete")
        }
        activeDedicated = System.getProperty(PROPERTY) == "discrete"
    }

    /**
     * Crea una ventana ([make]) que dibuja con la dedicada aunque el resto de Oto vaya con la integrada: Skiko lee la
     * gráfica de la propiedad al construir cada ventana. Fuera de Windows o con la propiedad puesta, no cambia nada.
     */
    fun <T> onDedicated(make: () -> T): T = synchronized(lock) {
        val old = System.getProperty(PROPERTY)
        val change = priorityForDesktopWindow(old, isWindowsDesktop)
        if (change != null) System.setProperty(PROPERTY, change)
        try { make() } finally { if (change != null) System.clearProperty(PROPERTY) }
    }

    /** La gráfica que hay que pedir para una ventana del escritorio, o null si no hay que tocar nada. */
    fun priorityForDesktopWindow(current: String?, windows: Boolean): String? =
        if (windows && current == null) "discrete" else null
}
