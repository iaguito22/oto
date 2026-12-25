package io.github.iaguito22.oto.desktop

import com.sun.jna.Function
import timber.log.Timber
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Las opciones de Java según «Ahorro de RAM». El recolector se elige al arrancar Java y el lanzador solo lleva unas: las
 * normales (G1, sin parones). Con el ahorro, G1 gasta más de lo que se quiere ahorrar, y en ese modo Oto no mezcla, que es
 * donde el otro recolector (Serial) se para. Por eso, si el ajuste no casa con las opciones, Oto se vuelve a lanzar a sí
 * mismo nada más empezar, antes de abrir ventanas o el perfil. Cambiar el ajuste vale desde el siguiente arranque.
 *
 * Van por variable de entorno porque Java las pone detrás de las del lanzador y ganan; vale igual en Windows y Linux. Un
 * archivo de opciones ahorraría el relanzamiento, pero si falta, Java no arranca.
 */
internal object JavaMode {
    const val ENV = "_JAVA_OPTIONS"
    const val RELAUNCHED = "OTO_RELANZADO"
    /** Lo primero de las nuestras: a partir de aquí se quitan, también las que dejara otra versión de Oto. */
    private const val MARK = "-Doto.java="
    val SAVER = MARK + "ahorro -XX:-UseG1GC -XX:+UseSerialGC -Xms16m -XX:NewSize=4m -XX:MaxNewSize=8m -XX:MinHeapFreeRatio=8 " +
        "-XX:MaxHeapFreeRatio=15 -XX:CompileThresholdScaling=3.0 -XX:CICompilerCount=2 -XX:ReservedCodeCacheSize=64m " +
        "-XX:MinMetaspaceFreeRatio=5 -XX:MaxMetaspaceFreeRatio=20 -XX:SoftRefLRUPolicyMSPerMB=25"

    /** Lo que tiene que valer [ENV] (vacío: nada), conservando lo que ya tuviera puesto el usuario. */
    fun wanted(current: String?, saver: Boolean): String =
        listOf(theirs(current), if (saver) SAVER else "").filter { it.isNotEmpty() }.joinToString(" ")

    fun theirs(current: String?): String = current.orEmpty().substringBefore(MARK).trim()

    /** El ajuste con el que arrancó este Oto. */
    @Volatile private var started: Boolean? = null
    private val launcher: String? get() = (System.getProperty("oto.launcher") ?: System.getProperty("jpackage.app-path"))?.takeIf { File(it).isFile }

    /** El ajuste ha cambiado y las opciones de Java aún son las de antes (sin lanzador propio no se cambian nunca). */
    fun pending(saver: Boolean, started: Boolean? = this.started, launcher: String? = this.launcher): Boolean =
        launcher != null && started != null && started != saver

    /**
     * Hay que relanzar. Solo una vez por arranque: el relanzado lleva [RELAUNCHED] y se queda como esté, aunque algo le haya
     * cambiado las opciones por el camino.
     */
    fun needed(saver: Boolean, current: String? = System.getenv(ENV), relaunched: String? = System.getenv(RELAUNCHED),
        launcher: String? = this.launcher): Boolean =
        launcher != null && relaunched == null && wanted(current, saver) != current.orEmpty().trim()

    /**
     * El turno de Oto (`desktop.lock`) con las opciones buenas, o null si este proceso tiene que acabar: ya había un Oto
     * abierto, o sigue el relanzado. Primero se mira si hay otro, para que abrir Oto dos veces no arranque Java dos veces.
     */
    fun start(saver: Boolean, args: Array<String>, failsWithinMs: Long = FAILS_WITHIN_MS, acquire: () -> AutoCloseable?): AutoCloseable? {
        started = saver
        val instance = acquire() ?: return null
        val exe = launcher
        if (exe == null || !needed(saver)) return instance
        instance.close()
        return if (relaunched(saver, exe, args, failsWithinMs = failsWithinMs)) null else acquire()
    }

    private const val FAILS_WITHIN_MS = 1_500L

    /** Verdadero si se ha lanzado otro Oto con las opciones buenas y este tiene que acabar. */
    fun relaunched(saver: Boolean, launcher: String, args: Array<String> = emptyArray(), current: String? = System.getenv(ENV), failsWithinMs: Long = FAILS_WITHIN_MS): Boolean = runCatching {
        val process = ProcessBuilder(launcher, *args).inheritIO().apply {
            put(environment(), wanted(current, saver))
            environment()[RELAUNCHED] = "1"
        }.start()
        allowFront(process.pid())
        // Si las opciones no valieran, Java se cierra al momento con error: mejor abrir Oto con las que hay.
        !(process.waitFor(failsWithinMs, TimeUnit.MILLISECONDS) && process.exitValue() != 0)
    }.onFailure {
        val msg = "No se pudo relanzar Oto con las opciones de Java de «Ahorro de RAM»"
        // JavaMode corre antes de ErrorLog.install() / Timber.plant(...), así que dejamos rastro en stderr.
        System.err.println("$msg: ${it.javaClass.simpleName}: ${it.message}")
        Timber.w(it, msg)
    }.getOrDefault(false)

    /** Windows solo deja ponerse delante al proceso que se ha abierto con el clic, que es este: se lo cede al relanzado. */
    private fun allowFront(pid: Long) {
        if (isWindowsDesktop) runCatching { Function.getFunction("user32", "AllowSetForegroundWindow").invokeInt(arrayOf<Any>(pid.toInt())) }
    }

    /**
     * Para los procesos que lanza Oto y acaban en otro Java (el Club largo, o el Oto que abre el instalador): quita lo
     * nuestro, deja lo del usuario y pone detrás [own].
     */
    fun clean(env: MutableMap<String, String>, own: String = "") {
        env.remove(RELAUNCHED)
        put(env, listOf(theirs(env[ENV]), own).filter { it.isNotEmpty() }.joinToString(" "))
    }

    private fun put(env: MutableMap<String, String>, options: String) { if (options.isEmpty()) env.remove(ENV) else env[ENV] = options }
}
