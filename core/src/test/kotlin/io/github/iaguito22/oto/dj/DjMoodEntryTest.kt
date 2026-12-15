package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.Word
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.random.Random

/**
 * Ronda 54 (15/12, selector con ancla de mood): los tres «no es buena pareja» eran del mismo género sobre el papel.
 *  - Ashes To Glory → Happier Than Ever y Bad → Warriors: B entra por su parte floja (sin batería) tras el final con
 *    batería de A.
 *  - Lágrimas desordenadas (Melendi) → GODS: «Pop» y «Pop», pero de español a inglés.
 * Y en el fundido THE THOUGHT OF ME → Caminando por la vida, la voz de A empezaba un verso nuevo aún audible.
 */
class DjMoodEntryTest {
    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 6, 15, 16, 0, 0, 0, utc).toInstant().toEpochMilli()

    private val noCatalog = object : Catalog {
        override suspend fun artist(id: String): ArtistInfo? = null
        override suspend fun songs(info: ArtistInfo): List<Track> = emptyList()
        override suspend fun radio(id: String): List<Track> = emptyList()
        override suspend fun find(name: String): String? = null
    }

    /** 200 s a 100 BPM; con [quietFirstMs] la batería es floja (0,15) hasta ahí y fuerte (0,85) después. */
    private fun metrics(id: String, quietFirstMs: Long = 0L): AudioMetrics {
        val barMs = 2_400L
        val bars = (0L until 200_000L step barMs).map { s ->
            BarFeature(
                startMs = s, endMs = s + barMs, localBpm = 100.0, lufs = -11.0,
                lowRms = 0.40, midRms = 0.35, highRms = 0.20, kickSteady = 0.8,
                drumEnergy = if (quietFirstMs > 0L) (if (s < quietFirstMs) 0.15 else 0.85) else 0.65,
                harshness = 0.28, vocalRatio = 0.2, kickOnBeat = 0.7,
            )
        }
        return AudioMetrics(
            trackId = id, bpm = 100.0, bpmConfidence = 0.9, integratedLufs = -11.0, rmsDb = -11.0, camelot = "8A",
            keyConfidence = 0.85, beatStrength = 0.6, firstSoundMs = 100L, lastSoundMs = 199_600L, durationMs = 200_000L,
            analyzedMs = 200_000L, analyzedAt = now, beatGrid = (0L until 200_000L step 600L).toList(),
            downbeats = (0L until 200_000L step barMs).toList(), bars = bars,
        )
    }

    private fun firstPicks(
        mode: DjMode,
        songs: List<Heard>,
        cache: AudioAnalysisCache,
        lyrics: (String) -> Lyrics? = { null },
        genreOf: (Track) -> String? = { null },
    ): List<Track> = runBlocking {
        val profile = Profile(listOf(LocalPlaylist("todo", "Todo", songs)), emptyList(), emptyList(), emptyList(), now, utc)
        val seed = songs.first()
        (0 until 30).mapNotNull { s ->
            val dj = Dj(profile, noCatalog, Memory(null), this, Random(s), mode = mode, analysisCache = cache, lyricsPeek = lyrics, genreOf = genreOf)
            dj.startFrom(Track(seed.id, seed.title, listOf(seed.artist), listOf(seed.artistId ?: seed.artist)))
            dj.next()
        }
    }

    @Test
    fun doesNotEnterThroughTheQuietHalfOfBAfterADrivingEnd() {
        val songs = (0..4).map { Heard("seed-$it", "Semilla $it", "Semilla", null, "semilla") } +
            (1..5).map { Heard("lenta-$it", "Lenta $it", "Lenta", null, "lenta") } +
            (1..5).map { Heard("firme-$it", "Firme $it", "Firme", null, "firme") }
        val cache = AudioAnalysisCache(file = null).apply {
            (0..4).forEach { put(metrics("seed-$it")) }
            (1..5).forEach { put(metrics("lenta-$it", quietFirstMs = 70_000L)) }
            (1..5).forEach { put(metrics("firme-$it")) }
        }
        for (mode in listOf(DjMode.Normal, DjMode.Club)) {
            val picks = firstPicks(mode, songs, cache)
            assertTrue("$mode: sin elecciones", picks.isNotEmpty())
            assertEquals("$mode: B entra por su parte floja habiendo otra firme", 0, picks.count { it.id.startsWith("lenta-") })
        }
    }

    private fun lyricsOf(text: String): Lyrics.Synced = Lyrics.Synced(
        (0 until 40).map { i ->
            val s = 10_000L + i * 4_000L
            val words = text.split(' ')
            Line(s, s + 3_500L, words.mapIndexed { j, w -> Word(s + j * 200L, s + (j + 1) * 200L, w, true) }, real = false)
        },
        "t",
    )

    private val es = lyricsOf("y no me quiero ir de la casa porque te quiero y la vida es así")
    private val en = lyricsOf("i know that you and me are all we have in the dark of the night")

    @Test
    fun staysInTheLanguageOfTheMoodInsideTheSameGenre() {
        val songs = (0..4).map { Heard("seed-$it", "Semilla $it", "Semilla", null, "semilla") } +
            (1..5).map { Heard("es-$it", "Español $it", "Español", null, "espanol") } +
            (1..5).map { Heard("en-$it", "Inglés $it", "Ingles", null, "ingles") }
        val cache = AudioAnalysisCache(file = null).apply { songs.forEach { put(metrics(it.id)) } }
        val lyr: (String) -> Lyrics? = { id -> if (id.startsWith("en-")) en else es }
        for (mode in listOf(DjMode.Normal, DjMode.Adhd, DjMode.Club)) {
            val picks = firstPicks(mode, songs, cache, lyr, genreOf = { "Pop" })
            assertTrue("$mode: sin elecciones", picks.isNotEmpty())
            assertEquals("$mode: cambia de idioma habiendo canciones del mismo", 0, picks.count { it.id.startsWith("en-") })
        }
    }

    @Test
    fun detectsTheLanguageOfTheLyrics() {
        assertEquals("es", LyricLanguage.of(es))
        assertEquals("en", LyricLanguage.of(en))
        assertEquals("ko", LyricLanguage.of(lyricsOf("사랑해 너를 정말 많이 오늘 밤 우리 함께")))
        assertEquals("pt", LyricLanguage.of(Lyrics.Synced(es.lines, "t", language = "pt-BR")))
        assertNull(LyricLanguage.of(lyricsOf("oh oh oh yeah na na na")))
        assertNull(LyricLanguage.of(null))
    }

    @Test
    fun theFadeIsQuietBeforeAStartsANewLine() {
        // El planificador acorta el fundido para que A no cante mientras aún se oye: «aún se oye» es esta parte del
        // fundido. Con la curva de potencia constante, a esa altura A tiene que estar ya 12 dB por debajo.
        val share = DjBridgePlanner.audibleShareA(DjBridgeStyle.SmartFade)
        val db = 20.0 * log10(cos(share * PI / 2.0))
        assertTrue("A a $db dB cuando empieza a cantar", db <= -12.0)
    }
}
