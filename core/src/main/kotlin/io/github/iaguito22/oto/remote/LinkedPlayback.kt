package io.github.iaguito22.oto.remote

import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.playback.Source
import io.github.iaguito22.oto.toSong
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

fun JSONArray.manualQueueIndices(): Set<Int> = buildSet {
    for (index in 0 until length()) {
        val entry = optJSONObject(index) ?: continue
        if (entry.optBoolean("manual")) add(index)
    }
}

/** De dónde venía la música en el otro dispositivo («Tu lista · rock»), para seguir mostrándolo aquí. */
fun JSONObject.transferredSource(): Source? {
    val title = textOrNull("sourceTitle") ?: return null
    // Las listas se sincronizan con el mismo id: con él, el origen se puede abrir también aquí.
    return Source(textOrNull("sourceKind") ?: "Lista", title, local = textOrNull("sourceLocal"))
}

interface LinkPlayer {
    fun snapshot(): JSONObject
    fun toggle()
    fun next()
    fun previous()
    fun seek(ms: Long)
    fun shuffle(on: Boolean)
    fun loop(on: Boolean)
    fun queueShuffle(on: Boolean)
    fun queueLoop(on: Boolean)
    fun wholeTracks(on: Boolean)
    fun skip(index: Int)
    fun move(from: Int, to: Int)
    fun remove(index: Int)
    /** [next] elige siguiente o final del bloque manual. */
    fun addToQueue(song: SongItem, next: Boolean)
    fun volume(value: Float)
    suspend fun like()
    /** Prepara aquí la sesión del otro equipo, sin que suene todavía. */
    fun replace(songs: List<SongItem>, index: Int, positionMs: Long, shuffled: Boolean, manual: Set<Int>, radioSeed: String?, source: Source?)
    fun setPlaying(on: Boolean)
    /** Empieza la mezcla del DJ en este dispositivo. */
    fun dj(mode: DjMode) {}
    /**
     * La cola recibida era del DJ: sigue pinchando aquí desde la canción que hay puesta, sin tocarla. [genre]: al que se
     * ceñía («»: todo lo tuyo); null si el otro no lo dijo (2.4.1 y anteriores).
     */
    fun continueDj(mode: DjMode, genre: String?) {}
}

/** Lo que suena en el otro dispositivo, leído de su estado periódico. */
data class RemoteNow(val id: String, val title: String, val artist: String, val artwork: String?, val playing: Boolean, val buffering: Boolean) {
    companion object {
        fun of(state: JSONObject?): RemoteNow? {
            state ?: return null
            val id = state.textOrNull("id") ?: return null
            return RemoteNow(id, state.text("title"), state.text("artist"), state.textOrNull("artwork"), state.optBoolean("playing"), state.optBoolean("buffering"))
        }

        /**
         * Si el reproductor local debe mostrar y controlar lo del otro dispositivo: solo si suena allí (o se mandó allí,
         * [previous]). Se mantiene tras pausar allí, para poder reanudarlo; lo local manda en cuanto suena.
         * Antes, sin nada cargado aquí, se mostraba lo de allí aunque estuviera en pausa: al abrir el PC
         * salía siempre «sonando en el móvil» con la última canción del móvil (Iago, 25/11).
         */
        @Suppress("UNUSED_PARAMETER")
        fun follow(previous: Boolean, localHasSong: Boolean, localPlaying: Boolean, remote: RemoteNow?): Boolean = when {
            remote == null || localPlaying -> false
            remote.playing -> true
            else -> previous
        }
    }
}

/** Las órdenes se ejecutan en el hilo de UI de la plataforma. */
class LinkedPlayback(private val player: LinkPlayer) {
    suspend fun execute(message: JSONObject): JSONObject {
        when(message.getString("action")) {
            "like" -> player.like()
            "toggle" -> player.toggle()
            "next" -> player.next()
            "previous" -> player.previous()
            "seek" -> player.seek(message.getLong("position").coerceAtLeast(0))
            "shuffle" -> player.shuffle(message.getBoolean("value"))
            "loop" -> player.loop(message.getBoolean("value"))
            "queueShuffle" -> player.queueShuffle(message.getBoolean("value"))
            "queueLoop" -> player.queueLoop(message.getBoolean("value"))
            "wholeTracks" -> player.wholeTracks(message.getBoolean("value"))
            "skip" -> player.skip(message.getInt("index"))
            "move" -> player.move(message.getInt("from"), message.getInt("to"))
            "remove" -> player.remove(message.getInt("index"))
            "addToQueue" -> {
                val song = message.getJSONObject("song")
                require(song.getString("id").isNotBlank() && song.getString("title").isNotBlank())
                player.addToQueue(song.toHeard().toSong(), message.optBoolean("next", false))
            }
            "volume" -> player.volume(message.getDouble("value").toFloat().coerceIn(0f, 1f))
            "pause" -> player.setPlaying(false)
            "dj" -> player.dj(DjMode.fromSessionName(message.optString("mode")) ?: DjMode.Club)
            "transfer" -> {
                val state = message.getJSONObject("state")
                val queue = state.getJSONArray("queue")
                require(queue.length() in 1..10000)
                val songs = List(queue.length()) { queue.getJSONObject(it).toHeard().toSong() }
                // Viaja la cola, no la sesión del DJ: llega como cola normal y se anuncia «DJ» cuando la de aquí está en marcha.
                val from = state.transferredSource()
                val dj = from?.takeIf { it.kind == "DJ" }?.let { DjMode.fromSessionTitle(it.title) ?: DjMode.Club }
                val source = from.takeIf { dj == null }
                player.replace(songs, state.optInt("index").coerceIn(songs.indices), state.optLong("position"), state.optBoolean("shuffle"),
                    queue.manualQueueIndices(), state.textOrNull("radioSeed"), source)
                withTimeout(12_000) {
                    while (true) {
                        val now = player.snapshot()
                        if (now.optString("id") == state.getString("id") && !now.optBoolean("buffering") && now.optLong("duration") > 0) break
                        delay(50)
                    }
                }
                player.seek(state.optLong("position"))
                player.loop(state.optBoolean("loop"))
                player.setPlaying(state.optBoolean("playing"))
                if (dj != null) player.continueDj(dj, if (state.has("djGenre")) state.text("djGenre") else null)
            }
            else -> error("Orden no compatible")
        }
        return JSONObject().put("ok", true)
    }

    /** Lo que suena aquí sigue en el otro equipo. */
    suspend fun sendTo(link: LocalLink) {
        val state = player.snapshot()
        require(state.textOrNull("id") != null) { "Elige una canción antes" }
        player.setPlaying(false)
        link.command(JSONObject().put("action", "transfer").put("state", state))
    }

    /** Lo que suena en el otro equipo sigue aquí. [onArrived]: ya está aquí, aunque llegue en pausa. */
    suspend fun bringFrom(link: LocalLink, onArrived: () -> Unit) {
        val state = link.remote.value ?: error("No hay un dispositivo conectado")
        link.command(JSONObject().put("action", "pause"))
        execute(JSONObject().put("action", "transfer").put("state", state))
        onArrived()
        // Que el otro pase a mostrar lo de aquí aunque esté en pausa (uno antiguo no lo entiende).
        runCatching { link.command(JSONObject().put("action", "follow")) }
    }
}
