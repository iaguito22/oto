package io.github.iaguito22.oto.lyrics

import io.github.iaguito22.oto.MemCache
import io.github.iaguito22.oto.remote.LocalLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * La letra ya buscada: en memoria y en el móvil, para que abrirla sea al momento. El servicio la pide al empezar cada
 * canción ([get]); la pantalla de la letra, si llega antes, se suma a esa misma petición en vez de lanzar otra.
 * «No hay letra» también se guarda, pero solo unos días: las fuentes la van teniendo con el tiempo.
 */
class LyricsStore(
    private val dir: File,
    /** Lo decidido a mano. Las apps lo guardan en los datos; sin decir nada, junto a las letras. */
    val choices: LyricsChoices = LyricsChoices(File(dir, OFFSETS_FILE)),
    private val fetch: suspend (LyricsQuery, Set<String>) -> LyricsSource.Fetched = { q, skip -> LyricsSource.fetchEarly(q, skip) },
) {
    /** [unchecked]: palabra a palabra guardada antes de cotejarla con la duración de la canción (#16). */
    private data class Cached(val lyrics: Lyrics, val refreshSpacing: Boolean = false, val unchecked: Boolean = false)
    private val memory = MemCache<String, Lyrics>(64)
    private val provisional = ConcurrentHashMap<String, Lyrics>()
    private val romMemory = MemCache<String, Map<String, String>>(64)
    private val running = ConcurrentHashMap<String, CompletableDeferred<LyricsSource.Fetched>>()

    /** Para la letra buena que llega cuando ya se ha dado una provisional: sigue aunque se cambie de canción. */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** La canción cuya letra ha cambiado sin cambiar de canción: se vuelve a mirar con [peek]. */
    private val _updates = MutableSharedFlow<String>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val updates: SharedFlow<String> = _updates.asSharedFlow()

    /** Lo que ya está en memoria, sin esperar a nada. */
    fun peek(id: String): Lyrics? = memory.get(id)

    /** Como [peek], con el ajuste a mano de la canción ya aplicado: para el DJ, que mira dónde se canta de verdad. */
    fun peekAligned(id: String): Lyrics? {
        val found = peek(id) ?: return null
        // Una letra provisional puede cambiar cuando conteste lyricsplus: el DJ no planifica con ella.
        if (provisional.containsKey(id)) return null
        return if (found is Lyrics.Synced) found.shifted(offsetMs(id)) else found
    }

    fun peekRomanized(id: String): Map<String, String>? = romMemory.get(id)

    /** Lo que ya está en memoria o guardado en disco, sin pedir nada por red. */
    suspend fun cached(id: String): Lyrics? =
        // Sin cotejar no pasa a memoria: [get] tiene que poder revisarla.
        memory.get(id) ?: read(id)?.let { c -> c.lyrics.also { if (!c.unchecked) memory.put(id, it) } }

    suspend fun get(q: LyricsQuery): LyricsSource.Fetched {
        memory.get(q.id)?.let { return LyricsSource.Fetched(it, !provisional.containsKey(q.id)) }
        val saved = read(q.id)
        // Las de antes se vuelven a pedir una vez, cotejadas, y también la que sigue cantando cuando la
        // canción acaba. Si la ajustaste a mano, se queda como está.
        val recheck = saved != null && (saved.unchecked || !LyricsTiming.fits(saved.lyrics, q.durationMs)) &&
            q.durationMs > 0 && offsetMs(q.id) == 0L
        if (saved != null && !recheck) { memory.put(q.id, saved.lyrics); return LyricsSource.Fetched(saved.lyrics, true) }
        val mine = CompletableDeferred<LyricsSource.Fetched>()
        val other = running.putIfAbsent(q.id, mine)
        if (other != null) return other.await()
        return try {
            val fresh = if (saved == null) fetchFor(q, early = true) else runCatching { withTimeoutOrNull(RECHECK_WAIT_MS) { fetchFor(q) } }
                .onFailure { if (it is CancellationException) throw it }.getOrNull()
            // Sin red, o si ahora solo hay algo peor, sigue valiendo la guardada (mientras sea de esta canción).
            val r = if (saved != null && (fresh?.lyrics as? Lyrics.Synced)?.wordByWord != true && LyricsTiming.fits(saved.lyrics, q.durationMs)) {
                if (fresh?.final == true) write(q.id, saved.lyrics)
                memory.put(q.id, saved.lyrics)
                LyricsSource.Fetched(saved.lyrics, true)
            } else fresh ?: LyricsSource.Fetched(null, false)
            if (r.better != null && r.lyrics != null) {
                if (!discarded(q.id, r.lyrics)) {
                    provisional[q.id] = r.lyrics
                    memory.put(q.id, r.lyrics)
                }
                background.launch { settle(q.id, r.lyrics, r) }
            } else if (r.final) r.lyrics?.let { if (it !== saved?.lyrics && !discarded(q.id, it)) { memory.put(q.id, it); write(q.id, it) } }
            mine.complete(r)
            r
        } catch (e: Throwable) {
            mine.completeExceptionally(e)
            throw e
        } finally {
            running.remove(q.id, mine)
        }
    }

    /** [early]: vale una provisional ([LyricsSource.Fetched.better]). */
    private suspend fun fetchFor(q: LyricsQuery, early: Boolean = false) =
        fetch(q.copy(align = offsetMs(q.id) == 0L), choices.of(q.id).skip).let { if (early) it else it.settled() }

    /** La provisional no va al disco hasta saber si llega la buena: si Oto se cierra antes, se vuelve a buscar. */
    private suspend fun settle(id: String, shown: Lyrics, r: LyricsSource.Fetched) {
        try {
            val best = r.settled().lyrics ?: shown
            // Por si mientras tanto se ha cambiado a mano.
            if ((peek(id) ?: shown) != shown || discarded(id, best) || discarded(id, shown)) return
            if (best == shown) write(id, shown) else replace(id, best)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "No se pudo confirmar la letra provisional: %s", id)
        } finally {
            provisional.remove(id, shown)
        }
    }

    /** Guarda una letra mejor que llegó al reintentar. */
    suspend fun put(id: String, lyrics: Lyrics) {
        // Ya guardada: reescribirla le pondría fecha de hoy, y «no hay letra» no caducaría nunca en lo que más suena.
        if (memory.get(id) == lyrics || discarded(id, lyrics)) return
        provisional.remove(id)
        memory.put(id, lyrics)
        write(id, lyrics)
    }

    /** Migra una letra afectada sin retrasar ni ocultar la versión guardada mientras se abre la vista. */
    suspend fun repairNetEaseSpacing(q: LyricsQuery, current: Lyrics?): Lyrics.Synced? {
        if (current !is Lyrics.Synced || !missingLatinWordSpaces(current)) return null
        val cached = read(q.id) ?: return null
        val old = cached.lyrics as? Lyrics.Synced ?: return null
        if (!cached.refreshSpacing) return old.takeUnless(::missingLatinWordSpaces)
        val fresh = fetchFor(q).lyrics as? Lyrics.Synced
        if (fresh != null && fresh.wordByWord && !missingLatinWordSpaces(fresh)) {
            put(q.id, fresh)
            return fresh
        }
        val latest = memory.get(q.id) ?: read(q.id)?.lyrics
        if (latest == old) write(q.id, old, retrySpacingAt = System.currentTimeMillis() + SPACING_RETRY_MS)
        return null
    }

    /**
     * Una letra sin sincronizar guardada hace más de una semana se vuelve a buscar, por si ya la hay sincronizada.
     * Mientras se busca, y si no hay nada mejor, sigue la que estaba. Las sincronizadas no se tocan.
     */
    suspend fun refreshPlain(q: LyricsQuery) {
        val old = (peek(q.id) ?: read(q.id)?.lyrics) as? Lyrics.Plain ?: return
        val saved = withContext(Dispatchers.IO) { File(dir, "${q.id}.json").lastModified() }
        if (System.currentTimeMillis() - saved < PLAIN_RETRY_MS || !refreshing.add(q.id)) return
        try {
            val found = fetchFor(q)
            // Por si mientras tanto se ha cambiado a mano.
            if ((peek(q.id) ?: old) != old) return
            val better = found.lyrics as? Lyrics.Synced
            if (better != null && !discarded(q.id, better)) replace(q.id, better)
            else if (found.final) write(q.id, old) // Otra semana.
        } finally {
            refreshing.remove(q.id)
        }
    }

    private val refreshing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    enum class Other { Found, None, Failed }

    /** Si esta canción tiene fuentes descartadas: se puede volver a la primera letra. */
    fun hasDiscarded(id: String): Boolean = choices.of(id).skip.isNotEmpty()

    /**
     * «Esta letra no es»: descarta la fuente de [current] y busca en las demás. La primera letra se guarda aparte, con su
     * desfase, para poder volver ([restoreFirst]). Si la red falla no cambia nada.
     */
    suspend fun discard(q: LyricsQuery, current: Lyrics): Other {
        val provider = sourceOf(current)?.let(LyricsSource::providerOf) ?: return Other.None
        val skip = choices.of(q.id).skip + provider
        val found = try {
            fetch(q, skip).settled()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Otra letra")
            return Other.Failed
        }
        val next = found.lyrics?.takeUnless { it == Lyrics.Missing && !found.final } ?: return Other.Failed
        withContext(Dispatchers.IO) {
            val first = File(dir, "${q.id}$FIRST")
            if (choices.of(q.id).skip.isEmpty()) runCatching { File(dir, "${q.id}.json").copyTo(first, overwrite = true) }
        }
        choices.edit(q.id) { it.copy(offsetMs = 0, skip = skip, firstOffset = if (it.skip.isEmpty()) it.offsetMs else it.firstOffset) }
        replace(q.id, next)
        return if (next == Lyrics.Missing) Other.None else Other.Found
    }

    /** Deshace [discard]: la primera letra, con el desfase que tenía. false si hubo que buscarla y no se pudo. */
    suspend fun restoreFirst(q: LyricsQuery): Boolean {
        val first = withContext(Dispatchers.IO) { File(dir, "${q.id}$FIRST").takeIf { it.exists() } }?.let { read(q.id, it, anySource = true)?.lyrics }
            ?: fetch(q.copy(align = choices.of(q.id).firstOffset == 0L), emptySet()).settled().let { r -> r.lyrics?.takeIf { r.final || it != Lyrics.Missing } }
            ?: return false
        choices.edit(q.id) { it.copy(offsetMs = it.firstOffset, skip = emptySet(), firstOffset = 0) }
        replace(q.id, first)
        withContext(Dispatchers.IO) { File(dir, "${q.id}$FIRST").delete() }
        return true
    }

    /** Une lo decidido a mano en el otro dispositivo. Donde cambie la fuente, la letra se vuelve a mirar. */
    suspend fun mergeChoices(remote: JSONObject) {
        for (id in choices.merge(remote)) {
            val first = withContext(Dispatchers.IO) { File(dir, "$id$FIRST").takeIf { it.exists() } }
            if (choices.of(id).skip.isEmpty()) {
                val old = first?.let { read(id, it, anySource = true)?.lyrics }
                if (old != null) { replace(id, old); first.delete(); continue }
            } else if (first == null) withContext(Dispatchers.IO) {
                runCatching { File(dir, "$id.json").takeIf { it.exists() }?.copyTo(File(dir, "$id$FIRST")) }
            }
            forget(id)
            _updates.tryEmit(id)
        }
    }

    /**
     * Trae lo decidido en el otro dispositivo cada vez que no coincide. Va aparte de la biblioteca porque un Oto anterior
     * no lo entiende: no manda `lyricsHash` y entonces no se le pide.
     */
    suspend fun syncChoices(link: LocalLink) {
        var checked: String? = null
        link.remote.collect { state ->
            val hash = state?.optString("lyricsHash")?.takeIf { it.isNotEmpty() } ?: return@collect
            if (hash == checked) return@collect
            if (hash == choices.digest()) { checked = hash; return@collect }
            try {
                mergeChoices(link.command(JSONObject().put("action", "lyrics")))
                checked = hash
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "No se pudieron traer los ajustes de letra")
            }
        }
    }

    private suspend fun replace(id: String, lyrics: Lyrics) {
        forget(id)
        memory.put(id, lyrics)
        write(id, lyrics)
        _updates.tryEmit(id)
    }

    private suspend fun forget(id: String) {
        provisional.remove(id)
        memory.remove(id); romMemory.remove(id)
        withContext(Dispatchers.IO) { File(dir, "$id.json").delete(); File(dir, "$id.rom.json").delete() }
    }

    private fun sourceOf(l: Lyrics) = when (l) {
        is Lyrics.Synced -> l.source
        is Lyrics.Plain -> l.source
        Lyrics.Missing -> null
    }

    private fun discarded(id: String, l: Lyrics) =
        choices.of(id).skip.let { skip -> skip.isNotEmpty() && sourceOf(l)?.let(LyricsSource::providerOf) in skip }

    /** La pronunciación de una letra (japonés, chino, coreano, cirílico), también guardada. */
    suspend fun romanized(id: String, lyrics: Lyrics.Synced): Map<String, String>? {
        romMemory.get(id)?.let { return it }
        val file = File(dir, "$id.rom.json")
        withContext(Dispatchers.IO) { runCatching { JSONObject(file.readText()) }.getOrNull() }?.let { o ->
            return o.keys().asSequence().associateWith(o::getString).also { romMemory.put(id, it) }
        }
        val r = LyricsSource.romanize(lyrics.lines, lyrics.language) ?: return null
        romMemory.put(id, r)
        withContext(Dispatchers.IO) { runCatching { dir.mkdirs(); file.writeText(JSONObject(r as Map<*, *>).toString()) } }
        return r
    }

    private suspend fun read(id: String, file: File = File(dir, "$id.json"), anySource: Boolean = false): Cached? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        runCatching {
            val o = JSONObject(file.readText())
            val version = o.optInt("matchVersion")
            if (version !in 2..MATCH_VERSION) return@runCatching null
            // Las sincronizadas de LRCLIB elegidas antes del consenso (19/11) pueden ir desplazadas: se vuelven a pedir.
            if (version == 2 && o.optString("t") == "synced" && o.optString("src") == "LRCLIB") return@runCatching null
            when (o.getString("t")) {
                "missing" -> Cached(Lyrics.Missing).takeIf { System.currentTimeMillis() - file.lastModified() < MISSING_MS }
                "plain" -> Cached(Lyrics.Plain(o.getJSONArray("l").strings(), o.getString("src")))
                else -> {
                    val src = o.getString("src")
                    val lines = o.getJSONArray("l").objects().map(::line).let { if (src == "NetEase") LyricsSource.dropClosingCredits(LyricsSource.fixEvenLines(it)) else it }
                    val lyrics = Lyrics.Synced(lines, src, o.optString("lang").ifEmpty { null })
                    Cached(lyrics, o.optLong("retrySpacingAt") <= System.currentTimeMillis() && missingLatinWordSpaces(lyrics),
                        unchecked = version < MATCH_VERSION && lyrics.wordByWord)
                }
            }
        }.onFailure { Timber.w(it, "Letra guardada ilegible: %s", id) }.getOrNull()
            ?.takeIf { anySource || !discarded(id, it.lyrics) }
    }

    private suspend fun write(id: String, l: Lyrics, retrySpacingAt: Long? = null) = withContext(Dispatchers.IO) {
        val o = when (l) {
            Lyrics.Missing -> JSONObject().put("t", "missing")
            is Lyrics.Plain -> JSONObject().put("t", "plain").put("l", JSONArray(l.lines)).put("src", l.source)
            is Lyrics.Synced -> JSONObject().put("t", "synced").put("l", JSONArray(l.lines.map(::json))).put("src", l.source).put("lang", l.language)
        }
        runCatching {
            dir.mkdirs()
            o.put("matchVersion", MATCH_VERSION)
            val file = File(dir, "$id.json")
            if (l is Lyrics.Synced && missingLatinWordSpaces(l)) {
                val retry = retrySpacingAt ?: runCatching { JSONObject(file.readText()).optLong("retrySpacingAt") }.getOrDefault(0L)
                if (retry > 0) o.put("retrySpacingAt", retry)
            }
            file.writeText(o.toString())
            if (writesSinceTrim.incrementAndGet() >= TRIM_EVERY_WRITES) {
                writesSinceTrim.set(0)
                trim()
            }
        }.onFailure { Timber.w(it, "No se pudo guardar la letra") }
    }

    private fun missingLatinWordSpaces(lyrics: Lyrics.Synced): Boolean {
        if (lyrics.source != "NetEase" || !lyrics.wordByWord) return false
        val lines = lyrics.lines.filter { line ->
            line.words.size >= 3 && line.words.all { word -> word.text.all { it in ' '..'~' || it == '’' } }
        }
        return lines.size >= 3 && lines.count { line -> line.words.dropLast(1).none { it.space } } * 3 >= lines.size * 2
    }

    /**
     * Cuánto se retrasa la letra de cada canción (negativo: se adelanta), puesto a mano. Hay letras hechas para otra
     * versión del audio (Iago, 25/11: «In the End» 1,1 s tarde, «Can You Feel My Heart» 0,9 s antes) y ninguna fuente
     * lo puede saber; medirlo contra el audio falló en 2 de 4 canciones comprobadas.
     */
    val offsets: StateFlow<Map<String, Long>> get() = choices.offsets

    fun offsetMs(id: String?): Long = id?.let { offsets.value[it] } ?: 0L

    suspend fun setOffset(id: String, ms: Long) = choices.edit(id) { it.copy(offsetMs = ms) }

    private val writesSinceTrim = java.util.concurrent.atomic.AtomicInteger(0)

    /** Las más viejas fuera cuando pasan de [MAX_FILES]: unos pocos MB como mucho. Los desfases y las copias [FIRST] no se tocan. */
    private fun trim() {
        val files = dir.listFiles()?.filter { it.name != OFFSETS_FILE && !it.name.endsWith(FIRST) } ?: return
        if (files.size <= MAX_FILES) return
        files.map { it to it.lastModified() }
            .sortedBy { it.second }
            .take(files.size - MAX_FILES)
            .forEach { it.first.delete() }
    }

    private fun json(l: Line) = JSONObject()
        .put("s", l.start).put("e", l.end)
        .put("w", JSONArray(l.words.map(::json)))
        .apply { if (l.bg.isNotEmpty()) put("b", JSONArray(l.bg.map(::json))) }
        .put("r", l.real).put("d", l.duet)

    private fun json(w: Word) = JSONArray().put(w.start).put(w.end).put(w.text).put(w.space)

    private fun line(o: JSONObject) = Line(
        o.getLong("s"), o.getLong("e"),
        o.getJSONArray("w").arrays().map(::word),
        o.optJSONArray("b")?.arrays()?.map(::word).orEmpty(),
        o.getBoolean("r"), o.getBoolean("d"),
    )

    private fun word(a: JSONArray) = Word(a.getLong(0), a.getLong(1), a.getString(2), a.getBoolean(3))

    private fun JSONArray.strings() = (0 until length()).map(::getString)
    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
    private fun JSONArray.arrays() = (0 until length()).map(::getJSONArray)

    private companion object {
        const val MISSING_MS = 3 * 24 * 3600_000L
        const val PLAIN_RETRY_MS = 7 * 24 * 3600_000L
        const val FIRST = ".primera.json"
        const val SPACING_RETRY_MS = 24 * 3600_000L
        const val MATCH_VERSION = 4
        /** Lo que se espera a cotejar una letra ya guardada antes de enseñarla tal cual. */
        const val RECHECK_WAIT_MS = 6_000L
        const val MAX_FILES = 1500
        const val TRIM_EVERY_WRITES = 25
        const val OFFSETS_FILE = "desfases.json"
    }
}
