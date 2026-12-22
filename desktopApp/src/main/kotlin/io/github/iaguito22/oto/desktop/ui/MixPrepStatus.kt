package io.github.iaguito22.oto.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.dj.MixPrepProgress
import io.github.iaguito22.oto.dj.MixPrepStage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Estado de interfaz resuelto para la preparación o ejecución de la próxima mezcla.
 *
 * Regla de oro: nunca queda en [Preparing] si ya se está mezclando ([Mixing]), si la mezcla está
 * lista ([Ready]) o si no hay plan de mezcla ([Idle]).
 */
internal sealed interface MixPrepUiState {
    data object Idle : MixPrepUiState

    data class Mixing(val style: String?) : MixPrepUiState

    data class Ready(val nextId: String, val style: String?) : MixPrepUiState

    data class Preparing(
        val nextId: String,
        val stage: MixPrepStage?,
        val fraction: Float?,
        val stepDone: Int?,
        val stepTotal: Int?,
        val style: String?,
    ) : MixPrepUiState {
        val indeterminate: Boolean get() = fraction == null
    }
}

/**
 * Textos en español natural (con rotación calmada al estilo «pensando») y formateo numérico
 * para cada fase real de preparación de mezclas.
 */
internal object MixPrepCopy {
    /** Solo rotamos si una misma fase se alarga varios segundos. */
    const val ROTATION_INTERVAL_MS: Long = 3_600L

    private val loadingPhrases = listOf(
        "Trayendo la siguiente…",
        "Cargando el siguiente tema…",
        "Alistando el audio…",
    )

    private val analyzingPhrases = listOf(
        "Escuchando el pulso…",
        "Midiendo el compás…",
        "Leyendo la estructura…",
        "Tomando el tempo…",
    )

    private val planningPhrases = listOf(
        "Buscando el mejor cruce…",
        "Encajando los compases…",
        "Eligiendo el punto exacto…",
    )

    private val decodingPhrases = listOf(
        "Preparando los tramos…",
        "Recortando el cruce…",
        "Alineando el audio…",
    )

    private val stemsPhrases = listOf(
        "Separando voces e instrumentos…",
        "Aislando la voz y el ritmo…",
        "Limpiando las pistas…",
        "Destilando la base…",
    )

    private val renderingPhrases = listOf(
        "Esculpiendo la transición…",
        "Tejiendo el puente…",
        "Equilibrando las capas…",
        "Mezclando los niveles…",
    )

    private val armingPhrases = listOf(
        "Afinando el empalme…",
        "Ajustando el último golpe…",
        "Dejando el cruce listo…",
    )

    private val fallbackPhrases = listOf(
        "Preparando la mezcla…",
        "Escuchando el pulso…",
        "Buscando el mejor cruce…",
    )

    fun phrasesFor(stage: MixPrepStage?): List<String> = when (stage) {
        MixPrepStage.LoadingNext -> loadingPhrases
        MixPrepStage.Analyzing -> analyzingPhrases
        MixPrepStage.Planning -> planningPhrases
        MixPrepStage.DecodingSlices -> decodingPhrases
        MixPrepStage.SeparatingStems -> stemsPhrases
        MixPrepStage.RenderingBridge -> renderingPhrases
        MixPrepStage.Arming -> armingPhrases
        null -> fallbackPhrases
    }

    fun phraseAt(stage: MixPrepStage?, rotationStep: Int): String {
        val list = phrasesFor(stage)
        val idx = ((rotationStep % list.size) + list.size) % list.size
        return list[idx]
    }

    /** Etiqueta muy breve para superficies estrechas (reproductor vertical 96 dp o mini dock). */
    fun shortPhraseFor(stage: MixPrepStage?): String = when (stage) {
        MixPrepStage.LoadingNext -> "Cargando…"
        MixPrepStage.Analyzing -> "Pulso…"
        MixPrepStage.Planning -> "Cruce…"
        MixPrepStage.DecodingSlices -> "Tramos…"
        MixPrepStage.SeparatingStems -> "Voces…"
        MixPrepStage.RenderingBridge -> "Puente…"
        MixPrepStage.Arming -> "Empalme…"
        null -> "Mezcla…"
    }

    fun formatPercent(fraction: Float?): String? {
        if (fraction == null || !fraction.isFinite()) return null
        val pct = (fraction.coerceIn(0f, 1f) * 100f).roundToInt().coerceIn(0, 100)
        return "$pct %"
    }

    fun formatStep(done: Int?, total: Int?, stage: MixPrepStage?, verbose: Boolean = false): String? {
        if (done == null || total == null || total <= 0) return null
        val clamped = done.coerceIn(0, total)
        if (!verbose) return "$clamped/$total"
        return when (stage) {
            MixPrepStage.SeparatingStems -> "Tramo $clamped/$total"
            else -> "Paso $clamped/$total"
        }
    }

    fun formatCompactMeta(fraction: Float?, stepDone: Int?, stepTotal: Int?): String? {
        val step = formatStep(stepDone, stepTotal, stage = null, verbose = false)
        val pct = formatPercent(fraction)
        return when {
            step != null && pct != null -> "$step · $pct"
            pct != null -> pct
            step != null -> step
            else -> null
        }
    }

    fun readyLabel(style: String?): String = "${style?.trim()?.takeIf { it.isNotEmpty() } ?: "Mezcla"} · lista"

    fun mixingLabel(style: String?): String =
        style?.trim()?.takeIf { it.isNotEmpty() }?.let { "Mezclando · $it" } ?: "Mezclando"

    fun accessibilitySummary(
        state: MixPrepUiState.Preparing,
        phrase: String,
        effectiveFraction: Float? = state.fraction,
    ): String {
        val parts = buildList {
            add(phrase.removeSuffix("…"))
            formatStep(state.stepDone, state.stepTotal, state.stage, verbose = true)?.let(::add)
            formatPercent(effectiveFraction)?.let(::add)
        }
        return parts.joinToString(", ")
    }
}

/** Máquina de estados pura para convertir [DesktopPlayerConnection.NextMix] en [MixPrepUiState]. */
internal object MixPrepStateMachine {
    fun resolve(
        nextMix: DesktopPlayerConnection.NextMix?,
        mixing: Boolean = false,
        mirrored: Boolean = false,
    ): MixPrepUiState {
        if (mirrored) return MixPrepUiState.Idle
        if (mixing) return MixPrepUiState.Mixing(nextMix?.style)
        if (nextMix == null) return MixPrepUiState.Idle
        if (nextMix.ready) return MixPrepUiState.Ready(nextMix.nextId, nextMix.style)

        val progress = nextMix.progress?.takeIf { it.nextId == nextMix.nextId }
        val fraction = effectiveFraction(progress)
        val rawDone = progress?.stepDone
        val rawTotal = progress?.stepTotal
        val validSteps = if (rawDone != null && rawTotal != null && rawTotal > 0) {
            rawDone.coerceIn(0, rawTotal) to rawTotal
        } else null

        return MixPrepUiState.Preparing(
            nextId = nextMix.nextId,
            stage = progress?.stage,
            fraction = fraction,
            stepDone = validSteps?.first,
            stepTotal = validSteps?.second,
            style = progress?.style?.takeIf { it.isNotBlank() } ?: nextMix.style?.takeIf { it.isNotBlank() },
        )
    }

    fun effectiveFraction(progress: MixPrepProgress?): Float? {
        if (progress == null) return null
        val explicit = progress.fraction
        if (explicit != null && explicit.isFinite()) {
            return explicit.coerceIn(0f, 1f)
        }
        val done = progress.stepDone
        val total = progress.stepTotal
        if (done != null && total != null && total > 0) {
            val stageFraction = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            return MixPrepProgress.globalFraction(progress.stage, stageFraction)
        }
        return null
    }

    /**
     * Evita pequeños retrocesos visuales dentro de la misma canción entrante [nextId],
     * reiniciando inmediatamente si cambia la pareja o si llega `null`.
     */
    fun monotonicFraction(
        previousNextId: String?,
        previousFraction: Float?,
        nextId: String,
        incomingFraction: Float?,
    ): Float? {
        if (incomingFraction == null || !incomingFraction.isFinite()) {
            return if (previousNextId == nextId) previousFraction else null
        }
        val clamped = incomingFraction.coerceIn(0f, 1f)
        if (previousNextId != nextId || previousFraction == null) return clamped
        return maxOf(previousFraction, clamped)
    }

    /** Animación visual continua (pulso/shimmer ~20 Hz): solo si prepara, dibuja y tiene foco. */
    fun shouldAnimateVisuals(state: MixPrepUiState, drawing: Boolean, focused: Boolean): Boolean =
        state is MixPrepUiState.Preparing && drawing && focused

    /** Rotación calmada de frases (1 tick cada 3,6 s): solo si prepara y la ventana está visible. */
    fun shouldRotatePhrases(state: MixPrepUiState, drawing: Boolean): Boolean =
        state is MixPrepUiState.Preparing && drawing
}

private val StaticPhaseState: FloatState = object : FloatState {
    override val floatValue: Float = 0f
}

private class MonotonicHolder(var pairId: String? = null, var fraction: Float? = null)

private data class SmoothFraction(val target: Float?, val animated: Float?)

/**
 * Tic común (~17 Hz, [awaitUiTick]) para pulso y shimmer en fase de dibujo (`Canvas`).
 * Duerme en [Dispatchers.Default] para no spamear `javax.swing.Timer` en el EDT;
 * cero corrutinas activas y cero `InfiniteTransition` cuando [animating] es `false`.
 */
@Composable
private fun rememberMixPrepTicker(animating: Boolean): FloatState {
    if (!animating) return StaticPhaseState
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val t0 = System.nanoTime()
        while (true) {
            phase.floatValue = ((System.nanoTime() - t0) / 1_000_000_000.0).toFloat()
            awaitUiTick()
        }
    }
    return phase
}

@Composable
private fun rememberMixPrepPhrase(stage: MixPrepStage?, rotate: Boolean): String {
    var step by remember(stage) { mutableIntStateOf(0) }
    LaunchedEffect(stage, rotate) {
        if (!rotate) return@LaunchedEffect
        while (true) {
            withContext(Dispatchers.Default) { delay(MixPrepCopy.ROTATION_INTERVAL_MS) }
            step++
        }
    }
    return MixPrepCopy.phraseAt(stage, step)
}

@Composable
private fun rememberSmoothFraction(state: MixPrepUiState.Preparing, drawing: Boolean): SmoothFraction {
    val holder = remember { MonotonicHolder() }
    val target = remember(state.nextId, state.fraction) {
        val next = MixPrepStateMachine.monotonicFraction(holder.pairId, holder.fraction, state.nextId, state.fraction)
        holder.pairId = state.nextId
        holder.fraction = next
        next
    }
    if (target == null) return SmoothFraction(target = null, animated = null)
    if (!drawing) return SmoothFraction(target = target, animated = target)
    val animated by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 260, easing = Motion.Standard),
        label = "mixPrepFraction",
    )
    return SmoothFraction(target = target, animated = animated)
}

/**
 * Glifo tipo «pensando» (chispa de 4 puntas con resplandor suave).
 * Reutiliza [Path] y lee [phase] dentro del bloque `Canvas` para provocar cero asignaciones
 * y cero recomposiciones.
 */
@Composable
private fun MixPrepSpark(
    accent: Color,
    phase: FloatState,
    animating: Boolean,
    size: Dp = 12.dp,
    modifier: Modifier = Modifier,
) {
    val coreColor = remember(accent) { lerp(accent, Color.White, 0.35f) }
    val starPath = remember { Path() }
    Canvas(modifier.size(size)) {
        val t = if (animating) phase.floatValue else 0f
        val pulse = if (animating) (0.76f + 0.24f * (0.5f - 0.5f * cos(t * 2.6f))) else 0.9f
        val angle = if (animating) (sin(t * 1.15f) * 14f) else 0f
        val r = this.size.minDimension * 0.46f * (0.90f + 0.10f * pulse)
        val inner = r * 0.32f
        val cx = this.size.width * 0.5f
        val cy = this.size.height * 0.5f

        drawCircle(
            color = accent.copy(alpha = 0.22f * pulse),
            radius = this.size.minDimension * 0.52f,
            center = Offset(cx, cy),
        )
        rotate(degrees = angle, pivot = Offset(cx, cy)) {
            starPath.reset()
            starPath.moveTo(cx, cy - r)
            starPath.quadraticTo(cx, cy - inner, cx + r, cy)
            starPath.quadraticTo(cx + inner, cy, cx, cy + r)
            starPath.quadraticTo(cx, cy + inner, cx - r, cy)
            starPath.quadraticTo(cx - inner, cy, cx, cy - r)
            starPath.close()
            drawPath(starPath, color = coreColor.copy(alpha = (0.72f + 0.28f * pulse).coerceIn(0f, 1f)))
        }
    }
}

/**
 * Barra de progreso suave con relleno determinado (`0f..1f`) o shimmer indeterminado sutil.
 * Lee [phase] solo en `Canvas` (0 recomposiciones, 0 coste cuando `!animating`).
 */
@Composable
private fun MixPrepProgressBar(
    fraction: Float?,
    accent: Color,
    phase: FloatState,
    animating: Boolean,
    height: Dp = 3.dp,
    modifier: Modifier = Modifier,
) {
    val trackColor = Color.White.copy(alpha = 0.09f)
    val fillStart = remember(accent) { accent.copy(alpha = 0.72f) }
    val fillEnd = remember(accent) { lerp(accent, Color.White, 0.28f) }
    val glintColor = Color.White.copy(alpha = 0.45f)

    Canvas(modifier.height(height).clip(CircleShape)) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val radius = CornerRadius(h * 0.5f, h * 0.5f)
        drawRoundRect(color = trackColor, cornerRadius = radius)

        if (fraction != null) {
            val clamped = fraction.coerceIn(0f, 1f)
            val fillW = (w * clamped).coerceAtLeast(if (clamped > 0f) h else 0f)
            if (fillW > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(listOf(fillStart, fillEnd), startX = 0f, endX = fillW),
                    size = Size(fillW, h),
                    cornerRadius = radius,
                )
                if (animating && fillW > h * 2.5f) {
                    val sweepSpan = (w * 0.28f).coerceAtLeast(h * 3f)
                    val cycle = (phase.floatValue * 0.58f) % 1f
                    val centerX = -sweepSpan * 0.5f + cycle * (fillW + sweepSpan)
                    val x0 = (centerX - sweepSpan * 0.5f).coerceAtLeast(0f)
                    val x1 = (centerX + sweepSpan * 0.5f).coerceAtMost(fillW)
                    if (x1 > x0 + 1f) {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                listOf(Color.Transparent, glintColor, Color.Transparent),
                                startX = centerX - sweepSpan * 0.5f,
                                endX = centerX + sweepSpan * 0.5f,
                            ),
                            topLeft = Offset(x0, 0f),
                            size = Size(x1 - x0, h),
                            cornerRadius = radius,
                        )
                    }
                }
            }
        } else {
            val bandW = (w * 0.44f).coerceAtLeast(h * 4f)
            val centerX = if (animating) {
                val u = (phase.floatValue * 0.52f) % 1f
                // Easing suave sin saltos bruscos
                val eased = 0.5f - 0.5f * cos(u * PI.toFloat())
                -bandW * 0.35f + eased * (w + bandW * 0.7f)
            } else {
                w * 0.5f
            }
            val startX = (centerX - bandW * 0.5f).coerceAtLeast(0f)
            val endX = (centerX + bandW * 0.5f).coerceAtMost(w)
            if (endX > startX + 1f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color.Transparent, accent.copy(alpha = 0.90f), fillEnd, accent.copy(alpha = 0.90f), Color.Transparent),
                        startX = centerX - bandW * 0.5f,
                        endX = centerX + bandW * 0.5f,
                    ),
                    topLeft = Offset(startX, 0f),
                    size = Size(endX - startX, h),
                    cornerRadius = radius,
                )
            }
        }
    }
}

@Composable
private fun AnimatedMixPhrase(
    phrase: String,
    style: androidx.compose.ui.text.TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = phrase,
        transitionSpec = {
            (fadeIn(tween(220, delayMillis = 40, easing = Motion.EmphasizedDecelerate)) +
                slideInVertically(tween(240, easing = Motion.EmphasizedDecelerate)) { it / 3 }) togetherWith
                (fadeOut(tween(140, easing = Motion.Standard)) +
                    slideOutVertically(tween(160, easing = Motion.Standard)) { -it / 3 }) using
                SizeTransform(clip = false)
        },
        modifier = modifier,
        label = "mixPrepPhrase",
    ) { text ->
        Text(
            text = text,
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Panel «Ahora suena» de Una ventana (`SingleDesktop.kt`):
 * - Si está mezclando: `SoundBars` + estilo.
 * - Si está preparando: tarjeta compacta y viva con chispa «pensando», frase en español, porcentaje
 *   tabular y barra de progreso suave.
 * - Si está inactivo o lista: no ocupa espacio ni mantiene efectos vivos.
 */
@Composable
internal fun MixPrepPanelStatus(
    state: MixPrepUiState,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    when (state) {
        MixPrepUiState.Idle, is MixPrepUiState.Ready -> return
        is MixPrepUiState.Mixing -> {
            Row(
                modifier = modifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                SoundBars(16.dp, accent, decorative = true)
                Text(
                    MixPrepCopy.mixingLabel(state.style),
                    style = OtoType.rowSub.copy(fontSize = 12.sp),
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        is MixPrepUiState.Preparing -> {
            val drawing = LocalWindowDrawing.current
            val focused = LocalWindowInfo.current.isWindowFocused
            val animating = MixPrepStateMachine.shouldAnimateVisuals(state, drawing, focused)
            val rotating = MixPrepStateMachine.shouldRotatePhrases(state, drawing)
            val phase = rememberMixPrepTicker(animating)
            val phrase = rememberMixPrepPhrase(state.stage, rotating)
            val smooth = rememberSmoothFraction(state, drawing)
            val percent = MixPrepCopy.formatPercent(smooth.target)
            val stepText = MixPrepCopy.formatStep(state.stepDone, state.stepTotal, state.stage, verbose = true)
            val subtitle = listOfNotNull(state.style, stepText).joinToString(" · ").takeIf { it.isNotEmpty() }
            val shape = RoundedCornerShape(11.dp)

            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(
                        Brush.horizontalGradient(
                            listOf(accent.copy(alpha = 0.13f), Color.White.copy(alpha = 0.05f)),
                        ),
                    )
                    .border(1.dp, accent.copy(alpha = 0.24f), shape)
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .semantics(mergeDescendants = true) {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = MixPrepCopy.accessibilitySummary(state, phrase, smooth.target)
                    },
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MixPrepSpark(accent = accent, phase = phase, animating = animating, size = 13.dp)
                    AnimatedMixPhrase(
                        phrase = phrase,
                        style = OtoType.rowSub.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = Color.White.copy(alpha = 0.92f),
                        modifier = Modifier.weight(1f),
                    )
                    if (percent != null) {
                        Text(
                            text = percent,
                            style = OtoType.label.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum",
                            ),
                            color = accent,
                            maxLines = 1,
                        )
                    }
                }
                MixPrepProgressBar(
                    fraction = smooth.animated,
                    accent = accent,
                    phase = phase,
                    animating = animating,
                    height = 3.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = OtoType.rowSub.copy(fontSize = 10.5.sp, fontFeatureSettings = "tnum"),
                        color = Color.White.copy(alpha = 0.56f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Insignia para la cola normal y el puesto 01 del DJ (`DesktopMenuSheet.kt` / `DjSlotRowDesktop`).
 * Mientras prepara muestra estado «pensando» + progreso real + barra fina; al terminar cambia con
 * transición suave a «Estilo · lista» y suelta cualquier ticker.
 */
@Composable
internal fun MixPrepQueueBadge(
    mix: DesktopPlayerConnection.NextMix,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val state = remember(mix) { MixPrepStateMachine.resolve(mix, mixing = false) }
    val ready = state is MixPrepUiState.Ready
    val fg by animateColorAsState(if (ready) accent else Color.White.copy(alpha = 0.84f), tween(220), label = "mixBadgeFg")
    val bg by animateColorAsState(if (ready) accent.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.07f), tween(220), label = "mixBadgeBg")
    val border by animateColorAsState(if (ready) accent.copy(alpha = 0.24f) else accent.copy(alpha = 0.20f), tween(220), label = "mixBadgeBorder")
    val shape = RoundedCornerShape(if (ready) 999.dp else 10.dp)

    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .animateContentSize(spring(dampingRatio = 0.82f, stiffness = 480f)),
    ) {
        when (state) {
            is MixPrepUiState.Ready -> {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(MobileIcons.graphicEq, null, tint = fg, modifier = Modifier.size(11.dp))
                    Text(
                        text = MixPrepCopy.readyLabel(state.style),
                        style = OtoType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            is MixPrepUiState.Preparing -> {
                val drawing = LocalWindowDrawing.current
                val focused = LocalWindowInfo.current.isWindowFocused
                val animating = MixPrepStateMachine.shouldAnimateVisuals(state, drawing, focused)
                val rotating = MixPrepStateMachine.shouldRotatePhrases(state, drawing)
                val phase = rememberMixPrepTicker(animating)
                val phrase = rememberMixPrepPhrase(state.stage, rotating)
                val smooth = rememberSmoothFraction(state, drawing)
                val meta = MixPrepCopy.formatCompactMeta(smooth.target, state.stepDone, state.stepTotal)

                Column(
                    modifier = Modifier
                        .widthIn(min = 148.dp, max = 260.dp)
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = MixPrepCopy.accessibilitySummary(state, phrase, smooth.target)
                        },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        MixPrepSpark(accent = accent, phase = phase, animating = animating, size = 10.dp)
                        AnimatedMixPhrase(
                            phrase = phrase,
                            style = OtoType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.01.sp),
                            color = fg,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (meta != null) {
                            Text(
                                text = meta,
                                style = OtoType.label.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = accent,
                                maxLines = 1,
                            )
                        }
                    }
                    MixPrepProgressBar(
                        fraction = smooth.animated,
                        accent = accent,
                        phase = phase,
                        animating = animating,
                        height = 2.dp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            else -> Unit
        }
    }
}

/**
 * Indicador compacto para `PlayerSurface.kt` (Modular `Full` y `Horizontal`) y `SingleDesktop` Mini.
 * - `compact = false`: línea con chispa, frase viva, porcentaje y mini barra debajo (flota en `Full`).
 * - `compact = true`: una sola fila muy baja con chispa, frase, porcentaje y barrita inline (`Horizontal` y Mini).
 */
@Composable
internal fun MixPrepCompactStrip(
    state: MixPrepUiState,
    accent: Color,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
    bar: Boolean = true,
    shortPhrase: String? = null,
) {
    when (state) {
        is MixPrepUiState.Mixing -> {
            Row(
                modifier = modifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SoundBars(12.dp, accent, decorative = true)
                Text(
                    text = MixPrepCopy.mixingLabel(state.style),
                    style = OtoType.rowSub.copy(fontSize = 11.sp),
                    color = accent.copy(alpha = 0.94f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        is MixPrepUiState.Preparing -> {
            val drawing = LocalWindowDrawing.current
            val focused = LocalWindowInfo.current.isWindowFocused
            val animating = MixPrepStateMachine.shouldAnimateVisuals(state, drawing, focused)
            val rotating = MixPrepStateMachine.shouldRotatePhrases(state, drawing)
            val phase = rememberMixPrepTicker(animating)
            val phrase = rememberMixPrepPhrase(state.stage, rotating)
            val smooth = rememberSmoothFraction(state, drawing)
            val percent = MixPrepCopy.formatPercent(smooth.target)

            if (compact) {
                Row(
                    modifier = modifier.semantics(mergeDescendants = true) {
                        contentDescription = MixPrepCopy.accessibilitySummary(state, phrase, smooth.target)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    MixPrepSpark(accent = accent, phase = phase, animating = animating, size = 10.dp)
                    if (shortPhrase != "") AnimatedMixPhrase(
                        phrase = shortPhrase ?: phrase,
                        style = OtoType.rowSub.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                        color = accent.copy(alpha = 0.94f),
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (percent != null) {
                        Text(
                            text = percent,
                            style = OtoType.label.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                            color = Color.White.copy(alpha = 0.80f),
                            maxLines = 1,
                        )
                    }
                    if (bar || percent == null) MixPrepProgressBar(
                        fraction = smooth.animated,
                        accent = accent,
                        phase = phase,
                        animating = animating,
                        height = 2.dp,
                        modifier = Modifier.width(34.dp),
                    )
                }
            } else {
                Column(
                    modifier = modifier.semantics(mergeDescendants = true) {
                        contentDescription = MixPrepCopy.accessibilitySummary(state, phrase, smooth.target)
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        MixPrepSpark(accent = accent, phase = phase, animating = animating, size = 10.dp)
                        AnimatedMixPhrase(
                            phrase = phrase,
                            style = OtoType.rowSub.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                            color = accent.copy(alpha = 0.94f),
                            modifier = Modifier.widthIn(max = 190.dp),
                        )
                        if (percent != null) {
                            Text(
                                text = percent,
                                style = OtoType.label.copy(fontSize = 10.5.sp, fontFeatureSettings = "tnum"),
                                color = Color.White.copy(alpha = 0.82f),
                                maxLines = 1,
                            )
                        }
                    }
                    MixPrepProgressBar(
                        fraction = smooth.animated,
                        accent = accent,
                        phase = phase,
                        animating = animating,
                        height = 2.5.dp,
                        modifier = Modifier.width(132.dp),
                    )
                }
            }
        }
        else -> Unit
    }
}

/**
 * Versión ultra-compacta para `PlayerForm.Vertical` (ancho mínimo 96 dp).
 */
@Composable
internal fun MixPrepVerticalStatus(
    state: MixPrepUiState.Preparing,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val drawing = LocalWindowDrawing.current
    val focused = LocalWindowInfo.current.isWindowFocused
    val animating = MixPrepStateMachine.shouldAnimateVisuals(state, drawing, focused)
    val phase = rememberMixPrepTicker(animating)
    val smooth = rememberSmoothFraction(state, drawing)
    val label = MixPrepCopy.formatPercent(smooth.target) ?: MixPrepCopy.shortPhraseFor(state.stage)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = MixPrepCopy.accessibilitySummary(state, MixPrepCopy.phraseAt(state.stage, 0), smooth.target)
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MixPrepSpark(accent = accent, phase = phase, animating = animating, size = 9.dp)
            Text(
                text = label,
                style = OtoType.label.copy(fontSize = 10.5.sp, fontFeatureSettings = "tnum"),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        MixPrepProgressBar(
            fraction = smooth.animated,
            accent = accent,
            phase = phase,
            animating = animating,
            height = 2.dp,
            modifier = Modifier.fillMaxWidth(0.76f),
        )
    }
}
