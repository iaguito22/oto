package io.github.iaguito22.oto.desktop.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import io.github.iaguito22.oto.desktop.LocalKeyboardNav
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.hoverable
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import io.github.iaguito22.oto.playback.SongArtists
import io.github.iaguito22.oto.playback.Source
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import io.github.iaguito22.oto.desktop.DesktopPreferences
import io.github.iaguito22.oto.desktop.LocalHoverEpoch
import io.github.iaguito22.oto.desktop.playback.PlaybackNotice
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.playback.NowPlaying
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlin.math.*

internal enum class PlayerForm(val label:String, val width:Int, val height:Int) {
    Full("Carátula",360,640), Horizontal("Horizontal",351,108), Vertical("Vertical",96,240)
}

/** Barra de 2 px, área táctil amplia y sin pomo permanente, como la del móvil. */
@Composable
internal fun FineSlider(value:Float, onChange:(Float)->Unit, modifier:Modifier=Modifier, label:String="Posición", onFinish:()->Unit={}, expanded:Boolean=false,
    mix:MixMark?=null,activeColor:Color=Color.White.copy(alpha=.85f),bottomAligned:Boolean=false) {
    val current by rememberUpdatedState(onChange)
    val finish by rememberUpdatedState(onFinish)
    val fraction by rememberUpdatedState(value.coerceIn(0f,1f))
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val emphasis = animateFloatAsState(if(expanded || hovered || dragging) 1f else 0f,tween(160),label="sliderHover")
    // La mezcla entra sin saltos cuando ya está lista, y se queda dibujada mientras se desvanece.
    var lastMix by remember { mutableStateOf(mix) }
    if(mix != null) lastMix = mix
    val mixAlpha = animateFloatAsState(if(mix != null) 1f else 0f,tween(220),label="mixMark")
    // Capa Offscreen solo cuando hay muesca activa (BlendMode.DstOut); evita reservar FBO en sliders de volumen y reproducción normal.
    Canvas(modifier.height(22.dp).fillMaxWidth().graphicsLayer {
        compositingStrategy = if (lastMix != null && mixAlpha.value > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.hoverable(interaction).semantics {
        contentDescription=label;progressBarRangeInfo=ProgressBarRangeInfo(fraction,0f..1f)
        setProgress { current(it.coerceIn(0f,1f));finish();true }
    }.pointerInput(Unit) {
        detectTapGestures { current((it.x/size.width).coerceIn(0f,1f));finish() }
    }.pointerInput(Unit) {
        detectDragGestures(onDragStart={dragging=true},onDragEnd={dragging=false;finish()},onDragCancel={dragging=false;finish()}) { change,_ -> change.consume();current((change.position.x/size.width).coerceIn(0f,1f)) }
    }) {
        val emph = emphasis.value
        val ma = mixAlpha.value
        val y=if(bottomAligned)size.height-(1.dp + 1.dp * emph).toPx() else size.height/2
        // Las puntas redondas acaban en los bordes, no medio grosor más allá: la barra mide lo que su columna.
        // La pegada al borde de la ventana ([bottomAligned]) sigue de lado a lado.
        val end=if(bottomAligned) 0f else ((1.dp + 1.dp * emph).toPx()).coerceAtMost(size.width/2f)
        drawLine(Color.White.copy(alpha=if(bottomAligned).29f else .19f),Offset(end,y),Offset(size.width-end,y),(2.dp + 2.dp * emph).toPx(),StrokeCap.Round)
        if(fraction>0)drawLine(activeColor,Offset(end,y),Offset((size.width*fraction).coerceIn(end,size.width-end),y),(2.dp + 2.dp * emph).toPx(),StrokeCap.Round)
        val m=lastMix
        if(m != null && ma>0f) {
            // Dentro de la barra y sin sobresalir: un tramo apenas más claro hasta que pasa a oírse la siguiente y
            // una muesca fina donde empieza la mezcla.
            val stroke=(2.dp + 2.dp * emph).toPx()
            val mx=size.width*m.start.coerceIn(0f,1f)
            val sx=size.width*m.switch.coerceIn(0f,1f)
            if(sx>mx) drawLine(Color.White.copy(alpha=.16f*ma*(if(m.ready) 1f else .6f)),Offset(mx,y),Offset(sx,y),stroke)
            val gap=1.5.dp.toPx()
            drawRect(Color.Black.copy(alpha=ma),Offset(mx-gap/2f,y-stroke),Size(gap,stroke*2f),blendMode=BlendMode.DstOut)
        }
        if (emph > 0f) {
            val radius = (4.5.dp * emph).toPx()
            val x = size.width * fraction
            // En los extremos el pomo se queda dentro, donde acaba la punta redonda de la pista, y la tapa.
            val inset = if (bottomAligned) 0f else radius.coerceIn(0f, size.width / 2f)
            drawCircle(Color.White.copy(alpha = emph), radius, Offset(x.coerceIn(inset, size.width - inset), y))
        }
    }
}

@Composable
/** [always]: donde el porcentaje ya se veía antes del ajuste (bandeja, menús, control remoto) se sigue viendo siempre. */
internal fun VolumePercentage(volume: Float, modifier: Modifier = Modifier, always: Boolean = false) {
    if (always || DesktopPreferences.showVolumePercentage) {
        Text(
            "${round(volume * 100).toInt()} %",
            modifier,
            style = OtoType.rowSub,
            color = Color.White.copy(alpha = .68f),
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Dónde empieza la mezcla y dónde pasa a oírse la siguiente, en fracción de la canción. */
internal data class MixMark(val start:Float, val switch:Float, val ready:Boolean)

@Composable
internal fun MinimalPlayback(playing:Boolean, toggle:()->Unit, modifier:Modifier=Modifier, controlSize:Dp=42.dp, enabled:Boolean=true) {
    val phase = animateFloatAsState(if(playing)1f else 0f,tween(150,easing=Motion.Standard),label="playPause")
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(if(hovered && enabled)1.22f else 1f,Motion.hover(),label="playHover")
    val press = animateFloatAsState(if(pressed) .84f else 1f,if(pressed) Motion.press() else Motion.release(),label="playPress")
    val halo = animateFloatAsState(if(pressed) .16f else if(hovered && enabled) .10f else 0f,tween(110,easing=Motion.Standard),label="playHalo")
    val ink = animateFloatAsState(if(enabled) .95f else .3f,tween(110),label="playInk")
    val playPath = remember { Path() }
    Box(modifier.size(controlSize).graphicsLayer { scaleX=press.value;scaleY=press.value }.clip(CircleShape).drawBehind {
        val h = halo.value
        if (h > 0f) drawCircle(Color.White.copy(alpha = h))
    }.hoverable(interaction).clickable(interactionSource=interaction,indication=null,enabled=enabled,onClickLabel=if(playing)"Pausar" else "Reproducir",onClick=toggle).semantics {contentDescription=if(playing)"Pausar" else "Reproducir"},contentAlignment=Alignment.Center) {
        // Escala en la capa gráfica: el hover no vuelve a medir los controles vecinos.
        Canvas(Modifier.size(19.dp).graphicsLayer { scaleX=scale.value;scaleY=scale.value }) {
            val ph = phase.value
            val sw = 1.8.dp.toPx()
            if(ph<1f) {
                playPath.reset()
                playPath.moveTo(size.width*.32f,size.height*.16f)
                playPath.lineTo(size.width*.82f,size.height*.5f)
                playPath.lineTo(size.width*.32f,size.height*.84f)
                playPath.close()
                drawPath(playPath,Color.White.copy(alpha=(1-ph)*ink.value),style=Stroke(sw,cap=StrokeCap.Round,join=StrokeJoin.Round))
            }
            if(ph>0f) {
                val c = Color.White.copy(alpha=ph*ink.value)
                drawLine(c,Offset(size.width*.34f,size.height*.18f),Offset(size.width*.34f,size.height*.82f),sw,StrokeCap.Round)
                drawLine(c,Offset(size.width*.68f,size.height*.18f),Offset(size.width*.68f,size.height*.82f),sw,StrokeCap.Round)
            }
        }
    }
}

@Composable
internal fun rememberCoverPulse(playing: Boolean, enabled: Boolean, beat: () -> Float): State<Float> {
    val pulse = remember { mutableFloatStateOf(0f) }
    val currentBeat by rememberUpdatedState(beat)
    LaunchedEffect(playing, enabled) {
        var last = System.nanoTime()
        while (playing && enabled || pulse.floatValue > .001f) {
            val now = System.nanoTime()
            val dt = ((now - last) / 1e9f).coerceIn(0f, .1f)
            last = now
            val target = if (playing && enabled) currentBeat() else 0f
            val current = pulse.floatValue
            if (target == 0f && current == 0f) {
                // En reposo: dormir fuera del EDT (sin crear javax.swing.Timer ni despertar Skiko/D3D12), pero poco: con
                // 160 ms la carátula llegaba tarde al golpe y se saltaba bombos (#8). Leer sin cambios no redibuja.
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { delay(if (playing && enabled) 40L else 160L) }
                continue
            }
            val next = if (target > current) current + (target - current) * min(1f, dt / .025f) else current * exp(-dt / .11f)
            val snapped = if (target == 0f && next < .04f) 0f else next
            if (kotlin.math.abs(snapped - current) >= .055f || (snapped == 0f && current != 0f)) {
                pulse.floatValue = snapped
            }
            // Durante el golpe, en el tic común (~17 Hz): comparte dibujo con las barras y la barra de tiempo. En reposo se
            // mira cada 40 ms fuera del EDT, sin redibujar, para no llegar tarde al siguiente golpe (#8).
            if (target > 0f || snapped > 0f) awaitUiTick()
            else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { delay(40L) }
        }
        if (!playing || !enabled) pulse.floatValue = 0f
    }
    return pulse
}

@OptIn(ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun PlayerSurface(np:NowPlaying, position:StateFlow<Long>, artwork:ImageBitmap?, form:PlayerForm, chrome:Boolean,
    beat:()->Float, beatEnabled:Boolean, liked:Boolean, showRemaining:Boolean, onPlay:()->Unit,onPrev:()->Unit,onNext:()->Unit,onSeek:(Long)->Unit,
    libraryOpen:Boolean,lyricsOpen:Boolean,queueOpen:Boolean,onLibrary:()->Unit,onLyrics:()->Unit,onQueue:()->Unit,
    onLike:()->Unit,onSave:()->Unit, source:Source?, onSource:()->Unit, onArtist:(String,String)->Unit,
    qualityLabel:String? = null, verticalPin:(@Composable () -> Unit)? = null,
    shuffle:Boolean=false, loopMode:io.github.iaguito22.oto.LoopMode=io.github.iaguito22.oto.LoopMode.Off,
    onShuffle:(()->Unit)?=null, onLoop:(()->Unit)?=null,
    djActive:Boolean=false, djMode:DjMode=DjMode.Club, djTanda:String?=null,
    djFullOnce:Boolean=false, mixing:Boolean=false, preparingMix:Boolean=false, mix:MixMark?=null,
    nextMix:io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection.NextMix?=null,
    onSkipTanda:(()->Unit)?=null, onToggleAdhd:(()->Unit)?=null, onPlayDjFullOnce:(()->Unit)?=null,
    coverMenu:()->List<ContextMenuItem> = { emptyList() }) {
    val mixUiState = remember(nextMix, mixing, preparingMix) {
        if (nextMix != null) MixPrepStateMachine.resolve(nextMix, mixing = mixing)
        else when {
            mixing -> MixPrepUiState.Mixing(null)
            preparingMix -> MixPrepUiState.Preparing("", null, null, null, null, null)
            else -> MixPrepUiState.Idle
        }
    }
    val pulse = rememberCoverPulse(np.playing,beatEnabled,beat)
    val controls = animateFloatAsState(if(chrome)1f else 0f,tween(180),label="playerChrome")
    // Sentido del último salto: «Anterior» desliza hacia la derecha; el resto, hacia la izquierda.
    // Vuelve a «adelante» poco después, por si «Anterior» solo reinició la canción.
    var direction by remember { mutableIntStateOf(1) }
    var directionStamp by remember { mutableIntStateOf(0) }
    LaunchedEffect(directionStamp) { if(direction != 1) { delay(1500); direction=1 } }
    val previous:()->Unit = { direction=-1; directionStamp++; onPrev() }
    val next:()->Unit = { direction=1; directionStamp++; onNext() }
    val coverShape = RoundedCornerShape(when (form) {
        PlayerForm.Horizontal -> 11.dp
        PlayerForm.Vertical -> 13.dp
        PlayerForm.Full -> 20.dp
    })
    // Clic derecho en la carátula: opciones de lo que suena. En el reproductor horizontal o vertical sale en ventana propia.
    @Composable fun Cover(modifier:Modifier) = SongContextMenu(coverMenu, modifier, floating = form != PlayerForm.Full) {
        AnimatedContent(artwork, transitionSpec={
            val d=direction
            (slideInHorizontally(Motion.slide()) { d*it } + fadeIn(tween(160))) togetherWith
                (slideOutHorizontally(tween(320,easing=Motion.Standard)) { -d*it } +
                    scaleOut(tween(320,easing=Motion.Standard),targetScale=.9f) + fadeOut(tween(280)))
        },label="artwork",modifier=Modifier.fillMaxSize().clipToBounds()) { image ->
            Box(Modifier.fillMaxSize(), contentAlignment=Alignment.Center) {
            Box(Modifier.fillMaxSize(.975f).graphicsLayer { val s=1f+.022f*pulse.value;scaleX=s;scaleY=s }.clip(coverShape).background(Color.White.copy(.045f)).border(1.dp, Color.White.copy(.095f), coverShape).combinedClickable(enabled=np.id!=null,onDoubleClick=onLike,onClick=onPlay),contentAlignment=Alignment.Center) {
                if(image!=null)Image(image,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop) else LibraryArtPlaceholder(if(form==PlayerForm.Full) 56.dp else 24.dp)
            }
            }
        }
    }
    @Composable fun Transport(reveal:Boolean=false, compact:Boolean=false, modes:Boolean=false) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
            val accent=MaterialTheme.colorScheme.primary
            if(modes && onShuffle!=null) {
                HoverAction(MobileIcons.shuffle,if(shuffle)"Desactivar aleatorio" else "Activar aleatorio",chrome,onShuffle,
                    Modifier.graphicsLayer { alpha=controls.value },tint=if(shuffle) accent else Color.White.copy(alpha=.45f))
                Spacer(Modifier.width(10.dp))
            }
            HoverAction(MobileIcons.skipPrevious,"Anterior",!reveal||chrome,previous,Modifier.graphicsLayer{alpha=if(reveal)controls.value else 1f},size=if(compact)26.dp else 36.dp)
            MinimalPlayback(np.playing,onPlay,controlSize=if(compact)28.dp else 42.dp,enabled=np.id!=null)
            HoverAction(MobileIcons.skipNext,"Siguiente",!reveal||chrome,next,Modifier.graphicsLayer{alpha=if(reveal)controls.value else 1f},size=if(compact)26.dp else 36.dp)
            if(modes && onLoop!=null) {
                Spacer(Modifier.width(10.dp))
                HoverAction(if(loopMode==io.github.iaguito22.oto.LoopMode.One) MobileIcons.repeatOne else MobileIcons.repeat,
                    when(loopMode) {
                        io.github.iaguito22.oto.LoopMode.Off -> "Repetir la lista"
                        io.github.iaguito22.oto.LoopMode.All -> "Repitiendo la lista · repetir esta canción"
                        io.github.iaguito22.oto.LoopMode.One -> "Repitiendo esta canción · quitar bucle"
                    },chrome,onLoop,Modifier.graphicsLayer { alpha=controls.value },
                    tint=if(loopMode!=io.github.iaguito22.oto.LoopMode.Off) accent else Color.White.copy(alpha=.45f))
            }
        }
    }
    @Composable fun Saved(modifier:Modifier=Modifier) {
        val interaction=remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        val scale by animateFloatAsState(if(hovered)1.22f else 1f,Motion.hover(),label="savedHover")
        val tint by animateFloatAsState(if(liked).95f else .55f,tween(220),label="savedTint")
        // Rebote solo cuando cambia el Me gusta de la misma canción, no al pasar a otra.
        val pop = remember { Animatable(1f) }
        var known by remember { mutableStateOf(np.id to liked) }
        LaunchedEffect(np.id, liked) {
            val (id, was) = known
            known = np.id to liked
            if(id == np.id && was != liked) {
                if(liked) { pop.snapTo(.55f); pop.animateTo(1f, Motion.pop()) }
                else { pop.animateTo(.78f, tween(90)); pop.animateTo(1f, Motion.release()) }
            }
        }
        // Un clic abre «Guardar» (Me gusta va primero ahí); antes había que mantenerlo. Doble clic en la carátula: Me gusta directo.
        Box(modifier.size(30.dp).hoverable(interaction).clickable(interactionSource=interaction,indication=null,onClick=onSave).semantics {contentDescription="Guardar en Me gusta o en una lista"},contentAlignment=Alignment.Center) {
            Icon(if(liked) MobileIcons.favorite else MobileIcons.favoriteOutline,if(liked)"En Me gusta" else "Me gusta",
                Modifier.size(16.dp).graphicsLayer { val s=scale*pop.value;scaleX=s;scaleY=s },tint=Color.White.copy(alpha=tint))
        }
    }
    @Composable fun Modules() {
        val buttonSize = if (form == PlayerForm.Horizontal) 26.dp else 36.dp
        // En la horizontal van bajo el título: el dibujo (18 dp en un botón de 26, con su aire) empieza donde las letras.
        val shift = if (form == PlayerForm.Horizontal) Modifier.offset(x = (-5.5).dp) else Modifier
        Row(shift.graphicsLayer {alpha=controls.value},horizontalArrangement=Arrangement.spacedBy(if (form == PlayerForm.Horizontal) 2.dp else 18.dp)) {
            HoverAction(MobileIcons.libraryMusic,"Biblioteca",chrome,onLibrary,size=buttonSize,tint=if (libraryOpen) MaterialTheme.colorScheme.primary else Color.White.copy(alpha=.65f))
            HoverAction(MobileIcons.lyrics,"Letra",chrome,onLyrics,size=buttonSize,tint=if (lyricsOpen) MaterialTheme.colorScheme.primary else Color.White.copy(alpha=.65f))
            HoverAction(MobileIcons.queueMusic,"Cola",chrome,onQueue,size=buttonSize,tint=if (queueOpen) MaterialTheme.colorScheme.primary else Color.White.copy(alpha=.65f))
        }
    }
    @Composable fun VerticalModules() {
        Row(Modifier.graphicsLayer { alpha=controls.value },horizontalArrangement=Arrangement.Center) {
            HoverAction(MobileIcons.libraryMusic,"Biblioteca",chrome,onLibrary,tint=if (libraryOpen) MaterialTheme.colorScheme.primary else Color.White.copy(alpha=.65f),size=26.dp)
            HoverAction(MobileIcons.lyrics,"Letra",chrome,onLyrics,tint=if (lyricsOpen) MaterialTheme.colorScheme.primary else Color.White.copy(alpha=.65f),size=26.dp)
            HoverAction(MobileIcons.queueMusic,"Cola",chrome,onQueue,tint=if (queueOpen) MaterialTheme.colorScheme.primary else Color.White.copy(alpha=.65f),size=26.dp)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val hasArtists = np.id != null &&
        (np.error != null || np.artist.isNotBlank() || np.artists.any { it.first.isNotBlank() })
    val verticalArtLimit = (maxHeight - if (hasArtists) 184.dp else 150.dp).coerceAtLeast(0.dp)
    // Alto con el que, tras la carátula, el nombre y los botones, aún cabe una línea para el estado de la mezcla.
    val verticalRoom = maxHeight >= if (verticalPin != null) 320.dp else 290.dp
    val coverSize = minOf(maxWidth-40.dp, (maxHeight-310.dp).coerceAtLeast(0.dp))
    AnimatedContent(form, transitionSpec={ (fadeIn(tween(220))+scaleIn(tween(220),initialScale=.98f)) togetherWith fadeOut(tween(100)) },label="playerForm") { view ->
    when(view) {
        PlayerForm.Full -> Column(Modifier.fillMaxSize().padding(start=20.dp,end=20.dp,top=42.dp,bottom=10.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            if(source != null && np.id != null) {
                val interaction=remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val scale = animateFloatAsState(if(hovered && source.kind != "DJ") 1.08f else 1f,tween(160),label="sourceHover")
                Column(Modifier.fillMaxWidth().height(38.dp).hoverable(interaction,source.kind != "DJ").clickable(interactionSource=interaction,indication=null,enabled=source.kind != "DJ",onClick=onSource).graphicsLayer { val s=scale.value; scaleX=s; scaleY=s },horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    source.shownKind?.let { Text(it.uppercase(),style=OtoType.rowSub,color=Color.White.copy(alpha=.45f),maxLines=1) }
                    Text(source.title,Modifier.steadyLine(OtoType.rowTitle),style=OtoType.rowTitle,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            // El DJ rápido se cambia en la cola; aquí solo el ambiente que suena (tocarlo lo salta).
            if(djActive && np.id != null && onSkipTanda != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DjTandaPill(djTanda, MaterialTheme.colorScheme.primary, onSkipTanda, Modifier.weight(1f, fill = false))
                }
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){Cover(Modifier.size(coverSize).padding(4.dp))}
            Row(verticalAlignment=Alignment.CenterVertically) {
                AnimatedContent(np,Modifier.weight(1f),contentKey={it.id},transitionSpec={
                    val d=direction
                    (fadeIn(tween(260,delayMillis=40))+slideInHorizontally(Motion.slide()){d*it/4}) togetherWith
                        (fadeOut(tween(150))+slideOutHorizontally(tween(200,easing=Motion.Standard)){-d*it/6})
                },label="songInfo") { song ->
                    val d=remember { direction }
                    Column {Text(song.title.ifBlank{"Elige tu música"},Modifier.steadyLine(OtoType.title),style=OtoType.title,maxLines=1,overflow=TextOverflow.Ellipsis)
                        TrackArtists(
                            song, Color.White.copy(alpha = .5f),
                            { name, id -> onArtist(id.orEmpty(), name) },
                            Modifier.animateEnterExit(
                                enter = slideInHorizontally(tween(420, delayMillis = 70, easing = Motion.EmphasizedDecelerate)) { d * it / 5 } +
                                    fadeIn(tween(260, delayMillis = 90)),
                                exit = ExitTransition.None,
                            ),
                        )
                    }
                }
                // El corazón (16 dp en una zona de 30) acaba donde la barra de progreso.
                Saved(Modifier.offset(x = 8.dp))
            }
            // El aviso flota sobre la barra de progreso: no empuja el resto del reproductor.
            // Las cargas breves (reanudar, cambiar de canción en caché) no llegan a mostrarlo.
            var slowBuffering by remember { mutableStateOf(false) }
            LaunchedEffect(np.buffering) { if(np.buffering) { delay(600); slowBuffering=true } else slowBuffering=false }
            // El fallo ya se dice en el sitio del artista, con su botón de reintentar.
            val notice=if(slowBuffering && np.error == null) "Preparando canción…" else null
            Box {
                androidx.compose.animation.AnimatedVisibility(
                    visible=(mixUiState is MixPrepUiState.Mixing || mixUiState is MixPrepUiState.Preparing) && notice==null,
                    modifier=Modifier.align(Alignment.TopCenter).offset(y=(-6).dp),
                    enter=fadeIn(tween(200)),
                    exit=fadeOut(tween(180)),
                ) {
                    MixPrepCompactStrip(mixUiState, MaterialTheme.colorScheme.primary)
                }
                PlayerProgress(np.id,position,np.durationMs,showRemaining,onSeek,mix=mix)
                androidx.compose.animation.AnimatedVisibility(notice!=null,Modifier.align(Alignment.BottomCenter),enter=fadeIn(tween(200)),exit=fadeOut(tween(160))) {
                    var shown by remember { mutableStateOf(notice ?: "") }
                    if(notice!=null) shown=notice
                    Text(shown,Modifier.clickable(interactionSource=remember { MutableInteractionSource() },indication=null,onClick=onPlay),
                        style=OtoType.rowSub,color=Color.White.copy(alpha=.6f),maxLines=1)
                }
            }
            if(qualityLabel != null) Text(qualityLabel,Modifier.align(Alignment.CenterHorizontally),style=OtoType.rowSub,color=Color.White.copy(alpha=.45f),maxLines=1)
            Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){Transport(modes=true)}
            Box(Modifier.fillMaxWidth().height(34.dp),contentAlignment=Alignment.Center){Modules()}
            Spacer(Modifier.weight(1f))
        }
        PlayerForm.Horizontal -> BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp)) {
            val narrow = maxWidth < 292.dp
            Row(Modifier.fillMaxSize().padding(bottom=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Cover(Modifier.size(if (narrow) 54.dp else 60.dp))
                Column(Modifier.weight(1f)) {
                    Text(np.title.ifBlank{"Oto"},Modifier.steadyLine(OtoType.rowTitle),style=OtoType.rowTitle,maxLines=1,overflow=TextOverflow.Ellipsis)
                    TrackArtists(np, Color.White.copy(alpha = .66f), { name, id -> onArtist(id.orEmpty(), name) })
                    Modules()
                }
                Transport(reveal=true, compact=narrow)
            }
            PlayerProgress(np.id,position,np.durationMs,showRemaining,onSeek,Modifier.align(Alignment.BottomCenter),compact=true,mixing=mixing,preparingMix=preparingMix,mix=mix,mixUiState=mixUiState)
        }
        PlayerForm.Vertical -> Column(Modifier.fillMaxSize().padding(start=8.dp,end=8.dp,top=34.dp,bottom=8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                Cover(Modifier.sizeIn(maxWidth=verticalArtLimit,maxHeight=verticalArtLimit).fillMaxWidth().aspectRatio(1f))
            }
            // El título no se quita nunca. El estado de la mezcla va abajo del todo o, si no cabe, en el sitio del artista.
            @Composable fun MixStatus() {
                if (mixUiState is MixPrepUiState.Preparing) MixPrepVerticalStatus(mixUiState, MaterialTheme.colorScheme.primary)
                else Text("Mezclando",style=OtoType.label.copy(fontSize=10.5.sp),color=MaterialTheme.colorScheme.primary,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            val mixBusy = (mixUiState is MixPrepUiState.Preparing || mixUiState is MixPrepUiState.Mixing) && np.error == null
            Text(np.title.ifBlank{"Oto"},Modifier.steadyLine(OtoType.rowTitle.copy(fontSize=13.sp)),style=OtoType.rowTitle.copy(fontSize=13.sp),maxLines=1,overflow=TextOverflow.Ellipsis)
            if (mixBusy && !verticalRoom) MixStatus()
            else if (hasArtists) {
                TrackArtists(np, Color.White.copy(alpha = .66f), { name, id -> onArtist(id.orEmpty(), name) }, maxLines = 2)
            }
            Transport(reveal=true,compact=true)
            VerticalModules()
            Spacer(Modifier.weight(1f))
            // Por encima de la chincheta, que vive en la esquina de abajo.
            if (mixBusy && verticalRoom) Box(Modifier.padding(bottom = if (verticalPin != null) 30.dp else 2.dp)) { MixStatus() }
        }
    }
    }
    if(form==PlayerForm.Vertical && verticalPin!=null) Box(Modifier.align(Alignment.BottomStart).padding(start=3.dp,bottom=3.dp).graphicsLayer { alpha=controls.value }) { verticalPin() }
    }
}

/** Vuelve a intentar lo que no cargó. Lo ponen los dos escritorios; sin él, el aviso solo informa. */
internal val LocalRetryPlayback = compositionLocalOf<(() -> Unit)?> { null }

private val NoticeAmber = Color(0xFFFFCF7A)

/** Aviso de que algo no carga, en el sitio del artista: el texto que quepa, entero al pasar el ratón, y al pulsarlo reintenta. */
@Composable
internal fun PlaybackErrorNotice(error: String, modifier: Modifier = Modifier) {
    val notice = remember(error) { PlaybackNotice.of(error) }
    val retry = LocalRetryPlayback.current
    val source = remember(LocalHoverEpoch.current) { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(4)
    Box(modifier) {
        BoxWithConstraints {
            val room = constraints.maxWidth - with(LocalDensity.current) { 18.dp.roundToPx() }
            val text = remember(notice, room) {
                if (measurer.measure(notice.short, OtoType.rowSub, maxLines = 1, softWrap = false).size.width <= room) notice.short else notice.tiny
            }
            Row(Modifier.hoverable(source).then(if (retry == null) Modifier else Modifier.pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand)
                .clickable(source, null, onClickLabel = "Reintentar", role = androidx.compose.ui.semantics.Role.Button, onClick = retry)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Rounded.ErrorOutline, null, Modifier.size(14.dp), tint = NoticeAmber)
                Text(text, style = OtoType.rowSub, color = if (hovered) Color.White else NoticeAmber, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        ButtonTip(notice.full, hovered)
    }
}

@Composable
internal fun TrackArtists(
    now: NowPlaying,
    color: Color,
    onArtist: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    val songId = now.id ?: return
    now.error?.let { PlaybackErrorNotice(it, modifier); return }
    val saved = now.artists.ifEmpty { listOf(now.artist to null) }.filter { it.first.isNotBlank() }
    if (saved.isEmpty()) return
    var looked by remember(songId, saved) { mutableStateOf(SongArtists.known(songId)) }
    LaunchedEffect(songId, saved) {
        if (looked == null && SongArtists.needsLookup(saved)) looked = SongArtists.lookup(songId)
    }
    val artists = looked?.takeIf { SongArtists.needsLookup(saved) } ?: SongArtists.split(saved)
    val currentOpen by rememberUpdatedState(onArtist)
    val links = remember(artists) {
        buildAnnotatedString {
            artists.forEachIndexed { index, (name, id) ->
                if (index > 0) append(", ")
                withLink(LinkAnnotation.Clickable(
                    tag = id ?: "artist:$name",
                    styles = TextLinkStyles(hoveredStyle = SpanStyle(color = Color.White, textDecoration = TextDecoration.Underline)),
                    linkInteractionListener = { currentOpen(name, id) },
                )) { append(name) }
            }
        }
    }
    Text(links, modifier = if (maxLines == 1) modifier.steadyLine(OtoType.rowSub) else modifier, style = OtoType.rowSub, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** Solo el progreso observa el reloj de audio; portada y controles conservan su composición. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun PlayerProgress(id:String?,position:StateFlow<Long>,duration:Long,showRemaining:Boolean,onSeek:(Long)->Unit,
    modifier:Modifier=Modifier,compact:Boolean=false,mixing:Boolean=false, preparingMix:Boolean=false,mix:MixMark?=null,
    mixUiState:MixPrepUiState = when {
        mixing -> MixPrepUiState.Mixing(null)
        preparingMix -> MixPrepUiState.Preparing("", null, null, null, null, null)
        else -> MixPrepUiState.Idle
    }) {
    val elapsed by position.collectAsState()
    var seek by remember(id) { mutableStateOf<Float?>(null) }
    val fraction=seek ?: (elapsed.toFloat()/duration.coerceAtLeast(1)).coerceIn(0f,1f)
    val finish:()->Unit = { seek?.let { onSeek((it*duration).toLong()) }; seek=null }
    if(compact) {
        var hovered by remember { mutableStateOf(false) }
        val alpha by animateFloatAsState(if(hovered || seek!=null) 1f else 0f,tween(160),label="progressDetails")
        Box(modifier.fillMaxWidth().height(30.dp).onPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Enter) { hovered=true }
            .onPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Exit) { hovered=false }) {
            androidx.compose.animation.AnimatedVisibility(
                visible=(mixUiState is MixPrepUiState.Mixing || mixUiState is MixPrepUiState.Preparing) && !hovered && seek==null,
                modifier=Modifier.align(Alignment.TopCenter),
                enter=fadeIn(tween(200)),
                exit=fadeOut(tween(160)),
            ) {
                MixPrepCompactStrip(mixUiState, MaterialTheme.colorScheme.primary)
            }
            ProgressTimes((if(seek!=null) (fraction*duration).toLong() else elapsed)/1000*1000,duration,false,
                Modifier.align(Alignment.TopCenter).graphicsLayer { this.alpha=alpha },.75f)
            FineSlider(fraction,{seek=it},Modifier.align(Alignment.BottomCenter),onFinish=finish,expanded=hovered || seek!=null,mix=mix)
        }
    } else Column(modifier,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        FineSlider(fraction,{seek=it},label="Tiempo de la canción",onFinish=finish,mix=mix)
        ProgressTimes(elapsed/1000*1000,duration,showRemaining)
    }
}

@Composable
private fun ProgressTimes(position:Long,duration:Long,remaining:Boolean,modifier:Modifier=Modifier,alpha:Float=.3f) {
    Row(modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Text(formatTimeMs(position),style=OtoType.rowSub,color=Color.White.copy(alpha=alpha))
        Text(if(remaining) "−"+formatTimeMs((duration-position).coerceAtLeast(0)) else formatTimeMs(duration),style=OtoType.rowSub,color=Color.White.copy(alpha=alpha))
    }
}

@Composable
internal fun HoverAction(icon:androidx.compose.ui.graphics.vector.ImageVector,label:String,enabled:Boolean=true,onClick:()->Unit,modifier:Modifier=Modifier,tint:Color=Color.White.copy(alpha=.7f),size:Dp=36.dp,tip:Boolean=true) {
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(if(hovered && enabled) 1.12f else 1f,Motion.hover(),label="hover")
    val press = animateFloatAsState(if(pressed && enabled) .82f else 1f,if(pressed) Motion.press() else Motion.release(),label="press")
    val focused by interaction.collectIsFocusedAsState()
    val highlight = animateFloatAsState(if (enabled && (hovered || focused && LocalKeyboardNav.current)) .085f else 0f, tween(90), label = "actionHover")
    Box(modifier.size(size).drawBehind { val a = highlight.value; if (a > 0.001f) drawCircle(tint.copy(alpha = a)) }.hoverable(interaction,enabled).clickable(interactionSource=interaction,indication=null,enabled=enabled,onClick=onClick),contentAlignment=Alignment.Center) {
        Icon(icon,label,Modifier.size(18.dp).graphicsLayer { val s = scale.value * press.value; scaleX=s; scaleY=s },tint=tint)
        if(tip) ButtonTip(label,hovered && enabled,pressed)
    }
}
