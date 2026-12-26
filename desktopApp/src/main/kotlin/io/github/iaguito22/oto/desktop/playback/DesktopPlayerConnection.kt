package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.playback.PlaylistModes
import io.github.iaguito22.oto.lyrics.rank
import io.github.iaguito22.oto.dj.RadioTempoOrder
import io.github.iaguito22.oto.dj.DjAlign
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.DEFAULT_SMART_MIX_SECONDS
import io.github.iaguito22.oto.DEFAULT_STEM_MIX
import io.github.iaguito22.oto.SmartMixMode
import io.github.iaguito22.oto.StemMixMode
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.LoadProblem
import io.github.iaguito22.oto.LoopMode
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.PlaylistMode
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.QualityMode
import io.github.iaguito22.oto.dj.AdhdPlanner
import io.github.iaguito22.oto.dj.AdhdSegment
import io.github.iaguito22.oto.dj.AudioAnalysisCache
import io.github.iaguito22.oto.dj.AudioAnalyzer
import io.github.iaguito22.oto.dj.LongAudio
import io.github.iaguito22.oto.dj.Catalog
import io.github.iaguito22.oto.dj.Dj
import io.github.iaguito22.oto.dj.DjGenre
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjMood
import io.github.iaguito22.oto.dj.DjPickInfo
import io.github.iaguito22.oto.dj.DjReaction
import io.github.iaguito22.oto.dj.DjSelectionContext
import io.github.iaguito22.oto.dj.DjTempoMatch
import io.github.iaguito22.oto.dj.ChorusSafety
import io.github.iaguito22.oto.dj.DjBridgeRenderer
import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.DjCrossfadeFallback
import io.github.iaguito22.oto.dj.DjBridgePlanner
import io.github.iaguito22.oto.dj.ListMixOrder
import io.github.iaguito22.oto.dj.MixPrepProgress
import io.github.iaguito22.oto.dj.MixPrepStage
import io.github.iaguito22.oto.dj.RenderedDjBridge
import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.dj.stems.StemModelManager
import io.github.iaguito22.oto.dj.stems.StemModelState
import io.github.iaguito22.oto.dj.stems.StemTiming
import io.github.iaguito22.oto.playback.TransportFade
import io.github.iaguito22.oto.dj.DjTransitionPlan
import io.github.iaguito22.oto.dj.StemDeadline
import io.github.iaguito22.oto.dj.DjTransitionPlanner
import io.github.iaguito22.oto.dj.DjTransitionStyle
import io.github.iaguito22.oto.dj.GenreStore
import io.github.iaguito22.oto.dj.Memory
import io.github.iaguito22.oto.dj.Play
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.Profile
import io.github.iaguito22.oto.dj.SongSection
import io.github.iaguito22.oto.dj.SongSections
import io.github.iaguito22.oto.dj.label
import io.github.iaguito22.oto.dj.toTrack
import io.github.iaguito22.oto.importer.songKey
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsQuery
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.playback.Autoplay
import io.github.iaguito22.oto.playback.InnerTubeXPlayer
import io.github.iaguito22.oto.playback.ResumeState
import io.github.iaguito22.oto.playback.NowPlaying
import io.github.iaguito22.oto.playback.OtoPlayer
import io.github.iaguito22.oto.playback.Quality
import io.github.iaguito22.oto.playback.QueueEntry
import io.github.iaguito22.oto.playback.QueueMix
import io.github.iaguito22.oto.playback.RadioQueue
import io.github.iaguito22.oto.playback.RadioTrackKey
import io.github.iaguito22.oto.playback.manualQueueEdit
import io.github.iaguito22.oto.playback.Shuffle
import io.github.iaguito22.oto.playback.Source
import io.github.iaguito22.oto.playback.StreamInfo
import io.github.iaguito22.oto.playback.Tier
import io.github.iaguito22.oto.toHeard
import io.github.iaguito22.oto.toSong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow

internal suspend fun Prefs.desktopStreamTier(): Tier {
    val (quality, dataSaver) = qualityAndDataSaver()
    return if (dataSaver && quality != QualityMode.Max) Tier.Low else Tier.High
}

/**
 * Implementación de [OtoPlayer] para Linux y Windows.
 * Comparte al 100% la lógica de negocio de `:core`:
 * - Resolución de streams con `InnerTubeXPlayer.resolve(videoId, tier)` y `StreamInfo.put(id, quality)`.
 * - Cola inteligente con `Radio`, `Shuffle`, `Dj` (`YouTubeCatalog`, `Plays`, `AudioAnalysisCache`).
 * - Letras sincronizadas palabra a palabra / línea a línea con `LyricsStore`.
 * - Historial y progreso guardados en `Prefs` (`DataStore`) y `Plays` (`plays.jsonl`).
 */
class DesktopPlayerConnection(
    private val prefs: Prefs,
    private val plays: Plays,
    private val djCatalog: Catalog,
    private val lyricsStore: LyricsStore,
    private val downloads: DesktopDownloads,
    private val scope: CoroutineScope,
) : OtoPlayer {

    private val _state = MutableStateFlow(NowPlaying())
    override val state: StateFlow<NowPlaying> = _state.asStateFlow()

    private val _source = MutableStateFlow<Source?>(null)
    override val source: StateFlow<Source?> = _source.asStateFlow()

    private val _queue = MutableStateFlow<List<QueueEntry>>(emptyList())
    override val queue: StateFlow<List<QueueEntry>> = _queue.asStateFlow()

    private val _previousEntry = MutableStateFlow<QueueEntry?>(null)
    override val previousEntry: StateFlow<QueueEntry?> = _previousEntry.asStateFlow()

    private val _shuffle = MutableStateFlow(true)
    override val shuffle: StateFlow<Boolean> = _shuffle.asStateFlow()

    private val _loopMode = MutableStateFlow(LoopMode.Off)
    /** El bucle de lo que suena: apagado, la lista entera o una canción (como en el móvil). */
    val loopMode: StateFlow<LoopMode> = _loopMode.asStateFlow()
    private val _loop = MutableStateFlow(false)
    val loop: StateFlow<Boolean> = _loop.asStateFlow()

    // Como en el móvil: los valores de Ajustes valen para las listas nuevas y cada lista recuerda cómo la dejaste.
    private val listModes = PlaylistModes(prefs, scope, shuffle = true)
    val defaultShuffle: StateFlow<Boolean> get() = listModes.defaultShuffle
    val modes: StateFlow<Map<String, PlaylistMode>> get() = listModes.saved
    /** La lista que suena (id de lista tuya, álbum, artista…), o null con la radio y el DJ. */
    private var currentListId: String? = null
    /** Lo reciente que entró cada canción de [originalQueue] (ver [Shuffle.Item]). */
    private var ages: List<Float?> = emptyList()
    @Volatile private var liked = emptySet<String>()
    @Volatile private var heardAt = emptyMap<String, Long>()
    /** Lo que sigue a una lista acabada sin bucle (ver [Autoplay]); lo que añade va en [autoIds]. */
    private var auto: Autoplay? = null
    private val autoIds = HashSet<String>()
    private var autoJob: Job? = null

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _currentQuality = MutableStateFlow<Quality?>(null)
    val currentQuality: StateFlow<Quality?> = _currentQuality.asStateFlow()

    private val _lyrics = MutableStateFlow<Lyrics?>(null)
    val lyrics: StateFlow<Lyrics?> = _lyrics.asStateFlow()

    /** El desfase guardado de cada letra (ver [LyricsStore.offsets]). */
    val lyricsOffsets: StateFlow<Map<String, Long>> get() = lyricsStore.offsets

    private val _lyricsLoading = MutableStateFlow(false)
    val lyricsLoading: StateFlow<Boolean> = _lyricsLoading.asStateFlow()

    private val desktopKv = OtoDirs.keyValue("desktop")
    private val _volume = MutableStateFlow(
        desktopKv.getString("volume")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1.0f
    )
    val volume: StateFlow<Float> = _volume.asStateFlow()

    private var currentLoudnessGain: Float = 1.0f
    private var songQueue = mutableListOf<SongItem>()
    private var originalQueue: List<SongItem>? = null
    /**
     * Lo que suena. Todo cambio pasa por [djIndexGate] (candado + época): la revisión por tempo del DJ publica su cola
     * dentro del mismo candado y solo si la época no cambió, así que «Siguiente» (que mueve el índice sin coger
     * `djMutex`, desde cualquier hilo de `Dispatchers.Default`) no puede colarse entre comprobar y publicar.
     */
    private val djIndexGate = IndexGate()
    private var currentIndexValue = -1
    private var currentIndex: Int
        get() = currentIndexValue
        set(value) = djIndexGate.moving { currentIndexValue = value }
    private var radio: RadioQueue<SongItem>? = null
    private var radioJob: Job? = null
    private var advanceAfterRadioFill = false
    private var dj: Dj? = null
    private val djMutex = Mutex()
    /** Revisión por tempo pedida y aún sin atender; y si hay un trabajo atendiéndolas (hilos de `Dispatchers.Default`). */
    private val djTempoPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val djTempoRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private val djGeneration = AtomicLong()
    private var djReplenishJob: Job? = null
    // Cada marca pertenece a una entrada concreta, aunque la lista repita la canción.
    private val manualQueueEntries = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<SongItem, Boolean>())
    @Volatile private var resolvingTrack = false
    /** Canciones que YouTube no deja oír en esta sesión: no se preparan para mezclar y, al llegar, se saltan. */
    private val unplayable: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** Canciones seguidas sin audio al empezar: con varias, es YouTube (bloqueo, sin red) y se para con aviso. */
    @Volatile private var resolveFailuresInARow = 0

    /** Pide el audio a YouTube. Las pruebas ponen el suyo. */
    internal var resolveStream: suspend (String, Tier) -> Result<InnerTubeXPlayer.Stream> = { id, tier -> InnerTubeXPlayer.resolve(id, tier) }
    private val audioIndex by lazy { AudioCacheIndex.default() }
    /** Qué cliente dio la dirección de cada canción, para no volver a usarlo si YouTube la rechaza. */
    private val streamClients = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var recoveringId: String? = null
    private var networkAttempts = 0
    private var otherAttempts = 0
    /** Lo último que pediste: sonar o estar en pausa. Un fallo a media carga no lo cambia. */
    @Volatile private var wantPlay = true
    internal var recoveryWaitMs: (PlaybackRecovery.Failure, Int) -> Long? = PlaybackRecovery::waitMs
    /** Por dónde iba (o debía empezar) la que está cargando: si falla o se pausa antes de sonar, sigue desde ahí. */
    @Volatile private var resumeAtMs = 0L

    /** De dónde sale el audio de una canción: descarga, caché o YouTube. */
    private sealed interface AudioSource {
        class Local(val file: File, val quality: Quality?, val loudnessDb: Double?) : AudioSource
        class Remote(val stream: InnerTubeXPlayer.Stream) : AudioSource
    }

    /**
     * Lo que ya está en el disco no pasa por la red. De la caché solo si se sabe su volumen (si no, sonaría sin nivelar);
     * sin conexión vale como esté. [fresh]: lo guardado ya ha fallado, se pide otra vez.
     */
    private suspend fun audioSource(id: String, tier: Tier, fresh: Boolean = false): Result<AudioSource> = withContext(Dispatchers.IO) {
        if (!fresh) {
            downloads.localFile(id)?.let { return@withContext Result.success(AudioSource.Local(it, downloads.quality(id), null)) }
            audioIndex.ready(id, tier)?.let { hit ->
                runCatching { hit.file.setLastModified(System.currentTimeMillis()) }
                return@withContext Result.success(AudioSource.Local(hit.file, hit.quality, hit.loudnessDb))
            }
        }
        // La siguiente, a medio bajar: su dirección aún vale.
        if (!fresh) aheadStream?.takeIf { it.id == id && it.tier == tier && System.nanoTime() - it.atNanos < AHEAD_STREAM_NANOS }
            ?.let { return@withContext Result.success(AudioSource.Remote(it.stream)) }
        resolveStream(id, tier).fold(
            onSuccess = { stream ->
                streamClients[id] = stream.client
                audioIndex.put(tier.key(id), stream.quality, stream.loudnessDb)
                Result.success(AudioSource.Remote(stream))
            },
            onFailure = { err ->
                val saved = if (PlaybackRecovery.classify(err) == PlaybackRecovery.Failure.Network) downloads.localFile(id) ?: audioIndex.any(id)?.file else null
                if (saved == null) Result.failure(err) else Result.success(AudioSource.Local(saved, null, null))
            },
        )
    }

    /** Otra dirección para seguir bajando el mismo archivo (en una sesión de horas caduca). Null si ya no es el mismo. */
    private suspend fun renewed(id: String, tier: Tier, old: InnerTubeXPlayer.Stream): AudioAddress? =
        resolveStream(id, tier).getOrNull()?.takeIf { it.itag == old.itag && it.contentLength == old.contentLength }?.let {
            streamClients[id] = it.client
            AudioAddress(it.url, it.headers)
        }

    private val nextAhead = NextAhead(scope, ::fetchAhead)

    private class AheadStream(val id: String, val tier: Tier, val stream: InnerTubeXPlayer.Stream, val atNanos: Long = System.nanoTime())
    /** De dónde se está bajando la siguiente: si se salta a ella antes de que acabe, no se vuelve a pedir. */
    @Volatile private var aheadStream: AheadStream? = null

    /** Deja [id] en la caché de audio, con los mismos reintentos que la que suena. De un audio largo, solo el principio. */
    private suspend fun fetchAhead(id: String) {
        var attempt = 0
        while (true) {
            val tier = prefs.desktopStreamTier()
            val error = audioSource(id, tier).mapCatching { source ->
                val stream = (source as? AudioSource.Remote)?.stream ?: return
                if (aheadStream?.stream !== stream) aheadStream = AheadStream(id, tier, stream)
                val target = File(File(OtoDirs.cacheDir, "audio"), audioFileName(tier.key(id), stream.quality.codec))
                if (target.length() >= AudioCacheIndex.MIN_BYTES) return
                val audio = StreamedAudio.open(target, AudioAddress(stream.url, stream.headers), stream.contentLength, songMs(id)) { renewed(id, tier, stream) }
                try {
                    while (!audio.complete) { audio.failure?.let { throw it }; delay(250) }
                } finally {
                    audio.release()
                }
            }.exceptionOrNull() ?: return
            currentCoroutineContext().ensureActive()
            val failure = PlaybackRecovery.classify(error)
            if (failure == PlaybackRecovery.Failure.Song) unplayable += id
            if (failure == PlaybackRecovery.Failure.Rejected) streamRejected(id)
            val wait = recoveryWaitMs(failure, ++attempt) ?: return
            PlaybackRecovery.await(wait)
        }
    }

    /** Una dirección rechazada suele ser cosa del cliente que la dio o de un cifrado viejo: se cambian los dos. */
    private fun streamRejected(id: String) {
        if (aheadStream?.id == id) aheadStream = null
        streamClients.remove(id)?.let { InnerTubeXPlayer.markClientFailed(id, it) }
        scope.launch(Dispatchers.IO) {
            if (runCatching { InnerTubeXPlayer.refreshAfterStreamRejection() }.getOrDefault(false)) InnerTubeXPlayer.clearClientFailures()
        }
    }

    /** La que suena ha fallado: se vuelve a intentar sola, por donde iba. Si no hay manera, la siguiente. */
    private fun recoverCurrent(err: Throwable, playWhenReady: Boolean, positionMs: Long): Unit = djIndexGate.locked {
        val song = songQueue.getOrNull(currentIndex) ?: return@locked
        if (recoveringId != song.id) { recoveringId = song.id; networkAttempts = 0; otherAttempts = 0 }
        val failure = PlaybackRecovery.classify(err)
        val attempt = if (failure == PlaybackRecovery.Failure.Network) ++networkAttempts else ++otherAttempts
        val at = if (positionMs > 0L) positionMs else resumeAtMs
        val wait = recoveryWaitMs(failure, attempt)
        Timber.w("«%s»: %s (%s), intento %d", song.id, failure, err.message, attempt)
        if (failure == PlaybackRecovery.Failure.Rejected) streamRejected(song.id)
        if (wait == null) {
            resolvingTrack = false
            val failures = ++resolveFailuresInARow
            val hasNext = currentIndex + 1 < songQueue.size || dj != null
            if (playWhenReady && UnplayableTracks.shouldSkip(failures, hasNext)) {
                Timber.tag("oto.mix").i("«%s» (%s) no se pudo reproducir: se salta (%d seguidas)", song.title, song.id, failures)
                advanceToNext()
            } else {
                resumeAtMs = at
                _state.update { it.copy(playing = false, buffering = false, error = PlaybackNotice.Failed) }
            }
            return@locked
        }
        resumeAtMs = at
        resolvingTrack = true
        // Un corte de un momento no se anuncia; si ya se ha esperado a que alguien conteste, sí.
        val tell = failure == PlaybackRecovery.Failure.Network && (attempt > 1 || err is java.net.SocketTimeoutException)
        _state.update { it.copy(playing = playWhenReady, buffering = true, error = if (tell) PlaybackNotice.Offline else null) }
        resolveJob?.cancel()
        resolveJob = scope.launch {
            PlaybackRecovery.await(wait)
            djIndexGate.locked {
                if (isActive && songQueue.getOrNull(currentIndex)?.id == song.id) startCurrentTrack(playWhenReady, at)
            }
        }
    }
    private var resolveJob: Job? = null
    private var lyricsJob: Job? = null

    private val _djActive = MutableStateFlow(false)
    val djActive: StateFlow<Boolean> = _djActive.asStateFlow()

    @Volatile var savedDjMode = DjMode.Club
        private set
    @Volatile private var savedGenre: String? = null
    private val _djMode = MutableStateFlow(DjMode.Club)
    val djMode: StateFlow<DjMode> = _djMode.asStateFlow()

    private val _djMood = MutableStateFlow(DjMood.Auto)
    val djMood: StateFlow<DjMood> = _djMood.asStateFlow()

    private val _adhdSegment = MutableStateFlow<AdhdSegment?>(null)
    val adhdSegment: StateFlow<AdhdSegment?> = _adhdSegment.asStateFlow()

    private val _djFullOnce = MutableStateFlow(false)
    /** `true` si la pista actual tiene anulado el recorte ADHD («Oír esta entera»). */
    val djFullOnce: StateFlow<Boolean> = _djFullOnce.asStateFlow()
    @Volatile private var fullOnceTrackId: String? = null

    private val _djNextUp = MutableStateFlow<List<DjPickInfo>>(emptyList())
    /** Próximos 2–3 temas preparados por el DJ (con motivo, tanda y puente). */
    val djNextUp: StateFlow<List<DjPickInfo>> = _djNextUp.asStateFlow()

    /** El género de tus canciones (de iTunes, guardado): los géneros del DJ. */
    val genres = GenreStore(File(OtoDirs.filesDir, "dj-genres.json"))
    /** Métricas reales del audio cacheadas por `track.id` (BPM, fase, loudness, drop). */
    private val analysisCache = AudioAnalysisCache(File(OtoDirs.cacheDir, "dj/audio-analysis.json"))
    /** Tus gustos tal como los vio el DJ al empezar: para saber tus géneros sin rehacerlos. */
    @Volatile private var djProfile: Profile? = null
    private val _djGenre = MutableStateFlow<String?>(null)
    /** El género al que se ciñe el DJ (null: todo lo tuyo). */
    val djGenre: StateFlow<String?> = _djGenre.asStateFlow()
    private val _djTanda = MutableStateFlow<String?>(null)
    /** La tanda que pinchaba el DJ al poner lo que suena (p. ej. «Urbano latino · como Duki»). */
    val djTanda: StateFlow<String?> = _djTanda.asStateFlow()
    private val djTandas = ConcurrentHashMap<String, String>()

    @Volatile private var smartMixMode = SmartMixMode.Always
    /** Lo elegido en «Mezclas | Enteras» para lo que suena (null: lo que digan los Ajustes), ver [QueueMix]. */
    @Volatile private var mixChoice: Boolean? = null
    private val settingsMix: Boolean get() = smartMixMode.enabled(null) || classicFadeSeconds > 0
    private val _wholeTracks = MutableStateFlow(false)
    val wholeTracks = _wholeTracks.asStateFlow()
    private val _listMixAvailable = MutableStateFlow(false)
    /** Aquí se puede elegir: con ahorro de RAM, sin FFmpeg o con «Mezcla inteligente» en «No» no hay nada que elegir. */
    val listMixAvailable = _listMixAvailable.asStateFlow()

    private fun updateListMixAvailability() {
        _listMixAvailable.value = supportsCrossfade && !ramSaverEnabled && smartMixMode != SmartMixMode.Off
        _wholeTracks.value = QueueMix.whole(mixChoice, settingsMix)
    }

    private fun resetMixChoice() {
        mixChoice = null
        updateListMixAvailability()
    }

    fun setWholeTracks(on: Boolean) = djIndexGate.locked {
        if (dj != null || _wholeTracks.value == on) return@locked
        mixChoice = on
        updateListMixAvailability()
        // Una transición que ya se oye termina normalmente. Retirar las que solo están armadas.
        if (on && fading?.isActive != true && !engine.isPlayingBridge) {
            cancelCrossfade()
            _nextMix.value = null
        }
        if (!on) retuneListTempo()
    }

    /** Moviste algo de la cola a mano: ese orden manda hasta otra lista u otro barajado. */
    @Volatile private var listOrderTouched = false

    /** El aleatorio de la lista que suena ordena un poco lo que viene a favor de las mezclas ([ListMixOrder]). */
    private val listMixOrder: Boolean get() = dj == null && radio == null && originalQueue != null && !ramSaverEnabled &&
        ListMixOrder.applies(_shuffle.value, smartMixMode, _stemMixMode.value, stemSeparator.isAvailable, mixChoice == true, listOrderTouched)

    private val smartMixEnabled: Boolean get() = mixChoice != true &&
        (smartMixMode.enabled(dj?.mode) || (dj == null && QueueMix.forcesMix(mixChoice, settingsMix)))
    @Volatile private var ramSaverEnabled = false
    @Volatile private var currentTrackStartOffsetMs = 0L
    @Volatile private var finishedAdhdTrackKey: String? = null

    private val _stemMixMode = MutableStateFlow(DEFAULT_STEM_MIX)
    val stemMixMode: StateFlow<StemMixMode> = _stemMixMode.asStateFlow()
    private val stemModelManager = StemModelManager(File(OtoDirs.filesDir, "stems"), deferDiskProbe = true)
    private val stemSeparator = DesktopOnnxStemSeparator(
        modelManager = stemModelManager,
        diskCache = io.github.iaguito22.oto.dj.stems.StemDiskCache(
            cacheDir = File(OtoDirs.cacheDir, "stems-cache"),
            maxBytes = io.github.iaguito22.oto.dj.stems.StemDiskCache.DEFAULT_DESKTOP_MAX_BYTES,
        ),
        timingFile = File(OtoDirs.cacheDir, "stems-cache/timing.txt"),
    )
    val stemModelState: StateFlow<StemModelState> get() = stemSeparator.modelState

    private fun maybeEnsureGpuStemsProvider() {
        if (stemModelManager.isInstalled && !djDataSaver && !ramSaverEnabled && _stemMixMode.value != StemMixMode.Off) {
            DesktopOnnxGpuProvider.ensureReadyAsync(scope) {
                !djDataSaver && !ramSaverEnabled && _stemMixMode.value != StemMixMode.Off
            }
        }
    }

    fun setStemMixMode(mode: StemMixMode) {
        _stemMixMode.value = mode
        maybeEnsureGpuStemsProvider()
        scope.launch { prefs.setStemMixMode(mode) }
    }

    fun downloadStemModel() {
        stemModelManager.startDownload(scope) {
            maybeEnsureGpuStemsProvider()
        }
    }

    fun cancelStemModelDownload() {
        stemModelManager.cancelDownload()
    }

    fun deleteStemModel() {
        stemSeparator.unload()
        stemModelManager.deleteModel()
    }

    /** Cierra la sesión nativa ONNX y el hilo dedicado al salir de Oto. */
    fun closeStemSeparator() {
        stemSeparator.close()
    }

    private val recentBridgeStyles = ArrayDeque<DjBridgeStyle>(6)

    private fun recordBridgeStyle(style: DjBridgeStyle?) {
        if (style == null) return
        synchronized(recentBridgeStyles) {
            recentBridgeStyles.addLast(style)
            while (recentBridgeStyles.size > 6) recentBridgeStyles.removeFirst()
        }
    }

    private fun recentStylesSnapshot(): List<DjBridgeStyle> =
        synchronized(recentBridgeStyles) { recentBridgeStyles.toList() }

    private val activeDeck = MutableStateFlow<DesktopAudioEngine?>(null)
    private var engine: DesktopAudioEngine
        get() = requireNotNull(activeDeck.value)
        set(value) { activeDeck.value = value; refreshMixing() }

    /** El audio ya descargado de lo que suena ahora (para el puente de visuales); null mientras se descarga. */
    fun currentAudioFile(): File? = activeDeck.value?.takeIf { it.state.value.bufferedFraction >= 1f && !it.isStreaming }?.cachedAudioFile()

    private fun createDeck(cacheName: String): DesktopAudioEngine {
        lateinit var deck: DesktopAudioEngine
        deck = DesktopAudioEngine(
            cacheDir = File(OtoDirs.cacheDir, cacheName),
            scope = scope,
            onEnded = { scope.launch { if (activeDeck.value === deck) onTrackFinished() } },
            onError = { err ->
                scope.launch {
                    if (activeDeck.value === deck) {
                        Timber.w(err, "Fallo en pista actual")
                        // La pista se quedaba parada aunque fuera un corte de un momento (el móvil sí se recuperaba).
                        recoverCurrent(err, playWhenReady = wantPlay, positionMs = deck.state.value.positionMs)
                    } else if (PlaybackRecovery.classify(err) == PlaybackRecovery.Failure.Rejected) {
                        deck.currentTrackId?.let(::streamRejected)
                    }
                }
            },
        ).apply {
            createAnalysisConsumer = { trackId, _ ->
                val needAnalysis = wantsAnalysis()
                val existing = analysisCache.get(trackId)
                val alreadyCached = LongAudio.analyzedEnough(existing)
                if (!needAnalysis || alreadyCached) {
                    null
                } else {
                    val deferred = CompletableDeferred<io.github.iaguito22.oto.dj.AudioMetrics?>()
                    if (inFlightAnalyses.putIfAbsent(trackId, deferred) != null) {
                        // Ya hay un análisis en marcha para esta pista (p. ej. prepareNext vs analyzeBeat): evitar doble FFmpeg + ONNX.
                        null
                    } else {
                        object : DesktopAudioEngine.PcmAnalysisConsumer {
                            private val session = AudioAnalyzer.Session(trackId, 48_000, 2)
                            private var finishedMetrics: io.github.iaguito22.oto.dj.AudioMetrics? = null
                            override fun onSamples(samples: FloatArray, count: Int) {
                                session.feedSamples(samples, count)
                            }

                            override fun onFinish(bassPulses: FloatArray, durationMs: Long) {
                                val metrics = session.finish(
                                    onBeatProgress = { done, total ->
                                        val key = preparingKey
                                        if (key != null && (key.first == trackId || key.second == trackId)) {
                                            val stageFrac = if (total > 0) done.toFloat() / total else 0f
                                            reportMixPrepProgress(
                                                MixPrepProgress(
                                                    nextId = key.second,
                                                    stage = MixPrepStage.Analyzing,
                                                    fraction = MixPrepProgress.globalFraction(
                                                        MixPrepStage.Analyzing,
                                                        stageFrac,
                                                        withStems = stemSeparator.isAvailable && _stemMixMode.value.allows(dj != null),
                                                    ),
                                                    stepDone = done,
                                                    stepTotal = total,
                                                ),
                                            )
                                        }
                                    },
                                ).let {
                                    if (durationMs > 0L && it.durationMs <= 0L) it.copy(durationMs = durationMs)
                                    else if (LongAudio.isLong(durationMs)) it.asPartOf(durationMs) else it
                                }
                                finishedMetrics = metrics
                                analysisCache.put(metrics, persist = true)
                                analysisRevision.incrementAndGet()
                                // Con su tempo ya medido, el DJ puede revisar la cola (la de después de esta); la radio, analizar
                                // por adelantado lo que viene y reordenarlo.
                                scope.launch {
                                    if (dj != null) retuneDjTempo()
                                    else if (radio != null) { retuneRadioTempo(); scoutDjQueue() }
                                    else if (listMixOrder) { retuneListTempo(); scoutDjQueue() }
                                }
                            }

                            override fun onRelease() {
                                inFlightAnalyses.remove(trackId, deferred)
                                deferred.complete(finishedMetrics)
                            }
                        }
                    }
                }
            }
        }
        deck.onBridgePlaybackChanged = ::refreshMixing
        return deck
    }

    // Ambos decks comparten `audio/` (descargas en `.part` único + move atómico) para no duplicar canciones en disco.
    private val decks = listOf(createDeck("audio"), createDeck("audio"))
    val supportsCrossfade: Boolean get() = decks.all { it.supportsCrossfade }

    private data class PreparedNext(
        val currentId: String,
        val next: SongItem,
        val deck: DesktopAudioEngine,
        val quality: Quality?,
        val gain: Float,
        val adhdSegment: AdhdSegment? = null,
        val plan: DjTransitionPlan? = null,
        val analysis: BridgeAnalysis = BridgeAnalysis(false, false),
        val revision: Long = 0,
        val revisions: Int = 0,
    )

    private val analysisRevision = AtomicLong()
    private var refreshJob: Job? = null
    @Volatile private var preparedNext: PreparedNext? = null
    @Volatile private var preparingKey: Pair<String, String>? = null
    @Volatile private var failedPrepareKey: Pair<String, String>? = null
    @Volatile private var failedPrepareAtMs: Long = 0L
    @Volatile private var preparingDeck: DesktopAudioEngine? = null
    private val preparationGeneration = AtomicLong()
    @Volatile private var preparation: Job? = null
    @Volatile private var fading: Job? = null
    @Volatile private var tempoReturnJob: Job? = null
    @Volatile private var bridgeRenderJob: Job? = null
    @Volatile private var armedBridgePair: Triple<String, Int, String>? = null
    @Volatile private var armedBridgeInfo: Pair<Triple<String, Int, String>, RenderedDjBridge>? = null
    @Volatile private var bridgeFailedPair: Triple<String, Int, String>? = null
    /** Tramos y stems de la mezcla siguiente preparados antes de armar el puente ([maybePrefetchBridge]). */
    @Volatile private var bridgePrefetch: BridgePrefetch? = null
    @Volatile private var finishFadeJob: Job? = null
    @Volatile private var outgoing: DesktopAudioEngine? = null
    private val _mixing = MutableStateFlow(false)
    /** `true` durante un fundido entre motores o un puente renderizado en el motor activo. */
    val mixing: StateFlow<Boolean> = _mixing.asStateFlow()

    /**
     * La próxima mezcla, para la cola y la barra de tiempo: mientras se prepara la siguiente (bajarla y analizarla)
     * solo se sabe que se está preparando (con su [progress] real por fase); lista, dónde empieza, dónde pasa a oírse
     * la siguiente y con qué estilo (`progress == null`). [startMs] es el inicio del cruce; [markMs], donde entra
     * «Mezclando» (el puente empieza a oírse hasta 6,4 s antes del cruce): es lo que se pinta en la barra.
     */
    data class NextMix(
        val nextId: String,
        val startMs: Long?,
        val switchMs: Long?,
        val style: String?,
        val ready: Boolean,
        val progress: io.github.iaguito22.oto.dj.MixPrepProgress? = null,
        val markMs: Long? = startMs,
    )
    private val _nextMix = MutableStateFlow<NextMix?>(null)
    val nextMix: StateFlow<NextMix?> = _nextMix.asStateFlow()
    @Volatile private var activePrepProgress: MixPrepProgress? = null
    private val crossfadeWakeup = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    internal val crossfadeActive: Boolean get() = outgoing != null

    private fun isMixPrepBusy(): Boolean =
        preparation?.isActive == true || bridgePrefetch?.job?.isActive == true || bridgeRenderJob?.isActive == true

    init {
        // El análisis por adelantado va de uno en uno (RAM y CPU); con una mezcla esperando o en DJ rápido, más deprisa.
        PrepWork.install()
        io.github.iaguito22.oto.desktop.RamSaver.canPause = { engine.survivesPause() && outgoing?.survivesPause() != false }
        DesktopOnnxBeatModel.urgent = { isMixPrepBusy() || dj?.mode == DjMode.Adhd }
    }

    /**
     * Se llama desde el final del propio trabajo de preparación ([finishing]), que aún cuenta como activo en
     * [isMixPrepBusy]: antes no se reanudaba nunca el análisis por adelantado (20/12). Se espera a que acabe.
     */
    private fun resumeScoutAfterMixPrep(finishing: Job?) {
        scope.launch {
            finishing?.join()
            // En una lista, además, la ventana avanza con cada canción aunque ya esté todo medido.
            retuneListTempo()
            if (!isMixPrepBusy() && !ramSaverEnabled && (dj != null || radio != null || listMixOrder)) {
                scoutDjQueue()
            }
        }
    }

    private fun wakeCrossfadeWatcher() {
        crossfadeWakeup.trySend(Unit)
    }

    private fun reportMixPrepProgress(progress: MixPrepProgress?) {
        activePrepProgress = progress
        val cur = _nextMix.value
        if (progress == null) {
            if (cur != null && cur.progress != null) {
                _nextMix.value = cur.copy(progress = null)
            }
            return
        }
        if (cur != null && cur.nextId == progress.nextId && !cur.ready) {
            if (cur.progress != progress) {
                _nextMix.value = cur.copy(style = progress.style ?: cur.style, progress = progress)
            }
        } else if (cur == null && _state.value.playing && !crossfadeActive && !engine.isPlayingBridge && !engine.isBridgeHeard) {
            _nextMix.value = NextMix(
                nextId = progress.nextId,
                startMs = null,
                switchMs = null,
                style = progress.style,
                ready = false,
                progress = progress,
            )
        }
    }

    private fun setOutgoing(deck: DesktopAudioEngine?) {
        outgoing = deck
        refreshMixing()
    }

    private fun refreshMixing() {
        _mixing.value = outgoing != null || activeDeck.value?.isBridgeHeard == true
    }
    @Volatile private var classicFadeSeconds = 0
    private val fadeSeconds: Int get() = if (mixChoice == true || ramSaverEnabled) 0 else if (smartMixEnabled) DEFAULT_SMART_MIX_SECONDS else classicFadeSeconds
    @Volatile private var fadeIn = 1f
    @Volatile private var fadeOut = 0f
    @Volatile private var outgoingGain = 1f
    @Volatile private var transportGain = 1f
    private val transportFade = TransportFade(scope) {
        transportGain = it
        applyDeckGains()
    }

    @Volatile private var djDataSaver = true

    init {
        // Cambia sin cambiar de canción: otra fuente, una mejor que la que había o lo elegido en el otro dispositivo.
        scope.launch(Dispatchers.IO) {
            lyricsStore.updates.collect { id ->
                val now = _state.value
                if (now.id != id) return@collect
                val found = runCatching { lyricsStore.get(LyricsQuery(id, now.title, now.artist, now.album, now.durationMs)) }.getOrNull()?.lyrics
                if (found != null && _state.value.id == id) _lyrics.value = found
            }
        }
        scope.launch(Dispatchers.IO) {
            stemModelManager.refreshState()
            maybeEnsureGpuStemsProvider()
        }
        scope.launch {
            prefs.dataSaver.collect { saving ->
                djDataSaver = saving
                if (saving) scoutJob?.cancel() else maybeEnsureGpuStemsProvider()
            }
        }
        engine = decks.first()
        decks.forEach { it.setGain(volumeGain()) }
        scope.launch {
            activeDeck.filterNotNull().collectLatest { active ->
                active.state.collect { es ->
                    _positionMs.value = if (active.currentTrackId == null) resumeAtMs else es.positionMs
                    if (es.playing && !es.buffering && es.positionMs > 0L) {
                        // Hasta que no suena, no ha ido bien: la dirección puede llegar y el audio no.
                        resolveFailuresInARow = 0
                        if (recoveringId != null && es.positionMs > resumeAtMs + 5_000L) recoveringId = null
                    }
                    // Atómico: leer y escribir por separado pisaba la canción nueva que se acababa de poner desde otro hilo
                    // (24/11: sonaba Energy y se veía «Battlecry» con la duración de Energy).
                    val wantBuffering = resolvingTrack || es.buffering
                    val prevState = _state.value
                    val wantDuration = if (es.durationMs > 0L) es.durationMs else prevState.durationMs
                    val cur = if (prevState.playing == es.playing && prevState.buffering == wantBuffering && prevState.durationMs == wantDuration) {
                        prevState
                    } else {
                        _state.updateAndGet {
                            it.copy(
                                playing = es.playing,
                                buffering = wantBuffering,
                                durationMs = if (es.durationMs > 0L) es.durationMs else it.durationMs,
                            )
                        }
                    }
                    val activeDj = dj
                    if (
                        activeDj != null &&
                        activeDj.mode == DjMode.Adhd &&
                        es.durationMs > 0L &&
                        _adhdSegment.value == null &&
                        !crossfadeActive &&
                        fullOnceTrackId != cur.id
                    ) {
                        val curSong = songQueue.getOrNull(currentIndex)
                        if (curSong != null && curSong.id == cur.id) {
                            val fadeMs = DesktopTransitionPlanner.effectiveAdhdCrossfadeMs(fadeSeconds, ramSaverEnabled)
                            val seg = djMutex.withLock {
                                if (dj === activeDj && activeDj.mode == DjMode.Adhd && fullOnceTrackId != curSong.id) {
                                    activeDj.adhdSegment(
                                        curSong.toTrack(),
                                        es.durationMs,
                                        fadeMs,
                                        sectionsOf(curSong.id),
                                        analysisCache.get(curSong.id),
                                    )
                                } else null
                            }
                            if (curSong.id == _state.value.id && _adhdSegment.value == null && fullOnceTrackId != curSong.id) {
                                _adhdSegment.value = seg
                                if (seg != null && currentTrackStartOffsetMs == 0L && seg.startMs > 5000L && es.positionMs < 3000L && es.playing && !es.buffering) {
                                    currentTrackStartOffsetMs = seg.startMs
                                    active.seekTo(seg.startMs)
                                }
                            }
                        }
                    }
                }
            }
        }
        scope.launch {
            var opening = true
            prefs.shuffle.collect {
                listModes.setDefaultShuffle(it)
                // Al abrir manda lo que se recuperó de la última vez, no el ajuste para las listas nuevas.
                if (currentListId == null && !(opening && _state.value.id != null)) _shuffle.value = it
                opening = false
            }
        }
        scope.launch {
            var opening = true
            prefs.loop.collect {
                listModes.setDefaultLoop(it)
                if (currentListId == null && originalQueue != null && !(opening && _state.value.id != null)) applyLoopMode(if (it) LoopMode.All else LoopMode.Off)
                opening = false
            }
        }
        listModes.load()
        scope.launch { prefs.likedIds.collect { liked = it } }
        scope.launch {
            prefs.smartMixMode.collect {
                if (smartMixMode != it && fading?.isActive != true) cancelCrossfade()
                smartMixMode = it
                // Sin el control a la vista, lo elegido con él no puede seguir mandando.
                if (it == SmartMixMode.Off) mixChoice = null
                updateListMixAvailability()
            }
        }
        scope.launch {
            prefs.stemMixMode.collect {
                _stemMixMode.value = it
                maybeEnsureGpuStemsProvider()
            }
        }
        scope.launch { prefs.djGenre.collect { savedGenre = it; _djGenre.value = it } }
        scope.launch {
            prefs.djMood.collect { mood ->
                _djMood.value = mood
                dj?.let { activeDj ->
                    djMutex.withLock {
                        if (dj === activeDj) activeDj.setMood(mood)
                    }
                }
            }
        }
        scope.launch {
            prefs.djMode.collect { mode ->
                savedDjMode = mode
                if (!_djActive.value) _djMode.value = mode
            }
        }
        scope.launch {
            prefs.history.collect {
                heardAt = withContext(Dispatchers.IO) { runCatching { plays.all() }.getOrDefault(emptyList()) }
                    .filter { it.heard }.associate { it.id to it.at }
            }
        }
        scope.launch {
            // La mezcla inteligente, si está activada, con su duración; si no, el fundido normal.
            kotlinx.coroutines.flow.combine(prefs.crossfade, prefs.ramSaver) { seconds, saving ->
                ramSaverEnabled = saving
                if (saving) {
                    scoutJob?.cancel()
                    stemSeparator.unload()
                } else {
                    maybeEnsureGpuStemsProvider()
                }
                if (saving) 0 else seconds
            }.collect {
                classicFadeSeconds = it.coerceAtLeast(0)
                updateListMixAvailability()
                if (ramSaverEnabled || (fadeSeconds == 0 && dj?.mode != DjMode.Adhd)) cancelCrossfade()
            }
        }
        scope.launch { watchCrossfade() }
    }

    fun beat(): Float = engine.beat(position())

    /** El diario de escuchas, para las listas «Hecho con lo tuyo». */
    suspend fun allPlays(): List<Play> = withContext(Dispatchers.IO) { runCatching { plays.all() }.getOrDefault(emptyList()) }

    /** Mantiene el volumen del usuario y la normalización separados de la curva del fundido. */
    private fun applyDeckGains() {
        engine.setGain(volumeGain() * fadeIn * transportGain, currentLoudnessGain)
        outgoing?.setGain(volumeGain() * fadeOut * transportGain, outgoingGain)
    }

    private fun cancelCrossfade() {
        preparationGeneration.incrementAndGet()
        refreshJob?.cancel()
        refreshJob = null
        bridgeRenderJob?.cancel(); bridgeRenderJob = null
        bridgePrefetch?.job?.cancel(); bridgePrefetch = null
        activePrepProgress = null
        armedBridgePair = null; armedBridgeInfo = null
        engine.clearArmedBridge()
        finishFadeJob?.cancel(); finishFadeJob = null
        // La vuelta a 1× de la que ya suena NO se toca aquí: este cancelar también se usa para rehacer la mezcla
        // siguiente, y justo al acabar un cuadre `watchCrossfade` lo llamaba y la dejaba estirada toda la canción
        // (medido 18/11: WSOLA activo y tempo ≠ 1 hasta el final). Se cancela al cambiar de pista ([startCurrentTrack]).
        fading?.cancel(); fading = null
        preparation?.cancel(); preparation = null
        preparingDeck?.takeIf { it !== activeDeck.value && it !== outgoing }?.let { d ->
            d.stop()
            d.setGain(volumeGain())
        }
        preparingDeck = null
        preparedNext?.deck?.takeIf { it !== activeDeck.value && it !== outgoing }?.let { d ->
            d.stop()
            d.setGain(volumeGain())
        }
        preparedNext = null; preparingKey = null
        outgoing?.takeIf { it !== activeDeck.value }?.let { d ->
            d.stop()
            d.setGain(volumeGain())
        }
        setOutgoing(null)
        engine.resetMixBands()
        fadeIn = 1f; fadeOut = 0f
        applyDeckGains()
    }

    /** DJ rápido: «índice:id» de la canción cuyo trozo ya se alargó tras su estribillo ([DesktopTransitionPlanner.adhdExitPastChorus]). */
    @Volatile private var adhdChorusExtendedKey: String? = null
    /** Para registrar una sola vez por canción que se espera al plan del DJ rápido. */
    @Volatile private var planWaitLoggedKey: String? = null

    /** Para no repetir: canción → (con letra, cobertura del análisis) del último intento de recolocar su salida. */
    private val exitRefreshedWith = HashMap<String, Pair<Boolean, Long>>()

    /**
     * La que suena no cambia su inicio, pero si llega su letra o su análisis, su SALIDA pasa a un límite de frase (tras
     * un bloque cantado), solo hacia delante y con margen para preparar la mezcla. true si cambió.
     */
    private suspend fun refreshPlayingExit(song: SongItem, seg: AdhdSegment, positionMs: Long, durationMs: Long): Boolean {
        val sections = sectionsOf(song.id)
        val audio = analysisCache.get(song.id)
        if (!seg.improvesWith(sections, audio)) return false
        val attempt = (sections.size >= 3) to AdhdPlanner.audioCoverageMs(audio, seg.fullDurationMs)
        if (exitRefreshedWith[song.id] == attempt) return false
        exitRefreshedWith[song.id] = attempt
        if (exitRefreshedWith.size > 64) exitRefreshedWith.keys.retainAll(setOf(song.id))
        val activeDj = dj ?: return false
        val minFade = AdhdPlanner.liveMinFadeStartMs(seg, positionMs)
        val fadeMs = DesktopTransitionPlanner.effectiveAdhdCrossfadeMs(fadeSeconds, ramSaverEnabled)
        val fresh = djMutex.withLock {
            if (dj !== activeDj || activeDj.mode != DjMode.Adhd || fullOnceTrackId == song.id) null
            else activeDj.adhdSegment(
                song.toTrack(), durationMs.takeIf { it > 0L } ?: seg.fullDurationMs, fadeMs, sections, audio,
                fixedStartMs = seg.startMs, minFadeStartMs = minFade,
            )
        } ?: return false
        if (!AdhdPlanner.isLiveExitUpdate(seg, fresh, positionMs) || _state.value.id != song.id || _adhdSegment.value !== seg) return false
        if (fresh.fadeOutStartMs == seg.fadeOutStartMs && fresh.endMs == seg.endMs) return false
        // Si la salida ya se alargó tras el estribillo, la letra o el análisis nuevos no la devuelven dentro de él.
        if (adhdChorusExtendedKey == "$currentIndex:${song.id}" && fresh.fadeOutStartMs < seg.fadeOutStartMs) return false
        _adhdSegment.value = fresh
        return true
    }

    private fun nextMixIndex(): Int = when {
        _loopMode.value == LoopMode.One -> -1
        // Se salta lo que ya se sabe sin audio: la mezcla va a la primera que sí suena.
        currentIndex + 1 in songQueue.indices -> if (unplayable.isEmpty()) currentIndex + 1
            else UnplayableTracks.nextPlayable(songQueue.map { it.id }, currentIndex, unplayable)
        _loopMode.value == LoopMode.All && songQueue.size > 1 -> 0
        else -> -1
    }

    /** Prepara la siguiente canción con antelación; si no llega, la transición normal sigue intacta. */
    private suspend fun watchCrossfade() {
        var lastChorusReplanKey: Triple<String, String, Long>? = null
        while (scope.coroutineContext[Job]?.isActive != false) {
            val current = songQueue.getOrNull(currentIndex)
            val next = songQueue.getOrNull(nextMixIndex())
            val state = engine.state.value
            val activeAdhd = if (dj?.mode == DjMode.Adhd && fullOnceTrackId != current?.id) _adhdSegment.value else null
            val pcmSupported = supportsCrossfade
            if (current != null && dj?.mode != DjMode.Adhd) analyzeTail(current.id, state)
            val fallbackEnabled = dj != null || smartMixEnabled
            val canPrepareCrossfade = pcmSupported && !ramSaverEnabled && (fadeSeconds > 0 || activeAdhd != null || fallbackEnabled)
            val length = if (activeAdhd != null) {
                DesktopTransitionPlanner.effectiveAdhdCrossfadeMs(fadeSeconds, ramSaverEnabled)
            } else if (fallbackEnabled && fadeSeconds == 0) 3_000L else fadeSeconds * 1000L
            val key = if (current != null && next != null) current.id to next.id else null
            val minTrackDurationOk = fallbackEnabled || activeAdhd != null || state.durationMs >= length * 3L

            val mixPrepares = canPrepareCrossfade && length > 0 && minTrackDurationOk
            // Sin duración aún no se sabe si habrá fundido: se espera, para no pedirla dos veces.
            nextAhead.update(current?.id, state.bufferedFraction >= 1f && state.durationMs > 0L, next?.id?.takeUnless { mixPrepares })

            val playbackBusy = fading?.isActive == true || engine.isPlayingBridge
            if (!canPrepareCrossfade || length <= 0 || key == null || !state.playing || !minTrackDurationOk ||
                (state.buffering && preparingKey != key)) {
                if (!playbackBusy && (preparedNext != null || preparation?.isActive == true)) cancelCrossfade()
            } else if (!playbackBusy && !state.buffering) {
                val backoffActive = failedPrepareKey == key && (System.currentTimeMillis() - failedPrepareAtMs) < 5_000L
                if (preparingKey != key && !backoffActive) {
                    cancelCrossfade()
                    preparingKey = key
                    val generation = preparationGeneration.get()
                    preparation = scope.launch(Dispatchers.IO) { prepareNext(current!!, next!!, generation) }
                }
            }

            if (activeAdhd != null && current != null && !playbackBusy && finishFadeJob?.isActive != true &&
                state.playing && refreshPlayingExit(current, activeAdhd, engine.currentPositionMs(), state.durationMs)) {
                // La salida cambió: la mezcla preparada se rehace con el trozo nuevo. Se vuelve a empezar la vuelta para
                // que nada de lo que sigue (p. ej. el final forzado) decida con el trozo viejo.
                cancelCrossfade()
                preparingKey = null
                continue
            }

            if (transportFade.requestedPlaying != false && !playbackBusy && finishFadeJob?.isActive != true && current != null) {
                var candidate = preparedNext?.takeIf { it.currentId == current.id && it.next.id == next?.id }
                if (candidate?.plan != null &&
                    (candidate.revision != analysisRevision.get() || lyricsArrived(current, candidate)) &&
                    refreshJob?.isActive != true && bridgeRenderJob?.isActive != true && armedBridgePair == null
                ) {
                    refreshBridgeAnalysis(current, candidate)
                }
                val outSections = sectionsOf(current.id)
                val inSections = next?.let { sectionsOf(it.id) }.orEmpty()
                // DJ rápido: plan sin mezcla porque el trozo acaba en un estribillo. Se sale tras él igualmente; ahora con
                // una mezcla planeada allí, no con el fundido de respaldo de 3 s. Una vez por canción.
                val adhdTrackKey = "$currentIndex:${current.id}"
                if (activeAdhd != null && dj != null && smartMixEnabled && adhdChorusExtendedKey != adhdTrackKey) {
                    val extended = DesktopTransitionPlanner.adhdExitPastChorus(
                        activeAdhd, candidate?.plan, outSections, state.durationMs, engine.currentPositionMs(), length,
                    )
                    if (extended != null && _adhdSegment.value === activeAdhd) {
                        adhdChorusExtendedKey = adhdTrackKey
                        Timber.tag("oto.mix").i(
                            "DJ rápido: %s sale tras el estribillo (%d → %d ms) para mezclar allí: %s",
                            current.id, activeAdhd.fadeOutStartMs, extended.fadeOutStartMs, candidate?.plan?.reason ?: "",
                        )
                        _adhdSegment.value = extended
                        cancelCrossfade()
                        preparingKey = null
                        continue
                    }
                }
                // Lyrics can arrive long after the next deck was prepared; never freeze an unsafe exit.
                // Memorizamos (currentId, nextId, firma de secciones) para no replanificar a 10 Hz si el plan sigue sin cruzar.
                val oldCandidate = candidate
                val sectionsSig = (outSections.size.toLong() shl 32) xor
                    ((outSections.lastOrNull()?.endMs ?: 0L) and 0xFFFFL) xor
                    ((inSections.size.toLong() and 0xFFFFL) shl 16)
                val replanKey = oldCandidate?.let { Triple(current.id, it.next.id, sectionsSig) }
                // El Club largo no llegó (ver [blockLongClub]): se rehace el plan igual, ya sin él.
                val longBlocked = oldCandidate?.plan?.bridgeSpec?.let(DjBridgePlanner::isLongClub) == true &&
                    longClubBlocked == current.id to oldCandidate.next.id
                if (oldCandidate?.plan != null && (longBlocked || replanKey != lastChorusReplanKey &&
                        !ChorusSafety.allows(oldCandidate.plan, outSections, inSections))
                ) {
                    lastChorusReplanKey = replanKey
                    val stemsOkNow = stemSeparator.isAvailable && _stemMixMode.value.allows(dj != null)
                    // El mismo plan que al preparar (y que el móvil): antes este se hacía sin cambio de tanda, vibe ni
                    // género y con el fundido del bucle, y podía salir otro estilo que el de la primera vez.
                    val updatedPlan = planTransition(current, oldCandidate.next, dj, oldCandidate.adhdSegment,
                        oldCandidate.deck.state.value.durationMs, locked = false) ?: withStemDeadline(current.id, oldCandidate.next.id, stemsOkNow) { stems -> DjTransitionPlanner.plan(
                        outgoingDurationMs = state.durationMs,
                        incomingDurationMs = oldCandidate.deck.state.value.durationMs,
                        configuredFadeMs = length,
                        outgoingAudio = analysisCache.outgoing(current.id), incomingAudio = analysisCache.get(oldCandidate.next.id),
                        outgoingLyrics = lyricsStore.peekAligned(current.id) as? Lyrics.Synced,
                        incomingLyrics = lyricsStore.peekAligned(oldCandidate.next.id) as? Lyrics.Synced,
                        outgoingVocals = outSections, incomingVocals = inSections,
                        outgoingAdhd = activeAdhd, incomingAdhd = oldCandidate.adhdSegment,
                        autoLength = true, djMode = dj?.mode ?: DjMode.Normal,
                        isDjSession = dj != null, incomingFromStart = !smartMixEnabled,
                        recentStyles = recentStylesSnapshot(),
                        stemsAvailable = stems,
                        longClubFromMs = longClubFromMs(current.id, oldCandidate.next.id),
                    ) }
                    candidate = oldCandidate.copy(plan = updatedPlan)
                    if (preparedNext === oldCandidate) preparedNext = candidate
                }

                // Con los stems listos se monta ya el puente, por si se avanza desde la barra.
                val posMs = engine.currentPositionMs()
                val nextIdxNow = nextMixIndex()
                val pairKeyNow = next?.let { Triple(current.id, currentIndex, it.id) }
                val specForBridge = DesktopTransitionPlanner.bridgeSpecFor(candidate?.plan, state.durationMs, outSections, inSections)
                val armed = armedBridgeInfo
                if (armed != null && armed.first == pairKeyNow && !engine.isPlayingBridge &&
                    posMs < armed.second.spec.preRollStartMs && !ChorusSafety.allows(armed.second.spec, outSections, inSections)
                ) {
                    engine.clearArmedBridge()
                    armedBridgePair = null
                    armedBridgeInfo = null
                }
                if (smartMixEnabled && !ramSaverEnabled && pairKeyNow != null && specForBridge != null && candidate != null &&
                    pairKeyNow != bridgeFailedPair && armedBridgePair != pairKeyNow &&
                    bridgeRenderJob?.isActive != true && !engine.hasArmedBridgeFor(current.id, next.id)
                ) {
                    maybePrefetchBridge(pairKeyNow, specForBridge, candidate, posMs, state.durationMs)
                    val readyInputs = bridgePrefetch?.let {
                        it.pairKey == pairKeyNow && it.spec == specForBridge && it.job.isCompleted && !it.job.isCancelled
                    } == true
                    val leftToPreRoll = specForBridge.preRollStartMs - posMs
                    if (shouldRenderBridge(leftToPreRoll, readyInputs) &&
                        engine.cachedAudioFile()?.isFile == true &&
                        candidate.deck.cachedAudioFile()?.isFile == true
                    ) {
                        launchArmedBridge(
                            pairKey = pairKeyNow,
                            outgoing = current,
                            candidate = candidate,
                            nextIndex = nextIdxNow,
                            outgoingDurMs = state.durationMs,
                            spec = specForBridge,
                        )
                    }
                }
                val bridgeArmed = pairKeyNow != null && engine.hasArmedBridgeFor(current.id, pairKeyNow.third)

                // DJ rápido: la siguiente ya está cargada y su plan aún se calcula. Se espera al plan (no al fundido a ciegas).
                val waitPlan = activeAdhd != null && dj != null && smartMixEnabled && candidate != null && candidate.plan == null &&
                    preparation?.isActive == true && preparingKey == key &&
                    DesktopTransitionPlanner.waitsForAdhdPlan(posMs, state.durationMs, activeAdhd)
                if (waitPlan && posMs >= activeAdhd.fadeOutStartMs && planWaitLoggedKey != adhdTrackKey) {
                    planWaitLoggedKey = adhdTrackKey
                    Timber.tag("oto.mix").i("DJ rápido: esperando el plan de %s -> %s a %d ms (trozo hasta %d)",
                        current.id, candidate.next.id, posMs, activeAdhd.endMs)
                }
                val plannedAction = if (waitPlan) TransitionAction.None else DesktopTransitionPlanner.evaluate(
                    positionMs = posMs,
                    durationMs = state.durationMs,
                    playing = state.playing,
                    buffering = state.buffering,
                    configuredFadeSeconds = fadeSeconds,
                    ramSaver = ramSaverEnabled,
                    crossfadeSupported = pcmSupported,
                    nextReady = candidate != null && !candidate.deck.state.value.buffering,
                    adhdSegment = activeAdhd,
                    plan = candidate?.plan,
                    outgoingSections = outSections,
                )
                val fallback = if (fallbackEnabled && canPrepareCrossfade) DjCrossfadeFallback.window(
                    state.durationMs, activeAdhd?.endMs ?: state.durationMs, length, outSections,
                ) else null
                val action = if (waitPlan) TransitionAction.None else DesktopTransitionPlanner.withFallback(
                    plannedAction, fallback, posMs,
                    state.playing && !state.buffering && candidate?.deck?.state?.value?.buffering == false,
                    candidate?.plan,
                )
                if (!bridgeArmed) {
                    when (action) {
                        is TransitionAction.StartCrossfade -> if (candidate != null) {
                            val selected = candidate
                            fading = scope.launch { performCrossfade(selected, action, nextMixIndex()) }
                        }
                        TransitionAction.FinishTrackNow -> {
                            val trackKey = "$currentIndex:${current.id}"
                            if (finishedAdhdTrackKey != trackKey) {
                                finishedAdhdTrackKey = trackKey
                                finishFadeJob = scope.launch {
                                    val actual = engine.state.value
                                    if (SongSections.safeExitAt(actual.positionMs, sectionsOf(current.id), actual.durationMs, 260L) > actual.positionMs) {
                                        finishedAdhdTrackKey = null
                                        return@launch
                                    }
                                    // Atenuación breve para no cortar en seco si la siguiente no estaba lista.
                                    val steps = 6
                                    for (step in 1..steps) {
                                        if (engine.state.value.idOrNull() != current.id) return@launch
                                        fadeIn = 1f - step.toFloat() / steps.toFloat()
                                        applyDeckGains()
                                        delay(20L)
                                    }
                                    // Dejar vaciar el buffer de hardware (~128 ms) en silencio antes de cerrar la línea.
                                    delay(140L)
                                    onTrackFinished()
                                }
                            }
                        }
                        TransitionAction.None -> Unit
                    }
                }
            }
            // Null también mientras se oye el final del puente (1,5 s): `shortLead`, abajo, espera ese rato. Con los 4 s de
            // LIVE_FADE_LEAD_MS aún da tiempo a vaciar la salida; no alargarlo.
            val mix = if (!canPrepareCrossfade || length <= 0 || key == null || next == null || fading?.isActive == true || engine.isBridgeHeard) null else {
                val ready = preparedNext?.takeIf { it.currentId == current?.id && it.next.id == next.id }
                val armedSummary = armedBridgeInfo?.takeIf {
                    current != null && it.first == Triple(current.id, currentIndex, next.id) &&
                        engine.hasArmedBridgeFor(current.id, next.id)
                }?.second
                val rendering = bridgeRenderJob?.isActive == true ||
                    bridgePrefetch?.let { it.pairKey == Triple(current?.id, currentIndex, next.id) && it.job.isActive } == true
                val prepBusy = preparation?.isActive == true && preparingKey == key
                val liveProgress = activePrepProgress?.takeIf { it.nextId == next.id }
                if (armedSummary != null) {
                    if (activePrepProgress?.nextId == next.id) activePrepProgress = null
                    NextMix(
                        nextId = next.id,
                        startMs = armedSummary.spec.cueOutStartMs,
                        switchMs = armedSummary.spec.preRollStartMs + armedSummary.audibleSwitchMs,
                        style = armedSummary.spec.label,
                        ready = true,
                        progress = null,
                        markMs = engine.bridgeMarkMs(armedSummary.spec),
                    )
                } else {
                    val window = ready?.let {
                        DesktopTransitionPlanner.mixWindow(state.durationMs, fadeSeconds, ramSaverEnabled, pcmSupported, activeAdhd, it.plan,
                            current?.let { song -> sectionsOf(song.id) }.orEmpty())
                            ?: DjCrossfadeFallback.window(state.durationMs, activeAdhd?.endMs ?: state.durationMs, length,
                                current?.let { song -> sectionsOf(song.id) }.orEmpty())?.let { it.startMs to it.durationMs }
                    }
                    val planned = nextMixState(
                        nextId = next.id,
                        prepared = ready != null && !prepBusy,
                        window = window,
                        style = ready?.plan?.takeIf { it.fadeDurationMs > 0L && it.bridgeSpec?.style != DjBridgeStyle.OutroTail }?.label,
                        preparing = preparingKey == key || prepBusy,
                    )?.let { shown ->
                        // Su puente aún no está armado: si da tiempo, la marca ya va donde empezará a oírse.
                        val spec = DesktopTransitionPlanner.bridgeSpecFor(ready?.plan, state.durationMs,
                            current?.let { sectionsOf(it.id) }.orEmpty(), sectionsOf(next.id))
                        if (spec == null || !shown.ready || !smartMixEnabled || engine.currentPositionMs() >= spec.preRollStartMs ||
                            bridgeFailedPair == Triple(current?.id, currentIndex, next.id)) shown
                        else shown.copy(markMs = spec.markMs())
                    }
                    // Conservar los tiempos previstos mientras se renderiza el puente.
                    if (rendering || prepBusy) {
                        val fallbackProg = liveProgress ?: MixPrepProgress(
                            nextId = next.id,
                            stage = if (rendering) MixPrepStage.RenderingBridge else MixPrepStage.LoadingNext,
                            style = planned?.style,
                        )
                        (planned?.copy(ready = false, progress = fallbackProg)
                            ?: NextMix(next.id, null, null, fallbackProg.style, false, fallbackProg))
                    } else {
                        if (activePrepProgress?.nextId == next.id) activePrepProgress = null
                        planned?.copy(progress = null)
                    }
                }
            }
            if (_nextMix.value != mix) _nextMix.value = mix
            val posMs = engine.currentPositionMs()
            val mixStartMs = mix?.startMs
            // El puente lleva la mezcla ya hecha y aguanta con todo por delante; el fundido en vivo, no.
            engine.shortLead = fading?.isActive == true || tempoReturnJob?.isActive == true ||
                (mixStartMs != null && !engine.isPlayingBridge && armedBridgePair == null && mixStartMs - posMs < LIVE_FADE_LEAD_MS)
            val farFromMix = state.playing && !playbackBusy && preparedNext != null &&
                mixStartMs != null && (mixStartMs - posMs) > 35_000L && activeAdhd == null
            val waitMs = when {
                !state.playing && !playbackBusy -> 1_000L
                farFromMix -> 1_000L
                else -> 150L
            }
            withTimeoutOrNull(waitMs) { crossfadeWakeup.receive() }
        }
    }

    /** Descarga sesiones ONNX de stems ociosas (llamado por RamSaver al pasar a bandeja). */
    fun unloadStems() {
        runCatching { stemSeparator.unload() }
    }

    private fun DesktopAudioEngine.EngineState.idOrNull(): String? = _state.value.id

    private suspend fun prepareNext(current: SongItem, next: SongItem, generation: Long) {
        val withStemsLikely = stemSeparator.isAvailable && _stemMixMode.value.allows(dj != null)
        reportMixPrepProgress(
            MixPrepProgress(
                nextId = next.id,
                stage = MixPrepStage.LoadingNext,
                fraction = MixPrepProgress.globalFraction(MixPrepStage.LoadingNext, 0f, withStemsLikely),
            ),
        )
        val deck = decks.first { it !== engine && it !== outgoing }
        preparingDeck = deck
        deck.stop()
        var succeeded = false
        try {
            val duration = (next.duration ?: 0).takeIf { it > 0 }?.times(1000L) ?: 0L
            val activeDj = dj
            val adhdFadeMs = DesktopTransitionPlanner.effectiveAdhdCrossfadeMs(fadeSeconds, ramSaverEnabled)
            var nextSeg = if (activeDj?.mode == DjMode.Adhd && duration > 0L) {
                djMutex.withLock {
                    if (dj === activeDj) {
                        activeDj.adhdSegment(
                            next.toTrack(),
                            duration,
                            adhdFadeMs,
                            sectionsOf(next.id),
                            analysisCache.get(next.id),
                        )
                    } else null
                }
            } else null
            val initialPos = nextSeg?.startMs ?: 0L
            val tier = prefs.desktopStreamTier()
            val source = audioSource(next.id, tier).getOrThrow()
            val quality: Quality?
            val gain: Float
            if (source is AudioSource.Local) {
                quality = source.quality
                gain = gainForTrack(next.id, source.loudnessDb)
                if (!deck.loadLocalFile(source.file, duration, playWhenReady = false, initialPositionMs = initialPos, trackId = next.id)) return
            } else {
                val stream = (source as AudioSource.Remote).stream
                currentCoroutineContext().ensureActive()
                quality = stream.quality
                gain = gainForTrack(next.id, stream.loudnessDb)
                deck.loadAndPlay(
                    cacheKey = tier.key(next.id),
                    streamUrl = stream.url,
                    headers = stream.headers,
                    contentLength = stream.contentLength,
                    durationMs = duration,
                    codec = stream.quality.codec,
                    playWhenReady = false,
                    initialPositionMs = initialPos,
                    trackId = next.id,
                    renew = { renewed(next.id, tier, stream) },
                )
            }
            // Si la bajada falla deja de cargar sin llegar al final: no se esperan los 90 s para volver a probar.
            val ready = withTimeoutOrNull(90_000) {
                deck.state.first { st ->
                    reportMixPrepProgress(
                        MixPrepProgress(
                            nextId = next.id,
                            stage = MixPrepStage.LoadingNext,
                            fraction = MixPrepProgress.globalFraction(
                                MixPrepStage.LoadingNext,
                                st.bufferedFraction.coerceIn(0f, 1f),
                                withStemsLikely,
                            ),
                        ),
                    )
                    !st.buffering
                }.bufferedFraction >= 1f || deck.isStreaming
            } == true
            if (!ready) return
            val provisional = PreparedNext(current.id, next, deck, quality, gain, nextSeg, null)
            withContext(scope.coroutineContext.minusKey(Job)) {
                if (preparationGeneration.get() == generation && preparingKey == (current.id to next.id) && activeDeck.value !== deck) {
                    preparedNext = provisional
                    failedPrepareKey = null
                    succeeded = true
                }
            }
            if (!succeeded) return

            // Las dos pistas comparten un plazo. No gastar la ventana de preparación esperando análisis lentos.
            val waitStart = System.nanoTime()
            suspend fun awaitAnalysis(id: String) {
                val work = inFlightAnalyses[id] ?: return
                val elapsed = (System.nanoTime() - waitStart) / 1_000_000L
                val end = _adhdSegment.value?.endMs ?: engine.state.value.durationMs
                val wait = analysisWaitMs(end - engine.currentPositionMs(), elapsed)
                if (wait > 0) withTimeoutOrNull(wait) { work.await() }
            }
            val curCachedAnalysis = analysisCache.get(current.id)
            if (curCachedAnalysis?.isCurrentWhole != true && inFlightAnalyses.containsKey(current.id)) {
                reportMixPrepProgress(
                    MixPrepProgress(
                        nextId = next.id,
                        stage = MixPrepStage.Analyzing,
                        fraction = MixPrepProgress.globalFraction(MixPrepStage.Analyzing, 0f, withStemsLikely),
                    ),
                )
                awaitAnalysis(current.id)
            }
            val nextCachedAnalysis = analysisCache.get(next.id)
            if (!LongAudio.analyzedEnough(nextCachedAnalysis)) {
                reportMixPrepProgress(
                    MixPrepProgress(
                        nextId = next.id,
                        stage = MixPrepStage.Analyzing,
                        fraction = MixPrepProgress.globalFraction(MixPrepStage.Analyzing, 0.1f, withStemsLikely),
                    ),
                )
                // Sin análisis o con uno de antes de MIN_COMPAT (2.4.0 lo rehacía; el primer arreglo solo si no había nada):
                // se lanza en segundo plano y se espera lo que dé el plazo. Si acaba después, [refreshBridgeAnalysis]
                // rehace el plan con él (en DJ rápido, esperar los ~12 s del análisis dejaba la mezcla sin plan).
                val stale = nextCachedAnalysis == null ||
                    nextCachedAnalysis.analysisVersion < io.github.iaguito22.oto.dj.AudioMetrics.MIN_COMPAT_VERSION
                val ownWork = if (stale && !inFlightAnalyses.containsKey(next.id)) {
                    deck.cachedAudioFile()?.let { cached -> scope.async(Dispatchers.IO) { runCatching { deck.analyzeSync(cached, next.id) }.getOrNull() } }
                } else null
                if (ownWork != null) {
                    val end = _adhdSegment.value?.endMs ?: engine.state.value.durationMs
                    val wait = analysisWaitMs(end - engine.currentPositionMs(), (System.nanoTime() - waitStart) / 1_000_000L)
                    if (wait > 0) withTimeoutOrNull(wait) { ownWork.await() }
                } else {
                    awaitAnalysis(next.id)
                }
            }
            val actualNextDur = deck.state.value.durationMs.takeIf { it > 0L } ?: duration
            if (activeDj?.mode == DjMode.Adhd && actualNextDur > 0L) {
                val updatedSeg = djMutex.withLock {
                    if (dj === activeDj) {
                        activeDj.adhdSegment(
                            next.toTrack(),
                            actualNextDur,
                            adhdFadeMs,
                            sectionsOf(next.id),
                            analysisCache.get(next.id),
                        )
                    } else null
                }
                if (updatedSeg != null) nextSeg = updatedSeg
            }

            reportMixPrepProgress(
                MixPrepProgress(
                    nextId = next.id,
                    stage = MixPrepStage.Planning,
                    fraction = MixPrepProgress.globalFraction(MixPrepStage.Planning, 0.5f, withStemsLikely),
                ),
            )
            val revision = analysisRevision.get()
            val coverage = bridgeAnalysis(current.id, next.id)
            val plan = planTransition(current, next, activeDj, nextSeg, actualNextDur)
            if (plan != null) Timber.tag("oto.mix").i(
                "Plan %s → %s: %s, modo=%s, análisis enteros=%s/%s, pulso fiable=%s/%s, separación=%s, modelo=%s",
                current.id, next.id, plan.bridgeSpec?.style?.label ?: plan.label, activeDj?.mode ?: "lista",
                coverage.outgoingComplete, coverage.incomingComplete, plan.outgoingAudio?.beatReliable,
                plan.incomingAudio?.beatReliable, _stemMixMode.value, stemSeparator.isAvailable,
            )

            withContext(scope.coroutineContext.minusKey(Job)) {
                if (preparationGeneration.get() == generation && preparedNext === provisional && fading?.isActive != true) {
                    preparedNext = provisional.copy(adhdSegment = nextSeg, plan = plan, analysis = coverage, revision = revision)
                    if (activeDj?.mode == DjMode.Club && plan != null) {
                        activeDj.lockBridge(next.id)
                    }
                    val hasActiveBridgePrefetch = plan?.bridgeSpec?.let { spec ->
                        DjBridgeRenderer.wantsStems(spec) && stemSeparator.isAvailable && _stemMixMode.value.allows(activeDj != null)
                    } == true
                    if (!hasActiveBridgePrefetch) {
                        reportMixPrepProgress(null)
                    }
                    wakeCrossfadeWatcher()
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "No se pudo preparar la siguiente canción para el fundido")
            if (UnplayableTracks.isUnplayable(error)) {
                // No se reintenta cada 5 s (cada intento es una petición a YouTube): se apunta y la mezcla va a la de después.
                unplayable += next.id
                Timber.tag("oto.mix").i("«%s» (%s) no está disponible: la mezcla irá a la siguiente", next.title, next.id)
            }
        } finally {
            if (preparationGeneration.get() == generation) {
                if (!succeeded && preparedNext?.deck !== deck) {
                    failedPrepareKey = current.id to next.id
                    failedPrepareAtMs = System.currentTimeMillis()
                    if (preparingKey == (current.id to next.id)) preparingKey = null
                    reportMixPrepProgress(null)
                }
                if (preparedNext?.deck !== deck && activeDeck.value !== deck && outgoing !== deck) {
                    deck.stop()
                    deck.setGain(volumeGain())
                }
                if (preparingDeck === deck) preparingDeck = null
                wakeCrossfadeWatcher()
                resumeScoutAfterMixPrep(currentCoroutineContext()[Job])
            }
        }
    }

    private var tailJob: Pair<String, Job>? = null

    /**
     * El final de un audio largo, para mezclarlo con la siguiente: se analiza al acercarse, cuando ya se baja porque va a
     * sonar. El plan se rehace con él ([refreshBridgeAnalysis]).
     */
    private fun analyzeTail(id: String, state: DesktopAudioEngine.EngineState) {
        val total = state.durationMs
        if (!LongAudio.isLong(total) || state.buffering || engine.currentPositionMs() < total - LongAudio.AHEAD_MS || !wantsAnalysis()) return
        if (tailJob?.first == id && tailJob?.second?.isActive == true || analysisCache.outgoing(id)?.isCurrentWhole == true) return
        val file = engine.cachedAudioFile() ?: return
        if (tailFailed == id) return
        tailJob?.second?.cancel()
        tailJob = id to scope.launch(PrepWork.dispatcher) {
            val from = total - LongAudio.EDGE_MS
            try {
                val session = AudioAnalyzer.Session(id, 48_000, 2)
                DesktopBeat.analyze(file = file, cancelled = { !isActive }, fromMs = from, onChunk = { samples, count -> session.feedSamples(samples, count) })
                val part = session.finish(cancelled = { !isActive })
                currentCoroutineContext().ensureActive()
                if (part.durationMs < LongAudio.EDGE_MS / 2) { tailFailed = id; return@launch }
                analysisCache.putTail(LongAudio.tail(part, from, total))
                analysisRevision.incrementAndGet()
                Timber.tag("oto.mix").i("Final de %s analizado: %.0f BPM, %d pulsos", id, part.bpm ?: 0.0, part.beatGrid.size)
                wakeCrossfadeWatcher()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                tailFailed = id
                Timber.w(error, "No se pudo analizar el final de %s", id)
            }
        }
    }
    @Volatile private var tailFailed: String? = null

    private fun wantsAnalysis(): Boolean = !ramSaverEnabled && (dj != null || smartMixEnabled || fadeSeconds > 0 || mixChoice != true)

    private fun bridgeAnalysis(a: String, b: String): BridgeAnalysis {
        return BridgeAnalysis(analysisCache.outgoing(a)?.isCurrentWhole == true, LongAudio.analyzedEnough(analysisCache.get(b)), hasSyncedLyrics(a), hasSyncedLyrics(b))
    }

    private fun hasSyncedLyrics(id: String): Boolean = lyricsStore.peekAligned(id) is Lyrics.Synced

    /**
     * La letra de alguna llegó después del plan (en DJ rápido el plan se hace a los pocos segundos y la de la siguiente
     * se busca a la vez). El móvil replanea al cambiar la letra (`MixKey`); el PC solo lo hacía si el plan pisaba un
     * estribillo, y mezclaba sin mirar la voz.
     */
    private fun lyricsArrived(current: SongItem, candidate: PreparedNext): Boolean =
        (!candidate.analysis.outgoingLyrics && hasSyncedLyrics(current.id)) ||
            (!candidate.analysis.incomingLyrics && hasSyncedLyrics(candidate.next.id))

    /** El análisis puede terminar después del plazo de preparación. Mantener el plan anterior hasta validar el nuevo. */
    private fun refreshBridgeAnalysis(current: SongItem, old: PreparedNext) {
        val revision = analysisRevision.get()
        val activeDj = dj
        val next = old.next
        refreshJob = scope.launch {
            val coverage = withContext(Dispatchers.IO) { bridgeAnalysis(current.id, next.id) }
            if (preparedNext !== old) return@launch
            val checked = old.copy(revision = revision, analysis = coverage)
            preparedNext = checked
            if (!coverage.improves(old.analysis) || old.revisions >= 2 || !smartMixEnabled) return@launch
            val oldSpec = old.plan?.bridgeSpec
            if (oldSpec != null && DjBridgePlanner.isLongClub(oldSpec)) return@launch
            // DJ rápido: con la letra o el análisis entero de B, su trozo se vuelve a elegir (el móvil lo hace igual,
            // `ensureAdhdSegment`); la entrada de B aún no ha sonado.
            val nextDur = old.deck.state.value.durationMs
            val nextSeg = if (activeDj?.mode == DjMode.Adhd && old.adhdSegment != null && nextDur > 0L &&
                (coverage.incomingLyrics != old.analysis.incomingLyrics || coverage.incomingComplete != old.analysis.incomingComplete)
            ) {
                activeDj.adhdSegment(next.toTrack(), nextDur, DesktopTransitionPlanner.effectiveAdhdCrossfadeMs(fadeSeconds, ramSaverEnabled),
                    sectionsOf(next.id), analysisCache.get(next.id)) ?: old.adhdSegment
            } else old.adhdSegment
            val updated = withContext(Dispatchers.Default) {
                planTransition(current, next, activeDj, nextSeg, nextDur, reuseWork = false)
            } ?: return@launch
            val spec = DesktopTransitionPlanner.bridgeSpecFor(updated, engine.state.value.durationMs,
                sectionsOf(current.id), sectionsOf(next.id)) ?: return@launch
            if (spec == oldSpec || preparedNext !== checked || dj !== activeDj || !smartMixEnabled ||
                engine.isPlayingBridge || fading?.isActive == true || armedBridgePair != null ||
                bridgeRenderJob?.isActive == true || bridgePrefetch?.job?.isCompleted == true
            ) return@launch
            val pos = engine.currentPositionMs()
            val estimate = if (DjBridgeRenderer.wantsStems(spec)) {
                DjBridgeRenderer.estimateTransitionStemsMs(spec,
                    stemSeparator.msPerChunk ?: StemTiming.DESKTOP_FALLBACK_MS_PER_CHUNK, stemSeparator, current.id, next.id)
            } else 0L
            val oldStart = oldSpec?.preRollStartMs ?: old.plan?.outgoingFadeStartMs ?: return@launch
            if (!canRefreshBridge(oldStart - pos, spec.preRollStartMs - pos, estimate,
                    oldSpec?.useStems == true && !spec.useStems, old.revisions)) return@launch
            bridgePrefetch?.job?.cancel()
            bridgePrefetch = null
            preparedNext = checked.copy(plan = updated, adhdSegment = nextSeg, revisions = old.revisions + 1)
            Timber.tag("oto.mix").i("Plan rehecho %s -> %s (análisis enteros %s/%s, letra %s/%s): %s → %s, quedan %d ms",
                current.id, next.id, coverage.outgoingComplete, coverage.incomingComplete, coverage.outgoingLyrics, coverage.incomingLyrics, oldSpec?.style?.label ?: "fundido", spec.style.label, spec.preRollStartMs - pos)
            wakeCrossfadeWatcher()
        }
    }

    private suspend fun planTransition(
        current: SongItem, next: SongItem, activeDj: Dj?, nextSeg: AdhdSegment?,
        actualNextDur: Long, reuseWork: Boolean = true,
        /** Sin el candado del DJ: desde el bucle de mezclas, que no puede esperar a una revisión de la cola. */
        locked: Boolean = true,
    ): DjTransitionPlan? {
        val curDurMs = engine.state.value.durationMs
        val curAdhd = if (activeDj?.mode == DjMode.Adhd && fullOnceTrackId != current.id) _adhdSegment.value else null
        // Como el móvil: en DJ rápido, la mezcla del trozo; en el DJ, la de Ajustes o 3 s si es 0.
        val configuredFadeMs = DesktopTransitionPlanner.planFadeMs(fadeSeconds, curAdhd, activeDj != null)
        return if (activeDj != null && smartMixEnabled) {
            suspend fun <T> maybeLocked(block: suspend () -> T): T = if (locked) djMutex.withLock { block() } else block()
            maybeLocked {
                if (dj === activeDj) {
                    val stemsOkNow = stemSeparator.isAvailable && _stemMixMode.value.allows(true)
                    withStemDeadline(current.id, next.id, stemsOkNow, reuseWork) { stems -> activeDj.prepareTransitionPlan(
                        outgoing = current.toTrack(),
                        incoming = next.toTrack(),
                        outgoingDurationMs = curDurMs,
                        configuredFadeMs = configuredFadeMs,
                        tandaChanged = djTandas[current.id] != null && djTandas[next.id] != null && djTandas[current.id] != djTandas[next.id],
                        outgoingAdhd = curAdhd,
                        incomingAdhd = nextSeg,
                        outgoingVocals = sectionsOf(current.id),
                        incomingVocals = sectionsOf(next.id),
                        outgoingLyrics = lyricsStore.peekAligned(current.id) as? Lyrics.Synced,
                        incomingLyrics = lyricsStore.peekAligned(next.id) as? Lyrics.Synced,
                        incomingDurationMs = actualNextDur,
                        autoLength = smartMixEnabled,
                        recentStyles = recentStylesSnapshot(),
                        stemsAvailable = stems,
                        longClubFromMs = longClubFromMs(current.id, next.id),
                    )() }
                } else null
            }
        } else if (smartMixEnabled) {
            val stemsOkNow = stemSeparator.isAvailable && _stemMixMode.value.allows(false)
            withStemDeadline(current.id, next.id, stemsOkNow, reuseWork) { stems -> DjTransitionPlanner.plan(
                outgoingDurationMs = curDurMs,
                configuredFadeMs = configuredFadeMs,
                outgoingAudio = analysisCache.outgoing(current.id),
                incomingAudio = analysisCache.get(next.id),
                outgoingAdhd = null,
                incomingAdhd = null,
                outgoingVocals = sectionsOf(current.id),
                incomingVocals = sectionsOf(next.id),
                outgoingLyrics = lyricsStore.peekAligned(current.id) as? Lyrics.Synced,
                incomingLyrics = lyricsStore.peekAligned(next.id) as? Lyrics.Synced,
                incomingDurationMs = actualNextDur,
                autoLength = true,
                incomingFromStart = false,
                recentStyles = recentStylesSnapshot(),
                stemsAvailable = stems,
            ) }
        } else null
    }

    private fun launchArmedBridge(
        pairKey: Triple<String, Int, String>,
        outgoing: SongItem,
        candidate: PreparedNext,
        nextIndex: Int,
        outgoingDurMs: Long,
        spec: DjBridgeSpec,
    ) {
        val outFile = engine.cachedAudioFile() ?: return
        val inFile = candidate.deck.cachedAudioFile() ?: return
        val inDurMs = candidate.deck.state.value.durationMs
        val gainA = currentLoudnessGain
        val gainB = candidate.gain
        val allowStems = stemSeparator.isAvailable && _stemMixMode.value.allows(dj != null)
        val prefetched = bridgePrefetch?.takeIf { it.pairKey == pairKey && it.spec == spec }
        if (prefetched == null) {
            // Registro del 20/12: «adelantados: listos» y luego «al armar: sin llegar en 0 ms». Que se vea por qué.
            bridgePrefetch?.let { old ->
                Timber.tag("oto.mix").i(
                    "Stems adelantados %s -> %s descartados al armar: %s (%s → %s, preRoll %d → %d ms)",
                    pairKey.first, pairKey.third, if (old.pairKey != pairKey) "otra pareja o índice" else "el plan cambió",
                    old.spec.style.label, spec.style.label, old.spec.preRollStartMs, spec.preRollStartMs,
                )
            }
            bridgePrefetch?.job?.cancel()
            bridgePrefetch = null
        }

        bridgeRenderJob?.cancel()
        val longClub = DjBridgePlanner.isLongClub(spec)
        val styleLabel = spec.label
        val willUseStems = allowStems && DjBridgeRenderer.wantsStems(spec)
        bridgeRenderJob = scope.launch(Dispatchers.IO) {
            try {
                // Lo preparado antes (tramos + stems, o el Club largo ya hecho) se espera como mucho hasta que haga falta
                // armar el puente.
                val waitMs = StemTiming.budgetMs(spec.preRollStartMs - engine.currentPositionMs(), STEM_RENDER_RESERVE_MS)
                val inputs = prefetched?.let { pre ->
                    withTimeoutOrNull(waitMs.coerceAtLeast(1L)) { runCatching { pre.job.await() }.getOrNull() }
                        .also { if (it == null) pre.job.cancel() }
                }
                currentCoroutineContext().ensureActive()
                val armed = if (longClub) {
                    // El Club largo solo sale del proceso aparte: en Oto (512 MB) no cabe.
                    val long = inputs?.long
                    if (long == null) {
                        blockLongClub(pairKey, if (prefetched == null) "sin preparar a tiempo" else "no llegó a tiempo")
                        return@launch
                    }
                    bridgePrefetch = null
                    reportMixPrepProgress(
                        MixPrepProgress(
                            nextId = candidate.next.id,
                            stage = MixPrepStage.Arming,
                            fraction = MixPrepProgress.globalFraction(MixPrepStage.Arming, 0.4f, withStems = true),
                            style = styleLabel,
                        ),
                    )
                    val r = long.bridge
                    val pre12 = withContext(Dispatchers.Default) {
                        DjAlign.stereoToMono12k(r.stereoPcm, 0, r.preRollFrames, r.sampleRate)
                    }
                    ArmedRender(r, pre12, long.syncRef12k to long.syncRefOriginMs, usedStems = true)
                } else {
                    val slices = inputs?.let { i -> i.sliceA?.let { a -> i.sliceB?.let { b -> a to b } } }
                        ?: run {
                            reportMixPrepProgress(
                                MixPrepProgress(
                                    nextId = candidate.next.id,
                                    stage = MixPrepStage.DecodingSlices,
                                    fraction = MixPrepProgress.globalFraction(MixPrepStage.DecodingSlices, 0.3f, willUseStems),
                                    style = styleLabel,
                                ),
                            )
                            decodeForBridge(spec, outFile, inFile, outgoingDurMs, inDurMs, pairKey, willUseStems)
                        }
                    currentCoroutineContext().ensureActive()
                    if (slices == null) {
                        bridgeFailedPair = pairKey
                        return@launch
                    }
                    val (sliceA, sliceB) = slices

                    var stemsA: SeparatedStems? = null
                    var stemsB: SeparatedStems? = null
                    if (inputs != null) {
                        // Separados antes; si entretanto se apagaron los stems en Ajustes, no se usan.
                        if (allowStems) {
                            stemsA = inputs.stemsA
                            stemsB = inputs.stemsB
                        }
                    } else if (DjBridgeRenderer.wantsStems(spec) && allowStems) {
                        val budget = StemTiming.budgetMs(spec.preRollStartMs - engine.currentPositionMs(), STEM_RENDER_RESERVE_MS)
                        val stems = separateBridgeStems(spec, sliceA, sliceB, outgoing.id, candidate.next.id, budget, "al armar")
                        stemsA = stems.first
                        stemsB = stems.second
                        currentCoroutineContext().ensureActive()
                    }
                    bridgePrefetch = null

                    reportMixPrepProgress(
                        MixPrepProgress(
                            nextId = candidate.next.id,
                            stage = MixPrepStage.RenderingBridge,
                            fraction = MixPrepProgress.globalFraction(MixPrepStage.RenderingBridge, 0.2f, willUseStems),
                            style = styleLabel,
                        ),
                    )
                    val (rendered, preRoll12k, syncRefB) = withContext(PrepWork.dispatcher) {
                        val r = DjBridgeRenderer.renderSliceBridge(
                            spec = spec,
                            sliceA = sliceA.stereoPcm,
                            sliceAOriginMs = sliceA.originMs,
                            sliceB = sliceB.stereoPcm,
                            sliceBOriginMs = sliceB.originMs,
                            gainA = gainA,
                            gainB = gainB,
                            stemsA = stemsA,
                            stemsB = stemsB,
                        )
                        reportMixPrepProgress(
                            MixPrepProgress(
                                nextId = candidate.next.id,
                                stage = MixPrepStage.Arming,
                                fraction = MixPrepProgress.globalFraction(MixPrepStage.Arming, 0.5f, willUseStems),
                                style = styleLabel,
                            ),
                        )
                        val pre12 = DjAlign.stereoToMono12k(r.stereoPcm, 0, r.preRollFrames, r.sampleRate)
                        Triple(r, pre12, bridgeSyncRef(r, sliceB))
                    }
                    val usedStems = stemsA != null || stemsB != null
                    stemsA = null
                    stemsB = null
                    ArmedRender(rendered, preRoll12k, syncRefB, usedStems)
                }
                val rendered = armed.bridge
                val preRoll12k = armed.preRoll12k
                val syncRefB = armed.syncRefB
                val usedStems = armed.usedStems

                currentCoroutineContext().ensureActive()
                // El puente se une a lo que se está escribiendo, que va por delante de lo que suena.
                val curEnginePos = engine.currentPositionMs() + (engine.pendingOutputMs() - PcmOutput.SHORT_LEAD_MS).coerceAtLeast(0L)
                val stillValid = djIndexGate.locked {
                    currentIndex == pairKey.second &&
                        songQueue.getOrNull(currentIndex)?.id == pairKey.first &&
                        nextMixIndex() == nextIndex &&
                        songQueue.getOrNull(nextIndex)?.id == pairKey.third &&
                        preparedNext?.plan?.bridgeSpec == spec &&
                        spec.canJoinAfterSeek(curEnginePos) &&
                        fading?.isActive != true
                }
                if (!stillValid) return@launch

                val activeDj = dj
                var switchCommitted = false
                engine.armBridge(
                    DesktopAudioEngine.ArmedBridge(
                        outgoingTrackId = outgoing.id,
                        incomingTrackId = candidate.next.id,
                        nextFile = StreamedAudio.of(inFile)?.file ?: inFile,
                        nextDurationMs = inDurMs,
                        bridge = rendered,
                        preRoll12k = preRoll12k,
                        syncRefB12k = syncRefB.first,
                        syncRefBOriginMs = syncRefB.second,
                        volumeScale = { (volumeGain() * transportGain).coerceIn(0f, 2f) },
                        nextGain = { candidate.gain },
                        onAudibleSwitch = {
                            if (switchCommitted) return@ArmedBridge
                            switchCommitted = true
                            recordBridgeStyle(spec.style)
                            Timber.tag("oto.mix").i(
                                "Puente exacto %s -> %s (%s): audible=%d ms, stems=%s, %s",
                                outgoing.id, candidate.next.id, spec.style.label, rendered.audibleSwitchMs,
                                usedStems, spec.tempoNote,
                            )
                            val song = candidate.next
                            djIndexGate.locked {
                                if (currentIndex == pairKey.second && songQueue.getOrNull(nextIndex)?.id == song.id) {
                                    recordPlayProgress(completed = false, mixOut = spec.cueOutStartMs to spec.transitionDurationMs)
                                    preparedNext = null; preparation = null; preparingKey = null
                                    currentIndex = nextIndex
                                    currentLoudnessGain = candidate.gain
                                    fullOnceTrackId = null
                                    _djFullOnce.value = false
                                    val enteredAt = spec.entryInMs
                                    _adhdSegment.value = candidate.adhdSegment?.enteredAt(enteredAt)
                                    _djTanda.value = if (activeDj != null) djTandas[song.id] else null
                                    currentTrackStartOffsetMs = enteredAt
                                    finishedAdhdTrackKey = null
                                    showQuality(song.id, candidate.quality)
                                    _state.value = playingNow(song, playing = true, buffering = false, durationMs = inDurMs)
                                    syncQueueFlow()
                                }
                            }
                            scope.launch {
                                if (activeDj != null) {
                                    djMutex.withLock {
                                        if (dj === activeDj) {
                                            commitDjQueueAdvanceLocked(activeDj, song.id)
                                            activeDj.noteTanda(song.id)?.let { _djTanda.value = it }
                                        }
                                    }
                                }
                                candidate.deck.takeIf { it !== engine }?.let { d ->
                                    d.stop(); d.resetMixBands(); d.setTempo(1f); d.setGain(volumeGain())
                                }
                                prefs.addHeard(song.toHeard())
                                fetchLyrics(song)
                                maybeReplenishQueue()
                            }
                        },
                        onBridgeComplete = {
                            armedBridgePair = null
                            armedBridgeInfo = null
                            preparingKey = null
                            scope.launch { maybeReplenishQueue() }
                        },
                        onBridgeFailed = {
                            armedBridgePair = null
                            armedBridgeInfo = null
                            bridgeFailedPair = pairKey
                        },
                    ),
                )
                armedBridgePair = pairKey
                armedBridgeInfo = pairKey to rendered
                reportMixPrepProgress(null)
                wakeCrossfadeWatcher()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (err: Exception) {
                Timber.w(err, "No se pudo preparar puente pre-renderizado; usando respaldo en vivo")
                bridgeFailedPair = pairKey
                armedBridgePair = null
                armedBridgeInfo = null
            } finally {
                if (activePrepProgress?.nextId == candidate.next.id) reportMixPrepProgress(null)
                wakeCrossfadeWatcher()
                resumeScoutAfterMixPrep(currentCoroutineContext()[Job])
            }
        }
    }

    private suspend fun decodeForBridge(
        spec: DjBridgeSpec, outFile: File, inFile: File, outDuration: Long, inDuration: Long,
        pair: Triple<String, Int, String>, useStems: Boolean,
    ): Pair<DecodedSlice, DecodedSlice>? = coroutineScope {
        if (useStems) {
            val estimate = DjBridgeRenderer.estimateTransitionStemsMs(spec,
                stemSeparator.msPerChunk ?: StemTiming.DESKTOP_FALLBACK_MS_PER_CHUNK, stemSeparator, pair.first, pair.third)
            val budget = StemTiming.budgetMs(spec.preRollStartMs - engine.currentPositionMs(), STEM_RENDER_RESERVE_MS)
            if (shouldWarmDesktopStems(estimate, budget, DjBridgePlanner.isLongClub(spec))) {
                launch { stemSeparator.warmUp() }
            }
        }
        decodeBridgeSlices(spec, outFile, inFile, outDuration, inDuration)
    }

    private class BridgeInputs(
        val sliceA: DecodedSlice?,
        val sliceB: DecodedSlice?,
        val stemsA: SeparatedStems?,
        val stemsB: SeparatedStems?,
        /** DJ Club largo: el puente entero, hecho en el proceso aparte ([LongBridgeWorker]). */
        val long: LongBridgeResult? = null,
    )

    private class ArmedRender(
        val bridge: RenderedDjBridge,
        val preRoll12k: FloatArray,
        val syncRefB: Pair<FloatArray, Long>,
        val usedStems: Boolean,
    )

    /** Pareja (A, B) en la que el Club largo no llegó: se planea sin él. */
    @Volatile private var longClubBlocked: Pair<String, String>? = null

    /** El Club largo no llegó para esta pareja: se vuelve a planear sin él (el corto de siempre). */
    private fun blockLongClub(pairKey: Triple<String, Int, String>, why: String) {
        longClubBlocked = pairKey.first to pairKey.third
        Timber.tag("oto.mix").i("Club largo %s -> %s: %s; vuelve el corto", pairKey.first, pairKey.third, why)
    }

    private class BridgePrefetch(
        val pairKey: Triple<String, Int, String>,
        val spec: DjBridgeSpec,
        val job: Deferred<BridgeInputs?>,
    )

    /**
     * Con stems, el plan se queda con ellos si llegan a su propio pre-roll ([StemDeadline]), contando lo ya separado (caché
     * en disco). Antes se exigía que lo que quedaba de A diese para la peor mezcla posible.
     * El Club largo tiene su propia salida ([blockLongClub]).
     */
    private fun withStemDeadline(outgoingId: String, incomingId: String, stemsOk: Boolean, reuseWork: Boolean = true, plan: (Boolean) -> DjTransitionPlan): DjTransitionPlan {
        val prefetch = bridgePrefetch
        val inProgress = reuseWork && prefetch != null && prefetch.pairKey.first == outgoingId && prefetch.pairKey.third == incomingId &&
            prefetch.spec.useStems && !prefetch.job.isCancelled
        val position = engine.currentPositionMs()
        return StemDeadline.plan(
            stemsOk = stemsOk,
            stemWorkInProgress = inProgress,
            positionMs = position,
            msPerChunk = stemSeparator.msPerChunk,
            fallbackMsPerChunk = StemTiming.DESKTOP_FALLBACK_MS_PER_CHUNK,
            reserveMs = STEM_RENDER_RESERVE_MS,
            estimateMs = { spec, perChunk ->
                if (DjBridgePlanner.isLongClub(spec)) 0L
                else DjBridgeRenderer.estimateTransitionStemsMs(spec, perChunk, stemSeparator, outgoingId, incomingId).also { estimate ->
                    val budget = StemTiming.budgetMs(spec.preRollStartMs - position, STEM_RENDER_RESERVE_MS)
                    if (estimate > budget) Timber.tag("oto.mix").i(
                        "Descartado por plazo %s → %s: %s, stems estimados=%d ms, disponibles=%d ms",
                        outgoingId, incomingId, spec.style.label, estimate, budget,
                    )
                }
            },
            plan = plan,
        )
    }

    /**
     * DJ Club largo (~1 min, solo en el PC): desde qué punto de A puede empezar, para que sus stems (~2 min de separar a
     * 4 s por trozo) lleguen a tiempo. Fuera de DJ Club, con Ahorro de RAM o sin stems, nunca (`Long.MAX_VALUE`).
     */
    private fun longClubFromMs(outgoingId: String, incomingId: String): Long =
        if (dj?.mode != DjMode.Club || ramSaverEnabled || !stemSeparator.isAvailable || !_stemMixMode.value.allows(true) ||
            longClubBlocked == outgoingId to incomingId || !LongBridgeWorker.canLaunch
        ) {
            Long.MAX_VALUE
        } else {
            StemTiming.longClubFromMs(engine.state.value.positionMs, stemSeparator.msPerChunk, StemTiming.DESKTOP_FALLBACK_MS_PER_CHUNK)
        }

    /**
     * Separa los stems del puente con [budgetMs] de plazo para A y B juntas. Si ya se sabe lo que tarda un trozo y no
     * cabe, ni lo intenta (el puente sale con el recorte de voz por EQ). Deja el tiempo en `oto.mix`.
     */
    private suspend fun separateBridgeStems(
        spec: DjBridgeSpec,
        sliceA: DecodedSlice,
        sliceB: DecodedSlice,
        outgoingId: String,
        incomingId: String,
        requestedBudgetMs: Long,
        moment: String,
    ): Pair<SeparatedStems?, SeparatedStems?> {
        val perChunk = stemSeparator.msPerChunk
        val estimate = perChunk?.let {
            DjBridgeRenderer.estimateTransitionStemsMs(spec, it, stemSeparator, outgoingId, incomingId, sliceA.sampleRate)
        }
        // Ya en caché (p. ej. separados por adelantado): leerlos es inmediato, pero con menos de 1 s de plazo
        // `separateTransitionStems` ni miraba la caché y los tiraba («al armar: sin llegar en 0 ms», 20/12).
        val budgetMs = stemSeparationBudgetMs(estimate, requestedBudgetMs)
        if (budgetMs <= 0L) {
            Timber.tag("oto.mix").i("Stems %s -> %s (%s, %s): sin plazo; puente sin stems", outgoingId, incomingId, spec.style.label, moment)
            return null to null
        }
        if (estimate != null && estimate > budgetMs) {
            Timber.tag("oto.mix").i(
                "Stems %s -> %s (%s): no llegan (%s, estimados %d ms, quedan %d ms); recorte de voz por EQ",
                outgoingId, incomingId, spec.style.label, moment, estimate, budgetMs,
            )
            return null to null
        }
        val t0 = System.nanoTime()
        val styleLabel = spec.label
        val result = DjBridgeRenderer.separateTransitionStems(
            spec = spec,
            sliceA = sliceA.stereoPcm,
            sliceAOriginMs = sliceA.originMs,
            sliceB = sliceB.stereoPcm,
            sliceBOriginMs = sliceB.originMs,
            sampleRate = sliceA.sampleRate,
            separator = stemSeparator,
            cacheKeyBase = "${outgoingId}_${incomingId}_${spec.style.id}",
            timeoutMs = budgetMs,
            trackIdA = outgoingId,
            trackIdB = incomingId,
            onProgress = { done, total ->
                val stageFrac = if (total > 0) done.toFloat() / total else 0f
                reportMixPrepProgress(
                    MixPrepProgress(
                        nextId = incomingId,
                        stage = MixPrepStage.SeparatingStems,
                        fraction = MixPrepProgress.globalFraction(MixPrepStage.SeparatingStems, stageFrac, withStems = true),
                        stepDone = done,
                        stepTotal = total,
                        style = styleLabel,
                    ),
                )
            },
        )
        Timber.tag("oto.mix").i(
            "Stems %s -> %s (%s, %s, %s): %s en %d ms (plazo %d ms, %s ms/trozo)",
            outgoingId, incomingId, spec.style.label, moment, stemSeparator.activeProvider,
            if (result.first != null) "listos" else "sin llegar", (System.nanoTime() - t0) / 1_000_000L, budgetMs,
            stemSeparator.msPerChunk?.toString() ?: "?",
        )
        return result
    }

    /**
     * Separa los stems con antelación: en cuanto hay plan con stems y falta para la mezcla lo que tardaría separarla
     * (más el margen hasta armar el puente), decodifica los tramos y separa en segundo plano. El puente, al armarse
     * ([launchArmedBridge], a [BRIDGE_ARM_LEAD_MS] del preRoll), los reutiliza si el plan no cambió; si cambió, se tira
     * y se separa de nuevo con lo que quede. Antes se separaba al armar con 10 s fijos y no llegaba (11/12: 10,7–11,8 s
     * solo la ventana de A en este PC).
     */
    private fun maybePrefetchBridge(
        pairKey: Triple<String, Int, String>,
        spec: DjBridgeSpec,
        candidate: PreparedNext,
        positionMs: Long,
        outgoingDurMs: Long,
    ) {
        if (!DjBridgeRenderer.wantsStems(spec) || !stemSeparator.isAvailable || !_stemMixMode.value.allows(dj != null)) return
        val existing = bridgePrefetch
        if (existing != null && existing.pairKey == pairKey && existing.spec == spec) return
        val leftToPreRoll = spec.preRollStartMs - positionMs
        val perChunk = stemSeparator.msPerChunk ?: StemTiming.DESKTOP_FALLBACK_MS_PER_CHUNK
        val longClub = DjBridgePlanner.isLongClub(spec)
        val outgoingId = pairKey.first
        val incomingId = pairKey.third
        val estimate = DjBridgeRenderer.estimateTransitionStemsMs(spec, perChunk, stemSeparator, outgoingId, incomingId) +
            if (longClub) LongBridgeWorker.OVERHEAD_MS else 0L
        val slot01Locked = dj?.isBridgeLocked(incomingId) == true ||
            (preparedNext?.next?.id == incomingId && preparedNext?.plan != null)
        if (!StemTiming.shouldStartEarlyPrefetch(leftToPreRoll, BRIDGE_ARM_LEAD_MS, estimate, STEM_PREFETCH_MAX_LEAD_MS, slot01Locked)) {
            return
        }
        val outFile = engine.cachedAudioFile()?.takeIf { it.isFile } ?: return
        val inFile = candidate.deck.cachedAudioFile()?.takeIf { it.isFile } ?: return
        val inDurMs = candidate.deck.state.value.durationMs
        existing?.job?.cancel()
        val budget = StemTiming.budgetMs(leftToPreRoll, STEM_RENDER_RESERVE_MS)
        if (longClub && estimate > budget) {
            bridgePrefetch = null
            blockLongClub(pairKey, "no da tiempo (estimados $estimate ms, quedan $budget ms)")
            return
        }
        val gainA = currentLoudnessGain
        val gainB = candidate.gain
        val styleLabel = spec.label
        bridgePrefetch = BridgePrefetch(
            pairKey,
            spec,
            scope.async(Dispatchers.IO) {
                try {
                    if (longClub) {
                        reportMixPrepProgress(
                            MixPrepProgress(
                                nextId = incomingId,
                                stage = MixPrepStage.DecodingSlices,
                                fraction = MixPrepProgress.globalFraction(MixPrepStage.DecodingSlices, 0.2f, withStems = true),
                                style = styleLabel,
                            ),
                        )
                        val job = LongBridgeJob(
                            spec = spec, outFile = outFile, inFile = inFile, outgoingDurMs = outgoingDurMs, inDurMs = inDurMs,
                            gainA = gainA, gainB = gainB, cacheKeyBase = "${outgoingId}_${incomingId}_${spec.style.id}",
                            stemsDir = stemModelManager.modelsDir,
                            stemsCacheDir = File(OtoDirs.cacheDir, "stems-cache"),
                            trackIdA = outgoingId,
                            trackIdB = incomingId,
                            budgetMs = budget - LongBridgeWorker.OVERHEAD_MS / 2,
                        )
                        val long = LongBridgeWorker.render(
                            job = job,
                            parent = File(OtoDirs.cacheDir, "club-largo"),
                            onProgress = { stage, done, total ->
                                val sf = if (done != null && total != null && total > 0) done.toFloat() / total else 0.5f
                                reportMixPrepProgress(
                                    MixPrepProgress(
                                        nextId = incomingId,
                                        stage = stage,
                                        fraction = MixPrepProgress.globalFraction(stage, sf, withStems = true),
                                        stepDone = done,
                                        stepTotal = total,
                                        style = styleLabel,
                                    ),
                                )
                            },
                        ) { why ->
                            blockLongClub(pairKey, "falló aparte ($why)")
                        } ?: return@async null
                        Timber.tag("oto.mix").i(
                            "Club largo %s -> %s: listo aparte en %d ms (stems %d ms, %s ms/trozo, máximo %d MB)",
                            outgoingId, incomingId, long.totalMs, long.stemsMs, long.msPerChunk?.toString() ?: "?", long.maxHeapMb,
                        )
                        return@async BridgeInputs(null, null, null, null, long)
                    }
                    reportMixPrepProgress(
                        MixPrepProgress(
                            nextId = incomingId,
                            stage = MixPrepStage.DecodingSlices,
                            fraction = MixPrepProgress.globalFraction(MixPrepStage.DecodingSlices, 0.3f, withStems = true),
                            style = styleLabel,
                        ),
                    )
                    val slices = decodeForBridge(spec, outFile, inFile, outgoingDurMs, inDurMs, pairKey, true) ?: return@async null
                    val (sA, sB) = separateBridgeStems(spec, slices.first, slices.second, outgoingId, incomingId, budget, "adelantados")
                    BridgeInputs(slices.first, slices.second, sA, sB)
                } finally {
                    if (activePrepProgress?.nextId == incomingId) reportMixPrepProgress(null)
                    wakeCrossfadeWatcher()
                    resumeScoutAfterMixPrep(currentCoroutineContext()[Job])
                }
            },
        )
    }

    private suspend fun performCrossfade(next: PreparedNext, action: TransitionAction.StartCrossfade, nextIndex: Int) {
        val length = action.durationMs
        val simple = action.fallback
        val old = engine
        old.shortLead = true
        next.deck.shortLead = true
        val originalIndex = currentIndex
        val oldGain = currentLoudnessGain
        val deck = next.deck
        val plan = action.plan
        val startMs = plan?.incomingStartMs ?: next.adhdSegment?.startMs ?: 0L
        if (startMs != deck.state.value.positionMs) deck.seekTo(startMs)
        if (simple) Timber.tag("oto.mix").i(
            "Fundido de respaldo: %s → %s (%d ms) a %d ms: %s", next.currentId, next.next.id, length,
            old.state.value.positionMs, DesktopTransitionPlanner.fallbackReason(next.plan, old.state.value.positionMs),
        )
        val prevAdhd = if (dj?.mode == DjMode.Adhd && fullOnceTrackId != next.currentId) _adhdSegment.value else null
        val useEchoOut = plan?.style == DjTransitionStyle.EchoOutFilterSweep || plan?.style == DjTransitionStyle.LoopRollOut
        // B al tempo de A en el cuadre de beats y en el filtro con eco a tempo (el plan solo pone ratio ≠ 1 si hay bombo
        // en las dos y el estiramiento cabe en el límite).
        val useTempoNudge = (plan?.style == DjTransitionStyle.BeatMatchLongMix || plan?.style == DjTransitionStyle.EchoOutFilterSweep) &&
            DjTempoMatch.isStretched(plan.incomingTempoNudge)

        deck.setTempo(if (useTempoNudge) plan.incomingTempoNudge.toFloat() else 1f)
        if (useEchoOut) {
            val frame = MixCurve.echoOut(0f, plan.highPassStartHz, plan.highPassEndHz, plan.echoOutWet, plan.echoDelayMs.toInt(), plan.echoFeedback)
            deck.setMixBands(frame.inBands)
        } else {
            val (_, startInBands) = MixCurve.bands(0f, !simple && (smartMixEnabled || (plan?.useBassSwap == true)))
            deck.setMixBands(startInBands.copy(overall = 1f))
        }
        // Corte en drop: A se corta en su pico (en ms exactos de A) y suena su eco y reverb; B arranca justo a tiempo de
        // entrar al acabar el silencio (ver [DropCutScript]). Solo si aún da tiempo a cortar en el sitio (si no, fundido).
        val dropCut = if (simple || plan?.style != DjTransitionStyle.EnergyDropCut) null else
            plan.bridgeSpec?.let(DesktopTransitionPlanner::dropCutScript)
                ?.takeIf { old.currentPositionMs() + old.pendingOutputMs() < it.cutMs - DROP_CUT_MARGIN_MS }
        // «Corte en drop» o «Corte al acabar la frase» (el mismo corte, sin drop): así lo dice `oto.mix`.
        val cutName = plan?.label ?: DjTransitionStyle.EnergyDropCut.label
        // Si la mezcla se cancela (salto, pausa, otra cola) antes de pasar a B, A no se puede quedar cortada.
        var dropCommitted = false
        if (dropCut != null) {
            deck.resetMixBands()
            deck.scheduleBands(dropCut.incoming)
            if (deck.state.value.positionMs != dropCut.bStartMs) deck.seekTo(dropCut.bStartMs)
            old.scheduleBands(dropCut.outgoing)
            currentCoroutineContext()[Job]?.invokeOnCompletion { if (!dropCommitted) old.resetMixBands() }
            Timber.tag("oto.mix").i(
                "%s %s -> %s: A corta en %d ms (va por %d), silencio con eco %d ms, B entra en %d ms",
                cutName, next.currentId, next.next.id, dropCut.cutMs, old.state.value.positionMs, dropCut.gapMs, dropCut.entryMs,
            )
            // B arranca cuando A llega a su momento (B tarda en sonar lo que tardó la última vez).
            val resumeAt = dropCut.resumeBAtMs(dropCutLagMs)
            val waited = withTimeoutOrNull(dropCut.gapMs + DROP_CUT_WAIT_EXTRA_MS) {
                while (old.currentPositionMs() < resumeAt) {
                    if (engine !== old || !old.state.value.playing || nextMixIndex() != nextIndex || currentIndex != originalIndex) return@withTimeoutOrNull false
                    delay(5)
                }
                true
            } == true
            if (!waited) {
                Timber.tag("oto.mix").i("%s %s -> %s cancelado antes de entrar B", cutName, next.currentId, next.next.id)
                old.resetMixBands()
                deck.stop(); deck.resetMixBands(); deck.setTempo(1f); deck.setGain(volumeGain())
                preparedNext = null; preparingKey = null
                return
            }
            // B ya a su volumen final: lo que se oye lo deciden sus cambios programados (en silencio hasta su riser).
            deck.setGain(volumeGain() * transportGain, matchedIncomingGain(next.gain, plan?.incomingGainMatch ?: 1f, 1f))
        } else {
            deck.setGain(0f)
        }
        val resumedAt = System.nanoTime()
        deck.resume()

        val started = withTimeoutOrNull(1500) { deck.state.first { it.playing && !it.buffering } } != null
        if (dropCut != null && started) {
            val lag = (System.nanoTime() - resumedAt) / 1_000_000L
            Timber.tag("oto.mix").i("%s: B sonó a los %d ms (se esperaban %d)", cutName, lag, dropCutLagMs)
            dropCutLagMs = ((dropCutLagMs * 2 + lag) / 3).coerceIn(60L, 900L)
        }
        if (!started || nextMixIndex() != nextIndex || engine !== old || !old.state.value.playing || songQueue.getOrNull(nextIndex)?.id != next.next.id || currentIndex != originalIndex) {
            Timber.tag("oto.mix").i("Mezcla %s -> %s no arrancó (entrante lista: %s)", next.currentId, next.next.id, started)
            // Corte en drop ya cortado: A vuelve a sonar (mejor eso que un silencio).
            if (dropCut != null) old.resetMixBands()
            deck.stop()
            deck.resetMixBands()
            deck.setTempo(1f)
            deck.setGain(volumeGain())
            preparedNext = null
            preparingKey = null
            return
        }

        val song = next.next
        val activeDj = dj
        var resolvedTanda = if (activeDj != null) djTandas[song.id] else null
        val committed = commitPreparedTransition(
            mutex = djMutex,
            indexGate = djIndexGate,
            prepare = {
                next.adhdSegment ?: activeDj?.takeIf { dj === it && it.mode == DjMode.Adhd }?.let { d ->
                    deck.state.value.durationMs.takeIf { it > 0L }?.let { dur ->
                        d.adhdSegment(song.toTrack(), dur, DesktopTransitionPlanner.effectiveAdhdCrossfadeMs(fadeSeconds, ramSaverEnabled), sectionsOf(song.id), analysisCache.get(song.id))
                    }
                }
            },
            isSafe = {
                // Lock acquisition and metadata preparation are complete. No suspension follows this check.
                val latestSections = sectionsOf(next.currentId)
                engine === old && currentIndex == originalIndex && old.state.value.playing &&
                    nextMixIndex() == nextIndex && songQueue.getOrNull(nextIndex)?.id == song.id && dj === activeDj &&
                    // En el corte en drop A ya está cortada (el plan ya protegió su estribillo): aquí solo la cola.
                    (simple || dropCut != null || ((plan == null || ChorusSafety.allows(plan, latestSections, sectionsOf(song.id))) &&
                        (if (plan != null) DesktopTransitionPlanner.liveSafe(plan, old.state.value.positionMs, latestSections)
                        else ChorusSafety.allowsLive(old.state.value.positionMs, length, 1.0, latestSections))))
            },
            commit = { resolvedNextSeg ->
                recordBridgeStyle(plan?.bridgeSpec?.style)
                if (activeDj != null) {
                    commitDjQueueAdvanceLocked(activeDj, song.id)
                    resolvedTanda = activeDj.tandaOf(song.id) ?: resolvedTanda
                    resolvedTanda?.let { djTandas[song.id] = it }
                }
                // Lo oído de la saliente: hasta la mitad de la mezcla que empieza ahora (no la canción entera).
                recordPlayProgress(completed = false, mixOut = old.state.value.positionMs to length)
                // En el corte en drop las dos van a su volumen: lo que se oye lo deciden sus cambios programados.
                setOutgoing(old); outgoingGain = oldGain; fadeOut = 1f; fadeIn = if (dropCut != null) 1f else 0f
                preparedNext = null; preparation = null; preparingKey = null
                currentIndex = nextIndex
                // La igualación de volumen solo vale durante la mezcla (vuelve a `next.gain` al acabar) y nunca sube por
                // encima de 1: antes se quedaba toda la canción, hasta ×1,45, y recortaba la salida en 16 bits.
                currentLoudnessGain = matchedIncomingGain(next.gain, plan?.incomingGainMatch ?: 1f, if (dropCut != null) 1f else 0f)
                fullOnceTrackId = null
                _djFullOnce.value = false
                // B entró por la mezcla donde la puso el plan (hasta −8/+4 s del trozo): el trozo cuenta desde ahí.
                _adhdSegment.value = resolvedNextSeg?.enteredAt(plan?.incomingStartMs)
                _djTanda.value = resolvedTanda
                currentTrackStartOffsetMs = plan?.incomingStartMs ?: resolvedNextSeg?.startMs ?: 0L
                finishedAdhdTrackKey = null
                resumeAtMs = 0L; wantPlay = true
                engine = deck
                showQuality(song.id, next.quality)
                _state.value = playingNow(song, playing = true, buffering = false, durationMs = deck.state.value.durationMs)
                syncQueueFlow()
                scope.launch { prefs.addHeard(song.toHeard()) }
                fetchLyrics(song)
                maybeReplenishQueue()

            },
        )
        if (!committed) {
            // Antes callaba: la mezcla se rehacía y, pasado su momento, la canción sonaba hasta el final (Battlecry, 24/11).
            Timber.tag("oto.mix").i("Mezcla %s -> %s cancelada al empezar (a %d ms): ya no era segura o cambió la cola",
                next.currentId, song.id, old.state.value.positionMs)
            if (dropCut != null) old.resetMixBands()
            deck.stop(); deck.resetMixBands(); deck.setTempo(1f); deck.setGain(volumeGain())
            preparedNext = null; preparingKey = null
            return
        }
        dropCommitted = true

        // Ajustar duración al tiempo restante real de la saliente para que nunca llegue a EOF antes de p=1.
        val oldDur = old.state.value.durationMs
        val oldPos = old.state.value.positionMs
        val oldRemaining = if (oldDur > 0L) (oldDur - oldPos - 240L) else Long.MAX_VALUE
        val safeLength = minOf(length, oldRemaining).coerceAtLeast(250L)
        Timber.tag("oto.mix").i(
            "Iniciando mezcla %s -> %s: style=%s safeLength=%d ms oldPos=%d/%d ms tempo=%.3f adhd=%s fase=%s %s",
            next.currentId, song.id, plan?.let { "${it.style} «${it.label}»" } ?: "Legacy", safeLength, oldPos, oldDur,
            if (useTempoNudge) plan.incomingTempoNudge else 1.0, prevAdhd != null, plan?.phaseLock == true,
            plan?.bridgeSpec?.tempoNote.orEmpty(),
        )

        val start = System.nanoTime()
        var completedCleanly = false
        // Cuadre de fase: con el tempo ya igualado, la entrante se acelera o frena un poco (aún baja) hasta que sus beats
        // caen sobre los de la saliente. Se promedian varias lecturas: la posición del PC va a saltos de un trozo.
        val baseTempo = if (useTempoNudge) plan.incomingTempoNudge.toFloat() else 1f
        val phaseLock = DjTempoMatch.livePhaseLock(plan)
        val phaseErrs = ArrayDeque<Double>()
        var phaseLocked = false
        var phaseCorrecting = false
        var lastPhaseAt = 0L
        try {
            // Corte en drop: todo lo hacen los cambios programados de cada canción; aquí solo se espera a que B haya entrado
            // y A haya acabado su cola, y se cierra A.
            if (dropCut != null) {
                applyDeckGains()
                val deadline = System.nanoTime() + (dropCut.gapMs + DROP_CUT_WAIT_EXTRA_MS) * 1_000_000L
                while (true) {
                    val tailDone = old.currentPositionMs() >= dropCut.cutMs + dropCut.gapMs + 400L || !old.state.value.playing
                    val bInside = deck.currentPositionMs() >= dropCut.entryMs + 300L
                    if (tailDone && bInside) { completedCleanly = true; break }
                    if (System.nanoTime() > deadline || engine !== deck || !deck.state.value.playing) break
                    delay(16)
                }
                Timber.tag("oto.mix").i(
                    "%s %s -> %s finalizado: clean=%s elapsed=%d ms (A en %d, B en %d)", cutName, next.currentId, song.id,
                    completedCleanly, (System.nanoTime() - start) / 1_000_000L, old.state.value.positionMs, deck.state.value.positionMs,
                )
            }
            while (dropCut == null) {
                val elapsedMs = (System.nanoTime() - start) / 1_000_000.0
                val p = (elapsedMs / safeLength).toFloat().coerceIn(0f, 1f)
                // Los filtros se aplican al escribir y el volumen al sonar: va detrás para que se oigan a la vez.
                val heardP = ((elapsedMs - deck.fadeLagMs) / safeLength).toFloat().coerceIn(0f, 1f)
                if (phaseLock && plan != null && !phaseLocked && System.nanoTime() - lastPhaseAt >= 150_000_000L) {
                    lastPhaseAt = System.nanoTime()
                    if (p < plan.bassSwapAt - 0.06f) {
                        val outOff = plan.outgoingAudio!!.beatOffset(old.currentPositionMs())
                        val inOff = plan.incomingAudio!!.beatOffset(deck.currentPositionMs())
                        if (outOff != null && inOff != null) {
                            // En ms de reproducción (la entrante va a `baseTempo`), sobre el periodo más corto: vale
                            // también a mitad/doble tempo.
                            phaseErrs.addLast(
                                DjTempoMatch.phaseErrorMs(
                                    outOff, plan.outgoingAudio?.beatPeriodMs ?: 500.0,
                                    inOff, (plan.incomingAudio?.beatPeriodMs ?: 500.0) / baseTempo,
                                ),
                            )
                            if (phaseErrs.size > 3) phaseErrs.removeFirst()
                            val avg = phaseErrs.average()
                            if (phaseErrs.size >= 2 && abs(avg) <= 18.0) {
                                deck.setTempo(baseTempo)
                                phaseLocked = true
                                Timber.tag("oto.mix").i("fase cuadrada: %.0f ms a p=%.2f", avg, p)
                            } else if (phaseErrs.size >= 2) {
                                deck.setTempo(baseTempo * (1.0 - avg / 1_200.0).coerceIn(0.96, 1.04).toFloat())
                                phaseCorrecting = true
                            }
                        }
                    } else if (phaseCorrecting) {
                        deck.setTempo(baseTempo)
                        phaseCorrecting = false
                        phaseLocked = true
                        Timber.tag("oto.mix").i("fase sin cuadrar del todo al llegar al relevo")
                    }
                }
                if (useEchoOut) {
                    fun at(p: Float) = MixCurve.echoOut(p, plan.highPassStartHz, plan.highPassEndHz, plan.echoOutWet, plan.echoDelayMs.toInt(), plan.echoFeedback)
                    val frame = at(p)
                    val heard = at(heardP)
                    fadeOut = heard.outEnvelope
                    fadeIn = heard.inEnvelope
                    old.setMixBands(frame.outBands)
                    deck.setMixBands(frame.inBands)
                } else if (plan?.style == DjTransitionStyle.BeatMatchLongMix) {
                    val width = ((plan.incomingAudio?.beatPeriodMs ?: 500.0) / safeLength).toFloat().coerceIn(0.03f, 0.12f)
                    val (outBands, inBands) = MixCurve.djMatched(p, plan.bassSwapAt, width)
                    val (outHeard, inHeard) = MixCurve.djMatched(heardP, plan.bassSwapAt, width)
                    fadeOut = outHeard.overall; fadeIn = inHeard.overall
                    old.setMixBands(outBands.copy(overall = 1f))
                    deck.setMixBands(inBands.copy(overall = 1f))
                } else {
                    val useSmartBands = !simple && (smartMixEnabled || (plan?.useBassSwap == true))
                    val (outBands, inBands) = MixCurve.bands(p, useSmartBands)
                    val (outHeard, inHeard) = MixCurve.bands(heardP, useSmartBands)
                    fadeOut = outHeard.overall; fadeIn = inHeard.overall
                    old.setMixBands(outBands.copy(overall = 1f))
                    deck.setMixBands(inBands.copy(overall = 1f))
                }
                if (engine === deck) currentLoudnessGain = matchedIncomingGain(next.gain, plan?.incomingGainMatch ?: 1f, p)
                applyDeckGains()
                if (heardP >= 1f) {
                    completedCleanly = true
                    break
                }
                if (engine !== deck || !deck.state.value.playing) break
                delay(16)
            }
            if (completedCleanly && engine === deck) {
                // Drenar los últimos ~160 ms (>128 ms de buffer Java Sound) ya en silencio para evitar chasquidos al cerrar la línea.
                fadeOut = 0f
                fadeIn = 1f
                deck.resetMixBands()
                applyDeckGains()
                delay(160L - deck.fadeLagMs.coerceAtMost(120L))
            }
            Timber.tag("oto.mix").i(
                "Mezcla %s -> %s finalizada: clean=%s elapsed=%d ms",
                next.currentId, song.id, completedCleanly, (System.nanoTime() - start) / 1_000_000L,
            )
        } finally {
            if (outgoing === old) {
                old.stop()
                old.resetMixBands()
                old.setTempo(1f)
                old.setGain(volumeGain())
                setOutgoing(null)
            }
            if (activeDeck.value === deck) {
                fadeIn = 1f; fadeOut = 0f
                if (engine === deck) currentLoudnessGain = matchedIncomingGain(next.gain, 1f, 1f)
                deck.resetMixBands()
                applyDeckGains()
                if (useTempoNudge && completedCleanly) {
                    val startTempo = plan.incomingTempoNudge.toFloat()
                    tempoReturnJob?.cancel()
                    // Vuelta a 1× con B ya sola, en beats (la misma duración que en el móvil) y en curva suave.
                    val glideMs = DjTempoMatch.returnGlideMs(
                        (plan.outgoingAudio?.bpm ?: 0.0),
                        startTempo.toDouble(),
                    )
                    tempoReturnJob = scope.launch {
                        try {
                            val steps = (glideMs / 50L).toInt().coerceAtLeast(1)
                            for (i in 1..steps) {
                                if (engine !== deck || !deck.state.value.playing || _state.value.id != song.id) break
                                val u = i.toFloat() / steps.toFloat()
                                val eased = 0.5f * (1f - kotlin.math.cos(u * kotlin.math.PI.toFloat()))
                                deck.setTempo(startTempo + (1f - startTempo) * eased)
                                delay(50L)
                            }
                        } finally {
                            // Pase lo que pase (pausa, búsqueda, cancelación), la que suena nunca se queda estirada.
                            if (engine === deck) deck.setTempo(1f)
                        }
                    }
                } else {
                    deck.setTempo(1f)
                }
            } else {
                deck.stop()
                deck.resetMixBands()
                deck.setTempo(1f)
                deck.setGain(volumeGain())
            }
        }
    }

    /** Mientras no hay audio cargado, por donde va a empezar. */
    override fun position(): Long = if (engine.currentTrackId == null) resumeAtMs else engine.currentPositionMs()

    override fun restarts(): Boolean = position() > 3500L

    override fun play(song: SongItem) = djIndexGate.locked {
        clearDjSession()
        stopAutoplay()
        stopRadio()
        radio = newRadio(song.id)
        originalQueue = null
        currentListId = null
        _shuffle.value = defaultShuffle.value
        applyLoopMode(LoopMode.Off)
        _source.value = Source("Radio", song.title)
        songQueue = mutableListOf(song)
        currentIndex = 0
        syncQueueFlow()
        startCurrentTrack()
        topUpRadio()
    }

    fun appendArtistTracks(artistId: String, tracks: List<SongItem>) = djIndexGate.locked {
        if ((_source.value?.item as? ArtistItem)?.id != artistId || tracks.isEmpty()) return@locked
        val seen = songQueue.mapTo(HashSet()) { it.id }
        val added = tracks.filter { seen.add(it.id) }
        if (added.isEmpty()) return@locked
        originalQueue = (originalQueue ?: songQueue.toList()) + added
        ages = ages + List(added.size) { null }
        songQueue.addAll(if (_shuffle.value) added.shuffled() else added)
        syncQueueFlow()
    }

    override fun enqueue(song: SongItem) = insertManually(song, next = false)

    override fun playNext(song: SongItem) = insertManually(song, next = true)

    private fun insertManually(song: SongItem, next: Boolean) = djIndexGate.locked {
        if (songQueue.isEmpty()) {
            play(song)
            return@locked
        }
        val session = radio
        val items = session?.withDeferred(songQueue) ?: songQueue
        val edit = manualQueueEdit(items, currentIndex, song.id, next, { it in manualQueueEntries }, SongItem::id)
        if (edit.removals.isEmpty() && edit.insertion == null) return@locked
        cancelCrossfade()
        val edited = items.toMutableList()
        val track = edit.removals.lastOrNull()?.let(items::get) ?: song
        edit.removals.forEach { manualQueueEntries.remove(edited.removeAt(it)) }
        currentIndex = edit.current
        edit.insertion?.let { position ->
            autoIds.remove(song.id)
            val entry = track.copy()
            manualQueueEntries += entry
            edited.add(position, entry)
        }
        session?.trimEditedQueue(edited, currentIndex)?.let { trim ->
            edited.subList(trim.until, edited.size).clear()
        }
        songQueue = edited
        syncQueueFlow()
        if (advanceAfterRadioFill && currentIndex < songQueue.lastIndex) advanceToNext()
        topUpRadio()
    }

    override fun playAll(songs: List<SongItem>, start: Int?, from: YTItem?) {
        if (songs.isEmpty()) return
        _source.value = when (from) {
            is PlaylistItem -> Source("DE LA PLAYLIST", from.title, from)
            is AlbumItem -> Source("DEL ÁLBUM", from.title, from)
            is ArtistItem -> Source("DEL ARTISTA", from.title, from)
            else -> null
        }
        playList(from?.id, songs, List(songs.size) { null }, start)
    }

    /** Una lista tuya, tal como se ve ([newestFirst]: lo último que entró, arriba). */
    override fun playLocal(list: LocalPlaylist, start: Int?, newestFirst: Boolean) {
        if (list.songs.isEmpty()) return
        val smart = list.id.startsWith(io.github.iaguito22.oto.dj.Smart.PREFIX)
        _source.value = Source(
            when {
                smart -> "HECHA CON LO TUYO"
                list.id.startsWith("folder:") -> "DE TU CARPETA"
                else -> "DESDE TU LISTA"
            },
            list.name, local = list.id.takeUnless { smart },
        )
        playList(list.id, list.songs.map { it.toSong() }, Shuffle.ages(list.songs.size, newestFirst), start)
    }

    private fun clearDjSession() {
        djLyricsRequested.clear()
        resetMixChoice()
        _djGenre.value = savedGenre
        _djMode.value = savedDjMode
        djGeneration.incrementAndGet()
        dj = null
        resumeDj = null
        djReplenishJob?.cancel()
        djReplenishJob = null
        manualQueueEntries.clear()
        _djActive.value = false
        _djFullOnce.value = false
        fullOnceTrackId = null
        _adhdSegment.value = null
        _djNextUp.value = emptyList()
        djTandas.clear()
        _djTanda.value = null
        currentTrackStartOffsetMs = 0L
        finishedAdhdTrackKey = null
    }

    private fun playList(listId: String?, items: List<SongItem>, itemAges: List<Float?>, start: Int?) = djIndexGate.locked {
        clearDjSession()
        stopRadio()
        stopAutoplay()
        currentListId = listId
        val mode = listModes.start(listId)
        _shuffle.value = mode.shuffle
        applyLoopMode(mode.loop)
        originalQueue = items.toList()
        ages = itemAges
        val ordered = if (!mode.shuffle) items else {
            val first = start?.coerceIn(items.indices)
            Shuffle.order(shuffleItems(items, itemAges), first, liked, heardAt).map(items::get)
        }
        songQueue = ordered.toMutableList()
        currentIndex = if (mode.shuffle) 0 else (start ?: 0).coerceIn(items.indices)
        listOrderTouched = false
        syncQueueFlow()
        startCurrentTrack()
        retuneListTempo()
    }

    private fun shuffleItems(items: List<SongItem>, itemAges: List<Float?>) =
        items.mapIndexed { i, s -> Shuffle.Item(s.id, s.artists.joinToString { it.name }, itemAges.getOrNull(i)) }

    fun playDj(mode: DjMode, onFail: () -> Unit) = startDjSession(mode.sessionMode, seed = null, onFail = onFail)

    /** Arranca el DJ tomando [song] (y su artista/ambiente) como ancla inicial. */
    fun playDjFrom(song: SongItem, mode: DjMode = savedDjMode, onFail: () -> Unit = {}) =
        startDjSession(mode.sessionMode, seed = song, onFail = onFail)

    /**
     * Lo que suena era del DJ del otro aparato: sigue el DJ aquí desde esa canción, sin cargarla otra vez ni moverla.
     * Lo que venía detrás lo elige la sesión nueva. [genre]: ver [io.github.iaguito22.oto.remote.LinkPlayer.continueDj].
     */
    internal fun continueDj(mode: DjMode, genre: String?) {
        val song = djIndexGate.locked { songQueue.getOrNull(currentIndex) } ?: return
        startDjSession(mode.sessionMode, song, adopt = true, genre = if (genre == null) savedGenre else genre.ifEmpty { null }) {}
    }

    /**
     * [whole]: la primera del DJ rápido suena entera (se pidió antes de retomarlo). [adopt]: [seed] ya está puesta y no se
     * toca; el modo y el género solo valen para esta sesión.
     */
    private fun startDjSession(mode: DjMode, seed: SongItem?, whole: Boolean = false, adopt: Boolean = false, genre: String? = savedGenre, onFail: () -> Unit) {
        val gen = djGeneration.incrementAndGet()
        scope.launch {
            val mood = _djMood.value
            val newDj = withContext(Dispatchers.Default) {
                val lists = prefs.playlists.first()
                val liked = prefs.liked.first()
                val history = prefs.history.first()
                val profile = Profile(lists, liked, history, plays.all(), System.currentTimeMillis())
                djProfile = profile
                val known = genres.ready()
                Dj(
                    profile = profile,
                    catalog = djCatalog,
                    memory = Memory(File(OtoDirs.filesDir, "dj.json")),
                    scope = scope,
                    mood = mood,
                    // Al adoptarla, el DJ rápido se pone después ([setDjMode]), que sabe entrar a mitad de canción.
                    mode = if (adopt) DjMode.Club else mode,
                    log = { Timber.tag("dj").d(it) },
                    genre = resolveGenre(genre),
                    genreOf = { t -> known.genreOf(t, profile) },
                    analysisCache = analysisCache,
                    // Con la letra sabe si la entrante entra sin voz (y entonces se puede estirar hasta el 8 %).
                    lyricsPeek = { lyricsStore.peekAligned(it) },
                )
            }
            if (djGeneration.get() != gen) return@launch
            // Los géneros que falten, poco a poco (iTunes limita las consultas).
            djProfile?.let { p -> scope.launch(Dispatchers.IO) { runCatching { genres.fill(p) } } }

            var first: io.github.iaguito22.oto.dj.Track? = null
            var nextUp: List<DjPickInfo> = emptyList()
            djMutex.withLock {
                if (djGeneration.get() != gen) return@withLock
                first = if (seed != null) newDj.startFrom(seed.toTrack(), playSeedFirst = true) else newDj.start()
                // Adoptada, los botones salen ya; la cola se rellena después.
                if (first != null && !adopt) {
                    nextUp = newDj.fillNextUp()
                }
            }
            val startedTrack = first
            if (startedTrack == null) {
                onFail()
                return@launch
            }
            if (djGeneration.get() != gen) return@launch
            if (!adopt) prefs.setDjMode(mode)
            djIndexGate.locked {
                if (djGeneration.get() != gen) return@locked
                if (adopt) {
                    val now = songQueue.getOrNull(currentIndex) ?: return@locked
                    // Cambió mientras se montaba: se sigue desde la nueva.
                    if (now.id != startedTrack.id) { startDjSession(mode, now, adopt = true, genre = genre, onFail = onFail); return@locked }
                    cancelCrossfade()
                }
                stopRadio()
                stopAutoplay()
                djReplenishJob?.cancel()
                djReplenishJob = null
                manualQueueEntries.clear()
                resetMixChoice()
                _djGenre.value = genre
                dj = newDj
                _djActive.value = true
                _djMode.value = newDj.mode
                _djFullOnce.value = false
                fullOnceTrackId = null
                originalQueue = null
                currentListId = null
                applyLoopMode(LoopMode.Off)
                _source.value = Source("DJ", newDj.mode.sessionName)
                djTandas.clear()
                newDj.noteTanda(startedTrack.id)
                noteTandas(nextUp)
                _djNextUp.value = nextUp
                if (adopt) {
                    songQueue = songQueue.take(currentIndex + 1).toMutableList()
                    syncQueueFlow()
                    djRefillAttempts = 0
                    showTandaOf(newDj, startedTrack.id)
                    if (mode != newDj.mode) setDjMode(mode, temporary = true, stay = true) else maybeReplenishQueue()
                    return@locked
                }
                songQueue = (listOf(startedTrack.toSong()) + nextUp.map { it.track.toSong() }).toMutableList()
                currentIndex = 0
                syncQueueFlow()
                startCurrentTrack()
                if (whole) playDjFullOnce()
                djRefillAttempts = 0
                prefetchDjLyrics(nextUp.map { it.track })
                if (nextUp.isEmpty()) scope.launch { maybeReplenishQueue() }
            }
        }
    }

    /** Anula el recorte ADHD solo para la pista actual sin apagar el modo rápido. */
    fun playDjFullOnce() {
        if (resumeDj != null) { _djFullOnce.value = true; return }
        val activeDj = dj ?: return
        val cur = songQueue.getOrNull(currentIndex) ?: return
        fullOnceTrackId = cur.id
        _djFullOnce.value = true
        _adhdSegment.value = null
        finishedAdhdTrackKey = null
        if (fading?.isActive != true) cancelCrossfade()
        scope.launch {
            djMutex.withLock {
                if (dj === activeDj) activeDj.playFullOnce(cur.id)
            }
        }
    }

    /** Veta un tema preparado en la cola NextUp del DJ por su `trackId` y lo reemplaza al instante. */
    fun vetoDjNextUp(trackId: String) {
        val activeDj = dj ?: return
        if (trackId == songQueue.getOrNull(currentIndex)?.id) return
        if (preparedNext?.next?.id == trackId || preparingKey?.second == trackId) {
            cancelCrossfade()
        }
        val gen = djGeneration.get()
        djReplenishJob?.cancel()
        djReplenishJob = scope.launch {
            djMutex.withLock {
                if (dj !== activeDj || djGeneration.get() != gen) return@withLock null
                withContext(Dispatchers.IO) {
                    runCatching { activeDj.vetoNextUp(trackId, refillCount = DJ_NEXT_UP_COUNT) }.getOrNull()
                }
            } ?: return@launch
            if (dj !== activeDj || djGeneration.get() != gen) return@launch
            publishDjTail(activeDj, gen)
        }
    }

    @Volatile private var scoutJob: Job? = null
    private val scoutRound = DjScout.Round()

    /** DJ Club: las candidatas del selector ([Dj.selectionShortlist]) de la última revisión, para analizarlas por adelantado. */
    @Volatile private var djShortlist: List<String> = emptyList()


    /**
     * Analiza por adelantado una canción de la cola del DJ ([DjScout]): sin su tempo, tono y volumen el DJ elegía a
     * ciegas y la revisión por tempo no podía cambiar nada (noche del 23/11). Una a la vez, pocas por canción que suena,
     * nunca la siguiente (ya la prepara la mezcla) y nada mientras YouTube esté fallando. Al acabar, revisa la cola, que
     * vuelve a llamar aquí: así se van analizando también las que entren por un cambio.
     */
    private fun scoutDjQueue() {
        // La descarga en curso sobrevive a la preparación. El análisis espera a que termine la mezcla.
        val activeDj = dj
        // La radio también: para poder reordenar lo que viene por tempo ([retuneRadioTempo]).
        val activeRadio = if (activeDj == null) radio else null
        // Y las listas en aleatorio con todas las mezclas activadas ([retuneListTempo]).
        val list = activeDj == null && activeRadio == null && listMixOrder
        if (activeDj == null && activeRadio == null && !list) return
        if (!io.github.iaguito22.oto.desktop.RamSaverRules.scoutQueue(ramSaverEnabled)) return
        // Con una mezcla preparándose también se baja (red); el análisis espera dentro (como el móvil).
        if (scoutJob?.isActive == true || resolveFailuresInARow > 0 || !_state.value.playing) return
        val currentId = _state.value.id ?: return
        scoutRound.forTrack(currentId)
        val skip = HashSet<String>(unplayable).apply {
            add(currentId)
            songQueue.getOrNull(nextMixIndex())?.id?.let(::add)
            preparingKey?.second?.let(::add)
        }
        // DJ Club: detrás de la cola, las candidatas del selector (las compara con el planificador cuando estén analizadas).
        val club = activeDj?.mode == DjMode.Club
        val upcoming = activeDj?.nextUp()?.map { it.track.id }?.let { ids ->
            if (club) DjScout.withShortlist(ids, djShortlist, djDataSaver) { downloads.localFile(it) != null } else ids
        } ?: djIndexGate.locked { songQueue.drop(currentIndex + 1).take(RadioTempoOrder.WINDOW + if (list) 1 else 0).map { it.id } }
        val target = scoutRound.next(
            upcoming = upcoming,
            skip = skip,
            known = {
                DjScout.known(analysisCache.get(it)?.analysisVersion, analysisCache.tempoProfile(it) != null,
                    needsAudio = activeDj != null && activeDj.mode != DjMode.Normal)
            },
            local = { downloads.localFile(it) != null },
            budget = DjScout.budget(club, djDataSaver),
        ) ?: return
        val pauseMs = if (target == upcoming.firstOrNull()) 1_500L else 3_000L
        scoutJob = scope.launch(Dispatchers.IO) {
            // Pequeño respiro entre scouts para no saturar varios núcleos justo al arrancar o encadenar pistas.
            try {
                delay(pauseMs)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                scoutRound.interrupted(target)
                throw cancelled
            }
            if (ramSaverEnabled) {
                scoutRound.interrupted(target)
                return@launch
            }
            val local = downloads.localFile(target)
            val temp = if (local == null) File(OtoDirs.cacheDir, "dj-scout/$target.audio") else null
            try {
                val file = local ?: run {
                    if (djDataSaver) return@launch
                    scoutRound.downloaded()
                    // Calidad baja: para medir tempo, tono y volumen basta, y son menos MB.
                    val stream = InnerTubeXPlayer.resolve(target, Tier.Low).getOrElse { err ->
                        if (UnplayableTracks.isUnplayable(err)) {
                            unplayable += target
                            Timber.tag("oto.mix").i("DJ: %s no está disponible: la mezcla la saltará", target)
                        }
                        return@launch
                    }
                    temp!!.delete()
                    // De una sesión de horas, solo el principio.
                    val bytes = stream.contentLength
                    val long = LongAudio.estimateMs(songMs(target), bytes, stream.quality.bitrate)
                    val limit = if (bytes != null && LongAudio.isLong(long)) LongAudio.bytesFor(LongAudio.EDGE_MS + 30_000L, bytes, long) else Long.MAX_VALUE
                    downloadChunked(stream.url, stream.headers, bytes, temp, maxBytes = limit)
                    temp
                }
                // Como el móvil: el análisis (CPU) espera a que acabe la preparación de la mezcla; lo bajado no se tira.
                while (isMixPrepBusy()) delay(500L)
                val metrics = analyzeFile(file, target, songMs(target)) ?: run {
                    // analyzeFile da null si se cortó (una mezcla empezó a prepararse): se podrá volver a intentar.
                    scoutRound.interrupted(target)
                    return@launch
                }
                Timber.tag("oto.mix").i(
                    "%s: analizada por adelantado %s (%.0f BPM, %s, %.1f LUFS)", if (activeDj != null) "DJ" else if (list) "Lista" else "Radio",
                    target, metrics.bpm ?: 0.0, metrics.camelot.ifEmpty { "tono ?" }, metrics.integratedLufs,
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                scoutRound.interrupted(target)
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "DJ: no se pudo analizar por adelantado %s", target)
            } finally {
                temp?.delete()
            }
            if (activeDj != null && dj === activeDj) retuneDjTempo()
            if (activeRadio != null && radio === activeRadio) retuneRadioTempo()
            if (list) orderListForMixes()
            // La siguiente cuando este trabajo haya acabado: retuneDjTempo llama a scoutDjQueue con este aún activo y no
            // hacía nada (DJ rápido, 20/12: una por aviso, una sola en seis minutos). [DjScout.Round] evita el bucle.
            val self = coroutineContext[Job]
            scope.launch { self?.join(); scoutDjQueue() }
        }
    }

    /**
     * Radio: reordena lo que viene detrás de la siguiente (nunca la siguiente, cuya mezcla ya se prepara, ni lo que pusiste
     * tú) para que cada una se pueda cuadrar en tempo y tono con la de antes ([RadioTempoOrder]). Solo cambia algo con
     * tempos medidos: lo de la radio se analiza por adelantado ([scoutDjQueue]).
     */
    private fun retuneRadioTempo() = djIndexGate.locked {
        if (radio == null || dj != null) return@locked
        val from = currentIndex + 2
        var end = from
        while (end < songQueue.size && end - from < RadioTempoOrder.WINDOW && songQueue[end] !in manualQueueEntries) end++
        if (end - from < 2 || from - 1 !in songQueue.indices || songQueue[from - 1] in manualQueueEntries) return@locked
        val slice = songQueue.subList(from, end).toList()
        val ids = slice.map { it.id }
        if (ids.toSet().size != ids.size) return@locked
        val order = RadioTempoOrder.reorder(analysisCache, songQueue[from - 1].id, ids)
        if (order == ids) return@locked
        val byId = slice.associateBy { it.id }
        order.forEachIndexed { i, id -> songQueue[from + i] = byId.getValue(id) }
        Timber.tag("oto.mix").i("Radio: reordenada por tempo: %s", order.joinToString { id -> byId.getValue(id).title })
        syncQueueFlow()
    }

    /** Ordena fuera del hilo que llama: leer los análisis del disco puede tardar. */
    private fun retuneListTempo() {
        if (listMixOrder) scope.launch(Dispatchers.Default) { orderListForMixes() }
    }

    /**
     * Lista en aleatorio con todas las mezclas activadas: como la radio, ordena un poco lo que viene detrás de la
     * siguiente por tempo y tono ([ListMixOrder]). No toca lo que pusiste tú ni lo que añade la reproducción automática,
     * y al quitar el aleatorio la lista vuelve a su orden de siempre. Devuelve si cambió algo.
     */
    internal fun orderListForMixes(allowed: () -> Boolean = { listMixOrder }): Boolean {
        fun upcoming() = songQueue.drop(currentIndex + 1).take(RadioTempoOrder.WINDOW + 1)
        fun entries(songs: List<SongItem>) = songs.map {
            ListMixOrder.Entry(it.id, it.artists.joinToString { a -> a.name }, fixed = it in manualQueueEntries || it.id in autoIds)
        }
        val (songs, before) = djIndexGate.locked { if (allowed()) upcoming().let { it to entries(it) } else null } ?: return false
        val order = ListMixOrder.order(analysisCache, before) ?: return false
        return djIndexGate.locked {
            // Si entretanto cambió la cola o la canción, este orden ya no vale.
            if (!allowed() || entries(upcoming()) != before) return@locked false
            val from = currentIndex + 1
            val byId = songs.associateBy { it.id }
            order.forEachIndexed { i, id -> songQueue[from + 1 + i] = byId.getValue(id) }
            Timber.tag("oto.mix").i("Lista: aleatorio ajustado por tempo: %s", order.joinToString { id -> byId.getValue(id).title })
            syncQueueFlow()
            true
        }
    }

    /** Lo que dura según la cola; 0 si no se sabe. */
    private fun songMs(id: String): Long = djIndexGate.locked { songQueue.firstOrNull { it.id == id }?.duration }?.takeIf { it > 0 }?.times(1000L) ?: 0L

    private val inFlightAnalyses = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<io.github.iaguito22.oto.dj.AudioMetrics?>>()

    /** Analiza [file] entero (tempo, tono, volumen, secciones) y lo guarda en la caché del DJ (single-flight por trackId). */
    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    private suspend fun analyzeFile(file: File, trackId: String, durationMs: Long = 0L): io.github.iaguito22.oto.dj.AudioMetrics? =
        withContext(PrepWork.dispatcher) {
            val long = LongAudio.isLong(durationMs)
            analysisCache.get(trackId)?.takeIf(LongAudio::analyzedEnough)?.let { return@withContext it }
            val own = CompletableDeferred<io.github.iaguito22.oto.dj.AudioMetrics?>()
            val existing = inFlightAnalyses.putIfAbsent(trackId, own)
            if (existing != null) return@withContext existing.await()
            var result: io.github.iaguito22.oto.dj.AudioMetrics? = null
            try {
                val session = AudioAnalyzer.Session(trackId, 48_000, 2)
                DesktopBeat.analyze(file = file, cancelled = { !isActive }, lengthMs = if (long) LongAudio.EDGE_MS else 0L,
                    onChunk = { samples, count -> session.feedSamples(samples, count) })
                if (!isActive) return@withContext null
                val job = coroutineContext[Job]
                val cancelHandle = io.github.iaguito22.oto.dj.beat.BeatCancelHandle()
                val cancelHook = job?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
                    if (cause != null) cancelHandle.cancel()
                }
                val finished = try {
                    session.finish(cancelled = { !isActive || cancelHandle.isCancelled || job?.isCancelled == true }, cancelHandle = cancelHandle)
                } finally {
                    cancelHook?.dispose()
                }
                if (!isActive) return@withContext null
                result = (if (long) finished.asPartOf(durationMs) else finished).also { analysisCache.put(it, persist = true) }
                analysisRevision.incrementAndGet()
                result
            } finally {
                inFlightAnalyses.remove(trackId, own)
                own.complete(result)
            }
        }

    /**
     * Cambia una canción de la cola del DJ (nunca la siguiente) que no se podrá cuadrar con la de antes por tempo o
     * bombo ([Dj.retuneUpcomingTempo]). En el PC la cola no se precarga: cuenta lo ya analizado (índice de tempo) y lo que
     * [scoutDjQueue] analiza por adelantado, así que se prueban seguidos los cambios que se puedan juzgar ya.
     */
    private fun retuneDjTempo() {
        val activeDj = dj ?: return
        scoutDjQueue()
        // Trabajo propio (no el del relleno, que lo llama al acabar): el mutex del DJ ya los pone en fila. La petición
        // queda pendiente hasta que una vuelta la atienda.
        djTempoPending.set(true)
        // Un solo trabajo a la vez; quien llega con uno en marcha solo deja la petición (la atiende ese trabajo).
        if (!djTempoRunning.compareAndSet(false, true)) return
        scope.launch {
            try {
                djTempoLoop(activeDj)
            } finally {
                djTempoRunning.set(false)
                // Pedida justo entre la última mirada del bucle y el final: no se pierde.
                if (djTempoPending.get() && dj === activeDj) retuneDjTempo()
            }
        }
    }

    private suspend fun djTempoLoop(activeDj: Dj) {
        run {
            while (djTempoPending.getAndSet(false)) {
                val club = activeDj.mode == DjMode.Club
                djMutex.withLock {
                    val gen = djGeneration.get()
                    if (dj !== activeDj) return@withLock
                    // El avance de canción consume la cola del DJ bajo este mismo candado: aquí van a la par. Aun así,
                    // si la cola del DJ aún empieza por la que suena (sin consumir), no se toca.
                    val currentId = songQueue.getOrNull(currentIndex)?.id
                    if (activeDj.nextUp().firstOrNull()?.track?.id == currentId) return@withLock
                    // La que suena, la siguiente y lo que se está preparando para el fundido no se tocan.
                    // Época antes de mirar lo que suena: si cambia hasta publicar, se deshace.
                    val epochBefore = djIndexGate.epoch
                    val protect = if (club) {
                        // Selector del Club ([Dj.selectionShortlist]): compara con el planificador igual que el puente
                        // de verdad, y la siguiente con su puente en marcha no se toca.
                        activeDj.selectionContext = DjSelectionContext(
                            fadeMs = fadeSeconds * 1_000L,
                            stems = stemSeparator.isAvailable && _stemMixMode.value.allows(true),
                            recentStyles = recentStylesSnapshot(),
                        )
                        activeDj.lockBridge(preparedNext?.next?.id ?: preparingKey?.second)
                        djClubProtected(songQueue.map { it.id }, currentIndex, preparedNext?.next?.id, preparingKey?.second)
                    } else {
                        djTempoProtected(
                            songQueue.map { it.id }, currentIndex, preparedNext?.next?.id, preparingKey?.second,
                            upcomingIds = activeDj.nextUp().map { it.track.id },
                        )
                    }
                    // «Siguiente» mueve el índice sin coger este candado: si se mueve mientras se revisa, lo protegido ya
                    // no es lo que suena. Entonces se deshace la revisión entera y se repite después.
                    val checkpoint = activeDj.tempoCheckpoint()
                    val notes = ArrayList<String>()
                    var changed = false
                    if (club) djShortlist = clubShortlist(activeDj, protect)
                    for (round in 0..Dj.MAX_TEMPO_SWAPS) {
                        val swap = withContext(Dispatchers.IO) {
                            runCatching {
                                activeDj.retuneUpcomingTempo(DJ_NEXT_UP_COUNT, protect = protect) { notes += it }
                            }.getOrNull()
                        } ?: break
                        notes += swap.describe()
                        changed = true
                    }
                    // Tras un cambio, los huecos de detrás son otros: sus candidatas, para analizarlas.
                    if (club && changed) djShortlist = clubShortlist(activeDj, protect)
                    if (!changed) return@withLock
                    // Comprobar y publicar de una vez, con el índice quieto (ver [djIndexGate]). Dentro de `djMutex`:
                    // ningún relleno puede poner una cola más vieja encima de esta.
                    val published = djIndexGate.publishIfStill(epochBefore) {
                        notes.forEach { Timber.tag("oto.mix").i(it) }
                        if (dj === activeDj && djGeneration.get() == gen) syncDjTail(activeDj.nextUp())
                    }
                    if (!published) {
                        // Se movió lo que suena mientras se revisaba: se deshace todo (nada se confirmó: el avance
                        // consume la cola con `djMutex`, que tenemos) y se repite cuando lo haya consumido.
                        activeDj.rollbackTempo(checkpoint)
                        Timber.tag("oto.mix").i("DJ: revisión por tempo deshecha (cambió lo que suena), se repite")
                        djTempoPending.set(true)
                    }
                }
                // Club: las candidatas nuevas se analizan por adelantado (al acabar cada análisis se vuelve aquí).
                if (club && dj === activeDj) scoutDjQueue()
                // Deshecha por un avance (o pedida otra vez): deja que el avance consuma la cola antes de repetir.
                if (djTempoPending.get()) delay(DJ_TEMPO_RETRY_MS)
            }
        }
    }

    /** Candidatas del selector del Club (ids, en orden) para [scoutDjQueue]. Con `djMutex`. */
    private suspend fun clubShortlist(activeDj: Dj, protect: Set<String>): List<String> = withContext(Dispatchers.IO) {
        runCatching { activeDj.selectionShortlist(protect).map { it.id } }.getOrDefault(emptyList())
    }

    private fun syncDjTail(nextUp: List<DjPickInfo>) = djIndexGate.locked { syncDjTailLocked(nextUp) }

    /** Relee la cola vigente al publicar: el relleno puede haber cedido el mutex a la revisión por tempo. */
    private suspend fun publishDjTail(activeDj: Dj, gen: Long) = publishCurrentDjTail(
        djMutex,
        { dj === activeDj && djGeneration.get() == gen },
        { activeDj.nextUp() },
        ::syncDjTail,
    )

    /** Con el índice quieto (dentro de [IndexGate.locked] o [IndexGate.publishIfStill]). */
    private fun syncDjTailLocked(nextUp: List<DjPickInfo>) {
        val split = (currentIndex + 1).coerceIn(0, songQueue.size)
        val kept = songQueue.take(split)
        // Si «Siguiente» ya movió el índice pero el DJ aún no consumió esa canción (lo hace bajo `djMutex`), su cola
        // empieza por la que ya suena: no se repite (B → B → X). Lo consume el avance al coger el candado.
        val manual = songQueue.drop(split).takeWhile { it in manualQueueEntries }
        val manualIds = manual.mapTo(HashSet(), SongItem::id)
        val tail = djTailAfter(kept.map { it.id }, nextUp).filter { it.track.id !in manualIds }
        noteTandas(tail)
        songQueue = (kept + manual + tail.map { it.track.toSong() }).toMutableList()
        _djNextUp.value = tail
        syncQueueFlow()
        prefetchDjLyrics(tail.map { it.track })
    }

    /** Pistas del DJ cuya letra ya se pidió por adelantado (no se repite en esta sesión). */
    private val djLyricsRequested: MutableSet<String> by lazy { java.util.Collections.synchronizedSet(HashSet<String>()) }

    /**
     * Como el móvil (`PlaybackService.prefetchDjLyrics`): la letra de lo que pone el DJ en cuanto entra en la cola, una
     * tras otra. Con ella se elige el trozo del DJ rápido y la mezcla sabe dónde canta cada una. El PC solo buscaba las
     * dos siguientes al cargar la letra de la que suena, así que una canción cambiada por la revisión de la cola llegaba
     * a su mezcla sin letra.
     */
    private fun prefetchDjLyrics(tracks: List<io.github.iaguito22.oto.dj.Track>) {
        val todo = tracks.filter { it.seconds != null && lyricsStore.peek(it.id) == null && djLyricsRequested.add(it.id) }
        if (todo.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            for (t in todo) {
                runCatching {
                    lyricsStore.get(LyricsQuery(t.id, t.title, t.artists.joinToString(", "), null, (t.seconds ?: 0) * 1000L))
                }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            }
        }
    }

    private fun commitDjQueueAdvanceLocked(activeDj: Dj, targetId: String) {
        // Only consume the staged queue here: committing audio must never wait for network/planning.
        activeDj.consumeUpcomingThrough(targetId)?.let { picked ->
            activeDj.noteTanda(picked.id)
        }
        _djNextUp.value = activeDj.nextUp()
    }

    private val sectionsCache = java.util.Collections.synchronizedMap(
        object : LinkedHashMap<String, Pair<Lyrics.Synced, List<SongSection>>>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Lyrics.Synced, List<SongSection>>>?): Boolean = size > 64
        }
    )

    private fun sectionsOf(id: String): List<SongSection> {
        val synced = lyricsStore.peekAligned(id) as? Lyrics.Synced ?: return emptyList()
        sectionsCache[id]?.let { (ref, cached) -> if (ref === synced) return cached }
        return SongSections.of(synced.lines).also { sectionsCache[id] = synced to it }
    }

    /** El género tuyo con ese nombre, de los ya conocidos (null: todo, o aún no se sabe). */
    private fun resolveGenre(name: String?): DjGenre? {
        return genres.named(name, djProfile ?: return null)
    }

    /** Se ciñe a un género tuyo (null: todo). Si el DJ ya suena, lo que venía detrás se cambia por lo de ese género. */
    fun setDjGenre(name: String?, temporary: Boolean = false) {
        _djGenre.value = name
        if (!temporary) {
            savedGenre = name
            scope.launch { prefs.setDjGenre(name) }
        }
        val activeDj = dj ?: return
        val gen = djGeneration.incrementAndGet()
        djReplenishJob?.cancel()
        // La siguiente con su puente en marcha se queda (un puente en curso no se invalida); lo de detrás, del género
        // nuevo. Sin puente, como siempre: todo lo que venía cambia.
        val bridged = (preparedNext?.next?.id ?: preparingKey?.second)?.takeIf { songQueue.getOrNull(currentIndex + 1)?.id == it }
        if (bridged == null) cancelCrossfade()
        val split = (currentIndex + if (bridged != null) 2 else 1).coerceIn(0, songQueue.size)
        val kept = songQueue.take(split)
        val manual = songQueue.drop(split).takeWhile { it in manualQueueEntries }
        songQueue = (kept + manual).toMutableList()
        _djNextUp.value = emptyList()
        syncQueueFlow()
        djReplenishJob = scope.launch {
            djMutex.withLock {
                if (dj !== activeDj || djGeneration.get() != gen) return@withLock null
                activeDj.lockBridge(bridged)
                activeDj.setGenre(resolveGenre(name))
                activeDj.fillNextUp()
            } ?: return@launch
            if (dj !== activeDj || djGeneration.get() != gen) return@launch
            publishDjTail(activeDj, gen)
        }
    }

    /**
     * Tus géneros para la página del DJ, de más a menos escuchado: primero lo ya guardado y luego, según se van
     * encontrando los que faltan (poco a poco: iTunes limita las consultas), otra vez por [onUpdate].
     */
    suspend fun djGenres(onUpdate: (List<DjGenre>) -> Unit) {
        val p = withContext(Dispatchers.Default) {
            Profile(prefs.playlists.first(), prefs.liked.first(), prefs.history.first(), plays.all(), System.currentTimeMillis())
        }
        val g = genres.ready()
        onUpdate(g.top(p))
        runCatching { withContext(Dispatchers.IO) { g.fill(p) { onUpdate(g.top(p)) } } }
        onUpdate(g.top(p))
    }

    /** Si hay algo tuyo con lo que pinchar: listas, Me gusta o algo escuchado. */
    val hasOwnMusic: Flow<Boolean> = combine(prefs.playlists, prefs.liked, prefs.history) { lists, liked, history ->
        history.isNotEmpty() || liked.isNotEmpty() || lists.any { it.songs.isNotEmpty() }
    }.map { it || withContext(Dispatchers.IO) { plays.all().isNotEmpty() } }.distinctUntilChanged()

    /** Carátulas de tus canciones por [io.github.iaguito22.oto.dj.Track.key], primero las que más gustan: una por género en la pestaña del DJ. */
    suspend fun djArtwork(): Map<String, String> = withContext(Dispatchers.Default) {
        val out = LinkedHashMap<String, String>()
        for (h in prefs.liked.first() + prefs.playlists.first().flatMap { it.songs } + prefs.history.first())
            h.artwork?.takeIf { it.isNotBlank() }?.let { out.putIfAbsent(h.toTrack().key, it) }
        out
    }

    /** Salta el ambiente que pincha el DJ: limpia la cola futura y pasa al instante a otra tanda lejos de esta. */
    fun skipDjTanda() {
        if (resumeDj != null) return next()
        val activeDj = dj ?: return
        val gen = djGeneration.incrementAndGet()
        djReplenishJob?.cancel()
        cancelCrossfade()
        if (songQueue.size > currentIndex + 1) {
            songQueue = songQueue.take(currentIndex + 1).toMutableList()
        }
        manualQueueEntries.clear()
        _djNextUp.value = emptyList()
        syncQueueFlow()
        djReplenishJob = scope.launch {
            var pickedSong: SongItem? = null
            var pickedTanda: String? = null
            djMutex.withLock {
                if (dj !== activeDj || djGeneration.get() != gen) return@withLock
                activeDj.skipTanda()
                val t = withContext(Dispatchers.IO) { runCatching { activeDj.next() }.getOrNull() } ?: return@withLock
                if (dj !== activeDj || djGeneration.get() != gen) return@withLock
                pickedTanda = activeDj.noteTanda(t.id)
                pickedSong = t.toSong()
                activeDj.fillNextUp()
            }
            djMutex.withLock {
                val song = pickedSong ?: return@withLock
                if (dj !== activeDj || djGeneration.get() != gen) return@withLock
                val liveNextUp = activeDj.nextUp()
                val base = songQueue.take((currentIndex + 1).coerceIn(0, songQueue.size)).toMutableList()
                val newIndex = base.size
                base.add(song)
                noteTandas(liveNextUp)
                base.addAll(liveNextUp.map { it.track.toSong() })
                songQueue = base
                _djNextUp.value = liveNextUp
                _djTanda.value = pickedTanda
                skipTo(newIndex)
            }
        }
    }

    fun setDjMood(mood: DjMood) {
        _djMood.value = mood
        scope.launch { prefs.setDjMood(mood) }
        val activeDj = dj ?: return
        val gen = djGeneration.get()
        scope.launch {
            djMutex.withLock {
                if (dj !== activeDj || djGeneration.get() != gen) return@withLock null
                // La siguiente con su puente en marcha se queda: el mood nuevo empieza detrás de ella.
                activeDj.lockBridge(preparedNext?.next?.id ?: preparingKey?.second)
                activeDj.setMood(mood)
                activeDj.fillNextUp()
            } ?: return@launch
            if (dj === activeDj && djGeneration.get() == gen) publishDjTail(activeDj, gen)
        }
    }

    /** [stay]: la canción que suena no salta a su trozo del DJ rápido; el trozo empieza donde va. */
    fun setDjMode(requestedMode: DjMode, temporary: Boolean = false, stay: Boolean = false) {
        val mode = requestedMode.sessionMode
        _djMode.value = mode
        if (!temporary) {
            savedDjMode = mode
            scope.launch { prefs.setDjMode(mode) }
        }
        val pending = djIndexGate.locked {
            val before = resumeDj ?: return@locked false
            if (before != mode) {
                resumeDj = mode
                _djFullOnce.value = false
                _source.value = Source("DJ", mode.sessionName)
                // Ya se estaba montando con el modo de antes.
                if (_state.value.playing) resumeDjSession()
            }
            true
        }
        if (pending) return
        val activeDj = dj ?: return
        if (activeDj.mode == mode) return
        cancelCrossfade()
        _source.value = Source("DJ", mode.sessionName)
        // `Dj.setMode` vacía su cola: lo de la cola del reproductor era del otro modo. Como el móvil (`topUpDj` tras el
        // cambio), se quita y se repone. Antes se quedaba y al avanzar el DJ no la reconocía (20/12, 23:42:55: «Mezcla …
        // cancelada al empezar … cambió la cola»).
        val gen = djGeneration.incrementAndGet()
        djReplenishJob?.cancel()
        val split = (currentIndex + 1).coerceIn(0, songQueue.size)
        songQueue = (songQueue.take(split) + songQueue.drop(split).takeWhile { it in manualQueueEntries }).toMutableList()
        _djNextUp.value = emptyList()
        syncQueueFlow()
        scope.launch {
            val cur = songQueue.getOrNull(currentIndex)
            val dur = _state.value.durationMs
            val fadeMs = DesktopTransitionPlanner.effectiveAdhdCrossfadeMs(fadeSeconds, ramSaverEnabled)
            val pos0 = _positionMs.value
            val seg = djMutex.withLock {
                if (dj !== activeDj || djGeneration.get() != gen) return@withLock null
                activeDj.setMode(mode)
                if (mode == DjMode.Adhd && cur != null && dur > 0L && fullOnceTrackId != cur.id) {
                    val base = activeDj.adhdSegment(cur.toTrack(), dur, fadeMs, sectionsOf(cur.id), analysisCache.get(cur.id))
                    // Ya va por delante de su trozo: se queda donde está y solo se elige su salida (en frase).
                    if (base != null && (stay || pos0 > base.startMs)) {
                        activeDj.adhdSegment(
                            cur.toTrack(), dur, fadeMs, sectionsOf(cur.id), analysisCache.get(cur.id),
                            fixedStartMs = pos0, minFadeStartMs = pos0 + AdhdPlanner.LIVE_EXIT_LEAD_MS,
                        )?.takeIf { it.endMs >= pos0 + it.minimumClipMs - 5_000L } ?: base.startingAt(pos0)
                    } else base
                } else null
            }
            if (dj !== activeDj || djGeneration.get() != gen) return@launch
            if (mode == DjMode.Adhd) {
                val pos = _positionMs.value
                val liveSeg = seg?.let { if (pos > it.startMs + 1_500L) it.startingAt(pos) else it }
                _adhdSegment.value = liveSeg
                if (liveSeg != null && pos < liveSeg.startMs) {
                    currentTrackStartOffsetMs = liveSeg.startMs
                    engine.seekTo(liveSeg.startMs)
                }
            } else {
                _adhdSegment.value = null
                _djFullOnce.value = false
                fullOnceTrackId = null
                finishedAdhdTrackKey = null
            }
            maybeReplenishQueue()
        }
    }

    fun reportDjReaction(trackId: String, reaction: DjReaction) {
        val activeDj = dj ?: return
        scope.launch(Dispatchers.IO) {
            djMutex.withLock {
                if (dj === activeDj) runCatching { activeDj.react(trackId, reaction) }
            }
        }
    }

    /** Prepara lo siguiente del DJ; si falla, nada. Con [djMutex]. */
    private suspend fun Dj.fillNextUp(): List<DjPickInfo> =
        withContext(Dispatchers.IO) { runCatching { prepareNextUp(DJ_NEXT_UP_COUNT) }.getOrDefault(emptyList()) }

    /** El DJ avanza hasta [id], si la tenía preparada. Con [djMutex]. */
    private suspend fun Dj.advanceTo(id: String) {
        repeat(nextUp().indexOfFirst { it.track.id == id } + 1) {
            runCatching { next() }.getOrNull()?.let { noteTanda(it.id) }
        }
    }

    /** Apunta la tanda de [id]: la suya o, si no tiene, la de ahora. */
    private fun Dj.noteTanda(id: String): String? = (tandaOf(id) ?: tanda)?.also { djTandas[id] = it }

    private fun noteTandas(picks: List<DjPickInfo>) = picks.forEach { info -> info.tanda?.let { djTandas[info.track.id] = it } }

    /** Quita de «lo siguiente» hasta [id], incluida. */
    private fun dropNextUpTo(id: String) {
        val at = _djNextUp.value.indexOfFirst { it.track.id == id }
        if (at >= 0) _djNextUp.value = _djNextUp.value.drop(at + 1)
    }

    private fun showTandaOf(activeDj: Dj, id: String) {
        (activeDj.tandaOf(id) ?: djTandas[id])?.let {
            djTandas[id] = it
            if (_state.value.id == id) _djTanda.value = it
        }
    }

    /** El estado con [song] sonando en el puesto actual de la cola. */
    private fun playingNow(song: SongItem, playing: Boolean, buffering: Boolean, durationMs: Long) = NowPlaying(
        id = song.id, title = song.title, artist = song.artists.joinToString { it.name }, artists = song.artists.map { it.name to it.id },
        album = song.album?.name, artwork = song.thumbnail, playing = playing, buffering = buffering, durationMs = durationMs,
        upNext = (songQueue.size - 1 - currentIndex).coerceAtLeast(0), index = currentIndex,
    )

    private fun showQuality(id: String, quality: Quality?) {
        quality?.let { StreamInfo.put(id, it) }
        _currentQuality.value = quality
    }

    /** El trozo del DJ rápido, contado desde donde de verdad entró la canción. */
    private fun AdhdSegment.enteredAt(ms: Long?) = if (ms != null && abs(ms - startMs) > 1_500L) startingAt(ms) else this

    override fun skipTo(index: Int) = djIndexGate.locked {
        if (index !in songQueue.indices) return@locked
        advanceAfterRadioFill = false
        recordPlayProgress(completed = false)
        currentIndex = index
        val target = songQueue[index]
        val activeDj = dj
        if (activeDj != null) {
            dropNextUpTo(target.id)
            val gen = djGeneration.get()
            scope.launch {
                djMutex.withLock {
                    if (dj !== activeDj || djGeneration.get() != gen) return@withLock null
                    activeDj.advanceTo(target.id)
                    activeDj.fillNextUp()
                } ?: return@launch
                if (dj === activeDj && djGeneration.get() == gen) {
                    showTandaOf(activeDj, target.id)
                    publishDjTail(activeDj, gen)
                }
            }
        }
        syncQueueFlow()
        startCurrentTrack()
        topUpRadio()
    }

    override fun move(from: Int, to: Int) = djIndexGate.locked {
        if (from !in songQueue.indices || to !in songQueue.indices || from == to || from == currentIndex) return@locked
        if (radio != null && from > currentIndex && to <= currentIndex) return@locked
        cancelCrossfade()
        listOrderTouched = true
        val item = songQueue.removeAt(from)
        songQueue.add(to, item)
        currentIndex = when (currentIndex) {
            in (minOf(from, to)..maxOf(from, to)) -> if (from < to) currentIndex - 1 else currentIndex + 1
            else -> currentIndex
        }
        syncQueueFlow()
        topUpRadio()
    }

    override fun place(from: Int, after: Int?, before: Int?) {
        val target = after ?: before ?: return
        move(from, target)
    }

    override fun remove(index: Int) = djIndexGate.locked {
        if (index !in songQueue.indices) return@locked
        cancelCrossfade()
        val removingCurrent = index == currentIndex
        val wasPlaying = _state.value.playing
        if (removingCurrent) recordPlayProgress(completed = false)
        val removed = songQueue[index]
        if (!removingCurrent && index > currentIndex && dj != null && _djNextUp.value.any { it.track.id == removed.id }) {
            vetoDjNextUp(removed.id)
            return@locked
        }
        songQueue.removeAt(index)
        manualQueueEntries.remove(removed)
        originalQueue?.indexOf(removed)?.takeIf { it >= 0 }?.let { at ->
            originalQueue = originalQueue!!.toMutableList().apply { removeAt(at) }
            ages = ages.toMutableList().apply { if (at < size) removeAt(at) }
        }
        if (index < currentIndex) currentIndex--
        if (songQueue.isEmpty()) {
            stopRadio()
            resolveJob?.cancel(); lyricsJob?.cancel(); resolvingTrack = false
            clearDjSession()
            engine.stop()
            currentIndex = -1
            _state.value = NowPlaying()
            _lyrics.value = null
            _lyricsLoading.value = false
            _source.value = null
        } else if (removingCurrent) {
            currentIndex = currentIndex.coerceAtMost(songQueue.lastIndex)
            startCurrentTrack(playWhenReady = wasPlaying)
        }
        syncQueueFlow()
        topUpRadio()
    }

    /** La cola tal como estaba al vaciarla, para el «Deshacer» del aviso. */
    private class ClearedQueue(
        val songs: List<SongItem>, val index: Int, val manual: List<SongItem>, val original: List<SongItem>?, val ages: List<Float?>,
        val orderTouched: Boolean, val shuffle: Boolean, val radio: RadioQueue<SongItem>?, val auto: Autoplay?, val autoIds: Set<String>,
        val generation: Long,
    )

    private var clearedQueue: ClearedQueue? = null
    private val _canUndoClear = MutableStateFlow(false)
    /** La cola se acaba de vaciar y aún puede volver. Se pierde al poner otra cosa o al cambiar de sesión del DJ. */
    val canUndoClear = _canUndoClear.asStateFlow()

    private fun forgetClearedQueue() = djIndexGate.locked { clearedQueue = null; _canUndoClear.value = false }

    /**
     * Devuelve la cola vaciada sin tocar lo que suena: delante lo de antes, luego lo que haya sonado o añadido desde
     * entonces y detrás lo que quedaba.
     */
    fun undoClearQueue(): Boolean = djIndexGate.locked {
        val saved = clearedQueue ?: return@locked false
        forgetClearedQueue()
        cancelCrossfade()
        val since = songQueue.filterIndexed { i, s -> i <= currentIndex || s.id !in autoIds }
        val added = since.filter { it !== saved.songs[saved.index] }.mapTo(HashSet()) { it.id }
        stopRadio()
        stopAutoplay()
        songQueue = (saved.songs.take(saved.index) + since + saved.songs.drop(saved.index + 1).filter { it.id !in added }).toMutableList()
        currentIndex += saved.index
        manualQueueEntries += saved.manual
        originalQueue = saved.original
        ages = saved.ages
        listOrderTouched = saved.orderTouched
        _shuffle.value = saved.shuffle
        radio = saved.radio
        auto = saved.auto
        autoIds += saved.autoIds
        syncQueueFlow()
        topUpRadio()
        true
    }

    fun clearQueue() = djIndexGate.locked {
        cancelCrossfade()
        clearedQueue = if (songQueue.size < 2 || currentIndex !in songQueue.indices) null else ClearedQueue(
            songQueue.toList(), currentIndex, songQueue.filter { it in manualQueueEntries }, originalQueue, ages, listOrderTouched,
            _shuffle.value, radio, auto, autoIds.toSet(), djGeneration.get(),
        )
        _canUndoClear.value = clearedQueue != null
        manualQueueEntries.clear()
        val cur = currentIndex
        if (cur in songQueue.indices) {
            val curSong = songQueue[cur]
            songQueue.clear()
            songQueue.add(curSong)
            currentIndex = 0
        } else {
            songQueue.clear()
            currentIndex = -1
        }
        originalQueue = songQueue.toList()
        ages = List(songQueue.size) { null }
        stopAutoplay()
        stopRadio()
        syncQueueFlow()
    }

    /** El oído percibe la intensidad en escala logarítmica: potencia 1,5. */
    private fun volumeGain(): Float = _volume.value.let { it * kotlin.math.sqrt(it) }

    /** Normalización de la entrante durante una mezcla: arranca igualada a la saliente y vuelve a la suya al final. */
    private fun matchedIncomingGain(base: Float, match: Float, progress: Float): Float =
        incomingMixGain(base, match, progress)

    fun setVolume(vol: Float) {
        val clamped = vol.coerceIn(0f, 1f)
        _volume.value = clamped
        desktopKv.putString("volume", clamped.toString())
        applyDeckGains()
    }

    fun adjustVolume(delta: Float) {
        setVolume(_volume.value + delta)
    }

    override fun setShuffle(on: Boolean) = setShuffle(on, null)

    fun setShuffle(on: Boolean, listId: String?, temporary: Boolean = false) = djIndexGate.locked {
        val id = listId ?: currentListId
        if (!temporary && id != null) {
            // No guardar indirectamente una repetición que solo se eligió en la cola.
            listModes.save(id, listModes.of(id).copy(shuffle = on))
        }
        if (listId != null && listId != currentListId) return@locked
        cancelCrossfade()
        val changed = _shuffle.value != on
        _shuffle.value = on
        if (!changed || currentIndex !in songQueue.indices) return@locked
        val current = songQueue[currentIndex]
        val played = songQueue.take(currentIndex + 1)
        val pending = songQueue.drop(currentIndex + 1)
        val manual = pending.takeWhile { it in manualQueueEntries }
        val rest = pending.drop(manual.size)
        val (listed, extra) = rest.partition { it.id !in autoIds }
        val next = if (on) {
            if (originalQueue == null) { originalQueue = songQueue.toList(); ages = List(songQueue.size) { null } }
            val original = originalQueue.orEmpty()
            val ageOf = original.withIndex().associate { (i, s) -> s.id to ages.getOrNull(i) }
            val playedIds = played.mapTo(HashSet()) { it.id }
            val order = Shuffle.order(
                listed.map { Shuffle.Item(it.id, it.artists.joinToString { a -> a.name }, ageOf[it.id]) },
                null,
                liked,
                heardAt,
                played = playedIds,
                after = current.artists.joinToString { it.name },
            )
            order.map(listed::get)
        } else {
            val rank = originalQueue.orEmpty().mapIndexed { i, song -> song.id to i }.toMap()
            listed.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
        }
        songQueue = (played + manual + next + extra).toMutableList()
        listOrderTouched = false
        syncQueueFlow()
        retuneListTempo()
    }

    fun setLoop(on: Boolean) = setLoop(if (on) LoopMode.All else LoopMode.Off)

    /** Pasa al siguiente estado del bucle: apagado → lista entera → una canción → apagado. */
    fun cycleLoop(temporary: Boolean = false) = setLoop(_loopMode.value.next, temporary)

    /** Pone el bucle de lo que suena y lo recuerda para esa lista. */
    fun setLoop(mode: LoopMode, temporary: Boolean = false) {
        applyLoopMode(mode)
        if (!temporary) currentListId?.let { listModes.save(it, listModes.of(it).copy(loop = mode)) }
        if (mode != LoopMode.Off) dropAutoplay() else maybeAutoplay()
    }

    private fun applyLoopMode(mode: LoopMode) {
        _loopMode.value = mode
        _loop.value = mode != LoopMode.Off
    }

    internal fun wantsPlayback(): Boolean = transportFade.requestedPlaying ?: _state.value.playing

    override fun toggle() = setPlaying(!wantsPlayback())

    /** Reintenta la canción que no cargó, por donde iba. No es [toggle]: con «Sin conexión» se quiere sonar, y pausaría. */
    internal fun retryCurrent() = djIndexGate.locked {
        if (_state.value.error == null) return@locked
        recoveringId = null
        startCurrentTrack(initialPositionMs = resumeAtMs)
    }

    internal fun setPlaying(playing: Boolean) = djIndexGate.locked {
        val st = _state.value
        if (st.id == null || playing == wantsPlayback()) return@locked
        if (playing && resumeDj != null) { resumeDjSession(); return@locked }
        advanceAfterRadioFill = false
        wantPlay = playing
        if (!playing && st.buffering && resolvingTrack) {
            transportFade.reset()
            resolveJob?.cancel()
            resolvingTrack = false
            val at = resumeAtMs
            engine.stop()
            resumeAtMs = at
            _state.update { it.copy(playing = false, buffering = false, error = null) }
        } else if (st.error != null) {
            recoveringId = null
            startCurrentTrack(initialPositionMs = resumeAtMs)
        } else if (playing && engine.state.value.durationMs <= 0L) {
            startCurrentTrack(initialPositionMs = resumeAtMs)
        } else if (!engine.supportsCrossfade) {
            cancelCrossfade()
            if (playing) engine.resume() else engine.pause()
        } else {
            transportFade.request(
                playing = playing,
                actualPlaying = engine.state.value.playing,
                play = { engine.resume() },
                pause = {
                    cancelCrossfade()
                    engine.pause()
                },
                beforePause = {
                    // El último paso del fundido tiene que oírse antes de que la pausa corte la salida.
                    delay(maxOf(engine.volumeLagMs(), outgoing?.volumeLagMs() ?: 0L))
                },
                awaitAudio = { engine.state.first { !it.playing || !it.buffering } },
            )
        }
    }

    override fun seekTo(ms: Long) = djIndexGate.locked { seekLocked(ms) }

    private fun seekLocked(requestedMs: Long) {
        advanceAfterRadioFill = false
        if (engine.currentTrackId == null && _state.value.id != null) {
            // Aún sin audio (recuperada al abrir, o cargando): empezará ahí.
            resumeAtMs = requestedMs.coerceAtLeast(0L)
            _positionMs.value = resumeAtMs
            if (resolvingTrack) startCurrentTrack(wantPlay, resumeAtMs)
            return
        }
        bridgeFailedPair = null
        val current = songQueue.getOrNull(currentIndex)
        val next = songQueue.getOrNull(nextMixIndex())
        val spec = armedBridgeInfo?.second?.spec ?: preparedNext?.plan?.bridgeSpec
        val ms = if (current != null && next != null && preparingKey == (current.id to next.id)) {
            val markMs = _nextMix.value?.takeIf { it.ready && it.nextId == next.id }?.markMs
            spec?.seekKeepingMix(requestedMs, markMs ?: engine.bridgeMarkMs(spec)) ?: requestedMs
        } else requestedMs
        val keep = current != null && next != null && preparingKey == (current.id to next.id) &&
            (!engine.isPlayingBridge || engine.canKeepBridgeOnSeek(ms)) &&
            fading?.isActive != true && finishFadeJob?.isActive != true &&
            (spec == null || spec.canJoinAfterSeek(ms))
        if (!keep) cancelCrossfade()
        Timber.tag("oto.mix").i("Barra %d → %d ms%s, conserva=%s, estilo=%s, armado=%s",
            engine.currentPositionMs(), ms, if (ms != requestedMs) " (pedido $requestedMs)" else "", keep, spec?.style?.label ?: "pendiente", armedBridgePair != null)
        engine.seekTo(ms)
        wakeCrossfadeWatcher()
    }

    override fun next() {
        // Del DJ solo se guarda la canción: la siguiente la elige una sesión nueva.
        resumeDj?.let { mode -> playDj(mode) { _state.update { it.copy(playing = false, buffering = false) } }; return }
        cancelCrossfade()
        recordPlayProgress(completed = false)
        // Con bucle, detrás de la última vuelve la primera, igual que cuando acaba sola (no se pone una radio).
        val wrapped = djIndexGate.locked {
            if (_loopMode.value == LoopMode.Off || dj != null || radio != null || songQueue.isEmpty() || currentIndex != songQueue.lastIndex) false
            else { currentIndex = 0; syncQueueFlow(); startCurrentTrack(); true }
        }
        if (!wrapped) advanceToNext()
    }

    override fun previous() {
        cancelCrossfade()
        if (restarts() || currentIndex <= 0) { if (engine.currentTrackId == null) seekTo(0L) else engine.seekTo(0L) }
        else stepToPreviousTrack()
    }

    /** El gesto de portada salta a la canción anterior incluso si la actual lleva un rato sonando. */
    fun previousTrack() {
        if (currentIndex <= 0) return
        cancelCrossfade()
        stepToPreviousTrack()
    }

    private fun stepToPreviousTrack() = djIndexGate.locked {
        if (currentIndex <= 0) return@locked
        advanceAfterRadioFill = false
        recordPlayProgress(completed = false)
        currentIndex--
        syncQueueFlow()
        startCurrentTrack()
        topUpRadio()
    }

    private fun onTrackFinished() = djIndexGate.locked {
        val pauseRequested = transportFade.requestedPlaying == false
        recordPlayProgress(completed = true)
        if (_loopMode.value == LoopMode.One && currentIndex in songQueue.indices) {
            startCurrentTrack(playWhenReady = !pauseRequested)
            return@locked
        }
        if (_loopMode.value != LoopMode.Off && currentIndex == songQueue.lastIndex && songQueue.isNotEmpty()) {
            currentIndex = 0
            syncQueueFlow()
            startCurrentTrack(playWhenReady = !pauseRequested)
            return@locked
        }
        advanceToNext(playWhenReady = !pauseRequested)
    }

    private fun advanceToNext(playWhenReady: Boolean = true): Unit = djIndexGate.locked {
        if (currentIndex + 1 < songQueue.size) {
            advanceAfterRadioFill = false
            currentIndex++
            val nextSong = songQueue[currentIndex]
            val activeDj = dj
            if (activeDj != null) {
                dropNextUpTo(nextSong.id)
                val gen = djGeneration.get()
                scope.launch {
                    djMutex.withLock {
                        if (dj === activeDj && djGeneration.get() == gen) {
                            activeDj.advanceTo(nextSong.id)
                            showTandaOf(activeDj, nextSong.id)
                        }
                    }
                    maybeReplenishQueue()
                }
            }
            syncQueueFlow()
            startCurrentTrack(playWhenReady = playWhenReady)
            if (activeDj == null) maybeReplenishQueue()
        } else if (radio != null) {
            advanceAfterRadioFill = true
            topUpRadio()
        } else {
            val gen = djGeneration.get()
            scope.launch {
                val activeDj = dj
                if (activeDj != null) {
                    var pickedSong: SongItem? = null
                    var pickedTanda: String? = null
                    djMutex.withLock {
                        if (dj !== activeDj || djGeneration.get() != gen) return@withLock
                        val nextTrack = withContext(Dispatchers.IO) { runCatching { activeDj.next() }.getOrNull() }
                        if (nextTrack != null && dj === activeDj && djGeneration.get() == gen) {
                            pickedTanda = activeDj.noteTanda(nextTrack.id)
                            pickedSong = nextTrack.toSong()
                            activeDj.fillNextUp()
                        }
                    }
                    val song = pickedSong
                    if (song != null && dj === activeDj && djGeneration.get() == gen) {
                        songQueue.add(song)
                        currentIndex++
                        _djTanda.value = pickedTanda
                        publishDjTail(activeDj, gen)
                        startCurrentTrack(playWhenReady = playWhenReady)
                        return@launch
                    }
                }
                // Una lista sin bucle: lo que ya tenía preparado la reproducción automática (o lo pide ahora).
                if (originalQueue != null && dj == null && radio == null && _loopMode.value == LoopMode.Off) {
                    maybeAutoplay()
                    autoJob?.join()
                    if (currentIndex + 1 < songQueue.size) {
                        currentIndex++
                        syncQueueFlow()
                        startCurrentTrack(playWhenReady = playWhenReady)
                        maybeReplenishQueue()
                        return@launch
                    }
                }
                djIndexGate.locked fallback@{
                    if (djGeneration.get() != gen || currentIndex != songQueue.lastIndex) return@fallback
                    val cur = songQueue.getOrNull(currentIndex) ?: return@fallback
                    if (radio == null) radio = newRadio(cur.id)
                    advanceAfterRadioFill = true
                    topUpRadio()
                }
            }
        }
    }

    private fun maybeAutoplay() {
        if (originalQueue == null || radio != null || dj != null || _loopMode.value != LoopMode.Off || songQueue.isEmpty()) return
        if (songQueue.size - 1 - currentIndex > RADIO_AHEAD) return
        val a = auto ?: run {
            val items = songQueue.filter { it.id !in autoIds }.map { Shuffle.Item(it.id, it.artists.joinToString { a -> a.name }, null) }
            Autoplay(Autoplay.seeds(items, songQueue.last().id, liked)).also { auto = it }
        }
        if (autoJob?.isActive == true) return
        autoJob = scope.launch {
            val exclude = HashSet<String>()
            songQueue.forEach { s -> exclude += s.id; exclude += songKey(s.title, s.artists.joinToString { it.name }) }
            val last = songQueue.lastOrNull()?.id
            repeat(RADIO_PAGES) {
                val fresh = withContext(Dispatchers.IO) { runCatching { a.next(exclude, last) }.getOrDefault(emptyList()) }
                val finished = djIndexGate.locked {
                    if (auto !== a) return@locked true
                    val queued = songQueue.mapTo(HashSet()) { it.id }
                    val new = fresh.filter { queued.add(it.id) }
                    if (new.isEmpty()) return@locked false
                    new.forEach { autoIds += it.id }
                    songQueue.addAll(new)
                    syncQueueFlow()
                    true
                }
                if (finished) return@launch
            }
        }
    }

    private fun stopAutoplay() {
        autoJob?.cancel(); autoJob = null
        auto = null
        autoIds.clear()
    }

    private fun dropAutoplay() {
        if (auto == null && autoIds.isEmpty()) return
        val ids = HashSet(autoIds)
        stopAutoplay()
        val kept = songQueue.filterIndexed { i, s -> i <= currentIndex || s.id !in ids }
        if (kept.size != songQueue.size) {
            cancelCrossfade()
            songQueue = kept.toMutableList()
            syncQueueFlow()
        }
    }

    /** Reintentos seguidos de rellenar la cola del DJ que salieron vacíos ([djRefillRetryMs]). */
    @Volatile private var djRefillAttempts = 0

    private fun maybeReplenishQueue() {
        maybeAutoplay()
        val activeDj = dj
        if (activeDj != null) {
            val split = (currentIndex + 1).coerceIn(0, songQueue.size)
            val djUpcoming = songQueue.drop(split).count { it !in manualQueueEntries }
            if (djUpcoming >= DJ_NEXT_UP_COUNT) {
                retuneDjTempo()
                return
            }
            if (djReplenishJob?.isActive == true) return
            val gen = djGeneration.get()
            djReplenishJob = scope.launch {
                val nextUp = djMutex.withLock {
                    if (dj !== activeDj || djGeneration.get() != gen) return@withLock null
                    activeDj.fillNextUp()
                } ?: return@launch
                if (dj === activeDj && djGeneration.get() == gen) {
                    publishDjTail(activeDj, gen)
                    retuneDjTempo()
                }
                // Nada que poner aún (perfil vacío o red lenta: el DJ espera 5 s a YouTube y se rinde). Antes no se volvía
                // a pedir hasta acabar la canción y la sesión podía quedarse en la semilla. Se reintenta unas veces.
                if (nextUp.isEmpty()) {
                    val wait = djRefillRetryMs(djRefillAttempts++) ?: return@launch
                    Timber.tag("dj").d("cola vacía: se vuelve a pedir en %d ms", wait)
                    delay(wait)
                    val self = coroutineContext[Job]
                    if (dj === activeDj && djGeneration.get() == gen) scope.launch { self?.join(); maybeReplenishQueue() }
                } else djRefillAttempts = 0
            }
        } else topUpRadio()
    }

    private fun newRadio(id: String) = RadioQueue(id, { s: SongItem ->
        RadioTrackKey(s.id, songKey(s.title, s.artists.joinToString { it.name }))
    }, { it })

    private fun stopRadio() {
        radio = null
        advanceAfterRadioFill = false
        radioJob?.cancel()
        radioJob = null
    }

    private fun topUpRadio(): Unit = djIndexGate.locked {
        val session = radio ?: return@locked
        if (radioJob?.isCompleted == false || !session.needsRefill(songQueue.size, currentIndex)) return@locked
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                var pagesRequested = 0
                while (isActive) {
                    val seeds = djIndexGate.locked readQueue@{
                        if (radio !== session || !session.needsRefill(songQueue.size, currentIndex)) return@readQueue null
                        val fresh = session.take(songQueue, currentIndex)
                        if (fresh.isNotEmpty()) {
                            songQueue.addAll(fresh)
                            syncQueueFlow()
                            if (advanceAfterRadioFill) advanceToNext()
                        }
                        if (!session.needsRefill(songQueue.size, currentIndex)) return@readQueue null
                        songQueue.asReversed().map { it.id }
                    } ?: break
                    if (pagesRequested == RADIO_PAGES) {
                        delay(RADIO_RETRY_MS)
                        pagesRequested = 0
                    }
                    val page = withContext(Dispatchers.IO) { session.fetch(seeds) }
                    pagesRequested++
                    djIndexGate.locked {
                        if (radio === session) session.offer(page.getOrDefault(emptyList()))
                    }
                    if (page.isFailure) delay(RADIO_RETRY_MS)
                }
            } finally {
                djIndexGate.locked {
                    if (radio === session) {
                        radioJob = null
                        if (isActive) topUpRadio()
                    }
                }
            }
        }
        radioJob = job
        job.start()
    }

    fun radioSeed(): String? = djIndexGate.locked { radio?.seed }

    fun prepareTransfer(
        songs: List<SongItem>,
        index: Int,
        positionMs: Long,
        shuffled: Boolean,
        manualIndices: Set<Int> = emptySet(),
        radioSeed: String? = null,
        source: Source? = null,
    ) = djIndexGate.locked {
        engine.pause()
        _shuffle.value = shuffled
        stopAutoplay(); currentListId = null
        clearDjSession()
        stopRadio()
        listOrderTouched = false
        radio = radioSeed?.let(::newRadio)
        originalQueue = songs.toList()
        ages = List(songs.size) { null }
        currentIndex = index.coerceIn(songs.indices)
        songQueue = songs.mapIndexed { i, song ->
            if (i in manualIndices) song.copy().also { manualQueueEntries += it } else song
        }.toMutableList()
        syncQueueFlow()
        _source.value = source
        startCurrentTrack(false, positionMs)
        topUpRadio()
    }

    /**
     * La sesión del DJ que sonaba al cerrar: vuelve a empezar desde su canción cuando le das al play. Sigue aquí hasta
     * que la nueva está montada (tarda unos segundos): cerrar Oto en ese rato guardaba una cola «DJ» sin DJ.
     */
    @Volatile private var resumeDj: DjMode? = null

    private fun resumeDjSession() {
        val mode = resumeDj ?: return
        val song = songQueue.getOrNull(currentIndex) ?: return
        _state.update { it.copy(playing = true, buffering = true) }
        // Sin conexión no hay sesión, pero la canción puede estar guardada.
        startDjSession(mode.sessionMode, song, whole = _djFullOnce.value) { djIndexGate.locked { if (dj == null && _state.value.id == song.id) startCurrentTrack(initialPositionMs = resumeAtMs) } }
    }

    /** Lo que hay puesto, para volver a encontrarlo al abrir Oto. Null si no hay nada. */
    internal fun resumeState(): ResumeState? = djIndexGate.locked {
        val current = songQueue.getOrNull(currentIndex) ?: return@locked null
        val now = _state.value
        val base = ResumeState(
            songs = listOf(current.toHeard()), index = 0, positionMs = position(), shuffle = _shuffle.value,
            repeatMode = when (_loopMode.value) { LoopMode.Off -> 0; LoopMode.One -> 1; LoopMode.All -> 2 },
            durationMs = now.durationMs.takeIf { now.id == current.id } ?: 0L,
            source = _source.value,
        )
        val mode = dj?.mode ?: resumeDj
        if (mode != null) base.copy(djMode = mode)
        else base.copy(
            songs = songQueue.map { it.toHeard() }, index = currentIndex, radioSeed = radio?.seed, listId = currentListId,
            original = originalQueue?.map { it.id }?.takeIf { ids -> ids != songQueue.map { it.id } }.orEmpty(),
            manual = songQueue.indices.filterTo(LinkedHashSet()) { songQueue[it] in manualQueueEntries },
            auto = autoIds.toSet(),
        )
    }

    /** Deja puesto lo de la última vez, en pausa y sin bajar nada hasta que le das al play. No pisa lo que ya haya. */
    internal fun restore(saved: ResumeState): Boolean = djIndexGate.locked {
        val song = saved.current?.toSong()
        if (song == null || songQueue.isNotEmpty() || _state.value.id != null) return@locked false
        songQueue = saved.songs.mapTo(ArrayList()) { it.toSong() }
        currentIndex = saved.index
        manualQueueEntries += saved.manual.mapNotNull(songQueue::getOrNull)
        currentListId = saved.listId
        _shuffle.value = saved.shuffle
        applyLoopMode(when (saved.repeatMode) { 1 -> LoopMode.One; 2 -> LoopMode.All; else -> LoopMode.Off })
        // Versiones anteriores podían guardar «DJ» sin su modo. Con una sola canción era el DJ arrancando y se retoma; con más,
        // la sesión ya se había perdido y es una cola normal.
        val lostDj = saved.source?.takeIf { saved.djMode == null && it.kind == "DJ" }
        val djMode = (saved.djMode ?: lostDj?.takeIf { saved.songs.size == 1 }
            ?.let { s -> DjMode.fromSessionTitle(s.title) ?: savedDjMode })?.sessionMode
        _source.value = if (djMode != null) Source("DJ", djMode.sessionName) else saved.source.takeIf { lostDj == null }
        radio = saved.radioSeed?.let(::newRadio)
        autoIds += saved.auto
        if (radio == null) {
            val byId = songQueue.associateBy { it.id }
            originalQueue = saved.original.mapNotNull(byId::get).ifEmpty { songQueue.filter { it.id !in autoIds } }
            ages = List(originalQueue!!.size) { null }
        }
        resumeDj = djMode
        if (djMode != null) { _djActive.value = true; _djMode.value = djMode }
        resumeAtMs = if (djMode != null) 0L else saved.positionMs
        currentTrackStartOffsetMs = resumeAtMs
        wantPlay = false
        syncQueueFlow()
        val at = songQueue[currentIndex]
        _positionMs.value = resumeAtMs
        _state.value = NowPlaying(
            id = at.id, title = at.title, artist = at.artists.joinToString { it.name }, artists = at.artists.map { it.name to it.id },
            artwork = at.thumbnail, durationMs = saved.durationMs, upNext = songQueue.size - 1 - currentIndex, index = currentIndex,
        )
        fetchLyrics(at)
        true
    }

    private fun startCurrentTrack(playWhenReady: Boolean = true, initialPositionMs: Long = 0L) {
        val song = songQueue.getOrNull(currentIndex) ?: return
        bridgeFailedPair = null
        cancelCrossfade()
        engine.stop()
        transportFade.reset()
        tempoReturnJob?.cancel(); tempoReturnJob = null
        resolveJob?.cancel()
        engine.setTempo(1f)
        _currentQuality.value = null
        finishedAdhdTrackKey = null
        fullOnceTrackId = null
        _djFullOnce.value = false
        resolvingTrack = true
        resumeAtMs = initialPositionMs
        wantPlay = playWhenReady
        resumeDj = null
        // Empieza una canción sin sesión del DJ (traída del otro aparato, o no se pudo retomar): deja de anunciarse, o el
        // panel diría «DJ» sin los botones del DJ ni «Mezclas | Enteras».
        if (dj == null) {
            if (_djActive.value) { _djActive.value = false; _djMode.value = savedDjMode }
            if (_source.value?.kind == "DJ") _source.value = null
        }
        if (recoveringId != song.id) recoveringId = null
        val durGuess = (song.duration ?: 0).takeIf { it > 0 }?.times(1000L) ?: 0L
        val activeDj = dj
        val fadeMs = DesktopTransitionPlanner.effectiveAdhdCrossfadeMs(fadeSeconds, ramSaverEnabled)
        val cachedAudio = analysisCache.get(song.id)
        val initialAdhdSeg = if (activeDj?.mode == DjMode.Adhd && durGuess > 0L) {
            activeDj.adhdSegment(song.toTrack(), durGuess, fadeMs, sectionsOf(song.id), cachedAudio)
        } else null
        _adhdSegment.value = initialAdhdSeg
        _djTanda.value = if (activeDj != null) djTandas[song.id] else null
        val startPosMs = if (initialPositionMs > 0L) initialPositionMs else initialAdhdSeg?.startMs ?: 0L
        currentTrackStartOffsetMs = startPosMs

        val resolveAdhdStart: ((Long) -> Long)? = if (initialPositionMs == 0L && initialAdhdSeg == null && activeDj?.mode == DjMode.Adhd) {
            { actualDurMs ->
                val targetFile = engine.cachedAudioFile()
                if (sectionsOf(song.id).size < 3 && analysisCache.get(song.id) == null && targetFile != null && !LongAudio.isLong(actualDurMs)) {
                    kotlinx.coroutines.runBlocking { engine.analyzeSync(targetFile, song.id) }
                }
                val seg = kotlinx.coroutines.runBlocking {
                    djMutex.withLock {
                        if (dj === activeDj && activeDj.mode == DjMode.Adhd && fullOnceTrackId != song.id) {
                            activeDj.adhdSegment(song.toTrack(), actualDurMs, fadeMs, sectionsOf(song.id), analysisCache.get(song.id))
                        } else null
                    }
                }
                if (_state.value.id == song.id && fullOnceTrackId != song.id) {
                    _adhdSegment.value = seg
                    val s = seg?.startMs ?: 0L
                    currentTrackStartOffsetMs = s
                    s
                } else 0L
            }
        } else null

        resolveJob = scope.launch {
            val tier = prefs.desktopStreamTier()

            _state.value = playingNow(song, playing = playWhenReady, buffering = true, durationMs = durGuess)
            prefs.addHeard(song.toHeard())
            fetchLyrics(song)

            // Lo guardado puede ser lo que falla (un archivo dañado): al segundo intento se pide otra vez.
            val fresh = recoveringId == song.id && otherAttempts >= 2
            val resolved = audioSource(song.id, tier, fresh)
            val local = resolved.getOrNull() as? AudioSource.Local
            if (local != null) {
                showQuality(song.id, local.quality)
                currentLoudnessGain = gainForTrack(song.id, local.loudnessDb)
                engine.setGain(volumeGain(), currentLoudnessGain)
                resolvingTrack = false
                engine.loadLocalFile(
                    file = local.file,
                    durationMs = durGuess,
                    playWhenReady = playWhenReady,
                    initialPositionMs = startPosMs,
                    trackId = song.id,
                    resolveInitialPositionMs = resolveAdhdStart,
                )
                return@launch
            }

            resolved.onSuccess { source ->
                val stream = (source as AudioSource.Remote).stream
                showQuality(song.id, stream.quality)
                val gain = gainForTrack(song.id, stream.loudnessDb)
                currentLoudnessGain = gain
                engine.setGain(volumeGain(), gain)
                resolvingTrack = false
                engine.loadAndPlay(
                    cacheKey = tier.key(song.id),
                    streamUrl = stream.url,
                    headers = stream.headers,
                    contentLength = stream.contentLength,
                    durationMs = durGuess,
                    codec = stream.quality.codec,
                    playWhenReady = playWhenReady,
                    initialPositionMs = startPosMs,
                    trackId = song.id,
                    resolveInitialPositionMs = resolveAdhdStart,
                    renew = { renewed(song.id, tier, stream) },
                )
            }.onFailure { err ->
                Timber.e(err, "No se pudo resolver stream para ${song.id}")
                val songUnplayable = UnplayableTracks.isUnplayable(err)
                if (!songUnplayable) { recoverCurrent(err, playWhenReady, initialPositionMs); return@onFailure }
                resolvingTrack = false
                unplayable += song.id
                val failures = ++resolveFailuresInARow
                val hasNext = currentIndex + 1 < songQueue.size || dj != null
                if (songQueue.getOrNull(currentIndex)?.id == song.id && UnplayableTracks.shouldSkip(failures, hasNext)) {
                    // Antes se quedaba aquí parado (10 min la noche del 23/11). No se apunta como escucha ni como salto:
                    // no la pasaste tú.
                    Timber.tag("oto.mix").i("«%s» (%s) no está disponible: se salta (%d seguidas)", song.title, song.id, failures)
                    advanceToNext(playWhenReady)
                } else {
                    val message = playbackResolveError(err, songUnplayable, failures)
                    _state.update { it.copy(playing = false, buffering = false, error = message) }
                }
            }
        }
    }

    private fun gainForTrack(trackId: String, streamLoudnessDb: Double? = null): Float {
        val db = streamLoudnessDb ?: downloads.loudness(trackId)
        if (db != null) return safeLoudnessGain(db)
        val lufs = analysisCache.get(trackId)?.integratedLufs?.takeIf { it.isFinite() && it > -14.0 }
        return if (lufs != null) safeLoudnessGain(lufs + 14.0) else 1f
    }

    private fun safeLoudnessGain(loudnessDb: Double?): Float {
        val db = loudnessDb?.takeIf { it.isFinite() } ?: return 1f
        val linear = 10f.pow(-db.toFloat() / 20f)
        return if (linear.isFinite()) min(1f, linear).coerceIn(0.25f, 1f) else 1f
    }

    private var lyricsPrefetchJob: Job? = null

    /** Busca ya la letra (y su romanización) de las dos siguientes, para que salga al instante al cambiar. */
    private fun prefetchNextLyrics(current: SongItem) {
        lyricsPrefetchJob?.cancel()
        val upcoming = songQueue.indexOfFirst { it.id == current.id }.takeIf { it >= 0 }
            ?.let { songQueue.drop(it + 1).take(2) }.orEmpty()
        if (upcoming.isEmpty()) return
        lyricsPrefetchJob = scope.launch(Dispatchers.IO) {
            for (next in upcoming) {
                val durMs = (next.duration ?: 0).takeIf { it > 0 }?.times(1000L) ?: continue
                runCatching {
                    val fetched = lyricsStore.get(LyricsQuery(next.id, next.title, next.artists.joinToString { it.name }, next.album?.name, durMs))
                    (fetched.lyrics as? Lyrics.Synced)?.takeIf { it.language != null }?.let { lyricsStore.romanized(next.id, it) }
                }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            }
        }
    }

    private fun fetchLyrics(song: SongItem) {
        lyricsJob?.cancel()
        val ready = lyricsStore.peek(song.id)
        _lyrics.value = ready
        _lyricsLoading.value = ready == null
        lyricsJob = scope.launch(Dispatchers.IO) {
            val artist = song.artists.joinToString { it.name }
            if ((song.duration ?: 0) <= 0) {
                withTimeoutOrNull(3000) { _state.first { it.id != song.id || it.durationMs > 0 } }
                if (_state.value.id != song.id) return@launch
            }
            val durMs = ((song.duration ?: 0).takeIf { it > 0 }?.times(1000L)) ?: _state.value.durationMs
            val query = LyricsQuery(
                id = song.id,
                title = song.title,
                artist = artist,
                album = song.album?.name,
                durationMs = durMs,
            )
            try {
                var fetched = lyricsStore.get(query)
                if (_state.value.id == song.id) {
                    _lyrics.value = fetched.lyrics
                    _lyricsLoading.value = false
                }
                prefetchNextLyrics(song)
                for (wait in listOf(20_000L, 90_000L)) {
                    if (fetched.final) break
                    delay(wait)
                    fetched = lyricsStore.get(query)
                    if (_state.value.id != song.id) break
                    if (fetched.lyrics.rank > _lyrics.value.rank) _lyrics.value = fetched.lyrics
                }
                if (fetched.final && _state.value.id == song.id) _lyrics.value?.let { lyricsStore.put(song.id, it) }
                if (fetched.lyrics is Lyrics.Plain) lyricsStore.refreshPlain(query)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "No se pudo buscar la letra")
            } finally {
                if (_state.value.id == song.id) _lyricsLoading.value = false
            }
        }
    }

    /** [mixOut]: la saliente deja paso con una mezcla (posición donde empieza, largo): cuenta hasta su mitad. */
    private fun recordPlayProgress(completed: Boolean, mixOut: Pair<Long, Long>? = null) {
        val cur = _state.value
        val id = cur.id ?: return
        val dur = cur.durationMs
        val seg = _adhdSegment.value
        val listenedMs = if (mixOut != null) {
            DesktopTransitionPlanner.mixOutListenedMs(mixOut.first, mixOut.second, dur, seg, currentTrackStartOffsetMs)
        } else DesktopTransitionPlanner.listenedDurationMs(
            completed = completed,
            positionMs = _positionMs.value,
            durationMs = dur,
            adhdSegment = seg,
            startOffsetMs = currentTrackStartOffsetMs,
        )
        val activeDj = dj
        if (listenedMs < 2000L && activeDj == null) return
        val song = songQueue.firstOrNull { it.id == id }?.toTrack()
        scope.launch(Dispatchers.IO) {
            runCatching {
                var kind: io.github.iaguito22.oto.dj.Kind? = null
                if (activeDj != null) {
                    djMutex.withLock {
                        if (dj === activeDj) {
                            kind = activeDj.picks.lastOrNull { p -> p.track.id == id }?.kind
                            if (kind != null) {
                                activeDj.heard(id, listenedMs, dur.coerceAtLeast(listenedMs))
                            }
                        }
                    }
                }
                if (song != null && listenedMs >= 2000L) {
                    plays.add(Play(id, song.title, song.artist, song.artistId, System.currentTimeMillis(), listenedMs, dur.coerceAtLeast(listenedMs), kind))
                }
                if (id in autoIds && song != null && listenedMs >= 2000L) auto?.heard(id, song.artist, listenedMs, dur)
            }
        }
    }

    private fun syncQueueFlow() {
        if (clearedQueue?.let { it.generation != djGeneration.get() } == true) forgetClearedQueue()
        radio?.let { session ->
            val trim = session.trim(songQueue, currentIndex)
            if (trim.from > 0 || trim.until < songQueue.size) {
                songQueue = songQueue.subList(trim.from, trim.until).toMutableList()
                currentIndex -= trim.from
            }
        }
        if (manualQueueEntries.isNotEmpty()) {
            val queue = radio?.withDeferred(songQueue) ?: songQueue
            val block = queue.drop(currentIndex + 1).takeWhile { it in manualQueueEntries }
            manualQueueEntries.clear()
            manualQueueEntries.addAll(block)
        }
        _queue.value = songQueue.mapIndexed { idx, s ->
            QueueEntry(
                index = idx,
                id = s.id,
                title = s.title,
                artist = s.artists.joinToString { it.name },
                artwork = s.thumbnail,
                artistId = s.artists.firstOrNull()?.id,
                manual = s in manualQueueEntries,
            )
        }
        _previousEntry.value = if (currentIndex > 0) _queue.value.getOrNull(currentIndex - 1) else null
        _state.update { it.copy(index = currentIndex, upNext = (songQueue.size - currentIndex - 1).coerceAtLeast(0)) }
    }

    /** Utilidades internas para el Estudio de mezclas custom (reutilizan caché, análisis, letras y stems ONNX de Oto). */
    internal val studioStemSeparator: DesktopOnnxStemSeparator get() = stemSeparator

    internal fun studioDownloadedEntries(): List<DesktopDownloads.Entry> =
        downloads.entries.value.values.filter { it.state == DesktopDownloads.State.Done }

    /** Si no se puede traer, lanza la causa. */
    internal suspend fun studioResolveAudioFile(trackId: String): File = withContext(Dispatchers.IO) {
        downloads.localFile(trackId)?.takeIf { it.isFile && it.length() > 0L }?.let { return@withContext it }
        val studioDir = File(OtoDirs.cacheDir, "mix-studio").apply { mkdirs() }
        val cached = File(studioDir, "$trackId.audio")
        if (cached.isFile && cached.length() > 32_768L) return@withContext cached
        // Con tope: aquí hay alguien mirando cómo carga. Sin red, pedirla en baja solo doblaría la espera.
        val stream = withTimeoutOrNull(40_000) {
            InnerTubeXPlayer.resolve(trackId, Tier.High).getOrElse {
                if (LoadProblem.isOffline(it)) throw it
                InnerTubeXPlayer.resolve(trackId, Tier.Low).getOrThrow()
            }
        } ?: throw java.io.IOException("YouTube no contesta")
        val tmp = File(studioDir, "$trackId.part").apply { delete() }
        try {
            downloadChunked(stream.url, stream.headers, stream.contentLength, tmp)
            if (tmp.isFile && tmp.length() > 16_384L) {
                cached.delete()
                if (!tmp.renameTo(cached)) tmp.copyTo(cached, overwrite = true)
                cached
            } else throw IllegalStateException("Audio vacío")
        } finally {
            tmp.delete()
        }
    }

    internal suspend fun studioAnalyzeTrack(file: File, trackId: String): io.github.iaguito22.oto.dj.AudioMetrics? =
        analyzeFile(file, trackId)

    internal suspend fun studioLyricsFor(trackId: String, title: String, artist: String, durationSec: Int): Lyrics.Synced? {
        val local = lyricsStore.cached(trackId)
        val alignedLocal = lyricsStore.peekAligned(trackId) as? Lyrics.Synced
        if (alignedLocal != null) return alignedLocal
        if (local is Lyrics.Synced) return local
        val fetched = runCatching {
            lyricsStore.get(io.github.iaguito22.oto.lyrics.LyricsQuery(trackId, title, artist, album = null, durationMs = durationSec * 1000L))
        }.getOrNull()?.lyrics
        return (lyricsStore.peekAligned(trackId) as? Lyrics.Synced) ?: (fetched as? Lyrics.Synced)
    }

    private companion object {
        /** Con cuántas por delante se piden las parecidas al acabar una lista (igual que el móvil). */
        const val RADIO_AHEAD = 2
        const val RADIO_PAGES = 3
        const val RADIO_RETRY_MS = 8_000L
        const val DJ_NEXT_UP_COUNT = 3
        private const val DJ_TEMPO_RETRY_MS = 300L
        /** Corte en drop: lo que tiene que faltar para el corte al empezar (si no, la mezcla va como fundido). */
        const val DROP_CUT_MARGIN_MS = 60L
        /** Antes de un fundido en vivo, cuándo se deja de llenar la salida: más que [PcmOutput.LEAD_MS], para que dé tiempo a vaciarla. */
        const val LIVE_FADE_LEAD_MS = 4_000L
        /** Corte en drop: margen sobre el silencio para esperar a B antes de darlo por perdido. */
        const val DROP_CUT_WAIT_EXTRA_MS = 4_000L
        /** Lo más pronto que se separan los stems de una mezcla (separar demasiado pronto arriesga un plan que cambie). */
        const val STEM_PREFETCH_MAX_LEAD_MS = 150_000L
        /** Las direcciones de YouTube duran horas; con esto basta para saltar a la siguiente mientras baja. */
        const val AHEAD_STREAM_NANOS = 5 * 60 * 1_000_000_000L
    }

    /** Lo que tarda B en sonar desde que se arranca (medido en cada corte en drop; ver [DropCutScript.resumeBAtMs]). */
    @Volatile private var dropCutLagMs = 220L
}

/**
 * La cola del DJ que va detrás de [keptIds] (lo ya sonado y la que suena): sin repetir ninguna de ellas. Si «Siguiente»
 * movió el índice antes de que el DJ consumiera esa canción, su cola aún empieza por la que suena.
 */
internal fun djTailAfter(keptIds: List<String>, nextUp: List<DjPickInfo>): List<DjPickInfo> {
    // Solo lo último (la que suena y las de justo antes): lo de antes del DJ no es parte de su cola y no debe filtrarse.
    val kept = keptIds.takeLast(3).toHashSet()
    return nextUp.filter { it.track.id !in kept }
}

/**
 * Lo que la revisión por tempo del DJ no puede cambiar en el PC: la que suena, la siguiente, la de después y lo que se
 * prepara para el fundido. «Siguiente» mueve el índice sin esperar a `djMutex` (consume la cola del DJ después, con el
 * candado): si avanza mientras se revisa, la de después pasa a ser la siguiente, y ya estaba protegida. Así la
 * revisión solo toca lo que sigue detrás, que es justo la última de la cola (la que acaba de entrar).
 */
internal fun djTempoProtected(
    queueIds: List<String>, currentIndex: Int, preparedId: String?, preparingId: String?,
    upcomingIds: List<String>,
): Set<String> =
    buildSet {
        // Las manuales pueden desplazar B/C fuera de current+2 en la cola del reproductor.
        addAll(io.github.iaguito22.oto.dj.DjTempoMatch.protectedUpcomingIds(upcomingIds))
        for (i in currentIndex..currentIndex + 2) queueIds.getOrNull(i)?.let(::add)
        preparedId?.let(::add)
        preparingId?.let(::add)
    }

/**
 * DJ Club con el selector ([Dj.selectionShortlist]): no se tocan la que suena, la siguiente (su puente ya se prepara)
 * ni lo que se prepara para el fundido. La de después sí, porque es uno de los dos huecos del selector: si «Siguiente»
 * avanza mientras se revisa, cambia la época de [IndexGate] y la revisión se deshace entera y se repite. La primera de
 * la cola del DJ nunca la cambia el selector, aunque la siguiente del reproductor sea una manual.
 */
internal fun djClubProtected(queueIds: List<String>, currentIndex: Int, preparedId: String?, preparingId: String?): Set<String> =
    buildSet {
        for (i in currentIndex..currentIndex + 1) queueIds.getOrNull(i)?.let(::add)
        preparedId?.let(::add)
        preparingId?.let(::add)
    }

/**
 * Candado y época de lo que suena. [moving] cambia el índice (y sube la época) con el candado; [publishIfStill] publica
 * con el mismo candado solo si la época sigue igual. Comprobar y publicar no se pueden separar por un avance.
 */
internal class IndexGate {
    private val lock = Any()

    @Volatile
    var epoch = 0L
        private set

    fun moving(change: () -> Unit) {
        synchronized(lock) {
            change()
            epoch++
        }
    }

    /** Con el índice quieto (cualquier publicación de la cola: lee el índice y escribe la cola de una vez). */
    fun <T> locked(block: () -> T): T = synchronized(lock, block)

    fun publishIfStill(epochBefore: Long, publish: () -> Unit): Boolean = synchronized(lock) {
        if (epoch != epochBefore) return@synchronized false
        publish()
        true
    }
}

/**
 * Ganancia de normalización de la entrante en el punto [progress] (0–1) de la mezcla: empieza en `base × match` (igualada
 * a la saliente) y desde el 55 % vuelve en curva suave a [base], como en el móvil. Nunca pasa de 1 (salvo que [base] ya lo
 * haga): la salida es PCM de 16 bits sin limitador y subir una canción ya masterizada la recorta.
 */
internal fun incomingMixGain(base: Float, match: Float, progress: Float): Float {
    val settle = io.github.iaguito22.oto.dj.DjGains.smoothStep(((progress - 0.55f) / 0.45f).coerceIn(0f, 1f))
    val m = match.takeIf { it.isFinite() }?.coerceIn(0.65f, 1.45f) ?: 1f
    val g = base * (m + (1f - m) * settle)
    return g.coerceIn(0.25f, maxOf(base, 1f))
}

/**
 * Lo que la cola dice de la próxima mezcla. Con la siguiente ya preparada y un plan que decide NO mezclar (fundido 0
 * para no pisar un estribillo, o enlace al final), no hay nada que anunciar: antes se quedaba en «Preparando» para
 * siempre, sobre todo en listas normales.
 */
internal fun nextMixState(nextId: String, prepared: Boolean, window: Pair<Long, Long>?, style: String?, preparing: Boolean):
    DesktopPlayerConnection.NextMix? = when {
    prepared && window != null -> DesktopPlayerConnection.NextMix(
        nextId = nextId,
        startMs = window.first,
        switchMs = window.first + window.second / 2,
        style = style ?: "Fundido suave",
        ready = true,
    )
    prepared -> null
    preparing -> DesktopPlayerConnection.NextMix(nextId, null, null, null, ready = false)
    else -> null
}

/**
 * Mensaje visible cuando no se pudo resolver una canción que no es recuperable. Nunca deja `error = null` ni enseña un
 * texto técnico en inglés cuando `err.message` falta o viene de la extracción.
 */
internal fun playbackResolveError(err: Throwable, songUnplayable: Boolean, failures: Int): String =
    if (songUnplayable && failures > UnplayableTracks.MAX_SKIPS_IN_A_ROW) {
        PlaybackNotice.noAudio(failures)
    } else {
        LoadProblem.of(err).text.ifBlank { PlaybackNotice.Failed }
    }
