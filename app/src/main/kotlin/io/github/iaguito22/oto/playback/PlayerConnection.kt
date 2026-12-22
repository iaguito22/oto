package io.github.iaguito22.oto.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.DEFAULT_SMART_MIX
import io.github.iaguito22.oto.DEFAULT_STEM_MIX
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.LoopMode
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.PlaylistMode
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.StemMixMode
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjMood
import io.github.iaguito22.oto.dj.DjPickInfo
import io.github.iaguito22.oto.dj.DjReaction
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.Smart
import io.github.iaguito22.oto.dj.stems.StemModelState
import io.github.iaguito22.oto.toSong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * La interfaz habla con [PlaybackService] a través de un MediaController, igual que la notificación o los auriculares.
 * Se conecta mientras la actividad está visible ([connect]/[disconnect]); lo que se pida antes de conectar espera.
 */
class PlayerConnection(private val context: Context, private val prefs: Prefs, private val plays: Plays, private val scope: CoroutineScope) : OtoPlayer {
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val pending = ArrayList<(MediaController) -> Unit>()

    /**
     * Con el ordenador sonando y enlazado, la interfaz lo muestra y lo controla a él (como si sonara aquí): las órdenes
     * se le envían y lo nuevo que se ponga se prepara aquí en pausa y se le pasa entero. Ver [showRemote].
     */
    interface Mirror {
        fun send(action: String, fill: (JSONObject) -> Unit = {})
        fun handOff(state: JSONObject)
    }
    private var mirror: Mirror? = null
    val mirrored: Boolean get() = mirror != null

    // Lo que suena en este teléfono, aunque la interfaz muestre el ordenador: es lo que se le cuenta a él.
    private val _localState = MutableStateFlow(NowPlaying())
    val localState: StateFlow<NowPlaying> = _localState.asStateFlow()
    private val _state = MutableStateFlow(NowPlaying())
    override val state: StateFlow<NowPlaying> = _state.asStateFlow()

    // Aparte del estado: se rehace solo cuando cambia la cola, no en cada pausa.
    private var localQueue = emptyList<QueueEntry>()
    private var localPrevious: QueueEntry? = null
    private val _queue = MutableStateFlow<List<QueueEntry>>(emptyList())
    override val queue: StateFlow<List<QueueEntry>> = _queue.asStateFlow()
    // La cola visual solo contiene lo siguiente. Una transferencia necesita también
    // la canción actual y las anteriores, con los índices reales del reproductor. Siempre la de aquí.
    private val _sessionQueue = MutableStateFlow<List<QueueEntry>>(emptyList())
    val sessionQueue: StateFlow<List<QueueEntry>> = _sessionQueue.asStateFlow()
    private val _previous = MutableStateFlow<QueueEntry?>(null)
    override val previousEntry: StateFlow<QueueEntry?> = _previous.asStateFlow()

    // Solo vive en memoria, como la cola: si el servicio muere, se pierden los dos.
    private val _source = MutableStateFlow<Source?>(null)
    private val _shownSource = MutableStateFlow<Source?>(null)
    override val source: StateFlow<Source?> = _shownSource.asStateFlow()
    val localSource: StateFlow<Source?> = _source.asStateFlow()

    private val _shuffle = MutableStateFlow(true)
    private val _shownShuffle = MutableStateFlow(true)
    override val shuffle: StateFlow<Boolean> = _shownShuffle.asStateFlow()

    private val _loopMode = MutableStateFlow(LoopMode.Off)
    private val _shownLoop = MutableStateFlow(LoopMode.Off)
    /** El bucle de la lista que suena (ver [Prefs.playlistModes]). */
    val loopMode: StateFlow<LoopMode> = _shownLoop.asStateFlow()
    val localLoopMode: StateFlow<LoopMode> = _loopMode.asStateFlow()
    override val loop: StateFlow<Boolean> = _shownLoop.map { it != LoopMode.Off }.stateIn(scope, SharingStarted.Eagerly, false)

    // Posición del ordenador: llega cada medio segundo y entre medias se calcula.
    private var remotePosition = 0L
    private var remoteAt = 0L
    private var remoteIndex = 0
    // Recién enviada una canción, el ordenador tarda un poco: no volver a la anterior mientras.
    private var pendingId: String? = null
    private var pendingUntil = 0L

    private val _defaultShuffle = MutableStateFlow(false)
    val defaultShuffle: StateFlow<Boolean> = _defaultShuffle.asStateFlow()
    private val _defaultLoop = MutableStateFlow(false)
    private val _modes = MutableStateFlow<Map<String, PlaylistMode>>(emptyMap())
    val modes: StateFlow<Map<String, PlaylistMode>> = _modes.asStateFlow()
    private val _djMood = MutableStateFlow(DjMood.Auto)
    val djMood: StateFlow<DjMood> = _djMood.asStateFlow()
    @Volatile var savedDjMode = DjMode.Club
        private set
    @Volatile private var savedGenre: String? = null
    private val _djMode = MutableStateFlow(DjMode.Club)
    val djMode: StateFlow<DjMode> = _djMode.asStateFlow()
    // La sesión de Media3 y el menú comparten esta excepción, nunca se escribe en DataStore.
    private val _mixChoice = MutableStateFlow<Boolean?>(null)
    /** Lo elegido en «Mezclas | Enteras» para lo que suena (null: lo que digan los Ajustes), ver [QueueMix]. */
    internal val mixChoice = _mixChoice.asStateFlow()
    /** El aleatorio de este teléfono (el de la lista que suena), aunque se esté mostrando el PC. */
    internal val localShuffle: Boolean get() = _shuffle.value
    /** Moviste algo de la cola a mano: ese orden manda hasta otra lista u otro barajado ([ListMixOrder]). */
    @Volatile internal var queueTouched = false
        private set
    /** Los Ajustes ya mezclan listas y radio. */
    internal val listMixAvailable = kotlinx.coroutines.flow.combine(prefs.smartMixMode, prefs.crossfade) { mode, fade ->
        mode.enabled(null) || fade > 0
    }.stateIn(scope, SharingStarted.Eagerly, true)
    internal val localWholeTracks = kotlinx.coroutines.flow.combine(_mixChoice, listMixAvailable, QueueMix::whole)
        .stateIn(scope, SharingStarted.Eagerly, false)
    private val _remoteWholeTracks = MutableStateFlow<Boolean?>(null)
    val remoteWholeTracks = _remoteWholeTracks.asStateFlow()

    fun setWholeTracks(on: Boolean) {
        mirror?.let { return it.send("wholeTracks") { json -> json.put("value", on) } }
        _mixChoice.value = on
    }

    internal fun resetQueueOptions(inDj: Boolean) {
        _mixChoice.value = null
        _djGenre.value = savedGenre
        if (!inDj) _djMode.value = savedDjMode
    }

    private val _smartMix = MutableStateFlow(DEFAULT_SMART_MIX)
    val smartMix: StateFlow<Boolean> = _smartMix.asStateFlow()
    private val app get() = context.applicationContext as OtoApp
    val stemModelState: StateFlow<StemModelState> get() = app.stemModelManager.state
    private val _stemMixMode = MutableStateFlow(DEFAULT_STEM_MIX)
    val stemMixMode: StateFlow<StemMixMode> = _stemMixMode.asStateFlow()
    /** El género al que se ciñe el DJ (null: todo lo tuyo). */
    private val _djGenre = MutableStateFlow<String?>(null)
    val djGenre: StateFlow<String?> = _djGenre.asStateFlow()
    /** La tanda que pincha el DJ en la canción que suena (p. ej. «Duki · Urbano latino»); null si no es del DJ. */
    private val _djTanda = MutableStateFlow<String?>(null)
    val djTanda: StateFlow<String?> = _djTanda.asStateFlow()
    /** Si el usuario pidió oír entera la canción actual en DJ rápido (ADHD). */
    private val _djFullOnce = MutableStateFlow(false)
    val djFullOnce: StateFlow<Boolean> = _djFullOnce.asStateFlow()
    /** Próximos 2–3 temas reales preparados por el DJ (NextUp) para previsualizar o vetar. */
    private val _djNextUp = MutableStateFlow<List<DjPickInfo>>(emptyList())
    val djNextUp: StateFlow<List<DjPickInfo>> = _djNextUp.asStateFlow()
    /** Si hay un cruce/fundido activo ahora mismo entre dos canciones. */
    private val _mixing = MutableStateFlow(false)
    val mixing: StateFlow<Boolean> = _mixing.asStateFlow()
    /**
     * La próxima mezcla en la que suena: dónde empieza y dónde pasa a oírse la siguiente (ms), y si está preparándose,
     * lista o se hará en vivo. Se sabe en cuanto hay plan, antes de que esté lista. null sin mezcla prevista.
     */
    private val _djMix = MutableStateFlow<NextMix?>(null)
    val djMix: StateFlow<NextMix?> = _djMix.asStateFlow()
    /** Estilo de transición previsto/listo para el salto hacia la siguiente canción. */
    private val _djNextTransitionStyle = MutableStateFlow<DjBridgeStyle?>(null)
    val djNextTransitionStyle: StateFlow<DjBridgeStyle?> = _djNextTransitionStyle.asStateFlow()

    // Lo que el aleatorio tiene en cuenta, siempre a mano: lo que te gusta y cuándo sonó de verdad cada una.
    @Volatile private var liked = emptySet<String>()
    @Volatile private var heardAt = emptyMap<String, Long>()
    private var shuffling: Job? = null

    /**
     * La lista que suena, en su orden, para barajarla o volver a él. [ages]: lo reciente que entró cada una (ver
     * [Shuffle.Item]). null con la radio, que no se baraja.
     */
    private var original: List<MediaItem>? = null
    private var ages: List<Float?> = emptyList()
    private var currentListId: String? = null
    /** Sube con cada cola nueva: lo quitado de una no se devuelve a otra (ver [undoRemove]). */
    private var queueEpoch = 0

    init {
        scope.launch(Dispatchers.Main) { _source.collect { if (mirror == null) _shownSource.value = it } }
        scope.launch(Dispatchers.Main) { _shuffle.collect { if (mirror == null) _shownShuffle.value = it } }
        scope.launch(Dispatchers.Main) { _loopMode.collect { if (mirror == null) _shownLoop.value = it } }
        scope.launch {
            prefs.shuffle.collect {
                _defaultShuffle.value = it
                if (currentListId == null) _shuffle.value = it
            }
        }
        scope.launch {
            prefs.loop.collect {
                _defaultLoop.value = it
                if (currentListId == null && original != null) _loopMode.value = if (it) LoopMode.All else LoopMode.Off
            }
        }
        scope.launch { prefs.playlistModes.collect { _modes.value = it } }
        scope.launch { prefs.djMood.collect { _djMood.value = it } }
        scope.launch {
            prefs.djMode.collect { mode ->
                savedDjMode = mode
                _djMode.value = mode
                if (_source.value?.kind == "DJ") _source.value = djSource(mode)
            }
        }
        scope.launch { prefs.smartMix.collect { _smartMix.value = it } }
        scope.launch { prefs.stemMixMode.collect { _stemMixMode.value = it } }
        scope.launch { prefs.djGenre.collect { savedGenre = it; _djGenre.value = it } }
        scope.launch { prefs.likedIds.collect { liked = it } }
        // El historial cambia con cada canción: es cuando el diario de escuchas tiene algo nuevo.
        scope.launch {
            prefs.history.collect {
                heardAt = withContext(Dispatchers.IO) { plays.all() }.filter { it.heard }.associate { it.id to it.at }
            }
        }
    }

    fun connect() {
        if (future != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val f = MediaController.Builder(context, token)
            .setListener(controllerListener)
            .buildAsync()
        future = f
        f.addListener({
            val c = runCatching { f.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(listener)
            publish(c)
            publishQueue(c)
            applyDjSessionExtras(c.sessionExtras)
            pending.forEach { it(c) }
            pending.clear()
        }, ContextCompat.getMainExecutor(context))
    }

    fun disconnect() {
        controller?.removeListener(listener)
        future?.let(MediaController::releaseFuture)
        future = null
        controller = null
    }

    /** Suena esta canción y, detrás, su radio. */
    override fun play(song: SongItem) = withController {
        // Una lista que aún se estaba barajando ya no tiene que ponerse.
        shuffling?.cancel()
        queueEpoch++
        currentListId = null
        _source.value = Source("Radio", song.title)
        original = null
        _loopMode.value = LoopMode.Off
        it.repeatMode = Player.REPEAT_MODE_OFF
        it.setMediaItem(song.toMediaItem())
        start(it, radioSeed = song.id)
    }

    /** Arranca lo recién puesto; con el ordenador al mando, se queda aquí en pausa y suena allí. */
    private fun start(c: MediaController, radioSeed: String?) {
        val m = mirror
        if (m == null) { c.prepare(); c.play(); return }
        c.playWhenReady = false
        val id = c.currentMediaItem?.mediaId ?: return
        m.handOff(transferState(c, playing = true, radioSeed = radioSeed))
        // Se ve ya la nueva, preparándose, sin esperar a que el ordenador conteste.
        pendingId = id
        pendingUntil = android.os.SystemClock.elapsedRealtime() + 12_000
        publish(c)
        _state.value = _localState.value.copy(playing = false, buffering = true)
        _queue.value = localQueue; _previous.value = localPrevious
        _shownSource.value = _source.value; _shownShuffle.value = _shuffle.value; _shownLoop.value = _loopMode.value
        remotePosition = 0; remoteAt = android.os.SystemClock.elapsedRealtime(); remoteIndex = c.currentMediaItemIndex
    }

    /** Lo que hay aquí, en el formato del canal local (ver LinkedPlayback «transfer»). */
    private fun transferState(p: Player, playing: Boolean, radioSeed: String?): JSONObject {
        val order = p.queueOrder()
        val current = order.indexOf(p.currentMediaItemIndex)
        val manual = publishedManualIndices(p, order, current)
        return JSONObject()
            .put("id", p.currentMediaItem?.mediaId).put("index", current).put("position", p.currentPosition.coerceAtLeast(0))
            .put("playing", playing).put("shuffle", localShuffleEnabled()).put("loop", _loopMode.value != LoopMode.Off)
            .put("radioSeed", radioSeed)
            // De dónde viene, para que el ordenador lo siga mostrando.
            .put("sourceKind", _source.value?.kind).put("sourceTitle", _source.value?.title).put("sourceLocal", _source.value?.local)
            .put("queue", JSONArray(order.map { i ->
                val item = p.getMediaItemAt(i)
                val m = item.mediaMetadata
                JSONObject().put("id", item.mediaId).put("title", m.title?.toString().orEmpty()).put("manual", i in manual)
                    .put("artist", m.artist?.toString().orEmpty()).put("artwork", m.artworkUri?.toString())
                    .put("artistId", m.extras?.getStringArray(ARTIST_IDS)?.firstOrNull()?.ifEmpty { null })
            }))
    }

    internal fun localRadioSeed(): String? = controller?.sessionExtras?.getString(SESSION_RADIO_SEED)
    internal fun localShuffleEnabled(): Boolean = controller?.shuffleModeEnabled == true || _shuffle.value

    private fun publishedManualIndices(p: Player, order: List<Int>, current: Int): Set<Int> {
        val extras = (p as? MediaController)?.sessionExtras
        val indices = extras?.getIntArray(SESSION_MANUAL_QUEUE)
        if (indices?.isEmpty() == true) return emptySet()
        if (indices?.getOrNull(0) == p.currentMediaItemIndex && indices.getOrNull(1) == order.size) {
            val marked = indices.drop(2).toHashSet()
            return order.drop(current + 1).takeWhile { it in marked }.toSet()
        }
        return pendingManualIndices(p, order, current)
    }

    private var remoteQueue: Pair<JSONArray, List<QueueEntry>>? = null
    private var remoteQueueKey: Triple<List<QueueEntry>, Int, Boolean>? = null

    /** Muestra y controla lo que suena en el ordenador ([state]: su estado periódico). */
    fun showRemote(state: JSONObject, target: Mirror) {
        mirror = target
        val id = state.optString("id").takeUnless { it.isBlank() || it == "null" }
        val now = android.os.SystemClock.elapsedRealtime()
        if (pendingId != null) { if (id != pendingId && now < pendingUntil) return; pendingId = null }
        fun JSONObject.text(key: String) = optString(key).takeUnless { it == "null" }.orEmpty()
        val array = state.optJSONArray("queue")
        // La cola del ordenador llega una vez y se reutiliza mientras no cambie (ver StateOutbox).
        val all = remoteQueue?.takeIf { it.first === array }?.second
            ?: array?.let { entries ->
                List(entries.length()) { i ->
                    val entry = entries.getJSONObject(i)
                    QueueEntry(
                        index = i,
                        id = entry.text("id"),
                        title = entry.text("title"),
                        artist = entry.text("artist"),
                        artwork = entry.text("artwork").ifBlank { null },
                        artistId = entry.text("artistId").ifBlank { null },
                        manual = entry.optBoolean("manual"),
                    )
                }.also { remoteQueue = entries to it }
            }.orEmpty()
        val index = state.optInt("index").coerceAtLeast(0)
        val loop = state.optBoolean("loop")
        val artist = state.text("artist")
        _state.value = NowPlaying(
            id = id, title = state.text("title"), artist = artist, artists = listOf(artist to state.text("artistId").ifBlank { null }),
            // El ordenador manda la miniatura de su lista (pequeña): aquí se pinta a pantalla completa.
            artwork = state.text("artwork").ifBlank { null }?.resize(ARTWORK_PX), playing = state.optBoolean("playing"), buffering = state.optBoolean("buffering"),
            durationMs = state.optLong("duration").coerceAtLeast(0), upNext = (all.size - index - 1).coerceAtLeast(0), index = index,
        )
        val nextQueue = if (remoteQueueKey == Triple(all, index, loop)) {
            _queue.value
        } else {
            remoteQueueKey = Triple(all, index, loop)
            all.drop(index + 1) + (if (loop) all.take(index) else emptyList())
        }
        if (_queue.value !== nextQueue && _queue.value != nextQueue) _queue.value = nextQueue
        val nextPrev = all.getOrNull(index - 1)
        if (_previous.value != nextPrev) _previous.value = nextPrev
        _remoteWholeTracks.value = if (state.has("wholeTracks")) state.optBoolean("wholeTracks") else null
        _shownShuffle.value = state.optBoolean("shuffle")
        _shownLoop.value = if (loop) LoopMode.All else LoopMode.Off
        _shownSource.value = state.text("sourceTitle").takeIf { it.isNotBlank() }?.let { Source(state.text("sourceKind").ifBlank { "Lista" }, it) }
        remotePosition = state.optLong("position").coerceAtLeast(0); remoteAt = now; remoteIndex = index
    }

    /** Vuelve a mostrar lo de este teléfono. */
    fun hideRemote() {
        if (mirror == null) return
        mirror = null; pendingId = null; remoteQueueKey = null
        _remoteWholeTracks.value = null
        _state.value = _localState.value
        _queue.value = localQueue; _previous.value = localPrevious
        _shownSource.value = _source.value; _shownShuffle.value = _shuffle.value; _shownLoop.value = _loopMode.value
    }

    /** Lo que llega del otro dispositivo se hace siempre en este teléfono, aunque se muestre el ordenador. */
    fun <T> here(block: () -> T): T { val m = mirror; mirror = null; try { return block() } finally { mirror = m } }

    private fun remotePosition(): Long {
        val s = _state.value
        val run = if (s.playing) android.os.SystemClock.elapsedRealtime() - remoteAt else 0L
        return (remotePosition + run).coerceIn(0, s.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
    }

    private fun songJson(song: SongItem) = JSONObject().put("id", song.id).put("title", song.title)
        .put("artist", song.artists.joinToString { it.name }).put("artwork", song.thumbnail).put("artistId", song.artists.firstOrNull()?.id)

    /** Suena la lista entera (un álbum, una playlist), sin radio: desde [start] o, si es null, desde el principio. */
    override fun playAll(songs: List<SongItem>, start: Int?, from: YTItem?) {
        _source.value = from?.let { f -> Source(when (f) { is AlbumItem -> "Álbum"; is ArtistItem -> "Artista"; else -> "Lista" }, f.title, f) }
        playList(from?.id, songs.map(SongItem::toMediaItem), List(songs.size) { null }, start)
    }

    /** Empieza al instante y añade más canciones del artista cuando llegan sus álbumes. */
    fun playArtist(songs: List<SongItem>, start: Int?, artist: ArtistItem, albums: List<AlbumItem>) {
        playAll(songs, start, artist)
        scope.launch(Dispatchers.Main) {
            val more = ArtistTracks.more(artist, songs, albums)
            shuffling?.join()
            if ((_source.value?.item as? ArtistItem)?.id != artist.id || currentListId != artist.id) return@launch
            withController { c ->
                if ((_source.value?.item as? ArtistItem)?.id != artist.id || currentListId != artist.id) return@withController
                val present = (0 until c.mediaItemCount).mapTo(HashSet()) { c.getMediaItemAt(it).mediaId }
                val extra = more.filter { present.add(it.id) }.map(SongItem::toMediaItem)
                if (extra.isNotEmpty()) {
                    original = original.orEmpty() + extra
                    ages = ages.orEmpty() + List(extra.size) { null }
                    c.addMediaItems(if (_shuffle.value) extra.shuffled() else extra)
                }
            }
        }
    }

    /** Recibe una sesión sin sonar hasta colocar la posición y confirmar la transferencia. */
    fun prepareTransfer(
        songs: List<SongItem>,
        index: Int,
        positionMs: Long,
        shuffled: Boolean,
        manualIndices: Set<Int> = emptySet(),
        radioSeed: String? = null,
        source: Source? = null,
    ) = withController { c ->
        shuffling?.cancel(); currentListId = null; queueEpoch++
        _shuffle.value = shuffled
        val request = MediaItem.RequestMetadata.Builder().setExtras(Bundle().apply {
            putBoolean("oto_exact_transfer", true)
            putString(SESSION_RADIO_SEED, radioSeed)
        }).build()
        val items = songs.mapIndexed { i, song ->
            val item = song.toMediaItem().let { if (i in manualIndices) it.markManual() else it }
            if (i == 0) item.buildUpon().setRequestMetadata(request).build() else item
        }
        original = items; ages = List(items.size) { null }
        queueTouched = false
        c.playWhenReady = false
        c.setMediaItems(items, index.coerceIn(items.indices), positionMs)
        c.prepare()
        _source.value = source
    }

    /** Una lista tuya, tal y como se ve ([newestFirst]: lo último que entró, arriba). */
    override fun playLocal(list: LocalPlaylist, start: Int?, newestFirst: Boolean) {
        if (list.songs.isEmpty()) return
        // Las hechas con lo tuyo no se guardan: no hay a dónde volver desde lo que suena.
        val smart = list.id.startsWith(Smart.PREFIX)
        _source.value = Source(
            when { smart -> "Hecha con lo tuyo"; list.id.startsWith("folder:") -> "Tu carpeta"; list.id == "downloads" -> "Tus descargas"; else -> "Tu lista" },
            list.name, local = list.id.takeUnless { smart },
        )
        val n = list.songs.size
        val age = { i: Int -> if (n == 1) 0f else (if (newestFirst) i else n - 1 - i) / (n - 1f) }
        playList(list.id, list.songs.map { h -> h.toSong().toMediaItem() }, List(n) { age(it) }, start)
    }

    /**
     * Con el aleatorio puesto, la tocada ([start]) suena la primera y el resto barajado; «Reproducir», todo barajado.
     * Barajar una lista de miles lleva unos milisegundos: se hace fuera del hilo de la interfaz.
     */
    private fun playList(listId: String?, items: List<MediaItem>, itemAges: List<Float?>, start: Int?) {
        currentListId = listId
        queueEpoch++
        val mode = listId?.let { _modes.value[it] } ?: PlaylistMode(_defaultShuffle.value, defaultLoopMode())
        _shuffle.value = mode.shuffle
        _loopMode.value = mode.loop
        if (listId != null && listId !in _modes.value) saveMode(listId, mode)
        original = items
        ages = itemAges
        queueTouched = false
        shuffling?.cancel()
        if (!_shuffle.value) return withController { setList(it, items, start ?: 0) }
        val shuffleItems = shuffleItems(items.indices.toList())
        shuffling = scope.launch {
            val order = Shuffle.order(shuffleItems, start, liked, heardAt)
            withContext(Dispatchers.Main) { withController { setList(it, order.map(items::get), 0) } }
        }
    }

    private fun setList(c: MediaController, items: List<MediaItem>, start: Int) {
        // Antes que la cola: el servicio mira el bucle al recibirla para decidir si seguirá con parecidas.
        // La app ya entrega la cola ordenada; Auto puede haber activado el aleatorio nativo antes.
        c.shuffleModeEnabled = false
        c.repeatMode = repeatModeOf(_loopMode.value)
        c.setMediaItems(items, start, 0)
        start(c, radioSeed = items.singleOrNull()?.mediaId)
    }

    /**
     * Pone o quita el aleatorio de [listId] (o de la lista que suena); si es la que suena, se rehace lo que queda
     * detrás de la actual. Al ponerlo, lo que ya sonó de la lista en esta vuelta se queda para el final, y la
     * siguiente no es del mismo artista que la actual.
     */
    override fun setShuffle(on: Boolean) = setShuffle(on, null)

    fun setShuffle(on: Boolean, listId: String?, temporary: Boolean = false) {
        if (listId == null) mirror?.let { m -> _shownShuffle.value = on; return m.send(if (temporary) "queueShuffle" else "shuffle") { it.put("value", on) } }
        val id = listId ?: currentListId
        if (!temporary && id != null) {
            // No guardar indirectamente una repetición que solo se eligió en la cola.
            val loop = _modes.value[id]?.loop ?: defaultLoopMode()
            saveMode(id, PlaylistMode(on, loop))
        }
        if (listId != null && listId != currentListId) return
        _shuffle.value = on
        queueTouched = false
        shuffling?.cancel()
        withController { c ->
            if (c.shuffleModeEnabled) {
                c.shuffleModeEnabled = on
                return@withController
            }
            val items = original ?: return@withController
            val current = c.currentMediaItem ?: return@withController
            val others = items.indices.filter { i -> items[i].mediaId != current.mediaId }
            fun applyOrder(controller: MediaController, ids: List<String>) {
                val start = controller.currentMediaItemIndex + 1
                if (controller.shuffleModeEnabled) return
                val order = controller.queueOrder()
                val manualIndices = publishedManualIndices(controller, order, start - 1)
                val end = start + manualIndices.size
                val manual = (start until end).map(controller::getMediaItemAt).map { if (it.isManual) it else it.markManual() }
                val rest = (end until controller.mediaItemCount).map(controller::getMediaItemAt).map { if (it.isManual) it.clearManual() else it }
                val (listed, extra) = rest.partition { !it.isAuto }
                val rank = ids.withIndex().associate { (index, id) -> id to index }
                controller.replaceMediaItems(start, controller.mediaItemCount,
                    manual + listed.sortedBy { rank[it.mediaId] ?: Int.MAX_VALUE } + extra)
            }
            if (!on) return@withController applyOrder(c, items.map { it.mediaId })
            val played = (0 until c.currentMediaItemIndex).mapTo(HashSet()) { c.getMediaItemAt(it).mediaId }
            val shuffleItems = shuffleItems(others)
            shuffling = scope.launch {
                val order = Shuffle.order(shuffleItems, null, liked, heardAt, played = played, after = current.mediaMetadata.artist?.toString())
                withContext(Dispatchers.Main) {
                    withController { c2 ->
                        // Si entretanto cambió de canción, lo barajado ya no vale.
                        if (original !== items || c2.currentMediaItem?.mediaId != current.mediaId) return@withController
                        applyOrder(c2, order.map { items[others[it]].mediaId })
                    }
                }
            }
        }
    }

    /** Pasa al siguiente estado del bucle: apagado -> lista entera -> una canción -> apagado. */
    fun cycleLoop(temporary: Boolean = false) {
        // El ordenador solo tiene bucle de lista: se enciende o se apaga.
        if (mirror != null) return setLoop(if (_shownLoop.value == LoopMode.Off) LoopMode.All else LoopMode.Off, temporary)
        // La radio no tiene lista que repetir: solo la canción que suena.
        if (isRadio()) return setLoop(if (_loopMode.value == LoopMode.Off) LoopMode.One else LoopMode.Off, temporary)
        val next = when (_loopMode.value) {
            LoopMode.Off -> LoopMode.All
            LoopMode.All -> LoopMode.One
            LoopMode.One -> LoopMode.Off
        }
        setLoop(next, temporary)
    }

    /** Pone el bucle de la lista que suena en el modo indicado y lo recuerda para esa lista. */
    override fun setLoop(on: Boolean) = setLoop(if (on) LoopMode.All else LoopMode.Off)

    fun setLoop(mode: LoopMode, temporary: Boolean = false) {
        mirror?.let { m -> _shownLoop.value = mode; return m.send(if (temporary) "queueLoop" else "loop") { it.put("value", mode != LoopMode.Off) } }
        _loopMode.value = mode
        if (!temporary) currentListId?.let { id ->
            val shuffle = _modes.value[id]?.shuffle ?: _defaultShuffle.value
            saveMode(id, PlaylistMode(shuffle, mode))
        }
        if (original != null || isRadio()) withController { it.repeatMode = repeatModeOf(mode) }
    }

    private fun isRadio() = original == null && _source.value?.kind == "Radio"

    private fun defaultLoopMode() = if (_defaultLoop.value) LoopMode.All else LoopMode.Off

    private fun saveMode(id: String, mode: PlaylistMode) {
        _modes.value = _modes.value + (id to mode)
        scope.launch { prefs.setPlaylistMode(id, mode) }
    }

    private fun repeatModeOf(mode: LoopMode) = when (mode) {
        LoopMode.Off -> Player.REPEAT_MODE_OFF
        LoopMode.All -> Player.REPEAT_MODE_ALL
        LoopMode.One -> Player.REPEAT_MODE_ONE
    }

    private fun shuffleItems(indices: List<Int>) = indices.map { i ->
        val m = original!![i]
        Shuffle.Item(m.mediaId, m.mediaMetadata.artist?.toString().orEmpty(), ages.getOrNull(i))
    }

    /**
     * El DJ (ver [io.github.iaguito22.oto.dj.Dj]): lo elige el servicio, de una en una. [onFail]: aún no sabe nada de
     * ti (no hay listas, Me gusta ni historial).
     */
    override fun playDj(onFail: () -> Unit) = playDj(DjMode.Club, onFail)

    fun playDjAdhd(onFail: () -> Unit = {}) = playDj(DjMode.Adhd, onFail)

    fun playDjClub(onFail: () -> Unit = {}) = playDj(DjMode.Club, onFail)

    fun playDj(requestedMode: DjMode, onFail: () -> Unit = {}) {
        val mode = requestedMode.sessionMode
        mirror?.let { return it.send("dj") { json -> json.put("mode", mode.name) } }
        _djMode.value = mode
        scope.launch { prefs.setDjMode(mode) }
        playDjHere(mode, onFail)
    }

    fun setStemMixMode(mode: StemMixMode) {
        _stemMixMode.value = mode
        scope.launch { prefs.setStemMixMode(mode) }
    }

    fun downloadStemModel() {
        scope.launch {
            if (!app.allowStemDownload()) {
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context, "Con ahorro de datos, descarga la IA en una red sin límite de datos.", android.widget.Toast.LENGTH_LONG).show()
                }
                return@launch
            }
            app.stemModelManager.startDownload(scope)
        }
    }

    fun cancelStemModelDownload() {
        app.stemModelManager.cancelDownload()
    }

    fun deleteStemModel() {
        app.stemModelManager.deleteModel()
    }

    fun setDjMood(mood: DjMood) {
        _djMood.value = mood
        scope.launch { prefs.setDjMood(mood) }
        if (mirror != null) return
        controller?.sendCustomCommand(SessionCommand(DJ_MOOD_COMMAND, Bundle.EMPTY), Bundle().apply { putString(EXTRA_DJ_MOOD, mood.name) })
    }

    fun setDjMode(requestedMode: DjMode, temporary: Boolean = false) {
        val mode = requestedMode.sessionMode
        _djMode.value = mode
        if (_source.value?.kind == "DJ") _source.value = djSource(mode)
        if (!temporary) {
            savedDjMode = mode
            scope.launch { prefs.setDjMode(mode) }
        }
        if (mirror != null) return
        controller?.sendCustomCommand(SessionCommand(DJ_MODE_COMMAND, Bundle.EMPTY), Bundle().apply { putString(EXTRA_DJ_MODE, mode.name) })
    }

    /** Se ciñe a un género tuyo (null: todo). Si el DJ ya suena, la próxima ya es de él. */
    fun setDjGenre(name: String?, temporary: Boolean = false) {
        _djGenre.value = name
        if (!temporary) {
            savedGenre = name
            scope.launch { prefs.setDjGenre(name) }
        }
        if (mirror != null) return
        controller?.sendCustomCommand(SessionCommand(DJ_GENRE_COMMAND, Bundle.EMPTY), Bundle().apply { putString(EXTRA_DJ_GENRE, name.orEmpty()) })
    }

    /** Salta el ambiente que pincha el DJ: pasa ya a una canción de otra tanda, lejos de esta. */
    fun skipDjTanda() {
        if (mirror != null || _source.value?.kind != "DJ") return
        controller?.sendCustomCommand(SessionCommand(DJ_SKIP_COMMAND, Bundle.EMPTY), Bundle.EMPTY)
    }

    /** Anula el recorte ADHD solo para la canción que está sonando («Oír esta entera»). */
    fun playDjFullOnce() {
        if (mirror != null || _source.value?.kind != "DJ") return
        _djFullOnce.value = true
        controller?.sendCustomCommand(SessionCommand(DJ_FULL_ONCE_COMMAND, Bundle.EMPTY), Bundle.EMPTY)
    }

    /** Veta un tema en NextUp del DJ y lo reemplaza al instante en cola y en la lista. */
    fun vetoDjNextUp(trackId: String) {
        if (mirror != null || _source.value?.kind != "DJ" || trackId.isBlank()) return
        controller?.sendCustomCommand(
            SessionCommand(DJ_VETO_COMMAND, Bundle.EMPTY),
            Bundle().apply { putString(EXTRA_DJ_TRACK_ID, trackId) },
        )
    }

    /** Arranca el DJ usando [song] como semilla inicial («Arrancar DJ desde aquí»). */
    fun playDjFrom(song: SongItem, requestedMode: DjMode = savedDjMode, onFail: () -> Unit = {}) {
        val mode = requestedMode.sessionMode
        mirror?.let { return it.send("dj") { json -> json.put("mode", mode.name) } }
        _djMode.value = mode
        scope.launch { prefs.setDjMode(mode) }
        withController { c ->
            shuffling?.cancel()
            val before = _source.value
            val beforeId = currentListId
            queueEpoch++
            currentListId = null
            _source.value = djSource(mode)
            original = null
            _loopMode.value = LoopMode.Off
            c.repeatMode = Player.REPEAT_MODE_OFF
            val args = Bundle().apply {
                putString(EXTRA_DJ_TRACK_ID, song.id)
                putString(EXTRA_DJ_TITLE, song.title)
                putString(EXTRA_DJ_ARTIST, song.artists.joinToString(", ") { it.name })
                putStringArrayList(EXTRA_DJ_ARTISTS, ArrayList(song.artists.map { it.name }))
                putStringArrayList(EXTRA_DJ_ARTIST_IDS, ArrayList(song.artists.map { it.id.orEmpty() }))
                song.thumbnail.takeIf { it.isNotBlank() }?.let { putString(EXTRA_DJ_ARTWORK, it) }
                song.duration?.let { putInt(EXTRA_DJ_SECONDS, it) }
                putString(EXTRA_DJ_MODE, mode.name)
            }
            val result = c.sendCustomCommand(SessionCommand(DJ_START_FROM_COMMAND, Bundle.EMPTY), args)
            result.addListener({
                if (runCatching { result.get().resultCode }.getOrNull() != SessionResult.RESULT_SUCCESS) {
                    currentListId = beforeId
                    _source.value = before
                    onFail()
                }
            }, ContextCompat.getMainExecutor(context))
        }
    }

    fun reactDj(trackId: String, reaction: DjReaction) {
        if (mirror != null || _source.value?.kind != "DJ" || trackId.isBlank()) return
        controller?.sendCustomCommand(
            SessionCommand(DJ_REACT_COMMAND, Bundle.EMPTY),
            Bundle().apply {
                putString(EXTRA_DJ_TRACK_ID, trackId)
                putString(EXTRA_DJ_REACTION, reaction.name)
            },
        )
    }

    private fun djSource(mode: DjMode) = Source("DJ", when (mode) {
        DjMode.Adhd -> "DJ rápido"
        DjMode.Club -> "DJ"
        DjMode.Normal -> "Mezcla para ti"
    })

    private fun playDjHere(mode: DjMode, onFail: () -> Unit) = withController { c ->
        shuffling?.cancel()
        val before = _source.value
        val beforeId = currentListId
        queueEpoch++
        currentListId = null
        _source.value = djSource(mode)
        original = null
        _loopMode.value = LoopMode.Off
        c.repeatMode = Player.REPEAT_MODE_OFF
        val args = Bundle().apply { putString(EXTRA_DJ_MODE, mode.name) }
        val result = c.sendCustomCommand(SessionCommand(DJ_COMMAND, Bundle.EMPTY), args)
        result.addListener({
            if (runCatching { result.get().resultCode }.getOrNull() != SessionResult.RESULT_SUCCESS) {
                currentListId = beforeId
                _source.value = before
                onFail()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    override fun playNext(song: SongItem) = insertManually(song, next = true)

    override fun enqueue(song: SongItem) = insertManually(song, next = false)

    private fun insertManually(song: SongItem, next: Boolean) {
        mirror?.let { m -> return m.send("addToQueue") { it.put("next", next).put("song", songJson(song)) } }
        withController { c ->
            if (c.mediaItemCount == 0) {
                play(song)
            } else {
                val args = Bundle().apply {
                    putBundle(EXTRA_QUEUE_SONG, song.toMediaItem().toBundle())
                    putBoolean(EXTRA_QUEUE_NEXT, next)
                }
                c.sendCustomCommand(MANUAL_QUEUE_CMD, args)
            }
        }
    }

    /** Mueve una de la cola a otro sitio ([from] y [to]: posiciones en la lista del reproductor, como [QueueEntry.index]). */
    override fun move(from: Int, to: Int) {
        mirror?.let { m -> if (from != to) m.send("move") { it.put("from", from).put("to", to) }; return }
        if (from != to) queueTouched = true
        withController { if (from != to) it.moveMediaItem(from, to) }
    }

    /** Mueve [from] justo detrás de [after] (o de la que suena, si es null), o justo delante de [before]. */
    override fun place(from: Int, after: Int?, before: Int?) {
        fun target(source: Int, current: Int, after: Int?, before: Int?) = when {
            before != null -> if (source < before) before - 1 else before
            else -> (after ?: current).let { a -> if (source < a) a else a + 1 }
        }
        if (mirror != null) return move(from, target(from, remoteIndex, after, before))
        withController { c ->
            val order = c.queueOrder()
            val source = order.indexOf(from)
            if (source < 0) return@withController
            val to = target(source, order.indexOf(c.currentMediaItemIndex), after?.let(order::indexOf), before?.let(order::indexOf))
            moveInQueue(c, source, to)
        }
    }

    internal fun moveInQueue(from: Int, to: Int) = withController { moveInQueue(it, from, to) }

    private fun moveInQueue(c: MediaController, from: Int, to: Int) {
        if (from !in 0 until c.mediaItemCount || to !in 0 until c.mediaItemCount || from == to) return
        queueTouched = true
        if (c.shuffleModeEnabled) {
            c.sendCustomCommand(MOVE_SHUFFLED_CMD, Bundle().apply {
                putInt("from", from)
                putInt("to", to)
            })
        } else {
            c.moveMediaItem(from, to)
        }
    }

    /** Quita una de la cola, también de la lista que se rebaraja al tocar el aleatorio (si no, volvería). */
    override fun remove(index: Int) {
        mirror?.let { m -> if (index != remoteIndex) m.send("remove") { it.put("index", index) }; return }
        removeHere(index)
    }

    private fun removeHere(index: Int) = withController {
        if (index == it.currentMediaItemIndex) return@withController
        val id = it.getMediaItemAt(index).mediaId
        original?.indexOfFirst { m -> m.mediaId == id }?.takeIf { at -> at >= 0 }?.let { at ->
            original = original!!.filterIndexed { i, _ -> i != at }
            ages = ages.filterIndexed { i, _ -> i != at }
        }
        it.removeMediaItem(index)
    }

    /** Lo que hace falta para devolver a su sitio una canción quitada de la cola de este teléfono. */
    internal class Removed(
        val item: MediaItem,
        val spot: QueueSpot,
        val epoch: Int,
        /** Su sitio en la lista que se rebaraja, si estaba en ella. */
        val listed: Listed?,
    ) {
        class Listed(val at: Int, val item: MediaItem, val age: Float?)
    }

    /** Como [remove], pero devuelve cómo deshacerlo. Solo la cola de aquí: la del ordenador, con [removeRemote]. */
    internal fun removeWithUndo(index: Int): Removed? {
        val c = controller?.takeIf { mirror == null } ?: return null
        if (index !in 0 until c.mediaItemCount || index == c.currentMediaItemIndex) return null
        val order = c.queueOrder()
        val item = c.getMediaItemAt(index)
        val spot = QueueSpot.of(order.map { c.getMediaItemAt(it).mediaId }, order.indexOf(c.currentMediaItemIndex), order.indexOf(index))
        val listed = original?.indexOfFirst { it.mediaId == item.mediaId }?.takeIf { it >= 0 }
            ?.let { Removed.Listed(it, original!![it], ages.getOrNull(it)) }
        removeHere(index)
        return Removed(item, spot, queueEpoch, listed)
    }

    /** Vuelve a su sitio aunque la cola haya avanzado; si ya suena otra cosa, nada. */
    internal fun undoRemove(removed: Removed) {
        if (removed.epoch != queueEpoch) return
        removed.listed?.let { l ->
            original = original?.toMutableList()?.apply { add(l.at.coerceAtMost(size), l.item) }
            ages = ages.toMutableList().apply { add(l.at.coerceAtMost(size), l.age) }
        }
        withController { c ->
            c.sendCustomCommand(RESTORE_QUEUE_CMD, removed.spot.toBundle().apply { putBundle(EXTRA_QUEUE_SONG, removed.item.toBundle()) })
        }
    }

    /**
     * Quita [entry] de la cola del ordenador. Se le manda al acabar el plazo de «Deshacer», y su cola ha podido
     * avanzar: se busca dónde está ahora. Si ya suena o ya no está, nada.
     */
    internal fun removeRemote(entry: QueueEntry) {
        if (mirror == null) return
        _queue.value.nearest(entry)?.let { remove(it.index) }
    }

    /** Para el temporizador: si lo que suena es el ordenador, se pausa él. */
    internal fun pauseRemote() {
        mirror?.takeIf { _state.value.playing }?.send("pause")
    }

    internal fun setLocalPlaying(playing: Boolean) = withController { it.playWhenReady = playing }

    override fun toggle() {
        mirror?.let { m ->
            // Se nota al instante; la confirmación llega con su siguiente estado.
            _state.value = _state.value.let { s -> remotePosition = remotePosition(); remoteAt = android.os.SystemClock.elapsedRealtime(); s.copy(playing = !s.playing) }
            return m.send("toggle")
        }
        withController { if (it.playWhenReady) it.pause() else it.play() }
    }
    override fun next() { mirror?.let { return it.send("next") }; withController { it.seekToNextMediaItem() } }
    /** A la anterior si esta acaba de empezar; si no (o no hay anterior), al principio de esta. Ver [restarts]. */
    override fun previous() {
        mirror?.let { return it.send("previous") }
        withController { if (restarts()) it.seekTo(0) else it.seekToPreviousMediaItem() }
    }
    /** Si «anterior» ahora volvería al principio de esta: pasados [RESTART_MS], o sin anterior. Barata, se lee en cada fotograma. */
    override fun restarts(): Boolean {
        if (mirror != null) return remotePosition() > RESTART_MS || remoteIndex <= 0
        return controller?.let { it.currentPosition > RESTART_MS || !it.hasPreviousMediaItem() } ?: true
    }
    override fun seekTo(ms: Long) {
        mirror?.let { m -> remotePosition = ms.coerceAtLeast(0); remoteAt = android.os.SystemClock.elapsedRealtime(); return m.send("seek") { it.put("position", ms.coerceAtLeast(0)) } }
        withController { it.seekTo(ms) }
    }
    override fun skipTo(index: Int) {
        mirror?.let { m -> return m.send("skip") { it.put("index", index) } }
        withController { it.seekToDefaultPosition(index) }
    }

    /** Posición en ms; barata, pensada para leerse en cada fotograma. */
    override fun position(): Long = if (mirror != null) remotePosition() else controller?.currentPosition ?: 0L

    private fun withController(action: (MediaController) -> Unit) {
        controller?.let(action) ?: run { pending += action; connect() }
    }

    private var lastPublishedManual = intArrayOf()

    private val controllerListener = object : MediaController.Listener {
        override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
            applyDjSessionExtras(extras)
            val manual = extras.getIntArray(SESSION_MANUAL_QUEUE) ?: intArrayOf()
            if (!manual.contentEquals(lastPublishedManual)) {
                lastPublishedManual = manual
                publishQueue(controller)
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            publish(player)
            if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) publishQueue(player)
        }
    }

    private fun applyDjSessionExtras(extras: Bundle) {
        val sessionTanda = extras.getString(SESSION_DJ_TANDA)
        val itemTanda = controller?.currentMediaItem?.mediaMetadata?.extras?.getString(DJ_TANDA)
        _djTanda.value = itemTanda ?: sessionTanda
        _djFullOnce.value = extras.getBoolean(SESSION_DJ_FULL_ONCE, false)
        _djNextUp.value = DjSessionCodec.decodeNextUp(extras.getString(SESSION_DJ_NEXT_UP))
        _mixing.value = extras.getBoolean(SESSION_DJ_MIXING, false)
        _djMix.value = NextMix.from(extras)
        _djNextTransitionStyle.value = DjBridgeStyle.fromId(extras.getString(SESSION_DJ_NEXT_STYLE))
    }

    private fun publish(p: Player) {
        val item = p.currentMediaItem
        // Los del propio MediaItem, no p.mediaMetadata: al pasar de canción, el controlador da un instante el id
        // nuevo con los metadatos de la anterior (y la carátula vieja entraba como si fuera la nueva).
        val meta = item?.mediaMetadata ?: p.mediaMetadata
        _localState.value = NowPlaying(
            id = item?.mediaId,
            title = meta.title?.toString().orEmpty(),
            artist = meta.artist?.toString().orEmpty(),
            artists = meta.extras?.let { e ->
                val names = e.getStringArray(ARTIST_NAMES) ?: return@let null
                val ids = e.getStringArray(ARTIST_IDS)
                names.mapIndexed { i, n -> n to ids?.getOrNull(i)?.ifEmpty { null } }
            } ?: listOf(meta.artist?.toString().orEmpty() to null),
            album = meta.albumTitle?.toString(),
            artwork = meta.artworkUri?.toString(),
            playing = p.isPlaying,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            durationMs = p.duration.takeIf { it > 0 } ?: meta.durationMs ?: 0L,
            upNext = (p.mediaItemCount - p.currentMediaItemIndex - 1).coerceAtLeast(0),
            index = p.currentMediaItemIndex,
            error = p.playerError?.errorCodeName,
        )
        val sessionExtras = (p as? MediaController)?.sessionExtras ?: controller?.sessionExtras
        val itemTanda = item?.mediaMetadata?.extras?.getString(DJ_TANDA)
        val sessionTanda = sessionExtras?.getString(SESSION_DJ_TANDA)
        _djTanda.value = itemTanda ?: sessionTanda
        _mixing.value = sessionExtras?.getBoolean(SESSION_DJ_MIXING, false) ?: false
        _djMix.value = sessionExtras?.let(NextMix::from)
        _djNextTransitionStyle.value = DjBridgeStyle.fromId(sessionExtras?.getString(SESSION_DJ_NEXT_STYLE))
        _djFullOnce.value = sessionExtras?.getBoolean(SESSION_DJ_FULL_ONCE, false) ?: false
        if (_djTanda.value == null && sessionExtras == null) {
            _djNextUp.value = emptyList()
        }
        if (mirror == null) _state.value = _localState.value
    }

    private fun publishQueue(p: Player) {
        // En bucle, detrás de la última vuelve la primera.
        val order = p.queueOrder()
        val current = order.indexOf(p.currentMediaItemIndex)
        val manual = publishedManualIndices(p, order, current)
        val all = order.map { entry(p, it, it in manual) }
        _sessionQueue.value = all
        val wrap = if (p.repeatMode == Player.REPEAT_MODE_ALL && current > 0) all.take(current) else emptyList()
        localQueue = all.drop(current + 1) + wrap
        localPrevious = all.getOrNull(current - 1)
        if (mirror == null) { _queue.value = localQueue; _previous.value = localPrevious }
    }

    private fun entry(p: Player, i: Int, manual: Boolean): QueueEntry {
        val item = p.getMediaItemAt(i)
        return QueueEntry(
            index = i,
            id = item.mediaId,
            title = item.mediaMetadata.title?.toString().orEmpty(),
            artist = item.mediaMetadata.artist?.toString().orEmpty(),
            artwork = item.mediaMetadata.artworkUri?.toString(),
            auto = item.isAuto,
            artistId = item.mediaMetadata.extras?.getStringArray(ARTIST_IDS)?.firstOrNull()?.ifEmpty { null },
            manual = manual,
        )
    }
}

/** Pasado esto, «anterior» vuelve al principio de la que suena en vez de cambiar de canción. */
private const val RESTART_MS = 3_000L

/** Lo que la interfaz sabe de la próxima mezcla (ver [PlayerConnection.djMix]). */
data class NextMix(val startMs: Long, val switchMs: Long, val state: MixUiState?, val styleLabel: String? = null) {
    val ready: Boolean get() = state == MixUiState.Ready
    val preparing: Boolean get() = state == MixUiState.Preparing

    companion object {
        fun from(extras: Bundle): NextMix? {
            val state = MixUiState.fromId(extras.getString(SESSION_DJ_MIX_STATE))
            // «Preparando» sin plan aún: sin marca en la barra (inicio -1), pero el aviso de la cola sí.
            val start = extras.getLong(SESSION_DJ_MIX_START_MS, -1L).takeIf { it >= 0L }
                ?: return if (state == MixUiState.Preparing) NextMix(-1L, -1L, state) else null
            val switch = extras.getLong(SESSION_DJ_MIX_SWITCH_MS, -1L).takeIf { it >= start } ?: start
            return NextMix(start, switch, state, extras.getString(SESSION_DJ_MIX_LABEL))
        }
    }
}
