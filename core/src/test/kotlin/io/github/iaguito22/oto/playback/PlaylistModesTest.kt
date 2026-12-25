package io.github.iaguito22.oto.playback

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.eventually
import io.github.iaguito22.oto.LoopMode
import io.github.iaguito22.oto.PlaylistMode
import io.github.iaguito22.oto.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PlaylistModesTest {
    @Test fun loopGoesOffListSong() {
        assertEquals(LoopMode.All, LoopMode.Off.next)
        assertEquals(LoopMode.One, LoopMode.All.next)
        assertEquals(LoopMode.Off, LoopMode.One.next)
    }

    @Test fun newListsTakeTheSettingsAndUsedOnesRememberTheirs() = runBlocking {
        val dir = Files.createTempDirectory("oto-list-modes").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val prefs = Prefs(
                PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "main.preferences_pb") }),
                PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "lists.preferences_pb") }),
            )
            // Abrir el flujo compartido antes de escribir: si se abre a mitad, se queda con el valor viejo (ver eventually).
            withTimeout(10_000) { prefs.playlistModes.first() }
            val modes = PlaylistModes(prefs, scope, shuffle = true)
            assertEquals(PlaylistMode(true, LoopMode.Off), modes.start("a"))
            modes.save("a", modes.of("a").copy(shuffle = false, loop = LoopMode.One))

            modes.setDefaultShuffle(false)
            modes.setDefaultLoop(true)
            assertEquals(PlaylistMode(false, LoopMode.All), modes.of("b"))
            assertFalse("mirarla no la guarda", "b" in modes.saved.value)
            assertEquals(PlaylistMode(false, LoopMode.All), modes.start("b"))
            assertEquals(PlaylistMode(false, LoopMode.One), modes.start("a"))
            assertEquals(PlaylistMode(false, LoopMode.All), modes.start(null))
            prefs.playlistModes.eventually("el modo no se guardó") { it["b"] == PlaylistMode(false, LoopMode.All) }
            Unit
        } finally { scope.cancel() }
    }

    @Test fun agesFollowTheOrderTheListIsShownIn() {
        assertEquals(listOf(0f, .5f, 1f), Shuffle.ages(3, newestFirst = true))
        assertEquals(listOf(1f, .5f, 0f), Shuffle.ages(3, newestFirst = false))
        assertEquals(listOf(0f), Shuffle.ages(1, newestFirst = false))
    }
}
