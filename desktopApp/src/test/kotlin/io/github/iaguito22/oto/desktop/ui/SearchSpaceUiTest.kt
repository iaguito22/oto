package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.YTItem
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.desktop.playback.DesktopDownloads
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.YouTubeCatalog
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.ui.menu.MenuController
import io.github.iaguito22.oto.ui.menu.MenuState
import io.github.iaguito22.oto.ui.menu.Recent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import kotlin.io.path.createTempDirectory

/** La búsqueda por tandas en la pantalla de verdad, con un perfil temporal y sin red. Deja capturas en build/search-ui. */
@OptIn(ExperimentalComposeUiApi::class)
class SearchSpaceUiTest {
    private val out = File("build/search-ui").apply { mkdirs() }
    private val dir = createTempDirectory("oto-search").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val savedProxy = YouTube.proxy
    private var clock = 0L
    private var state by mutableStateOf(MenuState())
    private val opened = mutableListOf<YTItem>()
    private lateinit var scene: ImageComposeScene

    private val lists = listOf(LocalPlaylist("l", "Rock para el coche", List(4_000) { Heard("m$it", "Tema $it", "Grupo ${it % 300}", null) } + Heard("rr", "Rosas", "La Oreja de Van Gogh", null)))
    private fun song(id: String) = SongItem(id = id, title = "Canción $id", artists = listOf(Artist("Alguien", null)), thumbnail = "")
    private fun album(id: String) = AlbumItem(browseId = id, playlistId = "P$id", title = "Disco $id", artists = null, thumbnail = "")
    private fun artist(name: String) = ArtistItem(id = "A$name", title = name, thumbnail = null, shuffleEndpoint = null, radioEndpoint = null)

    @Before fun open() {
        YouTube.proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1))
        OtoDirs.init(File(dir, "files"), File(dir, "cache"))
        fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") })
        val prefs = Prefs(store("a"), store("b"))
        val downloads = DesktopDownloads(prefs, scope)
        val player = DesktopPlayerConnection(prefs, Plays(File(dir, "plays")), YouTubeCatalog(File(dir, "dj")), LyricsStore(File(dir, "lyrics")), downloads, scope)
        val menu = MenuController(scope)
        val liked = LocalPlaylist(LIKED_ID, "Me gusta", emptyList())
        scene = ImageComposeScene(900, 900, Density(1f)) {
            MaterialTheme(darkColorScheme(), typography = OtoTypography) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF101312))) {
                        SearchSpace(state, lists, null, player, menu, prefs, ArtworkPalette(), {}, { opened += it }, {}, liked = liked, recents = listOf(Recent.query("rosalia motomami")))
                    }
                }
            }
        }
        frames(60)
    }

    @After fun close() { scene.close(); YouTube.proxy = savedProxy; scope.cancel(); dir.deleteRecursively() }

    private fun frames(n: Int): Image { var last: Image? = null; repeat(n) { clock += 16_000_000L; last = scene.render(clock); Thread.sleep(2) }; return last!! }
    private fun shot(name: String, n: Int = 40) = frames(n).also { File(out, "$name.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
    private fun same(a: Image, b: Image, height: Int): Boolean {
        val x = Bitmap.makeFromImage(a); val y = Bitmap.makeFromImage(b)
        return (60 until height step 2).all { py -> (0 until a.width step 3).all { px -> x.getColor(px, py) == y.getColor(px, py) } }
    }
    private fun pointer(type: PointerEventType, x: Float, y: Float) { scene.sendPointerEvent(type, Offset(x, y)); frames(2) }

    /** Lo que tarda en verse un cambio, y el cuadro más caro. */
    private fun settleMs(what: String, change: () -> Unit, seen: (Image) -> Boolean): Long {
        val start = System.nanoTime(); change(); var worst = 0L
        while (System.nanoTime() - start < 2_000_000_000L) {
            val t = System.nanoTime(); clock += 16_000_000L; val image = scene.render(clock); worst = maxOf(worst, System.nanoTime() - t)
            if (seen(image)) break
            Thread.sleep(1)
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        File(out, "tiempos.txt").appendText("$what: $ms ms, cuadro más caro ${worst / 100_000 / 10.0} ms\n")
        return ms
    }
    private fun lit(image: Image, y: IntRange): Boolean { val b = Bitmap.makeFromImage(image); return y.any { py -> (0 until 500 step 2).any { px -> (b.getColor(px, py) and 255) > 120 } } }

    @Test fun loTuyoSaleConLaPrimeraLetra() {
        state = MenuState(query = "r", searching = true)
        val ms = settleMs("primera letra, 4.001 canciones", {}, { lit(it, 60..180) })
        shot("1-primera-letra")
        assertTrue("$ms ms", ms < 1_000) // El listón (100 ms) se mide aparte: aquí la JVM está fría.
        for (q in listOf("ro", "ros", "rosa")) settleMs("«$q»", { state = state.copy(query = q) }, { true })
    }

    @Test fun laSegundaTandaNoMueveLoQueYaSeVe() {
        val first = listOf(artist("Rosalía"), song("1"), song("2"), song("3"))
        state = MenuState(query = "rosalia", searching = true, results = first, resultsFor = "rosalia")
        val before = shot("2-sugerencias")
        settleMs("segunda tanda", { state = state.copy(results = first + album("d") + List(20) { song("n$it") }, searching = false) }, { true })
        val after = shot("3-completa")
        // La tarjeta grande (188 dp) y las tres filas que ya estaban.
        assertTrue("se ha movido algo", same(before, after, 60 + 188 + 3 * 68))
        state = MenuState(query = "rosalia x", searching = true)
        shot("4-huecos")
    }

    @Test fun elClicAbreLoQueSePulsoAunqueLlegueOtraCosa() {
        state = MenuState(query = "zz", results = listOf(artist("Zz"), album("uno"), album("dos")), resultsFor = "zz")
        frames(30)
        // La segunda fila, debajo de los filtros y de la tarjeta grande.
        val y = 48f + 188f + 12f + 32f
        pointer(PointerEventType.Move, 300f, y); pointer(PointerEventType.Press, 300f, y)
        state = MenuState(query = "zzz", results = listOf(artist("Zzz"), album("otro"), album("más")), resultsFor = "zzz")
        frames(20)
        pointer(PointerEventType.Release, 300f, y); frames(20)
        assertEquals(listOf("uno"), opened.map { it.id })
        pointer(PointerEventType.Move, 301f, y); pointer(PointerEventType.Press, 301f, y); pointer(PointerEventType.Release, 301f, y); frames(10)
        assertEquals("y ya suelto, lo nuevo", listOf("uno", "otro"), opened.map { it.id })
    }
}
