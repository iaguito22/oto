package io.github.iaguito22.oto.playback

import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import io.github.iaguito22.oto.QualityMode
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.dj.DjMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarSessionControlsTest {

    @Test
    fun noButtonsWhenNothingPlaying() {
        val buttons = CarSessionControls.describe(
            CarControlsState(
                hasTrack = false,
                liked = false,
                inDj = false,
                djMode = DjMode.Club,
                djFullOnce = false,
                shuffleEnabled = false,
                repeatMode = Player.REPEAT_MODE_OFF,
                inCar = true,
            ),
        )
        assertTrue(buttons.isEmpty())
    }

    @Test
    fun normalPlaybackShowsLikeShuffleRepeatAndStartDjWithoutQueueClutter() {
        val buttons = CarSessionControls.describe(
            CarControlsState(
                hasTrack = true,
                liked = false,
                inDj = false,
                djMode = DjMode.Club,
                djFullOnce = false,
                shuffleEnabled = true,
                repeatMode = Player.REPEAT_MODE_ALL,
                inCar = true,
            ),
        )
        assertEquals(
            listOf(
                CAR_LIKE_ACTION,
                CAR_SHUFFLE_ACTION,
                CAR_REPEAT_ACTION,
                CAR_DJ_FROM_CURRENT_ACTION,
            ),
            buttons.map { it.action },
        )
        assertEquals(CommandButton.ICON_HEART_UNFILLED, buttons[0].standardIcon)
        assertEquals(CommandButton.ICON_SHUFFLE_ON, buttons[1].standardIcon)
        assertEquals(CommandButton.ICON_REPEAT_ALL, buttons[2].standardIcon)
        // Activados: con punto.
        assertEquals(R.drawable.ic_car_shuffle_on, buttons[1].customIconResId)
        assertEquals(R.drawable.ic_car_repeat_all, buttons[2].customIconResId)
        assertFalse(buttons.any { it.action.contains("MANUAL_QUEUE") })
    }

    @Test
    fun djModeReplacesShuffleAndRepeatWithFastForwardOtroAmbienteAndFullOnceInAdhd() {
        val buttons = CarSessionControls.describe(
            CarControlsState(
                hasTrack = true,
                liked = true,
                inDj = true,
                djMode = DjMode.Adhd,
                djFullOnce = false,
                shuffleEnabled = false,
                repeatMode = Player.REPEAT_MODE_OFF,
                inCar = true,
            ),
        )
        assertEquals(
            listOf(
                CAR_LIKE_ACTION,
                DJ_SKIP_COMMAND,
                DJ_FULL_ONCE_COMMAND,
            ),
            buttons.map { it.action },
        )
        assertEquals(CommandButton.ICON_HEART_FILLED, buttons[0].standardIcon)
        // Otro ambiente usa avance doble (ic_fast_forward), nunca ic_skip_next (duplicado de Siguiente).
        assertEquals(R.drawable.ic_fast_forward, buttons[1].customIconResId)
        assertEquals("Oír esta entera", buttons[2].label)
    }

    /** El reproductor multimedia de Android enseña los primeros botones: sin coche, ni aleatorio ni lo que iba detrás. */
    @Test
    fun androidMediaPlayerShowsNoShuffleOutsideTheCar() {
        for (shuffle in listOf(false, true)) {
            val buttons = CarSessionControls.describe(
                CarControlsState(
                    hasTrack = true, liked = false, inDj = false, djMode = DjMode.Club, djFullOnce = false,
                    shuffleEnabled = shuffle, repeatMode = Player.REPEAT_MODE_OFF, inCar = false,
                ),
            )
            assertEquals(listOf(CAR_LIKE_ACTION), buttons.map { it.action })
        }
    }

    @Test
    fun djClubShowsOnlyLikeAndOtroAmbiente() {
        val buttons = CarSessionControls.describe(
            CarControlsState(
                hasTrack = true,
                liked = false,
                inDj = true,
                djMode = DjMode.Club,
                djFullOnce = false,
                shuffleEnabled = false,
                repeatMode = Player.REPEAT_MODE_OFF,
                inCar = true,
            ),
        )
        assertEquals(
            listOf(
                CAR_LIKE_ACTION,
                DJ_SKIP_COMMAND,
            ),
            buttons.map { it.action },
        )
        assertEquals(R.drawable.ic_fast_forward, buttons[1].customIconResId)
    }

    @Test
    fun repeatCyclesCleanlyAndQueueTitleReflectsMode() {
        assertEquals(Player.REPEAT_MODE_ALL, CarSessionControls.nextRepeatMode(Player.REPEAT_MODE_OFF))
        assertEquals(Player.REPEAT_MODE_ONE, CarSessionControls.nextRepeatMode(Player.REPEAT_MODE_ALL))
        assertEquals(Player.REPEAT_MODE_OFF, CarSessionControls.nextRepeatMode(Player.REPEAT_MODE_ONE))

        assertEquals("DJ · Rock", CarSessionControls.queueTitle(true, DjMode.Club, "Rock", false))
        assertEquals("DJ rápido", CarSessionControls.queueTitle(true, DjMode.Adhd, null, false))
        assertEquals("Radio", CarSessionControls.queueTitle(false, DjMode.Club, null, true))
        assertEquals("A continuación", CarSessionControls.queueTitle(false, DjMode.Club, null, false))
    }

    @Test
    fun carQualityOnlyAppliesWithAndroidAutoAndAChoice() {
        // Máxima en el móvil, Auto en el coche.
        assertEquals(QualityMode.Auto, CarSessionControls.effectiveQuality(QualityMode.Max, QualityMode.Auto, inCar = true))
        assertEquals(QualityMode.Max, CarSessionControls.effectiveQuality(QualityMode.Max, QualityMode.Auto, inCar = false))
        // «Igual»: la del móvil también en el coche.
        assertEquals(QualityMode.Max, CarSessionControls.effectiveQuality(QualityMode.Max, null, inCar = true))
        assertTrue(CarSessionControls.isAndroidAuto("com.google.android.projection.gearhead"))
        assertFalse(CarSessionControls.isAndroidAuto("com.android.systemui"))
    }

    @Test
    fun shuffleAndRepeatOffUseFullWhiteIconsNotMedia3Dimmed() {
        val buttons = CarSessionControls.describe(
            CarControlsState(
                hasTrack = true,
                liked = false,
                inDj = false,
                djMode = DjMode.Club,
                djFullOnce = false,
                shuffleEnabled = false,
                repeatMode = Player.REPEAT_MODE_OFF,
                inCar = true,
            ),
        )
        assertEquals(R.drawable.ic_car_shuffle_off, buttons.first { it.action == CAR_SHUFFLE_ACTION }.customIconResId)
        assertEquals(R.drawable.ic_car_repeat_off, buttons.first { it.action == CAR_REPEAT_ACTION }.customIconResId)
    }
}
