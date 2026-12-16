package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.StemTiming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class StemEarlyPrefetchAndFallbackTest {

    @Test
    fun earlyPrefetchStartsImmediatelyWhenSlot01IsLocked() {
        // Faltan 180 s para el pre-roll; sin bloquear slot 01 no arrancaría todavía (lead ≈ 88 s).
        assertFalse(
            StemTiming.shouldStartEarlyPrefetch(
                leftToPreRollMs = 180_000L,
                armLeadMs = 35_000L,
                estimateMs = 30_000L,
                maxLeadMs = 150_000L,
                slot01Locked = false,
            ),
        )
        // En cuanto el slot 01 queda bloqueado, arranca de inmediato en segundo plano.
        assertTrue(
            StemTiming.shouldStartEarlyPrefetch(
                leftToPreRollMs = 180_000L,
                armLeadMs = 35_000L,
                estimateMs = 30_000L,
                maxLeadMs = 150_000L,
                slot01Locked = true,
            ),
        )
        // Si ya entramos en la ventana de armado directo (<= armLeadMs), no lanza prefetch aparte.
        assertFalse(
            StemTiming.shouldStartEarlyPrefetch(
                leftToPreRollMs = 30_000L,
                armLeadMs = 35_000L,
                estimateMs = 30_000L,
                maxLeadMs = 150_000L,
                slot01Locked = true,
            ),
        )
    }

    @Test
    fun withoutStemsMatchingTempoPrefersBeatMatchEqOverFlatFade() {
        fun metrics(id: String, bpm: Double, durMs: Long, vocalIn: Double): AudioMetrics {
            val beatMs = 60_000.0 / bpm
            val barMs = (beatMs * 4.0).toLong()
            val barCount = (durMs / barMs).toInt()
            val bars = (0 until barCount).map { i ->
                val start = i * barMs
                val voc = if (i < 6) vocalIn else 0.08
                BarFeature(
                    startMs = start,
                    endMs = start + barMs,
                    localBpm = bpm,
                    lufs = -10.5,
                    lowRms = 0.48,
                    midRms = 0.30,
                    highRms = 0.18,
                    kickSteady = 0.88,
                    drumEnergy = 0.76,
                    harshness = 0.14,
                    vocalRatio = voc,
                    kickOnBeat = 0.90,
                    vocalPresence = voc,
                )
            }
            val grid = (0 until barCount * 4).map { i -> (i * beatMs).toLong() }
            return AudioMetrics(
                trackId = id,
                bpm = bpm,
                bpmConfidence = 0.94,
                beatPhaseMs = 0L,
                downbeatPhaseMs = 0L,
                rmsDb = -10.5,
                integratedLufs = -10.5,
                keyName = "A min",
                camelot = "8A",
                keyConfidence = 0.86,
                beatStrength = 0.78,
                firstSoundMs = 200L,
                lastSoundMs = durMs - 400L,
                outroStartMs = durMs - 10_000L,
                durationMs = durMs,
                beatGrid = grid,
                analyzedMs = durMs,
                bars = bars,
            )
        }

        val audioA = metrics(id = "trackA", bpm = 124.0, durMs = 180_000L, vocalIn = 0.12)
        val audioB = metrics(id = "trackB", bpm = 126.0, durMs = 180_000L, vocalIn = 0.55)

        val spec = DjBridgePlanner.plan(
            outgoingDurationMs = 180_000L,
            incomingDurationMs = 180_000L,
            configuredFadeMs = 8_000L,
            outgoingAudio = audioA,
            incomingAudio = audioB,
            autoLength = true,
            djMode = DjMode.Club,
            isDjSession = true,
            incomingFromStart = false,
            stemsAvailable = false,
        )

        assertNotNull("Debe generar un plan de puente", spec)
        assertEquals(
            "Sin stems y con tempo cuadrable debe elegir BeatMatchLongMix (beatmatch+EQ) antes que fundido plano",
            DjBridgeStyle.BeatMatchLongMix,
            spec.style,
        )
        assertNotEquals(DjBridgeStyle.SmartFade, spec.style)
        assertNotEquals(DjBridgeStyle.WashOutFade, spec.style)
        assertTrue("Debe ajustar tempo para cuadrar BPM", spec.tempoMatchRatio in 0.90..1.10)
        assertTrue("Debe incluir bass swap en compás", spec.bassSwapFrac in 0.10f..0.75f)
    }

    @Test
    fun clubMashupWithoutStemsDegradesCleanlyToBeatMatchEqRender() {
        val sr = 48_000
        val durSec = 24
        val sliceA = FloatArray(sr * durSec * 2) { i ->
            val t = (i / 2).toDouble() / sr
            (0.25 * sin(2.0 * PI * 110.0 * t) + 0.12 * sin(2.0 * PI * 440.0 * t)).toFloat()
        }
        val sliceB = FloatArray(sr * durSec * 2) { i ->
            val t = (i / 2).toDouble() / sr
            (0.25 * sin(2.0 * PI * 90.0 * t) + 0.12 * sin(2.0 * PI * 550.0 * t)).toFloat()
        }
        val spec = DjBridgeSpec(
            style = DjBridgeStyle.ClubMashup,
            preRollStartMs = 1_000L,
            cueOutStartMs = 4_000L,
            cueOutEndMs = 14_000L,
            entryInMs = 3_000L,
            transitionDurationMs = 10_000L,
            dryBResumeMs = 14_000L,
            tempoMatchRatio = 1.016,
            outgoingTempoRatio = 1.0,
            bpmA = 124.0,
            bpmB = 126.0,
            beatAligned = true,
            bassSwapFrac = 0.24f,
            useStems = true,
            stemRole = StemTransitionRole.MashupVocalsAOnB,
            reason = "Mashup Club degradado sin stems",
        )

        val rendered = DjBridgeRenderer.renderSliceBridge(
            spec = spec,
            sliceA = sliceA,
            sliceAOriginMs = 0L,
            sliceB = sliceB,
            sliceBOriginMs = 0L,
            gainA = 1f,
            gainB = 1f,
            stemsA = null,
            stemsB = null,
        )

        assertTrue("El puente degradado debe tener muestras", rendered.stereoPcm.isNotEmpty())
        var maxAbs = 0f
        for (s in rendered.stereoPcm) {
            assertTrue("No debe haber NaN/Inf en la degradación sin stems", s.isFinite())
            val a = abs(s)
            if (a > maxAbs) maxAbs = a
        }
        assertTrue("La señal degradada no puede ser silencio (max=$maxAbs)", maxAbs > 0.05f)
        assertTrue("La señal degradada no puede recortar (max=$maxAbs)", maxAbs <= 1.0f)
    }
}
