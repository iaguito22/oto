package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** La letra y la barra siguen la canción que se oye en el puente: estirada, en bucle o a 1×, a menos de 50 ms ([SweepProbe]). */
class BridgeClockTest {
    private val spec = DjBridgeSpec(
        style = DjBridgeStyle.BeatMatchLongMix, preRollStartMs = 13_000L, cueOutStartMs = 17_000L, cueOutEndMs = 25_000L,
        entryInMs = 5_000L, transitionDurationMs = 8_000L, dryBResumeMs = 20_000L, preRollMs = 4_000L, postRollMs = 4_000L,
        tempoMatchRatio = 1.06, outgoingTempoRatio = 0.97, bpmA = 124.0, bpmB = 113.5, echoDelayMs = 483.8,
        incomingGainMatch = 1f, beatAligned = true, kickShiftRangeMs = -10L..10L,
    )

    private fun check(name: String, spec: DjBridgeSpec, stems: Boolean = false, seconds: Int = 40, outUntilMs: Long = Long.MAX_VALUE): SweepProbe.Worst {
        fun half(x: FloatArray) = SeparatedStems(FloatArray(x.size) { x[it] * 0.5f }, FloatArray(x.size) { x[it] * 0.5f }, 48_000)
        fun render(track: (Double) -> FloatArray): RenderedDjBridge {
            val a = track(SweepProbe.A_HZ)
            val b = track(SweepProbe.B_HZ)
            return DjBridgeRenderer.renderSliceBridge(spec, a, 0L, b, 0L,
                stemsA = if (stems) half(a) else null, stemsB = if (stems) half(b) else null)
        }
        // De uno en uno: dos puentes de Club largo a la vez no caben en la memoria de las pruebas.
        val (click, clicks) = SweepProbe.worstClick(render { SweepProbe.clicks(it, seconds) }, outUntilMs)
        val r = render { SweepProbe.track(it, 0L, seconds) }
        val w = SweepProbe.worst(r, outUntilMs)
        println("LETRA\t$name\tantes=${w.before.toInt()} ms\tahora=${w.now.toInt()} ms\tgolpes=${click.toInt()} ms ($clicks)\t(peor en ${w.atMs} ms, ${w.measured}/${w.total} medidas, ${r.clockA.frames.size}+${r.clockB.frames.size} puntos)")
        assertTrue("$name: solo ${w.measured} medidas de ${w.total}", w.measured >= w.total * 0.6)
        assertTrue("$name: ${w.now} ms de error en ${w.atMs} ms del puente", w.now < 50.0)
        assertTrue("$name: solo $clicks golpes", clicks >= 12)
        assertTrue("$name: un golpe suena a $click ms de donde lo pone el reloj", click < 50.0)
        assertEquals("$name: el último fotograma es donde sigue B", r.endBTrackMs.toDouble(), r.songMsAt(r.totalFrames, incoming = true), 0.01)
        return w
    }

    @Test fun beatMatch() { assertTrue("la cuenta de antes tenía que fallar aquí", check("cuadre de beats estirado", spec).before > 100.0) }
    @Test fun beatMatchStems() { check("cuadre de beats con stems", spec.copy(useStems = true), stems = true) }
    @Test fun beatMatchAtOwnTempo() { check("cuadre de beats a 1×", spec.copy(tempoMatchRatio = 1.0, outgoingTempoRatio = 1.0)) }
    @Test fun smartFade() { check("fundido suave a tempo", spec.copy(style = DjBridgeStyle.SmartFade)) }
    @Test fun smartFadeAtOwnTempo() {
        check("fundido suave a 1×", spec.copy(style = DjBridgeStyle.SmartFade, tempoMatchRatio = 1.0, outgoingTempoRatio = 1.0))
    }
    @Test fun filterEcho() { check("filtro + eco a tempo", spec.copy(style = DjBridgeStyle.FilterEcho, outgoingTempoRatio = 1.0)) }
    @Test fun dropSwap() {
        check("cambio en drop", spec.copy(style = DjBridgeStyle.DropSwap, cueOutEndMs = 19_000L, pickupMs = 2_000L, transitionDurationMs = 7_000L))
    }
    @Test fun outroLoop() {
        check("bucle de salida", spec.copy(style = DjBridgeStyle.OutroLoopMix, loopCellStartMs = 15_065L, loopCellMs = 1_935L))
    }
    @Test fun lyricLoop() {
        val loop = LyricLoopPlanSpec("fuego", 17_000L, 18_900L, 5_100L, 6_900L, 5_000L, 4, 483.9, 1_900L, false, 0.9)
        check("bucle vocal", spec.copy(style = DjBridgeStyle.LyricLoopCut, lyricLoop = loop, outgoingTempoRatio = 1.0),
            outUntilMs = 4_000L + 4 * 1_900L)
    }
    @Test fun clubMashup() { check("mashup sin stems", spec.copy(style = DjBridgeStyle.ClubMashup)) }
    @Test fun clubMashupStems() {
        check("mashup con stems", spec.copy(style = DjBridgeStyle.ClubMashup, useStems = true, stemRole = StemTransitionRole.MashupVocalsAOnB), stems = true)
    }
    @Test fun longClub() {
        val long = spec.copy(style = DjBridgeStyle.ClubMashup, cueOutEndMs = 57_000L, transitionDurationMs = 40_000L, dryBResumeMs = 55_000L,
            useStems = true, stemRole = StemTransitionRole.MashupVocalsAOnB)
        assertTrue(check("Club largo (40 s)", long, stems = true, seconds = 70).before > 500.0)
    }
    @Test fun vocalCarryover() {
        check("voz sobre beat", spec.copy(style = DjBridgeStyle.VocalCarryover, useStems = true, stemRole = StemTransitionRole.CarryVocalsAOverB), stems = true)
    }
    @Test fun washOut() { check("eco atmosférico", spec.copy(style = DjBridgeStyle.WashOutFade, tempoMatchRatio = 1.0, outgoingTempoRatio = 1.0)) }

    /** Una curva suave no se queda en una recta: el planeo de vuelta a 1× se apunta entero. */
    @Test fun theTraceKeepsAGlide() {
        val n = 480_000
        val speed = FloatArray(n) { 1.1f - 0.1f * it / n }
        val trace = BridgeTrace().apply { play(0, 0, n, speed) }
        val clock = BridgeClock.of(48_000, trace.points(0, 0L, 48_000))
        var at = 0.0
        for (i in 0 until n) {
            if (i % 4_800 == 0) assertEquals(i / 48.0, clock.at(at.toInt()), 0.5)
            at += 1.0 / speed[i]
        }
        assertTrue("${clock.frames.size} puntos", clock.frames.size < 200)
    }

    @Test fun emptySpeedArrayTreatsAsNormalSpeed() {
        val trace = BridgeTrace().apply { play(0, 0, 48_000, speed = FloatArray(0)) }
        val clock = BridgeClock.of(48_000, trace.points(0, 0L, 48_000))
        assertEquals(500.0, clock.at(24_000), 0.1)
    }

    @Test fun aLoopGoesBack() {
        val trace = BridgeTrace().apply { play(0, 0, 144_000, null) { if (it < 96_000) it else it - 48_000 } }
        val clock = BridgeClock.of(48_000, trace.points(0, 10_000L, 48_000))
        assertEquals(11_500.0, clock.at(72_000), 0.1)
        assertEquals(11_000.0, clock.at(96_000), 0.1)
        assertEquals(11_500.0, clock.at(120_000), 0.1)
        assertEquals(12_500L, clock.atMs(3_500L))
    }
}
