package io.github.iaguito22.oto.playback

import com.metrolist.innertube.InnerTube
import com.metrolist.innertube.YouTube
import com.metrolist.innertubex.InnerTubeLogEvent
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities
import com.metrolist.innertubex.extraction.YtConfigParser
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.metrolist.innertubex.extraction.PlayerConfig
import io.github.iaguito22.oto.KeyValueFile
import io.github.iaguito22.oto.OtoDirs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock

/**
 * Único punto de extracción de streams. Adaptado de `InnerTubeXPlayer` de Metrolist (GPL-3.0):
 * pide a InnerTubeX solo URL directas (sin HLS ni SABR), que es lo que ExoPlayer y DesktopAudioPlayer reproducen de forma progresiva.
 */
object InnerTubeXPlayer {
    private const val TAG = "InnerTubeX"
    private const val CLIENT_FAILURE_TTL_MS = 5 * 60 * 1000L
    private const val DEFAULT_STREAM_TTL_SECONDS = 5 * 60
    private const val PLAYER_REQUEST_TIMEOUT_MS = 30_000L
    private const val VISITOR_DATA_TIMEOUT_MS = 30_000L
    private const val CONFIG_REFRESH_MS = 60 * 60 * 1000L
    private const val CONFIG_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000L

    @Volatile private var currentBundle: Bundle? = null
    private val bundleMutex = Mutex()
    private val clientFailures = ConcurrentHashMap<String, FailedClients>()

    fun interface PoTokenCallback {
        suspend fun obtain(videoId: String, sessionId: String): Pair<String, String>?
    }

    private val defaultTokenProvider = object : TokenProvider {
        override val capabilities = TokenProviderCapabilities(providers = emptySet(), usesWebView = false)
        override suspend fun getPoToken(videoId: String, visitorData: String, cookie: String?): PoTokenResult? = null
    }

    @Volatile
    var tokenProvider: TokenProvider = defaultTokenProvider

    /** La identidad sin cuenta; la pone cada aplicación al arrancar. Sin ella no se cambia nunca. */
    @Volatile var visitor: VisitorIdentity? = null
    private val rejections = PlayerRejections()

    /** Las pruebas ponen aquí un YouTube simulado. */
    internal var transport: () -> InnerTube.ExtractionTransport = YouTube::extractionTransport
        set(value) { field = value; currentBundle = null }

    /** Las pruebas la acortan. */
    @Volatile internal var patience = NetworkPatience()

    @Synchronized
    fun initialize(customCallback: PoTokenCallback? = null) {
        if (customCallback != null) {
            tokenProvider = object : TokenProvider {
                override val capabilities = TokenProviderCapabilities(
                    providers = setOf(PoTokenProviderKind.WEB_BOTGUARD),
                    usesWebView = true,
                )
                override suspend fun getPoToken(videoId: String, visitorData: String, cookie: String?): PoTokenResult? =
                    customCallback.obtain(videoId, visitorData)?.let { (streaming, playerReq) ->
                        PoTokenResult(
                            playerRequestToken = playerReq,
                            streamingDataToken = streaming,
                            visitorData = visitorData,
                        )
                    }
            }
        }
    }

    private val inFlight = ConcurrentHashMap<Pair<String, Tier>, kotlinx.coroutines.CompletableDeferred<Result<Stream>>>()

    /** [tier]: la calidad que se decidió para esta canción (ver [Tier]); la misma en cada vuelta a pedirla. */
    suspend fun resolve(videoId: String, tier: Tier): Result<Stream> {
        val key = videoId to tier
        val own = kotlinx.coroutines.CompletableDeferred<Result<Stream>>()
        while (true) {
            val existing = inFlight.putIfAbsent(key, own) ?: break
            try {
                return existing.await()
            } catch (_: CancellationException) {
                // Quien la pedía lo ha dejado (una descarga quitada, un salto): si a esta no la ha parado nadie, la pide ella.
                currentCoroutineContext().ensureActive()
                inFlight.remove(key, existing)
            }
        }
        val result = try {
            withTimeoutOrNull(patience.totalMs) { ask(videoId, tier) } ?: Result.failure(SocketTimeoutException("YouTube tarda demasiado"))
        } catch (e: CancellationException) {
            inFlight.remove(key, own)
            own.cancel(e)
            throw e
        }
        inFlight.remove(key, own)
        own.complete(result)
        return result
    }

    private suspend fun ask(videoId: String, tier: Tier): Result<Stream> {
        var seen = rejections.count
        var answer = extract(videoId, tier)
        // Sin cuenta, la identidad puede ser de las que YouTube rechaza: se pide otra y se repite, con tope.
        for (again in 1..VisitorIdentity.MAX_REPLACEMENTS) {
            val error = answer.exceptionOrNull() ?: break
            if (error !is SessionChanged) {
                val rejected = rejections.identitySince(seen) ?: break
                if (visitor?.replace(rejected) != true) break
            }
            seen = rejections.count
            answer = extract(videoId, tier)
        }
        return answer
    }

    /** Al cambiar de identidad o de cuenta, InnerTubeX cancela lo que estaba en curso. Nadie ha parado esta canción: se repite. */
    private class SessionChanged(cause: CancellationException) : IllegalStateException("La sesión de YouTube cambió", cause)

    private suspend fun extract(videoId: String, tier: Tier): Result<Stream> {
        val watch = SilenceWatch(patience)
        return try {
            val hints = ContentHints().withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true)
            val stream = requireNotNull(
                withContext(watch) {
                    bundle().extractor.extract(
                        videoId = videoId,
                        hints = hints,
                        excludedClients = failedClients(videoId),
                        // HIGH: la mejor que haya (opus ~160 kbps; con Premium, más). LOW: el AAC más ligero (~48 kbps).
                        audioQuality = if (tier == Tier.Low) AudioQuality.LOW else AudioQuality.HIGH,
                        clientPlaybackNonce = generateClientPlaybackNonce(),
                    )
                },
            ) { "InnerTubeX no devolvió ningún stream" }
            check(stream.sabrBootstrap == null) { "SABR no está soportado" }
            Result.success(stream.toStream())
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            Result.failure(if (watch.gaveUp) SocketTimeoutException("YouTube no contesta") else SessionChanged(e))
        } catch (e: StreamResolveException) {
            // Sin red no es un fallo de la canción: que se distinga siempre, también si InnerTubeX no dice la causa.
            Result.failure(if (e.reason == StreamResolveException.Reason.NETWORK) networkCause(e) else e)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** El plazo de cada cliente, vencido, llega como una excepción cualquiera: es la red, y así se reintenta. */
    private fun networkCause(e: StreamResolveException): Throwable {
        val cause = e.cause ?: return IOException(e.message, e)
        val late = generateSequence(cause) { it.cause }.take(6).any { it is TimeoutCancellationException }
        return if (late) IOException("YouTube tarda demasiado", cause) else cause
    }

    /** El cliente que dio esta URL la vio rechazada: se salta durante unos minutos para este vídeo. */
    fun markClientFailed(videoId: String, client: String) {
        clientFailures.compute(videoId) { _, f -> FailedClients(f?.names.orEmpty() + client, System.currentTimeMillis()) }
    }

    fun clearClientFailures() = clientFailures.clear()

    suspend fun refreshAfterStreamRejection(): Boolean {
        // La configuración guardada puede ser la de un reproductor que YouTube ya no acepta: la próxima, de nuevo.
        cachedLoginConfig = null
        cachedVisitorConfig = null
        configPrefs.clear()
        return bundle().cipher.refreshAfterStreamRejection()
    }

    private fun failedClients(videoId: String): Set<String> {
        val f = clientFailures[videoId] ?: return emptySet()
        if (System.currentTimeMillis() - f.at !in 0 until CLIENT_FAILURE_TTL_MS) {
            clientFailures.remove(videoId, f)
            return emptySet()
        }
        return f.names
    }

    // El transporte de YouTube cambia de generación al cambiar de cuenta o de visitorData: entonces se rehace todo.
    private suspend fun bundle(): Bundle {
        transport().let { t -> currentBundle?.takeIf { it.generation == t.generation }?.let { return it } }
        return bundleMutex.withLock {
            val transport = transport()
            currentBundle?.takeIf { it.generation == transport.generation }?.let { return@withLock it }
            try {
                currentBundle?.cipher?.dispose()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "No se pudo liberar el cifrado anterior")
            }
            rejections.watch(transport.httpClient)
            SilenceWatch.install(transport.httpClient)
            val store = RemotePlayerConfigStore(transport.httpClient, configRepository, logger)
            val cipher = YouTubeCipherService(transport.httpClient, store, logger)
            val extractor = PatientExtractor.create(
                YtConfigParserImpl(transport.httpClient, transport.innerTube, store, logger).resilient(),
                cipher, transport.innerTube, tokenProvider, logger, PLAYER_REQUEST_TIMEOUT_MS, VISITOR_DATA_TIMEOUT_MS,
            )
            Bundle(transport.generation, cipher, extractor).also { currentBundle = it }
        }
    }

    private val configRepository: PlayerConfigRepository by lazy {
        PrefsPlayerConfigRepository(OtoDirs.keyValue("innertubex_player_config"))
    }

    private val logger = InnerTubeLogger { e: InnerTubeLogEvent ->
        if (!Timber.isPlanted) return@InnerTubeLogger
        val details = if (e.details.isEmpty()) "" else e.details.entries.joinToString(prefix = " [", postfix = "]") { "${it.key}=${it.value}" }
        val t = Timber.tag(e.tag)
        when (e.level) {
            InnerTubeLogLevel.DEBUG -> t.d(e.message + details)
            InnerTubeLogLevel.INFO -> t.i(e.message + details)
            InnerTubeLogLevel.WARN -> t.w(e.message + details)
            InnerTubeLogLevel.ERROR -> t.e(e.message + details)
        }
    }

    class Stream(
        val url: String,
        val headers: Map<String, String>,
        val client: String,
        val expiresInSeconds: Int,
        val requireBoundedRange: Boolean,
        val rangeChunkSizeBytes: Long,
        val useRangeChunks: Boolean,
        val loudnessDb: Double?,
        val contentLength: Long?,
        val quality: Quality,
        /** El formato exacto: si al volver a pedirla a mitad de canción llega otro, lo guardado ya no le sirve. */
        val itag: Int,
        /** Con cuenta, a esta URL se avisa de que ha sonado: así cuenta en el historial de YouTube. */
        val tracking: String?,
    )

    private fun ExtractedStream.toStream() = Stream(
        url = audioUrl,
        headers = headers,
        client = clientName,
        expiresInSeconds = expiresAt
            ?.let { ((it.toEpochMilliseconds() - Clock.System.now().toEpochMilliseconds()) / 1000L).toInt() }
            ?.coerceAtLeast(1)
            ?: DEFAULT_STREAM_TTL_SECONDS,
        requireBoundedRange = requireBoundedRange,
        rangeChunkSizeBytes = rangeChunkSizeBytes,
        useRangeChunks = useRangeChunks,
        loudnessDb = loudnessDb,
        contentLength = contentLengthBytes,
        quality = Quality(
            codec = codecs?.substringBefore('.')?.ifBlank { null } ?: mimeType?.substringAfter('/')?.substringBefore(';') ?: "audio",
            bitrate = bitrate,
            sampleRate = sampleRate,
        ),
        itag = itag,
        tracking = playbackTracking?.playbackUrl,
    )

    private data class Bundle(val generation: Long, val cipher: YouTubeCipherService, val extractor: InnerTubeExtractor)

    private data class FailedClients(val names: Set<String>, val at: Long)

    /**
     * La configuración del reproductor de YouTube, guardada: la última buena se usa al momento (y se renueva aparte si
     * tiene más de [CONFIG_REFRESH_MS]). Pedirla cuesta una página entera y InnerTubeX le da 15 s: con poca cobertura
     * no llegaba nunca y ninguna canción empezaba. Si YouTube rechaza una URL, se tira (ver [refreshAfterStreamRejection]).
     */
    private fun YtConfigParser.resilient(): YtConfigParser = object : YtConfigParser by this {
        override suspend fun fetchConfig(videoId: String, useLoginCookies: Boolean): PlayerConfig {
            val saved = savedConfig(useLoginCookies)
            if (saved != null && System.currentTimeMillis() - saved.second < CONFIG_MAX_AGE_MS) {
                if (System.currentTimeMillis() - saved.second > CONFIG_REFRESH_MS && refreshing.compareAndSet(false, true)) {
                    background.launch {
                        try { runCatching { live(videoId, useLoginCookies) }.onFailure { Timber.tag(TAG).w(it, "No se pudo renovar la configuración") } }
                        finally { refreshing.set(false) }
                    }
                }
                return saved.first
            }
            return try {
                live(videoId, useLoginCookies)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saved?.first ?: throw e
            }
        }

        override suspend fun fetchEmbeddedConfig(videoId: String, useLoginCookies: Boolean): PlayerConfig =
            SilenceWatch.watching { this@resilient.fetchEmbeddedConfig(videoId, useLoginCookies) }

        private suspend fun live(videoId: String, useLoginCookies: Boolean): PlayerConfig =
            try {
                SilenceWatch.watching { this@resilient.fetchConfig(videoId, useLoginCookies) }
            } catch (_: IllegalStateException) {
                fetchEmbeddedConfig(videoId, useLoginCookies = false)
            }.also { saveConfig(useLoginCookies, it) }
    }

    private val refreshing = AtomicBoolean(false)
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val configPrefs by lazy {
        OtoDirs.keyValue("oto_player_config")
    }

    @Volatile private var cachedLoginConfig: Pair<PlayerConfig, Long>? = null
    @Volatile private var cachedVisitorConfig: Pair<PlayerConfig, Long>? = null

    private fun savedConfig(login: Boolean): Pair<PlayerConfig, Long>? {
        (if (login) cachedLoginConfig else cachedVisitorConfig)?.let { return it }
        val parsed = runCatching {
            val o = JSONObject(configPrefs.getString(configKey(login), null) ?: return null)
            PlayerConfig(
                playerUrl = o.getString("playerUrl"),
                signatureTimestamp = if (o.has("sts")) o.getInt("sts") else null,
                visitorData = o.optString("visitorData").ifEmpty { null },
                clientVersion = o.optString("clientVersion").ifEmpty { null },
                encryptedHostFlags = o.optString("hostFlags").ifEmpty { null },
            ) to o.getLong("at")
        }.getOrNull()
        if (parsed != null) {
            if (login) cachedLoginConfig = parsed else cachedVisitorConfig = parsed
        }
        return parsed
    }

    private fun saveConfig(login: Boolean, c: PlayerConfig) {
        val now = System.currentTimeMillis()
        val entry = c to now
        if (login) cachedLoginConfig = entry else cachedVisitorConfig = entry
        val o = JSONObject().put("playerUrl", c.playerUrl).put("at", now)
            .put("visitorData", c.visitorData.orEmpty()).put("clientVersion", c.clientVersion.orEmpty()).put("hostFlags", c.encryptedHostFlags.orEmpty())
        c.signatureTimestamp?.let { o.put("sts", it) }
        configPrefs.putString(configKey(login), o.toString())
    }

    private fun configKey(login: Boolean) = if (login) "login" else "visitor"

    private class PrefsPlayerConfigRepository(private val prefs: KeyValueFile) : PlayerConfigRepository {
        override val enabled = true
        override val sourceUrl = URL
        override val defaultSourceUrl = URL
        override var cachedJson: String
            get() = prefs.getString("json", "").orEmpty()
            set(v) = prefs.putString("json", v)
        override var cachedAtMs: Long
            get() = prefs.getLong("cached_at_ms", 0L)
            set(v) = prefs.putLong("cached_at_ms", v)
        override var cachedSourceUrl: String
            get() = prefs.getString("source_url", "").orEmpty()
            set(v) = prefs.putString("source_url", v)
        override var cachedEtag: String
            get() = prefs.getString("etag", "").orEmpty()
            set(v) = prefs.putString("etag", v)

        private companion object {
            const val URL = "https://raw.githubusercontent.com/ZemerTeam/zemer-cipher/master/library/src/main/assets/player_configs.json"
        }
    }
}
