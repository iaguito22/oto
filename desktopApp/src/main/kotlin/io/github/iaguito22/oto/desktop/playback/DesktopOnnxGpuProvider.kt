package io.github.iaguito22.oto.desktop.playback

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtEpDevice
import io.github.iaguito22.oto.OtoDirs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

/**
 * Proveedor opcional de aceleración GPU para stems MDX-Net FP32 basado en el plugin oficial
 * `Microsoft.ML.OnnxRuntime.EP.WebGpu` (D3D12 en Windows, Vulkan en Linux, Metal en macOS).
 *
 * - **Cero impacto en el instalador ni en RAM de reposo:** se descarga bajo demanda solo cuando el usuario
 *   tiene instalado el modelo de stems y no tiene Ahorro de datos/RAM; si no está aún o falla, todo sigue en CPU.
 * - **Solo para MDX-Net FP32** (nunca para Beat This! int8, que corre en CPU paralelo).
 * - **Protección contra fallos de driver:** usa un centinela `probe.lock` / `verified.ok`; si un driver nativo
 *   cayese al inicializar GPU, en el siguiente arranque queda desactivado automáticamente en esa máquina.
 */
internal object DesktopOnnxGpuProvider {
    const val EP_VERSION = "0.6.0"
    const val EP_REG_NAME = "WebGpuExecutionProvider"
    private const val NUPKG_URL =
        "https://api.nuget.org/v3-flatcontainer/microsoft.ml.onnxruntime.ep.webgpu/$EP_VERSION/microsoft.ml.onnxruntime.ep.webgpu.$EP_VERSION.nupkg"
    private const val NUPKG_SHA256 = "ec1123d85edff3dd4aa6ed40adcf55df6d69c60319f4430732d930e3db5f83e7"
    const val ENV_DISABLE = "OTO_DISABLE_GPU_STEMS"
    const val ENV_LIB_OVERRIDE = "OTO_WEBGPU_EP_DLL"

    private const val PROBE_LOCK = "probe.lock"
    private const val VERIFIED_OK = "verified.ok"
    private const val DISABLED_FLAG = "disabled.flag"
    private const val READY_MARKER = "ready.ok"

    private val lock = Any()
    private val registered = AtomicBoolean(false)
    private val processDisabled = AtomicBoolean(false)
    @Volatile private var downloadJob: Job? = null

    internal data class PlatformSpec(
        val rid: String,
        val mainLibName: String,
        val requiredRelativePaths: List<String>,
    )

    internal fun detectPlatform(
        osName: String = System.getProperty("os.name").orEmpty(),
        osArch: String = System.getProperty("os.arch").orEmpty(),
    ): PlatformSpec? {
        val os = osName.lowercase()
        val arch = osArch.lowercase()
        val isArm64 = arch.contains("aarch64") || arch.contains("arm64")
        val isX64 = arch.contains("amd64") || arch.contains("x86_64") || arch == "x64"
        return when {
            os.contains("win") && isX64 -> PlatformSpec(
                rid = "win-x64",
                mainLibName = "onnxruntime_providers_webgpu.dll",
                requiredRelativePaths = listOf(
                    "onnxruntime_providers_webgpu.dll",
                    "dxcompiler.dll",
                    "D3D12/D3D12Core.dll",
                ),
            )
            os.contains("win") && isArm64 -> PlatformSpec(
                rid = "win-arm64",
                mainLibName = "onnxruntime_providers_webgpu.dll",
                requiredRelativePaths = listOf(
                    "onnxruntime_providers_webgpu.dll",
                    "dxcompiler.dll",
                    "D3D12/D3D12Core.dll",
                ),
            )
            os.contains("linux") && isX64 -> PlatformSpec(
                rid = "linux-x64",
                mainLibName = "libonnxruntime_providers_webgpu.so",
                requiredRelativePaths = listOf("libonnxruntime_providers_webgpu.so"),
            )
            os.contains("linux") && isArm64 -> PlatformSpec(
                rid = "linux-arm64",
                mainLibName = "libonnxruntime_providers_webgpu.so",
                requiredRelativePaths = listOf("libonnxruntime_providers_webgpu.so"),
            )
            (os.contains("mac") || os.contains("darwin")) && isArm64 -> PlatformSpec(
                rid = "osx-arm64",
                mainLibName = "libonnxruntime_providers_webgpu.dylib",
                requiredRelativePaths = listOf("libonnxruntime_providers_webgpu.dylib"),
            )
            else -> null
        }
    }

    internal fun shouldExtractEntry(rid: String, zipEntryName: String): String? {
        val prefix = "runtimes/$rid/native/"
        if (!zipEntryName.startsWith(prefix)) return null
        val rel = zipEntryName.substring(prefix.length)
        if (rel.isEmpty() || rel.endsWith("/") || rel.contains("..")) return null
        // Omitir capa de depuración D3D12 (solo desarrollo, ~5,7 MB extra innecesarios).
        if (rel.endsWith("d3d12SDKLayers.dll", ignoreCase = true)) return null
        return rel
    }

    fun isDisabledByEnv(): Boolean =
        System.getenv(ENV_DISABLE)?.trim()?.lowercase() in setOf("1", "true", "yes", "si")

    fun epBaseDir(cacheDir: File = OtoDirs.cacheDir): File? {
        val spec = detectPlatform() ?: return null
        return File(cacheDir, "onnx-ep/webgpu-$EP_VERSION/${spec.rid}")
    }

    /** Devuelve la librería WebGPU lista en disco (o la indicada por [ENV_LIB_OVERRIDE]), o `null` si aún no está. */
    fun installedLibrary(cacheDir: File = OtoDirs.cacheDir): File? {
        if (processDisabled.get() || isDisabledByEnv()) return null
        System.getenv(ENV_LIB_OVERRIDE)?.takeIf { it.isNotBlank() }?.let { path ->
            val f = File(path)
            if (f.isFile) return f
        }
        val spec = detectPlatform() ?: return null
        val dir = File(cacheDir, "onnx-ep/webgpu-$EP_VERSION/${spec.rid}")
        if (!File(dir, READY_MARKER).isFile) return null
        val mainLib = File(dir, spec.mainLibName)
        if (!mainLib.isFile) return null
        for (rel in spec.requiredRelativePaths) {
            if (!File(dir, rel).isFile) return null
        }
        return mainLib
    }

    /**
     * Lo que probablemente usará la primera separación antes de probar la GPU: WebGPU instalado y sin `disabled.flag`
     * de un cierre anterior del driver. [installedLibrary] no mira esa marca (la comprueba la sonda al abrir sesión).
     */
    fun likelyUsable(cacheDir: File = OtoDirs.cacheDir): Boolean {
        val lib = installedLibrary(cacheDir) ?: return false
        if (!System.getenv(ENV_LIB_OVERRIDE).isNullOrBlank()) return true
        return !File(lib.parentFile, DISABLED_FLAG).isFile
    }

    /** Marca fallo de GPU en este proceso para caer limpiamente a CPU sin reintentos costosos. */
    fun disableForProcess(reason: String, cacheDir: File = OtoDirs.cacheDir) {
        if (processDisabled.compareAndSet(false, true)) {
            Timber.tag("oto.mix").i("Stems WebGPU desactivado en esta sesión (%s); usando CPU", reason)
        }
        epBaseDir(cacheDir)?.let { dir ->
            runCatching { File(dir, PROBE_LOCK).delete() }
        }
    }

    /** Confirma que la primera inferencia WebGPU completó sin fallos de driver. */
    fun markProbeSucceeded(cacheDir: File = OtoDirs.cacheDir) {
        val dir = epBaseDir(cacheDir) ?: return
        runCatching {
            File(dir, VERIFIED_OK).writeText(EP_VERSION)
            File(dir, PROBE_LOCK).delete()
        }
    }

    internal enum class ProbeDecision {
        /** Se puede inicializar WebGPU (ya verificado o lock adquirido por este proceso). */
        Proceed,
        /** Otro proceso vivo (p. ej. `LongBridgeWorker` o Oto) está probando ahora: usar CPU solo en esta llamada. */
        BusyUseCpuForNow,
        /** Un proceso previo murió con `probe.lock` puesto o ya existe `disabled.flag`: desactivar WebGPU. */
        Disabled,
    }

    internal fun evaluateAndAcquireProbe(
        dir: File,
        currentPid: Long = ProcessHandle.current().pid(),
        isPidAlive: (Long) -> Boolean = { pid -> ProcessHandle.of(pid).map { it.isAlive }.orElse(false) },
    ): ProbeDecision {
        if (File(dir, VERIFIED_OK).isFile) return ProbeDecision.Proceed
        if (File(dir, DISABLED_FLAG).isFile) return ProbeDecision.Disabled
        val probe = File(dir, PROBE_LOCK)
        if (probe.isFile) {
            val holderPid = runCatching { probe.readText().trim().substringBefore('|').toLongOrNull() }.getOrNull()
            if (holderPid != null && holderPid != currentPid && isPidAlive(holderPid)) {
                return ProbeDecision.BusyUseCpuForNow
            }
            // El PID que creó el lock ya no existe (caída nativa previa): desactivar WebGPU para esta máquina.
            runCatching {
                File(dir, DISABLED_FLAG).writeText("previous_probe_crash_pid_${holderPid ?: "unknown"}")
                probe.delete()
            }
            return ProbeDecision.Disabled
        }
        runCatching { probe.writeText("$currentPid|${System.currentTimeMillis()}") }
        return ProbeDecision.Proceed
    }

    /**
     * Registra (una vez por proceso) el plugin WebGPU si está disponible y sano, y devuelve el mejor dispositivo GPU
     * (evitando renderizadores por software). `null` si no hay GPU WebGPU utilizable.
     */
    fun selectWebGpuDevice(env: OrtEnvironment, cacheDir: File = OtoDirs.cacheDir): OrtEpDevice? {
        if (processDisabled.get() || isDisabledByEnv()) return null
        val lib = installedLibrary(cacheDir) ?: return null
        val dir = lib.parentFile
        if (System.getenv(ENV_LIB_OVERRIDE).isNullOrBlank()) {
            when (evaluateAndAcquireProbe(dir)) {
                ProbeDecision.Proceed -> Unit
                ProbeDecision.BusyUseCpuForNow -> return null
                ProbeDecision.Disabled -> {
                    disableForProcess("fallo previo de driver GPU", cacheDir)
                    return null
                }
            }
        }
        return synchronized(lock) {
            if (processDisabled.get()) return@synchronized null
            try {
                if (registered.compareAndSet(false, true)) {
                    runCatching { env.registerExecutionProviderLibrary(EP_REG_NAME, lib.absolutePath) }
                        .onFailure { err ->
                            // Si ya estaba registrado en la JVM, continuar y consultar dispositivos.
                            if (err.message?.contains("already registered", ignoreCase = true) != true) {
                                registered.set(false)
                                disableForProcess("registro EP: ${err.message}", cacheDir)
                                return@synchronized null
                            }
                        }
                }
                val devices = env.epDevices.filter { it.epName.contains("webgpu", ignoreCase = true) }
                pickBestDevice(devices)
            } catch (t: Throwable) {
                disableForProcess("init EP: ${t.message}", cacheDir)
                null
            }
        }
    }

    private fun pickBestDevice(devices: List<OrtEpDevice>): OrtEpDevice? {
        if (devices.isEmpty()) return null
        fun vendorOf(d: OrtEpDevice): String = runCatching { d.device.vendor.orEmpty() }.getOrDefault("")
        fun isSoftware(d: OrtEpDevice): Boolean {
            val v = vendorOf(d).lowercase()
            return v.contains("microsoft") || v.contains("llvmpipe") || v.contains("swiftshader") || v.contains("lavapipe")
        }
        val hw = devices.filterNot(::isSoftware)
        val candidates = if (hw.isNotEmpty()) hw else return null
        return candidates.firstOrNull { vendorOf(it).contains("nvidia", ignoreCase = true) }
            ?: candidates.firstOrNull { vendorOf(it).contains("amd", ignoreCase = true) || vendorOf(it).contains("advanced micro", ignoreCase = true) }
            ?: candidates.first()
    }

    /**
     * Descarga en segundo plano el plugin oficial de Microsoft si aún no está en caché, verificando SHA-256 y
     * extrayendo solo los binarios de esta plataforma. Nunca bloquea el arranque ni la reproducción.
     */
    fun ensureReadyAsync(
        scope: CoroutineScope,
        cacheDir: File = OtoDirs.cacheDir,
        allowDownload: () -> Boolean = { true },
    ) {
        if (processDisabled.get() || isDisabledByEnv()) return
        if (installedLibrary(cacheDir) != null) return
        val spec = detectPlatform() ?: return
        val dir = File(cacheDir, "onnx-ep/webgpu-$EP_VERSION/${spec.rid}")
        if (File(dir, DISABLED_FLAG).isFile) return
        if (!allowDownload()) return
        synchronized(lock) {
            if (downloadJob?.isActive == true) return
            downloadJob = scope.launch(Dispatchers.IO) {
                downloadAndExtract(spec, dir, allowDownload)
            }
        }
    }

    private suspend fun downloadAndExtract(
        spec: PlatformSpec,
        targetDir: File,
        allowDownload: () -> Boolean,
    ) {
        if (File(targetDir, READY_MARKER).isFile) return
        val tmpZip = File(targetDir.parentFile ?: targetDir, "webgpu-$EP_VERSION-${System.nanoTime()}.nupkg.part")
        val staging = File(targetDir.parentFile ?: targetDir, "${spec.rid}.staging.${System.nanoTime()}")
        var conn: HttpURLConnection? = null
        try {
            if (!allowDownload()) return
            targetDir.parentFile?.mkdirs()
            conn = openWithRedirects(NUPKG_URL)
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            conn.inputStream.use { input ->
                tmpZip.outputStream().buffered(64 * 1024).use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (!allowDownload()) return
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualHash.equals(NUPKG_SHA256, ignoreCase = true)) {
                Timber.tag("oto.mix").w("Plugin WebGPU descartado por SHA-256 inesperado (%s)", actualHash)
                return
            }
            staging.mkdirs()
            ZipFile(tmpZip).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    currentCoroutineContext().ensureActive()
                    val entry = entries.nextElement()
                    val rel = shouldExtractEntry(spec.rid, entry.name) ?: continue
                    val dst = File(staging, rel)
                    dst.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { zin ->
                        dst.outputStream().buffered(64 * 1024).use { fout -> zin.copyTo(fout) }
                    }
                }
            }
            for (rel in spec.requiredRelativePaths) {
                if (!File(staging, rel).isFile) return
            }
            File(staging, READY_MARKER).writeText(EP_VERSION)
            if (targetDir.exists()) targetDir.deleteRecursively()
            if (!staging.renameTo(targetDir)) {
                staging.copyRecursively(targetDir, overwrite = true)
            }
            Timber.tag("oto.mix").i("Plugin GPU WebGPU %s (%s) listo para acelerar stems IA", EP_VERSION, spec.rid)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Timber.tag("oto.mix").i("No se descargó acelerador WebGPU (%s); stems seguirán en CPU", t.message)
        } finally {
            runCatching { conn?.disconnect() }
            runCatching { tmpZip.delete() }
            runCatching { if (staging.exists()) staging.deleteRecursively() }
        }
    }

    private fun openWithRedirects(initialUrl: String): HttpURLConnection {
        var current = initialUrl
        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Oto/3.0")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                check(!loc.isNullOrBlank()) { "Redirección sin destino ($code)" }
                current = URL(URL(current), loc).toString()
            } else {
                check(code in 200..299) { "HTTP $code" }
                return conn
            }
        }
        error("Demasiadas redirecciones")
    }
}
