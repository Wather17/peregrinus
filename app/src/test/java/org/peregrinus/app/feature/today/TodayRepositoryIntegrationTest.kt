package org.peregrinus.app.feature.today

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.peregrinus.app.data.CorpusVerseEntity
import org.peregrinus.app.data.PeregrinusDatabase
import org.peregrinus.app.data.ReadingRepository
import org.peregrinus.app.data.UserPreferencesStore
import org.peregrinus.app.feature.plan.PlanConfiguration
import org.peregrinus.app.feature.plan.ReadingSchedule
import org.peregrinus.app.feature.plan.toEntity
import org.peregrinus.app.feature.progress.CorpusCompletenessVerifier
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class TodayRepositoryIntegrationTest {
    private lateinit var context: Context
    private lateinit var db: PeregrinusDatabase
    private lateinit var repository: ReadingRepository
    private lateinit var prefsFile: File
    private lateinit var prefsScope: CoroutineScope
    private lateinit var preferencesStore: UserPreferencesStore

    private val anchorDate = LocalDate.of(2024, 3, 4) // Monday
    private val anchorDay = anchorDate.toEpochDay()
    private val syntheticVerifier = CorpusCompletenessVerifier { it.isNotEmpty() }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = ReadingRepository(db)
        prefsFile = File.createTempFile("peregrinus_today_prefs", ".preferences_pb")
        prefsFile.deleteOnExit()
        prefsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        preferencesStore = UserPreferencesStore(
            PreferenceDataStoreFactory.create(scope = prefsScope) { prefsFile },
        )
    }

    @After
    fun tearDown() {
        prefsScope.cancel()
        db.close()
    }

    private fun syntheticCorpus(): List<CorpusVerseEntity> = listOf(
        CorpusVerseEntity(ordinal = 0, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 1, wordCount = 100),
        CorpusVerseEntity(ordinal = 1, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 2, wordCount = 50),
        CorpusVerseEntity(ordinal = 2, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 3, wordCount = 200),
    )

    @Test
    fun emptyAndUnverifiedSixtySixBookCorpusRemainFailClosedAndBlockRecording() = runBlocking {
        val emptyState = TodayRepositoryBridge.observeTodayState(
            repository = repository,
            preferencesStore = preferencesStore,
            todayEpochDay = { anchorDay },
        ).first()
        assertEquals(TodayPlanStatus.NO_CORPUS, emptyState.status)
        assertFalse(emptyState.hasCorpus)

        val sixtySix = (1..66).map { order ->
            CorpusVerseEntity(order - 1, "synthetic_$order", order, 1, 1, 10)
        }
        repository.replaceCorpus(sixtySix)
        val unverifiedState = TodayRepositoryBridge.observeTodayState(
            repository = repository,
            preferencesStore = preferencesStore,
            todayEpochDay = { anchorDay },
        ).first()
        assertEquals(TodayPlanStatus.NO_CORPUS, unverifiedState.status)
        assertFalse(unverifiedState.hasCorpus)
        assertTrue(unverifiedState.recommendedSegments.isEmpty())
        assertNull(unverifiedState.estimatedMinutes)
        assertTrue(unverifiedState.feedbackMessage!!.contains("issue #3"))

        // Recording recommended segment OR manual reading MUST stay blocked when verifier is default fail-closed.
        val blockedSegment = TodayRepositoryBridge.recordSegment(
            repository = repository,
            segment = TodayRecommendedSegment(
                firstOrdinal = 0,
                lastOrdinal = 0,
                label = "synthetic_1 1:1",
                words = 10L,
                completed = false,
                epochDay = anchorDay,
            ),
            todayEpochDay = anchorDay,
            recordedAtEpochMillis = 1_000L,
        )
        assertTrue(blockedSegment is TodayRecordingOutcome.Invalid)

        val blockedManual = TodayRepositoryBridge.recordManualReading(
            repository = repository,
            draft = ManualReadingDraft(
                startBookId = "synthetic_1",
                startChapterText = "1",
                startVerseText = "1",
                readDateText = "2024-03-04",
            ),
            todayEpochDay = anchorDay,
            recordedAtEpochMillis = 1_000L,
        )
        assertTrue(blockedManual is TodayRecordingOutcome.Invalid)
        assertEquals("Dataset indisponível ou não verificado (issue #3).", (blockedManual as TodayRecordingOutcome.Invalid).feedback)
        assertTrue(repository.observeReadingEvents().first().isEmpty())
    }

    @Test
    fun recordManualRetroactivePreventsDuplicateAndUndoRecomputesPlanner() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        val plan = PlanConfiguration(
            startEpochDay = anchorDay,
            endEpochDay = anchorDay,
            schedule = ReadingSchedule.shift12x36(anchorDay, readOnShiftDay = true),
            wordsPerMinute = 200,
            dailyWordLimit = 500L,
            marginFraction = 0.0,
        )
        repository.savePlan(plan.toEntity(updatedAtEpochMillis = 1_000L))

        // Future date must be rejected without writing to Room.
        val futureOutcome = TodayRepositoryBridge.recordManualReading(
            repository = repository,
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "1",
                readDateText = "2024-03-05",
            ),
            todayEpochDay = anchorDay,
            recordedAtEpochMillis = 2_000L,
            completenessVerifier = syntheticVerifier,
        )
        assertTrue(futureOutcome is TodayRecordingOutcome.Invalid)
        assertTrue(repository.observeReadingEvents().first().isEmpty())

        // Record middle verse (ordinal 1) retroactively on leap day 2024-02-29.
        val recorded = TodayRepositoryBridge.recordManualReading(
            repository = repository,
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "2",
                readDateText = "2024-02-29",
            ),
            todayEpochDay = anchorDay,
            recordedAtEpochMillis = 3_000L,
            completenessVerifier = syntheticVerifier,
        ) as TodayRecordingOutcome.Recorded

        // Planner now splits today's recommendation into 2 non-contiguous segments (0..0 and 2..2).
        val afterMiddle = TodayRepositoryBridge.observeTodayState(
            repository = repository,
            preferencesStore = preferencesStore,
            todayEpochDay = { anchorDay },
            completenessVerifier = syntheticVerifier,
        ).first()
        assertEquals(TodayPlanStatus.ACTIVE, afterMiddle.status)
        assertEquals(2, afterMiddle.recommendedSegments.size)
        assertEquals(50L, afterMiddle.totalReadWords)
        assertEquals(2, afterMiddle.estimatedMinutes)
        assertTrue(afterMiddle.recalculated)

        // Duplicate entry MUST NOT insert another row or inflate progress.
        val dupOutcome = TodayRepositoryBridge.recordManualReading(
            repository = repository,
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "2",
                readDateText = "2024-03-04",
            ),
            todayEpochDay = anchorDay,
            recordedAtEpochMillis = 4_000L,
            completenessVerifier = syntheticVerifier,
        )
        assertTrue(dupOutcome is TodayRecordingOutcome.AlreadyRead)
        assertEquals(1, repository.observeReadingEvents().first().size)

        // DataStore showEstimatedTime = false hides estimatedMinutes.
        preferencesStore.setShowEstimatedTime(false)
        val noTimeState = TodayRepositoryBridge.observeTodayState(
            repository = repository,
            preferencesStore = preferencesStore,
            todayEpochDay = { anchorDay },
            completenessVerifier = syntheticVerifier,
        ).first()
        assertNull(noTimeState.estimatedMinutes)

        // Undo reverts the event and restores single contiguous recommendation 0..2.
        assertTrue(TodayRepositoryBridge.undoEvent(repository, recorded.eventId))
        val afterUndo = TodayRepositoryBridge.observeTodayState(
            repository = repository,
            preferencesStore = preferencesStore,
            todayEpochDay = { anchorDay },
            completenessVerifier = syntheticVerifier,
        ).first()
        assertEquals(0L, afterUndo.totalReadWords)
        assertEquals(1, afterUndo.recommendedSegments.size)
        assertEquals(0, afterUndo.recommendedSegments.single().firstOrdinal)
        assertEquals(2, afterUndo.recommendedSegments.single().lastOrdinal)
    }

    @Test
    fun localEpochDayUsesDeviceTimezoneNotUtcForTodayAndRetroactiveValidation() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        val rioBranco = ZoneId.of("America/Rio_Branco") // UTC-5
        // 2024-03-05T02:00:00Z is still 2024-03-04T21:00:00-05:00 locally.
        val instantMillis = Instant.parse("2024-03-05T02:00:00Z").toEpochMilli()
        val localToday = TodayRepositoryBridge.localEpochDay(instantMillis, rioBranco)
        assertEquals(LocalDate.of(2024, 3, 4).toEpochDay(), localToday)

        // UTC date (2024-03-05) is still in the future locally and MUST be rejected.
        val utcNextDay = TodayRepositoryBridge.recordManualReading(
            repository = repository,
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "1",
                readDateText = "2024-03-05",
            ),
            todayEpochDay = localToday,
            recordedAtEpochMillis = instantMillis,
            completenessVerifier = syntheticVerifier,
        )
        assertTrue(utcNextDay is TodayRecordingOutcome.Invalid)

        // Local date (2024-03-04) and retroactive date (2024-03-03) MUST succeed.
        val localRecord = TodayRepositoryBridge.recordManualReading(
            repository = repository,
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "1",
                readDateText = "2024-03-04",
            ),
            todayEpochDay = localToday,
            recordedAtEpochMillis = instantMillis,
            completenessVerifier = syntheticVerifier,
        )
        assertTrue(localRecord is TodayRecordingOutcome.Recorded)

        val retroactive = TodayRepositoryBridge.recordManualReading(
            repository = repository,
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "2",
                readDateText = "2024-03-03",
            ),
            todayEpochDay = localToday,
            recordedAtEpochMillis = instantMillis + 1_000L,
            completenessVerifier = syntheticVerifier,
        ) as TodayRecordingOutcome.Recorded
        assertEquals(LocalDate.of(2024, 3, 3).toEpochDay(), retroactive.undoBanner.readEpochDay)
    }

    @Test
    fun futureStartEpochDayReturnsRestDayWithoutPrematureRecommendation() = runBlocking {
        repository.replaceCorpus(syntheticCorpus())
        val futurePlan = PlanConfiguration(
            startEpochDay = anchorDay + 3,
            endEpochDay = anchorDay + 10,
            schedule = ReadingSchedule.shift12x36(anchorDay + 3, readOnShiftDay = true),
            wordsPerMinute = 200,
            dailyWordLimit = 500L,
            marginFraction = 0.0,
        )
        repository.savePlan(futurePlan.toEntity(updatedAtEpochMillis = 1_000L))

        val state = TodayRepositoryBridge.observeTodayState(
            repository = repository,
            preferencesStore = preferencesStore,
            todayEpochDay = { anchorDay },
            completenessVerifier = syntheticVerifier,
        ).first()
        assertEquals(TodayPlanStatus.REST_DAY, state.status)
        assertTrue(state.recommendedSegments.isEmpty())
        assertEquals(anchorDay + 3, state.recommendedEpochDay)
    }
}
