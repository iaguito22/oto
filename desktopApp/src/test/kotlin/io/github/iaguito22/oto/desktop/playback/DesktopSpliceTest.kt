package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.RenderedDjBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

/** Empalme A → puente del motor de escritorio: ni PCM repetido ni perdido, y la pista correcta tras el cambio audible. */
class DesktopSpliceTest {
    private fun bytes(n: Int, from: Int = 0) = ByteArray(n) { (from + it).toByte() }

    @Test fun holdbackDeliversEveryByteOnceAndInOrder() {
        val hold = SpliceHoldback(1920)
        val line = ByteArrayOutputStream()
        val input = ByteArrayOutputStream()
        var next = 0
        for (len in listOf(4, 2048, 400, 1920, 8, 4096, 12, 2048)) {
            val chunk = bytes(len, next)
            next += len
            input.write(chunk)
            hold.push(chunk, len) { b, n -> line.write(b, 0, n) }
            assertEquals(minOf(1920, next), hold.fill)
            assertEquals(next - hold.fill, line.size())
        }
        hold.flush { b, n -> line.write(b, 0, n) }
        assertArrayEquals(input.toByteArray(), line.toByteArray())
    }

    @Test fun heldBytesAreTheLatestNotYetWrittenOnes() {
        val hold = SpliceHoldback(16)
        val line = ByteArrayOutputStream()
        val all = bytes(100)
        hold.push(all.copyOfRange(0, 60), 60) { b, n -> line.write(b, 0, n) }
        hold.push(all.copyOfRange(60, 100), 40) { b, n -> line.write(b, 0, n) }
        val held = hold.take()
        assertArrayEquals(all.copyOfRange(84, 100), held)
        assertArrayEquals(all.copyOfRange(0, 84), line.toByteArray())
        assertEquals(0, hold.fill)
    }

    @Test fun entryCrossfadeCoversTheSameInstantAsTheHeldAudio() {
        // A va por 10 000 ms procesados; el puente empieza en 8 000 ms de A, sin desfase.
        val entry = bridgeEntry(
            liveEndSourceMs = 10_000.0, shiftMs = 0.0, preRollStartMs = 8_000L,
            sampleRate = 48_000, totalFrames = 480_000, heldFrames = 480, maxCrossFrames = 480,
        )
        assertEquals(96_000, entry.resumeFrame)
        assertEquals(480, entry.crossFrames)
        // Lo retenido son los 10 ms antes del final: el fundido usa ese mismo tramo del puente, no el siguiente.
        assertEquals(96_000 - 480, entry.crossStartFrame)
    }

    @Test fun entryNearBridgeStartShortensTheCrossfadeInsteadOfReadingBeforeIt() {
        val entry = bridgeEntry(
            liveEndSourceMs = 8_002.0, shiftMs = 0.0, preRollStartMs = 8_000L,
            sampleRate = 48_000, totalFrames = 480_000, heldFrames = 480, maxCrossFrames = 480,
        )
        assertEquals(96, entry.resumeFrame)
        assertEquals(96, entry.crossFrames)
        assertEquals(0, entry.crossStartFrame)
    }

    @Test fun splicedStreamIsContinuousWithoutRepeatedFrames() {
        // A y el puente llevan el mismo «reloj»: cada frame vale su instante en A. Tras el empalme no puede volver atrás.
        val preRollStartFrame = 1_920 // 40 ms exactos
        val bridgeFrames = 20_000
        val hold = SpliceHoldback(480 * 4)
        val played = ArrayList<Int>()
        val sink: (ByteArray, Int) -> Unit = { b, n -> for (i in 0 until n / 4) played += frameValue(b, i) }
        var aFrame = 0
        for (chunk in listOf(512, 512, 1024, 333, 2048, 1024)) {
            val buf = ByteArray(chunk * 4)
            for (i in 0 until chunk) putFrame(buf, i, aFrame + i)
            aFrame += chunk
            hold.push(buf, buf.size, sink)
        }
        val held = hold.take()
        val entry = bridgeEntry(
            liveEndSourceMs = aFrame * 1000.0 / 48_000.0, shiftMs = 0.0, preRollStartMs = preRollStartFrame * 1000L / 48_000L,
            sampleRate = 48_000, totalFrames = bridgeFrames, heldFrames = held.size / 4, maxCrossFrames = 480,
        )
        val plain = held.size / 4 - entry.crossFrames
        for (i in 0 until plain) played += frameValue(held, i)
        for (f in 0 until entry.crossFrames) {
            val a = frameValue(held, plain + f)
            val bridge = preRollStartFrame + entry.crossStartFrame + f
            assertEquals("El fundido mezcla instantes distintos de A y del puente", a, bridge)
            played += bridge
        }
        for (f in entry.resumeFrame until entry.resumeFrame + 2_000) played += preRollStartFrame + f
        for (i in 1 until played.size) {
            assertEquals("Salto o repetición en el frame $i", played[i - 1] + 1, played[i])
        }
    }

    @Test fun seekAfterAudibleSwitchMovesWithinBInsteadOfA() {
        withEngine { engine, a, b ->
            val completions = AtomicInteger()
            engine.enterBridgeForTest(armed(b, completions), a, outgoingDurationMs = 200_000L, audibleSwitched = true)
            engine.seekTo(70_000L)
            assertEquals("b", engine.activeTrackIdForTest)
            assertEquals(b, engine.cachedAudioFile())
            assertEquals(90_000L, engine.state.value.durationMs)
            assertEquals(70_000L, engine.state.value.positionMs)
            assertEquals(1, completions.get())
            assertTrue(!engine.isPlayingBridge)
        }
    }

    @Test fun seekBeforeAudibleSwitchStaysOnA() {
        withEngine { engine, a, b ->
            val completions = AtomicInteger()
            engine.enterBridgeForTest(armed(b, completions), a, outgoingDurationMs = 200_000L, audibleSwitched = false)
            engine.seekTo(150_000L)
            assertEquals("a", engine.activeTrackIdForTest)
            assertEquals(a, engine.cachedAudioFile())
            assertEquals(0, completions.get())
        }
    }

    private fun withEngine(block: (DesktopAudioEngine, File, File) -> Unit) {
        val dir = Files.createTempDirectory("oto-splice").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val a = File(dir, "a.webm").apply { writeBytes(ByteArray(16)) }
            val b = File(dir, "b.webm").apply { writeBytes(ByteArray(16)) }
            block(DesktopAudioEngine(dir, scope, {}, {}), a, b)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    private fun armed(b: File, completions: AtomicInteger): DesktopAudioEngine.ArmedBridge {
        val spec = DjBridgeSpec(
            style = DjBridgeStyle.SmartFade, preRollStartMs = 140_000, cueOutStartMs = 150_000, cueOutEndMs = 160_000,
            entryInMs = 0, transitionDurationMs = 10_000, dryBResumeMs = 10_000, preRollMs = 2_000, postRollMs = 2_000,
            tempoMatchRatio = 1.0, bpmA = 120.0, bpmB = 120.0, cutoffStartHz = 40f, cutoffEndHz = 40f,
            echoDelayMs = 0.0, reverbRoom = 0f, incomingGainMatch = 1f,
        )
        val bridge = RenderedDjBridge(FloatArray(48_000 * 2 * 14), 48_000, 48_000 * 14, 96_000, 576_000, 10_000L, 12_000L, spec)
        return DesktopAudioEngine.ArmedBridge(
            "a", "b", b, 90_000L, bridge, FloatArray(0), FloatArray(0), 0L,
            { 1f }, { 1f }, {}, { completions.incrementAndGet() }, {},
        )
    }

    private fun putFrame(buf: ByteArray, frame: Int, value: Int) {
        val i = frame * 4
        buf[i] = value.toByte(); buf[i + 1] = (value shr 8).toByte()
        buf[i + 2] = (value shr 16).toByte(); buf[i + 3] = (value shr 24).toByte()
    }

    private fun frameValue(buf: ByteArray, frame: Int): Int {
        val i = frame * 4
        return (buf[i].toInt() and 0xFF) or ((buf[i + 1].toInt() and 0xFF) shl 8) or
            ((buf[i + 2].toInt() and 0xFF) shl 16) or ((buf[i + 3].toInt() and 0xFF) shl 24)
    }
}
