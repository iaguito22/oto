package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.dj.AudioMetrics
import io.github.iaguito22.oto.dj.DjBridgeRenderer
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjTempoMatch
import io.github.iaguito22.oto.dj.DjTransitionPlanner
import io.github.iaguito22.oto.dj.SongSections
import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.dj.stems.StemModelManager
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsStore
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Banco para escuchas a ciegas: planifica y renderiza cada pareja de `OTO_LISTEN_PAIRS` (líneas `idA idB`) en DJ normal,
 * DJ Club y Lista igual que el PC (`DjTransitionPlanner.plan`, ventanas de `launchArmedBridge`, stems si el plan los pide)
 * y escribe un WAV por mezcla en `OTO_LISTEN_OUT` con su línea en `mezclas.tsv`.
 *
 * Solo usa API que no cambia entre versiones, para poder correrlo también contra las clases de un Oto instalado
 * (`java -cp <jars del instalado>;<clases de BlindMixBench> …BlindMixBench`): así se compara lo que suena hoy con lo nuevo.
 * Variables: `OTO_LISTEN_AUDIO` (`<id>.audio`/`.webm`), `OTO_LISTEN_ANALYSIS` (`<id>.json`), `OTO_LISTEN_LYRICS`,
 * `OTO_LISTEN_STEMS` (carpeta del modelo de stems, opcional), `OTO_LISTEN_LABEL` (prefijo de los archivos),
 * `OTO_LISTEN_MODES` (`normal,club,lista`), `OTO_LISTEN_DROPGAP_BEATS` (hueco del corte en drop, en pulsos), `OTO_LISTEN_SOLO` (`a`/`b`: solo una canción, para medir el cuadre; `vozA`/`vozB`: solo su voz, con stems),
 * `OTO_LISTEN_SIN_LETRA` (relevo de voces sin la letra; API nueva), `OTO_LISTEN_STEMS_TIMEOUT` (ms de límite para separar; 10 000 por defecto, el del PC hasta el 11/12; súbelo para oír
 * siempre la mezcla con stems), `OTO_LISTEN_PLAN_ONLY` (solo cuenta trozos de stems), `OTO_LISTEN_LONG_CLUB` (DJ Club largo
 * desde ese ms de A; 0 = siempre que quepa), `OTO_LISTEN_WORKER` (el Club largo en el proceso aparte, como en el PC).
 * Datos privados: todo en `scratchpad/`.
 */
object BlindMixBench {
    private const val ROLL_MS = 6_000L

    @JvmStatic
    fun main(args: Array<String>): Unit = runBlocking {
        fun env(name: String) = System.getenv(name)?.takeIf { it.isNotBlank() }
        val pairs = File(env("OTO_LISTEN_PAIRS")!!).readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { it.split(Regex("\\s+")).let { p -> p[0] to p[1] } }
        val audioDir = File(env("OTO_LISTEN_AUDIO")!!)
        val analysisDir = File(env("OTO_LISTEN_ANALYSIS")!!)
        val out = File(env("OTO_LISTEN_OUT")!!).apply { mkdirs() }
        val label = env("OTO_LISTEN_LABEL") ?: "mezcla"
        val modes = (env("OTO_LISTEN_MODES") ?: "normal,club,lista").split(',').map { it.trim() }
        // `a` o `b`: renderiza solo esa canción (la otra a ganancia 0) para medir dónde caen sus golpes en la mezcla.
        val solo = env("OTO_LISTEN_SOLO")
        val stemsTimeoutMs = env("OTO_LISTEN_STEMS_TIMEOUT")?.toLongOrNull() ?: 10_000L
        // Solo planifica y cuenta los trozos de stems de antes y de ahora (usa API nueva: no correr contra jars viejos).
        val planOnly = env("OTO_LISTEN_PLAN_ONLY") != null
        // Cachés de esta pasada aparte: nunca la del perfil de Iago.
        OtoDirs.init(File(out, "perfil-$label/files"), File(out, "perfil-$label/cache"))
        val store = LyricsStore(File(env("OTO_LISTEN_LYRICS")!!))
        val separator = env("OTO_LISTEN_STEMS")?.let { DesktopOnnxStemSeparator(StemModelManager(File(it))) }
            ?.takeIf { it.isAvailable }
        // En el PC el modelo ya está cargado cuando llega la mezcla: se carga antes de medir nada.
        separator?.separate(FloatArray(44_100 * 2 * 4), 44_100, null, 120_000L)
        val tsv = File(out, "mezclas.tsv")
        if (!tsv.exists()) tsv.writeText("archivo\tversion\tmodo\tA\tB\testilo\tA_sale_ms\tB_entra_ms\tdur_ms\tstems\tstems_ms\tmotivo\n")

        fun metrics(id: String): AudioMetrics = checkNotNull(AudioMetrics.fromJson(JSONObject(File(analysisDir, "$id.json").readText()))) { "análisis ilegible: $id" }
        fun audio(id: String): File = listOf("audio", "webm", "m4a").map { File(audioDir, "$id.$it") }.first { it.isFile }
        fun gain(m: AudioMetrics): Float {
            // Como `gainForTrack` del PC sin la sonoridad de YouTube: baja a -14 LUFS lo que suene más fuerte.
            val lufs = m.integratedLufs.takeIf { it.isFinite() && it > -14.0 } ?: return 1f
            return 10.0.pow(-(lufs + 14.0) / 20.0).toFloat().coerceIn(0.25f, 1f)
        }

        for ((a, b) in pairs) {
            val ma = metrics(a)
            val mb = metrics(b)
            val la = (store.cached(a) as? Lyrics.Synced)?.shifted(store.offsetMs(a))
            val lb = (store.cached(b) as? Lyrics.Synced)?.shifted(store.offsetMs(b))
            for (mode in modes) {
                val (djMode, isDj) = when (mode) {
                    "club" -> DjMode.Club to true
                    "lista" -> DjMode.Normal to false
                    else -> DjMode.Normal to true
                }
                val plan = DjTransitionPlanner.plan(
                    outgoingDurationMs = ma.durationMs,
                    configuredFadeMs = if (djMode == DjMode.Club) 14_000L else 10_000L,
                    outgoingAudio = ma,
                    incomingAudio = mb,
                    outgoingVocals = la?.let { SongSections.of(it.lines) }.orEmpty(),
                    incomingVocals = lb?.let { SongSections.of(it.lines) }.orEmpty(),
                    autoLength = true,
                    incomingDurationMs = mb.durationMs,
                    outgoingLyrics = la,
                    incomingLyrics = lb,
                    djMode = djMode,
                    isDjSession = isDj,
                    incomingFromStart = false,
                    // Modo de stems por defecto del PC: solo en sesiones del DJ.
                    stemsAvailable = isDj && separator != null,
                    // `OTO_LISTEN_LONG_CLUB=<ms>`: DJ Club largo desde ese punto de A (0 = sus stems llegan siempre; en
                    // la app depende de lo que tarden, ver `StemTiming.longClubFromMs`). Sin la variable, apagado.
                    longClubFromMs = env("OTO_LISTEN_LONG_CLUB")?.toLongOrNull() ?: Long.MAX_VALUE,
                )
                val name = "${label}_${mode}_${a}_$b${solo?.let { "_solo$it" }.orEmpty()}.wav"
                val raw = plan.bridgeSpec
                if (raw == null) {
                    tsv.appendText("$name\t$label\t$mode\t$a\t$b\t${plan.style}\t\t\t${plan.fadeDurationMs}\tno\t0\tsin puente\n")
                    println("$name: sin puente (${plan.style})")
                    continue
                }
                // `OTO_LISTEN_DROPGAP_BEATS`: hueco del corte en drop en pulsos (el pickup es ~1 pulso), para comparar variantes.
                val dropGap = env("OTO_LISTEN_DROPGAP_BEATS")?.toDoubleOrNull()
                // El pre-roll se acorta por su principio: acortarlo sin mover `preRollStartMs` dejaba un salto de 1 s en A
                // justo al empezar el cruce en todas las mezclas de las escuchas (el «desfase al entrar en mezclando» que
                // Iago oía en todas; en la app, inicio y duración van juntos y no pasa).
                val preRoll = min(raw.preRollMs, ROLL_MS)
                val spec = raw.copy(
                    preRollMs = preRoll,
                    preRollStartMs = raw.preRollStartMs + (raw.preRollMs - preRoll),
                    postRollMs = min(raw.postRollMs, ROLL_MS),
                ).let { sp ->
                    if (dropGap != null && sp.style == io.github.iaguito22.oto.dj.DjBridgeStyle.EnergyDropCut) {
                        val gap = (dropGap * sp.pickupMs).roundToLong().coerceAtLeast(160L)
                        sp.copy(silenceMs = gap, transitionDurationMs = sp.pickupMs + gap + 750L)
                    } else sp
                }.let { sp ->
                    // `OTO_LISTEN_SIN_LETRA`: el relevo de voces sin las pistas de la letra (para compararlo con ellas).
                    if (env("OTO_LISTEN_SIN_LETRA") != null) sp.copy(vocalLinesAMs = emptyList(), vocalLinesBMs = emptyList(), verseStartsBMs = emptyList()) else sp
                }
                // `OTO_LISTEN_PC_HOY`: cómo suena hoy en el PC un «Enlace al final» sin puente armado (el respaldo de
                // `DesktopPlayerConnection`: fundido de potencia constante en la ventana de `DjCrossfadeFallback` al final de
                // A, como mucho hasta 240 ms antes de su final, con B desde 0:00). Solo para esos planes.
                if (env("OTO_LISTEN_PC_HOY") != null) {
                    if (spec.style != io.github.iaguito22.oto.dj.DjBridgeStyle.OutroTail) continue
                    val durA = ma.durationMs
                    val window = io.github.iaguito22.oto.dj.DjCrossfadeFallback.window(
                        durA, durA, 3_000L, la?.let { SongSections.of(it.lines) }.orEmpty(),
                    ) ?: continue
                    val fadeMs = min(window.durationMs, durA - window.startMs - 240L).coerceAtLeast(250L)
                    val aFrom = (window.startMs - ROLL_MS).coerceAtLeast(0L)
                    val sA = DesktopSliceDecoder.decodeWindow(audio(a), aFrom, durA)!!
                    val sB = DesktopSliceDecoder.decodeWindow(audio(b), 0L, fadeMs + ROLL_MS + 4_000L)!!
                    val sr = sA.sampleRate
                    val pre = ((window.startMs - aFrom) * sr / 1_000L).toInt()
                    val fade = (fadeMs * sr / 1_000L).toInt().coerceAtLeast(1)
                    val total = pre + sB.stereoPcm.size / 2
                    val gA = gain(ma)
                    val gB = gain(mb)
                    val pcm = FloatArray(total * 2)
                    for (i in 0 until total) for (c in 0..1) {
                        val aS = sA.stereoPcm.getOrElse(i * 2 + c) { 0f } * gA
                        val bS = if (i >= pre) sB.stereoPcm[(i - pre) * 2 + c] * gB else 0f
                        val angle = ((i - pre).toFloat() / fade).coerceIn(0f, 1f) * (Math.PI.toFloat() / 2f)
                        pcm[i * 2 + c] = when {
                            i < pre -> aS
                            i < pre + fade -> aS * kotlin.math.cos(angle) + bS * kotlin.math.sin(angle)
                            else -> bS
                        }
                    }
                    writeWav16(File(out, name), pcm, sr)
                    tsv.appendText("$name\t$label\t$mode\t$a\t$b\tOutroTail\t${window.startMs}\t0\t$fadeMs\tno\t0\tPC hoy: fundido de respaldo y B desde 0\n")
                    println("$name: PC hoy, fundido de $fadeMs ms a ${window.startMs} (A dura $durA)")
                    continue
                }
                if (planOnly) {
                    // Trozos de inferencia que pide cada versión de las ventanas de stems (sin decodificar ni separar).
                    val rB = if (spec.bpmA > 20.0 && spec.bpmB > 20.0) DjTempoMatch.clampRatio(spec.tempoMatchRatio) else 1.0
                    val rA = if (spec.bpmA > 20.0 && DjTempoMatch.isStretched(spec.outgoingTempoRatio)) DjTempoMatch.clampRatio(spec.outgoingTempoRatio) else 1.0
                    val oldA = max(spec.cueOutEndMs, spec.cueOutStartMs + (spec.transitionDurationMs * rA).roundToLong()) - spec.cueOutStartMs + 1_300L
                    val oldB = (spec.transitionDurationMs * rB).roundToLong() + DjTempoMatch.renderedGlideMs(spec.bpmA * rA, rB) + 1_200L + 500L + 1_300L
                    val (wA, wB) = DjBridgeRenderer.transitionStemWindows(spec)
                    val newA = wA.last - wA.first
                    val newB = wB?.let { it.last - it.first } ?: 0L
                    val chunks = { ms: Long -> io.github.iaguito22.oto.dj.stems.StemTiming.chunksFor(ms) }
                    println("TROZOS\t$mode\t$a\t$b\t${spec.style}\t${DjBridgeRenderer.wantsStems(spec)}\tantes A ${chunks(oldA)} B ${chunks(oldB)} (${oldA}/${oldB} ms)\tahora A ${chunks(newA)} B ${chunks(newB)} (${newA}/${newB} ms)" +
                        "\tbucle ${spec.introLoopAtBMs}/${spec.introLoopCellMs} (entra ${spec.entryInMs}, versos B ${spec.vocalLinesBMs.take(3)}, «1» de B ${mb.downbeats.size}) · ${spec.tempoNote}")
                    // Clímax de A (los mismos que ve el planificador) y la ventana del cruce, para ver qué cruces cortan un drop.
                    val structA = io.github.iaguito22.oto.dj.SongStructure.analyze(ma, la?.let { SongSections.of(it.lines) }.orEmpty())
                    println("CLIMAX\t$mode\t$a\t$b\t${spec.style}\t${spec.cueOutStartMs}\t${spec.cueOutEndMs}\t${ma.durationMs}\t${structA.climaxRanges.joinToString(";") { "${it.first}-${it.last}" }}" +
                        "\t${structA.buildupDrops.joinToString(";") { "${it.dropStartMs}:${"%.2f".format(it.strength)}" }}\t${spec.stemRole}\t${spec.bassSwapFrac}" +
                        "\t${io.github.iaguito22.oto.dj.SongStructure.analyze(mb, lb?.let { SongSections.of(it.lines) }.orEmpty()).buildupDrops.joinToString(";") { "${it.buildupStartMs}-${it.dropStartMs}:${"%.2f".format(it.strength)}" }}\t${spec.entryInMs}\t${spec.transitionDurationMs}")
                    continue
                }
                // `OTO_LISTEN_WORKER`: el Club largo como en el PC, en el proceso aparte (`LongBridgeWorker`, 1,5 GB).
                if (env("OTO_LISTEN_WORKER") != null && io.github.iaguito22.oto.dj.DjBridgePlanner.isLongClub(spec)) {
                    var why = ""
                    val job = LongBridgeJob(
                        spec = spec, outFile = audio(a), inFile = audio(b), outgoingDurMs = ma.durationMs, inDurMs = mb.durationMs,
                        gainA = gain(ma), gainB = gain(mb), cacheKeyBase = "${label}_${mode}_${a}_${b}",
                        stemsDir = File(env("OTO_LISTEN_STEMS") ?: "sin-stems"), budgetMs = stemsTimeoutMs,
                        stems = separator != null,
                    )
                    val far = LongBridgeWorker.render(job, File(out, "aparte")) { why = it }
                    if (far == null) {
                        println("$name: el proceso aparte falló: $why")
                        continue
                    }
                    far.bridge.writeWavPcm16(File(out, name))
                    tsv.appendText(
                        "$name\t$label\t$mode\t$a\t$b\t${spec.style.name}\t${spec.cueOutStartMs}\t${spec.entryInMs}\t${spec.transitionDurationMs}\t" +
                            "aparte\t${far.stemsMs}\t${spec.reason.replace('\t', ' ')}\n",
                    )
                    println("$name: ${spec.style} ${spec.transitionDurationMs} ms aparte en ${far.totalMs} ms (stems ${far.stemsMs} ms, " +
                        "${far.msPerChunk ?: "?"} ms/trozo, máximo ${far.maxHeapMb} MB) · render: ${far.bridge.note}")
                    continue
                }
                // Mismas ventanas que `DesktopPlayerConnection.launchArmedBridge`.
                val aCross = max(spec.transitionDurationMs, (spec.transitionDurationMs * spec.outgoingTempoRatio).roundToLong())
                val aFrom = minOf(spec.preRollStartMs - 600L, if (spec.loopCellStartMs >= 0L) spec.loopCellStartMs - 600L else spec.preRollStartMs)
                    .coerceAtLeast(0L)
                val aTo = (maxOf(spec.cueOutEndMs, spec.cueOutStartMs + aCross, if (spec.loopCellStartMs >= 0L) spec.loopCellStartMs + spec.loopCellMs else 0L) +
                    spec.brakeDurationMs + 1_600L).coerceAtMost(ma.durationMs)
                val bCross = (spec.transitionDurationMs * spec.tempoMatchRatio).roundToLong()
                val bFrom = (min(spec.entryInMs, spec.lyricLoop?.inPhraseStartMs ?: spec.entryInMs) - 3_200L).coerceAtLeast(0L)
                val bGlide = DjTempoMatch.returnGlideSourceMs(spec.bpmA * spec.outgoingTempoRatio, spec.tempoMatchRatio)
                val bTo = max(spec.dryBResumeMs + 3_500L, spec.entryInMs + bCross + bGlide + spec.postRollMs + 4_500L).coerceAtMost(mb.durationMs)
                val sliceA = DesktopSliceDecoder.decodeWindow(audio(a), aFrom, aTo)!!
                val sliceB = DesktopSliceDecoder.decodeWindow(audio(b), bFrom, bTo)!!
                var stems: Pair<SeparatedStems?, SeparatedStems?> = null to null
                var stemMs = 0L
                // Como la app desde el 12/12 (el cuadre de beats también pide stems); contra jars viejos, `useStems`.
                val wantsStems = runCatching { DjBridgeRenderer.wantsStems(spec) }.getOrElse { spec.useStems }
                if (wantsStems && separator != null) {
                    val t0 = System.nanoTime()
                    stems = DjBridgeRenderer.separateTransitionStems(
                        spec = spec, sliceA = sliceA.stereoPcm, sliceAOriginMs = sliceA.originMs,
                        sliceB = sliceB.stereoPcm, sliceBOriginMs = sliceB.originMs, sampleRate = sliceA.sampleRate,
                        separator = separator, cacheKeyBase = "${label}_${mode}_${a}_${b}", timeoutMs = stemsTimeoutMs,
                    )
                    stemMs = (System.nanoTime() - t0) / 1_000_000L
                }
                if (solo == "vozA" || solo == "vozB") {
                    // Solo la voz de una canción (stems sin instrumental): para medir el relevo de voces del cruce.
                    fun voiceOnly(s: SeparatedStems?) = s?.copy(instrumental = FloatArray(s.instrumental.size))
                    stems = voiceOnly(stems.first) to voiceOnly(stems.second)
                }
                // Solo voz: la otra canción a −80 dB, no a 0, para que el relevo (que normaliza cada voz a su pico) decida
                // igual que en la mezcla completa.
                fun mute(off: Boolean, quiet: Boolean) = if (off) 0f else if (quiet) 1e-4f else 1f
                val rendered = DjBridgeRenderer.renderSliceBridge(
                    spec = spec, sliceA = sliceA.stereoPcm, sliceAOriginMs = sliceA.originMs,
                    sliceB = sliceB.stereoPcm, sliceBOriginMs = sliceB.originMs,
                    gainA = gain(ma) * mute(solo == "b", solo == "vozB"), gainB = gain(mb) * mute(solo == "a", solo == "vozA"),
                    stemsA = stems.first, stemsB = stems.second,
                )
                rendered.writeWavPcm16(File(out, name))
                val usedStems = stems.first != null || stems.second != null
                tsv.appendText(
                    "$name\t$label\t$mode\t$a\t$b\t${spec.style.name}\t${spec.cueOutStartMs}\t${spec.entryInMs}\t${spec.transitionDurationMs}\t" +
                        "${if (usedStems) "sí" else if (wantsStems && separator != null) "pedidos, no salieron" else "no"}\t$stemMs\t${spec.reason.replace('\t', ' ')}\n",
                )
                println("$name: ${spec.style} A ${spec.cueOutStartMs} B ${spec.entryInMs} ${spec.transitionDurationMs} ms stems=$usedStems ($stemMs ms) fase ${"%.1f".format(rendered.spec.kickShiftMs)} ms" +
                    " bucle ${spec.introLoopAtBMs}/${spec.introLoopCellMs} (versos B ${spec.vocalLinesBMs.size}, «1» de B ${mb.downbeats.size}) · ${spec.tempoNote} · render: ${rendered.note}")
            }
        }
        separator?.close()
    }
}

/** WAV PCM de 16 bits estéreo, para las mezclas que no salen de un puente (`OTO_LISTEN_PC_HOY`). */
internal fun writeWav16(file: File, pcm: FloatArray, sr: Int) {
    val data = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    data.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16)
        .putShort(1).putShort(2).putInt(sr).putInt(sr * 4).putShort(4).putShort(16)
        .put("data".toByteArray()).putInt(pcm.size * 2)
    for (v in pcm) data.putShort((v.coerceIn(-1f, 1f) * 32_767f).toInt().toShort())
    file.writeBytes(data.array())
}

/** Lanza [BlindMixBench] con el código actual cuando `OTO_LISTEN_PAIRS` está definido; si no, no hace nada. */
class BlindMixBenchTest {
    @Test
    fun render() {
        assumeTrue(System.getenv("OTO_LISTEN_PAIRS") != null)
        BlindMixBench.main(emptyArray())
    }
}
