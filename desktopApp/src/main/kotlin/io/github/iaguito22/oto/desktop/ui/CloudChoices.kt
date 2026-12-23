package io.github.iaguito22.oto.desktop.ui

import io.github.iaguito22.oto.ui.AccountListRows
import io.github.iaguito22.oto.ui.AccountListChoice
import io.github.iaguito22.oto.ui.CloudChoicesBody
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.songCount
import io.github.iaguito22.oto.account.YOUTUBE_LIKES_LIST_ID
import io.github.iaguito22.oto.account.Cloud

@Composable
internal fun CloudChoices(cloud: Cloud, local: List<LocalPlaylist>) {
    CloudChoicesBody(
        cloud,
        importLiked=AccountListChoice("LM","Me gusta de YouTube Music","Importar como lista independiente"),
        exports=listOf(AccountListChoice(LIKED_ID,"Me gusta de Oto","Guardar como lista independiente en YouTube Music"))+
            local.filter { it.id != YOUTUBE_LIKES_LIST_ID }.map { AccountListChoice(it.id,it.name,songCount(it.songs.size),it.songs.firstOrNull()?.artwork) },
        footer="Los Me gusta de Oto y YouTube Music se guardan por separado. Desmarcar una lista no la borra.",
    ) { shown, selected, enabled, onToggle ->
        val listState=rememberLazyListState()
        Box(Modifier.fillMaxWidth().heightIn(min=100.dp,max=220.dp)) {
            AccountListRows(shown,selected,enabled,onToggle,Modifier.padding(end=10.dp),listState) { LibraryArt(it.artwork,Modifier.size(40.dp)) }
            VerticalScrollbar(rememberScrollbarAdapter(listState),Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}
