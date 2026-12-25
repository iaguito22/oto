package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.LoopMode
import io.github.iaguito22.oto.PlaylistMode
import io.github.iaguito22.oto.withTestPrefs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PlaylistModesTest {
    @Test fun loopGoesOffListSong() {
        assertEquals(LoopMode.All, LoopMode.Off.next)
        assertEquals(LoopMode.One, LoopMode.All.next)
        assertEquals(LoopMode.Off, LoopMode.One.next)
    }

    @Test fun newListsTakeTheSettingsAndUsedOnesRememberTheirs() = runBlocking {
        withTestPrefs("oto-list-modes") {
            val prefs = prefs()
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
            withTimeout(5_000) { prefs.playlistModes.first { it["b"] == PlaylistMode(false, LoopMode.All) } }
            Unit
        }
    }

    @Test fun agesFollowTheOrderTheListIsShownIn() {
        assertEquals(listOf(0f, .5f, 1f), Shuffle.ages(3, newestFirst = true))
        assertEquals(listOf(1f, .5f, 0f), Shuffle.ages(3, newestFirst = false))
        assertEquals(listOf(0f), Shuffle.ages(1, newestFirst = false))
    }
}
