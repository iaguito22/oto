package io.github.iaguito22.oto.report

import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class BugReportTest {

    @Test
    fun scrubHidesSecretsButKeepsWhatHelps() {
        val log = """
            12-20 00:10:01 I PlaybackService: Abriendo dQw4w9WgXcQ
            12-20 00:10:02 D Http: Cookie: SAPISID=abc123; __Secure-3PSID=zzz
            12-20 00:10:02 D Http: authorization: SAPISIDHASH 1234_abcdef
            12-20 00:10:03 W Net: GET https://rr3---sn-h5q7.googlevideo.com/videoplayback?expire=1&ip=83.45.1.2&sig=XYZ falló
            12-20 00:10:04 I Account: sesión de pepe.garcia@gmail.com
            12-20 00:10:05 I Link: conectado a 192.168.1.40:8765
            12-20 00:10:06 I Report: token ghu_16C7e42F292c6912E7710c838347Ae178B4a
            12-20 00:10:07 I Yt: visitorData CgtBQnlGV0E0TXl1VSiOqoS7BjIKCgJFUxIEGgAgOQ%3D%3DCgtBQnlGV0E0
        """.trimIndent()
        val clean = LogScrub.clean(log)
        listOf("abc123", "zzz", "SAPISIDHASH 1234", "83.45.1.2", "sig=XYZ", "pepe.garcia", "192.168.1.40", "ghu_16C7", "CgtBQnlGV0E0TXl1VSiOqoS7")
            .forEach { assertFalse("se coló «$it» en:\n$clean", it in clean) }
        assertTrue("Abriendo dQw4w9WgXcQ" in clean)
        assertTrue("https://rr3---sn-h5q7.googlevideo.com/videoplayback?…" in clean)
        assertTrue("falló" in clean)
    }

    @Test
    fun titleIsTheFirstLineAndShort() {
        assertEquals("Reporte: No suena nada", BugReport.title("\n  No suena nada  \nal tocar play"))
        assertEquals(9 + 72, BugReport.title("a".repeat(200)).length)
        assertEquals("Reporte: sin descripción", BugReport.title("   "))
    }

    @Test
    fun bodyKeepsTheLastLogLinesWhenItDoesNotFit() {
        val logs = (1..20_000).joinToString("\n") { "línea $it" }
        val body = BugReport.body("Se para la música", listOf("Oto 2.3.1", "Android 15"), logs)
        assertTrue(body.length <= BugReport.MAX_BODY)
        assertTrue(body.startsWith("Se para la música"))
        assertTrue("Oto 2.3.1 · Android 15" in body)
        assertTrue("línea 20000\n" in body)
        assertFalse("línea 1\n" in body)
    }

    @Test
    fun bodyWithoutLogsHasNoLogSection() {
        val body = BugReport.body("Hola", listOf("Oto"), null)
        assertFalse("Registros" in body)
    }

    @Test
    fun devicePollAnswers() {
        assertEquals(GitHubReporter.Poll.Done("ghu_x"), GitHubReporter.parsePoll(JSONObject().put("access_token", "ghu_x"), 5))
        assertEquals(GitHubReporter.Poll.Pending, GitHubReporter.parsePoll(JSONObject().put("error", "authorization_pending"), 5))
        assertEquals(GitHubReporter.Poll.SlowDown(10), GitHubReporter.parsePoll(JSONObject().put("error", "slow_down").put("interval", 10), 5))
        assertTrue(GitHubReporter.parsePoll(JSONObject().put("error", "expired_token"), 5) is GitHubReporter.Poll.Failed)
    }

    @Test
    fun personalFoldersNeverShowTheUserName() {
        // Los issues #8–#11 salieron con la ruta de un programa que Oto solo copia al registro.
        val clean = LogScrub.clean(
            """falló: C:\Users\pepe\Documents\x.jar, C:/Users/pepe/a, C:\\Users\\pepe\\b, C:\Users\Pepe Luis\c, /home/pepe/.local, C:\Users\pepe""" + "\n/Users/pepe/d",
        )
        assertFalse(clean, clean.contains("pepe", ignoreCase = true))
        assertTrue(clean, "[carpeta personal]\\Documents\\x.jar" in clean)
        assertEquals("https://ejemplo.com/home/algo", LogScrub.clean("https://ejemplo.com/home/algo"))
    }

    @Test
    fun whatThePersonTellsStaysAsWritten() {
        val told = """
            Con Oto 2.4.1.0 (antes 2.3.1) en Windows 10.0.26200 y el driver 32.0.15.6094, a las 00:50:12 se corta.
            Pasa en https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=OLAK5uy_kX1aB2cD3eF4gH5iJ6kL7mN8oP9qR0sT1&t=43 y en https://youtu.be/dQw4w9WgXcQ?t=12.
            La cookie de sesión caduca y me pide la contraseña otra vez; el token no sé qué es. Dura 3:45 y va al 100 %.
            El canal es youtube.com/@Artista.Oficial y el archivo D:\\Música\\tema 01.mp3
        """.trimIndent()
        assertEquals(told, LogScrub.cleanText(told))
    }

    @Test
    fun whatThePersonPastesIsCleanedInTitleAndBody() {
        val text = "No entra pepe@ejemplo.com desde 83.45.1.2 con C:\\Users\\pepe\\Music\\a.mp3\n" +
            "Cookie: SAPISID=abc123; HSID=zzz\ncontraseña: hunter2, y luego se cierra\ntoken=ghu_16C7e42F292c6912E7710c838347Ae178B4a\n" +
            "github_pat_11ABCDEFG0123456789_abc\nhttps://ejemplo.com/a?firma=XYZ&ip=1 y https://youtu.be/dQw4w9WgXcQ?si=QuienComparte&t=3\n" +
            "CgtBQnlGV0E0TXl1VSiOqoS7BjIKCgJFUxIEGgAgOQCgtBQnlGV0E0"
        val draft = BugReport.draft(text, listOf("Oto 2.4.1"), null)
        val all = draft.title + "\n" + draft.body
        listOf("pepe", "83.45.1.2", "abc123", "zzz", "hunter2", "ghu_16C7", "github_pat_11", "firma", "QuienComparte", "CgtBQnlGV0E0")
            .forEach { assertFalse("se coló «$it» en:\n$all", it in all) }
        assertTrue(all, "y luego se cierra" in all)
        assertTrue(all, "https://youtu.be/dQw4w9WgXcQ?t=3" in all)
        assertEquals("Reporte: No entra [correo] desde [ip] con [carpeta personal]\\Music\\a.mp3", draft.title)
    }
}
