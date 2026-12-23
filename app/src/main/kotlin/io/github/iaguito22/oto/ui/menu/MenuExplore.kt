package io.github.iaguito22.oto.ui.menu

import io.github.iaguito22.oto.songCount
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.foundation.border
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.PlaylistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.toSong
import io.github.iaguito22.oto.ui.LocalArtFade
import io.github.iaguito22.oto.ui.SearchTouch
import io.github.iaguito22.oto.ui.rememberSearchView
import io.github.iaguito22.oto.ui.searchTouch
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space

@Composable
internal fun SearchField(query: String, searching: Boolean, onQuery: (String) -> Unit, onSearch: () -> Unit, focus: FocusRequester, onFocus: (Boolean) -> Unit) {
    val c = Oto.colors
    Row(
        Modifier
            .padding(start = Space.md, end = Space.md, top = Space.sm, bottom = Space.md)
            .fillMaxWidth()
            .height(50.dp)
            .clip(CircleShape)
            .background(c.field)
            .border(1.dp, if (searching) c.accent.copy(.34f) else c.line.copy(alpha = .055f), CircleShape)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_search), null, Modifier.size(22.dp), tint = if (searching) c.accent else c.textMuted)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            val style = OtoType.body.copy(fontSize = OtoType.body.fontSize * 1.07f)
            if (query.isEmpty()) Text("Canciones, artistas…", style = style, color = c.textFaint)
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = style.copy(color = c.text),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { onFocus(it.isFocused) },
            )
        }
        AnimatedVisibility(query.isNotEmpty(), enter = fadeIn(tween(Motion.EFFECTS)) + scaleIn(initialScale = 0.6f), exit = fadeOut(tween(Motion.EFFECTS_FAST)) + scaleOut(targetScale = 0.6f)) {
            RoundIcon(R.drawable.ic_close) { onQuery("") }
        }
    }
}

/** Un carrusel (de Explorar o de un artista). YouTube repite a veces canciones: las claves llevan la posición. */
internal fun LazyListScope.shelves(list: List<Shelf>, currentId: String?, play: (SongItem) -> Unit, onHold: (SongItem) -> Unit, onOpen: (YTItem) -> Unit) {
    itemsIndexed(list, key = { i, it -> "$i:${it.title}" }, contentType = { _, _ -> "shelf" }) { _, shelf ->
        SectionTitle(shelf.title)
        val songs = remember(shelf.items) { shelf.items.filterIsInstance<SongItem>() }
        // Solo canciones: en columnas de cuatro, como «Selecciones rápidas» de YouTube Music. Caben ocho a la vista y no
        // se confunden con los álbumes y las listas, que siguen con su carátula grande.
        if (songs.size == shelf.items.size && songs.size > SONGS_PER_COLUMN) SongColumns(songs, currentId, play, onHold)
        else LazyRow(contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            itemsIndexed(shelf.items, key = { i, it -> "$i:${it.id}" }) { _, item ->
                Card(item, current = item.id == currentId, onClick = { if (item is SongItem) play(item) else onOpen(item) }, onLongClick = (item as? SongItem)?.let { { onHold(it) } })
            }
        }
    }
}

/** Un carrusel de canciones en columnas de [SONGS_PER_COLUMN] filas; se para siempre con una columna al borde. */
@Composable
private fun SongColumns(songs: List<SongItem>, currentId: String?, play: (SongItem) -> Unit, onHold: (SongItem) -> Unit) {
    val state = rememberLazyListState()
    val columns = remember(songs) { songs.chunked(SONGS_PER_COLUMN) }
    LazyRow(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
        contentPadding = PaddingValues(horizontal = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        itemsIndexed(columns, key = { i, _ -> i }) { _, column ->
            // Lo justo para que asome la siguiente columna.
            Column(Modifier.fillParentMaxWidth(0.86f)) {
                column.forEach { song ->
                    val artistLine = remember(song.artists) { song.artists.joinToString { it.name } }
                    SongRow(song.title, artistLine, song.thumbnail, song.id == currentId, onClick = { play(song) }, onLongClick = { onHold(song) })
                }
            }
        }
    }
}

@Composable
internal fun Explore(
    s: MenuState,
    smart: List<LocalPlaylist>,
    currentId: String?,
    play: (SongItem) -> Unit,
    onHold: (SongItem) -> Unit,
    onOpen: (YTItem) -> Unit,
    onSmart: (LocalPlaylist) -> Unit,
    onRetry: () -> Unit,
    onChip: (String) -> Unit,
    state: LazyListState,
    recap: io.github.iaguito22.oto.dj.Recap? = null,
    onRecap: (io.github.iaguito22.oto.dj.Recap) -> Unit = {},
) {
    val list = s.shelves
    LaunchedEffect(Unit) { if (s.shelves == null) onRetry() }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(bottom = Space.lg)) {
        // Los ánimos de YouTube Music (Relax, Entrenar…): elegir uno rehace lo de debajo con ese ánimo.
        if (s.chips.isNotEmpty()) item(key = "chips") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.xs),
                modifier = Modifier.padding(top = Space.xs),
            ) {
                items(s.chips, key = { it.title }) { chip -> Chip(chip.title, chip.title == s.chip) { onChip(chip.title) } }
            }
        }
        if (recap != null && !recap.empty && s.chip == null) item(key = "recap") { RecapCard(recap) { onRecap(recap) } }
        // Lo hecho con lo tuyo va primero y no espera a YouTube: sale aunque no haya red. Con un ánimo elegido, sobra.
        if (smart.isNotEmpty() && s.chip == null) item(key = "smart") {
            SectionTitle("Hecho con lo tuyo")
            LazyRow(contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                items(smart, key = { it.id }) { l -> PlaylistCard(l, onClick = { onSmart(l) }) }
            }
        }
        val homeErr = s.homeError
        when {
            list == null && homeErr != null -> item(key = "error") {
                LoadNotice(homeErr, R.drawable.ic_library_music, Modifier.height(320.dp), onRetry)
            }
            list == null -> item(key = "loading") { ShelfSkeleton(3) }
            else -> shelves(list, currentId, play, onHold, onOpen)
        }
    }
}

/** Una lista hecha con lo tuyo: se pone o se guarda como lista tuya, pero no se edita. */
@Composable
internal fun SmartView(list: LocalPlaylist, currentId: String?, onBack: () -> Unit, onPlay: (Int?) -> Unit, onHold: (SongItem) -> Unit, onSave: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg)) {
        item(key = "head") {
            PageHeader(onBack, { Mosaic(list.songs, 112.dp) }, list.name, songCount(list.songs.size) + " · hecha con lo tuyo") {
                Pill("Reproducir", { onPlay(null) }, icon = R.drawable.ic_play_arrow)
                ShuffleButton(list.id)
                RoundAction(R.drawable.ic_add, "Guardar", onClick = onSave)
            }
        }
        itemsIndexed(list.songs, key = { _, it -> it.id }) { i, h ->
            SongRow(h.title, h.artist, h.artwork, h.id == currentId, onClick = { onPlay(i) }, onLongClick = { onHold(h.toSong()) })
        }
    }
}

private val MenuCardShape = RoundedCornerShape(Radius.lg)
private val MenuCardTitleStyle = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Card(item: YTItem, current: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    val c = Oto.colors
    val round = item is ArtistItem
    val size = if (round) 120.dp else 140.dp
    Column(
        Modifier
            .width(size + Space.md)
            .clip(MenuCardShape)
            .combinedClickable(remember { MutableInteractionSource() }, ripple(color = c.text), onLongClick = onLongClick, onClick = onClick)
            .padding(Space.xs + 2.dp),
        horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Art(item.thumbnail, size, if (round) size else Radius.md)
        Spacer(Modifier.height(Space.sm))
        Text(item.title, style = MenuCardTitleStyle, color = if (current) c.accent else c.text, maxLines = if (round) 1 else 2,
            overflow = TextOverflow.Ellipsis, textAlign = if (round) TextAlign.Center else TextAlign.Start)
        val sub = remember(item) {
            when (item) {
                is SongItem -> item.artists.joinToString { it.name }
                is AlbumItem -> listOfNotNull("Álbum", item.year?.toString()).joinToString(" · ")
                is PlaylistItem -> item.author?.name ?: "Lista"
                is ArtistItem -> "Artista"
                else -> ""
            }
        }
        Text(sub, style = OtoType.rowSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Todo · Canciones · Artistas · Álbumes · Listas, en una fila que se desliza. */
@Composable
internal fun Filters(selected: Filter, onSelect: (Filter) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.xs), modifier = Modifier.padding(bottom = Space.xs)) {
        items(Filter.entries, key = { it.name }) { f -> Chip(f.label, f == selected) { onSelect(f) } }
    }
}

/** Una píldora que se elige: los filtros de la búsqueda, los ánimos de Explorar, los de Tus listas. */
@Composable
internal fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    val c = Oto.colors
    val bg by animateColorAsState(if (on) c.accent.copy(alpha = 0.22f) else c.field, tween(Motion.EFFECTS), label = "chipBg")
    val fg by animateColorAsState(if (on) c.accent else c.textMuted, tween(Motion.EFFECTS), label = "chipFg")
    Text(
        label, style = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.05f), color = fg, maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(remember { MutableInteractionSource() }, ripple(color = c.text), onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
internal fun Results(
    s: MenuState,
    currentId: String?,
    /** Lo tuyo sale al momento, sin esperar a YouTube. */
    liked: LocalPlaylist?,
    lists: List<LocalPlaylist>,
    recents: List<Recent>?,
    play: (SongItem) -> Unit,
    onHold: (SongItem) -> Unit,
    onOpen: (YTItem) -> Unit,
    onList: (String) -> Unit,
    onArtist: (OwnArtist) -> Unit,
    onRecent: (Recent) -> Unit,
    /** Poner lo de un álbum, una lista o un artista sin abrirlo; luego [done]. */
    onPlayItem: (YTItem, done: () -> Unit) -> Unit,
    onRetry: () -> Unit,
) {
    val listState = rememberLazyListState()
    val touch = remember { SearchTouch() }
    val view = rememberSearchView(s, liked, lists, recents, listState, touch, OWN_ROWS_PHONE) ?: return
    val error = view.error
    when {
        view.nothing && view.searching -> SearchHoles(top = view.filter == Filter.All, rows = view.holes, Modifier.padding(horizontal = Space.sm, vertical = Space.xs))
        view.nothing && error != null -> LoadNotice(error, R.drawable.ic_search, onRetry = onRetry)
        view.nothing && view.query.length < 2 -> Empty(R.drawable.ic_search, "Sigue escribiendo", "Con dos letras ya busca.")
        view.nothing -> Empty(R.drawable.ic_search, "Sin resultados", "Prueba con otro nombre o con el artista.")
        else -> CompositionLocalProvider(LocalArtFade provides true) {
            LazyColumn(Modifier.fillMaxSize().searchTouch(touch), state = listState, contentPadding = PaddingValues(horizontal = Space.sm, vertical = Space.xs)) {
                own(view.own, currentId, play, onHold, onList, onArtist, onRecent)
                // Canciones, artistas, álbumes y listas mezclados, como en Spotify: lo que no es una canción se abre.
                if (error != null) item(key = "error", contentType = "error") { LoadRow(error, onRetry) }
                val topCard = view.filter == Filter.All
                itemsIndexed(view.results, key = { _, it -> "yt:${it.id}" }, contentType = { i, _ -> if (i == 0 && topCard) "top" else "row" }) { i, item ->
                    // Arriba, lo que YouTube Music da por principal (ver Search.rank): en grande y con su botón de poner.
                    if (i == 0 && topCard) TopResult(
                        item, item.id == currentId, view.topWhere,
                        onClick = { if (item is SongItem) play(item) else onOpen(item) },
                        onPlay = { done -> if (item is SongItem) { done(); play(item) } else onPlayItem(item, done) },
                        onLongClick = (item as? SongItem)?.let { { onHold(it) } },
                        modifier = Modifier.animateItem(),
                    )
                    else when (item) {
                        is SongItem -> SongRow(item.title, item.subtitle(), item.thumbnail, item.id == currentId, onClick = { play(item) }, onLongClick = { onHold(item) },
                            modifier = Modifier.animateItem())
                        else -> SongRow(item.title, kind(item), item.thumbnail, false, onClick = { onOpen(item) }, modifier = Modifier.animateItem(), round = item is ArtistItem)
                    }
                }
                if (view.holes > 0) item(key = "holes", contentType = "holes") { SearchHoles(top = topCard && view.results.isEmpty(), rows = view.holes) }
            }
        }
    }
}

/** Lo tuyo que responde a lo escrito: búsquedas anteriores, un artista, tus listas y tus canciones. */
private fun LazyListScope.own(
    own: OwnMatches,
    currentId: String?,
    play: (SongItem) -> Unit,
    onHold: (SongItem) -> Unit,
    onList: (String) -> Unit,
    onArtist: (OwnArtist) -> Unit,
    onRecent: (Recent) -> Unit,
) {
    items(own.recents, key = { "recent:${it.key}" }, contentType = { "row" }) { r ->
        SongRow(r.title, r.label ?: "Buscado antes", r.art, false, onClick = { onRecent(r) }, modifier = Modifier.animateItem(), round = r.kind == Recent.Kind.Artist,
            lead = if (r.kind == Recent.Kind.Query) ({ RecentQueryIcon() }) else null)
    }
    items(own.lists, key = { "local:${it.id}" }, contentType = { "row" }) { l ->
        SongRow(l.name, "Tu lista · ${songCount(l.songs.size)}", l.songs.firstOrNull()?.artwork, false, onClick = { onList(l.id) }, modifier = Modifier.animateItem())
    }
    own.artist?.let { a ->
        item(key = "own-artist", contentType = "row") {
            SongRow(a.name, "Artista · ${songCount(a.songs)} en tu música", a.artwork, false, onClick = { onArtist(a) }, modifier = Modifier.animateItem(), round = true)
        }
    }
    items(own.songs, key = { "own:${it.song.id}" }, contentType = { "row" }) { o ->
        val song = remember(o.song) { o.song.toSong() }
        SongRow(o.song.title, "${o.song.artist} · En ${o.where}", o.song.artwork, o.song.id == currentId, onClick = { play(song) }, onLongClick = { onHold(song) }, modifier = Modifier.animateItem())
    }
}

/**
 * El sitio de lo que está por llegar, con las medidas de [TopResult] y [SongRow]: al llegar, nada salta. Aparece con un
 * poco de retraso, para no parpadear cuando YouTube contesta enseguida.
 */
@Composable
private fun SearchHoles(top: Boolean, rows: Int, modifier: Modifier = Modifier) {
    val fill = Oto.colors.field
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(Motion.EFFECTS, delayMillis = 120)) }
    val lines = with(LocalDensity.current) { Triple(OtoType.title.lineHeight.toDp(), OtoType.rowTitle.lineHeight.toDp(), OtoType.rowSub.lineHeight.toDp()) }
    @Composable fun Bar(width: Float, height: Dp, line: Dp) = Box(Modifier.fillMaxWidth(width).height(line), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(height).clip(CircleShape).background(fill))
    }
    Column(modifier.graphicsLayer { alpha = appear.value }) {
        if (top) Column(Modifier.padding(horizontal = Space.sm, vertical = Space.xs).fillMaxWidth().clip(RoundedCornerShape(Radius.xl)).background(fill).padding(Space.lg)) {
            Box(Modifier.size(88.dp).clip(RoundedCornerShape(Radius.md)).background(fill))
            Spacer(Modifier.height(14.dp))
            Bar(0.5f, 15.dp, lines.first)
            Bar(0.3f, 10.dp, lines.third)
        }
        repeat(rows) { i ->
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(Radius.sm)).background(fill))
                Spacer(Modifier.width(Space.md))
                Column(Modifier.weight(1f)) {
                    Bar(0.5f + 0.08f * (i % 3), 11.dp, lines.second)
                    Bar(0.3f + 0.06f * (i % 2), 9.dp, lines.third)
                }
            }
        }
    }
}

/** El resultado principal: carátula grande, nombre, qué es y un botón para ponerlo sin abrirlo. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopResult(item: YTItem, current: Boolean, where: String?, onClick: () -> Unit, onPlay: (done: () -> Unit) -> Unit, onLongClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = Oto.colors
    val round = item is ArtistItem
    // Un álbum o un artista tarda un momento en llegar: mientras, el botón queda a medias y no se repite.
    var loading by remember(item.id) { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (loading) 0.5f else 1f, tween(Motion.EFFECTS), label = "topPlay")
    Box(
        modifier
            .padding(horizontal = Space.sm, vertical = Space.xs)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.xl))
            .background(c.field)
            .combinedClickable(remember { MutableInteractionSource() }, ripple(color = c.text), onLongClick = onLongClick, onClick = onClick)
            .padding(Space.lg),
    ) {
        Column(Modifier.padding(end = 56.dp)) {
            Art(item.thumbnail, 88.dp, if (round) 88.dp else Radius.md)
            Spacer(Modifier.height(14.dp))
            Text(item.title, style = OtoType.title, color = if (current) c.accent else c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text((if (item is SongItem) "Canción · " + item.artists.joinToString { it.name } else kind(item)) + (if (where != null) " · En $where" else ""), style = OtoType.rowSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(48.dp)
                .graphicsLayer { this.alpha = alpha }
                .clip(CircleShape)
                .background(c.accent)
                .clickable(remember { MutableInteractionSource() }, ripple(color = c.onAccent)) {
                    if (!loading) { loading = true; onPlay { loading = false } }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_play_arrow), "Reproducir", Modifier.size(28.dp), tint = c.onAccent)
        }
    }
}

internal fun kind(item: YTItem) = when (item) {
    is ArtistItem -> "Artista"
    is AlbumItem -> listOfNotNull("Álbum", item.artists?.joinToString { it.name }?.ifEmpty { null }, item.year?.toString()).joinToString(" · ")
    is PlaylistItem -> listOfNotNull("Lista", item.author?.name).joinToString(" · ")
    else -> ""
}

private const val SONGS_PER_COLUMN = 4
