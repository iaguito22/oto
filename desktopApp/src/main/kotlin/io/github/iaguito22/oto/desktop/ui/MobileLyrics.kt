package io.github.iaguito22.oto.desktop.ui
import io.github.iaguito22.oto.ui.LYRIC_EDGE
import io.github.iaguito22.oto.ui.LYRICS_CASCADE_NS
import io.github.iaguito22.oto.ui.LYRICS_USER_HOLD_MS
import io.github.iaguito22.oto.ui.LyricStyles
import io.github.iaguito22.oto.ui.LyricsSourceLabel
import io.github.iaguito22.oto.ui.OtherLyrics
import io.github.iaguito22.oto.ui.PlayheadFollower
import io.github.iaguito22.oto.ui.ROM_MS
import io.github.iaguito22.oto.ui.SungLine
import io.github.iaguito22.oto.ui.lyricRowKey
import io.github.iaguito22.oto.ui.lyricsFade
import io.github.iaguito22.oto.ui.scaled
import io.github.iaguito22.oto.ui.handoverMs
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Icon
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.*
import io.github.iaguito22.oto.lyrics.*
import io.github.iaguito22.oto.Prefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*
import io.github.iaguito22.oto.ui.LyricRow
import io.github.iaguito22.oto.ui.LyricsClock
import io.github.iaguito22.oto.ui.rowsOf
import io.github.iaguito22.oto.ui.GapDots
import io.github.iaguito22.oto.ui.EaseOutQuart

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
    val leadMs = if(lyrics is Lyrics.Synced && !lyrics.wordByWord) 100L else 250L
    // El desfase guardado de esta canción (positivo: la letra va más tarde), ver [LyricsStore.offsets].
    val offsets by store.offsets.collectAsState()
    val offset = id?.let { offsets[it] } ?: 0L
    val lead = leadMs - offset
    // En hora desde la primera composición: con el reloj a cero, la frase que suena entraba la última de la cascada.
    val clock = remember { LyricsClock().apply { ms = position() + lead } }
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
        val playhead = PlayheadFollower(position)
        val trace = io.github.iaguito22.oto.desktop.LyricsFrameTrace.start()
        // Un paso por fotograma, como en el móvil. Antes había 10 ms de espera entre uno y otro: a 120 Hz (8,3 ms)
        // la letra avanzaba solo en uno de cada dos fotogramas.
        while (true) {
            withFrameNanos { now ->
                trace?.frame(now)
                clock.ms = playhead.at(now) { trace?.let { it.resyncs++ } } + lead
            }
            if (io.github.iaguito22.oto.desktop.LYRICS_FRAME_GAP_MS > 0) delay(io.github.iaguito22.oto.desktop.LYRICS_FRAME_GAP_MS)
        }
    }
    when {
        view.loading -> LyricsSkeleton()
        lyrics is Lyrics.Synced -> {
            val rows = remember(lyrics) { rowsOf(lyrics.lines) }
            val measurer = rememberTextMeasurer(cacheSize = 256)
            val styles = remember(fontScale) { LyricStyles.Default.scaled(fontScale) }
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
                delay(LYRICS_USER_HOLD_MS)
                following = true; syncRequest++
            }
            fun toAnchor(i:Int):Float? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }?.offset?.toFloat()
            // La lista solo se coloca en píxeles enteros y al frenar se veía a saltos (#15): esto es lo que le falta.
            var belowPixel by remember { mutableFloatStateOf(0f) }
            val firstActive = remember { active }
            // Mientras la letra se abre o se cierra ([LyricsReveal]) sube entera, sin la cascada de entrada.
            val reveal = LocalLyricsReveal.current
            val openedAt = remember { if (Snapshot.withoutReadObservation { reveal?.moving == true }) 0L else System.nanoTime() }
            BoxWithConstraints(Modifier.fillMaxSize().lyricsFade()) {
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
                        key = ::lyricRowKey,
                        contentType = { _, r -> if (r is LyricRow.Gap) 0 else 1 },
                    ) { i, row -> when(row) {
                        is LyricRow.Sung -> {
                            val cascade = remember { System.nanoTime() - openedAt < LYRICS_CASCADE_NS }
                            FocusedLine(
                                row.line, if (active < 0) i + 1 else i - active, if (cascade) i - max(firstActive, 0) else null,
                                rom?.get(row.line.text), romanize, clock, !following, styles, measurer,
                                { scope.launch { prefs.setRomanize(!romanize) } },
                                { following = true; syncRequest++; seek((row.start - lead).coerceAtLeast(0)) },
                                warm = { d -> reveal == null || d <= reveal.warm },
                            )
                        }
                        is LyricRow.Gap -> GapDots(row, i == active, clock, Color.White)
                    } }
                    item(key = "source") {
                        Source(lyrics.source, synced = lyrics.wordByWord)
                        if (query != null) OtherLyrics(query, lyrics, store) { userAt = System.currentTimeMillis(); following = false }
                    }
                }
                val syncMargin = maxOf(46.dp, bottomInset + 12.dp)
                AnimatedVisibility(
                    visible = !following,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = syncMargin),
                    enter = fadeIn(tween(100)) + slideInVertically(spring(.73f, 950f)) { it / 3 },
                    exit = fadeOut(tween(90)) + slideOutVertically(tween(110)) { it / 3 },
                ) {
                    LyricsSyncButton(Modifier.avoidActiveLine(list, active, syncMargin)) {
                        following = true
                        syncRequest++
                    }
                }
            }
        }
        lyrics is Lyrics.Plain -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start=20.dp,end=20.dp,top=20.dp,bottom=20.dp+bottomInset), verticalArrangement = Arrangement.spacedBy(20.dp)) { items(lyrics.lines) { Text(it, style = LyricStyles.Default.line.scaled(fontScale), color = Color.White.copy(alpha = .62f)) }; item { Column { Source(lyrics.source, synced = false); if (query != null) OtherLyrics(query, lyrics, store) } } }
        else -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            val choices by store.choices.all.collectAsState()
            val discarded = id != null && choices[id]?.skip.orEmpty().isNotEmpty()
            Text(if (id == null) "Pon algo a sonar y aquí verás la letra" else if (discarded) "No hay otra letra para esta canción" else "Instrumental o sin letra disponible", style = OtoType.rowSub, color = Color.White.copy(alpha = .36f))
            if (query != null) OtherLyrics(query, Lyrics.Missing, store)
        }
    }
}

/** Solo al leer hacia atrás puede cruzarse la línea activa con el botón. Reservamos el
 * espacio justo encima de ella, sin recomponer la letra al desplazar. */
private fun Modifier.avoidActiveLine(list: LazyListState, active: Int, margin: Dp) = layout { measurable, constraints ->
    val button = measurable.measure(constraints)
    val info = list.layoutInfo
    val row = info.visibleItemsInfo.firstOrNull { it.index == active }
    val bottom = info.viewportEndOffset - margin.roundToPx()
    val lift = if (row != null && row.offset < bottom && row.offset + row.size > bottom - button.height)
        bottom - row.offset
    else 0
    layout(button.width, (button.height + lift).coerceAtMost(constraints.maxHeight)) { button.place(0, 0) }
}

@Composable
internal fun LyricsSyncButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(CircleShape)
            .background(Color(0xF51A1A1A))
            .border(1.dp, Color.White.copy(alpha = .14f), CircleShape)
            .iconAction(onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.GraphicEq, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Text("Sincronizar", style = OtoType.rowSub.copy(fontWeight = FontWeight.Medium), color = Color.White)
    }
}

@Composable private fun Source(source: String, synced: Boolean) =
    LyricsSourceLabel(source, synced, Color.White.copy(alpha = .36f), Modifier.padding(start = LYRIC_EDGE, end = LYRIC_EDGE, top = 36.dp))

@Composable private fun OtherLyrics(q: LyricsQuery, current: Lyrics, store: LyricsStore, onTap: () -> Unit = {}) {
    val choices by store.choices.all.collectAsState()
    val style = OtoType.label.copy(fontSize = 11.sp)
    OtherLyrics(
        q, current, store, discarded = choices[q.id]?.skip.orEmpty().isNotEmpty(), lyricsActions, inRow = true, gap = 6.dp,
        failedStyle = style, failedColor = Color.White.copy(alpha = .5f), Modifier.padding(start = LYRIC_EDGE - 10.dp, end = LYRIC_EDGE, top = 8.dp), onTap,
    ) { label, action ->
        val hover = remember { MutableInteractionSource() }
        val hovered by hover.collectIsHoveredAsState()
        Text(
            label, style = style, color = Color.White.copy(alpha = if (hovered) .9f else .5f),
            modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                .hoverable(hover).clickable(onClick = action)
                .background(Color.White.copy(alpha = if (hovered) .12f else .06f)).padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

private val lyricsActions = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)

private val SKELETON_WIDTHS = floatArrayOf(.72f, .94f, .58f, .84f, .65f)
private val SKELETON_SHAPE = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)

@Composable private fun LyricsSkeleton() {
    val drawing = LocalWindowDrawing.current
    val alpha = remember { mutableFloatStateOf(.13f) }
    LaunchedEffect(drawing) {
        if (!drawing) { alpha.floatValue = .13f; return@LaunchedEffect }
        val t0 = System.nanoTime()
        while (true) {
            val sec = (System.nanoTime() - t0) / 1_000_000_000.0
            val wave = (0.5 - 0.5 * cos(sec * PI / 1.05)).toFloat()
            alpha.floatValue = .07f + .12f * wave
            awaitUiTick()
        }
    }
    Column(Modifier.fillMaxSize().padding(start = 20.dp, top = 48.dp, end = 20.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        for (width in SKELETON_WIDTHS) {
            Box(Modifier.fillMaxWidth(width).height(23.dp).graphicsLayer { this.alpha = alpha.floatValue }.clip(SKELETON_SHAPE).background(Color.White))
        }
    }
}

/**
 * Un giro que no se ve (0,2 px de punta a punta). Con el texto recto, Skia pega cada letra a un píxel entero en vertical:
 * con la densidad de un monitor, la subida de una palabra (~2 px) iba a saltos y en el móvil no (#15). Menos de 0,029°
 * lo redondea a cero y vuelve a pegarlas.
 */
private const val UNSNAP = 0.032f

/** Lo que Compose da a `Modifier.blur(radius)`. Se anima esto y no el radio: con cualquier radio suma 0,5 y al llegar a cero saltaría. */
private fun blurSigma(density: Density, radius: Dp): Float = with(density) { radius.toPx() } * 0.57735f + 0.5f
private const val MIN_SIGMA = 0.03f
private const val BLUR_QUANT_STEP = 0.05f
private const val BLUR_FILTER_CACHE_MAX = 96

/**
 * Caché acotada (LRU) de [RenderEffect] desenfocados por sigma cuantizado a [BLUR_QUANT_STEP] px.
 * Evita crear un `ImageFilter.makeBlur` nativo nuevo por línea y fotograma en cada transición de foco.
 */
internal object LyricBlurFilterCache {
    private val map = object : LinkedHashMap<Int, RenderEffect>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, RenderEffect>?): Boolean =
            size > BLUR_FILTER_CACHE_MAX
    }

    @Synchronized
    fun get(sigma: Float): RenderEffect {
        val bucket = (sigma / BLUR_QUANT_STEP).roundToInt().coerceAtLeast(1)
        return map.getOrPut(bucket) {
            val q = bucket * BLUR_QUANT_STEP
            org.jetbrains.skia.ImageFilter.makeBlur(q, q, org.jetbrains.skia.FilterTileMode.DECAL).asComposeRenderEffect()
        }
    }

    @Synchronized
    fun size(): Int = map.size

    @Synchronized
    fun clear() = map.clear()
}

private class BakedLineKey(
    val line: Line,
    val rom: String?,
    val showRom: Boolean,
    val styles: LyricStyles,
    val density: Float,
    val fontScale: Float,
    val sigma: Float,
    val width: Int,
    val height: Int,
) {
    override fun equals(other: Any?): Boolean =
        other is BakedLineKey &&
            width == other.width &&
            height == other.height &&
            showRom == other.showRom &&
            density == other.density &&
            fontScale == other.fontScale &&
            sigma == other.sigma &&
            rom == other.rom &&
            (styles === other.styles || (styles.line == other.styles.line && styles.background == other.styles.background && styles.roman == other.styles.roman)) &&
            line == other.line

    override fun hashCode(): Int {
        var r = line.hashCode()
        r = 31 * r + (rom?.hashCode() ?: 0)
        r = 31 * r + showRom.hashCode()
        r = 31 * r + styles.line.hashCode()
        r = 31 * r + density.hashCode()
        r = 31 * r + fontScale.hashCode()
        r = 31 * r + sigma.hashCode()
        r = 31 * r + width
        r = 31 * r + height
        return r
    }
}

private class BlurredLineCache {
    var key: BakedLineKey? = null
    var image: org.jetbrains.skia.Image? = null
    var pad: Int = 0
    var failed by mutableStateOf(false)

    fun clear() {
        image?.close()
        image = null
        key = null
        pad = 0
    }
}

/**
 * Rasteriza el contenido de una línea quieta y aplica el mismo `ImageFilter.makeBlur(sigma, sigma, DECAL)`
 * una sola vez en una `Surface` Skia fuera de pantalla. En los fotogramas siguientes solo se blitea la imagen.
 */
private fun ContentDrawScope.captureBlurredLine(
    sigma: Float,
    density: Density,
    layoutDirection: LayoutDirection,
): Pair<org.jetbrains.skia.Image, Int>? {
    val w = size.width.roundToInt()
    val h = size.height.roundToInt()
    if (w <= 0 || h <= 0) return null
    val pad = ceil(sigma * 3f).toInt().coerceAtLeast(1)
    val bw = w + pad * 2
    val bh = h + pad * 2
    if (bw > 4096 || bh > 4096) return null
    val srcSurface = org.jetbrains.skia.Surface.makeRasterN32Premul(bw, bh) ?: return null
    val srcImage = try {
        val sc = srcSurface.canvas
        sc.clear(0)
        sc.save()
        sc.translate(pad.toFloat(), pad.toFloat())
        val prevCanvas = drawContext.canvas
        val prevSize = drawContext.size
        val prevDensity = drawContext.density
        val prevDir = drawContext.layoutDirection
        drawContext.canvas = sc.asComposeCanvas()
        drawContext.size = size
        drawContext.density = density
        drawContext.layoutDirection = layoutDirection
        try {
            drawContent()
        } finally {
            drawContext.canvas = prevCanvas
            drawContext.size = prevSize
            drawContext.density = prevDensity
            drawContext.layoutDirection = prevDir
        }
        sc.restore()
        srcSurface.makeImageSnapshot()
    } finally {
        srcSurface.close()
    }
    val dstSurface = org.jetbrains.skia.Surface.makeRasterN32Premul(bw, bh) ?: run {
        srcImage.close()
        return null
    }
    return try {
        val dc = dstSurface.canvas
        dc.clear(0)
        org.jetbrains.skia.ImageFilter.makeBlur(sigma, sigma, org.jetbrains.skia.FilterTileMode.DECAL).use { filter ->
            org.jetbrains.skia.Paint().use { paint ->
                paint.imageFilter = filter
                dc.drawImage(srcImage, 0f, 0f, paint)
            }
        }
        dstSurface.makeImageSnapshot() to pad
    } finally {
        srcImage.close()
        dstSurface.close()
    }
}

/** Una línea con lo que solo tiene el PC: el desenfoque de las lejanas, el temblor de las letras sostenidas y el giro de [UNSNAP]. */
@Composable
internal fun FocusedLine(
    line: Line,
    dist: Int,
    order: Int?,
    rom: String?,
    showRom: Boolean,
    clock: LyricsClock,
    browsing: Boolean,
    styles: LyricStyles,
    measurer: TextMeasurer,
    onHold: () -> Unit,
    onTap: () -> Unit,
    warm: (Int) -> Boolean,
) {
    // El enfoque cambia poco a poco: de golpe, daba un salto en cada línea (#15).
    val density = LocalDensity.current
    val blurTarget = if (browsing) 0f else when (abs(dist)) { 0, 1 -> 0f; 2 -> blurSigma(density, 1.2.dp); else -> blurSigma(density, 2.dp) }
    val blur = animateFloatAsState(blurTarget, tween(handoverMs(line), easing = EaseOutQuart), label = "lineBlur")
    val preview = !browsing && (dist == 1 || dist == 2) && warm(dist)
    // Si la pronunciación se está desplegando/plegando, esperamos a que termine para hornear el snapshot.
    var romSettled by remember { mutableStateOf(showRom) }
    var romSettling by remember { mutableStateOf(false) }
    LaunchedEffect(showRom) {
        if (showRom != romSettled) {
            romSettling = true
            delay(ROM_MS + 32L)
            romSettled = showRom
            romSettling = false
        }
    }
    val cache = remember { BlurredLineCache() }
    DisposableEffect(Unit) {
        onDispose { cache.clear() }
    }
    val canBake = !browsing &&
        !preview &&
        abs(dist) >= 2 &&
        blurTarget > MIN_SIGMA &&
        blur.value == blurTarget &&
        !romSettling
    val useBaked = canBake && !cache.failed
    val contentModifier = if (useBaked) {
        Modifier.drawWithContent {
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (w <= 0 || h <= 0) {
                drawContent()
                return@drawWithContent
            }
            val key = BakedLineKey(line, rom, showRom, styles, density.density, density.fontScale, blurTarget, w, h)
            if (cache.key != key || cache.image == null) {
                cache.clear()
                val baked = runCatching { captureBlurredLine(blurTarget, this, layoutDirection) }.getOrNull()
                if (baked != null) {
                    cache.key = key
                    cache.image = baked.first
                    cache.pad = baked.second
                } else {
                    cache.failed = true
                }
            }
            val img = cache.image
            if (img != null) {
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawImage(img, -cache.pad.toFloat(), -cache.pad.toFloat())
                }
            } else {
                drawContent()
            }
        }
    } else {
        Modifier
    }
    SungLine(
        line, dist, order, rom, showRom, clock, measurer, styles, Color.White, onHold, onTap,
        // Las dos siguientes ya se componen encendidas: así el cambio de línea no tiene que medir letras en el mismo
        // fotograma en que empieza a animarse.
        preview = preview,
        vibrato = true,
        contentModifier = contentModifier,
    ) {
        rotationZ = UNSNAP
        renderEffect = if (useBaked) {
            null
        } else {
            blur.value.takeIf { it > MIN_SIGMA }?.let { LyricBlurFilterCache.get(it) }
        }
    }
}
