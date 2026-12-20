package io.github.iaguito22.oto.recap

import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.dj.Recap
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

private val ink = Color(0xff100f1c)
private val lilac = Color(0xffd5b1ff)
private val coral = Color(0xffffad94)
private fun tint(accent: Color) = lerp(accent.copy(alpha = 1f), Color(0xffadffed), .58f)
private fun Int.counted(one: String, many: String) = toLong().number() + " " + if (this == 1) one else many
private fun Long.number() = String.format(Locale.forLanguageTag("es-ES"), "%,d", this)

internal fun recapHours(minutes: Long) = when {
    minutes == 0L -> "< 1 min"
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0L -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}

private enum class Motif(val glow: Color) {
    WAVE(Color(0xff6264ff)), VINYL(Color(0xffff4068)), BLOOM(Color(0xff8745fe)),
    CLOCK(Color(0xffff7042)), DAY(Color(0xff2577ff)), DJ(Color(0xffff3eac))
}

private fun DrawScope.star(x: Float, y: Float, r: Float) {
    val p = Path().apply {
        moveTo(x, y - r)
        quadraticBezierTo(x, y, x + r, y)
        quadraticBezierTo(x, y, x, y + r)
        quadraticBezierTo(x, y, x - r, y)
        quadraticBezierTo(x, y, x, y - r)
    }
    drawPath(p, Color.White)
}

// El relieve se construye con curvas de Bézier sobre una capa estática.
// Al deslizar solo se transforma la capa, sin recalcular la malla en cada fotograma.
@Composable
private fun Aurora(motif: Motif, accent: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val glow = motif.glow
        drawRect(Brush.radialGradient(listOf(glow.copy(.68f), Color.Transparent), Offset(w * .86f, h * .44f), h * .78f))
        drawRect(Brush.radialGradient(listOf(accent.copy(.38f), Color.Transparent), Offset(w * .52f, h * .45f), h * .62f))
        val colors = Brush.horizontalGradient(listOf(glow, accent, Color.White, accent, glow))
        val wave = motif == Motif.WAVE || motif == Motif.DJ
        repeat(58) { i ->
            val t = i / 57f
            val path = Path().apply {
                moveTo(-.12f * w, (.86f - .51f * t) * h)
                cubicTo(.26f * w, (.02f + t * 1.15f) * h, .34f * w, (1.42f - t * 1.46f) * h,
                    .61f * w, (.55f - .35f * t) * h)
                cubicTo(.82f * w, (-.17f + 1.08f * t) * h, .88f * w, (.98f - t * .84f) * h,
                    1.12f * w, (.24f + t * .52f) * h)
            }
            drawPath(path, colors, alpha = (if (wave) .85f else .38f) * (.35f + .65f * t), style = Stroke(.95.dp.toPx()))
        }
        star(w * .39f, h * .28f, h * .039f)
        star(w * .91f, h * .68f, h * .048f)
        star(w * .33f, h * .65f, h * .022f)
        star(w * .79f, h * .26f, h * .021f)
    }
}

@Composable
private fun Sculpture(motif: Motif, accent: Color, modifier: Modifier) {
    Canvas(modifier) {
        val r = size.minDimension * .49f
        when (motif) {
            Motif.VINYL -> {
                val black = Color(0xff100c19)
                val sheen = lerp(black, accent, .42f)
                drawCircle(Brush.sweepGradient(listOf(black, sheen, black, black, sheen, black, black)), r)
                drawCircle(accent.copy(.65f), r, style = Stroke(1.dp.toPx()))
                repeat(34) { drawCircle(Color.White.copy(if (it % 9 == 0) .3f else .11f),
                    r * (.49f + it * .014f), style = Stroke(.55.dp.toPx())) }
                drawCircle(Brush.linearGradient(listOf(accent, motif.glow)), r * .46f)
                drawCircle(black, r * .065f)
            }
            Motif.DJ -> {
                val bars = Brush.verticalGradient(listOf(Color.White, accent, motif.glow))
                repeat(17) { i ->
                    val x = center.x + (i - 8) * r * .114f
                    val length = r * (.24f + .64f * abs(cos((i - 8) * .83f))) * (1f - abs(i - 8) / 12f)
                    drawLine(ink.copy(.55f), Offset(x, center.y - length), Offset(x, center.y + length),
                        r * .11f, StrokeCap.Round)
                    drawLine(bars, Offset(x, center.y - length), Offset(x, center.y + length),
                        r * .078f, StrokeCap.Round)
                }
            }
            Motif.BLOOM -> {
                repeat(36) { i ->
                    rotate(i * 10f) {
                        val radius = r * (.81f + .19f * cos(i * PI / 3).toFloat())
                        val petal = Path().apply {
                            moveTo(center.x, center.y)
                            cubicTo(center.x - r * .72f, center.y - radius, center.x + r * .44f,
                                center.y - radius * 1.45f, center.x, center.y)
                        }
                        drawPath(petal, Brush.verticalGradient(listOf(Color.White, accent, motif.glow, ink),
                            center.y - r, center.y), alpha = .84f)
                        drawPath(petal, accent.copy(.7f), style = Stroke(.7.dp.toPx()))
                    }
                }
                star(center.x, center.y, r * .28f)
            }
            Motif.CLOCK, Motif.DAY -> {
                drawCircle(Brush.verticalGradient(listOf(accent, motif.glow, ink)), r * .86f)
                if (motif == Motif.CLOCK) {
                    repeat(60) { i ->
                        rotate(i * 6f) {
                            drawLine(Color.White, center + Offset(r * .96f, 0f),
                                center + Offset(r * (if (i % 5 == 0) .8f else .91f), 0f), 1.dp.toPx())
                        }
                    }
                    drawCircle(ink, r * .7f, center + Offset(r * .22f, -r * .12f))
                    star(center.x + r * .16f, center.y - r * .15f, r * .27f)
                } else {
                    repeat(10) { i ->
                        val y = center.y + i * r * .085f
                        val dx = sqrt((r * .86f).pow(2) - (y - center.y).pow(2))
                        drawLine(ink, Offset(center.x - dx, y), Offset(center.x + dx, y), r * (.01f + .007f * i))
                    }
                }
            }
            Motif.WAVE -> Unit
        }
    }
}

@Composable
private fun Signature(accent: Color, caption: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Canvas(Modifier.size(24.dp)) {
            listOf(.28f, .68f, 1f, .52f, .32f).forEachIndexed { i, length ->
                val x = size.width * (.1f + .2f * i)
                val dy = size.height * .42f * length
                drawLine(accent, Offset(x, center.y - dy), Offset(x, center.y + dy), size.width * .125f, StrokeCap.Round)
            }
        }
        Text(caption, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.3.sp)
    }
}

@Composable
internal fun RecapCover(recap: Recap, accent: Color, onOpen: () -> Unit) {
    val light = tint(accent)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(ink)
        .clickable(role = Role.Button, onClick = onOpen)) {
        Aurora(Motif.WAVE, light, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(ink, ink.copy(.82f), Color.Transparent))))
        Column(Modifier.padding(22.dp)) {
            Signature(light, "TU RESUMEN")
            Text(recapHours(recap.minutes), color = Color.White, fontWeight = FontWeight.Black,
                fontSize = 34.sp, letterSpacing = (-1.2).sp, modifier = Modifier.padding(vertical = 8.dp))
            Text("Ver historias   →", color = light, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
}

private enum class Action(val label: String) {
    PLAY("▶  Volver a escuchar"), ARTIST("Ver artista  →")
}

private data class Story(val motif: Motif, val label: String, val title: String, val detail: String, val paper: Color, val action: Action? = null)

@Composable
internal fun RecapStories(
    recap: Recap, accent: Color, onPlay: (Recap.Song) -> Unit, onArtist: (String, String) -> Unit,
    cover: @Composable (String, Dp) -> Unit,
) {
    val song = recap.topSongs.firstOrNull()
    val artist = recap.topArtists.firstOrNull()
    val stories = remember(recap, accent) {
        buildList {
            add(Story(Motif.WAVE, "TIEMPO DE ESCUCHA", if (recap.minutes == 0L) "< 1" else recap.minutes.number(),
                (if (recap.minutes <= 1L) "minuto" else "minutos") + " de música en " + recap.plays.counted("escucha", "escuchas") + ".", tint(accent)))
            song?.let {
                add(Story(Motif.VINYL, "EN REPETICIÓN", it.title, "${it.artist} · " + it.times.counted("vez", "veces"),
                    coral, Action.PLAY))
            }
            artist?.let {
                add(Story(Motif.BLOOM, "TU ARTISTA Nº 1", it.name, recapHours(it.minutes) + " en " + it.times.counted("escucha", "escuchas") + ".",
                    lilac, if (it.id != null) Action.ARTIST else null))
            }
            recap.hour?.let {
                val hour = "%02d:00".format(it)
                val end = "%02d:00".format((it + 1) % 24)
                add(Story(Motif.CLOCK, "TU HORA PUNTA", hour,
                    "Escuchas más música entre las $hour y las $end.", Color(0xffffdf82)))
            }
            recap.peakDay?.let {
                val date = it.date.format(DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("es")))
                add(Story(Motif.DAY, "TU DÍA RÉCORD", date, "Ese día sumaste " + recapHours(it.minutes) + " en " +
                    it.plays.counted("escucha", "escuchas") + ".", Color(0xffa4d5ff)))
            }
            if (recap.djFinds > 0) add(Story(Motif.DJ, "DESCUBRIMIENTOS DEL DJ", recap.djFinds.toString(),
                if (recap.djFinds == 1) "Una canción nueva que escuchaste entera." else "Canciones nuevas que escuchaste enteras.", Color(0xffffb6da)))
        }
    }
    val pager = rememberPagerState { stories.size }
    val scope = rememberCoroutineScope()
    val current = pager.currentPage.coerceIn(stories.indices)
    fun go(page: Int) {
        scope.launch { pager.animateScrollToPage(page.coerceIn(stories.indices), animationSpec = spring(dampingRatio = .8f, stiffness = 250f)) }
    }
    val active = stories[current]
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(ink)
        .border(1.dp, active.paper.copy(.2f), RoundedCornerShape(28.dp))) {
        HorizontalPager(state = pager, verticalAlignment = Alignment.Top, pageSpacing = 8.dp) { index ->
            val story = stories[index]
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val cardWidth = maxWidth
                val wide = cardWidth >= 560.dp
                val padding = if (wide) 34.dp else 22.dp
                val artHeight = if (wide) 340.dp else 222.dp
                val disc = if (wide) 246.dp else 156.dp
                Box(Modifier.fillMaxWidth().height(artHeight).graphicsLayer {
                    val offset = pager.currentPage - index + pager.currentPageOffsetFraction
                    translationX = size.width * offset * .16f
                }) {
                    Aurora(story.motif, story.paper, Modifier.matchParentSize().graphicsLayer {})
                    if (wide) Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                        0f to ink, .34f to ink.copy(.94f), .64f to Color.Transparent)))
                    if (story.motif != Motif.WAVE) {
                        Box(Modifier.align(if (wide) Alignment.CenterEnd else Alignment.Center)
                            .offset(x = if (wide) -cardWidth * .07f else 0.dp, y = if (wide) 0.dp else 12.dp)
                            .size(disc).graphicsLayer {
                                rotationZ = (pager.currentPage - index + pager.currentPageOffsetFraction) * 55f
                            }, contentAlignment = Alignment.Center) {
                            Sculpture(story.motif, story.paper, Modifier.fillMaxSize())
                            if (story.action == Action.PLAY && song != null) cover(song.id, disc * .44f)
                        }
                    }
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                        0f to ink.copy(.55f), .24f to Color.Transparent, .76f to Color.Transparent, 1f to ink)))
                }
                Column(Modifier.fillMaxWidth().heightIn(min = if (wide) 340.dp else 390.dp)
                    .padding(start = padding, end = padding, top = 18.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.SpaceBetween) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Signature(story.paper, "OTO")
                        Text("0${index + 1}   /   0${stories.size}", color = Color.White.copy(.84f),
                            fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    }
                    Column(Modifier.padding(top = if (wide) 24.dp else 158.dp, end = if (wide) cardWidth * .44f else 0.dp)) {
                        Text(story.label, color = story.paper, fontSize = 11.sp, lineHeight = 16.sp,
                            letterSpacing = 1.7.sp, fontWeight = FontWeight.ExtraBold)
                        val size = when {
                            story.motif == Motif.VINYL || story.motif == Motif.BLOOM -> if (wide) 43 else 32
                            wide && cardWidth > 680.dp -> 82
                            story.title.length >= 7 || cardWidth < 330.dp -> 49
                            else -> 66
                        }
                        Text(story.title, fontWeight = FontWeight.Black, fontSize = size.sp, letterSpacing = (-.045f * size).sp,
                            lineHeight = (size * 1.06f).sp, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(vertical = 5.dp))
                        Text(story.detail, color = Color.White.copy(.83f), fontSize = 16.sp, lineHeight = 21.sp,
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (index == 0) {
                            Text(recap.songs.counted("canción", "canciones") + "   ·   " + recap.artists.counted("artista", "artistas"),
                                color = story.paper, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 12.dp))
                        }
                        story.action?.let { action ->
                            Text(action.label, color = ink, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 16.dp).clip(CircleShape).background(story.paper).clickable(role = Role.Button) {
                                    when (action) {
                                        Action.PLAY -> song?.let(onPlay)
                                        Action.ARTIST -> artist?.id?.let { onArtist(it, artist.name) }
                                    }
                                }.padding(horizontal = 18.dp, vertical = 14.dp))
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Nav("←", "Anterior", current > 0) { go(current - 1) }
            stories.forEachIndexed { i, story ->
                Box(Modifier.weight(1f).height(48.dp).semantics { contentDescription = story.label }.clickable(role = Role.Button) { go(i) }.padding(horizontal = 3.dp),
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape)
                        .background(if (i <= current) stories[current].paper else Color.White.copy(alpha = .25f)))
                }
            }
            val last = current == stories.lastIndex
            Nav(if (last) "↺" else "→", if (last) "Volver al inicio" else "Siguiente", true) { go(if (last) 0 else current + 1) }
        }
    }
}

@Composable
private fun Nav(symbol: String, label: String, enabled: Boolean, click: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = label }
        .clickable(enabled = enabled, role = Role.Button, onClick = click), contentAlignment = Alignment.Center) {
        Text(symbol, fontSize = 23.sp, color = Color.White.copy(alpha = if (enabled) 1f else .3f))
    }
}
