package io.github.iaguito22.oto

import io.github.iaguito22.oto.playback.NowPlaying
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjMood
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

private val TUTORIAL_DONE = booleanPreferencesKey("tutorial_done")
private val HISTORY = stringPreferencesKey("history")
private val PLAYLISTS = stringPreferencesKey("playlists")
private val REMAINING = booleanPreferencesKey("show_remaining")
private val LIKED = stringPreferencesKey("liked")
private val LIKE_CHANGES = stringPreferencesKey("oto_like_changes")
private val FOLLOWED = stringPreferencesKey("followed_artists")
private val UNFOLLOWED = stringSetPreferencesKey("unfollowed_artists")
private val LIKES_SENT = stringSetPreferencesKey("likes_sent")
private val SHUFFLE = booleanPreferencesKey("shuffle")
private val SORT_FLIPPED = stringSetPreferencesKey("sort_flipped")
private val PINNED = stringSetPreferencesKey("pinned")
private val FOLDERS = stringSetPreferencesKey("folders")
private val SPOTS = stringPreferencesKey("shelf_spots")
/** Las que borraste a propósito (sus ids, la última al final): solo esos borrados viajan a tus otros dispositivos. */
private val DELETED_LISTS = stringPreferencesKey("deleted_lists")
private val CLOUD = stringPreferencesKey("cloud")
private val CLOUD_SELECTION = stringPreferencesKey("cloud_selection")
private val QUALITY = stringPreferencesKey("audio_quality")
private val CAR_QUALITY = stringPreferencesKey("car_audio_quality")
private val DATA_SAVER = booleanPreferencesKey("data_saver")
private val RAM_SAVER = booleanPreferencesKey("ram_saver")
private val CHECK_UPDATES = booleanPreferencesKey("check_updates")
private val UPDATE_CHECK_TIME = longPreferencesKey("update_check_time")
private val UPDATE_RELEASE = stringPreferencesKey("update_release")
private val LOOP = booleanPreferencesKey("loop")
private val PLAYLIST_MODES = stringPreferencesKey("playlist_modes")
private val CROSSFADE = intPreferencesKey("crossfade")
private val SMART_MIX = booleanPreferencesKey("smart_mix")
private val SMART_MIX_MODE = stringPreferencesKey("smart_mix_mode")
private val STEM_INTRO_DONE = booleanPreferencesKey("stem_intro_mixing_done")
private val STEM_MIX_MODE = stringPreferencesKey("stem_mix_mode")
private val DJ_MOOD = stringPreferencesKey("dj_mood")
private val DJ_MODE = stringPreferencesKey("dj_mode")
private val DJ_GENRE = stringPreferencesKey("dj_genre")
private val ROMANIZE = booleanPreferencesKey("romanize")
private val DROP_STYLE = stringPreferencesKey("drop_style")
private val COVER_BEAT = booleanPreferencesKey("cover_beat")
private val DOWNLOAD_LISTS = stringSetPreferencesKey("download_lists")
private val DOWNLOAD_SONGS = stringPreferencesKey("download_songs")

/** Datos mínimos para guardar una lista importada en lote con [Prefs.importPlaylists]. */
data class ImportedPlaylist(
    val from: String, val name: String, val songs: List<Heard>, val at: Int, val folder: String? = null,
    /** Completa una que se guardó a medias en esta misma importación: en el orden de origen y sin quitar lo que le hayas añadido. */
    val completing: Boolean = false,
)

/** El id con el que «Me gusta» se abre y suena como si fuera una lista tuya más. */
const val LIKED_ID = "liked"

/** Lo que viene puesto: un fundido corto, que se note sin comerse los finales. */
const val DEFAULT_CROSSFADE = 3
/** Mezcla inteligente activada por defecto (curva equal-power y transición de EQ cuando hay fundido). */
const val DEFAULT_SMART_MIX = true
enum class SmartMixMode(val label: String) {
    Off("No"), FastDj("Solo en el DJ"), Always("Siempre");

    fun enabled(isFastDj: Boolean) = this == Always || (this == FastDj && isFastDj)
    fun enabled(djMode: DjMode?) = this == Always || (this == FastDj && (djMode == DjMode.Adhd || djMode == DjMode.Club))
}

/** De fábrica, también en listas y radio (Iago, 22/12); antes, solo en el DJ. Hace falta el modelo descargado. */
val DEFAULT_STEM_MIX = StemMixMode.Always

/** Uso de IA local (MDX-Net ONNX) para separar voz e instrumental en transiciones y mashups. */
enum class StemMixMode(val label: String) {
    Off("No"), DjOnly("Solo en el DJ"), Always("Siempre");

    fun allows(isDj: Boolean) = this == Always || (this == DjOnly && isDj)
}
/** Lo que dura la mezcla inteligente cuando el DJ no decide otra cosa. */
const val DEFAULT_SMART_MIX_SECONDS = 10
/** Lo que se puede elegir en Ajustes. */
val CROSSFADE_CHOICES = listOf(0, 3, 6, 10)

/** Una canción oída o guardada. Lo justo para enseñarla y volver a ponerla. */
data class Heard(val id: String, val title: String, val artist: String, val artwork: String?, val artistId: String? = null)

/** Una decisión de Oto, también cuando se quita una canción. El token desempata dos dispositivos. */
data class LikeChange(val time: Long, val token: String, val on: Boolean)

fun Heard.toSong() = SongItem(id = id, title = title, artists = listOf(Artist(artist, artistId)), thumbnail = artwork.orEmpty())

fun SongItem.toHeard() = Heard(id, title, artists.joinToString { it.name }, thumbnail, artists.firstOrNull()?.id)

fun NowPlaying.toHeard(): Heard? = id?.let { Heard(it, title, artist, artwork, artists.firstOrNull()?.second) }

/** Una lista tuya, guardada en el móvil. [from]: la lista de Spotify de la que se importó, si viene de una. */
data class LocalPlaylist(val id: String, val name: String, val songs: List<Heard>, val from: String? = null, val folder: String? = null)

/**
 * Auto: la calidad que aguante la conexión, elegida al empezar cada canción (nunca cambia a mitad); si la conexión
 * duda, antes fluida que alta. Máxima: siempre la mejor, aunque tarde más en empezar.
 */
enum class QualityMode { Auto, Max }

/**
 * Cómo se ve la gota: un aro fino del color de acento, como la huella de los Nothing, o la gota líquida. Buttons
 * la cambia por botones de siempre (anterior, pausa, siguiente; Menú, Letra y Cola) para quien no se lleva bien
 * con los gestos.
 */
enum class DropStyle { Ring, Liquid, Buttons }

/** Bucle: apagado, la lista entera o solo la canción que suena. */
enum class LoopMode {
    Off, All, One;

    /** Apagado → lista entera → una canción → apagado. */
    val next: LoopMode get() = when (this) { Off -> All; All -> One; One -> Off }
}

/** Cómo quedó el aleatorio y el bucle la última vez que se usó una lista. */
data class PlaylistMode(val shuffle: Boolean, val loop: LoopMode)

/** Lo que la app recuerda entre sesiones. */
class Prefs(
    private val store: DataStore<Preferences> = OtoDirs.dataStore("oto"),
    private val lists: DataStore<Preferences> = OtoDirs.dataStore("oto_lists") { mainStore ->
        listOf(object : DataMigration<Preferences> {
            override suspend fun shouldMigrate(currentData: Preferences) = currentData[PLAYLISTS] == null && mainStore.data.first()[PLAYLISTS] != null
            override suspend fun migrate(currentData: Preferences): Preferences =
                currentData.toMutablePreferences().apply { mainStore.data.first()[PLAYLISTS]?.let { this[PLAYLISTS] = it } }
            override suspend fun cleanUp() { mainStore.edit { it.remove(PLAYLISTS) } }
        })
    },
    /** Copias en este dispositivo. Null solo en pruebas con almacenes propios. */
    val vault: LibraryVault? = null,
) {
    // Las listas, Me gusta y el historial se decodifican una vez por cambio y se comparten: antes cada pantalla y
    // servicio que los miraba decodificaba por su cuenta los megas de JSON de tus listas (cuatro veces al abrir la app).
    private val shared = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val listsRead = LastRead<List<LocalPlaylist>>()
    private val likedRead = LastRead<List<Heard>>()
    private val likeChangesRead = LastRead<Map<String, LikeChange>>()

    val tutorialDone: Flow<Boolean> = store.data.map { it[TUTORIAL_DONE] ?: false }.distinctUntilChanged()

    suspend fun setTutorialDone(done: Boolean) {
        store.edit { it[TUTORIAL_DONE] = done }
    }

    /** A la derecha de la barra: lo que falta (-1:23) o lo que dura (3:45). */
    val showRemaining: Flow<Boolean> = store.data.map { it[REMAINING] ?: false }.distinctUntilChanged()

    suspend fun setShowRemaining(on: Boolean) {
        store.edit { it[REMAINING] = on }
    }

    private fun Preferences.readQuality(): QualityMode {
        val name = this[QUALITY]
        return QualityMode.entries.firstOrNull { it.name == name } ?: QualityMode.Auto
    }

    private fun Preferences.readDataSaver() = this[DATA_SAVER] ?: false

    suspend fun qualityAndDataSaver(): Pair<QualityMode, Boolean> =
        store.data.first().run { readQuality() to readDataSaver() }

    /** Con qué calidad suena: ver [QualityMode]. */
    val quality: Flow<QualityMode> = store.data.map { it.readQuality() }.distinctUntilChanged()

    suspend fun setQuality(mode: QualityMode) {
        store.edit { it[QUALITY] = mode.name }
    }

    /** Con qué calidad suena con Android Auto conectado; null: la misma que en el móvil ([quality]). */
    val carQuality: Flow<QualityMode?> = store.data
        .map { p -> QualityMode.entries.firstOrNull { it.name == p[CAR_QUALITY] } }
        .distinctUntilChanged()

    suspend fun setCarQuality(mode: QualityMode?) {
        store.edit { if (mode == null) it.remove(CAR_QUALITY) else it[CAR_QUALITY] = mode.name }
    }

    /** Con datos móviles, la calidad baja aunque la conexión dé para más. */
    val dataSaver: Flow<Boolean> = store.data.map { it.readDataSaver() }.distinctUntilChanged()
    val ramSaver: Flow<Boolean> = store.data.map { it[RAM_SAVER] ?: false }.distinctUntilChanged()
    suspend fun setRamSaver(on: Boolean) { store.edit { it[RAM_SAVER] = on } }

    val checkUpdates: Flow<Boolean> = store.data.map { it[CHECK_UPDATES] ?: true }.distinctUntilChanged()
    suspend fun setCheckUpdates(on: Boolean) { store.edit { it[CHECK_UPDATES] = on } }

    internal suspend fun updateCheckTime(): Long? = store.data.first()[UPDATE_CHECK_TIME]
    internal suspend fun cachedUpdateRelease(): String? = store.data.first()[UPDATE_RELEASE]
    internal suspend fun beginUpdateCheck(time: Long) {
        store.edit {
            it[UPDATE_CHECK_TIME] = time
            it.remove(UPDATE_RELEASE)
        }
    }
    internal suspend fun saveUpdateRelease(json: String?) {
        store.edit { if (json == null) it.remove(UPDATE_RELEASE) else it[UPDATE_RELEASE] = json }
    }

    suspend fun setDataSaver(on: Boolean) {
        store.edit { it[DATA_SAVER] = on }
    }

    /** Aleatorio por defecto para las listas nuevas (las ya usadas recuerdan su último estado en [playlistModes]). */
    val shuffle: Flow<Boolean> = store.data.map { it[SHUFFLE] ?: true }.distinctUntilChanged()

    suspend fun setShuffle(on: Boolean) {
        store.edit { it[SHUFFLE] = on }
    }

    /** Segundos de fundido entre canciones (0: sin fundido). Ver [io.github.iaguito22.oto.playback.Crossfade]. */
    val crossfade: Flow<Int> = store.data.map { it[CROSSFADE] ?: DEFAULT_CROSSFADE }.distinctUntilChanged()

    suspend fun setCrossfade(seconds: Int) {
        store.edit { it[CROSSFADE] = seconds }
    }

    /**
     * Mezcla inteligente tipo Apple Music: curva en S y cruce progresivo de graves. Va aparte del fundido: si está
     * activada manda ella y decide el DJ en cada mezcla; si no, se usa el fundido normal ([crossfade]).
     */
    val smartMixMode: Flow<SmartMixMode> = store.data.map { preferences ->
        SmartMixMode.entries.firstOrNull { it.name == preferences[SMART_MIX_MODE] }
            ?: if (preferences[SMART_MIX] == false) SmartMixMode.Off else SmartMixMode.Always
    }.distinctUntilChanged()

    suspend fun setSmartMixMode(mode: SmartMixMode) {
        store.edit { it[SMART_MIX_MODE] = mode.name; it[SMART_MIX] = mode != SmartMixMode.Off }
    }

    val smartMix: Flow<Boolean> = smartMixMode.map { it != SmartMixMode.Off }.distinctUntilChanged()

    /** Modo de separación vocal con IA local (MDX-Net ONNX). */
    val stemMixMode: Flow<StemMixMode> = store.data.map { preferences ->
        StemMixMode.entries.firstOrNull { it.name == preferences[STEM_MIX_MODE] } ?: DEFAULT_STEM_MIX
    }.distinctUntilChanged()

    /** Solo en la primera apertura tras actualizar. Las instalaciones nuevas tienen su bienvenida. */
    suspend fun shouldOfferStems(updating: Boolean): Boolean {
        val saved = store.data.first()
        if (saved[STEM_INTRO_DONE] == true) return false
        if (!updating) finishStemIntro(null)
        // En la novedad, la mezcla inteligente parte de «No» salvo que ya se hubiera elegido (Iago, 20/12).
        else if (saved[SMART_MIX_MODE] == null && saved[SMART_MIX] == null) setSmartMixMode(SmartMixMode.Off)
        return updating
    }

    suspend fun finishStemIntro(mode: StemMixMode?) {
        store.edit {
            if (mode != null) it[STEM_MIX_MODE] = mode.name
            it[STEM_INTRO_DONE] = true
        }
    }

    suspend fun setStemMixMode(mode: StemMixMode) {
        store.edit { it[STEM_MIX_MODE] = mode.name }
    }

    /** Mood activo del DJ (ver [DjMood]). */
    val djMood: Flow<DjMood> = store.data
        .map { p -> DjMood.entries.firstOrNull { it.name == p[DJ_MOOD] } ?: DjMood.Auto }
        .distinctUntilChanged()

    suspend fun setDjMood(mood: DjMood) {
        store.edit { it[DJ_MOOD] = mood.name }
    }

    /** Género al que se ciñe el DJ (ver [io.github.iaguito22.oto.dj.GenreStore.top]); null: todo lo tuyo. */
    val djGenre: Flow<String?> = store.data.map { it[DJ_GENRE]?.ifEmpty { null } }.distinctUntilChanged()

    suspend fun setDjGenre(name: String?) {
        store.edit { it[DJ_GENRE] = name.orEmpty() }
    }

    /** Modo de sesión del DJ: normal o DJ rápido (ADHD) por segmentos cortos. */
    val djMode: Flow<DjMode> = store.data
        .map { p -> DjMode.fromSessionName(p[DJ_MODE]) ?: DjMode.Club }
        .distinctUntilChanged()

    suspend fun setDjMode(mode: DjMode) {
        store.edit { it[DJ_MODE] = mode.name }
    }

    /** Bucle por defecto para las listas nuevas; si no, al acabar siguen canciones parecidas. */
    val loop: Flow<Boolean> = store.data.map { it[LOOP] ?: false }.distinctUntilChanged()

    suspend fun setLoop(on: Boolean) {
        store.edit { it[LOOP] = on }
    }

    /** El último estado de aleatorio y bucle de cada lista que ya se ha usado. */
    val playlistModes: Flow<Map<String, PlaylistMode>> = store.data.map { it[PLAYLIST_MODES] }.distinctUntilChanged()
        .map(::decodeModes).flowOn(Dispatchers.Default).shareIn(shared, SharingStarted.WhileSubscribed(5_000), 1)

    suspend fun setPlaylistMode(id: String, mode: PlaylistMode) {
        store.edit { p -> p[PLAYLIST_MODES] = encodeModes(decodeModes(p[PLAYLIST_MODES]) + (id to mode)) }
    }

    private suspend fun renamePlaylistMode(old: String, new: String?) {
        store.edit { p ->
            val modes = decodeModes(p[PLAYLIST_MODES])
            val prev = modes[old] ?: return@edit
            p[PLAYLIST_MODES] = encodeModes(if (new != null) (modes - old) + (new to prev) else modes - old)
        }
    }

    /** La letra en otra escritura (japonés, coreano…) lleva debajo cómo se lee. */
    val romanize: Flow<Boolean> = store.data.map { it[ROMANIZE] ?: true }.distinctUntilChanged()

    suspend fun setRomanize(on: Boolean) {
        store.edit { it[ROMANIZE] = on }
    }

    /** Ver [DropStyle]. Lo que viene puesto es el aro: con él la pantalla queda más limpia. */
    val dropStyle: Flow<DropStyle> = store.data
        .map { p -> DropStyle.entries.firstOrNull { it.name == p[DROP_STYLE] } ?: DropStyle.Ring }
        .distinctUntilChanged()

    suspend fun setDropStyle(style: DropStyle) {
        store.edit { it[DROP_STYLE] = style.name }
    }

    /** La carátula late un poco con los graves, como la gota. */
    val coverBeat: Flow<Boolean> = store.data.map { it[COVER_BEAT] ?: true }.distinctUntilChanged()

    suspend fun setCoverBeat(on: Boolean) {
        store.edit { it[COVER_BEAT] = on }
    }

    // ---- Descargas (ver Downloads): lo que pediste tener sin conexión ----

    /** Las listas descargadas (también [LIKED_ID]): lo que entre en ellas se descarga también. */
    val downloadLists: Flow<Set<String>> = store.data.map { it[DOWNLOAD_LISTS].orEmpty() }.distinctUntilChanged()

    suspend fun setDownloadList(id: String, on: Boolean) {
        store.edit { p -> p[DOWNLOAD_LISTS] = p[DOWNLOAD_LISTS].orEmpty().let { if (on) it + id else it - id } }
    }

    private val downloadSongsLocal = kotlinx.coroutines.flow.MutableSharedFlow<List<Heard>>(extraBufferCapacity = 8)

    /** Las canciones descargadas una a una, la última primero. */
    val downloadSongs: Flow<List<Heard>> = kotlinx.coroutines.flow.merge(
        store.data.map { it[DOWNLOAD_SONGS] }.distinctUntilChanged().map { decode(it) },
        downloadSongsLocal,
    ).distinctUntilChanged().flowOn(Dispatchers.Default).shareIn(shared, kotlinx.coroutines.flow.SharingStarted.Eagerly, 1)

    suspend fun setDownloadSong(h: Heard, on: Boolean) {
        var updated: List<Heard> = emptyList()
        store.edit { p ->
            val rest = decode(p[DOWNLOAD_SONGS]).filter { it.id != h.id }
            updated = if (on) listOf(h) + rest else rest
            p[DOWNLOAD_SONGS] = encode(updated)
        }
        downloadSongsLocal.emit(updated)
    }

    suspend fun clearDownloads() {
        store.edit { it.remove(DOWNLOAD_LISTS); it.remove(DOWNLOAD_SONGS) }
        downloadSongsLocal.emit(emptyList())
    }

    /**
     * Las listas que se ven al revés de lo normal. Lo normal: Me gusta, lo último que te gustó arriba; las demás, en el
     * orden en que entraron (como en Spotify).
     */
    val sortFlipped: Flow<Set<String>> = store.data.map { it[SORT_FLIPPED].orEmpty() }.distinctUntilChanged()

    suspend fun flipSort(id: String) {
        store.edit { p -> p[SORT_FLIPPED] = p[SORT_FLIPPED].orEmpty().let { if (id in it) it - id else it + id } }
    }

    val pinned: Flow<Set<String>> = store.data.map { it[PINNED].orEmpty() }.distinctUntilChanged()

    suspend fun togglePin(key: String) {
        store.edit { p -> p[PINNED] = p[PINNED].orEmpty().let { if (key in it) it - key else it + key } }
    }

    private suspend fun renamePin(old: String, new: String?) {
        store.edit { p ->
            val set = p[PINNED].orEmpty()
            if (old in set) p[PINNED] = set - old + listOfNotNull(new)
        }
    }

    val history: Flow<List<Heard>> = store.data.map { it[HISTORY] }.distinctUntilChanged().map { decode(it) }
        .flowOn(Dispatchers.Default).shareIn(shared, SharingStarted.Eagerly, 1)

    /** La más reciente primero, sin repetidas, hasta [HISTORY_SIZE]. */
    suspend fun addHeard(h: Heard) {
        store.edit { p ->
            val list = listOf(h) + decode(p[HISTORY]).filter { it.id != h.id }
            p[HISTORY] = encode(list.take(HISTORY_SIZE))
        }
    }

    // ---- Me gusta ----

    /** La última que te gustó, la primera. */
    val liked: Flow<List<Heard>> = store.data.map { it[LIKED] }.distinctUntilChanged().map { decodeLiked(it) }
        .flowOn(Dispatchers.Default).shareIn(shared, SharingStarted.Eagerly, 1)

    val likedIds: Flow<Set<String>> = liked.map { l -> l.mapTo(HashSet()) { it.id } }
        .shareIn(shared, SharingStarted.Eagerly, 1)

    /** «Me gusta» como lista: así se enseña y suena igual que las tuyas. */
    val likedList: Flow<LocalPlaylist> = liked.map { LocalPlaylist(LIKED_ID, "Me gusta", it) }

    /** Entra la primera o sale. */
    suspend fun setLiked(h: Heard, on: Boolean) {
        store.edit { p ->
            val rest = decodeLiked(p[LIKED]).filter { it.id != h.id }
            p[LIKED] = encodeLiked(if (on) listOf(h) + rest else rest)
            recordLikes(p, listOf(h.id), on)
        }
    }

    /** Varias a la vez (un álbum): entran las que falten, delante y en su orden; o salen todas. */
    suspend fun setLikedAll(songs: List<Heard>, on: Boolean) {
        store.edit { p ->
            val ids = songs.mapTo(HashSet()) { it.id }
            val rest = decodeLiked(p[LIKED]).filter { it.id !in ids }
            p[LIKED] = encodeLiked(if (on) songs.distinctBy { it.id } + rest else rest)
            recordLikes(p, ids, on)
        }
    }

    /** Las que aún no estaban, detrás de las que ya te gustaban (lo importado es más antiguo). */
    suspend fun addLikedAll(songs: List<Heard>) = mergeLiked(songs, respectRemovals = false)

    /** Recuperar una copia no revoca desmarcados explícitos, locales o recibidos del otro dispositivo. */
    suspend fun restoreLiked(songs: List<Heard>) = mergeLiked(songs, respectRemovals = true)

    private suspend fun mergeLiked(songs: List<Heard>, respectRemovals: Boolean) {
        store.edit { p ->
            val list = decodeLiked(p[LIKED])
            val have = list.mapTo(HashSet()) { it.id }
            val changes = decodeLikeChanges(p[LIKE_CHANGES])
            val added = songs.filter { (!respectRemovals || changes[it.id]?.on != false) && have.add(it.id) }
            p[LIKED] = encodeLiked(list + added)
            recordLikes(p, added.map { it.id }, true, recovered = respectRemovals)
        }
    }

    /** Devuelve si ahora te gusta. */
    suspend fun toggleLike(h: Heard): Boolean {
        var now = false
        store.edit { p ->
            val list = decodeLiked(p[LIKED])
            now = list.none { it.id == h.id }
            p[LIKED] = encodeLiked(if (now) listOf(h) + list else list.filter { it.id != h.id })
            recordLikes(p, listOf(h.id), now)
        }
        return now
    }

    private fun recordLikes(p: MutablePreferences, ids: Collection<String>, on: Boolean, recovered: Boolean = false) {
        if (ids.isEmpty()) return
        val changes = decodeLikeChanges(p[LIKE_CHANGES]).toMutableMap()
        // Una copia antigua no es un nuevo toque del corazón: cualquier decisión
        // explícita del otro dispositivo debe prevalecer cuando se reciban sus cambios.
        val time = if (recovered) 0L else maxOf(System.currentTimeMillis(), (changes.values.maxOfOrNull { it.time } ?: 0L) + 1)
        val token = UUID.randomUUID().toString()
        ids.forEach { changes[it] = LikeChange(time, token, on) }
        p[LIKE_CHANGES] = encodeLikeChanges(changes)
    }

    private fun decodeLikeChanges(raw: String?): Map<String, LikeChange> {
        if (raw == null) return emptyMap()
        likeChangesRead.find(raw)?.let { return it }
        LibraryReader.changes(raw)?.let { likeChangesRead.read(raw, it, sound = true); return it }
        val json = runCatching { JSONObject(raw) }.getOrNull()
        val out = HashMap<String, LikeChange>()
        json?.keys()?.forEach { id ->
            runCatching {
                val change = json.getJSONObject(id)
                out[id] = LikeChange(change.getLong("t"), change.getString("d"), change.getBoolean("on"))
            }
        }
        if (json == null || out.size != json.length()) vault?.setAside("decisiones", raw.toByteArray())
        return out
    }

    private fun encodeLikeChanges(changes: Map<String, LikeChange>): String =
        LibraryJson.writeChanges(changes).also { likeChangesRead.written(it, changes) }

    suspend fun clearLikesSent() {
        store.edit { it.remove(LIKES_SENT) }
    }

    // ---- Artistas que sigues ----

    /** Solo en Oto, como los Me gusta: seguir no toca las suscripciones de la cuenta. El último que seguiste, el primero. */
    val followed: Flow<List<FollowedArtist>> = store.data.map { it[FOLLOWED] }.distinctUntilChanged().map { decodeFollowed(it) }
        .flowOn(Dispatchers.Default).shareIn(shared, SharingStarted.Eagerly, 1)

    suspend fun setFollowed(artist: FollowedArtist, on: Boolean) {
        store.edit { p ->
            val (same, rest) = decodeFollowed(p[FOLLOWED]).partition { it.isSame(artist) }
            val ids = same.flatMapTo(HashSet(artist.ids)) { it.ids }
            p[FOLLOWED] = FollowedJson.write(if (on) listOf(artist) + rest else rest).toString()
            p[UNFOLLOWED] = p[UNFOLLOWED].orEmpty().let { if (on) it - ids else it + ids }
        }
    }

    /** Los que falten, detrás: de la cuenta o de una copia. Nunca quita ninguno ni devuelve los que dejaste de seguir. */
    suspend fun addFollowed(artists: List<FollowedArtist>) {
        store.edit { p ->
            val now = decodeFollowed(p[FOLLOWED])
            val added = newFollowed(artists, now, p[UNFOLLOWED].orEmpty())
            if (added.isNotEmpty()) p[FOLLOWED] = FollowedJson.write(now + added).toString()
        }
    }

    private fun newFollowed(artists: List<FollowedArtist>, now: List<FollowedArtist>, unfollowed: Set<String>): List<FollowedArtist> {
        val have = now.flatMapTo(HashSet(unfollowed)) { it.ids }
        return artists.filter { a -> a.ids.none { it in have }.also { have += a.ids } }
    }

    /** Como [decodeLiked]: si no se lee nada, vale la última copia. */
    private fun decodeFollowed(s: String?): List<FollowedArtist> {
        val read = FollowedJson.read(s)
        if (read.damaged) vault?.setAside("artistas", s!!.toByteArray())
        return if (read.unreadable) vault?.newest()?.followed.orEmpty() else read.value
    }

    // ---- Listas ----

    // Decodificar varios megas de JSON no puede ir en el hilo de la interfaz.
    val playlists: Flow<List<LocalPlaylist>> = lists.data.map { it[PLAYLISTS] }.distinctUntilChanged().map(::decodeLists)
        .flowOn(Dispatchers.Default).shareIn(shared, SharingStarted.Eagerly, 1)

    /** Las listas tal como están guardadas ahora: [playlists] puede ir un instante por detrás de lo recién escrito. */
    suspend fun storedPlaylists(): List<LocalPlaylist> = withContext(Dispatchers.Default) { decodeLists(lists.data.first()[PLAYLISTS]) }

    /** Los ids de todo lo que está en alguna de tus listas: para saber al momento si una canción está guardada. */
    val listedIds: Flow<Set<String>> = playlists.map { l -> l.flatMapTo(HashSet()) { p -> p.songs.map { it.id } } }
        .shareIn(shared, SharingStarted.Eagerly, 1)

    /** La nueva va la primera; devuelve su id. */
    suspend fun createPlaylist(name: String, first: Heard? = null): String = createPlaylist(name, listOfNotNull(first))

    suspend fun createPlaylist(name: String, songs: List<Heard>): String {
        val id = UUID.randomUUID().toString()
        editLists { listOf(LocalPlaylist(id, name.trim(), songs.distinctBy { it.id })) + it }
        return id
    }

    /**
     * Una lista traída de Spotify o YouTube Music. Si ya se importó antes (mismo [from]), se rehace en su sitio con lo
     * nuevo; si no, entra en la posición [at], para que un lote quede en el mismo orden que en origen.
     */
    suspend fun importPlaylist(from: String, name: String, songs: List<Heard>, at: Int, folder: String? = null) =
        importPlaylists(listOf(ImportedPlaylist(from, name, songs, at, folder)))

    /** Varias listas importadas en una sola escritura de DataStore: evita reserializar todo el JSON 30 veces seguidas. */
    suspend fun importPlaylists(batch: List<ImportedPlaylist>, merge: Boolean = false) {
        if (batch.isEmpty()) return
        editLists { initial ->
            val current = initial.toMutableList()
            for (item in batch) {
                val clean = item.songs.distinctBy { it.id }
                val idx = current.indexOfFirst { it.from == item.from }
                if (idx >= 0) {
                    val prev = current[idx]
                    current[idx] = if (item.completing) {
                        prev.copy(songs = (clean + prev.songs).distinctBy { it.id })
                    } else if (merge) {
                        prev.copy(songs = (prev.songs + clean).distinctBy { it.id })
                    } else {
                        prev.copy(name = item.name, songs = clean, folder = item.folder ?: prev.folder)
                    }
                } else {
                    current.add(
                        item.at.coerceIn(0, current.size),
                        LocalPlaylist(UUID.randomUUID().toString(), item.name, clean, item.from, item.folder),
                    )
                }
            }
            current
        }
    }

    /** Tus listas en el orden de [ids] (las que no estén, detrás, como estaban). */
    suspend fun orderLists(ids: List<String>) = editLists { l ->
        val at = ids.withIndex().associate { (i, id) -> id to i }
        l.sortedBy { at[it.id] ?: Int.MAX_VALUE }
    }

    suspend fun renamePlaylist(id: String, name: String) = editLists { l -> l.map { if (it.id == id) it.copy(name = name.trim()) else it } }

    suspend fun deletePlaylist(id: String) {
        editLists(deleting = id) { l -> l.filter { it.id != id } }
        renamePin(id, null)
        renamePlaylistMode(id, null)
        setDownloadList(id, false)
    }

    // ---- Carpetas: una carpeta es un nombre que comparten varias listas ----

    /** Las carpetas creadas con «Nueva → Carpeta»: así existen aunque aún no tengan listas. */
    val folders: Flow<Set<String>> = store.data.map { it[FOLDERS].orEmpty() }.distinctUntilChanged()

    /** Dónde van el DJ y Me gusta en la fila de arriba de Tus listas (por su clave); si no se han movido, delante. */
    val spots: Flow<Map<String, Int>> = store.data.map { it[SPOTS] }.distinctUntilChanged().map { raw ->
        raw?.split(',')?.mapNotNull { e -> e.split(':').takeIf { it.size == 2 }?.let { (k, v) -> v.toIntOrNull()?.let { k to it } } }?.toMap()
            ?: mapOf("dj" to 0, LIKED_ID to 1)
    }

    suspend fun setSpots(spots: Map<String, Int>) {
        store.edit { it[SPOTS] = spots.entries.joinToString(",") { (k, v) -> "$k:$v" } }
    }

    /** Comprobar el nombre y escribir van juntos: dos a la vez no pueden quedarse el mismo. */
    private val folderGate = Mutex()

    private suspend fun folderNames(): Set<String> =
        store.data.first()[FOLDERS].orEmpty() + storedPlaylists().mapNotNull { it.folder }

    /** false, y nada cambia, si no hay nombre o ya hay una carpeta que se llama así ([folderWithName]). */
    suspend fun createFolder(name: String): Boolean = folderGate.withLock {
        val clean = name.trim()
        if (clean.isEmpty() || folderWithName(clean, folderNames()) != null) return@withLock false
        store.edit { p -> p[FOLDERS] = p[FOLDERS].orEmpty() + clean }
        true
    }

    private suspend fun forgetFolder(old: String, new: String?) {
        store.edit { p -> p[FOLDERS] = p[FOLDERS].orEmpty() - old + listOfNotNull(new) }
    }

    /** A la carpeta [folder] (null: fuera de cualquiera). Entra la primera de las suyas. */
    suspend fun moveToFolder(id: String, folder: String?) = editLists { l ->
        val p = l.firstOrNull { it.id == id } ?: return@editLists l
        val rest = l.filter { it.id != id }
        val moved = p.copy(folder = folder?.trim()?.ifEmpty { null })
        val at = rest.indexOfFirst { it.folder == moved.folder && moved.folder != null }
        rest.toMutableList().apply { if (at >= 0) add(at, moved) else add(0, moved) }
    }

    /**
     * false, y nada cambia, si no hay nombre o ya lo tiene otra carpeta: como una carpeta es su nombre, se juntarían y no
     * habría forma de separarlas.
     */
    suspend fun renameFolder(old: String, name: String): Boolean = folderGate.withLock {
        val clean = name.trim()
        if (clean == old) return@withLock true
        if (clean.isEmpty() || folderWithName(clean, folderNames(), renaming = old) != null) return@withLock false
        editLists { l -> l.map { if (it.folder == old) it.copy(folder = clean) else it } }
        renamePin("d:$old", "d:$clean")
        renamePlaylistMode("folder:$old", "folder:$clean")
        forgetFolder(old, clean)
        true
    }

    /** Una carpeta recién deshecha, con lo necesario para que [regroup] la deje como estaba. */
    class UngroupedFolder internal constructor(
        val name: String, internal val lists: Set<String>, internal val created: Boolean, internal val pinned: Boolean, internal val mode: PlaylistMode?,
    )

    /** Deshace la carpeta: sus listas vuelven a Tus listas, no se borra ninguna. Lo devuelto sirve para arrepentirse. */
    suspend fun ungroup(folder: String): UngroupedFolder = folderGate.withLock {
        val inside = HashSet<String>()
        val p = store.data.first()
        val gone = UngroupedFolder(folder, inside, folder in p[FOLDERS].orEmpty(), "d:$folder" in p[PINNED].orEmpty(),
            decodeModes(p[PLAYLIST_MODES])["folder:$folder"])
        editLists { l -> l.map { if (it.folder == folder) { inside += it.id; it.copy(folder = null) } else it } }
        renamePin("d:$folder", null)
        renamePlaylistMode("folder:$folder", null)
        forgetFolder(folder, null)
        gone
    }

    /** Vuelve a armar una carpeta deshecha. Las listas borradas o metidas en otra carpeta mientras tanto se quedan como están. */
    suspend fun regroup(gone: UngroupedFolder) = folderGate.withLock {
        val target = folderWithName(gone.name, folderNames()) ?: gone.name
        editLists { l -> l.map { if (it.id in gone.lists && it.folder == null) it.copy(folder = target) else it } }
        store.edit { p ->
            if (gone.created && target == gone.name) p[FOLDERS] = p[FOLDERS].orEmpty() + target
            if (gone.pinned) p[PINNED] = p[PINNED].orEmpty() + "d:$target"
            if (gone.mode != null) {
                val modes = decodeModes(p[PLAYLIST_MODES])
                if ("folder:$target" !in modes) p[PLAYLIST_MODES] = encodeModes(modes + ("folder:$target" to gone.mode))
            }
        }
    }

    /** Las que falten, al final y en orden. */
    suspend fun addAllToPlaylist(id: String, songs: List<Heard>) = editLists { l ->
        l.map { p ->
            if (p.id != id) p else {
                val have = p.songs.mapTo(HashSet()) { it.id }
                p.copy(songs = p.songs + songs.filter { have.add(it.id) })
            }
        }
    }

    suspend fun removeAllFromPlaylist(id: String, ids: Set<String>) = editLists { l ->
        l.map { p -> if (p.id == id) p.copy(songs = p.songs.filter { it.id !in ids }) else p }
    }

    /** Al final, sin repetirla. false si ya estaba. */
    suspend fun addToPlaylist(id: String, song: Heard): Boolean {
        var added = false
        editLists { l ->
            l.map { p ->
                if (p.id != id || p.songs.any { it.id == song.id }) p
                else { added = true; p.copy(songs = p.songs + song) }
            }
        }
        return added
    }

    suspend fun removeFromPlaylist(id: String, songId: String) = editLists { l ->
        l.map { p -> if (p.id == id) p.copy(songs = p.songs.filter { it.id != songId }) else p }
    }

    // ---- Copia en la cuenta (ver Cloud) ----

    /** Lo que ya está subido: junto a las listas, porque pesa lo mismo que ellas. */
    val cloudSelection: Flow<String?> = lists.data.map { it[CLOUD_SELECTION] }.distinctUntilChanged()
    suspend fun setCloudSelection(value: String?) { lists.edit { if(value==null) it.remove(CLOUD_SELECTION) else it[CLOUD_SELECTION]=value } }

    suspend fun cloud(): String? = lists.data.first()[CLOUD]

    suspend fun setCloud(s: String?) {
        lists.edit { p -> if (s == null) p.remove(CLOUD) else p[CLOUD] = s }
    }

    /** Las que falten (por id) entran detrás, en el orden dado; y se suman las carpetas, fijadas y órdenes. */
    suspend fun restore(lists: List<LocalPlaylist>, folders: Set<String>, pinned: Set<String>, flipped: Set<String>) {
        editLists { l ->
            val have = l.mapTo(HashSet()) { it.id }
            l + lists.filter { have.add(it.id) }
        }
        store.edit { p ->
            p[FOLDERS] = p[FOLDERS].orEmpty() + folders
            p[PINNED] = p[PINNED].orEmpty() + pinned
            p[SORT_FLIPPED] = p[SORT_FLIPPED].orEmpty() + flipped
        }
    }

    // ---- Copias en este dispositivo (ver LibraryVault) ----

    suspend fun libraryCopy(): LibraryCopy {
        val p = store.data.first()
        val now = linkedLibrarySnapshot(p)
        return LibraryCopy(System.currentTimeMillis(), now.lists, now.likes, now.folders, now.pinned, now.flipped, history.first(),
            decodeFollowed(p[FOLLOWED]))
    }

    /** Lo que volvería con [copy]: listas que ya no están, canciones que faltan en las que sí y Me gusta que no quitaste tú. */
    suspend fun missingFrom(copy: LibraryCopy): LibraryRestore {
        val p = store.data.first()
        return missing(copy, linkedLibrarySnapshot(p))
            .copy(followed = newFollowed(copy.followed, decodeFollowed(p[FOLLOWED]), p[UNFOLLOWED].orEmpty()))
    }

    private fun missing(copy: LibraryCopy, now: io.github.iaguito22.oto.remote.LinkedLibraryState): LibraryRestore {
        val byId = now.lists.associateBy { it.id }
        val songs = LinkedHashMap<String, List<Heard>>()
        copy.lists.forEach { old ->
            val have = byId[old.id]?.songs?.mapTo(HashSet()) { it.id } ?: return@forEach
            old.songs.filter { have.add(it.id) }.takeIf { it.isNotEmpty() }?.let { songs[old.id] = it }
        }
        val liked = now.likes.mapTo(HashSet()) { it.id }
        return LibraryRestore(
            copy.lists.filter { it.id !in byId }.distinctBy { it.id }, songs,
            copy.liked.filter { now.likeChanges[it.id]?.on != false && liked.add(it.id) },
        )
    }

    /** Solo añade: nada de lo que tienes ahora se quita ni se reordena. Devuelve lo que ha vuelto, para [undoRestore]. */
    suspend fun restoreCopy(copy: LibraryCopy): LibraryRestore {
        val back = missingFrom(copy)
        if (back.isEmpty) return back
        vault?.save(libraryCopy(), before = true)
        val ids = back.lists.mapTo(HashSet()) { it.id }
        restore(back.lists, back.lists.mapNotNullTo(HashSet()) { it.folder }, copy.pinned.filterTo(HashSet()) { it in ids }, copy.flipped.filterTo(HashSet()) { it in ids })
        if (back.songs.isNotEmpty()) editLists { l ->
            l.map { p ->
                val have = p.songs.mapTo(HashSet()) { it.id }
                p.copy(songs = p.songs + back.songs[p.id].orEmpty().filter { have.add(it.id) })
            }
        }
        if (back.likes.isNotEmpty()) restoreLiked(back.likes)
        if (back.followed.isNotEmpty()) addFollowed(back.followed)
        return back
    }

    suspend fun undoRestore(back: LibraryRestore) {
        back.lists.forEach { deletePlaylist(it.id) }
        if (back.songs.isNotEmpty()) editLists { l ->
            l.map { p -> back.songs[p.id]?.let { gone -> val ids = gone.mapTo(HashSet()) { it.id }; p.copy(songs = p.songs.filter { it.id !in ids }) } ?: p }
        }
        if (back.likes.isNotEmpty()) setLikedAll(back.likes, false)
        // Deshacer no es «dejar de seguir»: la misma copia los puede volver a traer.
        if (back.followed.isNotEmpty()) store.edit { p ->
            p[FOLLOWED] = FollowedJson.write(decodeFollowed(p[FOLLOWED]).filter { a -> back.followed.none(a::isSame) }).toString()
        }
    }

    @Volatile private var listsDigestCache: Pair<String?, String?>? = null
    @Volatile private var likedDigestCache: Pair<String?, String?>? = null
    @Volatile private var likeChangesDigestCache: Pair<String?, String?>? = null

    private fun sha256Cached(raw: String?, cached: Pair<String?, String?>?, storeCache: (Pair<String?, String?>) -> Unit): String? {
        if (raw == null) return null
        if (cached != null && cached.first === raw) return cached.second
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(raw.toByteArray(Charsets.UTF_8))
        val hex = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hex[i * 2] = digits[v ushr 4]
            hex[i * 2 + 1] = digits[v and 0x0F]
        }
        val d = String(hex)
        storeCache(raw to d)
        return d
    }

    /** Versión y estado usan el mismo par de preferencias. Con [previous] a null se releen ambos tras recuperar. */
    internal suspend fun linkedLibraryIfChanged(previous: List<Any?>?): Pair<List<Any?>, io.github.iaguito22.oto.remote.LinkedLibraryState>? {
        val p = store.data.first()
        val listPrefs = lists.data.first()
        val version = linkedLibraryVersion(p, listPrefs)
        if (version == previous) return null
        return version to linkedLibrarySnapshot(p, listPrefs)
    }

    suspend fun linkedLibraryVersion(): List<Any?> = linkedLibraryVersion(store.data.first(), lists.data.first())

    private fun linkedLibraryVersion(p: Preferences, listPrefs: Preferences): List<Any?> {
        val rawLists = listPrefs[PLAYLISTS]
        val rawLiked = p[LIKED]
        val rawLikeChanges = p[LIKE_CHANGES]
        return listOf(
            sha256Cached(rawLists, listsDigestCache) { listsDigestCache = it },
            sha256Cached(rawLiked, likedDigestCache) { likedDigestCache = it },
            sha256Cached(rawLikeChanges, likeChangesDigestCache) { likeChangesDigestCache = it },
            p[FOLDERS],
            p[PINNED],
            p[SORT_FLIPPED],
        )
    }

    suspend fun linkedLibrarySnapshot(): io.github.iaguito22.oto.remote.LinkedLibraryState =
        linkedLibrarySnapshot(store.data.first())

    private suspend fun linkedLibrarySnapshot(p: Preferences): io.github.iaguito22.oto.remote.LinkedLibraryState =
        linkedLibrarySnapshot(p, lists.data.first())

    private fun linkedLibrarySnapshot(p: Preferences, listPrefs: Preferences): io.github.iaguito22.oto.remote.LinkedLibraryState {
        val rawLists = listPrefs[PLAYLISTS]
        val rawLiked = p[LIKED]
        val decodedLists = rawLists?.let { listsRead.find(it, damagedToo = true) } ?: decodeLists(rawLists)
        val decodedLiked = rawLiked?.let { likedRead.find(it, damagedToo = true) } ?: decodeLiked(rawLiked)
        return io.github.iaguito22.oto.remote.LinkedLibraryState(decodedLists, decodedLiked, p[FOLDERS].orEmpty(), p[PINNED].orEmpty(), p[SORT_FLIPPED].orEmpty(), decodeLikeChanges(p[LIKE_CHANGES]), deletedLists(listPrefs))
    }

    /** Comparar dentro de cada transacción conserva cambios locales hechos durante la recepción. */
    suspend fun applyLinkedLibrary(expected: io.github.iaguito22.oto.remote.LinkedLibraryState, newLists: List<LocalPlaylist>, likes: List<Heard>, folders: Set<String>, pinned: Set<String>, flipped: Set<String>, likeChanges: Map<String, LikeChange> = expected.likeChanges): Boolean {
        var applied = false
        lists.edit { p ->
            if (decodeLists(p[PLAYLISTS]) == expected.lists) { p[PLAYLISTS] = encodeLists(newLists); applied = true }
        }
        if (!applied) return false
        applied = false
        store.edit { p ->
            if (decodeLiked(p[LIKED]) == expected.likes && decodeLikeChanges(p[LIKE_CHANGES]) == expected.likeChanges && p[FOLDERS].orEmpty() == expected.folders && p[PINNED].orEmpty() == expected.pinned && p[SORT_FLIPPED].orEmpty() == expected.flipped) {
                p[LIKED] = encodeLiked(likes); p[FOLDERS] = folders; p[PINNED] = pinned; p[SORT_FLIPPED] = flipped; applied = true
                p[LIKE_CHANGES] = encodeLikeChanges(likeChanges)
            }
        }
        return applied
    }

    /** [deleting]: la lista que se está borrando a propósito. En la misma escritura, para que nunca falte sin explicación. */
    private suspend fun editLists(deleting: String? = null, f: (List<LocalPlaylist>) -> List<LocalPlaylist>) {
        lists.edit { p ->
            val next = f(decodeLists(p[PLAYLISTS]))
            p[PLAYLISTS] = encodeLists(next)
            val gone = deletedLists(p)
            if (deleting != null || gone.isNotEmpty()) {
                val present = next.mapTo(HashSet()) { it.id }
                val now = (gone - deleting + deleting).filterNotNull().filter { it !in present }.takeLast(DELETED_SIZE)
                if (now != gone.toList()) p[DELETED_LISTS] = now.joinToString("\n")
            }
        }
    }

    private fun deletedLists(p: Preferences): Set<String> = p[DELETED_LISTS]?.split('\n')?.filterTo(LinkedHashSet()) { it.isNotEmpty() }.orEmpty()

    // Lo que se escribe ya se sabe qué dice: ni el siguiente cambio ni quien esté mirando tienen que volver a leerlo.
    private fun encodeLists(list: List<LocalPlaylist>): String {
        val stored = list.asStored() ?: return LibraryJson.lists(list).toString()
        return LibraryJson.writeLists(stored).also { listsRead.written(it, stored) }
    }

    private fun encodeLiked(list: List<Heard>): String {
        val stored = list.asStored() ?: return LibraryJson.songs(list).toString()
        return LibraryJson.writeSongs(stored).also { likedRead.written(it, stored) }
    }

    /**
     * Lo que se pueda leer. Todo cambio escribe lo leído encima, así que lo ilegible se guarda antes aparte; y si no se
     * lee nada, vale la última copia.
     */
    private fun decodeLists(s: String?): List<LocalPlaylist> {
        if (s == null) return emptyList()
        return listsRead.find(s) ?: traced("oto.decodeLists") {
            val read = LibraryJson.readLists(s)
            if (read.damaged) vault?.setAside("listas", s.toByteArray())
            val value = if (read.unreadable) vault?.newest()?.lists.orEmpty() else read.value
            value.also { listsRead.read(s, it, sound = !read.damaged) }
        }
    }

    private fun encode(list: List<Heard>) = LibraryJson.songs(list).toString()

    private fun decode(s: String?): List<Heard> {
        val read = LibraryJson.readSongs(s)
        if (read.damaged) vault?.setAside("canciones", s!!.toByteArray())
        return read.value
    }

    /** Me gusta: como [decode], pero si no se lee nada vale la última copia. */
    private fun decodeLiked(s: String?): List<Heard> {
        if (s == null) return emptyList()
        likedRead.find(s)?.let { return it }
        val read = LibraryJson.readSongs(s)
        if (read.damaged) vault?.setAside("me-gusta", s.toByteArray())
        val value = if (read.unreadable) vault?.newest()?.liked.orEmpty() else read.value
        return value.also { likedRead.read(s, it, sound = !read.damaged) }
    }

    private fun encodeModes(modes: Map<String, PlaylistMode>): String = JSONObject().apply {
        modes.forEach { (k, m) -> put(k, "${if (m.shuffle) 1 else 0}:${m.loop.name}") }
    }.toString()

    private fun decodeModes(s: String?): Map<String, PlaylistMode> = runCatching {
        val o = JSONObject(s ?: return emptyMap())
        buildMap(o.length()) {
            for (k in o.keys()) {
                val v = o.optString(k)
                val loop = runCatching { LoopMode.valueOf(v.substringAfter(':', "Off")) }.getOrDefault(LoopMode.Off)
                put(k, PlaylistMode(v.startsWith("1:"), loop))
            }
        }
    }.getOrDefault(emptyMap())

    private companion object {
        const val HISTORY_SIZE = 50
        const val DELETED_SIZE = 500
    }
}

/**
 * Lo que se pone en un almacén que no se puede leer: la biblioteca de la última copia, si la hay. Sin esto, DataStore
 * falla en cada lectura y Oto no vuelve a abrir.
 */
internal fun recoveredPreferences(name: String, copy: LibraryCopy?): Preferences {
    val p = emptyPreferences().toMutablePreferences()
    if (copy == null) return p
    when (name) {
        "oto_lists" -> p[PLAYLISTS] = LibraryJson.lists(copy.lists).toString()
        "oto" -> {
            p[LIKED] = LibraryJson.songs(copy.liked).toString()
            p[HISTORY] = LibraryJson.songs(copy.history).toString()
            p[FOLLOWED] = FollowedJson.write(copy.followed).toString()
            p[FOLDERS] = copy.folders; p[PINNED] = copy.pinned; p[SORT_FLIPPED] = copy.flipped
            p[TUTORIAL_DONE] = true
        }
    }
    return p
}
