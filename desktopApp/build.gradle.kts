import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.io.File

val windowsHost = System.getProperty("os.name").startsWith("Windows", true)
val audioToolsDir = providers.environmentVariable("OTO_FFMPEG_DIR").orElse(providers.provider {
    System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)
        .firstOrNull { File(it.trim('"'), "ffplay.exe").isFile }.orEmpty()
})
val prepareWindowsAudio = tasks.register<Sync>("prepareWindowsAudio") {
    val enabledOnHost = windowsHost
    val toolsDirectory = audioToolsDir
    onlyIf { enabledOnHost }
    from(toolsDirectory) { include("ffmpeg.exe", "ffplay.exe", "ffprobe.exe"); into("windows/audio") }
    from(toolsDirectory.map { File(it).parentFile }) { include("LICENSE", "README.txt"); into("windows/audio") }
    into(layout.buildDirectory.dir("nativeResources"))
    doFirst {
        for (name in listOf("ffmpeg.exe", "ffplay.exe", "ffprobe.exe")) {
            require(File(toolsDirectory.get()).resolve(name).isFile) {
                "Para empaquetar Oto en Windows, configura OTO_FFMPEG_DIR con la carpeta bin de FFmpeg (falta $name)."
            }
        }
    }
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(prepareWindowsAudio) }

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.jetbrains.compose)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    sourceSets["main"].kotlin.srcDir(rootProject.file("core/composeUi"))
    sourceSets["test"].kotlin.srcDir(rootProject.file("core/src/testShared/kotlin"))
    jvmToolchain(21)
}

// La CI reparte estas pruebas en dos máquinas (-PotoGrupo) y las de interfaz, además, en varios procesos (-PotoForks).
// Las de `playback` van de una en una: miden tiempos reales y con la CPU llena fallan sin motivo. Sin opciones, todas.
tasks.withType<Test>().configureEach {
    maxParallelForks = providers.gradleProperty("otoForks").map(String::toInt).getOrElse(1)
    when (val grupo = providers.gradleProperty("otoGrupo").orNull) {
        null -> Unit
        "sonido" -> include("**/desktop/playback/**")
        "interfaz" -> exclude("**/desktop/playback/**")
        else -> error("otoGrupo desconocido: $grupo")
    }
}

dependencies {
    implementation(project(":core"))
    implementation("sh.calvin.reorderable:reorderable:3.1.0")
    implementation("com.google.zxing:core:3.5.3")
    // Ya llega con el escritorio: acceso explícito a RegisterHotKey en Windows.
    implementation("net.java.dev.jna:jna-platform:5.6.0")
    implementation(project(":innertube"))
    // MPRIS en Linux (LinuxMpris.kt). Va en todos los paquetes porque los de Linux se hacen con los mismos JAR,
    // pero en Windows nunca se carga. El transporte usa los sockets Unix del JDK, sin código nativo.
    implementation("com.github.hypfvieh:dbus-java-core:5.2.2")
    implementation("com.github.hypfvieh:dbus-java-transport-native-unixsocket:5.2.2")

    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)

    implementation(libs.coroutines.core)
    implementation(libs.coroutines.swing)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.serialization.json)
    implementation(libs.org.json)
    implementation("com.googlecode.soundlibs:mp3spi:1.9.5.4")
    implementation("com.googlecode.soundlibs:jorbis:0.0.17.4")
    implementation("com.googlecode.soundlibs:vorbisspi:1.0.3.3")
    implementation(libs.onnxruntime.jvm)

    testImplementation(libs.junit)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    // Bus D-Bus embebido por TCP: prueba MPRIS de verdad también en Windows (LinuxMprisBusTest).
    testImplementation("com.github.hypfvieh:dbus-java-transport-tcp:5.2.2")
}

compose.desktop {
    application {
        mainClass = "io.github.iaguito22.oto.desktop.MainKt"
        jvmArgs += providers.fileContents(layout.projectDirectory.file("packaging/java-options.txt")).asText.get()
            .lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        nativeDistributions {
            appResourcesRootDir.set(layout.buildDirectory.dir("nativeResources"))
            targetFormats(
                TargetFormat.Deb,
                TargetFormat.AppImage,
                TargetFormat.Msi,
                TargetFormat.Exe,
            )
            packageName = "Oto"
            packageVersion = "2.5.0"
            val installedVersion = checkNotNull(packageVersion)
            tasks.processResources {
                inputs.property("otoVersion", installedVersion)
                filesMatching("oto-version.properties") { expand("version" to installedVersion) }
            }
            description = "Oto — Tu música, a tu manera"
            vendor = "iaguito22"
            // jdk.security.auth (UID para la autenticación EXTERNAL) y jdk.net: los pide dbus-java (MPRIS en Linux).
            modules("java.instrument", "java.management", "jdk.management","java.naming", "java.prefs", "java.sql", "jdk.unsupported", "jdk.httpserver", "java.desktop", "java.net.http",
                "jdk.security.auth", "jdk.net")
            linux {
                packageName = "oto"
                debMaintainer = "hola@ejemplo.com"
                menuGroup = "AudioVideo;Audio;Player;"
                appCategory = "Audio"
            }
            windows {
                iconFile.set(project.file("src/main/resources/oto-icon.ico"))
                installationPath = "Oto Desktop"
                menuGroup = "Oto"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "8f45e92a-3c74-4b2e-9a81-56e8049a1201"
            }
        }
    }
}
