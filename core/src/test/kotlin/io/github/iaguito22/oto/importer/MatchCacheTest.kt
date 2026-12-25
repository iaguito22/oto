package io.github.iaguito22.oto.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Normalizer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class MatchCacheTest {
    @Test
    fun `al superar el tope no vacia la cache entera y conserva las claves recientes`() {
        val memo = BoundedMemo(maxEntries = 100)
        val computes = AtomicInteger(0)

        for (i in 0 until 120) {
            val v = memo.getOrPut("k$i") {
                computes.incrementAndGet()
                "v$i"
            }
            assertEquals("v$i", v)
        }
        assertEquals(120, computes.get())
        assertTrue("El tamaño (${memo.size}) no debe exceder maxEntries (${memo.maxEntries})", memo.size <= memo.maxEntries)

        // Las últimas 70 claves (50..119) siguen calientes sin vaciado total.
        for (i in 50 until 120) {
            val v = memo.getOrPut("k$i") {
                computes.incrementAndGet()
                "v$i"
            }
            assertEquals("v$i", v)
        }
        assertEquals("Las claves recientes deben acertar sin recalcular", 120, computes.get())

        // Las más antiguas (0..49) ya fueron desalojadas en la rotación.
        assertFalse(memo.containsKey("k0"))
    }

    @Test
    fun `las claves calientes de la generacion anterior se promueven y sobreviven`() {
        val memo = BoundedMemo(maxEntries = 20) // half = 10
        val computes = AtomicInteger(0)

        // Llena current (0..9) y fuerza rotación con 10..14 -> previous=[0..9], current=[10..14].
        for (i in 0 until 15) {
            memo.getOrPut("k$i") { computes.incrementAndGet(); "v$i" }
        }
        assertEquals(15, computes.get())

        // Tocar k0 la promueve a current sin recalcular.
        assertEquals("v0", memo.getOrPut("k0") { computes.incrementAndGet(); "v0" })
        assertEquals(15, computes.get())

        // Insertar 15..19 completa current (total 10: 10..14, k0, 15..18) y rota al insertar 19.
        for (i in 15 until 20) {
            memo.getOrPut("k$i") { computes.incrementAndGet(); "v$i" }
        }
        assertTrue("k0 debe sobrevivir porque se promovió antes de rotar", memo.containsKey("k0"))
        assertEquals("v0", memo.getOrPut("k0") { computes.incrementAndGet(); "v0" })
        assertEquals(20, computes.get())
        assertTrue(memo.size <= memo.maxEntries)
    }

    @Test
    fun `songKey y norm producen exactamente los mismos resultados con mas de 10000 claves unicas`() {
        val marks = Regex("\\p{Mn}+")
        val nonWord = Regex("[^\\p{L}\\p{N}]+")
        val videoTags = Regex("""\s*[(\[][^)\]]*\b(official|oficial|video|vídeo|audio|lyrics?|letra|visuali[sz]er|mv)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)

        fun refNorm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(marks, "")
            .replace("&", " and ")
            .replace(nonWord, " ")
            .trim()

        fun refSongKey(title: String, artist: String): String {
            val a = refNorm(artist.substringBefore(',').substringBefore(" & "))
            var t = title.replace(videoTags, "")
            val dash = t.indexOf(" - ")
            if (dash > 0 && refNorm(t.substring(0, dash)).let { it.isNotEmpty() && (a.contains(it) || it.contains(a)) }) t = t.substring(dash + 3)
            return refNorm(t) + "|" + a
        }

        val count = 15_000
        for (i in 0 until count) {
            val title = if (i % 3 == 0) "Artista $i - Canción número $i (Official Video)" else "Canción número $i (feat. Invitado ${i % 50})"
            val artist = "Artista $i, Colaborador ${i % 20}"
            assertEquals(refNorm(title), Matcher.norm(title))
            assertEquals(refSongKey(title, artist), songKey(title, artist))
        }
        // Segunda pasada para confirmar que siguen dando exactamente el mismo resultado.
        for (i in 0 until 200) {
            val title = if (i % 3 == 0) "Artista $i - Canción número $i (Official Video)" else "Canción número $i (feat. Invitado ${i % 50})"
            val artist = "Artista $i, Colaborador ${i % 20}"
            assertEquals(refSongKey(title, artist), songKey(title, artist))
        }
    }

    @Test
    fun `acceso concurrente sin excepciones y con techo acotado`() {
        val memo = BoundedMemo(maxEntries = 1_000)
        val threads = 8
        val perThread = 1_500
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val failure = AtomicReference<Throwable?>(null)

        try {
            repeat(threads) { t ->
                pool.submit {
                    try {
                        start.await()
                        for (i in 0 until perThread) {
                            val key = "k${(t * 31 + i) % 1_200}"
                            val value = memo.getOrPut(key) { "v:$key" }
                            assertEquals("v:$key", value)
                        }
                    } catch (e: Throwable) {
                        failure.compareAndSet(null, e)
                    } finally {
                        done.countDown()
                    }
                }
            }
            start.countDown()
            assertTrue("Timeout esperando hilos concurrentes", done.await(15, TimeUnit.SECONDS))
            failure.get()?.let { throw it }
            // Con 8 hilos concurrentes puede superarse brevemente el límite en unas pocas entradas.
            assertTrue("Tamaño descontrolado: ${memo.size}", memo.size <= memo.maxEntries + threads * 2)
        } finally {
            pool.shutdownNow()
        }
    }
}
