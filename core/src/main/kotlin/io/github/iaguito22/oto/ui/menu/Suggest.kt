package io.github.iaguito22.oto.ui.menu

import com.metrolist.innertube.models.SongItem
import io.github.iaguito22.oto.MemCache
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LIKED_ID
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.importer.songKey
import io.github.iaguito22.oto.playback.Radio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * Canciones parecidas a una lista, para añadirlas (como las «Recomendadas» del final de una lista de Spotify): la
 * radio de YouTube Music de unas pocas de ella, intercaladas, sin las que ya tiene.
 */
object Suggest {
    // Por lista y tanda: volver a abrirla no vuelve a preguntar.
    private val cache = MemCache<Pair<String, Int>, List<SongItem>>(64)

    suspend fun forList(list: LocalPlaylist, round: Int): List<SongItem> {
        cache.get(list.id to round)?.let { return it }
        val songs = list.songs
        if (songs.isEmpty()) return emptyList()
        val rnd = Random(list.id.hashCode() * 31 + round)
        // La última que entró (lo que te gusta ahora) y dos al azar; otra tanda, otras.
        // Muestreo O(1) sin barajar toda la lista.
        val seeds = ArrayList<Heard>(SEEDS)
        val pickedIds = HashSet<String>(SEEDS * 2)
        if (round == 0) {
            val newest = if (list.id == LIKED_ID) songs.first() else songs.last()
            if (pickedIds.add(newest.id)) seeds.add(newest)
        }
        val n = songs.size
        if (n <= SEEDS * 4) {
            for (s in songs.shuffled(rnd)) {
                if (pickedIds.add(s.id)) {
                    seeds.add(s)
                    if (seeds.size == SEEDS) break
                }
            }
        } else {
            var attempts = 0
            while (seeds.size < SEEDS && attempts < SEEDS * 8) {
                attempts++
                val s = songs[rnd.nextInt(n)]
                if (pickedIds.add(s.id)) seeds.add(s)
            }
        }
        val pages = withContext(Dispatchers.IO) {
            coroutineScope { seeds.map { s -> async { Radio(s.id).more().getOrDefault(emptyList()) } }.awaitAll() }
        }
        val have = HashSet<String>(songs.size * 3)
        for (s in songs) {
            have.add(s.id)
            have.add(songKey(s.title, s.artist))
        }
        val out = ArrayList<SongItem>(COUNT)
        val seen = HashSet<String>(COUNT * 4)
        // Intercaladas: una de cada radio por turnos, así no sale todo del mismo sitio.
        val longest = pages.maxOfOrNull { it.size } ?: 0
        outer@ for (i in 0 until longest) for (p in pages) {
            val s = p.getOrNull(i) ?: continue
            val key = songKey(s.title, s.artists.joinToString { it.name })
            if (s.id in have || key in have || !seen.add(s.id) || !seen.add(key)) continue
            out += s
            if (out.size == COUNT) break@outer
        }
        return out.also { if (it.isNotEmpty()) cache.put(list.id to round, it) }
    }

    private const val SEEDS = 3
    private const val COUNT = 5
}
