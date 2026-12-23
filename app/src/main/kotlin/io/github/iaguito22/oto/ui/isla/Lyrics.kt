package io.github.iaguito22.oto.ui.isla

import io.github.iaguito22.oto.lyrics.rank
import io.github.iaguito22.oto.ui.LYRIC_EDGE
import io.github.iaguito22.oto.ui.LYRICS_CASCADE_NS
import io.github.iaguito22.oto.ui.LYRICS_USER_HOLD_MS
import io.github.iaguito22.oto.ui.LyricStyles
import io.github.iaguito22.oto.ui.LyricsSourceLabel
import io.github.iaguito22.oto.ui.OtherLyrics
import io.github.iaguito22.oto.ui.PlayheadFollower
import io.github.iaguito22.oto.ui.SungLine
import io.github.iaguito22.oto.ui.lyricRowKey
import io.github.iaguito22.oto.ui.lyricsFade
import io.github.iaguito22.oto.ui.scaled
import io.github.iaguito22.oto.ui.ROM_MS
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsQuery
import io.github.iaguito22.oto.lyrics.LyricsSource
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import io.github.iaguito22.oto.ui.LyricRow
import io.github.iaguito22.oto.ui.LyricsClock
import io.github.iaguito22.oto.ui.rowsOf
import io.github.iaguito22.oto.ui.GapDots
import io.github.iaguito22.oto.ui.EaseOutQuart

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
            if (again.lyrics.rank > value.lyrics.rank) value = Loaded(id, again.lyrics)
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
            .requiredSize(width + LYRIC_EDGE * 2, height)
            .lyricsFade(),
    ) {
        AnimatedContent(
            targetState = current,
            contentKey = { it.id to (it.lyrics != null) },
            transitionSpec = { fadeIn(tween(Motion.EFFECTS, delayMillis = 60)) togetherWith fadeOut(tween(Motion.EFFECTS_FAST)) },
            label = "lyrics",
        ) { (id, lyrics) ->
            when (lyrics) {
                null -> Skeleton(rows = 5, modifier = Modifier.padding(start = LYRIC_EDGE, end = LYRIC_EDGE, top = Space.xl))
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = LYRIC_EDGE, vertical = 36.dp)) {
        Row(Modifier.padding(bottom = Space.md).clip(CircleShape).background(c.field).padding(horizontal = 10.dp, vertical = 4.dp)) {
            Text("Sin sincronizar", style = OtoType.label, color = c.textMuted)
        }
        l.lines.forEach { line ->
            if (line.isBlank()) Spacer(Modifier.height(Space.lg))
            else Text(line, style = PLAIN, color = c.text, modifier = Modifier.padding(vertical = 3.dp))
        }
        Source(l.source, synced = false)
        OtherLyrics(q, l)
    }
}

@Composable
private fun SyncedLyrics(q: LyricsQuery, l: Lyrics.Synced, playing: Boolean, connection: PlayerConnection, height: Dp, onFlash: (CueLabel) -> Unit) {
    val id = q.id
    val haptics = LocalHapticFeedback.current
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
    // En hora desde la primera composición: con el reloj a cero, la frase que suena entraba la última de la cascada.
    val clock = remember { LyricsClock().apply { ms = connection.position() + lead } }
    val covered = LocalCovered.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(id, playing, lifecycle, lead) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!playing) {
                while (true) {
                    if (covered()) snapshotFlow { covered() }.first { !it }
                    clock.ms = connection.position() + lead
                    delay(1_500)
                }
            }
            val playhead = PlayheadFollower(connection::position)
            while (true) {
                // Tapada por una hoja se queda quieta: se ve desenfocada a través de ella, y moverla obligaba a desenfocar
                // otra vez toda la pantalla de detrás en cada fotograma. Al destaparse, vuelve a anclarse.
                if (covered()) {
                    snapshotFlow { covered() }.first { !it }
                    playhead.restart()
                }
                withFrameNanos { now -> clock.ms = playhead.at(now) + lead }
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
        val wait = userAt + LYRICS_USER_HOLD_MS - System.currentTimeMillis()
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
        if (dragged || System.currentTimeMillis() - userAt < LYRICS_USER_HOLD_MS) return@LaunchedEffect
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
            key = ::lyricRowKey,
            contentType = { _, r -> if (r is LyricRow.Gap) 0 else 1 },
        ) { i, row ->
            val dist = if (active < 0) i + 1 else i - active
            val cascade = remember { System.nanoTime() - openedAt < LYRICS_CASCADE_NS }
            when (row) {
                is LyricRow.Gap -> Box(Modifier.padding(horizontal = LYRIC_EDGE)) { GapDots(row, dist == 0, clock, Oto.colors.text) }
                is LyricRow.Sung -> SungLine(
                    row.line, dist, if (cascade) i - max(firstActive, 0) else null, fetched?.get(row.line.text), romanize, clock, measurer,
                    LyricStyles.Default, Oto.colors.text, onHold = toggleRom,
                    onTap = {
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        connection.seekTo((row.line.start - lead).coerceAtLeast(0))
                        userAt = 0
                    },
                )
            }
        }
        item {
            Column(Modifier.padding(horizontal = LYRIC_EDGE)) {
                Source(l.source, synced = l.wordByWord)
                OtherLyrics(q, l) { userAt = System.currentTimeMillis() }
            }
        }
    }
}

@Composable
private fun Source(source: String, synced: Boolean) = LyricsSourceLabel(source, synced, Oto.colors.textFaint, Modifier.padding(top = 36.dp))

@Composable
private fun OtherLyrics(q: LyricsQuery, current: Lyrics, onTap: () -> Unit = {}) {
    val app = LocalContext.current.applicationContext as OtoApp
    val choices by app.lyrics.choices.all.collectAsStateWithLifecycle()
    val style = OtoType.label.copy(fontSize = 12.sp)
    val color = Oto.colors.textFaint
    OtherLyrics(
        q, current, app.lyrics, discarded = choices[q.id]?.skip.orEmpty().isNotEmpty(), app.scope, inRow = false, gap = 8.dp,
        failedStyle = style, failedColor = color, Modifier.padding(top = 8.dp), onTap,
    ) { label, action ->
        Text(
            label, style = style, color = color,
            modifier = Modifier.clip(CircleShape).background(color.copy(alpha = .12f)).clickable(onClick = action).padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/** La letra sin sincronizar, algo más pequeña. */
private val PLAIN = LyricStyles.Default.line.scaled(0.86f)

// La letra exacta parece ir atrasada al leerla: va un poco por delante (en el tema de Spotify, 250 ms).
// Como en el tema de Spotify del PC (LYR_LEAD): la letra exacta, al leerla, parece ir atrasada.
private const val LEAD_MS = 250L
private const val DURATION_WAIT_MS = 3_000L
private val RETRY_MS = listOf(20_000L, 90_000L)

// La línea activa queda a esta altura del panel.
private const val ANCHOR = 0.3f
private const val SCROLL_MS = 620
