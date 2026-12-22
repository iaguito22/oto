package io.github.iaguito22.oto.ui.menu

import io.github.iaguito22.oto.recap.RecapCover
import io.github.iaguito22.oto.recap.RecapStories
import io.github.iaguito22.oto.recap.recapHours
import androidx.compose.foundation.layout.fillMaxHeight
import java.util.Locale
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.R
import io.github.iaguito22.oto.ui.theme.Oto
import io.github.iaguito22.oto.ui.theme.OtoType
import io.github.iaguito22.oto.ui.theme.Radius
import io.github.iaguito22.oto.ui.theme.Space

/** La tarjeta de Explorar que abre «Tu resumen». */
@Composable
internal fun RecapCard(recap: io.github.iaguito22.oto.dj.Recap, onClick: () -> Unit) {
    Box(Modifier.padding(horizontal = Space.md, vertical = Space.sm)) {
        RecapCover(recap, Oto.colors.accent, onClick)
    }
}

/** «Tu resumen»: lo escuchado en este móvil ([io.github.iaguito22.oto.dj.Recap]). [artwork]: la carátula entre lo tuyo. */
@Composable
internal fun RecapView(
    recap: io.github.iaguito22.oto.dj.Recap,
    currentId: String?,
    artwork: (String) -> String?,
    onBack: () -> Unit,
    onPlay: (io.github.iaguito22.oto.dj.Recap.Song) -> Unit,
    onArtist: (String, String) -> Unit,
) {
    val c = Oto.colors
    val es = java.util.Locale.forLanguageTag("es")
    val since = remember(recap.since) {
        java.time.Instant.ofEpochMilli(recap.since).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d 'de' MMMM", es))
    }
    // Las barras crecen al entrar, con algo de rebote.
    val grow = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 120f)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.sm, end = Space.sm, bottom = Space.lg)) {
        item(key = "head") {
            Column(Modifier.padding(bottom = Space.md)) {
                RoundIcon(R.drawable.ic_arrow_back, onClick = onBack)
                Column(Modifier.padding(horizontal = Space.sm)) {
                    Text("Tu resumen", style = OtoType.title, color = c.text)
                    Text(if (recap.empty) "Aún no hay escuchas en este móvil" else "Desde el $since · en este móvil", style = OtoType.rowSub, color = c.textMuted)
                }
            }
        }
        if (recap.empty) return@LazyColumn
        item(key = "stories") {
            Box(Modifier.padding(horizontal = Space.sm)) {
                RecapStories(recap, c.accent, onPlay, onArtist) { id, size ->
                    artwork(id)?.let { Art(it, size, size) }
                }
            }
        }
        item(key = "songsTitle") { SectionTitle("Lo más escuchado") }
        itemsIndexed(recap.topSongs, key = { i, s -> "song:$i:${s.id}" }) { i, s ->
            SongRow("${i + 1}. ${s.title}", s.artist, artwork(s.id), s.id == currentId, onClick = { onPlay(s) },
                trailing = { Text(if (s.times == 1) "1 vez" else "${s.times} veces", style = OtoType.rowSub, color = c.textMuted) })
        }
        item(key = "artistsTitle") { SectionTitle("Tus artistas") }
        item(key = "artists") {
            val most = recap.topArtists.maxOfOrNull { it.minutes }?.coerceAtLeast(1) ?: 1
            Column(Modifier.padding(horizontal = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                recap.topArtists.forEachIndexed { i, a ->
                    val open = a.id?.let { id -> Modifier.clickable { onArtist(id, a.name) } } ?: Modifier
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm)).then(open).padding(Space.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}  ${a.name}", style = OtoType.rowTitle, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(recapHours(a.minutes), style = OtoType.rowSub, color = c.textMuted)
                        }
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.field)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth((a.minutes.toFloat() / most * grow.value).coerceIn(0f, 1f))
                                .clip(CircleShape).background(if (i == 0) c.accent else c.textMuted))
                        }
                    }
                }
            }
        }
        if (recap.months.size > 1) {
            item(key = "monthsTitle") { SectionTitle("Mes a mes") }
            item(key = "months") {
                val most = recap.months.maxOf { it.minutes }.coerceAtLeast(1)
                Row(Modifier.fillMaxWidth().height(140.dp).padding(horizontal = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.Bottom) {
                    recap.months.takeLast(6).forEach { m ->
                        Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                            Text(recapHours(m.minutes), style = OtoType.rowSub, color = c.textMuted, maxLines = 1)
                            Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().fillMaxHeight((0.75f * m.minutes / most * grow.value).coerceIn(0.02f, 0.8f))
                                .clip(RoundedCornerShape(Radius.sm)).background(if (m.minutes == most) c.accent else c.field))
                            Text(m.month.month.getDisplayName(java.time.format.TextStyle.SHORT, es), style = OtoType.rowSub, color = c.textMuted)
                        }
                    }
                }
            }
        }
    }
}
