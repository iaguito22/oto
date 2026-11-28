package io.github.iaguito22.oto.desktop

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/**
 * Cuándo actúa el ahorro de RAM ([RamSaver]), sin Skia ni JVM para poder probarlo. Se revisó el 28/11 tras las
 * funciones nuevas (fondo vivo y análisis por adelantado de la cola).
 */
internal object RamSaverRules {
    /**
     * La limpieza de «todo oculto» (soltar carátulas y cachés de Skia, GC completo y recortar la memoria residente) solo
     * si de verdad no se pinta nada de Oto: el fondo vivo, la hora o los controles de Extras siguen dibujando con las
     * ventanas ocultas, y esa limpieza cada 2 min les quitaría lo que usan y los pararía unos milisegundos.
     */
    fun trimWhileHidden(ramSaver: Boolean, windowsHidden: Boolean, extrasOnScreen: Boolean): Boolean =
        ramSaver && windowsHidden && !extrasOnScreen

    /** Analizar por adelantado la cola del DJ o de la radio baja canciones enteras: con ahorro, no (tampoco hay mezcla). */
    fun scoutQueue(ramSaver: Boolean): Boolean = !ramSaver
}

/** El fondo vivo, la hora o los controles de Extras están puestos (pintan aunque Oto esté oculto). */
@androidx.compose.runtime.Composable
internal fun rememberExtrasOnScreen(): Boolean {
    val enabled by io.github.iaguito22.oto.desktop.wallpaper.WallpaperStore.enabled.collectAsState()
    val settings by io.github.iaguito22.oto.desktop.wallpaper.WallpaperStore.settings.collectAsState()
    return io.github.iaguito22.oto.desktop.wallpaper.wallpaperSupported && (enabled || settings.reloj || settings.controles)
}
