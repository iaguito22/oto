package io.github.iaguito22.oto.lyrics

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.WatchEndpoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * De dónde sale la letra. Primero lo que trae tiempos por palabra; si nadie los tiene, la mejor sincronizada por
 * líneas, con las palabras repartidas a ritmo de canto ([estimate], como en el tema de Spotify); sin sincronizar, lo
 * último de todo:
 * 1. lyricsplus: la letra de Apple Music, por sílabas (con los coros aparte) o por líneas.
 * 2. Netease: yrc, por palabra; o su lrc, por líneas. Aquí no pide captcha porque no sale de Spotify.
 * 3. LRCLIB: por líneas.
 * 4. YouTube Music, sin sincronizar.
 */
object LyricsSource {
    private val lyricsPlusServers = LyricsPlusServers(listOf("lyricsplus.binimum.org", "lyricsplus.prjktla.workers.dev")) { get(it, timeout = 9000) }

    /**
     * [final]: false si alguna fuente no contestó (sin red, cupo agotado). Entonces no se guarda y se vuelve a pedir.
     * [better]: la letra es provisional porque lyricsplus tarda; da la suya si acaba llegando, o null si no mejora.
     */
    data class Fetched(val lyrics: Lyrics?, val final: Boolean, val better: Deferred<Fetched?>? = null) {
        /** La definitiva, esperando a lyricsplus lo que haga falta. */
        suspend fun settled(): Fetched = if (better == null) this else better.await() ?: copy(better = null)
    }

    /** De dónde se piden: las de verdad, o unas falsas en los tests. */
    internal class Sources(
        val lyricsPlus: suspend (String, LyricsQuery, onQuota: () -> Unit) -> Hit? = { t, q, onQuota -> LyricsSource.lyricsPlus(t, q, onQuota) },
        val netease: suspend (String, LyricsQuery) -> Lyrics? = { t, q -> LyricsSource.netease(t, q) },
        val lrclib: suspend (String, LyricsQuery) -> LrclibSheets? = { t, q -> LyricsSource.lrclibSheets(t, q) },
        val youtube: suspend (String) -> Lyrics? = { LyricsSource.youtube(it) },
        val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    )

    /** Las cuatro fuentes, como se guardan al descartar una ([LyricsChoices.Choice.skip]). */
    const val LYRICSPLUS = "lyricsplus"
    const val NETEASE = "netease"
    const val LRCLIB = "lrclib"
    const val YOUTUBE = "youtube"

    /** La fuente que dio una letra, a partir del nombre que se enseña. lyricsplus reúne varias (Apple Music, Musixmatch…). */
    fun providerOf(source: String): String = when (source) {
        "NetEase" -> NETEASE
        "LRCLIB" -> LRCLIB
        "YouTube Music" -> YOUTUBE
        else -> LYRICSPLUS
    }

    /** [skip]: fuentes que has descartado para esta canción. */
    suspend fun fetch(q: LyricsQuery, skip: Set<String> = emptySet()): Fetched = fetchEarly(q, skip).settled()

    /** Como [fetch], pero si lyricsplus tarda y NetEase ya la tiene palabra a palabra, da esa mientras ([Fetched.better]). */
    suspend fun fetchEarly(q: LyricsQuery, skip: Set<String> = emptySet()): Fetched = fetchEarly(q, skip, Sources())

    internal suspend fun fetchEarly(q: LyricsQuery, skip: Set<String>, from: Sources): Fetched = withContext(from.dispatcher) {
        val transient = AtomicBoolean(false)
        suspend fun <T> attempt(name: String, block: suspend () -> T?): T? = if (name in skip) null else try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Timber.w(e, "Letra: $name no contesta")
            transient.set(true)
            null
        } catch (e: Exception) {
            Timber.w(e, "Letra: $name falló")
            null
        }
        val title = cleanTitle(q.title)
        fun Lyrics?.ofThisSong(name: String): Lyrics? = this?.takeIf {
            LyricsTiming.fits(it, q.durationMs).also { ok -> if (!ok) Timber.d("Letra: la de %s es de otra versión (%s)", name, q.id) }
        }
        // Las tres a la vez: en cuanto una da tiempos por palabra, se cancela la que sobra. LRCLIB se espera un poco
        // también entonces: dice cuándo se canta cada línea en una grabación que dura lo mismo que la tuya, y con eso se
        // corrige la que venga de otra edición. En un ámbito aparte porque lyricsplus puede seguir después de volver.
        val work = CoroutineScope(SupervisorJob() + from.dispatcher)
        var goesOn = false
        try {
            val quota = AtomicBoolean(false)
            val lpA = work.async { attempt(LYRICSPLUS) { from.lyricsPlus(title, q) { quota.set(true) } } }
            val neA = work.async { attempt(NETEASE) { from.netease(title, q) }.ofThisSong(NETEASE) }
            val sheetsA = work.async { attempt(LRCLIB) { from.lrclib(title, q) } }
            suspend fun aligned(l: Lyrics.Synced): Fetched {
                val sheets = if (q.align && q.durationMs > 0) withTimeoutOrNull(ALIGN_WAIT_MS) { sheetsA.await() } else null
                val found = sheets?.all.orEmpty().mapNotNull { s -> s.syncedOrNull()?.let { s.optDouble("duration") to parseLrc(it) } }
                val moved = LyricsTiming.shiftMs(l, found, q.durationMs)
                if (moved != 0L) Timber.d("Letra: %s de otra edición, se mueve %d ms (%s)", l.source, moved, q.id)
                return Fetched(l.shifted(moved), q.durationMs > 0)
            }
            fun Hit?.sure() = this?.takeIf { it.fits && it.lyrics.byWord() }?.lyrics as? Lyrics.Synced
            // NetEase ya la tiene palabra a palabra y lyricsplus no contesta. Con el cupo agotado sí ha contestado: se
            // le espera, porque seguir con otras canciones lo agotaría más.
            val late = q.durationMs > 0 && select { lpA.onAwait { false }; neA.onAwait { it.byWord() } } &&
                withTimeoutOrNull(LP_EXTRA_MS) { lpA.join() } == null && !quota.get()
            if (late) {
                val now = aligned(neA.await() as Lyrics.Synced)
                val better = work.async { lpA.await().sure()?.let { aligned(it) } }
                better.invokeOnCompletion { work.cancel() }
                goesOn = true
                return@withContext now.copy(better = better)
            }
            val lp = lpA.await()
            lp.sure()?.let { neA.cancel(); return@withContext aligned(it) }
            val ne = neA.await()
            if (ne.byWord()) return@withContext aligned(ne as Lyrics.Synced)
            // Sin la duración no se puede saber si es la de tu grabación: se enseña, pero no se guarda.
            if (q.durationMs <= 0) transient.set(true)
            val lrc = sheetsA.await()?.let(::lrclibLyrics).ofThisSong(LRCLIB)
            val found = choose(lp, ne, lrc)
            if (found is Lyrics.Synced) return@withContext Fetched(found, !transient.get())
            val plain = found ?: attempt(YOUTUBE) { from.youtube(q.id) }
            Fetched(plain ?: if (transient.get()) null else Lyrics.Missing, !transient.get())
        } finally {
            if (!goesOn) work.cancel()
        }
    }

    /**
     * Lo que dio lyricsplus y cuánto se aparta la duración de esa canción de la nuestra (null: no lo dice). Se le manda
     * la duración, pero no la respeta: con 200 s devuelve la de 354 s (comprobado el 21/12).
     */
    internal class Hit(val lyrics: Lyrics, val gapMs: Long?) {
        val fits get() = gapMs == null || gapMs <= LP_SAME_MS
        val near get() = gapMs == null || gapMs <= LP_NEAR_MS
    }

    /**
     * La mejor cuando nadie más tiene tiempos por palabra: antes las que cuadran con la duración. La de lyricsplus de
     * otra versión parecida queda como último recurso sincronizado; si se aparta mucho, sus tiempos no valen y solo se
     * usa el texto.
     */
    internal fun choose(lp: Hit?, ne: Lyrics?, lrc: Lyrics?): Lyrics? {
        val sure = lp?.takeIf { it.fits }?.lyrics
        listOf(sure, lrc, ne, lp?.takeIf { it.near }?.lyrics).firstOrNull { it is Lyrics.Synced }?.let { return it }
        listOf(sure, lrc).firstOrNull { it is Lyrics.Plain }?.let { return it }
        return when (val l = lp?.lyrics) {
            is Lyrics.Synced -> Lyrics.Plain(l.lines.map { it.text.ifEmpty { it.bgText } }, l.source)
            else -> l
        }
    }

    /** La diferencia con la duración de la canción que eligió lyricsplus; null si no la dice o no sabemos la nuestra. */
    internal fun versionGapMs(response: JSONObject, durationMs: Long): Long? {
        if (durationMs <= 0) return null
        val d = response.optJSONObject("processingTime")?.optJSONObject("selectedSongMetadata")?.optDouble("duration") ?: return null
        if (d.isNaN() || d <= 0) return null
        return abs((if (d > 10_000) d else d * 1000).toLong() - durationMs)
    }

    private fun Lyrics?.byWord() = this is Lyrics.Synced && wordByWord

    // ---- lyricsplus -------------------------------------------------------------------------------

    internal suspend fun lyricsPlus(title: String, q: LyricsQuery, onQuota: () -> Unit = {}): Hit? {
        val params = buildString {
            append("title=").append(enc(title)).append("&artist=").append(enc(firstArtist(q.artist)))
            append("&album=").append(enc(q.album.orEmpty()))
            if (q.durationMs > 0) append("&duration=").append((q.durationMs / 1000.0).roundToInt())
        }
        // Aunque diga que dura lo mismo (o no lo diga): si sigue cantando cuando la canción ya ha acabado, es de otra versión.
        fun hit(d: JSONObject) = parseLyricsPlus(d, title, q)?.let { Hit(it, if (LyricsTiming.fits(it, q.durationMs)) versionGapMs(d, q.durationMs) else Long.MAX_VALUE) }
        val json = lyricsPlusServers.ask("/v2/lyrics/get?$params", onQuota) { d -> runCatching { hit(d) }.getOrNull()?.let { it.fits && it.lyrics.byWord() } == true }
        return json?.let(::hit)
    }

    private fun parseLyricsPlus(d: JSONObject, title: String, q: LyricsQuery): Lyrics? {
        val arr = d.optJSONArray("lyrics") ?: return null
        val meta = d.optJSONObject("metadata")
        val resultTitle = meta?.optString("title").orEmpty()
        if (resultTitle.isNotBlank() && !sameTrackTitle(title, resultTitle)) return null
        val resultArtist = meta?.optString("artist").orEmpty()
        if (resultArtist.isNotBlank() && !sameTrackArtist(q.artist, resultArtist)) return null
        val source = when (meta?.optString("source")) {
            "qApple", "Apple" -> "Apple Music"
            "Spotify" -> "Spotify"
            "Musixmatch" -> "Musixmatch"
            else -> "lyricsplus"
        }
        val language = meta?.optString("language")?.ifBlank { null }
        val items = (0 until arr.length()).map(arr::getJSONObject)
        // Sin ningún tiempo es la letra sin sincronizar; mejor que nada, peor que cualquier sincronizada.
        if (items.none { it.optLong("time") > 0 }) {
            val text = items.map { it.optString("text").trim() }.filter { it.isNotEmpty() }
            return if (text.isEmpty()) null else Lyrics.Plain(text, source)
        }
        if (!WORD_TYPE.containsMatchIn(d.optString("type"))) {
            // Por líneas: las palabras se reparten hasta que empieza la siguiente.
            val lines = items.mapIndexedNotNull { i, l ->
                val text = l.optString("text").trim()
                if (text.isEmpty()) return@mapIndexedNotNull null
                val t = l.optLong("time")
                val next = items.getOrNull(i + 1)?.optLong("time") ?: (t + max(l.optLong("duration"), 3000L))
                estimate(text, t, next)
            }
            return if (lines.isEmpty()) null else Lyrics.Synced(lines, source, language)
        }
        val lines = (0 until arr.length()).mapNotNull { i ->
            val l = arr.getJSONObject(i)
            val syl = l.optJSONArray("syllabus") ?: return@mapNotNull null
            val main = ArrayList<Word>()
            val bg = ArrayList<Word>()
            for (k in 0 until syl.length()) {
                val s = syl.getJSONObject(k)
                val raw = s.optString("text")
                if (raw.isBlank()) continue
                val t = s.optLong("time")
                val w = Word(t, t + s.optLong("duration"), raw.trim(), raw.endsWith(" "))
                if (s.optBoolean("isBackground")) bg += w.copy(text = w.text.trim('(', ')', '（', '）')) else main += w
            }
            if (main.isEmpty() && bg.isEmpty()) return@mapNotNull null
            val singer = l.optJSONObject("element")?.optString("singer")
            Line(l.optLong("time"), l.optLong("time") + l.optLong("duration"), main, bg, real = true, duet = singer == "v2")
        }
        if (lines.isEmpty()) return null
        return Lyrics.Synced(lines, source, language)
    }

    // ---- Netease ----------------------------------------------------------------------------------

    internal suspend fun netease(title: String, q: LyricsQuery): Lyrics? {
        val firstArtist = q.artist.split(", ", " & ", " x ").first()
        val search = JSONObject(get("https://music.163.com/api/search/get?type=1&limit=8&s=${enc("$title $firstArtist")}") ?: return null)
        val songs = search.optJSONObject("result")?.optJSONArray("songs") ?: return null
        val na = norm(firstArtist)
        var best: JSONObject? = null
        var bestDiff = Long.MAX_VALUE
        for (i in 0 until songs.length()) {
            val s = songs.getJSONObject(i)
            val sn = norm(s.optString("name"))
            val sameName = sn.isNotEmpty() && sameTrackTitle(title, s.optString("name"))
            val artists = s.optJSONArray("artists") ?: JSONArray()
            val sameArtist = (0 until artists.length()).any { k ->
                val x = norm(artists.getJSONObject(k).optString("name"))
                x.isNotEmpty() && (na.contains(x) || x.contains(na))
            }
            val diff = if (q.durationMs > 0) abs(s.optLong("duration") - q.durationMs) else 0
            if (sameName && sameArtist && diff < bestDiff) { best = s; bestDiff = diff }
        }
        if (best == null || bestDiff > 2500) return null
        val r = JSONObject(get("https://music.163.com/api/song/lyric?id=${best.optLong("id")}&lv=1&kv=1&tv=-1&yv=1") ?: return null)
        val yrc = r.optJSONObject("yrc")?.optString("lyric").orEmpty()
        val lines = parseYrc(yrc)
        if (lines.isNotEmpty()) return Lyrics.Synced(dropClosingCredits(lines), "NetEase")
        // Sin tiempos por palabra, su lrc por líneas (sin los créditos del principio ni el «纯音乐» de las instrumentales).
        val lrc = r.optJSONObject("lrc")?.optString("lyric").orEmpty()
        val byLine = parseLrc(lrc).filterIndexed { i, l -> !(i < 12 && CREDIT.containsMatchIn(l.text)) }
        return if (byLine.isEmpty() || byLine.any { "纯音乐" in it.text }) null else Lyrics.Synced(dropClosingCredits(byLine), "NetEase")
    }

    private val YRC_LINE = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val YRC_WORD = Regex("""\((\d+),(\d+),-?\d+\)""")
    // Las primeras líneas de Netease son créditos («作词 : …»): no se cantan.
    private val CREDIT = Regex("""^[^:：]{1,24}\s*[:：]""")

    // Y a veces también las últimas («母带工程师 : …»), después de la canción. Solo con el oficio en chino: una frase
    // cantada puede llevar dos puntos.
    private val CLOSING_CREDIT = Regex("""^[^:：]*[\u4e00-\u9fff][^:：]{0,20}\s*[:：]""")

    internal fun dropClosingCredits(lines: List<Line>): List<Line> =
        lines.dropLastWhile { CLOSING_CREDIT.containsMatchIn(it.text) }.ifEmpty { lines }

    /** `[ini,dur](ini,dur,0)palabra (ini,dur,0)otra …` → líneas, con lo que va entre paréntesis como coro. */
    internal fun parseYrc(src: String): List<Line> = src.lines().mapIndexedNotNull { idx, raw ->
        val m = YRC_LINE.find(raw.trim()) ?: return@mapIndexedNotNull null
        val body = m.groupValues[3]
        val starts = YRC_WORD.findAll(body).toList()
        if (starts.isEmpty()) return@mapIndexedNotNull null
        val pieces = starts.mapIndexed { k, w ->
            val text = body.substring(w.range.last + 1, if (k + 1 < starts.size) starts[k + 1].range.first else body.length)
            Triple(w.groupValues[1].toLong(), w.groupValues[2].toLong(), text)
        }
        val text = pieces.joinToString("") { it.third }.trim()
        if (text.isEmpty() || (idx < 12 && CREDIT.containsMatchIn(text))) return@mapIndexedNotNull null
        val words = pieces.mapIndexedNotNull { index, (start, duration, raw) ->
            val text = raw.trim().ifEmpty { return@mapIndexedNotNull null }
            val next = pieces.getOrNull(index + 1)?.third
            // NetEase utiliza también espacios de no separación y puede ponerlos antes de la palabra.
            val space = raw.last().isWhitespace() || next?.firstOrNull()?.isWhitespace() == true
            Word(start, start + duration, text, space)
        }
        val (main, bg) = splitParens(words)
        Line(m.groupValues[1].toLong(), m.groupValues[1].toLong() + m.groupValues[2].toLong(), main, bg, real = true)
    }.let(::fixEvenLines)

    /**
     * NetEase a veces no mide las palabras: parte la línea en trozos iguales (el 3 % de sus líneas, medido el 25/11).
     * Así la última palabra se encendía al final de la nota larga y la letra iba atrasada («What I've Done»). Esas
     * líneas se reparten a ritmo de canto, como las que solo traen el tiempo de la línea.
     */
    internal fun fixEvenLines(lines: List<Line>): List<Line> = lines.map { l ->
        if (!l.real || l.words.size < 3 || l.words.distinctBy { it.end - it.start }.size > 1) l
        else estimate(l.words.joinText(), l.start, l.end).copy(bg = l.bg, duet = l.duet)
    }

    /** Lo que va entre paréntesis es coro, salvo que la línea entera lo sea: entonces es la voz. */
    private fun splitParens(words: List<Word>): Pair<List<Word>, List<Word>> {
        val main = ArrayList<Word>()
        val bg = ArrayList<Word>()
        var depth = 0
        for (w in words) {
            val opens = w.text.count { it == '(' || it == '（' }
            val closes = w.text.count { it == ')' || it == '）' }
            val inside = depth > 0 || opens > 0
            depth = max(0, depth + opens - closes)
            val clean = w.copy(text = w.text.filterNot { it in "()（）" })
            if (clean.text.isEmpty()) continue
            if (inside) bg += clean else main += clean
        }
        return if (main.isEmpty()) bg to emptyList() else main to bg
    }

    // ---- LRCLIB -----------------------------------------------------------------------------------

    /** Lo que tiene LRCLIB de esta canción con su duración: la que pide exacta y las encontradas. */
    internal class LrclibSheets(val exact: JSONObject?, val found: List<JSONObject>, val secs: Int) {
        val all: List<JSONObject> get() = (listOfNotNull(exact) + found).distinctBy { it.optLong("id", it.hashCode().toLong()) }
    }

    internal suspend fun lrclib(title: String, q: LyricsQuery): Lyrics? = lrclibLyrics(lrclibSheets(title, q))

    internal suspend fun lrclibSheets(title: String, q: LyricsQuery): LrclibSheets = coroutineScope {
        val secs = (q.durationMs / 1000.0).roundToInt()
        val artist = firstArtist(q.artist)
        fun matches(item: JSONObject): Boolean {
            val foundTitle = item.optString("trackName")
            val foundArtist = item.optString("artistName")
            return foundTitle.isNotBlank() && sameTrackTitle(title, foundTitle) && sameTrackArtist(artist, foundArtist) && (secs <= 0 || abs(item.optDouble("duration") - secs) <= 3)
        }
        // En paralelo: /api/get y /api/search?track_name=... se necesitan ambos cuando hay consenso.
        val directA = async {
            retry { get("https://lrclib.net/api/get?track_name=${enc(title)}&artist_name=${enc(artist)}" + (if (secs > 0) "&duration=$secs" else "")) }
                ?.let(::JSONObject)
        }
        val search1A = async {
            val arr = retry { get("https://lrclib.net/api/search?track_name=${enc(title)}&artist_name=${enc(artist)}") }
                ?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return@async emptyList()
            (0 until arr.length()).map(arr::getJSONObject).filter(::matches)
        }
        val exact = directA.await()?.takeIf(::matches)
        val firstFound = search1A.await()
        val found = if (firstFound.isNotEmpty()) firstFound else {
            val arr = retry { get("https://lrclib.net/api/search?q=${enc("$title $artist")}") }
                ?.let { runCatching { JSONArray(it) }.getOrNull() }
            if (arr == null) emptyList() else (0 until arr.length()).map(arr::getJSONObject).filter(::matches)
        }
        LrclibSheets(exact, found, secs)
    }

    private fun lrclibLyrics(sheets: LrclibSheets): Lyrics? {
        val hit = pickLrclib(sheets.exact, sheets.found, sheets.secs) ?: return null
        hit.syncedOrNull()?.let { synced ->
            val lines = parseLrc(synced)
            if (lines.isNotEmpty()) return Lyrics.Synced(lines, "LRCLIB")
        }
        val plain = hit.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" } ?: return null
        return Lyrics.Plain(plain.trim().lines(), "LRCLIB")
    }

    private fun JSONObject.syncedOrNull(): String? = optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }

    /**
     * Elige entre la exacta y las encontradas. Con tres o más versiones sincronizadas que empiezan por la misma frase, se
     * mira cuándo la cantan: si la exacta se aparta más de [LRC_AGREE_MS] de la mediana, se usa la que más se le acerca
     * (con la duración más parecida si empatan). Sin consenso, la exacta; si no, la primera sincronizada.
     */
    internal fun pickLrclib(exact: JSONObject?, found: List<JSONObject>, secs: Int): JSONObject? {
        val all = (listOfNotNull(exact) + found).distinctBy { it.optLong("id", it.hashCode().toLong()) }
        val synced = all.filter { it.syncedOrNull() != null }
        if (synced.isEmpty()) return exact ?: all.firstOrNull()
        fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val preferred = exact?.takeIf { it.syncedOrNull() != null } ?: synced.first()
        val firstText = firstStamp(preferred.syncedOrNull()!!, ::norm) { it.isNotEmpty() }?.second
        val timed = if (firstText == null) emptyList() else synced.mapNotNull { item ->
            firstStamp(item.syncedOrNull()!!, ::norm) { it == firstText }?.let { item to it.first }
        }
        if (timed.size < 3) return preferred
        val median = timed.map { it.second }.sorted()[timed.size / 2]
        val preferredAt = timed.firstOrNull { it.first === preferred }?.second
        if (preferredAt != null && abs(preferredAt - median) <= LRC_AGREE_MS) return preferred
        return timed.minWith(compareBy<Pair<JSONObject, Long>> { abs(it.second - median) }
            .thenBy { if (secs > 0) abs(it.first.optDouble("duration") - secs) else 0.0 }).first
    }

    /** La primera línea cuya frase normalizada cumple [match], con su sello. Perezoso: sin leer ni ordenar toda la canción. */
    private inline fun firstStamp(src: String, norm: (String) -> String, match: (String) -> Boolean): Pair<Long, String>? {
        for (raw in src.lineSequence()) {
            val firstMatch = LRC_TIME.find(raw) ?: continue
            var lastMatch = firstMatch
            while (true) { lastMatch = lastMatch.next() ?: break }
            val n = norm(raw.substring(lastMatch.range.last + 1).trim())
            if (match(n)) return firstMatch.groupValues[1].toLong() * 60_000 + (firstMatch.groupValues[2].replace(':', '.').toDouble() * 1000).toLong() to n
        }
        return null
    }

    private const val LRC_AGREE_MS = 500L

    private val LRC_TIME = Regex("""\[(\d+):(\d+(?:[.:]\d+)?)]""")

    internal fun parseLrc(src: String): List<Line> {
        val stamps = src.lines().flatMap { raw ->
            val times = LRC_TIME.findAll(raw).toList()
            if (times.isEmpty()) return@flatMap emptyList()
            val text = raw.substring(times.last().range.last + 1).trim()
            times.map { (it.groupValues[1].toLong() * 60_000 + (it.groupValues[2].replace(':', '.').toDouble() * 1000).toLong()) to text }
        }.sortedBy { it.first }
        // Las líneas vacías no se cantan, pero marcan dónde acaba la anterior.
        return stamps.mapIndexedNotNull { i, (t, text) ->
            if (text.isEmpty()) return@mapIndexedNotNull null
            val next = stamps.getOrNull(i + 1)?.first ?: (t + 5000)
            estimate(text, t, next)
        }
    }

    private val CJK = Regex("[\\u3040-\\u30ff\\u3400-\\u9fff\\uf900-\\ufaff\\uac00-\\ud7af]")
    private val KANA_HAN = Regex("[\\u3040-\\u30ff\\u3400-\\u9fff]")
    private val KANA_HAN_SPLIT = Regex("[\\u3040-\\u30ff\\u3400-\\u9fff]|[^\\u3040-\\u30ff\\u3400-\\u9fff]+")
    private val TOKENS = Regex("""(\s+)|([^\s]+)""")
    private val WORD_TYPE = Regex("word|syllable", RegexOption.IGNORE_CASE)

    /**
     * Sin tiempos por palabra (del tema de Spotify): las palabras van a ritmo de canto (~60 ms por letra) y la
     * última se alarga hasta la respiración antes de la frase siguiente. Los coros entre paréntesis no le quitan
     * tiempo a la voz: arrancan al acabar la palabra que tienen delante.
     */
    internal fun estimate(text: String, start: Long, next: Long): Line {
        val cjk = !text.contains(' ') && CJK.containsMatchIn(text)
        val toks: List<String> = if (cjk) text.map { it.toString() } else TOKENS.findAll(text).flatMap { m ->
            val w = m.value
            if (w.isNotBlank() && KANA_HAN.containsMatchIn(w)) KANA_HAN_SPLIT.findAll(w).map { it.value }
            else sequenceOf(w)
        }.toList()
        val inBv = BooleanArray(toks.size)
        if (text.contains('(') || text.contains('（')) {
            var depth = 0
            toks.forEachIndexed { i, w ->
                val o = w.count { it == '(' || it == '（' }
                val c = w.count { it == ')' || it == '）' }
                inBv[i] = w.isNotBlank() && (depth > 0 || o > 0)
                depth = max(0, depth + o - c)
            }
            if (toks.indices.none { toks[it].isNotBlank() && !inBv[it] }) inBv.fill(false) // línea entera de coro: es la voz
        }
        val u = 60.0
        val sung = toks.indices.filter { toks[it].isNotBlank() && !inBv[it] }
        val units = sung.map { toks[it].length + 2.0 }.toMutableList()
        val lastU = units.removeLastOrNull() ?: 0.0
        val bodyU = units.sum()
        val span = (next - start).toDouble()
        val room = max(300.0, span - min(450.0, span * 0.12))
        val k: Double
        val hold: Double
        if ((bodyU + lastU) * u >= room) {
            k = room / (bodyU + lastU); hold = lastU * k
        } else {
            val free = room - (bodyU + lastU) * u
            val slow = min(free * 0.3, bodyU * u * 0.5)
            k = u + if (bodyU > 0) slow / bodyU else 0.0
            hold = min(lastU * u + free - slow, lastU * u + 2600)
        }
        var acc = start.toDouble()
        var wi = 0
        var bvAt = start.toDouble()
        val main = ArrayList<Word>()
        val bg = ArrayList<Word>()
        toks.forEachIndexed { i, w ->
            if (w.isBlank()) return@forEachIndexed
            val space = !cjk && toks.getOrNull(i + 1)?.isBlank() == true
            if (inBv[i]) {
                val s = bvAt
                bvAt += (w.length + 2) * u
                val clean = w.filterNot { it in "()（）" }
                if (clean.isNotEmpty()) bg += Word(s.toLong(), bvAt.toLong(), clean, space)
                return@forEachIndexed
            }
            val s = acc
            val len = if (wi < units.size) units[wi] * k else hold
            val sungEnd = s + min(len, (w.length + 2) * u)
            acc += len
            wi++
            bvAt = sungEnd
            main += Word(s.toLong(), acc.toLong(), w, space)
        }
        return Line(start, max(acc.toLong(), next), main, bg, real = false)
    }

    // ---- YouTube Music ------------------------------------------------------------------------------

    private suspend fun youtube(id: String): Lyrics? {
        val endpoint = YouTube.next(WatchEndpoint(videoId = id)).getOrThrow().lyricsEndpoint ?: return null
        val text = YouTube.lyrics(endpoint).getOrThrow()
        return if (text.isNullOrBlank()) null else Lyrics.Plain(text.trim().lines(), "YouTube Music")
    }

    // ---- Romanización ---------------------------------------------------------------------------------

    private val CYR = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'ґ' to "g", 'д' to "d", 'е' to "e", 'ё' to "yo", 'є' to "ye", 'ж' to "zh",
        'з' to "z", 'и' to "i", 'і' to "i", 'ї' to "yi", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o",
        'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh",
        'щ' to "shch", 'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
    )
    private val CYRILLIC = Regex("[\\u0400-\\u04ff]")

    fun needsRomanization(lines: List<Line>) = lines.any { CJK.containsMatchIn(it.text) || CYRILLIC.containsMatchIn(it.text) }

    /**
     * La pronunciación debajo de cada línea en japonés, chino y coreano (Google Translate, una petición por cada 25
     * líneas) y en cirílico (tabla local). Clave: el texto de la voz. null si falló: se reintenta (3, 10 y 30 s).
     */
    private val CJK_LANG_PREFIX = Regex("^(ja|zh|ko)")
    private val PIPE_SEP = Regex("""\s*\|\s*""")

    suspend fun romanize(lines: List<Line>, lang: String?): Map<String, String>? = withContext(Dispatchers.IO) {
        val texts = lines.map { it.text }.filter { it.isNotBlank() }.distinct()
        val out = ConcurrentHashMap<String, String>()
        texts.filter { !CJK.containsMatchIn(it) && CYRILLIC.containsMatchIn(it) }.forEach { out[it] = cyrLatin(it) }
        val cjk = texts.filter { CJK.containsMatchIn(it) }
        if (cjk.isEmpty()) return@withContext out
        val sl = lang?.takeIf { CJK_LANG_PREFIX.containsMatchIn(it) } ?: "auto"
        for (tries in 0..3) {
            try {
                coroutineScope {
                    cjk.chunked(25).map { chunk -> async { askRomanization(chunk, sl, out) } }.awaitAll()
                }
                return@withContext out
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Romanización")
                if (tries == 3) return@withContext null
                delay(longArrayOf(3000, 10_000, 30_000)[tries])
            }
        }
        null
    }

    // Líneas separadas por « | », que sobrevive a la romanización; si un bloque no casa línea a línea, a mitades.
    private suspend fun askRomanization(part: List<String>, sl: String, out: MutableMap<String, String>) {
        val q = part.joinToString(" | ") { it.replace('|', ' ') }
        val body = get("https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=en&dt=rm&q=${enc(q)}") ?: throw IOException("404")
        val first = JSONArray(body).optJSONArray(0) ?: JSONArray()
        val joined = (0 until first.length()).joinToString("") { i -> first.optJSONArray(i)?.optString(3)?.takeIf { it != "null" }.orEmpty() }
        val res = joined.split(PIPE_SEP)
        if (res.size == part.size) {
            // Las comillas japonesas 「」 vuelven como ` y ': se dejan como comillas de verdad.
            part.forEachIndexed { i, t ->
                res[i].trim().takeIf { it.isNotEmpty() }?.let { out[t] = it.replace('`', '‘').replaceFirstChar(Char::lowercaseChar) }
            }
        } else if (part.size > 1) {
            askRomanization(part.subList(0, (part.size + 1) / 2), sl, out)
            askRomanization(part.subList((part.size + 1) / 2, part.size), sl, out)
        }
    }

    private fun cyrLatin(t: String) = buildString {
        for (c in t) {
            val l = c.lowercaseChar()
            val r = CYR[l]
            when {
                r == null -> append(c)
                c != l && r.isNotEmpty() -> append(r.replaceFirstChar(Char::uppercaseChar))
                else -> append(r)
            }
        }
    }

    // ---- Red ------------------------------------------------------------------------------------

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val httpClient9s: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(9, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .build()
    }

    /** El cuerpo, o null si es un 404. Otros errores lanzan IOException. Cancelable con la corrutina. */
    private suspend fun get(url: String, timeout: Int = 7000): String? {
        val client = when (timeout) {
            7000 -> httpClient
            9000 -> httpClient9s
            else -> httpClient.newBuilder()
                .connectTimeout(timeout.toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(timeout.toLong(), TimeUnit.MILLISECONDS)
                .build()
        }
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Oto (https://github.com/iaguito22/oto)")
            .build()
        val call = client.newCall(req)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { res ->
                            val code = res.code
                            if (code == 404) {
                                if (cont.isActive) cont.resume(null)
                                return
                            }
                            if (code !in 200..299) {
                                if (cont.isActive) cont.resumeWithException(IOException("HTTP $code"))
                                return
                            }
                            // lyricsplus manda gzip sin Content-Encoding: se mira la firma.
                            val bytes = res.body.bytes()
                            val raw = if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                                GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
                            } else bytes
                            if (cont.isActive) cont.resume(String(raw, Charsets.UTF_8))
                        }
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }
            })
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** LRCLIB a veces contesta 503 si se le pregunta seguido: un segundo y otra vez. */
    private suspend fun <T> retry(block: suspend () -> T): T = try {
        block()
    } catch (e: IOException) {
        if (e.message?.startsWith("HTTP 5") != true) throw e
        delay(1200)
        block()
    }

    /** «Ariana Grande, Nicki Minaj» → «Ariana Grande»: las webs de letras guardan al principal. */
    private fun firstArtist(a: String) = a.split(", ", " & ").first().trim()

    // Las tildes no cuentan: «Despechá» y «Despecha» son la misma. Solo las que se escriben encima de letras latinas o
    // cirílicas: en japonés quitar el dakuten cambiaría la letra.
    private val ACCENTS = Regex("[\\u0300-\\u036f]")
    private fun norm(t: String): String {
        val low = t.lowercase()
        val plain = if (low.all { it.code < 128 }) low
            else java.text.Normalizer.normalize(java.text.Normalizer.normalize(low, java.text.Normalizer.Form.NFD).replace(ACCENTS, ""), java.text.Normalizer.Form.NFC)
        return plain.filter { it.isLetterOrDigit() }
    }

    internal fun sameTrackTitle(requested: String, found: String): Boolean {
        val a=norm(cleanTitle(requested)); val b=norm(cleanTitle(found))
        return a.isNotEmpty() && a == b
    }
    internal fun sameTrackArtist(requested: String, found: String): Boolean {
        val a=norm(firstArtist(requested)); val b=norm(found)
        return a.isNotEmpty() && b.isNotEmpty() && (a.contains(b) || b.contains(a))
    }

    // «(Official Video)», «[Lyrics]»…: ninguna web de letras los tiene en el título.
    private val NOISE = Regex(
        """\s*[(\[][^)\]]*\b(official|video|audio|lyrics?|letra|visuali[sz]er|m/?v|hd|4k|remaster(ed)?|explicit)\b[^)\]]*[)\]]""",
        RegexOption.IGNORE_CASE,
    )

    // «(con Nicki Minaj)», «(feat. …)»: YouTube Music pone a los invitados en el título; las webs de letras, no.
    private val FEAT = Regex("""\s*[(\[](feat\.?|ft\.?|featuring|with|con)\s[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)

    internal fun cleanTitle(t: String) = t.replace(NOISE, "").replace(FEAT, "").trim().ifEmpty { t }

    /** Lo que se espera a lyricsplus cuando NetEase ya la tiene palabra a palabra, antes de enseñar esa mientras. */
    internal const val LP_EXTRA_MS = 2_500L
    private const val LP_SAME_MS = 3_000L
    private const val LP_NEAR_MS = 10_000L
    /** Lo que se espera a LRCLIB cuando ya hay letra palabra a palabra: suele contestar en menos de uno. */
    private const val ALIGN_WAIT_MS = 4_000L
}
