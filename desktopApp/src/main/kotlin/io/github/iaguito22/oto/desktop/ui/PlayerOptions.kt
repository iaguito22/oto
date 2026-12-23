package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.window.WindowPosition
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Toolkit
import java.awt.Rectangle
import java.awt.Point

/** Encima o debajo del reproductor; al lado si es más alto que ancho. Siempre dentro de [area]. */
internal fun optionsPosition(parent: Rectangle?, area: Rectangle, width:Int=270, height:Int=380): Point {
    val anchor=parent ?: Rectangle(area.x+area.width/2,area.y+area.height/2,0,0)
    if(anchor.height>anchor.width) {
        val right=anchor.x+anchor.width+8
        val left=anchor.x-width-8
        val side=if(right+width<=area.x+area.width) right else left
        return Point(side.coerceIn(area.x,(area.x+area.width-width).coerceAtLeast(area.x)),
            anchor.y.coerceIn(area.y,(area.y+area.height-height).coerceAtLeast(area.y)))
    }
    val x=(anchor.x+(anchor.width-width)/2).coerceIn(area.x,(area.x+area.width-width).coerceAtLeast(area.x))
    val above=anchor.y-height-8
    val below=anchor.y+anchor.height+8
    val y=when { above>=area.y -> above; below+height<=area.y+area.height -> below; else -> above.coerceIn(area.y,(area.y+area.height-height).coerceAtLeast(area.y)) }
    return Point(x,y)
}

@Composable internal fun PlayerOptions(
    open:Boolean,
    dismiss:()->Unit,
    form:PlayerForm,
    choose:(PlayerForm)->Unit,
    volume:Float,
    setVolume:(Float)->Unit,
    devices:()->Unit,
    arrange:()->Unit,
    quit:()->Unit,
    parentBounds:()->Rectangle?={null},
    welcome:()->Unit={},
    canStartDjHere:Boolean=false,
    onStartDjHere:(()->Unit)?=null,
    showFullOnce:Boolean=false,
    fullOnceActive:Boolean=false,
    onPlayFullOnce:(()->Unit)?=null,
) {
    if(!open)return
    // El horizontal y el vertical son demasiado pequeños para el menú: sale en su propia ventana.
    val ownWindow = form != PlayerForm.Full
    val hasStartDj = canStartDjHere && onStartDjHere != null
    val hasFullOnce = showFullOnce && onPlayFullOnce != null
    val extraHeight = (if(hasStartDj) 44 else 0) + (if(hasFullOnce) 44 else 0)
    @Composable fun OptionsContent() {
        Surface(Modifier.width(270.dp).border(1.dp,Color.White.copy(alpha=.09f),RoundedCornerShape(20.dp)),shape=RoundedCornerShape(20.dp),color=Color(0xFF202520),shadowElevation=18.dp) {
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("Vista del reproductor",Modifier.weight(1f),style=OtoType.rowSub,color=Color.White.copy(alpha=.45f))
                    if(ownWindow) HoverAction(MobileIcons.close,"Cerrar opciones",onClick=dismiss,size=28.dp)
                }
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    PlayerForm.entries.forEach {f->
                        val interaction=remember { MutableInteractionSource() }
                        val hovered by interaction.collectIsHoveredAsState()
                        val scale = animateFloatAsState(if(hovered)1.1f else 1f,tween(160),label="formHover")
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if(f==form)Color.White.copy(alpha=.12f)else Color.White.copy(alpha=.035f)).hoverable(interaction).clickable(interactionSource=interaction,indication=null){choose(f);dismiss()}.padding(vertical=12.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(9.dp)) {
                            Box(Modifier.size(38.dp,28.dp),contentAlignment=Alignment.Center){Box(Modifier.size(when(f){PlayerForm.Full->20.dp;PlayerForm.Horizontal->32.dp;PlayerForm.Vertical->12.dp},when(f){PlayerForm.Full->26.dp;PlayerForm.Horizontal->12.dp;PlayerForm.Vertical->28.dp}).graphicsLayer { val s=scale.value; scaleX=s; scaleY=s }.border(1.dp,Color.White.copy(alpha=if(f==form).9f else .35f),RoundedCornerShape(4.dp)))}
                            Text(f.label,Modifier.graphicsLayer { val s=scale.value; scaleX=s; scaleY=s },style=OtoType.rowSub.copy(fontSize=11.sp),color=Color.White.copy(alpha=if(f==form).95f else .5f),maxLines=1)
                        }
                    }
                }
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Volumen", style = OtoType.rowSub, color = Color.White.copy(alpha = .5f))
                        VolumePercentage(volume, always = true)
                    }
                    FineSlider(volume,setVolume,label="Volumen")
                }
                HorizontalDivider(color=Color.White.copy(alpha=.07f))
                if(showFullOnce && onPlayFullOnce != null) {
                    OptionLine(
                        MobileIcons.timer,
                        if(fullOnceActive) "Esta canción suena entera" else "Oír esta canción entera",
                        enabled=!fullOnceActive,
                        tint=if(fullOnceActive) MaterialTheme.colorScheme.primary else null,
                    ) { dismiss(); onPlayFullOnce() }
                }
                if(canStartDjHere && onStartDjHere != null) {
                    OptionLine(MobileIcons.graphicEq,"Arrancar DJ desde aquí") { dismiss(); onStartDjHere() }
                }
                OptionLine(Icons.Rounded.Devices,"Dispositivos",click=devices)
                OptionLine(MobileIcons.libraryMusic,"Organizar ventanas",click=arrange)
                OptionLine(Icons.AutoMirrored.Rounded.HelpOutline,"Ver bienvenida",click=welcome)
                OptionLine(MobileIcons.close,"Salir de Oto",click=quit)
            }
        }
    }
    if(ownWindow) {
        val dialogHeight = 430 + extraHeight
        val position = remember(dialogHeight) {
            val parent=parentBounds()
            val point = parent?.let { Point(it.x+it.width/2,it.y+it.height/2) } ?: MouseInfo.getPointerInfo()?.location
            val screens = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
            val config = screens.map { it.defaultConfiguration }.firstOrNull { point != null && it.bounds.contains(point) }
                ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
            val bounds = config.bounds
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(config)
            val area=Rectangle(bounds.x+insets.left,bounds.y+insets.top,bounds.width-insets.left-insets.right,bounds.height-insets.top-insets.bottom)
            val placed=optionsPosition(parent,area,height=dialogHeight)
            WindowPosition(placed.x.dp,placed.y.dp)
        }
        DialogWindow(onCloseRequest=dismiss,title="Opciones del reproductor",state=rememberDialogState(position=position,width=270.dp,height=dialogHeight.dp),undecorated=true,transparent=true) {
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
            OptionsContent()
            var previous by remember { mutableStateOf<java.awt.Point?>(null) }
            Box(Modifier.align(Alignment.TopStart).padding(start=12.dp,end=54.dp).fillMaxWidth().height(48.dp).pointerInput(Unit) {
                detectDragGestures(onDragStart={ previous=MouseInfo.getPointerInfo().location },onDragEnd={previous=null},onDragCancel={previous=null}) { change,_ ->
                    change.consume()
                    val current=MouseInfo.getPointerInfo().location
                    previous?.let { window.setLocation(window.x+current.x-it.x,window.y+current.y-it.y) }
                    previous=current
                }
            })
        }
        }
    }
    else Popup(alignment=Alignment.TopEnd,offset=IntOffset(0,36),onDismissRequest=dismiss,properties=PopupProperties(focusable=true)) { OptionsContent() }
}
@Composable private fun OptionLine(icon:ImageVector,label:String,enabled:Boolean=true,tint:Color?=null,click:()->Unit) {
    val interaction=remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scale = animateFloatAsState(if(hovered && enabled)1.1f else 1f,tween(160),label="optionHover")
    Row(Modifier.fillMaxWidth().hoverable(interaction,enabled).clickable(interactionSource=interaction,indication=null,enabled=enabled,onClick=click).padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(19.dp),contentAlignment=Alignment.Center) { Icon(icon,null,Modifier.size(17.dp).graphicsLayer { val s=scale.value; scaleX=s; scaleY=s },tint=tint ?: Color.White.copy(alpha=.4f)) }
        Text(label,Modifier.graphicsLayer { val s=scale.value; scaleX=s; scaleY=s; transformOrigin=TransformOrigin(0f, 0.5f) },style=OtoType.rowSub,color=tint ?: Color.White.copy(alpha=.8f),maxLines=1)
    }
}
