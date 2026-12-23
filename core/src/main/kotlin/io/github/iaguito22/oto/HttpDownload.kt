package io.github.iaguito22.oto

import java.net.HttpURLConnection
import java.net.URL

private const val MAX_REDIRECTS = 6

/** Abre la descarga de [what], siguiendo las redirecciones también cuando cambian de servidor. Quien llama la desconecta. */
fun openDownload(url: String, what: String): HttpURLConnection {
    var current = url
    repeat(MAX_REDIRECTS) {
        val conn = (URL(current).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "Oto/3.0")
        }
        try {
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                check(!loc.isNullOrBlank()) { "Redirección sin destino ($code)" }
                current = URL(URL(current), loc).toString()
            } else {
                check(code in 200..299) { "Error HTTP $code al descargar $what" }
                return conn
            }
        } catch (t: Throwable) {
            conn.disconnect()
            throw t
        }
    }
    error("Demasiadas redirecciones al descargar $what")
}
