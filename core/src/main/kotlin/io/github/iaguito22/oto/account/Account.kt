package io.github.iaguito22.oto.account

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.metrolist.innertube.YouTube
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.util.Base64

/** Lo que hace falta para hablar con YouTube Music como tú: las cookies de la sesión y quién eres. */
data class Session(
    val cookie: String,
    val visitorData: String,
    val dataSyncId: String,
    val authUser: String,
    val name: String = "",
    val email: String? = null,
    val photo: String? = null,
)

internal fun sameKnownAccount(previous: Session?, incoming: Session): Boolean =
    previous != null && previous.dataSyncId.isNotBlank() && previous.dataSyncId == incoming.dataSyncId && previous.authUser == incoming.authUser

private val SESSION = stringPreferencesKey("session")

/** Delante de una sesión cifrada con [SecretBox]; sin esto, es el JSON de siempre. */
private const val SEALED = "oto1:"

/**
 * Tu cuenta de YouTube Music, si has entrado. Con ella la portada y la radio salen de tus gustos (el «algoritmo»), lo
 * que oyes cuenta en tu historial de YouTube. Los Me gusta de Oto permanecen separados. Sin ella, Oto
 * funciona igual, pero como un visitante.
 */
class Account(
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val accountStore: DataStore<Preferences> = OtoDirs.dataStore("oto_account"),
    private val onClearWebCookies: (suspend () -> Unit)? = null,
    private val secrets: SecretBox? = null,
) {
    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session.asStateFlow()

    /** Hay una sesión guardada que no se puede abrir (el llavero está bloqueado o no contesta). No se borra. */
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** Al arrancar, antes de la primera petición: si no, la portada saldría anónima. */
    fun restore(): Session? {
        val raw = runCatching { runBlocking { accountStore.data.first()[SESSION] } }.getOrNull()
        val s = raw?.let { read(it, patient = false) }
        apply(s)
        if (raw != null && s == null && isSealed(raw)) unlockLater(raw)
        // Las de antes están sin cifrar. Cifrar puede pedir algo a quien usa el equipo: no se espera.
        if (raw != null && s != null && !isSealed(raw) && secrets != null) scope.launch(Dispatchers.IO) { protect(raw) }
        return s
    }

    private fun unlockLater(raw: String) {
        _locked.value = true
        scope.launch(Dispatchers.IO) {
            val s = read(raw, patient = true) ?: return@launch
            // Mientras tanto puede haber entrado con otra cuenta o haber salido.
            if (_session.value == null && accountStore.data.first()[SESSION] == raw) apply(s)
            _locked.value = false
        }
    }

    private suspend fun protect(raw: String) {
        val sealed = write(raw)
        if (isSealed(sealed)) accountStore.edit { if (it[SESSION] == raw) it[SESSION] = sealed }
    }

    private fun isSealed(stored: String) = stored.startsWith(SEALED)

    /** Cifrado si se puede y si se comprueba que luego se abre: quedarse sin sesión es peor que no cifrarla. */
    private fun write(plain: String): String {
        val box = secrets ?: return plain
        val bytes = plain.toByteArray()
        return runCatching {
            box.seal(bytes)?.takeIf { box.open(it, patient = false)?.contentEquals(bytes) == true }
        }.onFailure { Timber.w("No se pudo cifrar la sesión: %s", it.javaClass.simpleName) }
            .getOrNull()?.let { SEALED + Base64.getEncoder().encodeToString(it) } ?: plain
    }

    private fun read(stored: String, patient: Boolean): Session? {
        if (!isSealed(stored)) return decode(stored)
        return runCatching { secrets?.open(Base64.getDecoder().decode(stored.removePrefix(SEALED)), patient) }
            .onFailure { Timber.w("No se pudo abrir la sesión: %s", it.javaClass.simpleName) }
            .getOrNull()?.let { decode(String(it)) }
    }

    suspend fun signIn(s: Session) {
        if (!sameKnownAccount(_session.value, s)) {
            prefs.setCloudSelection(null)
            prefs.setCloud(null)
        }
        apply(s)
        // Con la sesión puesta, YouTube dice quién eres.
        val info = withContext(Dispatchers.IO) { YouTube.accountInfo() }.getOrNull()
        val full = s.copy(name = info?.name.orEmpty(), email = info?.email, photo = info?.thumbnailUrl)
        _session.value = full
        _locked.value = false
        val stored = withContext(Dispatchers.IO) { write(encode(full)) }
        accountStore.edit { it[SESSION] = stored }
    }

    suspend fun signOut() {
        accountStore.edit { it.remove(SESSION) }
        _locked.value = false
        prefs.clearLikesSent()
        onClearWebCookies?.invoke()
        apply(null)
        // Sin cuenta, otra vez un visitante con su visitorData.
        withContext(Dispatchers.IO) { YouTube.visitorData() }.onSuccess { YouTube.visitorData = it }
    }

    // Con el cerrojo de VisitorIdentity: una identidad de visitante que llega a la vez no pisa la de la sesión.
    private fun apply(s: Session?) = synchronized(YouTube) {
        YouTube.cookie = s?.cookie
        YouTube.dataSyncId = s?.dataSyncId
        YouTube.authUser = s?.authUser ?: "0"
        if (s != null) YouTube.visitorData = s.visitorData
        // La portada y la radio («next») van con la cuenta solo si esto está puesto.
        YouTube.useLoginForBrowse = s != null
        _session.value = s
    }

    private fun encode(s: Session) = JSONObject()
        .put("cookie", s.cookie).put("visitorData", s.visitorData).put("dataSyncId", s.dataSyncId).put("authUser", s.authUser)
        .put("name", s.name).put("email", s.email).put("photo", s.photo)
        .toString()

    private fun decode(t: String): Session? = runCatching {
        val o = JSONObject(t)
        Session(
            o.getString("cookie"), o.getString("visitorData"), o.getString("dataSyncId"), o.optString("authUser", "0"),
            o.optString("name"), o.optString("email").ifEmpty { null }, o.optString("photo").ifEmpty { null },
        )
    }.getOrNull()

}
