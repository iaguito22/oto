package io.github.iaguito22.oto.desktop.playback

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.math.*

class DesktopBeatTest {
    @Test fun silenceDoesNotInventABeat() {
        val pulses=mutableListOf<Float>()
        val detector=DesktopBeat.Detector(pulses::add)
        repeat(48000){detector.sample(0f)}
        assertTrue(pulses.isNotEmpty());assertTrue(pulses.all{it==0f})
    }
    @Test fun bassBurstsProducePulsesRatherThanAClockAnimation() {
        val pulses=mutableListOf<Float>()
        val detector=DesktopBeat.Detector(pulses::add)
        repeat(48000*3){i ->
            val envelope=if(i%24000<2880) exp(-(i%24000)/900f) else 0f
            detector.sample((sin(2*PI*80*i/48000)*envelope*.8f).toFloat())
        }
        assertTrue(pulses.any{it>.7f})
        assertTrue(pulses.count{it==0f}>pulses.size/2)
        assertTrue(pulses.all{it in 0f..1f})
    }
    @Test fun aKickBetweenTwoReadsIsNotLost() {
        // Un bombo en un solo trozo (el 10, 106,7–117,3 ms); la carátula lee a los 100 y a los 125 ms.
        val values=FloatArray(40).also{it[10]=1f}
        assertEquals(0f,DesktopBeat.peak(values,100,1)); assertEquals(0f,DesktopBeat.peak(values,125,1))
        assertEquals(1f,DesktopBeat.peak(values,125,3))
        assertEquals(0f,DesktopBeat.peak(values,160,3)) // ya pasó: no se repite
        assertEquals(0f,DesktopBeat.peak(FloatArray(0),50,3))
    }

    /** Bombos de 60 ms cada medio segundo sobre silencio, el primero en 0,25 s. */
    private fun kick(i: Int): Float {
        val t = (i + 12_000) % 24_000
        return if (t < 2_880) (sin(2 * PI * 80 * t / 48_000) * exp(-t / 900f) * .8f).toFloat() else 0f
    }

    @Test fun theCoverBeatsWhenTheKickIsHeardNotWhenItIsWritten() {
        // Issue #8: la línea lleva ~170 ms escritos por delante y se leía el último golpe escrito, no el que suena.
        val live = DesktopBeat.Live()
        val writeAhead = 8_192L
        for (i in 0 until 48_000 * 4) live.sample(kick(i), i.toLong())
        val kickAt = 48_000L * 3 + 12_000 // el último: 0,75 s antes de lo último escrito
        assertEquals("antes de oírse", 0f, live.peak(kickAt - writeAhead, 6 * 512), .01f)
        assertTrue("al oírse", live.peak(kickAt + 1_024, 6 * 512) > .6f)
        assertEquals("ya pasado", 0f, live.peak(kickAt + 12_000, 6 * 512), .01f)
    }

    @Test fun aSongStartDoesNotLeaveTheCoverSwollen() {
        // Graves seguidos: no hay golpes. La media desde cero los daba por golpes durante los primeros ~2,6 s.
        val live = DesktopBeat.Live()
        val start = 1_000_000L // tras un salto de la barra, la línea no empieza en 0
        for (i in 0 until 24_000) live.sample((sin(2 * PI * 100 * i / 48_000) * .5f).toFloat(), start + i)
        for (at in 4_800L until 24_000L step 1_920L) assertTrue(live.peak(start + at, 6 * 512) < .1f)
    }

    @Test fun savedAnalysisKeepsItsValues() {
        // El DJ guarda estos golpes con el análisis: el arranque suave es solo de la carátula.
        val plain = mutableListOf<Float>()
        val detector = DesktopBeat.Detector(plain::add)
        repeat(4_096) { detector.sample((sin(2 * PI * 100 * it / 48_000) * .5f).toFloat()) }
        assertEquals(1f, plain.first { it > 0f }, 0f)
    }

    @Test fun readerIsClosedWhenFfmpegFailsToStart() {
        val dir = Files.createTempDirectory("oto-beat-leak").toFile()
        val src = File(dir, "src").apply { writeBytes(ByteArray(128)) }
        AudioServer(src, 1_000_000).use { server ->
            val stream = StreamedAudio.open(File(dir, "audio.webm"), AudioAddress(server.url(), emptyMap()), 128L, 1_000L)
            try {
                val reader = stream.reader()
                assertEquals(1, stream.readerCount)
                try {
                    DesktopBeat.analyzeWithReader(reader, cancelled = { false }) { throw IOException("sin ffmpeg") }
                    fail("Debía propagar el fallo de arranque de FFmpeg")
                } catch (_: IOException) {
                    // Esperado
                }
                assertEquals("El reader debe cerrarse incluso si FFmpeg falla al arrancar", 0, stream.readerCount)
            } finally {
                stream.closeNow()
                dir.deleteRecursively()
            }
        }
    }
}
