package io.github.iaguito22.oto.desktop

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Entrar pegando la cookie: con una identidad de visitante nueva, y sin que pedirla impida entrar. */
class CookieSessionTest {
    private val cookie = "SAPISID=inventada; SID=x"

    @Test fun aFreshIdentityReplacesTheAnonymousOne() = runBlocking {
        for (pasted in listOf(cookie, "curl 'https://music.youtube.com/' -H 'Cookie: $cookie'", "curl 'https://music.youtube.com/' -H 'cookie: $cookie'", "curl 'https://music.youtube.com/' -b '$cookie'")) {
            val s = cookieSession(pasted, current = { "la de antes" }, fresh = { Result.success("nueva") })
            assertEquals(cookie, s.cookie)
            assertEquals("nueva", s.visitorData)
        }
    }

    @Test fun signingInNeverDependsOnIt() = runBlocking {
        val failures = listOf<suspend () -> Result<String>>(
            { Result.failure(IOException("sin red")) }, { Result.success("") }, { awaitCancellation() },
        )
        for (fresh in failures) assertEquals("la de antes", cookieSession(cookie, { "la de antes" }, waitMs = 50, fresh).visitorData)
        assertEquals("", cookieSession(cookie, { null }, fresh = { Result.failure(IOException()) }).visitorData)
    }

    @Test fun textWithoutASessionAsksForNothing() = runBlocking {
        var asked = false
        assertTrue(runCatching { cookieSession("hola", fresh = { asked = true; Result.success("nueva") }) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(false, asked)
    }
}
