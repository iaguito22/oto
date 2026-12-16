package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

/** Flojas de la ronda 55 (15/12) con causa medible. */
class DjRound55Test {
    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 6, 15, 16, 0, 0, 0, utc).toInstant().toEpochMilli()

    private fun metrics(id: String, bpm: Double, firstBeatMs: Long = 0L, kick: Double = 0.7, durMs: Long = 200_000L): AudioMetrics {
        val beat = 60_000.0 / bpm
        val beats = generateSequence(firstBeatMs.toDouble()) { it + beat }.takeWhile { it < durMs }.map { it.toLong() }.toList()
        val downs = beats.filterIndexed { i, _ -> i % 4 == 0 }
        val bars = downs.zipWithNext { s, e ->
            BarFeature(
                startMs = s, endMs = e, localBpm = bpm, lufs = -11.0, lowRms = 0.40, midRms = 0.35, highRms = 0.20,
                kickSteady = 0.8, drumEnergy = 0.65, harshness = 0.28, vocalRatio = 0.2, kickOnBeat = kick,
            )
        }
        return AudioMetrics(
            trackId = id, bpm = bpm, bpmConfidence = 0.95, integratedLufs = -11.0, rmsDb = -11.0, camelot = "8A",
            keyConfidence = 0.85, beatStrength = 0.6, firstSoundMs = 0L, lastSoundMs = durMs - 400L, durationMs = durMs,
            analyzedMs = durMs, analyzedAt = now, beatGrid = beats, downbeats = downs, bars = bars,
        )
    }

    @Test
    fun theRenderTrustsTheGridWhenBEntersJustBeforeItsFirstBeat() {
        // Una Nota → El Efecto: A sale en un pulso suyo y B entra en 0 ms, con su primer pulso a 30 ms (la entrada no va al
        // pulso para no pisar la primera palabra de B). Sin ventana, el render buscaba la fase por el bombo de una intro casi
        // sin él y desplazó B 416 ms: más de medio pulso, a contratiempo.
        val a = metrics("a", 90.0)
        val b = metrics("b", 168.0, firstBeatMs = 30L)
        val beatA = 60_000.0 / 90.0
        val start = (213 * beatA).toLong() // un pulso de A
        val spec = DjBridgeSpec(
            style = DjBridgeStyle.ClubMashup, preRollStartMs = start - 4_000L, cueOutStartMs = start, cueOutEndMs = start + 28_000L,
            entryInMs = 0L, dryBResumeMs = 30_000L, preRollMs = 4_000L, postRollMs = 3_000L, transitionDurationMs = 28_000L,
            bpmA = 90.0, bpmB = 84.0, tempoMatchRatio = 90.0 / 84.0,
        )
        val w = DjBridgePlanner.gridPhaseWindowMs(spec, a, b)
        assertNotNull("sin ventana: el render busca a ciegas", w)
        assertTrue("la ventana $w no deja llevar B a su pulso (+30 ms)", 30L in w!!)
        assertFalse("la ventana $w deja el contratiempo de la ronda 55", 416L in w)
        assertTrue("ventana $w demasiado ancha", w.last - w.first <= 140L)
    }

    @Test
    fun afterASongWithLittleKickTheNextIsStillCloseInTempo() = runBlocking {
        // Alone, Pt. II (bombo en menos del 40 % de los compases) → Solitude (176 frente a 138 BPM): sin bombo en A el
        // selector dejaba de mirar el tempo, y el puente acabó en «enlace al final».
        val songs = (0..4).map { Heard("seed-$it", "Semilla $it", "Semilla", null, "semilla") } +
            (1..5).map { Heard("lejos-$it", "Lejos $it", "Lejos", null, "lejos") } +
            (1..5).map { Heard("cerca-$it", "Cerca $it", "Cerca", null, "cerca") }
        val cache = AudioAnalysisCache(file = null).apply {
            (0..4).forEach { put(metrics("seed-$it", 176.0, kick = 0.0)) }
            (1..5).forEach { put(metrics("lejos-$it", 138.0)) }
            (1..5).forEach { put(metrics("cerca-$it", 88.0)) }
        }
        val profile = Profile(listOf(LocalPlaylist("todo", "Todo", songs)), emptyList(), emptyList(), emptyList(), now, utc)
        for (mode in listOf(DjMode.Normal, DjMode.Club)) {
            val picks = (0 until 30).mapNotNull { s ->
                val dj = Dj(profile, object : Catalog {
                    override suspend fun artist(id: String): ArtistInfo? = null
                    override suspend fun songs(info: ArtistInfo): List<Track> = emptyList()
                    override suspend fun radio(id: String): List<Track> = emptyList()
                    override suspend fun find(name: String): String? = null
                }, Memory(null), this, Random(s), mode = mode, analysisCache = cache)
                dj.startFrom(Track("seed-0", "Semilla 0", listOf("Semilla"), listOf("semilla")))
                dj.next()
            }
            assertTrue("$mode: sin elecciones", picks.isNotEmpty())
            assertEquals("$mode: lejos en tempo habiendo otras cerca", 0, picks.count { it.id.startsWith("lejos-") })
        }
    }
}
