package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import io.github.iaguito22.oto.dj.Recap
import io.github.iaguito22.oto.recap.RecapStories
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

@OptIn(ExperimentalComposeUiApi::class)
class RecapUiTest {
    @Test fun historiasAbrenLaCancionYElArtista() {
        val recap = Recap(1780000000000, 16427, 4235, 632, 198,
            listOf(Recap.Song("1", "La vuelta al mundo", "El Faro", null, 183, 63)),
            listOf(Recap.Artist("El Faro", "2", 870, 214)), emptyList(), 23, 12,
            Recap.Day(java.time.LocalDate.of(2026, 8, 24), 260, 75))
        val wide = ImageComposeScene(800, 620, Density(1f)) {
            Column {
                RecapCard(recap, ArtworkPalette(Color(0xff91dfca))) {}
                RecapStories(recap, Color(0xff91dfca), {}, { _, _ -> }) { _, _ -> }
            }
        }
        try {
            val dir = File("build/recap").apply { mkdirs() }
            wide.render(0L).use { File(dir, "wide.png").writeBytes(it.encodeToData()!!.bytes) }
        } finally { wide.close() }
        val actions = mutableListOf<String>()
        val scene = ImageComposeScene(350, 480, Density(1f)) {
            RecapStories(recap, Color(0xff91dfca), { actions.add(it.id) }, { id, _ -> actions.add(id) }) { _, _ -> }
        }
        var time = 0L
        fun settle(name: String) {
            repeat(12) {
                time += 100_000_000L
                scene.render(time).close()
            }
            val dir = File("build/recap").apply { mkdirs() }
            scene.render(++time).use { File(dir, "$name.png").writeBytes(it.encodeToData()!!.bytes) }
        }
        fun click(x: Float, y: Float) {
            val pos = Offset(x, y)
            scene.sendPointerEvent(PointerEventType.Move, pos)
            scene.sendPointerEvent(PointerEventType.Press, pos)
            scene.sendPointerEvent(PointerEventType.Release, pos)
        }
        try {
            settle("inicio")
            click(320f, 420f)
            settle("cancion")
            click(85f, 356f)
            click(320f, 420f)
            settle("artista")
            click(85f, 356f)
            click(320f, 420f)
            settle("hora")
            click(320f, 420f)
            settle("dia")
            click(320f, 420f)
            settle("dj")
            click(320f, 420f)
            settle("vuelta")
            assertEquals(listOf("1", "2"), actions)
        } finally {
            scene.close()
        }
    }
}
