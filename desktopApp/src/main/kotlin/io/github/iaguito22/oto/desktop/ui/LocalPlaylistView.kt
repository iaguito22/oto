package io.github.iaguito22.oto.desktop.ui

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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.desktop.playback.*
import io.github.iaguito22.oto.importer.songKey
import io.github.iaguito22.oto.playback.Radio
import io.github.iaguito22.oto.playback.CollectionPlayback
import io.github.iaguito22.oto.playback.collectionPlayback
import io.github.iaguito22.oto.playback.toggleCollection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.*
import kotlin.random.Random

@Composable
internal fun LocalPlaylistView(list:LocalPlaylist,currentId:String?,player:DesktopPlayerConnection,prefs:Prefs,downloads:DesktopDownloads,palette:ArtworkPalette,onSave:(Heard)->Unit,onBack:()->Unit,onFind:()->Unit,onArtist:(String,String)->Unit,actions:List<ContextMenuItem>,coverGlow:Boolean=false) {
    // Igual que en el modo de ventanas en las dos interfaces (lo prefiere Iago); el hueco del dock sigue en contentPadding.
    val immersive = false
    val scroll = rememberLazyListState()
    val scope=rememberCoroutineScope()
    val flipped by prefs.sortFlipped.collectAsState(initial=emptySet())
    val wanted by prefs.downloadLists.collectAsState(initial=emptySet())
    val shuffle=rememberListShuffle(player,list.id)
    var menuOpen by remember(list.id){mutableStateOf(false)}
    val shown=remember(list,flipped){ if(list.id in flipped) list.copy(songs=list.songs.reversed()) else list }
    val newest=(list.id==LIKED_ID) != (list.id in flipped)
    val downloaded=list.id in wanted
    fun play(index:Int?) {player.playLocal(shown,index,newest)}
    // La búsqueda de esta lista: null con la lupa cerrada. Solo filtra lo que se ve; lo que suena sigue siendo la lista entera.
    var find by remember(list.id){mutableStateOf<String?>(null)}
    val rows=remember(shown,find){findInList(shown.songs,find.orEmpty())}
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
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val compactHeader = immersive && maxWidth < 560.dp
    val wideHeader = immersive && maxWidth >= 600.dp
    val transport: @Composable () -> Unit = {
            val source by player.source.collectAsState()
            val now by player.state.collectAsState()
            val playback=collectionPlayback(source,now.id,now.playing,localId=list.id)
            Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                FilledIconButton(onClick={if(!player.toggleCollection(localId=list.id))play(null)},
                    modifier=Modifier.size(if(compactHeader)40.dp else 48.dp).semantics { contentDescription=playback.label(list.name) },
                    colors=IconButtonDefaults.filledIconButtonColors(containerColor=palette.primary,contentColor=Color(0xFF101010))) {
                    CollectionPlayIcon(playback==CollectionPlayback.Pause,28.dp,LocalContentColor.current)
                }
                HoverAction(MobileIcons.shuffle,if(shuffle) "Desactivar aleatorio" else "Activar aleatorio",onClick={player.setShuffle(!shuffle,list.id)},tint=if(shuffle)palette.primary else Color.White.copy(.6f))
                Spacer(Modifier.weight(1f))
                if(list.songs.size>1) TextButton(onClick={scope.launch { prefs.flipSort(list.id) }},contentPadding=PaddingValues(horizontal=6.dp)) {
                    Text(if(newest)"Recientes" else "Tu orden",style=OtoType.rowSub,color=Color.White.copy(.65f))
                    Icon(MobileIcons.swapVert,null,Modifier.padding(start=6.dp).size(16.dp))
                }
                Box {
                    HoverAction(MobileIcons.moreHoriz,"Opciones de la lista",onClick={menuOpen=true})
                    LibraryDropdownMenu(menuOpen,{menuOpen=false},shape=RoundedCornerShape(18.dp),modifier=Modifier.width(230.dp)) {
                        actions.forEach { action -> DropdownMenuItem(text={Text(action.label,style=OtoType.rowSub,color=if(action.label.startsWith("Eliminar"))Danger else Color.White)},onClick={menuOpen=false;action.onClick()}) }
                    }
                }
            }
    }
    LazyColumn(Modifier.fillMaxSize(),state=scroll,contentPadding=PaddingValues(bottom=28.dp+LocalFloatingDockInset.current),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        item(key="header") {
            Column(Modifier.fillMaxWidth().padding(bottom=if(immersive)8.dp else 24.dp)) {
                if(!immersive || list.songs.isEmpty()) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    BackButton(onClick = onBack)
                    Spacer(Modifier.weight(1f))
                    Box {
                        HoverAction(MobileIcons.moreHoriz,"Opciones de la lista",onClick={menuOpen=true})
                        LibraryDropdownMenu(menuOpen,{menuOpen=false},shape=RoundedCornerShape(18.dp),modifier=Modifier.width(230.dp)) {
                            listActions.forEach { action -> DropdownMenuItem(text={Text(action.label,style=OtoType.rowSub,color=if(action.label.startsWith("Eliminar"))Danger else Color.White)},onClick={menuOpen=false;action.onClick()}) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top=if(immersive)4.dp else 12.dp,start=if(coverGlow)16.dp else if(immersive)0.dp else 8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(24.dp)) {
                    val glow = if (coverGlow) Modifier.playlistCoverGlow(palette.primary) else Modifier
                    PlaylistMosaic(list,palette.primary,Modifier.size(if(compactHeader)80.dp else 140.dp).then(glow))
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(list.name,style=if(compactHeader)OtoType.title.copy(fontSize=24.sp,lineHeight=28.sp) else OtoType.display,maxLines=if(immersive)2 else 3,overflow=TextOverflow.Ellipsis)
                        PlaylistSubtitle(list.songs, downloaded, downloads)
                        if(wideHeader && list.songs.isNotEmpty()) transport()
                        if(!immersive && list.songs.isNotEmpty()) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(onClick={play(null)},colors=ButtonDefaults.buttonColors(containerColor=palette.primary,contentColor=Color(0xFF101010))) {Text("Reproducir",fontWeight=FontWeight.SemiBold)}
                            HoverAction(MobileIcons.shuffle,if(shuffle) "Desactivar aleatorio" else "Activar aleatorio",onClick={player.setShuffle(!shuffle,list.id)},tint=if(shuffle)palette.primary else Color.White.copy(alpha=.6f))
                        }
                    }
                }
            }
        }
        if(immersive && !wideHeader && list.songs.isNotEmpty()) item(key="transport") {
            transport()
        }
        if(!immersive && list.songs.size>1) item(key="sort") {
            Row(Modifier.fillMaxWidth().padding(end=8.dp),verticalAlignment=Alignment.CenterVertically) {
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
            Text("Nada con «${find.orEmpty().trim()}» en esta lista",Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=28.dp),style=OtoType.body,color=Color.White.copy(alpha=.5f))
        }
        if(list.songs.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(36.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(if(list.id==LIKED_ID)"Aún no te gusta nada" else "Aún no tiene canciones",style=OtoType.section)
                if(list.id==LIKED_ID)Text("Toca dos veces la carátula de lo que suena para añadirla.",style=OtoType.rowSub,color=Color.White.copy(alpha=.5f)) else TextButton(onClick=onFind){Text("Buscar canciones")}
            }
        }
        items(rows,key={"${it.value.id}:${it.index}"}) { (i,h) ->
            val actions=songActions(h,list.id)
            PlaylistContextMenu(actions) {
                // Como en Oto: carátula, título y artista; sin columnas de tabla.
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val fill by animateColorAsState(when {
                    h.id == currentId -> palette.primary.copy(if (hovered) .16f else .09f)
                    hovered -> LocalDesktopColors.current.bgCardHover
                    else -> Color.Transparent
                }, androidx.compose.animation.core.tween(150), label = "playlistHover")
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(fill)
                    .hoverable(interaction).clickable{play(i)}.padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    LibraryArt(h.artwork,Modifier.size(48.dp))
                    Column(Modifier.weight(1f)){Text(h.title,style=OtoType.rowTitle,color=if(h.id==currentId)palette.primary else Color.White,maxLines=1,overflow=TextOverflow.Ellipsis);Text(h.artist,style=OtoType.rowSub,color=Color.White.copy(alpha=.64f),maxLines=1,overflow=TextOverflow.Ellipsis)}
                    if(h.id==currentId)Icon(MobileIcons.graphicEq,"Sonando",Modifier.size(17.dp),tint=palette.primary)
                    SongMenuButton(h.title,actions)
                }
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
    val width by animateDpAsState(if(open)220.dp else 36.dp,spring(.78f,420f),label="lupa")
    val fill by animateFloatAsState(if(open)1f else 0f,tween(180),label="fondoLupa")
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

@Composable internal fun PlaylistMosaic(list:LocalPlaylist,accent:Color,modifier:Modifier=Modifier,radius:Dp=14.dp) {
    val arts=remember(list){list.songs.take(4).map{it.artwork}}
    Box(modifier.clip(RoundedCornerShape(radius)).background(Color.White.copy(alpha=.04f)),contentAlignment=Alignment.Center) {
        if(list.id==LIKED_ID) LikedCover(list,accent,Modifier.fillMaxSize())
        else if(arts.size>1) Column(Modifier.fillMaxSize()) { for(row in 0..1) Row(Modifier.weight(1f)) { for(col in 0..1) LibraryArt(arts.getOrNull(row*2+col),Modifier.weight(1f).fillMaxHeight(),rounded=false) } }
        else if(arts.isNotEmpty()) LibraryArt(arts.first(),Modifier.fillMaxSize(),rounded=false)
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
                Row(Modifier.fillMaxWidth().clickable{player.play(song)}.padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    LibraryArt(h.artwork,Modifier.size(48.dp));Column(Modifier.weight(1f)){Text(h.title,style=OtoType.rowTitle,maxLines=1,overflow=TextOverflow.Ellipsis);Text(h.artist,style=OtoType.rowSub,color=Color.White.copy(alpha=.45f),maxLines=1)}
                    if(h.id==currentId)Icon(MobileIcons.graphicEq,"Sonando",Modifier.size(17.dp),tint=palette.primary)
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

internal fun songCount(count: Int): String = if (count == 1) "1 canción" else "$count canciones"
