package io.github.iaguito22.oto.account

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.metrolist.innertube.InnerTube
import com.metrolist.innertube.YouTube
import io.github.iaguito22.oto.Heard
import io.github.iaguito22.oto.LocalPlaylist
import io.github.iaguito22.oto.Prefs
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

class CloudEditTest {
    private val dir = Files.createTempDirectory("oto-ediciones").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope) { dir.resolve("$name.preferences_pb") }
    private val prefs = Prefs(store("main"), store("lists"))
    private val cloud = Cloud(prefs, Account(prefs, scope, store("account")), scope)
    private val posts = mutableListOf<List<String>>()
    private var reject = false
    private val client = HttpClient(MockEngine { request ->
        assertEquals(HttpMethod.Post, request.method)
        assertTrue(request.url.encodedPath.endsWith("/browse/edit_playlist"))
        val actions = JSONObject((request.body as TextContent).text).getJSONArray("actions")
        posts += List(actions.length()) { actions.getJSONObject(it).getString("action") }
        respond(if (reject) "STATUS_FAILED" else "STATUS_SUCCEEDED")
    }) { install(ContentNegotiation) { json() } }

    private val tube = YouTube::class.java.getDeclaredField("innerTube").apply { isAccessible = true }.get(YouTube)
    private val fields = listOf("httpClient", "innerTubeX").map { InnerTube::class.java.getDeclaredField(it).apply { isAccessible = true } }
    private val real = fields.map { it.get(tube) }
    init {
        val mock = InnerTube(client)
        fields.forEach { it.set(tube, it.get(mock)) }
        YouTube.cookie = "SAPISID=prueba"
    }

    @After fun close() = runBlocking {
        fields.forEachIndexed { i, field -> field.set(tube, real[i]) }
        client.close()
        scope.coroutineContext[Job]!!.cancelAndJoin()
        dir.deleteRecursively()
        Unit
    }

    // Ejecutar una vuelta sin esperar al debounce ni arrancar el bucle de reintentos.
    private suspend fun sync(): Unit = suspendCoroutineUninterceptedOrReturn { continuation ->
        val method = Cloud::class.java.getDeclaredMethod("sync", CloudSelection::class.java, Continuation::class.java)
        method.isAccessible = true
        try {
            method.invoke(cloud, CloudSelection(exports = setOf("lista")), continuation)
        } catch (e: InvocationTargetException) {
            // Si sync falla antes de suspenderse, la reflexión envuelve el error.
            throw e.targetException
        }
    }

    private suspend fun prepare(count: Int, remove: Boolean = false, rename: Boolean = false, folder: String? = null) {
        val meta = ListMeta("lista", null, null).encode()
        val ids = if (remove) """["vieja"]""" else "[]"
        prefs.setCloud("""{"lists":{"lista":{"yt":"PL1","n":"Lista","ids":$ids,"m":"$meta"}}}""")
        val songs = List(count) { Heard("id$it", "Tema", "Artista", null) }
        val list = LocalPlaylist("lista", if (rename) "Nueva" else "Lista", songs, folder = folder)
        prefs.restore(listOf(list), emptySet(), emptySet(), emptySet())
        // restore escribe en DataStore antes de que el flujo compartido publique la lista.
        withTimeout(10_000) { prefs.playlists.first { it.singleOrNull() == list } }
    }

    @Test fun unaAlta() = runBlocking {
        prepare(1)
        sync()
        assertEquals(listOf(listOf("ACTION_ADD_VIDEO")), posts)
        sync()
        assertEquals(1, posts.size)
    }

    @Test fun altasPorLotes() = runBlocking {
        prepare(101)
        sync()
        assertEquals(listOf(100, 1), posts.map { it.size })
    }

    @Test fun bajasYMetadatosAntesDeLasAltas() = runBlocking {
        prepare(1, remove = true, rename = true, folder = "Rock")
        sync()
        assertEquals(listOf(
            listOf("ACTION_SET_PLAYLIST_NAME", "ACTION_SET_PLAYLIST_DESCRIPTION", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID"),
            listOf("ACTION_ADD_VIDEO"),
        ), posts)
    }

    @Test fun soloCambioDeCarpeta() = runBlocking {
        prepare(0, folder = "Rock")
        sync()
        assertEquals(listOf(listOf("ACTION_SET_PLAYLIST_DESCRIPTION")), posts)
    }

    @Test fun soloCambioDeNombre() = runBlocking {
        prepare(0, rename = true)
        sync()
        assertEquals(listOf(listOf("ACTION_SET_PLAYLIST_NAME")), posts)
    }

    @Test fun unaBajaRechazadaDetieneLasAltas() = runBlocking {
        prepare(1, remove = true)
        val before = prefs.cloud()
        reject = true
        val error = runCatching { sync() }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("STATUS_FAILED"))
        assertEquals(before, prefs.cloud())
        assertEquals(listOf(listOf("ACTION_REMOVE_VIDEO_BY_VIDEO_ID")), posts)
    }

    @Test fun unAltaRechazadaNoSeGuarda() = runBlocking {
        prepare(1)
        val before = prefs.cloud()
        reject = true
        val error = runCatching { sync() }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("STATUS_FAILED"))
        assertEquals(before, prefs.cloud())
        assertEquals(listOf(listOf("ACTION_ADD_VIDEO")), posts)
    }
}
