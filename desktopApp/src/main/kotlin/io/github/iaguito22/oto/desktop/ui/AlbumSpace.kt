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
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.PlaylistItem
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.playback.CollectionPlayback
import io.github.iaguito22.oto.playback.collectionPlayback
import io.github.iaguito22.oto.playback.toggleCollection
import io.github.iaguito22.oto.ui.menu.Page

/** De quién es, el año y cuántas canciones tiene: lo que se sepa, sin puntos sueltos. */
internal fun collectionSubtitle(page:Page.Remote):String {
    val songs=page.songs.orEmpty()
    val count=if(songs.isEmpty()) null else songCount(songs.size)
    return when(val item=page.item) {
        is AlbumItem -> listOfNotNull(
            item.artists?.joinToString{it.name}?.takeIf{it.isNotBlank()}
                // Al abrirlo desde un enlace o el artista no trae de quién es: vale el de más de la mitad de sus canciones.
                ?: songs.groupingBy{song->song.artists.firstOrNull()?.name}.eachCount().entries.firstOrNull{it.value*2>songs.size}?.key?.takeIf{it.isNotBlank()},
            item.year?.toString(),count).joinToString(" · ")
        is PlaylistItem -> listOfNotNull(item.author?.name?.takeIf{it.isNotBlank()},item.songCountText?.takeIf{it.isNotBlank()} ?: count).joinToString(" · ")
        else -> ""
    }
}

@Composable
internal fun AlbumSpace(page:Page.Remote,currentId:String?,player:DesktopPlayerConnection,prefs:Prefs,palette:ArtworkPalette,onSave:(Heard)->Unit,onBack:()->Unit,onRetry:()->Unit,onArtist:(String,String)->Unit) {
    val album=page.item
    val songs=page.songs
    val source by player.source.collectAsState()
    val now by player.state.collectAsState()
    val playback=collectionPlayback(source,now.id,now.playing,item=album)
    var saving by remember(album.id){mutableStateOf(false)}
    fun play(index:Int?) {if(!songs.isNullOrEmpty()){player.playAll(songs,index,album)}}
    val songActions=rememberSongActions(player,prefs,onSave,onArtist)
    CollectionPage(onBack,top={HoverAction(MobileIcons.share,"Copiar enlace",onClick={copyText(album.shareLink)})}) { LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=28.dp+LocalFloatingDockInset.current),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        item(key="header") {
            CollectionHeader(album.title,{LibraryArt(album.thumbnail,Modifier.size(140.dp))}) {
                val sub=remember(page){collectionSubtitle(page)}
                if(sub.isNotBlank())Text(sub,style=OtoType.rowSub,color=Color.White.copy(alpha=.5f),maxLines=2,overflow=TextOverflow.Ellipsis)
                if(!songs.isNullOrEmpty())CollectionActions(player,album.id,palette.primary,onPlay={if(!player.toggleCollection(item=album))play(null)},label={
                    Text(when(playback) {
                        CollectionPlayback.Pause -> "Pausar"
                        CollectionPlayback.Resume -> "Reanudar"
                        CollectionPlayback.Start -> "Reproducir"
                    },fontWeight=FontWeight.SemiBold)
                }) {HoverAction(MobileIcons.add,"Guardar canciones",onClick={saving=true})}
            }
        }
        when {
            page.error!=null -> item{LoadNotice(page.error!!,Modifier.padding(vertical=12.dp),onRetry)}
            songs==null -> item{LinearProgressIndicator(Modifier.fillMaxWidth(),color=palette.primary)}
            songs.isEmpty() -> item{Text("No hay canciones disponibles.",Modifier.padding(20.dp),style=OtoType.rowSub,color=Color.White.copy(alpha=.5f))}
            else -> itemsIndexed(songs,key={i,s->"${s.id}:$i"}){i,song ->
                val h=song.toHeard();val actions=songActions(h,null)
                PlaylistContextMenu(actions) {
                    SongRow(h,h.id==currentId,palette.primary,Modifier.fillMaxWidth().bleed().clip(RowShape).clickable{play(i)}) {SongMenuButton(h.title,actions)}
                }
            }
        }
    } }
    if(saving && !songs.isNullOrEmpty()) {
        val tracks=remember(songs){songs.map{it.toHeard()}}
        SaveSongsDialog(album.title,tracks,album.thumbnail,prefs,palette,offerNew=false) {saving=false}
    }
}
