package io.github.iaguito22.oto.desktop.ui
import java.text.BreakIterator
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.util.lerp
import io.github.iaguito22.oto.lyrics.*
import io.github.iaguito22.oto.Prefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

/**
 * La letra que se puede enseñar con [id]. El reproductor publica el id nuevo un instante antes que su letra: mientras
 * siga la de la canción anterior ([ownerLyrics], la misma instancia), no se enseña (como en el móvil, `Loaded.id`).
 * [Lyrics.Missing] es un objeto único y nunca se oculta.
 */
internal fun lyricsForSong(id: String?, lyrics: Lyrics?, ownerId: String?, ownerLyrics: Lyrics?): Lyrics? =
    if ((lyrics is Lyrics.Synced || lyrics is Lyrics.Plain) && ownerId != null && id != ownerId && lyrics === ownerLyrics) null
    else lyrics

/** Clave del fundido: cambia con la canción o con el tipo de vista, no con una letra reparada de la misma canción. */
internal fun lyricsViewKey(id: String?, lyrics: Lyrics?, loading: Boolean): Pair<String?, Int> = id to when {
    loading -> 0
    lyrics is Lyrics.Synced -> 1
    lyrics is Lyrics.Plain -> 2
    else -> 3
}

/** Quién es la última letra enseñada; solo se escribe tras componer, no provoca recomposiciones. */
private class LyricsOwner { var id: String? = null; var lyrics: Lyrics? = null }

private data class LyricsView(val id: String?, val lyrics: Lyrics?, val loading: Boolean) {
    val key = lyricsViewKey(id, lyrics, loading)
}

@Composable
internal fun MobileLyrics(id: String?, lyrics: Lyrics?, loading: Boolean, playing: Boolean, position: () -> Long, seek: (Long) -> Unit, store: LyricsStore, prefs: Prefs, fontScale:Float = 1f, bottomInset:Dp = 0.dp, about: io.github.iaguito22.oto.playback.NowPlaying? = null) {
    val owner = remember { LyricsOwner() }
    val shown = lyricsForSong(id, lyrics, owner.id, owner.lyrics)
    SideEffect { if (shown != null) { owner.id = id; owner.lyrics = shown } }
    val waiting = loading || (shown == null && lyrics != null)
    val view = remember(id, shown, waiting) { LyricsView(id, shown, waiting) }
    // Como en el móvil (`Lyrics.kt`): al cambiar de canción, la anterior se va en 150 ms y la nueva entra en 200 ms.
    // La que se va deja su reloj quieto; con la misma clave (letra reparada) se actualiza en su sitio, sin cascada.
    AnimatedContent(
        targetState = view,
        modifier = Modifier.fillMaxSize(),
        contentKey = { it.key },
        transitionSpec = { fadeIn(tween(200, delayMillis = 60)) togetherWith fadeOut(tween(150)) },
        label = "lyrics",
    ) { v ->
        LyricsBody(v, live = v.key == view.key, playing, position, seek, store, prefs, fontScale, bottomInset, about)
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun LyricsBody(view: LyricsView, live: Boolean, playing: Boolean, position: () -> Long, seek: (Long) -> Unit, store: LyricsStore, prefs: Prefs, fontScale:Float, bottomInset:Dp, about: io.github.iaguito22.oto.playback.NowPlaying?) {
    val id = view.id
    val query = about?.takeIf { id != null && it.id == id }?.let { LyricsQuery(id!!, it.title, it.artist, it.album, it.durationMs) }
    val lyrics = view.lyrics
    val clock = remember { LyricsClock() }
    val leadMs = if(lyrics is Lyrics.Synced && !lyrics.wordByWord) 100L else 250L
    // El desfase guardado de esta canción (positivo: la letra va más tarde), ver [LyricsStore.offsets].
    val offsets by store.offsets.collectAsState()
    val offset = id?.let { offsets[it] } ?: 0L
    val lead = leadMs - offset
    val romanize by prefs.romanize.collectAsState(initial = true)
    var rom by remember { mutableStateOf<Map<String,String>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(id, lyrics) { rom = if (id != null && lyrics is Lyrics.Synced) store.romanized(id, lyrics) else null }
    // Solo la vista viva sigue el reloj: la que se está yendo se queda en su última línea.
    LaunchedEffect(live, playing, lead, lyrics is Lyrics.Synced) {
        if (!live || lyrics !is Lyrics.Synced) return@LaunchedEffect
        if (!playing) {
            while (true) { clock.ms = position() + lead; delay(500) }
        }
        var anchorPos = position().toDouble()
        var anchorTime = -1L
        val trace = io.github.iaguito22.oto.desktop.LyricsFrameTrace.start()
        // Un paso por fotograma, como en el móvil. Antes había 10 ms de espera entre uno y otro: a 120 Hz (8,3 ms)
        // la letra avanzaba solo en uno de cada dos fotogramas.
        while (true) {
            withFrameNanos { now ->
                trace?.frame(now)
                if (anchorTime < 0) anchorTime = now
                val estimate = anchorPos + (now-anchorTime)/1e6
                val difference = position().toDouble()-estimate
                if (abs(difference)>180) { anchorPos=position().toDouble();anchorTime=now; trace?.let { it.resyncs++ } } else anchorPos+=difference*.08
                clock.ms=(anchorPos+(now-anchorTime)/1e6).toLong()+lead
            }
            if (io.github.iaguito22.oto.desktop.LYRICS_FRAME_GAP_MS > 0) delay(io.github.iaguito22.oto.desktop.LYRICS_FRAME_GAP_MS)
        }
    }
    when {
        view.loading -> LyricsSkeleton()
        lyrics is Lyrics.Synced -> {
            val rows = remember(lyrics) { rowsOf(lyrics.lines) }
            val measurer = rememberTextMeasurer(cacheSize = 256)
            val lyricStyle = remember(fontScale) { LYRIC.copy(fontSize = LYRIC.fontSize * fontScale, lineHeight = LYRIC.lineHeight * fontScale) }
            val backgroundStyle = remember(fontScale) { BG.copy(fontSize = BG.fontSize * fontScale, lineHeight = BG.lineHeight * fontScale) }
            val romanStyle = remember(fontScale) { ROM.copy(fontSize = ROM.fontSize * fontScale, lineHeight = ROM.lineHeight * fontScale) }
            val active by remember(rows) { derivedStateOf(structuralEqualityPolicy()) {
                rows.activeIndexAt(clock.ms) { it.start }
            } }
            // Una letra reparada de la misma canción (espacios de NetEase) llega después: la lista, el seguimiento y la
            // cascada de entrada no vuelven a empezar (la vista entera es de una canción, ver [lyricsViewKey]).
            val list = remember { LazyListState(active.coerceAtLeast(0)) }
            val dragged by list.interactionSource.collectIsDraggedAsState()
            var following by remember { mutableStateOf(true) }
            var syncRequest by remember { mutableIntStateOf(0) }
            var userAt by remember { mutableLongStateOf(0L) }
            LaunchedEffect(dragged) { if (dragged) { following = false; userAt = System.currentTimeMillis() } }
            // Como en el móvil: tras moverla a mano, a los 2,5 s sin tocarla vuelve sola a lo que suena.
            LaunchedEffect(following, dragged, userAt) {
                if (following || dragged) return@LaunchedEffect
                delay(USER_HOLD_MS)
                following = true; syncRequest++
            }
            fun toAnchor(i:Int):Float? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }?.offset?.toFloat()
            // La lista solo se coloca en píxeles enteros y al frenar se veía a saltos (#15): esto es lo que le falta.
            var belowPixel by remember { mutableFloatStateOf(0f) }
            val firstActive = remember { active }
            val openedAt = remember { System.nanoTime() }
            BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
                val fade = 40.dp.toPx()
                val topBrush = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), endY = fade)
                val botBrush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = size.height - fade, endY = size.height)
                val fadeSize = androidx.compose.ui.geometry.Size(size.width, fade)
                val botOffset = Offset(0f, size.height - fade)
                onDrawWithContent {
                    drawContent()
                    drawRect(topBrush, size = fadeSize, blendMode = BlendMode.DstOut)
                    drawRect(botBrush, botOffset, fadeSize, blendMode = BlendMode.DstOut)
                }
            }) {
                LaunchedEffect(active, dragged, following, syncRequest, live) {
                    if (!live || !following || dragged || rows.isEmpty()) return@LaunchedEffect
                    val i = active.coerceAtLeast(0)
                    if (toAnchor(i) == null) { list.scrollToItem(i); return@LaunchedEffect }
                    if (abs(toAnchor(i)!!) < 1f) return@LaunchedEffect
                    var moved = 0f
                    // Si corta otro desplazamiento, sigue desde donde se veía.
                    val from = belowPixel
                    Animatable(0f).animateTo(1f, tween(620, easing = EaseOutQuart)) {
                        val left = toAnchor(i) ?: return@animateTo
                        val want = (1 - value) * (moved + left + from)
                        list.dispatchRawDelta(left - want)
                        val now = toAnchor(i) ?: return@animateTo
                        moved += left - now
                        belowPixel = (want - now).takeIf { abs(it) < 1.5f } ?: 0f
                    }
                }
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().graphicsLayer { translationY = belowPixel }.onPointerEvent(PointerEventType.Scroll, pass = PointerEventPass.Initial) { following = false; userAt = System.currentTimeMillis() }, contentPadding = PaddingValues(top = maxHeight * .3f, bottom = maxHeight * .7f)) {
                    itemsIndexed(
                        rows,
                        key = { i, r -> if (r is Row.Gap) "g:$i:${r.start}" else "s:$i:${r.start}" },
                        contentType = { _, r -> if (r is Row.Gap) 0 else 1 },
                    ) { i, row -> when(row) {
                        is Row.Sung -> {
                            val cascade = remember { System.nanoTime() - openedAt < 400_000_000L }
                            SungLine(
                                row.line, if (active < 0) i + 1 else i - active, if (cascade) i - max(firstActive, 0) else null,
                                rom?.get(row.line.text), romanize, clock, !following, lyricStyle, backgroundStyle, romanStyle, measurer,
                                { scope.launch { prefs.setRomanize(!romanize) } },
                                { following = true; syncRequest++; seek((row.start - lead).coerceAtLeast(0)) },
                            )
                        }
                        is Row.Gap -> GapDots(row, i == active, clock)
                    } }
                    item(key = "source") {
                        LyricsSource(lyrics.source, synced = lyrics.wordByWord)
                        if (query != null) OtherLyrics(query, lyrics, store) { userAt = System.currentTimeMillis(); following = false }
                    }
                }
                if (!following) {
                    Row(Modifier.align(Alignment.BottomCenter).padding(bottom=maxOf(46.dp, bottomInset + 12.dp)).clip(androidx.compose.foundation.shape.RoundedCornerShape(50)).background(Color(0xEE343936)).clickable { following=true; syncRequest++ }.padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Sync,null,Modifier.size(16.dp),tint=Color.White)
                        Text("Sincronizar",style=OtoType.rowSub,color=Color.White)
                    }
                }
            }
        }
        lyrics is Lyrics.Plain -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start=20.dp,end=20.dp,top=20.dp,bottom=20.dp+bottomInset), verticalArrangement = Arrangement.spacedBy(20.dp)) { items(lyrics.lines) { Text(it, style = LYRIC.copy(fontSize=LYRIC.fontSize*fontScale,lineHeight=LYRIC.lineHeight*fontScale), color = Color.White.copy(alpha = .62f)) }; item { Column { LyricsSource(lyrics.source, synced = false); if (query != null) OtherLyrics(query, lyrics, store) } } }
        else -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            val choices by store.choices.all.collectAsState()
            val discarded = id != null && choices[id]?.skip.orEmpty().isNotEmpty()
            Text(if (discarded) "No hay otra letra para esta canción" else "Instrumental o sin letra disponible", style = OtoType.rowSub, color = Color.White.copy(alpha = .36f))
            if (query != null) OtherLyrics(query, Lyrics.Missing, store)
        }
    }
}

/** De dónde viene la letra, al final, como en el móvil. */
@Composable private fun LyricsSource(source: String, synced: Boolean) {
    Text(
        "Letra de $source" + if (synced) "" else " · por líneas",
        style = OtoType.label.copy(fontSize = 11.sp), color = Color.White.copy(alpha = .36f),
        modifier = Modifier.padding(start = EDGE, end = EDGE, top = 36.dp),
    )
}

/**
 * «Esta letra no es»: prueba la siguiente fuente, en los dos dispositivos. Con alguna descartada, «Volver a la primera».
 * La búsqueda no depende de esta vista: cerrar la letra a medias no la deja sin cambiar.
 */
@Composable private fun OtherLyrics(q: LyricsQuery, current: Lyrics, store: LyricsStore, onTap: () -> Unit = {}) {
    val choices by store.choices.all.collectAsState()
    val discarded = choices[q.id]?.skip.orEmpty().isNotEmpty()
    var busy by remember(q.id) { mutableStateOf(false) }
    var failed by remember(q.id) { mutableStateOf(false) }
    fun run(action: suspend () -> Boolean) {
        onTap()
        if (busy) return
        busy = true; failed = false
        lyricsActions.launch {
            failed = !runCatching { action() }.getOrDefault(false)
            busy = false
        }
    }
    @Composable fun Pill(label: String, action: () -> Unit) {
        val hover = remember { MutableInteractionSource() }
        val hovered by hover.collectIsHoveredAsState()
        Text(
            label, style = OtoType.label.copy(fontSize = 11.sp), color = Color.White.copy(alpha = if (hovered) .9f else .5f),
            modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                .hoverable(hover).clickable(onClick = action)
                .background(Color.White.copy(alpha = if (hovered) .12f else .06f)).padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
    Column(Modifier.padding(start = EDGE - 8.dp, end = EDGE, top = 8.dp), Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy) Pill("Buscando otra…") {}
            else {
                if (current != Lyrics.Missing) Pill("Esta letra no es") { run { store.discard(q, current) != LyricsStore.Other.Failed } }
                if (discarded) Pill("Volver a la primera") { run { store.restoreFirst(q) } }
            }
        }
        if (failed) Text("No se pudo buscar. Inténtalo luego.", style = OtoType.label.copy(fontSize = 11.sp), color = Color.White.copy(alpha = .5f))
    }
}

private val lyricsActions = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)

private const val USER_HOLD_MS = 2500L

private val SKELETON_WIDTHS = floatArrayOf(.72f, .94f, .58f, .84f, .65f)
private val SKELETON_SHAPE = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)

@Composable private fun LyricsSkeleton() {
    val pulse = rememberInfiniteTransition(label = "lyricsLoading")
    val alpha = pulse.animateFloat(.07f, .19f, infiniteRepeatable(tween(1050, easing = EaseInOut), RepeatMode.Reverse), label = "lyricsLoadingAlpha")
    Column(Modifier.fillMaxSize().padding(start = 20.dp, top = 48.dp, end = 20.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        for (width in SKELETON_WIDTHS) {
            Box(Modifier.fillMaxWidth(width).height(23.dp).graphicsLayer { this.alpha = alpha.value }.clip(SKELETON_SHAPE).background(Color.White))
        }
    }
}
private const val ROM_MS = 420

/**
 * Un giro que no se ve (0,2 px de punta a punta). Con el texto recto, Skia pega cada letra a un píxel entero en vertical:
 * con la densidad de un monitor, la subida de una palabra (~2 px) iba a saltos y en el móvil no (#15). Menos de 0,029°
 * lo redondea a cero y vuelve a pegarlas.
 */
private const val UNSNAP = 0.032f

/** Lo que Compose da a `Modifier.blur(radius)`. Se anima esto y no el radio: con cualquier radio suma 0,5 y al llegar a cero saltaría. */
private fun blurSigma(density: Density, radius: Dp): Float = with(density) { radius.toPx() } * 0.57735f + 0.5f
private const val MIN_SIGMA = 0.03f
private const val GAP_MS = 6000L
private const val GAP_INTRO_MS = 3500L
private val EDGE = 20.dp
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SungLine(
    line: Line,
    dist: Int,
    order: Int?,
    rom: String?,
    showRom: Boolean,
    clock: LyricsClock,
    browsing: Boolean,
    lyricStyle: TextStyle,
    backgroundStyle: TextStyle,
    romanStyle: TextStyle,
    measurer: TextMeasurer,
    onHold: (() -> Unit)?,
    onTap: () -> Unit,
) {
    val dur = ((line.end - line.start) * 0.3).toInt().coerceIn(420, 1000)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val alphaTarget = when {
        browsing -> if(hovered) 1f else .4f
        dist == 0 -> 1f
        dist < 0 -> 0.34f
        dist == 1 -> 0.62f
        dist == 2 -> 0.42f
        dist == 3 -> 0.3f
        else -> 0.24f
    }
    val alpha = animateFloatAsState(alphaTarget, tween(if (dist == 0) dur / 2 else if (dist < 0) (dur * 1.4f).toInt() else dur, easing = EaseOutQuart), label = "lineAlpha")
    val scale = animateFloatAsState(if (dist == 0) 1.03f else 1f, tween(if (dist == 0) dur else (dur * 1.2f).toInt(), easing = EaseOutQuart), label = "lineScale")
    // Las líneas lejanas se desenfocan, y el enfoque cambia poco a poco: de golpe, daba un salto en cada línea (#15).
    val density = LocalDensity.current
    val blurTarget = if (browsing) 0f else when (abs(dist)) { 0, 1 -> 0f; 2 -> blurSigma(density, 1.2.dp); else -> blurSigma(density, 2.dp) }
    val blur = animateFloatAsState(blurTarget, tween(dur, easing = EaseOutQuart), label = "lineBlur")
    // Al abrir la letra las líneas suben en cascada desde la activa ([order]: su turno; null, ya en su sitio).
    val enter = remember { Animatable(if (order == null) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (order == null) return@LaunchedEffect
        delay(30L + 70L * order.coerceIn(0, 6))
        enter.animateTo(1f, tween(820, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)))
    }
    val active = dist == 0 || dist == -1
    // Las dos siguientes ya se componen (y miden) encendidas pero pintadas como apagadas: así el cambio de línea no
    // tiene que medir letras en el mismo fotograma en que empieza a animarse.
    val preview = !browsing && (dist == 1 || dist == 2)
    val lit = active || preview
    val align = if (line.duet) Alignment.End else Alignment.Start
    val arrangement = if (line.duet) Arrangement.End else Arrangement.Start
    val bgOnly = line.words.isEmpty()

    Column(
        Modifier
            .fillMaxWidth()
            .hoverable(interaction)
            .graphicsLayer {
                val e = enter.value
                this.alpha = alpha.value * e
                translationY = (1 - e) * 46.dp.toPx()
                val s = scale.value * lerp(0.965f, 1f, e)
                scaleX = s; scaleY = s
                rotationZ = UNSNAP
                renderEffect = blur.value.takeIf { it > MIN_SIGMA }?.let {
                    org.jetbrains.skia.ImageFilter.makeBlur(it, it, org.jetbrains.skia.FilterTileMode.DECAL).asComposeRenderEffect()
                }
                // La capa va de borde a borde, con el margen dentro: mientras su opacidad no es 1 se pinta aparte y
                // recortada a sus límites, y la primera letra, que crece desde su centro, perdía su lado de fuera
                // (la H de «Heartbreaker»). Crece desde donde empieza el texto, no desde el borde de la capa.
                val edge = if (size.width > 0f) EDGE.toPx() / size.width else 0f
                transformOrigin = TransformOrigin(if (line.duet) 1f - edge else edge, 0.5f)
            }
            .combinedClickable(interaction, null, onLongClick = onHold, onClick = onTap)
            .padding(horizontal = EDGE, vertical = 9.dp),
        horizontalAlignment = align,
    ) {
        if (!bgOnly) Words(line.words, lyricStyle, lit, clock, arrangement, Color.White, measurer, letters = line.real, preview = preview)
        if (rom != null && !bgOnly) {
            // Se despliega (o se pliega) bajo su línea, en vez de aparecer de golpe.
            AnimatedVisibility(
                showRom,
                enter = expandVertically(tween(ROM_MS, easing = EaseOutQuart), expandFrom = Alignment.Top) + fadeIn(tween(ROM_MS, delayMillis = ROM_MS / 4)),
                exit = shrinkVertically(tween(ROM_MS, easing = EaseOutQuart), shrinkTowards = Alignment.Top) + fadeOut(tween(ROM_MS / 2)),
            ) {
                val romWords = remember(rom, line) { spread(rom, line.words.first().start, line.words.last().end) }
                Words(romWords, romanStyle, lit, clock, arrangement, Color.White.copy(alpha = 0.72f), measurer, rise = false, preview = preview, modifier = Modifier.padding(top = 2.dp))
            }
        }
        if (line.bg.isNotEmpty()) {
            val bgStyle = remember(bgOnly, lyricStyle, backgroundStyle) {
                if (bgOnly) lyricStyle.copy(fontSize = lyricStyle.fontSize * 0.8f, lineHeight = lyricStyle.lineHeight * 0.8f) else backgroundStyle
            }
            Words(line.bg, bgStyle, lit, clock, arrangement,
                Color.White.copy(alpha = if (bgOnly) 0.9f else 0.78f), measurer, letters = line.real, preview = preview, modifier = Modifier.padding(top = if (bgOnly) 0.dp else 4.dp))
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
    preview: Boolean = false,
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
            else LitWord(g, groupTexts[idx], style, color, clock, measurer, rise, letters, gap, preview)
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

private val ONE_WEIGHT = floatArrayOf(1f)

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

private class PieceBoxes(val left: FloatArray, val top: FloatArray, val width: FloatArray, val height: FloatArray)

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
    modifier: Modifier,
    preview: Boolean = false,
) {
    val pieces = remember(g, letters) { piecesOf(g, letters) }
    val canVibrate = remember(pieces, text, letters) { BooleanArray(pieces.size) { k -> val p = pieces[k]; letters && p.letter && (p.from until p.to).any { text[it].isLetterOrDigit() } } }
    val shapes = remember(pieces, style) { pieces.map { measurer.measure(text.substring(it.from, it.to), style, softWrap = false, maxLines = 1) } }
    var boxes by remember(pieces) { mutableStateOf<PieceBoxes?>(null) }
    val hold = g.last().end
    // Una palabra que aún no ha empezado o ya ha terminado de asentarse no
    // cambia visualmente. Evita volver a dibujarla en cada fotograma.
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
                val r = if (!rise || t < p.start) 0f else {
                    val ud = (hold - p.start).coerceIn(120, 420)
                    val up = if (t < p.start + ud) Overshoot.transform((t - p.start) / ud.toFloat()) else 1f
                    up * if (t > hold) 1f - EaseOutExpo.transform(((t - hold) / 900f).coerceIn(0f, 1f)) else 1f
                }
                val f = ((t - p.start).toFloat() / max(1L, p.end - p.start)).coerceIn(0f, 1f)
                val vibrato = letterVibrato(t, p.start, p.end, canVibrate[k])
                val brush = when {
                    f <= 0f -> if (preview) full else dim
                    f >= 1f -> full
                    else -> {
                        // Como el CSS del PC: el borde del relleno es un degradado del 12 % del trozo.
                        // Cuantizar a 0,5 px reutiliza el Brush/SkShader entre fotogramas a 120 Hz sin perder fluidez.
                        val x = fillX(f, p.weights, p.weightSum, shapes[k], w)
                        val step = (x * 2f).toInt()
                        var bCached = if (cachedSteps[k] == step) cachedBrushes[k] else null
                        if (bCached == null) {
                            val soft = if (p.letter) w * 0.12f else max(minSoft, w * 0.12f)
                            bCached = Brush.horizontalGradient(
                                0f to color, ((x - soft) / w).coerceIn(0f, 1f) to color, (x / w).coerceIn(0.001f, 1f) to dim.value, 1f to dim.value,
                                startX = 0f, endX = w,
                            )
                            cachedSteps[k] = step
                            cachedBrushes[k] = bCached
                        }
                        bCached
                    }
                }
                if (vibrato == 0f && r == 0f) {
                    drawText(shapes[k], brush, Offset(left, top), alpha = 1f)
                } else {
                    withTransform({
                        if (vibrato != 0f) translate(vibrato * vibXScale, vibrato * vibYScale)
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

/** Solo vibra una letra sostenida, entrando y saliendo sin saltos durante su propio tiempo. */
internal fun letterVibrato(now: Long, start: Long, end: Long, eligible: Boolean): Float {
    if (!eligible || end - start <= 550L || now <= start + 350L || now >= end) return 0f
    val elapsed = now - start
    val fadeIn = ((elapsed - 350L) / 350f).coerceIn(0f, 1f)
    val fadeOut = ((end - now) / 200f).coerceIn(0f, 1f)
    return sin((elapsed - 350L) * (2.0 * PI * 5.2 / 1000.0)).toFloat() * fadeIn * fadeOut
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
                    drawCircle(Color.White.copy(alpha = lerp(0.28f, 1f, fk)), r, Offset(r + 4.dp.toPx() + k * step, size.height / 2))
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
