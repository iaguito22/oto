package io.github.iaguito22.oto.desktop

import com.sun.jna.platform.win32.Crypt32Util
import io.github.iaguito22.oto.OtoDirs
import io.github.iaguito22.oto.account.SecretBox
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Con qué se cifra la sesión de YouTube en este ordenador; null si no hay nada (macOS). */
internal fun desktopSecrets(): SecretBox? {
    val os = System.getProperty("os.name").orEmpty()
    return when {
        os.startsWith("Windows", true) -> WindowsSecrets
        os.startsWith("Linux", true) -> LinuxSecrets()
        else -> null
    }
}

/** DPAPI: solo se abre con esta cuenta de Windows y en este equipo. No pregunta nada. */
internal object WindowsSecrets : SecretBox {
    private const val NO_UI = 1 // CRYPTPROTECT_UI_FORBIDDEN
    // No es un secreto: separa estos datos de los de otras apps.
    private val ENTROPY = "oto-session".toByteArray()

    override fun seal(plain: ByteArray): ByteArray = Crypt32Util.cryptProtectData(plain, ENTROPY, NO_UI, "Oto", null)
    override fun open(sealed: ByteArray, patient: Boolean): ByteArray = Crypt32Util.cryptUnprotectData(sealed, ENTROPY, NO_UI, null)
}

/**
 * En Linux, una clave al azar guardada en el llavero (GNOME Keyring, KWallet, KeePassXC…) con `secret-tool`, y con ella
 * AES-GCM. Sin llavero o sin `secret-tool`, la sesión se guarda sin cifrar, como hasta ahora.
 */
internal class LinuxSecrets(
    private val lastFailure: () -> Long = { OtoDirs.keyValue("oto_secret").getLong("failedAt") },
    private val rememberFailure: (Long) -> Unit = { OtoDirs.keyValue("oto_secret").putLong("failedAt", it) },
    private val now: () -> Long = System::currentTimeMillis,
    private val tool: (args: List<String>, input: String?, waitMs: Long) -> Result = ::secretTool,
) : SecretBox {
    /** [code] null: no está instalado o no contestó a tiempo. */
    internal class Result(val code: Int?, val output: String)

    @Volatile private var cached: ByteArray? = null

    override fun seal(plain: ByteArray): ByteArray? {
        val key = cached ?: lookup(QUICK_MS) ?: createKey() ?: return null
        val nonce = ByteArray(NONCE_BYTES).also(SecureRandom()::nextBytes)
        return nonce + cipher(Cipher.ENCRYPT_MODE, key, nonce).doFinal(plain)
    }

    override fun open(sealed: ByteArray, patient: Boolean): ByteArray? {
        val key = cached ?: lookup(if (patient) PATIENT_MS else QUICK_MS) ?: return null
        return cipher(Cipher.DECRYPT_MODE, key, sealed.copyOf(NONCE_BYTES)).doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
    }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)) }

    private fun lookup(waitMs: Long): ByteArray? {
        val r = tool(listOf("lookup") + ATTRIBUTES, null, waitMs)
        if (r.code != 0) return null
        return runCatching { Base64.getDecoder().decode(r.output.trim()) }.getOrNull()?.takeIf { it.size == KEY_BYTES }?.also { cached = it }
    }

    private fun createKey(): ByteArray? {
        // Guardar puede abrir la ventana del llavero. Si se cancela, no se insiste en cada arranque.
        if (now() - lastFailure() < RETRY_MS) return null
        val fresh = ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes)
        tool(listOf("store", "--label=Oto: sesión de YouTube Music") + ATTRIBUTES, Base64.getEncoder().encodeToString(fresh), PATIENT_MS)
        // Lo que vale es lo que el llavero devuelve, no lo que dice haber guardado.
        return lookup(QUICK_MS)?.takeIf { it.contentEquals(fresh) } ?: run { cached = null; rememberFailure(now()); null }
    }

    private companion object {
        val ATTRIBUTES = listOf("application", "oto", "type", "session-key")
        const val KEY_BYTES = 32
        const val NONCE_BYTES = 12
        const val QUICK_MS = 2_500L
        const val PATIENT_MS = 120_000L
        const val RETRY_MS = 30L * 24 * 3600_000
    }
}

private fun secretTool(args: List<String>, input: String?, waitMs: Long): LinuxSecrets.Result = runCatching {
    val p = ProcessBuilder(listOf("secret-tool") + args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    p.outputStream.use { if (input != null) it.write(input.toByteArray()) }
    if (!p.waitFor(waitMs, TimeUnit.MILLISECONDS)) { p.destroyForcibly(); return@runCatching LinuxSecrets.Result(null, "") }
    LinuxSecrets.Result(p.exitValue(), p.inputStream.bufferedReader().readText())
}.getOrElse { LinuxSecrets.Result(null, "") }
