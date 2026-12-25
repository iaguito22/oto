package io.github.iaguito22.oto.account

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.metrolist.innertube.InnerTube
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.ArtistItem
import io.github.iaguito22.oto.eventually
import io.github.iaguito22.oto.FollowedArtist
import io.github.iaguito22.oto.LibraryCopies
import io.github.iaguito22.oto.LibraryCopy
import io.github.iaguito22.oto.LibraryVault
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.recoveredPreferences
import io.github.iaguito22.oto.toFollowed
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections

/** Seguir artistas, con un YouTube simulado: nada sale a la red ni toca una cuenta. */
class FollowedArtistsTest {
    private val dir = Files.createTempDirectory("oto-seguidos").toFile()
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun store(name: String): DataStore<Preferences> = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") })
    private fun artist(n: Int, channel: String? = null) = FollowedArtist("UC$n", "Artista $n", "https://x/$n", channel)
    private suspend fun Prefs.ids() = libraryCopy().followed.map { it.id }

    private val asked = Collections.synchronizedList(ArrayList<String>())
    private var offline = false
    private var failSecondPage = false
    private val client = HttpClient(MockEngine { request ->
        asked += request.url.encodedPath.substringAfterLast("v1/")
        if (offline) throw IOException("sin red")
        val body = (request.body as? TextContent)?.text.orEmpty()
        val more = "PAGINA2" in request.url.toString() + body
        if (more && failSecondPage) throw IOException("sin red")
        respond(when {
            more -> """{"responseContext":{},"continuationContents":{"musicShelfContinuation":{"contents":[${row("UC3", "Tres")}]}}}"""
            "FEmusic_library_corpus_artists" in body -> """{"responseContext":{},"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
                {"musicShelfRenderer":{"contents":[${row("UC1", "Uno")},${row("MPLAUC2", "Dos")}],"continuations":[{"nextContinuationData":{"continuation":"PAGINA2"}}]}}]}}}}]}}}"""
            "UCpagina" in body -> """{"responseContext":{},"header":{"musicImmersiveHeaderRenderer":{"title":{"runs":[{"text":"Uno"}]},"menu":{"menuRenderer":{}},
                "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://x/uno"}]}}},
                "subscriptionButton":{"subscribeButtonRenderer":{"subscribed":false,"channelId":"UC1"}}}},
                "contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[]}}}}]}}}"""
            else -> """{"responseContext":{}}"""
        }, headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }) } }

    private fun row(id: String, name: String) = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"$name"}]}}}],
        "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://x/$id"}]}}},
        "navigationEndpoint":{"browseEndpoint":{"browseId":"$id","browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_ARTIST"}}}}}}"""

    // El YouTube de verdad, con el transporte simulado.
    private val tube = YouTube::class.java.getDeclaredField("innerTube").apply { isAccessible = true }.get(YouTube)
    private val fields = listOf("httpClient", "innerTubeX").map { InnerTube::class.java.getDeclaredField(it).apply { isAccessible = true } }
    private val real = fields.map { it.get(tube) }
    private val cookie = YouTube.cookie
    init { InnerTube(client).let { mock -> fields.forEach { it.set(tube, it.get(mock)) } } }

    @After fun close() = runBlocking {
        fields.forEachIndexed { i, f -> f.set(tube, real[i]) }
        YouTube.cookie = cookie
        client.close(); scope.coroutineContext[Job]!!.cancelAndJoin(); dir.deleteRecursively(); Unit
    }

    @Test fun seguirDejarYReiniciar() = runBlocking {
        val prefs = Prefs(store("main"), store("lists"))
        prefs.setFollowed(artist(1), true); prefs.setFollowed(artist(2), true); prefs.setFollowed(artist(3), true)
        prefs.setFollowed(artist(2), false)
        assertEquals("el último, primero", listOf(artist(3), artist(1)), prefs.followed.eventually("no se guardaron los seguidos") { it.size == 2 })
        scope.coroutineContext[Job]!!.cancelAndJoin()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val again = Prefs(store("main"), store("lists"))
        assertEquals(listOf(artist(3), artist(1)), again.followed.first())
        again.addFollowed(listOf(artist(2)))
        assertEquals("lo que dejaste de seguir no vuelve solo", listOf("UC3", "UC1"), again.ids())
        assertTrue("sin peticiones: $asked", asked.isEmpty())
    }

    @Test fun laPaginaYElCanalSonElMismoArtista() = runBlocking {
        val prefs = Prefs(store("main"), store("lists"))
        val page = YouTube.artist("UCpagina").getOrThrow().artist
        assertEquals(FollowedArtist("UCpagina", "Uno", "https://x/uno", "UC1"), page.toFollowed())
        prefs.setFollowed(page.toFollowed(), true)
        prefs.addFollowed(listOf(artist(1)))
        assertEquals("no se repite", listOf("UCpagina"), prefs.ids())
        prefs.setFollowed(artist(1), false)
        assertEquals(emptyList<String>(), prefs.ids())
        prefs.addFollowed(listOf(page.toFollowed()))
        assertEquals("ni vuelve por el otro id", emptyList<String>(), prefs.ids())
        prefs.setFollowed(page.toFollowed(), true)
        assertEquals(listOf("UCpagina"), prefs.ids())
        assertEquals("UC1", ((page.toFollowed().toItem()) as ArtistItem).channelId)
    }

    @Test fun losDeLaCuentaSeTraenSoloSiSeEligenYNuncaSeEscribeEnElla() = runBlocking {
        val prefs = Prefs(store("main"), store("lists"))
        val account = Account(prefs, scope, store("account"))
        account.signIn(Session("SAPISID=simulada", "visitante", "", "0"))
        val cloud = Cloud(prefs, account, scope)
        prefs.setFollowed(artist(9), true)
        prefs.setFollowed(artist(3), true); prefs.setFollowed(artist(3), false)
        cloud.choose(CloudSelection())
        assertEquals(listOf("UC9"), prefs.ids())

        offline = true
        assertTrue(runCatching { cloud.choose(CloudSelection(imports = setOf(YOUTUBE_ARTISTS_ID))) }.isFailure)
        assertEquals("sin red no se pierde nada", listOf("UC9"), prefs.ids())
        offline = false; failSecondPage = true
        assertTrue(runCatching { cloud.choose(CloudSelection(imports = setOf(YOUTUBE_ARTISTS_ID))) }.isFailure)
        assertEquals("ni a medias", listOf("UC9"), prefs.ids())
        failSecondPage = false

        cloud.choose(CloudSelection(imports = setOf(YOUTUBE_ARTISTS_ID)))
        assertEquals("se suman, menos el que dejaste de seguir", listOf("UC9", "UC1", "UC2"), prefs.ids())
        assertEquals(setOf(YOUTUBE_ARTISTS_ID), CloudSelection.decode(prefs.cloudSelection.first())!!.imports)
        prefs.setFollowed(artist(1), false)
        cloud.choose(CloudSelection(imports = setOf(YOUTUBE_ARTISTS_ID)))
        assertEquals(listOf("UC9", "UC2"), prefs.ids())
        assertFalse("$asked", asked.any { "subscription" in it || "like" in it || "edit" in it })
    }

    @Test fun lasCopiasLosLlevanYSePuedeDeshacer() = runBlocking {
        val prefs = Prefs(store("main"), store("lists"))
        prefs.setFollowed(artist(1, "UCc"), true); prefs.setFollowed(artist(2), true)
        val copy = LibraryCopy.decode(prefs.libraryCopy().encode())!!
        assertEquals(listOf(artist(2), artist(1, "UCc")), copy.followed)
        val other = Prefs(store("other"), store("other-lists"))
        other.setFollowed(artist(3), true); other.setFollowed(artist(2), true); other.setFollowed(artist(2), false)
        val back = other.restoreCopy(copy)
        assertEquals("1 artista que seguías", back.describe())
        assertEquals(listOf("UC3", "UC1"), other.ids())
        other.undoRestore(back)
        assertEquals(listOf("UC3"), other.ids())
        assertEquals("deshacer no es dejar de seguir", 1, other.missingFrom(copy).followed.size)

        val recovered = recoveredPreferences("oto", copy)
        assertTrue(recovered[stringPreferencesKey("followed_artists")]!!.contains("UC1"))
        val copies = LibraryCopies(other, LibraryVault(File(dir, "copias")))
        var text = ""
        copies.export { text = it }
        assertTrue(copies.state.value.message!!.endsWith("y 1 artista que sigues."))
        assertEquals(listOf("UC3"), LibraryCopy.decode(text)!!.followed.map { it.id })
    }

    @Test fun unaCopiaDeAntesSigueValiendoYUnaDanadaNo() {
        val old = """{"oto":"biblioteca","v":1,"at":5,"lists":[],"liked":[]}"""
        assertEquals(emptyList<FollowedArtist>(), LibraryCopy.decode(old)!!.followed)
        assertNull(LibraryCopy.decode(old.dropLast(1) + ""","followed":[{"n":"sin id"}]}"""))
    }

    @Test fun siNoSeLeenValeLaUltimaCopia() = runBlocking {
        val main = store("main")
        val vault = LibraryVault(File(dir, "copias"))
        val prefs = Prefs(main, store("lists"), vault)
        prefs.setFollowed(artist(1), true)
        vault.save(prefs.libraryCopy())
        main.edit { it[stringPreferencesKey("followed_artists")] = "[{\"id\":\"UC1\"" }
        prefs.setFollowed(artist(2), true)
        assertEquals(listOf("UC2", "UC1"), prefs.ids())
    }
}
