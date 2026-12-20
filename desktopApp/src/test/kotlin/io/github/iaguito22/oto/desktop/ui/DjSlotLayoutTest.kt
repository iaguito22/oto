package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.*
import io.github.iaguito22.oto.dj.*
import io.github.iaguito22.oto.playback.DjSlotChange
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Test
import org.junit.Assert.assertTrue
import java.io.File

@OptIn(ExperimentalComposeUiApi::class)
class DjSlotLayoutTest {
    @Test fun onlyMixStatusNeedsASecondRow() {
        for (width in listOf(324, 460)) {
            val heights = IntArray(2)
            val scene = ImageComposeScene(width, 300, Density(1f)) {
                Column(Modifier.fillMaxSize().background(Color(0xff211e22)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(2) { i ->
                        Box(Modifier.onSizeChanged { heights[i] = it.height }) {
                            val pick = DjPickInfo(Track("id$i", "HOT", listOf("SEVENTEEN")), Kind.FAMILIAR, null, "")
                            DjSlotRowDesktop(i, pick, DjSlotChange.Same, Color.Cyan, {}, {}, compact = width < 400,
                                badge = if (i == 0) ({ Text("Preparando la mezcla", color = Color.White) }) else null)
                        }
                    }
                }
            }
            try {
                scene.render(System.nanoTime())
                File("build/queue-$width.png").writeBytes(scene.render(System.nanoTime() + 1_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                assertTrue(heights.contentToString(), heights[1] < heights[0])
            } finally { scene.close() }
        }
    }
}
