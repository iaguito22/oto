package io.github.iaguito22.oto.playback

import androidx.media3.common.Player
import io.github.iaguito22.oto.LoopMode
import org.junit.Assert.assertEquals
import org.junit.Test

class LoopTest {
    @Test
    fun loopModeMapsToMedia3() {
        assertEquals(Player.REPEAT_MODE_OFF, LoopMode.Off.repeatMode)
        assertEquals(Player.REPEAT_MODE_ALL, LoopMode.All.repeatMode)
        assertEquals(Player.REPEAT_MODE_ONE, LoopMode.One.repeatMode)
    }
}
