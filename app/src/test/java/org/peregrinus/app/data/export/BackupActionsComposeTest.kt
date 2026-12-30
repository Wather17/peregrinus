package org.peregrinus.app.data.export

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.peregrinus.app.data.PeregrinusDatabase
import org.peregrinus.app.data.ReadingPlanEntity
import org.peregrinus.app.data.ReadingRepository
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BackupActionsComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun busyStateDisablesButtonsAndShowsLoadingIndicator() {
        val state = BackupUiState(
            isBusy = true,
            busyLabel = "Exportando backup…",
        )
        composeRule.setContent {
            BackupActionsContent(
                state = state,
                onExportClick = {},
                onImportClick = {},
                onConfirmPendingImport = {},
                onCancelPendingImport = {},
            )
        }

        composeRule.onNodeWithText("Exportando backup…").assertExists()
        composeRule.onNodeWithText("Exportar backup").assertIsNotEnabled()
        composeRule.onNodeWithText("Importar backup").assertIsNotEnabled()
    }

    @Test
    fun confirmationDialogCancelPreservesDbAndConfirmAppliesExactPayload() {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val readingRepo = ReadingRepository(db)
        val backupRepo = LocalBackupRepository(db)
        val holder = BackupActionsStateHolder()
        val uiState = mutableStateOf(holder.state)

        try {
            val originalPlan = ReadingPlanEntity(
                startEpochDay = 19_786L,
                endEpochDay = 20_000L,
                readingDaysMask = 0b0010101,
                wordsPerMinute = 200,
                dailyWordLimit = 3000L,
                marginFraction = 0.0,
                updatedAtEpochMillis = 1_000L,
            )
            val updatedPlan = originalPlan.copy(endEpochDay = 20_500L, updatedAtEpochMillis = 2_000L)
            val incomingJson = (
                BackupJsonCodec.encode(
                    BackupPayload(
                        plan = BackupPlan(
                            startEpochDay = updatedPlan.startEpochDay,
                            endEpochDay = updatedPlan.endEpochDay,
                            scheduleMode = updatedPlan.scheduleMode,
                            readingDaysMask = updatedPlan.readingDaysMask,
                            cyclePattern = updatedPlan.cyclePattern,
                            cycleAnchorEpochDay = updatedPlan.cycleAnchorEpochDay,
                            wordsPerMinute = updatedPlan.wordsPerMinute,
                            dailyWordLimit = updatedPlan.dailyWordLimit,
                            marginFraction = updatedPlan.marginFraction,
                            updatedAtEpochMillis = updatedPlan.updatedAtEpochMillis,
                        ),
                    ),
                ) as BackupResult.Success
                ).value

            runBlocking {
                readingRepo.savePlan(originalPlan)
                val attempt = backupRepo.importBackup(incomingJson, confirmOverwriteExisting = false)
                holder.onImportAttemptResult(incomingJson, attempt)
                uiState.value = holder.state
            }
            assertNotNull(holder.state.pendingImport)

            composeRule.setContent {
                BackupActionsContent(
                    state = uiState.value,
                    onExportClick = {},
                    onImportClick = {},
                    onConfirmPendingImport = {
                        val raw = holder.beginConfirmedImport()
                        if (raw != null) {
                            runBlocking {
                                val applied = backupRepo.importBackup(raw, confirmOverwriteExisting = true)
                                holder.onImportAttemptResult(raw, applied)
                            }
                            uiState.value = holder.state
                        }
                    },
                    onCancelPendingImport = {
                        holder.cancelPendingImport()
                        uiState.value = holder.state
                    },
                )
            }

            // Cancel MUST leave the original plan untouched.
            composeRule.onNodeWithText("Cancelar").performClick()
            assertNull(holder.state.pendingImport)
            assertEquals(originalPlan, runBlocking { readingRepo.getPlan() })
            composeRule.onNodeWithText("Nenhum dado foi alterado", substring = true).assertExists()

            // Re-present confirmation and confirm MUST apply the exact payload.
            runBlocking {
                val attempt = backupRepo.importBackup(incomingJson, confirmOverwriteExisting = false)
                holder.onImportAttemptResult(incomingJson, attempt)
                uiState.value = holder.state
            }
            composeRule.onAllNodesWithText("Confirmar importação")[1].performClick()
            assertEquals(updatedPlan, runBlocking { readingRepo.getPlan() })
            composeRule.onNodeWithText("Plano importado com sucesso", substring = true).assertExists()
        } finally {
            db.close()
        }
    }
}
