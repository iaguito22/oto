package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsStore
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * No es una prueba: planifica mezclas del DJ (rápido y normal) entre canciones ya analizadas y con letra sincronizada
 * (una copia de la caché del PC) y cuenta lo que Iago oye mal en una escucha: salidas cantando o en un estribillo,
 * entradas cantando o a mitad de estribillo, saltos de intensidad, respaldos y mezclas a tempo. Sirve para comparar
 * versiones del planificador sin escuchar. Solo corre con `OTO_PROBE_CACHE=<carpeta con audio-analysis.json>` y
 * `OTO_PROBE_LYRICS=<carpeta de letras>`; `OTO_PROBE_PAIRS` (por modo), `OTO_PROBE_SHOW` (ejemplos por fallo).
 */
class MixQualityProbeTest {
    @Test
    fun run() = runBlocking {
        val dir = System.getenv("OTO_PROBE_CACHE")?.let(::File)
        val lyricsDir = System.getenv("OTO_PROBE_LYRICS")?.let(::File)
        // La caché es una carpeta `audio-analysis/` con un `<id>.json` por canción (antes, un solo `audio-analysis.json`).
        val entries = dir?.let { File(it, "audio-analysis") }?.takeIf { it.isDirectory }
        assumeTrue(dir != null && (entries != null || File(dir, "audio-analysis.json").exists()) && lyricsDir != null)
        val pairs = System.getenv("OTO_PROBE_PAIRS")?.toInt() ?: 400
        val show = System.getenv("OTO_PROBE_SHOW")?.toInt() ?: 0
        // `OTO_PROBE_STEMS=si`: con el modelo de stems (como el PC de Iago, solo en el DJ). `OTO_PROBE_NEAR=si`: B a un
        // tempo cuadrable con A (el DJ de verdad elige por tempo; al azar ~60 % queda «tempo lejos»).
        val withStems = System.getenv("OTO_PROBE_STEMS") == "si"
        val nearTempo = System.getenv("OTO_PROBE_NEAR") == "si"
        val cache = AudioAnalysisCache(File(dir, "audio-analysis.json"))
        val store = LyricsStore(lyricsDir!!)
        val all = (
            entries?.listFiles { f -> f.extension == "json" }?.map { it.nameWithoutExtension }?.sorted()
                ?: JSONObject(File(dir, "audio-analysis.json").readText()).let { root ->
                    (root.optJSONObject("items") ?: root.optJSONObject("tracks") ?: root).keys().asSequence().toList()
                }
            ).filter { cache.get(it)?.let { m -> m.durationMs > 90_000L && m.coversWholeSong } == true }
        val lyrics = all.associateWith { id -> store.cached(id) as? Lyrics.Synced }
        val ids = all.filter { lyrics[it] != null }
        val sections = ids.associateWith { SongSections.of(lyrics[it]!!.lines) }
        println("canciones analizadas enteras: ${all.size}, con letra sincronizada: ${ids.size}")

        val scenarios = listOf(
            Triple("DJ ADHD", DjMode.Adhd, true),
            Triple("DJ normal", DjMode.Normal, true),
            Triple("DJ Club", DjMode.Club, true),
            Triple("Lista (Smart Mix)", DjMode.Normal, false),
        )
        for ((label, mode, isDj) in scenarios) {
            val fadeMs = when {
                mode == DjMode.Adhd && isDj -> AdhdPlanner.DEFAULT_MIX_MS
                mode == DjMode.Club && isDj -> 14_000L
                else -> 10_000L
            }
            val segs = ids.associateWith { id ->
                if (mode != DjMode.Adhd || !isDj) null else {
                    val m = cache.get(id)!!
                    Track(id, id, listOf("x"), seconds = (m.durationMs / 1000).toInt())
                        .adhdSegment(m.durationMs, fadeMs, DjMood.Auto, sections[id].orEmpty(), m)
                }
            }
            val random = Random(23)
            val recent = ArrayList<DjBridgeStyle>()
            val count = sortedMapOf<String, Int>()
            val styles = sortedMapOf<String, Int>()
            val examples = HashMap<String, MutableList<String>>()
            fun hit(k: String, ex: String) {
                count[k] = (count[k] ?: 0) + 1
                if (show > 0) examples.getOrPut(k) { ArrayList() }.let { if (it.size < show) it += ex }
            }
            var done = 0
            while (done < pairs) {
                val a = ids.random(random)
                val b = ids.random(random)
                if (a == b) continue
                val ma = cache.get(a)!!
                val mb = cache.get(b)!!
                if (nearTempo && DjTempoMatch.planDualTempo(ma.bpm ?: 0.0, mb.bpm ?: 0.0, 0.5, 0.5) == null) continue
                val la = lyrics[a]!!
                val lb = lyrics[b]!!
                val sa = sections[a].orEmpty()
                val sb = sections[b].orEmpty()
                var lastTrace = ""
                DjBridgePlanner.trace = { lastTrace = it }
                val plan = DjTransitionPlanner.plan(
                    outgoingDurationMs = ma.durationMs,
                    configuredFadeMs = fadeMs,
                    outgoingAudio = ma,
                    incomingAudio = mb,
                    outgoingAdhd = segs[a],
                    incomingAdhd = segs[b],
                    outgoingVocals = sa,
                    incomingVocals = sb,
                    autoLength = true,
                    incomingDurationMs = mb.durationMs,
                    outgoingLyrics = la,
                    incomingLyrics = lb,
                    djMode = mode,
                    isDjSession = isDj,
                    incomingFromStart = false,
                    recentStyles = recent.takeLast(4),
                    stemsAvailable = withStems && isDj,
                )
                done++
                val spec = plan.bridgeSpec
                // El corte al acabar la frase (respaldo sin hueco de voz) aparte del corte en drop de verdad.
                val style = spec?.let {
                    when {
                        it.reason.startsWith("Corte con eco al acabar la frase") ||
                            (it.style == DjBridgeStyle.WashOutFade && it.phraseEndCut) -> "${it.style.name}·frase"
                        else -> it.style.name
                    }
                } ?: if (plan.fadeDurationMs <= 0L) "sin mezcla" else plan.style.name
                styles[style] = (styles[style] ?: 0) + 1
                // Familia: mezcla (dos canciones a la vez a tempo o voz encima), fundido a tempo, corte, fundido o enlace.
                val family = when {
                    spec == null || plan.fadeDurationMs <= 0L || spec.style == DjBridgeStyle.OutroTail -> "enlace o sin mezcla"
                    spec.style in MIX_STYLES -> "mezcla"
                    spec.beatAligned == true && (spec.style == DjBridgeStyle.SmartFade || spec.style == DjBridgeStyle.FilterEcho) -> "fundido a tempo"
                    spec.style in CUT_STYLES -> "corte"
                    else -> "fundido"
                }
                hit("familia: $family", "")
                // Por qué no salió una mezcla: lo mejor que vio el planificador de cada estilo de mezcla (traza «vistos»).
                if (family != "mezcla") {
                    val seen = Regex("(\\w+)/([^= ]+(?: [AB])?)=(-?[0-9.]+)").findAll(lastTrace.substringAfter(" · vistos ", ""))
                        .map { Triple(it.groupValues[1], it.groupValues[2], it.groupValues[3].toDouble()) }
                        .filter { DjBridgeStyle.entries.firstOrNull { s -> s.name == it.first } in MIX_STYLES }.toList()
                    val why = when {
                        seen.any { it.second == "limpia" } -> {
                            // Lo que le faltó: la mejor limpia de todas (la ganadora, si ganó una limpia) menos la mejor mezcla limpia.
                            val all = Regex("(\\S+)/limpia=(-?[0-9.]+)").findAll(lastTrace.substringAfter(" · vistos ", ""))
                                .maxOfOrNull { it.groupValues[2].toDouble() } ?: 0.0
                            val gap = all - seen.filter { it.second == "limpia" }.maxOf { it.third }
                            "mezcla limpia que perdió por puntuación (por ${if (gap < 1.0) "< 1" else if (gap < 2.0) "1–2" else if (gap < 3.0) "2–3" else "≥ 3"})"
                        }
                        seen.any { it.second == "voz A" || it.second == "voz B" || it.second == "frase" } ->
                            "mezcla solo relajada (${seen.filter { it.second != "estribillo" }.maxBy { it.third }.second})"
                        seen.any { it.second == "estribillo" } -> "mezcla descartada por estribillo"
                        else -> Regex("cuadre cerrado: ([^(0-9]+)").find(spec?.tempoNote.orEmpty())?.groupValues?.get(1)?.trim()
                            ?.let { "sin mezcla posible: $it" } ?: "sin mezcla posible: descartes"
                    }
                    hit("  no mezcla: $why", ex0(a, b, spec, plan.reason))
                }
                // Variedad: dos cortes con eco seguidos (en drop o al acabar la frase suenan parecido).
                val isCut = spec?.style == DjBridgeStyle.EnergyDropCut && spec.transitionDurationMs > 0L
                if (isCut && recent.lastOrNull() == DjBridgeStyle.EnergyDropCut) hit("corte tras corte", "")
                // Por qué no salió el cuadre de beats (puerta de la canción o descartes de la pareja).
                spec?.tempoNote?.let { note ->
                    val gate = Regex("cuadre cerrado: ([^(0-9]+)").find(note)?.groupValues?.get(1)?.trim()
                    if (gate != null) hit("  cuadre cerrado: $gate", "")
                    else if (spec.style != DjBridgeStyle.BeatMatchLongMix && note.contains("descartes de cuadre")) {
                        val rej = Regex("bombo (\\d+), armonía (\\d+), voz (\\d+), no cabe (\\d+), timbre (\\d+)").find(note)?.groupValues
                        val top = rej?.let { g -> listOf("bombo" to g[1].toInt(), "armonía" to g[2].toInt(), "voz" to g[3].toInt(), "no cabe" to g[4].toInt(), "timbre" to g[5].toInt()).maxBy { it.second } }
                        hit("  cuadre abierto, no ganó (${if (top == null || top.second == 0) "puntuación" else "más descartes: ${top.first}"})", "")
                    }
                }
                spec?.style?.let { recent += it }
                val ex = "$a→$b ${spec?.style} A ${spec?.cueOutStartMs}-${spec?.cueOutEndMs} B ${spec?.entryInMs} · ${plan.reason.take(90)}"
                val reason = plan.reason
                if (System.getenv("OTO_PROBE_PAIR") == "$a>$b") {
                    println("  ·· ${mode.name}/$isDj $a→$b ${spec?.style} A ${spec?.cueOutStartMs}-${spec?.cueOutEndMs} B ${spec?.entryInMs} · $reason · ${spec?.tempoNote}")
                    println("     $lastTrace")
                }
                if (reason.startsWith("Enlace al final")) hit("enlace al final (corte al acabar A)", ex)
                if (System.getenv("OTO_PROBE_TRACE") != null && (reason.startsWith("Enlace al final") || reason.startsWith("Sin mezcla"))) {
                    println("  ·· ${mode.name} ${reason.take(14)} $a→$b · $lastTrace")
                }
                if (reason.startsWith("Enlace al final") && System.getenv("OTO_PROBE_OUTRO") != null && (count["enlace al final (corte al acabar A)"] ?: 0) <= 4) {
                    println("  ·· enlace $a→$b durA ${ma.durationMs} · ${spec?.tempoNote?.take(200)}")
                    sa.filter { it.endMs > ma.durationMs - 80_000L }.forEach { println("      A sección ${it.startMs}–${it.endMs}${if (it.isChorus) " estribillo" else ""}") }
                    la.lines.filter { it.end > ma.durationMs - 80_000L }.forEach { l -> println("      A línea ${l.start}–${(l.words.maxOfOrNull { w -> w.end } ?: l.end)} ${l.text.take(40)}") }
                    sb.filter { it.startMs < 50_000L }.forEach { println("      B sección ${it.startMs}–${it.endMs}${if (it.isChorus) " estribillo" else ""}") }
                }
                else if (reason.startsWith("Sin mezcla") || reason.startsWith("Fundido tras") || reason.startsWith("Fundido corto") || reason.startsWith("Fundido antes")) hit("respaldo", ex)
                if (plan.phaseLock) hit("a tempo", ex)
                if (spec == null || spec.transitionDurationMs <= 0L) continue
                val dur = spec.transitionDurationMs
                val outStart = spec.cueOutStartMs
                val inSpan = (dur * spec.tempoMatchRatio).roundToLong()
                // Salida: A canta mientras aún se oye (primera mitad de la mezcla) o se corta a mitad de verso.
                val isPhraseThrow = spec.style == DjBridgeStyle.WashOutFade && spec.cueOutEndMs <= spec.cueOutStartMs + 250L
                val exitSings = when {
                    spec.style == DjBridgeStyle.EnergyDropCut || spec.style == DjBridgeStyle.DropSwap || isPhraseThrow ->
                        DjLyricMatcher.cutsWordOrPhrase(la, spec.cueOutEndMs, allowChorusSeam = true)
                    spec.style == DjBridgeStyle.BrakeCut ->
                        DjLyricMatcher.isMidVocal(la, outStart) ||
                            (sungRatio(la, outStart, spec.cueOutEndMs) ?: 0.0) > 0.20
                    spec.style == DjBridgeStyle.OutroLoopMix ->
                        DjLyricMatcher.isMidVocal(la, outStart) ||
                            (sungRatio(la, outStart, spec.cueOutEndMs) ?: 0.0) > 0.25
                    spec.style == DjBridgeStyle.LyricLoopCut -> false
                    else -> DjLyricMatcher.isMidVocal(la, outStart) ||
                        (sungRatio(la, outStart, outStart + dur * 6 / 10) ?: 0.0) > 0.25
                }
                if (exitSings) hit("sale cantando A", ex)
                if (exitSings && System.getenv("OTO_PROBE_DEBUG") != null && (count["sale cantando A"] ?: 0) <= 6) {
                    val sg = segs[a]
                    println("  ·· $a (${mode.name}) trozo ${sg?.startMs}–${sg?.endMs} salida prevista ${sg?.fadeOutStartMs} · elegido ${spec.style} ${spec.cueOutStartMs}–${spec.cueOutEndMs} · ${spec.reason.take(60)} · ${spec.tempoNote.take(120)}")
                    sa.filter { it.endMs > outStart - 25_000L && it.startMs < outStart + 15_000L }.forEach {
                        println("      sección ${it.startMs}–${it.endMs}${if (it.isChorus) " estribillo" else ""}")
                    }
                    la.lines.filter { it.end > outStart - 8_000L && it.start < outStart + 8_000L }.forEach { l ->
                        println("      línea ${l.start}–${(l.words.maxOfOrNull { w -> w.end } ?: l.end)} (fin ${l.end}) ${l.text.take(50)}")
                    }
                }
                val immediateOut = spec.style == DjBridgeStyle.EnergyDropCut ||
                    spec.style == DjBridgeStyle.DropSwap ||
                    spec.style == DjBridgeStyle.BrakeCut ||
                    spec.style == DjBridgeStyle.OutroLoopMix ||
                    isPhraseThrow
                val exitEnd = if (immediateOut) spec.cueOutEndMs else outStart + dur
                // En cortes puros (`EnergyDropCut` / `BrakeCut` / `phraseThrow`), A suena intacta hasta el punto de corte:
                // solo cuenta si el propio corte interrumpe un estribillo (`cutAllowed`). En el resto (fundidos, filtros,
                // bucles), cualquier solape con un estribillo cuenta como pisarlo.
                val stepsOnChorusA = when {
                    spec.style == DjBridgeStyle.LyricLoopCut -> false
                    spec.style == DjBridgeStyle.EnergyDropCut || spec.style == DjBridgeStyle.BrakeCut || isPhraseThrow ->
                        !ChorusSafety.cutAllowed(spec.cueOutEndMs, sa)
                    else -> SongSections.overlapsChorus(outStart, exitEnd, sa)
                }
                if (stepsOnChorusA) hit("pisa un estribillo de A", ex)
                // Entrada: B canta cuando ya se oye (segunda mitad) o entra a mitad de estribillo.
                // En cortes o colas de eco de frase B entra tras la pausa: cuenta su entrada misma.
                val immediateIn = spec.style == DjBridgeStyle.EnergyDropCut ||
                    spec.style == DjBridgeStyle.DropSwap ||
                    spec.style == DjBridgeStyle.BrakeCut ||
                    isPhraseThrow
                val audibleFrom = if (immediateIn) spec.entryInMs else spec.entryInMs + inSpan / 3
                // Entrar justo al empezar una frase (desde su primera palabra) no es entrar a mitad de letra.
                val startsPhrase = lb.lines.any { l -> val w = l.words.minOfOrNull { it.start } ?: l.start; w in (spec.entryInMs - 60L)..(spec.entryInMs + 250L) }
                val entryMid = !startsPhrase && (DjLyricMatcher.isMidVocal(lb, audibleFrom) ||
                    (!immediateIn && (sungRatio(lb, spec.entryInMs, audibleFrom) ?: 0.0) > 0.30))
                if (spec.style != DjBridgeStyle.LyricLoopCut && entryMid) { hit("entra a mitad de letra B", ex); hit("  · B a mitad de letra con $style", ex) }
                if (exitSings) hit("  · A cantando con $style", ex)
                if (entryMid && System.getenv("OTO_PROBE_BDEBUG") != null && (count["entra a mitad de letra B"] ?: 0) <= 5) {
                    println("  ·· B $b (${mode.name}) trozo ${segs[b]?.startMs} entra ${spec.entryInMs} oye desde $audibleFrom ${spec.style} · ${spec.reason.take(50)} · $lastTrace".take(400))
                    lb.lines.filter { it.end > spec.entryInMs - 3_000L && it.start < spec.entryInMs + 8_000L }.forEach { l ->
                        println("      línea ${l.start}–${(l.words.maxOfOrNull { w -> w.end } ?: l.end)} real ${l.real} ${l.text.take(40)}")
                    }
                }
                else if (spec.style != DjBridgeStyle.LyricLoopCut && (sungRatio(lb, audibleFrom, spec.entryInMs + inSpan) ?: 0.0) > 0.40) hit("B empieza a cantar en la mezcla", ex)
                if (sb.any { it.isChorus && spec.entryInMs > it.startMs + 400L && spec.entryInMs < it.endMs }) hit("entra a mitad de estribillo de B", ex)
                if (spec.style != DjBridgeStyle.LyricLoopCut && !immediateIn) {
                    val outEndForSing = if (spec.style == DjBridgeStyle.OutroLoopMix) spec.cueOutEndMs else outStart + dur
                    val aSing = sungRatio(la, outStart, outEndForSing) ?: 0.0
                    val bSing = sungRatio(lb, spec.entryInMs, spec.entryInMs + inSpan) ?: 0.0
                    if (aSing > 0.3 && bSing > 0.3) hit("cantan las dos a la vez", ex)
                }
                // Intensidad: lo que suena de A al empezar a irse frente a lo que suena de B cuando ya manda.
                val barA = ma.bars.lastOrNull { it.startMs <= outStart } ?: ma.bars.firstOrNull()
                val barB = mb.bars.lastOrNull { it.startMs <= spec.entryInMs + inSpan } ?: mb.bars.firstOrNull()
                if (barA != null && barB != null) {
                    val dLufs = barB.lufs - barA.lufs
                    val dDrum = barB.drumEnergy - barA.drumEnergy
                    if (dLufs > 4.0 || dDrum > 0.35) hit("B entra mucho más fuerte", ex)
                    if (dLufs < -4.0 || dDrum < -0.35) hit("B entra mucho más floja", ex)
                }
            }
            println("== $label: $done mezclas (mezcla $fadeMs ms)")
            styles.entries.sortedByDescending { it.value }.forEach { (k, v) -> println("  estilo %-22s %4d  %5.1f %%".format(k, v, 100.0 * v / done)) }
            count.entries.sortedByDescending { it.value }.forEach { (k, v) ->
                println("  %-36s %4d  %5.1f %%".format(k, v, 100.0 * v / done))
                examples[k]?.forEach { println("      $it") }
            }
        }
    }
}

/** Parte de `[from, to]` en la que se canta de verdad: por las palabras (la línea de LRCLIB dura hasta la siguiente). */
private val MIX_STYLES = setOf(
    DjBridgeStyle.BeatMatchLongMix, DjBridgeStyle.ClubMashup, DjBridgeStyle.VocalCarryover, DjBridgeStyle.OutroLoopMix,
)
private val CUT_STYLES = setOf(
    DjBridgeStyle.EnergyDropCut, DjBridgeStyle.BrakeCut, DjBridgeStyle.DropSwap, DjBridgeStyle.LyricLoopCut,
)

private fun ex0(a: String, b: String, spec: DjBridgeSpec?, reason: String) =
    "$a→$b ${spec?.style} A ${spec?.cueOutStartMs}-${spec?.cueOutEndMs} B ${spec?.entryInMs} · ${reason.take(70)} · ${spec?.tempoNote?.take(160)}"

private fun sungRatio(l: Lyrics.Synced?, from: Long, to: Long): Double? {
    if (l == null || to <= from) return null
    var covered = 0L
    var prevEnd = from
    for (line in l.lines.sortedBy { it.start }) {
        val words = line.words + line.bg
        val end = words.maxOfOrNull { it.end } ?: continue
        val s = maxOf(from, line.start, prevEnd)
        val e = minOf(to, end)
        if (e > s) { covered += e - s; prevEnd = e }
    }
    return covered.toDouble() / (to - from)
}
