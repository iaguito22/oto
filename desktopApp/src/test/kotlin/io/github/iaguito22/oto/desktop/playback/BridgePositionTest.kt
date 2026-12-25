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
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * Letra desincronizada en la segunda canción de una mezcla (Iago, 2.4.1): lo que dice el motor frente al punto de la
 * canción que sale de verdad por la salida ([SweepProbe]), antes y después del empalme y al pausar.
 */
class BridgePositionTest {
    private class Sample(val output: FakeOutput, val frame: Int, val shownMs: Long, val incoming: Boolean, val bridge: Boolean, val fresh: Boolean)

    private fun FakeOutput.pcm(): FloatArray {
        val b = recorded!!.toByteArray()
        return FloatArray(b.size / 2) { ((b[it * 2 + 1].toInt() shl 8) or (b[it * 2].toInt() and 0xFF)).toShort() / 32767f }
    }

    /** Toca A y su mezcla con B. Con [pauseAtBMs], pausa y reanuda cuando B va por ahí. */
    private fun play(spec: DjBridgeSpec, pauseAtBMs: Long? = null): List<Sample> {
        assumeTrue(DesktopTools.find("ffmpeg") != null)
        val dir = File("build/tmp/position-${System.nanoTime()}").apply { mkdirs() }
        val worker = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val failed = CompletableDeferred<Nothing>()
        val engine = DesktopAudioEngine(dir, worker, {}, { failed.completeExceptionally(it) })
        val outputs = java.util.concurrent.CopyOnWriteArrayList<FakeOutput>()
        engine.outputForTest = { FakeOutput(speed = 2.0, leadMs = 1_500, record = true).also(outputs::add) }
        try {
            fun wav(name: String, hz: Double, seconds: Int) = File(dir, name).also {
                RenderedDjBridge(SweepProbe.track(hz, 0L, seconds), 48_000, seconds * 48_000, 0, 0, 0L, seconds * 1_000L, spec).writeWavPcm16(it)
            }
            val a = wav("a.wav", SweepProbe.A_HZ, 30)
            val b = wav("b.wav", SweepProbe.B_HZ, 50)
            return runBlocking { withTimeout(60_000) {
                val (sliceA, sliceB) = decodeBridgeSlices(spec, a, b, 30_000, 50_000)!!
                val bridge = DjBridgeRenderer.renderSliceBridge(spec, sliceA.stereoPcm, sliceA.originMs, sliceB.stereoPcm, sliceB.originMs)
                val (sync, syncOrigin) = bridgeSyncRef(bridge, sliceB)
                var switched = false
                var atSwitchMs = -1L
                var completed = false
                engine.loadLocalFile(a, 30_000, initialPositionMs = spec.preRollStartMs - 1_000, trackId = "a")
                engine.armBridge(DesktopAudioEngine.ArmedBridge("a", "b", b, 50_000, bridge,
                    DjAlign.stereoToMono12k(bridge.stereoPcm, 0, bridge.preRollFrames, 48_000), sync, syncOrigin,
                    { 1f }, { 1f }, { atSwitchMs = engine.currentPositionMs(); switched = true }, { completed = true }, { failed.completeExceptionally(AssertionError("Falló el puente")) }))
                val samples = ArrayList<Sample>()
                var paused = false
                while (engine.currentPositionMs() < bridge.endBTrackMs + 3_000 || !completed) {
                    if (failed.isCompleted) failed.await()
                    val incoming = switched
                    val out = outputs.lastOrNull() ?: run { delay(5); continue }
                    // Se mide justo cuando el motor apunta su posición. En un equipo cargado su hilo puede pararse un rato
                    // mientras esta salida sigue: ahí no se sabe qué sonaba al apuntarla, y la muestra no vale.
                    val before = engine.currentPositionMs()
                    val giveUp = System.nanoTime() + 100_000_000L
                    var from: Long
                    var shown: Long
                    do {
                        from = out.heardFrames
                        Thread.sleep(1)
                        shown = engine.currentPositionMs()
                    } while (shown == before && System.nanoTime() < giveUp)
                    val heard = out.heardFrames
                    val fresh = shown != before && heard - from <= FRESH_FRAMES
                    val es = engine.state.value
                    if (es.playing && !es.buffering && out.isRunning && incoming == switched)
                        samples += Sample(out, heard.toInt(), shown, incoming, engine.isBridgeHeard, fresh)
                    if (pauseAtBMs != null && !paused && incoming && shown >= pauseAtBMs) {
                        paused = true
                        engine.pause()
                        delay(100)
                        engine.resume()
                    }
                    delay(20)
                }
                assertTrue("no se pausó", pauseAtBMs == null || paused)
                // Al avisar del cambio, la posición ya es la de B: con la de A, la barra y la letra saltan.
                val expectedMs = bridge.songMsAt((bridge.audibleSwitchMs * bridge.sampleRate / 1000.0).toInt(), incoming = true)
                assertTrue("al cambiar marca $atSwitchMs ms y B va por ${expectedMs.toInt()}", abs(atSwitchMs - expectedMs) < 100.0)
                samples
            } }
        } finally {
            engine.stop()
            worker.cancel()
            dir.deleteRecursively()
        }
    }

    /** [stretched]: con la canción estirada, el tono engaña un momento ([SweepProbe.steady]). */
    private fun check(name: String, samples: List<Sample>, stretched: Boolean) {
        val pcm = samples.map { it.output }.distinct().associateWith { it.pcm() }
        for ((part, group) in samples.groupBy { if (!it.incoming) "A" else if (it.bridge) "B en la mezcla" else "B después" }) {
            // Las que no valen cuentan como no medidas: si el motor deja de apuntar su posición, faltan más de la mitad.
            val errors = group.filter { it.fresh }.mapNotNull { s ->
                val real = SweepProbe.songMsAt(pcm.getValue(s.output), s.frame, if (s.incoming) SweepProbe.B_HZ else SweepProbe.A_HZ, 50_000.0)
                real?.let { s.shownMs - it }
            }.let { if (stretched) SweepProbe.steady(it, side = 6) else it }.map(::abs)
            println("LETRA PC\t$name\t$part\tpeor=${errors.maxOrNull()?.toInt()} ms\t(${errors.size}/${group.size} medidas)")
            assertTrue("$name, $part: solo ${errors.size} medidas de ${group.size}", errors.size >= group.size * 0.5)
            assertTrue("$name, $part: ${errors.max()} ms de error", errors.max() < 50.0)
        }
        assertEquals("$name: hay medidas de A, de la mezcla y de después", true, samples.any { it.incoming && !it.bridge })
    }

    private val spec = DjBridgeSpec(
        style = DjBridgeStyle.BeatMatchLongMix, preRollStartMs = 13_000L, cueOutStartMs = 16_000L, cueOutEndMs = 24_000L,
        entryInMs = 5_000L, transitionDurationMs = 8_000L, dryBResumeMs = 20_000L, preRollMs = 3_000L, postRollMs = 4_000L,
        tempoMatchRatio = 1.06, outgoingTempoRatio = 0.97, bpmA = 124.0, bpmB = 113.5, echoDelayMs = 483.8,
        incomingGainMatch = 1f, beatAligned = true, kickShiftRangeMs = -10L..10L,
    )

    private companion object {
        /** 25 ms de canción: la mitad del margen. */
        const val FRESH_FRAMES = 1_200L
    }

    @Test fun stretched() = check("estirada", play(spec), stretched = true)
    @Test fun atOwnTempo() = check("a 1×", play(spec.copy(tempoMatchRatio = 1.0, outgoingTempoRatio = 1.0)), stretched = false)
    @Test fun pausedInTheMiddle() = check("con pausa en la mezcla", play(spec, pauseAtBMs = 10_500L), stretched = true)
}
