package io.github.iaguito22.oto.desktop.playback

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.dj.AudioMetrics
import io.github.iaguito22.oto.dj.CustomMixRecipe
import io.github.iaguito22.oto.dj.CustomMixRenderer
import io.github.iaguito22.oto.dj.DjBridgePlanner
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjTempoMatch
import io.github.iaguito22.oto.dj.RenderedDjBridge
import io.github.iaguito22.oto.dj.SongSection
import io.github.iaguito22.oto.dj.SongSections
import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.lyrics.Lyrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

internal enum class StudioMonitorMode(val label: String) {
    Mix("A + B"),
    SoloA("Solo A"),
    SoloB("Solo B"),
}

internal data class StudioSongOption(
    val id: String,
    val title: String,
    val artist: String,
    val sourceLabel: String,
    val durationSec: Int = 0,
)

internal data class StudioLoadedTrack(
    val id: String,
    val title: String,
    val artist: String,
    val file: File,
    val metrics: AudioMetrics,
    val lyrics: Lyrics.Synced?,
    val sections: List<SongSection>,
)

internal data class SavedCustomMix(
    val id: String,
    val jsonFile: File,
    val wavFile: File?,
    val recipe: CustomMixRecipe,
)

internal data class CustomMixUiState(
    val trackA: StudioLoadedTrack? = null,
    val trackB: StudioLoadedTrack? = null,
    val loadingA: Boolean = false,
    val loadingB: Boolean = false,
    val recipe: CustomMixRecipe = CustomMixRecipe(),
    val quickOptions: List<StudioSongOption> = emptyList(),
    val searchResults: List<StudioSongOption> = emptyList(),
    val searching: Boolean = false,
    val rendering: Boolean = false,
    val statusMessage: String = "Elige Pista A y Pista B para empezar",
    val errorMessage: String? = null,
    val rendered: RenderedDjBridge? = null,
    val previewPlaying: Boolean = false,
    val previewPositionMs: Long = 0L,
    val previewDurationMs: Long = 0L,
    val loopEnabled: Boolean = true,
    val liveAutoUpdate: Boolean = true,
    val monitorMode: StudioMonitorMode = StudioMonitorMode.Mix,
    val previewVolume: Float = 0.85f,
    val savedMixes: List<SavedCustomMix> = emptyList(),
)

/**
 * Controlador del Estudio de mezclas custom de escritorio con escucha en vivo:
 * - Resuelve audio (descargas, caché o YouTube Music), analiza BPM/tono/LUFS/curva y obtiene letras sincronizadas.
 * - Cachea los tramos decodificados y los stems ONNX en memoria para re-renderizar en ~150 ms al mover cualquier control.
 * - Reproducción continua con bucle y cambio en caliente del búfer PCM (`liveBridgeRef`) sin cortar ni reiniciar la escucha,
 *   con respaldo automático a `ffplay` si `SourceDataLine` no está disponible.
 */
internal class CustomMixController(
    private val player: DesktopPlayerConnection,
    private val scope: CoroutineScope,
) {
    private val _ui = MutableStateFlow(CustomMixUiState())
    val ui: StateFlow<CustomMixUiState> = _ui.asStateFlow()

    val mixesDir: File = File(OtoDirs.filesDir, "custom-mixes").apply { mkdirs() }

    private data class SliceKey(val trackId: String, val fromMs: Long, val toMs: Long)
    private val sliceCache = object : LinkedHashMap<SliceKey, DecodedSlice>(6, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SliceKey, DecodedSlice>?): Boolean = size > 4
    }
    private val stemCache = object : LinkedHashMap<SliceKey, SeparatedStems>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SliceKey, SeparatedStems>?): Boolean = size > 2
    }

    /** Búfer PCM activo que lee el hilo de audio en vivo; al actualizarlo se hace un crossfade de 10 ms sin cortes. */
    private val liveBridgeRef = AtomicReference<RenderedDjBridge?>(null)
    @Volatile private var pendingSeekFrame: Int = -1
    @Volatile private var monitorVolume: Float = 0.85f
    @Volatile private var loopFlag: Boolean = true

    private var loadJobA: Job? = null
    private var loadJobB: Job? = null
    private var renderJob: Job? = null
    private var liveDebounceJob: Job? = null
    private var previewJob: Job? = null
    private var searchJob: Job? = null
    @Volatile private var activeFfplay: Process? = null

    init {
        refreshQuickOptions()
        refreshSavedMixes()
        val q = player.queue.value
        val curId = player.state.value.id
        val curIdx = q.indexOfFirst { it.id == curId }.takeIf { it >= 0 } ?: 0
        q.getOrNull(curIdx)?.let { loadTrack(isTrackA = true, it.id, it.title, it.artist) }
        q.getOrNull(curIdx + 1)?.let { loadTrack(isTrackA = false, it.id, it.title, it.artist) }
    }

    fun dispose() {
        stopPreview()
        loadJobA?.cancel()
        loadJobB?.cancel()
        renderJob?.cancel()
        liveDebounceJob?.cancel()
        searchJob?.cancel()
        sliceCache.clear()
        stemCache.clear()
    }

    fun refreshQuickOptions() {
        scope.launch(Dispatchers.IO) {
            val out = LinkedHashMap<String, StudioSongOption>()
            val now = player.state.value
            if (!now.id.isNullOrBlank()) {
                out[now.id!!] = StudioSongOption(now.id!!, now.title, now.artist, "Sonando")
            }
            for (e in player.queue.value.take(20)) {
                out.putIfAbsent(e.id, StudioSongOption(e.id, e.title, e.artist, "Cola"))
            }
            for (d in player.studioDownloadedEntries().take(40)) {
                out.putIfAbsent(d.id, StudioSongOption(d.id, d.title, d.artist, "Descargada"))
            }
            for (p in player.allPlays().asReversed().take(50)) {
                out.putIfAbsent(p.id, StudioSongOption(p.id, p.title, p.artist, "Reciente"))
            }
            _ui.update { it.copy(quickOptions = out.values.toList()) }
        }
    }

    fun searchSongs(query: String) {
        val q = query.trim()
        searchJob?.cancel()
        if (q.length < 2) {
            _ui.update { it.copy(searchResults = emptyList(), searching = false) }
            return
        }
        searchJob = scope.launch(Dispatchers.IO) {
            _ui.update { it.copy(searching = true) }
            val hits = runCatching {
                YouTube.search(q, YouTube.SearchFilter.FILTER_SONG).getOrNull()?.items.orEmpty()
                    .filterIsInstance<SongItem>()
                    .take(15)
                    .map { s ->
                        StudioSongOption(
                            id = s.id,
                            title = s.title,
                            artist = s.artists.joinToString { it.name },
                            sourceLabel = "YouTube",
                            durationSec = s.duration ?: 0,
                        )
                    }
            }.getOrDefault(emptyList())
            _ui.update { it.copy(searchResults = hits, searching = false) }
        }
    }

    fun loadTrack(isTrackA: Boolean, trackId: String, title: String, artist: String, durationSec: Int = 0) {
        if (isTrackA) loadJobA?.cancel() else loadJobB?.cancel()
        val job = scope.launch(Dispatchers.IO) {
            _ui.update {
                if (isTrackA) it.copy(loadingA = true, errorMessage = null, statusMessage = "Cargando y analizando Pista A ($title)…")
                else it.copy(loadingB = true, errorMessage = null, statusMessage = "Cargando y analizando Pista B ($title)…")
            }
            try {
                val file = player.studioResolveAudioFile(trackId)
                if (file == null) {
                    _ui.update {
                        it.copy(
                            loadingA = if (isTrackA) false else it.loadingA,
                            loadingB = if (!isTrackA) false else it.loadingB,
                            errorMessage = "No se pudo obtener el audio de «$title»",
                        )
                    }
                    return@launch
                }
                val metrics = player.studioAnalyzeTrack(file, trackId)
                if (metrics == null) {
                    _ui.update {
                        it.copy(
                            loadingA = if (isTrackA) false else it.loadingA,
                            loadingB = if (!isTrackA) false else it.loadingB,
                            errorMessage = "No se pudo analizar «$title»",
                        )
                    }
                    return@launch
                }
                val durS = durationSec.takeIf { it > 0 } ?: (metrics.durationMs / 1000L).toInt()
                val lyrics = player.studioLyricsFor(trackId, title, artist, durS)
                val sections = lyrics?.let { SongSections.of(it.lines) }.orEmpty()
                val loaded = StudioLoadedTrack(trackId, title, artist, file, metrics, lyrics, sections)
                currentCoroutineContext().ensureActive()
                _ui.update { cur ->
                    val r = cur.recipe
                    val updatedRecipe = if (isTrackA) {
                        val defaultCueA = (metrics.outroStartMs.takeIf { it > 20_000L && it < metrics.durationMs - 8_000L }
                            ?: (metrics.durationMs - 24_000L).coerceAtLeast(10_000L))
                        r.copy(
                            trackAId = trackId,
                            trackATitle = title,
                            trackAArtist = artist,
                            bpmA = metrics.bpm ?: 0.0,
                            keyA = metrics.camelot,
                            lufsA = metrics.integratedLufs,
                            durationAMs = metrics.durationMs,
                            cueOutStartMs = if (r.trackAId == trackId) r.cueOutStartMs.coerceIn(2_000L, max(2_000L, metrics.durationMs - 2_000L)) else defaultCueA,
                            name = r.name.ifBlank { if (cur.trackB != null) "$title → ${cur.trackB.title}" else title },
                        )
                    } else {
                        val defaultInB = metrics.introEndMs.takeIf { it in 2_000L..(metrics.durationMs / 2L) }
                            ?: (metrics.firstSoundMs + 4_000L).coerceAtMost(max(0L, metrics.durationMs - 10_000L))
                        r.copy(
                            trackBId = trackId,
                            trackBTitle = title,
                            trackBArtist = artist,
                            bpmB = metrics.bpm ?: 0.0,
                            keyB = metrics.camelot,
                            lufsB = metrics.integratedLufs,
                            durationBMs = metrics.durationMs,
                            entryInMs = if (r.trackBId == trackId) r.entryInMs.coerceIn(0L, max(0L, metrics.durationMs - 2_000L)) else defaultInB,
                            name = r.name.ifBlank { if (cur.trackA != null) "${cur.trackA.title} → $title" else title },
                        )
                    }
                    cur.copy(
                        trackA = if (isTrackA) loaded else cur.trackA,
                        trackB = if (!isTrackA) loaded else cur.trackB,
                        loadingA = if (isTrackA) false else cur.loadingA,
                        loadingB = if (!isTrackA) false else cur.loadingB,
                        recipe = updatedRecipe,
                        statusMessage = "Lista ${if (isTrackA) "A" else "B"}: $title (${"%.1f".format(metrics.bpm ?: 0.0)} BPM · ${metrics.camelot.ifBlank { "?" }} · ${"%.1f".format(metrics.integratedLufs)} LUFS)",
                    )
                }
                // Si ya están las dos pistas listas, pre-renderizar en segundo plano para que Play sea instantáneo.
                if (_ui.value.trackA != null && _ui.value.trackB != null) {
                    scheduleLiveRender(autoPlayIfIdle = false, delayMs = 150L)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (err: Exception) {
                Timber.w(err, "MixStudio: fallo cargando pista %s", trackId)
                _ui.update {
                    it.copy(
                        loadingA = if (isTrackA) false else it.loadingA,
                        loadingB = if (!isTrackA) false else it.loadingB,
                        errorMessage = "Error cargando «$title»: ${err.message ?: err.javaClass.simpleName}",
                    )
                }
            }
        }
        if (isTrackA) loadJobA = job else loadJobB = job
    }

    fun updateRecipe(affectsAudio: Boolean = true, transform: (CustomMixRecipe) -> CustomMixRecipe) {
        _ui.update { it.copy(recipe = transform(it.recipe), errorMessage = null) }
        val st = _ui.value
        if (affectsAudio && st.liveAutoUpdate && st.trackA != null && st.trackB != null) {
            scheduleLiveRender(autoPlayIfIdle = false, delayMs = 240L)
        }
    }

    fun setLoopEnabled(enabled: Boolean) {
        loopFlag = enabled
        _ui.update { it.copy(loopEnabled = enabled) }
    }

    fun setLiveAutoUpdate(enabled: Boolean) {
        _ui.update { it.copy(liveAutoUpdate = enabled) }
    }

    fun setPreviewVolume(vol: Float) {
        val v = vol.coerceIn(0f, 1.25f)
        monitorVolume = v
        _ui.update { it.copy(previewVolume = v) }
    }

    fun setMonitorMode(mode: StudioMonitorMode) {
        _ui.update { it.copy(monitorMode = mode) }
        if (_ui.value.trackA != null && _ui.value.trackB != null) {
            scheduleLiveRender(autoPlayIfIdle = false, delayMs = 60L)
        }
    }

    fun applyOtoAutoPlan(mode: DjMode = DjMode.Normal) {
        val st = _ui.value
        val a = st.trackA ?: return
        val b = st.trackB ?: return
        val spec = DjBridgePlanner.plan(
            outgoingDurationMs = a.metrics.durationMs,
            incomingDurationMs = b.metrics.durationMs,
            configuredFadeMs = 8_000L,
            outgoingAudio = a.metrics,
            incomingAudio = b.metrics,
            outgoingLyrics = a.lyrics,
            incomingLyrics = b.lyrics,
            outgoingVocals = a.sections,
            incomingVocals = b.sections,
            djMode = mode,
            isDjSession = true,
            incomingFromStart = false,
            stemsAvailable = player.studioStemSeparator.isAvailable,
        )
        val imported = CustomMixRecipe.fromDjBridgeSpec(
            spec = spec,
            trackAId = a.id, trackATitle = a.title, trackAArtist = a.artist, audioA = a.metrics,
            trackBId = b.id, trackBTitle = b.title, trackBArtist = b.artist, audioB = b.metrics,
        )
        _ui.update {
            it.copy(
                recipe = imported.copy(notes = it.recipe.notes.ifBlank { spec.reason }, tags = it.recipe.tags),
                statusMessage = "Plan de Oto (${mode.label}) cargado: ${spec.style.label} · ${spec.reason}",
            )
        }
        renderAndPlay(autoPlay = true, preservePlayhead = false)
    }

    private fun scheduleLiveRender(autoPlayIfIdle: Boolean, delayMs: Long) {
        liveDebounceJob?.cancel()
        liveDebounceJob = scope.launch {
            delay(delayMs)
            val playingNow = _ui.value.previewPlaying
            renderAndPlay(autoPlay = playingNow || autoPlayIfIdle, preservePlayhead = playingNow)
        }
    }

    fun renderAndPlay(autoPlay: Boolean = true, preservePlayhead: Boolean = false) {
        val st = _ui.value
        val a = st.trackA
        val b = st.trackB
        if (a == null || b == null) {
            _ui.update { it.copy(errorMessage = "Carga primero Pista A y Pista B") }
            return
        }
        renderJob?.cancel()
        if (!preservePlayhead) stopPreview()
        renderJob = scope.launch(Dispatchers.Default) {
            val baseRecipe = _ui.value.recipe
            val monitor = _ui.value.monitorMode
            val recipe = when (monitor) {
                StudioMonitorMode.Mix -> baseRecipe
                StudioMonitorMode.SoloA -> baseRecipe.copy(manualConsole = true, bInstGain = 0f, bVocGain = 0f, gainBDb = -40f)
                StudioMonitorMode.SoloB -> baseRecipe.copy(manualConsole = true, aInstGain = 0f, aVocGain = 0f, gainADb = -40f)
            }
            _ui.update { it.copy(rendering = true, errorMessage = null, statusMessage = if (preservePlayhead) "Actualizando mezcla en vivo…" else "Decodificando ventanas A y B…") }
            try {
                val (rA, rB) = recipe.effectiveRatios()
                val targetBpm = if (recipe.bpmA > 20.0) recipe.bpmA * rA else if (recipe.bpmB > 20.0) recipe.bpmB * rB else 120.0
                val aCross = max(recipe.transitionDurationMs, (recipe.transitionDurationMs * rA).roundToLong())
                val aFrom = (recipe.cueOutStartMs - recipe.preRollMs - 1_000L).coerceAtLeast(0L)
                val aTo = (recipe.cueOutStartMs + aCross + recipe.brakeAMs + 2_500L).coerceAtMost(a.metrics.durationMs)
                val bCross = (recipe.transitionDurationMs * rB).roundToLong()
                val bGlide = if (recipe.returnGlide) DjTempoMatch.returnGlideSourceMs(targetBpm, rB) else 0L
                val bFrom = (recipe.entryInMs + recipe.kickShiftMs.roundToLong() - 2_500L).coerceAtLeast(0L)
                val bTo = (recipe.entryInMs + recipe.kickShiftMs.roundToLong() + bCross + bGlide + recipe.postRollMs + 3_000L)
                    .coerceAtMost(b.metrics.durationMs)

                val (sliceA, sliceB) = coroutineScope {
                    val dA = async { decodeCached(a, aFrom, aTo) }
                    val dB = async { decodeCached(b, bFrom, bTo) }
                    dA.await() to dB.await()
                }
                if (sliceA == null || sliceB == null) {
                    _ui.update { it.copy(rendering = false, errorMessage = "No se pudo decodificar el tramo de A o B (comprueba FFmpeg)") }
                    return@launch
                }

                var stemsA: SeparatedStems? = null
                var stemsB: SeparatedStems? = null
                if (recipe.useStems) {
                    val sep = player.studioStemSeparator
                    if (!sep.isAvailable) {
                        _ui.update { it.copy(rendering = false, errorMessage = "Descarga primero el modelo de Stems IA (64 MB)") }
                        return@launch
                    }
                    _ui.update { it.copy(statusMessage = "Separando stems IA (MDX-Net)… (se cachea para ajustes en vivo)") }
                    stemsA = separateCached(a.id, aFrom, aTo, sliceA)
                    currentCoroutineContext().ensureActive()
                    stemsB = separateCached(b.id, bFrom, bTo, sliceB)
                    currentCoroutineContext().ensureActive()
                }

                val rendered = CustomMixRenderer.render(
                    recipe = recipe,
                    sliceA = sliceA.stereoPcm,
                    originAMs = sliceA.originMs,
                    sliceB = sliceB.stereoPcm,
                    originBMs = sliceB.originMs,
                    sr = sliceA.sampleRate,
                    stemsA = stemsA,
                    stemsB = stemsB,
                )
                liveBridgeRef.set(rendered)
                val wasPlaying = _ui.value.previewPlaying
                _ui.update {
                    it.copy(
                        rendering = false,
                        rendered = rendered,
                        previewDurationMs = rendered.totalMs,
                        previewPositionMs = if (preservePlayhead && wasPlaying) it.previewPositionMs.coerceIn(0L, rendered.totalMs) else 0L,
                        statusMessage = "En vivo (${"%.1f".format(rendered.totalMs / 1000.0)} s · ${monitor.label} · ${if (baseRecipe.manualConsole) "Consola libre" else rendered.spec.style.label})",
                    )
                }
                // Si ya estaba sonando en vivo, el bucle de audio recoge `liveBridgeRef` automáticamente sin cortar.
                if (autoPlay && !wasPlaying) {
                    startLivePlayback(fromMs = 0L)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (err: Exception) {
                Timber.w(err, "MixStudio: error renderizando")
                _ui.update { it.copy(rendering = false, errorMessage = "Error al renderizar: ${err.message ?: err.javaClass.simpleName}") }
            }
        }
    }

    /** Permite oír 4,5 segundos exactos de la Pista A o B desde [atMs] para clavar el milisegundo del cue. */
    fun auditionTrackAt(isTrackA: Boolean, atMs: Long) {
        val track = (if (isTrackA) _ui.value.trackA else _ui.value.trackB) ?: return
        stopPreview()
        if (player.state.value.playing) player.toggle()
        previewJob = scope.launch(Dispatchers.IO) {
            val from = atMs.coerceIn(0L, max(0L, track.metrics.durationMs - 1_000L))
            val to = (from + 4_500L).coerceAtMost(track.metrics.durationMs)
            val slice = DesktopSliceDecoder.decodeWindow(track.file, from, to)
            if (slice == null) {
                _ui.update { it.copy(errorMessage = "No se pudo decodificar la escucha de ${track.title}") }
                return@launch
            }
            playOneShotPcm(slice.stereoPcm, slice.sampleRate)
        }
    }

    fun playOrRender() {
        val st = _ui.value
        if (st.previewPlaying) {
            stopPreview()
            return
        }
        val bridge = st.rendered
        if (bridge == null) {
            renderAndPlay(autoPlay = true, preservePlayhead = false)
            return
        }
        liveBridgeRef.set(bridge)
        val pos = if (st.previewPositionMs >= st.previewDurationMs - 250L) 0L else st.previewPositionMs
        startLivePlayback(pos)
    }

    fun seekPreview(toMs: Long) {
        val bridge = liveBridgeRef.get() ?: _ui.value.rendered ?: return
        val clamped = toMs.coerceIn(0L, bridge.totalMs)
        val targetFrame = ((clamped / 1000.0) * bridge.sampleRate).roundToInt().coerceIn(0, max(0, bridge.totalFrames - 1))
        if (_ui.value.previewPlaying) {
            pendingSeekFrame = targetFrame
            _ui.update { it.copy(previewPositionMs = clamped) }
        } else {
            liveBridgeRef.set(bridge)
            startLivePlayback(clamped)
        }
    }

    fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        runCatching { activeFfplay?.destroyForcibly() }
        activeFfplay = null
        _ui.update { it.copy(previewPlaying = false) }
    }

    private fun startLivePlayback(fromMs: Long) {
        stopPreview()
        if (player.state.value.playing) player.toggle()
        previewJob = scope.launch(Dispatchers.IO) {
            playLiveLoop(fromMs)
        }
    }

    /**
     * Bucle de reproducción PCM en vivo:
     * - Usa `AudioSystem.getSourceDataLine(PCM_FORMAT)` (idéntico al motor principal de Oto).
     * - Si el usuario mueve cualquier slider mientras suena, detecta el nuevo `liveBridgeRef` y hace un
     *   micro-crossfade de 10 ms en el mismo instante sin cortar ni reiniciar.
     * - Si `SourceDataLine` falla en el equipo, usa automáticamente `ffplay` sobre un WAV temporal.
     */
    private suspend fun playLiveLoop(startMs: Long) {
        var active = liveBridgeRef.get() ?: return
        val sr = active.sampleRate
        val format = AudioFormat(sr.toFloat(), 16, 2, true, false)
        var line: SourceDataLine? = null
        try {
            line = AudioSystem.getSourceDataLine(format).also { it.open(format, sr * 4 / 8); it.start() }
        } catch (err: Exception) {
            Timber.w(err, "MixStudio: SourceDataLine no disponible, probando respaldo ffplay")
            playFallbackWithFfplay(active, startMs)
            return
        }

        try {
            var frame = ((startMs.coerceIn(0L, active.totalMs) / 1000.0) * sr).roundToInt()
                .coerceIn(0, max(0, active.totalFrames - 1))
            pendingSeekFrame = -1
            _ui.update { it.copy(previewPlaying = true, previewPositionMs = (frame * 1000L) / sr, errorMessage = null) }

            val chunkFrames = 1024 // ~21 ms para respuesta instantánea al mover controles y al seek
            val buf = ByteArray(chunkFrames * 4)
            val dither = io.github.iaguito22.oto.dj.TpdfDither()
            var prevPcm: FloatArray? = null
            var xfadeRemaining = 0
            val xfadeTotal = (0.010 * sr).roundToInt().coerceAtLeast(32)

            while (currentCoroutineContext().isActive) {
                val seek = pendingSeekFrame
                if (seek >= 0) {
                    pendingSeekFrame = -1
                    frame = seek.coerceIn(0, max(0, active.totalFrames - 1))
                }
                val latest = liveBridgeRef.get()
                if (latest != null && latest !== active && latest.sampleRate == sr) {
                    prevPcm = active.stereoPcm
                    active = latest
                    frame = frame.coerceIn(0, max(0, active.totalFrames - 1))
                    xfadeRemaining = xfadeTotal
                }

                val totalFrames = active.totalFrames
                if (frame >= totalFrames) {
                    if (loopFlag && totalFrames > 0) {
                        frame = 0
                    } else {
                        break
                    }
                }
                val pcm = active.stereoPcm
                val n = min(chunkFrames, totalFrames - frame)
                val vol = monitorVolume
                var bi = 0
                for (k in 0 until n) {
                    val idx = (frame + k) * 2
                    var fl = pcm[idx]
                    var fr = pcm[idx + 1]
                    if (xfadeRemaining > 0 && prevPcm != null) {
                        val u = 1f - (xfadeRemaining.toFloat() / xfadeTotal)
                        val gNew = sin(u * PI * 0.5).toFloat()
                        val gOld = cos(u * PI * 0.5).toFloat()
                        val oldL = if (idx < prevPcm.size) prevPcm[idx] else 0f
                        val oldR = if (idx + 1 < prevPcm.size) prevPcm[idx + 1] else 0f
                        fl = oldL * gOld + fl * gNew
                        fr = oldR * gOld + fr * gNew
                        xfadeRemaining--
                        if (xfadeRemaining == 0) prevPcm = null
                    }
                    val l = dither.quantize16(io.github.iaguito22.oto.dj.DjDsp.softClipAbove(fl * vol, 0.98f, 0.9995f))
                    val r = dither.quantize16(io.github.iaguito22.oto.dj.DjDsp.softClipAbove(fr * vol, 0.98f, 0.9995f))
                    buf[bi++] = (l and 0xFF).toByte()
                    buf[bi++] = ((l ushr 8) and 0xFF).toByte()
                    buf[bi++] = (r and 0xFF).toByte()
                    buf[bi++] = ((r ushr 8) and 0xFF).toByte()
                }
                line.write(buf, 0, n * 4)
                frame += n
                val nowPosMs = (frame * 1000L) / sr
                if (kotlin.math.abs(nowPosMs - _ui.value.previewPositionMs) >= 95L || frame >= totalFrames) {
                    _ui.update { it.copy(previewPositionMs = nowPosMs, previewDurationMs = active.totalMs) }
                }
            }
            if (currentCoroutineContext().isActive) line.drain()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Exception) {
            Timber.w(err, "MixStudio: error en bucle de audio en vivo")
            _ui.update { it.copy(errorMessage = "Error de audio: ${err.message ?: err.javaClass.simpleName}") }
        } finally {
            runCatching { line.stop(); line.flush(); line.close() }
            _ui.update { it.copy(previewPlaying = false) }
        }
    }

    private suspend fun playOneShotPcm(pcm: FloatArray, sr: Int) {
        val totalFrames = pcm.size / 2
        if (totalFrames <= 0) return
        val format = AudioFormat(sr.toFloat(), 16, 2, true, false)
        var line: SourceDataLine? = null
        try {
            line = AudioSystem.getSourceDataLine(format).also { it.open(format, sr * 4 / 8); it.start() }
            val chunk = 1024
            val buf = ByteArray(chunk * 4)
            val dither = io.github.iaguito22.oto.dj.TpdfDither()
            var frame = 0
            while (currentCoroutineContext().isActive && frame < totalFrames) {
                val n = min(chunk, totalFrames - frame)
                val vol = monitorVolume
                var bi = 0
                for (k in 0 until n) {
                    val idx = (frame + k) * 2
                    val l = dither.quantize16(io.github.iaguito22.oto.dj.DjDsp.softClipAbove(pcm[idx] * vol, 0.98f, 0.9995f))
                    val r = dither.quantize16(io.github.iaguito22.oto.dj.DjDsp.softClipAbove(pcm[idx + 1] * vol, 0.98f, 0.9995f))
                    buf[bi++] = (l and 0xFF).toByte()
                    buf[bi++] = ((l ushr 8) and 0xFF).toByte()
                    buf[bi++] = (r and 0xFF).toByte()
                    buf[bi++] = ((r ushr 8) and 0xFF).toByte()
                }
                line.write(buf, 0, n * 4)
                frame += n
            }
            if (currentCoroutineContext().isActive) line.drain()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Exception) {
            Timber.w(err, "MixStudio: error en escucha rápida")
            _ui.update { it.copy(errorMessage = "No se pudo abrir salida de audio: ${err.message ?: err.javaClass.simpleName}") }
        } finally {
            runCatching { line?.stop(); line?.flush(); line?.close() }
        }
    }

    private suspend fun playFallbackWithFfplay(bridge: RenderedDjBridge, startMs: Long) {
        val ffplay = DesktopTools.find("ffplay")
        if (ffplay == null) {
            _ui.update { it.copy(errorMessage = "Sin línea de audio ni ffplay disponible para preescuchar") }
            return
        }
        val tmpWav = File(OtoDirs.cacheDir, "mix-studio/preview_live.wav").apply { parentFile?.mkdirs() }
        try {
            bridge.writeWavPcm16(tmpWav)
            val sec = String.format(Locale.US, "%.3f", startMs / 1000.0)
            val vol = (monitorVolume * 100f).roundToInt().coerceIn(0, 100)
            val proc = ProcessBuilder(
                ffplay, "-nodisp", "-autoexit", "-loglevel", "quiet",
                "-ss", sec, "-volume", vol.toString(), tmpWav.absolutePath,
            ).start()
            activeFfplay = proc
            _ui.update { it.copy(previewPlaying = true, previewPositionMs = startMs, errorMessage = null) }
            val startWall = System.currentTimeMillis()
            while (currentCoroutineContext().isActive && proc.isAlive) {
                val elapsed = (startMs + (System.currentTimeMillis() - startWall)).coerceAtMost(bridge.totalMs)
                _ui.update { it.copy(previewPositionMs = elapsed) }
                delay(80L)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (err: Exception) {
            _ui.update { it.copy(errorMessage = "Error en respaldo ffplay: ${err.message ?: err.javaClass.simpleName}") }
        } finally {
            runCatching { activeFfplay?.destroyForcibly() }
            activeFfplay = null
            _ui.update { it.copy(previewPlaying = false) }
        }
    }

    fun saveCurrentMix(onSaved: (String) -> Unit = {}) {
        val st = _ui.value
        if (st.recipe.trackAId.isBlank() || st.recipe.trackBId.isBlank()) {
            _ui.update { it.copy(errorMessage = "Elige Pista A y Pista B antes de guardar") }
            return
        }
        scope.launch(Dispatchers.IO) {
            mixesDir.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val rawName = st.recipe.name.ifBlank { "${st.recipe.trackATitle}_to_${st.recipe.trackBTitle}" }
            val slug = rawName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(44).ifBlank { "mezcla" }
            val id = "${stamp}_$slug"
            val finalRecipe = st.recipe.copy(id = id, name = rawName, createdAtMs = System.currentTimeMillis())
            val jsonFile = File(mixesDir, "$id.json")
            jsonFile.writeText(finalRecipe.toJson().toString(2), Charsets.UTF_8)
            var wavSaved = false
            st.rendered?.let { bridge ->
                bridge.writeWavPcm16(File(mixesDir, "$id.wav"))
                wavSaved = true
            }
            _ui.update { it.copy(recipe = finalRecipe, statusMessage = "Guardada en custom-mixes/$id.json${if (wavSaved) " + .wav" else ""}") }
            refreshSavedMixes()
            onSaved(jsonFile.absolutePath)
        }
    }

    fun refreshSavedMixes() {
        scope.launch(Dispatchers.IO) {
            mixesDir.mkdirs()
            val items = mixesDir.listFiles { f -> f.isFile && f.extension.equals("json", ignoreCase = true) }
                .orEmpty()
                .mapNotNull { jf ->
                    runCatching {
                        val r = CustomMixRecipe.fromJson(JSONObject(jf.readText(Charsets.UTF_8)))
                        val wf = File(mixesDir, "${jf.nameWithoutExtension}.wav").takeIf { it.isFile }
                        SavedCustomMix(r.id.ifBlank { jf.nameWithoutExtension }, jf, wf, r)
                    }.getOrNull()
                }
                .sortedByDescending { it.recipe.createdAtMs }
            _ui.update { it.copy(savedMixes = items) }
        }
    }

    fun loadSavedMix(saved: SavedCustomMix) {
        val r = saved.recipe
        _ui.update { it.copy(recipe = r, statusMessage = "Receta «${r.name}» cargada") }
        if (r.trackAId.isNotBlank()) loadTrack(true, r.trackAId, r.trackATitle, r.trackAArtist)
        if (r.trackBId.isNotBlank()) loadTrack(false, r.trackBId, r.trackBTitle, r.trackBArtist)
    }

    fun deleteSavedMix(saved: SavedCustomMix) {
        scope.launch(Dispatchers.IO) {
            saved.jsonFile.delete()
            saved.wavFile?.delete()
            refreshSavedMixes()
        }
    }

    fun copyRecipeJsonToClipboard(): Boolean = runCatching {
        val json = _ui.value.recipe.toJson().toString(2)
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(json), null)
        _ui.update { it.copy(statusMessage = "Receta JSON copiada al portapapeles") }
        true
    }.getOrDefault(false)

    fun openMixesFolder() {
        runCatching {
            mixesDir.mkdirs()
            Desktop.getDesktop().open(mixesDir)
        }
    }

    private suspend fun decodeCached(track: StudioLoadedTrack, fromMs: Long, toMs: Long): DecodedSlice? {
        val qFrom = (fromMs / 4_000L) * 4_000L
        val qTo = (((toMs + 3_999L) / 4_000L) * 4_000L).coerceAtMost(track.metrics.durationMs)
        val key = SliceKey(track.id, qFrom, qTo)
        synchronized(sliceCache) { sliceCache[key]?.let { return it } }
        val decoded = DesktopSliceDecoder.decodeWindow(track.file, qFrom, qTo) ?: return null
        synchronized(sliceCache) {
            if (sliceCache.size >= 8) sliceCache.remove(sliceCache.keys.first())
            sliceCache[key] = decoded
        }
        return decoded
    }

    private suspend fun separateCached(trackId: String, fromMs: Long, toMs: Long, slice: DecodedSlice): SeparatedStems? {
        val qFrom = (fromMs / 4_000L) * 4_000L
        val qTo = ((toMs + 3_999L) / 4_000L) * 4_000L
        val key = SliceKey(trackId, qFrom, qTo)
        synchronized(stemCache) { stemCache[key]?.let { return it } }
        val st = player.studioStemSeparator.separate(slice.stereoPcm, slice.sampleRate, "studio_${trackId}_${qFrom}_${qTo}", timeoutMs = 60_000L)
            ?: return null
        synchronized(stemCache) {
            if (stemCache.size >= 6) stemCache.remove(stemCache.keys.first())
            stemCache[key] = st
        }
        return st
    }
}
