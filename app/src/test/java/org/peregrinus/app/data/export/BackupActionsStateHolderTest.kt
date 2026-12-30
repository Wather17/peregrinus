package org.peregrinus.app.data.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupActionsStateHolderTest {
    private val samplePlanJson: String = (
        BackupJsonCodec.encode(
            BackupPayload(
                plan = BackupPlan(
                    startEpochDay = 19_786L,
                    endEpochDay = 20_088L,
                    scheduleMode = BackupJsonCodec.SCHEDULE_MODE_WEEKLY,
                    readingDaysMask = 0b0010101,
                    cyclePattern = null,
                    cycleAnchorEpochDay = null,
                    wordsPerMinute = 200,
                    dailyWordLimit = 3000L,
                    marginFraction = 0.15,
                    updatedAtEpochMillis = 1_000L,
                ),
            ),
        ) as BackupResult.Success
        ).value

    @Test
    fun blocksDoubleSubmitDuringExportAndImport() {
        val holder = BackupActionsStateHolder()

        assertTrue(holder.beginExport())
        assertTrue(holder.state.isBusy)
        assertFalse(holder.beginExport())
        assertFalse(holder.beginImport())

        holder.onExportSucceeded()
        assertFalse(holder.state.isBusy)
        assertFalse(holder.state.isError)
        assertTrue(holder.state.feedbackMessage!!.contains("exportado"))

        assertTrue(holder.beginImport())
        assertFalse(holder.beginImport())
        assertFalse(holder.beginExport())
        holder.onImportCancelled()
        assertFalse(holder.state.isBusy)
        assertFalse(holder.state.isError)
        assertTrue(holder.state.feedbackMessage!!.contains("Nenhum dado foi alterado"))
    }

    @Test
    fun overwriteConfirmationKeepsExactPayloadAndCancelClearsWithoutMutation() {
        val holder = BackupActionsStateHolder()
        assertTrue(holder.beginImport())

        holder.onImportAttemptResult(
            rawJson = samplePlanJson,
            result = BackupResult.Failure(
                BackupErrorCode.OVERWRITE_CONFIRMATION_REQUIRED,
                "Confirme.",
            ),
        )
        assertFalse(holder.state.isBusy)
        val pending = holder.state.pendingImport
        assertNotNull(pending)
        assertEquals(samplePlanJson, pending!!.rawJson)
        assertTrue(pending.hasPlan)
        assertFalse(pending.hasProgressOrHistory)
        assertTrue(pending.message.contains("preservado"))

        // Cancel clears pending payload with neutral feedback.
        holder.cancelPendingImport()
        assertNull(holder.state.pendingImport)
        assertFalse(holder.state.isError)
        assertTrue(holder.state.feedbackMessage!!.contains("Nenhum dado foi alterado"))

        // Re-trigger and confirm returns the exact same payload and blocks double confirm.
        assertTrue(holder.beginImport())
        holder.onImportAttemptResult(
            rawJson = samplePlanJson,
            result = BackupResult.Failure(
                BackupErrorCode.OVERWRITE_CONFIRMATION_REQUIRED,
                "Confirme.",
            ),
        )
        val confirmedPayload = holder.beginConfirmedImport()
        assertEquals(samplePlanJson, confirmedPayload)
        assertTrue(holder.state.isBusy)
        assertNull(holder.beginConfirmedImport())

        holder.onImportAttemptResult(
            rawJson = samplePlanJson,
            result = BackupResult.Success(
                BackupImportSummary(
                    planUpdated = true,
                    importedEvents = 0,
                    activeEvents = 0,
                    revertedEvents = 0,
                    normalizedRangeCount = 0,
                    historyPreserved = true,
                ),
            ),
        )
        assertFalse(holder.state.isBusy)
        assertFalse(holder.state.isError)
        assertTrue(holder.state.feedbackMessage!!.contains("preservado"))
    }

    @Test
    fun errorClearsPendingAndReportsErrorState() {
        val holder = BackupActionsStateHolder()
        assertTrue(holder.beginImport())
        holder.onImportAttemptResult(
            rawJson = samplePlanJson,
            result = BackupResult.Failure(
                BackupErrorCode.CORPUS_UNVERIFIED,
                "Corpus não verificado (issue #3).",
            ),
        )
        assertFalse(holder.state.isBusy)
        assertTrue(holder.state.isError)
        assertNull(holder.state.pendingImport)
        assertEquals("Corpus não verificado (issue #3).", holder.state.feedbackMessage)

        assertTrue(holder.beginExport())
        holder.onExportCancelled()
        assertFalse(holder.state.isBusy)
        assertFalse(holder.state.isError)
        assertTrue(holder.state.feedbackMessage!!.contains("Nenhum arquivo"))
    }
}
