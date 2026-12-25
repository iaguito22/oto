package io.github.iaguito22.oto.report

import android.content.Context
import android.os.Build
import android.os.Process
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import io.github.iaguito22.oto.BuildConfig
import timber.log.Timber
import java.io.File
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Lo que se adjunta a un reporte: los últimos mensajes de Oto (Timber, también en la versión sin depurar, solo en
 * memoria), el logcat del propio proceso y el último cierre inesperado. Nada sale del móvil hasta que se envía.
 */
object ReportLog {
    private const val KEEP = 1500
    private val lines = ArrayDeque<String>(KEEP)
    private val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT)
    private const val CRASH_FILE = "ultimo_cierre.txt"

    /** Un árbol de Timber que guarda los mensajes en memoria. Timber solo formatea si hay árbol: el coste es poco. */
    private object Tree : Timber.Tree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            val p = when (priority) { Log.VERBOSE -> 'V'; Log.DEBUG -> 'D'; Log.INFO -> 'I'; Log.WARN -> 'W'; Log.ERROR -> 'E'; else -> 'A' }
            val line = "${synchronized(time) { time.format(Date()) }} $p ${tag ?: "Oto"}: $message" +
                (t?.let { "\n" + Log.getStackTraceString(it) }.orEmpty())
            synchronized(lines) {
                if (lines.size >= KEEP) lines.removeFirst()
                lines.addLast(line)
            }
        }
    }

    fun install(context: Context) {
        Timber.plant(Tree)
        val crash = File(context.filesDir, CRASH_FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                crash.writeText("${synchronized(time) { time.format(Date()) }} · Oto ${BuildConfig.VERSION_NAME} · hilo ${thread.name}\n${Log.getStackTraceString(e)}")
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** El último cierre inesperado, si lo hubo. */
    fun lastCrash(context: Context): String? = File(context.filesDir, CRASH_FILE).takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }

    /** Tras mandarlo, no se vuelve a adjuntar. */
    fun forgetCrash(context: Context) { File(context.filesDir, CRASH_FILE).delete() }

    /** Sin limpiar: [io.github.iaguito22.oto.report.BugReport.body] la limpia al montar el issue. Hace E/S: fuera del hilo de la pantalla. */
    fun collect(): String {
        val own = synchronized(lines) { lines.joinToString("\n") }
        val system = runCatching {
            // Una app puede leer el logcat de su propio proceso sin permisos.
            val p = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", "2500", "--pid", Process.myPid().toString())
                .redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().use { it.readText() }
            p.waitFor(3, TimeUnit.SECONDS)
            text
        }.getOrElse { "(no se pudo leer el logcat: ${it.javaClass.simpleName})" }
        return buildString {
            append("── Sistema (logcat de Oto) ──\n").append(system.trimEnd())
            if (own.isNotEmpty()) append("\n\n── Oto ──\n").append(own)
        }
    }

    /** Versión de Oto, de Android y modelo del móvil: lo mínimo para reproducir un fallo. */
    fun about(context: Context): List<String> = listOf(
        "Oto ${BuildConfig.VERSION_NAME} (${context.packageName})",
        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "${Build.MANUFACTURER} ${Build.MODEL}",
    )
}

/**
 * El token de GitHub de quien reporta, cifrado con una clave del Keystore de Android que no sale del móvil.
 * Solo sirve para crear issues en el repositorio de Oto.
 */
class GitHubToken(context: Context) {
    private val prefs = context.getSharedPreferences("oto_github", Context.MODE_PRIVATE)

    val login: String? get() = prefs.getString("login", null)

    fun get(): String? = runCatching {
        val data = prefs.getString("token", null) ?: return null
        val iv = Base64.decode(prefs.getString("iv", null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance(AES)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        String(c.doFinal(Base64.decode(data, Base64.NO_WRAP)))
    }.getOrNull()

    fun save(token: String, login: String) {
        val c = Cipher.getInstance(AES)
        c.init(Cipher.ENCRYPT_MODE, key())
        val data = c.doFinal(token.toByteArray())
        prefs.edit()
            .putString("token", Base64.encodeToString(data, Base64.NO_WRAP))
            .putString("iv", Base64.encodeToString(c.iv, Base64.NO_WRAP))
            .putString("login", login)
            .apply()
    }

    fun clear() = prefs.edit().clear().apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    private companion object {
        const val ALIAS = "oto_github"
        const val AES = "AES/GCM/NoPadding"
    }
}
