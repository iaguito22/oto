package io.github.iaguito22.oto.desktop

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Las llamadas a Windows de verdad: una estructura mal declarada leería basura sin dar ningún error. */
class RamSaverNativeTest {
    @Test fun readsAndTrimsTheResidentMemoryOfThisProcess() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val touched = ByteArray(80 shl 20) { 1 }
        val before = checkNotNull(RamSaver.residentMb())
        assertTrue("residente $before MB", before in 80..8_192)
        RamSaver.emptyWorkingSet()
        val after = checkNotNull(RamSaver.residentMb())
        assertTrue("de $before a $after MB", after < before - 60)
        // Lo recortado sigue ahí: se vuelve a cargar al leerlo.
        assertTrue(touched.all { it == 1.toByte() })
    }

    @Test fun readsHowLongTheUserHasBeenIdle() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        assertTrue(RamSaver.inputIdleMs() in 0..0xFFFFFFFFL)
    }
}
