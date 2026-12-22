package io.github.iaguito22.oto.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class VibeCompatibilityTest {
    private fun makeTrack(
        id: String,
        bpm: Double,
        lufs: Double,
        drum: Double,
        kick: Double,
        harsh: Double,
        lowRms: Double,
        highRms: Double,
        vocal: Double = 0.35,
    ): AudioMetrics {
        val bars = (0 until 24).map { i ->
            BarFeature(
                startMs = i * 2_000L,
                endMs = (i + 1) * 2_000L,
                lufs = lufs,
                lowRms = lowRms,
                midRms = 0.25,
                highRms = highRms,
                drumEnergy = drum,
                kickOnBeat = kick,
                harshness = harsh,
                vocalRatio = vocal,
                vocalPresence = vocal,
            )
        }
        return AudioMetrics(
            trackId = id,
            bpm = bpm,
            bpmConfidence = 0.85,
            integratedLufs = lufs,
            durationMs = 48_000L,
            analyzedMs = 48_000L,
            bars = bars,
        )
    }

    @Test
    fun vibeCompatibilitySeparatesIncompatibleStylesAndGroupsSimilarOnes() {
        val synthPopA = makeTrack("a", 124.0, -11.8, drum = 0.58, kick = 0.65, harsh = 0.28, lowRms = 0.35, highRms = 0.25)
        val synthPopB = makeTrack("b", 120.0, -12.4, drum = 0.55, kick = 0.62, harsh = 0.31, lowRms = 0.34, highRms = 0.27)
        val acousticBallad = makeTrack("c", 122.0, -19.5, drum = 0.08, kick = 0.05, harsh = 0.12, lowRms = 0.20, highRms = 0.08)
        val salsa = makeTrack("d", 120.0, -11.5, drum = 0.60, kick = 0.50, harsh = 0.72, lowRms = 0.12, highRms = 0.75)

        val good = VibeCompatibility.evaluate(synthPopA, synthPopB)
        assertTrue("dos synth-pop parecidos deben ser compatibles ($good)", good.isCompatible)
        assertTrue(good.score >= 0.78)

        val balladMismatch = VibeCompatibility.evaluate(synthPopA, acousticBallad)
        assertFalse("balada acústica y synth-pop no deben ir juntos ($balladMismatch)", balladMismatch.isCompatible)

        val genreMismatch = VibeCompatibility.evaluate(synthPopA, salsa, genreA = "Indie", genreB = "Salsa")
        assertFalse("géneros distintos conocidos nunca son compatibles ($genreMismatch)", genreMismatch.isCompatible)
        assertTrue(genreMismatch.score < 0.45)

        val sameGenre = VibeCompatibility.evaluate(synthPopA, synthPopB, genreA = "Indie", genreB = "Indie")
        assertTrue(sameGenre.isCompatible)
        assertTrue(sameGenre.score > good.score - 0.01)
    }

    @Test
    fun radioTempoOrderPrefersVibeCompatibleOverOffVibeBpmMatch() {
        val fits = DjTempoMatch.TempoVerdict(DjTempoMatch.TempoFit.Fits, 120.0, 120.0, 0.0)
        val far = DjTempoMatch.TempoVerdict(DjTempoMatch.TempoFit.TempoFar, 120.0, 150.0, 25.0)
        val compatibleFar = RadioTempoOrder.rankOf(far, harmony = 0.7, vibeCompatible = true)
        val offVibeFits = RadioTempoOrder.rankOf(fits, harmony = 0.9, vibeCompatible = false)
        assertTrue("no adelantar un tema fuera de vibe solo por BPM", compatibleFar < offVibeFits)
    }

    @Test
    fun phaseLockedStemStretchPreservesExactMixSum() {
        val sr = 48_000
        val frames = sr * 2
        val vocals = FloatArray(frames * 2) { i ->
            val f = i / 2
            (0.35 * sin(2.0 * PI * 440.0 * f / sr)).toFloat()
        }
        val inst = FloatArray(frames * 2) { i ->
            val f = i / 2
            (0.45 * sin(2.0 * PI * 110.0 * f / sr) + 0.15 * sin(2.0 * PI * 880.0 * f / sr)).toFloat()
        }
        val mix = FloatArray(frames * 2) { i -> vocals[i] + inst[i] }
        val speed = FloatArray(frames) { 1.05f }

        val (sMix, sVoc, sInst) = DjTimeStretch.timeStretchStemsStereo(mix, vocals, inst, sr, speed)
        assertEquals(sMix.size, sVoc.size)
        assertEquals(sMix.size, sInst.size)
        var maxDiff = 0f
        for (i in sMix.indices) {
            val d = abs((sVoc[i] + sInst[i]) - sMix[i])
            if (d > maxDiff) maxDiff = d
        }
        assertTrue("vocals + instrumental debe sumar exactamente igual que mix (maxDiff=$maxDiff)", maxDiff < 1e-5f)
    }

    @Test
    fun glueCompressorReturnsSmoothlyToUnityAtEdges() {
        val sr = 48_000
        val frames = sr * 2
        val loud = FloatArray(frames * 2) { 0.95f }
        val glued = DjEffects.glueCompressStereo(loud, sr, thresholdDb = -2.5, ratio = 1.6, edgeFadeMs = 320.0)
        // En el último sample debe estar a ganancia unitaria exacta (sin escalón al empalmar con el tramo seco).
        val lastDiff = abs(glued[glued.lastIndex] - loud[loud.lastIndex])
        assertTrue("el final del bloque glued debe volver a ganancia unitaria (diff=$lastDiff)", lastDiff < 1e-4f)
    }

    @Test
    fun wsolaSlowdownNeverLeavesSilenceHoleAtTail() {
        val sr = 48_000
        // Reproduce el caso real de B1/B3: ralentizar ligeramente (~0.975x) durante 12 s + glide a 1.0x.
        val frames = sr * 12
        val sig = FloatArray(frames * 2) { idx ->
            val f = idx / 2
            (0.45 * sin(2.0 * PI * 220.0 * f / sr) + 0.25 * sin(2.0 * PI * 330.0 * f / sr)).toFloat()
        }
        val speed = FloatArray(frames) { f ->
            if (f < sr * 9) 0.975f
            else if (f < sr * 11) (0.975f + 0.025f * (f - sr * 9) / (sr * 2f))
            else 1.0f
        }
        val stretched = DjTimeStretch.timeStretchStereo(sig, sr, speed)
        val outFrames = stretched.size / 2
        // Comprobar cada ventana de 20 ms de principio a fin: jamás debe haber un hueco de silencio (RMS < 0.05).
        val win = sr / 50
        var minRms = Double.MAX_VALUE
        var minAtMs = 0.0
        var k = 0
        while (k + win <= outFrames) {
            var e = 0.0
            for (j in k until k + win) {
                val l = stretched[j * 2].toDouble()
                val r = stretched[j * 2 + 1].toDouble()
                e += l * l + r * r
            }
            val rms = kotlin.math.sqrt(e / (2.0 * win))
            if (rms < minRms) {
                minRms = rms
                minAtMs = k * 1000.0 / sr
            }
            k += win
        }
        assertTrue("WSOLA no debe dejar huecos de silencio (minRms=$minRms en ${minAtMs}ms)", minRms > 0.15)

        // Idem para timeStretchStemsStereo con slowdown.
        val (sMix, sVoc, sInst) = DjTimeStretch.timeStretchStemsStereo(sig, sig, FloatArray(sig.size), sr, speed)
        var tailEnergy = 0.0
        val tailStart = (sMix.size / 2 - sr / 10).coerceAtLeast(0)
        for (j in tailStart until sMix.size / 2) {
            tailEnergy += sMix[j * 2] * sMix[j * 2] + sMix[j * 2 + 1] * sMix[j * 2 + 1]
        }
        val tailRms = kotlin.math.sqrt(tailEnergy / (2.0 * (sMix.size / 2 - tailStart)))
        assertTrue("timeStretchStemsStereo no debe dejar silencio en la cola (tailRms=$tailRms)", tailRms > 0.15)
        assertEquals(sMix.size, sVoc.size)
        assertEquals(sMix.size, sInst.size)
    }
}
