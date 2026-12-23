package io.github.iaguito22.oto.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.iaguito22.oto.ExplainedException
import io.github.iaguito22.oto.LoadProblem
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.grouped
import io.github.iaguito22.oto.importer.Matcher
import io.github.iaguito22.oto.importer.SourceList
import io.github.iaguito22.oto.importer.Spotify
import io.github.iaguito22.oto.importer.YouTubeImport
import io.github.iaguito22.oto.importer.listCount
import io.github.iaguito22.oto.importer.searchTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** De dónde se traen listas y cuáles se han marcado. [youtube]: de YouTube Music en vez de Spotify. */
@Stable
internal class ImportPicker(private val youtube: Boolean, private val scope: CoroutineScope) {
    /** Las leídas, para elegir (null: aún se está eligiendo de dónde). */
    var loaded by mutableStateOf<List<SourceList>?>(null)
        private set
    var picked by mutableStateOf<Set<String>>(emptySet())
        private set
    /** Por qué no se pudo leer, y de cuál de las formas de traer listas: el aviso sale en su sitio. */
    var error by mutableStateOf<Failed?>(null)
        private set
    var reading by mutableStateOf(false)
        private set

    val chosen: List<SourceList> get() = loaded.orEmpty().filter { it.id in picked }
    val allPicked: Boolean get() = picked.size == loaded.orEmpty().size

    fun toggle(id: String) { picked = if (id in picked) picked - id else picked + id }
    fun toggleAll() { picked = if (allPicked) emptySet() else loaded.orEmpty().mapTo(HashSet()) { it.id } }
    fun back() { loaded = null }

    /** Se está escribiendo otro enlace: el aviso del anterior ya no vale. */
    fun forgetError() { error = null }

    /** Otra vez lo último que se pidió. */
    fun retry() { last?.invoke() }
    private var last: (() -> Unit)? = null

    /** Una lista por su enlace: sale marcada, que es la que se ha pedido. */
    fun fromLink(link: String) = read(From.Link, pick = { true }) {
        (if (youtube) YouTubeImport.fromLink(link) else Spotify.fromLink(link)).map(::listOf)
    }

    /** El archivo que exporta la extensión de Spicetify. */
    fun fromExport(text: () -> String) = read(From.File) {
        runCatching { Spotify.parseExport(text()) }.recoverCatching { throw ExplainedException("Ese archivo no es el que exporta «Exportar a Oto»", cause = it) }
    }

    /** Las listas de tu cuenta de YouTube Music, menos las que Oto guardó allí. */
    fun fromAccount(prefs: Prefs) = read(From.Account, empty = "No hay listas en tu cuenta de YouTube Music") {
        YouTubeImport.account(excludeIds = YouTubeImport.knownCloudIds(prefs.cloud()))
    }

    /** [pick]: por defecto, lo tuyo (tus listas y lo que te gusta). Las que sigues, si las quieres, se marcan a mano. */
    private fun read(
        from: From,
        empty: String? = null,
        pick: (SourceList) -> Boolean = { it.own || it.liked },
        source: suspend () -> Result<List<SourceList>>,
    ) {
        if (reading) return
        reading = true
        error = null
        last = { read(from, empty, pick, source) }
        scope.launch {
            withContext(Dispatchers.IO) { source() }
                .onSuccess { lists ->
                    if (empty != null && lists.isEmpty()) error = Failed(from, LoadProblem(empty, retry = false))
                    else {
                        picked = lists.filter(pick).mapTo(HashSet()) { it.id }
                        loaded = lists
                    }
                }
                .onFailure { error = Failed(from, LoadProblem.noted("Importar", it)) }
            reading = false
        }
    }
}

/** Las tres formas de traer listas. */
internal enum class From { Account, Link, File }
internal data class Failed(val from: From, val problem: LoadProblem)

@Composable
internal fun rememberImportPicker(youtube: Boolean): ImportPicker {
    val scope = rememberCoroutineScope()
    return remember(youtube) { ImportPicker(youtube, scope) }
}

/** Lo que se va a traer con lo marcado y lo que tardará. */
internal data class ImportEstimate(val songs: String, val time: String)

/**
 * Cuenta lo que se va a buscar de verdad: cada canción una vez, aunque esté en varias listas. Las claves de cada lista se
 * sacan una sola vez y todo fuera del hilo de la pantalla: normalizar miles de canciones en cada toque daba tirones de
 * 70-150 ms con muchas listas. Mientras se cuenta, se queda la cifra anterior. null: nada marcado o aún sin contar.
 */
@Composable
internal fun rememberImportEstimate(picker: ImportPicker): ImportEstimate? {
    val lists = picker.loaded.orEmpty()
    val picked = picker.picked
    val chosen = remember(lists, picked) { picker.chosen }
    val keys by produceState<Map<String, Set<String>>?>(null, lists) {
        value = withContext(Dispatchers.Default) {
            lists.associate { l -> l.id to l.tracks.mapTo(HashSet()) { Matcher.norm(it.title) + "|" + Matcher.norm(it.artists.firstOrNull().orEmpty()) } }
        }
    }
    val unique by produceState<Int?>(null, keys, picked) {
        val k = keys ?: return@produceState
        value = withContext(Dispatchers.Default) { picked.flatMapTo(HashSet()) { k[it].orEmpty() }.size }
    }
    if (chosen.isEmpty()) return null
    if (chosen.all { it.isYouTube }) {
        val pending = chosen.any { it.pendingYouTubeId != null }
        val approx = chosen.sumOf { it.displayCount }
        return ImportEstimate(
            if (approx > 0) "${if (pending) "~" else ""}${grouped(approx)} canciones" else listCount(chosen.size),
            if (pending) "en segundos" else "al momento",
        )
    }
    return unique?.let { ImportEstimate("${grouped(it)} canciones distintas", searchTime(it)) }
}
