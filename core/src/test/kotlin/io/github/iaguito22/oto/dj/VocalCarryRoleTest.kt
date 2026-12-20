package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Ronda app 5 (17/12): «Voz sobre beat» con las dos cantando retiraba la voz de A al empezar el cruce (Chicago → happier,
 * a los 0,55 s: «no pegan las dos partes, corta el verso de A»; Touch → BABY I'M BACK, a los 0,13 s).
 */
class VocalCarryRoleTest {
    @Test fun aMidLineKeepsItsVoiceOverTheBeatOfB() {
        val role = DjBridgePlanner.carryRole(outVoc = 0.7, inVoc = 0.5, midVocalOut = true, midVocalIn = false, aSingsAtStart = true)
        assertEquals(StemTransitionRole.CarryVocalsAOverB, role)
    }

    @Test fun aQuietAtTheStartLetsBSingOverTheBeatOfA() {
        val role = DjBridgePlanner.carryRole(outVoc = 0.4, inVoc = 0.5, midVocalOut = false, midVocalIn = false, aSingsAtStart = false)
        assertEquals(StemTransitionRole.EntryVocalsBOverA, role)
    }

    @Test fun aSingingAloneKeepsItsVoice() {
        val role = DjBridgePlanner.carryRole(outVoc = 0.6, inVoc = 0.1, midVocalOut = false, midVocalIn = false, aSingsAtStart = true)
        assertEquals(StemTransitionRole.CarryVocalsAOverB, role)
    }

    /** Touch → BABY I'M BACK y MORE → Baby (ronda app 5): A en pleno estribillo y la voz pasaba a B a los 0,1–2 s. */
    @Test fun aMashupKeepsTheVoiceOfASingingAtTheStart() {
        val role = DjBridgePlanner.mashRole(outVoc = 0.8, inVoc = 0.9, club = true, aSingsAtStart = true)
        assertEquals(StemTransitionRole.MashupVocalsAOnB, role)
    }

    @Test fun aMashupGivesTheVoiceToBWhenAIsQuietAtTheStart() {
        val role = DjBridgePlanner.mashRole(outVoc = 0.5, inVoc = 0.9, club = true, aSingsAtStart = false)
        assertEquals(StemTransitionRole.MashupVocalsBOnA, role)
    }

    private fun voice(vararg spans: LongRange) =
        DjBridgePlanner.Voice.of(null, spans.map { SongSection(it.first, it.last, 0.0) })

    /** Chicago: el último estribillo de A sigue sin pausa: dársela a B la corta. */
    @Test fun aSingingWithoutAPauseKeepsTheVoice() {
        assertEquals(true, DjBridgePlanner.singsThroughHandoff(voice(90_000L..130_000L), 100_000L, 2_000L))
    }

    /** A canta al empezar pero hace una pausa antes del relevo: B puede tomar la voz en ella. */
    @Test fun aPauseBeforeTheHandoffLetsBTakeTheVoice() {
        assertEquals(false, DjBridgePlanner.singsThroughHandoff(voice(90_000L..101_200L, 102_400L..120_000L), 100_000L, 4_800L))
    }

    /** La Favorita: A empieza a cantar 1,4 s después. */
    @Test fun aQuietAtTheStartDoesNotCount() {
        assertEquals(false, DjBridgePlanner.singsThroughHandoff(voice(101_400L..120_000L), 100_000L, 3_600L))
    }
}
