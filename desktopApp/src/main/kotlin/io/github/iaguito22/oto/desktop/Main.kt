package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.desktop.ui.ArtworkLoader
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.application
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.YouTubeLocale
import io.github.iaguito22.oto.LibraryVault
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.account.Account
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.desktop.playback.DesktopDownloads
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.desktop.playback.LongBridgeWorker
import io.github.iaguito22.oto.dj.Plays
import io.github.iaguito22.oto.dj.YouTubeCatalog
import io.github.iaguito22.oto.importer.Importer
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.playback.InnerTubeXPlayer
import io.github.iaguito22.oto.playback.VisitorIdentity
import io.github.iaguito22.oto.ui.menu.MenuController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import timber.log.Timber
import java.io.File
import java.util.Locale

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    // Skiko usa su propia GPU (Direct3D12/OpenGL); Java2D D3D9 cargaba un segundo driver AMD (~28 MB + hilo D3D Screen Updater 10 Hz) sin uso.
    if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
        if (System.getProperty("sun.java2d.d3d") == null) System.setProperty("sun.java2d.d3d", "false")
        if (System.getProperty("sun.java2d.noddraw") == null) System.setProperty("sun.java2d.noddraw", "true")
        // Todo lo dibuja Compose: sin esto AWT recorta el lienzo a la ventana con una región nueva en cada tamaño (ver WindowSurface).
        if (System.getProperty("sun.awt.disableMixing") == null) System.setProperty("sun.awt.disableMixing", "true")
    }
    // DJ Club largo: si este proceso es el renderizador aparte, hace el puente y sale sin abrir Oto.
    LongBridgeWorker.runIfAsked()
    DesktopGraphics.apply()
    if (System.getenv("OTO_WELCOME_PREVIEW") == "1") {
        Timber.plant(Timber.DebugTree())
        application { WelcomeWindow(::exitApplication) }
        return
    }
    if (System.getenv("OTO_DOCK_HARNESS") == "1") {
        prepareDesktopWindows()
        application { DockHarness() }
        return
    }
    val instance = JavaMode.start(RamSaverState.active.value, args, acquire = DesktopInstance::acquire) ?: return
    Runtime.getRuntime().addShutdownHook(Thread { instance.close() })
    ErrorLog.install()
    // Consola y, además, las mezclas y el DJ en `mix.log` (carpeta de datos; el instalado no tiene consola).
    Timber.plant(MixLogTree({ File(OtoDirs.filesDir, "mix.log") }))
    // Rejilla de pulsos de la IA para el análisis del DJ (modelo empaquetado; se carga al analizar).
    io.github.iaguito22.oto.desktop.playback.DesktopOnnxBeatModel.install { Timber.tag("oto.mix").i(it) }
    InnerTubeXPlayer.initialize(null)

    val systemLocale = Locale.getDefault()
    YouTube.locale = YouTubeLocale(
        gl = systemLocale.country.ifBlank { "ES" },
        hl = systemLocale.language.ifBlank { "es" },
    )

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    appScope.launch { io.github.iaguito22.oto.desktop.ui.MobileIcons.warm() }
    val existingProfile = File(OtoDirs.filesDir, "datastore/oto.preferences_pb").isFile
    val prefs = Prefs(vault = LibraryVault.default)
    appScope.launch(Dispatchers.IO) { LibraryVault.default.keepDaily(prefs) }
    val account = Account(prefs, appScope, secrets = desktopSecrets())
    val cloud = Cloud(prefs, account, appScope)
    val importer = Importer(prefs, appScope)
    val login = BrowserLogin(account, appScope)
    val plays = Plays(File(OtoDirs.filesDir, "plays.jsonl"))
    val djCatalog = YouTubeCatalog(File(OtoDirs.cacheDir, "dj"))
    val lyricsDir = File(OtoDirs.cacheDir, "lyrics")
    val lyricsStore = LyricsStore(lyricsDir, io.github.iaguito22.oto.lyrics.LyricsChoices(File(OtoDirs.filesDir, "letras.json"), legacy = File(lyricsDir, "desfases.json")))
    val downloads = DesktopDownloads(prefs, appScope, fetchCover = { ArtworkLoader.download(it) })
    ArtworkLoader.saved = downloads.covers::file
    downloads.start()
    val player = DesktopPlayerConnection(prefs, plays, djCatalog, lyricsStore, downloads, appScope)
    val resume = io.github.iaguito22.oto.desktop.playback.DesktopResume(player, OtoDirs.filesDir, appScope).also { it.start() }
    val shutdown = Thread { resume.save(); appScope.cancel(); player.closeStemSeparator() }
    Runtime.getRuntime().addShutdownHook(shutdown)
    io.github.iaguito22.oto.desktop.playback.VisualsBridge.attach(player)
    val menu = MenuController(appScope)

    val visitorFile = OtoDirs.keyValue("oto_visitor")
    val visitor = VisitorIdentity(load = { visitorFile.getString("visitorData", null) }, save = { visitorFile.putString("visitorData", it) })
    InnerTubeXPlayer.visitor = visitor
    if (account.restore() == null) visitor.start(appScope)
    cloud.start()
    appScope.launch(Dispatchers.IO) { DesktopCache.cleanStartupCache(OtoDirs.cacheDir) }

    // Solo para pruebas (medir RAM con audio sin clics, como OTO_FONDO_DEMO): OTO_PRUEBA_AHORRO=1|0 fija el ahorro de RAM y
    // OTO_PRUEBA_SONAR=<id> pone esa canción al arrancar. Solo con `prueba.marker` en el perfil (aislado, nunca el de Iago).
    TestHooks.ramSaver(System::getenv, OtoDirs.filesDir)?.let { on -> appScope.launch { prefs.setRamSaver(on) } }
    TestHooks.songToPlay(System::getenv, OtoDirs.filesDir)?.let { id ->
        appScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(4_000)
            val song = YouTube.queue(listOf(id)).getOrNull()?.firstOrNull() ?: return@launch Timber.w("OTO_PRUEBA_SONAR: no se encontró %s", id)
            kotlinx.coroutines.withContext(Dispatchers.Main) { player.play(song) }
        }
    }

    prepareDesktopWindows()
    application(exitProcessOnExit = false) {
        val updates = rememberDesktopUpdates(prefs, ::exitApplication)
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides ErrorLog.windows, LocalDesktopUpdate provides updates) {
            if (ShellMode.startedSingle) SingleDesktop(player, prefs, menu, importer, account, cloud, login, downloads, lyricsStore, ::exitApplication, existingProfile)
            else ModularDesktop(player, prefs, menu, importer, account, cloud, login, downloads, lyricsStore, ::exitApplication, existingProfile)
        }
    }
    // El proveedor WebGPU aún puede estar en OrtSession.run. Drenarlo antes de que la JVM descargue las DLL.
    if (Runtime.getRuntime().removeShutdownHook(shutdown)) shutdown.run()
    kotlin.system.exitProcess(0)
}

private fun prepareDesktopWindows() {
    SmoothWheel.install()
    HoverGuard.install()
    if (System.getenv("HYPRLAND_INSTANCE_SIGNATURE") != null) {
        runCatching { ProcessBuilder("hyprctl", "eval", "hl.window_rule({ name = \"oto-modular\", match = { class = \"io-github-iaguito22-oto-desktop-MainKt\" }, float = true })").start().waitFor() }
    }
}
