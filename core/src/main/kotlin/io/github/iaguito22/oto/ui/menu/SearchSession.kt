package io.github.iaguito22.oto.ui.menu

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import com.metrolist.innertube.pages.SearchSummary
import com.metrolist.innertube.pages.SearchSummaryPage
import io.github.iaguito22.oto.LoadProblem
import io.github.iaguito22.oto.importer.Matcher
import io.github.iaguito22.oto.importer.YouTubeImport
import io.github.iaguito22.oto.importer.YouTubeLink
import io.github.iaguito22.oto.importer.songKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** A quién se pregunta. Las pruebas ponen el suyo. */
interface SearchSource {
    /** Lo rápido: unos pocos resultados, los que YouTube Music enseña mientras se escribe. */
    suspend fun suggestions(q: String): Result<List<YTItem>>
    /** La búsqueda de siempre: el resultado principal y unas pocas de cada tipo. */
    suspend fun summary(q: String): Result<SearchSummaryPage>
    suspend fun search(q: String, filter: YouTube.SearchFilter): Result<List<YTItem>>
    /** Lo que enlaza [link]. */
    suspend fun open(link: YouTubeLink): Result<List<YTItem>>
    suspend fun warmUp()
}

object YouTubeSearch : SearchSource {
    override suspend fun suggestions(q: String) = YouTube.searchSuggestions(q)
    override suspend fun summary(q: String) = YouTube.searchSummary(q)
    override suspend fun search(q: String, filter: YouTube.SearchFilter) = YouTube.search(q, filter).map { it.items }
    override suspend fun open(link: YouTubeLink) = YouTubeImport.open(link)
    override suspend fun warmUp() = YouTube.warmUp()
}

/**
 * Buscar mientras se escribe, por tandas:
 *
 * 1. Lo ya buscado hace poco, al momento.
 * 2. Las sugerencias, desde la primera letra (con [LIGHT_GAP_MS] entre una petición y otra).
 * 3. La búsqueda entera, al parar [FULL_PAUSE_MS] o al pulsar Intro. Es la que da la lista final.
 *
 * Cada tecla cancela lo anterior. Dentro de una búsqueda lo que ya se ve no se mueve: lo nuevo va debajo ([settle]).
 * Entre dos, se quedan los resultados de antes hasta que hay otros. Desde el hilo de la interfaz; el trabajo, en [work].
 */
class SearchSession(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<MenuState>,
    private val taste: () -> Taste = { Taste() },
    private val source: SearchSource = YouTubeSearch,
    /** El filtro al empezar y al borrar lo escrito. */
    private val home: Filter = Filter.All,
    private val work: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val cache = SearchCache(now)
    private val pace = SearchPace(now)
    private var job: Job? = null
    private var hurry = CompletableDeferred<Unit>()
    @Volatile private var lastUse: Long? = null

    fun onQuery(q: String) {
        val before = state.value
        if (q.isBlank()) {
            job?.cancel()
            state.update { it.copy(query = q, results = emptyList(), resultsFor = "", searchError = null, searching = false, filter = home) }
            return
        }
        // Un espacio al final no cambia lo que se busca ni borra un aviso de error.
        if (q.trim() == before.query.trim()) {
            if (q != before.query) state.update { it.copy(query = q) }
            return
        }
        state.update { it.copy(query = q, searchError = null) }
        // Pegar, elegir una búsqueda anterior o una palabra del teclado del móvil: no se está a medias, no se espera.
        begin(q.trim(), before.filter, atOnce = abs(q.length - before.query.length) > 1, keep = true)
    }

    fun onFilter(f: Filter) {
        // El que ya está elegido no hace nada: se quedaba sin resultados.
        if (state.value.filter == f) return
        state.update { it.copy(filter = f, searchError = null) }
        val q = state.value.query.trim()
        if (q.isEmpty()) return
        begin(q, f, atOnce = true, keep = false)
    }

    /** Intro: ya está escrito, no se espera más. */
    fun searchNow() {
        hurry.complete(Unit)
    }

    /** «Reintentar»: lo mismo otra vez, sin quitar lo que ya se ve. */
    fun retry() {
        val s = state.value
        if (s.searchError == null || s.query.isBlank()) return
        state.update { it.copy(searchError = null) }
        begin(s.query.trim(), s.filter, atOnce = true, keep = true)
    }

    /** Al enfocar el buscador: la conexión, abierta antes de la primera letra. */
    fun warmUp() {
        if (lastUse?.let { now() - it < WARM_MS } == true) return
        lastUse = now()
        scope.launch(work) { runCatching { source.warmUp() }.onFailure { if (it is CancellationException) throw it } }
    }

    /** [keep]: los resultados de antes se quedan hasta que haya otros (al cambiar de filtro no: serían de otro tipo). */
    private fun begin(q: String, f: Filter, atOnce: Boolean, keep: Boolean) {
        job?.cancel()
        hurry = CompletableDeferred<Unit>().also { if (atOnce) it.complete(Unit) }
        val saved = cache[q, f]
        // Con un filtro, lo de ese tipo que ya había en «Todo».
        val seed = saved?.items ?: if (f == Filter.All) emptyList() else cache[q, Filter.All]?.items.orEmpty().filter(f::accepts)
        val done = saved?.complete == true
        state.update {
            when {
                seed.isNotEmpty() || done -> it.copy(results = seed, resultsFor = q, searching = !done)
                keep -> it.copy(searching = true)
                else -> it.copy(results = emptyList(), resultsFor = q, searching = true)
            }
        }
        if (done) return
        val hurried = hurry
        job = scope.launch(work) { Run(q, f, hurried, seed).go() }
    }

    /** Una búsqueda, de la primera tanda a la última. */
    private inner class Run(private val q: String, private val f: Filter, private val hurried: CompletableDeferred<Unit>, private var shown: List<YTItem>) {
        /** Ya ha llegado algo de la búsqueda entera: unas sugerencias más lentas no pintan nada. */
        private var full = false

        suspend fun go(): Unit = coroutineScope {
            lastUse = now()
            val link = YouTubeLink.parse(q)
            if (link != null) {
                finish(source.open(link))
                return@coroutineScope
            }
            if (f == Filter.Songs) {
                val all = cache[q, Filter.All]
                // La clave normalizada basta para la vista previa, pero la petición depende del texto exacto.
                if (all != null && all.query == q && all.songs.isNotEmpty()) {
                    show(Search.rank(q, null, all.songs, taste()), last = true, at = all.at)
                    return@coroutineScope
                }
            }
            val light = if (shown.isEmpty()) launch { suggest() } else null
            if (q.length < MIN_FULL) {
                light?.join()
                show(emptyList(), last = true)
                return@coroutineScope
            }
            withTimeoutOrNull(FULL_PAUSE_MS) { hurried.await() }
            pace.full(if (f == Filter.All || f == Filter.Lists) 2 else 1)
            if (f == Filter.All) everything() else finish(source.filtered(q, f, taste()))
            light?.cancel()
        }

        private suspend fun suggest() {
            pace.light(hurried)
            val items = source.suggestions(q).getOrNull() ?: return
            val first = preview(q, items, taste()).filter(f::accepts)
            if (first.isNotEmpty()) show(first, light = true)
        }

        /**
         * El resumen manda: lleva el resultado principal. Las canciones, que alargan la lista, lo esperan un momento para
         * no quitarle el sitio; si no llega ([SUMMARY_GRACE_MS]), se enseñan.
         */
        private suspend fun everything() = coroutineScope {
            val songs = async { source.search(q, YouTube.SearchFilter.FILTER_SONG).getOrNull().orEmpty().filterIsInstance<SongItem>() }
            val summary = async { source.summary(q) }
            launch {
                val page = summary.await().getOrNull() ?: return@launch
                if (!songs.isCompleted) show(Search.rank(q, page, emptyList(), taste()))
            }
            val more = songs.await()
            if (more.isNotEmpty() && withTimeoutOrNull(SUMMARY_GRACE_MS) { summary.join() } == null) show(Search.rank(q, null, more, taste()))
            val page = summary.await()
            finish(
                page.map { Search.rank(q, it, more, taste()) }.recoverCatching { e -> if (more.isEmpty()) throw e else Search.rank(q, null, more, taste()) },
                // A medias (falló una de las dos): la próxima vez se vuelve a pedir.
                remember = page.isSuccess && more.isNotEmpty(),
                songs = more,
            )
        }

        private suspend fun finish(result: Result<List<YTItem>>, remember: Boolean = true, songs: List<SongItem> = emptyList()) {
            // `YouTube` convierte también una cancelación en un fallo: no es un error que enseñar.
            currentCoroutineContext().ensureActive()
            result
                .onSuccess { show(it, last = true, remember = remember, songs = songs) }
                .onFailure { e -> mine { it.copy(searching = false, results = shown, resultsFor = q, searchError = LoadProblem.noted("Buscar", e)) } }
        }

        private suspend fun show(
            items: List<YTItem>, last: Boolean = false, light: Boolean = false, remember: Boolean = true,
            songs: List<SongItem> = emptyList(), at: Long? = null,
        ) {
            currentCoroutineContext().ensureActive()
            synchronized(this) {
                if (light && full) return
                full = full || !light
                shown = settle(shown, items)
                val complete = last && remember
                cache.put(q, f, SearchCache.Entry(shown, complete, at ?: now(), q, if (complete) songs else emptyList()))
                mine { it.copy(searching = !last, results = shown, resultsFor = q) }
            }
        }

        /** Solo si aún se está buscando esto. */
        private fun mine(change: (MenuState) -> MenuState) = state.update { if (it.query.trim() == q && it.filter == f) change(it) else it }
    }

    internal companion object {
        /** Con una letra solo hay sugerencias: buscar «a» entera no sirve de nada. */
        const val MIN_FULL = 2
        /** Entre una petición de sugerencias y la siguiente. La primera sale al momento. */
        const val LIGHT_GAP_MS = 150L
        /** Cuánto hay que parar de escribir para pedir la búsqueda entera, que pesa diez veces más. */
        const val FULL_PAUSE_MS = 250L
        const val SUMMARY_GRACE_MS = 700L
        /** YouTube cierra las conexiones paradas; con una petición hace menos de esto, sigue abierta. */
        const val WARM_MS = 60_000L
    }
}

private suspend fun SearchSource.filtered(q: String, f: Filter, taste: Taste): Result<List<YTItem>> = when (f) {
    Filter.All, Filter.Songs -> search(q, YouTube.SearchFilter.FILTER_SONG).map { Search.rank(q, null, it.filterIsInstance<SongItem>(), taste) }
    Filter.Artists -> search(q, YouTube.SearchFilter.FILTER_ARTIST).map { it.filter(f::accepts) }
    Filter.Albums -> search(q, YouTube.SearchFilter.FILTER_ALBUM).map { it.filter(f::accepts) }
    Filter.Lists -> coroutineScope {
        val community = async { search(q, YouTube.SearchFilter.FILTER_COMMUNITY_PLAYLIST) }
        search(q, YouTube.SearchFilter.FILTER_FEATURED_PLAYLIST).map { r -> (r + community.await().getOrNull().orEmpty()).filter(f::accepts).distinctBy { it.id } }
    }
}

internal fun Filter.accepts(item: YTItem): Boolean = when (this) {
    Filter.All -> true
    Filter.Songs -> item is SongItem
    Filter.Artists -> item is ArtistItem && !item.isProfile
    Filter.Albums -> item is AlbumItem
    Filter.Lists -> item is PlaylistItem
}

/** Las sugerencias, ordenadas con las mismas reglas que la lista final. */
internal fun preview(q: String, items: List<YTItem>, taste: Taste): List<YTItem> =
    if (items.isEmpty()) emptyList() else Search.rank(q, SearchSummaryPage(listOf(SearchSummary("", items))), emptyList(), taste)

/**
 * La lista final [next] sin mover lo que ya se ve ([shown]): cada fila se queda en su sitio y lo que falta va debajo, en
 * el orden de [next]. Una canción que solo estaba como vídeo pasa a ser la canción, sin cambiar de fila.
 */
internal fun settle(shown: List<YTItem>, next: List<YTItem>): List<YTItem> {
    if (shown.isEmpty()) return next
    fun keyOf(item: YTItem): String = if (item is SongItem) "s:" + songKey(item.title, item.artists.joinToString { it.name }) else item.id
    val byId = next.associateBy { it.id }
    val byKey = HashMap<String, YTItem>()
    for (item in next) byKey.putIfAbsent(keyOf(item), item)
    val kept = shown.map { old ->
        val same = byId[old.id]
        val better = byKey[keyOf(old)]
        when {
            // La misma: con lo que ya se ve, para que la carátula no parpadee, y la duración que ahora se sabe.
            same is SongItem && old is SongItem -> same.copy(title = old.title, thumbnail = old.thumbnail)
            same != null -> old
            old is SongItem && old.isVideoSong && better is SongItem && !better.isVideoSong -> better
            else -> old
        }
    }.distinctBy { it.id }
    val ids = kept.mapTo(HashSet()) { it.id }
    val keys = kept.mapTo(HashSet()) { keyOf(it) }
    return kept + next.filter { it.id !in ids && (it !is SongItem || keyOf(it) !in keys) }
}

/** Las últimas búsquedas, en memoria: volver a una (borrando, o a su filtro) no pasa por la red. */
internal class SearchCache(private val now: () -> Long, private val max: Int = 24, private val ttlMs: Long = 10 * 60_000L) {
    data class Entry(
        val items: List<YTItem>, val complete: Boolean, val at: Long, val query: String,
        // Solo «Todo» completo conserva la respuesta de canciones anterior al recorte de Search.rank.
        val songs: List<SongItem> = emptyList(),
    )

    private val entries = object : LinkedHashMap<String, Entry>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > max
    }

    @Synchronized operator fun get(q: String, f: Filter): Entry? {
        val key = key(q, f)
        val e = entries[key] ?: return null
        if (now() - e.at > ttlMs) { entries.remove(key); return null }
        return e
    }

    @Synchronized fun put(q: String, f: Filter, e: Entry) {
        // Sin resultados no se recuerda: quizá era la conexión.
        if (e.items.isEmpty()) return
        entries[key(q, f)] = e
    }

    private fun key(q: String, f: Filter) = f.name + ":" + (Matcher.norm(q).ifEmpty { q.trim() })
}

/** Cuánto se le pide a YouTube, para que no nos frene: ni dos sugerencias seguidas ni más de [max] peticiones en [windowMs]. */
internal class SearchPace(private val now: () -> Long, private val max: Int = 30, private val windowMs: Long = 10_000L) {
    private val sent = ArrayDeque<Long>()
    private var lastLight: Long? = null

    /** Espera su turno; [hurried] se salta la pausa entre sugerencias, no el tope. */
    suspend fun light(hurried: CompletableDeferred<Unit>) {
        val gap = synchronized(this) { lastLight?.let { it + SearchSession.LIGHT_GAP_MS - now() } ?: 0L }
        if (gap > 0) withTimeoutOrNull(gap) { hurried.await() }
        take(1)
        synchronized(this) { lastLight = now() }
    }

    suspend fun full(cost: Int) = take(cost)

    private suspend fun take(cost: Int) {
        while (true) {
            val wait = synchronized(this) {
                while (sent.isNotEmpty() && now() - sent.first() >= windowMs) sent.removeFirst()
                if (sent.size + cost <= max) { repeat(cost) { sent.addLast(now()) }; 0L } else windowMs - (now() - sent.first())
            }
            if (wait <= 0L) return
            delay(wait)
        }
    }
}
