package io.github.iaguito22.oto.desktop

import io.github.iaguito22.oto.LoopMode
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.bin.EmbeddedDBusDaemon
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.connections.transports.TransportBuilder.SaslAuthMode
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.Introspectable
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * MPRIS de verdad sobre un bus D-Bus embebido (dbus-java) por TCP, así corre también en Windows. No prueba lo que
 * solo existe en Linux: encontrar el bus de sesión ni el socket Unix; eso queda para busctl/playerctl a mano.
 */
class LinuxMprisBusTest {
    private lateinit var daemon: EmbeddedDBusDaemon
    private lateinit var address: String
    private val opened = mutableListOf<AutoCloseable>()

    private val anonymous: (DBusConnectionBuilder) -> Unit = { it.transportConfig().configureSasl().withAuthMode(SaslAuthMode.AUTH_ANONYMOUS) }

    private class FakeSource(var current: MprisMedia?, var position: Long = 0) : MprisSource {
        val calls = LinkedBlockingQueue<String>()
        val actions = MprisActions(
            toggle = { calls += "toggle" }, next = { calls += "next" }, previous = { calls += "previous" },
            seek = { calls += "seek $it" }, setShuffle = { calls += "shuffle $it" }, setLoop = { calls += "loop $it" },
            setVolume = { calls += "volume $it" }, raise = { calls += "raise" }, quit = { calls += "quit" },
        )
        override val media get() = current
        override val artUrl get() = current?.let { "file:///tmp/oto/${it.id}.jpg" }
        override val controller = MprisController({ current }, { position }, { actions }, dispatch = { it() })
        override fun positionMs() = position
    }

    private val song = MprisMedia("vid-1_x", "Canción", listOf("Uno", "Dos"), "Disco", "https://lh3/x", 180_000, true, false, LoopMode.All, .4f)

    @Before
    fun startBus() {
        val port = ServerSocket(0).use { it.localPort }
        address = "tcp:host=127.0.0.1,port=$port"
        daemon = EmbeddedDBusDaemon("$address,listen=true").apply { saslAuthMode = SaslAuthMode.AUTH_ANONYMOUS }
        daemon.startInBackgroundAndWait(10_000)
    }

    @After
    fun stopBus() {
        opened.asReversed().forEach { runCatching { it.close() } }
        runCatching { daemon.close() }
    }

    /** El bus embebido a veces corta una conexión recién abierta (fallaba 4 de cada 10 pasadas): solo se reintenta conectar. */
    private fun <T : AutoCloseable> connect(open: () -> T): T {
        var last: DBusException? = null
        repeat(10) { try { return open().also { opened += it } } catch (e: DBusException) { last = e; Thread.sleep(100) } }
        throw last!!
    }
    private fun client(): DBusConnection = connect { DBusConnectionBuilder.forAddress(address).withShared(false).also(anonymous).build() }
    private fun publish(source: MprisSource) = connect { LinuxMpris.connect(source, address, anonymous) }

    @Test
    fun publishesNamePropertiesAndMetadata() {
        val source = FakeSource(song, position = 61_500)
        publish(source)
        val client = client()
        val props = client.getRemoteObject(Mpris.BUS_NAME, Mpris.OBJECT_PATH, Properties::class.java)

        val root = props.GetAll(Mpris.ROOT)
        assertEquals("Oto", root.getValue("Identity").value)
        assertEquals("oto", root.getValue("DesktopEntry").value)
        assertEquals(true, root.getValue("CanRaise").value)

        val player = props.GetAll(Mpris.PLAYER)
        assertEquals("Playing", player.getValue("PlaybackStatus").value)
        assertEquals("Playlist", player.getValue("LoopStatus").value)
        assertEquals("x", player.getValue("Position").sig)
        assertEquals(61_500_000L, player.getValue("Position").value)
        assertEquals("d", player.getValue("Volume").sig)
        assertEquals("a{sv}", player.getValue("Metadata").sig)
        @Suppress("UNCHECKED_CAST")
        val metadata = player.getValue("Metadata").value as Map<String, Variant<*>>
        assertEquals(Mpris.trackId(song.id), (metadata.getValue("mpris:trackid").value as DBusPath).path)
        assertEquals("o", metadata.getValue("mpris:trackid").sig)
        assertEquals(180_000_000L, metadata.getValue("mpris:length").value)
        assertEquals("x", metadata.getValue("mpris:length").sig)
        assertEquals("as", metadata.getValue("xesam:artist").sig)
        assertEquals(listOf("Uno", "Dos"), (metadata.getValue("xesam:artist").value as List<*>).toList())
        assertEquals("Canción", metadata.getValue("xesam:title").value)
        assertEquals("file:///tmp/oto/vid-1_x.jpg", metadata.getValue("mpris:artUrl").value)

        val single: Any = props.Get(Mpris.PLAYER, "PlaybackStatus")
        assertEquals("Playing", (single as? Variant<*>)?.value ?: single)

        val xml = client.getRemoteObject(Mpris.BUS_NAME, Mpris.OBJECT_PATH, Introspectable::class.java).Introspect()
        for (fragment in listOf("org.mpris.MediaPlayer2.Player", "\"PlayPause\"", "\"SetPosition\"", "\"Seeked\"", "\"Metadata\"", "\"PlaybackStatus\"", "\"Raise\"", "type=\"a{sv}\"", "type=\"as\"", "type=\"x\"", "access=\"readwrite\"")) {
            assertTrue("$fragment en la introspección:\n$xml", fragment in xml)
        }
    }

    @Test
    fun methodsAndWritablePropertiesReachThePlayer() {
        val source = FakeSource(song, position = 10_000)
        publish(source)
        val client = client()
        val player = client.getRemoteObject(Mpris.BUS_NAME, Mpris.OBJECT_PATH, MprisPlayerInterface::class.java)
        val props = client.getRemoteObject(Mpris.BUS_NAME, Mpris.OBJECT_PATH, Properties::class.java)
        player.PlayPause()
        player.Next()
        player.Seek(-20_000_000)
        player.SetPosition(DBusPath(Mpris.trackId(song.id)), 90_000_000)
        props.Set(Mpris.PLAYER, "Volume", 0.25)
        props.Set(Mpris.PLAYER, "Shuffle", true)
        props.Set(Mpris.PLAYER, "LoopStatus", "Track")
        client.getRemoteObject(Mpris.BUS_NAME, Mpris.OBJECT_PATH, MprisRootInterface::class.java).Raise()
        val calls = generateSequence { source.calls.poll(5, TimeUnit.SECONDS) }.take(8).toList()
        assertEquals(listOf("toggle", "next", "seek 0", "seek 90000", "volume 0.25", "shuffle true", "loop One", "raise"), calls)
    }

    @Test
    fun signalsOnChangesAndSeeks() {
        val source = FakeSource(song, position = 5_000)
        val mpris = publish(source)
        val client = client()
        val changes = LinkedBlockingQueue<Properties.PropertiesChanged>()
        val seeks = LinkedBlockingQueue<MprisPlayerInterface.Seeked>()
        client.addSigHandler(Properties.PropertiesChanged::class.java) { changes += it }
        client.addSigHandler(MprisPlayerInterface.Seeked::class.java) { seeks += it }

        source.current = song.copy(playing = false)
        mpris.refresh()
        val paused = changes.poll(5, TimeUnit.SECONDS)
        assertNotNull("PropertiesChanged al pausar", paused)
        assertEquals(Mpris.PLAYER, paused.interfaceName)
        assertEquals("Paused", paused.propertiesChanged.getValue("PlaybackStatus").value)
        assertFalse("Position nunca se notifica", paused.propertiesChanged.containsKey("Position"))

        mpris.tick()
        source.position = 120_000
        mpris.tick()
        val seeked = seeks.poll(5, TimeUnit.SECONDS)
        assertNotNull("Seeked al saltar", seeked)
        assertEquals(120_000_000L, seeked.position)
    }

    @Test
    fun secondInstanceGetsUniqueNameAndClosingReleasesIt() {
        val first = publish(FakeSource(song))
        val second = publish(FakeSource(null))
        assertEquals(Mpris.BUS_NAME, first.busName)
        assertEquals(Mpris.BUS_NAME + ".instance" + ProcessHandle.current().pid(), second.busName)
        val bus = client().getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
        assertTrue(bus.NameHasOwner(Mpris.BUS_NAME))
        first.close()
        val deadline = System.nanoTime() + 5_000_000_000
        while (bus.NameHasOwner(Mpris.BUS_NAME) && System.nanoTime() < deadline) Thread.sleep(50)
        assertFalse("al salir de Oto se suelta el nombre", bus.NameHasOwner(Mpris.BUS_NAME))
        second.close()
    }

    /** El transporte que usa la app (socket Unix del JDK). En Linux, además, con la autenticación EXTERNAL del bus real. */
    @Test
    fun nativeUnixSocketTransport() {
        val dir = java.nio.file.Files.createTempDirectory("oto-mpris")
        val unix = "unix:path=${dir.resolve("bus").toString().replace('\\', '/')}"
        val auth: (DBusConnectionBuilder) -> Unit = if (isLinuxDesktop) { _ -> } else anonymous
        EmbeddedDBusDaemon("$unix,listen=true").use { bus ->
            if (!isLinuxDesktop) bus.saslAuthMode = SaslAuthMode.AUTH_ANONYMOUS
            bus.startInBackgroundAndWait(10_000)
            val mpris = LinuxMpris.connect(FakeSource(song), unix, auth).also { opened += it }
            val client = DBusConnectionBuilder.forAddress(unix).withShared(false).also(auth).build().also { opened += it }
            val props = client.getRemoteObject(mpris.busName, Mpris.OBJECT_PATH, Properties::class.java)
            assertEquals("Playing", props.GetAll(Mpris.PLAYER).getValue("PlaybackStatus").value)
        }
        dir.toFile().deleteRecursively()
    }
}
