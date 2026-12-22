package io.github.iaguito22.oto.ui.isla

import android.icu.text.BreakIterator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.iaguito22.oto.OtoApp
import io.github.iaguito22.oto.R
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsQuery
import io.github.iaguito22.oto.lyrics.LyricsSource
import io.github.iaguito22.oto.lyrics.Word
import io.github.iaguito22.oto.lyrics.activeIndexAt
import io.github.iaguito22.oto.playback.NowPlaying
import io.github.iaguito22.oto.playback.PlayerConnection
import io.github.iaguito22.oto.ui.menu.Skeleton
import io.github.iaguito22.oto.ui.theme.Motion
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Space
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** La letra de una canción en concreto: así nunca se pinta la de la anterior mientras llega la nueva. */
private data class Loaded(val id: String?, val lyrics: Lyrics?)

/**
 * La letra en el sitio de la carátula. Sincronizada, palabra a palabra cuando la fuente lo trae (como en el tema de
 * Spotify): cada sílaba se rellena letra a letra y da un pequeño salto, los coros van debajo en su fila, la
 * pronunciación debajo del japonés, chino, coreano y cirílico, y tres puntos en las pausas largas.
 */
@Composable
fun LyricsPanel(np: NowPlaying, connection: PlayerConnection, width: Dp, height: Dp, onFlash: (CueLabel) -> Unit) {
    // Casi siempre ya la ha pedido el servicio al empezar la canción ([LyricsStore]).
    val store = (LocalContext.current.applicationContext as OtoApp).lyrics
    val loaded by produceState(Loaded(np.id, np.id?.let(store::peek)), np.id) {
        val id = np.id ?: run { value = Loaded(null, Lyrics.Missing); return@produceState }
        value = Loaded(id, store.peek(id))
        // Sin la duración puede llegar la letra de otra versión: se espera un poco a que el reproductor la sepa.
        val duration = np.durationMs.takeIf { it > 0 } ?: withTimeoutOrNull(DURATION_WAIT_MS) {
            connection.state.first { it.id != id || it.durationMs > 0 }.takeIf { it.id == id }?.durationMs
        } ?: 0L
        val q = LyricsQuery(id, np.title, np.artist, np.album, duration)
        // Cambia sin cambiar de canción: otra fuente, una mejor que la que había o lo elegido en el otro dispositivo.
        launch { store.updates.collect { if (it == id) store.get(q).lyrics?.let { l -> value = Loaded(id, l) } } }
        store.peek(id)?.let { value = Loaded(id, it); return@produceState }
        var r = store.get(q)
        value = Loaded(id, r.lyrics ?: Lyrics.Missing)
        // Si alguna fuente no contestó (sin red, cupo agotado) se vuelve a preguntar un par de veces, y solo se
        // cambia si llega algo mejor: así no se queda sin sincronizar por un fallo pasajero.
        for (wait in RETRY_MS) {
            if (r.final) break
            delay(wait)
            val again = store.get(q)
            if (rank(again.lyrics) > rank(value.lyrics)) value = Loaded(id, again.lyrics)
            r = again
        }
        if (r.final) value.lyrics?.let { store.put(id, it) }
    }
    val current = if (loaded.id == np.id) loaded else Loaded(np.id, null)
    val c = Oto.colors
    // Más ancha que la carátula por los lados, con el texto igual de ancho que ella: la línea activa crece hacia la
    // derecha y cada palabra cantada se agranda, y lo pegado al borde no puede cortarse contra la capa del fundido.
    Box(
        Modifier
            .requiredSize(width + EDGE * 2, height)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val fade = 40.dp.toPx()
                val topBrush = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), endY = fade)
                val botBrush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = size.height - fade, endY = size.height)
                val fadeSize = Size(size.width, fade)
                val botOffset = Offset(0f, size.height - fade)
                onDrawWithContent {
                    drawContent()
                    drawRect(topBrush, size = fadeSize, blendMode = BlendMode.DstOut)
                    drawRect(botBrush, botOffset, fadeSize, blendMode = BlendMode.DstOut)
                }
            },
    ) {
        AnimatedContent(
            targetState = current,
            contentKey = { it.id to (it.lyrics != null) },
            transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 60)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) },
            label = "lyrics",
        ) { (id, lyrics) ->
            when (lyrics) {
                null -> Skeleton(rows = 5, modifier = Modifier.padding(start = EDGE, end = EDGE, top = Space.xl))
                Lyrics.Missing -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                    val discarded = id != null && id in store.choices.all.collectAsStateWithLifecycle().value.filterValues { it.skip.isNotEmpty() }
                    Text(
                        when { id == null -> "No suena nada"; discarded -> "No hay otra letra\npara esta canción"; else -> "No hay letra\npara esta canción" },
                        style = OtoType.body, color = c.textMuted, textAlign = TextAlign.Center,
                    )
                    if (id != null) OtherLyrics(np.query(id), lyrics)
                }
                is Lyrics.Plain -> PlainLyrics(np.query(id.orEmpty()), lyrics)
                is Lyrics.Synced -> SyncedLyrics(np.query(id.orEmpty()), lyrics, np.playing, connection, height, onFlash)
            }
        }
    }
}

private fun NowPlaying.query(id: String) = LyricsQuery(id, title, artist, album, durationMs)

@Composable
private fun PlainLyrics(q: LyricsQuery, l: Lyrics.Plain) {
    val c = Oto.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = EDGE, vertical = 36.dp)) {
        Row(Modifier.padding(bottom = Space.md).clip(CircleShape).background(c.field).padding(horizontal = 10.dp, vertical = 4.dp)) {
            Text("Sin sincronizar", style = OtoType.label, color = c.textMuted)
        }
        l.lines.forEach { line ->
            if (line.isBlank()) Spacer(Modifier.height(Space.lg))
            else Text(line, style = LYRIC.copy(fontSize = LYRIC.fontSize * 0.86f, lineHeight = LYRIC.lineHeight * 0.86f), color = c.text, modifier = Modifier.padding(vertical = 3.dp))
        }
        Source(l.source, synced = false)
        OtherLyrics(q, l)
    }
}

/** El reloj de la letra: la posición del reproductor interpolada por fotograma, para que nada vaya a saltos. */
@Stable
private class LyricsClock {
    var ms by mutableLongStateOf(0L)
}

/** Una fila de la letra: una línea cantada o una pausa larga (tres puntos). */
private sealed interface Row {
    val start: Long
    val end: Long

    data class Sung(val line: Line) : Row {
        override val start get() = line.start
        override val end get() = line.end
    }

    data class Gap(override val start: Long, override val end: Long) : Row
}

private fun rowsOf(lines: List<Line>): List<Row> = buildList {
    val first = lines.firstOrNull() ?: return@buildList
    if (first.start > GAP_INTRO_MS) add(Row.Gap(0, first.start))
    lines.forEachIndexed { i, l ->
        add(Row.Sung(l))
        val next = lines.getOrNull(i + 1) ?: return@forEachIndexed
        val sungEnd = max(l.words.lastOrNull()?.end ?: l.end, l.bg.lastOrNull()?.end ?: 0)
        if (next.start - sungEnd > GAP_MS) add(Row.Gap(sungEnd + 400, next.start))
    }
}

@Composable
private fun SyncedLyrics(q: LyricsQuery, l: Lyrics.Synced, playing: Boolean, connection: PlayerConnection, height: Dp, onFlash: (CueLabel) -> Unit) {
    val id = q.id
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val rows = remember(l) { rowsOf(l.lines) }
    val app = LocalContext.current.applicationContext as OtoApp
    val fetched by produceState(app.lyrics.peekRomanized(id), id, l) {
        if (value != null || !LyricsSource.needsRomanization(l.lines)) return@produceState
        app.lyrics.romanized(id, l)?.let { value = it }
    }
    // Se pide igual aunque esté quitada: así volver a ponerla es al momento.
    val prefs = app.prefs
    val romanize by prefs.romanize.collectAsStateWithLifecycle(initialValue = true)
    // Mantener una línea quita o pone la romanización (solo si esta letra la tiene).
    val toggleRom: (() -> Unit)? = if (fetched == null) null else {
        {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onFlash(CueLabel(R.drawable.ic_translate, if (romanize) "Sin romanización" else "Con romanización"))
            scope.launch { prefs.setRomanize(!romanize) }
        }
    }

    // El desfase guardado de esta canción (positivo: la letra va más tarde), ver [LyricsStore.offsets].
    val offsets by app.lyrics.offsets.collectAsStateWithLifecycle()
    val offset = offsets[id] ?: 0L
    val lead = LEAD_MS - offset
    val clock = remember { LyricsClock() }
    val covered = LocalCovered.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(id, playing, lifecycle, lead) {
        // Se ancla a la posición y avanza con el tiempo del fotograma; si el reproductor se separa mucho (un salto,
        // un corte), se vuelve a anclar, y si se separa poco se le acerca sin que se note.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!playing) {
                while (true) {
                    if (covered()) snapshotFlow { covered() }.first { !it }
                    clock.ms = connection.position() + lead
                    delay(1_500)
                }
            }
            var anchorPos = connection.position().toDouble()
            var anchorT = -1L
            while (true) {
                // Tapada por una hoja se queda quieta: se ve desenfocada a través de ella, y moverla obligaba a desenfocar
                // otra vez toda la pantalla de detrás en cada fotograma. Al destaparse, vuelve a anclarse.
                if (covered()) {
                    snapshotFlow { covered() }.first { !it }
                    anchorPos = connection.position().toDouble()
                    anchorT = -1L
                }
                withFrameNanos { now ->
                    if (anchorT < 0) anchorT = now
                    val est = anchorPos + (now - anchorT) / 1e6
                    val real = connection.position().toDouble()
                    val diff = real - est
                    if (abs(diff) > 180) { anchorPos = real; anchorT = now } else anchorPos += diff * 0.08
                    clock.ms = (anchorPos + (now - anchorT) / 1e6).toLong() + lead
                }
            }
        }
    }
    val active by remember(rows) { derivedStateOf { rows.activeIndexAt(clock.ms) { it.start } } }
    val measurer = rememberTextMeasurer(cacheSize = 256)

    // Perezosa: solo se componen las líneas que se ven. Componerlas todas (cada palabra, un texto) al abrir la letra
    // o al cambiar de canción con ella abierta costaba dos fotogramas de 70-80 ms. La primera visible es la que suena:
    // con el relleno de arriba, eso la deja ya en el ancla.
    val list = remember(rows) { LazyListState(active.coerceAtLeast(0)) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    var userAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(dragged) { if (dragged) userAt = System.currentTimeMillis() }
    // Cuánto falta para que la fila [i] llegue al ancla (null si no está a la vista).
    fun toAnchor(i: Int): Float? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }?.offset?.toFloat()

    // Seguir a la línea activa: easeOutQuart de 620 ms (como en Spotify). Lo que falta se mide en cada fotograma
    // porque una pausa que se abre o se cierra mueve las líneas mientras tanto. Tras arrastrar a mano, 2,5 s de calma.
    LaunchedEffect(active, dragged, userAt) {
        if (dragged) return@LaunchedEffect
        val wait = userAt + USER_HOLD_MS - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        val i = active.coerceAtLeast(0)
        // Lejos (se arrastró mucho, o un salto): directamente a su sitio.
        if (toAnchor(i) == null) { list.scrollToItem(i); return@LaunchedEffect }
        if (abs(toAnchor(i)!!) < 1f) return@LaunchedEffect
        var moved = 0f
        runCatching {
            Animatable(0f).animateTo(1f, tween(SCROLL_MS, easing = EaseOutQuart)) {
                val left = toAnchor(i) ?: return@animateTo
                // Del camino entero (lo hecho más lo que falta), donde debería estar ya.
                val step = left - (1 - value) * (moved + left)
                moved += list.dispatchRawDelta(step)
            }
        }
    }
    // Quitar o poner la romanización cambia el alto de todas mientras se despliega o se pliega: la que suena se queda
    // quieta en el ancla todo ese rato, y lo demás se mueve a su alrededor.
    LaunchedEffect(romanize) {
        if (dragged || System.currentTimeMillis() - userAt < USER_HOLD_MS) return@LaunchedEffect
        val end = System.nanoTime() + (ROM_MS + 80) * 1_000_000L
        while (System.nanoTime() < end) withFrameNanos {
            toAnchor(active.coerceAtLeast(0))?.let { list.dispatchRawDelta(it) }
        }
    }

    // Al abrirse, las líneas suben en cascada desde la activa; las que aparecen después al desplazarse, ya en su sitio.
    val firstActive = remember(rows) { active }
    val openedAt = remember(rows) { System.nanoTime() }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = list,
        // Sin margen a los lados: lo pone cada fila dentro de su capa (ver SungLine).
        contentPadding = PaddingValues(top = height * ANCHOR, bottom = height * (1 - ANCHOR)),
    ) {
        itemsIndexed(
            rows,
            key = { i, r -> if (r is Row.Gap) "g:$i:${r.start}" else "s:$i:${r.start}" },
            contentType = { _, r -> if (r is Row.Gap) 0 else 1 },
        ) { i, row ->
            val dist = if (active < 0) i + 1 else i - active
            val cascade = remember { System.nanoTime() - openedAt < CASCADE_WINDOW_NS }
            when (row) {
                is Row.Gap -> Box(Modifier.padding(horizontal = EDGE)) { GapDots(row, dist == 0, clock) }
                is Row.Sung -> SungLine(row.line, dist, if (cascade) i - max(firstActive, 0) else null, fetched?.get(row.line.text), romanize, clock, measurer, toggleRom) {
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    connection.seekTo((row.line.start - lead).coerceAtLeast(0))
                    userAt = 0
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = EDGE)) {
                Source(l.source, synced = l.wordByWord)
                OtherLyrics(q, l) { userAt = System.currentTimeMillis() }
            }
        }
    }
}

@Composable
private fun Source(source: String, synced: Boolean) {
    Text(
        "Letra de $source" + if (synced) "" else " · por líneas",
        style = OtoType.label.copy(fontSize = 11.sp), color = Oto.colors.textFaint,
        modifier = Modifier.padding(top = 36.dp),
    )
}

/**
 * «Esta letra no es»: prueba la siguiente fuente, en los dos dispositivos. Con alguna descartada, «Volver a la primera».
 * La búsqueda no depende de esta vista: cerrar la letra a medias no la deja sin cambiar.
 */
@Composable
private fun OtherLyrics(q: LyricsQuery, current: Lyrics, onTap: () -> Unit = {}) {
    val app = LocalContext.current.applicationContext as OtoApp
    val choices by app.lyrics.choices.all.collectAsStateWithLifecycle()
    val discarded = choices[q.id]?.skip.orEmpty().isNotEmpty()
    var busy by remember(q.id) { mutableStateOf(false) }
    var failed by remember(q.id) { mutableStateOf(false) }
    fun run(action: suspend () -> Boolean) {
        onTap()
        if (busy) return
        busy = true; failed = false
        app.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            failed = !runCatching { action() }.getOrDefault(false)
            busy = false
        }
    }
    @Composable fun Pill(label: String, action: () -> Unit) = Text(
        label, style = OtoType.label.copy(fontSize = 12.sp), color = Oto.colors.textFaint,
        modifier = Modifier.clip(CircleShape).background(Oto.colors.textFaint.copy(alpha = .12f))
            .clickable(onClick = action).padding(horizontal = 14.dp, vertical = 8.dp),
    )
    Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
        if (busy) Pill("Buscando otra…") {}
        else {
            if (current != Lyrics.Missing) Pill("Esta letra no es") { run { app.lyrics.discard(q, current) != io.github.iaguito22.oto.lyrics.LyricsStore.Other.Failed } }
            if (discarded) Pill("Volver a la primera") { run { app.lyrics.restoreFirst(q) } }
        }
        if (failed) Text("No se pudo buscar. Inténtalo luego.", style = OtoType.label.copy(fontSize = 12.sp), color = Oto.colors.textFaint)
    }
}

/**
 * Una línea. Su brillo depende de la distancia a la que suena ([dist]: 0 la actual, −1 la que acaba de terminar).
 * El relevo entre frases dura un 30 % de la frase (420–1000 ms): la nueva se enciende en la mitad y la que se va
 * se apaga algo más despacio, así nunca queda la letra sin frase marcada.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SungLine(line: Line, dist: Int, order: Int?, rom: String?, showRom: Boolean, clock: LyricsClock, measurer: TextMeasurer, onHold: (() -> Unit)?, onTap: () -> Unit) {
    val c = Oto.colors
    val dur = ((line.end - line.start) * 0.3).toInt().coerceIn(420, 1000)
    val alphaTarget = when {
        dist == 0 -> 1f
        dist < 0 -> 0.34f
        dist == 1 -> 0.62f
        dist == 2 -> 0.42f
        dist == 3 -> 0.3f
        else -> 0.24f
    }
    val alpha = animateFloatAsState(alphaTarget, tween(if (dist == 0) dur / 2 else if (dist < 0) (dur * 1.4f).toInt() else dur, easing = EaseOutQuart), label = "lineAlpha")
    val scale = animateFloatAsState(if (dist == 0) 1.03f else 1f, tween(if (dist == 0) dur else (dur * 1.2f).toInt(), easing = EaseOutQuart), label = "lineScale")
    // Al abrir la letra las líneas suben en cascada desde la activa ([order]: su turno; null, ya en su sitio).
    val enter = remember { Animatable(if (order == null) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (order == null) return@LaunchedEffect
        delay(30L + 70L * order.coerceIn(0, 6))
        enter.animateTo(1f, tween(820, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)))
    }
    val lit = dist == 0 || dist == -1
    val align = if (line.duet) Alignment.End else Alignment.Start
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
                val edge = if (size.width > 0f) EDGE.toPx() / size.width else 0f
                transformOrigin = TransformOrigin(if (line.duet) 1f - edge else edge, 0.5f)
            }
            .combinedClickable(remember { MutableInteractionSource() }, null, onLongClick = onHold, onClick = onTap)
            .padding(horizontal = EDGE, vertical = 9.dp),
        horizontalAlignment = align,
    ) {
        if (!bgOnly) Words(line.words, LYRIC, lit, clock, arrangement, c.text, measurer, letters = line.real)
        if (rom != null && !bgOnly) {
            // Se despliega (o se pliega) bajo su línea, en vez de aparecer de golpe.
            AnimatedVisibility(
                showRom,
                enter = expandVertically(tween(ROM_MS, easing = EaseOutQuart), expandFrom = Alignment.Top) + fadeIn(tween(ROM_MS, delayMillis = ROM_MS / 4)),
                exit = shrinkVertically(tween(ROM_MS, easing = EaseOutQuart), shrinkTowards = Alignment.Top) + fadeOut(tween(ROM_MS / 2)),
            ) {
                val romWords = remember(rom, line) { spread(rom, line.words.first().start, line.words.last().end) }
                Words(romWords, ROM, lit, clock, arrangement, c.text.copy(alpha = 0.72f), measurer, rise = false, modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (line.bg.isNotEmpty()) {
            val bgStyle = remember(bgOnly) { if (bgOnly) LYRIC.copy(fontSize = LYRIC.fontSize * 0.8f, lineHeight = LYRIC.lineHeight * 0.8f) else BG }
            Words(line.bg, bgStyle, lit, clock, arrangement,
                c.text.copy(alpha = if (bgOnly) 0.9f else 0.78f), measurer, letters = line.real, modifier = Modifier.padding(top = if (bgOnly) 0.dp else 4.dp))
        }
    }
}

/**
 * Las palabras de una fila, que se parten entre renglones por los espacios (el japonés, letra a letra). Mientras la
 * línea está encendida cada trozo (una letra si la fuente da tiempos por palabra, como en el tema del PC; si no, la
 * sílaba) tiene su relleno y su salto; apagada, cada palabra es un texto.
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
            else LitWord(g, groupTexts[idx], style, color, clock, measurer, rise, letters, gap)
        }
    }
}

/** La pronunciación se rellena a la vez que la voz: de su primera a su última sílaba, repartida por letras. */
private fun spread(text: String, start: Long, end: Long): List<Word> {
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

private fun groupsOf(words: List<Word>): List<List<Word>> {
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
private class Piece(val from: Int, val to: Int, val start: Long, val end: Long, val weights: FloatArray, val weightSum: Float, val letter: Boolean)

private val ONE_WEIGHT = floatArrayOf(1f)

/**
 * Los trozos de una palabra. Con [letters], cada sílaba se reparte en letras como en el tema de Spotify del PC: los
 * signos pesan poco y, si la sílaba se alarga, la última letra se queda con el resto. El japonés, el chino y el
 * coreano, y lo de un solo carácter, no se parten.
 */
private fun piecesOf(g: List<Word>, letters: Boolean): List<Piece> {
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

private class PieceBoxes(val left: FloatArray, val top: FloatArray, val width: FloatArray, val height: FloatArray)

@Composable
private fun LitWord(g: List<Word>, text: String, style: TextStyle, color: Color, clock: LyricsClock, measurer: TextMeasurer, rise: Boolean, letters: Boolean, modifier: Modifier) {
    val pieces = remember(g, letters) { piecesOf(g, letters) }
    val shapes = remember(pieces, style) { pieces.map { measurer.measure(text.substring(it.from, it.to), style, softWrap = false, maxLines = 1) } }
    var boxes by remember(pieces) { mutableStateOf<PieceBoxes?>(null) }
    val hold = g.last().end
    val sw = min(0.085f, 0.032f + (hold - g.first().start) / 1000f * 0.03f)
    val full = remember(color) { SolidColor(color) }
    val dim = remember(color) { SolidColor(color.copy(alpha = color.alpha * 0.62f)) }
    BasicText(
        text,
        modifier.drawWithContent {
            val b = boxes ?: return@drawWithContent
            val t = clock.ms
            val lift = sw * style.fontSize.toPx() * 1.05f
            val minSoft = 6.dp.toPx()
            for (k in pieces.indices) {
                val p = pieces[k]
                val left = b.left[k]
                val top = b.top[k]
                val w = b.width[k]
                val h = b.height[k]
                val r = if (!rise || t < p.start) 0f else {
                    val ud = (hold - p.start).coerceIn(120, 420)
                    val up = if (t < p.start + ud) Overshoot.transform((t - p.start) / ud.toFloat()) else 1f
                    up * if (t > hold) 1f - EaseOutExpo.transform(((t - hold) / 900f).coerceIn(0f, 1f)) else 1f
                }
                val f = ((t - p.start).toFloat() / max(1L, p.end - p.start)).coerceIn(0f, 1f)
                val brush = when {
                    f <= 0f -> dim
                    f >= 1f -> full
                    else -> {
                        // Como el CSS del PC: el borde del relleno es un degradado del 12 % del trozo.
                        val soft = if (p.letter) w * 0.12f else max(minSoft, w * 0.12f)
                        val x = fillX(f, p.weights, p.weightSum, shapes[k], w)
                        Brush.horizontalGradient(
                            0f to color, ((x - soft) / w).coerceIn(0f, 1f) to color, (x / w).coerceIn(0.001f, 1f) to dim.value, 1f to dim.value,
                            startX = 0f, endX = w,
                        )
                    }
                }
                if (r == 0f) {
                    drawText(shapes[k], brush, Offset(left, top), alpha = 1f)
                } else {
                    withTransform({
                        translate(0f, -lift * r)
                        scale(1f + sw * r, 1f + sw * r, Offset(left + w / 2, top + h * 0.88f))
                        // alpha = 1 explícito: sin él, con un degradado se queda la opacidad del pintado anterior (la de la
                        // letra apagada) y la que se está rellenando salía más oscura que las demás.
                    }) { drawText(shapes[k], brush, Offset(left, top), alpha = 1f) }
                }
            }
        },
        style = style,
        onTextLayout = { l ->
            val n = pieces.size
            val lefts = FloatArray(n)
            val tops = FloatArray(n)
            val widths = FloatArray(n)
            val heights = FloatArray(n)
            for (k in 0 until n) {
                val p = pieces[k]
                val first = l.getBoundingBox(p.from)
                lefts[k] = first.left
                tops[k] = first.top
                widths[k] = (if (p.to - 1 == p.from) first.right else l.getBoundingBox(p.to - 1).right) - first.left
                heights[k] = first.height
            }
            boxes = PieceBoxes(lefts, tops, widths, heights)
        },
    )
}

/** Hasta dónde llega el relleno dentro del trozo, en px: el progreso repartido por letras según su peso. */
private fun fillX(f: Float, weights: FloatArray, weightSum: Float, layout: TextLayoutResult, width: Float): Float {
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
private fun GapDots(gap: Row.Gap, active: Boolean, clock: LyricsClock) {
    val c = Oto.colors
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
                    drawCircle(c.text.copy(alpha = lerp(0.28f, 1f, fk)), r, Offset(r + 4.dp.toPx() + k * step, size.height / 2))
                }
            },
    )
}

private val LYRIC = TextStyle(fontFamily = OtoType.lyric.fontFamily, fontWeight = FontWeight.Bold, fontSize = 25.sp, lineHeight = 31.sp, letterSpacing = (-0.3).sp)
private val BG = LYRIC.copy(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
private val ROM = LYRIC.copy(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp)

private val EaseOutQuart = CubicBezierEasing(0.25f, 1f, 0.5f, 1f)
private val EaseOutExpo = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val Overshoot = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

// La letra exacta parece ir atrasada al leerla: va un poco por delante (en el tema de Spotify, 250 ms).
// Como en el tema de Spotify del PC (LYR_LEAD): la letra exacta, al leerla, parece ir atrasada.
private const val LEAD_MS = 250L
private const val DURATION_WAIT_MS = 3_000L
private val RETRY_MS = listOf(20_000L, 90_000L)

/** Sin letra < sin sincronizar < por líneas < palabra a palabra. */
private fun rank(l: Lyrics?) = when (l) {
    is Lyrics.Synced -> if (l.wordByWord) 3 else 2
    is Lyrics.Plain -> 1
    else -> 0
}
// La línea activa queda a esta altura del panel.
// Margen a cada lado del texto para lo que crece al cantarse (ver LyricsPanel).
private val EDGE = 20.dp
private const val ANCHOR = 0.3f
private const val SCROLL_MS = 620
private const val USER_HOLD_MS = 2500L
// Las líneas que se componen en este rato tras abrirse la letra entran en cascada.
private const val CASCADE_WINDOW_NS = 400_000_000L
private const val ROM_MS = 420
private const val GAP_MS = 6000L
private const val GAP_INTRO_MS = 3500L
