package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.SongItem
import com.sun.net.httpserver.HttpServer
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
import io.github.iaguito22.oto.ui.menu.Shelf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertEquals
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

    private fun scene(w: Int, dock: Int = 0, h: Int = 700, content: @Composable () -> Unit) = ImageComposeScene(w, h, Density(1f)) {
        MaterialTheme(darkColorScheme(), typography = OtoTypography) {
            CompositionLocalProvider(LocalContentColor provides Color.White, LocalFloatingDockInset provides dock.dp) {
                Box(Modifier.fillMaxSize().background(Color(0xFF1B1E1C))) { content() }
            }
        }
    }
    /** Pasa [ms] de reloj simulado a fotogramas de 32 ms: aquí solo se mira cómo queda todo ya quieto, y dibujar es casi todo el test. */
    private fun ImageComposeScene.pass(ms: Long) { var left = ms; while (left > 0) { val step = minOf(left, 32L); clock += step * 1_000_000L; render(clock).close(); left -= step; Thread.sleep(2) } }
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

    private val art = System.getenv("OTO_SHOT_ART")?.let(::File)?.takeIf { it.isDirectory }

    /** Al bajar en «Una ventana»: la lista se desvanece bajo los botones y no hay una franja ni un corte de otro color. */
    @Test fun laBarraDelArtistaSeFundeConElPanel() {
        val server = art?.let { d -> HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x -> val bytes = File(d, File(x.requestURI.path).name).readBytes(); x.sendResponseHeaders(200, bytes.size.toLong()); x.responseBody.use { it.write(bytes) } }
            start()
        } }
        fun url(i: Int) = server?.let { "http://127.0.0.1:${it.address.port}/$i.jpg" }
        val item = ArtistItem(id = "UCpagina", title = "Artista de prueba", thumbnail = url(0), channelId = "UCcanal", shuffleEndpoint = null, radioEndpoint = null)
        val songs = (1..5).map { SongItem(id = "s$it", title = "Tema $it", artists = listOf(Artist("Alguien", "UCpagina")), thumbnail = url(it).orEmpty()) }
        val shelves = listOf("Álbumes", "Singles y EPs", "En directo").map { name -> Shelf(name, (1..4).map { AlbumItem("MPRE$it", "OLAK$it", title = "$name $it", artists = null, thumbnail = url(it).orEmpty()) }) }
        val out = File("build/caratulas-ui").apply { mkdirs() }
        val wrong = ArrayList<String>()
        fun Int.far(o: Int) = listOf(16, 8, 0).maxOf { kotlin.math.abs((this shr it and 255) - (o shr it and 255)) }
        try {
            for ((name, tint) in listOf("rojizo" to Color(0xFF4A1F22), "verde" to Color(0xFF1D3B26), "oscuro" to Color(0xFF0E0E10))) {
                val s = scene(900, 90) { Box(Modifier.fillMaxSize().background(tint)) { ArtistSpace(Page.Remote(item, songs, shelves), null, player, prefs, palette, {}, {}, {}, {}) } }
                fun shot(step: String): Bitmap { val image = s.render(clock); File(out, "artista-$name-$step.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes); return Bitmap.makeFromImage(image) }
                fun top(label: String) = s.nodes().firstOrNull { it.label == label }?.boundsInWindow?.top
                try {
                    s.waitFor("las canciones") { "Tema 1" in s.texts() }
                    if (art != null) { Thread.sleep(700); s.pass(300) }
                    val rest = shot("arriba")
                    // El hueco a la derecha del texto: ahí solo está el fondo. La foto acaba en 360.
                    for (y in 354..366) if (rest.getColor(600, y).far(rest.getColor(600, y + 1)) > 6) wrong += "$name: corte bajo la foto en $y"
                    s.sendPointerEvent(PointerEventType.Move, Offset(450f, 400f))
                    var half: Bitmap? = null
                    for (i in 1..80) {
                        s.sendPointerEvent(PointerEventType.Scroll, Offset(450f, 400f), scrollDelta = Offset(0f, .5f)); s.pass(250)
                        if (half == null && (top("Populares") ?: 999f) < 250f) half = shot("a-medias")
                        if ((top("Tema 2") ?: 999f) < 48f) break
                    }
                    s.sendPointerEvent(PointerEventType.Move, Offset(2f, 690f)); s.pass(300)
                    val down = shot("abajo")
                    check((top("Tema 3") ?: 0f) in 40f..140f) { "no ha bajado lo justo: ${s.texts()}" }
                    val plain = down.getColor(600, 190)
                    for (y in 2..190) if (down.getColor(600, y).far(plain) > 2) { wrong += "$name: otro color en y=$y"; break }
                    if ((100..700).any { x -> (12..38).any { y -> down.getColor(x, y).far(plain) > 2 } }) wrong += "$name: la lista se ve entre los botones"
                    s.button("Volver"); s.button("Copiar enlace del artista")
                } finally { s.close() }
            }
            assertEquals(emptyList<String>(), wrong)
        } finally { server?.stop(0) }
    }

    /** El fondo de una carátula con el ratón encima: redondeado, por fuera de ella y sin cortarse en la primera de la fila. */
    @Test fun elHoverDeLasCaratulasEsRedondeado() {
        val server = art?.let { d -> HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x -> val bytes = File(d, File(x.requestURI.path).name).readBytes(); x.sendResponseHeaders(200, bytes.size.toLong()); x.responseBody.use { it.write(bytes) } }
            start()
        } }
        fun album(i: Int, title: String) = AlbumItem("MPRE$i", "OLAK$i", title = title, artists = null, thumbnail = server?.let { "http://127.0.0.1:${it.address.port}/$i.jpg" }.orEmpty())
        val item = ArtistItem(id = "UCpagina", title = "Artista de prueba", thumbnail = null, channelId = "UCcanal", shuffleEndpoint = null, radioEndpoint = null)
        val shelves = listOf(Shelf("Álbumes", listOf(album(0, "Un álbum con un título bastante largo que pasa a la segunda línea"), album(1, "Segundo"), album(2, "Tercero"), album(3, "Cuarto"))),
            Shelf("Singles y EPs", listOf(album(4, "Primer single"), album(5, "Segundo single"), album(6, "Tercer single"), album(7, "Cuarto single"))))
        val out = File("build/caratulas-ui").apply { mkdirs() }
        try {
            for (dock in listOf(0, 90)) {
                val s = scene(900, dock, 1100) { Box(Modifier.padding(horizontal = if (dock == 0) 28.dp else 0.dp)) { ArtistSpace(Page.Remote(item, emptyList(), shelves), null, player, prefs, palette, {}, {}, {}, {}) } }
                fun shot(name: String) = File(out, "$name-$dock.png").writeBytes(s.render(clock).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                try {
                    s.waitFor("los álbumes") { "Segundo" in s.texts() }
                    if (art != null) { Thread.sleep(700); s.pass(300) }
                    val wrong = ArrayList<String>()
                    for (title in listOf(shelves[0].items[0].title, "Segundo", "Primer single")) {
                        val box = s.button(title).boundsInWindow
                        s.sendPointerEvent(PointerEventType.Move, Offset(2f, 2f)); s.pass(400); shot("reposo"); val rest = Bitmap.makeFromImage(s.render(clock))
                        s.sendPointerEvent(PointerEventType.Move, box.center); s.pass(400); shot("hover-$title".take(14)); val hover = Bitmap.makeFromImage(s.render(clock))
                        assertEquals("no se mueve", box, s.button(title).boundsInWindow)
                        fun lit(x: Float, y: Float) = rest.getColor(x.toInt(), y.toInt()) != hover.getColor(x.toInt(), y.toInt())
                        val l = box.left; val t = box.top; val r = box.right - 1; val b = box.bottom - 1
                        if (!(lit(l - 5, t + 80) && lit(r + 5, t + 80) && lit(l + 80, t - 5) && lit(l + 80, b + 5))) wrong += "$title: no rodea la carátula y el título"
                        if (lit(l - 7, t - 7) || lit(r + 7, t - 7) || lit(l - 7, b + 7) || lit(r + 7, b + 7)) wrong += "$title: esquinas rectas"
                    }
                    assertEquals(emptyList<String>(), wrong)
                } finally { s.close() }
            }
        } finally { server?.stop(0) }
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
