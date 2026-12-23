package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun OtoSnackbarHost(state:SnackbarHostState,modifier:Modifier=Modifier) {
    SnackbarHost(state,modifier) {data ->
        Surface(shape=RoundedCornerShape(18.dp),color=androidx.compose.ui.graphics.lerp(LocalDesktopColors.current.bgSurface, LocalDesktopColors.current.text, .085f),shadowElevation=12.dp,tonalElevation=0.dp) {
            Row(Modifier.widthIn(max=520.dp).padding(start=18.dp,end=8.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                Text(data.visuals.message,Modifier.weight(1f),style=OtoType.rowSub,color=Color.White.copy(alpha=.9f))
                data.visuals.actionLabel?.let { label -> Text(label,Modifier.clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha=.09f)).clickable{data.performAction()}.padding(horizontal=14.dp,vertical=10.dp),style=OtoType.rowSub.copy(fontWeight=FontWeight.SemiBold),color=Color.White) }
            }
        }
    }
}

private const val UndoMs = 8_000L

/**
 * Avisa unos segundos de algo ya hecho, con «Deshacer»; true si lo pulsas. Quita el aviso que hubiera, y el suyo se va antes
 * si [valid] deja de cumplirse (ya no hay nada que deshacer).
 */
internal suspend fun SnackbarHostState.offerUndo(message:String,valid:Flow<Boolean>?=null):Boolean = coroutineScope {
    currentSnackbarData?.dismiss()
    val watch=valid?.let { launch { it.first { still -> !still };currentSnackbarData?.dismiss() } }
    val answer=withTimeoutOrNull(UndoMs) { showSnackbar(message,"Deshacer",duration=SnackbarDuration.Indefinite) }
    watch?.cancel()
    answer==SnackbarResult.ActionPerformed
}

/** Vacía la cola y deja volver atrás unos segundos. */
internal suspend fun SnackbarHostState.clearQueueWithUndo(player:DesktopPlayerConnection) {
    player.clearQueue()
    if(!player.canUndoClear.value) return
    if(offerUndo("Cola vaciada",player.canUndoClear)) player.undoClearQueue()
}
