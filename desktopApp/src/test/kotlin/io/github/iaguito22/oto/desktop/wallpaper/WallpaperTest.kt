package io.github.iaguito22.oto.desktop.wallpaper

import androidx.compose.ui.graphics.toComposeImageBitmap
import io.github.iaguito22.oto.desktop.playback.AudioTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

class WallpaperTest {
    @Test fun ajustesPorDefectoSonLosElegidos() {
        val p = WallpaperSettings()
        assertEquals("anillo", p.estilo); assertEquals(false, p.particulas); assertEquals(120, p.fps); assertEquals(.85f, p.aro); assertEquals("actual", p.fondo)
        assertEquals(0f, p.oscurecer); assertEquals(.5f, p.sombra); assertEquals("caratula", p.dentro)
    }

    @Test fun ajustesSeGuardanYSeLeen() {
        val p = WallpaperSettings(estilo = "onda", aro = 1.3f, letraPos = "izquierda", fps = 30)
        assertEquals(p, WallpaperSettings.decode(WallpaperSettings.encode(p)))
        // claves desconocidas o que faltan no rompen nada
        assertEquals(WallpaperSettings(tam = .14f), WallpaperSettings.decode("""{"tam":0.14,"algoNuevo":true}"""))
        assertEquals(WallpaperSettings(), WallpaperSettings.decode("esto no es json"))
        assertEquals(WallpaperSettings(), WallpaperSettings.decode(null))
    }

    @Test fun loGuardadoSePoneAlDiaUnaVez() {
        val viejo = WallpaperSettings(estilo = "malla", particulas = true, fps = 60, tam = .14f)
        val v1 = migrateSettings(viejo, 1)
        assertEquals("anillo", v1.estilo); assertEquals(false, v1.particulas); assertEquals(120, v1.fps); assertEquals(.14f, v1.tam)
        // desde v2 solo cambia los fps; lo elegido a propósito (24 o sin límite) se respeta
        assertEquals(WallpaperSettings(estilo = "malla", particulas = true, fps = 120), migrateSettings(WallpaperSettings(estilo = "malla", particulas = true, fps = 30), 2))
        assertEquals(24, migrateSettings(WallpaperSettings(fps = 24), 2).fps)
        assertEquals(viejo, migrateSettings(viejo, 3))
    }

    /** La ventana se cierra solo tras un minuto tapada sin parar, y vuelve en cuanto se destapa. */
    @Test fun seCierraTrasUnRatoTapado() {
        val s = CoveredSleep(60_000L)
        assertFalse(s.update(false, 5_000L))
        assertFalse(s.update(true, 10_000L)); assertFalse(s.update(true, 69_999L))
        assertTrue(s.update(true, 70_000L)); assertTrue(s.update(true, 500_000L))
        assertFalse(s.update(false, 500_400L))
        // destaparlo un momento vuelve a empezar la cuenta
        assertFalse(s.update(true, 501_000L)); assertFalse(s.update(true, 560_999L)); assertFalse(s.update(false, 561_000L))
        assertFalse(s.update(true, 562_000L)); assertFalse(s.update(true, 621_999L)); assertTrue(s.update(true, 622_000L))
    }

    /** Encendido a mitad de canción (la ventana se reabre), se oye lo que suena y no lo último que se escribió. */
    @Test fun elAudioSigueATiempoAlReabrir() {
        val owner = Any(); var played = 0L; val out = FloatArray(256)
        fun chunk(v: Int) = ByteArray(2000 * 4) { i -> if (i % 2 == 0) (v and 255).toByte() else (v shr 8).toByte() }
        try {
            AudioTap.active = false; AudioTap.attach(owner) { played }
            chunk(0).let { AudioTap.write(owner, it, it.size) }                 // con la ventana cerrada
            AudioTap.active = true
            for (v in listOf(16_000, -16_000)) chunk(v).let { AudioTap.write(owner, it, it.size) }
            played = 3500; assertTrue(AudioTap.read(out)); assertTrue(out.all { it > .45f })
            played = 5900; assertTrue(AudioTap.read(out)); assertTrue(out.all { it < -.45f })
        } finally { AudioTap.active = false; AudioTap.detach(owner) }
    }

    @Test fun estilosRapidos() {
        val club = WallpaperSettings.presets.getValue("Club")(WallpaperSettings())
        assertTrue(club.laseres); assertEquals("electronica", club.estiloLetra)
        assertEquals(WallpaperSettings(), WallpaperSettings.presets.getValue("Por defecto")(club))
    }

    /** La letra solo puede ir en zonas que no tocan el círculo prohibido, en cualquier posición y estilo. */
    @Test fun zonasDeLetraNuncaTocanElVisualizador() {
        for (estilo in EXT.keys) for (pos in listOf("tl", "tc", "tr", "ml", "mc", "mr", "bl", "bc", "br")) for (tam in listOf(.06f, .11f, .2f)) {
            val g = geometry(1920f, 1080f, 1f, WallpaperSettings(estilo = estilo, pos = pos, tam = tam))
            for (z in g.zones) {
                val nx = g.cx.coerceIn(z.x0, z.x1); val ny = g.cy.coerceIn(z.y0, z.y1)
                assertTrue("$estilo $pos $tam ${z.id}", hypot(nx - g.cx, ny - g.cy) >= g.ex - .5f)
                assertTrue(z.y1 <= g.barsTop)
            }
        }
    }

    @Test fun espectroVeLosGravesYLosAgudosDondeTocan() {
        val s = Spectrum()
        fun tone(hz: Double) { for (i in s.samples.indices) s.samples[i] = (.5 * sin(2 * PI * hz * i / 48_000)).toFloat() }
        tone(60.0); repeat(20) { s.update(true, 1 / 60f, .5f) }
        val bass = (0 until Spectrum.BASS_BANDS).maxOf { s.cur[it] }; val high = (70 until Spectrum.NBAND).maxOf { s.cur[it] }
        assertTrue("graves $bass agudos $high", bass > .5f && high < .1f)
        tone(6000.0); repeat(40) { s.update(true, 1 / 60f, .5f) }
        val bass2 = (0 until Spectrum.BASS_BANDS).maxOf { s.cur[it] }; val high2 = (Spectrum.bandOf(4500.0) until Spectrum.bandOf(8000.0)).maxOf { s.cur[it] }
        assertTrue("graves $bass2 agudos $high2", high2 > .5f && bass2 < .1f)
        repeat(150) { s.update(false, 1 / 60f, .5f) }
        assertTrue(s.cur.all { it < .02f })
    }

    /** Una nota de bajo enciende pocas barras, y dos notas distintas (La1 y Mi2) se ven en sitios distintos. */
    @Test fun unaNotaDeBajoEnciendePocasBarras() {
        fun settle(hz: Double): Spectrum {
            val s = Spectrum()
            for (i in s.samples.indices) s.samples[i] = (.5 * sin(2 * PI * hz * i / 48_000)).toFloat()
            repeat(30) { s.update(true, 1 / 60f, .5f) }
            return s
        }
        val a = settle(55.0); val e = settle(82.4)
        val top = a.cur.max()
        val lit = (0 until Spectrum.bandOf(300.0)).count { a.cur[it] > .5f * top }
        assertTrue("barras encendidas por una nota de 55 Hz: $lit", lit <= 4)
        val pa = a.cur.indices.maxBy { a.cur[it] }; val pe = e.cur.indices.maxBy { e.cur[it] }
        assertTrue("55 Hz en la barra $pa y 82 Hz en la $pe", pe - pa >= 3)
    }

    /** Bajo de 55 Hz con platos (ruido de agudos) [db] dB por debajo: el máximo de graves y de agudos en las barras. */
    private fun bassAndCymbals(db: Double): Pair<Float, Float> {
        val s = Spectrum(); val rnd = java.util.Random(7)
        val noise = DoubleArray(s.samples.size) { rnd.nextGaussian() }
        repeat(3) { for (i in noise.size - 1 downTo 1) noise[i] -= noise[i - 1] }   // ruido con casi todo arriba (platos)
        val bassRms = .4 / Math.sqrt(2.0); val noiseRms = Math.sqrt(noise.sumOf { it * it } / noise.size)
        val k = bassRms * Math.pow(10.0, db / 20.0) / noiseRms
        for (i in s.samples.indices) s.samples[i] = (.4 * sin(2 * PI * 55 * i / 48_000) + k * noise[i]).toFloat()
        repeat(60) { s.update(true, 1 / 60f, .5f) }
        return (0 until Spectrum.BASS_BANDS).maxOf { s.spec[it] } to (Spectrum.bandOf(6000.0) until Spectrum.NBAND).maxOf { s.spec[it] }
    }

    /** El bajo llega arriba aunque haya platos fuertes (antes la inclinación le restaba 23 dB y se quedaba en el 43 %). */
    @Test fun elBajoMandaAunqueHayaPlatos() {
        val (bass, highs) = bassAndCymbals(-10.0)
        assertTrue("graves $bass agudos $highs", bass >= .75f && bass > highs)
    }

    /** Punto muerto (Iago, 24/11): un siseo flojo no enciende los agudos; antes, 40 dB por debajo, seguían al 22 %. */
    @Test fun unSiseoFlojoNoEnciendeLosAgudos() {
        val (bass, highs) = bassAndCymbals(-40.0)
        assertTrue("graves $bass agudos $highs", highs < .03f)
    }

    /** Los platos que destacan sí suben, y más cuanto más fuertes. */
    @Test fun losPlatosQueDestacanSiSuben() {
        val loud = bassAndCymbals(-10.0).second; val mid = bassAndCymbals(-20.0).second
        assertTrue("agudos a −10 dB $loud, a −20 dB $mid", loud >= .35f && mid >= .15f && loud > mid)
    }

    /** Carátula blanca o gris (Iago, 24/11): el color de acento es gris, no un tono al azar que va cambiando. */
    @Test fun conCaratulaGrisLosColoresSonGrises() {
        val img = androidx.compose.ui.graphics.ImageBitmap(4, 4)
        val sc = WallpaperScene().apply { audio = Spectrum(); p = WallpaperSettings(colores = "caratula"); playing = true }
        sc.setCover(img, CoverColors(0f, 0f, 0f, grey = true))
        sc.ensureGeometry(1280f, 720f, 1f)
        repeat(240) { sc.step(1 / 60f) }
        assertTrue("saturación ${sc.sat}", sc.sat < .02f)
        assertTrue(sc.greyCover)
        // con una carátula de color, vuelve el color
        sc.setCover(androidx.compose.ui.graphics.ImageBitmap(4, 4), CoverColors(.6f, .7f, .8f, grey = false))
        repeat(240) { sc.step(1 / 60f) }
        assertTrue("saturación ${sc.sat}", sc.sat > .3f); assertFalse(sc.greyCover)
    }

    @Test fun elBomboSeDetectaEnVivo() {
        val s = Spectrum(); var maxKick = 0f
        for (f in 0 until 240) {
            val hit = f % 30 < 4   // un golpe de bombo cada medio segundo
            for (i in s.samples.indices) s.samples[i] = if (hit) (.8 * sin(2 * PI * 55 * i / 48_000)).toFloat() else (.02 * sin(2 * PI * 440 * i / 48_000)).toFloat()
            s.update(true, 1 / 60f, .5f)
            if (f > 60 && hit) maxKick = maxOf(maxKick, s.kick)
        }
        assertTrue("bombo $maxKick", maxKick > .6f)
    }

    @Test fun coverColorsMuestreaEnSkiaConResultadosEquivalentes() {
        fun makeCover(w: Int, h: Int, grey: Boolean = false): androidx.compose.ui.graphics.ImageBitmap =
            org.jetbrains.skia.Surface.makeRasterN32Premul(w, h).use { surface ->
                val c = surface.canvas
                org.jetbrains.skia.Paint().use { paint ->
                    if (grey) {
                        paint.color = 0xFF707070.toInt()
                        c.drawRect(org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), paint)
                    } else {
                        val side = minOf(w, h)
                        val ox = (w - side) / 2f
                        val oy = (h - side) / 2f
                        paint.color = 0xFF00AA00.toInt()
                        c.drawRect(org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), paint)
                        paint.color = 0xFF3366CC.toInt()
                        c.drawRect(org.jetbrains.skia.Rect.makeXYWH(ox, oy, side.toFloat(), side.toFloat()), paint)
                        paint.color = 0xFFEE5533.toInt()
                        c.drawCircle(w * 0.5f, h * 0.5f, side * 0.35f, paint)
                        paint.color = 0xFF22CC88.toInt()
                        c.drawCircle(ox + side * 0.25f, oy + side * 0.75f, side * 0.2f, paint)
                    }
                }
                surface.makeImageSnapshot().use { it.toComposeImageBitmap() }
            }
        val c544 = requireNotNull(coverColors(makeCover(544, 544)))
        val c1080 = requireNotNull(coverColors(makeCover(1080, 1080)))
        val cWide = requireNotNull(coverColors(makeCover(1280, 720)))
        assertFalse(c544.grey); assertFalse(c1080.grey); assertFalse(cWide.grey)
        assertEquals(c544.h1, c1080.h1, 0.05f)
        assertEquals(c544.h2, c1080.h2, 0.05f)
        assertEquals(c544.s, c1080.s, 0.08f)
        assertEquals(c544.h1, cWide.h1, 0.05f)
        assertTrue(requireNotNull(coverColors(makeCover(544, 544, grey = true))).grey)
        assertTrue(requireNotNull(coverColors(makeCover(4, 4, grey = true))).grey)
    }

    @Test fun loadWallpaperImageReutilizaCacheDeArtworkLoaderYRespaldaArchivoLocal() = kotlinx.coroutines.runBlocking {
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScLttAAAAABJRU5ErkJggg==")
        server.createContext("/wallpaper-cover") { exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(200, png.size.toLong())
            exchange.responseBody.use { it.write(png) }
        }
        server.start()
        val tmpFile = java.io.File.createTempFile("oto-wp-", ".png").apply { writeBytes(png); deleteOnExit() }
        try {
            val url = "http://127.0.0.1:${server.address.port}/wallpaper-cover=w544-h544"
            val fromUi = io.github.iaguito22.oto.desktop.ui.ArtworkLoader.load(url, 544).first
            val fromWallpaper = loadWallpaperImage(url, 544)
            assertEquals("no descarga dos veces", 1, requests.get())
            assertTrue(fromUi != null && fromUi === fromWallpaper)
            assertTrue(loadWallpaperImage(tmpFile.toURI().toString(), 544) != null)
        } finally {
            server.stop(0)
            tmpFile.delete()
        }
    }

    @Test fun laTomaDeAudioDaLoQueEstaSonandoNoLoQueSeAcabaDeEscribir() {
        val owner = Any(); var played = 0L
        AudioTap.active = true
        try {
            AudioTap.attach(owner) { played }
            // 4000 fotogramas estéreo: los 2000 primeros valen +0,5 y los siguientes −0,5
            val pcm = ByteArray(4000 * 4)
            for (f in 0 until 4000) { val v = (if (f < 2000) 16384 else -16384).toShort().toInt()
                for (c in 0..1) { pcm[f * 4 + c * 2] = (v and 255).toByte(); pcm[f * 4 + c * 2 + 1] = (v shr 8).toByte() } }
            AudioTap.write(owner, pcm, pcm.size)
            val out = FloatArray(512)
            played = 1500; assertTrue(AudioTap.read(out)); assertTrue(out.all { it > .45f })      // aún suena la primera mitad
            played = 3900; assertTrue(AudioTap.read(out)); assertTrue(out.all { it < -.45f })     // ya la segunda
            AudioTap.detach(owner); assertFalse(AudioTap.read(out))
            AudioTap.active = false; AudioTap.attach(owner) { played }; AudioTap.write(owner, pcm, pcm.size)
            played = 1500; AudioTap.read(out); assertTrue("apagado no copia nada", out.all { it == 0f })
        } finally { AudioTap.active = false; AudioTap.detach(owner) }
    }
}
