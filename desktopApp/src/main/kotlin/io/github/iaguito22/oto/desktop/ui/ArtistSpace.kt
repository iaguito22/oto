package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.innertube.models.*
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.desktop.LocalKeyboardNav
import io.github.iaguito22.oto.desktop.playback.*
import io.github.iaguito22.oto.desktop.rememberInsetScroll
import io.github.iaguito22.oto.ui.Follow
import io.github.iaguito22.oto.ui.rememberFollow
import io.github.iaguito22.oto.ui.menu.Page
import io.github.iaguito22.oto.playback.ArtistTracks
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ArtistSpace(page:Page.Remote,currentId:String?,player:DesktopPlayerConnection,prefs:Prefs,palette:ArtworkPalette,onSave:(Heard)->Unit,onBack:()->Unit,onRetry:()->Unit,onOpen:(YTItem)->Unit,onArtist:(String,String)->Unit={_,_->}) {
    val immersive = LocalFloatingDockInset.current > 0.dp
    val songs=page.songs
    val songActions=rememberSongActions(player,prefs,onSave,onArtist,here=page.item.id)
    val scope=rememberCoroutineScope()
    val follow=rememberFollow(prefs,page)
    fun play(index:Int?) { if(songs!=null && songs.isNotEmpty()) {
        player.playAll(songs,index,page.item)
        val artist=page.item as? ArtistItem ?: return
        val albums=page.shelves.flatMap{it.items}.filterIsInstance<AlbumItem>()
        scope.launch { val more=ArtistTracks.more(artist,songs,albums);player.appendArtistTracks(artist.id,more) }
    } }
    val share=@Composable {HoverAction(MobileIcons.share,"Copiar enlace del artista",onClick={copyText(page.item.shareLink)})}
    val scroll=rememberLazyListState()
    val list=@Composable { LazyColumn(Modifier.fillMaxSize().then(if(immersive)Modifier.background(Color(0x400F0F11)).artistTopFade(scroll) else Modifier),state=scroll,contentPadding=PaddingValues(bottom=32.dp+LocalFloatingDockInset.current),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        item(key="artistHeader") {
            if (immersive) ArtistHero(page, player, palette, !songs.isNullOrEmpty(), follow) { play(null) }
            else CollectionHeader(page.item.title,{Box(Modifier.size(140.dp).clip(CircleShape)){LibraryArt(page.item.thumbnail,Modifier.fillMaxSize())}},maxLines=2,bottom=22.dp) {
                if(!page.sub.isNullOrBlank())Text(page.sub!!,style=OtoType.rowSub,color=Color.White.copy(alpha=.5f),maxLines=1)
                if(!songs.isNullOrEmpty())CollectionActions(player,page.item.id,palette.primary,onPlay={play(null)},offAlpha=.55f) {follow?.let{FollowButton(it)}}
                else follow?.let{FollowButton(it)}
            }
        }
        when {
            page.error!=null -> item {LoadNotice(page.error!!,Modifier.padding(horizontal=if(immersive)EmbeddedLibrarySidePadding else 0.dp,vertical=12.dp),onRetry)}
            songs==null -> item {LinearProgressIndicator(Modifier.fillMaxWidth(),color=palette.primary)}
            else -> {
                if(songs.isNotEmpty()) item {Text(if(immersive)"Populares" else "Destacadas",Modifier.padding(start=if(immersive)EmbeddedLibrarySidePadding else 0.dp,top=8.dp,bottom=8.dp),style=OtoType.section)}
                itemsIndexed(songs.take(5),key={i,s->"top:${s.id}:$i"}) {i,song ->
                    val h=song.toHeard();val actions=songActions(h,null)
                    PlaylistContextMenu(actions) {
                        SongRow(h,h.id==currentId,palette.primary,Modifier.fillMaxWidth().then(if(immersive)Modifier.padding(horizontal=EmbeddedLibrarySidePadding-Bleed) else Modifier.bleed()).clip(RowShape).clickable {play(i)},art={
                            if(immersive)Text((i+1).toString(),Modifier.width(18.dp),style=OtoType.rowSub,color=Color.White.copy(.5f),textAlign=TextAlign.Center)
                            LibraryArt(h.artwork,Modifier.size(if(immersive)36.dp else 48.dp).clip(rowArtShape(8.dp)),rounded=false)
                        }) {SongMenuButton(h.title,actions)}
                    }
                }
                page.allArtistSongs?.let { collection ->
                    item(key="allSongs") {
                        TextButton(onClick={onOpen(collection)},modifier=Modifier.padding(start=if(immersive)EmbeddedLibrarySidePadding-12.dp else 0.dp)) {
                            Text("Ver todas")
                        }
                    }
                }
                page.shelves.forEachIndexed { index,shelf -> item(key="shelf:$index") {
                    Column(Modifier.fillMaxWidth().padding(start=if(immersive)EmbeddedLibrarySidePadding else 0.dp,end=if(immersive)EmbeddedLibrarySidePadding else 0.dp,top=20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        Text(shelf.title,style=OtoType.section)
                        AdaptiveCovers(144.dp, 16.dp) { widths ->
                            LazyRow(Modifier.bleed(),contentPadding=PaddingValues(horizontal=Bleed),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                                itemsIndexed(shelf.items, key = { _, item -> item.id }) { i, item ->
                                    Column(Modifier.width(widths[i % widths.size]).coverClick {if(item is SongItem)player.play(item) else onOpen(item)},verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                        LibraryArt(item.thumbnail,Modifier.fillMaxWidth().aspectRatio(1f));Text(item.title,style=OtoType.rowTitle,maxLines=2,overflow=TextOverflow.Ellipsis)
                                        val subtitle=remember(item) { when(item){is SongItem->item.artists.joinToString{it.name};is AlbumItem->item.artists?.joinToString{it.name}.orEmpty();is ArtistItem->"Artista";is PlaylistItem->"Lista";else->""} }
                                        if(subtitle.isNotBlank())Text(subtitle,style=OtoType.rowSub,color=Color.White.copy(alpha=.45f),maxLines=1,overflow=TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                } }
            }
        }
    } }
    if(immersive) Box(Modifier.fillMaxSize()) {
        val keyboard by rememberUpdatedState(LocalKeyboardNav.current)
        CompositionLocalProvider(LocalBringIntoViewSpec provides rememberInsetScroll(LocalBringIntoViewSpec.current,ArtistFadeEnd,0.dp) {keyboard}) {list()}
        ArtistBar(scroll,onBack,share)
    } else CollectionPage(onBack,share,list)
}

/**
 * Volver y compartir, fijos sobre la foto. Sin franja detrás: al bajar, la lista se desvanece al llegar a ellos
 * ([artistTopFade]) y queda el fondo del panel, sea del color que sea.
 */
@Composable
private fun ArtistBar(scroll: LazyListState, onBack: () -> Unit, share: @Composable () -> Unit) {
    val covered by remember(scroll) { derivedStateOf { scroll.firstVisibleItemIndex > 0 } }
    Row(Modifier.fillMaxWidth().then(if (covered) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier)
        .padding(start = EmbeddedLibrarySidePadding, top = EmbeddedLibraryTopPadding, end = 16.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        BackButton(onClick = onBack)
        Spacer(Modifier.weight(1f))
        share()
    }
}

/** Hasta aquí la lista no se ve; de aquí a [ArtistFadeEnd] vuelve poco a poco. */
private val ArtistFadeStart = EmbeddedLibraryTopPadding + BackRowHeight - 8.dp
private val ArtistFadeEnd = ArtistFadeStart + 46.dp

/** Cuánto se ha desvanecido lo de arriba: nada con la foto en su sitio, todo cuando ya se ha ido. */
private fun Density.artistFade(scroll: LazyListState): Float = if (scroll.firstVisibleItemIndex > 0) 1f
    else ((scroll.firstVisibleItemScrollOffset - 120.dp.toPx()) / 90.dp.toPx()).coerceIn(0f, 1f)

/**
 * Borra la lista bajo los botones con un degradado, sin pintar ningún color. El desplazamiento se lee al dibujar, así
 * que no recompone nada, y la capa aparte solo existe mientras hay algo que borrar.
 */
private fun Modifier.artistTopFade(scroll: LazyListState): Modifier = graphicsLayer {
    compositingStrategy = if (artistFade(scroll) > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.drawWithCache {
    val end = ArtistFadeEnd.toPx()
    val clear = ArtistFadeStart.toPx() / end
    fun at(t: Float) = clear + (1f - clear) * t
    val brush = Brush.verticalGradient(0f to Color.Black, clear to Color.Black, at(.25f) to Color.Black.copy(alpha = .84f), at(.5f) to Color.Black.copy(alpha = .5f),
        at(.75f) to Color.Black.copy(alpha = .16f), 1f to Color.Transparent, endY = end)
    onDrawWithContent {
        drawContent()
        val shown = artistFade(scroll)
        if (shown > 0f) drawRect(brush, size = Size(size.width, end), alpha = shown, blendMode = BlendMode.DstOut)
    }
}

/** La foto se oscurece un poco arriba y por abajo se funde con el panel, sin un color fijo que deje un corte. */
private fun Modifier.heroFade(): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
    val shade = Brush.verticalGradient(0f to Color.Black.copy(alpha = .12f), .5f to Color.Transparent)
    val erase = Brush.verticalGradient(.5f to Color.Transparent, 1f to Color.Black)
    onDrawWithContent {
        drawContent()
        drawRect(shade)
        drawRect(erase, blendMode = BlendMode.DstOut)
    }
}

@Composable
private fun ArtistHero(page: Page.Remote, player: DesktopPlayerConnection, palette: ArtworkPalette, playable: Boolean, follow: Follow?, onPlay: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val heroHeight = (maxWidth * .48f).coerceIn(240.dp, 360.dp)
            val heroFontSize = if(maxWidth > 600.dp) 52.sp else 40.sp
            Box(Modifier.fillMaxWidth().height(heroHeight)) {
                LibraryArt(page.item.thumbnail, Modifier.fillMaxSize().heroFade(), rounded = false, alignment = Alignment.TopCenter)
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = EmbeddedLibrarySidePadding, vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(page.item.title, style = OtoType.display.copy(fontSize = heroFontSize, fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (!page.sub.isNullOrBlank()) Text(page.sub!!, style = OtoType.rowSub, color = Color.White.copy(.8f), maxLines = 2)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = EmbeddedLibrarySidePadding, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            FilledIconButton(onClick = onPlay, enabled = playable, modifier = Modifier.size(52.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = palette.primary, contentColor = Color(0xFF101010))) {
                Icon(androidx.compose.material.icons.Icons.Rounded.PlayArrow, "Reproducir artista", Modifier.size(28.dp))
            }
            ShuffleAction(player, page.item.id, palette.primary, .65f)
            follow?.let { FollowButton(it) }
        }
    }
}

@Composable
private fun FollowButton(follow: Follow) {
    val ink = Color.White.copy(alpha = if (follow.on) .7f else .95f)
    OutlinedButton(follow.toggle, border = BorderStroke(1.dp, Color.White.copy(alpha = if (follow.on) .18f else .45f)),
        contentPadding = PaddingValues(horizontal = 18.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = ink)) {
        Text(followLabel(follow.on), fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
    }
}
