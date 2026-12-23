package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.RenderedDjBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** Issue #10: la marca de la barra y el momento en que «Mezclando» entra (lo que se oye) tienen que coincidir. */
class BridgeMarkTest {
    private class Entry(val markMs: Long, val heardMs: Long, val shownMs: Long)

    /** Toca A desde [fromMs] con el puente armado y devuelve la marca y dónde iba el sonido al encenderse «Mezclando». */
    private fun enter(preRollStartMs: Long, cueOutStartMs: Long, fromMs: Long, leadMs: Int, seekToMs: Long? = null, armAtMs: Long? = null): Entry {
        assumeTrue(DesktopTools.find("ffmpeg") != null)
        val dir = File("build/tmp/mark-${System.nanoTime()}").apply { mkdirs() }
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val failed = CompletableDeferred<Nothing>()
        val engine = DesktopAudioEngine(dir, worker, {}, { failed.completeExceptionally(it) })
        val outputs = java.util.concurrent.CopyOnWriteArrayList<FakeOutput>()
        engine.outputForTest = { FakeOutput(leadMs = leadMs).also(outputs::add) }
        try {
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.SmartFade, preRollStartMs = preRollStartMs, cueOutStartMs = cueOutStartMs,
                cueOutEndMs = cueOutStartMs + 1_000, entryInMs = 0, transitionDurationMs = 1_000, dryBResumeMs = 3_000,
                preRollMs = cueOutStartMs - preRollStartMs, postRollMs = 2_000,
            )
            val pre = (spec.preRollMs * 48).toInt()
            val bridge = RenderedDjBridge(FloatArray((pre + 144_000) * 2), 48_000, pre + 144_000, pre, pre + 48_000, 1_000L, 3_000L, spec)
            val silence = RenderedDjBridge(FloatArray(48_000 * 20 * 2), 48_000, 48_000 * 20, 0, 0, 0L, 20_000L, spec)
            val a = File(dir, "a.wav").also(silence::writeWavPcm16)
            val armed = DesktopAudioEngine.ArmedBridge("a", "b", a, 20_000, bridge, FloatArray(pre / 4), FloatArray(36_000), 0,
                { 1f }, { 1f }, {}, {}, { failed.completeExceptionally(AssertionError("Falló el puente")) })
            return runBlocking { withTimeout(30_000) {
                val entered = CompletableDeferred<Entry>()
                engine.onBridgePlaybackChanged = {
                    if (engine.isBridgeHeard && !entered.isCompleted) entered.complete(Entry(
                        engine.bridgeMarkMs(spec), (seekToMs ?: fromMs) + outputs.last().heardFrames / 48, engine.currentPositionMs()))
                }
                assertTrue(engine.loadLocalFile(a, 20_000, initialPositionMs = fromMs, trackId = "a"))
                if (armAtMs != null) while (engine.currentPositionMs() < armAtMs) kotlinx.coroutines.delay(5)
                engine.armBridge(armed)
                if (seekToMs != null) {
                    engine.state.first { it.playing && !it.buffering }
                    engine.seekTo(seekToMs)
                }
                entered.await()
            } }
        } finally {
            engine.stop()
            worker.cancel()
            dir.deleteRecursively()
        }
    }

    private fun check(name: String, cueOutStartMs: Long, e: Entry) {
        println("MARCA\t$name\tcruce=$cueOutStartMs\tmarca=${e.markMs}\tMezclando=${e.heardMs}\tantes=${cueOutStartMs - e.heardMs} ms\tahora=${e.markMs - e.heardMs} ms")
        assertTrue("$name: la marca está en ${e.markMs} y «Mezclando» entra en ${e.heardMs}", abs(e.markMs - e.heardMs) <= 80L)
        assertEquals("$name: la barra dice otra cosa", e.heardMs.toDouble(), e.shownMs.toDouble(), 80.0)
    }

    @Test fun preRoll() = check("pre-roll de 7 s", 9_000, enter(2_000, 9_000, fromMs = 1_000, leadMs = 1_500))
    @Test fun shortOutput() = check("pre-roll de 7 s, salida corta", 9_000, enter(2_000, 9_000, fromMs = 1_000, leadMs = 170))
    @Test fun shortPreRoll() = check("pre-roll de 2 s", 4_000, enter(2_000, 4_000, fromMs = 1_000, leadMs = 1_500))
    @Test fun seekBeforeTheMark() = check("salto justo antes de la marca", 9_000, enter(2_000, 9_000, fromMs = 0, leadMs = 1_500, seekToMs = 2_550))
    @Test fun seekIntoThePreRoll() = check("salto dentro del pre-roll", 9_000, enter(2_000, 9_000, fromMs = 0, leadMs = 1_500, seekToMs = 5_000))
    @Test fun armedLate() = check("puente armado tarde", 9_000, enter(2_000, 9_000, fromMs = 2_500, leadMs = 1_500, armAtMs = 3_000))
}
