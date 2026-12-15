package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mashups con tonos que chocan. En las escuchas del 11 al 13/12, los mashups (la voz de una sobre la instrumental de la
 * otra) con los tonos a 4 pasos en la rueda Camelot sacaron 2,5 de media (17 votos), frente a 3,9 con el mismo tono; a
 * esa distancia, los demás estilos sacaron 3,2. Notas de Iago: «la letra de A no pega con el beat de B» (Sweater Weather
 * → Let It Happen), «mala sincronización, la letra de Animals queda mal con la instrumental de Pitbull» (GME → Animals).
 * Excepción: B trae su propia subida y su drop dentro del cruce, y A suelta su instrumental de golpe con él (La Favorita →
 * Feel This Moment, el 5 de Iago, con los tonos a 6 pasos).
 */
class KeyClashMashTest {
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

    private fun metrics(id: String, bpm: Double, vocal: Double, camelot: String, keyConf: Double = 0.6) = AudioMetrics(
        trackId = id, bpm = bpm, bpmConfidence = 0.90, beatPhaseMs = 0L, downbeatPhaseMs = 0L, rmsDb = -10.5,
        integratedLufs = -10.5, keyName = camelot, camelot = camelot, keyConfidence = keyConf, beatStrength = 0.78,
        firstSoundMs = 100L, lastSoundMs = 200_000L - 400L, outroStartMs = 200_000L - 24_000L, durationMs = 200_000L,
        beatGrid = listOf(0L, 40_000L, 80_000L, 120_000L, 160_000L), analyzedMs = 200_000L, bars = bars(200_000L, bpm, vocal),
        analysisVersion = AudioMetrics.VERSION,
    )

    private fun plan(a: AudioMetrics, b: AudioMetrics, mode: DjMode) = DjBridgePlanner.plan(
        outgoingDurationMs = 200_000L, incomingDurationMs = 200_000L, configuredFadeMs = 14_000L,
        outgoingAudio = a, incomingAudio = b, djMode = mode, isDjSession = true, stemsAvailable = true,
    )

    @Test
    fun noMashupWhenTheKeysAreFourStepsApart() {
        // En DJ Club (con estas dos canciones, el DJ normal ya elige un cuadre largo con el mismo tono).
        for (mode in listOf(DjMode.Club)) {
            // Mismo tono: mashup.
            val same = plan(metrics("a", 124.0, 0.55, "3A"), metrics("b", 126.0, 0.45, "3A"), mode)
            assertEquals("$mode, mismo tono: ${same.reason}", DjBridgeStyle.ClubMashup, same.style)
            // A 4 pasos (3A → 7A), con las dos tonalidades fiables: otro estilo.
            val clash = plan(metrics("a", 124.0, 0.55, "3A"), metrics("b", 126.0, 0.45, "7A"), mode)
            assertNotEquals("$mode, 3A → 7A: ${clash.reason}", DjBridgeStyle.ClubMashup, clash.style)
            // Con tonalidades dudosas no se sabe si chocan: se queda el mashup.
            val unsure = plan(metrics("a", 124.0, 0.55, "3A", 0.25), metrics("b", 126.0, 0.45, "7A", 0.25), mode)
            assertEquals("$mode, tonos dudosos: ${unsure.reason}", DjBridgeStyle.ClubMashup, unsure.style)
        }
    }

    @Test
    fun aKeyClashIsFourStepsOrMoreWithReliableKeysAndNoDropOfBInTheMix() {
        val a = metrics("a", 124.0, 0.55, "3A")
        fun clash(camelot: String, drops: List<BuildupDrop> = emptyList(), conf: Double = 0.6) =
            DjBridgePlanner.keyClashMash(a, metrics("b", 126.0, 0.45, camelot, conf), drops, 10_000L, 20_000L)
        assertFalse("3A → 4A", clash("4A"))
        assertFalse("3A → 6A (3 pasos)", clash("6A"))
        assertTrue("3A → 7A (4 pasos)", clash("7A"))
        assertTrue("3A → 11B (6 pasos)", clash("11B"))
        assertFalse("tonalidad dudosa", clash("7A", conf = 0.30))
        // B trae su subida y su drop dentro del cruce (de 10 a 30 s): como La Favorita → Feel This Moment, vale.
        assertFalse("con el drop de B", clash("7A", listOf(BuildupDrop(14_000L, 22_000L, 22_000L, 0.8, false))))
        // Un drop flojo, uno que ya ha pasado al entrar o uno que llega después del cruce no cuentan.
        assertTrue("drop flojo", clash("7A", listOf(BuildupDrop(14_000L, 22_000L, 22_000L, 0.3, false))))
        assertTrue("drop pasado", clash("7A", listOf(BuildupDrop(2_000L, 8_000L, 8_000L, 0.8, false))))
        assertTrue("drop tras el cruce", clash("7A", listOf(BuildupDrop(26_000L, 34_000L, 34_000L, 0.8, false))))
    }
}
