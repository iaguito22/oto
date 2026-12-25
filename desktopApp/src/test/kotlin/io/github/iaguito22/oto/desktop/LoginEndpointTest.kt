package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.account.Session
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.CopyOnWriteArrayList

/** El comando de la consola de music.youtube.com habla con este servidor como un `fetch` entre orígenes. */
class LoginEndpointTest {
    private val received = CopyOnWriteArrayList<Session>()
    private val endpoint = LoginEndpoint("secreto") { received += it }
    private val http = HttpClient.newHttpClient()
    private val origin = "https://music.youtube.com"
    private val body = """{"cookie":"SAPISID=abc; X=1","v":"visitor","d":"sync||1","u":"0"}"""

    @After fun stop() = endpoint.close()

    private fun send(
        method: String,
        token: String = "secreto",
        origin: String? = this.origin,
        headers: Map<String, String> = emptyMap(),
        payload: String = body,
    ): HttpResponse<String> {
        val publisher = if (method == "POST") HttpRequest.BodyPublishers.ofString(payload) else HttpRequest.BodyPublishers.noBody()
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:${endpoint.port}/session?token=$token")).method(method, publisher)
        if (method == "POST") builder.header("Content-Type", "application/json")
        origin?.let { builder.header("Origin", it) }
        headers.forEach { (k, v) -> builder.header(k, v) }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun HttpResponse<*>.header(name: String): String? = headers().firstValue(name).orElse(null)

    private val preflight = mapOf("Access-Control-Request-Method" to "POST", "Access-Control-Request-Headers" to "content-type")

    @Test fun preflightIsAnsweredSoTheBrowserSendsTheJsonPost() {
        // El preflight no lleva el token: el navegador lo manda tal cual, sin cuerpo ni credenciales.
        val r = send("OPTIONS", token = "", headers = preflight)
        assertEquals(204, r.statusCode())
        assertEquals(origin, r.header("Access-Control-Allow-Origin"))
        assertEquals("POST", r.header("Access-Control-Allow-Methods"))
        assertEquals("content-type", r.header("Access-Control-Allow-Headers")?.lowercase())
        assertEquals("true", r.header("Access-Control-Allow-Private-Network"))
        assertEquals(0, received.size)
    }

    @Test fun postIsReadableByThePage() {
        val r = send("POST")
        assertEquals(200, r.statusCode())
        assertEquals(origin, r.header("Access-Control-Allow-Origin"))
        // La respuesta sale antes de avisar a la app.
        val until = System.nanoTime() + 10_000_000_000L
        while (received.isEmpty() && System.nanoTime() < until) Thread.sleep(5)
        val session = received.single()
        assertEquals("SAPISID=abc; X=1", session.cookie)
        assertEquals("visitor", session.visitorData)
        assertEquals("sync", session.dataSyncId)
        assertEquals("0", session.authUser)
    }

    @Test fun otherOriginsGetNoCorsHeaders() {
        val pre = send("OPTIONS", origin = "https://example.com", headers = preflight)
        assertEquals(403, pre.statusCode())
        assertNull(pre.header("Access-Control-Allow-Origin"))
        val post = send("POST", origin = "https://example.com")
        assertNull(post.header("Access-Control-Allow-Origin"))
    }

    @Test fun wrongTokenIsStillForbidden() {
        val r = send("POST", token = "otro")
        assertEquals(403, r.statusCode())
        assertEquals(0, received.size)
    }

    @Test fun incompleteSessionIsRejected() {
        val r = send("POST", payload = """{"cookie":"X=1","v":"","d":"","u":"0"}""")
        assertEquals(422, r.statusCode())
        assertEquals(0, received.size)
    }

    @Test fun consoleSnippetWarnsWhenOtoIsUnreachable() {
        val snippet = loginConsoleSnippet(port = 1234, token = "abc")
        assertTrue(snippet.startsWith("fetch(\"http://127.0.0.1:1234/session?token=abc\""))
        assertTrue(".catch(" in snippet)
        assertTrue("No se pudo conectar con Oto" in snippet)
    }
}
