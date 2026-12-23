package io.github.iaguito22.oto.desktop.playback

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.dj.ArtistInfo
import io.github.iaguito22.oto.dj.Catalog
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.Play
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.Track
import io.github.iaguito22.oto.dj.toTrack
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.playback.ResumeState
import io.github.iaguito22.oto.playback.Source
import io.github.iaguito22.oto.remote.LinkPlayer
import io.github.iaguito22.oto.remote.LinkedPlayback
import io.github.iaguito22.oto.remote.toJson
import io.github.iaguito22.oto.toHeard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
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

class DesktopDjConnectionTest {
    private fun withSeededPlayer(test: suspend (DesktopPlayerConnection, List<SongItem>) -> Unit) {
        val root = Files.createTempDirectory("oto-dj-conn").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        OtoDirs.init(root, File(root, "cache"))
        val prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "prefs.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "lists.preferences_pb") }),
        )
        val plays = Plays(File(root, "plays"))
        val offlineCatalog = object : Catalog {
            override suspend fun artist(id: String): ArtistInfo? = null
            override suspend fun songs(info: ArtistInfo): List<Track> = emptyList()
            override suspend fun radio(id: String): List<Track> = emptyList()
            override suspend fun find(name: String): String? = null
        }
        val player = DesktopPlayerConnection(
            prefs = prefs,
            plays = plays,
            djCatalog = offlineCatalog,
            lyricsStore = LyricsStore(File(root, "lyrics")),
            downloads = DesktopDownloads(prefs, scope),
            scope = scope,
        )
        try {
            runBlocking {
                val now = System.currentTimeMillis()
                val rock = (1..9).map { idx ->
                    Heard("rock-$idx", "Rock $idx", "Band Rock", null, "art-rock")
                }
                val chill = (1..9).map { idx ->
                    Heard("chill-$idx", "Chill $idx", "Band Chill", null, "art-chill")
                }
                val jazz = (1..6).map { idx ->
                    Heard("jazz-$idx", "Jazz $idx", "Band Jazz", null, "art-jazz")
                }
                prefs.createPlaylist("Rock List", rock)
                prefs.createPlaylist("Chill List", chill)
                prefs.createPlaylist("Jazz List", jazz)
                val genreJson = JSONObject()
                rock.forEach { h ->
                    val t = h.toTrack()
                    genreJson.put("s:${t.key}", JSONArray().put("Rock").put(now))
                    genreJson.put("a:${t.who}", JSONArray().put("Rock").put(now))
                }
                chill.forEach { h ->
                    val t = h.toTrack()
                    genreJson.put("s:${t.key}", JSONArray().put("Chill").put(now))
                    genreJson.put("a:${t.who}", JSONArray().put("Chill").put(now))
                }
                jazz.forEach { h ->
                    val t = h.toTrack()
                    genreJson.put("s:${t.key}", JSONArray().put("Jazz").put(now))
                    genreJson.put("a:${t.who}", JSONArray().put("Jazz").put(now))
                }
                File(root, "dj-genres.json").writeText(genreJson.toString())
                (rock + chill + jazz).forEachIndexed { idx, h ->
                    prefs.setLiked(h, true)
                    prefs.addHeard(h)
                    plays.add(
                        Play(
                            id = h.id,
                            title = h.title,
                            artist = h.artist,
                            artistId = h.artistId,
                            at = now - (idx + 1) * 3_600_000L,
                            ms = 180_000L,
                            dur = 190_000L,
                        ),
                    )
                }
                val songs = (rock + chill + jazz).map { h ->
                    SongItem(
                        id = h.id,
                        title = h.title,
                        artists = listOf(Artist(name = h.artist, id = h.artistId)),
                        duration = 190,
                        thumbnail = "",
                        explicit = false,
                    )
                }
                test(player, songs)
            }
        } finally {
            runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
            root.deleteRecursively()
        }
    }

    @Test
    fun `playDjFrom starts on seed, populates 3 nextUp picks, and playDjFullOnce clears ADHD segment`() = withSeededPlayer { player, songs ->
        val seed = songs.first()
        var failed = false
        player.playDjFrom(seed, DjMode.Adhd) { failed = true }

        withTimeout(10_000L) {
            player.djActive.first { it }
            player.state.first { it.id == seed.id }
        }
        assertFalse("playDjFrom no debería fallar con perfil local poblado", failed)
        assertFalse("mixing debe empezar en false", player.mixing.value)
        assertEquals(seed.id, player.state.value.id)
        assertEquals(DjMode.Adhd, player.djMode.value)
        assertEquals(3, player.djNextUp.value.size)
        assertEquals("Rock", player.djTanda.value)
        assertNotNull("adhdSegment debe calcularse para pistas con duración en modo ADHD", player.adhdSegment.value)

        // Oir esta entera anula el segmento actual pero mantiene modo ADHD
        player.playDjFullOnce()
        assertTrue(player.djFullOnce.value)
        assertNull(player.adhdSegment.value)
        assertEquals(DjMode.Adhd, player.djMode.value)

        // Al saltar al siguiente tema se restablece djFullOnce y djNextUp avanza
        val nextId = player.djNextUp.value.first().track.id
        player.skipTo(1)
        withTimeout(10_000L) {
            player.state.first { it.id == nextId }
        }
        assertEquals(nextId, player.state.value.id)
        assertFalse(player.djFullOnce.value)
        assertFalse(player.djNextUp.value.any { it.track.id == nextId })
    }

    @Test
    fun `vetoDjNextUp replaces vetoed item and skipDjTanda syncs djTanda with new queue head`() = withSeededPlayer { player, songs ->
        player.playDjFrom(songs.first(), DjMode.Normal) {}
        withTimeout(10_000L) {
            player.djActive.first { it }
            player.state.first { it.id == songs.first().id }
        }
        assertEquals(3, player.djNextUp.value.size)

        val vetoedId = player.djNextUp.value[1].track.id
        player.vetoDjNextUp(vetoedId)
        // Son dos StateFlow distintos: observar nextUp no implica que queue ya haya emitido.
        val (nextUpIds, futureQueueIds) = withTimeout(10_000L) {
            combine(player.djNextUp, player.queue) { picks, queue ->
                picks.map { it.track.id } to queue.drop(player.state.value.index + 1).map { it.id }
            }.first { (picks, queue) -> picks.size >= 3 && vetoedId !in picks && queue.startsWith(picks) }
        }
        assertFalse("El tema vetado no debe seguir en djNextUp", vetoedId in nextUpIds)
        assertEquals(nextUpIds, futureQueueIds.take(nextUpIds.size))

        val beforeTrackId = player.state.value.id
        val tandaBefore = player.djTanda.value
        player.skipDjTanda()
        val after = withTimeout(10_000L) {
            combine(player.state, player.djNextUp, player.queue, player.djTanda) { now, picks, queue, tanda ->
                DjQueueSnapshot(now.id, tanda, picks.map { it.track.id }, queue.drop(now.index + 1).map { it.id })
            }.first { snapshot ->
                snapshot.id != null && snapshot.id != beforeTrackId && snapshot.tanda != null &&
                    snapshot.tanda != tandaBefore && snapshot.picks.size >= 2 && snapshot.queue.startsWith(snapshot.picks)
            }
        }
        val newTrackId = after.id
        assertNotNull(newTrackId)
        assertNotNull("djTanda debe actualizarse con el género de la nueva tanda", after.tanda)
        assertNotEquals("djTanda debe cambiar de género al saltar ambiente", tandaBefore, after.tanda)
        assertFalse("djTanda no debe incluir 'Como ...'", after.tanda!!.contains("como", ignoreCase = true))
        assertTrue(
            "La cola futura tras skipDjTanda debe reflejar los nuevos nextUp",
            after.queue.startsWith(after.picks),
        )
    }

    /** El panel se titula con el origen y pinta los botones con la sesión: si no van a la par, no sale ninguno (Iago, 23/12). */
    private fun DesktopPlayerConnection.assertDj(on: Boolean) {
        assertEquals("sesión del DJ", on, djActive.value)
        assertEquals("origen DJ", on, source.value?.kind == "DJ")
    }

    @Test
    fun `lo que llega del movil sin la sesion no se presenta como DJ`() = withSeededPlayer { player, songs ->
        player.prepareTransfer(songs.take(3), 0, 0, false, source = Source("DJ", DjMode.Club.sessionName))
        player.assertDj(false)
        assertEquals(songs.take(3).map { it.id }, player.queue.value.map { it.id })
    }

    /** El móvil manda su DJ con «transfer», como hace también la 2.4.1 (sin género). */
    private fun transferDj(mode: DjMode, playing: Boolean, genre: String? = null, check: suspend (DesktopPlayerConnection, List<SongItem>, () -> Int) -> Unit) =
        withSeededPlayer { player, songs ->
            val wav = java.io.ByteArrayOutputStream().also { out ->
                val format = javax.sound.sampled.AudioFormat(48000f, 16, 1, true, false)
                javax.sound.sampled.AudioInputStream(java.io.ByteArrayInputStream(ByteArray(96_000 * 90)), format, 48000L * 90)
                    .use { javax.sound.sampled.AudioSystem.write(it, javax.sound.sampled.AudioFileFormat.Type.WAVE, out) }
            }.toByteArray()
            val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/audio") { ex -> ex.sendResponseHeaders(200, wav.size.toLong()); ex.responseBody.use { it.write(wav) } }
            server.start()
            val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
            player.resolveStream = { id, _ ->
                asked += id
                Result.success(io.github.iaguito22.oto.playback.InnerTubeXPlayer.Stream("http://127.0.0.1:${server.address.port}/audio", emptyMap(), "PRUEBA", 3600, false, 0, false,
                    -2.0, wav.size.toLong(), io.github.iaguito22.oto.playback.Quality("mp4a", 128_000, 48_000), 140, null))
            }
            val link = object : LinkPlayer {
                override fun snapshot() = JSONObject().put("id", player.state.value.id).put("buffering", player.state.value.buffering).put("duration", player.state.value.durationMs)
                override fun replace(songs: List<SongItem>, index: Int, positionMs: Long, shuffled: Boolean, manual: Set<Int>, radioSeed: String?, source: Source?) =
                    player.prepareTransfer(songs, index, positionMs, shuffled, manual, radioSeed, source)
                override fun continueDj(mode: DjMode, genre: String?) = player.continueDj(mode, genre)
                override fun seek(ms: Long) = player.seekTo(ms)
                override fun loop(on: Boolean) = player.setLoop(on)
                override fun setPlaying(on: Boolean) = player.setPlaying(on)
                override fun toggle() = Unit
                override fun next() = Unit
                override fun previous() = Unit
                override fun shuffle(on: Boolean) = Unit
                override fun queueShuffle(on: Boolean) = Unit
                override fun queueLoop(on: Boolean) = Unit
                override fun wholeTracks(on: Boolean) = Unit
                override fun skip(index: Int) = Unit
                override fun move(from: Int, to: Int) = Unit
                override fun remove(index: Int) = Unit
                override fun addToQueue(song: SongItem, next: Boolean) = Unit
                override fun volume(value: Float) = Unit
                override suspend fun like() = Unit
            }
            try {
                val state = JSONObject().put("id", songs[1].id).put("index", 1).put("position", 20_000).put("playing", playing)
                    .put("sourceKind", "DJ").put("sourceTitle", mode.sessionName).put("djGenre", genre)
                    .put("queue", JSONArray(songs.take(4).map { it.toHeard().toJson() }))
                LinkedPlayback(link).execute(JSONObject().put("action", "transfer").put("state", state))
                check(player, songs) { asked.count { it == songs[1].id } }
            } finally {
                player.setPlaying(false)
                server.stop(0)
                // El motor queda retenido hasta que muere la JVM (shutdown hook): que no arrastre el WAV.
                player.resolveStream = { _, _ -> Result.failure(java.io.IOException("prueba acabada")) }
            }
        }

    private suspend fun DesktopPlayerConnection.awaitDjQueue() {
        withTimeout(10_000L) { djActive.first { it } }
        // Son dos StateFlow: el DJ publica djNextUp un instante antes que queue.
        withTimeout(10_000L) {
            combine(djNextUp, queue, state) { picks, queue, now ->
                picks.map { it.track.id } to queue.drop(now.index + 1).map { it.id }
            }.first { (picks, upcoming) -> picks.size == 3 && picks == upcoming }
        }
        assertDj(true)
    }

    @Test
    fun `un DJ traido del movil sigue siendo DJ sin reiniciar la cancion`() = transferDj(DjMode.Club, playing = false) { player, songs, loads ->
        player.awaitDjQueue()
        assertEquals(DjMode.Club, player.djMode.value)
        assertEquals(songs[1].id, player.state.value.id)
        assertEquals("lo ya sonado sigue detrás", songs[0].id, player.queue.value.first().id)
        assertEquals(20_000L, player.position())
        assertFalse(player.state.value.playing)
        assertEquals("no se vuelve a cargar", 1, loads())
        // Y es un DJ de verdad: «Otro ambiente» cambia la canción.
        player.skipDjTanda()
        withTimeout(10_000L) { player.state.first { it.id != songs[1].id } }
        player.assertDj(true)
    }

    @Test
    fun `el DJ rapido traido sonando no salta ni se corta`() = transferDj(DjMode.Adhd, playing = true, genre = "Rock") { player, songs, loads ->
        player.awaitDjQueue()
        assertEquals(DjMode.Adhd, player.djMode.value)
        assertEquals("Rock", player.djGenre.value)
        withTimeout(10_000L) { player.adhdSegment.first { it != null } }
        assertEquals(songs[1].id, player.state.value.id)
        assertTrue(player.state.value.playing)
        assertEquals(1, loads())
        assertTrue("sigue por donde iba: ${player.position()}", player.position() in 19_500L..32_000L)
    }

    @Test
    fun `el DJ guardado sale con sus botones y se puede guardar mientras arranca`() = withSeededPlayer { player, songs ->
        val saved = ResumeState(listOf(songs.first().toHeard()), 0, 0, djMode = DjMode.Adhd, source = Source("DJ", DjMode.Adhd.sessionName))
        assertTrue(player.restore(saved))
        player.assertDj(true)
        assertEquals(DjMode.Adhd, player.djMode.value)
        player.setPlaying(true)
        // La sesión tarda en montarse: cerrar Oto en ese rato guardaba una cola «DJ» sin DJ.
        assertEquals(DjMode.Adhd, player.resumeState()?.djMode)
        withTimeout(10_000L) { player.djNextUp.first { it.size == 3 } }
        player.assertDj(true)
        assertEquals(songs.first().id, player.state.value.id)
    }

    @Test
    fun `los botones del DJ guardado funcionan antes de darle al play`() = withSeededPlayer { player, songs ->
        player.restore(ResumeState(listOf(songs.first().toHeard()), 0, 0, djMode = DjMode.Club, source = Source("DJ", DjMode.Club.sessionName)))
        player.setDjMode(DjMode.Adhd, temporary = true)
        assertEquals(DjMode.Adhd, player.resumeState()?.djMode)
        assertEquals(DjMode.Adhd.sessionName, player.source.value?.title)
        assertFalse(player.state.value.playing)
        player.playDjFullOnce()
        assertTrue(player.djFullOnce.value)
        player.setPlaying(true)
        withTimeout(10_000L) { player.djNextUp.first { it.size == 3 } }
        withTimeout(10_000L) { player.djFullOnce.first { it } }
        assertEquals(DjMode.Adhd, player.djMode.value)
    }

    @Test
    fun `otro ambiente en el DJ guardado empieza una sesion`() = withSeededPlayer { player, songs ->
        player.restore(ResumeState(listOf(songs.first().toHeard()), 0, 0, djMode = DjMode.Club, source = Source("DJ", DjMode.Club.sessionName)))
        player.skipDjTanda()
        withTimeout(10_000L) { player.djNextUp.first { it.isNotEmpty() } }
        player.assertDj(true)
    }

    @Test
    fun `una cola guardada como DJ sin sesion se recupera como cola normal`() = withSeededPlayer { player, songs ->
        player.restore(ResumeState(songs.take(4).map { it.toHeard() }, 1, 5_000, source = Source("DJ", DjMode.Club.sessionName)))
        player.assertDj(false)
        assertEquals(4, player.queue.value.size)
        assertEquals(5_000L, player.position())
        assertNull(player.resumeState()?.source)
    }

    @Test
    fun `una sola cancion guardada como DJ sin modo vuelve al DJ`() = withSeededPlayer { player, songs ->
        player.restore(ResumeState(listOf(songs.first().toHeard()), 0, 0, source = Source("DJ", DjMode.Adhd.sessionName)))
        player.assertDj(true)
        assertEquals(DjMode.Adhd, player.resumeState()?.djMode)
    }

    @Test
    fun `saltar a otra cancion de la cola antes de retomar el DJ deja una cola normal`() = withSeededPlayer { player, songs ->
        player.restore(ResumeState(listOf(songs.first().toHeard()), 0, 0, djMode = DjMode.Club, source = Source("DJ", DjMode.Club.sessionName)))
        player.enqueue(songs[1])
        player.skipTo(1)
        player.assertDj(false)
        assertNull(player.resumeState()?.djMode)
    }

    private fun <T> List<T>.startsWith(prefix: List<T>): Boolean =
        size >= prefix.size && subList(0, prefix.size) == prefix

    private data class DjQueueSnapshot(val id: String?, val tanda: String?, val picks: List<String>, val queue: List<String>)
}
