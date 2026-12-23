package io.github.iaguito22.oto.desktop

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import timber.log.Timber
import java.time.LocalDateTime
import java.util.concurrent.Executor

class MixLogTreeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val previous = Timber.delegate

    @After fun restore() = Timber.plant(previous)

    @Test fun onlyMixAndDjLinesGoToTheFileWithDateAndTag() {
        val file = tmp.root.resolve("mix.log")
        Timber.plant(MixLogTree({ file }, now = { LocalDateTime.of(2026, 11, 30, 21, 5, 7, 123_000_000) }, writer = Executor { it.run() }))
        Timber.tag("oto.mix").i("Corte al acabar la frase %s -> %s", "a", "b")
        Timber.tag("dj").d("elegida: x")
        Timber.tag("oto.red").w("Explorar: %s", "sin red")
        Timber.tag("descargas").i("no va al archivo")
        Timber.i("sin etiqueta tampoco")
        assertEquals(
            listOf("2026-11-30 21:05:07.123 [oto.mix] Corte al acabar la frase a -> b", "2026-11-30 21:05:07.123 [dj] elegida: x",
                "2026-11-30 21:05:07.123 [oto.red] Explorar: sin red"),
            file.readLines(),
        )
    }

    @Test fun rotatesSoItNeverGrowsPastTwoFiles() {
        val file = tmp.root.resolve("mix.log")
        val tree = MixLogTree({ file }, maxBytes = 200, writer = Executor { it.run() })
        Timber.plant(tree)
        repeat(30) { Timber.tag("oto.mix").i("línea de mezcla número %d con algo de texto", it) }
        val old = MixLogTree.rotated(file)
        assertEquals("mix.1.log", old.name)
        assertTrue(old.exists())
        // Cada archivo se corta al pasar del tope (más una línea como mucho).
        assertTrue("${file.length()}", file.length() < 300)
        assertTrue("${old.length()}", old.length() < 300)
        assertTrue(file.readText().contains("número 29"))
        assertFalse(tmp.root.resolve("mix.2.log").exists())
    }
}
