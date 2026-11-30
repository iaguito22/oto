package io.github.iaguito22.oto.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.BindException
import java.net.InetSocketAddress
import java.net.ServerSocket

/** El puerto del enlace debe caer en un rango corto y fijo para que una regla de cortafuegos lo cubra (issue #2). */
class LinkPortsTest {
    /** Simula `LocalLink.listen`: falla en los puertos ocupados y devuelve el que abre (0 = uno cualquiera). */
    private fun listener(busy: Set<Int>, tried: MutableList<Int> = mutableListOf()) = { port: Int ->
        tried += port
        if (port in busy) throw BindException("Address already in use")
        if (port == 0) 51234 else port
    }

    @Test fun libreUsaElPrimero() {
        assertEquals(48731, LinkPorts.bind(null, listener(emptySet())))
    }

    @Test fun ocupadoPruebaElRangoAntesDelAleatorio() {
        val tried = mutableListOf<Int>()
        assertEquals(48733, LinkPorts.bind(48731, listener(setOf(48731, 48732), tried)))
        assertEquals(listOf(48731, 48732, 48733), tried)
    }

    @Test fun todoElRangoOcupadoCaeAlAleatorio() {
        val tried = mutableListOf<Int>()
        assertEquals(51234, LinkPorts.bind(null, listener((48731..48740).toSet(), tried)))
        assertEquals((48731..48740).toList() + 0, tried)
    }

    @Test fun conservaElGuardadoSiEstaEnElRango() {
        // El móvil ya lo tiene en su QR: si sigue libre, no cambia.
        assertEquals(48735, LinkPorts.bind(48735, listener(emptySet())))
    }

    @Test fun unAleatorioGuardadoVuelveAlRango() {
        // Antes se guardaba el aleatorio y se reusaba siempre; ahora se vuelve al rango si hay sitio.
        assertEquals(listOf(48731) + (48732..48740), LinkPorts.candidates(53999))
        assertEquals(48731, LinkPorts.bind(53999, listener(emptySet())))
    }

    @Test fun conSocketsDeVerdad() {
        // Ocupa el primer puerto libre del rango y comprueba que se abre el siguiente, no uno aleatorio.
        val held = LinkPorts.range.firstNotNullOfOrNull { port -> runCatching { ServerSocket().apply { reuseAddress = false; bind(InetSocketAddress(port)) } }.getOrNull() }
            ?: return // el rango entero está ocupado en esta máquina: nada que comprobar
        val opened = mutableListOf<ServerSocket>()
        try {
            val port = LinkPorts.bind(held.localPort) { p -> ServerSocket().apply { reuseAddress = false; bind(InetSocketAddress(p)) }.also { opened += it }.localPort }
            assertNotEquals("no debe abrir un puerto ocupado", held.localPort, port)
            // Salvo que otro programa ocupe el resto del rango, se queda dentro.
            val othersFree = LinkPorts.range.any { it != held.localPort && it != port && runCatching { ServerSocket(it).close() }.isSuccess }
            if (othersFree || port in LinkPorts.range) assertTrue("debe quedarse en el rango: $port", port in LinkPorts.range)
        } finally {
            opened.forEach { it.close() }; held.close()
        }
    }
}
