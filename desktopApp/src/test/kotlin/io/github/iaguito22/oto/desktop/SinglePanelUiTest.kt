package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.sun.net.httpserver.HttpServer
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection.NextMix
import io.github.iaguito22.oto.desktop.ui.*
import io.github.iaguito22.oto.dj.MixPrepProgress
import io.github.iaguito22.oto.dj.MixPrepStage
import io.github.iaguito22.oto.playback.CollectionPlayback
import io.github.iaguito22.oto.playback.NowPlaying
import io.github.iaguito22.oto.playback.QueueEntry
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress

/**
 * El panel «Ahora suena», los iconos de la biblioteca y los agarres de las esquinas, dibujados fuera de pantalla con
 * ratón simulado. Deja capturas en build/panel-ui; con OTO_SHOT_ART (una carpeta de .jpg), también con carátulas.
 */
@OptIn(ExperimentalComposeUiApi::class)
class SinglePanelUiTest {
    private val out = File("build/panel-ui").apply { mkdirs() }
    private val artDir = System.getenv("OTO_SHOT_ART")?.let(::File)?.takeIf { it.isDirectory }
    private var server: HttpServer? = null
    private var clock = 0L

    @Before fun serveArt() {
        val dir = artDir ?: return
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val file = File(dir, File(x.requestURI.path).name)
                val bytes = file.takeIf { it.isFile }?.readBytes()
                x.sendResponseHeaders(if (bytes != null) 200 else 404, bytes?.size?.toLong() ?: -1)
                bytes?.let { x.responseBody.use { o -> o.write(it) } }
                x.close()
            }
            start()
        }
    }
    @After fun stopArt() { server?.stop(0) }
    private fun art(name: String) = server?.let { "http://127.0.0.1:${it.address.port}/$name.jpg" }

    private fun ImageComposeScene.pass(ms: Long) { var left = ms; while (left > 0) { clock += 16_000_000L; render(clock); left -= 16 } }
    private fun ImageComposeScene.shot(name: String) {
        if (artDir != null) { pass(200); Thread.sleep(700) }
        pass(900)
        File(out, "$name.png").writeBytes(render(clock).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }
    private fun ImageComposeScene.move(x: Float, y: Float) { sendPointerEvent(PointerEventType.Move, Offset(x, y)); pass(32) }
    private fun ImageComposeScene.press(x: Float, y: Float) =
        sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
    private fun ImageComposeScene.release(x: Float, y: Float) =
        sendPointerEvent(PointerEventType.Release, Offset(x, y), buttons = PointerButtons(), button = PointerButton.Primary)
    private fun ImageComposeScene.click(x: Float, y: Float) { move(x, y); press(x, y); pass(32); release(x, y); pass(64) }

    private fun ImageComposeScene.rightClick(x: Float, y: Float) {
        move(x, y)
        sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = PointerButtons(isSecondaryPressed = true), button = PointerButton.Secondary); pass(32)
        sendPointerEvent(PointerEventType.Release, Offset(x, y), buttons = PointerButtons(), button = PointerButton.Secondary); pass(64)
    }

    private class Panel {
        var queue by mutableStateOf(listOf(
            QueueEntry(1, "q1", "LOVELY DRILL", "DRILL GATES", null), QueueEntry(2, "q2", "So Damn Dangerous", "Dea Matrona", null),
            QueueEntry(3, "q3", "Barely Breathing", "From Ashes to New", null), QueueEntry(4, "q4", "the holidays", "okaywill", null)))
        var mix by mutableStateOf<NextMix?>(NextMix("q1", 0, 0, "Bucle de salida", ready = true))
        var whole by mutableStateOf(false)
        var saved by mutableStateOf(true)
        var context by mutableStateOf<String?>("Todo")
        var remote by mutableStateOf<String?>(null)
        var played = -1; var saves = 0; var folds = 0; var sources = 0; var menus = 0
        fun move(from: Int, to: Int) {
            val list = queue.toMutableList()
            list.add(list.indexOfFirst { it.index == to }, list.removeAt(list.indexOfFirst { it.index == from }))
            queue = list.mapIndexed { i, e -> e.copy(index = i + 1) }
        }
    }

    private fun scene(p: Panel, width: Int, height: Int) = ImageComposeScene(width, height, Density(1f)) {
        val accent = Color(0xFFA996DC)
        Themed {
            val now = NowPlaying("now", "I'm Only a Fool for You", "Dybbukk", artwork = art("eye"), playing = true)
            NowPlayingPanel({ width.dp }, width.dp, accent, now, p.context, false, false, { 0f }, "OPUS · 131 kbps · 48 kHz",
                MixPrepStateMachine.resolve(p.mix), p.remote, onSource = { p.sources++ }, onTrack = {}, onArtist = { _, _ -> },
                onToggle = { p.folds++ }, saved = p.saved, onSave = { p.saves++ }, djQueue = false,
                coverMenu = { p.menus++; listOf(ContextMenuItem("Guardar en…") {}, ContextMenuItem("Copiar enlace") {}) }) { list, header ->
                QueuePane(p.queue.map { it.copy(artwork = art(it.id)) }, "now", false, false, ArtworkPalette(primary = accent), {}, {}, p::move,
                    { i -> p.queue = p.queue.filter { it.index != i } }, { p.queue = emptyList() }, { p.played = it },
                    currentIndex = 0, wholeTracks = p.whole, onWholeTracks = { p.whole = it }, nextMix = p.mix, refined = true,
                    bottomInset = 100.dp, listState = list, panelHeader = header)
            }
        }
    }

    @Composable private fun Themed(content: @Composable () -> Unit) = MaterialTheme(darkColorScheme(), typography = OtoTypography) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Box(Modifier.fillMaxSize().background(Color(0xFF121014))) { content() }
        }
    }

    @Test fun elPanelCabeYSusBotonesResponden() {
        val p = Panel()
        val s = scene(p, 370, 860)
        try {
            s.shot("1-panel")
            s.click(30f, 32f); assertEquals("plegar", 1, p.folds)
            s.click(337f, 430f); assertEquals("guardar", 1, p.saves)
            s.click(290f, 430f); assertEquals("sin botón de opciones", 0, p.menus)
            s.rightClick(185f, 200f); assertEquals("clic derecho en la carátula", 1, p.menus); s.click(20f, 700f)
            s.rightClick(100f, 430f); assertEquals("clic derecho en el título", 2, p.menus); s.shot("2-menu-cancion"); s.click(20f, 700f)
        } finally { s.close() }
        for ((w, h) in listOf(280 to 620, 480 to 900)) {
            val t = scene(Panel(), w, h)
            try { t.shot("3-panel-$w") } finally { t.close() }
        }
        val preparing = Panel().apply { mix = NextMix("q1", 0, 0, null, false, MixPrepProgress("q1", MixPrepStage.SeparatingStems, fraction = .42f)); saved = false; whole = false }
        val t = scene(preparing, 370, 860)
        try { t.shot("4-preparando"); preparing.mix = null; preparing.whole = true; preparing.remote = "Sonando en el móvil"; t.shot("5-enteras-movil"); preparing.queue = emptyList(); preparing.context = null; t.shot("6-vacia") } finally { t.close() }
    }

    @Test fun losIconosDeLaBibliotecaVanConLasListas() {
        val songs = listOf("l1", "l2", "l3", "l4").map { Heard(it, it, "a", art(it)) }
        val lists = listOf(LocalPlaylist("t", "Todo", listOf(Heard("x", "x", "a", art("todo")))))
        for ((width, liked) in listOf(240 to songs, 72 to songs, 241 to emptyList())) {
            val s = ImageComposeScene(width, 320, Density(1f)) {
                Themed {
                    SingleLibraryRail({ width.dp }, width.dp, Color(0xFFA996DC), 0, null, LocalPlaylist(LIKED_ID, "Me gusta", liked), lists, emptySet(), emptyList(), false,
                        {}, {}, {}, { _, _ -> }, { CollectionPlayback.Start }, {})
                }
            }
            try { s.shot("7-biblioteca-$width") } finally { s.close() }
        }
        val s = ImageComposeScene(320, 160, Density(1f)) {
            Row(Modifier.fillMaxSize().background(Color(0xFF121014)).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                DjCover(Color(0xFFA996DC), Modifier.size(140.dp)); LikedCover(LocalPlaylist(LIKED_ID, "Me gusta", songs), Color(0xFFA996DC), Modifier.size(140.dp))
            }
        }
        try { s.shot("8-tarjetas") } finally { s.close() }
    }

    @Test fun lasEsquinasSeAgarranPorTodaLaCurvaSinQuitarClicsAlContenido() {
        val w = 600; val h = 400
        var grabbed: Int? = null; var content = 0
        val s = ImageComposeScene(w, h, Density(1f)) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().clickable { content++ })
                SingleResizeEdges(false) { grabbed = it }
            }
        }
        fun at(x: Float, y: Float): Int? { grabbed = null; s.move(x, y); s.press(x, y); s.release(x, y); s.pass(32); return grabbed }
        try {
            s.pass(32)
            val r = 44f
            // Tres puntos de la curva, 3 px por dentro del borde visible de la ventana.
            for (degrees in listOf(10.0, 45.0, 80.0)) {
                val dx = r - (r - 3) * Math.cos(Math.toRadians(degrees)).toFloat()
                val dy = r - (r - 3) * Math.sin(Math.toRadians(degrees)).toFloat()
                assertEquals("arriba izquierda a $degrees°", 4, at(dx, dy))
                assertEquals("arriba derecha a $degrees°", 5, at(w - dx, dy))
                assertEquals("abajo izquierda a $degrees°", 7, at(dx, h - dy))
                assertEquals("abajo derecha a $degrees°", 8, at(w - dx, h - dy))
            }
            assertEquals("borde izquierdo", 1, at(2f, 200f)); assertEquals("borde derecho", 2, at(w - 2f, 200f))
            assertEquals("borde superior", 3, at(300f, 2f)); assertEquals("borde inferior", 6, at(300f, h - 2f))
            // Los paneles empiezan a 12 dp del borde: ahí el clic sigue siendo del contenido.
            val inside = r - (r - 12.5f) * Math.cos(Math.toRadians(45.0)).toFloat()
            content = 0
            assertEquals("dentro de la curva", null, at(inside, inside)); assertEquals(null, at(w - inside, h - inside))
            assertEquals("los clics llegan al contenido", 2, content)
        } finally { s.close() }
    }

    @Test fun reordenarHastaLaSiguienteNoOscilaYElAsaNoSalta() {
        val p = Panel()
        val s = scene(p, 370, 1100)
        try {
            s.shot("9-antes-de-mover")
            // Fila «Barely Breathing»: el asa sola no reproduce; arrastrándola hasta la tarjeta pasa a ser la siguiente.
            val y = rowY(p, s, "q3")
            s.move(150f, y); s.pass(300)
            s.click(306f, y); assertEquals("pulsar el asa no salta", -1, p.played)
            s.move(150f, y); s.shot("10-hover")
            var moves = 0; var last = p.queue
            s.press(150f, y); s.pass(32)
            var at = y
            while (at > NEXT_Y) { at -= 6f; s.sendPointerEvent(PointerEventType.Move, Offset(150f, at), buttons = PointerButtons(isPrimaryPressed = true)); s.pass(16); if (p.queue != last) { moves++; last = p.queue } }
            repeat(40) { s.pass(16); if (p.queue != last) { moves++; last = p.queue } }
            s.shot("11-arrastrando")
            s.release(150f, at); s.shot("12-soltada")
            assertEquals("q3", p.queue.first().id)
            assertTrue("se cruza una vez con cada fila, sin ir y volver: $moves", moves in 1..3)
            // Y al revés: la siguiente se arrastra varias filas abajo de una vez, sin que el gesto se corte.
            s.move(150f, NEXT_Y); s.pass(300); s.press(150f, NEXT_Y); s.pass(32)
            at = NEXT_Y
            while (at < 830f) { at += 6f; s.sendPointerEvent(PointerEventType.Move, Offset(150f, at), buttons = PointerButtons(isPrimaryPressed = true)); s.pass(16) }
            s.shot("13-bajando"); s.release(150f, at); s.pass(600)
            assertEquals("q3", p.queue.last().id); assertEquals("q1", p.queue.first().id)
        } finally { s.close() }
    }

    @Test fun laTarjetaSiguienteSeAclaraEnteraYConUnSoloMarco() {
        val p = Panel()
        val s = scene(p, 370, 860)
        // De la zona de «Siguiente» a dentro de la fila, en una columna sin texto: sin otro marco, todo el mismo color.
        fun column(): List<Int> { val b = Bitmap.makeFromImage(s.render(clock)); return (478..496).map { b.getColor(CLEAR_X, it) } }
        try {
            s.move(20f, 20f); s.shot("20-siguiente"); val rest = column()
            s.move(150f, NEXT_Y); s.shot("21-siguiente-hover"); val hover = column()
            s.move(150f, rowY(p, s, "q3")); s.shot("22-despues-hover")
            p.mix = NextMix("q1", 0, 0, null, false, MixPrepProgress("q1", MixPrepStage.SeparatingStems, fraction = .42f))
            s.move(150f, NEXT_Y); s.shot("23-tejiendo-hover"); val weaving = column()
            p.mix = null; s.shot("24-sin-mezcla-hover"); val plain = column()
            s.press(150f, NEXT_Y); s.pass(32)
            for (i in 1..4) { s.sendPointerEvent(PointerEventType.Move, Offset(150f, NEXT_Y + 5f * i), buttons = PointerButtons(isPrimaryPressed = true)); s.pass(16) }
            s.shot("25-siguiente-arrastrando"); s.release(150f, NEXT_Y + 20f); s.shot("26-siguiente-soltada")
            for ((name, c) in listOf("reposo" to rest, "hover" to hover, "tejiendo" to weaving, "sin mezcla" to plain))
                assertEquals("un solo marco: $name", 1, c.toSet().size)
            assertTrue("con el ratón se aclara", Color(hover[0]).luminance() > Color(rest[0]).luminance())
        } finally { s.close() }
    }

    private fun rowY(p: Panel, s: ImageComposeScene, id: String) = ROWS_Y + 60f * (p.queue.indexOfFirst { it.id == id } - 1)

    private companion object { const val NEXT_Y = 520f; const val ROWS_Y = 680f; const val CLEAR_X = 270 }
}
