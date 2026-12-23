package io.github.iaguito22.oto.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.iaguito22.oto.OtoDirs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

/**
 * Cuándo actúa el ahorro de RAM ([RamSaver]), sin Skia ni JVM para poder probarlo. Se revisó el 28/11 tras las
 * funciones nuevas (fondo vivo y análisis por adelantado de la cola).
 */
internal object RamSaverRules {
    /**
     * La limpieza de «todo oculto» (soltar carátulas y cachés de Skia, GC completo y recortar la memoria residente) solo
     * si de verdad no se pinta nada de Oto. Con ahorro, Extras está en pausa ([extrasPaused]) y ya no la impide; sin él,
     * el fondo vivo, la hora o los controles siguen dibujando con las ventanas ocultas y la limpieza los pararía.
     */
    fun trimWhileHidden(ramSaver: Boolean, windowsHidden: Boolean, extrasOnScreen: Boolean): Boolean =
        ramSaver && windowsHidden && !extrasOnScreen

    /** Con ahorro no se abren las ventanas de Extras (fondo vivo, hora y controles). Sus ajustes no se tocan. */
    fun extrasPaused(ramSaver: Boolean): Boolean = ramSaver

    /**
     * Con ahorro, «Una ventana» dibuja con la integrada aunque «Gráfica dedicada» esté encendida (sin tocar ese ajuste).
     * En el modo de varias ventanas se respeta: son transparentes y con la integrada se paran ~250 ms cada pocos segundos.
     */
    fun useDedicatedGpu(dedicated: Boolean, ramSaver: Boolean, singleWindow: Boolean): Boolean = dedicated && !(ramSaver && singleWindow)

    /** Lo que se espera a que la música aguante una limpieza antes de dejarla para la siguiente. */
    const val PAUSE_WAIT_MS = 30_000L
    const val VISIBLE_SETTLE_MS = 10_000L
    const val VISIBLE_CHECK_MS = 4_000L
    const val VISIBLE_LIMIT_MB = 150L
    private const val VISIBLE_GAP_MS = 30_000L
    private const val INPUT_QUIET_MS = 2_500L
    private const val BUSY_GAP_MS = 60_000L

    /**
     * Recortar ahora con Oto a la vista. Tras un recorte, lo que se use vuelve a cargarse: mientras manejas Oto se espera a
     * una pausa, pero como mucho un minuto, para que un rato largo navegando no lo deje sin efecto.
     */
    fun trimVisible(residentMb: Long, sinceLastMs: Long, focused: Boolean, inputIdleMs: Long): Boolean = when {
        residentMb <= VISIBLE_LIMIT_MB || sinceLastMs < VISIBLE_GAP_MS -> false
        focused && inputIdleMs < INPUT_QUIET_MS -> sinceLastMs >= BUSY_GAP_MS
        else -> true
    }

    /** Analizar por adelantado la cola del DJ o de la radio baja canciones enteras: con ahorro, no (tampoco hay mezcla). */
    fun scoutQueue(ramSaver: Boolean): Boolean = !ramSaver
}

/**
 * Si el ahorro está encendido, con una copia en un archivo que se lee a mano: el ajuste de verdad está en DataStore
 * (asíncrono) y hace falta antes de crear la primera ventana, para elegir la gráfica y no abrir el fondo vivo un instante
 * al arrancar. Aparte de [RamSaver] para no cargar Skia tan pronto.
 */
internal object RamSaverState {
    private val store get() = OtoDirs.keyValue("ram_saver")
    private val _active = MutableStateFlow(read(store))
    val active: StateFlow<Boolean> = _active.asStateFlow()

    /** Se lee antes de abrir el perfil. Si el archivo falta o está roto, sin ahorro: Oto tiene que abrirse igual. */
    internal fun read(store: io.github.iaguito22.oto.KeyValueFile): Boolean = runCatching { store.getString("on") == "true" }.getOrDefault(false)

    fun set(on: Boolean) {
        if (_active.value == on) return
        _active.value = on
        runCatching { store.putString("on", if (on) "true" else null) }.onFailure { Timber.w(it, "No se pudo guardar el ahorro de RAM") }
    }
}

/** El fondo vivo, la hora o los controles de Extras están en pantalla (pintan aunque Oto esté oculto). */
@androidx.compose.runtime.Composable
internal fun rememberExtrasOnScreen(): Boolean {
    val saving by RamSaverState.active.collectAsState()
    val enabled by io.github.iaguito22.oto.desktop.wallpaper.WallpaperStore.enabled.collectAsState()
    val settings by io.github.iaguito22.oto.desktop.wallpaper.WallpaperStore.settings.collectAsState()
    return io.github.iaguito22.oto.desktop.wallpaper.wallpaperSupported && !RamSaverRules.extrasPaused(saving) && (enabled || settings.reloj || settings.controles)
}

/**
 * El ahorro de RAM de los dos modos de escritorio («Una ventana» y varias): aplica el ajuste y limpia según haya o no algo
 * de Oto a la vista. Devuelve si está encendido.
 */
@androidx.compose.runtime.Composable
internal fun rememberRamSaver(prefs: io.github.iaguito22.oto.Prefs, windowsHidden: Boolean): Boolean {
    val ramSaver by prefs.ramSaver.collectAsState(initial = RamSaverState.active.value)
    LaunchedEffect(ramSaver) { RamSaver.apply(ramSaver) }
    val extrasOnScreen = rememberExtrasOnScreen()
    LaunchedEffect(ramSaver, windowsHidden, extrasOnScreen) {
        when {
            RamSaverRules.trimWhileHidden(ramSaver, windowsHidden, extrasOnScreen) -> RamSaver.whileHidden()
            ramSaver -> RamSaver.whileVisible()
            windowsHidden && !extrasOnScreen -> RamSaver.whileHiddenGentle()
        }
    }
    return ramSaver
}
