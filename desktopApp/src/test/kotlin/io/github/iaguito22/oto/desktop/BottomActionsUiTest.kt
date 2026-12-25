package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.PlaylistItem
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.account.Account
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.account.CloudState
import io.github.iaguito22.oto.account.Session
import io.github.iaguito22.oto.desktop.ui.AccountPane
import io.github.iaguito22.oto.desktop.ui.ArtworkPalette
import io.github.iaguito22.oto.desktop.ui.ImportPane
import io.github.iaguito22.oto.desktop.ui.LocalFloatingDockInset
import io.github.iaguito22.oto.desktop.ui.OtoTypography
import io.github.iaguito22.oto.importer.ImportSource
import io.github.iaguito22.oto.importer.ImportState
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.importer.Missing
import io.github.iaguito22.oto.importer.SourceList
import io.github.iaguito22.oto.importer.SourceTrack
import io.github.iaguito22.oto.ui.ImportPicker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import kotlin.io.path.createTempDirectory

/**
 * Cuenta e Importar en «Una ventana» (con el dock encima) y en varias (sin él): los botones y el final de cada lista
 * quedan por encima del dock, y sin dock no sobra hueco. Datos simulados y sin red. Capturas en build/botones-ui.
 */
@OptIn(ExperimentalComposeUiApi::class)
class BottomActionsUiTest {
    private val out = File("build/botones-ui").apply { mkdirs() }
    private val dir = createTempDirectory("oto-botones").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val savedProxy = YouTube.proxy
    private val palette = ArtworkPalette(primary = Color(0xFFA996DC))
    private val prefs: Prefs
    private val account: Account
    private val importer: Importer
    private var clock = 0L
    private val problems = ArrayList<String>()

    init {
        YouTube.proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1))
        OtoDirs.init(File(dir, "files"), File(dir, "cache"))
        fun store(n: String) = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$n.preferences_pb") })
        prefs = Prefs(store("a"), store("b"))
        account = Account(prefs, scope)
        importer = Importer(prefs, scope)
        runBlocking { repeat(14) { prefs.createPlaylist("Lista de Oto $it") } }
    }

    @After fun clean() { YouTube.proxy = savedProxy; scope.cancel(); dir.deleteRecursively() }

    private data class Size(val name: String, val w: Int, val h: Int, val density: Float = 1f)
    // La baja es lo que queda del panel central con la ventana en su alto mínimo.
    private val sizes = listOf(Size("normal", 840, 890), Size("estrecha", 400, 700), Size("baja", 620, 350), Size("125", 620, 620, 1.25f))

    /** Pasa [ms] de reloj simulado a fotogramas de 48 ms: aquí solo se mira cómo queda todo ya quieto, y dibujar es casi todo el test. */
    private fun ImageComposeScene.pass(ms: Long) { var left = ms; while (left > 0) { val step = minOf(left, 48L); clock += step * 1_000_000L; render(clock).close(); left -= step; Thread.sleep(1) } }
    private fun ImageComposeScene.waitFor(label: String) {
        val until = System.nanoTime() + 15_000_000_000L
        while (texts().none { label in it }) { check(System.nanoTime() < until) { "No llega «$label». Se ve ${texts()}" }; pass(64); Thread.sleep(5) }
        pass(400)
    }

    /** Baja hasta que se ve [label]: en la ventana baja, las pestañas quedan por debajo de la tarjeta de la cuenta. */
    private fun ImageComposeScene.reveal(label: String, size: Size) {
        val wheel = Offset(size.w * size.density / 2, 125 * size.density)
        sendPointerEvent(PointerEventType.Move, wheel)
        repeat(20) { if (label !in texts()) { sendPointerEvent(PointerEventType.Scroll, wheel, scrollDelta = Offset(0f, 1f)); pass(300) } }
    }

    /** Ya leído antes de dibujar: aquí se lee en otro hilo, y en la app, en el de la pantalla. */
    private fun ImportPicker.settled() = apply {
        val until = System.nanoTime() + 15_000_000_000L
        while (reading) { check(System.nanoTime() < until) { "No acaba de leer" }; Thread.sleep(5) }
    }

    /** La página [content] como en la ventana: cabecera de 64 dp y el dock, si lo hay, sobre los últimos 100. */
    private fun page(name: String, ready: String, pinned: List<String>, last: String, sizes: List<Size> = this.sizes, before: ImageComposeScene.(Size) -> Unit = {}, content: @Composable () -> Unit) {
        for (size in sizes) for (dock in listOf(true, false)) {
            val at = "$name-${size.name}${if (dock) "" else "-sin-dock"}"
            val s = ImageComposeScene((size.w * size.density).toInt(), (size.h * size.density).toInt(), Density(size.density)) {
                MaterialTheme(darkColorScheme(primary = palette.primary), typography = OtoTypography) {
                    CompositionLocalProvider(LocalContentColor provides Color.White, LocalFloatingDockInset provides if (dock) FloatingScrollEnd else 0.dp) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF1B1E1C))) {
                            Box(Modifier.fillMaxSize().padding(start = 28.dp, end = 28.dp, top = 64.dp)) { content() }
                            if (dock) Box(Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth().height(DockHeight)
                                .background(Color(0xE0553344), RoundedCornerShape(24.dp)), Alignment.Center) { Text("dock (simulado)") }
                        }
                    }
                }
            }
            try {
                s.waitFor(ready)
                s.before(size)
                val limit = size.h - if (dock) FloatingScrollEnd.value else 0f
                fun bottom(label: String): Float? = s.nodes().filter { it.label.startsWith(label) }.maxOfOrNull { n ->
                    val press = generateSequence(n) { it.parent }.firstOrNull { it.config.contains(SemanticsActions.OnClick) } ?: n
                    (press.positionInWindow.y + press.size.height) / size.density
                }
                fun check(label: String, whenever: String) {
                    val b = bottom(label)
                    if (b == null || b > limit + 1) problems += "$at: «$label» acaba en $b y el límite es $limit ($whenever)"
                }
                fun shot(n: String) = File(out, "$n.png").writeBytes(s.render(clock).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                shot(at)
                pinned.forEach { check(it, "nada más abrir") }
                val wheel = Offset(size.w * size.density / 2, 125 * size.density)
                s.sendPointerEvent(PointerEventType.Move, wheel)
                repeat(40) { s.sendPointerEvent(PointerEventType.Scroll, wheel, scrollDelta = Offset(0f, 4f)); s.pass(48) }
                // La rueda avanza según el alto de la lista: en la ventana baja hacen falta más pasos.
                for (i in 1..160) { if ((bottom(last) ?: Float.MAX_VALUE) <= limit + 1) break; s.sendPointerEvent(PointerEventType.Scroll, wheel, scrollDelta = Offset(0f, 4f)); s.pass(48) }
                s.pass(700)
                shot("$at-final")
                check(last, "al final")
                pinned.forEach { check(it, "al final") }
                // Lo último de la página: el botón fijo o el final de la lista. Sin dock llega abajo del todo.
                if (!dock && pinned.isNotEmpty()) pinned.mapNotNull(::bottom).max().let { if (it < limit - 24) problems += "$at: sin dock sobra hueco, acaba en $it de $limit" }
            } finally { s.close() }
        }
    }
    private fun done() = assertTrue(problems.joinToString("\n"), problems.isEmpty())

    private val session = Session(cookie = "", visitorData = "", dataSyncId = "", authUser = "0", name = "Cuenta de prueba")
    private val catalog = (1..14).map { PlaylistItem(id = "PL$it", title = "Lista de YouTube $it", author = null, songCountText = "$it canciones", thumbnail = null, playEndpoint = null, shuffleEndpoint = null, radioEndpoint = null) }

    @Test fun accountButtonStaysAboveTheDock() {
        val cloud = Cloud(prefs, account, scope); val login = BrowserLogin(account, scope)
        val pane: @Composable (suspend () -> List<PlaylistItem>) -> Unit = { AccountPane(prefs, account, cloud, login, session, CloudState.Done(0), palette, available = it) }
        page("cuenta-importar", "Continuar sin", listOf("Continuar sin sincronizar"), "Los Me gusta de Oto y YouTube Music") { pane { catalog } }
        page("cuenta-exportar", "Continuar sin", listOf("Continuar sin sincronizar"), "Los Me gusta de Oto y YouTube Music",
            before = { reveal("Exportar · 0", it); button("Exportar · 0").config[SemanticsActions.OnClick].action!!(); pass(600) }) { pane { catalog } }
        page("cuenta-error", "Volver a cargar", listOf("Continuar sin sincronizar", "Volver a cargar"), "Los Me gusta de Oto y YouTube Music") { pane { throw java.io.IOException("sin red") } }
        page("cuenta-sin-sesion", "Entrar con tu navegador", emptyList(), "Usar navegador temporal") { AccountPane(prefs, account, cloud, login, null, CloudState.Off, palette) }
        done()
    }

    private val tracks = (1..12).map { SourceTrack("Canción perdida $it", listOf("Artista"), null) }
    private val export = """{"oto":1,"lists":[${(1..14).joinToString(",") { """{"id":"l$it","name":"Mi lista $it","tracks":[{"t":"Canción $it","a":["X"]}]}""" }}]}"""

    private fun importing(origin: String, youtube: Boolean, source: ImportSource) {
        fun picker() = ImportPicker(youtube, scope)
        val pane: @Composable (ImportPicker, ImportState) -> Unit = { p, st -> ImportPane(importer, prefs, palette, {}, youtube, p, st) }
        val lastOfSource = if (youtube) "Cargar enlace" else "Elegir archivo"
        picker().let { p -> page("$origin-1-origen", lastOfSource.take(6), emptyList(), lastOfSource) { pane(p, ImportState.Idle) } }
        picker().let { p ->
            p.fromLink("hola"); p.settled()
            page("$origin-1-error", "enlace de una lista", emptyList(), lastOfSource) { pane(p, ImportState.Idle) }
        }
        picker().let { p ->
            p.fromExport { export }; p.settled()
            page("$origin-2-elegir", "Importar (14)", listOf("Importar (14)", "Atrás"), "Mi lista 14") { pane(p, ImportState.Idle) }
        }
        val running = ImportState.Running("Mi lista 3", 2, 14, 40, 200, missing = 3, savedLists = 2, startedAtMs = System.currentTimeMillis() - 20_000, source = source, unreachable = 2)
        picker().let { p -> page("$origin-3-buscando", "Parar importación", emptyList(), "Parar importación") { pane(p, running) } }
        val missing = tracks.map { Missing("Mi lista 3", it) }
        val failed = listOf(SourceList("l4", "Mi lista 4", tracks))
        picker().let { p -> page("$origin-4-faltan", "Ir a tu música", emptyList(), "Canción perdida 12") { pane(p, ImportState.Done(13, 180, missing, source = source)) } }
        picker().let { p -> page("$origin-5-error", "Reintentar las fallidas", emptyList(), "Canción perdida 12") { pane(p, ImportState.Done(13, 180, missing, source = source, failed = failed, unreachable = 12)) } }
        picker().let { p -> page("$origin-6-final", "Ir a tu música", emptyList(), "Importar más") { pane(p, ImportState.Done(14, 200, emptyList(), source = source)) } }
        done()
    }

    @Test fun everySpotifyStepStaysAboveTheDock() = importing("spotify", false, ImportSource.Spotify)
    @Test fun everyYouTubeStepStaysAboveTheDock() = importing("youtube", true, ImportSource.YouTube)
}
