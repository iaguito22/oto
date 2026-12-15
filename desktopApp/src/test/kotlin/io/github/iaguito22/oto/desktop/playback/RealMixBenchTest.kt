package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.AdhdPlanner
import io.github.iaguito22.oto.dj.AdhdSegment
import io.github.iaguito22.oto.dj.AudioAnalysisCache
import io.github.iaguito22.oto.dj.AudioMetrics
import io.github.iaguito22.oto.dj.DjBridgePlanner
import io.github.iaguito22.oto.dj.DjBridgeRenderer
import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.DjHarmonic
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjMood
import io.github.iaguito22.oto.dj.DjTempoMatch
import io.github.iaguito22.oto.dj.RenderedDjBridge
import io.github.iaguito22.oto.dj.SongSection
import io.github.iaguito22.oto.dj.SongSections
import io.github.iaguito22.oto.dj.StemTransitionRole
import io.github.iaguito22.oto.dj.Track
import io.github.iaguito22.oto.dj.VibeCompatibility
import io.github.iaguito22.oto.dj.adhdSegment
import io.github.iaguito22.oto.dj.stems.SeparatedStems
import io.github.iaguito22.oto.dj.stems.StemModelManager
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Banco de audio real para generar muestras WAV escuchables con canciones en caché y ONNX Runtime real.
 * No hace nada en CI ni en check habitual: solo corre cuando `OTO_BENCH_AUDIO` y `OTO_BENCH_OUT` están definidos.
 */
class RealMixBenchTest {
    @Test
    fun renderRealAudioAndOnnxStemsWavs() = runBlocking {
        val audioDir = System.getenv("OTO_BENCH_AUDIO")?.let(::File)?.takeIf { it.isDirectory }
        val outDir = System.getenv("OTO_BENCH_OUT")?.let(::File)
        assumeTrue(audioDir != null && outDir != null && DesktopTools.find("ffmpeg") != null)
        outDir!!.mkdirs()

        val cacheFile = System.getenv("OTO_BENCH_CACHE")?.let(::File)
        val cache = cacheFile?.takeIf { it.isFile }?.let { AudioAnalysisCache(it) }
        val lyricsStore = System.getenv("OTO_BENCH_LYRICS")?.let(::File)?.takeIf { it.isDirectory }?.let { LyricsStore(it) }
        val modelsDir = System.getenv("OTO_BENCH_MODELS")?.let(::File)
        val stemManager = modelsDir?.let { StemModelManager(it) }
        val separator = if (stemManager?.isInstalled == true) DesktopOnnxStemSeparator(stemManager) else null

        val files = audioDir!!.listFiles { f -> f.isFile && (f.extension == "webm" || f.extension == "m4a" || f.extension == "wav") }
            ?.sortedBy { it.name }.orEmpty()
        assertTrue("Se necesitan al menos 4 canciones reales en $audioDir", files.size >= 4)

        data class SampleTrack(
            val id: String,
            val file: File,
            val metrics: AudioMetrics,
            val lyrics: Lyrics.Synced?,
        )

        val tracks = files.mapNotNull { f ->
            val id = f.nameWithoutExtension
            val m = cache?.get(id) ?: return@mapNotNull null
            if (m.durationMs < 90_000L) return@mapNotNull null
            val lyr = lyricsStore?.cached(id) as? Lyrics.Synced
            SampleTrack(id, f, m, lyr)
        }
        assertTrue("Se necesitan métricas en caché para las pistas de $audioDir", tracks.size >= 4)

        // Seleccionar parejas reales bien calibradas para lucir cada estilo.
        val allPairs = buildList {
            for (i in tracks.indices) {
                for (j in tracks.indices) {
                    if (i == j) continue
                    val a = tracks[i]
                    val b = tracks[j]
                    val rel = DjHarmonic.bpmRelation(a.metrics.bpm ?: 0.0, b.metrics.bpm ?: 0.0)
                    val harm = DjHarmonic.harmonicCompatibility(a.metrics, b.metrics)
                    add(Triple(a, b, rel to harm))
                }
            }
        }
        val beatPair = allPairs.filter { it.third.first.relDiffPct in 1.5..9.5 && it.third.second >= 0.65 }
            .maxByOrNull { it.third.second } ?: allPairs.first()
        val farTempoPair = allPairs.maxByOrNull { it.third.first.relDiffPct } ?: allPairs.last()
        val energeticPair = allPairs.sortedByDescending {
            (it.first.metrics.beatStrength + it.second.metrics.beatStrength) * 0.5 + it.third.second * 0.4
        }.first()
        val vocalPair = allPairs.firstOrNull { (it.first.lyrics?.lines?.size ?: 0) > 8 && (it.second.lyrics?.lines?.size ?: 0) > 8 && it.third.first.relDiffPct <= 11.0 }
            ?: beatPair

        val readme = StringBuilder()
        readme.appendLine("Muestras reales Mezcla Inteligente v3 — Oto")
        readme.appendLine("Pistas disponibles en caché: ${tracks.size}, modelo ONNX listo: ${separator?.isAvailable == true}")
        readme.appendLine()

        suspend fun renderCase(
            filename: String,
            a: SampleTrack,
            b: SampleTrack,
            specInput: DjBridgeSpec,
            withStems: Boolean = false,
        ) {
            val outDur = a.metrics.durationMs
            val inDur = b.metrics.durationMs
            val spec = specInput.copy(
                preRollMs = min(specInput.preRollMs, 5_000L),
                postRollMs = min(specInput.postRollMs, 5_000L),
            )
            val aCross = max(spec.transitionDurationMs, (spec.transitionDurationMs * spec.outgoingTempoRatio).roundToLong())
            val aFrom = minOf(
                spec.preRollStartMs - 600L,
                if (spec.loopCellStartMs >= 0L) spec.loopCellStartMs - 600L else spec.preRollStartMs,
            ).coerceAtLeast(0L)
            val aTo = (maxOf(
                spec.cueOutEndMs,
                spec.cueOutStartMs + aCross,
                if (spec.loopCellStartMs >= 0L) spec.loopCellStartMs + spec.loopCellMs else 0L,
            ) + spec.brakeDurationMs + 1_600L).coerceAtMost(outDur)

            val bCross = (spec.transitionDurationMs * spec.tempoMatchRatio).roundToLong()
            val bFrom = (min(spec.entryInMs, spec.lyricLoop?.inPhraseStartMs ?: spec.entryInMs) - 3_200L).coerceAtLeast(0L)
            val bTo = (max(spec.dryBResumeMs + 3_500L, spec.entryInMs + bCross + spec.postRollMs + 4_500L)).coerceAtMost(inDur)

            val sliceA = DesktopSliceDecoder.decodeWindow(a.file, aFrom, aTo)!!
            val sliceB = DesktopSliceDecoder.decodeWindow(b.file, bFrom, bTo)!!

            var stemsA: SeparatedStems? = null
            var stemsB: SeparatedStems? = null
            var stemTimeMs = 0L
            if (withStems && separator != null) {
                val t0 = System.nanoTime()
                stemsA = separator.separate(sliceA.stereoPcm, sliceA.sampleRate, "${filename}_A", timeoutMs = 45_000L)
                stemsB = separator.separate(sliceB.stereoPcm, sliceB.sampleRate, "${filename}_B", timeoutMs = 45_000L)
                stemTimeMs = (System.nanoTime() - t0) / 1_000_000L
            }

            val rendered = DjBridgeRenderer.renderSliceBridge(
                spec = spec,
                sliceA = sliceA.stereoPcm,
                sliceAOriginMs = sliceA.originMs,
                sliceB = sliceB.stereoPcm,
                sliceBOriginMs = sliceB.originMs,
                gainA = 0.85f,
                gainB = 0.85f,
                stemsA = stemsA,
                stemsB = stemsB,
            )
            var peak = 0f
            var energy = 0.0
            for (i in 0 until rendered.totalFrames * 2) {
                val v = rendered.stereoPcm[i]
                assertTrue("$filename sample not finite at $i", v.isFinite())
                val av = abs(v)
                if (av > peak) peak = av
                energy += v * v
            }
            val rms = sqrt(energy / max(1, rendered.totalFrames * 2))
            assertTrue("$filename RMS unexpectedly silent ($rms)", rms > 0.004)
            assertTrue("$filename hard clipped (peak=$peak)", peak <= 1.01f)

            val wavOut = File(outDir, filename)
            rendered.writeWavPcm16(wavOut)
            val line = "$filename | ${a.id} (${a.metrics.bpm?.toInt()} BPM ${a.metrics.camelot}) -> ${b.id} (${b.metrics.bpm?.toInt()} BPM ${b.metrics.camelot}) | style=${spec.style.id} dur=${rendered.totalMs}ms switch=${rendered.audibleSwitchMs}ms peak=${"%.3f".format(peak)} stems=${stemsA != null && stemsB != null} (${stemTimeMs}ms) | ${spec.reason}"
            println(line)
            readme.appendLine(line)
        }

        // 1. BeatMatchLongMix con tempo dual
        run {
            val (a, b, _) = beatPair
            val plan = DjBridgePlanner.plan(
                a.metrics.durationMs, b.metrics.durationMs, 14_000L,
                a.metrics, b.metrics, a.lyrics, b.lyrics,
                djMode = DjMode.Club, isDjSession = true, autoLength = true, incomingFromStart = false,
            )
            renderCase("01_beat_match_dual_tempo.wav", a, b, plan.copy(style = DjBridgeStyle.BeatMatchLongMix))
        }

        // 2. OutroLoopMix
        run {
            val (a, b, _) = energeticPair
            val beatA = 60_000.0 / (a.metrics.bpm ?: 124.0)
            val barMs = (beatA * 4.0).roundToLong().coerceIn(1_600L, 3_600L)
            val loopStart = (a.metrics.durationMs - 26_000L).coerceAtLeast(30_000L)
            val cueStart = loopStart + barMs
            val dur = barMs * 3L
            val dual = DjTempoMatch.planDualTempo(a.metrics.bpm ?: 124.0, b.metrics.bpm ?: 124.0, 0.1, 0.1)
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.OutroLoopMix,
                preRollStartMs = (loopStart - 5_000L).coerceAtLeast(0L),
                cueOutStartMs = cueStart,
                cueOutEndMs = cueStart + dur,
                entryInMs = 18_000L,
                transitionDurationMs = dur,
                dryBResumeMs = 18_000L + dur + 6_000L,
                preRollMs = 5_000L,
                postRollMs = 5_000L,
                tempoMatchRatio = dual?.ratioB ?: 1.0,
                outgoingTempoRatio = dual?.ratioA ?: 1.0,
                loopCellStartMs = loopStart,
                loopCellMs = barMs,
                bpmA = a.metrics.bpm ?: 124.0,
                bpmB = b.metrics.bpm ?: 124.0,
                bassSwapFrac = 0.52f,
                cutoffStartHz = 42f,
                cutoffEndHz = 280f,
                echoDelayMs = beatA,
                reverbRoom = 0.22f,
                incomingGainMatch = 1f,
                beatAligned = true,
                reason = "Bucle de 1 compás sobre groovings reales",
            )
            renderCase("02_outro_loop_mix.wav", a, b, spec)
        }

        // 3. DropSwap
        run {
            val (a, b, _) = energeticPair
            val beatA = 60_000.0 / (a.metrics.bpm ?: 124.0)
            val cueStart = (a.metrics.durationMs - 24_000L).coerceAtLeast(30_000L)
            val pickup = (beatA * 4.0).roundToLong().coerceIn(1_600L, 2_800L)
            val dur = 6_500L
            val dual = DjTempoMatch.planDualTempo(a.metrics.bpm ?: 124.0, b.metrics.bpm ?: 124.0, 0.2, 0.2)
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.DropSwap,
                preRollStartMs = (cueStart - 5_000L).coerceAtLeast(0L),
                cueOutStartMs = cueStart,
                cueOutEndMs = cueStart + dur,
                entryInMs = 24_000L,
                transitionDurationMs = dur,
                dryBResumeMs = 24_000L + dur + 6_000L,
                preRollMs = 5_000L,
                postRollMs = 5_000L,
                tempoMatchRatio = dual?.ratioB ?: 1.0,
                outgoingTempoRatio = dual?.ratioA ?: 1.0,
                pickupMs = pickup,
                bpmA = a.metrics.bpm ?: 124.0,
                bpmB = b.metrics.bpm ?: 124.0,
                bassSwapFrac = 0.52f,
                cutoffStartHz = 42f,
                cutoffEndHz = 360f,
                echoDelayMs = beatA,
                reverbRoom = 0.24f,
                incomingGainMatch = 1f,
                beatAligned = true,
                reason = "Swap de graves en caída de drop",
            )
            renderCase("03_drop_swap.wav", a, b, spec)
        }

        // 4. FilterEcho
        run {
            val (a, b, _) = farTempoPair
            val plan = DjBridgePlanner.plan(
                a.metrics.durationMs, b.metrics.durationMs, 8_000L,
                a.metrics, b.metrics, a.lyrics, b.lyrics,
                djMode = DjMode.Normal, isDjSession = true, autoLength = true, incomingFromStart = false,
            )
            val beatA = 60_000.0 / (a.metrics.bpm ?: 120.0)
            val spec = plan.copy(
                style = DjBridgeStyle.FilterEcho,
                cutoffStartHz = 44f,
                cutoffEndHz = 2100f,
                echoDelayMs = beatA.coerceIn(380.0, 720.0),
                reason = "Filtro SVF ZDF + eco sincronizado",
            )
            renderCase("04_filter_echo.wav", a, b, spec)
        }

        // 5. WashOutFade
        run {
            val (a, b, _) = farTempoPair
            val cueStart = (a.metrics.durationMs - 22_000L).coerceAtLeast(30_000L)
            val dur = 6_800L
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.WashOutFade,
                preRollStartMs = (cueStart - 5_000L).coerceAtLeast(0L),
                cueOutStartMs = cueStart,
                cueOutEndMs = cueStart + dur,
                entryInMs = 12_000L,
                transitionDurationMs = dur,
                dryBResumeMs = 12_000L + dur + 6_000L,
                preRollMs = 5_000L,
                postRollMs = 5_000L,
                tempoMatchRatio = 1.0,
                bpmA = a.metrics.bpm ?: 110.0,
                bpmB = b.metrics.bpm ?: 130.0,
                bassSwapFrac = 0.52f,
                cutoffStartHz = 44f,
                cutoffEndHz = 1800f,
                echoDelayMs = 460.0,
                reverbRoom = 0.64f,
                incomingGainMatch = 1f,
                reason = "Disolución atmosférica para tempos lejanos",
            )
            renderCase("05_wash_out_fade.wav", a, b, spec)
        }

        // 6. BrakeCut
        run {
            val (a, b, _) = energeticPair
            val cueStart = (a.metrics.durationMs - 20_000L).coerceAtLeast(25_000L)
            val brakeMs = 680L
            val silMs = 140L
            val dur = brakeMs + silMs + 280L
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.BrakeCut,
                preRollStartMs = (cueStart - 5_000L).coerceAtLeast(0L),
                cueOutStartMs = cueStart,
                cueOutEndMs = cueStart + brakeMs,
                entryInMs = 20_000L,
                transitionDurationMs = dur,
                dryBResumeMs = 20_000L + 5_500L,
                preRollMs = 5_000L,
                postRollMs = 5_000L,
                tempoMatchRatio = 1.0,
                pickupMs = brakeMs,
                silenceMs = silMs,
                brakeDurationMs = brakeMs,
                bpmA = a.metrics.bpm ?: 124.0,
                bpmB = b.metrics.bpm ?: 124.0,
                bassSwapFrac = 0.50f,
                cutoffStartHz = 40f,
                cutoffEndHz = 40f,
                echoDelayMs = 480.0,
                reverbRoom = 0.30f,
                incomingGainMatch = 1f,
                reason = "Frenazo de vinilo al impacto",
            )
            renderCase("06_brake_cut.wav", a, b, spec)
        }

        // 7. Secuencia DJ ADHD (~50 s) planificada naturalmente
        run {
            val (a, b, _) = beatPair
            val secA = a.lyrics?.let { SongSections.of(it.lines) }.orEmpty()
            val secB = b.lyrics?.let { SongSections.of(it.lines) }.orEmpty()
            val segA = Track(a.id, a.id, listOf("x"), seconds = (a.metrics.durationMs / 1000).toInt())
                .adhdSegment(a.metrics.durationMs, AdhdPlanner.DEFAULT_MIX_MS, DjMood.Auto, secA, a.metrics)
            val segB = Track(b.id, b.id, listOf("x"), seconds = (b.metrics.durationMs / 1000).toInt())
                .adhdSegment(b.metrics.durationMs, AdhdPlanner.DEFAULT_MIX_MS, DjMood.Auto, secB, b.metrics)
            val plan = DjBridgePlanner.plan(
                a.metrics.durationMs, b.metrics.durationMs, AdhdPlanner.DEFAULT_MIX_MS,
                a.metrics, b.metrics, a.lyrics, b.lyrics,
                outgoingVocals = secA, incomingVocals = secB,
                outgoingAdhd = segA, incomingAdhd = segB,
                djMode = DjMode.Adhd, isDjSession = true, autoLength = true, incomingFromStart = false,
            )
            renderCase("07_dj_adhd_sequence.wav", a, b, plan)
        }

        // 8 & 9. VocalCarryover y ClubMashup con stems ONNX reales
        if (separator?.isAvailable == true) {
            val (a, b, _) = vocalPair
            val beatA = 60_000.0 / (a.metrics.bpm ?: 122.0)
            val cueStart = (a.metrics.durationMs / 2L).coerceAtLeast(35_000L)
            val dur = 8_000L
            val dual = DjTempoMatch.planDualTempo(a.metrics.bpm ?: 122.0, b.metrics.bpm ?: 122.0, 0.25, 0.25)
            val carrySpec = DjBridgeSpec(
                style = DjBridgeStyle.VocalCarryover,
                preRollStartMs = (cueStart - 5_000L).coerceAtLeast(0L),
                cueOutStartMs = cueStart,
                cueOutEndMs = cueStart + dur,
                entryInMs = 28_000L,
                transitionDurationMs = dur,
                dryBResumeMs = 28_000L + dur + 6_000L,
                preRollMs = 5_000L,
                postRollMs = 5_000L,
                tempoMatchRatio = dual?.ratioB ?: 1.0,
                outgoingTempoRatio = dual?.ratioA ?: 1.0,
                bpmA = a.metrics.bpm ?: 122.0,
                bpmB = b.metrics.bpm ?: 122.0,
                bassSwapFrac = 0.52f,
                cutoffStartHz = 42f,
                cutoffEndHz = 280f,
                echoDelayMs = beatA,
                reverbRoom = 0.22f,
                incomingGainMatch = 1f,
                beatAligned = true,
                useStems = true,
                stemRole = StemTransitionRole.CarryVocalsAOverB,
                reason = "Voz de A flotando sobre base B con MDX-Net real",
            )
            renderCase("08_vocal_carryover_onnx.wav", a, b, carrySpec, withStems = true)

            val mashSpec = carrySpec.copy(
                style = DjBridgeStyle.ClubMashup,
                transitionDurationMs = 10_000L,
                cueOutEndMs = cueStart + 10_000L,
                dryBResumeMs = 28_000L + 16_000L,
                stemRole = StemTransitionRole.MashupVocalsAOnB,
                reason = "Mashup vocal A + beat B con MDX-Net real",
            )
            renderCase("09_club_mashup_onnx.wav", a, b, mashSpec, withStems = true)
        }

        separator?.close()
        File(outDir, "README.txt").writeText(readme.toString())
        println("Banco WAV completado en ${outDir.absolutePath}")
    }

    /**
     * Prototipo B: selección de parejas por VibeCompatibility + beatmatch/loop/drop limpios sin cortes ni bombeo,
     * usando el planificador real (nunca timestamps a ciegas sobre voces o intros mudas).
     * Solo corre con `OTO_PROTO_B_OUT` definido.
     */
    @Test
    fun renderPrototypeB() = runBlocking {
        val audioDir = System.getenv("OTO_BENCH_AUDIO")?.let(::File)?.takeIf { it.isDirectory }
        val outDir = System.getenv("OTO_PROTO_B_OUT")?.let(::File)
        assumeTrue(audioDir != null && outDir != null && DesktopTools.find("ffmpeg") != null)
        outDir!!.mkdirs()

        val cacheFile = System.getenv("OTO_BENCH_CACHE")?.let(::File)
        val cache = cacheFile?.takeIf { it.isFile }?.let { AudioAnalysisCache(it) }
        val lyricsStore = System.getenv("OTO_BENCH_LYRICS")?.let(::File)?.takeIf { it.isDirectory }?.let { LyricsStore(it) }

        data class SampleTrack(
            val id: String,
            val file: File,
            val metrics: AudioMetrics,
            val lyrics: Lyrics.Synced?,
            val sections: List<io.github.iaguito22.oto.dj.SongSection>,
        )

        val tracks = audioDir!!.listFiles { f -> f.isFile && (f.extension == "webm" || f.extension == "m4a" || f.extension == "wav") }
            ?.sortedBy { it.name }.orEmpty()
            .mapNotNull { f ->
                val id = f.nameWithoutExtension
                val m = cache?.get(id) ?: return@mapNotNull null
                if (m.durationMs < 90_000L) return@mapNotNull null
                val lyr = lyricsStore?.cached(id) as? Lyrics.Synced
                SampleTrack(id, f, m, lyr, lyr?.let { SongSections.of(it.lines) }.orEmpty())
            }
        assertTrue("Se necesitan al menos 4 pistas", tracks.size >= 4)

        data class RankedPair(
            val a: SampleTrack,
            val b: SampleTrack,
            val vibe: VibeCompatibility.Match,
            val rel: DjHarmonic.BpmRelation,
            val harm: Double,
        )

        val ranked = buildList {
            for (i in tracks.indices) {
                for (j in tracks.indices) {
                    if (i == j) continue
                    val a = tracks[i]
                    val b = tracks[j]
                    val vibe = VibeCompatibility.evaluate(a.metrics, b.metrics)
                    val rel = DjHarmonic.bpmRelation(a.metrics.bpm ?: 0.0, b.metrics.bpm ?: 0.0)
                    val harm = DjHarmonic.harmonicCompatibility(a.metrics, b.metrics)
                    add(RankedPair(a, b, vibe, rel, harm))
                }
            }
        }.sortedByDescending { p ->
            p.vibe.score * 2.2 + p.harm * 1.1 - (p.rel.relDiffPct / 25.0).coerceAtMost(1.2) +
                (if (p.a.lyrics != null && p.b.lyrics != null) 0.35 else 0.0)
        }

        val readme = StringBuilder()
        readme.appendLine("=== Prototipo B: Vibe + Cero Estribillos Pisados + DSP Limpio ===")
        readme.appendLine("Top 8 parejas más compatibles por VibeCompatibility + armonía + BPM:")
        ranked.take(8).forEach { p ->
            val line = "  ${p.a.id} (${p.a.metrics.bpm?.toInt()} BPM ${p.a.metrics.camelot}) -> ${p.b.id} (${p.b.metrics.bpm?.toInt()} BPM ${p.b.metrics.camelot}) | vibe=${"%.2f".format(p.vibe.score)} (ok=${p.vibe.isCompatible}) harm=${"%.2f".format(p.harm)} bpmDiff=${"%.1f".format(p.rel.relDiffPct)}%"
            println(line)
            readme.appendLine(line)
        }
        readme.appendLine()

        suspend fun renderOne(filename: String, a: SampleTrack, b: SampleTrack, specInput: DjBridgeSpec) {
            val outDur = a.metrics.durationMs
            val inDur = b.metrics.durationMs
            val spec = specInput.copy(
                preRollMs = min(specInput.preRollMs, 5_000L),
                postRollMs = min(specInput.postRollMs, 5_000L),
            )
            val aCross = max(spec.transitionDurationMs, (spec.transitionDurationMs * spec.outgoingTempoRatio).roundToLong())
            val aFrom = minOf(
                spec.preRollStartMs - 600L,
                if (spec.loopCellStartMs >= 0L) spec.loopCellStartMs - 600L else spec.preRollStartMs,
            ).coerceAtLeast(0L)
            val aTo = (maxOf(
                spec.cueOutEndMs,
                spec.cueOutStartMs + aCross,
                if (spec.loopCellStartMs >= 0L) spec.loopCellStartMs + spec.loopCellMs else 0L,
            ) + spec.brakeDurationMs + 1_600L).coerceAtMost(outDur)
            val bCross = (spec.transitionDurationMs * spec.tempoMatchRatio).roundToLong()
            val bGlide = DjTempoMatch.returnGlideSourceMs(spec.bpmA * spec.outgoingTempoRatio, spec.tempoMatchRatio)
            val bFrom = (spec.entryInMs - 3_200L).coerceAtLeast(0L)
            val bTo = (max(spec.dryBResumeMs + 3_500L, spec.entryInMs + bCross + bGlide + spec.postRollMs + 4_500L)).coerceAtMost(inDur)

            val sliceA = DesktopSliceDecoder.decodeWindow(a.file, aFrom, aTo)!!
            val sliceB = DesktopSliceDecoder.decodeWindow(b.file, bFrom, bTo)!!
            fun normGain(lufs: Double): Float = Math.pow(10.0, (-14.5 - lufs) / 20.0).toFloat().coerceIn(0.45f, 1.35f)
            val rendered = DjBridgeRenderer.renderSliceBridge(
                spec = spec,
                sliceA = sliceA.stereoPcm,
                sliceAOriginMs = sliceA.originMs,
                sliceB = sliceB.stereoPcm,
                sliceBOriginMs = sliceB.originMs,
                gainA = normGain(a.metrics.integratedLufs),
                gainB = normGain(b.metrics.integratedLufs),
            )
            var peak = 0f
            for (i in 0 until rendered.totalFrames * 2) {
                val v = rendered.stereoPcm[i]
                assertTrue("$filename non-finite at $i", v.isFinite())
                peak = max(peak, abs(v))
            }
            assertTrue("$filename clipped ($peak)", peak <= 1.01f)
            rendered.writeWavPcm16(File(outDir, filename))
            val vibe = VibeCompatibility.evaluate(a.metrics, b.metrics)
            val info = "$filename | ${a.id} -> ${b.id} | style=${spec.style.id} | vibe=${"%.2f".format(vibe.score)} | A=${spec.cueOutStartMs}..${spec.cueOutEndMs}ms B=${spec.entryInMs}ms | rA=${"%.3f".format(spec.outgoingTempoRatio)} rB=${"%.3f".format(spec.tempoMatchRatio)} | dur=${rendered.totalMs}ms peak=${"%.3f".format(peak)} | ${spec.reason}"
            println(info)
            readme.appendLine(info)
        }

        // B1: BeatMatchLongMix limpio (100% planificador real) sobre pareja compatible con groove claro en ambos lados
        val thriller = tracks.firstOrNull { it.id == "Z85lxckrtzg" }
        val letItHappen = tracks.firstOrNull { it.id == "NMRhx71bGo4" }
        val beatPairA = thriller ?: ranked.first { it.vibe.isCompatible }.a
        val beatPairB = letItHappen ?: ranked.first { it.vibe.isCompatible }.b
        run {
            val plan = DjBridgePlanner.plan(
                beatPairA.metrics.durationMs, beatPairB.metrics.durationMs, 12_000L,
                beatPairA.metrics, beatPairB.metrics, beatPairA.lyrics, beatPairB.lyrics,
                outgoingVocals = beatPairA.sections, incomingVocals = beatPairB.sections,
                djMode = DjMode.Club, isDjSession = true, autoLength = true, incomingFromStart = false,
            )
            renderOne("B1_beatmatch_clean.wav", beatPairA, beatPairB, plan)
        }

        // B2: OutroLoopMix ESTRICTAMENTE instrumental sobre compás sin voz + entrada con groove real (no intro muda)
        run {
            val a = letItHappen ?: beatPairA
            val b = thriller ?: beatPairB
            val beatA = 60_000.0 / (a.metrics.bpm ?: 120.0)
            val barMs = (beatA * 4.0).roundToLong().coerceIn(1_500L, 3_400L)
            val instBarA = a.metrics.bars
                .filter { bar ->
                    bar.startMs in (a.metrics.durationMs / 3)..(a.metrics.durationMs - barMs - 8_000L) &&
                        bar.drumEnergy >= 0.38 && bar.kickOnBeat >= 0.40 && bar.vocalRatio < 0.25 &&
                        !io.github.iaguito22.oto.dj.SongSections.overlapsChorus(bar.startMs, bar.startMs + barMs, a.sections) &&
                        (a.lyrics == null || (io.github.iaguito22.oto.dj.DjLyricMatcher.vocalOccupancyRatio(a.lyrics, bar.startMs - 250L, bar.startMs + barMs + 250L) ?: 0.0) <= 0.01)
                }
                .maxByOrNull { it.kickOnBeat + it.drumEnergy - it.vocalRatio }
            val grooveBarB = b.metrics.bars
                .filter { bar ->
                    bar.startMs in 4_000L..45_000L && bar.drumEnergy >= 0.40 && bar.kickOnBeat >= 0.50 &&
                        bar.lufs >= b.metrics.integratedLufs - 3.5 &&
                        b.sections.none { s -> s.isChorus && bar.startMs > s.startMs && bar.startMs < s.endMs } &&
                        (b.lyrics == null || !io.github.iaguito22.oto.dj.DjLyricMatcher.isMidVocal(b.lyrics, bar.startMs))
                }
                .firstOrNull()
            if (instBarA != null && grooveBarB != null) {
                val dual = DjTempoMatch.planDualTempo(a.metrics.bpm ?: 120.0, b.metrics.bpm ?: 120.0, 0.05, 0.15)
                val dur = barMs * 3L
                val spec = DjBridgeSpec(
                    style = DjBridgeStyle.OutroLoopMix,
                    preRollStartMs = (instBarA.startMs - 5_000L).coerceAtLeast(0L),
                    cueOutStartMs = instBarA.startMs,
                    cueOutEndMs = instBarA.startMs + barMs,
                    entryInMs = grooveBarB.startMs,
                    transitionDurationMs = dur,
                    dryBResumeMs = grooveBarB.startMs + dur + 6_000L,
                    preRollMs = 5_000L,
                    postRollMs = 5_000L,
                    tempoMatchRatio = dual?.ratioB ?: 1.0,
                    outgoingTempoRatio = dual?.ratioA ?: 1.0,
                    loopCellStartMs = instBarA.startMs,
                    loopCellMs = barMs,
                    bpmA = a.metrics.bpm ?: 120.0,
                    bpmB = b.metrics.bpm ?: 120.0,
                    bassSwapFrac = 0.50f,
                    cutoffStartHz = 40f,
                    cutoffEndHz = 280f,
                    echoDelayMs = beatA,
                    reverbRoom = 0.20f,
                    incomingGainMatch = 1f,
                    beatAligned = true,
                    reason = "Prototipo B: bucle 1 compás 100% instrumental -> groove real",
                )
                renderOne("B2_outro_loop_clean.wav", a, b, spec)
            }
        }

        // B3: DropSwap aterrizando en golpe real con energía (Thriller -> Let It Happen en su entrada de batería)
        run {
            val a = beatPairA
            val b = beatPairB
            val beatA = 60_000.0 / (a.metrics.bpm ?: 120.0)
            val pickup = (beatA * 4.0).roundToLong().coerceIn(1_600L, 2_800L)
            val instBarA = a.metrics.bars
                .filter { bar ->
                    bar.startMs in (a.metrics.durationMs / 2)..(a.metrics.durationMs - pickup - 8_000L) &&
                        bar.drumEnergy >= 0.36 && bar.kickOnBeat >= 0.40 &&
                        !io.github.iaguito22.oto.dj.SongSections.overlapsChorus(bar.startMs, bar.startMs + pickup, a.sections) &&
                        (a.lyrics == null || (io.github.iaguito22.oto.dj.DjLyricMatcher.vocalOccupancyRatio(a.lyrics, bar.startMs, bar.startMs + pickup) ?: 0.0) <= 0.05)
                }
                .maxByOrNull { it.kickOnBeat + it.drumEnergy }
            val dropBarB = b.metrics.bars
                .filter { bar ->
                    bar.startMs in 4_000L..28_000L && bar.drumEnergy >= 0.50 && bar.kickOnBeat >= 0.55 &&
                        bar.lufs >= b.metrics.integratedLufs - 3.0 &&
                        b.sections.none { s -> s.isChorus && bar.startMs > s.startMs && bar.startMs < s.endMs }
                }
                .firstOrNull()
            if (instBarA != null && dropBarB != null) {
                val dual = DjTempoMatch.planDualTempo(a.metrics.bpm ?: 120.0, b.metrics.bpm ?: 120.0, 0.1, 0.1)
                val dur = pickup + 2_200L
                val spec = DjBridgeSpec(
                    style = DjBridgeStyle.DropSwap,
                    preRollStartMs = (instBarA.startMs - 5_000L).coerceAtLeast(0L),
                    cueOutStartMs = instBarA.startMs,
                    cueOutEndMs = instBarA.startMs + pickup,
                    entryInMs = dropBarB.startMs,
                    transitionDurationMs = dur,
                    dryBResumeMs = dropBarB.startMs + 6_500L,
                    preRollMs = 5_000L,
                    postRollMs = 5_000L,
                    tempoMatchRatio = dual?.ratioB ?: 1.0,
                    outgoingTempoRatio = dual?.ratioA ?: 1.0,
                    pickupMs = pickup,
                    bpmA = a.metrics.bpm ?: 120.0,
                    bpmB = b.metrics.bpm ?: 120.0,
                    bassSwapFrac = 0.50f,
                    cutoffStartHz = 40f,
                    cutoffEndHz = 280f,
                    echoDelayMs = beatA,
                    reverbRoom = 0.24f,
                    incomingGainMatch = 1f,
                    beatAligned = true,
                    reason = "Prototipo B: DropSwap limpio aterrizando en groove real",
                )
                renderOne("B3_drop_swap_clean.wav", a, b, spec)
            }
        }

        // B4: Pareja española urbana (si están ambas) o segunda pareja automática en DJ Normal
        val urbanA = tracks.firstOrNull { it.id == "De7tGWrL9Sg" }
        val urbanB = tracks.firstOrNull { it.id == "HeGyN7ZXqNY" }
        val pair4A = urbanA ?: ranked.drop(2).first().a
        val pair4B = urbanB ?: ranked.drop(2).first().b
        run {
            val plan = DjBridgePlanner.plan(
                pair4A.metrics.durationMs, pair4B.metrics.durationMs, 9_000L,
                pair4A.metrics, pair4B.metrics, pair4A.lyrics, pair4B.lyrics,
                outgoingVocals = pair4A.sections, incomingVocals = pair4B.sections,
                djMode = DjMode.Normal, isDjSession = true, autoLength = true, incomingFromStart = false,
            )
            renderOne("B4_urban_auto.wav", pair4A, pair4B, plan)
        }

        File(outDir, "README.txt").writeText(readme.toString())
        println("Prototipo B completado en ${outDir.absolutePath}")
    }

    /**
     * Prototipo A: trucos creativos con stems ONNX reales (`UVR-MDX-NET-Inst_HQ_3.onnx`) sobre parejas compatibles:
     * A1: Acapella + Beat (MJ Thriller -> Tame Impala Let It Happen, 4 compases, mismo tono C# min)
     * A2: Mashup largo de 8 compases (MJ Thriller voz sobre groove Let It Happen -> entrada limpia de Kevin Parker)
     * A3: Mashup inverso / Instrumental Swap (voz de Let It Happen sobre beat funk de Thriller -> drop al beat de Let It Happen)
     * A4: Vocal Echo Throw (Bad Bunny Soy Peor -> Reggaetón con salto de BPM, sin cortar palabra ni entrar en tags hablados)
     * Solo corre con `OTO_PROTO_A_OUT` definido.
     */
    @Test
    fun renderPrototypeA() = runBlocking {
        val audioDir = System.getenv("OTO_BENCH_AUDIO")?.let(::File)?.takeIf { it.isDirectory }
        val outDir = System.getenv("OTO_PROTO_A_OUT")?.let(::File)
        val modelFile = System.getenv("OTO_BENCH_STEM_MODEL")?.let(::File)?.takeIf { it.isFile }
        assumeTrue(audioDir != null && outDir != null && modelFile != null && DesktopTools.find("ffmpeg") != null)
        outDir!!.mkdirs()

        val cacheFile = System.getenv("OTO_BENCH_CACHE")?.let(::File)
        val cache = cacheFile?.takeIf { it.isFile }?.let { AudioAnalysisCache(it) }
        val lyricsStore = System.getenv("OTO_BENCH_LYRICS")?.let(::File)?.takeIf { it.isDirectory }?.let { LyricsStore(it) }

        data class TrackItem(val id: String, val file: File, val metrics: AudioMetrics, val lyrics: Lyrics.Synced?)
        val byId = audioDir!!.listFiles { f -> f.isFile && (f.extension == "webm" || f.extension == "m4a" || f.extension == "wav") }
            ?.mapNotNull { f ->
                val id = f.nameWithoutExtension
                val m = cache?.get(id) ?: return@mapNotNull null
                val lyr = lyricsStore?.cached(id) as? Lyrics.Synced
                id to TrackItem(id, f, m, lyr)
            }?.toMap().orEmpty()

        val thriller = byId["Z85lxckrtzg"]
        val letItHappen = byId["NMRhx71bGo4"]
        val soyPeor = byId["De7tGWrL9Sg"]
        val reggaeton = byId["HeGyN7ZXqNY"]
        assumeTrue(thriller != null && letItHappen != null && soyPeor != null && reggaeton != null)

        val stemManager = StemModelManager(modelFile!!.parentFile)
        val separator = DesktopOnnxStemSeparator(stemManager)
        assertTrue("Modelo ONNX de stems no disponible en ${modelFile.absolutePath}", separator.isAvailable)

        val readme = StringBuilder()
        readme.appendLine("=== Prototipo A: Trucos Creativos con Stems ONNX (MDX-Net) ===")
        fun normGain(lufs: Double): Float = Math.pow(10.0, (-14.5 - lufs) / 20.0).toFloat().coerceIn(0.45f, 1.35f)

        suspend fun renderStemCase(filename: String, a: TrackItem, b: TrackItem, spec: DjBridgeSpec, needStemsB: Boolean = true) {
            val aCross = max(spec.transitionDurationMs, (spec.transitionDurationMs * spec.outgoingTempoRatio).roundToLong())
            val aFrom = (spec.preRollStartMs - 600L).coerceAtLeast(0L)
            val aTo = (max(spec.cueOutEndMs, spec.cueOutStartMs + aCross) + 1_600L).coerceAtMost(a.metrics.durationMs)
            val bCross = (spec.transitionDurationMs * spec.tempoMatchRatio).roundToLong()
            val bGlide = DjTempoMatch.returnGlideSourceMs(spec.bpmA * spec.outgoingTempoRatio, spec.tempoMatchRatio)
            val bFrom = (spec.entryInMs - 3_200L).coerceAtLeast(0L)
            val bTo = (max(spec.dryBResumeMs + 3_500L, spec.entryInMs + bCross + bGlide + spec.postRollMs + 4_500L))
                .coerceAtMost(b.metrics.durationMs)

            val sliceA = DesktopSliceDecoder.decodeWindow(a.file, aFrom, aTo)!!
            val sliceB = DesktopSliceDecoder.decodeWindow(b.file, bFrom, bTo)!!

            val stA = separator.separate(sliceA.stereoPcm, sliceA.sampleRate, "${filename}_A", timeoutMs = 60_000L)
            assertTrue("Stems A fallaron para $filename", stA != null)
            val stB = if (needStemsB) {
                separator.separate(sliceB.stereoPcm, sliceB.sampleRate, "${filename}_B", timeoutMs = 60_000L).also {
                    assertTrue("Stems B fallaron para $filename", it != null)
                }
            } else {
                io.github.iaguito22.oto.dj.stems.SeparatedStems(
                    vocals = FloatArray(sliceB.stereoPcm.size),
                    instrumental = sliceB.stereoPcm.copyOf(),
                    sampleRate = sliceB.sampleRate,
                )
            }

            val rendered = DjBridgeRenderer.renderSliceBridge(
                spec = spec,
                sliceA = sliceA.stereoPcm,
                sliceAOriginMs = sliceA.originMs,
                sliceB = sliceB.stereoPcm,
                sliceBOriginMs = sliceB.originMs,
                gainA = normGain(a.metrics.integratedLufs),
                gainB = normGain(b.metrics.integratedLufs),
                stemsA = stA,
                stemsB = stB,
            )
            var peak = 0f
            for (i in 0 until rendered.totalFrames * 2) {
                val v = rendered.stereoPcm[i]
                assertTrue("$filename non-finite at $i", v.isFinite())
                peak = max(peak, abs(v))
            }
            assertTrue("$filename clipped ($peak)", peak <= 1.01f)
            rendered.writeWavPcm16(File(outDir, filename))
            val info = "$filename | ${a.id} -> ${b.id} | style=${spec.style.id} role=${spec.stemRole} | A=${spec.cueOutStartMs}..${spec.cueOutEndMs}ms B=${spec.entryInMs}ms | rA=${"%.3f".format(spec.outgoingTempoRatio)} rB=${"%.3f".format(spec.tempoMatchRatio)} | dur=${rendered.totalMs}ms peak=${"%.3f".format(peak)} | ${spec.reason}"
            println(info)
            readme.appendLine(info)
        }

        val bpmThr = thriller!!.metrics.bpm ?: 118.8
        val bpmTame = letItHappen!!.metrics.bpm ?: 125.0
        val dualThrTame = DjTempoMatch.planDualTempo(bpmThr, bpmTame, 0.40, 0.10)!!
        val beatTarget = 60_000.0 / dualThrTame.targetBpm

        // A1: Acapella + Beat (4 compases: "I'll make you see / That it's a thriller, thriller night" sobre groove Let It Happen -> voz Kevin Parker en 28.19s)
        run {
            val cueStart = 214_430L
            val cueEnd = 222_510L
            val dur = ((cueEnd - cueStart) / dualThrTame.ratioA).roundToLong()
            val entryB = 20_100L
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.VocalCarryover,
                preRollStartMs = cueStart - 4_500L,
                cueOutStartMs = cueStart,
                cueOutEndMs = cueEnd,
                entryInMs = entryB,
                transitionDurationMs = dur,
                dryBResumeMs = entryB + dur + 6_000L,
                preRollMs = 4_500L,
                postRollMs = 5_000L,
                tempoMatchRatio = dualThrTame.ratioB,
                outgoingTempoRatio = dualThrTame.ratioA,
                bpmA = bpmThr,
                bpmB = bpmTame,
                bassSwapFrac = 0.20f,
                cutoffStartHz = 40f,
                cutoffEndHz = 280f,
                echoDelayMs = beatTarget * 0.5,
                reverbRoom = 0.52f,
                incomingGainMatch = 1f,
                beatAligned = true,
                useStems = true,
                stemRole = StemTransitionRole.CarryVocalsAOverB,
                reason = "Acapella + Beat: voz de Thriller sobre 4x4 de Let It Happen + echo throw -> voz B",
            )
            renderStemCase("A1_acapella_beat_thriller_tame.wav", thriller, letItHappen, spec)
        }

        // A2: Mashup 8 compases (estribillo completo de Thriller sobre 8 compases de groove Let It Happen -> voz Kevin Parker en 28.19s)
        run {
            val cueStart = 214_430L
            val cueEnd = 230_590L
            val dur = ((cueEnd - cueStart) / dualThrTame.ratioA).roundToLong()
            val entryB = 12_420L
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.ClubMashup,
                preRollStartMs = cueStart - 4_500L,
                cueOutStartMs = cueStart,
                cueOutEndMs = cueEnd,
                entryInMs = entryB,
                transitionDurationMs = dur,
                dryBResumeMs = entryB + dur + 6_000L,
                preRollMs = 4_500L,
                postRollMs = 5_000L,
                tempoMatchRatio = dualThrTame.ratioB,
                outgoingTempoRatio = dualThrTame.ratioA,
                bpmA = bpmThr,
                bpmB = bpmTame,
                bassSwapFrac = 0.16f,
                cutoffStartHz = 40f,
                cutoffEndHz = 280f,
                echoDelayMs = beatTarget * 0.5,
                reverbRoom = 0.48f,
                incomingGainMatch = 1f,
                beatAligned = true,
                useStems = true,
                stemRole = StemTransitionRole.MashupVocalsAOnB,
                reason = "Mashup 8 compases: voz Thriller sobre groove Let It Happen (ambas C# min)",
            )
            renderStemCase("A2_mashup_thriller_tame_8bars.wav", thriller, letItHappen, spec)
        }

        // A3: Mashup inverso / Instrumental Swap (voz aislada de Let It Happen sobre beat funk puro de Thriller -> drop al beat de Let It Happen en 'Let it happen!')
        run {
            val cueStart = 295_230L
            val cueEnd = 311_390L
            val dur = ((cueEnd - cueStart) / dualThrTame.ratioA).roundToLong()
            val entryB = 27_780L
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.ClubMashup,
                preRollStartMs = cueStart - 4_500L,
                cueOutStartMs = cueStart,
                cueOutEndMs = cueEnd,
                entryInMs = entryB,
                transitionDurationMs = dur,
                dryBResumeMs = entryB + dur + 6_000L,
                preRollMs = 4_500L,
                postRollMs = 5_000L,
                tempoMatchRatio = dualThrTame.ratioB,
                outgoingTempoRatio = dualThrTame.ratioA,
                bpmA = bpmThr,
                bpmB = bpmTame,
                bassSwapFrac = 0.62f,
                cutoffStartHz = 40f,
                cutoffEndHz = 280f,
                echoDelayMs = beatTarget * 0.5,
                reverbRoom = 0.44f,
                incomingGainMatch = 1f,
                beatAligned = true,
                useStems = true,
                stemRole = StemTransitionRole.MashupVocalsBOnA,
                reason = "Mashup inverso: voz Let It Happen sobre beat funk de Thriller -> drop al beat B",
            )
            renderStemCase("A3_reverse_mashup_tame_over_thriller.wav", thriller, letItHappen, spec)
        }

        // A4: Vocal Echo Throw con salto grande de BPM (Bad Bunny Soy Peor 115 BPM -> Reggaetón 98 BPM en entrada melódica 9.8s)
        run {
            val cueStart = 227_600L
            val cueEnd = 232_200L
            val tailMs = 3_000L
            val entryB = 9_800L
            val bpmB = reggaeton!!.metrics.bpm ?: 98.4
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.VocalCarryover,
                preRollStartMs = cueStart - 4_500L,
                cueOutStartMs = cueStart,
                cueOutEndMs = cueEnd,
                entryInMs = entryB,
                transitionDurationMs = (cueEnd - cueStart) + tailMs,
                dryBResumeMs = entryB + tailMs + 5_500L,
                preRollMs = 4_500L,
                postRollMs = 5_000L,
                tempoMatchRatio = 1.0,
                outgoingTempoRatio = 1.0,
                pickupMs = cueEnd - cueStart,
                bpmA = soyPeor!!.metrics.bpm ?: 115.4,
                bpmB = bpmB,
                bassSwapFrac = 0.50f,
                cutoffStartHz = 40f,
                cutoffEndHz = 680f,
                echoDelayMs = (60_000.0 / bpmB) * 0.5,
                reverbRoom = 0.64f,
                incomingGainMatch = 1f,
                beatAligned = false,
                useStems = true,
                stemRole = StemTransitionRole.VocalEchoThrowA,
                reason = "Vocal Echo Throw IA: 'ahora soy peor por ti' flotando en eco sobre entrada melódica de B",
            )
            renderStemCase("A4_vocal_echo_throw_urban.wav", soyPeor, reggaeton, spec, needStemsB = false)
        }

        separator.close()
        File(outDir, "README.txt").writeText(readme.toString())
        println("Prototipo A completado en ${outDir.absolutePath}")
    }

    /**
     * Prototipo C: DJ ADHD rediseñado (partes icónicas/cantables + alta energía + duración flexible + sin cortar estribillos)
     * + versión pulida de A3 (cambio de instrumental al downbeat exacto).
     * Se ejecuta solo cuando `OTO_PROTO_C_OUT` está definida.
     */
    @Test
    fun renderPrototypeC() = runBlocking {
        val outDirPath = System.getenv("OTO_PROTO_C_OUT")
        val benchDirPath = System.getenv("OTO_BENCH_DIR")
        val modelPath = System.getenv("OTO_BENCH_STEM_MODEL")
        assumeTrue("Define OTO_PROTO_C_OUT y OTO_BENCH_DIR para generar el Prototipo C", !outDirPath.isNullOrBlank() && !benchDirPath.isNullOrBlank())

        val benchDir = File(benchDirPath!!)
        val audioDir = File(benchDir, "audio")
        val cacheFile = File(benchDir, "cache/dj/audio-analysis.json")
        val lyricsDir = File(benchDir, "cache/lyrics")
        val outDir = File(outDirPath!!).apply { mkdirs() }
        val modelFile = modelPath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.isFile }

        val analysis = AudioAnalysisCache(cacheFile)
        val lyricsStore = LyricsStore(lyricsDir)

        data class TrackItem(
            val id: String,
            val label: String,
            val file: File,
            val metrics: AudioMetrics,
            val lyrics: Lyrics.Synced?,
            val sections: List<SongSection>,
        )

        val names = mapOf(
            "khnokW3Mw24" to "Daft Punk - Instant Crush",
            "Z85lxckrtzg" to "Michael Jackson - Thriller",
            "NMRhx71bGo4" to "Tame Impala - Let It Happen",
            "De7tGWrL9Sg" to "Bad Bunny - Soy Peor",
            "HeGyN7ZXqNY" to "Reggaeton Remix",
            "jxapGpUrhA8" to "Derek & The Dominos - Layla",
        )

        val byId = audioDir.listFiles()?.filter { it.isFile }
            ?.mapNotNull { f ->
                val id = f.nameWithoutExtension
                val m = analysis.get(id) ?: return@mapNotNull null
                lyricsStore.cached(id)
                val lyr = lyricsStore.peekAligned(id) as? Lyrics.Synced
                val sec = lyr?.let { SongSections.of(it.lines) }.orEmpty()
                id to TrackItem(id, names[id] ?: id, f, m, lyr, sec)
            }?.toMap().orEmpty()

        val instantCrush = byId["khnokW3Mw24"]
        val thriller = byId["Z85lxckrtzg"]
        val letItHappen = byId["NMRhx71bGo4"]
        val soyPeor = byId["De7tGWrL9Sg"]
        val reggaeton = byId["HeGyN7ZXqNY"]
        assumeTrue(instantCrush != null && thriller != null && letItHappen != null && soyPeor != null && reggaeton != null)

        val separator = modelFile?.let { DesktopOnnxStemSeparator(StemModelManager(it.parentFile)) }?.takeIf { it.isAvailable }
        val readme = StringBuilder()
        readme.appendLine("=== Prototipo C: DJ ADHD v3 (Partes icónicas, cantables y dinámicas) + A3 pulida ===")
        fun normGain(lufs: Double): Float = Math.pow(10.0, (-14.5 - lufs) / 20.0).toFloat().coerceIn(0.45f, 1.35f)
        fun lyricSnippet(t: TrackItem, fromMs: Long, toMs: Long): String =
            t.lyrics?.lines?.filter { it.start in fromMs..toMs }
                ?.take(4)?.joinToString(" / ") { it.text.trim() }
                ?.take(140) ?: "(sin letra)"

        // 1. Calcular segmentos DJ ADHD reales con nuestro nuevo AdhdPlanner
        val adhdTracks = listOf(instantCrush!!, thriller!!, letItHappen!!, soyPeor!!, reggaeton!!)
        val adhdSegs = LinkedHashMap<String, AdhdSegment>()
        readme.appendLine("\n--- Segmentos elegidos por AdhdPlanner ---")
        for (t in adhdTracks) {
            val seg = AdhdPlanner.segment(
                durationMs = t.metrics.durationMs,
                trackId = t.id,
                crossfadeMs = AdhdPlanner.DEFAULT_MIX_MS,
                mood = DjMood.Energia,
                sections = t.sections,
                audio = t.metrics,
            )!!
            adhdSegs[t.id] = seg
            val chorusesInClip = t.sections.count { it.isChorus && it.startMs >= seg.startMs - 500L && it.endMs <= seg.fadeOutStartMs + 500L }
            val line = "${t.label} (${t.id}): ${seg.startMs / 1000.0}s..${seg.fadeOutStartMs / 1000.0}s (end ${seg.endMs / 1000.0}s, dur=${seg.clipDurationMs / 1000.0}s, choruses=$chorusesInClip, fromLyrics=${seg.fromLyrics}) | ${lyricSnippet(t, seg.startMs, seg.fadeOutStartMs)}"
            println(line)
            readme.appendLine(line)
        }

        suspend fun renderBridgePcm(
            tag: String,
            a: TrackItem,
            b: TrackItem,
            spec: DjBridgeSpec,
        ): RenderedDjBridge {
            val aCross = max(spec.transitionDurationMs, (spec.transitionDurationMs * spec.outgoingTempoRatio).roundToLong())
            val aFrom = (spec.preRollStartMs - 600L).coerceAtLeast(0L)
            val aTo = (max(spec.cueOutEndMs, spec.cueOutStartMs + aCross) + 1_600L).coerceAtMost(a.metrics.durationMs)
            val bCross = (spec.transitionDurationMs * spec.tempoMatchRatio).roundToLong()
            val bGlide = DjTempoMatch.returnGlideSourceMs(spec.bpmA * spec.outgoingTempoRatio, spec.tempoMatchRatio)
            val bFrom = (spec.entryInMs - 3_200L).coerceAtLeast(0L)
            val bTo = (max(spec.dryBResumeMs + 3_500L, spec.entryInMs + bCross + bGlide + spec.postRollMs + 4_500L))
                .coerceAtMost(b.metrics.durationMs)

            val sliceA = DesktopSliceDecoder.decodeWindow(a.file, aFrom, aTo)!!
            val sliceB = DesktopSliceDecoder.decodeWindow(b.file, bFrom, bTo)!!
            val needStems = spec.useStems && separator != null
            val stA = if (needStems) separator!!.separate(sliceA.stereoPcm, sliceA.sampleRate, "${tag}_A", timeoutMs = 60_000L) else null
            val stB = if (needStems && spec.stemRole != StemTransitionRole.VocalEchoThrowA) {
                separator!!.separate(sliceB.stereoPcm, sliceB.sampleRate, "${tag}_B", timeoutMs = 60_000L)
            } else if (needStems) {
                io.github.iaguito22.oto.dj.stems.SeparatedStems(FloatArray(sliceB.stereoPcm.size), sliceB.stereoPcm.copyOf(), sliceB.sampleRate)
            } else null

            val rendered = DjBridgeRenderer.renderSliceBridge(
                spec = spec,
                sliceA = sliceA.stereoPcm,
                sliceAOriginMs = sliceA.originMs,
                sliceB = sliceB.stereoPcm,
                sliceBOriginMs = sliceB.originMs,
                gainA = normGain(a.metrics.integratedLufs),
                gainB = normGain(b.metrics.integratedLufs),
                stemsA = stA,
                stemsB = stB,
            )
            var peak = 0f
            for (i in 0 until rendered.totalFrames * 2) {
                val v = rendered.stereoPcm[i]
                assertTrue("$tag non-finite at $i", v.isFinite())
                peak = max(peak, abs(v))
            }
            assertTrue("$tag clipped ($peak)", peak <= 1.01f)
            return rendered
        }

        fun appendWithMicroXfade(acc: ArrayList<Float>, chunk: FloatArray, xfadeFrames: Int = 529) {
            if (acc.isEmpty()) {
                for (s in chunk) acc.add(s)
                return
            }
            val accFrames = acc.size / 2
            val chFrames = chunk.size / 2
            val xf = minOf(xfadeFrames, accFrames / 4, chFrames / 4)
            if (xf > 0) {
                val startAcc = accFrames - xf
                for (k in 0 until xf) {
                    val u = k.toFloat() / xf
                    val gOut = kotlin.math.cos(u * Math.PI * 0.5).toFloat()
                    val gIn = kotlin.math.sin(u * Math.PI * 0.5).toFloat()
                    val ai = (startAcc + k) * 2
                    acc[ai] = acc[ai] * gOut + chunk[k * 2] * gIn
                    acc[ai + 1] = acc[ai + 1] * gOut + chunk[k * 2 + 1] * gIn
                }
            }
            for (i in (xf * 2) until chunk.size) acc.add(chunk[i])
        }

        suspend fun decodeDryScaled(t: TrackItem, fromMs: Long, toMs: Long, fadeInMs: Long = 0L, fadeOutMs: Long = 0L): FloatArray {
            if (toMs <= fromMs + 100L) return FloatArray(0)
            val sl = DesktopSliceDecoder.decodeWindow(t.file, fromMs, toMs)!!
            val g = normGain(t.metrics.integratedLufs)
            val pcm = sl.stereoPcm.copyOf()
            val frames = pcm.size / 2
            val fi = ((fadeInMs / 1000.0) * sl.sampleRate).roundToInt().coerceAtMost(frames / 3)
            val fo = ((fadeOutMs / 1000.0) * sl.sampleRate).roundToInt().coerceAtMost(frames / 3)
            for (i in 0 until frames) {
                var m = g
                if (fi > 0 && i < fi) m *= kotlin.math.sin((i.toFloat() / fi) * Math.PI * 0.5).toFloat()
                if (fo > 0 && i >= frames - fo) m *= kotlin.math.cos(((i - (frames - fo)).toFloat() / fo) * Math.PI * 0.5).toFloat()
                pcm[i * 2] *= m
                pcm[i * 2 + 1] *= m
            }
            return pcm
        }

        readme.appendLine("\n--- Transiciones y Sesión en vivo DJ ADHD ---")
        // 2. Planificar y renderizar la sesión continua DJ ADHD de 3 canciones:
        //    Instant Crush -> Thriller -> Let It Happen
        val seg1 = adhdSegs[instantCrush.id]!!
        val seg2 = adhdSegs[thriller.id]!!
        val seg3 = adhdSegs[letItHappen.id]!!

        val plan12 = DjBridgePlanner.plan(
            outgoingDurationMs = instantCrush.metrics.durationMs,
            incomingDurationMs = thriller.metrics.durationMs,
            configuredFadeMs = AdhdPlanner.DEFAULT_MIX_MS,
            outgoingAudio = instantCrush.metrics,
            incomingAudio = thriller.metrics,
            outgoingLyrics = instantCrush.lyrics,
            incomingLyrics = thriller.lyrics,
            outgoingVocals = instantCrush.sections,
            incomingVocals = thriller.sections,
            outgoingAdhd = seg1,
            incomingAdhd = seg2,
            djMode = DjMode.Adhd,
            isDjSession = true,
            stemsAvailable = separator != null,
        )
        val br12 = renderBridgePcm("C2_instant_thriller", instantCrush, thriller, plan12)
        br12.writeWavPcm16(File(outDir, "C2_adhd_instant_crush_to_thriller.wav"))
        val info12 = "C2_adhd_instant_crush_to_thriller.wav | style=${plan12.style.id} role=${plan12.stemRole} | A=${plan12.cueOutStartMs / 1000.0}..${plan12.cueOutEndMs / 1000.0}s B=${plan12.entryInMs / 1000.0}s | dur=${br12.totalMs}ms | ${plan12.reason}"
        println(info12)
        readme.appendLine(info12)

        val seg2Adjusted = seg2.startingAt(br12.endBTrackMs)
        val plan23 = DjBridgePlanner.plan(
            outgoingDurationMs = thriller.metrics.durationMs,
            incomingDurationMs = letItHappen.metrics.durationMs,
            configuredFadeMs = AdhdPlanner.DEFAULT_MIX_MS,
            outgoingAudio = thriller.metrics,
            incomingAudio = letItHappen.metrics,
            outgoingLyrics = thriller.lyrics,
            incomingLyrics = letItHappen.lyrics,
            outgoingVocals = thriller.sections,
            incomingVocals = letItHappen.sections,
            outgoingAdhd = seg2Adjusted,
            incomingAdhd = seg3,
            djMode = DjMode.Adhd,
            isDjSession = true,
            recentStyles = listOf(plan12.style),
            stemsAvailable = separator != null,
        )
        val br23 = renderBridgePcm("C3_thriller_tame", thriller, letItHappen, plan23)
        br23.writeWavPcm16(File(outDir, "C3_adhd_thriller_to_let_it_happen.wav"))
        val info23 = "C3_adhd_thriller_to_let_it_happen.wav | style=${plan23.style.id} role=${plan23.stemRole} | A=${plan23.cueOutStartMs / 1000.0}..${plan23.cueOutEndMs / 1000.0}s B=${plan23.entryInMs / 1000.0}s | dur=${br23.totalMs}ms | ${plan23.reason}"
        println(info23)
        readme.appendLine(info23)

        // Ensamblar sesión continua DJ ADHD (Instant Crush hook -> bridge -> Thriller hook -> bridge -> Let It Happen hook)
        val srSession = br12.sampleRate
        val sessionPcm = ArrayList<Float>(srSession * 2 * 130)
        // Track 1 dry hasta preRollStart de br12
        val t1Start = seg1.startMs
        val t1DryEnd = plan12.preRollStartMs.coerceAtLeast(t1Start)
        if (t1DryEnd > t1Start + 500L) {
            appendWithMicroXfade(sessionPcm, decodeDryScaled(instantCrush, t1Start, t1DryEnd, fadeInMs = 350L))
        }
        appendWithMicroXfade(sessionPcm, br12.stereoPcm)
        // Track 2 dry desde br12.endBTrackMs hasta plan23.preRollStartMs
        val t2DryStart = br12.endBTrackMs
        val t2DryEnd = plan23.preRollStartMs.coerceAtLeast(t2DryStart)
        if (t2DryEnd > t2DryStart + 500L) {
            appendWithMicroXfade(sessionPcm, decodeDryScaled(thriller, t2DryStart, t2DryEnd))
        }
        appendWithMicroXfade(sessionPcm, br23.stereoPcm)
        // Track 3 dry desde br23.endBTrackMs hasta seg3.fadeOutStartMs (o +26s max para demo ágil)
        val t3DryStart = br23.endBTrackMs
        val t3DryEnd = minOf(seg3.fadeOutStartMs, t3DryStart + 26_000L).coerceAtLeast(t3DryStart + 4_000L)
        appendWithMicroXfade(sessionPcm, decodeDryScaled(letItHappen, t3DryStart, t3DryEnd, fadeOutMs = 1_200L))

        val sessionArr = sessionPcm.toFloatArray()
        val sessionBridge = RenderedDjBridge(
            stereoPcm = sessionArr,
            sampleRate = srSession,
            totalFrames = sessionArr.size / 2,
            preRollFrames = 0,
            dryBStartOffsetFrames = 0,
            handoffBTrackMs = t3DryStart,
            endBTrackMs = t3DryEnd,
            spec = plan12,
        )
        sessionBridge.writeWavPcm16(File(outDir, "C1_dj_adhd_session_3tracks.wav"))
        val infoC1 = "C1_dj_adhd_session_3tracks.wav | Sesión continua DJ ADHD: Instant Crush (${t1Start / 1000.0}s) -> [${plan12.style.id}] -> Thriller (${plan12.entryInMs / 1000.0}s) -> [${plan23.style.id}] -> Let It Happen (${plan23.entryInMs / 1000.0}s) | dur=${sessionBridge.totalMs}ms"
        println(infoC1)
        readme.appendLine(infoC1)

        // 3. C4: DJ ADHD en urbano español (Bad Bunny Soy Peor -> Reggaetón Remix)
        val segSoy = adhdSegs[soyPeor.id]!!
        val segReg = adhdSegs[reggaeton.id]!!
        val planUrban = DjBridgePlanner.plan(
            outgoingDurationMs = soyPeor.metrics.durationMs,
            incomingDurationMs = reggaeton.metrics.durationMs,
            configuredFadeMs = AdhdPlanner.DEFAULT_MIX_MS,
            outgoingAudio = soyPeor.metrics,
            incomingAudio = reggaeton.metrics,
            outgoingLyrics = soyPeor.lyrics,
            incomingLyrics = reggaeton.lyrics,
            outgoingVocals = soyPeor.sections,
            incomingVocals = reggaeton.sections,
            outgoingAdhd = segSoy,
            incomingAdhd = segReg,
            djMode = DjMode.Adhd,
            isDjSession = true,
            stemsAvailable = separator != null,
        )
        val brUrban = renderBridgePcm("C4_adhd_urban", soyPeor, reggaeton, planUrban)
        brUrban.writeWavPcm16(File(outDir, "C4_adhd_urban_soy_peor_remix.wav"))
        val infoUrban = "C4_adhd_urban_soy_peor_remix.wav | style=${planUrban.style.id} role=${planUrban.stemRole} | A=${planUrban.cueOutStartMs / 1000.0}..${planUrban.cueOutEndMs / 1000.0}s B=${planUrban.entryInMs / 1000.0}s | dur=${brUrban.totalMs}ms | ${planUrban.reason}"
        println(infoUrban)
        readme.appendLine(infoUrban)

        // 4. A3 v2 pulida: Mashup inverso con cambio de instrumental exacto al compás 5 ('Let it happen!')
        if (separator != null) {
            val bpmThr = thriller.metrics.bpm ?: 118.8
            val bpmTame = letItHappen.metrics.bpm ?: 125.0
            val dualThrTame = DjTempoMatch.planDualTempo(bpmThr, bpmTame, 0.40, 0.10)!!
            val cueStart = 295_230L
            val cueEnd = 311_390L
            val dur = ((cueEnd - cueStart) / dualThrTame.ratioA).roundToLong()
            val entryB = 27_780L
            val specA3v2 = DjBridgeSpec(
                style = DjBridgeStyle.ClubMashup,
                preRollStartMs = cueStart - 4_500L,
                cueOutStartMs = cueStart,
                cueOutEndMs = cueEnd,
                entryInMs = entryB,
                transitionDurationMs = dur,
                dryBResumeMs = entryB + dur + 6_000L,
                preRollMs = 4_500L,
                postRollMs = 5_000L,
                tempoMatchRatio = dualThrTame.ratioB,
                outgoingTempoRatio = dualThrTame.ratioA,
                bpmA = bpmThr,
                bpmB = bpmTame,
                bassSwapFrac = 0.50f,
                cutoffStartHz = 40f,
                cutoffEndHz = 280f,
                echoDelayMs = (60_000.0 / dualThrTame.targetBpm) * 0.5,
                reverbRoom = 0.45f,
                incomingGainMatch = 1f,
                beatAligned = true,
                useStems = true,
                stemRole = StemTransitionRole.MashupVocalsBOnA,
                reason = "A3 v2 pulida: Mashup inverso con drop-swap exacto al compás 5 ('Let it happen!')",
            )
            val brA3v2 = renderBridgePcm("A3_v2_reverse_mashup", thriller, letItHappen, specA3v2)
            brA3v2.writeWavPcm16(File(outDir, "A3_reverse_mashup_v2_clean_drop.wav"))
            val infoA3 = "A3_reverse_mashup_v2_clean_drop.wav | style=${specA3v2.style.id} role=${specA3v2.stemRole} | dur=${brA3v2.totalMs}ms | ${specA3v2.reason}"
            println(infoA3)
            readme.appendLine(infoA3)
        }

        separator?.close()
        File(outDir, "README.txt").writeText(readme.toString())
        println("Prototipo C completado en ${outDir.absolutePath}")
    }
}
