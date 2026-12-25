package io.github.iaguito22.oto.dj

import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.E
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

class ProfileVibeCacheTest {
    @After
    fun cleanMemo() {
        VibeAnalyzer.clearMemo()
    }

    @Test
    fun vibeMemoRetieneVeinteMilSinThrashingYRespetaTope() {
        VibeAnalyzer.clearMemo()
        assertEquals(0, VibeAnalyzer.memoSize())

        // Texto vacío y sin duración no ocupa sitio en la caché.
        assertEquals(VibeScore(), VibeAnalyzer.fromText("", null))
        assertEquals(0, VibeAnalyzer.memoSize())

        // 20.000 entradas caben completas sin expulsión (sin thrashing).
        // Reutilizamos 64 textos variando la duración para probar 20.000 claves en VibeAnalyzer
        // sin llenar innecesariamente Matcher.NORMS en el proceso compartido de tests de CI.
        val firstPass = Array(20_000) { i ->
            VibeAnalyzer.fromText("Song ${i % 64} rock gym chill Artist ${i % 16}", 120 + i)
        }
        assertEquals(20_000, VibeAnalyzer.memoSize())

        // Segunda pasada: resultados idénticos y sin expulsar nada.
        for (i in 0 until 20_000) {
            val again = VibeAnalyzer.fromText("Song ${i % 64} rock gym chill Artist ${i % 16}", 120 + i)
            assertEquals(firstPass[i], again)
        }
        assertEquals(20_000, VibeAnalyzer.memoSize())

        // Al superar MEMO_MAX, la caché se mantiene acotada (dos generaciones).
        for (i in 20_000 until 32_000) {
            VibeAnalyzer.fromText("Extra ${i % 64} lofi study Artist ${i % 16}", 120 + i)
        }
        assertTrue(
            "Se esperaba memoSize <= ${VibeAnalyzer.MEMO_MAX}, pero fue ${VibeAnalyzer.memoSize()}",
            VibeAnalyzer.memoSize() <= VibeAnalyzer.MEMO_MAX,
        )
    }

    @Test
    fun vibeCompactTagsConservaEtiquetas() {
        VibeAnalyzer.clearMemo()
        val none = VibeAnalyzer.fromText("Canción cualquiera sin género", 200)
        val one = VibeAnalyzer.fromText("Tema rock", 200)
        val many = VibeAnalyzer.fromText("Tema rock gym fiesta piano", 200)

        assertTrue(none.tags.isEmpty())
        assertEquals(setOf("rock"), one.tags)
        assertEquals(setOf("rock", "workout", "party", "instrumental"), many.tags)
    }

    @Test
    fun profileNoAnalizaVibeDeMeGustaAntiguos() {
        VibeAnalyzer.clearMemo()
        val liked = List(500) { i ->
            Heard("lk$i", "Liked Song $i rock chill", "Artist ${i % 50}", null)
        }
        Profile(emptyList(), liked, emptyList(), emptyList(), now = 1_800_000_000_000L, zone = ZoneOffset.UTC)
        // Solo i = 0..89 tienen exp(-i / 30.0) > 0.05 (90 canciones). El resto no llama a fromText.
        assertEquals(90, VibeAnalyzer.memoSize())
    }

    @Test
    fun profileEsExactamenteEquivalenteAlCalculoDeReferencia() {
        val now = 1_800_000_000_000L
        val zone = ZoneOffset.UTC
        val lists = listOf(
            LocalPlaylist(
                "l1",
                "Gym Rock Energía",
                List(40) { i -> Heard("g$i", "Track $i metal party", "Band ${i % 8}", null) },
            ),
            LocalPlaylist(
                "l2",
                "Noche Chill Study",
                List(35) { i -> Heard("c$i", "Night $i lofi piano", "Chill ${i % 7}", null) },
            ),
            LocalPlaylist(
                "l3",
                "",
                List(20) { i -> Heard("u$i", "Plain $i acoustic", "Solo ${i % 5}", null) },
            ),
        )
        val liked = List(220) { i ->
            Heard("k$i", "Liked $i trap chill", "Lik ${i % 20}", null)
        }
        val history = List(40) { i ->
            Heard("h$i", "Hist $i pop", "HistA ${i % 10}", null)
        }
        val plays = listOf(
            Play("g0", "Track 0 metal party", "Band 0", null, Instant.parse("2026-12-20T02:00:00Z").toEpochMilli(), 200_000, 200_000),
            Play("g1", "Track 1 metal party", "Band 1", null, Instant.parse("2026-12-20T14:00:00Z").toEpochMilli(), 200_000, 200_000),
            Play("c0", "Night 0 lofi piano", "Chill 0", null, Instant.parse("2026-12-21T23:30:00Z").toEpochMilli(), 180_000, 180_000),
            Play("k5", "Liked 5 trap chill", "Lik 5", null, Instant.parse("2026-12-22T11:00:00Z").toEpochMilli(), 180_000, 180_000),
            Play("new1", "Fresh Song", "NewArtist", null, Instant.parse("2026-12-22T15:00:00Z").toEpochMilli(), 200_000, 200_000, dj = Kind.NEW),
        )

        val actual = Profile(lists, liked, history, plays, now, zone)

        // Referencia exacta del algoritmo anterior usando blend() y DoubleArray(4) + HashSet.
        val all = lists.filter { it.songs.isNotEmpty() } + LocalPlaylist("", "", liked)
        val listVibes = all.map { VibeAnalyzer.fromText(it.name) }
        val refArtistAcc = HashMap<String, DoubleArray>()
        val refArtistTags = HashMap<String, HashSet<String>>()
        val refSongAcc = HashMap<String, DoubleArray>()
        val refSongTags = HashMap<String, HashSet<String>>()
        val refWeight = HashMap<String, Double>()
        val refBases = HashSet<String>()

        fun refAdd(map: MutableMap<String, DoubleArray>, tagMap: MutableMap<String, HashSet<String>>, key: String, v: VibeScore, w: Double) {
            val arr = map.getOrPut(key) { DoubleArray(4) }
            arr[0] += v.energy * w
            arr[1] += v.chill * w
            arr[2] += v.focus * w
            arr[3] += w
            if (v.tags.isNotEmpty()) tagMap.getOrPut(key) { HashSet() } += v.tags
        }

        all.forEachIndexed { l, list ->
            val isLiked = l == all.lastIndex
            val lv = listVibes[l]
            val hasNamedList = !isLiked && list.name.isNotBlank()
            list.songs.forEachIndexed { i, h ->
                val t = h.toTrack()
                refBases += t.base + "|" + t.who
                val fresh = if (isLiked) exp(-i / 30.0) else 1.0
                refWeight[t.key] = (refWeight[t.key] ?: 0.0) + if (isLiked) 0.3 * fresh else 1.5
                val tv = VibeAnalyzer.fromText("${t.title} ${t.artist}", t.seconds)
                val combined = if (hasNamedList) tv.blend(lv, 0.65) else tv
                if (!isLiked || fresh > 0.05) {
                    refAdd(refArtistAcc, refArtistTags, t.who, combined, if (isLiked) 0.3 * fresh else 1.2)
                    refAdd(refSongAcc, refSongTags, t.key, combined, if (isLiked) 0.3 * fresh else 1.4)
                }
            }
        }
        for (p in plays) {
            val age = (now - p.at).coerceAtLeast(0)
            val fade = exp(-age / (30.0 * DAY))
            if (p.heard) {
                val h = Instant.ofEpochMilli(p.at).atZone(zone).hour
                val pw = p.reward * fade
                if (h in 22..23 || h in 0..5) {
                    refAdd(refSongAcc, refSongTags, p.key, VibeScore(energy = 0.25, chill = 0.85, focus = 0.65), pw * 0.45)
                } else if (h in 9..19) {
                    refAdd(refSongAcc, refSongTags, p.key, VibeScore(energy = 0.78, chill = 0.3, focus = 0.45), pw * 0.45)
                }
            }
        }

        assertEquals(refBases, actual.bases)
        assertEquals(refWeight.keys, actual.weight.keys)
        var maxWeightDiff = 0.0
        for ((k, v) in refWeight) {
            maxWeightDiff = maxOf(maxWeightDiff, abs(v - actual.weight.getValue(k)))
        }
        assertEquals(0.0, maxWeightDiff, 0.0)

        var maxVibeDiff = 0.0
        for ((k, arr) in refSongAcc) {
            if (arr[3] <= 0.0) continue
            val expectedSong = VibeScore(
                energy = (arr[0] / arr[3]).coerceIn(0.0, 1.0),
                chill = (arr[1] / arr[3]).coerceIn(0.0, 1.0),
                focus = (arr[2] / arr[3]).coerceIn(0.0, 1.0),
                tags = refSongTags[k].orEmpty(),
            )
            val artist = actual.artists.values.firstOrNull { k in it.songs }?.songs?.get(k)
                ?: Track(k.substringBefore('|'), k, listOf("Band 0"))
            val got = actual.vibeOf(artist, emptySet(), null)
            if (actual.artists.values.any { k in it.songs }) {
                maxVibeDiff = maxOf(
                    maxVibeDiff,
                    abs(expectedSong.energy - got.energy),
                    abs(expectedSong.chill - got.chill),
                    abs(expectedSong.focus - got.focus),
                )
                assertEquals("tags song $k", expectedSong.tags, got.tags)
            }
        }

        for ((ak, a) in actual.artists) {
            val acc = refArtistAcc[ak]
            var expectedV = if (acc != null && acc[3] > 0.0) {
                VibeScore(
                    energy = (acc[0] / acc[3]).coerceIn(0.0, 1.0),
                    chill = (acc[1] / acc[3]).coerceIn(0.0, 1.0),
                    focus = (acc[2] / acc[3]).coerceIn(0.0, 1.0),
                    tags = refArtistTags[ak].orEmpty(),
                )
            } else VibeScore()
            val todTotal = a.dayOrganic + a.nightOrganic
            if (todTotal > 0.5) {
                val nightShare = a.nightOrganic / todTotal
                val dayShare = a.dayOrganic / todTotal
                expectedV = expectedV.blend(VibeScore(energy = 0.25 + 0.55 * dayShare, chill = 0.25 + 0.55 * nightShare, focus = 0.5), 0.25)
            }
            maxVibeDiff = maxOf(
                maxVibeDiff,
                abs(expectedV.energy - a.vibe.energy),
                abs(expectedV.chill - a.vibe.chill),
                abs(expectedV.focus - a.vibe.focus),
            )
            assertEquals("tags artist $ak", expectedV.tags, a.vibe.tags)
        }
        assertEquals(0.0, maxVibeDiff, 0.0)
    }
}
