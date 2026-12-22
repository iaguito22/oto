package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.remote.*
import io.github.iaguito22.oto.account.Account
import io.github.iaguito22.oto.account.Session
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramSocket
import java.net.InetAddress

internal class DeviceConnection(val player: DesktopPlayerConnection, private val prefs: Prefs, private val account: Account, parentScope: CoroutineScope, private val lyrics: io.github.iaguito22.oto.lyrics.LyricsStore? = null) : AutoCloseable {
    private var accountRequest: Job? = null
    @Volatile private var acceptingAccount = false
    private val accountStatusMutable = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val accountStatus = accountStatusMutable.asStateFlow()
    fun requestAccount() {
        accountRequest?.cancel()
        acceptingAccount = true
        accountStatusMutable.value = "Esperando la cuenta del móvil…"
        accountRequest = scope.launch { delay(120_000); acceptingAccount = false; accountStatusMutable.value = "Se agotó el tiempo para recibir la cuenta." }
    }
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val kv = OtoDirs.keyValue("local_link")
    private val identity = kv.getString("identity") ?: java.util.UUID.randomUUID().toString().also { kv.putString("identity", it) }
    private val secret = kv.getString("secret") ?: LocalLink.newSecret().also { kv.putString("secret", it) }
    // La misma cola, el mismo JSONArray: el enlace solo la reenvía cuando cambia (ver StateOutbox).
    private var queueCache: Pair<Any, JSONArray>? = null
    private fun queueJson(queue: List<io.github.iaguito22.oto.playback.QueueEntry>): JSONArray =
        queueCache?.takeIf { it.first === queue }?.second
            ?: JSONArray(queue.map { JSONObject().put("id", it.id).put("title", it.title).put("artist", it.artist).put("artwork", it.artwork).put("artistId", it.artistId).put("manual", it.manual) }).also { queueCache = queue to it }
    val adapter = object : LinkPlayer {
        override fun snapshot(): JSONObject {
            val s = player.state.value
            return JSONObject().put("name", "Oto Desktop").put("id", s.id).put("title", s.title).put("artist", s.artist).put("artwork", s.artwork).put("artistId", s.artists.firstOrNull()?.second)
                .put("playing", player.wantsPlayback()).put("buffering", s.buffering).put("duration", s.durationMs).put("position", player.position())
                .put("volume",player.volume.value).put("index", s.index).put("shuffle", player.shuffle.value).put("loop", player.loop.value)
                .put("wholeTracks", player.wholeTracks.value.takeIf { player.listMixAvailable.value })
                .put("queue", queueJson(player.queue.value))
                .put("radioSeed", player.radioSeed())
                .put("sourceKind", player.source.value?.kind).put("sourceTitle", player.source.value?.title).put("sourceLocal", player.source.value?.local)
        }
        override fun dj(mode: DjMode) = player.playDj(mode) {}
        override suspend fun like() { val s = player.state.value; s.id?.let { prefs.toggleLike(Heard(it,s.title,s.artist,s.artwork,s.artists.firstOrNull()?.second)) } }
        override fun toggle() = player.toggle()
        override fun next() = player.next()
        override fun previous() = player.previous()
        override fun seek(ms: Long) = player.seekTo(ms)
        override fun queueShuffle(on: Boolean) = player.setShuffle(on, null, temporary = true)
        override fun queueLoop(on: Boolean) = player.setLoop(if (on) LoopMode.All else LoopMode.Off, temporary = true)
        override fun wholeTracks(on: Boolean) = player.setWholeTracks(on)
        override fun shuffle(on: Boolean) = player.setShuffle(on)
        override fun loop(on: Boolean) = player.setLoop(on)
        override fun skip(index: Int) = player.skipTo(index)
        override fun move(from: Int, to: Int) = player.move(from, to)
        override fun remove(index: Int) = player.remove(index)
        override fun addToQueue(song: JSONObject, next: Boolean) {
            val track = Heard(song.getString("id"), song.getString("title"), song.optString("artist"), song.optString("artwork").takeUnless { it.isBlank() || it == "null" }, song.optString("artistId").takeUnless { it.isBlank() || it == "null" }).toSong()
            if (next) player.playNext(track) else player.enqueue(track)
        }
        override fun volume(value: Float) { player.adjustVolume(value - player.volume.value) }
        override fun setPlaying(on: Boolean) = player.setPlaying(on)
        override fun replace(state: JSONObject) {
            val a = state.getJSONArray("queue")
            val songs = (0 until a.length()).map { i -> a.getJSONObject(i).let { Heard(it.getString("id"), it.getString("title"), it.getString("artist"), it.optString("artwork").takeUnless { s -> s.isBlank() || s == "null" }, it.optString("artistId").takeUnless { s -> s.isBlank() || s == "null" }).toSong() } }
            player.prepareTransfer(songs, state.optInt("index").coerceIn(songs.indices), state.optLong("position"), state.optBoolean("shuffle"), a.manualQueueIndices(), state.transferredRadioSeed(), state.transferredSource())
        }
    }
    private val syncIssueMutable = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val syncIssue = syncIssueMutable.asStateFlow()
    private val replica = LibraryReplica(prefs, java.io.File(OtoDirs.filesDir, "library-replica.json"))
    val syncNotice = replica.notice
    private val bridge = LinkedPlayback(adapter)
    internal val mirror: RemoteMirror by lazy { RemoteMirror(link.remote, player.state, scope) }
    val link = LocalLink(scope, { adapter.snapshot().put("libraryHash", replica.digest()).put("lyricsHash", lyrics?.choices?.digest()) }) { command ->
        when (command.optString("action")) {
            "library" -> replica.export()
            "lyrics" -> lyrics?.choices?.export() ?: JSONObject()
            "sendAccount" -> {
                check(acceptingAccount) { "Abre el acceso desde el móvil en Oto Desktop primero" }
                acceptingAccount = false
                accountRequest?.cancel()
                try {
                    val data = command.getJSONObject("session")
                    val cookie = data.getString("cookie")
                    require("SAPISID" in cookie) { "La sesión del móvil no es válida" }
                    account.signIn(Session(cookie, data.optString("visitorData"), data.optString("dataSyncId"), data.optString("authUser", "0")))
                    accountStatusMutable.value = "Cuenta del móvil recibida y conectada."
                } catch (e: Exception) {
                    accountStatusMutable.value = "No se pudo conectar la cuenta del móvil."
                    throw e
                }
                JSONObject().put("ok", true)
            }
            // El móvil se acaba de traer la música: el ordenador pasa a mostrarlo y controlarlo.
            "follow" -> { mirror.follow(); JSONObject().put("ok", true) }
            // Recibida aquí, aunque llegue en pausa, deja de mostrarse lo del móvil.
            else -> bridge.execute(command).also { if (command.optString("action") == "transfer") mirror.release() }
        }
    }
    // El último equipo que se conectó: distingue «vinculado sin conexión» de «sin vincular».
    private val peerMutable = kotlinx.coroutines.flow.MutableStateFlow(kv.getString("peer"))
    val peer = peerMutable.asStateFlow()
    fun forgetPeer() { kv.putString("peer", null); peerMutable.value = null }
    private val sync = scope.launch {
        link.remote.collect { state ->
            state?.optString("name")?.takeIf { it.isNotBlank() && it != "null" && it != peerMutable.value }?.let { kv.putString("peer", it); peerMutable.value = it }
            if (state != null && state.optString("libraryHash") != replica.digest()) {
                runCatching { replica.merge(link.command(JSONObject().put("action", "library"))) }
                    .onSuccess { syncIssueMutable.value = null }.onFailure { syncIssueMutable.value = "No se pudo sincronizar: ${it.message}"; timber.log.Timber.w(it, "No se pudo sincronizar la biblioteca local") }
            } else { syncIssueMutable.value = null }
        }
    }
    // Desfases y letras descartadas. Un Oto anterior no manda el resumen y no se le pide nada.
    private val lyricsSync = lyrics?.let { scope.launch(Dispatchers.IO) { it.syncChoices(link) } }
    // Solo suena un equipo: al empezar aquí se pausa el móvil, y si empieza él se pausa esto (ver OneAtATime).
    private val turn = OneAtATime()
    private val oneAtATime = scope.launch(Dispatchers.Main) {
        kotlinx.coroutines.flow.combine(player.state, link.remote) { _, remote -> remote }.collect { remote ->
            when (turn.update(player.wantsPlayback(), remote?.optBoolean("playing"))) {
                OneAtATime.Action.PauseRemote -> launch {
                    runCatching { link.command(JSONObject().put("action", "pause")) }.onFailure { timber.log.Timber.w(it, "No se pudo pausar el móvil") }
                }
                OneAtATime.Action.PauseLocal -> player.setPlaying(false)
                OneAtATime.Action.None -> {}
            }
        }
    }
    // Rango fijo antes que aleatorio: así una regla de cortafuegos lo cubre (ver LinkPorts y FirewallHint).
    // Inicialización en IO para no bloquear el primer fotograma con bind de sockets ni probe UDP.
    @Volatile var port: Int = LinkPorts.FIRST
        private set
    val discoveryPort = LocalDiscovery.PORT
    private val discovery = LocalDiscovery(scope)
    @Volatile var host: String = "127.0.0.1"
        private set
    private val networkInit = scope.launch(Dispatchers.IO) {
        val bound = runCatching {
            LinkPorts.bind(kv.getLong("port", LinkPorts.FIRST.toLong()).toInt()) { link.listen(secret, it) }
                .also { kv.putLong("port", it.toLong()) }
        }.getOrDefault(LinkPorts.FIRST)
        port = bound
        discovery.advertise(identity, bound)
        host = runCatching { DatagramSocket().use { it.connect(InetAddress.getByName("8.8.8.8"), 53); it.localAddress.hostAddress } }.getOrDefault("127.0.0.1")
    }
    val pairing: String get() = JSONObject().put("oto", 1).put("identity",identity).put("host", host).put("port", port).put("secret", secret).toString()
    suspend fun send(action: String) = link.command(JSONObject().put("action", action))
    suspend fun transferThere() {
        val state = adapter.snapshot()
        require(!state.optString("id").isNullOrBlank()) { "Elige una canción antes" }
        adapter.setPlaying(false)
        link.command(JSONObject().put("action", "transfer").put("state", state))
        // Ya está en el móvil, aunque en pausa: el ordenador pasa a mostrarlo y controlarlo.
        mirror.follow()
    }
    suspend fun transferHere() {
        val state = link.remote.value ?: error("No hay un dispositivo conectado")
        link.command(JSONObject().put("action", "pause"))
        bridge.execute(JSONObject().put("action", "transfer").put("state", state))
        mirror.release()
        // Que el móvil pase a mostrar lo de aquí aunque esté en pausa (un móvil antiguo no lo entiende).
        runCatching { link.command(JSONObject().put("action", "follow")) }
    }
    override fun close() { sync.cancel(); oneAtATime.cancel(); discovery.close(); link.close(); scope.cancel() }
}
