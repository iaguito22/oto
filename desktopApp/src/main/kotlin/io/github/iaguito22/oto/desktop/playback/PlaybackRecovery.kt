package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.playback.Quality
import io.github.iaguito22.oto.playback.Tier
import io.github.iaguito22.oto.playback.UnplayableTracks
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.NetworkInterface

/** YouTube respondió, pero no con el audio. */
internal class StreamRejected(val code: Int, message: String) : IllegalStateException(message)

/** Qué falló y cuánto esperar antes de volver a probar. Mismos tiempos que en el móvil (`PlaybackService.recover`). */
internal object PlaybackRecovery {
    enum class Failure { Network, Rejected, Song, Other }

    const val MAX_RETRIES = 3

    fun classify(error: Throwable): Failure {
        val chain = generateSequence(error) { it.cause }.take(6).toList()
        chain.firstNotNullOfOrNull { it as? StreamRejected }?.let { return if (it.code == 429 || it.code >= 500) Failure.Network else Failure.Rejected }
        // Disco lleno o archivo bloqueado: también son IOException, pero esperar a la red no los arregla.
        if (chain.any { it is java.nio.file.FileSystemException || it is java.io.FileNotFoundException }) return Failure.Other
        if (UnplayableTracks.isUnplayable(error)) return Failure.Song
        return if (chain.any { it is IOException }) Failure.Network else Failure.Other
    }

    /** Null: no se insiste más. Sin red no hay tope: sigue sola en cuanto vuelva. */
    fun waitMs(failure: Failure, attempt: Int): Long? = when (failure) {
        Failure.Network -> minOf(30_000L, 2_000L shl (attempt - 1).coerceIn(0, 4))
        Failure.Rejected, Failure.Other -> if (attempt <= MAX_RETRIES) 500L else null
        Failure.Song -> null
    }

    /** Espera [ms], o menos si no había red y vuelve (el portátil despierta, el wifi reconecta). */
    suspend fun await(ms: Long, stepMs: Long = 1_000, online: () -> Boolean = ::hasNetwork) {
        var left = ms
        var was = online()
        while (left > 0) {
            val step = minOf(stepMs, left)
            delay(step)
            left -= step
            val now = online()
            // Un respiro: la interfaz sube antes de que el DNS responda.
            if (now && !was) { delay(minOf(stepMs, left)); return }
            was = now
        }
    }

    fun hasNetwork(): Boolean = runCatching {
        NetworkInterface.getNetworkInterfaces().asSequence().any { n ->
            n.isUp && !n.isLoopback && !n.isVirtual && n.inetAddresses.asSequence().any { !it.isLoopbackAddress && !it.isLinkLocalAddress }
        }
    }.getOrDefault(true)
}

/** Lo que hace falta para volver a poner una canción de la caché sin preguntar a YouTube: calidad y volumen. */
internal class AudioCacheIndex(private val dir: File, private val file: File = File(dir.parentFile, "audio-index.json")) {
    data class Hit(val file: File, val quality: Quality?, val loudnessDb: Double?, val known: Boolean)

    private val lock = Any()
    private var loaded: JSONObject? = null

    private fun index(): JSONObject = loaded ?: (runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject()).also { loaded = it }

    fun put(key: String, quality: Quality, loudnessDb: Double?) = synchronized(lock) {
        val all = index()
        val entry = JSONObject().put("c", quality.codec).put("b", quality.bitrate).put("r", quality.sampleRate).put("l", loudnessDb).put("t", System.currentTimeMillis())
        all.put(key, entry)
        if (all.length() > MAX) all.keys().asSequence().toList().sortedBy { all.getJSONObject(it).optLong("t") }.take(all.length() - MAX * 3 / 4).forEach(all::remove)
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(all.toString())
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
        Unit
    }

    /** Los archivos con su nombre definitivo están enteros: a medias llevan `.part`. */
    private fun find(key: String): Hit? {
        val f = EXTENSIONS.map { File(dir, "$key.$it") }.firstOrNull { it.isFile && it.length() >= MIN_BYTES } ?: return null
        val o = synchronized(lock) { index().optJSONObject(key) }
        val quality = o?.let { runCatching { Quality(it.getString("c"), it.optInt("b").takeIf { b -> b > 0 }, it.optInt("r").takeIf { r -> r > 0 }) }.getOrNull() }
        return Hit(f, quality, o?.optDouble("l")?.takeIf { it.isFinite() }, known = quality != null)
    }

    /** La que vale sin mirar la red: la pedida o una mejor, sabiendo su volumen. */
    fun ready(id: String, tier: Tier): Hit? = (find(Tier.High.key(id)) ?: if (tier == Tier.Low) find(Tier.Low.key(id)) else null)?.takeIf { it.known }

    /** Sin conexión vale cualquiera. */
    fun any(id: String): Hit? = find(Tier.High.key(id)) ?: find(Tier.Low.key(id))

    companion object {
        const val MIN_BYTES = 64 * 1024L
        private const val MAX = 2_000
        private val EXTENSIONS = listOf("webm", "m4a")
        fun default() = AudioCacheIndex(File(OtoDirs.cacheDir, "audio"))
    }
}
