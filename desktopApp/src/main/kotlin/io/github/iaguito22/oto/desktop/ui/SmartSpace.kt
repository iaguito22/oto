package io.github.iaguito22.oto.desktop.ui

import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.songCount
import io.github.iaguito22.oto.ui.menu.Recent
import kotlinx.coroutines.launch

/** Una lista hecha con lo tuyo, como en el móvil: se pone o se guarda como lista tuya, pero no se edita. */
@Composable
internal fun SmartSpace(list: LocalPlaylist, currentId: String?, player: DesktopPlayerConnection, prefs: Prefs, palette: ArtworkPalette, onSave: (Heard) -> Unit, onArtist: (String, String) -> Unit, onBack: () -> Unit) {
    val songActions = rememberSongActions(player, prefs, onSave, onArtist)
    var saving by remember(list.id) { mutableStateOf(false) }
    CollectionPage(onBack) { LazyColumn(Modifier.fillMaxSize(), contentPadding=PaddingValues(bottom=28.dp+LocalFloatingDockInset.current), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item(key = "header") {
            CollectionHeader(list.name, { PlaylistMosaic(list, palette.primary, Modifier.size(140.dp)) }) {
                Text("${songCount(list.songs.size)} · hecha con lo tuyo", style = OtoType.rowSub, color = Color.White.copy(alpha = .5f))
                CollectionActions(player, list.id, palette.primary, onPlay = { player.playLocal(list, null, false) }) {
                    HoverAction(MobileIcons.add, "Guardar como lista", onClick = { saving = true })
                }
            }
        }
        itemsIndexed(list.songs, key = { i, h -> "${h.id}:$i" }) { i, h ->
            val actions = songActions(h, null)
            PlaylistContextMenu(actions) {
                SongRow(h, h.id == currentId, palette.primary, Modifier.fillMaxWidth().bleed().clip(RowShape).clickable { player.playLocal(list, i, false) }) { SongMenuButton(h.title, actions) }
            }
        }
    } }
    if (saving) SaveSongsDialog(list.name, list.songs, list.songs.firstOrNull()?.artwork, prefs, palette) { saving = false }
}

/** Guardar varias canciones de golpe: en Me gusta, en una lista tuya o, con [offerNew], en una nueva con [name]. */
@Composable
internal fun SaveSongsDialog(name: String, tracks: List<Heard>, artwork: String?, prefs: Prefs, palette: ArtworkPalette, offerNew: Boolean = true, onDismiss: () -> Unit) {
    val lists by prefs.playlists.collectAsState(initial = emptyList())
    val liked by prefs.likedIds.collectAsState(initial = emptySet())
    val scope = rememberCoroutineScope()
    LibraryDialog("Guardar canciones", onDismiss, { LibraryArt(artwork, Modifier.size(62.dp)) }, spacing = 18.dp, headGap = 14.dp, subtitle = {
        DialogSubtitle(name)
        Text(songCount(tracks.size), style = OtoType.rowSub, color = palette.primary)
    }) {
        LazyColumn(Modifier.heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (offerNew && lists.none { it.name.equals(name, true) }) item(key = "new") {
                Row(Modifier.fillMaxWidth().bleed().clip(RowShape).clickable { scope.launch { prefs.createPlaylist(name, tracks) }; onDismiss() }.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(40.dp).clip(rowArtShape(8.dp)).background(palette.primary.copy(alpha = .18f)), contentAlignment = Alignment.Center) { Icon(MobileIcons.add, null, Modifier.size(19.dp), tint = palette.primary) }
                    Text("Nueva lista «$name»", Modifier.weight(1f), style = OtoType.body, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            item(key = "liked") {
                val saved = tracks.all { it.id in liked }
                SaveDestination("Me gusta", null, saved, palette, true) { if (!saved) scope.launch { tracks.forEach { prefs.setLiked(it, true) } } }
            }
            items(lists, key = { it.id }) { list ->
                val listIds = remember(list.songs) { list.songs.mapTo(HashSet()) { it.id } }
                val saved = remember(tracks, listIds) { tracks.all { it.id in listIds } }
                SaveDestination(list.name, list.songs.firstOrNull()?.artwork, saved, palette, false) { if (!saved) scope.launch { prefs.addAllToPlaylist(list.id, tracks) } }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { Button(onClick = onDismiss) { Text("Listo") } }
    }
}

/** «Hecho con lo tuyo»: las listas que se hacen solas, arriba de Explorar (como en el móvil). */
@Composable
internal fun SmartRow(smart: List<LocalPlaylist>, palette: ArtworkPalette, onOpen: (LocalPlaylist) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Hecho con lo tuyo", style = OtoType.section)
        val single = smart.singleOrNull()
        if(single != null && LocalFloatingDockInset.current > 0.dp) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.primary.copy(.07f)).clickable { onOpen(single) }.padding(8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                PlaylistMosaic(single,palette.primary,Modifier.size(64.dp),radius=8.dp)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Text(single.name,style=OtoType.rowTitle,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(songCount(single.songs.size),style=OtoType.rowSub,color=Color.White.copy(.5f))
                }
                Text("Ver lista",style=OtoType.rowSub,color=palette.primary,modifier=Modifier.padding(end=10.dp))
            }
        } else AdaptiveCovers(150.dp, 18.dp) { widths ->
            LazyRow(Modifier.bleed(), contentPadding = PaddingValues(horizontal = Bleed), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                itemsIndexed(smart, key = { _, item -> item.id }) { i, l ->
                    Column(Modifier.width(widths[i % widths.size]).coverClick { onOpen(l) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PlaylistMosaic(l, palette.primary, Modifier.fillMaxWidth().aspectRatio(1f))
                        Text(l.name, Modifier.steadyLine(OtoType.rowTitle), style = OtoType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(songCount(l.songs.size), style = OtoType.rowSub, color = Color.White.copy(alpha = .38f), maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Lo buscado hace poco, con el buscador vacío: búsquedas y lo que abriste desde ellas, cada cosa con su ×. */
@Composable
internal fun RecentSearches(list: List<Recent>?, onPick: (Recent) -> Unit, onForget: (Recent) -> Unit) {
    when {
        list == null -> Unit
        list.isEmpty() -> Column(Modifier.fillMaxWidth().padding(vertical = 60.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(MobileIcons.search, null, Modifier.size(40.dp), tint = Color.White.copy(alpha = .25f))
            Text("Busca lo que quieras", style = OtoType.section)
            Text("Canciones, artistas, álbumes o listas. Lo que busques se queda aquí.", textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = OtoType.rowSub, color = Color.White.copy(alpha = .5f))
        }
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding=PaddingValues(bottom=20.dp+LocalFloatingDockInset.current), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item(key = "title") { Text("RECIENTES", style = OtoType.label, color = Color.White.copy(alpha = .5f), modifier = Modifier.padding(bottom = 6.dp)) }
            items(list, key = { it.key }) { r ->
                Row(Modifier.bleed().fillMaxWidth().clip(RowShape).focusProperties { canFocus = false }.clickable { onPick(r) }.padding(horizontal = Bleed, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (r.kind == Recent.Kind.Query) Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = .06f)), contentAlignment = Alignment.Center) {
                        Icon(MobileIcons.history, null, Modifier.size(22.dp), tint = Color.White.copy(alpha = .5f))
                    } else Box(Modifier.size(44.dp).clip(if (r.kind == Recent.Kind.Artist) CircleShape else rowArtShape(8.dp))) { LibraryArt(r.art, Modifier.fillMaxSize(), rounded = false) }
                    Column(Modifier.weight(1f)) {
                        Text(r.title, Modifier.steadyLine(OtoType.rowTitle), style = OtoType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = r.label
                        if (sub != null) Text(sub, style = OtoType.rowSub, color = Color.White.copy(alpha = .45f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    HoverAction(MobileIcons.close, "Quitar", onClick = { onForget(r) })
                }
            }
        }
    }
}
