package org.peregrinus.app.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ReadingRepositoryTest {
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
        CorpusVerseEntity(ordinal = 0, bookId = "gen", bookOrder = 1, chapter = 1, verse = 1, wordCount = 10),
        CorpusVerseEntity(ordinal = 1, bookId = "gen", bookOrder = 1, chapter = 1, verse = 2, wordCount = 20),
        CorpusVerseEntity(ordinal = 2, bookId = "gen", bookOrder = 1, chapter = 1, verse = 3, wordCount = 15),
        CorpusVerseEntity(ordinal = 3, bookId = "gen", bookOrder = 1, chapter = 1, verse = 4, wordCount = 25),
    )

    private fun validWeeklyPlan(endEpochDay: Long = 20000L): ReadingPlanEntity = ReadingPlanEntity(
        startEpochDay = 19900L,
        endEpochDay = endEpochDay,
        readingDaysMask = 0b1111111,
        scheduleMode = ReadingPlanEntity.SCHEDULE_MODE_WEEKLY,
        wordsPerMinute = 200,
        dailyWordLimit = 3000L,
        marginFraction = 0.1,
        updatedAtEpochMillis = 1000L,
    )

    @Test
    fun duplicatesAndOverlapsNormalizeWithoutDoubleCounting() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        repository.recordReading(0, 1, readEpochDay = 19910L, recordedAtEpochMillis = 10L)
        repository.recordReading(1, 2, readEpochDay = 19911L, recordedAtEpochMillis = 20L)
        repository.recordReading(0, 1, readEpochDay = 19911L, recordedAtEpochMillis = 30L)

        val ranges = repository.getCompletedRanges()
        assertEquals(listOf(CompletedRangeEntity(0, 2)), ranges)
    }

    @Test
    fun undoRestoresPriorRangeAfterOverlapAndSupportsRetroactiveDates() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        repository.recordReading(0, 1, readEpochDay = 19912L, recordedAtEpochMillis = 100L)
        val retroactiveId = repository.recordReading(1, 3, readEpochDay = 19905L, recordedAtEpochMillis = 200L)

        assertEquals(listOf(CompletedRangeEntity(0, 3)), repository.getCompletedRanges())
        val eventsBeforeUndo = repository.observeReadingEvents().first()
        assertEquals(19912L, eventsBeforeUndo.first().readEpochDay)
        assertEquals(19905L, eventsBeforeUndo.last().readEpochDay)

        assertTrue(repository.undoEvent(retroactiveId))
        assertFalse(repository.undoEvent(retroactiveId))
        assertEquals(listOf(CompletedRangeEntity(0, 1)), repository.getCompletedRanges())
    }

    @Test
    fun updatingPlanDeadlinePreservesCompletedProgress() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        repository.savePlan(validWeeklyPlan(endEpochDay = 20000L))
        repository.recordReading(0, 2, readEpochDay = 19910L, recordedAtEpochMillis = 10L)

        repository.savePlan(validWeeklyPlan(endEpochDay = 20100L))

        val savedPlan = repository.getPlan()
        assertNotNull(savedPlan)
        assertEquals(20100L, savedPlan!!.endEpochDay)
        assertEquals(listOf(CompletedRangeEntity(0, 2)), repository.getCompletedRanges())
    }

    @Test
    fun outOfBoundsReadingIsRejectedWithoutCorruptingState() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        repository.recordReading(0, 0, readEpochDay = 19910L, recordedAtEpochMillis = 10L)

        var failed = false
        try {
            repository.recordReading(2, 9, readEpochDay = 19911L, recordedAtEpochMillis = 20L)
        } catch (_: IllegalArgumentException) {
            failed = true
        }

        assertTrue(failed)
        assertEquals(listOf(CompletedRangeEntity(0, 0)), repository.getCompletedRanges())
        assertEquals(1, repository.observeReadingEvents().first().size)
    }

    @Test
    fun readingIsRejectedUntilCorpusIsLoaded() = runBlocking {
        var failed = false
        try {
            repository.recordReading(0, 0, readEpochDay = 19910L, recordedAtEpochMillis = 10L)
        } catch (_: IllegalArgumentException) {
            failed = true
        }

        assertTrue(failed)
        assertEquals(emptyList<CompletedRangeEntity>(), repository.getCompletedRanges())
        assertTrue(repository.observeReadingEvents().first().isEmpty())
    }

    @Test
    fun nonContiguousCorpusReplacementIsRejectedWithoutChangingStoredData() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        repository.recordReading(0, 1, readEpochDay = 19910L, recordedAtEpochMillis = 10L)
        val nonContiguousCorpus = syntheticCorpus().mapIndexed { index, verse ->
            if (index == 2) verse.copy(ordinal = 3) else verse
        }

        var failed = false
        try {
            repository.replaceCorpus(nonContiguousCorpus)
        } catch (_: IllegalArgumentException) {
            failed = true
        }

        assertTrue(failed)
        assertEquals(syntheticCorpus(), repository.getCorpusVerses())
        assertEquals(listOf(CompletedRangeEntity(0, 1)), repository.getCompletedRanges())
    }

    @Test
    fun corpusInsertConstraintFailureRollsBackDeleteAndKeepsProgress() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        repository.recordReading(0, 1, readEpochDay = 19910L, recordedAtEpochMillis = 10L)
        val duplicateReference = syntheticCorpus().toMutableList().apply {
            this[1] = this[1].copy(verse = this[0].verse)
        }

        var daoFailed = false
        try {
            // Exercise the DAO transaction rollback path directly because repository validation rejects duplicates beforehand.
            db.peregrinusDao().replaceCorpus(duplicateReference)
        } catch (_: SQLiteConstraintException) {
            daoFailed = true
        }

        assertTrue(daoFailed)
        assertEquals(syntheticCorpus(), repository.getCorpusVerses())
        assertEquals(listOf(CompletedRangeEntity(0, 1)), repository.getCompletedRanges())
        assertEquals(1, repository.observeReadingEvents().first().size)

        var repoFailed = false
        try {
            repository.replaceCorpus(duplicateReference)
        } catch (_: IllegalArgumentException) {
            repoFailed = true
        }

        assertTrue(repoFailed)
        assertEquals(syntheticCorpus(), repository.getCorpusVerses())
    }

    @Test
    fun smallerCorpusReplacementWithProgressIsRejectedAndPreservesAllData() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        repository.savePlan(validWeeklyPlan())
        repository.recordReading(0, 2, readEpochDay = 19910L, recordedAtEpochMillis = 10L)

        var failed = false
        try {
            repository.replaceCorpus(syntheticCorpus().take(2))
        } catch (_: IllegalArgumentException) {
            failed = true
        }

        assertTrue(failed)
        assertEquals(syntheticCorpus(), repository.getCorpusVerses())
        assertEquals(validWeeklyPlan(), repository.getPlan())
        assertEquals(listOf(CompletedRangeEntity(0, 2)), repository.getCompletedRanges())
        assertEquals(1, repository.observeReadingEvents().first().size)
    }

    @Test
    fun alteredReferenceCorpusReplacementWithProgressIsRejected() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        repository.savePlan(validWeeklyPlan())
        repository.recordReading(0, 1, readEpochDay = 19910L, recordedAtEpochMillis = 10L)
        val shifted = syntheticCorpus().mapIndexed { index, verse ->
            if (index == 3) verse.copy(chapter = 2, verse = 1) else verse
        }

        var failed = false
        try {
            repository.replaceCorpus(shifted)
        } catch (_: IllegalArgumentException) {
            failed = true
        }

        assertTrue(failed)
        assertEquals(syntheticCorpus(), repository.getCorpusVerses())
        assertEquals(validWeeklyPlan(), repository.getPlan())
        assertEquals(listOf(CompletedRangeEntity(0, 1)), repository.getCompletedRanges())
        assertEquals(1, repository.observeReadingEvents().first().size)
    }

    @Test
    fun revertedOnlyHistoryStillProtectsCorpusMapping() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        val eventId = repository.recordReading(0, 1, readEpochDay = 19910L, recordedAtEpochMillis = 10L)
        assertTrue(repository.undoEvent(eventId))
        assertTrue(repository.getCompletedRanges().isEmpty())

        var failed = false
        try {
            repository.replaceCorpus(syntheticCorpus().take(3))
        } catch (_: IllegalArgumentException) {
            failed = true
        }

        assertTrue(failed)
        assertEquals(syntheticCorpus(), repository.getCorpusVerses())
        assertEquals(1, repository.observeReadingEvents().first().size)
    }

    @Test
    fun corpusReplacementWithIdenticalReferencesUpdatesWordCountsAndPreservesProgress() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        repository.savePlan(validWeeklyPlan())
        repository.recordReading(0, 1, readEpochDay = 19910L, recordedAtEpochMillis = 10L)
        val recounted = syntheticCorpus().map { it.copy(wordCount = it.wordCount + 5) }

        repository.replaceCorpus(recounted)

        assertEquals(recounted, repository.getCorpusVerses())
        assertEquals(validWeeklyPlan(), repository.getPlan())
        assertEquals(listOf(CompletedRangeEntity(0, 1)), repository.getCompletedRanges())
        assertEquals(1, repository.observeReadingEvents().first().size)
    }

    @Test
    fun outOfOrderAndNonBijectiveBookMappingsAreRejected() = runBlocking {
        val outOfOrder = listOf(
            CorpusVerseEntity(ordinal = 0, bookId = "gen", bookOrder = 1, chapter = 1, verse = 2, wordCount = 10),
            CorpusVerseEntity(ordinal = 1, bookId = "gen", bookOrder = 1, chapter = 1, verse = 1, wordCount = 20),
        )
        var orderFailed = false
        try {
            repository.replaceCorpus(outOfOrder)
        } catch (_: IllegalArgumentException) {
            orderFailed = true
        }
        assertTrue(orderFailed)

        val sameOrderDifferentId = listOf(
            CorpusVerseEntity(ordinal = 0, bookId = "gen", bookOrder = 1, chapter = 1, verse = 1, wordCount = 10),
            CorpusVerseEntity(ordinal = 1, bookId = "exo", bookOrder = 1, chapter = 1, verse = 2, wordCount = 20),
        )
        var sameOrderFailed = false
        try {
            repository.replaceCorpus(sameOrderDifferentId)
        } catch (_: IllegalArgumentException) {
            sameOrderFailed = true
        }
        assertTrue(sameOrderFailed)

        val sameIdDifferentOrder = listOf(
            CorpusVerseEntity(ordinal = 0, bookId = "gen", bookOrder = 1, chapter = 1, verse = 1, wordCount = 10),
            CorpusVerseEntity(ordinal = 1, bookId = "gen", bookOrder = 2, chapter = 1, verse = 1, wordCount = 20),
        )
        var sameIdFailed = false
        try {
            repository.replaceCorpus(sameIdDifferentOrder)
        } catch (_: IllegalArgumentException) {
            sameIdFailed = true
        }
        assertTrue(sameIdFailed)

        assertTrue(repository.getCorpusVerses().isEmpty())
    }

    @Test
    fun planCorpusAndProgressSurviveDatabaseCloseAndReopen() = runBlocking {
        val databaseName = "peregrinus-reopen-${System.nanoTime()}.db"
        val expectedCorpus = syntheticCorpus()
        try {
            val firstDatabase = Room.databaseBuilder(context, PeregrinusDatabase::class.java, databaseName)
                .allowMainThreadQueries()
                .build()
            try {
                val firstRepository = ReadingRepository(firstDatabase)
                firstRepository.replaceCorpus(expectedCorpus)
                firstRepository.savePlan(validWeeklyPlan())
                firstRepository.recordReading(1, 2, readEpochDay = 19910L, recordedAtEpochMillis = 10L)
            } finally {
                firstDatabase.close()
            }

            val reopenedDatabase = Room.databaseBuilder(context, PeregrinusDatabase::class.java, databaseName)
                .allowMainThreadQueries()
                .build()
            try {
                val reopenedRepository = ReadingRepository(reopenedDatabase)
                assertEquals(expectedCorpus, reopenedRepository.getCorpusVerses())
                assertEquals(validWeeklyPlan(), reopenedRepository.getPlan())
                assertEquals(listOf(CompletedRangeEntity(1, 2)), reopenedRepository.getCompletedRanges())
                assertEquals(1, reopenedRepository.observeReadingEvents().first().size)
            } finally {
                reopenedDatabase.close()
            }
        } finally {
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun preferencesStoreRoundTripsThemeAndEstimatedTime() = runBlocking {
        val tempFile = File.createTempFile("peregrinus_prefs_test", ".preferences_pb")
        tempFile.deleteOnExit()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { tempFile }
            val store = UserPreferencesStore(dataStore)

            assertEquals(UserPreferences(ThemeMode.SYSTEM, true), store.preferences.first())
            store.setThemeMode(ThemeMode.DARK)
            store.setShowEstimatedTime(false)
            assertEquals(UserPreferences(ThemeMode.DARK, false), store.preferences.first())
        } finally {
            scope.cancel()
        }
    }
}
