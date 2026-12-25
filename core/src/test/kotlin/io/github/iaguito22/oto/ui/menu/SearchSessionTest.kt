package io.github.iaguito22.oto.ui.menu

import io.github.iaguito22.oto.LoadProblem
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.AlbumItem
import com.metrolist.innertube.models.Artist
import com.metrolist.innertube.models.ArtistItem
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_ATV
import com.metrolist.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_OMV
import com.metrolist.innertube.models.YTItem
import com.metrolist.innertube.pages.SearchSummary
import com.metrolist.innertube.pages.SearchSummaryPage
import io.github.iaguito22.oto.importer.YouTubeLink
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SearchSessionTest {
    private fun song(id: String, title: String = "Tema $id", artist: String = "Grupo", video: Boolean = false) =
        SongItem(id = id, title = title, artists = listOf(Artist(artist, null)), thumbnail = "", musicVideoType = if (video) MUSIC_VIDEO_TYPE_OMV else MUSIC_VIDEO_TYPE_ATV)
    private fun artist(id: String, name: String) = ArtistItem(id = id, title = name, thumbnail = null, shuffleEndpoint = null, radioEndpoint = null)
    private fun album(id: String) = AlbumItem(browseId = id, playlistId = "P$id", title = "Disco $id", artists = null, thumbnail = "")

    /** YouTube de mentira: cada cosa tarda lo medido (ver SearchSpeedHarness) y contesta con lo buscado en el nombre. */
    private inner class Fake : SearchSource {
        val asked = mutableListOf<String>()
        var lightMs = 90L; var summaryMs = 430L; var songsMs = 420L
        var light: (String) -> Result<List<YTItem>> = { q -> Result.success(listOf(artist("A-$q", q), song("$q-1"), song("$q-2"))) }
        var page: (String) -> Result<SearchSummaryPage> = { q -> Result.success(SearchSummaryPage(listOf(SearchSummary("", listOf(artist("A-$q", q), song("$q-2"), song("$q-3"), album("D-$q")))))) }
        var songs: (String) -> Result<List<YTItem>> = { q -> Result.success(listOf(song("$q-1"), song("$q-4"), song("$q-5"))) }
        override suspend fun suggestions(q: String): Result<List<YTItem>> { asked += "light:$q"; delay(lightMs); return light(q) }
        override suspend fun summary(q: String): Result<SearchSummaryPage> { asked += "full:$q"; delay(summaryMs); return page(q) }
        var songRequests = 0
        override suspend fun search(q: String, filter: YouTube.SearchFilter): Result<List<YTItem>> {
            if (filter == YouTube.SearchFilter.FILTER_SONG) songRequests++
            asked += "songs:$q"
            delay(songsMs)
            return songs(q)
        }
        override suspend fun open(link: YouTubeLink): Result<List<YTItem>> { asked += "open"; delay(100); return Result.success(listOf(song("abierta"))) }
        override suspend fun warmUp() { asked += "warm" }
        fun full() = asked.filter { it.startsWith("full:") }.map { it.removePrefix("full:") }
    }

    private val fake = Fake()
    private val state = MutableStateFlow(MenuState())
    private val ids get() = state.value.results.map { it.id }
    private fun TestScope.session(taste: Taste = Taste()) =
        SearchSession(this, state, { taste }, fake, work = StandardTestDispatcher(testScheduler)) { currentTime }
    private fun TestScope.type(s: SearchSession, text: String, everyMs: Long) = text.indices.forEach { s.onQuery(text.take(it + 1)); advanceTimeBy(everyMs) }

    @Test fun loPrimeroSaleConLasSugerenciasDesdeLaPrimeraLetra() = runTest {
        val s = session()
        s.onQuery("r"); advanceTimeBy(91)
        assertEquals(listOf("A-r", "r-1", "r-2"), ids)
        advanceUntilIdle()
        assertTrue("una letra no se busca entera", fake.full().isEmpty()); assertFalse(state.value.searching)
    }

    @Test fun escribirCancelaLoAnteriorYSoloSePideEnteraLaUltima() = runTest {
        val s = session()
        type(s, "rosalia", 300)
        // Cada pausa pasa de FULL_PAUSE_MS: las viejas salen, pero ninguna retrasa a la última ni llega a verse.
        val lastKey = currentTime - 300
        assertEquals("rosalia", state.value.resultsFor)
        while (state.value.searching) advanceTimeBy(1)
        assertTrue("la lista final no espera a las anteriores: ${currentTime - lastKey} ms", currentTime - lastKey <= 250 + 430 + 2)
        assertTrue("A-rosalia" == ids.first())
    }

    @Test fun escribiendoSeguidoNoSePideNadaEntero() = runTest {
        val s = session()
        type(s, "rosalia", 120)
        advanceUntilIdle()
        assertEquals(listOf("rosalia"), fake.full())
        val light = fake.asked.count { it.startsWith("light:") }
        assertTrue("$light sugerencias en 720 ms", light <= 6)
    }

    @Test fun losResultadosDeAntesSeQuedanHastaQueHayOtros() = runTest {
        val s = session()
        s.onQuery("queen"); advanceUntilIdle()
        val before = ids
        s.onQuery("queens")
        assertEquals(before, ids); assertEquals("queen", state.value.resultsFor); assertTrue(state.value.searching)
        advanceTimeBy(200)
        assertEquals("A-queens", ids.first()); assertEquals("queens", state.value.resultsFor)
    }

    @Test fun laSegundaTandaNoMueveLoQueYaSeVe() = runTest {
        val s = session()
        val seen = mutableListOf<List<String>>()
        s.onQuery("queen")
        repeat(1000) { advanceTimeBy(1); if (state.value.resultsFor == "queen" && seen.lastOrNull() != ids) seen += ids }
        assertTrue("salió por tandas", seen.size >= 2)
        seen.zipWithNext { a, b -> assertEquals("lo visto, en su sitio", a, b.take(a.size)) }
        assertEquals(listOf("A-queen", "queen-1", "queen-2", "queen-3", "D-queen", "queen-4", "queen-5"), ids)
    }

    @Test fun lasCancionesNoLeQuitanElSitioAlPrincipal() = runTest {
        fake.light = { Result.success(emptyList()) }; fake.songsMs = 100; fake.summaryMs = 500
        val s = session()
        s.onQuery("queen"); advanceTimeBy(400)
        assertTrue("las canciones solas esperan", ids.isEmpty())
        advanceUntilIdle()
        assertEquals("A-queen", ids.first())
        // Si el resumen se atasca, lo que hay.
        fake.summaryMs = 6_000
        s.onQuery("muse"); advanceTimeBy(250 + 100 + 700 + 10)
        assertEquals("muse", state.value.resultsFor); assertTrue(ids.isNotEmpty())
    }

    @Test fun volverAUnaBusquedaNoPasaPorLaRed() = runTest {
        val s = session()
        s.onQuery("queen"); advanceUntilIdle(); val queen = ids
        s.onQuery("queens"); advanceUntilIdle()
        val asked = fake.asked.size
        s.onQuery("queen")
        assertEquals(queen, ids); assertFalse(state.value.searching)
        s.onQuery("queen "); s.onQuery(""); assertTrue(ids.isEmpty())
        s.onQuery("QUEEN"); assertEquals(queen, ids)
        advanceUntilIdle(); assertEquals(asked, fake.asked.size)
        advanceTimeBy(11 * 60_000L)
        s.onQuery("queens"); advanceUntilIdle(); assertTrue("a los diez minutos se vuelve a pedir", fake.asked.size > asked)
    }

    @Test fun cambiarDeFiltroEnsenaAlMomentoLoQueHabiaDeEseTipo() = runTest {
        val s = session()
        s.onQuery("queen"); advanceUntilIdle()
        s.onFilter(Filter.Songs)
        assertEquals(listOf("queen-1", "queen-2", "queen-3", "queen-4", "queen-5"), ids)
        advanceUntilIdle(); assertEquals("queen-1", ids.first())
        s.onFilter(Filter.Lists); assertTrue("de otro tipo, nada", ids.isEmpty()); assertTrue(state.value.searching)
        advanceUntilIdle()
        val asked = fake.asked.size
        s.onFilter(Filter.All); assertEquals("A-queen", ids.first()); assertFalse(state.value.searching)
        advanceUntilIdle(); assertEquals(asked, fake.asked.size)
    }

    @Test fun deTodoACancionesSinRepetirPeticionNiRenovarLaCaducidad() = runTest {
        val s = session()
        s.onQuery("queen"); advanceUntilIdle()
        advanceTimeBy(9 * 60_000L)
        val start = currentTime
        s.onFilter(Filter.Songs); advanceUntilIdle()
        assertEquals("Todo → Canciones en ${currentTime - start} ms virtuales", 1, fake.songRequests)
        assertEquals(start, currentTime)
        assertFalse(state.value.searching)
        s.onFilter(Filter.All)
        advanceTimeBy(60_001L)
        s.onFilter(Filter.Songs); advanceUntilIdle()
        assertEquals(2, fake.songRequests)
    }

    @Test fun cancionesConservaLasFilasYOrdenaElRestoConElGustoActual() = runTest {
        val raw = (1..65).map { song("$it", "Tema $it") }
        fake.songs = { Result.success(raw) }
        fake.light = { Result.success(emptyList()) }
        var taste = Taste()
        val s = SearchSession(this, state, { taste }, fake, work = StandardTestDispatcher(testScheduler)) { currentTime }
        s.onQuery("tema"); advanceUntilIdle()
        val seed = state.value.results.filterIsInstance<SongItem>()
        s.onFilter(Filter.Songs)
        assertEquals(seed, state.value.results)
        taste = Taste(songs = setOf(io.github.iaguito22.oto.importer.songKey("Tema 38", "Grupo")))
        advanceUntilIdle()
        assertEquals(settle(seed, Search.rank("tema", null, raw, taste)), state.value.results)
        assertEquals(1, fake.songRequests)
    }

    @Test fun laClaveNormalizadaDeTodoNoBastaParaReutilizarCanciones() = runTest {
        val s = session()
        s.onQuery("queen"); advanceUntilIdle()
        s.onQuery("QUEEN"); advanceUntilIdle()
        s.onFilter(Filter.Songs); advanceUntilIdle()
        assertTrue("songs:QUEEN" in fake.asked)
    }

    @Test fun todoIncompletoNoSustituyeLaPeticionDeCanciones() = runTest {
        val s = session()
        val songs = fake.songs
        fake.songs = { Result.success(emptyList()) }
        s.onQuery("queen"); advanceUntilIdle()
        fake.songs = songs
        s.onFilter(Filter.Songs); advanceUntilIdle()
        assertTrue("queen-5" in ids)
        fake.page = { Result.failure(IOException("sin red")) }
        s.onFilter(Filter.All)
        s.onQuery("muse"); advanceUntilIdle()
        s.onFilter(Filter.Songs); advanceUntilIdle()
        assertEquals(4, fake.songRequests)
    }

    @Test fun cancionesPreviasTienenPreferenciaYUnCambioRapidoCancelaElCalculo() = runTest {
        val s = session()
        s.onFilter(Filter.Songs)
        s.onQuery("queen"); advanceUntilIdle()
        val previous = ids
        s.onFilter(Filter.All); advanceUntilIdle()
        s.onFilter(Filter.Songs)
        assertFalse(state.value.searching)
        assertEquals(previous, ids)
        s.onFilter(Filter.All)
        s.onQuery("muse"); advanceUntilIdle()
        s.onFilter(Filter.Songs)
        s.onFilter(Filter.All); advanceUntilIdle()
        assertEquals("A-muse", ids.first())
        assertEquals(3, fake.songRequests)
    }

    @Test fun introYPegarNoEsperan() = runTest {
        val s = session()
        s.onQuery("q"); s.onQuery("qu"); runCurrent(); s.searchNow(); runCurrent()
        assertEquals(listOf("qu"), fake.full())
        s.onQuery("una canción pegada"); runCurrent()
        assertEquals(listOf("qu", "una canción pegada"), fake.full())
        s.onQuery("https://music.youtube.com/watch?v=dQw4w9WgXcQ"); advanceUntilIdle()
        assertEquals(listOf("abierta"), ids); assertEquals(1, fake.asked.count { it == "open" })
        s.onFilter(Filter.Songs); advanceUntilIdle()
        assertEquals(2, fake.asked.count { it == "open" })
    }

    @Test fun hayUnTopeDePeticiones() = runTest {
        val s = session()
        val text = "x".repeat(200)
        type(s, text, 150)
        val perWindow = fake.asked.size * 10_000L / currentTime
        assertTrue("$perWindow cada 10 s", perWindow <= 31)
        advanceUntilIdle(); assertEquals("la última llega igual", text, state.value.resultsFor)
    }

    @Test fun losFallosNoBorranLoQueHay() = runTest {
        fake.page = { Result.failure(IOException("sin red")) }; fake.songs = { Result.failure(IOException("sin red")) }
        val s = session()
        s.onQuery("queen"); advanceUntilIdle()
        assertEquals("se quedan las sugerencias", listOf("A-queen", "queen-1", "queen-2"), ids)
        assertEquals("y se avisa aunque haya algo que enseñar", LoadProblem.Offline, state.value.searchError)
        assertFalse(state.value.searching)
        fake.light = { Result.failure(IOException("sin red")) }
        s.onQuery("muse"); advanceUntilIdle()
        assertTrue(ids.isEmpty()); assertEquals(LoadProblem.Offline, state.value.searchError)
        fake.page = { q -> Result.success(SearchSummaryPage(listOf(SearchSummary("", listOf(artist("A-$q", q)))))) }
        s.onQuery("mus"); s.onQuery("muse"); advanceUntilIdle()
        assertEquals("un fallo no se recuerda", listOf("A-muse"), ids); assertNull(state.value.searchError)
    }

    @Test fun reintentarBuscaLoMismo() = runTest {
        fake.light = { Result.failure(IOException("sin red")) }
        fake.page = { Result.failure(IOException("sin red")) }; fake.songs = { Result.failure(IOException("sin red")) }
        val s = session()
        s.onQuery("muse"); advanceUntilIdle()
        assertEquals(LoadProblem.Offline, state.value.searchError)
        fake.page = { q -> Result.success(SearchSummaryPage(listOf(SearchSummary("", listOf(artist("A-$q", q)))))) }
        s.retry()
        assertNull(state.value.searchError); assertTrue("se ve que está buscando", state.value.searching)
        advanceUntilIdle()
        assertEquals(listOf("A-muse"), ids); assertNull(state.value.searchError)
    }

    @Test fun espacioAlFinalNoBorraElError() = runTest {
        fake.light = { Result.failure(IOException("sin red")) }
        fake.page = { Result.failure(IOException("sin red")) }; fake.songs = { Result.failure(IOException("sin red")) }
        val s = session()
        s.onQuery("muse"); advanceUntilIdle()
        assertEquals(LoadProblem.Offline, state.value.searchError)
        s.onQuery("muse ")
        assertEquals("muse ", state.value.query)
        assertEquals(LoadProblem.Offline, state.value.searchError)
    }

    @Test fun calentarLaConexionUnaVez() = runTest {
        val s = session()
        s.warmUp(); s.warmUp(); advanceUntilIdle(); assertEquals(1, fake.asked.count { it == "warm" })
        advanceTimeBy(61_000); s.warmUp(); advanceUntilIdle(); assertEquals(2, fake.asked.count { it == "warm" })
    }

    @Test fun unVideoPasaASerLaCancionSinCambiarDeFila() {
        val shown = listOf(song("v", "Titi", "Bad Bunny", video = true), song("b", "Otra", "Bad Bunny"))
        val next = listOf(song("b", "Otra", "Bad Bunny"), song("a", "Titi", "Bad Bunny"), song("c", "Nueva", "Bad Bunny"))
        assertEquals(listOf("a", "b", "c"), settle(shown, next).map { it.id })
        assertEquals(next, settle(emptyList(), next))
    }

    @Test fun loTuyoSubeTambienEnLasSugerencias() = runTest {
        fake.light = { Result.success(listOf(song("x", "Queen", "Otro"), song("y", "Queen", "Mío"))) }
        val s = session(Taste(songs = setOf(io.github.iaguito22.oto.importer.songKey("Queen", "Mío"))))
        s.onQuery("queen"); advanceTimeBy(100)
        assertEquals("y", ids.first())
    }
}
