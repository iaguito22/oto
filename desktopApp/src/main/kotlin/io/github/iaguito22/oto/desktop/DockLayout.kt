package io.github.iaguito22.oto.desktop

import kotlin.math.abs
import kotlin.math.max

/** Coordenadas lógicas de escritorio; las mismas unidades que las ventanas AWT. */
internal data class DockRect(val x: Int, val y: Int, val width: Int, val height: Int)
internal enum class DockEdge { Left, Right, Top, Bottom }
internal enum class DockId(val rank: Int, val defaultWidth: Int, val minWidth: Int, val minHeight: Int) {
    Library(3, 960, 640, 480), Player(2, 320, 260, 370), Lyrics(1, 480, 220, 250), Queue(1, 420, 240, 250)
}
internal data class DockGroup(
    val members: MutableList<DockId>, var leader: DockId,
    var maximized: Boolean = false, var area: DockRect? = null,
    val restored: MutableMap<DockId, DockRect> = mutableMapOf(),
    val beforeAttach: MutableMap<DockId, Map<DockId, Int>> = mutableMapOf()
)
/** Dónde vuelve a abrirse una ventana. [free]: aún no se ha abierto nunca y busca un hueco; al cerrarla ya se recuerda su sitio. */
internal data class DockHome(val rect: DockRect, val siblings: List<DockId>, val index: Int, val free: Boolean = false)
internal data class DockCandidate(val moving: DockId, val target: DockId, val before: Boolean)

/**
 * La pantalla que contiene el punto o, si cae fuera de todas, la más cercana. Con escalas distintas
 * (2K al 125 % junto a 1080p al 100 %) AWT deja huecos entre pantallas; antes se caía a la primera
 * y el conjunto saltaba de monitor.
 */
internal fun nearestArea(areas: List<DockRect>, x: Int, y: Int): DockRect {
    require(areas.isNotEmpty())
    fun distance(r: DockRect): Long {
        val dx = (if (x < r.x) r.x - x else if (x >= r.x + r.width) x - (r.x + r.width - 1) else 0).toLong()
        val dy = (if (y < r.y) r.y - y else if (y >= r.y + r.height) y - (r.y + r.height - 1) else 0).toLong()
        return dx * dx + dy * dy
    }
    return areas.minBy(::distance)
}

/** No conoce Compose ni AWT: cada operación deja una distribución completa y consistente. */
internal class DockLayout {
    val bounds = mutableMapOf<DockId, DockRect>()
    val groups = mutableListOf<DockGroup>()
    val homes = mutableMapOf<DockId, DockHome>()
    /** El sitio que tenía el reproductor unido a las demás antes de pasar a Horizontal o Vertical ([switchPlayerForm]). */
    var playerHome: DockHome? = null
    /** Orden relativo recordado de todas las ventanas, también las cerradas, para reabrirlas en su sitio. */
    val memory = mutableListOf<DockId>()
    internal fun rememberOrder(members: List<DockId>) {
        val slots = memory.indices.filter { memory[it] in members }
        slots.zip(members.filter { it in memory }).forEach { (slot, id) -> memory[slot] = id }
        members.forEachIndexed { i, id ->
            if (id in memory) return@forEachIndexed
            if (i > 0) memory.add(memory.indexOf(members[i - 1]) + 1, id)
            else memory.add(members.getOrNull(1)?.let { memory.indexOf(it) }?.takeIf { it >= 0 } ?: 0, id)
        }
    }
    val minimums = mutableMapOf<DockId, Pair<Int, Int>>()
    val defaults = mutableMapOf<DockId, Int>()
    private fun minWidth(id: DockId) = minimums[id]?.first ?: id.minWidth
    private fun minHeight(id: DockId) = minimums[id]?.second ?: id.minHeight
    fun setMinimum(id: DockId, width: Int, height: Int, defaultWidth: Int) {
        minimums[id] = width to height; defaults[id] = defaultWidth
        if (id in bounds) {
            val g = group(id)
            if (g.maximized) fit(g) else {
                val r = bounds.getValue(id)
                resize(id, max(width,r.width), max(height,r.height))
            }
        }
    }
    var changed: () -> Unit = {}
    fun group(id: DockId) = groups.first { id in it.members }
    fun create(id: DockId, rect: DockRect) {
        bounds[id] = rect
        groups += DockGroup(mutableListOf(id), id)
        changed()
    }
    private fun elect(g: DockGroup) {
        if (g.members.isNotEmpty()) g.leader = g.members.maxBy { it.rank }
    }
    /** Recoloca el grupo sin mover su ventana principal. */
    private fun flowFromLeader(g: DockGroup) {
        val chief = bounds.getValue(g.leader)
        flow(g, chief.x - g.members.take(g.members.indexOf(g.leader)).sumOf { bounds.getValue(it).width }, chief.y, chief.height)
    }

    private fun flow(g: DockGroup, x: Int, y: Int, height: Int) {
        var next = x
        g.members.forEach { id ->
            val r = bounds.getValue(id)
            bounds[id] = DockRect(next, y, r.width, height)
            next += r.width
        }
    }
    fun move(id: DockId, dx: Int, dy: Int) {
        val g = group(id)
        g.members.forEach { bounds[it] = bounds.getValue(it).let { r -> r.copy(x = r.x + dx, y = r.y + dy) } }
        changed()
    }
    fun resize(id: DockId, width: Int, height: Int, top: Int? = null) {
        val g = group(id)
        if (g.maximized) return
        squeezed.remove(id)
        val first = bounds.getValue(g.members.first())
        bounds[id] = bounds.getValue(id).copy(width = max(minWidth(id), width))
        val newHeight = max(height, g.members.maxOf { minHeight(it) })
        val y = if(top == null) first.y else top + height - newHeight
        flow(g, first.x, y, newHeight)
        changed()
    }
    /** Deja de estar maximizado sin moverse: lo que se ve pasa a ser el tamaño normal. */
    fun releaseMaximized(id: DockId) {
        val g = group(id)
        if (g.maximized) { g.maximized = false; g.area = null; g.restored.clear(); g.beforeAttach.clear(); changed() }
    }
    /**
     * Arrastra un borde exterior del conjunto de [id] hasta [to] (coordenadas de pantalla): izquierdo, derecho,
     * superior o inferior. Maximizado, deja de estarlo conservando lo que se ve, en vez de bloquear el borde.
     */
    fun resizeEdge(id: DockId, edge: DockEdge, to: Int) {
        val g = group(id)
        releaseMaximized(id)
        g.members.forEach { squeezed.remove(it) }
        val first = bounds.getValue(g.members.first())
        val last = bounds.getValue(g.members.last())
        val minHeight = g.members.maxOf { minHeight(it) }
        /** Crece la ventana del borde; al encoger, cuando una llega a su mínimo sigue la siguiente hacia dentro. */
        fun spread(order: List<DockId>, total: Int) {
            var change = total - g.members.sumOf { bounds.getValue(it).width }
            if (change > 0) { val id = order.first(); bounds[id] = bounds.getValue(id).let { it.copy(width = it.width + change) }; return }
            for (id in order) {
                if (change == 0) break
                val r = bounds.getValue(id)
                val cut = (-change).coerceAtMost(r.width - minWidth(id))
                bounds[id] = r.copy(width = r.width - cut); change += cut
            }
        }
        when (edge) {
            DockEdge.Left -> {
                val right = last.x + last.width
                spread(g.members, right - to)
                flow(g, right - g.members.sumOf { bounds.getValue(it).width }, first.y, first.height)
            }
            DockEdge.Right -> {
                spread(g.members.reversed(), to - first.x)
                flow(g, first.x, first.y, first.height)
            }
            DockEdge.Top -> {
                val height = (first.y + first.height - to).coerceAtLeast(minHeight)
                flow(g, first.x, first.y + first.height - height, height)
            }
            DockEdge.Bottom -> flow(g, first.x, first.y, (to - first.y).coerceAtLeast(minHeight))
        }
        changed()
    }
    /** Mueve una unión sin desplazar el conjunto ni cambiar su anchura total. */
    fun resizeDivider(leftId: DockId, delta: Int) {
        val g = group(leftId)
        val index = g.members.indexOf(leftId)
        val rightId = g.members.getOrNull(index + 1) ?: return
        val left = bounds.getValue(leftId)
        val right = bounds.getValue(rightId)
        val movement = delta.coerceIn(minWidth(leftId) - left.width, right.width - minWidth(rightId))
        if (movement == 0) return
        squeezed.remove(leftId); squeezed.remove(rightId)
        g.beforeAttach.clear()
        val first = bounds.getValue(g.members.first())
        bounds[leftId] = left.copy(width = left.width + movement)
        bounds[rightId] = right.copy(width = right.width - movement)
        flow(g, first.x, first.y, first.height)
        changed()
    }
    /** Los dependientes son las piezas exteriores hasta el siguiente módulo de igual o mayor rango. */
    fun detach(id: DockId) {
        val g = group(id)
        if (g.leader == id) return
        val at = g.members.indexOf(id)
        val step = if (at < g.members.indexOf(g.leader)) -1 else 1
        val carried = mutableListOf(id)
        var i = at + step
        while (i in g.members.indices && g.members[i].rank < id.rank) {
            carried += g.members[i]; i += step
        }
        carried.sortBy { g.members.indexOf(it) }
        val old = carried.associateWith { g.restored[it] ?: bounds.getValue(it) }
        val start = bounds.getValue(carried.first())
        g.members.removeAll(carried.toSet())
        val detached = DockGroup(carried, id)
        groups += detached
        carried.forEach { bounds[it] = old.getValue(it) }
        flow(detached, start.x, start.y, old.getValue(id).height.coerceAtLeast(carried.maxOf { minHeight(it) }))
        if (g.maximized) fit(g) else {
            flowFromLeader(g)
        }
        changed()
    }
    /** [tight]: si no cabe, encoge también las demás hasta su mínimo (al soltar en una pantalla estrecha). */
    private fun fit(g: DockGroup, tight: Boolean = false): Boolean {
        val area = g.area ?: return true
        if (area.height < g.members.maxOf { minHeight(it) }) return false
        val flexible = if (DockId.Library in g.members) DockId.Library else if (DockId.Lyrics in g.members) DockId.Lyrics else if (DockId.Queue in g.members) DockId.Queue else DockId.Player
        val widths = g.members.associateWith { bounds.getValue(it).width }.toMutableMap()
        var excess = widths.values.sum() - area.width
        g.members.filter { it != flexible }.forEach { id ->
            val reduction = excess.coerceAtLeast(0).coerceAtMost((widths.getValue(id) - (defaults[id] ?: id.defaultWidth)).coerceAtLeast(0))
            widths[id] = widths.getValue(id) - reduction; excess -= reduction
        }
        if (tight) {
            // Lo que aún sobre, tras dejar a la flexible en su mínimo, sale de las demás hasta su mínimo.
            var still = excess - (widths.getValue(flexible) - minWidth(flexible)).coerceAtLeast(0)
            g.members.filter { it != flexible }.forEach { id ->
                val reduction = still.coerceAtLeast(0).coerceAtMost((widths.getValue(id) - minWidth(id)).coerceAtLeast(0))
                widths[id] = widths.getValue(id) - reduction; still -= reduction; excess -= reduction
            }
        }
        val others = widths.filterKeys { it != flexible }.values.sum()
        val floor = if(flexible == DockId.Library) minWidth(flexible)
            else minOf(widths.getValue(flexible), defaults[flexible] ?: flexible.defaultWidth).coerceAtLeast(minWidth(flexible))
        if (area.width - others < floor) return false
        widths[flexible] = area.width - others
        widths.forEach { (id, w) -> bounds[id] = bounds.getValue(id).copy(width = w) }
        flow(g, area.x, area.y, area.height)
        return true
    }
    fun dock(moving: DockId, target: DockId, before: Boolean, available: DockRect? = null): Boolean {
        val a = group(moving); val b = group(target)
        if (a === b) return false
        val oldBounds = bounds.toMap()
        val oldMembers = b.members.toList()
        val oldLeader = b.leader
        val first = bounds.getValue(b.members.first())
        // El conjunto ya visible conserva su altura; la pieza entrante se adapta a él.
        val height = bounds.getValue(b.leader).height
        val index = b.members.indexOf(target) + if (before) 0 else 1
        b.members.addAll(index, a.members)
        if (a.leader.rank > b.leader.rank) b.leader = a.leader
        val success = if (available != null && available.height < b.members.maxOf { minHeight(it) }) false
        else if (b.maximized) fit(b) else if (available != null && b.members.sumOf { bounds.getValue(it).width } > available.width) {
            b.area = available
            val fits = fit(b)
            b.area = null
            if(fits) flow(b,first.x,first.y,max(height,b.members.maxOf { minHeight(it) }).coerceAtMost(available.height))
            fits
        } else {
            flow(b, first.x - if (before && index == 0) a.members.sumOf { bounds.getValue(it).width } else 0,
                first.y, max(height, b.members.maxOf { minHeight(it) }).let { if(available == null) it else it.coerceAtMost(available.height) }); true
        }
        if (!success) {
            b.members.clear(); b.members.addAll(oldMembers); b.leader = oldLeader
            bounds.clear(); bounds.putAll(oldBounds)
            return false
        }
        if (b.maximized) a.members.forEach {
            b.restored[it] = a.restored[it] ?: oldBounds.getValue(it)
            b.beforeAttach[it] = oldMembers.associateWith { member -> oldBounds.getValue(member).width }
        }
        groups.remove(a)
        rememberOrder(b.members)
        changed(); return true
    }
    /** Margen generoso para acoplar sin tener que afinar al píxel; gana el borde más cercano en total. */
    fun candidate(moving: DockId, proximity: Int = 24): DockCandidate? {
        val a = group(moving)
        val left = bounds.getValue(a.members.first()); val right = bounds.getValue(a.members.last())
        fun gap(c: DockCandidate): Int { val r = bounds.getValue(c.target); return abs(if (c.before) right.x + right.width - r.x else left.x - r.x - r.width) }
        return groups.filter { it !== a }.flatMap { g ->
            val first = g.members.first(); val last = g.members.last()
            listOf(DockCandidate(moving, first, true), DockCandidate(moving, last, false))
        }.filter { c ->
            abs(left.y - bounds.getValue(c.target).y) <= 48 && gap(c) <= proximity
        }.minByOrNull { c -> abs(left.y - bounds.getValue(c.target).y) + gap(c) }
    }
    fun maximize(id: DockId, area: DockRect, tight: Boolean = false): Boolean {
        val g = group(id)
        if (g.maximized) {
            g.members.forEach { g.restored[it]?.let { r -> bounds[it] = r } }
            val first = bounds.getValue(g.members.first())
            flow(g, first.x, first.y, bounds.getValue(g.leader).height.coerceAtLeast(g.members.maxOf { minHeight(it) }))
            g.maximized = false; g.area = null; g.restored.clear(); g.beforeAttach.clear()
            if (g.members.sumOf { bounds.getValue(it).width } > area.width) {
                // Los módulos abiertos durante la maximización no estaban en el ancho
                // normal original. Ajustarlo evita restaurar el reproductor fuera del monitor.
                val normal = bounds.getValue(g.members.first())
                g.area = area.copy(y = normal.y.coerceIn(area.y, max(area.y, area.y + area.height - normal.height)),
                    height = minOf(normal.height, area.height))
                fit(g)
                g.area = null
            }
            constrain(id, area)
        } else {
            g.restored.putAll(g.members.associateWith { bounds.getValue(it) })
            g.area = area
            if (!fit(g, tight)) { g.area = null; g.restored.clear(); return false }
            g.maximized = true
        }
        changed(); return true
    }
    /**
     * Ajusta el conjunto a [area] (media pantalla, un cuarto o la pantalla entera), como Snap.
     * Recuerda el tamaño normal de antes del primer ajuste: pasar de una mitad a otra o a
     * maximizado y luego restaurar vuelve a él, no a la mitad.
     */
    fun snap(id: DockId, area: DockRect): Boolean {
        val g = group(id)
        // Como al soltar: antes de rechazarlo, las ventanas encogen hasta su mínimo.
        if (!g.maximized) return maximize(id, area, tight = true)
        val previous = g.area
        val before = bounds.toMap()
        g.area = area
        if (fit(g, tight = true)) { changed(); return true }
        g.area = previous
        bounds.putAll(before)
        return false
    }
    fun close(id: DockId) {
        val g = group(id)
        val previousWidths = g.beforeAttach.remove(id)
        rememberOrder(g.members)
        homes[id] = DockHome(g.restored[id] ?: bounds.getValue(id), g.members.toList(), g.members.indexOf(id))
        g.members.remove(id); bounds.remove(id); g.restored.remove(id)
        if (g.members.isEmpty()) groups.remove(g) else {
            elect(g)
            if (g.maximized) {
                if(previousWidths != null && previousWidths.keys == g.members.toSet()) previousWidths.forEach { (member,width) ->
                    bounds[member] = bounds.getValue(member).copy(width=width)
                }
                fit(g)
            } else {
                flowFromLeader(g)
            }
        }
        changed()
    }
    /**
     * Un hueco de [area] que no tape las demás ventanas, ni donde irán las que aún no se han abierto. Prueba a hacerla
     * más baja antes que a taparlas; si no cabe en ninguna parte, tapa la Biblioteca antes que la Letra o el Reproductor.
     */
    private fun freeSpot(id: DockId, wanted: DockRect, area: DockRect): DockRect {
        val gap = 12
        val taken = bounds.filterKeys { it != id }.map { (other, r) -> r to weight(other) * 2 }.toMutableList()
        homes.forEach { (other, h) -> if (other != id && other !in bounds) taken += h.rect to weight(other) }
        // Al abrir la Biblioteca o la Letra, el conjunto se corre a los lados: mejor fuera de su franja, y nunca a la
        // derecha de la Biblioteca, que es donde acaba el reproductor.
        bounds[DockId.Player]?.let { player ->
            if (listOf(DockId.Library, DockId.Lyrics).any { it != id && it !in bounds && it in homes }) taken += player.copy(x = area.x, width = area.width) to 1
            homes[DockId.Library]?.takeIf { DockId.Library !in bounds }?.let { taken += player.copy(x = it.rect.x + it.rect.width) to weight(DockId.Player) }
        }
        val width = wanted.width.coerceAtMost(area.width)
        fun overlap(r: DockRect) = taken.sumOf { (o, w) ->
            val across = minOf(r.x + r.width, o.x + o.width) - max(r.x, o.x)
            val down = minOf(r.y + r.height, o.y + o.height) - max(r.y, o.y)
            if (across <= 0 || down <= 0) 0L else across.toLong() * down * w
        }
        fun spots(height: Int): List<DockRect> {
            val xs = taken.flatMap { (o, _) -> listOf(o.x - width - gap, o.x, o.x + o.width - width, o.x + o.width + gap) } + (area.x + gap) + (area.x + area.width - width - gap)
            val ys = taken.flatMap { (o, _) -> listOf(o.y - height - gap, o.y, o.y + o.height + gap) } + (area.y + gap) + (area.y + area.height - height - gap)
            return xs.distinct().filter { it >= area.x && it + width <= area.x + area.width }
                .flatMap { x -> ys.distinct().filter { it >= area.y && it + height <= area.y + area.height }.map { DockRect(x, it, width, height) } }
        }
        // Entre los que sirven igual, el más a la derecha y centrado: lejos de la Letra.
        val order = compareBy<DockRect> { overlap(it) }.thenByDescending { it.x }.thenBy { abs(it.y + it.height / 2 - area.y - area.height / 2) }
        val full = wanted.height.coerceAtMost(area.height)
        val heights = generateSequence(full) { it - 40 }.takeWhile { it >= max(minHeight(id), 300) }.toList().ifEmpty { listOf(full) }
        for (height in heights) spots(height).minWithOrNull(order)?.takeIf { overlap(it) == 0L }?.let { return it }
        return spots(full).minWithOrNull(order) ?: wanted
    }
    private fun weight(id: DockId) = if (id == DockId.Library) 1 else 10

    fun open(id: DockId, origin: DockId?, area: DockRect): Boolean {
        if (id in bounds) return true
        val home = homes[id]
        val rect = home?.let { if (it.free) freeSpot(id, it.rect, area) else it.rect } ?: DockRect(area.x + 40, area.y + 40, id.defaultWidth, if(id == DockId.Library) 740 else 580)
        create(id, rect.copy(width = rect.width.coerceIn(minWidth(id), max(area.width,minWidth(id))),
            height = rect.height.coerceIn(minHeight(id), max(area.height,minHeight(id)))))
        val siblings = home?.siblings
        var before = false
        val joined = siblings?.let { s -> groups.firstOrNull { gr -> gr.members.any { it != id && it in s } } }
        val target = if (siblings != null && joined != null) {
            // Orden recordado: detrás de la ventana que le precedía, o delante de la que le seguía.
            val mine = memory.indexOf(id)
            val others = joined.members.filter { it != id && it in bounds }
            val order = { m: DockId -> memory.indexOf(m) }
            val prev = if (mine < 0) null else others.filter { order(it) in 0 until mine }.maxByOrNull(order)
            val next = if (mine < 0) null else others.filter { order(it) > mine }.minByOrNull(order)
            if (prev != null) prev.also { before = false }
            else if (next != null) next.also { before = true }
            else others.minByOrNull { kotlin.math.abs(siblings.indexOf(it) - home.index) }?.also { before = home.index < siblings.indexOf(it) }
        } else if (siblings != null) null else origin?.takeIf { it in bounds }?.let {
            val g = group(it)
            val chief = g.members.indexOf(g.leader)
            val left = g.members.take(chief).sumOf { member -> bounds.getValue(member).width }
            val right = g.members.drop(chief+1).sumOf { member -> bounds.getValue(member).width }
            before = left < right
            if(before) g.members.first() else g.members.last()
        }
        val fits = target == null || dock(id, target, before, area)
        constrain(id, area)
        return fits
    }
    /** Intercambia únicamente las dos ventanas señaladas, conservando el resto del conjunto. */
    fun reorder(id: DockId, target: DockId) {
        val g = group(id)
        if (id == g.leader || id == target || target !in g.members) return
        val from = g.members.indexOf(id); val to = g.members.indexOf(target)
        val left = bounds.getValue(g.members.first()).x
        g.members[from] = target; g.members[to] = id
        rememberOrder(g.members)
        if (g.maximized) fit(g) else {
            val chief = bounds.getValue(g.leader)
            flow(g, left, chief.y, chief.height)
        }
        changed()
    }
    fun recover(areas: List<DockRect>) {
        require(areas.isNotEmpty())
        val pending = groups.toMutableList()
        while(pending.isNotEmpty()) {
            val g = pending.removeAt(0)
            val leader = bounds.getValue(g.leader)
            // Por el centro de la barra superior: es lo que el usuario ve y agarra.
            settle(g, nearestArea(areas, leader.x + leader.width / 2, leader.y + 20), pending)
        }
        changed()
    }
    /**
     * Mete el conjunto entero en [area] (la pantalla donde se soltó). Si es más ancho, encoge
     * Tu música/letra/cola hasta su tamaño por defecto y, si aun así no cabe, separa las piezas
     * de los extremos, que se quedan también dentro. Antes sobresalía hacia la pantalla vecina y,
     * con escalas distintas, cada ventana quedaba a un tamaño y altura diferentes.
     */
    fun settleInto(id: DockId, area: DockRect) {
        val pending = mutableListOf(group(id))
        while (pending.isNotEmpty()) settle(pending.removeAt(0), area, pending)
        changed()
    }
    /** Anchos de antes de encoger un conjunto para que cupiese en una pantalla estrecha. */
    val squeezed = mutableMapOf<DockId, Int>()
    private fun settle(g: DockGroup, area: DockRect, pending: MutableList<DockGroup>) {
        if (!g.maximized && g.members.any { it in squeezed }) {
            // De vuelta en una pantalla con sitio: cada ventana recupera su ancho.
            val natural = g.members.associateWith { squeezed[it] ?: bounds.getValue(it).width }
            if (natural.values.sum() <= area.width) {
                val start = bounds.getValue(g.members.first())
                natural.forEach { (id, w) -> bounds[id] = bounds.getValue(id).copy(width = w); squeezed.remove(id) }
                flow(g, start.x, start.y, start.height)
            }
        }
        val before = g.members.associateWith { bounds.getValue(it).width }
        settleFit(g, area, pending)
        if (!g.maximized) before.forEach { (id, w) ->
            if (id in bounds && bounds.getValue(id).width < w && id !in squeezed) squeezed[id] = w
        }
    }
    private fun settleFit(g: DockGroup, area: DockRect, pending: MutableList<DockGroup>) {
        val first = bounds.getValue(g.members.first())
        if(g.maximized || g.members.sumOf { bounds.getValue(it).width } > area.width) {
            g.area = if (g.maximized) area else area.copy(y = first.y.coerceIn(area.y, max(area.y, area.y + area.height - first.height)),
                height = first.height.coerceAtMost(area.height))
            while(!fit(g, tight = true) && g.members.size > 1) {
                val leaf = listOf(g.members.first(),g.members.last()).filter { it != g.leader }.minBy { it.rank }
                detach(leaf)
                pending += group(leaf)
            }
            if(!g.maximized) { g.area = null; val now = bounds.getValue(g.members.first()); flow(g,now.x,now.y,now.height.coerceAtMost(area.height).coerceAtLeast(g.members.maxOf { minHeight(it) })) }
        } else {
            flow(g,first.x,first.y,first.height.coerceAtMost(area.height).coerceAtLeast(g.members.maxOf { minHeight(it) }))
        }
        if(!g.maximized) constrain(g.leader,area)
    }
    fun organize(area: DockRect) {
        val ids = bounds.keys.sortedByDescending { it.rank }
        groups.clear()
        ids.forEachIndexed { index,id ->
            bounds[id] = bounds.getValue(id).copy(x=area.x+24+index*24,y=area.y+24+index*24)
            groups += DockGroup(mutableListOf(id),id)
        }
        val root = ids.firstOrNull() ?: return
        ids.drop(1).forEach { id ->
            val g=group(root);val chief=g.members.indexOf(g.leader)
            val left=g.members.take(chief).sumOf { bounds.getValue(it).width }
            val right=g.members.drop(chief+1).sumOf { bounds.getValue(it).width }
            val before=left<right
            dock(id,if(before)g.members.first() else g.members.last(),before,area)
        }
        constrain(root,area); changed()
    }
    fun constrain(id: DockId, area: DockRect) {
        val g = group(id)
        if (g.maximized) return
        val first = bounds.getValue(g.members.first())
        val width = g.members.sumOf { bounds.getValue(it).width }
        val x = first.x.coerceIn(area.x - (width - area.width).coerceAtLeast(0), max(area.x, area.x + area.width - width))
        val y = first.y.coerceIn(area.y, max(area.y, area.y + area.height - first.height))
        move(id, x - first.x, y - first.y)
    }
}
