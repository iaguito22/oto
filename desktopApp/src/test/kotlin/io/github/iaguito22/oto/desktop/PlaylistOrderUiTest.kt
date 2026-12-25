package io.github.iaguito22.oto.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.metrolist.innertube.YouTube
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.LoopMode
import io.github.iaguito22.oto.PlaylistMode
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.account.Account
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.desktop.playback.DesktopDownloads
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.desktop.ui.ArtworkPalette
import io.github.iaguito22.oto.desktop.ui.LibraryMenus
import io.github.iaguito22.oto.desktop.ui.LibrarySpace
import io.github.iaguito22.oto.desktop.ui.OtoTypography
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.YouTubeCatalog
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.ui.menu.MenuController
import io.github.iaguito22.oto.Shelved
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import kotlin.io.path.createTempDirectory

/** «Reproducir» del clic derecho sobre una lista suena en el orden en que se ve, igual que su botón grande. */
@OptIn(ExperimentalComposeUiApi::class)
class PlaylistOrderUiTest {
    private val dir = createTempDirectory("oto-orden").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val savedProxy = YouTube.proxy

    @After fun clean() { YouTube.proxy = savedProxy; scope.cancel(); dir.deleteRecursively() }

    @Test fun reproducirDelMenuSigueElOrdenQueSeVe() {
        YouTube.proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1))
        OtoDirs.init(File(dir, "files"), File(dir, "cache"))
        val prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "a.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "b.preferences_pb") }),
        )
        val songs = (1..5).map { Heard("s$it", "Canción $it", "Artista $it", null) }
        val id = runBlocking { prefs.createPlaylist("Para el coche", songs) }
        // Guardado antes de abrir el reproductor: lo que se cambia mientras carga sus modos puede quedar pisado.
        runBlocking { prefs.setPlaylistMode(id, PlaylistMode(false, LoopMode.Off)) }
        val list = LocalPlaylist(id, "Para el coche", songs)
        val account = Account(prefs, scope)
        val downloads = DesktopDownloads(prefs, scope)
        val player = DesktopPlayerConnection(prefs, Plays(File(dir, "plays")), YouTubeCatalog(File(dir, "dj")), LyricsStore(File(dir, "lyrics")), downloads, scope)
        runBlocking { withTimeout(10_000) { player.modes.first { it[id]?.shuffle == false } } }
        val menu = MenuController(scope); val importer = Importer(prefs, scope); val cloud = Cloud(prefs, account, scope); val login = BrowserLogin(account, scope)
        val menus = LibraryMenus()
        var clock = 0L
        val scene = ImageComposeScene(900, 700, Density(1f)) {
            MaterialTheme(darkColorScheme(), typography = OtoTypography) {
                LibrarySpace(player, prefs, menu, importer, account, cloud, login, downloads, ArtworkPalette(primary = Color(0xFFA996DC)), {}, {},
                    playerVisible = true, showVolume = false, embedded = true, menus = menus)
            }
        }
        fun pass() = repeat(40) { clock += 16_000_000L; scene.render(clock); Thread.sleep(5) }
        fun played(): List<String> {
            menus.open(Shelved(null, listOf(list))).first { it.label == "Reproducir" }.onClick()
            return player.queue.value.map { it.id }
        }
        try {
            pass()
            assertEquals(songs.map { it.id }, played())
            runBlocking { prefs.flipSort(id); prefs.sortFlipped.first { id in it } }
            pass()
            assertEquals(songs.map { it.id }.reversed(), played())
            assertEquals("empieza por la primera que se ve", 0, player.state.value.index)
            runBlocking { prefs.flipSort(id); prefs.sortFlipped.first { id !in it } }
            pass()
            assertEquals(songs.map { it.id }, played())
        } finally { scene.close() }
    }
}
