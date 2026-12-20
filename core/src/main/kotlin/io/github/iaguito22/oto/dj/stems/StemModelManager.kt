package io.github.iaguito22.oto.dj.stems

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Descarga bajo demanda y valida el modelo local `UVR-MDX-NET-Inst_HQ_3.onnx` (~64 MB) fuera del paquete de la app.
 */
class StemModelManager(
    val modelsDir: File,
    private val modelUrl: String = MODEL_URL,
    deferDiskProbe: Boolean = false,
    private val allowDownload: suspend () -> Boolean = { true },
) {
    val modelFile: File = File(modelsDir, MODEL_FILE_NAME)
    private val partFile: File = File(modelsDir, "$MODEL_FILE_NAME.part")

    @Volatile private var cachedBytes: Long = -1L
    @Volatile private var onDeleteListener: (() -> Unit)? = null

    private val _state = MutableStateFlow(if (deferDiskProbe) StemModelState.NotInstalled else probeDiskState())
    val state: StateFlow<StemModelState> = _state.asStateFlow()

    @Volatile private var downloadJob: Job? = null

    /** Lectura sin syscalls en rutas calientes: usa el estado cacheado tras el primer sondeo/descarga/borrado. */
    val isInstalled: Boolean
        get() {
            val cached = cachedBytes
            if (cached >= 0L) return cached >= MIN_VALID_BYTES
            return probeDiskBytes() >= MIN_VALID_BYTES
        }

    fun setOnDeleteListener(listener: (() -> Unit)?) {
        onDeleteListener = listener
    }

    fun modelPathIfReady(): File? = modelFile.takeIf { isInstalled }

    fun refreshState() {
        if (downloadJob?.isActive == true) return
        _state.value = probeDiskState()
    }

    /** Inicia la descarga en segundo plano si no está ya instalado ni descargándose. */
    fun startDownload(scope: CoroutineScope, onReady: () -> Unit = {}) {
        if (isInstalled) {
            _state.value = StemModelState.Ready(modelFile.length())
            onReady()
            return
        }
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch(Dispatchers.IO) {
            val ok = downloadBlocking()
            if (ok) onReady()
        }
    }

    suspend fun downloadBlocking(): Boolean = withContext(Dispatchers.IO) {
        if (isInstalled) {
            _state.value = StemModelState.Ready(modelFile.length())
            return@withContext true
        }
        modelsDir.mkdirs()
        if (partFile.exists()) runCatching { partFile.delete() }
        _state.value = StemModelState.Downloading(0f, 0L, 0L)
        var conn: HttpURLConnection? = null
        try {
            val blocked = "Ahorro de datos activo. Reintenta en una red sin límite de datos."
            check(allowDownload()) { blocked }
            conn = openWithRedirects(modelUrl)
            val total = conn.contentLengthLong.coerceAtLeast(0L)
            val buf = ByteArray(64 * 1024)
            var bytesRead = 0L
            var lastUiMs = 0L
            conn.inputStream.use { input ->
                partFile.outputStream().buffered(64 * 1024).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        output.write(buf, 0, n)
                        bytesRead += n
                        val now = System.currentTimeMillis()
                        if (now - lastUiMs >= 150L) {
                            // Si el móvil pierde el wifi, no continuar la descarga en una red de pago.
                            check(allowDownload()) { blocked }
                            lastUiMs = now
                            val prog = if (total > 0L) (bytesRead.toFloat() / total.toFloat()).coerceIn(0f, 0.99f) else 0f
                            _state.value = StemModelState.Downloading(prog, bytesRead, total)
                        }
                    }
                    output.flush()
                }
            }
            currentCoroutineContext().ensureActive()
            check(bytesRead >= MIN_VALID_BYTES) {
                "Descarga incompleta ($bytesRead bytes)"
            }
            check(total <= 0L || bytesRead == total) {
                "Tamaño inesperado del modelo ($bytesRead de $total bytes)"
            }
            Files.move(partFile.toPath(), modelFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            val finalSize = modelFile.length()
            check(finalSize >= MIN_VALID_BYTES && modelFile.isFile) { "El archivo descargado no es válido" }
            cachedBytes = finalSize
            _state.value = StemModelState.Ready(finalSize)
            true
        } catch (cancel: CancellationException) {
            runCatching { partFile.delete() }
            if (!isInstalled) _state.value = StemModelState.NotInstalled
            throw cancel
        } catch (err: Exception) {
            runCatching { partFile.delete() }
            _state.value = StemModelState.Error(err.message ?: "No se pudo descargar el modelo IA")
            false
        } finally {
            runCatching { conn?.disconnect() }
            if (!isInstalled && partFile.exists()) runCatching { partFile.delete() }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        runCatching { partFile.delete() }
        _state.value = probeDiskState()
    }

    fun deleteModel() {
        downloadJob?.cancel()
        downloadJob = null
        runCatching { onDeleteListener?.invoke() }
        runCatching { partFile.delete() }
        runCatching { modelFile.delete() }
        cachedBytes = 0L
        _state.value = StemModelState.NotInstalled
    }

    private fun probeDiskBytes(): Long {
        val len = if (modelFile.isFile) modelFile.length() else 0L
        val valid = if (len >= MIN_VALID_BYTES) len else 0L
        cachedBytes = valid
        return valid
    }

    private fun probeDiskState(): StemModelState {
        val bytes = probeDiskBytes()
        return if (bytes >= MIN_VALID_BYTES) StemModelState.Ready(bytes) else StemModelState.NotInstalled
    }

    private fun openWithRedirects(initialUrl: String): HttpURLConnection {
        var current = initialUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "Oto/3.0")
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                check(!loc.isNullOrBlank()) { "Redirección sin destino ($code)" }
                current = URL(URL(current), loc).toString()
            } else {
                check(code in 200..299) { "Error HTTP $code al descargar el modelo IA" }
                return conn
            }
        }
        error("Demasiadas redirecciones al descargar el modelo IA")
    }

    companion object {
        const val MODEL_FILE_NAME = "UVR-MDX-NET-Inst_HQ_3.onnx"
        const val MODEL_URL = "https://huggingface.co/seanghay/uvr_models/resolve/main/UVR-MDX-NET-Inst_HQ_3.onnx"
        const val MIN_VALID_BYTES = 50_000_000L
        const val APPROX_SIZE_MB = 64
        private const val MAX_REDIRECTS = 6
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
    }
}
