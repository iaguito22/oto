package io.github.iaguito22.oto.account

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** La copia en YouTube Music se quedaba sin subir tras un corte hasta que cambiaras otra lista. */
class CloudRetryTest {
    @Test fun trasUnCorteLoVuelveAIntentarSinOtroCambio() = runBlocking {
        val changes = Channel<Unit>(Channel.UNLIMITED)
        var tries = 0
        val job = launch { retrying(changes.receiveAsFlow(), longArrayOf(5, 5)) { ++tries < 5 } }
        try {
            changes.send(Unit)
            withTimeout(5_000) { while (tries < 5) delay(5) }
            delay(60)
            assertEquals("al ir bien, deja de insistir", 5, tries)
        } finally {
            job.cancel()
        }
    }

    @Test fun unCambioNoEsperaALaPausa() = runBlocking {
        val changes = Channel<Unit>(Channel.UNLIMITED)
        var tries = 0
        val job = launch { retrying(changes.receiveAsFlow(), longArrayOf(60_000)) { ++tries < 2 } }
        try {
            changes.send(Unit)
            withTimeout(5_000) { while (tries < 1) delay(5) }
            delay(40)
            assertEquals(1, tries)
            changes.send(Unit)
            withTimeout(5_000) { while (tries < 2) delay(5) }
        } finally {
            job.cancel()
        }
    }

    @Test fun loQueHayQueRevisarNoSeRepite() {
        assertThrows(NeedsReview::class.java) { ensureSafePlaylistCreation("a", "Una", setOf("a"), emptyList()) }
        assertThrows(NeedsReview::class.java) { ensureSafePlaylistCreation("a", "Una", emptySet(), listOf("una ")) }
    }
}
