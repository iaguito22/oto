package io.github.iaguito22.oto.desktop.ui

import io.github.iaguito22.oto.desktop.capture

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
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LibraryCopy
import io.github.iaguito22.oto.LibraryVault
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsSource
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.lyrics.Word
import io.github.iaguito22.oto.playback.NowPlaying
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/** «Copias de tus listas» y «Esta letra no es» con clics de verdad. Deja capturas en build/mejoras-ui. */
class LibraryAndLyricsUiTest {
    private val out = File("build/mejoras-ui").apply { mkdirs() }
    private val dir = createTempDirectory("oto-mejoras").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val vault = LibraryVault(File(dir, "copias"))
    private val prefs = Prefs(
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "a.preferences_pb") }),
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "b.preferences_pb") }),
        vault = vault,
    )
    private var clock = 0L

    @After fun clean() { scope.cancel(); dir.deleteRecursively() }

    private fun ImageComposeScene.pass(ms: Long) { var left = ms; while (left > 0) { clock += 16_000_000L; render(clock); left -= 16; Thread.sleep(1) } }
    private fun ImageComposeScene.shot(name: String) { pass(600); render(clock).capture(File(out, "$name.png")) }
    private fun ImageComposeScene.click(x: Float, y: Float) {
        for (t in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) { sendPointerEvent(t, Offset(x, y)); pass(32) }
    }
    private fun ImageComposeScene.until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); pass(32) }
    }
    private fun scene(w: Int, h: Int, content: @Composable () -> Unit) = ImageComposeScene(w, h, Density(1f)) {
        MaterialTheme(darkColorScheme(), typography = OtoTypography) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                Box(Modifier.fillMaxSize().background(Color(0xFF121014)).padding(12.dp)) { content() }
            }
        }
    }

    @Test fun unaCopiaDevuelveLaListaBorrada() {
        val lost = LocalPlaylist("a", "Para el coche", listOf(Heard("s1", "Una", "Alguien", null), Heard("s2", "Otra", "Alguien", null)))
        vault.save(LibraryCopy(System.currentTimeMillis(), listOf(lost), emptyList()))
        val s = scene(620, 460) { LibraryCopiesSettings(prefs, Color(0xFFA996DC)) }
        try {
            s.shot("copias-1"); s.click(320f, Y_COPIES)
            s.shot("copias-2"); s.click(200f, Y_ENTRY)
            s.shot("copias-3"); s.click(95f, Y_RESTORE)
            s.until("la lista tenía que volver") { runBlocking { prefs.playlists.first() }.any { it.name == "Para el coche" && it.songs.size == 2 } }
            s.shot("copias-4")
        } finally { s.close() }
    }

    @Test fun estaLetraNoEsPasaALaSiguienteYSePuedeVolver() {
        fun synced(text: String, source: String) = Lyrics.Synced(listOf(Line(0, 3_000, listOf(Word(0, 3_000, text, space = false)))), source)
        val wrong = synced("Letra de otra canción", "LRCLIB")
        val right = synced("Letra buena", "NetEase")
        val store = LyricsStore(File(dir, "letras")) { _, skip -> LyricsSource.Fetched(if (LyricsSource.LRCLIB in skip) right else wrong, final = true) }
        var shown by mutableStateOf<Lyrics>(wrong)
        val now = NowPlaying("s1", "Una", "Alguien", durationMs = 180_000)
        val s = scene(420, 640) { MobileLyrics("s1", shown, false, false, { 1_000 }, {}, store, prefs, about = now) }
        try {
            s.shot("letra-1"); s.click(80f, Y_WRONG)
            s.until("la fuente mala tenía que quedar descartada") { store.choices.of("s1").skip == setOf(LyricsSource.LRCLIB) }
            var next: Lyrics? = null
            s.until("la letra buena tenía que llegar") { next = runBlocking { store.peek("s1") }; next != null }
            shown = next!!
            assertEquals(right, shown)
            s.shot("letra-2"); s.click(200f, Y_WRONG)
            s.until("«Volver a la primera» tenía que quitar el descarte") { store.choices.of("s1").skip.isEmpty() }
            s.shot("letra-3")
        } finally { s.close() }
    }

    private companion object { const val Y_COPIES = 107f; const val Y_ENTRY = 153f; const val Y_RESTORE = 284f; const val Y_WRONG = 311f }
}
