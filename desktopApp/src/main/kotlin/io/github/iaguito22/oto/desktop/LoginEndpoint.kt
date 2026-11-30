package io.github.iaguito22.oto.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.iaguito22.oto.account.Session
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Servidor en 127.0.0.1 que recibe la sesión de YouTube Music desde el navegador.
 *
 * El comando de la consola es un `fetch` JSON desde `https://music.youtube.com`, es decir, entre orígenes:
 * el navegador manda antes un `OPTIONS` (preflight) y solo envía el `POST` si este servidor lo permite
 * con cabeceras CORS. Sin ellas el comando falla en silencio. La extensión no pasa por CORS.
 */
internal class LoginEndpoint(private val token: String, private val onSession: (Session) -> Unit) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/session") { handle(it) }
        start()
    }
    val port: Int = server.address.port

    private fun handle(ex: HttpExchange) {
        try {
            val cors = ex.requestHeaders.getFirst("Origin") == ORIGIN
            if (cors) corsHeaders(ex)
            if (ex.requestMethod == "OPTIONS" && cors) return reply(ex, 204)
            val ok = ex.requestMethod == "POST" && ex.requestURI.query?.contains("token=$token") == true
            if (!ok) return reply(ex, 403)
            val body = JSONObject(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            val cookie = body.getString("cookie")
            val visitor = body.getString("v")
            if ("SAPISID" !in cookie || visitor.isEmpty()) return reply(ex, 422)
            val session = Session(
                cookie = cookie,
                visitorData = visitor,
                dataSyncId = body.optString("d").substringBefore("||"),
                authUser = body.optString("u", "0"),
            )
            reply(ex, 200)
            close()
            onSession(session)
        } catch (e: Exception) {
            reply(ex, 400)
        }
    }

    /** Cabeceras CORS solo para music.youtube.com; el token sigue siendo lo que autentica. */
    private fun corsHeaders(ex: HttpExchange) {
        ex.responseHeaders.add("Access-Control-Allow-Origin", ORIGIN)
        ex.responseHeaders.add("Vary", "Origin")
        if (ex.requestMethod == "OPTIONS") {
            ex.responseHeaders.add("Access-Control-Allow-Methods", "POST")
            ex.responseHeaders.add("Access-Control-Allow-Headers", "content-type")
            ex.responseHeaders.add("Access-Control-Allow-Private-Network", "true")
            ex.responseHeaders.add("Access-Control-Max-Age", "600")
        }
    }

    private fun reply(ex: HttpExchange, code: Int) {
        runCatching { ex.sendResponseHeaders(code, -1) }
        ex.close()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) server.stop(0)
    }

    private companion object {
        const val ORIGIN = "https://music.youtube.com"
    }
}

/**
 * Comando para la consola (F12) de music.youtube.com. Avisa con `alert` tanto si conecta como si no:
 * sin el `.catch`, un fallo de red o de CORS solo se vería en la consola.
 */
internal fun loginConsoleSnippet(port: Int, token: String): String =
    """fetch("http://127.0.0.1:$port/session?token=$token",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify({cookie:document.cookie,v:window.yt?.config_?.VISITOR_DATA||"",d:window.yt?.config_?.DATASYNC_ID||"",u:String(window.yt?.config_?.SESSION_INDEX||0)})}).then(r=>alert(r.ok?"¡Sesión conectada con Oto!":"Error: "+r.status)).catch(e=>alert("No se pudo conectar con Oto: "+e));"""
