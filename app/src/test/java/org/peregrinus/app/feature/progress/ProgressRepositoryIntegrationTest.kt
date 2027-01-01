package org.peregrinus.app.feature.progress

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
import org.peregrinus.app.data.CorpusVerseEntity
import org.peregrinus.app.data.PeregrinusDatabase
import org.peregrinus.app.data.ReadingRepository
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ProgressRepositoryIntegrationTest {
    private lateinit var context: Context
    private lateinit var db: PeregrinusDatabase
    private lateinit var repository: ReadingRepository
    private val millisPerDay = 86_400_000L
    private val today = 19_792L // 2024-03-10

    // Test-only verifier for synthetic fixtures; production injects the BLIVRE verifier from PeregrinusContainer.
    private val syntheticTestVerifier = CorpusCompletenessVerifier { it.isNotEmpty() }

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

    private fun twoBookSyntheticCorpus(): List<CorpusVerseEntity> = listOf(
        CorpusVerseEntity(ordinal = 0, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 1, wordCount = 10),
        CorpusVerseEntity(ordinal = 1, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 2, wordCount = 20),
        CorpusVerseEntity(ordinal = 2, bookId = "synthetic_a", bookOrder = 1, chapter = 2, verse = 1, wordCount = 30),
        CorpusVerseEntity(ordinal = 3, bookId = "synthetic_b", bookOrder = 2, chapter = 1, verse = 1, wordCount = 40),
    )

    private fun sixtySixBookSyntheticCorpus(): List<CorpusVerseEntity> =
        (1..66).map { order ->
            CorpusVerseEntity(
                ordinal = order - 1,
                bookId = "synthetic_$order",
                bookOrder = order,
                chapter = 1,
                verse = 1,
                wordCount = 10,
            )
        }

    @Test
    fun emptyDatabaseReportsMissingCorpusHonestly() = runBlocking {
        val snapshot = ProgressRepositoryBridge.observeProgress(
            repository = repository,
            todayEpochDay = { today },
        ).first()

        assertTrue(snapshot is ProgressSnapshot.Unavailable)
        assertEquals(CorpusAvailability.MISSING, (snapshot as ProgressSnapshot.Unavailable).availability)
    }

    @Test
    fun partialCorpusWithDefaultVerifierReportsIncompleteWithoutFakePercentage() = runBlocking {
        repository.replaceCorpus(twoBookSyntheticCorpus())
        repository.recordReading(0, 1, readEpochDay = today, recordedAtEpochMillis = today * millisPerDay)

        val snapshot = ProgressRepositoryBridge.observeProgress(
            repository = repository,
            todayEpochDay = { today },
        ).first()

        assertTrue(snapshot is ProgressSnapshot.Unavailable)
        assertEquals(CorpusAvailability.INCOMPLETE, (snapshot as ProgressSnapshot.Unavailable).availability)
    }

    @Test
    fun sixtySixBookSyntheticCorpusWithoutVerificationReportsIncompleteByDefault() = runBlocking {
        // Regression: 66 book IDs (1 verse each) without authorized provenance verification MUST NOT count as complete.
        repository.replaceCorpus(sixtySixBookSyntheticCorpus())
        repository.recordReading(0, 32, readEpochDay = today, recordedAtEpochMillis = today * millisPerDay)

        val snapshot = ProgressRepositoryBridge.observeProgress(
            repository = repository,
            todayEpochDay = { today },
        ).first()

        assertTrue(snapshot is ProgressSnapshot.Unavailable)
        val unavailable = snapshot as ProgressSnapshot.Unavailable
        assertEquals(CorpusAvailability.INCOMPLETE, unavailable.availability)
        assertTrue(unavailable.reason.contains("BLIVRE"))
    }

    @Test
    fun explicitTestVerifierAllowsSixtySixBookSyntheticFixtureCalculation() = runBlocking {
        repository.replaceCorpus(sixtySixBookSyntheticCorpus())
        repository.recordReading(0, 32, readEpochDay = today, recordedAtEpochMillis = today * millisPerDay)

        val snapshot = ProgressRepositoryBridge.observeProgress(
            repository = repository,
            todayEpochDay = { today },
            completenessVerifier = syntheticTestVerifier,
        ).first() as ProgressSnapshot.Ready

        assertEquals(330L, snapshot.totalReadWords)
        assertEquals(660L, snapshot.totalWords)
        assertEquals(50.0, snapshot.totalProgressPercent, 1e-9)
        assertEquals(66, snapshot.books.size)
    }

    @Test
    fun reactiveFlowUpdatesWordWeightedProgressHistoryAndUndoFromRepository() = runBlocking {
        repository.replaceCorpus(twoBookSyntheticCorpus())

        // Duplicate + retroactive + overlap
        repository.recordReading(0, 0, readEpochDay = today - 2, recordedAtEpochMillis = (today - 2) * millisPerDay)
        val retroactiveId = repository.recordReading(
            firstOrdinal = 0,
            lastOrdinal = 1,
            readEpochDay = today - 5,
            recordedAtEpochMillis = today * millisPerDay + 5_000L,
        )

        val beforeUndo = ProgressRepositoryBridge.observeProgress(
            repository = repository,
            todayEpochDay = { today },
            completenessVerifier = syntheticTestVerifier,
        ).first() as ProgressSnapshot.Ready

        assertEquals(30L, beforeUndo.totalReadWords)
        assertEquals(100L, beforeUndo.totalWords)
        assertEquals(30.0, beforeUndo.totalProgressPercent, 1e-9)
        assertEquals(ChapterReadStatus.COMPLETED, beforeUndo.books[0].chapters[0].status)
        // Retroactive entry appears in real reading-date order (older than today - 2).
        assertEquals(listOf(today - 2, today - 5), beforeUndo.history.map { it.readEpochDay })
        assertTrue(beforeUndo.history.last().isRetroactive)

        assertTrue(repository.undoEvent(retroactiveId))

        val afterUndo = ProgressRepositoryBridge.observeProgress(
            repository = repository,
            todayEpochDay = { today },
            completenessVerifier = syntheticTestVerifier,
        ).first() as ProgressSnapshot.Ready

        assertEquals(10L, afterUndo.totalReadWords)
        assertEquals(10.0, afterUndo.totalProgressPercent, 1e-9)
        assertEquals(ChapterReadStatus.PARTIAL, afterUndo.books[0].chapters[0].status)
        assertEquals(1, afterUndo.history.size)
        assertFalse(afterUndo.history.any { it.eventId == retroactiveId })
    }

    @Test
    fun closedDatabaseIsReportedAsUnavailableWithoutCrashing() = runBlocking {
        repository.replaceCorpus(twoBookSyntheticCorpus())
        db.close()

        val snapshot = ProgressRepositoryBridge.observeProgress(
            repository = repository,
            todayEpochDay = { today },
            completenessVerifier = syntheticTestVerifier,
        ).first()

        assertTrue(snapshot is ProgressSnapshot.Unavailable)
        assertEquals(CorpusAvailability.INCOMPLETE, (snapshot as ProgressSnapshot.Unavailable).availability)
    }
}
