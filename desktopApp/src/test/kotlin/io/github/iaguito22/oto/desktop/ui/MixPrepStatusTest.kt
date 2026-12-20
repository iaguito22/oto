package io.github.iaguito22.oto.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.iaguito22.oto.desktop.playback.DesktopPlayerConnection
import io.github.iaguito22.oto.dj.DjMode
import io.github.iaguito22.oto.dj.DjPickInfo
import io.github.iaguito22.oto.dj.Kind
import io.github.iaguito22.oto.dj.MixPrepProgress
import io.github.iaguito22.oto.dj.MixPrepStage
import io.github.iaguito22.oto.dj.Track
import io.github.iaguito22.oto.playback.NowPlaying
import io.github.iaguito22.oto.playback.QueueEntry
import io.github.iaguito22.oto.playback.Source
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MixPrepStatusTest {

    @Test
    fun stateMachineNeverSticksInPreparingWhenIdleReadyMixingOrMirrored() {
        val preparingMix = DesktopPlayerConnection.NextMix(
            nextId = "song-b",
            startMs = null,
            switchMs = null,
            style = null,
            ready = false,
            progress = MixPrepProgress("song-b", MixPrepStage.SeparatingStems, fraction = 0.62f, stepDone = 5, stepTotal = 8),
        )
        val readyMix = preparingMix.copy(ready = true, startMs = 120_000L, switchMs = 128_000L, style = "Cuadre de beats")

        assertEquals(MixPrepUiState.Idle, MixPrepStateMachine.resolve(null, mixing = false))
        assertEquals(MixPrepUiState.Idle, MixPrepStateMachine.resolve(preparingMix, mixing = false, mirrored = true))
        assertEquals(MixPrepUiState.Idle, MixPrepStateMachine.resolve(preparingMix, mixing = true, mirrored = true))
        assertEquals(MixPrepUiState.Mixing("Cuadre de beats"), MixPrepStateMachine.resolve(readyMix, mixing = true))
        assertEquals(MixPrepUiState.Mixing(null), MixPrepStateMachine.resolve(preparingMix, mixing = true))
        assertEquals(MixPrepUiState.Ready("song-b", "Cuadre de beats"), MixPrepStateMachine.resolve(readyMix, mixing = false))
    }

    @Test
    fun stateMachineIgnoresProgressFromStaleNextIdAndFallsBackToIndeterminate() {
        val staleProgress = MixPrepProgress("song-old", MixPrepStage.RenderingBridge, fraction = 0.91f)
        val mix = DesktopPlayerConnection.NextMix(
            nextId = "song-new",
            startMs = null,
            switchMs = null,
            style = null,
            ready = false,
            progress = staleProgress,
        )
        val resolved = MixPrepStateMachine.resolve(mix) as MixPrepUiState.Preparing
        assertEquals("song-new", resolved.nextId)
        assertNull(resolved.stage)
        assertNull(resolved.fraction)
        assertTrue(resolved.indeterminate)
        assertNull(resolved.stepDone)
        assertNull(resolved.stepTotal)
    }

    @Test
    fun effectiveFractionClampsExplicitAndDerivesFromStepsWhenMissing() {
        assertNull(MixPrepStateMachine.effectiveFraction(null))
        assertNull(MixPrepStateMachine.effectiveFraction(MixPrepProgress("b", MixPrepStage.Analyzing, fraction = Float.NaN)))
        assertNull(MixPrepStateMachine.effectiveFraction(MixPrepProgress("b", MixPrepStage.Planning, fraction = null)))
        assertEquals(0f, MixPrepStateMachine.effectiveFraction(MixPrepProgress("b", MixPrepStage.LoadingNext, fraction = -0.4f))!!, 1e-5f)
        assertEquals(1f, MixPrepStateMachine.effectiveFraction(MixPrepProgress("b", MixPrepStage.Arming, fraction = 1.8f))!!, 1e-5f)

        val derived = MixPrepStateMachine.effectiveFraction(
            MixPrepProgress("b", MixPrepStage.SeparatingStems, fraction = null, stepDone = 4, stepTotal = 8),
        )!!
        val expected = MixPrepProgress.globalFraction(MixPrepStage.SeparatingStems, 0.5f)
        assertEquals(expected, derived, 1e-5f)
    }

    @Test
    fun monotonicFractionNeverRegressesWithinSameTrackAndResetsOnNewTrack() {
        val p1 = MixPrepStateMachine.monotonicFraction(null, null, "b", 0.42f)
        assertEquals(0.42f, p1!!, 1e-5f)

        val jitter = MixPrepStateMachine.monotonicFraction("b", p1, "b", 0.39f)
        assertEquals(0.42f, jitter!!, 1e-5f)

        val advanced = MixPrepStateMachine.monotonicFraction("b", jitter, "b", 0.65f)
        assertEquals(0.65f, advanced!!, 1e-5f)

        val heldOnNull = MixPrepStateMachine.monotonicFraction("b", advanced, "b", null)
        assertEquals(0.65f, heldOnNull!!, 1e-5f)

        val newTrack = MixPrepStateMachine.monotonicFraction("b", heldOnNull, "c", 0.12f)
        assertEquals(0.12f, newTrack!!, 1e-5f)

        val newTrackIndeterminate = MixPrepStateMachine.monotonicFraction("c", newTrack, "d", null)
        assertNull(newTrackIndeterminate)
    }

    @Test
    fun everyStageHasNaturalSpanishPhrasesAndWrapsCleanly() {
        val allStages: List<MixPrepStage?> = MixPrepStage.entries + null
        for (stage in allStages) {
            val phrases = MixPrepCopy.phrasesFor(stage)
            assertTrue("Stage $stage should have at least 3 rotating phrases", phrases.size >= 3)
            phrases.forEach { p ->
                assertTrue("Phrase '$p' should not be blank", p.isNotBlank())
                assertTrue("Phrase '$p' should end with ellipsis", p.endsWith("…"))
            }
            assertEquals(phrases[0], MixPrepCopy.phraseAt(stage, 0))
            assertEquals(phrases[1], MixPrepCopy.phraseAt(stage, 1))
            assertEquals(phrases[0], MixPrepCopy.phraseAt(stage, phrases.size))
            assertEquals(phrases.last(), MixPrepCopy.phraseAt(stage, -1))
            assertNotEquals(phrases[0], phrases[1])
            assertTrue(MixPrepCopy.shortPhraseFor(stage).isNotBlank())
        }
    }

    @Test
    fun percentAndStepFormattingMatchesSpanishConventions() {
        assertNull(MixPrepCopy.formatPercent(null))
        assertNull(MixPrepCopy.formatPercent(Float.POSITIVE_INFINITY))
        assertEquals("0 %", MixPrepCopy.formatPercent(0f))
        assertEquals("42 %", MixPrepCopy.formatPercent(0.424f))
        assertEquals("100 %", MixPrepCopy.formatPercent(1f))

        assertNull(MixPrepCopy.formatStep(null, 8, MixPrepStage.SeparatingStems))
        assertNull(MixPrepCopy.formatStep(3, 0, MixPrepStage.SeparatingStems))
        assertEquals("3/8", MixPrepCopy.formatStep(3, 8, MixPrepStage.SeparatingStems, verbose = false))
        assertEquals("Tramo 3/8", MixPrepCopy.formatStep(3, 8, MixPrepStage.SeparatingStems, verbose = true))
        assertEquals("Tramo 8/8", MixPrepCopy.formatStep(12, 8, MixPrepStage.SeparatingStems, verbose = true))

        assertEquals("3/8 · 61 %", MixPrepCopy.formatCompactMeta(0.61f, 3, 8))
        assertEquals("61 %", MixPrepCopy.formatCompactMeta(0.61f, null, null))
        assertEquals("3/8", MixPrepCopy.formatCompactMeta(null, 3, 8))
        assertNull(MixPrepCopy.formatCompactMeta(null, null, null))

        assertEquals("Cuadre de beats · lista", MixPrepCopy.readyLabel("Cuadre de beats"))
        assertEquals("Mezcla · lista", MixPrepCopy.readyLabel(null))
        assertEquals("Mezclando · Mashup", MixPrepCopy.mixingLabel("Mashup"))
        assertEquals("Mezclando", MixPrepCopy.mixingLabel("  "))
    }

    @Test
    fun zeroAnimationAndZeroRotationWhenIdleReadyHiddenOrUnfocused() {
        val preparing = MixPrepUiState.Preparing("b", MixPrepStage.SeparatingStems, 0.5f, 3, 6, null)
        val ready = MixPrepUiState.Ready("b", "Mashup")
        val mixing = MixPrepUiState.Mixing("Mashup")

        assertTrue(MixPrepStateMachine.shouldAnimateVisuals(preparing, drawing = true, focused = true))
        assertFalse(MixPrepStateMachine.shouldAnimateVisuals(preparing, drawing = true, focused = false))
        assertFalse(MixPrepStateMachine.shouldAnimateVisuals(preparing, drawing = false, focused = true))
        assertFalse(MixPrepStateMachine.shouldAnimateVisuals(ready, drawing = true, focused = true))
        assertFalse(MixPrepStateMachine.shouldAnimateVisuals(mixing, drawing = true, focused = true))
        assertFalse(MixPrepStateMachine.shouldAnimateVisuals(MixPrepUiState.Idle, drawing = true, focused = true))

        assertTrue(MixPrepStateMachine.shouldRotatePhrases(preparing, drawing = true))
        assertFalse(MixPrepStateMachine.shouldRotatePhrases(preparing, drawing = false))
        assertFalse(MixPrepStateMachine.shouldRotatePhrases(ready, drawing = true))
        assertFalse(MixPrepStateMachine.shouldRotatePhrases(MixPrepUiState.Idle, drawing = true))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun allMixPrepSurfacesComposeCleanlyInStaticScene() {
        val accent = Color(0xFF7AD7F0)
        val preparingDet = DesktopPlayerConnection.NextMix(
            nextId = "b",
            startMs = null,
            switchMs = null,
            style = "Mashup",
            ready = false,
            progress = MixPrepProgress("b", MixPrepStage.SeparatingStems, fraction = 0.64f, stepDone = 5, stepTotal = 8, style = "Mashup"),
        )
        val preparingIndet = DesktopPlayerConnection.NextMix(
            nextId = "c",
            startMs = null,
            switchMs = null,
            style = null,
            ready = false,
            progress = MixPrepProgress("c", MixPrepStage.Planning, fraction = null),
        )
        val ready = preparingDet.copy(ready = true, startMs = 95_000L, switchMs = 104_000L, progress = null)

        val scene = ImageComposeScene(360, 420, Density(1f)) {
            CompositionLocalProvider(LocalWindowDrawing provides false) {
                Column(
                    modifier = Modifier.fillMaxSize().background(Color(0xFF161518)).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MixPrepPanelStatus(MixPrepStateMachine.resolve(preparingDet), accent)
                    MixPrepPanelStatus(MixPrepStateMachine.resolve(preparingIndet), accent)
                    MixPrepPanelStatus(MixPrepStateMachine.resolve(ready), accent)
                    MixPrepPanelStatus(MixPrepUiState.Idle, accent)
                    MixPrepQueueBadge(preparingDet, accent)
                    MixPrepQueueBadge(preparingIndet, accent)
                    MixPrepQueueBadge(ready, accent)
                    MixPrepCompactStrip(MixPrepStateMachine.resolve(preparingDet), accent, compact = false)
                    MixPrepCompactStrip(MixPrepStateMachine.resolve(preparingDet), accent, compact = true)
                    MixPrepVerticalStatus(
                        MixPrepStateMachine.resolve(preparingDet) as MixPrepUiState.Preparing,
                        accent,
                        modifier = Modifier.width(80.dp),
                    )
                }
            }
        }
        try {
            val img = scene.render(System.nanoTime())
            assertTrue(img.width == 360 && img.height == 420)
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun renderMixPrepComparisonCaptureIfRequested() {
        val outPath = System.getenv("OTO_MIX_PREP_CAPTURE")?.takeIf { it.isNotBlank() } ?: return
        val legacyHeader = System.getenv("OTO_MIX_PREP_CAPTURE_LEGACY") == "1"
        val accent = Color(0xFF8FD3DB)
        val palette = ArtworkPalette(primary = accent, secondary = accent, tertiary = accent)
        val now = NowPlaying(
            id = "track-a",
            title = "Midnight Pulse",
            artist = "Oto Synth Lab",
            artists = listOf("Oto Synth Lab" to null),
            playing = true,
            durationMs = 214_000L,
            index = 0,
        )
        val nextMix = DesktopPlayerConnection.NextMix(
            nextId = "track-b",
            startMs = null,
            switchMs = null,
            style = "Mashup",
            ready = false,
            progress = MixPrepProgress(
                nextId = "track-b",
                stage = MixPrepStage.SeparatingStems,
                fraction = 0.64f,
                stepDone = 5,
                stepTotal = 8,
                style = "Mashup",
            ),
        )
        val queue = listOf(
            QueueEntry(0, "track-a", "Midnight Pulse", "Oto Synth Lab", null),
            QueueEntry(1, "track-b", "Neon Skyline", "Vektor", null),
            QueueEntry(2, "track-c", "Afterglow", "Mira", null),
        )
        val djNext = listOf(
            DjPickInfo(Track("track-b", "Neon Skyline", listOf("Vektor")), Kind.BRIDGE, null, "Puente · 124 BPM"),
            DjPickInfo(Track("track-c", "Afterglow", listOf("Mira")), Kind.NEW, null, "Descubrimiento"),
        )
        val pos = MutableStateFlow(138_000L)
        val panelBg = Color(0xD6121214)
        val panelShape = RoundedCornerShape(18.dp)
        val borderColor = Color.White.copy(alpha = 0.08f)

        val scene = ImageComposeScene(1280, 800, Density(1f)) {
            MaterialTheme(
                colorScheme = darkColorScheme(primary = accent, background = Color(0xFF060607), surface = Color(0xFF121214)),
                typography = OtoTypography,
            ) {
                CompositionLocalProvider(
                    LocalDesktopColors provides DesktopColors(accent = accent, accentWarm = accent, accentCool = accent),
                    LocalContentColor provides Color.White,
                    LocalWindowDrawing provides true,
                ) {
                    Box(
                        Modifier.fillMaxSize().background(Color(0xFF070709)).background(
                            Brush.radialGradient(
                                listOf(accent.copy(alpha = 0.14f), Color.Transparent),
                                radius = 980f,
                            ),
                        ).padding(18.dp),
                    ) {
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            Column(
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Text(
                                    text = if (legacyHeader) "Oto · Estado de preparación de mezcla (ANTES)" else "Oto · Estado de preparación de mezcla (DESPUÉS)",
                                    style = OtoType.section,
                                    color = Color.White.copy(alpha = 0.9f),
                                )
                                Row(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Box(
                                        Modifier.width(340.dp).height(520.dp)
                                            .clip(panelShape).background(panelBg).border(1.dp, borderColor, panelShape),
                                    ) {
                                        PlayerSurface(
                                            np = now, position = pos, artwork = null, form = PlayerForm.Full, chrome = true,
                                            beat = { 0f }, beatEnabled = false, liked = true, showRemaining = false,
                                            onPlay = {}, onPrev = {}, onNext = {}, onSeek = {},
                                            libraryOpen = true, lyricsOpen = false, queueOpen = true,
                                            onLibrary = {}, onLyrics = {}, onQueue = {}, onLike = {}, onSave = {},
                                            source = Source("DJ", "DJ Club"), onSource = {}, onArtist = { _, _ -> },
                                            qualityLabel = "OPUS · 148 kbps · 48 kHz",
                                            djActive = true, djMode = DjMode.Club, djTanda = "Electro nocturno",
                                            mixing = false, preparingMix = true, nextMix = nextMix,
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(16.dp),
                                    ) {
                                        Box(
                                            Modifier.fillMaxWidth().height(114.dp)
                                                .clip(panelShape).background(panelBg).border(1.dp, borderColor, panelShape),
                                        ) {
                                            PlayerSurface(
                                                np = now, position = pos, artwork = null, form = PlayerForm.Horizontal, chrome = false,
                                                beat = { 0f }, beatEnabled = false, liked = true, showRemaining = false,
                                                onPlay = {}, onPrev = {}, onNext = {}, onSeek = {},
                                                libraryOpen = false, lyricsOpen = false, queueOpen = false,
                                                onLibrary = {}, onLyrics = {}, onQueue = {}, onLike = {}, onSave = {},
                                                source = Source("DJ", "DJ Club"), onSource = {}, onArtist = { _, _ -> },
                                                mixing = false, preparingMix = true, nextMix = nextMix,
                                            )
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                            Box(
                                                Modifier.width(104.dp).height(300.dp)
                                                    .clip(panelShape).background(panelBg).border(1.dp, borderColor, panelShape),
                                            ) {
                                                PlayerSurface(
                                                    np = now, position = pos, artwork = null, form = PlayerForm.Vertical, chrome = false,
                                                    beat = { 0f }, beatEnabled = false, liked = true, showRemaining = false,
                                                    onPlay = {}, onPrev = {}, onNext = {}, onSeek = {},
                                                    libraryOpen = false, lyricsOpen = false, queueOpen = false,
                                                    onLibrary = {}, onLyrics = {}, onQueue = {}, onLike = {}, onSave = {},
                                                    source = Source("DJ", "DJ Club"), onSource = {}, onArtist = { _, _ -> },
                                                    mixing = false, preparingMix = true, nextMix = nextMix,
                                                )
                                            }
                                            if (!legacyHeader) {
                                                Column(
                                                    modifier = Modifier.weight(1f)
                                                        .clip(panelShape).background(panelBg).border(1.dp, borderColor, panelShape)
                                                        .padding(14.dp),
                                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                                ) {
                                                    Text("Fases en vivo", style = OtoType.label, color = Color.White.copy(alpha = 0.6f))
                                                    MixPrepPanelStatus(
                                                        MixPrepStateMachine.resolve(
                                                            nextMix.copy(style = null, progress = MixPrepProgress("track-b", MixPrepStage.Analyzing, fraction = 0.24f)),
                                                        ),
                                                        accent,
                                                    )
                                                    MixPrepPanelStatus(
                                                        MixPrepStateMachine.resolve(
                                                            nextMix.copy(style = null, progress = MixPrepProgress("track-b", MixPrepStage.Planning, fraction = null)),
                                                        ),
                                                        accent,
                                                    )
                                                    MixPrepPanelStatus(
                                                        MixPrepStateMachine.resolve(
                                                            nextMix.copy(progress = MixPrepProgress("track-b", MixPrepStage.RenderingBridge, fraction = 0.93f, style = "Mashup")),
                                                        ),
                                                        accent,
                                                    )
                                                    MixPrepQueueBadge(nextMix.copy(ready = true, progress = null), accent)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            // Panel derecho estilo Una ventana ("Ahora suena" + Cola DJ)
                            Box(
                                Modifier.width(370.dp).fillMaxHeight()
                                    .clip(panelShape).background(panelBg).border(1.dp, borderColor, panelShape),
                            ) {
                                QueuePane(
                                    queue = queue,
                                    currentMediaId = now.id,
                                    shuffle = false,
                                    loop = false,
                                    palette = palette,
                                    onToggleShuffle = {},
                                    onToggleLoop = {},
                                    onMove = { _, _ -> },
                                    onRemove = {},
                                    onClearQueue = {},
                                    onSkipTo = {},
                                    currentIndex = 0,
                                    djActive = true,
                                    djMode = DjMode.Club,
                                    djTanda = "Electro nocturno",
                                    djNextUp = djNext,
                                    onVetoDjNextUp = {},
                                    nextMix = nextMix,
                                    refined = true,
                                    panelHeader = {
                                        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
                                            Box(
                                                Modifier.fillMaxWidth().height(160.dp)
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.42f), Color(0xFF1A1B22))))
                                                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text("音", style = OtoType.display, color = Color.White.copy(alpha = 0.35f))
                                            }
                                            Spacer(Modifier.height(10.dp))
                                            Text(now.title, style = OtoType.title, color = Color.White, maxLines = 1)
                                            Text(now.artist, style = OtoType.rowSub, color = Color.White.copy(alpha = 0.7f), maxLines = 1)
                                            Row(
                                                Modifier.padding(top = 6.dp),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                if (legacyHeader) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                    ) {
                                                        SoundBars(16.dp, accent, decorative = true)
                                                        Text("Preparando mezcla…", style = OtoType.rowSub.copy(fontSize = 12.sp), color = accent)
                                                    }
                                                }
                                                Text(
                                                    "OPUS · 148 kbps · 48 kHz",
                                                    style = OtoType.rowSub.copy(fontSize = 12.sp),
                                                    color = Color.White.copy(alpha = 0.55f),
                                                    modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.07f))
                                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                                )
                                            }
                                            if (!legacyHeader) {
                                                MixPrepPanelStatus(
                                                    MixPrepStateMachine.resolve(nextMix, mixing = false),
                                                    accent,
                                                    modifier = Modifier.padding(top = 8.dp),
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        try {
            val t0 = System.nanoTime()
            scene.render(t0)
            val png = scene.render(t0 + 400_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes
            val outFile = File(outPath)
            outFile.parentFile?.mkdirs()
            outFile.writeBytes(png)
            assertTrue(outFile.length() > 10_000L)
        } finally {
            scene.close()
        }
    }
}
