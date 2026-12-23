package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.FollowedArtist
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.account.Account
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.desktop.playback.DesktopDownloads
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.desktop.ui.ArtistSpace
import io.github.iaguito22.oto.desktop.ui.ArtworkPalette
import io.github.iaguito22.oto.desktop.ui.LibrarySpace
import io.github.iaguito22.oto.desktop.ui.LocalFloatingDockInset
import io.github.iaguito22.oto.desktop.ui.OtoTypography
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.YouTubeCatalog
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.ui.menu.MenuController
import io.github.iaguito22.oto.ui.menu.Page
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import kotlin.io.path.createTempDirectory

/** «Seguir» en la página del artista y los seguidos en «Tu música», con un perfil temporal y sin red. */
@OptIn(ExperimentalComposeUiApi::class)
class FollowArtistUiTest {
    private val dir = createTempDirectory("oto-seguir").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val savedProxy = YouTube.proxy
    private var clock = 0L
    private val prefs: Prefs
    private val player: DesktopPlayerConnection
    private val downloads: DesktopDownloads
    private val palette = ArtworkPalette(primary = Color(0xFFA996DC))

    init {
        YouTube.proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1))
        OtoDirs.init(File(dir, "files"), File(dir, "cache"))
        fun store(n: String) = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$n.preferences_pb") })
        prefs = Prefs(store("a"), store("b"))
        downloads = DesktopDownloads(prefs, scope)
        player = DesktopPlayerConnection(prefs, Plays(File(dir, "plays")), YouTubeCatalog(File(dir, "dj")), LyricsStore(File(dir, "lyrics")), downloads, scope)
    }

    @After fun clean() { YouTube.proxy = savedProxy; scope.cancel(); dir.deleteRecursively() }

    private fun scene(w: Int, dock: Int = 0, content: @Composable () -> Unit) = ImageComposeScene(w, 700, Density(1f)) {
        MaterialTheme(darkColorScheme(), typography = OtoTypography) {
            CompositionLocalProvider(LocalContentColor provides Color.White, LocalFloatingDockInset provides dock.dp) {
                Box(Modifier.fillMaxSize().background(Color(0xFF1B1E1C))) { content() }
            }
        }
    }
    private fun ImageComposeScene.pass(ms: Long) = repeat((ms / 16).toInt()) { clock += 16_000_000L; render(clock); Thread.sleep(1) }
    private fun ImageComposeScene.waitFor(what: String, ready: () -> Boolean) {
        val until = System.nanoTime() + 15_000_000_000L
        while (!ready()) { check(System.nanoTime() < until) { "No llega: $what. Se ve ${texts()}" }; pass(50) }
        pass(300)
    }
    private fun ImageComposeScene.click(label: String) {
        val at = button(label).boundsInWindow.center
        for (t in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) { sendPointerEvent(t, at); pass(32) }
    }

    /** En «Una ventana» ([dock]) y en varias, también en un panel estrecho. */
    @Test fun elBotonSigueYDejaDeSeguir() {
        val item = ArtistItem(id = "UCpagina", title = "Artista de prueba", thumbnail = null, channelId = "UCcanal", shuffleEndpoint = null, radioEndpoint = null)
        val songs = listOf(SongItem(id = "s1", title = "Canción", artists = listOf(Artist("Artista de prueba", "UCpagina")), thumbnail = ""))
        for (dock in listOf(0, 90)) for (w in listOf(400, 900)) for (list in listOf(songs, emptyList())) {
            val s = scene(w, dock) { ArtistSpace(Page.Remote(item, list), null, player, prefs, palette, {}, {}, {}, {}) }
            try {
                s.waitFor("Seguir") { "Seguir" in s.texts() }
                assertTrue("cabe a $w", s.button("Seguir").boundsInWindow.right <= w)
                s.click("Seguir")
                s.waitFor("Siguiendo") { "Siguiendo" in s.texts() }
                assertTrue("cabe a $w", s.button("Siguiendo").boundsInWindow.right <= w)
                s.click("Siguiendo")
                s.waitFor("Seguir otra vez") { "Seguir" in s.texts() }
            } finally { s.close() }
        }
        val loading = scene(900) { ArtistSpace(Page.Remote(item), null, player, prefs, palette, {}, {}, {}, {}) }
        try { loading.pass(600); assertFalse("sin cargar no se sabe el canal", "Seguir" in loading.texts()) } finally { loading.close() }
    }

    @Test fun losSeguidosSalenEnTuMusicaYSeAbren() {
        val account = Account(prefs, scope)
        val menu = MenuController(scope)
        val importer = Importer(prefs, scope); val cloud = Cloud(prefs, account, scope); val login = BrowserLogin(account, scope)
        val s = scene(900) { LibrarySpace(player, prefs, menu, importer, account, cloud, login, downloads, palette, {}, {}, playerVisible = true, showVolume = false, embedded = true) }
        try {
            s.waitFor("la biblioteca vacía") { "Aún no tienes música guardada" in s.texts() }
            assertFalse("sin seguidos no hay sección", "Artistas" in s.texts())
            runBlocking { prefs.setFollowed(FollowedArtist("UC1", "Uno de prueba"), true) }
            s.waitFor("los artistas") { "Artistas" in s.texts() && "Uno de prueba" in s.texts() }
            s.waitFor("que se vaya la bienvenida") { "Aún no tienes música guardada" !in s.texts() }
            s.click("Uno de prueba")
            s.waitFor("su página") { (menu.state.value.pages.lastOrNull() as? Page.Remote)?.item?.id == "UC1" }
            // Sin red la página no carga, pero a quien ya sigues se le puede dejar de seguir.
            s.waitFor("Siguiendo") { "Siguiendo" in s.texts() }
            s.click("Siguiendo")
            s.waitFor("que deje de seguirse") { "Siguiendo" !in s.texts() }
            menu.closeDetail()
            s.waitFor("la biblioteca") { "Aún no tienes música guardada" in s.texts() }
            assertFalse("Artistas" in s.texts())
        } finally { s.close() }
    }
}
