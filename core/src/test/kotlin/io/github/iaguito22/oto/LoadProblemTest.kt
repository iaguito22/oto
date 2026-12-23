package io.github.iaguito22.oto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Qué se le cuenta a quien usa Oto cuando algo no carga. */
class LoadProblemTest {
    @Test fun sinRedSeDiceIgualVengaComoVenga() {
        for (e in listOf(ConnectException("Failed to connect to /127.0.0.1:9"), UnknownHostException("music.youtube.com"), SocketTimeoutException("timeout"),
            IllegalStateException("No se pudo resolver", IOException("unexpected end of stream")), java.nio.channels.UnresolvedAddressException()))
            assertEquals(e.toString(), LoadProblem.Offline, LoadProblem.of(e))
    }

    @Test fun siContestaraMalNoEsFaltaDeRed() {
        assertEquals(LoadProblem.Rejected, LoadProblem.of(IllegalStateException("HTTP 403")))
        assertEquals(LoadProblem.Rejected, LoadProblem.of(NullPointerException()))
        assertFalse(LoadProblem.isOffline(java.nio.file.AccessDeniedException("C:/x")))
    }

    @Test fun loYaExplicadoSeRespetaAunqueVayaDentroDeOtro() {
        val p = LoadProblem.of(RuntimeException("x", ExplainedException("YouTube no encuentra esa lista (¿es privada?)")))
        assertEquals("YouTube no encuentra esa lista (¿es privada?)", p.text)
        assertFalse(p.retry)
        assertTrue(LoadProblem.of(ExplainedException("Spotify no responde", retry = true, cause = IOException())).retry)
    }

    @Test fun elRegistroNoLlevaDireccionesEnteras() {
        val line = LoadProblem.cause(IllegalStateException("fallo", IOException("Request timeout [url=https://rr1.googlevideo.com/videoplayback?ip=1.2.3.4&sig=abc, request_timeout=8000 ms]")))
        assertTrue(line, "googlevideo.com" in line && "8000 ms" in line)
        for (secret in listOf("1.2.3.4", "abc", "videoplayback")) assertFalse(line, secret in line)
    }
}
