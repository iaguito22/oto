package io.github.iaguito22.oto.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.util.SizeF
import android.view.KeyEvent
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.media3.common.Player
import androidx.media3.session.MediaButtonReceiver
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.MainActivity
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.playback.ArtworkRetry
import io.github.iaguito22.oto.playback.NowPlaying
import io.github.iaguito22.oto.playback.PlaybackResume
import io.github.iaguito22.oto.playback.toHeard
import io.github.iaguito22.oto.ui.isla.accentOf
import java.io.File
import java.util.EnumMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Lo que enseña un widget. */
internal data class WidgetSong(val song: Heard, val playing: Boolean, val liked: Boolean = false)

internal enum class WidgetAction { Toggle, Next, Previous, Like }

/** Las formas del widget: el sistema pone la mayor que cabe en el hueco (las medidas son su mínimo, en dp). */
internal enum class WidgetShape(
    val width: Float,
    val height: Float,
    val layout: Int,
    val shown: Set<WidgetAction>,
    /** Líneas del título; 0 = sin texto, porque solo cabrían un par de letras. */
    val lines: Int = 1,
) {
    Mini(40f, 40f, R.layout.widget_mini, setOf(WidgetAction.Toggle), lines = 0),
    TwoCells(130f, 40f, R.layout.widget_bar, setOf(WidgetAction.Toggle), lines = 0),
    TwoWideCells(185f, 40f, R.layout.widget_bar, setOf(WidgetAction.Toggle, WidgetAction.Next), lines = 0),
    ThreeCells(240f, 40f, R.layout.widget_bar, setOf(WidgetAction.Toggle, WidgetAction.Next)),
    Bar(300f, 40f, R.layout.widget_bar, setOf(WidgetAction.Previous, WidgetAction.Toggle, WidgetAction.Next)),
    Square(110f, 130f, R.layout.widget_poster, setOf(WidgetAction.Previous, WidgetAction.Toggle, WidgetAction.Next)),
    LowCard(260f, 110f, R.layout.widget_card, WidgetAction.entries.toSet()),
    Card(260f, 150f, R.layout.widget_card, WidgetAction.entries.toSet(), lines = 2),
    Poster(230f, 250f, R.layout.widget_poster, WidgetAction.entries.toSet()),
}

/**
 * Los widgets de la pantalla de inicio: lo que suena, con sus controles. Con el ordenador al mando enseñan y controlan lo
 * de él, como la app; con la app cerrada, lo último que sonó, y play lo retoma.
 *
 * Todo pasa por aquí: el servicio cuenta lo suyo ([attach]) y los botones llegan por [WidgetActions].
 */
internal class PlayerWidgets(private val app: OtoApp) {
    private class Service(val player: Player, val listener: Player.Listener, val play: (Boolean) -> Unit, val like: () -> Unit)

    private var service: Service? = null
    /** Lo de este teléfono; null hasta que el servicio arranca (entonces vale lo guardado). */
    private val local = MutableStateFlow<WidgetSong?>(null)
    private var watching: Job? = null
    private val coverCache = CoverAccentCache<Bitmap>(Color.WHITE) { accentOf(it)?.toArgb() ?: Color.WHITE }
    private val resumeCache = ResumeSongCache(
        PlaybackResume.file(app.filesDir),
        PlaybackResume.positionFile(app.filesDir),
    ) { resumeFile, positionFile ->
        PlaybackResume.readWithPosition(resumeFile, positionFile)?.current
    }
    private var intents: WidgetIntents<PendingIntent>? = null

    private fun installed(): List<ComponentName> {
        val manager = AppWidgetManager.getInstance(app) ?: return emptyList()
        return PROVIDERS.map { ComponentName(app, it) }.filter { manager.getAppWidgetIds(it).isNotEmpty() }
    }

    /** Sin ningún widget puesto no se vigila nada. */
    @Synchronized
    fun start() {
        if (watching?.isActive == true || installed().isEmpty()) return
        watching = app.scope.launch {
            combine(local, app.player.state, app.prefs.likedIds) { localSong, shown, likedIds ->
                current(localSong, shown, likedIds)
            }
                .distinctUntilChanged()
                .collectLatest(::draw)
        }
    }

    @Synchronized
    private fun stop() {
        watching?.cancel()
        watching = null
        coverCache.clear()
        resumeCache.clear()
        intents = null
    }

    /** Se puso uno, lo pide el sistema (al encender el móvil) o se quitó el último. */
    suspend fun refresh() {
        if (installed().isEmpty()) return stop()
        start()
        draw(current())
    }

    private suspend fun current(): WidgetSong? =
        current(local.value, app.player.state.value, app.prefs.likedIds.first())

    private suspend fun current(
        localSong: WidgetSong?,
        shown: NowPlaying,
        likedIds: Set<String>,
    ): WidgetSong? {
        val id = shown.id
        val song = if (app.player.mirrored && id != null) {
            WidgetSong(Heard(id, shown.title, shown.artist, shown.artwork, shown.artists.firstOrNull()?.second), shown.playing)
        } else localSong ?: withContext(Dispatchers.IO) { resumeCache.get() }?.let { WidgetSong(it, playing = false) }
        return song?.copy(liked = song.song.id in likedIds)
    }

    // --- Lo que llega del servicio (en el hilo principal, como su reproductor) ---

    fun attach(player: Player, play: (Boolean) -> Unit, like: () -> Unit) {
        val listener = object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) publish(p)
            }
        }
        player.addListener(listener)
        service = Service(player, listener, play, like)
    }

    fun detach() {
        service?.let { it.player.removeListener(it.listener) }
        service = null
        local.value = local.value?.copy(playing = false)
    }

    private fun publish(p: Player) {
        val item = p.currentMediaItem ?: return
        local.value = WidgetSong(item.toHeard(), p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE)
    }

    // --- Los botones ---

    fun act(action: WidgetAction) {
        val connection = app.player
        val s = service?.takeIf { it.player.mediaItemCount > 0 }
        when {
            action == WidgetAction.Like -> if (s != null && !connection.mirrored) s.like() else app.scope.launch { current()?.let { app.prefs.toggleLike(it.song) } }
            connection.mirrored -> when (action) {
                WidgetAction.Next -> connection.next()
                WidgetAction.Previous -> connection.previous()
                else -> connection.toggle()
            }
            s != null -> when (action) {
                WidgetAction.Next -> s.player.seekToNextMediaItem()
                WidgetAction.Previous -> s.player.run { if (currentPosition > RESTART_MS || !hasPreviousMediaItem()) seekTo(0) else seekToPreviousMediaItem() }
                else -> {
                    val on = local.value?.playing != true
                    s.play(on)
                    // Se nota al tocar, sin esperar al fundido de la pausa.
                    local.value = local.value?.copy(playing = on)
                }
            }
            // La app está cerrada: se retoma lo último, como con el play de los cascos.
            else -> app.sendBroadcast(
                Intent(Intent.ACTION_MEDIA_BUTTON).setClass(app, MediaButtonReceiver::class.java)
                    .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)),
            )
        }
    }

    // --- El dibujo ---

    private suspend fun draw(song: WidgetSong?) {
        val url = song?.song?.artwork?.ifBlank { null }
        if (url == null) return push(song, null, Color.WHITE)
        coverCache.get(url)?.let { (bitmap, accent) -> return push(song, bitmap, accent) }
        // Casi siempre está en la caché: se espera un momento para no enseñar antes el hueco sin carátula.
        val quick = withTimeoutOrNull(COVER_WAIT_MS) { load(url) }
        if (quick != null) {
            val accent = coverCache.put(url, quick)
            return push(song, quick, accent)
        }
        push(song, null, Color.WHITE)
        val bitmap = ArtworkRetry.retrying { load(url) } ?: return
        val accent = coverCache.put(url, bitmap)
        push(song, bitmap, accent)
    }

    private suspend fun load(url: String): Bitmap? {
        val request = ImageRequest.Builder(app).data(url).size(COVER_PX).allowHardware(false).build()
        val bitmap = (SingletonImageLoader.get(app).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return null
        // Las de los vídeos son apaisadas: el centro, en cuadrado, como en la app.
        val side = minOf(bitmap.width, bitmap.height)
        return if (bitmap.width == bitmap.height) bitmap
        else Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
    }

    @Synchronized
    private fun intentsFor(context: Context): WidgetIntents<PendingIntent> =
        intents ?: widgetIntents(context).also { intents = it }

    private fun push(song: WidgetSong?, cover: Bitmap?, accent: Int) {
        val manager = AppWidgetManager.getInstance(app) ?: return
        val providers = installed()
        if (providers.isEmpty()) return
        val views = views(app, song, cover, accent, intentsFor(app))
        providers.forEach { runCatching { manager.updateAppWidget(it, views) }.onFailure { e -> timber.log.Timber.w(e, "widget") } }
    }

    companion object {
        private val PROVIDERS = listOf(BarWidget::class.java, SquareWidget::class.java, CardWidget::class.java)
        private const val COVER_PX = 544
        private const val COVER_WAIT_MS = 500L
        private const val RESTART_MS = 3_000L

        fun views(context: Context, song: WidgetSong?, cover: Bitmap?): RemoteViews {
            val accent = cover?.let(::accentOf)?.toArgb() ?: Color.WHITE
            return views(context, song, cover, accent, widgetIntents(context))
        }

        internal fun views(
            context: Context,
            song: WidgetSong?,
            cover: Bitmap?,
            accent: Int,
            intents: WidgetIntents<PendingIntent>,
        ): RemoteViews = RemoteViews(
            WidgetShape.entries.associate { SizeF(it.width, it.height) to views(context, it, song, cover, accent, intents) },
        )

        internal fun views(
            context: Context,
            shape: WidgetShape,
            song: WidgetSong?,
            cover: Bitmap?,
            accent: Int,
            intents: WidgetIntents<PendingIntent> = widgetIntents(context),
        ) = RemoteViews(context.packageName, shape.layout).apply {
            val open = intents.open
            setOnClickPendingIntent(android.R.id.background, open)
            setColorStateList(android.R.id.background, "setBackgroundTintList", ColorStateList.valueOf(backgroundOf(accent)))
            if (cover != null) setImageViewBitmap(R.id.widget_cover, cover) else setImageViewResource(R.id.widget_cover, R.drawable.widget_cover_empty)
            if (shape != WidgetShape.Mini) {
                setTextViewText(R.id.widget_title, song?.song?.title ?: context.getString(R.string.widget_empty_title))
                setTextViewText(R.id.widget_artist, song?.song?.artist ?: context.getString(R.string.widget_empty_text))
                // Escondido pero ocupando: es lo que separa la carátula de los botones.
                val seen = if (shape.lines > 0) View.VISIBLE else View.INVISIBLE
                setViewVisibility(R.id.widget_title, seen)
                setViewVisibility(R.id.widget_artist, seen)
                if (shape.lines > 0) setInt(R.id.widget_title, "setMaxLines", shape.lines)
            }
            val playing = song?.playing == true
            setInt(R.id.widget_play_bg, "setColorFilter", accent)
            setImageViewResource(R.id.widget_play, if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow)
            setInt(R.id.widget_play, "setColorFilter", 0xFF111111.toInt())
            setContentDescription(R.id.widget_play, context.getString(if (playing) R.string.widget_pause else R.string.widget_play))
            for (action in WidgetAction.entries) {
                val id = buttonOf(action)
                if (id !in idsOf(shape.layout)) continue
                setViewVisibility(id, if (action in shape.shown) View.VISIBLE else View.GONE)
                // Sin nada que sonar, cualquier botón abre la app.
                setOnClickPendingIntent(id, if (song == null) open else intents.action(action))
            }
            if (R.id.widget_like in idsOf(shape.layout)) {
                val liked = song?.liked == true
                setImageViewResource(R.id.widget_like, if (liked) R.drawable.ic_favorite else R.drawable.ic_link_favorite_outline)
                setInt(R.id.widget_like, "setColorFilter", if (liked) accent else Color.WHITE)
                setContentDescription(R.id.widget_like, context.getString(if (liked) R.string.widget_unlike else R.string.widget_like))
            }
        }

        private fun widgetIntents(context: Context): WidgetIntents<PendingIntent> {
            val appContext = context.applicationContext ?: context
            return WidgetIntents(
                createOpen = {
                    PendingIntent.getActivity(
                        appContext, 0,
                        Intent(appContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                },
                createAction = { action -> intentOf(appContext, action) },
            )
        }

        private fun buttonOf(action: WidgetAction) = when (action) {
            WidgetAction.Toggle -> R.id.widget_play
            WidgetAction.Next -> R.id.widget_next
            WidgetAction.Previous -> R.id.widget_previous
            WidgetAction.Like -> R.id.widget_like
        }

        /** Los botones que hay en cada diseño: tocar uno que no está rompe el widget entero. */
        private fun idsOf(layout: Int) = when (layout) {
            R.layout.widget_mini -> setOf(R.id.widget_play)
            R.layout.widget_bar -> setOf(R.id.widget_play, R.id.widget_previous, R.id.widget_next)
            else -> setOf(R.id.widget_play, R.id.widget_previous, R.id.widget_next, R.id.widget_like)
        }

        /** El fondo: el color de la carátula, muy oscuro, para que el blanco se lea siempre. */
        internal fun backgroundOf(accent: Int): Int {
            val hsl = FloatArray(3)
            ColorUtils.colorToHSL(accent, hsl)
            hsl[1] = hsl[1].coerceAtMost(0.42f)
            hsl[2] = 0.13f
            return ColorUtils.HSLToColor(hsl)
        }

        private fun intentOf(context: Context, action: WidgetAction) = PendingIntent.getBroadcast(
            context, action.ordinal, Intent(context, WidgetActions::class.java).setAction(action.name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

class WidgetActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = WidgetAction.entries.firstOrNull { it.name == intent.action } ?: return
        (context.applicationContext as OtoApp).widgets.act(action)
    }
}

/** Las tres entradas del selector de widgets: cambian el tamaño con el que salen, no lo que hacen. */
abstract class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)
    override fun onDeleted(context: Context, ids: IntArray) = refresh(context)

    private fun refresh(context: Context) {
        val app = context.applicationContext as OtoApp
        val pending = goAsync()
        app.scope.launch {
            try { withTimeoutOrNull(8_000) { app.widgets.refresh() } } finally { pending?.finish() }
        }
    }
}

class BarWidget : PlayerWidget()
class SquareWidget : PlayerWidget()
class CardWidget : PlayerWidget()

/**
 * Reutiliza el `PendingIntent` de abrir la app y los de cada botón entre las 9 formas del widget
 * (y entre actualizaciones sucesivas cuando lo guarda [PlayerWidgets]).
 */
internal class WidgetIntents<T>(
    private val createOpen: () -> T,
    private val createAction: (WidgetAction) -> T,
) {
    val open: T by lazy(LazyThreadSafetyMode.SYNCHRONIZED, createOpen)
    private val actions = EnumMap<WidgetAction, T>(WidgetAction::class.java)

    @Synchronized
    fun action(action: WidgetAction): T = actions.getOrPut(action) { createAction(action) }
}

/** Caché de la carátula actual junto a su acento ya calculado para no repetir `Palette.from` en cada play/pausa/Me gusta. */
internal class CoverAccentCache<B>(
    private val defaultAccent: Int = 0xFFFFFFFF.toInt(),
    private val computeAccent: (B) -> Int,
) {
    private var key: String? = null
    private var value: B? = null
    private var accent: Int = defaultAccent

    @Synchronized
    fun get(url: String): Pair<B, Int>? {
        val current = value ?: return null
        return if (key == url) current to accent else null
    }

    @Synchronized
    fun put(url: String, bitmap: B): Int {
        if (key == url && value === bitmap) return accent
        val computed = computeAccent(bitmap)
        key = url
        value = bitmap
        accent = computed
        return computed
    }

    @Synchronized
    fun clear() {
        key = null
        value = null
        accent = defaultAccent
    }
}

/** Huella ligera (`isFile`, `lastModified`, `length`) para detectar cambios sin leer ni parsear JSON. */
internal data class FileStamp(val exists: Boolean, val lastModified: Long, val length: Long) {
    companion object {
        fun of(file: File): FileStamp =
            if (file.isFile) FileStamp(true, file.lastModified(), file.length())
            else FileStamp(false, 0L, 0L)
    }
}

/** Evita releer `playback-resume.json` cuando ni la cola ni `playback-position.json` han cambiado. */
internal class ResumeSongCache<T>(
    private val resumeFile: File,
    private val positionFile: File,
    private val loader: (File, File) -> T?,
) {
    private var initialized = false
    private var lastResumeStamp: FileStamp? = null
    private var lastPositionStamp: FileStamp? = null
    private var cached: T? = null

    @Synchronized
    fun get(): T? {
        val resumeStamp = FileStamp.of(resumeFile)
        val positionStamp = FileStamp.of(positionFile)
        if (initialized && resumeStamp == lastResumeStamp && positionStamp == lastPositionStamp) {
            return cached
        }
        val loaded = loader(resumeFile, positionFile)
        lastResumeStamp = resumeStamp
        lastPositionStamp = positionStamp
        cached = loaded
        initialized = true
        return loaded
    }

    @Synchronized
    fun clear() {
        initialized = false
        lastResumeStamp = null
        lastPositionStamp = null
        cached = null
    }
}
