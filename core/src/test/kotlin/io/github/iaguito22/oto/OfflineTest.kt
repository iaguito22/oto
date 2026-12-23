package io.github.iaguito22.oto

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.ArtistItem
import io.github.iaguito22.oto.importer.YouTubeImport
import io.github.iaguito22.oto.importer.YouTubeLink
import io.github.iaguito22.oto.ui.menu.MenuController
import io.github.iaguito22.oto.ui.menu.Page
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy

/** Sin red: YouTube va a un proxy que no existe. */
class OfflineTest {
    private val savedProxy = YouTube.proxy
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before fun cut() { YouTube.proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1)) }
    @After fun restore() { scope.cancel(); YouTube.proxy = savedProxy }

    @Test fun unArtistaSinRedLoDiceYSePuedeReintentar() = runBlocking {
        val menu = MenuController(scope)
        menu.open(ArtistItem(id = "UCx", title = "Alguien", thumbnail = null, shuffleEndpoint = null, radioEndpoint = null))
        suspend fun failed() = withTimeout(60_000) { menu.state.first { (it.pages.last() as Page.Remote).error != null } }.pages.last() as Page.Remote
        assertEquals(LoadProblem.Offline, failed().error)
        menu.retryPage()
        val again = menu.state.value.pages
        assertEquals("reintentar no apila otra página", 1, again.size)
        assertNull("al reintentar vuelve a estar cargando", (again.last() as Page.Remote).error)
        assertEquals(LoadProblem.Offline, failed().error)
    }

    @Test fun explorarSinRedLoDice() = runBlocking {
        val menu = MenuController(scope)
        menu.loadHome()
        assertEquals(LoadProblem.Offline, withTimeout(60_000) { menu.state.first { it.homeError != null } }.homeError)
    }

    @Test fun unEnlacePegadoSinRedNoDiceQueLaCancionNoExiste() = runBlocking {
        val e = YouTubeImport.open(YouTubeLink.parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ")!!).exceptionOrNull()!!
        assertEquals(LoadProblem.Offline, LoadProblem.of(e))
    }
}
