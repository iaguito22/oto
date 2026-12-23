package io.github.iaguito22.oto.remote

import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.playback.Source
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
import org.json.JSONObject

class MobileConnection(private val app: OtoApp) {
    private val prefs = app.getSharedPreferences("oto_local_link", Context.MODE_PRIVATE)
    private val audioManager by lazy { app.getSystemService(AudioManager::class.java) }
    private val connectivityManager by lazy { app.getSystemService(ConnectivityManager::class.java) }
    var enabled = false
        private set
    private val player get() = app.player
    private val queueJson = QueueJson()
    // Siempre lo de este teléfono, aunque la interfaz esté mostrando el ordenador (ver PlayerConnection.Mirror).
    val adapter = object : LinkPlayer {
        override fun snapshot(): JSONObject {
            val s = player.localState.value
            val audio = audioManager
            val queue = player.sessionQueue.value
            return linkState("Oto móvil", s, queueJson.of(queue), player.localSource.value)
                .put("position", player.here { player.position() })
                .put("volume",audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()/audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)).put("index", queue.indexOfFirst { it.index == s.index }).put("shuffle", player.localShuffleEnabled()).put("loop", player.localLoopMode.value != LoopMode.Off)
                .put("wholeTracks", player.localWholeTracks.value)
                .put("radioSeed", player.localRadioSeed())
                .put("djGenre", if (player.localSource.value?.kind == "DJ") player.djGenre.value.orEmpty() else null)
        }
        override suspend fun like() { player.localState.value.toHeard()?.let { app.prefs.toggleLike(it) } }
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
        override fun continueDj(mode: DjMode, genre: String?) = player.continueDj(mode, genre)
        override fun addToQueue(song: SongItem, next: Boolean) = player.here { if (next) player.playNext(song) else player.enqueue(song) }
        override fun setPlaying(on: Boolean) = player.setLocalPlaying(on)
        override fun volume(value: Float) {
            val audio = audioManager
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)*value).toInt(), 0)
        }
        override fun replace(songs: List<SongItem>, index: Int, positionMs: Long, shuffled: Boolean, manual: Set<Int>, radioSeed: String?, source: Source?) =
            player.prepareTransfer(songs, index, positionMs, shuffled, manual, radioSeed, source)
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
    suspend fun addToRemoteQueue(song: Heard) {
        check(link.remote.value != null) { "El ordenador no está conectado" }
        link.command(JSONObject().put("action", "addToQueue").put("next", false).put("song", song.toJson()))
    }
    suspend fun sendAccount() {
        val session = app.account.session.value ?: error("Inicia sesión en Oto móvil primero")
        val data = JSONObject().put("cookie", session.cookie).put("visitorData", session.visitorData)
            .put("dataSyncId", session.dataSyncId).put("authUser", session.authUser)
        link.command(JSONObject().put("action", "sendAccount").put("session", data))
    }
    suspend fun transferThere() = withContext(Dispatchers.Main) {
        bridge.sendTo(link)
        // Ya está en el ordenador, aunque en pausa: el teléfono pasa a mostrarlo y controlarlo.
        adopt = true; followRemote(link.remote.value)
    }
    suspend fun transferHere() = withContext(Dispatchers.Main) {
        // Traída aquí, aunque llegue en pausa, la gota vuelve a ser de este teléfono.
        bridge.bringFrom(link) { adopt = false; followingMutable.value = null; player.hideRemote() }
    }

    private companion object {
        val HOST_REGEX = Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}")
    }
}
