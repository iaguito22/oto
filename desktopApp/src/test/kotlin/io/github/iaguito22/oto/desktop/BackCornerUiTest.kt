package io.github.iaguito22.oto.desktop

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
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.AlbumItem
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.account.Account
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.desktop.playback.DesktopDownloads
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.desktop.ui.ArtworkPalette
import io.github.iaguito22.oto.FOLDER_PREFIX
import io.github.iaguito22.oto.desktop.ui.EmbeddedBackOutset
import io.github.iaguito22.oto.desktop.ui.LibraryJump
import io.github.iaguito22.oto.desktop.ui.LibrarySpace
import io.github.iaguito22.oto.desktop.ui.LocalBackOutset
import io.github.iaguito22.oto.desktop.ui.LocalFloatingDockInset
import io.github.iaguito22.oto.desktop.ui.OtoTypography
import io.github.iaguito22.oto.dj.Play
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.YouTubeCatalog
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.ui.menu.MenuController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import kotlin.io.path.createTempDirectory
import kotlin.math.abs

/**
 * El botón de volver de «Una ventana», en la biblioteca de verdad con un perfil temporal y sin red: a 15 dp de arriba y
 * de la izquierda en todas las pantallas, y se puede pulsar. Deja capturas y medidas en build/volver-ui; con
 * OTO_VOLVER_MEDIR solo mide.
 */
@OptIn(ExperimentalComposeUiApi::class)
class BackCornerUiTest {
    private val out = File("build/volver-ui").apply { mkdirs() }
    private val dir = createTempDirectory("oto-volver").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val savedProxy = YouTube.proxy
    private var clock = 0L
    private var nav by mutableStateOf(0 to 0)
    private var jump by mutableStateOf(LibraryJump())

    @After fun clean() { YouTube.proxy = savedProxy; scope.cancel(); dir.deleteRecursively() }

    private fun ImageComposeScene.pass(ms: Long) { var left = ms; while (left > 0) { clock += 32_000_000L; render(clock); left -= 32; if (left % 128 < 32) Thread.sleep(1) } }
    private fun ImageComposeScene.move(x: Float, y: Float) { sendPointerEvent(PointerEventType.Move, Offset(x, y)); pass(400) }
    private fun ImageComposeScene.click(x: Float, y: Float) {
        for (t in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) { sendPointerEvent(t, Offset(x, y)); pass(32) }
        pass(900)
    }
    private fun ImageComposeScene.shot(name: String): Image {
        val image = render(clock)
        image.capture(File(out, "$name.png"))
        return image
    }

    /** En reposo solo se ve la flecha. Su centro queda a 17 dp de cada borde del botón. */
    private fun corner(image: Image, density: Float): Pair<Float, Float> {
        val b = Bitmap.makeFromImage(image)
        val area = (10 * density).toInt() until (53 * density).toInt()
        fun ink(x: Int, y: Int) = b.getColor(x, y).let { (it shr 16 and 255) + (it shr 8 and 255) + (it and 255) > 360 }
        fun edge(hasInk: (Int) -> Boolean): Float {
            val first = area.firstOrNull(hasInk) ?: return -1f
            val last = area.last(hasInk)
            return (first + last + 1) / (2 * density) - 17f
        }
        return edge { x -> area.any { y -> ink(x, y) } } to edge { y -> area.any { x -> ink(x, y) } }
    }

    /** Qué parte de la página cambia entre dos capturas (0..1), sin contar el botón. */
    private fun changed(a: Image, b: Image): Float {
        val x = Bitmap.makeFromImage(a); val y = Bitmap.makeFromImage(b)
        val points = (70 until a.width - 20 step 3).flatMap { px -> (8 until minOf(a.height, 500) step 3).map { px to it } }
        return points.count { (px, py) -> x.getColor(px, py) != y.getColor(px, py) } / points.size.toFloat()
    }

    @Test fun elBotonDeVolverQuedaEnLaEsquinaEnTodasLasPantallas() {
        YouTube.proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1))
        OtoDirs.init(File(dir, "files"), File(dir, "cache"))
        val prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "a.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "b.preferences_pb") }),
        )
        val songs = (1..8).map { Heard("s$it", "Canción $it", "Artista ${it % 3}", null) }
        val list = runBlocking {
            val id = prefs.createPlaylist("Para el coche", songs)
            val inside = prefs.createPlaylist("De viaje", songs.take(3))
            prefs.createFolder("Viajes"); prefs.moveToFolder(inside, "Viajes")
            songs.forEach { prefs.addHeard(it) }
            id
        }
        val plays = Plays(File(dir, "plays"))
        val now = System.currentTimeMillis()
        for (n in 0..2) songs.forEach { plays.add(Play(it.id, it.title, it.artist, null, now - 86_400_000L * (n + 1), 200_000, 210_000)) }
        val account = Account(prefs, scope)
        val downloads = DesktopDownloads(prefs, scope)
        val player = DesktopPlayerConnection(prefs, plays, YouTubeCatalog(File(dir, "dj")), LyricsStore(File(dir, "lyrics")), downloads, scope)
        val menu = MenuController(scope); val importer = Importer(prefs, scope); val cloud = Cloud(prefs, account, scope); val login = BrowserLogin(account, scope)
        val report = StringBuilder()
        val problems = ArrayList<String>()
        for ((name, w, h, density) in listOf(Size("normal", 900, 2200, 1f), Size("estrecho", 420, 760, 1f), Size("maximizada-125", 1750, 1100, 1.25f), Size("bajita", 700, 330, 1f))) {
            nav = 0 to 0; jump = LibraryJump(); menu.closeAll()
            val s = ImageComposeScene(w, h, Density(density)) {
                MaterialTheme(darkColorScheme(), typography = OtoTypography) {
                    CompositionLocalProvider(LocalContentColor provides Color.White, LocalFloatingDockInset provides FloatingScrollEnd,
                        LocalBackOutset provides EmbeddedBackOutset) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF241030))) { Box(Modifier.fillMaxSize().island()) {
                            LibrarySpace(player, prefs, menu, importer, account, cloud, login, downloads, ArtworkPalette(primary = Color(0xFFA996DC)), {}, {},
                                navigation = nav, jump = jump, playerVisible = true, showVolume = false, embedded = true, embeddedGridWidth = { (w / density).dp })
                        } }
                    }
                }
            }
            /** Mide el botón, lo captura con el ratón encima y lo pulsa por su borde izquierdo, fuera del margen de la página. */
            fun check(screen: String) {
                s.move(w / 2f, h - 4f)
                val before = s.shot("$name-$screen")
                val (left, top) = corner(before, density)
                if (CAPTURES) { s.move(32 * density, 32 * density); s.shot("$name-$screen-raton") }
                s.click(18 * density, 32 * density); s.move(w / 2f, h - 4f)
                val gone = changed(before, s.render(clock))
                report.appendLine("$name $screen: izquierda=$left arriba=$top vuelve=${gone > .01f}")
                if (abs(left - 15f) > 1f || abs(top - 15f) > 1f || gone <= .01f) problems += report.lines().last { it.isNotEmpty() }
            }
            fun go(section: Int) { nav = nav.first + 1 to section; s.pass(900) }
            fun open(j: LibraryJump) { jump = j.copy(version = jump.version + 1); s.pass(900) }
            /** Al bajar, el botón sigue en su sitio y se puede pulsar. */
            fun checkScrolled(screen: String) {
                val top = s.render(clock)
                repeat(6) { s.sendPointerEvent(PointerEventType.Scroll, Offset(w / 2f, h * .7f), scrollDelta = Offset(0f, 3f)); s.pass(64) }
                s.pass(600)
                if (changed(top, s.render(clock)) <= .01f) problems += "$name $screen: no se ha desplazado"
                check("$screen-bajando")
            }
            try {
                s.pass(1200)
                if (name == "bajita") {
                    open(LibraryJump(local = list)); checkScrolled("lista")
                    open(LibraryJump(item = AlbumItem(browseId = "MPRE1", playlistId = "OL1", title = "Un disco", artists = null, thumbnail = ""))); checkScrolled("album")
                    open(LibraryJump(artistId = "UC1", artistName = "Una artista")); checkScrolled("artista")
                    continue
                }
                go(4); check("ajustes")
                // Con otro ancho o escala bastan las tres composiciones distintas: página, colección y artista.
                if (name != "normal") {
                    open(LibraryJump(local = list)); check("lista")
                    open(LibraryJump(artistId = "UC1", artistName = "Una artista")); check("artista")
                    continue
                }
                go(5); check("cuenta")
                go(3); check("descargas")
                go(6); check("dj")
                open(LibraryJump(local = FOLDER_PREFIX + "Viajes")); check("carpeta")
                open(LibraryJump(local = list)); check("lista")
                open(LibraryJump(item = AlbumItem(browseId = "MPRE1", playlistId = "OL1", title = "Un disco", artists = null, thumbnail = ""))); check("album")
                open(LibraryJump(artistId = "UC1", artistName = "Una artista")); check("artista")
                // Las que solo se abren desde otra: aquí la ventana es tan alta que no hace falta desplazarse.
                go(4); s.click(300f, 363f); check("importar-spotify")
                go(4); s.click(300f, 418f); check("importar-youtube")
                go(4); s.click(300f, 1919f); check("extras")
                go(6); s.click(812f, 32f); check("estudio")
                go(1); s.click(130f, 264f); check("resumen")
                go(1); s.click(160f, 430f); check("hecho-con-lo-tuyo")
            } finally { s.close() }
        }
        File(out, "medidas.txt").writeText(report.toString())
        if (System.getenv("OTO_VOLVER_MEDIR") == null) assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private data class Size(val name: String, val w: Int, val h: Int, val density: Float)
}
