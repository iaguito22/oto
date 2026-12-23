package io.github.iaguito22.oto.ui

import io.github.iaguito22.oto.LoadProblem
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.ui.menu.Filter
import io.github.iaguito22.oto.ui.menu.MenuState
import io.github.iaguito22.oto.ui.menu.OwnIndex
import io.github.iaguito22.oto.ui.menu.OwnMatches
import io.github.iaguito22.oto.ui.menu.Recent
import io.github.iaguito22.oto.ui.menu.mergeOwn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Lo que pinta el buscador, ya hecho: lo tuyo ([own]) y lo de YouTube ([results]) sin repetir. */
@Immutable
internal data class SearchView(
    val query: String,
    val filter: Filter,
    val own: OwnMatches,
    val results: List<YTItem>,
    /** De qué búsqueda son [results]: hasta que llegan los nuevos se ven los de antes. */
    val resultsFor: String,
    /** La lista tuya donde está la canción de la tarjeta grande. */
    val topWhere: String?,
    val searching: Boolean,
    val error: LoadProblem?,
) {
    val nothing: Boolean get() = results.isEmpty() && own.isEmpty

    /** Cuántos huecos con forma de fila van debajo: lo que falta por llegar de esta búsqueda. */
    val holes: Int get() = if (searching && (results.isEmpty() || resultsFor == query)) (SEARCH_HOLES - results.size).coerceAtLeast(0) else 0
}

private const val SEARCH_HOLES = 7

/** Si se está señalando o pulsando un resultado: entonces nada cambia debajo. */
@Stable
internal class SearchTouch {
    var pressed by mutableStateOf(false)
    /** Se ha movido el ratón (o tocado) sobre los resultados desde la última letra. */
    var aimed = false
}

internal fun Modifier.searchTouch(touch: SearchTouch): Modifier = pointerInput(touch) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            touch.pressed = e.changes.any { it.pressed }
            // Al recolocarse la lista llegan movimientos con el ratón quieto: esos no cuentan.
            if (touch.pressed || e.changes.any { it.positionChanged() }) touch.aimed = true
        }
    }
}

/**
 * Prepara la búsqueda fuera del hilo de la interfaz: mirar miles de canciones tuyas en cada letra frenaba la escritura.
 * null: aún no hay nada preparado (el primer instante). [ownRows]: cuántas filas tuyas caben sin tapar el primer resultado.
 */
@Composable
internal fun rememberSearchView(
    state: MenuState,
    liked: LocalPlaylist?,
    lists: List<LocalPlaylist>,
    recents: List<Recent>?,
    list: LazyListState,
    touch: SearchTouch,
    ownRows: Int,
): SearchView? {
    var view by remember { mutableStateOf<SearchView?>(null) }
    val index = remember(liked, lists) { lazy { OwnIndex(liked, lists) } }
    val own = remember { OwnCache() }
    val q = state.query.trim()
    LaunchedEffect(q, state.filter, state.results, state.resultsFor, state.searching, state.searchError, index, recents) {
        val before = view
        if (before?.query != q) { touch.aimed = false; own.held = null }
        // Lo tuyo ya estaba a la vista y se va a pulsar: no se quita aunque la tarjeta grande lo repita.
        else if (touch.aimed && before.resultsFor != q) own.held = q
        val hold = own.held == q
        val next = withContext(Dispatchers.Default) {
            val mine = own.of(index, q, state.filter, recents.orEmpty(), ownRows)
            val merged = mergeOwn(mine, state.results, topCard = state.filter == Filter.All, hold = hold)
            SearchView(q, state.filter, merged.own, merged.results, state.resultsFor, merged.topWhere, state.searching, state.searchError)
        }
        if (touch.pressed) withTimeoutOrNull(PRESS_LIMIT_MS) { snapshotFlow { touch.pressed }.first { !it } }
        // Otra búsqueda empieza arriba; más resultados de la misma no mueven la lista.
        if (before != null && (before.query != q || before.resultsFor != next.resultsFor || before.filter != next.filter)) list.requestScrollToItem(0)
        view = next
    }
    return view
}

private const val PRESS_LIMIT_MS = 1_500L

/** Lo tuyo de la última búsqueda: al llegar cada tanda de YouTube no se vuelve a mirar. */
private class OwnCache {
    var held: String? = null
    private var key: List<Any?>? = null
    private var value = OwnMatches()

    @Synchronized fun of(index: Lazy<OwnIndex>, q: String, f: Filter, recents: List<Recent>, rows: Int): OwnMatches {
        val now = listOf(index, q, f, recents, rows)
        if (key != now) { value = index.value.find(q, f, recents, rows); key = now }
        return value
    }
}
