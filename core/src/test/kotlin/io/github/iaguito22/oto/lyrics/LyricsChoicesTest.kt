package io.github.iaguito22.oto.lyrics

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException

class LyricsChoicesTest {
    private val root = kotlin.io.path.createTempDirectory("letras").toFile()
    private val cache = File(root, "cache").apply { mkdirs() }
    private val data = File(root, "data/letras.json")
    private val q = LyricsQuery("a", "Canción", "Alguien", null, 200_000)
    private var asked = ArrayList<Set<String>>()
    private var answer: (Set<String>) -> LyricsSource.Fetched = { error("no se esperaba ninguna búsqueda") }

    private fun store(choices: File = data, dir: File = cache) =
        LyricsStore(dir, LyricsChoices(choices, File(dir, "desfases.json"))) { _, skip -> asked += skip; answer(skip) }

    private fun synced(source: String, text: String = "hola") =
        Lyrics.Synced(listOf(Line(1000, 2000, listOf(Word(1000, 2000, text, false)))), source)

    @After fun clean() { root.deleteRecursively() }

    // ---- Volver a buscar

    @Test fun plainLyricsAreLookedUpAgainAfterAWeek() = runBlocking {
        val plain = Lyrics.Plain(listOf("hola"), "YouTube Music")
        store().put("a", plain)
        store().refreshPlain(q)
        assertEquals("recién guardada no se busca", 0, asked.size)

        File(cache, "a.json").setLastModified(System.currentTimeMillis() - 8 * 24 * 3600_000L)
        answer = { LyricsSource.Fetched(null, false) }
        val s = store()
        s.refreshPlain(q)
        assertEquals("sin red sigue la que estaba", plain, s.get(q).lyrics)

        answer = { LyricsSource.Fetched(synced("LRCLIB"), true) }
        s.refreshPlain(q)
        assertEquals(synced("LRCLIB"), s.peek("a"))
        assertEquals("queda guardada", synced("LRCLIB"), store().get(q).lyrics)
    }

    @Test fun nothingBetterWaitsAnotherWeek() = runBlocking {
        val plain = Lyrics.Plain(listOf("hola"), "YouTube Music")
        store().put("a", plain)
        File(cache, "a.json").setLastModified(System.currentTimeMillis() - 8 * 24 * 3600_000L)
        answer = { LyricsSource.Fetched(Lyrics.Missing, true) }
        val s = store()
        repeat(3) { s.refreshPlain(q) }
        assertEquals(1, asked.size)
        assertEquals(plain, s.get(q).lyrics)
    }

    @Test fun syncedLyricsAreNeverReplacedOnTheirOwn() = runBlocking {
        store().put("a", synced("LRCLIB"))
        File(cache, "a.json").setLastModified(1_000_000)
        store().refreshPlain(q)
        assertEquals(0, asked.size)
    }

    // El reproductor vuelve a guardar la letra cada vez que suena la canción: no puede contar como recién buscada.
    @Test fun playingASongDoesNotRenewWhatWasSaved() = runBlocking {
        store().put("a", Lyrics.Missing)
        val file = File(cache, "a.json")
        val old = System.currentTimeMillis() - 2 * 24 * 3600_000L
        file.setLastModified(old)
        val s = store()
        s.put("a", s.get(q).lyrics!!)
        assertTrue("«no hay letra» caduca a los 3 días", file.lastModified() < old + 10_000)
    }

    // ---- Esta letra no es

    @Test fun discardingTriesTheOthersAndCanBeUndone() = runBlocking {
        val s = store()
        s.put("a", synced("Apple Music"))
        s.setOffset("a", 900)
        answer = { skip -> LyricsSource.Fetched(if ("netease" in skip) Lyrics.Missing else synced("NetEase", "otra"), true) }
        assertEquals(LyricsStore.Other.Found, s.discard(q, s.peek("a")!!))
        assertEquals(setOf("lyricsplus"), asked.last())
        assertEquals("NetEase", (s.peek("a") as Lyrics.Synced).source)
        assertEquals("el desfase era de la otra letra", 0L, s.offsetMs("a"))

        val again = store()
        assertEquals("sobrevive a cerrar", "NetEase", (again.get(q).lyrics as Lyrics.Synced).source)
        assertEquals(LyricsStore.Other.None, again.discard(q, again.peek("a")!!))
        assertEquals(setOf("lyricsplus", "netease"), asked.last())
        assertEquals(Lyrics.Missing, again.get(q).lyrics)

        answer = { error("la primera está guardada") }
        assertTrue(again.restoreFirst(q))
        assertEquals("Apple Music", (again.peek("a") as Lyrics.Synced).source)
        assertEquals(900L, again.offsetMs("a"))
        assertFalse(again.hasDiscarded("a"))
        assertEquals("Apple Music", (store().get(q).lyrics as Lyrics.Synced).source)
    }

    @Test fun discardingWithoutNetworkChangesNothing() = runBlocking {
        val s = store()
        s.put("a", synced("LRCLIB"))
        s.setOffset("a", -300)
        answer = { LyricsSource.Fetched(null, false) }
        assertEquals(LyricsStore.Other.Failed, s.discard(q, s.peek("a")!!))
        answer = { throw IOException("sin red") }
        assertEquals(LyricsStore.Other.Failed, s.discard(q, s.peek("a")!!))
        assertEquals("LRCLIB", (s.get(q).lyrics as Lyrics.Synced).source)
        assertEquals(-300L, s.offsetMs("a"))
        assertFalse(s.hasDiscarded("a"))
    }

    // ---- Guardado y enlace

    @Test fun offsetsMoveOutOfTheCache() = runBlocking {
        File(cache, "desfases.json").writeText("""{"a":900,"b":-300}""")
        val s = store()
        assertEquals(mapOf("a" to 900L, "b" to -300L), s.offsets.value)
        s.setOffset("a", 1000)
        cache.deleteRecursively()
        assertEquals(mapOf("a" to 1000L, "b" to -300L), store().offsets.value)
    }

    @Test fun unreadableChoicesAreSetAside() {
        data.parentFile.mkdirs(); data.writeText("{roto")
        assertTrue(store().offsets.value.isEmpty())
        assertEquals("{roto", File(data.path + ".ilegible").readText())
    }

    @Test fun choicesTravelToTheOtherDevice() = runBlocking {
        val pc = store()
        val phoneCache = File(root, "cache2").apply { mkdirs() }
        val phone = store(File(root, "data/movil.json"), phoneCache)
        pc.put("a", synced("Apple Music")); phone.put("a", synced("Apple Music"))
        pc.setOffset("b", 500)
        answer = { LyricsSource.Fetched(synced("NetEase", "otra"), true) }
        pc.discard(q, pc.peek("a")!!)
        phone.setOffset("c", 200)

        assertNotEquals(pc.choices.digest(), phone.choices.digest())
        phone.mergeChoices(JSONObject(pc.choices.export().toString()))
        pc.mergeChoices(JSONObject(phone.choices.export().toString()))
        assertEquals(pc.choices.digest(), phone.choices.digest())
        assertEquals(mapOf("b" to 500L, "c" to 200L), phone.offsets.value)
        assertEquals("NetEase", (phone.get(q).lyrics as Lyrics.Synced).source)

        // Volver a la primera en el móvil también vuelve en el PC, sin buscar nada.
        answer = { error("la primera está guardada") }
        assertTrue(phone.restoreFirst(q))
        pc.mergeChoices(phone.choices.export())
        assertEquals("Apple Music", (pc.get(q).lyrics as Lyrics.Synced).source)

        // Quitar un desfase también llega: no lo resucita el otro.
        phone.setOffset("b", 0)
        phone.mergeChoices(pc.choices.export()); pc.mergeChoices(phone.choices.export())
        assertEquals(0L, pc.offsetMs("b"))
        assertEquals(0L, phone.offsetMs("b"))
    }

    // ---- Elegir la canción

    @Test fun accentsDoNotMakeADifferentSong() {
        assertTrue(LyricsSource.sameTrackTitle("DESPECHÁ", "Despecha"))
        assertTrue(LyricsSource.sameTrackTitle("Corazón Partío", "Corazon partio"))
        assertTrue(LyricsSource.sameTrackArtist("ROSALÍA", "Rosalia"))
        assertFalse(LyricsSource.sameTrackTitle("Corazón", "Corazones"))
        assertFalse("en japonés el dakuten es otra letra", LyricsSource.sameTrackTitle("かき", "がき"))
    }

    @Test fun lyricsOfAnotherVersionComeAfterTheOnesThatFit() {
        // Respuesta real del 21/12, pidiendo 200 s.
        val d = JSONObject("""{"processingTime":{"selectedSongMetadata":{"title":"Bohemian Rhapsody","duration":354}}}""")
        assertEquals(154_000L, LyricsSource.versionGapMs(d, 200_000))
        assertEquals(0L, LyricsSource.versionGapMs(d, 354_000))
        assertNull(LyricsSource.versionGapMs(JSONObject("{}"), 200_000))
        assertNull(LyricsSource.versionGapMs(d, 0))

        val lp = synced("Apple Music"); val lrc = synced("LRCLIB"); val plain = Lyrics.Plain(listOf("x"), "LRCLIB")
        assertEquals(lp, LyricsSource.choose(LyricsSource.Hit(lp, 1000), null, lrc))
        assertEquals(lp, LyricsSource.choose(LyricsSource.Hit(lp, null), null, lrc))
        assertEquals(lrc, LyricsSource.choose(LyricsSource.Hit(lp, 5000), null, lrc))
        assertEquals("parecida, si no hay más", lp, LyricsSource.choose(LyricsSource.Hit(lp, 5000), null, plain))
        assertEquals("muy distinta, solo el texto", Lyrics.Plain(listOf("hola"), "Apple Music"), LyricsSource.choose(LyricsSource.Hit(lp, 154_000), null, null))
        assertEquals(plain, LyricsSource.choose(LyricsSource.Hit(lp, 154_000), null, plain))
    }
}
