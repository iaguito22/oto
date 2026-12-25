package io.github.iaguito22.oto.dj

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Con qué intención pone el DJ una canción. */
enum class Kind {
    /** Tuya, de las que llevabas tiempo sin oír. */
    FAMILIAR,

    /** De un artista tuyo, pero no la tienes. */
    DEEP,

    /** De un artista nuevo al que llevan los tuyos. */
    NEW,

    /** Un artista nuevo que une lo que suena con otra parte de lo tuyo: el cambio de tanda. */
    BRIDGE,
}

/**
 * Lo que el DJ recuerda de una sesión a otra: cuánto te quedas con cada [Kind] y desde qué artistas arrancó cada
 * tanda (para no volver a ellos enseguida). Lo que puso, canción a canción, está en [Plays].
 */
class Memory(private val file: File?) {
    private val lock = Any()

    /** Por intención: escucha acumulada y veces, con olvido (ver [decay]). */
    val arms = Kind.entries.associateWithTo(HashMap()) { doubleArrayOf(0.0, 0.0) }

    /** Artista → cuándo fue el centro de una tanda por última vez. */
    val anchors = HashMap<String, Long>()

    /** Nombre (ver [artistKey]) → id de YouTube Music, de los que hubo que buscar. */
    val ids = HashMap<String, String>()

    /** Canción (clave/id) → instante de la última vez que la puso el DJ, para enfriamiento obligatorio. */
    val recentSongs = HashMap<String, Long>()

    init {
        runCatching {
            val o = JSONObject(file?.takeIf { it.exists() }?.readText() ?: return@runCatching)
            o.optJSONObject("arms")?.let { a ->
                for (k in Kind.entries) a.optJSONArray(k.name)?.let { arms[k] = doubleArrayOf(it.getDouble(0), it.getDouble(1)) }
            }
            o.optJSONObject("anchors")?.let { a -> a.keys().forEach { anchors[it] = a.getLong(it) } }
            o.optJSONObject("ids")?.let { a -> a.keys().forEach { ids[it] = a.getString(it) } }
            o.optJSONObject("recent")?.let { a -> a.keys().forEach { recentSongs[it] = a.getLong(it) } }
        }
    }

    /** Cuánto pesa cada sesión anterior: lo de hace semanas cuenta poco y el DJ puede cambiar contigo. */
    fun decay() = synchronized(lock) {
        for (v in arms.values) { v[0] *= DECAY; v[1] *= DECAY }
    }

    fun learn(kind: Kind, reward: Double) = synchronized(lock) {
        arms.getValue(kind).let { it[0] += reward; it[1] += 1 }
    }

    fun rememberSong(track: Track, now: Long) = synchronized(lock) {
        recentSongs[track.key] = now
        recentSongs[track.id] = now
    }

    fun isRecent(track: Track, now: Long, windowMs: Long = RECENT_WINDOW): Boolean = synchronized(lock) {
        val last = maxOf(recentSongs[track.key] ?: 0L, recentSongs[track.id] ?: 0L)
        last > 0L && (now - last) in 0 until windowMs
    }

    /**
     * Guarda en segundo plano. Se llama al pasar de canción, en el hilo principal: pasar a JSON y escribir el
     * fichero ahí daba tirones en el móvil (medido el 20/12). Aquí solo se copia el estado; el resto va en
     * [WRITER], que escribe en orden, así que el fichero acaba con la última copia.
     */
    fun save(now: Long) {
        val f = file ?: return
        val armsCopy: Map<Kind, DoubleArray>
        val anchorsCopy: HashMap<String, Long>
        val idsCopy: HashMap<String, String>
        val recentCopy: HashMap<String, Long>
        synchronized(lock) {
            // Las anclas y canciones recientes de hace más de un mes ya no frenan nada.
            anchors.values.removeAll { now - it > 30 * DAY }
            recentSongs.values.removeAll { now - it > 30 * DAY }
            armsCopy = arms.mapValues { (_, v) -> v.copyOf() }
            anchorsCopy = HashMap(anchors)
            idsCopy = HashMap(ids)
            recentCopy = HashMap(recentSongs)
        }
        WRITER.execute {
            val o = JSONObject()
                .put("arms", JSONObject().apply { armsCopy.forEach { (k, v) -> put(k.name, org.json.JSONArray().put(v[0]).put(v[1])) } })
                .put("anchors", JSONObject(anchorsCopy as Map<*, *>))
                .put("ids", JSONObject(idsCopy as Map<*, *>))
                .put("recent", JSONObject(recentCopy as Map<*, *>))
            runCatching {
                f.parentFile?.mkdirs()
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(o.toString())
                runCatching {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                }.recoverCatching {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }

    /** Espera a que se escriba todo lo guardado hasta ahora. */
    fun flush() {
        WRITER.submit {}.get()
    }

    private companion object {
        const val DECAY = 0.9
        const val RECENT_WINDOW = 21 * DAY
        val WRITER: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "oto-dj-memory").apply { isDaemon = true }
        }
    }
}

const val DAY = 86_400_000L
