package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.desktop.ui.PlayerForm
import kotlin.math.abs
import kotlin.math.roundToInt

internal val PlayerForm.minimumSize: Pair<Int, Int>
    get() = when (this) {
        PlayerForm.Full -> 260 to 370
        PlayerForm.Horizontal -> 280 to 108
        PlayerForm.Vertical -> 96 to 240
    }

/** Tamaño al aparecer: el usuario puede redimensionarlo después. */
internal fun PlayerForm.openingSize(savedWidth: Int = width, savedHeight: Int = height): Pair<Int, Int> = when (this) {
    PlayerForm.Full -> savedWidth.coerceIn(260, 900).let { it to (it * 16f / 9f).roundToInt() }
    PlayerForm.Horizontal -> savedWidth.coerceIn(280, 2400) to 108
    PlayerForm.Vertical -> 96 to savedHeight.coerceIn(240, 1600)
}

/** También normaliza distribuciones guardadas, sin obligar a mantener el tamaño mientras se usan. */
internal fun DockLayout.preparePlayerOpening(form: PlayerForm) {
    minimums[DockId.Player] = form.minimumSize
    defaults[DockId.Player] = form.width
    val original = bounds[DockId.Player] ?: return
    val initialGroup = group(DockId.Player)
    // La altura es compartida al acoplar: el horizontal necesita abrirse independiente.
    // Una maximización guardada tampoco puede respetar los tamaños iniciales compactos.
    if ((form == PlayerForm.Horizontal && initialGroup.members.size > 1) || initialGroup.maximized) {
        val normal = initialGroup.restored[DockId.Player] ?: original
        close(DockId.Player)
        create(DockId.Player, normal)
    }
    val current = bounds.getValue(DockId.Player)
    val joined = group(DockId.Player).members.size > 1
    val size = if (form == PlayerForm.Full && joined) {
        (current.height * 9f / 16f).roundToInt().coerceAtLeast(form.minimumSize.first) to current.height
    } else form.openingSize(current.width, current.height)
    resize(DockId.Player, size.first, size.second)
}

/**
 * Cambia la vista del reproductor. Unido a otras ventanas, al cambiar se suelta y se recuerda su sitio; al volver a la
 * Carátula regresa a él. Si el hueco ya no existe, queda suelto donde no tape a otra. [size]: el que tenía suelto con esa
 * vista. [areaAt]: la pantalla de una ventana. Devuelve true si ha vuelto a quedar unido, con su ancho de antes.
 */
internal fun DockLayout.switchPlayerForm(from: PlayerForm, to: PlayerForm, size: Pair<Int, Int>, areaAt: (DockRect) -> DockRect): Boolean {
    if (group(DockId.Player).members.size > 1) {
        val old = bounds.getValue(DockId.Player)
        close(DockId.Player)
        playerHome = homes.getValue(DockId.Player)
        create(DockId.Player, old.copy(x = old.x + 32, y = old.y + 32))
    } else if (from == PlayerForm.Full) playerHome = null
    val minimum = to.minimumSize
    setMinimum(DockId.Player, minimum.first, minimum.second, to.width)
    val home = playerHome.takeIf { to == PlayerForm.Full }
    if (home != null) {
        playerHome = null
        if (rejoinPlayer(home, areaAt)) return true
    }
    resize(DockId.Player, size.first, size.second)
    if (home != null) {
        val spot = freePlayerSpot(home.rect, bounds.getValue(DockId.Player).width, areaAt(home.rect))
        resize(DockId.Player, spot.width, spot.height)
        bounds.getValue(DockId.Player).let { move(DockId.Player, spot.x - it.x, spot.y - it.y) }
    }
    constrain(DockId.Player, areaAt(bounds.getValue(DockId.Player)))
    return false
}

/** Junto a la vecina más cercana que siga abierta, sin mover la ventana principal del conjunto. No cambia nada si no cabe o taparía otra. */
private fun DockLayout.rejoinPlayer(home: DockHome, areaAt: (DockRect) -> DockRect): Boolean {
    val near = home.siblings.withIndex().filter { it.index != home.index && it.value in bounds }
        .minByOrNull { abs(it.index - home.index) * 2 + if (it.index > home.index) 1 else 0 } ?: return false
    val host = group(near.value)
    val members = host.members.toList()
    val leader = host.leader
    val before = bounds.toMap()
    val chief = before.getValue(leader)
    val area = areaAt(chief)
    // Si lo que estaba unido era la vista Vertical, su ancho no sirve para la Carátula.
    val width = home.rect.width.takeIf { it >= PlayerForm.Full.minimumSize.first } ?: (chief.height * 9f / 16f).roundToInt()
    bounds[DockId.Player] = before.getValue(DockId.Player).copy(width = width.coerceAtLeast(PlayerForm.Full.minimumSize.first))
    // En un conjunto maximizado, el sitio lo cede la que se había estirado al irse el reproductor, no él.
    if (host.maximized) members.filter { it != DockId.Queue }.maxByOrNull { before.getValue(it).width }?.let { wide ->
        val r = before.getValue(wide)
        bounds[wide] = r.copy(width = (r.width - bounds.getValue(DockId.Player).width).coerceAtLeast(wide.minWidth))
    }
    if (!dock(DockId.Player, near.value, before = near.index > home.index, available = area)) {
        bounds.putAll(before)
        return false
    }
    if (host.maximized) return true
    move(DockId.Player, chief.x - bounds.getValue(leader).x, 0)
    constrain(DockId.Player, area)
    val player = bounds.getValue(DockId.Player)
    if (bounds.none { (id, r) -> id !in host.members && overlap(player, r) > 0 }) return true
    host.members.clear(); host.members += members; host.leader = leader
    groups += DockGroup(mutableListOf(DockId.Player), DockId.Player)
    bounds.putAll(before)
    changed()
    return false
}

private fun overlap(a: DockRect, b: DockRect): Long {
    val across = minOf(a.x + a.width, b.x + b.width) - maxOf(a.x, b.x)
    val down = minOf(a.y + a.height, b.y + b.height) - maxOf(a.y, b.y)
    // Menos de unos píxeles es el borde de dos ventanas que se tocan.
    return if (across <= 8 || down <= 8) 0 else across.toLong() * down
}

/** El hueco libre de [area] más cercano a [wanted]. Prueba a hacer la Carátula más pequeña antes que a tapar otra ventana. */
private fun DockLayout.freePlayerSpot(wanted: DockRect, width: Int, area: DockRect): DockRect {
    val gap = 12
    val others = bounds.filterKeys { it != DockId.Player }.values
    fun covered(r: DockRect) = others.sumOf { overlap(r, it) }
    fun spots(w: Int): List<DockRect> {
        val h = (w * 16f / 9f).roundToInt()
        val xs = others.flatMap { listOf(it.x - w - gap, it.x + it.width + gap) } + wanted.x + area.x + (area.x + area.width - w)
        val ys = others.flatMap { listOf(it.y, it.y - h - gap, it.y + it.height + gap) } + wanted.y + area.y + (area.y + area.height - h)
        return xs.distinct().filter { it >= area.x && it + w <= area.x + area.width }
            .flatMap { x -> ys.distinct().filter { it >= area.y && it + h <= area.y + area.height }.map { DockRect(x, it, w, h) } }
    }
    val order = compareBy<DockRect> { covered(it) }.thenBy { abs(it.x - wanted.x) + abs(it.y - wanted.y) }
    val narrowest = PlayerForm.Full.minimumSize.first
    val tries = generateSequence(width) { it - 20 }.takeWhile { it > narrowest }.toList() + narrowest
    for (w in tries) spots(w).minWithOrNull(order)?.takeIf { covered(it) == 0L }?.let { return it }
    return spots(narrowest).minWithOrNull(order) ?: bounds.getValue(DockId.Player)
}
