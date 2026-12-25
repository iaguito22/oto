package io.github.iaguito22.oto.ui.menu

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.metrolist.innertube.models.SongItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class MenuMemoryTest {
    private class Store(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
        override val data = MutableStateFlow(initial)
        var edits = 0

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            edits++
            return transform(data.value).also { data.value = it }
        }
    }

    @Test
    fun searchMatchesSeparateEditsIncludingStoredJson() = runTest {
        val last = Recent(Recent.Kind.Artist, "a", "Artista")
        val album = Recent(Recent.Kind.Album, "b", "Álbum", "Autor", "foto", "lista")
        val playlist = Recent(Recent.Kind.Playlist, "p", "Lista", "", "")
        val full = listOf(Recent.query("Rock"), album, playlist) + List(4) { Recent.query("q$it") } + last
        val items = listOf(
            null, last.copy(title = "Nuevo").item(), album.item(), playlist.item(),
            Recent(Recent.Kind.Album, "c", "Sin datos").item(),
            Recent(Recent.Kind.Artist, "q:rock", "Misma clave").item(),
            SongItem(id = "s", title = "Tema", artists = emptyList(), thumbnail = ""),
        )
        var separateEdits = 0
        var groupedEdits = 0
        for (history in listOf(emptyList(), full)) {
            val seed = Store()
            val memory = MenuMemory(seed)
            history.asReversed().forEach { memory.remember(it) }
            for (q in listOf("", " x ", " ROCK ", "  新曲 \"🎵\" ")) for (item in items) {
                val before = Store(seed.data.value)
                val reference = MenuMemory(before)
                if (q.trim().length >= 2) reference.remember(Recent.query(q))
                item?.let(Recent::of)?.let { reference.remember(it) }

                val after = Store(seed.data.value)
                val actual = MenuMemory(after)
                actual.rememberSearch(q, item)
                val case = "history=${history.size}, q=$q, item=${item?.id}"
                assertEquals(case, reference.recents.first(), actual.recents.first())
                assertEquals(case, before.data.value, after.data.value)
                assertEquals(case, before.edits.coerceAtMost(1), after.edits)
                separateEdits += before.edits
                groupedEdits += after.edits
            }
        }
        println("Ediciones de recientes por separado: $separateEdits, agrupadas: $groupedEdits")
    }
}
