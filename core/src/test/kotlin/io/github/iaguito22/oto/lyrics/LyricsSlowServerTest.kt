package io.github.iaguito22.oto.lyrics

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException

/** Un servidor de letras que tarda o no contesta. El tiempo es virtual: nada espera de verdad. */
@OptIn(ExperimentalCoroutinesApi::class)
class LyricsSlowServerTest {
    private val asked = ArrayList<String>()

    /** [plan]: por servidor, lo que tarda y lo que contesta («word», «line», null = 404, un número = error HTTP). */
    private fun TestScope.servers(plan: Map<String, Pair<Long, String?>>) = LyricsPlusServers(listOf("a", "b"), { currentTime }) { url ->
        val host = url.removePrefix("https://").substringBefore('/')
        asked += host
        val (ms, body) = plan.getValue(host)
        if (ms >= 9000) { delay(9000); throw IOException("timeout") }
        delay(ms)
        if (body?.toIntOrNull() != null) throw IOException("HTTP $body")
        body?.let { """{"host":"$host","type":"$it"}""" }
    }
    private suspend fun LyricsPlusServers.go(onQuota: () -> Unit = {}) = ask("/x", onQuota) { it.optString("type") == "word" }?.optString("host")

    @Test fun aHealthyServerIsAskedAlone() = runTest {
        for (ms in listOf(300L, 1000L, 2400L)) assertEquals("a", servers(mapOf("a" to (ms to "word"), "b" to (0L to "word"))).go())
        assertEquals(listOf("a", "a", "a"), asked)
    }

    @Test fun aMuteServerDoesNotHoldTheLyricsAndIsNotLeftAsDown() = runTest {
        val s = servers(mapOf("a" to (9000L to null), "b" to (300L to "word")))
        assertEquals("b", s.go())
        assertEquals(LyricsPlusServers.BACKUP_MS + 300, currentTime)
        val before = currentTime
        assertEquals("b", s.go())
        assertEquals("la siguiente empieza por el que contesta", 300L, currentTime - before)
        assertEquals(listOf("a", "b", "b"), asked)
    }

    @Test fun aCancelledServerIsStillUsedAsBackup() = runTest {
        val plan = mutableMapOf("a" to (5000L to "word"), "b" to (300L to "word"))
        val s = servers(plan)
        assertEquals("b", s.go())
        plan["b"] = 0L to "500"
        assertEquals("a", s.go())
    }

    @Test fun aSlowServerStillDecidesOverAWorseBackup() = runTest {
        for (ms in listOf(3000L, 5000L, 8000L)) for (backup in listOf(null, "line", "500", "429"))
            assertEquals("$ms ms, respaldo $backup", "a", servers(mapOf("a" to (ms to "word"), "b" to (100L to backup))).go())
    }

    @Test fun withoutTheFirstTheBackupDecidesAsAlways() = runTest {
        assertEquals("b", servers(mapOf("a" to (9000L to null), "b" to (100L to "line"))).go())
        assertNull(servers(mapOf("a" to (9000L to null), "b" to (100L to null))).go())
        assertEquals("b", servers(mapOf("a" to (100L to "500"), "b" to (100L to "word"))).go())
        assertNull("su 404 vale: no se pregunta al otro", servers(mapOf("a" to (100L to null), "b" to (100L to "word"))).go())
        val both = servers(mapOf("a" to (9000L to null), "b" to (9000L to null)))
        repeat(2) { assertTrue(runCatching { both.go() }.exceptionOrNull() is IOException) }
    }

    @Test fun waitingForTheQuotaDoesNotSpendTheOther() = runTest {
        var n = 0; var quota = 0
        val s = LyricsPlusServers(listOf("a", "b"), { currentTime }) { url ->
            asked += url; delay(300)
            if (n++ == 0) throw IOException("HTTP 429") else """{"host":"a","type":"word"}"""
        }
        assertEquals("a", s.go { quota++ })
        assertEquals(1, quota)
        assertEquals(listOf("https://a/x", "https://a/x"), asked)
    }

    // ---- Qué fuente gana

    private fun synced(source: String) = Lyrics.Synced(listOf(Line(1000, 2000, listOf(Word(1000, 2000, "hola", false)))), source)
    private val apple = synced("Apple Music")
    private val netease = synced("NetEase")
    private val q = LyricsQuery("a", "Canción", "Alguien", null, 200_000)

    private fun TestScope.sources(lpMs: Long, neMs: Long, lp: Lyrics? = apple, ne: Lyrics? = netease, quota: Boolean = false) = LyricsSource.Sources(
        lyricsPlus = { _, _, onQuota -> if (quota) onQuota(); delay(lpMs); if (lpMs >= 9000) throw IOException("timeout"); lp?.let { LyricsSource.Hit(it, 0) } },
        netease = { _, _ -> delay(neMs); ne },
        lrclib = { _, _ -> null },
        youtube = { null },
        dispatcher = StandardTestDispatcher(testScheduler),
    )

    @Test fun aSlowNetworkGivesTheSameLyricsWithoutAProvisionalOne() = runTest {
        // NetEase son dos peticiones: con la red entera lenta llega después.
        for (lat in listOf(300L, 1000L, 3000L, 5000L)) {
            val r = LyricsSource.fetchEarly(q, emptySet(), sources(lat, lat * 2))
            assertEquals("$lat ms", apple, r.lyrics)
            assertNull(r.better)
        }
    }

    @Test fun ifOnlyLyricsPlusIsSlowItsLyricsStillArrive() = runTest {
        for (ms in listOf(1000L, 3000L)) assertEquals("$ms ms", apple, LyricsSource.fetchEarly(q, emptySet(), sources(ms, 600)).lyrics)
        val start = currentTime
        val r = LyricsSource.fetchEarly(q, emptySet(), sources(5000, 600))
        assertEquals(netease, r.lyrics)
        assertEquals(600 + LyricsSource.LP_EXTRA_MS, currentTime - start)
        assertEquals(apple, r.settled().lyrics)
        assertEquals(5000L, currentTime - start)
    }

    @Test fun aMuteLyricsPlusLeavesNetEase() = runTest {
        val r = LyricsSource.fetchEarly(q, emptySet(), sources(9000, 600))
        assertEquals(3100L, currentTime)
        assertEquals(LyricsSource.Fetched(netease, true), r.settled())
    }

    @Test fun nothingProvisionalWithTheQuotaSpentOrWithoutWordTimes() = runTest {
        assertEquals(apple, LyricsSource.fetchEarly(q, emptySet(), sources(5600, 600, quota = true)).lyrics)
        assertEquals(apple, LyricsSource.fetchEarly(q, emptySet(), sources(5000, 600, ne = null)).lyrics)
        assertEquals("sin duración no se puede cotejar", apple, LyricsSource.fetchEarly(q.copy(durationMs = 0), emptySet(), sources(5000, 600)).lyrics)
    }

    @Test fun leavingTheSongStopsTheSearch() = runTest {
        var finished = false
        val from = LyricsSource.Sources({ _, _, _ -> delay(5000); finished = true; null }, { _, _ -> delay(600); netease }, { _, _ -> null }, { null }, StandardTestDispatcher(testScheduler))
        val job = async { LyricsSource.fetchEarly(q, emptySet(), from) }
        delay(1000); job.cancel(); delay(10_000)
        assertFalse(finished)
    }

    // ---- La provisional en LyricsStore

    private fun <T> withStore(better: CompletableDeferred<LyricsSource.Fetched?>, block: suspend CoroutineScope.(LyricsStore, File) -> T) = runBlocking {
        val dir = kotlin.io.path.createTempDirectory("letras").toFile()
        try { block(LyricsStore(dir) { _, _ -> LyricsSource.Fetched(netease, true, better) }, dir) } finally { dir.deleteRecursively() }
    }

    @Test fun theStoreSwapsTheProvisionalLyricsAndTellsThePlayer() {
        val better = CompletableDeferred<LyricsSource.Fetched?>()
        withStore(better) { store, dir ->
            assertEquals(netease, store.get(q).lyrics)
            store.put("a", netease) // El reproductor la vuelve a guardar al recibirla.
            assertEquals("la vista ya la enseña", netease, store.peek("a"))
            assertNull("el DJ no planifica con la provisional", store.peekAligned("a"))
            assertFalse("no consta como definitiva mientras espera", store.get(q).final)
            assertFalse("al disco solo va la definitiva", File(dir, "a.json").exists())
            val told = async(start = CoroutineStart.UNDISPATCHED) { store.updates.first() }
            better.complete(LyricsSource.Fetched(apple, true))
            assertEquals("a", withTimeout(5000) { told.await() })
            assertEquals(apple, store.peek("a"))
            assertEquals(apple, store.peekAligned("a"))
            assertTrue(store.get(q).final)
            assertEquals(apple, LyricsStore(dir) { _, _ -> error("ya está guardada") }.get(q).lyrics)
        }
    }

    @Test fun theProvisionalLyricsAreSavedIfNothingBetterComes() {
        withStore(CompletableDeferred(null as LyricsSource.Fetched?)) { store, dir ->
            store.get(q)
            withTimeout(5000) { while (store.peekAligned("a") != netease) delay(10) }
            withTimeout(5000) { while (LyricsStore(dir) { _, _ -> LyricsSource.Fetched(null, false) }.cached("a") != netease) delay(10) }
        }
    }

    @Test fun aFailedBetterStillUnblocksTheDj() {
        val better = CompletableDeferred<LyricsSource.Fetched?>()
        withStore(better) { store, _ ->
            store.get(q)
            assertNull(store.peekAligned("a"))
            better.completeExceptionally(IOException("fallo tardío"))
            withTimeout(5000) { while (store.peekAligned("a") != netease) delay(10) }
            assertEquals(netease, store.peek("a"))
        }
    }

    @Test fun allHealthyServersReturnTheSameResultWithoutProvisional() = runTest {
        val r = LyricsSource.fetchEarly(q, emptySet(), sources(lpMs = 200, neMs = 150))
        assertEquals(apple, r.lyrics)
        assertTrue(r.final)
        assertNull(r.better)
    }

    @Test fun discardingWaitsForTheFinalOne() {
        withStore(CompletableDeferred(LyricsSource.Fetched(apple, true))) { store, _ ->
            store.discard(q, synced("LRCLIB"))
            assertEquals(apple, store.peek("a"))
        }
    }
}
