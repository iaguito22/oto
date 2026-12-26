package io.github.iaguito22.oto.remote

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.iaguito22.oto.Prefs
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidReplicaTest {
    /** Con el org.json de Android sale el mismo resumen que en el PC (`digestIsTheOneAndroidGets`, en :core). */
    @Test fun digestMatchesTheDesktop() = runBlocking {
        assertEquals("aquí manda el org.json de Android", "\"a\\/b\"", JSONObject.quote("a/b"))
        val dir = Files.createTempDirectory("oto-android-replica").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            fun store(name: String) = PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") })
            val replica = LibraryReplica(Prefs(store("a"), store("b")), File(dir, "r.json"))
            replica.merge(JSONObject(SHARED_RECORDS))
            assertEquals(SHARED_DIGEST, replica.digest())
        } finally { scope.cancel(); dir.deleteRecursively() }
    }

    private companion object {
        const val SHARED_RECORDS = """{"[\"folders\",\"Rock/Pop\"]":{"t":5,"d":"pc","v":true},"[\"folders\",\"80\\u2019s\"]":{"t":6,"d":"pc","v":true},"[\"liked\",\"a\"]":{"t":7,"d":"pc","v":{"id":"a","title":"Uno / dos – “tres” </b>","artist":"Ñu","artwork":"https://lh3.googleusercontent.com/a=w544-h544"}}}"""
        const val SHARED_DIGEST = "d809a8e1c1d529a826b69ffd1581301410865c9ae3ef24d8b2b2998b044637c4"
    }
}
