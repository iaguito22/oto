package io.github.iaguito22.oto

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import okio.Path.Companion.toOkioPath
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.YouTubeLocale
import io.github.iaguito22.oto.account.Account
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.YouTubeCatalog
import io.github.iaguito22.oto.dj.stems.StemModelManager
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.playback.Downloads
import io.github.iaguito22.oto.playback.InnerTubeXPlayer
import io.github.iaguito22.oto.playback.PlayerConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.Locale

class OtoApp : Application(), SingletonImageLoader.Factory {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    internal val idleWork = IdleWork(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
    val devices by lazy { io.github.iaguito22.oto.remote.MobileConnection(this) }
    val player by lazy { PlayerConnection(this, prefs, plays, scope) }
    /** Dentro de la app y no del servicio: sigue contando aunque suene el ordenador. */
    val sleepTimer by lazy { io.github.iaguito22.oto.playback.SleepTimer(scope) { android.os.SystemClock.elapsedRealtime() } }
    internal val widgets by lazy { io.github.iaguito22.oto.widget.PlayerWidgets(this) }
    val prefs by lazy { OtoDirs.init(filesDir, cacheDir); Prefs(vault = LibraryVault.default) }
    val importer by lazy { Importer(prefs, scope) }
    val account by lazy {
        OtoDirs.init(filesDir, cacheDir)
        Account(prefs, scope, onClearWebCookies = {
            withContext(Dispatchers.Main) {
                android.webkit.CookieManager.getInstance().removeAllCookies(null)
                android.webkit.CookieManager.getInstance().flush()
            }
        })
    }
    val cloud by lazy { Cloud(prefs, account, scope) }
    /** Lo que vas escuchando, para el DJ (lo escribe el servicio). */
    val plays by lazy { Plays(File(filesDir, "plays.jsonl")) }
    val djCatalog by lazy { YouTubeCatalog(File(cacheDir, "dj")) }
    /** El género de tus canciones (de iTunes, guardado): los géneros del DJ. Lo comparten el servicio y la interfaz. */
    val genres by lazy { io.github.iaguito22.oto.dj.GenreStore(File(filesDir, "dj-genres.json")) }
    val lyrics by lazy {
        val dir = File(cacheDir, "lyrics")
        LyricsStore(dir, io.github.iaguito22.oto.lyrics.LyricsChoices(File(filesDir, "letras.json"), legacy = File(dir, "desfases.json")))
    }
    suspend fun allowStemDownload(): Boolean =
        !prefs.dataSaver.first() || getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered == false

    val stemModelManager by lazy {
        StemModelManager(File(filesDir, "stems"), deferDiskProbe = true, allowDownload = ::allowStemDownload).also { mgr ->
            scope.launch(Dispatchers.IO) { mgr.refreshState() }
        }
    }
    @Volatile private var poTokenGen: io.github.iaguito22.oto.playback.potoken.PoTokenGenerator? = null
    @Volatile var onTrimMemoryNative: (() -> Unit)? = null

    private val poToken by lazy {
        val gen = io.github.iaguito22.oto.playback.potoken.PoTokenGenerator(this).also { poTokenGen = it }
        InnerTubeXPlayer.PoTokenCallback { videoId, sessionId ->
            gen.getWebClientPoToken(videoId, sessionId)?.let { it.streamingDataPoToken to it.playerRequestPoToken }
        }
    }

    fun initInnerTube() {
        OtoDirs.init(filesDir, cacheDir)
        InnerTubeXPlayer.initialize(poToken)
    }

    // Una SimpleCache por carpeta y proceso: vive aquí y no en el servicio, que puede recrearse.
    @get:OptIn(UnstableApi::class)
    val audioCache by lazy {
        SimpleCache(File(cacheDir, "audio"), LeastRecentlyUsedCacheEvictor(Storage.AUDIO_BYTES), database)
    }
    // El índice de las cachés y de las descargas: una base de datos para todas.
    @get:OptIn(UnstableApi::class)
    val database by lazy { StandaloneDatabaseProvider(this) }
    val downloads by lazy { Downloads(this) }

    override fun onCreate() {
        super.onCreate()
        val power = getSystemService(PowerManager::class.java)
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                idleWork.interactive(power?.isInteractive != false)
            }
        }, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }, RECEIVER_NOT_EXPORTED)
        idleWork.interactive(power?.isInteractive != false)
        OtoDirs.init(filesDir, cacheDir)
        scope.launch(Dispatchers.IO) { LibraryVault.default.keepDaily(prefs) }
        TraceHooks.begin = { android.os.Trace.beginSection(it) }
        TraceHooks.end = { android.os.Trace.endSection() }
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        // Lo último que pasó, para «Reportar un error» (solo en memoria; el último cierre, en un archivo).
        io.github.iaguito22.oto.report.ReportLog.install(this)
        // Rejilla de pulsos de la IA para el análisis del DJ (modelo extraído a disco; se carga al analizar).
        io.github.iaguito22.oto.playback.AndroidOnnxBeatModel.install(cacheDir)
        // Red nueva: las carátulas que no llegaron se vuelven a pedir ya (ver [ArtworkRetry]).
        runCatching {
            getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) = io.github.iaguito22.oto.playback.ArtworkRetry.networkBack()
            })
        }
        initInnerTube()

        val system = Locale.getDefault()
        YouTube.locale = YouTubeLocale(gl = system.country.ifBlank { "ES" }, hl = system.language.ifBlank { "es" })

        // Con cuenta, su sesión. Sin visitorData, YouTube responde como a un visitante nuevo en cada petición y las
        // recomendaciones salen peores; y sin él no hay cliente que dé el audio. Se guarda: pedirlo cada vez al abrir
        // fallaba con poca cobertura (InnerTubeX le da 15 s) y entonces no sonaba nada.
        if (account.restore() == null) {
            val visitor = getSharedPreferences("oto_visitor", MODE_PRIVATE)
            val saved = visitor.getString("visitorData", null)
            if (saved != null) YouTube.visitorData = saved
            else scope.launch(Dispatchers.IO) {
                YouTube.visitorData()
                    .onSuccess { YouTube.visitorData = it; visitor.edit().putString("visitorData", it).apply() }
                    .onFailure { Timber.w(it, "No se pudo pedir visitorData") }
            }
        }
        widgets.start()
        // El servicio pausa lo de aquí; si lo que suena es el ordenador, se le pide a él.
        scope.launch(Dispatchers.Main) { sleepTimer.expired.collect { player.pauseRemote() } }
        // Con el móvil sin sonar nadie más mantiene la CPU despierta para contar hasta el final.
        val awake = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "oto:sleepTimer")?.apply { setReferenceCounted(false) }
        scope.launch(Dispatchers.Main) {
            sleepTimer.mode.collect { mode ->
                if (mode is io.github.iaguito22.oto.playback.SleepTimer.Mode.Minutes && player.mirrored) awake?.acquire(mode.minutes * 60_000L + 5_000L)
                else if (awake?.isHeld == true) awake.release()
            }
        }
        cloud.start()
        downloads.start(scope)
        scope.launch(Dispatchers.IO) { Storage.trimDj(File(cacheDir, "dj")) }
    }

    // Las carátulas, con tope de RAM (7 % del largeHeap ≈ 28-36 MB) y disco (ver [Storage]).
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.07).build() }
        .diskCache { DiskCache.Builder().directory(File(cacheDir, "coil3_disk_cache").toOkioPath()).maxSizeBytes(Storage.IMAGES_BYTES).build() }
        .build()

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            runCatching { SingletonImageLoader.get(this).memoryCache?.clear() }
            runCatching { io.github.iaguito22.oto.ui.isla.clearBlurredArtworkCache() }
            // El bloqueo de Beat This! puede durar todo un análisis. No esperar en el hilo de la interfaz.
            scope.launch(Dispatchers.IO) {
                runCatching { io.github.iaguito22.oto.dj.beat.NeuralBeats.unloadNow() }
            }
            runCatching { poTokenGen?.closeIdleNow() }
            runCatching { onTrimMemoryNative?.invoke() }
        }
    }
}
