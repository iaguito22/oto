package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.metrolist.innertube.YouTube
import com.sun.net.httpserver.HttpServer
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.account.Account
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.desktop.playback.DesktopDownloads
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.desktop.ui.ArtworkPalette
import io.github.iaguito22.oto.desktop.ui.EmbeddedBackOutset
import io.github.iaguito22.oto.desktop.ui.LibrarySpace
import io.github.iaguito22.oto.desktop.ui.LocalBackOutset
import io.github.iaguito22.oto.desktop.ui.LocalFloatingDockInset
import io.github.iaguito22.oto.desktop.ui.MixPrepStateMachine
import io.github.iaguito22.oto.desktop.ui.OtoTypography
import io.github.iaguito22.oto.desktop.ui.QueuePane
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.YouTubeCatalog
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.playback.CollectionPlayback
import io.github.iaguito22.oto.playback.NowPlaying
import io.github.iaguito22.oto.playback.QueueEntry
import io.github.iaguito22.oto.ui.menu.MenuController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import kotlin.io.path.createTempDirectory
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Los márgenes de «Una ventana», medidos en píxeles con la escala de la app (1,1) al 100 % y al 125 %, con 1 px de
 * tolerancia: la columna del panel derecho (carátula, «Siguiente» y cola), la biblioteca plegada y desplegada, la
 * pastilla del buscador y las tarjetas de «Tu música». Las carátulas son magenta liso para encontrar su caja.
 * Deja capturas en build/margenes-ui.
 */
@OptIn(ExperimentalComposeUiApi::class)
class PanelAlignmentUiTest {
    private val out = File("build/margenes-ui").apply { mkdirs() }
    private val dir = createTempDirectory("oto-margenes").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val savedProxy = YouTube.proxy
    private val accent = Color(0xFF96BFD1)
    private val densities = listOf(1.1f, 1.375f)
    private var clock = 0L
    private lateinit var server: HttpServer
    private lateinit var prefs: Prefs

    @Before fun prepare() {
        YouTube.proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1))
        OtoDirs.init(File(dir, "files"), File(dir, "cache"))
        prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "a.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "b.preferences_pb") }),
        )
        val surface = Surface.makeRasterN32Premul(128, 128)
        surface.canvas.drawPaint(Paint().apply { color = 0xFFFF00FF.toInt() })
        val art = surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x -> x.sendResponseHeaders(200, art.size.toLong()); x.responseBody.use { it.write(art) } }
            start()
        }
    }

    @After fun clean() { server.stop(0); YouTube.proxy = savedProxy; scope.cancel(); dir.deleteRecursively() }

    private fun art(i: Int) = "http://127.0.0.1:${server.address.port}/$i.png"
    private fun songs(n: Int) = (1..n).map { Heard("s$it", "Canción $it", "Artista $it", art(it)) }

    private fun ImageComposeScene.pass(ms: Long) { var left = ms; while (left > 0) { clock += 16_000_000L; render(clock); left -= 16; Thread.sleep(1) } }

    /** Dibuja [content] en una caja de [w] × [h] dp y devuelve sus píxeles cuando las carátulas ya han entrado. */
    private fun draw(name: String, w: Int, h: Int, density: Float, covers: Int = 0, content: @Composable () -> Unit): Bitmap {
        val scene = ImageComposeScene((w * density).roundToInt(), (h * density).roundToInt(), Density(density)) {
            MaterialTheme(darkColorScheme(primary = accent), typography = OtoTypography) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) { content() }
                }
            }
        }
        try {
            scene.pass(1500); Thread.sleep(300); scene.pass(900)
            // Llegan por HTTP: con la máquina cargada tardan más.
            var tries = 0
            while (Bitmap.makeFromImage(scene.render(clock)).blobs().size < covers && tries++ < 20) { Thread.sleep(100); scene.pass(300) }
            val image = scene.render(clock)
            image.capture(File(out, "$name@${(density * 1000).roundToInt()}.png"))
            return Bitmap.makeFromImage(image)
        } finally { scene.close() }
    }

    private data class Blob(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** La caja de cada mancha magenta, separándolas donde hay una fila sin magenta. [right] y [bottom] son exclusivos. */
    private fun Bitmap.blobs(): List<Blob> {
        val found = ArrayList<Blob>()
        var current: Blob? = null
        for (y in 0 until height) {
            var left = -1; var right = -1
            for (x in 0 until width) {
                val c = getColor(x, y)
                if ((c shr 16 and 255) > 190 && (c shr 8 and 255) < 80 && (c and 255) > 190) { if (left < 0) left = x; right = x + 1 }
            }
            current = when {
                left < 0 -> { current?.let(found::add); null }
                current == null -> Blob(left, y, right, y + 1)
                else -> Blob(minOf(current.left, left), current.top, maxOf(current.right, right), y + 1)
            }
        }
        current?.let(found::add)
        return found
    }

    /** [dp] tal como lo redondea la maquetación, con 1 px de margen por el suavizado del borde. */
    private fun near(px: Int, dp: Float, density: Float) = abs(px - (dp * density).roundToInt()) <= 1

    @Test fun elPanelDerechoTieneUnSoloMargen() {
        val queue = songs(8).mapIndexed { i, h -> QueueEntry(i, h.id, h.title, h.artist, h.artwork) }
        for (d in densities) {
            val bitmap = draw("panel", 340, 900, d) {
                NowPlayingPanel({ 340.dp }, 340.dp, accent,
                    NowPlaying("s1", "Canción 1", "Artista 1", artwork = art(1), playing = true, durationMs = 180_000),
                    "Para el coche", false, false, { 0f }, null, MixPrepStateMachine.resolve(null), null,
                    onSource = {}, onTrack = {}, onArtist = { _, _ -> }, onToggle = {}, saved = true, onSave = {}, djQueue = false) { list, header ->
                    QueuePane(queue, "s1", false, false, ArtworkPalette(primary = accent), {}, {}, { _, _ -> }, {}, {}, {},
                        currentIndex = 0, wholeTracks = false, onWholeTracks = {},
                        nextMix = DesktopPlayerConnection.NextMix("s2", 0, 0, "Bucle de salida", ready = true),
                        refined = true, listState = list, panelHeader = header)
                }
            }
            val blobs = bitmap.blobs()
            assertTrue("faltan carátulas: $blobs", blobs.size >= 4)
            val wrong = blobs.filterNot { near(it.left, 18f, d) }
            assertTrue("a $d, carátulas fuera de la columna de 18 dp: $wrong", wrong.isEmpty())
            val cover = blobs.first()
            assertTrue("a $d, carátula grande: ${cover.left} a la izquierda y ${bitmap.width - cover.right} a la derecha",
                abs(cover.left - (bitmap.width - cover.right)) <= 1)
        }
    }

    @Test fun laBibliotecaPlegadaCentraLasCaratulas() {
        val lists = (1..3).map { LocalPlaylist("l$it", "Lista $it", songs(1)) }
        for (d in densities) for (width in listOf(72, 300)) {
            val bitmap = draw("riel-$width", width, 620, d, covers = 3) {
                SingleLibraryRail({ width.dp }, width.dp, accent, 0, null, LocalPlaylist(LIKED_ID, "Me gusta", songs(1)), lists, emptySet(), emptyList(),
                    false, {}, {}, {}, { _, _ -> }, { CollectionPlayback.Start }, {})
            }
            val blobs = bitmap.blobs()
            assertTrue("faltan carátulas: $blobs", blobs.size >= 3)
            for (b in blobs) {
                assertTrue("a $d y $width dp, la carátula no es cuadrada: $b", abs((b.right - b.left) - (b.bottom - b.top)) <= 1)
                if (width == 72) assertTrue("a $d, plegada: ${b.left} a la izquierda y ${bitmap.width - b.right} a la derecha",
                    abs(b.left - (bitmap.width - b.right)) <= 1)
                else assertTrue("a $d, desplegada: la carátula empieza en ${b.left} px y no a 20 dp", near(b.left, 20f, d))
            }
        }
    }

    @Test fun laPastillaDelBuscadorEsConcentrica() {
        for (d in densities) {
            val b = draw("pastilla", 300, 44, d) {
                Pill(Modifier.width(300.dp)) {
                    Box(Modifier.size(36.dp).background(Color.Magenta, CircleShape))
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(36.dp).background(Color.Magenta, CircleShape))
                }
            }
            val circles = b.blobs().single()
            val margins = listOf(circles.left, circles.top, b.width - circles.right, b.height - circles.bottom)
            assertTrue("a $d, márgenes de los botones (izq, arriba, der, abajo): $margins", margins.max() - margins.min() <= 1)
        }
    }

    @Test fun lasTarjetasEmpiezanEnElMargenDeLaPagina() {
        runBlocking {
            repeat(5) { prefs.createPlaylist("Lista $it", songs(1)) }
        }
        val account = Account(prefs, scope)
        val downloads = DesktopDownloads(prefs, scope)
        val player = DesktopPlayerConnection(prefs, Plays(File(dir, "plays")), YouTubeCatalog(File(dir, "dj")), LyricsStore(File(dir, "lyrics")), downloads, scope)
        val menu = MenuController(scope); val importer = Importer(prefs, scope); val cloud = Cloud(prefs, account, scope); val login = BrowserLogin(account, scope)
        for (d in densities) {
            val bitmap = draw("tarjetas", 600, 900, d) {
                CompositionLocalProvider(LocalFloatingDockInset provides FloatingScrollEnd, LocalBackOutset provides EmbeddedBackOutset) {
                    LibrarySpace(player, prefs, menu, importer, account, cloud, login, downloads, ArtworkPalette(primary = accent), {}, {},
                        playerVisible = true, showVolume = false, embedded = true, embeddedGridWidth = { 600.dp })
                }
            }
            val blobs = bitmap.blobs()
            assertTrue("no hay carátulas", blobs.isNotEmpty())
            val left = blobs.minOf { it.left }
            val right = bitmap.width - blobs.maxOf { it.right }
            assertTrue("a $d, las tarjetas empiezan a $left px y no a 28 dp", near(left, 28f, d))
            assertTrue("a $d, las tarjetas acaban a $right px del borde y no a 28 dp", near(right, 28f, d))
        }
    }
}
