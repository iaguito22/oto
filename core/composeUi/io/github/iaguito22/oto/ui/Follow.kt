package io.github.iaguito22.oto.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.metrolist.innertube.models.ArtistItem
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.toFollowed
import io.github.iaguito22.oto.ui.menu.Page
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal class Follow(val on: Boolean, val toggle: () -> Unit)

/**
 * El botón de seguir de la página de un artista. Null mientras no se sabe si lo sigues o la página no ha cargado: hasta
 * entonces faltan su foto y su canal. A uno que ya sigues se le puede dejar de seguir también sin red.
 */
@Composable
internal fun rememberFollow(prefs: Prefs, page: Page.Remote): Follow? {
    val artist = remember(page.item) { (page.item as? ArtistItem)?.toFollowed() } ?: return null
    val following by remember(prefs, artist) { prefs.followed.map { l -> l.any(artist::isSame) } }.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val on = following ?: return null
    if (!on && (page.songs == null || page.error != null)) return null
    return Follow(on) { scope.launch { prefs.setFollowed(artist, !on) } }
}
