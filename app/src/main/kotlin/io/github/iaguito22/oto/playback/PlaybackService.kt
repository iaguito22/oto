package io.github.iaguito22.oto.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import android.os.Handler
import androidx.media3.common.Format
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.DEFAULT_SMART_MIX_SECONDS
import io.github.iaguito22.oto.DEFAULT_STEM_MIX
import io.github.iaguito22.oto.SmartMixMode
import io.github.iaguito22.oto.StemMixMode
import io.github.iaguito22.oto.MainActivity
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.QualityMode
import io.github.iaguito22.oto.dj.AdhdPlanner
import io.github.iaguito22.oto.dj.AdhdSegment
import io.github.iaguito22.oto.dj.AudioAnalysisCache
import io.github.iaguito22.oto.dj.AudioMetrics
import io.github.iaguito22.oto.dj.SongSection
import io.github.iaguito22.oto.dj.Dj
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.DjGenre
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjMood
import io.github.iaguito22.oto.dj.stems.StemTiming
import io.github.iaguito22.oto.dj.DjPickInfo
import io.github.iaguito22.oto.dj.DjReaction
import io.github.iaguito22.oto.dj.DjSelectionContext
import io.github.iaguito22.oto.dj.DjTransitionPlan
import io.github.iaguito22.oto.dj.DjBridgeRenderer
import io.github.iaguito22.oto.dj.StemDeadline
import io.github.iaguito22.oto.dj.DjTransitionPlanner
import io.github.iaguito22.oto.dj.Kind
import io.github.iaguito22.oto.dj.Memory
import io.github.iaguito22.oto.dj.Play
import io.github.iaguito22.oto.dj.Profile
import io.github.iaguito22.oto.dj.ListMixOrder
import io.github.iaguito22.oto.dj.RadioTempoOrder
import io.github.iaguito22.oto.dj.SongSections
import io.github.iaguito22.oto.dj.Track
import io.github.iaguito22.oto.dj.adhdSegment
import io.github.iaguito22.oto.importer.songKey
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsQuery
import io.github.iaguito22.oto.lyrics.LyricsSource
import io.github.iaguito22.oto.traced
import io.github.iaguito22.oto.toSong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlin.math.pow

/**
 * Reproducción en segundo plano. Media3 da con esto la notificación, los controles de la pantalla de bloqueo
 * y los de los auriculares; aquí solo vive lo propio: resolver el stream al abrirlo, reintentar y la radio.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaLibrarySession
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val cache by lazy { (application as OtoApp).audioCache }

    private val urls = StreamUrlCache()
    private val bandwidth by lazy { DefaultBandwidthMeter.getSingletonInstance(this) }
    // La calidad de cada canción que suena o va a sonar: se decide al empezar a cargarla y ya no cambia (ver [Tier]).
    private val tiers = ConcurrentHashMap<String, Tier>()
    @Volatile private var mode = QualityMode.Auto
    // La del móvil y la de Android Auto (null: la misma); [mode] es la que vale ahora (ver [updateQuality]).
    private var phoneQuality = QualityMode.Auto
    private var carQuality: QualityMode? = null
    /** Android Auto conectados ahora mismo (puede conectarse más de una vez). */
    private val carControllers = HashSet<MediaSession.ControllerInfo>()
    private var saver = false
    // La que suena, para [WholeSongLoadControl] (que pregunta desde el hilo de reproducción).
    @Volatile private var playingIndex = 0
    private var stallJob: Job? = null
    private var prefetchJob: Job? = null
    private var stemWarmUpJob: Job? = null
    private val trackAnalysisJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private var wholeCurrentJob: Job? = null
    private var wholeCurrentId: String? = null
    private var wholeNextJob: Job? = null
    private var wholeNextId: String? = null
    /** La siguiente cuyo tramo ya lee el puente: no se vuelve a bajar entera hasta que el puente la suelte. */
    private val wholeNextParking = WholeNextParking()
    @Volatile private var wholeCurrentWriter: CacheWriter? = null
    @Volatile private var wholeNextWriter: CacheWriter? = null
    /** Separación adelantada de los stems de la mezcla siguiente ([lookaheadStems]). */
    private var lookaheadJob: Job? = null
    private var lookaheadPair: Pair<String, String>? = null
    private var lookaheadRetryAtMs = 0L
    @Volatile private var lookaheadWriter: CacheWriter? = null
    /** Claves de las ventanas que separa la adelantada (las de su plan). */
    private var lookaheadKeys: Pair<String, String?>? = null
    /** La 2.ª de la cola cuyos stems con la siguiente ya se separan: el selector no la cambia. */
    @Volatile private var lookaheadPinnedId: String? = null
    @Volatile private var writer: CacheWriter? = null
    /** DJ Club: candidatas del selector ([Dj.selectionShortlist]) de la última revisión, para analizarlas por adelantado. */
    @Volatile private var djShortlist: List<String> = emptyList()
    private var shortlistJob: Job? = null
    @Volatile private var shortlistWriter: CacheWriter? = null
    /** Lo bajado o intentado para el selector mientras suena [shortlistFor] (presupuesto y sin reintentos). */
    private var shortlistFor: String? = null
    private val shortlistTried = HashSet<String>()
    private var shortlistScouts = 0
    private var listOrderJob: Job? = null
    private var prefetched = emptyList<String>()
    private val loudness = ConcurrentHashMap<String, Double>()
    private val tracking = ConcurrentHashMap<String, String>()
    private var historyJob: Job? = null
    private var historyCounted = false
    private val retries = HashMap<String, Int>()
    private var retryJob: Job? = null

    private var radio: RadioQueue<MediaItem>? = null
    private var radioJob: Job? = null
    private var queueMaintenanceJob: Job? = null
    private var manualQueueState = intArrayOf()
    // Lo que suena es una lista (un álbum, una tuya…) y no la radio de una canción ni el DJ.
    private var list = false
    /** La lista la puso la app, que ya la entrega barajada. Las de Android Auto usan el aleatorio de Media3. */
    private var appList = false
    private var preserveTransferredQueue = false
    // Lo que sigue a una lista acabada (ver [Autoplay]): lo que añade va marcado (ver [markAuto]).
    private var auto: Autoplay? = null
    // Lo último que sonó (también en sesiones anteriores, desde el historial): la radio no lo vuelve a poner.
    // Por id y por título + artista, porque la misma canción suele estar como canción y como vídeo.
    private val recent = ArrayDeque<String>()

    private val app by lazy { application as OtoApp }
    private val library by lazy {
        Library(prefs, this, djGenres = ::djGenreNames, downloadedSongs = ::carDownloadedSongs)
    }

    /** Canciones descargadas disponibles sin conexión para la pestaña «Descargas» de Android Auto. */
    private suspend fun carDownloadedSongs(): List<io.github.iaguito22.oto.Heard> = withContext(Dispatchers.Default) {
        val states = app.downloads.states.value
        val lists = prefs.downloadLists.first()
        val songs = prefs.downloadSongs.first()
        val all = prefs.playlists.first()
        val likedList = prefs.liked.first()
        val wanted = LinkedHashMap<String, io.github.iaguito22.oto.Heard>()
        songs.forEach { wanted[it.id] = it }
        lists.forEach { id ->
            (if (id == io.github.iaguito22.oto.LIKED_ID) likedList else all.firstOrNull { it.id == id }?.songs.orEmpty())
                .forEach { wanted.putIfAbsent(it.id, it) }
        }
        val completed = wanted.values.filter { states[it.id] == androidx.media3.exoplayer.offline.Download.STATE_COMPLETED }
        completed.ifEmpty { wanted.values.toList() }
    }

    /** Tus géneros (de lo ya guardado, sin red) para el DJ de Android Auto. */
    private suspend fun djGenreNames(): List<String> = withContext(Dispatchers.Default) {
        val p = djProfile ?: Profile(prefs.playlists.first(), prefs.liked.first(), prefs.history.first(), app.plays.all(), System.currentTimeMillis())
        app.genres.ready().top(p).map { it.name }
    }
    /** Lo último que sonaba, para retomarlo desde el coche con la app cerrada (ver [PlaybackResume]). */
    private val resumeFile by lazy { PlaybackResume.file(filesDir) }
    private var resumeJob: Job? = null

    /** La última búsqueda desde Android Auto: la pide en dos pasos (cuántos hay, luego cuáles). */
    private var found: Pair<String, List<MediaItem>> = "" to emptyList()
    private val prefs by lazy { app.prefs }
    private var liked = emptySet<String>()

    private var dj: Dj? = null
    private var djJob: Job? = null
    /** Hilo único fuera de UI para todo el trabajo de selección/tempo de [Dj] (evita saltos de fotogramas al arrancar o rellenar). */
    private val djDispatcher = Dispatchers.Default.limitedParallelism(1)
    private var djTempoRetry: Job? = null
    private var djTempoPending = false
    private val djTracks = HashMap<String, Track>()
    private val adhdSegments = HashMap<String, AdhdSegment>()
    private val adhdCheckedSections = HashMap<String, List<SongSection>>()
    /** Últimas secciones y análisis que se probaron para recolocar una salida, aunque no se aceptara. */
    private val adhdExitTried = HashMap<String, Pair<List<SongSection>, AudioMetrics?>>()
    // Lo que ya ha sonado en esta sesión del DJ.
    private val djSessionPlayed = HashSet<String>()
    private var adhdIntroAppliedFor: Pair<String, Int>? = null
    private var adhdMonitorJob: Job? = null
    private var duckJob: Job? = null
    private val analysisCache by lazy { AudioAnalysisCache() }
    private val audioAnalyzer by lazy { AndroidAudioAnalyzer(cache, app.downloads, analysisCache) }
    private var analysisWatch: Job? = null
    private val sliceDecoder by lazy {
        AndroidAudioSliceDecoder(
            audioCache = cache,
            downloads = app.downloads,
            dataSourceFactory = { dataSourceFactory().createDataSource() },
            allowNetworkSlice = { !(saver && connectivity.isActiveNetworkMetered) },
        )
    }
    private val liveLock = Any()
    private var liveTrackId: String? = null
    private var liveTrackDurMs = 0L
    private var liveSampleRate = 0
    private var liveBass = FloatArray(0)
    private var liveFull = FloatArray(0)
    private var liveCount = 0
    @Volatile private var djMood = DjMood.Auto
    @Volatile private var djGenreName: String? = null
    /** Tus gustos tal como los vio el DJ al empezar: para saber tus géneros sin rehacerlos. */
    private var djProfile: Profile? = null
    @Volatile private var djMode = DjMode.Club
    @Volatile private var smartMixMode = SmartMixMode.Always
    @Volatile private var stemMixMode = DEFAULT_STEM_MIX
    private val stemSeparator by lazy {
        AndroidOnnxStemSeparator(
            modelManager = app.stemModelManager,
            nativeLibDir = applicationInfo.nativeLibraryDir,
            diskCache = io.github.iaguito22.oto.dj.stems.StemDiskCache(
                cacheDir = File(cacheDir, "stems-cache"),
                maxBytes = io.github.iaguito22.oto.dj.stems.StemDiskCache.DEFAULT_ANDROID_MAX_BYTES,
            ),
            timingFile = File(cacheDir, "stems-cache/timing.txt"),
        )
    }
    private val wholeTracks get() = app.player.mixChoice.value == true
    private val smartMix: Boolean get() = !wholeTracks && (smartMixMode.enabled(if (dj != null && player.currentMediaItem?.isDjItem == true) djMode else null) ||
        (dj == null && QueueMix.forcesMix(app.player.mixChoice.value, smartMixMode.enabled(null) || classicFadeMs > 0L)))
    // Tiempo real reproducido en la pista actual (descuenta pausas e intros saltadas en modo ADHD).
    private var playAccumMs = 0L
    private var playStartedAtMs = 0L
    private var currentTrackAlreadyLiked = false
    // Lo que dura cada una, para saber qué parte se oyó al pasar a otra.
    private val durations = HashMap<String, Long>()

    private val incomingBass = BassSwapAudioProcessor()
    // Calla en el PCM lo que el relevo calla con el volumen, para que la grabación de pantalla oiga la mezcla.
    private val captureGate = CaptureGate()
    private val outgoingBass = BassSwapAudioProcessor()
    private val outgoingEcho = EchoOutFilterSweepAudioProcessor()
    private lateinit var crossfade: Crossfade
    @Volatile private var classicFadeMs = 0L
    private val fadeMs: Long get() = if (wholeTracks) 0L else if (smartMix) DEFAULT_SMART_MIX_SECONDS * 1000L else classicFadeMs
    @Volatile private var isMixing = false
    // La próxima mezcla tal como la ve [Crossfade] (inicio, cambio, estilo, si está lista) y para qué pareja.
    private val mixPublication = MixUiPublication()
    private val recentBridgeStyles = ArrayDeque<DjBridgeStyle>(4)
    private var committedMixPair: Pair<String, String>? = null
    // El volumen es el de la normalización de cada canción ([gain]) por lo que lleva subido en un fundido ([fadeIn]).
    private var gain = 1f
    private var fadeIn = 1f
    private var transportGain = 1f
    /** Lo que baja el volumen el temporizador para dormir en su último medio minuto. */
    private var sleepGain = 1f
    private val transportFade = TransportFade(scope) {
        transportGain = it
        applyTransport()
    }

    private fun applyTransport() {
        applyVolume()
        crossfade.setTransportGain(transportGain * sleepGain)
    }

    /** El temporizador para dormir (ver [SleepTimer]): el volumen, la pausa al acabar y el «al acabar la canción». */
    private fun watchSleepTimer() {
        val timer = app.sleepTimer
        scope.launch { timer.gain.collect { sleepGain = it; applyTransport() } }
        scope.launch { timer.expired.collect { if (player.playWhenReady) requestPlayback(false) } }
        scope.launch {
            timer.mode.map { it == SleepTimer.Mode.EndOfSong }.distinctUntilChanged().collect { atEnd ->
                player.pauseAtEndOfMediaItems = atEnd
                // Sin mezcla ni recorte del DJ rápido: la que suena llega a su final (ver [Crossfade.hold]).
                if (atEnd && djMode == DjMode.Adhd) playFullOnceForCurrent()
                crossfade.notifyTrackDataReady()
            }
        }
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) timer.finish()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) timer.finish()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // Pasada a mano, la que cuenta es la nueva.
                if (player.pauseAtEndOfMediaItems && djMode == DjMode.Adhd) scope.launch { playFullOnceForCurrent() }
            }
        })
    }

    override fun onCreate() {
        super.onCreate()
        (application as OtoApp).initInnerTube()
        val sources = DefaultMediaSourceFactory(dataSourceFactory()).setLoadErrorHandlingPolicy(PatientErrorPolicy(::isConnectionLost))
        player = ExoPlayer.Builder(this, renderersFactory())
            .setMediaSourceFactory(sources)
            .setLoadControl(WholeSongLoadControl({ mode }, { playingIndex }))
            .setBandwidthMeter(bandwidth)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            // WAKE_MODE_LOCAL evita clavar el módem Wi-Fi en alto consumo al reproducir caché o descargas locales.
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        // Sin la precarga de ExoPlayer: la siguiente ya la baja entera [WholeSongLoadControl] en cuanto esta termina de
        // bajar, y la precarga añadía 30 s de la de después, que casi nunca se oyen.
        player.addListener(listener)
        crossfade = Crossfade(
            context = this,
            player = player,
            sources = sources,
            scope = scope,
            length = { fadeMs },
            gain = { gain },
            onFadeIn = { fadeIn = it; applyVolume() },
            smartMix = { smartMix },
            hold = { player.pauseAtEndOfMediaItems },
            djActive = { dj != null },
            transitionPlan = ::transitionPlanFor,
            nextStartPosition = ::nextStartPositionFor,
            incomingProcessor = incomingBass,
            outgoingProcessor = outgoingBass,
            outgoingEchoProcessor = outgoingEcho,
            djMixPlan = { a, b, dur, fade -> djMixPlanFor(a, b, dur, fade, poll = true) },
            sectionsFor = { sectionsOf(it).orEmpty() },
            sessionGate = captureGate,
            audioSessionId = { player.audioSessionId },
            onMixingChanged = { active ->
                isMixing = active
                if (active) {
                    val cur = player.currentMediaItem
                    val next = if (player.hasNextMediaItem()) player.getMediaItemAt(player.nextMediaItemIndex) else null
                    val pair = if (cur != null && next != null) cur.mediaId to next.mediaId else null
                    if (pair != null && pair != committedMixPair) {
                        val dur = player.duration.takeIf { it > 0L } ?: cur?.mediaMetadata?.durationMs ?: 0L
                        scope.launch {
                            val style = mixPublication.latest?.takeIf { it.pair == pair }?.style ?: if (cur != null && next != null && dur > 0L) {
                                val reqFade = if (fadeMs > 0L) fadeMs else effectiveAdhdFadeMs()
                                djMixPlanFor(cur, next, dur, reqFade)?.bridgeSpec?.style
                            } else null
                            if (style != null) {
                                committedMixPair = pair
                                recentBridgeStyles.addLast(style)
                                while (recentBridgeStyles.size > 4) recentBridgeStyles.removeFirst()
                            }
                        }
                    }
                }
                publishDjSessionExtras()
            },
            onMixUiChanged = { ui ->
                mixPublication.latest = ui
                publishDjSessionExtras()
            },
            sliceDecoder = sliceDecoder,
            stemSeparator = stemSeparator,
            stemsAllowed = { stemMixMode.allows(dj != null) },
            isSlot01Locked = { id -> dj?.isBridgeLocked(id) == true },
            cacheKeyFor = ::bridgeCacheKey,
            gainFor = ::gainForTrack,
            bridgeCacheDir = File(cacheDir, "dj_bridges"),
            onPrepareIncomingAnalysis = { id, key ->
                launchTrackAnalysis(id, key)
            },
            onIncomingSliceNeeded = { id ->
                if (wholeNextId == id && wholeNextJob?.isActive == true) {
                    cancelWholeCurrent()
                cancelWholeNext()
                    MixLog.i("precarga: se para la descarga entera de $id (el puente lee su tramo)")
                }
                wholeNextParking.park(id)
            },
            onIncomingSliceReleased = { id ->
                if (wholeNextParking.release(id)) {
                    MixLog.i("precarga: el puente ya no lee $id, vuelve su descarga entera si sigue siendo la siguiente")
                    prefetch()
                }
            },
            onBridgePreparationIdle = {
                if (dj?.mode == DjMode.Club) prefetchDjShortlist()
                retuneListTempo()
                lookaheadStems()
            },
            onBridgeRenderStarting = { spec, outId, inId ->
                pauseShortlistPrefetch()
                val same = lookaheadPair == outId to inId && lookaheadKeys == DjBridgeRenderer.transitionStemCacheKeys(spec, outId, inId)
                if (!same) cancelLookahead("empieza el puente de $outId→$inId")
            },
        )
        crossfade.start()
        watchSleepTimer()
        app.onTrimMemoryNative = { stemSeparator.unload() }
        scope.launch { app.player.mixChoice.collect { publishDjSessionExtras() } }
        AudioLevels.onChunk = { sr, bass, full -> recordLiveAudioChunk(sr, bass, full) }

        val sessionPlayer = object : ForwardingSimpleBasePlayer(player) {
            override fun getState(): State {
                val state = super.getState()
                val requested = transportFade.requestedPlaying ?: return state
                return state.buildUpon()
                    .setPlayWhenReady(requested, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                    .build()
            }

            override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
                requestPlayback(playWhenReady)
                return Futures.immediateVoidFuture()
            }

            override fun handleStop(): ListenableFuture<*> {
                val result = super.handleStop()
                transportFade.reset()
                closeAudioEffectSession()
                return result
            }
        }
        session = MediaLibrarySession.Builder(this, sessionPlayer, callback)
            .setBitmapLoader(ArtworkBitmapLoader(this))
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 0,
                    Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()

        scope.launch {
            val heard = withContext(Dispatchers.IO) { prefs.history.first() }
            heard.asReversed().forEach { remember(it.id, sameSong(it.title, it.artist)) }
        }

        scope.launch { prefs.quality.collect { phoneQuality = it; updateQuality() } }
        scope.launch { prefs.carQuality.collect { carQuality = it; updateQuality() } }
        scope.launch { prefs.dataSaver.collect { saver = it } }
        // La mezcla inteligente, si está activada, con su duración; si no, el fundido normal.
        scope.launch {
            prefs.crossfade.collect {
                classicFadeMs = it * 1000L
                publishDjSessionExtras()
            }
        }
        scope.launch {
            prefs.smartMixMode.collect {
                smartMixMode = it
                publishDjSessionExtras()
            }
        }
        scope.launch { prefs.stemMixMode.collect { stemMixMode = it } }
        scope.launch { prefs.djMood.collect { djMood = it; dj?.setMood(it) } }
        scope.launch { prefs.djGenre.collect { djGenreName = it } }
        scope.launch { prefs.djMode.collect { updateDjMode(it) } }

        // El corazón de la notificación sigue a Prefs: lo cambie quien lo cambie, aquí se ve.
        scope.launch {
            prefs.likedIds.collect { newLiked ->
                val current = player.currentMediaItem
                if (current != null && dj != null && current.isDjItem && !currentTrackAlreadyLiked && current.mediaId in newLiked) {
                    currentTrackAlreadyLiked = true
                    dj?.react(current.mediaId, DjReaction.Like)
                }
                liked = newLiked
                showLike()
            }
        }

        app.widgets.attach(player, ::requestPlayback, ::toggleLike)
        watchCarLibrary()
        connectivity.registerDefaultNetworkCallback(networkCallback)
    }

    /**
     * Android Auto guarda lo que ya vio de cada carpeta: se le avisa cuando cambia (un Me gusta, una lista nueva, una
     * descarga acabada…) para que no enseñe lo de antes hasta salir y volver a entrar.
     */
    private fun watchCarLibrary() {
        scope.launch { prefs.liked.drop(1).collect { carChanged(listOf(Library.MUSIC, Library.listParent(io.github.iaguito22.oto.LIKED_ID))) } }
        scope.launch {
            prefs.playlists.drop(1).collect { lists ->
                carChanged(listOf(Library.MUSIC) + lists.map { Library.listParent(it.id) } +
                    lists.mapNotNull { it.folder }.distinct().map(Library::folderParent))
            }
        }
        scope.launch { prefs.pinned.drop(1).collect { carChanged(listOf(Library.MUSIC)) } }
        scope.launch { prefs.history.drop(1).collect { carChanged(listOf(Library.RECENT)) } }
        scope.launch {
            val done = app.downloads.states
                .map { states -> states.filterValues { it == androidx.media3.exoplayer.offline.Download.STATE_COMPLETED }.keys }
                .distinctUntilChanged()
            combine(prefs.downloadLists, prefs.downloadSongs, done) { a, b, c -> Triple(a, b, c) }
                .distinctUntilChanged().drop(1)
                .collect { carChanged(listOf(Library.DOWNLOADS)) }
        }
    }

    private fun carChanged(parents: List<String>) {
        scope.launch {
            val counts = withContext(Dispatchers.Default) {
                parents.distinct().map { p -> p to runCatching { library.children(p).size }.getOrDefault(0) }
            }
            counts.forEach { (p, n) -> session.notifyChildrenChanged(p, n, null) }
        }
    }

    /** En el coche, la calidad elegida para Android Auto; si no, la del móvil. Vale desde la siguiente canción. */
    private fun updateQuality() {
        val next = CarSessionControls.effectiveQuality(phoneQuality, carQuality, carControllers.isNotEmpty())
        if (next != mode) Timber.tag("calidad").d("%s%s", next, if (carControllers.isNotEmpty()) " (Android Auto)" else "")
        mode = next
    }

    /** Guarda lo que suena para [PlaybackResume]. [now]: en el momento (al cerrar el servicio), sin esperar a otro hilo. */
    private fun saveResume(now: Boolean = false) {
        val cur = player.currentMediaItem ?: return
        val inDj = dj != null && cur.isDjItem
        val (songs, index) = if (inDj) listOf(cur.toHeard()) to 0
        else PlaybackResume.window((0 until player.mediaItemCount).map { player.getMediaItemAt(it).toHeard() }, player.currentMediaItemIndex)
        val state = ResumeState(
            songs = songs,
            index = index,
            positionMs = player.currentPosition.coerceAtLeast(0L),
            shuffle = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            radioSeed = if (inDj) null else radio?.seed,
            djMode = if (inDj) djMode else null,
            djGenre = if (inDj) djGenreName else null,
        )
        resumeJob?.cancel()
        if (now) PlaybackResume.write(resumeFile, state)
        else resumeJob = scope.launch(Dispatchers.IO) { PlaybackResume.write(resumeFile, state) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Si suena, sigue sonando con la app cerrada; si no, no queda nada vivo.
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        app.idleWork.playing(false)
        app.widgets.detach()
        runCatching { saveResume(now = true) }
        AudioLevels.onChunk = null
        finalizeLiveAudioAnalysis(null, 0L)
        connectivity.unregisterNetworkCallback(networkCallback)
        duckJob?.cancel()
        scope.cancel()
        writer?.cancel()
        wholeCurrentWriter?.cancel()
        wholeNextWriter?.cancel()
        lookaheadWriter?.cancel()
        crossfade.release()
        stemSeparator.close()
        session.release()
        closeAudioEffectSession()
        player.release()
        super.onDestroy()
    }

    private var openEffectSessionId = C.AUDIO_SESSION_ID_UNSET

    private fun openAudioEffectSession(sessionId: Int) {
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId == 0 || sessionId == openEffectSessionId) return
        if (openEffectSessionId != C.AUDIO_SESSION_ID_UNSET) closeAudioEffectSession()
        openEffectSessionId = sessionId
        runCatching {
            sendBroadcast(
                Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                    putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
                },
            )
        }
    }

    private fun closeAudioEffectSession() {
        val sid = openEffectSessionId
        if (sid == C.AUDIO_SESSION_ID_UNSET) return
        openEffectSessionId = C.AUDIO_SESSION_ID_UNSET
        runCatching {
            sendBroadcast(
                Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
                    putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sid)
                    putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                },
            )
        }
    }

    // --- Streams ---

    /** El sink de siempre, con [AudioLevels] delante para que la gota sepa cuándo pega el bombo. */
    private fun renderersFactory() = object : DefaultRenderersFactory(this) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
            val base = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf(incomingBass))
                .build()
            // La puerta va DENTRO de la toma de AudioLevels: el relevo sigue midiendo lo que suena callado.
            return AudioLevels.Sink(CaptureGateSink(base, captureGate))
        }

        // El renderer de audio de siempre, que además dice a la puerta de qué canción es cada tramo que empieza a leer
        // (su nivel de normalización va en el PCM desde que sale su primer audio).
        override fun buildAudioRenderers(
            context: Context,
            extensionRendererMode: Int,
            mediaCodecSelector: MediaCodecSelector,
            enableDecoderFallback: Boolean,
            audioSink: AudioSink,
            eventHandler: Handler,
            eventListener: AudioRendererEventListener,
            out: ArrayList<Renderer>,
        ) {
            val from = out.size
            super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out)
            val at = (from until out.size).firstOrNull { out[it] is MediaCodecAudioRenderer } ?: return
            out[at] = object : MediaCodecAudioRenderer(
                context, codecAdapterFactory, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, audioSink,
            ) {
                override fun onStreamChanged(formats: Array<out Format>, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
                    captureGate.onStreamRead(offsetUs, mediaPeriodId.periodUid)
                    super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId)
                }
            }
        }
    }

    /** Nivel de cada canción de la cola para la puerta PCM (lo que antes iba en `player.volume`). */
    private fun publishLevels() {
        val tl = player.currentTimeline
        if (tl.isEmpty) return
        val window = Timeline.Window()
        val period = Timeline.Period()
        val ids = HashMap<Any, String>()
        val levels = HashMap<String, Float>()
        val cur = player.currentMediaItemIndex.coerceAtLeast(0)
        // Las de alrededor de la que suena (una lista de miles no hace falta entera).
        for (w in (cur - 2).coerceAtLeast(0)..(cur + 40).coerceAtMost(tl.windowCount - 1)) {
            tl.getWindow(w, window)
            val id = window.mediaItem.mediaId
            levels[id] = gainForTrack(id)
            for (p in window.firstPeriodIndex..window.lastPeriodIndex) {
                ids[tl.getPeriod(p, period, true).uid ?: continue] = id
            }
        }
        captureGate.periodIds = ids
        captureGate.levels = levels
    }

    private fun dataSourceFactory(): DataSource.Factory {
        val network = OkHttpDataSource.Factory(AUDIO_HTTP)
        val cached = CacheDataSource.Factory()
            .setCache(cache)
            // A trozos: de una vez, YouTube la frena a ~33 KB/s (ver [ChunkedDataSource]).
            .setUpstreamDataSourceFactory { ChunkedDataSource(network.createDataSource()) }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // Lo descargado, antes que nada: suena sin red y sin pedir la URL.
        return OfflineFirstDataSource.Factory(app.downloads, ResolvingDataSource.Factory(cached, ::resolve))
    }

    /**
     * Se llama en el hilo de carga cada vez que ExoPlayer abre un trozo del audio. La primera vez que se abre una
     * canción se decide su calidad ([Tier]); a partir de ahí, cada trozo (también al volver a pedir la URL porque
     * caducó o porque cambió la red) es de ese mismo formato.
     */
    private fun resolve(spec: DataSpec): DataSpec {
        val key = spec.key ?: return spec
        val id = Tier.idOf(key)
        val tier = Tier.forcedBy(key)?.also { tiers[id] = it }
            ?: tiers.getOrPut(id) { chooseTier(conditions(), isWhole(Tier.High.key(id))).also { Timber.d("calidad %s: %s", id, it) } }
        val cacheKey = tier.key(id)
        val keyed = if (cacheKey == key) spec else spec.buildUpon().setKey(cacheKey).build()

        // Entera en la caché: no hace falta ni pedir la URL. Si solo hay un trozo, sí (el resto viene de la red).
        val metadata = cache.getContentMetadata(cacheKey)
        val length = ContentMetadata.getContentLength(metadata)
        Quality.decode(metadata.get(QUALITY_KEY, null as String?))?.let { StreamInfo.put(id, it) }
        metadata.get(LOUDNESS_KEY, null as String?)?.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { db ->
            if (loudness.putIfAbsent(id, db) == null) scope.launch { applyLoudness() }
        }
        if (length > 0 && cache.isCached(cacheKey, spec.position, length - spec.position)) return keyed

        urls[cacheKey]?.let { return keyed.withResolvedStream(it) }

        val generation = urls.generation(cacheKey)
        val started = System.nanoTime()
        val stream = runBlocking(Dispatchers.IO) { InnerTubeXPlayer.resolve(id, tier) }
            .getOrElse { throw ResolveException(id, it) }
        Timber.d("stream %s en %d ms (%s, itag %d)", cacheKey, (System.nanoTime() - started) / 1_000_000, stream.client, stream.itag)

        // Lo guardado es de otro formato (otro cliente dio otro itag): esos bytes ya no casan con los nuevos. Fuera, y
        // un error para que ExoPlayer vuelva a abrirla desde la cabecera, en el mismo punto.
        val storedItag = metadata.get(ITAG_KEY, 0L)
        if (storedItag != 0L && storedItag != stream.itag.toLong() && cache.getCachedBytes(cacheKey, 0, C.LENGTH_UNSET.toLong()) > 0) {
            Timber.w("%s: itag %d en vez de %d, se vuelve a bajar", cacheKey, stream.itag, storedItag)
            runCatching { cache.removeResource(cacheKey) }
            throw ResolveException(id, IllegalStateException("cambió el formato"))
        }

        StreamInfo.put(id, stream.quality)
        stream.tracking?.let { tracking[id] = it }
        runCatching {
            val mutations = ContentMetadataMutations().set(QUALITY_KEY, stream.quality.encode()).set(ITAG_KEY, stream.itag.toLong())
            stream.loudnessDb?.takeIf { it.isFinite() }?.let { mutations.set(LOUDNESS_KEY, it.toString()) }
            cache.applyContentMetadataMutations(cacheKey, mutations)
        }
        stream.loudnessDb?.let {
            loudness[id] = it
            scope.launch { applyLoudness() }
        }
        val resolved = CachedStreamUrl(
            url = stream.url,
            requestHeaders = stream.headers,
            clientName = stream.client,
            requireBoundedRange = stream.requireBoundedRange,
            rangeChunkSizeBytes = stream.rangeChunkSizeBytes,
            useRangeChunks = stream.useRangeChunks,
        )
        urls.put(
            mediaId = cacheKey,
            url = resolved.url,
            requestHeaders = resolved.requestHeaders,
            clientName = resolved.clientName,
            expiresInSeconds = stream.expiresInSeconds,
            requireBoundedRange = resolved.requireBoundedRange,
            rangeChunkSizeBytes = resolved.rangeChunkSizeBytes,
            useRangeChunks = resolved.useRangeChunks,
            expectedGeneration = generation,
        )
        return keyed.withResolvedStream(resolved)
    }

    /**
     * El principio de las [AHEAD] siguientes (y su URL), ya en la caché: así pasar una o dos seguidas no se queda
     * cargando. ExoPlayer solo baja la siguiente, y no hasta acabar con la que suena. Con ahorro de datos y datos
     * móviles, solo la siguiente.
     */
    private fun prefetch() {
        if (!player.isPlaying) return
        val at = player.currentMediaItemIndex
        val ahead = if (saver && connectivity.isActiveNetworkMetered) 1 else AHEAD
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return
        val repeatMode = player.repeatMode.takeUnless { it == Player.REPEAT_MODE_ONE } ?: Player.REPEAT_MODE_OFF
        val ids = buildList {
            var index = player.nextMediaItemIndex
            repeat(ahead) {
                if (index !in 0 until player.mediaItemCount || index == at) return@buildList
                add(player.getMediaItemAt(index).mediaId)
                index = timeline.getNextWindowIndex(index, repeatMode, player.shuffleModeEnabled)
            }
        }
        val currentId = player.currentMediaItem?.mediaId
        val wantWhole = (dj != null || smartMix) && !(saver && connectivity.isActiveNetworkMetered)
        // La actual entera si entró sin terminar de bajar (p. ej. tras un puente que aparcó su descarga o al abrir una
        // lista): sin esto, ExoPlayer solo baja su buffer y `análisis entero A` no llega nunca, dejando la cola en
        // «Escuchando el pulso...» hasta caer en «Enlace al final». No gasta datos extra: la canción ya se va a oír.
        if (wantWhole && currentId != null && analysisCache.get(currentId)?.isCurrentWhole != true) {
            prefetchWholeCurrent(currentId)
        } else {
            cancelWholeCurrent()
        }
        val nextId = ids.firstOrNull()
        val wholeNext = nextId != null && wantWhole
        // La siguiente entera va aparte: que el DJ cambie la 2.ª o la 3.ª de la cola no corta su descarga (la necesita
        // el puente). Solo se rehace si cambia la siguiente.
        if (wholeNext) {
            if (wholeNextParking.shouldFetchWhole(nextId)) prefetchWholeNext(nextId)
        } else cancelWholeNext()
        // Las cabeceras de la 2.ª y la 3.ª esperan a la actual y la siguiente enteras (las que necesita el puente).
        val wholeFirst = listOfNotNull(wholeCurrentJob, if (wholeNext) wholeNextJob else null)
        if (ids == prefetched && prefetchJob?.isActive == true) return
        prefetched = ids
        prefetchJob?.cancel()
        writer?.cancel()
        if (ids.isEmpty()) return
        prefetchJob = scope.launch(Dispatchers.IO) {
            // Primero, que arranque la que suena.
            delay(PREFETCH_DELAY_MS)
            wholeFirst.forEach { it.join() }
            for (id in ids) {
                if (!isActive) return@launch
                // La siguiente entera la baja y analiza [prefetchWholeNext].
                if (wholeNext && id == nextId) continue
                if (!app.downloads.has(id)) {
                    val spec = runCatching {
                        resolve(DataSpec.Builder().setUri(id).setKey(id).setLength(HEAD_BYTES).build())
                    }.onFailure { Timber.w(it, "precarga %s", id) }.getOrNull()
                    // `resolve` bloquea: si nos cancelaron mientras, no se empieza a bajar.
                    if (!isActive) return@launch
                    // Sin URL nueva: ya estaba entera en la caché.
                    if (spec != null && spec.uri.toString() != id) {
                        val w = CacheWriter(headSource.createDataSource(), spec, null, null)
                        writer = w
                        if (!isActive) {
                            w.cancel()
                            return@launch
                        }
                        runCatching { w.cache() }.onFailure { Timber.w(it, "precarga %s", id) }
                        if (writer === w) writer = null
                    }
                }
                if (isActive && analysisCache.get(id)?.isCurrentWhole != true) {
                    while (isActive && crossfade.isPreparingBridge) delay(500L)
                    if (isActive) runCatching { audioAnalyzer.analyzeIfCached(id, keyOf(id)) }
                }
                // Con el tempo de esta ya medido, el DJ puede cambiarla si no se podrá cuadrar con la de antes, y la radio
                // reordenar lo que viene (como en el PC).
                if (isActive && dj != null) withContext(Dispatchers.Main) { retuneDjTempo() }
                else if (isActive && radio != null) withContext(Dispatchers.Main) { retuneRadioTempo() }
            }
            // Con las próximas ya en la caché: la lista ajusta su orden y mide alguna más.
            if (isActive) withContext(Dispatchers.Main) { retuneListTempo() }
            // Sin `writer = null` aquí: cada escritor se borra solo si sigue siendo el suyo (un trabajo cancelado que
            // sale tarde no puede quitar la referencia del nuevo).
        }
    }

    /**
     * Con DJ / mezcla inteligente, la inmediatamente siguiente entera antes del puente, para que llegue ya analizada
     * entera (BPM fiable, rejilla completa y barras reales antes de renderizar el WAV). Sigue aunque cambie el resto de
     * la cola.
     */
    private fun prefetchWholeNext(nextId: String) {
        if (nextId == wholeNextId && wholeNextJob?.isActive == true) return
        cancelWholeNext()
        wholeNextId = nextId
        wholeNextJob = scope.launch(Dispatchers.IO) {
            delay(WHOLE_TRACK_DEBOUNCE_MS)
            var downloaded = false
            if (!app.downloads.has(nextId) && analysisCache.get(nextId)?.isCurrentWhole != true) {
                val fullSpec = runCatching {
                    resolve(DataSpec.Builder().setUri(nextId).setKey(nextId).setLength(C.LENGTH_UNSET.toLong()).build())
                }.onFailure { Timber.w(it, "precarga completa %s", nextId) }.getOrNull()
                // `resolve` bloquea: si nos cancelaron mientras, no se empieza a bajar.
                if (!isActive) return@launch
                if (fullSpec != null && fullSpec.uri.toString() != nextId) {
                    val w = CacheWriter(headSource.createDataSource(), fullSpec, null, null)
                    wholeNextWriter = w
                    // Cancelados entre la comprobación y aquí: `cancelWholeNext` ya pasó por el escritor anterior.
                    if (!isActive) {
                        w.cancel()
                        return@launch
                    }
                    runCatching { w.cache(); downloaded = true }.onFailure { Timber.w(it, "precarga completa %s", nextId) }
                    // Solo el suyo: no borra el escritor de un trabajo nuevo.
                    if (wholeNextWriter === w) wholeNextWriter = null
                }
            }
            if (isActive && analysisCache.get(nextId)?.isCurrentWhole != true) {
                val updated = runCatching { audioAnalyzer.analyzeIfCached(nextId, keyOf(nextId)) }.getOrNull()
                if (updated?.coversWholeSong == true) {
                    withContext(Dispatchers.Main) {
                        publishDjSessionExtras()
                        crossfade.notifyTrackDataReady()
                        maybeWarmUpStems()
                    }
                } else if (downloaded) {
                    withContext(Dispatchers.Main) { crossfade.notifyTrackDataReady() }
                }
            } else if (isActive && downloaded) {
                withContext(Dispatchers.Main) { crossfade.notifyTrackDataReady() }
            }
            // Su tempo (entero) cuenta para juzgar la de después.
            if (isActive && dj != null) withContext(Dispatchers.Main) { retuneDjTempo() }
            if (isActive) withContext(Dispatchers.Main) { lookaheadStems() }
        }
    }

    /**
     * Completa en caché la pista que está sonando si entró sin terminar de bajar (p. ej. lista recién empezada o
     * puente anterior que paró su descarga) y la analiza entera enseguida para no bloquear la mezcla.
     */
    private fun prefetchWholeCurrent(currentId: String) {
        if (currentId == wholeCurrentId && wholeCurrentJob?.isActive == true) return
        cancelWholeCurrent()
        wholeCurrentId = currentId
        wholeCurrentJob = scope.launch(Dispatchers.IO) {
            delay(WHOLE_TRACK_DEBOUNCE_MS)
            var downloaded = false
            if (!app.downloads.has(currentId) && !isWhole(keyOf(currentId)) &&
                analysisCache.get(currentId)?.isCurrentWhole != true
            ) {
                val fullSpec = runCatching {
                    resolve(DataSpec.Builder().setUri(currentId).setKey(currentId).setLength(C.LENGTH_UNSET.toLong()).build())
                }.onFailure { Timber.w(it, "precarga completa actual %s", currentId) }.getOrNull()
                if (!isActive) return@launch
                if (fullSpec != null && fullSpec.uri.toString() != currentId) {
                    val w = CacheWriter(headSource.createDataSource(), fullSpec, null, null)
                    wholeCurrentWriter = w
                    if (!isActive) {
                        w.cancel()
                        return@launch
                    }
                    runCatching { w.cache(); downloaded = true }.onFailure { Timber.w(it, "precarga completa actual %s", currentId) }
                    if (wholeCurrentWriter === w) wholeCurrentWriter = null
                }
            }
            if (isActive && analysisCache.get(currentId)?.isCurrentWhole != true) {
                val updated = runCatching { audioAnalyzer.analyzeIfCached(currentId, keyOf(currentId)) }.getOrNull()
                if (updated?.coversWholeSong == true) {
                    withContext(Dispatchers.Main) {
                        if (liveTrackId == currentId) AudioLevels.wantLiveChunks = false
                        if (player.currentMediaItem?.mediaId == currentId) applyLoudness()
                        publishDjSessionExtras()
                        crossfade.notifyTrackDataReady()
                        maybeWarmUpStems()
                    }
                } else if (downloaded) {
                    withContext(Dispatchers.Main) { crossfade.notifyTrackDataReady() }
                }
            } else if (isActive && downloaded) {
                withContext(Dispatchers.Main) { crossfade.notifyTrackDataReady() }
            }
        }
    }

    /**
     * Lanza el análisis local de [id] guardando su Job para poder cancelarlo al instante si el usuario salta de pista
     * (evita que canciones saltadas ocupen `NeuralBeats.lock` y el pool de análisis).
     */
    private fun launchTrackAnalysis(
        id: String,
        key: String,
        onDone: ((io.github.iaguito22.oto.dj.AudioMetrics?) -> Unit)? = null,
    ) {
        val running = trackAnalysisJobs[id]
        if (running?.isActive == true) {
            // No repetir el análisis, pero sí lo que pedía esta llamada (volumen, aviso al fundido) cuando acabe el
            // que ya corre. Si se cancela (saltó de canción), tampoco hace falta.
            if (onDone != null) scope.launch {
                running.join()
                if (!running.isCancelled) analysisCache.get(id)?.let(onDone)
            }
            return
        }
        val job = scope.launch(Dispatchers.Default) {
            val analyzed = runCatching { audioAnalyzer.analyzeIfCached(id, key) }.getOrNull()
            if (isActive && analyzed != null && onDone != null) {
                withContext(Dispatchers.Main) { onDone(analyzed) }
            }
        }
        trackAnalysisJobs[id] = job
        job.invokeOnCompletion { trackAnalysisJobs.remove(id, job) }
    }

    private fun cancelIrrelevantTrackAnalyses(keepIds: Set<String>) {
        for ((id, job) in trackAnalysisJobs) {
            if (id !in keepIds) {
                job.cancel()
                trackAnalysisJobs.remove(id, job)
            }
        }
    }

    /**
     * Abre en segundo plano la sesión ONNX de stems cuando A o B ya tienen su análisis entero, para que la separación
     * del puente no espere al arranque en frío. Solo si la mezcla planeada de la que suena a la siguiente usa stems y
     * no están ya en caché: si no, cargar el modelo sería gastar CPU y RAM para nada.
     */
    private suspend fun maybeWarmUpStems() {
        if (!smartMix || !stemSeparator.isAvailable || !stemMixMode.allows(dj != null)) return
        if (stemWarmUpJob?.isActive == true) return
        val cur = player.currentMediaItem ?: return
        val nextIdx = player.nextMediaItemIndex
        if (nextIdx !in 0 until player.mediaItemCount || nextIdx == player.currentMediaItemIndex) return
        val next = player.getMediaItemAt(nextIdx)
        val dur = player.duration.takeIf { it > 0L } ?: return
        // El mismo fundido que pide el fundido, para reutilizar su plan en caché.
        val fade = (transitionPlanFor(cur, dur)?.fadeDurationMs ?: fadeMs).let { if (dj != null && it <= 0L) 3_000L else it }
        if (fade <= 0L) return
        val spec = djMixPlanFor(cur, next, dur, fade)?.bridgeSpec ?: return
        if (!DjBridgeRenderer.wantsStems(spec)) return
        val (keyA, keyB) = DjBridgeRenderer.transitionStemCacheKeys(spec, cur.mediaId, next.mediaId)
        if (stemSeparator.hasCached(keyA, 48_000) && (keyB == null || stemSeparator.hasCached(keyB, 48_000))) return
        stemWarmUpJob = scope.launch(Dispatchers.IO) {
            if (!isActive) return@launch
            stemSeparator.warmUp()
        }
    }

    private fun cancelWholeCurrent() {
        wholeCurrentJob?.cancel()
        wholeCurrentWriter?.cancel()
        wholeCurrentJob = null
        wholeCurrentId = null
    }

    /**
     * Stems de la mezcla siguiente por adelantado (16/12, ronda app 1). En el móvil cada trozo tarda 8–10 s y una
     * canción que entra a mitad (B entra en su segundo 40) puede sonar menos de un minuto antes de su propia mezcla:
     * Sweet Dreams → Firework necesitaba 121 s y tenía 34. Pero esa mezcla ya se conoce mientras suena la anterior, así
     * que, en cuanto el puente de la que suena está hecho, se separan los stems de la siguiente → la de después con el
     * plan que tendrá (los mismos tramos que leerá su puente y los estilos recientes con el de ahora) y quedan en la caché
     * en disco. La de después queda fija para el selector ([lookaheadPinnedId]). Con datos móviles solo si ya está
     * bajada; nunca con el DJ rápido. Cualquier puente de la que suena tiene prioridad y la cancela ([cancelLookahead]).
     */
    private fun lookaheadStems() {
        val d = dj ?: return
        if (!smartMix || djMode == DjMode.Adhd || !stemSeparator.isAvailable || !stemMixMode.allows(true)) return
        val decoder = sliceDecoder
        val cur = player.currentMediaItem ?: return
        if (wholeNextJob?.isActive == true) return
        if (!crossfade.bridgeSettledFor(cur.mediaId)) return
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return
        val repeatMode = player.repeatMode.takeUnless { it == Player.REPEAT_MODE_ONE } ?: Player.REPEAT_MODE_OFF
        val aIdx = player.nextMediaItemIndex
        if (aIdx !in 0 until player.mediaItemCount) return
        val bIdx = timeline.getNextWindowIndex(aIdx, repeatMode, player.shuffleModeEnabled)
        if (bIdx !in 0 until player.mediaItemCount || bIdx == player.currentMediaItemIndex || bIdx == aIdx) return
        val a = player.getMediaItemAt(aIdx)
        val b = player.getMediaItemAt(bIdx)
        if (!a.isDjItem || !b.isDjItem) return
        val pair = a.mediaId to b.mediaId
        if (lookaheadJob?.isActive == true) {
            if (lookaheadPair == pair || lookaheadPinnedId == lookaheadPair?.second) return
            cancelLookahead("cambió la siguiente pareja a ${a.mediaId}→${b.mediaId}")
        }
        if (pair == lookaheadPair && System.currentTimeMillis() < lookaheadRetryAtMs) return
        lookaheadPair = pair
        lookaheadRetryAtMs = Long.MAX_VALUE
        val metered = connectivity.isActiveNetworkMetered
        val curStyle = mixPublication.latest?.takeIf { it.pair == cur.mediaId to a.mediaId }?.style
        val recent = (recentBridgeStyles.toList() + listOfNotNull(curStyle)).takeLast(4)
        val fade = fadeMs.takeIf { it > 0L } ?: 3_000L
        fun retryLater(why: String) {
            MixLog.i("stems adelantados ${a.mediaId}→${b.mediaId}: $why")
            lookaheadRetryAtMs = System.currentTimeMillis() + LOOKAHEAD_RETRY_MS
        }
        lookaheadJob = scope.launch {
            // 1. La de después, entera y analizada: es lo que tendrá su plan de verdad.
            if (analysisCache.get(b.mediaId)?.isCurrentWhole != true) {
                if (!app.downloads.has(b.mediaId) && !metered) {
                    withContext(Dispatchers.IO) {
                        val spec = runCatching {
                            resolve(DataSpec.Builder().setUri(b.mediaId).setKey(b.mediaId).setLength(C.LENGTH_UNSET.toLong()).build())
                        }.getOrNull()
                        if (isActive && spec != null && spec.uri.toString() != b.mediaId) {
                            val w = CacheWriter(headSource.createDataSource(), spec, null, null)
                            lookaheadWriter = w
                            if (isActive) runCatching { w.cache() }
                            if (lookaheadWriter === w) lookaheadWriter = null
                        }
                    }
                }
                if (isActive && (!metered || app.downloads.has(b.mediaId) || isWhole(keyOf(b.mediaId)))) {
                    val analyzed = withContext(Dispatchers.Default) {
                        runCatching { audioAnalyzer.analyzeIfCached(b.mediaId, keyOf(b.mediaId)) }.getOrNull()
                    }
                    if (isActive && analyzed?.coversWholeSong == true) {
                        withContext(Dispatchers.Main) { publishDjSessionExtras() }
                    }
                }
            }
            if (!isActive) return@launch
            val outAudio = analysisCache.get(a.mediaId)
            val inAudio = analysisCache.get(b.mediaId)
            if (outAudio?.isCurrentWhole != true || inAudio?.isCurrentWhole != true) {
                retryLater("falta el análisis entero (${if (outAudio?.isCurrentWhole != true) "siguiente" else "la de después"})")
                return@launch
            }
            // 2. El plan que tendrá, con stems (ahora hay tiempo).
            val durA = timelineDurationOf(a.mediaId) ?: outAudio.durationMs.takeIf { it > 0L } ?: a.mediaMetadata.durationMs ?: 0L
            val plan = djMixPlanFor(a, b, durA, fade, recentOverride = recent, ignoreDeadline = true)
            val spec = plan?.bridgeSpec
            if (spec == null || !DjBridgeRenderer.wantsStems(spec)) {
                MixLog.i("stems adelantados ${a.mediaId}→${b.mediaId}: el plan (${spec?.style?.id ?: plan?.style}) no los pide")
                return@launch
            }
            val (keyA, keyB) = DjBridgeRenderer.transitionStemCacheKeys(spec, a.mediaId, b.mediaId)
            lookaheadKeys = keyA to keyB
            if (stemSeparator.hasCached(keyA, 48_000) && (keyB == null || stemSeparator.hasCached(keyB, 48_000))) {
                lookaheadPinnedId = b.mediaId
                return@launch
            }
            // 3. Fija la de después y separa los mismos tramos que leerá su puente.
            lookaheadPinnedId = b.mediaId
            val (aRange, bRange) = Crossfade.bridgeSliceRanges(spec, durA, b.mediaMetadata.durationMs?.takeIf { it > 0L })
            val t0 = System.nanoTime()
            val (sliceA, sliceB) = withContext(Dispatchers.IO) {
                decoder.decodeWindow(a.mediaId, bridgeCacheKey(a), aRange.first, aRange.last) to
                    decoder.decodeWindow(b.mediaId, bridgeCacheKey(b), bRange.first, bRange.last)
            }
            if (!isActive) return@launch
            if (sliceA == null || sliceB == null) {
                retryLater("tramos sin bajar (A=${sliceA != null}, B=${sliceB != null})")
                return@launch
            }
            val (sA, sB) = withContext(Dispatchers.Default) { DjBridgeRenderer.separateTransitionStems(
                spec = spec,
                sliceA = sliceA.stereoPcm,
                sliceAOriginMs = sliceA.originMs,
                sliceB = sliceB.stereoPcm,
                sliceBOriginMs = sliceB.originMs,
                sampleRate = 48_000,
                separator = stemSeparator,
                cacheKeyBase = "${a.mediaId}_${b.mediaId}_${spec.style.id}",
                timeoutMs = LOOKAHEAD_STEMS_TIMEOUT_MS,
                trackIdA = a.mediaId,
                trackIdB = b.mediaId,
            ) }
            val ms = (System.nanoTime() - t0) / 1_000_000L
            MixLog.i(
                "stems adelantados ${a.mediaId}→${b.mediaId} (${spec.style.id}, A sale a ${spec.cueOutStartMs} ms, durA $durA): " +
                    (if (sA != null && (keyB == null || sB != null)) "listos" else "a medias") +
                    " en $ms ms, ${stemSeparator.msPerChunk ?: "?"} ms/trozo" +
                    (stemSeparator.lastTimingBreakdown?.let { " · última ventana: $it" } ?: ""),
            )
        }
    }

    private fun cancelLookahead(why: String) {
        if (lookaheadJob?.isActive != true) return
        MixLog.i("stems adelantados: se paran ($why)")
        lookaheadJob?.cancel()
        lookaheadWriter?.cancel()
        lookaheadJob = null
        // Se retoma cuando el puente de la que suena acabe ([lookaheadStems] desde onBridgePreparationIdle).
        lookaheadRetryAtMs = 0L
    }

    private fun bridgeCacheKey(item: MediaItem): String = item.localConfiguration?.customCacheKey ?: keyOf(item.mediaId)

    private fun cancelWholeNext() {
        wholeNextJob?.cancel()
        wholeNextWriter?.cancel()
        wholeNextJob = null
        wholeNextId = null
    }

    // Lo mismo que suena, sin resolver (eso ya lo hace [prefetch]) ni lo descargado: solo para escribir en la caché.
    private val headSource by lazy {
        CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory { ChunkedDataSource(OkHttpDataSource.Factory(AUDIO_HTTP).createDataSource()) }
    }

    private fun isWhole(cacheKey: String): Boolean {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(cacheKey))
        return length > 0 && cache.isCached(cacheKey, 0, length)
    }

    /** Lo que cuenta para elegir calidad, leído desde los campos en memoria (evita `runBlocking` en el hilo de carga). */
    private fun conditions() = Conditions(
        mode = mode,
        dataSaver = saver,
        metered = connectivity.isActiveNetworkMetered,
        bandwidthBps = bandwidth.bitrateEstimate,
    )

    /** La clave con la que está (o estará) en la caché lo que suena ahora de esta canción. */
    private fun keyOf(id: String) = (tiers[id] ?: Tier.High).key(id)

    /**
     * En Auto, si una canción en alta lleva [STALL_MS] sin empezar a sonar con la URL ya pedida y con red (son los bytes
     * lo que no llega), se pasa a baja antes de que empiece: nunca a mitad.
     */
    private fun watchStart() {
        val id = player.currentMediaItem?.mediaId ?: return
        if (stallJob?.isActive == true) return
        stallJob = scope.launch {
            delay(STALL_MS)
            val item = player.currentMediaItem ?: return@launch
            if (item.mediaId != id || mode != QualityMode.Auto || tiers[id] != Tier.High) return@launch
            if (player.playbackState != Player.STATE_BUFFERING || player.currentPosition > STARTED_MS) return@launch
            if (urls[Tier.High.key(id)] == null) return@launch
            // Sin conexión, bajar la calidad no la trae antes: espera y vuelve en alta cuando haya red.
            val net = connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities)
            if (net?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true) return@launch
            Timber.d("calidad %s: no arranca en alta, pasa a baja", id)
            MixLog.i("calidad: $id no arranca en alta, se cambia a baja")
            tiers[id] = Tier.Low
            // Otra clave de caché = otra fuente: ExoPlayer la vuelve a preparar (la alta a medias se queda en la caché).
            player.replaceMediaItem(player.currentMediaItemIndex, item.buildUpon().setCustomCacheKey(Tier.Low.key(id)).build())
        }
    }

    /** YouTube normaliza bajando las canciones que suenan por encima de su referencia, nunca subiendo. */
    private fun gainForTrack(id: String?): Float {
        if (id == null) return 1f
        val db = loudness[id]
            ?: app.downloads.loudness(id)
            ?: cache.getContentMetadata(keyOf(id)).get(LOUDNESS_KEY, null as String?)?.toDoubleOrNull()?.takeIf { it.isFinite() }
        return when {
            db != null -> if (db <= 0) 1f else 10f.pow(-db.toFloat() / 20f).coerceIn(MIN_GAIN, 1f)
            else -> {
                val metrics = analysisCache.get(id)
                val refDb = metrics?.integratedLufs?.takeIf { it.isFinite() } ?: metrics?.rmsDb?.takeIf { it.isFinite() }
                if (refDb != null && refDb > TARGET_RMS_DB) {
                    10f.pow(-((refDb - TARGET_RMS_DB).toFloat()) / 20f).coerceIn(MIN_GAIN, 1f)
                } else {
                    1f
                }
            }
        }
    }

    private fun applyLoudness() {
        gain = gainForTrack(player.currentMediaItem?.mediaId)
        publishLevels()
        applyVolume()
    }

    private fun recordLiveAudioChunk(sampleRate: Int, bassRms: Float, fullRms: Float) {
        if (sampleRate <= 0 || !bassRms.isFinite() || !fullRms.isFinite()) return
        synchronized(liveLock) {
            if (liveTrackId == null || liveCount >= MAX_LIVE_CHUNKS) {
                AudioLevels.wantLiveChunks = false
                return
            }
            if (liveSampleRate == 0) liveSampleRate = sampleRate
            if (liveSampleRate == sampleRate) {
                if (liveCount == liveBass.size) {
                    val nextCap = if (liveBass.isEmpty()) 1024 else minOf(MAX_LIVE_CHUNKS, liveBass.size * 2)
                    liveBass = liveBass.copyOf(nextCap)
                    liveFull = liveFull.copyOf(nextCap)
                }
                liveBass[liveCount] = bassRms
                liveFull[liveCount] = fullRms
                liveCount++
                if (liveCount >= MAX_LIVE_CHUNKS) AudioLevels.wantLiveChunks = false
            }
        }
    }

    private fun finalizeLiveAudioAnalysis(nextId: String?, nextDurMs: Long) {
        val prevId: String?
        val prevDur: Long
        val sr: Int
        val bassCopy: FloatArray?
        val fullCopy: FloatArray?
        synchronized(liveLock) {
            prevId = liveTrackId
            prevDur = liveTrackDurMs
            sr = liveSampleRate
            if (prevId != null && prevId != nextId && sr > 0 && liveCount >= MIN_LIVE_CHUNKS && analysisCache.get(prevId) == null) {
                bassCopy = liveBass.copyOf(liveCount)
                fullCopy = liveFull.copyOf(liveCount)
            } else {
                bassCopy = null
                fullCopy = null
            }
            if (prevId != nextId) {
                liveTrackId = nextId
                liveTrackDurMs = nextDurMs
                liveSampleRate = 0
                liveCount = 0
                val need = nextId != null && analysisCache.get(nextId) == null
                AudioLevels.wantLiveChunks = need
                if (!need && liveBass.isNotEmpty()) {
                    liveBass = FloatArray(0)
                    liveFull = FloatArray(0)
                }
            } else if (nextDurMs > 0L) {
                liveTrackDurMs = nextDurMs
            }
        }
        if (prevId != null && bassCopy != null && fullCopy != null) {
            val frameMs = AudioLevels.CHUNK_FRAMES * 1000.0 / sr
            scope.launch(Dispatchers.Default) {
                runCatching {
                    analysisCache.analyzeAndPutBassCurve(
                        trackId = prevId,
                        bassPulses = bassCopy,
                        frameMs = frameMs,
                        rmsEnvelope = fullCopy,
                        durationMs = prevDur,
                        persist = true,
                    )
                }
            }
        }
    }

    private fun applyVolume() {
        // La normalización ([gain]) va en el PCM, por canción (ver [CaptureGate.levels]): así llega también a la
        // grabación de pantalla. El volumen solo lleva el fundido.
        player.volume = fadeIn * transportGain * sleepGain
    }

    private fun requestPlayback(playing: Boolean) {
        if (playing && player.playbackState == Player.STATE_IDLE) player.prepare()
        transportFade.request(playing, player.playWhenReady, player::play, player::pause, awaitAudio = {
            while (player.playWhenReady && !player.isPlaying && player.playbackState != Player.STATE_ENDED &&
                player.playbackState != Player.STATE_IDLE) delay(10L)
        })
    }

    // --- Errores ---

    private fun recover(error: PlaybackException) {
        val id = player.currentMediaItem?.mediaId ?: return
        val network = error.isNetwork()
        val attempt = (retries[id] ?: 0) + 1
        retries[id] = attempt
        Timber.w(error, "error %s (%s), intento %d", id, error.errorCodeName, attempt)

        val failedClient = urls.clientName(keyOf(id))
        urls.invalidate(keyOf(id))
        if (!network) {
            // Una URL rechazada suele ser cosa del cliente que la dio o de un cifrado viejo: se cambian los dos.
            failedClient?.let { InnerTubeXPlayer.markClientFailed(id, it) }
            scope.launch(Dispatchers.IO) {
                if (runCatching { InnerTubeXPlayer.refreshAfterStreamRejection() }.getOrDefault(false)) {
                    InnerTubeXPlayer.clearClientFailures()
                }
            }
            if (attempt > MAX_RETRIES) {
                Timber.w("se salta %s", id)
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                }
                return
            }
        }
        // Sin red se espera cada vez más (y [networkCallback] reintenta en cuanto vuelve).
        val wait = if (network) min(30_000L, 2_000L shl (attempt - 1).coerceAtMost(4)) else 500L
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(wait)
            if (player.currentMediaItem?.mediaId == id && player.playerError != null) player.prepare()
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scope.launch {
                if (player.playerError?.isNetwork() == true) {
                    retryJob?.cancel()
                    player.prepare()
                }
            }
        }
    }

    // --- Controles de Android Auto, notificación y pantalla de bloqueo ---

    private var lastCarControls: CarControlsState? = null
    private var lastCarQueueTitle: String? = null

    /** Actualiza los botones de «Ahora suena» en Android Auto y la notificación solo si cambia el estado. */
    private fun showLike() {
        val item = player.currentMediaItem
        val d = dj
        val inDj = d != null && item != null && item.isDjItem
        val state = CarControlsState(
            hasTrack = item != null,
            liked = item != null && item.mediaId in liked,
            inDj = inDj,
            djMode = djMode,
            djFullOnce = inDj && item != null && d?.isFullOnce(item.mediaId) == true,
            shuffleEnabled = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            inCar = carControllers.isNotEmpty(),
        )
        if (state == lastCarControls) return
        lastCarControls = state
        session.setMediaButtonPreferences(CarSessionControls.build(state))
    }

    private fun toggleLike() {
        val item = player.currentMediaItem ?: return
        scope.launch { prefs.toggleLike(item.toHeard()) }
    }

    // --- Historial de YouTube ---

    /**
     * Con cuenta, lo que suena más de [HEARD_MS] cuenta en tu historial de YouTube, que es de lo que aprenden sus
     * recomendaciones (como un «stream» de Spotify). Si sonaba desde la caché no hubo URL de aviso: se pide aparte.
     */
    private fun countInHistory(id: String) {
        historyJob?.cancel()
        if (historyCounted || !player.isPlaying || YouTube.cookie.isNullOrEmpty()) return
        historyJob = scope.launch {
            while (player.currentMediaItem?.mediaId == id && player.currentPosition < HEARD_MS) delay(2_000)
            if (player.currentMediaItem?.mediaId != id) return@launch
            val url = tracking[id] ?: withContext(Dispatchers.IO) { InnerTubeXPlayer.resolve(id, tiers[id] ?: Tier.Low) }.getOrNull()?.tracking ?: return@launch
            withContext(Dispatchers.IO) { YouTube.registerPlayback(null, url) }
                .onSuccess { historyCounted = true; Timber.d("historial: %s", id) }
                .onFailure { Timber.w(it, "historial") }
        }
    }

    // --- Radio ---

    private fun startRadio(seedId: String) {
        stopRadio()
        radio = RadioQueue(seedId, { item ->
            val meta = item.mediaMetadata
            RadioTrackKey(item.mediaId, songKey(meta.title?.toString().orEmpty(), meta.artist?.toString().orEmpty()))
        }, { it.toMediaItem() })
    }

    private fun stopRadio() {
        radioJob?.cancel()
        radioJob = null
        radio = null
        auto = null
    }

    /**
     * Una lista sin bucle, al acercarse a su final, sigue con canciones parecidas a ella (ver [Autoplay]), como la
     * reproducción automática de Spotify. Con bucle, vuelve a empezar (eso lo hace ExoPlayer).
     */
    private fun autoplay() {
        if (preserveTransferredQueue && !player.playWhenReady) return
        if (!list || radio != null || auto != null || dj != null || player.repeatMode != Player.REPEAT_MODE_OFF || player.mediaItemCount == 0) return
        // En el orden en que suena: con aleatorio, la última física puede ser la primera en sonar (Iago, 28/11:
        // aleatorio de una lista en Android Auto y salían canciones que no eran de ella).
        val order = player.queueOrder()
        if (songsAhead(order, player.currentMediaItemIndex) > RADIO_AHEAD) return
        val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }.filter { !it.isAuto }
            .map { Shuffle.Item(it.mediaId, it.mediaMetadata.artist?.toString().orEmpty(), null) }
        auto = Autoplay(Autoplay.seeds(items, player.getMediaItemAt(order.last()).mediaId, liked))
        topUpRadio()
    }

    /** Se puso el bucle con las parecidas ya en la cola: fuera las que aún no han sonado. */
    private fun dropAutoplay() {
        if (auto == null) return
        stopRadio()
        for (i in player.mediaItemCount - 1 downTo player.currentMediaItemIndex + 1) {
            if (player.getMediaItemAt(i).isAuto) player.removeMediaItem(i)
        }
    }

    /** Mantiene la radio explícita y la reproducción automática con sus propios límites. */
    private fun topUpRadio() {
        radio?.let { session ->
            if (radioJob?.isActive != true) {
                radioJob = scope.launch(Dispatchers.Main) { refillRadio(session) }
            }
            return
        }
        if (auto == null || radioJob?.isActive == true) return
        if (songsAhead(player.queueOrder(), player.currentMediaItemIndex) > RADIO_AHEAD) return
        radioJob = scope.launch {
            auto?.let { a ->
                // Ni lo que hay en la cola ni lo que sonó hace poco, por id ni por canción ([songKey], sin la «~»).
                val exclude = HashSet<String>()
                for (i in 0 until player.mediaItemCount) {
                    val m = player.getMediaItemAt(i)
                    exclude += m.mediaId
                    exclude += songKey(m.mediaMetadata.title?.toString().orEmpty(), m.mediaMetadata.artist?.toString().orEmpty())
                }
                recent.mapTo(exclude) { it.removePrefix("~") }
                val last = player.getMediaItemAt(player.queueOrder().last()).mediaId
                repeat(RADIO_PAGES) {
                    val fresh = withContext(Dispatchers.Default) { a.next(exclude, last) }
                    if (auto !== a) return@launch
                    if (fresh.isNotEmpty()) {
                        // Detrás de todo lo que queda: con aleatorio, addMediaItems las repartiría entre la lista.
                        val order = player.queueOrder()
                        editQueue(order, emptyList(), order.size, fresh.map { it.toMediaItem().markAuto() })
                        Timber.d("reproducción automática: +%d", fresh.size)
                        return@launch
                    }
                }
                return@launch
            }
        }
    }

    /** Edita por posición de reproducción y conserva el orden aleatorio de las entradas supervivientes. */
    private fun editQueue(order: List<Int>, removals: List<Int>, insertion: Int, added: List<MediaItem> = emptyList()) {
        if (removals.isEmpty() && added.isEmpty()) return
        val removed = BooleanArray(order.size)
        removals.forEach { removed[order[it]] = true }
        // Retira rangos físicos en orden descendente para que los índices anteriores sigan siendo válidos.
        var end = removed.size
        while (end > 0) {
            if (!removed[end - 1]) {
                end--
                continue
            }
            var start = end - 1
            while (start > 0 && removed[start - 1]) start--
            player.removeMediaItems(start, end)
            end = start
        }
        if (!player.shuffleModeEnabled) {
            if (added.isNotEmpty()) player.addMediaItems(insertion, added)
            return
        }

        if (added.isNotEmpty()) player.addMediaItems(added)
        setShuffleQueueOrder(shuffledQueueAfterEdit(order, removed, insertion, added.size))
    }

    /** «Deshacer» en la cola: la quitada vuelve a su sitio, también con el aleatorio de Media3. */
    private fun restoreToQueue(item: MediaItem, spot: QueueSpot): Boolean {
        val order = player.queueOrder()
        val current = order.indexOf(player.currentMediaItemIndex)
        // Las puestas a mano van seguidas detrás de la que suena: una de la lista no se cuela entre ellas.
        val manual = if (item.isManual) 0 else pendingManualIndices(player, order, current).size
        val at = spot.restoredAt(order.map { player.getMediaItemAt(it).mediaId }, current, manual) ?: return false
        editQueue(order, emptyList(), at, listOf(item.withPlaybackUri()))
        return true
    }

    private fun setShuffleQueueOrder(order: IntArray) {
        player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order, kotlin.random.Random.nextLong()))
    }

    private fun keepQueueOnShuffleChange(shuffled: Boolean) {
        val current = player.currentMediaItemIndex
        val previous = player.queueOrder(!shuffled)
        val position = previous.indexOf(current)
        if (position < 0) return
        val manual = pendingManualIndices(player, previous, position)
        if (shuffled) {
            if (manual.isEmpty() && radio == null) return
            val order = player.queueOrder().filterNot { it in manual }.toMutableList()
            if (radio != null) {
                // El aleatorio solo afecta a los pendientes de una radio que ya está sonando.
                val kept = previous.take(position + 1)
                val upcoming = order.filter { it > current }
                setShuffleQueueOrder((kept + manual + upcoming).toIntArray())
            } else {
                order.addAll(order.indexOf(current) + 1, manual)
                setShuffleQueueOrder(order.toIntArray())
            }
            return
        }

        if (manual.isEmpty() && radio == null) return
        val physical = player.queueOrder().toMutableList()
        val entries = if (radio != null) previous else manual
        // Con radio, lo pendiente puede estar antes de la actual en la Timeline física.
        // Al salir del aleatorio se materializa la ventana que se venía reproduciendo.
        var anchor = if (radio != null) null else current
        for (entry in entries) {
            val from = physical.indexOf(entry)
            val after = anchor?.let(physical::indexOf) ?: -1
            val to = if (from < after) after else after + 1
            if (from != to) {
                player.moveMediaItem(from, to)
                physical.add(to, physical.removeAt(from))
            }
            anchor = entry
        }
    }

    private fun maintainQueue() {
        if (queueMaintenanceJob?.isActive == true) return
        queueMaintenanceJob = scope.launch(Dispatchers.Main) {
            val order = player.queueOrder()
            val current = order.indexOf(player.currentMediaItemIndex)
            val pending = pendingManualIndices(player, order, current)
            for (index in order) {
                val item = player.getMediaItemAt(index)
                if (item.isManual && index !in pending) player.replaceMediaItem(index, item.clearManual())
            }
            // Media3 compara la presencia de metadata.extras, pero no su contenido.
            // El controlador recibe también los índices vigentes al borrar una marca por metadatos.
            val state = if (pending.isEmpty()) intArrayOf() else intArrayOf(player.currentMediaItemIndex, order.size, *pending.toIntArray())
            if (!manualQueueState.contentEquals(state)) {
                manualQueueState = state
                publishDjSessionExtras()
            }
            if (radio != null) topUpRadio()
        }
    }

    /** Un solo trabajo modifica la ventana en el hilo principal. En IO solo se consulta la fuente. */
    private suspend fun refillRadio(session: RadioQueue<MediaItem>) {
        var pagesRequested = 0
        while (radio === session) {
            // Si la red falla en pausa, esperar sin sondear. Releer la cola al despertar.
            if (!player.playWhenReady) app.idleWork.awaitAllowed()
            if (radio !== session) return
            val order = player.queueOrder()
            val current = order.indexOf(player.currentMediaItemIndex)
            if (current < 0) return
            val queue = order.map(player::getMediaItemAt)
            val trim = session.trim(queue, current)
            val removed = (0 until trim.from) + (trim.until until queue.size)
            editQueue(order, removed, 0)
            val kept = queue.subList(trim.from, trim.until)
            val index = current - trim.from
            if (!session.needsRefill(kept.size, index)) return
            val recentSongs = recent.mapTo(HashSet()) { it.removePrefix("~") }
            val fresh = session.take(kept, index, recentSongs)
            if (fresh.isNotEmpty()) {
                val resume = player.playbackState == Player.STATE_ENDED && player.playWhenReady && player.repeatMode == Player.REPEAT_MODE_OFF
                editQueue(player.queueOrder(), emptyList(), kept.size, fresh)
                if (resume && player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                }
                Timber.d("radio: +%d", fresh.size)
                // Lo nuevo puede tener ya el tempo medido (índice de tempo de otras veces).
                retuneRadioTempo()
            }
            if (!session.needsRefill(kept.size + fresh.size, index)) return
            if (pagesRequested == RADIO_PAGES) {
                delay(RADIO_RETRY_MS)
                pagesRequested = 0
            }
            val seeds = (kept + fresh).asReversed().map { it.mediaId }
            val page = withContext(Dispatchers.IO) { session.fetch(seeds) }
            if (radio !== session) return
            pagesRequested++
            page.onSuccess(session::offer).onFailure { Timber.w(it, "radio") }
            if (page.isFailure) delay(RADIO_RETRY_MS)
        }
    }

    /**
     * Radio: reordena lo que viene detrás de la siguiente (nunca la siguiente, cuya mezcla ya se prepara, ni lo que pusiste
     * tú) para que cada una se pueda cuadrar en tempo y tono con la de antes, igual que el PC ([RadioTempoOrder]; Iago,
     * 25/11: «para la radio del móvil aplica los mismos cambios que en el PC»). Solo con tempos ya medidos; con el
     * aleatorio puesto no se toca (el orden físico no es el de la cola).
     */
    private fun retuneRadioTempo() {
        if (radio == null || dj != null || player.shuffleModeEnabled) return
        val from = player.currentMediaItemIndex + 2
        var end = from
        while (end < player.mediaItemCount && end - from < RadioTempoOrder.LOOKAHEAD + 2 && !player.getMediaItemAt(end).isManual) end++
        if (end - from < 2 || from - 1 !in 0 until player.mediaItemCount || player.getMediaItemAt(from - 1).isManual) return
        val ids = (from until end).map { player.getMediaItemAt(it).mediaId }
        if (ids.toSet().size != ids.size) return
        val order = RadioTempoOrder.reorder(analysisCache, player.getMediaItemAt(from - 1).mediaId, ids)
        if (order == ids) return
        for ((i, id) in order.withIndex()) {
            val at = (from + i until end).firstOrNull { player.getMediaItemAt(it).mediaId == id } ?: return
            if (at != from + i) player.moveMediaItem(at, from + i)
        }
        Timber.tag("oto.mix").i("Radio: reordenada por tempo: %s", order.joinToString())
    }

    /** El aleatorio de la lista que suena ordena un poco lo que viene a favor de las mezclas ([ListMixOrder]). */
    private val listMixOrder: Boolean get() = list && appList && radio == null && dj == null && !player.shuffleModeEnabled &&
        ListMixOrder.applies(app.player.localShuffle, smartMixMode, stemMixMode, stemSeparator.isAvailable, wholeTracks, app.player.queueTouched)

    /** La siguiente y las que se pueden ordenar detrás. El orden físico es el de la cola: la app la entrega ya barajada. */
    private fun listMixUpcoming(): List<ListMixOrder.Entry> {
        val from = player.currentMediaItemIndex + 1
        return (from until minOf(player.mediaItemCount, from + ListMixOrder.WINDOW + 1)).map { i ->
            val item = player.getMediaItemAt(i)
            ListMixOrder.Entry(item.mediaId, item.mediaMetadata.artist?.toString().orEmpty(), fixed = item.isManual || item.isAuto)
        }
    }

    /**
     * Lista en aleatorio con todas las mezclas activadas: como la radio, ordena un poco lo que viene detrás de la
     * siguiente por tempo y tono, igual que el PC ([ListMixOrder]). No toca lo que pusiste tú. Luego mide alguna más.
     */
    private fun retuneListTempo() {
        if (!listMixOrder || listOrderJob?.isActive == true) return
        listOrderJob = scope.launch(Dispatchers.Main) {
            val currentId = player.currentMediaItem?.mediaId
            val before = listMixUpcoming()
            val order = withContext(Dispatchers.Default) { ListMixOrder.order(analysisCache, before) }
            // Si entretanto cambió la cola o la canción, este orden ya no vale.
            if (!listMixOrder || player.currentMediaItem?.mediaId != currentId || listMixUpcoming() != before) return@launch
            if (order != null) {
                val from = player.currentMediaItemIndex + 2
                val end = from + order.size
                for ((i, id) in order.withIndex()) {
                    val at = (from + i until end).firstOrNull { player.getMediaItemAt(it).mediaId == id } ?: return@launch
                    if (at != from + i) player.moveMediaItem(at, from + i)
                }
                Timber.tag("oto.mix").i("Lista: aleatorio ajustado por tempo: %s", order.joinToString())
            }
            prefetchListAhead()
        }
    }

    private fun insertManually(song: MediaItem, next: Boolean) {
        val order = player.queueOrder()
        val current = order.indexOf(player.currentMediaItemIndex)
        val queued = order.map(player::getMediaItemAt)
        if (current !in queued.indices) return
        val session = radio
        val items = session?.withDeferred(queued) ?: queued
        val edit = manualQueueEdit(items, current, song.mediaId, next, { it.isManual }, MediaItem::mediaId)
        if (edit.removals.isEmpty() && edit.insertion == null) return
        val existing = edit.removals.lastOrNull()?.let(items::get)
        val item = (existing ?: song.withPlaybackUri()).markManual()
        if (session == null) {
            editQueue(order, edit.removals, edit.insertion ?: 0, if (edit.insertion == null) emptyList() else listOf(item))
            return
        }
        val edited = items.toMutableList()
        edit.removals.forEach { edited.removeAt(it) }
        edit.insertion?.let { edited.add(it, item) }
        val trim = session.trimEditedQueue(edited, edit.current)
        editQueue(order, edit.removals.filter { it < current }, 0)
        val upcoming = edited.subList(edit.current + 1, trim.until)
        replaceUpcomingItems(upcoming)
        if (trim.from > 0) editQueue(player.queueOrder(), (0 until trim.from).toList(), 0)
    }

    // --- DJ ---

    private val MediaItem.isDjItem: Boolean
        get() = mediaMetadata.extras?.getString(DJ_KIND) != null

    private fun clearAdhdSegments() {
        adhdSegments.clear()
        adhdCheckedSections.clear()
        adhdExitTried.clear()
        adhdIntroAppliedFor = null
    }

    private fun effectiveAdhdFadeMs(): Long = if (fadeMs > 0L) fadeMs else AdhdPlanner.DEFAULT_MIX_MS

    private fun ensureAdhdSegment(item: MediaItem, durMs: Long, beforeIntro: Boolean = false): AdhdSegment? {
        val d = dj ?: return null
        if (djMode != DjMode.Adhd || !item.isDjItem || durMs <= 0L) return null
        if (d.isFullOnce(item.mediaId)) return null
        val cached = adhdSegments[item.mediaId]
        val sections = sectionsOf(item.mediaId).orEmpty()
        val audio = analysisCache.get(item.mediaId)
        if (cached != null) {
            // Una vez aplicada la entrada, ni un análisis mejor ni la duración exacta pueden moverla.
            if (item.mediaId == player.currentMediaItem?.mediaId && !beforeIntro) {
                return refreshPlayingExit(item, cached, sections, audio)
            }
            val newSections = sections.isNotEmpty() && adhdCheckedSections[item.mediaId] != sections
            if (!newSections && !cached.hasBetterAudio(audio) &&
                kotlin.math.abs(cached.fullDurationMs - durMs) <= SAME_DURATION_MS) return cached
        }
        val track = djTracks[item.mediaId] ?: item.toHeard().toDjFallbackTrack(durMs)
        val seg = d.adhdSegment(track, durationMs = durMs, crossfadeMs = effectiveAdhdFadeMs(), sections = sections, audio = audio) ?: return null
        adhdSegments[item.mediaId] = seg
        adhdCheckedSections[item.mediaId] = sections
        val kindLabel = when {
            seg.fromLyrics -> "por la letra"
            seg.fromAudio -> if (audio?.coversWholeSong == true) "por análisis entero" else "por análisis de audio"
            else -> "a ojo"
        }
        MixLog.i("DJ ADHD: trozo de ${track.title} ${seg.startMs / 1000}–${seg.endMs / 1000} s de ${durMs / 1000} s ($kindLabel)")
        return seg
    }

    /**
     * La que ya suena no cambia su inicio, pero si llega su letra o su análisis, su SALIDA se recoloca en un límite de
     * frase (tras un bloque cantado), solo hacia delante y con margen para preparar la mezcla. Antes se quedaba con la
     * salida adivinada hasta el final.
     */
    private fun refreshPlayingExit(item: MediaItem, cached: AdhdSegment, sections: List<SongSection>, audio: AudioMetrics?): AdhdSegment {
        if (crossfade.handingOver || duckJob?.isActive == true) return cached
        val needLyrics = sections.isNotEmpty() && adhdCheckedSections[item.mediaId] != sections
        if (!needLyrics && !cached.hasBetterAudio(audio)) return cached
        val d = dj ?: return cached
        val tried = adhdExitTried[item.mediaId]
        if (tried != null && tried.first == sections && tried.second === audio) return cached
        adhdExitTried[item.mediaId] = sections to audio
        val pos = player.currentPosition
        val minFade = AdhdPlanner.liveMinFadeStartMs(cached, pos)
        val track = djTracks[item.mediaId] ?: item.toHeard().toDjFallbackTrack(cached.fullDurationMs)
        val candidate = track.adhdSegment(
            durationMs = cached.fullDurationMs, crossfadeMs = effectiveAdhdFadeMs(), mood = d.mood, sections = sections, audio = audio,
            fixedStartMs = cached.startMs, minFadeStartMs = minFade,
        ) ?: return cached
        val fresh = AdhdPlanner.liveExitUpdate(cached, candidate, pos) ?: return cached
        adhdSegments[item.mediaId] = fresh
        adhdCheckedSections[item.mediaId] = sections
        d.picks.lastOrNull { it.track.id == item.mediaId }?.adhdSegment = fresh
        MixLog.i("DJ ADHD: salida de ${track.title} recolocada ${cached.fadeOutStartMs / 1000} → ${fresh.fadeOutStartMs / 1000} s (llegó ${if (needLyrics) "la letra" else "el análisis"}; en frase: ${fresh.exitOnPhrase})")
        return fresh
    }

    /**
     * Pide ya la letra de una canción del DJ que va a sonar: con ella se elige mejor su trozo en el DJ rápido y, en
     * los dos modos, la mezcla sabe cuándo canta cada una.
     */
    private fun prefetchDjLyrics(t: Track) {
        val secs = t.seconds ?: return
        scope.launch {
            runCatching { app.lyrics.get(LyricsQuery(t.id, t.title, t.artist, null, secs * 1000L)) }
        }
    }

    private fun io.github.iaguito22.oto.Heard.toDjFallbackTrack(durMs: Long) = Track(
        id = id,
        title = title,
        artists = artist.split(", ").filter { it.isNotBlank() }.ifEmpty { listOf(artist) },
        artistIds = listOf(artistId),
        artwork = artwork,
        seconds = (durMs / 1000L).toInt().takeIf { it > 0 },
    )

    private fun transitionPlanFor(item: MediaItem, durMs: Long): TransitionPlan? {
        val d = dj ?: return null
        if (djMode != DjMode.Adhd || !item.isDjItem || d.isFullOnce(item.mediaId)) return null
        return AdhdPlayback.transitionPlan(ensureAdhdSegment(item, durMs))
    }

    // Evita recorrer letras y análisis enteros en cada tick. Una nueva instancia invalida el plan.
    private class Identity(val value: Any?) {
        override fun equals(other: Any?) = other is Identity && value === other.value
        override fun hashCode() = System.identityHashCode(value)
    }

    private data class MixKey(
        val outgoingId: String,
        val incomingId: String,
        val outgoingDurMs: Long,
        val incomingDurMs: Long,
        val requestedFadeMs: Long,
        val outAudio: Identity,
        val inAudio: Identity,
        val outLyrics: Identity,
        val inLyrics: Identity,
        val stemsAvailable: Boolean,
        val djMode: DjMode,
        val isDjSession: Boolean,
        val smartMix: Boolean,
        val tandaChanged: Boolean,
        val outAdhd: AdhdSegment?,
        val inAdhd: AdhdSegment?,
        val recentStyles: List<DjBridgeStyle>,
    )

    private val mixPlanCache = MixPlanCache<MixKey>(scope)

    /**
     * Plan de la mezcla [outgoing] → [incoming]. Con [recentOverride] y [ignoreDeadline] lo pide la separación adelantada
     * ([lookaheadStems]): con los estilos que habrá cuando suene y con stems, porque se separan ahora, con tiempo.
     */
    private suspend fun djMixPlanFor(
        outgoing: MediaItem,
        incoming: MediaItem,
        outgoingDurMs: Long,
        requestedFadeMs: Long,
        recentOverride: List<DjBridgeStyle>? = null,
        ignoreDeadline: Boolean = false,
        poll: Boolean = false,
    ): DjTransitionPlan? {
        if (!smartMix || outgoingDurMs <= 0L) return null
        val outAudio = analysisCache.get(outgoing.mediaId)
        val inAudio = analysisCache.get(incoming.mediaId)
        val outLyrics = app.lyrics.peekAligned(outgoing.mediaId) as? Lyrics.Synced
        val inLyrics = app.lyrics.peekAligned(incoming.mediaId) as? Lyrics.Synced
        val d = dj
        val recentStyles = recentOverride?.toList() ?: recentBridgeStyles.toList()
        val mode = djMode
        val smart = smartMix
        if (d == null || !outgoing.isDjItem || !incoming.isDjItem) {
            // Fuera del DJ, con la mezcla inteligente también decide el DJ: cuánto dura, dónde y con qué estilo. La
            // siguiente entra desde su principio (sin el silencio inicial).
            val nonDjInDur = incoming.mediaMetadata.durationMs ?: timelineDurationOf(incoming.mediaId) ?: 0L
            val stemsOk = stemSeparator.isAvailable && stemMixMode.allows(false)
            val outVocals = sectionsOf(outgoing.mediaId).orEmpty()
            val inVocals = sectionsOf(incoming.mediaId).orEmpty()
            return withStemDeadline(outgoing, incoming, stemsOk, ignoreDeadline) { stems ->
                val key = MixKey(
                    outgoing.mediaId, incoming.mediaId, outgoingDurMs, nonDjInDur, requestedFadeMs,
                    Identity(outAudio), Identity(inAudio), Identity(outLyrics), Identity(inLyrics), stems,
                    DjMode.Normal, false, smart, false, null, null, recentStyles,
                )
                val result = mixPlanCache.request(key) {
                    DjTransitionPlanner.plan(
                        outgoingDurationMs = outgoingDurMs,
                        configuredFadeMs = requestedFadeMs,
                        outgoingAudio = outAudio,
                        incomingAudio = inAudio,
                        outgoingVocals = outVocals,
                        incomingVocals = inVocals,
                        autoLength = true,
                        incomingFromStart = !smart,
                        incomingDurationMs = nonDjInDur,
                        outgoingLyrics = outLyrics,
                        incomingLyrics = inLyrics,
                        djMode = DjMode.Normal,
                        isDjSession = false,
                        recentStyles = recentStyles,
                        stemsAvailable = stems,
                    )
                }
                result.planIfReady(poll) ?: return null
            }
        }

        val outTrack = djTracks[outgoing.mediaId] ?: outgoing.toHeard().toDjFallbackTrack(outgoingDurMs)
        val inDur = incoming.mediaMetadata.durationMs
            ?: djTracks[incoming.mediaId]?.seconds?.let { it * 1000L }
            ?: timelineDurationOf(incoming.mediaId)
            ?: 0L
        val inTrack = djTracks[incoming.mediaId] ?: incoming.toHeard().toDjFallbackTrack(inDur)
        val outTanda = outgoing.mediaMetadata.extras?.getString(DJ_TANDA) ?: d.tandaOf(outgoing.mediaId)
        val inTanda = incoming.mediaMetadata.extras?.getString(DJ_TANDA) ?: d.tandaOf(incoming.mediaId)
        val tandaChanged = outTanda != null && inTanda != null && outTanda != inTanda
        val outAdhd = if (djMode == DjMode.Adhd && !d.isFullOnce(outgoing.mediaId)) ensureAdhdSegment(outgoing, outgoingDurMs) else null
        val inAdhd = if (djMode == DjMode.Adhd && !d.isFullOnce(incoming.mediaId) && inDur > 0L) {
            ensureAdhdSegment(incoming, inDur)
        } else null
        val stemsOk = stemSeparator.isAvailable && stemMixMode.allows(true)
        val outVocals = sectionsOf(outgoing.mediaId).orEmpty()
        val inVocals = sectionsOf(incoming.mediaId).orEmpty()
        return withStemDeadline(outgoing, incoming, stemsOk, ignoreDeadline) { stems ->
            val key = MixKey(
                outgoing.mediaId, incoming.mediaId, outgoingDurMs, inDur, requestedFadeMs,
                Identity(outAudio), Identity(inAudio), Identity(outLyrics), Identity(inLyrics), stems,
                mode, true, smart, tandaChanged, outAdhd, inAdhd, recentStyles,
            )
            val result = mixPlanCache.requestPrepared(key) {
                d.prepareTransitionPlan(
                    outgoing = outTrack,
                    incoming = inTrack,
                    outgoingDurationMs = outgoingDurMs,
                    configuredFadeMs = requestedFadeMs,
                    tandaChanged = tandaChanged,
                    outgoingAdhd = outAdhd,
                    incomingAdhd = inAdhd,
                    outgoingVocals = outVocals,
                    incomingVocals = inVocals,
                    autoLength = smart,
                    incomingDurationMs = inDur,
                    outgoingLyrics = outLyrics,
                    incomingLyrics = inLyrics,
                    recentStyles = recentStyles,
                    stemsAvailable = stems,
                )
            }
            result.planIfReady(poll) ?: return null
        }
    }

    /**
     * Con stems, el plan se queda con ellos si llegan a su propio pre-roll ([StemDeadline]): cuenta lo ya separado (la
     * caché en disco, también lo adelantado por [lookaheadStems]) y lo que tarda el resto con lo medido en este móvil.
     * Antes se exigía que lo que quedaba de A diese para la peor mezcla posible (`StemTiming.canPlanStems`), y una
     * canción que entraba tarde se quedaba sin stems aunque ya estuvieran separados.
     */
    private inline fun withStemDeadline(
        outgoing: MediaItem,
        incoming: MediaItem,
        stemsOk: Boolean,
        ignoreDeadline: Boolean,
        plan: (Boolean) -> DjTransitionPlan,
    ): DjTransitionPlan {
        if (ignoreDeadline) return plan(stemsOk)
        val pos = if (player.currentMediaItem?.mediaId == outgoing.mediaId) player.currentPosition else 0L
        val pair = Triple(outgoing.mediaId, player.currentMediaItemIndex, incoming.mediaId)
        return StemDeadline.plan(
            stemsOk = stemsOk,
            stemWorkInProgress = crossfade.hasStemWork(pair, pos),
            positionMs = pos,
            msPerChunk = stemSeparator.msPerChunk,
            fallbackMsPerChunk = StemTiming.ANDROID_FALLBACK_MS_PER_CHUNK,
            reserveMs = Crossfade.ANDROID_STEM_RENDER_RESERVE_MS,
            estimateMs = { spec, perChunk ->
                DjBridgeRenderer.estimateTransitionStemsMs(spec, perChunk, stemSeparator, outgoing.mediaId, incoming.mediaId, 48_000)
            },
            plan = plan,
        )
    }

    // Bloques de la letra por canción (el plan se rehace en cada vistazo del fundido: no volver a trocear la letra).
    private val sectionsMemo = HashMap<String, Pair<Lyrics.Synced, List<io.github.iaguito22.oto.dj.SongSection>>>()

    private fun sectionsOf(id: String): List<io.github.iaguito22.oto.dj.SongSection>? {
        val lyrics = app.lyrics.peekAligned(id) as? Lyrics.Synced ?: return null
        sectionsMemo[id]?.takeIf { it.first === lyrics }?.let { return it.second }
        return SongSections.of(lyrics.lines).also {
            if (sectionsMemo.size > 64) sectionsMemo.clear()
            sectionsMemo[id] = lyrics to it
        }
    }

    private fun nextStartPositionFor(item: MediaItem): Long {
        val d = dj ?: return 0L
        if (djMode != DjMode.Adhd || !item.isDjItem || d.isFullOnce(item.mediaId)) return 0L
        val durMs = item.mediaMetadata.durationMs
            ?: djTracks[item.mediaId]?.seconds?.let { it * 1000L }
            ?: timelineDurationOf(item.mediaId)
            ?: return 0L
        return ensureAdhdSegment(item, durMs)?.startMs ?: 0L
    }

    /** La duración que ya sabe el reproductor de una canción de la cola (la siguiente suele estar preparada). */
    private fun timelineDurationOf(id: String): Long? {
        val timeline = player.currentTimeline
        val window = androidx.media3.common.Timeline.Window()
        for (i in 0 until timeline.windowCount) {
            timeline.getWindow(i, window)
            if (window.mediaItem.mediaId == id && window.durationMs != C.TIME_UNSET && window.durationMs > 0) return window.durationMs
        }
        return null
    }

    private fun applyAdhdForCurrent(durMs: Long) {
        val item = player.currentMediaItem ?: return
        val d = dj
        if (d == null || djMode != DjMode.Adhd || !item.isDjItem || durMs <= 0L || d.isFullOnce(item.mediaId)) {
            adhdMonitorJob?.cancel()
            return
        }
        val key = item.mediaId to player.currentMediaItemIndex
        val beforeIntro = adhdIntroAppliedFor != key && !crossfade.handingOver && player.currentPosition <= SKIP_TOLERANCE_MS
        var seg = ensureAdhdSegment(item, durMs, beforeIntro) ?: return
        if (adhdIntroAppliedFor != key) {
            adhdIntroAppliedFor = key
            val pos = player.currentPosition
            // Entrando por un fundido (saltar se oiría como un corte) o ya por delante de su trozo (se activó el DJ rápido
            // a mitad de canción, o se reanudó): el trozo cuenta desde aquí y su final se vuelve a elegir en frase.
            val fromHere = if (crossfade.handingOver) kotlin.math.abs(pos - seg.startMs) > SKIP_TOLERANCE_MS else pos > seg.startMs + SKIP_TOLERANCE_MS
            if (crossfade.handingOver || fromHere) {
                if (fromHere) {
                    val track = djTracks[item.mediaId] ?: item.toHeard().toDjFallbackTrack(durMs)
                    val sections = sectionsOf(item.mediaId).orEmpty()
                    val audio = analysisCache.get(item.mediaId)
                    // Mismo trozo desde donde entró: el final se vuelve a elegir en frase (o se alarga al primer
                    // límite de frase que dé el mínimo).
                    val candidate = track.adhdSegment(
                        durationMs = durMs, crossfadeMs = effectiveAdhdFadeMs(), mood = d.mood, sections = sections,
                        audio = audio, fixedStartMs = pos,
                        minFadeStartMs = pos + AdhdPlanner.LIVE_EXIT_LEAD_MS,
                    )?.takeIf { it.endMs >= pos + it.minimumClipMs - 5_000L }
                    seg = candidate ?: seg.startingAt(pos)
                    adhdSegments[item.mediaId] = seg
                    if (candidate != null) adhdCheckedSections[item.mediaId] = sections
                    adhdExitTried.remove(item.mediaId)
                    d.picks.lastOrNull { it.track.id == item.mediaId }?.adhdSegment = seg
                    MixLog.i("DJ ADHD: ${if (crossfade.handingOver) "entró por el fundido" else "ya iba"} en $pos ms, trozo recolocado hasta ${seg.endMs} ms")
                }
            } else if (AdhdPlayback.shouldSkipIntro(seg, pos)) {
                MixLog.i("DJ ADHD: salta la intro de $pos a ${seg.startMs} ms")
                player.seekTo(seg.startMs)
            }
        }
        startAdhdMonitor(key, seg)
    }

    /** Baja el volumen en [ms] antes de un salto que no puede ir con fundido, para que no suene a corte. */
    private suspend fun duck(ms: Long, down: Boolean, abortIf: () -> Boolean = { false }): Boolean {
        val steps = (ms / 20L).toInt().coerceAtLeast(1)
        for (i in 1..steps) {
            if (abortIf()) return false
            val q = i.toFloat() / steps
            fadeIn = if (down) 1f - q else q
            applyVolume()
            delay(20L)
        }
        return !abortIf()
    }

    private fun watchAnalysisWhilePlaying() = scope.launch {
        // La pista actual y la siguiente se terminan de bajar mientras suenan. La comprobación periódica
        // solo hace falta cuando hay DJ o mezclas activas; sin ellos no decodifica ni carga ONNX.
        while (isActive) {
            delay(ANALYSIS_WATCH_MS)
            if (!player.isPlaying) continue
            if (!smartMix && dj == null && fadeMs <= 0L) continue
            val at = player.currentMediaItemIndex
            for (i in listOf(at, player.nextMediaItemIndex).distinct().filter { it in 0 until player.mediaItemCount }) {
                val id = player.getMediaItemAt(i).mediaId
                if (analysisCache.get(id)?.isCurrentWhole == true) continue
                val key = keyOf(id)
                launchTrackAnalysis(id, key) { updated ->
                    if (updated?.coversWholeSong == true) {
                        if (liveTrackId == id) AudioLevels.wantLiveChunks = false
                        publishDjSessionExtras()
                        crossfade.notifyTrackDataReady()
                    }
                }
            }
        }
    }

    private fun startAdhdMonitor(key: Pair<String, Int>, seg: AdhdSegment) {
        adhdMonitorJob?.cancel()
        adhdMonitorJob = scope.launch {
            // Crossfade decide la mezcla. La salida forzada se ARMA un poco antes de su objetivo y solo se autoriza si,
            // durante un rato seguido y sin búsquedas, Crossfade no ha empezado relevo (ver [AdhdForcedExitGate]); así
            // la confirmación no retrasa el salto fuera de su frase.
            val gate = AdhdForcedExitGate()
            var nextDelayMs = 250L
            while (isActive) {
                delay(nextDelayMs)
                if (!player.isPlaying) {
                    gate.reset()
                    app.idleWork.awaitAllowed()
                }
                val current = player.currentMediaItem ?: break
                if (!adhdStillOwns(key) || current.mediaId != key.first) break
                if (!player.isPlaying || crossfade.handingOver) {
                    gate.reset()
                    nextDelayMs = 1_000L
                    continue
                }
                val pos = player.currentPosition
                ensureAdhdSegment(current, player.duration)
                val target = adhdForcedExitTarget(key, seg)
                val armAt = AdhdForcedExitGate.armAtMs(target, DUCK_MS)
                val armed = pos >= armAt
                nextDelayMs = if (!armed && (armAt - pos) > 2_500L) (armAt - pos - 2_000L).coerceIn(250L, 2_000L) else 250L
                if (!gate.observe(android.os.SystemClock.elapsedRealtime(), pos, crossfade.plannedExitFor(key), armed, crossfade.handingOver)) continue
                if (player.hasNextMediaItem()) {
                    // No hubo fundido (la siguiente no estaba lista, se abandonó o está desactivado): bajada corta,
                    // salto y subida, terminando en la frase. Se lanza fuera de [adhdMonitorJob] porque seekTo
                    // dispara onMediaItemTransition y cancelaría este Job.
                    val live = liveAdhdSegment(key, seg)
                    val sections = sectionsOf(key.first).orEmpty()
                    val jumpAt = AdhdForcedExitGate.jumpAtMs(target, pos, DUCK_MS) { live.forcedExitTargetMs(it, sections, guardMs = DUCK_MS, duckBefore = true) }
                    MixLog.i("DJ ADHD: fin del trozo sin fundido, salto en ${jumpAt} ms (objetivo $target, ahora $pos)")
                    // En aleatorio la siguiente no es la contigua de la lista.
                    val nextIdx = player.nextMediaItemIndex
                    duckAndAdvanceAdhd(key, seg, jumpAt, nextIdx)
                }
                break
            }
        }
    }

    /** Sigue en DJ rápido con esta misma canción en esta posición de la cola (y no suena entera). */
    private fun adhdStillOwns(key: Pair<String, Int>): Boolean {
        val d = dj ?: return false
        return djMode == DjMode.Adhd && !d.isFullOnce(key.first) &&
            (player.currentMediaItem?.mediaId to player.currentMediaItemIndex) == key
    }

    /** El trozo puede haber recolocado su salida (letra o análisis tardíos): se lee el último. */
    private fun liveAdhdSegment(key: Pair<String, Int>, seg: AdhdSegment): AdhdSegment =
        adhdSegments[key.first]?.takeIf { it.startMs == seg.startMs } ?: seg

    /**
     * Objetivo de la salida forzada del trozo [seg] de [key]. Sale del final PREVISTO (el del trozo, o el de la mezcla
     * que publicó Crossfade), no de la posición (si no, se iría alejando); cae en frase, como mucho unos compases
     * tarde, y nunca dentro de un estribillo.
     */
    private fun adhdForcedExitTarget(key: Pair<String, Int>, seg: AdhdSegment): Long {
        val live = liveAdhdSegment(key, seg)
        // Read the plan actually selected by Crossfade (including rendered WAV timing), not a second plan.
        val plannedEnd = maxOf(live.endMs - DUCK_MS, crossfade.plannedExitFor(key) ?: 0L)
        // Aquí la bajada va antes del salto (ver [duckAndAdvanceAdhd]): en una unión acaba con el verso.
        return live.forcedExitTargetMs(plannedEnd, sectionsOf(key.first).orEmpty(), guardMs = DUCK_MS, duckBefore = true)
    }

    /**
     * Bajada corta que acaba en [jumpAtMs] y salto a la siguiente. Se retira si empieza un relevo de Crossfade, si se
     * deja el DJ rápido o cambia la canción, o si con los datos de ese momento ya no toca salir.
     */
    private fun duckAndAdvanceAdhd(key: Pair<String, Int>, seg: AdhdSegment, jumpAtMs: Long, nextIdx: Int) {
        duckJob?.cancel()
        duckJob = scope.launch {
            // La salida forzada se retira: la canción sigue y, si sigue siendo DJ rápido, se vuelve a vigilar.
            fun retire(why: String) {
                MixLog.i("DJ ADHD: salida forzada retirada ($why)")
                if (adhdStillOwns(key)) startAdhdMonitor(key, seg)
            }
            // El punto de salto se calculó con la posición de antes: una pausa, atasco o búsqueda lo invalida (se
            // retira y el monitor vuelve a confirmar y a calcular desde la posición real).
            val continuity = PlaybackContinuity()
            fun continuous() = continuity.ok(android.os.SystemClock.elapsedRealtime(), player.currentPosition, player.isPlaying)
            try {
                // Hasta que la bajada termine justo en el salto (y fuera de un estribillo).
                while (true) {
                    if (!adhdStillOwns(key)) return@launch
                    if (crossfade.handingOver) return@launch retire("empezó el relevo")
                    if (!continuous()) return@launch retire("pausa o búsqueda")
                    val now = player.currentPosition
                    val duration = player.duration.takeIf { it > 0L } ?: return@launch
                    // La bajada entera [now, now + DUCK_MS] (acaba en el salto) fuera de lo protegido.
                    if (now >= jumpAtMs - DUCK_MS &&
                        liveAdhdSegment(key, seg).allowsForcedExitAt(
                            now + DUCK_MS, sectionsOf(key.first).orEmpty(), duration, DUCK_MS, duckBefore = true,
                        )
                    ) break
                    delay(20L)
                }
                var interrupted = false
                if (!duck(DUCK_MS, down = true, abortIf = {
                        if (!continuous()) interrupted = true
                        interrupted || crossfade.handingOver || !adhdStillOwns(key)
                    })) {
                    return@launch when {
                        crossfade.handingOver -> retire("empezó el relevo")
                        interrupted -> retire("pausa o búsqueda")
                        else -> Unit
                    }
                }
                // Justo antes de saltar (sin suspender hasta el seek): mismo modo, misma canción, sin relevo, sonando,
                // con la posición REAL en el punto de salto, y con los datos de ahora todavía toca salir.
                if (!adhdStillOwns(key)) return@launch
                if (crossfade.handingOver) return@launch retire("empezó el relevo")
                val pos = player.currentPosition
                if (!continuous() || !AdhdForcedExitGate.arrived(pos, jumpAtMs, player.isPlaying)) return@launch retire("pausa o búsqueda")
                val target = adhdForcedExitTarget(key, seg)
                val sections = sectionsOf(key.first).orEmpty()
                val dur = player.duration.takeIf { it > 0L } ?: liveAdhdSegment(key, seg).fullDurationMs
                val at = maxOf(pos, jumpAtMs)
                // La bajada ya está hecha: aquí solo cuenta que el salto no caiga dentro de un estribillo (volver a reservar
                // otra bajada retiraba la salida en las uniones de un bloque repetido, que acaban justo con el verso).
                if (target > at || !liveAdhdSegment(key, seg).allowsForcedExitAt(at, sections, dur, 0L)) {
                    return@launch retire("salida nueva")
                }
                if (nextIdx < player.mediaItemCount) {
                    val next = player.getMediaItemAt(nextIdx)
                    val nextStart = nextStartPositionFor(next)
                    if (nextStart > 0L) {
                        adhdIntroAppliedFor = next.mediaId to nextIdx
                        player.seekTo(nextIdx, nextStart)
                    } else player.seekToNextMediaItem()
                }
                withTimeoutOrNull(3_000L) { while (!player.isPlaying) delay(20L) }
                duck(DUCK_MS, down = false)
            } finally {
                // Con un relevo en marcha el volumen de la sesión lo lleva Crossfade ([onFadeIn]): no se pisa.
                if (!crossfade.handingOver) {
                    fadeIn = 1f
                    applyVolume()
                }
            }
        }
    }

    private fun updateDjMode(newMode: DjMode) {
        if (djMode == newMode) return
        djMode = newMode
        dj?.setMode(newMode)
        // Una salida forzada del DJ rápido a medias (bajada + salto) no sigue en otro modo.
        duckJob?.cancel()
        clearAdhdSegments()
        // Publish even while paused, and before the no-current-item early return below.
        publishDjSessionExtras()
        if (newMode == DjMode.Adhd) {
            val item = player.currentMediaItem ?: return
            val dur = player.duration.takeIf { it > 0 } ?: item.mediaMetadata.durationMs ?: 0L
            if (dur > 0L) applyAdhdForCurrent(dur)
        } else {
            adhdMonitorJob?.cancel()
        }
    }

    /** Arranca el DJ (ver [Dj]): la primera suena al momento y el resto se elige de una en una, sobre la marcha. */
    private fun startDj(requestedMode: DjMode? = null): ListenableFuture<SessionResult> {
        val modeToUse = requestedMode ?: djMode
        app.player.resetQueueOptions(inDj = true)
        djGenreName = app.player.djGenre.value
        djMode = modeToUse
        val done = SettableFuture.create<SessionResult>()
        firstOfDj(modeToUse) { first ->
            if (first == null) {
                done.set(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
                return@firstOfDj
            }
            val startPos = nextStartPositionFor(first)
            if (startPos > 0L) adhdIntroAppliedFor = first.mediaId to 0
            player.setMediaItems(listOf(first), 0, startPos)
            player.prepare()
            requestPlayback(true)
            done.set(SessionResult(SessionResult.RESULT_SUCCESS))
        }
        return done
    }

    /** Crea una instancia de [Dj] con el perfil actual y la caché de análisis de audio. */
    private suspend fun createDjInstance(modeToUse: DjMode): Dj {
        val d = withContext(Dispatchers.Default) {
            val lists = prefs.playlists.first()
            val liked = prefs.liked.first()
            val history = prefs.history.first()
            val plays = app.plays.all()
            val profile = traced("oto.dj.profile") { Profile(lists, liked, history, plays, System.currentTimeMillis()) }
            djProfile = profile
            val genres = app.genres.ready()
            Dj(
                profile = profile,
                catalog = app.djCatalog,
                memory = Memory(File(filesDir, "dj.json")),
                scope = scope,
                mood = djMood,
                mode = modeToUse,
                log = { Timber.tag("dj").d(it) },
                genre = resolveGenre(djGenreName),
                genreOf = { t -> genres.genreOf(t, profile) },
                analysisCache = analysisCache,
                lyricsPeek = { app.lyrics.peekAligned(it) },
            )
        }
        // Los géneros que falten, poco a poco y sin prisa (iTunes limita las consultas).
        djProfile?.let { p -> scope.launch { runCatching { app.genres.fill(p) } } }
        return d
    }

    /** Prepara el DJ y da su primera canción (null si no hay de dónde sacarla); quien la recibe la pone. */
    private fun firstOfDj(modeToUse: DjMode = djMode, then: (MediaItem?) -> Unit) {
        stopRadio()
        list = false
        clearDjRuntime()
        djJob = scope.launch {
            val d = createDjInstance(modeToUse)
            val first = withContext(djDispatcher) { d.start() } ?: return@launch then(null)
            dj = d
            djSessionPlayed.clear()
            djTracks[first.id] = first
            // En el DJ rápido la primera también entra por un bloque: se espera un poco a su letra (casi siempre está
            // guardada; si no, a ojo / análisis de audio).
            if (modeToUse == DjMode.Adhd) first.seconds?.let { secs ->
                withTimeoutOrNull(FIRST_LYRICS_WAIT_MS) {
                    runCatching { app.lyrics.get(LyricsQuery(first.id, first.title, first.artist, null, secs * 1000L)) }
                }
            }
            Timber.tag("dj").d("%s (%s/%s): %s — %s", d.picks.last().kind, d.mood.label, d.mode.label, first.artist, first.title)
            then(first.toDjItem(d))
            analyzeSeedHead(first.id)
            if (dj !== d) return@launch
            syncUpcomingDjQueue(d)
        }
    }

    /**
     * Si la primera del DJ aún no tiene análisis, el DJ elegiría la siguiente sin tempo ni tono (ronda app 1, 16/12:
     * TAKEDOWN → If The Sun Burns Out Tonight, 140 frente a 100 BPM, 2/5). Se espera a que el reproductor baje su
     * principio ([HEAD_BYTES], o entera si es más corta) y se analiza antes de elegir; como mucho
     * [SEED_ANALYSIS_WAIT_MS]. El análisis entero llega después, como siempre.
     */
    private suspend fun analyzeSeedHead(firstId: String) {
        if (analysisCache.tempoProfile(firstId) != null) return
        val key = keyOf(firstId)
        val started = SystemClock.elapsedRealtime()
        val metrics = withTimeoutOrNull(SEED_ANALYSIS_WAIT_MS) {
            while (true) {
                val (have, total) = audioAnalyzer.cachedHead(firstId, key)
                if (androidDjSeedHeadReady(have, total, app.downloads.has(firstId), HEAD_BYTES)) break
                delay(250L)
            }
            audioAnalyzer.analyzeIfCached(firstId, key)
        }
        val ms = SystemClock.elapsedRealtime() - started
        MixLog.i(
            if (metrics != null && analysisCache.tempoProfile(firstId) != null) {
                "DJ: la primera ($firstId) sin análisis: su principio (${metrics.analyzedMs / 1000} s) analizado en $ms ms " +
                    "(${"%.0f".format(metrics.bpm ?: 0.0)} BPM) antes de elegir la siguiente"
            } else {
                "DJ: la primera ($firstId) sin análisis y su principio no se pudo analizar en $ms ms: la siguiente, sin tempo"
            },
        )
    }

    /** Arranca el DJ usando [args] como semilla («Arrancar DJ desde aquí»). */
    private fun startDjFrom(args: Bundle): ListenableFuture<SessionResult> {
        val trackId = args.getString(EXTRA_DJ_TRACK_ID)?.takeIf { it.isNotBlank() }
            ?: return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_BAD_VALUE))
        val title = args.getString(EXTRA_DJ_TITLE).orEmpty()
        val artists = args.getStringArrayList(EXTRA_DJ_ARTISTS)?.filter { it.isNotBlank() }
            ?.ifEmpty { listOf(args.getString(EXTRA_DJ_ARTIST).orEmpty()) }
            ?: listOf(args.getString(EXTRA_DJ_ARTIST).orEmpty())
        val artistIds = args.getStringArrayList(EXTRA_DJ_ARTIST_IDS)?.map { it.ifEmpty { null } }.orEmpty()
        val artwork = args.getString(EXTRA_DJ_ARTWORK)?.ifBlank { null }
        val seconds = args.getInt(EXTRA_DJ_SECONDS, 0).takeIf { it > 0 }
        val modeToUse = args.getString(EXTRA_DJ_MODE)
            ?.let { DjMode.fromSessionName(it) }
            ?: djMode
        app.player.resetQueueOptions(inDj = true)
        djGenreName = app.player.djGenre.value
        djMode = modeToUse
        val seed = Track(
            id = trackId,
            title = title,
            artists = artists,
            artistIds = artistIds,
            artwork = artwork,
            seconds = seconds,
        )

        val done = SettableFuture.create<SessionResult>()
        stopRadio()
        list = false
        clearDjRuntime()
        djJob = scope.launch {
            val d = createDjInstance(modeToUse)
            val alreadyPlayingSeed = player.currentMediaItem?.mediaId == seed.id &&
                player.playbackState != Player.STATE_IDLE &&
                player.playbackState != Player.STATE_ENDED
            val first = withContext(djDispatcher) { d.startFrom(seed, playSeedFirst = true) } ?: run {
                done.set(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
                return@launch
            }
            dj = d
            djSessionPlayed.clear()
            djTracks[first.id] = first
            if (alreadyPlayingSeed) {
                val curIdx = player.currentMediaItemIndex
                val from = curIdx + 1
                if (from < player.mediaItemCount) player.removeMediaItems(from, player.mediaItemCount)
                // Mantiene sonando la pista actual sin corte; solo añade las etiquetas del DJ a su metadata.
                val cur = player.getMediaItemAt(curIdx)
                val extras = Bundle(cur.mediaMetadata.extras ?: Bundle.EMPTY).apply {
                    putString(DJ_KIND, d.picks.lastOrNull()?.kind?.name ?: Kind.FAMILIAR.name)
                    d.tandaOf(first.id)?.let { putString(DJ_TANDA, it) }
                    d.reasonOf(first.id)?.let { putString(DJ_REASON, it) }
                }
                val tagged = cur.buildUpon().setMediaMetadata(cur.mediaMetadata.buildUpon().setExtras(extras).build()).build()
                player.replaceMediaItem(curIdx, tagged)
                val dur = player.duration.takeIf { it > 0 } ?: tagged.mediaMetadata.durationMs ?: (seconds?.times(1000L) ?: 0L)
                if (modeToUse == DjMode.Adhd && dur > 0L) applyAdhdForCurrent(dur)
            } else {
                if (modeToUse == DjMode.Adhd) first.seconds?.let { secs ->
                    withTimeoutOrNull(FIRST_LYRICS_WAIT_MS) {
                        runCatching { app.lyrics.get(LyricsQuery(first.id, first.title, first.artist, null, secs * 1000L)) }
                    }
                }
                val item = first.toDjItem(d)
                val startPos = nextStartPositionFor(item)
                if (startPos > 0L) adhdIntroAppliedFor = first.id to 0
                player.setMediaItems(listOf(item), 0, startPos)
                player.prepare()
                requestPlayback(true)
            }
            done.set(SessionResult(SessionResult.RESULT_SUCCESS))
            analyzeSeedHead(first.id)
            if (dj !== d) return@launch
            syncUpcomingDjQueue(d)
        }
        return done
    }

    /** Anula el recorte ADHD solo para la canción que suena ahora («Oír esta entera»). */
    private fun playFullOnceForCurrent() {
        val d = dj ?: return
        val current = player.currentMediaItem ?: return
        if (!current.isDjItem) return
        d.playFullOnce(current.mediaId)
        adhdSegments.remove(current.mediaId)
        adhdCheckedSections.remove(current.mediaId)
        adhdExitTried.remove(current.mediaId)
        adhdMonitorJob?.cancel()
        MixLog.i("DJ ADHD: oír esta entera → ${current.mediaMetadata.title}")
        publishDjSessionExtras()
    }

    /** Veta un tema preparado en NextUp y lo sustituye por otro en cola y en la sesión. */
    private fun vetoUpcomingDj(trackId: String) {
        val d = dj ?: return
        djJob?.cancel()
        djJob = scope.launch {
            val picks = withContext(djDispatcher) { d.vetoNextUp(trackId, NEXT_UP_COUNT) }
            if (dj !== d) return@launch
            applyUpcomingQueueDiff(d, picks)
            publishDjSessionExtras()
            // Esta cancelación pudo cortar una revisión por tempo: si quedó pendiente, se atiende al acabar.
            if (djTempoPending) retuneDjTempo()
        }
    }

    /** Un future que se cumple con lo que devuelva [block], en el hilo principal. */
    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val f = SettableFuture.create<T>()
        scope.launch { runCatching { block() }.onSuccess { f.set(it) }.onFailure { f.setException(it) } }
        return f
    }

    private fun clearDjRuntime() {
        djJob?.cancel()
        djTempoRetry?.cancel()
        cancelShortlistPrefetch()
        duckJob?.cancel()
        adhdMonitorJob?.cancel()
        clearAdhdSegments()
        djTracks.clear()
        recentBridgeStyles.clear()
        committedMixPair = null
    }

    private fun stopDj() {
        clearDjRuntime()
        dj = null
        publishDjSessionExtras()
    }

    /** El género tuyo con ese nombre, de los ya conocidos (null: todo, o aún no se sabe). */
    private fun resolveGenre(name: String?): DjGenre? {
        val p = djProfile ?: return null
        return name?.let { n -> app.genres.top(p, max = 20).firstOrNull { it.name == n } }
    }

    /**
     * Quita lo que el DJ tenía puesto detrás de la que suena y pide otra (tras saltar el ambiente o cambiar de
     * género). Con [skipNow], pasa ya a ella; si no, sigue sonando la de ahora.
     */
    private fun replaceUpcomingDj(skipNow: Boolean) {
        val d = dj ?: return
        val from = player.currentMediaItemIndex + 1
        if (from < player.mediaItemCount) player.removeMediaItems(from, player.mediaItemCount)
        djJob?.cancel()
        publishDjSessionExtras()
        djJob = scope.launch {
            val t = withContext(djDispatcher) { d.next() } ?: run {
                publishDjSessionExtras()
                return@launch
            }
            if (dj !== d) return@launch
            djTracks[t.id] = t
            prefetchDjLyrics(t)
            val item = t.toDjItem(d)
            player.addMediaItem(item)
            if (skipNow) {
                val idx = player.mediaItemCount - 1
                val start = nextStartPositionFor(item)
                if (start > 0L) {
                    adhdIntroAppliedFor = item.mediaId to idx
                    player.seekTo(idx, start)
                } else player.seekToDefaultPosition(idx)
            }
            MixLog.i("DJ: ${if (skipNow) "ambiente saltado" else "género cambiado"} → ${d.tandaOf(t.id) ?: d.tanda} (${t.artist} — ${t.title})")
            syncUpcomingDjQueue(d)
        }
    }

    private fun playerNextId(): String? =
        if (player.hasNextMediaItem()) player.getMediaItemAt(player.nextMediaItemIndex).mediaId else null

    /**
     * Tras un cambio de mood o de género con la siguiente guardada por su puente ([Dj.lockBridge]): solo se rehace lo
     * de detrás, sin quitarla del reproductor (su descarga entera y su puente siguen). false si el DJ no la conservó
     * (no era suya o no había ninguna): entonces se rehace todo, como antes.
     */
    private fun refillBehindBridgedNext(d: Dj): Boolean {
        val nextId = playerNextId() ?: return false
        if (d.nextUp().firstOrNull()?.track?.id != nextId) return false
        djJob?.cancel()
        publishDjSessionExtras()
        MixLog.i("DJ: cambio de ambiente detrás de la siguiente ($nextId), que ya se prepara")
        djJob = scope.launch { if (dj === d) syncUpcomingDjQueue(d) }
        return true
    }

    /** Mantiene 2–3 próximos temas reales del DJ en cola ([NEXT_UP_COUNT]) sin adelantar el anchor activo. */
    private fun topUpDj() {
        val d = dj ?: return
        if (djJob?.isActive == true) return
        val ahead = player.mediaItemCount - player.currentMediaItemIndex - 1
        if (d.nextUp().size >= NEXT_UP_COUNT && ahead >= NEXT_UP_COUNT) {
            publishDjSessionExtras()
            return
        }
        djJob = scope.launch { syncUpcomingDjQueue(d) }
    }

    private suspend fun syncUpcomingDjQueue(d: Dj) {
        val queueIds = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        val currentIdx = player.currentMediaItemIndex
        val allowTempo = !(saver && connectivity.isActiveNetworkMetered)
        val playedSnapshot = HashSet(djSessionPlayed)
        // DJ Club: el selector compara las candidatas con el planificador, igual que el puente de verdad. Sin red también
        // (con Ahorro de datos y datos móviles solo cuenta lo ya analizado o descargado: no se baja nada para él).
        val club = d.mode == DjMode.Club
        val context = if (club) {
            DjSelectionContext(
                fadeMs = fadeMs,
                stems = stemSeparator.isAvailable && stemMixMode.allows(true),
                recentStyles = recentBridgeStyles.toList(),
            )
        } else null
        djTempoPending = false
        val picks = try {
            withContext(djDispatcher) {
                var prepared = d.prepareNextUp(NEXT_UP_COUNT)
                if (allowTempo || club) {
                    val clubProtected = if (context != null) {
                        d.selectionContext = context
                        // La siguiente del reproductor se baja entera para su puente: no se toca.
                        d.lockBridge(queueIds.getOrNull(currentIdx + 1))
                        androidDjClubProtected(queueIds, currentIdx, lookaheadPinnedId).also { p ->
                            djShortlist = d.selectionShortlist(p).map { it.id }
                        }
                    } else null
                    var swapped = false
                    for (round in 0..Dj.MAX_TEMPO_SWAPS) {
                        val protected = clubProtected ?: androidDjTempoProtected(queueIds, currentIdx, d.nextUp().map { it.track.id }, lookaheadPinnedId)
                        val swap = d.retuneUpcomingTempo(NEXT_UP_COUNT, protect = protected) { MixLog.i(it) } ?: break
                        MixLog.i(swap.describe())
                        swapped = true
                    }
                    if (swapped) prepared = d.nextUp()
                    // Tras un cambio, los huecos de detrás son otros: sus candidatas.
                    if (clubProtected != null && swapped) djShortlist = d.selectionShortlist(clubProtected).map { it.id }
                }
                // Seguro: nada que ya haya sonado en esta sesión del DJ vuelve a la cola.
                repeat(3) {
                    val again = prepared.firstOrNull { it.track.id in playedSnapshot } ?: return@repeat
                    MixLog.i("DJ: ${again.track.title} ya sonó en esta sesión, se cambia")
                    prepared = d.vetoNextUp(again.track.id, NEXT_UP_COUNT)
                }
                prepared.filter { it.track.id !in playedSnapshot }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Cortada a medias (otro cambio de la cola): la revisión sigue pendiente.
            djTempoPending = true
            throw e
        }
        if (dj !== d) return
        applyUpcomingQueueDiff(d, picks)
        publishDjSessionExtras()
        if (club) prefetchDjShortlist()
        lookaheadStems()
    }

    /**
     * DJ Club: baja el principio de una candidata del selector sin analizar y lo analiza, como [prefetch] con la cola;
     * al acabar se revisa otra vez (y se sigue con la siguiente). Siempre después de lo que va a sonar (la siguiente
     * entera y las cabeceras de la cola), una a la vez, con tope por canción ([androidDjShortlistBudget]).
     */
    private fun prefetchDjShortlist() {
        val d = dj ?: return
        if (d.mode != DjMode.Club) return
        scoutAhead(djShortlist, androidDjShortlistBudget(saver, connectivity.isActiveNetworkMetered), "DJ Club: candidata") { measured ->
            if (dj === d) {
                // La revisión compara la nueva y, al publicar, pide la siguiente candidata.
                if (measured) retuneDjTempo() else prefetchDjShortlist()
            }
        }
    }

    /**
     * Lista en aleatorio con todas las mezclas activadas: mide alguna de las que se pueden ordenar y que [prefetch] aún
     * no baja, con las mismas reglas que las candidatas del DJ Club y menos presupuesto ([androidListScoutBudget]).
     */
    private fun prefetchListAhead() {
        if (!listMixOrder) return
        val ahead = listMixUpcoming().drop(AHEAD).takeWhile { !it.fixed }.map { it.id }
        scoutAhead(ahead, androidListScoutBudget(saver, connectivity.isActiveNetworkMetered), "Lista: canción", inQueue = true) { measured ->
            if (measured) retuneListTempo() else prefetchListAhead()
        }
    }

    /** Baja el principio de una de [candidates] sin analizar, la analiza y avisa en el hilo principal ([onDone]: si se midió). */
    private fun scoutAhead(candidates: List<String>, budget: Int, label: String, inQueue: Boolean = false, onDone: (Boolean) -> Unit) {
        if (!player.isPlaying || shortlistJob?.isActive == true || crossfade.isPreparingBridge) return
        val currentId = player.currentMediaItem?.mediaId ?: return
        if (shortlistFor != currentId) {
            shortlistFor = currentId
            shortlistTried.clear()
            shortlistScouts = 0
        }
        val queued = if (inQueue) emptySet() else (0 until player.mediaItemCount).mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
        val target = androidDjShortlistTarget(
            shortlist = candidates,
            queued = queued,
            tried = shortlistTried,
            known = { id ->
                analysisCache.get(id)?.let { it.analysisVersion >= AudioMetrics.VERSION } ?: (analysisCache.tempoProfile(id) != null)
            },
            local = { app.downloads.has(it) },
            budgetLeft = budget - shortlistScouts,
        ) ?: return
        shortlistTried += target
        val local = app.downloads.has(target)
        if (!local) shortlistScouts++
        val before = listOfNotNull(wholeCurrentJob, wholeNextJob, prefetchJob)
        shortlistJob = scope.launch(Dispatchers.IO) {
            delay(PREFETCH_DELAY_MS)
            before.forEach { it.join() }
            if (!local) {
                val spec = runCatching {
                    resolve(DataSpec.Builder().setUri(target).setKey(target).setLength(HEAD_BYTES).build())
                }.onFailure { Timber.w(it, "%s: precarga de %s", label, target) }.getOrNull()
                if (!isActive) return@launch
                if (spec != null && spec.uri.toString() != target) {
                    val w = CacheWriter(headSource.createDataSource(), spec, null, null)
                    shortlistWriter = w
                    if (!isActive) {
                        w.cancel()
                        return@launch
                    }
                    runCatching { w.cache() }.onFailure { Timber.w(it, "%s: precarga de %s", label, target) }
                    if (shortlistWriter === w) shortlistWriter = null
                }
            }
            while (isActive && crossfade.isPreparingBridge) delay(500L)
            if (!isActive) return@launch
            val metrics = runCatching { audioAnalyzer.analyzeIfCached(target, keyOf(target)) }.getOrNull()
            if (metrics != null) MixLog.i("$label analizada por adelantado $target (${"%.0f".format(metrics.bpm ?: 0.0)} BPM)")
            // Con este trabajo ya acabado: lo que venga puede pedir la siguiente ([shortlistJob] activo no la dejaría).
            val self = coroutineContext[Job]
            scope.launch(Dispatchers.Main) {
                self?.join()
                onDone(metrics != null)
            }
        }
    }

    private fun pauseShortlistPrefetch() {
        shortlistJob?.cancel()
        shortlistWriter?.cancel()
        shortlistJob = null
        shortlistWriter = null
    }

    private fun cancelShortlistPrefetch() {
        pauseShortlistPrefetch()
        djShortlist = emptyList()
    }

    /** Conserva el prefijo preparado: solo se revisa la última, además de proteger el puente del reproductor. */
    private fun protectedDjIds(d: Dj): Set<String> {
        val at = player.currentMediaItemIndex
        return androidDjTempoProtected(
            (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId },
            at, d.nextUp().map { it.track.id }, lookaheadPinnedId,
        )
    }

    /** Revisa por tempo tras analizar una precargada; en red medida con ahorro de datos no precarga sustitutas. */
    private fun retuneDjTempo() {
        val d = dj ?: return
        if (saver && connectivity.isActiveNetworkMetered) return
        // La petición queda pendiente hasta que la atienda una revisión (cualquier [syncUpcomingDjQueue] la atiende).
        djTempoPending = true
        if (djJob?.isActive != true) {
            djJob = scope.launch { if (dj === d) syncUpcomingDjQueue(d) }
            return
        }
        // Otro cambio de la cola en marcha: se espera a que acabe (y a los que se encadenen) sin perder la petición.
        if (djTempoRetry?.isActive == true) return
        djTempoRetry = scope.launch {
            while (true) {
                val busy = djJob?.takeIf { it.isActive } ?: break
                busy.join()
            }
            // Mismo hilo (principal): entre el bucle y esto no puede empezar otro trabajo.
            if (djTempoPending && dj === d) djJob = scope.launch { if (dj === d) syncUpcomingDjQueue(d) }
        }
    }

    private fun applyUpcomingQueueDiff(d: Dj, picks: List<DjPickInfo>) {
        picks.forEach { p ->
            djTracks[p.track.id] = p.track
            prefetchDjLyrics(p.track)
        }
        val order = player.queueOrder()
        val current = order.indexOf(player.currentMediaItemIndex)
        if (current < 0) return
        val manual = order.drop(current + 1).map(player::getMediaItemAt).takeWhile { it.isManual }
        val manualIds = manual.mapTo(HashSet()) { it.mediaId }
        val upcoming = manual + picks.filter { it.track.id !in manualIds }.map { it.track.toDjItem(d) }
        replaceUpcomingItems(upcoming)
    }

    private fun replaceUpcomingItems(upcoming: List<MediaItem>) {
        val order = player.queueOrder()
        val base = order.indexOf(player.currentMediaItemIndex) + 1
        val existing = order.drop(base).map(player::getMediaItemAt)
        var common = 0
        val limit = min(existing.size, upcoming.size)
        while (common < limit && existing[common].mediaId == upcoming[common].mediaId && existing[common].isManual == upcoming[common].isManual) {
            common++
        }
        // Si ya coincide exactamente con los ítems en cola (p. ej. índice+1 intacto), no tocamos la precarga de ExoPlayer.
        if (common == upcoming.size && existing.size == upcoming.size) return
        if (player.shuffleModeEnabled) {
            editQueue(order, (base + common until order.size).toList(), base + common, upcoming.drop(common))
        } else {
            player.replaceMediaItems(base + common, player.mediaItemCount, upcoming.drop(common))
        }
    }

    private var lastShownMix: String? = null

    private fun publishDjSessionExtras() {
        if (!::session.isInitialized) return
        if (mixPublication.configure(MixUiConfiguration(smartMix, fadeMs, djMode.name))) {
            crossfade.invalidateMixUi()
        }
        val d = dj
        val current = player.currentMediaItem
        val nextItem = if (current != null && player.hasNextMediaItem()) {
            player.getMediaItemAt(player.nextMediaItemIndex)
        } else null
        val pairIds = if (current != null && nextItem != null) current.mediaId to nextItem.mediaId else null
        // Solo la mezcla de ESTA pareja. No se borra al cambiar de canción o de cola: el relevo no la vuelve a mandar
        // si no cambia (y el aviso «Preparando la mezcla» desaparecía hasta el siguiente cambio de estado).
        // El aviso de mezcla inteligente sigue el orden real de Media3, tambi?n en aleatorio.
        val mixAllowed = current != null && nextItem != null && player.repeatMode != Player.REPEAT_MODE_ONE && smartMix &&
            mixNext(player.currentMediaItemIndex, player.nextMediaItemIndex)
        val mix = publishedMixUi(pairIds, mixAllowed, mixPublication.latest)
        val shown = "${pairIds?.first}→${pairIds?.second} ${mix?.state?.id ?: "nada"} allowed=$mixAllowed mixing=$isMixing latest=${mixPublication.latest?.let { "${it.pair?.first}→${it.pair?.second} ${it.state.id}" }}"
        if (shown != lastShownMix) {
            lastShownMix = shown
            MixLog.i("cola muestra: $shown")
        }
        // Antes, sin mezcla publicada para esta pareja (p. ej. mientras suena el puente anterior) se calculaba aquí un
        // plan con el análisis a medias y se enseñaba su estilo como si estuviera decidido. Ahora: «Preparando» hasta
        // que el fundido la mira; solo el estilo de su plan.
        val resolvedStyle = mix?.style
        val extras = Bundle().apply {
            putString(SESSION_RADIO_SEED, radio?.seed)
            putIntArray(SESSION_MANUAL_QUEUE, manualQueueState)
            val tanda = if (d != null && current != null && current.isDjItem) {
                d.tandaOf(current.mediaId) ?: current.mediaMetadata.extras?.getString(DJ_TANDA)
            } else null
            if (tanda != null) putString(SESSION_DJ_TANDA, tanda)
            val fullOnce = d != null && current != null && current.isDjItem && d.isFullOnce(current.mediaId)
            putBoolean(SESSION_DJ_FULL_ONCE, fullOnce)
            val nextUpJson = if (d != null) DjSessionCodec.encodeNextUp(d.nextUp()) else "[]"
            putString(SESSION_DJ_NEXT_UP, nextUpJson)
            putBoolean(SESSION_DJ_MIXING, isMixing)
            putLong(SESSION_DJ_MIX_START_MS, mix?.startMs ?: -1L)
            putLong(SESSION_DJ_MIX_SWITCH_MS, mix?.switchMs ?: -1L)
            mix?.state?.let { putString(SESSION_DJ_MIX_STATE, it.id) }
            if (resolvedStyle != null) putString(SESSION_DJ_NEXT_STYLE, resolvedStyle.id)
            mix?.styleLabel?.let { putString(SESSION_DJ_MIX_LABEL, it) }
        }
        session.setSessionExtras(extras)
        val inDj = d != null && current != null && current.isDjItem
        val tandaNow = if (inDj && current != null) {
            d?.tandaOf(current.mediaId) ?: current.mediaMetadata.extras?.getString(DJ_TANDA)
        } else null
        val qTitle = CarSessionControls.queueTitle(inDj, djMode, tandaNow, radio != null)
        if (qTitle != lastCarQueueTitle) {
            lastCarQueueTitle = qTitle
            player.playlistMetadata = androidx.media3.common.MediaMetadata.Builder().setTitle(qTitle).build()
        }
        showLike()
    }

    private fun Track.toDjItem(d: Dj): MediaItem {
        val item = toSong().toMediaItem()
        val kind = d.picks.lastOrNull { it.track.id == id }?.kind?.name ?: Kind.FAMILIAR.name
        val tandaLabel = d.tandaOf(id) ?: d.tanda
        val reason = d.reasonOf(id)
        val extras = Bundle(item.mediaMetadata.extras ?: Bundle.EMPTY).apply {
            putString(DJ_KIND, kind)
            tandaLabel?.let { putString(DJ_TANDA, it) }
            reason?.let { putString(DJ_REASON, it) }
        }
        return item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build()).build()
    }

    private fun DjPickInfo.toDjItem(d: Dj): MediaItem {
        val item = track.toSong().toMediaItem()
        val tandaLabel = tanda ?: d.tandaOf(track.id)
        val extras = Bundle(item.mediaMetadata.extras ?: Bundle.EMPTY).apply {
            putString(DJ_KIND, kind.name)
            tandaLabel?.let { putString(DJ_TANDA, it) }
            putString(DJ_REASON, reason)
        }
        return item.buildUpon().setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build()).build()
    }

    private fun flushPlayMs(): Long {
        if (playStartedAtMs > 0L) {
            playAccumMs += (SystemClock.elapsedRealtime() - playStartedAtMs).coerceAtLeast(0L)
            playStartedAtMs = 0L
        }
        return playAccumMs
    }

    private fun resetPlayClock() {
        playAccumMs = 0L
        playStartedAtMs = if (player.isPlaying) SystemClock.elapsedRealtime() else 0L
    }

    /** Lo que se oyó de [item] antes de pasar a otra: al diario (de lo que aprende el DJ) y, si es suya, al DJ. */
    private fun logPlay(item: MediaItem, posMs: Long, accumMs: Long = 0L) {
        val dur = durations[item.mediaId] ?: item.mediaMetadata.durationMs ?: 0L
        val seg = adhdSegments[item.mediaId]
        val listenedMs = AdhdPlayback.effectiveListenedMs(posMs, accumMs, seg)
        val kind = item.mediaMetadata.extras?.getString(DJ_KIND)?.let { k -> Kind.entries.firstOrNull { it.name == k } }
        if (kind == null && listenedMs < 1_000) return
        val h = item.toHeard()
        val play = Play(h.id, h.title, h.artist, h.artistId, System.currentTimeMillis(), listenedMs, dur, kind)
        scope.launch(Dispatchers.IO) { app.plays.add(play) }
        if (kind != null) dj?.heard(item.mediaId, listenedMs, dur)
        if (item.isAuto) auto?.heard(item.mediaId, h.artist, listenedMs, dur)
    }

    private fun remember(vararg keys: String) {
        for (k in keys) {
            recent.remove(k)
            recent.addLast(k)
        }
        while (recent.size > RECENT) recent.removeFirst()
    }

    private fun sameSong(title: String, artist: String) = "~" + songKey(title, artist)

    private var lyricsJob: Job? = null
    private var lyricsFor: String? = null

    /**
     * La letra de la que suena, pedida ya (con la duración, que hace falta para no equivocarse de versión): abrirla
     * luego es al momento. Tras un par de segundos, para no gastar el cupo de lyricsplus pasando canciones.
     */
    private fun fetchLyrics() {
        val item = player.currentMediaItem ?: return
        if (item.mediaId == lyricsFor) return
        lyricsFor = item.mediaId
        lyricsJob?.cancel()
        val m = item.mediaMetadata
        val q = LyricsQuery(item.mediaId, m.title?.toString().orEmpty(), m.artist?.toString().orEmpty(), m.albumTitle?.toString(),
            player.duration.takeIf { it > 0 } ?: m.durationMs ?: 0L)
        lyricsJob = scope.launch {
            delay(if (dj != null) 450L else LYRICS_DELAY_MS)
            // En DJ/smartMix adelantamos la letra de las siguientes para planificar `LyricLoopCut` y huecos de voz a tiempo.
            if (smartMix || dj != null) {
                val cur = player.currentMediaItemIndex
                for (offset in 1..2) {
                    val idx = cur + offset
                    if (idx >= player.mediaItemCount) break
                    val ahead = player.getMediaItemAt(idx)
                    val am = ahead.mediaMetadata
                    val dur = am.durationMs ?: djTracks[ahead.mediaId]?.seconds?.let { it * 1000L } ?: timelineDurationOf(ahead.mediaId)
                    if (dur != null && dur > 0L && app.lyrics.peek(ahead.mediaId) == null) {
                        runCatching {
                            app.lyrics.get(LyricsQuery(ahead.mediaId, am.title?.toString().orEmpty(), am.artist?.toString().orEmpty(), am.albumTitle?.toString(), dur))
                        }
                    }
                }
            }
            val l = runCatching { app.lyrics.get(q) }.getOrNull()?.lyrics
            if (l is Lyrics.Synced && LyricsSource.needsRomanization(l.lines)) runCatching { app.lyrics.romanized(q.id, l) }
            if (l is Lyrics.Plain) runCatching { app.lyrics.refreshPlain(q) }
        }
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.mediaId ?: return
            retries.keys.retainAll(setOf(id))
            // Lo que ya no suena ni va a sonar justo después vuelve a decidir su calidad la próxima vez.
            playingIndex = player.currentMediaItemIndex
            val activeIds = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
            // Lo que ya no está en la cola vuelve a decidir su calidad la próxima vez; lo que sigue en ella, no (puede
            // estar a medio cargar).
            tiers.keys.retainAll(activeIds)
            djTracks.keys.retainAll(activeIds)
            adhdSegments.keys.retainAll(activeIds)
            adhdCheckedSections.keys.retainAll(activeIds)
            adhdExitTried.keys.retainAll(setOf(id))
            stallJob?.cancel()
            if (player.playbackState == Player.STATE_BUFFERING) watchStart()
            durations.keys.retainAll(setOf(id) + activeIds)
            remember(id, sameSong(mediaItem.mediaMetadata.title?.toString().orEmpty(), mediaItem.mediaMetadata.artist?.toString().orEmpty()))
            resetPlayClock()
            currentTrackAlreadyLiked = id in liked
            val knownDur = player.duration.takeIf { it > 0 } ?: mediaItem.mediaMetadata.durationMs ?: 0L
            finalizeLiveAudioAnalysis(id, knownDur)
            if (!crossfade.handingOver && duckJob?.isActive != true) {
                fadeIn = 1f
            }
            applyLoudness()
            val d = dj
            // La nueva siguiente empieza a bajarse entera para su puente: el selector del Club ya no la cambia, ni
            // aunque una revisión empezada antes del cambio siga en marcha.
            if (d != null && player.hasNextMediaItem()) d.lockBridge(player.getMediaItemAt(player.nextMediaItemIndex).mediaId)
            if (d != null && mediaItem.isDjItem) {
                djSessionPlayed += id
                if (djMode == DjMode.Adhd && knownDur > 0L) {
                    applyAdhdForCurrent(knownDur)
                } else {
                    adhdMonitorJob?.cancel()
                }
                val consumed = d.consumeUpcomingThrough(id)
                if (consumed != null) {
                    djJob?.cancel()
                    djJob = scope.launch {
                        if (dj === d) syncUpcomingDjQueue(d)
                    }
                } else {
                    topUpDj()
                }
            } else {
                adhdMonitorJob?.cancel()
            }
            publishDjSessionExtras()
            val nextIdNow = player.nextMediaItemIndex
                .takeIf { it in 0 until player.mediaItemCount && it != player.currentMediaItemIndex }
                ?.let { player.getMediaItemAt(it).mediaId }
            cancelIrrelevantTrackAnalyses(setOfNotNull(id, nextIdNow))
            if (lookaheadJob?.isActive == true && lookaheadPair != (id to nextIdNow)) {
                cancelLookahead("cambió a $id")
            }
            maintainQueue()
            autoplay()
            prefetch()
            historyCounted = false
            countInHistory(id)
            showLike()
            scope.launch(Dispatchers.IO) { prefs.addHeard(mediaItem.toHeard()) }
            saveResume()
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            openAudioEffectSession(audioSessionId)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) app.idleWork.resumeRequested()
            if (!playWhenReady && transportFade.requestedPlaying == true) transportFade.reset()
            if (playWhenReady && preserveTransferredQueue) {preserveTransferredQueue=false;autoplay()}
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            app.idleWork.playing(isPlaying)
            analysisWatch?.cancel()
            analysisWatch = if (isPlaying) watchAnalysisWhilePlaying() else null
            if (isPlaying) {
                openAudioEffectSession(player.audioSessionId)
                if (playStartedAtMs == 0L) playStartedAtMs = SystemClock.elapsedRealtime()
                player.currentMediaItem?.mediaId?.let(::countInHistory)
                prefetch()
                if (dj?.mode == DjMode.Club && djShortlist.isNotEmpty()) prefetchDjShortlist()
            } else {
                saveResume()
                flushPlayMs()
                historyJob?.cancel()
                prefetchJob?.cancel()
                writer?.cancel()
                cancelWholeCurrent()
                cancelWholeNext()
                pauseShortlistPrefetch()
            }
        }

        override fun onPlayerError(error: PlaybackException) = recover(error)

        override fun onRepeatModeChanged(repeatMode: Int) {
            if (repeatMode == Player.REPEAT_MODE_OFF) autoplay() else dropAutoplay()
            publishDjSessionExtras()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            keepQueueOnShuffleChange(shuffleModeEnabled)
            maintainQueue()
            prefetch()
            publishDjSessionExtras()
        }

        // Quitar o mover canciones de la cola cambia el índice de la que suena sin pasar a otra.
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            playingIndex = player.currentMediaItemIndex
            publishLevels()
            prefetch()
            publishDjSessionExtras()
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) maintainQueue()
        }

        override fun onPlaybackStateChanged(state: Int) {
            val item = player.currentMediaItem ?: return
            val id = item.mediaId
            if (state == Player.STATE_BUFFERING && player.currentPosition <= STARTED_MS) watchStart() else if (state != Player.STATE_BUFFERING) stallJob?.cancel()
            if (state == Player.STATE_READY && player.duration > 0) {
                durations[id] = player.duration
                finalizeLiveAudioAnalysis(id, player.duration)
                if ((smartMix || dj != null || fadeMs > 0L) && analysisCache.get(id)?.isCurrentWhole != true) {
                    launchTrackAnalysis(id, keyOf(id)) { analyzed ->
                        if (analyzed != null) {
                            if (analyzed.coversWholeSong && liveTrackId == id) AudioLevels.wantLiveChunks = false
                            if (player.currentMediaItem?.mediaId == id) applyLoudness()
                            publishDjSessionExtras()
                            if (analyzed.coversWholeSong) crossfade.notifyTrackDataReady()
                        }
                    }
                }
                if (dj != null && djMode == DjMode.Adhd && item.isDjItem) {
                    applyAdhdForCurrent(player.duration)
                }
                publishDjSessionExtras()
                fetchLyrics()
            }
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            val item = old.mediaItem ?: return
            // Moverse dentro de la misma no es dejarla; volver a empezarla sola (repetir una), sí. Cambiarla por ella
            // misma en baja ([watchStart]) tampoco.
            if (item.mediaId == new.mediaItem?.mediaId && reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                if (dj != null && djMode == DjMode.Adhd && item.isDjItem && reason == Player.DISCONTINUITY_REASON_SEEK) {
                    adhdSegments[item.mediaId]?.let { seg ->
                        if (new.positionMs >= seg.endMs + 1_000L) adhdMonitorJob?.cancel()
                    }
                }
                return
            }
            val accum = flushPlayMs()
            logPlay(item, old.positionMs, accum)
            resetPlayClock()
        }
    }

    private val callback = object : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?) =
            Futures.immediateFuture(LibraryResult.ofItem(library.root(), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ) = future {
            val all = library.children(parentId)
            val from = (page * pageSize).coerceAtMost(all.size)
            LibraryResult.ofItemList(all.subList(from, (from + pageSize).coerceAtMost(all.size)), params)
        }

        override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String) = future {
            val item = library.expand(MediaItem.Builder().setMediaId(mediaId).build())?.let { (items, at) -> items[at] }
            if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }

        override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?) = future {
            found = query to library.search(query)
            session.notifySearchResultChanged(browser, query, found.second.size, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ) = future {
            val all = if (found.first == query) found.second else library.search(query)
            val from = (page * pageSize).coerceAtMost(all.size)
            LibraryResult.ofItemList(all.subList(from, (from + pageSize).coerceAtMost(all.size)), params)
        }

        // La app propia recibe todos los comandos internos; Android Auto y controladores externos solo reciben los
        // controles limpios de reproducción y coche (sin «Poner en cola» ni acciones internas sin sentido al volante).
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val isLocalApp = controller.packageName == packageName
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(LIKE)
                .add(DJ_SKIP_CMD)
                .add(DJ_FULL_ONCE_CMD)
                .add(CAR_SHUFFLE_CMD)
                .add(CAR_REPEAT_CMD)
                .add(CAR_DJ_FROM_CURRENT_CMD)
                .apply {
                    if (isLocalApp) {
                        add(DJ)
                        add(DJ_MOOD_CMD)
                        add(DJ_MODE_CMD)
                        add(DJ_REACT_CMD)
                        add(DJ_GENRE_CMD)
                        add(DJ_VETO_CMD)
                        add(DJ_START_FROM_CMD)
                        add(MANUAL_QUEUE_CMD)
                        add(MOVE_SHUFFLED_CMD)
                        add(RESTORE_QUEUE_CMD)
                    }
                }
                .build()
            if (CarSessionControls.isAndroidAuto(controller.packageName)) {
                carControllers += controller
                updateQuality()
                // Después de aceptar la conexión: los botones del coche no son los de la notificación.
                scope.launch(Dispatchers.Main) { showLike() }
            }
            val builder = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
            if (!isLocalApp) {
                builder.setAvailablePlayerCommands(
                    MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                        .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                        .build(),
                )
            }
            return builder.build()
        }

        override fun onDisconnected(session: MediaSession, controller: MediaSession.ControllerInfo) {
            if (carControllers.remove(controller)) { updateQuality(); showLike() }
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            return when (customCommand.customAction) {
                MANUAL_QUEUE_CMD.customAction -> {
                    val item = args.getBundle(EXTRA_QUEUE_SONG)?.let(MediaItem::fromBundle)
                    if (item == null || item.mediaId.isBlank()) {
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_BAD_VALUE))
                    } else {
                        insertManually(item, args.getBoolean(EXTRA_QUEUE_NEXT))
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                }
                MOVE_SHUFFLED_CMD.customAction -> {
                    val order = player.queueOrder().toMutableList()
                    val from = args.getInt("from", -1)
                    val to = args.getInt("to", -1)
                    val current = order.indexOf(player.currentMediaItemIndex)
                    if (!player.shuffleModeEnabled || from !in order.indices || to !in order.indices || from == current) {
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_BAD_VALUE))
                    }
                    if (radio != null && from > current && to <= current) {
                        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_BAD_VALUE))
                    }
                    order.add(to, order.removeAt(from))
                    setShuffleQueueOrder(order.toIntArray())
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                RESTORE_QUEUE_CMD.customAction -> {
                    val item = args.getBundle(EXTRA_QUEUE_SONG)?.let(MediaItem::fromBundle)
                    val restored = item != null && item.mediaId.isNotBlank() && restoreToQueue(item, QueueSpot.from(args))
                    Futures.immediateFuture(SessionResult(if (restored) SessionResult.RESULT_SUCCESS else SessionResult.RESULT_ERROR_BAD_VALUE))
                }
                DJ.customAction -> {
                    val requestedMode = args.getString(EXTRA_DJ_MODE)?.let { DjMode.fromSessionName(it) }
                    startDj(requestedMode)
                }
                DJ_START_FROM_CMD.customAction -> startDjFrom(args)
                DJ_MOOD_CMD.customAction -> {
                    val mood = args.getString(EXTRA_DJ_MOOD)?.let { name -> DjMood.entries.firstOrNull { it.name == name } }
                    if (mood != null) {
                        djMood = mood
                        dj?.let { d ->
                            // La siguiente se baja entera para su puente: se queda y el mood nuevo empieza detrás.
                            d.lockBridge(playerNextId())
                            d.setMood(mood)
                            if (!refillBehindBridgedNext(d)) replaceUpcomingDj(skipNow = false)
                        }
                    }
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                DJ_MODE_CMD.customAction -> {
                    val mode = args.getString(EXTRA_DJ_MODE)?.let { DjMode.fromSessionName(it) }
                    if (mode != null) updateDjMode(mode)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                DJ_GENRE_CMD.customAction -> {
                    val name = args.getString(EXTRA_DJ_GENRE)?.ifEmpty { null }
                    djGenreName = name
                    dj?.let { d ->
                        // Lo que ya estaba puesto era del género de antes: cambia todo menos la siguiente, que se baja
                        // entera para su puente (un puente en curso no se invalida).
                        d.lockBridge(playerNextId())
                        d.setGenre(resolveGenre(name))
                        if (!refillBehindBridgedNext(d)) replaceUpcomingDj(skipNow = false)
                    }
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                DJ_SKIP_CMD.customAction -> {
                    dj?.let { d ->
                        d.skipTanda()
                        replaceUpcomingDj(skipNow = true)
                    }
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                DJ_FULL_ONCE_CMD.customAction -> {
                    playFullOnceForCurrent()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                DJ_VETO_CMD.customAction -> {
                    val id = args.getString(EXTRA_DJ_TRACK_ID)
                    if (!id.isNullOrEmpty()) vetoUpcomingDj(id)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                DJ_REACT_CMD.customAction -> {
                    val id = args.getString(EXTRA_DJ_TRACK_ID)
                    val reaction = args.getString(EXTRA_DJ_REACTION)?.let { name -> DjReaction.entries.firstOrNull { it.name == name } }
                    if (!id.isNullOrEmpty() && reaction != null) {
                        dj?.react(id, reaction)
                    }
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                LIKE.customAction -> {
                    toggleLike()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CAR_SHUFFLE_CMD.customAction -> {
                    if (dj == null) player.shuffleModeEnabled = !player.shuffleModeEnabled
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CAR_REPEAT_CMD.customAction -> {
                    if (dj == null) player.repeatMode = CarSessionControls.nextRepeatMode(player.repeatMode)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CAR_DJ_FROM_CURRENT_CMD.customAction -> {
                    val cur = player.currentMediaItem
                    if (cur == null || cur.mediaId.isBlank()) {
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_BAD_VALUE))
                    } else {
                        val meta = cur.mediaMetadata
                        val seedArgs = Bundle().apply {
                            putString(EXTRA_DJ_TRACK_ID, cur.mediaId)
                            putString(EXTRA_DJ_TITLE, meta.title?.toString().orEmpty())
                            putString(EXTRA_DJ_ARTIST, meta.artist?.toString().orEmpty())
                            meta.artworkUri?.toString()?.let { putString(EXTRA_DJ_ARTWORK, it) }
                            val dur = player.duration.takeIf { it > 0L } ?: meta.durationMs ?: 0L
                            if (dur > 0L) putInt(EXTRA_DJ_SECONDS, (dur / 1000L).toInt())
                        }
                        startDjFrom(seedArgs)
                    }
                }
                else -> super.onCustomCommand(session, controller, customCommand, args)
            }
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = resumeLast(isForPlayback)

        // Los MediaItem que llegan de un controlador pierden la URI por el camino. Los de Android Auto pueden venir
        // de una lista (id «in|lista|canción») o ser una búsqueda por voz (sin id, con lo dicho).
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = future {
            mediaItems.map { it.withOriginalArtwork() }.flatMapTo(ArrayList()) { item -> resolve(item).map { it.withPlaybackUri() } }
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            @Suppress("NAME_SHADOWING") val mediaItems = mediaItems.map { it.withOriginalArtwork() }
            appList = controller.packageName == packageName
            app.player.resetQueueOptions(inDj = false)
            val request = mediaItems.firstOrNull()?.requestMetadata?.extras
            if (request?.getBoolean("oto_exact_transfer") == true) {
                stopDj()
                stopRadio()
                player.shuffleModeEnabled = false
                val seed = request.getString(SESSION_RADIO_SEED)
                if (seed != null) startRadio(seed)
                list = seed == null
                preserveTransferredQueue = true
                return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(mediaItems.map { it.withPlaybackUri() },startIndex,startPositionMs))
            }
            preserveTransferredQueue = false
            val one = mediaItems.singleOrNull()
            // Desde Android Auto: el DJ, una canción de una lista (suena la lista desde ella) o lo pedido por voz.
            val djAsk = one?.let { Library.djRequest(it.mediaId) }
            if (djAsk != null) {
                val (mode, genreName) = djAsk
                // Lo elegido en el coche queda elegido también en la app.
                djGenreName = genreName
                djMode = mode
                scope.launch { prefs.setDjGenre(genreName); prefs.setDjMode(mode) }
                return startDjForController(mode)
            }
            if (one != null && (Library.listAction(one.mediaId) != null || Library.inList(one.mediaId) != null || one.mediaId.isEmpty())) return future {
                val expanded = library.expand(one)
                if (expanded != null) {
                    stopDj(); stopRadio()
                    list = true
                    val action = Library.listAction(one.mediaId)
                    if (action != null) player.shuffleModeEnabled = action.second
                    autoplay()
                    val start = if (action?.second == true) expanded.first.indices.random() else expanded.second
                    MediaSession.MediaItemsWithStartPosition(expanded.first.map { it.withPlaybackUri() }, start, 0)
                } else {
                    if (Library.listAction(one.mediaId) != null) return@future MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)
                    val found = resolve(one).map { it.withPlaybackUri() }
                    stopDj()
                    list = false
                    player.repeatMode = Player.REPEAT_MODE_OFF
                    found.firstOrNull()?.let { startRadio(it.mediaId) }
                    MediaSession.MediaItemsWithStartPosition(found, 0, 0)
                }
            }
            val items = mediaItems.map { it.withPlaybackUri() }
            // Poner una sola canción es pedir su radio detrás; una lista (álbum, playlist) suena tal cual.
            // Se lanza después de que la sesión aplique la cola nueva.
            stopDj()
            list = items.size > 1
            // Una lista corta puede acabarse enseguida: se mira ya si toca seguir con parecidas.
            if (items.size == 1) startRadio(items[0].mediaId) else { stopRadio(); scope.launch(Dispatchers.Main) { autoplay() } }
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(items, startIndex, startPositionMs))
        }
    }

    /** Empieza el DJ en [mode] y da la primera canción a quien lo pidió (Android Auto, retomar). */
    private fun startDjForController(mode: DjMode): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val f = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        firstOfDj(mode) { first ->
            if (first == null) f.setException(IllegalStateException("El DJ no tiene de dónde sacar"))
            else {
                val startPos = nextStartPositionFor(first)
                if (startPos > 0L) adhdIntroAppliedFor = first.mediaId to 0
                f.set(MediaSession.MediaItemsWithStartPosition(listOf(first), 0, startPos))
            }
        }
        return f
    }

    /**
     * Retomar con la app cerrada (el coche al conectarse, Play en unos cascos, los controles del sistema): lo último que
     * sonaba, por donde iba. Si era el DJ, vuelve a empezar en el mismo modo y género. Con [forPlayback] en false solo
     * se pide qué enseñar: no se arranca nada.
     */
    private fun resumeLast(forPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val f = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        scope.launch {
            runCatching {
                val saved = withContext(Dispatchers.IO) { PlaybackResume.read(resumeFile) }
                val mode = saved?.djMode
                if (saved != null && mode != null && forPlayback) {
                    djGenreName = saved.djGenre
                    djMode = mode
                    f.setFuture(startDjForController(mode))
                } else {
                    f.set(resumeItems(saved ?: throw UnsupportedOperationException("No hay nada que retomar"), forPlayback))
                }
            }.onFailure { f.setException(it) }
        }
        return f
    }

    private fun resumeItems(saved: ResumeState, forPlayback: Boolean): MediaSession.MediaItemsWithStartPosition {
        val mode = saved.djMode
        val items = saved.songs.map { it.toSong().toMediaItem().withPlaybackUri() }
        if (items.isEmpty()) throw UnsupportedOperationException("No hay nada que retomar")
        if (forPlayback) {
            stopDj()
            stopRadio()
            player.shuffleModeEnabled = saved.shuffle
            player.repeatMode = saved.repeatMode
            val seed = saved.radioSeed
            if (seed != null) {
                list = false
                startRadio(seed)
            } else {
                list = items.size > 1
                scope.launch(Dispatchers.Main) { autoplay() }
            }
        }
        return MediaSession.MediaItemsWithStartPosition(items, saved.index, if (mode != null) 0L else saved.positionMs)
    }

    /** Lo que viene del coche trae la carátula de [CarArtworkProvider]: al sonar, la de siempre. */
    private fun MediaItem.withOriginalArtwork(): MediaItem {
        val original = CarArtworkProvider.originalUrl(this@PlaybackService, mediaMetadata.artworkUri) ?: return this
        return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setArtworkUri(android.net.Uri.parse(original)).build()).build()
    }

    /** Lo que de verdad suena por [item]: la canción de una lista, la primera que encuentre lo dicho por voz, o él mismo. */
    private suspend fun resolve(item: MediaItem): List<MediaItem> {
        Library.inList(item.mediaId)?.let { (_, song) -> return library.expand(item)?.let { (l, at) -> listOf(l[at]) } ?: listOf(item.buildUpon().setMediaId(song).build()) }
        if (item.mediaId.isNotEmpty()) return listOf(item)
        val q = item.requestMetadata.searchQuery ?: return emptyList()
        return library.search(q).take(1)
    }

    private class ResolveException(id: String, cause: Throwable) : IOException("No se pudo resolver $id: ${cause.message}", cause) {
        val network = generateSequence(cause) { it.cause }.any { it is IOException && it !is ResolveException }
    }

    /** Para [PatientErrorPolicy]: lo que se arregla esperando a que vuelva la cobertura. */
    private fun isConnectionLost(e: IOException): Boolean =
        generateSequence<Throwable>(e) { it.cause }.firstNotNullOfOrNull { (it as? ResolveException)?.network } ?: e.isConnectionFailure()

    private fun PlaybackException.isNetwork(): Boolean =
        errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            generateSequence<Throwable>(this) { it.cause }.any { it is ResolveException && it.network }

    private companion object {
        const val MAX_RETRIES = 3
        const val ANALYSIS_WATCH_MS = 5_000L
        const val RADIO_AHEAD = 2
        const val RADIO_PAGES = 3
        const val RADIO_RETRY_MS = 8_000L
        const val RECENT = 400
        const val HEARD_MS = 30_000L
        const val STALL_MS = 6_000L
        const val STARTED_MS = 1_000L
        const val SAME_DURATION_MS = 3_000L
        const val SKIP_TOLERANCE_MS = 1_500L
        const val DUCK_MS = 400L
        const val FIRST_LYRICS_WAIT_MS = 2_500L
        /** Lo que se espera, al arrancar el DJ, al principio de la primera para elegir la siguiente con su tempo. */
        const val SEED_ANALYSIS_WAIT_MS = 15_000L
        const val AHEAD = 3
        const val NEXT_UP_COUNT = 3
        const val PREFETCH_DELAY_MS = 4_000L
        /** Debounce breve para descargar y analizar A y B al arrancar o tras skips seguidos. */
        const val WHOLE_TRACK_DEBOUNCE_MS = 900L
        /** Stems adelantados que no pudieron empezar (falta un análisis o un tramo): otro intento pasado este rato. */
        const val LOOKAHEAD_RETRY_MS = 20_000L
        /** Plazo de la separación adelantada: hay una canción entera por delante; solo evita que se quede colgada. */
        const val LOOKAHEAD_STEMS_TIMEOUT_MS = 600_000L
        const val LYRICS_DELAY_MS = 2_000L
        const val MIN_GAIN = 0.15f
        const val TARGET_RMS_DB = -14.0
        const val MIN_LIVE_CHUNKS = 1_500
        const val MAX_LIVE_CHUNKS = 8_192
        // Un trozo ([ChunkedDataSource]): casi un minuto en alta, de sobra para que empiece al momento.
        const val HEAD_BYTES = ChunkedDataSource.CHUNK_BYTES
        const val DJ_KIND = "oto_dj"
        val LIKE = SessionCommand("io.github.iaguito22.oto.LIKE", Bundle.EMPTY)
        val DJ = SessionCommand(DJ_COMMAND, Bundle.EMPTY)
        val DJ_MOOD_CMD = SessionCommand(DJ_MOOD_COMMAND, Bundle.EMPTY)
        val DJ_MODE_CMD = SessionCommand(DJ_MODE_COMMAND, Bundle.EMPTY)
        val DJ_REACT_CMD = SessionCommand(DJ_REACT_COMMAND, Bundle.EMPTY)
        val DJ_GENRE_CMD = SessionCommand(DJ_GENRE_COMMAND, Bundle.EMPTY)
        val DJ_SKIP_CMD = SessionCommand(DJ_SKIP_COMMAND, Bundle.EMPTY)
        val DJ_FULL_ONCE_CMD = SessionCommand(DJ_FULL_ONCE_COMMAND, Bundle.EMPTY)
        val DJ_VETO_CMD = SessionCommand(DJ_VETO_COMMAND, Bundle.EMPTY)
        val DJ_START_FROM_CMD = SessionCommand(DJ_START_FROM_COMMAND, Bundle.EMPTY)
    }
}

internal val MANUAL_QUEUE_CMD = SessionCommand("io.github.iaguito22.oto.MANUAL_QUEUE", Bundle.EMPTY)
internal const val EXTRA_QUEUE_SONG = "oto_queue_song"
internal const val EXTRA_QUEUE_NEXT = "oto_queue_next"

/** Lo que pide la interfaz para arrancar el DJ. */
const val DJ_COMMAND = "io.github.iaguito22.oto.DJ"
const val DJ_MOOD_COMMAND = "io.github.iaguito22.oto.DJ_MOOD"
const val DJ_GENRE_COMMAND = "io.github.iaguito22.oto.DJ_GENRE"
const val DJ_SKIP_COMMAND = "io.github.iaguito22.oto.DJ_SKIP"
const val DJ_FULL_ONCE_COMMAND = "io.github.iaguito22.oto.DJ_FULL_ONCE"
const val DJ_VETO_COMMAND = "io.github.iaguito22.oto.DJ_VETO"
const val DJ_START_FROM_COMMAND = "io.github.iaguito22.oto.DJ_START_FROM"
const val EXTRA_DJ_GENRE = "genre"
/** En los extras de cada canción del DJ: la tanda que pinchaba al ponerla (ver [io.github.iaguito22.oto.dj.Dj.tanda]). */
const val DJ_TANDA = "oto_dj_tanda"
const val DJ_REASON = "oto_dj_reason"
internal val RESTORE_QUEUE_CMD = SessionCommand("io.github.iaguito22.oto.RESTORE_QUEUE", Bundle.EMPTY)
internal val MOVE_SHUFFLED_CMD = SessionCommand("io.github.iaguito22.oto.MOVE_SHUFFLED", Bundle.EMPTY)
internal const val SESSION_MANUAL_QUEUE = "oto_session_manual_queue"
internal const val SESSION_RADIO_SEED = "oto_session_radio_seed"
const val SESSION_DJ_TANDA = "oto_session_dj_tanda"
const val SESSION_DJ_FULL_ONCE = "oto_session_dj_full_once"
const val SESSION_DJ_NEXT_UP = "oto_session_dj_next_up"
const val SESSION_DJ_MIXING = "oto_session_dj_mixing"
const val SESSION_DJ_MIX_START_MS = "oto_session_dj_mix_start_ms"
const val SESSION_DJ_MIX_SWITCH_MS = "oto_session_dj_mix_switch_ms"
const val SESSION_DJ_MIX_STATE = "oto_session_dj_mix_state"
const val SESSION_DJ_NEXT_STYLE = "oto_session_dj_next_style"
const val SESSION_DJ_MIX_LABEL = "oto_session_dj_mix_label"
const val DJ_MODE_COMMAND = "io.github.iaguito22.oto.DJ_MODE"
const val DJ_REACT_COMMAND = "io.github.iaguito22.oto.DJ_REACT"
const val EXTRA_DJ_MODE = "mode"
const val EXTRA_DJ_MOOD = "mood"
const val EXTRA_DJ_TRACK_ID = "track_id"
const val EXTRA_DJ_REACTION = "reaction"
const val EXTRA_DJ_TITLE = "title"
const val EXTRA_DJ_ARTIST = "artist"
const val EXTRA_DJ_ARTISTS = "artists"
const val EXTRA_DJ_ARTIST_IDS = "artist_ids"
const val EXTRA_DJ_ARTWORK = "artwork"
const val EXTRA_DJ_SECONDS = "seconds"

internal object DjSessionCodec {
    fun encodeNextUp(picks: List<DjPickInfo>): String {
        val arr = JSONArray()
        for (p in picks) {
            val t = p.track
            val obj = JSONObject().apply {
                put("id", t.id)
                put("title", t.title)
                put("artists", JSONArray(t.artists))
                put("artistIds", JSONArray(t.artistIds.map { it ?: "" }))
                if (t.artwork != null) put("artwork", t.artwork)
                if (t.seconds != null) put("seconds", t.seconds)
                put("kind", p.kind.name)
                if (p.tanda != null) put("tanda", p.tanda)
                put("reason", p.reason)
                put("isBridge", p.isBridge)
                if (p.bridgeFrom != null) put("bridgeFrom", p.bridgeFrom)
                if (p.bridgeTo != null) put("bridgeTo", p.bridgeTo)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    fun decodeNextUp(raw: String?): List<DjPickInfo> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").ifEmpty { continue }
                    val artistsJson = o.optJSONArray("artists")
                    val artists = buildList {
                        if (artistsJson != null) {
                            for (j in 0 until artistsJson.length()) {
                                artistsJson.optString(j).takeIf { it.isNotBlank() }?.let(::add)
                            }
                        }
                    }
                    val artistIdsJson = o.optJSONArray("artistIds")
                    val artistIds = buildList<String?> {
                        if (artistIdsJson != null) {
                            for (j in 0 until artistIdsJson.length()) {
                                add(artistIdsJson.optString(j).ifEmpty { null })
                            }
                        }
                    }
                    val track = Track(
                        id = id,
                        title = o.optString("title"),
                        artists = artists,
                        artistIds = artistIds,
                        artwork = o.optString("artwork").ifEmpty { null },
                        seconds = if (o.has("seconds")) o.optInt("seconds").takeIf { it > 0 } else null,
                    )
                    val kind = Kind.entries.firstOrNull { it.name == o.optString("kind") } ?: Kind.FAMILIAR
                    add(
                        DjPickInfo(
                            track = track,
                            kind = kind,
                            tanda = o.optString("tanda").ifEmpty { null },
                            reason = o.optString("reason"),
                            isBridge = o.optBoolean("isBridge", false),
                            bridgeFrom = o.optString("bridgeFrom").ifEmpty { null },
                            bridgeTo = o.optString("bridgeTo").ifEmpty { null },
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
