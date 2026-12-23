package io.github.iaguito22.oto.dj

import org.junit.Assert.*
import org.junit.Test

class LongAudioTest {
    private val hour = 3_600_000L
    /** Seis minutos a 120 BPM, contados desde cero como los da el análisis de un tramo. */
    private fun edge() = AudioMetrics(
        trackId = "x", bpm = 120.0, bpmConfidence = .9, durationMs = LongAudio.EDGE_MS, analyzedMs = LongAudio.EDGE_MS,
        beatGrid = List(720) { it * 500L }, downbeats = List(180) { it * 2_000L },
        bars = List(180) { BarFeature(it * 2_000L, it * 2_000L + 2_000L, localBpm = 120.0, kickOnBeat = 1.0, drumEnergy = .6) },
        energyCurve = List(360) { 60 }, outroStartMs = 350_000, lastSoundMs = 355_000,
    )

    @Test fun onlyTheEdgesOfALongOneAreNeeded() {
        val head = edge().asPartOf(hour)
        assertTrue(LongAudio.analyzedEnough(head))
        assertFalse("no es la canción entera", head.isCurrentWhole)
        assertFalse("una normal, entera", LongAudio.analyzedEnough(edge().copy(analyzedMs = 90_000).copy(durationMs = 240_000)))
        assertFalse(LongAudio.analyzedEnough(null))
        assertFalse(LongAudio.isLong(12 * 60_000L)); assertTrue(LongAudio.isLong(hour))
        assertEquals(hour, LongAudio.estimateMs(0, 57_600_000, 128_000)); assertEquals(5L, LongAudio.estimateMs(5, 1, null)); assertEquals(0L, LongAudio.estimateMs(0, null, 128_000))
    }

    @Test fun theEndIsCountedFromTheBeginningOfTheSong() {
        val from = hour - LongAudio.EDGE_MS
        val tail = LongAudio.tail(edge(), from, hour)
        assertTrue(tail.isCurrentWhole)
        assertEquals(from + 350_000, tail.outroStartMs); assertEquals(from + 355_000, tail.lastSoundMs)
        assertEquals(from, tail.beatGrid.first()); assertEquals(from + 2_000, tail.downbeats[1]); assertEquals(hour, tail.bars.last().endMs)
        assertEquals((from + 100_000).toDouble(), tail.nearestBeatMs(from + 100_100)!!, 0.01)
        assertEquals(60.0, tail.windowEnergyStats(from + 60_000, from + 90_000)!!.first, .01)
    }

    @Test fun theEndIsForLeavingAndTheBeginningForEntering() {
        val cache = AudioAnalysisCache(null)
        cache.put(edge().asPartOf(hour))
        assertFalse(cache.outgoing("x")!!.isCurrentWhole)
        cache.putTail(LongAudio.tail(edge(), hour - LongAudio.EDGE_MS, hour))
        assertTrue(cache.outgoing("x")!!.isCurrentWhole)
        assertEquals("al entrar, su principio", 0L, cache.get("x")!!.beatGrid.first())
    }

    /** Dos horas y media seguidas de una canción: la mezcla cae en el final analizado, cuadrada con sus pulsos. */
    @Test fun aMixAtTheEndOfALongOneLandsOnItsBeats() {
        val long = 9_000_000L
        val out = LongAudio.tail(edge(), long - LongAudio.EDGE_MS, long)
        val next = edge().copy(trackId = "y", durationMs = 240_000, analyzedMs = 240_000, outroStartMs = 235_000, lastSoundMs = 238_000,
            beatGrid = List(480) { it * 500L }, downbeats = List(120) { it * 2_000L }, bars = edge().bars.take(120), energyCurve = List(240) { 60 })
        val plan = DjTransitionPlanner.plan(outgoingDurationMs = long, incomingDurationMs = 240_000, configuredFadeMs = 6_000,
            outgoingAudio = out, incomingAudio = next, autoLength = true, incomingFromStart = false)
        val spec = plan.bridgeSpec
        println("LARGA plan: ${plan.label} ${spec?.style} ${spec?.cueOutStartMs}..${spec?.cueOutEndMs}")
        assertNotNull(spec)
        assertTrue("sale en ${spec!!.cueOutStartMs}", spec.cueOutStartMs > long - LongAudio.EDGE_MS)
    }
}
