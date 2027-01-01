package org.peregrinus.app.feature.plan

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.peregrinus.app.data.CompletedRangeEntity
import org.peregrinus.app.data.CorpusVerseEntity
import org.peregrinus.app.data.PeregrinusDatabase
import org.peregrinus.app.data.ReadingRepository
import org.peregrinus.app.data.UserPreferencesStore
import org.peregrinus.app.feature.progress.CorpusCompletenessVerifier
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PlanPersistenceIntegrationTest {
    private lateinit var context: Context
    private lateinit var db: PeregrinusDatabase
    private lateinit var repository: ReadingRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = ReadingRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun syntheticCorpus(): List<CorpusVerseEntity> = listOf(
        CorpusVerseEntity(ordinal = 0, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 1, wordCount = 15),
        CorpusVerseEntity(ordinal = 1, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 2, wordCount = 25),
    )

    @Test
    fun weeklyAnd12x36PlansRoundTripThroughRepositoryWithoutResettingProgress() = runBlocking {
        // Without corpus loaded, bridge reports false honestly.
        assertFalse(PlanRepositoryBridge.hasLoadedCorpus(repository))

        repository.replaceCorpus(syntheticCorpus())
        // Default verifier stays fail-closed even when rows exist; production injects the BLIVRE verifier.
        assertFalse(PlanRepositoryBridge.hasLoadedCorpus(repository))
        // Explicit test-only verifier confirms synthetic corpus availability.
        val syntheticVerifier = CorpusCompletenessVerifier { it.isNotEmpty() }
        assertTrue(PlanRepositoryBridge.hasLoadedCorpus(repository, syntheticVerifier))
        repository.recordReading(0, 0, readEpochDay = 19_786L, recordedAtEpochMillis = 1_000L)

        val weekly = PlanConfiguration(
            startEpochDay = IsoEpochDate.parseOrNull("2024-03-04")!!,
            endEpochDay = IsoEpochDate.parseOrNull("2024-06-30")!!,
            schedule = ReadingSchedule.Weekly(0b0010101),
            wordsPerMinute = 210,
            dailyWordLimit = 2800L,
            marginFraction = 0.2,
        )
        PlanRepositoryBridge.savePlan(repository, weekly, updatedAtEpochMillis = 2_000L)
        assertEquals(weekly, PlanRepositoryBridge.observePlanConfigurations(repository).first())
        assertEquals(listOf(CompletedRangeEntity(0, 0)), repository.getCompletedRanges())

        val shift12x36 = PlanConfiguration(
            startEpochDay = IsoEpochDate.parseOrNull("2024-03-04")!!,
            endEpochDay = IsoEpochDate.parseOrNull("2024-12-31")!!,
            schedule = ReadingSchedule.shift12x36(IsoEpochDate.parseOrNull("2024-03-04")!!, readOnShiftDay = false),
            wordsPerMinute = 180,
            dailyWordLimit = 3200L,
            marginFraction = 0.1,
        )
        PlanRepositoryBridge.savePlan(repository, shift12x36, updatedAtEpochMillis = 3_000L)
        assertEquals(shift12x36, PlanRepositoryBridge.observePlanConfigurations(repository).first())
        assertEquals(listOf(CompletedRangeEntity(0, 0)), repository.getCompletedRanges())
        assertEquals(1, repository.observeReadingEvents().first().size)
    }

    @Test
    fun preferencesBridgeRoundTripsThemeAndEstimatedTime() = runBlocking {
        val tempFile = File.createTempFile("peregrinus_plan_prefs", ".preferences_pb")
        tempFile.deleteOnExit()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { tempFile }
            val store = UserPreferencesStore(dataStore)

            assertEquals(PlanPreferencesUiState(PlanThemeOption.SYSTEM, true), PlanRepositoryBridge.observePreferences(store).first())
            PlanRepositoryBridge.setThemeMode(store, PlanThemeOption.DARK)
            PlanRepositoryBridge.setShowEstimatedTime(store, false)
            assertEquals(PlanPreferencesUiState(PlanThemeOption.DARK, false), PlanRepositoryBridge.observePreferences(store).first())
        } finally {
            scope.cancel()
        }
    }
}
