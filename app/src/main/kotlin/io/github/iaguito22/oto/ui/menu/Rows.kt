package io.github.iaguito22.oto.ui.menu

import io.github.iaguito22.oto.LoadProblem
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import android.os.SystemClock
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.ui.RetryingImage
import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.playback.resize
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space

fun SongItem.subtitle() = buildString {
    append(artists.joinToString { it.name })
    duration?.let { append(" · %d:%02d".format(it / 60, it % 60)) }
}

private val RowShapeSm = RoundedCornerShape(Radius.sm)
private val RowShapeMd = RoundedCornerShape(Radius.md)
private val RowShapeLg = RoundedCornerShape(Radius.lg)
private val PillTextStyle = OtoType.rowTitle.copy(fontSize = OtoType.rowSub.fontSize * 1.08f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SongRow(
    title: String,
    subtitle: String,
    artwork: String?,
    current: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    round: Boolean = false,
    downloaded: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    /** En lugar de la carátula (una búsqueda reciente lleva su reloj). */
    lead: (@Composable () -> Unit)? = null,
) {
    val c = Oto.colors
    Row(
        modifier
            .fillMaxWidth()
            .clip(RowShapeLg)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = c.text),
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(horizontal = Space.sm, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (lead != null) lead() else Art(artwork, 44.dp, if (round) 44.dp else Radius.sm)
        Spacer(Modifier.width(Space.md))
        Column(Modifier.weight(1f)) {
            Text(title, style = OtoType.rowTitle, color = if (current) c.accent else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty() || downloaded) Row(verticalAlignment = Alignment.CenterVertically) {
                // Descargada: una flecha pequeña delante, como en Spotify.
                if (downloaded) {
                    Icon(painterResource(io.github.iaguito22.oto.R.drawable.ic_download_for_offline), "Descargada", Modifier.size(14.dp), tint = c.accent)
                    Spacer(Modifier.width(4.dp))
                }
                Text(subtitle, style = OtoType.rowSub, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (current) {
            Spacer(Modifier.width(Space.sm))
            NowBars(LocalPlaying.current, c.accent)
        }
        if (trailing != null) {
            Spacer(Modifier.width(Space.xs))
            trailing()
        }
    }
}

/** Si lo que suena está sonando (y no en pausa): las barras de la que suena se mueven solo entonces. */
val LocalPlaying = compositionLocalOf { false }

/**
 * Las barras de «esta es la que suena»: botan mientras suena, cada una a su ritmo, y en pausa se quedan bajas y
 * quietas. Se mueven en el dibujo, sin recomponer la fila, en su propia capa y a ~30 fps ([withSlowFrameNanos]):
 * a 120 Hz obligaban a pintar la hoja entera (cristal incluido) en cada fotograma mientras sonaba algo.
 */
@Composable
fun NowBars(playing: Boolean, color: Color, modifier: Modifier = Modifier) {
    val bars = remember { List(3) { mutableFloatStateOf(0.3f) } }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(playing, lifecycleOwner) {
        if (!playing) {
            bars.forEach { bar -> launch { bar.glideTo(0.3f, 260) } }
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            bars.forEachIndexed { i, bar ->
                launch {
                    delay(i * 70L)
                    while (true) {
                        // Entre un 25 % y el alto entero, cada vez distinto, como un vúmetro.
                        bar.glideTo(0.25f + Random.nextFloat() * 0.75f, 170 + Random.nextInt(170))
                    }
                }
            }
        }
    }
    Box(
        modifier.size(16.dp).graphicsLayer().drawBehind {
            val w = 3.dp.toPx()
            val gap = (size.width - 3 * w) / 2
            bars.forEachIndexed { i, bar ->
                val h = size.height * bar.floatValue
                drawRoundRect(color, Offset(i * (w + gap), size.height - h), Size(w, h), CornerRadius(w / 2))
            }
        },
    )
}

/** Lleva la barra a [target] en [ms] con la curva estándar, a ~30 fps. */
private suspend fun MutableFloatState.glideTo(target: Float, ms: Int) {
    val from = floatValue
    var start = -1L
    while (true) {
        val done = withSlowFrameNanos { now ->
            // El primer tic ya avanza: si no, cada tramo empezaba con un fotograma quieto.
            if (start < 0) start = now - SLOW_FRAME_MS * 1_000_000L
            val f = ((now - start) / 1e6f / ms).coerceIn(0f, 1f)
            floatValue = from + (target - from) * Motion.Standard.transform(f)
            f >= 1f
        }
        if (done) return
    }
}

/**
 * Un fotograma para las animaciones de reposo (el vinilo del DJ, las barras de la que suena): ~30 fps, en los mismos
 * tics para todas, así caen en el mismo fotograma en vez de pedir uno cada una. Con una hoja abierta cada fotograma
 * vuelve a pintar la pantalla entera; a 120 Hz era casi todo el trabajo de la GPU en reposo.
 */
internal suspend fun <R> withSlowFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
    delay(SLOW_FRAME_MS - SystemClock.uptimeMillis() % SLOW_FRAME_MS)
    return withFrameNanos(onFrame)
}

internal const val SLOW_FRAME_MS = 33L

/** Carátula con el hueco ya pintado mientras carga, para que nada salte. */
@Composable
fun Art(url: String?, size: Dp, radius: Dp, modifier: Modifier = Modifier) {
    val c = Oto.colors
    val shape = when {
        radius >= size / 2 -> CircleShape
        radius == Radius.sm -> RowShapeSm
        radius == Radius.md -> RowShapeMd
        radius == Radius.lg -> RowShapeLg
        else -> remember(radius) { RoundedCornerShape(radius) }
    }
    // El mosaico ya recorta y pinta el fondo de sus cuatro imágenes.
    val frame = if (radius == 0.dp) modifier.size(size) else modifier.size(size).clip(shape).background(c.field)
    if (url.isNullOrBlank()) {
        Box(frame, contentAlignment = Alignment.Center) {
            Icon(painterResource(io.github.iaguito22.oto.R.drawable.ic_queue_music), null, Modifier.size(size * .44f), tint = c.textFaint)
        }
        return
    }
    RetryingImage(
        model = url.resize((size.value * 3).toInt()),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = frame,
    )
}

/** Pulso común a ~30 fps para los esqueletos de carga, leído en fase de dibujo sin capa intermedia. */
@Composable
private fun rememberSkeletonAlpha(): MutableFloatState {
    val active = LocalPlaying.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val alpha = remember { mutableFloatStateOf(0.75f) }
    LaunchedEffect(active, lifecycle) {
        if (!active) { alpha.floatValue = 0.75f; return@LaunchedEffect }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val start = withFrameNanos { it }
            while (true) {
                withSlowFrameNanos { now ->
                    val cycle = ((now - start) / 1e6f) % 1800f
                    val f = if (cycle < 900f) cycle / 900f else (1800f - cycle) / 900f
                    alpha.floatValue = 0.5f + 0.5f * Motion.Standard.transform(f)
                }
            }
        }
    }
    return alpha
}

/** Lo que ocupa el sitio de una lista mientras llega: bloques que respiran, sin girar nada. */
@Composable
fun Skeleton(rows: Int = 6, modifier: Modifier = Modifier) {
    val c = Oto.colors
    val a = rememberSkeletonAlpha()
    Column(modifier.graphicsLayer { alpha = a.floatValue; compositingStrategy = CompositingStrategy.ModulateAlpha }, verticalArrangement = Arrangement.spacedBy(Space.md)) {
        repeat(rows) { i ->
            Row(Modifier.padding(horizontal = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RowShapeSm).background(c.field))
                Spacer(Modifier.width(Space.md))
                Column {
                    Box(Modifier.height(12.dp).fillMaxWidth(0.55f + 0.08f * (i % 3)).clip(CircleShape).background(c.field))
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.height(10.dp).fillMaxWidth(0.32f + 0.06f * (i % 2)).clip(CircleShape).background(c.field))
                }
            }
        }
    }
}

/**
 * Lo que ocupa el sitio de unos carruseles mientras llegan: título y tres tarjetas que respiran, con la forma de lo
 * que va a llegar (antes eran filas de lista, y al llegar todo saltaba).
 */
@Composable
fun ShelfSkeleton(shelves: Int, modifier: Modifier = Modifier) {
    val c = Oto.colors
    val a = rememberSkeletonAlpha()
    Column(modifier.graphicsLayer { alpha = a.floatValue; compositingStrategy = CompositingStrategy.ModulateAlpha }) {
        repeat(shelves) {
            // Como SectionTitle: 16 arriba, 8 abajo y una línea de 23.
            Box(Modifier.padding(start = Space.lg, top = Space.lg + 4.dp, bottom = Space.sm + 4.dp).height(15.dp).fillMaxWidth(0.42f).clip(CircleShape).background(c.field))
            // Como un carrusel de Card: más ancho que la pantalla, la tercera asoma.
            Row(Modifier.horizontalScroll(rememberScrollState(), enabled = false).padding(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                repeat(3) {
                    Column(Modifier.width(140.dp + Space.md).padding(Space.xs + 2.dp)) {
                        Box(Modifier.size(140.dp).clip(RowShapeMd).background(c.field))
                        Spacer(Modifier.height(Space.sm + 2.dp))
                        Box(Modifier.height(12.dp).fillMaxWidth(0.8f).clip(CircleShape).background(c.field))
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.height(10.dp).fillMaxWidth(0.55f).clip(CircleShape).background(c.field))
                    }
                }
            }
        }
    }
}

/**
 * En la esquina de la portada de una lista descargada: un aro que se llena mientras baja ([done] de [total]) y, al
 * acabar, la marca de descargada.
 */
@Composable
fun DownloadMark(done: Int, total: Int, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    val c = Oto.colors
    val p = animateFloatAsState(if (total == 0) 1f else (done.toFloat() / total).coerceIn(0f, 1f), tween(Motion.SPATIAL, easing = Motion.Standard), label = "downloadMark")
    Box(modifier.size(size).clip(CircleShape).background(c.base.copy(alpha = 0.78f)), contentAlignment = Alignment.Center) {
        if (done >= total) Icon(painterResource(io.github.iaguito22.oto.R.drawable.ic_download_for_offline), "Descargada", Modifier.size(size - 4.dp), tint = c.accent)
        else Canvas(Modifier.size(size * 0.62f)) {
            val w = 2.5.dp.toPx()
            val inset = Offset(w / 2, w / 2)
            val arc = Size(this.size.width - w, this.size.height - w)
            drawArc(c.text.copy(alpha = 0.18f), 0f, 360f, false, inset, arc, style = Stroke(w))
            drawArc(c.accent, -90f, 360f * p.value, false, inset, arc, style = Stroke(w, cap = StrokeCap.Round))
        }
    }
}

/** Un hueco vacío explicado: icono, una frase y, si hace falta, qué hacer. */
@Composable
fun Empty(icon: Int, title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    val c = Oto.colors
    Column(modifier.fillMaxSize().padding(Space.xl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(painterResource(icon), null, Modifier.size(36.dp), tint = c.textFaint)
        Spacer(Modifier.height(Space.md))
        Text(title, style = OtoType.rowTitle, color = c.text, textAlign = TextAlign.Center)
        if (body.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(body, style = OtoType.rowSub, color = c.textMuted, textAlign = TextAlign.Center)
        }
        if (action != null) {
            Spacer(Modifier.height(Space.lg))
            action()
        }
    }
}

/** Lo que no se pudo traer de internet («Sin conexión»…), con «Reintentar» si sirve de algo. */
@Composable
fun LoadNotice(problem: LoadProblem, icon: Int, modifier: Modifier = Modifier, onRetry: () -> Unit) =
    Empty(icon, problem.title, problem.hint, modifier, if (problem.retry) ({ Pill("Reintentar", onRetry, filled = false) }) else null)

/** Lo mismo en una fila, cuando debajo o encima sí hay algo que enseñar. */
@Composable
fun LoadRow(problem: LoadProblem, onRetry: () -> Unit) {
    val c = Oto.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.sm), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Column(Modifier.weight(1f)) {
            Text(problem.title, style = OtoType.rowTitle, color = c.text)
            if (problem.hint.isNotEmpty()) Text(problem.hint, style = OtoType.rowSub, color = c.textMuted)
        }
        if (problem.retry) Pill("Reintentar", onRetry, filled = false)
    }
}

@Composable
fun Pill(text: String, onClick: () -> Unit, filled: Boolean = true, icon: Int? = null) {
    val c = Oto.colors
    Row(
        Modifier
            .height(40.dp)
            .clip(CircleShape)
            .background(if (filled) c.accent else c.field)
            .combinedClickable(remember { MutableInteractionSource() }, ripple(color = if (filled) c.onAccent else c.text), onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, Modifier.size(20.dp), tint = if (filled) c.onAccent else c.text)
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = PillTextStyle, color = if (filled) c.onAccent else c.text)
    }
}
