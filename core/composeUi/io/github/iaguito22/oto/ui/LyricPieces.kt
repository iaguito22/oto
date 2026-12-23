package io.github.iaguito22.oto.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import kotlinx.coroutines.delay
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Word
import io.github.iaguito22.oto.ui.theme.Motion
import java.text.BreakIterator
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * Lo que la letra sincronizada del PC (`MobileLyrics.kt`) y la del móvil (`isla/Lyrics.kt`) hacen exactamente igual:
 * filas, reparto en palabras y letras, relleno y pausas. Cada una pone encima su desplazamiento, sus colores y su foco.
 */

private const val GAP_MS = 6000L
private const val GAP_INTRO_MS = 3500L

/** Lo que tarda la pronunciación en desplegarse. */
internal const val ROM_MS = 420

/** El reloj de la letra: la posición del reproductor interpolada por fotograma, para que nada vaya a saltos. */
@Stable
internal class LyricsClock {
    var ms by mutableLongStateOf(0L)
}

/** Una fila de la letra: una línea cantada o una pausa larga (tres puntos). */
internal sealed interface LyricRow {
    val start: Long
    val end: Long

    data class Sung(val line: Line) : LyricRow {
        override val start get() = line.start
        override val end get() = line.end
    }

    data class Gap(override val start: Long, override val end: Long) : LyricRow
}

internal fun rowsOf(lines: List<Line>): List<LyricRow> = buildList {
    val first = lines.firstOrNull() ?: return@buildList
    if (first.start > GAP_INTRO_MS) add(LyricRow.Gap(0, first.start))
    lines.forEachIndexed { i, l ->
        add(LyricRow.Sung(l))
        val next = lines.getOrNull(i + 1) ?: return@forEachIndexed
        val sungEnd = max(l.words.lastOrNull()?.end ?: l.end, l.bg.lastOrNull()?.end ?: 0)
        if (next.start - sungEnd > GAP_MS) add(LyricRow.Gap(sungEnd + 400, next.start))
    }
}

/** La pronunciación se rellena a la vez que la voz: de su primera a su última sílaba, repartida por letras. */
internal fun spread(text: String, start: Long, end: Long): List<Word> {
    val parts = text.split(' ').filter { it.isNotEmpty() }
    val total = parts.sumOf { it.length }.coerceAtLeast(1)
    var acc = 0
    return parts.mapIndexed { i, p ->
        val s = start + (end - start) * acc / total
        acc += p.length
        Word(s, start + (end - start) * acc / total, p, i < parts.lastIndex)
    }
}

// Una palabra puede venir en varias sílabas: van juntas (no se parten) hasta el espacio. El japonés y el chino
// se pueden partir en cualquier sitio.
// Una palabra en katakana partida en sílabas («ミス» «テリ» «アス») tampoco se parte.
private val CJK_CHAR = Regex("[\\u3040-\\u30ff\\u3400-\\u9fff\\uac00-\\ud7af]")
private val KATAKANA = Regex("^[\\u30a0-\\u30ff]+$")

internal fun groupsOf(words: List<Word>): List<List<Word>> {
    val out = ArrayList<List<Word>>()
    var cur = ArrayList<Word>()
    words.forEachIndexed { i, w ->
        cur += w
        val next = words.getOrNull(i + 1)
        val katakanaWord = next != null && KATAKANA.matches(w.text) && KATAKANA.matches(next.text)
        if (w.space || (CJK_CHAR.containsMatchIn(w.text) && !katakanaWord)) { out += cur; cur = ArrayList() }
    }
    if (cur.isNotEmpty()) out += cur
    return out
}

/**
 * Un trozo de una palabra encendida: una letra (con [letter]) o una sílaba entera. [from] y [to] son su sitio en el
 * texto de la palabra; [weights], lo que pesa cada carácter al rellenarse (los signos poco).
 */
internal class Piece(val from: Int, val to: Int, val start: Long, val end: Long, val weights: FloatArray, val weightSum: Float, val letter: Boolean)

private val ONE_WEIGHT = floatArrayOf(1f)

/**
 * Los trozos de una palabra. Con [letters], cada sílaba se reparte en letras como en el tema de Spotify del PC: los
 * signos pesan poco y, si la sílaba se alarga, la última letra se queda con el resto. El japonés, el chino y el
 * coreano, y lo de un solo carácter, no se parten.
 */
internal fun piecesOf(g: List<Word>, letters: Boolean): List<Piece> {
    val out = ArrayList<Piece>()
    var offset = 0
    for (w in g) {
        val text = w.text
        val d = max(1L, w.end - w.start)
        val ws = FloatArray(text.length) { if (text[it].isLetterOrDigit()) 1f else 0.3f }
        if (d > 800 && ws.isNotEmpty()) ws[ws.lastIndex] *= 1 + min(2.5f, (d - 800) / 600f)
        val marks = graphemes(text)
        if (!letters || marks.size < 3 || CJK_CHAR.containsMatchIn(text)) {
            if (text.isNotEmpty()) out += Piece(offset, offset + text.length, w.start, w.end, ws, ws.sum(), letter = false)
        } else {
            // Una letra con su tilde aparte (dos caracteres) pesa lo de su base, y el estirón de la última va con ella.
            val pw = FloatArray(marks.size - 1) { k -> (marks[k] until marks[k + 1]).maxOf { ws[it] } }
            val sum = pw.sum()
            var acc = 0f
            for (k in pw.indices) {
                val s = w.start + (d * acc / sum).toLong()
                acc += pw[k]
                out += Piece(offset + marks[k], offset + marks[k + 1], s, w.start + (d * acc / sum).toLong(), ONE_WEIGHT, 1f, letter = true)
            }
        }
        offset += text.length
    }
    return out
}

/** Dónde empieza cada letra tal como se ve (una «é» escrita como «e» + tilde es una), y el final. */
private fun graphemes(text: String): IntArray {
    // Camino rápido sin BreakIterator para texto BMP simple sin marcas combinatorias ni pares sustitutos.
    var simple = true
    for (i in 0 until text.length) {
        val c = text[i].code
        if (c > 0x02FF || c in 0x0300..0x036F) { simple = false; break }
    }
    if (simple) return IntArray(text.length + 1) { it }
    val bi = BreakIterator.getCharacterInstance().apply { setText(text) }
    val list = ArrayList<Int>(text.length + 1)
    var pos = bi.first()
    while (pos != BreakIterator.DONE) { list.add(pos); pos = bi.next() }
    return list.toIntArray()
}

internal class PieceBoxes(val left: FloatArray, val top: FloatArray, val width: FloatArray, val height: FloatArray)

/** El sitio de cada trozo de [pieces] dentro de la palabra ya medida. */
internal fun boxesOf(pieces: List<Piece>, layout: TextLayoutResult): PieceBoxes {
    val first = pieces.map { layout.getBoundingBox(it.from) }
    return PieceBoxes(
        left = FloatArray(pieces.size) { first[it].left },
        top = FloatArray(pieces.size) { first[it].top },
        width = FloatArray(pieces.size) { k ->
            val p = pieces[k]
            (if (p.to - 1 == p.from) first[k].right else layout.getBoundingBox(p.to - 1).right) - first[k].left
        },
        height = FloatArray(pieces.size) { first[it].height },
    )
}

/** Cuánto ha saltado (0..1, con rebote) un trozo que empieza en [start] de una palabra que se suelta en [hold]. */
internal fun riseOf(t: Long, start: Long, hold: Long): Float {
    if (t < start) return 0f
    val ud = (hold - start).coerceIn(120, 420)
    val up = if (t < start + ud) Overshoot.transform((t - start) / ud.toFloat()) else 1f
    return up * if (t > hold) 1f - EaseOutExpo.transform(((t - hold) / 900f).coerceIn(0f, 1f)) else 1f
}

/** El brillo de una línea según a cuántas está de la que suena (negativo: ya pasó). */
internal fun lineAlpha(dist: Int): Float = when {
    dist == 0 -> 1f
    dist < 0 -> 0.34f
    dist == 1 -> 0.62f
    dist == 2 -> 0.42f
    dist == 3 -> 0.3f
    else -> 0.24f
}

/** Al abrir la letra las líneas suben en cascada desde la activa ([order]: su turno; null, ya en su sitio). */
@Composable
internal fun rememberLineEnter(order: Int?): Animatable<Float, AnimationVector1D> {
    val enter = remember { Animatable(if (order == null) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (order == null) return@LaunchedEffect
        delay(30L + 70L * order.coerceIn(0, 6))
        enter.animateTo(1f, tween(820, easing = EaseOutExpo))
    }
    return enter
}

/** La pronunciación se despliega (o se pliega) bajo su línea, en vez de aparecer de golpe. */
@Composable
internal fun RomanReveal(shown: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        shown,
        enter = expandVertically(tween(ROM_MS, easing = EaseOutQuart), expandFrom = Alignment.Top) + fadeIn(tween(ROM_MS, delayMillis = ROM_MS / 4)),
        exit = shrinkVertically(tween(ROM_MS, easing = EaseOutQuart), shrinkTowards = Alignment.Top) + fadeOut(tween(ROM_MS / 2)),
    ) { content() }
}

/** Hasta dónde llega el relleno dentro del trozo, en px: el progreso repartido por letras según su peso. */
internal fun fillX(f: Float, weights: FloatArray, weightSum: Float, layout: TextLayoutResult, width: Float): Float {
    val target = f * weightSum
    var acc = 0f
    for (i in weights.indices) {
        if (acc + weights[i] >= target) {
            val box = layout.getBoundingBox(i)
            val frac = if (weights[i] > 0) (target - acc) / weights[i] else 1f
            return lerp(box.left, box.right, frac) + 0.12f * width * f
        }
        acc += weights[i]
    }
    return width * 1.12f
}

/** Una pausa larga: tres puntos que se llenan poco a poco y respiran; solo ocupan sitio mientras suena la pausa. */
@Composable
internal fun GapDots(gap: LyricRow.Gap, active: Boolean, clock: LyricsClock, color: Color) {
    val h by animateDpAsState(if (active) 46.dp else 0.dp, tween(Motion.SPATIAL_FAST, easing = Motion.Standard), label = "gap")
    val shown by animateFloatAsState(if (active) 1f else 0f, tween(Motion.SPATIAL_FAST), label = "gapAlpha")
    Box(
        Modifier
            .size(64.dp, h)
            .graphicsLayer { alpha = shown }
            .drawBehind {
                if (!active && shown == 0f) return@drawBehind
                val t = clock.ms
                val p = ((t - gap.start).toFloat() / max(1L, gap.end - gap.start)).coerceIn(0f, 1f)
                // Al final se encogen de golpe, como quien toma aire antes de la frase.
                val out = ((gap.end - t) / 420f).coerceIn(0f, 1f)
                val breathe = 1f + 0.08f * sin(t / 1000f * 2f * PI.toFloat() * 0.8f)
                val r = 5.dp.toPx() * breathe * lerp(0.4f, 1f, out)
                val step = 18.dp.toPx()
                for (k in 0..2) {
                    val fk = ((p * 3f) - k).coerceIn(0f, 1f)
                    drawCircle(color.copy(alpha = lerp(0.28f, 1f, fk)), r, Offset(r + 4.dp.toPx() + k * step, size.height / 2))
                }
            },
    )
}

internal val EaseOutQuart = CubicBezierEasing(0.25f, 1f, 0.5f, 1f)
internal val EaseOutExpo = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
internal val Overshoot = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
