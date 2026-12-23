package io.github.iaguito22.oto.desktop.playback

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.YouTubeCatalog
import io.github.iaguito22.oto.lyrics.LyricsStore
import kotlinx.coroutines.*
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesktopQueueTest {
    private val dispatcher = StandardTestDispatcher()
    private fun withPlayer(test: (DesktopPlayerConnection) -> Unit) {
        val root = Files.createTempDirectory("oto-queue").toFile()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        OtoDirs.init(root, File(root, "cache"))
        val prefs = Prefs(
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "prefs.preferences_pb") }),
            PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(root, "lists.preferences_pb") }),
        )
        val player = DesktopPlayerConnection(prefs, Plays(File(root, "plays")), YouTubeCatalog(File(root, "dj")),
            LyricsStore(File(root, "lyrics")), DesktopDownloads(prefs, scope), scope)
        try { test(player) } finally { scope.cancel(); root.deleteRecursively() }
    }
    private fun song(id: String) = Heard(id, id, "Prueba", null).toSong()

    @Test fun mixingFollowsRenderedBridgeWithoutAnOutgoingDeck() = withPlayer { player ->
        val engine = player.javaClass.getDeclaredMethod("getEngine").apply { isAccessible = true }
            .invoke(player) as DesktopAudioEngine
        assertFalse(player.mixing.value)
        // Escribirlo no es oírlo: puede haber 1,5 s por delante.
        engine.isPlayingBridge = true
        assertFalse(player.mixing.value)
        engine.isBridgeHeard = true
        assertTrue(player.mixing.value)
        engine.isPlayingBridge = false
        assertTrue(player.mixing.value)
        engine.isBridgeHeard = false
        assertFalse(player.mixing.value)
    }

    @Test fun queueOptionsLastUntilAnotherPlaybackStarts() = withPlayer { player ->
        val list = LocalPlaylist("lista", "Prueba", listOf(Heard("a","A","Prueba",null), Heard("b","B","Prueba",null)))
        player.playLocal(list, 0, false)
        val saved = player.modes.value.getValue(list.id)
        player.setShuffle(!saved.shuffle, null, temporary = true)
        player.cycleLoop(temporary = true)
        player.setWholeTracks(true)
        assertEquals(saved, player.modes.value.getValue(list.id))
        assertNotEquals(saved.shuffle, player.shuffle.value)
        assertNotEquals(saved.loop, player.loopMode.value)
        player.enqueue(song("c"))
        assertTrue(player.wholeTracks.value)
        player.playLocal(list, 0, false)
        assertFalse(player.wholeTracks.value)
        assertEquals(saved.shuffle, player.shuffle.value)
        assertEquals(saved.loop, player.loopMode.value)
    }

    private fun DesktopPlayerConnection.mixes() = javaClass.getDeclaredMethod("getSmartMixEnabled").apply { isAccessible = true }.invoke(this) as Boolean

    /** #14: el control sale también en la radio y en listas aunque en Ajustes solo mezcle el DJ. */
    @Test fun mixChoiceWorksInRadioAndWhenSettingsOnlyMixTheDj() = withPlayer { player ->
        val prefs = player.javaClass.getDeclaredField("prefs").apply { isAccessible = true }.get(player) as Prefs
        fun settle(done: () -> Boolean) {
            val limit = System.nanoTime() + 5_000_000_000L
            while (!done()) { assertTrue("no llega", System.nanoTime() < limit); dispatcher.scheduler.runCurrent(); Thread.sleep(5) }
        }
        player.play(song("radio"))
        assertEquals("Radio", player.source.value?.kind)
        assertFalse(player.wholeTracks.value)
        player.setWholeTracks(true)
        assertTrue(player.wholeTracks.value)
        assertFalse(player.mixes())
        val saved = CoroutineScope(Dispatchers.IO).launch { prefs.setSmartMixMode(SmartMixMode.FastDj); prefs.setCrossfade(0) }
        settle { saved.isCompleted }
        val list = LocalPlaylist("lista", "Prueba", listOf(Heard("a", "A", "Prueba", null), Heard("b", "B", "Prueba", null)))
        settle { !player.mixes() }
        player.playLocal(list, 0, false)
        // Los Ajustes no mezclan listas: se enseña «Enteras», y «Mezclas» las pone solo para esta reproducción.
        settle { player.wholeTracks.value && !player.mixes() }
        player.setWholeTracks(false)
        assertFalse(player.wholeTracks.value)
        assertTrue(player.mixes())
        player.playLocal(list, 0, false)
        assertTrue(player.wholeTracks.value)
        assertFalse(player.mixes())
    }

    /** Con «Mezcla inteligente» en «No» el control se quita y lo elegido antes con él deja de mandar. */
    @Test fun mixChoiceLeavesWhenSmartMixIsOff() = withPlayer { player ->
        val prefs = player.javaClass.getDeclaredField("prefs").apply { isAccessible = true }.get(player) as Prefs
        fun settle(done: () -> Boolean) {
            val limit = System.nanoTime() + 5_000_000_000L
            while (!done()) { assertTrue("no llega", System.nanoTime() < limit); dispatcher.scheduler.runCurrent(); Thread.sleep(5) }
        }
        fun mode(mode: SmartMixMode) { val saved = CoroutineScope(Dispatchers.IO).launch { prefs.setSmartMixMode(mode); prefs.setCrossfade(0) }; settle { saved.isCompleted } }
        mode(SmartMixMode.FastDj)
        settle { player.wholeTracks.value }
        player.play(song("radio"))
        player.setWholeTracks(false)
        assertTrue(player.mixes())
        val could = player.listMixAvailable.value
        mode(SmartMixMode.Off)
        settle { !player.mixes() }
        assertFalse(player.listMixAvailable.value)
        mode(SmartMixMode.FastDj)
        settle { player.listMixAvailable.value == could }
        assertFalse("no vuelve lo elegido antes", player.mixes())
    }

    /** Mide por adelantado las canciones de la cola con un tempo inventado. */
    private fun DesktopPlayerConnection.measure(bpm: (String) -> Double) {
        val cache = javaClass.getDeclaredField("analysisCache").apply { isAccessible = true }.get(this) as io.github.iaguito22.oto.dj.AudioAnalysisCache
        queue.value.forEach { e ->
            val beat = 60_000.0 / bpm(e.id)
            cache.put(io.github.iaguito22.oto.dj.AudioMetrics(trackId = e.id, bpm = bpm(e.id), bpmConfidence = 0.9, camelot = "8A",
                keyConfidence = 0.85, beatStrength = 0.7, durationMs = 200_000L, analyzedMs = 200_000L,
                beatGrid = (0 until 12).map { it * 8_000L },
                bars = (0 until 16).map { i -> (i * 4 * beat).toLong().let { s ->
                    io.github.iaguito22.oto.dj.BarFeature(startMs = s, endMs = (s + 4 * beat).toLong(), kickOnBeat = 0.7) } }))
        }
    }

    @Test fun shuffledListIsNudgedForMixesWithoutLosingSongsNorItsOriginalOrder() = withPlayer { player ->
        val list = LocalPlaylist("lista", "Prueba", (0 until 30).map { Heard("s$it", "S$it", "Artista $it", null) })
        player.playLocal(list, 0, false)
        if (!player.shuffle.value) player.setShuffle(true)
        val slow = player.queue.value.withIndex().filter { it.index % 2 == 0 }.mapTo(HashSet()) { it.value.id }
        player.measure { if (it in slow) 90.0 else 128.0 }
        val before = player.queue.value.map { it.id }
        fun jumps(ids: List<String>) = ids.zipWithNext().count { (a, b) -> (a in slow) != (b in slow) }

        assertFalse("sin el modelo de voz instalado no se toca", player.orderListForMixes())
        assertEquals(before, player.queue.value.map { it.id })

        assertTrue(player.orderListForMixes { true })
        val after = player.queue.value.map { it.id }
        assertEquals("la que suena y la siguiente no se mueven", before.take(2), after.take(2))
        assertEquals("solo cambian las 8 de detrás", before.drop(10), after.drop(10))
        assertEquals(before.toSet(), after.toSet())
        assertTrue("$before -> $after", jumps(after.take(10)) < jumps(before.take(10)))

        player.setShuffle(false)
        val rest = player.queue.value.map { it.id }.drop(1)
        assertEquals(list.songs.map { it.id }.filter { it in rest }, rest)
    }

    @Test fun nudgeStopsAtSongsAddedByHand() = withPlayer { player ->
        val list = LocalPlaylist("lista", "Prueba", (0 until 12).map { Heard("s$it", "S$it", "Artista $it", null) })
        player.playLocal(list, 0, false)
        if (!player.shuffle.value) player.setShuffle(true)
        player.playNext(song("mía"))
        player.measure { if (it.last().code % 2 == 0) 90.0 else 128.0 }
        val before = player.queue.value.map { it.id }
        assertFalse(player.orderListForMixes { true })
        assertEquals(before, player.queue.value.map { it.id })
    }

    @Test fun transferKeepsWhereTheMusicCameFrom() = withPlayer { player ->
        val from = io.github.iaguito22.oto.playback.Source("Tu lista", "rock")
        player.prepareTransfer(listOf(song("a"), song("b")), 0, 0, false, source = from)
        assertEquals(from, player.source.value)
    }

    @Test fun playNextMovesExistingSongWithoutDuplicatingIt() = withPlayer { player ->
        player.prepareTransfer(listOf(song("a"), song("b"), song("c")), 0, 0, false)
        player.playNext(song("c"))
        assertEquals(listOf("a", "c", "b"), player.queue.value.map { it.id })
        assertEquals("a", player.queue.value[player.state.value.index].id)
    }

    @Test fun addingKeepsAManualBlockBeforeThePlaylist() = withPlayer { player ->
        player.prepareTransfer(listOf(song("a"), song("b"), song("e")), 0, 0, false)
        player.enqueue(song("c"))
        player.playNext(song("d"))
        player.enqueue(song("e"))
        player.enqueue(song("d"))
        assertEquals(listOf("a", "c", "e", "d", "b"), player.queue.value.map { it.id })
        assertEquals(0, player.state.value.index)
        player.setShuffle(true); player.setShuffle(false)
        assertEquals(listOf("a", "c", "e", "d", "b"), player.queue.value.map { it.id })
        player.prepareTransfer(listOf(song("a"), song("d"), song("b")), 0, 0, false)
        player.enqueue(song("c"))
        assertEquals(listOf("a", "c", "d", "b"), player.queue.value.map { it.id })
    }

    @Test fun transferKeepsTheManualBlockAtItsDestination() = withPlayer { player ->
        player.prepareTransfer(listOf(song("a"), song("b"), song("c")), 0, 0, false, manualIndices = setOf(1))
        player.enqueue(song("d"))
        assertEquals(listOf("a", "b", "d", "c"), player.queue.value.map { it.id })
        assertEquals(listOf("b", "d"), player.queue.value.filter { it.manual }.map { it.id })
    }

    @Test fun transferRestoresRadioFromItsSeed() = withPlayer { player ->
        player.prepareTransfer(listOf(song("a"), song("b")), 0, 0, false, radioSeed = "seed")
        assertEquals("seed", player.radioSeed())
        player.prepareTransfer((0..65).map { song("s$it") }, 15, 0, false, radioSeed = "seed")
        player.move(15, 44)
        assertEquals(15, player.state.value.index)
        assertEquals((0..65).map { "s$it" }, player.queue.value.map { it.id })
        player.prepareTransfer(listOf(song("c"), song("d")), 0, 0, false)
        assertNull(player.radioSeed())
    }

    @Test fun removingCurrentAdvancesAndRemovingLastClearsPlayback() = withPlayer { player ->
        player.prepareTransfer(listOf(song("a"), song("b"), song("c")), 1, 0, false)
        player.remove(1)
        assertEquals(listOf("a", "c"), player.queue.value.map { it.id })
        assertEquals(1, player.state.value.index)
        assertEquals("a", player.previousEntry.value?.id)
        player.remove(1)
        assertEquals(0, player.state.value.index)
        player.remove(0)
        assertTrue(player.queue.value.isEmpty())
        assertNull(player.state.value.id)
        assertFalse(player.state.value.playing)
    }

    @Test fun playedManualEntryDoesNotMarkAnotherCopy() = withPlayer { player ->
        player.prepareTransfer(listOf(song("a"), song("b"), song("c"), song("b")), 0, 0, false, manualIndices = setOf(1))
        assertEquals(listOf(1), player.queue.value.filter { it.manual }.map { it.index })
        player.skipTo(1)
        assertTrue(player.queue.value.none { it.manual })
        player.enqueue(song("d"))
        assertEquals(listOf("a", "b", "d", "c", "b"), player.queue.value.map { it.id })
        player.skipTo(0)
        assertTrue(player.queue.value.none { it.manual })
    }

    @Test fun movingCurrentAndRemovingPreviousKeepPositionConsistent() = withPlayer { player ->
        player.prepareTransfer(listOf(song("a"), song("b"), song("c")), 1, 0, false)
        player.move(1, 2)
        assertEquals(1, player.state.value.index)
        assertEquals("c", player.queue.value[player.state.value.index + 1].id)
        player.remove(0)
        assertEquals(0, player.state.value.index)
        player.clearQueue()
        player.setShuffle(true); player.setShuffle(false)
        assertEquals(listOf("b"), player.queue.value.map { it.id })
        assertEquals(0, player.state.value.upNext)
    }

    @Test fun undoingAnEmptiedQueueBringsBackOrderPositionAndSongsAddedByHand() = withPlayer { player ->
        player.prepareTransfer(listOf("a", "b", "c", "d", "e").map(::song), 2, 0, false, manualIndices = setOf(3))
        val before = player.queue.value
        val sounding = player.state.value.id
        player.clearQueue()
        assertEquals(listOf("c"), player.queue.value.map { it.id })
        assertTrue(player.canUndoClear.value)
        assertTrue(player.undoClearQueue())
        assertEquals(before, player.queue.value)
        assertEquals(2, player.state.value.index)
        assertEquals(2, player.state.value.upNext)
        assertEquals("lo que suena no se corta", sounding, player.state.value.id)
        // El bloque añadido a mano sigue siéndolo: lo siguiente entra detrás de él.
        player.enqueue(song("f"))
        assertEquals(listOf("a", "b", "c", "d", "f", "e"), player.queue.value.map { it.id })
        assertFalse(player.canUndoClear.value)
        assertFalse(player.undoClearQueue())
    }

    @Test fun undoingAnEmptiedQueueKeepsTheListsOwnOrder() = withPlayer { player ->
        val list = LocalPlaylist("L", "Lista", (1..8).map { Heard("s$it", "s$it", "Artista $it", null) })
        player.playLocal(list, 0, false)
        if (!player.shuffle.value) player.setShuffle(true)
        player.skipTo(3)
        val before = player.queue.value.map { it.id }
        player.clearQueue()
        assertTrue(player.undoClearQueue())
        assertEquals(before, player.queue.value.map { it.id })
        player.setShuffle(false)
        val rest = player.queue.value.drop(4).map { it.id }
        assertEquals(list.songs.map { it.id }.filter { it in rest }, rest)
    }

    @Test fun songsAddedAfterEmptyingTheQueueSurviveUndoing() = withPlayer { player ->
        player.prepareTransfer(listOf("a", "b", "c").map(::song), 0, 0, false)
        player.clearQueue()
        player.enqueue(song("x"))
        assertTrue(player.undoClearQueue())
        assertEquals(listOf("a", "x", "b", "c"), player.queue.value.map { it.id })
        assertEquals(listOf("x"), player.queue.value.filter { it.manual }.map { it.id })
        // Y si ya ha pasado a otra, sigue sonando esa y lo de antes viene detrás.
        player.prepareTransfer(listOf("a", "b", "c").map(::song), 1, 0, false)
        player.clearQueue()
        player.enqueue(song("x"))
        player.skipTo(1)
        assertTrue(player.undoClearQueue())
        assertEquals(listOf("a", "b", "x", "c"), player.queue.value.map { it.id })
        assertEquals("x", player.queue.value[player.state.value.index].id)
    }

    @Test fun undoingAnEmptiedRadioKeepsTheRadio() = withPlayer { player ->
        player.prepareTransfer((0..65).map { song("s$it") }, 15, 0, false, radioSeed = "seed")
        val before = player.queue.value.map { it.id }
        player.clearQueue()
        assertNull(player.radioSeed())
        assertTrue(player.undoClearQueue())
        assertEquals("seed", player.radioSeed())
        assertEquals(before, player.queue.value.map { it.id })
        assertEquals(15, player.state.value.index)
    }

    @Test fun anotherPlaybackForgetsTheEmptiedQueue() = withPlayer { player ->
        player.prepareTransfer(listOf("a", "b").map(::song), 0, 0, false)
        player.clearQueue()
        player.playLocal(LocalPlaylist("L", "Lista", listOf(Heard("z", "z", "x", null))), 0, false)
        assertFalse(player.canUndoClear.value)
        assertFalse(player.undoClearQueue())
        assertEquals(listOf("z"), player.queue.value.map { it.id })
        // Con una sola canción no hay nada que vaciar ni que deshacer.
        player.clearQueue()
        assertFalse(player.canUndoClear.value)
    }

    @Test fun eachListRemembersItsShuffleLikeMobile() = withPlayer { player ->
        val list = LocalPlaylist("L", "Lista", (1..8).map { Heard("s$it", "s$it", "Artista $it", null) })
        player.playLocal(list, null, false)
        // Lista nueva: el aleatorio de Ajustes (por defecto, encendido); suena todo, cada una una vez.
        assertTrue(player.shuffle.value)
        assertEquals(list.songs.map { it.id }.toSet(), player.queue.value.map { it.id }.toSet())
        assertEquals(8, player.queue.value.size)
        val current = player.queue.value[player.state.value.index].id
        player.setShuffle(false)
        // Sin aleatorio, lo que queda vuelve a su orden detrás de la actual, y la lista lo recuerda.
        val after = player.queue.value.drop(player.state.value.index + 1).map { it.id }
        assertEquals(list.songs.map { it.id }.filter { it in after }, after)
        assertEquals(current, player.queue.value[player.state.value.index].id)
        assertEquals(false, player.modes.value["L"]?.shuffle)
        player.playLocal(list, 2, false)
        assertFalse(player.shuffle.value)
        assertEquals(list.songs.map { it.id }, player.queue.value.map { it.id })
        assertEquals(2, player.state.value.index)
        // Otra lista nueva sigue con el valor de Ajustes, no con el de la anterior.
        player.playLocal(LocalPlaylist("M", "Otra", list.songs), null, false)
        assertTrue(player.shuffle.value)
    }

    @Test fun loopCyclesThroughListAndSongAndIsRememberedPerList() = withPlayer { player ->
        val list = LocalPlaylist("L", "Lista", listOf(Heard("a", "a", "x", null), Heard("b", "b", "y", null)))
        player.playLocal(list, null, false)
        assertEquals(LoopMode.Off, player.loopMode.value)
        player.cycleLoop(); assertEquals(LoopMode.All, player.loopMode.value); assertTrue(player.loop.value)
        player.cycleLoop(); assertEquals(LoopMode.One, player.loopMode.value)
        assertEquals(LoopMode.One, player.modes.value["L"]?.loop)
        player.playLocal(LocalPlaylist("M", "Otra", list.songs), null, false)
        assertEquals(LoopMode.Off, player.loopMode.value)
        player.playLocal(list, null, false)
        assertEquals(LoopMode.One, player.loopMode.value)
        player.cycleLoop(); assertEquals(LoopMode.Off, player.loopMode.value); assertFalse(player.loop.value)
    }

    private fun until(what: String, done: () -> Boolean) {
        val limit = System.nanoTime() + 5_000_000_000L
        while (!done()) { assertTrue(what, System.nanoTime() < limit); dispatcher.scheduler.runCurrent(); Thread.sleep(5) }
    }

    /** «Reintentar» sobre «Sin conexión»: ahí Oto aún quiere sonar, y el botón de reproducir pausaría. */
    @Test fun retryStartsTheFailedSongAgain() = withPlayer { player ->
        player.playLocal(LocalPlaylist("lista", "Prueba", listOf(Heard("a","A","Prueba",null))), 0, false)
        until("no carga") { player.state.value.id == "a" }
        @Suppress("UNCHECKED_CAST")
        val state = player.javaClass.getDeclaredField("_state").apply { isAccessible = true }.get(player) as kotlinx.coroutines.flow.MutableStateFlow<io.github.iaguito22.oto.playback.NowPlaying>
        state.value = state.value.copy(error = PlaybackNotice.Offline, playing = false, buffering = false)
        player.retryCurrent()
        until("no reintenta") { state.value.error == null && state.value.buffering }
        assertEquals("a", state.value.id)
        assertTrue(state.value.playing)
    }

    @Test fun theDjKnowsWhenThereIsNothingToPlay() = withPlayer { player ->
        val prefs = player.javaClass.getDeclaredField("prefs").apply { isAccessible = true }.get(player) as Prefs
        val seen = mutableListOf<Boolean>()
        CoroutineScope(dispatcher).launch { player.hasOwnMusic.collect { seen += it } }
        until("no llega") { seen.isNotEmpty() }
        assertEquals(listOf(false), seen)
        CoroutineScope(dispatcher).launch { prefs.createPlaylist("Vacía", emptyList()); prefs.createPlaylist("Con algo", listOf(Heard("a","A","Prueba",null))) }
        until("no se entera") { seen.last() }
        assertEquals(listOf(false, true), seen)
    }
}
