package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin

/**
 * «Enlace al final» sin aire muerto. QUE PRETENDES → WACHA (12/12): A acababa apagándose (−38 dB al empezar el enlace,
 * −59 dB medio segundo después) y B entraba en el silencio que hay antes de su golpe: casi 1 s mudo entre canciones.
 * Iago ya llamó «feo y brusco» al corte con ~1 s de aire muerto (11/12).
 */
class OutroTailGapTest {
    private val sr = 48_000

    private fun tone(frames: Int, level: (Int) -> Float) = FloatArray(frames * 2) { i ->
        val f = i / 2
        level(f) * sin(2.0 * PI * 220.0 * f / sr).toFloat()
    }

    /**
     * A: 10 s hasta su final (180 s), suena hasta [soundsUntilMs] y luego queda a [quiet] (0 = mudo). B: a [quiet] de 10,0 s
     * a [bSilentUntilMs].
     */
    private fun render(
        soundsUntilMs: Long,
        bSilentUntilMs: Long,
        quiet: Float = 0f,
        loud: Float = 0.3f,
    ): Pair<RenderedDjBridge, DjBridgeSpec> {
        val originA = 170_000L
        val a = tone(sr * 10) { f -> if (originA + f * 1000L / sr < soundsUntilMs) loud else quiet }
        val originB = 6_000L
        val b = tone(sr * 14) { f -> val ms = originB + f * 1000L / sr; if (ms in 10_000L until bSilentUntilMs) quiet else loud }
        // Como `DjBridgePlanner` para un enlace: B entra 650 ms después de que arranque el puente.
        val spec = DjBridgeSpec(
            style = DjBridgeStyle.OutroTail,
            preRollStartMs = 178_650L - 3_800L,
            cueOutStartMs = 178_650L,
            cueOutEndMs = 180_000L,
            entryInMs = 10_000L,
            dryBResumeMs = 13_000L,
            transitionDurationMs = 3_650L,
            outroIncomingOffsetMs = 650L,
        )
        return DjBridgeRenderer.renderSliceBridge(spec, a, originA, b, originB, sampleRate = sr) to spec
    }

    /** El tramo más largo (ms) de bloques de 20 ms por debajo de [floorDb] dBFS dentro del enlace (el tono suena a −13,5). */
    private fun longestSilenceMs(bridge: RenderedDjBridge, spec: DjBridgeSpec, floorDb: Double = -40.0): Long {
        val block = sr / 50
        val from = (bridge.preRollMs * sr / 1000).toInt()
        val until = from + (spec.transitionDurationMs * sr / 1000).toInt()
        var run = 0
        var best = 0
        var f = from
        while (f + block <= until) {
            var sum = 0.0
            for (k in f until f + block) sum += bridge.stereoPcm[k * 2].toDouble().let { it * it }
            val db = 10 * log10(sum / block + 1e-12)
            run = if (db < floorDb) run + 1 else 0
            if (run > best) best = run
            f += block
        }
        return best * 20L
    }

    @Test
    fun aFadingOutAndASilentStartOfBDoNotLeaveDeadAir() {
        // A calla a los 179,0 s (350 ms después de arrancar el enlace) y B empieza con 450 ms callados: antes, ~750 ms mudos.
        val (bridge, spec) = render(soundsUntilMs = 179_000L, bSilentUntilMs = 10_450L)
        val silence = longestSilenceMs(bridge, spec)
        assertTrue("aire muerto en el enlace: $silence ms", silence <= 300L)
        // B entra antes, así que el puente acaba más adelante en B: los motores siguen desde ahí.
        assertEquals(13_500.0, bridge.handoffBTrackMs.toDouble(), 25.0)
    }

    @Test
    fun aWhollySilentEnlaceSkipsTheSilenceAtTheStartOfB() {
        // A ya calla al arrancar el enlace y B empieza con 600 ms callados: B entra al principio del enlace y se salta su silencio.
        val (bridge, spec) = render(soundsUntilMs = 178_600L, bSilentUntilMs = 10_600L)
        val silence = longestSilenceMs(bridge, spec)
        assertTrue("aire muerto en el enlace: $silence ms", silence <= 300L)
    }

    @Test
    fun aTailThirtyDecibelsBelowTheMusicCountsAsSilenceToo() {
        // Como en WACHA: la cola de A y el silencio de antes del golpe de B no son mudos (−34 dBFS aquí), pero suenan 30 dB
        // por debajo de la música (−4 dBFS). Para el oído es aire muerto igual: B entra 500 ms antes, como si callaran.
        val (bridge, spec) = render(soundsUntilMs = 179_000L, bSilentUntilMs = 10_450L, quiet = 0.9f * 0.0316f, loud = 0.9f)
        assertEquals(13_500.0, bridge.handoffBTrackMs.toDouble(), 25.0)
        val silence = longestSilenceMs(bridge, spec, floorDb = -28.0)
        assertTrue("aire casi muerto en el enlace: $silence ms", silence <= 300L)
    }

    @Test
    fun anEnlaceWithoutSilenceStaysAsItWas() {
        val (bridge, spec) = render(soundsUntilMs = 181_000L, bSilentUntilMs = 10_000L)
        assertEquals(13_000L, bridge.handoffBTrackMs)
        assertEquals(0L, longestSilenceMs(bridge, spec))
        // A hasta el final de su parte seca; B desde los 650 ms del enlace.
        val at = { ms: Long -> bridge.stereoPcm[(((bridge.preRollMs + ms) * sr / 1000).toInt()) * 2] }
        var peakBefore = 0f
        for (ms in 600L until 640L) peakBefore = maxOf(peakBefore, kotlin.math.abs(at(ms)))
        assertTrue("A sigue sonando antes de B: $peakBefore", peakBefore > 0.2f)
    }
}
