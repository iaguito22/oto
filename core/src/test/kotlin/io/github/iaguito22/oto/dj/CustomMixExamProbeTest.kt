package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsStore
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * No es una prueba: el examen de las mezclas custom de Iago. Para cada receta (pareja A → B) planifica la mezcla como
 * el DJ normal, el DJ Club y una lista con Mezcla Inteligente, y la pone al lado de la suya: dónde sale A y entra B,
 * a cuánto del «1» de cada una, y si caen en tramos con golpe en cada pulso (`G` por compás con golpe, `.` sin él).
 *
 * Stems como en el PC de Iago (modelo instalado, modo «solo DJ»); `OTO_EXAM_STEMS=no` los quita.
 * `OTO_EXAM_TRACE=<parte del nombre de la pareja o «idA>idB»>` añade la traza del planificador de esa pareja.
 *
 * Solo corre con `OTO_EXAM_RECIPES=<carpeta con las recetas .json>`, `OTO_EXAM_ANALYSIS=<carpeta con <id>.json de
 * AudioMetrics v8>` y `OTO_PROBE_LYRICS=<copia de la caché de letras>`. Datos privados: copias en `scratchpad/`.
 */
class CustomMixExamProbeTest {
    private companion object {
        /** Estilos en los que B entra a tempo y en fase con A. */
        val BEAT_STYLES = setOf(
            DjBridgeStyle.BeatMatchLongMix, DjBridgeStyle.ClubMashup, DjBridgeStyle.VocalCarryover, DjBridgeStyle.OutroLoopMix,
        )
    }

    private class Rec(val name: String, val a: String, val b: String, val out: Long, val entry: Long, val dur: Long, val style: String, val notes: String)

    private fun near(list: List<Long>, t: Long): Long? = list.minByOrNull { abs(it - t) }

    /** Distancia de [t] al «1» más cercano (ms). */
    private fun offBar(m: AudioMetrics, t: Long): Long = near(m.downbeats, t)?.let { abs(t - it) } ?: Long.MAX_VALUE

    private fun offset(m: AudioMetrics, t: Long): String {
        val d = near(m.downbeats, t)?.let { t - it } ?: return "sin «1»"
        val p = 60_000.0 / (m.bpm ?: 120.0)
        return "«1»%+5d ms (%+.1f pulsos)".format(d, d / p)
    }

    private fun golpe(m: AudioMetrics, from: Long, to: Long): String =
        m.bars.filter { it.endMs > from && it.startMs < to }.joinToString("") { if (it.kickOnBeat >= 0.5) "G" else "." }

    private fun windows(m: AudioMetrics, start: Long, len: Long, before: Long, after: Long): String =
        "${golpe(m, start - before, start)}|${golpe(m, start, start + len)}|${golpe(m, start + len, start + len + after)}"

    @Test
    fun run() = runBlocking {
        val recipes = System.getenv("OTO_EXAM_RECIPES")?.let(::File)
        val analysis = System.getenv("OTO_EXAM_ANALYSIS")?.let(::File)
        val lyricsDir = System.getenv("OTO_PROBE_LYRICS")?.let(::File)
        assumeTrue(recipes?.isDirectory == true && analysis?.isDirectory == true && lyricsDir?.isDirectory == true)
        val store = LyricsStore(lyricsDir!!)
        val metrics = HashMap<String, AudioMetrics>()
        fun metricsOf(id: String): AudioMetrics? = metrics[id] ?: File(analysis, "$id.json").takeIf { it.exists() }
            ?.let { AudioMetrics.fromJson(JSONObject(it.readText())) }?.also { metrics[id] = it }
        suspend fun lyricsOf(id: String): Lyrics.Synced? = (store.cached(id) as? Lyrics.Synced)?.shifted(store.offsetMs(id))

        val recs = recipes!!.listFiles { f -> f.extension == "json" }!!.sortedBy { it.name }.map { f ->
            val o = JSONObject(f.readText())
            val t = o.getJSONObject("timeline")
            Rec(
                name = "${o.getJSONObject("trackA").optString("title").take(18)} → ${o.getJSONObject("trackB").optString("title").take(18)}",
                a = o.getJSONObject("trackA").getString("id"),
                b = o.getJSONObject("trackB").getString("id"),
                out = t.getLong("cueOutStartMs"),
                entry = t.getLong("entryInMs"),
                dur = t.getLong("transitionDurationMs"),
                style = o.getJSONObject("mode").optString("engineStyleId"),
                notes = o.optString("notes"),
            )
        }
        val scenarios = listOf(
            Triple("DJ normal", DjMode.Normal, true),
            Triple("DJ Club", DjMode.Club, true),
            Triple("Lista", DjMode.Normal, false),
        )
        var beatMatched = 0
        var onTheOne = 0
        var plans = 0
        for (r in recs) {
            val ma = metricsOf(r.a)
            val mb = metricsOf(r.b)
            if (ma == null || mb == null) {
                println("${r.name}: sin análisis")
                continue
            }
            val pa = 60_000L * 16 / (ma.bpm ?: 120.0).toLong()
            val pb = 60_000L * 16 / (mb.bpm ?: 120.0).toLong()
            println()
            println("== ${r.name}  (A %.1f BPM, B %.1f BPM)".format(ma.bpm ?: 0.0, mb.bpm ?: 0.0))
            println(
                "   Iago     %-22s A %6.1f s %s  B %5.1f s %s  %4.1f s".format(
                    r.style, r.out / 1000.0, offset(ma, r.out), r.entry / 1000.0, offset(mb, r.entry), r.dur / 1000.0,
                ),
            )
            println("            golpe A ${windows(ma, r.out, r.dur, pa, pa / 2)}   B ${windows(mb, r.entry, r.dur, pb / 2, pb)}")
            val la = lyricsOf(r.a)
            val lb = lyricsOf(r.b)
            val sa = la?.let { SongSections.of(it.lines) }.orEmpty()
            val sb = lb?.let { SongSections.of(it.lines) }.orEmpty()
            for ((label, mode, isDj) in scenarios) {
                val trace = StringBuilder()
                DjBridgePlanner.trace = { trace.append(it).append('\n') }
                val plan = DjTransitionPlanner.plan(
                    outgoingDurationMs = ma.durationMs,
                    configuredFadeMs = if (mode == DjMode.Club) 14_000L else 10_000L,
                    outgoingAudio = ma,
                    incomingAudio = mb,
                    outgoingVocals = sa,
                    incomingVocals = sb,
                    autoLength = true,
                    incomingDurationMs = mb.durationMs,
                    outgoingLyrics = la,
                    incomingLyrics = lb,
                    djMode = mode,
                    isDjSession = isDj,
                    incomingFromStart = false,
                    // Como en el PC de Iago: modelo de stems instalado y modo por defecto (solo en el DJ).
                    stemsAvailable = isDj && System.getenv("OTO_EXAM_STEMS") != "no",
                )
                DjBridgePlanner.trace = null
                val s = plan.bridgeSpec
                plans++
                if (s == null) {
                    println("   %-9s sin puente: %s %d ms".format(label, plan.style, plan.fadeDurationMs))
                    continue
                }
                val aligned = s.beatAligned == true || s.style in BEAT_STYLES
                if (aligned) {
                    beatMatched++
                    if (offBar(ma, s.cueOutStartMs) <= 60L && offBar(mb, s.entryInMs) <= 60L) onTheOne++
                }
                println(
                    "   %-9s %-22s A %6.1f s %s  B %5.1f s %s  %4.1f s ×%.3f%s".format(
                        label, s.style.name, s.cueOutStartMs / 1000.0, offset(ma, s.cueOutStartMs), s.entryInMs / 1000.0,
                        offset(mb, s.entryInMs), s.transitionDurationMs / 1000.0, s.tempoMatchRatio,
                        if (aligned) " a tempo" else "",
                    ),
                )
                println("            golpe A ${windows(ma, s.cueOutStartMs, s.transitionDurationMs, pa, pa / 2)}   B ${windows(mb, s.entryInMs, s.transitionDurationMs, pb / 2, pb)}")
                println("            ${s.reason.take(160)}")
                val only = System.getenv("OTO_EXAM_TRACE")
                if (only != null && (r.name.contains(only, ignoreCase = true) || "${r.a}>${r.b}" == only) && trace.isNotEmpty()) {
                    println("            traza:\n${trace.lines().joinToString("\n") { "              $it" }}")
                    println("            nota de tempo: ${s.tempoNote}")
                }
            }
        }
        println()
        println("a tempo: $beatMatched de $plans planes; con A y B en su «1»: $onTheOne de $beatMatched")
    }
}
