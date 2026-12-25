package io.github.iaguito22.oto.desktop.ui

import io.github.iaguito22.oto.songCount
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import io.github.iaguito22.oto.desktop.DesktopSearchField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.desktop.playback.*
import io.github.iaguito22.oto.importer.songKey
import io.github.iaguito22.oto.playback.Radio
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.*
import kotlin.random.Random

/** La lista en el orden en que se ve: [flipped] son las que tienen el orden invertido. */
internal fun LocalPlaylist.asShown(flipped:Set<String>):LocalPlaylist = if(id in flipped) copy(songs=songs.asReversed()) else this

/** Lo más nuevo arriba: en Me gusta es lo normal; en las demás, al invertirlas. */
internal fun LocalPlaylist.newestFirst(flipped:Set<String>):Boolean = (id==LIKED_ID) != (id in flipped)

/** Pone una lista tuya en el orden en que se ve. Todas las formas de reproducirla pasan por aquí. */
internal fun DesktopPlayerConnection.playShown(list:LocalPlaylist,flipped:Set<String>,index:Int?=null) =
    playLocal(list.asShown(flipped),index,list.newestFirst(flipped))

@Composable
internal fun LocalPlaylistView(list:LocalPlaylist,currentId:String?,player:DesktopPlayerConnection,prefs:Prefs,downloads:DesktopDownloads,palette:ArtworkPalette,onSave:(Heard)->Unit,onBack:()->Unit,onFind:()->Unit,onArtist:(String,String)->Unit,actions:List<ContextMenuItem>,coverGlow:Boolean=false) {
    // Igual que en el modo de ventanas en las dos interfaces (lo prefiere Iago); el hueco del dock sigue en contentPadding.
    val scroll = rememberLazyListState()
    val scope=rememberCoroutineScope()
    val flipped by prefs.sortFlipped.collectAsState(initial=emptySet())
    val wanted by prefs.downloadLists.collectAsState(initial=emptySet())
    var menuOpen by remember(list.id){mutableStateOf(false)}
    val shown=remember(list,flipped){ list.asShown(flipped) }
    val newest=list.newestFirst(flipped)
    val downloaded=list.id in wanted
    fun play(index:Int?) {player.playShown(list,flipped,index)}
    // La búsqueda de esta lista: null con la lupa cerrada. Solo filtra lo que se ve; lo que suena sigue siendo la lista entera.
    var find by remember(list.id){mutableStateOf<String?>(null)}
    val search=remember(shown){PreparedListSearch(shown.songs)}
    val rows=remember(search,find){search.find(find.orEmpty())}
    val playingAt=remember(shown,currentId){shown.songs.indexOfFirst{it.id==currentId}}
    val listActions=if(playingAt<0) actions else {
        val goToPlaying=ContextMenuItem("Ir a la que suena") {
            find=null
            // Cabecera y fila de orden van delante; se deja a la vista la canción anterior.
            scope.launch { withFrameNanos{};scroll.animateScrollToItem((playingAt+(if(shown.songs.size>1)2 else 1)-1).coerceAtLeast(0)) }
        }
        // «Eliminar» se queda siempre la última.
        val (delete,rest)=actions.partition{it.label.startsWith("Eliminar")}
        rest+goToPlaying+delete
    }
    val songActions=rememberSongActions(player,prefs,onSave,onArtist)
    CollectionPage(onBack,top={
        Box {
            HoverAction(MobileIcons.moreHoriz,"Opciones de la lista",onClick={menuOpen=true})
            LibraryDropdownMenu(menuOpen,{menuOpen=false},shape=RoundedCornerShape(18.dp),modifier=Modifier.width(230.dp)) {
                listActions.forEach { action -> DropdownMenuItem(text={Text(action.label,style=OtoType.rowSub,color=if(action.label.startsWith("Eliminar"))Danger else Color.White)},onClick={menuOpen=false;action.onClick()}) }
            }
        }
    }) {
    LazyColumn(Modifier.fillMaxSize(),state=scroll,contentPadding=PaddingValues(bottom=28.dp+LocalFloatingDockInset.current),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        item(key="header") {
            val glow = if (coverGlow) Modifier.playlistCoverGlow(palette.primary) else Modifier
            CollectionHeader(list.name,{PlaylistMosaic(list,palette.primary,Modifier.size(140.dp).then(glow),sizeHint=140.dp)}) {
                PlaylistSubtitle(list.songs, downloaded, downloads)
                if(list.songs.isNotEmpty()) CollectionActions(player,list.id,palette.primary,onPlay={play(null)})
            }
        }
        if(list.songs.size>1) item(key="sort") {
            Row(Modifier.fillMaxWidth().bleed().padding(end=Bleed),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Row(Modifier.clip(CircleShape).clickable {scope.launch{prefs.flipSort(list.id)}}.padding(horizontal=8.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Icon(MobileIcons.swapVert,null,Modifier.size(18.dp),tint=Color.White.copy(alpha=.5f))
                        Text(if(newest)"Lo último que añadiste, arriba" else "Lo primero que añadiste, arriba",style=OtoType.rowSub,color=Color.White.copy(alpha=.5f),maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                ListFinder(find,{find=it},palette.primary) { rows.firstOrNull()?.let{play(it.index)} }
            }
        }
        if(rows.isEmpty() && list.songs.isNotEmpty()) item(key="nothing") {
            Text("Nada con «${find.orEmpty().trim()}» en esta lista",Modifier.fillMaxWidth().padding(vertical=28.dp),style=OtoType.body,color=Color.White.copy(alpha=.5f))
        }
        if(list.songs.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(36.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(if(list.id==LIKED_ID)"Aún no te gusta nada" else "Aún no tiene canciones",style=OtoType.section)
                if(list.id==LIKED_ID)Text("Haz clic derecho en la carátula de lo que suena y elige «Me gusta».",style=OtoType.rowSub,color=Color.White.copy(alpha=.5f)) else TextButton(onClick=onFind){Text("Buscar canciones")}
            }
        }
        items(rows,key={"${it.value.id}:${it.index}"},contentType={"song"}) { (i,h) ->
            PlaylistContextMenu({ songActions(h,list.id) }) {
                // Como en Oto: carátula, título y artista; sin columnas de tabla.
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val fill = animateColorAsState(when {
                    h.id == currentId -> palette.primary.copy(if (hovered) .16f else .09f)
                    hovered -> LocalDesktopColors.current.bgCardHover
                    else -> Color.Transparent
                }, androidx.compose.animation.core.tween(80), label = "playlistHover")
                SongRow(h,h.id==currentId,palette.primary,Modifier.fillMaxWidth().bleed().clip(RowShape).drawBehind { val c = fill.value; if (c.alpha > 0.001f) drawRect(c) }.hoverable(interaction).clickable{play(i)},
                    titleColor=if(h.id==currentId)palette.primary else Color.White,subAlpha=.64f) {SongMenuButton(h.title){ songActions(h,list.id) }}
            }
        }
        if(list.songs.isNotEmpty() && find.isNullOrBlank()) item(key="suggestions") { PlaylistSuggestions(list,currentId,player,prefs,palette,songActions) }
    }
    }
}

/**
 * Buscar en la lista: una lupa pequeña que al pulsarla se estira en un campo. Se cierra con Esc o con la misma lupa, e
 * Intro reproduce la primera. [query] es null con la lupa cerrada.
 */
@Composable internal fun ListFinder(query:String?,onQuery:(String?)->Unit,accent:Color,onFirst:()->Unit) {
    val open=query!=null
    val width by animateDpAsState(if(open)220.dp else 36.dp,spring(.76f,850f),label="lupa")
    val fill by animateFloatAsState(if(open)1f else 0f,tween(100),label="fondoLupa")
    // Solo se pide el foco al abrirla: al volver a subir por la lista con algo escrito no se lo quita a nadie.
    var opened by remember{mutableStateOf(false)}
    Row(Modifier.width(width.coerceAtLeast(36.dp)).height(36.dp).clip(CircleShape).background(Color.White.copy(alpha=.07f*fill)).border(1.dp,Color.White.copy(alpha=.08f*fill),CircleShape),verticalAlignment=Alignment.CenterVertically) {
        HoverAction(MobileIcons.search,if(open)"Cerrar la búsqueda (Esc)" else "Buscar en esta lista",onClick={opened=!open;onQuery(if(open)null else "")},tint=if(open)accent else Color.White.copy(alpha=.5f))
        if(query!=null) {
            val focus=remember{FocusRequester()}
            LaunchedEffect(Unit){if(opened){opened=false;focus.requestFocus()}}
            DesktopSearchField(query,{onQuery(it)},Modifier.weight(1f).padding(end=14.dp).focusRequester(focus).semantics{contentDescription="Buscar en esta lista"}.onPreviewKeyEvent { e ->
                if(e.type!=KeyEventType.KeyDown) false
                else if(e.key==Key.Escape) {onQuery(null);true}
                else if(e.key==Key.Enter && query.isNotBlank()) {onFirst();true}
                else false
            },textStyle=OtoType.rowSub.copy(color=Color.White),cursorBrush=SolidColor(accent),decorationBox={ field ->
                Box(contentAlignment=Alignment.CenterStart) {
                    if(query.isEmpty()) Text("Título o artista",style=OtoType.rowSub,color=Color.White.copy(alpha=.38f),maxLines=1,softWrap=false)
                    field()
                }
            })
        }
    }
}

private fun Modifier.playlistCoverGlow(accent: Color) = drawWithCache {
    val radius = 14.dp.toPx()
    val spread = 15.dp.toPx()
    onDrawBehind {
        for (ring in 16 downTo 1) {
            val fraction = ring / 16f
            val outset = spread * fraction
            drawRoundRect(
                color = accent.copy(alpha = (1f - fraction) * 0.023f),
                topLeft = Offset(-outset, -outset),
                size = Size(size.width + 2 * outset, size.height + 2 * outset),
                cornerRadius = CornerRadius(radius + outset),
            )
        }
    }
}

/** El aleatorio que recuerda [listId], o el de Ajustes si aún no se ha usado (como el móvil). */
@Composable internal fun rememberListShuffle(player:DesktopPlayerConnection,listId:String):Boolean {
    val modes by player.modes.collectAsState()
    val default by player.defaultShuffle.collectAsState()
    return modes[listId]?.shuffle ?: default
}

@Composable internal fun PlaylistMosaic(list:LocalPlaylist,accent:Color,modifier:Modifier=Modifier,radius:Dp=14.dp,sizeHint:Dp?=null) {
    val arts=remember(list){list.songs.take(4).map{it.artwork}}
    val cellHint = sizeHint?.div(2)
    Box(modifier.clip(RoundedCornerShape(radius)).background(Color.White.copy(alpha=.04f)),contentAlignment=Alignment.Center) {
        if(list.id==LIKED_ID) LikedCover(list,accent,Modifier.fillMaxSize())
        else if(arts.size>1) Column(Modifier.fillMaxSize()) { for(row in 0..1) Row(Modifier.weight(1f)) { for(col in 0..1) LibraryArt(arts.getOrNull(row*2+col),Modifier.weight(1f).fillMaxHeight(),rounded=false,sizeHint=cellHint) } }
        else if(arts.isNotEmpty()) LibraryArt(arts.first(),Modifier.fillMaxSize(),rounded=false,sizeHint=sizeHint)
        else Icon(MobileIcons.libraryMusic,null,Modifier.size(38.dp),tint=Color.White.copy(alpha=.22f))
    }
}

@Composable private fun PlaylistSuggestions(list:LocalPlaylist,currentId:String?,player:DesktopPlayerConnection,prefs:Prefs,palette:ArtworkPalette,songActions:(Heard,String?)->List<ContextMenuItem>) {
    var round by remember(list.id){mutableIntStateOf(0)}
    val scope=rememberCoroutineScope()
    val suggestions by produceState<List<SongItem>?>(null,list.id,round) {
        value=null
        value=withContext(Dispatchers.IO) {
            val rnd=Random(list.id.hashCode()*31+round)
            val newest=if(round==0)listOf(if(list.id==LIKED_ID)list.songs.first() else list.songs.last()) else emptyList()
            val seeds=(newest+list.songs.shuffled(rnd)).distinctBy{it.id}.take(3)
            val pages=coroutineScope {seeds.map { h->async {runCatching{Radio(h.id).more().getOrDefault(emptyList())}.getOrDefault(emptyList())} }.awaitAll()}
            val have=list.songs.flatMapTo(HashSet()){listOf(it.id,songKey(it.title,it.artist))};val seen=HashSet<String>();val result=mutableListOf<SongItem>()
            for(i in 0 until (pages.maxOfOrNull{it.size}?:0)) for(page in pages) {val song=page.getOrNull(i)?:continue;val key=songKey(song.title,song.artists.joinToString{it.name});if(song.id !in have && key !in have && seen.add(song.id) && seen.add(key))result+=song}
            result.take(5)
        }
    }
    val inList=list.songs.mapTo(HashSet()){it.id}
    Column(Modifier.fillMaxWidth().padding(top=28.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {Column(Modifier.weight(1f)){Text("Recomendadas",style=OtoType.section);Text("Parecidas a lo que tiene esta lista",style=OtoType.rowSub,color=Color.White.copy(alpha=.45f))};TextButton(onClick={round++}){Text("Otras")}}
        if(suggestions==null)LinearProgressIndicator(Modifier.fillMaxWidth(),color=palette.primary)
        else if(suggestions!!.isEmpty())Text("No han llegado: prueba con «Otras».",style=OtoType.rowSub,color=Color.White.copy(alpha=.5f))
        else suggestions!!.filter{it.id !in inList}.forEach { song ->
            val h=Heard(song.id,song.title,song.artists.joinToString{it.name},song.thumbnail,song.artists.firstOrNull()?.id)
            PlaylistContextMenu(songActions(h,null)) {
                SongRow(h,h.id==currentId,palette.primary,Modifier.fillMaxWidth().bleed().clip(RowShape).clickable{player.play(song)}) {
                    HoverAction(MobileIcons.add,"Añadir a la lista",onClick={scope.launch{if(list.id==LIKED_ID)prefs.setLiked(h,true)else prefs.addToPlaylist(list.id,h)}})
                }
            }
        }
    }
}

@Composable
private fun PlaylistSubtitle(songs: List<Heard>, downloaded: Boolean, downloads: DesktopDownloads) {
    val suffix = if (!downloaded) "" else {
        val entries by downloads.entries.collectAsState()
        val got = remember(songs, entries) { songs.count { entries[it.id]?.state == DesktopDownloads.State.Done } }
        if (got == songs.size) " · descargada" else " · descargando ($got de ${songs.size})"
    }
    Text(songCount(songs.size) + suffix, style = OtoType.rowSub, color = Color.White.copy(alpha = .5f))
}
