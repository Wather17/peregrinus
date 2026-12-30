package org.peregrinus.app.data.export

import android.content.Context
import androidx.room.Room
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
import org.peregrinus.app.data.ReadingPlanEntity
import org.peregrinus.app.data.ReadingRepository
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BackupRepositoryIntegrationTest {
    private lateinit var context: Context
    private lateinit var db: PeregrinusDatabase
    private lateinit var readingRepository: ReadingRepository
    private lateinit var backupRepository: LocalBackupRepository

    // Test-only verifier for synthetic fixtures; production defaults to fail-closed `{ false }`.
    private val syntheticVerifier: (List<BackupCorpusReference>) -> Boolean = { it.isNotEmpty() }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        readingRepository = ReadingRepository(db)
        backupRepository = LocalBackupRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun syntheticCorpus(): List<CorpusVerseEntity> = listOf(
        CorpusVerseEntity(ordinal = 0, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 1, wordCount = 10),
        CorpusVerseEntity(ordinal = 1, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 2, wordCount = 20),
        CorpusVerseEntity(ordinal = 2, bookId = "synthetic_a", bookOrder = 1, chapter = 2, verse = 1, wordCount = 30),
        CorpusVerseEntity(ordinal = 3, bookId = "synthetic_b", bookOrder = 2, chapter = 1, verse = 1, wordCount = 40),
    )

    private fun samplePlan(endEpochDay: Long = 20_088L, mode: String = ReadingPlanEntity.SCHEDULE_MODE_WEEKLY): ReadingPlanEntity =
        if (mode == ReadingPlanEntity.SCHEDULE_MODE_WEEKLY) {
            ReadingPlanEntity(
                startEpochDay = 19_786L,
                endEpochDay = endEpochDay,
                readingDaysMask = 0b0010101,
                scheduleMode = ReadingPlanEntity.SCHEDULE_MODE_WEEKLY,
                cyclePattern = null,
                cycleAnchorEpochDay = null,
                wordsPerMinute = 200,
                dailyWordLimit = 3000L,
                marginFraction = 0.15,
                updatedAtEpochMillis = 1_000L,
            )
        } else {
            ReadingPlanEntity(
                startEpochDay = 19_786L,
                endEpochDay = endEpochDay,
                readingDaysMask = 0,
                scheduleMode = ReadingPlanEntity.SCHEDULE_MODE_CYCLIC,
                cyclePattern = "10",
                cycleAnchorEpochDay = 19_786L,
                wordsPerMinute = 220,
                dailyWordLimit = 2500L,
                marginFraction = 0.0,
                updatedAtEpochMillis = 2_000L,
            )
        }

    @Test
    fun planOnlyExportAndImportWorkWithoutCorpusAndPreserveExistingHistory() = runBlocking {
        // Export plan-only with no corpus loaded.
        readingRepository.savePlan(samplePlan())
        val exported = (backupRepository.exportBackup() as BackupResult.Success).value
        assertFalse(exported.contains("word_count"))

        // Import into empty DB without corpus succeeds without requiring overwrite confirmation.
        val freshDb = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val freshBackupRepo = LocalBackupRepository(freshDb)
            val imported = backupRepositorySummary(freshBackupRepo.importBackup(exported))
            assertTrue(imported.planUpdated)
            assertEquals(0, imported.importedEvents)
            assertEquals(samplePlan(), freshDb.peregrinusDao().getPlan())
        } finally {
            freshDb.close()
        }

        // Importing a plan-only backup into a DB WITH existing history requires explicit confirmation
        // and MUST preserve reading_events and completed_ranges even when confirmed.
        readingRepository.replaceCorpus(syntheticCorpus())
        readingRepository.recordReading(0, 1, readEpochDay = 19_786L, recordedAtEpochMillis = 100L)

        val rejected = backupRepository.importBackup(exported) as BackupResult.Failure
        assertEquals(BackupErrorCode.OVERWRITE_CONFIRMATION_REQUIRED, rejected.code)

        val confirmed = backupRepositorySummary(
            backupRepository.importBackup(exported, confirmOverwriteExisting = true),
        )
        assertTrue(confirmed.planUpdated)
        assertTrue(confirmed.historyPreserved)
        assertEquals(1, readingRepository.observeReadingEvents().first().size)
        assertEquals(listOf(CompletedRangeEntity(0, 1)), readingRepository.getCompletedRanges())
    }

    @Test
    fun roundTrips12x36PlanWithDuplicatesRevertedAndEnforcesFailClosedVerifier() = runBlocking {
        readingRepository.replaceCorpus(syntheticCorpus())
        readingRepository.savePlan(samplePlan(mode = ReadingPlanEntity.SCHEDULE_MODE_CYCLIC))
        readingRepository.recordReading(0, 1, readEpochDay = 19_786L, recordedAtEpochMillis = 10L)
        // Duplicate active range + reverted event.
        readingRepository.recordReading(1, 1, readEpochDay = 19_787L, recordedAtEpochMillis = 20L)
        val revertedId = readingRepository.recordReading(2, 3, readEpochDay = 19_785L, recordedAtEpochMillis = 30L)
        assertTrue(readingRepository.undoEvent(revertedId))

        val exported = (backupRepository.exportBackup() as BackupResult.Success).value

        val targetDb = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val targetRepo = ReadingRepository(targetDb)
            val targetBackupRepo = LocalBackupRepository(targetDb)
            targetRepo.replaceCorpus(syntheticCorpus())

            // Default production verifier MUST fail closed even with identical corpus.
            val unverified = targetBackupRepo.importBackup(
                rawJson = exported,
                confirmOverwriteExisting = true,
            ) as BackupResult.Failure
            assertEquals(BackupErrorCode.CORPUS_UNVERIFIED, unverified.code)
            assertTrue(targetRepo.observeReadingEvents().first().isEmpty())

            // Explicit test verifier restores plan, all 3 events (2 active + 1 reverted), and normalized ranges.
            val summary = backupRepositorySummary(
                targetBackupRepo.importBackup(
                    rawJson = exported,
                    confirmOverwriteExisting = true,
                    isCorpusVerifiedComplete = syntheticVerifier,
                ),
            )
            assertTrue(summary.planUpdated)
            assertEquals(3, summary.importedEvents)
            assertEquals(2, summary.activeEvents)
            assertEquals(1, summary.revertedEvents)
            assertEquals(1, summary.normalizedRangeCount)
            assertFalse(summary.historyPreserved)
            assertEquals(samplePlan(mode = ReadingPlanEntity.SCHEDULE_MODE_CYCLIC), targetRepo.getPlan())
            assertEquals(listOf(CompletedRangeEntity(0, 1)), targetRepo.getCompletedRanges())
            assertEquals(3, targetRepo.observeReadingEvents().first().size)
        } finally {
            targetDb.close()
        }
    }

    @Test
    fun rejectsUnconfirmedOverwriteAndFingerprintMismatchPreservingExistingState() = runBlocking {
        readingRepository.replaceCorpus(syntheticCorpus())
        val originalPlan = samplePlan(endEpochDay = 20_000L)
        readingRepository.savePlan(originalPlan)
        readingRepository.recordReading(0, 0, readEpochDay = 19_786L, recordedAtEpochMillis = 10L)
        val exported = (backupRepository.exportBackup() as BackupResult.Success).value

        // Overwrite without confirmation must fail and preserve state.
        val unconfirmed = backupRepository.importBackup(
            rawJson = exported,
            confirmOverwriteExisting = false,
            isCorpusVerifiedComplete = syntheticVerifier,
        ) as BackupResult.Failure
        assertEquals(BackupErrorCode.OVERWRITE_CONFIRMATION_REQUIRED, unconfirmed.code)
        assertEquals(originalPlan, readingRepository.getPlan())
        assertEquals(listOf(CompletedRangeEntity(0, 0)), readingRepository.getCompletedRanges())

        // Shifted corpus with same size must fail FINGERPRINT_MISMATCH and preserve DB.
        val shiftedDb = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val shiftedRepo = ReadingRepository(shiftedDb)
            val shiftedBackupRepo = LocalBackupRepository(shiftedDb)
            val shiftedCorpus = syntheticCorpus().mapIndexed { index, verse ->
                if (index == 3) verse.copy(chapter = 2, verse = 1) else verse
            }
            shiftedRepo.replaceCorpus(shiftedCorpus)
            shiftedRepo.savePlan(samplePlan(endEpochDay = 20_500L))
            shiftedRepo.recordReading(2, 2, readEpochDay = 19_788L, recordedAtEpochMillis = 50L)

            val mismatch = shiftedBackupRepo.importBackup(
                rawJson = exported,
                confirmOverwriteExisting = true,
                isCorpusVerifiedComplete = syntheticVerifier,
            ) as BackupResult.Failure
            assertEquals(BackupErrorCode.FINGERPRINT_MISMATCH, mismatch.code)
            assertEquals(20_500L, shiftedRepo.getPlan()!!.endEpochDay)
            assertEquals(listOf(CompletedRangeEntity(2, 2)), shiftedRepo.getCompletedRanges())
        } finally {
            shiftedDb.close()
        }
    }

    @Test
    fun midTransactionFailureRollsBackPlanEventsAndCompletedRanges() = runBlocking {
        readingRepository.replaceCorpus(syntheticCorpus())
        val initialPlan = samplePlan(endEpochDay = 20_000L)
        readingRepository.savePlan(initialPlan)
        readingRepository.recordReading(0, 0, readEpochDay = 19_786L, recordedAtEpochMillis = 10L)

        // Build valid backup targeting the same corpus with updated plan + range 1..2.
        val sourceDb = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val backupJson = try {
            val sourceRepo = ReadingRepository(sourceDb)
            sourceRepo.replaceCorpus(syntheticCorpus())
            sourceRepo.savePlan(samplePlan(endEpochDay = 20_999L))
            sourceRepo.recordReading(1, 2, readEpochDay = 19_790L, recordedAtEpochMillis = 99L)
            (LocalBackupRepository(sourceDb).exportBackup() as BackupResult.Success).value
        } finally {
            sourceDb.close()
        }

        // Force failure on the final write (completed_ranges INSERT) to verify full transaction rollback.
        db.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER fail_completed_ranges_insert
            BEFORE INSERT ON completed_ranges
            BEGIN
                SELECT RAISE(ABORT, 'simulated failure');
            END
            """.trimIndent(),
        )

        val failure = backupRepository.importBackup(
            rawJson = backupJson,
            confirmOverwriteExisting = true,
            isCorpusVerifiedComplete = syntheticVerifier,
        ) as BackupResult.Failure
        assertEquals(BackupErrorCode.STORAGE_ERROR, failure.code)

        // All three tables must remain rolled back to their exact pre-import state.
        assertEquals(initialPlan, readingRepository.getPlan())
        assertEquals(listOf(CompletedRangeEntity(0, 0)), readingRepository.getCompletedRanges())
        assertEquals(1, readingRepository.observeReadingEvents().first().size)
        assertEquals(0, readingRepository.observeReadingEvents().first().single().firstOrdinal)
    }

    private fun backupRepositorySummary(result: BackupResult<BackupImportSummary>): BackupImportSummary =
        (result as BackupResult.Success).value
}
