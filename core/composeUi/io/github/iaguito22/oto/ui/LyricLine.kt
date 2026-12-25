package io.github.iaguito22.oto.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Word
import io.github.iaguito22.oto.ui.theme.OtoType
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * La línea cantada, palabra a palabra, igual en el PC (`MobileLyrics.kt`) y en el móvil (`isla/Lyrics.kt`).
 */

/** Margen a cada lado del texto para lo que crece al cantarse. */
internal val LYRIC_EDGE = 20.dp

/** Los tres tamaños de la letra: la línea, los coros y la pronunciación. */
internal class LyricStyles(val line: TextStyle, val background: TextStyle, val roman: TextStyle) {
    fun scaled(by: Float) = LyricStyles(line.scaled(by), background.scaled(by), roman.scaled(by))

    companion object {
        private val LINE = OtoType.lyric.copy(fontSize = 25.sp, lineHeight = 31.sp, letterSpacing = (-0.3).sp)
        val Default = LyricStyles(
            LINE,
            LINE.copy(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
            LINE.copy(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
        )
    }
}

internal fun TextStyle.scaled(by: Float) = copy(fontSize = fontSize * by, lineHeight = lineHeight * by)

/** Lo que dura el relevo entre frases: un 30 % de la frase, entre 420 y 1000 ms. */
internal fun handoverMs(line: Line): Int = ((line.end - line.start) * 0.3).toInt().coerceIn(420, 1000)

/**
 * Una línea. Su brillo depende de la distancia a la que suena ([dist]: 0 la actual, −1 la que acaba de terminar).
 * En el relevo ([handoverMs]) la nueva se enciende en la mitad y la que se va se apaga algo más despacio, así nunca
 * queda la letra sin frase marcada.
 *
 * [preview]: ya se compone (y mide) encendida pero pintada como apagada. [vibrato]: las letras sostenidas tiemblan un
 * poco. [layer]: lo que cada uno añade a la capa de la línea.
 */
@Composable
internal fun SungLine(
    line: Line,
    dist: Int,
    order: Int?,
    rom: String?,
    showRom: Boolean,
    clock: LyricsClock,
    measurer: TextMeasurer,
    styles: LyricStyles,
    color: Color,
    onHold: (() -> Unit)?,
    onTap: () -> Unit,
    preview: Boolean = false,
    vibrato: Boolean = false,
    contentModifier: Modifier = Modifier,
    layer: GraphicsLayerScope.() -> Unit = {},
) {
    val dur = handoverMs(line)
    val alpha = animateFloatAsState(lineAlpha(dist), tween(if (dist == 0) dur / 2 else if (dist < 0) (dur * 1.4f).toInt() else dur, easing = EaseOutQuart), label = "lineAlpha")
    val scale = animateFloatAsState(if (dist == 0) 1.03f else 1f, tween(if (dist == 0) dur else (dur * 1.2f).toInt(), easing = EaseOutQuart), label = "lineScale")
    val enter = rememberLineEnter(order)
    val lit = dist == 0 || dist == -1 || preview
    val arrangement = if (line.duet) Arrangement.End else Arrangement.Start
    val bgOnly = line.words.isEmpty()

    Column(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val e = enter.value
                this.alpha = alpha.value * e
                translationY = (1 - e) * 46.dp.toPx()
                val s = scale.value * lerp(0.965f, 1f, e)
                scaleX = s; scaleY = s
                // La capa va de borde a borde, con el margen dentro: mientras su opacidad no es 1 se pinta aparte y
                // recortada a sus límites, y la primera letra, que crece desde su centro, perdía su lado de fuera
                // (la H de «Heartbreaker»). Crece desde donde empieza el texto, no desde el borde de la capa.
                val edge = if (size.width > 0f) LYRIC_EDGE.toPx() / size.width else 0f
                transformOrigin = TransformOrigin(if (line.duet) 1f - edge else edge, 0.5f)
                layer()
            }
            .combinedClickable(remember { MutableInteractionSource() }, null, onLongClick = onHold, onClick = onTap)
            .then(contentModifier)
            .padding(horizontal = LYRIC_EDGE, vertical = 9.dp),
        horizontalAlignment = if (line.duet) Alignment.End else Alignment.Start,
    ) {
        if (!bgOnly) Words(line.words, styles.line, lit, clock, arrangement, color, measurer, letters = line.real, preview = preview, vibrato = vibrato)
        if (rom != null && !bgOnly) {
            RomanReveal(showRom) {
                val romWords = remember(rom, line) { spread(rom, line.words.first().start, line.words.last().end) }
                Words(romWords, styles.roman, lit, clock, arrangement, color.copy(alpha = 0.72f), measurer, rise = false, preview = preview, modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (line.bg.isNotEmpty()) {
            val bgStyle = remember(bgOnly, styles) { if (bgOnly) styles.line.scaled(0.8f) else styles.background }
            Words(line.bg, bgStyle, lit, clock, arrangement, color.copy(alpha = if (bgOnly) 0.9f else 0.78f), measurer,
                letters = line.real, preview = preview, vibrato = vibrato, modifier = Modifier.padding(top = if (bgOnly) 0.dp else 4.dp))
        }
    }
}

/**
 * Las palabras de una fila, que se parten entre renglones por los espacios (el japonés, letra a letra). Mientras la
 * línea está encendida cada trozo (una letra si la fuente da tiempos por palabra; si no, la sílaba) tiene su relleno y
 * su salto; apagada, cada palabra es un texto.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Words(
    words: List<Word>,
    style: TextStyle,
    lit: Boolean,
    clock: LyricsClock,
    arrangement: Arrangement.Horizontal,
    color: Color,
    measurer: TextMeasurer,
    rise: Boolean = true,
    letters: Boolean = false,
    preview: Boolean = false,
    vibrato: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val groups = remember(words) { groupsOf(words) }
    val groupTexts = remember(groups) { groups.map { g -> g.joinToString("") { it.text } } }
    val unlitStyle = remember(style, color) { style.copy(color = color) }
    val space = with(LocalDensity.current) { (style.fontSize * 0.27f).toDp() }
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = arrangement) {
        groups.forEachIndexed { idx, g ->
            val gap = if (g.last().space) Modifier.padding(end = space) else Modifier
            if (!lit) BasicText(groupTexts[idx], gap, style = unlitStyle)
            else LitWord(g, groupTexts[idx], style, color, clock, measurer, rise, letters, preview, vibrato, gap)
        }
    }
}

@Composable
private fun LitWord(
    g: List<Word>,
    text: String,
    style: TextStyle,
    color: Color,
    clock: LyricsClock,
    measurer: TextMeasurer,
    rise: Boolean,
    letters: Boolean,
    preview: Boolean,
    vibrato: Boolean,
    modifier: Modifier,
) {
    val pieces = remember(g, letters) { piecesOf(g, letters) }
    val canVibrate = remember(pieces, text, vibrato) {
        BooleanArray(pieces.size) { k -> val p = pieces[k]; vibrato && p.letter && (p.from until p.to).any { text[it].isLetterOrDigit() } }
    }
    val shapes = remember(pieces, style) { pieces.map { measurer.measure(text.substring(it.from, it.to), style, softWrap = false, maxLines = 1) } }
    var boxes by remember(pieces) { mutableStateOf<PieceBoxes?>(null) }
    val hold = g.last().end
    // Una palabra que aún no ha empezado o ya ha terminado de asentarse no cambia: así no se vuelve a dibujar en cada
    // fotograma.
    val wordTime = remember(clock, g) {
        derivedStateOf(structuralEqualityPolicy()) { clock.ms.coerceIn(g.first().start, (hold + 900L).coerceAtLeast(g.first().start)) }
    }
    val sw = min(0.085f, 0.032f + (hold - g.first().start) / 1000f * 0.03f)
    val full = remember(color) { SolidColor(color) }
    val dim = remember(color) { SolidColor(color.copy(alpha = color.alpha * 0.62f)) }
    val cachedSteps = remember(pieces.size, color) { IntArray(pieces.size) { Int.MIN_VALUE } }
    val cachedBrushes = remember(pieces.size, color) { arrayOfNulls<Brush>(pieces.size) }
    BasicText(
        text,
        modifier.drawWithContent {
            val b = boxes ?: return@drawWithContent
            val t = wordTime.value
            val lift = sw * style.fontSize.toPx() * 1.05f
            val vibXScale = .35.dp.toPx()
            val vibYScale = .7.dp.toPx()
            val minSoft = 6.dp.toPx()
            for (k in pieces.indices) {
                val p = pieces[k]
                val left = b.left[k]
                val top = b.top[k]
                val w = b.width[k]
                val h = b.height[k]
                val r = if (rise) riseOf(t, p.start, hold) else 0f
                val f = ((t - p.start).toFloat() / max(1L, p.end - p.start)).coerceIn(0f, 1f)
                val shake = letterVibrato(t, p.start, p.end, canVibrate[k])
                val brush = when {
                    f <= 0f -> if (preview) full else dim
                    f >= 1f || w <= 0.5f -> full
                    else -> {
                        // Como el CSS del tema de Spotify: el borde del relleno es un degradado del 12 % del trozo.
                        // De medio en medio píxel, para reutilizar el degradado entre fotogramas.
                        val x = fillX(f, p.weights, p.weightSum, shapes[k], w)
                        val step = (x * 2f).toInt()
                        cachedBrushes[k]?.takeIf { cachedSteps[k] == step } ?: run {
                            val soft = if (p.letter) w * 0.12f else max(minSoft, w * 0.12f)
                            Brush.horizontalGradient(
                                0f to color, ((x - soft) / w).coerceIn(0f, 1f) to color, (x / w).coerceIn(0.001f, 1f) to dim.value, 1f to dim.value,
                                startX = 0f, endX = w,
                            ).also { cachedSteps[k] = step; cachedBrushes[k] = it }
                        }
                    }
                }
                if (shake == 0f && r == 0f) {
                    drawText(shapes[k], brush, Offset(left, top), alpha = 1f)
                } else {
                    withTransform({
                        if (shake != 0f) translate(shake * vibXScale, shake * vibYScale)
                        if (r != 0f) {
                            translate(0f, -lift * r)
                            scale(1f + sw * r, 1f + sw * r, Offset(left + w / 2, top + h * 0.88f))
                        }
                        // alpha = 1 explícito: sin él, con un degradado se queda la opacidad del pintado anterior (la de la
                        // letra apagada) y la que se está rellenando salía más oscura que las demás.
                    }) { drawText(shapes[k], brush, Offset(left, top), alpha = 1f) }
                }
            }
        },
        style = style,
        onTextLayout = { boxes = boxesOf(pieces, it) },
    )
}

/** Solo vibra una letra sostenida, entrando y saliendo sin saltos durante su propio tiempo. */
internal fun letterVibrato(now: Long, start: Long, end: Long, eligible: Boolean): Float {
    if (!eligible || end - start <= 550L || now <= start + 350L || now >= end) return 0f
    val elapsed = now - start
    val fadeIn = ((elapsed - 350L) / 350f).coerceIn(0f, 1f)
    val fadeOut = ((end - now) / 200f).coerceIn(0f, 1f)
    return sin((elapsed - 350L) * (2.0 * PI * 5.2 / 1000.0)).toFloat() * fadeIn * fadeOut
}
