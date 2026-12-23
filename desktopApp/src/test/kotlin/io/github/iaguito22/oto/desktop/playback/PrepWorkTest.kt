package io.github.iaguito22.oto.desktop.playback

import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import io.github.iaguito22.oto.desktop.isWindowsDesktop
import io.github.iaguito22.oto.dj.DjDsp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class PrepWorkTest {
    @Test
    fun noPreparationThreadIsBelowNormal() = runBlocking {
        // Un hilo de prioridad baja sin turno deja a Java, y a la música, esperando a que se pare para limpiar memoria.
        assertEquals(Thread.NORM_PRIORITY, PrepWork.PRIORITY)
        val prep = withContext(PrepWork.dispatcher) { Thread.currentThread() }
        assertTrue(prep.name, prep.name.startsWith("oto-prep-"))
        assertEquals(PrepWork.PRIORITY, prep.priority)

        val before = DjDsp.pool
        val priorityBefore = DjDsp.threadPriority
        try {
            PrepWork.install()
            assertEquals(Thread.NORM_PRIORITY, DjDsp.threadPriority)
            val dsp = DjDsp.pool.value.submit<Pair<String, Int>> { Thread.currentThread().let { it.name to it.priority } }.get()
            assertTrue(dsp.first, dsp.first.startsWith("oto-prep-dsp-"))
            assertEquals(PrepWork.PRIORITY, dsp.second)
        } finally {
            DjDsp.pool = before
            DjDsp.threadPriority = priorityBefore
        }
    }

    /** El Club largo se baja a sí mismo la prioridad, antes de cargar nada. */
    @Test
    fun longBridgeProcessRunsBelowNormal() {
        assumeTrue(isWindowsDesktop)
        val process = ProcessBuilder(
            ProcessHandle.current().info().command().get(), "-cp", System.getProperty("java.class.path"), PrepWorkProbe::class.java.name,
        ).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(30, TimeUnit.SECONDS))
        assertTrue(out, out.contains("prioridad=${PrepWork.BELOW_NORMAL}"))
    }
}

internal object PrepWorkProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        PrepWork.lowerThisProcess()
        println("prioridad=" + Native.load("kernel32", PrepWork.Kernel::class.java).GetPriorityClass(Kernel32.INSTANCE.GetCurrentProcess()))
    }
}
