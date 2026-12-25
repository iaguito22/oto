package io.github.iaguito22.oto.account

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.metrolist.innertube.InnerTube
import com.metrolist.innertube.YouTube
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.Prefs
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/** Traer varias listas de la cuenta a la vez da lo mismo que de una en una. YouTube simulado: nada sale a la red. */
class CloudImportTest {
    private val dir = Files.createTempDirectory("oto-traer").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listWrites = AtomicInteger()
    private fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope) { File(dir, "$name.preferences_pb") }
    private val lists = store("lists").let { real ->
        object : DataStore<Preferences> by real {
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                listWrites.incrementAndGet()
                return real.updateData(transform)
            }
        }
    }
    private val prefs = Prefs(store("main"), lists)
    private val cloud = Cloud(prefs, Account(prefs, scope, store("account")).also { runBlocking { it.signIn(Session("SAPISID=simulada", "visitante", "", "0")) } }, scope)

    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val now = AtomicInteger()
    private val peak = AtomicInteger()
    private val descriptions = HashMap<String, String>()
    /** Lo que pasa antes de contestar a una página («PL3» o «PL3+», la segunda): un código de error, o null si va bien. */
    private var before: suspend (String) -> HttpStatusCode? = { null }

    private fun song(id: String) = """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Tema $id"}]}}},
        {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Artista"}]}}}],"playlistItemData":{"playlistSetVideoId":"S$id","videoId":"$id"},
        "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://x/$id","width":60,"height":60}]},"thumbnailCrop":"MUSIC_THUMBNAIL_CROP_UNSPECIFIED","thumbnailScale":"MUSIC_THUMBNAIL_SCALE_ASPECT_FIT"}}}}"""
    private fun more(token: String) = """{"continuationItemRenderer":{"trigger":"CONTINUATION_TRIGGER_ON_ITEM_SHOWN","continuationEndpoint":{"continuationCommand":{"token":"$token","request":"CONTINUATION_REQUEST_TYPE_BROWSE"}}}}"""
    private fun firstPage(id: String) = """{"responseContext":{},"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicResponsiveHeaderRenderer":{
        "title":{"runs":[{"text":"Lista $id"}]},"buttons":[],"description":{"musicDescriptionShelfRenderer":{"description":{"runs":[{"text":"${descriptions[id].orEmpty()}"}]}}}}}]}}}}],
        "secondaryContents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[${song("$id-a")},${song("$id-b")},${more("SIGUE_${id}_")}]}}]}}}}}"""
    private val library get() = """{"responseContext":{},"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"gridRenderer":{"items":[${(0 until 12).joinToString(",") {
        """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"Lista $it"}]},"subtitle":{"runs":[{"text":"Yo"}]},"aspectRatio":"MUSIC_TWO_ROW_ITEM_THUMBNAIL_ASPECT_RATIO_SQUARE","menu":{"menuRenderer":{"items":[]}},"navigationEndpoint":{"browseEndpoint":{"browseId":"VLPL$it",
        "browseEndpointContextSupportedConfigs":{"browseEndpointContextMusicConfig":{"pageType":"MUSIC_PAGE_TYPE_PLAYLIST"}}}},"thumbnailRenderer":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://x","width":60,"height":60}]}}}}}""" }}]}}]}}}}]}}}"""

    private val client = HttpClient(MockEngine { request ->
        val text = (request.body as? TextContent)?.text.orEmpty() + request.url
        val token = Regex("SIGUE_(\\w+?)_").find(text)?.groupValues?.get(1)
        val id = Regex("\"browseId\":\"VL(\\w+)\"").find(text)?.groupValues?.get(1)
        val page = token?.let { "$it+" } ?: id ?: "biblioteca"
        asked += page
        peak.accumulateAndGet(now.incrementAndGet(), ::maxOf)
        try {
            val error = before(page)
            respond(
                when {
                    error != null -> """{"error":{"code":${error.value}}}"""
                    token != null -> """{"responseContext":{},"onResponseReceivedActions":[{"appendContinuationItemsAction":{"continuationItems":[${song("$token-b")},${song("$token-c")}]}}]}"""
                    id != null -> firstPage(id)
                    else -> library
                },
                error ?: HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"),
            )
        } finally { now.decrementAndGet() }
    }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }) } }

    // El YouTube de verdad, con el transporte simulado.
    private val tube = YouTube::class.java.getDeclaredField("innerTube").apply { isAccessible = true }.get(YouTube)
    private val fields = listOf("httpClient", "innerTubeX").map { InnerTube::class.java.getDeclaredField(it).apply { isAccessible = true } }
    private val real = fields.map { it.get(tube) }
    private val cookie = YouTube.cookie
    init { InnerTube(client).let { mock -> fields.forEach { it.set(tube, it.get(mock)) } }; YouTube.cookie = "SAPISID=simulada" }

    @After fun close() = runBlocking {
        fields.forEachIndexed { i, f -> f.set(tube, real[i]) }
        YouTube.cookie = cookie
        client.close(); scope.coroutineContext[Job]!!.cancelAndJoin(); dir.deleteRecursively(); Unit
    }

    private val order = listOf(7, 2, 9, 0, 4, 11, 1, 5).map { "PL$it" }
    private suspend fun import(ids: List<String> = order) = cloud.choose(CloudSelection(imports = ids.toCollection(LinkedHashSet())))
    private suspend fun stored() = prefs.storedPlaylists().map { it.from!!.removePrefix("youtube:") to it.songs.map { s -> s.id } }
    private fun whole(id: String) = id to listOf("$id-a", "$id-b", "$id-c")

    @Test fun mismoOrdenYMismasCancionesSinRepetirPaginas() = runBlocking {
        // Las primeras, las más lentas: acaban al revés de como se piden.
        before = { delay(if (it.startsWith("PL7") || it.startsWith("PL2")) 60 else 5); null }
        import()
        assertEquals(order.map(::whole), stored())
        assertEquals(order.map { "Lista ${it.drop(2)}" }, prefs.storedPlaylists().map { it.name })
        assertEquals("cada página, una vez", (order + order.map { "$it+" } + "biblioteca").sorted(), asked.sorted())
        assertTrue("${peak.get()} a la vez", peak.get() in 2..CLOUD_READERS)
        assertEquals(order.toSet(), CloudSelection.decode(prefs.cloudSelection.first())!!.imports)
    }

    @Test fun lasCopiasDeOtoVuelvenConSuIdYSuCarpeta() = runBlocking {
        descriptions["PL2"] = OTO_LIST_NOTE + ListMeta("mia", "Viajes", null).encode()
        descriptions["PL9"] = OTO_LIST_NOTE + ListMeta("liked", null, null).encode()
        import(listOf("PL7", "PL2", "PL9", "LM", "PL0"))
        assertEquals(listOf("youtube:PL7", "mia", YOUTUBE_LIKES_LIST_ID, "youtube:PL0"), prefs.storedPlaylists().map { it.id })
        assertEquals("Viajes", prefs.storedPlaylists()[1].folder)
        assertEquals(setOf("Viajes"), prefs.folders.first())
        assertEquals(whole("PL9").second, prefs.liked.first { it.isNotEmpty() }.map { it.id })
        val saved = JSONObject(prefs.cloud()!!).getJSONObject("lists")
        assertEquals(setOf("mia", "liked"), saved.keySet())
        assertEquals("PL2", saved.getJSONObject("mia").getString("yt"))
        assertEquals(3, saved.getJSONObject("mia").getJSONArray("ids").length())
    }

    @Test fun conUn429QueSigueEntranLasAnterioresEnteras() = runBlocking {
        before = { if (it == "PL0") HttpStatusCode.TooManyRequests else null }
        val error = runCatching { import() }.exceptionOrNull()
        assertEquals("No se pudo leer «Lista 0»", error?.message)
        assertEquals(CloudState.Failed("No se pudo leer «Lista 0»"), cloud.state.value)
        assertEquals(order.take(3).map(::whole), stored())
        assertNull("la selección no queda dada por buena", prefs.cloudSelection.first())
        before = { null }
        import()
        assertEquals("al repetir, completas y sin duplicar", order.map(::whole), stored())
    }

    @Test fun cortadaAMitadDeUnaListaNoSeGuardaAMedias() = runBlocking {
        prefs.createPlaylist("Mía")
        before = { if (it == "PL9+") throw IOException("cortada") else null }
        val error = runCatching { import() }.exceptionOrNull()
        assertTrue("$error", generateSequence(error) { it.cause }.any { it is IOException })
        assertEquals(listOf("Mía", "Lista 7", "Lista 2"), prefs.storedPlaylists().map { it.name })
        assertEquals(order.take(2).map(::whole).map { it.second }, prefs.storedPlaylists().drop(1).map { l -> l.songs.map { it.id } })
    }

    @Test fun un429AMitadDeUnaListaTampoco() = runBlocking {
        before = { if (it == "PL9+") HttpStatusCode.TooManyRequests else null }
        assertTrue(runCatching { import() }.isFailure)
        assertEquals(order.take(2).map(::whole), stored())
    }

    @Test fun conUn429PasajeroSigueDeUnaEnUnaYLasTraeTodas() = runBlocking {
        // YouTube limita mientras haya más de una a la vez; yendo de una en una, contesta.
        var limits = 0
        before = { page ->
            delay(20)
            if (page != "biblioteca" && (limits > 0 || page == "PL9+") && now.get() > 1) { limits++; HttpStatusCode.TooManyRequests } else null
        }
        import()
        assertTrue("ha limitado", limits > 0)
        assertEquals(order.map(::whole), stored())
        assertEquals(order.toSet(), CloudSelection.decode(prefs.cloudSelection.first())!!.imports)
    }

    @Test fun unCortePasajeroTampocoLoEstropea() = runBlocking {
        // Falla con todos los reintentos de InnerTube, hasta que la lista se vuelve a leer desde el principio.
        before = { if (it == "PL0+" && asked.count { p -> p == "PL0" } < 2) throw IOException("cortada") else null }
        import()
        assertEquals("se volvió a leer una vez", 2, asked.count { it == "PL0" })
        assertEquals(order.map(::whole), stored())
    }

    @Test fun conTodoLimitadoNoSeGuardaNadaYSaleElMismoError() = runBlocking {
        prefs.createPlaylist("Mía")
        before = { if (it == "biblioteca") null else HttpStatusCode.TooManyRequests }
        assertEquals("No se pudo leer «Lista 7»", runCatching { import() }.exceptionOrNull()?.message)
        assertEquals(listOf("Mía"), prefs.storedPlaylists().map { it.name })
        assertTrue("solo se insiste con la primera: $asked", asked.count { it != "biblioteca" } <= CLOUD_READERS * 3 + 3)
    }

    @Test fun lasRepeticionesTambienCuentanParaElLimite() = runBlocking {
        // Ninguna contesta en segundo y medio: InnerTube pide otra igual por cada una.
        before = { if (it.endsWith("+") || it == "biblioteca") null else { delay(1_900); null } }
        import(order.take(4))
        assertEquals(order.take(4).map(::whole), stored())
        assertTrue("hubo repeticiones: $asked", asked.count { !it.endsWith("+") } > 5)
        assertEquals(CLOUD_REQUESTS, peak.get())
    }

    @Test fun trasUnFalloSigueDeUnoEnUnoSinRepetirLoLeido() = runBlocking {
        val reads = Collections.synchronizedList(ArrayList<Int>())
        val written = ArrayList<Int>()
        val busy = AtomicInteger()
        var failed = false
        var together = 0
        readAhead((0 until 20).toList(), read = {
            reads += it
            val n = busy.incrementAndGet()
            try {
                if (failed) together = maxOf(together, n)
                if (it == 5 && !failed) { delay(5); failed = true; error("no") }
                delay(if (it == 4) 500 else 1); it
            } finally { busy.decrementAndGet() }
        }) { written += it }
        assertEquals((0 until 20).toList(), written)
        assertEquals("de uno en uno", 1, together)
        assertTrue("lo ya leído no se repite: $reads", (0..3).all { n -> reads.count { it == n } == 1 } && reads.size <= 20 + CLOUD_READERS)
    }

    @Test fun siVuelveAFallarSaleSuErrorConLosAnterioresGuardados() = runBlocking {
        val written = ArrayList<Int>()
        val reads = AtomicInteger()
        val error = runCatching {
            readAhead((0 until 100).toList(), read = { reads.incrementAndGet(); if (it == 1) error("no") else { delay(50); it } }) { written += it }
        }.exceptionOrNull()
        assertEquals("no", error?.message)
        assertEquals(listOf(0), written)
        assertTrue("${reads.get()} lecturas", reads.get() <= CLOUD_READERS + 2)
    }

    @Test fun loQueYaEstaLeidoSeGuardaDeUnaVez() = runBlocking {
        // El primero no acaba hasta que empieza el último: entonces solo pueden faltar los que se están leyendo.
        val last = CompletableDeferred<Unit>()
        val writes = ArrayList<List<Int>>()
        readAhead((0 until 100).toList(), read = { if (it == 0) last.await() else if (it == 99) last.complete(Unit); it }) { writes += it }
        assertEquals((0 until 100).toList(), writes.flatten())
        assertTrue("${writes.map { it.size }}", writes.first().size > 100 - CLOUD_READERS)

        val before = listWrites.get()
        importCloudPlaylists(prefs, order.map { LocalPlaylist("youtube:$it", it, emptyList(), "youtube:$it") })
        assertEquals("una escritura para todas", 1, listWrites.get() - before)
        assertEquals(order, prefs.storedPlaylists().map { it.name })
    }
}
