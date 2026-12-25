package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.lyrics.Line
import io.github.iaguito22.oto.lyrics.Word
import io.github.iaguito22.oto.ui.LyricStyles
import io.github.iaguito22.oto.ui.LyricsClock
import io.github.iaguito22.oto.ui.SungLine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
class LyricsBlurCacheTest {
    private fun sampleLine(text: String, start: Long = 10_000L, end: Long = 13_000L): Line {
        val parts = text.split(" ")
        val step = (end - start) / parts.size.coerceAtLeast(1)
        val words = parts.mapIndexed { i, w ->
            Word(start + i * step, start + (i + 1) * step, w, space = i < parts.lastIndex)
        }
        return Line(start, end, words)
    }

    private fun readRgba(image: org.jetbrains.skia.Image): ByteArray = Bitmap().use { bmp ->
        bmp.allocPixels(image.imageInfo)
        image.readPixels(bmp)
        bmp.readPixels()!!
    }

    private fun meanAbsDiff(a: ByteArray, b: ByteArray): Double {
        var sum = 0L
        for (i in a.indices) {
            sum += abs((a[i].toInt() and 0xff) - (b[i].toInt() and 0xff))
        }
        return sum.toDouble() / a.size.coerceAtLeast(1)
    }

    private fun edgeDetail(bytes: ByteArray, w: Int, h: Int): Double {
        var ink = 0.0
        var edges = 0.0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val a = bytes[(y * w + x) * 4 + 3].toInt() and 0xff
                ink += a
                if (x > 0) {
                    val prev = bytes[(y * w + x - 1) * 4 + 3].toInt() and 0xff
                    edges += abs(a - prev)
                }
            }
        }
        return edges / ink.coerceAtLeast(1.0)
    }

    @Test
    fun quantizedFilterCacheReusesBucketsAndStaysBounded() {
        LyricBlurFilterCache.clear()
        val f1 = LyricBlurFilterCache.get(1.20f)
        val f2 = LyricBlurFilterCache.get(1.21f)
        val f3 = LyricBlurFilterCache.get(1.40f)
        assertSame("sigmas en el mismo paso deben reutilizar RenderEffect", f1, f2)
        assertNotSame("sigmas en pasos distintos deben diferir", f1, f3)

        for (i in 1..400) {
            LyricBlurFilterCache.get(0.05f + i * 0.05f)
        }
        assertTrue("caché debe estar acotada (size=${LyricBlurFilterCache.size()})", LyricBlurFilterCache.size() <= 96)
        assertEquals(96, LyricBlurFilterCache.size())
    }

    @Test
    fun bakedBlurredLineMatchesDirectRenderEffect() {
        val w = 480
        val h = 140
        val density = Density(1.375f)
        val line = sampleLine("Esta noche el cielo brilla mas")
        val styles = LyricStyles.Default
        val clock = LyricsClock()
        val directSigma = with(density) { 2.dp.toPx() } * 0.57735f + 0.5f

        val bakedTime = TestCoroutineScheduler()
        val bakedScene = ImageComposeScene(w, h, density, coroutineContext = StandardTestDispatcher(bakedTime)) {
            MaterialTheme(darkColorScheme()) {
                Box(Modifier.fillMaxWidth().background(Color.Transparent)) {
                    FocusedLine(
                        line = line,
                        dist = 3,
                        order = null,
                        rom = null,
                        showRom = false,
                        clock = clock,
                        browsing = false,
                        styles = styles,
                        measurer = rememberTextMeasurer(cacheSize = 32),
                        onHold = {},
                        onTap = {},
                        warm = { false },
                    )
                }
            }
        }

        val refTime = TestCoroutineScheduler()
        val refScene = ImageComposeScene(w, h, density, coroutineContext = StandardTestDispatcher(refTime)) {
            MaterialTheme(darkColorScheme()) {
                Box(Modifier.fillMaxWidth().background(Color.Transparent)) {
                    SungLine(
                        line = line,
                        dist = 3,
                        order = null,
                        rom = null,
                        showRom = false,
                        clock = clock,
                        measurer = rememberTextMeasurer(cacheSize = 32),
                        styles = styles,
                        color = Color.White,
                        onHold = {},
                        onTap = {},
                        preview = false,
                        vibrato = true,
                    ) {
                        rotationZ = 0.032f
                        renderEffect = ImageFilter.makeBlur(directSigma, directSigma, FilterTileMode.DECAL).asComposeRenderEffect()
                    }
                }
            }
        }

        try {
            // Dos fotogramas: el primero hornea, el segundo reutiliza el snapshot.
            bakedScene.render(0L).close()
            val bakedImg = bakedScene.render(16_000_000L)
            val refImg = refScene.render(16_000_000L)
            val bakedBytes = readRgba(bakedImg)
            val refBytes = readRgba(refImg)
            bakedImg.close()
            refImg.close()

            val mad = meanAbsDiff(bakedBytes, refBytes)
            val bakedDetail = edgeDetail(bakedBytes, w, h)
            val refDetail = edgeDetail(refBytes, w, h)
            println("Blur equivalence: MAD=%.4f / 255, bakedDetail=%.4f, refDetail=%.4f".format(mad, bakedDetail, refDetail))
            assertTrue("diferencia media demasiado alta: $mad", mad < 1.5)
            assertTrue("el desenfoque no coincide (baked=$bakedDetail, ref=$refDetail)", abs(bakedDetail - refDetail) < refDetail * 0.15)
        } finally {
            bakedScene.close()
            refScene.close()
        }
    }

    @Test
    fun bakedLineInvalidatesOnBrowsingDistRomAndTextChanges() {
        val w = 480
        val h = 160
        val density = Density(1.375f)
        val clock = LyricsClock()
        var browsing by mutableStateOf(false)
        var dist by mutableIntStateOf(3)
        var showRom by mutableStateOf(false)
        var line by mutableStateOf(sampleLine("Primera frase lejana"))
        val rom = "pronunciacion de prueba"

        val time = TestCoroutineScheduler()
        val scene = ImageComposeScene(w, h, density, coroutineContext = StandardTestDispatcher(time)) {
            MaterialTheme(darkColorScheme()) {
                Box(Modifier.fillMaxWidth().background(Color.Transparent)) {
                    FocusedLine(
                        line = line,
                        dist = dist,
                        order = null,
                        rom = rom,
                        showRom = showRom,
                        clock = clock,
                        browsing = browsing,
                        styles = LyricStyles.Default,
                        measurer = rememberTextMeasurer(cacheSize = 32),
                        onHold = {},
                        onTap = {},
                        warm = { false },
                    )
                }
            }
        }

        fun renderAt(ms: Long): ByteArray {
            Snapshot.sendApplyNotifications()
            val delta = (ms - time.currentTime).coerceAtLeast(0L)
            if (delta > 0L) time.advanceTimeBy(delta)
            time.runCurrent()
            val img = scene.render(ms * 1_000_000L)
            return try { readRgba(img) } finally { img.close() }
        }

        fun pumpTo(fromMs: Long, toMs: Long, stepMs: Long = 100L): ByteArray {
            var t = fromMs
            var last = renderAt(t)
            while (t < toMs) {
                t = (t + stepMs).coerceAtMost(toMs)
                last = renderAt(t)
            }
            return last
        }

        try {
            // 1. Lejana y quieta (desenfocada y cacheada).
            renderAt(0)
            val farBytes = renderAt(16)
            val farDetail = edgeDetail(farBytes, w, h)

            // 2. Cambia texto -> debe invalidar y cambiar píxeles.
            line = sampleLine("Otra completamente distinta")
            renderAt(32)
            val newTextBytes = renderAt(48)
            val textDiff = meanAbsDiff(farBytes, newTextBytes)
            println("Invalidation diffs: textMAD=%.4f".format(textDiff))
            assertTrue("cambiar el texto debe actualizar el snapshot (mad=$textDiff)", textDiff > 0.25)

            // 3. Activa browsing -> debe enfocar (nitidez mayor).
            browsing = true
            val browsingBytes = pumpTo(64, 1_300)
            val browsingDetail = edgeDetail(browsingBytes, w, h)
            println("Invalidation detail: far=%.4f, browsing=%.4f".format(farDetail, browsingDetail))
            assertTrue("browsing debe quitar el desenfoque (far=$farDetail, browsing=$browsingDetail)", browsingDetail > farDetail * 1.15)

            // 4. Vuelve a lejana y muestra romanización -> sin excepciones y cambia el contenido.
            browsing = false
            dist = 3
            val beforeRom = pumpTo(1_400, 2_700)
            showRom = true
            val withRom = pumpTo(2_750, 3_600)
            val romDiff = meanAbsDiff(beforeRom, withRom)
            println("Invalidation diffs: romMAD=%.4f".format(romDiff))
            assertTrue("mostrar pronunciación debe cambiar la imagen (mad=$romDiff)", romDiff > 0.25)

            // 5. Pasa a línea activa (dist = 0) -> nítida.
            dist = 0
            val activeBytes = pumpTo(3_650, 5_000)
            val activeDetail = edgeDetail(activeBytes, w, h)
            println("Invalidation detail: far=%.4f, active=%.4f".format(farDetail, activeDetail))
            assertTrue("dist=0 debe estar enfocada (active=$activeDetail, far=$farDetail)", activeDetail > farDetail * 1.15)
        } finally {
            scene.close()
        }
    }
}
