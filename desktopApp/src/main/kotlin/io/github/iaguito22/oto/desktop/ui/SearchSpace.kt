package io.github.iaguito22.oto.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.innertube.models.*
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.desktop.playback.*
import io.github.iaguito22.oto.playback.ArtistTracks
import io.github.iaguito22.oto.playback.CollectionPlayback
import io.github.iaguito22.oto.playback.collectionPlayback
import io.github.iaguito22.oto.playback.toggleCollection
import io.github.iaguito22.oto.ui.SearchTouch
import io.github.iaguito22.oto.ui.menu.*
import io.github.iaguito22.oto.ui.rememberSearchView
import io.github.iaguito22.oto.ui.searchTouch
import kotlinx.coroutines.launch

internal suspend fun playSearchResult(
    item: YTItem,
    menu: MenuController,
    playAll: (List<SongItem>, Int?, YTItem?) -> Unit,
    append: (String, List<SongItem>) -> Unit,
    more: suspend (ArtistItem, List<SongItem>, List<AlbumItem>) -> List<SongItem> = ArtistTracks::more,
) {
    val page = menu.loadForPlayback(item)
    val songs = page.songs.orEmpty()
    if (songs.isEmpty()) return
    playAll(songs, null, item)
    if (item is ArtistItem) {
        val artist = page.rawArtist ?: return
        val albums = page.shelves.flatMap { it.items }.filterIsInstance<AlbumItem>()
        append(item.id, more(artist, songs, albums))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchSpace(state:MenuState,lists:List<LocalPlaylist>,currentId:String?,player:DesktopPlayerConnection,menu:MenuController,prefs:Prefs,palette:ArtworkPalette,onSave:(Heard)->Unit,onOpen:(YTItem)->Unit,onLocal:(String)->Unit,onArtist:(String,String)->Unit={_,_->},onRemember:(YTItem?)->Unit={},liked:LocalPlaylist=LocalPlaylist(LIKED_ID,"Me gusta",emptyList()),recents:List<Recent>?=null,onRecent:(Recent)->Unit={}) {
    val scope=rememberCoroutineScope()
    val songActions=rememberSongActions(player,prefs,onSave,onArtist)
    val source by player.source.collectAsState()
    val now by player.state.collectAsState()
    var loading by remember {mutableStateOf<String?>(null)}
    val listState=rememberLazyListState()
    val touch=remember {SearchTouch()}
    // Lo tuyo sale al momento, sin esperar a YouTube.
    val view=rememberSearchView(state,liked,lists,recents,listState,touch,OWN_ROWS)
    fun playItem(item:YTItem) {
        onRemember(item)
        if(item is SongItem){player.play(item);return}
        if((item is AlbumItem || item is PlaylistItem) && player.toggleCollection(item=item))return
        if(loading!=null)return
        loading=item.id
        scope.launch {
            playSearchResult(item, menu, player::playAll, player::appendArtistTracks)
            loading=null
        }
    }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Filter.entries.forEach {f->Text(f.label,Modifier.clip(CircleShape).background(if(state.filter==f)palette.primary.copy(alpha=.22f) else Color.White.copy(alpha=.05f)).clickable{menu.onFilter(f)}.padding(horizontal=14.dp,vertical=8.dp),style=OtoType.rowSub,color=if(state.filter==f)palette.primary else Color.White.copy(alpha=.6f))}
        }
        when {
            view==null -> Unit
            view.nothing && view.searching -> SearchHoles(view.filter==Filter.All,view.holes)
            view.nothing && view.error!=null -> LoadNotice(view.error!!,onRetry=menu::retrySearch)
            view.nothing && view.query.length<2 -> Text("Sigue escribiendo. Con dos letras ya busca.",style=OtoType.rowSub,color=Color.White.copy(alpha=.5f))
            view.nothing -> Text("Sin resultados. Prueba con otro nombre o artista.",style=OtoType.rowSub,color=Color.White.copy(alpha=.5f))
            else -> LazyColumn(Modifier.searchTouch(touch),state=listState,contentPadding=PaddingValues(bottom=20.dp+LocalFloatingDockInset.current),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                val own=view.own
                items(own.recents,key={"recent:${it.key}"},contentType={"own"}) {r->OwnLine(r.title,r.label,"Buscado antes",r.art,r.kind==Recent.Kind.Artist,MobileIcons.history.takeIf{r.kind==Recent.Kind.Query}) {onRecent(r)}}
                items(own.lists,key={"local:${it.id}"},contentType={"row"}) {list->SearchLine(list.name,"Tu lista · ${songCount(list.songs.size)}",list.songs.firstOrNull()?.artwork,false,{onRemember(null);onLocal(list.id)})}
                if(own.artist!=null || own.songs.isNotEmpty()) item(key="own",contentType="ownMusic") {
                    Column(Modifier.padding(bottom=8.dp)) {
                        Text("En tu música",Modifier.padding(top=2.dp,bottom=4.dp),style=OtoType.rowSub,color=Color.White.copy(alpha=.45f))
                        own.artist?.let { a -> OwnLine(a.name,"Artista",songCount(a.songs),a.artwork,true) {onRemember(null);onArtist(a.id,a.name)} }
                        own.songs.forEach { o -> PlaylistContextMenu({ songActions(o.song,null) }) {
                            OwnLine(o.song.title,o.song.artist,o.where,o.song.artwork,false,color=if(o.song.id==currentId)palette.primary else Color.White) {onRemember(o.song.toSong());player.play(o.song.toSong())}
                        } }
                    }
                }
                view.error?.let { e -> item(key="error",contentType="error") { LoadNotice(e,Modifier.padding(vertical=8.dp),menu::retrySearch) } }
                val topCard=view.filter==Filter.All
                itemsIndexed(view.results,key={_,item->"yt:${item.id}"},contentType={i,_->if(i==0 && topCard)"top" else "row"}) {i,item->
                    val subtitle=when(item){is SongItem->listOfNotNull("Canción",item.artists.joinToString{it.name}.takeIf{it.isNotBlank()}).joinToString(" · ");is ArtistItem->"Artista";is AlbumItem->listOfNotNull("Álbum",item.artists?.joinToString{it.name}?.takeIf{it.isNotBlank()},item.year?.toString()).joinToString(" · ");is PlaylistItem->listOfNotNull("Lista",item.author?.name).joinToString(" · ");else->""}.let{if(i==0 && view.topWhere!=null)"$it · En ${view.topWhere}" else it}
                    val open={onRemember(item);if(item is SongItem)player.play(item) else onOpen(item)}
                    if(i==0 && topCard) {
                        val isCollection = item is AlbumItem || item is PlaylistItem
                        val playback = if (isCollection) collectionPlayback(source, now.id, now.playing, item = item) else CollectionPlayback.Start
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha=.045f)).clickable(onClick=open).padding(20.dp)) {
                            Column(Modifier.padding(end=60.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(88.dp).clip(if(item is ArtistItem)CircleShape else RoundedCornerShape(12.dp))){LibraryArt(item.thumbnail,Modifier.fillMaxSize())}
                                Text(item.title,style=OtoType.title,color=if(item.id==currentId)palette.primary else Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
                                Text(subtitle,Modifier.steadyLine(OtoType.rowSub),style=OtoType.rowSub,color=Color.White.copy(alpha=.5f),maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            Box(Modifier.align(Alignment.BottomEnd).size(48.dp).clip(CircleShape).background(palette.primary.copy(alpha=if(loading==item.id).5f else 1f))
                                .clickable(enabled=loading==null,onClickLabel=playback.label(item.title),role=androidx.compose.ui.semantics.Role.Button){playItem(item)},contentAlignment=Alignment.Center) {
                                if (isCollection) CollectionPlayIcon(playback == CollectionPlayback.Pause, 28.dp, Color(0xFF111111))
                                else androidx.compose.foundation.Canvas(Modifier.size(20.dp)) {val p=androidx.compose.ui.graphics.Path().apply{moveTo(size.width*.32f,size.height*.16f);lineTo(size.width*.82f,size.height*.5f);lineTo(size.width*.32f,size.height*.84f);close()};drawPath(p,Color(0xFF111111),style=androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx(),cap=androidx.compose.ui.graphics.StrokeCap.Round,join=androidx.compose.ui.graphics.StrokeJoin.Round))}
                            }
                        }
                    } else if(item is SongItem) {
                        val h=item.toHeard()
                        PlaylistContextMenu({ songActions(h,null) }) { SearchLine(item.title,subtitle,item.thumbnail,false,open) { SongMenuButton(item.title){ songActions(h,null) } } }
                    } else SearchLine(item.title,subtitle,item.thumbnail,item is ArtistItem,open)
                }
                if(view.holes>0) item(key="holes",contentType="holes") {SearchHoles(topCard && view.results.isEmpty(),view.holes)}
            }
        }
    }
}

/** Algo tuyo en una sola línea: carátula pequeña (o [icon]), nombre, qué es y, al fondo, de dónde sale. */
@Composable private fun OwnLine(title:String,sub:String?,where:String,art:String?,round:Boolean,icon:ImageVector?=null,color:Color=Color.White,click:()->Unit) {
    val shape=if(round)CircleShape else rowArtShape(8.dp)
    Row(Modifier.bleed().fillMaxWidth().clip(RowShape).clickable(onClick=click).padding(horizontal=Bleed,vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        if(icon!=null) Box(Modifier.size(32.dp).clip(CircleShape).background(Color.White.copy(alpha=.06f)),contentAlignment=Alignment.Center){Icon(icon,null,Modifier.size(18.dp),tint=Color.White.copy(alpha=.5f))}
        else Box(Modifier.size(32.dp).clip(shape)){LibraryArt(art,Modifier.fillMaxSize(),rounded=false,sizeHint=32.dp)}
        Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(title,Modifier.weight(1f,fill=false).steadyLine(OtoType.rowTitle),style=OtoType.rowTitle,color=color,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(sub!=null)Text(sub,Modifier.widthIn(max=130.dp).steadyLine(OtoType.rowSub),style=OtoType.rowSub,color=Color.White.copy(alpha=.5f),maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Text(where,Modifier.widthIn(max=150.dp).steadyLine(OtoType.rowSub),style=OtoType.rowSub,color=Color.White.copy(alpha=.38f),maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

/**
 * El sitio de lo que está por llegar, con las medidas de la tarjeta grande y de [SearchLine]: al llegar, nada salta. Aparece
 * con un poco de retraso, para no parpadear cuando YouTube contesta enseguida.
 */
@Composable private fun SearchHoles(top:Boolean,rows:Int) {
    val appear=remember {Animatable(0f)}
    LaunchedEffect(Unit){appear.animateTo(1f,tween(180,delayMillis=120))}
    val fill=Color.White.copy(alpha=.06f)
    @Composable fun Bar(width:Float,height:androidx.compose.ui.unit.Dp,line:androidx.compose.ui.unit.Dp) {
        Box(Modifier.fillMaxWidth(width).height(line),contentAlignment=Alignment.CenterStart){Box(Modifier.fillMaxWidth().height(height).clip(CircleShape).background(fill))}
    }
    val text=with(androidx.compose.ui.platform.LocalDensity.current){Triple(OtoType.title.lineHeight.toDp(),OtoType.rowTitle.lineHeight.toDp(),OtoType.rowSub.lineHeight.toDp())}
    Column(Modifier.graphicsLayer{alpha=appear.value},verticalArrangement=Arrangement.spacedBy(4.dp)) {
        if(top) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha=.045f)).padding(20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(88.dp).clip(RoundedCornerShape(12.dp)).background(fill)); Bar(.34f,16.dp,text.first); Bar(.2f,10.dp,text.third)
        }
        repeat(rows) {i->Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(48.dp).clip(rowArtShape(8.dp)).background(fill))
            Column(Modifier.weight(1f)){Bar(.3f+.07f*(i%3),11.dp,text.second);Bar(.18f+.05f*(i%2),9.dp,text.third)}
        }}
    }
}

@Composable private fun SearchLine(title:String,subtitle:String,art:String?,round:Boolean,click:()->Unit,trailing:@Composable ()->Unit={}) {
    Row(Modifier.bleed().fillMaxWidth().clip(RowShape).clickable(onClick=click).padding(Bleed),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(48.dp).clip(if(round)CircleShape else rowArtShape(8.dp))){LibraryArt(art,Modifier.fillMaxSize(),rounded=false,sizeHint=48.dp)}
        Column(Modifier.weight(1f)){Text(title,Modifier.steadyLine(OtoType.rowTitle),style=OtoType.rowTitle,maxLines=1,overflow=TextOverflow.Ellipsis);Text(subtitle,Modifier.steadyLine(OtoType.rowSub),style=OtoType.rowSub,color=Color.White.copy(alpha=.45f),maxLines=1,overflow=TextOverflow.Ellipsis)}
        trailing()
    }
}
