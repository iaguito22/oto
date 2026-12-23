package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.dj.stems.SeparatedStems
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Relevo de voces: cuándo calla la voz de A y se abre la de B, y cómo cuadrar su letra con lo que cantan.

/**
 * La voz de A movida [DjBridgeSpec.voiceShiftA] semitonos desde el hueco más callado (100 ms) a ±2 s del cambio de base:
 * antes suena con la base de A, en su tono; después, con la de B. El instrumental no se toca.
 */
internal fun withShiftedVoice(stems: SeparatedStems, spec: DjBridgeSpec, originA: Long): SeparatedStems {
    val sr = stems.sampleRate
    val voice = stems.vocals
    val hop = sr / 100
    val blocks = voice.size / 2 / hop
    if (spec.voiceShiftA == 0 || blocks < 40) return stems
    fun block(ms: Double) = ((ms - originA) / 10.0).roundToInt()
    val swap = block(spec.cueOutStartMs + spec.transitionDurationMs * spec.outgoingTempoRatio * spec.bassSwapFrac)
    val env = DoubleArray(blocks) { k ->
        var e = 0.0
        for (i in k * hop until (k + 1) * hop) { val m = 0.5 * (voice[i * 2] + voice[i * 2 + 1]); e += m * m }
        sqrt(e / hop)
    }
    val lo = max(block(spec.cueOutStartMs.toDouble()), swap - 200).coerceIn(0, blocks - 12)
    val hi = (swap + 200).coerceIn(lo, blocks - 12)
    val gap = (lo..hi).minByOrNull { k -> (k until k + 10).sumOf { env[it] } + 1e-4 * abs(k - swap) } ?: return stems
    val at = (gap + 5) * hop
    // Con margen a los lados: el estirado necesita contexto. Solo se calcula lo que se oye.
    val from = max(0, at - sr / 2)
    val shifted = DjTimeStretch.pitchShiftStereo(voice.copyOfRange(from * 2, voice.size), sr, spec.voiceShiftA)
    val fade = sr / 20
    val out = voice.copyOf()
    for (i in at until voice.size / 2) {
        val u = smoothStep(((i - at).toFloat() / fade).coerceIn(0f, 1f))
        for (ch in 0..1) out[i * 2 + ch] = voice[i * 2 + ch] * (1f - u) + shifted[(i - from) * 2 + ch] * u
    }
    return SeparatedStems(out, stems.instrumental, sr)
}

/** Ganancias del relevo de voces: `a` (1 → 0) para la voz de A y `b` (0 → 1) para la de B; nunca las dos > 0. */
internal class VocalHandoff(val a: FloatArray, val b: FloatArray, val cutFrame: Int, val bStartFrame: Int, val echoEndFrame: Int)

/** Para el log del render: dónde se va la voz de A (fundido) y dónde se abre la de B, en segundos del cruce. */
internal fun handoffNote(h: VocalHandoff, sr: Int): String {
    val from = h.a.indexOfFirst { it < 0.999f }.takeIf { it >= 0 } ?: h.a.size
    val to = h.a.indexOfFirst { it <= 0f }.takeIf { it >= 0 } ?: h.a.size
    return "voz de A: fundido %.2f–%.2f s, B abre en %.2f s".format(from / sr.toDouble(), to / sr.toDouble(), h.bStartFrame / sr.toDouble())
}

/**
 * Versos de la letra dentro del cruce, en tramas del cruce: [aLines] y [bLines] (de inicio a fin cantado) y
 * [bVerseStarts] (versos de B que abren estrofa o sección). Son pistas: la letra puede venir de otra versión del audio
 * y desfasada, así que la envolvente de cada voz sigue mandando.
 */
internal class VocalCues(val aLines: List<IntRange>, val bLines: List<IntRange>, val bVerseStarts: IntArray)

/**
 * Los versos de la letra del [spec] en tramas del cruce: A suena desde `cueOutStartMs` a [ratioA] (aprox.: la rampa
 * del principio se la come el cuadre con la voz de [vocalHandoff]) y B desde `entryInMs + shiftBMs` a [ratioB].
 */
internal fun vocalCuesOf(
    spec: DjBridgeSpec,
    frames: Int,
    sr: Int,
    ratioA: Double,
    ratioB: Double,
    shiftBMs: Double,
    loopExtraBMs: Long = 0L,
): VocalCues? {
    if (spec.vocalLinesAMs.isEmpty() && spec.vocalLinesBMs.isEmpty()) return null
    fun frameOf(ms: Double) = (ms / 1000.0 * sr).roundToInt()
    fun aFrame(ms: Long) = frameOf((ms - spec.cueOutStartMs) / ratioA)
    // Con el bucle de la intro, lo que B canta desde su verso llega [loopExtraBMs] más tarde.
    fun bFrame(ms: Long) =
        frameOf((ms + (if (loopExtraBMs > 0L && ms >= spec.introLoopAtBMs) loopExtraBMs else 0L) - spec.entryInMs - shiftBMs) / ratioB)
    fun inside(r: IntRange) = r.last >= 0 && r.first < frames
    return VocalCues(
        aLines = spec.vocalLinesAMs.map { aFrame(it.first)..aFrame(it.last) }.filter(::inside),
        bLines = spec.vocalLinesBMs.map { bFrame(it.first)..bFrame(it.last) }.filter(::inside),
        bVerseStarts = spec.verseStartsBMs.map(::bFrame).filter { it in 0 until frames }.toIntArray(),
    )
}

/**
 * Relevo de voces sin solape para los cuadres con stems. Iago, 11/12: «¿por qué no haces fade out de la letra de A?»,
 * «se os pasa un poco de voz justo antes de que entre la voz de B», «muy brusco cómo entra la voz de B»; y tras oír
 * esta versión: «que la letra de B entre al principio de un verso», «el calling a bad romance se corta, hay sitio»,
 * «la voz de B puede entrar antes, no hay letra de A antes pegada».
 * - A acaba su frase entera y se funde un pulso después (0,3–0,7 s): el corte va cerca de [nominalP], entre
 *   [earliestP] y [latestP] del cruce, donde su voz calla y sin partir un verso de la letra ([cues]). Antes de
 *   [earliestP] solo si A ya no canta; después de [latestP] (hasta un 25 % más) si es lo que cuesta acabar el verso.
 *   Partir un verso cuesta más que cortar antes, al acabar el anterior (Iago, 12/12: «corta la letra», en What I've
 *   Done → OVER MY HEAD y Payphone → How Long el último verso de A pasaba del final del cruce). Si otro verso de A
 *   empieza enseguida, su fundido acaba antes (como poco 60 ms) para que no se cuele. [cutCost] añade lo que cueste
 *   cada corte para quien llama (el bucle de la intro de B: lo que esperan los golpes de B).
 * - B no se abre hasta pulso y cuarto después del corte (o [gapMs], si es más); el eco de A se apaga un pulso antes.
 * - B se abre en 40 ms justo antes de empezar un verso (mejor si abre estrofa) o donde calla, nunca a mitad de verso.
 *   Espera como mucho 2 compases; si canta seguido y no hay dónde, entra con un fundido de 2 pulsos.
 */
internal fun vocalHandoff(
    aVoc: FloatArray,
    bVoc: FloatArray,
    frames: Int,
    sr: Int,
    beatMs: Double,
    earliestP: Float,
    nominalP: Float,
    latestP: Float,
    gapMs: Double = 60.0,
    cues: VocalCues? = null,
    cutCost: ((Int) -> Double)? = null,
    bNotBefore: Int = 0,
): VocalHandoff {
    val n = frames.coerceAtLeast(1)
    val beat = (beatMs / 1000.0 * sr).coerceAtLeast(1.0)
    val fadeOut = (beatMs.coerceIn(300.0, 700.0) / 1000.0 * sr).roundToInt().coerceAtLeast(1)
    val minGap = (max(gapMs, beatMs * 1.25) / 1000.0 * sr).roundToInt()
    val riseFast = (0.040 * sr).roundToInt().coerceAtLeast(1)
    val riseSlow = (beat * 2.0).roundToInt().coerceAtLeast(riseFast)
    val maxWait = (beat * 8.0).roundToInt()
    // Envolventes en bloques de 20 ms (canal medio), con sumas acumuladas para medias rápidas.
    val block = voiceBlock(sr)
    val blocks = (n + block - 1) / block
    fun prefix(values: DoubleArray): DoubleArray {
        val p = DoubleArray(values.size + 1)
        for (k in values.indices) p[k + 1] = p[k] + values[k]
        return p
    }
    val envA = voiceEnvelope(aVoc, n, sr)
    val envB = voiceEnvelope(bVoc, n, sr)
    val peakA = (envA.maxOrNull() ?: 0.0) + 1e-9
    val peakB = (envB.maxOrNull() ?: 0.0) + 1e-9
    val sumA = prefix(DoubleArray(blocks) { envA[it] / peakA })
    val sumB = prefix(DoubleArray(blocks) { envB[it] / peakB })
    /** Media (0–1) entre dos tramas de unas sumas acumuladas por bloque. */
    fun mean(sum: DoubleArray, fromFrame: Int, toFrame: Int): Double {
        val b0 = (fromFrame / block).coerceIn(0, blocks - 1)
        val b1 = (toFrame / block).coerceIn(b0 + 1, blocks)
        return (sum[b1] - sum[b0]) / (b1 - b0)
    }
    // La letra puede venir de otra versión del audio o ir desfasada: se cuadra con la voz separada (hasta ±1,5 s) y,
    // si no se le parece, no se usa. Si la voz no calla nunca, no hay con qué contrastarla y se usa tal cual.
    // A: la letra tal cual vale si su voz suena más dentro de los versos que fuera. Sus coros y la reverb de los stems no
    // dejan que se parezca más (12/12: correlación 0,11–0,19 en Payphone y What I've Done, con la letra bien), y sin
    // ella el corte caía en el primer hueco entre dos palabras.
    val shiftA = lyricShiftFrames(cues?.aLines.orEmpty(), envA, peakA, block, sr)
        ?: 0.takeIf { lyricFitAtZero(cues?.aLines.orEmpty(), envA, peakA, block) >= A_LINES_MIN_FIT }
    val shiftB = lyricShiftFrames(cues?.bLines.orEmpty(), envB, peakB, block, sr)
    fun List<IntRange>.moved(by: Int?) = if (by == null) emptyList() else map { (it.first + by)..(it.last + by) }
    // Pistas de la letra por bloque: A canta un verso, B está a mitad de verso, B empieza verso (1) o estrofa (2).
    val aLines = cues?.aLines.orEmpty().moved(shiftA)
    val bLines = cues?.bLines.orEmpty().moved(shiftB)
    val ms150 = (0.150 * sr).roundToInt()
    val ms80 = (0.080 * sr).roundToInt()
    val ms60 = (0.060 * sr).roundToInt()
    val ms20 = (0.020 * sr).roundToInt()
    val ms100 = (0.100 * sr).roundToInt()
    val lead = (0.250 * sr).roundToInt()
    val aLineCover = prefix(DoubleArray(blocks) { b -> if (aLines.any { b * block in it }) 1.0 else 0.0 })
    val aInsideLine = BooleanArray(blocks) { b -> val f = b * block; aLines.any { f > it.first + ms150 && f < it.last + ms60 } }
    // Letra que no se puede contrastar con la voz (no calla entre versos: legato, reverb): pesa menos, pero pesa. Ronda
    // 51, «corta la letra»: I Run → Solitude cortaba a los 11,62 s dentro de 11,52–12,36 y The Things I Do For Love →
    // Gabriela a los 22,24 dentro de 20,90–23,85.
    val rawALines = if (shiftA == null) cues?.aLines.orEmpty() else emptyList()
    val aInsideRawLine = BooleanArray(blocks) { b -> val f = b * block; rawALines.any { f > it.first + ms150 && f < it.last - ms150 } }
    // Cortar justo después de que A empiece un verso deja colarse su principio: cuanto más tarde, peor.
    val aLeak = DoubleArray(blocks) { b ->
        val f = b * block
        aLines.firstOrNull { f > it.first && f <= it.first + ms150 }?.let { 0.5 * (f - it.first) / ms150 } ?: 0.0
    }
    val bInsideLine = BooleanArray(blocks) { b -> val f = b * block; bLines.any { f > it.first + ms80 && f < it.last } }
    val verseStarts = if (shiftB == null) emptySet() else cues?.bVerseStarts?.map { it + shiftB }?.toSet().orEmpty()
    val bOpensLine = IntArray(blocks) { b ->
        val f = b * block
        val line = bLines.firstOrNull { it.first in f..(f + lead) }
        when {
            line == null -> 0
            verseStarts.any { abs(it - line.first) <= ms150 } -> 2
            else -> 1
        }
    }
    val quietSpan = (beat * 0.75).roundToInt()
    val breath = (0.100 * sr).roundToInt()
    val lastStart = (n - riseFast - 1).coerceAtLeast(0)
    val hiCap = (lastStart - minGap).coerceAtLeast(0)
    // B espera a [bNotBefore] (sin pasar de donde aún cabe su fundido lento); abrirse antes cuesta [B_EARLY_COST] por
    // pulso. Con un tope fijo, si A dejaba de cantar mucho antes, quedaba un hueco sin voz o B entraba a mitad de verso
    // (Me Gusta → Vaina Loca, ronda 19: «hueco», «faltan las letras por encima de las instrumentales», 4 s sin voz).
    val bFloor = bNotBefore.coerceAtMost(min(lastStart, n - riseSlow - 1)).coerceAtLeast(0)
    val first = 0
    val lo = (earliestP * (n - 1)).roundToInt().coerceIn(first, max(first, hiCap))
    val hi = (latestP * (n - 1)).roundToInt().coerceIn(lo, max(lo, hiCap))
    val hiExt = ((latestP + 0.25f).coerceAtMost(0.95f) * (n - 1)).roundToInt().coerceIn(hi, max(hi, hiCap))
    val nominal = (nominalP * (n - 1)).roundToInt().coerceIn(lo, hi)
    val span = max(1, hi - lo).toDouble()
    var cut = nominal
    var start = (nominal + minGap).coerceAtMost(lastStart)
    var slow = false
    var best = Double.POSITIVE_INFINITY
    var c = first
    while (c <= hiExt) {
        val cb = (c / block).coerceIn(0, blocks - 1)
        // A tiene que callar justo después del corte y no partir un verso de su letra.
        var costC = mean(sumA, c, c + quietSpan) + (if (aInsideLine[cb]) A_SPLIT_LINE_COST else 0.0) + aLeak[cb] +
            (if (aInsideRawLine[cb]) A_SPLIT_RAW_LINE_COST else 0.0) +
            0.35 * abs(c.coerceIn(lo, hi) - nominal) / span + 4.0 * max(0, c - hi) / n + (cutCost?.invoke(c) ?: 0.0)
        // Antes de la ventana solo si A ya no canta hasta ella (lo que se pierde de su voz cuesta, y más cuanto más:
        // si no, cortar al principio del cruce costaba lo mismo que un verso antes). Con el peso de 2 en vez de 4, lo que
        // esperan los golpes del bucle llevaba el corte de What I've Done a 1,4 s, antes de su primer verso.
        if (c < lo) {
            val sings = if (aLines.isNotEmpty()) {
                (aLineCover[(lo / block).coerceIn(0, blocks)] - aLineCover[cb]) / max(1, (lo - c) / block)
            } else mean(sumA, c, lo)
            val lost = max(sings, mean(sumA, c, lo))
            costC += 0.05 + 1.5 * lost + 4.0 * lost * (lo - c) / n
        }
        if (costC - 0.5 < best) {
            var s = c + minGap
            // Como mucho 2 compases esperando a un verso de B (desde [bNotBefore], si es más tarde); si no llega, entra
            // con un fundido (Ditto → ETA, 11/12: en un mashup con su voz, B se quedaba 10 s muda esperando).
            val sMax = min(lastStart, max(s, bFloor) + maxWait)
            while (s <= sMax) {
                val sb = (s / block).coerceIn(0, blocks - 1)
                val opens = bOpensLine[sb]
                // B no debe estar cantando justo antes de abrirse; si la letra dice que ahí empieza verso, basta con
                // la respiración de antes (100 ms).
                val singing = mean(sumB, s - (if (opens > 0) breath else quietSpan), s + block)
                // Justo antes de un verso suyo no hace falta el fundido lento: sube antes y llega entera al verso.
                val isSlow = singing >= 0.12 && opens == 0
                if (!isSlow || s + riseSlow <= n) {
                    val waitBeats = (s - c - minGap) / beat
                    val cost = costC + singing + (if (isSlow) 0.5 else 0.0) + (if (bInsideLine[sb]) 1.0 else 0.0) -
                        (when (opens) { 2 -> 0.5; 1 -> 0.2; else -> 0.0 }) +
                        0.02 * min(waitBeats, 4.0) + 0.06 * max(0.0, waitBeats - 4.0) + B_EARLY_COST * max(0, bFloor - s) / beat
                    if (cost < best) {
                        best = cost
                        cut = c
                        start = s
                        slow = isSlow
                    }
                }
                s += block
            }
        }
        c += block
    }
    // Si el margen habitual (1,25 pulsos) parte un verso, buscar una respiración real más
    // corta entre las dos frases. Cambiar solo las voces, sin mover el intercambio de bases.
    val interrupted = aLines.firstOrNull {
        it.last > cut + ms60 && (cut in it || (it.first > cut && it.last <= start &&
            mean(sumB, cut, it.last) < 0.10))
    }
    var closeRelay = false
    if (interrupted != null && interrupted.last <= min(lastStart, (n * 0.95).toInt()) &&
        interrupted.last - cut <= 6 * beat && mean(sumA, interrupted.last, interrupted.last + ms100) < 0.10
    ) {
        val end = interrupted.last
        val onset = bLines.asSequence().map { it.first }.filter {
            it in (end + ms150)..min(lastStart, end + minGap) && it >= bFloor &&
                mean(sumB, it - ms100, it) < 0.10 && mean(sumB, it, it + ms100) > 0.12
        }.minOrNull()
        if (onset != null && mean(sumA, end, onset) < 0.10) {
            closeRelay = true
            cut = end
            start = onset
            slow = false
        }
    }
    // Fundido de A. Escucha 8785 (12/12): «A sale muy brusca la letra», «salida de la letra de A muy brusca», «corta la
    // letra»; en esos renders el verso siguiente de A empezaba 10–80 ms después del corte (o 50 ms antes) y A se iba en
    // 60–80 ms, a veces con el arranque de ese verso. Ahora el fundido acaba 20 ms antes de su verso siguiente y dura
    // [A_MIN_FADE_BEATS] pulsos (≥ 250 ms; uno entero si hay sitio): si no cabe tras el corte, empieza antes. Solo si su
    // voz calla antes del verso siguiente (respira: 40 ms por debajo de [A_TAIL_LEVEL] de su máximo) empieza 100 ms
    // antes de ese silencio, y la palabra se oye entera; la letra sola no basta (sus versos se tocan o se solapan, y
    // esperar a su final dejaba otra vez 60 ms en NEVER GOING BACK → Toxic). Si A ya no suena ahí (a menos de
    // [A_QUIET_AT_CUT] de su máximo), el de siempre: no hay nada que suavizar (así La Favorita → Feel This Moment, el 5
    // de Iago, sigue igual).
    val nextA = aLines.filter { it.first + ms150 > cut }.minByOrNull { it.first }
    val minFadeA = min(fadeOut, max((0.25 * sr).roundToInt(), (beat * A_MIN_FADE_BEATS).roundToInt()))
    val aQuiet = mean(sumA, (cut - minFadeA).coerceAtLeast(0), min(n, cut + minFadeA)) < A_QUIET_AT_CUT
    // Sin letra de A que valga, la palabra que empieza tras el primer hueco (40 ms por debajo de [A_TAIL_LEVEL]) hace
    // de verso siguiente. 512 → Una Nota (ronda 50, «corta una palabra», «voz de A brusca»): A canta seguido, con
    // huecos de 80–200 ms entre palabras, y su fundido de un pulso cruzaba dos palabras.
    val nextWordA = if (aLines.isNotEmpty() || aQuiet) null else {
        val cb = (cut / block).coerceIn(0, blocks - 1)
        val lastB = min(blocks - 1, (cut + fadeOut) / block)
        fun low(b: Int) = envA[b] / peakA < A_TAIL_LEVEL
        (cb + 2..lastB).firstOrNull { b -> !low(b) && low(b - 1) && low(b - 2) }?.let { it * block }
    }
    var fadeEnd: Int
    var fadeStart: Int
    if (closeRelay) {
        fadeStart = cut
        fadeEnd = min(cut + ms100, start - riseFast)
    } else if (aQuiet) {
        fadeStart = cut
        fadeEnd = cut + (nextA?.let { (it.first - cut).coerceIn(ms60, fadeOut) } ?: fadeOut)
    } else {
        fadeEnd = min(cut + fadeOut, (nextA?.first ?: nextWordA)?.let { it - ms20 } ?: Int.MAX_VALUE).coerceAtLeast(1)
        val sungUntil = ((fadeEnd - 1) / block downTo ((fadeEnd - minFadeA) / block).coerceAtLeast(0))
            .firstOrNull { it < blocks && envA[it] / peakA >= A_TAIL_LEVEL }?.let { (it + 1) * block }
        val breathAt = sungUntil?.takeIf { it <= fadeEnd - 2 * ms20 }
        fadeStart = min(cut, max(fadeEnd - minFadeA, breathAt?.let { it - ms100 } ?: 0)).coerceAtLeast(0)
        if (fadeEnd - fadeStart < ms60) fadeEnd = fadeStart + ms60
    }
    // Dos frases cercanas: si el fundido pisa la última sílaba y los stems confirman
    // una pausa, bajar sólo en esa pausa, antes de la siguiente línea y de la voz de B.
    if (!closeRelay && !aQuiet && nextA != null) {
        val end = aLines.lastOrNull { cut in it && it.last < nextA.first }?.last
        val limit = minOf(nextA.first - ms20, start - riseFast, n)
        if (end != null && end > fadeStart && end - cut <= ms150 * 2 && limit - end >= ms60 &&
            mean(sumA, end - ms100, end) > 0.15 && mean(sumA, end, limit) < 0.08
        ) {
            fadeStart = end
            fadeEnd = min(end + fadeOut, limit)
        }
    }
    // A veces la letra no se puede alinear (versos seguidos, sin pausas), pero el primer
    // valle cae a mitad de palabra. Solo prolongamos A si el fin de su verso coincide con
    // una caída local sostenida. No desplazamos B ni dejamos entrar otro verso de A.
    if (shiftA == null && !aQuiet && cut > 0 && aVoc.isNotEmpty() && bVoc.isNotEmpty()) {
        val marks = cues?.aLines.orEmpty()
        val line = marks.firstOrNull { cut in it && it.last in (fadeEnd + ms80)..(start - ms150) }
        if (line != null && line.last - cut <= 4 * beat && mean(sumA, fadeEnd, line.last) > 0.12) {
            val boundary = (line.last - ms100..line.last + ms100 step block).minBy {
                mean(sumA, it - ms20, it + ms20) + 0.04 * abs(it - line.last) / max(1, ms100)
            }
            val before = mean(sumA, boundary - 2 * ms150, boundary - ms60)
            val next = marks.filter { it.first > line.first }.minOfOrNull { it.first } ?: n
            val end = minOf(start - ms60, boundary + ms60, next)
            if (end > fadeEnd + ms60 && mean(sumA, boundary - ms20, boundary + ms20) < before * 0.98 &&
                mean(sumA, boundary + ms20, boundary + ms100) < before
            ) {
                fadeEnd = end
                fadeStart = max(cut, end - minFadeA)
                cut = fadeStart
            }
        }
    }
    // Si aun así A se va en plena frase o B se abre dentro de una suya, otra pareja «final de frase de A, principio de
    // frase de B» según las voces separadas ([phraseRelay]). Con el corte fijado por quien llama (bucle de la intro), no.
    if (earliestP < latestP && aVoc.isNotEmpty() && bVoc.isNotEmpty()) {
        phraseRelay(
            envA, peakA, envB, peakB, aLines.ifEmpty { rawALines }, bLines, fadeStart, fadeEnd, start,
            lo, hiExt, bFloor, lastStart, beat, minFadeA, block, sr,
        )?.let { p ->
            fadeStart = p.fadeStart
            fadeEnd = p.fadeEnd
            cut = p.fadeStart
            start = p.start
            slow = false
        }
    }
    val a = FloatArray(n) { i ->
        when {
            i < fadeStart -> 1f
            i >= fadeEnd -> 0f
            else -> cos(smoothStep((i - fadeStart).toFloat() / (fadeEnd - fadeStart)) * PI.toFloat() * 0.5f)
        }
    }
    // Si la voz separada de B ya suena antes de abrirse (coros, restos; Goosebumps → Hate You, 8785: «la de B entra muy
    // brusca»), sube en un pulso en vez de en 40 ms. Nunca desde antes de lo último que B canta de verdad (su frase
    // anterior: a [B_SUNG_LEVEL] de su máximo), de la mitad del hueco tras el corte de A ni de que A acabe de irse.
    val beatFrames = beat.roundToInt()
    val startBlock = (start / block).coerceIn(0, blocks - 1)
    // Con la cola de esa palabra (lo que sigue por encima de [A_TAIL_LEVEL]): subir encima dejaba oír su final a medias
    // (Everybody Dies → Cold, ronda 49: «corta una palabra»).
    val lastSungB = ((startBlock - 1) downTo ((start - beatFrames) / block).coerceAtLeast(0))
        .firstOrNull { envB[it] / peakB >= B_SUNG_LEVEL }
        ?.let { sung -> ((sung + 1) until startBlock).firstOrNull { envB[it] / peakB < A_TAIL_LEVEL } ?: startBlock }
        ?.let { it * block } ?: 0
    val softFrom = maxOf(start - beatFrames, cut + minGap / 2, fadeEnd, lastSungB)
    val soft = !slow && start - softFrom > riseFast && mean(sumB, softFrom, start) >= B_SOFT_RISE_FROM
    val rise = when {
        slow -> min(riseSlow, max(1, n - start))
        soft -> start - softFrom
        else -> riseFast
    }
    val bOpen = if (slow) start else (start - rise).coerceAtLeast(min(start - 1, max(cut + 1, fadeEnd)))
    val bFull = if (slow) start + rise else start
    val echoEnd = (bOpen - beat.roundToInt())
        .coerceIn(cut + (beat * 0.25).roundToInt(), cut + (beat * 2.0).roundToInt()).coerceAtMost(bOpen)
    val b = FloatArray(n) { i ->
        when {
            i < bOpen -> 0f
            i >= bFull -> 1f
            else -> sin(smoothStep((i - bOpen).toFloat() / max(1, bFull - bOpen)) * PI.toFloat() * 0.5f)
        }
    }
    return VocalHandoff(a, b, cut, bOpen, echoEnd)
}

/** Dónde se va la voz de A ([fadeStart]..[fadeEnd]) y dónde se abre la de B ([start]), en tramas del cruce. */
private class PhraseRelay(val fadeStart: Int, val fadeEnd: Int, val start: Int)

/**
 * Issue #18, Iago, 23/12 (Señorita → Break My Heart, California Gurls → Sweet but Psycho): «siguen cortando la letra muy
 * brusco». La letra acababa un segundo antes que la nota, o el corte caía en un valle de 100 ms con A cantando a los dos
 * lados, y B se abría en la última palabra de su verso. Solo si el relevo parte una frase, busca cerca la pareja que
 * menos cuesta: A hasta donde calla de verdad (o el final de un verso de su letra con una caída de la voz) y B desde
 * donde empieza a cantar (o un verso de su letra tras una respiración). Null si no hace falta o si no la hay.
 */
private fun phraseRelay(
    envA: DoubleArray, peakA: Double, envB: DoubleArray, peakB: Double, aLines: List<IntRange>, bLines: List<IntRange>,
    fadeStart: Int, fadeEnd: Int, start: Int, lo: Int, hi: Int, bFloor: Int, lastStart: Int, beat: Double, minFade: Int,
    block: Int, sr: Int,
): PhraseRelay? {
    val blocks = envA.size
    fun ms(v: Int) = (v / 1000.0 * sr).roundToInt()
    fun a(k: Int) = if (k in 0 until blocks) envA[k] / peakA else 0.0
    fun b(k: Int) = if (k in 0 until blocks) envB[k] / peakB else 0.0
    fun mean(v: (Int) -> Double, from: Int, to: Int) = (from..to).sumOf(v) / (to - from + 1)
    val rest = ms(200) / block
    fun aEndFrom(k: Int) = (k until blocks).firstOrNull { q -> (q until q + rest).all { a(it) < A_TAIL_LEVEL } } ?: blocks
    val mid = (fadeStart + fadeEnd) / 2 / block
    val cutsA = mean(::a, mid - rest, mid) >= PHRASE_SUNG_LEVEL && aEndFrom(mid) - mid > ms(150) / block
    val open = start / block
    val opensLine = bLines.any { it.first in (start - ms(40))..(start + ms(250)) }
    val halfB = !opensLine && mean(::b, open - rest - 2, open - 3) >= PHRASE_SUNG_LEVEL &&
        (open - rest - 2..open - 6).none { q -> (q until q + 4).all { b(it) < A_TAIL_LEVEL } }
    // Finales de frase de A: bloque y lo que cuesta no tener un silencio de verdad.
    val bar = beat * 4
    val from = ((min(lo, fadeStart) - bar) / block).roundToInt().coerceAtLeast(rest)
    val to = ((max(hi, fadeEnd) + bar) / block).roundToInt().coerceAtMost(blocks - 1)
    val ends = HashMap<Int, Double>()
    fun insideA(k: Int) = aLines.any { k * block > it.first + ms(150) && k * block < it.last - ms(250) }
    for (k in from..to) {
        if (a(k) < A_TAIL_LEVEL && a(k - 1) >= A_TAIL_LEVEL && aEndFrom(k) == k) {
            // Una respiración en medio de un verso no es su final.
            ends[k] = if (insideA(k)) PHRASE_BREATH_COST else 0.0
        }
    }
    for (l in aLines) {
        val k = l.last / block
        if (k !in from..to) continue
        val dip = (k - ms(200) / block..k + ms(120) / block).minByOrNull { a(it) + a(it + 1) } ?: continue
        if (mean(::a, dip, dip + 1) <= PHRASE_DIP * mean(::a, dip - rest, dip - 3)) {
            ends.merge(dip, PHRASE_LINE_COST) { x, y -> min(x, y) }
        }
    }
    // Ya se iba al acabar un verso, con su caída: no hay nada que arreglar en A.
    val done = ends.any { (k, cost) -> cost <= PHRASE_LINE_COST && abs(k * block - fadeEnd) <= ms(140) }
    if ((!cutsA || done) && !halfB) return null
    // El final de una nota sostenida: la voz baja a [PHRASE_FALL] de lo que sonaba y no vuelve en 200 ms (le queda la reverb).
    for (k in from..to) {
        val level = PHRASE_FALL * mean(::a, k - 2 * rest, k - 5)
        if (k !in ends && level >= A_TAIL_LEVEL * 0.6 && a(k) < level && a(k - 1) >= level &&
            (k until k + rest).all { a(it) < 1.2 * level }
        ) {
            ends[k] = if (insideA(k)) PHRASE_BREATH_COST else 0.05
        }
    }
    // Principios de frase de B: el bloque en que arranca su voz.
    val starts = HashMap<Int, Double>()
    for (k in rest until lastStart / block) {
        if (b(k) >= A_TAIL_LEVEL && (k - rest until k).all { b(it) < A_TAIL_LEVEL }) {
            starts[k] = if (bLines.any { k * block > it.first + ms(200) && k * block < it.last }) PHRASE_INSIDE_COST else 0.0
        }
    }
    for (l in bLines) {
        val near = l.first / block
        val k = (near - ms(120) / block..near + ms(200) / block).firstOrNull { q ->
            q >= 4 && q < lastStart / block && b(q) >= A_TAIL_LEVEL && (q - 3 until q).all { b(it) < A_TAIL_LEVEL }
        } ?: continue
        starts.merge(k, PHRASE_LINE_COST) { x, y -> min(x, y) }
    }
    var best: PhraseRelay? = null
    var bestCost = Double.POSITIVE_INFINITY
    for ((e, eCost) in ends) for ((s, sCost) in starts) {
        val gap = (s - e) * block
        // La cola de la última nota puede dejar de oírse un poco antes ([PHRASE_TAIL_MS]) si B empieza ahí.
        if (gap < -ms(PHRASE_TAIL_MS) || gap > 3 * bar) continue
        val early = max(0, ms(100) - gap).toDouble() / ms(PHRASE_TAIL_MS)
        val cost = eCost + sCost + 0.6 * early + 0.12 * max(0.0, gap / beat - 1.5) + 0.07 * abs(e * block - fadeEnd) / beat +
            B_EARLY_COST * max(0, bFloor - s * block) / beat
        if (cost >= bestCost) continue
        val opens = (s * block - ms(20)).coerceAtLeast(1)
        val limit = opens - ms(60)
        val end = if (aEndFrom(e) == e) min(e * block + ms(150), limit) else min(e * block + block, limit)
        val begin = max(0, min(e * block - ms(100), end - minFade))
        if (end - begin < ms(200)) continue
        bestCost = cost
        best = PhraseRelay(begin, end, opens)
    }
    return best
}

private fun voiceBlock(sr: Int) = (0.020 * sr).roundToInt().coerceAtLeast(1)

/** Envolvente (RMS del canal medio) de una voz estéreo en bloques de 20 ms, en las [n] primeras tramas. */
internal fun voiceEnvelope(voc: FloatArray, n: Int, sr: Int): DoubleArray {
    val block = voiceBlock(sr)
    return DoubleArray((n + block - 1) / block) { b ->
        var e = 0.0
        var c = 0
        var f = b * block
        val end = min(n, f + block)
        while (f < end) {
            val i2 = f * 2
            if (i2 + 1 < voc.size) {
                val m = 0.5 * (voc[i2] + voc[i2 + 1])
                e += m * m
            }
            c++
            f++
        }
        if (c > 0) sqrt(e / c) else 0.0
    }
}

/**
 * Cuánto mover la letra ([lines], en tramas) para que encaje con la voz separada ([env], bloques de [block] tramas):
 * la correlación entre «dentro de un verso» y la envolvente, probando hasta ±1,5 s. `0` si la voz es casi plana (no se
 * puede contrastar) o si moverla apenas mejora; `null` si la letra no se parece a la voz (correlación < 0,3). Con menos
 * de 3 versos, o si el mejor encaje cae en el borde de la búsqueda, no se mueve.
 */
internal fun lyricShiftFrames(lines: List<IntRange>, env: DoubleArray, peak: Double, block: Int, sr: Int): Int? {
    if (lines.isEmpty()) return null
    val blocks = env.size
    if (blocks < 4) return 0
    val e = DoubleArray(blocks) { env[it] / peak }
    val meanE = e.average()
    val varE = e.sumOf { (it - meanE) * (it - meanE) } / blocks
    if (sqrt(varE) < 0.08) return 0
    val maxLag = (1.5 * sr / block).roundToInt()
    // Verso o no en cada bloque, con margen a los dos lados para poder desplazarlo.
    val inLine = BooleanArray(blocks + 2 * maxLag)
    for (r in lines) {
        val b0 = (Math.floorDiv(r.first, block) + maxLag).coerceAtLeast(0)
        val b1 = (Math.floorDiv(r.last, block) + maxLag).coerceAtMost(inLine.size - 1)
        for (k in b0..b1) inLine[k] = true
    }
    fun correlation(lag: Int): Double {
        // Letra movida `lag` bloques: el bloque b de la voz mira el bloque b - lag de la letra.
        var count = 0
        var sumE = 0.0
        for (b in 0 until blocks) {
            if (inLine[b - lag + maxLag]) {
                count++
                sumE += e[b]
            }
        }
        if (count == 0 || count == blocks) return 0.0
        val q = count.toDouble() / blocks
        val cov = sumE / blocks - q * meanE
        return cov / sqrt(q * (1 - q) * varE)
    }
    val atZero = correlation(0)
    // Con menos de 3 versos, cualquier desplazamiento «encaja» (medido el 11/12: 1,5 s con dos versos en 6 s): o la
    // letra cuadra tal cual o no se usa.
    if (lines.size < 3) return if (atZero >= 0.3) 0 else null
    var bestLag = 0
    var best = atZero
    for (lag in -maxLag..maxLag) {
        val r = correlation(lag)
        if (r > best) {
            best = r
            bestLag = lag
        }
    }
    // En el borde de la búsqueda no hay un pico de verdad: va más desfasada de lo que se puede cuadrar.
    if (abs(bestLag) == maxLag) return if (atZero >= 0.3) 0 else null
    return when {
        best < 0.3 -> null
        best - atZero < 0.05 -> 0
        else -> bestLag * block
    }
}

/**
 * Cuánto se parece la letra tal cual ([lines], en tramas) a la voz separada ([env], bloques de [block] tramas): la
 * correlación entre «dentro de un verso» y la envolvente (−1…1; 0 si no se puede medir). Con la letra de A bien,
 * medido el 12/12: 0,11–0,47; desplazada 2–5 s o de otra canción, por debajo de 0,05 en 2 de cada 3.
 */
internal fun lyricFitAtZero(lines: List<IntRange>, env: DoubleArray, peak: Double, block: Int): Double {
    val blocks = env.size
    if (lines.isEmpty() || blocks < 4) return 0.0
    val e = DoubleArray(blocks) { env[it] / peak }
    val meanE = e.average()
    val varE = e.sumOf { (it - meanE) * (it - meanE) } / blocks
    if (varE <= 1e-12) return 0.0
    var count = 0
    var sumE = 0.0
    for (b in 0 until blocks) {
        val f = b * block
        if (lines.any { f in it }) {
            count++
            sumE += e[b]
        }
    }
    if (count == 0 || count == blocks) return 0.0
    val q = count.toDouble() / blocks
    return (sumE / blocks - q * meanE) / sqrt(q * (1 - q) * varE)
}

/**
 * La voz separada de A con la ganancia del relevo ([gain], por trama): lo que de verdad canta en la mezcla. Con ella se
 * alimentan su eco y su reverb; antes, con la voz entera, repetían tras el corte el verso que A ya no canta (medido en
 * un mashup sintético: a −16 dB de lo cantado).
 */
internal fun sungVoice(voc: FloatArray, gain: FloatArray): FloatArray =
    FloatArray(voc.size) { idx -> voc[idx] * (gain.getOrNull(idx / 2) ?: 0f) }

/** Puerta para el eco/reverb de la voz de A: entera hasta el corte y apagada del todo un pulso antes de que entre B. */
internal fun echoGate(h: VocalHandoff, frames: Int): FloatArray {
    val span = max(1, h.echoEndFrame - h.cutFrame)
    return FloatArray(frames) { i ->
        when {
            i < h.cutFrame -> 1f
            i >= h.echoEndFrame -> 0f
            else -> cos(smoothStep((i - h.cutFrame).toFloat() / span) * PI.toFloat() * 0.5f)
        }
    }
}

/** [phraseRelay]: parte de su máximo desde la que una voz está cantando. */
private const val PHRASE_SUNG_LEVEL = 0.2

/** [phraseRelay]: lo que cuesta un final o un principio de verso que solo dice la letra, con una caída corta de la voz. */
private const val PHRASE_LINE_COST = 0.3

/** [phraseRelay]: lo que cuesta que A acabe en una respiración dentro de un verso de su letra. */
private const val PHRASE_BREATH_COST = 0.35

/** [phraseRelay]: lo mismo si es B quien empieza a cantar dentro de un verso suyo. */
private const val PHRASE_INSIDE_COST = 0.6

/** [phraseRelay]: parte de lo que sonaba por debajo de la que una nota sostenida ha acabado. */
private const val PHRASE_FALL = 0.45

/** [phraseRelay]: al acabar un verso de la letra, la voz baja al menos hasta esta parte de lo que sonaba. */
private const val PHRASE_DIP = 0.6

/** [phraseRelay]: lo que se puede perder de la cola de la última nota de A si B empieza su frase ahí. */
private const val PHRASE_TAIL_MS = 300

/** Relevo de voces: lo que dura como poco el fundido de A, en pulsos (antes podía quedarse en 60 ms). */
private const val A_MIN_FADE_BEATS = 0.6

/** Relevo de voces: por debajo de esta parte de su máximo alrededor del corte, A ya no canta (fundido de siempre). */
private const val A_QUIET_AT_CUT = 0.05

/** Por debajo de esto (de su máximo en el cruce) la voz de A ya no canta: respira o se apaga su reverb. */
private const val A_TAIL_LEVEL = 0.15

/**
 * Relevo de voces: si la voz separada de B ya suena a esta parte de su máximo en el pulso de antes de abrirse, sube
 * en un pulso en vez de en 40 ms.
 */
private const val B_SOFT_RISE_FROM = 0.08

/** Relevo de voces: a partir de esta parte de su máximo, la voz separada de B está cantando (no son restos). */
private const val B_SUNG_LEVEL = 0.35

/** Relevo de voces: lo que cuesta, por pulso, que la voz de B se abra antes de `bNotBefore` (con la música de A). */
private const val B_EARLY_COST = 0.3

/** Coste de partir un verso de A en el relevo de voces: más que perder lo que queda de su voz en el cruce. */
private const val A_SPLIT_LINE_COST = 4.0

/** Lo mismo con una letra que no se ha podido contrastar con la voz de A: puede ir desfasada, así que pesa menos. */
private const val A_SPLIT_RAW_LINE_COST = 1.0

/** Parecido mínimo ([lyricFitAtZero]) para usar la letra de A tal cual cuando no se puede cuadrar mejor. */
private const val A_LINES_MIN_FIT = 0.05
