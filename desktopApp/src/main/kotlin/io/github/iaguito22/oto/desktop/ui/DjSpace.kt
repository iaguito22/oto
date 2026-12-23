package io.github.iaguito22.oto.desktop.ui

import io.github.iaguito22.oto.DJ_EMPTY_HINT
import io.github.iaguito22.oto.DJ_EMPTY_TITLE
import io.github.iaguito22.oto.djStartFailed
import io.github.iaguito22.oto.songCount
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.desktop.LocalHoverEpoch
import io.github.iaguito22.oto.desktop.subtleHoverScale
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.dj.DjGenre
import io.github.iaguito22.oto.dj.DjMode

/**
 * Pestaña del DJ: la cabina (empieza, pausa o cambia de ambiente desde ahí), cómo mezcla y qué pincha.
 */
@Composable
internal fun DjSpace(player: DesktopPlayerConnection, palette: ArtworkPalette, onBack: () -> Unit, onFail: (String) -> Unit, onImport: () -> Unit = {}, embedded: Boolean = false) {
    val accent = palette.primary
    val active by player.djActive.collectAsState()
    val mode by player.djMode.collectAsState()
    val genre by player.djGenre.collectAsState()
    val tanda by player.djTanda.collectAsState()
    val now by player.state.collectAsState()
    val shownTanda = djMoodPillLabel(tanda).takeIf { it != "Otro ambiente" }
    val genres by produceState(emptyList<DjGenre>()) { player.djGenres { value = it } }
    val hasMusic by player.hasOwnMusic.collectAsState(initial = true)
    val start = { m: DjMode ->
        player.playDj(m) { onFail(djStartFailed(hasMusic)) }
    }
    val playing = active && now.playing
    var studioOpen by remember { mutableStateOf(false) }
    if (studioOpen) {
        CustomMixStudio(
            player = player,
            palette = palette,
            onBack = { studioOpen = false },
            onToast = onFail,
        )
        return
    }

    val covers by produceState(emptyMap<String, String>()) { value = player.djArtwork() }
    DjStage(
        DjStageState(active, playing, mode, genre, shownTanda, now.title, now.artist, now.artwork, genres,
            remember(genres, covers) { genres.associate { it.name to djGenreCover(it, covers) } }, empty = !hasMusic && !active),
        accent, onBack = onBack,
        onPlay = { if (active) player.toggle() else start(mode) },
        onRestart = { start(player.savedDjMode) },
        onSkipMood = { player.skipDjTanda() },
        onStudio = { studioOpen = true },
        onMode = { chosen -> if (active || embedded) player.setDjMode(chosen) else start(chosen) },
        onGenre = { player.setDjGenre(it) },
        onImport = onImport,
    )
}

/** Lo que enseña la pestaña. [covers]: una carátula tuya por género; lo que no la tiene va con el icono. [empty]: aún no hay nada tuyo que pinchar. */
internal data class DjStageState(
    val active: Boolean, val playing: Boolean, val mode: DjMode, val genre: String?, val mood: String?,
    val title: String, val artist: String, val artwork: String?,
    val genres: List<DjGenre>, val covers: Map<String, String?>, val empty: Boolean = false,
)

/** La primera canción de [covers] (van por orden de gusto) que es de este género. */
internal fun djGenreCover(genre: DjGenre, covers: Map<String, String>): String? =
    covers.entries.firstOrNull { it.key in genre.songs }?.value

/** La pestaña sin el reproductor detrás, para poder dibujarla en las pruebas. */
@Composable
internal fun DjStage(
    state: DjStageState, accent: Color, onBack: () -> Unit, onPlay: () -> Unit, onRestart: () -> Unit, onSkipMood: () -> Unit,
    onStudio: () -> Unit, onMode: (DjMode) -> Unit, onGenre: (String?) -> Unit, onImport: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BackButton(onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Text("DJ", style = OtoType.title, modifier = Modifier.weight(1f))
            DjButton("Mezcla custom", MobileIcons.graphicEq, onClick = onStudio)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 32.dp + LocalFloatingDockInset.current),
            verticalArrangement = Arrangement.spacedBy(22.dp)) {
            item(key = "cabina") { DjBooth(state, accent, onPlay, onRestart, onSkipMood, onImport) }
            item(key = "modos") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Cómo mezcla", style = OtoType.section)
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val side = maxWidth >= 380.dp
                        val club: @Composable (Modifier) -> Unit = { m ->
                            DjModeCard("DJ", "Canciones enteras, con mashups y bucles al ritmo.", false,
                                state.mode == DjMode.Club, accent, m) { onMode(DjMode.Club) }
                        }
                        val quick: @Composable (Modifier) -> Unit = { m ->
                            DjModeCard("DJ rápido", "De estribillo en estribillo: unos 42 s de cada canción.", true,
                                state.mode == DjMode.Adhd, accent, m) { onMode(DjMode.Adhd) }
                        }
                        if (side) Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            club(Modifier.weight(1f).fillMaxHeight()); quick(Modifier.weight(1f).fillMaxHeight())
                        } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { club(Modifier.fillMaxWidth()); quick(Modifier.fillMaxWidth()) }
                    }
                }
            }
            item(key = "generos") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Qué pincha", style = OtoType.section)
                    if (state.empty) Text("Tus géneros saldrán aquí cuando tengas música.", style = OtoType.rowSub, color = LocalDesktopColors.current.textMuted)
                    else if (state.genres.isEmpty()) DjSearchingGenres(accent) else DjGenreGrid(state, accent, onGenre)
                }
            }
        }
    }
}

/** Medidas de la cabina. En marcha, si los tres botones no caben al lado del disco ([below]), bajan a una fila propia. */
internal data class DjBoothSize(val height: Dp, val disc: Dp, val discEnd: Dp, val below: Boolean, val label: Boolean)

internal fun djBoothSize(width: Dp, active: Boolean): DjBoothSize {
    val disc = when { width >= 400.dp -> 192.dp; !active || width >= 340.dp -> 156.dp; else -> 132.dp }
    val below = active && width < 600.dp
    // El disco se queda donde estaba, centrado en los 208 de arriba; la fila va 8 por debajo de él.
    val height = if (below) DjBoothHeight / 2 + disc / 2 + 8.dp + DjBigButtonHeight + 16.dp else DjBoothHeight
    return DjBoothSize(height, disc, if (width >= 400.dp) 10.dp else 12.dp, below, label = !active || width >= 380.dp)
}

private val DjBoothHeight = 208.dp
private val DjBigButtonHeight = 46.dp

/** La cabina: qué pincha (o qué va a pinchar) y el vinilo, con la carátula de lo que suena en la galleta. */
@Composable
private fun DjBooth(state: DjStageState, accent: Color, onPlay: () -> Unit, onRestart: () -> Unit, onSkipMood: () -> Unit, onImport: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    val muted = LocalDesktopColors.current.textMuted
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.linearGradient(listOf(accent.copy(alpha = .10f), accent.copy(alpha = .26f))))
            .border(1.dp, accent.copy(alpha = .22f), shape),
    ) {
        val wide = maxWidth >= 400.dp
        val size = djBoothSize(maxWidth, state.active)
        val disc = size.disc
        val height by animateDpAsState(size.height, spring(.8f, 380f), label = "djBooth")
        // Parado asoma por el borde; al empezar entra en la cabina con un rebote.
        val slide = animateFloatAsState(if (state.active) 0f else 1f, spring(.6f, 320f), label = "djDisc")
        val art = if (state.active) state.artwork else state.genre?.let { state.covers[it] }
        DjVinylDesktop(disc, accent, state.playing, Modifier.align(Alignment.TopEnd).offset(x = -size.discEnd, y = (DjBoothHeight - disc) / 2)
            .graphicsLayer { translationX = slide.value * (disc.toPx() * .3f + if (wide) 0f else 28.dp.toPx()) }, artwork = art)
        Column(Modifier.height(height).padding(16.dp)) {
            Column(Modifier.width(if (state.active) (this@BoxWithConstraints.maxWidth - 26.dp - size.discEnd - disc).coerceAtLeast(110.dp)
                else (this@BoxWithConstraints.maxWidth - 32.dp - disc * .72f).coerceAtLeast(140.dp)),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (state.active) {
                    Text((if (state.playing) "En directo" else "En pausa") + (state.mood?.let { " · $it" } ?: ""),
                        style = OtoType.rowSub.copy(fontWeight = FontWeight.SemiBold), color = lerp(accent, Color.White, .3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(state.title, style = OtoType.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(state.artist, Modifier.steadyLine(OtoType.rowSub), style = OtoType.rowSub, color = Color.White.copy(.72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else if (state.empty) {
                    Text(DJ_EMPTY_TITLE, style = OtoType.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(DJ_EMPTY_HINT,
                        style = OtoType.rowSub, color = muted.copy(alpha = .78f), maxLines = 4, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(state.genre ?: "Toda tu música", style = OtoType.title.copy(fontSize = 26.sp, lineHeight = 30.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (state.genre != null) "Lo tuyo de este género, mezclado como en una cabina." else "Por tandas, con algo nuevo de vez en cuando.",
                        style = OtoType.rowSub, color = muted.copy(alpha = .78f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.empty) DjBigButton("Importar tus listas", icon = MobileIcons.playlistAdd, accent = accent, onClick = onImport)
                else DjBigButton(when { !state.active -> "Empezar"; state.playing -> "Pausar"; else -> "Seguir" }, showLabel = size.label,
                    icon = if (state.playing) MobileIcons.pause else MobileIcons.play, accent = accent, onClick = onPlay)
                if (state.active) {
                    DjButton("Otro ambiente", MobileIcons.skipNext, Modifier.weight(1f, fill = false), onClick = onSkipMood)
                    PanelIconButton(MobileIcons.refresh, "Empezar otra sesión", 36.dp, onClick = onRestart)
                }
            }
        }
    }
}

/** Superficie pulsable de la pestaña: fondo siempre visible y, elegida, teñida y con borde del acento. */
@Composable
private fun DjPick(selected: Boolean, accent: Color, modifier: Modifier, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(16.dp)
    val fill by animateColorAsState(when {
        selected -> accent.copy(alpha = if (hovered) .24f else .18f)
        else -> Color.White.copy(alpha = if (hovered) .11f else .06f)
    }, tween(90), label = "djPick")
    val rim by animateColorAsState(if (selected) accent.copy(alpha = .55f) else Color.White.copy(alpha = .08f), tween(90), label = "djPickRim")
    val scale = animateFloatAsState(if (pressed) .97f else 1f, spring(.5f, 1000f), label = "djPickScale")
    Box(modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }.clip(shape).background(fill).border(1.dp, rim, shape)
        .pointerHoverIcon(PointerIcon.Hand).selectable(selected, interactionSource = source, indication = null, role = Role.RadioButton, onClick = onClick),
        content = content)
}

@Composable
private fun DjModeCard(label: String, text: String, quick: Boolean, selected: Boolean, accent: Color, modifier: Modifier, onClick: () -> Unit) {
    DjPick(selected, accent, modifier, onClick) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            DjModeDrawing(quick, if (selected) accent else Color.White.copy(alpha = .55f), Modifier.fillMaxWidth().height(38.dp))
            Spacer(Modifier.height(12.dp))
            Text(label, style = OtoType.rowTitle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold))
            Spacer(Modifier.height(2.dp))
            Text(text, style = OtoType.rowSub, color = LocalDesktopColors.current.textMuted)
        }
    }
}

/** Dos canciones que se cruzan (DJ) o muchos trozos cortos (rápido). Es un dibujo, no una onda real. */
@Composable
private fun DjModeDrawing(quick: Boolean, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val step = 5.dp.toPx(); val bar = 2.6.dp.toPx(); val n = (size.width / step).toInt().coerceAtLeast(1)
        fun draw(i: Int, level: Float, ink: Color) {
            if (level < .04f) return
            val wave = .42f + .58f * kotlin.math.abs(kotlin.math.sin(i * 1.9f) * kotlin.math.cos(i * .73f))
            val h = (size.height * level * wave).coerceAtLeast(bar)
            drawRoundRect(ink, Offset(i * step, (size.height - h) / 2f), Size(bar, h), CornerRadius(bar / 2f))
        }
        val other = Color.White.copy(alpha = .38f)
        if (quick) {
            val block = (n + 1) / 5f
            for (i in 0 until n) {
                val b = (i / block).toInt(); val at = i - b * block
                if (at >= block - 1.2f) continue
                draw(i, 1f, if (b % 2 == 0) color else other)
            }
        } else for (i in 0 until n) {
            val t = ((i / (n - 1f).coerceAtLeast(1f)) - .38f) / .24f
            val b = t.coerceIn(0f, 1f)
            draw(i, if (b < .5f) 1f - b * .5f else .5f + b * .5f, lerp(color, other, b))
        }
    }
}

@Composable
private fun DjGenreGrid(state: DjStageState, accent: Color, onGenre: (String?) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / 190.dp).toInt().coerceIn(1, 4)
        // «Todo» ocupa los huecos que sobran en la primera fila, para que la cuadrícula quede llena.
        val span = columns - state.genres.size % columns
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val rows = listOf(state.genres.take(columns - span)) + state.genres.drop(columns - span).chunked(columns)
            rows.forEachIndexed { row, group ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (row == 0) DjGenreTile("Todo", "Sin filtrar por género", null, state.genre == null, accent, Modifier.weight(span + 0f), vinyl = true) { onGenre(null) }
                    group.forEach { g ->
                        DjGenreTile(g.name, songCount(g.songs.size), state.covers[g.name],
                            state.genre == g.name, accent, Modifier.weight(1f)) { onGenre(g.name) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DjGenreTile(name: String, detail: String, cover: String?, selected: Boolean, accent: Color, modifier: Modifier,
    vinyl: Boolean = false, onClick: () -> Unit) {
    DjPick(selected, accent, modifier.height(64.dp), onClick) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (vinyl) DjCover(accent, Modifier.fillMaxHeight().width(64.dp))
            else LibraryArt(cover, Modifier.fillMaxHeight().width(64.dp), rounded = false)
            Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                Text(name, Modifier.steadyLine(OtoType.rowTitle), style = OtoType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, style = OtoType.rowSub, color = LocalDesktopColors.current.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (selected) Icon(MobileIcons.check, null, Modifier.padding(end = 12.dp).size(18.dp), tint = lerp(accent, Color.White, .25f))
        }
    }
}

@Composable
private fun DjSearchingGenres(accent: Color) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = .04f)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val pulseActive = LocalWindowDrawing.current && androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
        val dotAlpha = remember { androidx.compose.runtime.mutableFloatStateOf(0.65f) }
        androidx.compose.runtime.LaunchedEffect(pulseActive) {
            if (!pulseActive) { dotAlpha.floatValue = 0.65f; return@LaunchedEffect }
            val t0 = System.nanoTime()
            while (true) {
                val sec = (System.nanoTime() - t0) / 1_000_000_000.0
                dotAlpha.floatValue = (0.65 + 0.35 * kotlin.math.sin(sec * kotlin.math.PI / 0.8)).toFloat()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(80L) }
            }
        }
        Box(Modifier.size(8.dp).graphicsLayer { alpha = dotAlpha.floatValue }.clip(CircleShape).background(accent))
        Text("Buscando tus géneros entre lo que más escuchas… La primera vez tarda unos minutos.",
            style = OtoType.rowSub, color = LocalDesktopColors.current.textMuted)
    }
}

@Composable
private fun DjBigButton(label: String, icon: ImageVector, accent: Color, showLabel: Boolean = true, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val bg by animateColorAsState(if (hovered) lerp(accent, Color.White, .18f) else accent, tween(90), label = "djGrande")
    val fg = djContrastOn(accent)
    Row(
        Modifier.clip(CircleShape).background(bg).hoverable(src).clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand).padding(start = if (showLabel) 18.dp else 12.dp, end = if (showLabel) 24.dp else 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, label.takeIf { !showLabel }, Modifier.size(22.dp), tint = fg)
        if (showLabel) Text(label, style = OtoType.rowTitle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = fg, maxLines = 1)
    }
}

@Composable
internal fun DjVinylDesktop(size: Dp, accent: Color, spinning: Boolean, modifier: Modifier = Modifier, artwork: String? = null) {
    val activeSpin = spinning && LocalWindowDrawing.current && androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    val angle = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    androidx.compose.runtime.LaunchedEffect(activeSpin) {
        if (!activeSpin) return@LaunchedEffect
        var last = System.nanoTime()
        while (true) {
            val now = System.nanoTime()
            val dtSec = ((now - last) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.2f)
            last = now
            angle.floatValue = (angle.floatValue + dtSec * 26f) % 360f
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(33L) }
        }
    }

    Box(
        modifier
            .size(size)
            .graphicsLayer { rotationZ = angle.floatValue }
            .clip(CircleShape)
            .border(1.5.dp, Color.White.copy(alpha = 0.18f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f
            drawCircle(Color(0xFF101218), radius = r)
            // Surcos del vinilo.
            for (frac in listOf(0.86f, 0.72f, 0.58f)) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.08f),
                    radius = r * frac,
                    style = Stroke(width = 1.2f),
                )
            }
            // Dos brillos opuestos, como la luz sobre los surcos.
            val sheen = Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), radius = r)
            drawArc(sheen, -70f, 34f, useCenter = true)
            drawArc(sheen, 110f, 34f, useCenter = true)
            // Galleta central con el color de acento.
            drawCircle(accent.copy(alpha = 0.9f), radius = r * 0.35f)
            if (artwork == null) drawCircle(Color(0xFF101218), radius = r * 0.11f)
        }
        if (artwork != null) {
            LibraryArt(artwork, Modifier.size(size * .42f).clip(CircleShape), rounded = false)
            Box(Modifier.size(size * .055f).clip(CircleShape).background(Color(0xFF101218)))
        }
    }
}

@Composable
private fun DjButton(label: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val src = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val bg by animateColorAsState(Color.White.copy(alpha = if (hovered) .17f else .09f),
        tween(150), label = "djButtonBg")
    Row(
        modifier.subtleHoverScale(src).clip(CircleShape).background(bg).border(1.dp, Color.White.copy(alpha = .14f), CircleShape)
            .pointerHoverIcon(PointerIcon.Hand).clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        val fg = LocalDesktopColors.current.text
        Icon(icon, null, Modifier.size(16.dp), tint = fg)
        Text(label, style = OtoType.rowTitle.copy(fontSize = 13.5.sp), color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun djContrastOn(color: Color): Color =
    if (color.luminance() > 0.55f) Color(0xFF101218) else Color.White
