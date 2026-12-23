package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import io.github.iaguito22.oto.desktop.ui.OtoType
import io.github.iaguito22.oto.desktop.ui.OtoTypography
import io.github.iaguito22.oto.desktop.ui.steadyLine
import org.junit.Assert.assertEquals
import org.junit.Test

/** Un emoji en el nombre de una lista no puede subirle la línea ni bajarle la base: las vecinas quedarían torcidas. */
@OptIn(ExperimentalComposeUiApi::class)
class EmojiLineUiTest {
    private val texts = listOf("slow beauty", "slow beauty \uD83C\uDFB5\uD83C\uDFB9", "GL de vd \uD83D\uDCAF", "❤️ Ágil jirafa", "日本語の歌", "\uD83D\uDD25")

    @Test fun `el alto y la línea base no dependen de los emojis`() {
        val styles = listOf(OtoType.rowTitle, OtoType.rowSub, OtoType.body, OtoType.section, OtoType.title, OtoType.display)
        for (density in listOf(1f, 1.1f, 1.375f)) for (style in styles) {
            // Alto y base de cada texto: el primero sin el modificador, como referencia, y todos con él.
            val got = Array(texts.size + 1) { 0 to 0 }
            fun probe(i: Int) = Modifier.layout { measurable, constraints ->
                val p = measurable.measure(constraints)
                got[i] = p.height to p[FirstBaseline]
                layout(p.width, p.height) { p.place(0, 0) }
            }
            val scene = ImageComposeScene(900, 900, Density(density)) {
                MaterialTheme(typography = OtoTypography) {
                    Column {
                        Text(texts[0], probe(0), style = style, maxLines = 1)
                        texts.forEachIndexed { i, t -> Text(t, probe(i + 1).steadyLine(style), style = style, maxLines = 1) }
                    }
                }
            }
            scene.render(0)
            scene.close()
            texts.forEachIndexed { i, t -> assertEquals("«$t» a $density, ${style.fontSize}", got[0], got[i + 1]) }
        }
    }
}
