package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.LoopMode
import io.github.iaguito22.oto.desktop.ui.*
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsQuery
import io.github.iaguito22.oto.lyrics.LyricsSource
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.playback.CollectionPlayback
import io.github.iaguito22.oto.playback.NowPlaying
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Mejoras de «Una ventana» del 21/12, dibujadas fuera de pantalla con ratón simulado. Capturas en build/panel-ui. */
@OptIn(ExperimentalComposeUiApi::class)
class SingleIdeasUiTest {
    private val out = File("build/panel-ui").apply { mkdirs() }
    private val accent = Color(0xFFA996DC)
    private var clock = 0L

    private fun ImageComposeScene.pass(ms: Long) { var left = ms; while (left > 0) { clock += 16_000_000L; render(clock); left -= 16 } }
    /** Las esperas de las etiquetas usan tiempo real, no el de los fotogramas. */
    private fun ImageComposeScene.settle(ms: Long) { val end = System.nanoTime() + ms * 1_000_000; while (System.nanoTime() < end) { pass(16); Thread.sleep(8) } }
    private fun ImageComposeScene.shot(name: String) { pass(600); File(out, "$name.png").writeBytes(render(clock).encodeToData(EncodedImageFormat.PNG)!!.bytes) }
    private fun ImageComposeScene.move(x: Float, y: Float) { sendPointerEvent(PointerEventType.Move, Offset(x, y)); pass(32) }
    private fun ImageComposeScene.click(x: Float, y: Float, right: Boolean = false) {
        move(x, y)
        val button = if (right) PointerButton.Secondary else PointerButton.Primary
        sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = PointerButtons(isPrimaryPressed = !right, isSecondaryPressed = right), button = button); pass(32)
        sendPointerEvent(PointerEventType.Release, Offset(x, y), buttons = PointerButtons(), button = button); pass(64)
    }

    @Composable private fun Themed(content: @Composable BoxScope.() -> Unit) = MaterialTheme(darkColorScheme(), typography = OtoTypography) {
        CompositionLocalProvider(LocalContentColor provides Color.White, LocalButtonTips provides true) {
            Box(Modifier.fillMaxSize().background(Color(0xFF121014))) { content() }
        }
    }

    private val now = NowPlaying("now", "Una canción con un título bastante largo para el dock", "Grupo de prueba", playing = true, durationMs = 225_000)

    private class Player { var volume by mutableStateOf(.5f); var remaining by mutableStateOf(false); val position = MutableStateFlow(83_000L); var sought = -1L; var muted = 0 }

    private fun dock(p: Player, width: Int, percent: Boolean = false) = ImageComposeScene(width, 200, Density(1f)) {
        Themed {
            dockFor(p, Modifier.align(Alignment.BottomCenter).width(width.dp).height(76.dp), mini = false, percent)
        }
    }

    @Composable private fun dockFor(p: Player, modifier: Modifier, mini: Boolean, percent: Boolean = false) =
        Dock(modifier, mini, true, rememberGraphicsLayer(), null, 1f, now, p.position, true, accent, false,
            false, LoopMode.Off, { false }, null, {}, {}, {}, {}, { p.sought = it }, {}, {}, {}, {}, p.volume, { p.volume = it }, { p.muted++ }, {}, {}, {}, {}, null, { _, _ -> },
            false, {}, showRemaining = p.remaining, onRemaining = { p.remaining = !p.remaining }, volumePercent = percent)

    /** Con los dos paneles abiertos el dock mide 640 dp (630 en la ventana más estrecha): el ajuste encendido tiene que verse. */
    @Test fun elPorcentajeSeVeEnElDockConLosDosPanelesAbiertos() {
        for (width in listOf(630, 640, 700, 900)) {
            fun shotOf(percent: Boolean): org.jetbrains.skia.Bitmap {
                val s = dock(Player().apply { volume = 1f }, width, percent)
                try { s.shot("50-dock-$width-${if (percent) "con" else "sin"}")
                    return org.jetbrains.skia.Bitmap().apply { allocN32Pixels(width, 200) }.also { s.render(clock).readPixels(it, 0, 0) }
                } finally { s.close() }
            }
            val off = shotOf(false); val on = shotOf(true)
            // Franja de los botones, sin la barra de tiempo de abajo.
            fun column(b: org.jetbrains.skia.Bitmap, x: Int) = (140 until 180).map { b.getColor(x, it) }
            fun bright(x: Int) = column(on, x).any { (it shr 8 and 0xFF) > 110 }
            // A la derecha del todo va el botón del mini (36 dp y 8 de margen), que no se mueve ni queda tapado.
            assertTrue("a $width dp el botón del mini sigue en su sitio", (width - 44 until width).all { column(off, it) == column(on, it) })
            // El hueco del número (38 dp), justo antes: acaba en el «%» y no en la barra, que es de un solo color.
            val number = (width - 44 - 2 - 38 until width - 44 - 2)
            val gaps = number.count { !bright(it) }
            assertTrue("a $width dp se ve el número", number.count(::bright) >= 18 && gaps >= 4)
        }
    }

    @Test fun laRuedaCambiaElVolumenYElTiempoAlternaAlPulsarlo() {
        val p = Player(); val s = dock(p, 900)
        try {
            s.shot("20-dock")
            fun wheel(x: Float, y: Float, delta: Float) { s.sendPointerEvent(PointerEventType.Scroll, Offset(x, y), scrollDelta = Offset(0f, delta)); s.pass(32) }
            s.move(790f, 158f)
            // Una muesca llega repartida en pasos: suman lo mismo que de golpe.
            repeat(10) { wheel(790f, 158f, -.1f) }
            assertEquals("una muesca arriba, un 4 % más", .54f, p.volume, .002f)
            repeat(40) { wheel(790f, 158f, 1f) }; assertEquals("no baja de cero", 0f, p.volume, 0f)
            wheel(450f, 158f, -1f); assertEquals("fuera del volumen no hace nada", 0f, p.volume, 0f)
            s.click(806f, 190f); assertTrue("pulsar el tiempo lo cambia", p.remaining)
            s.shot("21-falta")
            s.click(806f, 190f); assertEquals(false, p.remaining)
        } finally { s.close() }
    }

    @Test fun elVolumenSuenaMientrasSeArrastraYElMinutoAlSoltar() {
        val p = Player(); val s = dock(p, 900)
        fun drag(from: Float, to: Float, y: Float, check: () -> Unit) {
            s.move(from, y); val held = PointerButtons(isPrimaryPressed = true)
            s.sendPointerEvent(PointerEventType.Press, Offset(from, y), buttons = held, button = PointerButton.Primary); s.pass(32)
            for (i in 1..10) { s.sendPointerEvent(PointerEventType.Move, Offset(from + (to - from) * i / 10, y), buttons = held); s.pass(16) }
            check()
            s.sendPointerEvent(PointerEventType.Release, Offset(to, y), buttons = PointerButtons(), button = PointerButton.Primary); s.pass(64)
        }
        try {
            drag(800f, 750f, 158f) { assertTrue("sin soltar ya ha bajado: ${p.volume}", p.volume < .25f) }
            drag(400f, 500f, 190f) { assertEquals("la canción no salta hasta soltar", -1L, p.sought) }
            assertTrue(p.sought > 0)
        } finally { s.close() }
    }

    /** Antes el altavoz saltaba 2 px al cruzar la mitad: con cualquier volumen, su dibujo es el mismo. */
    @Test fun elAltavozNoSeMueveAlCambiarElVolumen() {
        assertEquals(DockIcons.volumeLow, DockIcons.volume(.2f)); assertEquals(DockIcons.volumeHigh, DockIcons.volume(.47f))
        var level by mutableStateOf(.2f)
        val s = ImageComposeScene(240, 240, Density(10f)) { androidx.compose.material3.Icon(DockIcons.volume(level), null, Modifier.size(24.dp), tint = Color.White) }
        fun speaker(): List<Int> { s.pass(64); val b = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(240, 240) }; s.render(clock).readPixels(b, 0, 0)
            return (0..122 step 2).flatMap { x -> (0 until 240 step 2).map { y -> b.getColor(x, y) } } }
        try { val low = speaker(); level = .8f; assertEquals(low, speaker()) } finally { s.close() }
    }

    /** Antes la punta de la pista asomaba detrás del pomo y, al máximo, parecía que faltaba un trozo. */
    @Test fun conElRatonEncimaElPomoTapaLaPuntaDeLaBarra() {
        var level by mutableStateOf(1f)
        val s = ImageComposeScene(560, 120, Density(4f)) { Themed {
            io.github.iaguito22.oto.desktop.ui.FineSlider(level, {}, Modifier.align(Alignment.Center).width(100.dp), activeColor = accent)
        } }
        fun row(): List<Int> { val b = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(560, 120) }; s.render(clock).readPixels(b, 0, 0)
            return (0 until 560).map { b.getColor(it, 60) } }
        fun white(color: Int) = listOf(16, 8, 0).all { (color shr it and 0xFF) > 240 }
        try {
            s.move(280f, 60f); s.shot("22-volumen-maximo")
            val full = row(); val end = full.indexOfLast { it != full.last() }
            assertTrue("al máximo acaba en el pomo", (end - 12..end - 2).all { white(full[it]) })
            level = 0f; s.shot("23-volumen-cero")
            val empty = row(); val start = empty.indexOfFirst { it != empty.first() }
            assertTrue("a cero empieza en el pomo", (start + 2..start + 12).all { white(empty[it]) })
        } finally { s.close() }
    }

    @Test fun alEncogerElMiniLaBarraDeVolumenEsDeLoUltimoEnIrse() {
        for (percent in listOf(false, true)) for (w in 416..900) {
            val fit = miniVolumeFit(w.dp, percent)
            assertTrue("a $w dp hay barra", fit.slider >= if (fit.percent) 48.dp else 60.dp)
            assertEquals("a $w dp, porcentaje", percent && w >= 558, fit.percent)
            val used = 36.dp + fit.slider + (if (fit.save) 36.dp else 0.dp) + (if (fit.percent) 44.dp else 0.dp)
            assertTrue("a $w dp no pisa los botones", used <= w.dp / 2 - (if (w >= 510) 109.dp else 69.dp) - MiniStrip)
        }
        assertEquals(0.dp, miniVolumeFit(400.dp, false).slider)
        val p = Player()
        for (w in listOf(654, 600, 540, 460, 360, 290)) {
            val s = ImageComposeScene(w * 5 / 4, 105, Density(1.25f)) { Themed { Box(Modifier.fillMaxWidth().height(84.dp)) { dockFor(p, Modifier.fillMaxSize(), mini = true) } } }
            val number = ImageComposeScene(w * 5 / 4, 105, Density(1.25f)) { Themed { Box(Modifier.fillMaxWidth().height(84.dp)) { dockFor(p, Modifier.fillMaxSize(), mini = true, percent = true) } } }
            try { number.shot("44-mini-porcentaje-$w") } finally { number.close() }
            try { s.shot("40-mini-$w"); s.move(w * .6f, 8f); s.shot("41-mini-raton-$w") } finally { s.close() }
        }
        // Hasta el cuadrado: 84 px de ventana son 76 dp del dock.
        for (w in listOf(130, 100, 76)) {
            val s = ImageComposeScene(w * 5 / 4, 95, Density(1.25f)) { Themed { dockFor(p, Modifier.fillMaxSize(), mini = true) } }
            try { s.shot("42-mini-$w"); s.move(45f, 45f); s.shot("43-mini-raton-$w") } finally { s.close() }
        }
    }

    @Test fun laBarraDiceElMinutoYLosBotonesSuNombre() {
        val p = Player(); val s = dock(p, 900)
        try {
            s.move(600f, 194f); s.shot("22-minuto")
            s.click(450f, 194f); assertEquals("saltar sigue yendo donde se pulsa", 112_500f, p.sought.toFloat(), 2_000f)
            s.move(500f, 40f); s.move(548f, 158f); s.settle(750); s.shot("23-etiqueta")
        } finally { s.close() }
        for (w in listOf(640, 1200)) { val t = dock(Player(), w); try { t.shot("24-dock-$w") } finally { t.close() } }
    }

    @Test fun elDockRepartePrimeroElTituloSinTaparLosControles() {
        assertEquals("ventana mínima", 199.dp, dockSide(624.dp))
        assertTrue(dockSide(624.dp) * 2 + 210.dp <= 624.dp)
        assertEquals(329.dp, dockSide(884.dp))
        assertEquals("1:05", dockClock(65)); assertEquals("0:00", dockClock(-3))
    }

    @Test fun lasFijadasSalenArribaYConClicDerechoSeQuitan() {
        val lists = listOf("Coche", "Tranqui", "Fiesta", "Verano").map { LocalPlaylist(it, it, listOf(Heard(it, it, "a", null))) }
        var pinned by mutableStateOf(setOf("Fiesta")); var asked: String? = null
        fun rail(width: Int) = ImageComposeScene(maxOf(width, 420), 620, Density(1f)) {
            Themed {
                SingleLibraryRail({ width.dp }, width.dp, accent, 0, null, LocalPlaylist(LIKED_ID, "Me gusta", emptyList()), lists, emptySet(), listOf("Verano"), false,
                    {}, {}, {}, { _, _ -> }, { CollectionPlayback.Start }, {}, pinned = pinned,
                    menu = { e -> asked = e.key; listOf(ContextMenuItem("Quitar de arriba") { pinned = pinned - e.key }, ContextMenuItem("Eliminar lista…") {}) })
            }
        }
        val s = rail(280)
        try {
            s.settle(800); s.shot("25-fijadas")
            s.click(120f, FIRST_LIST, right = true); assertEquals("la primera es la fijada", "Fiesta", asked)
            s.shot("26-menu")
            s.click(160f, FIRST_LIST + 32f); assertEquals(emptySet<String>(), pinned)
            s.shot("27-sin-fijar")
            s.click(120f, FIRST_LIST, right = true); assertEquals("luego, por uso", "Verano", asked)
        } finally { s.close() }
        pinned = setOf("Fiesta")
        val t = rail(72)
        try { t.settle(800); t.move(36f, FIRST_LIST + 62f); t.settle(750); t.shot("28-plegado") } finally { t.close() }
    }

    @Test fun laLupaSeAbreYSeCierra() {
        var query by mutableStateOf<String?>(null)
        val s = ImageComposeScene(420, 120, Density(1f)) {
            Themed { Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.CenterEnd) { ListFinder(query, { query = it }, accent) {} } }
        }
        try {
            s.shot("29-lupa"); s.click(382f, 60f); assertEquals("", query)
            s.shot("30-lupa-abierta"); query = "aitana"; s.shot("31-lupa-escrita")
            s.click(198f, 60f); assertEquals("la misma lupa cierra", null, query); s.shot("32-lupa-cerrada")
        } finally { s.close() }
    }

    @Test fun laCuentaSinFotoEsLaInicial() {
        var clicks = 0
        val s = ImageComposeScene(160, 60, Density(2f)) {
            Themed { Row { AccountButton(true, "Iago", null, accent) { clicks++ }; AccountButton(false, "", null, accent) {} } }
        }
        try { s.shot("33-cuenta"); s.click(36f, 36f); assertEquals(1, clicks) } finally { s.close() }
    }

    @Test fun laCuentaConFotoLaEnsenaEnCirculo() {
        // Una foto roja servida en local: así se ve entera la cadena, del enlace al círculo.
        val red = org.jetbrains.skia.Surface.makeRasterN32Premul(96, 96).use { it.canvas.clear(0xFFE03020.toInt()); it.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes }
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { it.sendResponseHeaders(200, red.size.toLong()); it.responseBody.use { o -> o.write(red) } }
        server.start()
        val s = ImageComposeScene(80, 60, Density(2f)) { Themed { AccountButton(true, "Iago", "http://127.0.0.1:${server.address.port}/cara.png", accent) {} } }
        try {
            s.settle(1_200); s.shot("34-cuenta-foto")
            val pixels = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(80, 60) }.also { s.render(clock).readPixels(it, 0, 0) }
            assertEquals("la foto tapa la inicial", 0xFFE03020.toInt(), pixels.getColor(36, 36))
            assertEquals("fuera del círculo no hay foto", 0xFF121014.toInt(), pixels.getColor(12, 12))
        } finally { s.close(); server.stop(0) }
    }

    @Test fun elMinutoSeVeTambienEnElBordeDeAbajo() {
        val s = dock(Player(), 900)
        fun zone(): List<Int> { s.pass(400); val b = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(900, 200) }; s.render(clock).readPixels(b, 0, 0)
            return (580..620 step 2).flatMap { x -> (150..184 step 2).map { y -> b.getColor(x, y) } } }
        try {
            s.move(600f, 40f); val empty = zone()
            s.move(600f, 199f); val low = zone()
            s.move(600f, 194f); val middle = zone()
            assertTrue("en la barra sale el minuto", middle != empty)
            assertEquals("y un poco más abajo también", middle, low)
        } finally { s.close() }
    }

    @Test fun laLetraDelMovilSaleDeLaMismaCache() {
        val dir = Files.createTempDirectory("oto-letra").toFile()
        try {
            val other = Lyrics.Plain(listOf("Otra"), "LRCLIB")
            val store = LyricsStore(dir, fetch = { _, _ -> LyricsSource.Fetched(other, true) }); val lyrics = Lyrics.Plain(listOf("Hola", "Adiós"), "prueba")
            runBlocking { store.put("p1", lyrics) }
            var phone by mutableStateOf<NowPlaying?>(null); var got: RemoteLyrics? = null
            val s = ImageComposeScene(10, 10, Density(1f)) { got = rememberRemoteLyrics(store, phone, true) }
            try {
                s.pass(32); assertEquals("sin móvil no hay nada que buscar", RemoteLyrics(null, false), got)
                phone = NowPlaying("p1", "Hola", "Grupo", durationMs = 1000); s.settle(200)
                assertEquals(RemoteLyrics(lyrics, false), got)
                runBlocking { store.discard(LyricsQuery("p1", "Hola", "Grupo", null, 1000), lyrics) }; s.settle(200)
                assertEquals("al descartarla sale la otra", RemoteLyrics(other, false), got)
                phone = null; s.settle(100); assertEquals("la anterior no se queda puesta", RemoteLyrics(null, false), got)
            } finally { s.close() }
        } finally { dir.deleteRecursively() }
    }

    private companion object { const val FIRST_LIST = 64f + 62f * 2 + 30f }
}
