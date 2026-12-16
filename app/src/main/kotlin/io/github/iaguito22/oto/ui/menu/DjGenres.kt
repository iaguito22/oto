package io.github.iaguito22.oto.ui.menu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.dj.DjGenre
import io.github.iaguito22.oto.dj.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Tus géneros para el DJ, de más a menos escuchado (ver [io.github.iaguito22.oto.dj.GenreStore.top]). Salen al momento
 * de lo ya guardado y, mientras se ve, se miran los que falten (poco a poco: iTunes limita las consultas).
 */
@Composable
fun rememberDjGenres(): List<DjGenre> {
    val app = LocalContext.current.applicationContext as OtoApp
    return produceState(cachedDjGenres) {
        val profile = withContext(Dispatchers.Default) {
            Profile(app.prefs.playlists.first(), app.prefs.liked.first(), app.prefs.history.first(), app.plays.all(), System.currentTimeMillis())
        }
        val genres = app.genres.ready()
        val initial = withContext(Dispatchers.Default) { genres.top(profile) }
        cachedDjGenres = initial
        value = initial
        runCatching {
            withContext(Dispatchers.Default) {
                genres.fill(profile, onFound = {
                    val updated = genres.top(profile)
                    cachedDjGenres = updated
                    value = updated
                })
            }
        }
        val finalList = withContext(Dispatchers.Default) { genres.top(profile) }
        cachedDjGenres = finalList
        value = finalList
    }.value
}

@Volatile
private var cachedDjGenres: List<DjGenre> = emptyList()
