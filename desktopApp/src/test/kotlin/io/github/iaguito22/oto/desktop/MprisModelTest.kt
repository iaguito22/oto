package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.LoopMode
import io.github.iaguito22.oto.playback.NowPlaying
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MprisModelTest {
    @get:Rule val temp = TemporaryFolder()

    private val song = MprisMedia(
        id = "dQw4w9-gXc_", title = "Canción", artists = listOf("Uno", "Dos"), album = "Disco", artwork = "https://lh3.googleusercontent.com/x=w120-h120",
        durationMs = 200_000, playing = true, shuffle = false, loop = LoopMode.Off, volume = .5f,
    )

    @Test
    fun trackIdIsAValidObjectPathAndDistinguishesIds() {
        val valid = Regex("^(/[A-Za-z0-9_]+)+$")
        val ids = listOf("dQw4w9WgXcQ", "a-b", "a_b", "a_2db", "ñ", "x".repeat(64))
        val paths = ids.map(Mpris::trackId)
        paths.forEach { assertTrue(it, valid.matches(it)) }
        assertEquals(ids.size, paths.toSet().size)
        paths.forEach { assertFalse("no debe usar el espacio reservado de MPRIS", it.startsWith("/org/mpris")) }
        assertEquals(Mpris.NO_TRACK, Mpris.trackId(null))
        assertEquals(Mpris.NO_TRACK, Mpris.trackId(""))
        assertEquals(Mpris.trackId("abc"), Mpris.trackId("abc"))
    }

    @Test
    fun metadataUsesMicrosecondsAndListsArtists() {
        val metadata = Mpris.metadata(song, "file:///tmp/a.jpg")
        assertEquals(MprisValue.Path(Mpris.trackId(song.id)), metadata["mpris:trackid"])
        assertEquals(MprisValue.Int64(200_000_000), metadata["mpris:length"])
        assertEquals(MprisValue.Text("Canción"), metadata["xesam:title"])
        assertEquals(MprisValue.Texts(listOf("Uno", "Dos")), metadata["xesam:artist"])
        assertEquals(MprisValue.Text("Disco"), metadata["xesam:album"])
        assertEquals(MprisValue.Text("file:///tmp/a.jpg"), metadata["mpris:artUrl"])
        assertEquals(MprisValue.Text("https://music.youtube.com/watch?v=dQw4w9-gXc_"), metadata["xesam:url"])
    }

    @Test
    fun metadataWithoutSongOnlyHasNoTrack() {
        assertEquals(mapOf("mpris:trackid" to MprisValue.Path(Mpris.NO_TRACK)), Mpris.metadata(null, null))
        assertEquals(mapOf("mpris:trackid" to MprisValue.Path(Mpris.NO_TRACK)), Mpris.metadata(song.copy(id = null), "x"))
        val noLength = Mpris.metadata(song.copy(durationMs = 0, album = null), null)
        assertNull(noLength["mpris:length"]); assertNull(noLength["xesam:album"]); assertNull(noLength["mpris:artUrl"])
    }

    @Test
    fun playbackAndLoopStatus() {
        assertEquals("Stopped", Mpris.playbackStatus(null))
        assertEquals("Stopped", Mpris.playbackStatus(song.copy(id = null)))
        assertEquals("Playing", Mpris.playbackStatus(song))
        assertEquals("Paused", Mpris.playbackStatus(song.copy(playing = false)))
        assertEquals("None", Mpris.loopStatus(LoopMode.Off))
        assertEquals("Track", Mpris.loopStatus(LoopMode.One))
        assertEquals("Playlist", Mpris.loopStatus(LoopMode.All))
        LoopMode.entries.forEach { assertEquals(it, Mpris.loopMode(Mpris.loopStatus(it))) }
        assertNull(Mpris.loopMode("Otro"))
    }

    @Test
    fun playerPropertiesFollowTheSpec() {
        val props = Mpris.playerProperties(song, null, 12_345)
        assertEquals(MprisValue.Int64(12_345_000), props["Position"])
        assertEquals(MprisValue.Real(.5), props["Volume"])
        assertEquals(MprisValue.Flag(true), props["CanSeek"])
        assertEquals(MprisValue.Flag(true), props["CanControl"])
        assertEquals(MprisValue.Real(1.0), props["Rate"])
        val empty = Mpris.playerProperties(null, null, 999)
        assertEquals(MprisValue.Int64(0), empty["Position"])
        listOf("CanGoNext", "CanGoPrevious", "CanPlay", "CanPause", "CanSeek").forEach { assertEquals(it, MprisValue.Flag(false), empty[it]) }
        assertEquals(MprisValue.Flag(true), empty["CanControl"])
        assertEquals(MprisValue.Flag(false), Mpris.playerProperties(song.copy(durationMs = 0), null, 0)["CanSeek"])
        assertEquals(setOf("CanQuit", "CanRaise", "HasTrackList", "Identity", "DesktopEntry", "SupportedUriSchemes", "SupportedMimeTypes"), Mpris.rootProperties().keys)
        assertEquals(MprisValue.Text("oto"), Mpris.rootProperties()["DesktopEntry"])
    }

    @Test
    fun changesNeverIncludePosition() {
        val before = Mpris.playerProperties(song, null, 1_000)
        val after = Mpris.playerProperties(song.copy(playing = false), null, 9_000)
        assertEquals(mapOf("PlaybackStatus" to MprisValue.Text("Paused")), Mpris.changed(before, after))
        assertTrue(Mpris.changed(after, Mpris.playerProperties(song.copy(playing = false), null, 50_000)).isEmpty())
        assertFalse(Mpris.changed(null, after).containsKey("Position"))
        val newSong = Mpris.changed(before, Mpris.playerProperties(song.copy(id = "otra"), null, 0))
        assertEquals(setOf("Metadata"), newSong.keys)
    }

    @Test
    fun seekAndSetPositionRules() {
        assertEquals(15_000L, Mpris.seekTarget(10_000, 5_000_000, 200_000))
        assertEquals(0L, Mpris.seekTarget(3_000, -10_000_000, 200_000))
        assertNull("pasarse del final es «siguiente»", Mpris.seekTarget(195_000, 10_000_000, 200_000))
        assertEquals(500_000L, Mpris.seekTarget(0, 500_000_000, 0))
        val id = Mpris.trackId(song.id)
        assertEquals(30_000L, Mpris.setPositionTarget(song, id, 30_000_000))
        assertNull(Mpris.setPositionTarget(song, Mpris.trackId("otra"), 30_000_000))
        assertNull(Mpris.setPositionTarget(song, id, -1))
        assertNull(Mpris.setPositionTarget(song, id, 200_000_001))
        assertNull(Mpris.setPositionTarget(null, id, 0))
    }

    @Test
    fun jumpsAreSeekedButSongChangesAreNot() {
        val a = Mpris.Sample("a", 10_000, 1_000, playing = true)
        assertFalse(Mpris.jumped(null, a))
        assertFalse(Mpris.jumped(a, Mpris.Sample("a", 10_260, 1_250, true)))
        assertTrue(Mpris.jumped(a, Mpris.Sample("a", 60_000, 1_250, true)))
        assertTrue(Mpris.jumped(a, Mpris.Sample("a", 0, 1_250, true)))
        assertFalse(Mpris.jumped(a, Mpris.Sample("b", 0, 1_250, true)))
        val paused = a.copy(playing = false)
        assertFalse(Mpris.jumped(paused, Mpris.Sample("a", 10_000, 9_000, false)))
        assertTrue(Mpris.jumped(paused, Mpris.Sample("a", 40_000, 9_000, false)))
    }

    private class Recorder {
        val calls = mutableListOf<String>()
        val actions = MprisActions(
            toggle = { calls += "toggle" }, next = { calls += "next" }, previous = { calls += "previous" },
            seek = { calls += "seek $it" }, setShuffle = { calls += "shuffle $it" }, setLoop = { calls += "loop $it" },
            setVolume = { calls += "volume $it" }, raise = { calls += "raise" }, quit = { calls += "quit" },
        )
    }

    private fun controller(media: MprisMedia?, recorder: Recorder, position: Long = 0) =
        MprisController({ media }, { position }, { recorder.actions }, dispatch = { it() })

    @Test
    fun ordersCallThePlayer() {
        val r = Recorder()
        controller(song, r, position = 10_000).apply {
            play(); pause(); stop(); playPause(); next(); previous()
            seek(5_000_000); seek(500_000_000)
            setPosition(Mpris.trackId(song.id), 42_000_000); setPosition(Mpris.trackId("otra"), 1)
            setShuffle(false); setShuffle(true)
            setLoopStatus("None"); setLoopStatus("Track"); setLoopStatus("raro")
            setVolume(1.7); setVolume(Double.NaN)
            raise(); quit()
        }
        assertEquals(listOf(
            "toggle", "toggle", "toggle", "next", "previous",       // play (ya suena): nada; pause, stop, playPause
            "seek 15000", "next",
            "seek 42000",
            "shuffle true",
            "loop One",
            "volume 1.0",
            "raise", "quit",
        ), r.calls)
    }

    @Test
    fun playWhenPausedAndNothingWithoutSong() {
        val r = Recorder()
        controller(song.copy(playing = false), r).apply { pause(); play() }
        assertEquals(listOf("toggle"), r.calls)
        val empty = Recorder()
        controller(null, empty).apply { play(); playPause(); next(); previous(); seek(1); setShuffle(true); setLoopStatus("Track"); raise() }
        assertEquals("sin canción solo se puede traer la ventana", listOf("raise"), empty.calls)
    }

    @Test
    fun mediaFromNowPlaying() {
        val now = NowPlaying(id = "x", title = "T", artist = "A, B", artists = listOf("A" to "1", "B" to null), album = " ", durationMs = -5, playing = true)
        val media = MprisMedia.of(now, shuffle = true, loop = LoopMode.All, volume = 3f)
        assertEquals(listOf("A", "B"), media.artists)
        assertNull(media.album)
        assertEquals(0L, media.durationMs)
        assertEquals(1f, media.volume)
        assertEquals(listOf("Solo"), MprisMedia.of(NowPlaying(id = "y", artist = "Solo"), false, LoopMode.Off, 0f).artists)
        assertEquals(emptyList<String>(), MprisMedia.of(NowPlaying(id = "y"), false, LoopMode.Off, 0f).artists)
    }

    @Test
    fun artworkIsCachedAsFileUrl() {
        val dir = temp.newFolder("mpris")
        var fetched = 0
        val artwork = MprisArtwork(dir, keep = 2) { fetched++; byteArrayOf(1, 2, 3) }
        val url = "https://lh3.googleusercontent.com/a=w120-h120"
        assertEquals(url, artwork.url(url))
        assertTrue(artwork.download(url))
        val local = artwork.url(url)!!
        assertTrue(local, local.startsWith("file:///"))
        assertTrue(java.io.File(java.net.URI(local)).isFile)
        assertTrue(artwork.download(url))
        assertEquals("no se vuelve a descargar", 1, fetched)
        assertNull(artwork.url(null))
        assertNull(artwork.url("content://algo"))
        assertFalse(artwork.download("content://algo"))
        listOf("https://x/1", "https://x/2", "https://x/3").forEach { artwork.download(it); Thread.sleep(20) }
        assertEquals(2, dir.listFiles()!!.count { it.name.endsWith(".jpg") })
    }

    @Test
    fun artworkFailureKeepsHttps() {
        val artwork = MprisArtwork(temp.newFolder("rota")) { error("sin red") }
        val url = "https://lh3.googleusercontent.com/b"
        assertFalse(artwork.download(url))
        assertEquals(url, artwork.url(url))
        assertNotEquals(0, url.length)
    }
}
