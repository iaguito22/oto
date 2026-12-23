package io.github.iaguito22.oto.desktop.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.util.Locale
import kotlin.math.max

internal data class DecodedSlice(
    val stereoPcm: FloatArray,
    val originMs: Long,
    val sampleRate: Int = DesktopSliceDecoder.SAMPLE_RATE,
)

internal fun ffmpegSliceCommand(executable: String, input: File, fromMs: Long, durationMs: Long): List<String> =
    ffmpegSliceCommand(executable, input.absolutePath, fromMs, durationMs)

internal fun ffmpegSliceCommand(
    executable: String,
    input: String,
    fromMs: Long,
    durationMs: Long,
): List<String> {
    fun fmt(ms: Long): String = String.format(Locale.US, "%.3f", max(0L, ms) / 1000.0)
    val cmd = ArrayList<String>(16)
    cmd += listOf(executable, "-nostdin", "-v", "error")
    if (fromMs > 2_000L) {
        val coarseMs = (fromMs - 1_500L).coerceAtLeast(0L)
        val fineMs = fromMs - coarseMs
        cmd += listOf("-ss", fmt(coarseMs), "-i", input, "-ss", fmt(fineMs))
    } else {
        cmd += listOf("-i", input, "-ss", fmt(fromMs))
    }
    cmd += listOf(
        "-t", fmt(durationMs.coerceAtLeast(100L)),
        "-vn", "-ac", "2",
        "-af", "aresample=${DesktopSliceDecoder.SAMPLE_RATE}:filter_size=64:phase_shift=12:cutoff=0.97",
        "-f", "f32le", "pipe:1",
    )
    return cmd
}

/**
 * Decodifica tramos concretos de audio a PCM float estéreo a 48 kHz usando seek de dos etapas en FFmpeg,
 * decodificado en IEEE Float32 (`f32le`) con remuestreo `aresample`.
 *
 * Convierte s16le→float en streaming sin `ByteArrayOutputStream.toByteArray()` (evita ~48 MB transitorios)
 * y mata el subproceso FFmpeg al instante si se cancela la corrutina.
 */
internal object DesktopSliceDecoder {
    const val SAMPLE_RATE = 48_000
    private const val TIMEOUT_MS = 15_000L

    suspend fun decodeWindow(
        file: File,
        fromMs: Long,
        toMs: Long,
        timeoutMs: Long = TIMEOUT_MS,
    ): DecodedSlice? {
        if (!file.isFile || file.length() <= 0L || toMs <= fromMs) return null
        val ffmpeg = DesktopTools.find("ffmpeg") ?: return null
        val safeFrom = fromMs.coerceAtLeast(0L)
        val durMs = (toMs - safeFrom).coerceAtLeast(100L)
        return withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.IO) {
                var proc: Process? = null
                // A medio bajar (un audio largo): por su dirección local, que pide el tramo si falta.
                val stream = StreamedAudio.of(file)
                val reader = stream?.takeIf { !it.complete }?.reader()
                val cancelHook = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                    if (cause != null) runCatching { proc?.destroyForcibly() }
                }
                try {
                    proc = with(StreamedAudio) {
                        ProcessBuilder(ffmpegSliceCommand(ffmpeg, reader?.url ?: (stream?.file ?: file).absolutePath, safeFrom, durMs))
                            .redirectError(ProcessBuilder.Redirect.DISCARD)
                            .withoutProxy()
                            .start()
                    }
                    val expectedSamples = (((durMs * SAMPLE_RATE) / 1000L).toInt() * 2 + 4096).coerceIn(8192, 16_000_000)
                    var out = FloatArray(expectedSamples)
                    var outCount = 0
                    val buf = ByteArray(16 * 1024)
                    var carry = 0

                    proc.inputStream.use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf, carry, buf.size - carry)
                            if (n < 0) break
                            val avail = carry + n
                            if (avail == 0) continue
                            val floats = avail / 4
                            val usedBytes = floats * 4
                            val needed = outCount + floats
                            if (needed > out.size) {
                                out = out.copyOf(max(needed, out.size + max(out.size / 2, 16_384)))
                            }
                            var bi = 0
                            repeat(floats) {
                                val bits = (buf[bi].toInt() and 0xFF) or
                                    ((buf[bi + 1].toInt() and 0xFF) shl 8) or
                                    ((buf[bi + 2].toInt() and 0xFF) shl 16) or
                                    ((buf[bi + 3].toInt() and 0xFF) shl 24)
                                val sample = Float.fromBits(bits)
                                out[outCount++] = if (sample.isFinite()) sample else 0f
                                bi += 4
                            }
                            val rem = avail - usedBytes
                            if (rem > 0) System.arraycopy(buf, usedBytes, buf, 0, rem)
                            carry = rem
                        }
                    }
                    val code = proc.waitFor()
                    val stereoSamples = (outCount / 2) * 2
                    if (code != 0 || stereoSamples <= 0) return@withContext null
                    val finalPcm = if (stereoSamples == out.size) out else out.copyOf(stereoSamples)
                    DecodedSlice(stereoPcm = finalPcm, originMs = safeFrom, sampleRate = SAMPLE_RATE)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (err: Exception) {
                    Timber.w(err, "Fallo decodificando tramo %s [%d..%d]", file.name, safeFrom, toMs)
                    null
                } finally {
                    cancelHook?.dispose()
                    runCatching { proc?.destroyForcibly() }
                    reader?.close()
                }
            }
        }
    }
}
