package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.playback.Tier
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Gestión y poda de la caché de disco en escritorio (`OtoDirs.cacheDir`).
 *
 * - La caché de audio (`audio/`) tiene tope LRU automático de [AUDIO_MAX_BYTES] (1 GiB, ~200–250 canciones).
 * - Los dos decks comparten `audio/` (sin duplicar canciones en `audio-crossfade/`).
 * - Los temporales huérfanos (`dj-scout`, `club-largo`, `mix-studio`, `.part` viejos) se limpian al arrancar.
 * - «Vaciar» borra audio cacheado y temporales pero protege lo costoso de regenerar:
 *   análisis del DJ (`dj/audio-analysis/`, `dj/tempo-index.json`), letras (`lyrics/`) y modelo IA (`models/`).
 */
internal object DesktopCache {
    const val AUDIO_MAX_BYTES: Long = 1L shl 30 // 1 GiB
    private const val STALE_PART_MS: Long = 30L * 60_000L
    private const val TRIM_COOLDOWN_MS: Long = 60_000L

    private val lastTrimMs = AtomicLong(0L)
    private val trimLock = Any()

    /** Carpetas efímeras que se vacían al arrancar (nunca contienen datos de usuario ni análisis). */
    private val EPHEMERAL_DIRS = listOf("audio-crossfade", "dj-scout", "club-largo", "mix-studio")
    private val PROTECTED_ROOT_DIRS = setOf("onnx-ep", "lyrics", "models")
    private val PROTECTED_DJ_FILES = setOf("audio-analysis.json", "tempo-index.json")

    /**
     * Limpieza segura al arrancar Oto: elimina la antigua carpeta duplicada `audio-crossfade/`,
     * limpia temporales huérfanos de mezclas/scouts y aplica los topes LRU de audio y catálogo DJ.
     */
    fun cleanStartupCache(cacheDir: File = OtoDirs.cacheDir, nowMs: Long = System.currentTimeMillis()) {
        for (name in EPHEMERAL_DIRS) {
            val dir = File(cacheDir, name)
            if (dir.exists()) runCatching { dir.deleteRecursively() }
        }
        trimAudioCache(File(cacheDir, "audio"), maxBytes = AUDIO_MAX_BYTES, nowMs = nowMs)
        OtoDirs.trimDj(File(cacheDir, "dj"))
    }

    /** Poda LRU con enfriamiento de 60 s para llamar tras terminar una descarga de audio. */
    fun trimAudioCacheThrottled(audioDir: File, keepFileName: String? = null) {
        val now = System.currentTimeMillis()
        val prev = lastTrimMs.get()
        if (now - prev < TRIM_COOLDOWN_MS) return
        if (!lastTrimMs.compareAndSet(prev, now)) return
        trimAudioCache(
            audioDir = audioDir,
            maxBytes = AUDIO_MAX_BYTES,
            keepFileNames = keepFileName?.let(::setOf).orEmpty(),
            nowMs = now,
        )
    }

    /**
     * Mantiene [audioDir] por debajo de [maxBytes] borrando primero los archivos menos recientes (`lastModified`).
     * También limpia `.part` huérfanos con más de 30 minutos de antigüedad y nunca borra [keepFileNames].
     */
    fun trimAudioCache(
        audioDir: File,
        maxBytes: Long = AUDIO_MAX_BYTES,
        keepFileNames: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
    ) = synchronized(trimLock) {
        val raw = audioDir.listFiles() ?: return@synchronized
        val files = ArrayList<Triple<File, Long, Long>>(raw.size)
        var total = 0L
        for (f in raw) {
            if (!f.isFile) continue
            val mtime = f.lastModified()
            if (f.name.endsWith(".part")) {
                if (nowMs - mtime >= STALE_PART_MS && !io.github.iaguito22.oto.desktop.playback.StreamedAudio.isPart(f)) runCatching { f.delete() }
                continue
            }
            val len = f.length()
            total += len
            files += Triple(f, mtime, len)
        }
        if (total <= maxBytes) return@synchronized
        files.sortBy { it.second }
        for ((f, _, len) in files) {
            if (total <= maxBytes) break
            if (f.name in keepFileNames) continue
            if (runCatching { f.delete() }.getOrDefault(false)) {
                total -= len
            }
        }
    }

    /** Devuelve si [file] pertenece a datos protegidos (análisis DJ, índice de tempo, letras o modelo IA). */
    fun isProtected(cacheDir: File, file: File): Boolean {
        val rel = runCatching { file.toRelativeString(cacheDir).replace('\\', '/') }.getOrElse { return false }
        // Incluye el bloqueo persistente tras un fallo nativo y el proveedor instalado.
        return rel.startsWith("onnx-ep/") ||
            rel.startsWith("lyrics/") ||
            rel.startsWith("models/") ||
            rel.startsWith("dj/audio-analysis/") ||
            rel == "dj/audio-analysis.json" ||
            rel == "dj/tempo-index.json"
    }

    /** Recorre los archivos borrables de [cacheDir] sin entrar en carpetas protegidas ni llamar a `toRelativeString`. */
    private inline fun forEachClearableFile(cacheDir: File, action: (File) -> Unit) {
        if (!cacheDir.exists()) return
        val rootDir = cacheDir.toPath().toAbsolutePath().normalize().toFile()
        if (!rootDir.isDirectory) {
            if (rootDir.isFile) action(rootDir)
            return
        }
        var djDir: File? = null
        val stack = ArrayDeque<File>()
        stack.add(rootDir)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val isRoot = dir === rootDir
            val isDj = dir === djDir
            val children = dir.listFiles() ?: continue
            for (f in children) {
                if (f.isDirectory) {
                    if (isRoot && f.name in PROTECTED_ROOT_DIRS) continue
                    if (isDj && f.name == "audio-analysis") continue
                    if (isRoot && f.name == "dj") djDir = f
                    stack.add(f)
                } else if (f.isFile) {
                    if (isDj && f.name in PROTECTED_DJ_FILES) continue
                    action(f)
                }
            }
        }
    }

    /** Tamaño en bytes de la caché vaciable (audio temporal y restos; sin descargas, letras ni análisis DJ). */
    fun clearableBytes(cacheDir: File = OtoDirs.cacheDir): Long {
        var total = 0L
        forEachClearableFile(cacheDir) { total += it.length() }
        return total
    }

    /**
     * Vacía el audio cacheado y los temporales salvo la canción que está sonando ([playingId]) y descargas `.part`
     * en curso. Conserva intactos los análisis del DJ, el índice de tempo, las letras y el modelo IA.
     */
    fun clearUserCache(cacheDir: File = OtoDirs.cacheDir, playingId: String? = null) {
        val keepPrefixes = playingId?.let { id -> Tier.entries.map { "${it.key(id)}." } }.orEmpty()
        forEachClearableFile(cacheDir) { f ->
            if (f.name.endsWith(".part")) return@forEachClearableFile
            if (keepPrefixes.any { f.name.startsWith(it) }) return@forEachClearableFile
            runCatching { f.delete() }
        }
    }
}
