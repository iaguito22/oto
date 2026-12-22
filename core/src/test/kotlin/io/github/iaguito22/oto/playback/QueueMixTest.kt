package io.github.iaguito22.oto.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueMixTest {
    @Test
    fun withoutAChoiceItShowsWhatSettingsDo() {
        assertFalse(QueueMix.whole(null, settingsMix = true))
        assertTrue(QueueMix.whole(null, settingsMix = false))
        assertFalse(QueueMix.forcesMix(null, settingsMix = false))
    }

    @Test
    fun theChoiceWinsAndOnlyForcesAMixThatSettingsDoNotMake() {
        assertTrue(QueueMix.whole(true, settingsMix = true))
        assertFalse(QueueMix.whole(false, settingsMix = false))
        assertTrue(QueueMix.forcesMix(false, settingsMix = false))
        // Con fundido o mezcla inteligente en Ajustes, «Mezclas» es exactamente eso.
        assertFalse(QueueMix.forcesMix(false, settingsMix = true))
        assertFalse(QueueMix.forcesMix(true, settingsMix = false))
    }
}
