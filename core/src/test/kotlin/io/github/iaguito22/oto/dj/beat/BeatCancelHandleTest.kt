package io.github.iaguito22.oto.dj.beat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class BeatCancelHandleTest {
    @After
    fun reset() {
        NeuralBeats.factory = null
    }

    private fun dummySpec(): BeatLogMel {
        val spec = BeatLogMel()
        val sr = BeatLogMel.SAMPLE_RATE
        // 35 s de silencio/tono mínimo para superar CHUNK/3 y generar al menos 2 trozos.
        repeat(sr * 35) { i -> spec.push(if (i % 100 == 0) 0.2f else 0f) }
        spec.finish()
        return spec
    }

    private fun validLogits(): BeatLogits {
        val b = FloatArray(NeuralBeatTracker.CHUNK) { -5f }
        val d = FloatArray(NeuralBeatTracker.CHUNK) { -5f }
        var f = 10
        var n = 0
        while (f < NeuralBeatTracker.CHUNK) {
            b[f] = 6f
            if (n % 4 == 0) d[f] = 6f
            f += 25 // 120 BPM a 50 fps
            n++
        }
        return BeatLogits(b, d)
    }

    @Test
    fun cancelHandleAbortsActiveInferenceAndLeavesModelHealthy() {
        val entered = CountDownLatch(1)
        val aborted = AtomicBoolean(false)
        val cancelCalls = AtomicInteger(0)
        val runCalls = AtomicInteger(0)

        NeuralBeats.factory = {
            object : ClosableBeatModel {
                override fun run(spect: FloatArray): BeatLogits {
                    val n = runCalls.incrementAndGet()
                    if (n == 1) {
                        entered.countDown()
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                        while (!aborted.get() && System.nanoTime() < deadline) {
                            Thread.sleep(5)
                        }
                        if (aborted.get()) throw RuntimeException("ORT_TERMINATED")
                    }
                    return validLogits()
                }

                override fun cancelActive() {
                    cancelCalls.incrementAndGet()
                    aborted.set(true)
                }

                override fun close() {}
            }
        }

        val spec = dummySpec()
        val handle = BeatCancelHandle()
        var firstResult: NeuralBeatGrid? = null
        val t = Thread {
            firstResult = NeuralBeats.track(spec, cancelled = { handle.isCancelled }, cancelHandle = handle)
        }
        t.start()
        assertTrue("El modelo debería haber arrancado", entered.await(3, TimeUnit.SECONDS))
        handle.cancel()
        t.join(3_000)

        assertNull("Un análisis cancelado debe devolver null", firstResult)
        assertEquals(1, cancelCalls.get())
        assertTrue("Cancelar no debe marcar el modelo como fallido", NeuralBeats.available)

        // Un handle viejo ya cancelado no debe afectar a la siguiente ejecución.
        handle.cancel()
        assertEquals(1, cancelCalls.get())

        val secondResult = NeuralBeats.track(spec)
        assertNotNull("El análisis siguiente debe completar con normalidad", secondResult)
    }

    @OptIn(InternalCoroutinesApi::class)
    @Test
    fun cancellingBlockedCoroutineInvokesCancelActiveImmediately() = runBlocking {
        val entered = CountDownLatch(1)
        val aborted = AtomicBoolean(false)
        val cancelCalls = AtomicInteger(0)

        NeuralBeats.factory = {
            object : ClosableBeatModel {
                override fun run(spect: FloatArray): BeatLogits {
                    entered.countDown()
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                    while (!aborted.get() && System.nanoTime() < deadline) {
                        Thread.sleep(5)
                    }
                    if (aborted.get()) throw RuntimeException("ORT_TERMINATED")
                    return validLogits()
                }

                override fun cancelActive() {
                    cancelCalls.incrementAndGet()
                    aborted.set(true)
                }

                override fun close() {}
            }
        }

        val spec = dummySpec()
        val t0 = System.nanoTime()
        val job = launch(Dispatchers.IO) {
            val myJob = coroutineContext[Job]
            val handle = BeatCancelHandle()
            val hook = myJob?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
                if (cause != null) handle.cancel()
            }
            try {
                NeuralBeats.track(
                    spec,
                    cancelled = { handle.isCancelled || myJob?.isCancelled == true },
                    cancelHandle = handle,
                )
            } finally {
                hook?.dispose()
            }
        }

        assertTrue("La corrutina debería entrar en model.run", entered.await(3, TimeUnit.SECONDS))
        val cancelAt = System.nanoTime()
        job.cancel()
        job.join()
        val elapsedAfterCancelMs = (System.nanoTime() - cancelAt) / 1_000_000L

        assertEquals("cancelActive debe dispararse inmediatamente al cancelar la corrutina", 1, cancelCalls.get())
        assertTrue("La cancelación debe desbloquear en < 1 s (tardó $elapsedAfterCancelMs ms)", elapsedAfterCancelMs < 1_000L)
        assertTrue(t0 > 0L)
    }
}
