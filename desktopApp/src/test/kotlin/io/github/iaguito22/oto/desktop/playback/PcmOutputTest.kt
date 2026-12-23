package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.desktop.isWindowsDesktop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** La música no se corta aunque Java se pare entera (22/12: cortes de 24 a 157 ms en la 2.4.1). */
class PcmOutputTest {
    private val ms = PCM_BYTES_PER_MS
    private val size = 4_000 * ms

    /** Un dispositivo que suena solo: por dónde va a los [at] ms. */
    private fun play(at: Int) = (at * ms) % size
    private fun nanos(at: Int) = at * 1_000_000L

    private fun RingClock.fillTo(leadMs: Int) { while (pending < leadMs * ms) wrote(10 * ms) }

    @Test
    fun whatIsAheadCoversTheWorstPauseWithRoom() {
        // Lo peor visto: 241 ms de limpieza de memoria y 796 ms sin turno con el PC lleno.
        for (pause in listOf(241, 796, 1_400)) {
            val c = RingClock(size, 20 * ms)
            c.fillTo(PcmOutput.LEAD_MS); c.started(0L)
            var now = 0
            repeat(20) {
                now += pause
                c.advance(play(now), nanos(now))
                assertEquals("pausa de $pause ms", 0, c.underruns)
                assertEquals((now * ms).toLong(), c.heardBytes)
                c.fillTo(PcmOutput.LEAD_MS)
            }
        }
    }

    @Test
    fun theOldLeadDidNotCoverThem() {
        val c = RingClock(size, 20 * ms)
        c.fillTo(PcmOutput.SHORT_LEAD_MS); c.started(0L)
        c.advance(play(241), nanos(241))
        assertEquals(1, c.underruns)
    }

    @Test
    fun afterRunningDryItGoesOnAheadOfTheDeviceWithoutLosingItsPlace() {
        for (pause in listOf(1_700, 3_900, 4_100, 9_300)) {
            val c = RingClock(size, 20 * ms)
            c.fillTo(1_500); c.started(0L)
            c.advance(play(pause), nanos(pause))
            assertEquals("$pause ms", 1, c.underruns)
            assertEquals("solo ha sonado lo escrito ($pause ms)", 1_500L * ms, c.heardBytes)
            val (from, stale) = c.takeStale()
            assertTrue("se calla todo lo ya oído ($pause ms)", stale == minOf(size, pause * ms))
            assertEquals(play(pause), (from + stale) % size)
            c.recover(play(pause + 15))
            assertEquals(play(pause + 35), c.writeAt)
            c.wrote(100 * ms)
            // El silencio de guarda no cuenta como canción.
            c.advance(play(pause + 35), nanos(pause + 35))
            assertEquals(1_500L * ms, c.heardBytes)
            c.advance(play(pause + 85), nanos(pause + 85))
            assertEquals(1_550L * ms, c.heardBytes)
            assertEquals(1, c.underruns)
        }
    }

    @Test
    fun volumeInHundredthsOfDb() {
        assertEquals(0, DirectSoundOutput.hundredthsOfDb(1f))
        assertEquals(-602, DirectSoundOutput.hundredthsOfDb(.5f))
        assertEquals(-10_000, DirectSoundOutput.hundredthsOfDb(0f))
    }

    @Test
    fun preStartWritesAreBoundedToBufferSize() {
        assertEquals(100, DirectSoundOutput.preStartWriteBytes(pending = 0, requested = 100, size = 1_000))
        assertEquals(50, DirectSoundOutput.preStartWriteBytes(pending = 950, requested = 100, size = 1_000))
        assertEquals(0, DirectSoundOutput.preStartWriteBytes(pending = 1_000, requested = 100, size = 1_000))
        assertEquals(0, DirectSoundOutput.preStartWriteBytes(pending = 1_200, requested = 100, size = 1_000))
    }

    /** Con el dispositivo de verdad y en silencio: suena a su ritmo, aguanta un parón y se cierra desde otro hilo. */
    @Test
    fun theRealDeviceKeepsPlayingWhileNobodyWrites() {
        assumeTrue(isWindowsDesktop && System.getenv("OTO_AUDIO_INTEGRATION") == "1")
        val out = DirectSoundOutput.open()
        try {
            out.setVolume(0f)
            val block = ByteArray(20 * ms)
            repeat(10) { out.write(block, 0, block.size) }
            out.start()
            while (out.pendingMs < PcmOutput.LEAD_MS - 60) out.write(block, 0, block.size)
            val before = out.heardFrames
            Thread.sleep(1_000)
            val moved = (out.heardFrames - before) / 48
            assertTrue("en 1 s sonaron $moved ms", moved in 950L..1_150L)
            assertEquals(0, out.underruns)
            assertTrue("quedan ${out.pendingMs} ms", out.pendingMs in 250L..600L)
            out.shortLead = true
            repeat(20) { out.write(block, 0, block.size) }
            assertTrue("con poco por delante: ${out.pendingMs} ms", out.pendingMs <= PcmOutput.SHORT_LEAD_MS)
            val writer = Thread { repeat(500) { out.write(block, 0, block.size) } }.apply { start() }
            Thread.sleep(200)
            out.close()
            writer.join(1_000)
            assertTrue("al cerrar, quien escribía sale", !writer.isAlive)
        } finally { out.close() }
    }
}
