package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

/** El DJ cambia canciones de la cola que no se podrán cuadrar (tempo o bombo) y recuerda tempos entre versiones. */
class DjTempoQueueTest {
    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 6, 15, 16, 0, 0, 0, utc).toInstant().toEpochMilli()

    private val noCatalog = object : Catalog {
        override suspend fun artist(id: String): ArtistInfo? = null
        override suspend fun songs(info: ArtistInfo): List<Track> = emptyList()
        override suspend fun radio(id: String): List<Track> = emptyList()
        override suspend fun find(name: String): String? = null
    }

    private fun lists(): List<LocalPlaylist> = listOf(
        LocalPlaylist(
            "urbano",
            "Urbano",
            (1..10).map { i -> Heard("u-$i", "Urbano $i", "Duki", null, "duki") } +
                (1..10).map { i -> Heard("q-$i", "Quevedo $i", "Quevedo", null, "quevedo") } +
                (1..10).map { i -> Heard("b-$i", "Bizarrap $i", "Bizarrap", null, "bzrp") },
        ),
    )

    private fun metrics(
        id: String,
        bpm: Double,
        kick: Double = 0.6,
        confidence: Double = 0.8,
        analyzedMs: Long = 200_000L,
        durationMs: Long = 200_000L,
        bars: Int = 16,
        version: Long = now,
    ): AudioMetrics {
        val beat = 60_000.0 / bpm
        return AudioMetrics(
            trackId = id,
            bpm = bpm,
            bpmConfidence = confidence,
            beatStrength = 0.6,
            durationMs = durationMs,
            analyzedMs = analyzedMs,
            analyzedAt = version,
            beatGrid = (0 until 12).map { (it * 8_000L) },
            bars = (0 until bars).map { i ->
                val s = (i * 4 * beat).toLong()
                BarFeature(startMs = s, endMs = (s + 4 * beat).toLong(), kickOnBeat = kick)
            },
        )
    }

    private fun profile(id: String, bpm: Double, kick: Double = 0.6, whole: Boolean = true, confidence: Double = 0.8) =
        DjTempoMatch.profileOf(metrics(id, bpm, kick, confidence, analyzedMs = if (whole) 200_000L else 60_000L))!!

    @Test
    fun verdictUsesTheBridgeLimitsWithHalfAndDoubleTime() {
        val a = profile("a", 100.0)
        assertEquals(DjTempoMatch.TempoFit.Fits, DjTempoMatch.tempoVerdict(a, profile("b", 104.0)).fit)
        // 7,5 %: solo si B entra sin voz (8 %); cantando, el 6 %.
        assertEquals(DjTempoMatch.TempoFit.Fits, DjTempoMatch.tempoVerdict(a, profile("b", 93.0), maxStretchPct = 8.0).fit)
        assertEquals(DjTempoMatch.TempoFit.TempoFar, DjTempoMatch.tempoVerdict(a, profile("b", 93.0)).fit)
        // Mitad de tempo: 51 × 2 = 102.
        assertEquals(DjTempoMatch.TempoFit.Fits, DjTempoMatch.tempoVerdict(a, profile("b", 51.0)).fit)
        // Los del registro: 100 → 120 (20 %), 94 → 120.
        val far = DjTempoMatch.tempoVerdict(a, profile("b", 120.0))
        assertEquals(DjTempoMatch.TempoFit.TempoFar, far.fit)
        assertTrue(far.incomingBlocks)
        assertTrue(far.stretchPct > 15.0)
        assertEquals(DjTempoMatch.TempoFit.TempoFar, DjTempoMatch.tempoVerdict(profile("a", 94.0), profile("b", 120.0)).fit)
        // Tempo perfecto pero sin bombo (el 6,2 % con B 0,00 del registro).
        assertEquals(DjTempoMatch.TempoFit.NoKick, DjTempoMatch.tempoVerdict(a, profile("b", 100.0, kick = 0.0)).fit)
    }

    @Test
    fun verdictWaitsWhenItCannotJudgeAndSkipsOutgoingWithoutKick() {
        val a = profile("a", 100.0)
        assertEquals(DjTempoMatch.TempoFit.Unknown, DjTempoMatch.tempoVerdict(a, null).fit)
        assertEquals(DjTempoMatch.TempoFit.Unknown, DjTempoMatch.tempoVerdict(null, a).fit)
        // Principio con pulso dudoso: se espera a más audio.
        assertEquals(
            DjTempoMatch.TempoFit.Unknown,
            DjTempoMatch.tempoVerdict(a, profile("b", 120.0, whole = false, confidence = 0.1)).fit,
        )
        // Entera y sin pulso claro: no se cuadra.
        assertEquals(DjTempoMatch.TempoFit.NoPulse, DjTempoMatch.tempoVerdict(a, profile("b", 120.0, confidence = 0.1)).fit)
        // Saliente sin bombo: cambiar la entrante no ayuda.
        assertEquals(
            DjTempoMatch.TempoFit.NotApplicable,
            DjTempoMatch.tempoVerdict(profile("a", 100.0, kick = 0.0), profile("b", 130.0)).fit,
        )
        // Bombo sin medir (análisis viejo), entera: se juzga solo por tempo.
        val oldB = DjTempoMatch.profileOf(metrics("b", 101.0, kick = -1.0))!!
        assertFalse(oldB.kickKnown)
        assertEquals(DjTempoMatch.TempoFit.Fits, DjTempoMatch.tempoVerdict(a, oldB).fit)
    }

    @Test
    fun tempoIndexSurvivesAnAnalysisVersionBump() {
        val dir = Files.createTempDirectory("oto-tempo").toFile()
        try {
            val file = File(dir, "audio-analysis.json")
            // Un análisis guardado con una versión anterior (v4): AudioMetrics lo descarta, el índice no.
            val old = metrics("viejo", 97.0).toJson().put("v", 4)
            file.writeText(JSONObject().put("viejo", old).toString())
            val cache = AudioAnalysisCache(file)
            assertNull(cache.get("viejo"))
            val p = cache.tempoProfile("viejo")
            assertNotNull(p)
            assertEquals(97.0, p!!.bpm, 0.01)
            assertTrue(p.kickKnown)

            // Lo nuevo entra en el índice y se guarda aparte.
            cache.put(metrics("nuevo", 124.0))
            cache.save()
            assertTrue(File(dir, "tempo-index.json").exists())
            val reopened = AudioAnalysisCache(file)
            assertEquals(124.0, reopened.tempoProfile("nuevo")!!.bpm, 0.01)
            assertEquals(97.0, reopened.tempoProfile("viejo")!!.bpm, 0.01)

            // Una curva en vivo (sin audio decodificado) no pisa un análisis del audio.
            reopened.put(metrics("nuevo", 90.0, analyzedMs = 0L, version = now + 10_000L))
            assertEquals(124.0, reopened.tempoProfile("nuevo")!!.bpm, 0.01)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun theLastQueuedSongIsSwappedWhenItsTempoCannotBeMatched() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(5), analysisCache = cache)
        assertNotNull(dj.start())
        val queue = dj.prepareNextUp(3)
        assertEquals(3, queue.size)
        val (first, second, third) = queue.map { it.track }
        // Sin análisis de la tercera no se toca nada.
        cache.put(metrics(first.id, 100.0))
        cache.put(metrics(second.id, 100.0))
        assertNull(dj.retuneUpcomingTempo(3))

        cache.put(metrics(third.id, 128.0))
        val swap = dj.retuneUpcomingTempo(3)
        assertNotNull(swap)
        swap!!
        assertEquals(third.id, swap.removed.id)
        assertEquals(second.id, swap.previous.id)
        assertEquals(DjTempoMatch.TempoFit.TempoFar, swap.verdict.fit)
        assertTrue(swap.describe(), swap.describe().contains("cambiada por tempo"))
        val after = dj.nextUp().map { it.track.id }
        assertEquals("la siguiente inmediata no se toca", first.id, after[0])
        assertEquals(second.id, after[1])
        assertNotEquals(third.id, after[2])
        assertEquals(swap.replacement?.id, after[2])
        assertEquals("la cola sigue llena", 3, after.size)

        // La nueva encaja (102): se queda y no hay más cambios.
        cache.put(metrics(after[2], 102.0))
        val notes = ArrayList<String>()
        assertNull(dj.retuneUpcomingTempo(3) { notes += it })
        assertEquals(after, dj.nextUp().map { it.track.id })
        assertTrue(notes.joinToString(), notes.any { it.contains("encaja") })
        // La apartada no es un veto: el artista no queda castigado y las elecciones siguen saliendo.
        assertNotNull(dj.next())
    }

    @Test
    fun androidProtectionKeepsThePenultimateEvenWhenItDoesNotFit() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(9), analysisCache = cache)
        dj.start()!!
        val q = dj.prepareNextUp(3).map { it.track }
        cache.put(metrics(q[0].id, 100.0))
        cache.put(metrics(q[1].id, 130.0))
        cache.put(metrics(q[2].id, 100.0))
        val protect = DjTempoMatch.protectedUpcomingIds(q.map { it.id })
        assertEquals(q.take(2).map { it.id }.toSet(), protect)
        val swap = dj.retuneUpcomingTempo(3, protect = protect)!!
        assertEquals(q[2].id, swap.removed.id)
        assertEquals(q.take(2).map { it.id }, dj.nextUp().take(2).map { it.track.id })
    }

    @Test
    fun theGlobalBudgetStillAllowsRestoringTheOriginal() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(9), analysisCache = cache)
        dj.start()!!
        val q = dj.prepareNextUp(3).map { it.track }
        cache.put(metrics(q[0].id, 100.0))
        cache.put(metrics(q[1].id, 100.0))
        cache.put(metrics(q[2].id, 130.0))
        repeat(Dj.MAX_TEMPO_SWAPS) {
            assertFalse(dj.retuneUpcomingTempo(3)!!.restoredOriginal)
            cache.put(metrics(dj.nextUp()[2].track.id, 130.0))
        }
        assertTrue(dj.retuneUpcomingTempo(3)!!.restoredOriginal)
        // Otro hueco consume la cuarta y última elección de esta canción.
        cache.put(metrics(q[1].id, 130.0))
        val last = dj.retuneUpcomingTempo(3)!!
        assertEquals(q[1].id, last.removed.id)
        assertFalse(last.restoredOriginal)
        cache.put(metrics(last.replacement!!.id, 130.0))
        val back = dj.retuneUpcomingTempo(3)!!
        assertTrue(back.restoredOriginal)
        assertEquals(q[1].id, dj.nextUp()[1].track.id)
        assertNull(dj.retuneUpcomingTempo(3))
    }

    @Test
    fun clubKeepsAMeasuredTempoMatchAfterThreeUnsuccessfulTrials() = clubFallback(false)

    @Test
    fun clubNeverRestoresAVetoedTempoMatch() = clubFallback(true)

    private fun clubFallback(veto: Boolean) = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog,
            Memory(null), this, Random(9), mode = DjMode.Club, analysisCache = cache)
        assertNotNull(dj.start())
        val (first, second, third) = dj.prepareNextUp(3).map { it.track }
        cache.put(wholeSong(first.id, 130.0))
        cache.put(wholeSong(second.id, 130.0))
        cache.put(wholeSong(third.id, 85.0))
        val close = dj.retuneUpcomingTempo(3)!!.replacement!!
        cache.put(wholeSong(close.id, 123.0, camelot = "2B"))
        val far = dj.retuneUpcomingTempo(3)!!
        assertEquals(DjTempoMatch.TempoFit.KeyClash, far.verdict.fit)
        cache.put(wholeSong(far.replacement!!.id, 96.0))
        val last = dj.retuneUpcomingTempo(3)!!.replacement!!
        cache.put(wholeSong(last.id, 90.0))
        if (veto) dj.vetoNextUp(close.id, 3)
        val expected = if (veto) third.id else close.id
        val restored = dj.retuneUpcomingTempo(3)!!
        assertEquals(expected, restored.replacement!!.id)
        assertEquals(veto, restored.restoredOriginal)
        assertNull(dj.retuneUpcomingTempo(3))
        assertEquals(listOf(first.id, second.id, expected), dj.nextUp().map { it.track.id })
    }

    @Test
    fun afterTheMaximumAttemptsTheOriginalComesBack() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(9), analysisCache = cache)
        assertNotNull(dj.start())
        val queue = dj.prepareNextUp(3).map { it.track }
        cache.put(metrics(queue[0].id, 100.0))
        cache.put(metrics(queue[1].id, 100.0))
        val original = queue[2]
        cache.put(metrics(original.id, 130.0))
        val removed = ArrayList<String>()
        repeat(Dj.MAX_TEMPO_SWAPS) { n ->
            val swap = dj.retuneUpcomingTempo(3)
            assertNotNull("intento ${n + 1}", swap)
            assertFalse(swap!!.restoredOriginal)
            assertEquals(n + 1, swap.attempt)
            removed += swap.removed.id
            assertEquals(queue[0].id, dj.nextUp()[0].track.id)
            // Ninguna encaja: todas a 130.
            cache.put(metrics(dj.nextUp()[2].track.id, 130.0))
        }
        assertEquals("nunca vuelve a probar una ya apartada", removed.size, removed.toSet().size)
        val back = dj.retuneUpcomingTempo(3)
        assertNotNull(back)
        assertTrue(back!!.restoredOriginal)
        assertEquals(original.id, dj.nextUp()[2].track.id)
        assertEquals(queue[1].id, dj.nextUp()[1].track.id)
        // Hueco cerrado: no se insiste.
        assertNull(dj.retuneUpcomingTempo(3))
        assertEquals(original.id, dj.nextUp()[2].track.id)
    }

    @Test
    fun theImmediateNextIsNeverSwapped() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(3), analysisCache = cache)
        val playing = dj.start()!!
        val queue = dj.prepareNextUp(3).map { it.track }
        // La que suena y la siguiente no encajan, pero la siguiente ya se está preparando: no se cambia.
        cache.put(metrics(playing.id, 100.0))
        cache.put(metrics(queue[0].id, 140.0))
        cache.put(metrics(queue[1].id, 140.0))
        cache.put(metrics(queue[2].id, 140.0))
        assertNull(dj.retuneUpcomingTempo(3))
        assertEquals(queue.map { it.id }, dj.nextUp().map { it.track.id })
    }

    @Test
    fun aWholeAnalysisCanUndoWhatThePartialOneAccepted() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(21), analysisCache = cache)
        assertNotNull(dj.start())
        val q = dj.prepareNextUp(3).map { it.track }
        cache.put(metrics(q[0].id, 100.0))
        cache.put(metrics(q[1].id, 100.0))
        // El principio dice 102 (encaja)…
        cache.put(metrics(q[2].id, 102.0, analyzedMs = 60_000L))
        assertNull(dj.retuneUpcomingTempo(3))
        // …y la canción entera, 126: se vuelve a mirar y se cambia.
        cache.put(metrics(q[2].id, 126.0, version = now + 1))
        val swap = dj.retuneUpcomingTempo(3)
        assertNotNull(swap)
        assertEquals(q[2].id, swap!!.removed.id)
        assertEquals(q[0].id, dj.nextUp()[0].track.id)
    }

    @Test
    fun aVetoAfterAcceptingStillGetsChecked() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(23), analysisCache = cache)
        assertNotNull(dj.start())
        val q = dj.prepareNextUp(3).map { it.track }
        cache.put(metrics(q[0].id, 100.0))
        cache.put(metrics(q[1].id, 100.0))
        cache.put(metrics(q[2].id, 101.0))
        assertNull(dj.retuneUpcomingTempo(3))
        // El usuario veta la tercera; la nueva no encaja: se mira aunque el hueco ya hubiera encajado.
        val after = dj.vetoNextUp(q[2].id, 3)
        val vetoReplacement = after[2].track
        assertEquals(q[1].id, after[1].track.id)
        cache.put(metrics(vetoReplacement.id, 140.0))
        val swap = dj.retuneUpcomingTempo(3)
        assertNotNull(swap)
        assertEquals(vetoReplacement.id, swap!!.removed.id)
    }

    @Test
    fun aWholeAnalysisWithoutPulseReplacesAnOldTempo() {
        val cache = AudioAnalysisCache(file = null)
        cache.put(metrics("x", 100.0, analyzedMs = 60_000L))
        assertEquals(100.0, cache.tempoProfile("x")!!.bpm, 0.01)
        // Entera y sin BPM: ya no hay pulso que cuadrar.
        cache.put(AudioMetrics(trackId = "x", bpm = null, durationMs = 200_000L, analyzedMs = 200_000L, analyzedAt = now + 5))
        val p = cache.tempoProfile("x")!!
        assertEquals(0.0, p.bpm, 0.0)
        assertEquals(DjTempoMatch.TempoFit.NoPulse, DjTempoMatch.tempoVerdict(profile("a", 100.0), p).fit)
    }

    @Test
    fun theRebuiltQueuePlaysInOrderWithItsTandas() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(31), analysisCache = cache)
        assertNotNull(dj.start())
        val q = dj.prepareNextUp(3).map { it.track }
        cache.put(metrics(q[0].id, 100.0))
        cache.put(metrics(q[1].id, 100.0))
        cache.put(metrics(q[2].id, 135.0))
        assertNotNull(dj.retuneUpcomingTempo(3))
        val queued = dj.nextUp()
        val played = listOfNotNull(dj.next(), dj.next(), dj.next()).map { it.id }
        assertEquals(queued.map { it.track.id }, played)
        queued.forEach { assertEquals(it.tanda, dj.tandaOf(it.track.id)) }
        assertEquals(played, dj.picks.takeLast(3).map { it.track.id })
        // Y la cola se sigue llenando con normalidad detrás.
        assertEquals(3, dj.prepareNextUp(3).size)
    }

    @Test
    fun aVetoedOriginalNeverComesBack() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(41), analysisCache = cache)
        assertNotNull(dj.start())
        val q = dj.prepareNextUp(3).map { it.track }
        cache.put(metrics(q[0].id, 100.0))
        cache.put(metrics(q[1].id, 100.0))
        cache.put(metrics(q[2].id, 130.0))
        val original = q[2]
        val first = dj.retuneUpcomingTempo(3)!!
        assertEquals(original.id, first.removed.id)
        // El usuario veta la original mientras está apartada (p. ej. desde otra vista de la cola).
        dj.vetoNextUp(original.id, 3)
        repeat(Dj.MAX_TEMPO_SWAPS) {
            cache.put(metrics(dj.nextUp()[2].track.id, 130.0))
            dj.retuneUpcomingTempo(3)
        }
        assertFalse(dj.nextUp().any { it.track.id == original.id })
    }

    @Test
    fun protectedSongsAndEverythingBeforeThemAreLeftAlone() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(43), analysisCache = cache)
        assertNotNull(dj.start())
        val q = dj.prepareNextUp(3).map { it.track }
        cache.put(metrics(q[0].id, 100.0))
        cache.put(metrics(q[1].id, 140.0))
        cache.put(metrics(q[2].id, 140.0))
        // La 2.ª (q[1]) se está preparando: no se toca, y solo se mira la 3.ª (que encaja con ella).
        assertNull(dj.retuneUpcomingTempo(3, protect = setOf(q[1].id)))
        assertEquals(q.map { it.id }, dj.nextUp().map { it.track.id })
    }

    @Test
    fun aPartialOutgoingWithoutKickIsNotClosedYet() {
        val introA = profile("a", 100.0, kick = 0.0, whole = false)
        assertEquals(DjTempoMatch.TempoFit.TempoFar, DjTempoMatch.tempoVerdict(introA, profile("b", 130.0)).fit)
        assertEquals(DjTempoMatch.TempoFit.Fits, DjTempoMatch.tempoVerdict(introA, profile("b", 101.0)).fit)
    }

    @Test
    fun theIndexKeepsTheKickFromANewPartialAnalysis() {
        val dir = Files.createTempDirectory("oto-tempo-merge").toFile()
        try {
            val file = File(dir, "audio-analysis.json")
            // v4 entera sin bombo medido…
            val old = metrics("m", 100.0, kick = -1.0).toJson().put("v", 4)
            file.writeText(JSONObject().put("m", old).toString())
            val cache = AudioAnalysisCache(file)
            assertFalse(cache.tempoProfile("m")!!.kickKnown)
            // …y la v5 del principio, que sí lo mide (y no tiene bombo).
            cache.put(metrics("m", 100.0, kick = 0.0, analyzedMs = 60_000L))
            val merged = cache.tempoProfile("m")!!
            assertTrue(merged.wholeSong)
            assertTrue(merged.kickKnown)
            assertEquals(0.0, merged.kickShare, 0.0)
            assertEquals(DjTempoMatch.TempoFit.NoKick, DjTempoMatch.tempoVerdict(profile("a", 100.0), merged).fit)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun oldAnalysesAreReadOnlyFromVersionThree() {
        assertNull(DjTempoMatch.TempoProfile.fromAnalysisJson(metrics("v2", 100.0).toJson().put("v", 2)))
        val v3 = metrics("v3", 100.0).toJson().put("v", 3)
        v3.remove("bars")
        v3.remove("bs")
        val p = DjTempoMatch.TempoProfile.fromAnalysisJson(v3)!!
        assertFalse(p.kickKnown)
        assertEquals(0.5, p.beatStrength, 0.0)
        assertTrue(DjTempoMatch.isBeatMatchReady(p))
    }

    @Test
    fun knowingTempoMakesTheDjPickMatchablePairs() = runBlocking {
        // Tres artistas; cada uno con la mitad de canciones a 100 BPM y la otra mitad a 128.
        val songs = (1..10).flatMap { i ->
            listOf("duki", "quevedo", "bzrp").map { a -> Heard("$a-$i", "$a $i", a, null, a) }
        }
        val pl = listOf(LocalPlaylist("mix", "Mix", songs))
        val bpmOf = songs.associate { it.id to (if (it.id.substringAfter('-').toInt() % 2 == 0) 100.0 else 128.0) }
        suspend fun share(withIndex: Boolean): Double {
            var ok = 0
            var pairs = 0
            repeat(25) { seed ->
                val cache = AudioAnalysisCache(file = null)
                if (withIndex) bpmOf.forEach { (id, bpm) -> cache.put(metrics(id, bpm)) }
                val dj = Dj(Profile(pl, emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(seed), analysisCache = cache)
                val seq = ArrayList<String>()
                var t = dj.start()
                while (t != null && seq.size < 8) {
                    seq += t.id
                    t = dj.next()
                }
                seq.zipWithNext().forEach { (x, y) ->
                    pairs++
                    if (bpmOf[x] == bpmOf[y]) ok++
                }
            }
            return ok.toDouble() / pairs
        }
        val blind = share(withIndex = false)
        val known = share(withIndex = true)
        assertTrue("con índice $known, a ciegas $blind", known >= blind + 0.2)
        assertTrue("con índice $known", known >= 0.75)
    }

    /**
     * Tempo casi obligatorio (Iago, 24/11: en DJ normal 17 de 18 mezclas salieron «tempo lejos» y no hubo cuadre de
     * beats). Con todo medido, casi todas las parejas se pueden cuadrar; con solo un tercio medido (como su biblioteca),
     * una que se sabe lejana no sale mientras haya otra que encaje o aún sin medir.
     */
    @Test
    fun theTempoIsAlmostARequirement() = runBlocking {
        val songs = (1..10).flatMap { i ->
            listOf("duki", "quevedo", "bzrp").map { a -> Heard("$a-$i", "$a $i", a, null, a) }
        }
        val pl = listOf(LocalPlaylist("mix", "Mix", songs))
        val bpmOf = songs.associate { it.id to (if (it.id.substringAfter('-').toInt() % 2 == 0) 100.0 else 128.0) }
        suspend fun run(measured: (String) -> Boolean): Pair<Double, Int> {
            var ok = 0; var pairs = 0; var farKnown = 0
            repeat(25) { seed ->
                val cache = AudioAnalysisCache(file = null)
                bpmOf.filterKeys(measured).forEach { (id, bpm) -> cache.put(metrics(id, bpm)) }
                val dj = Dj(Profile(pl, emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(seed), analysisCache = cache)
                val seq = ArrayList<String>()
                var t = dj.start()
                while (t != null && seq.size < 8) { seq += t.id; t = dj.next() }
                seq.zipWithNext().forEach { (x, y) ->
                    if (!measured(x) || !measured(y)) return@forEach
                    pairs++
                    if (bpmOf[x] == bpmOf[y]) ok++ else farKnown++
                }
            }
            return ok.toDouble() / pairs.coerceAtLeast(1) to farKnown
        }
        val (all, _) = run { true }
        assertTrue("con todo medido: $all", all >= 0.95)
        // Un tercio medido: las medidas que se suceden casi siempre encajan.
        val (third, far) = run { id -> id.substringAfter('-').toInt() % 3 == 0 || id.substringAfter('-').toInt() <= 2 }
        assertTrue("con un tercio medido: $third ($far lejanas)", third >= 0.9)
    }

    /**
     * Escucha del 25/11: «el DJ cambia mucho de género o pone canciones muy diferentes». El tempo filtraba antes que el
     * estilo: si solo encajaba en tempo una canción de otro género de la tanda, salía esa. Aquí tras un tema de trap a 128
     * solo encajan en tempo las de electrónica (128); las de trap (tres artistas) van a 100. Tiene que seguir el trap.
     */
    @Test
    fun theStyleComesBeforeTheTempo() = runBlocking {
        val trapArtists = listOf("duki", "quevedo", "bzrp")
        val trap = trapArtists.flatMap { a -> (1..6).map { Heard("$a-$it", "$a $it", a, null, a) } }
        val edm = (1..6).map { Heard("edm-$it", "Edm $it", "edm", null, "edm") }
        val pl = listOf(LocalPlaylist("mix", "Mix", trap + edm))
        val genre = { t: Track -> if (t.artist == "edm") "Electrónica" else "Trap" }
        var otherStyle = 0
        var picks = 0
        repeat(20) { seed ->
            val cache = AudioAnalysisCache(file = null)
            trap.forEach { cache.put(metrics(it.id, if (it.id == "duki-1") 128.0 else 100.0)) }
            edm.forEach { cache.put(metrics(it.id, 128.0)) }
            val dj = Dj(Profile(pl, emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(seed),
                analysisCache = cache, genreOf = genre)
            dj.startFrom(Track("duki-1", "duki 1", listOf("duki"), listOf("duki")))
            // La primera tras la semilla: la única que encaja en tempo es de electrónica.
            val t = dj.next() ?: return@repeat
            // Solo dentro de la tanda de trap: cambiar de tanda (y de estilo) al acabarla es lo esperado.
            if (dj.tandaOf(t.id) != "Trap") return@repeat
            picks++
            if (t.artist == "edm") otherStyle++
        }
        assertTrue("sin elecciones en la tanda", picks >= 15)
        assertTrue("de otro estilo dentro de la tanda: $otherStyle de $picks", otherStyle <= picks / 5)
    }

    @Test
    fun artistWithOnlyIncompatibleSongsDoesNotWinOnTempoAlone() = runBlocking {
        // Una lista mixta, sin etiquetas de género. Elegir artista antes de mirar el sonido
        // dejaba a la canción compatible fuera del sorteo cuando cada artista tenía un solo tema.
        val songs = listOf("inicio", "suave", "calma", "fuerte", "duro", "ruido").map {
            Heard(it, "Tema $it", it, null, it)
        }
        val cache = AudioAnalysisCache(file = null)
        val similar = setOf("inicio", "suave", "calma")
        for (song in songs) {
            val hard = song.id !in similar
            val m = metrics(song.id, if (hard || song.id == "inicio") 128.0 else 104.0)
            cache.put(m.copy(bars = m.bars.map { it.copy(
                drumEnergy = if (hard) 0.95 else 0.1,
                harshness = if (hard) 0.9 else 0.1,
            ) }))
        }
        val lists = listOf(LocalPlaylist("mix", "Mix", songs))
        val choices = (0 until 24).map { seed ->
            val dj = Dj(Profile(lists, emptyList(), emptyList(), emptyList(), now, utc), noCatalog,
                Memory(null), this, Random(seed), analysisCache = cache)
            dj.startFrom(Track("inicio", "Tema inicio", listOf("inicio"), listOf("inicio")))
            checkNotNull(dj.next()).id
        }
        assertTrue("Selecciones: $choices", choices.all { it in similar })
    }

    @Test
    fun noStyleMatchStillAllowsTheOnlyRemainingArtist() = runBlocking {
        val songs = listOf("inicio", "otro").map { Heard(it, "Tema $it", it, null, it) }
        val dj = Dj(Profile(listOf(LocalPlaylist("mix", "Mix", songs)), emptyList(), emptyList(), emptyList(), now, utc),
            noCatalog, Memory(null), this, Random(7), genreOf = { if (it.id == "inicio") "Rock" else "Pop" })
        dj.startFrom(Track("inicio", "Tema inicio", listOf("inicio"), listOf("inicio")))
        assertEquals("otro", dj.next()?.id)
    }

    @Test
    fun theKickKeepsImprovingAsMoreOfTheSongIsHeard() {
        val dir = Files.createTempDirectory("oto-tempo-kick").toFile()
        try {
            val file = File(dir, "audio-analysis.json")
            // v4 entera sin bombo medido.
            file.writeText(JSONObject().put("k", metrics("k", 100.0, kick = -1.0).toJson().put("v", 4)).toString())
            val cache = AudioAnalysisCache(file)
            // La intro (8 compases) sin bombo…
            cache.put(metrics("k", 100.0, kick = 0.0, analyzedMs = 20_000L, bars = 8))
            assertEquals(0.0, cache.tempoProfile("k")!!.kickShare, 0.0)
            // …y luego más canción, ya con bombo: manda el que oyó más compases, aunque el tempo siga siendo el entero.
            cache.put(metrics("k", 100.0, kick = 0.6, analyzedMs = 60_000L, bars = 24))
            val p = cache.tempoProfile("k")!!
            assertTrue(p.wholeSong)
            assertEquals(1.0, p.kickShare, 0.0)
            assertEquals(DjTempoMatch.TempoFit.Fits, DjTempoMatch.tempoVerdict(profile("a", 100.0), p).fit)
            // Persistido con su procedencia.
            cache.save()
            assertEquals(1.0, AudioAnalysisCache(file).tempoProfile("k")!!.kickShare, 0.0)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun withoutCandidatesAndAVetoedOriginalTheQueueIsStillPublished() = runBlocking {
        // Biblioteca mínima: la semilla, tres en cola y una de repuesto.
        val songs = listOf("s", "q1", "q2", "q3", "spare").mapIndexed { i, id -> Heard(id, "Tema $id", "Art $i", null, "art$i") }
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(listOf(LocalPlaylist("p", "P", songs)), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(1), analysisCache = cache)
        assertNotNull(dj.start())
        val q = dj.prepareNextUp(3).map { it.track }
        assertEquals(3, q.size)
        cache.put(metrics(q[0].id, 100.0))
        cache.put(metrics(q[1].id, 100.0))
        val original = q[2]
        cache.put(metrics(original.id, 130.0))
        val first = dj.retuneUpcomingTempo(3)!!
        val spare = first.replacement!!
        // El usuario veta la original (apartada) y la de repuesto tampoco encaja: no queda nada.
        dj.vetoNextUp(original.id, 3)
        cache.put(metrics(spare.id, 130.0))
        val second = dj.retuneUpcomingTempo(3)
        assertNotNull("si la cola se recorta hay que devolverlo para publicarla", second)
        assertNull(second!!.replacement)
        val left = dj.nextUp().map { it.track.id }
        assertEquals(second.nextUp.map { it.track.id }, left)
        assertFalse(left.contains(spare.id))
        assertFalse(left.contains(original.id))
        assertEquals(listOf(q[0].id, q[1].id), left)
    }

    @Test
    fun aPartialIncomingIsOnlyDiscardedWithReliableEvidence() {
        val a = profile("a", 100.0)
        // Intro de 8 compases sin bombo: aún no.
        val intro = DjTempoMatch.profileOf(metrics("b", 100.0, kick = 0.0, analyzedMs = 20_000L, bars = 8))!!
        assertEquals(DjTempoMatch.TempoFit.Unknown, DjTempoMatch.tempoVerdict(a, intro).fit)
        // 16 compases sin bombo: ya sí.
        val longer = DjTempoMatch.profileOf(metrics("b", 100.0, kick = 0.0, analyzedMs = 40_000L, bars = 16))!!
        assertEquals(DjTempoMatch.TempoFit.NoKick, DjTempoMatch.tempoVerdict(a, longer).fit)
        // Tempo lejos con pulso flojo a medias: se espera.
        val shaky = DjTempoMatch.profileOf(metrics("b", 130.0, confidence = 0.36, analyzedMs = 60_000L))!!
        assertEquals(DjTempoMatch.TempoFit.Unknown, DjTempoMatch.tempoVerdict(a, shaky).fit)
        val sure = DjTempoMatch.profileOf(metrics("b", 130.0, confidence = 0.7, analyzedMs = 60_000L))!!
        assertEquals(DjTempoMatch.TempoFit.TempoFar, DjTempoMatch.tempoVerdict(a, sure).fit)
    }

    @Test
    fun anOldWholeTempoDoesNotMakeAShortKickIntroFinal() {
        val dir = Files.createTempDirectory("oto-tempo-kw").toFile()
        try {
            val file = File(dir, "audio-analysis.json")
            file.writeText(JSONObject().put("i", metrics("i", 100.0, kick = -1.0).toJson().put("v", 4)).toString())
            val cache = AudioAnalysisCache(file)
            // Intro nueva de 8 compases sin bombo, sobre un tempo entero viejo.
            cache.put(metrics("i", 100.0, kick = 0.0, analyzedMs = 20_000L, bars = 8))
            val p = cache.tempoProfile("i")!!
            assertTrue("el tempo es de la entera", p.wholeSong)
            assertFalse("el bombo no", p.kickWhole)
            // Como entrante: aún no se da por «sin bombo» (hacen falta 16 compases a medias).
            assertEquals(DjTempoMatch.TempoFit.Unknown, DjTempoMatch.tempoVerdict(profile("a", 100.0), p).fit)
            // Como saliente: no cierra el hueco.
            assertEquals(DjTempoMatch.TempoFit.TempoFar, DjTempoMatch.tempoVerdict(p, profile("b", 130.0)).fit)
            // Y se guarda así.
            cache.save()
            assertFalse(AudioAnalysisCache(file).tempoProfile("i")!!.kickWhole)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aReviewCanBeUndoneWhenWhatPlaysMoves() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(51), analysisCache = cache)
        val playing = dj.start()!!
        val q = dj.prepareNextUp(3).map { it.track }
        cache.put(metrics(playing.id, 100.0))
        cache.put(metrics(q[0].id, 100.0))
        cache.put(metrics(q[1].id, 100.0))
        cache.put(metrics(q[2].id, 130.0))
        val checkpoint = dj.tempoCheckpoint()
        // La revisión cambia la 3.ª (en el PC, D)…
        val swap = dj.retuneUpcomingTempo(3, protect = setOf(playing.id, q[0].id, q[1].id))
        assertEquals(q[2].id, swap!!.removed.id)
        // …y mientras tanto «Siguiente» dos veces: lo que suena se movió, se deshace todo.
        assertTrue(dj.rollbackTempo(checkpoint))
        assertEquals(q.map { it.id }, dj.nextUp().map { it.track.id })
        // La deshecha no cuenta como intento ni aparta a nadie: repetida, quita la misma y es el intento 1.
        val again = dj.retuneUpcomingTempo(3, protect = setOf(playing.id, q[0].id, q[1].id))
        assertEquals(q[2].id, again!!.removed.id)
        assertEquals(1, again.attempt)
        // Con algo ya confirmado entretanto, el punto de control ya no vale.
        val stale = dj.tempoCheckpoint()
        dj.next()
        assertFalse(dj.rollbackTempo(stale))
    }

    @Test
    fun theChoiceUsesTheSameKickAndPulseRulesAsTheReview() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(61), analysisCache = cache)
        val playing = dj.start()!!
        cache.put(metrics(playing.id, 100.0))
        fun t(id: String) = Track(id, id, listOf("x"), listOf("x"), seconds = 200)
        val good = dj.tempoFitOf(t("good").also { cache.put(metrics(it.id, 100.0)) })
        // Intro de 8 compases sin bombo: la revisión aún espera; la elección no la hunde.
        val intro = dj.tempoFitOf(t("intro").also { cache.put(metrics(it.id, 100.0, kick = 0.0, analyzedMs = 20_000L, bars = 8)) })
        // 16 compases o entera sin bombo: ya es «sin bombo» en las dos.
        val noKick = dj.tempoFitOf(t("nokick").also { cache.put(metrics(it.id, 100.0, kick = 0.0)) })
        // Entera sin pulso (bpm 0) frente a sin medir.
        val noPulse = dj.tempoFitOf(t("nopulse").also { cache.put(AudioMetrics(trackId = it.id, bpm = null, durationMs = 200_000L, analyzedMs = 200_000L)) })
        val unknown = dj.tempoFitOf(t("unknown"))
        assertTrue("intro $intro ≈ buena $good", intro >= good * 0.85)
        assertTrue("sin bombo $noKick < intro $intro", noKick < intro * 0.6)
        assertEquals(0.6, noPulse, 1e-9)
        assertEquals(0.78, unknown, 1e-9)
    }

    /** Canción entera con compases de 200 s, tono [camelot] seguro y bombo según dónde cae cada compás. */
    private fun wholeSong(id: String, bpm: Double, camelot: String = "8A", kickAt: (Long) -> Double = { 0.6 }): AudioMetrics {
        val beat = 60_000.0 / bpm
        val bars = (0 until (200_000.0 / (4 * beat)).toInt()).map { i ->
            val s = (i * 4 * beat).toLong()
            BarFeature(startMs = s, endMs = (s + 4 * beat).toLong(), kickOnBeat = kickAt(s))
        }
        return metrics(id, bpm).copy(camelot = camelot, keyConfidence = 0.9, bars = bars)
    }

    /**
     * Prueba de Iago del 23/11 («pila de fundidos normales en DJ rápido») y simulación con sus 477 canciones analizadas:
     * eligiendo solo por tempo cuadraba el 25 % de las mezclas; casi todo lo demás lo cerraban el tono (armonía < 0,45)
     * y la falta de bombo donde entra la siguiente. Con las tres cosas, el 47 %. En DJ rápido la revisión de la cola
     * aparta también esas.
     */
    @Test
    fun inFastModeAKeyClashIsSwappedLikeAFarTempo() = runBlocking {
        for (mode in listOf(DjMode.Normal, DjMode.Adhd)) {
            val cache = AudioAnalysisCache(file = null)
            val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(5), mode = mode, analysisCache = cache)
            assertNotNull(dj.start())
            val (first, second, third) = dj.prepareNextUp(3).map { it.track }
            cache.put(wholeSong(first.id, 100.0))
            cache.put(wholeSong(second.id, 100.0, camelot = "8A"))
            cache.put(wholeSong(third.id, 101.0, camelot = "2B"))
            val swap = dj.retuneUpcomingTempo(3)
            if (mode == DjMode.Normal) {
                assertNull("el DJ normal no cambia por tono", swap)
            } else {
                assertNotNull(swap)
                assertEquals(third.id, swap!!.removed.id)
                assertEquals(DjTempoMatch.TempoFit.KeyClash, swap.verdict.fit)
                assertTrue(swap.describe(), swap.describe().contains("tono"))
            }
        }
    }

    @Test
    fun inFastModeASongWithoutKickWhereItEntersIsSwapped() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(5), mode = DjMode.Adhd, analysisCache = cache)
        assertNotNull(dj.start())
        val queue = dj.prepareNextUp(3)
        val (first, second, third) = queue.map { it.track }
        val entry = queue[2].adhdSegment?.startMs ?: 0L
        cache.put(wholeSong(first.id, 100.0))
        cache.put(wholeSong(second.id, 100.0))
        // Bombo en casi toda la canción (la revisión por tempo la daba por buena), pero no donde entra.
        cache.put(wholeSong(third.id, 100.0) { at -> if (at in (entry - 2_000L)..(entry + 10_000L)) 0.0 else 0.7 })
        val swap = dj.retuneUpcomingTempo(3)
        assertNotNull(swap)
        assertEquals(third.id, swap!!.removed.id)
        assertEquals(DjTempoMatch.TempoFit.NoKick, swap.verdict.fit)
    }

    @Test
    fun inFastModeTheChoiceAlsoLooksAtKeyAndKickWhereItEnters() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        val dj = Dj(Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc), noCatalog, Memory(null), this, Random(61), mode = DjMode.Adhd, analysisCache = cache)
        val playing = dj.start()!!
        cache.put(wholeSong(playing.id, 100.0, camelot = "8A"))
        fun t(id: String) = Track(id, id, listOf("x"), listOf("x"), seconds = 200)
        val good = dj.tempoFitOf(t("good").also { cache.put(wholeSong(it.id, 100.0, camelot = "9A")) })
        val clash = dj.tempoFitOf(t("clash").also { cache.put(wholeSong(it.id, 100.0, camelot = "2B")) })
        // Bombo en casi toda la canción, salvo donde empieza su trozo.
        val quiet = t("quiet")
        val entry = quiet.adhdSegment(audio = wholeSong(quiet.id, 100.0))?.startMs ?: 0L
        val quietSong = wholeSong(quiet.id, 100.0) { at -> if (at in (entry - 2_000L)..(entry + 10_000L)) 0.0 else 0.7 }
        assertEquals("el trozo no se mueve por el bombo", entry, quiet.adhdSegment(audio = quietSong)?.startMs ?: 0L)
        cache.put(quietSong)
        val quietEntry = dj.tempoFitOf(quiet)
        val unknown = dj.tempoFitOf(t("unknown"))
        assertTrue("tono que choca $clash < sin medir $unknown < buena $good", clash < unknown && unknown < good)
        assertTrue("sin bombo al entrar $quietEntry < sin medir $unknown", quietEntry < unknown)
    }
}
