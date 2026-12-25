package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.desktop.JavaMode
import io.github.iaguito22.oto.dj.sliceRanges
import io.github.iaguito22.oto.dj.BridgeClock
import io.github.iaguito22.oto.dj.DjAlign
import io.github.iaguito22.oto.dj.DjBridgeRenderer
import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.LyricLoopPlanSpec
import io.github.iaguito22.oto.dj.MixPrepStage
import io.github.iaguito22.oto.dj.RenderedDjBridge
import io.github.iaguito22.oto.dj.StemTransitionRole
import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.dj.stems.StemDiskCache
import io.github.iaguito22.oto.dj.stems.StemModelManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import kotlin.math.roundToInt
import kotlin.system.exitProcess

/** Tramos de A y B que necesita el puente [spec] (los mismos en Oto y en [LongBridgeWorker]); `null` si falta audio. */
internal suspend fun decodeBridgeSlices(
    spec: DjBridgeSpec,
    outFile: File,
    inFile: File,
    outgoingDurMs: Long,
    inDurMs: Long,
): Pair<DecodedSlice, DecodedSlice>? {
    val (a, b) = spec.sliceRanges(outgoingDurMs, inDurMs)
    val (sliceA, sliceB) = coroutineScope {
        val defA = async { DesktopSliceDecoder.decodeWindow(outFile, a.first, a.last) }
        val defB = async { DesktopSliceDecoder.decodeWindow(inFile, b.first, b.last) }
        defA.await() to defB.await()
    }
    return if (sliceA != null && sliceB != null) sliceA to sliceB else null
}

/**
 * Lo que el motor usa para cuadrar el relevo del puente al reproductor principal: B en mono a 12 kHz desde 3,4 s antes del
 * tramo seco hasta el final del puente, y en qué punto de B empieza (ms).
 */
internal fun bridgeSyncRef(r: RenderedDjBridge, sliceB: DecodedSlice): Pair<FloatArray, Long> {
    val totalBFrames = sliceB.stereoPcm.size / 2
    val bAnchorMs = (r.handoffBTrackMs - 3_400L).coerceAtLeast(sliceB.originMs)
    val syncStartFrame = (((bAnchorMs - sliceB.originMs) / 1000.0) * r.sampleRate).roundToInt().coerceIn(0, totalBFrames)
    val syncEndFrame = (((r.endBTrackMs - sliceB.originMs) / 1000.0) * r.sampleRate).roundToInt()
        .coerceIn(syncStartFrame, totalBFrames)
    return DjAlign.stereoToMono12k(sliceB.stereoPcm, syncStartFrame, syncEndFrame - syncStartFrame, r.sampleRate) to bAnchorMs
}

/** Un DJ Club largo que renderizar en [LongBridgeWorker]. */
internal data class LongBridgeJob(
    val spec: DjBridgeSpec,
    val outFile: File,
    val inFile: File,
    val outgoingDurMs: Long,
    val inDurMs: Long,
    val gainA: Float,
    val gainB: Float,
    val cacheKeyBase: String,
    val stemsDir: File,
    /** Carpeta de caché LRU en disco para reutilizar stems ya separados entre sesiones y con el proceso principal. */
    val stemsCacheDir: File? = null,
    /** IDs de pista A y B para claves de caché canónicas compartidas con [StemDiskCache]. */
    val trackIdA: String? = null,
    val trackIdB: String? = null,
    /** Plazo para separar los stems (ms). Pasado este plazo y [LongBridgeWorker.OVERHEAD_MS], el proceso se cierra solo. */
    val budgetMs: Long,
    /** El Oto que lo lanzó: si se cierra, este también. */
    val parentPid: Long = ProcessHandle.current().pid(),
    /** Sin stems (solo en pruebas): el render usa el recorte de voz por EQ. */
    val stems: Boolean = true,
)

/** El puente ya renderizado por [LongBridgeWorker], listo para `engine.armBridge`. */
internal class LongBridgeResult(
    val bridge: RenderedDjBridge,
    val syncRef12k: FloatArray,
    val syncRefOriginMs: Long,
    val stemsMs: Long,
    val msPerChunk: Long?,
    val maxHeapMb: Long,
    val totalMs: Long,
)

/** El plan y el trabajo en JSON (org.json). Los decimales van en bits para que lleguen idénticos. */
internal object LongBridgeCodec {
    private fun JSONObject.dbl(k: String, v: Double): JSONObject = put(k, v.toRawBits())
    private fun JSONObject.flt(k: String, v: Float): JSONObject = put(k, v.toRawBits())
    private fun JSONObject.dbl(k: String): Double = Double.fromBits(getLong(k))
    private fun JSONObject.flt(k: String): Float = Float.fromBits(getInt(k))
    private fun range(r: LongRange): JSONArray = JSONArray().put(r.first).put(r.last)
    private fun range(a: JSONArray): LongRange = a.getLong(0)..a.getLong(1)
    private fun ranges(v: List<LongRange>): JSONArray = JSONArray().apply { v.forEach { put(range(it)) } }
    private fun ranges(a: JSONArray): List<LongRange> = List(a.length()) { range(a.getJSONArray(it)) }

    fun clock(c: BridgeClock): JSONObject = JSONObject()
        .put("sampleRate", c.sampleRate)
        .put("frames", JSONArray().apply { c.frames.forEach { put(it) } })
        .put("songMs", JSONArray().apply { c.songMs.forEach { put(it.toRawBits()) } })

    fun clock(o: JSONObject): BridgeClock {
        val frames = o.getJSONArray("frames")
        val songMs = o.getJSONArray("songMs")
        return BridgeClock(
            o.getInt("sampleRate"),
            IntArray(frames.length()) { frames.getInt(it) },
            DoubleArray(songMs.length()) { Double.fromBits(songMs.getLong(it)) },
        )
    }

    fun loop(l: LyricLoopPlanSpec): JSONObject = JSONObject()
        .put("phraseText", l.phraseText)
        .put("outLoopStartMs", l.outLoopStartMs)
        .put("outLoopEndMs", l.outLoopEndMs)
        .put("inPhraseStartMs", l.inPhraseStartMs)
        .put("inPhraseEndMs", l.inPhraseEndMs)
        .put("inEntryMs", l.inEntryMs)
        .put("repeats", l.repeats)
        .dbl("beatMs", l.beatMs)
        .put("loopDurationMs", l.loopDurationMs)
        .put("doubleSpeedTail", l.doubleSpeedTail)
        .dbl("confidence", l.confidence)

    fun loop(o: JSONObject) = LyricLoopPlanSpec(
        phraseText = o.getString("phraseText"),
        outLoopStartMs = o.getLong("outLoopStartMs"),
        outLoopEndMs = o.getLong("outLoopEndMs"),
        inPhraseStartMs = o.getLong("inPhraseStartMs"),
        inPhraseEndMs = o.getLong("inPhraseEndMs"),
        inEntryMs = o.getLong("inEntryMs"),
        repeats = o.getInt("repeats"),
        beatMs = o.dbl("beatMs"),
        loopDurationMs = o.getLong("loopDurationMs"),
        doubleSpeedTail = o.getBoolean("doubleSpeedTail"),
        confidence = o.dbl("confidence"),
    )

    fun spec(s: DjBridgeSpec): JSONObject = JSONObject().apply {
        put("style", s.style.name)
        put("preRollStartMs", s.preRollStartMs)
        put("cueOutStartMs", s.cueOutStartMs)
        put("cueOutEndMs", s.cueOutEndMs)
        put("entryInMs", s.entryInMs)
        put("dryBResumeMs", s.dryBResumeMs)
        put("preRollMs", s.preRollMs)
        put("postRollMs", s.postRollMs)
        put("transitionDurationMs", s.transitionDurationMs)
        dbl("bpmA", s.bpmA)
        dbl("bpmB", s.bpmB)
        dbl("tempoMatchRatio", s.tempoMatchRatio)
        flt("bassSwapFrac", s.bassSwapFrac)
        dbl("echoDelayMs", s.echoDelayMs)
        flt("reverbRoom", s.reverbRoom)
        flt("cutoffStartHz", s.cutoffStartHz)
        flt("cutoffEndHz", s.cutoffEndHz)
        put("pickupMs", s.pickupMs)
        put("silenceMs", s.silenceMs)
        dbl("kickShiftMs", s.kickShiftMs)
        s.beatAligned?.let { put("beatAligned", it) }
        flt("incomingGainMatch", s.incomingGainMatch)
        s.lyricLoop?.let { put("lyricLoop", loop(it)) }
        dbl("compatibilityScore", s.compatibilityScore)
        put("reason", s.reason)
        put("tempoNote", s.tempoNote)
        s.kickShiftRangeMs?.let { put("kickShiftRangeMs", range(it)) }
        s.outroIncomingOffsetMs?.let { put("outroIncomingOffsetMs", it) }
        put("phraseEndCut", s.phraseEndCut)
        dbl("outgoingTempoRatio", s.outgoingTempoRatio)
        put("loopCellStartMs", s.loopCellStartMs)
        put("loopCellMs", s.loopCellMs)
        put("brakeDurationMs", s.brakeDurationMs)
        put("exitFadeMs", s.exitFadeMs)
        put("lastWordAMs", s.lastWordAMs)
        put("useStems", s.useStems)
        put("stemRole", s.stemRole.name)
        put("allowOutroChorusOverlap", s.allowOutroChorusOverlap)
        put("vocalLinesAMs", ranges(s.vocalLinesAMs))
        put("vocalLinesBMs", ranges(s.vocalLinesBMs))
        put("verseStartsBMs", JSONArray(s.verseStartsBMs))
        put("introLoopAtBMs", s.introLoopAtBMs)
        put("introLoopCellMs", s.introLoopCellMs)
        put("pulseLoopFromMs", s.pulseLoopFromMs)
        put("pulseLoopUntilBMs", s.pulseLoopUntilBMs)
        put("softRelay", s.softRelay)
        put("dropCut", s.dropCut)
        put("voiceShiftA", s.voiceShiftA)
    }

    fun spec(o: JSONObject) = DjBridgeSpec(
        style = DjBridgeStyle.valueOf(o.getString("style")),
        preRollStartMs = o.getLong("preRollStartMs"),
        cueOutStartMs = o.getLong("cueOutStartMs"),
        cueOutEndMs = o.getLong("cueOutEndMs"),
        entryInMs = o.getLong("entryInMs"),
        dryBResumeMs = o.getLong("dryBResumeMs"),
        preRollMs = o.getLong("preRollMs"),
        postRollMs = o.getLong("postRollMs"),
        transitionDurationMs = o.getLong("transitionDurationMs"),
        bpmA = o.dbl("bpmA"),
        bpmB = o.dbl("bpmB"),
        tempoMatchRatio = o.dbl("tempoMatchRatio"),
        bassSwapFrac = o.flt("bassSwapFrac"),
        echoDelayMs = o.dbl("echoDelayMs"),
        reverbRoom = o.flt("reverbRoom"),
        cutoffStartHz = o.flt("cutoffStartHz"),
        cutoffEndHz = o.flt("cutoffEndHz"),
        pickupMs = o.getLong("pickupMs"),
        silenceMs = o.getLong("silenceMs"),
        kickShiftMs = o.dbl("kickShiftMs"),
        beatAligned = if (o.has("beatAligned")) o.getBoolean("beatAligned") else null,
        incomingGainMatch = o.flt("incomingGainMatch"),
        lyricLoop = o.optJSONObject("lyricLoop")?.let(::loop),
        compatibilityScore = o.dbl("compatibilityScore"),
        reason = o.getString("reason"),
        tempoNote = o.getString("tempoNote"),
        kickShiftRangeMs = o.optJSONArray("kickShiftRangeMs")?.let(::range),
        outroIncomingOffsetMs = if (o.has("outroIncomingOffsetMs")) o.getLong("outroIncomingOffsetMs") else null,
        phraseEndCut = o.getBoolean("phraseEndCut"),
        outgoingTempoRatio = o.dbl("outgoingTempoRatio"),
        loopCellStartMs = o.getLong("loopCellStartMs"),
        loopCellMs = o.getLong("loopCellMs"),
        brakeDurationMs = o.getLong("brakeDurationMs"),
        exitFadeMs = o.getLong("exitFadeMs"),
        lastWordAMs = o.getLong("lastWordAMs"),
        useStems = o.getBoolean("useStems"),
        stemRole = StemTransitionRole.valueOf(o.getString("stemRole")),
        allowOutroChorusOverlap = o.getBoolean("allowOutroChorusOverlap"),
        vocalLinesAMs = ranges(o.getJSONArray("vocalLinesAMs")),
        vocalLinesBMs = ranges(o.getJSONArray("vocalLinesBMs")),
        verseStartsBMs = o.getJSONArray("verseStartsBMs").let { a -> List(a.length()) { a.getLong(it) } },
        introLoopAtBMs = o.getLong("introLoopAtBMs"),
        introLoopCellMs = o.getLong("introLoopCellMs"),
        pulseLoopFromMs = o.getLong("pulseLoopFromMs"),
        pulseLoopUntilBMs = o.getLong("pulseLoopUntilBMs"),
        softRelay = o.getBoolean("softRelay"),
        dropCut = o.getBoolean("dropCut"),
        voiceShiftA = o.getInt("voiceShiftA"),
    )

    fun job(j: LongBridgeJob): JSONObject = JSONObject()
        .put("spec", spec(j.spec))
        .put("outFile", j.outFile.absolutePath)
        .put("inFile", j.inFile.absolutePath)
        .put("outgoingDurMs", j.outgoingDurMs)
        .put("inDurMs", j.inDurMs)
        .flt("gainA", j.gainA)
        .flt("gainB", j.gainB)
        .put("cacheKeyBase", j.cacheKeyBase)
        .put("stemsDir", j.stemsDir.absolutePath)
        .apply {
            j.stemsCacheDir?.let { put("stemsCacheDir", it.absolutePath) }
            j.trackIdA?.let { put("trackIdA", it) }
            j.trackIdB?.let { put("trackIdB", it) }
        }
        .put("budgetMs", j.budgetMs)
        .put("parentPid", j.parentPid)
        .put("stems", j.stems)

    fun job(o: JSONObject) = LongBridgeJob(
        spec = spec(o.getJSONObject("spec")),
        outFile = File(o.getString("outFile")),
        inFile = File(o.getString("inFile")),
        outgoingDurMs = o.getLong("outgoingDurMs"),
        inDurMs = o.getLong("inDurMs"),
        gainA = o.flt("gainA"),
        gainB = o.flt("gainB"),
        cacheKeyBase = o.getString("cacheKeyBase"),
        stemsDir = File(o.getString("stemsDir")),
        stemsCacheDir = o.optString("stemsCacheDir", "").takeIf { it.isNotBlank() }?.let(::File),
        trackIdA = o.optString("trackIdA", "").takeIf { it.isNotBlank() },
        trackIdB = o.optString("trackIdB", "").takeIf { it.isNotBlank() },
        budgetMs = o.getLong("budgetMs"),
        parentPid = o.getLong("parentPid"),
        stems = o.getBoolean("stems"),
    )
}

/**
 * DJ Club largo en un proceso aparte (Iago, 12/12: «subimos la memoria del PC, pero si no se usa DJ Club, que no me
 * consuma más RAM que antes»).
 *
 * El puente de ~1 min con stems necesita ~700 MB vivos y Oto corre con `-Xmx512m`. Subir el máximo de Oto no sirve:
 * G1 crece con los arrays grandes del DJ normal y no vuelve a bajar (medido 12/12, 7 parejas: 673 MB comprometidos con
 * 1,5 GB de máximo frente a 512 MB), y `SoftMaxHeapSize` no hace nada en G1 con JDK 21. Por eso solo este puente se
 * hace en otro Oto con [HEAP_OPTION]: decodifica los tramos, separa los stems, renderiza, deja el PCM en disco y se
 * cierra. Oto lee el resultado (~30 MB) y lo arma como cualquier puente. Si algo falla o no llega a tiempo, Oto
 * vuelve al Club corto para esa pareja.
 */
internal object LongBridgeWorker {
    /** Carpeta del trabajo. Si está, este proceso es el renderizador y no abre Oto (lo primero de `main`). */
    const val ENV_JOB = "OTO_LONG_BRIDGE_JOB"
    const val HEAP_OPTION = "-Xmx1536m"
    /** Arrancar la JVM, cargar el modelo, decodificar y renderizar, además de los stems. */
    const val OVERHEAD_MS = 15_000L
    private const val MAIN_CLASS = "io.github.iaguito22.oto.desktop.MainKt"
    private const val JOB = "job.json"
    private const val RESULT = "result.json"
    private const val PROGRESS = "progress.txt"
    private const val PCM = "bridge.f32"
    private const val SYNC = "sync12.f32"
    private const val ARGS = "cp.args"
    const val LOG = "worker.log"

    /** Cómo lanzar otro Oto: el lanzador del paquete tal cual (1,5 GB por `_JAVA_OPTIONS`) o, en desarrollo, `java`. */
    internal class Launch(val exe: String, val classPath: String?, val env: Map<String, String>) {
        /**
         * El entorno del proceso aparte: el heredado sin las opciones del ahorro de RAM (el ajuste se puede quitar sin cerrar Oto,
         * y entonces este Oto aún las lleva) y, encima, lo de [env]. [HEAP_OPTION] va la última, que es la que vale.
         */
        fun prepare(environment: MutableMap<String, String>, dir: File) {
            environment[ENV_JOB] = dir.absolutePath
            environment.putAll(env - JavaMode.ENV)
            JavaMode.clean(environment, own = env[JavaMode.ENV].orEmpty())
        }

        fun command(dir: File): List<String> {
            if (classPath == null) return listOf(exe)
            // Por archivo: en Windows el classpath de desarrollo no cabe en la línea de órdenes.
            val args = File(dir, ARGS)
            args.writeText("-cp \"${classPath.replace('\\', '/')}\"\n")
            return listOf(exe, HEAP_OPTION, "@${args.absolutePath}", MAIN_CLASS)
        }
    }

    fun launch(
        command: String? = ProcessHandle.current().info().command().orElse(null),
        classPath: String? = System.getProperty("java.class.path"),
    ): Launch? {
        val exe = command?.let(::File)?.takeIf { it.isFile } ?: return null
        val name = exe.nameWithoutExtension.lowercase()
        if (name != "java" && name != "javaw") return Launch(exe.absolutePath, null, mapOf("_JAVA_OPTIONS" to HEAP_OPTION))
        if (classPath.isNullOrBlank()) return null
        // javaw en Windows: sin ventana de consola.
        val quiet = exe.resolveSibling("javaw.exe").takeIf { name == "java" && it.isFile } ?: exe
        return Launch(quiet.absolutePath, classPath, emptyMap())
    }

    val canLaunch: Boolean by lazy { launch() != null }

    /** Si este proceso es el renderizador, hace el trabajo y sale (código 0 si dejó el puente). */
    fun runIfAsked() {
        val dir = System.getenv(ENV_JOB)?.takeIf { it.isNotBlank() } ?: return
        PrepWork.lowerThisProcess()
        val code = try {
            work(File(dir))
        } catch (t: Throwable) {
            t.printStackTrace()
            2
        }
        System.out.flush()
        System.err.flush()
        exitProcess(code)
    }

    private fun writeProgress(dir: File, stage: MixPrepStage, done: Int? = null, total: Int? = null) {
        runCatching {
            val tmp = File(dir, "$PROGRESS.tmp")
            tmp.writeText("${stage.name}|${done ?: -1}|${total ?: -1}")
            val dst = File(dir, PROGRESS)
            if (!tmp.renameTo(dst)) {
                tmp.copyTo(dst, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun readProgress(dir: File): Triple<MixPrepStage, Int?, Int?>? {
        val f = File(dir, PROGRESS).takeIf { it.isFile } ?: return null
        val parts = runCatching { f.readText().trim().split('|') }.getOrNull() ?: return null
        if (parts.size < 3) return null
        val stage = runCatching { MixPrepStage.valueOf(parts[0]) }.getOrNull() ?: return null
        val done = parts[1].toIntOrNull()?.takeIf { it >= 0 }
        val total = parts[2].toIntOrNull()?.takeIf { it > 0 }
        return Triple(stage, done, total)
    }

    private fun work(dir: File): Int {
        Timber.plant(Timber.DebugTree())
        val t0 = System.nanoTime()
        val job = LongBridgeCodec.job(JSONObject(File(dir, JOB).readText()))
        guard(job)
        val spec = job.spec
        return runBlocking {
            writeProgress(dir, MixPrepStage.DecodingSlices)
            val (sliceA, sliceB) = decodeBridgeSlices(spec, job.outFile, job.inFile, job.outgoingDurMs, job.inDurMs)
                ?: return@runBlocking 3.also { System.err.println("Sin audio de A o de B") }
            var stemsA: SeparatedStems? = null
            var stemsB: SeparatedStems? = null
            var stemsMs = 0L
            var perChunk: Long? = null
            if (job.stems && DjBridgeRenderer.wantsStems(spec)) {
                val diskCache = job.stemsCacheDir?.let { StemDiskCache(it, StemDiskCache.DEFAULT_DESKTOP_MAX_BYTES) }
                val separator = DesktopOnnxStemSeparator(StemModelManager(job.stemsDir), diskCache = diskCache)
                try {
                    if (!separator.isAvailable) return@runBlocking 4.also { System.err.println("Sin modelo de stems") }
                    val leftMs = job.budgetMs - (System.nanoTime() - t0) / 1_000_000L
                    val ts = System.nanoTime()
                    val (a, b) = DjBridgeRenderer.separateTransitionStems(
                        spec = spec,
                        sliceA = sliceA.stereoPcm,
                        sliceAOriginMs = sliceA.originMs,
                        sliceB = sliceB.stereoPcm,
                        sliceBOriginMs = sliceB.originMs,
                        sampleRate = sliceA.sampleRate,
                        separator = separator,
                        cacheKeyBase = job.cacheKeyBase,
                        timeoutMs = leftMs,
                        trackIdA = job.trackIdA,
                        trackIdB = job.trackIdB,
                        onProgress = { done, total -> writeProgress(dir, MixPrepStage.SeparatingStems, done, total) },
                    )
                    stemsMs = (System.nanoTime() - ts) / 1_000_000L
                    perChunk = separator.msPerChunk
                    val needB = DjBridgeRenderer.transitionStemWindows(spec).second != null
                    // Un minuto de mashup sin stems no se sostiene: mejor el corto.
                    if (a == null || (needB && b == null)) {
                        return@runBlocking 5.also { System.err.println("Stems sin llegar en $stemsMs ms (plazo $leftMs ms)") }
                    }
                    stemsA = a
                    stemsB = b
                } finally {
                    separator.close()
                }
            }
            writeProgress(dir, MixPrepStage.RenderingBridge)
            val r = DjBridgeRenderer.renderSliceBridge(
                spec = spec,
                sliceA = sliceA.stereoPcm,
                sliceAOriginMs = sliceA.originMs,
                sliceB = sliceB.stereoPcm,
                sliceBOriginMs = sliceB.originMs,
                gainA = job.gainA,
                gainB = job.gainB,
                stemsA = stemsA,
                stemsB = stemsB,
            )
            writeProgress(dir, MixPrepStage.Arming)
            val (sync, syncOrigin) = bridgeSyncRef(r, sliceB)
            writeFloats(File(dir, PCM), r.stereoPcm)
            writeFloats(File(dir, SYNC), sync)
            val result = JSONObject()
                .put("spec", LongBridgeCodec.spec(r.spec))
                .put("sampleRate", r.sampleRate)
                .put("totalFrames", r.totalFrames)
                .put("preRollFrames", r.preRollFrames)
                .put("dryBStartOffsetFrames", r.dryBStartOffsetFrames)
                .put("handoffBTrackMs", r.handoffBTrackMs)
                .put("endBTrackMs", r.endBTrackMs)
                .put("note", r.note)
                .put("clockA", LongBridgeCodec.clock(r.clockA))
                .put("clockB", LongBridgeCodec.clock(r.clockB))
                .put("syncRefOriginMs", syncOrigin)
                .put("stemsMs", stemsMs)
                .put("msPerChunk", perChunk ?: -1L)
                .put("maxHeapMb", Runtime.getRuntime().maxMemory() / (1024L * 1024L))
                .put("totalMs", (System.nanoTime() - t0) / 1_000_000L)
            // El resultado se escribe el último y de una vez: si está, lo demás también.
            val tmp = File(dir, "$RESULT.tmp")
            tmp.writeText(result.toString())
            if (!tmp.renameTo(File(dir, RESULT))) return@runBlocking 7
            0
        }
    }

    /** El renderizador no sobrevive a Oto ni a su plazo. */
    private fun guard(job: LongBridgeJob) {
        val deadline = System.nanoTime() + (job.budgetMs + OVERHEAD_MS) * 1_000_000L
        Thread({
            while (true) {
                val parentAlive = ProcessHandle.of(job.parentPid).map { it.isAlive }.orElse(false)
                if (!parentAlive || System.nanoTime() > deadline) {
                    System.err.println(if (parentAlive) "Plazo agotado" else "Oto se cerró")
                    System.err.flush()
                    Runtime.getRuntime().halt(6)
                }
                Thread.sleep(500L)
            }
        }, "oto-club-largo-guarda").apply { isDaemon = true }.start()
    }

    /**
     * Lanza el renderizador con [job] en una carpeta propia dentro de [parent] y espera a que acabe. Si se cancela, lo
     * mata. `null` si no deja el puente; el porqué va a [onFail] (código de salida y final de su registro). La carpeta se
     * borra al acabar (tiene audio decodificado).
     */
    suspend fun render(
        job: LongBridgeJob,
        parent: File,
        launch: Launch? = launch(),
        onProgress: ((stage: MixPrepStage, done: Int?, total: Int?) -> Unit)? = null,
        onFail: (String) -> Unit = {},
    ): LongBridgeResult? {
        if (launch == null) return null.also { onFail("no se sabe lanzar otro Oto") }
        val dir = File(parent, "${ProcessHandle.current().pid()}-${System.nanoTime()}")
        val process = withContext(Dispatchers.IO) {
            // Restos de un Oto que se cerró a mitad.
            val stale = System.currentTimeMillis() - 3_600_000L
            parent.listFiles()?.filter { it.lastModified() < stale }?.forEach { it.deleteRecursively() }
            dir.mkdirs()
            File(dir, JOB).writeText(LongBridgeCodec.job(job).toString())
            val pb = ProcessBuilder(launch.command(dir))
                .redirectErrorStream(true)
                .redirectOutput(File(dir, LOG))
            launch.prepare(pb.environment(), dir)
            pb.start()
        }
        try {
            var lastReported: Triple<MixPrepStage, Int?, Int?>? = null
            while (process.isAlive) {
                if (onProgress != null) {
                    val cur = withContext(Dispatchers.IO) { readProgress(dir) }
                    if (cur != null && cur != lastReported) {
                        lastReported = cur
                        onProgress(cur.first, cur.second, cur.third)
                    }
                }
                delay(100L)
            }
            return withContext(Dispatchers.IO) {
                val code = process.exitValue()
                val result = if (code == 0) runCatching { readResult(dir) }.getOrNull() else null
                if (result == null) {
                    val log = File(dir, LOG).takeIf { it.isFile }?.readLines()?.takeLast(4)?.joinToString(" | ").orEmpty()
                    onFail("salida $code: $log")
                }
                result
            }
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }

    private fun readResult(dir: File): LongBridgeResult? {
        val f = File(dir, RESULT).takeIf { it.isFile } ?: return null
        val o = JSONObject(f.readText())
        val bridge = RenderedDjBridge(
            stereoPcm = readFloats(File(dir, PCM)),
            sampleRate = o.getInt("sampleRate"),
            totalFrames = o.getInt("totalFrames"),
            preRollFrames = o.getInt("preRollFrames"),
            dryBStartOffsetFrames = o.getInt("dryBStartOffsetFrames"),
            handoffBTrackMs = o.getLong("handoffBTrackMs"),
            endBTrackMs = o.getLong("endBTrackMs"),
            spec = LongBridgeCodec.spec(o.getJSONObject("spec")),
            note = o.getString("note"),
            clockA = LongBridgeCodec.clock(o.getJSONObject("clockA")),
            clockB = LongBridgeCodec.clock(o.getJSONObject("clockB")),
        )
        return LongBridgeResult(
            bridge = bridge,
            syncRef12k = readFloats(File(dir, SYNC)),
            syncRefOriginMs = o.getLong("syncRefOriginMs"),
            stemsMs = o.getLong("stemsMs"),
            msPerChunk = o.getLong("msPerChunk").takeIf { it > 0L },
            maxHeapMb = o.getLong("maxHeapMb"),
            totalMs = o.getLong("totalMs"),
        )
    }

    private const val IO_CHUNK = 1 shl 20

    private fun writeFloats(file: File, data: FloatArray) {
        FileChannel.open(
            file.toPath(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE,
        ).use { ch ->
            val buf = ByteBuffer.allocate(IO_CHUNK).order(ByteOrder.LITTLE_ENDIAN)
            var i = 0
            while (i < data.size) {
                val n = minOf(IO_CHUNK / 4, data.size - i)
                buf.clear()
                buf.asFloatBuffer().put(data, i, n)
                buf.limit(n * 4)
                while (buf.hasRemaining()) ch.write(buf)
                i += n
            }
        }
    }

    private fun readFloats(file: File): FloatArray = FileChannel.open(file.toPath(), StandardOpenOption.READ).use { ch ->
        val size = ch.size()
        require(size % 4L == 0L && size / 4L <= Int.MAX_VALUE) { "Tamaño raro: $size" }
        val out = FloatArray((size / 4L).toInt())
        val buf = ByteBuffer.allocate(IO_CHUNK).order(ByteOrder.LITTLE_ENDIAN)
        var i = 0
        while (i < out.size) {
            val bytes = minOf(IO_CHUNK, (out.size - i) * 4)
            buf.clear()
            buf.limit(bytes)
            while (buf.hasRemaining()) check(ch.read(buf) >= 0) { "Archivo corto" }
            buf.flip()
            buf.asFloatBuffer().get(out, i, bytes / 4)
            i += bytes / 4
        }
        out
    }
}
