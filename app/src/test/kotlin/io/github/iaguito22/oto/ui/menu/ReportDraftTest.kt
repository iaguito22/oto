package io.github.iaguito22.oto.ui.menu

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** El reporte a medias vive fuera de la página: salir de ella no lo borra, publicarlo sí. */
class ReportDraftTest {
    @After fun forget() = ReportDraft.clear()

    @Test fun logsAreOnAndOnlySendingClearsTheDraft() {
        assertTrue(ReportDraft.withLogs)
        ReportDraft.text = "No suena"
        ReportDraft.withLogs = false
        ReportDraft.clear()
        assertEquals("", ReportDraft.text)
        assertTrue(ReportDraft.withLogs)
    }
}
