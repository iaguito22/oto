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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.metrolist.innertube.YouTube
import io.github.iaguito22.oto.FOLDER_PREFIX
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.account.Account
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.desktop.playback.DesktopDownloads
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.desktop.ui.ArtworkPalette
import io.github.iaguito22.oto.desktop.ui.CustomMixStudio
import io.github.iaguito22.oto.desktop.ui.EmbeddedBackOutset
import io.github.iaguito22.oto.desktop.ui.LibraryJump
import io.github.iaguito22.oto.desktop.ui.LibrarySpace
import io.github.iaguito22.oto.desktop.ui.LocalBackOutset
import io.github.iaguito22.oto.desktop.ui.LocalFloatingDockInset
import io.github.iaguito22.oto.desktop.ui.OtoTypography
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.YouTubeCatalog
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.ui.menu.MenuController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import kotlin.io.path.createTempDirectory

/**
 * La biblioteca de verdad con un perfil temporal y sin red: por dónde empezar cuando está vacía, y que lo recién creado
 * se abre. De paso, el estudio de mezclas, que necesita el mismo reproductor. Capturas en build/biblioteca-ui.
 */
@OptIn(ExperimentalComposeUiApi::class)
class LibraryStartUiTest {
    private val out = File("build/biblioteca-ui").apply { mkdirs() }
    private val dir = createTempDirectory("oto-biblioteca").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val savedProxy = YouTube.proxy
    private var clock = 0L
    /** Mientras no se abre, el perfil aún se está leyendo. */
    private val loaded = CompletableDeferred<Unit>()

    @After fun clean() { YouTube.proxy = savedProxy; scope.cancel(); dir.deleteRecursively() }

    private inner class SlowStore(private val real: DataStore<Preferences>) : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow { loaded.await(); emitAll(real.data) }
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = real.updateData(transform)
    }

    private val direct by lazy {
        YouTube.proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1))
        OtoDirs.init(File(dir, "files"), File(dir, "cache"))
        listOf("a", "b").map { n -> PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$n.preferences_pb") }) }
    }
    /** Para preparar el perfil sin esperar a [loaded]. */
    private val setup by lazy { Prefs(direct[0], direct[1]) }
    private val prefs by lazy { Prefs(SlowStore(direct[0]), SlowStore(direct[1])) }
    private val account by lazy { Account(prefs, scope) }
    private val downloads by lazy { DesktopDownloads(prefs, scope) }
    private val player by lazy { DesktopPlayerConnection(prefs, Plays(File(dir, "plays")), YouTubeCatalog(File(dir, "dj")), LyricsStore(File(dir, "lyrics")), downloads, scope) }

    /** Pasa [ms] de reloj simulado a fotogramas de 32 ms: aquí solo se mira cómo queda todo ya quieto, y dibujar es casi todo el test. */
    private fun ImageComposeScene.pass(ms: Long) { var left = ms; while (left > 0) { val step = minOf(left, 32L); clock += step * 1_000_000L; render(clock).close(); left -= step; Thread.sleep(2) } }
    private fun ImageComposeScene.shot(name: String) = File(out, "$name.png").writeBytes(render(clock).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    private fun ImageComposeScene.click(label: String) {
        val at = button(label).boundsInWindow.center
        for (t in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) { sendPointerEvent(t, at); pass(32) }
        pass(700)
    }
    private fun ImageComposeScene.waitFor(what: String, ready: () -> Boolean) {
        val until = System.nanoTime() + 15_000_000_000L
        while (!ready()) { check(System.nanoTime() < until) { "No llega: $what. Se ve ${texts()}" }; pass(50) }
        pass(400)
    }
    private fun ImageComposeScene.type(text: String) {
        nodes().last { it.config.contains(SemanticsActions.SetText) }.config[SemanticsActions.SetText].action!!(AnnotatedString(text)); pass(100)
    }

    private fun scene(w: Int, h: Int, density: Float, content: @Composable () -> Unit) = ImageComposeScene((w * density).toInt(), (h * density).toInt(), Density(density)) {
        MaterialTheme(darkColorScheme(primary = Accent), typography = OtoTypography) {
            CompositionLocalProvider(LocalContentColor provides Color.White, LocalFloatingDockInset provides FloatingScrollEnd, LocalBackOutset provides EmbeddedBackOutset) {
                Box(Modifier.fillMaxSize().background(Color(0xFF1B1E1C))) { content() }
            }
        }
    }

    private inner class Library(w: Int = 900, h: Int = 700, density: Float = 1f) {
        var location by mutableStateOf<Pair<Int, String?>>(-9 to null)
        var searches = 0
        var back by mutableStateOf(0)
        var jump by mutableStateOf(LibraryJump())
        private val menu = MenuController(scope)
        private val importer = Importer(prefs, scope)
        private val cloud = Cloud(prefs, account, scope)
        private val login = BrowserLogin(account, scope)
        val scene = scene(w, h, density) {
            Box(Modifier.fillMaxSize().island()) {
                LibrarySpace(player, prefs, menu, importer, account, cloud, login, downloads, ArtworkPalette(primary = Accent), {}, {},
                    jump = jump, playerVisible = true, showVolume = false, embedded = true, embeddedGridWidth = { w.dp }, embeddedBack = back,
                    onEmbeddedSearch = { searches++ }, onEmbeddedLocation = { i, l -> location = i to l })
            }
        }
    }

    @Test fun unaBibliotecaVaciaDicePorDondeEmpezar() {
        val l = Library()
        try {
            l.scene.pass(2_500)
            assertFalse("mientras carga no se sabe si está vacía", l.scene.texts().any { "Aún no tienes" in it })
            loaded.complete(Unit)
            l.scene.waitFor("la bienvenida") { "Aún no tienes música guardada" in l.scene.texts() }
            l.scene.click("Buscar música"); assertEquals(1, l.searches)
            l.scene.click("Entrar con tu cuenta"); assertEquals(5, l.location.first)
            l.back++; l.scene.pass(700)
            l.scene.click("Importar listas"); assertTrue("${l.scene.texts()}", l.scene.texts().any { "Spotify" in it }); assertEquals(-1, l.location.first)
            l.back++; l.scene.pass(700)
            runBlocking { setup.createPlaylist("La primera") }
            l.scene.waitFor("la lista nueva") { "La primera" in l.scene.texts() }
            assertFalse(l.scene.texts().any { "Aún no tienes" in it })
        } finally { l.scene.close() }
    }

    @Test fun laBienvenidaCabeEnCualquierAncho() {
        loaded.complete(Unit)
        for ((w, d) in listOf(400 to 1f, 498 to 1f, 900 to 1f, 498 to 1.25f, 900 to 1.25f)) {
            val l = Library(w, 700, d)
            try {
                l.scene.waitFor("la bienvenida") { "Aún no tienes música guardada" in l.scene.texts() }
                l.scene.shot("vacia-$w-${(d * 100).toInt()}")
                for (b in listOf("Buscar música", "Importar listas", "Entrar con tu cuenta")) assertTrue("$b a $w", l.scene.button(b).boundsInWindow.right <= (w - 20) * d)
            } finally { l.scene.close() }
        }
    }

    @Test fun conAlgoGuardadoNoSaleMientrasCarga() {
        runBlocking { setup.addHeard(Heard("s1", "Canción", "Artista", null)) }
        val l = Library()
        try {
            repeat(20) { l.scene.pass(100); assertFalse(l.scene.texts().any { "Aún no tienes" in it }) }
            loaded.complete(Unit)
            l.scene.waitFor("lo oído") { "Oído hace poco" in l.scene.texts() }
            assertFalse(l.scene.texts().any { "Aún no tienes" in it })
        } finally { l.scene.close() }
    }

    @Test fun loCreadoSeAbre() {
        loaded.complete(Unit)
        runBlocking { setup.createPlaylist("De antes", listOf(Heard("s1", "Canción", "Artista", null))) }
        val l = Library()
        fun create(kind: String, name: String, action: String) { l.scene.click("Nueva"); l.scene.click(kind); l.scene.type(name); l.scene.click(action) }
        fun listId(name: String) = runBlocking { prefs.playlists.first().first { it.name == name }.id }
        try {
            l.scene.waitFor("la biblioteca") { "De antes" in l.scene.texts() }
            create("Carpeta", "  Viajes ", "Crear carpeta")
            l.scene.waitFor("la carpeta") { l.location.second == FOLDER_PREFIX + "Viajes" }
            // Una lista creada con la carpeta abierta: se abre, y al volver sigue la carpeta.
            create("Lista", "Para el coche", "Crear lista")
            l.scene.waitFor("la lista") { l.location.second?.startsWith(FOLDER_PREFIX) == false }
            assertEquals(listId("Para el coche"), l.location.second)
            l.back++; l.scene.pass(700); assertEquals(FOLDER_PREFIX + "Viajes", l.location.second)
            l.back++; l.scene.pass(700); assertNull(l.location.second)
            create("Lista", "Otra", "Crear lista")
            l.scene.waitFor("la otra lista") { l.location.second != null }
            assertEquals(listId("Otra"), l.location.second)
            l.back++; l.scene.pass(700)
            // Cancelar no lleva a ningún sitio.
            l.scene.click("Nueva"); l.scene.click("Lista"); l.scene.type("No"); l.scene.click("Cancelar")
            assertNull(l.location.second)
        } finally { l.scene.close() }
    }

    @Test fun elEstudioDeMezclasSeEntiendeYCabe() {
        loaded.complete(Unit)
        val tabs = listOf("Modo y tiempo", "Tempo", "Voces y niveles", "Graves, medios y agudos", "Filtros y efectos", "Notas y guardar")
        for ((w, d) in listOf(330 to 1f, 498 to 1f, 900 to 1f, 498 to 1.25f, 900 to 1.25f)) {
            val s = scene(w, 1400, d) { Box(Modifier.fillMaxSize().padding(28.dp, 14.dp)) { CustomMixStudio(player, ArtworkPalette(primary = Accent), {}, {}) } }
            try {
                s.pass(900)
                val size = "$w-${(d * 100).toInt()}"
                val title = s.nodes().first { it.label == "Estudio de mezclas custom" }
                val layout = ArrayList<TextLayoutResult>().also { title.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()
                assertFalse("título cortado a $w", layout.hasVisualOverflow)
                val back = s.button("Volver al DJ").boundsInWindow
                assertEquals("volver no se mueve", 15f, back.top / d, 1.1f)
                for ((i, tab) in tabs.withIndex()) {
                    s.click(tab); s.shot("estudio-$size-${i + 1}")
                    val jargon = s.texts().filter { Regex("""\b(ON|OFF|IA|HPF|LPF|MDX|JSON)\b|(?i:stem|re-render|blend|swap|feedback|reverb\b)""").containsMatchIn(it) }
                    assertTrue("$tab: $jargon", jargon.isEmpty())
                }
                fun on(label: String) = s.button(label).config.getOrNull(SemanticsProperties.ToggleableState)
                for (label in listOf("Repetir en bucle", "Oír los cambios al momento")) {
                    val was = on(label); assertTrue(label, was != null)
                    s.click(label); assertEquals(label, if (was == ToggleableState.On) ToggleableState.Off else ToggleableState.On, on(label))
                    s.click(label); assertEquals(label, was, on(label))
                }
                // El deslizador cambia el mismo valor que antes: a la derecha del todo, el máximo.
                s.click("Modo y tiempo")
                val slider = s.nodes().last { it.label == "Duración del cruce" && it.config.contains(SemanticsProperties.ProgressBarRangeInfo) }.boundsInWindow
                for (t in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) { s.sendPointerEvent(t, Offset(slider.right - 1f, slider.center.y)); s.pass(32) }
                s.pass(400)
                assertTrue("${s.texts()}", s.texts().any { it.replace(',', '.') in listOf("24.0 s", "23.9 s") })
            } finally { s.close() }
        }
    }

    private companion object { val Accent = Color(0xFFA996DC) }
}
