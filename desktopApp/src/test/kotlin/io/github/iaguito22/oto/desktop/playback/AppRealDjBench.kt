package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.dj.ArtistInfo
import io.github.iaguito22.oto.dj.AudioAnalysisCache
import io.github.iaguito22.oto.dj.AudioAnalyzer
import io.github.iaguito22.oto.dj.AudioMetrics
import io.github.iaguito22.oto.dj.Catalog
import io.github.iaguito22.oto.dj.ChorusSafety
import io.github.iaguito22.oto.dj.Dj
import io.github.iaguito22.oto.dj.DjBridgeRenderer
import io.github.iaguito22.oto.dj.StemDeadline
import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.DjCrossfadeFallback
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjSelectionContext
import io.github.iaguito22.oto.dj.DjTempoMatch
import io.github.iaguito22.oto.dj.DjTransitionPlan
import io.github.iaguito22.oto.dj.GenreStore
import io.github.iaguito22.oto.dj.Memory
import io.github.iaguito22.oto.dj.Profile
import io.github.iaguito22.oto.dj.SongSection
import io.github.iaguito22.oto.dj.SongSections
import io.github.iaguito22.oto.dj.Track
import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.dj.stems.StemDiskCache
import io.github.iaguito22.oto.dj.stems.StemModelManager
import io.github.iaguito22.oto.dj.stems.StemTiming
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * Banco «modo app real» del DJ (16/12). No hay parejas elegidas a mano: cada transición sale de una sesión del DJ
 * ([Dj] en [DjMode.Club], el DJ unificado, con su selector [io.github.iaguito22.oto.dj.DjClubSelector]) que arranca
 * en una semilla, como al darle al play en el móvil. Simula el reloj del móvil (Nothing Phone (2)) con las mismas reglas
 * que `PlaybackService` y `Crossfade`:
 *
 * - La biblioteca solo tiene análisis v8 de una parte (`conocidas.json`); el resto se descubre en la sesión: la siguiente
 *   se baja entera y se analiza entera; las candidatas del selector, solo su primer MiB (`prefetchDjShortlist`), una a
 *   la vez, con tope de 6 por canción (wifi) y nunca mientras se prepara un puente.
 * - El plan cuenta con stems si los de ese plan llegan a su propio pre-roll, contando lo que ya está en la caché en disco
 *   (`StemDeadline`).
 * - Stems de la mezcla siguiente por adelantado (`lookaheadStems`): con el puente de la que suena hecho, se planea la
 *   siguiente → la de después (bajándola y analizándola si falta) y se separan sus ventanas; la de después queda fija para
 *   el selector. Un puente de otra pareja la para; el de la misma, con los mismos tramos, espera lo que le falte.
 *   El puente de la siguiente (ya bloqueada en el slot 01) empieza a prepararse en cuanto hay plan (`earlyLockedStems`);
 *   si no, en las ventanas de 22/14 s. Plazo de los stems: hasta el pre-roll menos 8 s; si la estimación no cabe, ni se
 *   intenta; si se pasa, se queda sin la parte que no llegó. Caché LRU en disco por canción y ventana (`StemDiskCache`).
 * - Si el plan cambia (llega el análisis entero) y quedan 6 s o más, se rehace el puente; si el nuevo llega tarde, sigue
 *   el de antes.
 *
 * El render del WAV usa el plan y los stems que habrían llegado en el móvil (los stems de verdad se separan en el PC sin
 * plazo; el modelo es el mismo). Escribe `traza.json` con lo que pasó en cada transición.
 *
 * Variables: `OTO_APP_DATA` (carpeta con `biblioteca.json`, `conocidas.json`, `semillas.json`, `dj-genres.json`,
 * `letras/`), `OTO_APP_OUT`, `OTO_LISTEN_STEMS` (modelo), `OTO_APP_SESSIONS` (sesiones, 3), `OTO_APP_STEPS` (transiciones
 * por sesión, 5), `OTO_APP_MS_PER_CHUNK` (coste real por trozo en el móvil; 10 117 ms, medido en el Nothing).
 */
object AppRealDjBench {
    internal suspend fun loadLyrics(store: LyricsStore, ids: Collection<String>): (String) -> Lyrics? {
        // La caché de la app retiene 64 letras. Guardar cada lectura al momento para
        // que el orden del catálogo del banco no decida qué canciones tienen letra.
        val aligned = ids.associateWith { id ->
            store.cached(id)
            store.peekAligned(id)
        }
        return aligned::get
    }

    // ---- Supuestos del móvil (Nothing Phone (2), wifi). Los que no están medidos se dicen en `traza.json`. ----
    private const val TICK_MS = 500L
    private const val WHOLE_DOWNLOAD_MS = 3_000L
    private const val HEAD_DOWNLOAD_MS = 1_000L
    private const val PREFETCH_DELAY_MS = 4_000L
    private const val HEAD_BYTES = 1L shl 20
    private const val DECODE_MS = 2_000L
    private const val DSP_MS = 4_000L
    private const val NEXT_UP_COUNT = 3
    private const val SHORTLIST_BUDGET = 6
    private const val FADE_MS = 10_000L

    // ---- Constantes de `Crossfade` ----
    private const val RENDER_RESERVE_MS = 8_000L
    private const val PREPARE_AHEAD_MS = 22_000L
    private const val FORCE_PREPARE_AHEAD_MS = 14_000L
    private const val MIN_PREPARE_LEFT_MS = 1_100L
    private const val RERENDER_MIN_LEFT_MS = 6_000L
    private const val SWITCH_MARGIN_MS = 250L
    private const val STEM_MAX_LEAD_MS = 150_000L
    private const val ROLL_MS = 6_000L

    /** Análisis en el móvil: 7,5 % de lo analizado más 1 s (Beat This 1,55 s por 30 s con 2 hilos, más decodificar). */
    private fun phoneAnalysisMs(audioMs: Long) = 1_000L + audioMs * 75L / 1_000L

    private class Song(val id: String, val title: String, val artist: String, val file: File, var durMs: Long)

    private class Job(
        val startT: Long,
        val endT: Long,
        val spec: DjBridgeSpec,
        val wantsStems: Boolean,
        val stemsA: Boolean,
        val stemsB: Boolean,
        val outcome: String,
        val cacheHits: Int,
        val chunks: Int,
    )

    private class Prepared(val job: Job, val readyT: Long)

    @JvmStatic
    fun main(args: Array<String>): Unit = runBlocking {
        fun env(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }
        val data = File(env("OTO_APP_DATA")!!)
        val out = File(env("OTO_APP_OUT")!!).apply { mkdirs() }
        val sessions = env("OTO_APP_SESSIONS")?.toInt() ?: 3
        val steps = env("OTO_APP_STEPS")?.toInt() ?: 5
        val phoneMsPerChunk = env("OTO_APP_MS_PER_CHUNK")?.toLong() ?: 10_117L
        OtoDirs.init(File(out, "perfil/files"), File(out, "perfil/cache"))
        DesktopOnnxBeatModel.install { }
        val separator = env("OTO_LISTEN_STEMS")?.let { DesktopOnnxStemSeparator(StemModelManager(File(it))) }?.takeIf { it.isAvailable }
        separator?.separate(FloatArray(44_100 * 2 * 4), 44_100, null, 120_000L)

        val lib = JSONObject(File(data, "biblioteca.json").readText())
        val songs = LinkedHashMap<String, Song>()
        for (id in lib.keys()) {
            val o = lib.getJSONObject(id)
            val f = File(o.getString("audio"))
            if (!f.isFile) continue
            songs[id] = Song(id, o.getString("title"), o.getString("artist"), f, o.optLong("dur", 0L))
        }
        val known = JSONObject(File(data, "conocidas.json").readText())
        val seeds = JSONArray(File(data, "semillas.json").readText()).let { a -> (0 until a.length()).map { a.getString(it) } }
        val store = LyricsStore(File(data, "letras"))
        val lookup = loadLyrics(store, songs.keys)
        fun lyricsOf(id: String) = lookup(id) as? Lyrics.Synced
        fun sections(id: String): List<SongSection> = lyricsOf(id)?.let { SongSections.of(it.lines) }.orEmpty()

        // Análisis con el código actual: entero (la siguiente) o del primer MiB (candidatas). Se guardan para repetir.
        val fullDir = File(data, "analisis-actual").apply { mkdirs() }
        val headDir = File(data, "cabeza").apply { mkdirs() }
        fun analyzeFile(f: File, id: String): AudioMetrics {
            val session = AudioAnalyzer.Session(id, 48_000, 2)
            DesktopBeat.analyze(file = f, cancelled = { false }, onChunk = { s, n -> session.feedSamples(s, n) })
            return session.finish()
        }
        fun full(id: String): AudioMetrics {
            val f = File(fullDir, "$id.json")
            if (f.isFile) return AudioMetrics.fromJson(JSONObject(f.readText()))!!
            val m = analyzeFile(songs.getValue(id).file, id)
            f.writeText(m.toJson().toString())
            return m
        }
        fun knownMetrics(id: String): AudioMetrics? = known.optString(id).takeIf { it.isNotEmpty() }
            ?.let { AudioMetrics.fromJson(JSONObject(File(it).readText())) }
        fun durOf(id: String): Long {
            val s = songs.getValue(id)
            if (s.durMs <= 0L) s.durMs = (knownMetrics(id) ?: full(id)).durationMs
            return s.durMs
        }
        fun headMs(id: String): Long = (durOf(id) * HEAD_BYTES.toDouble() / songs.getValue(id).file.length()).roundToLong().coerceAtMost(durOf(id))
        fun head(id: String): AudioMetrics {
            val f = File(headDir, "$id.json")
            if (f.isFile) return AudioMetrics.fromJson(JSONObject(f.readText()))!!
            val src = songs.getValue(id).file
            val tmp = File(out, "cabeza-$id.${src.extension}")
            src.inputStream().use { i -> tmp.outputStream().use { o -> o.write(i.readNBytes(HEAD_BYTES.toInt())) } }
            val m = analyzeFile(tmp, id).asPartOf(durOf(id))
            tmp.delete()
            f.writeText(m.toJson().toString())
            return m
        }

        val profileSongs = songs.values.map { Heard(it.id, it.title, it.artist.substringBefore(", "), null, it.artist.substringBefore(", ")) }
        val catalog = object : Catalog {
            override suspend fun artist(id: String): ArtistInfo? = null
            override suspend fun songs(info: ArtistInfo): List<Track> = emptyList()
            override suspend fun radio(id: String): List<Track> = emptyList()
            override suspend fun find(name: String): String? = null
        }
        fun track(id: String): Track = songs.getValue(id).let {
            val a = it.artist.substringBefore(", ")
            Track(it.id, it.title, listOf(a), listOf(a), seconds = (it.durMs / 1000L).toInt().takeIf { s -> s > 0 })
        }
        val diskCacheKeys = HashSet<String>()
        val trace = JSONArray()
        val tsv = File(out, "transiciones.tsv")
        tsv.writeText("archivo\tsesion\tpaso\tA\tB\testilo\tA_sale_ms\tB_entra_ms\tdur_ms\tstems_plan\tstems\tdetalle\n")
        fun gain(m: AudioMetrics): Float {
            val lufs = m.integratedLufs.takeIf { it.isFinite() && it > -14.0 } ?: return 1f
            return 10.0.pow(-(lufs + 14.0) / 20.0).toFloat().coerceIn(0.25f, 1f)
        }

        val firstSession = System.getenv("OTO_APP_FIRST_SESSION")?.toInt() ?: 0
        for (s in firstSession until sessions) {
            val seedId = seeds[s % seeds.size]
            val dev = AudioAnalysisCache(file = null)
            for (id in known.keys()) if (id in songs) knownMetrics(id)?.let { dev.put(it) }
            val profile = Profile(listOf(LocalPlaylist("biblioteca", "Biblioteca", profileSongs)), emptyList(), emptyList(), emptyList(), 1797159600000L, ZoneId.of("Europe/Madrid"))
            val genres = GenreStore(File(data, "dj-genres.json"), songLookup = { _, _ -> null }, artistLookup = { null })
            genres.fill(profile, max = 0) // solo cargarlos
            val djLog = ArrayList<String>()
            val dj = Dj(profile, catalog, Memory(null), CoroutineScope(coroutineContext), Random(1_000 + s), mode = DjMode.Club,
                log = { djLog += it }, genreOf = { genres.genreOf(it, profile) }, analysisCache = dev, lyricsPeek = lookup)
            val recent = ArrayList<DjBridgeStyle>()
            var msPerChunk: Long? = null
            var cur = dj.startFrom(track(seedId))!!
            var p0 = 0L
            // La semilla suena desde 0 y se analiza entera mientras suena (si el móvil no la tenía).
            var aWholeAt = if (dev.get(cur.id)?.isCurrentWhole == true) -1L else WHOLE_DOWNLOAD_MS + phoneAnalysisMs(durOf(cur.id))
            val selLog = ArrayList<String>()
            var shortlist: List<String> = emptyList()
            // Separación adelantada (`lookaheadStems`): pareja, claves, fin de A y de todo (tiempo absoluto de la sesión).
            var stepAbs = 0L
            var laPair: Pair<String, String>? = null
            var laKeys: Pair<String, String?>? = null
            var laAEnd = 0L
            var laEnd = 0L
            var laADone = true
            var laDone = true
            var laLog: String? = null
            var pinned: String? = null

            suspend fun syncQueue(next: String?) {
                dj.selectionContext = DjSelectionContext(fadeMs = FADE_MS, stems = separator != null, recentStyles = recent.toList())
                dj.prepareNextUp(NEXT_UP_COUNT)
                dj.lockBridge(next)
                val protect = setOfNotNull(cur.id, next, pinned?.takeIf { dj.nextUp().getOrNull(1)?.track?.id == it })
                shortlist = dj.selectionShortlist(protect).map { it.id }
                var swapped = false
                for (round in 0..Dj.MAX_TEMPO_SWAPS) {
                    val swap = dj.retuneUpcomingTempo(NEXT_UP_COUNT, protect = protect) { selLog += it } ?: break
                    selLog += swap.describe()
                    swapped = true
                }
                if (swapped) shortlist = dj.selectionShortlist(protect).map { it.id }
            }
            // `analyzeSeedHead` (PlaybackService): sin análisis de la semilla, su principio (lo que ya bajó el reproductor)
            // se analiza antes de que el DJ elija la siguiente. Sin esto, la primera pareja sale a ciegas.
            val seedHeadNote = if (System.getenv("OTO_APP_SEED_HEAD") != "0" && dev.tempoProfile(cur.id) == null) {
                val m = head(cur.id)
                dev.put(m)
                "semilla sin análisis: su principio (${m.analyzedMs / 1000} s) analizado antes de elegir la siguiente " +
                    "(${"%.0f".format(m.bpm ?: 0.0)} BPM)"
            } else null
            dj.prepareNextUp(NEXT_UP_COUNT)

            for (k in 0 until steps) {
                val b = dj.nextUp().firstOrNull()?.track ?: break
                val events = JSONArray()
                fun ev(t: Long, what: String) { events.put("${"%6.1f".format(t / 1000.0)} s · $what") }
                selLog.clear()
                syncQueue(b.id)
                selLog.forEach { ev(0, "selector: $it") }
                if (k == 0) seedHeadNote?.let { ev(0, it) }
                val durA = durOf(cur.id)
                val durB = durOf(b.id)
                val bKnownAtStart = dev.get(b.id)
                ev(0, "suena A «${cur.title}» desde ${p0 / 1000} s; siguiente B «${b.title}»: " + when {
                    bKnownAtStart == null -> "sin análisis"
                    bKnownAtStart.isCurrentWhole -> "análisis v8 entero ya en el móvil"
                    else -> "solo el principio analizado (${bKnownAtStart.analyzedMs / 1000} s de ${bKnownAtStart.durationMs / 1000})"
                })
                // Trabajos de análisis del móvil (un hilo): A entera si es la semilla y faltaba, luego B entera.
                var analysisFree = 0L
                val pending = ArrayList<Triple<Long, String, () -> Unit>>()
                if (aWholeAt >= 0L) {
                    val aId = cur.id
                    pending += Triple(aWholeAt, "análisis entero de A") { dev.put(full(aId)) }
                    analysisFree = aWholeAt
                }
                aWholeAt = -1L
                val bWholeAt = if (dev.get(b.id)?.isCurrentWhole == true) 0L else max(analysisFree, WHOLE_DOWNLOAD_MS) + phoneAnalysisMs(durB)
                if (bWholeAt > 0L) pending += Triple(bWholeAt, "análisis entero de B") { dev.put(full(b.id)) }
                val wholeNextDone = bWholeAt
                var job: Job? = null
                var staleRestarts = 0
                var prepared: Prepared? = null
                val jobs = ArrayList<Job>()
                var scoutTarget: String? = null
                var scoutLeft = 0L
                var scouts = 0
                val tried = HashSet<String>()
                val planMemo = HashMap<String, DjTransitionPlan>()
                var firstPlan: DjBridgeSpec? = null
                var t = 0L
                var mixT = -1L
                var lastPlan: DjTransitionPlan? = null
                var stemsOkAtPlan = false
                while (true) {
                    val pos = p0 + t
                    // 1. Trabajos acabados.
                    val done = pending.filter { it.first <= t }
                    for (d in done) {
                        pending.remove(d); d.third(); ev(d.first, d.second)
                        selLog.clear(); syncQueue(b.id); selLog.forEach { ev(t, "selector: $it") }
                    }
                    if (scoutTarget != null && scoutLeft <= 0L) {
                        val id = scoutTarget!!
                        val m = head(id)
                        if (dev.get(id).let { it == null || it.analyzedMs < m.analyzedMs }) dev.put(m)
                        ev(t, "candidata analizada por adelantado (primer MiB, ${m.analyzedMs / 1000} s): «${songs.getValue(id).title}» ${"%.0f".format(m.bpm ?: 0.0)} BPM")
                        scoutTarget = null
                        selLog.clear(); syncQueue(b.id); selLog.forEach { ev(t, "selector: $it") }
                    }
                    job?.let { j ->
                        if (j.endT <= t) {
                            job = null
                            val old = prepared
                            if (!ChorusSafety.allows(j.spec, sections(cur.id), sections(b.id))) {
                                ev(t, "puente descartado tras renderizar: estribillo protegido")
                            } else if (old != null && j.spec.preRollStartMs - pos < RERENDER_MIN_LEFT_MS / 2) {
                                ev(t, "el puente nuevo (${j.spec.style.id}) llega tarde: sigue el de antes (${old.job.spec.style.id})")
                            } else {
                                prepared = Prepared(j, t)
                                ev(t, "puente listo: ${j.spec.style.id} «${j.spec.label}» · ${j.outcome}")
                            }
                        }
                    }
                    // 2. Plan (como `djMixPlanFor`).
                    val ma = dev.get(cur.id)
                    val mb = dev.get(b.id)
                    // Como `Crossfade.hasStemWork`: un puente en marcha de un estilo con `useStems`, o uno preparado cuyo plan los pedía
                    // (aunque no llegaran), mantienen el plan con stems hasta su salida.
                    val stemWork = job?.let { it.wantsStems && it.spec.useStems && pos < it.spec.cueOutStartMs } == true ||
                        prepared?.job?.spec?.let { it.useStems && pos < it.cueOutStartMs } == true
                    // Como `djMixPlanFor`: con el modelo, el plan cuenta con stems; `StemDeadline` decide con su plazo y la caché.
                    val stemsOk = separator != null
                    val plan = if (ma != null && mb != null) {
                        // Como `withStemDeadline` de `PlaybackService`: si los stems no llegarían a su pre-roll, plan sin ellos.
                        StemDeadline.plan(
                            stemsOk = stemsOk, stemWorkInProgress = stemWork, positionMs = pos, msPerChunk = msPerChunk,
                            fallbackMsPerChunk = StemTiming.ANDROID_FALLBACK_MS_PER_CHUNK, reserveMs = RENDER_RESERVE_MS,
                            estimateMs = { sp, perChunk ->
                                val (wA, wB) = DjBridgeRenderer.transitionStemWindows(sp)
                                val cA = if (StemDiskCache.windowKey(cur.id, wA.first, wA.last) in diskCacheKeys) 0 else StemTiming.chunksFor(wA.last - wA.first)
                                val cB = if (wB == null || StemDiskCache.windowKey(b.id, wB.first, wB.last) in diskCacheKeys) 0 else StemTiming.chunksFor(wB.last - wB.first)
                                (cA + cB) * perChunk
                            },
                        ) { stems ->
                            val key = "${System.identityHashCode(ma)}|${System.identityHashCode(mb)}|$stems|${recent.joinToString()}"
                            planMemo.getOrPut(key) {
                                dj.prepareTransitionPlan(
                                    outgoing = cur, incoming = b, outgoingDurationMs = durA, configuredFadeMs = FADE_MS,
                                    outgoingVocals = sections(cur.id), incomingVocals = sections(b.id), autoLength = true,
                                    incomingDurationMs = durB, outgoingLyrics = lyricsOf(cur.id), incomingLyrics = lyricsOf(b.id),
                                    recentStyles = recent.toList(), stemsAvailable = stems,
                                )().also { p ->
                                    ev(t, "plan: ${p.bridgeSpec?.let { "${it.style.id} «${it.label}», A sale a ${it.cueOutStartMs / 1000.0} s, cruce ${it.transitionDurationMs / 1000.0} s" } ?: "sin puente (${p.style})"}" +
                                        " · stems ${if (stems) "sí" else if (stemsOk) "no (no llegarían a su pre-roll)" else "no (no darían tiempo)"} · ${p.bridgeSpec?.reason.orEmpty()}")
                                }
                            }
                        }
                    } else null
                    if (plan != null) { lastPlan = plan; stemsOkAtPlan = stemsOk && plan.bridgeSpec?.useStems != false }
                    val spec = plan?.bridgeSpec?.takeIf {
                        (if (it.style == DjBridgeStyle.OutroTail) it.cueOutEndMs == durA else it.cueOutEndMs <= durA) &&
                            ChorusSafety.allows(it, sections(cur.id), sections(b.id))
                    }
                    if (spec != null && firstPlan == null) firstPlan = spec
                    // 3. ¿Empieza ya la mezcla?
                    val mixAt = prepared?.job?.spec?.preRollStartMs ?: spec?.preRollStartMs
                        ?: (DjCrossfadeFallback.window(durA, durA, FADE_MS, sections(cur.id))?.startMs ?: (durA - FADE_MS))
                    if (pos >= mixAt - SWITCH_MARGIN_MS || pos >= durA) { mixT = t; break }
                    // 4. Puente (como `Crossfade`). Uno con stems a medias y un plan que ya no es el de ahora se para y se
                    // rehace (`restartStaleStemRender`).
                    val running = job
                    var restarted = false
                    if (spec != null && running != null && running.wantsStems && running.spec.useStems &&
                        materiallyDifferent(running.spec, spec) && spec.preRollStartMs - pos >= RERENDER_MIN_LEFT_MS && staleRestarts < 2
                    ) {
                        staleRestarts++
                        ev(t, "el plan cambió mientras se preparaba (${running.spec.style.id}, A salía a ${running.spec.cueOutStartMs / 1000} s → " +
                            "${spec.style.id}, ${spec.cueOutStartMs / 1000} s): se para y se rehace")
                        jobs.remove(running)
                        job = null
                        restarted = true
                    }
                    // Tras pararlo, el nuevo empieza en el paso siguiente: su plan se rehace ya sin el trabajo parado
                    // (si no, `StemDeadline` lo daba por «stems en marcha» y pedía stems que ya no llegaban).
                    if (spec != null && t >= WHOLE_DOWNLOAD_MS && job == null && !restarted) {
                        val left = spec.preRollStartMs - pos
                        val wants = separator != null && DjBridgeRenderer.wantsStems(spec)
                        val analysed = ma!!.isCurrentWhole && mb!!.isCurrentWhole
                        val (wA, wB) = DjBridgeRenderer.transitionStemWindows(spec)
                        val keyA = StemDiskCache.windowKey(cur.id, wA.first, wA.last)
                        val keyB = wB?.let { StemDiskCache.windowKey(b.id, it.first, it.last) }
                        val chunksA = if (keyA in diskCacheKeys) 0 else StemTiming.chunksFor(wA.last - wA.first)
                        val chunksB = if (wB == null || keyB in diskCacheKeys) 0 else StemTiming.chunksFor(wB.last - wB.first)
                        val stemLead = if (!wants) 0L else ((chunksA + chunksB) * (msPerChunk ?: StemTiming.ANDROID_FALLBACK_MS_PER_CHUNK)).let { est ->
                            if (est <= 0L) 0L else (est * 6 / 5 + RENDER_RESERVE_MS + 10_000L).coerceAtMost(STEM_MAX_LEAD_MS)
                        }
                        val early = wants && dj.isBridgeLocked(b.id)
                        val inWindow = left >= MIN_PREPARE_LEFT_MS && (analysed || early ||
                            (left <= max(PREPARE_AHEAD_MS, stemLead) && (mb!!.isCurrentWhole || left <= max(FORCE_PREPARE_AHEAD_MS, stemLead))))
                        val p = prepared
                        val stale = p != null && min(left, p.job.spec.preRollStartMs - pos) >= RERENDER_MIN_LEFT_MS && materiallyDifferent(p.job.spec, spec)
                        if ((p == null || stale) && inWindow) {
                            if (stale) ev(t, "el plan cambió (${p!!.job.spec.style.id} → ${spec.style.id}): se rehace el puente")
                            val decodeEnd = t + DECODE_MS
                            var stemsT = 0L
                            var sA = false
                            var sB = false
                            val hits = (if (keyA in diskCacheKeys) 1 else 0) + (if (keyB != null && keyB in diskCacheKeys) 1 else 0)
                            val outcome: String
                            // La adelantada de esta misma pareja y tramos sigue; el puente espera lo que le falte. Otra se para
                            // (lo que ya separó de A se queda en la caché).
                            val nowAbs = stepAbs + t
                            val sameLa = !laDone && laPair == cur.id to b.id && laKeys == (keyA to keyB)
                            if (!laDone && !sameLa) {
                                ev(t, "stems adelantados: se paran (empieza el puente de esta pareja)")
                                laADone = true; laDone = true; laPair = null
                            }
                            if (wants) {
                                val budget = StemTiming.budgetMs(spec.preRollStartMs - (p0 + decodeEnd), RENDER_RESERVE_MS)
                                val estimate = msPerChunk?.let { (chunksA + chunksB) * it }
                                val costA = if (sameLa) (if (laADone) 0L else (laAEnd - nowAbs - DECODE_MS).coerceAtLeast(0L)) else chunksA * phoneMsPerChunk
                                val costB = if (sameLa) ((laEnd - nowAbs - DECODE_MS).coerceAtLeast(0L) - costA).coerceAtLeast(0L) else chunksB * phoneMsPerChunk
                                if (estimate != null && estimate > budget) {
                                    outcome = "stems no llegan (estimados ${estimate / 1000} s, quedan ${budget / 1000} s): sin stems, recorte por EQ"
                                } else if (costA > budget) {
                                    stemsT = budget
                                    outcome = "stems sin llegar en ${budget / 1000} s (A pedía ${costA / 1000} s): sin stems, recorte por EQ"
                                    if (chunksA > 0) msPerChunk = phoneMsPerChunk
                                } else if (wB != null && costA + costB > budget) {
                                    stemsT = budget; sA = true
                                    diskCacheKeys += keyA
                                    outcome = "stems de A a tiempo, los de B no (${(costA + costB) / 1000} s de ${budget / 1000} s)"
                                    msPerChunk = phoneMsPerChunk
                                } else {
                                    stemsT = costA + costB; sA = true; sB = wB != null
                                    diskCacheKeys += keyA; keyB?.let { diskCacheKeys += it }
                                    if (chunksA + chunksB > 0) msPerChunk = phoneMsPerChunk
                                    outcome = "stems a tiempo: ${chunksA + chunksB} trozos en ${stemsT / 1000} s (plazo ${budget / 1000} s)" +
                                        (if (hits > 0) ", $hits ventana(s) de la caché en disco" else "")
                                }
                            } else outcome = if (separator == null) "sin modelo de stems" else "el estilo no pide stems"
                            val j = Job(t, decodeEnd + stemsT + DSP_MS, spec, wants, sA, sB, outcome, hits, chunksA + chunksB)
                            job = j; jobs += j
                            ev(t, "empieza a prepararse el puente ${spec.style.id} (faltan ${left / 1000} s para el pre-roll" +
                                (if (early) ", siguiente bloqueada en el slot 01" else "") + "): listo a los ${j.endT / 1000} s")
                        }
                    }
                    // 4b. Stems de la mezcla siguiente por adelantado: con el puente de esta hecho y nada preparándose.
                    run {
                        val nowAbs = stepAbs + t
                        if (!laADone && nowAbs >= laAEnd) { laKeys?.first?.let { diskCacheKeys += it }; laADone = true }
                        if (!laDone && nowAbs >= laEnd) {
                            laKeys?.second?.let { diskCacheKeys += it }
                            laDone = true
                            msPerChunk = phoneMsPerChunk
                            ev(t, "stems adelantados ${laLog}: listos")
                        }
                        val b2 = dj.nextUp().getOrNull(1)?.track
                        if (separator != null && b2 != null && b2.id in songs && job == null && prepared != null && t >= wholeNextDone &&
                            pending.isEmpty() && laDone && laPair != (b.id to b2.id)
                        ) {
                            laPair = b.id to b2.id
                            var lead = 0L
                            if (dev.get(b2.id)?.isCurrentWhole != true) {
                                lead = WHOLE_DOWNLOAD_MS + phoneAnalysisMs(durOf(b2.id))
                                dev.put(full(b2.id))
                            }
                            val predicted = (recent + prepared!!.job.spec.style).takeLast(4)
                            val p2 = dj.prepareTransitionPlan(
                                outgoing = b, incoming = b2, outgoingDurationMs = durB, configuredFadeMs = FADE_MS,
                                outgoingVocals = sections(b.id), incomingVocals = sections(b2.id), autoLength = true,
                                incomingDurationMs = durOf(b2.id), outgoingLyrics = lyricsOf(b.id), incomingLyrics = lyricsOf(b2.id),
                                recentStyles = predicted, stemsAvailable = true,
                            )()
                            val sp = p2.bridgeSpec
                            if (sp != null && DjBridgeRenderer.wantsStems(sp)) {
                                val (wA2, wB2) = DjBridgeRenderer.transitionStemWindows(sp)
                                val k2 = DjBridgeRenderer.transitionStemCacheKeys(sp, b.id, b2.id)
                                val cA = if (k2.first in diskCacheKeys) 0 else StemTiming.chunksFor(wA2.last - wA2.first)
                                val cB = if (wB2 == null || k2.second in diskCacheKeys) 0 else StemTiming.chunksFor(wB2.last - wB2.first)
                                laKeys = k2
                                pinned = b2.id
                                laAEnd = nowAbs + lead + DECODE_MS + cA * phoneMsPerChunk
                                laEnd = laAEnd + cB * phoneMsPerChunk
                                laADone = false; laDone = false
                                laLog = "«${b.title}» → «${b2.title}» (${sp.style.id}, ${cA + cB} trozos)"
                                ev(t, "stems adelantados $laLog: empiezan" + (if (lead > 0L) ", antes baja y analiza la de después" else "") +
                                    ", listos a los ${(laEnd - stepAbs) / 1000} s de esta canción")
                            } else ev(t, "stems adelantados «${b.title}» → «${b2.title}»: el plan (${sp?.style?.id ?: p2.style}) no los pide")
                        }
                    }
                    // 5. Candidatas del selector: después de la siguiente entera y nunca mientras se prepara un puente.
                    if (scoutTarget == null && t >= wholeNextDone && job == null && scouts < SHORTLIST_BUDGET) {
                        val queued = (listOf(cur.id) + dj.nextUp().map { it.track.id }).toSet()
                        val target = shortlist.firstOrNull { id ->
                            id in songs && id !in queued && id !in tried &&
                                !(dev.get(id)?.let { it.analysisVersion >= AudioMetrics.VERSION } ?: (dev.tempoProfile(id) != null))
                        }
                        if (target != null) {
                            tried += target; scouts++; scoutTarget = target
                            scoutLeft = PREFETCH_DELAY_MS + HEAD_DOWNLOAD_MS + phoneAnalysisMs(headMs(target))
                            ev(t, "baja el principio de la candidata «${songs.getValue(target).title}» para analizarla")
                        }
                    }
                    if (scoutTarget != null && job == null) scoutLeft -= TICK_MS
                    t += TICK_MS
                }
                // La mezcla: con el puente preparado o, si no llegó, el fundido de respaldo.
                val used = prepared?.job
                val ma = dev.get(cur.id) ?: full(cur.id)
                val mb = dev.get(b.id) ?: full(b.id)
                val name = "s${s + 1}-${k + 1}_${cur.id}_${b.id}.wav"
                val entry = JSONObject().put("archivo", name).put("sesion", s + 1).put("paso", k + 1)
                    .put("A", cur.id).put("B", b.id).put("tituloA", cur.title).put("artistaA", cur.artist)
                    .put("tituloB", b.title).put("artistaB", b.artist)
                    .put("B_al_empezar_A", bKnownAtStart?.let { if (it.isCurrentWhole) "entero" else "principio" } ?: "sin análisis")
                    .put("candidatas_analizadas", scouts).put("puentes_preparados", jobs.size)
                var handoff: Long
                if (used == null) {
                    ev(mixT, "no hay puente a tiempo: fundido de respaldo")
                    val window = DjCrossfadeFallback.window(durA, durA, FADE_MS, sections(cur.id))
                    val startMs = window?.startMs ?: (durA - FADE_MS)
                    val fadeMs = (window?.durationMs ?: FADE_MS).coerceAtMost(durA - startMs - 240L).coerceAtLeast(250L)
                    val aFrom = (startMs - ROLL_MS).coerceAtLeast(0L)
                    val sAs = DesktopSliceDecoder.decodeWindow(songs.getValue(cur.id).file, aFrom, durA)!!
                    val sBs = DesktopSliceDecoder.decodeWindow(songs.getValue(b.id).file, 0L, fadeMs + ROLL_MS + 4_000L)!!
                    val pre = ((startMs - aFrom) * sAs.sampleRate / 1_000L).toInt()
                    val fade = (fadeMs * sAs.sampleRate / 1_000L).toInt().coerceAtLeast(1)
                    val total = pre + sBs.stereoPcm.size / 2
                    val gA = gain(ma); val gB = gain(mb)
                    val pcm = FloatArray(total * 2)
                    for (i in 0 until total) for (c in 0..1) {
                        val aS = sAs.stereoPcm.getOrElse(i * 2 + c) { 0f } * gA
                        val bS = if (i >= pre) sBs.stereoPcm[(i - pre) * 2 + c] * gB else 0f
                        val ang = ((i - pre).toFloat() / fade).coerceIn(0f, 1f) * (Math.PI.toFloat() / 2f)
                        pcm[i * 2 + c] = when { i < pre -> aS; i < pre + fade -> aS * kotlin.math.cos(ang) + bS * kotlin.math.sin(ang); else -> bS }
                    }
                    writeWav16(File(out, name), pcm, sAs.sampleRate)
                    handoff = fadeMs + 4_000L
                    entry.put("estilo", "Fundido de respaldo").put("stems", "no")
                    tsv.appendText("$name\t${s + 1}\t${k + 1}\t${cur.id}\t${b.id}\tFundido de respaldo\t$startMs\t0\t$fadeMs\tno\tno\tsin puente a tiempo\n")
                    recent += DjBridgeStyle.SmartFade
                } else {
                    val raw = used.spec
                    val preRoll = min(raw.preRollMs, ROLL_MS)
                    val spec = raw.copy(preRollMs = preRoll, preRollStartMs = raw.preRollStartMs + (raw.preRollMs - preRoll), postRollMs = min(raw.postRollMs, ROLL_MS))
                    val aCross = max(spec.transitionDurationMs, (spec.transitionDurationMs * spec.outgoingTempoRatio).roundToLong())
                    val aFrom = minOf(spec.preRollStartMs - 600L, if (spec.loopCellStartMs >= 0L) spec.loopCellStartMs - 600L else spec.preRollStartMs).coerceAtLeast(0L)
                    val aTo = (maxOf(spec.cueOutEndMs, spec.cueOutStartMs + aCross, if (spec.loopCellStartMs >= 0L) spec.loopCellStartMs + spec.loopCellMs else 0L) +
                        spec.brakeDurationMs + 1_600L).coerceAtMost(durA)
                    val bCross = (spec.transitionDurationMs * spec.tempoMatchRatio).roundToLong()
                    val bFrom = (min(spec.entryInMs, spec.lyricLoop?.inPhraseStartMs ?: spec.entryInMs) - 3_200L).coerceAtLeast(0L)
                    val bGlide = DjTempoMatch.returnGlideSourceMs(spec.bpmA * spec.outgoingTempoRatio, spec.tempoMatchRatio)
                    val bTo = max(spec.dryBResumeMs + 3_500L, spec.entryInMs + bCross + bGlide + spec.postRollMs + 4_500L).coerceAtMost(durB)
                    val sliceA = DesktopSliceDecoder.decodeWindow(songs.getValue(cur.id).file, aFrom, aTo)!!
                    val sliceB = DesktopSliceDecoder.decodeWindow(songs.getValue(b.id).file, bFrom, bTo)!!
                    var stems: Pair<SeparatedStems?, SeparatedStems?> = null to null
                    if ((used.stemsA || used.stemsB) && separator != null) {
                        stems = DjBridgeRenderer.separateTransitionStems(
                            spec = spec, sliceA = sliceA.stereoPcm, sliceAOriginMs = sliceA.originMs,
                            sliceB = sliceB.stereoPcm, sliceBOriginMs = sliceB.originMs, sampleRate = sliceA.sampleRate,
                            separator = separator, cacheKeyBase = "app_${cur.id}_${b.id}", timeoutMs = 600_000L,
                        )
                        if (!used.stemsB) stems = stems.first to null
                    }
                    val rendered = DjBridgeRenderer.renderSliceBridge(
                        spec = spec, sliceA = sliceA.stereoPcm, sliceAOriginMs = sliceA.originMs,
                        sliceB = sliceB.stereoPcm, sliceBOriginMs = sliceB.originMs,
                        gainA = gain(ma), gainB = gain(mb), stemsA = stems.first, stemsB = stems.second,
                    )
                    rendered.writeWavPcm16(File(out, name))
                    handoff = rendered.handoffBTrackMs
                    val stemTxt = when {
                        !used.wantsStems -> "no los pide"
                        used.stemsA && used.stemsB -> "sí"
                        used.stemsA -> "solo A"
                        else -> "no llegaron"
                    }
                    entry.put("estilo", raw.style.id).put("nombre", raw.label).put("A_sale_ms", raw.cueOutStartMs).put("B_entra_ms", raw.entryInMs)
                        .put("letraA", lyricsOf(cur.id) != null).put("letraB", lyricsOf(b.id) != null)
                        .put("cruce_ms", raw.transitionDurationMs).put("stems_en_plan", stemsOkAtPlan).put("stems", stemTxt)
                        .put("stems_detalle", used.outcome).put("cache_hits", used.cacheHits).put("trozos", used.chunks)
                        .put("motivo", raw.reason).put("render", rendered.note)
                        .put("plan_inicial", firstPlan?.let { "${it.style.id} ${it.cueOutStartMs}/${it.entryInMs}/${it.transitionDurationMs}" })
                        .put("plan_final", lastPlan?.bridgeSpec?.let { "${it.style.id} ${it.cueOutStartMs}/${it.entryInMs}/${it.transitionDurationMs}" })
                        .put("degradado", raw.reason.contains("Cuadre de respaldo con EQ") || (used.wantsStems && !(used.stemsA && used.stemsB) && DjBridgeRenderer.transitionStemWindows(raw).second != null) || (used.wantsStems && !used.stemsA))
                    tsv.appendText("$name\t${s + 1}\t${k + 1}\t${cur.id}\t${b.id}\t${raw.style.id}\t${raw.cueOutStartMs}\t${raw.entryInMs}\t${raw.transitionDurationMs}\t$stemsOkAtPlan\t$stemTxt\t${used.outcome.replace('\t', ' ')}\n")
                    recent += raw.style
                    ev(mixT, "empieza la mezcla: ${raw.style.id} «${raw.label}», stems: $stemTxt")
                }
                entry.put("eventos", events)
                trace.put(entry)
                File(out, "traza.json").writeText(trace.toString(1))
                println("$name: ${entry.optString("estilo")} · stems ${entry.optString("stems")} · ${entry.optString("stems_detalle")}")
                // Pasa a la siguiente (como el reproductor al cambiar de canción).
                dj.heard(cur.id, max(0L, (used?.spec?.cueOutStartMs ?: durA) - p0), durA)
                val nxt = dj.next() ?: break
                check(nxt.id == b.id) { "la cola cambió la siguiente bloqueada: ${nxt.id} != ${b.id}" }
                cur = nxt
                stepAbs += mixT
                p0 = if (durB < 30_000L) 0L else handoff.coerceIn(0L, durB - 30_000L)
            }
            File(out, "dj-sesion${s + 1}.log").writeText(djLog.joinToString("\n"))
        }
        separator?.close()
    }

    private fun materiallyDifferent(a: DjBridgeSpec, b: DjBridgeSpec): Boolean =
        a.style != b.style || abs(a.cueOutStartMs - b.cueOutStartMs) > 120L ||
            (a.style == DjBridgeStyle.OutroTail && a.cueOutEndMs != b.cueOutEndMs) ||
            abs(a.entryInMs - b.entryInMs) > 120L || abs(a.transitionDurationMs - b.transitionDurationMs) > 250L ||
            abs(a.tempoMatchRatio - b.tempoMatchRatio) > DjTempoMatch.STRETCH_EPS || a.beatAligned != b.beatAligned ||
            a.kickShiftRangeMs != b.kickShiftRangeMs
}

/** Lanza [AppRealDjBench] cuando `OTO_APP_DATA` está definido; si no, no hace nada. */
class AppRealDjBenchTest {
    @Test
    fun lyricsSurviveMoreThan64Songs() = runBlocking {
        val dir = File("build/tmp/appLyrics_${System.nanoTime()}").apply { mkdirs() }
        try {
            val ids = (1..80).map { it.toString() }
            for (id in ids) File(dir, "$id.json").writeText(
                """{"matchVersion":3,"t":"plain","src":"test","l":["$id"]}""",
            )
            val lookup = AppRealDjBench.loadLyrics(LyricsStore(dir), ids)
            check(ids.all { lookup(it) is Lyrics.Plain })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun run() {
        assumeTrue(System.getenv("OTO_APP_DATA") != null)
        AppRealDjBench.main(emptyArray())
    }
}
