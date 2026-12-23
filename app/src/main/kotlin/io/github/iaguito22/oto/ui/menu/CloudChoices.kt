package io.github.iaguito22.oto.ui.menu

import io.github.iaguito22.oto.ui.AccountListRows
import io.github.iaguito22.oto.ui.AccountListChoice
import io.github.iaguito22.oto.ui.CloudChoicesBody
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.songCount
import io.github.iaguito22.oto.account.Cloud

@Composable
internal fun CloudChoices(cloud: Cloud, local: List<LocalPlaylist>) {
    CloudChoicesBody(
        cloud,
        importLiked=AccountListChoice("LM","Me gusta","De YouTube Music a Oto"),
        exports=listOf(AccountListChoice(LIKED_ID,"Me gusta","Sincronizar tus Me gusta con YouTube Music"))+local.map { AccountListChoice(it.id,it.name,songCount(it.songs.size)) },
        footer="Desmarcar una lista no la borra. Puedes cambiar tu selección aquí cuando quieras.",
    ) { parts ->
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            parts.head()
            AccountListRows(parts.shown,parts.selected,parts.enabled,parts.onToggle,Modifier.heightIn(min=100.dp,max=220.dp))
            parts.action(false)
            parts.note()
        }
    }
}
