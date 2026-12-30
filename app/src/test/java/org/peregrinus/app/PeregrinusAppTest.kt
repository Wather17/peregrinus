package org.peregrinus.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.mutableStateOf
import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.peregrinus.app.data.CorpusVerseEntity
import org.peregrinus.app.data.PeregrinusDatabase
import org.peregrinus.app.data.ReadingRepository
import org.peregrinus.app.feature.plan.PlanConfigScreen
import org.peregrinus.app.feature.plan.PlanConfigStateHolder
import org.peregrinus.app.feature.plan.PlanPreferencesUiState
import org.peregrinus.app.feature.plan.PlanRepositoryBridge
import org.peregrinus.app.feature.progress.ProgressRoute
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PeregrinusAppTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun initialScreenShowsTodayAndAllDestinations() {
        composeRule.setContent { PeregrinusApp() }

        composeRule.onNodeWithText("Hoje selecionado").assertExists()
        composeRule.onNodeWithText("Progresso").assertExists()
        composeRule.onNodeWithText("Plano").assertExists()
    }

    @Test
    fun selectingPlanShowsPlanScreen() {
        composeRule.setContent { PeregrinusApp() }

        composeRule.onNodeWithText("Plano").performClick()

        composeRule.onNodeWithText("Configuração do plano").assertExists()
        composeRule.onNodeWithText("Salvar plano").assertExists()
        composeRule.onNodeWithText("Preferências").assertExists()
        composeRule.onNodeWithText(
            "Nenhum dataset de leitura carregado",
            substring = true,
        ).assertExists()
    }

    @Test
    fun planScreenSavesReloadsAndKeepsSavedPlanAfterInvalidEdit() {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val repository = org.peregrinus.app.data.ReadingRepository(db)
        val holder = PlanConfigStateHolder()
        val screenState = mutableStateOf(holder.state)

        try {
            composeRule.setContent {
                PlanConfigScreen(
                    state = screenState.value,
                    onStartDateChange = { holder.updateStartDate(it); screenState.value = holder.state },
                    onEndDateChange = { holder.updateEndDate(it); screenState.value = holder.state },
                    onScheduleModeChange = { holder.updateScheduleMode(it); screenState.value = holder.state },
                    onToggleWeekday = { holder.toggleWeekday(it); screenState.value = holder.state },
                    onCyclePatternChange = { holder.updateCyclePattern(it); screenState.value = holder.state },
                    onCycleAnchorDateChange = { holder.updateCycleAnchorDate(it); screenState.value = holder.state },
                    onApplyShift12x36 = { holder.applyShift12x36Preset(it); screenState.value = holder.state },
                    onWordsPerMinuteChange = { holder.updateWordsPerMinute(it); screenState.value = holder.state },
                    onDailyWordLimitChange = { holder.updateDailyWordLimit(it); screenState.value = holder.state },
                    onMarginPercentChange = { holder.updateMarginPercent(it); screenState.value = holder.state },
                    onSaveClick = {
                        val config = holder.prepareSave()
                        screenState.value = holder.state
                        if (config != null) {
                            runBlocking {
                                PlanRepositoryBridge.savePlan(repository, config, 1000L)
                            }
                            holder.onSaveSucceeded(config)
                            screenState.value = holder.state
                        }
                    },
                    preferences = PlanPreferencesUiState(),
                )
            }
            composeRule.onNodeWithText("Data inicial (AAAA-MM-DD)")
                .performTextInput("2024-03-04")
            composeRule.onNodeWithText("Data final (AAAA-MM-DD)")
                .performTextInput("2024-12-31")
            composeRule.onNodeWithText("2024-03-04").assertExists()
            composeRule.onNodeWithText("2024-12-31").assertExists()
            composeRule.onNodeWithText("Salvar plano").performScrollTo().performClick()
            org.junit.Assert.assertNotNull("screen save should reach Room; state=${holder.state}", holder.state.savedConfig)

            val saved = runBlocking { PlanRepositoryBridge.observePlanConfigurations(repository).first() }
            holder.onHydrateFromStorage(saved, corpusLoaded = false)
            screenState.value = holder.state
            composeRule.onNodeWithText("2024-03-04").assertExists()
            composeRule.onNodeWithText("2024-12-31").assertExists()

            composeRule.onNodeWithText("Data final (AAAA-MM-DD)")
                .performTextReplacement("2024-01-01")
            composeRule.onNodeWithText("Salvar plano").performClick()
            composeRule.onNodeWithText("Corrija os campos", substring = true).assertExists()
            assertEquals(saved, runBlocking { PlanRepositoryBridge.observePlanConfigurations(repository).first() })
        } finally {
            db.close()
        }
    }

    @Test
    fun selectingProgressShowsUnavailableStateWithoutFakePercentage() {
        composeRule.setContent { PeregrinusApp() }

        composeRule.onNodeWithText("Progresso").performClick()

        composeRule.onNodeWithText("Progresso indisponível").assertExists()
        composeRule.onNodeWithText("%", substring = true).assertDoesNotExist()
    }

    @Test
    fun progressRouteWithUnverifiedCorpusRemainsFailClosed() {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val repository = ReadingRepository(db)
        try {
            runBlocking {
                val syntheticBooks = (1..66).map { order ->
                    CorpusVerseEntity(
                        ordinal = order - 1,
                        bookId = "synthetic_$order",
                        bookOrder = order,
                        chapter = 1,
                        verse = 1,
                        wordCount = 10,
                    )
                }
                repository.replaceCorpus(syntheticBooks)
                repository.recordReading(0, 10, readEpochDay = 19_792L, recordedAtEpochMillis = 1_000L)
            }

            composeRule.setContent { ProgressRoute(repository = repository) }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithText("issue #3", substring = true)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }

            composeRule.onNodeWithText("Progresso indisponível").assertExists()
            composeRule.onNodeWithText("%", substring = true).assertDoesNotExist()
        } finally {
            db.close()
        }
    }
}
