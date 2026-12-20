package io.github.iaguito22.oto.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Logcat del Nothing (15-16/12): en los 4 procesos de la sesión, la primera mezcla saltó a B con 150 ms de adelanto
 * cuando B tarda ~570 ms en sonar: err 356–425 ms, los pulsos no llegaron y la salida de «Mezclando» acabó en una
 * recuperación con salto. Lo aprendido tiene que sobrevivir al proceso.
 */
class BridgeSeekLeadTest {
    private class Store {
        val map = HashMap<String, Long>()
        fun lead() = BridgeSeekLead(load = { map[it] }, save = { k, v -> map[k] = v })
    }

    /** err tras saltar como lo mide el puente: lo que tarda B de verdad menos el adelanto usado. */
    private fun jumpError(lead: BridgeSeekLead, realLagMs: Long) = realLagMs - lead.jumpMs

    @Test fun `un proceso nuevo salta con lo aprendido en el anterior`() {
        val store = Store()
        val first = store.lead()
        first.learnJump(jumpError(first, 570L))
        first.learnJump(jumpError(first, 570L))
        val learned = first.jumpMs
        val second = store.lead()
        assertEquals(learned, second.jumpMs)
        assertTrue("err ${jumpError(second, 570L)}", abs(jumpError(second, 570L)) < Crossfade.BRIDGE_COARSE_SEEK_MS)
    }

    @Test fun `sin nada aprendido, la primera mezcla no entra 400 ms tarde`() {
        val lead = Store().lead()
        // Lo medido en el Nothing tras aprender (453–677 ms): con el valor de partida el error cabe en dos pulsos.
        for (lag in listOf(453L, 527L, 570L, 645L)) {
            assertTrue("lag $lag: err ${jumpError(lead, lag)}", abs(jumpError(lead, lag)) <= 200L)
        }
    }

    @Test fun `recolocar también se aprende y se guarda`() {
        val store = Store()
        val a = store.lead()
        val before = a.reseekMs
        a.learnReseek(300L)
        assertTrue(a.reseekMs > before)
        assertEquals(a.reseekMs, store.lead().reseekMs)
    }

    @Test fun `un valor guardado roto no se usa tal cual`() {
        val store = Store()
        store.map["bridge_jump_lead_ms"] = 50_000L
        store.map["bridge_reseek_lead_ms"] = -3L
        val lead = store.lead()
        assertTrue(lead.jumpMs in 0L..BridgeSeekLead.MAX_MS)
        assertTrue(lead.reseekMs in 0L..BridgeSeekLead.MAX_MS)
    }

    @Test fun `un salto recortado a 0 no envenena el adelanto aprendido`() {
        val store = Store()
        val lead = store.lead()
        val before = lead.jumpMs
        val plan = lead.planInitialSeek(handoffBTrackMs = 12_000L, remainingBeforeDryB = 20_000L, priorShiftB = 0L)
        assertEquals(0L, plan.targetMs)
        assertTrue(plan.clamped)
        lead.learnJump(-8_000L, clamped = plan.clamped)
        assertEquals(before, lead.jumpMs)
    }
}
