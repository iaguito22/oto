package io.github.iaguito22.oto.remote

import io.github.iaguito22.oto.dj.DjMode
import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.github.iaguito22.oto.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

class MobileConnection(private val app: OtoApp) {
    private val prefs = app.getSharedPreferences("oto_local_link", Context.MODE_PRIVATE)
    private val audioManager by lazy { app.getSystemService(AudioManager::class.java) }
    private val connectivityManager by lazy { app.getSystemService(ConnectivityManager::class.java) }
    var enabled = false
        private set
    private val player get() = app.player
    // La misma cola, el mismo JSONArray: el enlace solo la reenvía cuando cambia (ver StateOutbox).
    private var queueCache: Pair<Any, JSONArray>? = null
    private fun queueJson(queue: List<io.github.iaguito22.oto.playback.QueueEntry>): JSONArray =
        queueCache?.takeIf { it.first === queue }?.second
            ?: JSONArray(queue.map { JSONObject().put("id",it.id).put("title",it.title).put("artist",it.artist).put("artwork",it.artwork).put("artistId",it.artistId).put("manual",it.manual) }).also { queueCache = queue to it }
    // Siempre lo de este teléfono, aunque la interfaz esté mostrando el ordenador (ver PlayerConnection.Mirror).
    val adapter = object : LinkPlayer {
        override fun snapshot(): JSONObject {
            val s = player.localState.value
            val audio = audioManager
            val position = player.here { player.position() }
            val queue = player.sessionQueue.value
            return JSONObject().put("name", "Oto móvil").put("id", s.id).put("title", s.title).put("artist", s.artist).put("artwork", s.artwork).put("artistId", s.artists.firstOrNull()?.second)
                .put("playing", s.playing).put("buffering", s.buffering).put("duration", s.durationMs).put("position", position)
                .put("volume",audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()/audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)).put("index", queue.indexOfFirst { it.index == s.index }).put("shuffle", player.localShuffleEnabled()).put("loop", player.localLoopMode.value != LoopMode.Off)
                .put("wholeTracks", player.localWholeTracks.value)
                .put("queue", queueJson(queue))
                .put("radioSeed", player.localRadioSeed())
                .put("sourceKind", player.localSource.value?.kind).put("sourceTitle", player.localSource.value?.title).put("sourceLocal", player.localSource.value?.local)
        }
        override suspend fun like() { val s = player.localState.value; s.id?.let { app.prefs.toggleLike(Heard(it,s.title,s.artist,s.artwork,s.artists.firstOrNull()?.second)) } }
        override fun toggle() = player.here { player.toggle() }
        override fun next() = player.here { player.next() }
        override fun previous() = player.here { player.previous() }
        override fun seek(ms: Long) = player.here { player.seekTo(ms) }
        override fun queueShuffle(on: Boolean) = player.here { player.setShuffle(on, null, temporary = true) }
        override fun queueLoop(on: Boolean) = player.here { player.setLoop(if (on) LoopMode.All else LoopMode.Off, temporary = true) }
        override fun wholeTracks(on: Boolean) = player.here { player.setWholeTracks(on) }
        override fun shuffle(on: Boolean) = player.here { player.setShuffle(on) }
        override fun loop(on: Boolean) = player.here { player.setLoop(if(on) LoopMode.All else LoopMode.Off) }
        override fun skip(index: Int) {
            val entry = player.sessionQueue.value.getOrNull(index) ?: return
            player.here { player.skipTo(entry.index) }
        }
        override fun move(from: Int, to: Int) = player.moveInQueue(from, to)
        override fun remove(index: Int) {
            val entry = player.sessionQueue.value.getOrNull(index) ?: return
            player.here { player.remove(entry.index) }
        }
        override fun dj(mode: DjMode) = player.here { player.playDj(mode) {} }
        override fun addToQueue(song: JSONObject, next: Boolean) {
            val track=Heard(song.getString("id"),song.getString("title"),song.optString("artist"),song.optString("artwork").takeUnless { it.isBlank() || it=="null" },song.optString("artistId").takeUnless { it.isBlank() || it=="null" }).toSong()
            player.here { if(next) player.playNext(track) else player.enqueue(track) }
        }
        override fun setPlaying(on: Boolean) = player.setLocalPlaying(on)
        override fun volume(value: Float) {
            val audio = audioManager
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)*value).toInt(), 0)
        }
        override fun replace(state: JSONObject) {
            val a = state.getJSONArray("queue")
            val songs = (0 until a.length()).map { i -> a.getJSONObject(i).let { Heard(it.getString("id"),it.getString("title"),it.getString("artist"),it.optString("artwork").takeUnless { s -> s.isBlank() || s=="null" },it.optString("artistId").takeUnless { s -> s.isBlank() || s=="null" }).toSong() } }
            player.prepareTransfer(songs, state.optInt("index").coerceIn(songs.indices), state.optLong("position"), state.optBoolean("shuffle"), a.manualQueueIndices(), state.transferredRadioSeed(), state.transferredSource())
        }
    }
    private val followingMutable = kotlinx.coroutines.flow.MutableStateFlow<RemoteNow?>(null)
    /** Lo del ordenador cuando el teléfono lo está mostrando y controlando como si sonara aquí. */
    val following = followingMutable.asStateFlow()
    private val mirror = object : io.github.iaguito22.oto.playback.PlayerConnection.Mirror {
        private var last = 0L
        override fun send(action: String, fill: (JSONObject) -> Unit) {
            app.scope.launch { runCatching { link.command(JSONObject().put("action", action).also(fill)) }.onFailure { timber.log.Timber.w(it, "No se pudo enviar %s al ordenador", action) } }
        }
        override fun handOff(state: JSONObject) {
            // La última manda: si se ponen dos seguidas, no importa en qué orden contesta el ordenador.
            val stamp = ++last
            app.scope.launch { runCatching { if (stamp == last) link.command(JSONObject().put("action", "transfer").put("state", state)) }.onFailure { timber.log.Timber.w(it, "No se pudo pasar la canción al ordenador") } }
        }
    }
    // Pedido seguir al ordenador antes de que llegue su estado nuevo: se mantiene hasta ver una canción allí.
    private var adopt = false
    private fun followRemote(state: JSONObject?) {
        val now = RemoteNow.of(state)
        val local = player.localState.value
        val follow = RemoteNow.follow(followingMutable.value != null || adopt, local.id != null, local.playing, now)
        if (now != null) adopt = false
        if (follow && state != null) { player.showRemote(state, mirror); followingMutable.value = now }
        else { player.hideRemote(); followingMutable.value = null }
    }
    // Solo suena un equipo: al empezar aquí se pausa el ordenador, y si empieza él se pausa esto (ver OneAtATime).
    private val turn = OneAtATime()
    private fun keepOnePlaying(state: JSONObject?) {
        when (turn.update(player.localState.value.playing, state?.optBoolean("playing"))) {
            OneAtATime.Action.PauseRemote -> app.scope.launch {
                runCatching { link.command(JSONObject().put("action", "pause")) }.onFailure { timber.log.Timber.w(it, "No se pudo pausar el ordenador") }
            }
            OneAtATime.Action.PauseLocal -> player.setLocalPlaying(false)
            OneAtATime.Action.None -> {}
        }
    }
    private val syncIssueMutable = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val syncIssue = syncIssueMutable.asStateFlow()
    private val replica = LibraryReplica(app.prefs, java.io.File(app.filesDir, "library-replica.json"))
    val syncNotice = replica.notice
    private val bridge = LinkedPlayback(adapter)
    val link: LocalLink = LocalLink(app.scope, { adapter.snapshot().put("libraryHash",replica.digest()).put("lyricsHash",app.lyrics.choices.digest()) }) { command ->
        when(command.optString("action")) {
            "library" -> replica.export()
            "lyrics" -> app.lyrics.choices.export()
            // El ordenador se acaba de traer la música: el teléfono pasa a mostrarlo y controlarlo.
            "follow" -> withContext(Dispatchers.Main) { adopt = true; followRemote(link.remote.value); JSONObject().put("ok", true) }
            else -> bridge.execute(command).also {
                // Recibida aquí, aunque llegue en pausa, la gota vuelve a ser de este teléfono.
                if(command.optString("action")=="transfer") withContext(Dispatchers.Main) { adopt = false; followingMutable.value = null; player.hideRemote() }
            }
        }
    }
    init {
        // En el hilo de la interfaz, como todo lo del reproductor. Sonar aquí (auriculares, notificación, «Traer aquí») lo suelta.
        app.scope.launch(Dispatchers.Main) {
            kotlinx.coroutines.flow.combine(link.remote, player.localState) { state, _ -> state }.collect { followRemote(it); keepOnePlaying(it) }
        }
        app.scope.launch(Dispatchers.IO) {
            var lastCheckedHash: String? = null
            link.remote.collect { state ->
                val remoteHash = state?.optString("libraryHash")?.takeIf { it.isNotEmpty() } ?: return@collect
                if (remoteHash == lastCheckedHash) return@collect
                if (remoteHash != replica.digest()) {
                    runCatching { replica.merge(link.command(JSONObject().put("action","library"))) }
                        .onSuccess { lastCheckedHash = remoteHash; syncIssueMutable.value = null }
                        .onFailure { syncIssueMutable.value = "No se pudo sincronizar: ${it.message}"; timber.log.Timber.w(it,"No se pudo sincronizar la biblioteca local") }
                } else {
                    lastCheckedHash = remoteHash
                }
            }
        }
        // Desfases y letras descartadas. Un Oto anterior no manda el resumen y no se le pide nada.
        app.scope.launch(Dispatchers.IO) { app.lyrics.syncChoices(link) }
    }
    val canResume get() = prefs.contains("pair")
    /** El puerto del ordenador según el último QR (para la pista del cortafuegos). */
    val pairedPort: Int? get() = portFromPair(prefs.getString("pair", null))
    fun pair(text: String) {
        val json = JSONObject(text)
        require(json.getInt("oto") == 1)
        require(json.getInt("port") in 1..65535)
        require(java.util.Base64.getUrlDecoder().decode(json.getString("secret")).size == 32)
        val host = json.getString("host")
        require(HOST_REGEX.matches(host))
        prefs.edit().putString("pair", text).apply()
        androidx.core.content.ContextCompat.startForegroundService(app, android.content.Intent(app, ConnectionService::class.java))
    }
    private var discoveryJob: Job? = null
    private var wifiCallback: android.net.ConnectivityManager.NetworkCallback? = null
    fun start() {
        val saved = prefs.getString("pair", null) ?: return
        val json = JSONObject(saved)
        val host = json.getString("host")
        val port = json.getInt("port")
        val secret = json.getString("secret")
        enabled = true; player.connect()
        if (isOnWifi()) {
            link.connect(host, port, secret, app.idleWork::awaitAllowed)
        } else {
            link.pauseReconnect()
        }
        registerWifiWatcher(host, port, secret)
        discoveryJob?.cancel()
        discoveryJob = app.scope.launch(Dispatchers.IO) {
            val discovery = LocalDiscovery(app.scope)
            var backoffMs = 5_000L
            while (isActive) {
                if (link.remote.value != null) {
                    backoffMs = 5_000L
                    link.remote.first { it == null }
                    continue
                }
                delay(backoffMs)
                app.idleWork.awaitAllowed()
                if (link.remote.value != null) {
                    backoffMs = 5_000L
                    continue
                }
                if (!json.has("identity") || !isOnWifi()) {
                    backoffMs = (backoffMs * 2L).coerceAtMost(60_000L)
                    continue
                }
                val found = discovery.find(json.getString("identity"))
                if (found != null) {
                    link.connect(found.first, found.second, secret, app.idleWork::awaitAllowed)
                    backoffMs = 5_000L
                } else {
                    backoffMs = (backoffMs * 2L).coerceAtMost(60_000L)
                }
            }
        }
    }

    private fun registerWifiWatcher(host: String, port: Int, secret: String) {
        val cm = connectivityManager ?: return
        unregisterWifiWatcher()
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) {
                if (enabled && isOnWifi() && link.remote.value == null) {
                    link.connect(host, port, secret, app.idleWork::awaitAllowed)
                }
            }
            override fun onLost(network: android.net.Network) {
                if (enabled && !isOnWifi()) {
                    link.pauseReconnect()
                }
            }
        }
        val req = android.net.NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        runCatching {
            cm.registerNetworkCallback(req, cb)
            wifiCallback = cb
        }
    }

    private fun unregisterWifiWatcher() {
        val cb = wifiCallback ?: return
        wifiCallback = null
        runCatching { connectivityManager?.unregisterNetworkCallback(cb) }
    }

    private fun isOnWifi(): Boolean {
        val cm = connectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }
    fun disconnect() {
        enabled=false; unregisterWifiWatcher(); discoveryJob?.cancel(); prefs.edit().remove("pair").apply(); link.close()
        app.stopService(android.content.Intent(app, ConnectionService::class.java))
    }
    suspend fun send(action: String) = link.command(JSONObject().put("action",action))
    suspend fun addToRemoteQueue(song: Heard) {
        check(link.remote.value != null) { "El ordenador no está conectado" }
        link.command(JSONObject().put("action", "addToQueue").put("next", false)
            .put("song", JSONObject().put("id", song.id).put("title", song.title)
                .put("artist", song.artist).put("artwork", song.artwork).put("artistId", song.artistId)))
    }
    suspend fun sendAccount() {
        val session = app.account.session.value ?: error("Inicia sesión en Oto móvil primero")
        val data = JSONObject().put("cookie", session.cookie).put("visitorData", session.visitorData)
            .put("dataSyncId", session.dataSyncId).put("authUser", session.authUser)
        link.command(JSONObject().put("action", "sendAccount").put("session", data))
    }
    suspend fun transferThere() = withContext(Dispatchers.Main) {
        val state=adapter.snapshot(); require(!state.optString("id").isNullOrBlank()) { "Elige una canción" }
        adapter.setPlaying(false)
        link.command(JSONObject().put("action","transfer").put("state",state))
        // Ya está en el ordenador, aunque en pausa: el teléfono pasa a mostrarlo y controlarlo.
        adopt = true; followRemote(link.remote.value)
    }
    suspend fun transferHere() = withContext(Dispatchers.Main) {
        val state=link.remote.value ?: error("No hay un dispositivo conectado")
        link.command(JSONObject().put("action","pause"))
        bridge.execute(JSONObject().put("action","transfer").put("state",state))
        // Traída aquí, aunque llegue en pausa, la gota vuelve a ser de este teléfono.
        adopt = false; followingMutable.value = null; player.hideRemote()
        // Que el ordenador pase a mostrar lo de aquí aunque esté en pausa (uno antiguo no lo entiende).
        runCatching { link.command(JSONObject().put("action","follow")) }
    }

    private companion object {
        val HOST_REGEX = Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}")
    }
}
