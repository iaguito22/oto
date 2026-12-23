package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

/**
 * El servicio de Android elige en un hilo propio (selector del Club, revisión por tempo) mientras el principal avisa de
 * cada cambio de canción (lo oído, lo que se consume de la cola, el puente bloqueado). Saltar muchas seguidas cruzaba los
 * dos y rompía el DJ (ConcurrentModificationException en el móvil, 20/12/2026).
 */
class DjConcurrencyTest {
    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 6, 15, 16, 0, 0, 0, utc).toInstant().toEpochMilli()

    private val noCatalog = object : Catalog {
        override suspend fun artist(id: String): ArtistInfo? = null
        override suspend fun songs(info: ArtistInfo): List<Track> = emptyList()
        override suspend fun radio(id: String): List<Track> = emptyList()
        override suspend fun find(name: String): String? = null
    }

    private val artists = (1..24).map { "art$it" }

    private fun lists() = listOf(
        LocalPlaylist(
            "club",
            "Club",
            artists.flatMap { a -> (1..12).map { i -> Heard("$a-$i", "${a.uppercase()} $i", a, null, a) } },
        ),
    )

    private fun metrics(id: String, bpm: Double): AudioMetrics {
        val beat = 60_000.0 / bpm
        val barMs = (4 * beat).toLong()
        return AudioMetrics(
            trackId = id,
            bpm = bpm,
            bpmConfidence = 0.9,
            integratedLufs = -10.0,
            camelot = "8A",
            keyConfidence = 0.85,
            beatStrength = 0.7,
            firstSoundMs = 100L,
            durationMs = 200_000L,
            analyzedMs = 200_000L,
            analyzedAt = now,
            beatGrid = (0 until (200_000 / beat).toInt()).map { (it * beat).toLong() },
            bars = (0 until 60).map { i ->
                BarFeature(
                    startMs = i * barMs, endMs = (i + 1) * barMs, lufs = -10.0, lowRms = 0.40, midRms = 0.35,
                    highRms = 0.20, drumEnergy = 0.65, harshness = 0.28, kickOnBeat = 0.75,
                )
            },
        )
    }

    @Test
    fun skippingFastWhileTheDjChoosesDoesNotBreakIt() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        for (a in artists) for (i in 1..12) cache.put(metrics("$a-$i", if (i % 2 == 0) 100.0 else 140.0))
        val profile = Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc)
        val djScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dj = Dj(profile, noCatalog, Memory(null), djScope, Random(7), mode = DjMode.Club,
            analysisCache = cache, genreOf = { "Club" })
        val failure = AtomicReference<Throwable?>(null)
        var playing = dj.start()!!.id
        dj.prepareNextUp(3)
        // El hilo del DJ: rellena, sortea candidatas y revisa por tempo sin parar, como el servicio tras cada salto.
        val worker = djScope.launch {
            try {
                while (isActive) {
                    dj.prepareNextUp(3)
                    dj.selectionShortlist(setOf(playing))
                    dj.retuneUpcomingTempo(3, protect = setOf(playing))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                failure.set(e)
            }
        }
        // El principal: salta canciones muy deprisa (lo que hace el servicio en cada cambio de canción).
        try {
            val until = System.nanoTime() + 2_000_000_000L
            while (System.nanoTime() < until && failure.get() == null) {
                val up = dj.nextUp()
                val next = up.firstOrNull()?.track?.id ?: continue
                dj.heard(playing, 2_000L, 200_000L)
                dj.lockBridge(up.getOrNull(1)?.track?.id)
                dj.consumeUpcomingThrough(next)
                dj.tandaOf(next)
                dj.reasonOf(next)
                dj.picks.lastOrNull { it.track.id == next }
                playing = next
            }
        } catch (e: Throwable) {
            failure.compareAndSet(null, e)
        } finally {
            worker.cancel()
            djScope.cancel()
        }
        assertNull("el DJ se rompió: ${failure.get()?.stackTraceToString()}", failure.get())
    }

    /**
     * El plan del puente se calcula en el hilo principal del móvil (el fundido lo mira en cada vistazo) y su planificador
     * es enorme: en el Nothing va interpretado y tarda (20/12/2026). Con el candado tomado, el hilo del DJ esperaba a ese
     * plan, y el principal se quedaba esperando a cualquier elección larga del Club. Solo se toma para leer lo del DJ: la
     * letra en caché y el planificador van sin él.
     */
    @Test
    fun theBridgePlanDoesNotHoldTheDjLock() = runBlocking {
        val cache = AudioAnalysisCache(file = null)
        for (a in artists) for (i in 1..12) cache.put(metrics("$a-$i", if (i % 2 == 0) 100.0 else 140.0))
        val profile = Profile(lists(), emptyList(), emptyList(), emptyList(), now, utc)
        val djScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val other = Executors.newSingleThreadExecutor()
        val probing = AtomicBoolean(false)
        val probed = AtomicBoolean(false)
        val blocked = AtomicReference<String?>(null)
        lateinit var dj: Dj
        dj = Dj(profile, noCatalog, Memory(null), djScope, Random(7), mode = DjMode.Club,
            analysisCache = cache, genreOf = { "Club" },
            lyricsPeek = { _ ->
                if (probing.get()) {
                    probed.set(true)
                    // Otro hilo (el del DJ) tiene que poder leer la cola mientras se planifica el puente.
                    try {
                        other.submit<Unit> { dj.nextUp() }.get(2, TimeUnit.SECONDS)
                    } catch (e: TimeoutException) {
                        blocked.set("el plan del puente tiene tomado el candado del DJ")
                    }
                }
                null
            })
        try {
            val first = dj.start()!!
            val up = dj.prepareNextUp(3)
            probing.set(true)
            dj.prepareTransitionPlan(first, up.first().track, 200_000L, 8_000L, autoLength = true, incomingDurationMs = 200_000L)()
            probing.set(false)
            assertTrue("no se miró la letra al planificar", probed.get())
            assertNull(blocked.get())
        } finally {
            other.shutdownNow()
            djScope.cancel()
        }
    }
}
