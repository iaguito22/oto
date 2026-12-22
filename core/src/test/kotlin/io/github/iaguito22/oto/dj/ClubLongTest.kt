package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.StemTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DJ Club largo. Iago, 12/12: «el DJ Club me lo imagino con transiciones aún más largas, de más de 1 min»; oído el
 * prototipo (Clavaito → SUPERESTRELLA, 58 s): «se hace larga pero para DJ Club es lo que busco» (5). Solo el PC lo pide
 * (`longClubFromMs`, según lo que tarden sus stems); sin pedirlo, todo sale como antes.
 */
class ClubLongTest {
    private fun bars(durMs: Long, bpm: Double, vocal: Double): List<BarFeature> {
        val out = ArrayList<BarFeature>()
        var t = 0L
        while (t < durMs) {
            out += BarFeature(
                startMs = t, endMs = (t + 2_000L).coerceAtMost(durMs), localBpm = bpm, lufs = -10.5,
                lowRms = 0.45, midRms = 0.28, highRms = 0.18, kickSteady = 0.85, drumEnergy = 0.82, harshness = 0.14,
                vocalRatio = vocal, vocalPresence = vocal, kickOnBeat = 0.85, chroma = List(12) { 1f / 12f },
            )
            t += 2_000L
        }
        return out
    }

    private fun metrics(id: String, bpm: Double, durMs: Long, vocal: Double) = AudioMetrics(
        trackId = id, bpm = bpm, bpmConfidence = 0.90, beatPhaseMs = 0L, downbeatPhaseMs = 0L, rmsDb = -10.5,
        integratedLufs = -10.5, keyName = "8A", camelot = "8A", keyConfidence = 0.80, beatStrength = 0.78,
        firstSoundMs = 100L, lastSoundMs = durMs - 400L, outroStartMs = durMs - 24_000L, durationMs = durMs,
        beatGrid = listOf(0L, 40_000L, 80_000L, 120_000L, 160_000L), analyzedMs = durMs, bars = bars(durMs, bpm, vocal),
        analysisVersion = AudioMetrics.VERSION,
    )

    private val a = metrics("club-a", 124.0, 200_000L, 0.55)
    private val b = metrics("club-b", 126.0, 200_000L, 0.45)

    private fun plan(mode: DjMode = DjMode.Club, longFrom: Long = Long.MAX_VALUE) = DjBridgePlanner.plan(
        outgoingDurationMs = 200_000L, incomingDurationMs = 200_000L, configuredFadeMs = 14_000L,
        outgoingAudio = a, incomingAudio = b, djMode = mode, isDjSession = true, stemsAvailable = true,
        longClubFromMs = longFrom,
    )

    @Test
    fun clubGoesOnForAboutAMinuteWhenThePcAsksForIt() {
        val short = plan()
        assertEquals("sin pedirlo: ${short.reason}", DjBridgeStyle.ClubMashup, short.style)
        assertTrue("sin pedirlo sigue en 28 s como mucho (${short.transitionDurationMs} ms)", short.transitionDurationMs <= 28_000L)
        val long = plan(longFrom = 0L)
        assertEquals("largo: ${long.reason}", DjBridgeStyle.ClubMashup, long.style)
        assertTrue("~1 min (${long.transitionDurationMs} ms)", long.transitionDurationMs in 50_000L..64_000L)
        val bar = 4 * 60_000.0 / 124.0
        val bars = long.transitionDurationMs / bar
        assertEquals("compases enteros ($bars)", 0.0, bars - Math.round(bars), 0.02)
        assertTrue("A acaba antes de su final (${long.cueOutEndMs})", long.cueOutEndMs <= 200_000L - 1_000L)
        // El PC lo distingue del corto para renderizarlo aparte.
        assertTrue(DjBridgePlanner.isLongClub(long))
        assertFalse(DjBridgePlanner.isLongClub(short))
        // Sus stems caben en lo que el PC reserva para separarlos.
        val (wA, wB) = DjBridgeRenderer.transitionStemWindows(long)
        val chunks = StemTiming.chunksFor(wA.last - wA.first) + StemTiming.chunksFor(wB?.let { it.last - it.first } ?: 0L)
        assertTrue("$chunks trozos", chunks <= StemTiming.LONG_CLUB_CHUNKS)
    }

    @Test
    fun theStemsOfALongMashupAreStartedInTime() {
        // A 4 s por trozo (lo supuesto en el PC sin medir): 28 trozos, 20 s de margen y 8 s de pre-roll.
        assertEquals(140_000L, StemTiming.longClubFromMs(0L, null, 4_000L))
        assertEquals(30_000L + 28 * 2_500L + 28_000L, StemTiming.longClubFromMs(30_000L, 2_500L, 4_000L))
        // Los puentes de siempre se adelantan igual que antes (como mucho 150 s); los largos, lo que tarden más 30 s.
        assertEquals(35_000L + 78_000L + 8_000L, StemTiming.prefetchLeadMs(52_000L, 35_000L, 150_000L))
        assertEquals(150_000L, StemTiming.prefetchLeadMs(112_000L, 35_000L, 150_000L))
        assertEquals(198_000L, StemTiming.prefetchLeadMs(168_000L, 35_000L, 150_000L))
    }

    @Test
    fun itStaysAsBeforeWhenTheStemsWouldNotArriveOrOutsideClub() {
        val short = plan()
        // Los stems de un mashup de ~1 min no llegarían antes del final de A: el de siempre, idéntico.
        assertEquals(short, plan(longFrom = 190_000L))
        assertEquals("DJ normal no cambia", plan(DjMode.Normal), plan(DjMode.Normal, longFrom = 0L))
    }

    @Test
    fun theLongMashupStartsNoEarlierThanTheStemsAllow() {
        val from = 120_000L
        val long = plan(longFrom = from)
        assertTrue(
            "o largo desde $from o el de siempre: ${long.cueOutStartMs} (${long.transitionDurationMs} ms)",
            long.transitionDurationMs <= 28_000L || long.cueOutStartMs >= from,
        )
    }

    private fun drop(buildupMs: Long, dropMs: Long, strength: Double) = BuildupDrop(buildupMs, dropMs, dropMs, strength, false)

    @Test
    fun bKeepsItsOwnDropWhenItBringsOneIntoTheMix() {
        // La Favorita → Feel This Moment (Club, el 5 de Iago, «no quiero que se cambie»): B entra a 0:00 y trae su subida
        // (10,6 s) y su drop (14,2 s). En el corto, el drop llega con el cambio de graves; en uno de 59 s quedaría tapado.
        val feelThisMoment = listOf(drop(10_640L, 14_169L, 0.75), drop(47_691L, 51_219L, 0.38))
        assertTrue(DjBridgePlanner.bDropInLongMash(feelThisMoment, entryMs = 54L, longSpanBMs = 59_136L))
        // Clavaito → SUPERESTRELLA (el Club largo del 5): B entra ya en su drop; su subida no suena en el cruce.
        val superestrella = listOf(drop(0L, 1_787L, 1.0), drop(0L, 3_552L, 0.81), drop(97_071L, 100_601L, 0.39))
        assertFalse(DjBridgePlanner.bDropInLongMash(superestrella, entryMs = 1_787L, longSpanBMs = 57_744L))
        // Un drop flojo o pasada la mitad no cuenta.
        assertFalse(DjBridgePlanner.bDropInLongMash(listOf(drop(10_000L, 14_000L, 0.40)), 0L, 60_000L))
        assertFalse(DjBridgePlanner.bDropInLongMash(listOf(drop(28_000L, 32_000L, 0.90)), 0L, 60_000L))
    }

    @Test
    fun aboutAMinuteAtAnyTempo() {
        for (bpm in listOf(85.0, 100.0, 124.0, 140.0, 174.0)) {
            val beat = 60_000.0 / bpm
            val ms = DjBridgePlanner.clubLongMs(beat)
            val bars = ms / (4 * beat)
            assertEquals("$bpm BPM: compases de 4 en 4 ($bars)", 0.0, bars / 4 - Math.round(bars / 4), 0.001)
            assertTrue("$bpm BPM: $ms ms", ms in 45_000L..64_000L)
        }
    }

    @Test
    fun noMixStartsHalfwayThroughTheSong() {
        // Issue #8: «todas las transiciones me están saliendo justo a la mitad». A corta: 65 y 100 s antes de su final
        // caen en su primera mitad larga, y todos sus compases valen igual.
        for (dur in listOf(130_000L, 150_000L, 170_000L, 200_000L)) for (longFrom in listOf(0L, Long.MAX_VALUE)) {
            val s = DjBridgePlanner.plan(
                outgoingDurationMs = dur, incomingDurationMs = 200_000L, configuredFadeMs = 14_000L,
                outgoingAudio = metrics("club-$dur", 124.0, dur, 0.55), incomingAudio = b, djMode = DjMode.Club,
                isDjSession = true, stemsAvailable = true, longClubFromMs = longFrom,
            )
            val min = if (DjBridgePlanner.isLongClub(s)) DjBridgePlanner.CLUB_LONG_MIN_OUT_SHARE else DjBridgePlanner.MIN_OUT_SHARE
            // Hasta un compás de margen: la salida se ajusta al «1».
            assertTrue("$dur ms: ${s.style} sale a ${s.cueOutStartMs}", s.cueOutStartMs >= dur * min - 2_000L)
        }
    }
}
