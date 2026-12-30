package org.peregrinus.app.feature.today

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TodayLogicTest {
    // 2024-03-10 in UTC epoch days
    private val today = 19_792L

    private fun syntheticCorpus(): List<TodayCorpusVerse> = listOf(
        TodayCorpusVerse(ordinal = 0, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 1, wordCount = 100),
        TodayCorpusVerse(ordinal = 1, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 2, wordCount = 150),
        TodayCorpusVerse(ordinal = 2, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 3, wordCount = 200),
        TodayCorpusVerse(ordinal = 3, bookId = "synthetic_b", bookOrder = 2, chapter = 1, verse = 1, wordCount = 50),
    )

    @Test
    fun noCorpusStateHidesMetricsAndRecommendationsAndRejectsManualEntry() {
        val state = TodayLogic.buildNoCorpusState(todayEpochDay = today)
        assertEquals(TodayPlanStatus.NO_CORPUS, state.status)
        assertFalse(state.hasCorpus)
        assertEquals(0L, state.totalCorpusWords)
        assertEquals(0L, state.recommendedWords)
        assertNull(state.estimatedMinutes)
        assertTrue(state.recommendedSegments.isEmpty())

        val result = TodayLogic.validateManualReading(
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "1",
                readDateText = "2024-03-10",
            ),
            corpus = emptyList(),
            corpusComplete = false,
            completedRanges = emptyList(),
            todayEpochDay = today,
        )
        assertTrue(result is ManualReadingValidationResult.Invalid)
        assertTrue((result as ManualReadingValidationResult.Invalid).errors.containsKey(TodayField.GENERAL))
    }

    @Test
    fun noPlanStateReportsRealCorpusProgressWithoutFakeRecommendation() {
        val state = TodayLogic.buildNoPlanState(
            todayEpochDay = today,
            corpus = syntheticCorpus(),
            completedRanges = listOf(TodayOrdinalRange(0, 0)),
        )
        assertEquals(TodayPlanStatus.NO_PLAN, state.status)
        assertTrue(state.hasCorpus)
        assertEquals(100L, state.totalReadWords)
        assertEquals(500L, state.totalCorpusWords)
        assertTrue(state.recommendedSegments.isEmpty())
        assertNull(state.estimatedMinutes)
    }

    @Test
    fun preservesMultipleNonContiguousSegmentsOnSameDateAndEstimatesMinutes() {
        val segments = TodayLogic.buildRecommendedSegments(
            corpus = syntheticCorpus(),
            rangesOnDate = listOf(TodayOrdinalRange(2, 2), TodayOrdinalRange(0, 0)),
            completedRanges = listOf(TodayOrdinalRange(1, 1)),
            epochDay = today,
        )
        assertEquals(2, segments.size)
        assertEquals(0, segments[0].firstOrdinal)
        assertEquals("synthetic_a 1:1", segments[0].label)
        assertEquals(100L, segments[0].words)
        assertFalse(segments[0].completed)
        assertEquals(2, segments[1].firstOrdinal)
        assertEquals("synthetic_a 1:3", segments[1].label)
        assertEquals(200L, segments[1].words)
        assertFalse(segments[1].completed)

        val activeState = TodayUiState(
            todayEpochDay = today,
            status = TodayPlanStatus.ACTIVE,
            corpusComplete = true,
            recommendedEpochDay = today,
            recommendedSegments = segments,
            wordsPerMinute = 200,
            showEstimatedTime = true,
            totalReadWords = 150L,
            totalCorpusWords = 500L,
            recalculated = true,
        )
        assertEquals(300L, activeState.recommendedWords)
        // ceil(300 / 200) = 2 min
        assertEquals(2, activeState.estimatedMinutes)
        assertEquals(2, activeState.recommendedSegments.size)

        // Respects DataStore showEstimatedTime = false preference.
        assertNull(activeState.copy(showEstimatedTime = false).estimatedMinutes)
    }

    @Test
    fun coversAllPlanStatusesWithoutMisleadingData() {
        val restDay = TodayUiState(
            todayEpochDay = today,
            status = TodayPlanStatus.REST_DAY,
            corpusComplete = true,
            recommendedEpochDay = today + 1,
            totalCorpusWords = 500L,
        )
        assertEquals(TodayPlanStatus.REST_DAY, restDay.status)
        assertNull(restDay.estimatedMinutes)

        val overLimitVerse = TodayUiState(
            todayEpochDay = today,
            status = TodayPlanStatus.OVER_LIMIT,
            corpusComplete = true,
            totalCorpusWords = 500L,
            minimumDailyWordLimit = 200L,
            suggestedEndEpochDay = null,
        )
        assertEquals(200L, overLimitVerse.minimumDailyWordLimit)
        assertNull(overLimitVerse.suggestedEndEpochDay)

        val overdue = TodayUiState(
            todayEpochDay = today,
            status = TodayPlanStatus.DEADLINE_PASSED,
            corpusComplete = true,
            recommendedEpochDay = today + 2,
            suggestedEndEpochDay = today + 5,
            totalCorpusWords = 500L,
            recalculated = true,
        )
        assertTrue(overdue.recalculated)
        assertEquals(today + 5, overdue.suggestedEndEpochDay)

        val complete = TodayUiState(
            todayEpochDay = today,
            status = TodayPlanStatus.COMPLETE,
            corpusComplete = true,
            totalReadWords = 500L,
            totalCorpusWords = 500L,
        )
        assertEquals(1.0, complete.totalProgressFraction, 1e-9)
    }

    @Test
    fun manualReadingAllowsValidRetroactiveAndLeapDayAndForbidsFutureDates() {
        val retroactive = TodayLogic.validateManualReading(
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "1",
                endChapterText = "1",
                endVerseText = "2",
                readDateText = "2024-02-29",
            ),
            corpus = syntheticCorpus(),
            corpusComplete = true,
            completedRanges = emptyList(),
            todayEpochDay = today,
        )
        assertTrue(retroactive is ManualReadingValidationResult.Valid)
        val valid = (retroactive as ManualReadingValidationResult.Valid).reading
        assertEquals(0, valid.firstOrdinal)
        assertEquals(1, valid.lastOrdinal)
        assertEquals(19_782L, valid.readEpochDay) // 2024-02-29
        assertEquals(250L, valid.totalWords)
        assertEquals(250L, valid.newlyReadWords)
        assertEquals(0L, valid.alreadyReadWords)
        assertFalse(valid.isFullyDuplicate)

        val future = TodayLogic.validateManualReading(
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "1",
                readDateText = "2024-03-11",
            ),
            corpus = syntheticCorpus(),
            corpusComplete = true,
            completedRanges = emptyList(),
            todayEpochDay = today,
        )
        assertTrue(future is ManualReadingValidationResult.Invalid)
        assertTrue((future as ManualReadingValidationResult.Invalid).errors.containsKey(TodayField.READ_DATE))

        val badLeap = TodayLogic.validateManualReading(
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "1",
                readDateText = "2023-02-29",
            ),
            corpus = syntheticCorpus(),
            corpusComplete = true,
            completedRanges = emptyList(),
            todayEpochDay = today,
        )
        assertTrue(badLeap is ManualReadingValidationResult.Invalid)
        assertTrue((badLeap as ManualReadingValidationResult.Invalid).errors.containsKey(TodayField.READ_DATE))
    }

    @Test
    fun manualReadingRejectsInvertedOrOutOfCorpusRanges() {
        val inverted = TodayLogic.validateManualReading(
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "3",
                endBookId = "synthetic_a",
                endChapterText = "1",
                endVerseText = "1",
                readDateText = "2024-03-10",
            ),
            corpus = syntheticCorpus(),
            corpusComplete = true,
            completedRanges = emptyList(),
            todayEpochDay = today,
        )
        assertTrue(inverted is ManualReadingValidationResult.Invalid)
        assertTrue((inverted as ManualReadingValidationResult.Invalid).errors.containsKey(TodayField.END_VERSE))

        val missingVerse = TodayLogic.validateManualReading(
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "99",
                readDateText = "2024-03-10",
            ),
            corpus = syntheticCorpus(),
            corpusComplete = true,
            completedRanges = emptyList(),
            todayEpochDay = today,
        )
        assertTrue(missingVerse is ManualReadingValidationResult.Invalid)
        assertTrue((missingVerse as ManualReadingValidationResult.Invalid).errors.containsKey(TodayField.START_VERSE))
    }

    @Test
    fun duplicateAndPartialOverlapDoNotInflateProgressFeedback() {
        val duplicateResult = TodayLogic.validateManualReading(
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "1",
                endChapterText = "1",
                endVerseText = "2",
                readDateText = "2024-03-10",
            ),
            corpus = syntheticCorpus(),
            corpusComplete = true,
            completedRanges = listOf(TodayOrdinalRange(0, 1)),
            todayEpochDay = today,
        ) as ManualReadingValidationResult.Valid
        assertTrue(duplicateResult.reading.isFullyDuplicate)
        assertEquals(0L, duplicateResult.reading.newlyReadWords)
        assertEquals(250L, duplicateResult.reading.alreadyReadWords)
        assertTrue(TodayLogic.recordingFeedback(duplicateResult.reading).contains("não foi alterado"))

        val partialOverlap = TodayLogic.validateManualReading(
            draft = ManualReadingDraft(
                startBookId = "synthetic_a",
                startChapterText = "1",
                startVerseText = "1",
                endBookId = "synthetic_b",
                endChapterText = "1",
                endVerseText = "1",
                readDateText = "2024-03-10",
            ),
            corpus = syntheticCorpus(),
            corpusComplete = true,
            completedRanges = listOf(TodayOrdinalRange(0, 1)),
            todayEpochDay = today,
        ) as ManualReadingValidationResult.Valid
        assertFalse(partialOverlap.reading.isFullyDuplicate)
        assertEquals(250L, partialOverlap.reading.newlyReadWords)
        assertEquals(250L, partialOverlap.reading.alreadyReadWords)
        assertTrue(TodayLogic.recordingFeedback(partialOverlap.reading).contains("250 palavras novas"))
    }
}
