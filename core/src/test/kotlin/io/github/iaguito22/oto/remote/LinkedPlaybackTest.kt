package io.github.iaguito22.oto.remote

import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.playback.Source
import io.github.iaguito22.oto.dj.DjMode
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LinkedPlaybackTest {
    private class Player : LinkPlayer {
        val sessions = mutableListOf<DjMode>()
        override fun dj(mode: DjMode) { sessions += mode }
        val continued = mutableListOf<Pair<DjMode, String?>>()
        override fun continueDj(mode: DjMode, genre: String?) { continued += mode to genre }
        var source: Source? = null
        var ready=false;var playingState=false;var position=0L;var repeat=false
        var added: SongItem? = null; var nextAdded = false
        override fun snapshot()=JSONObject().put("id","song").put("duration",100000).put("buffering",!ready)
        override fun replace(songs:List<SongItem>,index:Int,positionMs:Long,shuffled:Boolean,manual:Set<Int>,radioSeed:String?,source:Source?) { this.source=source;ready=true;playingState=false }
        override fun setPlaying(on:Boolean){playingState=on}
        override fun seek(ms:Long){position=ms}
        override fun loop(on:Boolean){repeat=on}
        override suspend fun like(){}
        override fun toggle(){playingState=!playingState}
        override fun next(){}
        override fun previous(){}
        override fun shuffle(on:Boolean){}
        val temporary = mutableListOf<String>()
        override fun queueShuffle(on: Boolean) { temporary += "shuffle=$on" }
        override fun queueLoop(on: Boolean) { temporary += "loop=$on" }
        override fun wholeTracks(on: Boolean) { temporary += "whole=$on" }
        override fun skip(index:Int){}
        override fun move(from:Int,to:Int){}
        override fun remove(index:Int){}
        override fun addToQueue(song:SongItem,next:Boolean){added=song;nextAdded=next}
        override fun volume(value:Float){}
    }
    @Test fun djKeepsQuickModeAndAcceptsOlderControllers() = runBlocking {
        val player = Player()
        val link = LinkedPlayback(player)
        for (mode in listOf(null, "Adhd", "Normal", "Club", "unknown")) {
            link.execute(JSONObject().put("action", "dj").put("mode", mode))
        }
        assertEquals(listOf(DjMode.Club, DjMode.Adhd, DjMode.Club, DjMode.Club, DjMode.Club), player.sessions)
    }

    @Test fun elDjSeRecibeComoColaYLuegoSeRetoma() = runBlocking {
        val player = Player()
        fun transfer(source: Source) = JSONObject().put("action", "transfer").put("state", JSONObject().put("id", "song")
            .put("queue", JSONArray().put(JSONObject().put("id", "song").put("title", "Canción").put("artist", "Artista")))
            .put("sourceKind", source.kind).put("sourceTitle", source.title))
        LinkedPlayback(player).execute(transfer(Source("Tu lista", "rock")))
        assertEquals(Source("Tu lista", "rock"), player.source)
        LinkedPlayback(player).execute(transfer(Source("DJ", DjMode.Club.sessionName)))
        assertNull("no se anuncia hasta que la sesión está en marcha", player.source)
        LinkedPlayback(player).execute(transfer(Source("DJ", DjMode.Adhd.sessionName)).also { it.getJSONObject("state").put("djGenre", "Rock") })
        // Un título que no se conoce (otra versión) no rompe el traspaso.
        LinkedPlayback(player).execute(transfer(Source("DJ", "Otro")).also { it.getJSONObject("state").put("djGenre", "") })
        assertEquals(listOf(DjMode.Club to null, DjMode.Adhd to "Rock", DjMode.Club to ""), player.continued)
    }

    @Test fun queueActionsDoNotChangeSavedLoop() = runBlocking {
        val player = Player()
        val link = LinkedPlayback(player)
        for (command in listOf("queueLoop", "queueShuffle", "wholeTracks")) {
            link.execute(JSONObject().put("action", command).put("value", true))
        }
        assertFalse(player.repeat)
        assertEquals(listOf("loop=true", "shuffle=true", "whole=true"), player.temporary)
    }

    @Test fun remoteNowReadsSnapshotAndIgnoresEmptySongs() {
        assertNull(RemoteNow.of(null))
        assertNull(RemoteNow.of(JSONObject().put("id", JSONObject.NULL)))
        val now = RemoteNow.of(JSONObject().put("id","a").put("title","T").put("artist","A").put("artwork",JSONObject.NULL).put("playing",true))!!
        assertEquals(RemoteNow("a","T","A",null,true,false), now)
    }
    @Test fun followingRemoteSticksAfterPausingThereAndYieldsToLocalPlayback() {
        val playing = RemoteNow("a","T","A",null,true,false)
        val paused = playing.copy(playing=false)
        // Suena allí y aquí no: se muestra lo de allí.
        assertTrue(RemoteNow.follow(false, localHasSong=true, localPlaying=false, remote=playing))
        // Pausado allí desde aquí: se queda, para poder reanudarlo.
        assertTrue(RemoteNow.follow(true, localHasSong=true, localPlaying=false, remote=paused))
        // Ambos en pausa sin haberlo seguido: manda lo local.
        assertFalse(RemoteNow.follow(false, localHasSong=true, localPlaying=false, remote=paused))
        // Sin nada local y allí en pausa, tampoco: al abrir el PC salía siempre lo del móvil aunque no sonara (Iago, 25/11).
        assertFalse(RemoteNow.follow(false, localHasSong=false, localPlaying=false, remote=paused))
        assertTrue(RemoteNow.follow(false, localHasSong=false, localPlaying=false, remote=playing))
        // En cuanto suena aquí, o se desconecta, vuelve lo local.
        assertFalse(RemoteNow.follow(true, localHasSong=true, localPlaying=true, remote=playing))
        assertFalse(RemoteNow.follow(true, localHasSong=true, localPlaying=false, remote=null))
    }
    @Test fun transferPreservesPausedStateAndPosition(): Unit=runBlocking {
        val player=Player()
        val state=JSONObject().put("id","song").put("position",37000).put("playing",false).put("loop",true).put("queue",JSONArray().put(JSONObject().put("id","song").put("title","Song")))
        LinkedPlayback(player).execute(JSONObject().put("action","transfer").put("state",state))
        assertFalse(player.playingState);assertEquals(37000,player.position);assertTrue(player.repeat)
    }
    @Test fun addingSongKeepsInsertionChoice(): Unit=runBlocking {
        val player=Player()
        val song=JSONObject().put("id","track").put("title","Song").put("artist","Artist")
        LinkedPlayback(player).execute(JSONObject().put("action","addToQueue").put("song",song).put("next",true))
        assertEquals("track",player.added?.id);assertTrue(player.nextAdded)
        LinkedPlayback(player).execute(JSONObject().put("action","addToQueue").put("song",song))
        assertFalse(player.nextAdded)
        assertTrue(runCatching { LinkedPlayback(player).execute(JSONObject().put("action","addToQueue").put("song",JSONObject().put("id","").put("title","Song"))) }.isFailure)
    }
    @Test fun unsupportedCommandIsRejected(): Unit=runBlocking {
        assertTrue(runCatching{LinkedPlayback(Player()).execute(JSONObject().put("action","unknown"))}.isFailure)
    }
    @Test fun manualQueueFlagsAreOptionalInTransfers() {
        val queue = JSONArray().put(JSONObject().put("id", "old")).put(JSONObject().put("id", "new").put("manual", true))
        assertEquals(setOf(1), queue.manualQueueIndices())
    }
}
