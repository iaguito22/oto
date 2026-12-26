package io.github.iaguito22.oto.remote

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import io.github.iaguito22.oto.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

class LibraryReplicaTest {
    @Test fun concurrentSongsMergeAndDeletionSurvivesReconnect()=runBlocking {
        withTestPrefs("oto-replica") {
            val a=prefs("a");val b=prefs("b")
            val ra=LibraryReplica(a,File(dir,"a.json"));val rb=LibraryReplica(b,File(dir,"b.json"))
            val list=a.createPlaylist("Compartida",Heard("one","Uno","Artista",null))
            rb.merge(ra.export());ra.merge(rb.export())
            a.addToPlaylist(list,Heard("two","Dos","Artista",null))
            b.addToPlaylist(list,Heard("three","Tres","Artista",null))
            val ea=ra.export();val eb=rb.export();ra.merge(eb);rb.merge(ea)
            assertEquals(setOf("one","two","three"),a.playlists.first().single().songs.map{it.id}.toSet())
            assertEquals(a.playlists.first(),b.playlists.first())
            a.removeFromPlaylist(list,"one");rb.merge(ra.export());ra.merge(rb.export())
            assertFalse(b.playlists.first().single().songs.any{it.id=="one"})
            assertEquals(ra.digest(),rb.digest())
            val restarted=LibraryReplica(a,File(dir,"a.json"));assertEquals(ra.digest(),restarted.digest())
        }
    }
    @Test fun receivedSnapshotDoesNotOverwriteAnEditMadeDuringReception()=runBlocking {
        withTestPrefs("oto-replica-cas") {
            val prefs=prefs()
            val id=prefs.createPlaylist("Antes")
            val baseline=prefs.linkedLibrarySnapshot()
            prefs.renamePlaylist(id,"Edición local reciente")
            val accepted=prefs.applyLinkedLibrary(baseline,baseline.lists,emptyList(),emptySet(),emptySet(),emptySet())
            assertFalse(accepted)
            assertEquals("Edición local reciente",prefs.linkedLibrarySnapshot().lists.single().name)
        }
    }

    /** Lo que calculan las versiones publicadas: si cambia un byte, el otro dispositivo pide la biblioteca una y otra vez. */
    private fun publishedDigest(entries: JSONObject): String {
        fun canonical(v: Any?): String = when (v) {
            null, JSONObject.NULL -> "null"
            is JSONObject -> v.keySet().sorted().joinToString(", ", "{", "}") { JSONObject.quote(it) + ":" + canonical(v.get(it)) }
            is JSONArray -> (0 until v.length()).joinToString(", ", "[", "]") { canonical(v.get(it)) }
            is String -> JSONObject.quote(v)
            else -> v.toString()
        }
        return MessageDigest.getInstance("SHA-256").digest(canonical(entries).toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private val pieces = listOf("", "a", "\"", "\\", "/", "</b>", "<<//", "ñ á", "\u007f\u0085\u00a0", "\u2013 “x” €", "日本語", "😀🎵", "\n\t\r\b\u000c\u0001", "null", " ", "x\u0000y", "a, b: {c}[d]")
    private fun Random.text() = (0..nextInt(4)).joinToString("") { pieces[nextInt(pieces.size)] }
    private fun Random.song(): Heard { val n = nextInt(40); val r = Random(n); return Heard("id$n", r.text(), r.text(), r.text().ifEmpty { null }, r.text().ifEmpty { null }) }

    private class Device(val dir: File, scope: CoroutineScope, val name: String) {
        val prefs = Prefs(PreferenceDataStoreFactory.create(scope=scope,produceFile={File(dir,"$name.preferences_pb")}),PreferenceDataStoreFactory.create(scope=scope,produceFile={File(dir,"$name-lists.preferences_pb")}))
        val file = File(dir, "$name.json")
        var replica = LibraryReplica(prefs, file)
    }

    private suspend fun Random.edit(p: Prefs) {
        val lists = p.linkedLibrarySnapshot().lists
        val id = lists.randomOrNull(this)?.id
        when (nextInt(11)) {
            0, 1 -> p.toggleLike(song())
            2 -> { val s = song(); p.toggleLike(s); p.toggleLike(s) }
            3 -> p.setLikedAll(List(3) { song() }, nextBoolean())
            4 -> p.createPlaylist(text(), List(nextInt(5)) { song() })
            5 -> if (id != null) p.addToPlaylist(id, song())
            6 -> lists.randomOrNull(this)?.let { l -> l.songs.firstOrNull()?.let { p.removeFromPlaylist(l.id, it.id) } }
            7 -> if (id != null) p.renamePlaylist(id, text())
            8 -> if (id != null) p.moveToFolder(id, text())
            9 -> if (id != null) p.togglePin(id)
            10 -> if (lists.size > 2 && id != null) p.deletePlaylist(id)
        }
    }

    @Test fun digestAndFileMatchPublishedVersionsAfterRandomEdits()=runBlocking {
        val dir=Files.createTempDirectory("oto-replica-random").toFile()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
        try {
            var conflicts=0
            repeat(6) { seed ->
                val r=Random(seed)
                val a=Device(dir,scope,"a$seed");val b=Device(dir,scope,"b$seed")
                repeat(25) { step ->
                    for (d in listOf(a,b)) {
                        repeat(1+r.nextInt(2)) { r.edit(d.prefs) }
                        val digest=d.replica.digest()
                        assertEquals("$seed/$step",publishedDigest(d.replica.export()),digest)
                        // Lo que leería una versión anterior del archivo: cada registro, igual.
                        val saved=JSONObject(d.file.readText())
                        assertEquals(publishedDigest(d.replica.export()),publishedDigest(saved.getJSONObject("entries")))
                        // Comparar solo lo cambiado deja lo mismo que comparar la biblioteca entera al arrancar (tras recibir, arrancar puede volver a fechar un orden).
                        if (step<4) assertEquals("$seed/$step",digest,LibraryReplica(d.prefs,d.file.copyTo(File(dir,"otra.json"),true)).digest())
                    }
                    if (step%4==3) {
                        val ea=JSONObject(a.replica.export().toString());val eb=JSONObject(b.replica.export().toString())
                        a.replica.merge(eb);b.replica.merge(ea)
                        assertEquals("$seed/$step",a.replica.digest(),b.replica.digest())
                        val sa=a.prefs.linkedLibrarySnapshot();val sb=b.prefs.linkedLibrarySnapshot()
                        assertEquals(sa.likes,sb.likes)
                        assertEquals(sa.lists.associateBy{it.id},sb.lists.associateBy{it.id})
                        if (a.replica.notice.value!=null) {
                            conflicts++
                            assertEquals(a.replica.notice.value,LibraryReplica(a.prefs,a.file).also{it.digest()}.notice.value)
                            assertTrue(JSONObject(a.file.readText()).getJSONObject("conflicts").length()>0)
                        }
                        if (r.nextBoolean()) a.replica=LibraryReplica(a.prefs,a.file)
                    }
                }
            }
            assertTrue("hubo conflictos de nombre, carpeta u orden",conflicts>0)
        } finally {scope.cancel(); dir.deleteRecursively()}
    }

    /** Si el archivo no llega a escribirse, el borrado sigue decidido en los ajustes: ni se pierde ni vuelve la canción. */
    @Test fun deletionsSurviveACutWhileWritingTheReplica()=runBlocking {
        val dir=Files.createTempDirectory("oto-replica-cut").toFile()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
        try {
            val a=Device(dir,scope,"a");val b=Device(dir,scope,"b")
            val one=Heard("1","Una","Artista",null);val two=Heard("2","Dos","Artista",null)
            a.prefs.setLikedAll(listOf(one,two),true)
            val kept=a.prefs.createPlaylist("Se queda",listOf(one,two));val gone=a.prefs.createPlaylist("Se borra",listOf(one))
            b.replica.merge(a.replica.export());a.replica.merge(b.replica.export())
            val before=a.file.readText()
            a.prefs.setLiked(one,false);a.prefs.removeFromPlaylist(kept,"1");a.prefs.deletePlaylist(gone)
            // Una carpeta con el nombre del temporal: la escritura falla antes de sustituir el archivo.
            val block=File(a.file.path+".tmp").apply{mkdirs();resolve("x").writeText("")}
            assertTrue(runCatching{a.replica.digest()}.isFailure)
            assertEquals(before,a.file.readText())
            block.deleteRecursively()
            // Otro arranque, con lo último que se llegó a guardar.
            a.replica=LibraryReplica(a.prefs,a.file)
            a.replica.merge(b.replica.export());b.replica.merge(a.replica.export())
            for (d in listOf(a,b)) {
                val now=d.prefs.linkedLibrarySnapshot()
                assertEquals(listOf("2"),now.likes.map{it.id})
                assertEquals(listOf("Se queda"),now.lists.map{it.name})
                assertEquals(listOf("2"),now.lists.single().songs.map{it.id})
            }
            assertEquals(a.replica.digest(),b.replica.digest())
        } finally {scope.cancel(); dir.deleteRecursively()}
    }

    private fun wire(o: JSONObject) = JSONObject(o.toString())
    /** Una versión anterior no mira lo que ya se tiene: contesta con todo. */
    private fun old(command: JSONObject) = JSONObject().put("action", command.getString("action"))
    private suspend fun state(d: Device) = d.prefs.linkedLibrarySnapshot().let { s ->
        listOf(s.lists.associateBy { it.id }, s.likes, s.likeChanges, s.folders, s.pinned, s.flipped)
    }

    @Test fun mergingOnlyWhatDiffersIsTheSameAsMergingEverything()=runBlocking {
        val dir=Files.createTempDirectory("oto-replica-partial").toFile()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
        try {
            var sent=0;var total=0;var conflicts=0
            repeat(8) { seed ->
                val r=Random(seed)
                val a=Device(dir,scope,"a$seed");val b=Device(dir,scope,"b$seed")
                repeat(8) { r.edit(a.prefs) };repeat(4) { r.edit(b.prefs) }
                repeat(5) { round ->
                    // Cambios en los dos a la vez: Me gusta, borrados, listas borradas en uno y editadas en el otro…
                    repeat(r.nextInt(5)) { r.edit(a.prefs) };repeat(1+r.nextInt(4)) { r.edit(b.prefs) }
                    a.replica=LibraryReplica(a.prefs,a.file);a.replica.digest()
                    // Un gemelo de «a» recibe todo, como de una versión anterior.
                    val twin=Device(dir,scope,"t$seed-$round")
                    val s=a.prefs.linkedLibrarySnapshot()
                    assertTrue(twin.prefs.applyLinkedLibrary(twin.prefs.linkedLibrarySnapshot(),s.lists,s.likes,s.folders,s.pinned,s.flipped,s.likeChanges))
                    a.file.copyTo(twin.file);assertEquals(a.replica.digest(),twin.replica.digest())
                    val part=wire(b.replica.answer(wire(a.replica.request())));val full=wire(b.replica.answer(old(a.replica.request())))
                    assertEquals(publishedDigest(b.replica.export()),publishedDigest(full))
                    sent+=part.length();total+=full.length()
                    a.replica.merge(part);twin.replica.merge(full)
                    assertEquals("$seed/$round",twin.replica.digest(),a.replica.digest())
                    assertEquals("$seed/$round",state(twin),state(a))
                    assertEquals(twin.replica.notice.value==null,a.replica.notice.value==null)
                    val saved=listOf(a,twin).map{JSONObject(it.file.readText()).optJSONObject("conflicts")}
                    assertEquals(publishedDigest(saved[1]?:JSONObject()),publishedDigest(saved[0]?:JSONObject()))
                    if (saved[0]!=null) conflicts++
                    b.replica.merge(wire(a.replica.answer(wire(b.replica.request()))))
                    assertEquals(a.replica.digest(),b.replica.digest())
                    assertEquals("nada que mandar",0,a.replica.answer(b.replica.request()).length())
                }
            }
            assertTrue(conflicts>0);assertTrue("$sent de $total",sent<total*3/4)
        } finally {scope.cancel(); dir.deleteRecursively()}
    }

    @Test fun oneHeartSendsAHandfulOfEntriesEvenWithOlderVersionsAround()=runBlocking {
        val dir=Files.createTempDirectory("oto-replica-one").toFile()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
        try {
            val a=Device(dir,scope,"a");val b=Device(dir,scope,"b")
            a.prefs.addLikedAll(List(3000){Heard("id$it","Canción $it","Artista",null)})
            b.replica.merge(a.replica.answer(wire(b.replica.request())))
            a.prefs.setLiked(Heard("id7","Canción 7","Artista",null),false)
            val part=a.replica.answer(wire(b.replica.request()))
            assertTrue("${part.length()} registros",part.length() in 1..60)
            b.replica.merge(wire(part))
            assertEquals(a.replica.digest(),b.replica.digest());assertFalse(b.prefs.linkedLibrarySnapshot().likes.any{it.id=="id7"})
            // Una pregunta que no se entiende se contesta con todo.
            for (have in listOf("no es base64 ñ","AAAA","AAAAAAAAAAAA","")) assertEquals(3000,a.replica.answer(JSONObject().put("have",have)).length())
        } finally {scope.cancel(); dir.deleteRecursively()}
    }

    /** Un Oto anterior de Android nunca da el mismo resumen: sin recordar el último unido, el PC lo pedía todo con cada estado. */
    @Test fun aDigestAlreadyMergedIsNotAskedAgainUntilItChanges()=runBlocking {
        val dir=Files.createTempDirectory("oto-replica-pull").toFile()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
        try {
            val pc=Device(dir,scope,"pc");val phone=Device(dir,scope,"phone");var asked=0
            suspend fun state(cut: Boolean = false)=pc.replica.pull("android"+phone.replica.digest()) { asked++;if (cut) error("Conexión interrumpida");phone.replica.answer(wire(it)) }
            phone.prefs.setLiked(Heard("1","Una","Artista",null),true)
            repeat(5){state()};assertEquals(2,asked)
            // Un cambio propio lo recoge el otro.
            pc.prefs.setLiked(Heard("2","Dos","Artista",null),true)
            repeat(5){state()};assertEquals(2,asked)
            phone.prefs.setLiked(Heard("1","Una","Artista",null),false)
            // Un corte a mitad no lo da por unido: se vuelve a pedir.
            assertTrue(runCatching{state(cut=true)}.isFailure)
            assertTrue(pc.prefs.linkedLibrarySnapshot().likes.any{it.id=="1"})
            repeat(5){state()};assertEquals(5,asked)
            assertEquals(listOf("2"),pc.prefs.linkedLibrarySnapshot().likes.map{it.id})
        } finally {scope.cancel(); dir.deleteRecursively()}
    }

    private class FailingStore(private val store: DataStore<Preferences>) : DataStore<Preferences> by store {
        var failures = 0
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            if (failures > 0) { failures--;throw java.io.IOException("Archivo ocupado") }
            return store.updateData(transform)
        }
    }

    /** Lo recibido que no llegó a los ajustes se aplica después, aunque los resúmenes ya coincidan. */
    @Test fun aMergeThatCouldNotBeSavedIsAppliedOnTheNextState()=runBlocking {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
        try {
            for (failing in listOf("lists","main")) for (restart in listOf(false,true)) {
                val case="$failing, reinicio $restart"
                val dir=Files.createTempDirectory("oto-replica-unapplied").toFile()
                try {
                    fun store(name: String)=FailingStore(PreferenceDataStoreFactory.create(scope=scope,produceFile={File(dir,"$name.preferences_pb")}))
                    val main=store("main");val lists=store("lists");val prefs=Prefs(main,lists)
                    var here=LibraryReplica(prefs,File(dir,"here.json"));val other=Device(dir,scope,"other");var asked=0
                    suspend fun pull()=here.pull(other.replica.digest()) { asked++;other.replica.answer(wire(it)) }
                    val one=Heard("1","Una","Artista",null);val two=Heard("2","Dos","Artista",null);val three=Heard("3","Tres","Artista",null)
                    val list=other.prefs.createPlaylist("Lista",listOf(one,two));other.prefs.setLikedAll(listOf(one,two),true)
                    pull();assertEquals(1,asked)
                    prefs.setLiked(three,true);other.replica.merge(wire(here.export()))
                    other.prefs.addToPlaylist(list,three);other.prefs.removeFromPlaylist(list,"1");other.prefs.setLiked(one,false)
                    (if (failing=="lists") lists else main).failures=1
                    assertTrue(case,runCatching{pull()}.isFailure);here.digest()
                    if (restart) here=LibraryReplica(prefs,File(dir,"here.json"))
                    val before=asked
                    repeat(5){pull()}
                    // Tras un reinicio con la mitad aplicada, los resúmenes difieren tras el delta (1 incremental + 1 completa).
                    assertTrue(case,asked-before<=(if (restart) 2 else 0))
                    other.replica.merge(wire(here.export()));pull()
                    for (p in listOf(prefs,other.prefs)) {
                        val now=p.linkedLibrarySnapshot()
                        assertEquals(case,setOf("2","3"),now.lists.single().songs.map{it.id}.toSet())
                        assertEquals(case,setOf("2","3"),now.likes.map{it.id}.toSet())
                    }
                    assertEquals(case,other.replica.digest(),here.digest())
                } finally { dir.deleteRecursively() }
            }
        } finally {scope.cancel()}
    }

    @Test fun digestMismatchAfterDeltaTriggersSingleFullResyncWithoutLoop()=runBlocking {
        val dir=Files.createTempDirectory("oto-replica-fallback").toFile()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
        try {
            val here=Device(dir,scope,"here");val other=Device(dir,scope,"other")
            val one=Heard("1","Una","Artista",null);val two=Heard("2","Dos","Artista",null)
            other.prefs.setLiked(one,true)
            val calls=ArrayList<Boolean>()
            suspend fun pull(remoteDigest: String)=here.replica.pull(remoteDigest) { cmd ->
                val hasHave=cmd.has("have")
                calls+=hasHave
                // Simula una colisión de cubos en la respuesta incremental: devuelve vacío.
                if (hasHave) JSONObject() else wire(other.replica.export())
            }
            val d1=other.replica.digest()
            repeat(5){pull(d1)}
            // Exactamente 1 incremental + 1 completa; sin bucle en los siguientes estados.
            assertEquals(listOf(true,false),calls)
            assertEquals(listOf("1"),here.prefs.linkedLibrarySnapshot().likes.map{it.id})
            assertEquals(d1,here.replica.digest())
            // Si el resumen sigue distinto incluso tras la completa (p. ej. escape \/ de un Android anterior),
            // también para tras una sola vuelta atrás.
            other.prefs.setLiked(two,true)
            calls.clear()
            val d2="android"+other.replica.digest()
            repeat(5){pull(d2)}
            assertEquals(listOf(true,false),calls)
            assertEquals(setOf("1","2"),here.prefs.linkedLibrarySnapshot().likes.map{it.id}.toSet())
        } finally {scope.cancel(); dir.deleteRecursively()}
    }

    /** Compatibilidad con Oto 2.5.0: el par ignora `have` y contesta siempre con la biblioteca completa. */
    @Test fun compatibleWithLegacyPeerThatAlwaysRepliesFullLibrary()=runBlocking {
        val dir=Files.createTempDirectory("oto-replica-legacy").toFile()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
        try {
            val here=Device(dir,scope,"here");val legacy=Device(dir,scope,"legacy")
            val one=Heard("1","Una","Artista",null);val two=Heard("2","Dos","Artista",null)
            val list=legacy.prefs.createPlaylist("Clásica",listOf(one))
            legacy.prefs.setLiked(one,true)
            var asked=0
            suspend fun pullFromLegacy()=here.replica.pull(legacy.replica.digest()) { cmd ->
                assertEquals("library",cmd.getString("action"))
                asked++
                wire(legacy.replica.export())
            }
            repeat(5){pullFromLegacy()}
            assertEquals(1,asked)
            assertEquals(legacy.replica.digest(),here.replica.digest())
            assertEquals(listOf("1"),here.prefs.linkedLibrarySnapshot().lists.single().songs.map{it.id})
            // Oto 2.5.0 también entiende lo que exporta la réplica nueva tras un borrado local.
            here.prefs.addToPlaylist(list,two);here.prefs.removeFromPlaylist(list,"1");here.prefs.setLiked(one,false)
            legacy.replica.merge(wire(here.replica.export()))
            assertEquals(here.replica.digest(),legacy.replica.digest())
            assertEquals(listOf("2"),legacy.prefs.linkedLibrarySnapshot().lists.single().songs.map{it.id})
            assertTrue(legacy.prefs.linkedLibrarySnapshot().likes.isEmpty())
        } finally {scope.cancel(); dir.deleteRecursively()}
    }

    /** Si deja de coincidir con el org.json del escritorio, un Oto Desktop anterior pediría la biblioteca sin parar. */
    @Test fun textIsEscapedLikeThePublishedDesktop() {
        fun mine(s: String)=buildString { quoteJson(s) }
        for (c in Char.MIN_VALUE..Char.MAX_VALUE) for (s in listOf("$c","<$c","a${c}/b","$c$c")) if (mine(s)!=JSONObject.quote(s)) fail("U+%04x".format(c.code))
        repeat(2000) { val t=Random(it).text(); assertEquals(JSONObject.quote(t),mine(t)) }
    }

    /** El mismo contenido y el mismo resumen que comprueba `AndroidReplicaTest` con el org.json de Android. */
    @Test fun digestIsTheOneAndroidGets()=runBlocking {
        withTestPrefs("oto-replica-shared") {
            val replica=LibraryReplica(prefs(),File(dir,"r.json"))
            replica.merge(JSONObject(SHARED_RECORDS))
            assertEquals(publishedDigest(replica.export()),replica.digest())
            assertEquals(SHARED_DIGEST,replica.digest())
        }
    }

    /** Un Oto anterior de Android escribía `Rock\/Pop` y `80’s` en la clave: para el PC era otro registro y la carpeta volvía. */
    @Test fun aFolderWithASlashFromAnOlderAndroidStaysDeleted()=runBlocking {
        fun android(o: JSONObject)=JSONObject().also { out -> o.keySet().forEach { k -> out.put(JSONArray(k).let { a -> a.joinToString(",","[","]") { "\""+it.toString().replace("/","\\/")+"\"" } },o.get(k)) } }
        for (name in listOf("Rock/Pop","80’s","Normal")) withTestPrefs("oto-replica-slash") {
            val pc=prefs("pc");val phone=prefs("phone")
            val rpc=LibraryReplica(pc,File(dir,"pc.json"));var rphone=LibraryReplica(phone,File(dir,"phone.json"))
            phone.createFolder(name);rpc.merge(wire(android(rphone.export())))
            assertEquals(setOf(name),pc.folders.first())
            // El archivo que dejó la versión anterior se lee con la clave de ahora.
            val file=File(dir,"phone.json");val saved=JSONObject(file.readText())
            file.writeText(saved.put("entries",android(saved.getJSONObject("entries"))).toString())
            rphone=LibraryReplica(phone,file);assertEquals(rpc.digest(),rphone.digest())
            pc.ungroup(name);rphone.merge(wire(rpc.export()));rpc.merge(wire(rphone.export()))
            assertEquals(name,emptySet<String>(),phone.folders.first());assertEquals(name,emptySet<String>(),pc.folders.first())
            assertEquals(rpc.digest(),rphone.digest())
        }
    }

    private companion object {
        const val SHARED_RECORDS = """{"[\"folders\",\"Rock/Pop\"]":{"t":5,"d":"pc","v":true},"[\"folders\",\"80\\u2019s\"]":{"t":6,"d":"pc","v":true},"[\"liked\",\"a\"]":{"t":7,"d":"pc","v":{"id":"a","title":"Uno / dos – “tres” </b>","artist":"Ñu","artwork":"https://lh3.googleusercontent.com/a=w544-h544"}}}"""
        const val SHARED_DIGEST = "d809a8e1c1d529a826b69ffd1581301410865c9ae3ef24d8b2b2998b044637c4"
    }
}
