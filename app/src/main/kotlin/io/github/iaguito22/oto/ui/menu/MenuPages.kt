package io.github.iaguito22.oto.ui.menu

import io.github.iaguito22.oto.followLabel
import io.github.iaguito22.oto.ui.Follow
import io.github.iaguito22.oto.songCount
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.offline.Download
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.LoopMode
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.playback.CollectionPlayback
import io.github.iaguito22.oto.toSong
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space
import kotlinx.coroutines.launch

/** Un botón redondo junto a «Reproducir». [on]: encendido (con el color de acento). */
@Composable
fun RoundAction(icon: Int, description: String, on: Boolean = false, onClick: () -> Unit) {
    val c = Oto.colors
    val bg by animateColorAsState(if (on) c.accent.copy(alpha = 0.22f) else c.field, tween(Motion.EFFECTS), label = "roundBg")
    val tint by animateColorAsState(if (on) c.accent else c.text, tween(Motion.EFFECTS), label = "roundTint")
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), description, Modifier.size(22.dp), tint = tint)
    }
}

/** Aleatorio de [listId] (o de la lista que suena): recuerda el estado por lista y rebaraja si está sonando. */
@Composable
fun ShuffleButton(listId: String? = null) {
    val connection = (LocalContext.current.applicationContext as OtoApp).player
    val current by connection.shuffle.collectAsStateWithLifecycle()
    val modes by connection.modes.collectAsStateWithLifecycle()
    val defaultShuffle by connection.defaultShuffle.collectAsStateWithLifecycle()
    val on = if (listId != null) modes[listId]?.shuffle ?: defaultShuffle else current
    RoundAction(R.drawable.ic_shuffle, "Aleatorio", on) { connection.setShuffle(!on, listId, temporary = listId == null) }
}

/** Bucle apagado, toda la lista o una canción. Tocarlo pasa al siguiente estado. */
@Composable
fun LoopButton(radio: Boolean = false) {
    val connection = (LocalContext.current.applicationContext as OtoApp).player
    val loop by connection.loopMode.collectAsStateWithLifecycle()
    // En la radio solo tiene sentido repetir la que suena: el icono ya lo dice desde apagado.
    val icon = when {
        loop == LoopMode.One || radio -> R.drawable.ic_repeat_one
        else -> R.drawable.ic_repeat
    }
    val desc = when (loop) {
        LoopMode.Off -> if (radio) "Repetir esta canción" else "Repetir lista"
        LoopMode.All -> "Repetir en bucle"
        LoopMode.One -> "Repetir esta canción"
    }
    RoundAction(icon, desc, on = loop != LoopMode.Off) { connection.cycleLoop(temporary = true) }
}

/** La cabecera de una página: atrás, la carátula, el nombre, una línea de datos y los botones. */
@Composable
internal fun PageHeader(
    onBack: () -> Unit,
    art: @Composable () -> Unit,
    title: String,
    sub: String?,
    onMenu: (() -> Unit)? = null,
    menuIcon: Int = R.drawable.ic_more_horiz,
    actions: @Composable () -> Unit,
) {
    val c = Oto.colors
    Column(Modifier.fillMaxWidth().padding(bottom = Space.md)) {
        // Las opciones (···) arriba, frente a atrás: junto a los botones no caben.
        Row(Modifier.fillMaxWidth()) {
            RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
            Spacer(Modifier.weight(1f))
            if (onMenu != null) RoundIcon(menuIcon, onClick = onMenu)
        }
        Row(Modifier.padding(horizontal = Space.sm), verticalAlignment = Alignment.CenterVertically) {
            art()
            Spacer(Modifier.width(Space.lg))
            Column(Modifier.weight(1f)) {
                Text(title, style = OtoType.title, color = c.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (!sub.isNullOrEmpty()) Text(sub, style = OtoType.rowSub, color = c.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(Space.md))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) { actions() }
            }
        }
    }
}

@Composable
internal fun DetailView(
    d: Page.Remote,
    currentId: String?,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    playback: CollectionPlayback,
    onPlay: (List<SongItem>, Int?) -> Unit,
    onHold: (SongItem) -> Unit,
    onSave: (List<SongItem>) -> Unit,
) {
    val songs = d.songs
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg)) {
        item(key = "head") {
            val sub = when (val i = d.item) {
                is AlbumItem -> listOfNotNull(i.artists?.joinToString { it.name }, i.year?.toString()).joinToString(" · ")
                is PlaylistItem -> listOfNotNull(i.author?.name, i.songCountText).joinToString(" · ")
                else -> ""
            }
            val context = LocalContext.current
            PageHeader(onBack, { Art(d.item.thumbnail, 112.dp, Radius.md) }, d.item.title, sub, onMenu = { shareItem(context, d.item) }, menuIcon = R.drawable.ic_share) {
                if (!songs.isNullOrEmpty()) {
                    CollectionPill(playback) { onPlay(songs, null) }
                    ShuffleButton(d.item.id)
                    // El álbum entero a Me gusta o a una lista tuya (o a una nueva con su nombre). Redondo: al lado
                    // de «Reproducir» no cabe otra píldora con texto.
                    RoundAction(R.drawable.ic_add, "Guardar") { onSave(songs) }
                }
            }
        }
        val detailErr = d.error
        when {
            detailErr != null -> item(key = "error") { LoadNotice(detailErr, R.drawable.ic_library_music, Modifier.height(240.dp), onRetry) }
            songs == null -> item(key = "loading") { Skeleton(rows = 8) }
            songs.isEmpty() -> item(key = "empty") { Empty(R.drawable.ic_library_music, "No hay canciones disponibles", "", Modifier.height(240.dp)) }
            else -> itemsIndexed(songs, key = { i, it -> "${it.id}-$i" }) { i, song ->
                SongRow(song.title, song.subtitle(), song.thumbnail, song.id == currentId, onClick = { onPlay(songs, i) }, onLongClick = { onHold(song) })
            }
        }
    }
}

/** La página de un artista: su foto, lo más oído y sus carruseles (álbumes, sencillos, parecidos…). */
@Composable
internal fun ArtistView(
    d: Page.Remote,
    currentId: String?,
    follow: Follow?,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPlay: (List<SongItem>, Int?) -> Unit,
    play: (SongItem) -> Unit,
    onOpen: (YTItem) -> Unit,
    onHold: (SongItem) -> Unit,
) {
    val c = Oto.colors
    val songs = d.songs
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.lg)) {
        item(key = "head") {
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.sm)) {
                val context = LocalContext.current
                Row(Modifier.fillMaxWidth()) {
                    RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
                    Spacer(Modifier.weight(1f))
                    RoundIcon(R.drawable.ic_share) { shareItem(context, d.item) }
                }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Art(d.item.thumbnail, 148.dp, 148.dp)
                    Spacer(Modifier.height(Space.md))
                    Text(d.item.title, style = OtoType.display.copy(fontSize = OtoType.display.fontSize * 0.86f), color = c.text, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = Space.lg))
                    val artistSub = d.sub
                    if (!artistSub.isNullOrEmpty()) Text(artistSub, style = OtoType.rowSub, color = c.textMuted, maxLines = 1)
                    if (!songs.isNullOrEmpty() || follow != null) {
                        Spacer(Modifier.height(Space.md))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                            if (!songs.isNullOrEmpty()) {
                                Pill("Reproducir", { onPlay(songs, null) }, icon = R.drawable.ic_play_arrow)
                                ShuffleButton(d.item.id)
                            }
                            follow?.let { Pill(followLabel(it.on), it.toggle, filled = false) }
                        }
                    }
                }
            }
        }
        val artistErr = d.error
        when {
            artistErr != null -> item(key = "error") { LoadNotice(artistErr, R.drawable.ic_person, Modifier.height(240.dp), onRetry) }
            songs == null -> item(key = "loading") {
                Column {
                    Skeleton(rows = TOP_SONGS, modifier = Modifier.padding(top = Space.lg, start = Space.sm, end = Space.sm))
                    ShelfSkeleton(1)
                }
            }
            else -> {
                if (songs.isNotEmpty()) {
                    item(key = "topTitle") { SectionTitle("Destacadas") }
                    itemsIndexed(songs.take(TOP_SONGS), key = { i, it -> "top-${it.id}-$i" }) { i, song ->
                        SongRow(song.title, song.subtitle(), song.thumbnail, song.id == currentId, onClick = { onPlay(songs, i) }, onLongClick = { onHold(song) },
                            modifier = Modifier.padding(horizontal = Space.sm))
                    }
                }
                d.allArtistSongs?.let { collection ->
                    item(key = "allSongs") {
                        Box(Modifier.padding(horizontal = Space.sm, vertical = Space.xs)) {
                            Pill("Ver todas", { onOpen(collection) }, filled = false)
                        }
                    }
                }
                shelves(d.shelves, currentId, play, onHold, onOpen)
            }
        }
    }
}

/** Una lista tuya. */
@Composable
internal fun LocalView(
    flipped: Set<String>,
    list: LocalPlaylist?,
    currentId: String?,
    onBack: () -> Unit,
    playback: CollectionPlayback,
    onPlay: (LocalPlaylist, Int?, Boolean) -> Unit,
    onHold: (SongItem) -> Unit,
    onMenu: (LocalPlaylist) -> Unit,
    downloaded: Boolean,
    downloadStates: Map<String, Int>,
    play: (SongItem) -> Unit,
    onHoldOther: (SongItem) -> Unit,
    onAdd: (LocalPlaylist, Heard) -> Unit,
    /** Ir a buscar canciones (abre el buscador). */
    onFind: () -> Unit,
) {
    val prefs = (LocalContext.current.applicationContext as OtoApp).prefs
    val scope = rememberCoroutineScope()
    if (list == null) {
        Column(Modifier.fillMaxSize().padding(horizontal = Space.sm)) {
            RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
            Empty(R.drawable.ic_queue_music, "Esta lista ya no existe", "")
        }
        return
    }
    val likes = list.id == LIKED_ID
    // Me gusta se guarda con lo último arriba y las demás en el orden en que entraron; volteada, al revés.
    val turned = list.id in flipped
    val newest = likes != turned
    val shown = remember(list, turned) { if (turned) list.copy(songs = list.songs.asReversed()) else list }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg)) {
        item(key = "head") {
            val got = if (downloaded) list.songs.count { downloadStates[it.id] == Download.STATE_COMPLETED } else 0
            val sub = songCount(list.songs.size) + when {
                !downloaded -> ""
                got == list.songs.size -> " · descargada"
                else -> " · descargando ($got de ${list.songs.size})"
            }
            val art = @Composable {
                Box {
                    if (likes) LikedArt(112.dp, songs = list.songs) else Mosaic(list.songs, 112.dp)
                }
            }
            PageHeader(onBack, art, list.name, sub, onMenu = { onMenu(list) }) {
                if (list.songs.isNotEmpty()) {
                    CollectionPill(playback) { onPlay(shown, null, newest) }
                    ShuffleButton(list.id)
                }
            }
        }
        if (list.songs.isEmpty()) item(key = "empty") {
            if (likes) Empty(
                R.drawable.ic_favorite, "Aún no te gusta nada",
                "Toca dos veces la carátula de lo que suena. Mantenla pulsada para guardarla en otra lista.", Modifier.height(260.dp),
            ) else Empty(R.drawable.ic_queue_music, "Aún no tiene canciones", "", Modifier.height(260.dp)) {
                Pill("Buscar canciones", onFind, icon = R.drawable.ic_search)
            }
        }
        if (list.songs.size > 1) item(key = "sort") {
            SortRow(newest) { scope.launch { prefs.flipSort(list.id) } }
        }
        itemsIndexed(shown.songs, key = { _, it -> it.id }, contentType = { _, _ -> "song" }) { i, h ->
            SongRow(h.title, h.artist, h.artwork, h.id == currentId, onClick = { onPlay(shown, i, newest) }, onLongClick = { onHold(h.toSong()) }, modifier = Modifier.animateItem())
        }
        if (list.songs.isNotEmpty()) item(key = "suggest") {
            Suggestions(list, currentId, play, onHoldOther) { onAdd(list, it) }
        }
    }
}

@Composable
private fun CollectionPill(playback: CollectionPlayback, onClick: () -> Unit) {
    val text = when (playback) {
        CollectionPlayback.Start -> "Reproducir"
        CollectionPlayback.Resume -> "Reanudar"
        CollectionPlayback.Pause -> "Pausar"
    }
    Pill(text, onClick, icon = if (playback == CollectionPlayback.Pause) R.drawable.ic_pause else R.drawable.ic_play_arrow)
}

/** «Lo último que añadiste» o «Lo primero que añadiste» arriba; tocar le da la vuelta. */
@Composable
private fun SortRow(newest: Boolean, onFlip: () -> Unit) {
    val c = Oto.colors
    val turn by animateFloatAsState(if (newest) 0f else 180f, spring(dampingRatio = 0.7f, stiffness = 500f), label = "sortTurn")
    Row(
        Modifier
            .padding(start = Space.xs, bottom = Space.xs)
            .clip(CircleShape)
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onFlip)
            .padding(horizontal = Space.sm, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_swap_vert), null, Modifier.size(18.dp).graphicsLayer { rotationX = turn }, tint = c.textMuted)
        Spacer(Modifier.width(6.dp))
        AnimatedContent(newest, transitionSpec = { fadeIn(tween(Motion.EFFECTS)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) }, label = "sortLabel") { n ->
            Text(if (n) "Lo último que añadiste, arriba" else "Lo primero que añadiste, arriba", style = OtoType.rowSub, color = c.textMuted)
        }
    }
}

private const val TOP_SONGS = 5
