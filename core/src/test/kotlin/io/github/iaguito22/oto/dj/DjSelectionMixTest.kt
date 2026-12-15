package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

/**
 * Fase 2 del DJ (votos R45–R52 de Iago: con el tempo dentro, el 81 % de las mezclas sacan 4 o más; lejos, el 24 %):
 * si en la tanda hay un artista igual de plausible con algo que se cuadra, la siguiente sale de ahí y no de uno que
 * solo tiene canciones lejanas.
 */
class DjSelectionMixTest {
    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 6, 15, 16, 0, 0, 0, utc).toInstant().toEpochMilli()

    private val noCatalog = object : Catalog {
        override suspend fun artist(id: String): ArtistInfo? = null
        override suspend fun songs(info: ArtistInfo): List<Track> = emptyList()
        override suspend fun radio(id: String): List<Track> = emptyList()
        override suspend fun find(name: String): String? = null
    }

    private val bpmOf = (1..6).associate { "far-$it" to 140.0 } + (1..6).associate { "fit-$it" to 100.0 } +
        (1..6).associate { "seed-$it" to 140.0 } + mapOf("seed-0" to 100.0)

    private fun lists() = listOf(
        LocalPlaylist(
            "todo",
            "Todo",
            (0..6).map { Heard("seed-$it", "Semilla $it", "Semilla", null, "semilla") } +
                (1..6).map { Heard("far-$it", "Lejos $it", "Lejos", null, "lejos") } +
                (1..6).map { Heard("fit-$it", "Cuadra $it", "Cuadra", null, "cuadra") },
        ),
    )

    private fun metrics(
        id: String,
        bpm: Double,
        camelot: String = "8A",
        keyConf: Double = 0.85,
        introKick: Double = 0.6,
        steadyIntro: Boolean = true,
        harshness: Double = 0.28,
        lowRms: Double = 0.40,
        midRms: Double = 0.35,
        highRms: Double = 0.20,
        drumEnergy: Double = 0.65,
        lufs: Double = -11.0,
    ): AudioMetrics {
        val beat = 60_000.0 / bpm
        val barMs = (4 * beat).toLong()
        var t = 0L
        val bars = (0 until 24).map { i ->
            val dur = if (!steadyIntro && i < 3) (barMs * 1.30).toLong() else barMs
            val s = t
            t += dur
            BarFeature(
                startMs = s,
                endMs = t,
                lufs = lufs,
                lowRms = lowRms,
                midRms = midRms,
                highRms = highRms,
                drumEnergy = drumEnergy,
                harshness = harshness,
                kickOnBeat = if (i < 4) introKick else 0.7,
            )
        }
        return AudioMetrics(
            trackId = id,
            bpm = bpm,
            bpmConfidence = 0.9,
            integratedLufs = lufs,
            camelot = camelot,
            keyConfidence = keyConf,
            beatStrength = 0.6,
            firstSoundMs = 100L,
            durationMs = 200_000L,
            analyzedMs = 200_000L,
            analyzedAt = now,
            beatGrid = (0 until 12).map { it * 8_000L },
            bars = bars,
        )
    }

    private fun firstMixAfterSeed(mode: DjMode, seed: Int): Track? = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        bpmOf.forEach { (id, bpm) -> cache.put(metrics(id, bpm)) }
        val profile = Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc)
        val dj = Dj(profile, noCatalog, Memory(null), this, Random(seed), mode = mode, analysisCache = cache)
        val start = Track("seed-0", "Semilla 0", listOf("Semilla"), listOf("semilla"))
        dj.startFrom(start)
        dj.next()
    }

    @Test
    fun theNextSongComesFromAnArtistThatCanBeMixedOnTempo() {
        for (mode in listOf(DjMode.Normal, DjMode.Adhd, DjMode.Club)) {
            val far = (0 until 40).mapNotNull { firstMixAfterSeed(mode, it) }.count { bpmOf[it.id] != 100.0 }
            assertEquals("$mode: siguientes lejanas en tempo habiendo artistas a tempo", 0, far)
        }
    }

    @Test
    fun avoidsCamelotKeyClashWhenHarmonicTempoMatchExists() = runBlocking {
        val pl = listOf(
            LocalPlaylist(
                "todo",
                "Todo",
                (0..4).map { Heard("seed-$it", "Semilla $it", "Semilla", null, "semilla") } +
                    (1..5).map { Heard("clash-$it", "Choque $it", "Choque", null, "choque") } +
                    (1..5).map { Heard("harm-$it", "Armonia $it", "Armonia", null, "armonia") },
            ),
        )
        val cache = AudioAnalysisCache(file = null).apply {
            (0..4).forEach { put(metrics("seed-$it", 100.0, camelot = "8A")) }
            (1..5).forEach { put(metrics("clash-$it", 100.0, camelot = "2A")) }
            (1..5).forEach { put(metrics("harm-$it", 100.0, camelot = "9A")) }
        }
        val profile = Profile(pl, emptyList(), emptyList(), emptyList(), now, utc)
        val start = Track("seed-0", "Semilla 0", listOf("Semilla"), listOf("semilla"))
        for (mode in listOf(DjMode.Normal, DjMode.Adhd, DjMode.Club)) {
            val clashes = (0 until 30).mapNotNull { s ->
                val dj = Dj(profile, noCatalog, Memory(null), this, Random(s), mode = mode, analysisCache = cache)
                dj.startFrom(start)
                dj.next()
            }.count { it.id.startsWith("clash-") }
            assertEquals("$mode: eligió choque Camelot habiendo pareja armónica", 0, clashes)
        }
    }

    @Test
    fun prefersTightTempoStretchOverEdgeStretch() = runBlocking {
        val pl = listOf(
            LocalPlaylist(
                "todo",
                "Todo",
                (0..4).map { Heard("seed-$it", "Semilla $it", "Semilla", null, "semilla") } +
                    (1..5).map { Heard("edge-$it", "Borde $it", "Borde", null, "borde") } +
                    (1..5).map { Heard("tight-$it", "Cerca $it", "Cerca", null, "cerca") },
            ),
        )
        val cache = AudioAnalysisCache(file = null).apply {
            (0..4).forEach { put(metrics("seed-$it", 100.0, camelot = "8A")) }
            (1..5).forEach { put(metrics("edge-$it", 109.5, camelot = "8A")) }
            (1..5).forEach { put(metrics("tight-$it", 102.0, camelot = "8A")) }
        }
        val profile = Profile(pl, emptyList(), emptyList(), emptyList(), now, utc)
        val start = Track("seed-0", "Semilla 0", listOf("Semilla"), listOf("semilla"))
        for (mode in listOf(DjMode.Normal, DjMode.Adhd, DjMode.Club)) {
            val edges = (0 until 30).mapNotNull { s ->
                val dj = Dj(profile, noCatalog, Memory(null), this, Random(s), mode = mode, analysisCache = cache)
                dj.startFrom(start)
                dj.next()
            }.count { it.id.startsWith("edge-") }
            assertEquals("$mode: eligió estiramiento límite (9,5 %) habiendo pareja a 2 %", 0, edges)
        }
    }

    @Test
    fun clubModePrefersSteadyIntroGridAndDoesNotRejectCalmIntroAsNoKick() = runBlocking {
        val pl = listOf(
            LocalPlaylist(
                "todo",
                "Todo",
                (0..4).map { Heard("seed-$it", "Semilla $it", "Semilla", null, "semilla") } +
                    (1..5).map { Heard("unsteady-$it", "Inestable $it", "Inestable", null, "inestable") } +
                    (1..5).map { Heard("calm-$it", "IntroSuave $it", "IntroSuave", null, "introsuave") },
            ),
        )
        val cache = AudioAnalysisCache(file = null).apply {
            (0..4).forEach { put(metrics("seed-$it", 124.0, camelot = "8A")) }
            (1..5).forEach { put(metrics("unsteady-$it", 124.0, camelot = "8A", introKick = 0.8, steadyIntro = false)) }
            (1..5).forEach { put(metrics("calm-$it", 124.0, camelot = "8A", introKick = 0.0, steadyIntro = true)) }
        }
        val profile = Profile(pl, emptyList(), emptyList(), emptyList(), now, utc)
        val start = Track("seed-0", "Semilla 0", listOf("Semilla"), listOf("semilla"))
        val bad = (0 until 30).mapNotNull { s ->
            val dj = Dj(profile, noCatalog, Memory(null), this, Random(s), mode = DjMode.Club, analysisCache = cache)
            dj.startFrom(start)
            dj.next()
        }.count { it.id.startsWith("unsteady-") }
        assertEquals("Club: eligió intro inestable o rechazó intro calmada armónica", 0, bad)
    }

    @Test
    fun fallsBackToCompatibleLibraryArtistInsteadOfTempoFar() = runBlocking {
        val pl = listOf(
            LocalPlaylist(
                "tanda1",
                "Tanda 1",
                (0..3).map { Heard("seed-$it", "Semilla $it", "Semilla", null, "semilla") } +
                    (1..4).map { Heard("far-$it", "Lejos $it", "Lejos", null, "lejos") },
            ),
            LocalPlaylist(
                "tanda2",
                "Tanda 2",
                (1..4).map { Heard("ext-$it", "Puente $it", "Puente", null, "puente") },
            ),
        )
        val cache = AudioAnalysisCache(file = null).apply {
            (0..3).forEach { put(metrics("seed-$it", 100.0, camelot = "8A")) }
            (1..4).forEach { put(metrics("far-$it", 140.0, camelot = "8A")) }
            (1..4).forEach { put(metrics("ext-$it", 101.0, camelot = "8A")) }
        }
        val profile = Profile(pl, emptyList(), emptyList(), emptyList(), now, utc)
        val start = Track("seed-0", "Semilla 0", listOf("Semilla"), listOf("semilla"))
        for (mode in listOf(DjMode.Normal, DjMode.Adhd, DjMode.Club)) {
            val fars = (0 until 20).mapNotNull { s ->
                val dj = Dj(profile, noCatalog, Memory(null), this, Random(s), mode = mode, analysisCache = cache, genreOf = { "Pop" })
                dj.startFrom(start)
                dj.next()
            }.count { it.id.startsWith("far-") }
            assertEquals("$mode: cayó en TempoFar teniendo un artista compatible del mismo género en biblioteca", 0, fars)
        }
    }

    @Test
    fun holdsActiveGenreAcrossUnlabeledSongsWithoutBuyingTempoInAnotherGenre() = runBlocking {
        // Semilla «Urbano latino». Hay una canción sin etiqueta de género (100 BPM) y otra de «Rock» (100 BPM) en biblioteca.
        // El DJ nunca debe cruzar a «Rock» pasando por la canción sin género ni para cuadrar el tempo.
        val pl = listOf(
            LocalPlaylist(
                "todo",
                "Todo",
                (0..3).map { Heard("urb-$it", "Urbano $it", "UrbanoA", null, "urbanoa") } +
                    (1..4).map { Heard("urb2-$it", "Urbano Dos $it", "UrbanoB", null, "urbanob") } +
                    (1..3).map { Heard("unk-$it", "SinGenero $it", "Mixto", null, "mixto") } +
                    (1..4).map { Heard("rock-$it", "Rock $it", "Rockero", null, "rockero") },
            ),
        )
        val cache = AudioAnalysisCache(file = null).apply {
            (0..3).forEach { put(metrics("urb-$it", 100.0, camelot = "8A")) }
            // UrbanoB está a 103 BPM (encaja); Rockero está a 100 BPM exacto; Mixto no tiene género y está a 100 BPM.
            (1..4).forEach { put(metrics("urb2-$it", 103.0, camelot = "8A")) }
            (1..3).forEach { put(metrics("unk-$it", 100.0, camelot = "8A")) }
            (1..4).forEach { put(metrics("rock-$it", 100.0, camelot = "8A")) }
        }
        val genreOf: (Track) -> String? = { t ->
            when {
                t.id.startsWith("urb") -> "Urbano latino"
                t.id.startsWith("rock") -> "Rock"
                else -> null
            }
        }
        val profile = Profile(pl, emptyList(), emptyList(), emptyList(), now, utc)
        val start = Track("urb-0", "Urbano 0", listOf("UrbanoA"), listOf("urbanoa"))
        for (mode in listOf(DjMode.Normal, DjMode.Adhd, DjMode.Club)) {
            var rockJumps = 0
            for (s in 0 until 20) {
                val dj = Dj(profile, noCatalog, Memory(null), this, Random(s), mode = mode, analysisCache = cache, genreOf = genreOf)
                dj.startFrom(start)
                repeat(5) {
                    val nxt = dj.next() ?: return@repeat
                    if (nxt.id.startsWith("rock-")) rockJumps++
                }
            }
            assertEquals("$mode: saltó a Rock desde una tanda Urbano latino sin pulsar cambiar mood", 0, rockJumps)
        }
    }

    @Test
    fun withoutGenresStaysInAcousticMoodInsteadOfJumpingToHarshTimbre() = runBlocking {
        // Sin etiquetas de género (como canciones nuevas): la semilla es cálida/subgrave (100 BPM).
        // «Suave» tiene timbre y balance muy parecidos (102 BPM); «Aspero» es muy brillante/áspero aunque vaya a 100 BPM exactos.
        val pl = listOf(
            LocalPlaylist(
                "todo",
                "Todo",
                (0..3).map { Heard("seed-$it", "Semilla $it", "Semilla", null, "semilla") } +
                    (1..5).map { Heard("warm-$it", "Suave $it", "Suave", null, "suave") } +
                    (1..5).map { Heard("harsh-$it", "Aspero $it", "Aspero", null, "aspero") },
            ),
        )
        val cache = AudioAnalysisCache(file = null).apply {
            (0..3).forEach { put(metrics("seed-$it", 100.0, camelot = "8A", harshness = 0.20, lowRms = 0.48, midRms = 0.34, highRms = 0.14, drumEnergy = 0.62, lufs = -11.5)) }
            (1..5).forEach { put(metrics("warm-$it", 102.0, camelot = "8A", harshness = 0.22, lowRms = 0.46, midRms = 0.35, highRms = 0.15, drumEnergy = 0.60, lufs = -11.2)) }
            (1..5).forEach { put(metrics("harsh-$it", 100.0, camelot = "8A", harshness = 0.56, lowRms = 0.22, midRms = 0.38, highRms = 0.40, drumEnergy = 0.78, lufs = -8.8)) }
        }
        val profile = Profile(pl, emptyList(), emptyList(), emptyList(), now, utc)
        val start = Track("seed-0", "Semilla 0", listOf("Semilla"), listOf("semilla"))
        for (mode in listOf(DjMode.Normal, DjMode.Adhd, DjMode.Club)) {
            val harshPicks = (0 until 30).mapNotNull { s ->
                val dj = Dj(profile, noCatalog, Memory(null), this, Random(s), mode = mode, analysisCache = cache)
                dj.startFrom(start)
                dj.next()
            }.count { it.id.startsWith("harsh-") }
            assertEquals("$mode: sin género, saltó a timbre áspero/brillante habiendo pareja del mismo mood acústico", 0, harshPicks)
        }
    }
}
