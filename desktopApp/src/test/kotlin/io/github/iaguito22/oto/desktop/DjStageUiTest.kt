package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.sun.net.httpserver.HttpServer
import io.github.iaguito22.oto.desktop.ui.*
import io.github.iaguito22.oto.dj.DjGenre
import io.github.iaguito22.oto.dj.DjMode
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress

/** La pestaña del DJ fuera de pantalla, con ratón simulado. Capturas en build/dj-ui (OTO_SHOT_ART: carpeta de .jpg). */
@OptIn(ExperimentalComposeUiApi::class)
class DjStageUiTest {
    private val out = File("build/dj-ui").apply { mkdirs() }
    private val arts = System.getenv("OTO_SHOT_ART")?.let(::File)?.listFiles { f -> f.extension == "jpg" }?.sortedBy { it.name }.orEmpty()
    private var server: HttpServer? = null
    private var clock = 0L

    @Before fun serve() {
        if (arts.isEmpty()) return
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val bytes = arts[File(x.requestURI.path).nameWithoutExtension.toInt() % arts.size].readBytes()
                x.sendResponseHeaders(200, bytes.size.toLong()); x.responseBody.use { it.write(bytes) }; x.close()
            }
            start()
        }
    }
    @After fun stop() { server?.stop(0) }
    private fun art(i: Int) = server?.let { "http://127.0.0.1:${it.address.port}/$i.jpg" }

    private fun ImageComposeScene.pass(ms: Long) { var left = ms; while (left > 0) { clock += 16_000_000L; render(clock); left -= 16 } }
    private fun ImageComposeScene.shot(name: String) {
        if (arts.isNotEmpty()) { pass(200); Thread.sleep(700) }
        pass(1200)
        File(out, "$name.png").writeBytes(render(clock).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }
    private fun ImageComposeScene.click(x: Float, y: Float) {
        sendPointerEvent(PointerEventType.Move, Offset(x, y)); pass(32)
        sendPointerEvent(PointerEventType.Press, Offset(x, y), buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary); pass(32)
        sendPointerEvent(PointerEventType.Release, Offset(x, y), buttons = PointerButtons(), button = PointerButton.Primary); pass(64)
    }

    private val names = listOf("Pop", "Hip-Hop/Rap", "Rock", "Electrónica", "Latina", "Alternativa")
    private fun state(genres: Int = 6) = DjStageState(false, false, DjMode.Club, null, null, "I'm Only a Fool for You", "Dybbukk", art(0),
        names.take(genres).mapIndexed { i, n -> DjGenre(n, (0..i * 9 + 4).map { "$n$it" }.toSet(), emptySet(), 1.0) },
        names.withIndex().associate { it.value to art(it.index + 1) })

    private inner class Stage(first: DjStageState, w: Int, h: Int) {
        var state by mutableStateOf(first)
        val calls = mutableListOf<String>()
        val scene = ImageComposeScene(w, h, Density(1f)) {
            MaterialTheme(darkColorScheme(), typography = OtoTypography) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF141517)).padding(24.dp, 12.dp)) {
                        DjStage(state, Color(0xFF8FD3DB), { calls += "back" }, { calls += "play" }, { calls += "restart" }, { calls += "mood" },
                            { calls += "studio" }, { calls += "mode"; state = state.copy(mode = it) }, { calls += "genre"; state = state.copy(genre = it) })
                    }
                }
            }
        }
    }

    @Test fun laPestanaRespondeEnCadaEstado() {
        val s = Stage(state(), 498, 760)
        try {
            s.scene.shot("1-parado")
            s.scene.click(370f, 330f); assertEquals(DjMode.Adhd, s.state.mode)
            s.scene.click(100f, 330f); assertEquals(DjMode.Club, s.state.mode)
            s.scene.click(120f, 640f); assertEquals("Pop", s.state.genre)
            s.scene.shot("2-genero")
            s.scene.click(120f, 565f); assertNull(s.state.genre)
            s.scene.click(80f, 238f); assertEquals("play", s.calls.last())
            s.state = s.state.copy(active = true, playing = true, mood = "Pop")
            s.scene.shot("3-sonando")
            s.scene.click(210f, 238f); assertEquals("mood", s.calls.last())
            s.scene.click(41f, 29f); assertEquals("back", s.calls.last())
        } finally { s.scene.close() }
    }

    @Test fun cabeEnCualquierAncho() {
        for ((name, w, st) in listOf(Triple("4-estrecho", 360, state().copy(active = true, playing = false, mode = DjMode.Adhd)),
            Triple("5-ancho", 1000, state(5).copy(active = true, playing = true, genre = "Rock")), Triple("6-buscando", 498, state(0)))) {
            val s = Stage(st, w, 760)
            try { s.scene.shot(name) } finally { s.scene.close() }
        }
    }

    @Test fun laCaratulaEsDeUnaCancionDelGenero() {
        val covers = linkedMapOf("a" to "1", "b" to "2", "c" to "3")
        assertEquals("2", djGenreCover(DjGenre("Pop", setOf("c", "b"), emptySet(), 1.0), covers))
        assertNull(djGenreCover(DjGenre("Rock", setOf("z"), emptySet(), 1.0), covers))
    }
}
