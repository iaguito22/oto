package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.metrolist.innertube.models.PlaylistItem
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.account.YOUTUBE_LIKES_LIST_ID
import io.github.iaguito22.oto.songCount
import io.github.iaguito22.oto.ui.AccountListChoice
import io.github.iaguito22.oto.ui.AccountListRow
import io.github.iaguito22.oto.ui.CloudChoicesBody

/** [above] y las listas se desplazan juntas; el botón se queda abajo, por encima del dock de «Una ventana». */
@Composable
internal fun CloudChoices(cloud: Cloud, local: List<LocalPlaylist>, available: suspend () -> List<PlaylistItem> = cloud::available, above: @Composable () -> Unit) {
    CloudChoicesBody(
        cloud,
        importLiked=AccountListChoice("LM","Me gusta de YouTube Music","Importar como lista independiente"),
        exports=listOf(AccountListChoice(LIKED_ID,"Me gusta de Oto","Guardar como lista independiente en YouTube Music"))+
            local.filter { it.id != YOUTUBE_LIKES_LIST_ID }.map { AccountListChoice(it.id,it.name,songCount(it.songs.size),it.songs.firstOrNull()?.artwork) },
        footer="Los Me gusta de Oto y YouTube Music se guardan por separado. Desmarcar una lista no la borra.",
        available=available,
    ) { parts ->
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(bottom=8.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                item(key="cuenta") { above() }
                item(key="cabecera") { Column(Modifier.padding(top=15.dp,bottom=9.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) { parts.head() } }
                if(parts.shown.isEmpty()) item(key="nada") { Text("No hay listas con ese nombre",Modifier.padding(14.dp),style=OtoType.rowSub,color=Color.White.copy(alpha=.62f)) }
                items(parts.shown,key={"lista:"+it.id}) { choice ->
                    AccountListRow(choice,choice.id in parts.selected,parts.enabled,parts.onToggle) { LibraryArt(it.artwork,Modifier.size(40.dp)) }
                }
                item(key="nota") { Column(Modifier.padding(top=9.dp)) { parts.note() } }
            }
            Column(Modifier.fillMaxWidth().padding(top=12.dp,bottom=LocalFloatingDockInset.current),verticalArrangement=Arrangement.spacedBy(6.dp)) { parts.action(true) }
        }
    }
}
