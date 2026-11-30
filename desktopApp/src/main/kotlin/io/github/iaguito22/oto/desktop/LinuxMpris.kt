package io.github.iaguito22.oto.desktop

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.TypeRef
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusProperties
import org.freedesktop.dbus.annotations.DBusProperty
import org.freedesktop.dbus.annotations.DBusProperty.Access
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant
import timber.log.Timber

/*
 * MPRIS (https://specifications.freedesktop.org/mpris-spec/latest/) con dbus-java. Solo se carga en Linux,
 * desde MprisHub; las reglas (estado → propiedades, órdenes → reproductor) están en MprisModel.kt.
 */

internal interface MprisStringList : TypeRef<List<String>>
internal interface MprisMetadataMap : TypeRef<Map<String, Variant<*>>>

@DBusInterfaceName("org.mpris.MediaPlayer2")
@DBusProperties(
    DBusProperty(name = "CanQuit", type = Boolean::class, access = Access.READ),
    DBusProperty(name = "CanRaise", type = Boolean::class, access = Access.READ),
    DBusProperty(name = "HasTrackList", type = Boolean::class, access = Access.READ),
    DBusProperty(name = "Identity", type = String::class, access = Access.READ),
    DBusProperty(name = "DesktopEntry", type = String::class, access = Access.READ),
    DBusProperty(name = "SupportedUriSchemes", type = MprisStringList::class, access = Access.READ),
    DBusProperty(name = "SupportedMimeTypes", type = MprisStringList::class, access = Access.READ),
)
internal interface MprisRootInterface : DBusInterface {
    fun Raise()
    fun Quit()
}

@DBusInterfaceName("org.mpris.MediaPlayer2.Player")
@DBusProperties(
    DBusProperty(name = "PlaybackStatus", type = String::class, access = Access.READ),
    DBusProperty(name = "LoopStatus", type = String::class, access = Access.READ_WRITE),
    DBusProperty(name = "Rate", type = Double::class, access = Access.READ_WRITE),
    DBusProperty(name = "Shuffle", type = Boolean::class, access = Access.READ_WRITE),
    DBusProperty(name = "Metadata", type = MprisMetadataMap::class, access = Access.READ),
    DBusProperty(name = "Volume", type = Double::class, access = Access.READ_WRITE),
    DBusProperty(name = "Position", type = Long::class, access = Access.READ),
    DBusProperty(name = "MinimumRate", type = Double::class, access = Access.READ),
    DBusProperty(name = "MaximumRate", type = Double::class, access = Access.READ),
    DBusProperty(name = "CanGoNext", type = Boolean::class, access = Access.READ),
    DBusProperty(name = "CanGoPrevious", type = Boolean::class, access = Access.READ),
    DBusProperty(name = "CanPlay", type = Boolean::class, access = Access.READ),
    DBusProperty(name = "CanPause", type = Boolean::class, access = Access.READ),
    DBusProperty(name = "CanSeek", type = Boolean::class, access = Access.READ),
    DBusProperty(name = "CanControl", type = Boolean::class, access = Access.READ),
)
internal interface MprisPlayerInterface : DBusInterface {
    fun Next()
    fun Previous()
    fun Pause()
    fun PlayPause()
    fun Stop()
    fun Play()
    fun Seek(offset: Long)
    fun SetPosition(trackId: DBusPath, position: Long)
    fun OpenUri(uri: String)

    /** La posición saltó (en microsegundos). */
    class Seeked(path: String, val position: Long) : DBusSignal(path, position)
}

internal fun MprisValue.variant(): Variant<*> = when (this) {
    is MprisValue.Text -> Variant(value)
    is MprisValue.Texts -> Variant(value, "as")
    is MprisValue.Path -> Variant(DBusPath(value))
    is MprisValue.Int64 -> Variant(value)
    is MprisValue.Real -> Variant(value)
    is MprisValue.Flag -> Variant(value)
    is MprisValue.Dict -> Variant(value.mapValues { it.value.variant() }, "a{sv}")
}

/** El objeto /org/mpris/MediaPlayer2: lee de [source] y le pasa las órdenes. Público en bytecode: dbus-java lo invoca por reflexión. */
internal class MprisObject(private val source: MprisSource) : MprisRootInterface, MprisPlayerInterface, Properties {
    private val control get() = source.controller
    override fun getObjectPath() = Mpris.OBJECT_PATH

    override fun Raise() = control.raise()
    override fun Quit() = control.quit()
    override fun Next() = control.next()
    override fun Previous() = control.previous()
    override fun Pause() = control.pause()
    override fun PlayPause() = control.playPause()
    override fun Stop() = control.stop()
    override fun Play() = control.play()
    override fun Seek(offset: Long) = control.seek(offset)
    override fun SetPosition(trackId: DBusPath, position: Long) = control.setPosition(trackId.path, position)
    override fun OpenUri(uri: String) = throw DBusExecutionException("Oto no abre URI por MPRIS")

    fun properties(name: String): Map<String, MprisValue> = when (name) {
        Mpris.ROOT -> Mpris.rootProperties()
        Mpris.PLAYER -> Mpris.playerProperties(source.media, source.artUrl, source.positionMs())
        else -> throw DBusExecutionException("Interfaz desconocida: $name")
    }

    @Suppress("UNCHECKED_CAST")
    override fun <A : Any?> Get(interfaceName: String, propertyName: String): A =
        (properties(interfaceName)[propertyName] ?: throw DBusExecutionException("Propiedad desconocida: $interfaceName.$propertyName")).variant() as A

    override fun GetAll(interfaceName: String): Map<String, Variant<*>> = properties(interfaceName).mapValues { it.value.variant() }

    override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) {
        val raw = (value as? Variant<*>)?.value ?: value
        if (interfaceName != Mpris.PLAYER) throw DBusExecutionException("Propiedad de solo lectura: $interfaceName.$propertyName")
        when (propertyName) {
            "LoopStatus" -> control.setLoopStatus(raw as String)
            "Shuffle" -> control.setShuffle(raw as Boolean)
            "Volume" -> control.setVolume((raw as Number).toDouble())
            "Rate" -> Unit // Solo 1.0: se acepta y se ignora, como permite la especificación.
            else -> throw DBusExecutionException("Propiedad de solo lectura: $interfaceName.$propertyName")
        }
    }
}

/** Conexión al bus con el nombre pedido. Se cierra (y suelta el nombre) al salir de Oto. */
internal class LinuxMpris private constructor(
    private val connection: DBusConnection,
    private val source: MprisSource,
    val busName: String,
) : MprisPublisher {
    private var lastPlayer: Map<String, MprisValue>? = null
    private var lastSample: Mpris.Sample? = null

    @Synchronized override fun refresh() {
        val player = Mpris.playerProperties(source.media, source.artUrl, source.positionMs())
        val changes = Mpris.changed(lastPlayer, player)
        lastPlayer = player
        if (changes.isEmpty()) return
        connection.sendMessage(Properties.PropertiesChanged(Mpris.OBJECT_PATH, Mpris.PLAYER, changes.mapValues { it.value.variant() }, emptyList()))
    }

    @Synchronized override fun tick() {
        val media = source.media
        val sample = Mpris.Sample(media?.id, source.positionMs(), System.nanoTime() / 1_000_000, media?.playing == true)
        if (Mpris.jumped(lastSample, sample)) connection.sendMessage(MprisPlayerInterface.Seeked(Mpris.OBJECT_PATH, Mpris.micros(sample.positionMs)))
        lastSample = sample
    }

    @Synchronized override fun close() {
        runCatching { connection.releaseBusName(busName) }.onFailure { Timber.w(it, "MPRIS: no se pudo soltar %s", busName) }
        runCatching { connection.unExportObject(Mpris.OBJECT_PATH) }
        connection.disconnect()
    }

    companion object {
        /** Lanzado sin DBUS_SESSION_BUS_ADDRESS (algunos lanzadores): el bus de systemd en $XDG_RUNTIME_DIR/bus. */
        private fun sessionBusFallback(): String? {
            if (!System.getenv("DBUS_SESSION_BUS_ADDRESS").isNullOrBlank()) return null
            val socket = System.getenv("XDG_RUNTIME_DIR")?.takeIf(String::isNotBlank)?.let { java.io.File(it, "bus") } ?: return null
            return if (socket.exists()) "unix:path=${socket.path}" else null
        }

        /** [address] null: el bus de sesión (DBUS_SESSION_BUS_ADDRESS). Lanza si no hay bus. [configure]: solo tests. */
        fun connect(source: MprisSource, address: String? = null, configure: (DBusConnectionBuilder) -> Unit = {}): LinuxMpris {
            val builder = (address ?: sessionBusFallback())?.let(DBusConnectionBuilder::forAddress) ?: DBusConnectionBuilder.forSessionBus()
            val connection = builder.withShared(false).also(configure).build()
            try {
                connection.exportObject(Mpris.OBJECT_PATH, MprisObject(source))
                // Otro Oto (otro perfil) ya tiene el nombre: la especificación pide un sufijo único.
                val name = try {
                    connection.requestBusName(Mpris.BUS_NAME); Mpris.BUS_NAME
                } catch (_: DBusException) {
                    (Mpris.BUS_NAME + ".instance" + ProcessHandle.current().pid()).also(connection::requestBusName)
                }
                return LinuxMpris(connection, source, name).also { it.refresh() }
            } catch (error: Throwable) {
                runCatching { connection.disconnect() }
                throw error
            }
        }
    }
}

/** Entrada desde MprisHub (solo se llama en Linux). */
internal fun startLinuxMpris(source: MprisSource): MprisPublisher = LinuxMpris.connect(source)
