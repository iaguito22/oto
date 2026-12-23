package io.github.iaguito22.oto.desktop

import androidx.compose.ui.unit.Dp
import java.awt.Point
import java.awt.Rectangle

/**
 * El mini deja de serlo cuando Windows lo coloca (Snap o maximizar). [arrangedOnEntry]: ya venía ajustado al encogerse y no
 * se le pudo quitar; eso no lo ha hecho el usuario con el mini, así que no cuenta.
 */
internal fun leavesMini(maximized: Boolean, arranged: Boolean, floating: Boolean, arrangedOnEntry: Boolean): Boolean =
    maximized || !floating || arranged && !arrangedOnEntry

/** Dónde vuelve la ventana grande: donde estaba, corrida lo que se haya movido el mini. Sin moverlo, exactamente igual. */
internal fun miniExpandBounds(before: Rectangle, miniStart: Point, miniNow: Point, work: DockRect): Rectangle {
    if (miniNow == miniStart) return Rectangle(before)
    return Rectangle(before.x + miniNow.x - miniStart.x, before.y + miniNow.y - miniStart.y, before.width, before.height).fitIn(work)
}

/** Qué parte de los límites actuales es elección del usuario y se guarda como tamaño normal. */
internal data class NormalSave(val position: Boolean, val size: Boolean)

/** [fromSnap]: donde la dejó la vuelta del mini con el tamaño del ajuste. Moverla guarda el sitio; cambiarle el tamaño, todo. */
internal fun normalSave(bounds: Rectangle, fromSnap: Rectangle?): NormalSave {
    val resized = fromSnap == null || bounds.size != fromSnap.size
    return NormalSave(position = resized || bounds.location != fromSnap?.location, size = resized)
}

/** Alto del fondo visible por encima de los paneles: margen, cabecera y aire. Todo él mueve la ventana. */
internal fun headerDragHeight(inset: Dp, gap: Dp): Dp = inset + HeaderHeight + gap
