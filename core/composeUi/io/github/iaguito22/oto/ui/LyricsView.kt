package io.github.iaguito22.oto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.lyrics.Lyrics
import io.github.iaguito22.oto.lyrics.LyricsQuery
import io.github.iaguito22.oto.lyrics.LyricsStore
import io.github.iaguito22.oto.ui.theme.OtoType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * Lo que rodea a las líneas de la letra, igual en el PC y en el móvil: el seguimiento del reproductor, el fundido de
 * arriba y abajo, la fuente y «Esta letra no es».
 */

/** Tras mover la letra a mano, lo que tarda en volver sola a lo que suena. */
internal const val LYRICS_USER_HOLD_MS = 2_500L

/** Las líneas que se componen en este rato tras abrirse la letra entran en cascada. */
internal const val LYRICS_CASCADE_NS = 400_000_000L

/** La clave de una fila en la lista. */
internal fun lyricRowKey(i: Int, row: LyricRow) = if (row is LyricRow.Gap) "g:$i:${row.start}" else "s:$i:${row.start}"

/**
 * La posición del reproductor fotograma a fotograma: se ancla a la suya y avanza con el tiempo del fotograma. Si se
 * separa mucho (un salto, un corte) se vuelve a anclar, y si se separa poco se le acerca sin que se note.
 */
internal class PlayheadFollower(private val position: () -> Long) {
    private var anchor = position().toDouble()
    private var anchorAt = -1L

    fun restart() {
        anchor = position().toDouble()
        anchorAt = -1L
    }

    fun at(frameNanos: Long, onResync: () -> Unit = {}): Long {
        if (anchorAt < 0) anchorAt = frameNanos
        val real = position().toDouble()
        val off = real - (anchor + (frameNanos - anchorAt) / 1e6)
        if (abs(off) > 180) { anchor = real; anchorAt = frameNanos; onResync() } else anchor += off * 0.08
        return (anchor + (frameNanos - anchorAt) / 1e6).toLong()
    }
}

/** La letra se funde arriba y abajo en vez de cortarse. */
internal fun Modifier.lyricsFade(): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
    val fade = 40.dp.toPx()
    val top = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), endY = fade)
    val bottom = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = size.height - fade, endY = size.height)
    val fadeSize = Size(size.width, fade)
    val bottomAt = Offset(0f, size.height - fade)
    onDrawWithContent {
        drawContent()
        drawRect(top, size = fadeSize, blendMode = BlendMode.DstOut)
        drawRect(bottom, bottomAt, fadeSize, blendMode = BlendMode.DstOut)
    }
}

/** De dónde viene la letra, al final. */
@Composable
internal fun LyricsSourceLabel(source: String, synced: Boolean, color: Color, modifier: Modifier = Modifier) {
    Text("Letra de $source" + if (synced) "" else " · por líneas", modifier, style = OtoType.label.copy(fontSize = 11.sp), color = color)
}

/**
 * «Esta letra no es»: prueba la siguiente fuente, en los dos dispositivos. Con alguna descartada ([discarded]), «Volver a
 * la primera». La búsqueda va en [scope] y no en la vista: cerrar la letra a medias no la deja sin cambiar.
 */
@Composable
internal fun OtherLyrics(
    q: LyricsQuery,
    current: Lyrics,
    store: LyricsStore,
    discarded: Boolean,
    scope: CoroutineScope,
    inRow: Boolean,
    gap: Dp,
    failedStyle: TextStyle,
    failedColor: Color,
    modifier: Modifier,
    onTap: () -> Unit,
    pill: @Composable (label: String, action: () -> Unit) -> Unit,
) {
    var busy by remember(q.id) { mutableStateOf(false) }
    var failed by remember(q.id) { mutableStateOf(false) }
    fun run(action: suspend () -> Boolean) {
        onTap()
        if (busy) return
        busy = true; failed = false
        scope.launch(Dispatchers.Main) {
            failed = !runCatching { action() }.getOrDefault(false)
            busy = false
        }
    }
    @Composable fun Pills() {
        if (busy) pill("Buscando otra…") {}
        else {
            if (current != Lyrics.Missing) pill("Esta letra no es") { run { store.discard(q, current) != LyricsStore.Other.Failed } }
            if (discarded) pill("Volver a la primera") { run { store.restoreFirst(q) } }
        }
    }
    Column(modifier, Arrangement.spacedBy(gap)) {
        if (inRow) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pills() } else Pills()
        if (failed) Text("No se pudo buscar. Inténtalo luego.", style = failedStyle, color = failedColor)
    }
}
