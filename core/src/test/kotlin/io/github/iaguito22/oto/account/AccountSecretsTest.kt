package io.github.iaguito22.oto.account

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.metrolist.innertube.YouTube
import io.github.iaguito22.oto.TestPrefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch

/** La cookie de YouTube no queda legible en el disco, y cifrarla nunca te echa de tu cuenta. */
class AccountSecretsTest {
    private val testPrefs = TestPrefs("oto-cuenta")
    private val scope get() = testPrefs.scope
    private val file = File(testPrefs.dir, "cuenta.preferences_pb")
    private val store = testPrefs.store("cuenta")
    private val prefs = testPrefs.prefs()
    private val key = stringPreferencesKey("session")
    private val plain = """{"cookie":"SAPISID=inventada","visitorData":"v","dataSyncId":"d","authUser":"0","name":"Prueba"}"""

    private open class Box : SecretBox {
        override fun seal(plain: ByteArray): ByteArray? = ByteArray(plain.size) { (plain[it].toInt() xor 0x5a).toByte() }
        override fun open(sealed: ByteArray, patient: Boolean): ByteArray? = seal(sealed)
    }

    private fun account(box: SecretBox?) = Account(prefs, scope, store, secrets = box)
    private suspend fun stored() = store.data.first()[key]

    /**
     * Espera a la sesión cifrada y a que esté en su archivo: DataStore la enseña antes de sustituirlo, y mientras tanto puede
     * no existir. Otra edición, aunque no cambie nada, espera a que acabe la anterior.
     */
    private suspend fun untilSealed() = withTimeout(10_000) {
        while (stored()?.startsWith("oto1:") != true) delay(10)
        store.edit { }
    }

    @After fun close() {
        YouTube.cookie = null; YouTube.dataSyncId = null; YouTube.useLoginForBrowse = false
        testPrefs.close()
    }

    @Test fun theOldSessionIsEncryptedWithoutSigningInAgain() = runBlocking {
        store.edit { it[key] = plain }
        assertEquals("SAPISID=inventada", account(Box()).restore()?.cookie)
        untilSealed()
        assertFalse("la cookie ya no se lee en el archivo", "SAPISID" in file.readBytes().toString(Charsets.ISO_8859_1))
        val again = account(Box())
        assertEquals("SAPISID=inventada", again.restore()?.cookie)
        assertEquals("Prueba", again.session.value?.name)
        assertFalse(again.locked.value)
    }

    @Test fun withoutAWorkingKeyringNothingChanges() = runBlocking {
        val none = object : Box() { override fun seal(plain: ByteArray): ByteArray? = null }
        val liar = object : Box() { override fun open(sealed: ByteArray, patient: Boolean): ByteArray? = null }
        val broken = object : Box() { override fun seal(plain: ByteArray): ByteArray? = error("sin llavero") }
        for (box in listOf(null, none, liar, broken)) {
            store.edit { it[key] = plain }
            assertNotNull(account(box).restore())
            delay(150)
            assertEquals(plain, stored())
        }
    }

    @Test fun aLockedKeyringKeepsTheSessionAndOpensItLater() = runBlocking {
        store.edit { it[key] = plain }
        account(Box()).restore()
        untilSealed()
        val sealed = stored()

        val unlocked = CountDownLatch(1)
        val a = account(object : Box() {
            override fun open(sealed: ByteArray, patient: Boolean): ByteArray? { if (!patient) return null; unlocked.await(); return super.open(sealed, true) }
        })
        assertNull(a.restore())
        assertTrue(a.locked.value)
        assertEquals("no se borra", sealed, stored())
        unlocked.countDown()
        withTimeout(5_000) { a.session.first { it != null } }
        withTimeout(5_000) { a.locked.first { !it } }
        assertEquals("SAPISID=inventada", YouTube.cookie)
    }
}
