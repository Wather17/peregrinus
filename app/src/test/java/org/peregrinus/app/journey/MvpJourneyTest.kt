package org.peregrinus.app.journey

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.peregrinus.app.PeregrinusApp
import org.peregrinus.app.data.CompletedRangeEntity
import org.peregrinus.app.data.CorpusVerseEntity
import org.peregrinus.app.data.PeregrinusDatabase
import org.peregrinus.app.data.ReadingRepository
import org.peregrinus.app.data.ThemeMode
import org.peregrinus.app.data.UserPreferencesStore
import org.peregrinus.app.data.export.BackupActionsContent
import org.peregrinus.app.data.export.BackupActionsStateHolder
import org.peregrinus.app.data.export.BackupErrorCode
import org.peregrinus.app.data.export.BackupResult
import org.peregrinus.app.data.export.BackupStreamIo
import org.peregrinus.app.data.export.BackupUiState
import org.peregrinus.app.data.export.LocalBackupRepository
import org.peregrinus.app.feature.plan.PlanConfigScreen
import org.peregrinus.app.feature.plan.PlanConfigStateHolder
import org.peregrinus.app.feature.plan.PlanConfiguration
import org.peregrinus.app.feature.plan.PlanPreferencesUiState
import org.peregrinus.app.feature.plan.PlanRepositoryBridge
import org.peregrinus.app.feature.plan.PlanThemeOption
import org.peregrinus.app.feature.plan.ReadingSchedule
import org.peregrinus.app.feature.plan.toEntity
import org.peregrinus.app.feature.progress.BookProgress
import org.peregrinus.app.feature.progress.ChapterProgress
import org.peregrinus.app.feature.progress.ChapterReadStatus
import org.peregrinus.app.feature.progress.CompletionEstimate
import org.peregrinus.app.feature.progress.CorpusCompletenessVerifier
import org.peregrinus.app.feature.progress.ProgressRoute
import org.peregrinus.app.feature.progress.ProgressScreen
import org.peregrinus.app.feature.progress.ProgressSnapshot
import org.peregrinus.app.feature.progress.ReadingHistoryEntry
import org.peregrinus.app.feature.today.TodayPlanStatus
import org.peregrinus.app.feature.today.TodayRecommendedSegment
import org.peregrinus.app.feature.today.TodayRoute
import org.peregrinus.app.feature.today.TodayScreen
import org.peregrinus.app.feature.today.TodayUiState
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Integrated offline MVP journey and verifiable accessibility checks using real routes,
 * Room SQLite database files, DataStore files, LocalBackupRepository, BackupStreamIo,
 * and synthetic test-only fixtures.
 *
 * Production MainActivity loads and verifies the bundled BLIVRE N4 word-count corpus via
 * [org.peregrinus.app.feature.progress.BlivreCorpusCompletenessVerifier]. Callers without the
 * bundled corpus/verifier remain fail-closed.
 * Does NOT claim real device validation, TalkBack audio, or native Android SAF picker UI.
 */
@RunWith(RobolectricTestRunner::class)
class MvpJourneyTest {
    @get:Rule
    val composeRule = createComposeRule()

    // Explicit test-only verifier for synthetic fixtures; never exposed in production code.
    private val syntheticVerifier = CorpusCompletenessVerifier { it.isNotEmpty() }

    private fun syntheticMultiBookCorpus(): List<CorpusVerseEntity> = listOf(
        CorpusVerseEntity(ordinal = 0, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 1, wordCount = 100),
        CorpusVerseEntity(ordinal = 1, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 2, wordCount = 50),
        CorpusVerseEntity(ordinal = 2, bookId = "synthetic_a", bookOrder = 1, chapter = 2, verse = 1, wordCount = 200),
        CorpusVerseEntity(ordinal = 3, bookId = "synthetic_b", bookOrder = 2, chapter = 1, verse = 1, wordCount = 150),
    )

    private fun openFileBackedDb(context: Context, dbFile: File): PeregrinusDatabase =
        Room.databaseBuilder(context, PeregrinusDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()

    private fun openFileBackedPreferences(prefsFile: File): Pair<CoroutineScope, UserPreferencesStore> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = UserPreferencesStore(
            PreferenceDataStoreFactory.create(scope = scope) { prefsFile },
        )
        return scope to store
    }

    @Test
    fun defaultProductionPathsRemainFailClosedWithoutCorpusOrWithUnverifiedSixtySixBooks() {
        composeRule.setContent { PeregrinusApp() }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Dataset indisponível")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithText("Dataset indisponível").assertExists()
        composeRule.onNodeWithText("%", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Leitura recomendada", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Registrar leitura").assertDoesNotExist()

        composeRule.onNodeWithText("Progresso").performClick()
        composeRule.onNodeWithText("Progresso indisponível").assertExists()
        composeRule.onNodeWithText("%", substring = true).assertDoesNotExist()

        composeRule.onNodeWithText("Plano").performClick()
        composeRule.onNodeWithText("Nenhum dataset de leitura carregado", substring = true).assertExists()
        composeRule.onNodeWithText("Backup local (JSON)").performScrollTo().assertExists()
        composeRule.onNodeWithText("Exportar backup").performScrollTo().assertExists()
        composeRule.onNodeWithText("Importar backup").performScrollTo().assertExists()

        // Verify Plan bridge itself also fails closed when 66 synthetic books exist without verification.
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repository = ReadingRepository(db)
            runBlocking {
                val unverifiedBooks = (1..66).map { order ->
                    CorpusVerseEntity(order - 1, "synthetic_$order", order, 1, 1, 10)
                }
                repository.replaceCorpus(unverifiedBooks)
                assertFalse(PlanRepositoryBridge.hasLoadedCorpus(repository))
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun createEditPlanTo12x36AndReopenFileBackedStorageOfflinePreservesHistoryAndPreferences() {
        val context = RuntimeEnvironment.getApplication()
        val dbFile = File.createTempFile("peregrinus_journey_plan", ".db")
        val prefsFile = File.createTempFile("peregrinus_journey_prefs", ".preferences_pb")
        dbFile.delete()
        try {
            val expectedShiftPlan: PlanConfiguration
            var db1 = openFileBackedDb(context, dbFile)
            var (scope1, prefs1) = openFileBackedPreferences(prefsFile)
            try {
                val repo1 = ReadingRepository(db1)
                val holder = PlanConfigStateHolder()
                runBlocking {
                    repo1.replaceCorpus(syntheticMultiBookCorpus())
                    repo1.recordReading(0, 0, readEpochDay = 19_786L, recordedAtEpochMillis = 1_000L)

                    holder.updateStartDate("2024-03-04")
                    holder.updateEndDate("2024-12-31")
                    val weekly = holder.prepareSave()!!
                    PlanRepositoryBridge.savePlan(repo1, weekly, updatedAtEpochMillis = 2_000L)
                    holder.onSaveSucceeded(weekly)

                    // Edit weekly plan to cyclic 12x36 and update display preferences.
                    holder.applyShift12x36Preset(readOnShiftDay = true)
                    expectedShiftPlan = holder.prepareSave()!!
                    PlanRepositoryBridge.savePlan(repo1, expectedShiftPlan, updatedAtEpochMillis = 3_000L)
                    prefs1.setThemeMode(ThemeMode.DARK)
                    prefs1.setShowEstimatedTime(false)
                }
            } finally {
                scope1.cancel()
                db1.close()
            }

            // Reopen fresh Room DB and DataStore from disk (simulating offline app restart).
            val db2 = openFileBackedDb(context, dbFile)
            val (scope2, prefs2) = openFileBackedPreferences(prefsFile)
            try {
                val repo2 = ReadingRepository(db2)
                runBlocking {
                    assertEquals(expectedShiftPlan, PlanRepositoryBridge.observePlanConfigurations(repo2).first())
                    assertEquals(listOf(CompletedRangeEntity(0, 0)), repo2.getCompletedRanges())
                    assertEquals(1, repo2.observeReadingEvents().first().size)
                    val reloadedPrefs = prefs2.preferences.first()
                    assertEquals(ThemeMode.DARK, reloadedPrefs.themeMode)
                    assertFalse(reloadedPrefs.showEstimatedTime)
                }
            } finally {
                scope2.cancel()
                db2.close()
            }
        } finally {
            dbFile.delete()
            prefsFile.delete()
        }
    }

    private sealed interface JourneyScreen {
        data object Unmounted : JourneyScreen
        data class Today(val repo: ReadingRepository, val prefs: UserPreferencesStore) : JourneyScreen
        data class Progress(val repo: ReadingRepository) : JourneyScreen
    }

    @Test
    fun endToEndJourneyRecordsRecalculatesShowsWeightedProgressReopensAndUndoes() {
        val context = RuntimeEnvironment.getApplication()
        val dbFile = File.createTempFile("peregrinus_journey_e2e", ".db")
        val prefsFile = File.createTempFile("peregrinus_journey_e2e_prefs", ".preferences_pb")
        dbFile.delete()
        val rioBranco = ZoneId.of("America/Rio_Branco") // UTC-5
        // 2024-03-05T02:00:00Z is 2024-03-04T21:00:00-05:00 locally.
        val localClockMillis = Instant.parse("2024-03-05T02:00:00Z").toEpochMilli()
        val localDay = LocalDate.of(2024, 3, 4).toEpochDay()
        val activeScreen = mutableStateOf<JourneyScreen>(JourneyScreen.Unmounted)

        composeRule.setContent {
            when (val screen = activeScreen.value) {
                JourneyScreen.Unmounted -> Unit
                is JourneyScreen.Today -> TodayRoute(
                    repository = screen.repo,
                    preferencesStore = screen.prefs,
                    zoneId = rioBranco,
                    clockMillis = { localClockMillis },
                    completenessVerifier = syntheticVerifier,
                )
                is JourneyScreen.Progress -> ProgressRoute(
                    repository = screen.repo,
                    recordedAtZoneId = rioBranco,
                    todayEpochDay = { localDay },
                    completenessVerifier = syntheticVerifier,
                )
            }
        }

        try {
            val db1 = openFileBackedDb(context, dbFile)
            val (scope1, prefs1) = openFileBackedPreferences(prefsFile)
            try {
                val repo1 = ReadingRepository(db1)
                runBlocking {
                    repo1.replaceCorpus(syntheticMultiBookCorpus())
                    repo1.savePlan(
                        PlanConfiguration(
                            startEpochDay = localDay,
                            endEpochDay = localDay,
                            schedule = ReadingSchedule.shift12x36(localDay, readOnShiftDay = true),
                            wordsPerMinute = 200,
                            dailyWordLimit = 1000L,
                            marginFraction = 0.0,
                        ).toEntity(updatedAtEpochMillis = 1_000L),
                    )
                }

                activeScreen.value = JourneyScreen.Today(repo1, prefs1)
                composeRule.waitUntil(timeoutMillis = 5_000L) {
                    composeRule.onAllNodesWithText("Leitura recomendada (2024-03-04)")
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                }

                // Record middle verse synthetic_a 1:2 (50/500 words = 10.0%).
                composeRule.onNodeWithText("Livro inicial").performScrollTo().performTextInput("synthetic_a")
                composeRule.onAllNodesWithText("Cap.")[0].performScrollTo().performTextInput("1")
                composeRule.onAllNodesWithText("Vers.")[0].performScrollTo().performTextInput("2")
                composeRule.onNodeWithText("Registrar leitura").performScrollTo().performClick()

                composeRule.waitUntil(timeoutMillis = 5_000L) {
                    composeRule.onAllNodesWithText("Desfazer")
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                }
                composeRule.onNodeWithText("Plano recalculado conforme seu progresso real.").assertExists()
                composeRule.onNodeWithText("Progresso geral: 10.0% (50/500 palavras)").assertExists()

                // Switch to Progress and verify exact word-weighted percentage & partial chapter status.
                activeScreen.value = JourneyScreen.Progress(repo1)
                composeRule.waitUntil(timeoutMillis = 5_000L) {
                    composeRule.onAllNodesWithText("10.0% concluído")
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                }
                composeRule.onNodeWithText("50 de 500 palavras").assertExists()
                composeRule.onNodeWithText("Capítulos: 0 lidos, 1 parciais, 1 não lidos").assertExists()
                composeRule.onNodeWithText("Cap. 1: Parcial (50/150 palavras)").assertExists()

                // Detach route collectors cleanly before simulating offline DB close.
                activeScreen.value = JourneyScreen.Unmounted
                composeRule.waitForIdle()
            } finally {
                scope1.cancel()
                db1.close()
            }

            // Reopen from disk to prove state persists offline, then undo and confirm 0.0%.
            val db2 = openFileBackedDb(context, dbFile)
            val (scope2, prefs2) = openFileBackedPreferences(prefsFile)
            try {
                val repo2 = ReadingRepository(db2)
                assertEquals(listOf(CompletedRangeEntity(1, 1)), runBlocking { repo2.getCompletedRanges() })

                activeScreen.value = JourneyScreen.Today(repo2, prefs2)
                composeRule.waitUntil(timeoutMillis = 5_000L) {
                    composeRule.onAllNodesWithText("Desfazer")
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                }
                composeRule.onNodeWithText("Desfazer").performScrollTo().performClick()
                composeRule.waitUntil(timeoutMillis = 5_000L) {
                    composeRule.onAllNodesWithText("Registro desfeito", substring = true)
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                }
                assertTrue(runBlocking { repo2.getCompletedRanges().isEmpty() })

                activeScreen.value = JourneyScreen.Progress(repo2)
                composeRule.waitUntil(timeoutMillis = 5_000L) {
                    composeRule.onAllNodesWithText("0.0% concluído")
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                }

                activeScreen.value = JourneyScreen.Unmounted
                composeRule.waitForIdle()
            } finally {
                scope2.cancel()
                db2.close()
            }
        } finally {
            dbFile.delete()
            prefsFile.delete()
        }
    }

    @Test
    fun overdueAndCompletedStatesRenderHonestCopyWithoutFalseNoReadingDays() {
        val context = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefsFile = File.createTempFile("peregrinus_journey_states", ".preferences_pb")
        val (prefsScope, prefsStore) = openFileBackedPreferences(prefsFile)
        val repository = ReadingRepository(db)
        val overdueToday = LocalDate.of(2024, 3, 5).toEpochDay() // Tuesday
        val showProgress = mutableStateOf(false)
        try {
            runBlocking {
                repository.replaceCorpus(syntheticMultiBookCorpus())
                repository.savePlan(
                    PlanConfiguration(
                        startEpochDay = LocalDate.of(2024, 3, 1).toEpochDay(),
                        endEpochDay = LocalDate.of(2024, 3, 3).toEpochDay(),
                        schedule = ReadingSchedule.Weekly(0b0010101), // Mon/Wed/Fri
                        wordsPerMinute = 200,
                        dailyWordLimit = 1000L,
                        marginFraction = 0.0,
                    ).toEntity(updatedAtEpochMillis = 1_000L),
                )
            }

            composeRule.setContent {
                if (showProgress.value) {
                    ProgressRoute(
                        repository = repository,
                        todayEpochDay = { overdueToday },
                        completenessVerifier = syntheticVerifier,
                    )
                } else {
                    TodayRoute(
                        repository = repository,
                        preferencesStore = prefsStore,
                        todayEpochDay = { overdueToday },
                        completenessVerifier = syntheticVerifier,
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithText("Prazo vencido — redistribuído")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            composeRule.onNodeWithText("Sem dias de leitura").assertDoesNotExist()

            // Complete all verses and verify both Today and Progress show completion honestly.
            runBlocking {
                repository.recordReading(0, 3, readEpochDay = overdueToday, recordedAtEpochMillis = 2_000L)
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithText("Plano concluído")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            showProgress.value = true
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithText("100.0% concluído")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            composeRule.onNodeWithText("500 de 500 palavras").assertExists()
        } finally {
            prefsScope.cancel()
            db.close()
            prefsFile.delete()
        }
    }

    @Test
    fun darkThemeAndLargeFontScalePreserveVerifiableSemanticLabelsAndControls() {
        val sampleToday = TodayUiState(
            todayEpochDay = 19_786L,
            status = TodayPlanStatus.ACTIVE,
            corpusComplete = true,
            recommendedEpochDay = 19_786L,
            recommendedSegments = listOf(
                TodayRecommendedSegment(
                    epochDay = 19_786L,
                    firstOrdinal = 0,
                    lastOrdinal = 0,
                    words = 100L,
                    label = "synthetic_a 1:1",
                    completed = false,
                ),
            ),
            wordsPerMinute = 200,
            showEstimatedTime = true,
            totalReadWords = 50L,
            totalCorpusWords = 500L,
        )
        val sampleProgress = ProgressSnapshot.Ready(
            totalReadWords = 50L,
            totalWords = 500L,
            books = listOf(
                BookProgress(
                    bookId = "synthetic_a",
                    bookOrder = 1,
                    readWords = 50L,
                    totalWords = 350L,
                    chapters = listOf(
                        ChapterProgress("synthetic_a", 1, 1, 50L, 150L, 1, 2, ChapterReadStatus.PARTIAL),
                    ),
                ),
            ),
            history = listOf(
                ReadingHistoryEntry(1L, 19_785L, 2_000L, 1, 1, "synthetic_a 1:2", 50L, isRetroactive = true),
            ),
            estimate = CompletionEstimate.InsufficientHistory(1, 3, 30),
        )
        val planHolder = PlanConfigStateHolder()
        planHolder.updateStartDate("2024-03-04")
        planHolder.updateEndDate("2024-12-31")
        val selectedTab = mutableStateOf(0)

        composeRule.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1.5f)) {
                    when (selectedTab.value) {
                        0 -> TodayScreen(
                            state = sampleToday,
                            onToggleSegment = {},
                            onManualDraftChange = {},
                            onSubmitManualReading = {},
                            onUndoEvent = {},
                        )
                        1 -> ProgressScreen(snapshot = sampleProgress)
                        else -> PlanConfigScreen(
                            state = planHolder.state,
                            onStartDateChange = {},
                            onEndDateChange = {},
                            onScheduleModeChange = {},
                            onToggleWeekday = {},
                            onCyclePatternChange = {},
                            onCycleAnchorDateChange = {},
                            onApplyShift12x36 = {},
                            onWordsPerMinuteChange = {},
                            onDailyWordLimitChange = {},
                            onMarginPercentChange = {},
                            onSaveClick = {},
                            preferences = PlanPreferencesUiState(
                                themeMode = PlanThemeOption.DARK,
                                showEstimatedTime = true,
                            ),
                            trailingContent = {
                                BackupActionsContent(
                                    state = BackupUiState(feedbackMessage = "Backup exportado com sucesso."),
                                    onExportClick = {},
                                    onImportClick = {},
                                    onConfirmPendingImport = {},
                                    onCancelPendingImport = {},
                                )
                            },
                        )
                    }
                }
            }
        }

        // Today under dark theme + 1.5x font scale.
        composeRule.onNodeWithContentDescription("Progresso geral: 10.0%, 50 de 500 palavras lidas").assertExists()
        composeRule.onNodeWithContentDescription("synthetic_a 1:1, 100 palavras, Pendente").assertExists()
        composeRule.onNodeWithText("Registrar leitura").performScrollTo().assertExists()

        // Progress under dark theme + 1.5x font scale.
        selectedTab.value = 1
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Progresso total: 10.0 por cento, 50 de 500 palavras lidas").assertExists()
        composeRule.onNodeWithContentDescription("synthetic_a capítulo 1: Parcial, 50 de 150 palavras").assertExists()
        composeRule.onNodeWithContentDescription("2024-03-03 (Retroativo): synthetic_a 1:2, 50 palavras").assertExists()

        // Plan + Backup under dark theme + 1.5x font scale.
        selectedTab.value = 2
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Escuro selecionado").performScrollTo().assertExists()
        composeRule.onNodeWithContentDescription("Mostrar tempo estimado ativado").performScrollTo().assertExists()
        composeRule.onNodeWithText("Salvar plano").performScrollTo().assertExists()
        composeRule.onNodeWithText("Exportar backup").performScrollTo().assertExists()
        composeRule.onNodeWithText("Importar backup").performScrollTo().assertExists()
        composeRule.onNodeWithText("Backup exportado com sucesso.").performScrollTo().assertExists()
    }

    @Test
    fun backupExportImportRoundTripAfterReopenPreservesPlanProgressUndoAndRollsBackOnError() {
        val context = RuntimeEnvironment.getApplication()
        val sourceDbFile = File.createTempFile("peregrinus_journey_bk_src", ".db")
        val targetDbFile = File.createTempFile("peregrinus_journey_bk_dst", ".db")
        val backupFile = File.createTempFile("peregrinus_journey_bk", ".json")
        sourceDbFile.delete()
        targetDbFile.delete()

        val anchorDay = LocalDate.of(2024, 3, 4).toEpochDay()
        val expectedPlan = PlanConfiguration(
            startEpochDay = anchorDay,
            endEpochDay = LocalDate.of(2024, 12, 31).toEpochDay(),
            schedule = ReadingSchedule.shift12x36(anchorDay, readOnShiftDay = true),
            wordsPerMinute = 220,
            dailyWordLimit = 2500L,
            marginFraction = 0.1,
        )
        val preExistingPlan = PlanConfiguration(
            startEpochDay = LocalDate.of(2024, 1, 1).toEpochDay(),
            endEpochDay = LocalDate.of(2024, 6, 30).toEpochDay(),
            schedule = ReadingSchedule.Weekly(ReadingSchedule.Weekly.ALL_DAYS_MASK),
            wordsPerMinute = 180,
            dailyWordLimit = 1000L,
            marginFraction = 0.0,
        )
        val activeScreen = mutableStateOf<JourneyScreen>(JourneyScreen.Unmounted)
        composeRule.setContent {
            when (val screen = activeScreen.value) {
                JourneyScreen.Unmounted -> Unit
                is JourneyScreen.Today -> TodayRoute(
                    repository = screen.repo,
                    preferencesStore = screen.prefs,
                    todayEpochDay = { anchorDay },
                    completenessVerifier = syntheticVerifier,
                )
                is JourneyScreen.Progress -> ProgressRoute(
                    repository = screen.repo,
                    todayEpochDay = { anchorDay },
                    completenessVerifier = syntheticVerifier,
                )
            }
        }

        try {
            // 1. Create source DB on disk with 12x36 plan, recent event FIRST, and retroactive event LAST.
            val sourceDb = openFileBackedDb(context, sourceDbFile)
            try {
                val sourceRepo = ReadingRepository(sourceDb)
                val sourceBackup = LocalBackupRepository(sourceDb)
                runBlocking {
                    sourceRepo.replaceCorpus(syntheticMultiBookCorpus())
                    sourceRepo.savePlan(expectedPlan.toEntity(updatedAtEpochMillis = 1_000L))
                    sourceRepo.recordReading(0, 0, readEpochDay = anchorDay, recordedAtEpochMillis = 2_000L)
                    sourceRepo.recordReading(1, 1, readEpochDay = anchorDay - 1L, recordedAtEpochMillis = 1_500L)

                    // Default verifier MUST fail closed without producing JSON.
                    val unverifiedExport = sourceBackup.exportBackup() as BackupResult.Failure
                    assertEquals(BackupErrorCode.CORPUS_UNVERIFIED, unverifiedExport.code)

                    val exported = (sourceBackup.exportBackup(completenessVerifier = syntheticVerifier) as BackupResult.Success).value
                    val written = FileOutputStream(backupFile).use { stream ->
                        BackupStreamIo.writeUtf8(stream, exported)
                    }
                    assertTrue(written is BackupResult.Success)
                }
            } finally {
                sourceDb.close()
            }

            // 2. Read bounded UTF-8 file and import into a second file-backed DB with pre-existing data.
            val rawJson = (FileInputStream(backupFile).use { stream ->
                BackupStreamIo.readUtf8Bounded(stream)
            } as BackupResult.Success).value

            val targetDb1 = openFileBackedDb(context, targetDbFile)
            try {
                val targetRepo = ReadingRepository(targetDb1)
                val targetBackup = LocalBackupRepository(targetDb1)
                val holder = BackupActionsStateHolder()
                runBlocking {
                    targetRepo.replaceCorpus(syntheticMultiBookCorpus())
                    targetRepo.savePlan(preExistingPlan.toEntity(updatedAtEpochMillis = 500L))
                    targetRepo.recordReading(3, 3, readEpochDay = anchorDay, recordedAtEpochMillis = 600L)

                    // Unverified import MUST fail closed and leave target DB untouched.
                    val unverifiedImport = targetBackup.importBackup(
                        rawJson = rawJson,
                        confirmOverwriteExisting = true,
                    ) as BackupResult.Failure
                    assertEquals(BackupErrorCode.CORPUS_UNVERIFIED, unverifiedImport.code)
                    assertEquals(preExistingPlan, PlanRepositoryBridge.observePlanConfigurations(targetRepo).first())
                    assertEquals(listOf(CompletedRangeEntity(3, 3)), targetRepo.getCompletedRanges())

                    // Without confirmation, import MUST stop and hold the exact payload.
                    assertTrue(holder.beginImport())
                    val needsConfirm = targetBackup.importBackup(
                        rawJson = rawJson,
                        confirmOverwriteExisting = false,
                        completenessVerifier = syntheticVerifier,
                    ) as BackupResult.Failure
                    assertEquals(BackupErrorCode.OVERWRITE_CONFIRMATION_REQUIRED, needsConfirm.code)
                    holder.onImportAttemptResult(rawJson, needsConfirm)
                    assertNotNull(holder.state.pendingImport)
                    assertEquals(preExistingPlan, PlanRepositoryBridge.observePlanConfigurations(targetRepo).first())
                    assertEquals(listOf(CompletedRangeEntity(3, 3)), targetRepo.getCompletedRanges())

                    val confirmedJson = holder.beginConfirmedImport()
                    assertEquals(rawJson, confirmedJson)
                    val imported = targetBackup.importBackup(
                        rawJson = confirmedJson!!,
                        confirmOverwriteExisting = true,
                        completenessVerifier = syntheticVerifier,
                    ) as BackupResult.Success
                    holder.onImportAttemptResult(confirmedJson, imported)
                    assertFalse(holder.state.isError)
                    assertEquals(2, imported.value.importedEvents)
                }
            } finally {
                targetDb1.close()
            }

            // 3. Reopen target DB from disk: verify plan, weighted progress, undoLastEvent order, and rollback.
            val targetDb2 = openFileBackedDb(context, targetDbFile)
            try {
                val targetRepo = ReadingRepository(targetDb2)
                val targetBackup = LocalBackupRepository(targetDb2)
                assertEquals(expectedPlan, runBlocking { PlanRepositoryBridge.observePlanConfigurations(targetRepo).first() })
                assertEquals(listOf(CompletedRangeEntity(0, 1)), runBlocking { targetRepo.getCompletedRanges() })

                activeScreen.value = JourneyScreen.Progress(targetRepo)
                composeRule.waitUntil(timeoutMillis = 5_000L) {
                    composeRule.onAllNodesWithText("30.0% concluído")
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                }
                composeRule.onNodeWithText("150 de 500 palavras").assertExists()
                composeRule.onNodeWithText("Cap. 1: Lido (150/150 palavras)").assertExists()

                // undoLastEvent (id DESC) MUST undo the retroactive event inserted LAST (ordinal 1, 50 words).
                assertTrue(runBlocking { targetRepo.undoLastEvent() })
                assertEquals(listOf(CompletedRangeEntity(0, 0)), runBlocking { targetRepo.getCompletedRanges() })

                composeRule.waitUntil(timeoutMillis = 5_000L) {
                    composeRule.onAllNodesWithText("20.0% concluído")
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                }
                composeRule.onNodeWithText("100 de 500 palavras").assertExists()
                composeRule.onNodeWithText("Cap. 1: Parcial (100/150 palavras)").assertExists()

                activeScreen.value = JourneyScreen.Unmounted
                composeRule.waitForIdle()

                // Trigger mid-transaction SQLite failure and confirm full rollback preserves post-undo state.
                targetDb2.openHelper.writableDatabase.execSQL(
                    """
                    CREATE TRIGGER fail_journey_completed_ranges_insert
                    BEFORE INSERT ON completed_ranges
                    BEGIN
                        SELECT RAISE(ABORT, 'simulated rollback failure');
                    END
                    """.trimIndent(),
                )
                val failed = runBlocking {
                    targetBackup.importBackup(
                        rawJson = rawJson,
                        confirmOverwriteExisting = true,
                        completenessVerifier = syntheticVerifier,
                    ) as BackupResult.Failure
                }
                assertEquals(BackupErrorCode.STORAGE_ERROR, failed.code)
                assertEquals(expectedPlan, runBlocking { PlanRepositoryBridge.observePlanConfigurations(targetRepo).first() })
                assertEquals(listOf(CompletedRangeEntity(0, 0)), runBlocking { targetRepo.getCompletedRanges() })
                val eventsAfterRollback = runBlocking { targetRepo.observeReadingEvents().first() }
                assertEquals(2, eventsAfterRollback.size)
                assertEquals(1, eventsAfterRollback.count { it.reverted })
            } finally {
                targetDb2.close()
            }
        } finally {
            sourceDbFile.delete()
            targetDbFile.delete()
            backupFile.delete()
        }
    }
}
