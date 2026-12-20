package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.DjBridgeRenderer
import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.RenderedDjBridge
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class DesktopBridgePlaybackTest {
    @Test
    fun ffmpegSliceCommandUsesTwoStageSeekBeyondTwoSeconds() {
        val f = File("sample.webm")
        val late = ffmpegSliceCommand("ffmpeg", f, 12_500L, 4_000L)
        val firstSs = late.indexOf("-ss")
        val inp = late.indexOf("-i")
        val secondSs = late.lastIndexOf("-ss")
        assertTrue("Con > 2 s debe llevar seek previo y exacto", firstSs in 0 until inp && secondSs > inp)

        val early = ffmpegSliceCommand("ffmpeg", f, 800L, 4_000L)
        assertTrue("Con <= 2 s basta un único seek preciso tras -i", early.indexOf("-ss") > early.indexOf("-i"))
    }

    @Test
    fun sliceDecoderDecodesGeneratedWavAtUnityScaleMatchingPcmDecodeGain() = runBlocking {
        assumeTrue(DesktopTools.find("ffmpeg") != null)
        val tmpDir = File("build/tmp/desktop_bridge_test_${System.nanoTime()}").apply { mkdirs() }
        val wavFile = File(tmpDir, "source.wav")
        try {
            val sr = 48_000
            val frames = sr * 4
            val pcm = FloatArray(frames * 2)
            for (i in 0 until frames) {
                val t = i.toDouble() / sr
                pcm[i * 2] = (0.5 * sin(2.0 * PI * 440.0 * t)).toFloat()
                pcm[i * 2 + 1] = (0.5 * sin(2.0 * PI * 880.0 * t)).toFloat()
            }
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.SmartFade,
                preRollStartMs = 0L,
                cueOutStartMs = 0L,
                cueOutEndMs = 4_000L,
                entryInMs = 0L,
                transitionDurationMs = 1_000L,
                dryBResumeMs = 4_000L,
                preRollMs = 0L,
                postRollMs = 0L,
                tempoMatchRatio = 1.0,
                bpmA = 120.0,
                bpmB = 120.0,
                cutoffStartHz = 40f,
                cutoffEndHz = 40f,
                echoDelayMs = 0.0,
                reverbRoom = 0f,
                incomingGainMatch = 1f,
            )
            RenderedDjBridge(pcm, sr, frames, 0, frames, 0L, 4_000L, spec).writeWavPcm16(wavFile)
            val slice = DesktopSliceDecoder.decodeWindow(wavFile, fromMs = 1_200L, toMs = 3_200L)
            assertTrue("DesktopSliceDecoder debe decodificar el WAV temporal", slice != null)
            val s = slice!!
            assertTrue("Duración decodificada ~2 s", s.stereoPcm.size / 2 in 90_000..99_000)
            var peak = 0f
            for (v in s.stereoPcm) {
                assertTrue(v.isFinite())
                val a = abs(v)
                if (a > peak) peak = a
            }
            assertTrue("La amplitud debe mantenerse cerca de 0.5 (fue $peak)", peak in 0.42f..0.58f)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun bridgeResumeBufferCoversEndOfDryAudioAndPhaseCorrection() {
        val spec = DjBridgeSpec(
            style = DjBridgeStyle.SmartFade, preRollStartMs = 0, cueOutStartMs = 0, cueOutEndMs = 1000,
            entryInMs = 0, transitionDurationMs = 1000, dryBResumeMs = 70786, preRollMs = 0, postRollMs = 6000,
            tempoMatchRatio = 1.0, bpmA = 120.0, bpmB = 120.0, cutoffStartHz = 40f, cutoffEndHz = 40f,
            echoDelayMs = 0.0, reverbRoom = 0f, incomingGainMatch = 1f,
        )
        for (tail in listOf(6000L, 0L, 12000L)) {
            val b = RenderedDjBridge(FloatArray(0), 48000, 0, 0, 0, 70786L, 70786L + tail, spec.copy(postRollMs = tail))
            val seek = bridgeResumeSeekMs(b)
            val limit = seek + BRIDGE_READ_FRAMES / 48
            assertTrue("No cabe la correlación previa al empalme", seek <= b.endBTrackMs - 450)
            assertTrue("El búfer termina en $limit y B debe continuar en ${b.endBTrackMs}", limit >= b.endBTrackMs + 260)
        }
    }

    @Test
    fun audioEngineArmAndClearBridgeTrackIds() {
        val cacheDir = File("build/tmp/engine_cache_${System.nanoTime()}").apply { mkdirs() }
        try {
            val engine = DesktopAudioEngine(cacheDir, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), {}, {})
            val dummySpec = DjBridgeSpec(
                style = DjBridgeStyle.SmartFade,
                preRollStartMs = 10_000L,
                cueOutStartMs = 17_000L,
                cueOutEndMs = 23_000L,
                entryInMs = 5_000L,
                transitionDurationMs = 6_000L,
                dryBResumeMs = 18_000L,
                preRollMs = 7_000L,
                postRollMs = 7_000L,
                tempoMatchRatio = 1.0,
                bpmA = 120.0,
                bpmB = 120.0,
                cutoffStartHz = 40f,
                cutoffEndHz = 40f,
                echoDelayMs = 0.0,
                reverbRoom = 0f,
                incomingGainMatch = 1f,
            )
            val bridge = RenderedDjBridge(FloatArray(48_000 * 2), 48_000, 48_000, 48_000 / 2, 48_000 / 2, 11_000L, 18_000L, dummySpec)
            engine.armBridge(
                DesktopAudioEngine.ArmedBridge(
                    outgoingTrackId = "trackA",
                    incomingTrackId = "trackB",
                    nextFile = File(cacheDir, "b.webm"),
                    nextDurationMs = 180_000L,
                    bridge = bridge,
                    preRoll12k = FloatArray(12_000),
                    syncRefB12k = FloatArray(12_000),
                    syncRefBOriginMs = 9_000L,
                    volumeScale = { 1f },
                    nextGainLinear = { 1f },
                    onAudibleSwitch = {},
                    onBridgeComplete = {},
                    onBridgeFailed = {},
                ),
            )
            assertTrue(engine.hasArmedBridgeFor("trackA", "trackB"))
            assertFalse(engine.hasArmedBridgeFor("trackA", "trackC"))
            engine.seekTo(8_000L)
            assertTrue(engine.hasArmedBridgeFor("trackA", "trackB"))
            engine.seekTo(10_001L)
            assertTrue(engine.hasArmedBridgeFor("trackA", "trackB"))
            engine.seekTo(16_900L)
            assertFalse(engine.hasArmedBridgeFor("trackA", "trackB"))
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
