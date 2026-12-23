package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.DjAlign
import io.github.iaguito22.oto.dj.DjBridgeRenderer
import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.RenderedDjBridge
import io.github.iaguito22.oto.dj.SweepProbe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * La mezcla siguiente se planea con la duración del motor. En una cadena de mezclas se quedaba la de la primera canción:
 * la que salía se acababa hasta 25 s antes que el cruce (hueco sin letra, #18) o salía antes de tiempo.
 */
class BridgeDurationTest {
    private val spec = DjBridgeSpec(
        style = DjBridgeStyle.BeatMatchLongMix, preRollStartMs = 13_000L, cueOutStartMs = 16_000L, cueOutEndMs = 24_000L,
        entryInMs = 5_000L, transitionDurationMs = 8_000L, dryBResumeMs = 20_000L, preRollMs = 3_000L, postRollMs = 4_000L,
        tempoMatchRatio = 1.06, outgoingTempoRatio = 0.97, bpmA = 124.0, bpmB = 113.5, echoDelayMs = 483.8,
        incomingGainMatch = 1f, beatAligned = true, kickShiftRangeMs = -10L..10L,
    )

    @Test fun durationFollowsTheSongThatIsHeard() {
        assumeTrue(DesktopTools.find("ffmpeg") != null)
        val dir = File("build/tmp/duration-${System.nanoTime()}").apply { mkdirs() }
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val failed = CompletableDeferred<Nothing>()
        val engine = DesktopAudioEngine(dir, worker, {}, { failed.completeExceptionally(it) })
        engine.outputForTest = { FakeOutput(speed = 2.0, leadMs = 1_500, record = false) }
        try {
            // De corta a larga y de larga a corta.
            val seconds = listOf(30, 50, 40)
            val files = seconds.mapIndexed { i, sec ->
                File(dir, "$i.wav").also { RenderedDjBridge(SweepProbe.track(SweepProbe.A_HZ, 0L, sec), 48_000, sec * 48_000, 0, 0, 0L, sec * 1_000L, spec).writeWavPcm16(it) }
            }
            val specs = listOf(spec, spec.copy(preRollStartMs = 26_000L, cueOutStartMs = 29_000L, cueOutEndMs = 37_000L))
            runBlocking { withTimeout(60_000) {
                engine.loadLocalFile(files[0], 30_000, initialPositionMs = spec.preRollStartMs - 1_000, trackId = "0")
                specs.forEachIndexed { i, sp ->
                    val out = seconds[i] * 1_000L
                    val next = seconds[i + 1] * 1_000L
                    val (sliceA, sliceB) = decodeBridgeSlices(sp, files[i], files[i + 1], out, next)!!
                    val bridge = DjBridgeRenderer.renderSliceBridge(sp, sliceA.stereoPcm, sliceA.originMs, sliceB.stereoPcm, sliceB.originMs)
                    val (sync, syncOrigin) = bridgeSyncRef(bridge, sliceB)
                    val atSwitch = CompletableDeferred<Long>()
                    val atEnd = CompletableDeferred<Long>()
                    assertEquals("antes de la mezcla ${i + 1}", out, engine.state.value.durationMs)
                    engine.armBridge(DesktopAudioEngine.ArmedBridge("$i", "${i + 1}", files[i + 1], next, bridge,
                        DjAlign.stereoToMono12k(bridge.stereoPcm, 0, bridge.preRollFrames, 48_000), sync, syncOrigin, { 1f }, { 1f },
                        { atSwitch.complete(engine.state.value.durationMs) }, { atEnd.complete(engine.state.value.durationMs) },
                        { failed.completeExceptionally(AssertionError("Falló el puente ${i + 1}")) }))
                    val seen = listOf(atSwitch, atEnd).map { d -> while (!d.isCompleted) { if (failed.isCompleted) failed.await(); delay(20) }; d.await() }
                    assertEquals("mezcla ${i + 1}: al pasar a la que entra y al acabar", listOf(next, next), seen)
                }
            } }
        } finally {
            engine.stop()
            worker.cancel()
            dir.deleteRecursively()
        }
    }
}
