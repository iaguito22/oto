package io.github.iaguito22.oto

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import java.io.Closeable
import java.io.File
import java.nio.file.Files

/** Fixture de [Prefs] sobre un directorio temporal que siempre se borra al cerrar. */
class TestPrefs(prefix: String = "oto-test-prefs") : Closeable {
    val dir: File = Files.createTempDirectory(prefix).toFile()
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun store(name: String): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { File(dir, "$name.preferences_pb") })

    fun prefs(name: String = "main", listsName: String = if (name == "main") "lists" else "$name-lists"): Prefs =
        Prefs(store(name), store(listsName))

    suspend fun closeAndJoin() {
        try {
            scope.coroutineContext[Job]?.cancelAndJoin()
        } finally {
            dir.deleteRecursively()
        }
    }

    override fun close() {
        try {
            scope.cancel()
        } finally {
            dir.deleteRecursively()
        }
    }
}

suspend fun <T> withTestPrefs(prefix: String = "oto-test-prefs", block: suspend TestPrefs.() -> T): T {
    val fixture = TestPrefs(prefix)
    return try {
        fixture.block()
    } finally {
        fixture.closeAndJoin()
    }
}
