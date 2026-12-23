package io.github.iaguito22.oto.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import io.github.iaguito22.oto.*
import io.github.iaguito22.oto.account.*
import io.github.iaguito22.oto.desktop.playback.*
import io.github.iaguito22.oto.desktop.ui.awaitUiTick
import io.github.iaguito22.oto.desktop.ui.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal enum class MiniCoverAction { Toggle, Previous, Next, None }

internal fun miniCoverAction(displacement: Offset, moved: Boolean, threshold: Float): MiniCoverAction {
    if (!moved) return MiniCoverAction.Toggle
    if (kotlin.math.abs(displacement.x) < threshold || kotlin.math.abs(displacement.x) <= kotlin.math.abs(displacement.y)) {
        return MiniCoverAction.None
    }
    return if (displacement.x > 0f) MiniCoverAction.Previous else MiniCoverAction.Next
}

@Composable
private fun MiniArtwork(url: String?, size: Dp, enabled: Boolean, onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit) {
    val toggle by rememberUpdatedState(onToggle)
    val canToggle by rememberUpdatedState(enabled)
    val previous by rememberUpdatedState(onPrev)
    val next by rememberUpdatedState(onNext)
    val interaction = remember { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    val settling = remember { Animatable(0f) }
    var settleJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    val hovered by interaction.collectIsHoveredAsState()
    val keyPressed by interaction.collectIsPressedAsState()
    var pointerPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        when {
            dragging -> .97f
            pointerPressed || keyPressed -> .91f
            hovered -> 1.035f
            else -> 1f
        }, spring(.75f, 900f), label = "miniArtworkScale",
    )
    fun settle() {
        settleJob?.cancel()
        settleJob = scope.launch {
            settling.snapTo(offsetX)
            dragging = false
            settling.animateTo(0f, spring(.72f, 480f))
        }
    }
    Box(Modifier.size(size).pointerHoverIcon(PointerIcon.Hand).clip(RoundedCornerShape(MiniRadius - ArtInset)).background(Color.White.copy(.07f))
        .pointerInput(Unit) {
            // Una sola secuencia decide entre clic y gesto. El clic accesible y de teclado sigue en clickable.
            awaitEachGesture {
                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                down.consume()
                settleJob?.cancel()
                val startOffset = if (dragging) offsetX else settling.value
                offsetX = startOffset
                dragging = false
                pointerPressed = true
                val tapSlop = viewConfiguration.touchSlop.coerceAtMost(7.dp.toPx())
                val limit = this.size.width * .58f
                var moved = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                        val displacement = change.position - down.position
                        moved = moved || displacement.getDistance() > tapSlop
                        change.consume()
                        if (!change.pressed) {
                            when (miniCoverAction(displacement, moved, maxOf(16.dp.toPx(), this.size.width * .25f))) {
                                MiniCoverAction.Toggle -> if (canToggle) toggle()
                                MiniCoverAction.Previous -> previous()
                                MiniCoverAction.Next -> next()
                                MiniCoverAction.None -> Unit
                            }
                            break
                        }
                        if (moved) {
                            pointerPressed = false
                            dragging = kotlin.math.abs(displacement.x) > kotlin.math.abs(displacement.y)
                            offsetX = if (dragging) (startOffset + displacement.x * .9f).coerceIn(-limit, limit) else 0f
                        }
                    }
                } finally {
                    pointerPressed = false
                    if (moved || startOffset != 0f) settle()
                }
            }
        }.clickable(interaction, null, onClickLabel = "Reproducir o pausar", role = androidx.compose.ui.semantics.Role.Button, enabled = enabled, onClick = onToggle)
        .semantics {
            customActions = listOf(
                androidx.compose.ui.semantics.CustomAccessibilityAction("Anterior") { previous(); true },
                androidx.compose.ui.semantics.CustomAccessibilityAction("Siguiente") { next(); true },
            )
        }, contentAlignment = Alignment.Center) {
        Crossfade(url, animationSpec = tween(150), label = "miniArtwork",
            modifier = Modifier.fillMaxSize().graphicsLayer {
                translationX = if (dragging) offsetX else settling.value
                rotationZ = translationX / this.size.width.coerceAtLeast(1f) * 13f
                scaleX = scale
                scaleY = scale
            }) { artwork ->
            LibraryArt(artwork, Modifier.fillMaxSize(), rounded = false)
        }
    }
}

/** Botón sin fondo, como los de Spotify: se ilumina al pasar el puntero. */
@Composable
internal fun DockButton(icon: ImageVector, label: String, tint: Color, size: Dp = 36.dp, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (pressed) .9f else if (hovered) 1.06f else 1f, spring(.55f, 1100f))
    val keyboard = LocalKeyboardNav.current
    val ink by animateColorAsState(if ((hovered || focused && keyboard) && enabled && tint.alpha < 1f) tint.copy(alpha = 1f) else tint, tween(80))
    val wash by animateFloatAsState(if (enabled && (hovered || focused && keyboard)) .095f else 0f, tween(90), label = "dockHover")
    Box(Modifier.size(size).clip(CircleShape).background(ink.copy(alpha = wash))
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
        .clickable(source, null, enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = ink, modifier = Modifier.size(size * .56f).graphicsLayer { scaleX = scale; scaleY = scale })
        ButtonTip(label, hovered, pressed)
    }
}

/** Botón de modo (aleatorio, repetir, letra): encendido lleva el acento y un punto debajo. */
@Composable
private fun ToggleDockButton(icon: ImageVector, label: String, on: Boolean, accent: Color, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.BottomCenter) {
        DockButton(icon, label, if (on) accent else Color.White.copy(.68f), onClick = onClick)
        val dot by animateFloatAsState(if (on) 1f else 0f, tween(110), label = "punto")
        Box(Modifier.padding(bottom = 1.dp).size(4.dp).graphicsLayer { alpha = dot; scaleX = dot; scaleY = dot }.clip(CircleShape).background(accent))
    }
}

/** Aparte para que abrir la letra solo recomponga su botón, y no el dock entero. */
@Composable
private fun LyricsDockButton(open: () -> Boolean, accent: Color, onClick: () -> Unit) {
    val on = open()
    ToggleDockButton(if (on) MobileIcons.lyrics else DockIcons.lyrics, "Letra (Ctrl+L)", on, accent, onClick)
}

/**
 * Dock flotante de cristal: muestrea lo que tiene detrás (desenfocado) y deja los controles centrados en él.
 * Con la ventana normal no se esconde nada; en el mini se van quitando cosas según el ancho.
 */
internal val DockBackdropColorFilter: ColorFilter = run {
    val saturation = ColorMatrix().apply { setToSaturation(1.9f) }
    val light = ColorMatrix(floatArrayOf(1.04f, 0f, 0f, 0f, 0f, 0f, 1.04f, 0f, 0f, 0f, 0f, 0f, 1.04f, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
    saturation.timesAssign(light)
    ColorFilter.colorMatrix(saturation)
}

@Composable
internal fun Dock(modifier: Modifier, mini: Boolean, customFrame: Boolean, dockBlurLayer: GraphicsLayer, backdropImage: ImageBitmap?, backdropOpacity: Float,
    now: io.github.iaguito22.oto.playback.NowPlaying, position: StateFlow<Long>, drawing: Boolean,
    accent: Color, saved: Boolean, shuffle: Boolean, loopMode: LoopMode, lyricsOpen: () -> Boolean,
    nextMix: DesktopPlayerConnection.NextMix?,
    onToggle: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit, onSwipePrev: () -> Unit, onSeek: (Long) -> Unit,
    onShuffle: () -> Unit, onLoop: () -> Unit, onLyrics: () -> Unit, onSave: () -> Unit,
    volume: Float, onVolume: (Float) -> Unit, onMute: () -> Unit, onMini: () -> Unit,
    onMinimize: () -> Unit, onClose: () -> Unit, onDragWindow: () -> Unit,
    onCover: (() -> Unit)?, onArtist: (String, String?) -> Unit,
    pinned: Boolean, onPin: () -> Unit, coverMenu: () -> List<ContextMenuItem> = { emptyList() },
    showRemaining: Boolean = false, onRemaining: () -> Unit = {}, volumePercent: Boolean = DesktopPreferences.showVolumePercentage) {
    val dim = Color.White.copy(.68f)
    val shape = RoundedCornerShape(if (mini) MiniRadius else DockRadius)
    val glass = androidx.compose.ui.graphics.lerp(Color(0xFF1A1A1A), accent, .42f)
    val rim = androidx.compose.ui.graphics.lerp(Color.White, accent, .48f)
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val currentDrag by rememberUpdatedState(onDragWindow)
    val currentMini by rememberUpdatedState(onMini)
    var dockFocused by remember { mutableStateOf(false) }
    // Fijado encima se nota sin pasar el ratón: el borde de arriba toma el color de la carátula (abajo está la barra de tiempo).
    val pinGlow by animateFloatAsState(if (mini && pinned) 1f else 0f, tween(260), label = "miniFijado")
    BoxWithConstraints(modifier
        .hoverable(hover).onFocusChanged { dockFocused = it.hasFocus }
        .shadow(if (mini) 0.dp else 18.dp, shape, clip = false, ambientColor = Color.Black.copy(.4f), spotColor = Color.Black.copy(.4f)).clip(shape)
        .border(1.dp, Brush.linearGradient(listOf(rim.copy(.28f), rim.copy(.075f), rim.copy(.17f))), shape)
        .then(if (mini) Modifier.border(1.5.dp, Brush.verticalGradient(0f to accent.copy(alpha = .95f * pinGlow), .8f to accent.copy(alpha = 0f)), shape) else Modifier)) {
        // Cristal: reutiliza la franja 0,25× ya desenfocada (0 FBOs extra al avanzar el progreso).
        Canvas(Modifier.fillMaxSize()) {
            if (mini) {
                drawRect(Color(0xFF060607))
                if (backdropImage != null && drawing) {
                    // El color queda en los extremos; bajo los botones, un velo para que se lean con cualquier carátula.
                    val scaleCrop = maxOf(size.width / backdropImage.width, size.height / backdropImage.height)
                    val drawW = (backdropImage.width * scaleCrop).roundToInt().coerceAtLeast(1)
                    val drawH = (backdropImage.height * scaleCrop).roundToInt().coerceAtLeast(1)
                    val ox = ((size.width - drawW) * 0.5f).roundToInt()
                    val oy = ((size.height - drawH) * 0.5f).roundToInt()
                    drawImage(
                        backdropImage,
                        dstOffset = androidx.compose.ui.unit.IntOffset(ox, oy),
                        dstSize = androidx.compose.ui.unit.IntSize(drawW, drawH),
                        alpha = backdropOpacity,
                        colorFilter = MiniBackdropBoostFilter,
                    )
                    drawRect(MiniVeil)
                    drawRect(MiniFloor)
                }
            } else {
                // La franja se graba con el tamaño final del dock: mientras se mueve se estira lo que falte (desenfocada, no se nota).
                val strip = dockBlurLayer.size
                if (strip.width > 0 && strip.height > 0) scale(size.width / strip.width, size.height / strip.height, Offset.Zero) { drawLayer(dockBlurLayer) }
            }
        }
        Box(Modifier.matchParentSize().background(Color(0x79111113))
            .background(Brush.linearGradient(0f to glass.copy(.28f), .4f to glass.copy(.08f), 1f to glass.copy(.20f))))
        Box(Modifier.matchParentSize().drawWithCache {
            // Brillo interior del acento y filos: luz arriba (30 %) y rebote abajo (9 %).
            val glow = 17.dp.toPx()
            val topB = Brush.verticalGradient(listOf(accent.copy(.125f), Color.Transparent), endY = glow)
            val botB = Brush.verticalGradient(listOf(Color.Transparent, accent.copy(.12f)), startY = size.height - glow)
            val leftB = Brush.horizontalGradient(listOf(accent.copy(.12f), Color.Transparent), endX = glow)
            val rightB = Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(.12f)), startX = size.width - glow)
            val topLine = rim.copy(.30f)
            val botLine = rim.copy(.055f)
            val oneDp = 1.dp.toPx()
            onDrawBehind {
                drawRect(topB)
                drawRect(botB)
                drawRect(leftB)
                drawRect(rightB)
                drawRect(topLine, size = androidx.compose.ui.geometry.Size(size.width, oneDp))
                drawRect(botLine, topLeft = Offset(0f, size.height - oneDp), size = androidx.compose.ui.geometry.Size(size.width, oneDp))
            }
        })
        // Solo el cristal libre arrastra la ventana. La carátula y los controles conservan sus gestos.
        if (mini) Box(Modifier.matchParentSize()
            .pointerInput(Unit) { detectDragGestures(onDragStart = { currentDrag() }) { change, _ -> change.consume() } }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { currentMini() }) })
        val w = maxWidth - 16.dp - if (mini) 24.dp else 0.dp
        // El centro solo pide lo que ocupan sus botones: el resto es para el título y, al otro lado, el volumen.
        val side = (if (mini) maxOf(w * .3f, 76.dp).coerceAtMost((w - 150.dp) / 2) else dockSide(w)).coerceAtLeast(0.dp)
        val center = w - side * 2
        val showVolumeSlider = !mini || w >= 600.dp
        val showModes = !mini || center >= 228.dp
        val showLyrics = !mini || w >= 430.dp
        val showTimes = !mini || w >= 420.dp
        val showText = !mini || side >= 170.dp
        val loopIcon = if (loopMode == LoopMode.One) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat
        val width = maxWidth
        if (mini) {
            val coverOnly = width < 148.dp
            val transport = width >= 286.dp
            val fit = miniVolumeFit(width, volumePercent)
            val showMiniModes = width >= MiniModesWidth
            val showMiniText = width >= 396.dp
            val playCenter = maxOf(width / 2, 96.dp).coerceAtMost((width - 52.dp).coerceAtLeast(0.dp))
            val groupWidth = if (showMiniModes) 218.dp else if (transport) 138.dp else 50.dp
            Row(Modifier.align(Alignment.TopStart).padding(start = ArtInset, top = ArtInset).height(DockHeight - ArtInset * 2)
                .width((playCenter - groupWidth / 2 - 15.dp).coerceAtLeast(60.dp)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                // En el mini el menú sale en ventana propia: la del mini es demasiado baja para un desplegable.
                SongContextMenu(coverMenu, floating = true) { MiniArtwork(now.artwork, MiniCover, now.id != null, onToggle, onSwipePrev, onNext) }
                if (showMiniText) Column(Modifier.weight(1f)) {
                    // Si no cabe, al pasar el ratón el título se desliza entero.
                    Text(now.title.ifBlank { "Oto" }, Modifier.steadyLine(OtoType.rowTitle).then(if (hovered) Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 500) else Modifier),
                        style = OtoType.rowTitle, maxLines = 1, softWrap = false, overflow = if (hovered) TextOverflow.Clip else TextOverflow.Ellipsis)
                    val miniMix = remember(nextMix) { MixPrepStateMachine.resolve(nextMix, mixing = false) }
                    when {
                        now.buffering && now.error == null -> Text("Preparando…", style = OtoType.rowSub, color = dim)
                        miniMix is MixPrepUiState.Preparing -> CompositionLocalProvider(LocalWindowDrawing provides drawing) {
                            // Las frases largas no caben: aquí, lo justo para no cortarse.
                            val room = playCenter - groupWidth / 2 - 92.dp
                            MixPrepCompactStrip(miniMix, accent, bar = false,
                                shortPhrase = if (room >= 112.dp) "Preparando" else if (room >= 84.dp) "Mezcla" else "")
                        }
                        else -> TrackArtists(now, dim, onArtist)
                    }
                }
            }
            if (!coverOnly) Row(Modifier.align(Alignment.TopStart).offset(x = playCenter - groupWidth / 2, y = 8.dp)
                .width(groupWidth).height(60.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
                if (showMiniModes) ToggleDockButton(Icons.Rounded.Shuffle, "Aleatorio", shuffle, accent, onShuffle)
                if (transport) DockButton(Icons.Rounded.SkipPrevious, "Anterior", Color.White.copy(.9f), size = 40.dp, onClick = onPrev)
                DockPlay(now.playing, now.id != null, accent, onToggle)
                if (transport) DockButton(Icons.Rounded.SkipNext, "Siguiente", Color.White.copy(.9f), size = 40.dp, onClick = onNext)
                if (showMiniModes) ToggleDockButton(loopIcon, "Repetir", loopMode != LoopMode.Off, accent, onLoop)
            }
            if (transport) Row(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = MiniStrip).height(60.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val preview = remember { mutableStateOf<Float?>(null) }
                val shownVolume = preview.value ?: volume
                if (now.id != null && fit.save) SaveButton(saved, accent, onSave)
                Row(Modifier.volumeWheel(volume, onVolume), verticalAlignment = Alignment.CenterVertically) {
                DockButton(DockIcons.volume(shownVolume),
                    if (volume <= 0f) "Activar sonido" else "Silenciar", dim, onClick = onMute)
                if (fit.slider > 0.dp) {
                    DockSlider(shownVolume, Modifier.width(fit.slider), "Volumen", preview, accent = accent, live = true, onCommit = onVolume)
                    if (fit.percent) VolumePercentage(shownVolume, Modifier.padding(start = 4.dp).width(40.dp), always = true)
                }
                }
            }
        } else Row(Modifier.fillMaxWidth().padding(start = ArtInset, end = ArtInset, top = ArtInset).height(DockHeight - ArtInset * 2), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.width(side), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SongContextMenu(coverMenu) {
                    Box(Modifier.size(minOf(DockHeight - ArtInset * 2, side)).clip(RoundedCornerShape(DockRadius - ArtInset)).background(Color.White.copy(.07f)).trackLink(onCover, "Abrir origen de la reproducción")) {
                        LibraryArt(now.artwork, Modifier.fillMaxSize(), rounded = false)
                    }
                }
                if (showText) Column(Modifier.weight(1f, fill = false)) {
                    Text(now.title.ifBlank { "Oto" }, Modifier.steadyLine(OtoType.rowTitle), style = OtoType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (now.buffering && now.error == null) Text("Preparando…", style = OtoType.rowSub, color = dim)
                    else TrackArtists(now, dim, onArtist)
                }
                if (now.id != null && showText) SaveButton(saved, accent, onSave)
            }
            Row(Modifier.width(center), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                if (showModes) ToggleDockButton(Icons.Rounded.Shuffle, "Aleatorio", shuffle, accent, onShuffle)
                DockButton(Icons.Rounded.SkipPrevious, "Anterior (Ctrl+←)", Color.White.copy(.9f), size = 44.dp, onClick = onPrev)
                DockPlay(now.playing, now.id != null, accent, onToggle)
                DockButton(Icons.Rounded.SkipNext, "Siguiente (Ctrl+→)", Color.White.copy(.9f), size = 44.dp, onClick = onNext)
                if (showModes) ToggleDockButton(loopIcon, "Repetir", loopMode != LoopMode.Off, accent, onLoop)
            }
            Row(Modifier.width(side), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End)) {
                if (showLyrics) LyricsDockButton(lyricsOpen, accent, onLyrics)
                val volumePreview = remember { mutableStateOf<Float?>(null) }
                val shownVolume = volumePreview.value ?: volume
                Row(Modifier.weight(1f, fill = false).volumeWheel(volume, onVolume), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                DockButton(DockIcons.volume(shownVolume),
                    if (volume <= 0f) "Activar sonido" else "Silenciar", dim, onClick = onMute)
                if (showVolumeSlider) {
                    // Con el porcentaje encendido, la barra se acorta para hacerle sitio: con los dos paneles abiertos el lado se queda en 196–199 dp.
                    DockSlider(shownVolume, Modifier.widthIn(min = if (volumePercent) 40.dp else 56.dp, max = 96.dp).weight(1f, fill = false), "Volumen", volumePreview, accent = accent, live = true, onCommit = onVolume)
                    if (volumePercent) VolumePercentage(shownVolume, Modifier.width(38.dp), always = true)
                }
                }
                if (!mini) DockButton(Icons.Rounded.PictureInPictureAlt, "Mini reproductor (Ctrl+Mayús+M)", dim, onClick = onMini)
            }
        }
        // La barra de tiempo va por el borde de abajo del dock, con los tiempos encima de sus extremos.
        if (!mini || w >= 220.dp) DockProgress(now.id, now.durationMs, position, drawing, nextMix, accent, hovered, showTimes,
            Modifier.align(Alignment.BottomCenter).padding(end = if (mini && !showTimes) 24.dp else 0.dp), onSeek, bubble = !mini, showRemaining, onRemaining)
        // En el mini, los botones de la ventana viven en una franja propia del borde derecho: nunca tapan los controles.
        if (mini) {
            val extras by animateFloatAsState(if (hovered || dockFocused) 1f else 0f, tween(110), label = "extrasMini")
            // Encogido hasta el cuadrado, la columna queda sobre la carátula: un velo a la derecha para que se lea.
            if (width < ArtInset + MiniCover + MiniStrip) Box(Modifier.align(Alignment.TopStart).padding(ArtInset).size(MiniCover)
                .graphicsLayer { alpha = extras }.clip(RoundedCornerShape(MiniRadius - ArtInset))
                .background(Brush.horizontalGradient(.3f to Color.Transparent, .75f to Color.Black.copy(.78f))))
            val glyphSize = if (LocalDesktopUpdate.current?.release != null && customFrame) 14.dp else 18.dp
            Column(Modifier.align(Alignment.CenterEnd).padding(end = 4.dp).fillMaxHeight().width(24.dp).padding(top = 1.dp, bottom = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                DesktopUpdateButton(accent, 18.dp)
                Column(Modifier.weight(1f).graphicsLayer { alpha = extras; translationX = (1f - extras) * 6f },
                    verticalArrangement = Arrangement.SpaceEvenly, horizontalAlignment = Alignment.CenterHorizontally) {
                    if (extras > 0f) {
                        WindowGlyph(Icons.Rounded.OpenInFull, "Abrir Oto", true, accent, currentMini, glyphSize)
                        MiniPin(pinned, accent, onPin, glyphSize)
                        if (customFrame) {
                            WindowGlyph(Icons.Rounded.Remove, "Minimizar", true, accent, onMinimize, glyphSize)
                            WindowGlyph(Icons.Rounded.Close, "Cerrar", true, Color(0xFFFF737B), onClose, glyphSize)
                        }
                    }
                }
            }
        }
    }
}

/** La chincheta del mini: hueca e inclinada cuando está suelta; al fijar se rellena y se clava recta con rebote. */
@Composable
private fun MiniPin(pinned: Boolean, accent: Color, onPin: () -> Unit, size: Dp) {
    val tilt = animateFloatAsState(if (pinned) 0f else 40f, spring(.42f, 420f), label = "chincheta")
    Box(Modifier.graphicsLayer { rotationZ = tilt.value }) {
        WindowGlyph(if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin, if (pinned) "Dejar de fijar encima" else "Fijar encima de todo",
            true, accent, onPin, size, tint = if (pinned) accent else null)
    }
}

/** Reproducir / pausa: solo el icono, grande y blanco; al pasar el puntero se enciende un resplandor del acento detrás. */
@Composable
private fun DockPlay(playing: Boolean, enabled: Boolean, accent: Color, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val keyboard = LocalKeyboardNav.current
    val scale by animateFloatAsState(if (pressed) .88f else if (hovered && enabled) 1.1f else 1f, spring(.5f, 1000f), label = "dockPlay")
    val glowState = animateFloatAsState(if (enabled && (hovered || focused && keyboard)) 1f else 0f, tween(110), label = "brilloPlay")
    val ink by animateFloatAsState(if (enabled) 1f else .3f, tween(110), label = "tintaPlay")
    Box(Modifier.size(50.dp)
        .drawWithCache {
            val brush = Brush.radialGradient(listOf(accent.copy(alpha = .45f), Color.Transparent), radius = size.minDimension * .62f)
            onDrawBehind {
                val g = glowState.value
                if (g > 0.001f) drawCircle(brush, radius = size.minDimension * .62f, alpha = g)
            }
        }
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
        .clickable(interaction, null, enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        androidx.compose.animation.AnimatedContent(playing, transitionSpec = {
            (fadeIn(tween(90)) + androidx.compose.animation.scaleIn(spring(.6f, 1100f), .6f)) togetherWith (fadeOut(tween(60)) + androidx.compose.animation.scaleOut(tween(80), .6f))
        }, label = "iconoPlay") { isPlaying ->
            Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                if (isPlaying) "Pausar" else "Reproducir", tint = Color.White.copy(alpha = ink),
                modifier = Modifier.size(39.dp).graphicsLayer { scaleX = scale; scaleY = scale })
        }
        ButtonTip(if (playing) "Pausar (Espacio)" else "Reproducir (Espacio)", hovered && enabled, pressed)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DockProgress(trackId: String?, duration: Long, clock: StateFlow<Long>, drawing: Boolean,
    mix: DesktopPlayerConnection.NextMix?, accent: Color, hovered: Boolean, showTimes: Boolean, modifier: Modifier, onSeek: (Long) -> Unit,
    bubble: Boolean, showRemaining: Boolean, onRemaining: () -> Unit) {
    if (trackId == null) return
    val previewState = remember(trackId, duration) { mutableStateOf<Float?>(null) }
    var focused by remember { mutableStateOf(false) }
    val preview = previewState.value
    val interactive = hovered || focused || preview != null
    val position by produceState(clock.value, clock, drawing, interactive, duration) {
        value = clock.value
        if (!drawing) return@produceState
        var lastSec = value / 1000L
        var lastStep = if (duration > 0L) (value * 400L / duration) else -1L
        clock.collect { pos ->
            if (interactive) {
                value = pos
                lastSec = pos / 1000L
                lastStep = if (duration > 0L) (pos * 400L / duration) else -1L
            } else {
                val sec = pos / 1000L
                val step = if (duration > 0L) (pos * 400L / duration) else -1L
                if (sec != lastSec || step != lastStep) {
                    lastSec = sec
                    lastStep = step
                    // En el tic común: avanza en el mismo dibujo que el latido y las barras, no en uno propio.
                    awaitUiTick()
                    value = clock.value
                }
            }
        }
    }
    val fraction = preview ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val seconds = if (preview == null) position / 1000 else (fraction * duration).toLong() / 1000
    val mark = remember(mix, duration) {
        val start = mix?.markMs
        if (duration <= 0 || start == null || !mix.ready) null
        else MixMark(start.toFloat() / duration, (mix.switchMs ?: start).toFloat() / duration, mix.ready)
    }
    val raised by animateFloatAsState(if (hovered || focused || preview != null) 1f else 0f, tween(100), label = "barraTiempo")
    Row(modifier.fillMaxWidth().height(19.dp).padding(horizontal = if (showTimes) 79.dp else 14.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showTimes) Box(Modifier.width(38.dp).align(Alignment.CenterVertically), contentAlignment = Alignment.CenterStart) { DockTime(seconds) }
        if (duration > 0) key(trackId, duration) {
            var pointed by remember { mutableStateOf<Float?>(null) }
            // El ratón se escucha donde está la barra en reposo: al levantarse no lo pierde por abajo.
            Box(Modifier.weight(1f)
                .onPointerEvent(PointerEventType.Enter) { pointed = pointedFraction(it.changes.first().position.x, size.width) }
                .onPointerEvent(PointerEventType.Move) { pointed = pointedFraction(it.changes.first().position.x, size.width) }
                .onPointerEvent(PointerEventType.Exit) { pointed = null }
                .offset(y = (-3).dp * raised)) {
                DockSlider(fraction, Modifier.onFocusChanged { focused = it.hasFocus },
                    "Posición", previewState, mark, accent = accent, edge = true,
                    onCommit = { onSeek((it * duration).toLong()) })
                val at = preview ?: pointed
                if (bubble && at != null) TimeBubble(at, (at * duration).toLong() / 1000)
            }
        } else Spacer(Modifier.weight(1f))
        if (showTimes && duration > 0) {
            val endSource = remember { MutableInteractionSource() }
            val endHover by endSource.collectIsHoveredAsState()
            val endPressed by endSource.collectIsPressedAsState()
            Box(Modifier.width(38.dp).align(Alignment.CenterVertically).pointerHoverIcon(PointerIcon.Hand)
                .clickable(endSource, null, onClickLabel = if (showRemaining) "Ver cuánto dura" else "Ver cuánto falta", onClick = onRemaining),
                contentAlignment = Alignment.CenterEnd) {
                DockTime(if (showRemaining) duration / 1000 - seconds else duration / 1000, sign = if (showRemaining) "−" else "", bright = endHover)
                ButtonTip(if (showRemaining) "Lo que falta" else "Lo que dura", endHover, endPressed)
            }
        }
    }
}

/** Con [live] (el volumen) se aplica mientras se arrastra, de 1 % en 1 %; sin él (el minuto), al soltar. */
@Composable
private fun DockSlider(value: Float, modifier: Modifier, label: String, preview: MutableState<Float?>,
    mix: MixMark? = null, accent: Color = Color.White, edge: Boolean = false, live: Boolean = false, onCommit: (Float) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val applied = remember { object { var value = -1f } }
    FineSlider(value, {
        preview.value = it
        if (live && kotlin.math.abs(it - applied.value) >= .01f) { applied.value = it; onCommit(it) }
    }, modifier.onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown || event.isCtrlPressed) return@onKeyEvent false
        val next = when (event.key) {
            Key.DirectionLeft, Key.DirectionDown -> value - .03f
            Key.DirectionRight, Key.DirectionUp -> value + .03f
            Key.MoveHome -> 0f
            Key.MoveEnd -> 1f
            else -> return@onKeyEvent false
        }
        onCommit(next.coerceIn(0f, 1f))
        true
    }.focusable(interactionSource = source), label = label, expanded = focused,
        onFinish = { preview.value?.let(onCommit); preview.value = null; applied.value = -1f }, mix = mix, activeColor = accent, bottomAligned = edge)
}

@Composable
private fun DockTime(seconds: Long, sign: String = "", bright: Boolean = false) {
    // «−12:34» no cabe en su hueco: sobresale hacia la barra en vez de cortarse.
    Text(remember(seconds, sign) { sign + dockClock(seconds) }, Modifier.wrapContentWidth(Alignment.End, unbounded = true),
        style = OtoType.rowSub.copy(fontSize = 12.sp, fontFeatureSettings = "tnum"), color = Color.White.copy(if (bright) 1f else .75f), maxLines = 1, softWrap = false)
}

internal fun dockClock(seconds: Long): String = seconds.coerceAtLeast(0).let { "%d:%02d".format(it / 60, it % 60) }

/** Ancho de cada lado del dock: el centro se queda con sus botones (210 dp y un respiro) y centrado. */
internal fun dockSide(room: Dp): Dp = maxOf((room - 226.dp) / 2, 196.dp).coerceAtMost((room - 210.dp) / 2)

private val MiniModesWidth = 510.dp

/** Lado de la carátula del mini: el mismo margen por todos los lados. */
private val MiniCover = DockHeight - ArtInset * 2

/** Ancho de la franja de los botones de ventana del mini, en una sola columna. */
internal val MiniStrip = 32.dp

internal data class MiniVolumeFit(val slider: Dp, val save: Boolean, val percent: Boolean)

/**
 * Al encoger el mini, el volumen es lo último que se va: antes caen guardar, el porcentaje y los modos; el altavoz queda
 * siempre (rueda). Con el porcentaje encendido la barra puede ser más corta: a su ancho normal (654 dp) caben los tres.
 */
internal fun miniVolumeFit(width: Dp, wantsPercent: Boolean): MiniVolumeFit {
    // Lo que queda entre los botones del centro y la franja de la ventana, con 10 dp de aire.
    val room = width / 2 - (if (width >= MiniModesWidth) 109.dp else 69.dp) - MiniStrip - 10.dp
    val save = width >= if (wantsPercent) 630.dp else 624.dp
    val percent = wantsPercent && width >= 558.dp
    val slider = room - 36.dp - (if (save) 36.dp else 0.dp) - (if (percent) 44.dp else 0.dp)
    return MiniVolumeFit(if (slider < if (percent) 48.dp else 60.dp) 0.dp else slider.coerceAtMost(120.dp), save, percent)
}

private fun pointedFraction(x: Float, width: Int): Float? = if (width <= 0) null else (x / width).coerceIn(0f, 1f)

/** El minuto que señala el ratón en la barra de tiempo, justo encima. */
@Composable
private fun TimeBubble(fraction: Float, seconds: Long) {
    val density = LocalDensity.current
    val gap = with(density) { 3.dp.roundToPx() }
    val margin = with(density) { 8.dp.roundToPx() }
    val place = remember(fraction, gap, margin) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val x = anchorBounds.left + (anchorBounds.width * fraction).roundToInt()
                return tipPosition(IntRect(x, anchorBounds.top, x, anchorBounds.bottom), windowSize, popupContentSize, gap, margin)
            }
        }
    }
    Popup(place) {
        Text(dockClock(seconds), Modifier.tipSurface().padding(horizontal = 7.dp, vertical = 3.dp),
            style = OtoType.rowSub.copy(fontSize = 11.5.sp, lineHeight = 14.sp, fontFeatureSettings = "tnum"), color = Color.White.copy(.94f), maxLines = 1, softWrap = false)
    }
}

/** La rueda sobre el altavoz o la barra cambia el volumen, un 4 % por muesca, como en la bandeja. */
@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.volumeWheel(volume: Float, onVolume: (Float) -> Unit): Modifier = composed {
    val current by rememberUpdatedState(volume)
    val change by rememberUpdatedState(onVolume)
    // La rueda suave reparte cada muesca en pasos más rápidos que el estado: se suman sobre lo último pedido.
    val last = remember { object { var value = 0f; var at = 0L } }
    onPointerEvent(PointerEventType.Scroll) { event ->
        val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
        if (delta == 0f) return@onPointerEvent
        val now = System.nanoTime()
        last.value = ((if (now - last.at < 200_000_000L) last.value else current) - delta * .04f).coerceIn(0f, 1f)
        last.at = now
        change(last.value)
        event.changes.forEach { it.consume() }
    }
}
