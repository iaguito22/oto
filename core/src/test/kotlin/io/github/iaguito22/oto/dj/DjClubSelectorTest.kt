package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

/**
 * Selector del DJ Club: cuatro candidatas afines por hueco, analizadas por adelantado, y cambio en vivo solo con una
 * transición claramente mejor. La siguiente (su puente ya se prepara) y lo protegido no se tocan nunca.
 */
class DjClubSelectorTest {
    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 6, 15, 16, 0, 0, 0, utc).toInstant().toEpochMilli()

    private val noCatalog = object : Catalog {
        override suspend fun artist(id: String): ArtistInfo? = null
        override suspend fun songs(info: ArtistInfo): List<Track> = emptyList()
        override suspend fun radio(id: String): List<Track> = emptyList()
        override suspend fun find(name: String): String? = null
    }

    private val artists = listOf("ana", "bea", "cris", "dani", "eva", "fran")

    private fun lists() = listOf(
        LocalPlaylist(
            "club",
            "Club",
            artists.flatMap { a -> (1..6).map { i -> Heard("$a-$i", "${a.uppercase()} $i", a.replaceFirstChar { it.uppercase() }, null, a) } },
        ),
    )

    private fun metrics(id: String, bpm: Double, camelot: String = "8A"): AudioMetrics {
        val beat = 60_000.0 / bpm
        val barMs = (4 * beat).toLong()
        val bars = (0 until 60).map { i ->
            BarFeature(
                startMs = i * barMs,
                endMs = (i + 1) * barMs,
                lufs = -10.0,
                lowRms = 0.40,
                midRms = 0.35,
                highRms = 0.20,
                drumEnergy = 0.65,
                harshness = 0.28,
                kickOnBeat = 0.75,
            )
        }
        return AudioMetrics(
            trackId = id,
            bpm = bpm,
            bpmConfidence = 0.9,
            integratedLufs = -10.0,
            camelot = camelot,
            keyConfidence = 0.85,
            beatStrength = 0.7,
            firstSoundMs = 100L,
            durationMs = 200_000L,
            analyzedMs = 200_000L,
            analyzedAt = now,
            beatGrid = (0 until (200_000 / beat).toInt()).map { (it * beat).toLong() },
            bars = bars,
        )
    }

    @Test
    fun cleanMixesCanKeepTheSameArtistForSeveralTracks() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val profile = Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc)
        val dj = Dj(profile, noCatalog, Memory(null), this, Random(1003), mode = DjMode.Club,
            analysisCache = cache, genreOf = { "Club" })
        fun steady(id: String) = metrics(id, 120.0).let { m ->
            m.copy(lastSoundMs = 199_600L, outroStartMs = 190_000L, bars = List(100) { i ->
                m.bars.first().copy(startMs = i * 2_000L, endMs = (i + 1) * 2_000L,
                    localBpm = 120.0, kickSteady = 0.88, kickOnBeat = 0.90)
            })
        }
        for (artist in artists) for (i in 1..6) {
            val id = "$artist-$i"
            cache.put(if (artist == "ana") steady(id) else metrics(id, 156.0))
        }
        dj.selectionContext = DjSelectionContext(stems = true)
        val style = DjClubSelector.plannedStyle(steady("ana-1"), steady("ana-2"), null, null,
            200_000L, 200_000L, dj.selectionContext)
        assertTrue("Se necesita un puente limpio: $style", DjClubSelector.judge(4, style)?.clean == true)
        dj.startFrom(Track("ana-1", "ANA 1", listOf("Ana"), seconds = 200))
        val queue = dj.prepareNextUp(3)
        assertEquals(listOf("ana", "ana", "ana"), queue.map { it.track.who })
    }

    private class Session(val dj: Dj, val cache: AudioAnalysisCache, val playing: Track, val queue: List<Track>)

    private suspend fun CoroutineScope.session(seed: Int, mode: DjMode = DjMode.Club): Session {
        val cache = AudioAnalysisCache(file = null)
        val profile = Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc)
        val dj = Dj(profile, noCatalog, Memory(null), this, Random(seed), mode = mode, analysisCache = cache, genreOf = { "Club" })
        val playing = dj.start()!!
        cache.put(metrics(playing.id, 100.0))
        val queue = dj.prepareNextUp(3).map { it.track }
        assertEquals(3, queue.size)
        return Session(dj, cache, playing, queue)
    }

    @Test
    fun eachFreeSlotGetsFourAffineCandidatesAndNeverTheNext() = runBlocking {
        for (seed in 0 until 6) {
            val s = session(seed)
            val (next, second, third) = s.queue
            val shortlist = s.dj.selectionShortlist(protect = setOf(s.playing.id, next.id)).map { it.id }
            val slot2 = s.dj.shortlistFor(second.id)
            val slot3 = s.dj.shortlistFor(third.id)
            assertEquals("semilla $seed: la elegida y tres más", DjClubSelector.SHORTLIST, slot2.size)
            assertEquals(DjClubSelector.SHORTLIST, slot3.size)
            assertEquals(second.id, slot2.first())
            assertEquals(third.id, slot3.first())
            assertEquals(slot2.size, slot2.toSet().size)
            assertFalse("la siguiente no entra en la lista: su puente ya se prepara", next.id in shortlist)
            assertFalse(s.playing.id in shortlist)
            // Las alternativas no repiten nada de la cola ni lo que suena.
            for (alt in slot2.drop(1) + slot3.drop(1)) {
                assertFalse(alt in s.queue.map { it.id } || alt == s.playing.id)
            }
            assertEquals((slot2 + slot3).distinct().toSet(), shortlist.toSet())
            // La cola no cambia por sortear alternativas.
            assertEquals(s.queue.map { it.id }, s.dj.nextUp().map { it.track.id })
        }
    }

    @Test
    fun aClearlyBetterMixReplacesTheQueuedSongOnceAnalysed() = runBlocking {
        val s = session(3)
        val (next, second, third) = s.queue
        val protect = setOf(s.playing.id, next.id)
        s.dj.selectionShortlist(protect)
        val slot3 = s.dj.shortlistFor(third.id)
        // Llegan los análisis: la de la cola queda lejos de tempo y las otras cuadran.
        for (id in s.dj.shortlistFor(second.id) + slot3 + next.id) s.cache.put(metrics(id, 100.0))
        s.cache.put(metrics(third.id, 140.0))
        val swap = s.dj.retuneUpcomingTempo(3, protect = protect)
        assertNotNull(swap)
        swap!!
        assertEquals(third.id, swap.removed.id)
        assertTrue(swap.replacement!!.id in slot3.drop(1))
        assertTrue(swap.describe(), swap.describe().startsWith("DJ Club"))
        assertEquals(listOf(next.id, second.id, swap.replacement!!.id), s.dj.nextUp().map { it.track.id })
        // Estable: no hay vaivén.
        assertNull(s.dj.retuneUpcomingTempo(3, protect = protect))
    }

    @Test
    fun withoutAClearImprovementTheQueueStays() = runBlocking {
        val s = session(4)
        val (next, second, third) = s.queue
        val protect = setOf(s.playing.id, next.id)
        s.dj.selectionShortlist(protect)
        for (id in s.dj.shortlistFor(second.id) + s.dj.shortlistFor(third.id) + next.id) s.cache.put(metrics(id, 100.0))
        s.cache.put(metrics(third.id, 102.0))
        assertNull(s.dj.retuneUpcomingTempo(3, protect = protect))
        assertEquals(s.queue.map { it.id }, s.dj.nextUp().map { it.track.id })
    }

    @Test
    fun theNextAndProtectedSongsAreNeverReplaced() = runBlocking {
        val s = session(5)
        val (next, second, third) = s.queue
        // Todo lo protegido va lejos de tempo: ni la siguiente ni la protegida cambian aunque haya alternativas.
        s.dj.selectionShortlist(protect = setOf(s.playing.id, next.id, second.id))
        assertTrue(s.dj.shortlistFor(second.id).isEmpty())
        for (id in s.dj.shortlistFor(third.id)) s.cache.put(metrics(id, 100.0))
        s.cache.put(metrics(next.id, 140.0))
        s.cache.put(metrics(second.id, 100.0))
        s.cache.put(metrics(third.id, 100.0))
        s.dj.lockBridge(next.id)
        assertNull(s.dj.retuneUpcomingTempo(3, protect = setOf(s.playing.id, next.id, second.id)))
        // Sin proteger la 2.ª: la siguiente (con su puente en marcha) sigue sin tocarse.
        s.dj.selectionShortlist(protect = setOf(s.playing.id))
        for (id in s.dj.shortlistFor(second.id)) s.cache.put(metrics(id, 100.0))
        s.dj.retuneUpcomingTempo(3, protect = setOf(s.playing.id))
        assertEquals(next.id, s.dj.nextUp().first().track.id)
    }

    @Test
    fun aVetoedCandidateNeverComesBack() = runBlocking {
        val s = session(6)
        val (next, second, third) = s.queue
        val protect = setOf(s.playing.id, next.id)
        s.dj.selectionShortlist(protect)
        val vetoed = s.dj.shortlistFor(third.id)[1]
        s.dj.vetoNextUp(vetoed, 3)
        assertEquals(s.queue.map { it.id }, s.dj.nextUp().map { it.track.id })
        assertFalse(vetoed in s.dj.selectionShortlist(protect).map { it.id })
        // La vetada es la única que cuadra: no entra.
        for (id in s.dj.shortlistFor(second.id) + next.id + second.id) s.cache.put(metrics(id, 100.0))
        for (id in s.dj.shortlistFor(third.id)) s.cache.put(metrics(id, 140.0))
        s.cache.put(metrics(vetoed, 100.0))
        repeat(3) { s.dj.retuneUpcomingTempo(3, protect = protect) }
        assertFalse(vetoed in s.dj.nextUp().map { it.track.id })
    }

    @Test
    fun analysisAheadIsBounded() = runBlocking {
        val s = session(7)
        val (next, second, third) = s.queue
        val protect = setOf(s.playing.id, next.id)
        repeat(12) {
            val ids = s.dj.selectionShortlist(protect).map { it.id }
            // Todas medidas y ninguna se mezcla: se piden más, de una en una y con tope.
            for (id in ids) s.cache.put(metrics(id, 140.0 + (id.hashCode() and 7)))
            s.cache.put(metrics(second.id, 100.0))
            s.cache.put(metrics(next.id, 100.0))
        }
        assertTrue(s.dj.shortlistFor(third.id).size <= DjClubSelector.SHORTLIST_MAX)
        assertTrue(s.dj.shortlistFor(third.id).size > DjClubSelector.SHORTLIST)
        assertTrue(s.dj.selectionShortlist(protect).size <= DjClubSelector.SHORTLIST_SLOTS * DjClubSelector.SHORTLIST_MAX)
    }

    @Test
    fun aCandidateWhoseAnalysisArrivesLaterIsJudgedAgain() = runBlocking {
        val s = session(4)
        val (next, second, third) = s.queue
        val protect = setOf(s.playing.id, next.id)
        val queued = setOf(s.playing.id, next.id, second.id, third.id)
        val library = artists.flatMap { a -> (1..6).map { "$a-$it" } }.filter { it !in queued }
        // Todo medido (a medias) y lejos de tempo: ninguna sorteada mejora nada y no ocupa hueco.
        s.cache.put(metrics(next.id, 100.0))
        s.cache.put(metrics(second.id, 140.0))
        s.cache.put(metrics(third.id, 140.0))
        for (id in library) s.cache.put(metrics(id, 141.0).copy(analyzedMs = 60_000L))
        s.dj.selectionShortlist(protect)
        assertEquals(listOf(second.id), s.dj.shortlistFor(second.id))
        // A mitad de canción llega el análisis entero de las sorteadas: cuadran con la siguiente. Se vuelven a juzgar
        // sin esperar a la próxima canción.
        for (id in library) s.cache.put(metrics(id, 100.0).copy(analyzedAt = now + 1))
        s.dj.selectionShortlist(protect)
        assertTrue("${s.dj.shortlistFor(second.id)}", s.dj.shortlistFor(second.id).size > 1)
        assertNotNull(s.dj.retuneUpcomingTempo(3, protect = protect))
        assertTrue(s.dj.nextUp()[1].track.id in library)
    }

    @Test
    fun aReviewByTheSelectorCanBeUndone() = runBlocking {
        val s = session(3)
        val (next, second, third) = s.queue
        val protect = setOf(s.playing.id, next.id)
        s.dj.selectionShortlist(protect)
        for (id in s.dj.shortlistFor(second.id) + s.dj.shortlistFor(third.id) + next.id) s.cache.put(metrics(id, 100.0))
        s.cache.put(metrics(third.id, 140.0))
        val checkpoint = s.dj.tempoCheckpoint()
        assertNotNull(s.dj.retuneUpcomingTempo(3, protect = protect))
        assertTrue(s.dj.rollbackTempo(checkpoint))
        assertEquals(s.queue.map { it.id }, s.dj.nextUp().map { it.track.id })
        // Repetida, vuelve a cambiar lo mismo: lo deshecho no gasta cambios del hueco.
        assertNotNull(s.dj.retuneUpcomingTempo(3, protect = protect))
    }

    @Test
    fun aMoodChangeKeepsTheNextWhoseBridgeIsBeingPrepared() = runBlocking {
        val s = session(8)
        val next = s.queue.first()
        s.dj.lockBridge(next.id)
        s.dj.setMood(DjMood.Energia)
        val after = s.dj.prepareNextUp(3).map { it.track.id }
        assertEquals(next.id, after.first())
        assertEquals(3, after.size)
        // Sin puente en marcha, el cambio de ambiente rehace toda la cola como siempre.
        s.dj.lockBridge(null)
        s.dj.setMood(DjMood.Chill)
        assertTrue(s.dj.nextUp().isEmpty())
    }

    @Test
    fun theFastDjKeepsItsOwnReview() = runBlocking {
        val s = session(2, DjMode.Adhd)
        assertTrue(s.dj.selectionShortlist(setOf(s.playing.id, s.queue[0].id)).isEmpty())
        assertTrue(s.dj.shortlistFor(s.queue[2].id).isEmpty())
    }

    @Test
    fun alternativesStayInTheGenreOfTheQueuedSong() = runBlocking {
        val clubArtists = setOf("ana", "bea")
        var checked = 0
        for (seed in 0 until 16) {
            val cache = AudioAnalysisCache(file = null)
            val profile = Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc)
            val genreOfId = { id: String -> if (id.substringBefore('-') in clubArtists) "Club" else "Pop" }
            val dj = Dj(profile, noCatalog, Memory(null), this, Random(seed), mode = DjMode.Club, analysisCache = cache, genreOf = { genreOfId(it.id) })
            val playing = dj.start()!!
            val queue = dj.prepareNextUp(3).map { it.track }
            val g = genreOfId(playing.id)
            if (queue.size < 3 || queue.any { genreOfId(it.id) != g }) continue
            checked++
            cache.put(metrics(playing.id, 100.0))
            cache.put(metrics(queue[0].id, 100.0))
            cache.put(metrics(queue[1].id, 140.0))
            cache.put(metrics(queue[2].id, 100.0))
            // Todo lo demás de su género ya está medido y no se mezcla tras la siguiente: el sorteo no puede salirse del
            // género para rellenar.
            for (a in artists) for (i in 1..6) {
                val id = "$a-$i"
                if (genreOfId(id) == g && id != playing.id && queue.none { it.id == id }) cache.put(metrics(id, 140.0))
            }
            dj.selectionShortlist(setOf(playing.id, queue[0].id))
            for (t in queue.drop(1)) {
                val slot = dj.shortlistFor(t.id)
                assertTrue("semilla $seed ($g): $slot", slot.all { genreOfId(it) == g })
            }
        }
        assertTrue(checked > 0)
    }

    @Test
    fun keepingTheKeyIsAClearImprovement() {
        // Mismo estilo de puente: pasar de bronce (tono que choca) a plata ya es mejora clara (12/12: armonía tanto como tempo).
        val bronze = DjClubSelector.judge(2, DjBridgeStyle.BrakeCut)!!
        val silver = DjClubSelector.judge(3, DjBridgeStyle.BrakeCut)!!
        assertEquals(1, DjClubSelector.choose(listOf(bronze, silver), 0))
        // De plata a oro solo por el nivel, no: la cola no baila por poco.
        assertNull(DjClubSelector.choose(listOf(silver, DjClubSelector.judge(4, DjBridgeStyle.BrakeCut)), 0))
        // Cuadre de beats frente a vinilo con el mismo nivel: sí.
        assertEquals(1, DjClubSelector.choose(listOf(silver, DjClubSelector.judge(3, DjBridgeStyle.BeatMatchLongMix)), 0))
    }

    @Test
    fun theCleanMashupWinsAndTiesKeepTheDjOrder() {
        val gold = DjClubSelector.judge(4, DjBridgeStyle.ClubMashup)!!
        val fade = DjClubSelector.judge(2, DjBridgeStyle.SmartFade)!!
        val far = DjClubSelector.judge(-1, DjBridgeStyle.OutroTail)!!
        assertTrue(gold.clean)
        assertFalse(fade.clean)
        assertEquals(1, DjClubSelector.choose(listOf(far, gold, gold), 0))
        // Sin mejora clara no cambia.
        assertNull(DjClubSelector.choose(listOf(DjClubSelector.judge(3, DjBridgeStyle.ClubMashup), gold), 0))
        // Sin medir la de la cola: solo un mashup limpio la cambia.
        assertNull(DjClubSelector.choose(listOf(null, fade), 0))
        assertEquals(1, DjClubSelector.choose(listOf(null, gold), 0))
        // Nada medido: se espera.
        assertNull(DjClubSelector.choose(listOf(null, null), 0))
        assertNull(DjClubSelector.judge(0, null))
    }
}
