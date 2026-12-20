package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.RenderedDjBridge
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Recorre FFmpeg y una línea de sonido real con silencio, incluido el cierre del decodificador anterior. */
class DesktopSeekHandoffProbeTest {
    @Test fun seekDuringPlaybackKeepsPreparedBridgeAndContinuesOnB() {
        assumeTrue(System.getenv("OTO_AUDIO_PROBE") == "1")
        val dir = File("build/tmp/seek-probe-${System.nanoTime()}").apply { mkdirs() }
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val finished = CompletableDeferred<Unit>()
        val engine = DesktopAudioEngine(dir, worker, { finished.complete(Unit) }, { finished.completeExceptionally(it) })
        try {
            assertTrue(engine.supportsCrossfade)
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.SmartFade, preRollStartMs = 2000, cueOutStartMs = 4000, cueOutEndMs = 5000,
                entryInMs = 0, transitionDurationMs = 1000, dryBResumeMs = 1000, preRollMs = 2000, postRollMs = 2000,
                tempoMatchRatio = 1.0, bpmA = 120.0, bpmB = 120.0, cutoffStartHz = 40f, cutoffEndHz = 40f,
                echoDelayMs = 0.0, reverbRoom = 0f, incomingGainMatch = 1f,
            )
            val bridge = RenderedDjBridge(FloatArray(48000 * 10), 48000, 240000, 96000, 144000, 1000L, 3000L, spec)
            val a = File(dir, "a.wav")
            val b = File(dir, "b.wav")
            bridge.writeWavPcm16(a)
            bridge.writeWavPcm16(b)
            val switches = AtomicInteger()
            val completions = AtomicInteger()
            runBlocking {
                withTimeout(20_000) {
                    assertTrue(engine.loadLocalFile(a, 5000, trackId = "a"))
                    engine.state.first { it.playing && !it.buffering && it.positionMs > 0 }
                    engine.armBridge(DesktopAudioEngine.ArmedBridge(
                        "a", "b", b, 5000, bridge, FloatArray(24000), FloatArray(36000), 0,
                        { 1f }, { 1f }, { switches.incrementAndGet() }, { completions.incrementAndGet() },
                        { finished.completeExceptionally(AssertionError("Falló el puente")) },
                    ))
                    engine.seekTo(2400)
                    finished.await()
                    assertEquals(1, switches.get())
                    assertEquals(1, completions.get())
                    assertEquals(b, engine.cachedAudioFile())
                }
            }
        } finally {
            engine.stop()
            worker.cancel()
            dir.deleteRecursively()
        }
    }
}
