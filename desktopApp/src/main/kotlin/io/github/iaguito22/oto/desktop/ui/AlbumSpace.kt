package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.PlaylistItem
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.playback.CollectionPlayback
import io.github.iaguito22.oto.playback.collectionPlayback
import io.github.iaguito22.oto.playback.toggleCollection
import io.github.iaguito22.oto.ui.menu.Page
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

@Composable
internal fun AlbumSpace(page:Page.Remote,currentId:String?,player:DesktopPlayerConnection,prefs:Prefs,palette:ArtworkPalette,onSave:(Heard)->Unit,onBack:()->Unit,onArtist:(String,String)->Unit) {
    val album=page.item
    val songs=page.songs
    val shuffle=rememberListShuffle(player,album.id)
    val source by player.source.collectAsState()
    val now by player.state.collectAsState()
    val playback=collectionPlayback(source,now.id,now.playing,item=album)
    var saving by remember(album.id){mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    fun play(index:Int?) {if(!songs.isNullOrEmpty()){player.playAll(songs,index,album)}}
    val songActions=rememberSongActions(player,prefs,onSave,onArtist)
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=28.dp+LocalFloatingDockInset.current),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        item(key="header") {Column(Modifier.fillMaxWidth().padding(bottom=24.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                HoverAction(MobileIcons.arrowBack,"Volver",onClick=onBack);Spacer(Modifier.weight(1f))
                HoverAction(MobileIcons.share,"Copiar enlace",onClick={runCatching{Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(album.shareLink),null)}})
            }
            Row(Modifier.fillMaxWidth().padding(top=12.dp,start=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(24.dp)) {
                LibraryArt(album.thumbnail,Modifier.size(140.dp))
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(album.title,style=OtoType.display,maxLines=3,overflow=TextOverflow.Ellipsis)
                    val sub=when(album) {
                        is AlbumItem -> listOfNotNull(album.artists?.joinToString{it.name}?.takeIf{it.isNotBlank()},album.year?.toString()).joinToString(" · ")
                        is PlaylistItem -> listOfNotNull(album.author?.name,album.songCountText).joinToString(" · ")
                        else -> ""
                    }
                    if(sub.isNotBlank())Text(sub,style=OtoType.rowSub,color=Color.White.copy(alpha=.5f),maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(!songs.isNullOrEmpty())Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Button(onClick={if(!player.toggleCollection(item=album))play(null)},colors=ButtonDefaults.buttonColors(containerColor=palette.primary,contentColor=Color(0xFF101010))) {
                            CollectionPlayIcon(playback==CollectionPlayback.Pause,20.dp,LocalContentColor.current)
                            Spacer(Modifier.width(6.dp))
                            Text(when(playback) {
                                CollectionPlayback.Pause -> "Pausar"
                                CollectionPlayback.Resume -> "Reanudar"
                                CollectionPlayback.Start -> "Reproducir"
                            },fontWeight=FontWeight.SemiBold)
                        }
                        HoverAction(MobileIcons.shuffle,if(shuffle)"Desactivar aleatorio" else "Activar aleatorio",onClick={player.setShuffle(!shuffle,album.id)},tint=if(shuffle)palette.primary else Color.White.copy(alpha=.6f))
                        HoverAction(MobileIcons.add,"Guardar canciones",onClick={saving=true})
                    }
                }
            }
        }}
        when {
            page.error!=null -> item{Text("No se pudo abrir · ${page.error}",Modifier.padding(20.dp),style=OtoType.rowSub,color=Color.White.copy(alpha=.5f))}
            songs==null -> item{LinearProgressIndicator(Modifier.fillMaxWidth(),color=palette.primary)}
            songs.isEmpty() -> item{Text("No hay canciones disponibles.",Modifier.padding(20.dp),style=OtoType.rowSub,color=Color.White.copy(alpha=.5f))}
            else -> itemsIndexed(songs,key={i,s->"${s.id}:$i"}){i,song ->
                val h=song.toHeard();val actions=songActions(h,null)
                PlaylistContextMenu(actions) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable{play(i)}.padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                        LibraryArt(h.artwork,Modifier.size(48.dp));Column(Modifier.weight(1f)){Text(h.title,style=OtoType.rowTitle,maxLines=1,overflow=TextOverflow.Ellipsis);Text(h.artist,style=OtoType.rowSub,color=Color.White.copy(alpha=.45f),maxLines=1,overflow=TextOverflow.Ellipsis)}
                        if(h.id==currentId)Icon(MobileIcons.graphicEq,"Sonando",Modifier.size(17.dp),tint=palette.primary)
                        SongMenuButton(h.title,actions)
                    }
                }
            }
        }
    }
    if(saving && !songs.isNullOrEmpty()) {
        val lists by prefs.playlists.collectAsState(initial=emptyList())
        val liked by prefs.likedIds.collectAsState(initial=emptySet())
        val tracks=remember(songs){songs.map{it.toHeard()}}
        Dialog(onDismissRequest={saving=false}) {
            Column(Modifier.width(390.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF242826)).border(1.dp,Color.White.copy(alpha=.08f),RoundedCornerShape(24.dp)).padding(24.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    LibraryArt(album.thumbnail,Modifier.size(62.dp))
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text("Guardar canciones",style=OtoType.section)
                        Text(album.title,style=OtoType.rowSub,color=Color.White.copy(alpha=.55f),maxLines=2,overflow=TextOverflow.Ellipsis)
                        Text("${tracks.size} canciones",style=OtoType.rowSub,color=palette.primary)
                    }
                }
                LazyColumn(Modifier.heightIn(max=340.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    item {
                        val saved=tracks.all{it.id in liked}
                        SaveDestination("Me gusta",null,saved,palette,true) { if(!saved)scope.launch { tracks.forEach { prefs.setLiked(it,true) } } }
                    }
                    items(lists,key={it.id}) { list ->
                        val listIds = remember(list.songs) { list.songs.mapTo(HashSet()) { it.id } }
                        val saved = remember(tracks, listIds) { tracks.all { it.id in listIds } }
                        SaveDestination(list.name,list.songs.firstOrNull()?.artwork,saved,palette,false) { if(!saved)scope.launch { prefs.addAllToPlaylist(list.id,tracks) } }
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) { Button(onClick={saving=false}) { Text("Listo") } }
            }
        }
    }
}
